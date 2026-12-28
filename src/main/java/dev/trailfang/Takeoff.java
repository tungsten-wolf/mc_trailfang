package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.util.Vector;

/**
 * Jumping up a block without breaking stride.
 *
 * A jump needs three ticks to rise a whole block. Vanilla asks for it when the nose is a hand's breadth from the
 * face, so a running wolf runs into the block, stops dead and then rises on the spot. This works out how far the
 * wolf gets in those three ticks and has it leave the ground that much earlier. In the air a mob keeps only about
 * half of its pace, so the one it had on the ground is carried over, once, as a sprinting player's jump does.
 * Nothing here changes in front of an enemy player, where being in the air for longer costs bites.
 */
final class Takeoff {
    /** Share of the ground speed left after the first tick, with ordinary blocks underfoot. */
    private static final double AIR = 0.91;
    /** Pace a mob gains each tick by steering in the air. */
    private static final double STEER = 0.02;
    /** Share of the pace carried into the air. */
    private static final double KEEP = 0.92;
    /** Blocks per tick. No more than the fastest run, whatever pushed the wolf before. */
    private static final double FASTEST = 0.37;
    /** Slower than this it is not running. */
    private static final double SLOW = 0.12;

    /** A walking pace, for a wolf that rose against the face from a standstill. */
    private static final double OVER = 0.2;

    private long jumped = -1;
    private Location lip;

    /**
     * A path node rounded to the whole block above a slab can be a block too high.
     * Use the top under the actual paws. Keep the heading through a short, checked jump
     * even when Paper drops its path on the first airborne tick.
     */
    static boolean partial(Companion c, Location from, int bx, int bz, double dx, double dz, double run) {
        if (!applies(c) || c.sitHome != null || c.escape != null || c.kite != null || c.diving.active
                || c.ownerSneaking() || c.wolf.getNoDamageTicks() > 0 || c.shoved.on(c.wolf, c.app.time)
                || c.wolf.getFireTicks() > 0 || !from.getWorld().isChunkLoaded(bx >> 4, bz >> 4)) return false;
        int y = from.getBlockY();
        if (y <= from.getWorld().getMinHeight() || y+2 >= from.getWorld().getMaxHeight()) return false;
        Material obstacle = from.getWorld().getBlockAt(bx, y, bz).getType();
        if (Math.abs(from.getY()-y) < .01 && obstacle != Material.SNOW && obstacle != Material.MUD
                && obstacle != Material.FARMLAND && obstacle != Material.DIRT_PATH) return false;
        Step state = Step.states.get(c);
        long now = c.app.time;
        // An aligned vanilla jump can be dropped by the next steering order.
        // Reassert it for up to three grounded ticks, within the original cooldown.
        boolean retry = state != null && now < state.next && state.next != now + 10;
        if (retry && (state.next - now < 7 || state.takeoff.jumped != now - 1
                || state.takeoff.lip == null || state.takeoff.lip.getWorld() != from.getWorld())) return false;
        Location center = new Location(from.getWorld(),bx+.5,from.getY(),bz+.5);
        Location top = Traversal.surface(c,center,1.001,0);
        if (top == null || top.getY()-from.getY() <= .6001 || Landing.touchesSculk(top)
                || !LowStep.overhead(c,from,top,top.getY()) || !Heat.arc(c,from,top)
                || !c.motion.safePath(from,top) || !Footing.clear(from,top)) return false;
        Location stop = top.clone().add(.38*dx,0,.38*dz);
        if (Traversal.surface(c,stop,.05,.05) == null
                || !top.getWorld().getNearbyLivingEntities(top,.36,.6,e -> e != c.wolf).isEmpty()) return false;
        if (state == null) { state = new Step(); Step.states.put(c,state); }
        if (retry && top.distanceSquared(state.takeoff.lip) > .01) return false;
        WolfGear.jump(c.wolf,true,c);
        state.pressed = true;
        if (!retry) state.next = now + 10;
        Takeoff step = state.takeoff;
        step.lip = top;
        step.jumped = now;
        step.x = dx;
        step.z = dz;
        step.pace = run >= SLOW && Traversal.surface(c,top.clone().add(dx,0,dz),.1,.6) != null ? run * KEEP : 0;
        return true;
    }
    private double pace;
    private double x;
    private double z;

    /** Fine steering may veto an automatic hop. This one was requested for a checked lip on this tick. */
    static boolean requested(Companion c, Location at, Location turn) {
        Step state = Step.states.get(c);
        if (state == null || !state.pressed || state.takeoff.jumped != c.app.time
                || turn.getWorld() != at.getWorld() || !applies(c)) return false;
        Takeoff t = state.takeoff;
        return t.lip != null && t.lip.getWorld() == at.getWorld() && t.lip.distanceSquared(at) <= 6.25
            && (turn.getX()-at.getX())*t.x + (turn.getZ()-at.getZ())*t.z > .02
            && Traversal.surface(c,t.lip,.02,.02) != null && c.motion.safePath(at,t.lip);
    }

    static boolean applies(Companion c) {
        return !(c.wolf.getTarget() instanceof Player);
    }

    /** Blocks per tick over the ground. The velocity read between ticks has already lost its share to friction. */
    static double run(double velocity, double slipperiness) {
        return Math.clamp(velocity / (slipperiness * AIR), 0, FASTEST);
    }

    static double run(Wolf w, double velocity) {
        return run(velocity, slipperiness(w.getLocation().subtract(0, 0.5, 0).getBlock().getType()));
    }

    static double slipperiness(Material floor) {
        return switch (floor) {
            case ICE, PACKED_ICE, FROSTED_ICE -> 0.98;
            case BLUE_ICE -> 0.989;
            case SLIME_BLOCK -> 0.8;
            default -> 0.6;
        };
    }

    /**
     * How far from the face the nose should be when the wolf jumps: the first two ticks are too low to clear it, and
     * the next chance to jump is a tick away.
     */
    static double lead(double run) {
        return run + (run * KEEP + STEER) + run;
    }

    /** In the air, or with the middle of the body already past the edge of a block. */
    static boolean overEdge(Wolf w) {
        return !w.isInWater() && (!w.isOnGround() || w.getLocation().subtract(0, 0.3, 0).getBlock().isPassable());
    }

    void ready(Companion c, int blockX, int y, int blockZ, double dirX, double dirZ, double run) {
        this.jumped = c.app.time;
        this.lip = null;
        this.x = dirX;
        this.z = dirZ;
        this.pace = run >= SLOW && this.onward(c, blockX, y, blockZ, dirX, dirZ) ? run * KEEP : 0;
    }

    /** A wolf that keeps its pace lands a block further on, so there must be ground there too. */
    private boolean onward(Companion c, int blockX, int y, int blockZ, double dirX, double dirZ) {
        int dx = Math.abs(dirX) > 0.38 ? (int)Math.signum(dirX) : 0, dz = Math.abs(dirZ) > 0.38 ? (int)Math.signum(dirZ) : 0;
        for (int up = 2; up >= 0; up--) {
            Location at = new Location(c.wolf.getWorld(), blockX + dx + 0.5, y + up, blockZ + dz + 0.5);
            if (!Traversal.loaded(at)) return false;
            if (Landing.platform(at)) return !c.hazardAt(at) && Heat.arc(c, c.wolf.getLocation(), at);
            if (up < 2 && !at.getBlock().isPassable()) return false;
        }
        return false;
    }

    /** Called while the wolf is in the air: keep the pace right after leaving the ground, or step over the lip once high enough. */
    void carry(Companion c) {
        Wolf w = c.wolf;
        Vector v = w.getVelocity();
        boolean leaving = this.jumped == c.app.time - 1;
        if (!leaving && (v.getY() <= 0 || v.getY() > 0.2) || w.isOnGround() || w.isInWater() || w.isInLava()
            || w.getNoDamageTicks() > 0 || c.motion.airborne() || !applies(c)) return;
        double wanted = this.pace;
        long age = c.app.time - jumped;
        if (lip != null && age > 0 && age <= 6 && lip.getWorld() == w.getWorld()) {
            Location at = w.getLocation();
            if (c.escape != null || c.shoved.on(w,c.app.time) || !Traversal.loaded(lip)
                    || Traversal.surface(c,lip,.01,.01) == null || !c.motion.safePath(at,lip)) return;
            double left = (lip.getX()-at.getX())*x + (lip.getZ()-at.getZ())*z;
            if (left < .12 || left > 2.1) return;
            if (!leaving && at.getY() >= lip.getY()-.005) wanted = Math.min(OVER, left*.55);
        } else if (!leaving) {
            PathResult path = w.getPathfinder().getCurrentPath();
            Location next = path == null ? null : PathNodes.next(c, path), here = w.getLocation();
            if (next == null || next.getWorld() != here.getWorld() || Math.abs(next.getY() - here.getY() + 0.12) > 0.14) return;
            double dx = next.getX() - here.getX(), dz = next.getZ() - here.getZ(), d = Math.hypot(dx, dz);
            if (d < 0.4 || d > 1.5) return;
            this.x = dx / d;
            this.z = dz / d;
            wanted = OVER;
        }
        if (v.getX() * this.x + v.getZ() * this.z < wanted) w.setVelocity(new Vector(this.x * wanted, v.getY(), this.z * wanted));
    }
}
