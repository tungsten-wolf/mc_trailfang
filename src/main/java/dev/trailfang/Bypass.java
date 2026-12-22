package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import java.util.*;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/** Start with a lateral step and an exit. Use a short trail of turns only
 * when needed. A successful navigation request alone never creates a trail. */
final class Bypass {
    private Location origin,aim,lastGoal,entry;
    private List<Location> steps;
    private UUID task;
    private int index,preferred;
    private long until,last=-9999;
    private boolean path;
    boolean active(long t) {return steps!=null && last>=t-2 && t<until;}
    void reset() {origin=aim=lastGoal=entry=null;steps=null;task=null;path=false;until=0;index=0;}
    Location waypoint() {return lastGoal;}
    void abort(Companion c) {
        var nav=c.wolf.getPathfinder();
        if(path && nav.hasPath() && lastGoal!=null && nav.getCurrentPath()!=null) {
            var end=PathNodes.end(c,nav.getCurrentPath());
            if(end!=null && end.getWorld()==lastGoal.getWorld() && end.distanceSquared(lastGoal)<.29)
                nav.stopPathfinding();
        }
        reset();
    }

    static boolean within(Companion c,Location at) {
        if(c.wolf.getTarget() instanceof Player p)return Stride.inside(c,p,at);
        return c.sitHome==null;
    }

    static Location walk(Companion c,Location from,Location wish) {
        if(!Traversal.loaded(wish) || !within(c,wish) || !c.motion.safeCombatPath(from,wish))return null;
        return Traversal.walk(c,from,wish,true);
    }

    private boolean move(Companion c,Location from,Location to,double speed,long now) {
        Pathfinder nav=c.wolf.getPathfinder();
        if(path && nav.hasPath() && lastGoal!=null && lastGoal.distanceSquared(to)<.08) {
            var route=nav.getCurrentPath();
            if(route!=null && Routes.usable(c,route,to,true) && walk(c,from,PathNodes.end(c,route))!=null) {
                last=now;return true;
            }
        }
        if(Precision.steer(c.wolf,to,speed)) {
            if(nav.hasPath())nav.stopPathfinding();
            path=false;
        } else {
            if(!c.app.reservePath())return false;
            var route=nav.findPath(to);
            if(!Routes.usable(c,route,to,true))return false;
            Location end=PathNodes.end(c,route);
            if(!Stride.forward(from,to,end,.52) || !within(c,end) || walk(c,from,end)==null)return false;
            var points=PathNodes.steps(c,route);
            if(points.size()>5)return false;
            for(Location a:points)if(!within(c,a) || a.distanceSquared(from)>10)return false;
            if(!nav.moveTo(route,speed))return false;
            path=true;
        }
        last=now;lastGoal=to;
        return true;
    }

    private boolean begin(Companion c,Location from,Location target,List<Location> route,double speed) {
        if(route==null || route.isEmpty())return false;
        long now=c.app.time;
        steps=route;index=0;origin=from.clone();aim=target.clone();task=Trail.task(c);
        // Remember the actual blocked line, independent of any later
        // sideways movement. A clear ray from the side alone is not a change.
        Vector line=target.toVector().subtract(from.toVector()).setY(0);
        entry=from.clone().add(line.multiply(Math.min(1,1.4/line.length())));
        double distance=0;
        Location prev=from;
        for(Location step:steps) {distance+=prev.distance(step);prev=step;}
        until=now+Math.max(14,(int)Math.ceil(distance*7));
        if(move(c,from,steps.getFirst(),speed,now))return true;
        reset();
        return false;
    }

    // Only reconsider the entrance while still beside it. Check the original
    // obstruction and a longer walk from the wolf's current position, so a
    // second closed door or a newly dug hole cannot cancel a useful detour.
    private boolean reopened(Companion c,Location from,Location target) {
        if(index>1 || from.distanceSquared(origin)>2.25 || Trail.penalty(c,entry)>0 ||
                walk(c,origin,entry)==null)return false;
        Vector towards=target.toVector().subtract(from.toVector()).setY(0);
        double distance=towards.length();
        if(distance<.72)return false;
        Location end=from.clone().add(towards.multiply(Math.min(1,2.9/distance)));
        return end.distanceSquared(target)<entry.distanceSquared(target)+.01 &&
                Trail.penalty(c,end)==0 && walk(c,from,end)!=null;
    }

    boolean resume(Companion c,Location from,Location target,double speed) {
        long now=c.app.time;
        if(!active(now) || target.getWorld()!=aim.getWorld() || !Objects.equals(Trail.task(c),task) ||
                aim.distanceSquared(target)>12.25)return false;
        Location next=steps.get(index);
        if(from.distanceSquared(next)<(index+1==steps.size()?.09:.08)) {
            if(index+1==steps.size()) {
                Trail.crossed(c,origin,steps);
                return false;
            }
            if(walk(c,from,steps.get(index+1))!=null)next=steps.get(++index);
            else if(from.distanceSquared(next)<.0064)return false;
        }
        if(reopened(c,from,target))return false;
        // The upcoming corner and its exit both need to remain safe.
        Location a=walk(c,from,next);
        if(a==null || a.distanceSquared(next)>.008 || Trail.penalty(c,a)>=3 ||
                index+1<steps.size() && walk(c,a,steps.get(index+1))==null)return false;
        return move(c,from,a,speed,now);
    }

    boolean plan(Companion c,Location from,Location target,Vector ray,double speed,boolean bridge) {
        long t=c.app.time;
        double gap=Math.sqrt(OwnerIntent.horizontalSquared(from,target));
        double length=Math.min(2.36,gap);
        if(length<.8)return false;
        if(begin(c,from,target,Trail.recall(c,from,target),speed))return true;
        int sign=preferred!=0?preferred:((c.wolf.getEntityId()&1)==0?1:-1);
        if(c.wolf.getTarget() instanceof Player p && c.wolf.hasLineOfSight(p) && !p.isBlocking()) {
            Vector front=target.getDirection().setY(0);
            if(front.lengthSquared()>.03) {
                front.normalize();
                int wall=Pack.role(p,c.ownerId).habits.obstructed(p,target,front,t);
                if(wall!=0 && Math.abs(front.dot(ray))>.55)sign=front.dot(ray)<0?wall:-wall;
            }
        }
        // A waypoint near a node centre is much more useful if Paper is
        // the only controller. Never request an unreachable microscopic turn.
        double[] shifts=bridge ? new double[]{.21,.39,.60,.89,1.06,1.41,1.93,2.36} :
                new double[]{1,2};
        List<Location> fallback=null;
        double best=Double.POSITIVE_INFINITY;
        for(double shift:shifts) for(int side:new int[]{sign,-sign}) {
            Location corner=from.clone().add(ray.getZ()*shift*side,0,-ray.getX()*shift*side);
            Location a=walk(c,from,corner);
            if(a==null)continue;
            Location ahead=a.clone().add(ray.clone().multiply(length));
            Location b=walk(c,a,ahead);
            if(b==null || b.distance(target)>from.distance(target)-.16)continue;
            double risk=Trail.penalty(c,a)+Trail.penalty(c,b);
            if(risk>0) {
                if(risk<best){fallback=List.of(a,b);best=risk;}
                continue;
            }
            if(begin(c,from,target,List.of(a,b),speed)){preferred=side;return true;}
            if(!bridge && c.app.paths>=c.app.cfg.pathBudget)return false;
        }
        if(begin(c,from,target,Detour.find(c,from,target,ray),speed))return true;
        return best<3 && begin(c,from,target,fallback,speed);
    }
}
