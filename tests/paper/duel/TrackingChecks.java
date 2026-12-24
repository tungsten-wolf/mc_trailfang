package probe;

import com.destroystokyo.paper.entity.ai.VanillaGoal;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Wolf;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.inventory.ItemStack;

/** A moving sword hand. Maintain an angular offset, correct onto
 * the wolf only at the selected distance, then turn and leave. */
public final class TrackingChecks extends DuelChecks {
    private int chain,worst,approach,ready,late;
    private double x,z;
    private boolean inside;
    private Location last;
    private boolean mirror(){return scene.equals("left") || scene.equals("clockwise");}
    private boolean circle(){return scene.equals("clockwise") || scene.equals("circle");}
    private boolean open(){return scene.equals("back") || scene.equals("turn") && t>=90;}
    @Override void prepare(){
        resetScene();
        chain=worst=approach=ready=late=0;
        inside=false;last=null;
        fill(-27,27,FLOOR,FLOOR+4,-27,27,Material.AIR);
        fill(-27,27,FLOOR-2,FLOOR-1,-27,27,Material.GRASS_BLOCK);
        x=circle()?0:scene.equals("watch")?0:-16;
        z=circle()?7:0;
        enemy.bukkit.getInventory().setItemInMainHand(ItemStack.of(Material.DIAMOND_SWORD));
        pack.add(world.spawn(new Location(world,x-5.2,FLOOR,z),Wolf.class,w->{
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
    @Override void play() throws Exception {
        var w=pack.getFirst();
        var a=w.getLocation();
        owner.place(-12,FLOOR,-12,true);
        if(t<OPEN){
            if(circle()){
                double angle=.029*t;
                x=7*Math.sin(angle);z=(mirror()?-1:1)*7*Math.cos(angle);
            } else if(!scene.equals("watch") && (!scene.equals("pause") || t<65 || t>=110)){
                x+=scene.equals("walk")?.145:.195;
                z+=(mirror()?-1:1)*.076*Math.cos(t*.041);
            }
        }
        enemy.place(x,FLOOR,z,true);
        var b=enemy.bukkit.getLocation();
        double d=a.distance(b);
        boolean turned=open() || t>=OPEN;
        boolean fire=t>=strikeAt && d<=2.35 && !turned;
        double angle=switch(scene){
            case "aim","watch" -> 0;
            case "wide" -> 32;
            default -> mirror()?-18:18;
        };
        var aim=a.clone().add(0,.42,0);
        if(turned) aim=b.clone().add(b.toVector().subtract(a.toVector()).setY(0)).add(0,1.60,0);
        else if(!fire && angle!=0) {
            double r=Math.atan2(a.getZ()-z,a.getX()-x)+Math.toRadians(angle);
            aim=b.clone().add(Math.cos(r)*d,1.62-d*.36,Math.sin(r)*d);
        }
        enemy.look(aim);
        if(t==2){engage();strikeAt=14;}
        if(t>=2 && t<OPEN) {
            var eye=enemy.bukkit.getEyeLocation();
            double dx=Math.max(0,Math.abs(eye.getX()-a.getX())-w.getWidth()*.5);
            double dz=Math.max(0,Math.abs(eye.getZ()-a.getZ())-w.getWidth()*.5);
            double dy=Math.max(0,eye.getY()-a.getY()-w.getHeight());
            boolean blade=dx*dx+dy*dy+dz*dz<=9 && w.hasLineOfSight(enemy.bukkit);
            if(blade && !inside && last!=null && last.distance(b)>d+.02 && !turned)approach++;
            inside=blade;
            if(blade && !turned && d<=1.05+(w.getWidth()+enemy.bukkit.getWidth())*.5 &&
                    (long)field(pet(w),"nextAttack")<=(long)field(fang,"time"))ready++;
            if(open() && bites==0)late++;
            if(!fire && t>=strikeAt)strikeAt=t+1;
            measure();
            last=a;
        }
        if(a.getY()<FLOOR-2.5)fallen.add(w.getUniqueId());
        if(Boolean.getBoolean("trace") && t%2==0)trace(w);
        if(t>=310) {
            log("result "+String.join(",",scene,""+direct,""+sweep,""+bites,""+gapTicks,""+fallen.size(),""+ports,""+first,
                ""+worst,""+approach,""+ready,""+late));
            cleanUp();
        }
    }
}
