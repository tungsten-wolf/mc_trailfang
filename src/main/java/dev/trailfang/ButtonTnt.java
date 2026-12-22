package dev.trailfang;

import java.util.*;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Dispenser;
import org.bukkit.block.data.type.Switch;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.GenericGameEvent;

/** A button physically mounted on a dispenser. Match a real interaction,
 * its activation, the scheduled dispense and the exact vanilla TNT spawn.
 * No redstone tracing, nearest-player guess or change to the TNT owner. */
final class ButtonTnt implements Listener {
    private record Press(Player player,Block button,Block machine,Material material,
                         BlockFace facing,long time,long tick){}
    private final Map<Block,Press> touches=new LinkedHashMap<>(),shots=new LinkedHashMap<>(),
            outlets=new LinkedHashMap<>();
    private final Reputation rep;
    ButtonTnt(Reputation rep){this.rep=rep;}
    private static void remember(Map<Block,Press> map,Block block,Press press){
        if(map.size()>=96 && !map.containsKey(block))map.remove(map.keySet().iterator().next());
        map.put(block,press);
    }
    private static Block mounted(Block b,boolean powered){
        if(!Tag.BUTTONS.isTagged(b.getType()) || !(b.getBlockData() instanceof Switch sw) ||
                sw.isPowered()!=powered)return null;
        Block base=b.getRelative(sw.getAttachedBlockFace());
        return b.getWorld().isChunkLoaded(base.getX()>>4,base.getZ()>>4)?base:null;
    }
    private static boolean connected(Press a){
        Block b=a.button,m=a.machine;
        return a.player.getWorld()==b.getWorld() && Reputation.actor(a.player) &&
                b.getWorld().isChunkLoaded(b.getX()>>4,b.getZ()>>4) &&
                a.material==b.getType() && m.equals(mounted(b,true)) && m.getType()==Material.DISPENSER &&
                m.getBlockData() instanceof Dispenser d && d.isTriggered() && d.getFacing()==a.facing;
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void press(PlayerInteractEvent e){
        if(rep.app.pets.isEmpty() || e.getAction()!=Action.RIGHT_CLICK_BLOCK || e.getClickedBlock()==null ||
                e.useInteractedBlock()==Event.Result.DENY)return;
        Block b=e.getClickedBlock(),m=mounted(b,false);
        if(m==null || m.getType()!=Material.DISPENSER || !(m.getBlockData() instanceof Dispenser d) ||
                d.isTriggered() || !Reputation.actor(e.getPlayer()))return;
        remember(touches,b,new Press(e.getPlayer(),b,m,b.getType(),d.getFacing(),b.getWorld().getGameTime(),rep.app.time));
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void activated(GenericGameEvent e){
        if(e.isAsynchronous() || touches.isEmpty() || e.getEvent()!=GameEvent.BLOCK_ACTIVATE)return;
        Press a=touches.remove(e.getLocation().getBlock());
        if(a==null || a.player!=e.getEntity() || a.time!=e.getWorld().getGameTime() ||
                a.tick!=rep.app.time || !connected(a))return;
        remember(shots,a.machine,a);
    }
    static boolean due(long press,long fire){return press>=0 && fire>=press && fire-press==4;}
    static boolean center(double x,double y,double z,int bx,int by,int bz){
        return x==bx+.5 && y==by && z==bz+.5;
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void fire(BlockDispenseEvent e){
        if(shots.isEmpty())return;
        Press a=shots.remove(e.getBlock());
        if(a==null || e.isCancelled() || e.getItem().getType()!=Material.TNT ||
                !due(a.time,a.machine.getWorld().getGameTime()) || !connected(a))return;
        // For this behaviour Paper exposes the TNT spawn point as velocity.
        var v=e.getVelocity();
        Block out=a.machine.getRelative(a.facing);
        if(center(v.getX(),v.getY(),v.getZ(),out.getX(),out.getY(),out.getZ()))remember(outlets,out,a);
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void spawn(EntitySpawnEvent e){
        if(outlets.isEmpty() || !(e.getEntity() instanceof TNTPrimed t))return;
        Block out=t.getLocation().getBlock();
        Press a=outlets.remove(out);
        if(a==null || e.isCancelled() || t.getSource()!=null || !due(a.time,t.getWorld().getGameTime()) ||
                !center(t.getX(),t.getY(),t.getZ(),out.getX(),out.getY(),out.getZ()) || !connected(a))return;
        // The existing blast handles the first proven property or wolf hit,
        // propagates the same decision through chains and drops it on a shove.
        rep.blast.delivered(t,new BlastEvidence.Cause(a.player,HouseRules.Act.LAUNCH));
    }
    void tick(long now){
        if(!touches.isEmpty())touches.values().removeIf(a->a.tick<now);
        if(!shots.isEmpty())shots.values().removeIf(a->now-a.tick>5);
        if(!outlets.isEmpty())outlets.clear();
    }
    void forget(UUID player){
        for(var map:List.of(touches,shots,outlets))map.values().removeIf(a->a.player.getUniqueId().equals(player));
    }
}
