package dev.trailfang;

import io.papermc.paper.plugin.bootstrap.BootstrapContext;
import io.papermc.paper.plugin.bootstrap.PluginBootstrap;
import io.papermc.paper.registry.RegistryKey;
import io.papermc.paper.registry.TypedKey;
import io.papermc.paper.registry.data.EnchantmentRegistryEntry.EnchantmentCost;
import io.papermc.paper.registry.data.WolfSoundVariantRegistryEntry.SoundSet;
import io.papermc.paper.registry.event.RegistryEvents;
import io.papermc.paper.registry.keys.WolfSoundVariantKeys;
import io.papermc.paper.registry.set.RegistrySet;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.EquipmentSlotGroup;

/**
 * Register before worlds and inventories load. Never put a wolf-only
 * enchantment in the global table tag: plain books also roll from that tag.
 */
public final class VoiceBootstrap implements PluginBootstrap {
    static final TypedKey<Enchantment> BITE = key("bite"), SPRINT = key("sprint"), RESIST = key("resistance");
    static final List<TypedKey<Enchantment>> CHOICES = List.of(BITE, SPRINT, RESIST);
    // Without aqua affinity, which only speeds up digging and so does nothing for a wolf.
    static final Set<String> SLOTS = Set.of("respiration", "depth_strider",
            "soul_speed", "frost_walker", "feather_falling", "binding_curse");
    private static volatile LocaleText.BootstrapOptions bootstrapOptions = LocaleText.readBootstrapOptions((File) null);

    private static TypedKey<Enchantment> key(String name) {
        return TypedKey.create(RegistryKey.ENCHANTMENT, Key.key("trailfang", name));
    }

    static SoundSet quiet(SoundSet sounds) {
        return SoundSet.of(null, sounds.deathSound(), sounds.growlSound(), sounds.hurtSound(),
                sounds.pantSound(), sounds.whineSound(), sounds.stepSound());
    }

    @Override
    public void bootstrap(BootstrapContext context) {
        File dataDir = null;
        try {
            if (context.getDataDirectory() != null) {
                dataDir = context.getDataDirectory().toFile();
            }
        } catch (RuntimeException | LinkageError ignored) {}
        LocaleText.BootstrapOptions opts = LocaleText.readBootstrapOptions(dataDir);
        bootstrapOptions = opts;

        // Preserve native effects and original slots. Only the activation
        // slot changes, never the supported/primary items of vanilla enchants.
        context.getLifecycleManager().registerEventHandler(RegistryEvents.entryAdd(RegistryKey.ENCHANTMENT), event -> {
            Key id = event.key().key();
            if (!id.namespace().equals("minecraft") || !SLOTS.contains(id.value())) return;
            var slots = new ArrayList<>(event.builder().activeSlots());
            if (!slots.contains(EquipmentSlotGroup.BODY)) {
                slots.add(EquipmentSlotGroup.BODY);
                event.builder().activeSlots(slots);
            }
        });

        // Always registered: the game strips an unknown enchantment from every item when it loads the world,
        // so equipment.custom-enchantments-enabled only turns the effects and the ways to get them off.
        context.getLifecycleManager().registerEventHandler(RegistryEvents.compose(RegistryKey.ENCHANTMENT), event -> {
            var keys = List.of("bite", "sprint", "resistance");
            LocaleText.BootstrapOptions active = bootstrapOptions;
            for (int i = 0; i < CHOICES.size(); i++) {
                int index = i;
                String label = active.enchantName(keys.get(index));
                // Vanilla tests both directions. Only refer to keys which
                // have already been bound in this registry composition.
                event.registry().register(CHOICES.get(index), b ->
                        b.description(Component.text(label)).maxLevel(3).weight(4)
                                .supportedItems(RegistrySet.keySet(RegistryKey.ITEM, List.of()))
                                .minimumCost(EnchantmentCost.of(5, 8)).maximumCost(EnchantmentCost.of(22, 8))
                                .anvilCost(2).activeSlots(List.of(EquipmentSlotGroup.BODY))
                                .exclusiveWith(RegistrySet.keySet(RegistryKey.ENCHANTMENT, CHOICES.subList(0, index))));
            }
        });

        if (opts.quietSoundVariants()) {
            context.getLifecycleManager().registerEventHandler(RegistryEvents.compose(RegistryKey.WOLF_SOUND_VARIANT), event -> {
                for (var key : List.of(WolfSoundVariantKeys.CLASSIC, WolfSoundVariantKeys.ANGRY,
                        WolfSoundVariantKeys.BIG, WolfSoundVariantKeys.CUTE, WolfSoundVariantKeys.GRUMPY,
                        WolfSoundVariantKeys.PUGLIN, WolfSoundVariantKeys.SAD)) {
                    var id = TypedKey.create(RegistryKey.WOLF_SOUND_VARIANT, Voices.paired(key.key(), true));
                    event.registry().registerWith(id, factory -> {
                        var voice = factory.copyFrom(key);
                        voice.adultSounds(quiet(voice.adultSounds()));
                        voice.babySounds(quiet(voice.babySounds()));
                    });
                }
            });
        }
    }
}
