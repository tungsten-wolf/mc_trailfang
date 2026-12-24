package probe;

import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.data.Levelled;
import org.bukkit.craftbukkit.entity.CraftWolf;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Wolf;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/** Equal-input water track. Real travel, fluid impulses, equipment and hits.
 * A driven wolf receives only a destination with the normal 1.0 input.
 * The separate pace track also tests normal combat goal selection. */
public final class SwimmingChecks extends DuelChecks {
    private int run;
    private Wolf wolf;
    private boolean stream, still, nativeWolf, hit, person, leave, upstream;

    @Override void prepare() {
        resetScene();
        stream = scene.contains("Flow") || scene.equals("beach");
        upstream = scene.equals("guardFlowUp");
        still = scene.contains("Idle");
        hit = scene.contains("Hit");
        person = scene.equals("player");
        leave = scene.equals("beach");
        nativeWolf = scene.startsWith("wild");
        if (++run==1) {
            fill(-30,30,FLOOR-10,FLOOR+5,-21,21,Material.AIR);
            fill(-30,30,FLOOR-10,FLOOR-1,-21,21,Material.STONE);
            fill(-28,27,FLOOR-9,FLOOR-1,-20,-5,Material.WATER);
            // The cross-current lane ends in a level dry beach.
            // Walls around the source line eliminate edge currents.
            fill(-2,-2,FLOOR,FLOOR+1,0,20,Material.STONE);
            fill(-2,8,FLOOR,FLOOR+1,-1,-1,Material.STONE);
            fill(-2,8,FLOOR,FLOOR+1,20,20,Material.STONE);
            for(int x=-1;x<=6;x++) for(int z=0;z<20;z++){
                var data=(Levelled)Material.WATER.createBlockData();
                data.setLevel(x+1);
                world.getBlockAt(x,FLOOR,z).setBlockData(data,false);
            }
        }
        owner.place(-8,FLOOR,-2,true);
        enemy.place(-18,FLOOR-2.3,-10,false);
        if(person)return;
        double x=upstream?5.5:stream?1.5:-18.5;
        double z=leave || upstream?10.5:stream?3.5:-10.5;
        var start=new Location(world,x,stream?FLOOR:FLOOR-.48,z,upstream?90F:stream && !leave?0F:-90F,0F);
        wolf=world.spawn(start,Wolf.class,w->{
            w.setAdult();
            if(nativeWolf)return;
            w.setTamed(true);
            w.setOwner(Bukkit.getOfflinePlayer(guardOwner));
            w.setSitting(false);
            if(scene.startsWith("fin")){
                var armor=ItemStack.of(Material.WOLF_ARMOR);
                armor.addUnsafeEnchantment(Enchantment.DEPTH_STRIDER,scene.equals("fin1")?1:scene.equals("fin2")?2:3);
                w.getEquipment().setItem(EquipmentSlot.BODY,armor);
            }
        });
        pack.add(wolf);
        Bukkit.getMobGoals().removeAllGoals(wolf);
    }

    @Override void play() throws Exception {
        if(person) {
            enemy.nms.setSprinting(true);
            enemy.nms.setSwimming(true);
            enemy.nms.setXRot(0);
            enemy.nms.setYRot(-90);
            enemy.nms.travel(new Vec3(0,0,.98));
        } else {
            var v=((CraftWolf)wolf).getHandle();
            var a=wolf.getLocation();
            if(t==3)Bukkit.getMobGoals().removeAllGoals(wolf);
            if(!still && !hit) {
                if(leave || upstream)v.getMoveControl().setWantedPosition(upstream?-.5:26,FLOOR,10.5,1.0);
                else if(stream)v.getMoveControl().setWantedPosition(1.5,FLOOR,18.5,1.0);
                else if(scene.equals("turn") && t>=48)v.getMoveControl().setWantedPosition(a.getX(),FLOOR,-18.5,1.0);
                else v.getMoveControl().setWantedPosition(16,FLOOR,-10.5,1.0);
            }
            if(hit) {
                enemy.place(a.getX(),FLOOR,a.getZ()-2.1,true);
                enemy.look(a.clone().add(0,.4,0));
                if(t==34)enemy.bukkit.attack(wolf);
            } else enemy.place(18,FLOOR,-1.5,true);
        }
        var actor=person?enemy.bukkit:wolf;
        var a=actor.getLocation();
        var vel=actor.getVelocity();
        log("swim "+String.join(",",scene,""+run,""+t,""+a.getX(),""+a.getY(),""+a.getZ(),
                ""+vel.getX(),""+vel.getY(),""+vel.getZ(),""+actor.isInWater(),""+actor.isOnGround(),
                ""+actor.getAttribute(Attribute.WATER_MOVEMENT_EFFICIENCY).getValue(),
                ""+actor.getAttribute(Attribute.MOVEMENT_SPEED).getValue(),
                ""+actor.getAttribute(Attribute.KNOCKBACK_RESISTANCE).getValue(),""+actor.getHealth()));
        if (t>=120) {
            if(person) {
                enemy.nms.setSwimming(false);
                enemy.nms.setSprinting(false);
            }
            log("result "+scene+","+run+","+ports);
            cleanUp();
        }
    }
}
