package dev.trailfang;

import io.papermc.paper.event.entity.EntityDamageItemEvent;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Material;
import org.bukkit.damage.DamageType;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.tag.DamageTypeTags;

/**
 * Unbreaking on wolf armor. The game knows two odds: on tools it saves level / (level + 1) of the wear, on what
 * players wear only 0.4 times that. Vanilla wolf armor is missing from the game's list of armor, so it wears down like
 * a tool. {@code equipment.unbreaking-as-armor} gives every wolf armor the odds of player armor.
 *
 * <p>The game rolls before {@link EntityDamageItemEvent} and fires nothing when all of the wear was saved. So the
 * enchantment is taken off for the moment between the two events, which run one right after the other. Then the event
 * always comes and tells the whole wear. Breaking, cracks and sounds stay with the game.
 */
final class Unbreaking implements Listener {
    private static Held held;
    private final TrailFang app;

    private record Held(Wolf wolf, int level) {
    }

    Unbreaking(TrailFang app) {
        this.app = app;
    }

    /** The share of the wear that this level saves. */
    static double saves(int level) {
        double tool = level <= 0 ? 0 : level / (level + 1.0);
        return WolfGear.unbreakingAsArmor ? 0.4 * tool : tool;
    }

    /** Rolls each point of wear on its own, as the game does. */
    static int spent(int wear, int level) {
        double saved = saves(level);
        int spent = 0;
        for (int i = 0; i < wear; i++) if (ThreadLocalRandom.current().nextDouble() >= saved) spent++;
        return spent;
    }

    /** Whether the game is about to wear down vanilla wolf armor. Thorns go past it to the wolf, but still wear it down. */
    private static boolean wears(EntityDamageEvent e, ItemStack item) {
        if (item.getType() != Material.WOLF_ARMOR || item.getItemMeta().isUnbreakable() || e.getDamage() <= 0 || e.getFinalDamage() <= 0) return false;
        DamageType type = e.getDamageSource().getDamageType();
        return !DamageTypeTags.BYPASSES_WOLF_ARMOR.isTagged(type)
            || !DamageTypeTags.BYPASSES_ARMOR.isTagged(type) && !item.getItemMeta().hasDamageResistant();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void struck(EntityDamageEvent e) {
        if (!WolfGear.unbreakingAsArmor || !(e.getEntity() instanceof Wolf w)) return;
        restore();
        ItemStack item = w.getEquipment().getItem(EquipmentSlot.BODY);
        int level = item.getEnchantmentLevel(Enchantment.UNBREAKING);
        if (level <= 0 || !wears(e, item)) return;
        held = new Held(w, level);
        item.removeEnchantment(Enchantment.UNBREAKING);
        w.getEquipment().setItem(EquipmentSlot.BODY, item, true);
        // Only for a hit that another plugin stops in a way the events do not show.
        AiTimer.later(this.app, Unbreaking::restore);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void worn(EntityDamageItemEvent e) {
        Held now = held;
        if (now == null || !e.getEntity().equals(now.wolf) || e.getItem().getType() != Material.WOLF_ARMOR) return;
        held = null;
        // The event holds the worn stack itself, so this puts the enchantment back on the wolf.
        e.getItem().addUnsafeEnchantment(Enchantment.UNBREAKING, now.level);
        int spent = spent(e.getDamage(), now.level);
        if (spent > 0) e.setDamage(spent);
        else e.setCancelled(true);
    }

    /** Puts back what no event came for. */
    static void restore() {
        Held now = held;
        held = null;
        if (now == null) return;
        ItemStack item = now.wolf.getEquipment().getItem(EquipmentSlot.BODY);
        if (item.getType() != Material.WOLF_ARMOR || item.containsEnchantment(Enchantment.UNBREAKING)) return;
        item.addUnsafeEnchantment(Enchantment.UNBREAKING, now.level);
        now.wolf.getEquipment().setItem(EquipmentSlot.BODY, item, true);
    }
}
