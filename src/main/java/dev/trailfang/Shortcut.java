package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

/**
 * Getting to an opponent that no ordinary way leads to.
 *
 * A ring of magma, a trench or a rim used to be as good as a wall. The wolf now looks whether
 * a few steps over weak ground or one jump over a gap brings it across. It does so only when
 * there is no ordinary way, or a much longer one. A wolf in the air cannot turn away, so no
 * jump begins or ends anywhere near the opponent. A gap of one block takes an ordinary jump.
 * A gap of two takes the leap that every wolf has, with the same numbers as in vanilla.
 */
final class Shortcut {
    /** No jump begins or ends closer to the opponent than this. */
    static final double AWAY = 5.5;
    /** The middle of the body crosses this far at most: a gap of two blocks. */
    static final double SPAN = 1.95;
    /** An ordinary way may be this much longer than the straight line, and this many times as long. */
    private static final double DETOUR = 8, TIMES = 1.8;
    /** Where to look for a narrow place, as angles from the straight line. */
    private static final double[] TURNS = {0, 0.3, -0.3, 0.6, -0.6, 0.95, -0.95};
    private static final int PROBE = 12, FAILED = 40, LONGEST = 30, FLIGHT = 24, SEARCH = 20;
    private static final double RUN = 6, LINE = 0.1;
    /** An ordinary jump of a running wolf carries it a little more than this, and a leap about this far. */
    private static final double JUMP = 0.9, LEAP = 2.6;
    /** One tick of running. Later than this before the edge there is no other chance to jump. */
    private static final double STEP = 0.24;

    /** The last place to stand on, and one just behind the gap, both for the middle of the body. */
    record Gap(Location edge, Location landing, boolean wide) {
    }

    private final MeshRoute route = new MeshRoute(true, true);
    private long next, sent = -100, began, jumped = -100;
    private boolean crossing;
    private Gap gap;

    void reset() {
        this.route.stop();
        this.next = 0;
        this.sent = this.jumped = -100;
        this.crossing = false;
        this.gap = null;
    }

    boolean walking(Companion c) {
        return this.crossing && this.route.walking(c);
    }

    /** This jump has a checked landing. */
    boolean leaping(Companion c) {
        long now = c.app.time;
        return this.gap != null && now - this.jumped <= FLIGHT || this.crossing && this.route.steering(now) && !this.route.walking(c);
    }

    /** Whether the wolf is in the air over a gap or on its way into the water, or running up to a gap. */
    static boolean over(Companion c) {
        Pack.State s = Pack.data.get(c);
        return s != null && (s.plunge.flying(c.wolf, c.app.time) || s.shortcut.gap != null && (c.app.time - s.shortcut.jumped <= FLIGHT || c.app.time - s.shortcut.sent <= 2));
    }

    boolean move(Companion c, Pack.State s, Player p, Location from, Location at, Pathfinder nav, double bite, double d, long now) {
        if (this.gap != null) {
            if (this.leap(c, p, from, at, now)) {
                this.claim(s, nav, now);
                return true;
            }
            this.gap = null;
            this.next = now + FAILED;
            return false;
        }
        if (this.crossing) {
            if ((now - this.sent <= 4 || now - this.began <= SEARCH) && (d > bite || !c.wolf.isOnGround()) && !this.route.leapsNear(at, AWAY) && this.route.move(c, from, at, Pace.WALK, true)) {
                if (WeakGround.fit(c)) s.daring = now;
                this.claim(s, nav, now);
                return true;
            }
            // The search may take more than the time of this tick. Meanwhile the wolf does something else.
            if (now - this.began <= SEARCH && this.route.waiting(now)) return false;
            this.crossing = false;
            this.route.stop();
            this.next = now + PROBE;
            return false;
        }
        if (now < this.next || d < 3.2 || d > 24 || !AfterRetreat.onFoot(c, p, from, now, true, false) || Puddle.deep(p)
            || GuardDuty.webbed(from, c.wolf.getWidth() * 0.5) || !c.app.reservePath()) return false;
        this.next = now + PROBE + Math.floorMod(c.wolf.getEntityId(), 5);
        if (open(c, NavRange.find(c, nav, at), from, at)) return false;
        this.gap = this.find(c, p, from, at, now);
        if (this.gap != null) {
            this.began = now;
            this.jumped = -100;
            this.leap(c, p, from, at, now);
            this.claim(s, nav, now);
            return true;
        }
        this.crossing = true;
        this.began = this.sent = now;
        this.route.move(c, from, at, Pace.WALK, true);
        return false;
    }

    /** Whether an ordinary way leads there without going far round. */
    private static boolean open(Companion c, Pathfinder.PathResult path, Location from, Location at) {
        Location end = path == null ? null : PathNodes.end(c, path);
        if (end == null || OwnerIntent.horizontalSquared(end, at) > 2.9 || Math.abs(end.getY() - at.getY()) > 1.6) return false;
        List<Location> points = PathNodes.steps(c, path);
        double length = 0;
        Location last = from;
        for (int i = Math.max(0, path.getNextPointIndex()); i < points.size(); i++) {
            length += Math.sqrt(OwnerIntent.horizontalSquared(last, points.get(i)));
            last = points.get(i);
        }
        double straight = Math.sqrt(OwnerIntent.horizontalSquared(from, at));
        return length <= Math.max(straight + DETOUR, straight * TIMES);
    }

    // ---- gaps ----

    private Gap find(Companion c, Player p, Location from, Location at, long now) {
        HitboxMeshes meshes = c.app.meshes;
        long start = System.nanoTime();
        if (!meshes.available(start)) return null;
        try {
            HitboxMesh mesh = meshes.of(from.getWorld(), now);
            double ahead = Math.atan2(at.getZ() - from.getZ(), at.getX() - from.getX());
            for (double turn : TURNS) {
                Gap gap = ahead(c, mesh, p, from, at, Math.cos(ahead + turn), Math.sin(ahead + turn));
                if (gap == null) continue;
                // It has to lead somewhere.
                HitboxMesh.Point landing = MeshRoute.point(gap.landing), end = MeshRoute.point(at);
                if (mesh.walk(landing, end)) return gap;
                HitboxMesh.Search search = mesh.new Search(landing, end, 700);
                search.run(700);
                return search.arrived() ? gap : null;
            }
            return null;
        } finally {
            meshes.charge(start);
        }
    }

    /** The first gap in this direction, if a jump can cross it. */
    private static Gap ahead(Companion c, HitboxMesh mesh, Player p, Location from, Location at, double dx, double dz) {
        double y = from.getY();
        Location edge = null;
        double r = 0;
        for (; r <= RUN; r += LINE) {
            HitboxMesh.Rect floor = mesh.find(from.getX() + dx * r, y, from.getZ() + dz * r, 0);
            if (floor == null || Math.abs(floor.y - y) > HitboxMesh.STEP) break;
            y = floor.y;
            edge = new Location(from.getWorld(), from.getX() + dx * r, y, from.getZ() + dz * r);
        }
        if (edge == null || r > RUN || near(edge, at) || !mesh.walk(MeshRoute.point(from), MeshRoute.point(edge))) return null;
        for (double over = LINE; over <= SPAN; over += LINE) {
            double x = edge.getX() + dx * over, z = edge.getZ() + dz * over;
            HitboxMesh.Rect floor = mesh.find(x, y, z, 0);
            if (floor == null || floor.y < y - 1.05 || floor.y > y + 1.05) {
                if (!clear(edge.getWorld(), x, y, z)) return null;
                continue;
            }
            // A leap is long and flat. It needs level ground, and room to come to a stop.
            boolean wide = over + STEP > JUMP;
            if (wide && (floor.y > y + 0.3 || !room(c, mesh, edge, at, dx, dz, floor.y))) return null;
            HitboxMesh.Rect rest = mesh.find(x + dx * 0.9, floor.y, z + dz * 0.9, 0);
            Location landing = new Location(edge.getWorld(), x + dx * 0.35, floor.y, z + dz * 0.35);
            return rest == null || Math.abs(rest.y - floor.y) > HitboxMesh.STEP || near(landing, at)
                || landing.distance(at) > from.distance(at) - 0.8 || c.hazardAt(landing) || GuardDuty.webbed(landing, 0.35)
                || !c.motion.safeCombatPath(from, landing) || !Stride.inside(c, p, landing) || !Perch.guardRoom(c, landing)
                || Landing.touchesSculk(landing) ? null : new Gap(edge, landing, wide);
        }
        return null;
    }

    private static boolean room(Companion c, HitboxMesh mesh, Location edge, Location at, double dx, double dz, double y) {
        for (double part = LEAP - 0.4; part <= LEAP + 0.5; part += 0.4) {
            HitboxMesh.Rect floor = mesh.find(edge.getX() + dx * part, y, edge.getZ() + dz * part, 0);
            if (floor == null || Math.abs(floor.y - y) > HitboxMesh.STEP) return false;
            Location q = new Location(edge.getWorld(), edge.getX() + dx * part, floor.y, edge.getZ() + dz * part);
            if (near(q, at) || c.hazardAt(q)) return false;
        }
        return true;
    }

    private static boolean near(Location q, Location at) {
        return OwnerIntent.horizontalSquared(q, at) < AWAY * AWAY;
    }

    /** Room for the body and its jump, and below nothing that a wolf must never fall into. */
    private static boolean clear(World world, double x, double y, double z) {
        int top = Location.locToBlock(y + 2.05), feet = Location.locToBlock(y + 0.01);
        for (double sx : new double[] {-HitboxMesh.HALF, HitboxMesh.HALF}) for (double sz : new double[] {-HitboxMesh.HALF, HitboxMesh.HALF}) {
            int i = Location.locToBlock(x + sx), k = Location.locToBlock(z + sz);
            if (!world.isChunkLoaded(i >> 4, k >> 4) || top >= world.getMaxHeight()) return false;
            for (int j = feet; j <= top; j++) {
                Block b = world.getBlockAt(i, j, k);
                if (!b.isPassable() || b.isLiquid() || b.getType() == Material.COBWEB || Landing.danger(b.getType())) return false;
            }
        }
        int i = Location.locToBlock(x), k = Location.locToBlock(z);
        for (int j = feet - 1; j >= feet - 7 && j >= world.getMinHeight(); j--) {
            Block b = world.getBlockAt(i, j, k);
            if (WeakGround.is(b.getType())) return true;
            if (Landing.danger(b.getType())) return false;
            if (!b.isPassable() || b.isLiquid()) return true;
        }
        return false;
    }

    private boolean leap(Companion c, Player p, Location from, Location at, long now) {
        Location edge = this.gap.edge, landing = this.gap.landing;
        double x = landing.getX() - edge.getX(), z = landing.getZ() - edge.getZ(), length = Math.hypot(x, z);
        x /= length;
        z /= length;
        double left = (edge.getX() - from.getX()) * x + (edge.getZ() - from.getZ()) * z;
        boolean ground = c.wolf.isOnGround();
        if (now - this.jumped <= FLIGHT) {
            if (ground && now - this.jumped > 2) return false;
            return Precision.steer(c.wolf, landing.clone().add(x * 0.5, 0, z * 0.5), Pace.WALK);
        }
        if (now - this.began > LONGEST || c.wolf.getTarget() != p || !c.canFight() || near(edge, at) || near(landing, at)) return false;
        if (!ground) return now - this.began < 4;
        double aside = Math.abs((edge.getX() - from.getX()) * z - (edge.getZ() - from.getZ()) * x);
        if (left < -0.35 || aside > 0.5 && left < 0.6) return false;
        if (left <= STEP) {
            if (!Heat.arc(c, from, landing)) return false;
            if (this.gap.wide) {
                c.wolf.setVelocity(Leap.velocity(c.wolf.getVelocity(), x, z));
            } else {
                Step step = Step.states.computeIfAbsent(c, k -> new Step());
                c.wolf.setJumping(true);
                step.pressed = true;
                step.next = now + 10;
            }
            this.jumped = now;
            return Precision.steer(c.wolf, landing.clone().add(x * 0.5, 0, z * 0.5), Pace.WALK);
        }
        return Precision.steer(c.wolf, edge.clone().add(x * 2, 0, z * 2), Pace.WALK);
    }

    private void claim(Pack.State s, Pathfinder nav, long now) {
        Pack.hold(s, nav);
        s.stride.reset();
        s.goal = null;
        s.avoiding = s.flank = false;
        s.next = 0;
        this.sent = now;
    }

    /** The next tick has no goal of its own. */
    void carry(Companion c, Pack.State s, Player p, long now) {
        if (now - this.sent > 4) return;
        if (this.gap != null) {
            if (now != this.sent && !this.leap(c, p, c.wolf.getLocation(), p.getLocation(), now)) {
                this.gap = null;
                this.next = now + 4;
            }
        } else if (this.crossing) {
            this.route.carry(c, now);
        }
    }
}
