package dev.trailfang;

import dev.trailfang.CombatObservation.Defense;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/** Short ground movement against visible melee pursuers. Estimates never authorize attacks. */
final class MeleeSafety {
    private UUID attacker, bitten, previous, watching;
    private long hitAt, biteAt, previousAt, watchAt;
    private double damage;

    long sinceHit(Mob mob, long now) {
        return mob.getUniqueId().equals(attacker) ? now - hitAt : Long.MAX_VALUE;
    }

    void clear() {
        attacker = bitten = previous = watching = null;
    }

    void hurt(UUID id, long now, double amount) {
        attacker = id;
        hitAt = now;
        damage = amount;
    }

    void landed(UUID id, long now) {
        if (!id.equals(bitten)) {
            previous = bitten;
            previousAt = biteAt;
        }
        bitten = id;
        biteAt = now;
    }

    /** The path ending can restart melee even before the usual interval has passed. */
    boolean restarting(Mob mob, long now) {
        long age = now - hitAt;
        if (!mob.getUniqueId().equals(attacker) || age < 6 || age >= 20) return false;
        var nav = mob.getPathfinder();
        var path = nav.hasPath() ? nav.getCurrentPath() : null;
        var end = path == null ? null : path.getFinalPoint();
        return end == null || end.getWorld() == mob.getWorld() && end.distanceSquared(mob.getLocation()) < 1.44;
    }

    /** Shorten the last stride on a repeat exchange. A ready wolf still has to reach the mob. */
    MeleeEntry.Step brace(Companion c, Mob mob, Location from, double dx, double dz, double gap, double reach,
                          double forward, double closing, long left, MeleeEntry.Step plan) {
        long now = c.app.time;
        if (left > 3 || gap > reach + .95 || !mob.isOnGround() || closing < .018
                || Math.abs(from.getY() - mob.getY()) > .1) return MeleeEntry.Step.NORMAL;
        boolean struck = mob.getUniqueId().equals(attacker) && now - hitAt <= 23;
        boolean rebound = mob.getUniqueId().equals(bitten) && now - biteAt <= 24 && now - biteAt >= 12;
        if (!struck && !rebound) return MeleeEntry.Step.NORMAL;
        boolean restart = restarting(mob, now);
        if (struck && !restart && now - hitAt < 16) return MeleeEntry.Step.NORMAL;
        // Against a fast pursuer keep an existing brake unless its path is ending.
        if (ThreatCheck.attr(mob, Attribute.MOVEMENT_SPEED) >= .30
                && (!struck || !restart && plan != MeleeEntry.Step.WALK)) return MeleeEntry.Step.NORMAL;
        double coast = Math.max(0, forward) * 1.65 + Math.min(.45, closing * 2.4);
        boolean wideX = Math.abs(dx) > Math.abs(dz);
        double major = Math.max(Math.abs(dx), Math.abs(dz));
        if (gap > reach + coast + .15) return MeleeEntry.Step.NORMAL;
        Defense reason = restart ? Defense.RESTART : Defense.AXIS;
        if (major < gap * .93 && gap > reach + .04) {
            Player owner = c.owner();
            if (owner != null && owner.getWorld() == from.getWorld() && MeleeEntry.step(c, owner, from,
                    Math.signum(dx) * (wideX ? -.15 : .98), Math.signum(dz) * (wideX ? .98 : -.15), Pace.WALK)) {
                c.observation.move(CombatObservation.Move.ANGLE, mob, now);
                c.observation.defense(reason, now);
                return MeleeEntry.Step.SHIFT;
            }
        }
        if (gap > reach + coast) return MeleeEntry.Step.NORMAL;
        c.observation.move(CombatObservation.Move.BRAKE, mob, now);
        c.observation.defense(reason, now);
        return MeleeEntry.Step.COAST;
    }

    // Estimate the usual horizontal box expansion. A positive margin on either axis is
    // enough to clear the box. Special goals may use different distances.
    static double margin(double dx, double dz, double width, double wolfWidth) {
        double reach = Math.sqrt(2.04) - .6 + .5 * (width + wolfWidth);
        return Math.max(Math.abs(dx), Math.abs(dz)) - reach;
    }

    static boolean closingIn(double room, double speed, long left) {
        // Leave time to plant the next bite. Do not spoil a clean return just before it is ready.
        return left >= 7 && room < Math.min(6, left - 3) * Math.clamp(speed * .8, .12, .29);
    }

    static boolean blocked(Companion c, Player owner, Mob mob, Location from, double dx, double dz,
                           double gap, double turn, long left, double x, double z) {
        Location back = from.clone().add(x, 0, z);
        Location straight = from.clone().add(-dx / gap, 0, -dz / gap);
        Location home = owner.getLocation();
        boolean backClose = back.distanceSquared(home) < 1;
        boolean straightClose = straight.distanceSquared(home) < 1;
        if ((!backClose && !straightClose) || mob.getTarget() != c.wolf || SpearSpace.armed(mob)
                || !closingIn(margin(dx, dz, mob.getWidth(), c.wolf.getWidth()),
                    ThreatCheck.attr(mob, Attribute.MOVEMENT_SPEED), left)) return false;
        if (side(c, owner, from, dx, dz, gap, turn) || side(c, owner, from, dx, dz, gap, -turn)) {
            c.observation.defense(Defense.SIDE, c.app.time);
            return true;
        }
        if (!straightClose && MeleeEntry.walk(c, from, straight, Pace.WALK)) {
            c.observation.defense(Defense.AXIS, c.app.time);
            return true;
        }
        // In a doorway there may only be one way out. Relax just the courtesy distance.
        if (!canPass(c, owner, mob) || !Landing.platform(home)
                || !Landing.platform(home.clone().add(-dx / gap, 0, -dz / gap))) return false;
        boolean passed = backClose && MeleeEntry.walk(c, from, back, Pace.WALK)
            || straightClose && MeleeEntry.walk(c, from, straight, Pace.WALK);
        if (!passed) return false;
        c.observation.defense(Defense.PASS_OWNER, c.app.time);
        return true;
    }

    private static boolean side(Companion c, Player p, Location from, double dx, double dz, double gap, double turn) {
        return MeleeEntry.step(c, p, from, (-.25 * dx - turn * .968 * dz) / gap,
            (-.25 * dz + turn * .968 * dx) / gap, Pace.WALK);
    }

    private static boolean canPass(Companion c, Player owner, Mob mob) {
        return mob.getTarget() == c.wolf && !owner.isDead() && !owner.isSneaking()
            && !c.app.combat.urgency.tracked(c.ownerId);
    }

    boolean recentSwitch(long now, long left) {
        return previous != null && now - previousAt <= 80 && now - previousAt >= 18
            && now - biteAt <= 20 && left >= 4 && left <= 17;
    }

    /** While recovering from a bite, keep a shoulder clear of the last opponent. The pack
     * still decides whom to engage. Never skip a ready bite or a rescue of the player. */
    boolean returning(Companion c, LivingEntity target, Location from, long now) {
        long left = c.nextAttack - now;
        if (!recentSwitch(now, left) || !(target instanceof Mob current) || !c.app.cfg.meleeEntry
                || c.app.combat.urgency.tracked(c.ownerId) || SpearSpace.active(current)
                || PiglinGuard.applies(c, current) || !MeleeEntry.ground(c, current)
                || !(Bukkit.getEntity(previous) instanceof Mob old) || old.getWorld() != from.getWorld()
                || old.getTarget() != c.wolf || old.isDead() || !old.isValid() || !MeleeEntry.melee(old)
                || old.isInsideVehicle() || SpearSpace.active(old) || old.isInWater() || old.isInLava()
                || c.app.dummies.ownerIdOf(old) != null) return false;
        double dx = from.getX() - old.getX(), dz = from.getZ() - old.getZ();
        double gap = Math.hypot(dx, dz);
        if (gap < .15 || gap > 3.4 || Math.abs(old.getY() - from.getY()) > .6
                || !c.wolf.hasLineOfSight(old)) return false;
        Player owner = c.owner();
        if (owner == null || owner.getWorld() != from.getWorld() || MeleeEntry.pressing(current, owner)) return false;
        // With other defenders nearby, keep the line unless this wolf itself is outnumbered.
        if (!c.solo && c.app.combat.urgency.hunt(c.wolf).count() < 2) return false;
        Vector velocity = old.getVelocity().subtract(c.wolf.getVelocity());
        double closing = (dx * velocity.getX() + dz * velocity.getZ()) / gap;
        double margin = margin(dx, dz, old.getWidth(), c.wolf.getWidth());
        if (margin > .1 + Math.min(left - 2, 7) * Math.clamp(1.65 * closing, .08, .24)) return false;

        // Prefer the short axis-aligned exit. If the other pursuer is there, slide along
        // the first one's shoulder instead of backing into the second attack box.
        double x = Math.abs(dx) >= Math.abs(dz) ? Math.signum(dx) : 0;
        double z = x == 0 ? Math.signum(dz) : 0;
        var other = current != old ? current : Bukkit.getEntity(bitten);
        if (other instanceof Mob m && m.isValid() && !m.isDead() && m.getWorld() == from.getWorld()
                && m.getTarget() == c.wolf && from.distanceSquared(m.getLocation()) < 16 && c.wolf.hasLineOfSight(m)) {
            double ox = from.getX() - m.getX(), oz = from.getZ() - m.getZ();
            if (ox * x + oz * z < 0) {
                double turn = oz * x - ox * z >= 0 ? 1 : -1;
                double oldX = x;
                x = .55 * x - .83 * turn * z;
                z = .55 * z + .83 * turn * oldX;
                if (margin(ox + x, oz + z, m.getWidth(), c.wolf.getWidth()) < 0) return false;
            }
        }
        if (!MeleeEntry.step(c, owner, from, x, z, Pace.WALK)) return false;
        c.observation.move(CombatObservation.Move.EVADE, target, now);
        c.observation.defense(Defense.RETURNING, now);
        return true;
    }

    static boolean pursuit(Companion c, LivingEntity enemy, Player owner) {
        return c.app.cfg.meleeEntry && !c.app.cfg.hitboxMeshCombat && enemy instanceof Mob m
            && owner != null && owner.getWorld() == c.wolf.getWorld() && !owner.isDead()
            && !c.paused && !c.transferring && c.free() && c.sitHome == null && !c.diving.active
            && !c.motion.airborne() && !c.wolf.isInWater() && !c.wolf.isInLava() && c.wolf.getFireTicks() <= 0
            && (!c.shoved.on(c.wolf, c.app.time) || SpearSpace.active(m)) && !MeleeEntry.dodging(c, c.app.time)
            && m.getTarget() == c.wolf && m.getWorld() == c.wolf.getWorld() && m.isValid() && !m.isDead()
            && !m.isInWater() && !m.isInLava() && MeleeEntry.melee(m)
            && (!m.isInsideVehicle() || SpearSpace.active(m) && SpearSpace.mounted(m))
            && !c.hasNearbyHostilePlayer(24) && c.app.dummies.ownerIdOf(m) == null
            && !c.app.dummies.isDummy(c.ownerId) && c.wolf.hasLineOfSight(m);
    }

    /** Pressure must already have failed. Only consider a single live pursuer the wolf
     * cannot survive another hit from. Never take a fight back to a nearby owner. */
    Mob rescue(Companion c, Player p) {
        long now = c.app.time;
        double hp = c.wolf.getHealth() + c.wolf.getAbsorptionAmount();
        if (!c.app.cfg.emergencyRescue || !c.app.cfg.adaptive || !c.app.cfg.meleeEntry
                || !c.retreating || hp > .25 * c.maxHP() || hp > damage || now - hitAt > 40
                || p.isGliding() || p.isFlying() || p.isInLava() || p.isSneaking() || p.getFallDistance() > 1
                || p.getNoDamageTicks() > 0 || WingLanding.worn(p) || WingLanding.waiting(p, now)
                || c.app.combat.urgency.tracked(c.ownerId) || !c.pressure.failed(c.wolf, now)
                || !(c.pressure.threat(c.wolf, now) instanceof Mob hunter)
                || !hunter.getUniqueId().equals(attacker) || SpearSpace.armed(hunter) || !pursuit(c, hunter, p)) return null;
        var hunt = c.app.combat.urgency.hunt(c.wolf);
        if (hunt.count() != 1 || hunt.closest() != hunter) return null;
        Location at = c.wolf.getLocation(), threat = hunter.getLocation(), home = p.getLocation();
        if (at.distanceSquared(threat) > 3.2 * 3.2 || Math.abs(home.getY() - threat.getY()) > 2
                || Step.horizontal(home, threat) < 8 * 8 || Step.horizontal(home, at) < 7 * 7) return null;
        Vector drift = p.getVelocity().setY(0).multiply(6);
        if (Step.horizontal(home.clone().add(drift), threat) < 8 * 8) return null;
        return hunter;
    }

    // Keep the full segment between the pursuer and the landing away from the owner.
    static boolean safeFlank(double mx, double mz, double x, double z) {
        double dx = mx - x, dz = mz - z;
        double gap = Math.hypot(dx, dz);
        if (gap < 4.5 || gap > 9 || gap + 1.5 > Math.hypot(mx, mz)) return false;
        double t = Math.clamp(-(x * dx + z * dz) / (gap * gap), 0, 1);
        return Math.hypot(x + t * dx, z + t * dz) >= 3.75;
    }

    /** When backed into a dead end, try the open shoulder after real knockback
     * has finished. Never steer into a second blind alley. */
    Location opening(Companion c, Mob hunter, Location at, Location enemy, Location home, Urgency.Hunt hunt) {
        if (hunt.count() != 1 || hunt.closest() != hunter || c.app.combat.urgency.tracked(c.ownerId)
                || !hunter.getUniqueId().equals(attacker) || c.app.time - hitAt > 16
                || c.wolf.getHealth() + c.wolf.getAbsorptionAmount() > Math.min(2 * damage, .5 * c.maxHP())
                || !c.wolf.isOnGround() || !Manners.pocket(at) || at.distanceSquared(enemy) > 2.56
                || Step.horizontal(home, at) < 4) return null;
        double angle = Math.atan2(enemy.getZ() - at.getZ(), enemy.getX() - at.getX());
        double axis = Math.rint(angle * 2 / Math.PI) * Math.PI / 2;
        for (double dir : new double[]{angle + Math.PI / 4, angle - Math.PI / 4,
                angle + Math.toRadians(20), angle - Math.toRadians(20), angle, axis}) {
            double x = Math.cos(dir), z = Math.sin(dir);
            if ((at.getX() - home.getX()) * x + (at.getZ() - home.getZ()) * z < 0) continue;
            Location to = at.clone().add(5 * x, 0, 5 * z).toBlockLocation().add(.5, 0, .5);
            if (Step.horizontal(home, to) > 13 * 13 || !Traversal.loaded(to) || !Landing.platform(to)
                    || Manners.pocket(to) || c.hazardAt(to) || !c.motion.safeCombatPath(at, to)
                    || !Footing.clear(at, to) || c.wolf.collidesAt(to)
                    || !c.wolf.hasLineOfSight(to.clone().add(0, .5, 0))) continue;
            return to;
        }
        return null;
    }

    /** Wait between runs rather than lose the chase and leave the owner alone with the mob. */
    boolean hold(Companion c, Mob mob, Location from, Location home, Urgency.Hunt hunt) {
        long now = c.app.time;
        boolean watchingNow = mob.getUniqueId().equals(watching) && now - watchAt <= 1;
        boolean spear = SpearSpace.active(mob);
        double distance = from.distanceSquared(mob.getLocation());
        if (hunt.count() != 1 || hunt.closest() != mob || !c.wolf.isOnGround()
                || !c.retreating && !(spear && c.pressure.fleeing(now))
                || Step.horizontal(from, home) < 25 || Math.abs(from.getY() - mob.getY()) > 1.5
                || c.app.combat.urgency.tracked(c.ownerId)
                || distance < (watchingNow ? 25 : 49)
                || !Landing.platform(from) || c.hazardAt(from)) return false;
        if (spear && SpearSpace.clearance(home.getX() - mob.getX(), home.getZ() - mob.getZ(),
                from.getX() - mob.getX(), from.getZ() - mob.getZ()) < 3.85) return false;
        if (spear && distance < 8 * 8 && SpearSpace.unsafeToWait(c, mob)) return false;
        watching = mob.getUniqueId();
        watchAt = now;
        c.observation.defense(Defense.HOLD, now);
        return true;
    }

    /** Compare the first strides as well as the destination. Even a long diagonal can end
     * the next few ticks inside both axes of the attack box. */
    record Flight(double dx, double dz, double vx, double vz, double width, double wolfWidth,
                  boolean restart, boolean critical, boolean spear) {
        // Only the first turn near the owner needs more room. Farther out the ordinary
        // leash keeps the pursuer engaged and leaves a way back for a rescue.
        boolean tightTurn(double ownerSq, double enemySq) {
            return !spear && critical && ownerSq <= 6 * 6 && enemySq < 2.5 * 2.5;
        }

        // A long path around a charger can still begin with a head-on stride.
        double inwardCost(Location from, Location to, double enemySq) {
            double x = to.getX() - from.getX(), y = to.getY() - from.getY(), z = to.getZ() - from.getZ();
            double projection = (x * dx + z * dz) / Math.max(.01, Math.sqrt(enemySq * (x*x + y*y + z*z)));
            return 75 * Math.max(0, .5 - projection);
        }

        double score(Location from, Location to, Location owner) {
            double x = to.getX() - from.getX(), z = to.getZ() - from.getZ();
            double length = Math.hypot(x, z);
            if (length < .1) return 0;
            double stride = Math.min(.85, length) / length;
            double clearance = margin(dx + vx + x * stride, dz + vz + z * stride, width, wolfWidth);
            double bonus = Math.clamp(clearance, -.9, .95) * (restart || critical ? 37 : 20);
            if (owner != null) {
                double ox = owner.getX() - from.getX(), oz = owner.getZ() - from.getZ();
                double t = Math.clamp((x * ox + z * oz) / (length * length), 0, 1);
                double pass = Math.hypot(ox - t * x, oz - t * z);
                if (spear) {
                    bonus += SpearSpace.route(dx, dz, ox, oz, x, z, stride, pass);
                } else if (t > 0 && pass < 1) bonus -= (1 - pass) * (critical || restart ? 12 : 26);
            }
            return bonus;
        }
    }

    Flight flight(Companion c, Mob mob, Location from, Location enemy) {
        double d2 = from.distanceSquared(enemy);
        boolean spear = SpearSpace.active(mob);
        if (d2 > (spear ? 18 * 18 : 16)
                || Math.abs(from.getY() - enemy.getY()) > (spear && mob.isInsideVehicle() ? 1.95 : 1.25)) return null;
        Vector own = c.wolf.getVelocity(), threat = mob.getVelocity();
        boolean restart = restarting(mob, c.app.time);
        double dx = from.getX() - enemy.getX(), dz = from.getZ() - enemy.getZ();
        double advance = Math.min(1.15, ThreatCheck.attr(mob, Attribute.MOVEMENT_SPEED) * 3.0)
            / Math.max(.1, Math.hypot(dx, dz));
        return new Flight(dx, dz, own.getX() - threat.getX() - advance * dx,
            own.getZ() - threat.getZ() - advance * dz, mob.getWidth(), c.wolf.getWidth(), restart,
            mob.getUniqueId().equals(attacker) && c.app.time - hitAt <= 60 && c.wolf.getHealth() <= damage * 1.12 + .5, spear);
    }
}
