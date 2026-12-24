package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.util.Vector;

/** A swordsman who strikes from the waterside and steps back wins the
 * exchange whenever the wolves come one at a time. After two unanswered
 * strikes there, the pack of one owner waits outside the blade together. */
final class ShoreKite {
    private static final int MEMORY=240, HOLD=70, PRESS=70;
    private int hits;
    private long last=-9999,until=-1,next=-1;

    /** Water within three blocks on the level of the feet, or one below. */
    static boolean beside(Location at) {
        if(!Traversal.loaded(at))return false;
        if(ShoreApproach.water(at) || ShoreApproach.near(at))return true;
        for(int r=2;r<=3;r++)for(int i=0;i<8;i++) {
            double a=Math.PI*i/4;
            var q=at.clone().add(Math.cos(a)*r,0,Math.sin(a)*r);
            if(Traversal.loaded(q) && (ShoreApproach.water(q) || ShoreApproach.water(q.clone().subtract(0,1,0))))return true;
        }
        return false;
    }

    void struck(Player p,Wolf w,long t) {
        if(!beside(p.getLocation()))return;
        if(t-last>MEMORY || t<last)hits=0;
        if(t!=last)hits++;
        last=t;
        // The wait is bounded for the whole pack at once. Resolve counts per
        // wolf and would send them in one after another, which is the trap.
        if(hits>=2 && t>=next) {until=t+HOLD;next=until+PRESS;}
    }

    // One answer is not a won exchange, but it is a reason to go on.
    void bite(long t) {
        hits=Math.max(0,hits-2);
        if(hits<2)until=t;
    }

    boolean active(long t) { return t<until; }

    /** Wait just outside the blade, on dry ground, and go in together. */
    boolean hold(Companion c,Pack.State s,Pack.History h,Player p,Location a,Location b,Vector radial,
                 Pathfinder nav,long t,double d,double bite) {
        var w=c.wolf;
        if(!active(t) || d<=bite || w.isInWater() || !w.isOnGround() || p.isBlocking() || !beside(b) ||
                Math.abs(a.getY()-b.getY())>2 || c.ownerSneaking() || Reputation.intervening(c) ||
                h.tactics.opening(p,t) || !Disengage.eligible(c,s,p,a,false) ||
                !BiteWindow.armed(c,s,p,a,t) && c.nextAttack<=t)return false;
        double reach=BiteWindow.reach(p);
        if(d>reach+2.6 || c.resolve.showingBack(p.getUniqueId(),a,t))return false;
        c.resolve.inFormation(t);
        // Room to stop, and for the player's next step.
        if(Hunt.inReach(c,p,a,.55)) {
            for(double turn:new double[]{0,.56,-.56,1.08,-1.08}) {
                var q=a.clone().add(radial.clone().rotateAroundY(turn).multiply(1.6));
                if(!AfterRetreat.pad(c,s,p,a,q,t) || !Bank.land(a,q) || Hunt.inReach(c,p,q,.2) ||
                        Traversal.across(c,a,q)==null || Evasion.crowd(c,q,t)>=.86)continue;
                return s.support.guard(c,s,p,a,q,nav,t);
            }
            return false;
        }
        if(!Stride.dry(c,p,a,null) || !Perch.guardRoom(c,a) || c.hazardAt(a))return false;
        s.stride.reset();s.precision.fine.clearGuide();
        s.next=0;s.flank=s.avoiding=false;
        Pack.hold(s,nav);
        w.lookAt(p,30,25);
        return Precision.steer(w,a,Pace.WALK);
    }
}
