package dev.trailfang;

import java.util.ArrayDeque;
import java.util.Map;
import java.util.WeakHashMap;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

/**
 * What an owner is building right now: the last blocks they placed, not the block in their hand. Meanwhile the wolves
 * keep out of the walls and off the owner's heels, see {@link Station}. They follow later, see {@link FollowPace}.
 */
final class BuildSite {
    private static final Map<Player, BuildSite> sites = new WeakHashMap<>();
    /** Ticks for which a block belongs to the site, and those without a new one after which the work is over. */
    private static final int KEPT = 1200, PAUSE = 160;
    /** One or two blocks are a bridge or a torch. */
    private static final int FEW = 4;
    private static final int MOST = 96;
    /** Farther away it is another place. */
    private static final double FAR = 16;
    /** Room around the owner and around the blocks. */
    static final double NEAR = 4.5, EDGE = 1.2;
    /** A wolf outside follows only from here, and comes no closer than the second one. */
    static final double START = 13, STOP = 6, OUTSIDE = 5;

    private record Laid(int x, int y, int z, long at) {}

    private final ArrayDeque<Laid> blocks = new ArrayDeque<>();
    private java.util.UUID world;
    private int x0, x1, z0, z1, y0, y1;

    static void placed(Player p, Block b, long now) {
        BuildSite s = sites.computeIfAbsent(p, k -> new BuildSite());
        if (!b.getWorld().getUID().equals(s.world)) s.blocks.clear();
        s.world = b.getWorld().getUID();
        s.blocks.removeIf(l -> now - l.at > KEPT || now < l.at || Math.abs(l.x - b.getX()) > FAR || Math.abs(l.z - b.getZ()) > FAR);
        s.blocks.addLast(new Laid(b.getX(), b.getY(), b.getZ(), now));
        if (s.blocks.size() > MOST) s.blocks.removeFirst();
        s.x0 = s.z0 = s.y0 = Integer.MAX_VALUE;
        s.x1 = s.z1 = s.y1 = Integer.MIN_VALUE;
        for (Laid l : s.blocks) {
            s.x0 = Math.min(s.x0, l.x);
            s.x1 = Math.max(s.x1, l.x);
            s.z0 = Math.min(s.z0, l.z);
            s.z1 = Math.max(s.z1, l.z);
            s.y0 = Math.min(s.y0, l.y);
            s.y1 = Math.max(s.y1, l.y);
        }
    }

    /** Null unless this player is building. */
    static BuildSite of(Player p, long now) {
        BuildSite s = sites.get(p);
        if (s == null || Offer.held(p, now) || s.blocks.size() < FEW || now - s.blocks.getLast().at > PAUSE || now < s.blocks.getLast().at
            || !p.getWorld().getUID().equals(s.world)) return null;
        Location at = p.getLocation();
        // Gone somewhere else. A long bridge or road stretches along behind them.
        return Math.abs(at.getX() - s.blocks.getLast().x) > FAR || Math.abs(at.getZ() - s.blocks.getLast().z) > FAR ? null : s;
    }

    /** Between or right beside the blocks. A long thin row is a road, and has no inside. */
    boolean covers(Location at, double margin) {
        if (Math.min(this.x1 - this.x0, this.z1 - this.z0) < 2 && this.y1 - this.y0 < 1) return false;
        return at.getX() > this.x0 - margin && at.getX() < this.x1 + 1 + margin && at.getZ() > this.z0 - margin && at.getZ() < this.z1 + 1 + margin
            && at.getY() > this.y0 - 3 && at.getY() < this.y1 + 3;
    }

    /** A wolf that waits right outside is where it should be. Coming closer to the owner would lead it over the wall. */
    boolean holds(Location at) {
        return this.covers(at, OUTSIDE) && !this.covers(at, 0);
    }

    /** Whether a wolf there is in the way of the work. */
    boolean crowded(Location at, Location owner) {
        return Math.sqrt(OwnerIntent.horizontalSquared(at, owner)) < NEAR || this.covers(at, EDGE);
    }
}
