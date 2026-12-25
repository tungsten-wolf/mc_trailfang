package dev.trailfang;

import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import com.destroystokyo.paper.entity.Pathfinder;

/** Once clear of the blade, a retreating pack member can show itself
 * to the opponent or try the other shoulder. Never redirect the player,
 * extend reach, reset a hit timer or manufacture another wolf's attack. */
final class AfterRetreat {
    private Location goal,opponentAt,rest,origin;
    private UUID foe,partner;
    private long started,sent=-100,until,next,probe,restAt,restSeen;
    private int turn;
    private boolean path,back,far;

    void reset(){
        goal=opponentAt=rest=origin=null;foe=partner=null;
        sent=-100;until=next=probe=restAt=restSeen=0;
        turn=0;path=back=far=false;
    }

    static boolean ready(Companion c,Pack.State s,Player p,Location a,long t){
        return ready(c,s,p,a,t,false);
    }

    // A hostile player can be marked urgent just because it is the current focus.
    // Pack.protectOwner and the emergency controllers still take precedence.
    static boolean laneReady(Companion c,Pack.State s,Player p,Location a,long t){
        return ready(c,s,p,a,t,p.getUniqueId().equals(c.focus) && Pack.role(p,c.ownerId).lane.covers(a,t));
    }

    static boolean ready(Companion c,Pack.State s,Player p,Location a,long t,boolean guarding){
        return ready(c,s,p,a,t,guarding,false);
    }

    // Fire invokes the ordinary PvP goal only while it has no safe water route.
    static boolean ready(Companion c,Pack.State s,Player p,Location a,long t,boolean guarding,boolean fireFallback){
        return !Puddle.deep(p) && onFoot(c,p,a,t,guarding,fireFallback);
    }

    static boolean onFoot(Companion c,Player p,Location a,long t,boolean guarding,boolean fireFallback){
        var w=c.wolf;
        return w.getTarget()==p && Puddle.footed(w) && !Puddle.deep(w) && !w.isInLava() &&
                !w.isSitting() && w.isValid() && !w.isDead() && w.isAware() && w.hasAI() &&
                !w.isInsideVehicle() && w.getPassengers().isEmpty() && !w.isLeashed() &&
                w.getWidth()<=1 && w.getHeight()<=1 && (w.getFireTicks()<=0 || fireFallback) &&
                !c.transferring && !c.restricted && !c.motion.airborne() && !c.diving.active &&
                c.escape==null && c.intercept==null && c.kite==null && !c.emergencyRescue &&
                !c.retreating && !c.returningHome && !c.returningToOwner && (guarding || !c.onUrgentMission()) &&
                t>=c.recallUntil && !c.ownerSneaking() && c.free() && c.canFight() &&
                p.getWorld()==a.getWorld() && Evasion.threat(c,p,a) &&
                PursuitPolicy.chasing(c,p) && Stride.inside(c,p,a) && Precision.controlled(w);
    }

    static boolean pad(Companion c,Pack.State s,Player p,Location a,Location q,long t){
        return Traversal.loaded(q) && Perch.guardRoom(c,q) && Bypass.within(c,q) &&
                Stride.dry(c,p,q,null) && !Landing.touchesSculk(q) && !c.hazardAt(q) &&
                !GuardDuty.webbed(q,c.wolf.getWidth()*.5) && !s.survey.rejected(a,q) &&
                !s.survey.trap(a,q) && s.enemy(p.getUniqueId()).tactics.trapCost(q,t)<=0 &&
                c.motion.safeCombatPath(a,q) && Traversal.surface(c,q,.02,.02)!=null;
    }

    private static boolean mate(Companion c,Player p,UUID id){
        if(id==null || id.equals(c.wolf.getUniqueId()))return false;
        var m=c.app.pets.get(id);
        if(m==null || !m.ownerId.equals(c.ownerId) || m.wolf.getWorld()!=p.getWorld() ||
                m.wolf.getTarget()!=p || !m.wolf.isValid() || m.wolf.isDead() ||
                Puddle.deep(m.wolf) || m.wolf.isSitting() || m.wolf.isInsideVehicle() ||
                m.wolf.isLeashed() || !m.wolf.isAware() || !m.wolf.hasAI() || m.restricted ||
                m.emergencyRescue || m.transferring || m.retreating || m.returningHome ||
                m.returningToOwner || m.escape!=null || m.kite!=null || m.intercept!=null ||
                m.app.time<m.recallUntil || !m.canFight() || !PursuitPolicy.chasing(m,p) ||
                !Evasion.threat(m,p,m.wolf.getLocation()))return false;
        return m.wolf.getLocation().distanceSquared(p.getLocation())<=196;
    }

    private static double flat(Location a,Location b){return OwnerIntent.horizontalSquared(a,b);}

    // Reject a segment that cuts the corner of the reach band or crosses
    // a mate. Check actual ground, including the inside of a Paper turn.
    private static boolean segment(Companion c,Pack.State s,Player p,Location a,Location q,
                                   Location b,long t,double keep){
        if(!pad(c,s,p,a,q,t) || !BiteWindow.outward(a.getX()-b.getX(),a.getZ()-b.getZ(),
                q.getX()-a.getX(),q.getZ()-a.getZ(),keep) || flat(q,b)<keep*keep ||
                Math.abs(q.getY()-a.getY())>.60 || NarrowLane.unsafe(c,q) ||
                Evasion.crowd(c,q,t)>.75 || GuardDuty.webbed(a,c.wolf.getWidth()*.5) ||
                Traversal.walk(c,a,q,true)==null)return false;
        double dx=q.getX()-a.getX(),dz=q.getZ()-a.getZ(),len=Math.hypot(dx,dz);
        int samples=(int)Math.ceil(len/.45);
        int x=a.getBlockX(),z=a.getBlockZ();
        for(int i=1;i<samples;i++){
            var point=a.clone().add(dx*i/samples,0,dz*i/samples);
            if(point.getBlockX()==x && point.getBlockZ()==z)continue;
            x=point.getBlockX();z=point.getBlockZ();
            if(NarrowLane.unsafe(c,point) || GuardDuty.webbed(point,c.wolf.getWidth()*.5))return false;
        }
        for(var m:Pack.role(p,c.ownerId).positions){
            if(m.id().equals(c.wolf.getUniqueId()) || m.at().getWorld()!=a.getWorld() ||
                    Math.abs(a.getY()-m.at().getY())>1)continue;
            if(!BiteWindow.outward(a.getX()-m.at().getX(),a.getZ()-m.at().getZ(),dx,dz,.82))return false;
        }
        return true;
    }

    private static boolean route(Companion c,Pack.State s,Player p,Location a,Location b,
                                 Pathfinder.PathResult route,Location end,long t,double keep){
        if(!Routes.usable(c,route,end,true))return false;
        var finalPoint=PathNodes.end(c,route);
        if(finalPoint==null || finalPoint.distanceSquared(end)>.05)return false;
        var steps=PathNodes.steps(c,route);
        double length=0;
        Location last=a;
        for(int i=Math.max(0,route.getNextPointIndex());i<steps.size();i++){
            var q=steps.get(i);
            if(q.distanceSquared(last)<.01)continue;
            length+=q.distance(last);
            if(length>9.25 || !segment(c,s,p,last,q,b,t,keep))return false;
            last=q;
        }
        return last.distanceSquared(end)<.05;
    }

    // An offset dripstone tip can share a cell with a standing wolf.
    // Only relax the cell-wide flag for a dry upright tip, after checking
    // actual footing, body overlap and every other threat at this position.
    static boolean shoulder(Companion c,Location a){
        return Traversal.loaded(a) && Math.abs(a.getY()-a.getBlockY())<.002 &&
                LowStep.point(a.getBlock()) && Traversal.surface(c,a,.002,.002)!=null;
    }

    private static boolean clean(Companion c,Location a){
        return !c.hazardAt(a) || shoulder(c,a);
    }

    private static boolean ordinary(Companion c,Pack.State s,Player p,Location a,Location b,long t){
        if(!laneReady(c,s,p,a,t) || !Evasion.visible(c,p) || p.isBlocking() || PursuitPolicy.ranged(p,c) ||
                PvpTactics.aimedHazardBlock(p)!=null || s.evasion.pressured(t) ||
                !Traversal.loaded(a) || !Traversal.loaded(b) || !Stride.inside(c,p,b) ||
                GuardDuty.needsExit(c,p,a) || GuardDuty.webbed(a,c.wolf.getWidth()*.5) ||
                NarrowLane.unsafe(c,a) || !clean(c,a) || Landing.touchesSculk(a) ||
                s.survey.trap(a,a))return false;
        double rise=b.getY()-a.getY();
        // Only the enemy is higher. Keep the same horizontal route and
        // all segment, body and weapon checks on the wolf's own floor.
        if(rise< -1.10 || rise>2.05 || rise>1.10 && !Survey.supported(p,b))return false;
        Player owner=c.sitHome==null?c.owner():null;
        if(owner!=null && Pack.protectOwner(c,s.enemy(p.getUniqueId()),owner,b,Campaign.move(owner,t),t))return false;
        var role=Pack.role(p,c.ownerId);
        return role.watch.warning(c,p,b,role,t,rise>=1.72)==null;
    }

    // The individual withdrawal stays in force. A change of route never
    // spends it early, even if the opponent turns toward another wolf.
    private static double limit(double reach,boolean far){
        return far?Math.clamp(reach+4.75,7.75,12.5)-.60:reach+1.05;
    }

    private void own(Pack.State s,Location at,Player p,long t){
        s.stride.reset();s.precision.fine.clearGuide();s.next=0;
        s.goal=goal=at;foe=p.getUniqueId();sent=t;s.controlling=s.avoiding=true;s.flank=path;
    }

    boolean guard(Companion c,Pack.State s,Player p,Location a,Location exit,Pathfinder nav,long t){
        Pack.hold(s,nav);
        path=false;back=true;partner=null;
        Location at=exit==null?a.clone():exit;
        if(!Precision.steer(c.wolf,at,Pace.WALK))return false;
        started=t;own(s,at,p,t);
        return true;
    }

    boolean guarding(Pack.State s,Player p,Location feet,long now){
        return back && owned(s,p) && now>=sent && now-sent<=1 && goal.getWorld()==feet.getWorld()
                && goal.getY()<=feet.getY()+.01;
    }

    private boolean owned(Pack.State s,Player p){
        return goal!=null && s.goal==goal && s.controlling && s.avoiding && p.getUniqueId().equals(foe);
    }

    private void cancel(Companion c,Pack.State s,Pathfinder nav){
        if(goal!=null && s.goal==goal){
            if(path && nav.hasPath()){
                var live=nav.getCurrentPath();
                var end=live==null?null:PathNodes.end(c,live);
                if(end!=null && end.getWorld()==goal.getWorld() && end.distanceSquared(goal)<.01)
                    nav.stopPathfinding();
            }
            s.goal=null;s.avoiding=s.controlling=s.flank=false;s.next=0;
        }
        goal=null;path=back=false;partner=null;
    }

    void release(Companion c,Pack.State s,Player p,Pathfinder nav){
        if(far && !back && owned(s,p))cancel(c,s,nav);
    }

    boolean waiting(Companion c,Pack.State s,Player p,Location a,Location b,Pathfinder nav,long t,double reach){
        if(rest==null || a.getWorld()!=rest.getWorld() || t<restSeen || t-restSeen>3 ||
                rest.distanceSquared(a)>.05){
            rest=a.clone();restAt=t;
        }
        restSeen=t;
        return (t-restAt>=6 || owned(s,p) && !back) && move(c,s,p,a,b,nav,t,reach,false);
    }

    private boolean keep(Companion c,Pack.State s,Player p,Location a,Location b,Pathfinder nav,
                         long t,double min){
        var h=s.enemy(p.getUniqueId());
        if(t<started || t>until || t-sent>3 || h.direct>=started || h.pushed>=started ||
                !mate(c,p,partner) || goal.getWorld()!=a.getWorld() || opponentAt.getWorld()!=b.getWorld() ||
                flat(opponentAt,b)>1.44 || flat(a,goal)<.18 || flat(a,b)<min*min || flat(goal,b)<min*min ||
                !pad(c,s,p,a,goal,t))return false;
        if(path){
            if(!nav.hasPath() || !route(c,s,p,a,b,nav.getCurrentPath(),goal,t,min))return false;
        }else if(nav.hasPath() || !segment(c,s,p,a,goal,b,t,min) ||
                !Survey.line(c,p,goal) || !Precision.steer(c.wolf,goal,Pace.WALK))return false;
        sent=t;return true;
    }

    // A completed withdrawal may leave a guard without a path at the
    // base of a low platform. A stationary packmate can help once the
    // usual retreat expires, without changing sight, threat or hit timers.
    boolean idle(Companion c,Pack.State s,Player p,Location a,Pathfinder nav,long t){
        Location b=p.getLocation();
        if(a.getWorld()!=b.getWorld() || b.getY()-a.getY()<=1.1 || b.getY()-a.getY()>2.05 ||
                Pack.role(p,c.ownerId).positions.size()<2 || nav.hasPath() && !(owned(s,p) && path))return false;
        var h=s.enemy(p.getUniqueId());
        if(h.direct<s.started || h.direct>t || h.direct<=h.ownBite || !Stride.inside(c,p,a) ||
                !Traversal.loaded(a) || !Traversal.loaded(b))return false;
        double reach=BiteWindow.reach(p);
        if(flat(a,b)<(reach+1.23)*(reach+1.23) || flat(a,b)>12.5*12.5)return false;
        return waiting(c,s,p,a,b,nav,t,reach);
    }

    // If both diagonals hit stalks, try sliding parallel to a face.
    // The entire segment must be traversable at ordinary walking height.
    private static Location clearTip(Companion c,Pack.State s,Player p,Location a,Location b,long t,double keep){
        if(!shoulder(c,a))return null;
        for(double len:new double[]{1.42,.92})for(int i=0;i<4;i++){
            int dx=i==0?1:i==1?-1:0,dz=i==2?1:i==3?-1:0;
            var q=a.clone().add(dx*len,0,dz*len);
            if(!Traversal.loaded(q) || q.getBlock().getType()==org.bukkit.Material.POINTED_DRIPSTONE ||
                    !segment(c,s,p,a,q,b,t,keep) || !Survey.line(c,p,q))continue;
            var extra=q.clone().add(dx*.62,0,dz*.62);
            if(segment(c,s,p,q,extra,b,t,keep) &&
                    LowStep.overhead(c,a,extra,a.getY()+.6875))return q;
        }
        return null;
    }

    // Pick one visible wolf nearest the view line. Other wolves try a
    // separate approach, with a bounded path lookup and no blind charge.
    boolean move(Companion c,Pack.State s,Player p,Location a,Location b,Pathfinder nav,
                 long t,double reach,boolean withdrawal){
        var role=Pack.role(p,c.ownerId);
        boolean current=owned(s,p) && !back;
        double min=limit(reach,withdrawal),d=Math.sqrt(flat(a,b));
        if(!current && (t<next || role.positions.size()<2 || d<min+.18 || d>12.5))return false;
        if(role.checked!=t || d<min || !ordinary(c,s,p,a,b,t)){
            if(current)cancel(c,s,nav);
            return false;
        }
        if(current){
            if(far==withdrawal && keep(c,s,p,a,b,nav,t,min))return true;
            cancel(c,s,nav);
            if(t<next)return false;
        }
        if(t<next || d<min+.18 || d>12.5)return false;
        UUID self=c.wolf.getUniqueId(),view=null,peer=null;
        double yaw=Math.toRadians(b.getYaw()),fx=-Math.sin(yaw),fz=Math.cos(yaw);
        double best=-1,near=Double.POSITIVE_INFINITY;
        Location ally=null;
        for(var m:role.positions){
            if(!m.id().equals(self) && !mate(c,p,m.id()))continue;
            var q=m.id().equals(self)?a:m.at();
            if(q.getWorld()!=a.getWorld())continue;
            double dx=q.getX()-b.getX(),dz=q.getZ()-b.getZ(),r=Math.hypot(dx,dz);
            if(!m.id().equals(self) && r<near){near=r;peer=m.id();ally=q;}
            double dot=(fx*dx+fz*dz)/Math.max(.01,r);
            if(view==null || dot>best+1e-5 || Math.abs(dot-best)<=1e-5 && m.id().compareTo(view)<0){
                best=dot;view=m.id();
            }
        }
        if(peer==null)return false;
        // The lookout stays close enough to follow a turn. Only its partners
        // need to spend a path query looking for a second way around.
        boolean lookout = !withdrawal && role.lane.covers(a,t) && role.lane.lead(c);
        boolean show=lookout || self.equals(view) && best>.50;
        // Do not drift into an orbit when the player keeps watching a mate.
        if(origin==null || origin.getWorld()!=a.getWorld() || opponentAt==null || opponentAt.getWorld()!=b.getWorld() ||
                flat(opponentAt,b)>3.24 || t-started>44 || !p.getUniqueId().equals(foe))origin=a.clone();
        double ux=(a.getX()-b.getX())/d,uz=(a.getZ()-b.getZ())/d;
        double lateral=(ally.getX()-a.getX())*uz-(ally.getZ()-a.getZ())*ux;
        int side=Math.abs(lateral)>.28?(lateral>0?-1:1):self.compareTo(peer)<0?-1:1;
        if(show && turn!=0 && opponentAt!=null && opponentAt.getWorld()==b.getWorld() && t-started<=36)side=-turn;
        far=withdrawal;
        // A visible side step has a shorter lifetime than a path around a screen.
        for(boolean around:new boolean[]{!show,show}){
            if(around && (lookout || t<probe || c.app.paths>=c.app.cfg.pathBudget))continue;
            for(int sign:new int[]{side,-side}){
                double width=lookout ? 1.25 : around?Math.min(4.12,d*.68):2.05;
                double radius=lookout ? min+.32 : around?Math.max(min+.8,d-.25):Math.max(min+.28,d);
                double offset=Math.sqrt(Math.max(0,radius*radius-width*width))-d;
                var q=a.clone().add(ux*offset+uz*sign*width,0,uz*offset-ux*sign*width);
                if(around)q=q.toBlockLocation().add(.5,0,.5);
                if(!Traversal.loaded(q))continue;
                var target=Traversal.surface(c,q,.52,.52);
                if(target==null || flat(origin,target)>Math.min(32,d*d*.92) ||
                        flat(target,b)<min*min || !pad(c,s,p,a,target,t) ||
                        NarrowLane.unsafe(c,target) || Evasion.crowd(c,target,t)>.45 ||
                        target.distanceSquared(ally)<2.25)continue;
                if(around){
                    if(t<probe || !c.app.reservePath())break;
                    probe=t+12;
                    var result=NavRange.find(c,nav,target);
                    if(!route(c,s,p,a,b,result,target,t,min) || !nav.moveTo(result,Pace.WALK))break;
                }else{
                    if(!Survey.line(c,p,target) || !segment(c,s,p,a,target,b,t,min))continue;
                    Pack.hold(s,nav);
                    if(!Precision.steer(c.wolf,target,Pace.WALK))continue;
                }
                opponentAt=b.clone();started=t;until=t+(around?29:13);next=t+(around?22:15);
                path=around;back=false;partner=peer;turn=sign;
                own(s,target,p,t);return true;
            }
        }
        var clear=clearTip(c,s,p,a,b,t,min);
        if(clear!=null){
            Pack.hold(s,nav);
            if(Precision.steer(c.wolf,clear,Pace.WALK)){
                opponentAt=b.clone();started=t;until=t+11;next=t+12;
                path=back=false;partner=peer;turn=0;
                own(s,clear,p,t);return true;
            }
        }
        next=t+5;
        return false;
    }

    // Only a single intervening tick belongs to this movement.
    void carry(Companion c,Pack.State s,Player p,long t){
        if(sent+1!=t || path || !owned(s,p) || c.wolf.getPathfinder().hasPath())return;
        var a=c.wolf.getLocation();var b=p.getLocation();
        if(goal.getWorld()!=a.getWorld() || flat(a,goal)<.14 || !laneReady(c,s,p,a,t) ||
                !Evasion.visible(c,p) || s.enemy(foe).direct>=started || s.enemy(foe).pushed>=started ||
                !pad(c,s,p,a,goal,t) || !clean(c,a) || !Stride.inside(c,p,b))return;
        if(back){
            var at=Traversal.across(c,a,goal);
            if(at==null || at.distanceSquared(goal)>.01 || flat(a,b)>flat(goal,b)+.16 ||
                    !NarrowLane.fragile(a) && NarrowLane.fragile(goal))return;
        }else{
            if(t>until || !mate(c,p,partner) || !ordinary(c,s,p,a,b,t))return;
            double min=limit(BiteWindow.reach(p),far);
            if(flat(a,b)<min*min || !segment(c,s,p,a,goal,b,t,min) || !Survey.line(c,p,goal))return;
        }
        Precision.steer(c.wolf,goal,Pace.WALK);
    }
}
