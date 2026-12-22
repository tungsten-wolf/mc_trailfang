package dev.trailfang;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

final class Settings {
    enum SitBlockMode { USABLE_ITEMS, EMPTY_HAND, OFF }
    enum OffhandBlockMode { ALWAYS, COMBAT, NEVER }
    enum ArrowDodgeMode { AWARE, INSTANT, VANILLA, OFF }
    enum VoiceMode { LOW_FREQUENCY, QUIET, VANILLA }

    // Movement & navigation
    final int stuckTicks;
    final int pathBudget;
    final double followDistance;
    final double followSpeed;
    final double catchUpSpeed;
    final double chaseSpeed;
    final double fleeSpeed;
    final boolean jump;
    final boolean current;
    final boolean adaptive;
    final boolean emergencyRescue;
    final int maxDrop;
    final double swimSpeed;
    final double burnReduction;
    final double emergencySpeed;
    final boolean dive;
    final boolean enhancedFollowPathfinding;

    // Combat
    final int guardRadius;
    final int chaseLimit;
    final int attackTicks;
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

    // Paper / NMS compatibility toggles (new in 3.36.0 — defaults match 3.35.33)
    final boolean extendedNavRange;
    final int extendedNavBlocks;
    final boolean packTerrainMap;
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
    // True only when constructed via Settings(FileConfiguration); false for Objenesis test shells.
    final boolean initialized;

    Settings(FileConfiguration c) {
        this.adaptive = c.getBoolean("movement.adaptive-teleport", true);
        this.emergencyRescue = c.getBoolean("movement.emergency-rescue", true);
        this.maxDrop = (int) read(c, "movement.max-drop", 5.0, 0.0, 5.0);
        boolean legacy = !c.contains("movement.burn-time-reduction", true);
        boolean prevSwim = c.getInt("settings-version", 0) < 39;
        double speed = read(c, "movement.swim-speed", 1.2, 1.0, 1.6);
        this.swimSpeed = (!legacy || speed != 1.25) && (!prevSwim || speed != 1.5) ? speed : 1.2;
        this.dive = c.getBoolean("movement.dive", false);
        this.enhancedFollowPathfinding = c.getBoolean("movement.enhanced-follow-pathfinding", true);
        this.burnReduction = legacy && c.getInt("movement.extra-fire-decay", 3) == 0 ? 0.0 : read(c, "movement.burn-time-reduction", 0.5, 0.0, 0.95);
        boolean oldDefaults = !c.contains("settings-version", true) || c.getInt("settings-version") < 32;
        this.burstRatio = migrate(c, oldDefaults, "combat.burst-damage-ratio", 0.3, 0.4, 0.1, 1.0);
        this.critical = read(c, "combat.owner-critical-ratio", 0.35, 0.0, 1.0);
        this.fastApproach = read(c, "combat.fast-approach", 0.28, 0.1, 2.0);
        boolean before42 = !c.contains("settings-version", true) || c.getInt("settings-version") < 42;
        this.followDistance = migrate(c, before42, "movement.follow-distance", 5.0, 8.0, 3.0, 9.0);
        this.followSpeed = migrate(c, before42, "movement.follow-speed", 1.22, 1.0, 0.5, 2.0);
        this.catchUpSpeed = Math.max(this.followSpeed, read(c, "movement.catch-up-speed", 1.22, 0.5, 2.0));
        this.chaseSpeed = read(c, "movement.chase-speed", 1.34, 0.5, 2.0);
        boolean previous = c.getInt("settings-version", 0) < 38;
        this.fleeSpeed = migrate(c, previous, "movement.flee-speed", 1.65, 1.36, 1.0, 2.0);
        this.emergencySpeed = migrate(c, previous, "movement.emergency-speed-bonus", 0.15, 0.08, 0.0, 0.25);
        this.stuckTicks = (int) read(c, "movement.stuck-ticks", 60.0, 30.0, 600.0);
        this.pathBudget = (int) read(c, "movement.paths-per-tick", 14.0, 1.0, 80.0);
        this.jump = c.getBoolean("movement.gap-jump", true);
        this.current = c.getBoolean("movement.resist-current", true);
        boolean prevCombat = c.getInt("settings-version", 0) < 40;
        this.guardRadius = (int) migrate(c, prevCombat, "combat.guard-radius", 8.0, 10.0, 3.0, 16.0);
        this.chaseLimit = (int) read(c, "combat.max-chase-distance", 22.0, this.guardRadius, 40.0);
        this.engageDistance = migrate(c, prevCombat, "combat.engage-distance", 4.0, 7.0, 2.0, this.guardRadius);
        this.guardAdjustment = read(c, "combat.guard-health-adjustment", 1.5, 0.0, 4.0);
        this.assistRatio = read(c, "combat.assist-health-ratio", 0.65, 0.1, 1.0);
        this.assistRadius = read(c, "combat.assist-radius", 10.0, 0.0, this.chaseLimit);
        this.attackTicks = (int) read(c, "combat.attack-interval-ticks", 18.0, 10.0, 60.0);
        this.retreat = read(c, "combat.retreat-ratio", 0.3, 0.05, 0.75);
        this.ownerProtection = c.getBoolean("combat.protect-from-owner", true);
        ArrowDodgeMode dodge = parseArrowDodgeMode(c.getString("combat.arrow-dodge-mode", "aware"));
        this.arrowDodgeMode = before42 && dodge == ArrowDodgeMode.INSTANT ? ArrowDodgeMode.AWARE : dodge;
        this.vanillaUnreachableRangedExtraDistance = read(c, "combat.vanilla-unreachable-ranged-extra-distance", 6.0, 0.0, 16.0);
        this.lowHealthSeekOwner = c.getBoolean("behavior.low-health-seek-owner", true);
        this.lowHealthWhineRatio = read(c, "behavior.low-health-whine-ratio", 0.35, 0.1, 0.8);
        this.lowHealthWhineIntervalTicks = (int) read(c, "behavior.low-health-whine-interval-ticks", 80.0, 40.0, 400.0);
        this.ownerHealthTailInCombat = c.getBoolean("behavior.owner-health-tail-in-combat", true);
        this.voiceMode = parseVoiceMode(c.getString("behavior.voice-mode", "low-frequency"));
        this.lowFrequencyBarkScale = read(c, "behavior.low-frequency-bark-scale", 0.25, 0.05, 1.0);
        this.hurtSoundInQuietMode = c.getBoolean("behavior.hurt-sound-in-quiet-mode", true);
        this.capacity = (int) read(c, "food.capacity", 32.0, 1.0, 64.0);
        this.eatTicks = (int) read(c, "food.eat-interval-ticks", 60.0, 10.0, 1200.0);
        this.missing = read(c, "food.missing-health", 1.0, 0.01, 100.0);
        this.share = (int) read(c, "food.share-radius", 12.0, 1.0, 32.0);
        this.pickup = (int) read(c, "pickup.radius", 7.0, 1.0, 12.0);

        for (String kind : "BEEF PORKCHOP MUTTON CHICKEN RABBIT COOKED_BEEF COOKED_PORKCHOP COOKED_MUTTON COOKED_CHICKEN COOKED_RABBIT ROTTEN_FLESH".split(" ")) {
            double hp = read(c, "food.heal." + kind, 0.0, 0.0, 40.0);
            if (hp > 0.0) {
                this.heal.put(Material.valueOf(kind), hp);
            }
        }

        // Reputation & house guarding
        this.reputationEnabled = c.getBoolean("reputation.enabled", true);
        this.guardRoomEnabled = c.getBoolean("reputation.guard-room-enabled", true);
        this.rebukeEnabled = c.getBoolean("reputation.rebuke-enabled", true);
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
        this.mineralArmorEnabled = c.getBoolean("equipment.mineral-armor-enabled", true);
        this.armorEnchantingEnabled = c.getBoolean("equipment.armor-enchanting-enabled", true);
        this.customEnchantmentsEnabled = c.getBoolean("equipment.custom-enchantments-enabled", true);
        this.biteDamageBase = read(c, "equipment.bite-damage-base", 1.0, 0.0, 10.0);
        this.biteDamagePerLevel = read(c, "equipment.bite-damage-per-level", 0.5, 0.0, 5.0);
        this.biteSlownessBaseTicks = (int) read(c, "equipment.bite-slowness-base-ticks", 12.0, 0.0, 200.0);
        this.biteSlownessPerLevelTicks = (int) read(c, "equipment.bite-slowness-per-level-ticks", 4.0, 0.0, 100.0);
        this.sprintSpeedPerLevel = read(c, "equipment.sprint-speed-per-level", 0.07, 0.0, 0.25);
        this.resistanceKnockbackPerLevel = read(c, "equipment.resistance-knockback-per-level", 0.20, 0.0, 0.33);
        boolean before43 = !c.contains("settings-version", true) || c.getInt("settings-version") < 43;
        this.resistanceToughnessPerLevel = migrate(c, before43, "equipment.resistance-toughness-per-level", 2.0, 3.0, 0.0, 10.0);

        // Interaction guard
        this.sitBlockMode = parseSitBlockMode(c.getString("interaction.sit-block-mode", "usable-items"));
        this.offhandBlockMode = parseOffhandBlockMode(c.getString("interaction.include-offhand-usable", "combat"));

        // Paper / NMS compatibility toggles
        this.extendedNavRange = c.getBoolean("compatibility.extended-nav-range", true);
        this.extendedNavBlocks = (int) read(c, "compatibility.extended-nav-blocks", 40.0, 16.0, 64.0);
        this.packTerrainMap = c.getBoolean("compatibility.pack-terrain-map", true);
        this.coatStemTrim = c.getBoolean("compatibility.coat-stem-trim", true);
        this.ownerCollisionPacket = c.getBoolean("compatibility.owner-collision-packet", true);
        this.packVoiceThrottle = c.getBoolean("compatibility.pack-voice-throttle", true);
        this.ignoreRailMalus = c.getBoolean("compatibility.ignore-rail-malus", true);
        this.quietSoundVariants = c.getBoolean("compatibility.quiet-sound-variants", true);
        this.passthroughOwnerUse = c.getBoolean("compatibility.passthrough-owner-use", true);

        // Performance & diagnostics
        this.localCollisionCache = c.getBoolean("performance.local-collision-cache", true);
        this.maxLocalScansPerTick = (int) read(c, "performance.max-local-scans-per-tick", 24.0, 0.0, 512.0);
        this.maxClearanceBoxes = (int) read(c, "performance.max-clearance-boxes", 96.0, 16.0, 256.0);
        this.measureTicks = c.getBoolean("diagnostics.measure-ticks", false);

        // Localization
        this.language = LocaleText.normalizeLanguage(c.getString("locale.language", "ko"));
        this.enchantmentNames = readStringMap(c.getConfigurationSection("locale.enchantment-names"));
        this.armorNames = readStringMap(c.getConfigurationSection("locale.armor-names"));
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
            case "instant", "dash" -> ArrowDodgeMode.INSTANT;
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

    private static double migrate(FileConfiguration c, boolean legacy, String key, double old, double value, double low, double high) {
        double setting = read(c, key, value, low, high);
        return legacy && Double.compare(setting, old) == 0 ? value : setting;
    }

    private static double read(FileConfiguration c, String key, double def, double low, double high) {
        double v = c.getDouble(key, def);
        return Double.isFinite(v) ? Math.clamp(v, low, high) : def;
    }
}
