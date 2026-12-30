package probe;

import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.logging.Level;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.plugin.java.JavaPlugin;

/** Temporary server. Each run loads exactly one release and one test suite. */
public final class TrailChecks extends JavaPlugin implements Listener {
    World world;
    int tick,warming;
    boolean prepared;
    final int count=Integer.getInteger("checks.count",1);
    final int offset=Integer.getInteger("checks.offset",0);
    String mode;
    PrintWriter table;
    Scenario scene;
    interface Scenario extends Listener { boolean play(int tick)throws Exception; }

    @Override public void onEnable(){
        try {
            world=Bukkit.getWorlds().getFirst();
            world.setDifficulty(Difficulty.NORMAL);
            world.setGameRule(GameRules.SPAWN_MOBS,false);
            world.setGameRule(GameRules.ADVANCE_TIME,false);
            world.setGameRule(GameRules.NATURAL_HEALTH_REGENERATION,false);
            world.setGameRule(GameRules.MOB_DROPS,false);
            world.setGameRule(GameRules.ADVANCE_WEATHER,false);
            world.setTime(6000);
            world.setStorm(false);
            world.setAutoSave(false);
            mode=System.getProperty("checks.mode");
            table=new PrintWriter(Files.newBufferedWriter(Path.of("check-"+mode+".csv")));
            scene=switch(mode){
                case "survey" -> new FollowCheck.Survey(this);
                case "field" -> new NaturalCheck(this);
                case "armor" -> new MineralCheck(this);
                case "impact" -> new ImpactCheck(this);
                case "trial" -> new ChamberCheck(this);
                case "place","origin" -> new OriginCheck(this);
                case "recall" -> new RecallCheck(this);
                case "archive", "disabled", "restore" -> new RestartCheck(this);
                case "shore", "cliff", "banks", "ravine", "rims", "climb", "perch", "shelf", "crest", "cove","cape","ford","skid", "shoal", "post" -> new FollowCheck(this);
                default -> throw new IllegalArgumentException(mode);
            };
            Bukkit.getPluginManager().registerEvents(scene,this);
            Bukkit.getScheduler().runTaskTimer(this,this::step,40,1);
        } catch(Throwable e){fail(e);}
    }
    /** Loading blocks is not enough. A newly generated neighbouring
     * chunk can still skip entity ticks, so the back row of a pack starts
     * later, or armor attributes are missing from the first test blow. */
    private boolean ready(){
        if(prepared)return true;
        int last=switch(mode){
            case "armor","impact","trial" -> 0;
            case "place","origin","survey","shore","banks","shoal","post","rims","climb","perch","shelf","crest","cove","cape","ford","skid","ravine","cliff" -> 10;
            default -> -2;
        };
        if(last>=0){
            if(++warming>600)throw new AssertionError("chunks did not enter entity ticking");
            boolean all=true;
            for(int x=-1;x<=(mode.equals("trial")?3:2);x++)for(int z=-1;z<=last;z++){
                if(warming==1)world.setChunkForceLoaded(x,z,true);
                if(world.getChunkAt(x,z).getLoadLevel()!=Chunk.LoadLevel.ENTITY_TICKING)all=false;
            }
            if(!all||warming<3)return false;
            getLogger().info("CHECKS_READY "+mode+" "+warming);
        }
        prepared=true;
        return true;
    }
    private void step(){
        try {
            if(!ready())return;
            if (++tick==1) Bukkit.getServer().getServerTickManager().setTickRate(Integer.getInteger("checks.rate",20));
            if(!scene.play(tick)){
                if(tick>36000)throw new AssertionError("trial timeout");
                return;
            }
            table.close();
            if(table.checkError())throw new AssertionError("table");
            Bukkit.getScheduler().cancelTasks(this);
            getLogger().info("CHECKS_OK "+mode);
            Bukkit.shutdown();
        }catch(Throwable e){fail(e);}
    }
    private void fail(Throwable e){
        if(table!=null)table.close();
        getLogger().log(Level.SEVERE,"CHECKS_FAIL",e);
        Bukkit.getScheduler().cancelTasks(this);
        Bukkit.shutdown();
    }
    static Object app(){return Bukkit.getPluginManager().getPlugin("TrailFang");}
    static Object field(Object obj,String key)throws ReflectiveOperationException{
        var f=obj.getClass().getDeclaredField(key);
        f.setAccessible(true);
        return f.get(obj);
    }
    static Object call(Object obj,String method,Object... args)throws ReflectiveOperationException{
        for(var m:obj.getClass().getDeclaredMethods()){
            if(!m.getName().equals(method)||m.getParameterCount()!=args.length)continue;
            boolean ok=true;
            for(int i=0;i<args.length;i++)if(args[i]!=null&&!m.getParameterTypes()[i].isPrimitive()
                    && !m.getParameterTypes()[i].isInstance(args[i]))ok=false;
            if(!ok)continue;
            m.setAccessible(true);
            return m.invoke(obj,args);
        }
        throw new NoSuchMethodException(method);
    }
    static Object state(Wolf w)throws ReflectiveOperationException{
        return ((Map<?,?>)field(app(),"pets")).get(w.getUniqueId());
    }
    static int q(double x){return (int)Math.round(1000*x);}
    Wolf wolf(OfflinePlayer owner,Location spot,boolean sit){
        return spot.getWorld().spawn(spot,Wolf.class,w->{
            w.setAdult();w.setTamed(true);w.setOwner(owner);
            w.setHealth(w.getAttribute(Attribute.MAX_HEALTH).getValue());
            w.setSitting(sit);
            w.setPersistent(true);
            w.setRemoveWhenFarAway(false);
        });
    }
    static void floor(World world,int x0,int x1,int y,int z0,int z1,Material material){
        for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++)world.getBlockAt(x,y,z).setType(material,false);
    }
}
