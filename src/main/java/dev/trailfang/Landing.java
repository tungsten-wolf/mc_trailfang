package dev.trailfang;

import java.util.ArrayList;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockSupport;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.block.data.type.Slab.Type;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.util.Vector;

final class Landing {
    private static final int[][] OFFSETS = new int[][]{
        {2, 0},
        {2, 1},
        {1, 2},
        {0, 2},
        {-1, 2},
        {-2, 1},
        {-2, 0},
        {-2, -1},
        {-1, -2},
        {0, -2},
        {1, -2},
        {2, -1},
        {1, 1},
        {1, -1},
        {-1, 1},
        {-1, -1},
        {3, 0},
        {0, 3},
        {-3, 0},
        {0, -3},
        {3, 2},
        {-3, 2},
        {3, -2},
        {-3, -2},
        {2, 3},
        {-2, 3},
        {2, -3},
        {-2, -3}
    };
    private static final int[][] OUTER = rings();
    private static final int[][] FLANK = java.util.Arrays.copyOf(OUTER, 8 * 4); // First ring only.
    private static final int[] LEVELS = new int[]{0, 1, -1, -2};
    private static final int[][] CLOSE = new int[][]{{-1, 0}, {1, 0}, {0, -1}, {0, 1}, {0, 0}};

    static int[][] rings() {
        ArrayList<int[]> cells = new ArrayList<>();

        for (int r = 4; r <= 8; r++) {
            for (int n = -r; n < r; n++) {
                cells.add(new int[]{n, -r});
                cells.add(new int[]{r, n});
                cells.add(new int[]{-n, r});
                cells.add(new int[]{-r, -n});
            }
        }

        return cells.toArray(int[][]::new);
    }

    static boolean danger(Material type) {
        return switch (type) {
            case LAVA, LAVA_CAULDRON, FIRE, SOUL_FIRE, MAGMA_BLOCK, CACTUS, POWDER_SNOW, SWEET_BERRY_BUSH, WITHER_ROSE, CAMPFIRE, SOUL_CAMPFIRE, POINTED_DRIPSTONE, COBWEB, NETHER_PORTAL, END_PORTAL, END_GATEWAY -> true;
            default -> false;
        };
    }

    static boolean safeStep(Location point) {
        World world = point.getWorld();
        int x = point.getBlockX();
        int y = point.getBlockY();
        int z = point.getBlockZ();
        return world.isChunkLoaded(x >> 4, z >> 4) && y > world.getMinHeight() && y + 1 < world.getMaxHeight()
            ? !danger(world.getBlockAt(x, y, z).getType())
                && !danger(world.getBlockAt(x, y - 1, z).getType())
                && !danger(world.getBlockAt(x, y + 1, z).getType())
            : false;
    }

    static boolean walkableFloor(Material type, boolean fullUp, boolean bottomSlab, boolean stairs) {
        if (type == null || type == Material.AIR || danger(type)) {
            return false;
        }

        return !fullUp && !bottomSlab && !stairs
            ? type == Material.DIRT_PATH || type == Material.FARMLAND || type == Material.MUD || type == Material.SOUL_SAND
            : true;
    }

    static boolean isRail(Material type) {
        return type == Material.RAIL || type == Material.POWERED_RAIL || type == Material.DETECTOR_RAIL || type == Material.ACTIVATOR_RAIL;
    }

    static boolean sculkTrigger(Material type) {
        return type == Material.SCULK_SENSOR || type == Material.CALIBRATED_SCULK_SENSOR || type == Material.SCULK_SHRIEKER;
    }

    static boolean touchesSculk(Location loc) {
        if (loc != null && loc.getWorld() != null) {
            World w = loc.getWorld();
            int x = loc.getBlockX();
            int y = loc.getBlockY();
            int z = loc.getBlockZ();
            return w.isChunkLoaded(x >> 4, z >> 4) && y > w.getMinHeight() && y < w.getMaxHeight()
                ? sculkTrigger(w.getBlockAt(x, y, z).getType()) || sculkTrigger(w.getBlockAt(x, y - 1, z).getType())
                : false;
        }

        return false;
    }

    static boolean walkableFeet(Material type, boolean passable, boolean liquid) {
        if (liquid || type == null || danger(type)) {
            return false;
        }

        return !passable && !isRail(type) ? type.name().endsWith("_CARPET") : true;
    }

    static boolean platform(Location loc) {
        if (safeStep(loc) && loc.getWorld().getWorldBorder().isInside(loc)) {
            Block feet = loc.getBlock();
            Block floor = feet.getRelative(BlockFace.DOWN);
            Block top = feet.getRelative(BlockFace.UP);
            if (floor.isLiquid()) {
                return false;
            }

            BlockData data = floor.getBlockData();
            boolean fullUp = data.isFaceSturdy(BlockFace.UP, BlockSupport.FULL);
            boolean bottomSlab = data instanceof Slab slab && slab.getType() == Type.BOTTOM;
            boolean stairs = data instanceof Stairs;
            return walkableFloor(floor.getType(), fullUp, bottomSlab, stairs)
                && walkableFeet(feet.getType(), feet.isPassable(), feet.isLiquid())
                && top.isPassable()
                && !top.isLiquid();
        }

        return false;
    }

    private static double forward(Location owner, Location candidate) {
        double yaw = Math.toRadians(owner.getYaw());
        return -(candidate.getX() - owner.getX()) * Math.sin(yaw) + (candidate.getZ() - owner.getZ()) * Math.cos(yaw);
    }

    static boolean behind(Location owner, Location candidate) {
        return forward(owner, candidate) <= -0.35;
    }

    static boolean allowed(Location owner, Location candidate, boolean fallback) {
        return fallback ? forward(owner, candidate) <= 1.0E-8 : behind(owner, candidate);
    }

    static boolean transfer(Wolf wolf, Location spot, boolean emergency) {
        if (spot == null) {
            return false;
        } else if (!wolf.isInsideVehicle() || emergency && wolf.leaveVehicle()) {
            if (!wolf.teleport(spot)) {
                return false;
            }

            if (wolf.isValid() && wolf.getWorld() == spot.getWorld()) {
                wolf.setVelocity(new Vector());
                wolf.setFallDistance(0.0F);
            }

            return true;
        }

        return false;
    }

    static Location near(Companion c, Player p, Hazards hazards) {
        return near(c, p, hazards, false, false);
    }

    /** choosy: only a roomy, level place will do. */
    static Location near(Companion c, Player p, Hazards hazards, boolean emergency, boolean choosy) {
        if (emergency || !p.isGliding() && !p.isFlying() && !p.isInLava()) {
            Location spot = find(c, p, hazards, OFFSETS, false, choosy);
            return spot != null ? spot : find(c, p, hazards, CLOSE, true, choosy);
        }

        return null;
    }

    static Location across(Companion c, Player p, Hazards hazards) {
        Location spot = near(c, p, hazards, true, false);
        return spot != null ? spot : find(c, p, hazards, OUTER, true, false);
    }

    static Location help(Companion c, Player p, Hazards hazards) {
        if (p.isGliding() || p.isFlying() || p.isInLava()) return null;
        Location spot = find(c, p, hazards, OFFSETS, false, true, true);
        return spot != null ? spot : find(c, p, hazards, CLOSE, true, false, true);
    }

    private static Location find(Companion c, Player p, Hazards hazards, int[][] offsets, boolean fallback, boolean choosy) {
        return find(c, p, hazards, offsets, fallback, choosy, false);
    }

    private static Location find(Companion c, Player p, Hazards hazards, int[][] offsets, boolean fallback, boolean choosy, boolean help) {
        return find(c, p, hazards, offsets, fallback, choosy, help, null);
    }

    static Location flank(Companion c, Player p, Hazards hazards, Location threat) {
        return find(c, p, hazards, FLANK, true, true, false, threat);
    }

    private static Location find(Companion c, Player p, Hazards hazards, int[][] offsets, boolean fallback,
                                 boolean choosy, boolean help, Location threat) {
        Wolf wolf = c.wolf;
        Location facing = p.getLocation();
        Location origin = facing.toBlockLocation().add(0.5, 0.0, 0.5);
        List<Hazards.Zone> zones = hazards.scan(origin);
        int start = fallback ? 0 : Math.floorMod(wolf.getEntityId(), offsets.length);

        for (int dy : LEVELS) {
            for (int i = 0; i < offsets.length; i++) {
                int[] offset = offsets[(start + i) % offsets.length];
                Location candidate = origin.clone().add(offset[0], dy, offset[1]);
                if (threat != null && (dy != 0 || !MeleeSafety.safeFlank(threat.getX() - facing.getX(),
                        threat.getZ() - facing.getZ(), candidate.getX() - facing.getX(), candidate.getZ() - facing.getZ()))) continue;
                boolean shared = fallback && offset[0] == 0 && offset[1] == 0;
                if (shared) {
                    if (dy != 0) {
                        continue;
                    }

                    candidate.setX(facing.getX());
                    candidate.setZ(facing.getZ());
                }

                // A wall can leave every rear square blocked. Allow a small rounding
                // margin to the side in a rescue without jumping into the owner's swing.
                boolean side = help && forward(facing, candidate) <= .5 && Step.horizontal(facing, candidate) >= 1;
                if ((allowed(facing, candidate, fallback) || side)
                    && Traversal.loaded(candidate) && WingLanding.loadedBetween(facing, candidate)
                    && (shared || p.hasLineOfSight(candidate.clone().add(0.0, 0.5, 0.0)))
                    && (zones.isEmpty() || !(Hazards.margin(zones, Hazards.body(candidate)) < 0.75))
                    && platform(candidate)
                    && safeNeighbours(candidate)
                    && (!choosy || roomy(candidate))
                    && (!c.ownerSneaking() || !touchesSculk(candidate))
                    && c.pressure.safeReturn(candidate, wolf, c.app.time)
                    && (threat == null || p.getWorld().getNearbyLivingEntities(candidate, 4, 3,
                        e -> e instanceof org.bukkit.entity.Enemy).isEmpty())
                    && (wolf.getWorld() != p.getWorld() || !wolf.collidesAt(candidate))
                    && (wolf.getWorld() == p.getWorld() || !(wolf.getWidth() > 1.0) && !(wolf.getHeight() > 2.0))
                    && p.getWorld().getNearbyLivingEntities(candidate, 0.5, 0.55, e -> e != wolf && (!shared || e != p)).isEmpty()) {
                    candidate.setDirection(p.getEyeLocation().subtract(candidate).toVector());
                    candidate.setPitch(0.0F);
                    return candidate;
                }
            }
        }

        return null;
    }

    /** How many of the eight places around must be ground a wolf can step onto, and how many of them level. */
    private static final int ROOM = 5, LEVEL = 3;

    /**
     * Neither a ledge, a one-block passage nor broken ground. A wolf that only wants to catch up waits until its owner
     * has reached a better place.
     */
    static boolean roomy(Location at) {
        int room = 0, level = 0;
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                if (x == 0 && z == 0) continue;
                Location side = at.clone().add(x, 0, z);
                if (!Traversal.loaded(side)) return false;
                if (platform(side)) {
                    level++;
                    room++;
                } else if (platform(side.clone().add(0, 1, 0)) || platform(side.clone().subtract(0, 1, 0))) {
                    room++;
                } else if (side.getBlock().isPassable() && Footing.deep(at.getWorld(), side.getX(), at.getY(), side.getZ())) {
                    return false;
                }
            }
        }
        return room >= ROOM && level >= LEVEL;
    }

    /** A platform with nothing harmful beside it. */
    static boolean steady(Location at) {
        return platform(at) && safeNeighbours(at);
    }

    private static boolean safeNeighbours(Location at) {
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                Location side = at.clone().add(x, 0, z);
                if (Math.abs(x) + Math.abs(z) == 1 ? !safeStep(side) : Heat.touches(side, .34)) {
                    return false;
                }
            }
        }

        return true;
    }

    private Landing() {
    }
}
