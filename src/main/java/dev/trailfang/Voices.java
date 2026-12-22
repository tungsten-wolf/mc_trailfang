package dev.trailfang;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.key.Key;
import org.bukkit.Sound;
import org.bukkit.entity.Wolf;

/** Reversible variant names keep the original voice across reloads and chunk unloads. */
final class Voices {
    private Voices() {}
    private static final String PREFIX = "quiet/";
    static volatile boolean enabled = true;

    static void applySettings(Settings cfg) {
        if (cfg == null) return;
        enabled = cfg.quietSoundVariants && (!cfg.initialized || cfg.voiceMode == Settings.VoiceMode.QUIET);
    }

    static Key paired(Key current, boolean quiet) {
        if (quiet && current.namespace().equals("minecraft")) return Key.key("trailfang", PREFIX + current.value());
        if (!quiet && current.namespace().equals("trailfang") && current.value().startsWith(PREFIX))
            return Key.key("minecraft", current.value().substring(PREFIX.length()));
        return current;
    }

    static void apply(Wolf wolf, boolean quiet) {
        if (quiet && !enabled) quiet = false;
        var registry = RegistryAccess.registryAccess().getRegistry(RegistryKey.WOLF_SOUND_VARIANT);
        var original = wolf.getSoundVariant();
        if (original == null) return;
        Key current = registry.getKey(original);
        if (current == null) return;
        Key alternate = paired(current, quiet);
        if (alternate.equals(current)) return;
        var replacement = registry.get(alternate);
        if (replacement != null) wolf.setSoundVariant(replacement);
    }

    private static String baseVariantName(Wolf wolf) {
        try {
            var registry = RegistryAccess.registryAccess().getRegistry(RegistryKey.WOLF_SOUND_VARIANT);
            var variant = wolf.getSoundVariant();
            if (registry != null && variant != null) {
                Key key = registry.getKey(variant);
                if (key != null) {
                    String val = key.value();
                    return val.startsWith(PREFIX) ? val.substring(PREFIX.length()) : val;
                }
            }
        } catch (RuntimeException ignored) {
        }
        return "classic";
    }

    static Sound hurtSound(Wolf wolf) {
        if (wolf == null) return Sound.ENTITY_WOLF_HURT;
        if (!wolf.isAdult()) return Sound.ENTITY_BABY_WOLF_HURT;
        return switch (baseVariantName(wolf)) {
            case "angry" -> Sound.ENTITY_WOLF_ANGRY_HURT;
            case "big" -> Sound.ENTITY_WOLF_BIG_HURT;
            case "cute" -> Sound.ENTITY_WOLF_CUTE_HURT;
            case "grumpy" -> Sound.ENTITY_WOLF_GRUMPY_HURT;
            case "puglin" -> Sound.ENTITY_WOLF_PUGLIN_HURT;
            case "sad" -> Sound.ENTITY_WOLF_SAD_HURT;
            default -> Sound.ENTITY_WOLF_HURT;
        };
    }

    static Sound deathSound(Wolf wolf) {
        if (wolf == null) return Sound.ENTITY_WOLF_DEATH;
        if (!wolf.isAdult()) return Sound.ENTITY_BABY_WOLF_DEATH;
        return switch (baseVariantName(wolf)) {
            case "angry" -> Sound.ENTITY_WOLF_ANGRY_DEATH;
            case "big" -> Sound.ENTITY_WOLF_BIG_DEATH;
            case "cute" -> Sound.ENTITY_WOLF_CUTE_DEATH;
            case "grumpy" -> Sound.ENTITY_WOLF_GRUMPY_DEATH;
            case "puglin" -> Sound.ENTITY_WOLF_PUGLIN_DEATH;
            case "sad" -> Sound.ENTITY_WOLF_SAD_DEATH;
            default -> Sound.ENTITY_WOLF_DEATH;
        };
    }
}
