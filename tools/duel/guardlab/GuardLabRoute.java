package lab;

import java.util.*;
import org.bukkit.*;

// Walks the way a player would: one block up, three down, around walls and
// anything that burns. Only loaded blocks near both ends are read.
final class GuardLabRoute {
    private static final int LIMIT=1800;
    private record Cell(int x,int y,int z){}
    private record Step(Cell cell,double cost,double left,Step from){}
    private final World world;
    private final Map<Cell,Boolean> seen=new HashMap<>();
    private GuardLabRoute(World world){this.world=world;}
    private Material type(int x,int y,int z){
        return world.isChunkLoaded(x>>4,z>>4)?world.getBlockAt(x,y,z).getType():Material.BEDROCK;
    }
    private boolean open(int x,int y,int z){
        Material m=type(x,y,z);
        return (m.isAir() || world.getBlockAt(x,y,z).isPassable()) && switch(m){
            case LAVA,FIRE,SOUL_FIRE,COBWEB,POWDER_SNOW,SWEET_BERRY_BUSH,WITHER_ROSE,END_PORTAL,NETHER_PORTAL -> false;
            default -> true;
        };
    }
    private boolean floor(int x,int y,int z){
        Material m=type(x,y,z);
        if(m.isAir() || world.getBlockAt(x,y,z).isPassable())return false;
        return m!=Material.MAGMA_BLOCK && m!=Material.CACTUS && m!=Material.CAMPFIRE && m!=Material.SOUL_CAMPFIRE &&
                !Tag.FENCES.isTagged(m) && !Tag.WALLS.isTagged(m) && !Tag.FENCE_GATES.isTagged(m);
    }
    private boolean stands(int x,int y,int z){
        return seen.computeIfAbsent(new Cell(x,y,z),c->open(x,y,z) && open(x,y+1,z) &&
                (floor(x,y-1,z) || type(x,y,z)==Material.WATER));
    }
    static boolean stands(World world,int x,int y,int z){return new GuardLabRoute(world).stands(x,y,z);}
    // A body's width of level ground all the way.
    static boolean straight(Location a,Location b){
        if(Math.abs(a.getY()-b.getY())>.6)return false;
        var route=new GuardLabRoute(a.getWorld());
        double dx=b.getX()-a.getX(),dz=b.getZ()-a.getZ(),d=Math.hypot(dx,dz);
        if(d<.01)return true;
        int y=(int)Math.floor(a.getY()+.1);
        for(double s=0;s<=d;s+=.4)for(int side=-1;side<=1;side+=2){
            double x=a.getX()+dx*s/d-side*.3*dz/d,z=a.getZ()+dz*s/d+side*.3*dx/d;
            if(!route.stands((int)Math.floor(x),y,(int)Math.floor(z)))return false;
        }
        return true;
    }
    // The same over open country: up and down single steps, but not through water.
    static boolean line(Location a,Location b){
        var route=new GuardLabRoute(a.getWorld());
        double dx=b.getX()-a.getX(),dz=b.getZ()-a.getZ(),d=Math.hypot(dx,dz);
        if(d<.01)return true;
        for(int side=-1;side<=1;side+=2){
            int y=(int)Math.floor(a.getY()+.1),px=0,pz=0;
            for(double s=0;s<=d;s+=.4){
                int x=(int)Math.floor(a.getX()+dx*s/d-side*.3*dz/d),z=(int)Math.floor(a.getZ()+dz*s/d+side*.3*dx/d);
                if(s>0 && x==px && z==pz)continue;
                if(!route.stands(x,y,z)){
                    if(route.stands(x,y+1,z) && (s==0 || route.open(px,y+2,pz)))y++;
                    else{
                        int down=1;
                        while(down<=3 && !route.stands(x,y-down,z) && route.open(x,y-down+1,z))down++;
                        if(down>3 || !route.stands(x,y-down,z) || !route.open(x,y+1,z))return false;
                        y-=down;
                    }
                }
                if(route.type(x,y,z)==Material.WATER)return false;
                px=x;pz=z;
            }
            if(Math.abs(y-b.getY())>1.1)return false;
        }
        return true;
    }
    // Room for a leap at a run: ground to land on all along, a head's height above it, no water.
    static boolean leap(Location at,double dx,double dz){
        var route=new GuardLabRoute(at.getWorld());
        double d=Math.hypot(dx,dz);
        int y=(int)Math.floor(at.getY()+.1);
        for(double s=1;s<=4;s+=.75){
            int x=(int)Math.floor(at.getX()+dx*s/d),z=(int)Math.floor(at.getZ()+dz*s/d),top=y+1;
            if(!route.open(x,y+2,z) || !route.open(x,y+1,z))return false;
            while(top>=y-2 && !route.stands(x,top,z))top--;
            if(top<y-2 || route.type(x,top,z)==Material.WATER)return false;
        }
        return true;
    }
    // Ends as close to the goal as feet can get. Empty when already there.
    static List<Location> find(Location from,Location goal){
        var route=new GuardLabRoute(from.getWorld());
        var start=route.ground(from);
        var end=route.ground(goal);
        var open=new PriorityQueue<Step>(Comparator.comparingDouble(s->s.cost+s.left));
        var best=new HashMap<Cell,Double>();
        var nearest=new Step(start,0,distance(start,end),null);
        open.add(nearest);
        best.put(start,0.);
        for(int n=0;n<LIMIT && !open.isEmpty();n++){
            var at=open.poll();
            if(at.cost>best.get(at.cell))continue;
            if(at.left<nearest.left)nearest=at;
            if(at.cell.equals(end))break;
            route.around(at,end,open,best);
        }
        var path=new ArrayDeque<Location>();
        for(var s=nearest;s.from!=null;s=s.from)
            path.addFirst(new Location(from.getWorld(),s.cell.x+.5,s.cell.y,s.cell.z+.5));
        return List.copyOf(path);
    }
    private void around(Step at,Cell end,PriorityQueue<Step> open,Map<Cell,Double> best){
        var c=at.cell;
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            if(dx==0 && dz==0)continue;
            boolean corner=dx!=0 && dz!=0;
            for(int dy=1;dy>=-3;dy--){
                var next=new Cell(c.x+dx,c.y+dy,c.z+dz);
                if(!stands(next.x,next.y,next.z))continue;
                if(corner && (dy!=0 || !stands(c.x+dx,c.y,c.z) || !stands(c.x,c.y,c.z+dz)))break;
                // Headroom to jump from here, or to drop from over there.
                if(dy>0 && !open(c.x,c.y+2,c.z) || dy<0 && !clear(next,c.y+1))break;
                double cost=at.cost+(corner?1.414:1)+(dy>0?.6:-.3*dy)+(type(next.x,next.y,next.z)==Material.WATER?2:0);
                if(cost<best.getOrDefault(next,Double.POSITIVE_INFINITY)){
                    best.put(next,cost);
                    open.add(new Step(next,cost,distance(next,end),at));
                }
                break;
            }
        }
    }
    private boolean clear(Cell c,int top){
        for(int y=c.y+2;y<=top;y++)if(!open(c.x,y,c.z))return false;
        return true;
    }
    private Cell ground(Location at){
        int x=at.getBlockX(),y=(int)Math.floor(at.getY()+.1),z=at.getBlockZ();
        for(int down=0;down<=5;down++)if(stands(x,y-down,z))return new Cell(x,y-down,z);
        return new Cell(x,y,z);
    }
    private static double distance(Cell a,Cell b){
        return Math.hypot(Math.hypot(a.x-b.x,a.z-b.z),a.y-b.y);
    }
}
