package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.util.Vector;

final class Terrain {
    static double offset(double value) {
        double fraction = value - Math.floor(value);
        return fraction < 0.24 ? -0.24 : (fraction > 0.76 ? 0.24 : 0.0);
    }

    static boolean cornerSupport(Location point) {
        double x = offset(point.getX());
        double z = offset(point.getZ());
        if (x != 0.0 && Landing.platform(point.clone().add(x, 0.0, 0.0))) {
            return true;
        }

        return z != 0.0 && Landing.platform(point.clone().add(0.0, 0.0, z)) ? true : x != 0.0 && z != 0.0 && Landing.platform(point.clone().add(x, 0.0, z));
    }

    static boolean steerAroundEdge(Wolf wolf, Vector v) {
        if (!(Math.abs(v.getX()) < 0.015) && !(Math.abs(v.getZ()) < 0.015)) {
            Location at = wolf.getLocation();
            double probe = Math.max(0.52, Math.hypot(v.getX(), v.getZ()) * 2.0);
            Vector vx = new Vector(Math.copySign(probe, v.getX()), 0.0, 0.0);
            boolean x = !Motion.dangerAhead(at, vx) && Footing.clear(at, at.clone().add(vx));
            Vector vz = new Vector(0.0, 0.0, Math.copySign(probe, v.getZ()));
            boolean z = !Motion.dangerAhead(at, vz) && Footing.clear(at, at.clone().add(vz));
            if (!x && !z) {
                return false;
            }

            boolean keepX = x && (!z || Math.abs(v.getX()) >= Math.abs(v.getZ()));
            wolf.setVelocity(keepX ? v.clone().setZ(0) : v.clone().setX(0));
            return true;
        }

        return false;
    }

    static double forwardGap(Location owner, Location wolf, Vector dir) {
        return (wolf.getX() - owner.getX()) * dir.getX() + (wolf.getZ() - owner.getZ()) * dir.getZ();
    }

    static double lateralGap(Location owner, Location wolf, Vector dir) {
        return Math.abs((wolf.getX() - owner.getX()) * -dir.getZ() + (wolf.getZ() - owner.getZ()) * dir.getX());
    }

    static boolean aheadOrInView(double forward, double lateral, double dy) {
        return forward > -0.35 && forward < 4.5 && Math.abs(lateral) < 1.35 && Math.abs(dy) < 3.0;
    }

    static boolean holdBehind(double forward, double lateral, double dy) {
        return forward <= -0.35 && forward > -3.5 && Math.abs(lateral) < 1.8 && Math.abs(dy) < 3.0;
    }

    static Vector brakeForward(Vector velocity, Vector dir) {
        double dot = velocity.getX() * dir.getX() + velocity.getZ() * dir.getZ();
        return !(dot <= 0.0) && !(dot > 0.55) ? velocity.clone().subtract(dir.clone().multiply(dot)) : velocity;
    }

    private static boolean solidAt(World world, double x, double y, double z) {
        int bx = Location.locToBlock(x);
        int by = Location.locToBlock(y);
        int bz = Location.locToBlock(z);
        return by >= world.getMinHeight() && by < world.getMaxHeight() && world.isChunkLoaded(bx >> 4, bz >> 4)
            ? !world.getBlockAt(bx, by, bz).isPassable()
            : false;
    }

    static boolean inTunnel(Location ownerLoc) {
        return inTunnel(ownerLoc, ownerLoc.getDirection().setY(0));
    }

    private static boolean inTunnel(Location ownerLoc, Vector fwd) {
        World world = ownerLoc.getWorld();
        if (world == null) {
            return false;
        }

        if (fwd.lengthSquared() < 1.0E-6) {
            return false;
        }

        fwd.normalize();
        double x = ownerLoc.getX();
        double y = ownerLoc.getY();
        double z = ownerLoc.getZ();
        if (!solidAt(world, x, y + 2.05, z) && !solidAt(world, x, y + 3.05, z)) {
            return false;
        }

        double rx = -fwd.getZ();
        double rz = fwd.getX();
        boolean left = false;
        boolean right = false;

        for (double d : new double[]{0.85, 1.5, 2.2}) {
            if (!left && solidAt(world, x - rx * d, y + 1.0, z - rz * d)) {
                left = true;
            }

            if (!right && solidAt(world, x + rx * d, y + 1.0, z + rz * d)) {
                right = true;
            }

            if (left && right) {
                return true;
            }
        }

        return false;
    }

    static Vector tunnelDir(TrailFang app, Player owner) {
        if (owner != null && !owner.isInWater() && !owner.isFlying() && !owner.isGliding() && !Offer.held(owner, app.time)) {
            Location loc = owner.getLocation();
            Vector look = loc.getDirection().setY(0);
            if (look.lengthSquared() < 1.0E-6) {
                return null;
            }

            look.normalize();
            Vector dig = app.digDirection(owner, look);
            if (dig != null) {
                return dig;
            }

            Vector walk = Heading.of(owner, app.time);
            Vector way = walk == null ? look : walk;
            return inTunnel(loc, way) ? way : null;
        }

        return null;
    }

    static boolean verticalDig(int ownerY, int blockY, double horizDistSq, float pitch) {
        return horizDistSq <= 3.24 && (blockY < ownerY || pitch >= 55.0F && blockY <= ownerY);
    }

    static boolean inShaftColumn(double x, double z, int shaftX, int shaftZ) {
        return Math.abs(x - (shaftX + 0.5)) < 1.1 && Math.abs(z - (shaftZ + 0.5)) < 1.1;
    }

    static boolean inVerticalShaft(Location ownerLoc) {
        World world = ownerLoc.getWorld();
        if (world == null) {
            return false;
        }

        int bx = ownerLoc.getBlockX();
        int by = ownerLoc.getBlockY();
        int bz = ownerLoc.getBlockZ();
        int walled = 0;

        for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            if (solidAt(world, bx + d[0] + 0.5, by + 0.5, bz + d[1] + 0.5) || solidAt(world, bx + d[0] + 0.5, by + 1.5, bz + d[1] + 0.5)) {
                walled++;
            }
        }

        return walled >= 3;
    }

    static Location rimSpot(Wolf wolf, int shaftX, int shaftZ, double wolfY) {
        World world = wolf.getWorld();
        Location wl = wolf.getLocation();
        double baseAngle = Math.atan2(wl.getZ() - (shaftZ + 0.5), wl.getX() - (shaftX + 0.5));
        double[] deltas = new double[]{0.0, 0.6, -0.6, 1.2, -1.2, 2.0, -2.0, Math.PI};

        for (double dist : new double[]{2.2, 2.8, 1.8}) {
            for (double delta : deltas) {
                double ang = baseAngle + delta;
                int x = Location.locToBlock(shaftX + 0.5 + Math.cos(ang) * dist);
                int z = Location.locToBlock(shaftZ + 0.5 + Math.sin(ang) * dist);
                if (!inShaftColumn(x + 0.5, z + 0.5, shaftX, shaftZ)) {
                    for (int dy : new int[]{0, 1, -1}) {
                        Location candidate = new Location(world, x + 0.5, Location.locToBlock(wolfY) + dy, z + 0.5);
                        if (Landing.platform(candidate) && !wolf.collidesAt(candidate)) {
                            return candidate;
                        }
                    }
                }
            }
        }

        return null;
    }

    static Location behindSpot(Wolf wolf, Location ownerLoc, Vector dir) {
        Vector right = new Vector(-dir.getZ(), 0.0, dir.getX());

        for (double dist : new double[]{2.0, 2.5, 1.5, 3.0}) {
            for (int side : new int[]{0, 1, -1}) {
                Location base = ownerLoc.clone().subtract(dir.clone().multiply(dist)).add(right.clone().multiply(side)).toBlockLocation().add(0.5, 0.0, 0.5);

                for (int dy : new int[]{0, 1, -1}) {
                    Location candidate = dy == 0 ? base : base.clone().add(0.0, dy, 0.0);
                    if (Landing.platform(candidate) && !wolf.collidesAt(candidate)) {
                        return candidate;
                    }
                }
            }
        }

        return null;
    }
}
