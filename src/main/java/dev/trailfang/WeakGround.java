package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * Ground that hurts a little: magma blocks, campfires and sweet berry bushes.
 *
 * A wolf keeps off it, and a ring of magma used to be a wall. A few steps over it cost one or
 * two points of health, which is less than one blow. So it may be crossed when there is
 * something to gain on the other side. Nobody stops on it, and fire, lava, cobwebs, cactus
 * and withering roses stay as they were.
 */
final class WeakGround {
    /** The most of it on one way, in blocks: two burns, or three. */
    static final double WIDEST = 4.5;
    /** Ticks for which a wolf that has set out does not turn back at the first burn. */
    private static final int SETTLED = 8;

    private WeakGround() {
    }

    static boolean is(Material type) {
        return switch (type) {
            case MAGMA_BLOCK, CAMPFIRE, SOUL_CAMPFIRE, SWEET_BERRY_BUSH -> true;
            default -> false;
        };
    }

    /** Whether this wolf may step on it: allowed, and with the health to spare. */
    static boolean fit(Companion c) {
        double health = c.wolf.getHealth(), most = c.maxHP();
        return c.app.cfg.weakGround && !c.retreating && c.wolf.getFireTicks() <= 0 && health >= Math.max(8, most * 0.4);
    }

    /** Whether the wolf would stand on it here, and not beside it over an edge. */
    static boolean under(Location at) {
        Location feet = at.clone().add(0, 0.001, 0);
        return Traversal.loaded(feet) && (is(feet.getBlock().getType()) || is(feet.subtract(0, 1, 0).getBlock().getType()));
    }

    /** Whether the heat around this body is only of the weak kind, and the wolf is there on purpose. */
    static boolean settled(Companion c, Location at) {
        Pack.State s = Pack.data.get(c);
        return s != null && c.app.time - s.daring <= SETTLED && fit(c) && only(c, at);
    }

    /** Whether this body comes down onto it. Holding it back in the air would leave the wolf floating there. */
    static boolean falls(Companion c, Location from, Location to) {
        return c.app.cfg.weakGround && to.getY() < from.getY() - 0.01 && only(c, to);
    }

    private static boolean only(Companion c, Location at) {
        World world = at.getWorld();
        double half = c.wolf.getWidth() * 0.5 + 0.05;
        int y = Location.locToBlock(at.getY() + 0.001);
        for (int i = Location.locToBlock(at.getX() - half); i <= Location.locToBlock(at.getX() + half); i++) {
            for (int k = Location.locToBlock(at.getZ() - half); k <= Location.locToBlock(at.getZ() + half); k++) {
                if (!world.isChunkLoaded(i >> 4, k >> 4)) return false;
                for (int j = y - 1; j <= y + 1; j++) {
                    Material type = world.getBlockAt(i, j, k).getType();
                    if (!is(type) && (Footing.hot(type) || Landing.danger(type) && type != Material.COBWEB && type != Material.POINTED_DRIPSTONE)) return false;
                }
            }
        }
        return true;
    }

    /**
     * Straight off it by the shortest way, if possible on the side of the opponent. No path starts
     * on such ground, so a wolf that lost its way in the middle of it would stay there and burn.
     * This does not wait for the shared search time: it is a few short lines, and the paws are hot.
     */
    static boolean leave(Companion c, Location from) {
        double half = c.wolf.getWidth() * 0.5 + 0.05;
        if (!c.app.cfg.weakGround || !c.wolf.isOnGround() || c.wolf.isInWater() || !Traversal.loaded(from)
            || !Footing.heat(from.getWorld(), from.getX(), from.getY(), from.getZ(), half) || !only(c, from)) return false;
        HitboxMeshes meshes = c.app.boldMeshes;
        long start = System.nanoTime();
        Location foe = c.wolf.getTarget() instanceof Player p && p.getWorld() == from.getWorld() ? p.getLocation() : from, best = null;
        try {
            HitboxMesh mesh = meshes.of(from.getWorld(), c.app.time);
            double least = Double.MAX_VALUE;
            for (int n = 0; n < 16; n++) {
                double dx = Math.cos(n * Math.PI / 8), dz = Math.sin(n * Math.PI / 8);
                for (double r = 0.4; r <= WIDEST; r += 0.3) {
                    HitboxMesh.Rect floor = mesh.find(from.getX() + dx * r, from.getY(), from.getZ() + dz * r, 0);
                    if (floor == null) continue;
                    Location to = new Location(from.getWorld(), from.getX() + dx * r, floor.y, from.getZ() + dz * r);
                    double cost = r + 0.2 * to.distance(foe);
                    if (cost >= least) break;
                    if (c.hazardAt(to) || !mesh.walk(MeshRoute.point(from), MeshRoute.point(to))) continue;
                    least = cost;
                    best = to;
                    break;
                }
            }
        } finally {
            meshes.charge(start);
        }
        if (best == null) return false;
        if (c.wolf.getPathfinder().hasPath()) c.wolf.getPathfinder().stopPathfinding();
        return Precision.steer(c.wolf, best, Pace.WALK);
    }
}
