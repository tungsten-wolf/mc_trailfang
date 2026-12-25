package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/**
 * An answer to an opponent that suddenly runs at a wolf.
 *
 * Out of reach is not out of danger: a sprint covers a block in less than four ticks, and it is
 * faster than any wolf. Running away only puts the blow off. So the wolf gives ground at first,
 * and then turns and slips past the shoulder of the opponent. Someone at full speed with the
 * eyes on a wolf that runs away needs a while to follow that, and by then it is behind.
 */
final class Juke {
    /** Blocks per tick towards the wolf. Walking is slower than this. */
    private static final double DASH = 0.225;
    /** The line of the run passes the wolf this close. */
    private static final double MISS = 1.4;
    private static final double FAR = 8;
    /** Someone who runs at the owner from this far is stopped, not dodged. */
    private static final double GUARD = 24;
    /** Distance at which the wolf turns, and how far to the side it passes. */
    private static final double TURN = 4.9, WIDE = 1.8;
    /** Ticks of running away before it turns at the latest. */
    private static final int AWAY = 12;
    private static final int CUT = 18, REST = 10, LONGEST = 40;

    private long sent = -100, since, until;
    private int side;
    private boolean cutting;
    private Location goal;

    void reset() {
        this.sent = -100;
        this.until = 0;
        this.side = 0;
        this.cutting = false;
        this.goal = null;
    }

    private boolean active(long now) {
        return this.side != 0 && now - this.sent <= 4;
    }

    /** Whether the opponent runs at this place, with a weapon that will be ready when it gets there. */
    static boolean dashes(double x, double z, double vx, double vz, double ready, double reach) {
        double d = Math.hypot(x, z), v = Math.hypot(vx, vz);
        if (d < 0.1 || v < DASH) return false;
        double closing = (vx * x + vz * z) / d;
        return closing > DASH * 0.93 && Math.abs(vx * z - vz * x) / v < MISS && ready <= Math.max(0, d - reach) / closing + 4;
    }

    /** Whether the run leads to this place. A wolf that steps out of the way would let the opponent through. */
    private static boolean leadsTo(Location home, Location at, Drift drift) {
        if (home == null || home.getWorld() != at.getWorld()) return false;
        double x = home.getX() - at.getX(), z = home.getZ() - at.getZ(), d = Math.hypot(x, z);
        return d < GUARD && drift.vx * x + drift.vz * z > 0.7 * d * Math.hypot(drift.vx, drift.vz);
    }

    private boolean steer(Companion c, Pack.State s, Player p, Location from, Location at, long now) {
        if (!AfterRetreat.onFoot(c, p, from, now, true, false) || Puddle.deep(p)) return false;
        Pack.Role role = Pack.role(p, c.ownerId);
        Drift drift = role.drift;
        double x = from.getX() - at.getX(), z = from.getZ() - at.getZ(), d = Math.max(0.05, Math.hypot(x, z)), v = Math.max(0.05, Math.hypot(drift.vx, drift.vz));
        double fx = v < 0.1 ? x / d : drift.vx / v, fz = v < 0.1 ? z / d : drift.vz / v;
        boolean dash = dashes(x, z, drift.vx, drift.vz, role.concert.ready(p, now), BiteWindow.reach(p));
        if (!this.active(now)) {
            if (!dash || now < this.until || d < 2.6 || d > FAR || Math.abs(from.getY() - at.getY()) > 1.1) return false;
            Player owner = c.owner();
            if (owner != null && leadsTo(owner.getLocation(), at, drift)) return false;
            this.since = now;
            this.cutting = false;
            // Past the shoulder on which it already is, or where the opponent has to turn back for it.
            double off = fx * z - fz * x;
            this.side = Math.abs(off) > 0.3 ? off > 0 ? 1 : -1 : Math.abs(drift.turn) > 0.03 ? drift.turn > 0 ? -1 : 1 : (c.wolf.getEntityId() + now & 1) == 0 ? 1 : -1;
        }
        double along = x * fx + z * fz;
        if (this.cutting && along < 0.35) {
            // Level with it. From here it is a matter of holding on.
            s.cling.grab(now);
            this.side = 0;
            return false;
        }
        if (now - this.since > (this.cutting ? CUT : LONGEST) || !this.cutting && !dash && now - this.since > 3) {
            this.side = 0;
            this.until = now + REST;
            return false;
        }
        // On a wall top there is no way past. Giving ground until the run is over is all there is.
        boolean narrow = NarrowLane.unsafe(c,from);
        if (!this.cutting) {
            if (narrow || d > TURN && now - this.since < AWAY) {
                Location stand = Cling.way(c, s, p, from, from.clone().add(x / d * 1.6, 0, z / d * 1.6), now);
                if (stand != null && OwnerIntent.horizontalSquared(from, stand) > 0.5) return this.go(c, stand, now);
            }
            if (narrow) return false;
            this.cutting = true;
            this.since = now;
        }
        for (int way : new int[] {this.side, -this.side}) {
            double lead = Math.clamp((d - 1) / 0.45, 0, 6), wide = d > 2 ? WIDE : 1.1;
            Location to = new Location(from.getWorld(), at.getX() + drift.vx * lead - fz * way * wide, from.getY(), at.getZ() + drift.vz * lead + fx * way * wide);
            Location stand = Cling.way(c, s, p, from, to, now);
            if (stand == null) continue;
            this.side = way;
            return this.go(c, stand, now);
        }
        this.side = 0;
        this.until = now + REST;
        return false;
    }

    private boolean go(Companion c, Location stand, long now) {
        if (!Precision.steer(c.wolf, stand, Pace.WALK)) return false;
        this.goal = stand;
        this.sent = now;
        return true;
    }

    boolean move(Companion c, Pack.State s, Player p, Location from, Location at, Pathfinder nav, long now) {
        if (!Concert.blade(p) || !this.steer(c, s, p, from, at, now)) return false;
        Pack.hold(s, nav);
        s.stride.reset();
        s.goal = this.goal;
        s.avoiding = s.flank = false;
        s.next = 0;
        return true;
    }

    /** The server asks a goal for a new order only every other tick. */
    void carry(Companion c, Pack.State s, Player p, long now) {
        if (this.goal == null || now != this.sent + 1 || s.goal != this.goal || !s.controlling || c.wolf.getPathfinder().hasPath()) return;
        if (this.steer(c, s, p, c.wolf.getLocation(), p.getLocation(), now)) s.goal = this.goal;
    }
}
