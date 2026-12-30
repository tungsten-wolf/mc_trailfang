package probe;

import static probe.TrailChecks.*;
import java.io.PrintWriter;
import java.nio.file.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;

/** Use unmodified saved terrain. Each owner moves along a terrain-only
 * route. After spawn, no test action modifies any wolf or world block. */
final class NaturalCheck implements TrailChecks.Scenario {
    static final int[] SIZES={1,3,6,12};
    static final int SPAN=Integer.getInteger("checks.span",320);
    static final int SETTLE=Integer.getInteger("checks.settle",240);
    record Cell(int x,int y,int z,Material ground) {}
    record Region(int x,int z) {}
    record Point(double x,double y,double z,boolean land) {}
    static final class Route {
        final int id;
        final String name;
        final boolean water;
        final Cell[] dogs=new Cell[12];
        final List<Cell> feet=new ArrayList<>();
        final List<Point> points=new ArrayList<>();
        int x0=100000,z0=100000,x1=-100000,z1=-100000;
        Route(int id,String name,boolean water){this.id=id;this.name=name;this.water=water;}
        void add(int slot,Cell p){
            x0=Math.min(x0,p.x);x1=Math.max(x1,p.x);
            z0=Math.min(z0,p.z);z1=Math.max(z1,p.z);
            if(slot<0){
                if(feet.size()!=-slot-1)throw new AssertionError("order");
                feet.add(p);
            }else dogs[slot]=p;
        }
        void prepare(){
            if(feet.size()!=(water?4:20)||Arrays.stream(dogs).anyMatch(Objects::isNull))
                throw new AssertionError("incomplete route");
            Cell first=feet.getFirst();
            for(int t=0;t<7;t++)points.add(new Point(first.x+.5,first.y,first.z+.5,true));
            for(int i=1;i<feet.size();i++){
                Cell a=feet.get(i-1),b=feet.get(i);
                int dx=b.x-a.x,dz=b.z-a.z,dy=b.y-a.y;
                if(Math.abs(dx)+Math.abs(dz)!=1 || Math.abs(dy)>1)throw new AssertionError("jump");
                // Travel one block at a time. Cross a rising face only
                // after a one-block jump clears it; descend at the far edge.
                int n=dy==0?4:dy==1?9:8;
                for(int j=1;j<=n;j++){
                    double u=dy==1?Math.max(0,(j-3)/6.):dy==-1?Math.min(1,j/4.):j/(double)n;
                    double y=a.y;
                    if(dy==1)y+=new double[]{0,.42,.753,1.001,1.166,1.249,1.252,1.177,1.024,1}[j];
                    if(dy==-1)y-=new double[]{0,0,0,0,.078,.234,.464,.768,1}[j];
                    points.add(new Point(a.x+.5+dx*u,y,a.z+.5+dz*u,dy==0||j==n||dy<0&&j<=3));
                }
            }
        }
    }
    static final class Log {
        final Wolf w;
        final int slot;
        int fall,hurt,ports,seen,wet,dry,exit,goal,low=999999,again,past,firstHurt,firstFall;
        boolean lastWet;
        Location previous;
        Log(Wolf w,int i){this.w=w;this.slot=i;}
    }
    final TrailChecks lab;
    final World world;
    final List<Route> roads=new ArrayList<>();
    final List<Route> wave=new ArrayList<>();
    final Map<UUID,Log> actors=new HashMap<>();
    final Set<Region> keep=new LinkedHashSet<>();
    final List<Round> running=new ArrayList<>();
    // A swimmer can follow a stream beyond the box spanned by both
    // starts. Keep the banks on the map during a long detour.
    static final int BORDER=15;
    final PrintWriter trace,cover,steering,exits;
    int recorded;
    int first,pass,time,waitStart,loaded,ready;
    NaturalCheck(TrailChecks lab)throws Exception{
        this.lab=lab;world=lab.world;
        if(!world.canGenerateStructures()||world.getEnvironment()!=World.Environment.NORMAL)
            throw new AssertionError("Expected an ordinary Overworld");
        world.setGameRule(GameRules.RANDOM_TICK_SPEED,0);
        List<String> input=Files.readAllLines(Path.of("route.csv"));
        Map<String,Route> choices=new LinkedHashMap<>();
        for(String line:input.subList(1,input.size())){
            var row=line.split(",");
            if(Long.parseLong(row[0])!=world.getSeed())throw new AssertionError("wrong seed");
            String name=row[1]+"_"+row[2];
            Route route=choices.computeIfAbsent(name,k->new Route(choices.size(),name,row[2].equals("bank")));
            route.add(Integer.parseInt(row[6]),new Cell(Integer.parseInt(row[7]),Integer.parseInt(row[8]),Integer.parseInt(row[9]),Material.valueOf(row[10])));
        }
        roads.addAll(choices.values());
        roads.forEach(Route::prepare);
        if(roads.size()<1||roads.size()>32)throw new AssertionError("route count");
        lab.table.println("test,n,slot,goal,exit,wet,dry,again,low,port,hurt,fall,firstHurt,firstFall,dead,endGap,arrivalTick,bodyChecks");
        trace=new PrintWriter(Files.newBufferedWriter(Path.of("check-walk.csv")));
        trace.println("test,n,slot,tick,x,y,z,px,py,pz,wet,ground,port,hurt,fall,hp,drop");
        cover=new PrintWriter(Files.newBufferedWriter(Path.of("check-map.csv")));
        cover.println("test,x,y,z,ground");
        steering=new PrintWriter(Files.newBufferedWriter(Path.of("check-steering.csv")));
        if (Boolean.getBoolean("checks.exits")) {
            exits = new PrintWriter(Files.newBufferedWriter(Path.of("check-exits.csv")));
            exits.println("test,n,slot,tick,age,targetX,targetY,targetZ,active");
        } else exits = null;
        steering.println("test,n,slot,tick,jumping,follow,rest,path,ix,nx,ny,nz,tx,ty,tz,vx,vy,vz,trek,air,wait,brake,nextStep,stepX,stepY,stepZ,launchX,launchY,launchZ");
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void damage(EntityDamageEvent e){
        Log a=actors.get(e.getEntity().getUniqueId());
        if(a==null||e.getFinalDamage()<=0)return;
        if(a.hurt==0)a.firstHurt=Math.max(1,time+1);
        a.hurt+=q(e.getFinalDamage());
        if(e.getCause()==EntityDamageEvent.DamageCause.FALL){
            if(a.fall==0)a.firstFall=Math.max(1,time+1);
            a.fall+=q(e.getFinalDamage());
        }
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void moved(EntityTeleportEvent e){
        Log a=actors.get(e.getEntity().getUniqueId());
        if(a!=null)a.ports++;
    }
    void startWave(int tick){
        waitStart=tick;
        ready=0;
        for(int i=first;i<roads.size()&&wave.size()<4;i++){
            Route r=roads.get(i);
            if(wave.stream().anyMatch(p->p.x1+48>=r.x0&&r.x1+48>=p.x0&&p.z1+48>=r.z0&&r.z1+48>=p.z0))break;
            wave.add(r);
            for(int x=(r.x0-BORDER-1)>>4;x<=(r.x1+BORDER+1)>>4;x++)
                for(int z=(r.z0-BORDER-1)>>4;z<=(r.z1+BORDER+1)>>4;z++)keep.add(new Region(x,z));
        }
        for(Region r:keep)world.setChunkForceLoaded(r.x,r.z,true);
    }
    void checkGround(Route course){
        var cells=new ArrayList<>(course.feet);
        cells.addAll(Arrays.asList(course.dogs));
        for(Cell p:cells){
            var ground=world.getBlockAt(p.x,p.y-1,p.z);
            if(ground.getType()!=p.ground)throw new AssertionError("changed "+course.name+" "+p+" "+ground.getType());
            if(!world.getBlockAt(p.x,p.y,p.z).isPassable()||!world.getBlockAt(p.x,p.y+1,p.z).isPassable())
                throw new AssertionError("obstruction "+course.name+" "+p);
        }
        for(int x=course.x0-BORDER;x<=course.x1+BORDER;x++)for(int z=course.z0-BORDER;z<=course.z1+BORDER;z++){
            int y=world.getHighestBlockYAt(x,z,HeightMap.MOTION_BLOCKING_NO_LEAVES);
            cover.println(course.name+","+x+","+(y+1)+","+z+","+world.getBlockAt(x,y,z).getType());
        }
    }
    final class Round {
        final Route route;
        final int n;
        final List<Log> crew=new ArrayList<>();
        final Fake pilot;
        Round(Route r,int n)throws Exception{
            route=r;this.n=n;
            Point at=r.points.getFirst();
            pilot=new Fake(new UUID(3201391+r.id,n),"Walker"+r.id+"_"+n,world,at.x,at.y,at.z);
        }
        void begin(){
            for(int i=0;i<n;i++){
                Cell c=route.dogs[i];
                Location loc=new Location(world,c.x+.5,c.y-(route.water?.46:0),c.z+.5);
                Wolf w=lab.wolf(pilot.bukkit,loc,false);
                var a=new Log(w,i);
                crew.add(a);
                actors.put(w.getUniqueId(),a);
            }
        }
        String xyz(Location p){
            return p==null?"0,0,0":q(p.getX())+","+q(p.getY())+","+q(p.getZ());
        }
        // Extra diagnostic stream only. The independent movement verdict
        // uses positions, collisions and damage events on both builds.
        void orders(Log a,int t)throws ReflectiveOperationException{
            Wolf w=a.w;
            var nav=w.getPathfinder();
            var path=nav.hasPath()?nav.getCurrentPath():null;
            var v=w.getVelocity();
            Object c=state(w);
            if(c==null)return;
            Object goal=field(c,"goal");
            if(goal==null)return;
            long now=((Number)field(app(),"time")).longValue();
            long brake=-1;
            try{brake=now-((Number)field(goal,"braked")).longValue();}
            catch(NoSuchFieldException ignored){} // Released baseline.
            if (exits != null) {
                Object rest = field(c,"rest"), exit = field(rest,"exit");
                Location chosen = (Location)field(exit,"pad");
                long age = now - (long)field(exit,"last");
                if (chosen != null && age >= 0 && age <= 1) {
                    exits.println(route.name+","+n+","+a.slot+","+t+","+age+","+xyz(chosen)+","
                        +(chosen == field(rest,"spot") ? 1 : 0));
                    recorded++;
                }
            }
            Object trek=field(c,"trek");
            List<?> routePoints=(List<?>)field(trek,"pads");
            int j=(int)field(trek,"next");
            String leg="-,0,0,0,0,0,0";
            if(routePoints!=null && j>0 && j<routePoints.size()){
                Object a0=routePoints.get(j-1),a1=routePoints.get(j);
                leg=call(a1,"way")+","+padXYZ(a1)+","+padXYZ(a0);
            }
            steering.println(route.name+","+n+","+a.slot+","+t+","+(w.isJumping()?1:0)+","
                +((boolean)field(goal,"following")?1:0)+","+(field(field(c,"rest"),"spot")!=null?1:0)+","
                +(path!=null?1:0)+","+(path!=null?path.getNextPointIndex():-1)+","
                +xyz(path==null?null:path.getNextPoint())+","+xyz(path==null?null:path.getFinalPoint())+","
                +q(v.getX())+","+q(v.getY())+","+q(v.getZ())+","+call(field(c,"trek"),"status")+","
                +((boolean)call(field(c,"motion"),"airborne")?1:0)+","
                +(now-((Number)field(goal,"movedAt")).longValue())+","+brake+","+leg);
        }
        String padXYZ(Object pad)throws ReflectiveOperationException{
            return q((double)call(pad,"x"))+","+q((double)call(pad,"y"))+","+q((double)call(pad,"z"));
        }
        void step(int t)throws ReflectiveOperationException{
            Point p=route.points.get(Math.min(route.points.size(),t)-1);
            pilot.place(p.x,p.y,p.z,p.land);
            pilot.bukkit.setSprinting(true);
            pilot.tick();
            Location owner=pilot.bukkit.getLocation();
            if(Math.abs(owner.getY()-p.y)>.001||Math.hypot(owner.getX()-p.x,owner.getZ()-p.z)>.001)
                throw new AssertionError("owner deviation");
            for(Log a:crew){
                Wolf w=a.w;
                if(!w.isValid()&&!w.isDead())throw new AssertionError("unloaded wolf");
                Location pos=w.getLocation();
                if(!w.isDead()){
                    if(!w.isCollidable()||!w.getCollidableExemptions().isEmpty())throw new AssertionError("collision");
                    a.past++;
                    if(t>1)orders(a,t);
                    if(t==2)a.seen=w.getTicksLived();
                    if(t==10 && w.getTicksLived()-a.seen!=8)throw new AssertionError("delayed start");
                    if(a.previous!=null&&pos.distanceSquared(a.previous)>9&&a.ports==0)throw new AssertionError("discontinuity");
                    a.previous=pos;
                    if(w.isInWater()){
                        if(!a.lastWet&&a.exit!=0)a.again++;
                        a.wet++;a.dry=0;
                    }else if(w.isOnGround()){
                        if(++a.dry==8&&a.exit==0)a.exit=t-7;
                        if(a.goal==0&&t>=route.points.size()&&pos.distanceSquared(owner)<36)a.goal=t;
                    }else a.dry=0;
                    a.lastWet=w.isInWater();
                    if(route.water && t==10 && a.wet==0)throw new AssertionError("dry swimmer");
                    a.low=Math.min(a.low,q(pos.getY()));
                }
                trace.println(route.name+","+n+","+a.slot+","+t+","+q(pos.getX())+","+q(pos.getY())+","+q(pos.getZ())+","
                        +q(owner.getX())+","+q(owner.getY())+","+q(owner.getZ())+","+(w.isInWater()?1:0)+","+(w.isOnGround()?1:0)+","
                        +a.ports+","+a.hurt+","+a.fall+","+q(w.getHealth())+","+q(w.getFallDistance()));
            }
        }
        void finish(){
            for(Log a:crew){
                var w=a.w;
                lab.table.println(route.name+","+n+","+a.slot+","+a.goal+","+a.exit+","+a.wet+","+a.dry+","+a.again+","+a.low+","
                    +a.ports+","+a.hurt+","+a.fall+","+a.firstHurt+","+a.firstFall+","+(w.isDead()?1:0)+","
                    +q(w.getLocation().distance(pilot.bukkit.getLocation()))+","+route.points.size()+","+a.past);
                actors.remove(w.getUniqueId());
                if(w.isValid())w.remove();
            }
            pilot.leave();
        }
    }
    public boolean play(int t)throws Exception{
        if(wave.isEmpty()){
            if(first==roads.size()){
                if (exits != null) {
                    exits.close();
                    if (exits.checkError()) throw new AssertionError("exit log");
                    lab.getLogger().info("CHECKS_EXITS "+recorded);
                }
                trace.close();cover.close();steering.close();
                if(trace.checkError()||cover.checkError()||steering.checkError())throw new AssertionError("I/O");
                return true;
            }
            startWave(t);
        }
        if(loaded==0){
            if(t-waitStart>SETTLE+600)throw new AssertionError("loading timeout");
            for(Region r:keep)if(world.getChunkAt(r.x,r.z).getLoadLevel()!=Chunk.LoadLevel.ENTITY_TICKING)return false;
            // First loading a neighbouring chunk may start a waterfall.
            // Let scheduled fluid ticks settle before comparing the maps.
            if(ready==0)ready=t;
            if(t-ready<SETTLE)return false;
            for(Route route:wave)checkGround(route);
            loaded=t;
            lab.getLogger().info("CHECKS_READY field "+first+" "+wave.size());
        }
        if(running.isEmpty()){
            time=-16;
            for(Route r:wave)running.add(new Round(r,SIZES[pass]));
        }
        if(++time==0)for(Round a:running)a.begin();
        if(time>0)for(Round a:running)a.step(time);
        if(time>=SPAN){
            for(Round a:running)a.finish();
            running.clear();
            if(!actors.isEmpty())throw new AssertionError("leftover");
            if(++pass==SIZES.length){
                pass=loaded=0;
                first+=wave.size();
                wave.clear();
                for(Region r:keep)world.setChunkForceLoaded(r.x,r.z,false);
                keep.clear();
            }
            lab.table.flush();trace.flush();steering.flush();
        }
        return false;
    }
}
