package dev.trailfang;

import java.util.*;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.TNTPrimeEvent;
import org.bukkit.event.entity.*;
import static dev.trailfang.HouseRules.Act;

/** Match explosions to the entity and person named by the server. The same
 * fuse chain can charge a household at most once, even after its wall falls. */
final class BlastEvidence implements Listener {
    static final class Cause {
        final Player actor;
        final Act act;
        final Set<UUID> decided=new HashSet<>();
        Cause(Player p,Act kind){actor=p;act=kind;}
    }
    private record Match(Cause cause,long tick){}
    private record Cover(GuardRoom room,Location seat,UUID owner,long until){}
    private final Map<Block,Match> pending=new LinkedHashMap<>();
    private final Map<Entity,Match> live=new LinkedHashMap<>();
    private final Map<UUID,Cover> damaged=new LinkedHashMap<>();
    private final Reputation rep;
    BlastEvidence(Reputation rep){this.rep=rep;}
    private long now(){return rep.app.time;}
    private static <K,V> void put(Map<K,V> map,K key,V value){
        if(map.size()>=256 && !map.containsKey(key))map.remove(map.keySet().iterator().next());
        map.put(key,value);
    }
    static boolean recent(long tick,long now,boolean tnt){
        return tick>=0 && now>=tick && now-tick<=(tnt?101:1);
    }
    private Cause source(Entity e){
        Match hit=live.get(e);
        if(hit==null || !recent(hit.tick,now(),e instanceof TNTPrimed))return null;
        return hit.cause;
    }
    private static boolean eligible(Player p,World w){
        return p!=null && p.getWorld()==w && Reputation.actor(p);
    }
    void prime(TNTPrimeEvent e,Player p){
        if(rep.app.pets.isEmpty())return;
        Block block=e.getBlock();
        Cause cause=eligible(p,block.getWorld())?new Cause(p,Act.BLAST):null;
        if(e.getCause()==TNTPrimeEvent.PrimeCause.EXPLOSION){
            cause=source(e.getPrimingEntity());
        }
        if(cause==null || !eligible(cause.actor,block.getWorld()))return;
        put(pending,block,new Match(cause,now()));
        rep.arrival(cause.actor,null,block.getLocation().add(.5,.5,.5),Act.PRIME,new ArrayList<>(),cause);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void fuse(EntitySpawnEvent e){
        if(pending.isEmpty() || !(e.getEntity() instanceof TNTPrimed t))return;
        Match m=pending.remove(t.getLocation().getBlock());
        if(m!=null && m.tick==now() && (m.cause.act==Act.LAUNCH || t.getSource()==m.cause.actor))
            put(live,t,m);
    }
    void displace(TNTPrimed t){live.remove(t);}
    void delivered(TNTPrimed t,Cause cause){put(live,t,new Match(cause,now()));}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void hit(EntityDamageEvent e){
        if(rep.app.pets.isEmpty() || !(e.getEntity() instanceof Wolf || e.getEntity() instanceof EnderCrystal) ||
                !(e.getFinalDamage()>0) || !Double.isFinite(e.getFinalDamage()))return;
        var damage=e.getDamageSource();
        Entity direct=damage.getDirectEntity();
        if(e.getEntity() instanceof EnderCrystal crystal){
            if(!(damage.getCausingEntity() instanceof Player p) || !eligible(p,crystal.getWorld()))return;
            if(direct==p && e.getCause()==EntityDamageEvent.DamageCause.ENTITY_ATTACK ||
                    direct instanceof Projectile q && q.getShooter()==p && e.getCause()==EntityDamageEvent.DamageCause.PROJECTILE)
                put(live,crystal,new Match(new Cause(p,Act.CRYSTAL),now()));
            return;
        }
        if(!(e.getEntity() instanceof Wolf w) || !(direct instanceof TNTPrimed || direct instanceof EnderCrystal) ||
                e.getCause()!=EntityDamageEvent.DamageCause.BLOCK_EXPLOSION &&
                e.getCause()!=EntityDamageEvent.DamageCause.ENTITY_EXPLOSION)return;
        Cause c=source(direct);
        if(c==null || c.act!=Act.LAUNCH && damage.getCausingEntity()!=c.actor || !eligible(c.actor,w.getWorld()))return;
        Companion victim=rep.app.pets.get(w.getUniqueId());
        if(victim==null || victim.wolf!=w || c.decided.contains(victim.ownerId))return;
        rep.struck(c,direct.getLocation(),victim);
    }
    private void remember(Companion c,Location seat,GuardRoom room){
        put(damaged,c.wolf.getUniqueId(),new Cover(room,seat.clone(),c.ownerId,now()+1200));
    }
    GuardRoom area(Companion c,Location seat,GuardRoom current){
        if(current.intact())return current;
        Cover old=damaged.get(c.wolf.getUniqueId());
        return old!=null && now()<=old.until && old.owner.equals(c.ownerId) &&
                old.seat.getWorld()==seat.getWorld() && old.seat.distanceSquared(seat)<=.25?old.room:current;
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void breach(org.bukkit.event.block.BlockBreakEvent e){
        if(rep.app.pets.isEmpty() || e.getBlock().getType().isAir())return;
        // Save geometry only. PropertyWatch still requires a witness
        // for ordinary breaks, including the one that opened the room.
        var b=e.getBlock();
        shelter(b.getLocation().add(.5,.5,.5),List.of(b),null);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void blast(EntityExplodeEvent e){
        if(rep.app.pets.isEmpty() || e.blockList().isEmpty())return;
        shelter(e.getLocation(),e.blockList(),source(e.getEntity()));
    }
    // Stepping out of the blast must not shrink an already guarded room.
    // Only consulted after actual structural damage to this post's shelter.
    static boolean inGuardRange(double currentSq,double postSq,double radius){
        return radius>0 && (currentSq<=radius*radius || postSq<=radius*radius);
    }
    private void shelter(Location at,List<Block> blocks,Cause cause){
        var neighbors=at.getWorld().getNearbyLivingEntities(at,18,x->x instanceof Wolf);
        if(neighbors.isEmpty())return;
        var rooms=new ArrayList<GuardRoom>();
        var touched=new LinkedHashMap<UUID,List<Companion>>();
        Map<GuardRoom,Boolean> checked=new IdentityHashMap<>();
        for(var entity:neighbors){
            Companion c=rep.app.pets.get(entity.getUniqueId());
            if(c==null || c.wolf!=entity || !entity.isValid())continue;
            Location seat=Reputation.station(c);
            if(seat==null || seat.distanceSquared(at)>324)continue;
            GuardRoom current=Reputation.room(rooms,seat);
            GuardRoom room=area(c,seat,current);
            if(!room.intact() || !checked.computeIfAbsent(room,r->blocks.stream().anyMatch(r::structure)))continue;
            // Only remember an intact shelter just before its blocks are removed.
            if(room==current)remember(c,seat,room);
            if(cause==null || cause.decided.contains(c.ownerId) || !Reputation.guard(c,cause.actor) ||
                    !inGuardRange(entity.getLocation().distanceSquared(at),seat.distanceSquared(at),c.app.cfg.guardRadius))continue;
            touched.computeIfAbsent(c.ownerId,k->new ArrayList<>()).add(c);
        }
        if(!touched.isEmpty())rep.settle(cause,at,touched);
    }
    void forget(UUID id){
        live.values().removeIf(x->x.cause.actor.getUniqueId().equals(id));
        pending.values().removeIf(x->x.cause.actor.getUniqueId().equals(id));
    }
    void tick(long now){
        if(!pending.isEmpty())pending.values().removeIf(x->x.tick<now);
        if(now%10!=0)return;
        if(!live.isEmpty())live.entrySet().removeIf(e->!e.getKey().isValid() || now-e.getValue().tick>101);
        if(!damaged.isEmpty())damaged.entrySet().removeIf(e->{
            var c=rep.app.pets.get(e.getKey());
            if(c==null || now>e.getValue().until)return true;
            Location seat=Reputation.station(c);
            var old=e.getValue().seat;
            return seat==null || seat.getWorld()!=old.getWorld() || seat.distanceSquared(old)>.25;
        });
    }
}
