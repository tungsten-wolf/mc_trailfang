package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.potion.PotionEffect;

/** Per wolf. Read only live data. No synthetic damage, effects, food or stat changes. */
final class Vitals {
    private double previous = -1, hit, burst;
    private long sample = -9999, hurt = -9999, restUntil, gearAt = -9999;
    private int heatTicks, airTicks, fallTicks, jumpTicks;
    private double armor, fraction, buffer;
    double speed, guard, weakness, exposure;
    boolean food,fragile;
    int depth,breath,soul,feather;
    boolean steps;
    void invalidate(){gearAt=-9999;}

    static Vitals of(Companion c) {
        Vitals v = Pack.state(c).vitals;
        v.read(c);
        return v;
    }

    // Measure net health loss, including environmental and non-player damage.
    // A teleport, unload or rebind cannot turn a stale observation into a hit.
    void track(Companion c) {
        long now = c.app.time;
        double health = c.wolf.getHealth();
        if (now < sample || now - sample > 8) {
            hit = burst = 0;
            hurt = -9999;
            restUntil = 0;
        } else if (previous > health + .01) {
            double lost = previous - health;
            hit = Math.max(lost, now-hurt<=28 ? hit*.82 : 0);
            burst = lost + (now-hurt<=24 ? burst*.78 : 0);
            hurt = now;
            gearAt = -9999;
        }
        previous = health;
        sample = now;
    }

    static int durability(ItemStack item) {
        return item.getItemMeta() instanceof Damageable meta && meta.hasMaxDamage() ? meta.getMaxDamage() : item.getType().getMaxDurability();
    }

    static double remaining(ItemStack item) {
        if (!(item.getItemMeta() instanceof Damageable meta) || meta.isUnbreakable()) return 1;
        int max = durability(item);
        return max<=0 ? 1 : Math.clamp(1.-(double)meta.getDamage()/max,0,1);
    }

    private static double attribute(Wolf w, Attribute type) {
        AttributeInstance a = w.getAttribute(type);
        return a == null ? 0 : a.getValue();
    }

    private void read(Companion c) {
        long now = c.app.time;
        if (gearAt == now) return;
        Wolf w = c.wolf;
        gearAt = now;
        double max = c.maxHP();
        fraction = Math.clamp(w.getHealth()/max,0,1);
        buffer = Math.clamp(w.getAbsorptionAmount()/max,0,.4);
        food = c.bag.hasFood();
        double shortage = food ? Rations.shortage(c) : 1;
        // A few pieces are not a full bag, and a wound weighs more when nothing will close it.
        double hunger = -.08+.20*shortage+.10*shortage*(1-fraction);
        EntityEquipment kit = w.getEquipment();
        ItemStack body = kit == null ? null : kit.getItem(EquipmentSlot.BODY);
        boolean dressed = body!=null && body.getType()!=Material.AIR;
        double life = dressed ? remaining(body) : 1;
        fragile=dressed && life<.14;
        // Paper exposes mineral tiers through the equipped live attributes.
        // A vanilla intact wolf coat still absorbs hits without an armor attribute.
        armor = Math.clamp(attribute(w,Attribute.ARMOR)/20. + attribute(w,Attribute.ARMOR_TOUGHNESS)/30.,0,1);
        if (dressed && body.getType()==Material.WOLF_ARMOR) armor = Math.max(armor,.48);
        armor *= Math.min(1,.15+life*4);
        heatTicks=airTicks=fallTicks=jumpTicks=0;
        double resistance=0, recovery=0, sickness=0;
        speed=1;
        weakness=0;
        for (PotionEffect effect : w.getActivePotionEffects()) {
            int ticks = effect.isInfinite() ? Integer.MAX_VALUE : effect.getDuration();
            if (ticks<5) continue;
            int level = 1+effect.getAmplifier();
            switch (effect.getType().key().value()) {
                case "fire_resistance" -> heatTicks=ticks;
                case "water_breathing", "conduit_power" -> airTicks=Math.max(airTicks,ticks);
                case "slow_falling" -> fallTicks=ticks;
                case "jump_boost" -> jumpTicks=ticks;
                case "speed" -> speed+=.20*level*Math.min(1,ticks/24.);
                case "slowness" -> speed-=.15*level*Math.min(1,ticks/24.);
                case "weakness" -> weakness=Math.min(1,.38*level);
                case "resistance" -> resistance=Math.min(.8,.20*level)*Math.min(1,ticks/24.);
                case "regeneration" -> recovery=Math.min(.13,.045*level)*Math.min(1,ticks/50.);
                case "poison", "wither" -> sickness=.13;
                default -> { }
            }
        }
        WolfGear gear=Pack.state(c).gear;
        speed=Math.clamp(speed,.35,1.8)*(1+WolfGear.sprintBonus(gear.sprint));
        depth=gear.depth;breath=gear.breath;soul=gear.soul;feather=gear.feather;
        // Assess the real step height. Sprint grants only speed.
        steps=attribute(w,Attribute.STEP_HEIGHT)>=.99999;
        guard=Math.clamp(.54*armor+.66*resistance+buffer,0,1);
        double loss = now-hurt<=32 ? Math.min(.26,burst/max*.52) : 0;
        exposure=Math.clamp(1-fraction+.13+hunger+loss+sickness+
                Math.max(0,1-speed)*.19+.07*weakness-.36*guard-recovery,0,1);
        // Arrival estimates count the ground bonus. It does not make a wolf healthier.
        speed*=1+c.motion.stride;
    }

    boolean fireproof(int eta) {return heatTicks>eta+8;}
    boolean breathing(int eta) {return airTicks>eta+8;}
    boolean gentleFall(int eta) {return fallTicks>eta+10;}
    boolean spring(int eta) {return jumpTicks>eta+6;}
    boolean wounded(long now) {return now-hurt<=28 && (fraction<.60 || exposure>.55);}
    boolean freshHit(long now) {return now-hurt<=24;}
    double readiness() {return 1-exposure+.17*guard-.15*weakness;}

    private static boolean ownerDanger(Companion c, Location here) {
        if (c.sitHome!=null) return false;
        Player p=c.owner();
        if (p==null || p.getWorld()!=here.getWorld() || p.getHealth()>8 ||
                p.getLocation().distanceSquared(here)>49) return false;
        for (Pack.History h:Pack.state(c).enemies.values())
            if (c.app.time-h.ownerHit<=24) return true;
        return false;
    }

    // The configured retreat and recovery thresholds are a floor. Extra
    // disengagement needs recent damage, not just an empty food slot.
    private long guardUntil,priorRecall;

    // CombatEvents.hurt can start a 60-tick withdrawal before the last meal is
    // eaten. Keep that particular deadline separate from any actual call.
    static void burstWithdrawal(Companion c,long until) {
        if(c.sitHome==null){c.withdraw(until);return;}
        Vitals v=Pack.state(c).vitals;
        long prior=v.guardUntil>c.app.time && c.recallUntil==v.guardUntil?v.priorRecall:c.recallUntil;
        v.guardUntil=0;
        c.withdraw(until);
        v.priorRecall=prior;
        v.guardUntil=c.recallUntil;
    }

    static void independent(Companion c,long until) {
        Pack.State state=Pack.data.get(c);
        if(state!=null && state.vitals.guardUntil>c.app.time) {
            Vitals v=state.vitals;
            v.priorRecall=Math.max(v.priorRecall,until);
        }
    }

    static boolean retreat(boolean base, Companion c) {
        Vitals v=Pack.state(c).vitals;
        long now=c.app.time;
        if(c.sitHome==null || v.guardUntil<=now)v.guardUntil=0;
        // A sentry without a usable meal has no way to end a health retreat.
        // Clear the previous meal's early retreat too. Environmental escape
        // remains a separate decision in Motion.dangers.
        if(c.sitHome!=null && !c.bag.hasFood()) {
            v.restUntil=0;
            if(v.guardUntil>now && c.recallUntil==v.guardUntil)c.recallUntil=v.priorRecall;
            v.guardUntil=0;
            if(c.pressure.fleeing(now)) c.pressure.clear();
            return false;
        }
        if ((base || v.freshHit(now)) && LastStand.holds(c)) {
            v.restUntil=0;
            return false;
        }
        if (base) {
            // A pre-emptive break above the configured threshold must not
            // strand a wolf at 49% indefinitely when it has no means to heal.
            // Crossing the real threshold restores the normal hysteresis.
            if(v.restUntil==0 || c.wolf.getHealth()<=c.maxHP()*c.app.cfg.retreat) {
                v.restUntil=0;
                return true;
            }
            if(now<v.restUntil+32 || c.bag.hasFood() || v.freshHit(now))return true;
            if(c.wolf.getHealth()/c.maxHP()<c.app.cfg.retreat+.10 &&
                    (now-v.hurt<100 || (now+c.wolf.getEntityId())%10!=0 || !Recovery.settled(c)))return true;
            v.restUntil=0;
            return false;
        }
        if (now<v.restUntil && c.retreating) return true;
        v.restUntil=0;
        if (!v.freshHit(now) || c.escape!=null || !c.free()) return false;
        v.read(c);
        double hp=c.wolf.getHealth()+c.wolf.getAbsorptionAmount();
        boolean lethal=hp<=v.hit*1.12+.5;
        if (!lethal && (v.fraction>.65 || c.restricted)) return false;
        Location at=c.wolf.getLocation();
        boolean supported=false;
        for (Companion m:c.app.pets.values()) {
            if (m!=c && m.ownerId.equals(c.ownerId) && m.wolf.getWorld()==at.getWorld() &&
                    m.canFight() && m.wolf.getLocation().distanceSquared(at)<=36 &&
                    m.wolf.getHealth()>=.52*m.maxHP()) { supported=true; break; }
        }
        boolean urgent=ownerDanger(c,at);
        // A safe recovery lane lets a vulnerable wolf peel off sooner. Do
        // not run straight into a pursuer just for a small change in risk.
        double risk=v.exposure+(supported?.06:0)-(urgent?.21:0);
        if (!lethal && (risk<.77 || v.burst<Math.max(2,c.maxHP()*.09))) return false;
        if (!lethal && !Routes.exit(c,at)) return false;
        v.restUntil=now+(lethal?32:21);
        return true;
    }
}
