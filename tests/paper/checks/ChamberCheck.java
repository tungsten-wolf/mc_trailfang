package probe;

import static probe.TrailChecks.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.TrialSpawner;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityTeleportEvent;
import org.bukkit.event.entity.TrialSpawnerSpawnEvent;
import net.kyori.adventure.text.Component;

/** One real spawner. The remaining lanes isolate origin, visibility, range
 * and protection rules by specifying Paper's reason at spawn time. */
final class ChamberCheck implements TrailChecks.Scenario {
    private static final String[] TESTS={"live","day","ordinary","regular","other","flee","beyond","wall","pet","named","breeze","skeleton",
            "ordinary28","trial28","ordinary42","trial42","trial48","trial49","start31","start40"};
    private final TrailChecks lab;
    private final World world;
    private int lane=-1,opened,lock,held,bit,ports,real,firstLock,passed,far,late;
    private Fake player,other;
    private Mob target;
    private Wolf wolf;
    private String test;
    private TrialSpawner cage;
    private int chase,hitsAfter;
    private double peak;
    ChamberCheck(TrailChecks lab){
        this.lab=lab;
        this.world=lab.world;
        lab.table.println("test,origin,real,lock,firstLock,held,hit,peak,ports,beyond32,late,passed,hitsAfter");
    }
    @EventHandler(ignoreCancelled=true)
    public void extras(org.bukkit.event.entity.CreatureSpawnEvent e){
        if(e.getSpawnReason()==SpawnReason.NATURAL) e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void natural(TrialSpawnerSpawnEvent e){
        if("live".equals(test)&&target==null && e.getEntity() instanceof Mob m){
            real++;
            target=m;
            m.setAI(false);
        }
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void hurt(EntityDamageByEntityEvent e){
        if(e.getEntity()==target&&e.getDamager()==wolf&&e.getFinalDamage()>0){
            bit++;
            if(passed>0)hitsAfter++;
        }
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void port(EntityTeleportEvent e){
        if(e.getEntity()==wolf)ports++;
    }
    private Location where(int x){return new Location(world,x+.5,70,.5);}
    private void wall(Material m){
        for(int y=70;y<=74;y++)floor(world,6,6,y,-9,9,m);
    }
    private void setup(int time)throws Exception{
        test=TESTS[lane];
        opened=time;
        lock=held=bit=ports=real=firstLock=passed=far=late=0;
        peak=hitsAfter=0;
        chase=test.startsWith("trial")||test.startsWith("ordinary")&&!test.equals("ordinary")
                ?Integer.parseInt(test.substring(test.length()-2)):0;
        wolf=lab.wolf(player.bukkit,where(1),false);
        target=null;
        if(test.equals("live")){
            world.setGameRule(GameRules.SPAWNER_BLOCKS_WORK,true);
            world.setGameRule(GameRules.SPAWN_MOBS,true);
            floor(world,-10,30,75,-20,20,Material.STONE);
            var block=world.getBlockAt(9,70,0);
            block.setType(Material.TRIAL_SPAWNER);
            cage=(TrialSpawner)block.getState();
            cage.getNormalConfiguration().setSpawnedType(EntityType.SPIDER);
            var spider=world.createEntity(where(11),Spider.class);
            cage.getNormalConfiguration().addPotentialSpawn(spider.createSnapshot(),1,null);
            cage.getNormalConfiguration().setBaseSpawnsBeforeCooldown(1);
            cage.getNormalConfiguration().setBaseSimultaneousEntities(1);
            cage.getNormalConfiguration().setSpawnRange(3);
            cage.setRequiredPlayerRange(14);
            if(!cage.update(true,false))throw new AssertionError("trial spawner setup");
            return;
        }
        if(test.equals("wall"))wall(Material.STONE);
        SpawnReason reason=test.equals("ordinary")?SpawnReason.CUSTOM:
                test.equals("regular")||test.startsWith("ordinary")?SpawnReason.SPAWNER:SpawnReason.TRIAL_SPAWNER;
        EntityType type=chase>0?EntityType.ZOMBIE:switch(test){
            case "skeleton" -> EntityType.SKELETON;
            case "pet" -> EntityType.WOLF;
            case "breeze" -> EntityType.BREEZE;
            default -> EntityType.SPIDER;
        };
        int distance=chase>0?6:switch(test){
            case "regular","ordinary","named","pet" -> 7;
            case "start31" -> 31;
            case "start40" -> 40;
            default -> 19;
        };
        target=(Mob)world.spawnEntity(where(distance),type,reason,e->{
            var m=(Mob)e;
            m.setAI(false);
            m.setRemoveWhenFarAway(false);
            m.setAggressive(false);
            if(test.equals("named"))m.customName(Component.text("Keep"));
            if(m instanceof Wolf w){w.setTamed(true);w.setOwner(other.bukkit);w.setSitting(true);}
            if(m instanceof Skeleton sk)sk.setShouldBurnInDay(false);
            if(m instanceof Zombie zombie){zombie.setAdult();zombie.setShouldBurnInDay(false);}
        });
        if(test.equals("other"))target.setTarget(other.bukkit);
        if(chase>0){
            target.setAI(true);
            target.setTarget(player.bukkit);
        }
        if(target.getEntitySpawnReason()!=reason)throw new AssertionError("origin mismatch "+test);
    }
    public boolean play(int t)throws Exception{
        if(t==1){
            floor(world,-14,60,69,-14,14,Material.STONE);
            player=new Fake(new UUID(641,81),"Catcher",world,.5,70,.5);
            other=new Fake(new UUID(641,82),"Visitor",world,15.5,70,8.5);
            for(int x=-1;x<=3;x++)for(int z=-1;z<=0;z++)world.getChunkAt(x,z).addPluginChunkTicket(lab);
        }
        player.tick();other.tick();
        if(t<20)return false;
        if(wolf==null){
            if(t<opened)return false;
            if(++lane==TESTS.length)return true;
            setup(t);
        }
        int age=t-opened;
        if(target!=null && !target.isDead() && target.isValid()){
            if(wolf.getTarget()==target){
                lock++;
                if(firstLock==0)firstLock=age;
                if(age>=20)held++;
                if(wolf.getLocation().distance(player.bukkit.getLocation())>=32)far++;
                if(age>=65)late++;
                if(passed==0 && (test.equals("flee")||test.equals("beyond"))){
                    if(!target.teleport(where(test.equals("flee")?42:52)))throw new AssertionError("flee");
                    passed++;
                }
            }
            if(chase>0 && passed==0 && bit>0){
                // Same first bite on the same kind of zombie, then change
                // only the entity's distance. Never move the wolf.
                target.setAI(false);
                target.setVelocity(new org.bukkit.util.Vector());
                if(!target.teleport(where(chase)))throw new AssertionError("move "+test);
                passed++;
            }
            peak=Math.max(peak,wolf.getLocation().distance(player.bukkit.getLocation()));
        }
        if(chase>0){
            if(age<280&&hitsAfter==0)return false;
            if(passed==0)throw new AssertionError("No initial bite in "+test+" lock="+lock+" peak="+peak);
        }else if(age<(test.equals("live")?320:test.equals("flee")||test.equals("start31")?245:130)&&bit==0)return false;
        if(test.equals("live")){
            floor(world,-10,30,75,-20,20,Material.AIR);
            world.setGameRule(GameRules.SPAWN_MOBS,false);
        }
        if(test.equals("live") && (real!=1 || target==null || target.getEntitySpawnReason()!=SpawnReason.TRIAL_SPAWNER))
            throw new AssertionError("Actual trial block did not spawn its test mob");
        if(target==null)throw new AssertionError(test);
        lab.table.println(test+","+target.getEntitySpawnReason()+","+real+","+lock+","+firstLock+","+held+","+bit+","+q(peak)+","+ports+","+far+","+late+","+passed+","+hitsAfter);
        lab.table.flush();
        if(test.equals("live"))world.getBlockAt(9,70,0).setType(Material.AIR,false);
        if(test.equals("wall"))wall(Material.AIR);
        target.remove();wolf.remove();
        target=null;wolf=null;opened=t+6;
        return false;
    }
}
