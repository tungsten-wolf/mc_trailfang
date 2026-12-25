package dev.trailfang;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;

/**
 * A stranger who walls a guard in, or who kills it with lava, sand or water, never strikes it. So no rule about blows
 * sees it, and once the walls stand no other guard does either. The walls themselves are the attack: the guards answer
 * while the last side is still open. Anyone who may build here, a friend or a visitor beside the owner, is left alone.
 */
final class Cage implements Listener {
    /** A wall counts up to this many blocks away. Further off it is a room, not a cage. */
    static final int REACH=2;
    /** Walls belong together for this long. */
    static final int MEMORY=1200;
    /** What was poured or lit can take this long to reach the wolf. */
    private static final int HARM=6000;
    private static final int KEPT=128;

    private record Trace(Block block, Cause kind, UUID player, long tick) {}
    private enum Cause { HEAT, WATER, SOLID }
    private static final class Walls {
        final Map<Block,Long> blocks=new LinkedHashMap<>();
        UUID builder;
        long warned=-1000, answered=-1000;
    }
    private final Reputation rep;
    private final Map<UUID,Walls> cages=new HashMap<>();
    private final Deque<Trace> traces=new ArrayDeque<>();

    Cage(Reputation rep) { this.rep=rep; }

    /**
     * What the walls say. Three closed sides leave one way out, and two of them have to be the visitor's own work, so a
     * bed in a corner or a single door in a corridor means nothing.
     */
    enum Sign { NONE, WARN, CAGE }
    static Sign sign(int closed, int own) {
        if(own<2)return Sign.NONE;
        return closed>=3 ? Sign.CAGE : Sign.WARN;
    }

    private void remember(Block b, Cause kind, Player p) {
        while(traces.size()>=KEPT)traces.removeFirst();
        traces.addLast(new Trace(b,kind,p.getUniqueId(),rep.app.time));
    }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void pour(PlayerBucketEmptyEvent e) {
        if(rep.app.pets.isEmpty())return;
        if(e.getBucket()==Material.LAVA_BUCKET)remember(e.getBlock(),Cause.HEAT,e.getPlayer());
        else if(e.getBucket()!=Material.MILK_BUCKET)remember(e.getBlock(),Cause.WATER,e.getPlayer());
    }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void ignite(BlockIgniteEvent e) {
        if(e.getPlayer()!=null && !rep.app.pets.isEmpty())remember(e.getBlock(),Cause.HEAT,e.getPlayer());
    }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void placed(BlockPlaceEvent e) {
        if(!e.canBuild() || rep.app.pets.isEmpty())return;
        Block b=e.getBlockPlaced();
        Player p=e.getPlayer();
        if(!b.getType().isSolid() || !Reputation.actor(p))return;
        remember(b,Cause.SOLID,p);
        for(var entity:b.getWorld().getNearbyLivingEntities(b.getLocation().add(.5,.5,.5),REACH+1.1,2.1,REACH+1.1,x->x instanceof Wolf)) {
            Companion c=rep.app.pets.get(entity.getUniqueId());
            if(c==null || c.wolf!=entity || Reputation.station(c)==null || !Reputation.guard(c,p) ||
                    c.grudge.foes.contains(p.getUniqueId()))continue;
            build(c,p,b);
        }
    }

    private void build(Companion c, Player p, Block b) {
        long t=rep.app.time;
        Walls w=cages.computeIfAbsent(c.wolf.getUniqueId(),k->new Walls());
        if(!p.getUniqueId().equals(w.builder)) {
            w.blocks.clear();
            w.builder=p.getUniqueId();
        }
        w.blocks.values().removeIf(at->t-at>MEMORY);
        w.blocks.put(b,t);
        Location at=c.wolf.getLocation();
        int closed=0,own=0;
        for(int i=0;i<4;i++) {
            int x=i==0?1:i==1?-1:0,z=i==2?1:i==3?-1:0;
            for(int k=1;k<=REACH;k++) {
                Block side=at.getBlock().getRelative(x*k,0,z*k);
                if(!Traversal.loaded(side.getLocation()) || !stops(side,at))continue;
                closed++;
                if(w.blocks.containsKey(side))own++;
                break;
            }
        }
        switch(sign(closed,own)) {
            case CAGE -> {
                if(t-w.answered<100)return;
                w.answered=t;
                rep.struck(new BlastEvidence.Cause(p,HouseRules.Act.CAGE),at,c);
            }
            case WARN -> {
                if(t-w.warned<100 || !Reputation.witness(c,p) || rep.welcome(p,c))return;
                w.warned=t;
                Reputation.warn(c,p,t);
            }
            default -> {}
        }
    }

    private static boolean stops(Block b, Location feet) {
        for(var box:b.getCollisionShape().getBoundingBoxes())
            if(b.getY()+box.getMaxY()>feet.getY()+.6 && Math.max(box.getWidthX(),box.getWidthZ())>.9)return true;
        return false;
    }

    private static Cause kind(EntityDamageEvent.DamageCause cause) {
        return switch(cause) {
            case LAVA, FIRE, FIRE_TICK, HOT_FLOOR, CAMPFIRE -> Cause.HEAT;
            case DROWNING, FREEZE -> Cause.WATER;
            case SUFFOCATION, FALLING_BLOCK, CONTACT -> Cause.SOLID;
            default -> null;
        };
    }

    /** The nearest bucket, fire or block that a visitor left beside the wolf, whether or not a guard saw it done. */
    @EventHandler(priority=EventPriority.MONITOR)
    public void hurt(EntityDamageEvent e) {
        if(traces.isEmpty() || !(e.getEntity() instanceof Wolf wolf))return;
        Cause kind=kind(e.getCause());
        Companion c=kind==null?null:rep.app.pets.get(wolf.getUniqueId());
        if(c==null || c.wolf!=wolf || Reputation.station(c)==null)return;
        Location at=wolf.getLocation();
        long t=rep.app.time;
        double reach=kind==Cause.SOLID?2.3:kind==Cause.HEAT?4.5:6;
        for(var it=traces.descendingIterator();it.hasNext();) {
            Trace x=it.next();
            if(t-x.tick>HARM)break;
            if(x.kind!=kind || x.block.getWorld()!=at.getWorld() || x.block.getLocation().add(.5,.5,.5).distanceSquared(at)>reach*reach)continue;
            Player p=rep.app.getServer().getPlayer(x.player);
            if(p==null || p.getWorld()!=at.getWorld() || p.getLocation().distanceSquared(at)>24*24 || !Reputation.guard(c,p))continue;
            Walls w=cages.computeIfAbsent(wolf.getUniqueId(),k->new Walls());
            if(t-w.answered<100)return;
            w.answered=t;
            rep.struck(new BlastEvidence.Cause(p,HouseRules.Act.TORMENT),at,c);
            return;
        }
    }

    void forget(UUID player) {
        traces.removeIf(x->x.player.equals(player));
        cages.values().removeIf(w->player.equals(w.builder));
    }

    void tick(long t) {
        if(t%200!=0)return;
        while(!traces.isEmpty() && t-traces.getFirst().tick>HARM)traces.removeFirst();
        for(Iterator<UUID> it=cages.keySet().iterator();it.hasNext();)if(!rep.app.pets.containsKey(it.next()))it.remove();
    }
}
