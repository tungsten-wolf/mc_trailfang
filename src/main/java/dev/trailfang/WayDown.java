package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

/** Steps off a narrow top, or out of a notch in it. Vanilla paths stop at
 * three blocks, so a wolf on a wall four blocks up has no path at all and
 * used to stand in the sword arc. Look a few cells around for real, open
 * ground, then walk or fall there with the ordinary move control. */
final class WayDown {
    static final int DROP=5;
    private static final int[][] SIDES={{1,0},{-1,0},{0,1},{0,-1},{1,1},{1,-1},{-1,1},{-1,-1}};

    /** One cell to stand in. The coordinates are the paws, at the cell centre. */
    record Spot(int x,int y,int z,Spot from,double cost,int depth,int fall) {
        Location at(World w) { return new Location(w,x+.5,y,z+.5); }
        /** The columns between the previous cell and this one, both included. */
        boolean covers(int a,int b) {
            return a>=Math.min(from.x,x) && a<=Math.max(from.x,x) && b>=Math.min(from.z,z) && b<=Math.max(from.z,z);
        }
        Spot dearer(double by) { return new Spot(x,y,z,from,cost+by,depth,fall); }
    }

    private List<Spot> route;
    private Location goal;
    private int index;
    private final Map<Long,Long> failed=new HashMap<>();
    private long since;
    private long until,probe,sent=-1,again=-1;

    void reset() {
        route=null;goal=null;index=0;failed.clear();
        until=probe=0;sent=again=-1;
    }

    boolean active(long t) { return route!=null && t>=sent && t-sent<=4 && t<until; }

    /** The edge brake stops a wolf in front of any drop of four blocks. Let it
     * past only into the checked cell this route is about to enter. */
    static boolean planned(Companion c,Location to) {
        var state=Pack.data.get(c);
        if(state==null)return false;
        var way=state.wayDown;
        if(!way.active(c.app.time) || way.goal!=state.goal || way.goal.getWorld()!=to.getWorld())return false;
        return way.route.get(way.index).covers(to.getBlockX(),to.getBlockZ());
    }

    /** Vanilla fall damage of a plain drop, before armour. */
    static int damage(int drop) { return Math.max(0,drop-3); }

    private static Block block(World w,int x,int y,int z) { return w.getBlockAt(x,y,z); }

    // Webs slow a fall, they do not hurt. Everything else on the way has to be air.
    private static boolean open(World w,int x,int y,int z) {
        var b=block(w,x,y,z);
        if(b.getType()==Material.COBWEB)return true;
        return b.isPassable() && !b.isLiquid() && !Landing.danger(b.getType()) && !ShoreApproach.waterBlock(b);
    }

    private static boolean floor(World w,int x,int y,int z) {
        var b=block(w,x,y,z);
        return Traversal.footing(b) && !Landing.danger(b.getType()) && !Landing.sculkTrigger(b.getType()) &&
                !Mechanisms.loose(b);
    }

    /** Falls from the open cell at y to the first floor below, or null. */
    private static Integer land(World w,int x,int y,int z,int max) {
        if(y-max-1<=w.getMinHeight())return null;
        for(int k=0;k<=max;k++) {
            if(floor(w,x,y-1-k,z))return y-k;
            if(!open(w,x,y-1-k,z))return null;
        }
        return null;
    }

    static List<Spot> around(World w,Spot s,int max) {
        List<Spot> out=new ArrayList<>(8);
        for(int[] d:SIDES) {
            int x=s.x+d[0],z=s.z+d[1];
            if(!w.isChunkLoaded(x>>4,z>>4))continue;
            boolean corner=d[0]!=0 && d[1]!=0;
            // A paw may not clip either shoulder of a diagonal step.
            if(corner && !(open(w,x,s.y,s.z) && open(w,x,s.y+1,s.z) && open(w,s.x,s.y,z) && open(w,s.x,s.y+1,z)))continue;
            if(open(w,x,s.y,z) && open(w,x,s.y+1,z)) {
                var y=land(w,x,s.y,z,max);
                if(y!=null)out.add(next(w,s,x,y,z,corner?1.4:1));
                continue;
            }
            if(corner)continue;
            // One ordinary jump: onto a full block, or across a hollow rim.
            var rim=block(w,x,s.y,z);
            if(open(w,x,s.y,z) || rim.isLiquid() || Landing.danger(rim.getType()) && !LowStep.point(rim) || Mechanisms.loose(rim) ||
                    rim.getBoundingBox().getMaxY()>s.y+1.001 || !open(w,s.x,s.y+2,s.z) ||
                    !open(w,x,s.y+1,z) || !open(w,x,s.y+2,z))continue;
            if(floor(w,x,s.y,z)) {
                out.add(next(w,s,x,s.y+1,z,2));
                continue;
            }
            int fx=x+d[0],fz=z+d[1];
            if(!w.isChunkLoaded(fx>>4,fz>>4) || !open(w,fx,s.y,fz) || !open(w,fx,s.y+1,fz) || !open(w,fx,s.y+2,fz))continue;
            var y=land(w,fx,s.y,fz,max-1);
            if(y!=null)out.add(next(w,s,fx,y,fz,4));
        }
        return out;
    }

    private static Spot next(World w,Spot s,int x,int y,int z,double cost) {
        int fall=Math.max(0,s.y-y);
        if(block(w,x,y,z).getType()==Material.COBWEB || block(w,x,y+1,z).getType()==Material.COBWEB)cost+=4;
        return new Spot(x,y,z,s,s.cost+cost+damage(fall)*1.5,s.depth+1,s.fall+damage(fall));
    }

    /** At least three sides to step to, on real floor within one block. A
     * wall top, a notch and a hollow between barrels all fail this. */
    static boolean roomy(World w,int x,int y,int z) {
        int n=0;
        for(int i=0;i<4;i++) {
            int[] d=SIDES[i];
            int a=x+d[0],b=z+d[1];
            if(!w.isChunkLoaded(a>>4,b>>4))return false;
            for(int k=-1;k<=1;k++)
                if(floor(w,a,y+k-1,b) && open(w,a,y+k,b) && open(w,a,y+k+1,b) &&
                        block(w,a,y+k,b).getType()!=Material.COBWEB) {n++;break;}
        }
        return n>=3;
    }

    /** No side to step to, and something to hop over in at least one of them. */
    static boolean pocket(Location a) {
        World w=a.getWorld();
        int x=a.getBlockX(),y=(int)Math.floor(a.getY()+.01),z=a.getBlockZ();
        boolean rim=false;
        for(int i=0;i<4;i++) {
            int e=x+SIDES[i][0],f=z+SIDES[i][1];
            if(!w.isChunkLoaded(e>>4,f>>4) || open(w,e,y,f) && open(w,e,y+1,f))return false;
            rim|=Vault.odd(block(w,e,y,f),y);
        }
        return rim;
    }

    private static boolean suits(Companion c,Pack.State s,Player p,Location a,Location b,Spot spot,boolean beaten,boolean pocket) {
        World w=a.getWorld();
        if(spot.from==null || !roomy(w,spot.x,spot.y,spot.z) ||
                block(w,spot.x,spot.y,spot.z).getType()==Material.COBWEB)return false;
        // On one level WallExit and the ordinary footwork know better ways out.
        if(spot.y>a.getY()-1 && !pocket && !GuardDuty.webbed(a,c.wolf.getWidth()*.5) || !beaten && spot.y>b.getY()+1.1)return false;
        // Four blocks below the post there is no way back to guard it.
        var post=c.sitHome!=null?c.sitHome:c.owner()==null?null:c.owner().getLocation();
        if(post!=null && post.getWorld()==w && a.getY()-spot.y>3 && post.getY()-spot.y>3)return false;
        var at=spot.at(w);
        return Traversal.loaded(at) && w.getWorldBorder().isInside(at) && Stride.inside(c,p,at) &&
                Perch.guardRoom(c,at) && !Hunt.inReach(c,p,at,.45) && !c.hazardAt(at) &&
                !c.wolf.collidesAt(at) && c.motion.safeCombatPath(a,at) &&
                s.enemy(p.getUniqueId()).tactics.trapCost(at,c.app.time)<=0;
    }

    // Leaving a notch may not lead through the swordsman's own body.
    private static boolean through(Companion c,Player p,Spot from,Spot to,Location b) {
        if(Math.min(from.y,to.y)>b.getY()+p.getHeight() || Math.max(from.y,to.y)+c.wolf.getHeight()<b.getY())return false;
        return CloseRange.crosses(from.x+.5-b.getX(),from.z+.5-b.getZ(),to.x-from.x,to.z-from.z,
                (c.wolf.getWidth()+p.getWidth())*.5+.1);
    }

    /** At most one side to step to, and at least one solid wall at the paws. */
    static boolean notch(Location at) {
        World w=at.getWorld();
        int x=at.getBlockX(),z=at.getBlockZ(),shut=0,solid=0;
        // In the air above the notch right after an earlier blow.
        var y=Traversal.loaded(at)?land(w,x,(int)Math.floor(at.getY()+.01),z,1):null;
        if(y==null)return false;
        for(int i=0;i<4;i++) {
            int a=x+SIDES[i][0],b=z+SIDES[i][1];
            if(!w.isChunkLoaded(a>>4,b>>4))return false;
            if(!open(w,a,y,b)) {solid++;shut++;}
            else if(land(w,a,y,b,2)==null)shut++;
        }
        return solid>0 && shut>=3;
    }

    private Spot search(Companion c,Pack.State s,Player p,Location a,Location b,boolean beaten) {
        World w=a.getWorld();
        int y=(int)Math.floor(a.getY()+.01);
        var start=new Spot(a.getBlockX(),y,a.getBlockZ(),null,0,0,0);
        // A knocked wolf is usually in the air. Judge from the floor under it.
        var under=land(w,start.x,y,start.z,2);
        if(under==null && !c.wolf.isOnGround())return null;
        if(under!=null)start=new Spot(start.x,under,start.z,null,0,0,0);
        boolean pocket=beaten && pocket(start.at(w));
        double health=c.wolf.getHealth();
        var seen=new HashSet<Long>();
        var open=new PriorityQueue<Spot>(Comparator.comparingDouble(Spot::cost));
        open.add(start);
        Spot best=null;
        double min=Double.POSITIVE_INFINITY;
        for(int n=0;n<90 && !open.isEmpty();n++) {
            var spot=open.remove();
            if(!seen.add(key(spot)))continue;
            if(suits(c,s,p,a,b,spot,beaten,pocket)) {
                double cost=spot.cost-.25*Math.min(8,Math.hypot(spot.x+.5-b.getX(),spot.z+.5-b.getZ()))+
                        Evasion.crowd(c,spot.at(w),c.app.time)*.5;
                if(cost<min) {min=cost;best=spot;}
                continue;
            }
            if(spot.depth>=(beaten && !pocket?4:6))continue;
            for(Spot next:around(w,spot,DROP)) {
                if(health<=next.fall*2+2 || spot.from==null && failed.getOrDefault(key(next),0L)>c.app.time || seen.contains(key(next)) || through(c,p,spot,next,b))continue;
                // Every blow pushes the wolf away from the blade. A step
                // towards it is undone in the air, a step along is not.
                double nearer=beaten?gap(spot,b)-gap(next,b):0;
                open.add(nearer>0 && gap(next,b)<4?next.dearer(nearer*2.5):next);
            }
        }
        return best;
    }

    private static double gap(Spot s,Location b) { return Math.hypot(s.x+.5-b.getX(),s.z+.5-b.getZ()); }

    private static long key(Spot s) { return org.bukkit.block.Block.getBlockKey(s.x,s.y,s.z); }

    private static boolean ready(Companion c,Pack.State s,Player p,Location a,long t) {
        return !c.ownerSneaking() && !c.diving.active && !c.reflex.leads(t) && !Reputation.intervening(c) &&
                !c.wolf.isInWater() && Disengage.eligible(c,s,p,a,true);
    }

    /** Struck again and again without an answer, on the same spot. */
    static boolean beaten(Pack.State s,Pack.History h,long t) {
        return h.ownBite<h.direct && t>=h.direct && t-h.direct<=26 &&
                (h.chain>=2 || h.disengage.beaten(t)) && s.progress.stuck(t,14);
    }

    /** Standing on a height above an enemy in the open, with nowhere to go. */
    private static boolean marooned(Companion c,Pack.State s,Location a,Location b,Pathfinder nav,long t,boolean bow) {
        return !bow && a.getY()-b.getY()>=1.5 && c.wolf.isOnGround() && !nav.hasPath() && s.progress.stuck(t,24) &&
                !roomy(a.getWorld(),a.getBlockX(),(int)Math.floor(a.getY()+.01),a.getBlockZ());
    }

    boolean proceed(Companion c,Pack.State s,Player p,Location a,Pathfinder nav,long t) {
        if(route==null)return false;
        if(!active(t) || goal.getWorld()!=a.getWorld() || !ready(c,s,p,a,t) || !drive(c,s,p,a)) {
            boolean own=s.goal==goal;
            // Pushed off the plan. The way out still has to be found, from the new spot.
            if(active(t)) {again=t+30;probe=t;}
            route=null;goal=null;
            if(own) {s.goal=null;s.next=0;s.controlling=s.avoiding=false;}
            return false;
        }
        // Blow after blow can undo the same first step. Try another side.
        if(t-since>(GuardDuty.webbed(a,c.wolf.getWidth()*.5)?90:32)) {
            failed.put(key(route.get(index)),t+160);
            again=t+30;probe=t;
            route=null;goal=null;
            return false;
        }
        claim(s,nav,t);
        return true;
    }

    boolean move(Companion c,Pack.State s,Pack.History h,Player p,Location a,Location b,Pathfinder nav,long t,
                 boolean visible,boolean bow) {
        if(t<probe || !ready(c,s,p,a,t))return false;
        boolean beaten=beaten(s,h,t) || t<=again && h.ownBite<h.direct && !roomy(a.getWorld(),a.getBlockX(),(int)Math.floor(a.getY()+.01),a.getBlockZ());
        if(!beaten && !(visible && marooned(c,s,a,b,nav,t,bow)))return false;
        probe=t+(beaten?3:12);
        var end=search(c,s,p,a,b,beaten);
        if(end==null)return false;
        route=new ArrayList<>();
        for(var i=end;i.from!=null;i=i.from)route.addFirst(i);
        index=0;since=t;goal=end.at(a.getWorld());
        until=t+50+(int)Math.min(90,end.cost*10);sent=t;
        if(!drive(c,s,p,a)) {route=null;goal=null;return false;}
        claim(s,nav,t);
        return true;
    }

    private void claim(Pack.State s,Pathfinder nav,long t) {
        Pack.hold(s,nav);
        s.stride.reset();s.precision.fine.clearGuide();
        s.goal=goal;s.next=0;s.avoiding=true;s.flank=false;
        sent=t;
    }

    private boolean drive(Companion c,Pack.State s,Player p,Location a) {
        World w=a.getWorld();
        Spot next=route.get(index);
        while(c.wolf.isOnGround() && Math.abs(a.getY()-next.y)<.3 &&
                Math.max(Math.abs(a.getX()-next.x-.5),Math.abs(a.getZ()-next.z-.5))<.42) {
            if(index+1>=route.size())return false;
            index++;since=c.app.time;
            next=route.get(index);
        }
        if(c.wolf.isOnGround() && next.from!=null && !next.covers(a.getBlockX(),a.getBlockZ()))return false;
        // Shoved below or away from the plan: decide again from there.
        double off=Math.max(Math.abs(a.getX()-next.x-.5),Math.abs(a.getZ()-next.z-.5));
        if(a.getY()<next.y-1.3 || off>2.6)return false;
        // The floor can be dug away or set alight while the wolf is on its way.
        if(!floor(w,next.x,next.y-1,next.z) || !open(w,next.x,next.y,next.z))return false;
        var aim=next.at(w);
        if(c.hazardAt(aim))return false;
        boolean jump=c.wolf.isOnGround() && (next.y>a.getY()+.5 || off>1.45);
        aim.setY(next.y>a.getY()+.5?next.y:a.getY());
        if(jump && off<2.45)s.footstep.leavePen(c,next.at(w));
        return Precision.steer(c.wolf,aim,Pace.WALK);
    }

    // The decision runs every other tick. A struck wolf touches the ground
    // for two or three ticks at a time, so neither may be lost.
    void carry(Companion c,Pack.State s,Player p,long t) {
        if(route==null || t!=sent+1 || s.goal!=goal || !s.controlling || !p.getUniqueId().equals(s.foe) ||
                c.wolf.getPathfinder().hasPath())return;
        var a=c.wolf.getLocation();
        if(a.getWorld()==goal.getWorld() && ready(c,s,p,a,t))drive(c,s,p,a);
    }
}
