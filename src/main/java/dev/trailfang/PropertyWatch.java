package dev.trailfang;

import java.util.*;
import org.bukkit.*;
import org.bukkit.block.Container;
import org.bukkit.block.DoubleChest;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import static dev.trailfang.HouseRules.Act;

/** Observe completed or accepted events, without changing their results. */
final class PropertyWatch implements Listener {
    private final Reputation rep;
    private final TrailFang app;
    private record Spark(Player p,long tick){}
    private final Map<UUID,Spark> sparks=new HashMap<>();
    private record Meal(Player p,Companion c,long tick){}
    private record Skull(Player p,Location where,long tick){}
    private final Map<UUID,Meal> meals=new HashMap<>();
    private final Deque<Skull> skulls=new ArrayDeque<>();
    PropertyWatch(Reputation r){rep=r;app=r.app;}
    private static Player player(Entity e){
        if(e instanceof Projectile q && q.getShooter() instanceof Player p)return p;
        return e instanceof Player p?p:null;
    }
    private static Location storage(Inventory inv){
        if(inv==null)return null;
        var holder=inv.getHolder(false);
        return holder instanceof Container || holder instanceof DoubleChest?inv.getLocation():null;
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void open(InventoryOpenEvent e){
        if(!(e.getPlayer() instanceof Player p))return;
        var l=storage(e.getInventory());
        if(l!=null)rep.notice(p,l,Act.OPEN);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void move(InventoryClickEvent e){
        if(!(e.getWhoClicked() instanceof Player p) || e.getClickedInventory()!=e.getView().getTopInventory())return;
        Inventory inv=e.getClickedInventory();
        var l=storage(inv);
        var stack=e.getCurrentItem();
        if(l==null || stack==null || stack.isEmpty())return;
        switch(e.getAction()){
            case PICKUP_ALL,PICKUP_SOME,PICKUP_HALF,PICKUP_ONE,MOVE_TO_OTHER_INVENTORY,
                DROP_ALL_SLOT,DROP_ONE_SLOT,HOTBAR_MOVE_AND_READD,HOTBAR_SWAP,SWAP_WITH_CURSOR -> {}
            default -> {return;}
        }
        int slot=e.getSlot();
        var before=stack.clone();
        AiTimer.later(app, ()->{
            if(!p.isOnline() || p.getWorld()!=l.getWorld() || !Traversal.loaded(l))return;
            var after=inv.getItem(slot);
            if(after==null || !before.isSimilar(after) || after.getAmount()<before.getAmount())
                rep.notice(p,l,Act.TAKE);
        });
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void broken(BlockBreakEvent e){
        var b=e.getBlock();
        if(b.getType().isAir() || b.getType()==Material.SHORT_GRASS || b.getType()==Material.TALL_GRASS ||
                b.getType()==Material.FIRE || b.getType()==Material.SOUL_FIRE || b.getType()==Material.TNT)return;
        rep.notice(e.getPlayer(),b.getLocation().add(.5,.5,.5),Act.BREAK);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void bed(PlayerBedEnterEvent e){
        if(e.getBedEnterResult()==PlayerBedEnterEvent.BedEnterResult.OK)
            rep.notice(e.getPlayer(),e.getBed().getLocation(),Act.SLEEP);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void equipment(PlayerArmorStandManipulateEvent e){
        if(!e.getArmorStandItem().isEmpty())rep.notice(e.getPlayer(),e.getRightClicked().getLocation(),Act.EQUIP);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void frame(HangingBreakByEntityEvent e){
        var p=player(e.getRemover());
        if(p!=null)rep.notice(p,e.getEntity().getLocation(),Act.FRAME);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void item(EntityDamageByEntityEvent e){
        if(!(e.getEntity() instanceof ItemFrame f) || f.getItem().isEmpty() || f.isFixed())return;
        var p=player(e.getDamager());
        if(p!=null)rep.notice(p,f.getLocation(),Act.FRAME);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void pour(PlayerBucketEmptyEvent e){
        switch(e.getBucket()){
            case LAVA_BUCKET -> rep.notice(e.getPlayer(),e.getBlock().getLocation(),Act.LAVA);
            case WATER_BUCKET,POWDER_SNOW_BUCKET,COD_BUCKET,SALMON_BUCKET,PUFFERFISH_BUCKET,
                    TROPICAL_FISH_BUCKET,AXOLOTL_BUCKET,TADPOLE_BUCKET ->
                rep.notice(e.getPlayer(),e.getBlock().getLocation(),Act.FLOOD);
            default -> {}
        }
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void ignite(BlockIgniteEvent e){
        if(e.getPlayer()!=null)rep.notice(e.getPlayer(),e.getBlock().getLocation().add(.5,.5,.5),Act.FIRE);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void placed(BlockPlaceEvent e){
        if(!e.canBuild() || app.pets.isEmpty())return;
        var b=e.getBlockPlaced();
        if(b.getType()==Material.TNT)rep.notice(e.getPlayer(),b.getLocation().add(.5,.5,.5),Act.TNT);
        if(b.getType()==Material.WITHER_SKELETON_SKULL || b.getType()==Material.WITHER_SKELETON_WALL_SKULL){
            while(skulls.size()>=64)skulls.removeFirst();
            skulls.addLast(new Skull(e.getPlayer(),b.getLocation(),app.time));
        }
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void prime(TNTPrimeEvent e){
        rep.blast.prime(e,player(e.getPrimingEntity()));
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void spawn(CreatureSpawnEvent e){
        if(e.getSpawnReason()!=CreatureSpawnEvent.SpawnReason.BUILD_WITHER || !(e.getEntity() instanceof Wither))return;
        var b=e.getLocation();
        for(var it=skulls.descendingIterator();it.hasNext();){
            Skull s=it.next();
            var a=s.where;
            if(a.getWorld()!=b.getWorld() || !HouseRules.skull(a.getBlockX()-b.getBlockX(),
                    a.getBlockY()-b.getBlockY(),a.getBlockZ()-b.getBlockZ(),app.time-s.tick))continue;
            it.remove();
            rep.notice(s.p,b,Act.WITHER);
            return;
        }
    }

    // Merely carrying or releasing a creature never identifies its igniter.
    // Pair the exact entity, hand item and accepted ignition in the same tick.
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void spark(PlayerInteractEntityEvent e){
        Entity mob=e.getRightClicked();
        if(app.pets.isEmpty() || !(mob instanceof SulfurCube || mob instanceof Creeper))return;
        Player p=e.getPlayer();
        var item=p.getInventory().getItem(e.getHand()).getType();
        if((item==Material.FLINT_AND_STEEL || item==Material.FIRE_CHARGE) && Reputation.actor(p))
            sparks.put(mob.getUniqueId(),new Spark(p,app.time));
    }
    private void lit(Entity mob,Act act){
        var spark=sparks.remove(mob.getUniqueId());
        if(spark!=null && spark.tick==app.time && spark.p.getWorld()==mob.getWorld() &&
                spark.p.getLocation().distanceSquared(mob.getLocation())<=25)
            rep.notice(spark.p,mob.getLocation(),act);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void cube(io.papermc.paper.event.entity.EntityIgniteEvent e){
        if(e.getEntity() instanceof SulfurCube)lit(e.getEntity(),Act.CUBE);
        if(e.getEntity() instanceof Creeper)lit(e.getEntity(),Act.CREEPER);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void igniteCreeper(com.destroystokyo.paper.event.entity.CreeperIgniteEvent e){
        if(e.isIgnited())lit(e.getEntity(),Act.CREEPER);
    }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void offer(PlayerInteractEntityEvent e){
        if(!(e.getRightClicked() instanceof Wolf w))return;
        Companion c=app.pets.get(w.getUniqueId());
        Player p=e.getPlayer();
        if(c==null || c.wolf!=w || c.ownerId.equals(p.getUniqueId()) || w.getHealth()>=c.maxHP() ||
                !w.isBreedItem(p.getInventory().getItem(e.getHand())) || !Reputation.actor(p))return;
        meals.put(w.getUniqueId(),new Meal(p,c,app.time));
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void heal(EntityRegainHealthEvent e){
        if(!(e.getEntity() instanceof Wolf w) || e.getAmount()<=0 ||
                e.getRegainReason()!=EntityRegainHealthEvent.RegainReason.EATING)return;
        Meal meal=meals.remove(w.getUniqueId());
        if(meal==null || meal.c.wolf!=w || meal.tick!=app.time)return;
        double before=w.getHealth();
        AiTimer.later(app, ()->{
            if(w.isValid() && w.getHealth()>before)rep.feed(meal.c,meal.p);
        });
    }

    private static final class Chase {
        final Creeper mob;
        final Player p;
        final long start;
        final Location from,runner;
        int samples;
        boolean outside,entered;
        Location entry;
        Chase(Creeper c,Player player,long t){
            mob=c;p=player;start=t;from=c.getLocation();runner=p.getLocation();
        }
    }
    private final Map<UUID,Chase> paths=new LinkedHashMap<>();
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void target(EntityTargetLivingEntityEvent e){
        if(!(e.getEntity() instanceof Creeper c))return;
        UUID id=c.getUniqueId();
        paths.remove(id);
        if(!(e.getTarget() instanceof Player p) || app.pets.isEmpty() || !Reputation.actor(p))return;
        if(paths.size()>=128)paths.remove(paths.keySet().iterator().next());
        paths.put(id,new Chase(c,p,app.time));
    }
    void forget(UUID id){
        sparks.values().removeIf(x->x.p.getUniqueId().equals(id));
        meals.values().removeIf(x->x.p.getUniqueId().equals(id));
        skulls.removeIf(x->x.p.getUniqueId().equals(id));
        paths.values().removeIf(x->x.p.getUniqueId().equals(id));
    }
    void expire(long t){
        sparks.values().removeIf(x->x.tick<t);
        meals.values().removeIf(x->x.tick<t);
        skulls.removeIf(x->x.tick<t-2);
    }
    void pursuit(long t,List<GuardRoom> rooms){
        if(paths.isEmpty())return;
        for(var it=paths.entrySet().iterator();it.hasNext();){
            var item=it.next();
            Chase h=item.getValue();var c=h.mob;Player p=h.p;
            if(!c.isValid() || c.isDead() || c.getTarget()!=p || c.getWorld()!=h.from.getWorld() ||
                    c.getWorld()!=p.getWorld() || !Reputation.actor(p) || c.isIgnited()){
                it.remove();continue;
            }
            if(t-h.start>160){item.setValue(new Chase(c,p,t));continue;}
            var a=p.getLocation();var b=c.getLocation();
            double gap=a.distance(b);
            if(gap>18 || !c.hasLineOfSight(p)){item.setValue(new Chase(c,p,t));continue;}
            h.samples++;
            if(rooms.isEmpty()){h.outside=true;continue;}
            boolean done=false;
            for(var r:rooms){
                if(!r.inside(a) || r.inside(h.runner) || r.inside(h.from))continue;
                if(!r.inside(b)){
                    if(h.outside && !h.entered){h.entered=true;h.entry=a;}
                    continue;
                }
                if(HouseRules.led(h.samples,t-h.start,Math.sqrt(OwnerIntent.horizontalSquared(a,h.runner)),
                        Math.sqrt(OwnerIntent.horizontalSquared(b,h.from)),h.entered && r.inside(h.entry),true,gap)){
                    rep.notice(p,b,Act.LURE);done=true;break;
                }
            }
            if(done)it.remove();
            else if(!h.entered)h.outside=true;
        }
    }
}
