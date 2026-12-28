package dev.trailfang;

import dev.trailfang.CombatObservation.Defense;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Piglin;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/** A charge can hit any wolf along its path. Neither combatant's target decides
 * whether the wolf is in that path. Keep only a short turn in progress. */
final class SpearRun {
    // Bukkit ground velocities are after friction, in blocks per tick.
    enum Carrier {
        MOUNT(.11, .65, 3.45), PIGLIN(.088, .54, 3.1), FOOT(.05, .62, 3.1);

        final double minimum, width, reach;

        Carrier(double minimum, double width, double reach) {
            this.minimum = minimum;
            this.width = width;
            this.reach = reach;
        }

        boolean incoming(double ahead, double beside, double speed, boolean raised) {
            return speed >= (raised ? minimum : .155) && ahead >= (this == FOOT && raised ? .8 : .78)
                && ahead <= reach && Math.abs(beside) <= width;
        }
    }

    private record Charge(Mob mob, PiglinGuard.Line line, SpearSpace.Window window, boolean raised, double eta) {}

    private int charger;
    private double facingX, facingZ;
    private long started = -100, last = -100;

    // A wolf running the other way needs time to turn. It can finish that
    // turn for up to four ticks only while the same spear still comes at it.
    static boolean maintains(long age, long idle, double dot) {
        return idle == 1 && age > 0 && age <= 4 && dot > .88;
    }

    private boolean continuing(long now, Mob mob, PiglinGuard.Line line) {
        return charger == mob.getEntityId()
            && maintains(now-started, now-last, facingX*line.x() + facingZ*line.z());
    }

    private void remember(long now, Charge charge, boolean entering) {
        if (!continuing(now, charge.mob, charge.line)) {
            if (!entering) return;
            charger = charge.mob.getEntityId();
            started = now;
            facingX = charge.line.x();
            facingZ = charge.line.z();
        }
        last = now;
    }

    private Charge closest(Companion c, Location at) {
        Charge first = null;
        for (Mob mob : c.app.hazards.spears(at)) {
            if (!mob.isValid() || mob.isDead() || mob.getWorld() != at.getWorld()) continue;
            Entity mount = mob.getVehicle();
            Entity body = mount == null ? mob : mount;
            if (!body.isOnGround() || body.isInWater() || body.isInLava()
                    || Math.abs(body.getY() - at.getY()) > 1.15) continue;
            double dx = at.getX() - mob.getX(), dz = at.getZ() - mob.getZ();
            if (dx*dx + dz*dz > 16) continue;
            Vector v = body.getVelocity();
            double speed = Math.hypot(v.getX(), v.getZ());
            if (speed < .017) continue;
            // Even a slowing attacker must use its actual heading. Never let a
            // near-zero vector fall back to the direction from mob to wolf.
            var line = PiglinGuard.Line.of(dx, dz, v.getX()/speed, v.getZ()/speed);
            boolean raised = SpearSpace.active(mob);
            Carrier type = mount != null ? Carrier.MOUNT : mob instanceof Piglin ? Carrier.PIGLIN : Carrier.FOOT;
            if (!type.incoming(line.front(), line.side(), speed, raised)
                    && !(line.front() >= .85 && line.front() <= 3.7 && Math.abs(line.side()) < 1.2
                        && (!raised || speed >= .055) && continuing(c.app.time, mob, line))) continue;
            if (!raised && (!SpearSpace.armed(mob) || body.getTicksLived() < 2 || mob.getNoDamageTicks() > 10)) continue;
            var w = raised ? SpearSpace.read(c, mob) : null;
            if (w != null && (w.waitTicks() > 5 && speed < .155 || w.room() > 0 && line.front() < 1.1)) continue;
            if (!c.wolf.hasLineOfSight(mob) || c.app.dummies.ownerIdOf(mob) != null) continue;
            double eta = line.front() / speed;
            if (first == null || eta < first.eta) first = new Charge(mob, line, w, raised, eta);
        }
        return first;
    }

    // Leave space beyond the step for a second shove. Only inspect loaded terrain.
    static boolean shortRunway(Companion c, Location at, double x, double z) {
        Location reserve = at.clone().add(x, 0, z);
        return !Traversal.loaded(reserve) || !Landing.platform(reserve) || c.hazardAt(reserve);
    }

    private double bend(Companion c, Player owner, Location at, Charge charge, boolean entering) {
        var l = charge.line;
        var w = charge.window;
        double dx = owner.getX() - at.getX(), dz = owner.getZ() - at.getZ();
        double forward = l.x()*dx + l.z()*dz, across = l.x()*dz - l.z()*dx;
        double turn = 0;
        if (Math.abs(forward) < 5 && Math.abs(across) < 3 || charge.mob.isInsideVehicle()) {
            double sign = forward > 0 && Math.abs(across) > .35 ? -across : Math.abs(l.side()) > .08 ? l.side() : -across;
            turn = Math.copySign(w != null && w.speed() > 5 ? .54 : .62, sign);
        } else if (forward < -1 && dx*dx + dz*dz > 100 && c.canFight()) {
            turn = Math.copySign(w != null && w.speed() > 4 ? .31 : .64, across);
        }
        // After turning, ease towards the shoulder before the mount reaches the owner.
        if (charge.mob.isInsideVehicle() && forward > -2 && forward < 6 && Math.abs(across) < 3.5
                && l.approach(c.wolf.getVelocity()) >= .03) return Math.copySign(.7, turn);
        boolean ownerAhead = forward > .3 && forward < 2 && Math.abs(across) < 1.25;
        if (turn != 0 && !ownerAhead && (entering || continuing(c.app.time, charge.mob, l)))
            return Math.copySign(.18, turn);
        return turn;
    }

    /** Once clear of the charge, don't keep kiting one melee enemy while
     * another has a clear run at the owner. Preserve the pack's chosen target. */
    static boolean cover(Companion c, Mob hunter) {
        if (!(c.wolf.getTarget() instanceof Mob other) || other == hunter
                || !(other.getTarget() instanceof Player owner) || !c.ownedBy(owner)
                || other.getWorld() != owner.getWorld() || !other.isValid() || other.isDead()
                || (!SpearSpace.armed(hunter) && !SpearSpace.armed(other))
                || c.retreating || c.wolf.getHealth() < c.maxHP()*.5
                || owner.isSneaking() || !c.wolf.isOnGround() || !MeleeEntry.melee(other)
                || other.getLocation().distanceSquared(owner.getLocation()) > 9*9) return false;
        return MeleeSafety.pursuit(c, hunter, owner) && c.wolf.hasLineOfSight(other);
    }

    // Recheck the last threat when the ordinary escape timer expires.
    // A wounded wolf should not turn into the point to rejoin the owner.
    private static boolean recheck(Companion c, Player owner, Location at) {
        if (!c.piglin.recent(c.app.time) || c.wolf.getHealth() > .5*c.maxHP() || c.app.dummies.isDummy(c.ownerId)
                || c.hasNearbyHostilePlayer(24)) return false;
        for (Mob mob : c.app.hazards.spears(at)) {
            if (c.piglin.ranFrom(mob, c.app.time) && mob.isValid() && !mob.isDead()
                    && mob.getWorld() == at.getWorld() && c.app.dummies.ownerIdOf(mob) == null
                    && c.wolf.hasLineOfSight(mob) && c.piglin.peel(c, mob, owner, at)) return true;
        }
        return false;
    }

    boolean evade(Companion c, Player owner, Location at, boolean clear) {
        if (!c.app.cfg.meleeEntry || c.app.cfg.hitboxMeshCombat || owner == null
                || owner.getWorld() != at.getWorld() || !c.wolf.isOnGround() || c.sitHome != null
                || !c.free() || c.paused || c.transferring || c.motion.airborne() || c.diving.active
                || c.intercept != null || c.wolf.isInWater() || c.wolf.isInLava() || c.wolf.getFireTicks() > 0
                || MeleeEntry.dodging(c, c.app.time)) return false;
        Charge charge = closest(c, at);
        if (charge == null) return clear && recheck(c, owner, at);
        if (c.app.dummies.isDummy(c.ownerId) || c.hasNearbyHostilePlayer(24)
                || c.shoved.on(c.wolf, c.app.time) && !PiglinGuard.canRun(c, charge.mob)) return false;
        if (charge.window != null) c.observation.spear(charge.mob, c.app.time, charge.window);
        double x = charge.line.x(), z = charge.line.z();
        Vector velocity = c.wolf.getVelocity();
        boolean entering = x*velocity.getX() + z*velocity.getZ() < -.01 || !charge.raised;
        double turn = bend(c, owner, at, charge, entering);
        // Repeated low-speed contacts can still finish a wounded wolf.
        // Once running with the tip, gain a little space on the open side.
        if (!entering && charge.window != null && charge.window.waitTicks() <= 1
                && charge.mob instanceof Piglin && charge.mob.getTarget() == c.wolf
                && c.wolf.getHealth() <= c.maxHP()*.5 && charge.line.front() <= 2.95
                && Step.horizontal(at,owner.getLocation()) > 4*4) {
            double across = x*velocity.getZ()-z*velocity.getX();
            double side = Math.abs(charge.line.side()) > .17 ? charge.line.side()
                : Math.abs(across) > .025 ? across : turn;
            turn = Math.copySign(.68, side);
        }
        if (charge.mob instanceof Piglin && Step.horizontal(at, owner.getLocation()) > 13*13
                && shortRunway(c, at, x*6.4, z*6.4)) {
            double cross = x*(owner.getZ()-at.getZ()) - z*(owner.getX()-at.getX());
            if (Math.abs(cross) > 1.2) turn = Math.copySign(1, cross);
        }
        // Keep a positive component along the charge even on the two alternative paths.
        double side = Math.copySign(.78, turn == 0 ? charge.line.side() : turn);
        if (!PiglinGuard.walk(c, owner, charge.mob, at, x-z*turn, z+x*turn, Defense.RUN_WITH)
                && !PiglinGuard.walk(c, owner, charge.mob, at, x-z*side, z+x*side, Defense.RUN_WITH)
                && !PiglinGuard.walk(c, owner, charge.mob, at, x+z*side, z-x*side, Defense.RUN_WITH)) return false;
        remember(c.app.time, charge, entering);
        return true;
    }
}
