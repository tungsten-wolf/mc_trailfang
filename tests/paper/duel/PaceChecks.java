package probe;

import com.destroystokyo.paper.entity.ai.VanillaGoal;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.craftbukkit.entity.CraftWolf;
import org.bukkit.entity.Wolf;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/** Compare the server's own melee goal and MoveControl with TrailFang.
 * Real physics, no outgoing hits from the runner and no movement enchantments. */
public final class PaceChecks extends DuelChecks {
    private int run;
    private boolean fixed, wild, follow, transfer, water;

    @Override boolean guarding() { return !transfer && super.guarding(); }

    @Override void prepare() {
        resetScene();
        water = scene.startsWith("water");
        fixed = scene.startsWith("input") || scene.equals("water1.0");
        wild = scene.equals("vanilla");
        transfer = scene.equals("transfer");
        follow = transfer || scene.equals("owner") || scene.equals("waterOwner");
        if (++run == 1) {
            fill(-30,30,FLOOR,FLOOR+4,-10,10,Material.AIR);
            fill(-30,30,FLOOR-2,FLOOR-1,-10,10,Material.GRASS_BLOCK);
        }
        if (water) {
            fill(-29,29,FLOOR-5,FLOOR-5,-7,7,Material.GRASS_BLOCK);
            fill(-29,29,FLOOR-4,FLOOR-1,-7,7,Material.WATER);
        }
        owner.place(-8,FLOOR,follow?.5:9,true);
        enemy.place(-16,FLOOR,follow?9:.5,true);
        enemy.bukkit.getInventory().setItemInMainHand(ItemStack.of(Material.NETHERITE_SWORD));
        int count = !fixed && scene.endsWith("4") ? 4 : 1;
        for (int i=0;i<count;i++) {
            Location start = new Location(world,-22.5-(i==3?1:0),FLOOR,.5+new double[]{0,3,-3,1.5}[i]);
            if (water) start.setY(FLOOR-.46);
            Wolf w = world.spawn(start,Wolf.class,r -> {
                r.setAdult();
                if (fixed || wild) return;
                r.setTamed(true);
                r.setOwner(follow ? owner.bukkit : Bukkit.getOfflinePlayer(guardOwner));
                r.setSitting(!follow);
                if (!Boolean.getBoolean("bare"))
                    r.getEquipment().setItem(EquipmentSlot.BODY,new ItemStack(Material.WOLF_ARMOR));
                if (scene.startsWith("rush") || scene.startsWith("learn"))
                    r.addScoreboardTag("trailfang.rush");
                if (scene.startsWith("learn")) {
                    r.addScoreboardTag("trailfang.learned");
                    if (count>1) r.addScoreboardTag("trailfang.squad");
                }
            });
            pack.add(w);
            if (fixed) Bukkit.getMobGoals().removeAllGoals(w);
            else if (!wild && !follow) Bukkit.getMobGoals().removeGoal(w,VanillaGoal.SIT_WHEN_ORDERED_TO);
        }
    }

    @Override void play() throws Exception {
        double x = .319*Math.min(t,120);
        // The owner slows down within sight of the attacker instead of
        // continuing out of the wolf's permitted pursuit radius.
        if (follow && water) owner.place(-8+.20*t,FLOOR-.55,.5,false);
        else if (transfer) owner.place(-10.5+.16*Math.min(36,t),FLOOR,2.5,true);
        else owner.place(follow?-8+x:-8,FLOOR,follow?.5:9,true);
        if (water && follow) enemy.place(-16,FLOOR,9,true);
        else if (water) enemy.place(-17,FLOOR-.55,.5,false);
        else if (transfer) enemy.place(-8+Math.max(0,t-36)*.25,FLOOR,.5,true);
        else enemy.place(-16+x,FLOOR,follow?9:.5,true);
        enemy.look(enemy.bukkit.getEyeLocation().clone().add(6,0,0));
        if ((t==2 && !fixed && !wild && !follow) || (transfer && t==36)) engage();
        for (Wolf w : pack) {
            var a = w.getLocation();
            var v = ((CraftWolf)w).getHandle();
            if (Boolean.getBoolean("bare") && !w.getEquipment().getItem(EquipmentSlot.BODY).isEmpty())
                throw new IllegalStateException("Unexpected armor on the bare track");
            if (fixed) v.getMoveControl().setWantedPosition(27,FLOOR,.5,Double.parseDouble(scene.substring(5)));
            if (wild && w.getTarget()!=enemy.bukkit) w.setTarget(enemy.bukkit);
            if (transfer) log("transfer "+run+","+t+","+(w.getTarget()==enemy.bukkit)+","+w.isSitting());
            if (Boolean.getBoolean("swimFollow")) {
                Object c = pet(w);
                Object trek = field(c,"trek"), goal = field(c,"goal");
                var status = trek.getClass().getDeclaredMethod("status");
                status.setAccessible(true);
                var rest = field(c,"rest");
                var route = field(goal,"route");
                log("swimmer "+String.join(",", ""+run,""+t,""+w.isInWater(),""+owner.bukkit.isInWater(),
                    ""+field(goal,"following"),""+field(goal,"running"),""+status.invoke(trek),
                    ""+(field(trek,"job")!=null),""+(field(route,"route")!=null),
                    ""+(field(rest,"spot")!=null),""+field(goal,"order")));
            }
            var attr = w.getAttribute(Attribute.MOVEMENT_SPEED);
            var b = follow && (!transfer || t<36) ? owner.bukkit.getLocation() : enemy.bukkit.getLocation();
            log("pace "+String.join(",",scene,""+run,""+t,""+pack.indexOf(w),""+a.getX(),""+a.getY(),
                    ""+a.getZ(),""+v.getMoveControl().getSpeedModifier(),""+attr.getValue(),""+v.getSpeed(),
                    ""+w.getPathfinder().hasPath(),""+w.isOnGround(),""+a.distance(b),""+bites,""+ports));
        }
        if (t>=121) {
            log("result "+scene+","+run+","+bites+","+ports);
            cleanUp();
        }
    }
}
