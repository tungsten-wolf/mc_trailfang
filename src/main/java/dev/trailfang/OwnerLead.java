package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

/** Short, visible steps of the owner during one pack's fight with one attacker.
 * Only the direction in which Ward stands is predicted. A bite, a threat or a
 * command is always judged at the real positions. */
final class OwnerLead {
    enum Trajectory { CURRENT, LINEAR, CURVE }
    private static final double TICKS = 6, MAX = 1.5;
    // Radians per tick. Ignore tiny heading noise and abrupt cuts.
    private static final double MIN_TURN = .009, MAX_TURN = .14;
    private double stepTicks, rate, turn;
    private boolean uniform;
    private static final double WALK = .03, SPRINT = .32, SIMILAR = .6, STRAIGHT = .9;
    private long seen = -100;
    private Location last, ahead;
    private double dx, dz;
    private boolean steady, checked;

    /** Two consistent strides. A turn, a stop or a shove cancels the old direction immediately. */
    boolean observe(Location home, long now) {
        long gap = now - seen;
        Location before = last;
        last = home;
        seen = now;
        ahead = null;
        double x = dx, z = dz, priorTicks = stepTicks, previousRate = rate;
        boolean wasUniform = uniform;
        uniform = false;
        turn = rate = 0;
        stepTicks = gap;
        dx = dz = 0;
        if (before == null || gap < 1 || gap > 2 || before.getWorld() != home.getWorld()
            || Math.abs(home.getY() - before.getY()) > .05) return false;
        double vx = (home.getX() - before.getX()) / gap, vz = (home.getZ() - before.getZ()) / gap;
        double speed = Math.hypot(vx, vz);
        if (!(speed >= WALK && speed <= SPRINT)) return false;
        dx = vx;
        dz = vz;
        double previous = Math.hypot(x, z);
        double dot = vx * x + vz * z;
        if (previous < speed * SIMILAR || speed < previous * SIMILAR || dot < STRAIGHT * speed * previous) return false;
        // Each measured direction is a chord centred halfway through its sample interval.
        // Two agreeing changes require three strides. A sign or speed change clears the arc.
        double cross = x * vz - z * vx;
        if (Math.abs(cross) >= .008 * dot && Math.min(speed, previous) >= .87 * Math.max(speed, previous)) {
            double angular = 2 * Math.atan2(cross, dot) / (priorTicks + gap);
            if (Math.abs(angular) >= MIN_TURN && Math.abs(angular) <= MAX_TURN) {
                rate = angular;
                double mean = (rate + previousRate) / 2;
                double change = Math.abs(rate - previousRate);
                if (rate * previousRate > 0 && change <= .45 * Math.abs(mean)) {
                    // A hand often eases off before the next view update. Commit to a full
                    // circle only after three very similar changes of heading.
                    uniform = change <= .04 * Math.abs(mean);
                    turn = mean * (uniform && wasUniform ? 1 : .55);
                }
            }
        }
        return true;
    }

    boolean turning() { return turn != 0; }

    Location forecast(Location home) { return forecast(home, Trajectory.CURVE); }

    Location forecast(Location home, Trajectory mode) {
        if (mode == Trajectory.CURRENT) return home;
        if (mode == Trajectory.LINEAR || !turning()) {
            double lead = Math.min(TICKS, MAX / Math.hypot(dx, dz));
            return home.clone().add(dx * lead, 0, dz * lead);
        }
        return arc(home, 1);
    }

    // Reconstruct speed along the arc, then rotate the last chord to the future chord.
    // Cap the travelled length, including the bend, at the original 1.5 blocks.
    private Location arc(Location home, double fraction) {
        double half = turn * stepTicks / 2, scale = half / Math.sin(half);
        double time = fraction * Math.min(TICKS, MAX / (Math.hypot(dx, dz) * scale));
        double angle = turn * time / 2, rotation = half + angle;
        double length = scale * time * Math.sin(angle) / angle;
        double cos = Math.cos(rotation), sin = Math.sin(rotation);
        return home.clone().add(length * (cos * dx - sin * dz), 0, length * (sin * dx + cos * dz));
    }

    /** Two chords plus a margin covering the largest possible bow in each half of the path. */
    boolean clearArc(Location from, Location end, double half) {
        Location mid = arc(from, .5);
        // A subarc of length L and angle a departs from its chord by at most L*a/8.
        double width = half + MAX * Math.abs(turn) * TICKS / 32;
        return clear(from, mid, width) && clear(mid, end, width);
    }

    /** One sighting per pack and tick. Only check the ground if a wolf needs to reposition. */
    Location predict(Companion c, Player owner, Location home, long now, boolean needed) {
        if (seen != now) {
            if (!owner.isOnGround() || owner.isInWater() || owner.isInsideVehicle() || owner.isFlying()
                || owner.isGliding() || !c.wolf.hasLineOfSight(owner)) return null;
            steady = observe(home, now);
            checked = false;
        }
        if (!needed || !steady || last.getWorld() != home.getWorld() || last.distanceSquared(home) > .01) return null;
        if (!checked) {
            checked = true;
            if (!CollisionPlane.reserveLocalScan(c.app)) return null;
            Trajectory mode = c.app.cfg.wardTrajectory;
            // CURRENT shares the same eligibility and terrain checks as CURVE. Only the aim differs.
            boolean curved = mode != Trajectory.LINEAR && turning();
            Location to = forecast(home, curved ? Trajectory.CURVE : Trajectory.LINEAR);
            double half = owner.getWidth() * .5;
            if (curved ? clearArc(home, to, half) : clear(home, to, half))
                ahead = mode == Trajectory.CURRENT ? home : to;
        }
        return ahead;
    }

    /** Require flat, dry ground and headroom for the owner's whole stride, including diagonal corners. */
    static boolean clear(Location from, Location to, double half) {
        World world = from.getWorld();
        int y = from.getBlockY();
        if (y <= world.getMinHeight() || y + 1 >= world.getMaxHeight() || from.getY() - y > .01) return false;
        double x = from.getX(), z = from.getZ(), endX = to.getX(), endZ = to.getZ();
        for (int i = Location.locToBlock(Math.min(x, endX) - half); i <= Location.locToBlock(Math.max(x, endX) + half); i++) {
            for (int k = Location.locToBlock(Math.min(z, endZ) - half); k <= Location.locToBlock(Math.max(z, endZ) + half); k++) {
                if (!Traversal.crosses(x, z, endX - x, endZ - z, i - half, k - half, i + 1 + half, k + 1 + half)) continue;
                if (!world.isChunkLoaded(i >> 4, k >> 4)) return false;
                var floor = CollisionPlane.sample(world, i, y - 1, k);
                if (floor.danger || !floor.footing()) return false;
                for (int j = y; j <= y + 1; j++) {
                    var cell = CollisionPlane.sample(world, i, j, k);
                    if (!cell.passable || cell.liquid || cell.danger || cell.waterBlock()) return false;
                }
            }
        }
        return true;
    }
}
