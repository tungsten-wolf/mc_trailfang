package dev.trailfang;

import java.util.ArrayList;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockSupport;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.util.BoundingBox;

/** Walking clearance only. Teleport, rescue, lava and parkour rules stay separate. */
final class Traversal {
    private Traversal() {}
    private static final double EPS=1.e-5;

    static boolean loaded(Location at) {
        World w=at.getWorld();
        return w!=null && at.getBlockY()>w.getMinHeight() && at.getBlockY()+2<w.getMaxHeight()
                && w.isChunkLoaded(at.getBlockX()>>4,at.getBlockZ()>>4);
    }

    static boolean irregular(Material m) {
        if (m==Material.AIR || m==Material.STONE || m==Material.GRASS_BLOCK || m==Material.DIRT ||
                m==Material.WATER || m==Material.LAVA || m==Material.CAVE_AIR) return false;
        String name=m.name();
        return m==Material.BAMBOO || m==Material.BAMBOO_SAPLING || m==Material.POINTED_DRIPSTONE || m==Material.IRON_BARS || m==Material.SNOW ||
                m==Material.LANTERN || m==Material.SOUL_LANTERN || m==Material.DIRT_PATH ||
                m==Material.FARMLAND || m==Material.MUD || m==Material.SOUL_SAND ||
                m==Material.CHEST || m==Material.TRAPPED_CHEST || m==Material.ENDER_CHEST ||
                name.endsWith("_TRAPDOOR") || name.endsWith("_DOOR") || name.endsWith("_CARPET") ||
                name.endsWith("_SLAB") || name.endsWith("_STAIRS") || name.endsWith("_FENCE_GATE") ||
                name.endsWith("_FENCE") || name.endsWith("_WALL") || name.endsWith("_PANE") ||
                name.endsWith("_CHAIN") || name.endsWith("_ROD") || name.endsWith("_LANTERN") ||
                name.endsWith("_BED") || name.endsWith("_SHULKER_BOX") || name.endsWith("_CANDLE");
    }

    // A material name is only a cheap hint. A candle cluster, a bite taken
    // out of cake, an extended piston or a plugin-provided state can change
    // the shape without changing the type. Do not cache live voxel shapes.
    private static boolean shaped(World w, int x, int y, int z) {
        return CollisionPlane.sample(w, x, y, z).shaped();
    }

    static boolean special(Location at) {
        if (!loaded(at)) return false;
        World w=at.getWorld();
        int x=at.getBlockX(),y=at.getBlockY(),z=at.getBlockZ();
        var top=CollisionPlane.sample(w,x,y+1,z);
        return shaped(w,x,y,z) || shaped(w,x,y-1,z) || top.shaped() || lowRoof(top);
    }

    // Clip a centre segment against the XZ projection expanded by the actual
    // half-width. A Minecraft body stays axis-aligned even on a diagonal.
    static boolean crosses(double x,double z,double dx,double dz,double left,double north,double right,double south){
        double lo=0,hi=1;
        if(Math.abs(dx)<EPS){
            if(x<=left || x>=right)return false;
        }else{
            double a=(left-x)/dx,b=(right-x)/dx;
            lo=Math.max(lo,Math.min(a,b));hi=Math.min(hi,Math.max(a,b));
        }
        if(Math.abs(dz)<EPS){
            if(z<=north || z>=south)return false;
        }else{
            double a=(north-z)/dz,b=(south-z)/dz;
            lo=Math.max(lo,Math.min(a,b));hi=Math.min(hi,Math.max(a,b));
        }
        return lo<hi;
    }

    static boolean shoulders(Location from,Location to,double half) {
        return shoulders(from,to,half,false);
    }

    // A short Paper segment may skip a corner made from perfectly ordinary
    // full cubes. Test cells swept at body height, never the floor's opacity.
    private static boolean shoulders(Location from,Location to,double half,boolean walls) {
        double x=from.getX(),z=from.getZ(),dx=to.getX()-x,dz=to.getZ()-z;
        if(Math.hypot(dx,dz)>4 || half<=0 || half>1.5)return false;
        half-=EPS;
        for(int i=Location.locToBlock(Math.min(x,x+dx)-half);i<=Location.locToBlock(Math.max(x,x+dx)+half);i++)
            for(int k=Location.locToBlock(Math.min(z,z+dz)-half);k<=Location.locToBlock(Math.max(z,z+dz)+half);k++){
                if(!crosses(x,z,dx,dz,i-half,k-half,i+1+half,k+1+half))continue;
                var cell=new Location(from.getWorld(),i,from.getY(),k);
                if(special(cell) || walls && (!loaded(cell) || !cell.getBlock().isPassable() &&
                        !cell.getBlock().isLiquid()))return true;
            }
        return false;
    }

    // A diagonal may graze a thin corner entirely between two samples.
    // Only the outer two corners of the swept rectangle can be new.
    static boolean clips(Location a,Location b,double half,double height){
        double x=a.getX(),z=a.getZ(),dx=b.getX()-x,dz=b.getZ()-z;
        if(Math.abs(dx)<EPS || Math.abs(dz)<EPS)return false;
        double y=Math.max(a.getY(),b.getY());
        int base=Location.locToBlock(y);
        half-=EPS;
        for(int sign=-1;sign<=1;sign+=2){
            int i=Location.locToBlock(sign>0?b.getX()+Math.copySign(half,dx):x-Math.copySign(half,dx));
            int k=Location.locToBlock(sign>0?z-Math.copySign(half,dz):b.getZ()+Math.copySign(half,dz));
            if(!a.getWorld().isChunkLoaded(i>>4,k>>4))return true;
            for(int j=base-1;j<=Location.locToBlock(y+height-EPS);j++){
                var cell=CollisionPlane.sample(a.getWorld(),i,j,k);
                if(!cell.shaped())continue;
                for(BoundingBox box:cell.boxes){
                    if(j+box.getMaxY()<=y+EPS || j+box.getMinY()>=y+height-EPS)continue;
                    if(crosses(x-i,z-k,dx,dz,box.getMinX()-half,box.getMinZ()-half,
                            box.getMaxX()+half,box.getMaxZ()+half))return true;
                }
            }
        }
        return false;
    }

    private static boolean lowRoof(CollisionPlane.Cell top) {
        Material type=top.type;
        return !top.air && !top.liquid && !top.passable && !top.danger;
    }

    static boolean sheltered(Location at) {
        return loaded(at) && lowRoof(CollisionPlane.sample(at.getWorld(),at.getBlockX(),at.getBlockY()+1,at.getBlockZ()));
    }

    static boolean support(Material m, BoundingBox b) {
        if (m==Material.BAMBOO || m==Material.BAMBOO_SAPLING || Landing.danger(m) || b.getWidthX()<.24 || b.getWidthZ()<.24) return false;
        String n=m.name();
        return !(n.endsWith("_FENCE") || n.endsWith("_FENCE_GATE") || n.endsWith("_WALL") ||
                n.endsWith("_PANE") || n.endsWith("_DOOR") || m==Material.IRON_BARS);
    }

    // An isolated half slab still needs a solid base for water exits.
    // Only recognize dry caps above the ordinary walking threshold.
    // Require a complete cap in this column. A hole, waterlogged step or
    // connected post must keep the normal fluid checks.
    static double deck(Block fluid){
        if(fluid.getType()!=Material.WATER)return 0;
        var cap=fluid.getRelative(org.bukkit.block.BlockFace.UP);
        var type=cap.getType();
        if(type.isAir() || cap.isLiquid() || Landing.danger(type) ||
                ShoreApproach.waterBlock(cap))return 0;
        for(var b:cap.getCollisionShape().getBoundingBoxes()){
            if(b.getMinX()<=EPS && b.getMinZ()<=EPS && b.getMaxX()>=1-EPS &&
                    b.getMaxZ()>=1-EPS && b.getMinY()<=EPS &&
                    LowStep.shortRise(b.getMaxY()) && support(type,b))return b.getMaxY();
        }
        return 0;
    }
    // Only the four neighbouring samples in ShoreApproach.near use this.
    // The body, swimming and crossing checks must still see actual fluid.
    static boolean openWater(Location sample){
        if(!ShoreApproach.water(sample))return false;
        Block side=sample.getBlock();
        return !(side.getBlockData() instanceof Leaves && leafCube(side));
    }
    static boolean wetBelow(Block below,Location feet){
        if(!ShoreApproach.waterBlock(below))return false;
        // Source water within an intact leaf does not reach a paw on top.
        // The feet cell is still checked separately by ShoreApproach.water.
        if(feet.getY()>=below.getY()+1-EPS && below.getBlockData() instanceof Leaves &&
                leafCube(below))return false;
        double top=deck(below);
        return top==0 || feet.getY()<below.getY()+1+top-.012;
    }

    private record Shape(BoundingBox box,boolean floor,boolean shortPart) {}

    // CraftBlock gives coordinates relative to the block. Never edit a server box.
    // Scan the entire footprint, including a fence extending up from the floor.
    private static List<Shape> boxes(Location at,double half,boolean wade) {
        World w=at.getWorld();
        double x=at.getX(),z=at.getZ();
        List<Shape> shapes=new ArrayList<>(8);
        for(int i=Location.locToBlock(x-half);i<=Location.locToBlock(x+half);i++)
            for(int k=Location.locToBlock(z-half);k<=Location.locToBlock(z+half);k++) {
                if(!w.isChunkLoaded(i>>4,k>>4)) return null;
                for(int j=at.getBlockY()-1;j<=at.getBlockY()+2;j++) {
                    var cell=CollisionPlane.sample(w,i,j,k);
                    if (cell.air) continue;
                    Block block=cell.block;
                    Material m=cell.type;
                    if(j==at.getBlockY()-1 && m==Material.WATER && deck(block)>0)continue;
                    if(j<=at.getBlockY()+1 && m.name().endsWith("_LEAVES") && !cell.footing())return null;
                    if (j<=at.getBlockY()+1 && (cell.liquid && !(wade && m==Material.WATER && j<=at.getBlockY()) || irregular(m) && cell.waterBlock() ||
                            (cell.danger && m!=Material.POINTED_DRIPSTONE))) return null;
                    for(BoundingBox raw:cell.boxes) {
                        BoundingBox b=raw.clone().shift(i,j,k);
                        if(b.getMaxX()<=x-half || b.getMinX()>=x+half ||
                                b.getMaxZ()<=z-half || b.getMinZ()>=z+half) continue;
                        boolean floor=support(m,raw);
                        shapes.add(new Shape(b,floor,!floor && LowStep.low(block,raw)));
                    }
                }
            }
        return shapes;
    }

    private static boolean bears(List<Shape> shapes,double x,double y,double z) {
        for(Shape s:shapes) {
            BoundingBox b=s.box;
            if(s.floor && Math.abs(b.getMaxY()-y)<EPS && b.getMinX()<=x+EPS && b.getMaxX()>=x-EPS
                    && b.getMinZ()<=z+EPS && b.getMaxZ()>=z-EPS) return true;
        }
        return false;
    }

    // Adjacent honey blocks leave a 1/8-wide seam, and a dry full
    // block meets honey across a 1/16 seam. Check the four real foot
    // samples, both neighbouring blocks and the exact two top heights.
    private static boolean honeySeam(List<Shape> shapes,Location at,double y,double r){
        double x=at.getX(),z=at.getZ();
        if(r*.57<=.0625 || Math.abs(x-Math.rint(x))>.06251 && Math.abs(z-Math.rint(z))>.06251)return false;
        int level=Location.locToBlock(y-EPS);
        double highest=Double.NEGATIVE_INFINITY;
        boolean honey=false;
        for(int i=-1;i<=1;i+=2)for(int j=-1;j<=1;j+=2){
            double u=x+i*r*.57,v=z+j*r*.57;
            int a=Location.locToBlock(u),b=Location.locToBlock(v);
            if(!at.getWorld().isChunkLoaded(a>>4,b>>4))return false;
            Block floor=at.getWorld().getBlockAt(a,level,b);
            boolean sticky=floor.getType()==Material.HONEY_BLOCK;
            if(!sticky && (!footing(floor) || Landing.danger(floor.getType())))return false;
            double top=level+(sticky?.9375:1);
            if(!bears(shapes,u,top,v))return false;
            honey|=sticky;
            highest=Math.max(top,highest);
        }
        return honey && Math.abs(y-highest)<EPS;
    }

    // Pathfinding identifies a path node by its open cell. The animal
    // still stands at the physical height reported by surface().
    static Location node(Companion c,Location at){
        if(Math.abs(at.getY()-at.getBlockY()-.9375)>.002 || !loaded(at) ||
                at.getBlock().getType()!=Material.HONEY_BLOCK || surface(c,at,.002,.002)==null)return at;
        var node=at.clone();
        node.setY(at.getBlockY()+1);
        return node;
    }

    /** Nearest physically supported standing height. Never stand on a dripstone tip,
     * vertical trapdoor edge or an open hatch over a hole. */
    static Location surface(Companion c, Location at, double up, double down) {
        return surface(c,at,up,down,false);
    }

    // When a leading paw touches the next slab, its top raises the body
    // before the centre crosses the edge. Require real ground underneath.
    private static boolean supportedBelow(List<Shape> shapes,double x,double y,double z,double rise) {
        for(Shape s:shapes) {
            double top=s.box.getMaxY();
            if(s.floor && top<y-EPS && y-top<=rise+EPS && bears(shapes,x,top,z))return true;
        }
        return false;
    }

    private static Location surface(Companion c,Location at,double up,double down,boolean transit) {
        return surface(c,at,up,down,transit,false);
    }

    // Only the horizontal walk may brush a low, upright point. Require
    // real footing underneath. Ordinary pads and dismounts exclude tips.
    static Location surface(Companion c,Location at,double up,double down,boolean transit,boolean crossing) {
        return surface(c,at,up,down,transit,crossing,false);
    }

    // Jump endpoints may be close to magma. Keep a full body margin, and the normal
    // wider exclusion zone for fire, lava, missiles and blast hazards.
    static Location jumpPad(Companion c,Location at,double up,double down) {
        return surface(c,at,up,down,false,false,true);
    }

    private static Location surface(Companion c,Location at,double up,double down,boolean transit,boolean crossing,boolean jumping) {
        if(!loaded(at) || !at.getWorld().getWorldBorder().isInside(at)) return null;
        BoundingBox wolf=c.wolf.getBoundingBox();
        double half=Math.max(wolf.getWidthX(),wolf.getWidthZ())*.5-EPS;
        double height=wolf.getHeight();
        if(half<.04 || height<=0 || height>1.5) return null;
        List<Shape> shapes=boxes(at,half,c.wades());
        if(shapes==null) return null;
        double x=at.getX(),z=at.getZ(),best=Double.NaN;
        outer: for (Shape standing:shapes) {
            double y=standing.box.getMaxY();
            if(!(standing.floor || crossing && standing.shortPart) || y>at.getY()+up+EPS || y<at.getY()-down-EPS ||
                    y<=best) continue;
            boolean level=bears(shapes,x,y,z);
            boolean base=transit && supportedBelow(shapes,x,y,z,crossing?LowStep.RISE:.60);
            if(!level && !base && standing.floor && honeySeam(shapes,at,y,half))base=true;
            if(!level && !base || standing.shortPart && (!base || y<at.getY()-EPS)) continue;
            for(Shape s:shapes)
                if(s.box.getMaxY()>y+EPS && s.box.getMinY()<y+height-EPS) continue outer;
            int feet=0;
            for(int i=-1;i<=1;i+=2) for(int j=-1;j<=1;j+=2)
                if(bears(shapes,x+half*.57*i,y,z+half*.57*j)) feet++;
            if(feet>=2 || base) best=y;
        }
        if(!Double.isFinite(best)) return null;
        Location landing=at.clone();
        landing.setY(best);
        if (c.wolf.collidesAt(landing) || (jumping ? c.hazardAt(landing,.09)
                || Heat.touches(landing,half+.35) : hazard(c,landing))) return null;
        return landing;
    }

    static boolean hazard(Companion c,Location at) {
        if(!c.hazardAt(at))return false;
        // Companion.hazardAt flags the entire cell of a point. Only disambiguate
        // that one case, and only after its real shape and footing passed.
        if(at.getBlock().getType()!=Material.POINTED_DRIPSTONE) return true;
        if(Footing.heat(at.getWorld(),at.getX(),at.getY(),at.getZ(),c.wolf.getWidth()*.5+.35))return true;
        var zones=c.app.hazards.scan(at);
        var body=Hazards.body(at);
        return Hazards.threat(zones,body)!=null || Hazards.explosiveThreat(zones,body)!=null;
    }

    // Knockback or a changed support may leave the wolf *already* perched
    // on a tip. Allow one controlled step down to real ground. The tip
    // never becomes a legal target, a shortcut, or a teleport platform.
    static BoundingBox perch(Companion c,Location from){
        return contact(c,from,false);
    }

    // The upper face under the paws may be narrower than a full block
    // even if it can bear weight. Inspect this face only for leaving it.
    static BoundingBox contact(Companion c,Location from,boolean partial){
        if(!loaded(from) || !c.wolf.isOnGround())return null;
        double half=c.wolf.getWidth()*.5-EPS;
        List<Shape> local=boxes(from,half,c.wades());
        if(local==null)return null;
        for(Shape s:local){
            var b=s.box;
            if((!s.floor || partial && (b.getWidthX()<.999 || b.getWidthZ()<.999)) &&
                    Math.abs(b.getMaxY()-from.getY())<.002 &&
                    b.getWidthX()<=1 && b.getWidthZ()<=1)return b;
        }
        return null;
    }

    // Collision shapes can split a single top into several disjoint
    // boxes. Sweep the actual pieces of the starting block, never the
    // bounding rectangle over the gaps or a different neighbouring post.
    private static boolean sameTop(Location a,double half,BoundingBox perch) {
        int x=Location.locToBlock(perch.getCenterX()),y=Location.locToBlock(perch.getMinY());
        int z=Location.locToBlock(perch.getCenterZ());
        if(!a.getWorld().isChunkLoaded(x>>4,z>>4))return false;
        for(var box:CollisionPlane.sample(a.getWorld(),x,y,z).boxes)
            if(Math.abs(y+box.getMaxY()-a.getY())<.002 &&
                    a.getX()+half>x+box.getMinX() && a.getX()-half<x+box.getMaxX() &&
                    a.getZ()+half>z+box.getMinZ() && a.getZ()-half<z+box.getMaxZ())return true;
        return false;
    }

    static Location dismount(Companion c,Location from,Location to,BoundingBox perch){
        if(perch==null || from.getWorld()!=to.getWorld() || !loaded(to) ||
                from.distanceSquared(to)>2.57 || !Footing.clear(from,to))return null;
        double half=c.wolf.getWidth()*.5-EPS,height=c.wolf.getHeight();
        Location end=surface(c,to,.01,1.01);
        // boxes() starts one cell below the sample. On a whole-block
        // drop the landing floor is two cells below the lip.
        if(end==null && from.getY()==from.getBlockY() && to.getY()==from.getY() &&
                perch.getMaxY()==from.getY())
            end=surface(c,to.clone().subtract(0,1,0),.01,.01);
        if(end==null || end.getY()>from.getY()+EPS || Landing.touchesSculk(end) ||
                !c.motion.safeCombatPath(from,end))return null;
        double dx=end.getX()-from.getX(),dz=end.getZ()-from.getZ();
        int count=Math.max(1,(int)Math.ceil(Math.hypot(dx,dz)/.11));
        Location prev=from;
        boolean off=false;
        for(int i=1;i<=count;i++){
            Location a=from.clone().add(dx*i/count,0,dz*i/count);
            boolean top=a.getX()+half>perch.getMinX() && a.getX()-half<perch.getMaxX() &&
                    a.getZ()+half>perch.getMinZ() && a.getZ()-half<perch.getMaxZ();
            if(!top && !off)top=sameTop(a,half,perch);
            if(top){
                if(off || i==count || !loaded(a) || !a.getWorld().getWorldBorder().isInside(a) ||
                        boxes(a,half,c.wades())==null || c.wolf.collidesAt(a) || hazard(c,a))return null;
            }else{
                if(!off && c.wolf.collidesAt(a))return null;
                off=true;
                a.setY(end.getY());
                a=surface(c,a,.02,.02);
                if(a==null || Landing.touchesSculk(a))return null;
            }
            if(!c.motion.safePath(prev,a) || clips(prev,a,half+EPS,height))return null;
            prev=a;
        }
        return off?end:null;
    }

    // Fan sampling alone misses the strip between two offset collision
    // boxes. At the four edges of the current support, subtract the actual
    // occupied intervals. Check the entire step before using a free strip.
    static Location seam(Companion c,Location from,Location end,BoundingBox top){
        double r=c.wolf.getWidth()*.5;
        var local=boxes(from,1.58+r,c.wades());
        if(local==null || local.size()>90)return null;
        Location best=null;
        double cost=Double.MAX_VALUE;
        for(int face=0;face<4;face++){
            boolean alongX=face<2;
            double line=switch(face){
                case 0 -> top.getMinZ()-r-.055;
                case 1 -> top.getMaxZ()+r+.055;
                case 2 -> top.getMinX()-r-.055;
                default -> top.getMaxX()+r+.055;
            };
            double x=alongX?from.getX():from.getZ();
            double left=x-1.18,right=x+1.18;
            List<double[]> spans=new ArrayList<>();
            for(Shape s:local){
                var b=s.box;
                if(b.getMaxY()<=Math.floor(from.getY()-.001)+EPS || b.getMinY()>=from.getY()+c.wolf.getHeight())continue;
                if(line+r<=(alongX?b.getMinZ():b.getMinX()) || line-r>=(alongX?b.getMaxZ():b.getMaxX()))continue;
                spans.add(new double[]{(alongX?b.getMinX():b.getMinZ())-r,(alongX?b.getMaxX():b.getMaxZ())+r});
            }
            spans.add(new double[]{right,right});
            spans.sort(java.util.Comparator.comparingDouble(s->s[0]));
            for(double[] span:spans){
                double width=span[0]-left;
                if(width>.015){
                    double offset=left+width*.5;
                    Location point=new Location(from.getWorld(),alongX?offset:line,from.getY(),alongX?line:offset);
                    double d=point.distanceSquared(from);
                    if(d>.09 && d<=2.56){
                        double score=point.distance(end)+Math.sqrt(d)*.2-Math.min(.25,width);
                        if(score<cost){
                            Location goal=dismount(c,from,point,top);
                            if(goal!=null && Bypass.within(c,goal)){best=goal;cost=score;}
                        }
                    }
                }
                left=Math.max(left,span[1]);
                if(left>=right)break;
            }
        }
        return best;
    }

    // Paper leaves have no block-attachment support, even though the wolf
    // stands on a solid cube. Keep this distinction local to walking.
    private static boolean leafCube(Block b) {
        if(b.isLiquid() || b.isPassable())return false;
        var parts=b.getCollisionShape().getBoundingBoxes();
        if(parts.size()!=1)return false;
        var box=parts.iterator().next();
        return box.getMinX()==0 && box.getMinY()==0 && box.getMinZ()==0 &&
                box.getMaxX()==1 && box.getMaxY()==1 && box.getMaxZ()==1;
    }

    static boolean footing(Block floor) {
        var data=floor.getBlockData();
        return data instanceof Leaves ? leafCube(floor) :
                !ShoreApproach.waterBlock(floor) && data.isFaceSturdy(BlockFace.UP,BlockSupport.FULL);
    }

    static boolean leafPad(Companion c,Location at) {
        if(!loaded(at))return false;
        Block feet=at.getBlock(),floor=feet.getRelative(BlockFace.DOWN);
        if(!(floor.getBlockData() instanceof Leaves) || !leafCube(floor) ||
                !Landing.safeStep(at) || ShoreApproach.water(at) ||
                !Landing.walkableFeet(feet.getType(),feet.isPassable(),feet.isLiquid()))return false;
        Block head=feet.getRelative(BlockFace.UP);
        return head.isPassable() && !head.isLiquid() && !ShoreApproach.waterBlock(head) && surface(c,at,0,0)!=null;
    }

    static Location pad(Companion c,Location at) {
        if(!loaded(at)) return null;
        if(special(at)) return surface(c,at,.60,.56);
        if(Pack.safe(c,at))return c.wolf.collidesAt(at) ? null : at;
        return leafPad(c,at) ? at : null;
    }

    static boolean step(Location to, Companion c) {
        if(!loaded(to)) return false;
        if (!special(to)) return Landing.safeStep(to);
        return surface(c,to,.60,.56)!=null;
    }

    // Paper nodes can be a whole number of blocks above a slab. Use real surfaces
    // for short horizontal passages and let Paper own jumps and liquid transitions.
    static boolean edge(Location from,Location to,Companion c) {
        if(!loaded(from) || !loaded(to) || !Footing.clear(from,to)) return false;
        if(Math.abs(from.getY()-to.getY())>.62 || c.wolf.isInWater())return true;
        if (from.getBlock().isLiquid() || to.getBlock().isLiquid()) return true;
        double dx=to.getX()-from.getX(),dz=to.getZ()-from.getZ();
        double len=Math.hypot(dx,dz);
        boolean check=special(from)||special(to);
        if(!check && len<=4)check=shoulders(from,to,c.wolf.getWidth()*.5,true);
        if(!check && len>4) {
            // Ordinary nodes can span an intervening pane or clip a diagonal
            // corner. The centre of each endpoint alone does not cover these.
            int count=(int)Math.ceil(len/.67);
            double r=c.wolf.getWidth()*.5;
            for(int k=1;k<count && !check;k++){
                double x=from.getX()+dx*k/count,z=from.getZ()+dz*k/count;
                Location p=new Location(from.getWorld(),x,from.getY(),z);
                check=special(p);
                if(!check && dx!=0 && dz!=0) {
                    double ox=r*dz/len,oz=-r*dx/len;
                    check=special(p.add(ox,0,oz)) || special(p.subtract(2*ox,0,2*oz));
                }
            }
        }
        if(!check) return true;
        if(len<=3.1)return walk(c,from,to,false)!=null;
        Location prev=from;
        int legs=(int)Math.ceil(len/2.5);
        for(int i=1;i<=legs;i++) {
            Location a=from.clone().add(dx*i/legs,(to.getY()-from.getY())*i/legs,dz*i/legs);
            prev=walk(c,prev,a,false);
            if(prev==null)return false;
        }
        return true;
    }

    /** Sweep the body in small overlapping increments. A new shape, fluid, hazard,
     * drop or collision invalidates the step even while following a cached target. */
    static Location walk(Companion c,Location from,Location to,boolean cautious) {
        return walk(c,from,to,cautious,false);
    }

    static Location across(Companion c,Location from,Location to) {
        if(!c.motion.safeCombatPath(from,to) || !Bypass.within(c,to))return null;
        return walk(c,from,to,true,true);
    }

    private static Location walk(Companion c,Location from,Location to,boolean cautious,boolean crossing) {
        if (from.getWorld()!=to.getWorld() || !loaded(from) || !loaded(to)) return null;
        double dx=to.getX()-from.getX(), dz=to.getZ()-from.getZ();
        double length=Math.hypot(dx,dz);
        if (length>3.1 || !Footing.clear(from,to)) return null;
        int count=Math.max(1,(int)Math.ceil(length/.17));
        Location prev=from;
        boolean sneak=cautious && c.ownerSneaking();
        for(int i=1;i<=count;i++) {
            Location next=new Location(from.getWorld(),from.getX()+dx*i/count,prev.getY(),from.getZ()+dz*i/count);
            double step=crossing?LowStep.RISE:.60;
            Location stand=surface(c,next,step,step,crossing || i<count,crossing);
            if(stand==null || !c.motion.safePath(prev,stand) || clips(prev,stand,c.wolf.getWidth()*.5,c.wolf.getHeight()) ||
                    sneak && Landing.touchesSculk(stand) && !Landing.touchesSculk(prev)) return null;
            if (stand.getY()>prev.getY()+EPS) {
                Location lift=prev.clone();
                lift.setY(stand.getY());
                if(c.wolf.collidesAt(lift) || crossing && LowStep.shortRise(stand.getY()-prev.getY()) &&
                        !LowStep.overhead(c,prev,stand,stand.getY()))return null;
            }
            prev=stand;
        }
        return Math.abs(prev.getY()-to.getY())<=(crossing?LowStep.RISE:.61) ? prev : null;
    }
}
