package probe;

import static probe.TrailChecks.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.damage.*;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Wolf;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.tag.DamageTypeTags;

/** Every built-in damage type, the same raw blow, fresh equipment each time. */
final class MineralCheck implements TrailChecks.Scenario {
    private final TrailChecks lab;
    private final List<DamageType> types=new ArrayList<>();
    private final String[] kits={"none","vanilla","turtle","leather","copper","gold","chainmail",
            "iron","diamond","netherite","iron_prot","iron_feather"};
    private final Wolf[] pack=new Wolf[kits.length];
    private Wolf current;
    private EntityDamageEvent event;
    private DamageType input;
    MineralCheck(TrailChecks lab)throws Exception{
        this.lab=lab;
        for(var f:DamageType.class.getFields())if(f.getType()==DamageType.class)
            types.add((DamageType)f.get(null));
        types.sort(Comparator.comparing(x->x.getKey().toString()));
        if(new HashSet<>(types).size()!=types.size()||types.size()<45)throw new AssertionError("registry");
        lab.table.println("kind,kit,ordinaryBypass,wolfBypass,armor,toughness,raw,healthLoss,wear,event,finalDamage,cancelled");
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void hit(EntityDamageEvent e){
        if(e.getEntity()==current)event=e;
    }
    private void dress(int i)throws Exception{
        var w=pack[i];
        if(w==null||w.isDead()||!w.isValid()){
            w=lab.wolf(Bukkit.getOfflinePlayer(new UUID(171,i+1)),new Location(lab.world,i*3+.5,70,.5),true);
            pack[i]=w;
        }
        w.setHealth(w.getAttribute(Attribute.MAX_HEALTH).getValue());
        w.setFireTicks(0);
        var body=(ItemStack)call(field(app(),"armor"),"createByKey",kits[i].split("_")[0]);
        if(kits[i].endsWith("_prot"))body.addUnsafeEnchantment(Enchantment.PROTECTION,4);
        if(kits[i].endsWith("_feather"))body.addUnsafeEnchantment(Enchantment.FEATHER_FALLING,4);
        if(i>0 && body.isEmpty())throw new AssertionError(kits[i]);
        w.getEquipment().setItem(EquipmentSlot.BODY,body,true);
    }
    public boolean play(int tick)throws Exception{
        if(tick==1){
            floor(lab.world,-2,40,69,-2,2,Material.STONE);
            for(int x=0;x<=2;x++)lab.world.getChunkAt(x,0).addPluginChunkTicket(lab);
            for(int i=0;i<pack.length;i++)dress(i);
        }
        if(tick<15)return false;
        int j=(tick-15)/5;
        if(j==types.size())return true;
        if((tick-15)%5==0){
            input=types.get(j);
            for(int i=0;i<pack.length;i++)dress(i);
        }
        if((tick-15)%5!=4)return false;
        for(int i=0;i<pack.length;i++){
            Wolf w=pack[i];
            if(state(w)==null||!w.isValid()||w.isDead())throw new AssertionError("Missing wolf "+i);
            w.setNoDamageTicks(0);
            w.setAbsorptionAmount(0);
            double hp=w.getHealth();
            double armor=w.getAttribute(Attribute.ARMOR).getValue();
            double tough=w.getAttribute(Attribute.ARMOR_TOUGHNESS).getValue();
            if(i==1 && armor!=11)throw new AssertionError("Unsynced scute armor "+armor);
            if(i>=3 && (armor>0)==Boolean.getBoolean("checks.disabled"))
                throw new AssertionError("Unsynced mineral coat "+i+" "+armor);
            current=w;
            event=null;
            w.damage(10.0,DamageSource.builder(input).build());
            current=null;
            if(event!=null && !input.equals(event.getDamageSource().getDamageType()))throw new AssertionError("type");
            ItemStack after=w.getEquipment().getItem(EquipmentSlot.BODY);
            int wear=after.isEmpty()?(i==0?0:-1):after.getItemMeta() instanceof Damageable d?d.getDamage():0;
            lab.table.println(input.getKey().getKey()+","+kits[i]+","+(DamageTypeTags.BYPASSES_ARMOR.isTagged(input)?1:0)
                    +","+(DamageTypeTags.BYPASSES_WOLF_ARMOR.isTagged(input)?1:0)+","+q(armor)+","+q(tough)
                    +",10000,"+q(hp-w.getHealth())+","+wear+","+(event==null?"none":event.getCause())+","
                    +(event==null?-1:q(event.getFinalDamage()))+","+(event!=null&&event.isCancelled()?1:0));
        }
        lab.table.flush();
        return false;
    }
}
