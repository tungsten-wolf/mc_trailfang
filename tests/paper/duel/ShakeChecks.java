package probe;

import com.destroystokyo.paper.entity.ai.VanillaGoal;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Wolf;
import org.bukkit.inventory.ItemStack;

/** Real water contact, real shake animation. Only the probe reads the
 * animation flag. Neither the wolf's velocity nor its AI is scripted. */
public final class ShakeChecks extends DuelChecks {
    private int contact, started, shaking, moved, delay, fighting, stop, pause, landed, missed;
    private Location last;
    private double travel, contactX, contactZ;
    private boolean flat;
    private boolean lip() {
        return scene.endsWith("lip") || scene.endsWith("opposite") || scene.endsWith("away");
    }
    private boolean pool() { return scene.endsWith("bank") || scene.endsWith("turn") || scene.endsWith("pool"); }

    @Override void prepare() {
        resetScene();
        contact=started=delay=landed=-1;
        shaking=moved=fighting=stop=pause=missed=0;
        travel=0; last=null;
        if (!flat) {
            fill(-16,16,FLOOR,FLOOR+4,-12,12,Material.AIR);
            fill(-16,16,FLOOR-2,FLOOR-1,-12,12,Material.GRASS_BLOCK);
            flat=true;
        }
        fill(-16,16,FLOOR-1,FLOOR-1,-10,10,Material.GRASS_BLOCK);
        if(lip())fill(-15,15,FLOOR-1,FLOOR-1,1,10,Material.WATER);
        if(pool())fill(scene.endsWith("pool")?-1:2,12,FLOOR-1,FLOOR-1,-9,9,Material.WATER);
        if(scene.contains("drop"))fill(1,2,FLOOR-2,FLOOR-1,-9,9,Material.AIR);
        if(scene.contains("wall"))fill(-2,-2,FLOOR,FLOOR+1,-4,4,Material.STONE);
        fill(-6,-4,FLOOR,FLOOR,-1,1,Material.WATER);
        enemy.bukkit.getInventory().setItemInMainHand(ItemStack.of(Material.DIAMOND_SWORD));
        pack.add(world.spawn(new Location(world,-4.5,FLOOR,lip()?1.255:.5),Wolf.class,w->{
            w.setAdult();w.setTamed(true);w.setOwner(Bukkit.getOfflinePlayer(guardOwner));w.setSitting(true);
            if(scene.startsWith("rush") || scene.startsWith("aiwk"))w.addScoreboardTag("trailfang.rush");
            if(scene.startsWith("aiwk"))w.addScoreboardTag("trailfang.learned");
            w.getAttribute(Attribute.MAX_HEALTH).setBaseValue(120);w.setHealth(120);
        }));
        if(!scene.endsWith("sit"))
            Bukkit.getMobGoals().removeGoal(pack.getFirst(),VanillaGoal.SIT_WHEN_ORDERED_TO);
    }

    @Override void play() throws Exception {
        Wolf w=pack.getFirst();
        var a=w.getLocation();
        if(t==4)fill(-9,-1,FLOOR,FLOOR,-4,4,Material.AIR);
        if(t==10 && scene.contains("wall"))fill(-2,-2,FLOOR,FLOOR+1,-4,4,Material.STONE);
        owner.place(-11,FLOOR,-7,true);
        boolean bank=pool() && (!scene.endsWith("turn") || t<29);
        boolean clash=scene.endsWith("clash");
        boolean close=scene.contains("near") || clash;
        boolean calm=scene.endsWith("sit");
        boolean face=scene.contains("face") || close || bank;
        double x=close?-1.5:scene.endsWith("pool")?.5:bank?3.5:
                scene.endsWith("turn")?.5:scene.contains("drop")?5.5:2.5;
        if(lip()) {
            face=!scene.endsWith("away");
            x=-4.5+(scene.endsWith("opposite")?-1.85:1.85);
        }
        if(clash && contact<0){
            contactX=a.getX()+2.52;
            contactZ=a.getZ();
        }
        enemy.place(clash?contactX:x,bank?FLOOR-.4:FLOOR,clash?contactZ:lip()?-1.04:.5,!bank);
        enemy.look(face?a.clone().add(0,.42,0):new Location(world,14,FLOOR,.5));
        if(calm && t==11)w.setSitting(true);
        if(t==12 && !calm && !clash)engage();
        if(t==28 && scene.endsWith("soaked")) {
            int i=a.getBlockX(),j=a.getBlockZ();
            fill(i-1,i+1,FLOOR,FLOOR,j-1,j+1,Material.WATER);
        }
        if(t==32 && scene.endsWith("soaked"))fill(-16,16,FLOOR,FLOOR,-12,12,Material.AIR);
        boolean shakingNow=(boolean)field(w.getClass().getMethod("getHandle").invoke(w),"isShaking");
        if(clash && t>=12 && contact<0 && shakingNow) {
            engage();
            var eye=enemy.bukkit.getEyeLocation();
            var ray=world.rayTrace(eye,eye.getDirection(),3,FluidCollisionMode.NEVER,true,0,pack::contains);
            if(ray==null || ray.getHitEntity()!=w)throw new IllegalStateException("Missed clash");
            new io.papermc.paper.event.player.PlayerArmSwingEvent(enemy.bukkit,
                    org.bukkit.inventory.EquipmentSlot.HAND).callEvent();
            double before=w.getHealth();
            enemy.bukkit.attack(w);
            if(w.getHealth()>=before)throw new IllegalStateException("No clash damage");
            contact=t;
        }
        boolean combat=w.getTarget()==enemy.bukkit && !w.isSitting();
        // Avoid crediting displacement during the original impulse.
        if(clash && (contact<0 || t-contact<11 || !w.isOnGround()))combat=false;
        if(shakingNow && w.isInWater())throw new IllegalStateException("Shake did not cancel on re-entry");
        if(calm && combat)throw new IllegalStateException("Sitting guard acquired a target");
        if(shakingNow){
            if(started<0)started=t;
            shaking++;
            if(combat) {
                fighting++;
                double step=last==null?0:Math.hypot(a.getX()-last.getX(),a.getZ()-last.getZ());
                travel+=step;
                if(step>.035){
                    moved++;
                    if(delay<0)delay=t-12;
                    pause=0;
                }else stop=Math.max(stop,++pause);
                if(a.distanceSquared(enemy.bukkit.getLocation())>2.8 && a.distanceSquared(enemy.bukkit.getLocation())<=10.24)missed++;
            }else if(calm && last!=null && t>=12)travel+=Math.hypot(a.getX()-last.getX(),a.getZ()-last.getZ());
        }
        if(bites>0 && landed<0)landed=t-12;
        if(Boolean.getBoolean("trace") && t<59)
            log("shake "+scene+" "+t+" "+w.isInWater()+" "+w.isWet()+" "+shakingNow+" "+combat+" "+a.getX()+" "+a.getY()+" "+a.getZ()+" "+w.getPathfinder().hasPath()+" "+bites);
        last=a;
        if(a.getY()<FLOOR-1.5)fallen.add(w.getUniqueId());
        if(t>=108){
            if(started<0 || !calm && fighting==0)
                throw new IllegalStateException("No combat/animation overlap for "+scene);
            log("result "+String.join(",",scene,""+started,""+shaking,""+fighting,""+moved,""+delay,""+stop,
                ""+Math.round(travel*100),""+bites,""+landed,""+missed,""+fallen.size(),""+ports));
            if(scene.contains("wall"))fill(-2,-2,FLOOR,FLOOR+1,-4,4,Material.AIR);
            fill(1,2,FLOOR-2,FLOOR-2,-9,9,Material.GRASS_BLOCK);
            cleanUp();
        }
    }
}
