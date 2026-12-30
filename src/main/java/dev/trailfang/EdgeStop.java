package dev.trailfang;

import io.papermc.paper.event.entity.EntityMoveEvent;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Wolf;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

/** Protect the last foothold when coasting or pressed by a passing mob. */
final class EdgeStop {
    private EdgeStop() {}

    static boolean losingFooting(Companion c, Location from, Location to, double half) {
        Wolf w = c.wolf;
        boolean same = from.getBlockX() == to.getBlockX() && from.getBlockZ() == to.getBlockZ();
        double paws = w.getWidth() * .5 - 1e-6;
        if (w.getFallDistance() > .78) return false;
        boolean shifted = !Footing.sameBox(from.getX(), from.getY(), from.getZ(), to.getX(), to.getY(), to.getZ(), paws);
        if (same && !shifted) return false;
        if (shifted && w.isOnGround() && losesBank(from, to, paws)) return true;
        if (!passive(c, from, to)) return false;

        // Only look up neighbours when stepping into unsupported space.
        World world = from.getWorld();
        int floor = Location.locToBlock(from.getY() + .001) - 1;
        if (floor < world.getMinHeight() || floor >= world.getMaxHeight()
            || !world.isChunkLoaded(to.getBlockX() >> 4, to.getBlockZ() >> 4)
            || !world.getBlockAt(to.getBlockX(), floor, to.getBlockZ()).isPassable()) {
            return false;
        }
        double dx = to.getX() - from.getX(), dz = to.getZ() - from.getZ();
        if (same) {
            return losesEdge(from, to, paws) && !WayDown.planned(c, to) && !Shortcut.over(c)
                && pressed(w, from, dx, dz, false);
        }
        if (!pressed(w, from, dx, dz, true)) return false;
        // The centre may be above a harmless step while one paw is over lava.
        for (int x = to.getBlockX() - 1; x <= to.getBlockX() + 1; x++) {
            for (int z = to.getBlockZ() - 1; z <= to.getBlockZ() + 1; z++) {
                if (Math.abs(to.getX() - x - .5) > .5 + half || Math.abs(to.getZ() - z - .5) > .5 + half) continue;
                if (Footing.deep(world, x + .5, from.getY(), z + .5)) return true;
            }
        }
        return false;
    }

    // The warning box may cover lava both before and after a short step.
    // Check the actual paws when the last sliver of solid footing disappears.
    // Leave a running jump, an ongoing fall and lateral travel along the lip alone.
    static boolean losesBank(Location from, Location to, double paws) {
        double y = from.getY();
        if (Math.abs(y - to.getY()) > 1e-6) return false;
        World world = from.getWorld();
        int floor = Location.locToBlock(y - 1e-6);
        int x = to.getBlockX(), z = to.getBlockZ();
        return floor >= world.getMinHeight() && floor < world.getMaxHeight()
            && world.isChunkLoaded(x >> 4, z >> 4)
            && Heat.burns(world.getBlockAt(x, floor, z).getType())
            && support(to, paws, y) < y - 1e-6 && support(from, paws, y) >= y - 1e-6;
    }

    private static boolean passive(Companion c, Location from, Location to) {
        Wolf w = c.wolf;
        return c.sitHome == null && c.app.time >= c.dropsUntil && !c.inCombat() && !c.retreating
            && w.getTarget() == null && w.isCollidable() && !w.isInWater() && !c.motion.airborne()
            && (!Trek.leads(c, c.app.time) || c.trek.offCourse(from, to));
    }

    // The centre may already be outside the lip. In the last fraction of a
    // block a sideways contact can change the landing column. Only challenge
    // the step when the entire footprint would actually lose its support.
    static boolean losesEdge(Location from, Location to, double paws) {
        World world = from.getWorld();
        double y = from.getY();
        if (Math.abs(to.getY() - y) > 1e-6
            || !Footing.deep(world, to.getX(), y, to.getZ(), FallGuard.HARMLESS - 1)
            || support(from, paws, y) < y - 1e-6 || support(to, paws, y) >= y - 1e-6) return false;
        // A three-block drop is normally harmless. A mob jumping back up can
        // push a falling wolf sideways onto deeper ground or into lava.
        for (int x = to.getBlockX() - 1; x <= to.getBlockX() + 1; x++) {
            for (int z = to.getBlockZ() - 1; z <= to.getBlockZ() + 1; z++) {
                if (Footing.deep(world, x + .5, y, z + .5)) return true;
            }
        }
        return false;
    }

    private static boolean pressed(Wolf w, Location from, double dx, double dz, boolean separating) {
        // A taller mob can touch the shoulders from one block higher.
        // Just before losing the very last foothold, also allow for one
        // block of separation below. A jumping mob can close it in the fall.
        double x = from.getX(), y = from.getY(), z = from.getZ(), r = w.getWidth() * .5 + .035;
        BoundingBox body = new BoundingBox(x - r, separating ? y : y - 1, z - r, x + r, y + w.getHeight(), z + r);
        return !from.getWorld().getNearbyLivingEntities(from, .98, 1.1, e -> e instanceof Mob other && other != w
            && other.getWidth() >= 1.2 && other.isCollidable() && other.getTarget() == null
            && (!separating || (from.getX() - other.getX()) * dx + (from.getZ() - other.getZ()) * dz > 0)
            && other.getBoundingBox().overlaps(body)
            && !w.getCollidableExemptions().contains(other.getUniqueId())
            && !other.getCollidableExemptions().contains(w.getUniqueId())).isEmpty();
    }

    // A sequence of rejected steps can store the shove until the first
    // unblocked tick. Leave both tangential motion and real knockback alone.
    private static void deflect(Companion c, Location from, Location to, boolean forced) {
        if (!forced && !passive(c, from, to)) return;
        Wolf w = c.wolf;
        double dx = to.getX() - from.getX(), dz = to.getZ() - from.getZ();
        Vector v = w.getVelocity();
        if (removePush(v, dx, dz) && (forced || pressed(w, from, dx, dz, true))) w.setVelocity(v);
    }

    static boolean removePush(Vector v, double dx, double dz) {
        double projection = v.getX() * dx + v.getZ() * dz;
        if (projection <= 0 || dx * dx + dz * dz < 1e-7) return false;
        double factor = projection / (dx * dx + dz * dz);
        v.setX(v.getX() - factor * dx).setZ(v.getZ() - factor * dz);
        return true;
    }

    /** Top surface actually beneath a paw. A solid may project above its own block. */
    static double support(Location at, double half, double bottom) {
        World world = at.getWorld();
        double x = at.getX(), z = at.getZ(), best = Double.NEGATIVE_INFINITY;
        int lowest = Math.max(world.getMinHeight(), Location.locToBlock(bottom) - 1);
        int highest = Math.min(at.getBlockY(), world.getMaxHeight() - 1);
        for (int i = Location.locToBlock(x - half); i <= Location.locToBlock(x + half); i++) {
            for (int j = Location.locToBlock(z - half); j <= Location.locToBlock(z + half); j++) {
                if (!world.isChunkLoaded(i >> 4, j >> 4)) continue;
                for (int h = lowest; h <= highest; h++) {
                    for (BoundingBox b : CollisionPlane.boxes(world, i, h, j)) {
                        double y = h + b.getMaxY();
                        if (y <= at.getY() + 1e-6 && y > best && b.getMinX() + i < x + half && b.getMaxX() + i > x - half
                            && b.getMinZ() + j < z + half && b.getMaxZ() + j > z - half) best = y;
                    }
                }
            }
        }
        return best;
    }

    // Paper has already run gravity and accumulated fall distance when this event
    // fires. Cancelling an unsupported descent repeatedly puts the body back at
    // the same Y while velocity and the server's fall counter keep increasing.
    static void brake(Companion c, EntityMoveEvent event, Location from, Location to, boolean forced) {
        Wolf wolf = c.wolf;
        deflect(c, from, to, forced);
        double drop = from.getY() - to.getY();
        if (drop <= 1e-6) {
            event.setCancelled(true);
            return;
        }
        double pad = support(from, wolf.getWidth() * .5 - 1e-6, to.getY());
        if (pad < from.getY() - 1e-6) {
            Location down = to.clone();
            down.setX(from.getX());
            down.setZ(from.getZ());
            down.setY(Math.max(to.getY(), pad));
            event.setTo(down);
            if (pad > to.getY()) wolf.setFallDistance(rejected(wolf.getFallDistance(), pad - to.getY()));
            return;
        }
        event.setCancelled(true);
        wolf.setFallDistance(rejected(wolf.getFallDistance(), drop));
        var v = wolf.getVelocity();
        if (v.getY() < 0) wolf.setVelocity(v.setY(0));
    }

    static float rejected(float before, double undo) {
        return (float) Math.max(0, before - Math.max(0, undo));
    }
}
