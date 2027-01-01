package dev.trailfang;

import com.destroystokyo.paper.entity.ai.GoalKey;
import com.destroystokyo.paper.entity.ai.MobGoals;
import com.destroystokyo.paper.entity.ai.VanillaGoal;
import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent;
import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent;
import io.papermc.paper.event.entity.EntityMoveEvent;
import io.papermc.paper.event.entity.EntityToggleSitEvent;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;
import java.util.logging.Level;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.bukkit.Bukkit;
import org.bukkit.DyeColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.Event.Result;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityTameEvent;
import org.bukkit.event.entity.EntityTeleportEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.GenericGameEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

public final class TrailFang extends JavaPlugin implements Listener {
    static final double PACK_SIT_RADIUS = 12.0;
    static final double HORN_RADIUS = 64.0;
    final Map<UUID, Companion> pets = new LinkedHashMap<>();
    final Set<UUID> failed = new HashSet<>();
    private final Map<UUID, TrailFang.Digging> digging = new HashMap<>();
    private final Map<UUID, TrailFang.VerticalShaft> shafts = new HashMap<>();
    final Column columns = new Column(this);
    final Burrow burrows = new Burrow(this);
    private final Map<UUID, TrailFang.SitIntent> sitIntents = new HashMap<>();
    private final Map<UUID, Long> lastInteractTick = new HashMap<>();
    private final Map<UUID, Long> lastToggleTick = new HashMap<>();
    boolean syncingPack;
    final OwnerContact contact = new OwnerContact(this);
    final Hazards hazards = new Hazards(this);
    final WolfCare.Lookout lookout = new WolfCare.Lookout();
    NamespacedKey swordKey;
    NamespacedKey foodKey;
    NamespacedKey bagKey;
    NamespacedKey grudgeKey;
    NamespacedKey waryKey;
    NamespacedKey sitHomeKey;
    NamespacedKey dummyKey;
    NamespacedKey lockKey;
    NamespacedKey quietKey;
    NamespacedKey burnKey;
    GoalKey<Wolf> goalKey;
    GoalKey<Wolf> pvpGoalKey;
    GoalKey<Wolf> spearGoalKey;
    Settings cfg;
    Combat combat;
    CombatEvents combatEvents;
    Forage forage;
    Roster roster;
    GuardLog guardLog;
    Wild wild;
    GuardPatrol patrol;
    Armor armor;
    Visuals visuals;
    ExistingWolves existing;
    DummyOwner dummies;
    CollisionPlane collisionPlane;
    final Mechanisms mechanisms = new Mechanisms();
    TickSample tickSample;
    Faults faults;
    InteractionGuard interactionGuard;
    OwnerTailDisplay ownerTail;
    TrustList trust;
    long time;
    int paths;
    private long crowdedUntil;
    private long widePathAt = -5L;
    TerrainMaps terrain = new TerrainMaps();
    final Atlas atlas = new Atlas();
    final HitboxMeshes meshes = new HitboxMeshes();
    /** The same ground, with magma blocks, campfires and berry bushes on it. */
    final HitboxMeshes boldMeshes = new HitboxMeshes(true);
    int surfacePlans;

    record CleanupResult(int wolves, int modifiers, int standingCleared) {}

    void applySubsystemSettings(Settings s) {
        if (s == null) return;
        LocaleText.applySettings(s);
        PlatformBridge.applySettings(s);
        CollisionPlane.applySettings(s);
        WolfGear.applySettings(s);
        Standing.applySettings(s);
        Temperament.applySettings(s);
        Voices.applySettings(s);
        if (this.tickSample != null) {
            this.tickSample.setPeriodicLog(s.measureTicks);
        }
    }

    /** Why config.yml cannot be read, or null. Bukkit itself only logs this and falls back to all defaults. */
    String configError() {
        File file = new File(this.getDataFolder(), "config.yml");
        if (!file.isFile()) {
            return null;
        }

        try {
            new YamlConfiguration().load(file);
            return null;
        } catch (IOException | InvalidConfigurationException ex) {
            // The parser names the start of the block first and the broken spot last.
            Matcher spot = Pattern.compile("line (\\d+), column (\\d+)").matcher(String.valueOf(ex.getMessage()));
            String at = null;
            while (spot.find()) {
                at = LocaleText.msg(spot.group(1) + "번째 줄 " + spot.group(2) + "번째 글자", "line " + spot.group(1) + ", column " + spot.group(2));
            }

            return at == null ? ex.getClass().getSimpleName() : at;
        }
    }

    private void logConfigProblems() {
        for (String problem : this.cfg.problems) {
            this.getLogger().warning("config.yml " + problem);
        }
    }

    int reloadPluginConfig() {
        boolean mineralArmor = WolfGear.mineralArmorEnabled;
        Settings previous = this.cfg;
        this.reloadConfig();
        this.cfg = new Settings(this.getConfig());
        this.applySubsystemSettings(this.cfg);
        this.logConfigProblems();
        CollisionPlane.clearAll();
        Reputation.onSettingsReload(this);
        if (!this.cfg.foresight) Pack.clearPredictions(this.time);
        if (!this.cfg.concert) Pack.clearConcerts();
        if (previous.wardRush != this.cfg.wardRush || previous.wardShieldRelease != this.cfg.wardShieldRelease)
            Pack.clearWardTurns();
        this.contact.markDirty();
        if (this.interactionGuard != null) {
            this.interactionGuard.restoreAll();
        }
        if (this.ownerTail != null) {
            this.ownerTail.restoreAll();
        }
        if (this.armor != null) {
            this.armor.close();
            this.armor.register();
            if (mineralArmor != WolfGear.mineralArmorEnabled) {
                Bukkit.updateRecipes();
                Bukkit.getOnlinePlayers().forEach(player -> PackRelations.unlock(this, player));
            }
        }
        int synced = 0;
        for (Companion c : List.copyOf(this.pets.values())) {
            if (c.wolf.isValid() && !c.wolf.isDead()) {
                c.care.attach();
                Pack.state(c).gear.sync(c, true);
                synced++;
            }
        }
        return synced;
    }

    CleanupResult cleanup(String rawMode) {
        String mode = rawMode == null || rawMode.isBlank() ? "all" : rawMode.trim().toLowerCase(Locale.ROOT);
        boolean cleanAttrs = "all".equals(mode) || "attributes".equals(mode);
        boolean cleanStanding = "all".equals(mode) || "standing".equals(mode);
        Coat.finish();
        CollisionPlane.clearAll();
        int wolves = 0;
        int removedModifiers = 0;
        if (cleanAttrs) {
            NamespacedKey emergencySpeed = new NamespacedKey("trailfang", "emergency_speed");
            NamespacedKey escapeStep = new NamespacedKey("trailfang", "escape_step");
            NamespacedKey sprintStep = new NamespacedKey("trailfang", "sprint_step");
            NamespacedKey lowStep = new NamespacedKey("trailfang", "low_step");
            NamespacedKey resistTough = new NamespacedKey("trailfang", "resistance_toughness");
            NamespacedKey burn = this.burnKey != null ? this.burnKey : new NamespacedKey("trailfang", "burning_time");
            for (World world : Bukkit.getWorlds()) {
                for (Wolf w : world.getEntitiesByClass(Wolf.class)) {
                    wolves++;
                    removedModifiers += removeMod(w, Attribute.MOVEMENT_SPEED, WolfForge.SPRINT);
                    removedModifiers += removeMod(w, Attribute.MOVEMENT_SPEED, emergencySpeed);
                    removedModifiers += removeMod(w, Attribute.MOVEMENT_SPEED, Motion.STRIDE);
                    removedModifiers += removeMod(w, Attribute.WATER_MOVEMENT_EFFICIENCY, Motion.STROKE);
                    removedModifiers += removeMod(w, Attribute.WATER_MOVEMENT_EFFICIENCY, WolfGear.SHELL);
                    removedModifiers += removeMod(w, Attribute.KNOCKBACK_RESISTANCE, WolfForge.RESIST);
                    removedModifiers += removeMod(w, Attribute.ARMOR_TOUGHNESS, resistTough);
                    removedModifiers += removeMod(w, Attribute.ARMOR, WolfGear.OFF);
                    removedModifiers += removeMod(w, Attribute.ARMOR_TOUGHNESS, WolfGear.OFF);
                    removedModifiers += removeMod(w, Attribute.STEP_HEIGHT, sprintStep);
                    removedModifiers += removeMod(w, Attribute.STEP_HEIGHT, lowStep);
                    removedModifiers += removeMod(w, Attribute.STEP_HEIGHT, escapeStep);
                    removedModifiers += removeMod(w, Attribute.BURNING_TIME, burn);
                    try {
                        Voices.apply(w, false);
                    } catch (RuntimeException | LinkageError ignored) {
                    }
                }
            }
        }
        int standingCleared = cleanStanding ? Reputation.clearAllStanding(this) : 0;
        return new CleanupResult(wolves, removedModifiers, standingCleared);
    }

    int forgiveTrusted(UUID ownerId, UUID friendId) {
        if (ownerId == null || friendId == null) return 0;
        int calmed = 0;
        for (Companion c : List.copyOf(this.pets.values())) {
            if (!ownerId.equals(c.ownerId)) continue;
            boolean changed = c.grudge.foes.remove(friendId);
            if (c.grudge.wary.remove(friendId) != null) changed = true;
            if (c.wolf.getTarget() instanceof Player p && friendId.equals(p.getUniqueId())) {
                c.disengage();
                changed = true;
            }
            if (changed) {
                c.saveGrudge();
                calmed++;
            }
        }
        return calmed;
    }

    boolean transferWolf(Wolf wolf, Player from, Player to) {
        if (wolf == null || from == null || to == null || !wolf.isValid() || wolf.isDead() || !wolf.isTamed()) {
            return false;
        }
        if (!from.getUniqueId().equals(wolf.getOwnerUniqueId()) || from.getUniqueId().equals(to.getUniqueId())) {
            return false;
        }
        if (this.interactionGuard != null) {
            this.interactionGuard.restoreWolf(wolf);
        }
        if (this.ownerTail != null) {
            this.ownerTail.restoreWolf(wolf);
        }
        Companion old = this.pet(wolf);
        if (old != null) {
            this.detach(old);
        }
        var pdc = wolf.getPersistentDataContainer();
        if (this.grudgeKey != null) pdc.remove(this.grudgeKey);
        if (this.waryKey != null) pdc.remove(this.waryKey);
        if (this.sitHomeKey != null) pdc.remove(this.sitHomeKey);

        wolf.setTarget(null);
        wolf.setAngry(false);
        wolf.setOwner(to);
        this.failed.remove(wolf.getUniqueId());
        Companion next = this.track(wolf);
        if (next != null) {
            next.clearSitHome();
            next.disengage();
        }
        if (this.roster != null) {
            this.roster.note(wolf);
        }
        this.contact.markDirty();
        Location at = wolf.getLocation().add(0.0, wolf.getHeight() * 0.7, 0.0);
        wolf.getWorld().spawnParticle(org.bukkit.Particle.HEART, at, 6, 0.35, 0.3, 0.35, 0.0);
        if (!wolf.isSilent()) {
            wolf.getWorld().playSound(at, Voices.bark(wolf), SoundCategory.NEUTRAL, 0.75F, Math.min(2.0F, wolf.getSoundPitch() + 0.12F));
        }
        return true;
    }

    private static int removeMod(Wolf w, Attribute attrType, NamespacedKey key) {
        if (key == null) return 0;
        AttributeInstance attr = w.getAttribute(attrType);
        if (attr != null && attr.getModifier(key) != null) {
            attr.removeModifier(key);
            return 1;
        }
        return 0;
    }

    @Override
    public void onEnable() {
        AiTimer.reset();
        this.faults = new Faults(this.getLogger());
        this.saveDefaultConfig();
        this.cfg = new Settings(this.getConfig());
        this.applySubsystemSettings(this.cfg);
        this.logConfigProblems();
        Pack.install(this);
        WorkSpace.install(this);
        this.swordKey = new NamespacedKey(this, "sword");
        this.lockKey = new NamespacedKey(this, "sword_locked");
        this.quietKey = new NamespacedKey(this, "idle_silence");
        this.burnKey = new NamespacedKey(this, "burning_time");
        this.foodKey = new NamespacedKey(this, "food");
        this.bagKey = new NamespacedKey(this, "pantry");
        this.grudgeKey = new NamespacedKey(this, "hostile_player");
        this.waryKey = new NamespacedKey(this, "wary_player");
        this.sitHomeKey = new NamespacedKey(this, "sit_home");
        this.dummyKey = new NamespacedKey(this, "dummy_owner");
        this.goalKey = GoalKey.of(Wolf.class, new NamespacedKey(this, "companion"));
        this.pvpGoalKey = GoalKey.of(Wolf.class, new NamespacedKey(this, "pvp_companion"));
        this.spearGoalKey = GoalKey.of(Wolf.class, new NamespacedKey(this, "spear_footwork"));
        this.combat = new Combat(this);
        this.combatEvents = new CombatEvents(this, this.combat);
        this.forage = new Forage(this);
        this.roster = new Roster(this);
        this.trust = new TrustList(this);
        this.guardLog = new GuardLog(this);
        this.wild = new Wild(this);
        this.patrol = new GuardPatrol(this);
        this.existing = new ExistingWolves(this);
        this.dummies = new DummyOwner(this);
        this.armor = new Armor(this);
        this.armor.register();
        this.visuals = new Visuals(this);
        this.collisionPlane = new CollisionPlane(this);
        this.tickSample = new TickSample(this, this.cfg.measureTicks);
        this.interactionGuard = new InteractionGuard(this);
        this.ownerTail = new OwnerTailDisplay(this);
        this.getLifecycleManager()
            .registerEventHandler(
                LifecycleEvents.COMMANDS, event -> {
                    DummyCommand tf = new DummyCommand(this);
                    event.registrar().register("trailfang", "TrailFang 테스트 및 관리 명령어", List.of("tf"), tf);
                    event.registrar().register("wolves", "내 늑대 목록", List.of(), tf.wolves());
                }
            );

        for (Listener listener : List.of(
            this,
            this.interactionGuard,
            this.ownerTail,
            this.collisionPlane,
            this.tickSample,
            this.visuals,
            this.hazards,
            this.combatEvents,
            this.combat.urgency,
            this.forage,
            this.roster,
            this.guardLog,
            this.wild,
            this.existing,
            this.armor,
            this.columns,
            this.burrows,
            new Looks(this),
            new SingleFile(this)
        )) {
            AiTimer.listen(this, listener);
        }

        for (World world : Bukkit.getWorlds()) {
            for (Entity entity : world.getEntities()) {
                this.hazards.add(entity);
                this.dummies.scanLoaded(entity);
                if (entity instanceof Mob m && m.getTarget() != null) {
                    this.combat.urgency.track(m, m.getTarget());
                }
            }

            for (Wolf w : world.getEntitiesByClass(Wolf.class)) {
                if (w.isTamed()) {
                    this.track(w);
                } else {
                    Voices.apply(w, false);
                }
            }

            this.existing.begin(world);
        }

        Bukkit.getScheduler().runTaskTimer(this, () -> {
            AiTimer.run(AiTimer.Part.MAIN, this::tick);
            this.tickSample.ticked();
        }, 1L, 1L);

        PlatformBridge.probeOnStartup(this);
    }

    @Override
    public void onDisable() {
        Squad.clear();
        Coat.finish();
        Unbreaking.restore();
        CollisionPlane.clearAll();
        if (this.interactionGuard != null) {
            this.interactionGuard.restoreAll();
        }
        if (this.ownerTail != null) {
            this.ownerTail.restoreAll();
        }
        this.atlas.stop();
        DummyOwner.shutdown(this.dummies);
        if (this.existing != null) {
            this.existing.close();
        }

        this.contact.close();
        if (this.wild != null) {
            this.wild.close();
        }

        if (this.roster != null) {
            this.roster.close();
        }

        if (this.guardLog != null) {
            this.guardLog.save();
        }

        if (this.trust != null) {
            this.trust.close();
        }

        if (this.armor != null) {
            this.armor.close();
        }

        for (Companion c : List.copyOf(this.pets.values())) {
            this.faults.run("wolf release", () -> this.detach(c));
        }
    }

    boolean reserveSurface() {
        if (this.surfacePlans >= Math.min(4, this.cfg.pathBudget)) {
            return false;
        }

        this.surfacePlans++;
        return true;
    }

    /** One wide attempt for all wolves per five ticks. NavRange charges a path only when supported. */
    boolean reserveWidePath() {
        if (this.time >= this.widePathAt && this.time - this.widePathAt < 5L || this.paths >= this.cfg.pathBudget) {
            return false;
        }

        this.widePathAt = this.time;
        return true;
    }

    private long routeTick = -1;
    private int routeSlices;

    // Bound the total to 288 expansions a tick. Small installations can spend more of that
    // on the few searches their path and scan budgets admit. Zero local limit means unlimited.
    static int routeAllowance(int paths, int scans) {
        int slots = scans > 0 ? Math.min(paths,scans) : paths;
        return 288 / Math.max(4,Math.min(6,slots));
    }

    /** Charge one native path slot and one local scan for each slice. */
    boolean reserveRouteSlice() {
        if (routeTick != time) {
            routeTick = time;
            routeSlices = 0;
        }
        if (routeSlices >= 6 || !reservePath()) return false;
        if (!CollisionPlane.reserveLocalScan(this)) {
            paths--;
            return false;
        }
        routeSlices++;
        return true;
    }

    boolean reservePath() {
        if (this.paths >= this.cfg.pathBudget) {
            this.crowdedUntil = this.time + 20;
            return false;
        }

        this.paths++;
        return true;
    }

    /** Some wolf had to wait for a search just now. Those who have a way should ask less often. */
    boolean crowded() {
        return this.time < this.crowdedUntil;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void braking(EntityMoveEvent event) {
        if (event.getEntity() instanceof Wolf w && !w.isInLava()) {
            Companion c = this.pet(w);
            if (c != null && c.free() && !c.shoved.on(w, this.time)) {
                Location from = event.getFrom();
                Location to = event.getTo();
                if (from.getWorld() == to.getWorld() && !(from.distanceSquared(to) > 4.0)) {
                    double dx = to.getX() - from.getX();
                    double dz = to.getZ() - from.getZ();
                    if (!(dx * dx + dz * dz < 1.0E-7)) {
                        World world = from.getWorld();
                        double half = w.getWidth() * 0.5 + 0.035;
                        boolean changed = !Footing.sameBox(from.getX(), from.getY(), from.getZ(), to.getX(), to.getY(), to.getZ(), half);
                        boolean burn = changed && Footing.heat(world, to.getX(), to.getY(), to.getZ(), half)
                            && (Heat.entering(from, to, half) || c.escape == null
                                && !Footing.heat(world, from.getX(), from.getY(), from.getZ(), half)
                                && !WeakGround.settled(c, to)
                                && !WeakGround.falls(c, from, to));
                        boolean edge = !c.motion.airborne()
                            && !Trek.leads(c, this.time)
                            && !w.isInWater()
                            && w.getFallDistance() < 0.8
                            && (from.getBlockX() != to.getBlockX() || from.getBlockZ() != to.getBlockZ())
                            && SwimChase.edge(Footing.deep(world, to.getX(), from.getY(), to.getZ(), FallGuard.limit(c)), c, from, to)
                            && !Footing.deep(world, from.getX(), from.getY(), from.getZ())
                            && !WayDown.planned(c, to)
                            && this.time >= c.dropsUntil
                            && !Shortcut.over(c)
                            && !(WeakGround.under(to) && (WeakGround.settled(c, to) || WeakGround.falls(c, from, to)));
                        boolean sculk = c.ownerSneaking() && Landing.touchesSculk(to) && !Landing.touchesSculk(from);
                        boolean intoShaft = false;
                        Player owner = c.owner();
                        if (owner != null && !c.inCombat() && !c.retreating && !Trek.leads(c, this.time)) {
                            TrailFang.VerticalShaft shaft = this.activeShaft(owner);
                            if (shaft != null
                                && from.getY() >= shaft.topY - 1.5
                                && Terrain.inShaftColumn(to.getX(), to.getZ(), shaft.x, shaft.z)
                                && !Terrain.inShaftColumn(from.getX(), from.getZ(), shaft.x, shaft.z)) {
                                intoShaft = true;
                            }
                        }

                        if (burn && c.trek != null && (c.trek.aboveHeat(w,to,this.time,half)
                                || c.trek.reachedLip(from,to,this.time))) burn = false;
                        boolean stop = burn || edge || sculk || intoShaft;
                        if (stop || EdgeStop.losingFooting(c, from, to, half)) {
                            EdgeStop.brake(c, event, from, to, !stop);
                            if (burn && c.trek != null) c.trek.braked(w, from, this.time);
                            w.getPathfinder().stopPathfinding();
                            c.goal.pausePath(this.time + 2L);
                        }
                    }
                }
            }
        }
    }

    static boolean isStealthVibrationKey(String key) {
        if (key == null) {
            return false;
        }

        return switch (key) {
            case "step", "hit_ground", "swim", "splash", "eat", "drink", "entity_action", "flap" -> true;
            default -> false;
        };
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void vibration(GenericGameEvent event) {
        if (event.getEntity() instanceof Wolf w && w.isTamed()) {
            Companion c = this.pet(w);
            if (c != null && c.ownerSneaking() && isStealthVibrationKey(event.getEvent().key().value())) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void recallSide(EntityTeleportEvent event) {
        Pack.prevent(this, event);
        if (event.getEntity() instanceof Wolf w && w.isTamed()) {
            Companion c = this.pet(w);
            if (c != null && !c.transferring) {
                if (PlatformBridge.isVanillaTamableTeleport()) {
                    event.setCancelled(true);
                }
            }
        }
    }

    private void tick() {
        this.time++;
        this.paths = this.surfacePlans = 0;
        CollisionPlane.beginTick(this.time);
        this.faults.run("moving blocks", () -> this.mechanisms.expire(this.time));
        this.faults.run("hazards", () -> this.hazards.tick(this.time));
        this.lookout.reset(this.time);
        this.faults.run("combat state", this.combat::tick);

        this.faults.run("wild", () -> this.wild.tick(this.time));
        this.faults.run("guard patrol", () -> this.patrol.tick(this.time));
        this.faults.run("guard teams", () -> Squad.tick(this));
        for (Companion c : List.copyOf(this.pets.values())) {
            this.tickWolf(c);
        }

        this.faults.run("terrain maps", () -> this.terrain.tick(this.time));
        this.faults.run("routes", () -> this.atlas.tick(this.time));
        this.faults.run("hitbox mesh", () -> this.meshes.tick(this.time));
        this.faults.run("bold hitbox mesh", () -> this.boldMeshes.tick(this.time));
        Set<UUID> changed = this.combat.takeRequests();
        for (Entry<UUID, List<Companion>> entry : this.packs().entrySet()) {
            this.faults.run("pack orders", () -> this.tickPack(entry.getKey(), entry.getValue(), changed.contains(entry.getKey())));
        }

        this.faults.run("owner contact", this.contact::sync);
        if (this.interactionGuard != null) {
            this.faults.run("interaction guard", this.interactionGuard::sync);
        }
        if (this.time % 40L == 0L) {
            this.forgetOldInput();
        }

        this.faults.run("existing wolves", this.existing::drain);
        this.faults.run("roster", this.roster::tick);
        this.faults.run("guard log", () -> this.guardLog.tick(this.time));
        this.faults.run("pursuit", () -> PursuitPolicy.afterTick(this));
    }

    private void tickWolf(Companion c) {
        Wolf w = c.wolf;
        if (this.pet(w) != c) {
            return;
        }

        try {
            if (c.paused) {
                this.detach(c);
            } else if (w.isValid() && !w.isDead() && w.isTamed() && c.ownerId.equals(w.getOwnerUniqueId())) {
                c.tick();
                if (this.pet(w) == c && (this.time + w.getEntityId()) % 20L == 0L) {
                    this.roster.note(w);
                }
            } else {
                this.detach(c);
                if (w.isValid() && !w.isDead()) {
                    if (w.isTamed()) {
                        this.track(w);
                    } else {
                        this.roster.remove(w);
                    }
                }
            }
        } catch (RuntimeException | LinkageError ex) {
            this.pause(c, ex);
            this.faults.run("wolf release", () -> this.detach(c));
        }
    }

    /**
     * Stops TrailFang's control of one wolf after an error. Goals report from inside the server's
     * goal loop, where removing a goal is unsafe, so the next tick does the detaching.
     */
    void pause(Companion c, Throwable ex) {
        c.paused = true;
        if (this.failed.add(c.wolf.getUniqueId())) {
            this.getLogger().log(Level.SEVERE, "Paused wolf " + c.wolf.getUniqueId(), ex);
        }
    }

    private Map<UUID, List<Companion>> packs() {
        Map<UUID, List<Companion>> packs = new HashMap<>();
        for (Companion c : this.pets.values()) {
            if (!c.paused && c.wolf.isValid() && c.wolf.isTicking()) {
                packs.computeIfAbsent(c.ownerId, k -> new ArrayList<>()).add(c);
            }
        }
        return packs;
    }

    private void tickPack(UUID ownerId, List<Companion> pack, boolean changed) {
        if (this.time % 40L == 0L || this.time % 10L == 0L && pack.size() > 1 && pack.stream().anyMatch(Rations::hungry)) {
            Pantry.balance(pack, this.cfg.share);
        }

        Player p = Bukkit.getPlayer(ownerId);
        if (p != null && p.isOnline() && !p.isDead() && p.getGameMode() != GameMode.SPECTATOR) {
            pack.removeIf(c -> c.wolf.getWorld() != p.getWorld());
            if (!pack.isEmpty()) {
                this.combat.assign(p, pack, changed);
                if (this.cfg.meleeEntry) {
                    for (Companion c : pack) c.goal.continueSpearStep(this.time);
                }
                WorkSpace.check(p, pack, this.time);
                Station.check(p, pack, this.time);
                if (pack.size()>1 && this.cfg.routeSearch && this.crowded()) RoutePilot.share(pack,p,this.time);
            }
        } else if (this.dummies.isDummy(ownerId)) {
            this.dummies.assignCombat(ownerId, pack);
        }
    }

    private void forgetOldInput() {
        this.digging.values().removeIf(d -> this.time >= d.until);
        this.shafts.values().removeIf(s -> this.time >= s.until);
        this.sitIntents.values().removeIf(s -> this.time - s.tick > SitIntent.LIFETIME);
        this.lastInteractTick.values().removeIf(t -> this.time - t > 10L);
        this.lastToggleTick.values().removeIf(t -> this.time - t > 10L);
    }

    static boolean allowSit(boolean nextSit, boolean emptyHand) {
        return !nextSit || emptyHand;
    }

    private boolean allowSitForMode(boolean nextSit, boolean emptyHand) {
        if (this.cfg == null || !this.cfg.initialized || this.cfg.sitBlockMode == Settings.SitBlockMode.EMPTY_HAND) {
            return allowSit(nextSit, emptyHand);
        }
        return true;
    }

    TrailFang.VerticalShaft activeShaft(Player p) {
        if (p == null) {
            return null;
        }

        TrailFang.VerticalShaft s = this.shafts.get(p.getUniqueId());
        if (s != null && this.time < s.until && s.world.equals(p.getWorld().getUID())) {
            return s;
        }

        Location ol = p.getLocation();
        return Terrain.inVerticalShaft(ol)
            ? new TrailFang.VerticalShaft(p.getWorld().getUID(), ol.getBlockX(), ol.getBlockZ(), ol.getBlockY() + 1, this.time + 20L)
            : null;
    }

    Vector digDirection(Player p, Vector look) {
        TrailFang.Digging d = this.digging.get(p.getUniqueId());
        if (d == null || this.time >= d.until || !d.world.equals(p.getWorld().getUID())) {
            return null;
        } else if (look.dot(d.dir) < -0.2) {
            this.digging.remove(p.getUniqueId());
            return null;
        }

        return WorkSpace.direction(d.dir, p, this);
    }

    private void recordDig(Player p, Location blockLoc) {
        Location pl = p.getLocation();
        double dx = blockLoc.getBlockX() + 0.5 - pl.getX();
        double dz = blockLoc.getBlockZ() + 0.5 - pl.getZ();
        if (!Terrain.verticalDig(pl.getBlockY(), blockLoc.getBlockY(), dx * dx + dz * dz, pl.getPitch())) {
            Vector dir = new Vector(dx, 0.0, dz);
            if (dir.lengthSquared() < 0.01) {
                dir = pl.getDirection().setY(0);
            }

            if (!(dir.lengthSquared() < 0.01)) {
                this.digging.put(p.getUniqueId(), new TrailFang.Digging(p.getWorld().getUID(), dir.normalize(), this.time + 48L));
            }
        } else {
            TrailFang.VerticalShaft prev = this.shafts.get(p.getUniqueId());
            int topY = prev != null && prev.world.equals(p.getWorld().getUID()) && prev.x == blockLoc.getBlockX() && prev.z == blockLoc.getBlockZ()
                ? Math.max(prev.topY, pl.getBlockY())
                : Math.max(pl.getBlockY(), blockLoc.getBlockY() + 1);
            this.shafts
                .put(p.getUniqueId(), new TrailFang.VerticalShaft(p.getWorld().getUID(), blockLoc.getBlockX(), blockLoc.getBlockZ(), topY, this.time + 100L));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void dig(BlockDamageEvent event) {
        this.recordDig(event.getPlayer(), event.getBlock().getLocation());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void dug(BlockBreakEvent event) {
        this.recordDig(event.getPlayer(), event.getBlock().getLocation());
    }

    @EventHandler
    public void playerQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        this.digging.remove(id);
        this.shafts.remove(id);
    }

    @EventHandler
    public void playerWorld(PlayerChangedWorldEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        this.digging.remove(id);
        this.shafts.remove(id);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void interactSit(PlayerInteractEntityEvent event) {
        if (event.getRightClicked() instanceof Wolf w && w.isTamed()) {
            Player p = event.getPlayer();
            if (p.getGameMode() != GameMode.SPECTATOR && p.getUniqueId().equals(w.getOwnerUniqueId())) {
                UUID wid = w.getUniqueId();
                if (event.getHand() == EquipmentSlot.OFF_HAND) {
                    if (this.lastInteractTick.getOrDefault(wid, -10L) == this.time) {
                        event.setCancelled(true);
                        return;
                    }

                    boolean emptyHandOnly = this.cfg == null || !this.cfg.initialized || this.cfg.sitBlockMode == Settings.SitBlockMode.EMPTY_HAND;
                    if (emptyHandOnly && !w.isSitting() && !p.getInventory().getItemInMainHand().isEmpty()) {
                        event.setCancelled(true);
                        return;
                    }
                } else {
                    this.lastInteractTick.put(wid, this.time);
                }

                ItemStack held = p.getInventory().getItem(event.getHand());
                boolean empty = (held == null || held.isEmpty()) && p.getInventory().getItemInMainHand().isEmpty();
                this.sitIntents.put(wid, new TrailFang.SitIntent(p.getUniqueId(), this.time, empty, p.isSneaking(), event.getHand()));
            }
        }
    }

    Companion pet(Wolf wolf) {
        Companion c = this.pets.get(wolf.getUniqueId());
        return c != null && c.wolf == wolf ? c : null;
    }

    Companion track(Wolf w) {
        if (w.isValid() && !w.isDead() && w.isTamed() && w.getOwnerUniqueId() != null && !this.failed.contains(w.getUniqueId())) {
            this.dummies.scanLoaded(w);
            Companion old = this.pets.get(w.getUniqueId());
            if (old != null && old.wolf == w && old.ownerId.equals(w.getOwnerUniqueId())) {
                return old;
            }

            if (old != null) {
                this.detach(old);
            }

            Companion c = null;
            try {
                c = new Companion(this, w);
                MobGoals goals = this.getServer().getMobGoals();
                Fire.install(goals, c);
                goals.addGoal(w, 0, c.pvpGoal);
                goals.addGoal(w, 0, c.goal.crossing);
                goals.addGoal(w, 3, c.piglin);
                goals.addGoal(w, 3, c.goal);
                // Paper starts goals in insertion order. The vanilla leap
                // applies its impulse in start(), even if the higher priority
                // controller replaces it in that same tick. Let both combat
                // goals claim MOVE first. The float goal still owns JUMP
                // in water. Keep the original vanilla object and priority
                // for other targets and for when our controller is inactive.
                var leaps = goals.getGoals(w, VanillaGoal.LEAP_AT);
                if (leaps != null && leaps.size() == 1) {
                    var leap = leaps.iterator().next();
                    goals.removeGoal(w, leap);
                    goals.addGoal(w, 4, leap);
                }
                Fright.install(goals, c);
                Telling.install(goals, c);
                Errand.Walk.install(goals, c);
                c.care.attach();
                this.pets.put(w.getUniqueId(), c);
                this.wild.exile.tracked(c);
                this.contact.markDirty();
                this.visuals.change(c);
                this.roster.note(w);
                return c;
            } catch (RuntimeException | LinkageError ex) {
                if (c != null) {
                    c.paused = true; // Goals that were already added stay, but do nothing.
                }
                this.failed.add(w.getUniqueId());
                this.getLogger().log(Level.SEVERE, "Wolf data left intact " + w.getUniqueId(), ex);
                return null;
            }
        } else {
            return null;
        }
    }

    void detach(Companion c) {
        if (this.pets.remove(c.wolf.getUniqueId(), c)) {
            c.saveGrudge();
            this.contact.markDirty();
            if (this.interactionGuard != null) {
                this.interactionGuard.restoreWolf(c.wolf);
            }
            if (this.ownerTail != null) {
                this.ownerTail.restoreWolf(c.wolf);
            }
            c.motion.reset();
            WolfGear.clear(c);
            c.care.detach();
            this.visuals.detach(c);
            MobGoals goals = this.getServer().getMobGoals();
            Fire.remove(goals, c);
            goals.removeGoal(c.wolf, c.pvpGoal);
            if (c.goal!=null) goals.removeGoal(c.wolf, c.goal.crossing);
            goals.removeGoal(c.wolf, c.piglin);
            goals.removeGoal(c.wolf, c.goal);
            Fright.remove(goals, c);
            Telling.remove(goals, c);
            Errand.Walk.remove(goals, c);
        }
    }

    @EventHandler
    public void added(EntityAddToWorldEvent event) {
        this.hazards.add(event.getEntity());
        this.dummies.scanLoaded(event.getEntity());
        if (event.getEntity() instanceof Mob m && m.getTarget() != null) {
            this.combat.urgency.track(m, m.getTarget());
        }

        if (event.getEntity() instanceof Wolf w) {
            if (w.isTamed()) {
                AiTimer.later(this, () -> this.track(w));
            } else {
                Voices.apply(w, false);
            }
        }
    }

    @EventHandler
    public void removed(EntityRemoveFromWorldEvent event) {
        this.hazards.remove(event.getEntity());
        this.dummies.onRemove(event.getEntity());
        if (event.getEntity() instanceof Wolf w) {
            Companion c = this.pet(w);
            if (c != null) {
                this.detach(c);
            }

            this.failed.remove(w.getUniqueId());
            this.sitIntents.remove(w.getUniqueId());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void horn(PlayerInteractEvent event) {
        if (event.getAction() == Action.RIGHT_CLICK_AIR || event.getAction() == Action.RIGHT_CLICK_BLOCK) {
            if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.useItemInHand() != Result.DENY) {
                ItemStack item = event.getItem();
                if (item != null && item.getType() == Material.GOAT_HORN) {
                    Player p = event.getPlayer();
                    if (!p.hasCooldown(Material.GOAT_HORN) && p.getGameMode() != GameMode.SPECTATOR) {
                        this.rally(p, called(p, event.getHand()));
                    }
                }
            }
        }
    }

    /** The team to call: a dye in the other hand names it. Null calls every wolf. */
    private static DyeColor called(Player p, EquipmentSlot horn) {
        PlayerInventory hands = p.getInventory();
        return Team.of((horn == EquipmentSlot.OFF_HAND ? hands.getItemInMainHand() : hands.getItemInOffHand()).getType());
    }

    /** Calls off the fight and gathers the wolves that hear the horn. Guards stop as well, but go back to their places. */
    private void rally(Player owner, DyeColor team) {
        if (team == null) {
            this.combat.clearOrder(owner.getUniqueId()); // Otherwise the other teams go on with it.
        }
        List<Companion> hearing = Truce.hearing(this, owner, team);
        Truce.call(hearing, owner, this.time);
        boolean barked = false;

        for (Companion c : hearing) {
            Wolf w = c.wolf;
            if (!c.free()) continue;
            if (c.sitHome == null) {
                c.withdraw(this.time + Truce.GATHER);
                c.calledUntil = this.time + 140L;
                c.rest.spot = null;
            }
            c.intercept = null;
            if (!owner.isSneaking()) {
                Cue.answer(w);
                if (!barked && !w.isSilent() && w.getLocation().distanceSquared(owner.getLocation()) > 25.0) {
                    barked = true;
                    w.getWorld().playSound(w.getLocation(), Voices.bark(w), SoundCategory.NEUTRAL, 0.8F, w.getSoundPitch());
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void tame(EntityTameEvent event) {
        if (event.getEntity() instanceof Wolf w) {
            AiTimer.later(this, () -> this.track(w));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void guardSit(EntityToggleSitEvent event) {
        if (!this.syncingPack && event.getEntity() instanceof Wolf w && w.isTamed()) {
            UUID wid = w.getUniqueId();
            if (this.lastToggleTick.getOrDefault(wid, -10L) == this.time) {
                event.setCancelled(true);
            } else {
                TrailFang.SitIntent intent = this.sitIntents.get(wid);
                if (intent != null && this.time - intent.tick <= 1L && !this.allowSitForMode(event.getSittingState(), intent.emptyHand)) {
                    this.sitIntents.remove(wid);
                    event.setCancelled(true);
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void sitting(EntityToggleSitEvent event) {
        if (event.getEntity() instanceof Wolf w && w.isTamed()) {
            UUID wid = w.getUniqueId();
            boolean nextSit = event.getSittingState();
            if (!this.syncingPack) {
                this.lastToggleTick.put(wid, this.time);
            }

            Companion pet = this.pet(w);
            TrailFang.SitIntent intent = this.syncingPack ? null : this.sitIntents.remove(wid);
            if (pet != null) {
                if (nextSit && intent == null && w.isSitting() && !pet.returningHome) {
                    // The game's own goal confirms a pose that the wolf has already. Nobody gave a new order.
                } else if (nextSit) {
                    if (pet.returningHome) {
                        pet.sitIdle();
                    } else {
                        pet.sit();
                        Truce.end(pet);
                    }
                } else if (!this.syncingPack && intent != null) {
                    pet.clearSitHome();
                    Truce.end(pet);
                } else if (!this.syncingPack && pet.sitHome == null && (w.isInWater() || w.isInLava() || w.getFireTicks() > 0)) {
                    pet.floated();
                }
            }

            AiTimer.later(this, () -> {
                if (w.isValid()) {
                    this.roster.note(w);
                }
            });
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void drops(EntityDeathEvent event) {
        if (event.getEntity() instanceof Wolf w) {
            Companion c = this.pet(w);
            if (c != null) {
                if (c.legacySword != null && !c.legacySword.containsEnchantment(Enchantment.VANISHING_CURSE)) {
                    event.getDrops().add(c.legacySword.clone());
                }

                for (ItemStack stack : c.bag.all()) {
                    if (!stack.containsEnchantment(Enchantment.VANISHING_CURSE)) {
                        event.getDrops().add(stack.clone());
                    }
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void death(EntityDeathEvent event) {
        if (event.getEntity() instanceof Wolf w) {
            this.roster.remove(w);
        }
    }

    private record Digging(UUID world, Vector dir, long until) {
    }

    record SitIntent(UUID owner, long tick, boolean emptyHand, boolean sneaking, EquipmentSlot hand) {
        /** A click only gives the order. The pose follows when the wolf's goals run next, up to a few ticks later. */
        static final long LIFETIME = 4L;
    }

    record VerticalShaft(UUID world, int x, int z, int topY, long until) {
    }
}
