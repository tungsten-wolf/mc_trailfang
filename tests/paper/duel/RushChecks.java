package probe;

import com.destroystokyo.paper.entity.ai.VanillaGoal;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Wolf;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.inventory.ItemStack;

/** Paired runs under the same sword schedule. The delayed crosshair
 * does not read the wolf's current position until the reaction time elapses. */
public final class RushChecks extends DuelChecks {
    private int chain,worst;
    private double x,z;
    @Override void prepare(){
        resetScene();
        chain=worst=close=rear=locked=aimTicks=readyTicks=0;
        firstBite=-1;
        delayed.clear();
        test=scene.substring(4);
        fill(-27,27,FLOOR,FLOOR+4,-27,27,Material.AIR);
        fill(-27,27,FLOOR-2,FLOOR-1,-27,27,Material.GRASS_BLOCK);
        x=test.equals("back")?-8:test.equals("press")?6:0;
        z=0;
        enemy.bukkit.getInventory().setItemInMainHand(ItemStack.of(Material.DIAMOND_SWORD));
        pack.add(world.spawn(new Location(world,x-6.25,FLOOR,z),Wolf.class,w->{
            if(scene.startsWith("rush"))w.addScoreboardTag("trailfang.rush");
            w.setAdult();w.setTamed(true);w.setOwner(Bukkit.getOfflinePlayer(guardOwner));w.setSitting(true);
            w.getAttribute(Attribute.MAX_HEALTH).setBaseValue(400);w.setHealth(400);
        }));
        Bukkit.getMobGoals().removeGoal(pack.getFirst(),VanillaGoal.SIT_WHEN_ORDERED_TO);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void hurt(EntityDamageByEntityEvent e){
        if(scene==null || t>=OPEN || e.getFinalDamage()<=0)return;
        if(e.getDamager()==enemy.bukkit && pack.contains(e.getEntity()))worst=Math.max(worst,++chain);
        else if(e.getEntity()==enemy.bukkit && pack.contains(e.getDamager()))chain=0;
    }
    private final java.util.ArrayDeque<Location> delayed=new java.util.ArrayDeque<>();
    private String test;
    private int firstBite,close,rear,locked,aimTicks,readyTicks;
    private double yaw,pitch;
    @Override void play() throws Exception {
        var w=pack.getFirst();
        var a=w.getLocation();
        owner.place(-12,FLOOR,-12,true);
        int now=Math.min(t,OPEN);
        if(test.equals("back"))x=Math.min(13,-8+.109*now);
        if(test.equals("side"))z=4.1*Math.sin(now*.044);
        if(test.equals("circle")){
            x=6.4*Math.sin(now*.027);
            z=6.4*(Math.cos(now*.027)-1);
        }
        if(test.equals("press"))x=Math.max(-15,6-now*.140);
        enemy.place(x,FLOOR,z,true);
        var eye=enemy.bukkit.getEyeLocation();
        var b=enemy.bukkit.getLocation();
        var head=a.clone().add(0,.42,0);
        int delay=switch(test){case "perfect" -> 0;case "fast" -> 1;case "slow" -> 5;default -> 3;};
        delayed.addLast(head);
        while(delayed.size()>delay+1)delayed.removeFirst();
        var delta=delayed.getFirst().toVector().subtract(eye.toVector());
        var look=eye.clone().setDirection(delta);
        double limit=delay==0?180:delay==1?32:14;
        if(t==0){yaw=look.getYaw();pitch=look.getPitch();}
        if(t>=OPEN || test.equals("open")){yaw=-90;pitch=0;}
        else if(test.equals("turn")){yaw=90+((t/25)%2)*180;pitch=25;}
        else {
            yaw+=Math.clamp(Math.IEEEremainder(look.getYaw()-yaw,360),-limit,limit);
            pitch+=Math.clamp(look.getPitch()-pitch,-limit,limit);
        }
        eye.setYaw((float)yaw);eye.setPitch((float)pitch);
        enemy.look(eye.clone().add(eye.getDirection().multiply(7)));
        if(t==2){engage();strikeAt=7;}
        if(t>=2 && t<OPEN) {
            var ray=world.rayTrace(eye,eye.getDirection(),3,FluidCollisionMode.NEVER,true,0,pack::contains);
            if(ray!=null && ray.getHitEntity()==w)aimTicks++;
            if(t>=strikeAt && ray!=null && ray.getHitEntity()==w)readyTicks++;
            measure();
            if(bites>0 && firstBite<0)firstBite=t;
            if(a.getY()<FLOOR-2.5)fallen.add(w.getUniqueId());
            if(a.distanceSquared(b)<=1.65*1.65) {
                close++;
                double rad=Math.toRadians(yaw);
                double dx=a.getX()-x,dz=a.getZ()-z;
                if(dx*Math.sin(rad)-dz*Math.cos(rad)>0)rear++;
                if(Math.hypot(dx-.5*Math.sin(rad),dz+.5*Math.cos(rad))<=.46)locked++;
            }
        }
        if(Boolean.getBoolean("trace") && t%2==0)trace(w);
        if(t>=310) {
            log("result "+String.join(",",scene,""+direct,""+sweep,""+bites,""+gapTicks,""+fallen.size(),""+ports,""+first,
                ""+worst,""+firstBite,""+close,""+rear,""+locked,""+aimTicks,""+readyTicks));
            cleanUp();
        }
    }
}
