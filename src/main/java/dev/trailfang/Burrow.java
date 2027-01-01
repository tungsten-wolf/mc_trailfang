package dev.trailfang;

import com.destroystokyo.paper.event.entity.EntityPathfindEvent;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.util.Vector;

/**
 * A narrow tunnel that the owner digs right now.
 *
 * A wolf in there is in the way of every step back. The pack stays at the mouth, beside the way out, for as long as
 * the owner is in the part that they dug themselves. Somebody who attacks the owner, a call and a place that opens up
 * end the wait at once. Going straight down is the business of {@link Column}.
 */
final class Burrow implements Listener {
    /** Three minutes after the last block the owner has moved in, and the wolves may too. */
    private static final long LONGEST = 3600;
    /** A turn at the face or a step over a cave pocket does not call the wolves in. */
    private static final long LINGER = 40;
    /** Anything wider has room for a wolf beside the owner. */
    private static final int WIDE = 3;
    private static final int ROOF = 4, MOST = 6000;
    /** How far from the mouth a wolf may wait. */
    private static final double NEAR = 9;

    private static final class Dig {
        final UUID world;
        final Set<Long> cells = new LinkedHashSet<>();
        Location mouth;
        Vector way;
        long until, looked = -100, last = -100;

        Dig(UUID world) {
            this.world = world;
        }
    }

    private record Post(Dig dig, Location mouth, Location spot, long until) {}

    private final TrailFang app;
    private final Map<UUID, Dig> digs = new HashMap<>();
    private final Map<Companion, Post> posts = new WeakHashMap<>();

    Burrow(TrailFang app) {
        this.app = app;
    }

    static long key(int x, int y, int z) {
        return (x & 0x3FFFFFFL) << 38 | (z & 0x3FFFFFFL) << 12 | y & 0xFFFL;
    }

    private static long key(Location at) {
        return key(at.getBlockX(), at.getBlockY(), at.getBlockZ());
    }

    /** In one of the blocks that were dug, at the feet or the head. */
    private static boolean within(Set<Long> cells, Location at) {
        int y = Location.locToBlock(at.getY() + .01);
        return cells.contains(key(at.getBlockX(), y, at.getBlockZ())) || cells.contains(key(at.getBlockX(), y + 1, at.getBlockZ()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void dug(BlockBreakEvent e) {
        Player p = e.getPlayer();
        Block b = e.getBlock();
        Location at = p.getLocation();
        if (b.isPassable() || p.isFlying() || Column.under(at.getX(), at.getY(), at.getZ(), b.getX(), b.getY(), b.getZ())) return;
        UUID world = b.getWorld().getUID();
        Dig d = this.digs.get(p.getUniqueId());
        if (d == null || !d.world.equals(world) || this.app.time >= d.until) this.digs.put(p.getUniqueId(), d = new Dig(world));
        if (!this.holding(p, d) && !within(d.cells, at)) {
            // Still outside. The way in is where the owner stands.
            d.mouth = at.toBlockLocation().add(.5, 0, .5);
            d.mouth.setY(at.getY());
            d.way = new Vector(b.getX() + .5 - at.getX(), 0, b.getZ() + .5 - at.getZ());
            if (d.way.lengthSquared() < .01) d.way = at.getDirection().setY(0);
            d.way = Math.abs(d.way.getX()) >= Math.abs(d.way.getZ()) ? new Vector(Math.signum(d.way.getX()), 0, 0) : new Vector(0, 0, Math.signum(d.way.getZ()));
        }
        d.cells.add(key(b.getX(), b.getY(), b.getZ()));
        if (d.cells.size() > MOST) {
            var oldest = d.cells.iterator();
            oldest.next();
            oldest.remove();
        }
        d.until = this.app.time + LONGEST;
    }

    @EventHandler
    public void quit(PlayerQuitEvent e) {
        this.digs.remove(e.getPlayer().getUniqueId());
    }

    private static boolean solid(World w, int x, int y, int z) {
        return y >= w.getMinHeight() && y < w.getMaxHeight() && w.isChunkLoaded(x >> 4, z >> 4) && !w.getBlockAt(x, y, z).isPassable();
    }

    private static int width(World w, int x, int y, int z, int dx, int dz) {
        int open = 1;
        for (int side = -1; side <= 1; side += 2) for (int i = 1; i <= WIDE && !solid(w, x + side * i * dx, y, z + side * i * dz); i++) open++;
        return open;
    }

    /** A roof close above, and walls to both sides. */
    static boolean narrow(Location at) {
        World w = at.getWorld();
        int x = at.getBlockX(), y = Location.locToBlock(at.getY() + .01), z = at.getBlockZ();
        boolean roof = false;
        for (int up = 2; up <= ROOF && !roof; up++) roof = solid(w, x, y + up, z);
        return roof && (width(w, x, y + 1, z, 1, 0) <= WIDE || width(w, x, y + 1, z, 0, 1) <= WIDE);
    }

    private boolean holding(Player owner, Dig d) {
        long now = this.app.time;
        if (now >= d.until || d.mouth == null || !d.world.equals(owner.getWorld().getUID())) return false;
        if (now - d.looked >= 5) {
            d.looked = now;
            Location at = owner.getLocation();
            if (within(d.cells, at) && at.distanceSquared(d.mouth) > 1.44 && narrow(at)) d.last = now;
        }
        return now - d.last <= LINGER;
    }

    /** Whether this owner is in a tunnel of their own. */
    boolean holding(Player owner) {
        Dig d = owner == null ? null : this.digs.get(owner.getUniqueId());
        return d != null && this.holding(owner, d);
    }

    /** The tunnel that this wolf should stay out of, or null. */
    private Dig dig(Companion c, Player owner) {
        Dig d = owner == null ? null : this.digs.get(owner.getUniqueId());
        if (d == null || !this.holding(owner, d)) return null;
        return c.sitHome == null && c.wolf.getWorld() == owner.getWorld() && c.wolf.getTarget() == null && !c.inCombat()
            && !c.called() && !c.urgent && !c.emergencyRescue && this.app.time >= c.recallUntil && !c.wolf.isInWater()
            && !this.app.combat.urgency.tracked(owner.getUniqueId()) && !Urgency.critical(owner, this.app.cfg.critical) ? d : null;
    }

    boolean waiting(Companion c, Player owner) {
        return this.dig(c, owner) != null;
    }

    /** In the tunnel, or in front of it where the owner comes out. */
    private static boolean inTheWay(Dig d, Location at) {
        if (within(d.cells, at)) return true;
        double dx = at.getX() - d.mouth.getX(), dz = at.getZ() - d.mouth.getZ();
        double along = dx * d.way.getX() + dz * d.way.getZ(), aside = Math.abs(dx * d.way.getZ() - dz * d.way.getX());
        return Math.abs(at.getY() - d.mouth.getY()) < 2 && aside < 1.2 && along < 2 && along > -3.2;
    }

    /** Whether a wolf that waits may be there. */
    boolean allows(Companion c, Player owner, Location at) {
        Dig d = this.dig(c, owner);
        return d == null || at.getWorld() == d.mouth.getWorld() && !inTheWay(d, at) && at.distanceSquared(d.mouth) < NEAR * NEAR;
    }

    /** Where to go and wait, or null for a wolf that is well where it is or has nowhere better. */
    Location spot(Companion c, Player owner) {
        Dig d = this.dig(c, owner);
        Location here = c.wolf.getLocation();
        if (d == null || this.allows(c, owner, here)) {
            this.posts.remove(c);
            return null;
        }
        Post post = this.posts.get(c);
        if (post == null || post.dig != d || post.mouth != d.mouth || this.app.time >= post.until || post.spot != null && !Landing.platform(post.spot)) {
            this.posts.put(c, post = new Post(d, d.mouth, this.choose(c, d, here), this.app.time + 100));
        }
        return post.spot;
    }

    private Location choose(Companion c, Dig d, Location here) {
        Location best = null;
        double least = Double.POSITIVE_INFINITY;
        for (int x = -6; x <= 6; x++) for (int z = -6; z <= 6; z++) for (int y = 0; y >= -2; y = y == 0 ? 1 : y == 1 ? -1 : y - 1) {
            Location to = d.mouth.clone().add(x, y, z);
            if (!Traversal.loaded(to) || x * x + z * z > 40 || inTheWay(d, to) || !Landing.platform(to)) continue;
            double cost = Math.abs(Math.hypot(x, z) - 2.8) + .15 * here.distance(to) + Math.abs(y) + (Manners.poor(to) ? 4 : 0)
                // Behind a wall is near the mouth too, but there is no way to it.
                + (clear(d.mouth, to) ? 0 : 12);
            for (Companion other : this.app.pets.values()) {
                Post taken = other == c || other.wolf.getWorld() != to.getWorld() ? null : this.posts.get(other);
                if (taken != null && taken.spot != null && taken.spot.distanceSquared(to) < 1.5
                    || other != c && other.wolf.getWorld() == to.getWorld() && other.wolf.getLocation().distanceSquared(to) < 1.2) cost += 5;
            }
            if (cost < least && Pack.safe(c, to) && !Landing.touchesSculk(to) && !c.wolf.collidesAt(to)) {
                least = cost;
                best = to;
            }
            break;
        }
        // Dug from the end of a passage: back out of the new part is all there is.
        return best != null || !within(d.cells, here) ? best : d.mouth.clone();
    }

    private static boolean clear(Location from, Location to) {
        World w = from.getWorld();
        double y = Math.max(from.getY(), to.getY()) + .5, dx = to.getX() - from.getX(), dz = to.getZ() - from.getZ();
        int n = (int)Math.ceil(Math.hypot(dx, dz) * 2);
        for (int i = 1; i <= n; i++) {
            if (solid(w, Location.locToBlock(from.getX() + dx * i / n), Location.locToBlock(y), Location.locToBlock(from.getZ() + dz * i / n))) return false;
        }
        return true;
    }

    /** Vanilla strolls, and the vanilla way of following, would lead in again. */
    @EventHandler(ignoreCancelled = true)
    public void stroll(EntityPathfindEvent e) {
        if (this.digs.isEmpty() || !(e.getEntity() instanceof Wolf w)) return;
        Companion c = this.app.pet(w);
        if (c == null || c.goal == null || c.goal.busy() || c.fetch != null) return;
        Player owner = c.owner();
        if (this.waiting(c, owner) && (e.getTargetEntity() == owner || !this.allows(c, owner, e.getLoc()))) e.setCancelled(true);
    }
}
