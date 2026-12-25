package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.PriorityQueue;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/**
 * One wolf gets behind an opponent that backs away with its weapon up.
 *
 * Following such an opponent only means running into every swing. The others stay in
 * its view just out of reach, while the chosen wolf goes round in silence:
 * behind blocks where there are any, and otherwise outside of what the opponent sees.
 * Nothing gives it away: a growl only heard at such times would soon be a warning.
 * It bites from behind, which takes away the way back. Then all of them close in.
 * Only movement is decided here. Whether and when a wolf bites stays with its goal.
 */
final class Ambush {
    /** How far around the opponent a way is looked for. */
    private static final int RANGE = 13;
    private static final int SIZE = 2 * RANGE + 1;
    /** Half of a player's view, as a cosine. Some of the edge is seen but not noticed. */
    private static final double VIEW = 0.5;
    /** One step in plain view is as bad as this many steps out of it. */
    private static final double SEEN = 3.0;
    private static final int GIVE_UP = 160;
    private static final int REST = 30;
    private static final int NO_WAY = 100;
    /** After the bite from behind the whole pack attacks for this long. */
    private static final int STRIKE = 30;
    private static final int[][] STEPS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

    private UUID hunter, striker;
    private long since, planned = -1000, strikeUntil = -1000, quietUntil = -1000, lost = -1000, spotted;
    private List<Location> way = List.of();
    private Location order;
    private long ordered;

    boolean active() {
        return this.hunter != null;
    }

    void end(long now, int rest) {
        this.hunter = null;
        this.way = List.of();
        this.order = null;
        this.quietUntil = now + rest;
        this.striker = null;
        this.strikeUntil = -1000;
    }

    /** The hunter has bitten, or was hit. Either way the opponent knows about it now. */
    void bite(UUID wolf, Location from, Location at, long now) {
        if (!wolf.equals(this.hunter)) return;
        this.end(now, REST);
        var front=at.getDirection().setY(0);
        if(front.lengthSquared()<.01 || from.getWorld()!=at.getWorld() ||
                Hunt.along(from,at,front.normalize())>=-.25*Math.sqrt(OwnerIntent.horizontalSquared(from,at)))return;
        this.striker = wolf;
        this.strikeUntil = now + STRIKE;
    }

    // A rear bite frees the other wing. It cannot create a hit, share
    // a cooldown, or make a wolf on the watched side cross the sword.
    boolean join(UUID wolf,long now) {
        return striker!=null && !wolf.equals(striker) && now>=strikeUntil-STRIKE && now<strikeUntil;
    }

    void hurt(UUID wolf, long now) {
        if (wolf.equals(this.hunter)) this.end(now, REST);
    }

    private static boolean able(Companion m, Player p) {
        return m.canFight() && m.free() && m.kite == null && m.escape == null && !m.diving.active && !m.motion.airborne()
            && m.wolf.getFireTicks() <= 0 && !m.restricted && !m.retreating && !m.wolf.isInWater()
            && m.wolf.getTarget() == p && m.grudge.foes.contains(p.getUniqueId());
    }

    /** Once per tick, with the pack census. */
    void plan(List<Companion> group, Player p, Location at, Vector front, Foresight reading, long now) {
        boolean blade = !p.isBlocking() && !p.isInWater() && !Evasion.consuming(p) && !PvpTactics.holdingRanged(p);
        if (reading.backing(now) && blade) this.lost = now;
        if (this.hunter != null) {
            Companion wolf = null;
            for (Companion m : group) if (m.wolf.getUniqueId().equals(this.hunter)) wolf = m;
            if (wolf == null || !able(wolf, p) || !blade || group.size() < 2 || now - this.lost > 25 || now - this.since > GIVE_UP) {
                this.end(now, wolf == null || now - this.lost > 25 ? 5 : REST);
                return;
            }
            // Looked at for a while: it is a decoy now, and another one has the free side.
            Location a = wolf.wolf.getLocation();
            double d = Math.sqrt(OwnerIntent.horizontalSquared(a, at));
            boolean stared = d > 0.1 && Hunt.along(a, at, front) > 0.88 * d && p.hasLineOfSight(wolf.wolf);
            this.spotted = stared ? this.spotted + 1 : Math.max(0, this.spotted - 1);
            if (this.spotted < 14 || now - this.since < 20) return;
            this.end(now, 0);
        }
        if (now < this.quietUntil || now < this.strikeUntil || !reading.backing(now) || !blade || group.size() < 2) return;

        Companion nearest = null, best = null;
        double least = Double.MAX_VALUE, value = -Double.MAX_VALUE;
        for (Companion m : group) {
            double d = m.wolf.getLocation().distanceSquared(at);
            if (d < least) {
                least = d;
                nearest = m;
            }
        }
        for (Companion m : group) {
            if (m == nearest || !able(m, p) || m.wolf.getHealth() <= m.maxHP() * m.app.cfg.retreat) continue;
            // Guards keep to their posts. They take part only where they may go anyway.
            Location a = m.wolf.getLocation();
            double d = Math.sqrt(OwnerIntent.horizontalSquared(a, at));
            if (d > RANGE - 1 || Math.abs(a.getY() - at.getY()) > 2.2) continue;
            double score = -Hunt.along(a, at, front) / Math.max(1, d) * 3 + Math.abs(Hunt.across(a, at, front)) * 0.4
                - 0.1 * d + 2 * Vitals.of(m).speed - 2 * Vitals.of(m).exposure;
            if (score > value) {
                value = score;
                best = m;
            }
        }
        if (best == null) return;
        this.hunter = best.wolf.getUniqueId();
        this.since = this.lost = now;
        this.spotted = 0;
        this.planned = -1000;
        this.way = List.of();
        this.order = null;
    }

    boolean hunts(UUID id) {
        return id.equals(this.hunter);
    }

    boolean move(Companion c, Pack.State s, Player p, Location from, Location at, Vector front, Foresight reading, Pathfinder nav, long now) {
        if (this.hunter == null || !able(c, p) || !c.wolf.isOnGround() || Math.abs(from.getY() - at.getY()) > 2.2 ||
                s.evasion.pressured(now) || s.enemy(p.getUniqueId()).disengage.beaten(now)) return false;
        if (from.distance(at) <= Tactics.meleeReach(c.wolf,p)) return false;
        boolean chosen = c.wolf.getUniqueId().equals(this.hunter);
        if ((chosen || Hunt.inReach(c,p,from,.35)) && Footwork.watched(c,p,from,BiteWindow.reach(p))
                && Evasion.visible(c,p)) return false;
        return chosen ? this.stalk(c, s, p, from, at, front, reading, nav, now)
            : this.decoy(c, s, p, from, at, front, reading, nav, now);
    }

    private boolean stalk(Companion c, Pack.State s, Player p, Location from, Location at, Vector front, Foresight reading, Pathfinder nav, long now) {
        c.hush(now + 6);
        double d = Math.sqrt(OwnerIntent.horizontalSquared(from, at)), fore = Hunt.along(from, at, front);
        Vector walk = reading.walk();
        if (fore < -0.25 * d) {
            // Behind its back. Straight to where it is going to be.
            Location hip = at.clone().add(walk.clone().multiply(Math.clamp((d - 1) / 0.35, 0, 8))).subtract(front.clone().multiply(0.7));
            hip.setY(from.getY());
            Location end = Hunt.ground(c, p, from, hip, null);
            return end != null && this.go(c, s, p, from, nav, end, c.app.cfg.chaseSpeed, now, true);
        }
        if (now - this.planned >= 6 || this.way.isEmpty()) {
            this.planned = now;
            Location eye = p.getEyeLocation();
            Location then = at.clone().add(walk.clone().multiply(Math.min(14, d / 0.35)));
            this.way = route(c, p, from, at, then, eye, front, BiteWindow.reach(p));
            if (this.way.isEmpty()) {
                this.end(now, NO_WAY);
                return false;
            }
        }
        while (this.way.size() > 1 && OwnerIntent.horizontalSquared(from, this.way.getFirst()) < 1.2) this.way.removeFirst();
        Location leg = this.way.get(Math.min(3, this.way.size() - 1));
        return this.go(c, s, p, from, nav, leg, c.app.cfg.chaseSpeed, now, true);
    }

    /** Stays in view and out of reach, a little to one side and then to the other. */
    private boolean decoy(Companion c, Pack.State s, Player p, Location from, Location at, Vector front, Foresight reading, Pathfinder nav, long now) {
        double reach = BiteWindow.reach(p), d = Math.sqrt(OwnerIntent.horizontalSquared(from, at));
        double fore = Hunt.along(from, at, front);
        // Beside or behind it already: the usual attack is better than any show.
        if (fore < 0.3 * d || d > reach + 7) return false;
        int beat = (int) ((now + c.wolf.getEntityId() * 7L) / 12 % 2) * 2 - 1;
        int rank = 0;
        for (var other : Pack.role(p, c.ownerId).positions) {
            if (other.id().equals(this.hunter) || other.id().equals(c.wolf.getUniqueId())) continue;
            if (Hunt.across(other.at(), at, front) < Hunt.across(from, at, front)) rank++;
            else rank--;
        }
        double side = rank * 0.95 + beat * 0.6;
        double depth = reach + 1.25 + (beat > 0 ? 0 : 0.35);
        // A player backing away may stop this tick. Keep the lateral lead
        // without spending the braking distance on a predicted retreat.
        var lead = reading.walk().multiply(6);
        depth = Math.max(depth, reach + 1.05 - lead.dot(front));
        Location spot = Hunt.position(at.clone().add(lead), front, depth, side);
        spot.setY(from.getY());
        Location end = Hunt.ground(c, p, from, spot, null);
        if (end == null || BiteWindow.gap(c,p.getEyeLocation(),end)<reach+.4) return false;
        if (OwnerIntent.horizontalSquared(from, end) < 0.2) {
            settle(s);
            Pack.hold(s, nav);
            c.wolf.lookAt(p, 35, 35);
            return true;
        }
        if (s.goal == s.chased && s.goal != null && nav.hasPath() && s.goal.distanceSquared(end) < 0.5) {
            var path = nav.getCurrentPath();
            if (path != null && Stride.clearRoute(c,p,from,path)) return true;
            Pack.hold(s,nav);
        }
        return this.go(c, s, p, from, nav, end, c.app.cfg.chaseSpeed, now, false);
    }

    private static void settle(Pack.State s) {
        s.stride.reset();
        s.precision.fine.clearGuide();
        s.next = 0;
        s.avoiding = s.flank = false;
        s.controlling = true;
    }

    private boolean go(Companion c, Pack.State s, Player p, Location from, Pathfinder nav, Location end, double speed, long now, boolean chosen) {
        if (chosen && this.order != null && s.goal == this.order && nav.hasPath() && now - this.ordered < 5
            && this.order.distanceSquared(end) < 0.7) return true;
        // Someone else had this tick's searches. The old way is still good.
        if (!c.app.reservePath()) return chosen && nav.hasPath() && s.controlling && s.goal == this.order;
        var route = NavRange.find(c, nav, end);
        if (!Routes.usable(c, route, end, true) || !chosen && !Stride.clearRoute(c,p,from,route)
                || !nav.moveTo(route, speed)) return false;
        settle(s);
        s.goal = s.chased = end.clone();
        s.validateAt = now + 1;
        if (chosen) {
            this.order = s.goal;
            this.ordered = now;
        }
        return true;
    }

    // ---- the way round ----

    private record Node(int cell, double cost, double guess) {}

    private static int cell(int x, int z) {
        return (z + RANGE) * SIZE + x + RANGE;
    }

    /** The cheapest way to the opponent's back, where being seen costs more than walking. */
    static List<Location> route(Companion c, Player p, Location from, Location at, Location then, Location eye, Vector front, double reach) {
        World world = at.getWorld();
        int ox = at.getBlockX(), oz = at.getBlockZ();
        int sx = from.getBlockX() - ox, sz = from.getBlockZ() - oz;
        if (Math.abs(sx) > RANGE || Math.abs(sz) > RANGE) return List.of();
        double[] cost = new double[SIZE * SIZE];
        int[] height = new int[SIZE * SIZE], by = new int[SIZE * SIZE];
        boolean[] done = new boolean[SIZE * SIZE];
        // 1 in view, 2 hidden, for the height that it was looked up at.
        byte[] view = new byte[SIZE * SIZE];
        int[] level = new int[SIZE * SIZE];
        Arrays.fill(cost, Double.MAX_VALUE);
        Location goal = then.clone().subtract(front.clone().multiply(1.6));
        double gx = goal.getX() - ox - 0.5, gz = goal.getZ() - oz - 0.5;
        PriorityQueue<Node> open = new PriorityQueue<>((a, b) -> Double.compare(a.guess, b.guess));
        int start = cell(sx, sz), found = -1;
        cost[start] = 0;
        by[start] = -1;
        height[start] = (int) Math.floor(from.getY() + 0.01);
        open.add(new Node(start, 0, Math.hypot(gx - sx, gz - sz)));
        while (!open.isEmpty()) {
            Node node = open.poll();
            if (done[node.cell]) continue;
            done[node.cell] = true;
            int x = node.cell % SIZE - RANGE, z = node.cell / SIZE - RANGE;
            if (Math.hypot(gx - x, gz - z) < 1.1) {
                found = node.cell;
                break;
            }
            for (int[] step : STEPS) {
                int nx = x + step[0], nz = z + step[1];
                if (Math.abs(nx) > RANGE || Math.abs(nz) > RANGE) continue;
                int next = cell(nx, nz);
                if (done[next]) continue;
                double wx = nx + 0.5 + ox - at.getX(), wz = nz + 0.5 + oz - at.getZ();
                double d = Math.hypot(wx, wz), fore = wx * front.getX() + wz * front.getZ();
                // Through the sword is no way round.
                if (d < reach + 0.9 && fore > -0.2 * d && Math.hypot(x + 0.5 + ox - at.getX(), z + 0.5 + oz - at.getZ()) > d) continue;
                int y = foot(world, ox + nx, height[node.cell], oz + nz);
                if (y == Integer.MIN_VALUE) continue;
                boolean diagonal = step[0] != 0 && step[1] != 0;
                if (diagonal && (foot(world, ox + nx, height[node.cell], oz + z) != height[node.cell]
                    || foot(world, ox + x, height[node.cell], oz + nz) != height[node.cell] || y != height[node.cell])) continue;
                double price = diagonal ? 1.414 : 1;
                if (d >= 0.1 && fore > VIEW * d && (view[next] == 0 || level[next] != y)) {
                    view[next] = (byte) (hidden(world, eye, ox + nx + 0.5, y + 0.5, oz + nz + 0.5) ? 2 : 1);
                    level[next] = y;
                }
                if (d < 0.1 || fore > VIEW * d && view[next] == 1) price *= 1 + SEEN;
                double total = node.cost + price;
                if (total >= cost[next]) continue;
                cost[next] = total;
                height[next] = y;
                by[next] = node.cell;
                open.add(new Node(next, total, total + Math.hypot(gx - nx, gz - nz)));
            }
        }
        if (found < 0) return List.of();
        List<Location> way = new ArrayList<>();
        for (int i = found; i != start && i >= 0; i = by[i]) {
            way.add(new Location(world, ox + i % SIZE - RANGE + 0.5, height[i], oz + i / SIZE - RANGE + 0.5));
        }
        java.util.Collections.reverse(way);
        return way;
    }

    /** The floor in this column that is one step from the given height at most. Rough, because Paper checks each leg again. */
    private static int foot(World world, int x, int y, int z) {
        if (!world.isChunkLoaded(x >> 4, z >> 4)) return Integer.MIN_VALUE;
        for (int dy : new int[]{0, 1, -1}) {
            Block feet = world.getBlockAt(x, y + dy, z);
            if (!feet.isPassable() || feet.isLiquid() || Landing.danger(feet.getType())) continue;
            Block floor = world.getBlockAt(x, y + dy - 1, z);
            if (floor.isPassable() || floor.isLiquid() || Landing.danger(floor.getType())) continue;
            return y + dy;
        }
        return Integer.MIN_VALUE;
    }

    /** Whether a block that nobody can see through is in between. */
    static boolean hidden(World world, Location eye, double x, double y, double z) {
        double dx = x - eye.getX(), dy = y - eye.getY(), dz = z - eye.getZ();
        int n = (int) Math.ceil(Math.sqrt(dx * dx + dy * dy + dz * dz) / 0.45);
        for (int i = 1; i < n; i++) {
            double k = (double) i / n;
            int bx = Location.locToBlock(eye.getX() + dx * k), by = Location.locToBlock(eye.getY() + dy * k), bz = Location.locToBlock(eye.getZ() + dz * k);
            if (!world.isChunkLoaded(bx >> 4, bz >> 4)) return false;
            if (world.getBlockAt(bx, by, bz).getType().isOccluding()) return true;
        }
        return false;
    }
}
