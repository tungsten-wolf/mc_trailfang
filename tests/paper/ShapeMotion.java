package lab;

import java.lang.reflect.Method;
import java.nio.file.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.type.Speleothem;
import org.bukkit.entity.Wolf;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityTeleportEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.BoundingBox;
import com.destroystokyo.paper.event.entity.EntityJumpEvent;

/** Compare collision geometry, path choice and free movement separately.
 * No players, no manual jump input, teleport or velocity. An unoccupied
 * flat sandbox is the only world in which this check can run. */
public final class ShapeMotion extends JavaPlugin implements Listener {
    private enum Mode { PAPER, LOCAL, LOCAL2, LEFT, RIGHT, CLOSE, STRIP, STRIP2,
        LINK, LINK2, LINKSTRIP, LINKSTRIP2, WIDELEFT, WIDERIGHT }
    private static final String[] KINDS={"flat","rodUp","rodDown","rodX",
        "rodZ","tipA","tipB","tipC","spire","hanging","overhead",
        "deskN","deskS","deskE","deskW","cube"};
    private final Map<Wolf,Test> active=new LinkedHashMap<>();
    private World world;
    private org.bukkit.plugin.Plugin plugin;
    private Method track,state,move,steer,walk,across,plan,choose,drive,safe;
    private int wave,tick,wait,phase;
    private static Method method(Class<?> type,String name,Class<?>... params)throws Exception{
        Method m=type.getDeclaredMethod(name,params);m.setAccessible(true);return m;
    }
    private static Object field(Object o,String name)throws Exception{
        var f=o.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(o);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void hit(EntityDamageEvent e){if(active.containsKey(e.getEntity()))active.get(e.getEntity()).hits++;}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void port(EntityTeleportEvent e){if(active.containsKey(e.getEntity()))active.get(e.getEntity()).ports++;}
    @EventHandler(priority=EventPriority.MONITOR)
    public void jump(EntityJumpEvent e){
        var t=active.get(e.getEntity());if(t==null)return;
        if(e.isCancelled())t.cancelled++;else{
            t.jumps++;
            try{t.takeoff();}catch(Throwable err){err.printStackTrace();Bukkit.shutdown();}
        }
    }
    @Override public void onEnable(){
        if(!Files.isRegularFile(Path.of("motion.only")) || !Bukkit.getIp().equals("127.0.0.1") ||
                !Bukkit.hasWhitelist() || Bukkit.getPort()==25565 ||
                !Bukkit.getWorlds().getFirst().getName().equals("stroke_check"))
            throw new IllegalStateException("Motion sandbox only");
        Bukkit.getPluginManager().registerEvents(this,this);
        Bukkit.getScheduler().runTaskTimer(this,()->{
            try{
                if(!Bukkit.getOnlinePlayers().isEmpty())throw new AssertionError("unexpected player");
                if(tick==0){
                    if(wave==0)init();
                    wait=phase=0;
                    for(int i=0;i<KINDS.length;i++)new Test(i,Mode.values()[wave]);
                }else{
                    if(tick==1 && active.keySet().stream().anyMatch(w->!w.isOnGround()) && ++wait<=20)return;
                    // Direct fixture writes do not fire BlockPlace/Break events.
                    // Let the normal Paper tick boundary separate the four worlds.
                    if(tick==1 && Mode.values()[wave]==Mode.CLOSE && phase<4){
                        for(Test t:active.values())t.probe(phase);
                        if(++phase<4)return;
                    }
                    for(Test t:active.values())t.advance();
                    if(tick==66){
                        for(Test t:active.values())t.finish();
                        active.keySet().forEach(Wolf::remove);active.clear();
                        tick=-1;
                        if(++wave==Mode.values().length){getLogger().info("RESULT complete");Bukkit.shutdown();}
                    }
                }
                tick++;
            }catch(Throwable e){e.printStackTrace();Bukkit.shutdown();}
        },3,1);
    }
    private void init()throws Exception{
        world=Bukkit.getWorlds().getFirst();
        for(int x=-2;x<2;x++)for(int z=-2;z<2;z++)world.setChunkForceLoaded(x,z,true);
        plugin=Bukkit.getPluginManager().getPlugin("TrailFang");
        track=method(plugin.getClass(),"track",Wolf.class);
        var pet=track.getReturnType();
        var loader=pet.getClassLoader();
        var pos=Location.class;
        var pr=loader.loadClass("dev.trailfang.Precision");
        var tr=loader.loadClass("dev.trailfang.Traversal");
        state=method(loader.loadClass("dev.trailfang.Pack"),"state",pet);
        move=method(pr,"move",pet,pos,pos,double.class);
        steer=method(pr,"steer",Wolf.class,pos,double.class);
        walk=method(tr,"walk",pet,pos,pos,boolean.class);
        across=method(tr,"across",pet,pos,pos);
        plan=method(loader.loadClass("dev.trailfang.StepAcross"),"plan",pet,pos,pos,boolean.class);
        drive=method(plan.getDeclaringClass(),"drive",pet,pos,long.class);
        safe=method(plan.getDeclaringClass(),"safe",pet);
        choose=method(loader.loadClass("dev.trailfang.LowStep"),"choose",pet,pos,pos);
        getLogger().info("RESULT version="+plugin.getPluginMeta().getVersion()+" paper="+Bukkit.getMinecraftVersion());
    }
    private final class Test {
        final Mode mode;
        final String name;
        final int x,z;
        final boolean strip;
        final Wolf w;
        final Object pet,precision,step;
        final Location from,to;
        final List<BoundingBox> parts=new ArrayList<>();
        int jumps,cancelled,hits,ports,arrived=-1,beyond=-1,claims,orders;
        double side,rise,progress=-1;
        boolean straight,over,lip,lift,roof,gap;
        void tip(int dy,BlockFace dir,boolean high){
            var b=(Speleothem)Material.POINTED_DRIPSTONE.createBlockData();
            b.setVerticalDirection(dir);
            b.setThickness(high?Speleothem.Thickness.FRUSTUM:Speleothem.Thickness.TIP);
            world.getBlockAt(x,80+dy,z).setBlockData(b,false);
        }
        void setup(int id){
            for(int i=-4;i<=4;i++)for(int j=-4;j<=4;j++)for(int y=76;y<=84;y++){
                var mat=y==76?Material.STONE:y==79 && (!strip || i==0)?Material.GRASS_BLOCK:Material.AIR;
                if(y==79 && strip && i==0)mat=Material.GLASS;
                world.getBlockAt(x+i,y,z+j).setType(mat,false);
            }
            var b=world.getBlockAt(x,80,z);
            if(id>=1 && id<=4){
                var dir=(Directional)Material.END_ROD.createBlockData();
                dir.setFacing(new BlockFace[]{BlockFace.UP,BlockFace.DOWN,BlockFace.EAST,BlockFace.SOUTH}[id-1]);
                b.setBlockData(dir,false);
            }else if(id>=5 && id<=7)tip(0,BlockFace.UP,false);
            else if(id==8){tip(0,BlockFace.UP,true);tip(1,BlockFace.UP,false);}
            else if(id==9 || id==10){
                world.getBlockAt(x,80+id-8,z).setType(Material.STONE,false);
                tip(id-9,BlockFace.DOWN,false);
            }else if(id>=11 && id<=14){
                var dir=(Directional)Material.LECTERN.createBlockData();
                dir.setFacing(new BlockFace[]{BlockFace.NORTH,BlockFace.SOUTH,BlockFace.EAST,BlockFace.WEST}[id-11]);
                b.setBlockData(dir,false);
            }else if(id==15)b.setType(Material.STONE,false);
            for(int i=0;i<=2;i++)
                for(var raw:world.getBlockAt(x,80+i,z).getCollisionShape().getBoundingBoxes())
                    parts.add(raw.clone().shift(0,i,0));
            if(wave==0){
                StringJoiner out=new StringJoiner("~");
                for(var raw:parts)out.add(String.format(Locale.ROOT,"%.6f,%.6f,%.6f,%.6f,%.6f,%.6f",
                        raw.getMinX(),raw.getMinZ(),raw.getMinY(),raw.getMaxX(),raw.getMaxZ(),raw.getMaxY()));
                getLogger().info("SHAPE name="+name+" x="+x+" z="+z+" boxes="+out);
            }
        }
        Test(int id,Mode mode)throws Exception{
            this.mode=mode;name=KINDS[id];
            strip=mode==Mode.STRIP || mode==Mode.STRIP2 || mode==Mode.LINKSTRIP || mode==Mode.LINKSTRIP2;
            x=-15+10*(id%4);z=-15+10*(id/4);
            setup(id);
            var body=parts.stream().filter(q->q.getMinY()<.85 && q.getMaxY()>.60).toList();
            double left=body.stream().mapToDouble(BoundingBox::getMinX).min().orElse(0);
            double right=body.stream().mapToDouble(BoundingBox::getMaxX).max().orElse(1);
            double near=body.stream().mapToDouble(BoundingBox::getMinZ).min().orElse(0);
            boolean contact=mode==Mode.CLOSE;
            double sx=mode==Mode.WIDELEFT?Math.min(-.04,left-.32):
                    mode==Mode.WIDERIGHT?Math.max(1.04,right+.32):mode==Mode.LEFT?left-.32:mode==Mode.RIGHT?right+.32:.5;
            double sz=contact?near-.311:-.5;
            double y=contact && name.startsWith("desk")?80.125:80;
            from=new Location(world,x+sx,y,z+sz,0,0);
            to=new Location(world,x+sx,80,z+2.5);
            w=world.spawn(from,Wolf.class,v->{
                v.setAdult();v.setOwner(Bukkit.getOfflinePlayer(new UUID(8,8500+id)));
                v.setRemoveWhenFarAway(false);v.setSitting(false);
            });
            active.put(w,this);pet=track.invoke(plugin,w);
            Object data=state.invoke(null,pet);
            precision=field(data,"precision");step=field(data,"footstep");
            Bukkit.getMobGoals().removeAllGoals(w);
        }
        boolean crossing(Location p)throws Exception{
            var constructor=plan.getDeclaringClass().getDeclaredConstructor();constructor.setAccessible(true);
            return (boolean)plan.invoke(constructor.newInstance(),pet,p,to,false);
        }
        void geometry(Location p)throws Exception{
            if(p.distance(from)>.003 || !w.isOnGround() || w.collidesAt(from))
                throw new AssertionError("origin "+name+" "+p+" vs "+from);
            straight=walk.invoke(null,pet,p,to,true)!=null;
            over=across.invoke(null,pet,p,to)!=null;
            if(mode!=Mode.CLOSE)return;
            lip=crossing(p);
            lift=choose.invoke(step,pet,p,to)!=null;
        }
        private org.bukkit.block.data.BlockData previous;
        void probe(int stage)throws Exception{
            var p=w.getLocation();
            var ceiling=world.getBlockAt(x,82,z);
            if(stage==0){
                geometry(p);
                if(lip){
                    previous=ceiling.getBlockData();
                    ceiling.setType(Material.GLASS,false);
                }
                return;
            }
            if(!lip)return;
            if(!w.isOnGround() || p.distanceSquared(from)>.003*.003)
                throw new AssertionError("origin drift at stage "+stage+" "+name);
            if(stage==1){
                roof=crossing(p);
                ceiling.setBlockData(previous,false);
                for(int j=1;j<=3;j++)world.getBlockAt(x,79,z+j).setType(Material.AIR,false);
            }else if(stage==2){
                gap=crossing(p);
                for(int j=1;j<=3;j++)world.getBlockAt(x,79,z+j).setType(Material.GRASS_BLOCK,false);
            }else if(!crossing(p)){
                throw new AssertionError("recheck after restoring terrain "+name);
            }
        }
        private void samplePlane(){
            // The sample lattice is offset from exact ties. Only physical
            // collision is measured here, not safe support or target choice.
            BitSet bits=new BitSet(48*48);
            for(int i=0;i<48;i++)for(int j=0;j<48;j++){
                Location cell=new Location(world,x-1+.0137+i/16.,80,z-1+.0137+j/16.);
                if(w.collidesAt(cell))bits.set(i*48+j);
            }
            getLogger().info("PLANE name="+name+" width="+w.getWidth()+" height="+w.getHeight()+
                    " blocked="+bits.cardinality()+" data="+Base64.getEncoder().encodeToString(bits.toByteArray()));
        }
        private boolean checked(){return mode.name().startsWith("LINK");}
        private boolean halfRate(){return mode==Mode.LOCAL2 || mode==Mode.STRIP2 ||
                mode==Mode.LINK2 || mode==Mode.LINKSTRIP2;}
        int requests,driven,startTick,lacks;
        Object current;
        Location target;
        // Compare only StepAcross's checked movement, after a real jump.
        // PvpTrackGoal, player vision and weapon checks are replayed separately.
        void takeoff()throws Exception{
            if(!checked() || w.getPathfinder().hasPath())return;
            var ctor=plan.getDeclaringClass().getDeclaredConstructor();ctor.setAccessible(true);
            var candidate=ctor.newInstance();
            Location at=w.getLocation();
            if(!(boolean)plan.invoke(candidate,pet,at,to,false)){lacks++;return;}
            requests++;current=candidate;
            target=(Location)field(current,"end");
            startTick=tick;
        }
        boolean continueAcross(Location p)throws Exception{
            if(current==null)return false;
            int elapsed=tick-startTick+1;
            if(elapsed<1 || elapsed>18 || w.getPathfinder().hasPath() ||
               !(boolean)safe.invoke(current,pet) || w.isOnGround() && p.getY()<80.2 ||
               Math.pow(p.getX()-target.getX(),2)+Math.pow(p.getZ()-target.getZ(),2)<.18){
                current=null;return false;
            }
            if(!(boolean)drive.invoke(current,pet,p,(long)elapsed))throw new AssertionError("move input");
            driven++;return true;
        }
        void advance()throws Exception{
            Location p=w.getLocation();
            if(!w.isValid() || w.isDead() || w.isSitting())throw new AssertionError(name+" state");
            if(tick==1 && mode!=Mode.CLOSE){geometry(p);if(wave==0)samplePlane();}
            side=Math.max(side,Math.abs(p.getX()-from.getX()));
            rise=Math.max(rise,p.getY()-80);
            progress=Math.max(progress,p.getZ()-z);
            if(beyond<0 && w.isOnGround() && p.getZ()-z>1.3 && Math.abs(p.getY()-80)<.001)beyond=tick;
            if(arrived<0 && w.isOnGround() && p.distanceSquared(to)<.72*.72)arrived=tick;
            if(arrived>=0 || p.getY()<79.9 || tick>=61)return;
            if(mode==Mode.PAPER){
                if(tick==1 && w.getPathfinder().moveTo(to,1.2))orders++;
                return;
            }
            if(mode==Mode.LEFT || mode==Mode.RIGHT || mode==Mode.WIDELEFT || mode==Mode.WIDERIGHT){
                if(!(boolean)steer.invoke(null,w,to,1.2))throw new AssertionError("movement controller");
                orders++;return;
            }
            if(continueAcross(p))return;
            if(halfRate() && tick%2==0)return;
            if((boolean)move.invoke(precision,pet,p,to,1.2)){claims++;return;}
            if(!w.getPathfinder().hasPath() && w.getPathfinder().moveTo(to,1.2))orders++;
        }
        void finish(){
            var p=w.getLocation();
            getLogger().info(String.format(Locale.ROOT,
                "RUN mode=%s name=%s walk=%b across=%b plan=%b choose=%b roof=%b hole=%b local=%d orders=%d link=%d steer=%d reject=%d pass=%d goal=%d jumps=%d cancel=%d hits=%d ports=%d maxY=%.4f side=%.4f maxZ=%.4f end=%.4f,%.4f,%.4f",
                mode,name,straight,over,lip,lift,roof,gap,claims,orders,requests,driven,lacks,beyond,arrived,jumps,cancelled,hits,ports,
                rise,side,progress,p.getX()-x,p.getY()-80,p.getZ()-z));
            if(ports!=0 || roof || gap)throw new AssertionError("unsafe motion or landing "+name);
        }
    }
}
