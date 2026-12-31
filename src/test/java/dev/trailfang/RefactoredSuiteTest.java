package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.VoxelShape;
import org.objenesis.ObjenesisStd;

/**
 * Offline unit, integration, and micro-benchmark verification suite for TrailFang.
 *
 * Covers:
 *   1. Default config.yml parity with 3.35.33
 *   2. PlatformBridge isolation, graceful fallback, and config disable gates
 *   3. CollisionPlane cache accuracy, block-mutation invalidation, scan budget throttling, and benchmark
 *   4. Reputation / Standing / Rebuke toggles & ignored worlds
 *   5. WolfGear / Armor configurable balance & LocaleText (ko/en/overrides + bootstrap YAML)
 *   6. Player comfort: guests, grudges, pups, shields, travel, and particle-only guidance
 *   7. /tf admin commands (status, diagnostics, cleanup, permissions, tab completions)
 */
public final class RefactoredSuiteTest {
    private static final ObjenesisStd OBJENESIS = new ObjenesisStd();
    private static int assertions;

    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAILED: " + msg);
        assertions++;
    }

    private static void checkClose(double actual, double expected, double eps, String msg) {
        if (Math.abs(actual - expected) > eps) {
            throw new AssertionError(String.format(Locale.ROOT, "FAILED: %s (expected=%.6f, actual=%.6f)", msg, expected, actual));
        }
        assertions++;
    }

    private static <T> T proxy(Class<T> iface, BiFunction<String, Object[], Object> handler) {
        return iface.cast(Proxy.newProxyInstance(iface.getClassLoader(), new Class<?>[]{iface}, (o, m, a) -> switch (m.getName()) {
            case "equals" -> o == a[0];
            case "hashCode" -> System.identityHashCode(o);
            case "toString" -> iface.getSimpleName();
            default -> {
                Object res = handler.apply(m.getName(), a);
                if (res != null || !m.getReturnType().isPrimitive()) yield res;
                Class<?> rt = m.getReturnType();
                if (rt == boolean.class) yield false;
                if (rt == int.class) yield 0;
                if (rt == long.class) yield 0L;
                if (rt == double.class) yield 0.0;
                if (rt == float.class) yield 0.0F;
                if (rt == short.class) yield (short) 0;
                if (rt == byte.class) yield (byte) 0;
                if (rt == char.class) yield '\0';
                yield null;
            }
        }));
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Class<?> cls = target.getClass();
        while (cls != null) {
            try {
                Field f = cls.getDeclaredField(name);
                f.setAccessible(true);
                f.set(target, value);
                return;
            } catch (NoSuchFieldException ignored) {
                cls = cls.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name + " on " + target.getClass().getName());
    }

    /** Lightweight pure-Java FileConfiguration parser (runs offline without SnakeYAML). */
    private static final class SimpleYamlConfig extends FileConfiguration {
        @Override public String saveToString() { return ""; }
        @Override public void loadFromString(String contents) {
            record Frame(int indent, String path) {}
            Deque<Frame> stack = new ArrayDeque<>();
            String listKey = null;
            int listIndent = -1;
            List<String> activeList = null;

            for (String rawLine : contents.split("\r?\n")) {
                String line = stripComment(rawLine);
                if (line.isBlank()) continue;
                int indent = 0;
                while (indent < line.length() && line.charAt(indent) == ' ') indent++;
                String trimmed = line.substring(indent);

                if (trimmed.startsWith("- ")) {
                    if (activeList != null && indent >= listIndent) {
                        activeList.add(unquote(trimmed.substring(2).trim()));
                    }
                    continue;
                }
                if (activeList != null && indent <= listIndent) {
                    if (!activeList.isEmpty()) {
                        set(listKey, List.copyOf(activeList));
                    }
                    activeList = null;
                    listKey = null;
                    listIndent = -1;
                }

                int colon = trimmed.indexOf(':');
                if (colon <= 0) continue;
                String key = trimmed.substring(0, colon).trim();
                String rest = trimmed.substring(colon + 1).trim();

                while (!stack.isEmpty() && stack.peek().indent() >= indent) {
                    stack.pop();
                }
                String fullPath = stack.isEmpty() ? key : stack.peek().path() + "." + key;

                if (rest.isEmpty()) {
                    stack.push(new Frame(indent, fullPath));
                    listKey = fullPath;
                    listIndent = indent;
                    activeList = new ArrayList<>();
                } else if ("[]".equals(rest)) {
                    set(fullPath, List.of());
                } else if ("{}".equals(rest)) {
                    createSection(fullPath);
                } else {
                    set(fullPath, parseScalar(rest));
                }
            }
            if (activeList != null && !activeList.isEmpty()) {
                set(listKey, List.copyOf(activeList));
            }
        }

        private static String stripComment(String line) {
            boolean inSingle = false, inDouble = false;
            for (int i = 0; i < line.length(); i++) {
                char c = line.charAt(i);
                if (c == '\'' && !inDouble) inSingle = !inSingle;
                else if (c == '"' && !inSingle) inDouble = !inDouble;
                else if (c == '#' && !inSingle && !inDouble && (i == 0 || Character.isWhitespace(line.charAt(i - 1)))) {
                    return line.substring(0, i);
                }
            }
            return line;
        }

        private static String unquote(String s) {
            if (s.length() >= 2 && ((s.startsWith("\"") && s.endsWith("\"")) || (s.startsWith("'") && s.endsWith("'")))) {
                return s.substring(1, s.length() - 1);
            }
            return s;
        }

        private static Object parseScalar(String raw) {
            if ((raw.startsWith("\"") && raw.endsWith("\"")) || (raw.startsWith("'") && raw.endsWith("'"))) {
                return unquote(raw);
            }
            if ("true".equalsIgnoreCase(raw)) return Boolean.TRUE;
            if ("false".equalsIgnoreCase(raw)) return Boolean.FALSE;
            try { return Integer.parseInt(raw); } catch (NumberFormatException ignored) {}
            try { return Double.parseDouble(raw); } catch (NumberFormatException ignored) {}
            return raw;
        }
    }

    private static FileConfiguration loadYaml(String text) {
        SimpleYamlConfig cfg = new SimpleYamlConfig();
        cfg.loadFromString(text);
        return cfg;
    }

    private static void testDefaultConfigParity() throws Exception {
        Path cfgPath = Path.of("src/main/resources/config.yml");
        check(Files.isRegularFile(cfgPath), "config.yml exists");
        FileConfiguration yaml = loadYaml(Files.readString(cfgPath));
        Settings s = new Settings(yaml);
        check(!s.hitboxMeshFollow && !s.hitboxMeshCombat, "mesh stays opt-in for both roles");
        Settings legacy = new Settings(loadYaml("compatibility:\n  hitbox-mesh: true\n"));
        check(legacy.hitboxMeshFollow && legacy.hitboxMeshCombat, "legacy mesh key covers both roles");
        Settings follow = new Settings(loadYaml("compatibility:\n  hitbox-mesh: true\n  hitbox-mesh-combat: false\n"));
        check(follow.hitboxMeshFollow && !follow.hitboxMeshCombat, "combat can opt out independently");
        Settings combat = new Settings(loadYaml("compatibility:\n  hitbox-mesh-combat: true\n"));
        check(!combat.hitboxMeshFollow && combat.hitboxMeshCombat, "combat only");
        Settings split = new Settings(loadYaml("compatibility:\n  hitbox-mesh-follow: true\n  hitbox-mesh-combat: false\n"));
        check(split.hitboxMeshFollow && !split.hitboxMeshCombat, "follow only without legacy key");

        check(yaml.getInt("settings-version") == 53, "settings-version is 53");
        check(s.meleeEntry && new Settings(loadYaml("settings-version: 53\n")).meleeEntry,
                "ground melee timing defaults on for both bundled and existing configurations");
        Settings oldEntry = new Settings(loadYaml("combat:\n  melee-entry: false\n  attack-interval-ticks: 23\n"));
        check(!oldEntry.meleeEntry && oldEntry.attackTicks == 23 && oldEntry.routeSearch && oldEntry.ward,
                "melee timing switches independently of attack interval, navigation and PvP");
        check(s.wardPrediction && new Settings(loadYaml("settings-version: 49\n")).wardPrediction,
                "moving owner protection for new and existing configurations");
        Settings fixed = new Settings(loadYaml("combat:\n  ward-prediction: false\n"));
        check(fixed.ward && !fixed.wardPrediction, "can restore classic Ward independently");
        check(!new Settings(loadYaml("combat:\n  ward: false\n")).wardPrediction, "no prediction without Ward");
        check(s.wardCooperation && new Settings(loadYaml("settings-version: 51\n")).wardCooperation,
                "enable pack escort on new and upgraded servers");
        Settings separate = new Settings(loadYaml("combat:\n  ward-cooperation: false\n"));
        check(!separate.wardCooperation && separate.ward && separate.wardPrediction && separate.wardIntent,
                "pack positioning can be disabled independently");
        check(!new Settings(loadYaml("combat:\n  ward: false\n  ward-cooperation: true\n")).wardCooperation,
                "no group decisions without Ward");
        check(fixed.wardCooperation && new Settings(loadYaml("combat:\n  ward-intent: false\n")).wardCooperation,
                "coordination does not require extrapolation or the new intent classifier");
        Settings upgrade = new Settings(loadYaml("settings-version: 52\n"));
        check(s.wardShieldRelease && s.wardRush && upgrade.wardShieldRelease && upgrade.wardRush,
                "guard turns are on by default after upgrade");
        Settings noShield = new Settings(loadYaml("combat:\n  ward-shield-release: false\n"));
        Settings noRush = new Settings(loadYaml("combat:\n  ward-rush: false\n"));
        check(!noShield.wardShieldRelease && noShield.wardRush && noRush.wardShieldRelease && !noRush.wardRush,
                "the two escort reactions can be switched off separately");
        Settings classic = new Settings(loadYaml("combat:\n  ward-shield-release: false\n  ward-rush: false\n"));
        check(!classic.wardShieldRelease && !classic.wardRush && classic.wardCooperation && classic.wardIntent && classic.wardPrediction,
                "restore 3.77 without disabling the older escort features");
        Settings off = new Settings(loadYaml("combat:\n  ward: false\n  ward-shield-release: true\n  ward-rush: true\n"));
        check(!off.wardShieldRelease && !off.wardRush, "no transitions without Ward");
        check(s.wardTrajectory == OwnerLead.Trajectory.CURVE && s.wardIntent, "default curved escort and intent");
        Settings previous = new Settings(loadYaml("settings-version: 50\ncombat:\n  ward-trajectory: linear\n  ward-intent: false\n"));
        check(previous.wardTrajectory == OwnerLead.Trajectory.LINEAR && !previous.wardIntent && previous.wardPrediction,
                "keep the linear forecast and legacy intent");
        check(new Settings(loadYaml("combat:\n  ward-trajectory: current\n")).wardTrajectory == OwnerLead.Trajectory.CURRENT,
                "aim-only control");
        check(!new Settings(loadYaml("combat:\n  ward: false\n")).wardIntent, "ward master switch");
        check(s.pathBudget == 14, "default pathBudget=14");
        checkClose(s.followDistance, 8.0, 1e-9, "default followDistance");
        checkClose(s.followSpeed, 1.0, 1e-9, "default followSpeed");
        checkClose(s.catchUpSpeed, 1.22, 1e-9, "default catchUpSpeed");
        checkClose(s.chaseSpeed, 1.0, 1e-9, "default chaseSpeed");
        checkClose(s.fleeSpeed, 1.0, 1e-9, "default fleeSpeed");
        checkClose(s.swimSpeed, 1.0, 1e-9, "default swimSpeed");
        checkClose(s.combatSpeed, 0.22, 1e-9, "default ground bonus");
        check(new Settings(loadYaml("movement:\n  combat-speed-bonus: 0\n")).combatSpeed == 0, "vanilla speed can be restored");
        check(!s.postFootwork && !new Settings(loadYaml("")).postFootwork, "learned post footwork stays opt-in");
        check(new Settings(loadYaml("combat:\n  post-footwork: true\n")).postFootwork, "learned post footwork can be enabled");
        checkClose(s.followSwimSpeed, 1.2, 1e-9, "owner-only swimming");
        check(new Settings(loadYaml("settings-version: 53\nmovement:\n  follow-swim-speed: 1.25\n")).followSwimSpeed == 1.25
                && new Settings(loadYaml("movement:\n  swim-speed: 1.25\n")).followSwimSpeed == 1.2,
            "a file without the removed burn time is not taken for the oldest format");
        for (RecallClock.Cause cause : RecallClock.Cause.values())
            check(Refuge.helps(cause) == switch (cause) {
                case NONE, FOLLOW, WINGS, HELP, EVADING, FIRE -> false;
                default -> true;
            }, "another place helps against " + cause);
        check(Refuge.columns().getFirst()[0] == 0 && Refuge.columns().getFirst()[1] == 0 && Math.hypot(Refuge.columns().getLast()[0], Refuge.columns().getLast()[1]) <= 12,
            "a refuge is looked for from the wolf outwards");
        Settings oldPace = new Settings(loadYaml("settings-version: 40\nmovement:\n  swim-speed: 1.5\n  chase-speed: 1.34\n  flee-speed: 1.36\n  emergency-speed-bonus: 0.08\n"));
        check(oldPace.chaseSpeed == 1 && oldPace.fleeSpeed == 1 && oldPace.swimSpeed == 1, "legacy speeds isolated");
        check(Pace.selected(oldPace,false,true,1.22,true) == 1, "no boost when returning to a sentry post");
        checkClose(Pace.selected(oldPace,true,true,1.22,true),1.36*1.5,1e-9,"old owner return in water");
        checkClose(Pace.selected(s,true,false,1.22,false),1.22,1e-9,"owner running");
        check(s.guardRadius == 10, "default guardRadius=10");
        checkClose(s.engageDistance, 7.0, 1e-9, "default engageDistance=7.0");

        // New 3.36.0 sections preserve exact 3.35.33 defaults
        check(s.reputationEnabled, "reputationEnabled default true");
        check(s.guardRoomEnabled, "guardRoomEnabled default true");
        check(s.rebukeEnabled, "rebukeEnabled default true");
        checkClose(s.rebukeMaxDamage, 1.0, 1e-9, "rebukeMaxDamage default 1.0");
        check(s.reputationTrustThreshold == 24, "trustThreshold default 24");
        check(s.reputationDailyDecay == 2, "dailyDecay default 2");
        checkClose(s.ownerPermitRadius, 10.0, 1e-9, "ownerPermitRadius default 10.0");
        check(s.reputationIgnoredWorlds.isEmpty(), "ignoredWorlds default empty");

        check(s.mineralArmorEnabled, "mineralArmorEnabled default true");
        check(s.armorEnchantingEnabled, "armorEnchantingEnabled default true");
        check(s.customEnchantmentsEnabled, "customEnchantmentsEnabled default true");
        check(s.unbreakingAsArmor, "unbreakingAsArmor default true");
        checkClose(s.biteDamageBase, 1.0, 1e-9, "biteDamageBase default 1.0");
        checkClose(s.biteDamagePerLevel, 0.5, 1e-9, "biteDamagePerLevel default 0.5");
        check(s.biteSlownessBaseTicks == 12, "biteSlownessBaseTicks default 12");
        check(s.biteSlownessPerLevelTicks == 4, "biteSlownessPerLevelTicks default 4");
        checkClose(s.sprintSpeedPerLevel, 0.07, 1e-9, "sprintSpeedPerLevel default 0.07");
        checkClose(s.resistanceKnockbackPerLevel, 0.20, 1e-9, "resistanceKnockbackPerLevel default 0.20");
        checkClose(s.resistanceToughnessPerLevel, 3.0, 1e-9, "resistanceToughnessPerLevel default 3.0");

        check(s.extendedNavRange, "extendedNavRange default true");
        check(s.extendedNavBlocks == 40, "extendedNavBlocks default 40");
        check(s.coatStemTrim, "coatStemTrim default true");
        check(s.ownerCollisionPacket, "ownerCollisionPacket default true");
        check(s.packVoiceThrottle, "packVoiceThrottle default true");
        check(s.ignoreRailMalus, "ignoreRailMalus default true");
        check(s.quietSoundVariants, "quietSoundVariants default true");
        check(s.passthroughOwnerUse, "passthroughOwnerUse default true");
        check(s.sitBlockMode == Settings.SitBlockMode.USABLE_ITEMS, "sitBlockMode default USABLE_ITEMS");
        check(s.offhandBlockMode == Settings.OffhandBlockMode.COMBAT, "offhandBlockMode default COMBAT");
        check(s.arrowDodgeMode == Settings.ArrowDodgeMode.AWARE, "arrowDodgeMode default AWARE");
        checkClose(s.vanillaUnreachableRangedExtraDistance, 6.0, 1e-9, "vanillaUnreachableRangedExtraDistance default 6.0");
        check(s.lowHealthSeekOwner, "lowHealthSeekOwner default true");
        checkClose(s.lowHealthWhineRatio, 0.35, 1e-9, "lowHealthWhineRatio default 0.35");
        check(s.lowHealthWhineIntervalTicks == 80, "lowHealthWhineIntervalTicks default 80");

        check(s.localCollisionCache, "localCollisionCache default true");
        check(s.maxLocalScansPerTick == 24, "maxLocalScansPerTick default 24");
        check(s.maxClearanceBoxes == 96, "maxClearanceBoxes default 96");
        check("ko".equals(s.language), "language default ko");
        System.out.println("[PASS] testDefaultConfigParity");
    }

    private static void testPlatformBridgeIsolation() {
        PlatformBridge.resetDefaults();
        AtomicInteger fallbackCalls = new AtomicInteger();
        Pathfinder.PathResult fakeResult = proxy(Pathfinder.PathResult.class, (m, a) -> null);
        Pathfinder finder = proxy(Pathfinder.class, (m, a) -> {
            if ("findPath".equals(m)) {
                fallbackCalls.incrementAndGet();
                return fakeResult;
            }
            return null;
        });
        Wolf mockWolf = proxy(Wolf.class, (m, a) -> {
            if ("getPathfinder".equals(m)) return finder;
            return null;
        });
        Location loc = new Location(null, 10, 64, 10);

        // Proxy wolf has no CraftWolf.getHandle() -> PlatformBridge must gracefully fall back!
        Pathfinder.PathResult res = PlatformBridge.findExtendedPath(mockWolf, finder, loc, 40);
        check(res == fakeResult, "PlatformBridge.findExtendedPath fell back to Paper Pathfinder.findPath");
        check(fallbackCalls.get() == 1, "Pathfinder.findPath called once");
        check(PlatformBridge.stateOf(PlatformBridge.Capability.EXTENDED_NAV) == PlatformBridge.State.FALLBACK,
                "EXTENDED_NAV marked FALLBACK on proxy wolf");

        check(!Precision.steer(mockWolf, loc, 1.2), "Precision.steer returns false safely on proxy wolf");
        check(PlatformBridge.stateOf(PlatformBridge.Capability.MOVE_CONTROL) == PlatformBridge.State.FALLBACK,
                "MOVE_CONTROL marked FALLBACK on proxy wolf");

        check(!Coat.available(mockWolf), "Coat.available false safely on proxy wolf");
        check(PlatformBridge.stateOf(PlatformBridge.Capability.COAT_TRIM) == PlatformBridge.State.FALLBACK,
                "COAT_TRIM marked FALLBACK on proxy wolf");

        check(!PlatformBridge.isVanillaTamableTeleport(), "Normal call stack is not TamableAnimal teleport");

        // Verify config disable switches
        Settings disabled = new Settings(loadYaml("""
            compatibility:
              extended-nav-range: false
              coat-stem-trim: false
              owner-collision-packet: false
              pack-voice-throttle: false
              ignore-rail-malus: false
            """));
        PlatformBridge.applySettings(disabled);
        check(PlatformBridge.stateOf(PlatformBridge.Capability.EXTENDED_NAV) == PlatformBridge.State.DISABLED, "EXTENDED_NAV disabled");
        check(PlatformBridge.stateOf(PlatformBridge.Capability.COAT_TRIM) == PlatformBridge.State.DISABLED, "COAT_TRIM disabled");
        check(PlatformBridge.stateOf(PlatformBridge.Capability.OWNER_COLLISION) == PlatformBridge.State.DISABLED, "OWNER_COLLISION disabled");
        check(PlatformBridge.stateOf(PlatformBridge.Capability.AMBIENT_TIMER) == PlatformBridge.State.DISABLED, "AMBIENT_TIMER disabled");
        check(PlatformBridge.stateOf(PlatformBridge.Capability.RAIL_MALUS) == PlatformBridge.State.DISABLED, "RAIL_MALUS disabled");
        check(PlatformBridge.teamPacketApi() == null, "teamPacketApi null when disabled");
        check(!PlatformBridge.adjustAmbientSoundTime(mockWolf, 0.5, false), "ambientSoundTime skipped when disabled");

        PlatformBridge.resetDefaults();
        System.out.println("[PASS] testPlatformBridgeIsolation");
    }

    private static void checkWardSight(TrailFang app, World world) throws Exception {
        boolean[] visible = {true};
        Companion c = OBJENESIS.newInstance(Companion.class);
        setField(c, "app", app);
        setField(c, "wolf", proxy(Wolf.class, (m, a) -> m.equals("hasLineOfSight") && visible[0]));
        Player owner = proxy(Player.class, (m, a) -> switch (m) {
            case "isOnGround" -> true;
            case "getWidth" -> .6;
            default -> null;
        });
        OwnerLead motion = new OwnerLead();
        for (int t = 1; t <= 3; t++) {
            app.time = t;
            check(motion.predict(c, owner, new Location(world, t * .2, 64, .5), t, false) == null,
                    "a wolf ready to bite needs no forecast");
        }
        CollisionPlane.beginTick(3);
        Location at = new Location(world, .6, 64, .5);
        Location lead = motion.predict(c, owner, at, 3, true);
        check(lead != null && lead.getX() > at.getX(), "turn consistent observations into a target");
        check(motion.predict(c, owner, at, 3, true) == lead && CollisionPlane.scansThisTick() == 1,
                "one ground scan per pack, attacker and tick");
        visible[0] = false;
        check(motion.predict(c, owner, at.clone().add(.2, 0, 0), 4, true) == null, "no prediction without a witness");
        visible[0] = true;
        app.time = 5;
        CollisionPlane.beginTick(5);
        for (int i = 0; i < 5; i++) CollisionPlane.reserveLocalScan(app);
        check(motion.predict(c, owner, at.clone().add(.4, 0, 0), 5, true) == null, "no terrain budget means fallback");
        check(new OwnerLead().predict(c, owner, at, 5, true) == null, "no history shared with another fight");
    }

    private static void testCollisionPlaneAndBenchmark() throws Exception {
        Map<String, Material> grid = new HashMap<>();
        Map<String, List<BoundingBox>> shapes = new HashMap<>();
        AtomicInteger blockLookups = new AtomicInteger();

        // Build a 9x5x9 obstacle arena with slabs, walls, fences, water, and solid floor
        for (int x = -4; x <= 4; x++) {
            for (int z = -4; z <= 4; z++) {
                grid.put(x + ",63," + z, Material.STONE);
                if (x == 0 && z == 1) {
                    grid.put(x + ",64," + z, Material.OAK_SLAB);
                    shapes.put(x + ",64," + z, List.of(new BoundingBox(0, 0, 0, 1, 0.5, 1)));
                } else if (x == 1 && z == 1) {
                    grid.put(x + ",64," + z, Material.COBBLESTONE_WALL);
                    shapes.put(x + ",64," + z, List.of(new BoundingBox(0.25, 0, 0.25, 0.75, 1.0, 0.75)));
                } else if (x == -1 && z == 2) {
                    grid.put(x + ",64," + z, Material.WATER);
                    shapes.put(x + ",64," + z, List.of());
                }
            }
        }

        WorldBorder border = proxy(WorldBorder.class, (m, a) -> "isInside".equals(m));
        final World[] worldRef = new World[1];
        worldRef[0] = proxy(World.class, (m, a) -> switch (m) {
            case "getUID" -> new UUID(0, 999);
            case "getName" -> "bench_world";
            case "getMinHeight" -> -64;
            case "getMaxHeight" -> 320;
            case "isChunkLoaded" -> true;
            case "getWorldBorder" -> border;
            case "getBlockAt" -> {
                blockLookups.incrementAndGet();
                int bx = a[0] instanceof Location l ? l.getBlockX() : (int) a[0];
                int by = a[0] instanceof Location l ? l.getBlockY() : (int) a[1];
                int bz = a[0] instanceof Location l ? l.getBlockZ() : (int) a[2];
                String k = bx + "," + by + "," + bz;
                Material mat = grid.getOrDefault(k, by < 64 ? Material.STONE : Material.AIR);
                BlockData bd = proxy(BlockData.class, (bm, ba) -> switch (bm) {
                    case "isFaceSturdy" -> mat == Material.STONE;
                    default -> false;
                });
                VoxelShape vs = proxy(VoxelShape.class, (vm, va) -> {
                    if ("getBoundingBoxes".equals(vm)) {
                        return shapes.getOrDefault(k, mat == Material.AIR ? List.of() : List.of(new BoundingBox(0, 0, 0, 1, 1, 1)));
                    }
                    return List.of();
                });
                yield proxy(Block.class, (bm, ba) -> switch (bm) {
                    case "getX" -> bx;
                    case "getY" -> by;
                    case "getZ" -> bz;
                    case "getWorld" -> worldRef[0];
                    case "getType" -> mat;
                    case "isPassable" -> mat == Material.AIR || mat == Material.WATER;
                    case "isLiquid" -> mat == Material.WATER || mat == Material.LAVA;
                    case "getCollisionShape" -> vs;
                    case "getBlockData" -> bd;
                    default -> null;
                });
            }
            default -> null;
        });
        World w = worldRef[0];

        try {
            CollisionPlane.forceEnableForTests(true);
            CollisionPlane.cacheEnabled = true;
            CollisionPlane.resetMetrics();

            // 1. Accuracy & cache hit verification
            CollisionPlane.Cell c1 = CollisionPlane.sample(w, 0, 64, 1);
            check(c1.type == Material.OAK_SLAB && !c1.air && c1.boxes.length == 1 && c1.shaped(), "Slab cell sampled accurately");
            int lookupsAfterFirst = blockLookups.get();
            for (int i = 0; i < 20; i++) {
                CollisionPlane.Cell cAgain = CollisionPlane.sample(w, 0, 64, 1);
                check(cAgain == c1, "Repeated sample returns cached Cell instance");
            }
            check(blockLookups.get() == lookupsAfterFirst, "Zero extra world.getBlockAt calls on cache hits");
            check(CollisionPlane.totalHits() == 20 && CollisionPlane.totalMisses() == 1, "Exact 20 hits / 1 miss");

            // Braking must respect partial collision shapes and retain a genuine earlier fall.
            check(EdgeStop.support(new Location(w, .5, 64.5, 1.5), .29, 64.4) == 64.5, "support on half slab");
            check(EdgeStop.support(new Location(w, 1.1, 65, 1.5), .29, 64.1) == 65, "paw partly over wall");
            check(EdgeStop.support(new Location(w, 1.1, 65, 1.5), .10, 64.1) == 64, "wall shape missed");
            check(EdgeStop.support(new Location(w, 1.5, 67, 1.5), .29, 66.5) == Double.NEGATIVE_INFINITY,
                "unsupported descent cannot stop midair");
            grid.put("4,64,4", Material.END_ROD);
            shapes.put("4,64,4", List.of(new BoundingBox(.375, 0, .375, .625, 1, .625)));
            var thinTop = new Location(w, 4.5, 67, 4.5);
            check(EdgeStop.support(thinTop, .30, 65) == 65 && EdgeStop.support(thinTop, .30, 65, true) < 65,
                "the tip supports a real paw but is not a walking destination for a resting wolf");
            check(EdgeStop.support(new Location(w, .5, 65, 1.5), .30, 64.4, true) == 64.5,
                "a broad slab still accepts an ordinary step down");
            check(EdgeStop.rejected(9.25f, .25) == 9 && EdgeStop.rejected(.05f, .08) == 0,
                "subtract only the rejected part of the current step");
            check(Trek.crossesAway(.98, 1.03, .4) && Trek.crossesAway(-1.98, -2.02, -.5),
                "a sideways push can leave the route in either direction");
            check(!Trek.crossesAway(.98, 1.03, 1.5) && !Trek.crossesAway(.20, .35, .1),
                "planned crossing and moves within one tile stay free");
            var pushed = new org.bukkit.util.Vector(.3, -.12, .1);
            check(EdgeStop.removePush(pushed, .2, .2) && Math.abs(pushed.getX() - .1) < 1e-8
                && Math.abs(pushed.getZ() + .1) < 1e-8 && pushed.getY() == -.12,
                "shed only outward velocity while keeping gravity and lateral motion");
            check(!EdgeStop.removePush(pushed, -.1, .1) && !EdgeStop.removePush(pushed, 0, 0),
                "never brake a return toward safety or an empty step");

            // The centre never changes columns. Only the last part of a paw clears the lip.
            grid.put("5,66,1", Material.STONE);
            Location lip = new Location(w, 6.24, 67, 1.5);
            Location out = new Location(w, 6.32, 67, 1.5);
            check(!EdgeStop.losesEdge(lip, out, .30), "three blocks onto a wide floor are harmless");
            grid.put("6,63,0", Material.AIR);
            check(EdgeStop.losesEdge(lip, out, .30), "a sideways shove can reach the deeper column while falling");
            check(!EdgeStop.losesEdge(lip, new Location(w, 6.28, 67, 1.5), .30)
                    && !EdgeStop.losesEdge(out, lip, .30)
                    && !EdgeStop.losesEdge(lip, out.clone().add(0, .1, 0), .30),
                "a supported, returning or rising step is not a loss of footing");
            grid.put("6,63,0", Material.WATER);
            check(!EdgeStop.losesEdge(lip, out, .30), "water can cushion the side landing");
            grid.remove("6,63,0");
            grid.remove("5,66,1");

            Location bank = new Location(w, -2.5, 64, -1.5);
            grid.put("-4,63,-2", Material.LAVA);
            shapes.put("-4,63,-2", List.of());
            Location lastPaw = new Location(w, -3.28, 64, -1.5);
            Location drift = new Location(w, -3.302, 64, -1.474);
            check(Footing.sameBox(-3.28, 64, -1.5, -3.302, 64, -1.474, .335)
                && !Footing.sameBox(-3.28, 64, -1.5, -3.302, 64, -1.474, .30)
                && EdgeStop.losesBank(lastPaw, drift, .30), "coasting off the last .02 of the supporting block");
            check(!EdgeStop.losesBank(lastPaw, lastPaw.clone().add(0, 0, .18), .30)
                && !EdgeStop.losesBank(drift, lastPaw, .30), "walking along the edge and regaining it stay free");
            check(!EdgeStop.losesBank(lastPaw, drift.clone().add(0, .42, 0), .30)
                && !EdgeStop.losesBank(lastPaw, drift.clone().add(0, -.08, 0), .30)
                && !EdgeStop.losesBank(drift, drift.clone().add(-.05, 0, 0), .30), "do not pin a jumping or falling wolf");
            check(Heat.supportedLine(bank, new org.bukkit.util.Vector(0, -.078, .24)),
                "a full dry row parallel to the pool supports the warning horizon");
            check(!Heat.supportedLine(bank, new org.bukkit.util.Vector(-.14, -.078, 0))
                    && !Heat.supportedLine(bank, new org.bukkit.util.Vector(.72, -.078, 0)),
                "the fourth step into a lower pool or a fast shove still needs the warning");
            grid.put("-4,63,-2", Material.MAGMA_BLOCK);
            check(!EdgeStop.losesBank(lastPaw, drift, .30), "a low-risk floor does not trigger the lava brake");
            shapes.remove("-4,63,-2");
            check(!Heat.supportedLine(bank, new org.bukkit.util.Vector(-.14, -.078, 0)),
                "magma does not count as a dry bank");
            grid.put("-4,63,-2", Material.STONE);

            // 2. Immediate invalidation on block mutation
            grid.put("0,64,1", Material.STONE);
            shapes.remove("0,64,1");
            CollisionPlane.invalidate(w);
            check(CollisionPlane.totalInvalidations() == 1, "Invalidation counter incremented");
            CollisionPlane.Cell cAfter = CollisionPlane.sample(w, 0, 64, 1);
            check(cAfter.type == Material.STONE && cAfter.fullCube() && !cAfter.shaped(), "Post-invalidation sample reflects mutated block");

            // 3. Per-tick local scan budget throttling
            TrailFang app = OBJENESIS.newInstance(TrailFang.class);
            app.cfg = new Settings(loadYaml("performance:\n  max-local-scans-per-tick: 5\n"));
            app.time = 100L;
            CollisionPlane.resetMetrics();
            CollisionPlane.beginTick(100L);
            for (int i = 0; i < 5; i++) {
                check(CollisionPlane.reserveLocalScan(app), "Scan " + (i + 1) + " within budget succeeds");
            }
            check(!CollisionPlane.reserveLocalScan(app), "6th scan throttled");
            check(!CollisionPlane.reserveLocalScan(app), "7th scan throttled");
            check(CollisionPlane.totalLocalScans() == 5 && CollisionPlane.totalThrottledScans() == 2, "Exact scan/throttle metrics");
            app.time = 101L;
            CollisionPlane.beginTick(101L);
            check(CollisionPlane.reserveLocalScan(app), "Budget resets cleanly on next tick");

            // 4. Realistic local 3D scan benchmark: Cache OFF vs Cache ON
            // Restore slab for realistic mixed shapes
            grid.put("0,64,1", Material.OAK_SLAB);
            shapes.put("0,64,1", List.of(new BoundingBox(0, 0, 0, 1, 0.5, 1)));

            final int iterations = 400; // simulates multiple wolves & multi-pass local probes in a single busy tick
            // Warmup JIT
            CollisionPlane.cacheEnabled = false;
            for (int n = 0; n < 50; n++) {
                for (int x = -2; x <= 2; x++) {
                    for (int y = 63; y <= 65; y++) {
                        for (int z = -2; z <= 2; z++) {
                            CollisionPlane.sample(w, x, y, z).shaped();
                        }
                    }
                }
            }

            // Measure Cache OFF
            CollisionPlane.clearAll();
            CollisionPlane.resetMetrics();
            blockLookups.set(0);
            CollisionPlane.cacheEnabled = false;
            long t0 = System.nanoTime();
            int nonAirOff = 0;
            for (int n = 0; n < iterations; n++) {
                for (int x = -2; x <= 2; x++) {
                    for (int y = 63; y <= 65; y++) {
                        for (int z = -2; z <= 2; z++) {
                            CollisionPlane.Cell cell = CollisionPlane.sample(w, x, y, z);
                            if (!cell.air && cell.boxes.length > 0) nonAirOff++;
                        }
                    }
                }
            }
            long nsOff = System.nanoTime() - t0;
            int lookupsOff = blockLookups.get();

            // Measure Cache ON (same 400 multi-probe passes within 1 tick)
            CollisionPlane.clearAll();
            CollisionPlane.resetMetrics();
            blockLookups.set(0);
            CollisionPlane.cacheEnabled = true;
            long t1 = System.nanoTime();
            int nonAirOn = 0;
            for (int n = 0; n < iterations; n++) {
                for (int x = -2; x <= 2; x++) {
                    for (int y = 63; y <= 65; y++) {
                        for (int z = -2; z <= 2; z++) {
                            CollisionPlane.Cell cell = CollisionPlane.sample(w, x, y, z);
                            if (!cell.air && cell.boxes.length > 0) nonAirOn++;
                        }
                    }
                }
            }
            long nsOn = System.nanoTime() - t1;
            int lookupsOn = blockLookups.get();

            check(nonAirOff == nonAirOn, "Cache ON produces identical scan count as Cache OFF");
            check(lookupsOff == iterations * 75, "Cache OFF called getBlockAt every time");
            check(lookupsOn == 75, "Cache ON called getBlockAt only once per unique block (75 vs " + lookupsOff + ")");
            check(CollisionPlane.hitRate() > 99.0, "Cache hit rate > 99%");
            double speedup = (double) nsOff / Math.max(1L, nsOn);
            System.out.printf(Locale.ROOT,
                    "[PASS] testCollisionPlaneAndBenchmark | lookups: %d -> %d (%.2f%% hit) | time: %.2f ms -> %.2f ms (%.1fx speedup)%n",
                    lookupsOff, lookupsOn, CollisionPlane.hitRate(), nsOff / 1e6, nsOn / 1e6, speedup);
            Location feet = new Location(w, .5, 64, .5);
            checkWardSight(app, w);
            check(OwnerLead.clear(feet, feet.clone().add(1.5, 0, 0), .3), "level ground supports a lead");
            check(!OwnerLead.clear(feet, feet.clone().add(1, 0, 1), .3), "diagonal wall blocks the owner's way");
            grid.put("1,63,0", Material.AIR);
            CollisionPlane.invalidate(w);
            check(!OwnerLead.clear(feet, feet.clone().add(1.5, 0, 0), .3), "a hole before the destination cancels the lead");
            grid.put("1,63,0", Material.STONE);
            grid.put("1,65,0", Material.STONE);
            CollisionPlane.invalidate(w);
            check(!OwnerLead.clear(feet, feet.clone().add(1.5, 0, 0), .3), "a wolf-sized opening cannot admit the owner");
            OwnerLead arc = new OwnerLead();
            Location here = null;
            for (int i=-5; i<=0; i++) {
                double angle = (i-3)*.12;
                here = new Location(w, .5+2*Math.sin(angle), 64, 8.8+2*Math.cos(angle));
                arc.observe(here, i+6);
            }
            Location end = arc.forecast(here);
            check(arc.turning() && arc.clearArc(here, end, .3), "flat bend is clear");
            grid.put("0,64,11", Material.STONE);
            CollisionPlane.invalidate(w);
            check(OwnerLead.clear(here, end, .3) && !arc.clearArc(here, end, .3),
                    "chord is clear but the arc meets a wall");
            grid.remove("0,64,11");
            grid.put("0,63,11", Material.AIR);
            CollisionPlane.invalidate(w);
            check(!arc.clearArc(here, end, .3), "a hole only under the curved path");
            grid.put("0,63,11", Material.STONE);
            grid.put("0,64,11", Material.WATER);
            CollisionPlane.invalidate(w);
            check(!arc.clearArc(here, end, .3), "water on the curved path");
            World unloaded = proxy(World.class, (m, a) -> switch (m) {
                case "isChunkLoaded" -> false;
                case "getMinHeight" -> -64;
                case "getMaxHeight" -> 320;
                case "getBlockAt" -> throw new AssertionError("prediction read an unloaded chunk");
                default -> null;
            });
            Location edge = new Location(unloaded, 15.7, 64, .5);
            check(!OwnerLead.clear(edge, edge.clone().add(1, 0, 0), .3), "do not load terrain to predict a step");
        } finally {
            CollisionPlane.forceEnableForTests(false);
            CollisionPlane.cacheEnabled = true;
            CollisionPlane.clearAll();
            CollisionPlane.resetMetrics();
        }
    }

    private static void testConfigProblems() throws Exception {
        check(new Settings(loadYaml(Files.readString(Path.of("src/main/resources/config.yml")))).problems.isEmpty(), "The shipped config has no problems");
        check(new Settings(loadYaml("combat:\n  arrow-dodge-mode: off\ninteraction:\n  sit-block-mode: OFF\n")).problems.isEmpty(), "YAML's bare off is a valid word");
        Settings bad = new Settings(loadYaml("""
            combat:
              arrow-dodge-mode: offf
            food:
              capacity: many
              heal:
                COD: 5
            movement:
              dive: maybe
              max-drop: 50
            """));
        List<String> found = bad.problems;
        check(found.size() == 5, "Each unusable value is reported once: " + found);
        for (String key : List.of("combat.arrow-dodge-mode", "food.capacity", "food.heal.COD", "movement.dive", "movement.max-drop")) {
            check(found.stream().anyMatch(p -> p.startsWith(key + ": ")), "Reports " + key);
        }
        check(bad.capacity == 32 && bad.maxDrop == 5 && !bad.dive && bad.arrowDodgeMode == Settings.ArrowDodgeMode.AWARE, "Unusable values fall back as before");

        TrailFang app = OBJENESIS.newInstance(TrailFang.class);
        Path dir = Files.createTempDirectory("tf-config");
        setField(app, "dataFolder", dir.toFile());
        check(app.configError() == null, "A missing file is not an error");
        Files.writeString(dir.resolve("config.yml"), "food:\n  capacity: 8\n");
        check(app.configError() == null, "A readable file is not an error");
        Files.writeString(dir.resolve("config.yml"), "food:\n  capacity: 8\n\tbroken: [\n");
        check(String.valueOf(app.configError()).startsWith("3번째 줄"), "The broken line is named: " + app.configError());
        System.out.println("[PASS] testConfigProblems");
    }

    private static void testReputationAndStandingConfig() throws Exception {
        TrailFang app = OBJENESIS.newInstance(TrailFang.class);
        World spawnWorld = proxy(World.class, (m, a) -> "getName".equals(m) ? "world_spawn" : null);
        World mainWorld = proxy(World.class, (m, a) -> "getName".equals(m) ? "world" : null);

        app.cfg = new Settings(loadYaml("""
            reputation:
              enabled: true
              rebuke-enabled: true
              rebuke-max-damage: 0.5
              trust-threshold: 16
              daily-decay: 4
              ignored-worlds:
                - World_Spawn
                - market
            """));
        Standing.applySettings(app.cfg);

        check(!Reputation.activeIn(app, spawnWorld), "world_spawn excluded case-insensitively");
        check(Reputation.activeIn(app, mainWorld), "main world remains active");
        checkClose(app.cfg.rebukeMaxDamage, 0.5, 1e-9, "Rebuke damage cap honors config");

        // Standing band & daily decay overrides
        check("TRUSTED".equals(Standing.band(16).name()), "Score 16 is TRUSTED with threshold=16");
        Standing.Entry e = new Standing.Entry(20, 1000L, 0, 0, 0, 0);
        check(e.score(1000L + 2 * Standing.DAY) == 12, "2 days decay at 4/day drops 20 -> 12");

        // Disable reputation globally
        app.cfg = new Settings(loadYaml("""
            reputation:
              enabled: false
              rebuke-enabled: false
            """));
        check(!Reputation.activeIn(app, mainWorld), "reputation.enabled=false disables everywhere");
        check(!app.cfg.rebukeEnabled, "rebuke-enabled=false parsed accurately");

        Standing.resetDefaults();
        check("FAMILIAR".equals(Standing.band(16).name()), "Restored default threshold=24 -> score 16 is FAMILIAR");
        System.out.println("[PASS] testReputationAndStandingConfig");
    }

    /** The odds at a full cost. Affinity 10 keeps the numbers of 3.73.0: 2 to 6, mostly 3, the top level 5%. */
    private static void testAffinity() {
        double lastCount = 0, lastTop = 0;
        // Turtle scute armor leaves 37% of what gets through 9 points of armor. The wolf falls to the 15th blow of 9, as in an armadillo coat.
        double part = Armor.SHELL_SHARE;
        checkClose(Armor.afterArmor(Armor.reducedDamage(9, 9, 0, 1 - part, false), 9, 0), Armor.afterArmor(9, 9, 0) * (1 - part), .01, "the shell takes its share");
        checkClose(Armor.reducedDamage(8, 9, 0, .5, true), 4, 1e-9, "also of a fall");
        checkClose(Armor.mineralBase(10, 15, 0, true, true), 6, 1e-9, "iron softens a fall");
        checkClose(Armor.mineralBase(10, 15, 0, false, true), 10, 1e-9, "ordinary blows handled by the game");
        checkClose(Armor.mineralBase(10, 15, 0, true, false), 10, 1e-9, "drowning bypasses both coats");
        checkClose(Armor.mineralBase(10, 0, 0, true, true), 10, 1e-9, "no protection from empty attributes");
        check(Armor.mineralBase(10, 20, 3, true, true) < Armor.mineralBase(10, 18, 2, true, true),
                "netherite is tougher than diamond");
        check(!Armor.allowedBook("mending") && Armor.allowedBook("unbreaking") && Armor.allowedBook("respiration"), "no mending book on wolf armor");
        check(!Armor.allowedBook("aqua_affinity") && Armor.allowedBook("frost_walker"), "no book without an effect on a wolf");
        check(Armor.attack("turtle") == 0 && Armor.attack("iron") == 1, "turtle scute armor adds no damage");
        var blow = new Might.Blow(9, false);
        double iron = new Might.Body(40, 0, 0, 15, 0, 0, 0, 5).lasts(blow, null), shell = new Might.Body(40, 320, part, 9, 0, 0, 0, 4).lasts(blow, null), coat = new Might.Body(40, 64, 1, 0, 0, 0, 0, 4).lasts(blow, null);
        check(iron < shell && Math.ceil(shell) == 15, "turtle scute armor lasts 15 blows: " + iron + " " + shell + " " + coat);
        check(new Might.Body(40, 4, part, 9, 0, 0, 0, 4).lasts(blow, null) < shell, "a shell about to break counts less");
        // The first armor pack has no turtle picture, and a client draws nothing for an asset it lacks.
        String first = "https://example.com/TrailFang-3.6.0-Armor.zip", next = "https://example.com/pack.zip";
        check(!Visuals.drawsTurtle(Visuals.Mode.ARMOR, first, "") && !Visuals.drawsTurtle(Visuals.Mode.ARMOR, next, "1F1C177829199A6A5A28A6D3D287AF4B04CA241B")
            && !Visuals.drawsTurtle(Visuals.Mode.FULL, next, "") && Visuals.drawsTurtle(Visuals.Mode.ARMOR, next, ""), "only a pack with the turtle picture is asked for it");
        // A diver without fins swims as before, Depth Strider I to III only adds.
        double fins = Diving.fins(0, .48);
        check(fins == 1, "no fins, no change");
        for (double worn : new double[]{.2, 1 / 3., 2 / 3., 1}) {
            double eff = worn + Pace.efficiency(false, worn), f = Diving.fins(worn, eff), kept = .8 - .254 * eff;
            double pace = f / (1 - .38 * kept);
            check(pace > fins / (1 - .38 * (.8 - .254 * .48)), "fins " + worn + " make a diver faster");
            fins = pace * (1 - .38 * (.8 - .254 * .48));
        }
        for (int a : new int[]{8, 9, 10, 12, 15, 25}) {
            java.util.Random roll = new java.util.Random(7);
            int n = 200000, top = 0;
            int[] counts = new int[9];
            double sum = 0;
            for (int i = 0; i < n; i++) {
                int c = WolfForge.count(1, a / 10.0, roll);
                counts[c]++;
                sum += c;
                if (WolfForge.level(3, 1, a / 10.0, roll) == 3) top++;
            }
            check(counts[1] == 0 && counts[7] + counts[8] == 0 && counts[6] > 0, "affinity " + a + " gives 2 to 6");
            for (int c = 2; c <= 6; c++) check(c == 3 || counts[3] > counts[c], "affinity " + a + " mostly gives 3");
            checkClose(top / (double) n, .05 * a / 10, .003, "affinity " + a + " top level");
            check(sum / n > lastCount && top > lastTop, "affinity " + a + " beats the one below");
            if (a == 10) {
                checkClose(counts[2] / (double) n, .25, .01, "two at affinity 10");
                checkClose(counts[6] / (double) n, .04, .005, "six at affinity 10");
            }
            lastCount = sum / n;
            lastTop = top;
        }
    }

    private static void testBalanceAndLocalization() throws Exception {
        // Default 3.35.33 values
        WolfGear.resetDefaults();
        checkClose(WolfGear.biteBonus(1), 1.0, 1e-9, "Default bite I = 1.0");
        checkClose(WolfGear.biteBonus(3), 2.0, 1e-9, "Default bite III = 2.0");
        check(WolfGear.biteSlowTicks(1) == 12 && WolfGear.biteSlowTicks(3) == 20, "Default bite slowness = 12/20 ticks");
        checkClose(WolfGear.sprintBonus(3), 0.21, 1e-9, "Default sprint III = +21%");

        checkClose(WolfGear.resistToughnessPerLevel, 3.0, 1e-9, "Default resistance toughness = 3 per level");
        String oldConfig = "settings-version: 42\nequipment:\n  resistance-toughness-per-level: ";
        checkClose(new Settings(loadYaml(oldConfig + "2.0\n")).resistanceToughnessPerLevel, 3.0, 1e-9, "the old default toughness becomes 3");
        checkClose(new Settings(loadYaml(oldConfig + "1.5\n")).resistanceToughnessPerLevel, 1.5, 1e-9, "a chosen toughness is kept");
        checkClose(new Settings(loadYaml(oldConfig.replace("42", "43") + "2.0\n")).resistanceToughnessPerLevel, 2.0, 1e-9, "a new config can still ask for 2");

        // Mineral armor: a full player set's armor and a chestplate's durability
        int[][] stats = {{7, 0, 80}, {10, 0, 176}, {11, 0, 112}, {12, 0, 240}, {9, 0, 320}, {15, 0, 240}, {18, 2, 528}, {20, 3, 592}};
        // The enchantability of player armor. The two scute armors take no enchantments from the table.
        int[] affinity = {15, 8, 25, 12, 0, 9, 10, 15};
        check(stats.length == Armor.TIERS.size() && WolfForge.VANILLA.affinity() == 0, "every tier has a test");
        for (int i = 0; i < stats.length; i++) {
            Armor.Tier tier = Armor.TIERS.get(i);
            check(tier.armor() == stats[i][0] && tier.tough() == stats[i][1] && tier.durability() == stats[i][2], tier.name() + " armor stats");
            check(tier.affinity() == affinity[i], tier.name() + " affinity");
        }
        testAffinity();
        check(Armor.transferred(528, 1056, 528) == 264 && Armor.transferred(1343, 1344, 592) == 591, "old wear keeps its share and never breaks the armor");

        // Custom tuned balance
        Settings tuned = new Settings(loadYaml("""
            equipment:
              custom-enchantments-enabled: true
              bite-damage-base: 0.5
              bite-damage-per-level: 0.25
              bite-slowness-base-ticks: 10
              bite-slowness-per-level-ticks: 5
              sprint-speed-per-level: 0.05
            locale:
              language: en
              enchantment-names:
                bite: Fang
              armor-names:
                diamond: Mithril
            """));
        WolfGear.applySettings(tuned);
        LocaleText.applySettings(tuned);

        checkClose(WolfGear.biteBonus(3), 1.0, 1e-9, "Tuned bite III = 0.5 + 0.25*2 = 1.0");
        check(WolfGear.biteSlowTicks(3) == 20 && Armor.slowTicks(2) == 15, "Tuned slowness II = 15, III = 20");
        checkClose(WolfGear.sprintBonus(2), 0.10, 1e-9, "Tuned sprint II = +10%");
        check("Fang".equals(LocaleText.enchantmentName("bite")), "Custom enchantment override works");
        check("Sprint".equals(LocaleText.enchantmentName("sprint")), "English default enchantment name");
        check("Mithril Wolf Armor".equals(LocaleText.armorItemName("diamond", "다이아몬드")), "Custom English armor item name");
        check("Iron Wolf Armor".equals(LocaleText.armorItemName("iron", "철")), "English default armor item name");

        // Disable custom enchantments
        Settings noEnch = new Settings(loadYaml("equipment:\n  custom-enchantments-enabled: false\n"));
        WolfGear.applySettings(noEnch);
        checkClose(WolfGear.biteBonus(3), 0.0, 1e-9, "biteBonus=0 when custom enchantments disabled");
        check(WolfGear.biteSlowTicks(3) == 0, "biteSlowTicks=0 when custom enchantments disabled");
        checkClose(WolfGear.sprintBonus(3), 0.0, 1e-9, "sprintBonus=0 when custom enchantments disabled");

        check(WolfGear.mineralArmorEnabled && WolfGear.armorEnchantingEnabled, "Each equipment switch is independent");
        WolfGear.applySettings(new Settings(loadYaml("equipment:\n  mineral-armor-enabled: false\n")));
        check(!WolfGear.mineralArmorEnabled && WolfGear.armorEnchantingEnabled && WolfGear.customEnchantmentsEnabled, "Only mineral armor off");
        checkClose(WolfGear.biteBonus(3), 2.0, 1e-9, "Vanilla wolf armor keeps bite while mineral armor is off");
        WolfGear.applySettings(new Settings(loadYaml("equipment:\n  armor-enchanting-enabled: false\n")));
        check(WolfGear.mineralArmorEnabled && !WolfGear.armorEnchantingEnabled && WolfGear.customEnchantmentsEnabled, "Only enchanting off");
        for (int level = 0; level <= 3; level++) checkClose(Unbreaking.saves(level), new double[]{0, .2, 4 / 15., .3}[level], 1e-9, "Unbreaking " + level + " saves as on player armor");
        check(Unbreaking.spent(1000, 0) == 1000 && Unbreaking.spent(0, 3) == 0, "Nothing is saved without the enchantment");
        WolfGear.applySettings(new Settings(loadYaml("equipment:\n  unbreaking-as-armor: false\n")));
        check(WolfGear.mineralArmorEnabled && WolfGear.armorEnchantingEnabled && WolfGear.customEnchantmentsEnabled, "Only the odds of unbreaking change");
        for (int level = 0; level <= 3; level++) checkClose(Unbreaking.saves(level), level / (level + 1.0), 1e-9, "Unbreaking " + level + " saves as on a tool");

        // Bootstrap config reader
        FileConfiguration bootCfg = loadYaml("""
            compatibility:
              quiet-sound-variants: false
            locale:
              language: en
              enchantment-names:
                sprint: Dash
            """);
        LocaleText.BootstrapOptions opts = LocaleText.readBootstrapOptions(bootCfg);
        check(!opts.quietSoundVariants(), "Bootstrap reads quiet-sound-variants=false");
        check("en".equals(opts.language()), "Bootstrap reads language=en");
        check("Dash".equals(opts.enchantName("sprint")), "Bootstrap reads custom sprint override");
        check("Bite".equals(opts.enchantName("bite")), "Bootstrap falls back to English default");
        LocaleText.BootstrapOptions missingOpts = LocaleText.readBootstrapOptions((java.io.File) null);
        check(missingOpts.quietSoundVariants() && "ko".equals(missingOpts.language()),
                "Bootstrap safely defaults when data dir is absent");

        // Restore defaults
        WolfGear.resetDefaults();
        LocaleText.applySettings(new Settings(loadYaml("locale:\n  language: ko\n")));
        check("물어뜯기".equals(LocaleText.enchantmentName("bite")), "Restored Korean default enchantment name");
        check("다이아몬드 늑대 갑옷".equals(LocaleText.armorItemName("diamond", "다이아몬드")), "Restored Korean armor item name");
        System.out.println("[PASS] testBalanceAndLocalization");
    }

    private static void testAdminCommandsAndCleanup() throws Exception {
        TrailFang app = OBJENESIS.newInstance(TrailFang.class);
        setField(app, "pluginMeta", proxy(io.papermc.paper.plugin.configuration.PluginMeta.class, (m, a) -> switch (m) {
            case "getName" -> "TrailFang";
            case "namespace" -> "trailfang";
            case "getVersion" -> "3.36.0";
            default -> null;
        }));
        setField(app, "pets", new LinkedHashMap<UUID, Companion>());
        setField(app, "failed", new java.util.HashSet<UUID>());
        app.cfg = new Settings(loadYaml("locale:\n  language: ko\n"));
        app.tickSample = new TickSample(app, false);
        app.tickSample.ticked();
        LocaleText.applySettings(app.cfg);

        // Mock Bukkit server with 1 loaded wolf carrying 2 TrailFang attribute modifiers
        Map<NamespacedKey, AttributeModifier> speedMods = new HashMap<>();
        speedMods.put(WolfForge.SPRINT, new AttributeModifier(WolfForge.SPRINT, 0.14, AttributeModifier.Operation.MULTIPLY_SCALAR_1));
        Map<NamespacedKey, AttributeModifier> stepMods = new HashMap<>();
        NamespacedKey lowStep = new NamespacedKey("trailfang", "low_step");
        stepMods.put(lowStep, new AttributeModifier(lowStep, 0.4, AttributeModifier.Operation.ADD_NUMBER));

        AttributeInstance speedAttr = proxy(AttributeInstance.class, (m, a) -> switch (m) {
            case "getModifier" -> speedMods.get(a[0]);
            case "removeModifier" -> { speedMods.remove(a[0]); yield null; }
            default -> null;
        });
        AttributeInstance stepAttr = proxy(AttributeInstance.class, (m, a) -> switch (m) {
            case "getModifier" -> stepMods.get(a[0]);
            case "removeModifier" -> { stepMods.remove(a[0]); yield null; }
            default -> null;
        });
        Wolf w = proxy(Wolf.class, (m, a) -> switch (m) {
            case "getAttribute" -> a[0] == Attribute.MOVEMENT_SPEED ? speedAttr
                    : a[0] == Attribute.STEP_HEIGHT ? stepAttr : null;
            case "getSoundVariant" -> null;
            default -> null;
        });
        World mockWorld = proxy(World.class, (m, a) -> switch (m) {
            case "getEntitiesByClass" -> List.of(w);
            default -> List.of();
        });
        Server mockServer = proxy(Server.class, (m, a) -> switch (m) {
            case "getWorlds" -> List.of(mockWorld);
            case "getOnlinePlayers" -> List.of();
            default -> null;
        });
        Field serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        Object prevServer = serverField.get(null);
        serverField.set(null, mockServer);

        try {
            DummyCommand cmd = new DummyCommand(app);
            List<String> sent = new ArrayList<>();
            CommandSender opSender = proxy(CommandSender.class, (m, a) -> switch (m) {
                case "isOp" -> true;
                case "hasPermission" -> true;
                case "sendMessage" -> {
                    if (a[0] instanceof Component comp) {
                        sent.add(PlainTextComponentSerializer.plainText().serialize(comp));
                    }
                    yield null;
                }
                default -> null;
            });
            CommandSender guestSender = proxy(CommandSender.class, (m, a) -> switch (m) {
                case "isOp" -> false;
                case "hasPermission" -> false;
                case "sendMessage" -> {
                    if (a[0] instanceof Component comp) {
                        sent.add(PlainTextComponentSerializer.plainText().serialize(comp));
                    }
                    yield null;
                }
                default -> null;
            });
            CommandSourceStack opStack = proxy(CommandSourceStack.class, (m, a) -> "getSender".equals(m) ? opSender : null);
            CommandSourceStack guestStack = proxy(CommandSourceStack.class, (m, a) -> "getSender".equals(m) ? guestSender : null);

            // Tab completions
            Collection<String> rootSuggestions = cmd.suggest(opStack, new String[]{""});
            check(rootSuggestions.containsAll(List.of("wolves", "trust", "transfer", "status", "reload", "diagnostics", "cleanup", "dummy")),
                    "Admin root tab completions include player + admin subcommands");
            check(cmd.suggest(opStack, new String[]{"cleanup", "a"}).containsAll(List.of("all", "attributes")),
                    "Cleanup tab completions work");
            Collection<String> guestSuggestions = cmd.suggest(guestStack, new String[]{""});
            check(guestSuggestions.containsAll(List.of("wolves", "trust", "transfer"))
                    && !guestSuggestions.contains("status") && !guestSuggestions.contains("reload"),
                    "Regular players get only player QoL tab completions");

            // Permission denial
            sent.clear();
            cmd.execute(guestStack, new String[]{"status"});
            check(sent.size() == 1 && sent.getFirst().contains("권한"), "Non-OP sender rejected with localized message");

            // /tf status (ko)
            sent.clear();
            cmd.execute(opStack, new String[]{"status"});
            String statusText = String.join("\n", sent);
            check(statusText.contains("TrailFang v3.36.0") && statusText.contains("PlatformBridge"), "/tf status outputs summary");

            // /tf diagnostics (en)
            LocaleText.language = "en";
            sent.clear();
            cmd.execute(opStack, new String[]{"diagnostics"});
            String diagText = String.join("\n", sent);
            check(diagText.contains("TrailFang Diagnostics") && diagText.contains("CollisionPlane") && diagText.contains("EXTENDED_NAV"),
                    "/tf diagnostics outputs English report");

            // /tf cleanup erases nothing until the mode is named, and reputation only on the second call
            sent.clear();
            cmd.execute(opStack, new String[]{"cleanup"});
            check(sent.size() == 1 && sent.getFirst().contains("Usage") && !speedMods.isEmpty(), "/tf cleanup alone only explains itself");
            sent.clear();
            cmd.execute(opStack, new String[]{"cleanup", "standing"});
            cmd.execute(opStack, new String[]{"cleanup", "all"});
            check(sent.size() == 2 && sent.getLast().contains("again within 15s") && !speedMods.isEmpty(), "One mode does not confirm another");
            app.time += 301L;
            cmd.execute(opStack, new String[]{"cleanup", "all"});
            check(!speedMods.isEmpty(), "A late second call asks again");
            sent.clear();
            cmd.execute(opStack, new String[]{"cleanup", "all"});
            String cleanText = String.join("\n", sent);
            check(speedMods.isEmpty() && stepMods.isEmpty(), "/tf cleanup stripped both TrailFang attribute modifiers");
            check(cleanText.contains("removed 2 modifiers"), "/tf cleanup reported 2 removed modifiers");
        } finally {
            serverField.set(null, prevServer);
            LocaleText.language = "ko";
        }
        System.out.println("[PASS] testAdminCommandsAndCleanup");
    }

    @SuppressWarnings("deprecation")
    private static org.bukkit.inventory.ItemStack stack(Material mat) {
        return new org.bukkit.inventory.ItemStack() {
            @Override public Material getType() { return mat; }
            @Override public int getAmount() { return mat == Material.AIR ? 0 : 1; }
            @Override public boolean isEmpty() { return mat == Material.AIR; }
            @Override public boolean hasData(io.papermc.paper.datacomponent.DataComponentType type) { return false; }
        };
    }

    private static void testTwoTierInteractionGuard() throws Exception {
        PlatformBridge.resetDefaults();
        TrailFang app = OBJENESIS.newInstance(TrailFang.class);
        setField(app, "pluginMeta", proxy(io.papermc.paper.plugin.configuration.PluginMeta.class, (m, a) -> switch (m) {
            case "getName" -> "TrailFang";
            case "namespace" -> "trailfang";
            case "getVersion" -> "3.36.0";
            default -> null;
        }));
        setField(app, "pets", new LinkedHashMap<UUID, Companion>());
        app.cfg = new Settings(loadYaml("""
            interaction:
              sit-block-mode: usable-items
              include-offhand-usable: combat
            compatibility:
              passthrough-owner-use: true
            food:
              heal:
                COOKED_BEEF: 8
            """));
        PlatformBridge.applySettings(app.cfg);
        InteractionGuard guard = new InteractionGuard(app);

        UUID ownerId = new UUID(1, 1);
        UUID wolfId = new UUID(2, 2);
        final List<org.bukkit.entity.LivingEntity> around = new ArrayList<>();
        World mockWorld = proxy(World.class, (m, a) -> switch (m) {
            case "getUID" -> new UUID(3, 3);
            case "getNearbyLivingEntities" -> List.copyOf(around);
            default -> null;
        });

        final org.bukkit.inventory.ItemStack[] hands = new org.bukkit.inventory.ItemStack[]{stack(Material.DIAMOND_SWORD), stack(Material.AIR)};
        final boolean[] state = new boolean[]{false, false, false}; // [sneaking, wolfHurt, wolfBreedable]
        final int[] foodLevel = new int[]{20};
        final boolean[] growth = new boolean[]{false, false}; // [pup, ageLocked]
        final org.bukkit.entity.LivingEntity[] wolfTarget = new org.bukkit.entity.LivingEntity[]{null};

        org.bukkit.inventory.PlayerInventory inv = proxy(org.bukkit.inventory.PlayerInventory.class, (m, a) -> switch (m) {
            case "getItemInMainHand" -> hands[0];
            case "getItemInOffHand" -> hands[1];
            case "getItem" -> (a[0] instanceof Integer idx && idx == 2) ? stack(Material.BOW) : hands[0];
            default -> stack(Material.AIR);
        });
        org.bukkit.entity.Player owner = proxy(org.bukkit.entity.Player.class, (m, a) -> switch (m) {
            case "getUniqueId" -> ownerId;
            case "isOnline", "isValid" -> true;
            case "isDead" -> false;
            case "getGameMode" -> org.bukkit.GameMode.SURVIVAL;
            case "getWorld" -> mockWorld;
            case "getLocation" -> new Location(mockWorld, 0, 64, 0);
            case "getInventory" -> inv;
            case "isSneaking" -> state[0];
            case "getNoDamageTicks" -> 0;
            case "getFoodLevel" -> foodLevel[0];
            case "getHealth" -> 20.0;
            case "getAttribute" -> null;
            default -> null;
        });
        Wolf wolf = proxy(Wolf.class, (m, a) -> switch (m) {
            case "getUniqueId" -> wolfId;
            case "isTamed", "isValid", "canBreed" -> true;
            case "isAdult" -> !growth[0];
            case "getAgeLock" -> growth[1];
            case "isDead" -> false;
            case "getOwnerUniqueId" -> ownerId;
            case "getWorld" -> mockWorld;
            case "getLocation" -> new Location(mockWorld, 2, 64, 0);
            case "getHealth" -> state[1] ? 20.0 : 40.0;
            case "getAttribute" -> null;
            case "getAge" -> state[2] ? 0 : 6000;
            case "isLoveMode" -> false;
            case "getTarget" -> wolfTarget[0];
            case "getEquipment" -> null;
            default -> null;
        });
        Companion comp = OBJENESIS.newInstance(Companion.class);
        setField(comp, "app", app);
        setField(comp, "wolf", wolf);
        setField(comp, "ownerId", ownerId);
        setField(comp, "grudge", new Rules.Grudge());
        app.pets.put(wolfId, comp);

        Field serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        Object prevServer = serverField.get(null);
        serverField.set(null, proxy(Server.class, (m, a) -> "getPlayer".equals(m) && ownerId.equals(a[0]) ? owner : null));

        List<String> packets = new ArrayList<>();
        PlatformBridge.passthroughTestHook = (viewer, w, hide) -> {
            packets.add((hide ? "HIDE:" : "SHOW:") + w.getUniqueId());
            return true;
        };

        try {
            // Tier 1: Right-click usable items blocked
            for (Material usable : List.of(Material.BOW, Material.CROSSBOW, Material.TRIDENT, Material.SHIELD,
                    Material.GOLDEN_APPLE, Material.BREAD, Material.POTION, Material.SPLASH_POTION,
                    Material.ENDER_PEARL, Material.WIND_CHARGE, Material.GOAT_HORN, Material.WATER_BUCKET,
                    Material.FISHING_ROD, Material.SPYGLASS,
                    Material.WOODEN_SPEAR, Material.COPPER_SPEAR, Material.NETHERITE_SPEAR)) {
                check(guard.shouldBlockInteraction(owner, wolf, stack(usable), stack(Material.AIR), false),
                        "Blocks usable item: " + usable);
            }

            // Tier 1: Non-usable items & wolf utility items allowed
            for (Material allowed : List.of(Material.AIR, Material.DIAMOND_SWORD, Material.IRON_PICKAXE,
                    Material.FLINT_AND_STEEL, Material.FIRE_CHARGE, Material.BONE_MEAL, Material.BRUSH,
                    Material.FILLED_MAP, Material.LAVA_BUCKET, Material.COBBLESTONE, Material.TORCH, Material.TOTEM_OF_UNDYING,
                    Material.RED_DYE, Material.SHEARS, Material.LEAD, Material.NAME_TAG,
                    Material.WOLF_ARMOR, Material.ARMADILLO_SCUTE)) {
                check(!guard.shouldBlockInteraction(owner, wolf, stack(allowed), stack(Material.AIR), false),
                        "Allows non-usable or wolf utility item: " + allowed);
            }

            // Tier 1: PlayerInteractEntityEvent cancelled for BOTH HAND and OFF_HAND when main hand holds BOW
            hands[0] = stack(Material.BOW);
            hands[1] = stack(Material.AIR);
            var handEvent = new org.bukkit.event.player.PlayerInteractEntityEvent(owner, wolf, org.bukkit.inventory.EquipmentSlot.HAND);
            var offEvent = new org.bukkit.event.player.PlayerInteractEntityEvent(owner, wolf, org.bukkit.inventory.EquipmentSlot.OFF_HAND);
            guard.onInteract(handEvent);
            guard.onInteract(offEvent);
            check(handEvent.isCancelled() && offEvent.isCancelled(), "Both HAND and OFF_HAND events cancelled when holding BOW");

            // Tier 1: Wolf meat smart rules
            // a) Full HP + non-breedable -> BLOCK (player wants to eat steak)
            state[1] = false; state[2] = false;
            check(guard.shouldBlockInteraction(owner, wolf, stack(Material.COOKED_BEEF), stack(Material.AIR), false),
                    "Full-HP non-breedable wolf blocks steak so owner can eat");
            // b) Sneaking -> ALLOW (Pantry storage!)
            check(!guard.shouldBlockInteraction(owner, wolf, stack(Material.COOKED_BEEF), stack(Material.AIR), true),
                    "Sneaking with steak allowed for Pantry storage");
            // c) Injured wolf -> ALLOW (vanilla heal!)
            state[1] = true;
            check(!guard.shouldBlockInteraction(owner, wolf, stack(Material.COOKED_BEEF), stack(Material.AIR), false),
                    "Injured wolf allows steak for healing");
            // The rest of vanilla's wolf_food heals too, but never goes into the bag
            for (Material dish : List.of(Material.COD, Material.COOKED_SALMON, Material.PUFFERFISH, Material.RABBIT_STEW)) {
                state[1] = true;
                check(!guard.shouldBlockInteraction(owner, wolf, stack(dish), stack(Material.AIR), false), "Injured wolf allows " + dish);
                state[1] = false;
                check(guard.shouldBlockInteraction(owner, wolf, stack(dish), stack(Material.AIR), true), "Healthy wolf leaves " + dish + " to the owner");
                state[1] = true;
            }
            // d) Full HP + breedable out of combat -> ALLOW; in combat -> BLOCK
            state[1] = false; state[2] = true;
            check(!guard.shouldBlockInteraction(owner, wolf, stack(Material.COOKED_BEEF), stack(Material.AIR), false),
                    "Peaceful breedable wolf allows steak for breeding");
            wolfTarget[0] = owner; // simulate active combat
            check(guard.shouldBlockInteraction(owner, wolf, stack(Material.COOKED_BEEF), stack(Material.AIR), false),
                    "In-combat full-HP wolf blocks steak so owner can eat");
            wolfTarget[0] = null; state[2] = false;
            // e) A growing pup takes meat even at full health; one that stays small does not
            growth[0] = true;
            check(!guard.shouldBlockInteraction(owner, wolf, stack(Material.COOKED_BEEF), stack(Material.AIR), false),
                    "Full-HP pup allows steak so that it grows faster");
            growth[1] = true;
            check(guard.shouldBlockInteraction(owner, wolf, stack(Material.COOKED_BEEF), stack(Material.AIR), false),
                    "Age-locked pup does not waste steak");
            growth[0] = growth[1] = false;

            // Nearby monsters count only when they are after the owner or the pack and can see the owner
            final org.bukkit.entity.LivingEntity[] prey = new org.bukkit.entity.LivingEntity[]{null};
            final boolean[] sees = new boolean[]{true};
            around.add(proxy(org.bukkit.entity.Zombie.class, (m, a) -> switch (m) {
                case "getTarget" -> prey[0];
                case "hasLineOfSight" -> sees[0];
                default -> null;
            }));
            check(!guard.shouldBlockInteraction(owner, wolf, stack(Material.AIR), stack(Material.SHIELD), false),
                    "An idle zombie nearby does not stop sitting with an offhand shield");
            prey[0] = owner;
            check(guard.shouldBlockInteraction(owner, wolf, stack(Material.AIR), stack(Material.SHIELD), false),
                    "A zombie chasing the owner in sight raises the shield instead");
            sees[0] = false;
            check(!guard.shouldBlockInteraction(owner, wolf, stack(Material.AIR), stack(Material.SHIELD), false),
                    "A zombie behind a wall does not count");
            sees[0] = true;
            prey[0] = wolf;
            check(guard.isOwnerInCombat(owner, comp), "A monster after the owner's wolf counts as a fight");
            around.clear();

            // Tier 1: Offhand combat policy (Sword + Offhand Shield / Golden Apple)
            check(!guard.shouldBlockInteraction(owner, wolf, stack(Material.DIAMOND_SWORD), stack(Material.SHIELD), false),
                    "Peaceful Sword+Shield allows sitting wolf in COMBAT offhand mode");
            wolfTarget[0] = owner;
            check(guard.shouldBlockInteraction(owner, wolf, stack(Material.DIAMOND_SWORD), stack(Material.SHIELD), false),
                    "In-combat Sword+Shield blocks wolf interaction so shield raises");
            // Grooming: a sneaking brush or note block reaches the wolf even while the offhand shield would be raised
            for (Material tool : List.of(Material.BRUSH, Material.NOTE_BLOCK)) {
                check(!guard.shouldBlockInteraction(owner, wolf, stack(tool), stack(Material.SHIELD), true),
                        "Sneaking with " + tool + " reaches the wolf in combat");
                check(guard.shouldBlockInteraction(owner, wolf, stack(tool), stack(Material.SHIELD), false),
                        "Standing with " + tool + " still raises the shield in combat");
                check(Looks.handles(app.cfg, stack(tool)), tool + " changes looks by default");
            }
            check(!Looks.handles(app.cfg, stack(Material.JUKEBOX)) && !Looks.handles(app.cfg, stack(Material.AIR)), "Other items do not change looks");
            FileConfiguration plain = loadYaml("interaction:\n  brush-changes-coat: false\n");
            check(!Looks.handles(new Settings(plain), stack(Material.BRUSH)) && Looks.handles(new Settings(plain), stack(Material.NOTE_BLOCK)),
                    "Coat and voice are switched off separately");
            check(Looks.after(List.of("a", "b", "c"), "b").equals("c") && Looks.after(List.of("a", "b", "c"), "c").equals("a")
                    && Looks.after(List.of("a", "b", "c"), "gone").equals("a"), "Looks go around and survive an unknown one");
            wolfTarget[0] = null;
            foodLevel[0] = 14;
            check(guard.shouldBlockInteraction(owner, wolf, stack(Material.DIAMOND_SWORD), stack(Material.GOLDEN_APPLE), false),
                    "Hungry owner with offhand Golden Apple blocks wolf interaction");
            foodLevel[0] = 20;

            // Tier 2: OWNERUUID passthrough packet transitions
            hands[0] = stack(Material.DIAMOND_SWORD);
            hands[1] = stack(Material.AIR);
            guard.syncOwner(owner, hands[0], hands[1], false);
            check(packets.isEmpty() && guard.activeSpoofedCount() == 0, "No Tier 2 packet for sword");

            // Switch hotbar slot to slot 2 (BOW) -> immediate HIDE packet
            guard.onSlotChange(new org.bukkit.event.player.PlayerItemHeldEvent(owner, 0, 2));
            check(packets.equals(List.of("HIDE:" + wolfId)) && guard.activeSpoofedCount() == 1,
                    "Slot switch to BOW immediately sends HIDE packet");

            // Repeated sync while holding BOW -> no duplicate packet spam
            hands[0] = stack(Material.BOW);
            app.time = 4L;
            guard.sync();
            check(packets.size() == 1, "No duplicate HIDE packet on periodic sync");

            // Swap hands / switch back to sword -> immediate SHOW restore packet
            hands[0] = stack(Material.DIAMOND_SWORD);
            guard.syncOwner(owner, hands[0], hands[1], false);
            check(packets.equals(List.of("HIDE:" + wolfId, "SHOW:" + wolfId)) && guard.activeSpoofedCount() == 0,
                    "Switching back to sword sends SHOW restore packet");

            // Steak -> sneak toggle immediately restores ownership for Pantry
            packets.clear();
            hands[0] = stack(Material.COOKED_BEEF);
            guard.syncOwner(owner, hands[0], hands[1], false);
            check(packets.equals(List.of("HIDE:" + wolfId)), "Holding steak on full-HP wolf hides owner");
            guard.onToggleSneak(new org.bukkit.event.player.PlayerToggleSneakEvent(owner, true));
            check(packets.equals(List.of("HIDE:" + wolfId, "SHOW:" + wolfId)), "Sneaking with steak restores owner for Pantry");

            // Disable Tier 2 passthrough -> Tier 2 sends 0 packets, Tier 1 still blocks BOW!
            packets.clear();
            app.cfg = new Settings(loadYaml("""
                interaction:
                  sit-block-mode: usable-items
                compatibility:
                  passthrough-owner-use: false
                """));
            PlatformBridge.applySettings(app.cfg);
            check(PlatformBridge.stateOf(PlatformBridge.Capability.OWNER_PASSTHROUGH) == PlatformBridge.State.DISABLED,
                    "OWNER_PASSTHROUGH marked DISABLED when config false");
            hands[0] = stack(Material.BOW);
            guard.syncOwner(owner, hands[0], hands[1], false);
            check(packets.isEmpty(), "Zero Tier 2 packets sent when passthrough disabled");
            check(guard.shouldBlockInteraction(owner, wolf, hands[0], hands[1], false),
                    "Tier 1 still blocks BOW even when Tier 2 is disabled");
        } finally {
            guard.restoreAll();
            PlatformBridge.passthroughTestHook = null;
            PlatformBridge.resetDefaults();
            serverField.set(null, prevServer);
        }
        System.out.println("[PASS] testTwoTierInteractionGuard");
    }

    @SuppressWarnings("deprecation")
    private static org.bukkit.inventory.ItemStack mutableStack(Material mat, int initialAmount, Integer initialDamage) {
        final int[] amount = new int[]{initialAmount};
        final Integer[] damage = new Integer[]{initialDamage};
        return new org.bukkit.inventory.ItemStack() {
            @Override public Material getType() { return mat; }
            @Override public int getAmount() { return amount[0]; }
            @Override public void setAmount(int a) { amount[0] = a; }
            @Override public int getMaxStackSize() { return 64; }
            @Override public boolean isEmpty() { return mat == Material.AIR || amount[0] <= 0; }
            @Override public boolean isSimilar(org.bukkit.inventory.ItemStack o) { return o != null && o.getType() == mat; }
            @Override public org.bukkit.inventory.ItemStack asQuantity(int qty) { return mutableStack(mat, qty, damage[0]); }
            @Override public org.bukkit.inventory.ItemStack clone() { return mutableStack(mat, amount[0], damage[0]); }
            @Override public byte[] serializeAsBytes() { return new byte[]{(byte) mat.ordinal(), (byte) amount[0]}; }
            @SuppressWarnings("unchecked")
            @Override public <T> T getData(io.papermc.paper.datacomponent.DataComponentType.Valued<T> type) {
                if (type == io.papermc.paper.datacomponent.DataComponentTypes.DAMAGE) return (T) damage[0];
                if (type == io.papermc.paper.datacomponent.DataComponentTypes.EQUIPPABLE && mat == Material.WOLF_ARMOR) {
                    return (T) proxy(io.papermc.paper.datacomponent.item.Equippable.class,
                        (em, ea) -> "assetId".equals(em) ? NamespacedKey.minecraft("armadillo_scute") : null);
                }
                return null;
            }
            @Override public <T> void setData(io.papermc.paper.datacomponent.DataComponentType.Valued<T> type, T val) {
                if (type == io.papermc.paper.datacomponent.DataComponentTypes.DAMAGE && val instanceof Integer d) {
                    damage[0] = d;
                }
            }
            @Override public boolean hasData(io.papermc.paper.datacomponent.DataComponentType type) {
                return type == io.papermc.paper.datacomponent.DataComponentTypes.DAMAGE && damage[0] != null;
            }
        };
    }

    private static void testPackSupplyAndPlayerCommands() throws Exception {
        Path tmpDir = Files.createTempDirectory("tf-trust-test");
        Path trustFile = tmpDir.resolve("trust.txt");
        TrailFang app = OBJENESIS.newInstance(TrailFang.class);
        setField(app, "pluginMeta", proxy(io.papermc.paper.plugin.configuration.PluginMeta.class, (m, a) -> switch (m) {
            case "getName" -> "TrailFang";
            case "namespace" -> "trailfang";
            case "getVersion" -> "3.36.0";
            default -> null;
        }));
        setField(app, "pets", new LinkedHashMap<UUID, Companion>());
        setField(app, "failed", new java.util.HashSet<UUID>());
        app.cfg = new Settings(loadYaml("""
            food:
              capacity: 32
              heal:
                COOKED_BEEF: 8
            """));
        app.trust = new TrustList(app, trustFile);
        app.armor = OBJENESIS.newInstance(Armor.class);
        setField(app.armor, "app", app);
        app.dummies = OBJENESIS.newInstance(DummyOwner.class);
        setField(app.dummies, "app", app);
        setField(app, "contact", new OwnerContact(app));
        Visuals vis = OBJENESIS.newInstance(Visuals.class);
        setField(vis, "app", app);
        setField(vis, "loaded", new HashMap<>());
        setField(vis, "dirty", new java.util.LinkedHashSet<>());
        setField(vis, "overrides", new HashMap<>());
        setField(app, "visuals", vis);
        setField(app, "logger", java.util.logging.Logger.getAnonymousLogger());
        setField(app, "dataFolder", tmpDir.toFile());
        app.wild = new Wild(app);
        app.grudgeKey = NamespacedKey.fromString("trailfang:grudge");
        app.waryKey = NamespacedKey.fromString("trailfang:wary");
        app.sitHomeKey = NamespacedKey.fromString("trailfang:sit_home");
        app.bagKey = NamespacedKey.fromString("trailfang:bag");
        app.foodKey = NamespacedKey.fromString("trailfang:food");
        app.swordKey = NamespacedKey.fromString("trailfang:sword");
        app.burnKey = NamespacedKey.fromString("trailfang:burn");
        app.quietKey = NamespacedKey.fromString("trailfang:quiet");
        app.lockKey = NamespacedKey.fromString("trailfang:lock");
        app.dummyKey = NamespacedKey.fromString("trailfang:dummy");
        app.goalKey = com.destroystokyo.paper.entity.ai.GoalKey.of(Wolf.class, NamespacedKey.fromString("trailfang:track"));
        app.pvpGoalKey = com.destroystokyo.paper.entity.ai.GoalKey.of(Wolf.class, NamespacedKey.fromString("trailfang:pvp"));
        app.time = 100L;

        UUID ownerId = new UUID(10, 1);
        UUID friendId = new UUID(10, 2);
        UUID wolf1Id = new UUID(20, 1);
        UUID wolf2Id = new UUID(20, 2);
        UUID wolf3Id = new UUID(20, 3);
        UUID unloadedId = new UUID(20, 99);
        UUID worldId = new UUID(30, 1);

        // 1. TrustList persistence & reload
        check(app.trust.add(ownerId, friendId, "BestFriend"), "TrustList.add succeeds");
        check(app.trust.isTrusted(ownerId, friendId), "Friend is trusted");
        check(friendId.equals(app.trust.findTrustedByName(ownerId, "bestfriend")), "Case-insensitive name lookup works");
        TrustList reloaded = new TrustList(app, trustFile);
        check(reloaded.isTrusted(ownerId, friendId) && reloaded.list(ownerId).size() == 1, "TrustList persisted to disk & reloaded");

        java.util.Set<NamespacedKey> pdcRemoved = new java.util.HashSet<>();
        org.bukkit.persistence.PersistentDataContainer pdc = proxy(org.bukkit.persistence.PersistentDataContainer.class, (m, a) -> switch (m) {
            case "getOrDefault" -> a[2];
            case "remove" -> { if (a[0] instanceof NamespacedKey k) pdcRemoved.add(k); yield null; }
            default -> null;
        });
        List<org.bukkit.Particle> particles = new ArrayList<>();
        final int[] chips = new int[1];
        World world = proxy(World.class, (m, a) -> switch (m) {
            case "getUID" -> worldId;
            case "getName" -> "world";
            case "getGameTime", "getFullTime" -> 100L;
            case "getPersistentDataContainer" -> pdc;
            case "playSound" -> null;
            case "spawnParticle" -> { particles.add((org.bukkit.Particle) a[0]); yield null; }
            default -> null;
        });

        // 2. Pack round-robin feed & armor repair test setup
        org.bukkit.inventory.ItemStack[] ownerHand = new org.bukkit.inventory.ItemStack[]{mutableStack(Material.COOKED_BEEF, 6, null)};
        org.bukkit.inventory.PlayerInventory ownerInv = proxy(org.bukkit.inventory.PlayerInventory.class, (m, a) -> switch (m) {
            case "getItemInMainHand" -> ownerHand[0];
            case "getStorageContents" -> new org.bukkit.inventory.ItemStack[]{mutableStack(Material.DIRT, 64, null)};
            case "getMaxStackSize" -> 64;
            case "setItem" -> { ownerHand[0] = (org.bukkit.inventory.ItemStack) a[1]; yield null; }
            default -> null;
        });

        List<String> ownerMsgs = new ArrayList<>();
        List<String> ownerBars = new ArrayList<>();
        List<String> friendMsgs = new ArrayList<>();
        final org.bukkit.entity.Entity[] lookedAt = new org.bukkit.entity.Entity[]{null};
        final boolean[] ownerSneaking = new boolean[]{false};
        org.bukkit.entity.Player owner = proxy(org.bukkit.entity.Player.class, (m, a) -> switch (m) {
            case "getUniqueId" -> ownerId;
            case "getName" -> "OwnerPlayer";
            case "spawnParticle" -> { chips[0]++; yield null; }
            case "isOnline", "isValid" -> true;
            case "isSneaking" -> ownerSneaking[0];
            case "isDead", "isOp" -> false;
            case "hasPermission" -> false;
            case "getGameMode" -> org.bukkit.GameMode.SURVIVAL;
            case "getWorld" -> world;
            case "getLocation" -> new Location(world, 0, 64, 0);
            case "getInventory" -> ownerInv;
            case "getTargetEntity" -> lookedAt[0];
            case "playSound", "swingMainHand", "swingOffHand" -> null;
            case "sendActionBar" -> {
                if (a[0] instanceof Component c) ownerBars.add(PlainTextComponentSerializer.plainText().serialize(c));
                yield null;
            }
            case "sendMessage" -> {
                if (a[0] instanceof Component c) ownerMsgs.add(PlainTextComponentSerializer.plainText().serialize(c));
                yield null;
            }
            default -> null;
        });
        org.bukkit.entity.Player friend = proxy(org.bukkit.entity.Player.class, (m, a) -> switch (m) {
            case "getUniqueId" -> friendId;
            case "getName" -> "BestFriend";
            case "isOnline", "isValid" -> true;
            case "isDead", "isInvulnerable", "isMarkedInvulnerable", "isAlliedTo" -> false;
            case "getGameMode" -> org.bukkit.GameMode.SURVIVAL;
            case "getWorld" -> world;
            case "getLocation" -> new Location(world, 3, 64, 0);
            case "playSound" -> null;
            case "sendMessage" -> {
                if (a[0] instanceof Component c) friendMsgs.add(PlainTextComponentSerializer.plainText().serialize(c));
                yield null;
            }
            default -> null;
        });

        AtomicInteger glowingCalls = new AtomicInteger();
        final UUID[] w1Owner = new UUID[]{ownerId};
        Wolf[] wolves = new Wolf[3];
        Companion[] comps = new Companion[3];
        org.bukkit.inventory.ItemStack[] wolfArmors = new org.bukkit.inventory.ItemStack[]{
            mutableStack(Material.WOLF_ARMOR, 1, 20),
            mutableStack(Material.WOLF_ARMOR, 1, 8),
            null
        };
        int[] initialBags = new int[]{0, 2, 5};
        final boolean[] pup = new boolean[3];
        UUID[] wids = new UUID[]{wolf1Id, wolf2Id, wolf3Id};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            org.bukkit.inventory.EntityEquipment eq = proxy(org.bukkit.inventory.EntityEquipment.class, (m, a) -> switch (m) {
                case "getItem" -> a[0] == org.bukkit.inventory.EquipmentSlot.BODY ? wolfArmors[idx] : null;
                case "setItem" -> {
                    if (a[0] == org.bukkit.inventory.EquipmentSlot.BODY) {
                        wolfArmors[idx] = (org.bukkit.inventory.ItemStack) a[1];
                    }
                    yield null;
                }
                default -> null;
            });
            com.destroystokyo.paper.entity.Pathfinder dummyNav = proxy(com.destroystokyo.paper.entity.Pathfinder.class, (m, a) -> null);
            wolves[i] = proxy(Wolf.class, (m, a) -> switch (m) {
                case "getUniqueId" -> wids[idx];
                case "getCollarColor" -> org.bukkit.DyeColor.RED;
                case "isTamed", "isValid", "hasAI", "isAware" -> true;
                case "isAdult" -> !pup[idx];
                case "isDead", "isSitting", "isSilent", "isLeashed", "isInsideVehicle" -> false;
                case "getPassengers", "getTrackedBy", "getNearbyEntities" -> List.of();
                case "getPathfinder" -> dummyNav;
                case "getBoundingBox" -> new BoundingBox(idx + 0.5, 64, -0.5, idx + 1.5, 65, 0.5);
                case "getOwnerUniqueId" -> idx == 0 ? w1Owner[0] : ownerId;
                case "setOwner" -> {
                    if (idx == 0 && a[0] instanceof org.bukkit.entity.AnimalTamer t) w1Owner[0] = t.getUniqueId();
                    yield null;
                }
                case "getWorld" -> world;
                case "getLocation" -> new Location(world, idx + 1, 64, 0);
                case "getHeight" -> 0.85;
                case "getHealth" -> 30.0;
                case "getSoundPitch" -> 1.0F;
                case "getEquipment" -> eq;
                case "getAttribute", "customName", "getTarget" -> null;
                case "getPersistentDataContainer" -> pdc;
                case "addPotionEffect" -> { glowingCalls.incrementAndGet(); yield true; }
                case "setTarget", "setAngry", "setSitting" -> null;
                default -> null;
            });
            Companion c = OBJENESIS.newInstance(Companion.class);
            setField(c, "app", app);
            setField(c, "wolf", wolves[i]);
            setField(c, "ownerId", ownerId);
            setField(c, "grudge", new Rules.Grudge());
            setField(c, "pursuit", new Pursuit());
            Motion m0 = OBJENESIS.newInstance(Motion.class);
            setField(m0, "app", app);
            setField(m0, "fall", OBJENESIS.newInstance(Fall.class));
            setField(c, "motion", m0);
            setField(c, "diving", new Diving());
            setField(c, "hop", new WaterHop());
            setField(c, "rest", new Rest());
            setField(c, "care", new WolfCare(c));
            Pantry bag = OBJENESIS.newInstance(Pantry.class);
            setField(bag, "pet", c);
            List<org.bukkit.inventory.ItemStack> bagItems = new ArrayList<>();
            if (initialBags[i] > 0) bagItems.add(mutableStack(Material.COOKED_BEEF, initialBags[i], null));
            setField(bag, "items", bagItems);
            setField(c, "bag", bag);
            comps[i] = c;
            app.pets.put(wids[i], c);
        }

        // Mock Roster with 1 unloaded wolf
        Roster roster = OBJENESIS.newInstance(Roster.class);
        Map<UUID, Roster.Entry> rIdx = new LinkedHashMap<>();
        Map<UUID, java.util.Set<UUID>> rByOwner = new HashMap<>();
        rIdx.put(unloadedId, new Roster.Entry(ownerId, new Roster.Region(worldId, 10, -5), false, 4, "보리"));
        rByOwner.put(ownerId, new java.util.LinkedHashSet<>(List.of(unloadedId)));
        setField(roster, "app", app);
        setField(roster, "index", rIdx);
        setField(roster, "byOwner", rByOwner);
        setField(roster, "missing", new HashMap<>());
        app.roster = roster;
        setField(roster, "seats", new SeatRecall(app));

        com.destroystokyo.paper.entity.ai.MobGoals mobGoals = proxy(com.destroystokyo.paper.entity.ai.MobGoals.class, (m, a) -> switch (m) {
            case "getAllGoals", "getRunningGoals" -> List.of();
            default -> null;
        });
        Server mockServer = proxy(Server.class, (m, a) -> switch (m) {
            case "getPlayerExact" -> "BestFriend".equalsIgnoreCase((String) a[0]) ? friend : null;
            case "getPlayer" -> friendId.equals(a[0]) ? friend : ownerId.equals(a[0]) ? owner : null;
            case "getOnlinePlayers" -> List.of(owner, friend);
            case "getWorld" -> worldId.equals(a[0]) ? world : null;
            case "getWorlds" -> List.of(world);
            case "getMobGoals" -> mobGoals;
            default -> null;
        });
        setField(app, "server", mockServer);
        Field serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        Object prevServer = serverField.get(null);
        serverField.set(null, mockServer);

        try {
            // Sneak + Right-click feeds one steak per wolf and click (6 steaks across bags [0, 2, 5])
            Forage forage = OBJENESIS.newInstance(Forage.class);
            setField(forage, "app", app);
            setField(forage, "lastSupplyTick", new HashMap<UUID, Long>());
            setField(forage, "nextHint", new HashMap<UUID, Long>());
            ownerHand[0] = mutableStack(Material.AIR, 0, null);
            forage.sneak(new org.bukkit.event.player.PlayerToggleSneakEvent(owner, true));
            check(chips[0] == 0, "Sneaking empty-handed shows no food on wolves that are not eating");
            ownerHand[0] = mutableStack(Material.ARMADILLO_SCUTE, 3, null);
            forage.sneak(new org.bukkit.event.player.PlayerToggleSneakEvent(owner, true));
            check(chips[0] == 2, "Holding scutes shows chips on the two wolves whose armor is damaged");
            forage.sneak(new org.bukkit.event.player.PlayerToggleSneakEvent(owner, true));
            check(chips[0] == 2, "Sneaking again right away shows nothing new");
            app.time += 60L;
            ownerHand[0] = mutableStack(Material.COOKED_BEEF, 6, null);
            pup[1] = true;
            forage.sneak(new org.bukkit.event.player.PlayerToggleSneakEvent(owner, true));
            check(chips[0] == 2 && particles.isEmpty(), "Holding food shows no food on wolves that are not eating");
            ownerSneaking[0] = true;
            var pupEvt = new org.bukkit.event.player.PlayerInteractEntityEvent(owner, wolves[1], org.bukkit.inventory.EquipmentSlot.HAND);
            forage.hand(pupEvt);
            check(!pupEvt.isCancelled() && comps[1].bag.count() == 2 && ownerHand[0].getAmount() == 6,
                    "Sneak-feeding a pup is left to vanilla and never fills its bag");
            pup[1] = false;
            ownerSneaking[0] = true;
            var feedHandEvt = new org.bukkit.event.player.PlayerInteractEntityEvent(owner, wolves[0], org.bukkit.inventory.EquipmentSlot.HAND);
            var feedOffEvt = new org.bukkit.event.player.PlayerInteractEntityEvent(owner, wolves[0], org.bukkit.inventory.EquipmentSlot.OFF_HAND);
            forage.hand(feedHandEvt);
            forage.hand(feedOffEvt);
            check(feedHandEvt.isCancelled() && feedOffEvt.isCancelled(),
                    "Sneak + Right-click bulk feed cancels BOTH HAND and follow-up OFF_HAND");
            check(comps[0].bag.count() == 1 && comps[1].bag.count() == 3 && comps[2].bag.count() == 6 && ownerHand[0].getAmount() == 3,
                    "One click gives one steak to each wolf and keeps the rest of the stack");
            app.time++;
            ownerHand[0] = mutableStack(Material.COOKED_BEEF, 2, null);
            forage.hand(feedHandEvt = new org.bukkit.event.player.PlayerInteractEntityEvent(owner, wolves[0], org.bukkit.inventory.EquipmentSlot.HAND));
            check(comps[0].bag.count() == 2 && comps[1].bag.count() == 4 && comps[2].bag.count() == 6,
                    "A short stack goes to the emptiest bags first");
            check(ownerHand[0] == null || ownerHand[0].isEmpty(), "Deducted the last steaks from owner hand");
            check(particles.contains(org.bukkit.Particle.HAPPY_VILLAGER), "Fed wolves show happy particles");

            // Lowering the capacity reaches wolves that are already out; a full bag takes nothing
            Settings roomy = app.cfg;
            List<?> kept = List.copyOf(comps[0].bag.all());
            Field itemsField = Pantry.class.getDeclaredField("items");
            itemsField.setAccessible(true);
            @SuppressWarnings("unchecked")
            List<org.bukkit.inventory.ItemStack> first = (List<org.bukkit.inventory.ItemStack>) itemsField.get(comps[0].bag);
            app.cfg = new Settings(loadYaml("food:\n  capacity: 2\n  heal:\n    COOKED_BEEF: 8\n    ROTTEN_FLESH: 4\n"));
            first.clear();
            first.add(mutableStack(Material.ROTTEN_FLESH, 2, null));
            app.time++;
            ownerHand[0] = mutableStack(Material.COOKED_BEEF, 5, null);
            forage.hand(new org.bukkit.event.player.PlayerInteractEntityEvent(owner, wolves[0], org.bukkit.inventory.EquipmentSlot.HAND));
            check(comps[0].bag.count() == 2 && first.getFirst().getType() == Material.ROTTEN_FLESH && ownerHand[0].getAmount() == 5,
                    "A full bag keeps what it has");
            check(comps[1].bag.count() == 4 && comps[2].bag.count() == 6, "Bags above the new capacity keep their food and take no more");
            app.cfg = roomy;
            first.clear();
            for (Object o : kept) first.add((org.bukkit.inventory.ItemStack) o);
            app.time++;
            particles.clear();
            ownerHand[0] = mutableStack(Material.AIR, 0, null);
            forage.hand(new org.bukkit.event.player.PlayerInteractEntityEvent(owner, wolves[0], org.bukkit.inventory.EquipmentSlot.HAND));
            check(particles.equals(List.of(org.bukkit.Particle.SMOKE)) && comps[0].bag.count() == 2,
                    "A full inventory is answered with smoke and the food stays in the bag");

            // Check Armor.isAnyRepairMaterial + Sneak + Right-click bulk repair (3 scutes across dmg [20, 8] -> [4, 0])
            check(Armor.isAnyRepairMaterial(Material.ARMADILLO_SCUTE) && Armor.isAnyRepairMaterial(Material.DIAMOND)
                    && Armor.isAnyRepairMaterial(Material.NETHERITE_INGOT) && !Armor.isAnyRepairMaterial(Material.STICK),
                    "Armor.isAnyRepairMaterial matches scute + mineral materials only");
            app.time++;
            ownerHand[0] = mutableStack(Material.ARMADILLO_SCUTE, 3, null);
            var repHandEvt = new org.bukkit.event.player.PlayerInteractEntityEvent(owner, wolves[2], org.bukkit.inventory.EquipmentSlot.HAND);
            var repOffEvt = new org.bukkit.event.player.PlayerInteractEntityEvent(owner, wolves[2], org.bukkit.inventory.EquipmentSlot.OFF_HAND);
            forage.hand(repHandEvt);
            forage.hand(repOffEvt);
            check(repHandEvt.isCancelled() && repOffEvt.isCancelled(),
                    "Sneak + Right-click bulk repair cancels BOTH HAND and follow-up OFF_HAND");
            check(Integer.valueOf(4).equals(wolfArmors[0].getData(io.papermc.paper.datacomponent.DataComponentTypes.DAMAGE))
                    && Integer.valueOf(0).equals(wolfArmors[1].getData(io.papermc.paper.datacomponent.DataComponentTypes.DAMAGE)),
                    "Worst-damaged armor repaired 20->12->4 and second armor repaired 8->0 via Sneak + Right-click");
            check(ownerHand[0] == null || ownerHand[0].isEmpty(), "Deducted all 3 scutes from owner hand");
            check(ownerBars.isEmpty(), "Feeding, withdrawing and repairing never write to the action bar");
            ownerSneaking[0] = false;

            // InteractionGuard allows Sneak + Right-click with repair material even with offhand shield in combat
            InteractionGuard guardCheck = new InteractionGuard(app);
            check(!guardCheck.shouldBlockInteraction(owner, wolves[2], mutableStack(Material.DIAMOND, 2, null), mutableStack(Material.SHIELD, 1, null), true),
                    "InteractionGuard allows Sneak + Right-click repair material even with offhand shield");

            // /tf wolves (lists 3 loaded + 1 unloaded + applies GLOWING to nearby loaded wolves)
            DummyCommand cmd = new DummyCommand(app);
            CommandSourceStack ownerStack = proxy(CommandSourceStack.class, (m, a) -> "getSender".equals(m) ? owner : null);
            ownerMsgs.clear();
            cmd.execute(ownerStack, new String[]{"wolves"});
            String wolvesOut = String.join("\n", ownerMsgs);
            check(wolvesOut.contains("총 4마리") && wolvesOut.contains("로드 3") && wolvesOut.contains("언로드 1"),
                    "/tf wolves reports 3 loaded + 1 unloaded wolves");
            check(wolvesOut.contains("보리 [") && wolvesOut.contains("(~168, ~72, ~-72)"), "/tf wolves shows the name and height of an unloaded wolf");
            check(wolvesOut.lines().filter(l -> l.contains("[부르기]")).count() == 1 && wolvesOut.lines().anyMatch(l -> l.startsWith("보리 [") && l.endsWith("[부르기]")),
                    "/tf wolves offers to call the unloaded wolf, not those that already stand beside the owner");
            check(cmd.suggest(ownerStack, new String[]{"wolves", "call", ""}).equals(List.of(unloadedId.toString().substring(0, 8), "all"))
                    && !cmd.suggest(ownerStack, new String[]{""}).contains("recall"), "Calling is completed after /tf wolves, not as a command of its own");
            check(glowingCalls.get() == 3, "/tf wolves applied 5s GLOWING ping to all 3 nearby wolves");
            ownerMsgs.clear();
            cmd.wolves().execute(ownerStack, new String[0]);
            check(String.join("\n", ownerMsgs).equals(wolvesOut), "/wolves prints the list of /tf wolves");
            check(cmd.wolves().suggest(ownerStack, new String[0]).equals(List.of("detail", "call"))
                    && cmd.wolves().suggest(ownerStack, new String[]{"call", "a"}).equals(List.of("all")), "/wolves completes like /tf wolves");

            // /tf trust remove + add + forgive
            ownerMsgs.clear();
            cmd.execute(ownerStack, new String[]{"trust", "remove", "BestFriend"});
            check(!app.trust.isTrusted(ownerId, friendId), "/tf trust remove removes trusted friend");
            comps[0].grudge.foes.add(friendId);
            ownerMsgs.clear();
            cmd.execute(ownerStack, new String[]{"trust", "add", "BestFriend"});
            check(app.trust.isTrusted(ownerId, friendId) && !comps[0].grudge.foes.contains(friendId),
                    "/tf trust add trusts friend and immediately clears grudge");
            check(ownerMsgs.isEmpty() && friendMsgs.isEmpty() && particles.contains(org.bukkit.Particle.HEART),
                    "Trusting an online friend shows hearts instead of text");
            check(!Reputation.guard(comps[0], friend), "Reputation.guard excludes trusted friend");

            // /tf transfer 2-step confirmation flow (1st prompts, 2nd executes transfer & clears grudge)
            lookedAt[0] = wolves[0];
            comps[0].grudge.foes.add(new UUID(99, 99));
            ownerMsgs.clear();
            cmd.execute(ownerStack, new String[]{"transfer", "BestFriend"});
            check(w1Owner[0].equals(ownerId) && String.join("\n", ownerMsgs).contains("15초"),
                    "1st /tf transfer prompts 15s confirmation without changing owner");
            ownerMsgs.clear();
            friendMsgs.clear();
            particles.clear();
            pdcRemoved.clear();
            cmd.execute(ownerStack, new String[]{"transfer", "BestFriend"});
            Companion transferred = app.pet(wolves[0]);
            check(w1Owner[0].equals(friendId) && transferred != null && friendId.equals(transferred.ownerId),
                    "2nd /tf transfer transfers ownership to BestFriend and re-tracks under new owner");
            check(!transferred.paused && !app.failed.contains(wolves[0].getUniqueId())
                    && transferred.ownedBy(friend) && !transferred.ownedBy(owner),
                    "Transfer completes tracking and only the new owner can direct this wolf");
            check(pdcRemoved.contains(app.grudgeKey) && pdcRemoved.contains(app.waryKey)
                    && pdcRemoved.contains(app.sitHomeKey) && !pdcRemoved.contains(app.bagKey),
                    "Transfer clears old grudge/wary/sitHome keys while keeping pantry bagKey intact");
            check(friendMsgs.isEmpty() && ownerMsgs.isEmpty() && particles.contains(org.bukkit.Particle.HEART),
                    "Transfer is confirmed by hearts, not text");
        } finally {
            serverField.set(null, prevServer);
            Files.deleteIfExists(trustFile);
            Files.deleteIfExists(tmpDir);
        }
        System.out.println("[PASS] testPackSupplyAndPlayerCommands");
    }

    private static void testGrudgesFade() {
        UUID foe = new UUID(7, 7);
        var far = new Rules.Grudge();
        far.makeHostile(foe, 0L);
        check(!far.decay(5999L, java.util.Set.of()) && far.foes.contains(foe), "Hostility holds for five minutes");
        check(far.decay(6000L, java.util.Set.of()) && !far.foes.contains(foe) && far.wary.containsKey(foe),
                "Hostility ends after five minutes even when the foe is far away");
        far.makeHostile(foe, 7000L);
        far.decay(12_900L, java.util.Set.of(foe));
        check(!far.decay(13_000L, java.util.Set.of()) && far.foes.contains(foe), "An ongoing fight keeps hostility fresh");

        // Food: 4 steaks (1600 ticks each), only after ten seconds without an attack
        var fed = new Rules.Grudge();
        fed.makeHostile(foe, 100L);
        check(fed.appease(foe, 299L, 8.0) == 0, "Food is refused right after an attack");
        check(fed.appease(foe, 300L, 8.0) == 1 && fed.appease(foe, 301L, 8.0) == 1, "Food is accepted after a truce");
        fed.harm(foe, 320L);
        check(fed.appease(foe, 321L, 8.0) == 0, "Attacking again breaks the truce");
        int meals = 0, result;
        do { fed.decay(600L + meals, java.util.Set.of(foe)); result = fed.appease(foe, 600L + meals, 8.0); meals++; } while (result == 1);
        check(result == 2 && meals == 4 && !fed.foes.contains(foe) && fed.wary.containsKey(foe),
                "Four steaks end hostility even while the wolf still chases, and earlier food is forgotten");

        // Saving: time passes while the wolf is unloaded, and older data still loads
        var saved = new Rules.Grudge();
        saved.makeHostile(foe, 0L);
        String row = saved.encodeHostile(1000L, 500L);
        var soon = new Rules.Grudge();
        soon.loadHostile(row, 50L, 600L);
        check(soon.foes.contains(foe) && soon.hostileUntil.get(foe) == 50L + 5000L - 2000L, "100 s unloaded removes 2000 ticks");
        var later = new Rules.Grudge();
        later.loadHostile(row, 50L, 500L + 300L);
        check(later.foes.isEmpty() && later.wary.get(foe) == 50L + 24_000L - 1000L, "An expired foe loads as suspect");
        var forgotten = new Rules.Grudge();
        forgotten.loadHostile(row, 50L, 500L + 86_400L);
        check(forgotten.foes.isEmpty() && forgotten.wary.isEmpty(), "After a day nothing is left");
        var old = new Rules.Grudge();
        old.loadHostile(foe + ":1234", 10L);
        old.loadWary(new UUID(7, 8) + ":99,broken:row", 10L);
        check(old.hostileUntil.get(foe) == 1244L && old.wary.get(new UUID(7, 8)) == 109L, "Data saved before 3.39.0 still loads");
        System.out.println("[PASS] testGrudgesFade");
    }

    private static void testGuestsAreOnlyWarned() throws Exception {
        for (int score : new int[]{-9, 0, 7, 8, 23}) for (boolean repeated : new boolean[]{false, true}) {
            var d = HouseRules.decide(HouseRules.Act.LINGER, score, repeated);
            check(d.response() == HouseRules.Response.WARN && d.cost() == 0, "A lingering guest is only warned at score " + score);
        }
        var shove = HouseRules.decide(HouseRules.Act.SHOVE, 0, true);
        check(shove.response() == HouseRules.Response.NOTICE && shove.cost() > 0, "Pushing a guard about again and again costs standing, but no fight");
        check(HouseRules.decide(HouseRules.Act.SHOVE, -12, true).response() == HouseRules.Response.NUDGE, "Someone who does not stop pushing gets a nip");
        check(HouseRules.decide(HouseRules.Act.SHOVE, 40, true).cost() == 0, "A trusted friend may squeeze past");
        check(HouseRules.decide(HouseRules.Act.LINGER, -20, true).response() == HouseRules.Response.NUDGE, "A known troublemaker gets one nip");
        check(HouseRules.decide(HouseRules.Act.LINGER, -40, false).response() == HouseRules.Response.DEFEND, "A dangerous visitor is still driven out");
        check(HouseRules.decide(HouseRules.Act.TAKE, 0, true).response() == HouseRules.Response.DEFEND, "Repeated theft is still defended");

        TrailFang app = OBJENESIS.newInstance(TrailFang.class);
        setField(app, "pluginMeta", proxy(io.papermc.paper.plugin.configuration.PluginMeta.class, (m, a) -> switch (m) {
            case "getName" -> "TrailFang";
            case "namespace" -> "trailfang";
            default -> null;
        }));
        setField(app, "pets", new LinkedHashMap<UUID, Companion>());
        app.cfg = new Settings(loadYaml("food:\n  heal:\n    COOKED_BEEF: 8\n"));
        app.time = 5000L;
        UUID ownerId = new UUID(50, 1), guestId = new UUID(50, 2), wolfId = new UUID(50, 3);
        List<org.bukkit.Particle> particles = new ArrayList<>();
        World world = proxy(World.class, (m, a) -> switch (m) {
            case "getUID" -> new UUID(50, 4);
            case "getName" -> "world";
            case "getPVP" -> true;
            case "getGameRuleValue" -> true;
            case "spawnParticle" -> { particles.add((org.bukkit.Particle) a[0]); yield null; }
            default -> null;
        });
        Map<NamespacedKey, Object> data = new HashMap<>();
        var pdc = proxy(org.bukkit.persistence.PersistentDataContainer.class, (m, a) -> switch (m) {
            case "has" -> data.containsKey((NamespacedKey) a[0]);
            case "get" -> data.get((NamespacedKey) a[0]);
            case "set" -> { data.put((NamespacedKey) a[0], a[2]); yield null; }
            case "remove" -> { data.remove((NamespacedKey) a[0]); yield null; }
            default -> null;
        });
        final Location[] bed = new Location[]{null};
        org.bukkit.entity.Player guest = proxy(org.bukkit.entity.Player.class, (m, a) -> switch (m) {
            case "getUniqueId" -> guestId;
            case "isOnline", "isValid" -> true;
            case "getGameMode" -> org.bukkit.GameMode.SURVIVAL;
            case "getWorld" -> world;
            case "getLocation" -> new Location(world, 2, 64, 0);
            case "getRespawnLocation" -> bed[0];
            case "getPersistentDataContainer" -> pdc;
            case "getHealth" -> 20.0;
            default -> null;
        });
        final boolean[] hunting = new boolean[1];
        Wolf wolf = proxy(Wolf.class, (m, a) -> switch (m) {
            case "getUniqueId" -> wolfId;
            case "getOwnerUniqueId" -> ownerId;
            case "isTamed", "isValid", "isAdult", "hasAI", "isAware", "isOnGround", "isSitting", "hasLineOfSight" -> true;
            case "isSilent" -> true;
            case "getWorld" -> world;
            case "getLocation" -> new Location(world, 0, 64, 0);
            case "getPassengers" -> List.of();
            case "getHeight" -> 0.85;
            case "setTarget" -> { hunting[0] = true; yield null; }
            default -> null;
        });
        Companion comp = OBJENESIS.newInstance(Companion.class);
        setField(comp, "app", app);
        setField(comp, "wolf", wolf);
        setField(comp, "ownerId", ownerId);
        setField(comp, "grudge", new Rules.Grudge());
        Motion motion = OBJENESIS.newInstance(Motion.class);
        setField(motion, "app", app);
        setField(motion, "fall", OBJENESIS.newInstance(Fall.class));
        setField(comp, "motion", motion);
        setField(comp, "diving", new Diving());
        setField(comp, "hop", new WaterHop());
        setField(comp, "rest", new Rest());
        app.pets.put(wolfId, comp);

        Field serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        Object prevServer = serverField.get(null);
        // Paper supplies a main scoreboard even when the tamer is offline.
        boolean[] onTeam = {false};
        var offlineOwner = proxy(org.bukkit.OfflinePlayer.class, (m, a) -> switch (m) {
            case "getUniqueId" -> ownerId;
            case "getName" -> "AbsentOwner";
            default -> null;
        });
        var team = proxy(org.bukkit.scoreboard.Team.class, (m, a) ->
                "hasEntry".equals(m) && onTeam[0] && "AbsentOwner".equals(a[0]));
        var board = proxy(org.bukkit.scoreboard.Scoreboard.class, (m, a) ->
                "getEntityTeam".equals(m) && a[0] == guest ? team : null);
        var scores = proxy(org.bukkit.scoreboard.ScoreboardManager.class, (m, a) ->
                "getMainScoreboard".equals(m) ? board : null);
        serverField.set(null, proxy(Server.class, (m, a) -> switch (m) {
            case "getScoreboardManager" -> scores;
            case "getOfflinePlayer" -> ownerId.equals(a[0]) ? offlineOwner : null;
            default -> null;
        }));
        try {
            check(Reputation.ready(comp), "The test guard is ready");
            check(Reputation.guard(comp, guest), "A guest is not automatically a teammate");
            onTeam[0] = true;
            check(!Reputation.guard(comp, guest), "A teammate of an offline owner is safe");
            onTeam[0] = false;
            check(Reputation.guard(comp, guest), "Team membership is checked again after a change");
            var ctor = Reputation.class.getDeclaredConstructor(TrailFang.class);
            ctor.setAccessible(true);
            Reputation rep = ctor.newInstance(app);
            var observe = Reputation.class.getDeclaredMethod("observe", org.bukkit.entity.Player.class, List.class);
            observe.setAccessible(true);
            // Ten visits: stay 10 s, leave 10 s, come back. Before 3.39.0 the second visit was attacked.
            for (int visit = 0; visit < 10; visit++) {
                for (int i = 0; i < 50; i++) {
                    observe.invoke(rep, guest, new ArrayList<>(List.of(comp)));
                    app.time += 4L;
                }
                app.time += 200L;
            }
            check(comp.grudge.foes.isEmpty() && comp.grudge.wary.isEmpty() && !hunting[0] && data.isEmpty(),
                    "Ten long visits cause no attack, no nip and no loss of standing");
            check(!Reputation.intervening(comp) && particles.size() == 20
                    && particles.stream().allMatch(x -> x == org.bukkit.Particle.ANGRY_VILLAGER),
                    "Each visit is answered by two warning particles only");

            // Residents: a bed that was theirs before the guard came
            bed[0] = new Location(world, 4, 64, 1);
            particles.clear();
            for (int i = 0; i < 50; i++) {
                observe.invoke(rep, guest, new ArrayList<>(List.of(comp)));
                app.time += 4L;
            }
            check(particles.isEmpty(), "Someone who sleeps here is not warned");
            rep.respond(guest, bed[0], HouseRules.Act.TAKE, Map.of(ownerId, new ArrayList<>(List.of(comp))));
            check(particles.isEmpty() && data.isEmpty(), "A resident may take things from their own chest");

            // A guest who only now uses a bed in a guarded house gains nothing
            bed[0] = null;
            java.util.function.Consumer<Location> sleep = at -> {
                rep.bed(new com.destroystokyo.paper.event.player.PlayerSetSpawnEvent(guest,
                        com.destroystokyo.paper.event.player.PlayerSetSpawnEvent.Cause.BED, at, false, false, null));
                bed[0] = at;
            };
            sleep.accept(new Location(world, 4, 64, 1));
            check(data.size() == 1, "A bed first used under guard is marked");
            app.time += 1000L;
            app.cfg = new Settings(loadYaml("reputation:\n  rebuke-enabled: false\n")); // The nip itself needs a real entity.
            rep.respond(guest, bed[0], HouseRules.Act.TAKE, Map.of(ownerId, new ArrayList<>(List.of(comp))));
            check(particles.contains(org.bukkit.Particle.ANGRY_VILLAGER), "That guest is still warned for taking things");
            sleep.accept(new Location(world, 400, 64, 1));
            check(data.keySet().stream().noneMatch(k -> k.getKey().equals("guest_bed")), "A bed elsewhere clears the mark");
        } finally {
            serverField.set(null, prevServer);
        }
        System.out.println("[PASS] testGuestsAreOnlyWarned");
    }

    private static void testFootholdsAndSwimming() throws Exception {
        check(EdgeStop.coast(0) == 0 && EdgeStop.coast(.5) < EdgeStop.coast(2)
            && EdgeStop.coast(25) <= 5.5, "allow for carry to a lower landing, bounded at long drops");

        var to = new AtlasSearch.Pad(1.5, 71, .5, AtlasSearch.Mode.GROUND, AtlasSearch.Way.HOP, 5, false);
        var step = new AtlasSearch.Pad(1.5, 71, .5, AtlasSearch.Mode.GROUND, AtlasSearch.Way.WALK, 5, false);
        var leap = new AtlasSearch.Pad(1.5, 71, .5, AtlasSearch.Mode.GROUND, AtlasSearch.Way.LEAP, 5, false);
        var wet = proxy(Wolf.class, (m, a) -> m.equals("isInWater") ? true : null);
        var shore = new Location(null, .2, 69.55, .5);
        check(EdgeStop.takeoffFloor(91, false) == 88 && EdgeStop.takeoffFloor(91, true) > 89.25
                && EdgeStop.takeoffFloor(91, true) < 90, "a jump at a three-block drop needs room to land");
        check(Trek.missedStep(69, to) && Trek.missedStep(69.5, step)
                && !Trek.missedStep(70, to) && !Trek.missedStep(69.75, to)
                && !Trek.missedStep(71, step) && !Trek.missedStep(72, to)
                && !Trek.missedStep(69, leap), "recheck the rise from the floor after losing a step");
        var test = Trek.class.getDeclaredMethod("blockedLip", Wolf.class, Location.class, AtlasSearch.Pad.class, long.class);
        test.setAccessible(true);
        var modes = Trek.class.getDeclaredField("kind").getType().getEnumConstants();
        var trek = new Trek();
        setField(trek, "kind", java.util.Arrays.stream(modes).filter(k -> "FOLLOW".equals(k.toString())).findFirst().orElseThrow());
        for (long i = 1; i <= 22; ++i) {
            check(!(boolean)test.invoke(trek, wet, shore.clone().add(0, i%2 * .7, 0), to, i),
                    "allow the first swim strokes before retrying a bank");
        }
        check((boolean)test.invoke(trek, wet, shore, to, 23L) && trek.retryBank(52) && !trek.retryBank(53),
                "vertical bobbing alone is not progress and the retry expires");
        check(!(boolean)test.invoke(trek, wet, shore, step, 24L)
                && !(boolean)test.invoke(trek, wet, shore, step, 40L)
                && !(boolean)test.invoke(trek, wet, shore.clone().add(.25, 0, 0), step, 48L)
                && !(boolean)test.invoke(trek, wet, shore, leap, 49L),
                "restart on a new step or horizontal progress and leave real leaps alone");

        var under = new AtlasSearch.Pad(1.5, 69.25, .5, AtlasSearch.Mode.WATER, AtlasSearch.Way.SWIM, 5, false);
        var deep = proxy(Wolf.class, (m,a) -> true);
        var column = shore.clone().add(1.2, 0, 0);
        check(!(boolean)test.invoke(trek, wet, shore, under, 51L)
                && !(boolean)test.invoke(trek, wet, shore, under, 64L)
                && !(boolean)test.invoke(trek, wet, column, under, 73L)
                && !(boolean)test.invoke(trek, deep, shore, under, 74L)
                && (boolean)test.invoke(trek, wet, shore, under, 75L),
                "abandon a blocked lateral approach, not a bubble column or an actual dive");

        check(Exile.watchRange(.90, true, Material.DIAMOND_SWORD) == 6.75
            && Exile.watchRange(.74, true, Material.DIAMOND_SWORD) == 9.5
            && Exile.watchRange(.90, false, Material.DIAMOND_SWORD) == 9.5
            && Exile.watchRange(1, true, Material.MACE) == 9.5
            && Exile.watchRange(1, true, Material.WOODEN_SPEAR) == 9.5
            && Exile.watchRange(1, true, Material.NETHERITE_SPEAR) == 9.5,
            "a healthy guard on solid ground watches melee without giving up spear and mace distance");
        // One leap onto a bank a block above the water, no higher than it has to be.
        double lift = WaterHop.push(63.5, 63.9, 65), slabLift = WaterHop.push(63.5, 63.9, 64.5);
        check(slabLift < lift && lift < .64 && Double.isNaN(WaterHop.push(63.5, 63.9, 67)),
            "the leap out of the water fits the height of the bank");
        check(WaterHop.push(63.2, 63.9, 65) >= lift, "a wolf that floats lower pushes harder");
        check(Waterline.wet(Material.WATER) && Waterline.wet(Material.SEAGRASS) && Waterline.wet(Material.KELP_PLANT)
                && !Waterline.wet(Material.SHORT_GRASS) && !Waterline.wet(Material.LAVA) && !Waterline.wet(Material.AIR),
            "a river with weeds in it is water");
        var exit = new WaterExit();
        check(WaterExit.exitCost(3, 16, false) > WaterExit.exitCost(7, 25, true)
                && WaterExit.exitCost(1, 16, false) < WaterExit.exitCost(14, 16, true)
                && !Double.isFinite(WaterExit.exitCost(2, 36, false)),
                "prefer room beyond the bank without excluding a lone dry block");

        // No path or destination, and no Bukkit server available for a
        // speculative owner lookup. A nearby slope is not a reason to jump.
        Companion idle = OBJENESIS.newInstance(Companion.class);
        var noPath = proxy(Pathfinder.class, (m, a) -> null);
        setField(idle, "wolf", proxy(Wolf.class, (m, a) -> m.equals("getPathfinder") ? noPath : null));
        TrackGoal order = OBJENESIS.newInstance(TrackGoal.class);
        setField(order, "route", new RoutePilot());
        setField(idle, "goal", order);
        check(Step.aim(idle, shore) == null, "no jump toward a visible owner before following");
        World slopeWorld = proxy(World.class, (m, a) -> null);
        shore.setWorld(slopeWorld);
        var upSlope = shore.clone().add(3, 2, 0);
        // Run back past the wolf at the end of a narrow way: 5.6 blocks are enough to set off again.
        check(TrackGoal.ranOn(shore, shore.clone().add(-9, 0, 0), 48, 32, 8)
                && !TrackGoal.ranOn(shore, shore.clone().add(-9, 0, 0), 49, 32, 8)
                && !TrackGoal.ranOn(shore, shore.clone().add(-9, 0, 0), 30, 30, 8)
                && !TrackGoal.ranOn(shore, shore.clone().add(-5, 0, 0), 30, 40, 8),
            "an owner who runs back past the pack is followed at once, one who strolls nearby is not");
        // Rotation takes over from five guards on.
        check(Spill.few(1) && Spill.few(4) && !Spill.few(5), "only a few guards hold their ground in a puddle");
        check(TrackGoal.nextSlope(shore, upSlope, 48, 36, 8)
                && TrackGoal.nextSlope(upSlope, shore, 1, 36, 8)
                && !TrackGoal.nextSlope(new Location(null, .2, 69.55, .5), upSlope, 8, 36, 8)
                && !TrackGoal.nextSlope(shore, upSlope, 49, 36, 8)
                && !TrackGoal.nextSlope(shore, upSlope, 30, 25, 8)
                && !TrackGoal.nextSlope(shore, upSlope, 30, 36, 12)
                && !TrackGoal.nextSlope(shore, shore.clone().add(7, 1, 0), 30, 36, 8)
                && !TrackGoal.nextSlope(shore, shore.clone().add(0, 5, 0), 30, 36, 8),
                "resume a short chase through a slope without crowding a stationary owner");
        var bob = shore.clone().add(.1, 1, .1);
        check(!TrackGoal.advanced(shore, bob, false) && TrackGoal.advanced(shore, bob, true)
                && TrackGoal.advanced(shore, upSlope, false),
                "one unsupported bounce does not reset the path timer");
        check(Station.stranded(70, 71, 68) && Station.stranded(71, 70, 68),
                "avoid wandering down to a shelf beneath both the owner and the path");
        check(!Station.stranded(70, 71, 69) && !Station.stranded(71, 68, 68)
                && !Station.stranded(68, 71, 68) && !Station.stranded(70, 70, 68.75),
                "still step down ordinary stairs and follow the owner downhill");
        check(Step.approaching(shore, upSlope, new org.bukkit.util.Vector(.1, 0, 0))
                && !Step.approaching(shore, upSlope, new org.bukkit.util.Vector(.02, .4, 0))
                && !Step.approaching(shore, upSlope, new org.bukkit.util.Vector(0, 0, .25))
                && !Step.approaching(shore, upSlope, new org.bukkit.util.Vector(-.25, 0, 0)),
                "only help with a pathless step when already moving forward");

        var escapeStep = shore.clone().add(1, 1, 0);
        setField(idle, "escape", escapeStep);
        check(Step.aim(idle, shore) == escapeStep, "emergency steps keep their actual target");
        setField(exit, "pad", shore);
        setField(exit, "started", 1L);
        setField(exit, "last", 20L);
        setField(exit, "passed", 6L);
        check(exit.advancing(shore, 20) && !exit.advancing(shore.clone(), 20) && !exit.advancing(shore, 21),
                "only the current route and a recent waypoint can delay ordinary recall");
        setField(exit, "last", 21L);
        check(!exit.advancing(shore, 21), "a stalled route cannot delay ordinary recall");
        setField(exit, "passed", 112L);
        setField(exit, "last", 112L);
        check(!exit.advancing(shore, 112), "long excursions never suppress recall indefinitely");
        exit.reset();
        check(!exit.owns(shore, 112), "abandoning the route releases the shore location");
        System.out.println("[PASS] testFootholdsAndSwimming");
    }

    private static void testTravelAndRosterRows() throws Exception {
        check(Roster.canLoadFor(true, false, false, false), "Wolves in unloaded chunks may follow, also when the owner rides");
        check(!Roster.canLoadFor(true, true, false, false) && !Roster.canLoadFor(true, false, true, false)
                && !Roster.canLoadFor(true, false, false, true) && Roster.canLoadFor(false, true, true, true),
                "Gliding, flying and lava still wait");

        UUID id = new UUID(60, 1);
        var region = new Roster.Region(new UUID(60, 2), 3, -4);
        for (String name : List.of("", "보리", "Good Boy 1", "=a b=")) {
            var entry = new Roster.Entry(new UUID(60, 3), region, true, -2, name);
            var back = Roster.Entry.decode(entry.encode(id));
            check(back.getKey().equals(id) && back.getValue().equals(entry), "Roster row keeps the name: '" + name + "'");
        }
        var plain = new Roster.Entry(new UUID(60, 3), region, false);
        var guard = new Roster.Entry(plain.owner(),region,false,-2,"경비 늑대",true);
        check(Roster.Entry.decode(guard.encode(id)).getValue().equals(guard), "a distant guard survives restart");
        check(SeatRecall.candidate(plain) && !SeatRecall.candidate(guard)
                && !SeatRecall.candidate(new Roster.Entry(plain.owner(), region, true)),
                "explicit call only considers seated or waiting records");
        UUID callId = UUID.fromString("0a9999b0-7255-4fcc-902d-1eea9d39433d");
        check(SeatRecall.matches("0A9999B0", callId) && SeatRecall.matches(callId.toString(), callId)
                && !SeatRecall.matches("0a9999b", callId) && !SeatRecall.matches("0a9999b0-", callId),
                "manual calls require eight hex digits or a complete id");
        check(CombatRules.trialRange(32) == 48 && CombatRules.trialRange(17) == 26,
                "trial chase tracks the configured ordinary distance");
        check(!Roster.Entry.decode(plain.encode(id)).getValue().away(), "an older sitting wolf is not a departed guard");
        try {
            Roster.Entry.decode(guard.encode(id).replace(" false ", " true "));
            throw new AssertionError("a follower cannot simultaneously be a departed guard");
        } catch (IllegalArgumentException expected) {}
        check(plain.encode(id).split(" ").length == 6 && Roster.Entry.decode(plain.encode(id)).getValue().equals(plain), "Rows from older versions still load");
        try {
            Roster.Entry.decode(plain.encode(id) + " 1");
            check(false, "Damaged row is rejected");
        } catch (IllegalArgumentException expected) {
            check(true, "Damaged row is rejected");
        }

        // Boats and minecarts
        World world = proxy(World.class, (m, a) -> null);
        UUID ownerId = new UUID(60, 4);
        final double[] distance = new double[]{3.0};
        var owner = proxy(org.bukkit.entity.Player.class, (m, a) -> switch (m) {
            case "getWorld" -> world;
            case "getGameMode" -> org.bukkit.GameMode.SURVIVAL;
            case "getLocation" -> new Location(world, distance[0], 64, 0);
            default -> null;
        });
        Wolf seated = proxy(Wolf.class, (m, a) -> switch (m) {
            case "isSitting" -> true;
            case "getOwnerUniqueId" -> ownerId;
            case "getWorld" -> world;
            case "getLocation" -> new Location(world, 0, 64, 0);
            default -> null;
        });
        var boat = proxy(org.bukkit.entity.Boat.class, (m, a) -> null);
        var cart = proxy(org.bukkit.entity.minecart.RideableMinecart.class, (m, a) -> null);
        Field serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        Object prevServer = serverField.get(null);
        serverField.set(null, proxy(Server.class, (m, a) -> "getPlayer".equals(m) && ownerId.equals(a[0]) ? owner : null));
        try {
            Pack pack = new Pack();
            var near = new org.bukkit.event.entity.EntityMountEvent(seated, cart);
            pack.mount(near);
            check(!near.isCancelled(), "A sitting wolf can board while its owner stands beside it");
            distance[0] = 9.0;
            var away = new org.bukkit.event.entity.EntityMountEvent(seated, cart);
            pack.mount(away);
            check(away.isCancelled(), "A cart cannot carry a guard off while its owner is away");
        } finally {
            serverField.set(null, prevServer);
        }

        TrailFang app = OBJENESIS.newInstance(TrailFang.class);
        setField(app, "pets", new HashMap<UUID, Companion>());
        CombatEvents events = new CombatEvents(app, null);
        for (int kind = 0; kind < 3; kind++) {
            boolean tamed = kind > 0, sits = kind > 1;
            Wolf wolf = proxy(Wolf.class, (m, a) -> switch (m) {
                case "isTamed" -> tamed;
                case "isSitting" -> sits;
                case "getUniqueId" -> new UUID(60, 5);
                default -> null;
            });
            var aboard = new org.bukkit.event.entity.EntityMountEvent(wolf, boat);
            events.mount(aboard);
            check(aboard.isCancelled() == (tamed && !sits), "Only a tamed wolf on its feet stays out of boats: " + kind);
            var rails = new org.bukkit.event.entity.EntityMountEvent(wolf, cart);
            events.mount(rails);
            check(rails.isCancelled() == (tamed && !sits), "Like boats, carts only take seated pets: " + kind);
        }
        System.out.println("[PASS] testTravelAndRosterRows");
    }

    private static void testLowHealthWhineAndArrowDodgeModes() throws Exception {
        TrailFang app = OBJENESIS.newInstance(TrailFang.class);
        app.cfg = new Settings(loadYaml("""
            food:
              heal:
                COOKED_BEEF: 8
            combat:
              retreat-ratio: 0.30
              arrow-dodge-mode: vanilla
              vanilla-unreachable-ranged-extra-distance: 6.0
            behavior:
              low-health-seek-owner: true
              low-health-whine-ratio: 0.35
              low-health-whine-interval-ticks: 80
            """));
        check(app.cfg.arrowDodgeMode == Settings.ArrowDodgeMode.VANILLA, "Parsed arrow-dodge-mode: vanilla");
        checkClose(app.cfg.vanillaUnreachableRangedExtraDistance, 6.0, 1e-9, "Parsed extra distance: 6.0");

        // 1. Low-health seek-owner + TrackGoal close-in distance + periodic whine
        UUID ownerId = new UUID(40, 1);
        final double[] wolfHp = new double[]{40.0};
        final boolean[] ownerSneak = new boolean[]{false};
        final List<org.bukkit.util.Vector> velocityCalls = new ArrayList<>();
        final List<Double> moveSpeeds = new ArrayList<>();
        final org.bukkit.entity.AbstractArrow[] incomingArrow = new org.bukkit.entity.AbstractArrow[]{null};

        final World[] worldRef = new World[1];
        java.util.function.Function<int[], Block> flatBlock = new java.util.function.Function<>() {
            @Override public Block apply(int[] c) {
                int bx = c[0], by = c[1], bz = c[2];
                Material mat = by < 64 ? Material.STONE : Material.AIR;
                VoxelShape vs = proxy(VoxelShape.class, (vm, va) -> mat == Material.AIR ? List.of() : List.of(new BoundingBox(0, 0, 0, 1, 1, 1)));
                BlockData bd = proxy(BlockData.class, (dm, da) -> "isFaceSturdy".equals(dm) && mat == Material.STONE);
                return proxy(Block.class, (bm, ba) -> switch (bm) {
                    case "getWorld" -> worldRef[0];
                    case "getX" -> bx;
                    case "getY" -> by;
                    case "getZ" -> bz;
                    case "getType" -> mat;
                    case "isPassable" -> mat == Material.AIR;
                    case "isLiquid" -> false;
                    case "getCollisionShape" -> vs;
                    case "getBlockData" -> bd;
                    case "getLocation" -> new Location(worldRef[0], bx, by, bz);
                    case "getRelative" -> {
                        if (ba.length == 3) yield this.apply(new int[]{bx + (int) ba[0], by + (int) ba[1], bz + (int) ba[2]});
                        if (ba.length >= 1 && ba[0] instanceof org.bukkit.block.BlockFace f) {
                            int dist = ba.length == 2 ? (int) ba[1] : 1;
                            yield this.apply(new int[]{bx + f.getModX() * dist, by + f.getModY() * dist, bz + f.getModZ() * dist});
                        }
                        yield null;
                    }
                    default -> null;
                });
            }
        };
        World world = proxy(World.class, (m, a) -> switch (m) {
            case "getUID" -> new UUID(40, 2);
            case "getMinHeight" -> -64;
            case "getMaxHeight" -> 320;
            case "isChunkLoaded" -> true;
            case "getWorldBorder" -> proxy(WorldBorder.class, (bm, ba) -> "isInside".equals(bm));
            case "getNearbyLivingEntities" -> List.of();
            case "getNearbyEntitiesByType" -> incomingArrow[0] != null ? List.of(incomingArrow[0]) : List.of();
            case "getBlockAt" -> {
                int bx = a[0] instanceof Location l ? l.getBlockX() : (int) a[0];
                int by = a[0] instanceof Location l ? l.getBlockY() : (int) a[1];
                int bz = a[0] instanceof Location l ? l.getBlockZ() : (int) a[2];
                yield flatBlock.apply(new int[]{bx, by, bz});
            }
            default -> null;
        });
        worldRef[0] = world;
        org.bukkit.entity.Player owner = proxy(org.bukkit.entity.Player.class, (m, a) -> switch (m) {
            case "getUniqueId" -> ownerId;
            case "isOnline", "isValid" -> true;
            case "isDead" -> false;
            case "isSneaking" -> ownerSneak[0];
            case "getGameMode" -> org.bukkit.GameMode.SURVIVAL;
            case "getWorld" -> world;
            case "getLocation" -> new Location(world, 0.5, 64, 0.5);
            default -> null;
        });
        com.destroystokyo.paper.entity.Pathfinder.PathResult dummyPath = proxy(com.destroystokyo.paper.entity.Pathfinder.PathResult.class, (m, a) -> switch (m) {
            case "getPoints" -> List.of(new Location(world, 8.5, 64, 3.5));
            case "getFinalPoint" -> new Location(world, 8.5, 64, 3.5);
            case "canReachFinalPoint" -> true;
            default -> null;
        });
        com.destroystokyo.paper.entity.Pathfinder nav = proxy(com.destroystokyo.paper.entity.Pathfinder.class, (m, a) -> switch (m) {
            case "findPath" -> dummyPath;
            case "moveTo" -> {
                if (a.length >= 2 && a[1] instanceof Double spd) moveSpeeds.add(spd);
                yield true;
            }
            default -> null;
        });
        Wolf wolf = proxy(Wolf.class, (m, a) -> switch (m) {
            case "getUniqueId" -> new UUID(40, 3);
            case "isValid", "isTamed", "hasAI", "isAware", "isOnGround" -> true;
            case "isDead", "isSitting", "isLeashed", "isInsideVehicle", "isInWater", "isInLava", "collidesAt" -> false;
            case "getPassengers" -> List.of();
            case "getOwnerUniqueId" -> ownerId;
            case "getWorld" -> world;
            case "getLocation" -> new Location(world, 8.5, 64, 0.5);
            case "getHealth" -> wolfHp[0];
            case "getPathfinder" -> nav;
            case "setVelocity" -> { velocityCalls.add((org.bukkit.util.Vector) a[0]); yield null; }
            case "lookAt" -> null;
            case "getAttribute", "getTarget" -> null;
            default -> null;
        });

        Companion comp = OBJENESIS.newInstance(Companion.class);
        setField(comp, "app", app);
        setField(comp, "wolf", wolf);
        setField(comp, "ownerId", ownerId);
        Motion compMotion = OBJENESIS.newInstance(Motion.class);
        setField(compMotion, "fall", OBJENESIS.newInstance(Fall.class));
        setField(compMotion, "zones", List.of());
        setField(comp, "motion", compMotion);
        setField(comp, "diving", new Diving());
        setField(comp, "hop", new WaterHop());
        setField(comp, "rest", new Rest());
        setField(comp, "pursuit", new Pursuit());
        setField(comp, "reflex", new Reflex());
        Pantry bag = OBJENESIS.newInstance(Pantry.class);
        setField(bag, "pet", comp);
        List<org.bukkit.inventory.ItemStack> bagList = new ArrayList<>();
        setField(bag, "items", bagList);
        setField(comp, "bag", bag);

        Field serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        Object prevServer = serverField.get(null);
        serverField.set(null, proxy(Server.class, (m, a) -> "getPlayer".equals(m) && ownerId.equals(a[0]) ? owner : null));

        try {
            // An owner on a horse is followed by teleport; one in the air is not
            setField(comp, "pressure", new Pressure());
            for (String mode : List.of("isInsideVehicle", "isGliding", "isFlying")) {
                org.bukkit.entity.Player rider = proxy(org.bukkit.entity.Player.class, (m, a) -> switch (m) {
                    case "isOnline", "isValid", "hasLineOfSight" -> true;
                    case "getWorld" -> world;
                    case "getLocation" -> new Location(world, 0.5, 65.4, 0.5); // The saddle is above the ground.
                    case "getEyeLocation" -> new Location(world, 0.5, 67.0, 0.5);
                    default -> m.equals(mode);
                });
                Location spot = Landing.near(comp, rider, new Hazards());
                check((spot != null && spot.getBlockY() == 64) == mode.equals("isInsideVehicle"), "Recall landing while " + mode);
            }

            wolfHp[0] = 40.0;
            check(!comp.seekingOwnerForCare(owner), "Full HP wolf does not seek owner for care");

            wolfHp[0] = 10.0; // 25% <= 35%, empty bag
            check(comp.seekingOwnerForCare(owner), "Low HP wolf with empty bag seeks owner and whines");

            ownerSneak[0] = true;
            check(!comp.seekingOwnerForCare(owner), "Low HP wolf stays silent when owner is sneaking");
            ownerSneak[0] = false;

            bagList.add(mutableStack(Material.COOKED_BEEF, 2, null));
            check(!comp.seekingOwnerForCare(owner), "Low HP wolf with food in bag heals itself instead of whining");
            bagList.clear();

            // 2. Far archer standoff distance comparison: AWARE (extra=0) vs VANILLA (extra=6.0)
            Location spotAware = PvpTactics.findFarArcherSpot(wolf, owner, new Location(world, 0.5, 64, 0.5), 32.0, 0, 1, 1.0, 0.0);
            Location spotVanilla = PvpTactics.findFarArcherSpot(wolf, owner, new Location(world, 0.5, 64, 0.5), 32.0, 0, 1, 1.0, 6.0);
            check(spotAware != null && spotVanilla != null, "Both aware and vanilla far-archer spots found");
            double dAware = Math.sqrt(PvpTactics.horizDistSq(spotAware, owner.getLocation()));
            double dVanilla = Math.sqrt(PvpTactics.horizDistSq(spotVanilla, owner.getLocation()));
            check(dAware >= 11.5 && dAware <= 16.5, "AWARE far archer spot in 11.5..16.5m (" + dAware + ")");
            check(dVanilla >= 17.5 && dVanilla <= 22.5 && dVanilla > dAware + 4.0,
                    "VANILLA far archer spot stays significantly farther (17.5..22.5m, got " + dVanilla + ")");

            // 3. Direct tryDodgeIncomingArrow behavior across OFF / VANILLA
            incomingArrow[0] = proxy(org.bukkit.entity.AbstractArrow.class, (m, a) -> switch (m) {
                case "isValid" -> true;
                case "isDead", "isInBlock", "isOnGround" -> false;
                case "getLocation" -> new Location(world, 16.5, 64.45, 0.5);
                case "getVelocity" -> new org.bukkit.util.Vector(-1.8, 0.0, 0.0);
                default -> null;
            });
            PvpTrackGoal pvpGoal = OBJENESIS.newInstance(PvpTrackGoal.class);
            setField(pvpGoal, "app", app);
            setField(pvpGoal, "pet", comp);
            setField(pvpGoal, "w", wolf);
            var dodgeMethod = PvpTrackGoal.class.getDeclaredMethod("tryDodgeIncomingArrow",
                    org.bukkit.entity.Player.class, Location.class, com.destroystokyo.paper.entity.Pathfinder.class, long.class, Location.class);
            dodgeMethod.setAccessible(true);

            // OFF mode: does nothing
            app.cfg = new Settings(loadYaml("combat:\n  arrow-dodge-mode: off\n"));
            velocityCalls.clear(); moveSpeeds.clear();
            boolean dodgedOff = (boolean) dodgeMethod.invoke(pvpGoal, owner, wolf.getLocation(), nav, 200L, null);
            check(!dodgedOff && velocityCalls.isEmpty() && moveSpeeds.isEmpty(), "OFF arrow-dodge mode performs no dash and no pathfind");

            // VANILLA mode: zero velocity dash, natural ground trot at chaseSpeed
            app.cfg = new Settings(loadYaml("combat:\n  arrow-dodge-mode: vanilla\n"));
            velocityCalls.clear(); moveSpeeds.clear();
            setField(pvpGoal, "nextPath", 0L);
            boolean dodgedVanilla = (boolean) dodgeMethod.invoke(pvpGoal, owner, wolf.getLocation(), nav, 200L, null);
            check(dodgedVanilla && velocityCalls.isEmpty() && moveSpeeds.size() == 1
                    && Math.abs(moveSpeeds.getFirst() - app.cfg.chaseSpeed) < 1e-6,
                    "VANILLA arrow-dodge uses zero setVelocity and trots aside at chaseSpeed");
        } finally {
            serverField.set(null, prevServer);
        }
        System.out.println("[PASS] testLowHealthWhineAndArrowDodgeModes");
    }

    private static void testOwnerHealthTailInCombat() throws Exception {
        TrailFang app = OBJENESIS.newInstance(TrailFang.class);
        setField(app, "pets", new LinkedHashMap<UUID, Companion>());
        app.cfg = new Settings(loadYaml(""));
        check(app.cfg.ownerHealthTailInCombat, "owner-health-tail-in-combat defaults to true");

        UUID ownerId = new UUID(50, 1);
        UUID otherId = new UUID(50, 2);
        UUID wolfId = new UUID(50, 3);
        UUID worldId = new UUID(50, 4);

        World world = proxy(World.class, (m, a) -> switch (m) {
            case "getUID" -> worldId;
            case "getName" -> "world";
            default -> null;
        });
        org.bukkit.entity.Player owner = proxy(org.bukkit.entity.Player.class, (m, a) -> switch (m) {
            case "getUniqueId" -> ownerId;
            case "isOnline", "isValid" -> true;
            case "getWorld" -> world;
            default -> null;
        });
        org.bukkit.entity.Player bystander = proxy(org.bukkit.entity.Player.class, (m, a) -> switch (m) {
            case "getUniqueId" -> otherId;
            case "isOnline", "isValid" -> true;
            case "getWorld" -> world;
            default -> null;
        });

        final boolean[] angry = new boolean[]{false};
        final Object[] liveAnger = new Object[]{-1L};
        Wolf wolf = proxy(Wolf.class, (m, a) -> switch (m) {
            case "getUniqueId" -> wolfId;
            case "isValid", "isTamed" -> true;
            case "isDead" -> false;
            case "isAngry" -> angry[0];
            case "getOwnerUniqueId" -> ownerId;
            case "getWorld" -> world;
            case "getTrackedBy" -> java.util.Set.of(owner, bystander);
            default -> null;
        });

        Companion comp = OBJENESIS.newInstance(Companion.class);
        setField(comp, "app", app);
        setField(comp, "wolf", wolf);
        setField(comp, "ownerId", ownerId);
        app.pets.put(wolfId, comp);

        Field serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        Object prevServer = serverField.get(null);
        serverField.set(null, proxy(Server.class, (m, a) -> switch (m) {
            case "getPlayer" -> ownerId.equals(a[0]) ? owner : otherId.equals(a[0]) ? bystander : null;
            default -> null;
        }));

        List<String> packets = new ArrayList<>();
        PlatformBridge.calmTailTestHook = (viewer, w, calm) -> {
            packets.add(viewer.getUniqueId() + ":" + (calm ? "CALM" : "LIVE") + ":" + w.getUniqueId());
            return true;
        };
        PlatformBridge.angerReadTestHook = w -> liveAnger[0];
        PlatformBridge.applySettings(app.cfg);

        OwnerTailDisplay display = new OwnerTailDisplay(app);
        try {
            // 1. Peaceful wolf -> 0 packets
            display.syncTickEnd();
            check(packets.isEmpty() && display.activeSuppressedCount() == 0,
                    "Calm wolf sends zero tail-override packets");

            // 2. Wolf enters combat (angry) -> sends CALM packet ONLY to owner (bystander untouched!)
            angry[0] = true;
            liveAnger[0] = 15600L;
            display.syncTickEnd();
            check(packets.equals(List.of(ownerId + ":CALM:" + wolfId)) && display.activeSuppressedCount() == 1,
                    "Angry wolf sends CALM packet exclusively to owner so tail reflects health");

            // 3. Same anger timestamp next tick -> 0 duplicate packets
            display.syncTickEnd();
            check(packets.size() == 1, "Unchanged anger timestamp sends zero duplicate packets");

            // 4. Anger timestamp refreshed on hit / syncAngryTexture -> immediately resends CALM packet
            liveAnger[0] = 15640L;
            display.syncTickEnd();
            check(packets.size() == 2 && packets.getLast().equals(ownerId + ":CALM:" + wolfId),
                    "Refreshed anger timestamp immediately overrides owner client again");

            // 5. Wolf calms down -> cache cleared without redundant packet
            angry[0] = false;
            liveAnger[0] = -1L;
            display.syncTickEnd();
            check(packets.size() == 2 && display.activeSuppressedCount() == 0,
                    "Calming down clears suppression cleanly with no redundant packet");

            // 6. Disabling config restores LIVE anger state to owner immediately
            packets.clear();
            angry[0] = true;
            liveAnger[0] = 16000L;
            display.syncTickEnd();
            check(packets.equals(List.of(ownerId + ":CALM:" + wolfId)), "Suppressed again on re-entering combat");
            app.cfg = new Settings(loadYaml("behavior:\n  owner-health-tail-in-combat: false\n"));
            PlatformBridge.applySettings(app.cfg);
            check(PlatformBridge.stateOf(PlatformBridge.Capability.OWNER_CALM_TAIL) == PlatformBridge.State.DISABLED,
                    "OWNER_CALM_TAIL marked DISABLED when config false");
            display.syncTickEnd();
            check(packets.equals(List.of(ownerId + ":CALM:" + wolfId, ownerId + ":LIVE:" + wolfId))
                    && display.activeSuppressedCount() == 0,
                    "Disabling owner-health-tail-in-combat restores live anger state to owner");
        } finally {
            display.restoreAll();
            PlatformBridge.calmTailTestHook = null;
            PlatformBridge.angerReadTestHook = null;
            PlatformBridge.resetDefaults();
            serverField.set(null, prevServer);
        }
        System.out.println("[PASS] testOwnerHealthTailInCombat");
    }

    @SuppressWarnings("removal")
    private static void testVoiceModesQuietHurtAndEnhancedFollow() throws Exception {
        TrailFang app = OBJENESIS.newInstance(TrailFang.class);
        setField(app, "pets", new LinkedHashMap<UUID, Companion>());
        setField(app, "hazards", new Hazards(app));

        // 1. Default voice mode & config parsing
        Settings defCfg = new Settings(loadYaml(""));
        check(defCfg.voiceMode == Settings.VoiceMode.LOW_FREQUENCY, "Default voice-mode is LOW_FREQUENCY");
        checkClose(defCfg.lowFrequencyBarkScale, 0.25, 1e-9, "Default low-frequency-bark-scale is 0.25");
        check(defCfg.hurtSoundInQuietMode, "Default hurt-sound-in-quiet-mode is true");
        check(defCfg.enhancedFollowPathfinding, "Default enhanced-follow-pathfinding is true");

        Settings quietCfg = new Settings(loadYaml("behavior:\n  voice-mode: quiet\n"));
        Settings vanillaCfg = new Settings(loadYaml("behavior:\n  voice-mode: vanilla\n"));
        Voices.applySettings(defCfg);
        check(!Voices.enabled, "LOW_FREQUENCY keeps natural vanilla wolf sound variants");
        Voices.applySettings(quietCfg);
        check(Voices.enabled, "QUIET enables trailfang:quiet/* sound variants");
        Voices.applySettings(vanillaCfg);
        check(!Voices.enabled, "VANILLA keeps natural vanilla wolf sound variants");
        Voices.applySettings(defCfg);

        UUID ownerId = new UUID(60, 1);
        UUID wolfId = new UUID(60, 2);
        UUID worldId = new UUID(60, 3);
        List<Sound> playedSounds = new ArrayList<>();
        final boolean[] isSilent = new boolean[]{true};
        final boolean[] isAdult = new boolean[]{true};
        final boolean[] inWater = new boolean[]{false};
        final boolean[] underWater = new boolean[]{false};
        final boolean[] jumped = new boolean[]{false};
        final org.bukkit.util.Vector[] vel = new org.bukkit.util.Vector[]{new org.bukkit.util.Vector(0, -0.05, 0)};
        final Material[] cell000 = new Material[]{Material.AIR};

        final World[] worldRef = new World[1];
        java.util.function.Function<int[], Block> testBlock = new java.util.function.Function<>() {
            @Override public Block apply(int[] c) {
                int bx = c[0], by = c[1], bz = c[2];
                Material mat = by < 64 ? Material.STONE : (bx == 0 && by == 64 && bz == 0 ? cell000[0] : Material.AIR);
                boolean solid = mat == Material.STONE;
                VoxelShape vs = proxy(VoxelShape.class, (vm, va) -> solid ? List.of(new BoundingBox(0, 0, 0, 1, 1, 1)) : List.of());
                BlockData bd = proxy(BlockData.class, (dm, da) -> "isFaceSturdy".equals(dm) && solid);
                return proxy(Block.class, (bm, ba) -> switch (bm) {
                    case "getWorld" -> worldRef[0];
                    case "getX" -> bx;
                    case "getY" -> by;
                    case "getZ" -> bz;
                    case "getType" -> mat;
                    case "isPassable" -> !solid;
                    case "isLiquid" -> false;
                    case "getCollisionShape" -> vs;
                    case "getBoundingBox" -> new BoundingBox(bx, by, bz, bx + 1, by + 1, bz + 1);
                    case "getBlockData" -> bd;
                    case "getLocation" -> new Location(worldRef[0], bx, by, bz);
                    case "getRelative" -> {
                        if (ba.length == 3) yield this.apply(new int[]{bx + (int) ba[0], by + (int) ba[1], bz + (int) ba[2]});
                        if (ba.length >= 1 && ba[0] instanceof org.bukkit.block.BlockFace f) {
                            int dist = ba.length == 2 ? (int) ba[1] : 1;
                            yield this.apply(new int[]{bx + f.getModX() * dist, by + f.getModY() * dist, bz + f.getModZ() * dist});
                        }
                        yield null;
                    }
                    default -> null;
                });
            }
        };

        World world = proxy(World.class, (m, a) -> switch (m) {
            case "getUID" -> worldId;
            case "getName" -> "world";
            case "getMinHeight" -> -64;
            case "getMaxHeight" -> 320;
            case "isChunkLoaded" -> true;
            case "getWorldBorder" -> proxy(WorldBorder.class, (bm, ba) -> "isInside".equals(bm));
            case "getBlockAt" -> {
                int bx = a[0] instanceof Location l ? l.getBlockX() : (int) a[0];
                int by = a[0] instanceof Location l ? l.getBlockY() : (int) a[1];
                int bz = a[0] instanceof Location l ? l.getBlockZ() : (int) a[2];
                yield testBlock.apply(new int[]{bx, by, bz});
            }
            case "playSound" -> {
                if (a.length >= 2 && a[1] instanceof Sound s) playedSounds.add(s);
                yield null;
            }
            default -> null;
        });
        worldRef[0] = world;

        org.bukkit.entity.Player owner = proxy(org.bukkit.entity.Player.class, (m, a) -> switch (m) {
            case "getUniqueId" -> ownerId;
            case "isOnline", "isValid" -> true;
            case "isDead", "isSneaking" -> false;
            case "getGameMode" -> org.bukkit.GameMode.SURVIVAL;
            case "getWorld" -> world;
            case "getLocation" -> new Location(world, 6.5, 64.0, 0.5);
            default -> null;
        });

        Wolf wolf = proxy(Wolf.class, (m, a) -> switch (m) {
            case "getUniqueId" -> wolfId;
            case "getEntityId" -> 42;
            case "isValid", "isTamed", "hasAI", "isAware", "isOnGround" -> true;
            case "isDead", "isSitting", "isLeashed", "isInsideVehicle", "isInLava", "collidesAt" -> false;
            case "isSilent" -> isSilent[0];
            case "isAdult" -> isAdult[0];
            case "isInWater" -> inWater[0];
            case "isUnderWater" -> underWater[0];
            case "getPassengers" -> List.of();
            case "getOwnerUniqueId" -> ownerId;
            case "getWorld" -> world;
            case "getLocation" -> new Location(world, 0.5, 64.0, 0.5);
            case "getWidth" -> 0.6;
            case "getHeight" -> 0.85;
            case "getBoundingBox" -> new BoundingBox(0.2, 64.0, 0.2, 0.8, 64.85, 0.8);
            case "getHealth" -> 40.0;
            case "getRemainingAir", "getMaximumAir" -> 300;
            case "getSoundPitch" -> 1.0F;
            case "getVelocity" -> vel[0].clone();
            case "setVelocity" -> { vel[0] = (org.bukkit.util.Vector) a[0]; yield null; }
            case "setJumping" -> { jumped[0] = (Boolean) a[0]; yield null; }
            case "getAttribute", "getTarget", "getSoundVariant", "getVehicle" -> null;
            default -> null;
        });

        Companion comp = OBJENESIS.newInstance(Companion.class);
        setField(comp, "app", app);
        setField(comp, "wolf", wolf);
        setField(comp, "ownerId", ownerId);
        Motion m0 = OBJENESIS.newInstance(Motion.class);
        setField(m0, "fall", OBJENESIS.newInstance(Fall.class));
        setField(m0, "zones", List.of());
        setField(comp, "motion", m0);
        setField(comp, "diving", new Diving());
        setField(comp, "hop", new WaterHop());
        setField(comp, "rest", new Rest());
        setField(comp, "pressure", new Pressure());
        setField(comp, "care", new WolfCare(comp));
        setField(comp, "voices36", new PackVoices());
        app.pets.put(wolfId, comp);

        Field serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        Object prevServer = serverField.get(null);
        serverField.set(null, proxy(Server.class, (m, a) -> "getPlayer".equals(m) && ownerId.equals(a[0]) ? owner : null));

        try {
            // 2. PackVoices effectiveFrequency & tick across LOW_FREQUENCY / QUIET / VANILLA
            app.cfg = defCfg;
            checkClose(PackVoices.effectiveFrequency(comp, 1, false), 0.25, 1e-9,
                    "LOW_FREQUENCY peaceful solo wolf uses 0.25 bark rate");
            check(PackVoices.effectiveFrequency(comp, 4, false) < 0.09,
                    "LOW_FREQUENCY pack further lowers per-wolf bark rate");
            checkClose(PackVoices.effectiveFrequency(comp, 1, true), 1.0, 1e-9,
                    "LOW_FREQUENCY alert solo wolf barks at full alert rate");

            List<Double> observedRates = new ArrayList<>();
            PlatformBridge.ambientTimerTestHook = (w, rate, waiting) -> {
                observedRates.add(rate);
                return true;
            };
            comp.voices36.tick(comp, 10L);
            check(observedRates.size() == 1 && Math.abs(observedRates.getFirst() - 0.25) < 1e-9,
                    "PackVoices.tick applies low-frequency bark throttle even for a single wolf");

            app.cfg = vanillaCfg;
            observedRates.clear();
            comp.voices36.tick(comp, 11L);
            check(observedRates.isEmpty(), "VANILLA voice-mode applies zero ambient bark throttling");

            // 3. Hurt & death sounds even when silent in quiet/stealth mode
            app.cfg = quietCfg;
            Combat combat = OBJENESIS.newInstance(Combat.class);
            setField(combat, "app", app);
            setField(combat, "requests", new java.util.HashSet<UUID>());
            CombatEvents combatEvents = new CombatEvents(app, combat);
            org.bukkit.damage.DamageSource dmgSrc = proxy(org.bukkit.damage.DamageSource.class, (m, a) -> null);

            isSilent[0] = true;
            isAdult[0] = true;
            comp.stealthSilent = true;
            playedSounds.clear();
            combatEvents.hurt(new org.bukkit.event.entity.EntityDamageEvent(wolf, org.bukkit.event.entity.EntityDamageEvent.DamageCause.ENTITY_ATTACK, dmgSrc, 4.0));
            check(playedSounds.equals(List.of(Sound.ENTITY_WOLF_HURT)),
                    "Silent wolf in quiet/stealth mode plays ENTITY_WOLF_HURT on non-lethal damage");

            isAdult[0] = false;
            playedSounds.clear();
            combatEvents.hurt(new org.bukkit.event.entity.EntityDamageEvent(wolf, org.bukkit.event.entity.EntityDamageEvent.DamageCause.ENTITY_ATTACK, dmgSrc, 4.0));
            check(playedSounds.equals(List.of(Sound.ENTITY_BABY_WOLF_HURT)),
                    "Silent baby wolf plays ENTITY_BABY_WOLF_HURT on damage");

            isAdult[0] = true;
            playedSounds.clear();
            combatEvents.hurt(new org.bukkit.event.entity.EntityDamageEvent(wolf, org.bukkit.event.entity.EntityDamageEvent.DamageCause.ENTITY_ATTACK, dmgSrc, 40.0));
            check(playedSounds.equals(List.of(Sound.ENTITY_WOLF_DEATH)),
                    "Silent wolf plays ENTITY_WOLF_DEATH on fatal damage");

            isSilent[0] = false;
            playedSounds.clear();
            combatEvents.hurt(new org.bukkit.event.entity.EntityDamageEvent(wolf, org.bukkit.event.entity.EntityDamageEvent.DamageCause.ENTITY_ATTACK, dmgSrc, 4.0));
            check(playedSounds.isEmpty(), "Non-silent wolf relies on vanilla hurt sound (zero double-sound echo)");

            // 4. Enhanced follow pathfinding modules
            app.cfg = defCfg;
            // a) Cobweb escape candidate
            cell000[0] = Material.COBWEB;
            Location at = new Location(world, 0.5, 64.0, 0.5);
            check(GuardDuty.webbed(at, 0.299), "Cobweb detected at wolf position");
            Location webExit = GuardDuty.wayOut(comp, at, 1, 0, 0.299);
            check(webExit != null && webExit.getX() > 1.0 && !GuardDuty.webbed(webExit, 0.299),
                    "Cobweb exit finds dry safe pad outside web");

            // b) Scaffolding escape check
            cell000[0] = Material.SCAFFOLDING;
            check(ScaffoldExit.touches(at, 0.299), "Scaffolding frame detected at wolf position");
            Location scaffExit = new Location(world, 1.5, 64.0, 0.5);
            check(ScaffoldExit.clear(comp, at, scaffExit), "Scaffolding exit validated onto clean adjacent ground");
            cell000[0] = Material.AIR;

            // c) Wide lateral lava/obstacle detour for Location target
            List<Location> detours = PvpTactics.findLavaDetourCandidates(wolf, new Location(world, 10.5, 64.0, 0.5), 1.0, null);
            check(!detours.isEmpty() && Math.abs(detours.getFirst().getZ() - 0.5) >= 3.0,
                    "Generalized wide lateral detour returns safe offset candidates for general follow");

            // d) Riverbank climb assist (Surf.lift)
            inWater[0] = true;
            jumped[0] = false;
            Surf.lift(comp, new Location(world, 0.5, 64.2, 0.5), new Location(world, 1.2, 65.0, 0.5));
            check(jumped[0], "Surf.lift triggers vanilla jump assist at 1-block riverbank lip");

            // e) Water surface buoyancy during follow (Pack.tick)
            underWater[0] = true;
            vel[0] = new org.bukkit.util.Vector(0, -0.05, 0);
            setField(comp, "care", new WolfCare(comp));
            Pack.tick(comp);
            check(vel[0].getY() >= 0.089, "Pack.tick applies surface buoyancy for swimming wolf following owner");
        } finally {
            PlatformBridge.ambientTimerTestHook = null;
            Voices.applySettings(defCfg);
            serverField.set(null, prevServer);
        }
        System.out.println("[PASS] testVoiceModesQuietHurtAndEnhancedFollow");
    }

    private static void testHornTruce() throws Exception {
        TrailFang app = OBJENESIS.newInstance(TrailFang.class);
        app.time = 1000L;
        Companion c = OBJENESIS.newInstance(Companion.class);
        setField(c, "app", app);
        check(!Truce.active(c), "Without a horn there is no truce");
        Truce.start(c);
        app.time += Truce.GATHER - 1;
        Truce.provoked(c);
        check(Truce.active(c), "A blow while the wolves come back does not turn them round");
        app.time++;
        Truce.provoked(c);
        check(!Truce.active(c), "An enemy that goes on attacking is fought");
        Truce.start(c);
        Truce.end(c);
        check(!Truce.active(c), "The owner can start the fight again at once");
        Truce.start(c);
        app.time += Truce.LENGTH;
        check(!Truce.active(c), "A forgotten horn runs out");
    }

    public static void main(String[] args) throws Exception {
        testDefaultConfigParity();
        testPlatformBridgeIsolation();
        testCollisionPlaneAndBenchmark();
        testConfigProblems();
        testReputationAndStandingConfig();
        testBalanceAndLocalization();
        testAdminCommandsAndCleanup();
        testTwoTierInteractionGuard();
        testPackSupplyAndPlayerCommands();
        testGrudgesFade();
        testGuestsAreOnlyWarned();
        testHornTruce();
        testTravelAndRosterRows();
        testFootholdsAndSwimming();
        testLowHealthWhineAndArrowDodgeModes();
        testOwnerHealthTailInCombat();
        testVoiceModesQuietHurtAndEnhancedFollow();
        System.out.println("ALL REFACTORED SUITE CHECKS PASSED (" + assertions + " assertions).");
    }
}
