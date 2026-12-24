package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.util.Vector;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;

/** A short estimate from visible footsteps, specific to one wolf and one foe. */
final class Duel {
    private long sample = -1, movedAway = -100;
    private double x,z,dx,dz;
    private int consistent;
    boolean shield;

    void reset() {
        sample = -1;
        movedAway = -100;
        dx = dz = 0;
        consistent = 0;
        shield = false;
    }

    void observe(Location at, long tick, boolean visible) {
        if (!visible) { reset(); return; }
        long elapsed = tick - sample;
        if (sample >= 0 && elapsed >= 0 && elapsed < 2) return;
        if (sample < 0 || elapsed <= 0 || elapsed > 6) {
            reset();
        } else {
            double vx = (at.getX()-x)/elapsed, vz = (at.getZ()-z)/elapsed;
            double speed = Math.hypot(vx,vz);
            // Discard a jump in position or sudden knockback. Two agreeing
            // samples are needed, and a turn cancels an existing estimate.
            if (speed < .075 || speed > .38) {
                if(speed>.38)movedAway=-100;
                consistent = 0;
                dx = dz = 0;
            } else {
                boolean agrees = consistent>0 && vx*dx+vz*dz > .82*speed*Math.hypot(dx,dz);
                consistent = agrees ? 2 : 1;
                dx = agrees ? .4*dx+.6*vx : vx;
                dz = agrees ? .4*dz+.6*vz : vz;
            }
        }
        sample = tick;
        x = at.getX();
        z = at.getZ();
    }

    // Compare the speed of the visible opponent along the line of
    // pursuit, not the avatar's facing or total speed when strafing.
    double openingRate(Location from,Location target,long tick) {
        if(consistent<2 || tick<sample || tick-sample>2)return 0;
        double x=target.getX()-from.getX(),z=target.getZ()-from.getZ();
        double gap=Math.hypot(x,z);
        return gap<.01?0:(x*dx+z*dz)/gap;
    }

    // Same two agreeing observations as openingRate, projected onto the
    // positive lateral direction used by the sparring approach.
    double lateralRate(Location from, Location target, long tick) {
        if (consistent < 2 || tick < sample || tick - sample > 2) return 0;
        double x = from.getX()-target.getX(), z = from.getZ()-target.getZ();
        double gap = Math.hypot(x,z);
        return gap < .01 ? 0 : (dx*z - dz*x)/gap;
    }

    void rememberRetreat(long tick) { movedAway=tick; }

    boolean recentRetreat(long tick) {
        return tick>=movedAway && tick-movedAway<=12 && tick>=sample && tick-sample<=2;
    }

    // Predict only lateral movement, never divert the wolf away from a closing foe.
    Vector lead(Vector radial, double gap) {
        if (consistent < 2 || gap < 2.8 || gap > 10) return null;
        double lateral = dx*radial.getZ()-dz*radial.getX();
        if (Math.abs(lateral)<.075) return null;
        double offset = Math.clamp(lateral * Math.min(4,gap*.8),-1.05,1.05);
        return new Vector(offset*radial.getZ(),0,-offset*radial.getX());
    }

    // The opponent must actually be moving backwards relative to their
    // facing, not just looking at the pack. Cap the prediction on fast turns.
    Vector retreat(Vector front, double gap) {
        if(consistent<2 || gap>14 || dx*front.getX()+dz*front.getZ()>-.062)return null;
        double speed=Math.hypot(dx,dz);
        if(speed<.075 || -(dx*front.getX()+dz*front.getZ())<speed*.56)return null;
        return new Vector(dx,0,dz).multiply(Math.min(1.45/speed,Math.clamp(gap*1.32,2.5,8)));
    }

    static double turn(double dot) {
        return Math.clamp(.45+Math.asin(Math.clamp(dot,-1,1)),.55,1.35);
    }

    // A frontal bite can wear down an actively raised shield even while
    // health damage is on cooldown. The goal still owns each wolf's timer.
    static boolean waitHit(Companion c, LivingEntity target, double facing, boolean solo) {
        // Combat.strike rejects this same lock. Waiting here avoids silently
        // spending an entire bite cooldown on a rejected attack.
        if (!PvpManeuvers.attack(c,target)) return true;
        if (!(target instanceof Player p)) return CombatRules.waitHit(c,target);
        if (p.isBlocking() && facing > .25) return false;

        // Paper rejects a weaker or equal hit BEFORE EntityDamageByEntityEvent.
        // The mineral and bite bonuses are added inside that event. Counting
        // them here would waste the entire interval without ever reaching it.
        int ticks=p.getNoDamageTicks(), maximum=p.getMaximumNoDamageTicks();
        if(maximum<=0 || ticks<=maximum/2)return false;
        var attack=c.wolf.getAttribute(Attribute.ATTACK_DAMAGE);
        float raw=attack==null?4f:(float)attack.getValue();
        return Alarm.waitHit(ticks,maximum,p.getLastDamage(),raw);
    }
}
