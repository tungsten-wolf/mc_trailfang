package dev.trailfang;

import io.papermc.paper.event.block.BlockBreakProgressUpdateEvent;
import java.util.*;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.util.BoundingBox;

/** Keep the short link between a miner and the feet the wolf just moved.
 * Neither an arm swing nor a cancelled break is a reputation event. */
final class FootingWatch implements Listener {
    private final Reputation rep;
    private final Map<UUID,Dig> cuts=new LinkedHashMap<>();
    private record Dig(Block block,Material type,long until,Set<UUID> pets){}
    // Crack stages need not arrive on every tick. With the wrong tool
    // even the next tenth of a block can take several hundred ticks.
    static int patience(float speed){
        if(!Float.isFinite(speed) || speed<=0)return 40;
        return Math.clamp((long)Math.ceil(.11/speed)+10,40,660);
    }
    private void remember(Player p,Block b,Set<UUID> pets,long t){
        long until=t+patience(b.getBreakSpeed(p));
        cuts.put(p.getUniqueId(),new Dig(b,b.getType(),until,pets));
        for(UUID id:pets){
            var c=rep.app.pets.get(id);
            if(c!=null)Pack.state(c).seat.delay(b,until);
        }
    }
    FootingWatch(Reputation rep){this.rep=rep;}
    static boolean touches(BoundingBox paw,BoundingBox part){
        return Math.abs(part.getMaxY()-paw.getMinY())<.025 &&
                part.getMaxX()>paw.getMinX()+1.e-5 && part.getMinX()<paw.getMaxX()-1.e-5 &&
                part.getMaxZ()>paw.getMinZ()+1.e-5 && part.getMinZ()<paw.getMaxZ()-1.e-5;
    }
    private Set<UUID> above(Block b){
        return above(b,null);
    }
    private Set<UUID> above(Block b,Player miner){
        Set<UUID> pets=new LinkedHashSet<>();
        if(rep.app.pets.isEmpty() || b.isLiquid() || b.getType().isAir())return pets;
        var center=b.getLocation().add(.5,1,.5);
        for(var entity:b.getWorld().getNearbyLivingEntities(center,1.25,1.6,1.25,e->e instanceof Wolf)){
            var c=rep.app.pets.get(entity.getUniqueId());
            if(c==null || c.wolf!=entity || entity.isInsideVehicle())continue;
            if(miner!=null && c.grudge.foes.contains(miner.getUniqueId()) && !c.ownerId.equals(miner.getUniqueId()) &&
                    (c.wolf.getTarget()==miner || c.wolf.getTarget()==null) &&
                    Math.abs(entity.getY()-center.getY())<.03 && Traversal.footing(b)){
                // A threatened connector is grounds to leave, not to award
                // an UNDERMINE penalty. Only physical contact counts below.
                Pack.role(miner,c.ownerId).split.signal(center,rep.app.time);
            }
            if(!entity.isOnGround())continue;
            var paws=entity.getBoundingBox();
            for(var box:b.getCollisionShape().getBoundingBoxes()){
                if(touches(paws,box.clone().shift(b.getX(),b.getY(),b.getZ()))){
                    pets.add(entity.getUniqueId());break;
                }
            }
        }
        return pets;
    }
    private void cue(Block b,Set<UUID> pets,long t){
        for(var id:pets){
            var c=rep.app.pets.get(id);
            if(c==null)continue;
            if (c.sitHome != null || c.wolf.isSitting()) Pack.state(c).seat.mining(c,b,t);
            if(c.wolf.getTarget() instanceof Player p)CrackingFloor.warn(c,b,p,pets,t);
        }
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void start(BlockDamageEvent e){
        if(rep.app.pets.isEmpty())return;
        var id=e.getPlayer().getUniqueId();
        forget(id);
        Block b=e.getBlock();
        var pets=above(b,e.getPlayer());
        if(pets.isEmpty())return;
        long t=rep.app.time;
        if(cuts.size()>=128)forget(cuts.keySet().iterator().next());
        cue(b,pets,t);
        remember(e.getPlayer(),b,pets,t);
        if (!e.getInstaBreak()) signal(e.getPlayer(), cuts.get(id), false);
    }
    // The same collision boxes identify a seated sentry and a standing companion.
    // A stranger needs a real crack. A tap from the owner is enough.
    private void signal(Player miner, Dig d, boolean cracked) {
        for (var id : d.pets) {
            var c = rep.app.pets.get(id);
            if (c != null && (cracked || c.ownedBy(miner))) StepAside.mined(c, miner, d.block, d.until);
        }
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void crack(BlockBreakProgressUpdateEvent e){
        if(cuts.isEmpty() || !(e.getEntity() instanceof Player p) || !(e.getProgress()>0))return;
        var id=p.getUniqueId();
        Dig d=cuts.get(id);
        if(d==null || !e.getBlock().equals(d.block) || d.type!=e.getBlock().getType())return;
        remember(p,d.block,d.pets,rep.app.time);
        signal(p, cuts.get(id), true);
    }
    private static void cancelSplit(Player player,Block b){
        var roles=Pack.roles.get(player);
        if(roles!=null)for(var role:roles.values())role.split.cancel(b);
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void abort(BlockDamageAbortEvent e){
        UUID id=e.getPlayer().getUniqueId();
        cancelSplit(e.getPlayer(),e.getBlock());
        Dig d=cuts.get(id);
        if(d!=null && e.getBlock().equals(d.block))forget(id);
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void broken(BlockBreakEvent e){
        if(rep.app.pets.isEmpty() && cuts.isEmpty())return;
        Block b=e.getBlock();
        Player p=e.getPlayer();
        Dig d=cuts.get(p.getUniqueId());
        if(d!=null && d.block.equals(b))forget(p.getUniqueId());
        if(e.isCancelled()){cancelSplit(p,b);return;}
        if(b.getType().isAir())return;
        long t=rep.app.time;
        var pets=above(b);
        if(!pets.isEmpty())cue(b,pets,t);
        if(d!=null && d.block.equals(b) && d.type==b.getType() && t<=d.until)
            pets.addAll(d.pets);
        if(!cuts.isEmpty())cuts.values().removeIf(other->other.block.equals(b));
        if(pets.isEmpty() || !Reputation.actor(p))return;
        var site=b.getLocation().add(.5,1,.5);
        Map<UUID,List<Companion>> groups=new LinkedHashMap<>();
        for(var id:pets){
            var c=rep.app.pets.get(id);
            if(c==null || c.wolf.getWorld()!=site.getWorld() || !Reputation.guard(c,p) ||
                    c.wolf.getLocation().distanceSquared(site)>16)continue;
            groups.computeIfAbsent(c.ownerId,key->new ArrayList<>()).add(c);
        }
        if(!groups.isEmpty())rep.respond(p,site,HouseRules.Act.UNDERMINE,groups);
    }
    void forget(UUID id){
        Dig d=cuts.remove(id);
        if(d==null)return;
        for(var pet:d.pets){
            var c=rep.app.pets.get(pet);
            if(c!=null) {
                Pack.state(c).seat.end(d.block,rep.app.time);
                if (c.aside != null && c.aside.matches(id, d.block)) {
                    c.aside.release(c);
                    c.aside = null;
                }
            }
        }
    }
    void tick(long now){
        if(cuts.isEmpty())return;
        for(Iterator<Map.Entry<UUID,Dig>> it=cuts.entrySet().iterator();it.hasNext();){
            var row=it.next();Dig d=row.getValue();
            if(now<=d.until){
                if(now%10!=0)continue;
                var p=rep.app.getServer().getPlayer(row.getKey());
                if(p!=null && !p.isDead() && p.getWorld()==d.block.getWorld() &&
                        p.getLocation().distanceSquared(d.block.getLocation())<=100 &&
                        d.block.getWorld().isChunkLoaded(d.block.getX()>>4,d.block.getZ()>>4) &&
                        d.block.getType()==d.type)continue;
            }
            it.remove();
            for(var id:d.pets){
                var c=rep.app.pets.get(id);
                if(c!=null)Pack.state(c).seat.end(d.block,now);
            }
        }
    }
}
