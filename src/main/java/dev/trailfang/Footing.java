package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;

final class Footing {
    private Footing() {
    }

    static boolean hot(Material type) {
        return switch (type) {
            case LAVA, LAVA_CAULDRON, FIRE, SOUL_FIRE, MAGMA_BLOCK, CAMPFIRE, SOUL_CAMPFIRE -> true;
            default -> false;
        };
    }

    static boolean sameBox(double x1, double y1, double z1, double x2, double y2, double z2, double half) {
        return Location.locToBlock(x1 - half) == Location.locToBlock(x2 - half)
            && Location.locToBlock(x1 + half) == Location.locToBlock(x2 + half)
            && Location.locToBlock(z1 - half) == Location.locToBlock(z2 - half)
            && Location.locToBlock(z1 + half) == Location.locToBlock(z2 + half)
            && Location.locToBlock(y1 + 0.001) == Location.locToBlock(y2 + 0.001);
    }

    static boolean heat(World world, double x, double y, double z, double half) {
        int h = Location.locToBlock(y + 0.001);
        if (h > world.getMinHeight() && h + 1 < world.getMaxHeight()) {
            for (int i = Location.locToBlock(x - half); i <= Location.locToBlock(x + half); i++) {
                for (int j = Location.locToBlock(z - half); j <= Location.locToBlock(z + half); j++) {
                    if (!world.isChunkLoaded(i >> 4, j >> 4)) {
                        return true;
                    }

                    for (int k = h - 1; k <= h + 1; k++) {
                        Material type = world.getBlockAt(i,k,j).getType();
                        if (hot(type) || k == h && type == Material.WITHER_ROSE) {
                            return true;
                        }
                    }
                }
            }

            return false;
        }

        return true;
    }

    static boolean deep(World world, double x, double y, double z) {
        return deep(world, x, y, z, FallGuard.HARMLESS);
    }

    /** Whether a wolf that steps here would fall further than this many blocks, or into heat. */
    static boolean deep(World world, double x, double y, double z, int limit) {
        int i = Location.locToBlock(x);
        int j = Location.locToBlock(z);
        int h = Location.locToBlock(y + 0.001);
        if (world.isChunkLoaded(i >> 4, j >> 4) && h < world.getMaxHeight()) {
            for (int k = h; k >= h - limit - 1 && k >= world.getMinHeight(); k--) {
                Block b = world.getBlockAt(i, k, j);
                if (hot(b.getType())) {
                    return true;
                }

                if (b.getType() == Material.WATER || !b.isPassable()) {
                    return false;
                }
            }

            return true;
        }

        return true;
    }

    static boolean clear(Location from, Location to) {
        return clear(from, to, FallGuard.HARMLESS);
    }

    static boolean clear(Location from, Location to, int limit) {
        if (from.getWorld() != to.getWorld()) {
            return false;
        }

        World w = from.getWorld();
        double x = from.getX();
        double y = from.getY();
        double z = from.getZ();
        double dx = to.getX() - x;
        double dy = to.getY() - y;
        double dz = to.getZ() - z;
        int count = Math.max(1, (int)Math.ceil(Math.hypot(dx, dz) * 4.0));
        if (count > 128) {
            return false;
        }

        boolean exiting = heat(w, x, y, z, 0.34);
        int lx = 0;
        int hx = 0;
        int lz = 0;
        int hz = 0;
        int cx = 0;
        int cz = 0;
        int cy = 0;

        for (int n = 1; n <= count; n++) {
            double f = (double)n / count;
            double px = x + dx * f;
            double pz = z + dz * f;
            double py = y + dy * f;
            int a = Location.locToBlock(px - 0.34);
            int b = Location.locToBlock(px + 0.34);
            int c = Location.locToBlock(pz - 0.34);
            int d = Location.locToBlock(pz + 0.34);
            int i = Location.locToBlock(px);
            int j = Location.locToBlock(pz);
            int k = Location.locToBlock(py + 0.001);
            if (n > 1 && a == lx && b == hx && c == lz && d == hz && i == cx && j == cz && k == cy) {
                if (n == count && exiting) {
                    return false;
                }
            } else {
                lx = a;
                hx = b;
                lz = c;
                hz = d;
                cx = i;
                cz = j;
                cy = k;
                boolean hot = heat(w, px, py, pz, 0.34);
                if (hot && (!exiting || n == count)) {
                    return false;
                }

                if (!hot) {
                    exiting = false;
                    if (deep(w, px, py, pz, limit)) {
                        return false;
                    }
                }
            }
        }

        return true;
    }
}
