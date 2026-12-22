package dev.trailfang;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Openable;

/**
 * The way to one place from everywhere around it, so a whole pack can share it.
 *
 * It spreads from the target outwards, cheapest ground first, a few cells per tick.
 * Each cell knows the next one towards the target. Drops, lava, fire and water cost
 * extra, so a slightly longer safe way wins. This is only a guide: vanilla pathfinding still
 * finds and walks every stretch, and may refuse what this map got wrong.
 */
final class TerrainMap {
    static final int RADIUS = 40;
    private static final int UP = 16;
    private static final int SIDE = 2 * RADIUS + 1;
    private static final int LAYERS = 2 * UP + 1;
    private static final int MAX_CELLS = 9000;
    /** Falling further than this hurts a wolf. */
    private static final int DROP = 3;
    private static final float LEDGE = 1.5F;
    private static final float HEAT = 8.0F;
    private static final float SWIM = 6.0F;

    private static final byte UNKNOWN = 0;
    private static final byte OPEN = 1;
    private static final byte WATER = 2;
    private static final byte FLOOR = 3;
    /** Neither a place to be nor to stand on: fences, closed doors, unloaded chunks. */
    private static final byte WALL = 4;
    private static final byte HARM = 5;

    private static final int[][] WAYS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
    private static final int[] START_HEIGHTS = {0, 1, -1, -2, -3};

    final World world;
    final Location root;
    final long builtAt;
    private final int west;
    private final int bottom;
    private final int north;
    private final byte[] blocks = new byte[SIDE * SIDE * LAYERS];
    /** 0: not looked at yet, otherwise 1 + the extra cost of the cell. */
    private final float[] extra = new float[SIDE * SIDE * LAYERS];
    private final float[] cost = new float[SIDE * SIDE * LAYERS];
    private final int[] next = new int[SIDE * SIDE * LAYERS];
    private final boolean[] settled = new boolean[SIDE * SIDE * LAYERS];
    private int[] heap = new int[512];
    private float[] keys = new float[512];
    private int open;
    private int cells;

    private TerrainMap(Location root, long now) {
        this.world = root.getWorld();
        this.root = root.clone();
        this.builtAt = now;
        this.west = root.getBlockX() - RADIUS;
        this.bottom = root.getBlockY() - UP;
        this.north = root.getBlockZ() - RADIUS;
        Arrays.fill(this.next, -1);
    }

    /** Null while the target is in the air or somewhere no wolf could stand. */
    static TerrainMap from(Location target, long now) {
        // Check the small column before allocating the full 81 x 81 x 33 search area.
        World world = target.getWorld();
        int x = target.getBlockX(), z = target.getBlockZ();
        for (int dy : START_HEIGHTS) {
            int y = target.getBlockY() + dy;
            byte here = look(world, x, y, z);
            if (here != WATER && here != OPEN) continue;
            if (!stand(here, look(world, x, y + (here == WATER ? 1 : -1), z))) continue;
            TerrainMap map = new TerrainMap(target, now);
            int start = map.index(x, y, z);
            map.next[start] = start;
            map.push(start, 0);
            return map;
        }
        return null;
    }

    boolean finished() {
        return this.open == 0 || this.cells >= MAX_CELLS;
    }

    int cells() {
        return this.cells;
    }

    /** Spreads by at most this many cells and returns how many it took. */
    int grow(int limit) {
        int done = 0;
        while (done < limit && !this.finished()) {
            int cell = this.pop();
            if (!this.settled[cell]) {
                this.settled[cell] = true;
                this.cells++;
                done++;
                this.spread(cell);
            }
        }
        return done;
    }

    /** From every neighbour a wolf could come from. The step is taken from there to here. */
    private void spread(int to) {
        int x = to % SIDE, z = to / SIDE % SIDE, y = to / (SIDE * SIDE);
        for (int[] way : WAYS) {
            int i = x + way[0], k = z + way[1];
            if (i < 1 || k < 1 || i >= SIDE - 1 || k >= SIDE - 1) continue;
            boolean diagonal = way[0] != 0 && way[1] != 0;
            for (int j = Math.min(LAYERS - 2, y + (diagonal ? 0 : DROP)); j >= Math.max(1, y - (diagonal ? 0 : 1)); j--) {
                int from = at(i, j, k);
                if (this.settled[from] || !this.stand(from)) continue;
                // No cutting the corner of a wall, nor of a pit.
                if (diagonal && !(this.stand(at(i, y, z)) && this.stand(at(x, y, k)))) continue;
                if (j < y && !this.free(at(i, j + 1, k))) continue;
                if (j > y && !this.shaft(x, y + 1, j, z)) continue;
                float price = this.cost[to] + (diagonal ? 1.414F : 1.0F) + Math.abs(j - y) * 0.5F + this.extra(to);
                if (this.next[from] < 0 || price < this.cost[from]) {
                    this.cost[from] = price;
                    this.next[from] = to;
                    this.push(from, price);
                }
            }
        }
    }

    private boolean shaft(int x, int low, int high, int z) {
        for (int y = low; y <= high; y++) {
            if (!this.free(at(x, y, z))) return false;
        }
        return true;
    }

    /** The same test without a map: three places in a row beside a drop, or one beside lava or fire. */
    static boolean dangerous(List<Location> steps) {
        int ledges = 0;
        for (int i = 0; i < Math.min(40, steps.size()); i++) {
            Location step = steps.get(i);
            if (!Traversal.loaded(step)) return false;
            World world = step.getWorld();
            int x = step.getBlockX(), y = step.getBlockY(), z = step.getBlockZ();
            boolean ledge = false;
            for (int n = 0; n < 4; n++) {
                int side = x + WAYS[n][0], k = z + WAYS[n][1];
                if (!world.isChunkLoaded(side >> 4, k >> 4)) continue;
                if (Footing.hot(world.getBlockAt(side, y - 1, k).getType()) || Footing.hot(world.getBlockAt(side, y, k).getType())) return true;
                if (ledge) continue;
                int depth = 0;
                while (depth <= DROP && y - depth > world.getMinHeight() && world.getBlockAt(side, y - depth, k).getType() == Material.AIR) depth++;
                ledge = depth > DROP;
            }
            ledges = ledge ? ledges + 1 : 0;
            if (ledges >= 3) return true;
        }
        return false;
    }

    /** Whether the way from here is already known. */
    boolean knows(Location from) {
        return this.locate(from) >= 0;
    }

    /** Middle of each cell from here to the target, or an empty list. */
    List<Location> route(Location from) {
        List<Location> steps = new ArrayList<>();
        int cell = this.locate(from);
        while (cell >= 0 && steps.size() < 256) {
            steps.add(new Location(this.world, this.west + cell % SIDE + 0.5, this.bottom + cell / (SIDE * SIDE), this.north + cell / SIDE % SIDE + 0.5));
            if (this.next[cell] == cell) break;
            cell = this.next[cell];
        }
        return steps;
    }

    /** How many of these places are next to a drop, lava or fire. */
    int risks(List<Location> steps, int start, int end) {
        int risks = 0;
        for (int i = start; i < Math.min(end, steps.size()); i++) {
            Location step = steps.get(i);
            int cell = this.index(step.getBlockX(), step.getBlockY(), step.getBlockZ());
            if (cell >= 0 && this.inner(cell) && this.stand(cell) && this.risky(cell)) risks++;
        }
        return risks;
    }

    private boolean risky(int cell) {
        float extra = this.extra(cell);
        return extra >= LEDGE && extra != SWIM;
    }

    private int locate(Location from) {
        if (from.getWorld() != this.world) return -1;
        // A body can stand on the edge of a block with its middle over the next one.
        for (int[] side : new int[][]{{0, 0}, {1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            for (int dy : new int[]{0, 1, -1}) {
                int cell = this.index(from.getBlockX() + side[0], from.getBlockY() + dy, from.getBlockZ() + side[1]);
                if (cell >= 0 && this.settled[cell]) return cell;
            }
        }
        return -1;
    }

    // ---- cells ----

    private static int at(int x, int y, int z) {
        return x + SIDE * (z + SIDE * y);
    }

    private int index(int x, int y, int z) {
        x -= this.west;
        y -= this.bottom;
        z -= this.north;
        return x < 0 || y < 0 || z < 0 || x >= SIDE || y >= LAYERS || z >= SIDE ? -1 : at(x, y, z);
    }

    private boolean inner(int cell) {
        int x = cell % SIDE, z = cell / SIDE % SIDE, y = cell / (SIDE * SIDE);
        return x > 0 && z > 0 && y > 0 && x < SIDE - 1 && z < SIDE - 1 && y < LAYERS - 1;
    }

    private boolean free(int cell) {
        byte block = this.block(cell);
        return block == OPEN || block == WATER;
    }

    private boolean stand(int cell) {
        if (cell < 0 || !this.inner(cell)) return false;
        byte here = this.block(cell);
        return (here == OPEN || here == WATER)
            && stand(here, this.block(cell + (here == WATER ? SIDE * SIDE : -SIDE * SIDE)));
    }

    /** Surface water needs air above it. Dry ground needs support below. */
    private static boolean stand(byte here, byte adjacent) {
        return here == WATER ? adjacent == OPEN : here == OPEN && adjacent == FLOOR;
    }

    private float extra(int cell) {
        if (this.extra[cell] == 0) this.extra[cell] = 1 + this.weigh(cell);
        return this.extra[cell] - 1;
    }

    private float weigh(int cell) {
        int layer = SIDE * SIDE;
        boolean ledge = false;
        for (int n = 0; n < WAYS.length; n++) {
            int side = cell + WAYS[n][0] + SIDE * WAYS[n][1];
            if (this.block(side) == HARM || this.block(side - layer) == HARM) return HEAT;
            if (n < 4 && !ledge && this.block(side) == OPEN) {
                int depth = 1;
                while (depth <= DROP && side - depth * layer >= 0 && this.block(side - depth * layer) == OPEN) depth++;
                ledge = depth > DROP;
            }
        }
        return this.block(cell) == WATER ? SWIM : ledge ? LEDGE : 0;
    }

    private byte block(int cell) {
        byte known = this.blocks[cell];
        if (known == UNKNOWN) {
            known = this.blocks[cell] = look(this.world, this.west + cell % SIDE, this.bottom + cell / (SIDE * SIDE), this.north + cell / SIDE % SIDE);
        }
        return known;
    }

    private static byte look(World world, int x, int y, int z) {
        if (y < world.getMinHeight() || y >= world.getMaxHeight() || !world.isChunkLoaded(x >> 4, z >> 4)) return WALL;
        Block block = world.getBlockAt(x, y, z);
        Material type = block.getType();
        switch (type) {
            case AIR, CAVE_AIR, VOID_AIR, SHORT_GRASS -> {
                return OPEN;
            }
            case STONE, DEEPSLATE, DIRT, GRASS_BLOCK, SAND -> {
                return FLOOR;
            }
            case WATER -> {
                return WATER;
            }
            case CACTUS, SWEET_BERRY_BUSH, WITHER_ROSE, POWDER_SNOW, COBWEB -> {
                return HARM;
            }
            default -> {
            }
        }
        if (Footing.hot(type)) return HARM;
        String name = type.name();
        if (name.endsWith("_FENCE") || name.endsWith("_WALL")) return WALL;
        if (block.isPassable()) return OPEN;
        if (name.endsWith("_DOOR") || name.endsWith("_GATE") || name.endsWith("TRAPDOOR")) {
            return block.getBlockData() instanceof Openable leaf && leaf.isOpen() ? OPEN : name.endsWith("TRAPDOOR") ? FLOOR : WALL;
        }
        // A carpet or a thin layer of snow is no step.
        return block.getBoundingBox().getMaxY() - y < 0.2 ? OPEN : FLOOR;
    }

    // ---- cheapest first ----

    private void push(int cell, float key) {
        if (this.open == this.heap.length) {
            this.heap = Arrays.copyOf(this.heap, this.open * 2);
            this.keys = Arrays.copyOf(this.keys, this.open * 2);
        }
        int i = this.open++;
        while (i > 0) {
            int up = (i - 1) / 2;
            if (this.keys[up] <= key) break;
            this.heap[i] = this.heap[up];
            this.keys[i] = this.keys[up];
            i = up;
        }
        this.heap[i] = cell;
        this.keys[i] = key;
    }

    private int pop() {
        int top = this.heap[0];
        int cell = this.heap[--this.open];
        float key = this.keys[this.open];
        int i = 0;
        while (true) {
            int down = 2 * i + 1;
            if (down >= this.open) break;
            if (down + 1 < this.open && this.keys[down + 1] < this.keys[down]) down++;
            if (this.keys[down] >= key) break;
            this.heap[i] = this.heap[down];
            this.keys[i] = this.keys[down];
            i = down;
        }
        this.heap[i] = cell;
        this.keys[i] = key;
        return top;
    }
}
