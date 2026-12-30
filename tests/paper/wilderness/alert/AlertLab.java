package probe;

import java.io.PrintWriter;
import java.nio.file.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/** Real melee events with one deliberate attack per post. No hostility is
 * granted by the probe. A standing post at MONITOR is not proof of intent. */
public final class AlertLab extends JavaPlugin implements Listener {
    static final List<String> CASES=List.of("armor","bare","light","hand","turned","veto","ally","online","trust","sweep","aid");
    final Map<UUID,Trial> byId=new LinkedHashMap<>();
    World world;
    PrintWriter table;
    int tick,warm;
    static Object value(Object c,String name) throws ReflectiveOperationException {
        for(Class<?> cl=c.getClass();cl!=null;cl=cl.getSuperclass()){
            try{
                var f=cl.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(c);
            } catch(NoSuchFieldException ignored) { }
        }
        throw new NoSuchFieldException(name);
    }
    @Override public void onEnable() {
        try {
            world=Bukkit.getWorlds().getFirst();
            world.setGameRule(GameRules.SPAWN_MOBS,false);
            world.setGameRule(GameRules.ADVANCE_TIME,false);
            world.setGameRule(GameRules.ADVANCE_WEATHER,false);
            world.setGameRule(GameRules.NATURAL_HEALTH_REGENERATION,false);
            world.setGameRule(GameRules.PVP,true);
            world.setTime(6000);
            world.setStorm(false);
            world.setAutoSave(false);
            table=new PrintWriter(Files.newBufferedWriter(Path.of("warning.csv")));
            table.println("test,owner,coat,sittingBefore,orderBefore,postBefore,aim,cause,raw,applied,cancelled,sittingAfter,postAfter,foeAfter,locked,hostile,hp,wear");
            Bukkit.getPluginManager().registerEvents(this,this);
            Bukkit.getScheduler().runTaskTimer(this,this::step,45,1);
        } catch(Throwable e) {fail(e);}
    }
    void fail(Throwable e) {
        getLogger().log(java.util.logging.Level.SEVERE,"ALERT_FAILED",e);
        if (table!=null) table.close();
        Bukkit.getScheduler().cancelTasks(this);Bukkit.shutdown();
    }
    @EventHandler(priority=EventPriority.LOWEST)
    public void pre(EntityDamageByEntityEvent e) {
        Trial v=byId.get(e.getEntity().getUniqueId());
        if (v==null||e.getDamager()!=v.other.bukkit)return;
        v.cause=e.getCause().name();
        v.raw=q(e.getDamage());
    }
    @EventHandler(priority=EventPriority.HIGHEST)
    public void veto(EntityDamageByEntityEvent e) {
        Trial v=byId.get(e.getEntity().getUniqueId());
        if (v!=null && v.name.equals("veto") && e.getDamager()==v.other.bukkit) e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void after(EntityDamageByEntityEvent e) {
        Trial v=byId.get(e.getEntity().getUniqueId());
        if (v==null||e.getDamager()!=v.other.bukkit)return;
        v.damage=q(e.getFinalDamage());
        v.cancelled=e.isCancelled();
    }
    static int q(double value){return (int)Math.round(value*1000);}
    final class Trial {
        final Fake owner,other;
        final Wolf wolf;
        final int z;
        final String name;
        int raw,damage,locked,hostile;
        boolean cancelled,preSit,ordered,prePost,aim,postSit,postPost,foe;
        String cause="none";
        Location at(double dx,double dz){return new Location(world,3.5+dx,70,z+.5+dz);}
        Trial(int i)throws Exception{
            z=i*24;
            name=CASES.get(i);
            for (int x=-5;x<=15;x++)for(int a=-6;a<7;a++)world.getBlockAt(x,69,z+a).setType(Material.STONE,false);
            owner=new Fake(new UUID(9454,i+1),"Holder"+i,world,12.5,70,z+.5);
            other=new Fake(new UUID(9455,i+1),"Tester"+i,world,1.5,70,z+.5);
            var blade=name.equals("hand")?Material.AIR:name.equals("light")?Material.IRON_SWORD:Material.NETHERITE_SWORD;
            other.bukkit.getInventory().setItemInMainHand(blade.isAir()?ItemStack.empty():ItemStack.of(blade));
            if (name.equals("trust")&&!Bukkit.dispatchCommand(owner.bukkit,"tf trust add "+other.bukkit.getName()))
                throw new AssertionError("trust");
            if (name.equals("ally")){
                var team=Bukkit.getScoreboardManager().getMainScoreboard().registerNewTeam("partners");
                team.addEntity(owner.bukkit);team.addEntity(other.bukkit);
            }
            wolf=world.spawn(at(0,0),Wolf.class,w->{
                w.setTamed(true);w.setAdult();w.setOwner(owner.bukkit);
                w.setHealth(w.getAttribute(Attribute.MAX_HEALTH).getValue());w.setSitting(true);
            });
            if(!name.equals("bare"))
                wolf.getEquipment().setItem(EquipmentSlot.BODY,ItemStack.of(Material.WOLF_ARMOR));
        }
        boolean post()throws Exception{return value(GuardRead.state(wolf),"sitHome")!=null;}
        boolean foe()throws Exception{
            return ((Set<?>)value(value(GuardRead.state(wolf),"grudge"),"foes")).contains(other.bukkit.getUniqueId());
        }
        void help(){
            var threat=world.spawn(at(-1.5,1.8),Zombie.class,v->{v.setShouldBurnInDay(false);v.setAI(false);});
            threat.setTarget(wolf);
            if(threat.getTarget()!=wolf)throw new AssertionError("helper target");
            other.look(threat.getLocation().add(0,1,0));
            other.bukkit.attack(threat);
            if(threat.getHealth()>=20)throw new AssertionError("no aid");
            threat.remove();
        }
        void blow()throws Exception {
            if (name.equals("online")!=(Bukkit.getPlayer(owner.bukkit.getUniqueId())!=null)) throw new AssertionError("logout");
            if(name.equals("trust")){
                Object list=value(Bukkit.getPluginManager().getPlugin("TrailFang"),"trust");
                var method=list.getClass().getDeclaredMethod("isTrusted",UUID.class,UUID.class);
                method.setAccessible(true);
                if(!(boolean)method.invoke(list,owner.bukkit.getUniqueId(),other.bukkit.getUniqueId()))throw new AssertionError("trust was not set");
            }
            if(foe()||!wolf.isSitting()||wolf.getLocation().distanceSquared(at(0,0))>.01)throw new AssertionError("start "+name);
            GuardRead.check(wolf,true,false);
            preSit=wolf.isSitting();
            var bridge=Class.forName("dev.trailfang.PlatformBridge",false,GuardRead.state(wolf).getClass().getClassLoader());
            var seated=bridge.getDeclaredMethod("orderedToSit",Wolf.class);seated.setAccessible(true);
            ordered=(boolean)seated.invoke(null,wolf);
            prePost=post();
            LivingEntity target=wolf;
            if(name.equals("sweep"))target=world.spawn(at(0,1.03),Cow.class,c->c.setAI(false));
            other.look(name.equals("turned")?at(-5,0):target.getLocation().add(0,target.getHeight()*.52,0));
            other.bukkit.setSprinting(false);
            if(other.bukkit.getAttackCooldown()<.99) throw new AssertionError("weak attack "+name);
            aim=other.bukkit.getTargetEntity(5,false)==wolf;
            if(!other.bukkit.hasLineOfSight(target)||other.bukkit.getLocation().distanceSquared(target.getLocation())>9) throw new AssertionError("reach");
            other.bukkit.attack(target);
            if(target!=wolf)target.remove();
            postSit=wolf.isSitting();
            postPost=post();
            foe=foe();
            if(!name.equals("ally") && raw<=0)throw new AssertionError("no incident "+name);
        }
        void advance(int t)throws Exception{
            if (t==21 && !name.equals("online"))owner.leave();
            if(t<21 || name.equals("online"))owner.tick();
            other.tick();
            if (t==35 && name.equals("aid"))help();
            if (t==57)blow();
            if (t>=57) {
                if (locked==0 && wolf.getTarget()==other.bukkit)locked=t-56;
                if (hostile==0 && foe())hostile=t-56;
            }
            if(t==72){
                var body=wolf.getEquipment().getItem(EquipmentSlot.BODY);
                int wear=body.isEmpty()?0:((org.bukkit.inventory.meta.Damageable)body.getItemMeta()).getDamage();
                table.println(name+","+owner.bukkit.isOnline()+","+!body.isEmpty()+","+preSit+","+ordered+","+prePost+","+aim+","
                        +cause+","+raw+","+damage+","+cancelled+","+postSit+","+postPost+","+foe+","+locked+","+hostile+","
                        +q(wolf.getHealth())+","+wear);
            }
        }
    }
    void step(){
        try {
            if(tick==0){
                if(++warm>600)throw new AssertionError("chunks");
                boolean started=true;
                for(int x=-1;x<=1;x++)for(int z=-1;z<=16;z++){
                    if(warm==1)world.setChunkForceLoaded(x,z,true);
                    if(world.getChunkAt(x,z).getLoadLevel()!=Chunk.LoadLevel.ENTITY_TICKING)started=false;
                }
                if(!started)return;
                for(int i=0;i<CASES.size();i++){
                    Trial v=new Trial(i);
                    byId.put(v.wolf.getUniqueId(),v);
                }
            }
            tick++;
            for(var v:byId.values())v.advance(tick);
            if(tick==72){
                table.close();if(table.checkError())throw new AssertionError("writing CSV");
                getLogger().info("ALERT_OK");
                Bukkit.getScheduler().cancelTasks(this);Bukkit.shutdown();
            }
        }catch(Throwable e){fail(e);}
    }
}
