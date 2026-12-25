package dev.trailfang;

import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.util.BoundingBox;

/** The hitbox mesh of each world, and what all wolves together may spend on it. */
class HitboxMeshes {
    /** Soft planning budget. A started batch and the safety checks on a current stride always finish. */
    private static final long TIME_PER_TICK = 1_000_000;
    private static final int VISITS_AT_ONCE = 16;
    /** Commands and other plugins change blocks without an event, so nothing is kept for longer. */
    private static final int RENEW = 200;
    private static final int DOUBT = 40;
    private static final int MOST_TILES = 60_000;

    private final class Entry {
        final HitboxMesh mesh;
        final long builtAt;
        final Set<Long> chunks = new HashSet<>();

        Entry(World world, long now) {
            this.mesh = new HitboxMesh((x, y, z) -> {
                this.chunks.add(chunk(x >> 4, z >> 4));
                return look(world, x, y, z, HitboxMeshes.this.bold);
            });
            this.builtAt = now;
        }
    }

    private final Map<World, Entry> entries = new IdentityHashMap<>();
    /** Whether ground that only hurts a little counts as ground. */
    private final boolean bold;

    HitboxMeshes() {
        this(false);
    }

    HitboxMeshes(boolean bold) {
        this.bold = bold;
    }

    private long spent;

    HitboxMesh of(World world, long now) {
        Entry entry = this.entries.get(world);
        if (entry == null || now < entry.builtAt || now - entry.builtAt > RENEW || entry.mesh.tiles() > MOST_TILES) {
            if (entry != null) entry.mesh.retire();
            entry = new Entry(world, now);
            this.entries.put(world, entry);
        }
        return entry.mesh;
    }

    boolean current(World world, Object revision) {
        Entry entry = this.entries.get(world);
        return entry != null && entry.mesh.revision() == revision;
    }

    boolean available(long start) {
        return this.spent + (System.nanoTime() - start) < TIME_PER_TICK;
    }

    void charge(long start) {
        this.spent += System.nanoTime() - start;
    }

    /** Includes the direct walk and the search constructor in this tick's planning decision. */
    boolean run(HitboxMesh.Search search, long start) {
        while (this.available(start)) {
            if (search.run(VISITS_AT_ONCE)) return true;
        }
        return false;
    }

    private static long chunk(int x, int z) {
        return ((long) x << 32) | (z & 0xffffffffL);
    }

    void chunkChanged(World world, int x, int z) {
        Entry entry = this.entries.get(world);
        if (entry != null && entry.chunks.contains(chunk(x, z))) this.forget(world);
    }

    void tick(long now) {
        this.spent = 0;
        this.entries.values().removeIf(entry -> {
            if (now >= entry.builtAt && now - entry.builtAt <= RENEW) return false;
            entry.mesh.retire();
            return true;
        });
    }

    void changed(Block block) {
        Entry entry = this.entries.get(block.getWorld());
        if (entry != null) entry.mesh.forget(block.getX(), block.getY(), block.getZ());
    }

    /** A wolf got stuck where there should be a way. */
    void doubt(World world, long now) {
        Entry entry = this.entries.get(world);
        if (entry != null && now - entry.builtAt > DOUBT) this.forget(world);
    }

    void forget(World world) {
        Entry removed = this.entries.remove(world);
        if (removed != null) removed.mesh.retire();
    }

    private static HitboxMesh.Shape look(World world, int x, int y, int z, boolean bold) {
        if (!world.isChunkLoaded(x >> 4, z >> 4)) return HitboxMesh.Shape.CLOSED;
        Block block = world.getBlockAt(x, y, z);
        Material type = block.getType();
        if (type.isAir()) return HitboxMesh.Shape.EMPTY;
        boolean sharp = LowStep.point(block);
        boolean weak = bold && WeakGround.is(type);
        if (Landing.danger(type) && !sharp && !weak) return new HitboxMesh.Shape(new double[0][], false, true, false);
        // The surface is dry land. A wolf that has to swim leaves it to the other pathfinders.
        if (block.isLiquid() || type == Material.BUBBLE_COLUMN || block.getBlockData() instanceof Waterlogged wet && wet.isWaterlogged()
            || ShoreApproach.waterBlock(block)) {
            return HitboxMesh.Shape.CLOSED;
        }
        Collection<BoundingBox> boxes = block.getCollisionShape().getBoundingBoxes();
        if (boxes.isEmpty()) return weak ? new HitboxMesh.Shape(new double[0][], false, false, false, false, true) : HitboxMesh.Shape.EMPTY;
        double[][] all = new double[boxes.size()][];
        int n = 0;
        for (BoundingBox b : boxes) {
            all[n++] = new double[]{b.getMinX(), b.getMinY(), b.getMinZ(), b.getMaxX(), b.getMaxY(), b.getMaxZ()};
        }
        String name = type.name();
        boolean floor = !name.endsWith("_FENCE") && !name.endsWith("_WALL") && !name.endsWith("_FENCE_GATE");
        if (n == 1 && floor && !weak && Arrays.equals(all[0], HitboxMesh.Shape.CUBE.boxes()[0])) return HitboxMesh.Shape.CUBE;
        return new HitboxMesh.Shape(all, floor, false, false, sharp, weak);
    }
}
