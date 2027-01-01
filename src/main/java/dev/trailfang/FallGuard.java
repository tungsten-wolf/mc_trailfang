package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

/**
 * How far a wolf lets itself drop. Strong: never far enough to be hurt. Weak: a healthy wolf also takes a drop that costs
 * a heart or so, when that is the way to a mob or away from one. Against players nothing changes: three blocks, and a
 * player's hit still sends a wolf over an edge.
 */
final class FallGuard {
    /** A fall of three blocks does not hurt. */
    static final int HARMLESS = 3;
    static final int WEAK = 5;
    /** How far one ordinary hit carries a wolf for each block per tick of its push, with a little to spare. */
    private static final double SLIDE = 7.5;

    /** Once a minute a wolf that only follows may take a fall that hurts, and only when nothing else leads to its owner. */
    static final int PAUSE = 1200;
    /** The deepest of those, with the best Feather Falling. */
    private static final int SOFTEST = 7;

    private FallGuard() {
    }

    /** Busy with a mob, and with no player. */
    static boolean fightingMobs(Companion c) {
        Wolf w = c.wolf;
        // On the way back to the owner the mob is no longer worth a fall.
        if (w.getTarget() instanceof Player || c.sitHome != null || c.returningToOwner) return false;
        return w.getTarget() instanceof Mob || c.intercept != null || c.kite != null
            || c.escape != null && c.motion.fleeingMob();
    }

    static int limit(Companion c) {
        Settings cfg = c.app.cfg;
        if (cfg == null || !cfg.combatFallWeak || cfg.maxDrop <= HARMLESS || !fightingMobs(c)) return HARMLESS;
        return limit(c.wolf.getHealth(), c.maxHP(), Math.min(WEAK, cfg.maxDrop), value(c.wolf, Attribute.SAFE_FALL_DISTANCE, 3), value(c.wolf, Attribute.FALL_DAMAGE_MULTIPLIER, 1));
    }

    static int limit(double hp, double max, int most, double safe, double multiplier) {
        for (int height = most; height > HARMLESS; height--) {
            if (Motion.canDescend(hp, max, height, most, safe, multiplier)) return height;
        }
        return HARMLESS;
    }

    /** The deepest fall that a following wolf may take now as a last resort, or 0. */
    static int lastResort(Companion c) {
        Settings cfg = c.app.cfg;
        if (cfg == null || cfg.maxDrop <= HARMLESS || c.app.time < c.hurtfulFall + PAUSE || c.wolf.getTarget() != null || c.inCombat() || c.retreating) return 0;
        ItemStack coat = c.wolf.getEquipment().getItem(EquipmentSlot.BODY);
        int feather = coat == null || coat.isEmpty() || c.app.armor.disabled(coat) ? 0 : coat.getEnchantmentLevel(Enchantment.FEATHER_FALLING);
        return lastResort(c.wolf.getHealth(), c.maxHP(), cfg.maxDrop, feather,
            value(c.wolf, Attribute.SAFE_FALL_DISTANCE, 3), value(c.wolf, Attribute.FALL_DAMAGE_MULTIPLIER, 1));
    }

    /** Five blocks, six with Feather Falling II and seven with IV. The wolf keeps most of its health in any case. */
    static int lastResort(double hp, double max, int most, int feather, double safe, double multiplier) {
        int deepest = most < WEAK ? most : Math.min(SOFTEST, WEAK + Math.clamp(feather, 0, 4) / 2);
        for (int height = deepest; height > HARMLESS; height--) {
            double harm = Math.ceil(Math.max(0, height + .5 - safe) * Math.max(0, multiplier));
            if (hp - harm >= Math.max(4, max * .6)) return height;
        }
        return 0;
    }

    private static double value(Wolf w, Attribute a, double def) {
        AttributeInstance found = w.getAttribute(a);
        return found == null ? def : found.getValue();
    }

    /**
     * A mob's hit on a wolf with its back to a bad drop. The wolf digs in and slides only as far as the edge, so nothing
     * has to hold it in the air afterwards.
     */
    static Vector brace(Companion c, Vector push) {
        double speed = Math.hypot(push.getX(), push.getZ());
        if (speed < 0.05) return push;
        Location at = c.wolf.getLocation();
        int limit = limit(c);
        double dx = push.getX() / speed, dz = push.getZ() / speed, reach = speed * SLIDE, safe = reach;
        for (double d = 0.25; d <= reach; d += 0.25) {
            double x = at.getX() + dx * d, z = at.getZ() + dz * d;
            if (!at.getWorld().getBlockAt(Location.locToBlock(x), at.getBlockY(), Location.locToBlock(z)).isPassable()) break;
            if (Footing.deep(at.getWorld(), x, at.getY(), z, limit)) {
                safe = d - 0.5;
                break;
            }
        }
        if (safe >= reach) return push;
        double keep = Math.max(0, safe) / reach;
        // Without the lift it stays on its paws, where the ground stops it soon.
        return new Vector(push.getX() * keep, keep < 0.4 ? Math.min(push.getY(), 0.1) : push.getY(), push.getZ() * keep);
    }
}
