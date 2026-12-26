package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

/**
 * Going through a door together. Whoever stands behind a door meets wolves that trickle in one at a time, and has each
 * of them to itself. So the first ones wait in front of it for those that are close behind, and then all of them go
 * through right after one another. A door is any opening one or two blocks wide with room on both sides of it, with or
 * without a leaf. A passage is not: LaneWatch and NarrowLane know what to do there.
 *
 * The wait is short, and there is none for the owner, for a wolf that already fights on the other side, or for an
 * opponent who shoots or comes out.
 */
final class Doorway {
    /** Wolves wait this close to the door, and a pack is together when all of it is this close. */
    private static final double STOP = 3, TOGETHER = 4.4;
    /** Who is further away than this is not waited for. */
    private static final double CLOSE = 14, HIGH = 2.5;
    private static final double AWARE = 24;
    static final int WAIT = 45;
    private static final int GO = 50, REST = 60, APART = 3, LOOK = 4, AHEAD = 7;
    /** Clear of the door on the other side. */
    private static final double THROUGH = 1.9;

    /** The cell in the opening, how far its middle is off, and the way through: 1 or -1 along x or z. */
    record Gap(Location middle, int dx, int dz) {
        /** How far a place lies beyond the door. Negative in front of it. */
        double past(Location at) {
            return (at.getX() - this.middle.getX()) * this.dx + (at.getZ() - this.middle.getZ()) * this.dz;
        }
    }

    private Gap gap;
    private long planned = -100, since, go = -1, rest = -1;
    private final List<UUID> order = new ArrayList<>();

    /** Blocks the way for a wolf at the feet and above, so that it cannot be jumped either. */
    private static boolean wall(Block feet) {
        return shut(feet) && shut(feet.getRelative(0, 1, 0));
    }

    private static boolean shut(Block b) {
        // An open leaf is part of the opening.
        if (b.isPassable() || b.isLiquid() || WorkSpace.doorway(b.getType())) return false;
        for (var box : b.getCollisionShape().getBoundingBoxes()) if (box.getMaxY() > 0.6) return true;
        return false;
    }

    /** Off the middle of this cell by how much the opening is centred, or NaN if there is none across this way. */
    private static double across(Block feet, int dx, int dz) {
        int sx = Math.abs(dz), sz = Math.abs(dx);
        boolean left = wall(feet.getRelative(-sx, 0, -sz)), right = wall(feet.getRelative(sx, 0, sz));
        if (left && right) return 0;
        if (left && wall(feet.getRelative(2 * sx, 0, 2 * sz))) return 0.5;
        if (right && wall(feet.getRelative(-2 * sx, 0, -2 * sz))) return -0.5;
        return Double.NaN;
    }

    /** Whether there is room this way within two blocks. */
    private static boolean opens(Block feet, int dx, int dz) {
        for (int i = 1; i <= 2; i++) {
            Block next = feet.getRelative(dx * i, 0, dz * i);
            if (shut(next)) return false;
            if (Double.isNaN(across(next, dx, dz))) return true;
        }
        return false;
    }

    /** The door in this cell for someone who goes this way, or null. */
    static Gap at(Location cell, int dx, int dz) {
        if (!Traversal.loaded(cell) || !Traversal.loaded(cell.clone().add(3, 0, 3)) || !Traversal.loaded(cell.clone().subtract(3, 0, 3))) return null;
        Block feet = cell.getBlock();
        if (shut(feet) || shut(feet.getRelative(0, 1, 0))) return null;
        double off = across(feet, dx, dz);
        if (Double.isNaN(off) || !opens(feet, dx, dz) || !opens(feet, -dx, -dz)) return null;
        Location middle = feet.getLocation().add(0.5 + off * Math.abs(dz), 0, 0.5 + off * Math.abs(dx));
        middle.setY(cell.getY());
        return new Gap(middle, dx, dz);
    }

    /** The first door on the way of this wolf. */
    private static Gap ahead(Companion c, Location at) {
        Location from = c.wolf.getLocation();
        List<Location> way = new ArrayList<>();
        way.add(from);
        var route = c.wolf.getPathfinder().getCurrentPath();
        if (route != null) {
            List<Location> steps = PathNodes.steps(c, route);
            int next = Math.clamp(route.getNextPointIndex(), 0, steps.size());
            way.addAll(steps.subList(next, Math.min(steps.size(), next + AHEAD)));
        } else {
            double d = Math.max(0.1, from.distance(at));
            for (int i = 1; i <= Math.min(AHEAD, d); i++) way.add(from.clone().add((at.getX() - from.getX()) * i / d, 0, (at.getZ() - from.getZ()) * i / d));
        }
        for (int i = 1; i < way.size(); i++) {
            Location a = way.get(i - 1), b = way.get(i), n = way.get(Math.min(way.size() - 1, i + 1));
            double x = n.getX() - a.getX(), z = n.getZ() - a.getZ();
            Gap found = Math.abs(x) >= Math.abs(z) ? at(b, x < 0 ? -1 : 1, 0) : at(b, 0, z < 0 ? -1 : 1);
            // Only a door between the wolf and the opponent.
            if (found != null && found.past(from) < 0 && found.past(at) > 0) return found;
        }
        return null;
    }

    private static double flat(Location a, Location b) {
        return Math.sqrt(OwnerIntent.horizontalSquared(a, b));
    }

    private void clear() {
        this.gap = null;
        this.go = -1;
        this.order.clear();
    }

    private void open(List<Companion> front, long now) {
        this.go = now;
        front.sort(Comparator.comparingDouble(c -> flat(c.wolf.getLocation(), this.gap.middle)));
        for (Companion c : front) this.order.add(c.wolf.getUniqueId());
    }

    /** Once per tick for all wolves of a household that are after this opponent. */
    void plan(Companion any, Player p, Location at, Drift drift, long clash, long now) {
        if (now == this.planned) return;
        if (now - this.planned > 10) this.clear();
        this.planned = now;
        if (this.gap == null && (now < this.rest || now % LOOK != 0)) return;
        List<Companion> group = new ArrayList<>();
        for (Companion c : any.app.pets.values())
            if (c.ownerId.equals(any.ownerId) && PursuitPolicy.chasing(c, p) && c.canFight() && c.kite == null && !Puddle.deep(c.wolf)
                && c.wolf.getLocation().distanceSquared(at) < AWARE * AWARE) group.add(c);
        if (group.size() < 2 || PursuitPolicy.ranged(p, any) || Concert.threatens(drift, group, at)) {
            this.clear();
            return;
        }
        if (this.gap == null) {
            double least = 99;
            for (Companion c : group) {
                Gap found = ahead(c, at);
                double d = found == null ? 99 : flat(c.wolf.getLocation(), found.middle);
                if (d >= least) continue;
                least = d;
                this.gap = found;
            }
            if (this.gap == null) return;
            this.since = now;
        }
        List<Companion> front = new ArrayList<>();
        boolean together = true, inside = false, met = this.gap.past(at) < 0.6;
        for (Companion c : group) {
            Location from = c.wolf.getLocation();
            double d = flat(from, this.gap.middle);
            if (this.gap.past(from) > 0.3) {
                inside |= flat(from, at) < 7;
                continue;
            }
            if (d > CLOSE || Math.abs(from.getY() - this.gap.middle.getY()) > HIGH) continue;
            front.add(c);
            together &= d <= TOGETHER;
            met |= flat(from, at) < BiteWindow.reach(p) + 0.8;
        }
        if (front.isEmpty() || this.go >= 0 && now - this.go > GO) {
            this.clear();
            this.rest = now + REST;
        } else if (this.go < 0 && (together || inside || met || front.size() < 2 || now - this.since >= WAIT || now - clash < 15)) this.open(front, now);
    }

    boolean move(Companion c, Pack.State s, Player p, Location from, Location at, Pathfinder nav, long now) {
        if (this.gap == null || now - this.planned > 1 || this.gap.past(from) > 0.3 || !c.wolf.isOnGround()) return false;
        double d = flat(from, this.gap.middle);
        if (d > CLOSE || Math.abs(from.getY() - this.gap.middle.getY()) > HIGH) return false;
        int turn = this.order.indexOf(c.wolf.getUniqueId());
        if (this.go < 0 || turn >= 0 && now - this.go < (long) turn * APART) {
            if (d > STOP) return false;
            c.resolve.inFormation(now);
            Pack.hold(s, nav);
            this.take(s);
            c.wolf.lookAt(p, 30, 25);
            return true;
        }
        if (d > TOGETHER + 1 || flat(from, at) < Tactics.meleeReach(c.wolf, p)) return false;
        if (nav.hasPath() && s.goal == null && now < s.doorUntil) {
            this.take(s);
            return true;
        }
        if (!c.app.reservePath()) return false;
        Location to = this.gap.middle.clone().add(this.gap.dx * THROUGH, 0, this.gap.dz * THROUGH);
        var route = nav.findPath(to);
        if (Siege.measure(c, route, to, 3) == null || !nav.moveTo(route, Pace.WALK)) return false;
        c.resolve.inFormation(now);
        s.goal = null;
        s.doorUntil = now + 8;
        this.take(s);
        return true;
    }

    private void take(Pack.State s) {
        s.stride.reset();
        s.controlling = true;
        s.avoiding = s.flank = false;
        s.next = 0;
    }
}
