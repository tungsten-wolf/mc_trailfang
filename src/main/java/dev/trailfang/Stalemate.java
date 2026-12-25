package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/**
 * Both sides only look at each other. Every rule that keeps a wolf back has a good reason for a moment, but on a slope
 * or beside a rock one of them could keep its reason for as long as the opponent stood still, who healed or fetched
 * lava meanwhile.
 *
 * Once nobody has landed a blow for a while, a wolf that has been standing takes the plain way to the opponent. The
 * others who stand as well go in the same moment, so that one sword does not meet them one by one.
 *
 * Not beside an owner. A wolf that stands between its owner and an attacker does its work there, see {@link Ward}, and
 * raids went worse when it left that place to break the silence.
 */
final class Stalemate {
    /** Ticks without a blow between this pack and the opponent, and ticks this wolf has stood by then. */
    static final int QUIET = 50, STOOD = 36;
    /** Others who have stood for this long go along with the first. */
    private static final int ALONG = 10, TOGETHER = 6;
    private static final int RUN = 50, REST = 60, REPATH = 6;
    /** A wolf that stays within this distance is standing, even if it paces. */
    private static final double PACE = 1.5;
    private static final double FAR = 14, HIGH = 6;
    /** An opponent this close to the owner may turn on them at any moment. */
    private static final double WARD = 24;

    private Location mark;
    private long since, seen = -100, until = -1, rest, next;

    void reset() {
        mark = null;
        seen = -100;
        until = -1;
        rest = next = 0;
    }

    static boolean due(long quiet, long stood) {
        return quiet >= QUIET && stood >= STOOD;
    }

    boolean move(Companion c, Pack.State s, Pack.History h, Pack.Role role, Player p, Location here, Location center,
                 Pathfinder nav, double bite, double d, long t) {
        role.clash = Math.max(role.clash, Math.max(h.ownBite, h.direct));
        if (mark == null || t - seen > 8 || mark.getWorld() != here.getWorld() || mark.distanceSquared(here) > PACE * PACE) {
            mark = here.clone();
            since = t;
        }
        seen = t;
        boolean running = t <= until;
        if (d <= bite && c.wolf.hasLineOfSight(p) || running && Math.max(h.ownBite, h.direct) >= until - RUN
                || !fit(c, h, here, center, d, t) || escorts(c, center)) {
            until = -1;
            return false;
        }
        // The path climbs a step with a jump.
        if (!c.wolf.isOnGround() || c.motion.airborne()) return running && nav.hasPath();
        if (running) return go(c, s, p, here, center, nav, bite, t);
        boolean first = due(t - role.clash, t - since);
        if (t < rest || Puddle.deep(c.wolf) || !first && (t - role.sally > TOGETHER || t - since < ALONG)) return false;
        rest = t + REST;
        next = 0;
        if (!go(c, s, p, here, center, nav, bite, t)) return false;
        if (first) role.sally = t;
        until = t + RUN;
        rest = until + REST;
        return true;
    }

    private static boolean escorts(Companion c, Location center) {
        Player owner = c.sitHome == null ? c.owner() : null;
        return owner != null && owner.getWorld() == center.getWorld() && owner.getLocation().distanceSquared(center) < WARD * WARD;
    }

    private static boolean fit(Companion c, Pack.History h, Location here, Location center, double d, long t) {
        var w = c.wolf;
        return d <= FAR && Math.abs(center.getY() - here.getY()) <= HIGH && w.getFireTicks() <= 0
                && (!Puddle.deep(w) || Puddle.at(c, here)) && !c.retreating && !c.returningHome && !c.returningToOwner
                && !h.disengage.beaten(t) && Vitals.of(c).exposure < .77
                && !Puddle.narrow(c, here) && !Puddle.narrow(c, center);
    }

    private boolean go(Companion c, Pack.State s, Player p, Location here, Location center, Pathfinder nav, double bite, long t) {
        if (t < next && nav.hasPath()) return true;
        // No budget in this tick is not a missing way.
        if (!c.app.reservePath()) return nav.hasPath();
        PathResult route = nav.findPath(center);
        Puddle.Way way = route == null ? Puddle.Way.NONE : Puddle.way(c, p, here, route);
        if (way == Puddle.Way.NONE || way == Puddle.Way.WET && Pack.role(p, c.ownerId).wading.high(t) || !arrives(c, route, center, bite) && !(way == Puddle.Way.WET && Puddle.foot(c, here, route, center))
                || !nav.moveTo(route, Pace.WALK)) return false;
        next = t + REPATH;
        s.stride.reset();
        s.precision.fine.clearGuide();
        s.goal = null;
        s.controlling = true;
        s.flank = s.avoiding = false;
        s.next = 0;
        return true;
    }

    /** The last step may be beside the opponent, as long as the teeth reach from there. */
    private static boolean arrives(Companion c, PathResult route, Location center, double bite) {
        Location end = PathNodes.end(c, route);
        return end != null && end.getWorld() == center.getWorld() && end.distance(center) <= Math.min(1.5, bite - .2);
    }
}
