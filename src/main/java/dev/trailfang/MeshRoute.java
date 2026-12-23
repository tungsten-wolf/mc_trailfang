package dev.trailfang;

import java.util.List;
import org.bukkit.Location;
import org.bukkit.entity.Wolf;

/**
 * Experimental: walks one wolf along a route on the hitbox mesh.
 *
 * Vanilla navigation heads for the middle of blocks, so a route between hitboxes cannot be
 * handed to it. The wolf is steered here instead, with the same movement control and jumps
 * that navigation uses. Whenever there is no route, or the wolf gets stuck on one, this
 * steps aside for a while and the ordinary pathfinding takes over.
 */
final class MeshRoute {
    /** Against a player, only the way up to this distance is walked here. */
    static final double APPROACH = 7.0;
    private static final double NEAR = 1.0;
    private static final double FAR = 40.0;
    private static final int MOST_VISITS = 6000;
    private static final double REACHED = 0.2;
    /** A route is looked for again after this long, or once the target has moved on. */
    private static final int KEEP = 40;
    private static final int STUCK = 16;
    private static final int PAUSE = 30;

    private HitboxMesh.Search search;
    private List<HitboxMesh.Mark> marks = List.of();
    private int next;
    private Location goal;
    private long plannedAt;
    private long askedAt = -99;
    private long issuedAt = -99;
    private long drivenAt = -99;
    private long pausedUntil;
    private double speed;
    private Location anchor;
    private long movedAt;

    /** Whether the wolf has been steered along the mesh just now. */
    boolean steering(long now) {
        return now >= this.drivenAt && now - this.drivenAt <= 2;
    }

    /** Called by the goal that wants the wolf to go there. False leaves the way to others. */
    boolean move(Companion c, Location from, Location end, double speed) {
        long now = c.app.time;
        if (!allowed(c, from, end) || now < this.pausedUntil) {
            this.stop();
            return false;
        }

        double distance = Math.sqrt(OwnerIntent.horizontalSquared(from, end));
        // A step down is a short fall too. Until the wolf lands, it keeps its heading.
        boolean midway = this.leaping() || !c.wolf.isOnGround() && this.steering(now);
        if (!midway && (distance < NEAR || distance > FAR || !c.wolf.isOnGround())) {
            this.stop();
            return false;
        }

        if (now - this.askedAt > 5) {
            this.marks = List.of();
            this.search = null;
            this.anchor = null;
        }
        this.askedAt = now;

        if (this.anchor == null || this.anchor.getWorld() != from.getWorld() || this.anchor.distanceSquared(from) > 0.16) {
            this.anchor = from.clone();
            this.movedAt = now;
        } else if (now - this.movedAt > STUCK && !this.marks.isEmpty()) {
            // The ground may not be what the mesh says, as commands change blocks without an event.
            c.app.meshes.doubt(from.getWorld(), now);
            return this.pause(now);
        }

        if (!midway && !this.plan(c, from, end, distance, now)) {
            return this.pause(now);
        }

        if (this.marks.isEmpty()) {
            return false;
        }

        this.speed = speed;
        if (!this.drive(c, now)) {
            return false;
        }

        this.issuedAt = now;
        return true;
    }

    /** A goal runs on every other tick, but the movement control needs its input on each. */
    void carry(Companion c, long now) {
        if (this.marks.isEmpty() || this.drivenAt == now || now - this.issuedAt > 1) {
            return;
        }
        if (allowed(c, c.wolf.getLocation(), this.goal) && !c.wolf.getPathfinder().hasPath()) {
            this.drive(c, now);
        }
    }

    /** Vanilla hops whenever a block holds any collision box. On the mesh, only a leap needs one. */
    boolean walking(Companion c) {
        return this.steering(c.app.time) && !this.marks.isEmpty() && !this.leaping();
    }

    private boolean leaping() {
        return this.next < this.marks.size() && this.marks.get(this.next).leap();
    }

    private void stop() {
        this.marks = List.of();
        this.search = null;
    }

    private boolean pause(long now) {
        this.stop();
        this.pausedUntil = now + PAUSE;
        return false;
    }

    private static boolean allowed(Companion c, Location from, Location end) {
        Wolf w = c.wolf;
        return c.app.cfg != null && c.app.cfg.initialized && c.app.cfg.hitboxMesh
            && end != null && from.getWorld() == end.getWorld()
            && Precision.controlled(w)
            && w.getWidth() <= HitboxMesh.HALF * 2 && w.getHeight() <= HitboxMesh.HEIGHT + 0.001
            && c.free() && !c.restricted && !c.transferring && !c.emergencyRescue && !c.diving.active && !c.motion.airborne()
            && c.escape == null && c.kite == null
            && !w.isInWater() && !w.isInLava() && w.getFireTicks() <= 0
            && !w.isLeashed() && !w.isInsideVehicle() && !w.isSitting();
    }

    /** Keeps the route up to date. False when there is no way. */
    private boolean plan(Companion c, Location from, Location end, double distance, long now) {
        HitboxMesh mesh = c.app.meshes.of(from.getWorld(), now);
        double moved = this.goal == null || this.goal.getWorld() != end.getWorld() ? Double.MAX_VALUE : Math.sqrt(this.goal.distanceSquared(end));
        boolean valid = !this.marks.isEmpty() && this.next < this.marks.size() && mesh.walk(point(from), this.marks.get(this.next).at());
        if (valid && this.search == null && now - this.plannedAt < KEEP && moved < Math.max(0.5, distance * 0.1)) {
            return true;
        }

        if (this.search == null || !valid && now - this.plannedAt > 5) {
            // Most of the time the way is open and needs no search.
            if (distance < 20 && mesh.walk(point(from), point(end))) {
                this.marks = List.of(new HitboxMesh.Mark(point(end)));
                this.next = 0;
                this.goal = end.clone();
                this.plannedAt = now;
                this.search = null;
                return true;
            }
            this.search = mesh.new Search(point(from), point(end), MOST_VISITS);
            this.goal = end.clone();
            this.plannedAt = now;
        }

        if (c.app.meshes.run(this.search)) {
            List<HitboxMesh.Mark> found = this.search.route();
            this.search = null;
            if (found.isEmpty()) return false;
            this.marks = found;
            this.next = 0;
        } else if (!valid) {
            this.marks = List.of();
        }

        return true;
    }

    private boolean drive(Companion c, long now) {
        Wolf w = c.wolf;
        Location here = w.getLocation();
        HitboxMesh.Point at = point(here);
        HitboxMesh mesh = c.app.meshes.of(here.getWorld(), now);
        Location aim = null;
        while (aim == null) {
            if (this.next >= this.marks.size()) {
                this.marks = List.of();
                return false;
            }
            HitboxMesh.Mark mark = this.marks.get(this.next);
            HitboxMesh.Point to = mark.at();
            if (mark.leap()) {
                double past = (at.x() - to.x()) * mark.nx() + (at.z() - to.z()) * mark.nz();
                // Speed can carry it over the place it was to land on. The next plan starts from there.
                if (w.isOnGround() && past > -0.1 && (Math.abs(at.y() - to.y()) < 0.3 || past > 0.3)) {
                    this.next++;
                } else {
                    aim = new Location(here.getWorld(), to.x() + mark.nx() * 0.45, to.y(), to.z() + mark.nz() * 0.45);
                }
                continue;
            }
            HitboxMesh.Mark after = this.next + 1 < this.marks.size() ? this.marks.get(this.next + 1) : null;
            double left = at.flat(to);
            if (left < REACHED || after != null && (after.leap() ? left < 0.4 : mesh.walk(at, after.at()))) {
                this.next++;
            } else {
                aim = new Location(here.getWorld(), to.x(), to.y(), to.z());
            }
        }

        if (!Precision.steer(w, aim, this.speed)) {
            return false;
        }
        if (w.getPathfinder().hasPath()) w.getPathfinder().stopPathfinding();
        Pack.state(c).precision.fine.clearGuide();
        this.drivenAt = now;
        return true;
    }

    private static HitboxMesh.Point point(Location at) {
        return new HitboxMesh.Point(at.getX(), at.getY(), at.getZ());
    }
}
