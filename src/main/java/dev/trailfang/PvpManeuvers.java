package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;

final class PvpManeuvers {
    static final double[] BACK = new double[]{0.0, 0.25, -0.25, 0.5, -0.5, 0.8};
    static final double[] ARC = new double[]{0.56, 0.38, 0.72, -0.52, -0.33, 0.0};
    static final Map<Player, PvpManeuvers> groups = new WeakHashMap<>();
    static final Map<Companion, PvpManeuvers> wolves = new WeakHashMap<>();
    UUID focus;
    boolean ringHold;
    boolean blocking;
    Location aimStart;
    long aimSince;
    long lastAim;
    long aimPaused;
    final ArrayList<UUID> ring = new ArrayList<>();
    long checked = Long.MIN_VALUE;
    long nextMove;
    long restUntil;
    int retry;
    boolean outside;
    boolean returning;
    boolean nearWaterLimit;
    Location home;
    long retryTeleport;
    Player retaliating;
    UUID shieldCandidate;
    long shieldChoiceSince;
    long shieldRelaxUntil;

    static PvpManeuvers state(Companion pet) {
        return wolves.computeIfAbsent(pet, key -> new PvpManeuvers());
    }

    static boolean dodge(boolean aimed, Companion pet, Location here, long now) {
        PvpManeuvers state = state(pet);
        if (!aimed) {
            state.aimStart = null;
            return false;
        } else if (pet.wolf.isInLava() || ShoreApproach.lava(here)) {
            return true;
        } else if (now < state.aimPaused) {
            return false;
        }

        if (state.aimStart == null || now - state.lastAim > 2L || !within(state.aimStart, here, 0.16)) {
            state.aimStart = here;
            state.aimSince = now;
        }

        state.lastAim = now;
        if (now - state.aimSince < 8L) {
            return true;
        }

        state.aimStart = null;
        state.aimPaused = now + 5L;
        return false;
    }

    static boolean damageAllowed(boolean allowed, Companion pet, LivingEntity victim) {
        return allowed && (!(victim instanceof Player) || attack(pet, victim));
    }

    static boolean observeFire(Companion pet) {
        return PursuitPolicy.observe(pet);
    }

    static void respond(Companion pet, Entity destination) {
        long now = pet.app.time;
        if (destination != null && now >= pet.nextAttack && pet.free() && pet.canFight() && pet.escape == null && !pet.grudge.foes.isEmpty()) {
            boolean sentry = pet.sitHome != null;
            if (sentry ? destination == pet.wolf : destination instanceof Player && destination == pet.owner()) {
                PvpManeuvers state = state(pet);
                if (state.restUntil <= now && state.retaliating == null) {
                    Location here = pet.wolf.getLocation();
                    Player foe = pet.findSentryFoe(here, 2.5);
                    if (foe != null && pet.wolf.hasLineOfSight(foe)) {
                        if (Tactics.touches(pet.wolf, foe)) {
                            UUID previousFocus = pet.focus;
                            long previousFocusUntil = pet.focusUntil;
                            state.retaliating = foe;
                            pet.focus = foe.getUniqueId();
                            pet.focusUntil = now + 1L;

                            try {
                                if (pet.app.combat.eligible(pet, pet.owner(), foe)) {
                                    pet.nextAttack = now + Math.max(1, pet.app.cfg.attackTicks);
                                    pet.app.combat.strike(pet, foe);
                                    return;
                                }
                            } finally {
                                state.retaliating = null;
                                pet.focus = previousFocus;
                                pet.focusUntil = previousFocusUntil;
                            }
                        }
                    }
                }
            }
        }
    }

    static double reach(Player player) {
        AttributeInstance range = player.getAttribute(Attribute.ENTITY_INTERACTION_RANGE);
        double value = range == null ? 3.0 : range.getValue();
        return Double.isFinite(value) && value >= 0.0 ? value : 3.0;
    }

    static double threshold(Player player) {
        double reach = reach(player) + 0.5;
        return reach * reach;
    }

    static boolean shield(boolean blocking, Player foe, double d2) {
        return d2 > threshold(foe) && blocking;
    }

    static boolean within(Location a, Location b, double maxSquared) {
        return a != null && b != null && a.getWorld() == b.getWorld() && a.distanceSquared(b) <= maxSquared;
    }

    static int limit(Companion pet, LivingEntity target) {
        return PursuitPolicy.limit(pet, target);
    }

    static int allowedRange(int range, LivingEntity target, Companion pet) {
        return PursuitPolicy.allowed(range, target, pet);
    }

    static Player sentry(Companion pet, Location from) {
        return PursuitPolicy.sentry(pet, from);
    }

    static int calm(int ticks, Companion pet) {
        if (ticks > 0 && pet.fireResponse != null && pet.fireResponse.seeking && !pet.wolf.isInLava() && pet.wolf.getHealth() > pet.maxHP() * 0.4) {
            return 0;
        }

        return ticks > 0
                && (ticks <= 80 || pet.wolf.getTarget() instanceof Player)
                && pet.wolf.getHealth() > pet.maxHP() * 0.4
                && !pet.wolf.isInLava()
                && !pet.hazardAt(pet.wolf.getLocation())
            ? 0
            : ticks;
    }

    static void knocked(Companion pet, long now) {
        PvpManeuvers state = state(pet);
        state.restUntil = now + 40L;
        state.nextMove = 0L;
        pet.pvpRecoverStage = 0;
        pet.pvpRecoverUntil = 0L;
        if (pet.wolf.getTarget() instanceof Player foe) {
            PvpManeuvers group = groups.get(foe);
            if (group != null) {
                group.checked = Long.MIN_VALUE;
            }
        }
    }

    void select(Companion pet, Player foe, long now) {
        if (this.checked != now || this.blocking != foe.isBlocking()) {
            this.checked = now;
            this.blocking = foe.isBlocking();
            this.ring.clear();
            if (this.blocking) {
                for (Companion other : pet.app.pets.values()) {
                    Wolf wolf = other.wolf;
                    if (wolf.getTarget() == foe
                        && wolf.isValid()
                        && !wolf.isDead()
                        && other.canFight()
                        && state(other).restUntil <= now
                        && within(wolf.getLocation(), foe.getLocation(), 64.0)
                        && (other.fireResponse == null || !other.fireResponse.seeking)
                        && other.app.combat.eligible(other, other.owner(), foe)) {
                        this.ring.add(wolf.getUniqueId());
                    }
                }

                Collections.sort(this.ring);
            }
        }
    }

    static boolean attack(Companion pet, LivingEntity victim) {
        return !(victim instanceof Player) || state(pet).restUntil <= pet.app.time;
    }

    static boolean waitShield(boolean waiting, Companion pet, LivingEntity victim) {
        if (!waiting && victim instanceof Player foe && foe.isBlocking()) {
            long now = pet.app.time;
            PvpManeuvers group = groups.computeIfAbsent(foe, key -> new PvpManeuvers());
            if (now < group.shieldRelaxUntil) {
                return false;
            }

            Location foeAt = foe.getLocation();
            Companion breaker = null;
            long earliest = Long.MAX_VALUE;

            for (Companion other : pet.app.pets.values()) {
                Wolf wolf = other.wolf;
                if (wolf.getTarget() == foe
                    && other.nextAttack <= now
                    && other.free()
                    && other.canFight()
                    && state(other).restUntil <= now
                    && (other.fireResponse == null || !other.fireResponse.seeking)
                    && other.nextAttack <= earliest
                    && (other.nextAttack != earliest || breaker == null || wolf.getEntityId() < breaker.wolf.getEntityId())) {
                    if (Tactics.touches(wolf, foe)
                        && wolf.hasLineOfSight(foe)
                        && other.app.combat.eligible(other, other.owner(), foe)) {
                        earliest = other.nextAttack;
                        breaker = other;
                    }
                }
            }

            if (breaker == null) {
                return false;
            }

            UUID breakerId = breaker.wolf.getUniqueId();
            if (!breakerId.equals(group.shieldCandidate)) {
                group.shieldCandidate = breakerId;
                group.shieldChoiceSince = now;
            }

            if (now - group.shieldChoiceSince >= 3L) {
                group.shieldCandidate = null;
                group.shieldRelaxUntil = now + 3L;
                return false;
            }

            return breaker != pet;
        }

        return waiting;
    }

    static boolean dry(PathResult path) {
        return dry(path, null);
    }

    /** No water on the way, except a puddle for a wolf that fights in one. */
    static boolean dry(PathResult path, Companion pet) {
        if (path == null) {
            return false;
        }

        for (Location point : path.getPoints()) {
            if (!ShoreApproach.loaded(point) || ShoreApproach.water(point) && !(pet != null && pet.wades() && Puddle.at(pet, point)) || ShoreApproach.lava(point)) {
                return false;
            }
        }

        return true;
    }

    static boolean escapePath(PathResult path) {
        if (path == null) {
            return false;
        }

        boolean reachedLand = false;

        for (Location point : path.getPoints()) {
            if (!ShoreApproach.loaded(point) || ShoreApproach.water(point)) {
                return false;
            }

            if (ShoreApproach.lava(point)) {
                if (reachedLand) {
                    return false;
                }
            } else {
                reachedLand = true;
            }
        }

        return reachedLand;
    }

    static boolean move(Pathfinder nav, PathResult path, double speed, Companion pet) {
        if (!pet.wolf.isInWater() && pet.wolf.getTarget() instanceof Player foe) {
            if (within(pet.wolf.getLocation(), foe.getLocation(), 225.0) && (pet.wolf.isInLava() ? !escapePath(path) : !dry(path, pet))) {
                return false;
            }
        }

        return nav.moveTo(path, Math.min(Pace.WALK, speed));
    }

    static boolean encircle(Companion pet, Player foe, Location from, Pathfinder nav, long now, Location avoid) {
        PvpManeuvers group = groups.computeIfAbsent(foe, key -> new PvpManeuvers());
        PvpManeuvers state = state(pet);
        group.select(pet, foe, now);
        int slot = group.ring.indexOf(pet.wolf.getUniqueId());
        int size = group.ring.size();
        if (slot < 0) {
            return false;
        }

        Location foeAt = foe.getLocation();
        double angle = (Math.PI * 2) * slot / size - (Math.PI / 2);
        double radius = size < 2 ? 0.8 : Math.max(0.8, 0.34 / Math.sin(Math.PI / size));

        for (int level : ShoreApproach.LEVELS) {
            Location spot = new Location(
                from.getWorld(), foeAt.getX() + radius * Math.cos(angle), foeAt.getBlockY() + level, foeAt.getZ() + radius * Math.sin(angle)
            );
            if (ShoreApproach.loaded(spot)
                && Landing.platform(spot)
                && !ShoreApproach.water(spot)
                && !ShoreApproach.lava(spot)
                && !pet.hazardAt(spot)
                && (avoid == null || !(spot.distanceSquared(avoid) < 4.0))
                && (pet.sitHome == null || within(spot, pet.sitHome, Math.pow(limit(pet, foe), 2.0)))) {
                if (within(from, spot, 0.16)) {
                    nav.stopPathfinding();
                    return true;
                } else if (now < state.nextMove && nav.getCurrentPath() != null) {
                    return true;
                } else if (!pet.app.reservePath()) {
                    return false;
                }

                PathResult path = nav.findPath(spot);
                if (path != null && path.canReachFinalPoint() && dry(path)) {
                    for (Location point : path.getPoints()) {
                        if (pet.hazardAt(point)) {
                            return false;
                        }
                    }

                    state.nextMove = now + 4L;
                    return nav.moveTo(path, Pace.WALK);
                }

                return false;
            }
        }

        return false;
    }

    static boolean supportPath(PathResult path, Location from, Location foeAt, double reach, Companion pet) {
        double startDistance = Math.sqrt(from.distanceSquared(foeAt));
        double outer = Math.min(startDistance, reach + 0.7);
        double inner = startDistance >= reach ? Math.max(reach, outer - 0.65) : Math.max(0.0, outer - 0.65);
        boolean leftStart = false;
        boolean safe = !pet.hazardAt(from);

        for (Location point : path.getPoints()) {
            if (!leftStart && point.distanceSquared(from) <= 0.82) {
                if (point.distanceSquared(foeAt) < inner * inner) {
                    return false;
                }
            } else {
                leftStart = true;
                if (point.distanceSquared(foeAt) + 0.02 < outer * outer) {
                    return false;
                }

                boolean hazard = pet.hazardAt(point);
                if (hazard && safe) {
                    return false;
                }

                if (!hazard) {
                    safe = true;
                }
            }
        }

        Location end = path.getFinalPoint();
        return leftStart && safe && end != null && end.distanceSquared(foeAt) >= (reach + 0.7) * (reach + 0.7);
    }

    static boolean support(Companion pet, Player foe, Location from, Pathfinder nav, long now, Location avoid) {
        PvpManeuvers state = state(pet);
        Location foeAt = foe.getLocation();
        double distanceSquared = from.distanceSquared(foeAt);
        double reach = reach(foe);
        if (distanceSquared <= 225.0 && !state.nearWaterLimit && !pet.wolf.isInWater()) {
            PathResult currentPath = nav.getCurrentPath();
            if (currentPath != null && !dry(currentPath)) {
                nav.stopPathfinding();
            }
        }

        state.nearWaterLimit = distanceSquared <= 225.0;
        boolean resting = state.restUntil > now;
        if (!resting && RangedThreat.cover(pet, foe, from, nav, now, avoid)) {
            return true;
        }

        if (!foe.getUniqueId().equals(state.focus) || state.outside != resting) {
            state.focus = foe.getUniqueId();
            state.nextMove = 0L;
            state.retry = 0;
            state.outside = resting;
            nav.stopPathfinding();
            ShoreApproach.cache.remove(pet);
        }

        boolean wasRing = state.ringHold;
        state.ringHold = false;
        if (!resting && foe.isBlocking() && distanceSquared <= 64.0 && !foe.isInWater() && !pet.wolf.isInWater() && !pet.wolf.isInLava() && !pet.hazardAt(from)) {
            if (!wasRing) {
                state.nextMove = 0L;
            }

            if (encircle(pet, foe, from, nav, now, avoid)) {
                state.ringHold = true;
                ShoreApproach.cache.remove(pet);
                return false;
            }
        }

        if (wasRing) {
            state.nextMove = 0L;
            nav.stopPathfinding();
        }

        if (!resting) {
            if (distanceSquared > 225.0 && !pet.wolf.isInWater() && ShoreApproach.near(from) && (foe.isInWater() || ShoreApproach.cross(from, foeAt))) {
                if (now < state.nextMove) {
                    return true;
                }

                state.nextMove = now + 8L;
                if (!pet.app.reservePath()) {
                    state.nextMove = now + 2L;
                    return true;
                }

                PathResult approach = nav.findPath(foeAt);
                if (approach != null && approach.canReachFinalPoint()) {
                    for (Location point : approach.getPoints()) {
                        if (!ShoreApproach.loaded(point)
                            || ShoreApproach.lava(point)
                            || avoid != null && point.distanceSquared(avoid) < 4.0
                            || pet.hazardAt(point)) {
                            return false;
                        }
                    }

                    return nav.moveTo(approach, Pace.WALK);
                }
            }

            return false;
        } else if (pet.wolf.isInWater()) {
            return ShoreApproach.shore(pet, foe, from, nav, now, avoid);
        }

        if (pet.wolf.getHealth() < pet.maxHP()) {
            pet.bag.eat(now);
        }

        if (now < state.nextMove) {
            return true;
        }

        state.nextMove = now + 5L;
        double distance = Math.sqrt(distanceSquared);
        double bearing = Math.atan2(from.getZ() - foeAt.getZ(), from.getX() - foeAt.getX());
        double side = (pet.wolf.getEntityId() & 1) == 0 ? 1 : -1;
        double radius = reach + (resting ? 3.5 : 2.0) + (pet.wolf.getEntityId() & 3) * 0.25;
        if (resting) {
            radius = Math.max(radius, distance);
        }

        boolean backOff = distance < reach + 1.0 || resting && distance < radius - 0.5;
        if (backOff) {
            nav.stopPathfinding();
        }

        for (int i = 0; i < 6; i++) {
            int slot = (i + state.retry) % 6;
            double angle = bearing + (backOff ? BACK[slot] : ARC[slot]) * side;
            double x = Math.floor(foeAt.getX() + Math.cos(angle) * radius) + 0.5;
            double z = Math.floor(foeAt.getZ() + Math.sin(angle) * radius) + 0.5;

            for (int level : ShoreApproach.LEVELS) {
                Location spot = new Location(from.getWorld(), x, from.getBlockY() + level, z);
                if (ShoreApproach.loaded(spot)
                    && Landing.platform(spot)
                    && !ShoreApproach.water(spot)
                    && !(spot.distanceSquared(foeAt) < (reach + 1.0) * (reach + 1.0))
                    && (avoid == null || !(avoid.distanceSquared(spot) < 4.0))
                    && !pet.hazardAt(spot)
                    && !ShoreApproach.cross(from, spot)) {
                    int limit = limit(pet, foe);
                    if (pet.sitHome == null || limit >= 0 && within(spot, pet.sitHome, limit * limit)) {
                        if (!pet.app.reservePath()) {
                            state.nextMove = now + 1L;
                            return true;
                        }

                        PathResult path = nav.findPath(spot);
                        if (path == null || !path.canReachFinalPoint() || !dry(path)) {
                            state.retry = (slot + 1) % 6;
                            state.nextMove = now + 3L;
                            nav.stopPathfinding();
                            return true;
                        } else if (!supportPath(path, from, foeAt, reach, pet)) {
                            state.retry = (slot + 1) % 6;
                            state.nextMove = now + 3L;
                            nav.stopPathfinding();
                            return true;
                        }

                        state.retry = nav.moveTo(path, Pace.WALK) ? 0 : (slot + 1) % 6;
                        return true;
                    }
                }
            }
        }

        nav.stopPathfinding();
        return true;
    }
}
