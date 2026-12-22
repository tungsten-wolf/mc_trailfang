package dev.trailfang;

import java.util.ArrayList;
import java.util.Arrays;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;

/** A bounded level walk around offset collision boxes. A cell centre
 * need not be walkable for a shoulder-width passage to exist beside it. */
final class Clearance {
    private static final int R=30,N=2*R+1,HOME=N*R+R;
    private static final double STEP=.09;
    private static final int[] SIDES={1,-1,N,-N};
    private final short[] prev=new short[N*N],queue=new short[N*N];
    private final ArrayList<BoundingBox> wall=new ArrayList<>();
    private final Location origin;
    private final double half;

    private Clearance(Location at,double half){origin=at;this.half=half;}

    private final double[] east=new double[N],south=new double[N];

    private static int index(double[] axis,double d){
        int key=Arrays.binarySearch(axis,d);
        return key<0?-key-1:key;
    }

    private void solid(double a,double b,double x,double z) {
        a-=origin.getX()+half;b-=origin.getZ()+half;
        x-=origin.getX()-half;z-=origin.getZ()-half;
        if(a>=R*STEP || x<=-R*STEP || b>=R*STEP || z<=-R*STEP)return;
        wall.add(new BoundingBox(a,0,b,x,1,z));
    }

    // A gap between two offset tips can be narrower than our sampling
    // pitch even after subtracting the wolf's shoulders. Centre the nearest
    // line in that interval. It stays within half a pitch of its grid point,
    // so the axes remain sorted and the search budget does not change.
    private static void fit(double[] axis,double low,double high){
        if(high-low<.015 || high-low>STEP*1.5)return;
        double middle=(low+high)*.5;
        int i=R+(int)Math.round(middle/STEP);
        if(i<=0 || i>=N-1 || i==R)return;
        if(axis[i]<=low+.006 || axis[i]>=high-.006)axis[i]=middle;
    }

    private void grid(){
        for(int i=0;i<N;i++)east[i]=south[i]=(i-R)*STEP;
        for(var a:wall)for(var b:wall){
            if(a.getMaxZ()>b.getMinZ() && b.getMaxZ()>a.getMinZ())
                fit(east,a.getMaxX(),b.getMinX());
            if(a.getMaxX()>b.getMinX() && b.getMaxX()>a.getMinX())
                fit(south,a.getMaxZ(),b.getMinZ());
        }
        for(var box:wall){
            int l=index(east,box.getMinX()),r=index(east,box.getMaxX());
            int lo=index(south,box.getMinZ()),hi=index(south,box.getMaxZ());
            for(int k=lo;k<hi;k++)Arrays.fill(prev,N*k+l,N*k+r,(short)-1);
        }
    }

    private boolean map(double height, int boxLimit){
        var world=origin.getWorld();
        int y=origin.getBlockY();
        double r=R*STEP+half;
        boolean narrow=false;
        for(int i=Location.locToBlock(origin.getX()-r);i<=Location.locToBlock(origin.getX()+r);i++)
            for(int k=Location.locToBlock(origin.getZ()-r);k<=Location.locToBlock(origin.getZ()+r);k++){
                if(!world.isChunkLoaded(i>>4,k>>4)){solid(i,k,i+1,k+1);continue;}
                var lower=CollisionPlane.sample(world,i,y-1,k);
                if(lower.danger || !lower.footing()){
                    solid(i,k,i+1,k+1);continue;
                }
                for(int j=y;j<=y+1;j++){
                    var b=CollisionPlane.sample(world,i,j,k);Material m=b.type;
                    if(b.air)continue;
                    if(b.liquid || b.waterBlock() ||
                            m!=Material.POINTED_DRIPSTONE && b.danger){
                        solid(i,k,i+1,k+1);break;
                    }
                    for(var box:b.boxes){
                        if(box.getMinY()+j>=y+height || box.getMaxY()+j<=y)continue;
                        if(box.getWidthX()<1 || box.getWidthZ()<1)narrow=true;
                        solid(i+box.getMinX(),k+box.getMinZ(),i+box.getMaxX(),k+box.getMaxZ());
                        if(wall.size()>boxLimit)return false;
                    }
                }
            }
        if(!narrow || wall.size()>boxLimit)return false;
        grid();
        return prev[HOME]==0;
    }

    private double x(int i){return east[i%N];}
    private double z(int i){return south[i/N];}

    // Flood the small neighbourhood with cardinal steps. Mark a point when
    // enqueued, so both the visited table and the queue are bounded by N².
    // Choose a useful advance, allowing the first leg to go sideways.
    private int route(double dx,double dz) {
        int head=0,tail=1,best=HOME;
        double cost=Math.hypot(dx,dz)-.30;
        queue[0]=HOME;prev[HOME]=HOME;
        for(int depth=1;head<tail && depth<=50;depth++){
            int stop=tail;
            while(head<stop){
                int point=queue[head++];
                if(point%N==0 || point%N==N-1 || point<N || point>=N*(N-1))continue;
                for(int turn:SIDES){
                    int k=point+turn;
                    if(prev[k]!=0)continue;
                    prev[k]=(short)point;queue[tail++]=(short)k;
                    double score=Math.hypot(dx-x(k),dz-z(k))+depth*STEP*.12;
                    if(score<cost){best=k;cost=score;}
                }
            }
        }
        return best;
    }

    private boolean free(double x,double z){
        for(var b:wall)if(Traversal.crosses(0,0,x,z,b.getMinX(),b.getMinZ(),b.getMaxX(),b.getMaxZ()))
            return false;
        return true;
    }

    // Check again after a gate, trapdoor or floor changes between steps.
    static boolean valid(Companion c,Player p,Location at,Location pad){
        if(at.getWorld()!=pad.getWorld() || Math.abs(at.getY()-pad.getY())>.01 ||
                !Perch.guardRoom(c,pad) || !Stride.dry(c,p,pad,null) ||
                Traversal.surface(c,pad,.01,.01)==null)return false;
        Location stand=Bypass.walk(c,at,pad);
        return stand!=null && Math.abs(stand.getY()-pad.getY())<=.01;
    }

    // The normal movement controller may hop when the paw position
    // shares a cell with a thin obstacle. For a short turn make room
    // to stop, or give the controller a smaller approach request.
    static double pace(Companion c,Player p,Location at,Location pad){
        double d=Math.sqrt(OwnerIntent.horizontalSquared(at,pad));
        if(d<.01)return 0;
        if(d>=.96 || at.getBlock().isPassable())return 1;
        Location ahead=at.clone().add((pad.getX()-at.getX())*.96/d,0,(pad.getZ()-at.getZ())*.96/d);
        return d>=c.wolf.getWidth() && valid(c,p,at,ahead)?1:Math.sqrt(d/(.96+c.wolf.getWidth()*.5));
    }

    private static boolean full(Location pad){
        if(!Traversal.loaded(pad))return false;
        var floor=pad.getWorld().getBlockAt(pad.getBlockX(),pad.getBlockY()-1,pad.getBlockZ());
        return !Landing.danger(floor.getType()) &&
                Traversal.footing(floor);
    }

    static boolean valid(Companion c,Player p,Location at,Location pad,boolean edge){
        return (!edge || c.wolf.getWidth()<=1 && full(pad)) && valid(c,p,at,pad);
    }

    // A paw can still rest on the lip of a full block while the body
    // centre hangs over a lower shape. Step back onto that same support.
    static Location lip(Companion c,Player p,Location at){
        if(!Traversal.loaded(at) || c.wolf.getWidth()>1)return null;
        double half=c.wolf.getWidth()*.5-1.e-5;
        int y=at.getBlockY()-1;
        var world=at.getWorld();
        var under=world.getBlockAt(at.getBlockX(),y,at.getBlockZ());
        if(under.isPassable() || ShoreApproach.waterBlock(under) ||
                Traversal.footing(under) ||
                under.getType()!=Material.POINTED_DRIPSTONE && Landing.danger(under.getType()) ||
                Traversal.surface(c,at,.01,.01)!=null)return null;
        for(int i=Location.locToBlock(at.getX()-half);i<=Location.locToBlock(at.getX()+half);i++)
            for(int k=Location.locToBlock(at.getZ()-half);k<=Location.locToBlock(at.getZ()+half);k++){
                Location pad=new Location(world,i+.5,at.getY(),k+.5);
                if(valid(c,p,at,pad,true))return pad;
            }
        return null;
    }

    static Location first(Companion c,Player p,Location at){
        if(!CollisionPlane.reserveLocalScan(c.app))return null;
        double half=c.wolf.getWidth()*.5-1.e-5;
        var plan=new Clearance(at,half);
        if(!plan.map(c.wolf.getHeight(),CollisionPlane.clearanceBoxLimit(c.app)))return null;
        Location target=p.getLocation();
        int best=plan.route(target.getX()-at.getX(),target.getZ()-at.getZ());
        int tries=0;
        for(int k=best;k!=HOME;k=plan.prev[k]){
            double x=plan.x(k),z=plan.z(k);
            if(x*x+z*z>7.84 || x*x+z*z<.002025 || !plan.free(x,z))continue;
            Location pad=at.clone().add(x,0,z);
            if(valid(c,p,at,pad))return pad;
            if(++tries>=3)break;
        }
        return null;
    }
}
