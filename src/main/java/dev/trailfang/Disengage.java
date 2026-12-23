package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import org.bukkit.Location;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/** A wolf's own unanswered hits from one opponent. Neither group damage,
 * a weapon swing, nor an attempted bite is evidence of a lost exchange. */
final class Disengage {
    private long older=-10000,latest=-10000,replied=-10000,until=-10000,sent=-10000;
    private Location site,seen,step;
    private long measured=-100,veerUntil=-100;
    private int shoulder;
    private long turnUntil;
    private long contactUntil=-1;
    private Location contact;
    private long faced=-1;
    private double separation;

    void clear(){
        older=latest=replied=until=sent=-10000;
        site=seen=step=null;
        measured=veerUntil=-100;
        shoulder=0;turnUntil=0;contactUntil=faced=-1;contact=null;
    }
    void bite(long now){clear();replied=now;}

    /** Three hits in 100 ticks, with no bite in return. */
    boolean beaten(long now){return now<until;}

    /** Whether the wolf stands back on purpose. It has no path then, and is not lost. */
    boolean standing(long now){return now>=sent && now-sent<=4;}

    void hit(long now,Location at){
        if(now==latest || now==replied)return;
        contactUntil=faced=-1;contact=null;
        if(now<latest || site!=null && (site.getWorld()!=at.getWorld() || now>=until+80))clear();
        if(now-older<=100 || now<until){
            until=now+80;
            site=seen=at.clone();
        }
        older=latest;latest=now;
    }
    // Give the wolf time to clear the reach band. Watch the same occupied
    // spot a little longer, but never carry that delay to a new position.
    boolean active(long t,Location target,boolean visible){
        if(site==null)return false;
        if(t<latest || t>=until+80 || target.getWorld()!=site.getWorld() ||
                t>=until && (!visible || site.distanceSquared(target)>4)){
            clear();return false;
        }
        if(visible)seen=target.clone();
        return true;
    }
    // Called only on Diving's pursuit decision. Do not reset diving, fake
    // low air or cut through the separate recovery and rescue branches.
    static boolean pursue(boolean ready,Companion c,LivingEntity aim){
        if(!ready || !(aim instanceof Player p) || c.wolf.getTarget()!=p || !c.wolf.isInWater())return ready;
        Pack.State s=Pack.data.get(c);
        Pack.History h=s==null?null:s.enemies.get(p.getUniqueId());
        if(h==null || h.disengage.site==null || c.diving.needsRescue || c.rest.deepOwner)return true;
        long t=c.app.time;
        Location a=c.wolf.getLocation(),center=p.getLocation();
        if(!eligible(c,s,p,a) || !h.disengage.active(t,center,c.wolf.hasLineOfSight(p)))return true;
        Player owner=c.sitHome==null?c.owner():null;
        if(owner!=null && Pack.protectOwner(c,h,owner,center,Campaign.move(owner,t),t))return true;
        Location surface=a.clone();
        int top=SwimChase.top(a);
        if(top==Integer.MIN_VALUE)return true;
        surface.setY(top);
        return h.disengage.route(c,s,p,a,surface)==null;
    }

    private static boolean ready(Companion c,Pack.State s,Player p,Location a){
        return !c.diving.active && eligible(c,s,p,a);
    }

    private static boolean eligible(Companion c,Pack.State s,Player p,Location a){
        return eligible(c,s,p,a,false);
    }

    static boolean eligible(Companion c,Pack.State s,Player p,Location a,boolean landing){
        var w=c.wolf;
        return w.getTarget()==p && c.free() && c.canFight() && !c.restricted &&
                !c.transferring && !c.motion.airborne() && !c.emergencyRescue && !c.retreating &&
                !c.returningHome && !c.returningToOwner && c.app.time>=c.recallUntil &&
                c.escape==null && c.kite==null && c.intercept==null && w.getFireTicks()<=0 &&
                !w.isSitting() && !w.isLeashed() && !w.isInsideVehicle() && !w.isInLava() &&
                w.hasAI() && w.isAware() && w.getPassengers().isEmpty() && Precision.controlled(w) &&
                w.getWidth()<=1 && w.getHeight()<=1.5 && a.getWorld()==p.getWorld() &&
                PursuitPolicy.chasing(c,p) && Stride.inside(c,p,a) &&
                (w.isInWater()? !c.rest.deepOwner && !c.diving.needsRescue && !s.surf.air.continuing(c.app.time) &&
                        w.getRemainingAir()>=Math.max(100,w.getMaximumAir()*.5) &&
                        c.app.cfg.swimSpeed>0 && c.app.cfg.chaseSpeed>0 : w.isOnGround() || landing);
    }

    // A running attacker can catch up before the wolf lands. Estimate
    // from the two actual blows, never the player's attack meter.
    static boolean window(long cadence,long age,double gap,double closing,boolean pinned) {
        return (closing>=.09 || pinned && closing>=-.04) &&
                cadence>=12 && cadence<=21 && age>=3 && age<cadence-1 &&
                gap>0 && gap<=.82 && Math.ceil(gap/.19)+1<=cadence-age;
    }

    // Already inside the sword arc. If a second chase has brought the
    // opponent almost into contact, turn on the way down for a grounded
    // counterbite. Only MoveControl input. No change to velocity, the hit
    // clock, gravity, attack reach or the normal landing recovery.
    boolean counter(Companion c,Pack.State s,Pack.History h,Player p,Location a,Location b,
                    Vector pace,Pathfinder nav,long t) {
        var w=c.wolf;
        long age=t-latest;
        if(h.pushed!=latest || h.direct!=latest || h.ownBite>=older || h.chain<2 ||
                age<3 || age>16 || w.isInWater() || p.isInWater() || p.isBlocking() ||
                a.getY()<b.getY()-.06 || a.getY()>b.getY()+1.14 || c.ownerSneaking() ||
                c.nextAttack>t || w.getVelocity().getY()>.24 || c.reflex.leads(t) ||
                w.getTarget()!=p || c.motion.airborne() || c.diving.active)return false;
        double bite=Tactics.meleeReach(w.getWidth(),p.getWidth());
        double x=a.getX()-b.getX(),z=a.getZ()-b.getZ(),d=Math.hypot(x,z);
        if(d<=bite || d>bite+.82)return false;
        x/=d;z/=d;
        double closing=x*pace.getX()+z*pace.getZ();
        boolean pinned=closing<.09 && s.wallExit.boxed(t);
        if(closing<-.04 || t>contactUntil && !window(latest-older,age,d-bite,closing,pinned) ||
                !eligible(c,s,p,a,true) || !Evasion.visible(c,p) || !BiteWindow.armed(c,s,p,a,t) ||
                p.getNoDamageTicks()>p.getMaximumNoDamageTicks()/2 || !Hunt.inReach(c,p,a,0) ||
                PursuitPolicy.ranged(p,c) || Reputation.intervening(c) || s.evasion.pressured(t) ||
                Pack.protectOwner(c,h,c.owner(),b,s.intent,t))return false;
        var land=a.clone();land.setY(b.getY());
        // Two real walls can hold a wolf inside the same blade without a chase.
        if(t>contactUntil && pinned &&
                !WallExit.trapped(Enclosure.walls(land,w.getWidth()*.5,w.getHeight()),x,z))return false;
        if(!AfterRetreat.pad(c,s,p,land,land,t) || !c.motion.safeCombatPath(a,land) ||
                NarrowLane.unsafe(land) || GuardDuty.webbed(a,w.getWidth()*.5) || w.collidesAt(land))return false;
        var side=s.side==0?1:s.side;
        var spot=b.clone().add(.89*x+.12*side*z,0,.89*z-.12*side*x);
        if(!AfterRetreat.pad(c,s,p,land,spot,t) || !Survey.line(c,p,spot) ||
                Traversal.across(c,land,spot)==null || Evasion.crowd(c,spot,t)>.52)return false;
        if(t>contactUntil)contactUntil=latest+Math.min(latest-older-1,13);
        Pack.hold(s,nav);s.stride.reset();s.next=0;s.flank=s.avoiding=false;
        s.goal=contact=spot;faced=t;
        return Precision.steer(w,spot,Math.min(1.34,c.app.cfg.chaseSpeed));
    }

    void carryContact(Companion c,Pack.State s,Player p,long t){
        if(contact==null || s.goal!=contact || faced!=t-1 || t>contactUntil ||
                c.wolf.getPathfinder().hasPath() || c.reflex.leads(t) ||
                p.isBlocking() || p.isInWater() || c.wolf.isInWater() ||
                c.ownerSneaking() || c.nextAttack>t || c.diving.active)return;
        var a=c.wolf.getLocation();
        if(a.getWorld()!=contact.getWorld() || !eligible(c,s,p,a,true) || !Evasion.visible(c,p) ||
                Math.abs(contact.getY()-a.getY())>1.14 || p.getLocation().distanceSquared(contact)>2.56 ||
                PvpTactics.aimedHazardBlock(p)!=null)return;
        var land=a.clone();land.setY(contact.getY());
        if(AfterRetreat.pad(c,s,p,land,contact,t) && Traversal.across(c,land,contact)!=null)
            Precision.steer(c.wolf,contact,Math.min(1.34,c.app.cfg.chaseSpeed));
    }

    // A single block down is allowed only off the full floor already
    // underfoot, with support for the whole descent and space to brake.
    static Location down(Companion c,Pack.State s,Player p,Location a,Location wish){
        if(Math.abs(a.getY()-a.getBlockY())>.01 || !Traversal.loaded(a) ||
                !Traversal.loaded(wish) || s.survey.rejected(a,wish))return null;
        var floor=a.getBlock().getRelative(BlockFace.DOWN);
        if(!Traversal.footing(floor) || Landing.danger(floor.getType()))return null;
        var box=floor.getBoundingBox();
        if(box.getWidthX()<.999 || box.getWidthZ()<.999 || Math.abs(box.getMaxY()-a.getY())>.01)return null;
        Location end=Traversal.dismount(c,a,wish,box);
        if(end==null || end.getY()>a.getY()-.12 || !Stride.inside(c,p,end) ||
                !Perch.guardRoom(c,end) || !Bypass.within(c,end) ||
                s.enemy(p.getUniqueId()).tactics.trapCost(end,c.app.time)>0)return null;
        double dx=end.getX()-a.getX(),dz=end.getZ()-a.getZ();
        var brake=end.clone().add(.36*dx,0,.36*dz);
        if(!Stride.inside(c,p,brake) || !Perch.guardRoom(c,brake) || s.survey.rejected(end,brake) ||
                Traversal.across(c,end,brake)==null || Traversal.surface(c,brake,.02,.02)==null ||
                Landing.touchesSculk(brake))return null;
        return end;
    }

    private Location route(Companion c,Pack.State s,Player p,Location a,Location goal){
        if(!Traversal.loaded(goal) || !Stride.inside(c,p,goal) || !Perch.guardRoom(c,goal) ||
                s.enemy(p.getUniqueId()).tactics.trapCost(goal,c.app.time)>0 ||
                s.survey.rejected(a,goal) || Landing.touchesSculk(goal))return null;
        if(c.wolf.isInWater()){
            boolean clear=c.wolf.isUnderWater()?SwimChase.rise(c,p,a,goal):SwimChase.clear(c,p,a,goal);
            return clear?goal:null;
        }
        if(goal.getY()<a.getY()-.60)return down(c,s,p,a,goal.clone().add(0,a.getY()-goal.getY(),0));
        Location end=Traversal.across(c,a,goal);
        if(end==null)return a.distanceSquared(goal)<=2.57?down(c,s,p,a,goal):null;
        return Math.abs(end.getY()-a.getY())<=.60 && Traversal.surface(c,end,.02,.02)!=null &&
                !Landing.touchesSculk(end) && Stride.inside(c,p,end) && Perch.guardRoom(c,end)?end:null;
    }

    // The swimmer may keep pace even when we have travelled a long way.
    // Judge the gap to the visible opponent, not progress toward a moving goal.
    boolean veer(long t,double gap,double reach) {
        if(gap>reach+1 || t<measured || t-measured>20) {
            separation=gap;measured=t;veerUntil=-100;
        }else if(t-measured>=14) {
            if(gap-separation<.35)veerUntil=t+10;
            separation=gap;measured=t;
        }
        return t<veerUntil;
    }

    // A good retreat has space for the next impulse as well as this step.
    // Check the route, the extra distance and the floor on the player's
    // radial line. A tangent at the edge of a cliff is not an escape.
    private boolean runway(Companion c,Pack.State s,Player p,Location at,double dx,double dz,double n){
        Location q=at.clone().add(n*dx,0,n*dz);
        return AfterRetreat.pad(c,s,p,at,q,c.app.time) && Traversal.across(c,at,q)!=null;
    }

    private Location choose(Companion c,Pack.State s,Player p,Location a,double reach,boolean visible){
        double x=a.getX()-seen.getX(),z=a.getZ()-seen.getZ(),d=Math.hypot(x,z);
        double goal=Math.clamp(reach+4.75,7.75,12.5);
        boolean swim=c.wolf.isInWater();
        boolean submerged=swim && c.wolf.isUnderWater();
        double y=submerged?SwimChase.top(a):swim?Waterline.surface(a):a.getY();
        if(Math.abs(y-a.getY())>(submerged?4:1.12))return null;
        if(d>=goal-.18)return swim?route(c,s,p,a,a.clone().add(0,y-a.getY(),0)):null;
        double angle=Math.atan2(z,x),length=Math.clamp(goal-d,.55,2.36);
        boolean aside=!submerged && visible && veer(c.app.time,d,reach);
        boolean chased=!swim && visible && d<=reach+1.1 && c.app.time-latest<=26 && d>.1;
        int side=chased && c.app.time<turnUntil?shoulder:s.side==0?1:s.side;
        int turnSign=0;
        Location best=null;
        double value=chased?-8:0;
        for(double size:new double[]{length,1.45,.83,.48}){
            if(size>length+.01)continue;
            for(double turn:new double[]{0,.55,-.55,1.06,-1.06,1.54,-1.54}){
                double dir=angle+turn*side,dx=size*Math.cos(dir),dz=size*Math.sin(dir);
                var end=route(c,s,p,a,a.clone().add(dx,y-a.getY(),dz));
                if(end==null)continue;
                double gain=Math.sqrt(OwnerIntent.horizontalSquared(end,seen))-d;
                if(gain<.02)continue;
                double score=gain-.32*Evasion.crowd(c,end,c.app.time);
                if(swim && !submerged) {
                    if(!ShoreApproach.water(end))score+=1.7;
                    else if(aside && turn>.5 && turn<1.2)score+=size*.67;
                } else if(chased) {
                    double brake=.62;
                    if(!runway(c,s,p,end,dx/size,dz/size,brake))continue;
                    if(!runway(c,s,p,end,x/d,z/d,1.8))score-=2.6;
                    if(!runway(c,s,p,end,dx/size,dz/size,2.2))score-=1.35;
                    if(turn!=0 && aside && Math.abs(turn)<1.2)score+=size*(turn>0?.30:.24);
                    if(turn<0 && c.app.time<turnUntil)score-=.23;
                }
                if(score>value){value=score;best=end;turnSign=(int)Math.signum(turn);}
                if(turn==0 && score>=size-.08 && (!swim && (!chased || !aside) || submerged || swim && !ShoreApproach.water(end)))return best;
            }
            if(best!=null && value>size*.55)break;
        }
        if(chased && turnSign!=0){shoulder=turnSign*side;turnUntil=c.app.time+14;}
        if(best==null && submerged)return route(c,s,p,a,a.clone().add(0,y-a.getY(),0));
        return best;
    }

    boolean move(Companion c,Pack.State s,Player p,Location a,Pathfinder nav,long t,boolean visible){
        if(site==null || !active(t,p.getLocation(),visible) || !ready(c,s,p,a))return false;
        // After making space, a sustained turn is a new fight. A glance,
        // a hidden target or a pursuer still swinging is not an opening.
        if(visible && t-latest>=12 && !c.wolf.isInWater() && !p.isBlocking() &&
                c.resolve.showingBack(p.getUniqueId(),a,t) && Evasion.visible(c,p) &&
                !Bank.exposed(c,p,a,.48) && !s.evasion.pressured(t) &&
                Hunt.along(a,seen,seen.getDirection().setY(0))<-.3*Math.sqrt(OwnerIntent.horizontalSquared(a,seen))){
            clear();
            return false;
        }
        if(visible){
            var role=Pack.role(p,c.ownerId);
            if(role.watch.warning(c,p,seen,role,t,seen.getY()-a.getY()>=1.72)!=null)return false;
        }
        double reach=BiteWindow.reach(p);
        double distance=Math.sqrt(OwnerIntent.horizontalSquared(a,seen));
        double clear=Math.clamp(reach+4.75,7.75,12.5);
        if(visible && !c.wolf.isInWater() && distance>=clear-.60 &&
                s.support.move(c,s,p,a,seen,nav,t,reach,true)){
            step=null;sent=-100;
            return true;
        }
        Location aim=choose(c,s,p,a,reach,visible);
        // Leave breathing, getting ashore and escaping a hazard to their
        // own controllers if there is no safe way to back up in water.
        if(aim==null && (c.wolf.isInWater() || Traversal.surface(c,a,.02,.02)==null ||
                c.hazardAt(a) || Landing.touchesSculk(a) || s.survey.trap(a,a)))return false;
        Pack.hold(s,nav);s.stride.reset();s.next=0;s.flank=false;s.avoiding=true;
        s.precision.fine.clearGuide();
        s.goal=step=aim==null?a.clone():aim;sent=t;
        if(steer(c,p,a,step))return true;
        step=s.goal=null;s.avoiding=s.controlling=false;
        return false;
    }
    private boolean steer(Companion c,Player p,Location from,Location goal){
        double pace=c.wolf.isInWater()?Math.min(1.2,c.app.cfg.chaseSpeed*c.app.cfg.swimSpeed):
                c.app.time-latest<=26?Math.min(c.app.cfg.fleeSpeed,1.36):1.2;
        if(!Precision.steer(c.wolf,goal,pace))return false;
        SwimChase.shore(c,p,from,goal);
        return true;
    }

    // MoveControl consumes each position once. Renew only our own command
    // on the intervening tick, after checking the actual terrain again.
    void carry(Companion c,Pack.State s,Player p,long t){
        if(sent!=t-1 || step==null || step!=s.goal || !s.controlling || !s.avoiding ||
                !p.getUniqueId().equals(s.foe) || c.wolf.getPathfinder().hasPath())return;
        var a=c.wolf.getLocation();
        if(step.getWorld()!=a.getWorld() || !ready(c,s,p,a) ||
                !active(t,p.getLocation(),c.wolf.hasLineOfSight(p)) ||
                OwnerIntent.horizontalSquared(a,step)<.12 ||
                !BiteWindow.outward(a.getX()-seen.getX(),a.getZ()-seen.getZ(),
                        step.getX()-a.getX(),step.getZ()-a.getZ(),BiteWindow.reach(p)+.60))return;
        Location end=route(c,s,p,a,step);
        if(end!=null && end.distanceSquared(step)<.01)steer(c,p,a,end);
    }
}
