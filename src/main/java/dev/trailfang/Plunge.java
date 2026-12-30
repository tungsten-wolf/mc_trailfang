package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.util.Vector;

/**
 * A wolf that runs into deep water jumps in, with the leap every wolf has. It gets over the slow first strokes
 * along the bank and lands beside whoever it is after.
 *
 * It never decides to enter the water. Only a wolf whose next step leaves the bank anyway takes off, and only when
 * the whole landing is open, deep water. A wolf in the air cannot turn, so it keeps to paddling where the opponent
 * waits for it with a weapon in hand.
 */
final class Plunge {
    /** One leap onto water a block lower lands about this far out. */
    private static final double FAR = 2.9;
    /** Where the next step ends, and the slowest run that takes off. */
    private static final double STEP = .55, RUN = .1;
    /** A blade reaches 3.3 blocks to a wolf, and he comes a little nearer while it is in the air. */
    private static final double SWORD = 4.3;
    private static final int FLIGHT = 24, REST = 30;
    private Location last;
    private long lastAt = -100, jumped = -100;

    /** In the air on the way into the water. The rules that keep paws on the ground wait for the splash. */
    boolean flying(Wolf w, long t) {
        return t - this.jumped >= 0 && t - this.jumped <= FLIGHT && !w.isInWater() && (t - this.jumped < 2 || !w.isOnGround());
    }

    void tick(Companion c, long t) {
        Wolf w = c.wolf;
        // Its way ended at the bank. It swims on at once and does not tread water until somebody thinks of a new one.
        if (this.jumped >= 0 && w.isInWater() && t - this.jumped < REST) {
            LivingEntity after = w.getPathfinder().hasPath() ? null : after(c);
            if (after != null && after != w.getTarget() && after.getLocation().distanceSquared(w.getLocation()) > 9) Precision.steer(w, after.getLocation(), Pace.WALK);
        }
        if (!w.isOnGround() || w.isInWater() || t - this.jumped < REST) {
            this.last = null;
            return;
        }
        Location here = w.getLocation(), before = this.last;
        long since = t - this.lastAt;
        this.last = here;
        this.lastAt = t;
        if (before == null || since != 1 || before.getWorld() != here.getWorld()) return;
        double dx = here.getX() - before.getX(), dz = here.getZ() - before.getZ(), pace = Math.hypot(dx, dz);
        if (pace < RUN || Math.abs(here.getY() - before.getY()) > .1) return;
        LivingEntity after = after(c);
        if (after == null) return;
        Location goal = after.getLocation();
        double x = goal.getX() - here.getX(), z = goal.getZ() - here.getZ(), d = Math.hypot(x, z);
        if (d < 2.2 || (dx * x + dz * z) / (pace * d) < .7) return;
        dx /= pace;
        dz /= pace;
        if (dry(here.clone().add(dx * STEP, 0, dz * STEP)) || !open(c, here, dx, dz)) return;
        Location landing = here.clone().add(dx * FAR, 0, dz * FAR);
        if (after instanceof Player p && !c.ownedBy(p) && waits(c, p, landing) || !c.motion.safeCombatPath(here, landing)) return;
        w.getPathfinder().stopPathfinding();
        w.setVelocity(Leap.velocity(w.getVelocity(), dx, dz));
        this.jumped = t;
    }

    /** Whoever this wolf swims for: its opponent, or its owner. */
    private static LivingEntity after(Companion c) {
        if (c.ownerSneaking() || c.retreating || c.restricted || c.escape != null || c.motion.airborne() || c.diving.active || c.wolf.isLeashed()
            || c.wolf.isSitting() || !c.canFight()) return null;
        LivingEntity target = c.wolf.getTarget();
        if (target == null && c.sitHome == null && c.goal.followingOwner()) target = c.owner();
        return target != null && target.getWorld() == c.wolf.getWorld() && Puddle.deep(target) ? target : null;
    }

    /** Someone with this wolf in view and a blade that reaches the landing strikes it there. Busy with somebody else, he does not. */
    private static boolean waits(Companion c, Player p, Location landing) {
        Location at = p.getLocation();
        double x = landing.getX() - at.getX(), z = landing.getZ() - at.getZ(), d = Math.hypot(x, z);
        if (d > SWORD) return false;
        Vector look = at.getDirection();
        double flat = Math.hypot(look.getX(), look.getZ());
        return flat < .05 || d < .3 || (look.getX() * x + look.getZ() * z) / (flat * d) > .35;
    }

    /** Whether the paws find ground here, on this level or a step up or down. */
    private static boolean dry(Location at) {
        if (!Traversal.loaded(at)) return true;
        Block feet = at.getBlock(), below = feet.getRelative(0, -1, 0);
        return !feet.isPassable() || !ShoreApproach.waterBlock(feet) && !below.isPassable() || !ShoreApproach.waterBlock(feet) && !ShoreApproach.waterBlock(below)
            && !ShoreApproach.waterBlock(below.getRelative(0, -1, 0));
    }

    /** Air over the whole way, and at its end water that is at least two blocks deep. */
    private static boolean open(Companion c, Location from, double dx, double dz) {
        World world = from.getWorld();
        int feet = Location.locToBlock(from.getY() + .01);
        double half = c.wolf.getWidth() * .5;
        for (double r = STEP; r <= FAR; r += .45) {
            for (int side = -1; side <= 1; side += 2) {
                double x = from.getX() + dx * r - dz * half * side, z = from.getZ() + dz * r + dx * half * side;
                int i = Location.locToBlock(x), k = Location.locToBlock(z);
                if (!world.isChunkLoaded(i >> 4, k >> 4)) return false;
                for (int y = feet; y <= feet + 1; y++) {
                    Block b = world.getBlockAt(i, y, k);
                    if (!b.isPassable() || Landing.danger(b.getType()) || b.getType() == Material.COBWEB || y > feet && b.isLiquid()) return false;
                }
                if (r < 1.4) continue;
                int top = feet;
                while (top > feet - 3 && world.getBlockAt(i, top, k).getType().isAir()) top--;
                if (DropRim.falling(world.getBlockAt(i, top, k)) || DropRim.falling(world.getBlockAt(i, top - 1, k))) return false;
                if (world.getBlockAt(i, top, k).getType() != Material.WATER || world.getBlockAt(i, top - 1, k).getType() != Material.WATER) return false;
            }
        }
        return !c.hazardAt(from.clone().add(dx * FAR, -1, dz * FAR));
    }
}
