package dev.trailfang;

import java.util.ArrayList;
import java.util.List;
import org.bukkit.Location;

/**
 * The terrain maps in use. A wolf asks for one when the plain way to its target is
 * blocked, long or dangerous, so nothing is worked out in open country. Wolves that go
 * to the same place share a map, and all maps together grow by a fixed number of cells
 * per tick.
 */
final class TerrainMaps {
    private static final int LIMIT = 4;
    private static final int CELLS_PER_TICK = 250;
    /** A map leads close enough to a target that has moved by less than this. */
    private static final double NEAR = 6.0;
    private static final double SAME = 3.0;
    /** Blocks change, so a map in use is replaced after RENEW ticks and dropped after EXPIRE. */
    private static final int RENEW = 100;
    private static final int EXPIRE = 200;
    private static final int IDLE = 60;

    /** steps: the middle of each cell from the wolf to the target. */
    record Way(TerrainMap map, List<Location> steps) {
    }

    private static final class Entry {
        final TerrainMap map;
        final List<Location> waiting = new ArrayList<>();
        long usedAt;

        Entry(TerrainMap map, long now) {
            this.map = map;
            this.usedAt = now;
        }
    }

    private final List<Entry> entries = new ArrayList<>();
    // Several wolves can ask about the same airborne player in a tick.
    // A change of block, world or tick must allow an immediate retry.
    private final List<Location> unsupported = new ArrayList<>();
    private long checkedAt = Long.MIN_VALUE;
    private Location refused;
    private long refusedUntil;

    /** The way from here, or null while no map covers it. */
    Way route(Location from, Location end, long now) {
        Entry best = null;
        for (Entry entry : this.entries) {
            if (this.fits(entry, end, NEAR, now) && entry.map.knows(from)
                && (best == null || entry.map.root.distanceSquared(end) < best.map.root.distanceSquared(end)
                    || entry.map.root.distanceSquared(end) == best.map.root.distanceSquared(end) && entry.map.builtAt > best.map.builtAt)) {
                best = entry;
            }
        }
        if (best == null) return null;
        best.usedAt = now;
        if (now - best.map.builtAt > RENEW || best.map.root.distanceSquared(end) > SAME * SAME) this.ask(from, end, now);
        return new Way(best.map, best.map.route(from));
    }

    /** Has a map grow until it reaches this wolf. */
    void ask(Location from, Location end, long now) {
        if (from.getWorld() != end.getWorld() || !Traversal.loaded(end)
            || Math.abs(from.getX() - end.getX()) >= TerrainMap.RADIUS - 1 || Math.abs(from.getZ() - end.getZ()) >= TerrainMap.RADIUS - 1
            || this.refused != null && now < this.refusedUntil && this.refused.getWorld() == end.getWorld() && this.refused.distanceSquared(end) < SAME * SAME) {
            return;
        }
        for (Entry entry : this.entries) {
            boolean young = now - entry.map.builtAt <= RENEW;
            boolean growing = !entry.waiting.isEmpty() && !entry.map.finished();
            if (young && this.fits(entry, end, growing ? NEAR : SAME, now)) {
                entry.usedAt = now;
                if (!entry.map.knows(from) && !entry.map.finished() && !containsCell(entry.waiting, from)) {
                    entry.waiting.add(from.clone());
                }
                return;
            }
        }
        if (this.checkedAt != now) {
            this.unsupported.clear();
            this.checkedAt = now;
        }
        if (containsCell(this.unsupported, end)) return;
        TerrainMap map = TerrainMap.from(end, now);
        if (map == null) {
            if (this.unsupported.size() < 16) this.unsupported.add(end.clone());
            return;
        }
        if (this.entries.size() >= LIMIT) {
            this.entries.remove(this.entries.stream().min((a, b) -> Long.compare(a.usedAt, b.usedAt)).orElseThrow());
        }
        Entry entry = new Entry(map, now);
        entry.waiting.add(from.clone());
        this.entries.add(entry);
    }

    /** Only after all distinct stretches really failed. A budget pause is not a refusal. */
    void refuse(Location end, long now) {
        this.entries.removeIf(entry -> this.fits(entry, end, NEAR, now));
        this.refused = end.clone();
        this.refusedUntil = now + RENEW;
    }

    void tick(long now) {
        this.entries.removeIf(entry -> now < entry.map.builtAt || now - entry.map.builtAt > EXPIRE || now - entry.usedAt > IDLE);
        int left = CELLS_PER_TICK;
        for (Entry entry : this.entries) {
            entry.waiting.removeIf(entry.map::knows);
            if (entry.map.finished()) entry.waiting.clear();
            if (left > 0 && !entry.waiting.isEmpty()) left -= entry.map.grow(left);
        }
    }

    int size() {
        return this.entries.size();
    }

    private static boolean containsCell(List<Location> cells, Location at) {
        for (Location p : cells) {
            if (p.getWorld() == at.getWorld() && p.getBlockX() == at.getBlockX()
                && p.getBlockY() == at.getBlockY() && p.getBlockZ() == at.getBlockZ()) return true;
        }
        return false;
    }

    private boolean fits(Entry entry, Location end, double reach, long now) {
        return entry.map.world == end.getWorld() && now - entry.map.builtAt <= EXPIRE && entry.map.root.distanceSquared(end) <= reach * reach;
    }
}
