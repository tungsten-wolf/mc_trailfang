package dev.trailfang;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Predicate;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockSupport;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** When following elytra, wait for dry ground even if the nearest such place is well behind the owner. */
final class WingLanding {
    private static final int[] RADII = {2, 3, 4, 6, 8, 11, 14, 18, 22, 26};
    private static final int SPOKES = 20;
    static final double LOCAL_THREAT_SQ = 4 * 4;
    /** Ticks until search() has gone through its five sample patterns, one every ten ticks. */
    static final int SEARCH = 50;
    private WingLanding() {}

    // Folding the wings even for several seconds is not a landing. Share the observation
    // with companions whose original chunk is no longer ticking. Never hold a Player in a value.
    private static final Map<Player, Touchdown> flights = new WeakHashMap<>();
    static final class Touchdown {
        /** Sprint-jumping touches the ground for a single tick at a time. That long after the first touch it is no longer a bounce. */
        static final int SETTLED = 20;
        private long groundSince = -1, touched = -1;

        boolean waiting(boolean gliding, boolean supported, long now) {
            if (gliding) this.touched = -1;
            if (gliding || !supported) {
                this.groundSince = -1;
                return true;
            }
            if (this.touched < 0 || this.touched > now) this.touched = now;
            if (this.groundSince < 0 || this.groundSince > now) this.groundSince = now;
            return now - this.groundSince < 3 && now - this.touched < SETTLED;
        }
    }

    static boolean waiting(Player owner, long now) {
        boolean gliding = owner.isGliding();
        Touchdown flight = flights.get(owner);
        if (flight == null) {
            if (!gliding) return false;
            flights.put(owner, new Touchdown());
            return true;
        }
        if (flight.waiting(gliding, owner.isOnGround() || owner.isInWater(), now)) return true;
        flights.remove(owner);
        return false;
    }

    static void forget(Player owner) { flights.remove(owner); }

    static boolean worn(Player owner) {
        ItemStack chest = owner.getInventory().getChestplate();
        return chest != null && chest.getType() == Material.ELYTRA;
    }

    /** Check both the landing square and the first stride in every direction. No sparse leaves or moving floors. */
    private static boolean ground(Block floor) {
        Material type = floor.getType();
        return type.isSolid() && !Landing.danger(type) && !Landing.sculkTrigger(type)
            && type != Material.BRITTLE_ICE && type != Material.FROSTED_ICE && type != Material.SCAFFOLDING
            && type != Material.ICE && type != Material.PACKED_ICE && type != Material.BLUE_ICE
            && type != Material.MOVING_PISTON && type != Material.PISTON_HEAD && type != Material.SLIME_BLOCK
            && !type.name().endsWith("_LEAVES") && !type.name().endsWith("_TRAPDOOR")
            && !Mechanisms.loose(floor) && !ShoreApproach.waterBlock(floor)
            && floor.getBlockData().isFaceSturdy(BlockFace.UP, BlockSupport.FULL);
    }

    static boolean stable(Location at) {
        if (!Traversal.loaded(at)) return false;
        World world = at.getWorld();
        int x = at.getBlockX(), z = at.getBlockZ(), y = at.getBlockY();
        if (!ground(world.getBlockAt(x, y - 1, z))) return false;
        for (int i = x - 1; i <= x + 1; i++) for (int j = z - 1; j <= z + 1; j++) {
            if (!world.isChunkLoaded(i >> 4, j >> 4)
                    || !world.getWorldBorder().isInside(new Location(world, i + .5, y, j + .5))
                    || !ground(world.getBlockAt(i, y - 1, j))) return false;
            for (int h = y; h <= y + 1; h++) {
                Block b = world.getBlockAt(i, h, j);
                Material m = b.getType();
                if (m.isAir()) continue;
                if (!b.isPassable() || b.isLiquid() || Landing.danger(m) || Landing.sculkTrigger(m)
                        || ShoreApproach.waterBlock(b) || m.name().endsWith("_PRESSURE_PLATE")
                        || m == Material.TRIPWIRE || m == Material.SCAFFOLDING) return false;
            }
        }
        // Reject a pool, fire or an overhanging stream on the rim of the pad.
        for (int i = x - 2; i <= x + 2; i++) for (int j = z - 2; j <= z + 2; j++) {
            if (!world.isChunkLoaded(i >> 4, j >> 4)) return false;
            int height = Math.abs(i-x) <= 1 && Math.abs(j-z) <= 1 ? 5 : 2;
            for (int h = y-1; h <= Math.min(y + height, world.getMaxHeight()-1); h++) {
                Block b = world.getBlockAt(i,h,j);
                if (Footing.hot(b.getType())) return false;
                if (h > y+1 && !b.isPassable() && !b.isLiquid()) break;
            }
        }
        return true;
    }

    /** The line of sight check must not look through an unloaded chunk. */
    static boolean loadedBetween(Location a, Location b) {
        World world = a.getWorld();
        int x = a.getBlockX() >> 4, z = a.getBlockZ() >> 4;
        int u = b.getBlockX() >> 4, v = b.getBlockZ() >> 4;
        if (world != b.getWorld() || Math.abs(x - u) > 6 || Math.abs(z - v) > 6) return false;
        for (int i = Math.min(x, u); i <= Math.max(x, u); i++)
            for (int j = Math.min(z, v); j <= Math.max(z, v); j++)
                if (!world.isChunkLoaded(i, j)) return false;
        return true;
    }

    static boolean gain(Location here, Location owner, Location spot) {
        if (spot.distanceSquared(here) < 16) return false;
        return spot.distance(owner) <= here.distance(owner)-3;
    }

    static Location find(Companion c, Player p, Hazards hazards, boolean rescue) {
        if (c.wolf.getWidth() > 1 || c.wolf.getHeight() > 2) return null;
        Location origin = p.getLocation(), here = c.wolf.getLocation();
        boolean same = origin.getWorld() == here.getWorld();
        return search(p, origin, c.wolf.getEntityId() + c.app.time/10,
            spot -> !same || rescue || gain(here, origin, spot),
            spot -> Hazards.margin(hazards.scan(spot), Hazards.body(spot)) >= 1.5
                && c.pressure.safeReturn(spot, c.wolf, c.app.time)
                && (!same || !c.wolf.collidesAt(spot))
                && spot.getWorld().getNearbyLivingEntities(spot, .8, 1, e -> e != c.wolf).isEmpty());
    }

    private static boolean visible(Player p, Location spot) {
        Location target = spot.clone().add(0,.55,0);
        Location eye = p.getEyeLocation();
        double length = eye.distance(target);
        if (length <= 128) return p.hasLineOfSight(target);
        // Paper caps hasLineOfSight(Location) at 128. The caller has verified every
        // chunk between the two points, so the longer downward ray is safe here.
        return eye.getWorld().rayTraceBlocks(eye, target.toVector().subtract(eye.toVector()).normalize(),
            length, org.bukkit.FluidCollisionMode.NEVER, false) == null;
    }

    private static boolean supported(World w, int x, int y, int z) {
        return w.isChunkLoaded(x >> 4,z >> 4) && ground(w.getBlockAt(x,y-1,z));
    }

    /** A ray may graze the edge of a distant platform. Try its interior once. */
    private static boolean center(Location spot) {
        if (!Traversal.loaded(spot)) return false;
        World w = spot.getWorld();
        int x = spot.getBlockX(), y = spot.getBlockY(), z = spot.getBlockZ();
        if (!supported(w,x,y,z)) return false;
        int dx = Boolean.compare(supported(w,x+1,y,z), supported(w,x-1,y,z));
        int dz = Boolean.compare(supported(w,x,y,z+1), supported(w,x,y,z-1));
        if (dx == 0 && dz == 0) return false;
        spot.add(dx, 0, dz);
        return stable(spot);
    }

    private static Location search(Player p, Location origin, long phase,
                                   Predicate<Location> useful, Predicate<Location> safe) {
        World world = origin.getWorld();
        double angle = Math.toRadians(origin.getYaw() + 180);
        // Vary the outer samples on a retry, keeping the search bounded even over an ocean.
        double shift = Math.floorMod(phase, 5) * .2;
        for (int radius : RADII) {
            int count = radius <= 4 ? 12 : SPOKES;
            for (int i = 0; i < count; i++) {
                int side = (i & 1) == 0 ? i / 2 : -(i + 1) / 2;
                double theta = angle + Math.PI * 2 * (side + shift) / count;
                int x = Location.locToBlock(origin.getX() - radius * Math.sin(theta));
                int z = Location.locToBlock(origin.getZ() + radius * Math.cos(theta));
                if (!world.isChunkLoaded(x >> 4, z >> 4)) continue;
                int top = world.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES) + 1;
                // At ground level this also works in a cave, below trees, or below the Nether roof.
                for (int level = 0; level < 3; level++) {
                    int y = switch (level) {
                        case 0 -> top;
                        case 1 -> origin.getBlockY();
                        default -> origin.getBlockY() - 1;
                    };
                    if (level != 0 && top <= y || y > origin.getY()+3 || y < origin.getY()-(p.isGliding() ? 192 : 96))
                        continue;
                    Location spot = new Location(world, x + .5, y, z + .5);
                    if (!useful.test(spot)
                            || !stable(spot) && (!center(spot) || !useful.test(spot))
                            || !loadedBetween(origin, spot) || !visible(p, spot) || !safe.test(spot)) continue;
                    spot.setDirection(p.getEyeLocation().subtract(spot).toVector());
                    spot.setPitch(0);
                    return spot;
                }
            }
        }
        return null;
    }
}
