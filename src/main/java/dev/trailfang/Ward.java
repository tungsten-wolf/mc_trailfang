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
    /** Check for a companion about to bite before giving up the owner's side. */
    static final double PRESSURE = 5.5;
    private static final int HANDOFF = 3;
    /** The last quarter-second of one's own cooldown. Stay just inside normal reach. */
    private static final int STEP_IN = 5;
    private static final double FRONT = 1.6;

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
    /** Move along the likely approach during the bite cooldown. Allow about a walking or
     * sprinting player's stride per tick, never more than a few blocks in total. */
    private static final double STRIDE = .24, LIMIT = 3.5;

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

    /** Another escort in this fight, and whether it can soon bite from the owner's side. */
    enum Support { NONE, NEARBY, COVERED }

    // The census is shared, but a companion may already have sat down, switched
    // targets, spent its bite, or been knocked out of reach since the last plan.
    static Support support(Companion c, Pack.Role role, Player p, Location at, Location home, long now) {
        if (role.positions.size() < 2 || role.checked < 0 || now < role.checked || now - role.checked > 2
                || !c.wolf.hasLineOfSight(p))
            return Support.NONE;
        Support answer = Support.NONE;
        for (Pack.Role.Member m : role.positions) {
            if (m.id().equals(c.wolf.getUniqueId()) || m.at().getWorld() != at.getWorld()
                    || m.at().distanceSquared(at) > JOIN * JOIN) continue;
            Companion mate = c.app.pets.get(m.id());
            if (mate == null || mate.sitHome != null || !c.ownerId.equals(mate.ownerId)
                    || !c.ownerId.equals(mate.wolf.getOwnerUniqueId())) continue;
            Location there = mate.wolf.getLocation();
            if (there.getWorld() != at.getWorld() || there.distanceSquared(at) > JOIN * JOIN
                    || Math.abs(there.getY() - at.getY()) > 1.3
                    || !AfterRetreat.onFoot(mate, p, there, now, true, false)
                    || !PvpManeuvers.attack(mate, p) || !mate.wolf.hasLineOfSight(p)
                    || GuardDuty.webbed(there, mate.wolf.getWidth() * .5)) continue;
            answer = Support.NEARBY;
            if (mate.nextAttack <= now + HANDOFF && Tactics.touches(mate.wolf, p) && push(there, at, home) >= SQUARE)
                return Support.COVERED;
        }
        return answer;
    }

    /** Step closer on a verified route if companions are near but nobody else has the front.
     * This only changes the meeting point. Reach and bite timing are checked as usual. */
    static double meet(double distance, long remaining, Support support) {
        return support == Support.NEARBY && remaining <= STEP_IN ? Math.min(distance, FRONT) : distance;
    }

    /** A returning raider can turn a rear bite into a speed boost. Yield only
     * to a guard on the same post that can meet it from the other direction.
     * No attack is transferred or scheduled. Every wolf checks contact itself. */
    private boolean frontTurn(Companion c, Player p, Player owner, long now) {
        if (!c.app.cfg.wardCooperation || !c.app.cfg.squads || !c.app.cfg.concert || owner.isDead() || p.isBlocking()
                || p.getHealth() + p.getAbsorptionAmount() <= 4 || !c.wolf.hasLineOfSight(p))
            return false;
        Pack.Role role = Pack.role(p, c.ownerId);
        Location home = owner.getLocation(), at = p.getLocation();
        if (role.count < 3 || home.distanceSquared(at) > NEAR * NEAR || !Rotation.approaching(role, home, at)
                || push(c.wolf.getLocation(), at, home) > -.27)
            return false;
        if (now > this.asked + 3) this.waiting = now;
        this.asked = now;
        if (now - this.waiting >= 6) return false;
        for (Companion m : Squad.of(c).members) {
            if (m == c || m.sitHome == null || m.wolf.getTarget() != p || !m.canFight() || !m.free()
                    || m.nextAttack > now + 4 || m.escape != null || m.wolf.getWorld() != at.getWorld())
                continue;
            Location there = m.wolf.getLocation();
            if (there.distanceSquared(at) > 13 || push(there, at, home) < SQUARE || !m.wolf.hasLineOfSight(p))
                continue;
            if (Tactics.touches(m.wolf, p)
                    || (Math.abs(there.getY() - at.getY()) < .82
                            && there.distanceSquared(at) < (m.wolf.isInWater() ? 6.25 : 11.56)))
                return true;
        }
        return false;
    }

    /** A bite is ready. Whether the wolf had better wait for a better angle first. */
    boolean holds(Companion c, Player p, long now) {
        Player owner = c.owner();
        if (!c.app.cfg.ward || owner == null || owner.getWorld() != p.getWorld()) return false;
        if (c.sitHome != null) return frontTurn(c, p, owner, now);
        if (!p.getUniqueId().equals(this.coming) || now > this.came + RETURN) return false;
        Pack.Role role = Pack.role(p, c.ownerId);
        if (now > role.flung + THROWN) return false;
        Location from = c.wolf.getLocation(), at = p.getLocation(), home = owner.getLocation();
        double angle = push(from, at, home);
        if (angle >= SQUARE) return false;
        if (now > this.asked + 3) this.waiting = now;
        this.asked = now;
        if (now >= this.waiting + PATIENCE) return false;
        // If nobody can make a square bite, take a side bite before the
        // attacker gets past the whole pack. Keep waiting directly behind it.
        if (c.app.cfg.wardCooperation && role.positions.size() >= 2 && angle >= 0
                && OwnerIntent.horizontalSquared(at, home) < PRESSURE * PRESSURE
                && !p.isBlocking() && !Puddle.deep(p) && !owner.isDead()
                && Campaign.move(owner, now) != Campaign.Move.ADVANCE
                && AfterRetreat.onFoot(c, p, from, now, true, false)
                && support(c, role, p, at, home, now) == Support.NEARBY) return false;
        return true;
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

    /** How far from the attacker to meet it. Never follow a prediction through the attacker. */
    static double intercept(Location at, Location home, Location ahead, boolean thrown, long remaining) {
        if (ahead == null || !thrown && remaining <= 0) return 0;
        double x = ahead.getX() - at.getX(), z = ahead.getZ() - at.getZ(), gap = Math.hypot(x, z);
        if (gap < 1 || x * (home.getX() - at.getX()) + z * (home.getZ() - at.getZ()) <= 0) return 0;
        return Math.min(gap, thrown ? AWAIT : Math.min(LIMIT, BACK + STRIDE * remaining));
    }

    /** A lone escort cannot leave the next turn to a companion. In a pack,
     * a ready wolf stays square to the real owner while the others look ahead. */
    static boolean lookAhead(int present, long remaining) {
        return present <= 1 || remaining > STEP_IN;
    }

    private boolean steer(Companion c, Pack.State s, Player p, Location from, Location at, long now) {
        Player owner = c.owner();
        if (owner == null || c.sitHome != null || owner.getWorld() != at.getWorld() || owner.isDead()) return false;
        Campaign.Move intent = Campaign.move(owner, now);
        double range = from.distanceSquared(at);
        boolean ordinary = intent != Campaign.Move.ADVANCE && range <= JOIN * JOIN;
        boolean reactions = c.app.cfg.wardShieldRelease || c.app.cfg.wardRush;
        if ((!ordinary && !reactions) || range > WardTurn.JOIN * WardTurn.JOIN
            || Math.abs(from.getY() - at.getY()) > 1.3 || !AfterRetreat.onFoot(c, p, from, now, true, false)
            || Puddle.deep(p) || p.isBlocking()
            || GuardDuty.webbed(from, c.wolf.getWidth() * 0.5)) return false;
        Pack.Role role = Pack.role(p, c.ownerId);
        Location home = owner.getLocation();
        // Do not abandon the front just because both players step towards one another.
        // A real order to attack still takes precedence over these short reactions.
        Pack.History history = s.enemy(p.getUniqueId());
        boolean guard = reactions && now - history.order >= Campaign.ORDER
                && role.wardTurn.guard(c, owner, p, home, at, now);
        if (!guard && !ordinary) return false;
        double ox = at.getX() - home.getX(), oz = at.getZ() - home.getZ();
        if (now <= role.bitten + 12 && role.drift.x * ox + role.drift.z * oz > FLUNG * Math.hypot(ox, oz)) role.flung = now;
        boolean thrown = false;
        if (guard || after(at, home, role.drift, now - history.ownerHit)) {
            this.coming = p.getUniqueId();
            this.came = now;
        } else if (!p.getUniqueId().equals(this.coming) || now > this.came + RETURN || now > role.flung + THROWN
            || OwnerIntent.horizontalSquared(at, home) > ROAM * ROAM) return false;
        else thrown = true;
        // Keep the whole screen while the owner uses an item. At other times
        // a wolf behind the attacker can keep pressing if the front is covered.
        long remaining = c.nextAttack - now;
        boolean rear = c.app.cfg.wardIntent && !thrown && role.positions.size() >= 2 && now > role.bitten + HANDOFF
                && intent == Campaign.Move.SCREEN
                && OwnerIntent.horizontalSquared(at, home) < PRESSURE * PRESSURE
                && push(from, at, home) < .1 && !owner.hasActiveItem();
        Support help = Support.NONE;
        if (rear) {
            if (!c.app.cfg.wardCooperation) return false;
            help = support(c, role, p, at, home, now);
            if (help == Support.COVERED) return false;
        }
        // Stay on the owner's side without spending or holding a bite here.
        Location stand = null;
        if (guard) {
            double d = Math.sqrt(OwnerIntent.horizontalSquared(from, at));
            // A long lead on a closing opponent leaves the waiting pack short when it brakes.
            double lead = WardTurn.lead(d);
            double px = at.getX() + role.wardTurn.vx * lead, pz = at.getZ() + role.wardTurn.vz * lead;
            Location ahead = c.app.cfg.wardPrediction
                    ? role.ownerLead.predict(c, owner, home, now, lookAhead(role.positions.size(), remaining)) : null;
            double distance = WardTurn.distance(remaining, ox*ox + oz*oz > WardTurn.ROOM * WardTurn.ROOM);
            Location goal = position(c, role, from, at, ahead == null ? home : ahead, px, pz, distance, false);
            if (goal != null) stand = Cling.way(c, s, p, from, goal, now);
        }
        // If the interception was unsafe, only fall back to the old screen inside
        // its own range and intent gate.
        if (stand == null && !ordinary) return false;
        if (stand == null && c.app.cfg.wardPrediction) {
            Location ahead = role.ownerLead.predict(c, owner, home, now, thrown || now < c.nextAttack);
            double distance = intercept(at, home, ahead, thrown, remaining);
            // Do not run a second line-of-sight check or crowd a stationary owner.
            if (c.app.cfg.wardCooperation && distance > FRONT && remaining <= STEP_IN
                    && OwnerIntent.horizontalSquared(at, home) < PRESSURE * PRESSURE) {
                if (!rear) help = support(c, role, p, at, home, now);
                distance = meet(distance, remaining, help);
            }
            if (distance > 0) {
                Location goal = position(c, role, from, at, ahead, at.getX(), at.getZ(), distance, true);
                if (goal != null) stand = Cling.way(c, s, p, from, goal, now);
            }
        }
        if (stand == null) {
            double d = Math.sqrt(OwnerIntent.horizontalSquared(from, at)), lead = thrown ? 0 : Math.clamp((d - 0.8) / 0.26, 1, 6);
            double px = at.getX() + role.drift.x * lead, pz = at.getZ() + role.drift.z * lead;
            double distance = thrown ? AWAIT : BACK;
            Location goal = position(c, role, from, at, home, px, pz, distance, false);
            if (goal != null) stand = Cling.way(c, s, p, from, goal, now);
        }
        if (stand == null) return false;
        double gap = Math.sqrt(OwnerIntent.horizontalSquared(from, stand));
        if (!Precision.steer(c.wolf, stand, gap < 0.35 ? 0.6 : Pace.WALK)) return false;
        this.goal = stand;
        this.sent = now;
        return true;
    }

    private static Location position(Companion c, Pack.Role role, Location from, Location at,
                                     Location home, double px, double pz, double distance, boolean moving) {
        double hx = home.getX() - px, hz = home.getZ() - pz, far = Math.hypot(hx, hz);
        // Right on top of the owner there is no side to stand on.
        if (far < 0.4) return null;
        double x = from.getX() - px, z = from.getZ() - pz, line = Math.atan2(hz, hx);
        // The wolves keep the order in which they stand.
        double mine = Math.IEEEremainder(Math.atan2(z, x) - line, Math.PI * 2);
        int index = 0, count = 1;
        for (Pack.Role.Member m : role.positions) {
            if (m.id().equals(c.wolf.getUniqueId()) || m.at().getWorld() != at.getWorld()
                    || m.at().distanceSquared(at) > JOIN * JOIN) continue;
            count++;
            double other = Math.IEEEremainder(Math.atan2(m.at().getZ() - pz, m.at().getX() - px) - line, Math.PI * 2);
            if (other < mine || other == mine && m.id().compareTo(c.wolf.getUniqueId()) < 0) index++;
        }
        double place = place(index, count);
        // At the longer intercept distance a fixed angle would leave wide gaps between wolves.
        if (moving) place *= Math.min(1, 1.2 / distance);
        // Cling.step counts from the back, so the line to the owner serves as the back.
        double[] step = Cling.step(x, z, -hx / far, -hz / far, place, mine > place ? -1 : 1, distance);
        return new Location(from.getWorld(), px + step[0], from.getY(), pz + step[1]);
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
        if (!c.app.cfg.ward || this.goal == null || now != this.sent + 1 || s.goal != this.goal || !s.controlling || s.avoiding || c.wolf.getPathfinder().hasPath()) return;
        Location from = c.wolf.getLocation(), at = p.getLocation();
        if ((c.app.cfg.wardShieldRelease || c.app.cfg.wardRush)
                && (NarrowLane.unsafe(from) || NarrowLane.unsafe(at) || BridgeApproach.narrow(from, at))) return;
        if (this.steer(c, s, p, from, at, now)) s.goal = this.goal;
    }
}
