package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import java.util.List;
import java.util.function.Predicate;
import org.bukkit.Location;
import org.bukkit.util.Vector;

/**
 * The whole way to a distant target instead of a point on the straight line.
 *
 * The ordinary search comes first. When it does not arrive or leads past drops and
 * lava, a terrain map shared by the pack is made and then followed in stretches.
 * Until it is ready, one wide search every 5 ticks for all wolves may look for a long
 * way round. A target that stays out of reach is approached in short legs, as before.
 */
final class FarRoute {
    /** Within this distance Pursuit.waypoint aims at the target itself. */
    private static final double NEAR = 14.0;
    /** A wide route is followed for this long while the target stays about where it was. */
    private static final int KEEP = 20;
    /** The last way found stays a guide for close steering for this long. */
    private static final int GUIDE = 60;
    /** Less than half a block in this time means that the wolf hangs on something. */
    private static final int JAMMED = 10;
    private static final double AHEAD = 1.6;
    /** Cosine of the angle from which a way counts as leading aside. */
    private static final double ASIDE = 0.7;
    private static final double STRAIGHT = 0.95;
    private static final int RETRY = 20;
    private static final int MAX_RETRY = 160;
    /** How far along the shared map one search goes. Shorter ones follow it more closely. */
    private static final int[] STRETCHES = {12, 7, 4};
    /** Closer than this the ordinary search sees all there is. */
    private static final int SHORT = 6;
    private static final int LOOK = 10;

    /** A deferred search is not a failed route. Keep the current movement until the next tick. */
    record Leg(PathResult path, boolean partial, boolean deferred) {
        private static final Leg DEFERRED = new Leg(null, false, true);

        Leg(PathResult path, boolean partial) {
            this(path, partial, false);
        }
    }

    /** Remember only the next attempt, never the large map or a previously validated path. */
    private record Retry(Location from, Location end, Location root, int stretch, long time) {
        boolean matches(Location start, Location target, long now) {
            return now >= time && now - time <= 8 && start.getWorld() == from.getWorld()
                && target.getWorld() == end.getWorld() && start.getBlockX() == from.getBlockX()
                && start.getBlockY() == from.getBlockY() && start.getBlockZ() == from.getBlockZ()
                && end.distanceSquared(target) < 1;
        }
    }

    private Retry retry;
    private Location goal;
    private long plannedAt;
    private List<Location> way = List.of();
    private Location wayEnd;
    private long wayAt;
    private boolean aside;
    private Location spot;
    private long spotAt;
    private Location missed;
    private long retryAt;
    private int misses;
    private long lookedAt = -LOOK;

    /** True while the wolf should simply go on along the wide route it has. */
    boolean keep(Pathfinder nav, Location from, Location end, long now, boolean stalled) {
        if (this.goal == null) {
            return false;
        }

        boolean valid = !stalled
            && nav.hasPath()
            && now >= this.plannedAt
            && now - this.plannedAt < KEEP
            && this.goal.getWorld() == end.getWorld()
            && from.distanceSquared(end) > 64.0
            && this.goal.distanceSquared(end) <= 9.0;
        if (!valid) {
            this.goal = null;
        }

        return valid;
    }

    /** The tracking goal has reserved the first search. Charge every subsequent lookup here. */
    Leg find(Companion c, Pathfinder nav, Location from, Location end, Predicate<PathResult> usable) {
        this.goal = null;
        Retry pending = this.retry;
        this.retry = null;
        if (!Routes.chasing(c) || from.getWorld() != end.getWorld()) {
            return this.legs(c, nav, from, end);
        }

        double distance = Math.sqrt(OwnerIntent.horizontalSquared(from, end));
        boolean waiting = this.waiting(end, c.app.time);
        if (distance > NavRange.maxBlocks(c)) {
            return this.legs(c, nav, from, end);
        }

        boolean resume = pending != null && pending.matches(from, end, c.app.time);
        TerrainMaps.Way shared = mapped(c) ? c.app.terrain.route(from, end, c.app.time) : null;
        if (shared != null && shared.steps().size() > SHORT) {
            int first = resume && pending.root == shared.map().root ? pending.stretch : 0;
            Leg leg = this.along(c, nav, from, end, usable, shared, first);
            if (leg != null) return leg;
            // The shared route used the initial reservation even when all its stretches failed.
            if (!c.app.reservePath()) return Leg.DEFERRED;
        }

        // A wide search failed here a moment ago. The map may still find a way.
        if (distance > NEAR && (waiting || resume && pending.root == null)) {
            if (mapped(c)) {
                c.app.terrain.ask(from, end, c.app.time);
            }

            return this.legs(c, nav, from, end);
        }

        PathResult path = Routes.pick(nav, end, c);
        if (arrives(path) && usable.test(path)) {
            this.misses = 0;
            this.inspect(c, path, from, end);
            this.remember(c, path, end);
            return new Leg(path, false);
        }

        if (mapped(c)) {
            c.app.terrain.ask(from, end, c.app.time);
        }

        if (!waiting && NavRange.wide(c) && Traversal.loaded(end) && c.app.reserveWidePath()) {
            PathResult wide = NavRange.findWide(c, end);
            if (arrives(wide) && usable.test(wide)) {
                this.misses = 0;
                this.remember(c, wide, end);
                this.goal = end.clone();
                this.plannedAt = c.app.time;
                return new Leg(wide, false);
            }

            this.miss(end, c.app.time);
        }

        if (distance <= NEAR) return new Leg(path, false);
        if (c.app.reservePath()) return this.legs(c, nav, from, end);
        this.retry = new Retry(from.clone(), end.clone(), null, 0, c.app.time);
        return Leg.DEFERRED;
    }

    private void miss(Location end, long now) {
        this.missed = end.clone();
        this.retryAt = now + Math.min(MAX_RETRY, RETRY << Math.min(this.misses++, 3));
    }

    /**
     * Looks again with a higher limit when a path stops short of a near place.
     * Beside water the search looks at every wet cell too and reaches its limit
     * within a few blocks, even on a straight way. That is no proof that the way
     * is closed.
     */
    PathResult insist(Companion c, PathResult path, Location end) {
        if (path != null && path.canReachFinalPoint()
            || !NavRange.wide(c)
            || !Traversal.loaded(end)
            || this.waiting(end, c.app.time)
            || !c.app.reserveWidePath()) {
            return path;
        }

        PathResult wide = NavRange.findWide(c, end);
        if (wide != null && wide.canReachFinalPoint()) {
            this.misses = 0;
            return wide;
        }

        this.miss(end, c.app.time);
        return path;
    }

    private static boolean mapped(Companion c) {
        return c.app.terrain != null && c.app.cfg != null && c.app.cfg.packTerrainMap && NavRange.wide(c);
    }

    /** The next stretch along the shared map, or null when there is none to follow. */
    private Leg along(Companion c, Pathfinder nav, Location from, Location end, Predicate<PathResult> usable,
                      TerrainMaps.Way shared, int first) {
        List<Location> steps = shared.steps();
        PathResult best = null;
        int least = Integer.MAX_VALUE;
        boolean spent = false;
        for (int n = first; n <= STRETCHES.length; n++) {
            // Vanilla may cut a corner over a pit. Then go up to the corner first.
            if (n == STRETCHES.length && best != null) break;
            int last = n < STRETCHES.length ? Math.min(STRETCHES[n], steps.size() - 1) : straight(steps);
            if (spent && duplicate(steps, n, last)) continue;
            if (spent && !c.app.reservePath()) {
                if (best != null) break;
                this.retry = new Retry(from.clone(), end.clone(), shared.map().root, n, c.app.time);
                return Leg.DEFERRED;
            }
            spent = true;

            PathResult path = NavRange.find(c, nav, steps.get(last));
            if (arrives(path) && usable.test(path)) {
                List<Location> walked = PathNodes.steps(c, path);
                int more = shared.map().risks(walked, 0, walked.size()) - shared.map().risks(steps, 0, last + 1);
                if (more < least) {
                    least = more;
                    best = path;
                }

                // One place beside a drop is no danger, and vanilla cuts corners a little differently.
                if (more <= 1) {
                    break;
                }
            }
        }

        if (best == null) {
            c.app.terrain.refuse(end, c.app.time);
            return null;
        }

        this.misses = 0;
        this.remember(c, steps, end);
        this.goal = end.clone();
        this.plannedAt = c.app.time;
        return new Leg(best, true);
    }

    private static boolean duplicate(List<Location> steps, int n, int last) {
        for (int i = 0; i < n; i++) {
            if (Math.min(STRETCHES[i], steps.size() - 1) == last) return true;
        }
        return false;
    }

    /** The last place before the first turn. */
    private static int straight(List<Location> steps) {
        Vector way = steps.get(1).toVector().subtract(steps.get(0).toVector());
        int last = 1;
        while (last + 1 < steps.size() && last < STRETCHES[0]
            && steps.get(last + 1).toVector().subtract(steps.get(last).toVector()).equals(way)) {
            last++;
        }

        return last;
    }

    /** A way that arrives may still run along a cliff or take a long turn. Then the map is worth its cost. */
    private void inspect(Companion c, PathResult path, Location from, Location end) {
        if (!mapped(c) || c.app.time >= this.lookedAt && c.app.time - this.lookedAt < LOOK) {
            return;
        }

        this.lookedAt = c.app.time;
        List<Location> steps = PathNodes.steps(c, path);
        if (steps.size() > SHORT && (steps.size() > from.distance(end) * 1.4 + 6 || TerrainMap.dangerous(steps))) {
            c.app.terrain.ask(from, end, c.app.time);
        }
    }

    private void remember(Companion c, PathResult path, Location end) {
        this.remember(c, PathNodes.steps(c, path), end);
    }

    private void remember(Companion c, List<Location> steps, Location end) {
        this.way = steps;
        this.wayEnd = end.clone();
        this.wayAt = c.app.time;
    }

    /**
     * Where to head for right now. Close steering around posts and corners used
     * to aim at the target itself and pulled the wolf back into the dead end it
     * was just leaving. While the way there turns aside, it follows the way.
     */
    Location heading(Location from, Location end, long now) {
        if (this.wayEnd == null
            || now < this.wayAt
            || now - this.wayAt > GUIDE
            || this.wayEnd.getWorld() != end.getWorld()
            || from.getWorld() != end.getWorld()
            || this.wayEnd.distanceSquared(end) > 9.0) {
            return end;
        }

        int nearest = -1;
        double least = 4.0;
        for (int i = 0; i < this.way.size(); i++) {
            double gap = this.way.get(i).distanceSquared(from);
            if (gap < least) {
                least = gap;
                nearest = i;
            }
        }

        if (nearest < 0) {
            return end;
        }

        for (int i = nearest + 1; i < this.way.size(); i++) {
            Location ahead = this.way.get(i);
            if (ahead.distanceSquared(from) >= AHEAD * AHEAD) {
                Vector there = ahead.toVector().subtract(from.toVector()).setY(0);
                Vector straight = end.toVector().subtract(from.toVector()).setY(0);
                // Once aside, only a way straight at the target ends it: the wolf has
                // to be past the corner, not just facing the far side of the wall.
                double limit = this.aside ? STRAIGHT : ASIDE;
                this.aside = there.dot(straight) < limit * there.length() * straight.length();
                return this.aside ? ahead.clone() : end;
            }
        }

        return end;
    }

    /** True while the way leads aside and the wolf gets on along it, so nothing else needs to steer. */
    boolean leads(Pathfinder nav, Location from, Location heading, Location end, long now) {
        if (heading == end || !nav.hasPath()) {
            this.spot = null;
            return false;
        }

        if (this.spot == null || this.spot.getWorld() != from.getWorld() || this.spot.distanceSquared(from) > 0.25) {
            this.spot = from.clone();
            this.spotAt = now;
        }

        return now - this.spotAt < JAMMED;
    }

    private Leg legs(Companion c, Pathfinder nav, Location from, Location end) {
        Location step = Pursuit.waypoint(from, end);
        return new Leg(Routes.pick(nav, step == null ? end : step, c), step != null && step != end);
    }

    /** A new search is worth it once the target has moved away from where it was out of reach. */
    private boolean waiting(Location end, long now) {
        return this.missed != null
            && now < this.retryAt
            && this.retryAt - now <= MAX_RETRY
            && this.missed.getWorld() == end.getWorld()
            && this.missed.distanceSquared(end) < 25.0;
    }

    private static boolean arrives(PathResult path) {
        return path != null && path.getFinalPoint() != null && path.canReachFinalPoint();
    }
}
