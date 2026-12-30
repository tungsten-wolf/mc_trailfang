package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;

/** A short jump during travel or a monster pursuit. The ordinary walking route gets first choice. */
final class Crossing {
    private Crossing() {}
    record Plan(Location landing, int ticks, int hold, boolean brake) {
        Plan(Location landing,int ticks) { this(landing,ticks,0,false); }
        Plan(Location landing,int ticks,int hold) { this(landing,ticks,hold,false); }
    }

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

    /**
     * Paper resolves the vertical displacement before it moves the body sideways. The first
     * horizontal step loses ground friction, then guide() adds at most .065 each tick. A linear
     * interpolation can clear a takeoff roof too early. Sweep both the lagged and nominal track
     * with room for rounding and the real body, including the rear edge at the start of a tick.
     */
    static boolean canopy(Companion c, Location a, Location b, int ticks) {
        if (ticks <= 0) return false;
        double x = b.getX()-a.getX(), z = b.getZ()-a.getZ(), length = Math.hypot(x,z);
        if (length < 1) return false;
        double distance = 0, speed = length/ticks;
        double y = 0, v = .42, floor = Math.max(a.getY(),b.getY());
        for (int i=1; i<=ticks; i++) {
            double next = y+v;
            double roof = a.getY()+Math.max(y,next)+c.wolf.getHeight()+.04;
            double lo = Math.max(0,(distance-.05)/length);
            distance = Math.min(length,distance+speed);
            double hi = Math.min(1,Math.max(distance/length,(double)i/ticks)+.10/length);
            if (roof > floor && !LowStep.clearance(c,a.clone().add(x*lo,0,z*lo),
                    a.clone().add(x*hi,0,z*hi),floor,roof)) return false;
            if (i < ticks) speed = drift(speed,length-distance,ticks-i,i==1);
            y = next;
            v = (v-.08)*.98;
        }
        return true;
    }

    static double drift(double speed, double left, int ticks, boolean launch) {
        return drift(speed,left,ticks,launch,false);
    }

    // Cross a broad upper face while the paws are high, then use the last
    // four steps to slow down before the next obstruction. The guide and the
    // collision sweep must apply exactly the same acceleration limit.
    static double targetSpeed(double left, int ticks, boolean brake) {
        return brake && ticks>4 ? Math.min(.36,Rules.gapSpeed(left,ticks-2)) : Rules.gapSpeed(left,ticks);
    }

    static double drift(double speed, double left, int ticks, boolean launch, boolean brake) {
        double carried = speed*(launch ? .6*.91 : .91);
        return carried+Math.clamp(targetSpeed(left,ticks,brake)-carried,-.065,.065);
    }

    static boolean corridor(Companion c, Location a, Location b, int ticks, boolean planned) {
        return ticks > 0 && Heat.arc(c,a,b) && (LowStep.overhead(c,a,b,Math.max(a.getY(),b.getY()))
            || planned && canopy(c,a,b,ticks));
    }

    // A low branch above takeoff may end before the rising head reaches it. For a
    // long gap, test a second launch on the same block, within one ordinary stride.
    static Location forwardLip(Companion c,Location a,Location b,int ticks) {
        double dx=b.getX()-a.getX(), dz=b.getZ()-a.getZ(), length=Math.hypot(dx,dz);
        if (length<2.9 || ticks<=0) return null;
        Location lip=a.clone().add(.36*dx/length,0,.36*dz/length);
        if (lip.getBlockX()!=a.getBlockX() || lip.getBlockZ()!=a.getBlockZ()
                || !canopy(c,lip,b,ticks) || !Heat.arc(c,lip,b)
                || Traversal.surface(c,lip,.03,.03)==null || Landing.touchesSculk(lip)) return null;
        return lip;
    }

    private static boolean arc(Companion c, Location a, Location b, int ticks, boolean planned) {
        if (!corridor(c,a,b,ticks,planned)) return false;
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

    /** Use the same acceleration and remaining time as the controller of this jump. */
    private static Plan turn(Companion c, Location start, Location pad, Location aim, int age, boolean atlas) {
        if (pad == null || !Traversal.loaded(pad) || Heat.touches(pad,c.wolf.getWidth()*.5+.04) || Landing.touchesSculk(pad)
                || !pad.getWorld().getNearbyLivingEntities(pad,.42,.65,e -> e != c.wolf).isEmpty()) return null;
        double rise=pad.getY()-start.getY();
        if (atlas && (rise>1.01 || rise < -Trek.leapDrop(c)-.01)) return null;
        int ticks = atlas ? AtlasBody.flight(rise) : flight(rise);
        Location at = c.wolf.getLocation();
        if (ticks <= age || at.distanceSquared(pad) > 20 || !c.motion.safePath(at,pad)) return null;
        var velocity = c.wolf.getVelocity();
        for (int i = age; i < ticks; i++) {
            var offset = aim.toVector().subtract(at.toVector()).setY(0);
            double d = offset.length();
            if (d > .01) offset.multiply(Rules.gapSpeed(d,ticks-i) / d);
            velocity = Motion.steerAir(velocity,offset,atlas ? Trek.airControl(i) : .065);
            // Gravity is resolved before horizontal travel. A safe end position is
            // too late if the paws were still over empty space when the feet fell.
            boolean last = i+1 == ticks;
            Location corner = at.clone();
            corner.setY(last ? pad.getY() : at.getY()+velocity.getY());
            if (!Traversal.loaded(corner) || last && !c.wolf.collidesAt(corner.clone().subtract(0,.04,0))) return null;
            // Horizontal axes move in order of decreasing magnitude. The leading
            // shoulder may graze a hot block even with both tick endpoints clear.
            if (Math.abs(velocity.getX()) >= Math.abs(velocity.getZ())) corner.add(velocity.getX(),0,0);
            else corner.add(0,0,velocity.getZ());
            if (Heat.touches(corner,c.wolf.getWidth()*.5+.04) || c.wolf.collidesAt(corner)) return null;
            at.add(velocity);
            if (last) at.setY(pad.getY());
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
        return redirect(c,start,blocked,age,0);
    }

    /** An Atlas leap can span three empty blocks. Try to stay on course before turning back. */
    static Plan redirect(Companion c, Location start, Location blocked, int age, int flightTicks) {
        if (start.getWorld() != blocked.getWorld()) return null;
        double reach = flightTicks == 0 ? 3.55 : (AtlasSearch.REACH + .03) * flightTicks;
        boolean atlas = flightTicks > 0;
        blocked = blocked.toBlockLocation().add(.5,blocked.getY()-blocked.getBlockY(),.5);
        Location origin = start.toBlockLocation().add(.5,0,.5);
        origin.setY(start.getY());
        if (flightTicks == 0) {
            Plan back = turn(c,start,Traversal.surface(c,origin,.05,.05),origin,age,atlas);
            if (back != null) return back;
        }
        // The original block may still be usable when only the approach
        // brushes a newly hot corner. Try the interior away from the fire.
        if (!Heat.touches(blocked,.24)) {
            for (double x : new double[]{-.25,0,.25}) for (double z : new double[]{-.25,0,.25}) {
                Location q = blocked.clone().add(x,0,z);
                if (Step.horizontal(start,q) > reach*reach) continue;
                Plan inside = turn(c,start,Traversal.surface(c,q,.05,.05),q,age,atlas);
                if (inside != null) return inside;
            }
        }
        for (int r = 1; r <= 2; r++) for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) {
            if (Math.max(Math.abs(x),Math.abs(z)) != r) continue;
            Location q = blocked.clone().add(x,0,z);
            if (!Traversal.loaded(q) || Step.horizontal(start,q) > reach*reach) continue;
            // Stay clear of the unsafe cell with the whole body and the first step.
            Location pad = Traversal.surface(c,q.clone().add(.25*x/r,0,.25*z/r),.05,.05);
            if (pad == null) continue;
            Plan side = turn(c,start,pad,pad,age,atlas);
            if (side != null) return side;
            // If the centre is out of reach, approach the open side at its near edge.
            // The simulated turn must demonstrate the same support and braking checks.
            if (r == 1 && x*x + z*z == 1) {
                var travel = blocked.toVector().subtract(start.toVector()).setY(0);
                if (travel.lengthSquared() < .25) continue;
                travel.normalize();
                if (flightTicks > 0) {
                    Location wide = pad.clone().add(.2*x,0,.2*z).subtract(travel.clone().multiply(.20));
                    side = turn(c,start,pad,wide,age,atlas);
                    if (side != null) return side;
                }
                Location edge = pad.clone().subtract(travel.multiply(.55));
                side = turn(c,start,pad,edge,age,atlas);
                if (side != null) return side;
            }
        }
        if (!atlas) return null;
        Plan back = turn(c,start,Traversal.surface(c,origin,.05,.05),origin,age,true);
        if (back!=null || age>3) return back;
        // At a diagonal takeoff the centre may now be too close to the new
        // fire. Use the shoulder of the near bank to brake sideways as well.
        for (int x=-1;x<=1;x++) for (int z=-1;z<=1;z++) {
            if (x==0 && z==0) continue;
            Location side = origin.clone().add(x,0,z);
            back=turn(c,start,Traversal.surface(c,side,.05,.05),side,age,true);
            if (back!=null) return back;
        }
        return null;
    }

    static boolean allowed(Companion c, Location from, Location goal) {
        if (!Traversal.loaded(from) || from.getWorld() != goal.getWorld() || c.wolf.getTarget() instanceof Player
                || c.shoved.on(c.wolf, c.app.time) || c.escape != null || c.diving.active || c.wolf.getFireTicks() > 0
                || c.wolf.getNoDamageTicks() > 0 || c.wolf.isInWater() || c.sitHome != null) return false;
        var enemy = c.wolf.getTarget();
        if (enemy != null && (enemy.getWorld() != from.getWorld()
                || Step.horizontal(from, enemy.getLocation()) < Shortcut.AWAY * Shortcut.AWAY)) return false;
        return true;
    }

    /** Commit only to the surveyed pad. A nearer pad may lead into a cul-de-sac. */
    static Plan exact(Companion c, Location from, Location goal) {
        if (!allowed(c,from,goal) || !Traversal.loaded(goal)) return null;
        double dx = goal.getX()-from.getX(), dz = goal.getZ()-from.getZ(), d = Math.hypot(dx,dz);
        if (d > 3.55 || d < 1.3 || !gap(from.clone().add(dx*1.1/d,0,dz*1.1/d))
                || Traversal.surface(c,from,.03,.03) == null) return null;
        Location pad = Traversal.surface(c,goal,.03,.03);
        return checked(c,from,pad,dx,dz,d,true);
    }

    private static Plan checked(Companion c, Location from, Location pad, double dx, double dz, double d, boolean planned) {
        var enemy = c.wolf.getTarget();
        if (pad == null || enemy != null && Step.horizontal(pad,enemy.getLocation()) < Shortcut.AWAY * Shortcut.AWAY
                || Landing.touchesSculk(pad) || !c.motion.safePath(from, pad)
                || !pad.getWorld().getNearbyLivingEntities(pad,.42,.65,e -> e != c.wolf).isEmpty()) return null;
        int ticks = flight(pad.getY()-from.getY());
        if (ticks == 0 || d/ticks > .36) return null;
        Location brake = pad.clone().add(dx*.38/d,0,dz*.38/d);
        if (Traversal.surface(c,brake,.05,.05) == null) {
            // A single dry ledge at the foot of a step can catch the paws, yet a body
            // centred .38 beyond it would hit the riser. Aim a quarter block earlier
            // on this same ledge, preserving the full stopping distance. Require
            // a real collision ahead and dry support under the whole stop.
            if (!planned || d < 1.55 || !Traversal.loaded(brake) || !c.wolf.collidesAt(brake)) return null;
            Location near = pad.clone().subtract(.25*dx/d,0,.25*dz/d);
            Location stop = near.clone().add(.38*dx/d,0,.38*dz/d);
            if (near.getBlockX() != pad.getBlockX() || near.getBlockZ() != pad.getBlockZ()
                    || Traversal.surface(c,near,.03,.03) == null || Traversal.surface(c,stop,.03,.03) == null
                    || enemy != null && Step.horizontal(near,enemy.getLocation()) < Shortcut.AWAY * Shortcut.AWAY
                    || Landing.touchesSculk(near) || !c.motion.safePath(from,near)
                    || !near.getWorld().getNearbyLivingEntities(near,.42,.65,e -> e != c.wolf).isEmpty()
                    || !arc(c,from,near,ticks,true)) return null;
            return new Plan(near,ticks);
        }
        if (!arc(c,from,pad,ticks,planned)) return null;
        // Centre the paws just inside a long, level lip and leave room to brake.
        if (d >= 2.55 && Math.abs(pad.getY()-from.getY()) <= .01) {
            Location first = pad.clone().subtract(.18*dx/d,0,.18*dz/d);
            if (Traversal.surface(c,first,.03,.03) != null && !c.wolf.collidesAt(first)
                    && arc(c,from,first,ticks,planned)) pad = first;
        }
        return new Plan(pad,ticks);
    }

    static Plan choose(Companion c, Location from, Location goal) {
        if (!allowed(c,from,goal)) return null;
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
            Plan plan = checked(c,from,foot(c,q),dx,dz,d,false);
            if (plan == null) continue;
            best = plan;
            score = cost;
        }
        return best;
    }
}
