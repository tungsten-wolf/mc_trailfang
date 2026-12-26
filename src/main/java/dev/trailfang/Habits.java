package dev.trailfang;

import java.util.*;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.PlayerInteractEvent;
import io.papermc.paper.event.player.PlayerArmSwingEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.util.Vector;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;

/** Observations belong to one owner and one confirmed opponent. No persistence,
 * hostility, estimates across an occlusion, or access to player input packets. */
final class Habits {
    private long seen=-9999,back=-9999,turned=-9999,jump=-9999,jumpHit=-9999,
            placed=-9999,hit=-9999,shore=-9999,swing=-9999,other=-9999;
    private int bouts,jumps,builds,focus,steps;
    private double dx,dz,dy,heading;
    private boolean airborne,wet,closing;
    private Location previous,exit,block;
    private UUID victim;
    private int turn;
    private Vector buildStep;
    private Material supply;

    // Paper's ground flag by itself is not reliable evidence of a jump.
    // Require a matching measured rise and separate attack events as well.
    @SuppressWarnings("deprecation")
    void observe(Player p,Location at,Vector front,boolean water,long t) {
        if(t==seen)return;
        long elapsed=t-seen;
        boolean track=previous!=null && elapsed>0 && elapsed<=2 && previous.getWorld()==at.getWorld()
                && previous.distanceSquared(at)<=2.25*elapsed*elapsed;
        if(!track) {
            if(elapsed>100 || elapsed<0 || previous!=null && previous.getWorld()!=at.getWorld()) {
                bouts=jumps=focus=builds=0;
                victim=null;exit=block=null;buildStep=null;
                shore=jumpHit=placed=hit=swing=other=back=-9999;
            }
            steps=0;dx=dz=dy=0;turned=jump=-9999;closing=false;
        } else {
            double oldX=dx,oldZ=dz;
            dx=(at.getX()-previous.getX())/elapsed;
            dz=(at.getZ()-previous.getZ())/elapsed;
            dy=(at.getY()-previous.getY())/elapsed;
            double speed=Math.hypot(dx,dz);
            double yaw=Math.IEEEremainder(at.getYaw()-heading,360);
            if(Math.abs(yaw)>56 && Math.abs(at.getPitch())<82) {turned=t;turn=yaw>0?1:-1;}
            boolean retreat=!water && speed>=.075 && speed<=.38 &&
                    dx*front.getX()+dz*front.getZ() < -speed*.65;
            if(retreat && !closing && t-back>=5)bouts=t-back>100?1:Math.min(4,bouts+1);
            // Keep a committed arc through tracking head turns only while
            // the same retreat line continues. Stop or reversal cancels it.
            boolean steady=steps>=2 && speed>=.075 && speed<=.38 && !water &&
                    oldX*dx+oldZ*dz>.91*speed*Math.hypot(oldX,oldZ) &&
                    dx*front.getX()+dz*front.getZ() < -speed*.23;
            steps=retreat || steady?Math.min(3,steps+1):0;
            closing=retreat;
            if(retreat)back=t;
            if(!airborne && !p.isOnGround() && dy>.17 && dy<.65 && !water)jump=t;
            if(wet && !water && !Puddle.deep(p)) {exit=at.clone();shore=t;}
        }
        previous=at.clone();seen=t;heading=at.getYaw();airborne=!p.isOnGround();wet=water;
    }

    Vector backstep(long t) {
        return steps>=2 && t==seen && t-turned>=2?new Vector(dx,0,dz):null;
    }

    // A repeated retreat can be recognized on the first fresh backward step.
    // A stationary target, an abrupt turn or lost sight cancels it immediately.
    Vector cutoff(Vector front,long t) {
        if(!closing || seen!=t || bouts<2 || back!=t || t-turned<3 ||
                dx*front.getX()+dz*front.getZ()>-.067)return null;
        return new Vector(dx,0,dz).multiply(Math.min(9,1.65/Math.hypot(dx,dz)));
    }
    Vector landing(long t) {
        if(seen!=t || !airborne || wet || jumps<2 || t-jumpHit>100 ||
                t-jump>11 || dy>.18 || dy<-.8 || Math.hypot(dx,dz)>.39)return null;
        return new Vector(dx,0,dz).multiply(Math.min(4,Math.max(1,11-(t-jump))));
    }
    int turning(long t) {return seen==t && t-turned<4?turn:0;}
    Location bank(long t,Location center) {
        return seen==t && wet && t-shore<90 && exit!=null && exit.getWorld()==center.getWorld() &&
                exit.distanceSquared(center)<36?exit:null;
    }
    void strike(long t) {
        if(t-seen>2 || t-jump>12 || jumpHit>=jump || !airborne)return;
        jumps=t-jumpHit>100?1:Math.min(4,jumps+1);jumpHit=t;
    }
    void hurt(UUID id,long t) {
        if(t-seen>2 || t-hit<3)return;
        strike(t);
        focus=t-hit<80 && id.equals(victim)?Math.min(4,focus+1):1;
        victim=id;hit=t;
    }
    boolean hitMate(UUID self,long now) {
        return seen==now && now>=hit && now-hit<=5 && victim!=null && !self.equals(victim);
    }
    boolean focused(UUID wolf,long t) {
        return seen==t && focus>=2 && wolf.equals(victim) && t-hit<36;
    }
    void place(Location at,Material item,long t) {
        other=t;
        if(previous==null || t-seen>1 || t-placed<3 || at.getWorld()!=previous.getWorld() || at.distanceSquared(previous)>25)return;
        builds=t-placed>80?1:Math.min(4,builds+1);placed=t;supply=item;block=at.clone();
        buildStep=new Vector(dx,0,dz);
    }
    // Only expect a new obstruction if the same movement and block-in-hand
    // are visible. Never assume an unplaced block has collision.
    int obstructed(Player p,Location center,Vector front,long t) {
        if(seen!=t || builds<2 || t-placed>=45 || block==null || block.getWorld()!=center.getWorld() ||
                buildStep.lengthSquared()<.005 || dx*buildStep.getX()+dz*buildStep.getZ()<.005 ||
                block.distanceSquared(center)>36 || supply==Material.AIR || p.getInventory().getItemInMainHand().getType()!=supply &&
                p.getInventory().getItemInOffHand().getType()!=supply)return 0;
        double lane=Hunt.across(block,center,front);
        return Math.abs(lane)<.12?0:lane>0?1:-1;
    }
    boolean miss(long now) {return seen==now && now-swing>=2 && now-swing<=6 && other<swing-1;}

    static void forget(UUID id) {
        Pack.roles.keySet().removeIf(p->p.getUniqueId().equals(id));
        for(var owners:Pack.roles.values())owners.remove(id);
    }

    /** Suppress hits, block interaction, offhand use and cancelled swings.
     * An unconfirmed swing is a short opening only in a current melee. */
    static final class Events implements Listener {
        private final TrailFang app;
        Events(TrailFang app){this.app=app;}
        private void cancel(Player p) {
            var owners=Pack.roles.get(p);
            if(owners!=null)for(var role:owners.values())role.habits.other=app.time;
        }
        @EventHandler(priority=EventPriority.MONITOR)
        public void interact(PlayerInteractEvent e) {
            if(e.getAction()!=Action.LEFT_CLICK_AIR)cancel(e.getPlayer());
        }
        @EventHandler(priority=EventPriority.MONITOR)
        public void contact(PrePlayerAttackEntityEvent e) {cancel(e.getPlayer());}
        @EventHandler(priority=EventPriority.MONITOR)
        public void hit(EntityDamageByEntityEvent e) {
            if(!(e.getDamager() instanceof Player p))return;
            cancel(p);
            var owners=Pack.roles.get(p);
            if(owners==null || e.isCancelled() || e.getCause()!=EntityDamageEvent.DamageCause.ENTITY_ATTACK)return;
            Companion pet=app.pets.get(e.getEntity().getUniqueId());
            var role=owners.get(pet==null?e.getEntity().getUniqueId():pet.ownerId);
            if(role!=null)role.habits.strike(app.time);
        }
        @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
        public void place(BlockPlaceEvent e) {
            Player p=e.getPlayer();
            var owners=Pack.roles.get(p);
            if(owners==null || !e.canBuild())return;
            Location at=e.getBlockPlaced().getLocation().add(.5,.5,.5);
            for(var role:owners.values()) {
                if(app.time-role.habits.seen>1)continue;
                for(var member:role.positions) {
                    Companion c=app.pets.get(member.id());
                    if(c==null || c.wolf.getTarget()!=p || !c.grudge.foes.contains(p.getUniqueId()) ||
                            c.wolf.getWorld()!=p.getWorld() || !c.wolf.hasLineOfSight(p))continue;
                    // A ray to the centre of a newly placed solid block
                    // would hit that very block. Stop just before its near face.
                    Vector v=c.wolf.getEyeLocation().toVector().subtract(at.toVector());
                    double scale=Math.max(Math.abs(v.getX()),Math.max(Math.abs(v.getY()),Math.abs(v.getZ())));
                    if(scale>.51 && !c.wolf.hasLineOfSight(at.clone().add(v.multiply(.51/scale))))continue;
                    role.habits.place(at,e.getItemInHand().getType(),app.time);
                    break;
                }
            }
        }
        @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
        public void swing(PlayerArmSwingEvent e) {
            Player p=e.getPlayer();
            var owners=Pack.roles.get(p);
            if(owners==null || e.getHand()!=EquipmentSlot.HAND ||
                    p.hasActiveItem() || p.isBlocking())return;
            Material item=p.getInventory().getItemInMainHand().getType();
            if(item!=Material.MACE && !item.name().endsWith("_SWORD") && !item.name().endsWith("_AXE"))return;
            Location eye=p.getEyeLocation();
            double reach=PvpManeuvers.reach(p)+1.0;
            for(var role:owners.values()) {
                Habits h=role.habits;
                if(app.time-h.seen>1 || app.time-h.swing<5)continue;
                for(var member:role.positions) {
                    Companion c=app.pets.get(member.id());
                    if(c==null || c.wolf.getTarget()!=p || c.wolf.getWorld()!=p.getWorld() ||
                            !c.grudge.foes.contains(p.getUniqueId()) || !c.wolf.hasLineOfSight(p) ||
                            c.wolf.getBoundingBox().clone().expand(.66).rayTrace(
                                    eye.toVector(),eye.getDirection(),reach)==null)continue;
                    h.swing=app.time;
                    role.concert.swing(app.time);
                    break;
                }
            }
        }
    }
}
