package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;

final class ShoreApproach {
    static final Map<Companion, ShoreApproach> cache = new WeakHashMap<>();
    long next;
    long until;
    UUID id;
    boolean hold;
    boolean wet;
    static final int[] LEVELS = new int[]{0, 1, -1, 2, -2};

    static int range(int range, LivingEntity target) {
        return target instanceof Player ? RangedThreat.range(target) : range;
    }

    static void add(Set<LivingEntity> nearby, List<Companion> pack, Location center) {
        PursuitPolicy.collect(nearby, pack, center);
    }

    static Player guard(Companion pet, Location from, double range) {
        return PvpManeuvers.sentry(pet, from);
    }

    static boolean active(Companion pet) {
        if (pet.wades() || !(pet.wolf.getTarget() instanceof Player foe)) {
            return false;
        }

        ShoreApproach state = cache.get(pet);
        PvpManeuvers maneuver = PvpManeuvers.state(pet);
        UUID foeId = foe.getUniqueId();
        return maneuver.ringHold && foeId.equals(maneuver.focus) || state != null && state.hold && foeId.equals(state.id);
    }

    static boolean shore(Companion pet, Player foe, Location from, Pathfinder nav, long now, Location avoid) {
        if (pet.wades()) return false;
        if (PvpManeuvers.state(pet).ringHold && foe.getUniqueId().equals(PvpManeuvers.state(pet).focus)) {
            return true;
        }

        Location foeAt = foe.getLocation();
        if (from.getWorld() == foeAt.getWorld() && !(from.distanceSquared(foeAt) > 225.0)) {
            ShoreApproach state = cache.computeIfAbsent(pet, key -> new ShoreApproach());
            boolean anyWet = foe.isInWater() || pet.wolf.isInWater();
            if (!foe.getUniqueId().equals(state.id)) {
                state.hold = false;
                state.next = state.until = 0L;
                state.id = foe.getUniqueId();
            }

            if (now < state.next && anyWet == state.wet) {
                return state.hold;
            }

            boolean wetChanged = anyWet ^ state.wet;
            state.wet = anyWet;
            state.next = now + 4L;
            boolean swimming = pet.wolf.isInWater();
            boolean nearShore = near(from);
            boolean foeWet = foe.isInWater() || water(foeAt);
            boolean waterBetween = !swimming && cross(from, foeAt);
            boolean relevant = foeWet || swimming || nearShore || near(foeAt) || waterBetween;
            if (!relevant && now >= state.until) {
                if (state.hold) {
                    nav.stopPathfinding();
                }

                return state.hold = false;
            }

            if (relevant) {
                state.until = now + 12L;
            }

            if (!swimming && (!state.hold || wetChanged)) {
                nav.stopPathfinding();
            }

            state.hold = true;
            boolean foeAcross = foeWet || waterBetween;
            if (!swimming && !foeAcross && from.distanceSquared(foeAt) < 2.25) {
                nav.stopPathfinding();
                return true;
            }

            double dx = from.getX() - foeAt.getX();
            double dz = from.getZ() - foeAt.getZ();
            double distance = Math.hypot(dx, dz);
            double bearing = Math.atan2(dz, dx);
            boolean underFire = foeAcross && !swimming && PursuitPolicy.ranged(foe, pet);
            if (!underFire && !swimming && foeAcross && distance > 8.0 && !nearShore) {
                nav.stopPathfinding();
                return true;
            } else if (underFire && PvpTactics.isFullyConcealed(from.getWorld(), foe.getEyeLocation(), from)) {
                nav.stopPathfinding();
                return true;
            }

            double bestCost = Double.POSITIVE_INFINITY;
            Location best = null;
            int side = (pet.wolf.getEntityId() & 1) == 0 ? 1 : -1;
            double radius = swimming ? 3.0 : (foeAcross ? (underFire ? Math.max(7.0, distance) : 6.0) : 1.35);
            Location center = swimming ? from : foeAt;

            for (int i = 0; i < 12; i++) {
                double angle = bearing + side * ((i + 1) / 2) * (i % 2 == 0 ? -1 : 1) * Math.PI / 6.0;
                double x = Math.floor(center.getX() + Math.cos(angle) * radius) + 0.5;
                double z = Math.floor(center.getZ() + Math.sin(angle) * radius) + 0.5;

                for (int level : LEVELS) {
                    Location spot = new Location(from.getWorld(), x, center.getBlockY() + level, z);
                    if (loaded(spot)
                        && !water(spot)
                        && Landing.platform(spot)
                        && (avoid == null || !(avoid.distanceSquared(spot) < 4.0))
                        && (
                            pet.sitHome == null
                                || spot.getWorld() == pet.sitHome.getWorld()
                                    && !(spot.distanceSquared(pet.sitHome) > Math.pow(PvpManeuvers.limit(pet, foe), 2.0))
                        )
                        && (swimming || !cross(from, spot))) {
                        double cost = from.distanceSquared(spot) + (near(spot) ? (foeAcross ? 55 : 4) : 0) + i * 0.12;
                        if (underFire && i < 6 && PvpTactics.isFullyConcealed(from.getWorld(), foe.getEyeLocation(), spot)) {
                            cost -= 200.0;
                        }

                        if (cost < bestCost && !pet.hazardAt(spot)) {
                            best = spot;
                            bestCost = cost;
                        }
                        break;
                    }
                }
            }

            state.next = now + 8L;
            if (best == null) {
                if (swimming) {
                    return state.hold = false;
                }

                nav.stopPathfinding();
                return true;
            } else if (best.distanceSquared(from) < 0.35) {
                nav.stopPathfinding();
                return true;
            } else if (!pet.app.reservePath()) {
                state.next = now + 2L;
                return true;
            }

            PathResult path = pet.far.insist(pet, nav.findPath(best), best);
            if (path != null
                && path.canReachFinalPoint()
                && path.getFinalPoint() != null
                && best.distanceSquared(path.getFinalPoint()) < 2.25) {
                boolean reachedLand = !swimming;
                boolean safe = true;

                for (Location point : path.getPoints()) {
                    if (!loaded(point) || lava(point)) {
                        safe = false;
                        break;
                    }

                    if (water(point)) {
                        if (reachedLand) {
                            safe = false;
                            break;
                        }
                    } else {
                        reachedLand = true;
                    }
                }

                if (safe && reachedLand && nav.moveTo(path, Pace.WALK)) {
                    return true;
                }
            }

            if (swimming) {
                return state.hold = false;
            }

            nav.stopPathfinding();
            return true;
        } else {
            cache.remove(pet);
            return false;
        }
    }

    static boolean loaded(Location at) {
        World world = at.getWorld();
        return at.getBlockY() > world.getMinHeight()
            && at.getBlockY() + 1 < world.getMaxHeight()
            && world.isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4);
    }

    static boolean type(Location at, Material material) {
        World world = at.getWorld();
        int x = at.getBlockX();
        int y = at.getBlockY();
        int z = at.getBlockZ();
        return loaded(at) && (world.getBlockAt(x, y, z).getType() == material || world.getBlockAt(x, y - 1, z).getType() == material);
    }

    static boolean waterBlock(Block block) {
        return switch (block.getType()) {
            case WATER, BUBBLE_COLUMN, KELP, KELP_PLANT, SEAGRASS, TALL_SEAGRASS -> true;
            default -> block.getBlockData() instanceof org.bukkit.block.data.Waterlogged w && w.isWaterlogged();
        };
    }

    static boolean water(Location at) {
        if (!loaded(at)) {
            return false;
        }

        World world = at.getWorld();
        int x = at.getBlockX();
        int y = at.getBlockY();
        int z = at.getBlockZ();
        return waterBlock(world.getBlockAt(x, y, z)) || Traversal.wetBelow(world.getBlockAt(x, y - 1, z), at);
    }

    static boolean lava(Location at) {
        return type(at, Material.LAVA);
    }

    /** Water beside this place that a fight has to mind. A puddle is only slow ground, see {@link Puddle#ground}. */
    static boolean near(Companion c, Location at) {
        return !c.wades() && near(at);
    }

    static boolean near(Location at) {
        for (int side = 0; side < 4; side++) {
            if (Traversal.openWater(
                new Location(
                    at.getWorld(), at.getX() + (side == 0 ? 1 : (side == 1 ? -1 : 0)), at.getY(), at.getZ() + (side == 2 ? 1 : (side == 3 ? -1 : 0))
                )
            )) {
                return true;
            }
        }

        return false;
    }

    static boolean cross(Location from, Location to) {
        int steps = (int)Math.ceil(Math.sqrt(from.distanceSquared(to)) * 1.4);

        for (int i = 1; i < steps; i++) {
            double t = (double)i / steps;
            if (water(
                new Location(
                    from.getWorld(),
                    from.getX() + (to.getX() - from.getX()) * t,
                    from.getY() + (to.getY() - from.getY()) * t,
                    from.getZ() + (to.getZ() - from.getZ()) * t
                )
            )) {
                return true;
            }
        }

        return false;
    }
}
