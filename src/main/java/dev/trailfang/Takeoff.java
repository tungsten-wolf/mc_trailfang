package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.util.Vector;

/**
 * Jumping up a block without breaking stride.
 *
 * A jump needs three ticks to rise a whole block. Vanilla asks for it when the nose is a hand's breadth from the
 * face, so a running wolf runs into the block, stops dead and then rises on the spot. This works out how far the
 * wolf gets in those three ticks and has it leave the ground that much earlier. In the air a mob keeps only about
 * half of its pace, so the one it had on the ground is carried over, once, as a sprinting player's jump does.
 * Nothing here changes in front of an enemy player, where being in the air for longer costs bites.
 */
final class Takeoff {
    /** Share of the ground speed left after the first tick, with ordinary blocks underfoot. */
    private static final double AIR = 0.91;
    /** Pace a mob gains each tick by steering in the air. */
    private static final double STEER = 0.02;
    /** Share of the pace carried into the air. */
    private static final double KEEP = 0.92;
    /** Blocks per tick. No more than the fastest run, whatever pushed the wolf before. */
    private static final double FASTEST = 0.37;
    /** Slower than this it is not running. */
    private static final double SLOW = 0.12;

    /** A walking pace, for a wolf that rose against the face from a standstill. */
    private static final double OVER = 0.2;

    private long jumped = -1;
    private double pace;
    private double x;
    private double z;

    static boolean applies(Companion c) {
        return !(c.wolf.getTarget() instanceof Player);
    }

    /** Blocks per tick over the ground. The velocity read between ticks has already lost its share to friction. */
    static double run(double velocity, double slipperiness) {
        return Math.clamp(velocity / (slipperiness * AIR), 0, FASTEST);
    }

    static double run(Wolf w, double velocity) {
        return run(velocity, slipperiness(w.getLocation().subtract(0, 0.5, 0).getBlock().getType()));
    }

    static double slipperiness(Material floor) {
        return switch (floor) {
            case ICE, PACKED_ICE, FROSTED_ICE -> 0.98;
            case BLUE_ICE -> 0.989;
            case SLIME_BLOCK -> 0.8;
            default -> 0.6;
        };
    }

    /**
     * How far from the face the nose should be when the wolf jumps: the first two ticks are too low to clear it, and
     * the next chance to jump is a tick away.
     */
    static double lead(double run) {
        return run + (run * KEEP + STEER) + run;
    }

    /** In the air, or with the middle of the body already past the edge of a block. */
    static boolean overEdge(Wolf w) {
        return !w.isInWater() && (!w.isOnGround() || w.getLocation().subtract(0, 0.3, 0).getBlock().isPassable());
    }

    void ready(Companion c, int blockX, int y, int blockZ, double dirX, double dirZ, double run) {
        this.jumped = c.app.time;
        this.x = dirX;
        this.z = dirZ;
        this.pace = run >= SLOW && this.onward(c, blockX, y, blockZ, dirX, dirZ) ? run * KEEP : 0;
    }

    /** A wolf that keeps its pace lands a block further on, so there must be ground there too. */
    private boolean onward(Companion c, int blockX, int y, int blockZ, double dirX, double dirZ) {
        int dx = Math.abs(dirX) > 0.38 ? (int)Math.signum(dirX) : 0, dz = Math.abs(dirZ) > 0.38 ? (int)Math.signum(dirZ) : 0;
        for (int up = 2; up >= 0; up--) {
            Location at = new Location(c.wolf.getWorld(), blockX + dx + 0.5, y + up, blockZ + dz + 0.5);
            if (Landing.platform(at)) return !c.hazardAt(at);
            if (up < 2 && !at.getBlock().isPassable()) return false;
        }
        return false;
    }

    /** Called while the wolf is in the air: keep the pace right after leaving the ground, or step over the lip once high enough. */
    void carry(Companion c) {
        Wolf w = c.wolf;
        Vector v = w.getVelocity();
        boolean leaving = this.jumped == c.app.time - 1;
        if (!leaving && (v.getY() <= 0 || v.getY() > 0.2) || w.isOnGround() || w.isInWater() || w.isInLava()
            || w.getNoDamageTicks() > 0 || c.motion.airborne() || !applies(c)) return;
        double wanted = this.pace;
        if (!leaving) {
            PathResult path = w.getPathfinder().getCurrentPath();
            Location next = path == null ? null : PathNodes.next(c, path), here = w.getLocation();
            if (next == null || next.getWorld() != here.getWorld() || Math.abs(next.getY() - here.getY() + 0.12) > 0.14) return;
            double dx = next.getX() - here.getX(), dz = next.getZ() - here.getZ(), d = Math.hypot(dx, dz);
            if (d < 0.4 || d > 1.5) return;
            this.x = dx / d;
            this.z = dz / d;
            wanted = OVER;
        }
        if (v.getX() * this.x + v.getZ() * this.z < wanted) w.setVelocity(new Vector(this.x * wanted, v.getY(), this.z * wanted));
    }
}
