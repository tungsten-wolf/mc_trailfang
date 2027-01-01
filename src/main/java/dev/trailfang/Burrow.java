package dev.trailfang;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.data.Openable;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;

/**
 * Flight from mobs in a tunnel, a cave or a small room. In the open the wolf runs straight away from its hunter. Between
 * walls the way out may bend, lead past the hunter, or not exist. So this counts steps along the floor, for the wolf and
 * for every hunter, and only takes a way on which the wolf is first everywhere. With no such way left the wolf stands
 * with its back to the wall and bites whatever comes within reach.
 */
final class Burrow {
    /** Where a body can stand, and where one step leads. Separate from the world for the tests. */
    interface Ground {
        /** 0 no footing, 1 room for a wolf only, 2 room for a tall body too. */
        int room(int x, int y, int z);
    }

    record Spot(int x, int y, int z) {}

    /** Ticks before the hunter can move or strike again, and its speed in blocks per tick. */
    record Hunter(Spot at, double x, double z, double speed, int pause, boolean tall) {
        /** Nobody squeezes through a mob. A wolf that keeps to the side of its cell gets past one in the next row. */
        boolean bars(Spot s, double dx, double dz) {
            return Math.abs(s.y - at.y) < 2 && Math.abs(s.x + .5 + dx - x) < .45 && Math.abs(s.z + .5 + dz - z) < .45;
        }
    }

    /** No way out when cornered. The goal is then the best place to make a stand. */
    record Way(List<Spot> steps, double lead, boolean cornered) {
        Spot goal() { return steps.getLast(); }

        /** The way ends at a wall, or at a hunter. Every step taken now is missing later. */
        boolean ends() { return steps.size() <= RANGE; }
    }

    static final int RANGE = 18;
    private static final int CELLS = 420, NEAR = 4;
    /** Cells within four steps. Open ground has 41. */
    private static final int TIGHT = 26;
    /** A melee hunter hits this far from its own middle. */
    static final double REACH = 1.45;
    /** Ticks of lead that are worth running for, and the distance at which a hunter counts as here. */
    private static final double WORTH = 18, HERE = 4;
    /** How far the wolf reaches, a little less than {@link Tactics#touches}. */
    private static final double BITE = 1.85;
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private long planned = -100, stood = -100;
    /** During a bite out of a corner. A wolf in retreat may not fight otherwise. */
    boolean striking;
    private boolean tight, narrow;
    private Way last;
    private long looked = -100;

    /** The next cell to one side: up one, level, or down as far as a harmless fall. Null when there is none. */
    static Spot step(Ground g, Spot s, int dx, int dz, int height) {
        int x = s.x + dx, z = s.z + dz;
        if (g.room(x, s.y, z) >= height) return new Spot(x, s.y, z);
        if (g.room(x, s.y + 1, z) >= height && g.room(s.x, s.y, s.z) == 2) return new Spot(x, s.y + 1, z);
        for (int d = 1; d <= FallGuard.HARMLESS; d++) if (g.room(x, s.y - d, z) == 2) return new Spot(x, s.y - d, z);
        return null;
    }

    static boolean tight(Ground g, Spot start) {
        Map<Spot, Integer> seen = new HashMap<>();
        ArrayDeque<Spot> open = new ArrayDeque<>();
        seen.put(start, 0);
        open.add(start);
        while (!open.isEmpty()) {
            Spot s = open.remove();
            int n = seen.get(s);
            if (n == NEAR) continue;
            for (int[] d : SIDES) {
                Spot next = step(g, s, d[0], d[1], 1);
                if (next != null && seen.putIfAbsent(next, n + 1) == null) open.add(next);
            }
            if (seen.size() > TIGHT) return false;
        }
        return true;
    }

    /** Ticks until the first hunter can hit something in each cell. */
    private static Map<Spot, Double> arrivals(Ground g, Collection<Hunter> hunters) {
        Map<Spot, Double> first = new HashMap<>();
        for (Hunter h : hunters) {
            Map<Spot, Integer> seen = new HashMap<>();
            ArrayDeque<Spot> open = new ArrayDeque<>();
            seen.put(h.at, 0);
            open.add(h.at);
            while (!open.isEmpty() && seen.size() < 2 * CELLS) {
                Spot s = open.remove();
                int n = seen.get(s);
                first.merge(s, h.pause + Math.max(0, n - REACH) / h.speed, Math::min);
                for (int[] d : SIDES) {
                    Spot next = step(g, s, d[0], d[1], h.tall ? 2 : 1);
                    // It does not fit in there, but its arm does.
                    Spot low = next == null && h.tall ? step(g, s, d[0], d[1], 1) : null;
                    if (low != null) first.merge(low, h.pause + Math.max(0, n + 1 - REACH) / h.speed, Math::min);
                    if (next != null && seen.putIfAbsent(next, n + 1) == null) open.add(next);
                }
            }
        }
        return first;
    }

    /** What makes one place better than another with the same lead, in ticks. */
    interface Taste { double of(Spot s); }

    static Way find(Ground g, Spot start, double speed, Collection<Hunter> hunters, Taste taste) {
        Map<Spot, Double> danger = arrivals(g, hunters);
        Map<Spot, Spot> from = new HashMap<>();
        Map<Spot, Integer> seen = new HashMap<>();
        ArrayDeque<Spot> open = new ArrayDeque<>();
        seen.put(start, 0);
        open.add(start);
        double here = danger.getOrDefault(start, 400.0);
        Spot best = start;
        double most = Double.NEGATIVE_INFINITY, lead = here;
        while (!open.isEmpty() && seen.size() < CELLS) {
            Spot s = open.remove();
            int n = seen.get(s);
            double left = Math.min(400, danger.getOrDefault(s, 400.0) - n / speed);
            double value = left + (n >= RANGE ? 40 : 0) + taste.of(s);
            if (value > most + 1e-9) {
                most = value;
                best = s;
                lead = left;
            }
            if (n >= RANGE) continue;
            for (int[] d : SIDES) {
                Spot next = step(g, s, d[0], d[1], 1);
                if (next == null || seen.containsKey(next)) continue;
                boolean barred = false;
                for (Hunter h : hunters) barred |= h.bars(next, 0, 0) || h.bars(s, d[0] * .5, d[1] * .5);
                if (barred) continue;
                double theirs = danger.getOrDefault(next, 400.0);
                // Already within reach of a hunter, every step away from it is right.
                if (theirs <= (n + 1) / speed && theirs <= danger.getOrDefault(s, 400.0)) continue;
                if (theirs <= (n + 1) / speed && n > 2) continue;
                seen.put(next, n + 1);
                from.put(next, s);
                open.add(next);
            }
        }
        List<Spot> steps = new ArrayList<>();
        for (Spot s = best; s != null; s = from.get(s)) steps.addFirst(s);
        boolean close = here <= HERE / .117;
        return new Way(steps, lead, close && lead < WORTH + Math.min(here, WORTH));
    }

    // ---- in the world

    private static Ground ground(World w) {
        Map<Spot, Integer> known = new HashMap<>();
        return (x, y, z) -> known.computeIfAbsent(new Spot(x, y, z), s -> room(w, x, y, z));
    }

    /** Hemmed in by a drop and not by walls. Nobody should wait there for a blow. */
    private static boolean edge(World w, Ground g, Spot s) {
        for (int[] d : SIDES) {
            Spot at = s;
            for (int i = 0; i < 2 && at != null; i++) {
                Spot next = step(g, at, d[0], d[1], 1);
                if (next == null && CollisionPlane.sample(w, at.x + d[0], at.y, at.z + d[1]).passable) return true;
                at = next;
            }
        }
        return false;
    }

    private static boolean free(CollisionPlane.Cell c) {
        return !c.liquid && !c.danger && (c.passable || WorkSpace.doorway(c.type) && c.block.getBlockData() instanceof Openable o && o.isOpen()
            || Landing.walkableFeet(c.type, c.passable, c.liquid));
    }

    private static int room(World w, int x, int y, int z) {
        if (!w.isChunkLoaded(x >> 4, z >> 4) || y <= w.getMinHeight() || y + 1 >= w.getMaxHeight()) return 0;
        var feet = CollisionPlane.sample(w, x, y, z);
        if (!free(feet)) return 0;
        var floor = CollisionPlane.sample(w, x, y - 1, z);
        if (floor.air || floor.liquid || floor.danger) return 0;
        var data = floor.block.getBlockData();
        if (!Landing.walkableFloor(floor.type, floor.footing(), data instanceof Slab s && s.getType() == Slab.Type.BOTTOM, data instanceof Stairs)) return 0;
        return free(CollisionPlane.sample(w, x, y + 1, z)) ? 2 : 1;
    }

    private static Spot spot(Ground g, Location at) {
        int x = at.getBlockX(), z = at.getBlockZ(), y = Location.locToBlock(at.getY() + .2);
        // Thrown up by a blow, or with the middle of the body over an edge.
        for (int d = 0; d <= 2; d++) if (g.room(x, y - d, z) > 0) return new Spot(x, y - d, z);
        if (g.room(x, y + 1, z) > 0) return new Spot(x, y + 1, z);
        for (int[] s : SIDES) {
            int nx = Location.locToBlock(at.getX() + .31 * s[0]), nz = Location.locToBlock(at.getZ() + .31 * s[1]);
            if (g.room(nx, y, nz) > 0) return new Spot(nx, y, nz);
        }
        return null;
    }

    /** With its back to the wall. The next bite throws the mob straight off, wherever the owner is. */
    boolean stands(long now) { return now - stood <= 6; }

    /** Made its stand a moment ago. Looking for a way out again can wait for a tick or two. */
    boolean settled(long now) { return stands(now) && now - planned < 3; }

    /**
     * Giving ground in a way that ends. The jaws reach further than a fist, so a wolf that is ready to bite waits, bites
     * first, and goes back only as far as it needs to be ready again. Running to the wall at once wastes the room.
     */
    static boolean hold(double distance, double speed, long ready, boolean ends) {
        return ends && ready <= Math.max(0, distance - BITE) / speed;
    }

    /** A bite in passing costs a fleeing wolf nothing, and in a corner it is all there is. It throws the mob back. */
    boolean bite(Companion c, Player owner, LivingEntity hunter) {
        long now = c.app.time;
        if (owner == null || now < c.nextAttack || !tight(now) || !applies(c, hunter) || hunter instanceof org.bukkit.entity.Creeper
            || ((Mob) hunter).getTarget() != c.wolf || !Tactics.touches(c.wolf, hunter)) return false;
        this.striking = true;
        try {
            c.app.combat.repel(c, owner, (Mob) hunter);
        } finally {
            this.striking = false;
        }
        if (now >= c.nextAttack) return false;
        this.stood = -100;
        return true;
    }

    /** Somewhere a hunted wolf cannot simply run straight away. */
    boolean tight(long now) { return tight && now - planned <= 20; }

    /**
     * A healthy wolf between walls. In the open it swings wide between two bites. In a tunnel that is a walk backwards,
     * past the owner and up to the wall. So it only goes back while the next bite is not ready and the mob is close.
     */
    boolean press(Companion c, Mob hunter, double distance) {
        if (!applies(c, hunter) || hunter instanceof org.bukkit.entity.Creeper || CombatRules.ranged(hunter)) return false;
        long now = c.app.time;
        if (now - looked >= 8 && CollisionPlane.reserveLocalScan(c.app)) {
            looked = now;
            Ground g = ground(c.wolf.getWorld());
            Spot start = spot(g, c.wolf.getLocation());
            narrow = start != null && tight(g, start) && !edge(c.wolf.getWorld(), g, start);
        }
        return narrow && now - looked <= 20 && hold(distance, speed(hunter), c.nextAttack - now, true);
    }

    /** On its way out of a tight place, not waiting in a corner. */
    boolean leaves(long now) { return tight(now) && !stands(now); }

    private static boolean applies(Companion c, LivingEntity hunter) {
        Wolf w = c.wolf;
        return hunter instanceof Mob m && m.getWorld() == w.getWorld() && c.app.cfg.adaptive && !c.app.cfg.hitboxMeshCombat
            && c.sitHome == null && !c.motion.airborne() && !w.isInWater() && !w.isInLava() && w.getFireTicks() <= 0
            && !SpearSpace.active(m) && !c.hasNearbyHostilePlayer(24);
    }

    /** Where to run, or null on open ground and when the usual flight has to decide. */
    Way flee(Companion c, LivingEntity worst, Urgency.Hunt hunt, Player owner, Location at) {
        if (!applies(c, worst)) return null;
        // With many wolves on the run the scans of this tick may be used up. The last way is still good for a while.
        if (!CollisionPlane.reserveLocalScan(c.app)) return this.tight && c.app.time - this.planned <= 12 ? this.last : null;
        World world = at.getWorld();
        Ground g = ground(world);
        Spot start = spot(g, at);
        this.planned = c.app.time;
        this.last = null;
        this.tight = start != null && tight(g, start);
        if (!this.tight) return null;
        List<Hunter> hunters = new ArrayList<>();
        List<Mob> mobs = new ArrayList<>(hunt.mobs());
        if (!mobs.contains(worst)) mobs.add((Mob) worst);
        boolean archers = false;
        for (Mob m : mobs) {
            Spot s = m.isValid() && m.getLocation().distanceSquared(at) < 24 * 24 ? spot(g, m.getLocation()) : null;
            if (s == null) continue;
            long since = c.melee.sinceHit(m, c.app.time);
            hunters.add(new Hunter(s, m.getX(), m.getZ(), speed(m), since < 18 ? (int) (18 - since) : 0, m.getHeight() > 1));
            archers |= CombatRules.ranged(m);
        }
        if (hunters.isEmpty()) return null;
        boolean hide = archers;
        Location eye = ((Mob) worst).getEyeLocation(), home = owner == null ? null : owner.getLocation();
        Way way = find(g, start, .3, hunters, s -> {
            double value = 0;
            if (home != null) {
                double d = Math.hypot(s.x + .5 - home.getX(), s.z + .5 - home.getZ());
                // Not under the feet of the owner, and not so far that the owner has to come looking.
                value -= d < 1.5 ? 12 : d > 11 ? 5 * (d - 11) : 0;
            }
            if (hide && !open(world, eye, s)) value += 60;
            return value;
        });
        if (way.cornered()) this.stood = c.app.time;
        this.last = way;
        if (archers || way.steps().size() < 2) return way;
        double nearest = 100, pace = .1;
        for (Hunter h : hunters) {
            double d = Math.hypot(h.x - at.getX(), h.z - at.getZ());
            if (d < nearest) { nearest = d; pace = h.speed; }
        }
        if (!hold(nearest, pace, c.nextAttack - c.app.time, way.ends())) return way;
        this.stood = c.app.time;
        return new Way(List.of(start), way.lead(), true);
    }

    private static boolean open(World w, Location eye, Spot s) {
        double x = s.x + .5 - eye.getX(), y = s.y + .5 - eye.getY(), z = s.z + .5 - eye.getZ();
        int n = (int) Math.ceil(Math.sqrt(x * x + y * y + z * z) * 2);
        for (int i = 1; i < n; i++) {
            var cell = CollisionPlane.sample(w, Location.locToBlock(eye.getX() + x * i / n), Location.locToBlock(eye.getY() + y * i / n), Location.locToBlock(eye.getZ() + z * i / n));
            if (cell.fullCube()) return false;
        }
        return true;
    }

    /** Few enough steps that the game's own path takes the same way. */
    static Location goal(Way way, World w) {
        Spot s = way.steps.get(Math.min(way.steps.size() - 1, 6));
        return new Location(w, s.x + .5, s.y, s.z + .5);
    }

    private static double speed(Mob m) {
        AttributeInstance a = m.getAttribute(Attribute.MOVEMENT_SPEED);
        return Math.clamp((a == null ? .23 : a.getValue()) * .51, .08, .35);
    }
}
