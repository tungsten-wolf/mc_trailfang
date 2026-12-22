package dev.trailfang;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.GameMode;
import org.bukkit.Keyed;
import org.bukkit.Material;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/**
 * Sneaking and right-clicking an own wolf with a brush gives it the next coat, and with a note block
 * the next voice. Only looks and sounds change, and the item is not used up.
 */
final class Looks implements Listener {
    /** A held button repeats every 4 ticks. One press that lasts a little long must not skip a coat. */
    static final long REPEAT_TICKS = 5L;
    /** Long enough for the longest bark to end before the pack may speak again. */
    static final long HUSH_TICKS = 40L;
    /** A bark carries 16 blocks. Wolves a little farther off may walk into earshot meanwhile. */
    private static final double HUSH_RANGE_SQ = 32.0 * 32.0;

    private final TrailFang app;
    private final Map<UUID, Long> nextChange = new HashMap<>();

    Looks(TrailFang app) {
        this.app = app;
    }

    /** Whether a sneaking right-click with this item changes a wolf instead of seating it. */
    static boolean handles(Settings cfg, ItemStack item) {
        if (cfg == null || !cfg.initialized || InteractionGuard.isAir(item)) return false;
        Material type = item.getType();
        return type == Material.BRUSH && cfg.brushChangesCoat || type == Material.NOTE_BLOCK && cfg.noteBlockChangesVoice;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void change(PlayerInteractEntityEvent event) {
        Player player = event.getPlayer();
        if (!(event.getRightClicked() instanceof Wolf wolf) || !wolf.isTamed() || !player.isSneaking()
            || player.getGameMode() == GameMode.SPECTATOR || !player.getUniqueId().equals(wolf.getOwnerUniqueId())) {
            return;
        }
        ItemStack held = player.getInventory().getItemInMainHand();
        if (!handles(this.app.cfg, held)) return;

        event.setCancelled(true); // For the off hand too, or its item would seat the wolf.
        long now = this.app.time;
        if (event.getHand() != EquipmentSlot.HAND || now < this.nextChange.getOrDefault(player.getUniqueId(), 0L)) return;
        this.nextChange.values().removeIf(at -> at <= now);
        this.nextChange.put(player.getUniqueId(), now + REPEAT_TICKS);

        if (held.getType() == Material.BRUSH) {
            this.brush(wolf);
        } else if (!wolf.isAdult()) {
            Cue.refuse(wolf); // Pups sound the same whatever voice they will grow into.
            return;
        } else {
            this.retune(player, wolf);
        }
        player.swingMainHand();
    }

    private void brush(Wolf wolf) {
        Registry<Wolf.Variant> coats = RegistryAccess.registryAccess().getRegistry(RegistryKey.WOLF_VARIANT);
        wolf.setVariant(after(sorted(coats), wolf.getVariant()));
        wolf.getWorld().playSound(wolf.getLocation(), Sound.ITEM_BRUSH_BRUSHING_GENERIC, SoundCategory.NEUTRAL, 0.8F, 1.0F);
        Cue.pleased(wolf);
    }

    private void retune(Player player, Wolf wolf) {
        Voices.next(wolf);
        // The new voice is heard alone: barks in the air stop, and the pack holds its tongue.
        for (Sound bark : Voices.idleSounds()) {
            player.stopSound(bark, SoundCategory.NEUTRAL);
        }
        for (Companion c : this.app.pets.values()) {
            if (c.ownedBy(player) && c.wolf.getWorld() == player.getWorld()
                && c.wolf.getLocation().distanceSquared(player.getLocation()) <= HUSH_RANGE_SQ) {
                c.hush(this.app.time + HUSH_TICKS);
            }
        }
        // Always the same pitch, so that two voices can be compared.
        wolf.getWorld().playSound(wolf.getLocation(), Voices.bark(wolf), SoundCategory.NEUTRAL, 1.0F, 1.0F);
        Cue.answer(wolf);
    }

    /** Registry order may differ between servers. The names do not. */
    static <T extends Keyed> List<T> sorted(Registry<T> registry) {
        List<T> all = new ArrayList<>();
        registry.forEach(all::add);
        all.sort(Comparator.comparing(entry -> registry.getKey(entry).asString()));
        return all;
    }

    static <T> T after(List<T> all, T current) {
        return all.get((all.indexOf(current) + 1) % all.size());
    }
}
