package probe;

import static probe.TrailChecks.*;
import java.io.PrintWriter;
import java.nio.file.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.entity.Wolf;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.util.Vector;

/** Travel with a real player entity. No velocity, path, jump, target or
 * teleport instructions are issued to a wolf by this fixture. */
final class FollowCheck implements TrailChecks.Scenario {
    static final String[] SHORE={"near","shallow","deep","below","slab","step","notch","overhang",
            "right","current","moving","crowd","pool","island","stairs","fence"};
    static final String[] RIDGE={"flat","corner","switch","reverse","ledge","zigzag","rise","drop",
            "brake","posts","bend","run","slabs","brush","close","dogleg"};
    static final String[] BANKS={"lip","high","lateral","crowded","rim","shelves","under","low",
            "mouth","alcove","quay","jetty","posts","eddy","against","skew"};
    static final String[] RAVINE={"stairs","plunge","brink","inside","snake","crescent","diagonal","carpet",
            "turnstep","jump","dropbend","stepgap","trench","slivers","wet","slick"};
    static final String[] RIMS={"open","thin","rimice","packturn","springturn","displaced","spring","lower",
            "liprail","drip","turnback","panic","flood","ramps","beam","wire"};
    static final String[] CLIMB={"climb","stacked","back","crest","switchback","winding","edge","landings","icy","glacier","rough","cut","pinch","fence","arch","saddle"};
    static final String[] PERCH={"waittoe","waitthin","waitbroad","waitin","movetoe","movethin","movebroad","movein","turntoe","turnthin","turnbroad","turnin","padtoe","padthin","padbroad","padin"};
    static final String[] SHELF={"onegrip","oneslide","onelean","onein","twogrip","twoslide","twolean","twoin",
        "threegrip","threeslide","threelean","threein","fourgrip","fourslide","fourlean","fourin"};
    static final String[] SKID={"twolight","twoslow","twofast","twowide","threelight","threeslow","threefast","threewide","fourlight","fourslow","fourfast","fourwide","fivelight","fiveslow","fivefast","fivewide"};
    static final String[] CRESTS={"lipinclose","lipinmid","lipinopen","lipinfile","lipoutclose","lipoutmid","lipoutopen","lipoutfile","deepinclose","deepinmid","deepinopen","deepinfile","deepoutclose","deepoutmid","deepoutopen","deepoutfile"};
    static final String[] FORDS={"beach","gate","slab","wetgate","archway","hill","jettywalk","risebridge","icewalk","hook","ridgehook","rush"};
    static final String[] COVES={"shoaleastnorth","shoaleastsouth","shoalwestnorth","shoalwestsouth","shoalnortheast","shoalnorthwest","shoalsoutheast","shoalsouthwest",
        "pooleastnorth","pooleastsouth","poolwestnorth","poolwestsouth","poolnortheast","poolnorthwest","poolsoutheast","poolsouthwest"};
    private static final int LANES=4, SPAN=260;
    private final TrailChecks lab;
    private final World w;
    private final String[] list;
    private final boolean wet;
    private final List<Course> rooms=new ArrayList<>();
    private final Map<UUID,Dog> known=new HashMap<>();
    private final PrintWriter trace;
    private PrintWriter routes;
    private PrintWriter effort;
    private final IdentityHashMap<Object,Observation> open = new IdentityHashMap<>();
    private int serial;

    // Jobs can have many readers. Sample each once per server tick. Do
    // not retain references to chunk snapshots after a job has left Atlas.
    private static final class Observation {
        int number, first, held, abandoned = -1;
        boolean active, unfinished;
    }

    private void workload(int t, boolean done) throws Exception {
        Object atlas=field(app(),"atlas");
        var running=(Collection<?>)field(atlas,"running");
        var waiting=(Collection<?>)field(atlas,"waiting");
        for(var jobs:List.of(waiting,running)) for(Object job:jobs) {
            if(!open.containsKey(job)){
                Observation r=new Observation();
                r.number=++serial;
                r.first=t;
                open.put(job,r);
            }
        }
        for(var it=open.entrySet().iterator();it.hasNext();) {
            var entry=it.next();
            Object job=entry.getKey();
            Observation r=entry.getValue();
            int readers=(int)field(job,"readers");
            r.held=Math.max(r.held,readers);
            boolean dropped=(boolean)field(job,"dropped");
            boolean failed=(boolean)field(job,"failed");
            Object found=field(job,"found");
            boolean active=running.contains(job);
            if(dropped && r.abandoned<0){
                r.abandoned=t;
                r.active=active;
                r.unfinished=active&&found==null&&!failed;
            }
            if(!done&&(active||waiting.contains(job)))continue;
            String state=found==null?"-":field(found,"end").toString();
            int nodes=found==null?0:(int)field(found,"expanded");
            effort.println(r.number+","+r.first+","+t+","+r.held+","+r.abandoned+","
                +(r.active?1:0)+","+(r.unfinished?1:0)+","+field(job,"rounds")+","
                +((boolean)field(field(job,"ask"),"bankRise")?1:0)+","+(failed?1:0)+","
                +state+","+nodes+","+(active||waiting.contains(job)?1:0));
            it.remove();
        }
        if(done) {
            effort.close();
            if(effort.checkError())throw new AssertionError("work log");
            lab.getLogger().info("CHECKS_PLANS "+serial);
        }
    }

    private int group,started;
    private static final class Dog {
        final Wolf wolf;
        int port,fall,wetTicks,lowest,exit,goal,again,streak,longest,over,fallHits,wetStart;
        boolean wasOut;
        Location home;
        int returned,ordered;
        int seen;
        Dog(Wolf wolf){this.wolf=wolf;lowest=999999;}
    }
    /** Rebuild a course separately without actors. The chart is a fixed
     * snapshot of collision shapes and water, not a replay of flowing fluid. */
    static final class Survey implements TrailChecks.Scenario {
        private final TrailChecks lab;
        private final String[] modes={"shore","banks","banks","cliff","cliff","ravine","ravine","rims","rims","climb","climb","perch","perch","shelf","shelf","crest","crest","skid","skid","cove"};
        private final int[] variants={0,0,2,0,2,0,2,0,4,0,4,0,4,0,4,0,4,0,4,0};
        private int batch,started;
        private FollowCheck fixture;
        Survey(TrailChecks lab){
            this.lab=lab;
            lab.table.println("mode,test,repeat,kind,x0,x1,y0,y1,z0,z1");
        }
        public boolean play(int t)throws Exception{
            if(fixture==null){
                if(batch==modes.length*4)return true;
                int k=batch/4;
                fixture=new FollowCheck(lab,modes[k]);
                for(int i=0;i<LANES;i++)fixture.rooms.add(fixture.new Course(i,(batch%4)*4+i,variants[k]));
                started=t;
            }
            if(t-started<32)return false;
            for(Course room:fixture.rooms)room.survey(modes[batch/4]);
            lab.table.flush();
            batch++;
            fixture=null;
            return false;
        }
    }

    FollowCheck(TrailChecks lab)throws Exception{this(lab,lab.mode);}
    private FollowCheck(TrailChecks lab,String mode)throws Exception{
        this.lab=lab;
        w=lab.world;
        wet=mode.equals("ford")||mode.equals("cape")||mode.equals("cove")||mode.equals("post")||mode.equals("shore")||mode.equals("banks")||mode.equals("shoal");
        list=switch(mode){
            case "rims" -> RIMS;
            case "climb" -> CLIMB;
            case "perch" -> PERCH;
            case "shelf" -> SHELF;
            case "crest" -> CRESTS;
            case "skid" -> SKID;
            case "ford" -> FORDS;
            case "cove","cape" -> COVES;
            case "banks","shoal","post" -> BANKS;
            case "ravine" -> RAVINE;
            default -> wet?SHORE:RIDGE;
        };
        if(lab.mode.equals("survey")){trace=null;return;}
        lab.table.println("test,repeat,n,slot,exit,goal,lowest,port,fall,fallHits,wetTicks,again,dry,dead,endGap,endY,wetStart,over"+(lab.mode.equals("post")?",homeX,homeY,homeZ,returned,ordered,homeGap,seated":""));
        if((lab.mode.equals("cove")||lab.mode.equals("cape"))&&Boolean.getBoolean("checks.routes")){
            routes=new PrintWriter(Files.newBufferedWriter(Path.of("check-routes.csv")));
            routes.println("test,repeat,slot,tick,sought,age,rounds,found,failures,bad,delay,waiting,running,copies");
        }
        if(Boolean.getBoolean("checks.plans")){
            effort=new PrintWriter(Files.newBufferedWriter(Path.of("check-plans.csv")));
            effort.println("job,first,finish,peakReaders,dropped,active,pending,rounds,bank,failed,answer,nodes,incomplete");
        }
        trace=new PrintWriter(Files.newBufferedWriter(Path.of("check-tracks.csv")));
        trace.println("test,repeat,slot,tick,x,y,z,dx,dy,dz,px,py,pz,wet,land,path,follow,retreat,port,fall,trek,air,planned,wetRoute"+(lab.mode.equals("post")?",sitting":""));
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void hit(EntityDamageEvent e){
        Dog d=known.get(e.getEntity().getUniqueId());
        if(d!=null&&e.getCause()==EntityDamageEvent.DamageCause.FALL&&e.getFinalDamage()>0){
            d.fall+=q(e.getFinalDamage());
            d.fallHits++;
        }
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void port(EntityTeleportEvent e){
        Dog d=known.get(e.getEntity().getUniqueId());
        if(d!=null)d.port++;
    }
    private final class Course {
        final int z,rep;
        final String name;
        final int n;
        final List<Dog> dogs=new ArrayList<>();
        final Fake p;
        final List<Location> path=new ArrayList<>();
        Location start;
        Course(int i,int index,int rep)throws Exception{
            this.z=48*i+8;
            this.rep=rep;
            name=list[index];
            n=lab.mode.equals("shoal")?(rep%2==0?6:12):list==RIMS||list==CLIMB||list==PERCH||list==SHELF||list==CRESTS||list==SKID||list==COVES||list==FORDS||lab.mode.equals("post")?new int[]{1,3,6,12}[rep%4]:name.equals("crowd")||name.equals("close")||rep%2==1?3:1;
            clear();
            if(list==RIMS)rims();
            else if(list==CLIMB)climb();
            else if(list==PERCH)perch();
            else if(list==SHELF)shelf();
            else if(list==CRESTS)crest();
            else if(list==SKID)skid();
            else if(list==FORDS)ford();
            else if(lab.mode.equals("cape"))cape();
            else if(list==COVES)cove();
            else if(list==BANKS)banks();
            else if(list==RAVINE)ravine();
            else if(wet)water();
            else cliff();
            if(lab.mode.equals("post"))path.set(0,loc(14,path.getFirst().getY(),0));
            var o=path.getFirst();
            p=trace==null?null:new Fake(new UUID(4391+group,i+1),"Hiker"+group+"_"+i,w,o.getX(),o.getY(),o.getZ());
        }
        void survey(String mode){
            String head=mode+","+name+","+rep+",";
            for(int x=-10;x<=33;x++)for(int j=-15;j<=18;j++){
                boolean water=false;
                for(int y=74;y>=(list==SKID?64:65);y--){
                    var b=w.getBlockAt(x,y,z+j);
                    if(b.isEmpty())continue;
                    if(!water&&(b.getType()==Material.WATER||
                            b.getBlockData() instanceof org.bukkit.block.data.Waterlogged log && log.isWaterlogged())){
                        lab.table.println(head+"WATER,"+q(x)+","+q(x+1)+","+q(y)+","+q(y+1)+","+q(j)+","+q(j+1));
                        water=true;
                    }
                    var boxes=b.getCollisionShape().getBoundingBoxes();
                    for(var box:boxes){
                        lab.table.println(head+b.getType().name()+","+q(x+box.getMinX())+","+q(x+box.getMaxX())
                                +","+q(y+box.getMinY())+","+q(y+box.getMaxY())+","+q(j+box.getMinZ())+","+q(j+box.getMaxZ()));
                    }
                    if(b.getType()==Material.STONE||b.getType()==Material.BLUE_ICE)break;
                }
            }
        }
        void clear(){
            // Clear only the previous course. Keep an unobstructed lower
            // floor so we can measure a real landing and real fall damage.
            for(int y=list==SKID?64:65;y<=74;y++)for(int x=-10;x<=33;x++)for(int j=-15;j<=18;j++){
                var b=w.getBlockAt(x,y,z+j);
                if(!b.isEmpty())b.setType(Material.AIR,false);
            }
            floor(w,-13,36,59,z-16,z+20,Material.STONE);
        }
        void pad(int x0,int x1,int y,int a,int b,Material type){
            floor(w,x0,x1,y,z+a,z+b,type);
        }
        Location loc(double x,double y,double side){return new Location(w,x+.5,y,z+.5+side);}
        record Move(Location feet,boolean ground){}
        final List<Move> steps=new ArrayList<>();
        // One moving owner, a real pool and the end of a river walk in a
        // single observation. No reset of the pack or the planner at landfall.
        void ford(){
            int dir=outer();
            boolean gate=Set.of("gate","slab","wetgate","jettywalk","rush","hook").contains(name);
            boolean turn=Set.of("hook","ridgehook").contains(name);
            boolean narrow=Set.of("jettywalk","hook","risebridge","icewalk","ridgehook").contains(name);
            boolean climb=Set.of("rush","risebridge","ridgehook","hill").contains(name);
            int leave=gate?3*dir:0;
            for(int y=65;y<70;y++)pad(-10,14,y,-7,7,Material.STONE);
            for(int y=66;y<70;y++)pad(-9,13,y,-6,6,Material.WATER);
            start=loc(-5,69.54,0);
            if(gate)for(int y=70;y<=72;y++){
                pad(14,14,y,-7,leave-1,Material.STONE);
                pad(14,14,y,leave+1,7,Material.STONE);
            }
            if(name.equals("slab")||name.equals("wetgate")){
                var slab=Material.STONE_SLAB.createBlockData();
                ((org.bukkit.block.data.Waterlogged)slab).setWaterlogged(name.equals("wetgate"));
                w.getBlockAt(14,69,z+leave).setBlockData(slab,false);
            }
            if(name.equals("archway")){
                pad(14,16,72,-4,4,Material.STONE);
                for(int y=70;y<72;y++)for(int side:new int[]{-2,2})pad(14,16,y,side,side,Material.STONE);
            }
            // Keep the shoreline sealed. Beyond x=17 a mistake on the
            // narrow bridge has a real lower floor and can cost health.
            int x=14,side=leave;
            for(int j=0;j<=12;j++){
                if(j>0){
                    if(turn&&j>5)side+=dir;
                    else x++;
                }
                int top=69+(climb?Math.min(3,j/3):0);
                int half=j<=3?3:narrow&&j<11?0:turn?1:3;
                if(j>0) {
                    Material floor=name.equals("icewalk")?Material.PACKED_ICE:Material.STONE;
                    if(turn && j>5)pad(x-half,x+half,top,side,side,floor);
                    else pad(x,x,top,side-half,side+half,floor);
                }
                double y=j==0&&(name.equals("slab")||name.equals("wetgate"))?69.5:top+1;
                path.add(loc(x,y,side));
            }
            // Swim at .20 blocks/tick, turn in the pool, climb on foot.
            // The pilot is scripted. Every follower uses real game physics.
            for(int j=0;j<=11;j++)path.add(0,loc(13-j,69.45,j<=2?leave:0));
            for(int j=1;j<=Math.abs(leave);j++)path.add(8+j,loc(10,69.45,j*dir));
            for(int j=0;j<7;j++)steps.add(new Move(path.getFirst(),false));
            for(int j=1;j<path.size();j++){
                Location a=path.get(j-1),b=path.get(j);
                boolean swim=a.getX()<14;
                double dy=b.getY()-a.getY();
                if(dy<0||dy>1||Math.abs(Math.hypot(b.getX()-a.getX(),b.getZ()-a.getZ())-1)>.001)
                    throw new AssertionError("pilot path "+name+" "+j);
                int duration=dy>.6?9:swim&&dy>0?7:swim?5:name.equals("rush")?3:4;
                for(int i=1;i<=duration;i++){
                    double u=i/(double)duration,y=a.getY()+dy*u;
                    if(dy>.6){
                        u=Math.max(0,(i-3)/6.);
                        y=a.getY()+new double[]{0,.42,.753,1.001,1.166,1.249,1.252,1.177,1.024,1}[i];
                    }else if(dy>0){
                        u=Math.max(0,(i-2)/(duration-2.0));
                        y=a.getY()+dy*Math.min(1,i*.5);
                    }
                    steps.add(new Move(new Location(w,a.getX()+u*(b.getX()-a.getX()),y,
                            a.getZ()+u*(b.getZ()-a.getZ())),!swim&&(dy<.6||i==duration)));
                }
            }
            if(steps.size()>185)throw new AssertionError("long walk "+name);
        }

        void climb(){
            // The two halves of the repeat set mirror the outside edge.
            int dir=rep%8<4?1:-1;
            int x=0,side=0;
            boolean turn=Set.of("switchback","winding","landings","glacier","edge","fence").contains(name);
            boolean back=Set.of("back","switchback","icy","cut").contains(name);
            boolean fast=Set.of("stacked","crest","rough","pinch","cut","saddle").contains(name);
            boolean two=Set.of("edge","glacier","rough","pinch","arch").contains(name);
            Material ground=Set.of("icy","glacier").contains(name)?Material.BLUE_ICE:Material.STONE;
            pad(-9,-1,66,-3,3,Material.STONE);
            start=loc(-4,67,0);
            for(int j=0;j<=(name.equals("crest")?15:22);j++){
                boolean corner=turn&&j>=9&&j<=15;
                if(corner)side+=dir;
                else if(j>0)x++;
                int level=fast?Math.min(6,j/3):Math.min(5,j/4);
                if(name.equals("saddle"))level=j<=12?j/3:4-(j-12)/3;
                if(name.equals("rough"))level=j<=12?j/3:4-(j-12)/2%2;
                if(name.equals("cut")&&j>16)level=5;
                int y=66+level;
                boolean wide=two&&(!name.equals("pinch")||j%3!=2)||name.equals("landings")&&j%4<=1;
                for(int h=66;h<=y;h++){
                    pad(x,x,h,side,side,h==y?ground:Material.STONE);
                    if(wide){
                        // Widen the outside only. At a turn do not build
                        // on a preceding step of the owner's route.
                        if(corner&&j<15)pad(x+1,x+1,h,side,side,ground);
                        if(!corner&&j<=8)pad(x,x,h,side-dir,side-dir,ground);
                        if(!corner&&j>15)pad(x,x,h,side+dir,side+dir,ground);
                    }
                }
                if(name.equals("fence")&&j%4==2&&!corner){
                    pad(x,x,y,side+dir,side+dir,Material.STONE);
                    pad(x,x,y+1,side+dir,side+dir,Material.OAK_FENCE);
                }
                if(name.equals("arch")&&j%3==0&&j<15){
                    pad(x,x,y+5,side-dir,side-dir,Material.STONE);
                    pad(x,x,y+5,side,side,Material.STONE);
                }
                path.add(loc(x,y+1,side));
            }
            if(back)for(int j=path.size()-2;j>=7;j--)path.add(path.get(j));
            for(int j=0;j<7;j++)steps.add(new Move(path.getFirst(),true));
            for(int j=1;j<path.size();j++){
                Location p=path.get(j-1),q=path.get(j);
                int dy=q.getBlockY()-p.getBlockY();
                if(Math.abs(dy)>1||q.getBlock().getType()!=Material.AIR
                        ||!q.clone().subtract(0,1,0).getBlock().getType().isSolid())
                    throw new AssertionError("invalid climb "+name+" "+j);
                int span=dy==0?(fast?3:4):dy>0?9:8;
                for(int t=1;t<=span;t++){
                    double u=dy>0?Math.max(0,(t-3)/6.):dy<0?Math.min(1,t/4.):t/(double)span;
                    double y=p.getY();
                    if(dy>0)y+=new double[]{0,.42,.753,1.001,1.166,1.249,1.252,1.177,1.024,1}[t];
                    if(dy<0)y-=new double[]{0,0,0,0,.078,.234,.464,.768,1}[t];
                    steps.add(new Move(new Location(w,p.getX()+u*(q.getX()-p.getX()),y,p.getZ()+u*(q.getZ()-p.getZ())),
                            dy==0||t==span||dy<0&&t<=3));
                }
            }
            if(steps.size()>280)throw new AssertionError("walk too long");
        }
        // Reproduce a crowd at a one-block rise. The first wolf has
        // 5 mm, 7 cm or 18 cm left on the side of its support, or is
        // fully on the path. Slot 1 can touch it only after it rises.
        // The final family has a catch platform two blocks lower.
        int outer(){return rep%8<4?1:-1;}
        // A crowded crest, reconstructed as a controlled start from
        // the six nearest neighbours and the trailing wolves at the
        // recorded meadow corner. No steering or separation after spawn.
        static final int[][] CREST={
            {517,0,475,-47,-78,6},{699,0,770,36,-78,171},{699,0,271,20,-78,-42},
            {193,177,412,171,-152,49},{699,24,465,0,-228,-90},{699,0,1168,0,-78,25},
            {-100,166,1770,182,83,-82},{-281,249,617,195,3,-29},{-301,-247,173,114,248,47},
            {64,249,1459,199,3,19},{-293,1,-1691,194,165,47},{-945,-751,-2473,75,3,63}
        };
        void crest(){
            int dir=outer(),width=strip();
            int side=name.startsWith("deep")?4:3;
            int left=dir>0?-7:1-width, right=dir>0?width-1:7;
            for(int x=-8;x<=17;x++){
                int y=69+(x<=0?Math.max(-2,x):x<=2?1:2);
                pad(x,x,y,left,right,Material.STONE);
                pad(x,x,69-side,dir>0?width:-9,dir>0?9:-width,Material.STONE);
            }
            for(int i=9;i<=13;i++)path.add(loc(i,72,dir*(turn()?1:-1)));
            start=loc(0,70,0);
        }
        int strip(){
            if(name.endsWith("close"))return 2;
            if(name.endsWith("open"))return 4;
            return 3;
        }
        boolean turn(){return name.contains("out");}
        boolean spaced(){return name.endsWith("file");}
        Location crestStart(int slot){
            int[] p=CREST[slot];
            if(spaced() && slot>0){
                int x=-1-(slot-1)/4;
                return loc(x,70+Math.max(-2,x),outer()*((slot-1)%4-2));
            }
            return loc(p[0]/1000.-.5,70+p[1]/1000.,outer()*(p[2]/1000.-.5));
        }
        Vector crestSpeed(int slot){
            if(spaced() && slot>0)return new Vector(.10,-.078,0);
            int[] p=CREST[slot];
            return new Vector(p[3]/1000.,p[4]/1000.,outer()*p[5]/1000.);
        }
        // The floor catches a falling paw before the last few
        // centimetres of horizontal momentum in the same tick.
        void skid(){
            int dir=outer();
            int drop=name.startsWith("two")?2:name.startsWith("three")?3:name.startsWith("four")?4:5;
            pad(-9,0,69-drop,-8,8,Material.STONE);
            pad(-9,0,69,dir>0?-4:0,dir>0?0:4,Material.STONE);
            for(int x=1;x<=16;x++)pad(x,x,69+Math.min(x,5),-7,7,Material.STONE);
            double off=name.endsWith("light")?.71:name.endsWith("slow")?.77:name.endsWith("fast")?.71:.654;
            start=loc(.104,70.435,dir*off);
            for(int x=6;x<=14;x++)path.add(loc(x,75,dir*-1));
        }
        // A wolf lands beside the next stair with some lateral momentum.
        // Match the corner in meadow s05 with two mirrored orientations.
        // The initial velocity is set only at spawn. From then on all
        // movement, collision, damage and regrouping belong to the game.
        void shelf(){
            int dir=outer();
            int drop=name.startsWith("one")?1:name.startsWith("two")?2:name.startsWith("three")?3:4;
            pad(-9,0,69-drop,-8,8,Material.STONE);
            pad(-9,0,69,dir>0?-4:0,dir>0?0:4,Material.STONE);
            for(int x=1;x<=16;x++)pad(x,x,69+Math.min(x,5),-7,7,Material.STONE);
            double off=name.endsWith("grip")?.691:name.endsWith("slide")?.622:name.endsWith("lean")?.52:.30;
            start=loc(.173,70.122,dir*off);
            for(int x=6;x<=12;x++)path.add(loc(x,75,dir*4));
        }
        void perch(){
            int dir=outer();
            int lo=dir>0?-2:0,hi=dir>0?0:2;
            pad(-7,0,69,lo,hi,Material.STONE);
            pad(1,18,70,lo,hi,Material.STONE);
            if(name.startsWith("pad"))pad(-5,5,67,dir>0?1:-6,dir>0?6:-1,Material.STONE);
            double margin=name.endsWith("toe")?.005:name.endsWith("thin")?.07:name.endsWith("broad")?.18:.61;
            start=loc(.195,70,dir*(.8-margin));
            path.add(loc(6,71,0));
            if(name.startsWith("move"))for(int x=7;x<=15;x++)path.add(loc(x,71,0));
            if(name.startsWith("turn")){
                for(int x=7;x<=10;x++)path.add(loc(x,71,0));
                for(int j=1;j<=9;j++){
                    pad(9,11,70,-dir*j,-dir*j,Material.STONE);
                    path.add(loc(10,71,-dir*j));
                }
            }
        }
        Location atLip(int slot){
            if(slot==0)return start.clone();
            if(slot==1)return loc(.755,71,outer()*.40);
            return loc(-1-(slot-2)%4,70,-outer()*((slot-2)/4));
        }
        void rims(){
            // Every course has an unbroken line of support for the player,
            // except the marked single running jump in spring and springturn.
            pad(-9,-1,69,-3,3,Material.STONE);
            start=loc(-4,70,0);
            int dir=rep%8<4?1:-1;
            boolean corner=Set.of("open","thin","rimice","packturn","springturn","displaced").contains(name);
            boolean sloped=name.equals("lower")||name.equals("drip");
            int side=0;
            for(int x=0;x<=18;x++){
                int y=69-(sloped?Math.min(3,x/5):0);
                boolean jump=(name.equals("spring")||name.equals("springturn"))&&x==17;
                Material ground=switch(name){
                    case "rimice","turnback" -> Material.BLUE_ICE;
                    case "beam" -> Material.END_ROD;
                    case "wire" -> Material.IRON_BARS;
                    default -> Material.STONE;
                };
                if(!jump)pad(x,x,y,side,side,ground);
                if(name.equals("wire")){
                    var bars=(org.bukkit.block.data.MultipleFacing)ground.createBlockData();
                    bars.setFace(BlockFace.WEST,true);bars.setFace(BlockFace.EAST,true);
                    w.getBlockAt(x,y,z).setBlockData(bars,false);
                }
                if(name.equals("beam")){
                    var rod=(org.bukkit.block.data.Directional)ground.createBlockData();
                    rod.setFacing(BlockFace.EAST);
                    w.getBlockAt(x,y,z).setBlockData(rod,false);
                }
                if(name.equals("open")||name.equals("spring")||name.equals("lower")||name.equals("liprail")){
                    for(int sign:new int[]{-1,1}){
                        var door=(org.bukkit.block.data.type.TrapDoor)Material.OAK_TRAPDOOR.createBlockData();
                        door.setFacing(sign>0?BlockFace.NORTH:BlockFace.SOUTH);door.setOpen(true);
                        w.getBlockAt(x,y,z+sign).setBlockData(door,false);
                    }
                }
                if(name.equals("thin")||name.equals("drip")){
                    for(int sign:new int[]{-1,1})pad(x,x,y-2,sign,sign,Material.END_ROD);
                }
                if(name.equals("displaced")||name.equals("liprail")){
                    for(int sign:new int[]{-1,1}){
                        var b=(org.bukkit.block.data.type.TrapDoor)Material.OAK_TRAPDOOR.createBlockData();
                        b.setFacing(sign>0?BlockFace.NORTH:BlockFace.SOUTH);b.setOpen(true);
                        w.getBlockAt(x,y-3,z+sign).setBlockData(b,false);
                    }
                }
                if(name.equals("flood")&&x>=5&&x<=12){
                    // Shallow stream across a bridge; only the centre has a bed.
                    pad(x,x,y+1,-1,1,Material.WATER);
                }
                if(name.equals("ramps")&&x>0&&x%4==3)pad(x,x,y+1,0,0,Material.STONE);
                double dy=switch(name){
                    case "beam" -> -.375;
                    case "ramps" -> x>0&&x%4==3?1:0;
                    default -> 0;
                };
                path.add(loc(x,y+1+dy+(jump?1:0),side));
            }
            if(corner){
                for(int j=1;j<=12;j++){
                    pad(18,18,69,dir*j,dir*j,Material.STONE);
                    path.add(loc(18,70,dir*j));
                }
            }
            if(name.equals("turnback")||name.equals("panic")||name.equals("packturn")){
                for(int i=path.size()-2;i>=4;i--)path.add(path.get(i));
            }
        }
        // A single shelf, one high wall and one diagonal step, mirrored
        // around both axes. The only route from water to y=72 goes via
        // (0,0) at y=70 and (1,1) at y=71. No changes after release.
        Location covePoint(double u,double y,double v){
            String side=name.substring(name.startsWith("pool")?4:5);
            boolean acrossX=side.startsWith("east")||side.startsWith("west");
            return loc((side.contains("east")?1:-1)*(acrossX?u:v),y,
                       (side.contains("south")?1:-1)*(acrossX?v:u));
        }
        Location coveStart(int i,double variance){
            return covePoint(1.35+(i%3-1)*.91,69.54,-2.05-.91*(i/3)+variance);
        }
        void cove(){
            int floor=name.startsWith("pool")?65:68;
            for(int u=-10;u<=10;u++)for(int v=-10;v<=10;v++){
                Location at=covePoint(u,floor,v);
                boolean water=u>=0&&u<=5&&v>=-7&&(v<0||v==0&&u>0||v==1&&u>1);
                int last=water||u==0&&v==0?69:u==1&&v==1?70:71;
                for(int y=floor;y<=last;y++)w.getBlockAt(at.getBlockX(),y,at.getBlockZ())
                    .setType(water&&y>floor?Material.WATER:Material.STONE,false);
            }
            start=coveStart(0,0);
            path.add(covePoint(-7,72,0));
        }
        // A deeper projecting corner. A wolf on the first square is
        // inside the ordinary distance limit but four blocks below.
        // Water lies at (1,0) and (2,0), the first stair at (2,1).
        void cape(){
            int floor=name.startsWith("pool")?65:68;
            for(int u=-10;u<=10;u++)for(int v=-10;v<=10;v++){
                Location at=covePoint(u,floor,v);
                boolean water=u>=0&&u<=5&&v>=-7&&(v<0||v==0&&u>0||v==1&&u>2);
                int last=water||u==0&&v==0?69:v==1&&u>=0&&u<=2?72-u:73;
                for(int y=floor;y<=last;y++)w.getBlockAt(at.getBlockX(),y,at.getBlockZ())
                    .setType(water&&y>floor?Material.WATER:Material.STONE,false);
            }
            start=coveStart(0,0);
            if(rep%8>=4)for(int i=2;i>=-1;i--)path.add(covePoint(i,73-i,1));
            path.add(covePoint(-2,74,1));
        }
        void banks(){
            boolean ebb=name.equals("eddy")||name.equals("against")||name.equals("skew");
            int bottom=ebb?68:65;
            pad(-10,25,bottom,-9,10,Material.STONE);
            for(int y=bottom+1;y<=69;y++){
                pad(-10,-9,y,-9,10,Material.STONE);
                pad(-8,18,y,-9,-7,Material.STONE);
                pad(-8,18,y,7,10,Material.STONE);
                pad(1,20,y,-6,6,Material.STONE);
                if(!ebb)pad(-8,0,y,-6,6,Material.WATER);
            }
            double x=2,level=70;
            int dir=rep%4>=2?-1:1;
            start=loc(-1,ebb?69.04:69.54,0);
            switch(name){
                case "lip","high","lateral","crowded" -> {
                    pad(1,20,70,-6,6,Material.STONE);
                    if(name.equals("lateral")||name.equals("crowded")){
                        // A two-block-wide, level ramp beside the vertical face.
                        pad(1,3,70,dir>0?3:-4,dir>0?4:-3,Material.AIR);
                    }
                    if(name.equals("lip"))start=loc(0,69.54,0);
                    if(name.equals("high"))x=4;
                    if(name.equals("crowded"))x=1;
                    level=71;
                }
                case "rim","shelves","under","low" -> {
                    pad(1,1,70,-6,6,Material.STONE_SLAB);
                    if(name.equals("shelves")){
                        for(int j=-6;j<=6;j++){
                            var slab=(org.bukkit.block.data.type.Slab)Material.STONE_SLAB.createBlockData();
                            slab.setWaterlogged(true);
                            w.getBlockAt(0,69,z+j).setBlockData(slab,false);
                        }
                    }
                    if(name.equals("under"))pad(-2,1,71,-6,3,Material.STONE);
                    if(name.equals("low"))pad(0,1,71,-2,6,Material.STONE);
                }
                case "mouth","alcove","quay","jetty","posts" -> {
                    int lo=dir>0?-6:-3,hi=dir>0?3:6;
                    Material wall=name.equals("posts")?Material.OAK_FENCE:Material.STONE;
                    pad(1,1,70,lo,hi,wall);
                    if(wall==Material.STONE)pad(1,1,71,lo,hi,wall);
                    if(name.equals("quay"))pad(0,1,70,lo,hi,wall);
                    if(name.equals("alcove")){
                        for(int y=69;y<=71;y++){
                            pad(-2,0,y,2,2,wall);pad(-2,0,y,-2,-2,wall);
                        }
                    }
                    if(name.equals("jetty")){
                        start=loc(-1,67.6,0);
                        pad(-2,0,70,-3,3,Material.STONE);
                    }
                }
                case "eddy","against","skew" -> {
                    boolean side=name.equals("skew");
                    if(side){
                        for(int i=-8;i<=0;i++)w.getBlockAt(i,69,z-3).setType(Material.WATER,true);
                    }else for(int j=-6;j<=6;j++)w.getBlockAt(0,69,z+j).setType(Material.WATER,true);
                    if(name.equals("eddy"))pad(1,1,70,-1,2,Material.OAK_FENCE);
                    if(name.equals("against"))x=1;
                    if(side)start=loc(0,69.06,-1);
                }
            }
            path.add(loc(x,level,0));
        }
        void ravine(){
            pad(-8,-1,69,-2,2,Material.STONE);
            start=loc(-4,70,0);
            int dir=rep%4>=2?-1:1;
            int x=0,side=0;
            double off=name.equals("brink")?.39:name.equals("inside")?-.37:0;
            for(int i=0;i<=26;i++){
                if(i>0){
                    boolean turn=switch(name){
                        case "stairs","plunge","brink","inside" -> i>8&&i<=15;
                        case "snake","crescent" -> i%4==2||i%4==3;
                        case "diagonal","carpet" -> i%2==1;
                        case "turnstep","jump","dropbend","stepgap" -> i>10&&i<=17;
                        default -> false;
                    };
                    if(turn)side+=dir;
                    else x++;
                }
                int y=69;
                boolean absent=false;
                Material mat=Material.STONE;
                switch(name){
                    case "stairs" -> y+=Math.min(3,i/4);
                    case "plunge" -> y-=Math.min(3,i/4);
                    case "dropbend" -> y-=i>=10?3:0;
                    case "turnstep" -> y+=i>=10?1:0;
                    case "jump","stepgap" -> {
                        absent=i==9||i==18;
                        if(name.equals("stepgap")&&i>=10&&i<=17)y++;
                    }
                    case "trench" -> absent=i==6||i==7||i==15||i==16;
                    case "slivers" -> mat=i>3&&i<17?Material.STONE_SLAB:mat;
                    case "crescent" -> {if(i%5==4)y++;}
                    case "wet" -> {
                        if(i>=6&&i<=12){
                            pad(x,x,69,0,0,Material.WATER);
                            y--;
                        }
                    }
                    case "slick" -> {mat=Material.BLUE_ICE;}
                }
                if(!absent)pad(x,x,y,side,side,mat);
                if(name.equals("carpet"))pad(x,x,y+1,side,side,Material.WHITE_CARPET);
                double height=y+1+(mat==Material.STONE_SLAB?-.5:name.equals("carpet")?.0625:0);
                if(absent)height+=.9;
                path.add(loc(x,height,side+off*dir));
            }
        }
        void water(){
            boolean pool=name.equals("pool");
            boolean shallow=name.equals("shallow")||name.equals("current");
            int bottom=shallow?68:65;
            pad(-10,25,bottom,-9,10,Material.STONE);
            for(int y=bottom+1;y<=69;y++){
                pad(-10,-9,y,-9,10,Material.STONE);
                pad(-8,18,y,-9,-7,Material.STONE);
                pad(-8,18,y,7,10,Material.STONE);
                pad(pool?12:1,20,y,-6,6,Material.STONE);
                if(!name.equals("current")||y!=69)pad(-8,pool?11:0,y,-6,6,Material.WATER);
            }
            double x=6,level=70;
            start=loc(-2,69.52,0);
            switch(name){
                case "near" -> {x=2;start=loc(0,69.52,0);}
                case "shallow" -> {x=3;start=loc(-1,69.08,0);}
                case "below" -> {x=2;start=loc(-1,66.08,0);}
                case "slab" -> pad(1,1,70,-6,6,Material.STONE_SLAB);
                case "step" -> {pad(1,20,70,-6,6,Material.STONE);level=71;}
                case "notch" -> {for(int y=70;y<=71;y++)pad(1,2,y,-6,2,Material.STONE);}
                case "right" -> {for(int y=70;y<=71;y++)pad(1,2,y,-3,6,Material.STONE);}
                case "overhang" -> {
                    pad(0,2,70,-2,2,Material.STONE);
                    pad(1,2,71,-2,2,Material.STONE);
                }
                case "current" -> {
                    for(int side=-6;side<=6;side++)w.getBlockAt(0,69,z+side).setType(Material.WATER,true);
                    start=loc(-3,69.05,0);
                }
                case "moving","crowd" -> x=3;
                case "pool" -> {x=6;level=69.52;}
                case "island" -> {x=3;for(int y=66;y<=69;y++)pad(1,1,y,-6,6,Material.WATER);}
                case "stairs" -> {
                    for(int side=-6;side<=6;side++){
                        Stairs b=(Stairs)Material.STONE_STAIRS.createBlockData();
                        b.setFacing(BlockFace.EAST);
                        w.getBlockAt(1,70,z+side).setBlockData(b,false);
                    }
                    pad(2,20,70,-6,6,Material.STONE);level=71;
                }
                case "fence" -> pad(1,1,70,-3,3,Material.OAK_FENCE);
            }
            if(name.equals("moving")||name.equals("crowd"))for(int i=0;i<=10;i++)path.add(loc(x+i,level,0));
            else path.add(loc(x,level,0));
        }
        void cliff(){
            // Sprints stop at or turn on supported feet. Every curve is
            // walkable and none calls for an intentional leap by the wolf.
            boolean wide=name.equals("flat");
            int r=wide?5:name.equals("bend")?1:0;
            int end=name.equals("brake")?22:12;
            pad(-8,-1,69,-2,2,Material.STONE);
            start=loc(-4,70,0);
            for(int x=0;x<=end;x++){
                int dy=name.equals("rise")&&x>=6?1:name.equals("drop")&&x>=6?-1:0;
                double top=70+dy;
                if(name.equals("slabs")&&x>=6&&x<=11){
                    top=69.5;
                    pad(x,x,69,-r,r,Material.STONE_SLAB);
                }else pad(x,x,69+dy,-r,r,Material.STONE);
                path.add(loc(x,top,0));
            }
            if(name.equals("brake"))return;
            double top=path.getLast().getY();
            int dz=rep%4>=2?-1:1;
            int len=dz==1?12:9;
            for(int j=1;j<=len;j++){
                pad(end-r,end+r,(int)top-1,j*dz,j*dz,Material.STONE);
                path.add(loc(end,top,j*dz));
            }
            if(name.equals("switch")||name.equals("reverse")||name.equals("zigzag")||name.equals("dogleg")){
                int dir=name.equals("switch")||name.equals("reverse")?-1:1;
                for(int i=1;i<=10;i++){
                    pad(end+dir*i,end+dir*i,(int)top-1,dz*len,dz*len,Material.STONE);
                    path.add(loc(end+dir*i,top,dz*len));
                }
            }
            if(name.equals("posts"))for(int x=2;x<=11;x+=3){
                pad(x,x,69,-1,-1,Material.STONE);
                pad(x,x,70,-1,-1,Material.OAK_FENCE);
            }
            if(name.equals("brush"))for(int x=3;x<=10;x+=3)pad(x,x,70,0,0,Material.SHORT_GRASS);
            if(name.equals("ledge"))pad(1,11,70,-1,-1,Material.STONE);
            if(name.equals("dogleg"))for(int j=2;j<=7;j++)pad(end+1,end+1,70,dz*j,dz*j,Material.STONE);
        }
        void begin()throws Exception{
            for(int i=0;i<n;i++){
                double variation=(rep%3-1)*.095;
                Location at=start.clone().add(i==0?0:-.8,0,variation+(i==1?.83:i==2?-.83:0));
                if(list==RIMS||list==CLIMB||list==FORDS||lab.mode.equals("shoal")||lab.mode.equals("post"))
                    at=start.clone().add(-.92*(i/3),0,variation+(i%3==0?0:i%3==1?.91:-.91));
                if(list==PERCH)at=atLip(i);
                if(list==SHELF||list==SKID)at=i==0?start.clone():loc(-1-(i-1)/3,70,-outer()*((i-1)%3));
                if(list==CRESTS)at=crestStart(i);
                if(list==COVES)at=coveStart(i,variation);
                Dog dog=new Dog(lab.wolf(p.bukkit,at,false));
                if(list==CRESTS)dog.wolf.setVelocity(crestSpeed(i));
                if(list==SKID&&i==0)dog.wolf.setVelocity(new Vector(.007,-.553,
                    outer()*(name.endsWith("fast")?.128:name.endsWith("wide")?.181:.069)));
                if(list==SHELF&&i==0)dog.wolf.setVelocity(new Vector(.006,-.443,outer()*(name.endsWith("grip")?0:.069)));
                if(lab.mode.equals("post")){
                    // Start a returning guard in water with a checked
                    // post, no enemy and the owner farther inland.
                    dog.home=loc(4+i/3,path.getFirst().getY(),i%3==0?0:i%3==1?1:-1);
                    if(!dog.home.getBlock().isPassable()||!dog.home.clone().subtract(0,1,0).getBlock().getType().isSolid())
                        throw new AssertionError("invalid post "+name);
                    Object c=call(app(),"track",dog.wolf);
                    call(c,"setSitHome",dog.home);
                    if(dog.wolf.isSitting()||dog.wolf.getTarget()!=null||!dog.home.equals(field(c,"sitHome")))
                        throw new AssertionError("invalid start");
                }
                dogs.add(dog);
                known.put(dog.wolf.getUniqueId(),dog);
            }
        }
        void advance(int t)throws Exception{
            double pace=wet?.21:name.equals("run")||name.equals("brake")?.345:name.equals("reverse")?.212:.28;
            double d=Math.min(path.size()-1,Math.max(0,(t-7)*pace));
            int i=(int)Math.floor(d);
            Location a=path.get(i),b=path.get(Math.min(i+1,path.size()-1));
            double u=d-i;
            double step=b.getY()-a.getY();
            double height=a.getY()+step*u;
            if(step>.61)height+=Math.sin(u*Math.PI)*.65;
            if(list==CLIMB||list==FORDS){
                Move point=steps.get(Math.min(steps.size(),t)-1);
                Location q=point.feet();
                p.place(q.getX(),q.getY(),q.getZ(),point.ground());
                d=t>=steps.size()?path.size()-1:0;
            }else p.place(a.getX()+u*(b.getX()-a.getX()),height,a.getZ()+u*(b.getZ()-a.getZ()),!name.equals("pool")&&(step==0||u==0));
            p.bukkit.setSprinting(pace>.25&&(list!=PERCH||d<path.size()-1)
                    || list==FORDS && name.equals("rush") && p.bukkit.getX()>=14 && d<path.size()-1);
            p.tick();
            Location owner=p.bukkit.getLocation();
            for(int index=0;index<dogs.size();index++){
                Dog h=dogs.get(index);
                Wolf dog=h.wolf;
                if(dog.isDead())continue;
                if(!dog.isValid())throw new AssertionError("Lost "+name);
                if((list==FORDS || lab.mode.equals("cape")) && (!dog.isCollidable()||!dog.getCollidableExemptions().isEmpty()))throw new AssertionError("collision override");
                if(t==2)h.seen=dog.getTicksLived();
                if(t==10&&dog.getTicksLived()-h.seen!=8)
                    throw new AssertionError("Missing entity ticks "+name+" "+rep+" "+index);
                Location at=dog.getLocation();
                Vector v=dog.getVelocity();
                boolean water=dog.isInWater(),ground=dog.isOnGround();
                if(water){
                    h.wetTicks++;
                    if(t<=10)h.wetStart++;
                    if(h.wasOut)h.again++;
                    h.streak=0;
                }else if(ground){
                    h.streak++;
                    if(h.streak>=8&&h.exit==0)h.exit=t-7;
                    h.longest=Math.max(h.longest,h.streak);
                }else h.streak=0;
                h.wasOut=!water&&h.exit>0;
                if(at.getY()<65)h.over++;
                h.lowest=Math.min(h.lowest,q(at.getY()));
                if(h.home!=null){
                    if(dog.isSitting() && ground && !water && at.distanceSquared(h.home)<=.722501){
                        if(h.returned==0)h.returned=t;
                        h.ordered++;
                    }
                }
                if(d==path.size()-1 && !water && ground && at.distanceSquared(owner)<36 && h.goal==0)h.goal=t;
                Object c=state(dog);
                if(c!=null){
                    Object goal=field(c,"goal");
                    boolean following=(boolean)field(goal,"following");
                    Object rest=field(c,"rest");
                    boolean bank=field(rest,"spot")!=null && isExit(rest);
                    if(routes!=null)route(c,index,t);
                    trace.println(name+","+rep+","+index+","+t+","+q(at.getX())+","+q(at.getY())+","+q(at.getZ()-z)+","
                        +q(v.getX())+","+q(v.getY())+","+q(v.getZ())+","+q(owner.getX())+","+q(owner.getY())+","+q(owner.getZ()-z)
                        +","+(water?1:0)+","+(ground?1:0)+","+(dog.getPathfinder().hasPath()?1:0)+","+(following?1:0)+","
                        +((boolean)field(c,"retreating")?1:0)+","+h.port+","+h.fall+","
                        +call(field(c,"trek"),"status")+","+((boolean)call(field(c,"motion"),"airborne")?1:0)+","
                        +((long)field(c,"dropsUntil")>(long)field(app(),"time")?1:0)+","+(bank?1:0)+(h.home==null?"":","+(dog.isSitting()?1:0)));
                }
            }
        }
        // Read only the planner's own time, waiters and published result.
        // The worker's mutable search buffers never leave the worker.
        void route(Object c,int index,int t)throws Exception{
            Object trek=field(c,"trek"),atlas=field(app(),"atlas"),job=field(trek,"job");
            long now=(long)field(app(),"time");
            long sought=(long)field(trek,"soughtAt");
            Object found=job==null?null:field(job,"found");
            int rounds=job==null?0:(int)field(job,"rounds");
            long age=job==null?-1:now-(long)field(job,"asked");
            String result=found==null?"-":field(found,"end").toString();
            int waiting=((Collection<?>)field(atlas,"waiting")).size();
            int running=((Collection<?>)field(atlas,"running")).size();
            routes.println(name+","+rep+","+index+","+t+","+(sought==now?1:0)+","+age+","+rounds+","+result+","
                    +field(trek,"failures")+","+field(trek,"bad")+","+Math.max(0,(long)field(trek,"retry")-now)+","
                    +waiting+","+running+","+field(atlas,"copies"));
        }
        boolean isExit(Object rest)throws Exception{
            try{return (boolean)call(field(rest,"exit"),"owns",field(rest,"spot"),field(app(),"time"));}
            catch(NoSuchFieldException legacy){return false;}
        }
        void done(){
            int i=0;
            for(Dog h:dogs){
                Wolf dog=h.wolf;
                lab.table.println(name+","+rep+","+n+","+(i++)+","+h.exit+","+h.goal+","+h.lowest+","+h.port+","+h.fall+","+h.fallHits+","
                    +h.wetTicks+","+h.again+","+h.streak+","+(dog.isDead()?1:0)+","+q(dog.getLocation().distance(p.bukkit.getLocation()))
                    +","+q(dog.getY())+","+h.wetStart+","+h.over+(h.home==null?"":","+q(h.home.getX())+","+q(h.home.getY())+","
                    +q(h.home.getZ()-z)+","+h.returned+","+h.ordered+","+q(dog.getLocation().distance(h.home))+","+(dog.isSitting()?1:0)));
                known.remove(dog.getUniqueId());dog.remove();
            }
            p.leave();
        }
    }
    public boolean play(int t)throws Exception{
        if(effort!=null)workload(t,rooms.isEmpty() && LANES*group>=list.length*lab.count);
        if(rooms.isEmpty()){
            if(LANES*group>=list.length*lab.count){
                if(routes!=null){routes.close();if(routes.checkError())throw new AssertionError("routes log");}
                trace.close();
                if(trace.checkError())throw new AssertionError("log");
                return true;
            }
            for(int i=0;i<LANES;i++)rooms.add(new Course(i,(LANES*group+i)%list.length,lab.offset+LANES*group/list.length));
            started=t;
        }
        // A lane is reused for rotated terrain without block events.
        // A second pass also outwaits the maximum age of cached slabs.
        boolean warm=Boolean.getBoolean("checks.warm");
        if(warm&&group==0&&t==started)lab.getLogger().info("CHECKS_WARM 220");
        int run=t-started-(warm?220:32);
        if(run==0)for(Course c:rooms)c.begin();
        if(run>=1)for(Course c:rooms)c.advance(run);
        if(run>=(list==RIMS||list==CLIMB?345:SPAN)){
            for(Course c:rooms)c.done();
            rooms.clear();group++;
            lab.table.flush();trace.flush();
            lab.getLogger().info("courses "+LANES*group+" of "+list.length*lab.count);
        }
        return false;
    }
}
