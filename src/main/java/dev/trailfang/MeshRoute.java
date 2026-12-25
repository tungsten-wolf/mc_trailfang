package dev.trailfang;

import java.util.List;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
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

    /** Set for the short crossings of Vault. Those need no setting and no distance. */
    private final boolean vault;
    /** Set for a way in over ground that hurts a little. */
    private final boolean bold;
    private HitboxMesh.Search search;
    private Object revision;
    private UUID target;
    private boolean combat;
    private Location lastPosition;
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

    MeshRoute() {
        this(false);
    }

    MeshRoute(boolean vault) {
        this(vault, false);
    }

    MeshRoute(boolean vault, boolean bold) {
        this.vault = vault;
        this.bold = bold;
    }

    private HitboxMeshes meshes(Companion c) {
        return this.bold && WeakGround.fit(c) ? c.app.boldMeshes : c.app.meshes;
    }

    /** Whether the wolf has been steered along the mesh just now. */
    boolean steering(long now) {
        return now >= this.drivenAt && now - this.drivenAt <= 2;
    }

    /** Called by the goal that wants the wolf to go there. False leaves the way to others. */
    boolean move(Companion c, Location from, Location end, double speed, boolean fighting) {
        long now = c.app.time;
        if (!this.enabled(c, fighting)) {
            this.stop();
            return false;
        }
        LivingEntity foe = c.wolf.getTarget();
        if (!this.allowed(c, from, end, foe, fighting)) {
            this.stop();
            return false;
        }
        UUID destination = fighting ? foe.getUniqueId() : c.ownerId;
        if (this.combat != fighting || !destination.equals(this.target)) {
            this.stop();
            this.target = destination;
            this.combat = fighting;
            this.pausedUntil = 0;
        }
        if (now < this.pausedUntil) return false;

        HitboxMesh mesh = this.meshes(c).of(from.getWorld(), now);
        this.adopt(c, mesh);
        if (this.revision != mesh.revision() || now - this.askedAt > 5 || this.displaced(from)) {
            this.stop();
            this.revision = mesh.revision();
        }
        this.askedAt = now;
        this.lastPosition = from.clone();
        double distance = Math.sqrt(OwnerIntent.horizontalSquared(from, end));
        // A step down is a short fall too. Until the wolf lands, it keeps its heading.
        boolean onGround = c.wolf.isOnGround();
        if (onGround && this.goal != null && this.goal.distanceSquared(end) > 2.25) {
            this.marks = List.of();
            this.search = null;
        }
        boolean midway = this.leaping() || !onGround && this.steering(now);
        if (!midway && (distance < NEAR || distance > FAR || !onGround)) {
            this.stop();
            return false;
        }

        if (this.anchor == null || this.anchor.getWorld() != from.getWorld() || this.anchor.distanceSquared(from) > 0.16) {
            this.anchor = from.clone();
            this.movedAt = now;
        } else if (now - this.movedAt > STUCK && !this.marks.isEmpty()) {
            // The ground may not be what the mesh says, as commands change blocks without an event.
            this.meshes(c).doubt(from.getWorld(), now);
            return this.pause(now);
        }

        if (!midway) {
            long start = System.nanoTime();
            // Defer an unfinished search without triggering the no-route cooldown.
            if (!this.meshes(c).available(start)) return false;
            try {
                if (!this.plan(this.meshes(c), mesh, from, end, distance, now, start)) return this.pause(now);
            } finally {
                this.meshes(c).charge(start);
            }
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
        if (this.vault) this.adopt(c, this.meshes(c).of(c.wolf.getWorld(), now));
        if (this.revision != null && (now - this.askedAt > 5 || !this.meshes(c).current(c.wolf.getWorld(), this.revision))) {
            this.stop();
            return;
        }
        if (this.marks.isEmpty() || this.drivenAt == now || now - this.issuedAt > 1) {
            return;
        }
        Location from = c.wolf.getLocation();
        LivingEntity foe = c.wolf.getTarget();
        if (!this.enabled(c, this.combat) || !this.allowed(c, from, this.goal, foe, this.combat)
                || (this.combat ? !this.target.equals(foe.getUniqueId()) : !this.target.equals(c.ownerId))
                || this.combat && this.goal.distanceSquared(foe.getLocation()) > 2.25 && c.wolf.isOnGround()
                || this.displaced(from) || c.wolf.getPathfinder().hasPath()) {
            this.stop();
            return;
        }
        this.drive(c, now);
    }

    /** Vanilla hops whenever a block holds any collision box. On the mesh, only a leap needs one. */
    boolean walking(Companion c) {
        return this.steering(c.app.time) && !this.marks.isEmpty() && !this.leaping()
            && this.enabled(c, this.combat) && this.meshes(c).current(c.wolf.getWorld(), this.revision)
            && this.combat == (c.wolf.getTarget() != null);
    }

    /** Grass that grows somewhere renews the whole mesh. A vault in the air has to land all the same. */
    private void adopt(Companion c, HitboxMesh mesh) {
        if (this.vault && this.revision != null && !this.marks.isEmpty() && !c.wolf.isOnGround()) this.revision = mesh.revision();
    }

    /** Takes over a route that has been looked for and judged already. */
    void begin(Companion c, Location from, Location end, List<HitboxMesh.Mark> marks) {
        this.stop();
        this.marks = marks;
        this.goal = end.clone();
        this.lastPosition = from.clone();
        this.revision = this.meshes(c).of(from.getWorld(), c.app.time).revision();
        this.plannedAt = this.askedAt = c.app.time;
        this.pausedUntil = 0;
        this.combat = true;
        this.target = c.wolf.getTarget().getUniqueId();
    }

    /** Whether the rest of the way has a jump up close to this place. */
    boolean leapsNear(Location at, double near) {
        for (int i = Math.max(1, this.next); i < this.marks.size(); i++) {
            HitboxMesh.Mark mark = this.marks.get(i);
            if (mark.leap() && mark.at().y() > this.marks.get(i - 1).at().y() + HitboxMesh.STEP && mark.at().flat(point(at)) < near) return true;
        }
        return false;
    }

    /** Whether a route is still being looked for. */
    boolean waiting(long now) {
        return now >= this.pausedUntil && (this.search != null || !this.marks.isEmpty());
    }

    private boolean leaping() {
        return this.next < this.marks.size() && this.marks.get(this.next).leap();
    }

    void stop() {
        this.marks = List.of();
        this.search = null;
        this.drivenAt = this.issuedAt = -99;
        this.next = 0;
        this.anchor = this.goal = this.lastPosition = null;
        this.revision = null;
    }

    private boolean displaced(Location from) {
        return this.lastPosition != null && (from.getWorld() != this.lastPosition.getWorld()
            || this.lastPosition.distanceSquared(from) > 9);
    }

    private boolean pause(long now) {
        this.stop();
        this.pausedUntil = now + PAUSE;
        return false;
    }

    private boolean enabled(Companion c, boolean fighting) {
        if (this.vault) return true;
        return c.app.cfg != null && c.app.cfg.initialized
            && (fighting ? c.app.cfg.hitboxMeshCombat : c.app.cfg.hitboxMeshFollow);
    }

    private boolean allowed(Companion c, Location from, Location end, LivingEntity foe, boolean fighting) {
        Wolf w = c.wolf;
        if (fighting) {
            if (foe == null || !foe.isValid() || foe.isDead() || foe.getWorld() != from.getWorld()) return false;
            if (foe instanceof Player player && !this.vault) {
                Pack.State s = Pack.state(c);
                if (from.distanceSquared(player.getLocation()) <= APPROACH * APPROACH
                        || c.reflex.leads(c.app.time) || s.standsBack(c.app.time)
                        || s.controlling && s.avoiding || Pack.role(player, c.ownerId).lane.covers(from, c.app.time)) return false;
            }
        } else if (foe != null || !c.goal.followingOwner() || c.sitHome != null || c.rest.deepOwner) return false;
        return end != null && from.getWorld() == end.getWorld() && c.intercept == null
            && Precision.controlled(w)
            && w.getWidth() <= HitboxMesh.HALF * 2 && w.getHeight() <= HitboxMesh.HEIGHT + 0.001
            && c.free() && !c.restricted && !c.transferring && !c.emergencyRescue && !c.diving.active && !c.motion.airborne()
            && c.escape == null && c.kite == null
            && !w.isInWater() && !w.isInLava() && w.getFireTicks() <= 0
            && !w.isLeashed() && !w.isInsideVehicle() && !w.isSitting();
    }

    /** Keeps the route up to date. False when there is no way. */
    private boolean plan(HitboxMeshes budget, HitboxMesh mesh, Location from, Location end, double distance, long now, long start) {
        double moved = this.goal == null || this.goal.getWorld() != end.getWorld() ? Double.MAX_VALUE : Math.sqrt(this.goal.distanceSquared(end));
        if (moved >= Math.max(0.5, distance * 0.1)) {
            this.search = null;
            this.marks = List.of();
        }
        boolean valid = !this.marks.isEmpty() && this.next < this.marks.size() && mesh.walk(point(from), this.marks.get(this.next).at());
        if (valid && this.search == null && now - this.plannedAt < KEEP) {
            return true;
        }

        if (!valid) this.marks = List.of();
        if (!budget.available(start)) return true;
        if (this.search == null || this.search.start.flat(point(from)) > 1.5
                || Math.abs(this.search.start.y() - from.getY()) > HitboxMesh.STEP) {
            // Most of the time the way is open and needs no search.
            if (distance < 20 && mesh.walk(point(from), point(end))) {
                this.marks = List.of(new HitboxMesh.Mark(point(end)));
                this.next = 0;
                this.goal = end.clone();
                this.plannedAt = now;
                this.search = null;
                return true;
            }
            if (!budget.available(start)) return true;
            this.search = mesh.new Search(point(from), point(end), MOST_VISITS);
            this.goal = end.clone();
            this.plannedAt = now;
        }

        if (budget.run(this.search, start)) {
            List<HitboxMesh.Mark> found = this.search.route();
            double drift = this.search.start.flat(point(from));
            this.search = null;
            if (found.isEmpty() || this.bold && mesh.weak(point(from), found) > WeakGround.WIDEST) return false;
            // Ordinary navigation can move the wolf while a search is queued.
            if (drift > .35 && !mesh.walk(point(from), found.getFirst().at())) {
                this.marks = List.of();
                return true;
            }
            this.marks = found;
            this.next = 0;
        }

        return true;
    }

    private boolean drive(Companion c, long now) {
        long start = System.nanoTime();
        try {
            return this.advance(c, now, start);
        } finally {
            this.meshes(c).charge(start);
        }
    }

    private boolean advance(Companion c, long now, long start) {
        Wolf w = c.wolf;
        Location here = w.getLocation();
        HitboxMesh.Point at = point(here);
        HitboxMesh mesh = this.meshes(c).of(here.getWorld(), now);
        this.adopt(c, mesh);
        if (mesh.revision() != this.revision) {
            this.stop();
            return false;
        }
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
            if (left < REACHED || after != null && (after.leap() ? left < 0.4 : this.meshes(c).available(start) && mesh.walk(at, after.at()))) {
                this.next++;
            } else {
                aim = new Location(here.getWorld(), to.x(), to.y(), to.z());
            }
        }

        if (!mesh.unchanged(at, this.marks.get(this.next))) {
            this.stop();
            return false;
        }
        if (!Precision.steer(w, aim, this.speed)) {
            return false;
        }
        if (w.getPathfinder().hasPath()) w.getPathfinder().stopPathfinding();
        Pack.state(c).precision.fine.clearGuide();
        this.drivenAt = now;
        return true;
    }

    static HitboxMesh.Point point(Location at) {
        return new HitboxMesh.Point(at.getX(), at.getY(), at.getZ());
    }
}
