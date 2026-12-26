package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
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

    private FallGuard() {
    }

    /** Busy with a mob, and with no player. */
    static boolean fightingMobs(Companion c) {
        Wolf w = c.wolf;
        if (w.getTarget() instanceof Player || c.sitHome != null) return false;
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
