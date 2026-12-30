package probe;

import static probe.TrailChecks.*;
import java.nio.file.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.block.TrialSpawner;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason;

/** Two actual trial spawners, a regular control, and the same entities after a restart.
 * Release the spawners and the roofs before saving so the test is in daylight.
 * The only identity-bearing file stays inside the disposable server. */
final class OriginCheck implements TrailChecks.Scenario {
    static final Path IDS=Path.of("origin-check.ids");
    final TrailChecks lab;
    final World world;
    final boolean first;
    final Fake[] owners=new Fake[3];
    final Wolf[] wolves=new Wolf[3];
    final Spider[] mobs=new Spider[3];
    final int[] lock=new int[3],hit=new int[3],ports=new int[3];
    int start;
    List<String> before;
    OriginCheck(TrailChecks lab) throws Exception {
        this.lab=lab;
        world=lab.world;
        first=lab.mode.equals("place");
        if (!first) before=Files.readAllLines(IDS);
        lab.table.println("test,born,origin,daylight,lock,hit,ports");
    }
    Location at(int row,int x) {
        return new Location(world,x+.5,70,80*row+.5);
    }
    void roof(int row,Material mat) {
        floor(world,-12,31,75,row*80-22,row*80+22,mat);
    }
    void keep(int row,Spider mob) {
        if (mobs[row]!=null) throw new AssertionError("duplicate target");
        mobs[row]=mob;
        mob.setPersistent(true);
        mob.setRemoveWhenFarAway(false);
        mob.setAI(false);
        mob.setAggressive(false);
    }
    @EventHandler(ignoreCancelled=true)
    public void extra(CreatureSpawnEvent event) {
        if (event.getSpawnReason()==SpawnReason.NATURAL) event.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void spawn(TrialSpawnerSpawnEvent e) {
        var cage=e.getTrialSpawner();
        int j=cage.getZ()/80;
        if (!first || j<0 || j>1 || cage.isOminous()!=(j==1) || !(e.getEntity() instanceof Spider s))
            throw new AssertionError("trial origin "+j+" "+cage.isOminous());
        keep(j,s);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void bite(EntityDamageByEntityEvent e) {
        for (int j=0;j<3;j++) {
            if (wolves[j]!=null && wolves[j]==e.getDamager() && mobs[j]==e.getEntity()
                    && e.getFinalDamage()>0 && hit[j]==0) hit[j]=lab.tick-start;
        }
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void port(EntityTeleportEvent e) {
        for(int j=0;j<3;j++)if(wolves[j]==e.getEntity())ports[j]++;
    }
    void prepare(int j) {
        if (j==2) {
            keep(j,(Spider)world.spawnEntity(at(j,10),EntityType.SPIDER,SpawnReason.SPAWNER));
            return;
        }
        roof(j,Material.STONE);
        var block=at(j,9).getBlock();
        block.setType(Material.TRIAL_SPAWNER);
        var cage=(TrialSpawner)block.getState();
        var spider=world.createEntity(at(j,11),Spider.class);
        for(var config:List.of(cage.getNormalConfiguration(),cage.getOminousConfiguration())) {
            config.setSpawnedType(EntityType.SPIDER);
            config.addPotentialSpawn(spider.createSnapshot(),1,null);
            config.setBaseSpawnsBeforeCooldown(1);
            config.setBaseSimultaneousEntities(1);
            config.setSpawnRange(3);
        }
        if(j==1)owners[j].bukkit.addPotionEffect(new org.bukkit.potion.PotionEffect(
                org.bukkit.potion.PotionEffectType.TRIAL_OMEN,1000,0));
        cage.setRequiredPlayerRange(14);
        if (!cage.update(true,false)) throw new AssertionError("setup");
    }
    boolean save(int tick) throws Exception {
        if (tick==15) {
            world.setGameRule(GameRules.SPAWNER_BLOCKS_WORK,true);
            world.setGameRule(GameRules.SPAWN_MOBS,true);
            for (int j=0;j<3;j++) prepare(j);
        }
        if(tick%100==0 && start==0)for(int j=0;j<2;j++){
            var block=at(j,9).getBlock();
            var cage=(TrialSpawner)block.getState();
            lab.getLogger().info("CAGE "+j+" "+block.getBlockData()+" "+cage.isOminous()+" "+cage.getTrackedPlayers().size()+" "+at(j,11).getBlock().getLightLevel()+" "+cage.getNextSpawnAttempt()+" "+world.getGameTime());
        }
        if (tick>500) throw new AssertionError("no spawn "+Arrays.toString(mobs));
        if (tick<15 || Arrays.stream(mobs).anyMatch(Objects::isNull)) return false;
        for (Spider m:mobs) if (!m.isValid() || m.isDead()) throw new AssertionError("despawn");
        if (start==0) {
            start=tick;
            for (int j=0;j<2;j++) {
                at(j,9).getBlock().setType(Material.AIR,false);
                roof(j,Material.AIR);
            }
            world.setGameRule(GameRules.SPAWN_MOBS,false);
        }
        if (tick-start<15) return false;
        List<String> out=new ArrayList<>();
        for (int j=0;j<3;j++) {
            Spider mob=mobs[j];
            SpawnReason reason=mob.getEntitySpawnReason();
            if (reason!=(j==2?SpawnReason.SPAWNER:SpawnReason.TRIAL_SPAWNER)) throw new AssertionError("wrong origin "+reason);
            out.add(mob.getUniqueId()+" "+reason.name());
        }
        Files.write(IDS,out);
        world.save();
        return true;
    }
    boolean load(int tick) {
        if (tick>500) throw new AssertionError("timeout "+Arrays.toString(mobs));
        if (tick<15) return false;
        if (start==0) {
            for (int j=0;j<3;j++) {
                var id=UUID.fromString(before.get(j).split(" ")[0]);
                if (!(world.getEntity(id) instanceof Spider s) || !s.isValid()) return false;
                if (s.hasAI() || s.isAggressive() || s.getTarget()!=null || s.getLocation().getBlock().getLightFromSky()<14
                        || s.getLocation().distanceSquared(at(j,0))>16*16) throw new AssertionError("control "+j);
                mobs[j]=s;
            }
            start=tick;
            for(int j=0;j<3;j++) wolves[j]=lab.wolf(owners[j].bukkit,at(j,1),false);
        }
        for(int j=0;j<3;j++) {
            if (lock[j]==0 && wolves[j].getTarget()==mobs[j]) lock[j]=tick-start;
        }
        if (tick-start<140) return false;
        for (int j=0;j<3;j++) {
            String name=j==2?"ordinary":j==1?"ominous":"normal";
            String born=before.get(j).split(" ")[1];
            lab.table.println(name+","+born+","+mobs[j].getEntitySpawnReason()+",1,"+lock[j]+","+hit[j]+","+ports[j]);
        }
        return true;
    }
    public boolean play(int t) throws Exception {
        if (t==1) for (int j=0;j<3;j++) {
            if (first)floor(world,-10,28,69,80*j-15,80*j+15,Material.STONE);
            var p=at(j,0);
            owners[j]=new Fake(new UUID(3391,j+1),"Keeper"+j,world,p.getX(),p.getY(),p.getZ());
        }
        for (var p:owners) p.tick();
        return first?save(t):load(t);
    }
}
