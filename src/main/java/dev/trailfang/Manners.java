package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;

/** Where an idle standing wolf should not settle: in a doorway, in front of a chest or furnace,
 * beside a bed, or on a pressure plate, tripwire or turtle egg. Walking across one is fine, and a
 * wolf told to sit there stays there. */
final class Manners {
    private static final BlockFace[] SIDES = {BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST};
    private static final int[][] STEPS = {
        {1, 0}, {0, 1}, {-1, 0}, {0, -1}, {1, 1}, {-1, 1}, {-1, -1}, {1, -1}, {2, 0}, {0, 2}, {-2, 0}, {0, -2}
    };
    private static final double PAW = 0.29;
    private static final Map<Companion, Stay> stays = new WeakHashMap<>();
    private static final Map<Player, Halt> halts = new WeakHashMap<>();
    /** How long the owner has to stand before wolves in one spot spread out. */
    private static final long HALT = 20;
    /** Two that stand in each other do not wait for that. */
    private static final double MERGED = .3 * .3, TOUCHING = .5 * .5;

    private static final class Halt {
        Location at;
        long since;
    }

    private static final class Stay {
        Location at, spot;
        long since, next, until;
        /** Chosen by a path search, so there may be no straight line to it. */
        boolean round;
    }

    private Manners() {
    }

    static boolean trodden(Material m) {
        return m == Material.TRIPWIRE || m == Material.TURTLE_EGG || m.name().endsWith("_PRESSURE_PLATE");
    }

    static boolean opensForward(Material m) {
        return switch (m) {
            case CHEST, TRAPPED_CHEST, ENDER_CHEST, BARREL, FURNACE, SMOKER, BLAST_FURNACE -> true;
            default -> m.name().endsWith("_CHEST");
        };
    }

    // Facing walls on opposite sides form a corridor, not a dead end.
    static boolean corner(Location at) {
        if (!Traversal.loaded(at)) return false;
        return (wall(at, 0, 1) || wall(at, 0, -1)) && (wall(at, 1, 0) || wall(at, -1, 0));
    }

    /** Leave room to turn around before the next step into a dead end. Opposite
     * walls in a through corridor do not count as two closed sides. */
    static boolean pocket(Location at) {
        return (wall(at,0,1) || wall(at,0,-1) || wall(at,0,2) || wall(at,0,-2))
            && (wall(at,1,0) || wall(at,-1,0) || wall(at,2,0) || wall(at,-2,0));
    }

    private static boolean wall(Location at, int dx, int dz) {
        Location next = at.clone().add(dx*.91, .52, dz*.91);
        if (!Traversal.loaded(next)) return false;
        Block b = next.getBlock();
        return !b.isPassable() && !b.isLiquid() && b.getBoundingBox().contains(next.toVector());
    }

    /** In a corner, or anywhere in the block that fills it. */
    static boolean tucked(Location at) {
        if (corner(at)) return true;
        Location middle = at.toBlockLocation().add(0.5, 0.0, 0.5);
        middle.setY(at.getY());
        return corner(middle);
    }

    static boolean poor(Location at) {
        if (!Traversal.loaded(at)) return false;
        Block feet = at.getBlock();
        if (WorkSpace.doorway(feet.getType())) return true;
        for (double x = -PAW; x <= PAW; x += 2 * PAW) {
            for (double z = -PAW; z <= PAW; z += 2 * PAW) {
                Location paw = at.clone().add(x, 0.0, z);
                if (Traversal.loaded(paw) && trodden(paw.getBlock().getType())) return true;
            }
        }
        if (tucked(at)) return true;
        for (BlockFace side : SIDES) {
            Location beside = feet.getLocation().add(side.getModX(), 0, side.getModZ());
            if (Traversal.loaded(beside) && inFrontOf(beside.getBlock(), side)) return true;
        }
        return false;
    }

    /** {@code side} points from the wolf to the block. */
    private static boolean inFrontOf(Block b, BlockFace side) {
        Material type = b.getType();
        if (type.isAir()) return false;
        if (type.name().endsWith("_BED")) return true;
        boolean door = WorkSpace.doorway(type);
        if (!door && !opensForward(type)) return false;
        BlockData data = b.getBlockData();
        if (!(data instanceof Directional facing)) return false;
        BlockFace front = facing.getFacing();
        // The upper half beside the wolf belongs to a door one block lower.
        if (door && data instanceof Bisected half && half.getHalf() == Bisected.Half.TOP) return false;
        return front == side.getOppositeFace() || door && front == side;
    }

    /** Called every tick, whatever the owner is doing. A step out of the way of their work comes first. */
    static void rest(Player owner, List<Companion> pack, long now) {
        Location center = owner.getLocation();
        boolean halted = halted(owner, center, now);
        boolean searched = false;
        Location eye = WorkSpace.handsOn(owner, now) ? owner.getEyeLocation() : null;
        for (Companion c : pack) {
            Stay stay = stays.get(c);
            if (stay != null && stay.spot != null) {
                walk(c, stay, center, now);
                continue;
            }
            if ((now + c.wolf.getEntityId()) % 5L != 0L) continue;
            Location at = c.wolf.getLocation();
            if (stay == null) stays.put(c, stay = new Stay());
            if (stay.at == null || stay.at.getWorld() != at.getWorld() || stay.at.distanceSquared(at) > 0.04) {
                stay.at = at;
                stay.since = now;
                continue;
            }
            if (searched || now - stay.since < 10L || now < stay.next || at.getWorld() != center.getWorld()
                || at.distanceSquared(center) > 144.0 || !WorkSpace.available(c, now) || c.wolf.getPathfinder().hasPath()
                || !(poor(at) || crowded(c, at, pack, halted ? TOUCHING : MERGED))) {
                continue;
            }
            searched = true; // at most one search per owner per tick
            stay.spot = choose(c, at, center, eye);
            stay.round = stay.spot == null && tucked(at);
            if (stay.round) stay.spot = wayOut(c, at, center, eye);
            stay.next = now + 40L;
            stay.until = now + (stay.round ? 60L : 30L);
            if (stay.spot != null) walk(c, stay, center, now);
        }
    }

    // Stepping aside while the owner is still walking can bring a wolf just
    // inside the start distance, and then it no longer follows.
    private static boolean halted(Player owner, Location at, long now) {
        Halt halt = halts.computeIfAbsent(owner, k -> new Halt());
        if (halt.at == null || halt.at.getWorld() != at.getWorld() || halt.at.distanceSquared(at) > 0.04) {
            halt.at = at;
            halt.since = now;
        }
        return now - halt.since >= HALT;
    }

    // A group can end a long climb at exactly the same position.
    // Leave one wolf in place. The rest may take a short ordinary walk,
    // only if a free, dry spot exists. No jump or shove is needed.
    private static boolean crowded(Companion c, Location at, List<Companion> pack, double gap) {
        if (!c.app.cfg.enhancedFollowPathfinding || c.goal == null || c.goal.followingOwner()
                || c.goal.busy() || c.trek.active() || c.shoved.on(c.wolf, c.app.time)) return false;
        for (Companion other : pack) {
            if (other.wolf.getEntityId() >= c.wolf.getEntityId() || !other.wolf.isOnGround()
                    || other.wolf.getWorld() != at.getWorld() || !other.wolf.isValid()) continue;
            if (other.wolf.getLocation().distanceSquared(at) < gap) return true;
        }
        return false;
    }

    /** Another wolf wants to land here. One that only stands about takes a step aside. */
    static void vacate(Companion c, long now) {
        Player owner = c.owner();
        Location at = c.wolf.getLocation();
        if (owner == null || owner.getWorld() != at.getWorld() || c.wolf.isSitting() || !WorkSpace.available(c, now)
            || c.goal == null || c.goal.followingOwner() || c.trek.active()) return;
        Stay stay = stays.computeIfAbsent(c, k -> new Stay());
        if (stay.spot != null || now < stay.next) return;
        stay.next = now + 10;
        stay.spot = choose(c, at, owner.getLocation(), null);
        stay.round = false;
        stay.until = now + 30;
        if (stay.spot != null) walk(c, stay, owner.getLocation(), now);
    }

    private static void walk(Companion c, Stay stay, Location center, long now) {
        Location at = c.wolf.getLocation();
        Location to = stay.spot;
        boolean there = at.getWorld() == to.getWorld() && at.distanceSquared(to) < 0.28;
        if (there || now >= stay.until || at.getWorld() != to.getWorld() || !WorkSpace.available(c, now) || !(stay.round ? stands(c, at, to, center) : fits(c, at, to, center))) {
            stay.spot = null;
            stay.at = null;
            return;
        }
        c.rest.spot = Pack.state(c).idle = to;
    }

    private static boolean fits(Companion c, Location at, Location to, Location center) {
        return stands(c, at, to, center) && Traversal.walk(c, at, to, true) != null;
    }

    private static boolean stands(Companion c, Location at, Location to, Location center) {
        double gap = to.distanceSquared(center);
        double follow = Math.min(6.0, c.app.cfg.followDistance);
        return gap >= .90 && gap <= Math.max(follow * follow, at.distanceSquared(center))
            && Pack.safe(c, to) && (!c.app.cfg.routeSearch || !Heat.exposed(at,to))
            && !Landing.touchesSculk(to) && !c.wolf.collidesAt(to)
            && to.getWorld().getNearbyLivingEntities(to, 0.55, 0.8, e -> e != c.wolf).isEmpty();
    }

    private static Location choose(Companion c, Location at, Location center, Location eye) {
        Wolf w = c.wolf;
        Location best = null;
        double cost = Double.POSITIVE_INFINITY;
        boolean boxed = tucked(at);
        int turn = Math.floorMod(w.getEntityId(), 4);
        for (int i = 0; i < STEPS.length; i++) {
            int[] step = STEPS[(i & ~3) + ((i + turn) & 3)];
            Location to = at.toBlockLocation().add(0.5 + step[0], 0.0, 0.5 + step[1]);
            to.setY(at.getY());
            double distance = at.distanceSquared(to);
            double score = boxed && distance < 2.5 ? distance + 4 : distance;
            if (distance < 0.36 || score >= cost || poor(to) || eye != null && Station.ahead(eye, to) || !fits(c, at, to, center)) continue;
            best = to;
            cost = score;
        }
        return best;
    }

    /** The nearest open place a wolf can walk to from a corner that furniture or other wolves close off. */
    private static Location wayOut(Companion c, Location at, Location center, Location eye) {
        Map<Location, Double> open = new HashMap<>();
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                Location to = at.toBlockLocation().add(0.5 + dx, 0.0, 0.5 + dz);
                to.setY(at.getY());
                if (dx * dx + dz * dz < 2 || !Landing.platform(to) || poor(to) || eye != null && Station.ahead(eye, to)
                    || !stands(c, at, to, center)) continue;
                // The place just behind the wall is near, but there is no way to it.
                open.put(to, dx * dx + dz * dz + (c.wolf.hasLineOfSight(to.clone().add(0, 0.5, 0)) ? 0.0 : 40.0));
            }
        }
        List<Location> near = open.keySet().stream().sorted(Comparator.comparingDouble(open::get)).limit(3).toList();
        for (Location to : near) {
            if (!c.app.reservePath()) return null;
            PathResult path = c.wolf.getPathfinder().findPath(to);
            if (path != null && path.canReachFinalPoint() && path.getPoints().size() < 12) return to;
        }
        return null;
    }
}
