package dev.trailfang;

import io.papermc.paper.event.entity.EntityKnockbackEvent;
import io.papermc.paper.event.entity.EntityPushedByEntityAttackEvent;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.util.Vector;

/** A dispenser has no player owner. Match an accepted melee contact to
 * real knockback on the same primed entity and then to its observed travel.
 * Never infer a person from the closest player, a lever or an item in hand. */
final class LaunchedTnt implements Listener {
    private static final int LIMIT=96;
    private final Reputation rep;
    private final Map<UUID,Contact> contacts=new LinkedHashMap<>();
    private final Map<UUID,Flight> flights=new LinkedHashMap<>();
    private record Contact(Player player, TNTPrimed tnt, long tick, Location start) {}
    private static final class Flight {
        final Contact contact;
        double dx,dz;
        Location last;
        Flight(Contact c){contact=c;last=c.start;}
    }
    LaunchedTnt(Reputation rep){this.rep=rep;}
    private static <T> void remember(Map<UUID,T> entries,UUID id,T value){
        if(entries.size()>=LIMIT && !entries.containsKey(id))entries.remove(entries.keySet().iterator().next());
        entries.put(id,value);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void contact(PrePlayerAttackEntityEvent e){
        if(!(e.getAttacked() instanceof TNTPrimed tnt) || !e.willAttack() || rep.app.pets.isEmpty())return;
        Player p=e.getPlayer();
        if(!tnt.isValid() || !Reputation.actor(p) || p.getWorld()!=tnt.getWorld() ||
                p.getLocation().distanceSquared(tnt.getLocation())>100)return;
        remember(contacts,tnt.getUniqueId(),new Contact(p,tnt,rep.app.time,tnt.getLocation()));
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void push(EntityKnockbackEvent e){
        if(!(e.getEntity() instanceof TNTPrimed tnt))return;
        UUID id=tnt.getUniqueId();
        Vector v=e.getKnockback();
        if(v.getX()*v.getX()+v.getZ()*v.getZ()<1e-8)return;
        rep.blast.displace(tnt);
        Contact c=contacts.get(id);
        if(c==null || c.tnt!=tnt || c.tick!=rep.app.time ||
                !(e instanceof EntityPushedByEntityAttackEvent hit) || hit.getPushedBy()!=c.player ||
                e.getCause()!=EntityKnockbackEvent.Cause.PUSH && e.getCause()!=EntityKnockbackEvent.Cause.ENTITY_ATTACK){
            // A subsequent push from another source breaks the attribution.
            flights.remove(id);contacts.remove(id);return;
        }
        Flight f=flights.get(id);
        if(f==null || f.contact!=c){f=new Flight(c);remember(flights,id,f);}
        // Piercing weapons can apply two impulses during one contact.
        f.dx+=v.getX();f.dz+=v.getZ();
    }
    static boolean moved(double impulseX,double impulseZ,double dx,double dz){
        double impulse=impulseX*impulseX+impulseZ*impulseZ;
        double distance=dx*dx+dz*dz;
        double along=impulseX*dx+impulseZ*dz;
        return impulse>=.0025 && distance>=.0625 && along>0 && along*along>=.5*impulse*distance;
    }
    static boolean toward(double sx,double sz,double x,double z,double tx,double tz){
        double dx=x-sx,dz=z-sz;
        double gap=(tx-sx)*(tx-sx)+(tz-sz)*(tz-sz);
        double remaining=(tx-x)*(tx-x)+(tz-z)*(tz-z);
        return gap-remaining>.1 && dx*dx+dz*dz>=.0625;
    }
    static boolean incoming(double normal,double tangent){
        // Horizontal travel along an outside wall is not a hit on its face.
        return Math.abs(normal)>=.15 && Math.abs(normal)>=.10*Math.abs(tangent);
    }
    private boolean check(Flight f,long tick,List<GuardRoom> rooms,boolean exploding){
        Contact c=f.contact;
        TNTPrimed t=c.tnt;
        Player p=c.player;
        if(tick<c.tick || tick-c.tick>100 || !exploding && (!t.isValid() || t.isDead()) ||
                !Reputation.actor(p) || p.getWorld()!=c.start.getWorld() || t.getWorld()!=p.getWorld())return true;
        Location at=t.getLocation();
        if(at.distanceSquared(f.last)>64 || at.distanceSquared(c.start)>4096)return true;
        double dx=at.getX()-c.start.getX(),dz=at.getZ()-c.start.getZ();
        double vx=at.getX()-f.last.getX(),vz=at.getZ()-f.last.getZ();
        if(vx*f.dx+vz*f.dz<-.01)return true;
        if(!moved(f.dx,f.dz,dx,dz))return tick-c.tick>3 || dx*dx+dz*dz>=.0625;
        if(!exploding && at.distanceSquared(f.last)<.01)return false;
        f.last=at;
        // A valid swing that merely moved TNT away from the house
        // must never make the rescuer responsible for a later blast.
        var cause=new BlastEvidence.Cause(p,HouseRules.Act.LAUNCH);
        if(!rep.arrival(p,c.start,at,HouseRules.Act.LAUNCH,rooms,cause))return false;
        rep.blast.delivered(t,cause);
        return true;
    }
    void tick(long now){
        if(!contacts.isEmpty())contacts.values().removeIf(c->c.tick<now);
        if(flights.isEmpty())return;
        var rooms=new ArrayList<GuardRoom>();
        for(var f:List.copyOf(flights.values()))
            if(check(f,now,rooms,false))flights.remove(f.contact.tnt.getUniqueId(),f);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void explode(EntityExplodeEvent e){
        if(!(e.getEntity() instanceof TNTPrimed t))return;
        Flight f=flights.remove(t.getUniqueId());
        if(f!=null && t==f.contact.tnt)check(f,rep.app.time,new ArrayList<>(),true);
    }
    void forget(UUID player){
        contacts.values().removeIf(c->player.equals(c.player.getUniqueId()));
        flights.values().removeIf(f->player.equals(f.contact.player.getUniqueId()));
    }
}
