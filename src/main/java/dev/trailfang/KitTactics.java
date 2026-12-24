package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.util.Vector;

/** Small, local preferences in the same units as the existing candidate
 * scores. They grant no permission to fight, move, or inflict damage. */
final class KitTactics {
    private KitTactics() {}

    static boolean fit(Companion c,Vitals v,long t) {
        return !c.retreating && c.kite==null && c.escape==null && !c.diving.active &&
                !c.restricted && !v.freshHit(t) && !v.fragile && v.exposure<.55 &&
                c.wolf.getHealth()>c.maxHP()*Math.max(.45,c.app.cfg.retreat);
    }

    // A tough wolf can cover the front without taking free hits. Keep a
    // quick runner free for the detour, and a strong bite for the cut-in.
    static double screen(Companion c,long t) {
        WolfGear g=Pack.state(c).gear;
        if(!g.special())return 0;
        Vitals v=Vitals.of(c);
        if(!fit(c,v,t))return 0;
        if(g.resistance>0)return -.85-.52*g.resistance;
        if(g.sprint>0)return .35+Math.clamp((v.speed-1)*4,0,1.35);
        return .4+.26*g.bite;
    }

    // Discount the distance a helper can actually save. A nearby ready bite
    // wins an open shoulder. A frontal interception favours push resistance.
    static double relief(Companion c,Vitals v,Location at,Location center,Vector front,long t) {
        WolfGear g=Pack.state(c).gear;
        if(!g.special() || !fit(c,v,t))return 0;
        double distance=at.distance(center);
        double facing=Hunt.along(at,center,front)/Math.max(.1,distance);
        double run=Math.max(0,distance-1.45);
        double wait=Math.max(0,c.nextAttack-t);
        if(g.sprint>0) {
            double bonus=WolfGear.sprintBonus(g.sprint);
            double gain=Math.min(1.8,run*Math.clamp(1-1/v.speed,0,bonus/(1+bonus)));
            return Math.min(gain,Math.max(0,run-Pace.GRASS*wait));
        }
        if(g.resistance>0)return facing>.60?.30+.32*g.resistance:.06*g.resistance;
        double ready=Math.clamp(1-(wait-run/Pace.progress(v.speed))/6,0,1);
        return ready*Math.clamp((6.5-distance)/2.5,0,1)*(facing<.60?.48+.30*g.bite:.15*g.bite);
    }

    static double flank(Companion c,long t) {
        WolfGear g=Pack.state(c).gear;
        if(!g.special())return 0;
        Vitals v=Vitals.of(c);
        if(!fit(c,v,t))return 0;
        return g.sprint>0?Math.clamp((v.speed-1)*4,0,1.35):.15*g.bite-.20*g.resistance;
    }
}
