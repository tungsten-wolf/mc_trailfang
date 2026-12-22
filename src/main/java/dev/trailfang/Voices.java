package dev.trailfang;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.key.Key;
import org.bukkit.Registry;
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

    /** The next vanilla voice. A muted variant stays muted. */
    static void next(Wolf wolf) {
        var registry = RegistryAccess.registryAccess().getRegistry(RegistryKey.WOLF_SOUND_VARIANT);
        var voices = Looks.sorted(registry);
        voices.removeIf(voice -> !registry.getKey(voice).namespace().equals("minecraft"));
        Key current = registry.getKey(wolf.getSoundVariant());
        var base = current == null ? null : registry.get(paired(current, false));
        var next = Looks.after(voices, base);
        boolean muted = current != null && current.namespace().equals("trailfang");
        var replacement = muted ? registry.get(paired(registry.getKey(next), true)) : next;
        wolf.setSoundVariant(replacement == null ? next : replacement);
    }

    /** Sounds that any wolf makes on its own, in every voice. */
    static List<Sound> idleSounds() {
        List<Sound> sounds = new ArrayList<>();
        for (String voice : List.of("wolf", "wolf_angry", "wolf_big", "wolf_cute", "wolf_grumpy", "wolf_puglin", "wolf_sad", "baby_wolf")) {
            for (String kind : List.of("ambient", "pant", "whine")) {
                sounds.add(Registry.SOUND_EVENT.getOrThrow(Key.key("entity." + voice + "." + kind)));
            }
        }
        return sounds;
    }

    /** Vanilla names the sounds of the classic voice entity.wolf.* and of the others entity.wolf_cute.* and so on. */
    private static Sound sound(Wolf wolf, String kind) {
        if (wolf != null && !wolf.isAdult()) return Registry.SOUND_EVENT.getOrThrow(Key.key("entity.baby_wolf." + kind));
        String voice = wolf == null ? "classic" : baseVariantName(wolf);
        Sound own = voice.equals("classic") ? null : Registry.SOUND_EVENT.get(Key.key("entity.wolf_" + voice + "." + kind));
        return own != null ? own : Registry.SOUND_EVENT.getOrThrow(Key.key("entity.wolf." + kind));
    }

    static Sound bark(Wolf wolf) {
        return sound(wolf, "ambient");
    }

    static Sound growl(Wolf wolf) {
        return sound(wolf, "growl");
    }

    static Sound whine(Wolf wolf) {
        return sound(wolf, "whine");
    }

    static Sound hurtSound(Wolf wolf) {
        return sound(wolf, "hurt");
    }

    static Sound deathSound(Wolf wolf) {
        return sound(wolf, "death");
    }
}
