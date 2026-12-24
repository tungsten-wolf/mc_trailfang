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
        if(!CloseRange.crosses(x,z,back.getX()-a.getX(),back.getZ()-a.getZ(),.395))return back;
        double angle=Math.atan2(x*fz-z*fx,x*fx+z*fz);
        double sweep=Math.min(1.33,Math.acos(Math.clamp(.47/d,0,1))+.41);
        angle+=hand*sweep;
        double r=d>1.30?.96:.65, u=r*Math.cos(angle),v=r*Math.sin(angle);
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

    // Plan a lateral displacement, not a repeated timer. The first
    // shoulder is random even if the opponent is turning along with us.
    // Only our own horizontal progress pays down the requested distance.
    private double ox,oz,tx,tz,width,slant,entry;
    private void cut(Pack.State s,Location a,double x,double z,double d,long t) {
        side=side==0?(s.random.nextBoolean()?1:-1):-side;
        boolean fake=s.random.nextDouble()<.28;
        width=fake?.63+s.random.nextDouble()*.62:1.48+s.random.nextDouble()*1.44;
        slant=fake?1.05+s.random.nextDouble()*.62:1.44+s.random.nextDouble()*.96;
        // Remain diagonal through sword reach. Straightening at four
        // blocks gave a tracking player a long, nearly stationary bearing.
        entry=1.15+s.random.nextDouble()*.42;
        tx=side*z/d;tz=-side*x/d;
        ox=a.getX();oz=a.getZ();
        turn=t+(fake?4+s.random.nextInt(3):7+s.random.nextInt(6));
    }

    private static Location approach(Location a,double x,double z,double d,double slope,int hand) {
        double run=1.61/Math.hypot(1,slope);
        double slip=run*slope*hand;
        return a.clone().add((-run*x+slip*z)/d,0,(-run*z-slip*x)/d);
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
        // Switch to the shoulder just outside the bite. Preserve a
        // recent contact while the player and wolf push one another.
        boolean near=d<1.80 || t-touch<=10 && d<2.86;
        double leaving=s.duel.openingRate(a,b,t);
        double along=(a.getX()-ox)*tx+(a.getZ()-oz)*tz;
        if(near) {
            // Once close, take the inside shoulder. Do not reverse to
            // chase a noisy change in yaw while approaching from the front.
            if(side==0 || Math.abs(cross)>.29 && ahead<d*.86)side=cross>0?1:-1;
            turn=t;
        } else if(side==0 || d>=4.17 && (t>=turn || along>=width))cut(s,a,x,z,d,t);
        for(int i=0;i<3;i++) {
            int hand=i==1?-side:side;
            Location step;
            if(near) {
                if(i==2)break;
                step=shoulder(a,b,x,z,d,fx,fz,hand);
            } else {
                // Vary the size of each juke outside contact, then drive
                // through the last step. No long circle outside bite range.
                double slope=i==2?.18:ahead<0?.19:d<4.17?entry:slant;
                if(leaving>.09)slope=Math.min(slope,Math.max(.75,1.76-3.9*leaving));
                step=approach(a,x,z,d,slope,hand);
            }
            if(!free(c,s,p,a,step))continue;
            double error=Math.sqrt(OwnerIntent.horizontalSquared(a,step));
            double speed=Math.min(c.app.cfg.chaseSpeed,near?Math.clamp(error*2.45,.52,1.34):1.34);
            if(!Precision.steer(w,step,speed))return false;
            if(i==1){side=hand;turn=t+4;tx=-tx;tz=-tz;ox=a.getX();oz=a.getZ();}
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
