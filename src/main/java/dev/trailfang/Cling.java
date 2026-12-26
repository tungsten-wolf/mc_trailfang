package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/**
 * Staying on an opponent once a wolf has got to it.
 *
 * A wolf that backs out after its bite has to come in through the weapon all over again.
 * This one keeps so close that the opponent has to look down and turn all the way round to
 * find it, and keeps moving round to the back while its next bite gets ready. It lets go
 * when it is hit without having bitten since, unless others are on the same opponent: then
 * the weapon has several wolves to deal with.
 * Only movement is decided here. Whether and when a wolf bites stays with its goal.
 */
final class Cling {
    /** Two bites are 18 ticks apart. A wolf that has missed the second one no longer has a hold. */
    private static final int HOLD = 34;
    /** A bitten opponent is pushed off this far at most before the wolf is with it again. */
    private static final double LEASH = 4.2;
    /** Others come from this far to help. One that was driven off comes again after a while. */
    private static final double JOIN = 7;
    private static final int FORGET = 40;
    private static final double FAR = 2.4;
    /** From here on the wolf is close enough to go round instead of coming in. */
    private static final double CLOSE = 1.9;
    /** The place behind the opponent, and the way round it, measured from its middle. */
    private static final double BACK = 0.6, ROUND = 0.95;
    /** Angle between two wolves round the back, and between the first and the last. */
    private static final double APART = 1.9, WIDE = 3.8;
    /** From this many radians per tick on nobody gets round it any more. A wolf that has turned back keeps to it. */
    private static final double FAST = 0.16;
    private static final int CUT = 7;
    /** Angle between two steps on the way round. */
    private static final double SWEEP = 1.15;
    /** Ticks in front of the opponent before a wolf lets go, and before it may take hold again. */
    private static final int SEEN = 2, AGAIN = 8;

    private long seen = -100, sent = -100, turned = -100, held = -100, cut = -100, lost = -100;
    private int side, taken, seenFor;
    private long bitten = -9999, hurt = -9999;
    private boolean on;
    private Location goal;
    /** Its place among all that have a hold, as an angle from the back. */
    double place;
    /** Two wolves that one swing must not reach together keep further away from the opponent. */
    private boolean wide;
    /** When this hold began. */
    private long since;

    void reset() {
        this.seen = this.sent = this.turned = this.held = this.cut = this.lost = -100;
        this.side = this.taken = this.seenFor = 0;
        this.place = 0;
        this.wide = false;
        this.on = false;
        this.goal = null;
    }

    /** Whether the wolf has a hold on the opponent. */
    boolean on(long now) {
        return this.on && now - this.seen <= 1;
    }

    /** The same, as of the last look. */
    boolean had() {
        return this.on;
    }

    long since() {
        return this.since;
    }

    void stand(double place, boolean wide) {
        this.place = place;
        this.wide = wide;
    }

    /** Somebody else stays with the opponent. */
    void leave(long now) {
        this.on = false;
        this.held = -100;
        this.lost = now;
    }

    /** The wolf has got past the opponent in some other way. */
    void grab(long now) {
        this.held = now;
        this.on = true;
        this.seen = now;
        this.taken = this.seenFor = 0;
        this.lost = -100;
    }

    static double facing(Location wolf, Location at) {
        double yaw = Math.toRadians(at.getYaw()), x = wolf.getX() - at.getX(), z = wolf.getZ() - at.getZ();
        return (-x * Math.sin(yaw) + z * Math.cos(yaw)) / Math.max(0.05, Math.hypot(x, z));
    }

    /** Hits a wolf takes for its hold. With company the opponent cannot keep after one of them. */
    static int patience(int others) {
        return others <= 0 ? 1 : others == 1 ? 2 : 3;
    }

    /** Once per tick, from the pack census. */
    void observe(Pack.History h, Location from, Location at, boolean able, int others, double ready, long next, long now) {
        this.seen = now;
        if (h.ownBite != this.bitten) this.taken = 0;
        if (h.direct != this.hurt && h.direct >= h.ownBite && now - h.direct <= 3) this.taken++;
        this.bitten = h.ownBite;
        this.hurt = h.direct;
        double d = Math.sqrt(OwnerIntent.horizontalSquared(from, at));
        if (!able || d > LEASH || Math.abs(from.getY() - at.getY()) > 1.3) {
            this.on = false;
            return;
        }
        // Thrown off to where only the weapon reaches, and right in front of it. That is no hold.
        if (d > FAR && facing(from, at) > 0.5 && (d - 1.6) / 0.26 > ready + 1) {
            this.on = false;
            return;
        }
        // Seen, and the weapon comes before the next bite. Now it is time to go.
        this.seenFor = facing(from, at) > 0.5 ? this.seenFor + 1 : 0;
        if (this.seenFor > SEEN && ready < next - now && ready < 7) {
            this.leave(now);
            return;
        }
        // Behind or beside it, or with a fresh bite, there is something to hold on to.
        if (d < CLOSE && facing(from, at) < 0.3 || now - h.ownBite <= 2) this.held = now;
        boolean before = this.on;
        this.on = now - Math.max(this.held, h.ownBite) <= HOLD && now - this.lost > AGAIN && this.taken < patience(others);
        if (!before) this.since = now;
    }

    /** How far round this place is from the back of the opponent. */
    static double round(double x, double z, double fx, double fz) {
        return Math.IEEEremainder(Math.atan2(z, x) - Math.atan2(-fz, -fx), Math.PI * 2);
    }

    /**
     * Several wolves spread round the back, so that an opponent that turns to one has another
     * behind it. They keep the order they are in. Even four of them leave the front free.
     */
    static double place(int index, int count) {
        return count < 2 ? 0 : (index - (count - 1) * 0.5) * Math.min(APART, WIDE / (count - 1));
    }

    /** The same for all of them, as angles from the back. Nobody gets a place with a drop behind it when there is another. */
    static double[] places(int count, double back, Verge verge, boolean wide) {
        double[] places = new double[count];
        for (int i = 0; i < count; i++) {
            places[i] = wide && count > 1 ? i == 0 ? -Berth.SIDE : Berth.SIDE : place(i, count);
            if (!verge.risky(back + places[i], ROUND)) continue;
            double[] taken = new double[i];
            for (int k = 0; k < i; k++) taken[k] = back + places[k];
            double safe = verge.safe(back + places[i], ROUND, taken);
            if (!Double.isNaN(safe)) places[i] = Math.IEEEremainder(safe - back, Math.PI * 2);
        }
        return places;
    }

    /** The next step on the way to a place round the back, never through the body of the opponent. */
    static double[] step(double x, double z, double fx, double fz, double place, int side, double back) {
        double to = Math.atan2(-fz, -fx) + place, bx = back * Math.cos(to), bz = back * Math.sin(to), d = Math.max(0.05, Math.hypot(x, z));
        if (!CloseRange.crosses(x, z, bx - x, bz - z, 0.45)) return new double[] {bx, bz};
        double a = Math.atan2(z, x), left = place - round(x, z, fx, fz);
        if (side > 0 && left < 0) left += Math.PI * 2;
        if (side < 0 && left > 0) left -= Math.PI * 2;
        double turn = a + Math.clamp(left, -SWEEP, SWEEP), r = Math.clamp(d * 0.75, ROUND, 1.6);
        return new double[] {r * Math.cos(turn), r * Math.sin(turn)};
    }

    /**
     * The opponent turns to the wolf and is faster than any way round. Then the wolf goes the
     * other way, close past its face. A hand that is already moving takes a while to stop.
     */
    static boolean cuts(double round, double turn, double ready) {
        double front = Math.IEEEremainder(round - Math.PI, Math.PI * 2), left = Math.abs(front) / Math.abs(turn);
        return Math.abs(turn) > FAST && front * turn > 0 && Math.abs(front) < 1.6 && left < 5 && ready < left + 3;
    }

    private boolean steer(Companion c, Pack.State s, Player p, Location from, Location at, long now) {
        if (!AfterRetreat.onFoot(c, p, from, now, true, false) || Puddle.deep(p) || GuardDuty.webbed(from, c.wolf.getWidth() * 0.5)) return false;
        double yaw = Math.toRadians(at.getYaw()), fx = -Math.sin(yaw), fz = Math.cos(yaw);
        // Where the opponent will be when the wolf arrives.
        double d = Math.sqrt(OwnerIntent.horizontalSquared(from, at)), lead = Math.clamp((d - 0.8) / 0.26, 1, 6);
        Drift drift = Pack.role(p, c.ownerId).drift;
        double px = at.getX() + drift.x * lead, pz = at.getZ() + drift.z * lead;
        double x = from.getX() - px, z = from.getZ() - pz, round = round(x, z, fx, fz);
        // Round the back and not past the face. Right in front of it, no change of mind at every glance.
        int near = this.place > round ? 1 : -1;
        Verge verge = Pack.role(p, c.ownerId).verge;
        if (verge.any() && Math.abs(this.place - round) > 0.4) {
            // Rather the long way round than past a drop.
            double bearing = Math.atan2(z, x), left = this.place - round;
            if (verge.risk(bearing, left, ROUND) > verge.risk(bearing, left - near * Math.PI * 2, ROUND) + 0.5) near = -near;
        }
        if (this.side == 0 || now >= this.cut && near != this.side && (Math.abs(round) < 2.5 || now - this.turned >= 5)) {
            this.side = near;
            this.turned = now;
        }
        if (now >= this.cut && cuts(round, drift.turn, Pack.role(p, c.ownerId).concert.ready(p, now))) {
            this.side = drift.turn > 0 ? -1 : 1;
            this.turned = now;
            this.cut = now + CUT;
        }
        for (int way : new int[] {this.side, -this.side}) {
            double[] step = step(x, z, fx, fz, this.place, way, this.wide ? Berth.ROUND : BACK);
            Location to = new Location(from.getWorld(), px + step[0], from.getY(), pz + step[1]);
            Location stand = way(c, s, p, from, to, now);
            if (stand == null) continue;
            double gap = Math.sqrt(OwnerIntent.horizontalSquared(from, stand));
            if (!Precision.steer(c.wolf, stand, gap < 0.35 ? 0.6 : Pace.WALK)) return false;
            this.goal = stand;
            this.sent = now;
            return true;
        }
        return false;
    }

    /** Ground for one step beside an opponent. */
    static Location way(Companion c, Pack.State s, Player p, Location from, Location to, long now) {
        double x = to.getX() - from.getX(), z = to.getZ() - from.getZ(), length = Math.hypot(x, z);
        if (length < 0.05) return from;
        if (length > 2.8) to = from.clone().add(x * 2.8 / length, 0, z * 2.8 / length);
        Location stand = Traversal.walk(c, from, to, false);
        return stand == null || GuardDuty.webbed(stand, c.wolf.getWidth() * 0.5) || c.hazardAt(stand) || !c.motion.safeCombatPath(from, stand)
            || !Stride.inside(c, p, stand) || !Perch.guardRoom(c, stand) ? null : stand;
    }

    boolean move(Companion c, Pack.State s, Player p, Location from, Location at, Pathfinder nav, long now) {
        return this.on(now) && this.go(c, s, p, from, at, nav, now);
    }

    /**
     * Another wolf has a hold, and the opponent has to deal with that one. Come as well, behind it
     * if possible. A pack of two does better when the second one keeps to its own way round.
     */
    boolean join(Companion c, Pack.State s, Player p, Location from, Location at, Pathfinder nav, int others, long now) {
        if (others <= 0 || Pack.role(p, c.ownerId).count < 3 || Pack.role(p, c.ownerId).full(now) || from.distanceSquared(at) > JOIN * JOIN || Math.abs(from.getY() - at.getY()) > 1.1) return false;
        return (this.taken < patience(others) || now - this.hurt > FORGET) && this.go(c, s, p, from, at, nav, now);
    }

    private boolean go(Companion c, Pack.State s, Player p, Location from, Location at, Pathfinder nav, long now) {
        if (NarrowLane.unsafe(c,from) || !this.steer(c, s, p, from, at, now)) return false;
        Pack.hold(s, nav);
        s.stride.reset();
        s.goal = this.goal;
        s.avoiding = s.flank = false;
        s.next = 0;
        return true;
    }

    /** The server asks a goal for a new order only every other tick. */
    void carry(Companion c, Pack.State s, Player p, long now) {
        if (this.goal == null || now != this.sent + 1 || s.goal != this.goal || !s.controlling || s.avoiding || c.wolf.getPathfinder().hasPath()) return;
        if (this.steer(c, s, p, c.wolf.getLocation(), p.getLocation(), now)) s.goal = this.goal;
    }
}
