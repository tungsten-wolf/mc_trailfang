package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.SpectralArrow;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.PlayerLeashEntityEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.projectiles.ProjectileSource;

final class RangedThreat implements Listener {
    static final Set<UUID> shots = new RecentShots();
    static final Map<Companion, RangedThreat> states = new WeakHashMap<>();
    long next;
    UUID id;
    boolean active;
    boolean bridge;
    int start;

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void launch(ProjectileLaunchEvent event) {
        if ((event.getEntity() instanceof Arrow || event.getEntity() instanceof SpectralArrow) && event.getEntity().getShooter() instanceof Player player) {
            shots.add(player.getUniqueId());
        }
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) {
        shots.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void death(PlayerDeathEvent event) {
        shots.remove(event.getEntity().getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void lead(PlayerLeashEntityEvent event) {
        if (event.getEntity() instanceof Wolf wolf) {
            if (wolf.isTamed() && !event.getPlayer().getUniqueId().equals(wolf.getOwnerUniqueId())) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void dismount(EntityDamageEvent event) {
        if (event.getFinalDamage() > 0.0 && event.getEntity() instanceof Wolf wolf) {
            if (wolf.isTamed() && wolf.isInsideVehicle()) {
                wolf.leaveVehicle();
            }
        }
    }

    static int range(Entity target) {
        return PursuitPolicy.base(target);
    }

    static double radius(Entity target) {
        int range = range(target);
        return range * range;
    }

    static double distance(Player target) {
        return range(target);
    }

    static Player sentry(Companion pet, Location from) {
        return PursuitPolicy.sentry(pet, from);
    }

    static boolean hit(Companion pet, UUID attackerId, long now, double damage) {
        if (!(damage > 0.0)) {
            return false;
        }

        pet.suspect(attackerId, damage);
        return pet.grudge.foes.contains(attackerId);
    }

    static UUID dummy(UUID ownerId, Entity victim) {
        return victim instanceof Player ? null : ownerId;
    }

    static boolean ranged(Player player) {
        return shots.contains(player.getUniqueId()) || PvpTactics.holdingRanged(player);
    }

    static boolean weave(Player foe, double distanceSquared) {
        return distanceSquared <= PvpManeuvers.threshold(foe) || PvpTactics.holdingRanged(foe);
    }

    static boolean cover(Companion pet, Player foe, Location from, Pathfinder nav, long now, Location avoid) {
        return cover(pet, foe, from, nav, now, avoid, false, 4);
    }

    static boolean cover(Companion pet, Player foe, Location from, Pathfinder nav, long now, Location avoid, boolean bridge) {
        return cover(pet, foe, from, nav, now, avoid, bridge, 4);
    }

    /** {@code rings} of two blocks each around the wolf are searched. */
    static boolean cover(Companion pet, Player foe, Location from, Pathfinder nav, long now, Location avoid, boolean bridge, int rings) {
        Location foeAt = foe.getLocation();
        if ((bridge || foe.isInWater() || ShoreApproach.water(foeAt))
            && PursuitPolicy.ranged(foe, pet)
            && !(from.distanceSquared(foeAt) <= 4.0)
            && !pet.wolf.isInLava()
            && !pet.hazardAt(from)) {
            RangedThreat state = states.computeIfAbsent(pet, key -> new RangedThreat());
            if (now < state.next && bridge == state.bridge && foe.getUniqueId().equals(state.id)) {
                return state.active;
            }

            state.id = foe.getUniqueId();
            state.bridge = bridge;
            state.next = now + 8L;
            boolean wet = pet.wolf.isInWater() || ShoreApproach.water(from);
            Location eye = foe.getEyeLocation();
            World world = from.getWorld();
            if (!wet && PvpTactics.isFullyConcealed(world, eye, from)) {
                nav.stopPathfinding();
                return state.active = true;
            }

            if (state.active) {
                nav.stopPathfinding();
            }

            state.active = false;
            int tried = 0;
            int start = state.start;

            for (int i = 0; i < 12 * rings; i++) {
                double angle = (i + start) * Math.PI / 6.0;
                double radius = 2 + 2 * (i / 12);
                Location spot = new Location(
                    world,
                    Math.floor(from.getX() + radius * Math.cos(angle)) + 0.5,
                    from.getBlockY(),
                    Math.floor(from.getZ() + radius * Math.sin(angle)) + 0.5
                );

                for (int level : ShoreApproach.LEVELS) {
                    spot.setY(from.getBlockY() + level);
                    if (ShoreApproach.loaded(spot)
                        && !ShoreApproach.water(spot)
                        && Landing.platform(spot)
                        && !PvpManeuvers.within(spot, avoid, 4.0)
                        && !(spot.distanceSquared(foeAt) <= 4.0)
                        && (pet.sitHome == null || PvpManeuvers.within(spot, pet.sitHome, Math.pow(PvpManeuvers.limit(pet, foe), 2.0)))) {
                        if (PvpTactics.isFullyConcealed(world, eye, spot) && !pet.hazardAt(spot)) {
                            if (!pet.app.reservePath()) {
                                state.next = now + 2L;
                                return false;
                            }

                            PathResult path = nav.findPath(spot);
                            if (path != null
                                && path.canReachFinalPoint()
                                && PvpManeuvers.within(path.getFinalPoint(), spot, 1.0)
                                && PvpTactics.isFullyConcealed(world, eye, path.getFinalPoint())) {
                                boolean reachedLand = !wet;
                                boolean safe = true;

                                for (Location point : path.getPoints()) {
                                    if (!ShoreApproach.loaded(point)
                                        || ShoreApproach.lava(point)
                                        || pet.hazardAt(point)
                                        || bridge && (!Stride.inside(pet, foe, point) || GuardDuty.webbed(point,pet.wolf.getWidth()*.5)
                                        || NarrowLane.fragile(point) || Landing.touchesSculk(point))
                                    || reachedLand && ShoreApproach.water(point)) {
                                        safe = false;
                                        break;
                                    }

                                    if (!ShoreApproach.water(point)) {
                                        reachedLand = true;
                                    }
                                }

                                if (safe && reachedLand && nav.moveTo(path, Pace.WALK)) {
                                    return state.active = true;
                                }
                            }

                            state.start = (start + i + 1) % 12;
                            if (++tried >= 2) {
                                state.next = now + 3L;
                                return false;
                            }
                        }
                        break;
                    }
                }
            }

            state.next = now + 16L;
            return false;
        }

        RangedThreat previous = states.remove(pet);
        if (previous != null && previous.active) {
            nav.stopPathfinding();
        }

        return false;
    }
}
