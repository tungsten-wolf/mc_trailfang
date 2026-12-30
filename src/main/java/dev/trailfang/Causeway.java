package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/** A ring is dangerous on a bridge. Leave a line open behind the front pair
 * for knockback and for a wounded wolf on its way out. */
record Causeway(boolean x, double middle, int width, boolean drop) {
    static Causeway find(Location b) {
        if (!Traversal.loaded(b) || !b.getBlock().isPassable() || b.getBlock().isLiquid() || NarrowLane.fragile(b))
            return null;
        Location center = b.toBlockLocation().add(.5, 0, .5);
        if (NarrowLane.side(center) != 0) return null;
        for (boolean x : new boolean[] {true, false}) {
            int left = edge(center, x, -1), right = edge(center, x, 1);
            int w = Math.abs(left) + Math.abs(right) - 1;
            if (left == 0 || right == 0 || w < 2 || w > 4) continue;
            double middle = (x ? center.getZ() : center.getX()) + (Math.abs(right) - Math.abs(left)) * .5;
            return new Causeway(x, middle, w, left < 0 || right < 0);
        }
        return null;
    }

    private static int edge(Location at, boolean x, int sign) {
        for (int i = 1; i <= 4; i++) {
            Location q = at.clone().add(x ? 0 : i * sign, 0, x ? i * sign : 0);
            int side = NarrowLane.side(q);
            if (side == 1) return -i;
            if (side == 2) return i;
        }
        return 0;
    }

    private double across(Location a) { return x ? a.getZ() : a.getX(); }
    private double along(Location a) { return x ? a.getX() : a.getZ(); }

    boolean line(Companion c, Pack.State s, Player p, Pack.Role role, Location a, Location b, int rank,
            boolean closing, Pathfinder nav, long t) {
        if (Math.abs(across(b) - middle) > width * .5 || Math.abs(across(a) - middle) > width * .5 + 1.7)
            return false;
        double sign = along(a) < along(b) ? -1 : 1;
        double lead = Math.clamp((x ? role.drift.x : role.drift.z) * 6, -1.4, 1.4);
        int row = rank < 0 ? -rank - 1 : rank;
        double reach = closing ? 1.14 : 4.48 + .83 * (row / 2);
        double lane = drop ? Math.min((width - 1) * .24, .48) : .82;
        double cross = (row % 2 == 0 ? -1 : 1) * lane;
        if (closing && drop) cross = Math.clamp(across(b) - middle, -.34, .34) + cross * .37;
        double run = along(b) + sign * reach + lead - along(a);
        double step = middle + cross - across(a);
        if (drop && Math.abs(across(a) - middle) > width * .5 - .55) run *= .35;
        Location wish = a.clone().add(x ? run : step, 0, x ? step : run);
        if (a.distanceSquared(wish) > .06) {
            Location q = Cling.way(c, s, p, a, wish, t);
            if (q == null || !Bank.land(a, q) || NarrowLane.fragile(q) || WeakGround.under(q)
                    || !Precision.steer(c.wolf, q, Math.min(Pace.WALK, c.app.cfg.chaseSpeed)))
                return false;
            Pack.hold(s, nav);
            s.turns.track(s, q, t);
        } else
            Pack.hold(s, nav);
        s.stride.reset();
        s.precision.fine.clearGuide();
        s.avoiding = s.flank = false;
        s.next = 0;
        return s.motive.set(closing ? Motive.Why.PACK_BITE : Motive.Why.PACK_COVER, t);
    }
}
