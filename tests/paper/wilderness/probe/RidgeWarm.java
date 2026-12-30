package probe;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.plugin.java.JavaPlugin;

/** Generate the chunks a client may load BEFORE copying the world for the two
 * builds. In particular no world generator is still working while Paper exits. */
public final class RidgeWarm extends JavaPlugin {
    private record Cell(int x,int z) {}
    private final ArrayDeque<Cell> pending=new ArrayDeque<>();
    private final Set<Cell> seen=new HashSet<>();
    private World w;
    private int count;

    private void add(Location at,int r){
        int x=at.getBlockX()>>4,z=at.getBlockZ()>>4;
        for(int i=-r;i<=r;i++)for(int j=-r;j<=r;j++){
            var cell=new Cell(x+i,z+j);
            if(seen.add(cell))pending.add(cell);
        }
    }

    @Override public void onEnable(){
        for(World world:Bukkit.getWorlds()){
            RidgeSurvey.conditions(world);
            if(world.getEnvironment()==World.Environment.NORMAL)w=world;
        }
        Bukkit.getScheduler().runTaskLater(this,this::start,15);
    }
    private void fail(Throwable ex){getLogger().log(java.util.logging.Level.SEVERE,"RIDGE_FAIL",ex);Bukkit.shutdown();}
    private void start(){
        try{
            if(w.getSeed()!=Long.getLong("ridge.seed"))throw new AssertionError("Wrong seed");
            for(String line:Files.readAllLines(Path.of("layout.csv"))){
                var a=line.split(",");
                if(!a[10].equals("-2"))continue;
                int x=Integer.parseInt(a[11]),z=Integer.parseInt(a[13]);
                add(new Location(w,x,64,z),5);
                add(RidgeSurvey.remote(w,x,z,Integer.parseInt(a[2]),Integer.parseInt(a[3])),4);
            }
            getLogger().info("RIDGE_WARM "+pending.size());
            load();
        }catch(Throwable e){fail(e);}
    }
    private void load(){
        try{
            if(pending.isEmpty()){
                w.save();
                getLogger().info("RIDGE_OK "+count);
                Bukkit.getScheduler().runTaskLater(this,Bukkit::shutdown,40);
                return;
            }
            if(count%200==0)getLogger().info("RIDGE_READY "+count);
            Cell c=pending.remove();
            w.getChunkAtAsync(c.x,c.z,true).whenComplete((chunk,ex)->{
                if(ex!=null){fail(ex);return;}
                if(++count%24==0)Bukkit.getScheduler().runTask(this,this::load);
                else load();
            });
        }catch(Throwable e){fail(e);}
    }
}
