package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/** Opt-in comparison for an operator-tagged sparring wolf. This is a
 * movement policy. Contact, damage and recovery are still vanilla goals. */
final class RushTrial {
    static final String TAG="trailfang.rush";
    private Location goal;
    private long last=-100, turn=-100, touch=-100;
    private int side;

    void reset() {
        goal=null; last=turn=touch=-100; side=0;
    }

    // Coordinates are in the player's yaw plane. Pitching straight down
    // must not erase the rear direction. Angular subgoals keep the chord
    // from pointing straight through the other body during a fast turn.
    static Location rear(Location b,double y) {
        double yaw=Math.toRadians(b.getYaw());
        return b.clone().add(.5*Math.sin(yaw),y-b.getY(),-.5*Math.cos(yaw));
    }

    private static Location shoulder(Location a,Location b,double x,double z,double d,
                                     double fx,double fz,int hand) {
        var back=rear(b,a.getY());
        if(!CloseRange.crosses(x,z,back.getX()-a.getX(),back.getZ()-a.getZ(),.49))return back;
        double angle=Math.atan2(x*fz-z*fx,x*fx+z*fz);
        double sweep=Math.min(1.32,Math.acos(Math.clamp(.57/d,0,1))+.36);
        angle+=hand*sweep;
        double r=.83, u=r*Math.cos(angle),v=r*Math.sin(angle);
        return b.clone().add(fx*u+fz*v,a.getY()-b.getY(),fz*u-fx*v);
    }

    private static boolean free(Companion c,Pack.State s,Player p,Location at,Location point) {
        if(!Traversal.loaded(point) || !Stride.inside(c,p,point) || !Bypass.within(c,point) ||
                !Perch.guardRoom(c,point) || c.hazardAt(point) || Landing.touchesSculk(point) ||
                s.survey.rejected(at,point) || s.enemy(p.getUniqueId()).tactics.trapCost(point,c.app.time)>0 ||
                !c.motion.safeCombatPath(at,point))return false;
        if(OwnerIntent.horizontalSquared(at,point)<.0025)return true;
        var floor=Traversal.across(c,at,point);
        if(floor==null || Math.abs(floor.getY()-at.getY())>.04)return false;
        double length=Math.sqrt(OwnerIntent.horizontalSquared(point,at));
        var brake=point.clone().add((point.getX()-at.getX())*.40/length,0,(point.getZ()-at.getZ())*.40/length);
        return Traversal.loaded(brake) && Stride.inside(c,p,brake) && Perch.guardRoom(c,brake) &&
                !c.hazardAt(brake) && !Landing.touchesSculk(brake) && Traversal.across(c,point,brake)!=null &&
                c.motion.safeCombatPath(point,brake);
    }

    private boolean steer(Companion c,Pack.State s,Player p,Location a,Location b,long t,double bite) {
        var w=c.wolf;
        if(w.isInWater() || p.isInWater() || Math.abs(a.getY()-b.getY())>1.32 ||
                !Disengage.eligible(c,s,p,a,false) || c.diving.active || c.ownerSneaking() ||
                c.reflex.leads(t) || Reputation.intervening(c) || !Evasion.threat(c,p,a) ||
                !Evasion.visible(c,p) || c.hazardAt(a))return false;
        double x=a.getX()-b.getX(),z=a.getZ()-b.getZ(),d=Math.hypot(x,z);
        if(d>9 || d<.001)return false;
        if(t-last>4 || t<last)reset();
        double yaw=Math.toRadians(b.getYaw()),fx=-Math.sin(yaw),fz=Math.cos(yaw);
        double cross=x*fz-z*fx,ahead=x*fx+z*fz;
        if(a.distanceSquared(b)<=bite*bite)touch=t;
        boolean near=d<2.23 || t-touch<=10 && d<3.05;
        if(side==0) {
            side=Math.abs(cross)>.15?(cross>0?1:-1):s.random.nextBoolean()?1:-1;
            turn=t+4+s.random.nextInt(3);
        }
        if(near) {
            if(Math.abs(cross)>.21 && ahead<d*.82)side=cross>0?1:-1;
        } else if(t>=turn && d>3.15) {
            // A short cut across the line of sight followed by a planted
            // shoulder. A tick-by-tick coin flip would cancel the motion.
            side=Math.abs(cross)>.43 && ahead>0?(cross>0?1:-1):-side;
            turn=t+4+s.random.nextInt(3);
        }
        for(int i=0;i<2;i++) {
            int hand=i==0?side:-side;
            Location step;
            if(near) {
                step=shoulder(a,b,x,z,d,fx,fz,hand);
            } else {
                double forward=Math.min(1.35,d-1);
                double slip=hand*(ahead<0?.12:d>5?.46:d>3.18?.91:.63);
                step=a.clone().add((-forward*x+slip*z)/d,0,(-forward*z-slip*x)/d);
            }
            if(!free(c,s,p,a,step))continue;
            double error=Math.sqrt(OwnerIntent.horizontalSquared(a,step));
            double speed=Math.min(c.app.cfg.chaseSpeed,near?Math.clamp(error*2.45,.52,1.34):1.34);
            if(!Precision.steer(w,step,speed))return false;
            if(i>0){side=hand;turn=t+5;}
            goal=step;
            return true;
        }
        return false;
    }

    boolean move(Companion c,Pack.State s,Player p,Location a,Location b,Pathfinder nav,long t,double bite) {
        if(!steer(c,s,p,a,b,t,bite)){reset();return false;}
        s.stride.reset();s.precision.fine.clearGuide();
        Pack.hold(s,nav);
        s.goal=goal;s.next=0;s.avoiding=s.flank=false;
        last=t;
        return true;
    }

    void carry(Companion c,Pack.State s,Player p,long t) {
        if(t!=last+1 || goal==null || s.goal!=goal || !s.controlling || s.avoiding ||
                !p.getUniqueId().equals(s.foe) || c.wolf.getPathfinder().hasPath() ||
                !c.wolf.getScoreboardTags().contains(TAG) || c.onUrgentMission())return;
        var b=p.getLocation();
        if(Pack.protectOwner(c,s.enemy(s.foe),c.owner(),b,s.intent,t))return;
        if(steer(c,s,p,c.wolf.getLocation(),b,t,Tactics.meleeReach(c.wolf.getWidth(),p.getWidth())))
            s.goal=goal;
    }
}
