package dev.trailfang;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

final class Settings {
    enum SitBlockMode { USABLE_ITEMS, EMPTY_HAND, OFF }
    enum OffhandBlockMode { ALWAYS, COMBAT, NEVER }
    enum ArrowDodgeMode { AWARE, VANILLA, OFF }
    enum VoiceMode { LOW_FREQUENCY, QUIET, VANILLA }

    private static final List<String> FOODS = List.of(
        "BEEF PORKCHOP MUTTON CHICKEN RABBIT COOKED_BEEF COOKED_PORKCHOP COOKED_MUTTON COOKED_CHICKEN COOKED_RABBIT ROTTEN_FLESH".split(" ")
    );

    /** How the wolves treat other players. */
    final Temperament temperament;
    /** Whether the wolves hunt and breed by themselves to survive. */
    final boolean wild;
    final int wildChunks;
    final int wildRange;
    final int wildSpare;
    final boolean revenge;
    final int revengeRange;
    /** How many wolves a hiding team may grow to. 0: they never run. */
    final int wildPack;

    // Movement & navigation
    final int stuckTicks;
    final int pathBudget;
    final double followDistance;
    final double followSpeed;
    final double catchUpSpeed;
    // Legacy speed settings now apply only to the owner-follow cases
    // they used to control. Neither can multiply a combat approach.
    final double followSwimSpeed;
    final double followReturnSpeed;
    /** As a speed input. The option is in blocks a second. */
    final double followTopSpeed;
    /** Whether a healthy wolf takes a slightly harmful drop in a fight with mobs. */
    final boolean combatFallWeak;
    /** Ground bonus while fleeing from a mob or going for a creeper. */
    final double evadeSpeed;
    final double chaseSpeed;
    /** Whether wolves expect an opponent to repeat what it did before in the same fight. */
    final boolean foresight;
    /** Whether a pack surrounds an opponent and attacks together. */
    final boolean concert;
    final boolean siege;
    final boolean doorway;
    final boolean cling;
    final boolean ward;
    final boolean wardPrediction;
    final OwnerLead.Trajectory wardTrajectory;
    final boolean wardIntent;
    final boolean wardCooperation;
    final boolean wardShieldRelease;
    final boolean wardRush;
    final boolean lure;
    final int patrolRange; // Reference distance. GuardStrength adjusts it for each party.
    final int postRecall;
    final boolean guardSkirmish;
    final boolean squads;
    final boolean edgeKnockback;
    /** Whether one blow with a weapon on the owner is enough to fight back. */
    final boolean firstBlow;
    /** Whether a wolf pinned in a corner may leap at the player who keeps hitting it. */
    final boolean cornerLeap;
    final boolean breakStalemate;
    final boolean sweepSpacing;
    final boolean weakGround;
    final boolean juke;
    final boolean shortcuts;
    final double fleeSpeed;
    final boolean jump;
    final boolean current;
    final boolean adaptive;
    final boolean emergencyRescue;
    final int maxDrop;
    final double swimSpeed;
    final double emergencySpeed;
    /** Learned footwork that drives a player away from a guarded place, once in contact. */
    final boolean postFootwork;
    /** Added to a guarding or fighting wolf's movement speed on land. */
    final double combatSpeed;
    /** Added to a fighting wolf's movement speed while it swims. */
    final double combatSwim;
    /** Whether a wolf without a diving coat may dip under for an enemy who hurts its owner from below. */
    final boolean rescueDive;
    final boolean dive;
    final boolean enhancedFollowPathfinding;
    final boolean routeSearch;
    final boolean trek;
    final boolean trekClimb;
    final boolean trekDive;

    // Combat
    final int guardRadius;
    final int chaseLimit;
    final int playerChase;
    final int attackTicks;
    final boolean meleeEntry;
    final double retreat;
    final boolean ownerProtection;
    final double engageDistance;
    final double assistRatio;
    final double assistRadius;
    final double guardAdjustment;
    final double burstRatio;
    final double critical;
    final double fastApproach;
    final ArrowDodgeMode arrowDodgeMode;
    final double vanillaUnreachableRangedExtraDistance;

    // Companion care behavior (new in 3.36.0)
    final boolean guardReport;
    final boolean lowHealthSeekOwner;
    final double lowHealthWhineRatio;
    final int lowHealthWhineIntervalTicks;
    final boolean ownerHealthTailInCombat;
    final VoiceMode voiceMode;
    final double lowFrequencyBarkScale;
    final boolean hurtSoundInQuietMode;

    // Food & pickup
    final int capacity;
    final int eatTicks;
    final int pickup;
    final int share;
    final double missing;
    final Map<Material, Double> heal = new EnumMap<>(Material.class);

    // Reputation & house guarding (new in 3.36.0 — defaults match 3.35.33)
    final boolean reputationEnabled;
    final boolean guardRoomEnabled;
    final boolean rebukeEnabled;
    final double rebukeMaxDamage;
    final int reputationTrustThreshold;
    final int reputationDailyDecay;
    final double ownerPermitRadius;
    final Set<String> reputationIgnoredWorlds;

    // Equipment & enchantment balance (new in 3.36.0 — defaults match 3.35.33)
    final boolean mineralArmorEnabled;
    final boolean armorEnchantingEnabled;
    final boolean customEnchantmentsEnabled;
    final boolean unbreakingAsArmor;
    final double biteDamageBase;
    final double biteDamagePerLevel;
    final int biteSlownessBaseTicks;
    final int biteSlownessPerLevelTicks;
    final double sprintSpeedPerLevel;
    final double resistanceKnockbackPerLevel;
    final double resistanceToughnessPerLevel;

    // Interaction guard (new in 3.36.0)
    final SitBlockMode sitBlockMode;
    final OffhandBlockMode offhandBlockMode;
    final boolean brushChangesCoat;
    final boolean noteBlockChangesVoice;

    // Paper / NMS compatibility toggles (new in 3.36.0 — defaults match 3.35.33)
    final boolean extendedNavRange;
    final int extendedNavBlocks;
    final boolean packTerrainMap;
    /** Experimental: finds ways on a surface made from collision boxes. */
    final boolean hitboxMeshFollow;
    final boolean hitboxMeshCombat;
    final boolean coatStemTrim;
    final boolean ownerCollisionPacket;
    final boolean packVoiceThrottle;
    final boolean ignoreRailMalus;
    final boolean quietSoundVariants;
    final boolean passthroughOwnerUse;

    // Performance & TPS protection (new in 3.36.0)
    final boolean localCollisionCache;
    final int maxLocalScansPerTick;
    final int maxClearanceBoxes;
    final boolean measureTicks;

    // Localization (new in 3.36.0 — defaults to Korean)
    final String language;
    final Map<String, String> enchantmentNames;
    final Map<String, String> armorNames;
    /** Values that were written in the file but could not be used as written. */
    final List<String> problems;
    private final List<String> found = new ArrayList<>();
    // True only when constructed via Settings(FileConfiguration); false for Objenesis test shells.
    final boolean initialized;

    Settings(FileConfiguration c) {
        this.language = LocaleText.normalizeLanguage(c.getString("locale.language", "ko"));
        this.temperament = Temperament.parse(choice(c, "personality.temperament", "normal", "lenient", "friendly", "exclusive", "hostile", "관대", "보통", "배타"));
        this.wild = flag(c, "personality.wild.enabled", false);
        this.wildRange = (int) read(c, "personality.wild.hunt-range", 48.0, 16.0, 96.0);
        this.wildChunks = (int) read(c, "personality.wild.max-loaded-chunks", 25.0, 0.0, 81.0);
        this.wildPack = (int) read(c, "personality.wild.max-pack", 8.0, 0.0, 16.0);
        this.revenge = flag(c, "personality.wild.revenge", true);
        this.revengeRange = (int) read(c, "personality.wild.revenge-range", 320.0, 64.0, 512.0);
        this.wildSpare = (int) read(c, "personality.wild.leave-animals", 2.0, 0.0, 16.0);
        this.adaptive = flag(c, "movement.adaptive-teleport", true);
        this.emergencyRescue = flag(c, "movement.emergency-rescue", true);
        this.maxDrop = (int) read(c, "movement.max-drop", 5.0, 0.0, 5.0);
        boolean prevSwim = c.getInt("settings-version", 0) < 39;
        // The first plugin versions had neither this key nor, later, any number that tells them apart.
        boolean legacy = prevSwim && !c.contains("movement.burn-time-reduction", true);
        double speed = read(c, ownerKey(c, "follow-swim-speed", "swim-speed"), 1.2, 1.0, 1.6);
        this.swimSpeed = Pace.WALK;
        this.followSwimSpeed = (!legacy || speed != 1.25) && (!prevSwim || speed != 1.5) ? speed : 1.2;
        this.dive = flag(c, "movement.dive", false);
        this.rescueDive = flag(c, "movement.rescue-dive", true);
        this.combatSwim = read(c, "movement.combat-swim-bonus", Pace.SWIM_BONUS, 0.0, 0.5);
        this.enhancedFollowPathfinding = flag(c, "movement.enhanced-follow-pathfinding", true);
        this.routeSearch = flag(c, "movement.route-search", true);
        this.trek = flag(c, "movement.far-routes", true);
        this.trekClimb = flag(c, "movement.climb", true);
        this.trekDive = flag(c, "movement.high-dive", true);
        boolean oldDefaults = !c.contains("settings-version", true) || c.getInt("settings-version") < 32;
        this.burstRatio = migrate(c, oldDefaults, "combat.burst-damage-ratio", 0.3, 0.4, 0.1, 1.0);
        this.critical = read(c, "combat.owner-critical-ratio", 0.35, 0.0, 1.0);
        this.fastApproach = read(c, "combat.fast-approach", 0.28, 0.1, 2.0);
        boolean before42 = !c.contains("settings-version", true) || c.getInt("settings-version") < 42;
        this.followDistance = migrate(c, before42, "movement.follow-distance", 5.0, 8.0, 3.0, 9.0);
        this.followSpeed = migrate(c, before42, "movement.follow-speed", 1.22, 1.0, 0.5, 2.0);
        this.catchUpSpeed = Math.max(this.followSpeed, read(c, "movement.catch-up-speed", 1.22, 0.5, 2.0));
        this.chaseSpeed = Pace.WALK;
        boolean previous = c.getInt("settings-version", 0) < 38;
        this.fleeSpeed = Pace.WALK;
        this.followReturnSpeed = migrate(c, previous, ownerKey(c, "follow-return-speed", "flee-speed"), 1.65, 1.36, 1.0, 2.0);
        this.emergencySpeed = migrate(c, previous, ownerKey(c, "follow-emergency-bonus", "emergency-speed-bonus"), 0.15, 0.08, 0.0, 0.25);
        this.followTopSpeed = Pace.factor(read(c, "movement.follow-top-speed", 7.2, 4.0, 10.0));
        this.combatFallWeak = !"strong".equalsIgnoreCase(this.choice(c, "combat.fall-guard", "weak", "strong").trim());
        this.evadeSpeed = Pace.factor(read(c, "combat.evade-speed", 7.0, 4.0, 8.0)) - 1;
        boolean before48 = c.getInt("settings-version", 0) < 48;
        this.combatSpeed = migrate(c, before48, "movement.combat-speed-bonus", 0.15, Pace.BONUS, 0.0, 0.3);
        this.stuckTicks = (int) read(c, "movement.stuck-ticks", 60.0, 30.0, 600.0);
        this.pathBudget = (int) read(c, "movement.paths-per-tick", 14.0, 1.0, 80.0);
        this.jump = flag(c, "movement.gap-jump", true);
        this.current = flag(c, "movement.resist-current", true);
        boolean prevCombat = c.getInt("settings-version", 0) < 40;
        this.guardRadius = (int) migrate(c, prevCombat, "combat.guard-radius", 8.0, 10.0, 3.0, 16.0);
        boolean before47 = c.getInt("settings-version", 0) < 47;
        this.chaseLimit = (int) migrate(c, before47, "combat.max-chase-distance", 22.0, 32.0, this.guardRadius, 64.0);
        this.playerChase = (int) read(c, "combat.player-chase-distance", PursuitPolicy.DEFAULT, 24.0, 96.0);
        this.engageDistance = migrate(c, prevCombat, "combat.engage-distance", 4.0, 7.0, 2.0, this.guardRadius);
        this.guardAdjustment = read(c, "combat.guard-health-adjustment", 1.5, 0.0, 4.0);
        this.assistRatio = read(c, "combat.assist-health-ratio", 0.65, 0.1, 1.0);
        this.assistRadius = read(c, "combat.assist-radius", 10.0, 0.0, this.chaseLimit);
        this.meleeEntry = flag(c, "combat.melee-entry", true);
        this.attackTicks = (int) migrate(c, before48, "combat.attack-interval-ticks", 20.0, 18.0, 10.0, 60.0);
        this.retreat = read(c, "combat.retreat-ratio", 0.3, 0.05, 0.75);
        this.ownerProtection = flag(c, "combat.protect-from-owner", true);
        this.foresight = flag(c, "combat.foresight", true);
        this.concert = flag(c, "combat.concert", true);
        this.siege = flag(c, "combat.siege", true);
        this.doorway = flag(c, "combat.doorway", true);
        this.weakGround = flag(c, "combat.weak-ground", true);
        this.shortcuts = flag(c, "combat.shortcuts", true);
        this.juke = flag(c, "combat.juke", true);
        this.cling = flag(c, "combat.cling", true);
        this.ward = flag(c, "combat.ward", true);
        this.wardPrediction = flag(c, "combat.ward-prediction", true) && this.ward;
        this.wardTrajectory = switch (choice(c, "combat.ward-trajectory", "curve", "linear", "current").trim().toLowerCase(Locale.ROOT)) {
            case "current" -> OwnerLead.Trajectory.CURRENT;
            case "linear" -> OwnerLead.Trajectory.LINEAR;
            default -> OwnerLead.Trajectory.CURVE;
        };
        this.wardIntent = flag(c, "combat.ward-intent", true) && this.ward;
        this.wardCooperation = flag(c, "combat.ward-cooperation", true) && this.ward;
        this.wardShieldRelease = flag(c, "combat.ward-shield-release", true) && this.ward;
        this.wardRush = flag(c, "combat.ward-rush", true) && this.ward;
        this.lure = flag(c, "combat.lure", true);
        this.patrolRange = (int) read(c, "combat.guard-pursuit-distance", 500, 0, 500);
        this.postRecall = (int) read(c, "combat.guard-return-distance", 96, 0, 500);
        this.guardSkirmish = flag(c, "combat.guard-skirmish", true);
        this.squads = flag(c, "combat.squads", true);
        this.sweepSpacing = flag(c, "combat.sweep-spacing", true);
        this.edgeKnockback = flag(c, "combat.edge-knockback", true);
        this.firstBlow = flag(c, "combat.first-blow", true);
        this.cornerLeap = flag(c, "combat.corner-leap", true);
        this.breakStalemate = flag(c, "combat.break-stalemate", true);
        this.postFootwork = flag(c, "combat.post-footwork", false);
        this.arrowDodgeMode = parseArrowDodgeMode(choice(c, "combat.arrow-dodge-mode", "aware", "vanilla", "natural", "walk", "off", "none", "false"));
        this.vanillaUnreachableRangedExtraDistance = read(c, "combat.vanilla-unreachable-ranged-extra-distance", 6.0, 0.0, 16.0);
        this.guardReport = flag(c, "behavior.guard-report", true);
        this.lowHealthSeekOwner = flag(c, "behavior.low-health-seek-owner", true);
        this.lowHealthWhineRatio = read(c, "behavior.low-health-whine-ratio", 0.35, 0.1, 0.8);
        this.lowHealthWhineIntervalTicks = (int) read(c, "behavior.low-health-whine-interval-ticks", 80.0, 40.0, 400.0);
        this.ownerHealthTailInCombat = flag(c, "behavior.owner-health-tail-in-combat", true);
        this.voiceMode = parseVoiceMode(choice(c, "behavior.voice-mode", "low-frequency", "quiet", "silent", "mute", "alert-only", "vanilla", "normal", "default-vanilla"));
        this.lowFrequencyBarkScale = read(c, "behavior.low-frequency-bark-scale", 0.25, 0.05, 1.0);
        this.hurtSoundInQuietMode = flag(c, "behavior.hurt-sound-in-quiet-mode", true);
        this.capacity = (int) read(c, "food.capacity", 32.0, 1.0, 64.0);
        this.eatTicks = (int) read(c, "food.eat-interval-ticks", 60.0, 10.0, 1200.0);
        this.missing = read(c, "food.missing-health", 1.0, 0.01, 100.0);
        this.share = (int) read(c, "food.share-radius", 12.0, 1.0, 32.0);
        this.pickup = (int) read(c, "pickup.radius", 7.0, 1.0, 12.0);

        for (String kind : FOODS) {
            double hp = read(c, "food.heal." + kind, 0.0, 0.0, 40.0);
            if (hp > 0.0) {
                this.heal.put(Material.valueOf(kind), hp);
            }
        }

        ConfigurationSection meals = c.getConfigurationSection("food.heal");
        if (meals != null) {
            for (String kind : meals.getKeys(false)) {
                if (!FOODS.contains(kind)) {
                    this.problem("food.heal." + kind, "가방에 넣을 수 없는 먹이라 무시합니다", "is not a food the bag can hold; ignored");
                }
            }
        }

        // Reputation & house guarding
        this.reputationEnabled = flag(c, "reputation.enabled", true);
        this.guardRoomEnabled = flag(c, "reputation.guard-room-enabled", true);
        this.rebukeEnabled = flag(c, "reputation.rebuke-enabled", true);
        this.rebukeMaxDamage = read(c, "reputation.rebuke-max-damage", 1.0, 0.0, 4.0);
        this.reputationTrustThreshold = (int) read(c, "reputation.trust-threshold", 24.0, 1.0, 60.0);
        this.reputationDailyDecay = (int) read(c, "reputation.daily-decay", 2.0, 0.0, 20.0);
        this.ownerPermitRadius = read(c, "reputation.owner-permit-radius", 10.0, 0.0, 32.0);
        Set<String> ignored = new HashSet<>();
        for (String w : c.getStringList("reputation.ignored-worlds")) {
            if (w != null && !w.isBlank()) {
                ignored.add(w.trim().toLowerCase(Locale.ROOT));
            }
        }
        this.reputationIgnoredWorlds = Set.copyOf(ignored);

        // Equipment & enchantment balance
        this.mineralArmorEnabled = flag(c, "equipment.mineral-armor-enabled", true);
        this.armorEnchantingEnabled = flag(c, "equipment.armor-enchanting-enabled", true);
        this.customEnchantmentsEnabled = flag(c, "equipment.custom-enchantments-enabled", true);
        this.unbreakingAsArmor = flag(c, "equipment.unbreaking-as-armor", true);
        this.biteDamageBase = read(c, "equipment.bite-damage-base", 1.0, 0.0, 10.0);
        this.biteDamagePerLevel = read(c, "equipment.bite-damage-per-level", 0.5, 0.0, 5.0);
        this.biteSlownessBaseTicks = (int) read(c, "equipment.bite-slowness-base-ticks", 12.0, 0.0, 200.0);
        this.biteSlownessPerLevelTicks = (int) read(c, "equipment.bite-slowness-per-level-ticks", 4.0, 0.0, 100.0);
        this.sprintSpeedPerLevel = read(c, "equipment.sprint-speed-per-level", 0.07, 0.0, 0.25);
        this.resistanceKnockbackPerLevel = read(c, "equipment.resistance-knockback-per-level", 0.20, 0.0, 0.33);
        boolean before43 = !c.contains("settings-version", true) || c.getInt("settings-version") < 43;
        this.resistanceToughnessPerLevel = migrate(c, before43, "equipment.resistance-toughness-per-level", 2.0, 3.0, 0.0, 10.0);

        // Interaction guard
        this.sitBlockMode = parseSitBlockMode(choice(c, "interaction.sit-block-mode", "usable-items", "empty-hand", "empty", "legacy", "off", "none", "vanilla", "false"));
        this.offhandBlockMode = parseOffhandBlockMode(choice(c, "interaction.include-offhand-usable", "combat", "always", "true", "never", "off", "false"));
        this.brushChangesCoat = flag(c, "interaction.brush-changes-coat", true);
        this.noteBlockChangesVoice = flag(c, "interaction.note-block-changes-voice", true);

        // Paper / NMS compatibility toggles
        this.extendedNavRange = flag(c, "compatibility.extended-nav-range", true);
        this.extendedNavBlocks = (int) read(c, "compatibility.extended-nav-blocks", 40.0, 16.0, 64.0);
        this.packTerrainMap = flag(c, "compatibility.pack-terrain-map", true);
        boolean mesh = flag(c, "compatibility.hitbox-mesh", false);
        this.hitboxMeshFollow = flag(c, "compatibility.hitbox-mesh-follow", mesh);
        this.hitboxMeshCombat = flag(c, "compatibility.hitbox-mesh-combat", mesh);
        this.coatStemTrim = flag(c, "compatibility.coat-stem-trim", true);
        this.ownerCollisionPacket = flag(c, "compatibility.owner-collision-packet", true);
        this.packVoiceThrottle = flag(c, "compatibility.pack-voice-throttle", true);
        this.ignoreRailMalus = flag(c, "compatibility.ignore-rail-malus", true);
        this.quietSoundVariants = flag(c, "compatibility.quiet-sound-variants", true);
        this.passthroughOwnerUse = flag(c, "compatibility.passthrough-owner-use", true);

        // Performance & diagnostics
        this.localCollisionCache = flag(c, "performance.local-collision-cache", true);
        this.maxLocalScansPerTick = (int) read(c, "performance.max-local-scans-per-tick", 24.0, 0.0, 512.0);
        this.maxClearanceBoxes = (int) read(c, "performance.max-clearance-boxes", 96.0, 16.0, 256.0);
        this.measureTicks = flag(c, "diagnostics.measure-ticks", false);

        // Localization
        this.enchantmentNames = readStringMap(c.getConfigurationSection("locale.enchantment-names"));
        this.armorNames = readStringMap(c.getConfigurationSection("locale.armor-names"));
        this.problems = List.copyOf(this.found);
        this.initialized = true;
    }

    private static SitBlockMode parseSitBlockMode(String raw) {
        if (raw == null) return SitBlockMode.USABLE_ITEMS;
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "empty-hand", "empty", "legacy" -> SitBlockMode.EMPTY_HAND;
            case "off", "none", "vanilla", "false" -> SitBlockMode.OFF;
            default -> SitBlockMode.USABLE_ITEMS;
        };
    }

    private static OffhandBlockMode parseOffhandBlockMode(String raw) {
        if (raw == null) return OffhandBlockMode.COMBAT;
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "always", "true" -> OffhandBlockMode.ALWAYS;
            case "never", "off", "false" -> OffhandBlockMode.NEVER;
            default -> OffhandBlockMode.COMBAT;
        };
    }

    private static ArrowDodgeMode parseArrowDodgeMode(String raw) {
        if (raw == null) return ArrowDodgeMode.AWARE;
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "vanilla", "natural", "walk" -> ArrowDodgeMode.VANILLA;
            case "off", "none", "false" -> ArrowDodgeMode.OFF;
            default -> ArrowDodgeMode.AWARE;
        };
    }

    private static VoiceMode parseVoiceMode(String raw) {
        if (raw == null) return VoiceMode.LOW_FREQUENCY;
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "quiet", "silent", "mute", "alert-only" -> VoiceMode.QUIET;
            case "vanilla", "normal", "default-vanilla" -> VoiceMode.VANILLA;
            default -> VoiceMode.LOW_FREQUENCY;
        };
    }

    private static Map<String, String> readStringMap(ConfigurationSection sec) {
        if (sec == null) return Map.of();
        Map<String, String> map = new HashMap<>();
        for (String key : sec.getKeys(false)) {
            String val = sec.getString(key);
            if (val != null && !val.isBlank()) {
                map.put(key.toLowerCase(Locale.ROOT), val.trim());
            }
        }
        return Map.copyOf(map);
    }

    private void problem(String key, String ko, String en) {
        this.found.add(key + ": " + ("en".equals(this.language) ? en : ko));
    }

    private boolean flag(FileConfiguration c, String key, boolean def) {
        Object raw = c.get(key);
        if (raw != null && !(raw instanceof Boolean)) {
            this.problem(key, "'" + raw + "' 대신 true나 false를 적어 주세요. " + def + " 로 적용합니다", "'" + raw + "' is not true or false; using " + def);
        }

        return c.getBoolean(key, def);
    }

    /** The first allowed word is the default. The parsers below fall back to it for anything unknown. */
    private String choice(FileConfiguration c, String key, String def, String... others) {
        String raw = c.getString(key, def);
        String word = raw == null ? def : raw.trim().toLowerCase(Locale.ROOT);
        if (!word.equals(def) && !List.of(others).contains(word)) {
            this.problem(key, "'" + raw + "' 은(는) 없는 값입니다. " + def + " 로 적용합니다", "'" + raw + "' is unknown; using " + def);
        }

        return raw;
    }

    private static String ownerKey(FileConfiguration c, String current, String old) {
        String key = "movement." + current;
        return !c.contains(key, true) && c.contains("movement." + old, true) ? "movement." + old : key;
    }

    private double migrate(FileConfiguration c, boolean legacy, String key, double old, double value, double low, double high) {
        double setting = read(c, key, value, low, high);
        return legacy && Double.compare(setting, old) == 0 ? value : setting;
    }

    private double read(FileConfiguration c, String key, double def, double low, double high) {
        Object raw = c.get(key);
        double v = c.getDouble(key, def);
        double used = Double.isFinite(v) ? Math.clamp(v, low, high) : def;
        if (raw != null && !(raw instanceof Number)) {
            this.problem(key, "'" + raw + "' 은(는) 숫자가 아닙니다. " + number(used) + " 로 적용합니다", "'" + raw + "' is not a number; using " + number(used));
        } else if (raw != null && Double.compare(used, v) != 0) {
            this.problem(key, raw + " 은(는) 범위(" + number(low) + "~" + number(high) + ")를 벗어납니다. " + number(used) + " 로 적용합니다",
                raw + " is outside " + number(low) + " to " + number(high) + "; using " + number(used));
        }

        return used;
    }

    private static String number(double v) {
        return v == Math.rint(v) && Math.abs(v) < 1.0E9 ? Long.toString((long) v) : Double.toString(v);
    }
}
