package lab;

import java.lang.reflect.*;
import java.util.*;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.*;
import org.bukkit.persistence.PersistentDataType;

/** Local fixture only. Forget the current participant for this household.
 * The ordinary TrailFang server has no test commands or special owner IDs. */
final class GuardLabTrial {
    private final UUID visitor,owner;
    private final Set<UUID> seen=new HashSet<>();
    private final Map<?,?> damaged;
    private static Object read(Object o,String name)throws ReflectiveOperationException{
        Field f=(o instanceof Class<?> c?c:o.getClass()).getDeclaredField(name);
        f.setAccessible(true);
        return f.get(o);
    }
    private static Method method(Class<?> type,String name,Class<?>... args)throws ReflectiveOperationException{
        var m=type.getDeclaredMethod(name,args);m.setAccessible(true);return m;
    }
    GuardLabTrial(Player player,UUID keeper,Method score)throws ReflectiveOperationException{
        visitor=player.getUniqueId();owner=keeper;
        Class<?> rep=score.getDeclaringClass();
        Object live=read(rep,"live");
        Map<?,?> covers=null;
        // Releases through 3.35.8 have no pre-breach room memory.
        if(Arrays.stream(rep.getDeclaredFields()).anyMatch(f->f.getName().equals("blast")))
            covers=(Map<?,?>)read(read(live,"blast"),"damaged");
        damaged=covers;
        Object key=method(rep,"pair",Player.class,UUID.class).invoke(null,player,keeper);
        Object book=method(rep,"book",Player.class).invoke(live,player);
        var storage=(NamespacedKey)read(live,"key");
        var save=method(book.getClass(),"save");
        var visit=((Map<?,?>)read(live,"visits")).remove(key);
        if(visit!=null){
            Object nudge=read(visit,"nudge");
            if(nudge!=null)method(nudge.getClass(),"finish").invoke(nudge);
        }
        if(((Map<?,?>)read(book,"entries")).remove(keeper)!=null){
            String remaining=(String)save.invoke(book);
            var pdc=player.getPersistentDataContainer();
            if(remaining.isEmpty())pdc.remove(storage);
            else pdc.set(storage,PersistentDataType.STRING,remaining);
        }
        if((int)score.invoke(null,player,keeper)!=0)throw new IllegalStateException("Household score did not reset");
    }
    static void reseat(Wolf w,Object c,org.bukkit.Location spot,org.bukkit.DyeColor collar)throws ReflectiveOperationException{
        w.setTarget(null);w.setAngry(false);w.setAggressive(false);
        // Native retaliation and panic can otherwise immediately undo a
        // brand new test's sit order after a hit in the previous trial.
        Object wolf=w.getClass().getMethod("getHandle").invoke(w);
        Class<?> living=Class.forName("net.minecraft.world.entity.LivingEntity",false,wolf.getClass().getClassLoader());
        living.getMethod("setLastHurtByMob",living).invoke(wolf,(Object)null);
        w.setKiller(null);
        method(c.getClass(),"disengage").invoke(c);
        method(c.getClass(),"clearTactics").invoke(c);
        if(!w.teleport(spot))throw new IllegalStateException("Resident teleport cancelled");
        w.setVelocity(new org.bukkit.util.Vector());
        w.setFallDistance(0);w.setFireTicks(0);w.setFreezeTicks(0);
        w.setRemainingAir(w.getMaximumAir());w.setNoDamageTicks(0);
        w.setCollarColor(collar);
        w.setHealth(w.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH).getValue());
        var gear=w.getEquipment();
        var body=org.bukkit.inventory.EquipmentSlot.BODY;
        var coat=gear.getItem(body);
        if(coat.isEmpty())gear.setItem(body,new org.bukkit.inventory.ItemStack(org.bukkit.Material.WOLF_ARMOR));
        else if(coat.getType()==org.bukkit.Material.WOLF_ARMOR && coat.getItemMeta() instanceof org.bukkit.inventory.meta.Damageable meta){
            meta.setDamage(0);coat.setItemMeta(meta);gear.setItem(body,coat);
        }
        method(c.getClass(),"reSitAtHome").invoke(c);
        // sitIdle clears the destination, but an interrupted flee can
        // leave the old movement timer on an otherwise fresh resident.
        var motion=read(c,"motion");
        for(String name:List.of("evading","fleeUntil","nextEscape")){
            var f=motion.getClass().getDeclaredField(name);f.setAccessible(true);
            if(f.getType()==boolean.class)f.setBoolean(motion,false);else f.setLong(motion,0);
        }
        // Paper 26.4 PathNavigation.stop() drops the current path but
        // a queued recompute can still reuse a pre-reset destination.
        // Only clear these fields once, on the four private test residents.
        var navigation=wolf.getClass().getMethod("getNavigation").invoke(wolf);
        var path=Class.forName("net.minecraft.world.entity.ai.navigation.PathNavigation",false,wolf.getClass().getClassLoader());
        var pending=path.getDeclaredField("hasDelayedRecomputation");
        var target=path.getDeclaredField("targetPos");
        pending.setAccessible(true);target.setAccessible(true);
        pending.setBoolean(navigation,false);target.set(navigation,null);
        // Only repeat the order for an already-seated wolf that lacked it.
        if(!(boolean)wolf.getClass().getMethod("isOrderedToSit").invoke(wolf))w.setSitting(true);
    }
    void resident(Wolf w,Object c)throws ReflectiveOperationException{
        if(!owner.equals(w.getOwnerUniqueId()) || !seen.add(w.getUniqueId()))return;
        if(damaged!=null)damaged.remove(w.getUniqueId());
        var g=read(c,"grudge");
        boolean changed=((Set<?>)read(g,"foes")).remove(visitor);
        for(String name:List.of("hostileUntil","wary","suspectHits"))
            changed|=((Map<?,?>)read(g,name)).remove(visitor)!=null;
        if(visitor.equals(read(g,"last"))){
            method(g.getClass(),"resetHits").invoke(g);changed=true;
        }
        if(changed)method(c.getClass(),"saveGrudge").invoke(c);
        if(w.getTarget() instanceof Player p && visitor.equals(p.getUniqueId())){
            w.setTarget(null);
            if(w.getTarget()==null)w.setAngry(false);
        }
    }
}
