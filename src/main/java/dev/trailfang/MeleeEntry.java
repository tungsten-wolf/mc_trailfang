package dev.trailfang;

import dev.trailfang.CombatObservation.Move;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.util.Vector;

/** The last few steps on the ground. Prediction only selects movement, never authorizes a hit. */
final class MeleeEntry {
    // NORMAL still permits the vanilla leap. WALK leaves the goal on its ordinary path.
    enum Step { NORMAL, WALK, COAST, SHIFT }

    private static final double NEAR_SQ = 4 * 4;
    private static final double LEAP_TICKS = 11;
    private static final double LEAP_TRAVEL = 2.03; // Estimate on level ground before deceleration.

    private MeleeEntry() {}

    static boolean melee(Mob mob) {
        return mob instanceof Enemy && CombatRules.validMob(mob)
            && !CombatRules.ranged(mob) && !CombatRules.fearsWolves(mob);
    }

    static boolean dodging(Companion c, long now) {
        return c.sidestep.leads(now) || c.reflex.leads(now);
    }

    static boolean ground(Companion c, Mob mob) {
        return ground(c, mob, false);
    }

    static boolean ground(Companion c, Mob mob, boolean rider) {
        Wolf w = c.wolf;
        return c.app.cfg.meleeEntry && !c.app.cfg.hitboxMeshCombat
            && !c.paused && !c.transferring && !c.diving.active && !c.motion.airborne() && c.canFight()
            && w.isOnGround() && !w.isInWater() && !w.isInLava() && w.getFireTicks() <= 0
            && !mob.isInWater() && !mob.isInLava() && (!mob.isInsideVehicle()
                || rider && SpearSpace.mounted(mob)) && c.sitHome == null
            && c.kite == null && !c.restricted && !c.goal.route.active() && (!c.shoved.on(w, c.app.time)
                || PiglinGuard.applies(c, mob) && PiglinGuard.landed(c, mob))
            && c.app.time >= c.runUntil && !dodging(c, c.app.time) && !c.returningToOwner
            && c.app.dummies.ownerIdOf(mob) == null && !c.app.dummies.isDummy(c.ownerId)
            && !c.hasNearbyHostilePlayer(24) && melee(mob);
    }

    /** Two wolves can circle when each chases the other's pursuer. Prefer the nearer counter.
     * The regular choice, counter and escape checks still apply. No command is sent here. */
    static boolean counter(Companion pet, Urgency.Hunt pursuit, Mob hunter, double gapSq, long now) {
        if (!pet.app.cfg.meleeEntry || gapSq > 36 || pet.nextAttack > now + 2
                || pet.wolf.getHealth() < pet.maxHP() * .5 || pet.memory.elapsed(now) < 14) return false;
        if (pursuit == null || pursuit.closest() != hunter || hunter.getTarget() != pet.wolf
                || !MeleeEntry.ground(pet, hunter) || !pet.wolf.hasLineOfSight(hunter)) return false;

        // Stay on the same counter while it is still safe. Reversing again each tick stalls both wolves.
        LivingEntity chosen = pet.wolf.getTarget();
        if (pet.counter && chosen == hunter) return true;
        if (!(chosen instanceof Mob other) || other.getWorld() != pet.wolf.getWorld()
                || !(other.getTarget() instanceof Wolf mate) || mate == pet.wolf || mate.getTarget() != hunter
                || mate.getWorld() != pet.wolf.getWorld() || !pet.ownerId.equals(mate.getOwnerUniqueId())
                || !MeleeEntry.melee(other) || other.isInsideVehicle()) return false;
        double awaySq = pet.wolf.getLocation().distanceSquared(other.getLocation());
        return awaySq >= 12.25 && awaySq >= gapSq + 4 && mate.getLocation().distanceSquared(hunter.getLocation()) > 25;
    }

    static boolean pressing(Mob mob, Player owner) {
        return mob.getTarget() == owner && owner.getWorld() == mob.getWorld()
            && mob.getLocation().distanceSquared(owner.getLocation()) <= 81;
    }

    /** A denied path request is not a blocked route. Only take a visibly safe step to help the owner. */
    static void pending(Companion c, Mob mob) {
        if (!c.app.cfg.meleeEntry || !(mob.getTarget() instanceof Player p) || !c.ownerId.equals(p.getUniqueId())
                || !pressing(mob, p) || !ground(c, mob)) return;
        firstStep(c, mob, p, Move.PENDING);
    }

    /** One step when the ordinary movement goal or a new path isn't available yet. */
    static void firstStep(Companion c, Mob mob, Player owner, Move reason) {
        if (PiglinGuard.applies(c, mob)) {
            if (c.piglin.approach(c, mob, c.wolf.getLocation(), c.app.time, false) == Step.SHIFT) {
                c.goal.steeredAt(mob, c.app.time);
                if (c.wolf.getPathfinder().hasPath()) c.wolf.getPathfinder().stopPathfinding();
            }
            return;
        }
        if (c.wolf.getPathfinder().hasPath() || owner.isSneaking() || !mob.isOnGround()) return;
        Location from = c.wolf.getLocation(), end = mob.getLocation();
        double gapSq = from.distanceSquared(end);
        double rise = end.getY() - from.getY();
        // A mob on a low step can reach a stationary owner before another route slot opens.
        // Only walk across level, visible ground. Leave the climb to normal navigation.
        boolean ledge = reason == Move.PENDING && rise > .1 && rise <= 1.01 && gapSq <= 49;
        if (gapSq < 4 || gapSq > 100 || !ledge && Math.abs(rise) > .1
                || !c.wolf.hasLineOfSight(mob) || !mob.hasLineOfSight(owner)) return;
        double d = Math.sqrt(gapSq - (ledge ? rise * rise : 0));
        double x = (end.getX() - from.getX()) / d, z = (end.getZ() - from.getZ()) / d;
        boolean moved = step(c, owner, from, x, z, Pace.WALK);
        if (!moved && ledge && from.clone().add(x, 0, z).distanceSquared(owner.getLocation()) < 1) {
            double turn = x * (owner.getZ() - from.getZ()) < z * (owner.getX() - from.getX()) ? 1 : -1;
            moved = step(c, owner, from, .8 * x - turn * .6 * z, .8 * z + turn * .6 * x, Pace.WALK);
        }
        if (moved) {
            c.goal.steeredAt(mob, c.app.time);
            c.observation.move(reason, mob, c.app.time);
        }
    }

    static Step approach(Companion c, LivingEntity target, Location from, Location end, long now) {
        if (!(target instanceof Mob mob)) return Step.NORMAL;
        if (c.spearPause.approach(c,mob,from,now)) return Step.SHIFT;
        if (PiglinGuard.applies(c, mob)) return c.piglin.approach(c, mob, from, now, false);
        boolean spear = c.app.cfg.meleeEntry && SpearSpace.active(mob);
        if (spear) {
            Step evade = SpearSpace.adjust(c, mob, from, now, false);
            if (evade != Step.NORMAL) return evade;
            // A lone defender can meet a mounted charge under the shaft. Leaping up
            // at the rider puts the wolf on the same ray as the approaching owner.
            if (c.solo && mob.isInsideVehicle() && mob.getTarget() instanceof Player p
                    && c.ownerId.equals(p.getUniqueId()) && from.distanceSquared(end) < 25
                    && ground(c, mob, true) && c.wolf.hasLineOfSight(mob)) {
                c.observation.move(Move.WALK, mob, now);
                return Step.WALK;
            }
        }
        if (from.distanceSquared(end) > NEAR_SQ || !ground(c, mob)) return Step.NORMAL;

        // The victim can be almost one block above the floor in the middle of a normal knockback arc.
        boolean lifted = !mob.isOnGround() && mob.getNoDamageTicks() > 6;
        if (Math.abs(from.getY() - end.getY()) > (lifted ? 1.32 : .65) || !c.wolf.hasLineOfSight(mob))
            return Step.NORMAL;
        double dx = end.getX() - from.getX(), dz = end.getZ() - from.getZ();
        double gap = Math.hypot(dx, dz);
        if (gap < 1) return Step.NORMAL;
        Vector own = c.wolf.getVelocity(), other = mob.getVelocity();
        double reach = Tactics.meleeReach(c.wolf, mob);
        double forward = (dx * own.getX() + dz * own.getZ()) / gap;
        double closing = -(dx * other.getX() + dz * other.getZ()) / gap;
        LivingEntity aim = mob.getTarget();
        boolean hunter = aim == c.wolf;
        boolean pressing = aim instanceof Player p && p.getWorld() == end.getWorld()
            && p.getLocation().distanceSquared(end) < 12.25;
        long left = c.nextAttack - now;
        Step plan = decide(gap, reach, forward, closing, left, hunter || mob.getNoDamageTicks() > 10, pressing);
        if (!spear && hunter && c.solo && !c.app.combat.urgency.tracked(c.ownerId)) {
            Step guarded = c.melee.brace(c, mob, from, dx, dz, gap, reach, forward, closing, left, plan);
            if (guarded != Step.NORMAL) return guarded;
        }
        if (plan == Step.NORMAL) return plan;
        // Avoid approaching along the long diagonal of a melee attack box. Turn only while
        // there is time for a short step and the owner is out of immediate danger.
        if (plan == Step.WALK && c.solo && !pressing && left <= 1 && gap > reach + .55 && gap <= 3.8
                && closing > .015 && Math.max(Math.abs(dx), Math.abs(dz)) < .86 * gap) {
            Player owner = c.owner();
            if (owner != null && owner.getWorld() == from.getWorld()
                    && owner.getLocation().distanceSquared(end) > NEAR_SQ) {
                boolean wideX = Math.abs(dx) > Math.abs(dz);
                if (step(c, owner, from, Math.signum(dx) * (wideX ? .14 : .98),
                        Math.signum(dz) * (wideX ? .98 : .14), Pace.WALK)) {
                    c.observation.move(Move.ANGLE, mob, now);
                    return Step.SHIFT;
                }
            }
        }
        if (plan == Step.COAST && hunter && c.solo && left >= 5 && left <= 16 && forward < .08) {
            if (adjust(c, mob, from, end, dx, dz, gap, reach, forward, left)) return Step.SHIFT;
        }
        c.observation.move(plan == Step.WALK ? Move.WALK : left > 1 ? Move.SPACE : Move.BRAKE, mob, now);
        return plan;
    }

    static Step decide(double gap, double reach, double forward, double closing, long left,
                       boolean returning, boolean pressing) {
        // Estimate the last steps after releasing a path. Falling back on fresh observations is
        // important here: a speed sampled just after knockback cannot be extrapolated for 18 ticks.
        double coast = Math.clamp(forward * 2.2, 0, .45);
        if (left > 1 && (left <= 20 || returning)) {
            double pace = .24 + Math.clamp(closing * 1.8, -.04, .22);
            if (gap < reach + coast + Math.min(returning ? 2.1 : .45, (left - 1) * pace)) return Step.COAST;
        }
        // Leave the usual random roll and all landing tests to Leap when the landing has room.
        double room = gap - LEAP_TRAVEL - Math.clamp(forward * .55, -.10, .13)
            - Math.clamp(closing * LEAP_TICKS, -.88, .94);
        if (left <= 5 && gap >= reach + .94 && room >= reach - .29) return Step.NORMAL;
        if (pressing && left <= 0 && gap > reach + forward + Math.max(0, closing) * 1.6) return Step.WALK;
        if (forward > .05 && closing > -.03 && gap < reach + coast + Math.max(0, closing) * 2.8 + .03)
            return Step.COAST;
        return Step.WALK;
    }

    private static boolean adjust(Companion c, Mob mob, Location from, Location end, double dx, double dz,
                               double gap, double reach, double forward, long left) {
        Player owner = c.owner();
        if (owner == null || owner.getWorld() != from.getWorld()) return false;
        boolean wideX = Math.abs(dx) > Math.abs(dz);
        // A fast pursuer can catch us before the next bite even after a clean knockback.
        if (gap < 3.46 && forward < .06 && gap < reach + .23 * Math.min(7, left) + .09
                && ThreatCheck.attr(mob, Attribute.MOVEMENT_SPEED) >= .30) {
            double turn = (dx * dz > 0) == wideX ? 1 : -1;
            double x = (-.82 * dx - turn * .57 * dz) / gap;
            double z = (-.82 * dz + turn * .57 * dx) / gap;
            if (step(c, owner, from, x, z, Pace.WALK)
                    || MeleeSafety.blocked(c, owner, mob, from, dx, dz, gap, turn, left, x, z)) {
                c.observation.move(Move.EVADE, mob, c.app.time);
                return true;
            }
        }

        // The corners of a melee mob's attack box extend furthest. Take the nearer shoulder
        // during recovery, only from the owner's side and without cutting across the mob.
        if (left < 9 || gap < 2.05 || Math.max(Math.abs(dx), Math.abs(dz)) >= .90 * gap
            || (end.getX() - owner.getX()) * dx + (end.getZ() - owner.getZ()) * dz <= 0) return false;
        if (!step(c, owner, from, Math.signum(dx) * (wideX ? -.28 : .94),
                Math.signum(dz) * (wideX ? .94 : -.28), .90)) return false;
        c.observation.move(Move.ANGLE, mob, c.app.time);
        return true;
    }

    /** One normal MoveControl input. Recheck the whole step on every decision, including the room to stop. */
    static boolean step(Companion c, Player owner, Location from, double dx, double dz, double pace) {
        Location wish = from.clone().add(dx, 0, dz);
        return wish.distanceSquared(owner.getLocation()) >= 1 && walk(c, from, wish, pace);
    }

    // Keep the ordinary flat-ground route unchanged. Only a spear maneuver
    // may also follow a half step after checking the whole body and floor.
    static boolean spearStep(Companion c, Player owner, Location from, double dx, double dz, double pace) {
        Location wish = from.clone().add(dx, 0, dz);
        if (wish.distanceSquared(owner.getLocation()) < 1 || !Traversal.loaded(wish)) return false;
        Location to = Traversal.walk(c, from, wish, true);
        if (to == null || Math.abs(to.getY()-from.getY()) > .501 || to.distanceSquared(owner.getLocation()) < 1
                || !c.motion.safeCombatPath(from,to) || c.hazardAt(to)) return false;
        return Precision.steer(c.wolf, to, pace);
    }

    static boolean walk(Companion c, Location from, Location wish, double pace) {
        if (!Traversal.loaded(wish) || !c.motion.safeCombatPath(from, wish) || c.hazardAt(wish)) return false;
        Location to = Traversal.walk(c, from, wish, true);
        return to != null && Math.abs(to.getY() - from.getY()) < .02 && Precision.steer(c.wolf, to, pace);
    }
}
