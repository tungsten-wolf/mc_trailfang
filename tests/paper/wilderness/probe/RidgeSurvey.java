package probe;

import java.io.BufferedWriter;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.GameRules;
import org.bukkit.HeightMap;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockSupport;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.plugin.java.JavaPlugin;

/** Find real Overworld terrain and record its unaltered surface. A survey
 * has no TrailFang or player entities and issues no block changes. */
public final class RidgeSurvey extends JavaPlugin {
    private static final List<String> WANT = List.of("river", "stony_shore", "forest", "taiga",
            "windswept_hills", "meadow", "plains", "swamp", "savanna", "badlands", "jungle", "dark_forest",
            "snowy_slopes", "old_growth_spruce_taiga", "cherry_grove", "windswept_gravelly_hills");
    private final List<Sector> sectors = new ArrayList<>();
    private final List<Chunk> chunks = new ArrayList<>();
    private World w;
    private int index, cursor;
    private BufferedWriter data, areas;
    private boolean failed;

    private record Sector(String target,int x,int z) {}

    static void conditions(World w) {
        w.setGameRule(GameRules.SPAWN_MOBS,false);
        w.setGameRule(GameRules.ADVANCE_TIME,false);
        w.setGameRule(GameRules.ADVANCE_WEATHER,false);
        w.setGameRule(GameRules.RANDOM_TICK_SPEED,0);
        if(w.getEnvironment()!=World.Environment.NORMAL)return;
        w.setFullTime(6000);
        w.setStorm(false);
        w.setThundering(false);
    }

    @Override public void onEnable() {
        try {
        for(World world:Bukkit.getWorlds()) {
            conditions(world);
            if(world.getEnvironment()==World.Environment.NORMAL)w=world;
        }
        if(w==null || !w.canGenerateStructures() || w.getSeed()!=Long.getLong("ridge.seed"))
            throw new IllegalStateException("Missing normal generated world");
        Bukkit.getScheduler().runTaskLater(this,this::start,24);
        }catch(Throwable e){error(e);}
    }

    private void choose() {
        var src=((CraftWorld)w).getHandle().getChunkSource();
        var resolver=src.getGenerator().getBiomeSource().createUncachedResolver(src.randomState());
        Map<String,List<Sector>> pools=new HashMap<>();
        for(int r=2;r<=64;r++)for(int i=-r;i<=r;i++)for(int j=-r;j<=r;j++){
            if(Math.max(Math.abs(i),Math.abs(j))!=r)continue;
            int x=i*64+8,z=j*64+8;
            for(int y : new int[]{68,108}){
                String key=resolver.getNoiseBiome(x>>2,y>>2,z>>2).unwrapKey().orElseThrow().identifier().getPath();
                if(!WANT.contains(key))continue;
                var slots=pools.computeIfAbsent(key,k->new ArrayList<>());
                if(slots.size()<140)slots.add(new Sector(key,x,z));
            }
        }
        int copies=Integer.getInteger("ridge.copies",1);
        for(int copy=0;copy<copies;copy++)for(String key:WANT){
            for(Sector pick:pools.getOrDefault(key,List.of())) {
                boolean free=true;
                for(Sector old:sectors)
                    if(Math.hypot(old.x-pick.x,old.z-pick.z)<210){free=false;break;}
                if(!free)continue;
                sectors.add(pick);
                break;
            }
        }
        if(sectors.size()<7)throw new AssertionError("Not enough biomes");
    }

    private void start() {
        try {
            choose();
            getLogger().info("RIDGE_CHOSEN "+w.getSeed()+" "+sectors.size());
            areas=Files.newBufferedWriter(Path.of("lab-areas.csv"));
            areas.write("area,target,x,z\n");
            data=new BufferedWriter(new OutputStreamWriter(new GZIPOutputStream(
                    Files.newOutputStream(Path.of("lab-surface.csv.gz"))),StandardCharsets.UTF_8));
            data.write("area,x,z,y,biome,ground,feet,head,safe,wet,depth,sky\n");
            load();
        } catch(Throwable e){error(e);}
    }

    private void error(Throwable e) {
        if(failed)return;
        failed=true;e.printStackTrace();getLogger().severe("RIDGE_FAIL "+e);Bukkit.shutdown();
    }

    // Stage one real 5 by 5 chunk window at a time. Generation and lighting
    // remain Paper's work. Never read a not-yet-loaded neighbour.
    private void load() {
        try {
            if(failed)return;
            if(index==sectors.size()) {
                data.close();areas.close();w.save();
                getLogger().info("RIDGE_OK "+index);Bukkit.shutdown();return;
            }
            Sector p=sectors.get(index);
            if(cursor<25) {
                int cx=(p.x>>4)+cursor%5-2,cz=(p.z>>4)+cursor/5-2;
                cursor++;
                w.getChunkAtAsync(cx,cz,true).whenComplete((chunk,e)-> {
                    if(e!=null){error(e);return;}
                    try {
                        chunk.addPluginChunkTicket(this);
                        chunks.add(chunk);
                        load();
                    } catch(Throwable ex){error(ex);}
                });
            } else Bukkit.getScheduler().runTaskLater(this,this::scan,8);
        } catch(Throwable e){error(e);}
    }

    static boolean solid(Block b) {
        return b.getBlockData().isFaceSturdy(BlockFace.UP,BlockSupport.FULL)
                && !b.isLiquid() && !b.getType().isAir();
    }

    static Location remote(World world,int x,int z,int dx,int dz){
            Location far=null;
            for(int turn=0;turn<4 && far==null;turn++)
                for(int d=76;d>=62 && far==null;d--)for(int u=-6;u<=6;u++){
                int vx=turn==0?dx:turn==1?dz:turn==2?-dz:-dx;
                int vz=turn==0?dz:turn==1?-dx:turn==2?dx:-dz;
                int i=x-d*vx+u*vz,k=z-d*vz-u*vx;
                Block b=world.getHighestBlockAt(i,k,HeightMap.MOTION_BLOCKING);
                Material m=b.getType();
                if(!RidgeSurvey.solid(b)||m==Material.CACTUS||m==Material.MAGMA_BLOCK||m==Material.CAMPFIRE)continue;
                Location a=b.getLocation().add(.5,1,.5);
                if(a.getBlock().isPassable()&&!a.getBlock().isLiquid()&&a.getBlock().getRelative(BlockFace.UP).isPassable()
                        && a.getBlock().getType()!=Material.POWDER_SNOW&&a.getBlock().getType()!=Material.SWEET_BERRY_BUSH){
                    far=a;break;
                }
            }
            if(far==null)throw new AssertionError("No remote surface at "+x+" "+z);
            return far;
    }

    private void scan() {
        try {
            Sector p=sectors.get(index);
            String id=String.format("s%02d",index+1);
            areas.write(id+","+p.target+","+p.x+","+p.z+"\n");
            for(int x=p.x-38;x<=p.x+38;x++)for(int z=p.z-38;z<=p.z+38;z++){
                if(!w.isChunkLoaded(x>>4,z>>4))throw new AssertionError("Unloaded window");
                int y=w.getHighestBlockYAt(x,z,HeightMap.MOTION_BLOCKING_NO_LEAVES);
                Block a=w.getBlockAt(x,y,z),f=a.getRelative(BlockFace.UP),h=f.getRelative(BlockFace.UP);
                String name=a.getType().name();
                boolean wet=a.getType()==Material.WATER;
                int depth=0;
                if(wet)while(depth<14 && a.getRelative(0,-depth,0).getType()==Material.WATER)depth++;
                boolean safe=!wet&&solid(a)&&!name.endsWith("_LOG")&&!name.endsWith("LEAVES")
                        && a.getType()!=Material.MAGMA_BLOCK&&a.getType()!=Material.CACTUS
                        && f.isPassable()&&h.isPassable()&&!f.isLiquid()&&!h.isLiquid()
                        && f.getType()!=Material.POWDER_SNOW && f.getType()!=Material.SWEET_BERRY_BUSH;
                data.write(id+","+x+","+z+","+(y+1)+","+f.getBiome().getKey().getKey()+","+name+","
                        +f.getType()+","+h.getType()+","+(safe?1:0)+","+(wet?1:0)+","+depth+","+f.getLightFromSky()+"\n");
            }
            getLogger().info("RIDGE_AREA "+id+" "+p.target+" "+p.x+" "+p.z);
            data.flush();areas.flush();
            for(Chunk chunk:chunks)chunk.removePluginChunkTicket(this);
            chunks.clear();index++;cursor=0;
            Bukkit.getScheduler().runTask(this,this::load);
        }catch(Throwable e){error(e);}
    }
}
