package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/**
 * Standing between the owner and whoever comes for the owner.
 *
 * A bite pushes its victim straight away from the wolf. From behind, the usual place, that
 * is into the arms of the owner. So as long as someone goes for the owner, the pack keeps to
 * the owner's side of it, and every bite costs the attacker the ground it has just made.
 * Only the place is decided here. The push is the game's own.
 */
final class Ward {
    /** From this close to the owner on an attacker is a matter for this. */
    static final double NEAR = 9;
    /** Wolves farther from the attacker than this come up in the usual way. */
    private static final double JOIN = 6;
    private static final double BACK = 0.95;
    /** Angle between two wolves. Three of them still push well away from the owner. */
    private static final double APART = 0.75;
    private static final int GRUDGE = 40;

    /** Pushed less squarely than this (cosine), the attacker keeps too much of its way to the owner. */
    private static final double SQUARE = 0.6;
    /** How long a wolf in a bad place keeps its teeth back. */
    private static final int PATIENCE = 10;
    /** Someone thrown off by a bite moves away, but not of its own will. It is expected back for so long. */
    private static final int RETURN = 25;
    /** Only someone whom a bite really moves (blocks a tick) is worth the wait. Against others every bite counts. */
    private static final double FLUNG = 0.08;
    /** Someone who has not been thrown for so long goes where it wants. */
    private static final int THROWN = 40;
    private static final double ROAM = 16;
    /** Meanwhile the wolves stay this far on the owner's side of it. Right behind it they would run past it as it turns back. */
    private static final double AWAIT = 3;

    private UUID coming;
    private long came = -100, sent = -100, waiting = -100, asked = -100;
    private Location goal;

    void reset() {
        this.sent = this.waiting = this.asked = -100;
        this.goal = null;
        this.coming = null;
    }

    /** How squarely a bite from here sends its victim away from the owner: 1 straight away, -1 straight at the owner. */
    static double push(Location wolf, Location at, Location owner) {
        double x = at.getX() - wolf.getX(), z = at.getZ() - wolf.getZ(), ox = at.getX() - owner.getX(), oz = at.getZ() - owner.getZ();
        double size = Math.hypot(x, z) * Math.hypot(ox, oz);
        return size < 1e-4 ? 1 : (x * ox + z * oz) / size;
    }

    /** A bite is ready. Whether the wolf had better wait for a better angle first. */
    boolean holds(Companion c, Player p, long now) {
        Player owner = c.owner();
        if (owner == null || c.sitHome != null || !p.getUniqueId().equals(this.coming) || now > this.came + RETURN
            || now > Pack.role(p, c.ownerId).flung + THROWN || owner.getWorld() != p.getWorld()) return false;
        Location from = c.wolf.getLocation();
        if (push(from, p.getLocation(), owner.getLocation()) >= SQUARE) return false;
        if (now > this.asked + 3) this.waiting = now;
        this.asked = now;
        return now < this.waiting + PATIENCE;
    }

    /** The place of one wolf among several, as an angle from the line to the owner. */
    static double place(int index, int count) {
        return (index - (count - 1) * 0.5) * APART;
    }

    /** Whether the owner is what the opponent is after: seen by its look, its way or its blows. */
    static boolean after(Location at, Location owner, Drift drift, long sinceHit) {
        double x = owner.getX() - at.getX(), z = owner.getZ() - at.getZ(), d = Math.hypot(x, z);
        if (d > NEAR || Math.abs(owner.getY() - at.getY()) > 2.5) return false;
        if (sinceHit >= 0 && sinceHit <= GRUDGE) return true;
        return d < 0.05 || Cling.facing(owner, at) > 0.8 && drift.x * x + drift.z * z > -0.05 * d;
    }

    private boolean steer(Companion c, Pack.State s, Player p, Location from, Location at, long now) {
        Player owner = c.owner();
        if (owner == null || c.sitHome != null || owner.getWorld() != at.getWorld() || owner.isDead()
            || Campaign.move(owner, now) == Campaign.Move.ADVANCE
            || from.distanceSquared(at) > JOIN * JOIN || Math.abs(from.getY() - at.getY()) > 1.3
            || !AfterRetreat.onFoot(c, p, from, now, true, false) || Puddle.deep(p) || p.isBlocking()
            || GuardDuty.webbed(from, c.wolf.getWidth() * 0.5)) return false;
        Pack.Role role = Pack.role(p, c.ownerId);
        Location home = owner.getLocation();
        double ox = at.getX() - home.getX(), oz = at.getZ() - home.getZ();
        if (now <= role.bitten + 12 && role.drift.x * ox + role.drift.z * oz > FLUNG * Math.hypot(ox, oz)) role.flung = now;
        boolean thrown = false;
        if (after(at, home, role.drift, now - s.enemy(p.getUniqueId()).ownerHit)) {
            this.coming = p.getUniqueId();
            this.came = now;
        } else if (!p.getUniqueId().equals(this.coming) || now > this.came + RETURN || now > role.flung + THROWN
            || OwnerIntent.horizontalSquared(at, home) > ROAM * ROAM) return false;
        else thrown = true;
        double d = Math.sqrt(OwnerIntent.horizontalSquared(from, at)), lead = thrown ? 0 : Math.clamp((d - 0.8) / 0.26, 1, 6);
        double px = at.getX() + role.drift.x * lead, pz = at.getZ() + role.drift.z * lead;
        double hx = home.getX() - px, hz = home.getZ() - pz, far = Math.hypot(hx, hz);
        // Right on top of the owner there is no side to stand on.
        if (far < 0.4) return false;
        double x = from.getX() - px, z = from.getZ() - pz, line = Math.atan2(hz, hx);
        // The wolves keep the order in which they stand.
        double mine = Math.IEEEremainder(Math.atan2(z, x) - line, Math.PI * 2);
        int index = 0, count = 1;
        for (Pack.Role.Member m : role.positions) {
            if (m.id().equals(c.wolf.getUniqueId()) || m.at().distanceSquared(at) > JOIN * JOIN) continue;
            count++;
            double other = Math.IEEEremainder(Math.atan2(m.at().getZ() - pz, m.at().getX() - px) - line, Math.PI * 2);
            if (other < mine || other == mine && m.id().compareTo(c.wolf.getUniqueId()) < 0) index++;
        }
        double place = place(index, count);
        // Cling.step counts from the back, so the line to the owner serves as the back.
        double[] step = Cling.step(x, z, -hx / far, -hz / far, place, mine > place ? -1 : 1, thrown ? AWAIT : BACK);
        Location to = new Location(from.getWorld(), px + step[0], from.getY(), pz + step[1]);
        Location stand = Cling.way(c, s, p, from, to, now);
        if (stand == null) return false;
        double gap = Math.sqrt(OwnerIntent.horizontalSquared(from, stand));
        if (!Precision.steer(c.wolf, stand, gap < 0.35 ? 0.6 : Pace.WALK)) return false;
        this.goal = stand;
        this.sent = now;
        return true;
    }

    boolean move(Companion c, Pack.State s, Player p, Location from, Location at, Pathfinder nav, long now) {
        if (NarrowLane.unsafe(from) || NarrowLane.unsafe(at) || BridgeApproach.narrow(from, at) || !this.steer(c, s, p, from, at, now)) return false;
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
