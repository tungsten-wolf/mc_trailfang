package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import com.destroystokyo.paper.event.entity.EntityPathfindEvent;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.util.Vector;

/**
 * Where a calm wolf stands around its owner: not higher than the owner, not in front of their eyes while they dig or build,
 * and a few steps away from a {@link BuildSite}.
 *
 * It only ever asks for one short walk. A wolf that finds nowhere better stays where it is and tries again later.
 */
final class Station implements Listener {
    private static final Map<Companion, Station> all = new WeakHashMap<>();
    private static final Map<Player, Level> levels = new WeakHashMap<>();
    /** More than this above the owner counts as higher. A slab does not. */
    static final double HIGHER = 0.6;
    /** The cone the owner looks through while digging or building, and a little more for the place to go. */
    private static final double VIEW = Math.cos(Math.toRadians(40));
    private static final double ASIDE = Math.cos(Math.toRadians(55));
    private static final double SIGHT = 6.5;
    private static final double[] RINGS = {2.3, 3.2, 4.1}, WIDE = {5.2, 6.5, 8, 9.5, 11.5};
    private static final int WALK = 60, AGAIN = 30, GIVE_UP = 100;

    /** How long the owner has been at this height. */
    private record Level(double y, long since) {}

    private final TrailFang app;
    private Location spot;
    private long until;
    private long next;
    private int side = 1;
    private long around;
    private long noWayRound = Long.MIN_VALUE;

    Station(TrailFang app) {
        this.app = app;
    }

    /** Before anything else decides where a wolf rests this tick. */
    static void release(Companion c) {
        Station s = all.get(c);
        if (s != null && s.spot != null) {
            if (c.rest.spot == s.spot) c.rest.spot = null;
            else if (c.rest.spot != null) s.spot = null;
        }
    }

    static boolean inView(Vector look, Vector toWolf, double cone) {
        double d = toWolf.length();
        return d < SIGHT && d > 0.01 && look.dot(toWolf) > cone * d;
    }

    private static boolean inView(Location eye, Location at, double cone) {
        // Any part of the body will do. The nose and the back are about half a block high.
        return inView(eye.getDirection(), at.toVector().setY(at.getY() + 0.45).subtract(eye.toVector()), cone);
    }

    /** Whether a wolf there would stand where an owner at work is looking. */
    static boolean ahead(Location eye, Location at) {
        return inView(eye, at, ASIDE);
    }

    static void check(Player owner, List<Companion> pack, long now) {
        Location at = owner.getLocation(), eye = owner.getEyeLocation();
        Level level = levels.get(owner);
        if (level == null || Math.abs(level.y - at.getY()) > 0.3) levels.put(owner, level = new Level(at.getY(), now));
        boolean working = WorkSpace.handsOn(owner, now);
        BuildSite site = BuildSite.of(owner, now);
        boolean off = owner.isInWater() || owner.isFlying() || owner.isGliding() || owner.isInsideVehicle() || owner.isClimbing();
        // Someone who digs or builds is about to change the ground around them.
        boolean settled = !working && now - level.since >= 20 && owner.isOnGround() && pack.getFirst().app.activeShaft(owner) == null;
        for (Companion c : pack) {
            Station s = all.computeIfAbsent(c, k -> new Station(c.app));
            Location here = c.wolf.getLocation();
            if (off || !WorkSpace.available(c, now) || here.getWorld() != at.getWorld() || here.distanceSquared(at) > (site == null ? 81 : 225)) {
                s.spot = null;
                continue;
            }
            if (s.spot != null) {
                boolean good = s.fits(s.spot, at, eye, working, site);
                if (good && now < s.until && here.distanceSquared(s.spot) > 0.3) {
                    c.rest.spot = s.spot;
                    continue;
                }
                s.next = now + (now < s.until ? AGAIN : GIVE_UP);
                s.spot = null;
            }
            if (now < s.next || (now + c.wolf.getEntityId()) % 4 != 0) continue;
            boolean seen = working && inView(eye, here, VIEW) && owner.hasLineOfSight(c.wolf);
            boolean high = settled && !c.goal.followingOwner() && here.getY() - at.getY() > HIGHER && c.wolf.isOnGround();
            boolean close = site != null && !c.goal.followingOwner() && c.wolf.isOnGround() && site.crowded(here, at);
            if (!seen && !high && !close) continue;
            s.next = now + AGAIN;
            s.spot = s.choose(c, pack, here, at, eye, working, site);
            if (s.spot != null) {
                s.until = now + (site == null ? WALK : 2 * WALK);
                c.rest.spot = s.spot;
            }
        }
    }

    private boolean fits(Location to, Location owner, Location eye, boolean working, BuildSite site) {
        double gap = to.distanceSquared(owner);
        return to.getWorld() == owner.getWorld() && gap > 2.2 && gap < (site == null ? 30 : 200) && (site == null || !site.crowded(to, owner)) && to.getY() - owner.getY() <= HIGHER
            && (!working || !inView(eye, to, ASIDE)) && Landing.platform(to);
    }

    private Location choose(Companion c, List<Companion> pack, Location here, Location owner, Location eye, boolean working, BuildSite site) {
        Location best = null;
        double least = Double.POSITIVE_INFINITY;
        double face = Math.toRadians(eye.getYaw() + 90);
        int around = site == null ? 12 : 20;
        for (double ring : site == null ? RINGS : WIDE) {
            for (int i = 0; i < around; i++) {
                double turn = (i + (c.wolf.getEntityId() % 4) * 0.25) * Math.PI * 2 / around;
                Location cell = owner.clone().add(ring * Math.cos(turn), 0, ring * Math.sin(turn)).toBlockLocation().add(0.5, 0, 0.5);
                for (int dy = 0; dy >= (site == null ? -2 : -5); dy--) {
                    Location to = cell.clone().add(0, dy, 0);
                    if (!this.fits(to, owner, eye, working, site)) continue;
                    double cost = here.distance(to) - 0.6 * dy;
                    // Behind the owner the next few blocks will not be in the way either.
                    if (working) cost += 1.2 * Math.max(-.5, Math.cos(turn - face));
                    for (Companion other : pack) {
                        if (other != c && other.wolf.getWorld() == to.getWorld()
                            && (other.wolf.getLocation().distanceSquared(to) < 1.2 || other.rest.spot != null && other.rest.spot.getWorld() == to.getWorld() && other.rest.spot.distanceSquared(to) < 1.2)) cost += 6;
                    }
                    if (cost < least && Pack.safe(c, to) && !Manners.poor(to) && !Landing.touchesSculk(to) && !c.wolf.collidesAt(to)) {
                        best = to;
                        least = cost;
                    }
                    break;
                }
            }
        }
        if (best == null || !this.app.reservePath()) return null;
        PathResult path = c.wolf.getPathfinder().findPath(best);
        return path != null && path.canReachFinalPoint() && path.getPoints().size() < (site == null ? 16 : 36) ? best : null;
    }

    // ---- on the way

    static double highest(List<Location> steps, int start) {
        double y = Double.NEGATIVE_INFINITY;
        for (int i = Math.max(0, start); i < steps.size(); i++) y = Math.max(y, steps.get(i).getY());
        return y;
    }

    /**
     * A way to the owner that climbs over something neither of them stands on, exchanged for the first half of one that
     * goes round it. Null when there is none worth it.
     */
    static PathResult around(Companion c, Pathfinder nav, PathResult path, Location from, Location end) {
        if (path == null || !path.canReachFinalPoint()) return null;
        List<Location> steps = PathNodes.steps(c, path);
        double limit = Math.max(from.getY(), end.getY()) + HIGHER;
        if (highest(steps, path.getNextPointIndex()) <= limit) return null;
        int first = -1, last = -1;
        for (int i = 0; i < steps.size(); i++) {
            if (steps.get(i).getY() <= limit) continue;
            if (first < 0) first = i;
            last = i;
        }
        Station s = all.computeIfAbsent(c, k -> new Station(c.app));
        Vector way = end.toVector().subtract(from.toVector()).setY(0);
        // The searches are shared with every other wolf. One hill is not asked about over and over.
        if (way.lengthSquared() < 4 || c.app.time < s.noWayRound) return null;
        way.normalize();
        s.noWayRound = c.app.time + 40;
        Location middle = steps.get((first + last) / 2);
        if (c.app.time - s.around > 60) s.side = (c.wolf.getEntityId() & 1) == 0 ? 1 : -1;
        for (int turn : new int[] {s.side, -s.side}) {
            for (int wide : new int[] {4, 8}) {
                Location cell = middle.clone().add(-way.getZ() * turn * wide, 0, way.getX() * turn * wide).toBlockLocation().add(0.5, 0, 0.5);
                cell.setY(Math.floor(limit - HIGHER));
                Location to = Landing.platform(cell) ? cell : Landing.platform(cell.clone().subtract(0, 1, 0)) ? cell.clone().subtract(0, 1, 0) : null;
                if (to == null) continue;
                if (!c.app.reservePath()) return null;
                PathResult other = nav.findPath(to);
                if (other == null || !other.canReachFinalPoint()) continue;
                List<Location> round = PathNodes.steps(c, other);
                if (highest(round, 0) > limit || round.size() > (first + last) / 2 + 2 * wide + 4) continue;
                s.side = turn;
                s.around = c.app.time;
                s.noWayRound = Long.MIN_VALUE;
                return other;
            }
        }
        return null;
    }

    /** A stroll may end on level ground on the other side of a hill. Look ahead
     * before the vanilla move control can request a jump on the next node. */
    static void checkStroll(Companion c) {
        if (c.goal == null || c.goal.busy() || c.sitHome != null || c.rest.spot != null
                || c.wolf.getTarget() != null || !c.wolf.isTicking()) return;
        Pathfinder nav = c.wolf.getPathfinder();
        if (!nav.hasPath() || !Decision.optional(c, c.app.time)) return;
        Player owner = c.owner();
        if (owner == null || !owner.isOnGround() || owner.isInWater() || owner.isInsideVehicle()
                || owner.isFlying() || owner.isGliding()) return;
        PathResult path = nav.getCurrentPath();
        if (path==null) return;
        var steps=path.getPoints();
        int next=path.getNextPointIndex();
        if (climb(c.wolf.getY(),owner.getY(),highest(steps,next))) {
            nav.stopPathfinding();
            return;
        }
        if (c.app.cfg.routeSearch && next>=0 && next<steps.size()) {
            Location here=c.wolf.getLocation();
            // A spread event can turn the next point into a bad choice after the path was made.
            for (int i=next; i<steps.size() && i<=next+1; i++) if (Heat.exposed(here,steps.get(i))) {
                nav.stopPathfinding();
                break;
            }
        }
    }

    /** Leave carpet and thin snow alone. A wolf already above the owner can still come down. */
    static boolean climb(double wolfY, double ownerY, double stepY) {
        return stepY > Math.max(wolfY, ownerY) + .13;
    }

    // A two-block step down is painless but can strand a resting wolf
    // below both its owner and the only trail back up.
    static final double STROLL_DROP = 1.25;

    static boolean stranded(double here, double owner, double ledge) {
        return ledge + STROLL_DROP < Math.min(here, owner);
    }

    // Vanilla can pick a route back off the bank the moment a crowded
    // wolf has stopped following. Keep free strolls on dry land around
    // a dry owner. A swim order, rescue or a new task always wins.
    static boolean dryRest(Companion c, Player owner, Location at) {
        return dryRest(c, owner, at, 0.0);
    }

    static boolean tooLow(Companion c, Location at, double landing) {
        if (landing + STROLL_DROP >= at.getY()) return false;
        Player p = c.owner();
        // A turn toward the supporting face may take a short step away
        // from the owner first. Leave room to complete that step.
        return p != null && stranded(at.getY(), p.getY(), landing) && dryRest(c, p, at, 1.0);
    }

    private static boolean dryRest(Companion c, Player owner, Location at, double margin) {
        if (owner == null || owner.getWorld() != at.getWorld() || owner.isInWater() || owner.isInLava()
                || owner.isGliding() || owner.isFlying() || owner.isInsideVehicle()
                || c.goal == null || c.goal.busy() || c.goal.followingOwner()
                || !c.app.cfg.enhancedFollowPathfinding || !Decision.optional(c, c.app.time)
                || c.motion.needsRescue || c.sidestep.leads(c.app.time) || c.trek.active()) return false;
        Location home = owner.getLocation();
        // A stroll can start a couple of blocks from the owner and
        // reach the river just before the normal follow range.
        double range = Math.clamp(c.app.cfg.followDistance, 6.0, 10.0) + margin;
        return home.distanceSquared(at) < range * range
            && EdgeStop.support(home, owner.getWidth() * .5 - 1e-6, home.getY()) >= home.getY() - .0625;
    }

    private static boolean strays(Player owner, Location to, long now) {
        BuildSite site = BuildSite.of(owner, now);
        return site != null && site.crowded(to, owner.getLocation());
    }

    /** Vanilla strolls. A calm wolf does not pick a rock above its owner, nor the place the owner is looking at. */
    @EventHandler(ignoreCancelled = true)
    public void stroll(EntityPathfindEvent e) {
        if (!(e.getEntity() instanceof Wolf w) || e.getTargetEntity() != null) return;
        Companion c = this.app.pet(w);
        if (c == null || c.goal == null || c.goal.busy() || c.rest.spot != null || w.getTarget() != null || c.sitHome != null) return;
        Player owner = c.owner();
        Location to = e.getLoc();
        if (owner == null || owner.getWorld() != to.getWorld() || !Decision.optional(c, this.app.time)) return;
        if (climb(w.getY(), owner.getY(), to.getY()) || this.app.cfg.routeSearch && Heat.exposed(w.getLocation(),to)
            || ShoreApproach.water(to) && dryRest(c, owner, w.getLocation())
            || to.getY() + STROLL_DROP < w.getY() && tooLow(c, w.getLocation(), to.getY())
            || Manners.corner(to.toBlockLocation().add(.5,0,.5))
            || strays(owner, to, this.app.time) || Offer.holds(c, this.app.time)
            || WorkSpace.handsOn(owner, this.app.time) && inView(owner.getEyeLocation(), to, ASIDE)) e.setCancelled(true);
    }
}
