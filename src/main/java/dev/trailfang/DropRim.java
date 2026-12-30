package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.data.Levelled;
import org.bukkit.entity.Player;

/** A waterfall can hide an unsupported column. A surface pool below a step
 * and the falling stream above a ravine are different landing places. */
final class DropRim {
    private DropRim() {}

    static boolean falling(Block b) {
        return b.getType() == Material.WATER && b.getBlockData() instanceof Levelled level && level.getLevel() >= 8;
    }

    // Look through flowing water to the first real resting place.
    static boolean open(Location a, int down) {
        if (!Traversal.loaded(a) || a.getBlockY() - down - 1 < a.getWorld().getMinHeight()) return true;
        Block feet = a.getBlock();
        for (int i = 0; i <= down + 1; i++) {
            Block b = feet.getRelative(0, -i, 0);
            if (Landing.danger(b.getType())) return true;
            if (!b.isPassable() && !b.isLiquid()) return false;
            if (b.getType() == Material.WATER && !falling(b) && b.getRelative(0, -1, 0).getType() == Material.WATER
                    && !falling(b.getRelative(0, -1, 0)))
                return false;
        }
        return true;
    }

    // A sword can put a guard over the lip even when the attacker is below
    // the ledge. Step out of that line before stopping on the bank.
    static boolean shift(Companion c, Pack.State s, Player p, Location a, Location b, Pathfinder nav, long t) {
        var w = c.wolf;
        if (c.sitHome == null || a.distanceSquared(b) > 34 || Math.abs(a.getY() - b.getY()) > 2.8 || c.restricted
                || c.retreating || c.exile != null || c.motion.airborne() || c.diving.active || w.isInLava()
                || w.getFireTicks() > 0 || w.isUnderWater() || w.isLeashed() || !w.isOnGround() || !Concert.blade(p)
                || !Stride.inside(c, p, a))
            return false;
        double dx = a.getX() - b.getX(), dz = a.getZ() - b.getZ(), length = Math.hypot(dx, dz);
        if (length < .25) return false;
        dx /= length;
        dz /= length;
        if (!risk(a, dx, dz)) return false;
        for (int k = 0; k < 8; k++) {
            int side = (k % 2 == 0 ? 1 : -1) * s.side;
            double angle = side * (1.58 + (k / 2) * .32);
            double ux = dx * Math.cos(angle) - dz * Math.sin(angle), uz = dz * Math.cos(angle) + dx * Math.sin(angle);
            double step = k < 4 ? 1.6 : 1.16;
            Location q = a.clone().add(ux * step, 0, uz * step);
            if (!Stride.inside(c, p, q) || !Traversal.loaded(q) || Spill.water(q) || open(q, 1)
                    || open(q.clone().add(ux * .9, 0, uz * .9), 2))
                continue;
            double x = q.getX() - b.getX(), z = q.getZ() - b.getZ(), r = Math.hypot(x, z);
            if (r < .8 || risk(q, x / r, z / r)) continue;
            Location to = Traversal.walk(c, a, q, true);
            if (to == null || !c.motion.safeCombatPath(a, to) || c.hazardAt(to)) continue;
            if (!Precision.steer(w, to, Math.min(Pace.WALK, c.app.cfg.chaseSpeed))) return false;
            Pack.hold(s, nav);
            s.stride.reset();
            s.precision.fine.clearGuide();
            s.next = 0;
            s.flank = s.avoiding = false;
            s.turns.track(s, to, t);
            return s.motive.set(Motive.Why.BANK_HOLD, t);
        }
        return false;
    }

    private static boolean risk(Location a, double x, double z) {
        return open(a.clone().add(x * 1.22, 0, z * 1.22), 4) || open(a.clone().add(x * 2.26, 0, z * 2.26), 5);
    }

    static boolean guard(Companion c, Pack.State s, Player p, Location a, Location b, Pathfinder nav, long t) {
        var w = c.wolf;
        if (c.sitHome == null || c.sitHome.getWorld() != a.getWorld() || a.getY() - b.getY() <= 3.35 || c.restricted
                || c.retreating || c.exile != null || c.motion.airborne() || c.diving.active || w.isInLava()
                || w.getFireTicks() > 0 || w.isUnderWater() || w.isLeashed() || !w.isOnGround() && !w.isInWater())
            return false;
        double dx = b.getX() - a.getX(), dz = b.getZ() - a.getZ(), r = Math.hypot(dx, dz);
        if (r > 10.6) return false;
        dx /= Math.max(.15, r);
        dz /= Math.max(.15, r);
        boolean lip = false;
        for (double d = .7; d <= Math.min(3.6, r + .9); d += .56) {
            if (open(a.clone().add(dx * d, 0, dz * d), 3)) {
                lip = true;
                break;
            }
        }
        if (!lip && !open(a, 3) && !open(a.clone().add(1, 0, 0), 4) && !open(a.clone().add(-1, 0, 0), 4)
                && !open(a.clone().add(0, 0, 1), 4) && !open(a.clone().add(0, 0, -1), 4))
            return false;

        // Keep an established dry way round the cut.
        var path = nav.getCurrentPath();
        if (path != null && nav.hasPath() && Routes.usable(c, path, b, true)) {
            var nodes = PathNodes.steps(c, path);
            Location prev = a;
            boolean good = true;
            for (int i = Math.max(0, path.getNextPointIndex()); i < nodes.size(); i++) {
                var q = nodes.get(i);
                if (prev.getY() - q.getY() > 2.35 || open(q, 2) || falling(q.getBlock())) {
                    good = false;
                    break;
                }
                prev = q;
            }
            if (good) return false;
        }
        Location home = c.sitHome;
        double x = home.getX() - a.getX(), z = home.getZ() - a.getZ();
        double h = Math.max(.1, Math.hypot(x, z));
        double ux = x / h - dx, uz = z / h - dz;
        double len = Math.hypot(ux, uz);
        if (len < .48) {
            ux = -dx;
            uz = -dz;
        } else {
            ux /= len;
            uz /= len;
        }
        Pack.hold(s, nav);
        s.stride.reset();
        s.precision.fine.clearGuide();
        s.goal = null;
        s.next = 0;
        s.flank = s.avoiding = false;
        for (int i = 0; i < 9; i++) {
            double angle = ((i + 1) / 2) * (i % 2 == 0 ? -.59 : .59);
            double x1 = ux * Math.cos(angle) - uz * Math.sin(angle), z1 = uz * Math.cos(angle) + ux * Math.sin(angle);
            Location q = a.clone().add(x1 * 1.56, 0, z1 * 1.56);
            if (!Traversal.loaded(q) || !Stride.inside(c, p, q) || Spill.water(q) || open(q, 1)
                    || open(q.clone().add(.78 * x1, 0, .78 * z1), 2))
                continue;
            Location goal = Traversal.walk(c, a, q, true);
            if (goal == null || !c.motion.safeCombatPath(a, goal) || c.hazardAt(goal)) continue;
            if (Precision.steer(w, goal, Math.min(c.app.cfg.chaseSpeed, Pace.WALK))) {
                s.turns.track(s, goal, t);
                break;
            }
        }
        return s.motive.set(Motive.Why.BANK_HOLD, t);
    }
}
