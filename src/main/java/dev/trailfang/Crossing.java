package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;

/** A short jump during travel or a monster pursuit. The ordinary walking route gets first choice. */
final class Crossing {
    private Crossing() {}
    record Plan(Location landing, int ticks) {}

    /** First descending tick at the height of the far lip, with an ordinary 0.42 jump. */
    static int flight(double rise) {
        if (!Double.isFinite(rise) || Math.abs(rise) > 1.001) return 0;
        double y = 0, v = .42;
        for (int tick = 1; tick <= 16; tick++) {
            y += v;
            if (v < 0 && y <= rise + .001) return tick;
            v = (v - .08) * .98;
        }
        return 0;
    }

    /** A real gap, not a slab seam, a staircase or the near edge of a pool. */
    private static boolean gap(Location q) {
        if (!Traversal.loaded(q) || q.getBlockY() <= q.getWorld().getMinHeight()+1) return false;
        Block b = q.getBlock();
        for (int h = 0; h <= 2; h++, b = b.getRelative(BlockFace.DOWN)) {
            if (!b.isPassable() || b.isLiquid() || Landing.danger(b.getType())) return false;
        }
        return true;
    }

    private static boolean arc(Companion c, Location a, Location b, int ticks) {
        if (!Heat.arc(c, a, b) || !LowStep.overhead(c, a, b, Math.max(a.getY(), b.getY()))) return false;
        double dx = (b.getX()-a.getX())/ticks, dz = (b.getZ()-a.getZ())/ticks;
        double y = 0, v = .42;
        for (int i = 1; i < ticks; i++) {
            y += v;
            v = (v-.08)*.98;
            Location point = a.clone().add(dx*i, y, dz*i);
            if (!Traversal.loaded(point) || !point.getWorld().getWorldBorder().isInside(point)
                    || c.wolf.collidesAt(point) || point.getBlock().isLiquid() || Landing.danger(point.getBlock().getType()))
                return false;
        }
        return true;
    }

    private static Location foot(Companion c, Location q) {
        // Collision planes are gathered from one block below to two above the feet.
        Location pad = Traversal.surface(c, q, 1.001, 1.001);
        if (pad == null) pad = Traversal.surface(c, q.clone().subtract(0,1,0), .999, 0);
        return pad;
    }

    /** Can the current flight turn to this spot using the very same air steering as Motion.guide? */
    private static Plan turn(Companion c, Location start, Location pad, int age) {
        return turn(c,start,pad,pad,age);
    }

    private static Plan turn(Companion c, Location start, Location pad, Location aim, int age) {
        if (pad == null || !Traversal.loaded(pad) || Heat.touches(pad,c.wolf.getWidth()*.5+.04) || Landing.touchesSculk(pad)
                || !pad.getWorld().getNearbyLivingEntities(pad,.42,.65,e -> e != c.wolf).isEmpty()) return null;
        int ticks = flight(pad.getY()-start.getY());
        Location at = c.wolf.getLocation();
        if (ticks <= age || at.distanceSquared(pad) > 20 || !c.motion.safePath(at,pad)) return null;
        var velocity = c.wolf.getVelocity();
        for (int i = age; i < ticks; i++) {
            var offset = aim.toVector().subtract(at.toVector()).setY(0);
            double d = offset.length();
            if (d > .01) offset.multiply(Rules.gapSpeed(d,ticks-i) / d);
            velocity = Motion.steerAir(velocity,offset,.065);
            at.add(velocity);
            if (i+1 == ticks) at.setY(pad.getY());
            if (!Traversal.loaded(at) || !at.getWorld().getWorldBorder().isInside(at)
                    || Heat.touches(at,c.wolf.getWidth()*.5+.04) || c.wolf.collidesAt(at)) return null;
            velocity.setX(velocity.getX()*.91).setZ(velocity.getZ()*.91).setY((velocity.getY()-.08)*.98);
        }
        if (Step.horizontal(at,pad) <= .16 && Traversal.surface(c,at,.05,.05) != null)
            return new Plan(aim,ticks);
        // Only accept a landing by the paws if they overlap the top now and
        // momentum alone brings the centre back onto a confirmed support.
        double half = c.wolf.getWidth()*.5;
        double dx = pad.getX()-at.getX(), dz = pad.getZ()-at.getZ();
        if (Math.abs(dx) > .5+half-.10 || Math.abs(dz) > .5+half-.10 || dx*velocity.getX()+dz*velocity.getZ() <= 0) return null;
        Location paw = at.clone().add(Math.clamp(dx,-half+.06,half-.06),0,Math.clamp(dz,-half+.06,half-.06));
        Location next = at.clone().add(velocity.getX(),0,velocity.getZ());
        return Traversal.surface(c,paw,.05,.05) != null && Traversal.surface(c,next,.05,.05) != null
            && !Heat.entering(at,next,half+.04) ? new Plan(aim,ticks) : null;
    }

    /** A previously sound lip can vanish, grow a wall or ignite before touchdown. */
    static boolean changed(Companion c, Location pad) {
        double half = c.wolf.getWidth() * .5 + .035;
        if (!Traversal.loaded(pad) || Heat.touches(pad, half) || c.wolf.collidesAt(pad)
                || Heat.entering(c.wolf.getLocation(), pad, half)) return true;
        Block floor = pad.clone().subtract(0,.05,0).getBlock();
        return floor.isPassable() || floor.isLiquid() || Landing.danger(floor.getType());
    }

    /** The landing changed after launch. Keep the initial impulse, gravity and remaining time. */
    static Plan redirect(Companion c, Location start, Location blocked, int age) {
        if (start.getWorld() != blocked.getWorld()) return null;
        blocked = blocked.toBlockLocation().add(.5,blocked.getY()-blocked.getBlockY(),.5);
        Location origin = start.toBlockLocation().add(.5,0,.5);
        origin.setY(start.getY());
        Plan back = turn(c,start,Traversal.surface(c,origin,.05,.05),age);
        if (back != null) return back;
        // The original block may still be usable when only the approach
        // brushes a newly hot corner. Try the interior away from the fire.
        if (!Heat.touches(blocked,.24)) {
            for (double x : new double[]{-.25,0,.25}) for (double z : new double[]{-.25,0,.25}) {
                Location q = blocked.clone().add(x,0,z);
                if (Step.horizontal(start,q) > 3.55*3.55) continue;
                Plan inside = turn(c,start,Traversal.surface(c,q,.05,.05),age);
                if (inside != null) return inside;
            }
        }
        for (int r = 1; r <= 2; r++) for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) {
            if (Math.max(Math.abs(x),Math.abs(z)) != r) continue;
            Location q = blocked.clone().add(x,0,z);
            if (!Traversal.loaded(q) || Step.horizontal(start,q) > 3.55*3.55) continue;
            // Stay clear of the unsafe cell with the whole body and the first step.
            Location pad = Traversal.surface(c,q.clone().add(.25*x/r,0,.25*z/r),.05,.05);
            if (pad == null) continue;
            Plan side = turn(c,start,pad,age);
            if (side != null) return side;
            // If the centre is out of reach, approach the open side at its near edge.
            // The simulated turn must demonstrate the same support and braking checks.
            if (r == 1 && x*x + z*z == 1) {
                var travel = blocked.toVector().subtract(start.toVector()).setY(0);
                if (travel.lengthSquared() < .25) continue;
                Location edge = pad.clone().subtract(travel.normalize().multiply(.55));
                side = turn(c,start,pad,edge,age);
                if (side != null) return side;
            }
        }
        return null;
    }

    static Plan choose(Companion c, Location from, Location goal) {
        if (!Traversal.loaded(from) || from.getWorld() != goal.getWorld() || c.wolf.getTarget() instanceof Player
                || c.shoved.on(c.wolf, c.app.time) || c.escape != null || c.diving.active || c.wolf.getFireTicks() > 0
                || c.wolf.getNoDamageTicks() > 0 || c.wolf.isInWater() || c.sitHome != null) return null;
        var enemy = c.wolf.getTarget();
        if (enemy != null && (enemy.getWorld() != from.getWorld()
                || Step.horizontal(from, enemy.getLocation()) < Shortcut.AWAY * Shortcut.AWAY)) return null;
        double x = goal.getX()-from.getX(), z = goal.getZ()-from.getZ();
        double distance = Math.hypot(x, z);
        if (distance < 1.65) return null;
        x /= distance;
        z /= distance;
        if (!gap(from.clone().add(x*1.08, 0, z*1.08))
                || Traversal.surface(c, from, .03, .03) == null) return null;
        Plan best = null;
        double score = Double.POSITIVE_INFINITY;
        Location center = from.toBlockLocation().add(.5, 0, .5);
        center.setY(from.getY());
        for (int i = -3; i <= 3; i++) for (int k = -3; k <= 3; k++) {
            int axis = Math.max(Math.abs(i), Math.abs(k));
            if (axis < 2) continue;
            Location q = center.clone().add(i,0,k);
            double dx = q.getX()-from.getX(), dz = q.getZ()-from.getZ();
            double forward = x*dx + z*dz, across = Math.abs(dx*z - dz*x), d = Math.hypot(dx,dz);
            // Keep the existing one- and two-block spans. Prefer the closest aligned pad with a way off it.
            double cost = across*1.6 + d;
            if (cost >= score || d > 3.55 || d < 1.3 || forward < .60*d || forward > distance+.5
                    || !gap(from.clone().add(dx*1.1/d,0,dz*1.1/d))) continue;
            Location pad = foot(c, q);
            if (pad == null || enemy != null && Step.horizontal(pad,enemy.getLocation()) < Shortcut.AWAY * Shortcut.AWAY
                    || Landing.touchesSculk(pad) || !c.motion.safePath(from, pad)
                    || !pad.getWorld().getNearbyLivingEntities(pad,.42,.65,e -> e != c.wolf).isEmpty()) continue;
            int ticks = flight(pad.getY()-from.getY());
            if (ticks == 0 || d/ticks > .36) continue;
            Location brake = pad.clone().add(dx*.38/d,0,dz*.38/d);
            if (Traversal.surface(c,brake,.05,.05) == null || !arc(c,from,pad,ticks)) continue;
            // Centre the paws just inside a long, level lip and leave room to brake.
            if (d >= 2.55 && Math.abs(pad.getY()-from.getY()) <= .01) {
                Location first = pad.clone().subtract(.18*dx/d,0,.18*dz/d);
                if (Traversal.surface(c,first,.03,.03) != null && !c.wolf.collidesAt(first)
                        && arc(c,from,first,ticks)) pad = first;
            }
            best = new Plan(pad,ticks);
            score = cost;
        }
        return best;
    }
}
