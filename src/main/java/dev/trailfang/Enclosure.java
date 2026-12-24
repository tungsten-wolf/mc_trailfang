package dev.trailfang;

import java.util.Map;
import java.util.WeakHashMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.data.Openable;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockPlaceEvent;

/** React to disappearing space, independently of who built the walls.
 * Only actual placements near the body create a short-lived observation. */
final class Enclosure implements Listener {
    private static final Map<Companion,Room> rooms=new WeakHashMap<>();
    private final TrailFang app;
    Enclosure(TrailFang app){this.app=app;}

    private static final class Room {
        Location first,latest,start,goal,post;
        long firstAt,placed,until;
        boolean fresh;
        Location hinge,beside;
        Material type;
        boolean open;
        long observed;
    }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void placed(BlockPlaceEvent event){
        if(!event.canBuild() || app.pets.isEmpty())return;
        if(event instanceof BlockMultiPlaceEvent multi){
            for(var state:multi.getReplacedBlockStates())record(state.getBlock());
        }else record(event.getBlockPlaced());
    }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void falling(org.bukkit.event.entity.EntitySpawnEvent event){
        if(event.getEntity() instanceof org.bukkit.entity.FallingBlock block)FallingAnvil.observe(app,block);
    }

    private void record(Block b){
        var center=b.getLocation().add(.5,.5,.5);
        for(var entity:b.getWorld().getNearbyLivingEntities(center,5.3,2,5.3)){
            if(!(entity instanceof Wolf wolf))continue;
            Companion c=app.pets.get(wolf.getUniqueId());
            if(c==null || c.wolf!=wolf || !wolf.isTamed() || !c.ownerId.equals(wolf.getOwnerUniqueId()))continue;
            var state=Pack.data.get(c);
            var at=wolf.getLocation();
            if(state!=null && wolf.getTarget() instanceof Player)state.survey.wallPlaced(at,b,app.time);
            if(Math.abs(at.getX()-center.getX())>2.35 || Math.abs(at.getZ()-center.getZ())>2.35)continue;
            if(state!=null)state.survey.invalidate();
            if(wall(b,at,wolf.getWidth()*.5,wolf.getHeight())!=0)note(c,b.getLocation(),app.time);
            else if(b.getBlockData() instanceof Openable part &&
                    OwnerIntent.horizontalSquared(at,center)<3.1 && Math.abs(at.getY()-center.getY())<1)
                observe(c,b,at,part.isOpen(),app.time);
        }
    }

    // Only sample the last hinge actually installed beside a stationary wolf.
    // An open gate is harmless until its real collision shape blocks the body.
    static void observe(Companion c,Block b,Location at,boolean open,long t){
        Room r=rooms.computeIfAbsent(c,k->new Room());
        if(r.start!=null)return;
        r.hinge=b.getLocation();r.type=b.getType();r.open=open;r.observed=t;r.beside=at.clone();
    }

    private static void hinge(Companion c,Room r){
        Location site=r.hinge;
        if(site==null)return;
        r.hinge=null;
        var w=c.wolf;
        var at=w.getLocation();
        if(r.start!=null || c.app.time-r.observed>24 || site.getWorld()!=at.getWorld() ||
                r.beside.distanceSquared(at)>.09 || !Traversal.loaded(site))return;
        Block b=site.getBlock();
        if(b.getType()!=r.type || !(b.getBlockData() instanceof Openable part))return;
        if(part.isOpen()==r.open){r.hinge=site;return;}
        if(wall(b,at,w.getWidth()*.5,w.getHeight())!=0)note(c,site,r.observed);
    }

    static void note(Companion c,Location block,long now){
        Room r=rooms.computeIfAbsent(c,k->new Room());
        if(r.latest!=null && !r.latest.equals(block)){
            r.first=r.latest;r.firstAt=r.placed;
        }
        r.latest=block;r.placed=now;r.fresh=true;
    }

    // A block matters only if its present collision boxes cut across the
    // wolf's shoulder, above an ordinary step. Check fences below as well.
    static int wall(Block b,Location at,double half,double height){
        double x=at.getX()-b.getX(),z=at.getZ()-b.getZ(),y=at.getY()-b.getY();
        int mask=0;
        double r=half-.00001,reach=r+1.16;
        if(b.isLiquid() || b.getType().isAir())return 0;
        for(var box:b.getCollisionShape().getBoundingBoxes()){
            if(box.getMaxY()<=y+.60 || box.getMinY()>=y+height-.00001)continue;
            if(box.getMinZ()<z+r && box.getMaxZ()>z-r){
                if(box.getMinX()>=x+r-.0001 && box.getMinX()<x+reach)mask|=1;
                if(box.getMaxX()<=x-r+.0001 && box.getMaxX()>x-reach)mask|=2;
            }
            if(box.getMinX()<x+r && box.getMaxX()>x-r){
                if(box.getMinZ()>=z+r-.0001 && box.getMinZ()<z+reach)mask|=4;
                if(box.getMaxZ()<=z-r+.0001 && box.getMaxZ()>z-reach)mask|=8;
            }
        }
        return mask;
    }

    static int walls(Location at,double half,double height){
        int mask=0;
        var world=at.getWorld();
        double span=half+1.16;
        for(int x=Location.locToBlock(at.getX()-span);x<=Location.locToBlock(at.getX()+span);x++)
            for(int z=Location.locToBlock(at.getZ()-span);z<=Location.locToBlock(at.getZ()+span);z++){
                if(!world.isChunkLoaded(x>>4,z>>4))continue;
                for(int y=at.getBlockY()-1;y<=Location.locToBlock(at.getY()+height);y++)
                    mask|=wall(world.getBlockAt(x,y,z),at,half,height);
            }
        return mask;
    }

    private static int current(Location block,Location at,double half,double height){
        return block!=null && block.getWorld()==at.getWorld() && block.distanceSquared(at)<10 &&
                Traversal.loaded(block)?wall(block.getBlock(),at,half,height):0;
    }

    static int closingSides(Companion c,Location at,long t) {
        Room r=rooms.get(c);
        if(r==null || r.start!=null || !r.fresh || t<r.placed || t-r.placed>8)return 0;
        double half=c.wolf.getWidth()*.5,height=c.wolf.getHeight();
        int change=current(r.latest,at,half,height);
        if(change==0)return 0;
        int sides=walls(at,half,height);
        return closing(0,change,sides)?sides:0;
    }

    static boolean closing(int old,int recent,int sides){
        if((sides&recent)==0)return false;
        return Integer.bitCount(sides)>=3 || (sides&old)!=0 &&
                ((old&3)!=0 && (recent&12)!=0 || (old&12)!=0 && (recent&3)!=0);
    }

    private static boolean safe(Companion c,Location from,Location goal){
        if(!Traversal.loaded(goal) || !Perch.guardRoom(c,goal) || Landing.touchesSculk(goal) ||
                c.wolf.getTarget() instanceof Player p && !Stride.inside(c,p,goal))return false;
        Location end=Traversal.walk(c,from,goal,true);
        return end!=null && Math.abs(end.getY()-from.getY())<.03 && !c.hazardAt(end);
    }

    static Location way(Companion c,Location at,int mask){
        var w=c.wolf;
        double half=w.getWidth()*.5,height=w.getHeight();
        double best=Double.NEGATIVE_INFINITY;
        Location goal=null;
        for(int i=0;i<8;i++){
            double x=Math.cos(i*Math.PI/4),z=Math.sin(i*Math.PI/4);
            if((mask&(x>.1?1:x<-.1?2:0))!=0 || (mask&(z>.1?4:z<-.1?8:0))!=0)continue;
            for(double length:new double[]{1.65,1.1}){
                Location a=at.clone().add(x*length,0,z*length);
                if(!safe(c,at,a) || Traversal.surface(c,a.clone().add(x*.32,0,z*.32),.03,.03)==null)continue;
                int sides=walls(a,half,height);
                if(Integer.bitCount(sides)>=3)continue;
                double score=length-Integer.bitCount(sides)*.75-
                        x*((mask&1)-((mask>>1)&1))-z*(((mask>>2)&1)-((mask>>3)&1));
                if(score>best){best=score;goal=a;}
                break;
            }
        }
        return goal;
    }

    // The blocks can predate entry. A stationary guard with one side
    // open can use the same geometric exit without a placement event.
    static Location pocket(Companion c,Location at){
        int mask=walls(at,c.wolf.getWidth()*.5,c.wolf.getHeight());
        return Integer.bitCount(mask)==3?way(c,at,mask):null;
    }

    static boolean ready(Companion c){
        var w=c.wolf;
        return w.isValid() && !w.isDead() && w.isTamed() && c.ownerId.equals(w.getOwnerUniqueId()) &&
                !c.returningToOwner && !c.onUrgentMission() && w.isOnGround() && !w.isInWater() && !w.isInLava() && w.getFireTicks()<=0 &&
                w.isAware() && w.hasAI() && !w.isLeashed() && !w.isInsideVehicle() && w.getPassengers().isEmpty() &&
                !c.restricted && !c.transferring && !c.retreating && !c.returningHome && !c.emergencyRescue &&
                !c.motion.airborne() && !c.diving.active && c.escape==null && c.kite==null && c.intercept==null &&
                c.fetch==null && c.app.time>=c.recallUntil && !c.rest.deepOwner && !c.app.syncingPack;
    }

    private static void finish(Companion c,Room r){
        rooms.remove(c);
        if(r.post==null || r.post!=c.sitHome)return;
        // Other commands, dangers and real targets own any subsequent return.
        var w=c.wolf;
        if(w.isSitting() || w.getTarget()!=null || !ready(c))return;
        Location at=w.getLocation();
        if(at.getWorld()==r.start.getWorld() && at.distanceSquared(r.start)<9 &&
                Traversal.surface(c,at,.04,.04)!=null && !c.hazardAt(at))c.reSitAtHome();
    }

    static boolean step(Companion c){
        Room r=rooms.get(c);
        if(r==null)return false;
        var w=c.wolf;
        Location at=w.getLocation();
        long now=c.app.time;
        if(r.start==null && !r.fresh){
            if(now-r.placed>24 && r.hinge==null)rooms.remove(c);
            return false;
        }
        if(!ready(c) || !Traversal.loaded(at) || c.hazardAt(at) || r.start!=null &&
                (now>=r.until || at.getWorld()!=r.start.getWorld() || r.start.distanceSquared(at)>6.25 ||
                        w.isSitting() || r.post!=null && r.post!=c.sitHome)){
            finish(c,r);return false;
        }
        double half=w.getWidth()*.5,height=w.getHeight();
        if(r.start==null){
            if(now-r.placed>24){rooms.remove(c);return false;}
            r.fresh=false;
            int recent=current(r.latest,at,half,height);
            if(recent==0)return false;
            int old=now-r.firstAt<=24?current(r.first,at,half,height):0;
            int mask=walls(at,half,height);
            if(!closing(old,recent,mask))return false;
            r.goal=way(c,at,mask);
            if(r.goal==null)return false;
            r.start=at.clone();r.until=now+16;
            if(w.isSitting()){
                if(c.sitHome!=null || w.getTarget()!=null){rooms.remove(c);return false;}
                c.app.syncingPack=true;
                try {w.setSitting(false);}finally{c.app.syncingPack=false;}
                if(w.isSitting()){rooms.remove(c);return false;}
                c.setSitHome(r.goal);r.post=c.sitHome;
                c.sitAlertUntil=Math.max(c.sitAlertUntil,r.until+2);
            }
        }else{
            if(at.distanceSquared(r.goal)<.18 || OwnerIntent.horizontalSquared(r.start,at)>2.7){
                finish(c,r);return false;
            }
            if(!safe(c,at,r.goal)){
                Location next=way(c,at,walls(at,half,height));
                if(next==null || r.start.distanceSquared(next)>5){finish(c,r);return false;}
                r.goal=next;
                if(r.post!=null){c.setSitHome(next);r.post=c.sitHome;}
            }
        }
        if(!Precision.steer(w,r.goal,1.0)){finish(c,r);return false;}
        if(w.getPathfinder().hasPath())w.getPathfinder().stopPathfinding();
        return true;
    }

    static void tick(Companion c){
        if(rooms.isEmpty())return;
        var r=rooms.get(c);
        if(r==null)return;
        hinge(c,r);
        if(c.wolf.getTarget()==null)step(c);
        else if(r.post!=null || r.hinge==null && c.app.time-r.placed>24)rooms.remove(c);
    }
}
