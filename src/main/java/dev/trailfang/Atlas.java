package dev.trailfang;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;

/**
 * Copies of the loaded ground, and one thread that searches them.
 *
 * The server thread only copies chunks, a few in a tick, and hands them over. Reading blocks, working out shapes and
 * looking for the way happen elsewhere, so a search may cover a whole cave system without costing the server a tick.
 * Copies are never written to the world. Whatever a wolf then does is checked against the live blocks again.
 */
final class Atlas {
    /** Chunk copies in one tick, for all worlds. */
    private static final int COPIES = 6;
    private static final int MOST_CHUNKS = 324;
    /** Commands change blocks without telling anyone. */
    private static final int FRESH = 200;
    private static final int UNUSED = 1200;
    /** Copies on every side of the straight line between a wolf and where it is going. */
    private static final int MARGIN = 20;
    private static final int MOST_WAITING = 24;
    private static final int ROUNDS = 3;

    /** One chunk as it was when it was copied. Blocks are looked up when a search first comes by. */
    static final class Slab {
        final ChunkSnapshot shot;
        final long copied;
        volatile long used;
        final int bottom;
        final AtlasCell[][] cells;

        Slab(ChunkSnapshot shot, long now, int bottom, int sections) {
            this.shot = shot;
            this.copied = this.used = now;
            this.bottom = bottom;
            this.cells = new AtlasCell[sections][];
        }

        /** Both threads fill these in. A second array would lose what the first one holds. */
        synchronized AtlasCell[] section(int i) {
            AtlasCell[] section = this.cells[i];
            if (section == null) {
                section = new AtlasCell[4096];
                if (this.shot.isSectionEmpty(i)) java.util.Arrays.fill(section, AtlasCell.AIR);
                this.cells[i] = section;
            }
            return section;
        }
    }

    /** The answer arrives some ticks later, or never when the plugin stops. */
    static final class Job {
        final UUID world;
        final AtlasSearch.Request ask;
        final Location any;
        final long asked;
        final Map<Long, Slab> ground = new ConcurrentHashMap<>();
        final java.util.Set<Long> missing = ConcurrentHashMap.newKeySet();
        final java.util.Set<Long> wanted = new HashSet<>();
        int rounds;
        volatile AtlasSearch.Result found;
        volatile AtlasSearch.Result result;
        volatile boolean dropped, failed;
        volatile long nanos;

        // Only the server thread attaches or releases readers. The
        // worker sees an immutable request and tests dropped as before.
        private int readers = 1;

        Job(UUID world, Location at, AtlasSearch.Request ask, long now) {
            this.world = world;
            this.ask = ask;
            this.any = at;
            this.asked = now;
        }

        boolean attach(UUID id, AtlasSearch.Request request, long now) {
            if (!request.bankRise() || now < asked || now - asked > 6 || dropped || failed
                    || result != null || !world.equals(id) || !ask.equals(request)) return false;
            readers++;
            return true;
        }

        void release() {
            if (--readers == 0 && result == null) dropped = true;
        }
    }

    private final Map<UUID, Map<Long, Slab>> worlds = new HashMap<>();
    private final Map<BlockData, AtlasCell> kinds = new ConcurrentHashMap<>();
    private final ArrayDeque<Job> waiting = new ArrayDeque<>();
    private final List<Job> running = new ArrayList<>();
    private final Map<UUID, java.util.Set<Block>> touched = new HashMap<>();
    private ExecutorService worker;
    private long now;
    private int copies;
    long searches, slowest, total;


    static long key(int cx, int cz) {
        return (long) cx << 32 | cz & 0xFFFFFFFFL;
    }

    // A short crossing can close while copies for a large detour are queued.
    // Try the nearby banks first. Keep the usual full search for long trips.
    static int firstMargin(AtlasSearch.Request ask) {
        int span = Math.max(Math.abs(ask.x() - ask.gx()), Math.abs(ask.z() - ask.gz()));
        return ask.jump() && span <= 24 ? 8 : MARGIN;
    }

    static void area(java.util.Set<Long> wanted, AtlasSearch.Request ask, int margin) {
        int x1 = Math.min(ask.x(), ask.gx()) - margin >> 4, x2 = Math.max(ask.x(), ask.gx()) + margin >> 4;
        int z1 = Math.min(ask.z(), ask.gz()) - margin >> 4, z2 = Math.max(ask.z(), ask.gz()) + margin >> 4;
        for (int x = x1; x <= x2; x++) for (int z = z1; z <= z2; z++) wanted.add(key(x, z));
    }

    /** Null when too much is waiting already. */
    Job ask(World world, AtlasSearch.Request ask, long now) {
        UUID id = world.getUID();
        if (ask.bankRise()) {
            // A pack can emerge onto the same single block. Each wolf
            // still checks its actual launch, landing and live hazards.
            for (Job j : this.running) if (j.attach(id, ask, now)) return j;
            for (Job j : this.waiting) if (j.attach(id, ask, now)) return j;
        }
        if (this.waiting.size() + this.running.size() >= MOST_WAITING) return null;
        Job job = new Job(id, new Location(world, ask.x(), ask.y(), ask.z()), ask, now);
        area(job.wanted, ask, firstMargin(ask));
        this.waiting.add(job);
        this.pump();
        return job;
    }

    void tick(long now) {
        this.now = now;
        this.copies = 0;
        this.patch();
        for (Iterator<Job> it = this.running.iterator(); it.hasNext(); ) {
            Job job = it.next();
            AtlasSearch.Result found = job.found;
            if (found == null && !job.failed) continue;
            it.remove();
            if (job.failed || job.dropped) {
                job.result = new AtlasSearch.Result(AtlasSearch.End.LIMIT, List.of(), 0, 0);
                continue;
            }
            this.searches++;
            this.total += job.nanos;
            this.slowest = Math.max(this.slowest, job.nanos);
            // The way may lead through chunks that nobody had copied. Then look again with those.
            boolean local = firstMargin(job.ask) < MARGIN;
            if (found.end() == AtlasSearch.End.CLOSED && job.rounds < ROUNDS + (local ? 1 : 0)) {
                World world = org.bukkit.Bukkit.getWorld(job.world);
                job.missing.removeIf(k -> world == null || !world.isChunkLoaded((int) (k >> 32), (int) (long) k));
                if (!job.missing.isEmpty()) {
                    // A missing neighbour was closed to the worker. Restore all
                    // three ordinary rounds, still at most six copies per tick.
                    if (local && job.rounds == 1) {
                        area(job.wanted, job.ask, MARGIN);
                        job.wanted.removeAll(job.ground.keySet());
                    }
                    job.wanted.addAll(job.missing);
                    job.missing.clear();
                    job.found = null;
                    this.waiting.add(job);
                    continue;
                }
            }
            job.result = found;
        }
        this.pump();
        if (now % 100 == 0) this.tidy(now);
        Throwable failed = this.fault;
        this.fault = null;
        // Let the usual report of broken parts tell the administrator.
        if (failed != null) throw new IllegalStateException("A route search failed", failed);
    }

    private void pump() {
        for (Iterator<Job> it = this.waiting.iterator(); it.hasNext(); ) {
            Job job = it.next();
            if (job.dropped) {
                it.remove();
                continue;
            }
            World world = org.bukkit.Bukkit.getWorld(job.world);
            if (world == null) {
                it.remove();
                job.result = new AtlasSearch.Result(AtlasSearch.End.CLOSED, List.of(), 0, 0);
                continue;
            }
            if (!this.gather(world, job)) return;
            it.remove();
            this.start(job);
        }
    }

    // A newly exposed shelf may have changed while this wolf was still
    // swimming. Re-read only old copies touching its first three steps.
    // Keep the per-tick limit and the loaded-chunks-only check in gather.
    static boolean stale(AtlasSearch.Request ask, int cx, int cz, long age) {
        if (age > FRESH) return true;
        if (age <= 40 || !ask.bankRise() || !ask.jump() || ask.gy() <= ask.y() + 1.3) return false;
        return cx >= (ask.x() - 3 >> 4) && cx <= (ask.x() + 3 >> 4)
            && cz >= (ask.z() - 3 >> 4) && cz <= (ask.z() + 3 >> 4);
    }

    private boolean gather(World world, Job job) {
        Map<Long, Slab> known = this.worlds.computeIfAbsent(job.world, k -> new HashMap<>());
        for (Iterator<Long> it = job.wanted.iterator(); it.hasNext(); ) {
            long key = it.next();
            int cx = (int) (key >> 32), cz = (int) key;
            Slab slab = known.get(key);
            if (slab == null || stale(job.ask, cx, cz, this.now - slab.copied)) {
                if (!world.isChunkLoaded(cx, cz)) {
                    it.remove();
                    continue;
                }
                if (this.copies >= COPIES) return false;
                this.copies++;
                slab = new Slab(world.getChunkAt(cx, cz, false).getChunkSnapshot(false, false, false, false), this.now,
                    world.getMinHeight(), (world.getMaxHeight() - world.getMinHeight()) >> 4);
                known.put(key, slab);
            }
            slab.used = this.now;
            job.ground.put(key, slab);
            it.remove();
        }
        return true;
    }

    private void start(Job job) {
        if (this.worker == null) {
            var pool = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), work -> {
                Thread t = new Thread(work, "TrailFang routes");
                t.setDaemon(true);
                t.setPriority(Thread.NORM_PRIORITY - 1);
                return t;
            });
            pool.allowCoreThreadTimeOut(true);
            this.worker = pool;
        }
        job.rounds++;
        this.running.add(job);
        this.worker.execute(() -> {
            if (job.dropped) {
                job.failed = true;
                return;
            }
            long began = System.nanoTime();
            try {
                AtlasSearch.Result found = new AtlasSearch(new AtlasBody(this.reader(job)), job.ask).run(() -> job.dropped);
                job.nanos = System.nanoTime() - began;
                job.found = found;
            } catch (RuntimeException | LinkageError ex) {
                // Nobody may wait for ever. The wolf goes on with the ordinary ways of the game.
                job.failed = true;
                this.fault = ex;
            }
        });
    }

    volatile Throwable fault;

    private AtlasBody.Cells reader(Job job) {
        return new AtlasBody.Cells() {
            private long last = Long.MIN_VALUE;
            private Slab slab;

            @Override
            public AtlasCell at(int x, int y, int z) {
                long key = key(x >> 4, z >> 4);
                if (key != this.last) {
                    this.slab = job.ground.get(key);
                    this.last = key;
                    if (this.slab == null) job.missing.add(key);
                }
                Slab s = this.slab;
                if (s == null) return AtlasCell.CLOSED;
                int up = y - s.bottom, i = up >> 4;
                if (up < 0) return AtlasCell.HOT;
                if (i >= s.cells.length) return AtlasCell.CLOSED;
                AtlasCell[] section = s.cells[i];
                if (section == null) section = s.section(i);
                int at = (up & 15) << 8 | (z & 15) << 4 | x & 15;
                AtlasCell cell = section[at];
                if (cell == null) section[at] = cell = Atlas.this.kind(s.shot.getBlockData(x & 15, y, z & 15), job.any);
                return cell;
            }
        };
    }

    private AtlasCell kind(BlockData data, Location any) {
        AtlasCell known = this.kinds.get(data);
        if (known == null) this.kinds.put(data, known = AtlasCell.of(data, any));
        return known;
    }

    // ---- live blocks

    private World liveWorld;
    private final AtlasBody live = new AtlasBody((x, y, z) -> {
        World w = this.liveWorld;
        if (y < w.getMinHeight()) return AtlasCell.HOT;
        if (y >= w.getMaxHeight() || !w.isChunkLoaded(x >> 4, z >> 4)) return AtlasCell.CLOSED;
        return this.kind(w.getBlockData(x, y, z), new Location(w, x, y, z));
    });

    /** Only for the server thread, and only until the next call. */
    AtlasBody live(World world) {
        this.liveWorld = world;
        return this.live;
    }

    /** The event comes before the change, so the block is read in the next tick. */
    void changed(Block block) {
        Map<Long, Slab> known = this.worlds.get(block.getWorld().getUID());
        if (known == null || known.isEmpty()) return;
        this.touched.computeIfAbsent(block.getWorld().getUID(), k -> new HashSet<>()).add(block);
    }

    private void patch() {
        for (var entry : this.touched.entrySet()) {
            Map<Long, Slab> known = this.worlds.get(entry.getKey());
            if (known == null) continue;
            World world = org.bukkit.Bukkit.getWorld(entry.getKey());
            if (world == null) continue;
            java.util.Set<Block> blocks = entry.getValue();
            if (blocks.size() > 400) {
                known.clear();
                continue;
            }
            for (Block b : blocks) {
                // A fence or a stair takes another shape beside a new neighbour.
                for (int i = -1; i < 6; i++) {
                    int x = b.getX() + (i == 0 ? 1 : i == 1 ? -1 : 0), y = b.getY() + (i == 2 ? 1 : i == 3 ? -1 : 0);
                    int z = b.getZ() + (i == 4 ? 1 : i == 5 ? -1 : 0);
                    Slab s = known.get(key(x >> 4, z >> 4));
                    int up = s == null ? -1 : y - s.bottom;
                    if (up < 0 || up >> 4 >= s.cells.length || !world.isChunkLoaded(x >> 4, z >> 4)) continue;
                    s.section(up >> 4)[(up & 15) << 8 | (z & 15) << 4 | x & 15] = this.kind(world.getBlockData(x, y, z), b.getLocation());
                }
            }
        }
        this.touched.clear();
    }

    void forget(World world) {
        this.worlds.remove(world.getUID());
        this.touched.remove(world.getUID());
    }

    void forget(World world, int cx, int cz) {
        Map<Long, Slab> known = this.worlds.get(world.getUID());
        if (known != null) known.remove(key(cx, cz));
    }

    private void tidy(long now) {
        for (Iterator<Map<Long, Slab>> it = this.worlds.values().iterator(); it.hasNext(); ) {
            Map<Long, Slab> known = it.next();
            int age = known.size() > MOST_CHUNKS ? 100 : UNUSED;
            known.values().removeIf(s -> now - s.used > age);
            if (known.isEmpty()) it.remove();
        }
        if (this.kinds.size() > 20000) this.kinds.clear();
    }

    int chunks() {
        int n = 0;
        for (Map<Long, Slab> known : this.worlds.values()) n += known.size();
        return n;
    }

    void stop() {
        if (this.worker != null) this.worker.shutdownNow();
        this.worker = null;
        this.waiting.clear();
        this.running.clear();
        this.worlds.clear();
        this.touched.clear();
    }
}
