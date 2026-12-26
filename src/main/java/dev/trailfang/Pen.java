package dev.trailfang;

import java.util.Comparator;
import java.util.HashSet;
import java.util.PriorityQueue;
import java.util.Set;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.util.BoundingBox;

/**
 * Whether an animal is kept by somebody: it cannot walk away from where it stands. A fence, a closed gate,
 * a wall, a ditch and a barn all count, an open gate does not. In doubt it is kept.
 *
 * <p>The search heads outwards, so that it is over after a few steps in the open.
 */
final class Pen {
    /** An animal that gets this far is free. */
    static final int OUT = 32;
    /** Places looked at before giving up. */
    static final int MOST = 3000;
    private static final int DROP = 3;

    enum Cell { OPEN, WATER, SOLID, TALL, UNKNOWN }

    interface Ground {
        Cell at(int x, int y, int z);
    }

    private record Spot(int x, int y, int z) {}

    private final Ground ground;
    /** Places inside pens that were found before, for the other animals in them. */
    private final Set<Spot> kept = new HashSet<>();

    Pen(Ground ground) {
        this.ground = ground;
    }

    static Pen in(World world) {
        return new Pen((x, y, z) -> {
            if (y < world.getMinHeight() || y >= world.getMaxHeight()) return Cell.OPEN;
            if (!world.isChunkLoaded(x >> 4, z >> 4)) return Cell.UNKNOWN;
            Block b = world.getBlockAt(x, y, z);
            if (b.getType() == Material.WATER) return Cell.WATER;
            if (b.isPassable()) return Cell.OPEN;
            double top = 0;
            for (BoundingBox box : b.getCollisionShape().getBoundingBoxes()) top = Math.max(top, box.getMaxY());
            return top > 1 ? Cell.TALL : Cell.SOLID;
        });
    }

    private boolean room(int x, int y, int z) {
        return this.passable(x, y, z) && this.passable(x, y + 1, z);
    }

    private boolean passable(int x, int y, int z) {
        Cell c = this.ground.at(x, y, z);
        return c == Cell.OPEN || c == Cell.WATER;
    }

    private boolean stands(int x, int y, int z) {
        Cell below = this.ground.at(x, y - 1, z);
        return below == Cell.SOLID || below == Cell.WATER || this.ground.at(x, y, z) == Cell.WATER;
    }

    /** Where an animal ends up that goes to the next block, or null if it cannot. */
    private Spot step(Spot from, int x, int z) {
        if (this.room(x, from.y, z)) {
            for (int y = from.y; y >= from.y - DROP; y--) {
                if (y < from.y && !this.passable(x, y, z)) return null;
                if (this.stands(x, y, z)) return new Spot(x, y, z);
            }
            return null;
        }
        return this.passable(from.x, from.y + 2, from.z) && this.room(x, from.y + 1, z) && this.stands(x, from.y + 1, z)
            ? new Spot(x, from.y + 1, z) : null;
    }

    boolean keeps(int x, int y, int z) {
        Spot start = new Spot(x, y, z);
        // An animal on a slab or a path stands inside of that block.
        if (!this.passable(x, y, z)) start = new Spot(x, y + 1, z);
        if (this.kept.contains(start)) return true;
        Set<Spot> seen = new HashSet<>();
        PriorityQueue<Spot> next = new PriorityQueue<>(Comparator.comparingInt((Spot s) -> -distance(s, x, z)));
        seen.add(start);
        next.add(start);
        while (!next.isEmpty() && seen.size() < MOST) {
            Spot at = next.poll();
            if (distance(at, x, z) >= OUT * OUT) return false;
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                Spot to = this.step(at, at.x + d[0], at.z + d[1]);
                if (to != null && seen.add(to)) next.add(to);
            }
        }
        this.kept.addAll(seen);
        return true;
    }

    private static int distance(Spot s, int x, int z) {
        return (s.x - x) * (s.x - x) + (s.z - z) * (s.z - z);
    }
}
