package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockSupport;
import org.bukkit.entity.Player;

/** A raider can reach up to a handler from a stream. A guard still on the
 * bank may see the raider but cannot bite across the vertical gap. */
final class LowerBank {
    private Location goal;
    private long sent = -2, next, pursuit = -1;
    void reset() {
        goal = null;
        sent = -2;
        next = search = 0;
        pursuit = -1;
    }

    private static boolean exposed(
            Companion c, Pack.State s, Pack.Role role, Player p, Player owner, Location b, long t) {
        if (owner == null || owner.isDead() || owner.getWorld() != b.getWorld()) return false;
        Location h = owner.getLocation();
        double gap = h.distanceSquared(b);
        if (gap > 39 || Math.abs(h.getY() - b.getY()) > 3.7) return false;
        return t - s.enemy(p.getUniqueId()).ownerHit < 55 || gap < 16 || gap < 33 && Rotation.approaching(role, h, b);
    }

    boolean advance(Companion c, Pack.State s, Pack.Role role, Player p, Location a, Location b, Pathfinder nav,
            long t, double d, double bite) {
        var w = c.wolf;
        if (c.sitHome == null || d <= bite || d > 9 || t < next || role.count < 3 || !c.app.cfg.squads
                || !Concert.blade(p) || w.isLeashed() || c.restricted || c.returningHome || c.retreating
                || c.exile != null || c.motion.airborne() || c.diving.active || w.isInLava() || w.getFireTicks() > 0
                || w.getRemainingAir() < 160 || !w.isOnGround() && !w.isInWater() || w.getHealth() < .32 * c.maxHP()
                || c.ownerSneaking() || c.reflex.leads(t) || c.app.cfg.swimSpeed <= 0)
            return false;
        double height = a.getY() - b.getY();
        if (Math.abs(height) < .48 && t > pursuit || height < -1.7 || height > 5.15) return false;
        if (!exposed(c, s, role, p, c.owner(), b, t) || !Stride.inside(c, p, a)) return false;
        int n = 0;
        for (var member : role.positions)
            if (member.at().distanceSquared(b) < d * d - .15) n++;
        if (n >= Math.min(6, 1 + role.count / 2)) return false;
        if (goal != null && s.goal == goal && nav.hasPath() && search >= t + 3 && goal.distanceSquared(b) < 3.25
                && usable(c, p, nav.getCurrentPath(), a, goal))
            return s.motive.set(Motive.Why.BANK_RESCUE, t);
        if (goal != null && t <= sent + 2 && a.distanceSquared(goal) > .44 && goal.distanceSquared(b) < d * d - .2
                && send(c, s, p, a, goal, nav, t))
            return true;
        next = t + 3;
        double dx = b.getX() - a.getX(), dz = b.getZ() - a.getZ(), len = Math.hypot(dx, dz);
        if (len < .32) return false;
        dx /= len;
        dz /= len;
        int side = s.side;
        for (int i = 0; i < 7; i++) {
            double angle = side * ((i + 1) / 2) * (i % 2 == 0 ? .36 : -.36);
            double ux = dx * Math.cos(angle) - dz * Math.sin(angle);
            double uz = dz * Math.cos(angle) + dx * Math.sin(angle);
            double step = Math.min(1.86, len + (height > 1.5 ? .27 : -.18));
            Location q = a.clone().add(ux * step, 0, uz * step);
            if (q.distanceSquared(b) >= d * d - .065 || !Stride.inside(c, p, q)) continue;
            if (send(c, s, p, a, q, nav, t)) return true;
        }
        if (t >= search && role.count >= 4 && Stride.inside(c, p, b) && Traversal.loaded(b) && c.app.reservePath()) {
            search = t + 13;
            var path = nav.findPath(b);
            if (usable(c, p, path, a, b)) {
                Location end = PathNodes.end(c, path);
                if (end.distanceSquared(a) > .28 && nav.moveTo(path, Math.min(Pace.WALK, c.app.cfg.chaseSpeed))) {
                    s.stride.reset();
                    s.precision.fine.clearGuide();
                    s.goal = goal = end;
                    s.next = t + 2;
                    s.avoiding = s.flank = false;
                    s.controlling = true;
                    sent = t - 5;
                    return s.motive.set(Motive.Why.BANK_RESCUE, t);
                }
            }
        }
        return false;
    }

    private long search;
    private static boolean usable(Companion c, Player p, Pathfinder.PathResult path, Location a, Location to) {
        if (!Routes.usable(c, path, to, false)) return false;
        var steps = PathNodes.steps(c, path);
        double length = 0;
        Location last = a;
        for (int i = Math.max(0, path.getNextPointIndex()); i < steps.size(); i++) {
            Location q = steps.get(i);
            length += q.distance(last);
            if (length > 14 || !Stride.inside(c, p, q) || c.hazardAt(q) || last.getY() - q.getY() > 2.6
                    || q.getY() - last.getY() > 1.25 || !q.getWorld().getWorldBorder().isInside(q)
                    || GuardDuty.webbed(q, c.wolf.getWidth() * .5))
                return false;
            last = q;
        }
        return true;
    }
    // Probe the entire step at the current walking height. A wet landing
    // requires a solid bottom and an open surface. Never plan a long fall.
    private static Location floor(Companion c, Location q) {
        if (!Traversal.loaded(q) || !q.getWorld().getWorldBorder().isInside(q)) return null;
        Block at = q.getBlock();
        if (at.getY() <= q.getWorld().getMinHeight() + 4 || at.getY() + 2 >= q.getWorld().getMaxHeight()) return null;
        int water = -1;
        for (int i = 0; i <= 3; i++) {
            Block below = at.getRelative(0, -i, 0);
            if (below.getType() == Material.WATER) {
                if (water < 0) water = i;
                continue;
            }
            if (!below.isPassable() || below.isLiquid()) {
                if (i == 0 || below.isLiquid() || Landing.danger(below.getType())
                        || !below.getBlockData().isFaceSturdy(BlockFace.UP, BlockSupport.FULL))
                    return null;
                Location pad = q.clone();
                pad.setY(below.getY() + 1);
                if (!Landing.safeStep(pad) || c.hazardAt(pad) || c.wolf.collidesAt(pad) && c.wolf.collidesAt(q)
                        || water >= 0 && (i - water > 2 || at.getRelative(0, 1 - water, 0).isLiquid()))
                    return null;
                return pad;
            }
            if (water >= 0 || Landing.danger(below.getType())) return null;
        }
        return null;
    }

    private static Location safe(Companion c, Location a, Location end) {
        double dx = end.getX() - a.getX(), dz = end.getZ() - a.getZ();
        double length = Math.hypot(dx, dz);
        if (length > 2.51 || length < .075) return null;
        int count = (int) Math.ceil(length / .24);
        Location last = a;
        for (int i = 1; i <= count; i++) {
            Location q = a.clone().add(dx * i / count, 0, dz * i / count);
            Location pad = floor(c, q);
            if (pad == null || pad.getY() > last.getY() + .60 || a.getY() - pad.getY() > 2.7
                    || !Footing.clear(last, pad) || !c.motion.safeCombatPath(last, pad))
                return null;
            last = pad;
        }
        if (c.wolf.collidesAt(last)) return null;
        if (last.getY() < a.getY() - .2 || Spill.water(last)) {
            double x = dx / length, z = dz / length;
            if (DropRim.open(last.clone().add(x * .72, 0, z * .72), 2)
                    || DropRim.open(last.clone().add(x * 1.34, 0, z * 1.34), 3))
                return null;
        }
        return last;
    }

    private boolean send(Companion c, Pack.State s, Player p, Location a, Location end, Pathfinder nav, long t) {
        Location q = safe(c, a, end);
        if (q == null || !Stride.inside(c, p, q) || !steer(c, q)) return false;
        Pack.hold(s, nav);
        s.stride.reset();
        s.precision.fine.clearGuide();
        s.goal = goal = q;
        s.next = 0;
        next = t;
        s.avoiding = s.flank = false;
        if (a.getY() - p.getY() > .55) pursuit = t + 18;
        sent = t;
        return s.motive.set(Motive.Why.BANK_RESCUE, t);
    }

    private static boolean steer(Companion c, Location to) {
        double pace = Math.min(Pace.WALK, c.app.cfg.chaseSpeed)
                * (c.wolf.isInWater() ? Math.min(1, c.app.cfg.swimSpeed) : 1);
        return Precision.steer(c.wolf, to, pace);
    }

    void carry(Companion c, Pack.State s, Player p, long now) {
        var w = c.wolf;
        if (sent + 1 != now || goal == null || s.goal != goal || w.getTarget() != p || c.escape != null
                || c.kite != null || c.sitHome == null || !c.canFight() || w.isInLava() || w.isUnderWater()
                || w.getFireTicks() > 0 || c.motion.airborne() || !w.isOnGround() && !w.isInWater()
                || goal.getWorld() != w.getWorld())
            return;
        Location a = w.getLocation();
        if (a.distanceSquared(goal) > .09 && Stride.inside(c, p, goal) && safe(c, a, goal) != null) steer(c, goal);
    }
}
