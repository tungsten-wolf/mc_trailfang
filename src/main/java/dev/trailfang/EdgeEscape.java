package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Wolf;

/** Footing for an outmatched wolf that has drawn a single large melee hunter. */
final class EdgeEscape {
    private EdgeEscape() {}

    // A wolf leaving a T junction may have to turn more than ninety degrees.
    static final int[] TURNS = {0, 30, -30, 60, -60, 85, -85, 90, -90, 100, -100};

    static boolean exposed(Location at, boolean grounded) {
        World w = at.getWorld();
        double x = at.getX(), y = at.getY(), z = at.getZ();
        // Check the lip and where a shove could carry the wolf. Do not turn a
        // vertical launch above an ordinary flat floor into a cliff warning.
        return Footing.heat(w, x, y, z, .95) || grounded &&
                (drop(w, x, y, z, .95) || drop(w, x, y, z, 2.65));
    }

    private static boolean drop(World w, double x, double y, double z, double d) {
        return Footing.deep(w, x+d, y, z) || Footing.deep(w, x-d, y, z)
            || Footing.deep(w, x, y, z+d) || Footing.deep(w, x, y, z-d);
    }

    /** A pursuer can shoulder the owner off the bridge even without changing target. */
    static boolean across(Location at, Location to, Location owner) {
        double x = owner.getX() - at.getX(), z = owner.getZ() - at.getZ();
        double dx = to.getX() - at.getX(), dz = to.getZ() - at.getZ();
        double toward = x*dx + z*dz;
        if (toward <= 0 || Math.abs(at.getY() - owner.getY()) > 2.25) return false;
        double t = Math.min(1, toward / Math.max(.01, dx*dx + dz*dz));
        return Math.hypot(x - t*dx, z - t*dz) < 2.4;
    }

    /** Keep space for a second shove. A short exit is still better than none. */
    static boolean deadEnd(Location from, Location target) {
        double x = target.getX(), z = target.getZ();
        double dx = x - from.getX(), dz = z - from.getZ();
        double length = Math.hypot(dx, dz);
        if (length < .45) return true;
        dx /= length;
        dz /= length;
        World w = target.getWorld();
        return Footing.deep(w, x+dx, target.getY(), z+dz)
            || Footing.deep(w, x+dx*3.25, target.getY(), z+dz*3.25);
    }

    // Only turn after a real hit and its knockback. If pinned against a drop,
    // look for a clear walking lane past the attacker, away from the owner.
    // The normal pathfinder and collisions still decide whether it can get by.
    static Location slip(Companion c, Location at, Location enemy, Location owner, double gapSq) {
        Wolf wolf = c.wolf;
        if (gapSq > 30.25 || gapSq < .64 || at.distanceSquared(owner) < 49
                || !wolf.isOnGround() || wolf.getNoDamageTicks() <= 4 || c.shoved.on(wolf, c.app.time)
                || c.dangerUntil < c.app.time + 60 || !c.odds.pursuedBy(c.danger)) return null;
        double dx = enemy.getX() - at.getX(), dz = enemy.getZ() - at.getZ();
        boolean eastWest = Math.abs(dx) > Math.abs(dz);
        int x = eastWest ? (int) Math.signum(dx) : 0;
        int z = eastWest ? 0 : (int) Math.signum(dz);
        if (!Footing.deep(at.getWorld(), at.getX() - 1.7*x, at.getY(), at.getZ() - 1.7*z)) return null;
        Location center = at.toBlockLocation().add(.5, 0, .5);
        for (int d = 8; d >= 4; d--) {
            Location to = center.clone().add(d*x, 0, d*z);
            if (d <= Math.max(Math.abs(dx), Math.abs(dz)) || to.distanceSquared(enemy) < 4
                    || to.distanceSquared(owner) < 10 || across(at, to, owner)
                    || !Landing.platform(to) || !Footing.clear(at, to) || !c.motion.safeCombatPath(at, to)
                    || wolf.collidesAt(to) || !wolf.hasLineOfSight(to.clone().add(0, .45, 0))) continue;
            return to;
        }
        return null;
    }
}
