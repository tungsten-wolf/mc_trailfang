package dev.trailfang;

import java.util.Arrays;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.Map;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.util.BoundingBox;

/** The hitbox mesh of each world, and what all wolves together may spend on it. */
final class HitboxMeshes {
    /** All searches together, in nanoseconds per tick. New ground costs about twenty times as much as known ground. */
    private static final long TIME_PER_TICK = 1_000_000;
    private static final int VISITS_AT_ONCE = 16;
    /** Commands and other plugins change blocks without an event, so nothing is kept for longer. */
    private static final int RENEW = 200;
    private static final int DOUBT = 40;
    private static final int MOST_TILES = 60_000;

    private static final class Entry {
        final HitboxMesh mesh;
        final long builtAt;

        Entry(HitboxMesh mesh, long now) {
            this.mesh = mesh;
            this.builtAt = now;
        }
    }

    private final Map<World, Entry> entries = new IdentityHashMap<>();
    private long spent;

    HitboxMesh of(World world, long now) {
        Entry entry = this.entries.get(world);
        if (entry == null || now < entry.builtAt || now - entry.builtAt > RENEW || entry.mesh.tiles() > MOST_TILES) {
            entry = new Entry(new HitboxMesh((x, y, z) -> look(world, x, y, z)), now);
            this.entries.put(world, entry);
        }
        return entry.mesh;
    }

    /** Lets a search go on within what is left of this tick. True once it has an answer. */
    boolean run(HitboxMesh.Search search) {
        boolean done = false;
        long last = System.nanoTime();
        while (!done && this.spent < TIME_PER_TICK) {
            done = search.run(VISITS_AT_ONCE);
            long now = System.nanoTime();
            this.spent += now - last;
            last = now;
        }
        return done;
    }

    void tick(long now) {
        this.spent = 0;
        this.entries.values().removeIf(entry -> now < entry.builtAt || now - entry.builtAt > RENEW);
    }

    void changed(Block block) {
        Entry entry = this.entries.get(block.getWorld());
        if (entry != null) entry.mesh.forget(block.getX(), block.getY(), block.getZ());
    }

    /** A wolf got stuck where there should be a way. */
    void doubt(World world, long now) {
        Entry entry = this.entries.get(world);
        if (entry != null && now - entry.builtAt > DOUBT) this.entries.remove(world);
    }

    void forget(World world) {
        this.entries.remove(world);
    }

    private static HitboxMesh.Shape look(World world, int x, int y, int z) {
        if (!world.isChunkLoaded(x >> 4, z >> 4)) return HitboxMesh.Shape.CLOSED;
        Block block = world.getBlockAt(x, y, z);
        Material type = block.getType();
        if (type.isAir()) return HitboxMesh.Shape.EMPTY;
        if (Landing.danger(type)) return new HitboxMesh.Shape(new double[0][], false, true, false);
        // The surface is dry land. A wolf that has to swim leaves it to the other pathfinders.
        if (block.isLiquid() || type == Material.BUBBLE_COLUMN || block.getBlockData() instanceof Waterlogged wet && wet.isWaterlogged()
            || ShoreApproach.waterBlock(block)) {
            return HitboxMesh.Shape.CLOSED;
        }
        Collection<BoundingBox> boxes = block.getCollisionShape().getBoundingBoxes();
        if (boxes.isEmpty()) return HitboxMesh.Shape.EMPTY;
        double[][] all = new double[boxes.size()][];
        int n = 0;
        for (BoundingBox b : boxes) {
            all[n++] = new double[]{b.getMinX(), b.getMinY(), b.getMinZ(), b.getMaxX(), b.getMaxY(), b.getMaxZ()};
        }
        String name = type.name();
        boolean floor = !name.endsWith("_FENCE") && !name.endsWith("_WALL") && !name.endsWith("_FENCE_GATE");
        if (n == 1 && floor && Arrays.equals(all[0], HitboxMesh.Shape.CUBE.boxes()[0])) return HitboxMesh.Shape.CUBE;
        return new HitboxMesh.Shape(all, floor, false, false);
    }
}
