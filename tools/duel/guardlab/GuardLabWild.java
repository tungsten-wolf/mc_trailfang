package lab;

import io.papermc.paper.math.Position;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.*;
import org.bukkit.inventory.*;
import org.bukkit.persistence.PersistentDataType;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;

/** Persistent, opt-in local overworld. The four residents are never put in
 * the temporary arena cleanup queue. Only new trials rebuild the site. */
final class GuardLabWild {
    private final GuardLab app;
    private final NamespacedKey slot;
    private final Path marker;
    private final UUID keeper=UUID.nameUUIDFromBytes("GuardLab/wild/caretaker".getBytes(StandardCharsets.UTF_8));
    private World world;
    private boolean ready,failed;
    private GuardLabResidents registry;
    private GuardLabRestore house;
    private final Map<UUID,Integer> residents=new LinkedHashMap<>();

    GuardLabWild(GuardLab app){
        this.app=app;
        slot=new NamespacedKey(app,"resident");
        marker=app.getDataFolder().toPath().resolve("wild-house.txt");
    }
    UUID keeper(){return keeper;}
    World world(){return world;}
    boolean ready(){return ready;}

    void start(){
        try{
            world=WorldCreator.ofKey(new NamespacedKey(app,"wild"))
                    .environment(World.Environment.NORMAL).type(WorldType.NORMAL)
                    .seed(GuardLabHouse.SEED).generateStructures(true)
                    .forcedSpawnPosition(Position.block(23,67,28),-162,-9).createWorld();
            if(world==null || world.getSeed()!=GuardLabHouse.SEED ||
                    world.getEnvironment()!=World.Environment.NORMAL || world==Bukkit.getWorlds().getFirst())
                throw new IllegalStateException("Unrecognized wilderness");
            List<CompletableFuture<Chunk>> chunks=new ArrayList<>();
            // Match the original bootstrap order. Even with the same seed, changing
            // the first generation batch can change the tree canopy.
            for(int x=0;x<=3;x++)for(int z=-1;z<=2;z++)chunks.add(world.getChunkAtAsync(x,z));
            CompletableFuture.allOf(chunks.toArray(new CompletableFuture[0])).whenComplete((v,error)->{
                if(app.isEnabled())Bukkit.getScheduler().runTask(app,()->{
                    if(error!=null)fail(error);
                    else prepare();
                });
            });
        }catch(Exception e){fail(e);}
    }
    private void fail(Throwable failure){
        if(world!=null)world.removePluginChunkTickets(app);
        failed=true;ready=false;
        app.getLogger().log(Level.SEVERE,"Wilderness setup stopped. The arena remains available.",failure);
    }

    private void prepare(){
        try{
            for(int x=1;x<=2;x++)for(int z=0;z<=1;z++)world.addPluginChunkTicket(x,z,app);
            String stamp=world.getUID()+" "+GuardLabHouse.SEED;
            house=new GuardLabRestore(world,marker.getParent());
            if(Files.exists(marker)){
                List<String> saved=Files.readAllLines(marker);
                if(saved.size()!=5 || !saved.getFirst().equals(stamp))
                    throw new IOException("House marker did not match world");
                for(int i=0;i<4;i++)residents.put(UUID.fromString(saved.get(i+1)),i);
            }else{
                // A failed or partial bootstrap must never replace a build.
                if(world.getEntitiesByClass(Wolf.class).stream().anyMatch(w->w.getPersistentDataContainer().has(slot)))
                    throw new IOException("Unindexed cottage residents");
                new GuardLabHouse(world).build();
                house.capture();
                world.setSpawnLocation(GuardLabHouse.approach(world));
                world.setDifficulty(Difficulty.NORMAL);
                world.setTime(1800);
                List<String> data=new ArrayList<>();
                data.add(stamp);
                for(int i=0;i<4;i++){
                    Wolf w=adopt(i,GuardLabHouse.seat(world,i));
                    residents.put(w.getUniqueId(),i);
                    data.add(w.getUniqueId().toString());
                }
                world.save();
                Files.write(marker,data,StandardOpenOption.CREATE_NEW);
                app.getLogger().info("Wild cottage built once at 27 66 10");
            }
            registry=new GuardLabResidents(app,world,marker,residents);
            Bukkit.getScheduler().runTaskLater(app,()->{
                try{
                    for(int x=1;x<=2;x++)for(int z=0;z<=1;z++)world.getChunkAt(x,z).getEntities();
                    var pets=present();
                    for(Wolf w:pets.keySet())app.trackResident(w);
                    long sitting=pets.keySet().stream().filter(Wolf::isSitting).count();
                    app.getLogger().info("Wild ready "+world.getKey()+" seed="+world.getSeed()+
                            " residents="+pets.size()+" seated="+sitting+" entrance=23 67 28");
                    registry.snapshot();ready=true;
                }catch(Exception e){fail(e);}
                finally{world.removePluginChunkTickets(app);}
            },25);
        }catch(Exception e){fail(e);}
    }

    private Wolf adopt(int i,Location seat){
        return world.spawn(seat,Wolf.class,w->{
            w.setAdult();
            w.setOwner(Bukkit.getOfflinePlayer(keeper));
            w.setCollarColor(GuardLabHouse.COLLARS[i]);
            w.setPersistent(true);
            w.setRemoveWhenFarAway(false);
            w.getEquipment().setItem(EquipmentSlot.BODY,new ItemStack(Material.WOLF_ARMOR));
            w.getPersistentDataContainer().set(slot,PersistentDataType.INTEGER,i);
            w.setSitting(true);
        });
    }
    Map<Wolf,Integer> present(){
        Map<Wolf,Integer> result=new LinkedHashMap<>();
        for(var item:residents.entrySet()){
            if(world.getEntity(item.getKey()) instanceof Wolf w && w.isValid() && !w.isDead() && keeper.equals(w.getOwnerUniqueId()) &&
                    Objects.equals(item.getValue(),w.getPersistentDataContainer().get(slot,PersistentDataType.INTEGER)))
                result.put(w,item.getValue());
        }
        return result;
    }

    // getChunkAt().getEntities() does not guarantee entity ticking on Paper.
    // During a reset hold the complete survey. Observers need only the house.
    void arrive(boolean fresh){
        if(fresh){
            for(int x=GuardLabGround.MIN_CX;x<=GuardLabGround.MAX_CX;x++)
                for(int z=GuardLabGround.MIN_CZ;z<=GuardLabGround.MAX_CZ;z++)world.addPluginChunkTicket(x,z,app);
        }else for(int x=1;x<=2;x++)for(int z=0;z<=1;z++)world.addPluginChunkTicket(x,z,app);
    }
    void release(){world.removePluginChunkTickets(app);}

    void shutdown(){if(registry!=null)registry.snapshot();}
    void locate(){registry.locate();}
    boolean located(){return registry.located(present());}
    private Location[] seats(){
        Location[] result=new Location[4];
        var used=new HashSet<Block>();
        for(int i=0;i<4;i++){
            Location start=GuardLabHouse.seat(world,i);
            seek:for(int r=0;r<=3;r++)for(int x=-r;x<=r;x++)for(int z=-r;z<=r;z++){
                if(Math.max(Math.abs(x),Math.abs(z))!=r)continue;
                var spot=start.clone().add(x,0,z);
                if(spot.getBlockX()<21 || spot.getBlockX()>34 || spot.getBlockZ()<6 || spot.getBlockZ()>14)continue;
                var feet=spot.getBlock();
                var base=feet.getRelative(0,-1,0);
                if(used.contains(feet) || !feet.isEmpty() || !feet.getRelative(0,1,0).isEmpty() ||
                        !base.getBlockData().isFaceSturdy(org.bukkit.block.BlockFace.UP,org.bukkit.block.BlockSupport.FULL) ||
                        base.isLiquid() || base.getType()==Material.MAGMA_BLOCK || base.getType()==Material.CACTUS ||
                        base.getType()==Material.CAMPFIRE || base.getType()==Material.SOUL_CAMPFIRE ||
                        !world.getNearbyPlayers(spot,.8).isEmpty())continue;
                result[i]=spot;used.add(feet);break seek;
            }
            if(result[i]==null)return null;
        }
        return result;
    }
    // Only an explicit new test can replenish confirmed casualties.
    boolean reset(Player player,java.lang.reflect.Method score)throws Exception{
        var pets=present();
        if(!registry.located(pets))return false;
        Path backup;
        try{backup=house.rebuild();}
        catch(IOException error){
            player.sendMessage("복원 전 원본이나 백업을 확인하지 못해 초기화를 중단했습니다. /guard watch 로 관찰할 수 있습니다.");
            app.getLogger().log(Level.WARNING,"Wild reset stopped before editing",error);
            return false;
        }
        app.getLogger().info("Wild cottage restored after backup "+backup.getFileName());
        // The earlier landing may have been on the floor of a crater.
        Location start=landing(12);
        if(start==null || !player.teleport(start)){
            player.sendMessage("복원된 진입로에 안전하게 내릴 곳을 찾지 못했습니다.");return false;
        }
        player.setFallDistance(0);
        var pads=seats();
        if(pads==null){
            player.sendMessage("집 안에 안전한 네 자리가 없습니다. 집을 고친 뒤 다시 시작해 주세요.");
            return false;
        }
        Wolf[] lineup=new Wolf[4];
        pets.forEach((w,i)->lineup[i]=w);
        for(int i=0;i<4;i++)if(lineup[i]==null){
            Wolf w=adopt(i,pads[i]);
            if(!w.isValid())throw new IllegalStateException("Replacement spawn cancelled");
            try{registry.replace(i,w);}
            catch(Exception error){w.remove();throw error;}
            lineup[i]=w;
        }
        GuardLabTrial test=new GuardLabTrial(player,keeper,score);
        for(int i=0;i<4;i++){
            var w=lineup[i];
            var c=app.trackResident(w);
            test.resident(w,c);
            GuardLabTrial.reseat(w,c,pads[i],GuardLabHouse.COLLARS[i]);
        }
        registry.snapshot();
        return true;
    }
    boolean enter(Player p,boolean fresh){
        if(!ready){
            p.sendMessage(failed?"야생 준비 오류가 발생했습니다. 대련장은 계속 이용할 수 있습니다.":"야생 집을 준비하고 있습니다. 잠시 후 /guard wild 를 입력하세요.");
            return false;
        }
        if(p.getWorld()!=world || fresh){
            Location landing=landing(fresh?22:5);
            if(landing==null || !p.teleport(landing)){
                p.sendMessage("집 앞에 안전하게 내릴 곳을 찾지 못했습니다.");return false;
            }
        }
        p.setGameMode(GameMode.SURVIVAL);
        return true;
    }
    private Location landing(int radius){
        Location at=GuardLabHouse.approach(world);
        for(int r=0;r<=radius;r++)for(int dx=-r;dx<=r;dx++)for(int dz=-r;dz<=r;dz++){
            if(Math.max(Math.abs(dx),Math.abs(dz))!=r)continue;
            int x=at.getBlockX()+dx,z=at.getBlockZ()+dz;
            int y=world.getHighestBlockYAt(x,z,HeightMap.OCEAN_FLOOR);
            if(y<63 || y>68)continue;
            Block below=world.getBlockAt(x,y,z);
            if(!switch(below.getType()){
                case GRASS_BLOCK,COARSE_DIRT,ANDESITE,GRAVEL,DIRT_PATH,DIRT,STONE -> true;
                default -> false;
            })continue;
            if(!clear(world.getBlockAt(x,y+1,z)) || !clear(world.getBlockAt(x,y+2,z)))continue;
            Location spot=at.clone().add(dx,0,dz);
            spot.setY(y+1);
            return spot;
        }
        return null;
    }
    private boolean clear(Block block){
        return block.getType().isAir() || block.getType()==Material.SHORT_GRASS || block.getType()==Material.TALL_GRASS;
    }
}
