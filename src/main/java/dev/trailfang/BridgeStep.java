package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;

/** A single safe way back across a one-block ridge on a narrow path.
 * Face it on level ground first. A native jump begun while turning 180
 * degrees can carry a wolf off the side even with a correct Paper path. */
final class BridgeStep {
    private Location start,lip,exit;
    private UUID foe;
    private long began,issued,retry;
    private boolean launched;

    void reset(){start=lip=exit=null;foe=null;launched=false;}

    private static boolean solid(Companion c,Player p,Location pad){
        if(!BridgeApproach.floor(c,p,pad) || Traversal.surface(c,pad,.01,.01)==null)return false;
        var block=pad.getBlock().getRelative(BlockFace.DOWN);
        return !ShoreApproach.waterBlock(block) && !block.isLiquid() &&
                !GuardDuty.webbed(pad,c.wolf.getWidth()*.5);
    }

    private boolean safe(Companion c,Pack.State s,Player p,long t){
        if(!solid(c,p,start) || !solid(c,p,lip) || !solid(c,p,exit) ||
                !solid(c,p,exit.clone().add(exit.getX()-lip.getX(),0,exit.getZ()-lip.getZ())) ||
                !LowStep.overhead(c,start,lip,lip.getY()) || !LowStep.overhead(c,exit,lip,lip.getY()) ||
                !Footing.clear(start,lip) || !Footing.clear(lip,exit) ||
                !c.motion.safeCombatPath(start,lip) || !c.motion.safeCombatPath(lip,exit) ||
                s.survey.trap(start,exit))return false;
        var h=s.enemy(p.getUniqueId());
        return h.tactics.trapCost(lip,t)<=0 && h.tactics.trapCost(exit,t)<=0;
    }

    private static boolean allowed(Companion c,Player p,Location a){
        var w=c.wolf;
        return c.canFight() && PursuitPolicy.chasing(c,p) && Evasion.threat(c,p,a) &&
                !c.restricted && !c.transferring && !c.emergencyRescue && !c.motion.airborne() &&
                !c.diving.active && c.kite==null && c.intercept==null && c.app.time>=c.recallUntil &&
                !w.isInWater() && !w.isInLava() && w.getFireTicks()<=0 && !w.isSitting() &&
                !w.isLeashed() && !w.isInsideVehicle() && w.getPassengers().isEmpty() &&
                w.isAware() && w.hasAI() && w.getWidth()<=1 && w.getHeight()<=1 &&
                !c.ownerSneaking() && !p.isInWater() && Stride.inside(c,p,a) &&
                !GuardDuty.needsExit(c,p,a) && Precision.controlled(w);
    }

    private boolean owns(Companion c,Pack.State s,Pathfinder nav){
        if(exit==null || s.goal!=exit || !s.controlling || !s.avoiding || !nav.hasPath())return false;
        var end=PathNodes.end(c,nav.getCurrentPath());
        return end!=null && end.getWorld()==exit.getWorld() && end.distanceSquared(exit)<.0001;
    }

    // Renew only this retreat, never a later rescue or a new opponent.
    boolean keep(Companion c,Pack.State s,Player p,Location a,Pathfinder nav,long t){
        if(exit==null || !launched)return false;
        boolean own=owns(c,s,nav);
        if(own && foe.equals(p.getUniqueId()) && t>=began && t-began<=32 &&
                a.getWorld()==exit.getWorld() && a.distanceSquared(exit)<16 && a.getY()>=exit.getY()-.02 &&
                p.getWorld()==exit.getWorld() && Math.abs(p.getLocation().getY()-exit.getY())<1.5 &&
                a.distance(p.getLocation())>Tactics.meleeReach(c.wolf.getWidth(),p.getWidth()) &&
                OwnerIntent.horizontalSquared(p.getLocation(),exit)>OwnerIntent.horizontalSquared(p.getLocation(),lip) &&
                allowed(c,p,a) && safe(c,s,p,t) &&
                !(c.wolf.isOnGround() && exit.distanceSquared(a)<.21))return true;
        if(own)nav.stopPathfinding();
        if(s.goal==exit){s.goal=null;s.avoiding=s.controlling=false;s.next=0;}
        reset();
        return false;
    }

    static boolean blockedAt(Location a,boolean x,double dir){
        for(int i=1;i<=2;i++){
            var check=a.clone().add(x?dir*i:0,0,x?0:dir*i);
            if(!Traversal.loaded(check))return false;
            if(!check.getBlock().isPassable())return true;
        }
        return false;
    }

    // Do not step right back over the ridge into an aimed gap. This
    // needs a seen opponent and a dry way across; it never invents cover.
    static boolean facing(Companion c,Pack.State s,Player p,Location a,Location b,Pack.Role role,
                          long t,double bite,double radius,BiteWindow window){
        boolean x=Math.abs(a.getX()-b.getX())>=Math.abs(a.getZ()-b.getZ());
        int sign=x?Integer.compare(b.getBlockX(),a.getBlockX()):Integer.compare(b.getBlockZ(),a.getBlockZ());
        if(sign==0 || (x?a.getBlockZ()!=b.getBlockZ():a.getBlockX()!=b.getBlockX()) ||
                !blockedAt(a,x,sign) || !allowed(c,p,a) || !Survey.supported(p,b) ||
                Hunt.inReach(c,p,a,.12) || !solid(c,p,a))return false;
        int dx=x?sign:0,dz=x?0:sign;
        var from=a.toBlockLocation().add(.5,0,.5);
        for(int i=1;i<=2;i++){
            var at=from.clone().add(dx*i,0,dz*i);
            if(!Traversal.loaded(at))return false;
            if(at.getBlock().isPassable()){
                if(!solid(c,p,at))return false;
                continue;
            }
            var far=at.clone().add(dx,0,dz);
            double gap=far.distance(b);
            return gap>bite+.12 && gap<=radius+.96 && solid(c,p,far) &&
                    solid(c,p,at.clone().add(0,1,0)) &&
                    BridgeApproach.open(at.clone().add(dz,0,dx)) &&
                    BridgeApproach.open(at.clone().add(-dz,0,-dx)) &&
                    window.aimed(c,s,p,far,b,role,t,bite);
        }
        return false;
    }

    boolean back(Companion c,Pack.State s,Player p,Location a,Location b,Pathfinder nav,long t,
                 boolean x,double dir){
        if(launched || t<retry || !c.wolf.isOnGround() || !allowed(c,p,a) ||
                Math.abs(a.getY()-b.getY())>.05 || Math.abs(a.getY()-a.getBlockY())>.01 ||
                !Traversal.loaded(a) || !Traversal.loaded(b) || !Stride.inside(c,p,b))return false;
        int dx=x?(int)dir:0,dz=x?0:(int)dir;
        var pad=a.toBlockLocation().add(.5,0,.5);
        if((x?pad.getBlockZ()!=b.getBlockZ():pad.getBlockX()!=b.getBlockX()) ||
                !BridgeApproach.open(pad.clone().add(dz,0,dx)) ||
                !BridgeApproach.open(pad.clone().add(-dz,0,-dx)))return false;
        if(exit==null || s.goal!=exit || t-issued>2 || t<issued || !foe.equals(p.getUniqueId()) ||
                exit.getWorld()!=a.getWorld() || exit.getY()!=a.getY() ||
                Math.signum((exit.getX()-a.getX())*dx+(exit.getZ()-a.getZ())*dz)!=1){
            reset();
            for(int i=1;i<=2;i++){
                var at=pad.clone().add(dx*i,0,dz*i);
                if(!Traversal.loaded(at) || OwnerIntent.horizontalSquared(a,at)>1.8*1.8)return false;
                if(at.getBlock().isPassable()){
                    if(!solid(c,p,at))return false;
                    continue;
                }
                var above=at.clone().add(0,1,0);
                if(!solid(c,p,above) || !BridgeApproach.open(at.clone().add(dz,0,dx)) ||
                        !BridgeApproach.open(at.clone().add(-dz,0,-dx)))return false;
                start=at.clone().add(-dx,0,-dz);
                lip=above;exit=at.clone().add(dx,0,dz);
                foe=p.getUniqueId();began=t;break;
            }
        }
        if(exit==null)return false;
        var v=c.wolf.getVelocity();
        if(Math.abs(x?v.getZ():v.getX())>.16 || !safe(c,s,p,t) || !solid(c,p,pad) ||
                Math.abs((x?a.getZ()-lip.getZ():a.getX()-lip.getX()))>.50 ||
                OwnerIntent.horizontalSquared(a,lip)>1.8*1.8 ||
                !LowStep.overhead(c,a,lip,lip.getY()) || s.survey.trap(a,lip)){
            reset();return false;
        }
        issued=t;
        if(t-began<3){
            Pack.hold(s,nav);
            s.stride.reset();s.precision.fine.clearGuide();
            s.goal=exit;s.flank=false;s.avoiding=true;s.next=0;
            if(Precision.steer(c.wolf,exit,Pace.WALK))return true;
        }else if(c.app.reservePath()){
            var path=nav.findPath(exit);
            if(route(c,path,a,lip,exit) && nav.moveTo(path,Pace.WALK)){
                launched=true;
                s.goal=exit;s.controlling=s.avoiding=true;s.flank=false;s.next=0;
                return true;
            }
            retry=t+5;
        }
        reset();return false;
    }

    static boolean route(Companion c,Pathfinder.PathResult path,Location a,Location lip,Location end){
        if(!Routes.usable(c,path,end,true) || PathNodes.end(c,path).distanceSquared(end)>.0001)return false;
        var points=PathNodes.steps(c,path);
        boolean up=false,down=false;
        double dx=end.getX()-lip.getX(),dz=end.getZ()-lip.getZ();
        int first=Math.max(0,path.getNextPointIndex());
        if(points.size()-first>4)return false;
        for(int i=first;i<points.size();i++){
            var node=points.get(i);
            if(!up && node.distanceSquared(lip)<.0001)up=true;
            else if(up){
                if(down || node.distanceSquared(end)>.0001)return false;
                down=true;
            }else if(node.getY()!=a.getY() || node.distanceSquared(a)>1.6 ||
                    Math.abs((node.getX()-lip.getX())*dz-(node.getZ()-lip.getZ())*dx)>.01 ||
                    (node.getX()-lip.getX())*dx+(node.getZ()-lip.getZ())*dz>-.99)return false;
        }
        return down;
    }
}
