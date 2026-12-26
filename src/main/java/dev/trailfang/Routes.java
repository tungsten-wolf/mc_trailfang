package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;

/** Local, bounded alternative to the native route. Never relax the safety gates. */
final class Routes {
    private Routes() {}
    private static final int[][] SIDES={{1,0},{0,1},{-1,0},{0,-1}};

    static boolean exit(Companion c,Location from) {
        LivingEntity foe=c.wolf.getTarget();
        for(int[] side:SIDES) {
            Location p=from.clone().add(side[0],0,side[1]);
            if(foe!=null && foe.getWorld()==from.getWorld() &&
                    p.distanceSquared(foe.getLocation())+.1<from.distanceSquared(foe.getLocation())) continue;
            if(Traversal.pad(c,p)!=null && Footing.clear(from,p) && c.motion.safePath(from,p)) return true;
        }
        return false;
    }

    // A margin beside fire is still not permission to walk through fire. The
    // estimated arrival must leave several ticks on the corresponding effect.
    static double terrain(Vitals v,Location at,double dy,int eta) {
        if(!Traversal.loaded(at)) return Double.POSITIVE_INFINITY;
        World w=at.getWorld();
        int x=at.getBlockX(),y=at.getBlockY(),z=at.getBlockZ();
        Material body=w.getBlockAt(x,y,z).getType(), floor=w.getBlockAt(x,y-1,z).getType();
        double risk=0;
        // Only change the relative cost of already traversable options.
        // Respiration does not guarantee air, nor do boots make a cliff safe.
        if (body==Material.WATER) risk+=(v.breathing(eta)?.37:1.55-.10*v.breath)*(1-.18*v.depth);
        if (floor==Material.SOUL_SAND || floor==Material.MUD || floor==Material.HONEY_BLOCK) risk+=(floor==Material.SOUL_SAND?.6-.16*v.soul:.6)/v.speed;
        if (floor==Material.ICE || floor==Material.BLUE_ICE || floor==Material.PACKED_ICE) risk+=.24+.26*v.speed;
        if (dy<-.8) risk+=(-dy-.7)*(v.gentleFall(eta)?.07:.67*(1-.12*v.feather));
        if (dy>.6) risk+=dy*(v.spring(eta) || v.steps && dy<=1.01?.10:.54/v.speed);
        boolean fire=false,ledge=false;
        for(int[] delta:SIDES) {
            int i=x+delta[0],j=z+delta[1];
            if (!w.isChunkLoaded(i>>4,j>>4)) { ledge=true; continue; }
            Material m=w.getBlockAt(i,y-1,j).getType();
            fire|=Footing.hot(m)||Footing.hot(w.getBlockAt(i,y,j).getType());
            if(m==Material.AIR && y>=w.getMinHeight()+4 &&
                    w.getBlockAt(i,y-2,j).isPassable() && w.getBlockAt(i,y-3,j).isPassable()
                    && w.getBlockAt(i,y-4,j).isPassable()) ledge=true;
        }
        if(fire) risk+=v.fireproof(eta)?.24:1.95;
        if(ledge) risk+=1.35;
        return risk*(.35+1.48*v.exposure);
    }

    static int eta(Vitals v,double blocks) {
        return (int)Math.ceil(blocks/Pace.progress(v.speed));
    }

    static double assess(Companion c,Vitals v,Location from,PathResult path) {
        List<Location> points=PathNodes.steps(c,path);
        int start=Math.max(0,path.getNextPointIndex());
        double risk=0, dist=0;
        Location prev=from;
        for(int i=start;i<Math.min(start+8,points.size());i++) {
            Location p=points.get(i);
            if(p.getWorld()!=from.getWorld())return Double.POSITIVE_INFINITY;
            dist+=prev.distance(p);
            if(dist>.18) risk+=terrain(v,p,p.getY()-prev.getY(),eta(v,dist));
            prev=p;
        }
        return risk;
    }

    static boolean usable(Companion c,PathResult path,Location goal,boolean dry) {
        if(path==null || !path.canReachFinalPoint())return false;
        Location end=PathNodes.end(c,path);
        if(end==null || end.getWorld()!=goal.getWorld() || end.distanceSquared(goal)>2.25)return false;
        List<Location> points=PathNodes.steps(c,path);
        int start=Math.max(0,path.getNextPointIndex());
        if(start>=points.size()) return false;
        Location prev=c.wolf.getLocation();
        for(int i=start;i<points.size();i++) {
            Location p=points.get(i);
            if (i==start && p.getWorld()==prev.getWorld() && p.distanceSquared(prev)<.04) continue;
            if(!Traversal.edge(prev,p,c) || !Traversal.step(p,c) || Counterplay.pitted(c,p) ||
                    !c.motion.safeCombatPath(prev,p) || prev.getY()-p.getY()>3.05 && !p.getBlock().isLiquid() ||
                    dry && (Traversal.pad(c,p)==null || !Bank.land(prev,p))) return false;
            prev=p;
        }
        return true;
    }

    static boolean continuePath(Companion c,Pack.State state,Pathfinder nav,long now,Location hazard) {
        return validate(c,state,nav,now,hazard,false);
    }

    // Only protect an existing route while the next node is the lip that
    // triggered this jump. As soon as it advances, ordinary plans may resume.
    static boolean landing(Companion c,Pack.State state,Pathfinder nav,long now) {
        return state.footstep.airborne(c,now) && validate(c,state,nav,now,null,true);
    }

    private static boolean validate(Companion c,Pack.State state,Pathfinder nav,long now,Location hazard,boolean landing) {
        if(!nav.hasPath())return !landing;
        PathResult path=nav.getCurrentPath();
        if(path==null)return false;
        boolean jump=state.footstep.airborne(c,now);
        if(!jump && now<state.validateAt && hazard==null){
            Location next=PathNodes.next(c,path);
            Location here=c.wolf.getLocation();
            if(next==null || next.getWorld()!=here.getWorld() || !Traversal.loaded(next))return false;
            // A leaf can decay or fill with water between validations.
            // Cache the route, never the support of the next step.
            if(!Traversal.special(next) && !Traversal.shoulders(here,next,c.wolf.getWidth()*.5)
                    && Traversal.pad(c,next)!=null)return true;
        }
        state.validateAt=now+3;
        List<Location> points=PathNodes.steps(c,path);
        int start=Math.max(0,path.getNextPointIndex());
        Location prev=c.wolf.getLocation();
        if(landing && start>=points.size())return false;
        for(int i=start;i<Math.min(start+2,points.size());i++){
            Location next=points.get(i);
            boolean crossing=jump && i==start && hazard==null &&
                    state.footstep.ascending(c,prev,next,now);
            if(landing && i==start && !crossing)return false;
            if(PvpTactics.nearAvoid(next,hazard) || !crossing && !Traversal.edge(prev,next,c) ||
                    !c.motion.safeCombatPath(prev,next) || Traversal.pad(c,next)==null || !Bank.land(prev,next))return false;
            prev=next;
        }
        return true;
    }

    static boolean chasing(Companion c) {
        boolean enhancedFollow=c.app!=null && c.app.cfg!=null && c.app.cfg.initialized &&
                c.app.cfg.enhancedFollowPathfinding && c.goal!=null && c.goal.followingOwner() &&
                c.sitHome==null && !c.ownerSneaking();
        return c.escape==null && c.kite==null && c.intercept==null && !c.diving.active &&
                !c.wolf.isInWater() && c.wolf.getFireTicks()<=0 &&
                (c.wolf.getTarget()!=null || enhancedFollow || c.errand!=null);
    }

    static PathResult pick(Pathfinder nav,Location end,Companion c) {
        PathResult path=chasing(c)?NavRange.find(c,nav,end):nav.findPath(end);
        long t=c.app.time;
        Pack.State s=Pack.state(c);
        if (c.escape!=null || c.kite!=null || c.intercept!=null || c.wolf.isInWater() ||
                c.sitHome!=null || c.rest.spot!=null || c.diving.active || c.wolf.getFireTicks()>0 ||
                c.urgent || t<s.checkRoute || c.wolf.getWorld()!=end.getWorld() ||
                path==null || path.getFinalPoint()==null || !path.canReachFinalPoint()) return path;
        Location from=c.wolf.getLocation();
        double dx=end.getX()-from.getX(), dz=end.getZ()-from.getZ(), len=Math.hypot(dx,dz);
        if(len<3.25) return path;
        Vitals v=Vitals.of(c);
        double warning=Trail.cost(c,path);
        double best=assess(c,v,from,path)+warning;
        if (best<1.65) return path;
        s.checkRoute=t+10;
        double step=Math.min(warning>=3?2.15:4,len*.74);
        int first=(c.wolf.getEntityId()&1)==0 ? 1 : -1;
        for(int side:new int[]{first,-first}) {
            Location at=from.clone().add((dx*step-dz*side*2)/len,0,(dz*step+dx*side*2)/len);
            Location way=Traversal.pad(c,at.toBlockLocation().add(.5,0,.5));
            if(way==null || way.distance(end)>from.distance(end)-.65 ||
                    terrain(v,way,0,eta(v,step))+.65>=best) continue;
            if(!c.app.reservePath()) break;
            PathResult other=nav.findPath(way);
            if(!usable(c,other,way,true) || PathNodes.end(c,other).distance(end)>from.distance(end)-.65 ||
                    other.getPoints().size()>10) continue;
            double penalty=.55+Math.max(0,other.getPoints().size()-step)*.2;
            double cost=assess(c,v,from,other)+Trail.cost(c,other)+penalty;
            if(cost<best){best=cost;path=other;}
        }
        return path;
    }
}
