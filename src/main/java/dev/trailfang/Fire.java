package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import com.destroystokyo.paper.entity.ai.GoalKey;
import com.destroystokyo.paper.entity.ai.GoalType;
import com.destroystokyo.paper.entity.ai.MobGoals;
import java.util.EnumSet;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Wolf;

final class Fire extends WolfGoal {
    final Companion c;
    final Wolf w;
    final GoalKey<Wolf> key;
    WolfGoal fallback;
    long next;
    long deadline;
    long observed = -100L;
    Location spot;
    boolean seeking;
    int attempts;

    Fire(Companion pet) {
        super(pet);
        this.c = pet;
        this.w = this.c.wolf;
        this.key = GoalKey.of(Wolf.class, new NamespacedKey(this.c.app, "cool_down"));
    }

    static void install(MobGoals goals, Companion pet) {
        SentryEscape.install(goals, pet);
        pet.fireResponse = new Fire(pet);
        goals.addGoal(pet.wolf, -1, pet.fireResponse);
    }

    static void remove(MobGoals goals, Companion pet) {
        SentryEscape.remove(goals, pet);
        if (pet.fireResponse != null) {
            goals.removeGoal(pet.wolf, pet.fireResponse);
            pet.fireResponse = null;
        }
    }

    @Override
    public GoalKey<Wolf> getKey() {
        return this.key;
    }

    @Override
    public EnumSet<GoalType> getTypes() {
        return EnumSet.of(GoalType.MOVE, GoalType.LOOK, GoalType.JUMP);
    }

    void observe() {
        int fireTicks = this.w.getFireTicks();
        if (Pack.burning(this)) {
            this.observed = this.c.app.time;
        }

        if (fireTicks <= 0 || this.w.isInWater()) {
            this.observed = -100L;
        }
    }

    @Override
    boolean canStart() {
        return this.w.getFireTicks() > 0 && !this.w.isInWater() && !this.w.isInLava() && this.c.free();
    }

    @Override
    boolean canContinue() {
        return this.canStart();
    }

    @Override
    void begin() {
        this.next = 0L;
        this.attempts = 0;
        this.w.getPathfinder().stopPathfinding();
    }

    void endFallback() {
        if (this.fallback != null) {
            this.fallback.stop();
            this.fallback = null;
        }
    }

    @Override
    void end() {
        this.endFallback();
        if (this.seeking) {
            this.w.getPathfinder().stopPathfinding();
        }

        this.spot = null;
        this.seeking = false;
        this.next = 0L;
    }

    static boolean shallow(Location at) {
        if (!ShoreApproach.loaded(at)) {
            return false;
        }

        World world = at.getWorld();
        int x = at.getBlockX();
        int y = at.getBlockY();
        int z = at.getBlockZ();
        if (world.getBlockAt(x, y, z).getType() != Material.WATER) {
            return false;
        }

        Block below = world.getBlockAt(x, y - 1, z);
        Block above = world.getBlockAt(x, y + 1, z);
        Material ground = below.getType();
        return !below.isPassable()
            && ground != Material.WATER
            && ground != Material.LAVA
            && ground != Material.MAGMA_BLOCK
            && ground != Material.CACTUS
            && ground != Material.CAMPFIRE
            && ground != Material.SOUL_CAMPFIRE
            && above.isPassable()
            && above.getType() == Material.AIR;
    }

    boolean plan(Pathfinder nav, long now) {
        Location here = this.w.getLocation();
        World world = here.getWorld();
        Location best = null;
        double bestCost = 200.0;
        int skip = this.attempts % 3;

        for (int ring = 0; ring <= 8; ring++) {
            if (bestCost < 0.0) {
                break;
            }

            for (int dx = -ring; dx <= ring; dx++) {
                for (int dz = -ring; dz <= ring; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) == ring) {
                        int x = here.getBlockX() + dx;
                        int z = here.getBlockZ() + dz;
                        if (world.isChunkLoaded(x >> 4, z >> 4)) {
                            for (int level : ShoreApproach.LEVELS) {
                                int y = here.getBlockY() + level;
                                if (y > world.getMinHeight()
                                    && y + 1 < world.getMaxHeight()
                                    && world.getBlockAt(x, y, z).getType() == Material.WATER) {
                                    Location spot = new Location(world, x + 0.5, y, z + 0.5);
                                    double distanceSquared = spot.distanceSquared(here);
                                    if (!(Pack.waterCost(spot, here, this) >= bestCost)
                                        && !(distanceSquared > 64.0)
                                        && shallow(spot)
                                        && !this.c.hazardAt(spot)
                                        && (this.c.sitHome == null || PvpManeuvers.within(this.c.sitHome, spot, 10000.0))) {
                                        if (skip > 0) {
                                            skip--;
                                        } else {
                                            bestCost = Pack.waterCost(spot, here, this);
                                            best = spot;
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        this.next = now + 8L;
        if (best == null) {
            this.attempts = 0;
            return false;
        } else if (!this.c.app.reservePath()) {
            this.next = now + 3L;
            return false;
        }

        PathResult path = nav.findPath(best);
        this.attempts++;
        if (path != null && path.canReachFinalPoint() && PvpManeuvers.within(path.getFinalPoint(), best, 1.0) && shallow(path.getFinalPoint())) {
            for (Location point : path.getPoints()) {
                if (!ShoreApproach.loaded(point) || ShoreApproach.lava(point) || !PvpManeuvers.within(point, here, 144.0)) {
                    return false;
                }

                if (point.distanceSquared(here) > 1.0 && this.c.hazardAt(point)) {
                    return false;
                }

                if (ShoreApproach.water(point) && !shallow(point)) {
                    return false;
                }
            }

            this.endFallback();
            if (!nav.moveTo(path, Pace.WALK)) {
                return false;
            }

            this.spot = best;
            this.deadline = now + 30L;
            this.seeking = true;
            return true;
        }

        return false;
    }

    @Override
    void run() {
        long now = this.c.app.time;
        Pathfinder nav = this.w.getPathfinder();
        if (this.seeking) {
            if (now < this.deadline
                && PvpManeuvers.within(this.spot, this.w.getLocation(), 100.0)
                && shallow(this.spot)
                && !this.c.hazardAt(this.spot)
                && nav.getCurrentPath() != null) {
                return;
            }

            nav.stopPathfinding();
            this.seeking = false;
            this.next = now;
        }

        int fireTicks = this.w.getFireTicks();
        if (fireTicks > 0 && !this.w.isInWater()) {
            if (!Pack.burning(this) && now - this.observed > 4L || now < this.next || !this.plan(nav, now)) {
                WolfGoal wanted = this.c.pvpGoal.shouldActivate() ? this.c.pvpGoal : (this.c.goal.shouldActivate() ? this.c.goal : null);
                if (wanted != this.fallback) {
                    this.endFallback();
                    this.fallback = wanted;
                    if (wanted != null) {
                        wanted.start();
                    }
                }

                if (wanted != null) {
                    wanted.tick();
                } else {
                    nav.stopPathfinding();
                }
            }
        }
    }
}
