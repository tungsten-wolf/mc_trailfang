package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.util.Vector;

/** Fire and lava. A route across weak ground, an escape or a jump must never grant permission to enter these. */
final class Heat {
    private Heat() {}

    // One tile of flow plus room for an adult wolf to stop short of the spreading edge.
    private static final double WARNING = 1.75;

    static boolean burns(Material m) {
        return m == Material.LAVA || m == Material.LAVA_CAULDRON || m == Material.FIRE || m == Material.SOUL_FIRE;
    }

    /** Actual footprint, including a diagonal corner. Ignore the mild hazards that WeakGround may cross. */
    static boolean touches(Location at, double half) {
        World world = at.getWorld();
        int h = Location.locToBlock(at.getY() + .001);
        if (h <= world.getMinHeight() || h + 1 >= world.getMaxHeight()) return true;
        for (int x = Location.locToBlock(at.getX() - half); x <= Location.locToBlock(at.getX() + half); x++)
            for (int z = Location.locToBlock(at.getZ() - half); z <= Location.locToBlock(at.getZ() + half); z++) {
                if (!world.isChunkLoaded(x >> 4, z >> 4)) return true;
                for (int y = h - 1; y <= h + 1; y++)
                    if (burns(world.getBlockAt(x, y, z).getType())) return true;
            }
        return false;
    }

    /** An escape can start inside heat but cannot enter it again after clearing the edge. */
    static boolean entering(Location from, Location to, double half) {
        if (from.getWorld() != to.getWorld()) return true;
        double dx = to.getX() - from.getX(), dy = to.getY() - from.getY(), dz = to.getZ() - from.getZ();
        int n = Math.max(1, (int)Math.ceil(Math.max(Math.abs(dx), Math.abs(dz)) / .25));
        if (n > 128) return true;
        boolean hot = touches(from, half);
        for (int i = 1; i <= n; i++) {
            double u = (double)i / n;
            boolean next = touches(i == n ? to : from.clone().add(dx*u, dy*u, dz*u), half);
            if (!hot && next) return true;
            hot = next;
        }
        return false;
    }

    /** Check the full width of a leap, including the exposed bottom of a gap and the head at its apex. */
    static boolean arc(Companion c, Location from, Location to) {
        if (to.getWorld() != from.getWorld()) return false;
        World world = from.getWorld();
        int top = Location.locToBlock(from.getY() + 1.28 + c.wolf.getHeight());
        int foot = from.getBlockY();
        if (top >= world.getMaxHeight() || foot <= world.getMinHeight()) return false;
        double dx = to.getX()-from.getX(), dz = to.getZ()-from.getZ(), half = c.wolf.getWidth()*.5 + .035;
        int n = Math.max(1, (int)Math.ceil(Math.hypot(dx, dz) * 5));
        if (n > 36) return false;
        int lx = 0, hx = 0, lz = 0, hz = 0;
        for (int i = 0; i <= n; i++) {
            double x = from.getX()+dx*i/n, z = from.getZ()+dz*i/n;
            int a = Location.locToBlock(x-half), b = Location.locToBlock(x+half);
            int d = Location.locToBlock(z-half), e = Location.locToBlock(z+half);
            if (i > 0 && lx == a && hx == b && lz == d && hz == e) continue;
            lx = a; hx = b; lz = d; hz = e;
            for (int u = a; u <= b; u++) for (int v = d; v <= e; v++) {
                if (!world.isChunkLoaded(u >> 4, v >> 4)) return false;
                for (int h = top; h >= Math.max(world.getMinHeight(), foot - 12); h--) {
                    Block block = world.getBlockAt(u, h, v);
                    if (burns(block.getType())) return false;
                    if (h < foot && (!block.isPassable() || block.isLiquid())) break;
                }
            }
        }
        return true;
    }

    // Along a bank, project the current drift through the next stride. Use the near face, not block centres.
    // Always warn a stationary wolf and one within braking distance even if it is starting to turn away.
    static boolean clearingBank(double dx, double dz, double distanceSq, Vector velocity) {
        if (distanceSq <= .45*.45 || Math.hypot(velocity.getX(), velocity.getZ()) <= .06) return false;
        double rx = Math.max(0, Math.abs(dx - velocity.getX()*3.5)-.5);
        double rz = Math.max(0, Math.abs(dz - velocity.getZ()*3.5)-.5);
        return rx*rx + rz*rz > .435*.435;
    }

    /** A fluid level, including a falling one, is still LAVA. Also see flows that predate our event history. */
    static Hazards.Zone incoming(Companion c, Location at) {
        World world = at.getWorld();
        if (c.wolf.isInWater() || c.wolf.isInLava() || c.motion.airborne() || !c.wolf.isOnGround()
                || !Traversal.loaded(at)) return null;
        // A block can change after the previous scan. Look one ordinary step ahead on every walk.
        boolean wide = (c.app.time + c.wolf.getEntityId()) % 4 == 0;
        double step = c.wolf.getWidth()*.5 + .38;
        double range = wide ? WARNING : step;
        int y = at.getBlockY();
        double leastSq = Double.POSITIVE_INFINITY;
        Vector source = null;
        double radius = 0;
        int cx = at.getBlockX(), cz = at.getBlockZ();
        int firstZ = Location.locToBlock(at.getZ()-range);
        int right = Location.locToBlock(at.getX()+range), back = Location.locToBlock(at.getZ()+range);
        for (int x = Location.locToBlock(at.getX()-range); x <= right; x++) {
            for (int z = firstZ; z <= back; z++) {
                if (!wide && x == cx && z == cz) continue;
                int sx = Math.abs(x-cx), sz = Math.abs(z-cz);
                boolean outer = sx == 2 || sz == 2;
                if (sx == 2 && sz == 2) continue;
                double dx = x+.5-at.getX(), dz = z+.5-at.getZ();
                double ex = Math.max(0, Math.abs(dx)-.5), ez = Math.max(0, Math.abs(dz)-.5);
                double distanceSq = ex*ex + ez*ez;
                if (distanceSq > range*range || distanceSq >= leastSq
                        || !world.isChunkLoaded(x >> 4, z >> 4)) continue;
                boolean above = Math.abs(dx) < .8 && Math.abs(dz) < .8;
                int high = !wide || outer ? y : Math.min(world.getMaxHeight()-1, y + (above ? 4 : 1));
                for (int h = y; h <= high; h++) {
                    Block b = world.getBlockAt(x,h,z);
                    Material type = b.getType();
                    if (h == y && (type == Material.FIRE || type == Material.SOUL_FIRE)
                            && distanceSq <= step*step) {
                        // Permit parallel travel. The forward component must close on the near face.
                        Vector v = c.wolf.getVelocity();
                        if (Math.copySign(ex, dx)*v.getX() + Math.copySign(ez, dz)*v.getZ() <= .003) break;
                    } else if (type == Material.LAVA) {
                        // React before the first flow update, but never to a pool behind a retaining wall.
                        if (outer) {
                            int mx = sx == 2 ? (x+cx)/2 : x;
                            int mz = sz == 2 ? (z+cz)/2 : z;
                            if (!world.isChunkLoaded(mx >> 4, mz >> 4)
                                    || !world.getBlockAt(mx, y, mz).isPassable()) break;
                        }
                        if (!above && clearingBank(dx, dz, distanceSq, c.wolf.getVelocity())
                                && !c.app.hazards.lavaMoves(at)) break;
                    } else {
                        if (!type.isAir() && !b.isPassable()) break;
                        continue;
                    }
                    source = new Vector(x+.5, y+.45, z+.5);
                    radius = Hazards.heatRadius(type);
                    leastSq = distanceSq;
                    break;
                }
            }
        }
        return source == null ? null : new Hazards.Zone(Hazards.Kind.HEAT, source, new Vector(), radius, 0);
    }
}
