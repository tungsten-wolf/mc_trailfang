package dev.trailfang;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Traps that a player has made in front of a guard's eyes: webs, lava, tripwires, things that hurt or throw, and holes
 * too deep to climb out of. One of them can be anything. Several of them around someone who fights the pack are a
 * trap, and the pack should not walk into it. Out of their reach the opponent is one like any other.
 */
final class Snares implements Listener {
    static final int ENOUGH = 2;
    private static final int KEPT = 32, MEMORY = 6000;
    /** How far a trap still belongs to the opponent, and from how far a wolf sees it made. */
    private static final double AROUND = 8, SEEN = 16;

    private record Snare(Block block, Material kind, long made) {
        boolean stands(long now) {
            if (now - this.made > MEMORY || !Traversal.loaded(this.block.getLocation())) return false;
            // A hole is remembered as air.
            return this.kind == Material.AIR ? this.block.isPassable() && !this.block.isLiquid() : this.block.getType() == this.kind;
        }
    }

    private static final Map<UUID, Deque<Snare>> snares = new HashMap<>();
    private final TrailFang app;

    Snares(TrailFang app) {
        this.app = app;
        snares.clear();
    }

    static boolean trap(Material m) {
        return switch (m) {
            case COBWEB, LAVA, POWDER_SNOW, TNT, MAGMA_BLOCK, CAMPFIRE, SOUL_CAMPFIRE, CACTUS, SWEET_BERRY_BUSH, WITHER_ROSE, POINTED_DRIPSTONE,
                TRIPWIRE, TRIPWIRE_HOOK, PISTON, STICKY_PISTON, DISPENSER, HONEY_BLOCK, SLIME_BLOCK, SOUL_SAND -> true;
            default -> m.name().endsWith("_PRESSURE_PLATE") || m.name().endsWith("_TRAPDOOR");
        };
    }

    private void note(Player p, Block b, Material kind) {
        if (this.app.pets.isEmpty()) return;
        Location at = b.getLocation().add(0.5, 0.5, 0.5);
        for (var near : b.getWorld().getNearbyLivingEntities(at, SEEN, x -> x instanceof Wolf)) {
            Companion c = this.app.pets.get(near.getUniqueId());
            if (c == null || c.wolf != near || c.ownerId.equals(p.getUniqueId()) || !c.wolf.hasLineOfSight(p)) continue;
            Deque<Snare> own = snares.computeIfAbsent(p.getUniqueId(), k -> new ArrayDeque<>());
            own.removeIf(s -> s.block.equals(b));
            while (own.size() >= KEPT) own.removeFirst();
            own.addLast(new Snare(b, kind, this.app.time));
            return;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void placed(BlockPlaceEvent e) {
        Material kind = e.getBlockPlaced().getType();
        if (e.canBuild() && trap(kind)) this.note(e.getPlayer(), e.getBlockPlaced(), kind);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void poured(PlayerBucketEmptyEvent e) {
        if (e.getBucket() == Material.LAVA_BUCKET) this.note(e.getPlayer(), e.getBlock(), Material.LAVA);
        else if (e.getBucket() == Material.POWDER_SNOW_BUCKET) this.note(e.getPlayer(), e.getBlock(), Material.POWDER_SNOW);
    }

    /** The block is still there during the event. With it gone, two open blocks lie below the ground around them. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void dug(BlockBreakEvent e) {
        if (this.app.pets.isEmpty()) return;
        Block b = e.getBlock(), above = b.getRelative(BlockFace.UP);
        if (b.isPassable() || b.getY() >= e.getPlayer().getLocation().getBlockY()) return;
        // Dug from the top, or from below by someone who stands in the next hole.
        Block low = b.getRelative(BlockFace.DOWN);
        if (pit(b, above)) this.note(e.getPlayer(), b, Material.AIR);
        else if (low.isPassable() && !low.isLiquid() && pit(low, b)) this.note(e.getPlayer(), low, Material.AIR);
    }

    private static boolean pit(Block bottom, Block top) {
        if (top.isLiquid() || !top.getRelative(BlockFace.UP).isPassable() || !top.isPassable() && !bottom.isPassable()) return false;
        int walls = 0;
        for (BlockFace side : new BlockFace[] {BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST})
            if (!top.getRelative(side).isPassable() && !bottom.getRelative(side).isPassable()) walls++;
        return walls >= 2;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void quit(PlayerQuitEvent e) {
        snares.remove(e.getPlayer().getUniqueId());
    }

    /** Whether this player stands among traps of its own. */
    static boolean around(Player p, Location at, long now) {
        Deque<Snare> own = snares.get(p.getUniqueId());
        if (own == null) return false;
        own.removeIf(s -> !s.stands(now));
        int count = 0;
        for (Snare s : own)
            if (s.block.getWorld() == at.getWorld() && s.block.getLocation().add(0.5, 0.5, 0.5).distanceSquared(at) <= AROUND * AROUND) count++;
        return count >= ENOUGH;
    }
}
