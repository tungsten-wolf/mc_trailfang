package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/**
 * A pack that attacks together instead of one after the other.
 *
 * One wolf that walks into the opponent's view alone takes a hit for nearly every bite.
 * So the pack first spreads out evenly around the opponent, just out of its reach: however
 * it turns, someone is always out of its view. A wolf only leaves the circle when it can
 * bite before the opponent can turn to it or raise the weapon again. How many go at once,
 * from which sides, whether one of them only pretends, and how long the pack then waits
 * keep changing, and what cost more than it gained in this fight is chosen less often.
 *
 * When there is no clear ground to the opponent, as behind pits and cobwebs, the pack does
 * not go in. It keeps the circle and waits: it guards something and does not need the kill.
 * With the owner close to the opponent all of this is off: then every moment counts.
 * Only movement is decided here. Whether and when a wolf bites stays with its goal.
 */
final class Concert {
    enum Play {
        /** One at a time. The next one goes as soon as the last one is done. */
        CHAIN(1),
        /** Two at once, from sides the opponent cannot both watch. */
        PINCER(2),
        /** As soon as one of them can go, everyone goes. */
        SURGE(3),
        /** The one in front pretends to come, the others use the moment. */
        FEINT(2);

        final int most;

        Play(int most) {
            this.most = most;
        }
    }

    /** The circle lies this far beyond the opponent's reach. */
    private static final double MARGIN = 1.0;
    /** In front of the opponent it bulges out by this much more, for that is where the weapon points. */
    private static final double BULGE = 1.6;
    /** Where the ground is checked, about where the wolves stand. */
    private static final double CIRCLE = 4.9;
    /** Blocks per tick. Someone running cannot be surrounded. */
    private static final double RUNNING = 0.235, WALKING = 0.1;
    /** A wolf that has not bitten after this long comes back out. */
    private static final int LONGEST = 20;
    /** Ticks an attack may take when it starts behind, beside, half in front of and in front of the opponent. */
    private static final double[] WINDOW = {11, 8, 5, 1.5};
    /** How long to watch which way someone walks before deciding. */
    private static final int LOOK = 6;
    /** Blocks between the opponent and the owner. */
    private static final double OWNER = 9, APPROACH = 24;
    /** How long the pack waits for a good moment before it becomes less choosy. */
    private static final int CALM = 15;
    private static final int GATHER = 70;
    private static final int PAUSE = 50;
    /** A bite does no damage for this long after another one. */
    private static final int GRACE = 10;

    /** Ticks by which an attack may be late while another wolf has a hold on the opponent. */
    private static final double PRESS = 5;
    /** The same for a wolf that would run straight into its face. */
    private static final double FACE = -1.5;

    /** Two wolves gain nothing from it: they bite less often and are hit about as much for every bite. */
    private static final int LEAST = 3;

    static final class Unit {
        final UUID id;
        double turn;
        /** The tick at which this wolf goes in, or -1 while it keeps the circle. */
        long go = -1, clearAt = -100;
        boolean show, clear;
        Location aim;
        long ordered = -100;

        Unit(UUID id) {
            this.id = id;
        }
    }

    private final Map<UUID, Unit> units = new HashMap<>();
    private final Random random = new Random();
    private final Chooser chooser = new Chooser(this.random);
    /** How the opponent has been moving. */
    private final Drift drift;
    private final Verge verge;
    private final Berth berth;
    private Vector front = new Vector(1, 0, 0);
    private long planned = -1000, met, fed, roomAt = -100, since, rest, began, length, shown, offUntil;
    private double spin = 0.012;
    private boolean striking, holding, room, press;
    private long swung = -1000;
    private Play play;

    /** Chooses the next attack. What worked in this fight comes more often, but nothing comes a third time in a row. */
    static final class Chooser {
        private final Random random;
        private final double[] worth = new double[Play.values().length];
        private Play last;
        private int row;

        Chooser(Random random) {
            this.random = random;
        }

        Play next() {
            Play best = null;
            double most = Double.NEGATIVE_INFINITY;
            for (Play play : Play.values()) {
                if (play == this.last && this.row >= 2) continue;
                double value = this.worth[play.ordinal()] + 1.6 * this.random.nextDouble();
                if (value > most) {
                    most = value;
                    best = play;
                }
            }
            this.row = best == this.last ? this.row + 1 : 1;
            this.last = best;
            return best;
        }

        void credit(Play play, double gain) {
            double old = this.worth[play.ordinal()];
            this.worth[play.ordinal()] = Math.clamp(old * 0.8 + gain * 0.2, -1.5, 1.5);
        }

        double worth(Play play) {
            return this.worth[play.ordinal()];
        }
    }

    Concert(Drift drift, Verge verge, Berth berth) {
        this.berth = berth;
        this.drift = drift;
        this.verge = verge;
    }

    void end(long until) {
        this.units.clear();
        this.striking = this.holding = false;
        this.play = null;
        this.offUntil = until;
    }

    private static double flat(Location a, Location b) {
        return Math.sqrt(OwnerIntent.horizontalSquared(a, b));
    }

    private static double angle(Location from, Location centre) {
        return Math.atan2(from.getZ() - centre.getZ(), from.getX() - centre.getX());
    }

    /** The even places closest to where the wolves already are, in the same order around the opponent. */
    static double[] places(double[] sorted) {
        int n = sorted.length;
        double step = Math.PI * 2 / n, x = 0, z = 0;
        for (int i = 0; i < n; i++) {
            x += Math.cos(sorted[i] - i * step);
            z += Math.sin(sorted[i] - i * step);
        }
        double base = Math.atan2(z, x);
        double[] places = new double[n];
        for (int i = 0; i < n; i++) places[i] = base + i * step;
        return places;
    }

    static boolean blade(Player p) {
        Material main = p.getInventory().getItemInMainHand().getType();
        return !p.isBlocking() && !p.isGliding() && !p.isRiptiding() && !Puddle.deep(p) && !p.isInsideVehicle()
            && main != Material.MACE && !Rush.spear(main) && !PvpTactics.isFireTool(main);
    }

    /** Someone close to the owner, or on the way there, has to be stopped now. */
    private boolean threatens(List<Companion> group, Location at) {
        Player owner = group.isEmpty() ? null : group.getFirst().owner();
        if (owner == null || owner.getWorld() != at.getWorld()) return false;
        Location home = owner.getLocation();
        double d = at.distance(home);
        return d < OWNER || d < APPROACH && this.drift.x * (home.getX() - at.getX()) + this.drift.z * (home.getZ() - at.getZ()) > 0.05 * d;
    }

    private static boolean able(Companion c, Player p, Location at, long now) {
        Location from = c.wolf.getLocation();
        return AfterRetreat.onFoot(c, p, from, now, true, false) && Math.abs(from.getY() - at.getY()) < 1.3
            && flat(from, at) <= 13 && !PursuitPolicy.ranged(p, c) && !GuardDuty.webbed(from, c.wolf.getWidth() * 0.5)
            && c.wolf.hasLineOfSight(p);
    }

    /** Once per tick, with the pack census. */
    void plan(List<Companion> group, Player p, Location at, Vector front, long now) {
        if (now == this.planned) return;
        long gap = now - this.planned;
        this.planned = now;
        this.follow(now, gap);
        this.front = front;
        if (now < this.offUntil || now - this.met < LOOK) return;
        List<Companion> wolves = new ArrayList<>();
        if (blade(p) && (!ShoreApproach.water(at) || group.stream().anyMatch(Companion::wades)) && !this.threatens(group, at)) for (Companion c : group) if (able(c, p, at, now)) wolves.add(c);
        if (wolves.size() < LEAST) {
            if (!this.units.isEmpty()) this.end(now + 10);
            return;
        }
        if (this.leaving(wolves, at)) {
            this.end(now + 12);
            return;
        }
        if (now - this.roomAt >= 10) {
            this.roomAt = now;
            this.room = room(wolves.getFirst(), at);
        }
        if (!this.room) {
            this.end(now + 10);
            return;
        }
        if (this.units.isEmpty()) {
            this.since = this.fed = now;
            this.rest = 0;
        }
        this.units.keySet().removeIf(id -> wolves.stream().noneMatch(c -> c.wolf.getUniqueId().equals(id)));
        for (Companion c : wolves) this.units.computeIfAbsent(c.wolf.getUniqueId(), Unit::new);

        wolves.sort(Comparator.comparingDouble(c -> angle(c.wolf.getLocation(), at)));
        double[] angles = new double[wolves.size()];
        for (int i = 0; i < angles.length; i++) angles[i] = angle(wolves.get(i).wolf.getLocation(), at);
        double[] places = places(angles);
        double ring = BiteWindow.reach(p) + MARGIN + BULGE;
        int near = 0, open = 0;
        for (int i = 0; i < angles.length; i++) {
            Companion c = wolves.get(i);
            Unit unit = this.units.get(c.wolf.getUniqueId());
            unit.turn = Math.IEEEremainder(places[i] - angles[i], Math.PI * 2);
            Location from = c.wolf.getLocation();
            if (now - unit.clearAt >= 5) {
                unit.clearAt = now;
                unit.clear = lane(c, p, from, at, now);
            }
            if (flat(from, at) < ring + 0.6) {
                near++;
                if (unit.clear) open++;
            }
        }
        this.holding = near >= 2 && open == 0;
        // Someone got through. Now the opponent has to deal with that one, so nobody waits.
        this.press = false;
        for (Companion c : wolves) if (Pack.state(c).cling.had()) this.press = true;
        if (this.press && !this.striking) this.start(now);
        if (this.striking) {
            this.strike(wolves, p, at, front, now);
            return;
        }
        if (now - this.since > GATHER && near < 2) {
            this.end(now + PAUSE);
            return;
        }
        boolean spread = true;
        for (Unit unit : this.units.values()) if (Math.abs(unit.turn) > 0.6) spread = false;
        if (open >= 2 && now - this.since >= this.rest && (spread && near == angles.length || now - this.since > this.rest + 10)) {
            this.start(now);
        }
    }

    private void follow(long now, long gap) {
        if (!this.drift.known || gap > 10) {
            this.end(0);
            this.met = now;
            this.roomAt = -100;
        }
    }

    /** Whether there is ground on most sides to stand around the opponent. A bridge or a passage has its own tactics. */
    private static boolean room(Companion c, Location at) {
        int sides = 0;
        for (int i = 0; i < 8; i++) {
            Location place = at.clone().add(Math.cos(i * Math.PI / 4) * CIRCLE, 0, Math.sin(i * Math.PI / 4) * CIRCLE);
            Location floor = Traversal.surface(c, place, 1.2, 1.2);
            if (floor != null && !Traversal.hazard(c, floor)) sides++;
        }
        return sides >= 5;
    }

    /** Running, or walking off with every wolf behind. Going round would only cost ground then. */
    private boolean leaving(List<Companion> wolves, Location at) {
        double pace = Math.hypot(this.drift.x, this.drift.z);
        if (pace <= WALKING) return false;
        if (pace > RUNNING) return true;
        for (Companion c : wolves) {
            Location from = c.wolf.getLocation();
            if (this.drift.x * (from.getX() - at.getX()) + this.drift.z * (from.getZ() - at.getZ()) > 0) return false;
        }
        return true;
    }

    /** Whether the wolf can walk straight at the opponent without falling into, or sticking in, anything. */
    private static boolean lane(Companion c, Player p, Location from, Location at, long now) {
        double d = flat(from, at);
        if (d < 1.7) return true;
        double ux = (at.getX() - from.getX()) / d, uz = (at.getZ() - from.getZ()) / d;
        Location step = from;
        for (double done = 0; done < d - 1.3; ) {
            double go = Math.min(2.6, d - 1.3 - done);
            Location next = new Location(from.getWorld(), step.getX() + ux * go, step.getY(), step.getZ() + uz * go);
            next = Traversal.walk(c, step, next, false);
            if (next == null || GuardDuty.webbed(next, c.wolf.getWidth() * 0.5) || c.hazardAt(next)) return false;
            step = next;
            done += go;
        }
        return Math.abs(step.getY() - at.getY()) < 1.1 && Pack.state(c).enemy(p.getUniqueId()).tactics.trapCost(step, now) <= 0;
    }

    private static double facing(Location wolf, Location at, Vector front) {
        return Hunt.along(wolf, at, front) / Math.max(0.1, flat(wolf, at));
    }

    private void start(long now) {
        this.play = this.chooser.next();
        this.striking = true;
        this.began = this.shown = now;
        this.length = 45 + this.random.nextInt(60);
        this.recall();
    }

    private void recall() {
        for (Unit unit : this.units.values()) {
            unit.go = -1;
            unit.show = false;
        }
    }

    /** Ticks until a wolf at this place can bite. Someone who walks towards it comes to meet it. */
    private double eta(Location from, Location at) {
        double d = flat(from, at), away = d < 0.1 ? 0 : (this.drift.x * (at.getX() - from.getX()) + this.drift.z * (at.getZ() - from.getZ())) / d;
        return Math.max(0, d - 1.6) / Math.max(0.03, 0.25 - away);
    }

    /** Whether this wolf gets its bite before the opponent can turn to it or raise the weapon again. */
    private boolean chance(Companion c, Player p, Location at, Vector front, long now, double slack) {
        Location from = c.wolf.getLocation();
        double eta = this.eta(from, at), seen = facing(from, at, front);
        // With a drop behind it one hit is too many.
        if (seen > -0.3 && this.verge.risky(angle(from, at), flat(from, at)) && !Double.isNaN(this.verge.safe(angle(from, at), flat(from, at)))) return false;
        double ready = this.swung + p.getCooldownPeriod() - now;
        double open = Math.max(p.getNoDamageTicks() - GRACE, c.nextAttack - now);
        // Straight at its face, somebody else's hold is no excuse.
        if (this.press && seen > 0.4) slack = Math.min(slack, FACE);
        if (open > eta + 2.5 + Math.min(slack, 1.5)) return false;
        double most = WINDOW[seen < -0.3 ? 0 : seen < 0.3 ? 1 : seen < 0.7 ? 2 : 3];
        // Nothing is guarded by waiting for ever: without a bite the pack slowly takes more risks.
        double urge = Math.clamp((now - this.fed - CALM) / 6.0, 0, 6);
        return eta <= Math.max(most, ready) + slack + urge;
    }

    /** Ticks until the weapon has its full strength again. */
    double ready(Player p, long now) {
        return Math.max(0, this.swung + p.getCooldownPeriod() - now);
    }

    /** The opponent has swung, whether it hit or not. */
    void swing(long now) {
        if (now - this.swung > 2) this.swung = now;
    }

    private void strike(List<Companion> wolves, Player p, Location at, Vector front, long now) {
        int busy = 0;
        boolean apart = this.berth.on(now);
        List<Location> close = new ArrayList<>();
        Location lead = null;
        for (Companion c : wolves) {
            Unit unit = this.units.get(c.wolf.getUniqueId());
            if (Pack.state(c).cling.had()) {
                unit.go = -1;
                if (apart) {
                    close.add(c.wolf.getLocation());
                    busy++;
                }
            }
            if (unit.go < 0) continue;
            Pack.History h = Pack.state(c).enemy(p.getUniqueId());
            boolean done = h.ownBite >= unit.go || h.direct >= unit.go || now - unit.go > (unit.show ? 9 : LONGEST)
                || !unit.show && flat(c.wolf.getLocation(), at) > 2.2 && !this.chance(c, p, at, front, now, this.press ? PRESS + 2 : 2);
            if (done) {
                unit.go = -1;
                unit.show = false;
            } else if (!unit.show) {
                busy++;
                lead = c.wolf.getLocation();
                close.add(lead);
            }
        }
        boolean over = !this.press && now - this.began > this.length;
        if (over) {
            if (busy == 0) this.stop(now);
            return;
        }
        while (busy < (apart ? Berth.MOST : this.press ? wolves.size() : this.play.most)) {
            Companion best = null;
            double least = 99;
            for (Companion c : wolves) {
                Unit unit = this.units.get(c.wolf.getUniqueId());
                Location from = c.wolf.getLocation();
                if (unit.go >= 0 || !unit.clear || Pack.state(c).cling.had() || !this.press && this.play == Play.PINCER && lead != null
                    && PvpTactics.angleDiff(angle(from, at), angle(lead, at)) < 1.2) continue;
                if (apart && crowded(from, at, close)) continue;
                // With company the opponent can only turn to one of them.
                if (!this.chance(c, p, at, front, now, this.press ? PRESS : this.play == Play.SURGE && lead != null ? 5 : -1.5)) continue;
                double eta = this.eta(from, at);
                if (eta < least) {
                    least = eta;
                    best = c;
                }
            }
            if (best == null) break;
            this.units.get(best.wolf.getUniqueId()).go = now;
            lead = best.wolf.getLocation();
            close.add(lead);
            busy++;
        }
        if (!this.press && this.play == Play.FEINT && now >= this.shown) {
            this.shown = now + 14 + this.random.nextInt(16);
            Companion bait = null;
            double most = 0.5;
            for (Companion c : wolves) {
                Unit unit = this.units.get(c.wolf.getUniqueId());
                double seen = facing(c.wolf.getLocation(), at, front);
                if (unit.go < 0 && unit.clear && seen > most) {
                    most = seen;
                    bait = c;
                }
            }
            if (bait != null) {
                Unit unit = this.units.get(bait.wolf.getUniqueId());
                unit.show = true;
                unit.go = now;
            }
        }
    }

    /** Whether a wolf that comes in from here would end up beside another one. */
    private static boolean crowded(Location from, Location at, List<Location> close) {
        for (Location other : close) if (PvpTactics.angleDiff(angle(from, at), angle(other, at)) < 1.6) return true;
        return false;
    }

    private void stop(long now) {
        this.striking = false;
        this.since = now;
        this.recall();
        // At times straight on, at times long enough to make the opponent wait.
        double pause = this.random.nextDouble();
        this.rest = pause < 0.4 ? 2 + this.random.nextInt(6) : pause < 0.8 ? 8 + this.random.nextInt(12) : 20 + this.random.nextInt(20);
        if (this.random.nextDouble() < 0.4) this.spin = -this.spin;
    }

    void bite(UUID w, long now) {
        this.fed = now;
        if (this.striking && this.play != null) this.chooser.credit(this.play, 1);
    }

    void hurt(UUID w, long now) {
        if (this.striking && this.play != null) this.chooser.credit(this.play, -1);
    }

    /** Where this wolf should be walking now. */
    private Location aim(Unit unit, Player p, Location from, Location at, long now) {
        double d = Math.max(0.05, flat(from, at)), reach = BiteWindow.reach(p);
        double ux = (from.getX() - at.getX()) / d, uz = (from.getZ() - at.getZ()) / d;
        if (unit.go >= 0 && now >= unit.go) {
            double stop = unit.show ? reach + 0.35 : 0.75;
            double lead = Math.min(6, Math.max(0, d - 1.5) / 0.26);
            return new Location(from.getWorld(), at.getX() + ux * stop + this.drift.x * lead, from.getY(), at.getZ() + uz * stop + this.drift.z * lead);
        }
        // On the way round, stay on the circle instead of cutting through the opponent's reach.
        double ring = reach + MARGIN + BULGE * Math.max(0, facing(from, at, this.front));
        double turn = Math.clamp(unit.turn + 6 * this.spin, -0.5, 0.5);
        if (d < reach + 0.6) turn *= 0.35;
        double a = Math.atan2(uz, ux) + turn;
        return new Location(from.getWorld(), at.getX() + Math.cos(a) * ring + this.drift.x * 8, from.getY(), at.getZ() + Math.sin(a) * ring + this.drift.z * 8);
    }

    private static boolean send(Companion c, Pack.State s, Unit unit, Location from, Location aim, Pathfinder nav, long now) {
        double dx = aim.getX() - from.getX(), dz = aim.getZ() - from.getZ(), length = Math.hypot(dx, dz);
        Location to = length > 2.8 ? from.clone().add(dx * 2.8 / length, 0, dz * 2.8 / length) : aim;
        Location stand = length < 0.12 ? from : Traversal.walk(c, from, to, false);
        if (stand == null || GuardDuty.webbed(stand, c.wolf.getWidth() * 0.5) || c.hazardAt(stand)
            || !c.motion.safeCombatPath(from, stand)) return false;
        Pack.hold(s, nav);
        if (length >= 0.12 && !Precision.steer(c.wolf, stand, Pace.WALK)) return false;
        s.stride.reset();
        s.goal = stand;
        s.controlling = true;
        s.avoiding = s.flank = false;
        s.next = 0;
        unit.aim = length < 0.12 ? null : stand;
        unit.ordered = now;
        return true;
    }

    boolean move(Companion c, Pack.State s, Player p, Location from, Location at, Pathfinder nav, long now) {
        if (now != this.planned || now < this.offUntil) return false;
        Unit unit = this.units.get(c.wolf.getUniqueId());
        if (unit == null || !able(c, p, at, now)) return false;
        unit.aim = null;
        double d = flat(from, at), reach = BiteWindow.reach(p);
        boolean going = unit.go >= 0 && now >= unit.go;
        // Close behind someone who has not turned yet: the bite comes first.
        if (going && d <= Tactics.meleeReach(c.wolf,p)) {
            Pack.hold(s, nav);
            return true;
        }
        if (send(c, s, unit, from, this.aim(unit, p, from, at, now), nav, now)) return true;
        if (going) {
            unit.go = -1;
            unit.clear = false;
        }
        // Straight out when the way round is blocked, and otherwise stay where nothing reaches it.
        if (d < reach + 0.7) {
            double out = (reach + MARGIN - d) / Math.max(0.1, d);
            Location back = from.clone().add((from.getX() - at.getX()) * out, 0, (from.getZ() - at.getZ()) * out);
            return send(c, s, unit, from, back, nav, now);
        }
        if (!this.holding && !unit.clear && d > reach + MARGIN + 1) return false;
        Pack.hold(s, nav);
        return true;
    }

    /** What this wolf is doing in the circle, for the recording. */
    Motive.Why motive(UUID id, long now) {
        Unit unit = this.units.get(id);
        return unit == null || unit.go < 0 || now < unit.go ? Motive.Why.RING : unit.show ? Motive.Why.FEINT : Motive.Why.STRIKE;
    }

    /** The server asks a goal for a new order only every other tick. Repeat the last one in between. */
    void carry(Companion c, Pack.State s, Player p, long now) {
        Unit unit = this.units.get(c.wolf.getUniqueId());
        if (unit == null || unit.aim == null || now != unit.ordered + 1 || s.goal != unit.aim || !c.wolf.isOnGround()
            || c.wolf.getTarget() != p || c.escape != null) return;
        Precision.steer(c.wolf, unit.aim, Pace.WALK);
    }
}
