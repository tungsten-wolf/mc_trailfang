package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/** The pack shares a distant refuge, but not the first few steps to get there. */
final class FlightPath {
    private Location goal;
    private long next, sent = -2;
    private double dx, dz;

    boolean run(Companion c, Player p, Location at, Location shelter, Pathfinder nav, long now) {
        var w = c.wolf;
        if (p == null || c.exile == null || c.motion.airborne() || w.isInWater() || w.isInLava() || !w.isOnGround()
                || w.getFireTicks() > 0)
            return false;
        if (now < next && goal != null && goal.getWorld() == at.getWorld() && at.distanceSquared(goal) > .16
                && goal.distanceSquared(p.getLocation()) > at.distanceSquared(p.getLocation())
                && steer(c, at, goal, nav))
            return true;
        goal = null;
        Location foe = p.getLocation();
        double x = at.getX() - foe.getX(), z = at.getZ() - foe.getZ(), d = Math.hypot(x, z);
        if (d < .01 || Math.abs(at.getY() - foe.getY()) > 3) return false;
        x /= d;
        z /= d;
        double fx = shelter.getX() - at.getX(), fz = shelter.getZ() - at.getZ();
        double dest = Math.max(.2, Math.hypot(fx, fz));
        fx /= dest;
        fz /= dest;
        double best = -999;
        boolean cramped = NarrowLane.unsafe(c, at);
        for (int i = 0; i <= 8; i++) {
            double turn = ((i + 1) / 2) * (i % 2 == 0 ? 1 : -1) * Math.PI / 8;
            double ux = x * Math.cos(turn) - z * Math.sin(turn), uz = z * Math.cos(turn) + x * Math.sin(turn);
            double straight = x * ux + z * uz;
            double score = straight * (d < 6 ? 4.0 : 2.1) + (ux * dx + uz * dz) * 1.55
                    + (ux * fx + uz * fz) * (d < 6 ? .6 : 1.25);
            if (score < best) continue;
            Location step = at.clone().add(ux * 2.55, 0, uz * 2.55);
            if (!safe(c, at, step) || !cramped && NarrowLane.unsafe(c, step)) continue;
            Location through = at.clone().add(ux * 4.5, 0, uz * 4.5);
            if (!Traversal.loaded(through) || !Landing.safeStep(through) || !Footing.clear(step, through)
                    || Traversal.clips(step, through, w.getWidth() * .5, w.getHeight()))
                score -= 2.25;
            if (score <= best) continue;
            for (Companion m : c.app.pets.values()) {
                if (m == c || m.exile == null || !m.exile.band().equals(c.exile.band())
                        || m.wolf.getWorld() != at.getWorld())
                    continue;
                double sq = m.wolf.getLocation().distanceSquared(step);
                if (sq < 2.56) score -= (2.56 - sq) * .6;
            }
            if (score > best) {
                best = score;
                goal = step;
            }
        }
        if (goal == null || !steer(c, at, goal, nav)) return false;
        dx = (goal.getX() - at.getX()) / 2.55;
        dz = (goal.getZ() - at.getZ()) / 2.55;
        next = now + 5;
        return true;
    }

    private static boolean safe(Companion c, Location from, Location end) {
        return from.distanceSquared(end) <= 8.41 && Traversal.loaded(end) && !ShoreApproach.water(end)
                && c.motion.safeCombatPath(from, end) && Traversal.walk(c, from, end, true) != null;
    }

    void carry(Companion c, long now) {
        if (sent + 1 != now || goal == null || goal.getWorld() != c.wolf.getWorld() || c.wolf.getTarget() != null
                || c.escape != null || c.motion.airborne() || c.wolf.isInWater() || !c.wolf.isOnGround()
                || c.wolf.getFireTicks() > 0 || c.restricted || c.paused || !c.free())
            return;
        Location a = c.wolf.getLocation();
        if (a.distanceSquared(goal) > .08 && safe(c, a, goal)) Precision.steer(c.wolf, goal, Pace.WALK);
    }

    private boolean steer(Companion c, Location from, Location end, Pathfinder nav) {
        if (!safe(c, from, end) || !Precision.steer(c.wolf, end, Pace.WALK)) return false;
        sent = c.app.time;
        if (nav.hasPath()) nav.stopPathfinding();
        return true;
    }
}
