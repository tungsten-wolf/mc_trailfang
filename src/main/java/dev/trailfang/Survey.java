package dev.trailfang;

import java.util.*;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockSupport;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Openable;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;

/** Short-range walking choices. A partial route to the closest square
 * across a wall is not a route to a bite. Compare all accessible sides
 * and keep the way out, even while the tempting entrance is open. */
final class Survey {
    private static final double EPS=.00001;
    private record Change(Block block,BlockData state){}
    private final List<Change> changes=new ArrayList<>();
    final BiteWindow window=new BiteWindow();
    boolean checking;
    private boolean requested;
    private Location jaw;
    private EscapeMap map;
    private Location base,focus,way,avoid;
    private long sample=-100,retry,attempt,last=-100,until;
    private boolean panels,points,stack,heated,hard,stems,waiting,pit,cover;
    private int y;
    private double half,height;
    private UUID actor;
    private int doors;

    // Remember the direction of a real hit from a raised opponent.
    // Keep one short-lived memory per wolf. It expires when the player
    // moves off the perch or the wolf manages a bite.
    private UUID attacker,dimension;
    private double poleX,poleY,poleZ,hitX,hitZ;
    private int repelled;
    private long struck=-100,shifted=-100;
    void strike(Player p,Location at,long now,long bitten){
        var b=p.getLocation();
        double dx=at.getX()-b.getX(),dz=at.getZ()-b.getZ(),d=Math.hypot(dx,dz);
        double rise=b.getY()-at.getY();
        if(rise<.58 || rise>3.05 || d<.1 || d>5.8 || at.getWorld()!=b.getWorld() ||
                p.isInWater() || !supported(p,b)){
            repelled=0;return;
        }
        if(!same(p,b,now,bitten))repelled=0;
        attacker=p.getUniqueId();dimension=b.getWorld().getUID();struck=now;
        poleX=b.getX();poleY=b.getY();poleZ=b.getZ();hitX=dx/d;hitZ=dz/d;
        repelled=Math.min(3,repelled+1);
        invalidate();
    }
    private boolean same(Player p,Location b,long now,long bitten){
        return repelled>0 && struck>bitten && now>=struck && now-struck<=48 &&
                p.getUniqueId().equals(attacker) && Objects.equals(dimension,b.getWorld().getUID()) &&
                Math.abs(poleY-b.getY())<.30 && Math.hypot(poleX-b.getX(),poleZ-b.getZ())<.76;
    }
    boolean wary(Pack.State s,Player p,Location a,Location b,long now){
        if(repelled==0 || !p.getUniqueId().equals(attacker))return false;
        if(!same(p,b,now,s.enemy(attacker).ownBite) || p.isInWater() || !supported(p,b)){
            repelled=0;return false;
        }
        return b.getY()-a.getY()>.70 && b.getY()-a.getY()<=3;
    }
    private boolean careful;
    private double exposedSide(double x,double z,double frontX,double frontZ){
        double d=Math.hypot(x,z);
        if(d<.05)return 0;
        double old=(hitX*x+hitZ*z)/d,now=(frontX*x+frontZ*z)/d;
        if(repelled>=2 && (old>.87 || now>.91))return Double.POSITIVE_INFINITY;
        return Math.max(0,old-.32)*3.8+Math.max(0,now-.33)*4.6;
    }

    // A safe endpoint on the far side is not enough if the first steps
    // still follow the same sword line. Shift onto an adjacent support
    // only when both the shift and the return to the approach are clear.
    private boolean changeFoot(Companion c,Player p,Location here,Location target,long now){
        if(jaw==null || way==null || shifted>=struck)return true;
        double x=here.getX()-target.getX(),z=here.getZ()-target.getZ(),d=Math.hypot(x,z);
        if(d<1.83 || d>4.86)return true;
        double yaw=Math.toRadians(target.getYaw()),fx=-Math.sin(yaw),fz=Math.cos(yaw);
        double side=x*fz-z*fx;
        if(x*fx+z*fz<=0 || Math.abs(side)>.76)return true;
        double across=(way.getX()-here.getX())*fz-(way.getZ()-here.getZ())*fx;
        if(Math.abs(across)>.74 && Math.abs(across+side)>.91)return true;
        double towards=(jaw.getX()-here.getX())*fz-(jaw.getZ()-here.getZ())*fx;
        int sign=Math.abs(towards)>.3?(towards>0?1:-1):side>0?1:-1;
        for(double width:new double[]{1.12,.82,.60})for(int hand:new int[]{sign,-sign}){
            Location aim=here.clone().add(hand*fz*width-.20*fx,0,-hand*fx*width-.20*fz);
            if(Math.abs(side+hand*width)<.59 || !Traversal.loaded(aim) ||
                    !Stride.inside(c,p,aim) || !Perch.guardRoom(c,aim) || !safeLine(here,aim))continue;
            Location step=Traversal.across(c,here,aim);
            if(step==null || Landing.touchesSculk(step) || !safeLine(step,way) ||
                    Traversal.across(c,step,way)==null)continue;
            way=step;shifted=now;return true;
        }
        return repelled<2 || Math.abs(across+side)>.55;
    }

    // The last real wall placed near a fighting wolf. A high opponent
    // can close the remaining opening while the wolf is waiting below.
    private long placed=-100;
    private UUID builderWorld;
    private double buildX,buildZ;
    void wallPlaced(Location here,Block block,long now){
        if(block.getWorld()!=here.getWorld() || block.getY()<here.getBlockY() ||
                block.getY()>here.getBlockY()+1 || !plug(block))return;
        double x=block.getX()+.5,z=block.getZ()+.5;
        if(Math.hypot(x-here.getX(),z-here.getZ())>5.3)return;
        placed=now;builderWorld=here.getWorld().getUID();buildX=x;buildZ=z;
        invalidate();
    }
    private boolean building(Location a,Location b,long now){
        return now>=placed && now-placed<=64 && b.getY()-a.getY()>1.45 &&
                Math.hypot(a.getX()-buildX,a.getZ()-buildZ)<7.5 &&
                Objects.equals(builderWorld,a.getWorld().getUID());
    }
    // Prefer space to turn over a pair of walls that merely looks farther
    // from the sword. Check a connected dry route out, never a teleport.
    private boolean outlet(Companion c,Player p,Location a,Location b,int home){
        Location eye=p.getEyeLocation();
        double reach=BiteWindow.reach(p),start=BiteWindow.gap(c,eye,a);
        if(start>reach+.30 && map.roomyAround(a.getX(),a.getZ()))return true;
        int count=0;
        int[] order=new int[12];
        double[] scores=new double[order.length];
        for(int i=0;i<map.count();i++){
            double cost=map.cost(i);
            if(!(cost<=11) || !map.roomy(i) || map.unsafe(i) || Math.abs(y+map.height(i)-a.getY())>.52)continue;
            double x=map.x(i),z=map.z(i);
            double gap=BiteWindow.gap(eye.getX()-x,eye.getY()-y-map.height(i),eye.getZ()-z,
                    c.wolf.getWidth()*.5,c.wolf.getHeight());
            if(gap<reach+.32 || !map.roomyAround(x,z))continue;
            double score=cost+.42*Math.abs(gap-reach-1.2);
            if(avoid!=null && avoid.getWorld()==a.getWorld() && c.app.time<until &&
                    Math.hypot(avoid.getX()-x,avoid.getZ()-z)<.72)score+=2.8;
            int j=count;
            if(j==order.length && score>=scores[j-1])continue;
            while(j>0 && score<scores[j-1]){
                if(j<order.length){scores[j]=scores[j-1];order[j]=order[j-1];}
                j--;
            }
            scores[j]=score;order[j]=i;
            if(count<order.length)count++;
        }
        for(int j=0;j<count;j++){
            Location goal=at(order[j]);
            if(!acceptable(c,p,goal,false))continue;
            Location step=first(c,a,home,order[j],goal);
            if(step==null || !Stride.inside(c,p,step) || !Perch.guardRoom(c,step) ||
                    Landing.touchesSculk(step) || Traversal.surface(c,step,.02,.02)==null)continue;
            double dx=step.getX()-a.getX(),dz=step.getZ()-a.getZ(),d=dx*dx+dz*dz;
            if(d<.025)continue;
            double t=Math.clamp(((eye.getX()-a.getX())*dx+(eye.getZ()-a.getZ())*dz)/d,0,1);
            var closest=a.clone().add(dx*t,Math.max(0,step.getY()-a.getY()),dz*t);
            if(BiteWindow.gap(c,eye,closest)<Math.min(start-.012,reach+.09))continue;
            way=step;return true;
        }
        return false;
    }

    private Location vault,runout;
    boolean vaultPad(Location goal,Location stand){
        return vault!=null && goal==vault && way==vault && runout!=null &&
                stand.getWorld()==vault.getWorld() && stand.getBlockX()==vault.getBlockX() &&
                stand.getBlockZ()==vault.getBlockZ() && Math.abs(stand.getY()-vault.getY())<.005;
    }
    private static boolean clearOfReach(Companion c,Location eye,Location from,Location to,double reach){
        double dx=to.getX()-from.getX(),dz=to.getZ()-from.getZ(),d=dx*dx+dz*dz;
        if(d<.00001)return false;
        double t=Math.clamp(((eye.getX()-from.getX())*dx+(eye.getZ()-from.getZ())*dz)/d,0,1);
        var near=from.clone().add(dx*t,Math.max(0,to.getY()-from.getY()),dz*t);
        return BiteWindow.gap(c,eye,near)>=Math.min(BiteWindow.gap(c,eye,from)-.012,reach+.09);
    }
    private long launched=-100;
    // A real, still waist-high section can be the last way out. Approach
    // its low side, check both pads, then make one normal jump request.
    // No mid-air correction and no landing on posts or closing panels.
    private boolean overWall(Companion c,Player p,Location here,int home){
        if(Math.abs(here.getY()-y)>.01 || !map.unsafe(home))return false;
        Location eye=p.getEyeLocation();
        double reach=BiteWindow.reach(p),best=14;
        Location approach=null,lip=null,out=null;
        int sx=here.getBlockX(),sz=here.getBlockZ();
        var world=here.getWorld();
        for(int i=sx-5;i<=sx+5;i++)for(int k=sz-5;k<=sz+5;k++){
            if(!world.isChunkLoaded(i>>4,k>>4) || !map.blocked(map.locate(i+.5,k+.5)))continue;
            var block=world.getBlockAt(i,y,k);
            if(!plug(block) || hinge(block.getType()) || !block.getRelative(BlockFace.UP).isPassable())continue;
            for(int d=0;d<4;d++){
                int x=d==0?1:d==1?-1:0,z=d==2?1:d==3?-1:0;
                double a=i+.5-x*.93,b=k+.5-z*.93;
                int q=map.locate(a,b),exit=map.locate(i+.5+x,k+.5+z);
                if(map.blocked(q) || map.blocked(exit) || map.unsafe(exit) || !map.unsafe(q) ||
                        map.cost(q)>=best || !map.outside(exit))continue;
                Location start=new Location(world,a,y,b);
                Location top=new Location(world,i+.5,y+1,k+.5);
                Location far=new Location(world,i+.5+x,y,k+.5+z);
                if(BiteWindow.gap(c,eye,top)<reach+.12 || BiteWindow.gap(c,eye,far)<reach+.18 ||
                        !safePad(c,p,start) || !safePad(c,p,top) || !safePad(c,p,far) ||
                        !LowStep.overhead(c,start,top,top.getY()) ||
                        !c.motion.safeCombatPath(start,top) || !c.motion.safeCombatPath(top,far) ||
                        !Footing.clear(start,top) || !Footing.clear(top,far))continue;
                var support=new BoundingBox(i,y,k,i+1,y+1,k+1);
                if(Traversal.dismount(c,top,far,support)==null ||
                        Traversal.across(c,far,far.clone().add(x,0,z))==null)continue;
                double dx=top.getX()-here.getX(),dz=top.getZ()-here.getZ();
                boolean lined=dx*x+dz*z>.78 && dx*x+dz*z<1.31 && Math.abs(dx*z-dz*x)<.29;
                var step=lined?top:first(c,here,home,q,start);
                if(step==null || !safePad(c,p,step) || !clearOfReach(c,eye,here,step,reach))continue;
                var high=top.clone().add(0,.30,0);
                if(!clearOfReach(c,eye,lined?here:start,high,reach))continue;
                double cost=map.cost(q)+.16*Math.abs(BiteWindow.gap(c,eye,top)-reach-1.4);
                if(cost>=best)continue;
                best=cost;approach=step;lip=lined?top:null;out=far;
            }
        }
        if(approach==null)return false;
        way=approach;vault=lip;runout=lip==null?null:out;
        return true;
    }
    private static boolean safePad(Companion c,Player p,Location at){
        return Traversal.loaded(at) && Stride.inside(c,p,at) && Perch.guardRoom(c,at) &&
                !Landing.touchesSculk(at) && Traversal.surface(c,at,.015,.015)!=null;
    }
    // A single cell can close around a grounded wolf while the builder
    // stands at the same height. The flat survey cannot reach a blocked
    // neighbour. Check one jump and the dry landing beyond that lip.
    boolean unbox(Companion c,Pack.State s,Player p,Location here,Location target,long now){
        int x=here.getBlockX(),z=here.getBlockZ(),floor=here.getBlockY();
        if(Math.abs(here.getY()-floor)>.01 || here.getWorld()!=target.getWorld() ||
                !Traversal.loaded(here) || !Stride.inside(c,p,here))return false;
        var world=here.getWorld();
        for(int i=0;i<4;i++){
            int u=x+(i==0?1:i==1?-1:0),v=z+(i==2?1:i==3?-1:0);
            if(!world.isChunkLoaded(u>>4,v>>4))return false;
            var block=world.getBlockAt(u,floor,v);
            if(!plug(block) || hinge(block.getType()))return false;
        }
        if(!safePad(c,p,here))return false;
        var eye=p.getEyeLocation();
        double reach=BiteWindow.reach(p),best=reach+.10;
        Location lip=null,exit=null;
        for(int i=0;i<4;i++){
            int dx=i==0?1:i==1?-1:0,dz=i==2?1:i==3?-1:0;
            var top=new Location(world,x+.5+dx,floor+1,z+.5+dz);
            var far=new Location(world,x+.5+2*dx,floor,z+.5+2*dz);
            double gap=BiteWindow.gap(c,eye,top);
            if(gap<=best || BiteWindow.gap(c,eye,far)<reach+.18 ||
                    !BiteWindow.outward(here.getX()-target.getX(),here.getZ()-target.getZ(),
                            top.getX()-here.getX(),top.getZ()-here.getZ(),reach+.56) ||
                    !safePad(c,p,top) || !safePad(c,p,far) ||
                    !LowStep.overhead(c,here,top,top.getY()) ||
                    !c.motion.safeCombatPath(here,top) || !c.motion.safeCombatPath(top,far) ||
                    !Footing.clear(here,top) || !Footing.clear(top,far))continue;
            var support=world.getBlockAt(x+dx,floor,z+dz).getBoundingBox();
            var down=Traversal.dismount(c,top,far,support);
            if(down==null || down.distanceSquared(far)>.01 ||
                    Traversal.across(c,far,far.clone().add(dx,0,dz))==null)continue;
            lip=top;exit=far;best=gap;
        }
        if(lip==null)return false;
        actor=p.getUniqueId();way=vault=lip;runout=exit;
        s.precision.fine.clearGuide();s.stride.reset();s.next=0;s.avoiding=s.flank=false;
        Pack.hold(s,c.wolf.getPathfinder());
        if(!Precision.steer(c.wolf,lip,Pace.WALK))return false;
        s.footstep.approach(c,here,lip);launched=now;
        return true;
    }

    boolean descend(Companion c,Pack.State s,Player p,Location at,long t){
        if(runout==null || t<=launched || t-launched>18 || !p.getUniqueId().equals(actor) ||
                runout.getWorld()!=at.getWorld() || Math.abs(at.getY()-runout.getY()-1)>.02 ||
                flat(at,runout)>2.56 || !safePad(c,p,runout) ||
                BiteWindow.gap(c,p.getEyeLocation(),runout)<BiteWindow.reach(p)+.08)return false;
        var floor=at.clone().subtract(0,1,0).getBlock();
        if(!plug(floor) || hinge(floor.getType()))return false;
        var dest=Traversal.dismount(c,at,runout,floor.getBoundingBox());
        if(dest==null || dest.distanceSquared(runout)>.01 || !Precision.steer(c.wolf,dest,Pace.WALK))return false;
        s.precision.fine.clearGuide();s.stride.reset();s.next=0;s.flank=s.avoiding=false;
        Pack.hold(s,c.wolf.getPathfinder());
        return true;
    }

    private static boolean hinge(Material m){
        String n=m.name();
        return n.endsWith("_DOOR") || n.endsWith("_TRAPDOOR") || n.endsWith("_FENCE_GATE");
    }
    static boolean plug(Block b){
        if(b.getType().isAir() || b.isLiquid() || b.isPassable())return false;
        for(var r:b.getCollisionShape().getBoundingBoxes())if(r.getMinX()<=EPS && r.getMinZ()<=EPS &&
                r.getMaxX()>=1-EPS && r.getMaxZ()>=1-EPS && r.getMinY()<=EPS && r.getMaxY()>=1-EPS)return true;
        return false;
    }
    // A one-way drop is certain only for a small dry chamber surrounded
    // by two full collision layers. A stair, an open side, an unknown
    // chunk or a wider basin leaves the ordinary descent rules intact.
    private boolean boxed(Location a,Location b){
        if(a.getY()-b.getY()<1.52 || Math.abs(b.getY()-b.getBlockY())>.02 ||
                !Traversal.loaded(b) || !plug(b.getBlock().getRelative(BlockFace.DOWN)))return false;
        int y=b.getBlockY();
        var world=b.getWorld();
        var cells=new ArrayList<Block>(12);
        cells.add(b.getBlock());
        for(int n=0;n<cells.size();n++){
            Block at=cells.get(n);
            for(int k=0;k<4;k++){
                int x=at.getX()+(k==0?1:k==1?-1:0);
                int z=at.getZ()+(k==2?1:k==3?-1:0);
                if(!world.isChunkLoaded(x>>4,z>>4))return false;
                Block next=world.getBlockAt(x,y,z);
                if(cells.contains(next))continue;
                if(plug(next)){
                    if(!plug(next.getRelative(BlockFace.UP)))return false;
                    continue;
                }
                if(!next.isPassable() || next.isLiquid() || cells.size()>=12 ||
                        !plug(next.getRelative(BlockFace.DOWN)))return false;
                cells.add(next);
            }
        }
        return true;
    }
    private boolean lid(Block b){
        if(!b.getType().name().endsWith("_TRAPDOOR"))return false;
        Block ground=b.getRelative(BlockFace.DOWN);
        return Landing.danger(ground.getType()) || ShoreApproach.waterBlock(ground) ||
                !ground.getBlockData().isFaceSturdy(BlockFace.UP,BlockSupport.FULL);
    }
    void invalidate(){
        map=null;way=jaw=null;retry=0;waiting=false;
        changes.clear();
    }
    // Placements are reported by Enclosure. Also catch a piston,
    // growth or a removed floor near the turn before reusing it.
    private final Material[] around=new Material[50];
    private boolean vicinity(boolean remember){
        int n=0;
        var world=base.getWorld();
        for(int x=base.getBlockX()-2;x<=base.getBlockX()+2;x++)
            for(int z=base.getBlockZ()-2;z<=base.getBlockZ()+2;z++){
                boolean loaded=world.isChunkLoaded(x>>4,z>>4);
                for(int level=y-1;level<=y;level++){
                    Material m=loaded?world.getBlockAt(x,level,z).getType():null;
                    if(remember)around[n]=m;
                    else if(around[n]!=m)return false;
                    n++;
                }
            }
        return true;
    }
    private boolean fresh(){
        if(!vicinity(false))return false;
        for(var watch:changes){
            Block b=watch.block;
            if(!b.getWorld().isChunkLoaded(b.getX()>>4,b.getZ()>>4) ||
                    !watch.state.equals(b.getBlockData()))return false;
        }
        return true;
    }
    // Quickly rule out ordinary open ground. Look ahead far enough to
    // choose another entrance before the wolf has committed to the turn.
    private boolean needed(Location a,Location b){
        int level=a.getBlockY();
        double x=a.getX(),z=a.getZ(),dx=b.getX()-x,dz=b.getZ()-z;
        double scale=Math.min(1,6/Math.max(.1,Math.hypot(dx,dz)));
        dx*=scale;dz*=scale;
        boolean high=b.getY()-a.getY()>1.01;
        int walls=0;
        var w=a.getWorld();
        for(int i=Location.locToBlock(Math.min(x,x+dx)-1.12);i<=Location.locToBlock(Math.max(x,x+dx)+1.12);i++)
            for(int k=Location.locToBlock(Math.min(z,z+dz)-1.12);k<=Location.locToBlock(Math.max(z,z+dz)+1.12);k++){
                if(!w.isChunkLoaded(i>>4,k>>4) ||
                        !Traversal.crosses(x,z,dx,dz,i-1.12,k-1.12,i+2.12,k+2.12))continue;
                Block at=w.getBlockAt(i,level,k);
                Material m=at.getType();
                if(m.isAir()){
                    Block floor=at.getRelative(BlockFace.DOWN);
                    if(lid(floor) || floor.getType()==Material.MAGMA_BLOCK)return true;
                    continue;
                }
                if(hinge(m) || m==Material.MAGMA_BLOCK || m==Material.POINTED_DRIPSTONE && (high ||
                        at.getRelative(BlockFace.UP).getType()==Material.POINTED_DRIPSTONE))return true;
                if(!at.isPassable() && !at.isLiquid() && !w.getBlockAt(i,level+1,k).isPassable()
                        && m!=Material.BAMBOO && m!=Material.POINTED_DRIPSTONE && ++walls>=2)return true;
            }
        return false;
    }
    private void wall(int i,int k){
        map.add(i-half,k-half,i+1+half,k+1+half,-1,0);
    }
    private void paint(Block b,Collection<BoundingBox> boxes,long gate){
        int i=b.getX(),k=b.getZ();
        for(var raw:boxes){
            if(raw.getMaxY()<=EPS || raw.getMinY()>=height-EPS)continue;
            boolean step=LowStep.low(b,raw) &&
                    (height+raw.getMaxY()<=1 || b.getRelative(BlockFace.UP).isPassable());
            if(gate<0 && raw.getMaxY()<=LowStep.RISE)continue;
            // When testing a flipped trapdoor, use the new vertical extent,
            // not the state of the leaf currently in the world.
            double top=step && gate>=0?raw.getMaxY():-1;
            map.add(i+raw.getMinX()-half,k+raw.getMinZ()-half,
                    i+raw.getMaxX()+half,k+raw.getMaxZ()+half,top,gate);
        }
    }
    private void scan(Companion c,Location a,Location b){
        panels=points=stack=heated=hard=stems=cover=false;doors=0;
        y=a.getBlockY();
        vicinity(true);
        half=c.wolf.getWidth()*.5-EPS;height=c.wolf.getHeight();
        double x=a.getX(),z=a.getZ(),u=b.getX(),v=b.getZ();
        double flank=building(a,b,c.app.time)?7.5:checking && Math.abs(a.getY()-b.getY())<1.5?5.15:3.85;
        map=new EscapeMap(Math.max(x-9.5,Math.min(x,u)-flank),Math.max(z-9.5,Math.min(z,v)-flank),
                Math.min(x+9.5,Math.max(x,u)+flank),Math.min(z+9.5,Math.max(z,v)+flank));
        var w=a.getWorld();
        for(int i=Location.locToBlock(map.left-half);i<=Location.locToBlock(map.right+half);i++)
            for(int k=Location.locToBlock(map.north-half);k<=Location.locToBlock(map.south+half);k++){
                if(!w.isChunkLoaded(i>>4,k>>4)){wall(i,k);continue;}
                Block below=w.getBlockAt(i,y-1,k);
                // Footing.clear rejects a ground segment which approaches
                // heat more closely than .34. Account for the strip before
                // selecting a route so the first bend can avoid it too.
                if(below.getType()==Material.MAGMA_BLOCK || w.getBlockAt(i,y,k).getType()==Material.MAGMA_BLOCK){
                    heated=true;
                    double limit=Math.max(.341,half);
                    map.add(i-limit,k-limit,i+1+limit,k+1+limit,-1,0);
                    continue;
                }
                if(lid(below)){
                    changes.add(new Change(below,below.getBlockData()));
                    var floor=below.getRelative(BlockFace.DOWN);
                    changes.add(new Change(floor,floor.getBlockData()));
                    panels=cover=true;wall(i,k);continue;
                }
                if((Landing.danger(below.getType()) ||
                        !Traversal.footing(below)) &&
                        Traversal.deck(below)==0){
                    if(lid(w.getBlockAt(i,y,k)))panels=cover=true;
                    wall(i,k);continue;
                }
                var cellInfo=CollisionPlane.sample(w,i,y,k);
                Block cell=cellInfo.block;
                Material m=cellInfo.type;
                if(cellInfo.air)continue;
                if(cellInfo.liquid || cellInfo.waterBlock() ||
                        m!=Material.POINTED_DRIPSTONE && cellInfo.danger){
                    wall(i,k);continue;
                }
                long gate=0;
                if(hinge(m) && cell.getBlockData() instanceof Openable leaf){
                    panels=true;
                    changes.add(new Change(cell,leaf));
                    if(doors<16 && (Math.hypot(i+.5-x,k+.5-z)<4.5 || Math.hypot(i+.5-u,k+.5-v)<3.2)){
                        var alt=(Openable)leaf.clone();
                        alt.setOpen(!leaf.isOpen());
                        gate=1L<<++doors;
                        paint(cell,alt.getCollisionShape(cell.getLocation()).getBoundingBoxes(),-gate);
                    }
                }
                if(m==Material.BAMBOO || m==Material.END_ROD || m.name().endsWith("_CHAIN")){
                    stems=true;gate=EscapeMap.POST;
                }
                if(m==Material.POINTED_DRIPSTONE){
                    points=true;
                    if(CollisionPlane.sample(w,i,y+1,k).type==m)stack=true;
                }
                else if(!cellInfo.passable && m!=Material.BAMBOO && !CollisionPlane.sample(w,i,y+1,k).passable)hard=true;
                paint(cell,Arrays.asList(cellInfo.boxes),gate);
            }
        if(!map.build())map=null;
        else if(building(a,b,c.app.time))map.closingRoom();
    }
    private static double flat(Location a,Location b){return OwnerIntent.horizontalSquared(a,b);}
    private boolean stale(Location a,Location b,long t){
        return map==null || base.getWorld()!=a.getWorld() || a.getBlockY()!=y || t-sample>8 ||
                flat(a,base)>2.25 || flat(b,focus)>.64 || Math.abs(b.getY()-focus.getY())>.32 || !fresh();
    }
    private Location at(int i){
        return new Location(base.getWorld(),map.x(i),y+map.height(i),map.z(i));
    }

    // A player's toes can overlap a narrow offset post outside the block
    // containing their centre. Check actual support, not a height threshold.
    static boolean supported(Player p,Location b){
        double r=p.getWidth()*.5-EPS,px=b.getX(),pz=b.getZ(),top=b.getY();
        int j=Location.locToBlock(top-EPS);
        var world=b.getWorld();
        for(int i=Location.locToBlock(px-r);i<=Location.locToBlock(px+r);i++)
            for(int k=Location.locToBlock(pz-r);k<=Location.locToBlock(pz+r);k++){
                if(!world.isChunkLoaded(i>>4,k>>4))continue;
                var under=CollisionPlane.sample(world,i,j,k);
                for(var box:under.boxes)
                    if(Math.abs(j+box.getMaxY()-top)<.012 &&
                            Brush.hit(px-i,pz-k,0,0,r,box))return true;
            }
        return false;
    }
    static boolean line(Companion c,Player p,Location from){
        var eye=from.clone().add(0,c.wolf.getEyeHeight(),0);
        var v=p.getEyeLocation().toVector().subtract(eye.toVector());
        double len=v.length();
        return len<.02 || eye.getWorld().rayTraceBlocks(eye,v.multiply(1/len),len-.01,
                FluidCollisionMode.NEVER,true)==null;
    }
    private boolean acceptable(Companion c,Player p,Location at,boolean contact){
        if(!Traversal.loaded(at) || p!=null && !Stride.inside(c,p,at) || !contact && !Perch.guardRoom(c,at) ||
                Landing.touchesSculk(at))return false;
        var floor=at.clone();floor.setY(y);
        Location stand=Traversal.surface(c,floor,LowStep.RISE,0,true,true);
        if(stand==null || Math.abs(stand.getY()-at.getY())>.01)return false;
        if(contact)return line(c,p,stand);
        // Do not settle on a hazardous tip. A brief crossing is allowed.
        return Traversal.surface(c,at,.02,.02)!=null;
    }
    boolean trap(Location a,Location b){
        if(map==null || a.getWorld()!=base.getWorld() || a.getBlockY()!=y)return false;
        return pit || cover || map.unsafe(map.locate(a.getX(),a.getZ())) ||
                map.unsafe(map.locate(b.getX(),b.getZ()));
    }
    boolean rejected(Location a,Location b){
        if(map==null || !map.hasRisk || a.getWorld()!=base.getWorld() || a.getBlockY()!=y)return false;
        return !safeLine(a,b);
    }
    private boolean safeLine(Location a,Location b){
        return map.clear(a.getX(),a.getZ(),b.getX(),b.getZ());
    }
    private Location first(Companion c,Location a,int home,int dest,Location goal){
        int tries=0;
        for(int i=dest;i>=0 && (i!=home || i==dest);i=i==home?-1:map.before(i)){
            var aim=i==dest?goal:at(i);
            double dx=aim.getX()-a.getX(),dz=aim.getZ()-a.getZ(),length=Math.hypot(dx,dz);
            if(length<(i==dest?.008:.055))continue;
            if(length>2.6){
                if(i!=dest || !safeLine(a,aim))continue;
                aim=a.clone().add(dx*2.55/length,0,dz*2.55/length);
                int node=map.locate(aim.getX(),aim.getZ());
                if(map.blocked(node))continue;
                aim.setY(y+map.height(node));
            }
            if(!safeLine(a,aim))continue;
            if(i!=dest && length>1.1 && Math.min(Math.abs(dx),Math.abs(dz))>.09 &&
                    Math.min(Math.abs(dx),Math.abs(dz))<length*.52){
                Location before=aim.clone();
                if(Math.abs(dx)<Math.abs(dz))before.add(0,0,-Math.copySign(.54,dz));
                else before.add(-Math.copySign(.54,dx),0,0);
                if(safeLine(a,before) && safeLine(before,aim)){
                    Location lane=Traversal.across(c,a,before);
                    if(lane!=null && Traversal.across(c,lane,aim)!=null)return lane;
                }
            }
            Location walk=Traversal.across(c,a,aim);
            if(walk!=null && Math.abs(walk.getY()-aim.getY())<.01)return walk;
            if(++tries==5)break;
        }
        return null;
    }
    private boolean choose(Companion c,Player p,Location a,Location b,Pack.Role role,
                           int home,double bite,double radius,boolean contact){
        int limit=contact?14:9;
        double yaw=Math.toRadians(b.getYaw()),frontX=-Math.sin(yaw),frontZ=Math.cos(yaw);
        boolean reserve=false;
        if(contact && points && role!=null && role.positions.size()>=3 && b.getY()>y+.8){
            int front=0;
            for(var mate:role.positions)if(!c.wolf.getUniqueId().equals(mate.id())){
                double d=mate.at().distanceSquared(b);
                if(d<(bite+.88)*(bite+.88) && d<a.distanceSquared(b))front++;
            }
            reserve=front>=2;
        }
        int[] order=new int[limit];
        double[] nearX=new double[limit],nearZ=new double[limit];
        double[] scores=new double[limit];Arrays.fill(scores,Double.POSITIVE_INFINITY);
        Arrays.fill(order,-1);
        for(int i=0;i<map.count();i++){
            double travel=map.cost(i);
            if(!Double.isFinite(travel) || travel>(contact?17:13) || map.unsafe(i))continue;
            double x=map.x(i),z=map.z(i),dy=y+map.height(i)-b.getY();
            double dx=x-b.getX(),dz=z-b.getZ(),dist=dx*dx+dz*dz;
            double score;
            if(contact){
                if(!checking && travel>8.25 || dist+dy*dy>(bite+.23)*(bite+.23))continue;
                boolean edge=dist+dy*dy>(bite-.045)*(bite-.045);
                if(edge){
                    x=map.xNear(i,b.getX());z=map.zNear(i,b.getZ());
                    dx=x-b.getX();dz=z-b.getZ();dist=dx*dx+dz*dz;
                    if(dist+dy*dy>(bite-.002)*(bite-.002))continue;
                }
                score=travel+.35*Math.sqrt(dist+dy*dy)+(edge?.19:0);
                if(careful)score+=exposedSide(dx,dz,frontX,frontZ);
            }else {
                double d=Math.sqrt(dist);
                double deficit=Math.max(0,radius-d);
                score=travel*.28+Math.abs(d-radius)+deficit*1.8+(map.roomy(i)?0:.6)+map.height(i);
                // When the only door is shut, even a short step away
                // may make a better place to wait for it to reopen.
                if(!map.unsafe(home) && d<Math.min(radius,Math.sqrt(flat(a,b)))-.25)continue;
            }
            if(avoid!=null && avoid.getWorld()==a.getWorld() && c.app.time<until &&
                    Math.hypot(avoid.getX()-x,avoid.getZ()-z)<.73)score+=2.6;
            if(score>=scores[limit-1])continue;
            if(role!=null && role.positions.size()>1){
                int ahead=0;
                for(var mate:role.positions)if(!c.wolf.getUniqueId().equals(mate.id())){
                    double distance=Math.hypot(mate.at().getX()-x,mate.at().getZ()-z);
                    if(distance<1.55)score+=(1.55-distance)*(contact?1.06:1.3);
                    if(reserve && distance<1.98 && mate.at().distanceSquared(b)<(bite+.88)*(bite+.88)){
                        ahead=2;break;
                    }
                    if(contact && distance<1.18 && Math.abs(mate.at().getY()-(y+map.height(i)))<.88 &&
                            mate.at().distanceSquared(b)<=(bite+.20)*(bite+.20) &&
                            mate.at().distanceSquared(b)<a.distanceSquared(b))ahead++;
                }
                // Two partners already pressing this very ledge. Seek
                // a different flank, or watch the outlet until it clears.
                if(ahead>=2)continue;
            }
            int j=limit-1;
            if(score>=scores[j])continue;
            while(j>0 && scores[j-1]>score){
                scores[j]=scores[j-1];order[j]=order[j-1];
                nearX[j]=nearX[j-1];nearZ[j]=nearZ[j-1];j--;
            }
            scores[j]=score;order[j]=i;nearX[j]=x;nearZ[j]=z;
        }
        for(int j=0;j<limit;j++){
            int i=order[j];
            if(i<0)break;
            var dest=new Location(base.getWorld(),nearX[j],y+map.height(i),nearZ[j]);
            if(!acceptable(c,p,dest,contact))continue;
            if(!contact && (home==i || flat(a,dest)<.18))return true;
            if((way=first(c,a,home,i,dest))!=null){
                jaw=contact?dest:null;
                return true;
            }
        }
        return false;
    }

    private boolean nearRisk(double x,double z,double r){
        if(!map.hasRisk)return false;
        for(int i=-1;i<=1;i++)for(int j=-1;j<=1;j++)
            if(map.unsafe(map.locate(x+i*r,z+j*r)))return true;
        return false;
    }
    private boolean pinched(Location a,Location b){
        double x=a.getX(),z=a.getZ(),dx=b.getX()-x,dz=b.getZ()-z;
        double scale=.29/Math.max(.1,Math.hypot(dx,dz));
        double u=dz*scale,v=-dx*scale;
        return !map.clear(x+u,z+v,x+dx+u,z+dz+v) || !map.clear(x-u,z-v,x+dx-u,z+dz-v);
    }
    boolean committed(Player p,Location a,long t){
        return waiting && t-last<=2 && map!=null && p.getUniqueId().equals(actor) &&
                focus.getWorld()==a.getWorld() && flat(p.getLocation(),focus)<1 &&
                base.getWorld()==a.getWorld() && (panels || pit || heated || hard && !stems || map.unsafe(map.locate(a.getX(),a.getZ()))) &&
                (way!=null || map.hasRisk || pit || cover || heated);
    }
    private boolean plan(Companion c,Player p,Location here,Location target,
                         Pack.Role role,double bite,boolean visible){
        int home=map.start(here.getX(),here.getZ());
        if(home<0)return false;
        boolean leaving=map.unsafe(home);
        boolean corridor=pit || map.unsafe(map.locate(target.getX(),target.getZ()));
        boolean above=target.getY()-here.getY()>1.01 && supported(p,target);
        boolean close=visible && here.distanceSquared(target)<=bite*bite;
        if(!leaving && close)return false;
        if(checking && !leaving){
            map.paths(home);
            if(choose(c,p,here,target,role,home,bite,0,true))return true;
            return building(here,target,c.app.time) && outlet(c,p,here,target,home);
        }
        // A flexing stalk in an existing aisle has a dedicated swept
        // clearance check and must retain its original approach speed.
        if(stems && !leaving && !corridor && !panels && !heated && !points)return false;
        boolean blocked=!safeLine(here,target);
        boolean column=blocked && (stack && !above || heated);
        // Retain normal open-field formation, leaps and approach choices.
        boolean tight=(panels || hard && !stems && !points) && pinched(here,target);
        if(!leaving && !corridor && !above && !blocked && !tight && (visible || !panels))return false;
        if(!leaving && !corridor && !panels && !column && !(points && above) && !(hard && (blocked || tight) && !above))
            return false;
        map.paths(home);
        if(!leaving && choose(c,p,here,target,role,home,bite,0,true))return true;
        if(building(here,target,c.app.time) && (outlet(c,p,here,target,home) ||
                overWall(c,p,here,home)))return true;
        if(!leaving && !corridor && !panels && !column && !(points && above))return false;
        double radius=Math.max(4.12,PvpManeuvers.reach(p)+1.05);
        if(!leaving && flat(here,target)>(radius+.8)*(radius+.8)){
            // Retain the current side of a blocked entrance. A partial
            // route to its back wall would simply start the lure again.
            if(!corridor && !map.hasRisk && !above && !column && !cover)return false;
            return true;
        }
        choose(c,p,here,target,role,home,bite,radius,false);
        return true;
    }

    // Ordinary follow and mob pursuit use the same connected space.
    // Stop on the near side of a closing throat. Leave commands,
    // rescues and long-range travel to TrackGoal.
    private boolean trail(Companion c,Location a,Location b){
        int home=map.start(a.getX(),a.getZ()),end=map.locate(b.getX(),b.getZ());
        if(home<0 || end<0)return false;
        boolean inside=map.unsafe(home),avoid=pit || map.unsafe(end);
        boolean cut=!safeLine(a,b);
        if(!inside && !avoid && !cut && (!(panels || hard && !stems && !points) || !pinched(a,b)))return false;
        if(!inside && !avoid && !panels && (!hard || stems || points))return false;
        map.paths(home);
        int chosen=-1;
        double best=Double.MAX_VALUE;
        for(int i=0;i<map.count();i++){
            double travel=map.cost(i);
            if(!Double.isFinite(travel) || map.unsafe(i) || travel>12)continue;
            double dx=map.x(i)-b.getX(),dz=map.z(i)-b.getZ();
            double score=Math.hypot(dx,dz)+travel*.12;
            if(inside || avoid){
                // An arrival point with a little braking room outside.
                if(!map.roomy(i))score+=inside?1.5:.63;
                if(avoid && !inside && nearRisk(map.x(i),map.z(i),.64))continue;
                if(inside)score+=travel*.42;
            }else if(dx*dx+dz*dz>1.15*1.15)continue;
            if(score>=best || !acceptable(c,null,at(i),false))continue;
            best=score;chosen=i;
        }
        if(chosen>=0 && chosen!=home && flat(a,at(chosen))>.24)
            way=first(c,a,home,chosen,at(chosen));
        return way!=null || inside || avoid || cover && cut;
    }
    boolean travel(Companion c,Pack.State s,Location here,Location target,double speed){
        var foe=c.wolf.getTarget();
        if(foe instanceof Player || foe==null && !c.goal.followingOwner() || c.sitHome!=null ||
                c.intercept!=null || c.onUrgentMission() || c.fetch!=null ||
                c.returningToOwner || c.app.time<c.recallUntil || c.ownerSneaking() ||
                flat(here,target)<.90 || target.getY()-here.getY()>1.01)return false;
        return direct(c,s,null,here,target,null,c.app.time,0,false,speed,false);
    }
    boolean renew(Location a,Location b,long t){
        return map!=null && t-last<=1 && base.getWorld()==a.getWorld() && way!=null &&
                a.getBlockY()==y && fresh() && safeLine(a,b);
    }
    boolean move(Companion c,Pack.State s,Player p,Location here,Location target,
                 Pack.Role role,long t,double bite,boolean visible){
        return move(c,s,p,here,target,role,t,bite,visible,false);
    }
    boolean move(Companion c,Pack.State s,Player p,Location here,Location target,
                 Pack.Role role,long t,double bite,boolean visible,boolean footwork){
        return direct(c,s,p,here,target,role,t,bite,visible,Pace.WALK,footwork);
    }
    private boolean direct(Companion c,Pack.State s,Player p,Location here,Location target,
                           Pack.Role role,long t,double bite,boolean visible,double speed,boolean footwork){
        var w=c.wolf;
        if(w.isInWater() || w.isInLava() || !w.isOnGround() || !c.free() || c.diving.active ||
                c.motion.airborne() || w.getFireTicks()>0 || c.restricted || c.transferring ||
                c.escape!=null || c.kite!=null || c.retreating || c.returningHome ||
                w.isSitting() || w.isLeashed() || w.isInsideVehicle() ||
                w.getWidth()>1 || w.getHeight()>1 || !Precision.controlled(w) || c.emergencyRescue || p!=null && !c.canFight() ||
                flat(here,target)>8.2*8.2 || target.getY()-here.getY()>3 ||
                target.getY()-here.getY()<-3.95 || !Traversal.loaded(here) || !Traversal.loaded(target) ||
                p!=null && (!Stride.inside(c,p,here) || !Stride.inside(c,p,target)))return false;
        UUID task=p==null?null:p.getUniqueId();
        if(!Objects.equals(task,actor) || t-last>4){
            map=null;actor=task;retry=0;avoid=jaw=vault=runout=null;launched=-100;
        }
        last=t;
        if(t<retry && !checking)return false;
        boolean caution=checking && visible && p!=null && wary(s,p,here,target,t);
        boolean recalc=caution!=careful || stale(here,target,t);
        careful=caution;
        boolean changed=requested!=checking || !recalc && jaw!=null && p!=null &&
                (jaw.distanceSquared(target)>bite*bite || !line(c,p,jaw));
        requested=checking;
        if(recalc){
            map=null;changes.clear();way=jaw=null;waiting=false;
            pit=boxed(here,target);
            if(!pit && (target.getY()-here.getY()<-.85 || !checking && !needed(here,target))){retry=t+3;return false;}
            base=here.clone();focus=target.clone();sample=t;
            scan(c,here,target);
            if(map==null){retry=t+5;return false;}
        }
        // Still map the exits along a wall, but don't let a cached route
        // to a bite override a decision to stay out of an aimed swing.
        // An animal already inside a pocket gets its escape first.
        if(footwork && !map.unsafe(map.start(here.getX(),here.getZ()))){
            jaw=way=null;waiting=false;attempt=t-4;
            return false;
        }
        boolean reached=way!=null && flat(way,here)<.48*.48;
        if(way!=null && t-attempt>=6 && flat(base,here)<.035){
            avoid=way;until=t+12;way=null;reached=true;
        }
        if(recalc || changed || reached || way==null && t-attempt>=4 ||
                way!=null && !safeLine(here,way)){
            vault=runout=null;launched=-100;way=null;jaw=null;attempt=t;
            waiting=p==null?trail(c,here,target):plan(c,p,here,target,role,bite,visible);
            if(waiting && careful && !changeFoot(c,p,here,target,t)){
                way=jaw=null;waiting=false;
            }
        }
        if(!waiting)return false;
        if(visible && here.distanceSquared(target)<=bite*bite &&
                !map.unsafe(map.locate(here.getX(),here.getZ())))return false;
        if(way!=null && way==vault && p!=null && runout!=null){
            s.precision.fine.clearGuide();
            if(safePad(c,p,way) && safePad(c,p,runout) && LowStep.overhead(c,here,way,way.getY()) &&
                    clearOfReach(c,p.getEyeLocation(),here,way.clone().add(0,.30,0),BiteWindow.reach(p)) &&
                    Precision.steer(w,way,speed)){
                s.footstep.approach(c,here,way);
                launched=t;
            }else way=null;
        }else if(way!=null && !s.precision.fine.guided(c,here,way,target,speed)){
            // A changed floor or collision cannot become an ordinary
            // fallback order into the same entrance in this update.
            map=null;way=null;
        }
        if(way==null)s.precision.fine.brake(c,here);
        if(p==null){
            if(w.getPathfinder().hasPath())w.getPathfinder().stopPathfinding();
        }else{
            s.stride.reset();s.next=0;s.avoiding=s.flank=false;
            Pack.hold(s,w.getPathfinder());
        }
        return true;
    }
}
