package dev.trailfang;

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import java.lang.reflect.Proxy;
import java.util.Collection;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockSupport;
import org.bukkit.block.data.Openable;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockGrowEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.LeavesDecayEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.event.block.BlockRedstoneEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.util.BoundingBox;

/**
 * Tick-scoped unified local collision plane & geometric scan budget guard.
 *
 * Shares per-block voxel collision shapes, water/danger flags, and footing checks
 * across Traversal, Footwork, FineRoute, Clearance, GuardRoom, Brush, and LowStep
 * within a single server tick. Invalidated immediately on any block change and
 * cleared unconditionally at ServerTickEndEvent.
 */
final class CollisionPlane implements Listener {
    static final BoundingBox[] EMPTY = new BoundingBox[0];
    private static final int MAX_CELLS_PER_WORLD = 8192;

    static volatile boolean cacheEnabled = true;
    static volatile int maxLocalScansPerTick = 0; // 0 = unlimited unless set by Settings
    static volatile int maxClearanceBoxes = 96;
    private static volatile boolean forceEnableProxyCache;

    private static final Map<World, HashMap<Long, Cell>> worlds = new IdentityHashMap<>();
    private static long budgetTick = Long.MIN_VALUE;
    private static int scansThisTick;

    // Cumulative diagnostics counters
    private static long totalHits;
    private static long totalMisses;
    private static long totalInvalidations;
    private static long totalLocalScans;
    private static long totalThrottledScans;

    private final TrailFang app;

    CollisionPlane(TrailFang app) {
        this.app = app;
    }

    static void applySettings(Settings cfg) {
        if (cfg == null) return;
        cacheEnabled = cfg.localCollisionCache;
        maxLocalScansPerTick = cfg.maxLocalScansPerTick;
        maxClearanceBoxes = cfg.maxClearanceBoxes;
    }

    static void forceEnableForTests(boolean enabled) {
        forceEnableProxyCache = enabled;
        clearAll();
    }

    static void resetMetrics() {
        totalHits = 0;
        totalMisses = 0;
        totalInvalidations = 0;
        totalLocalScans = 0;
        totalThrottledScans = 0;
        scansThisTick = 0;
        budgetTick = Long.MIN_VALUE;
    }

    static long totalHits() { return totalHits; }
    static long totalMisses() { return totalMisses; }
    static long totalInvalidations() { return totalInvalidations; }
    static long totalLocalScans() { return totalLocalScans; }
    static long totalThrottledScans() { return totalThrottledScans; }
    static int scansThisTick() { return scansThisTick; }

    static double hitRate() {
        long total = totalHits + totalMisses;
        return total == 0 ? 0.0 : (100.0 * totalHits) / total;
    }

    static int cachedCells() {
        int sum = 0;
        for (var map : worlds.values()) sum += map.size();
        return sum;
    }

    static void beginTick(long tick) {
        budgetTick = tick;
        scansThisTick = 0;
    }

    static boolean reserveLocalScan(TrailFang app) {
        int limit = (app != null && app.cfg != null && app.cfg.initialized) ? app.cfg.maxLocalScansPerTick : maxLocalScansPerTick;
        if (limit <= 0) {
            totalLocalScans++;
            return true;
        }
        long now = app != null ? app.time : budgetTick;
        if (now != budgetTick) {
            budgetTick = now;
            scansThisTick = 0;
        }
        if (scansThisTick >= limit) {
            totalThrottledScans++;
            return false;
        }
        scansThisTick++;
        totalLocalScans++;
        return true;
    }

    static int clearanceBoxLimit(TrailFang app) {
        return (app != null && app.cfg != null && app.cfg.initialized) ? app.cfg.maxClearanceBoxes : maxClearanceBoxes;
    }

    private static long pack(int x, int y, int z) {
        return (((long) x & 0x3FFFFFFL) << 38) | (((long) z & 0x3FFFFFFL) << 12) | ((long) y & 0xFFFL);
    }

    private static boolean canCache(World world) {
        if (!cacheEnabled || world == null) return false;
        return forceEnableProxyCache || !Proxy.isProxyClass(world.getClass());
    }

    static final class Cell {
        final Block block;
        final Material type;
        final boolean air;
        final boolean passable;
        final boolean liquid;
        final boolean danger;
        final BoundingBox[] boxes;
        private byte waterFlag;   // 0 = unknown, 1 = false, 2 = true
        private byte footingFlag; // 0 = unknown, 1 = false, 2 = true
        private byte shapedFlag;  // 0 = unknown, 1 = false, 2 = true

        Cell(Block block) {
            this.block = block;
            this.type = block.getType();
            this.air = isAir(this.type);
            if (this.air) {
                this.passable = true;
                this.liquid = false;
                this.danger = false;
                this.boxes = EMPTY;
                this.waterFlag = 1;
                this.footingFlag = 1;
                this.shapedFlag = 1;
            } else {
                this.passable = block.isPassable();
                this.liquid = block.isLiquid();
                this.danger = Landing.danger(this.type);
                Collection<BoundingBox> raw = block.getCollisionShape().getBoundingBoxes();
                this.boxes = raw.isEmpty() ? EMPTY : raw.toArray(new BoundingBox[0]);
            }
        }

        private static boolean isAir(Material m) {
            return m == Material.AIR || m == Material.CAVE_AIR || m == Material.VOID_AIR;
        }

        boolean waterBlock() {
            if (waterFlag == 0) {
                waterFlag = (byte) (ShoreApproach.waterBlock(block) ? 2 : 1);
            }
            return waterFlag == 2;
        }

        boolean fullCube() {
            if (boxes.length != 1) return false;
            BoundingBox b = boxes[0];
            return b.getMinX() == 0 && b.getMinY() == 0 && b.getMinZ() == 0
                    && b.getMaxX() == 1 && b.getMaxY() == 1 && b.getMaxZ() == 1;
        }

        boolean leafCube() {
            return !liquid && !passable && fullCube();
        }

        boolean footing() {
            if (footingFlag == 0) {
                var data = block.getBlockData();
                boolean ok = data instanceof Leaves
                        ? leafCube()
                        : !waterBlock() && data.isFaceSturdy(BlockFace.UP, BlockSupport.FULL);
                footingFlag = (byte) (ok ? 2 : 1);
            }
            return footingFlag == 2;
        }

        boolean shaped() {
            if (shapedFlag == 0) {
                boolean s;
                if (Traversal.irregular(type)) {
                    s = true;
                } else if (type == Material.AIR || type == Material.CAVE_AIR || type == Material.VOID_AIR
                        || type == Material.WATER || type == Material.LAVA || type == Material.STONE
                        || type == Material.DIRT || type == Material.GRASS_BLOCK || type == Material.GRAVEL
                        || type == Material.SAND || type == Material.COBBLESTONE || type == Material.GLASS) {
                    s = false;
                } else if (boxes.length == 0) {
                    s = false;
                } else {
                    s = !fullCube();
                }
                shapedFlag = (byte) (s ? 2 : 1);
            }
            return shapedFlag == 2;
        }
    }

    static Cell sample(World world, int x, int y, int z) {
        if (!canCache(world)) {
            return new Cell(world.getBlockAt(x, y, z));
        }
        HashMap<Long, Cell> plane = worlds.get(world);
        if (plane == null) {
            plane = new HashMap<>(256);
            worlds.put(world, plane);
        }
        long key = pack(x, y, z);
        Cell hit = plane.get(key);
        if (hit != null) {
            totalHits++;
            return hit;
        }
        totalMisses++;
        Cell created = new Cell(world.getBlockAt(x, y, z));
        if (plane.size() < MAX_CELLS_PER_WORLD) {
            plane.put(key, created);
        }
        return created;
    }

    static BoundingBox[] boxes(World world, int x, int y, int z) {
        return sample(world, x, y, z).boxes;
    }

    /** One block is about to change, or has just done so. */
    private void changed(Block block) {
        invalidate(block.getWorld());
        if (app != null) app.atlas.changed(block);
        if (app != null) app.meshes.changed(block);
        if (app != null) app.boldMeshes.changed(block);
    }

    /** Many blocks at once. */
    private void rebuilt(World world) {
        invalidate(world);
        if (app != null) app.atlas.forget(world);
        if (app != null) app.meshes.forget(world);
        if (app != null) app.boldMeshes.forget(world);
    }

    static void invalidate(World world) {
        if (world == null) return;
        HashMap<Long, Cell> plane = worlds.get(world);
        if (plane != null && !plane.isEmpty()) {
            plane.clear();
            totalInvalidations++;
        }
    }

    static void clearAll() {
        worlds.clear();
        scansThisTick = 0;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onTickEnd(ServerTickEndEvent event) {
        clearAll();
    }

    @EventHandler
    public void onDisable(PluginDisableEvent event) {
        if (event.getPlugin() == app) {
            clearAll();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (e instanceof BlockMultiPlaceEvent multi) {
            for (var state : multi.getReplacedBlockStates()) changed(state.getBlock());
        } else changed(e.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityChange(EntityChangeBlockEvent e) { changed(e.getBlock()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLeavesDecay(LeavesDecayEvent e) { changed(e.getBlock()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent e) { changed(e.getBlock()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent e) { changed(e.getBlock()); }

    private void chunkChanged(org.bukkit.Chunk chunk) {
        invalidate(chunk.getWorld());
        if (app != null) app.atlas.forget(chunk.getWorld(), chunk.getX(), chunk.getZ());
        if (app != null) app.meshes.chunkChanged(chunk.getWorld(), chunk.getX(), chunk.getZ());
        if (app != null) app.boldMeshes.chunkChanged(chunk.getWorld(), chunk.getX(), chunk.getZ());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChunkLoad(ChunkLoadEvent e) { chunkChanged(e.getChunk()); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChunkUnload(ChunkUnloadEvent e) { chunkChanged(e.getChunk()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onWorldUnload(WorldUnloadEvent e) { rebuilt(e.getWorld()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) { changed(e.getBlock()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFade(BlockFadeEvent e) { changed(e.getBlock()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onForm(BlockFormEvent e) { changed(e.getBlock()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFlow(BlockFromToEvent e) { changed(e.getBlock()); changed(e.getToBlock()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGrow(BlockGrowEvent e) { changed(e.getBlock()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBurn(BlockBurnEvent e) { changed(e.getBlock()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent e) {
        rebuilt(e.getBlock().getWorld());
        if (app != null && !e.isCancelled() && !app.pets.isEmpty()) app.mechanisms.extended(e,app.time);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent e) { rebuilt(e.getBlock().getWorld()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) { rebuilt(e.getBlock().getWorld()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent e) { rebuilt(e.getLocation().getWorld()); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRedstone(BlockRedstoneEvent e) {
        if (e.getOldCurrent() == 0 || e.getNewCurrent() == 0) {
            changed(e.getBlock());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() == Action.RIGHT_CLICK_BLOCK && e.getClickedBlock() != null
                && e.getClickedBlock().getBlockData() instanceof Openable) {
            changed(e.getClickedBlock());
        }
    }
}
