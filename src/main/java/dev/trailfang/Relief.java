package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import java.util.List;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/**
 * Going in for a packmate that takes hit after hit and cannot answer.
 *
 * A wolf looks for good ground before it goes in, and waits outside a narrow entrance, a
 * corner or a field of holes that the opponent watches. While someone else is being beaten
 * in there, the opponent watches nothing: this is when the others have to come, over
 * ground that they would otherwise stay away from. Lava, deep drops and cobwebs still stop
 * them, for a wolf that is stuck itself helps nobody.
 */
final class Relief {
    /** Two hits without an answer count as being beaten, for this long after the last one. */
    static final int KEEP = 40;
    /** A helper that has taken this many hits on the way lets others try. */
    private static final int MOST = 3;
    private static final int REST = 50, AGAIN = 8;

    /** Finds the way over rims, posts and ground that hurts a little. */
    private final MeshRoute route = new MeshRoute(true, true);
    private long next, tired, sent = -100;
    private UUID victim;
    private int hits;
    private long hurt;
    private Location goal;

    void reset() {
        this.route.stop();
        this.next = this.tired = this.hurt = 0;
        this.sent = -100;
        this.victim = null;
        this.goal = null;
        this.hits = 0;
    }

    boolean walking(Companion c) {
        return this.route.walking(c);
    }

    /** This jump has a checked landing. */
    boolean leaping(Companion c) {
        return this.route.steering(c.app.time) && !this.route.walking(c);
    }

    static boolean beaten(Pack.History h, long now) {
        return h.chain >= 2 && h.ownBite < h.direct && now - h.direct <= KEEP;
    }

    boolean move(Companion c, Pack.State s, Pack.Role role, Player p, Location from, Location at, Pathfinder nav, double bite, long now) {
        if (role.victim == null || now - role.beaten > KEEP || role.victim.equals(c.wolf.getUniqueId()) || now < this.tired) return false;
        Pack.History h = s.enemy(p.getUniqueId());
        if (!role.victim.equals(this.victim)) {
            this.victim = role.victim;
            this.hits = 0;
            this.next = 0;
        }
        if (h.ownBite >= this.hurt) this.hits = 0;
        if (h.direct > this.hurt && now - h.direct <= 3) {
            this.hurt = h.direct;
            if (++this.hits >= MOST) {
                this.tired = now + REST;
                return false;
            }
        }
        if (this.leaping(c) && !c.wolf.isOnGround() && this.follow(c, s, from, at, nav, now)) return true;
        if (!AfterRetreat.onFoot(c, p, from, now, true, false) || Puddle.deep(p) || GuardDuty.webbed(from, c.wolf.getWidth() * 0.5)) return false;
        double d = Math.sqrt(OwnerIntent.horizontalSquared(from, at));
        if (from.distanceSquared(at) <= bite * bite) {
            // The goal has had its chance to bite by now. Do not stand in front of the opponent.
            return false;
        }
        if (d < 5 && Math.abs(from.getY() - at.getY()) < 1.1) {
            double stop = 0.75 / d;
            Location to = new Location(from.getWorld(), at.getX() + (from.getX() - at.getX()) * stop, from.getY(), at.getZ() + (from.getZ() - at.getZ()) * stop);
            Location stand = Cling.way(c, s, p, from, to, now);
            if (stand != null && (d < 3 || Cling.way(c, s, p, stand, to, now) != null) && Precision.steer(c.wolf, stand, Pace.WALK)) {
                this.claim(s, nav, stand, now);
                return true;
            }
        }
        if (this.follow(c, s, from, at, nav, now)) return true;
        if (nav.hasPath() && this.goal != null && s.goal == this.goal && now - this.sent <= 3 && this.goal.distanceSquared(at) < 2.25 && now < this.next) {
            s.controlling = true;
            this.sent = now;
            return true;
        }
        if (now < this.next || !c.app.reservePath()) return false;
        this.next = now + AGAIN;
        Pathfinder.PathResult path = NavRange.find(c, nav, at);
        if (!usable(c, p, path, at) || !nav.moveTo(path, Pace.WALK)) return false;
        this.goal = at.clone();
        this.sent = now;
        s.stride.reset();
        s.goal = this.goal;
        s.controlling = true;
        s.avoiding = s.flank = false;
        s.next = 0;
        s.failed = 0;
        return true;
    }

    private boolean follow(Companion c, Pack.State s, Location from, Location at, Pathfinder nav, long now) {
        if (!this.route.move(c, from, at, Pace.WALK, true)) return false;
        this.claim(s, nav, null, now);
        if (WeakGround.fit(c)) s.daring = now;
        return true;
    }

    private void claim(Pack.State s, Pathfinder nav, Location to, long now) {
        Pack.hold(s, nav);
        s.stride.reset();
        s.goal = this.goal = to;
        s.avoiding = s.flank = false;
        s.next = 0;
        this.sent = now;
    }

    /** The next tick has no goal of its own. */
    void carry(Companion c, Pack.State s, Player p, long now) {
        if (now - this.sent <= 4) this.route.carry(c, now);
        if (this.goal == null || now != this.sent + 1 || s.goal != this.goal || !s.controlling || c.wolf.getPathfinder().hasPath() || !c.wolf.isOnGround()) return;
        Precision.steer(c.wolf, this.goal, Pace.WALK);
    }

    /** Traps that have been seen before, narrow places and an opponent on guard are no reason to stay out now. */
    private static boolean usable(Companion c, Player p, Pathfinder.PathResult path, Location at) {
        if (path == null) return false;
        Location end = PathNodes.end(c, path);
        if (end == null || OwnerIntent.horizontalSquared(end, at) > 2.9 || Math.abs(end.getY() - at.getY()) > 1.2) return false;
        List<Location> points = PathNodes.steps(c, path);
        Location last = c.wolf.getLocation();
        for (int i = Math.max(0, path.getNextPointIndex()); i < points.size(); i++) {
            Location q = points.get(i);
            if (q.distanceSquared(last) < 0.04) continue;
            if (!Traversal.edge(last, q, c) || !Traversal.step(q, c) || !c.motion.safeCombatPath(last, q) || last.getY() - q.getY() > 3.05
                || !Stride.inside(c, p, q) || !Bank.land(last, q)) return false;
            last = q;
        }
        return true;
    }
}
