package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import java.util.List;
import java.util.WeakHashMap;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.entity.EntityTeleportEvent;
import org.bukkit.util.Vector;

final class Step {
    static final WeakHashMap<Companion, Step> states = new WeakHashMap<>();
    int stall;
    long last = -100L;
    long next;
    long assist;
    long until;
    boolean pressed;
    final Takeoff takeoff = new Takeoff();
    double x;
    double z;
    int bx;
    int by;
    int bz;

    static boolean guard(Companion pet) {
        return pet.sitHome != null || pet.returningHome || pet.wolf.isSitting();
    }

    static boolean nearOwner(Companion pet, Location at) {
        Player owner = Bukkit.getPlayer(pet.ownerId);
        return owner != null && PvpManeuvers.within(at, owner.getLocation(), 64.0);
    }

    static void prevent(TrailFang app, EntityTeleportEvent event) {
        if (event.getEntity() instanceof Wolf wolf) {
            Companion pet = app.pet(wolf);
            if (pet != null && !pet.refuging && guard(pet) && event.getTo() != null
                    && nearOwner(pet, event.getTo()) && !pet.callingSeat(event.getTo())) {
                event.setCancelled(true);
            }
        }
    }

    static void preserve(Companion pet) {
        Location here = pet.wolf.getLocation();
        if (pet.sitHome != null && pet.sitHome.getWorld() != here.getWorld()) {
            pet.setSitHome(here);
        }
    }

    static boolean rescue(Companion pet) {
        Location home = pet.sitHome;
        if (home != null
            && !pet.transferring
            && !pet.emergencyRescue
            && pet.wolf.isValid()
            && !pet.wolf.isDead()
            && home.getWorld() == pet.wolf.getLocation().getWorld()
            && ShoreApproach.loaded(home)
            && !nearOwner(pet, home)
            && Landing.platform(home)
            && !pet.hazardAt(home)) {
            pet.emergencyRescue = true;

            try {
                return Landing.transfer(pet.wolf, home, false);
            } finally {
                pet.emergencyRescue = false;
            }
        } else {
            return false;
        }
    }

    static boolean clear(World world, int x, int y, int z) {
        if (world.isChunkLoaded(x >> 4, z >> 4) && y > world.getMinHeight() && y + 2 < world.getMaxHeight()) {
            for (int up = 1; up <= 2; up++) {
                Block block = world.getBlockAt(x, y + up, z);
                if (!block.isPassable() || block.isLiquid() || Heat.burns(block.getType())) {
                    return false;
                }
            }

            return true;
        }

        return false;
    }

    static double horizontal(Location from, Location to) {
        if (to != null && from.getWorld() == to.getWorld()) {
            double dx = from.getX() - to.getX();
            double dz = from.getZ() - to.getZ();
            return dx * dx + dz * dz;
        }

        return 0.0;
    }

    static Location aim(Companion pet, Location from) {
        PathResult path = pet.wolf.getPathfinder().getCurrentPath();
        if (path != null) {
            Location next = PathNodes.next(pet, path);
            if (horizontal(from, next) > 0.04) {
                if (next.getY() <= from.getY() + 0.1 && horizontal(from, next) < 2.25) {
                    List<Location> points = PathNodes.steps(pet, path);
                    int afterIndex = path.getNextPointIndex() + 1;
                    if (afterIndex > 0 && afterIndex < points.size()) {
                        Location after = points.get(afterIndex);
                        if (horizontal(from, after) > 0.04 && after.getY() - from.getY() > 0.65 && after.getY() - from.getY() <= 1.1) {
                            double dot = (next.getX() - from.getX()) * (after.getX() - from.getX())
                                + (next.getZ() - from.getZ()) * (after.getZ() - from.getZ());
                            if (dot > (Takeoff.applies(pet) ? 0.6 : 0.94) * Math.sqrt(horizontal(from, next) * horizontal(from, after))) {
                                return after;
                            }
                        }
                    }
                }

                return next;
            }

            List<Location> remaining = PathNodes.steps(pet, path);
            int first = Math.max(0, path.getNextPointIndex());

            for (int i = first; i < remaining.size() && i < first + 3; i++) {
                if (horizontal(from, remaining.get(i)) > 0.04) {
                    return remaining.get(i);
                }
            }
        }

        if (pet.escape != null) {
            return pet.escape;
        } else if (pet.kite != null) {
            return pet.kite;
        } else if (pet.wolf.getTarget() != null) {
            return null;
        } else if (pet.sitHome != null) {
            // When the last swimmer is crowded onto a ramp the next
            // step may not be known yet. A jump without a path keeps
            // restarting from the same place and delays the first walk.
            if (pet.rest != null && pet.rest.exit.landedNearPost(pet.app.time)) return null;
            return pet.app.time >= pet.sitAlertUntil ? pet.sitHome : null;
        }

        if (pet.goal != null && pet.goal.route.active()) return pet.goal.route.stepAim(pet.app.time);
        // A visible owner can be five to eight blocks away without
        // issuing any move order. Jumping towards them while at rest
        // repeats forever on a slope and never provides forward input.
        if (pet.goal == null || !pet.goal.followingOwner()) return null;
        // No next path node. Only help a wolf already moving toward
        // its owner. A blocked wolf has to try a different route first.
        Player owner = pet.owner();
        if (owner == null) return null;
        Location dest = owner.getLocation();
        return from.distanceSquared(dest) > 25.0 && approaching(from, dest, pet.wolf.getVelocity()) ? dest : null;
    }

    static boolean approaching(Location at, Location end, Vector v) {
        double dx = end.getX() - at.getX(), dz = end.getZ() - at.getZ();
        return v.getX() * dx + v.getZ() * dz > .025 * Math.hypot(dx, dz);
    }

    static void hop(Companion pet) {
        Wolf wolf = pet.wolf;
        Step state = states.get(pet);
        if (state != null && state.pressed) {
            wolf.setJumping(false);
            state.pressed = false;
        }

        if (wolf.isInLava()) {
            wolf.setJumping(true);
        } else if (pet.free() && !pet.motion.airborne() && wolf.isOnGround() && !wolf.isInWater()) {
            // A half-step in the current sweep may be part of a full-height stair. Its highest
            // bounding box must not trigger an extra jump as the front paws reach the low tread.
            if (pet.goal!=null && pet.goal.surface.steering(pet.app.time) || pet.rest != null && pet.rest.spot != null && Decision.resting(pet)) {
                pet.motion.applyStepModifier(false);
                return;
            }
            Location from = wolf.getLocation();
            if (pet.goal != null && pet.app.cfg.enhancedFollowPathfinding
                    && !pet.inCombat() && !pet.retreating && wolf.getTarget() == null
                    && (pet.goal.followingOwner() ? EdgeStop.perched(pet, from) : EdgeStop.steady(pet, from))) {
                pet.motion.applyStepModifier(false);
                return;
            }
            Location target = aim(pet, from);
            double distance = Math.sqrt(horizontal(from, target));
            if (distance < 0.15) {
                pet.motion.applyStepModifier(false);
            } else {
                double dirX = (target.getX() - from.getX()) / distance;
                double dirZ = (target.getZ() - from.getZ()) / distance;
                int y = from.getBlockY();
                World world = from.getWorld();
                Vector velocity = wolf.getVelocity();
                double speed = Math.hypot(velocity.getX(), velocity.getZ());
                double forward = velocity.getX() * dirX + velocity.getZ() * dirZ;
                if (!(forward < -0.025) && (!(speed > 0.08) || !(forward < speed * (Takeoff.applies(pet) ? 0.5 : 0.72))) && !(Math.abs(velocity.getY()) > 0.16)) {
                    double half = Math.min(0.45, wolf.getWidth() * 0.5);
                    boolean striding = Takeoff.applies(pet);
                    double run = Takeoff.run(wolf, forward);
                    double lookAhead = striding
                        ? half * (Math.abs(dirX) + Math.abs(dirZ)) + Math.max(0.46, Takeoff.lead(run))
                        : Math.min(1.45, half + Math.max(0.46, forward * 3.6));
                    lookAhead = Math.min(lookAhead, distance + 0.06);
                    boolean blocked = false;
                    int lastX = from.getBlockX();
                    int lastZ = from.getBlockZ();

                    for (int i = 1; i <= 5; i++) {
                        double along = lookAhead * i / 5.0;
                        int blockX = (int)Math.floor(from.getX() + dirX * along);
                        int blockZ = (int)Math.floor(from.getZ() + dirZ * along);
                        if (blockX != lastX || blockZ != lastZ) {
                            lastX = blockX;
                            lastZ = blockZ;
                            if (striding && Takeoff.partial(pet, from, blockX, blockZ, dirX, dirZ, run)) return;
                            if (!clear(world, blockX, y, blockZ)) {
                                blocked = true;
                                break;
                            }

                            Block block = world.getBlockAt(blockX, y, blockZ);
                            if (block.getType() == Material.WATER || block.getType() == Material.LAVA) {
                                blocked = true;
                                break;
                            }

                            if (!block.isPassable()) {
                                blocked = true;
                                if (attempt(pet, from, target, dirX, dirZ, blockX, blockZ, half)) {
                                    Step made = states.get(pet);
                                    if (striding && made != null && made.pressed) {
                                        made.takeoff.ready(pet, blockX, y, blockZ, dirX, dirZ, run);
                                    }
                                    return;
                                }
                                break;
                            }
                        }
                    }

                    if (!blocked && speed < 0.055) {
                        for (int side = -1; side <= 1; side += 2) {
                            double probe = Math.min(0.72, distance + 0.06);
                            double offset = side * half * 0.9;
                            int sideX = (int)Math.floor(from.getX() + dirX * probe - offset * dirZ);
                            int sideZ = (int)Math.floor(from.getZ() + dirZ * probe + offset * dirX);
                            if (!((sideX - from.getBlockX()) * dirX + (sideZ - from.getBlockZ()) * dirZ < 0.5)
                                && attempt(pet, from, target, dirX, dirZ, sideX, sideZ, half)) {
                                return;
                            }
                        }
                    }

                    pet.motion.applyStepModifier(false);
                } else {
                    pet.motion.applyStepModifier(false);
                }
            }
        } else {
            if (state != null) {
                state.takeoff.carry(pet);
            }
            pet.motion.applyStepModifier(false);
        }
    }

    static boolean attempt(Companion pet, Location from, Location target, double dirX, double dirZ, int blockX, int blockZ, double half) {
        World world = from.getWorld();
        int y = from.getBlockY();
        Wolf wolf = pet.wolf;
        if (clear(world, blockX, y, blockZ)
            && clear(world, from.getBlockX(), y, from.getBlockZ())
            && clear(world, blockX, y, from.getBlockZ())
            && clear(world, from.getBlockX(), y, blockZ)) {
            Location top = new Location(world, blockX + 0.5, y + 1, blockZ + 0.5);
            if (LowStep.platform(top, pet, from, target) && !pet.hazardAt(top)
                    && !Heat.entering(from, top, half + .035)) {
                double rise = world.getBlockAt(blockX, y, blockZ).getBoundingBox().getMaxY() - from.getY();
                if (!(rise <= 0.6) && !(rise > 1.01)) {
                    double gap = Math.hypot(
                        Math.max(0.0, Math.abs(top.getX() - from.getX()) - 0.5), Math.max(0.0, Math.abs(top.getZ() - from.getZ()) - 0.5)
                    );
                    if (gap > half + 0.46 && target.getY() < from.getY() + 0.65) {
                        return false;
                    }

                    Step state = states.computeIfAbsent(pet, key -> new Step());
                    long now = pet.app.time;
                    boolean sameBlock = now == state.last + 1L && state.bx == blockX && state.by == y && state.bz == blockZ;
                    boolean stuck = sameBlock && gap <= half + 0.22 && Math.hypot(from.getX() - state.x, from.getZ() - state.z) < 0.025;
                    state.stall = stuck ? state.stall + 1 : 0;
                    if (!sameBlock || !stuck) {
                        state.until = 0L;
                    }

                    state.last = now;
                    state.x = from.getX();
                    state.z = from.getZ();
                    state.bx = blockX;
                    state.by = y;
                    state.bz = blockZ;
                    if (state.stall >= Ledge.delay(5, pet, from, blockX, blockZ) && now >= state.assist) {
                        state.until = now + 3L;
                        state.assist = now + 16L;
                    }

                    pet.motion.applyStepModifier(now < state.until);
                    if (now >= state.next && now >= state.until) {
                        WolfGear.jump(wolf, true, pet);
                        state.pressed = true;
                        state.next = now + 10L;
                    }

                    return true;
                }

                return false;
            } else {
                return false;
            }
        } else {
            return false;
        }
    }
}
