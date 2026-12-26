package dev.trailfang;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * An owner who stacks blocks underfoot to climb, or digs straight down.
 *
 * There is no room for a wolf up there or down there, and it could not come back on its own. While the owner stays in
 * that column the pack waits beside it and looks after them instead of teleporting. It is over as soon as the owner
 * steps away from the column or is level with the wolf again.
 */
final class Column implements Listener {
    /** Blocks between the owner and where they began, or the wolf, before it counts. */
    private static final double HEIGHT = 1.9;
    /** How far the owner may stray from the column, and the wolf wait from it. */
    private static final double STRAY = 2.5;
    private static final double WAIT = 24;
    /** Ends even if the owner never leaves. Three minutes after the last block. */
    private static final long LONGEST = 3600;

    record Shaft(UUID world, int x, int z, double start, boolean up, long until) {
        /** Whether the owner at this place is well into the column. */
        boolean holds(double px, double py, double pz, long now) {
            return now < this.until && Math.hypot(px - this.x - 0.5, pz - this.z - 0.5) <= STRAY
                && (this.up ? py - this.start : this.start - py) >= HEIGHT;
        }

        boolean continues(UUID world, int x, int z, boolean up, long now) {
            return this.up == up && now < this.until && this.world.equals(world) && Math.abs(this.x - x) <= 1 && Math.abs(this.z - z) <= 1;
        }
    }

    private final TrailFang app;
    private final Map<UUID, Shaft> shafts = new HashMap<>();

    Column(TrailFang app) {
        this.app = app;
    }

    /** The block goes under the feet of whoever places it. */
    static boolean under(double px, double py, double pz, int x, int y, int z) {
        return y <= py - 0.5 && y > py - 2.5 && Math.abs(px - x - 0.5) < 0.8 && Math.abs(pz - z - 0.5) < 0.8;
    }

    private void step(Player p, Block b, boolean up, double start) {
        UUID world = b.getWorld().getUID();
        Shaft before = this.shafts.get(p.getUniqueId());
        if (before != null && before.continues(world, b.getX(), b.getZ(), up, this.app.time)) {
            start = up ? Math.min(start, before.start) : Math.max(start, before.start);
        }
        this.shafts.put(p.getUniqueId(), new Shaft(world, b.getX(), b.getZ(), start, up, this.app.time + LONGEST));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void placed(BlockPlaceEvent e) {
        Location at = e.getPlayer().getLocation();
        Block b = e.getBlockPlaced();
        if (e.canBuild() && under(at.getX(), at.getY(), at.getZ(), b.getX(), b.getY(), b.getZ())) this.step(e.getPlayer(), b, true, b.getY());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void dug(BlockBreakEvent e) {
        Location at = e.getPlayer().getLocation();
        Block b = e.getBlock();
        if (under(at.getX(), at.getY(), at.getZ(), b.getX(), b.getY(), b.getZ())) this.step(e.getPlayer(), b, false, at.getY());
    }

    @EventHandler
    public void quit(PlayerQuitEvent e) {
        this.shafts.remove(e.getPlayer().getUniqueId());
    }

    /** The column this wolf should wait beside, or null. */
    Shaft waiting(Companion c, Player owner) {
        Shaft s = owner == null ? null : this.shafts.get(owner.getUniqueId());
        if (s == null) return null;
        Location at = owner.getLocation(), here = c.wolf.getLocation();
        if (!s.world.equals(at.getWorld().getUID()) || this.app.time >= s.until) {
            this.shafts.remove(owner.getUniqueId());
            return null;
        }
        return here.getWorld() == at.getWorld() && s.holds(at.getX(), at.getY(), at.getZ(), this.app.time)
            && Math.abs(here.getY() - at.getY()) >= HEIGHT
            && Math.hypot(here.getX() - s.x - 0.5, here.getZ() - s.z - 0.5) <= WAIT ? s : null;
    }
}
