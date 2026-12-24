package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;

/** Over a composter, a hopper, an anvil or a post. The block rules see neither
 * a floor nor a gap in them, so a wolf used to press its nose against one for
 * as long as the enemy stood behind it. The hitbox mesh knows where the paws
 * hold on such a rim. Use it for this one obstacle, then hand back control. */
final class Vault {
    private static final int LIMIT=70, STILL=12, MOST_VISITS=1500;
    /** How far to walk up to the block, and how far once the enemy looks away. */
    private static final double NEAR=2.2, OPEN=4.2;
    private final MeshRoute route=new MeshRoute(true);
    private HitboxMesh.Search search;
    private Location start,beyond;
    private long probe,since,sent=-100;

    void reset() { route.stop();search=null;start=beyond=null;probe=0;sent=-100; }

    boolean active(long t) { return beyond!=null && t>=sent && t-sent<=4; }
    boolean steering(long t) { return route.steering(t); }
    boolean walking(Companion c) { return route.walking(c); }
    /** This jump has a checked landing, on a wall top as well. */
    boolean leaping(Companion c) { return active(c.app.time) && route.steering(c.app.time) && !route.walking(c); }
    void carry(Companion c,long t) { if(active(t))route.carry(c,t); }

    /** One jump high, and nothing the ordinary step takes for a floor. */
    static boolean odd(Block b,double y) {
        if(b.getType().isAir() || b.isLiquid() || ShoreApproach.waterBlock(b) || Traversal.footing(b) ||
                Landing.danger(b.getType()) && !LowStep.point(b))return false;
        double top=0;
        for(var box:b.getCollisionShape().getBoundingBoxes())top=Math.max(top,box.getMaxY());
        double rise=b.getY()+top-y;
        return rise>.6 && rise<=1.1;
    }

    private static boolean beside(Location a,Location b,double near) {
        for(int i=-1;i<=1;i++)for(int j=-1;j<=1;j++) {
            var q=a.clone().add(i,.01,j);
            if((i!=0 || j!=0) && Traversal.loaded(q) && odd(q.getBlock(),a.getY()))return true;
        }
        // Or a step further on, where the wolf waits outside of the blade.
        double x=b.getX()-a.getX(),z=b.getZ()-a.getZ(),far=Math.hypot(x,z);
        for(double k=1;k<near && k<far;k+=.4) {
            var q=a.clone().add(x/far*k,.01,z/far*k);
            if(Traversal.loaded(q) && odd(q.getBlock(),a.getY()))return true;
        }
        return false;
    }

    private static boolean solid(World w,double x,double y,double z) {
        var at=new Location(w,x,y+.01,z);
        return Traversal.loaded(at) && Traversal.footing(at.getBlock().getRelative(BlockFace.DOWN));
    }

    /** The first real floor on the route behind a hop that begins right here. */
    private static Location behind(World w,Location a,List<HitboxMesh.Mark> marks,double near) {
        boolean up=false;
        var from=MeshRoute.point(a);
        for(var mark:marks) {
            var to=mark.at();
            if(!up) {
                if(mark.leap()) {
                    if(to.y()<=a.getY()+.6 || to.flat(MeshRoute.point(a))>near)return null;
                    up=true;
                }
            } else if(mark.leap()) {
                double x=to.x()+mark.nx()*.35,z=to.z()+mark.nz()*.35;
                if(solid(w,x,to.y(),z))return new Location(w,x,to.y(),z);
            } else {
                double length=from.flat(to);
                for(double d=0;d<=length;d+=.2) {
                    double part=length<1e-6?0:d/length;
                    double x=from.x()+(to.x()-from.x())*part,z=from.z()+(to.z()-from.z())*part;
                    if(solid(w,x,to.y(),z))return new Location(w,x,to.y(),z);
                }
            }
            from=to;
        }
        return null;
    }

    private static boolean ready(Companion c,Pack.State s,Player p,Location a) {
        return !c.ownerSneaking() && !c.wolf.isInWater() && !Reputation.intervening(c) && PursuitPolicy.chasing(c,p) &&
                c.canFight() && Stride.inside(c,p,a);
    }

    /** A paw on a rim cannot dodge. Within the blade, go only for a bite. */
    private static boolean worth(Companion c,Pack.State s,Player p,Location a,Location q,long t,double dot) {
        // On a ledge there is no room to stop, or to be pushed.
        double margin=WayDown.roomy(q.getWorld(),q.getBlockX(),(int)Math.floor(q.getY()+.01),q.getBlockZ())?.15:.6;
        if(!Hunt.inReach(c,p,q,margin) && !Hunt.inReach(c,p,a,.15))return true;
        return c.nextAttack<=t+8 && !p.isBlocking() && (dot<.35 || s.enemy(p.getUniqueId()).tactics.opening(p,t));
    }

    boolean move(Companion c,Pack.State s,Player p,Location a,Location b,Pathfinder nav,long t,
                 double d,double bite,double dot,boolean visible,boolean beaten) {
        if(beyond!=null) {
            if(!active(t) || t-since>LIMIT || !ready(c,s,p,a) || a.getWorld()!=beyond.getWorld() || passed(c,a)) {
                stop(s,t,passed(c,a)?t:t+20);
                return false;
            }
            if(!route.move(c,a,b,Pace.WALK,true)) {
                // Still in the air, or the shared time of this tick is spent.
                if(t-sent>3) {stop(s,t,t+20);return false;}
                return true;
            }
            claim(s,nav,t);
            return true;
        }
        double near=dot<.35?OPEN:NEAR;
        if(t<probe || beaten || d<=bite || d>14 || !c.wolf.isOnGround() || nav.hasPath() || !s.progress.stuck(t,STILL) ||
                Math.abs(b.getY()-a.getY())>4 || !ready(c,s,p,a) || !beside(a,b,near) ||
                // The block itself hides the enemy from a wolf with its nose against it.
                !visible && !Survey.line(c,p,a.clone().add(0,1,0))) {
            search=null;
            return false;
        }
        var mesh=c.app.meshes.of(a.getWorld(),t);
        long began=System.nanoTime();
        if(!c.app.meshes.available(began))return false;
        try {
            if(search==null || search.start.flat(MeshRoute.point(a))>.5 || search.end.flat(MeshRoute.point(b))>2)
                search=mesh.new Search(MeshRoute.point(a),MeshRoute.point(b),MOST_VISITS);
            if(!c.app.meshes.run(search,began))return false;
        } finally {
            c.app.meshes.charge(began);
        }
        var marks=search.route();
        var landing=behind(a.getWorld(),a,marks,near);
        search=null;
        if(landing==null || !Stride.inside(c,p,landing) || !Perch.guardRoom(c,landing) || !Bypass.within(c,landing) ||
                c.hazardAt(landing) || Landing.touchesSculk(landing)) {
            probe=t+15;
            return false;
        }
        if(!worth(c,s,p,a,landing,t,dot)) {
            probe=t+3;
            return false;
        }
        start=a.clone();beyond=landing;since=sent=t;
        route.begin(c,a,b,marks);
        if(!route.move(c,a,b,Pace.WALK,true)) {stop(s,t,t+8);return false;}
        claim(s,nav,t);
        return true;
    }

    private boolean passed(Companion c,Location a) {
        double x=beyond.getX()-start.getX(),z=beyond.getZ()-start.getZ();
        return c.wolf.isOnGround() && (a.getX()-start.getX())*x+(a.getZ()-start.getZ())*z>=.85*(x*x+z*z) &&
                solid(a.getWorld(),a.getX(),a.getY(),a.getZ());
    }

    private void claim(Pack.State s,Pathfinder nav,long t) {
        if(nav.hasPath())nav.stopPathfinding();
        s.stride.reset();
        s.goal=null;s.next=0;s.controlling=true;s.avoiding=s.flank=false;
        sent=t;
    }

    private void stop(Pack.State s,long t,long again) {
        route.stop();
        start=beyond=null;search=null;
        probe=again;
        s.next=0;s.controlling=false;
    }
}
