package dev.trailfang;

import io.papermc.paper.event.entity.EntityEquipmentChangedEvent;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.attribute.AttributeModifier.Operation;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/** Transient, uniquely keyed effects on the wearer. Never rewrite base
 * attributes or bake effects into an item that can be ground or upgraded. */
final class WolfGear {
    private static final NamespacedKey WALK=new NamespacedKey("trailfang","sprint_step");
    private static final NamespacedKey TOUGH=new NamespacedKey("trailfang","resistance_toughness");
    /** Cancels the item's own armor points on the wearer while mineral armor is turned off. */
    /** Turtle scute armor: 10 seconds of Water Breathing, and a little less than Depth Strider I. */
    private static final int SHELL_BREATH=200;
    private static final double SHELL_SWIM=.2;
    static final NamespacedKey SHELL=new NamespacedKey("trailfang","turtle_shell");
    static final NamespacedKey OFF=new NamespacedKey("trailfang","disabled_armor");
    // Configurable balance parameters synced from Settings (3.35.33 values, except the resistance toughness).
    static volatile boolean mineralArmorEnabled = true;
    static volatile boolean armorEnchantingEnabled = true;
    static volatile boolean customEnchantmentsEnabled = true;
    static volatile boolean unbreakingAsArmor = true;
    static volatile double biteDamageBase = 1.0;
    static volatile double biteDamagePerLevel = 0.5;
    static volatile int biteSlownessBaseTicks = 12;
    static volatile int biteSlownessPerLevelTicks = 4;
    static volatile double sprintSpeedPerLevel = 0.07;
    static volatile double resistKnockbackPerLevel = 0.20;
    static volatile double resistToughnessPerLevel = 3.0;

    static void applySettings(Settings cfg) {
        if (cfg == null) return;
        mineralArmorEnabled = cfg.mineralArmorEnabled;
        armorEnchantingEnabled = cfg.armorEnchantingEnabled;
        customEnchantmentsEnabled = cfg.customEnchantmentsEnabled;
        unbreakingAsArmor = cfg.unbreakingAsArmor;
        biteDamageBase = cfg.biteDamageBase;
        biteDamagePerLevel = cfg.biteDamagePerLevel;
        biteSlownessBaseTicks = cfg.biteSlownessBaseTicks;
        biteSlownessPerLevelTicks = cfg.biteSlownessPerLevelTicks;
        sprintSpeedPerLevel = cfg.sprintSpeedPerLevel;
        resistKnockbackPerLevel = cfg.resistanceKnockbackPerLevel;
        resistToughnessPerLevel = cfg.resistanceToughnessPerLevel;
    }

    static void resetDefaults() {
        mineralArmorEnabled = true;
        armorEnchantingEnabled = true;
        customEnchantmentsEnabled = true;
        unbreakingAsArmor = true;
        biteDamageBase = 1.0;
        biteDamagePerLevel = 0.5;
        biteSlownessBaseTicks = 12;
        biteSlownessPerLevelTicks = 4;
        sprintSpeedPerLevel = 0.07;
        resistKnockbackPerLevel = 0.20;
        resistToughnessPerLevel = 3.0;
    }

    int sprint,bite,resistance;
    int depth,breath,soul,feather;
    boolean special(){return sprint+resistance+bite>0;}
    // Armor.bonus clamps to the registered levels before adding the mineral base.
    static double biteBonus(int level){
        if(!customEnchantmentsEnabled || level<=0)return 0;
        int lvl=Math.clamp(level,1,3);
        return biteDamageBase+biteDamagePerLevel*(lvl-1);
    }
    static int biteSlowTicks(int level){
        if(!customEnchantmentsEnabled || level<=0)return 0;
        int lvl=Math.clamp(level,1,3);
        return Math.max(0,biteSlownessBaseTicks+biteSlownessPerLevelTicks*(lvl-1));
    }
    static double sprintBonus(int level){
        return customEnchantmentsEnabled?sprintSpeedPerLevel*Math.clamp(level,0,3):0;
    }
    private long next;

    static final class Changes implements Listener {
        private final TrailFang app;
        Changes(TrailFang app){this.app=app;}
        @EventHandler(priority=EventPriority.MONITOR)
        public void equip(EntityEquipmentChangedEvent e) {
            if(e.getEntity() instanceof Wolf w && e.getEquipmentChanges().containsKey(EquipmentSlot.BODY)) {
                Companion c=app.pets.get(w.getUniqueId());
                if(c!=null)Pack.state(c).gear.sync(c,true);
            }
        }
    }

    // Retain global opt-in, including its normal recovery phase. Respiration
    // unlocks the very same controller for this one wearer. It never supplies
    // unlimited air or bypasses the free, visibility or collision checks.
    static boolean dive(boolean configured,Companion c) {
        if(configured)return true;
        var w=c.wolf;
        if(!w.isInWater())return false;
        var state=Pack.data.get(c);
        if(state!=null && state.gear.breath>0 && !c.restricted && !c.transferring &&
                !c.returningHome && !c.emergencyRescue && c.app.cfg.swimSpeed>0)return true;
        if(Diving.called(c))return true;
        // If a coat broke while surfacing, allow the existing low-air
        // evacuation only. It returns before any pursuit in Diving.move.
        return c.diving.active && w.isUnderWater() &&
                Diving.needsSurface(true,Diving.unlimited(w),w.getRemainingAir(),w.getMaximumAir());
    }

    void sync(Companion c,boolean changed) {
        if(c.app.armor==null || !changed && c.app.time<next)return;
        next=c.app.time+20;
        var equipment=c.wolf.getEquipment();
        ItemStack coat=equipment==null?null:equipment.getItem(EquipmentSlot.BODY);
        int speed=0,resist=0,teeth=0,water=0,air=0,sand=0,fall=0;
        if(WolfForge.valid(c.app.armor,coat)) {
            for(var entry:coat.getEnchantments().entrySet()) {
                var key=entry.getKey().getKey();
                int level=Math.clamp(entry.getValue(),0,3);
                if(customEnchantmentsEnabled && key.equals(WolfForge.BITE))teeth=level;
                else if(customEnchantmentsEnabled && key.equals(WolfForge.SPRINT))speed=level;
                else if(customEnchantmentsEnabled && key.equals(WolfForge.RESIST))resist=level;
                else if(key.getNamespace().equals("minecraft"))switch(key.getKey()) {
                    case "depth_strider" -> water=level;
                    case "respiration" -> air=level;
                    case "soul_speed" -> sand=level;
                    case "feather_falling" -> fall=Math.clamp(entry.getValue(),0,4);
                }
            }
        }
        // It lets the wolf dive, like Respiration.
        boolean shell=shell(c.app.armor,coat);
        if(shell) {
            air=Math.max(air,1);
            // What the turtle helmet does for a player: the time runs from the moment the head goes under.
            if(!c.wolf.isUnderWater())c.wolf.addPotionEffect(new PotionEffect(PotionEffectType.WATER_BREATHING,SHELL_BREATH,0,false,false,true));
        }
        // Keep the original precedence even on items made by another plugin.
        if(teeth>0)speed=0;
        if(teeth+speed>0)resist=0;
        boolean switchKit=sprint!=speed || bite!=teeth || resistance!=resist;
        boolean routes=depth!=water || breath!=air || soul!=sand || feather!=fall;
        apply(c,speed,resist,shell);
        boolean off=c.app.armor.disabled(coat);
        cancel(c.wolf,Attribute.ARMOR,off?coat:null);
        cancel(c.wolf,Attribute.ARMOR_TOUGHNESS,off?coat:null);
        bite=teeth;resistance=resist;depth=water;breath=air;soul=sand;feather=fall;
        if(changed || switchKit || routes) {
            Pack.State s=Pack.state(c);
            s.vitals.invalidate();
            if(switchKit || routes) {
                s.stride.reset();s.next=0;
                if(c.wolf.getTarget() instanceof org.bukkit.entity.Player p) {
                    var owners=Pack.roles.get(p);
                    var role=owners==null?null:owners.get(c.ownerId);
                    if(role!=null) {
                        role.checked=c.app.time-1;
                        role.assistUntil=role.until=0;
                        role.pincer.changed(c.wolf.getUniqueId());
                    }
                }
            }
        }
    }

    static void change(AttributeInstance attr,NamespacedKey key,double value,Operation op) {
        if(attr==null)return;
        AttributeModifier prior=attr.getModifier(key);
        if(prior!=null && Math.abs(prior.getAmount()-value)<1e-8 && prior.getOperation()==op)return;
        if(prior!=null)attr.removeModifier(key);
        if(Math.abs(value)>1e-8)attr.addTransientModifier(new AttributeModifier(key,value,op,EquipmentSlotGroup.ANY));
    }

    private static void cancel(Wolf w,Attribute attribute,ItemStack coat) {
        double points=0;
        var stats=coat==null?null:coat.getItemMeta().getAttributeModifiers(attribute);
        if(stats!=null)for(AttributeModifier stat:stats)
            if(stat.getOperation()==Operation.ADD_NUMBER)points+=stat.getAmount();
        change(w.getAttribute(attribute),OFF,-points,Operation.ADD_NUMBER);
    }

    private static boolean shell(Armor armor,ItemStack coat) {
        if(!WolfForge.valid(armor,coat))return false;
        Armor.Tier tier=WolfForge.tier(armor.body(coat));
        return tier!=null && tier.aquatic();
    }

    private void apply(Companion c,int speed,int resist,boolean shell) {
        Wolf w=c.wolf;
        int effResist=customEnchantmentsEnabled?Math.clamp(resist,0,3):0;
        change(w.getAttribute(Attribute.MOVEMENT_SPEED),WolfForge.SPRINT,sprintBonus(speed),Operation.MULTIPLY_SCALAR_1);
        change(w.getAttribute(Attribute.KNOCKBACK_RESISTANCE),WolfForge.RESIST,resistKnockbackPerLevel*effResist,Operation.ADD_NUMBER);
        change(w.getAttribute(Attribute.ARMOR_TOUGHNESS),TOUGH,resistToughnessPerLevel*effResist,Operation.ADD_NUMBER);
        change(w.getAttribute(Attribute.WATER_MOVEMENT_EFFICIENCY),SHELL,shell?SHELL_SWIM:0,Operation.ADD_NUMBER);
        // Clean up this plugin's old sprint modifier on already worn
        // armor as well. Never change base height or another modifier.
        change(w.getAttribute(Attribute.STEP_HEIGHT),WALK,0,Operation.ADD_NUMBER);
        sprint=speed;
    }

    static void clear(Companion c) {
        LowStep.clear(c.wolf);
        new WolfGear().apply(c,0,0,false);
        cancel(c.wolf,Attribute.ARMOR,null);
        cancel(c.wolf,Attribute.ARMOR_TOUGHNESS,null);
    }

    // Preserve the Step.attempt hook and pass its normal jump request
    // through unchanged, independent of equipment.
    static void jump(Wolf w,boolean pressed,Companion c) {
        w.setJumping(pressed);
    }
}
