package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import org.bukkit.Location;

/**
 * Ask Paper for a longer path for this lookup only via PlatformBridge.
 * Never modify the tracking attribute, navigation state limits or target selection.
 */
final class NavRange {
    private NavRange() {}
    static final int BLOCKS = 40;

    static int maxBlocks(Companion c) {
        if (c != null && c.app != null && c.app.cfg != null && c.app.cfg.initialized) {
            return c.app.cfg.extendedNavRange ? c.app.cfg.extendedNavBlocks : 16;
        }
        return PlatformBridge.extendedNavEnabled ? PlatformBridge.extendedNavBlocks : 16;
    }

    // Retain the existing path budget. A rejected or incomplete native
    // request never leads to a second attempt through another API.
    static PathResult find(Companion c, Pathfinder finder, Location to) {
        var w = c.wolf;
        if (to == null || w.getWorld() != to.getWorld() || !Traversal.loaded(to)) return null;
        to = Traversal.node(c, to);
        boolean enabled = (c.app == null || c.app.cfg == null || !c.app.cfg.initialized)
                ? PlatformBridge.extendedNavEnabled
                : c.app.cfg.extendedNavRange;
        if (!enabled) {
            return finder.findPath(to);
        }
        return PlatformBridge.findExtendedPath(w, finder, to, maxBlocks(c));
    }

    static boolean wide(Companion c) {
        return maxBlocks(c) > 16;
    }

    /**
     * Up to twice the blocks to walk and four times the places to look at.
     * Vanilla limits both, so a long way round needs both. Null if unavailable.
     */
    static PathResult findWide(Companion c, Location to) {
        if (!PlatformBridge.supportsWidePath(c.wolf) || !c.app.reservePath()) return null;
        return PlatformBridge.findWidePath(c.wolf, Traversal.node(c, to), maxBlocks(c) * 2, 4.0F);
    }

    // A short diagonal to the top can hide a long, perfectly ordinary
    // flight of stairs. Still cap the length even on a very high pillar.
    static double detour(double direct) {
        return Math.min(BLOCKS, Math.max(14, direct * 2.35 + 5));
    }
}
