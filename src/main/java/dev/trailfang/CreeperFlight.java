package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/** Give a pursuer a clear line away from the owner without leaving the pack. */
final class CreeperFlight {
    private CreeperFlight() {}

    static boolean cooling(long interval, int previous, int fuse, int duration) {
        return interval == 1 && fuse > 0 && fuse < previous && duration - fuse >= 15;
    }

    static boolean inBlast(Creeper bomb, Player owner, double distanceSq) {
        if (bomb.isPowered()) return distanceSq <= 100;
        if (owner != null && bomb.getTarget() == owner && !bomb.isIgnited() && bomb.getExplosionRadius() <= 3)
            return distanceSq <= CreeperRescue.STANDOFF * CreeperRescue.STANDOFF;
        return distanceSq <= 64;
    }

    // Stay on the same side of the owner-to-creeper line. Moving across
    // that line can drag the pursuer directly through the owner.
    static Vector flank(Location at, Location danger, Location home) {
        double bx = danger.getX() - home.getX(), bz = danger.getZ() - home.getZ();
        double radius = Math.hypot(bx, bz);
        if (radius > 12 || radius < .1 || Math.abs(at.getY() - home.getY()) > 2
                || Math.abs(at.getY() - danger.getY()) > 2) return null;
        bx /= radius;
        bz /= radius;
        double x = at.getX() - home.getX(), z = at.getZ() - home.getZ();
        double side = Math.copySign(4, bx * z - bz * x);
        double ahead = radius + 1;
        return new Vector(ahead * bx - bz * side - x, 0, ahead * bz + bx * side - z);
    }

    // Slide along the tangent instead of cutting inside the fuse range.
    // The snapped destination and whole segment are checked again below.
    static Vector tangent(Vector offset, double dx, double dz, double buffer) {
        double d = Math.hypot(dx, dz);
        if (d < buffer) return null;
        double length = offset.length();
        if (length < .8) return new Vector();
        Vector step = offset.multiply(Math.min(3.25, length) / length);
        double toward = (step.getX() * dx + step.getZ() * dz) / d;
        double shorten = Math.max(0, toward - Math.max(0, d - buffer - .45));
        return step.subtract(new Vector(dx * shorten / d, 0, dz * shorten / d));
    }

    // Check the closest point on the entire step, including a diagonal cut.
    static boolean clear(Location at, Location end, Location danger, double distance) {
        double rx = end.getX() - at.getX(), rz = end.getZ() - at.getZ();
        double ax = danger.getX() - at.getX(), az = danger.getZ() - at.getZ();
        double lengthSq = rx * rx + rz * rz;
        double t = lengthSq == 0 ? 0 : Math.clamp((ax * rx + az * rz) / lengthSq, 0, 1);
        return Math.hypot(ax - rx * t, az - rz * t) >= distance;
    }

    static Location step(Companion c, Creeper bomb, Player owner, Location at, Location danger) {
        var wolf = c.wolf;
        boolean lit = bomb.getFuseTicks() > 0;
        if (bomb.getTarget() != wolf || bomb.isIgnited() || bomb.isPowered() && lit
                || bomb.getExplosionRadius() > 3 || owner == null || owner.getWorld() != at.getWorld()
                || !wolf.isOnGround() || wolf.isInWater() || c.retreating || c.pressure.fleeing(c.app.time)
                || wolf.getHealth() < c.maxHP() * .5) return null;
        double buffer = lit ? 6.75 : 3.85;
        double dx = danger.getX() - at.getX(), dz = danger.getZ() - at.getZ();
        Vector offset = flank(at, danger, owner.getLocation());
        if (offset == null) return null;
        offset = tangent(offset, dx, dz, buffer);
        if (offset == null) return null;
        if (offset.isZero()) return Landing.safeStep(at) ? at : null;
        for (double k = 1; k >= .5; k -= .25) {
            Location end = at.clone().add(k * offset.getX(), 0, k * offset.getZ()).toBlockLocation().add(.5, 0, .5);
            if (end.distanceSquared(at) < .16) return Landing.safeStep(at) ? at : null;
            if (clear(at, end, danger, buffer) && Landing.platform(end) && Footing.clear(at, end, 0)
                    && c.motion.safePath(at, end) && !wolf.collidesAt(end) && wolf.hasLineOfSight(end.clone().add(0, .6, 0)))
                return end;
        }
        return null;
    }
}
