package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/** Opt-in comparison for an operator-tagged sparring wolf. This is a
 * movement policy. Contact, damage and recovery are still vanilla goals. */
final class RushTrial {
    static final String TAG="trailfang.rush";
    /** Ticks after its own bite in which a guard still counts as being in contact. */
    private static final int CONTACT=30;
    /** Ticks for which a guard keeps to ordinary combat once its table asks for that. */
    private static final int PLAIN=4;
    private Location goal;
    private long last=-100, turn=-100, touch=-100, plain=-100;
    private int side;
    private RushPolicy policy;
    private RushFormation formation;
    private RushCounter counter;

    /** Ordinary guards may borrow the footwork once they are in contact, never on the way there.
     * A straight run reaches an attacker before the owner is hit. Weaving arrives too late. */
    private static boolean guard(Companion c) {
        return c.app.cfg.contactFootwork && !c.wolf.getScoreboardTags().contains(TAG);
    }

    static boolean active(Companion c) {
        return c.app.cfg.contactFootwork || c.wolf.getScoreboardTags().contains(TAG);
    }

    void reset() {
        goal=null; last=turn=touch=-100; side=0;
        if (policy != null) policy.reset();
        if (formation != null) formation.reset();
    }

    // Coordinates are in the player's yaw plane. Pitching straight down
    // must not erase the rear direction. Angular subgoals keep the chord
    // from pointing straight through the other body during a fast turn.
    static Location rear(Location b,double y) {
        double yaw=Math.toRadians(b.getYaw());
        return b.clone().add(.5*Math.sin(yaw),y-b.getY(),-.5*Math.cos(yaw));
    }

    private static Location shoulder(Location a,Location b,double x,double z,double d,
                                     double fx,double fz,int hand,double width) {
        var back=rear(b,a.getY());
        if(!CloseRange.crosses(x,z,back.getX()-a.getX(),back.getZ()-a.getZ(),.395))return back;
        double angle=Math.atan2(x*fz-z*fx,x*fx+z*fz);
        double sweep=Math.min(1.33,Math.acos(Math.clamp(.47/d,0,1))+.41);
        angle+=hand*sweep;
        double r=Math.max(.53,(d>1.30?.96:.65)*width), u=r*Math.cos(angle),v=r*Math.sin(angle);
        return b.clone().add(fx*u+fz*v,a.getY()-b.getY(),fz*u-fx*v);
    }

    private static boolean free(Companion c,Pack.State s,Player p,Location at,Location point) {
        if(!Traversal.loaded(point) || NarrowLane.unsafe(point) || !Stride.inside(c,p,point) || !Bypass.within(c,point) ||
                !Perch.guardRoom(c,point) || c.hazardAt(point) || Landing.touchesSculk(point) ||
                s.survey.rejected(at,point) || s.enemy(p.getUniqueId()).tactics.trapCost(point,c.app.time)>0 ||
                !c.motion.safeCombatPath(at,point))return false;
        if(OwnerIntent.horizontalSquared(at,point)<.0025)return true;
        var floor=Traversal.across(c,at,point);
        if(floor==null || Math.abs(floor.getY()-at.getY())>.04)return false;
        double length=Math.sqrt(OwnerIntent.horizontalSquared(point,at));
        var brake=point.clone().add((point.getX()-at.getX())*.40/length,0,(point.getZ()-at.getZ())*.40/length);
        return Traversal.loaded(brake) && !NarrowLane.unsafe(brake) && Stride.inside(c,p,brake) && Perch.guardRoom(c,brake) &&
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

    // The last few ticks of a real sword knockback can be enough for the
    // opponent to cover the landing. Turn on the descent only over a flat,
    // clear patch. The server continues to own the entire impulse and fall.
    private static Location landing(Companion c,Pack.State s,Player p,Location a,Location b,long t) {
        var w=c.wolf;
        var h=s.enemy(p.getUniqueId());
        double height=a.getY()-b.getY();
        if(t-h.direct<3 || t-h.direct>13 || h.pushed!=h.direct || height<.01 || height>1.16 ||
                !Traversal.loaded(b) || Traversal.surface(c,b,.02,.02)==null || p.isBlocking() ||
                !BiteWindow.armed(c,s,p,a,t) ||
                c.motion.airborne() || c.diving.active || s.evasion.pressured(t) ||
                GuardDuty.webbed(a,w.getWidth()*.5) || a.distanceSquared(b)>5.2*5.2 ||
                PvpTactics.aimedHazardBlock(p)!=null)return null;
        var v=w.getVelocity();
        if(v.getY()>.02 || v.getY()<-.47 || v.getX()*v.getX()+v.getZ()*v.getZ()>.20)return null;
        var feet=a.clone();feet.setY(b.getY());
        if(!AfterRetreat.pad(c,s,p,feet,feet,t) || w.collidesAt(feet) ||
                !c.motion.safeCombatPath(a,feet) || NarrowLane.unsafe(feet) ||
                !Stride.dry(c,p,feet,null) || NarrowLane.barred(feet,b))return null;
        var drift=feet.clone().add(4*v.getX(),0,4*v.getZ());
        if(!AfterRetreat.pad(c,s,p,feet,drift,t) || NarrowLane.unsafe(drift) ||
                !free(c,s,p,feet,drift) || !Bank.land(feet,drift))return null;
        return feet;
    }

    private boolean steer(Companion c,Pack.State s,Player p,Location a,Location b,long t,double bite) {
        var w=c.wolf;
        boolean falling=!w.isOnGround();
        boolean guard=guard(c), trained=guard || w.getScoreboardTags().contains(RushPolicy.TAG);
        if(falling && !trained)return false;
        if(w.isInWater() || p.isInWater() || Math.abs(a.getY()-b.getY())>1.32 ||
                !Disengage.eligible(c,s,p,a,falling) || c.diving.active || c.ownerSneaking() ||
                c.reflex.leads(t) || Reputation.intervening(c) || !Evasion.threat(c,p,a) ||
                !Evasion.visible(c,p) || c.hazardAt(a))return false;
        if(falling) {
            a=landing(c,s,p,a,b,t);
            if(a==null)return false;
        }
        double x=a.getX()-b.getX(),z=a.getZ()-b.getZ(),d=Math.hypot(x,z);
        if(guard) {
            if(t<plain && plain-t<=PLAIN)return false;
            var h=s.enemy(p.getUniqueId());
            if(d>bite+.25 && (h.ownBite<s.started || t-h.ownBite>CONTACT))return false;
        }
        // A lateral cut can keep requesting a point just outside a narrow
        // strip. Hand the entire step to ordinary lane combat, including
        // the carry tick and the return after the player turns away.
        if(d>9 || d<.001 || NarrowLane.unsafe(a) || NarrowLane.barred(a,b))return false;
        if(t-last>4 || t<last)reset();
        double yaw=Math.toRadians(b.getYaw()),fx=-Math.sin(yaw),fz=Math.cos(yaw);
        double cross=x*fz-z*fx,ahead=x*fx+z*fz;
        if(!falling && a.distanceSquared(b)<=bite*bite)touch=t;
        // Switch to the shoulder just outside the bite. Preserve a
        // recent contact while the player and wolf push one another.
        boolean near=d<1.80 || t-touch<=10 && d<2.86;
        double leaving=s.duel.openingRate(a,b,t);
        // A guard of a place reads where that place is, not how its pack is spread.
        var post=guard?c.sitHome:null;
        Pack.Role role=trained && post==null && (guard || w.getScoreboardTags().contains(RushFormation.TAG))?
                Pack.role(p,c.ownerId):null;
        // The last survivor uses the full solo policy. A stale census
        // cannot assign a lane or suppress a personal response to a hit.
        boolean grouped=role!=null && role.checked<=t && t-role.checked<=1 && role.positions.size()>=2
                && role.positions.size()<=4;
        if(d>1.74 && ahead>0 && trained && !guard) {
            var h=s.enemy(p.getUniqueId());
            // Keep approaching through an isolated pair of opening hits.
            // Once we have landed a bite, break a repeated combo earlier.
            int needed=h.ownBite>=s.started?2:3;
            if(h.chain>=needed && h.direct>h.ownBite && t-h.direct<=17) {
                if(counter==null)counter=new RushCounter();
                var step=counter.step(h,p.getUniqueId(),a,x,z,d,ahead,cross,leaving,side==0?s.side:side,t);
                if(step!=null && free(c,s,p,a,step) && AfterRetreat.pad(c,s,p,a,step,t) &&
                        Bank.land(a,step) && Evasion.crowd(c,step,t)<.75 &&
                        Precision.steer(w,step,Pace.WALK)) {
                    goal=step;
                    if(policy!=null)policy.reset();
                    if(formation!=null)formation.reset();
                    turn=t;
                    return true;
                }
            }
        }
        double along=(a.getX()-ox)*tx+(a.getZ()-oz)*tz;
        if(near) {
            // Once close, take the inside shoulder. Do not reverse to
            // chase a noisy change in yaw while approaching from the front.
            if(side==0 || Math.abs(cross)>.29 && ahead<d*.86)side=cross>0?1:-1;
            turn=t;
        } else if(side==0 || d>=4.17 && (t>=turn || along>=width))cut(s,a,x,z,d,t);
        boolean learned=d<4.17 && ahead>0 && trained;
        if(learned) {
            if(policy==null)policy=new RushPolicy(guard);
            side=policy.plan(w,s,s.enemy(p.getUniqueId()),a,b,t,d,near,cross,leaving,side,post);
        } else if(policy!=null)policy.reset();
        boolean team=grouped && d<5.64 && (ahead>0 || near);
        if(team) {
            if(formation==null)formation=new RushFormation(guard);
            side=formation.plan(s,role,w,a,b,d,ahead,cross,near,t,side);
        } else if(formation!=null)formation.reset();
        // Ordinary combat keeps every step that the guard tables do not claim.
        if(guard && (team?formation.plain:!learned || policy.plain)) {
            plain=t+PLAIN;
            return false;
        }
        for(int i=0;i<3;i++) {
            int hand=i==1?-side:side;
            Location step;
            if(near) {
                if(i==2)break;
                double width=learned?policy.shoulder():1;
                step=shoulder(a,b,x,z,d,fx,fz,hand,team?formation.shoulder(width):width);
                if(team && i==0)step=formation.space(a,b,x,z,fx,fz,step,role,w.getUniqueId());
            } else {
                // Vary the size of each juke outside contact, then drive
                // through the last step. No long circle outside bite range.
                double slope=i==2?.18:ahead<0?.19:d<4.17?entry:slant;
                if(learned && i!=2)slope=policy.slope(slope);
                if(team && i!=2)slope=formation.slope(slope,d,cross);
                if(leaving>.09)slope=Math.min(slope,Math.max(.75,1.76-3.9*leaving));
                step=approach(a,x,z,d,slope,hand);
            }
            if(!free(c,s,p,a,step) || falling &&
                    (!AfterRetreat.pad(c,s,p,a,step,t) || !Bank.land(a,step) ||
                     Evasion.crowd(c,step,t)>.75))continue;
            double error=Math.sqrt(OwnerIntent.horizontalSquared(a,step));
            double speed=near?Math.clamp(error*2.45,.52,Pace.WALK):Pace.WALK;
            if(!Precision.steer(w,step,speed))return false;
            if(i==1){
                if(policy!=null)policy.reset();
                if(formation!=null)formation.reset();
                side=hand;turn=t+4;tx=-tx;tz=-tz;ox=a.getX();oz=a.getZ();}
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
                !active(c) || c.onUrgentMission())return;
        var b=p.getLocation();
        if(Pack.protectOwner(c,s.enemy(s.foe),c.owner(),b,s.intent,t))return;
        if(steer(c,s,p,c.wolf.getLocation(),b,t,Tactics.meleeReach(c.wolf.getWidth(),p.getWidth())))
            s.goal=goal;
    }
}
