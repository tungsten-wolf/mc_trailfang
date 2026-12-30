package dev.trailfang;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;

/**
 * Shared, bounded chunk tickets for hunting, evacuation, patrol and post recovery.
 * Only existing chunks are read. A moving team releases its previous steps.
 */
final class WildChunks {
    private static final int AT_ONCE = 4;
    private final TrailFang app;
    /** Who asked for a chunk, whether or not it has been loaded yet. */
    private final Map<Roster.Region, Set<Object>> holders = new HashMap<>();
    private final Set<Roster.Region> held = new HashSet<>();
    private final Set<Roster.Region> pending = new HashSet<>();

    WildChunks(TrailFang app) {
        this.app = app;
    }

    int count() {
        return this.held.size();
    }

    /** The n-th chunk of a spiral around the first. */
    static int[] spiral(int n) {
        int x = 0, z = 0, dx = 0, dz = -1;
        for (int i = 0; i < n; i++) {
            if (x == z || x < 0 && x == -z || x > 0 && x == 1 - z) {
                int turn = dx;
                dx = -dz;
                dz = turn;
            }
            x += dx;
            z += dz;
        }
        return new int[]{x, z};
    }

    static Roster.Region region(Location at) {
        return new Roster.Region(at.getWorld().getUID(), at.getBlockX() >> 4, at.getBlockZ() >> 4);
    }

    /** For a hunting ground: leaves a few chunks for wolves on their way and for their pups. */
    boolean widen(Object camp, Roster.Region r) {
        int most = this.app.cfg.wildChunks;
        return (this.holders.containsKey(r) || this.holders.size() < most - Math.min(4, most / 4)) && this.hold(camp, r);
    }

    /** False when the limit leaves no room, or too many are on the way. */
    boolean hold(Object camp, Roster.Region r) {
        Set<Object> who = this.holders.get(r);
        if (who != null) {
            who.add(camp);
            return true;
        }
        if (this.holders.size() >= this.app.cfg.wildChunks || this.pending.size() >= AT_ONCE) return false;
        World world = Bukkit.getWorld(r.world());
        if (world == null) return false;
        this.holders.put(r, new LinkedHashSet<>(Set.of(camp)));
        if (world.isChunkLoaded(r.x(), r.z())) {
            this.take(world, r);
            return true;
        }
        this.pending.add(r);
        // False: a chunk that nobody has ever visited is not generated.
        world.getChunkAtAsync(r.x(), r.z(), false).whenComplete((chunk, error) -> {
            if (this.app.isEnabled()) AiTimer.later(this.app, () -> this.arrived(r, error == null ? chunk : null));
        });
        return true;
    }

    private void arrived(Roster.Region r, Chunk chunk) {
        this.pending.remove(r);
        // Keep a missing chunk in the map so a camp never polls ungenerated
        // terrain. A known chunk may have unloaded between callback and tick.
        if (chunk == null || !this.holders.containsKey(r)) return;
        World world = Bukkit.getWorld(r.world());
        if (world != null && chunk.getWorld() == world && world.isChunkLoaded(r.x(), r.z())) this.take(world, r);
        else this.holders.remove(r);
    }

    private void take(World world, Roster.Region r) {
        world.addPluginChunkTicket(r.x(), r.z(), this.app);
        this.held.add(r);
    }

    void release(Object camp) {
        retain(camp, Set.of());
    }

    boolean holds(Roster.Region r) {
        return this.held.contains(r);
    }

    void retain(Object camp, Set<Roster.Region> keep) {
        for (Iterator<Map.Entry<Roster.Region, Set<Object>>> it = this.holders.entrySet().iterator(); it.hasNext(); ) {
            var entry = it.next();
            if (keep.contains(entry.getKey()) || !entry.getValue().remove(camp) || !entry.getValue().isEmpty()) continue;
            it.remove();
            this.give(entry.getKey());
        }
    }

    private void give(Roster.Region r) {
        World world = Bukkit.getWorld(r.world());
        // A plugin has one ticket for a chunk. One that the roster took ends when the roster is done with it.
        if (this.held.remove(r) && world != null && !this.app.roster.holds(r)) world.removePluginChunkTicket(r.x(), r.z(), this.app);
    }

    /** The roster may have given back a ticket that is still needed here. */
    void renew() {
        this.held.removeIf(r -> Bukkit.getWorld(r.world()) == null);
        for (Roster.Region r : this.held) {
            World world = Bukkit.getWorld(r.world());
            if (world.isChunkLoaded(r.x(), r.z())) world.addPluginChunkTicket(r.x(), r.z(), this.app);
        }
    }

    void close() {
        for (Roster.Region r : Set.copyOf(this.held)) this.give(r);
        this.holders.clear();
    }
}
