package dev.trailfang;

import dev.trailfang.CombatObservation.Defense;
import io.papermc.paper.datacomponent.DataComponentTypes;
import org.bukkit.Location;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/** The downward component of a charge can dominate the impact. Leave the line
 * before ordinary pursuit starts, including when the attacker is after someone else. */
final class SpearFall {
    private SpearFall() {}

    // Estimate the first tick at which the descending shaft may sweep the wolf.
    // This is a warning horizon, never a hit test.
    static int approach(double height, double vy) {
        if (vy >= -.18 || height < .25) return -1;
        for (int t = 0; t <= 12; t++) {
            if (height <= 1.8 - vy) return t;
            height += vy;
            vy = (vy - .08) * .98;
        }
        return -1;
    }

    static boolean dodge(Companion c, Player owner, Location at) {
        if (!c.app.cfg.meleeEntry || c.app.cfg.hitboxMeshCombat || owner == null
                || owner.getWorld() != at.getWorld() || !c.wolf.isOnGround()) return false;
        for (Mob mob : c.app.hazards.spears(at)) {
            if (!mob.isValid() || mob.isDead() || mob.isInsideVehicle() || mob.isOnGround()
                    || mob.getWorld() != at.getWorld() || !SpearSpace.active(mob)) continue;
            Vector v = mob.getVelocity();
            double rise = mob.getY() - at.getY();
            if (rise < 1.2 && v.getY() > -.45 && mob.getNoDamageTicks() > 0) continue;
            int ticks = approach(rise, v.getY());
            if (ticks < 0) continue;
            var item = mob.getActiveItem().getData(DataComponentTypes.KINETIC_WEAPON);
            if (item == null || item.damageConditions() == null
                    || mob.getActiveItemUsedTime() + ticks + 2 < item.delayTicks()) continue;
            double dx = at.getX() - mob.getX() - (ticks+1)*v.getX();
            double dz = at.getZ() - mob.getZ() - (ticks+1)*v.getZ();
            double gap = Math.hypot(dx, dz);
            if (gap > 4.6 || c.sitHome != null || !c.free() || c.paused || c.transferring
                    || c.motion.airborne() || c.diving.active || c.intercept != null || c.wolf.isInWater()
                    || c.wolf.isInLava() || c.wolf.getFireTicks() > 0 || MeleeEntry.dodging(c,c.app.time)
                    || c.shoved.on(c.wolf, c.app.time) || c.hasNearbyHostilePlayer(24)
                    || c.app.dummies.isDummy(c.ownerId) || c.app.dummies.ownerIdOf(mob) != null
                    || !c.wolf.hasLineOfSight(mob)) continue;

            var window = SpearSpace.read(c, mob);
            if (window != null) c.observation.spear(mob, c.app.time, window);
            // Cross the shaft first. A radial move alone can keep us directly under the tip.
            // A falling attacker can turn its head every tick. Keep going to the
            // same side instead of oscillating when the observed ray catches up.
            if (gap > .15) {
                double rx = dx / gap, rz = dz / gap;
                Vector speed = c.wolf.getVelocity();
                double drift = rx*speed.getZ()-rz*speed.getX();
                double ox = owner.getX()-at.getX(), oz = owner.getZ()-at.getZ();
                int turn = Math.abs(drift) > .035 ? drift < 0 ? -1 : 1 : rx*oz < rz*ox ? 1 : -1;
                double out = gap < 1.42 ? -.52 : 2.25;
                double ax = rx*out - rz*turn, az = rz*out + rx*turn;
                if (PiglinGuard.walk(c,owner,mob,at,ax,az,Defense.DROP)
                    || PiglinGuard.walk(c,owner,mob,at,rx*out + rz*turn,rz*out - rx*turn,Defense.DROP)) return true;
            }
            Vector look = mob.getEyeLocation().getDirection();
            double x = -look.getZ(), z = look.getX(), norm = Math.hypot(x, z);
            if (norm < .08) {
                x = gap > .1 ? dx/gap : 1;
                z = gap > .1 ? dz/gap : 0;
            } else {
                x /= norm;
                z /= norm;
            }
            int side = dx*x + dz*z >= 0 ? 1 : -1;
            if (PiglinGuard.walk(c, owner, mob, at, x*side, z*side, Defense.DROP)
                    || gap > .12 && PiglinGuard.walk(c, owner, mob, at, dx, dz, Defense.DROP)
                    || PiglinGuard.walk(c, owner, mob, at, -x*side, -z*side, Defense.DROP)) return true;
        }
        return false;
    }
}
