package probe;

import static probe.TrailChecks.*;

import java.util.*;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Wolf;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.Damageable;

/** No synthetic damage calls. Remove the platform or expose a real target to heat.
 * Compare real health, including the subsequent wolf-armor absorption step. */
final class ImpactCheck implements TrailChecks.Scenario {
    private final TrailChecks lab;
    private final World world;
    private final List<String> cases=List.of("fall","stalagmite","burn","floor");
    private final List<String> kits=List.of("none","vanilla","turtle","leather","copper","gold","chainmail",
            "iron","diamond","netherite","iron_prot","iron_feather");
    private final Map<UUID,Slot> rows=new LinkedHashMap<>();

    static final class Slot {
        final String test,kit;
        final Wolf wolf;
        final int x,z;
        int count,raw,first,loss,armor,wear,previous,after,ports;
        String cause,kind;

        Slot(String test,String kit,Wolf w,int x,int z) {
            this.test=test;
            this.kit=kit;
            wolf=w;
            this.x=x;
            this.z=z;
        }
    }
    ImpactCheck(TrailChecks lab) {
        this.lab=lab;
        world=lab.world;
        lab.table.println("test,kit,cause,kind,first,raw,armor,loss,wear,ports,hits");
    }

    @EventHandler(priority=EventPriority.LOWEST)
    public void observed(EntityDamageEvent e) {
        Slot s=rows.get(e.getEntity().getUniqueId());
        if (s==null) return;
        if (s.count++==0) {
            s.first=lab.tick;
            s.cause=e.getCause().name();
            s.kind=e.getDamageSource().getDamageType().getKey().getKey();
            s.raw=q(e.getDamage());
            s.previous=q(s.wolf.getHealth());
        }
    }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void port(EntityTeleportEvent e) {
        Slot s=rows.get(e.getEntity().getUniqueId());
        if (s!=null) s.ports++;
    }

    void setup() throws Exception {
        floor(world,-3,38,69,-8,11,Material.STONE);
        for (int j=0;j<cases.size();j++) {
            String test=cases.get(j);
            int z=j*4-4;
            int y=j==0?83:j==1?76:70;
            if (y>70) floor(world,-3,38,y-1,z-1,z+1,Material.STONE);
            for (int i=0;i<kits.size();i++) {
                int x=3*i;
                if (j==1) {
                    var spike=Bukkit.createBlockData("minecraft:pointed_dripstone[vertical_direction=up,thickness=tip,waterlogged=false]");
                    world.getBlockAt(x,70,z).setBlockData(spike,false);
                }
                Wolf w=lab.wolf(Bukkit.getOfflinePlayer(new UUID(1391+j,i+1)),new Location(world,x+.5,y,z+.5),true);
                String k=kits.get(i);
                var body=(ItemStack)call(field(app(),"armor"),"createByKey",k.split("_")[0]);
                if (k.endsWith("_prot")) body.addUnsafeEnchantment(Enchantment.PROTECTION,4);
                if (k.endsWith("_feather")) body.addUnsafeEnchantment(Enchantment.FEATHER_FALLING,4);
                if (i>0 && body.isEmpty()) throw new AssertionError(k);
                w.getEquipment().setItem(EquipmentSlot.BODY,body,true);
                rows.put(w.getUniqueId(),new Slot(test,k,w,x,z));
            }
        }
    }

    void expose(Slot s) throws Exception {
        Wolf w=s.wolf;
        if (s.count!=0 || w.isDead() || !w.isValid() || state(w)==null || !w.isOnGround()) throw new AssertionError("setup "+s.kit+" "+s.test);
        s.armor=q(w.getAttribute(Attribute.ARMOR).getValue());
        if (s.kit.equals("vanilla") && s.armor!=11000 || s.kit.startsWith("iron") && s.armor!=15000) throw new AssertionError("armor");
        switch(s.test) {
            case "fall","stalagmite" -> world.getBlockAt(s.x,s.test.equals("fall")?82:75,s.z).setType(Material.AIR,false);
            case "floor" -> world.getBlockAt(s.x,69,s.z).setType(Material.MAGMA_BLOCK,false);
            case "burn" -> w.setFireTicks(40);
        }
    }

    public boolean play(int time) throws Exception {
        if (time==1) setup();
        if (time==28) for (Slot s:rows.values()) expose(s);
        for (Slot s:rows.values()) {
            if (s.first==0 || s.first==time || s.after!=0) continue;
            s.after=time;
            Wolf w=s.wolf;
            if (s.first<28 || s.count!=1 || s.ports!=0 || w.isDead() || !w.isValid()) throw new AssertionError("bad hit "+s.test+" "+s.kit);
            var body=w.getEquipment().getItem(EquipmentSlot.BODY);
            s.loss=s.previous-q(w.getHealth());
            s.wear=body.isEmpty()?(s.kit.equals("none")?0:-1):body.getItemMeta() instanceof Damageable d?d.getDamage():0;
            lab.table.println(s.test+","+s.kit+","+s.cause+","+s.kind+","+s.first+","+s.raw+","+s.armor+","
                    +s.loss+","+s.wear+","+s.ports+","+s.count);
            w.remove();
        }
        if (time>=110) throw new AssertionError("missing hits "+rows.values().stream().filter(s->s.after==0).map(s->s.test+"/"+s.kit).toList());
        return rows.values().stream().allMatch(s->s.after>0);
    }
}
