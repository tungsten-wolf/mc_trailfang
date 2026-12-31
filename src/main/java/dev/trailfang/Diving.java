package dev.trailfang;

import io.papermc.paper.block.fluid.FluidData;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import org.bukkit.Fluid;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

final class Diving {
    boolean active;
    boolean needsRescue;
    private boolean rising;
    private boolean recovering;
    private long nextDive;
    private long nextPlan;
    private long plannedAt;
    private long progressAt;
    private long riseAt;
    private long holdUntil;
    private double best;
    private Surface.Cell avoid;
    private final ArrayDeque<Surface.Cell> route = new ArrayDeque<>();

    void reset() {
        this.active = this.rising = this.recovering = this.needsRescue = false;
        this.nextDive = this.nextPlan = this.holdUntil = 0L;
        this.route.clear();
        this.avoid = null;
    }

    static boolean unlimited(Wolf wolf) {
        return wolf.canBreatheUnderwater() || wolf.hasPotionEffect(PotionEffectType.WATER_BREATHING);
    }

    /** How long a blow from below counts as an attack that is still going on. */
    private static final int BELOW = 100;
    /** Water over the eyes of an enemy whom a wolf without a diving coat still reaches and leaves in one breath. */
    private static final int BREATH_DEPTH = 8;

    /**
     * An enemy under the surface wounds the owner or the pack, and the teeth do not reach it from above. A wolf without a
     * diving coat holds its breath for that. The usual air limits send it back up in time.
     */
    static boolean called(Companion c) {
        Wolf w = c.wolf;
        LivingEntity aim = w.getTarget();
        if (!c.app.cfg.rescueDive || c.app.cfg.swimSpeed <= 0 || aim == null || !w.isInWater() || !aim.isUnderWater()
                || c.restricted || c.transferring || c.returningHome || c.emergencyRescue || !c.canFight()) return false;
        if (aim instanceof Player p) {
            Pack.State s = Pack.data.get(c);
            Pack.History h = s == null ? null : s.enemies.get(p.getUniqueId());
            return h != null && c.app.time - Math.max(h.ownerHit, h.packHit) <= BELOW && !beyond(p.getEyeLocation(), BREATH_DEPTH);
        }
        return aim instanceof org.bukkit.entity.Mob m && m.getTarget() != null
            && (c.ownerId.equals(m.getTarget().getUniqueId()) || c.app.pets.containsKey(m.getTarget().getUniqueId()));
    }

    static boolean deep(Location eyes) {
        return beyond(eyes, 4);
    }

    /** More than this many blocks of water over these eyes. */
    private static boolean beyond(Location eyes, int limit) {
        World world = eyes.getWorld();
        int x = eyes.getBlockX();
        int y = eyes.getBlockY();
        int z = eyes.getBlockZ();
        if (!world.isChunkLoaded(x >> 4, z >> 4)) {
            return true;
        }

        for (int layer = 0; layer <= limit; layer++) {
            if (y + layer >= world.getMaxHeight() || world.getFluidData(x, y + layer, z).getFluidType() != Fluid.WATER) {
                return false;
            }
        }

        return true;
    }

    static float swimYaw(double vx, double vz, float current) {
        return vx * vx + vz * vz < 9.0E-4 ? current : (float)Math.toDegrees(Math.atan2(-vx, vz));
    }

    static float smoothAngle(float current, float target, float maxStep) {
        float diff = ((target - current) % 360.0F + 540.0F) % 360.0F - 180.0F;
        float next = current + Math.clamp(diff, -maxStep, maxStep);
        return (next % 360.0F + 540.0F) % 360.0F - 180.0F;
    }

    static void face(Wolf wolf) {
        Vector v = wolf.getVelocity();
        if (!(v.getX() * v.getX() + v.getZ() * v.getZ() < 9.0E-4) && !(v.lengthSquared() > 0.36)) {
            float targetYaw = swimYaw(v.getX(), v.getZ(), wolf.getBodyYaw());
            float targetPitch = Math.clamp((float)Math.toDegrees(Math.atan2(-v.getY(), Math.hypot(v.getX(), v.getZ()))), -55.0F, 55.0F);
            float yaw = smoothAngle(wolf.getBodyYaw(), targetYaw, 20.0F);
            float pitch = smoothAngle(wolf.getPitch(), targetPitch, 14.0F);
            wolf.setRotation(yaw, pitch);
            wolf.setBodyYaw(yaw);
        }
    }

    static boolean enoughAir(int air, int max, boolean underway) {
        return max > 0 && air >= Math.max(45.0, Math.ceil(max * (underway ? 0.36 : 0.7)));
    }

    static boolean needsSurface(boolean submerged, boolean unlimited, int air, int max) {
        return submerged && !unlimited && max > 0 && air < max * 0.36;
    }

    static boolean trackUnderwater(boolean active, boolean submerged, double squared, double dy) {
        return squared <= 144.0 && (active || submerged || dy < -0.25);
    }

    static boolean holdDepth(boolean submerged, boolean ready, long now, long until) {
        return submerged && ready && now < until;
    }

    static boolean recovered(int air, int max, long now, long earliest) {
        return now >= earliest && max > 0 && air >= Math.ceil(max * 0.9);
    }

    static Vector breathe(Vector current, double headroom) {
        Vector v = current.clone();
        return current.lengthSquared() > 0.36 ? v : v.multiply(0.55).setY(Math.clamp((0.16 - headroom) * 0.45, -0.025, 0.075));
    }

    private static Surface.Cell cell(Location where) {
        return new Surface.Cell(where.getBlockX(), where.getBlockY(), where.getBlockZ());
    }

    private static Surface.Medium medium(World world, Surface.Cell c) {
        if (c.y() > world.getMinHeight() && c.y() < world.getMaxHeight() - 1 && world.isChunkLoaded(c.x() >> 4, c.z() >> 4)) {
            Block block = world.getBlockAt(c.x(), c.y(), c.z());
            Material type = block.getType();
            if (!world.getWorldBorder().isInside(block.getLocation().add(0.5, 0.0, 0.5))) {
                return Surface.Medium.CLOSED;
            } else if (type.isAir()) {
                return Surface.Medium.AIR;
            } else if (type != Material.WATER
                && type != Material.SEAGRASS
                && type != Material.TALL_SEAGRASS
                && type != Material.KELP
                && type != Material.KELP_PLANT) {
                return Surface.Medium.CLOSED;
            }

            return Landing.danger(world.getBlockAt(c.x(), c.y() - 1, c.z()).getType()) ? Surface.Medium.CLOSED : Surface.Medium.WATER;
        }

        return Surface.Medium.CLOSED;
    }

    static Vector steer(Vector current, Vector toward, double speed) {
        return steer(current, toward, speed, 1);
    }

    /**
     * Water movement efficiency speeds up a swimmer who pushes against the water, but it also brakes. This swimming sets the
     * velocity itself, so it only felt the brake and Depth Strider made a diver slower. Answer the brake, and give the
     * share that the same boots give on the surface, a third more at level III.
     */
    static double fins(double worn, double efficiency) {
        return worn <= 0 ? 1 : (1 + 0.33 * worn) * (1 - 0.38 * kept(efficiency)) / (1 - 0.38 * kept(2 * Pace.WATER_GRIP));
    }

    /** The share of its speed that a swimmer off the bottom keeps from one tick to the next. */
    private static double kept(double efficiency) {
        return 0.8 - 0.254 * Math.clamp(efficiency, 0, 1);
    }

    static Vector steer(Vector current, Vector toward, double speed, double fins) {
        Vector v = current.clone();
        if (!(toward.lengthSquared() < 0.05) && !(current.lengthSquared() > 0.36)) {
            Vector desired = toward.clone().normalize().multiply(Math.min(0.27, 0.165 * speed) * fins);
            v.multiply(0.38).add(desired.multiply(0.62));
            if (toward.getY() < -0.6) {
                v.setY(Math.min(v.getY(), -0.105));
            }

            return v;
        }

        return v;
    }

    static boolean rescue(long stalled, long rising, int air, int max) {
        return stalled >= 24L || stalled >= 8L && air <= max * 0.18 || rising >= 60L && air <= max * 0.1;
    }

    private void beginRise(long now) {
        if (!this.rising) {
            this.rising = this.active = true;
            this.riseAt = this.progressAt = now;
            this.best = Double.POSITIVE_INFINITY;
            this.nextPlan = now;
            this.route.clear();
            this.avoid = null;
        }
    }

    private void surface(Companion c, Location at, long now) {
        Wolf w = c.wolf;
        World world = w.getWorld();
        Surface.Cell start = cell(at);
        if (!this.route.isEmpty() && now - Math.max(this.progressAt, this.plannedAt) >= 9L) {
            Surface.Cell failed = this.route.peekFirst();
            this.avoid = failed.equals(start) ? null : failed;
            this.route.clear();
            this.nextPlan = now;
        }

        if (this.route.isEmpty() && now >= this.nextPlan && c.app.reserveSurface()) {
            this.plannedAt = now;
            HashMap<Surface.Cell, Surface.Medium> cache = new HashMap<>();
            List<Surface.Cell> path = Surface.route(start, p -> cache.computeIfAbsent(p, key -> medium(world, key)), this.avoid);
            this.avoid = null;
            this.route.addAll(path);
            this.nextPlan = now + (path.isEmpty() ? 8 : 3);
            this.best = Double.POSITIVE_INFINITY;
        }

        Vector delta = null;

        while (!this.route.isEmpty()) {
            Surface.Cell point = this.route.getFirst();
            Surface.Medium type = medium(world, point);
            if (type != Surface.Medium.CLOSED && (type != Surface.Medium.AIR || this.route.size() <= 1 && point.y() > at.getBlockY())) {
                double y = type == Surface.Medium.AIR ? point.y() - Math.min(0.52, w.getEyeHeight() - 0.14) : point.y() + 0.06;
                Vector to = new Vector(point.x() + 0.5, y, point.z() + 0.5).subtract(at.toVector());
                if (Surface.reached(to) && type != Surface.Medium.AIR) {
                    this.route.removeFirst();
                    this.best = Double.POSITIVE_INFINITY;
                    this.progressAt = now;
                    continue;
                }

                if (to.lengthSquared() > 6.25) {
                    this.route.clear();
                    this.nextPlan = now + 1L;
                } else {
                    if (to.lengthSquared() < this.best - 0.025) {
                        if (Double.isFinite(this.best)) {
                            this.progressAt = now;
                        }

                        this.best = to.lengthSquared();
                    }

                    delta = to;
                }
                break;
            }

            this.route.clear();
            this.nextPlan = now + 1L;
            break;
        }

        this.needsRescue = rescue(now - this.progressAt, now - this.riseAt, w.getRemainingAir(), w.getMaximumAir());
        if (delta == null) {
            delta = new Vector();
        }

        Vector swim = Surface.steer(w.getVelocity(), delta);
        if (delta.lengthSquared() > 0.01) {
            w.lookAt(at.clone().add(delta).add(0.0, w.getEyeHeight(), 0.0), 35.0F, 40.0F);
        }

        w.setVelocity(swim);
    }

    boolean move(Companion c, boolean roaming) {
        Wolf w = c.wolf;
        long now = c.app.time;
        this.needsRescue = false;
        if (roaming && WolfGear.dive(c.app.cfg.dive, c) && !w.isInLava()) {
            boolean submerged = w.isUnderWater();
            int air = w.getRemainingAir();
            int max = w.getMaximumAir();
            boolean unlimited = unlimited(w);
            boolean lowOxygen = needsSurface(submerged, unlimited, air, max);
            if (this.rising && !lowOxygen) {
                this.rising = this.active = false;
                this.recovering = !submerged && !unlimited;
                this.route.clear();
                this.nextDive = this.recovering ? now + 20L : 0L;
                Vector v = w.getVelocity();
                if (v.getY() > 0.05 && v.getY() < 0.32) {
                    w.setVelocity(v.setY(0.045));
                }
            }

            if (this.recovering && (unlimited && now >= this.nextDive || recovered(air, max, now, this.nextDive))) {
                this.recovering = false;
            }

            if (!w.isInWater()) {
                this.active = false;
                this.holdUntil = 0L;
                return false;
            } else if (lowOxygen) {
                this.beginRise(now);
                this.holdUntil = 0L;
                if (w.getPathfinder().hasPath()) {
                    w.getPathfinder().stopPathfinding();
                }

                this.surface(c, w.getLocation(), now);
                return true;
            }

            LivingEntity aim = w.getTarget();
            if (aim == null && !c.rest.deepOwner) {
                aim = c.owner();
            }

            if (this.recovering
                && !submerged
                && aim != null
                && aim.isUnderWater()
                && c.escape == null
                && c.kite == null
                && c.intercept == null
                && !c.pressure.fleeing(now)) {
                Location feet = w.getLocation();
                FluidData fluid = w.getWorld().getFluidData(feet.getBlockX(), feet.getBlockY(), feet.getBlockZ());
                if (fluid.getFluidType() == Fluid.WATER) {
                    if (w.getPathfinder().hasPath()) {
                        w.getPathfinder().stopPathfinding();
                    }

                    double level = feet.getBlockY() + fluid.computeHeight(feet);
                    w.setVelocity(breathe(w.getVelocity(), w.getEyeLocation().getY() - level));
                    this.active = true;
                    return true;
                }
            }

            boolean enough = unlimited || enoughAir(air, max, this.active);
            boolean ready = Disengage.pursue(
                !this.recovering
                    && enough
                    && c.escape == null
                    && c.kite == null
                    && !c.retreating
                    && !c.pressure.fleeing(now)
                    && c.intercept == null
                    && aim != null
                    && aim.isValid()
                    && aim.isUnderWater()
                    && aim.getWorld() == w.getWorld(),
                c,
                aim
            );
            Location at = w.getLocation();
            Vector toward = ready ? aim.getLocation().toVector().subtract(at.toVector()) : new Vector();
            if (ready && !unlimited && !(aim instanceof Player) && beyond(aim.getEyeLocation(), called(c) ? BREATH_DEPTH : 4)) {
                ready = false;
            }

            boolean descend = ready && trackUnderwater(this.active, submerged, toward.lengthSquared(), toward.getY()) && w.hasLineOfSight(aim);
            if (descend) {
                Location next = at.clone();
                if (toward.lengthSquared() > 1.0) {
                    next.add(toward.clone().normalize().multiply(0.7));
                }

                descend = medium(w.getWorld(), cell(next)) == Surface.Medium.WATER && c.motion.safePath(at, next) && !w.collidesAt(next);
            }

            if (descend) {
                this.holdUntil = now + 7L;
            } else if (!ready) {
                this.holdUntil = 0L;
            }

            this.active = descend || holdDepth(submerged, ready, now, this.holdUntil);
            if (!this.active) {
                return false;
            }

            if (w.getPathfinder().hasPath()) {
                w.getPathfinder().stopPathfinding();
            }

            if (w.isJumping()) {
                w.setJumping(false);
            }

            if (!descend) {
                Vector drift = w.getVelocity();
                double bob = Math.sin((now + w.getEntityId()) * 0.24) * 0.018 - 0.008;
                if (drift.lengthSquared() < 0.36) {
                    w.setVelocity(drift.multiply(0.52).setY(bob));
                }

                return true;
            }

            w.lookAt(aim, 40.0F, 35.0F);
            if (aim == w.getTarget()
                && now >= c.nextAttack
                && Tactics.touches(w, aim)
                && Hunt.diveBite(c, aim)) {
                c.nextAttack = now + c.app.cfg.attackTicks;
                c.app.combat.strike(c, aim);
            }

            double stopSq = aim == w.getTarget() ? 1.0 : 2.25;
            Vector current = w.getVelocity();
            w.setVelocity(
                toward.lengthSquared() < stopSq
                    ? current.multiply(0.35).setY(Math.clamp(toward.getY() * 0.12 - 0.025, -0.11, 0.1))
                    : steer(current, toward, c.ownerId.equals(aim.getUniqueId()) ? c.app.cfg.followSwimSpeed : Pace.WALK + c.app.cfg.combatSwim, c.motion.fins())
            );
            return true;
        }

        this.reset();
        return false;
    }
}
