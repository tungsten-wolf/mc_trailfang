package dev.trailfang;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/**
 * Whether a wolf that several mobs hunt at once should stand its ground.
 *
 * Compares the damage it can expect to take until the hunters are dead with the
 * health it can spend. A lone hunter never triggers this. The ordinary health
 * threshold already covers that case.
 */
final class Odds {
    /** Hits per second that one hunter lands. It swings once a second, but knockback and movement make most miss. */
    static final double LANDED = 0.4;
    /** Damage immunity lets at most two full hits through per second. */
    static final double WINDOW = 2.0;
    /** A wolf that broke off returns only once the fight looks clearly better. */
    static final double RETURN = 0.75;
    private static final double ALLY_RANGE_SQ = 100.0;
    private static final long REFRESH = 5L;

    /** One hunter: damage per hit after the wolf's armor, and seconds one wolf needs to kill it. */
    record Foe(double damage, double seconds) {
    }

    private boolean leaving;
    private int count;
    private long at = -REFRESH;

    boolean leave(Companion c, Urgency.Hunt hunt) {
        long now = c.app.time;
        if (hunt.count() < 2) {
            this.leaving = false;
            this.count = 0;
        } else if (hunt.count() != this.count || now < this.at || now - this.at >= REFRESH) {
            this.count = hunt.count();
            this.at = now;
            this.leaving = leave(this.leaving, loss(foes(c, hunt.mobs()), strength(c, hunt.mobs())), spare(c));
        }

        return this.leaving;
    }

    static boolean leave(boolean leaving, double loss, double spare) {
        return loss > spare * (leaving ? RETURN : 1.0);
    }

    /** Damage per second while all of these hunters are alive. */
    static double incoming(List<Foe> foes) {
        double open = WINDOW;
        double sum = 0.0;
        for (Foe foe : foes.stream().sorted(Comparator.comparingDouble(Foe::damage).reversed()).toList()) {
            double rate = Math.min(LANDED, open);
            sum += rate * foe.damage;
            open -= rate;
            if (open <= 0.0) {
                break;
            }
        }

        return sum;
    }

    /** Total damage taken when the pack kills the hunters one after another, quickest first. */
    static double loss(List<Foe> foes, double strength) {
        List<Foe> left = new ArrayList<>(foes);
        left.sort(Comparator.comparingDouble(Foe::seconds));
        double sum = 0.0;
        while (!left.isEmpty()) {
            sum += incoming(left) * left.getFirst().seconds / Math.max(1.0, strength);
            left.removeFirst();
        }

        return sum;
    }

    private static List<Foe> foes(Companion c, List<Mob> mobs) {
        double armor = value(c.wolf, Attribute.ARMOR, 0.0);
        double toughness = value(c.wolf, Attribute.ARMOR_TOUGHNESS, 0.0);
        double hit = CombatRules.estimatedHit(c);
        double pause = c.app.cfg.attackTicks / 20.0;
        List<Foe> foes = new ArrayList<>(mobs.size());
        for (Mob mob : mobs) {
            double bite = Math.max(0.5, Armor.afterArmor(hit, value(mob, Attribute.ARMOR, 0.0), value(mob, Attribute.ARMOR_TOUGHNESS, 0.0)));
            double bites = Math.ceil((mob.getHealth() + mob.getAbsorptionAmount()) / bite);
            foes.add(new Foe(Armor.afterArmor(damage(mob), armor, toughness), bites * pause));
        }

        return foes;
    }

    /** Arrows, spells and fangs do not show up in the attack attribute. */
    private static double damage(Mob mob) {
        double damage = value(mob, Attribute.ATTACK_DAMAGE, 0.0);
        if (Urgency.dangerous(mob.getType(), damage)) {
            return Math.max(6.0, damage);
        }

        return CombatRules.ranged(mob) ? Math.max(4.0, damage) : damage;
    }

    /** This wolf plus nearby packmates able to fight. One busy with another enemy counts half. */
    private static double strength(Companion c, List<Mob> hunters) {
        double sum = 1.0;
        for (Companion ally : c.app.pets.values()) {
            if (ally != c
                && ally.sitHome == null
                && ally.ownerId.equals(c.ownerId)
                && ally.wolf.getWorld() == c.wolf.getWorld()
                && ally.canFight()
                && ally.wolf.getLocation().distanceSquared(c.wolf.getLocation()) <= ALLY_RANGE_SQ) {
                LivingEntity target = ally.wolf.getTarget();
                sum += target == null || hunters.contains(target) ? 1.0 : 0.5;
            }
        }

        return sum;
    }

    /** Health above the retreat threshold, plus what intact vanilla wolf armor still absorbs. */
    private static double spare(Companion c) {
        double coat = 0.0;
        EntityEquipment kit = c.wolf.getEquipment();
        ItemStack body = kit == null ? null : kit.getItem(EquipmentSlot.BODY);
        double share = c.app.armor == null ? 0 : c.app.armor.share(body);
        if (share > 0) {
            coat = Vitals.remaining(body) * Vitals.durability(body);
            if (share < 1) coat = Math.min(coat, c.wolf.getHealth() * share / (1 - share));
        }

        return c.wolf.getHealth() + c.wolf.getAbsorptionAmount() + coat - c.maxHP() * c.app.cfg.retreat;
    }

    private static double value(LivingEntity e, Attribute type, double fallback) {
        AttributeInstance stat = e.getAttribute(type);
        return stat == null ? fallback : stat.getValue();
    }
}
