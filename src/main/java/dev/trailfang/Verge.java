package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import java.util.Arrays;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;

/**
 * Not letting an opponent push a wolf over an edge.
 *
 * A hit sends a wolf straight away from the opponent, about two blocks far. With a drop or
 * lava at that place this one hit decides the fight. The wolf cannot do anything about the push,
 * but it can see where it would end. So the pack looks at the ground on all sides of the opponent,
 * comes in from a side with solid ground behind it, and keeps to such a side in a close fight.
 * When there is no such side, as in the middle of a small platform, it fights as anywhere else.
 */
final class Verge {
    static final int SIDES = 16;
    private static final double SIDE = Math.PI * 2 / SIDES, STEP = 0.5;
    /** How far a plain hit sends a wolf, and by how much every level of knockback and a sprint add to it. */
    private static final double PUSH = 2.2, LEVEL = 1.2, MOST = 4;
    /** The distance at which most wolves are hit on their way in, and the least that matters. */
    private static final double ENTRY = 3, CLOSE = 0.8;
    /** Someone who runs at a wolf gets this close to a wolf that waits out of reach. */
    private static final double DASH = 4.4;
    private static final int RINGS = (int) ((DASH + MOST) / STEP) + 1;
    private static final int LOOK = 4, DEEP = 4;

    /** One bit for every half block on each side of the opponent. */
    private final int[] drops = new int[SIDES];
    private boolean any;
    private double push = PUSH;
    private long looked = -100;

    /** Heat that a wolf does not simply walk out of. */
    private static boolean burns(Material type) {
        return type == Material.LAVA || type == Material.LAVA_CAULDRON || type == Material.FIRE || type == Material.SOUL_FIRE;
    }

    void look(Player p, Location at, long now) {
        if (now - this.looked >= 0 && now - this.looked < LOOK) return;
        this.looked = now;
        this.look(at, p.getInventory().getItemInMainHand().getEnchantmentLevel(Enchantment.KNOCKBACK) + (p.isSprinting() ? 1 : 0));
    }

    /** The ground around an opponent at this place, whose hits push this much harder than plain ones. */
    void look(Location at, int level) {
        this.push = push(level);
        this.any = false;
        World world = at.getWorld();
        int rings = Math.min(RINGS, (int) Math.ceil((DASH + this.push) / STEP));
        for (int i = 0; i < SIDES; i++) {
            this.drops[i] = ray(world, at, Math.cos(i * SIDE), Math.sin(i * SIDE), rings);
            this.any |= this.drops[i] != 0;
        }
    }

    static double push(int level) {
        return Math.min(MOST, PUSH + LEVEL * level);
    }

    private static int ray(World world, Location at, double ux, double uz, int rings) {
        int bits = 0, ground = Location.locToBlock(at.getY() + 0.001), lastX = Integer.MIN_VALUE, lastZ = 0;
        boolean bad = false;
        for (int n = 1; n <= rings; n++) {
            int x = Location.locToBlock(at.getX() + ux * n * STEP), z = Location.locToBlock(at.getZ() + uz * n * STEP);
            if (x != lastX || z != lastZ) {
                lastX = x;
                lastZ = z;
                if (!world.isChunkLoaded(x >> 4, z >> 4)) return bits;
                Block feet = world.getBlockAt(x, ground, z);
                // A wall stops the wolf.
                if (!feet.isPassable()) return bits;
                bad = true;
                for (int y = ground; y >= ground - DEEP && y >= world.getMinHeight(); y--) {
                    Block b = world.getBlockAt(x, y, z);
                    if (burns(b.getType())) break;
                    if (b.getType() == Material.WATER || !b.isPassable()) {
                        ground = Math.min(ground, y + 1);
                        bad = false;
                        break;
                    }
                }
            }
            if (bad) bits |= 1 << n;
        }
        return bits;
    }

    /** Whether a hit on a wolf at this distance on this side sends it over an edge. */
    static boolean falls(int drops, double d, double push) {
        double from = Math.clamp(d, CLOSE, ENTRY), to = Math.clamp(d, CLOSE, DASH) + push;
        for (int n = (int) Math.ceil(from / STEP); n * STEP <= to; n++) if ((drops >> n & 1) != 0) return true;
        return false;
    }

    private boolean falls(int side, double d) {
        return falls(this.drops[Math.floorMod(side, SIDES)], d, this.push);
    }

    boolean risky(double angle, double d) {
        if (!this.any) return false;
        double side = angle / SIDE;
        return this.falls((int) Math.floor(side), d) || this.falls((int) Math.ceil(side), d);
    }

    /** The nearest side with ground behind it, or NaN. */
    double safe(double angle, double d) {
        return this.safe(angle, d, null);
    }

    /** The same, away from the places that others already have. */
    double safe(double angle, double d, double[] taken) {
        for (double room = taken == null ? 0 : 1.1; room > -0.5; room -= 0.55) {
            for (int i = 0; i <= SIDES / 2; i++) for (int way = 1; way >= -1; way -= 2) {
                double to = angle + way * i * SIDE;
                if (this.risky(to, d)) continue;
                boolean free = true;
                if (taken != null && room > 0) for (double other : taken) if (Math.abs(Math.IEEEremainder(other - to, Math.PI * 2)) < room) free = false;
                if (free) return to;
            }
        }
        return Double.NaN;
    }

    /** How much of the way round from one side to another has an edge behind it. */
    double risk(double angle, double turn, double d) {
        int steps = Math.max(1, (int) Math.ceil(Math.abs(turn) / SIDE)), bad = 0;
        for (int i = 1; i <= steps; i++) if (this.risky(angle + turn * i / steps, d)) bad++;
        return bad * SIDE;
    }

    void clear() {
        this.any = false;
        Arrays.fill(this.drops, 0);
    }

    boolean any() {
        return this.any;
    }

    /** One wolf on its way out from between the opponent and an edge. */
    static final class Way {
        private static final int LONGEST = 50, REST = 40;
        private static final double FAR = 7;
        private long since = -100, last = -100, until;
        private int side;
        private Location goal;

        void reset() {
            this.since = this.last = -100;
            this.until = 0;
            this.side = 0;
            this.goal = null;
        }

        private boolean steer(Companion c, Pack.State s, Player p, Location from, Location at, long now) {
            Verge verge = Pack.role(p, c.ownerId).verge;
            if (!verge.any || now < this.until || !AfterRetreat.onFoot(c, p, from, now, true, false) || Puddle.deep(p) || NarrowLane.unsafe(c, from)
                || Math.abs(from.getY() - at.getY()) > 1.3) return false;
            double x = from.getX() - at.getX(), z = from.getZ() - at.getZ(), d = Math.hypot(x, z), a = Math.atan2(z, x);
            if (d > FAR || d < 0.1 || !verge.risky(a, d)) return false;
            double reach = BiteWindow.reach(p), to = verge.safe(a, d);
            if (Double.isNaN(to)) return false;
            if (now - this.last > 5) {
                this.since = now;
                this.side = 0;
            }
            if (now - this.since > LONGEST) {
                this.until = now + REST;
                return false;
            }
            double left = Math.IEEEremainder(to - a, Math.PI * 2);
            if (this.side == 0) this.side = left < 0 ? -1 : 1;
            // Out of reach it keeps its distance. Within reach the shortest way out is close past the opponent.
            double wide = d > reach - 0.4 ? Math.max(d, reach + 0.7) : Math.clamp(d * 0.8, 0.95, 1.6);
            // On the brink there is no way round at the same distance. Then it goes past the opponent as well.
            for (double near = 1; near > 0.3; near -= 0.3) for (int way : new int[] {this.side, -this.side}) {
                double r = Math.max(0.95, wide * near), turn = a + way * (near == 1 && d > reach - 0.4 ? Math.min(0.5, 1.9 / r) : 1.1);
                Location stand = Cling.way(c, s, p, from, new Location(from.getWorld(), at.getX() + Math.cos(turn) * r, from.getY(), at.getZ() + Math.sin(turn) * r), now);
                if (stand == null || OwnerIntent.horizontalSquared(from, stand) < 0.04 || !Precision.steer(c.wolf, stand, Pace.WALK)) continue;
                this.side = way;
                this.goal = stand;
                this.last = now;
                return true;
            }
            this.until = now + REST / 4;
            return false;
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
            if (this.goal == null || now != this.last + 1 || s.goal != this.goal || !s.controlling || c.wolf.getPathfinder().hasPath()) return;
            if (this.steer(c, s, p, c.wolf.getLocation(), p.getLocation(), now)) s.goal = this.goal;
        }
    }
}
