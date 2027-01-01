package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import io.papermc.paper.datacomponent.DataComponentTypes;
import java.lang.StackWalker.Option;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.inventory.ItemStack;

/**
 * Central Paper/NMS compatibility adapter.
 *
 * All reflective server-internal lookups live here so Paper version upgrades
 * degrade cleanly with explicit startup diagnostics instead of silent breakage
 * or linkage crashes scattered across AI classes.
 */
final class PlatformBridge {
    private PlatformBridge() {}

    enum Capability {
        EXTENDED_NAV("Extended NMS Pathfinding (40-block)"),
        MOVE_CONTROL("Direct MoveControl Sub-block Steering"),
        COAT_TRIM("Transient Stem-Brush AABB Trim"),
        OWNER_COLLISION("Private Owner Collision Team Packet"),
        AMBIENT_TIMER("Pack Ambient Bark Throttling"),
        RAIL_MALUS("Wolf Rail Pathfinding Malus Reset"),
        ATTACK_RANGE_COMPONENT("Paper ATTACK_RANGE Data Component"),
        TAMABLE_RECALL_DETECT("StackWalker TamableAnimal Recall Guard"),
        OWNER_PASSTHROUGH("Owner-Use Metadata Passthrough (DATA_OWNERUUID_ID)"),
        OWNER_CALM_TAIL("Owner Health-Reflecting Tail in Combat"),
        DUMMY_BOT("Local Dummy Owner Bot Spawner");

        final String label;
        Capability(String label) { this.label = label; }
    }

    enum State { ACTIVE, FALLBACK, DISABLED, UNTESTED }

    // Runtime feature gates synced from Settings (default to 3.35.33 behavior).
    static volatile boolean extendedNavEnabled = true;
    static volatile int extendedNavBlocks = 40;
    static volatile boolean coatTrimEnabled = true;
    static volatile boolean ownerCollisionEnabled = true;
    static volatile boolean ambientTimerEnabled = true;
    static volatile boolean railMalusEnabled = true;
    static volatile boolean ownerPassthroughEnabled = true;
    static volatile boolean ownerCalmTailEnabled = true;

    private static final StackWalker CALLER = StackWalker.getInstance(Option.DROP_METHOD_INFO);
    private static final Map<Capability, State> states = new EnumMap<>(Capability.class);
    private static final Map<Capability, String> details = new EnumMap<>(Capability.class);

    static {
        for (Capability cap : Capability.values()) {
            states.put(cap, State.UNTESTED);
            details.put(cap, "not yet probed");
        }
        states.put(Capability.TAMABLE_RECALL_DETECT, State.ACTIVE);
        details.put(Capability.TAMABLE_RECALL_DETECT, "StackWalker ready");
    }

    static void applySettings(Settings cfg) {
        if (cfg == null) return;
        extendedNavEnabled = cfg.extendedNavRange;
        extendedNavBlocks = cfg.extendedNavBlocks;
        coatTrimEnabled = cfg.coatStemTrim;
        ownerCollisionEnabled = cfg.ownerCollisionPacket;
        ambientTimerEnabled = cfg.packVoiceThrottle;
        railMalusEnabled = cfg.ignoreRailMalus;
        ownerPassthroughEnabled = cfg.passthroughOwnerUse;
        ownerCalmTailEnabled = cfg.ownerHealthTailInCombat;
        if (!extendedNavEnabled) mark(Capability.EXTENDED_NAV, State.DISABLED, "disabled in config.yml");
        if (!coatTrimEnabled) mark(Capability.COAT_TRIM, State.DISABLED, "disabled in config.yml");
        if (!ownerCollisionEnabled) mark(Capability.OWNER_COLLISION, State.DISABLED, "disabled in config.yml");
        if (!ambientTimerEnabled) mark(Capability.AMBIENT_TIMER, State.DISABLED, "disabled in config.yml");
        if (!railMalusEnabled) mark(Capability.RAIL_MALUS, State.DISABLED, "disabled in config.yml");
        if (!ownerPassthroughEnabled) mark(Capability.OWNER_PASSTHROUGH, State.DISABLED, "disabled in config.yml");
        if (!ownerCalmTailEnabled) mark(Capability.OWNER_CALM_TAIL, State.DISABLED, "disabled in config.yml");
    }

    static void resetDefaults() {
        extendedNavEnabled = true;
        extendedNavBlocks = 40;
        coatTrimEnabled = true;
        ownerCollisionEnabled = true;
        ambientTimerEnabled = true;
        railMalusEnabled = true;
        ownerPassthroughEnabled = true;
        ownerCalmTailEnabled = true;
    }

    static synchronized void mark(Capability cap, State state, String detail) {
        states.put(cap, state);
        details.put(cap, detail);
    }

    static synchronized State stateOf(Capability cap) {
        return states.getOrDefault(cap, State.UNTESTED);
    }

    static synchronized String detailOf(Capability cap) {
        return details.getOrDefault(cap, "");
    }

    // -------------------------------------------------------------------------
    // 1. Extended NMS Pathfinding (NavRange)
    // -------------------------------------------------------------------------
    record NavApi(Method handle, Method navigation, Method normal, Method path,
                  Constructor<?> position, Constructor<?> result) {}

    private static final ClassValue<NavApi> NAV_CACHE = new ClassValue<>() {
        @Override
        protected NavApi computeValue(Class<?> wolfClass) {
            try {
                Method handle = wolfClass.getMethod("getHandle");
                Method navigation = handle.getReturnType().getMethod("getNavigation");
                Class<?> nav = navigation.getReturnType();
                ClassLoader loader = nav.getClassLoader();
                Class<?> pos = Class.forName("net.minecraft.core.BlockPos", false, loader);
                Method path = nav.getMethod("createPath", pos, int.class, int.class);
                Class<?> paper = Class.forName("com.destroystokyo.paper.entity.PaperPathfinder", false, loader);
                Class<?> wrapper = Class.forName(paper.getName() + "$PaperPathResult", false, loader);
                Constructor<?> result = wrapper.getDeclaredConstructor(paper, path.getReturnType());
                Method normal = nav.getDeclaredMethod("getMaxPathLength");
                if (!PathResult.class.isAssignableFrom(wrapper) || !result.trySetAccessible() || !normal.trySetAccessible()) {
                    mark(Capability.EXTENDED_NAV, State.FALLBACK, "PaperPathResult inaccessible");
                    return null;
                }
                mark(Capability.EXTENDED_NAV, extendedNavEnabled ? State.ACTIVE : State.DISABLED, "max=" + extendedNavBlocks + " blocks");
                return new NavApi(handle, navigation, normal, path, pos.getConstructor(int.class, int.class, int.class), result);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
                mark(Capability.EXTENDED_NAV, State.FALLBACK, unavailable.getClass().getSimpleName());
                return null;
            }
        }
    };

    static PathResult findExtendedPath(Wolf wolf, Pathfinder finder, Location to, int maxBlocks) {
        if (!extendedNavEnabled) {
            return finder.findPath(to);
        }
        int limit = Math.max(16, maxBlocks);
        NavApi api = NAV_CACHE.get(wolf.getClass());
        if (api != null && api.result.getParameterTypes()[0].isInstance(finder)) {
            boolean requested = false;
            try {
                Object nav = api.navigation.invoke(api.handle.invoke(wolf));
                if (((Number) api.normal.invoke(nav)).doubleValue() < limit) {
                    Object pos = api.position.newInstance(to.getBlockX(), to.getBlockY(), to.getBlockZ());
                    requested = true;
                    Object path = api.path.invoke(nav, pos, 0, limit);
                    return path == null ? null : (PathResult) api.result.newInstance(finder, path);
                }
            } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
                mark(Capability.EXTENDED_NAV, State.FALLBACK, unavailable.getClass().getSimpleName());
                if (requested) return null;
            }
        }
        return finder.findPath(to);
    }

    record WideApi(Method multiplier, Method reset, Field target) {}

    private static final ClassValue<WideApi> WIDE_CACHE = new ClassValue<>() {
        @Override
        protected WideApi computeValue(Class<?> wolfClass) {
            NavApi api = NAV_CACHE.get(wolfClass);
            if (api == null) return null;
            try {
                Class<?> nav = api.navigation.getReturnType();
                Field target = nav.getDeclaredField("targetPos");
                if (!target.trySetAccessible()) return null;
                return new WideApi(nav.getMethod("setMaxVisitedNodesMultiplier", float.class),
                        nav.getMethod("resetMaxVisitedNodesMultiplier"), target);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
                return null;
            }
        }
    };

    static boolean supportsWidePath(Wolf wolf) {
        if (!extendedNavEnabled || WIDE_CACHE.get(wolf.getClass()) == null) return false;
        return NAV_CACHE.get(wolf.getClass()).result.getParameterTypes()[0].isInstance(wolf.getPathfinder());
    }

    /** Null when nothing was found or this server does not offer the search. The caller keeps its own path. */
    static PathResult findWidePath(Wolf wolf, Location to, int maxBlocks, float nodes) {
        if (!extendedNavEnabled || to == null) return null;
        NavApi api = NAV_CACHE.get(wolf.getClass());
        WideApi wide = WIDE_CACHE.get(wolf.getClass());
        Pathfinder finder = wolf.getPathfinder();
        if (api == null || wide == null || !api.result.getParameterTypes()[0].isInstance(finder)) return null;
        try {
            Object nav = api.navigation.invoke(api.handle.invoke(wolf));
            Object pos = api.position.newInstance(to.getBlockX(), to.getBlockY(), to.getBlockZ());
            // Vanilla hands back the path in progress when asked for the same
            // target again. The shorter search just before this one asked for it.
            wide.target.set(nav, null);
            wide.multiplier.invoke(nav, nodes);
            Object path;
            try {
                path = api.path.invoke(nav, pos, 0, maxBlocks);
            } finally {
                wide.reset.invoke(nav);
            }
            return path == null ? null : (PathResult) api.result.newInstance(finder, path);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return null;
        }
    }

    // -------------------------------------------------------------------------
    // 2. Direct MoveControl Sub-block Steering (Precision)
    // -------------------------------------------------------------------------
    record MoveApi(Method handle, Method control, Method wanted) {}

    private static final ClassValue<MoveApi> MOVE_CACHE = new ClassValue<>() {
        @Override
        protected MoveApi computeValue(Class<?> wolfClass) {
            try {
                Method h = wolfClass.getMethod("getHandle");
                Method ctl = h.getReturnType().getMethod("getMoveControl");
                Method aim = ctl.getReturnType().getMethod("setWantedPosition",
                        double.class, double.class, double.class, double.class);
                mark(Capability.MOVE_CONTROL, State.ACTIVE, "MoveControl.setWantedPosition");
                return new MoveApi(h, ctl, aim);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError absent) {
                mark(Capability.MOVE_CONTROL, State.FALLBACK, absent.getClass().getSimpleName());
                return null;
            }
        }
    };

    static boolean hasMoveControl(Wolf wolf) {
        return wolf != null && MOVE_CACHE.get(wolf.getClass()) != null;
    }

    static boolean steerMoveControl(Wolf wolf, Location at, double speed) {
        MoveApi api = MOVE_CACHE.get(wolf.getClass());
        if (api == null || !(speed > 0)) return false;
        try {
            Object controller = api.control.invoke(api.handle.invoke(wolf));
            api.wanted.invoke(controller, at.getX(), at.getY(), at.getZ(), speed);
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            mark(Capability.MOVE_CONTROL, State.FALLBACK, unavailable.getClass().getSimpleName());
            return false;
        }
    }

    // -------------------------------------------------------------------------
    // 3. Transient AABB Trim for Stem Brushing (Coat)
    // -------------------------------------------------------------------------
    record BoxApi(Method handle, Method box, Method replace, Constructor<?> create) {}

    private static final ClassValue<BoxApi> BOX_CACHE = new ClassValue<>() {
        @Override
        protected BoxApi computeValue(Class<?> wolfClass) {
            try {
                Method handle = wolfClass.getMethod("getHandle");
                Class<?> type = handle.getReturnType();
                Method box = type.getMethod("getBoundingBox");
                Class<?> kind = box.getReturnType();
                BoxApi api = new BoxApi(handle, box, type.getMethod("setBoundingBox", kind),
                        kind.getConstructor(double.class, double.class, double.class,
                                double.class, double.class, double.class));
                mark(Capability.COAT_TRIM, coatTrimEnabled ? State.ACTIVE : State.DISABLED, "AABB flank trim <= 1/16");
                return api;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError missing) {
                mark(Capability.COAT_TRIM, State.FALLBACK, missing.getClass().getSimpleName());
                return null;
            }
        }
    };

    static BoxApi boxApi(Wolf wolf) {
        if (!coatTrimEnabled || wolf == null) return null;
        return BOX_CACHE.get(wolf.getClass());
    }

    // -------------------------------------------------------------------------
    // 4. Private Owner Collision Team Packet (OwnerContact)
    // -------------------------------------------------------------------------
    static final class TeamPacketApi {
        final Constructor<?> boardCtor;
        final Constructor<?> teamCtor;
        final Method setRule;
        final Method getPlayers;
        final Method createAdd;
        final Method createRemove;
        final Method createPlayer;
        final Object never;
        final Object actionAdd;
        final Object actionRemove;
        final Class<?> packetType;
        private Method getHandle;
        private Field connectionField;
        private Method sendPacket;

        private TeamPacketApi() throws ReflectiveOperationException {
            Class<?> board = Class.forName("net.minecraft.world.scores.Scoreboard");
            Class<?> type = Class.forName("net.minecraft.world.scores.PlayerTeam");
            Class<?> rule = Class.forName("net.minecraft.world.scores.Team$CollisionRule");
            Class<?> pkt = Class.forName("net.minecraft.network.protocol.game.ClientboundSetPlayerTeamPacket");
            Class<?> action = Class.forName("net.minecraft.network.protocol.game.ClientboundSetPlayerTeamPacket$Action");
            this.boardCtor = board.getConstructor();
            this.teamCtor = type.getConstructor(board, String.class);
            this.setRule = type.getMethod("setCollisionRule", rule);
            this.never = rule.getField("NEVER").get(null);
            this.getPlayers = type.getMethod("getPlayers");
            this.createAdd = pkt.getMethod("createAddOrModifyPacket", type, boolean.class);
            this.createRemove = pkt.getMethod("createRemovePacket", type);
            this.createPlayer = pkt.getMethod("createPlayerPacket", type, String.class, action);
            this.actionAdd = action.getField("ADD").get(null);
            this.actionRemove = action.getField("REMOVE").get(null);
            this.packetType = Class.forName("net.minecraft.network.protocol.Packet");
        }

        @SuppressWarnings("unchecked")
        Object createTeam(String name, Set<String> entries) throws ReflectiveOperationException {
            Object team = this.teamCtor.newInstance(this.boardCtor.newInstance(), name);
            this.setRule.invoke(team, this.never);
            ((Collection<String>) this.getPlayers.invoke(team)).addAll(entries);
            return team;
        }

        @SuppressWarnings("unchecked")
        Collection<String> members(Object team) throws ReflectiveOperationException {
            return (Collection<String>) this.getPlayers.invoke(team);
        }

        void sendTeam(Player player, Object team, boolean add) throws ReflectiveOperationException {
            deliver(player, add ? this.createAdd.invoke(null, team, true) : this.createRemove.invoke(null, team));
        }

        void sendEntry(Player player, Object team, String entry, boolean add) throws ReflectiveOperationException {
            deliver(player, this.createPlayer.invoke(null, team, entry, add ? this.actionAdd : this.actionRemove));
        }

        private void deliver(Player p, Object packet) throws ReflectiveOperationException {
            if (this.getHandle == null) this.getHandle = p.getClass().getMethod("getHandle");
            Object handle = this.getHandle.invoke(p);
            if (this.connectionField == null) this.connectionField = handle.getClass().getField("connection");
            Object connection = this.connectionField.get(handle);
            if (this.sendPacket == null) this.sendPacket = connection.getClass().getMethod("send", this.packetType);
            this.sendPacket.invoke(connection, packet);
        }
    }

    private static volatile TeamPacketApi teamApi;
    private static volatile boolean teamApiFailed;

    static TeamPacketApi teamPacketApi() {
        if (!ownerCollisionEnabled || teamApiFailed) return null;
        if (teamApi != null) return teamApi;
        try {
            teamApi = new TeamPacketApi();
            mark(Capability.OWNER_COLLISION, State.ACTIVE, "ClientboundSetPlayerTeamPacket");
            return teamApi;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            teamApiFailed = true;
            mark(Capability.OWNER_COLLISION, State.FALLBACK, ex.getClass().getSimpleName());
            return null;
        }
    }

    // -------------------------------------------------------------------------
    // 5. Ambient Bark Timer (PackVoices)
    // -------------------------------------------------------------------------
    private static Method ambientHandle;
    private static Field ambientTimerField;
    private static volatile boolean ambientFailed;

    interface AmbientTimerHook {
        boolean adjust(Wolf wolf, double frequency, boolean alreadyWaiting);
    }

    static volatile AmbientTimerHook ambientTimerTestHook;

    static boolean adjustAmbientSoundTime(Wolf wolf, double frequency, boolean alreadyWaiting) {
        if (!ambientTimerEnabled) return alreadyWaiting;
        AmbientTimerHook hook = ambientTimerTestHook;
        if (hook != null) {
            return hook.adjust(wolf, Math.clamp(frequency, 0.02, 1.0), alreadyWaiting);
        }
        if (ambientFailed) return alreadyWaiting;
        double rate = Math.clamp(frequency, 0.02, 1.0);
        try {
            if (ambientHandle == null) ambientHandle = wolf.getClass().getMethod("getHandle");
            Object mob = ambientHandle.invoke(wolf);
            if (ambientTimerField == null) {
                for (Class<?> k = mob.getClass(); k != null; k = k.getSuperclass()) {
                    try {
                        ambientTimerField = k.getDeclaredField("ambientSoundTime");
                        break;
                    } catch (NoSuchFieldException ignored) {}
                }
                if (ambientTimerField == null || ambientTimerField.getType() != int.class || !ambientTimerField.trySetAccessible()) {
                    throw new NoSuchFieldException("ambientSoundTime");
                }
                mark(Capability.AMBIENT_TIMER, State.ACTIVE, "Mob.ambientSoundTime");
            }
            int time = ambientTimerField.getInt(mob);
            if (time >= 0) return false;
            if (!alreadyWaiting) {
                ambientTimerField.setInt(mob, Math.max(-3600, (int) Math.round(time / rate)));
                return true;
            }
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            ambientFailed = true;
            mark(Capability.AMBIENT_TIMER, State.FALLBACK, ex.getClass().getSimpleName());
            return false;
        }
    }

    /** Keeps only this part of a wait that {@link #adjustAmbientSoundTime} has made longer. */
    static void shortenAmbientWait(Wolf wolf, double part) {
        if (!ambientTimerEnabled || ambientFailed || ambientTimerTestHook != null || ambientTimerField == null) return;
        try {
            Object mob = ambientHandle.invoke(wolf);
            int time = ambientTimerField.getInt(mob);
            if (time < 0) ambientTimerField.setInt(mob, (int) Math.round(time * Math.clamp(part, 0.0, 1.0)));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            ambientFailed = true;
            mark(Capability.AMBIENT_TIMER, State.FALLBACK, ex.getClass().getSimpleName());
        }
    }

    // -------------------------------------------------------------------------
    // 6. Wolf Rail Pathfinding Malus Reset (WolfCare)
    // -------------------------------------------------------------------------
    private static Method railHandle;
    private static Method setPathfindingMalus;
    private static Object railType;
    private static Object unpassableRailType;
    private static volatile boolean railFailed;

    @SuppressWarnings({"unchecked", "rawtypes"})
    static void clearRailMalus(Wolf wolf) {
        if (!railMalusEnabled || railFailed || wolf == null) return;
        try {
            if (railHandle == null) {
                railHandle = wolf.getClass().getMethod("getHandle");
                Class<?> pathType = Class.forName("net.minecraft.world.level.pathfinder.PathType");
                Class<?> mobClass = Class.forName("net.minecraft.world.entity.Mob");
                setPathfindingMalus = mobClass.getMethod("setPathfindingMalus", pathType, float.class);
                railType = Enum.valueOf((Class<Enum>) pathType.asSubclass(Enum.class), "RAIL");
                unpassableRailType = Enum.valueOf((Class<Enum>) pathType.asSubclass(Enum.class), "UNPASSABLE_RAIL");
                mark(Capability.RAIL_MALUS, State.ACTIVE, "PathType.RAIL/UNPASSABLE_RAIL=0");
            }
            Object mob = railHandle.invoke(wolf);
            setPathfindingMalus.invoke(mob, railType, 0.0F);
            setPathfindingMalus.invoke(mob, unpassableRailType, 0.0F);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            railFailed = true;
            mark(Capability.RAIL_MALUS, State.FALLBACK, ex.getClass().getSimpleName());
        }
    }

    private static Method wakeHandle;
    private static Field activatedTick;
    private static volatile boolean wakeFailed;

    /** The server moves an animal only every now and then while no player is near. This one has something to do. */
    static void wake(org.bukkit.entity.LivingEntity entity) {
        if (wakeFailed) return;
        try {
            if (activatedTick == null) {
                wakeHandle = Class.forName(Bukkit.getServer().getClass().getPackageName() + ".entity.CraftEntity").getMethod("getHandle");
                activatedTick = Class.forName("net.minecraft.world.entity.Entity").getField("activatedTick");
            }
            activatedTick.setLong(wakeHandle.invoke(entity), Bukkit.getCurrentTick() + 5L);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError absent) {
            wakeFailed = true;
        }
    }

    private static Method breedHandle;
    private static Method spawnChild;
    private static volatile boolean breedFailed;

    /** The game's own birth, with its event, its hearts and the coat of the parents. False when this server has no such thing. */
    static boolean breed(Wolf mother, Wolf father) {
        if (breedFailed) return false;
        try {
            if (spawnChild == null) {
                Class<?> animal = Class.forName("net.minecraft.world.entity.animal.Animal");
                breedHandle = mother.getClass().getMethod("getHandle");
                spawnChild = animal.getMethod("spawnChildFromBreeding", Class.forName("net.minecraft.server.level.ServerLevel"), animal);
            }
            Object level = mother.getWorld().getClass().getMethod("getHandle").invoke(mother.getWorld());
            spawnChild.invoke(breedHandle.invoke(mother), level, breedHandle.invoke(father));
            return true;
        } catch (java.lang.reflect.InvocationTargetException failed) {
            // The birth itself went wrong, for example in another plugin. The next one may work.
            Bukkit.getLogger().log(java.util.logging.Level.WARNING, "[TrailFang] A wolf could not breed", failed.getCause());
            return false;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError absent) {
            breedFailed = true;
            Bukkit.getLogger().warning("[TrailFang] Wolves cannot breed by themselves on this server: " + absent);
            return false;
        }
    }

    private static Method seatHandle;
    private static Method seatOrder;
    private static volatile boolean seatFailed;

    /** Whether the wolf was told to sit. The game takes the sitting pose off every passenger of a boat, so
     * {@link Wolf#isSitting()} cannot tell there. True as well when this server has no such thing. */
    static boolean orderedToSit(Wolf wolf) {
        if (seatFailed) return true;
        try {
            if (seatOrder == null) {
                seatHandle = wolf.getClass().getMethod("getHandle");
                seatOrder = seatHandle.getReturnType().getMethod("isOrderedToSit");
            }
            return (boolean) seatOrder.invoke(seatHandle.invoke(wolf));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError absent) {
            seatFailed = true;
            return true;
        }
    }

    private static Method waterHandle;
    private static Method getPathfindingMalus;
    private static Method setWaterMalus;
    private static Object waterType;
    private static Object waterBorderType;
    private static volatile boolean waterFailed;

    /** What a step into water costs this wolf when it looks for a way. Vanilla's 8 leads round every puddle.
     * Returns the cost of water and of its edge from before, or null when this server has no such thing. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    static float[] waterMalus(Wolf wolf, float water, float border) {
        if (waterFailed) return null;
        try {
            if (waterType == null) {
                Class<?> pathType = Class.forName("net.minecraft.world.level.pathfinder.PathType");
                Class<?> mobClass = Class.forName("net.minecraft.world.entity.Mob");
                waterHandle = wolf.getClass().getMethod("getHandle");
                getPathfindingMalus = mobClass.getMethod("getPathfindingMalus", pathType);
                setWaterMalus = mobClass.getMethod("setPathfindingMalus", pathType, float.class);
                waterBorderType = Enum.valueOf((Class<Enum>) pathType.asSubclass(Enum.class), "WATER_BORDER");
                waterType = Enum.valueOf((Class<Enum>) pathType.asSubclass(Enum.class), "WATER");
            }
            Object mob = waterHandle.invoke(wolf);
            float[] before = {(Float) getPathfindingMalus.invoke(mob, waterType), (Float) getPathfindingMalus.invoke(mob, waterBorderType)};
            setWaterMalus.invoke(mob, waterType, water);
            setWaterMalus.invoke(mob, waterBorderType, border);
            return before;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            waterFailed = true;
            return null;
        }
    }

    // -------------------------------------------------------------------------
    // 7. Vanilla TamableAnimal Recall Detection (TrailFang.recallSide)
    // -------------------------------------------------------------------------
    static boolean isVanillaTamableTeleport() {
        return CALLER.walk(frames -> frames.limit(48L).anyMatch(
                frame -> frame.getClassName().equals("net.minecraft.world.entity.TamableAnimal")));
    }

    // -------------------------------------------------------------------------
    // 8. Paper ATTACK_RANGE Data Component (BiteWindow / ThreatCheck)
    // -------------------------------------------------------------------------
    static double itemMaxAttackReach(ItemStack item, double fallback) {
        if (item == null || item.getType() == org.bukkit.Material.AIR || item.getType() == org.bukkit.Material.CAVE_AIR || item.getType() == org.bukkit.Material.VOID_AIR) return fallback;
        try {
            var weapon = item.getData(DataComponentTypes.ATTACK_RANGE);
            if (stateOf(Capability.ATTACK_RANGE_COMPONENT) == State.UNTESTED) {
                mark(Capability.ATTACK_RANGE_COMPONENT, State.ACTIVE, "Paper DataComponentTypes.ATTACK_RANGE");
            }
            if (weapon != null) {
                double range = weapon.maxReach() + weapon.hitboxMargin();
                if (Double.isFinite(range) && range >= 0) return Math.max(range, fallback);
            }
        } catch (LinkageError | UnsupportedOperationException unavailable) {
            mark(Capability.ATTACK_RANGE_COMPONENT, State.FALLBACK, unavailable.getClass().getSimpleName());
        }
        return fallback;
    }

    static ThreatCheck.Reach mobWeaponReach(ItemStack hand) {
        if (hand == null || hand.isEmpty()) return null;
        try {
            var r = hand.getData(DataComponentTypes.ATTACK_RANGE);
            if (stateOf(Capability.ATTACK_RANGE_COMPONENT) == State.UNTESTED) {
                mark(Capability.ATTACK_RANGE_COMPONENT, State.ACTIVE, "Paper DataComponentTypes.ATTACK_RANGE");
            }
            if (r == null) return null;
            return new ThreatCheck.Reach(r.minReach() * r.mobFactor(), r.maxReach() * r.mobFactor(), r.hitboxMargin());
        } catch (LinkageError | UnsupportedOperationException unavailable) {
            mark(Capability.ATTACK_RANGE_COMPONENT, State.FALLBACK, unavailable.getClass().getSimpleName());
            return null;
        }
    }

    // -------------------------------------------------------------------------
    // Shared ServerPlayer Packet Delivery & 9. Owner-Use Metadata Passthrough
    // -------------------------------------------------------------------------
    private static Method sharedPlayerHandle;
    private static Field sharedPlayerConnection;
    private static Method sharedConnectionSend;
    private static Class<?> sharedPacketBase;

    static void sendPacket(Player player, Object packet) throws ReflectiveOperationException {
        if (sharedPacketBase == null) {
            sharedPacketBase = Class.forName("net.minecraft.network.protocol.Packet");
        }
        if (sharedPlayerHandle == null) {
            sharedPlayerHandle = player.getClass().getMethod("getHandle");
        }
        Object handle = sharedPlayerHandle.invoke(player);
        if (sharedPlayerConnection == null) {
            sharedPlayerConnection = handle.getClass().getField("connection");
        }
        Object connection = sharedPlayerConnection.get(handle);
        if (sharedConnectionSend == null) {
            sharedConnectionSend = connection.getClass().getMethod("send", sharedPacketBase);
        }
        sharedConnectionSend.invoke(connection, packet);
    }

    interface PassthroughSink {
        boolean send(Player viewer, Wolf wolf, boolean hideOwner);
    }

    private static final class OwnerPassthroughApi {
        final Class<?> accessorClass;
        final Object ownerAccessor;
        final Method dataValueCreate;
        final Constructor<?> packetCtor;
        private Method wolfHandle;
        private Method getEntityData;
        private Method entityDataGet;
        private Method getId;

        private OwnerPassthroughApi() throws ReflectiveOperationException {
            Class<?> tamable = Class.forName("net.minecraft.world.entity.TamableAnimal");
            this.accessorClass = Class.forName("net.minecraft.network.syncher.EntityDataAccessor");
            Class<?> dataValueClass = Class.forName("net.minecraft.network.syncher.SynchedEntityData$DataValue");
            Class<?> packetClass = Class.forName("net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket");

            Object found = null;
            try {
                Field f = tamable.getDeclaredField("DATA_OWNERUUID_ID");
                f.setAccessible(true);
                found = f.get(null);
            } catch (NoSuchFieldException ignored) {
                for (Field f : tamable.getDeclaredFields()) {
                    if (Modifier.isStatic(f.getModifiers()) && this.accessorClass.isAssignableFrom(f.getType())) {
                        f.setAccessible(true);
                        Object candidate = f.get(null);
                        if (candidate != null && !f.getName().contains("FLAG")) {
                            found = candidate;
                            break;
                        }
                    }
                }
            }
            if (found == null) {
                throw new NoSuchFieldException("TamableAnimal owner EntityDataAccessor");
            }
            this.ownerAccessor = found;
            this.dataValueCreate = dataValueClass.getMethod("create", this.accessorClass, Object.class);
            this.packetCtor = packetClass.getConstructor(int.class, List.class);
        }

        boolean send(Player viewer, Wolf wolf, boolean hideOwner) throws ReflectiveOperationException {
            if (this.wolfHandle == null) {
                this.wolfHandle = wolf.getClass().getMethod("getHandle");
                Class<?> nmsEntity = this.wolfHandle.getReturnType();
                this.getEntityData = nmsEntity.getMethod("getEntityData");
                this.getId = nmsEntity.getMethod("getId");
                this.entityDataGet = this.getEntityData.getReturnType().getMethod("get", this.accessorClass);
            }
            Object nmsWolf = this.wolfHandle.invoke(wolf);
            int entityId = (Integer) this.getId.invoke(nmsWolf);
            Object entityData = this.getEntityData.invoke(nmsWolf);
            Object liveValue = this.entityDataGet.invoke(entityData, this.ownerAccessor);
            if (!(liveValue instanceof Optional<?>)) {
                throw new IllegalStateException("TamableAnimal owner accessor did not return Optional");
            }
            Object value = hideOwner ? Optional.empty() : liveValue;
            Object packed = this.dataValueCreate.invoke(null, this.ownerAccessor, value);
            Object packet = this.packetCtor.newInstance(entityId, List.of(packed));
            sendPacket(viewer, packet);
            return true;
        }
    }

    private static volatile OwnerPassthroughApi ownerPassthroughApi;
    private static volatile boolean ownerPassthroughFailed;
    static volatile PassthroughSink passthroughTestHook;

    static boolean isOwnerPassthroughAvailable() {
        if (!ownerPassthroughEnabled) return false;
        if (passthroughTestHook != null) return true;
        return ownerPassthroughApi() != null;
    }

    private static OwnerPassthroughApi ownerPassthroughApi() {
        if (!ownerPassthroughEnabled || ownerPassthroughFailed) return null;
        if (ownerPassthroughApi != null) return ownerPassthroughApi;
        try {
            ownerPassthroughApi = new OwnerPassthroughApi();
            mark(Capability.OWNER_PASSTHROUGH, State.ACTIVE, "ClientboundSetEntityDataPacket (DATA_OWNERUUID_ID)");
            return ownerPassthroughApi;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            ownerPassthroughFailed = true;
            mark(Capability.OWNER_PASSTHROUGH, State.FALLBACK, ex.getClass().getSimpleName());
            return null;
        }
    }

    static boolean sendOwnerPassthrough(Player viewer, Wolf wolf, boolean hideOwner) {
        if (viewer == null || wolf == null) return false;
        if (hideOwner && !ownerPassthroughEnabled) return false;
        PassthroughSink hook = passthroughTestHook;
        if (hook != null) {
            boolean ok = hook.send(viewer, wolf, hideOwner);
            if (ok) {
                mark(Capability.OWNER_PASSTHROUGH, State.ACTIVE, "test hook active");
            }
            return ok;
        }
        OwnerPassthroughApi api = hideOwner ? ownerPassthroughApi() : ownerPassthroughApi;
        if (api == null) return false;
        try {
            return api.send(viewer, wolf, hideOwner);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            ownerPassthroughFailed = true;
            mark(Capability.OWNER_PASSTHROUGH, State.FALLBACK, ex.getClass().getSimpleName());
            return false;
        }
    }

    // -------------------------------------------------------------------------
    // 10. Owner Health-Reflecting Tail in Combat (Wolf Anger Metadata Override)
    // -------------------------------------------------------------------------
    interface CalmTailSink {
        boolean send(Player viewer, Wolf wolf, boolean calm);
    }

    private static final class OwnerCalmTailApi {
        final Class<?> accessorClass;
        final Object angerAccessor;
        final String fieldName;
        final Method dataValueCreate;
        final Constructor<?> packetCtor;
        private Method wolfHandle;
        private Method getEntityData;
        private Method entityDataGet;
        private Method getId;

        private OwnerCalmTailApi(Class<?> nmsWolfClass) throws ReflectiveOperationException {
            Class<?> wolfClass = nmsWolfClass != null ? nmsWolfClass : resolveNmsWolfClass();
            this.accessorClass = Class.forName("net.minecraft.network.syncher.EntityDataAccessor");
            Class<?> dataValueClass = Class.forName("net.minecraft.network.syncher.SynchedEntityData$DataValue");
            Class<?> packetClass = Class.forName("net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket");

            Field matched = findAngerField(wolfClass, this.accessorClass);
            if (matched == null) {
                throw new NoSuchFieldException("Wolf anger EntityDataAccessor");
            }
            matched.setAccessible(true);
            Object found = matched.get(null);
            if (found == null) {
                throw new NoSuchFieldException("Wolf anger EntityDataAccessor was null");
            }
            this.angerAccessor = found;
            this.fieldName = matched.getName();
            this.dataValueCreate = dataValueClass.getMethod("create", this.accessorClass, Object.class);
            this.packetCtor = packetClass.getConstructor(int.class, List.class);
        }

        private static Class<?> resolveNmsWolfClass() throws ClassNotFoundException {
            try {
                return Class.forName("net.minecraft.world.entity.animal.wolf.Wolf");
            } catch (ClassNotFoundException ignored) {
                return Class.forName("net.minecraft.world.entity.animal.Wolf");
            }
        }

        private static Field findAngerField(Class<?> wolfClass, Class<?> accessorClass) {
            for (String preferred : List.of("DATA_ANGER_END_TIME", "DATA_REMAINING_ANGER_TIME")) {
                for (Class<?> c = wolfClass; c != null && c != Object.class; c = c.getSuperclass()) {
                    try {
                        Field f = c.getDeclaredField(preferred);
                        if (Modifier.isStatic(f.getModifiers()) && accessorClass.isAssignableFrom(f.getType())) {
                            return f;
                        }
                    } catch (NoSuchFieldException ignored) {
                    }
                }
            }
            for (Class<?> c = wolfClass; c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field f : c.getDeclaredFields()) {
                    if (Modifier.isStatic(f.getModifiers())
                        && accessorClass.isAssignableFrom(f.getType())
                        && f.getName().toUpperCase(java.util.Locale.ROOT).contains("ANGER")) {
                        return f;
                    }
                }
            }
            return null;
        }

        private void ensureWolfMethods(Wolf wolf) throws ReflectiveOperationException {
            if (this.wolfHandle == null) {
                this.wolfHandle = wolf.getClass().getMethod("getHandle");
                Class<?> nmsEntity = this.wolfHandle.getReturnType();
                this.getEntityData = nmsEntity.getMethod("getEntityData");
                this.getId = nmsEntity.getMethod("getId");
                this.entityDataGet = this.getEntityData.getReturnType().getMethod("get", this.accessorClass);
            }
        }

        Object read(Wolf wolf) throws ReflectiveOperationException {
            ensureWolfMethods(wolf);
            Object nmsWolf = this.wolfHandle.invoke(wolf);
            Object entityData = this.getEntityData.invoke(nmsWolf);
            return this.entityDataGet.invoke(entityData, this.angerAccessor);
        }

        boolean send(Player viewer, Wolf wolf, boolean calm) throws ReflectiveOperationException {
            ensureWolfMethods(wolf);
            Object nmsWolf = this.wolfHandle.invoke(wolf);
            int entityId = (Integer) this.getId.invoke(nmsWolf);
            Object entityData = this.getEntityData.invoke(nmsWolf);
            Object liveValue = this.entityDataGet.invoke(entityData, this.angerAccessor);
            Object calmValue;
            if (liveValue instanceof Long) {
                calmValue = -1L;
            } else if (liveValue instanceof Integer) {
                calmValue = 0;
            } else if (liveValue instanceof Boolean) {
                calmValue = Boolean.FALSE;
            } else {
                throw new IllegalStateException("Unsupported wolf anger metadata type: " + (liveValue == null ? "null" : liveValue.getClass().getName()));
            }
            Object value = calm ? calmValue : liveValue;
            Object packed = this.dataValueCreate.invoke(null, this.angerAccessor, value);
            Object packet = this.packetCtor.newInstance(entityId, List.of(packed));
            sendPacket(viewer, packet);
            return true;
        }
    }

    private static volatile OwnerCalmTailApi ownerCalmTailApi;
    private static volatile boolean ownerCalmTailFailed;
    static volatile CalmTailSink calmTailTestHook;
    static volatile java.util.function.Function<Wolf, Object> angerReadTestHook;

    static boolean isOwnerCalmTailAvailable() {
        if (!ownerCalmTailEnabled) return false;
        if (calmTailTestHook != null) return true;
        return ownerCalmTailApi(null) != null;
    }

    private static OwnerCalmTailApi ownerCalmTailApi(Wolf sampleWolf) {
        if (!ownerCalmTailEnabled || ownerCalmTailFailed) return null;
        if (ownerCalmTailApi != null) return ownerCalmTailApi;
        try {
            Class<?> nmsClass = null;
            if (sampleWolf != null) {
                try {
                    nmsClass = sampleWolf.getClass().getMethod("getHandle").getReturnType();
                } catch (ReflectiveOperationException ignored) {
                }
            }
            ownerCalmTailApi = new OwnerCalmTailApi(nmsClass);
            mark(Capability.OWNER_CALM_TAIL, State.ACTIVE, "ClientboundSetEntityDataPacket (" + ownerCalmTailApi.fieldName + ")");
            return ownerCalmTailApi;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            ownerCalmTailFailed = true;
            mark(Capability.OWNER_CALM_TAIL, State.FALLBACK, ex.getClass().getSimpleName());
            return null;
        }
    }

    static Object readAngerMetadata(Wolf wolf) {
        if (wolf == null || !ownerCalmTailEnabled) return null;
        var hook = angerReadTestHook;
        if (hook != null) {
            return hook.apply(wolf);
        }
        OwnerCalmTailApi api = ownerCalmTailApi(wolf);
        if (api == null) return null;
        try {
            return api.read(wolf);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            ownerCalmTailFailed = true;
            mark(Capability.OWNER_CALM_TAIL, State.FALLBACK, ex.getClass().getSimpleName());
            return null;
        }
    }

    static boolean sendOwnerCalmTail(Player viewer, Wolf wolf, boolean calm) {
        if (viewer == null || wolf == null) return false;
        if (calm && !ownerCalmTailEnabled) return false;
        CalmTailSink hook = calmTailTestHook;
        if (hook != null) {
            boolean ok = hook.send(viewer, wolf, calm);
            if (ok) {
                mark(Capability.OWNER_CALM_TAIL, State.ACTIVE, "test hook active");
            }
            return ok;
        }
        OwnerCalmTailApi api = calm ? ownerCalmTailApi(wolf) : ownerCalmTailApi;
        if (api == null) return false;
        try {
            return api.send(viewer, wolf, calm);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            ownerCalmTailFailed = true;
            mark(Capability.OWNER_CALM_TAIL, State.FALLBACK, ex.getClass().getSimpleName());
            return false;
        }
    }

    // -------------------------------------------------------------------------
    // Startup Probing & Diagnostics
    // -------------------------------------------------------------------------
    static void probeOnStartup(TrailFang app) {
        try {
            if (DataComponentTypes.ATTACK_RANGE != null) {
                mark(Capability.ATTACK_RANGE_COMPONENT, State.ACTIVE, "Paper DataComponentTypes.ATTACK_RANGE");
            }
        } catch (LinkageError | RuntimeException ex) {
            mark(Capability.ATTACK_RANGE_COMPONENT, State.FALLBACK, ex.getClass().getSimpleName());
        }
        List<World> worlds = Bukkit.getWorlds();
        if (!worlds.isEmpty()) {
            World w = worlds.getFirst();
            boolean botOk = DummyOwner.isSupported(w);
            mark(Capability.DUMMY_BOT, botOk ? State.ACTIVE : State.FALLBACK,
                    botOk ? "ServerPlayer reflection ready" : "server internals mismatch");
            for (Wolf wolf : w.getEntitiesByClass(Wolf.class)) {
                NAV_CACHE.get(wolf.getClass());
                MOVE_CACHE.get(wolf.getClass());
                BOX_CACHE.get(wolf.getClass());
                break;
            }
        }
        if (ownerCollisionEnabled) {
            teamPacketApi();
        }
        if (ownerPassthroughEnabled) {
            ownerPassthroughApi();
        }
        if (ownerCalmTailEnabled) {
            ownerCalmTailApi(null);
        }
        logSummary(app);
    }

    static void logSummary(TrailFang app) {
        Logger log = app.getLogger();
        String serverVer;
        try {
            serverVer = Bukkit.getVersion() + " (API " + Bukkit.getBukkitVersion() + ")";
        } catch (RuntimeException ex) {
            serverVer = "unknown";
        }
        StringBuilder sb = new StringBuilder("PlatformBridge compatibility report on ").append(serverVer).append(":");
        int fallbacks = 0;
        for (Capability cap : Capability.values()) {
            State st = stateOf(cap);
            if (st == State.FALLBACK) fallbacks++;
            sb.append("\n  - ").append(cap.name()).append(": ").append(st).append(" (").append(detailOf(cap)).append(")");
        }
        if (fallbacks > 0) {
            log.warning(sb.toString());
        } else {
            log.info(sb.toString());
        }
    }
}
