package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import org.bukkit.entity.Wolf;
import org.bukkit.entity.Zombie;
import org.bukkit.util.Vector;

/**
 * The vanilla wolf leap, for mobs only.
 *
 * TrackGoal owns movement during a fight, so the vanilla goal never gets a turn.
 * Keep the vanilla impulse and roll. This flourish costs a full dodge
 * window, so reserve it for a nearly ready bite on open, level ground.
 * Traversing a gap, stepping up or breaking out of a pin is separate.
 */
final class Leap {
    private static final double NEAREST_SQ = 4.0;
    private static final double FARTHEST_SQ = 16.0;
    private static final double PUSH = 0.4;
    private static final double CARRY = 0.2;
    private static final double LIFT = 0.4;
    /** Vanilla rolls one in three on every other tick. */
    private static final int ROLL_TICKS = 2;
    private static final int ROLL_SIDES = 3;
    /** Level ground is reached after 11 ticks, a block lower after 13. */
    private static final long LONGEST = 14L;
    /** Ground covered on level terrain, with room to stop. */
    private static final double LENGTH = 2.6;
    private static final long BITE_LEAD = 1L;
    private static final double PLAYER_RANGE = 24.0;
    private static final double PACK_RANGE_SQ = 1024.0;

    private long started = -LONGEST;
    private long rolled = -ROLL_TICKS;

    static boolean allowed(Companion c, LivingEntity target) {
        Wolf w = c.wolf;
        if (!(target instanceof Mob mob) || !CombatRules.validMob(mob)
                || mob instanceof Enemy && !(mob instanceof Zombie)
                || mob instanceof Tameable || mob.getTarget() == w || mob.isInsideVehicle()
                || !mob.isOnGround() || mob.isInWater() || mob.getFireTicks() > 0
                || mob.getNoDamageTicks() > 10 || c.app.dummies.ownerIdOf(target) != null
                || !c.canFight() || c.restricted || c.emergencyRescue || c.kite != null
                || c.counter || c.motion.airborne() || c.shoved.on(w, c.app.time)
                || w.getHealth() < .85 * c.maxHP() || w.getNoDamageTicks() > 0
                || w.isInLava() || w.getFireTicks() > 0 || w.isInPowderedSnow()
                || c.app.combat.urgency.tracked(w.getUniqueId())) return false;
        var gear = mob.getEquipment();
        var damage = mob.getAttribute(Attribute.ATTACK_DAMAGE);
        if (gear != null && (!gear.getItemInMainHand().getType().isAir() || !gear.getItemInOffHand().getType().isAir())
                || damage != null && damage.getValue() > 4 || facingPlayers(c)) return false;
        var at = mob.getLocation();
        if (mob.getTarget() instanceof Player p && p.getWorld() == at.getWorld()
                && p.getLocation().distanceSquared(at) < 16) return false;
        var v = mob.getVelocity();
        if (Math.hypot(v.getX(),v.getZ()) > .12) return false;
        return at.getWorld().getNearbyLivingEntities(at, 4.5, 2.5, e -> e != mob && e != w
            && (e instanceof Enemy || e instanceof Mob m && m.getTarget() == w)).isEmpty();
    }

    /** Whether this wolf or a packmate beside it has an enemy player around. */
    private static boolean facingPlayers(Companion c) {
        for (Companion ally : c.app.pets.values()) {
            if (ally.ownerId.equals(c.ownerId)
                && ally.wolf.getWorld() == c.wolf.getWorld()
                && ally.wolf.getLocation().distanceSquared(c.wolf.getLocation()) <= PACK_RANGE_SQ
                && (ally.wolf.getTarget() instanceof Player || ally.hasNearbyHostilePlayer(PLAYER_RANGE))) {
                return true;
            }
        }

        return false;
    }

    static Vector velocity(Vector current, double dx, double dz) {
        double length = Math.hypot(dx, dz);
        return new Vector(dx / length * PUSH + current.getX() * CARRY, LIFT, dz / length * PUSH + current.getZ() * CARRY);
    }

    boolean flying(Wolf wolf, long now) {
        return now > this.started && now - this.started < LONGEST && !wolf.isOnGround();
    }

    /** Takes off when everything fits. Returns whether the wolf is now in the air. */
    boolean start(Companion c, LivingEntity target, long now) {
        Wolf wolf = c.wolf;
        Location from = wolf.getLocation();
        Location to = target.getLocation();
        double sq = from.distanceSquared(to);
        if (sq < NEAREST_SQ || sq > FARTHEST_SQ || !wolf.isOnGround() || wolf.isInWater() || now - this.rolled < ROLL_TICKS) {
            return false;
        }

        this.rolled = now;
        double dx = to.getX() - from.getX();
        double dz = to.getZ() - from.getZ();
        if (!roll(now, wolf.getEntityId())
            || dx * dx + dz * dz < 1.0
            || c.nextAttack > now + BITE_LEAD
            || Math.abs(from.getY() - to.getY()) > .1
            || !allowed(c, target)
            || !wolf.hasLineOfSight(target)
            || !open(from, dx, dz)
            || !landing(c, from, dx, dz)) {
            return false;
        }

        wolf.getPathfinder().stopPathfinding();
        wolf.setVelocity(velocity(wolf.getVelocity(), dx, dz));
        this.started = now;
        return true;
    }

    /** Fixed by time and wolf, like the other idle variation here, so a replay gives the same result. */
    static boolean roll(long now, int id) {
        int mixed = ((int)(now / ROLL_TICKS) * 31 + id) * 0x9e3779b9;
        return Math.floorMod(mixed ^ mixed >>> 16, ROLL_SIDES) == 0;
    }

    /** Leave a step of room either side for the landing and any knockback.
     * Breakout uses landing() alone because it can start against a wall. */
    private static boolean open(Location from, double dx, double dz) {
        double length = Math.hypot(dx, dz);
        double x = dx / length, z = dz / length;
        for (int i = 0; i <= 6; i++) {
            Location q = from.clone().add(.5*i*x, 0, .5*i*z);
            for (int side = -1; side <= 1; side++) {
                Location p = side == 0 ? q : q.clone().add(side*z*.9, 0, -side*x*.9);
                if (!Traversal.loaded(p) || !Landing.platform(p)) return false;
            }
        }
        return true;
    }

    /** Every cell from here to the landing point must be plain, safe ground within one block of this height. */
    static boolean landing(Companion c, Location from, double dx, double dz) {
        double length = Math.hypot(dx, dz);
        double reach = Math.min(LENGTH, length);
        int steps = (int)Math.ceil(reach / 0.5);
        Location last = from;
        for (int i = 1; i <= steps; i++) {
            double part = reach * i / steps / length;
            Location at = ground(from.clone().add(dx * part, 0.0, dz * part));
            if (at == null || Math.abs(at.getBlockY() - last.getBlockY()) > 1 || c.ownerSneaking() && Landing.touchesSculk(at)) {
                return false;
            }

            last = at;
        }

        return Footing.clear(from, last) && c.motion.safePath(from, last) && !c.hazardAt(last);
    }

    private static Location ground(Location at) {
        for (int dy : new int[]{0, -1, 1}) {
            Location test = dy == 0 ? at : at.clone().add(0.0, dy, 0.0);
            if (Landing.platform(test)) {
                return test;
            }
        }

        return null;
    }
}
