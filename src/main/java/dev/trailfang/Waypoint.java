package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/** A path all the way to an enemy's feet can fail on an inset surface
 * or behind a row of openings. Try an intermediate floor, still outside
 * melee reach. This never acquires a target or follows a partial path. */
final class Waypoint {
    private Location start,exit;
    private long leaveUntil,lastExit;
    private long since,seen,next;
    private int attempt;

    void reset(){start=exit=null;attempt=0;next=0;}

    private static boolean allowed(Companion c,Pack.State s,Player p,Location a,Location b,long t){
        var w=c.wolf;
        return w.getTarget()==p && !w.isSitting() && w.isAware() && w.hasAI() && w.isValid() &&
                !w.isDead() && !w.isInWater() && !w.isInLava() && w.getFireTicks()<=0 &&
                !w.isInsideVehicle() && !w.isLeashed() && w.getPassengers().isEmpty() &&
                c.free() && c.canFight() && !c.ownerSneaking() && !c.onUrgentMission() &&
                !c.restricted && !c.transferring && !c.emergencyRescue && !c.motion.airborne() &&
                !c.diving.active && c.kite==null && c.escape==null && c.intercept==null &&
                !c.retreating && !c.returningHome && !c.returningToOwner && t>=c.recallUntil &&
                Evasion.threat(c,p,a) && !p.isInWater() && PursuitPolicy.chasing(c,p) &&
                !PursuitPolicy.ranged(p,c) && !s.evasion.pressured(t) &&
                !s.enemy(p.getUniqueId()).disengage.active(t,b,true) &&
                Stride.inside(c,p,a) && Stride.inside(c,p,b) && Traversal.loaded(a) &&
                Traversal.loaded(b) && !GuardDuty.needsExit(c,p,a) && !s.survey.trap(a,b) &&
                PvpTactics.aimedHazardBlock(p)==null;
    }

    private static Location pad(Companion c,Pack.State s,Player p,Location a,Location b,
                                int x,int y,int z,long t,double keep){
        var q=new Location(a.getWorld(),x+.5,y,z+.5);
        if(!Traversal.loaded(q) || OwnerIntent.horizontalSquared(q,b)<keep*keep ||
                q.distance(b)>a.distance(b)-1.2 || q.distanceSquared(a)<2.25)return null;
        var floor=Traversal.surface(c,q,.05,.09);
        if(floor==null || NarrowLane.unsafe(floor) || !Stride.dry(c,p,floor,null) || !Perch.guardRoom(c,floor) ||
                !Bypass.within(c,floor) || Landing.touchesSculk(floor) || s.survey.rejected(a,floor) ||
                s.survey.trap(a,floor) || s.enemy(p.getUniqueId()).tactics.trapCost(floor,t)>0 ||
                Hunt.inReach(c,p,floor,.65))return null;
        return floor;
    }

    // Prefer a landing on the same deck, several blocks short of the
    // opponent. Otherwise look for a few blocks of real progress ahead.
    private static Location select(Companion c,Pack.State s,Player p,Location a,Location b,
                                   long t,double keep,int pass,boolean high,boolean sight){
        double dx=a.getX()-b.getX(),dz=a.getZ()-b.getZ(),d=Math.hypot(dx,dz);
        if(high && pass%3!=2){
            boolean x=Math.abs(dx)>=Math.abs(dz);
            for(int i=0;i<4;i++){
                double offset=Math.ceil(keep)+i+pass%3;
                int u=b.getBlockX()+(x?(int)Math.copySign(offset,dx):0);
                int v=b.getBlockZ()+(!x?(int)Math.copySign(offset,dz):0);
                var at=pad(c,s,p,a,b,u,(int)Math.round(b.getY()),v,t,keep);
                if(at!=null && Survey.line(c,p,at))return at;
            }
        }
        if(!sight)return null;
        double step=Math.min(d-keep-.32,pass%3==0?5.2:3.7);
        if(step<1.45)return null;
        double skew=pass%3==0?0:pass%3==1?1.18:-1.18;
        for(int i=0;i<3;i++){
            double side=i==0?skew:i==1?1.2:-1.2;
            int x=Location.locToBlock(a.getX()+(-step*dx+side*dz)/d);
            int z=Location.locToBlock(a.getZ()+(-step*dz-side*dx)/d);
            for(int y:new int[]{0,1,-1}){
                var at=pad(c,s,p,a,b,x,a.getBlockY()+y,z,t,keep);
                if(at!=null)return at;
            }
        }
        return null;
    }

    // Back through the only open side. No pursuit or targeting through
    // the obstruction. Stop on changed geometry, sight, path or threat.
    private boolean leave(Companion c,Pack.State s,Player p,Location a,Location b,Pathfinder nav,
                          long t,Location q){
        if(c.sitHome==null || !AfterRetreat.ready(c,s,p,a,t) || c.hazardAt(a) ||
                NarrowLane.unsafe(q) || !AfterRetreat.pad(c,s,p,a,q,t) ||
                !BiteWindow.outward(a.getX()-b.getX(),a.getZ()-b.getZ(),q.getX()-a.getX(),
                        q.getZ()-a.getZ(),Math.sqrt(OwnerIntent.horizontalSquared(a,b))) ||
                Traversal.walk(c,a,q,true)==null || Evasion.crowd(c,q,t)>.45 ||
                !s.support.guard(c,s,p,a,q,nav,t))return false;
        exit=q;lastExit=t;start=null;return true;
    }

    boolean move(Companion c,Pack.State s,Player p,Location a,Location b,Pathfinder nav,long t){
        double f=OwnerIntent.horizontalSquared(a,b);
        if(exit!=null){
            var q=exit;
            exit=null;
            if(t>lastExit && t-lastExit<=3 && t<=leaveUntil && s.goal==q && s.controlling &&
                    s.avoiding && f>=25 && f<=196 && !nav.hasPath() && a.getWorld()==q.getWorld() &&
                    a.distanceSquared(q)>.18 && !Evasion.visible(c,p) && allowed(c,s,p,a,b,t) &&
                    leave(c,s,p,a,b,nav,t,q))return true;
        }
        if(f<25 || f>NavRange.BLOCKS*NavRange.BLOCKS ||
                !s.stride.waypoint() && (nav.hasPath() || !c.wolf.isOnGround())){start=null;return false;}
        if(!s.stride.waypoint()){
            if(start==null || start.getWorld()!=a.getWorld() || start.distanceSquared(a)>.04 ||
                    t<seen || t-seen>4){start=a.clone();since=t;attempt=0;}
            seen=t;
            if(t-since<10 || t<next || c.app.paths>=c.app.cfg.pathBudget)return false;
            next=t+10;
        }
        double keep=BiteWindow.reach(p)+1.32;
        if(f<=keep*keep || !allowed(c,s,p,a,b,t)){start=null;return false;}
        if(s.stride.waypoint()){
            start=null;
            return s.goal!=null && s.goal.getWorld()==a.getWorld() && !NarrowLane.unsafe(s.goal) &&
                    !s.survey.trap(a,s.goal) && !s.survey.rejected(a,s.goal) &&
                    s.enemy(p.getUniqueId()).tactics.trapCost(s.goal,t)<=0 &&
                    s.stride.keep(c,s,p,a,nav,null,Stride.Kind.WAYPOINT);
        }
        boolean sight=Evasion.visible(c,p);
        double rise=b.getY()-a.getY();
        boolean high=rise>1.7 && rise<=5 && Survey.supported(p,b);
        if(!high && !sight && f<=196 && Math.abs(rise)<=1.15 && c.sitHome!=null){
            var q=Enclosure.pocket(c,a);
            if(q==null)return false;
            leaveUntil=t+16;
            return leave(c,s,p,a,b,nav,t,q);
        }
        if(!high && (!sight || Math.abs(rise)>1.15))return false;
        var at=select(c,s,p,a,b,t,keep,attempt++,high,sight);
        return at!=null && s.stride.issue(c,s,p,a,nav,null,at,Stride.Kind.WAYPOINT,48);
    }
}
