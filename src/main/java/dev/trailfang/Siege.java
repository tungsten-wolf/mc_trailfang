package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/**
 * Wearing an opponent down when a straight fight would be lost.
 *
 * Two things turn a fight against the wolves: ground on which they arrive slowly or not at all, such as water,
 * cobwebs, honey or pits around the opponent, and an exchange that costs the pack its life sooner than the opponent.
 * In both cases not being hit comes first. The pack keeps a circle just out of reach on good ground, gives way
 * wherever the opponent goes, and takes only the bites for which it is not hit: from behind, right after a swing, and
 * whenever the opponent eats or drinks. Each such wolf gets out again at once instead of holding on.
 *
 * It is not a truce. Someone who rests or heals within the circle is bitten for it, and a pack that has turned the
 * exchange goes back to its ordinary attacks. Near the owner this is off: there every moment counts.
 * Only movement is decided here. Whether and when a wolf bites stays with its goal.
 */
final class Siege {
    /** The circle lies this far beyond the opponent's reach, and further out where the weapon points. */
    private static final double MARGIN = 1.0, CLOSE = 0.6, BULGE = 1.5;
    /** Room for a wounded wolf. */
    private static final double SPARED = 1.5, FRAIL = 3, WARY = 1.2;
    /** Ticks out of its sight before a wolf trusts its back. */
    private static final int UNSEEN = 24;
    /**
     * Behind a corner a wolf goes on round the circle for this long, as long as another one still sees the opponent.
     * When nobody does, the pack goes looking after the shorter time, but a frail wolf stays out of that.
     */
    private static final int CORNER = 200, BLIND = 60, KEPT = 600;
    /** So many times harder to kill than the pack is no fight any more. */
    private static final double LEAGUE = 2.2, OWNER = 24;
    /** Four guards against the best armour are at about 4. Hurt ones against diamond reach 2, and can still win. */
    private static final double HOPELESS = 3;
    /** Bites from full health. Someone who shrugs off this many eats faster than the pack bites, however well it is dressed. */
    private static final double SCRATCH = 40;
    /** Someone who comes back from a bed or waits among traps is only fought to the end where that costs next to nothing. */
    private static final double CHEAP = 0.3;
    private static final double RANGE = 13, HIGH = 2.5;
    /** Directions around the opponent out of eight that have to be bad. */
    private static final int BAD = 5, ROOM = 7, NOOK = 3;
    private static final int LOOK = 10;
    /** Once on, it stays on for this long after its last reason. */
    private static final int KEEP = 60, BRIDGE = 100;
    /** Blocks per tick on grass, in a puddle and against the stream in deep water. */
    private static final double RUN = 0.27, WADE = 0.14, SWIM = 0.09;
    /** Ticks an attack may take from behind and from beside the opponent. */
    private static final double BEHIND = 11, BESIDE = 7;
    /** Somebody who eats has the weapon down for this long. */
    private static final int MEAL = 20;
    /** Without a bite the pack slowly gets less choosy, but never goes in blindly. */
    private static final int CALM = 40;
    private static final double URGE = 12, LEAD = 9;
    /** Someone in deep water is out of reach from the bank. A pack that can afford it swims after this long. */
    private static final int PATIENCE = 60, STROKE = 20;
    private static final int LONGEST = 34, GRACE = 10;
    /** Where the attacks of two wolves come from: far enough apart that one look does not cover both. */
    private static final double APART = 1.6;
    /** Where a way in begins, and how far a wolf leaves its even place for one. */
    private static final double WAY = 4, SHIFT = 0.9;
    /** Blocks by which a route may be longer than the straight line. */
    private static final double DETOUR = 2.5;

    static final class Unit {
        double turn, pace = RUN;
        long go = -1, checked = -100, ordered = -100, routed = -100;
        long rotate;
        /** Straight in, or else by a route of this many blocks. */
        boolean clear;
        double route = Double.NaN;
        long probed = -100, sighted = -1000;
        /** When the opponent last looked this way. */
        long faced;
        Location aim;

        boolean open() {
            return this.clear || !Double.isNaN(this.route);
        }
    }

    /** What the fight has cost each side lately. Old wounds count less and less. */
    static final class Toll {
        private static final double FADE = 900;
        /** About two blows of a sword. One is bad luck. */
        private static final double PROOF = 11;
        private double pack, foe;
        private long lastHit = -200;
        private int cuts;
        private long at;
        private boolean losing;

        private void fade(long now) {
            double keep = Math.exp(-Math.max(0, now - this.at) / FADE);
            this.pack *= keep;
            this.foe *= keep;
            this.at = now;
        }

        // Only wolves which actually hurt this owner's sentries count. Keep
        // IDs, not entity handles, and never count a second bite as a new wolf.
        private Map<UUID, Long> escorts;
        void countered(UUID id, double damage, long now) {
            hurt(damage, now);
            if (escorts == null) escorts = new HashMap<>();
            escorts.put(id, now);
        }

        int escorts(long now) {
            if (escorts == null) return 0;
            escorts.values().removeIf(t -> now - t > 80);
            return escorts.size();
        }

        void hurt(double damage, long now) {
            if (now - lastHit > 100) cuts = 0;
            if (lastHit != now) cuts++;
            lastHit = now;
            this.fade(now);
            this.pack += damage;
        }

        void bite(double damage, long now) {
            this.fade(now);
            this.foe += damage;
        }

        // A losing exchange at a distant post is not an invitation to leave
        // after every lucky hit. Compare several real blows to the remaining
        // health and require a clear deficit. Do not change Siege's latch.
        boolean beingPickedOff(double packHealth, double foeHealth, long now) {
            if (cuts < 2 || now - lastHit > 90 || foeHealth < 7 || packHealth < 1) return false;
            double loss = pack * Math.exp(-Math.max(0, now - at) / FADE);
            return loss >= Math.min(32, Math.max(16, .083 * packHealth))
                    && pack * foeHealth > (foe + .8) * packHealth * 1.35;
        }

        /** Whether the pack would be dead before the opponent if it went on like this. */
        boolean losing(double packHealth, double foeHealth, long now) {
            this.fade(now);
            double ours = this.pack * foeHealth, theirs = this.foe * packHealth;
            this.losing = this.losing ? this.pack > 1 && ours > theirs * 0.45 : this.pack >= PROOF && ours > theirs * 0.75;
            return this.losing;
        }

        /** How far ahead the pack is, from 0 for even or worse to 1. Without a wound it can afford a little. */
        double lead(double packHealth, double foeHealth) {
            double ours = this.pack * foeHealth + 1, theirs = this.foe * packHealth + 0.5 * foeHealth * 20;
            return Math.clamp(Math.log(theirs / ours), 0, 1);
        }
    }

    /**
     * Whether this opponent is out of the pack's league: bites it survives for each blow the pack survives.
     * About even is a fight. Someone in the best armor needs many times as many bites.
     */
    static boolean hopeless(boolean before, double bites, double blows) {
        return pointless(before, bites / Math.max(1, blows), false);
    }

    /**
     * Whether killing this opponent is worth what it costs. One that rises again gains the pack nothing by its death,
     * and one among its own traps wants the wolves to come. Both are finished off only when little is missing.
     */
    static boolean pointless(boolean before, double odds, boolean tricks) {
        return odds > (tricks ? CHEAP : LEAGUE) * (before ? 0.7 : 1);
    }

    /** Bites it survives for each blow the pack survives. Someone out of their league eats, and is as strong as before. */
    private double odds(List<Companion> group, Player p, double health) {
        // A pickaxe in the hand does not make anyone weaker for long.
        this.blow = Math.max(this.blow, Might.held(p).raw());
        return Might.odds(group.stream().map(Might::body).toList(), Might.Foe.of(p, health), new Might.Blow(this.blow, false), null);
    }

    private static boolean shields(Companion c, Location at) {
        Player owner = c.owner();
        return owner != null && !owner.isDead() && owner.getWorld() == at.getWorld() && owner.getLocation().distance(at) < OWNER;
    }

    final Toll toll = new Toll();
    private final Map<UUID, Unit> units = new HashMap<>();
    private final Drift drift;
    private final Concert concert;
    private Vector front = new Vector(1, 0, 0);
    private long planned = -1000, looked = -100, until = -1, bridge = -1, cramped = -1, swam = -1000, fed;
    private boolean hard;
    /** Nothing to win here. The pack stays alive and in the way. */
    private boolean nag, tricks;
    /** So far out of the pack's league that its own life is all there is to save. */
    private boolean outclassed;
    private boolean skirmish, disrupting;
    private double guardCost;
    private double odds;
    private long asked = -100;
    /** The hardest blow of this fight so far. */
    private double blow;
    private long weighed = -100;
    private double lead;
    /** Bearings around the opponent from which a wolf can walk straight in. */
    private static final int BEARINGS = 16;
    private final boolean[] open = new boolean[BEARINGS];
    private int scanned;
    private long saw = -100;

    Siege(Drift drift, Concert concert) {
        this.drift = drift;
        this.concert = concert;
    }

    boolean on(long now) {
        return now < this.until && now - this.planned <= 1;
    }

    /** This wolf has been picked to go in, or is being kept out of it. Nobody else calls it back or sends it in. */
    boolean holds(Companion c, long now) {
        Unit unit = this.units.get(c.wolf.getUniqueId());
        return this.on(now) && unit != null && (this.outclassed || unit.go >= 0 || this.nag && this.frail(c));
    }

    /** The exchange so far has cost more than it brought. Then nobody swims at the opponent either. */
    boolean spares(long now) {
        return this.on(now) && this.lead <= 0;
    }

    /** Whether somebody who treads water has been left alone for long enough. */
    private boolean swims(Location at, long now) {
        return this.lead > 0 && now - Math.max(this.fed, this.swam) > PATIENCE && floats(at);
    }

    private static boolean floats(Location at) {
        return ShoreApproach.water(at) && ShoreApproach.water(at.clone().subtract(0, 1, 0));
    }

    void end() {
        this.until = -1;
        this.skirmish = this.disrupting = false;
        this.units.clear();
    }

    /** Water, webs and sticky ground hold a wolf up. */
    static boolean slow(Location feet) {
        var block = feet.getBlock();
        if (block.isLiquid() || ShoreApproach.water(feet)) return true;
        return switch (block.getType()) {
            case COBWEB, SWEET_BERRY_BUSH, POWDER_SNOW, HONEY_BLOCK, SOUL_SAND -> true;
            default -> {
                Material floor = feet.clone().subtract(0, 0.2, 0).getBlock().getType();
                yield floor == Material.HONEY_BLOCK || floor == Material.SOUL_SAND || floor == Material.SLIME_BLOCK;
            }
        };
    }

    /** Whether most ways to the opponent are slow, blocked or not there at all. */
    static boolean hard(Companion c, Location at) {
        int bad = 0;
        for (int i = 0; i < 8; i++) {
            double x = Math.cos(i * Math.PI / 4), z = Math.sin(i * Math.PI / 4);
            for (double r : new double[] {1.1, 2.1, 3.1}) {
                Location place = at.clone().add(x * r, 0, z * r);
                if (!Traversal.loaded(place)) return false;
                if (!slow(place) && !slow(place.clone().subtract(0, 1, 0))) {
                    Location floor = Traversal.surface(c, place, 1.2, 1.2);
                    if (floor != null && !Traversal.hazard(c, floor)) continue;
                }
                bad++;
                break;
            }
        }
        return bad >= BAD;
    }

    /** On how many of eight sides there is a circle to keep. Between walls the wolves would only wait within reach. */
    static int room(Companion c, Location at, double ring) {
        int free = 0;
        for (int i = 0; i < 8; i++) {
            double x = Math.cos(i * Math.PI / 4), z = Math.sin(i * Math.PI / 4);
            for (double r = 1; r <= ring + 2.6; r += 0.5) {
                Location place = at.clone().add(x * r, 0, z * r);
                if (!Traversal.loaded(place) || !place.clone().add(0, 1.2, 0).getBlock().isPassable()) break;
                if (r < ring) continue;
                Location floor = Traversal.surface(c, place, HIGH, HIGH);
                if (floor == null || deep(c, floor) || c.hazardAt(floor)) continue;
                free++;
                break;
            }
        }
        return free;
    }

    /** Water in which a wolf loses its footing. */
    private static boolean deep(Companion c, Location at) {
        // Also just above the surface, where the next step sinks in.
        Location low = at.clone().subtract(0, 0.5, 0);
        return ShoreApproach.water(at) && !Puddle.at(c, at) || ShoreApproach.water(low) && !Puddle.at(c, low);
    }

    /** One slip from here ends in deep water. */
    private static boolean brink(Companion c, Location at) {
        return deep(c, at) || deep(c, at.clone().add(0.5, 0, 0)) || deep(c, at.clone().add(-0.5, 0, 0))
            || deep(c, at.clone().add(0, 0, 0.5)) || deep(c, at.clone().add(0, 0, -0.5));
    }

    private static double flat(Location a, Location b) {
        return Math.sqrt(OwnerIntent.horizontalSquared(a, b));
    }

    private static double angle(Location from, Location centre) {
        return Math.atan2(from.getZ() - centre.getZ(), from.getX() - centre.getX());
    }

    private static boolean able(Companion c, Player p, Location at, long now) {
        Location from = c.wolf.getLocation();
        return AfterRetreat.onFoot(c, p, from, now, true, false) && Math.abs(from.getY() - at.getY()) <= HIGH && flat(from, at) <= RANGE
            && !GuardDuty.webbed(from, c.wolf.getWidth() * 0.5);
    }

    /** Whether this wolf still knows where the opponent is. */
    private boolean aware(Companion c, Unit unit, long now) {
        return unit != null && aware(this.nag, this.nag && this.frail(c), now - unit.sighted, now - this.saw);
    }

    static boolean aware(boolean nag, boolean frail, long unseen, long blind) {
        return unseen <= (!nag ? 0 : frail ? KEPT : CORNER) && (frail || blind <= BLIND);
    }

    /** Once per tick, with the pack census. */
    void plan(List<Companion> group, Player p, Location at, Vector front, long now) {
        if (now == this.planned) return;
        if (now - this.planned > 20) this.end();
        if (now - this.planned > 600) {
            this.blow = this.odds = 0;
            this.outclassed = false;
        }
        this.planned = now;
        this.front = front;
        // A swimmer who keeps going is faster, and the bank has its own rules for that.
        boolean afloat = floats(at);
        if (afloat && Math.hypot(this.drift.x, this.drift.z) > 0.06) this.swam = now;
        if (group.isEmpty() || PursuitPolicy.ranged(p, group.getFirst()) || Concert.threatens(this.drift, group, at)) {
            this.end();
            return;
        }
        Companion first = group.getFirst();
        boolean guards = first.app.cfg.guardSkirmish && first.sitHome != null && !shields(first, at)
            && group.stream().allMatch(c -> c.sitHome != null);
        // Backpedalling with a sword can be bait. Keep the turn order and
        // the injured guards' distance until the odds really improve.
        if (!(guards && (this.skirmish || this.outclassed)) && Concert.leaving(this.drift, group, at)) {
            this.end();
            return;
        }
        double health = 0;
        for (Companion c : group) health += c.wolf.getHealth() + c.wolf.getAbsorptionAmount();
        // Whoever works holds a tool. That says nothing about the sword.
        if (now - this.weighed >= 20 && (guards || !WorkSpace.busy(p, now) && !Evasion.consuming(p))) {
            this.weighed = now;
            double health0 = p.getHealth() + p.getAbsorptionAmount();
            this.odds = this.odds(group, p, health0);
            double fresh = this.odds * Math.max(1, Might.stat(p, Attribute.MAX_HEALTH) / Math.max(1, health0));
            double bites = Might.stat(p, Attribute.MAX_HEALTH) / Might.Foe.of(p, health0).bitten(Might.body(first).bite());
            this.outclassed = !shields(first, at) && outclassed(this.outclassed, this.odds, fresh, bites);
            this.guardCost = guards ? this.odds * GuardStrength.equipment(p) * GuardStrength.risk(p, first, first.sitHome) : 0;
        }
        if (now - this.asked >= 10) {
            this.asked = now;
            // Both have to be asked: the first one also counts the returns.
            this.tricks = Comeback.stubborn(p.getUniqueId(), first.ownerId, now) | Snares.around(p, at, now);
        }
        this.skirmish = guards && GuardStrength.avoid(this.guardCost, this.skirmish);
        this.nag = this.skirmish || this.outclassed || pointless(this.nag, this.odds, this.tricks);
        // An owner nearby is worth more than the wolves.
        if (this.nag && shields(first, at)) this.nag = false;
        if (now - this.looked >= LOOK) {
            this.looked = now;
            // A bridge has its own rules, also for someone who hops between it and the water.
            if (Puddle.narrow(first, at)) this.bridge = now + BRIDGE;
            // Where nothing can be won, half a circle is better than a fight.
            if (room(first, at, BiteWindow.reach(p) + MARGIN) < (this.outclassed && guards ? 1 : this.nag ? NOOK : ROOM)) this.cramped = now + BRIDGE;
            this.hard = now >= this.bridge && !(afloat && now - this.swam < STROKE) && hard(first, at);
        }
        if (now < this.bridge || now < this.cramped) {
            this.end();
            return;
        }
        boolean losing = this.toll.losing(health, p.getHealth() + p.getAbsorptionAmount(), now) && group.size() > 1;
        if (guards && losing && this.guardCost > .7) this.nag = this.skirmish = true;
        this.disrupting = this.skirmish && WorkSpace.busy(p, now);
        this.lead = this.toll.lead(health, p.getHealth() + p.getAbsorptionAmount());
        if (this.hard || losing || this.nag) {
            if (now >= this.until) this.fed = now;
            this.until = now + KEEP;
        }
        if (now >= this.until) {
            this.units.clear();
            return;
        }
        List<Companion> wolves = new ArrayList<>();
        for (Companion c : group) {
            if (!able(c, p, at, now)) continue;
            if (c.wolf.hasLineOfSight(p)) {
                this.units.computeIfAbsent(c.wolf.getUniqueId(), id -> new Unit()).sighted = this.saw = now;
                wolves.add(c);
            } else if (this.aware(c, this.units.get(c.wolf.getUniqueId()), now)) wolves.add(c);
        }
        this.units.keySet().removeIf(id -> group.stream().noneMatch(c -> c.wolf.getUniqueId().equals(id)));
        if (wolves.isEmpty()) return;
        wolves.sort(Comparator.comparingDouble(c -> angle(c.wolf.getLocation(), at)));
        double[] angles = new double[wolves.size()];
        for (int i = 0; i < angles.length; i++) angles[i] = angle(wolves.get(i).wolf.getLocation(), at);
        double[] places = Concert.places(angles);
        this.scan(first, p, at, now);
        for (int i = 0; i < angles.length; i++) places[i] = this.way(places[i]);
        for (int i = 0; i < angles.length; i++) {
            Companion c = wolves.get(i);
            Unit unit = this.units.get(c.wolf.getUniqueId());
            if (unit.faced == 0 || this.facing(c.wolf.getLocation(), at) > -0.1) unit.faced = now;
            unit.turn = Math.IEEEremainder(places[i] - angles[i], Math.PI * 2);
            // Alone there is no circle to keep. The best place is behind the opponent.
            if (angles.length == 1) unit.turn = Math.clamp(Math.IEEEremainder(Math.atan2(-front.getZ(), -front.getX()) - angles[0], Math.PI * 2), -0.5, 0.5);
            // Hold the line across the post, but force another turn of the
            // opponent's camera. Commit to each sidestep for over a second.
            if (this.skirmish && unit.go < 0 && Math.abs(unit.turn) < .21 && !this.wounded(c))
                unit.turn = ((now / 32 + i) & 1) == 0 ? .36 : -.36;
            if (now - unit.checked >= 4) {
                unit.checked = now;
                Location from = c.wolf.getLocation();
                unit.clear = Concert.lane(c, p, from, at, now);
                unit.pace = pace(from, at);
                if (unit.clear) unit.route = Double.NaN;
            }
            if (!unit.clear && now - unit.probed >= 14 && c.app.reservePath()) {
                unit.probed = now;
                this.probe(c, unit, at);
            }
        }
        this.choose(wolves, p, at, now);
    }

    private static double bearing(int i) {
        return i * Math.PI * 2 / BEARINGS;
    }

    /** A few bearings each tick. */
    private void scan(Companion c, Player p, Location at, long now) {
        for (int i = 0; i < 3; i++) {
            this.scanned = (this.scanned + 1) % BEARINGS;
            double a = bearing(this.scanned);
            Location place = at.clone().add(Math.cos(a) * WAY, 0, Math.sin(a) * WAY), floor = Traversal.surface(c, place, 1.2, 1.2);
            this.open[this.scanned] = floor != null && Concert.lane(c, p, floor, at, now);
        }
    }

    /** The opponent stands with its back to a wall or a pit. */
    private boolean backed() {
        for (int i = 0; i < BEARINGS; i++) if (this.open[i] && Math.cos(bearing(i)) * this.front.getX() + Math.sin(bearing(i)) * this.front.getZ() < 0.3) return false;
        return true;
    }

    /** The closest bearing with a way in, if there is one near this place. */
    private double way(double place) {
        double best = place, least = SHIFT;
        for (int i = 0; i < BEARINGS; i++) {
            double off = PvpTactics.angleDiff(bearing(i), place);
            if (off < 0.2 && this.open[i]) return place;
            if (this.open[i] && off < least) {
                least = off;
                best = bearing(i);
            }
        }
        return best;
    }

    /** How fast a wolf gets to the opponent from here, by the ground on the way. */
    private static double pace(Location from, Location at) {
        double d = flat(from, at), time = 0;
        if (d < 1) return RUN;
        int steps = (int) Math.ceil(d / 0.5);
        for (int i = 1; i <= steps; i++) {
            Location step = from.clone().add((at.getX() - from.getX()) * i / steps, 0, (at.getZ() - from.getZ()) * i / steps);
            boolean wet = ShoreApproach.water(step), deep = wet && ShoreApproach.water(step.clone().subtract(0, 1, 0));
            time += 1 / (deep ? SWIM : wet || slow(step) ? WADE : RUN);
        }
        return steps / time;
    }

    /** The way the game itself would go. On honey, or round a web, there is no straight one. */
    private void probe(Companion c, Unit unit, Location at) {
        unit.route = Double.NaN;
        var route = c.wolf.getPathfinder().findPath(at);
        double[] way = measure(c, route, at, DETOUR);
        if (way == null) return;
        unit.route = way[0];
        unit.pace = way[1];
    }

    /** The game's own way to a place on the circle, for ground on which there is no straight step. */
    private boolean route(Companion c, Pack.State s, Location goal, Location at, double clear, Pathfinder nav) {
        if (!c.app.reservePath()) return false;
        var route = nav.findPath(goal);
        if (measure(c, route, goal, 6) == null) return false;
        for (Location to : PathNodes.steps(c, route)) if (flat(to, at) < clear) return false;
        if (!nav.moveTo(route, Pace.WALK)) return false;
        s.goal = null;
        this.take(s);
        return true;
    }

    /** Length and mean pace of a route, or null for one that does not get there or leads through something bad. */
    static double[] measure(Companion c, Pathfinder.PathResult route, Location at, double detour) {
        if (route == null || !route.canReachFinalPoint()) return null;
        Location last = c.wolf.getLocation(), end = PathNodes.end(c, route);
        if (end == null || flat(end, at) > 1.5) return null;
        double length = 0, time = 0;
        List<Location> steps = PathNodes.steps(c, route);
        for (Location to : steps.subList(Math.clamp(route.getNextPointIndex(), 0, steps.size()), steps.size())) {
            if (GuardDuty.webbed(to, 0.3) || c.hazardAt(to) || Counterplay.pitted(c, to) || last.getY() - to.getY() > 1.6 || !c.motion.safeCombatPath(last, to)
                || ShoreApproach.water(to) && !Puddle.at(c, to)) return null;
            double step = last.distance(to);
            length += step;
            time += step / (slow(to) ? WADE : RUN);
            last = to;
        }
        return length > flat(c.wolf.getLocation(), at) + detour ? null : new double[] {Math.max(length, 0.1), length < 0.1 ? RUN : length / time};
    }

    private double facing(Location wolf, Location at) {
        return Hunt.along(wolf, at, this.front) / Math.max(0.1, flat(wolf, at));
    }

    private double eta(Unit unit, Location from, Location at) {
        double d = flat(from, at), away = d < 0.1 ? 0 : (this.drift.x * (at.getX() - from.getX()) + this.drift.z * (at.getZ() - from.getZ())) / d;
        if (!unit.clear && !Double.isNaN(unit.route)) d = Math.max(d, unit.route);
        return Math.max(0, d - 1.8) / Math.max(0.03, unit.pace - away);
    }

    /**
     * Whether the pack only looks after itself. It takes the opponent as it is when healed, since whoever has such
     * armor eats behind it. Only one that is nearly dead is finished off.
     */
    static boolean outclassed(boolean before, double odds, double fresh, double bites) {
        return (bites >= SCRATCH || fresh > (before ? LEAGUE : HOPELESS)) && odds > (before ? CHEAP : 2 * CHEAP);
    }

    /** Its back to this wolf for a while, its hands full or its eyes elsewhere. Nothing less will do. */
    private boolean careless(Companion c, Unit unit, Player p, Location from, Location at, double seen, double eta, boolean busy, long now, double slack) {
        if (this.frail(c) || this.wounded(c) || now < unit.rotate || this.closing(from, at) || !unit.clear) return false;
        long blind = now - unit.faced;
        // On its way in it turns back as soon as it is noticed.
        if (unit.go >= 0) return seen < 0 && eta <= 12 + slack;
        return busy ? seen < 0 && blind >= 6 && eta <= 14 : seen < -0.45 && blind >= UNSEEN && eta <= 10;
    }

    /** Whether this wolf gets its bite and is not hit for it. */
    private boolean chance(Companion c, Unit unit, Player p, Location at, long now, double slack) {
        Location from = c.wolf.getLocation();
        double eta = this.eta(unit, from, at), seen = this.facing(from, at), ready = this.concert.ready(p, now);
        double open = Math.max(p.getNoDamageTicks() - GRACE, c.nextAttack - now);
        if (open > eta + 2) return false;
        double window = seen < -0.3 ? BEHIND : seen < 0.3 ? BESIDE : 0;
        // It turns towards this wolf already.
        if (seen < 0.3 && this.closing(from, at)) window *= 0.5;
        boolean busy = Evasion.consuming(p) || WorkSpace.busy(p, now);
        if (this.outclassed) return this.careless(c, unit, p, from, at, seen, eta, busy, now, slack);
        if (busy) window += MEAL;
        if (this.skirmish) {
            if (now < unit.rotate || this.wounded(c) || this.frail(c)) return false;
            // Only one healthy guard trades places with the last attacker.
            // An exposed flank after a swing can be safer than waiting
            // directly behind a player who has already started to turn.
            if (this.disrupting && seen < .93 && eta <= 17 + slack) return true;
            if (unit.go >= 0 && eta <= 5 && seen < .28 && unit.clear) return true;
            if (this.closing(from, at) && seen > -.45 && ready < eta + 2) return false;
            if (busy) return seen < .45 && eta <= Math.min(16, window) + slack;
            if (seen < .37 && ready >= eta + 2) return true;
            if (seen < -.3 && eta <= 12 + slack) return true;
            if (seen < -.05 && now - this.fed > 38 && eta <= 10 + slack) return true;
        }
        if (this.nag && this.frail(c) && seen > 0) return false;
        if (this.nag && !busy) {
            // A bite changes nothing by itself. It has to spoil something, or cost nothing at all.
            if (this.wounded(c) || seen > -0.3) return false;
            window *= 0.7;
        }
        // Hurt wolves take no risks at all.
        double urge = wounded(c) || this.nag ? 0 : Math.clamp((now - this.fed - CALM) / 20.0, 0, URGE) + LEAD * this.lead;
        // Nobody runs into the point of a sword, unless there is no other side to come from.
        if (seen > 0.5 && !this.backed()) urge = 0;
        return eta <= Math.max(window, this.nag ? 0 : ready - 3) + slack + urge;
    }

    private boolean unseen(Location from, Location at) {
        return !this.hard && this.facing(from, at) < 0 && !this.closing(from, at);
    }

    private boolean closing(Location from, Location at) {
        double left = Math.IEEEremainder(angle(from, at) - Math.atan2(this.front.getZ(), this.front.getX()), Math.PI * 2);
        return Math.abs(this.drift.turn) > 0.08 && left * this.drift.turn > 0;
    }

    /** The next blow kills it. */
    private boolean frail(Companion c) {
        return Might.body(c).lasts(new Might.Blow(this.blow, false), null) <= 1;
    }

    private boolean wounded(Companion c) {
        // A watched mining or building action briefly allows an ordinary
        // approach. The one-hit and rotation vetoes in chance still apply.
        return c.wolf.getHealth() < c.maxHP() * (this.nag && !this.disrupting ? 0.6 : 0.35);
    }

    private void choose(List<Companion> wolves, Player p, Location at, long now) {
        List<Location> busy = new ArrayList<>();
        for (Companion c : wolves) {
            Unit unit = this.units.get(c.wolf.getUniqueId());
            Pack.State s = Pack.state(c);
            Pack.History h = s.enemy(p.getUniqueId());
            if (this.skirmish || this.outclassed) {
                if (h.ownBite >= now - 1 || h.direct >= now - 1) unit.rotate = now + (this.outclassed ? 50 : 26);
                if (unit.rotate > now || this.wounded(c)) {
                    unit.go = -1;
                    s.cling.leave(now);
                    continue;
                }
            }
            if (s.cling.had()) {
                // On open ground nothing is safer than the back of someone who has not turned yet.
                if (this.unseen(c.wolf.getLocation(), at)) busy.add(c.wolf.getLocation());
                else s.cling.leave(now);
            }
            // A sortie that was beaten off is paid for. The next one waits its time again.
            if (h.ownBite >= now - 1 || unit.go >= 0 && h.direct >= unit.go) this.fed = now;
            if (unit.go < 0) continue;
            if (h.ownBite >= unit.go || h.direct >= unit.go || now - unit.go > LONGEST || !unit.open()
                    || flat(c.wolf.getLocation(), at) > 2.2 && !this.chance(c, unit, p, at, now, 2)) unit.go = -1;
            else busy.add(c.wolf.getLocation());
        }
        while (busy.size() < (this.nag ? 1 : 2)) {
            Companion best = null;
            double least = 99;
            for (Companion c : wolves) {
                Unit unit = this.units.get(c.wolf.getUniqueId());
                Location from = c.wolf.getLocation();
                if (unit.go >= 0 || !unit.open() || !busy.isEmpty() && PvpTactics.angleDiff(angle(from, at), angle(busy.getFirst(), at)) < APART
                        || !this.chance(c, unit, p, at, now, 0)) continue;
                double eta = this.eta(unit, from, at);
                if (this.skirmish) eta += 8 * (1 - c.wolf.getHealth() / c.maxHP());
                if (eta < least) {
                    least = eta;
                    best = c;
                }
            }
            if (best == null) return;
            this.units.get(best.wolf.getUniqueId()).go = now;
            busy.add(best.wolf.getLocation());
        }
    }

    /** How far from the opponent this wolf stands. It gives way before an opponent that comes closer. */
    private double ring(Companion c, Player p, Location from, Location at) {
        double d = Math.max(0.1, flat(from, at));
        double coming = (this.drift.vx * (from.getX() - at.getX()) + this.drift.vz * (from.getZ() - at.getZ())) / d;
        return BiteWindow.reach(p) + (this.facing(from, at) < -0.3 ? CLOSE : MARGIN) + (this.nag ? 2 : 1) * BULGE * Math.max(0, this.facing(from, at)) + Math.clamp(coming * 10, 0, 2.5) + (wounded(c) ? SPARED : 0) + (this.nag && this.frail(c) ? FRAIL : 0) + (this.outclassed ? WARY : 0);
    }

    /** A place on the circle near this bearing. On good ground if there is any. */
    private static Location stand(Companion c, Player p, Location from, Location at, double bearing, double ring) {
        Location best = null;
        double least = 99;
        for (double turn : new double[] {0, 0.35, -0.35, 0.75, -0.75}) for (double out : new double[] {0, 1.2, 2.6}) {
            double cost = Math.abs(turn) + 0.3 * out;
            if (cost >= least) continue;
            double a = bearing + turn, r = ring + out;
            Location place = new Location(from.getWorld(), at.getX() + Math.cos(a) * r, from.getY(), at.getZ() + Math.sin(a) * r);
            Location floor = Traversal.surface(c, place, 1.2, 1.2);
            if (floor == null || brink(c, floor) || GuardDuty.webbed(floor, c.wolf.getWidth() * 0.5) || c.hazardAt(floor) || !Stride.inside(c, p, floor)) continue;
            if (slow(floor)) cost += 0.4;
            if (cost < least) {
                least = cost;
                best = floor;
            }
        }
        return best;
    }

    private boolean send(Companion c, Pack.State s, Unit unit, Location stand, Pathfinder nav, long now) {
        Pack.hold(s, nav);
        double gap = flat(c.wolf.getLocation(), stand);
        if (gap >= 0.12 && !Precision.steer(c.wolf, stand, Pace.WALK)) return false;
        this.take(s);
        s.goal = stand;
        unit.aim = gap < 0.12 ? null : stand;
        unit.ordered = now;
        return true;
    }

    private void take(Pack.State s) {
        s.stride.reset();
        s.controlling = true;
        s.avoiding = s.flank = false;
        s.next = 0;
    }

    boolean move(Companion c, Pack.State s, Player p, Location from, Location at, Pathfinder nav, long now) {
        if (!this.on(now)) return false;
        Unit unit = this.units.get(c.wolf.getUniqueId());
        if (unit == null || !able(c, p, at, now) || !this.aware(c, unit, now) || !unit.open() && this.swims(at, now)) return false;
        unit.aim = null;
        // Both know better what to do right behind someone, and in front of someone who comes running.
        if (!this.skirmish && !this.outclassed && (s.cling.on(now) && this.unseen(from, at) || !this.hard && c.app.cfg.juke && s.juke.move(c, s, p, from, at, nav, now))) {
            return !s.cling.on(now);
        }
        c.resolve.inFormation(now);
        double d = Math.max(0.05, flat(from, at)), reach = BiteWindow.reach(p);
        double ux = (from.getX() - at.getX()) / d, uz = (from.getZ() - at.getZ()) / d;
        if (unit.go >= 0) {
            if (d <= Tactics.meleeReach(c.wolf, p) - 0.1 && c.nextAttack <= now + 2) {
                Pack.hold(s, nav);
                this.take(s);
                return true;
            }
            double lead = Math.min(6, Math.max(0, d - 1.5) / unit.pace);
            Location to = new Location(from.getWorld(), at.getX() + ux * 0.8 + this.drift.x * lead, from.getY(), at.getZ() + uz * 0.8 + this.drift.z * lead);
            Location stand = Cling.way(c, s, p, from, to, now);
            if (stand != null && !deep(c, stand) && this.send(c, s, unit, stand, nav, now)) return true;
            if (nav.hasPath() && now - unit.routed < 6) {
                this.take(s);
                return true;
            }
            if (c.app.reservePath()) {
                var route = nav.findPath(at);
                if (measure(c, route, at, DETOUR) != null && nav.moveTo(route, Pace.WALK)) {
                    unit.routed = now;
                    s.goal = null;
                    this.take(s);
                    return true;
                }
            }
            unit.go = -1;
            unit.clear = false;
            unit.route = Double.NaN;
        }
        double ring = this.ring(c, p, from, at);
        if (d < ring - 0.4) return this.withdraw(c, s, unit, p, from, at, ux, uz, nav, now) || d > reach + 0.5 && this.wait(c, s, p, nav);
        // On the circle: go round to the place, never through the reach of the opponent.
        double turn = Math.clamp(unit.turn, -0.5, 0.5);
        double ahead = Math.min(8, d);
        Location centre = at.clone().add(this.drift.x * ahead, 0, this.drift.z * ahead);
        Location goal = stand(c, p, from, centre, Math.atan2(uz, ux) + turn, ring);
        if (nav.hasPath() && now - unit.routed < 20) {
            this.take(s);
            return true;
        }
        // Webs or pits in between. Then the way round is a longer one.
        boolean stuck = goal == null || flat(from, goal) < 0.35;
        if (stuck && Math.abs(unit.turn) > 0.6) goal = stand(c, p, from, centre, Math.atan2(uz, ux) + unit.turn, ring);
        else if (stuck) return this.wait(c, s, p, nav);
        if (goal == null) return this.wait(c, s, p, nav);
        Location stand = stuck ? null : Cling.way(c, s, p, from, goal, now);
        if (stand != null && !deep(c, stand) && this.send(c, s, unit, stand, nav, now)) return true;
        if (now - unit.routed >= 20) {
            unit.routed = now;
            if (this.route(c, s, goal, at, Math.min(d, reach + 0.5) - 0.1, nav)) return true;
        }
        return this.wait(c, s, p, nav);
    }

    private boolean wait(Companion c, Pack.State s, Player p, Pathfinder nav) {
        Pack.hold(s, nav);
        this.take(s);
        c.wolf.lookAt(p, 30, 25);
        return true;
    }

    /** Out of reach by the way that gets furthest, a little to the side if there is no room straight back. */
    private boolean withdraw(Companion c, Pack.State s, Unit unit, Player p, Location from, Location at, double ux, double uz, Pathfinder nav, long now) {
        double base = Math.atan2(uz, ux), d = flat(from, at), most = 0.15;
        Location best = null;
        // From beside or behind it, keep away from the side to which it turns.
        int side = this.drift.turn > 0.03 ? 1 : this.drift.turn < -0.03 ? -1 : s.side == 0 ? 1 : s.side;
        for (double turn : new double[] {0, 0.5 * side, -0.5 * side, 1.0 * side, -1.0 * side, 1.5 * side, -1.5 * side}) {
            Location stand = Cling.way(c, s, p, from, from.clone().add(Math.cos(base + turn) * 2, 0, Math.sin(base + turn) * 2), now);
            if (stand == null || deep(c, stand)) continue;
            double gain = flat(stand, at) - d - (slow(stand) ? 0.8 : 0) - 0.15 * Math.abs(turn) - 0.2 * Evasion.crowd(c, stand, now);
            if (gain > most) {
                most = gain;
                best = stand;
                if (turn == 0 && gain > 1.6) break;
            }
        }
        if (best != null) return this.send(c, s, unit, best, nav, now);
        if (nav.hasPath() && now - unit.routed < 10) {
            this.take(s);
            return true;
        }
        if (now - unit.routed < 5) return false;
        unit.routed = now;
        Location goal = stand(c, p, from, at, base, this.ring(c, p, from, at) + 0.6);
        return goal != null && this.route(c, s, goal, at, d - 0.6, nav);
    }

    Motive.Why motive(UUID id) {
        Unit unit = this.units.get(id);
        return unit != null && unit.go >= 0 ? Motive.Why.STRIKE : this.nag ? Motive.Why.NAG : Motive.Why.SIEGE;
    }

    /** The server asks a goal for a new order only every other tick. Repeat the last one in between. */
    void carry(Companion c, Pack.State s, Player p, long now) {
        Unit unit = this.units.get(c.wolf.getUniqueId());
        if (unit == null || unit.aim == null || now != unit.ordered + 1 || s.goal != unit.aim || !c.wolf.isOnGround() && !c.wolf.isInWater()
            || c.wolf.getTarget() != p || c.escape != null) return;
        Precision.steer(c.wolf, unit.aim, Pace.WALK);
    }
}
