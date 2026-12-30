package dev.trailfang;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/**
 * Whether a hunted wolf should stand its ground.
 *
 * Compares the damage it can expect to take until the hunters are dead with the
 * health it can spend. A lone hunter normally uses the health threshold.
 * Reconsider a strong, wide pursuer after contact if a shove can cost the footing.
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
    private UUID single;
    private int count;
    private long at = -REFRESH;

    boolean leave(Companion c, Urgency.Hunt hunt) {
        long now = c.app.time;
        Mob hunter = hunt.count() == 1 ? hunt.closest() : null;
        if (hunt.count() < 2 && !exposed(c, hunter, now)) {
            this.leaving = false;
            this.single = null;
            this.count = 0;
            return false;
        }

        UUID id = hunter == null ? null : hunter.getUniqueId();
        boolean changed = id != null && !id.equals(this.single);
        if (changed || hunt.count() != this.count || now < this.at || now - this.at >= REFRESH) {
            this.single = id;
            this.count = hunt.count();
            this.at = now;
            // Armor survives a blow, but it cannot keep the wolf on a ledge.
            // For this one heavy pursuer, count only the protection usable
            // on the first blow. On normal ground the pack still gets full credit.
            List<Foe> foes = foes(c, hunt.mobs());
            double cap = hunter == null ? Double.POSITIVE_INFINITY : foes.getFirst().damage();
            this.leaving = leave(!changed && this.leaving, loss(foes, strength(c, hunt.mobs())), spare(c, cap));
        }

        return this.leaving;
    }

    boolean pursuedBy(UUID hunter) {
        return this.leaving && this.single != null && this.single.equals(hunter);
    }

    static boolean heavy(Mob mob) {
        return mob.getWidth() >= 1.2 && value(mob, Attribute.ATTACK_DAMAGE, 0) >= 7;
    }

    private static boolean exposed(Companion c, Mob mob, long now) {
        if (mob == null || mob.getTarget() != c.wolf || c.sitHome != null
                || !c.app.cfg.meleeEntry || c.app.cfg.hitboxMeshCombat || c.paused || c.transferring
                || c.diving.active || mob.getWorld() != c.wolf.getWorld()) return false;
        UUID id = mob.getUniqueId();
        // The last attacker is remembered for 80 ticks. Only use the first 40 here.
        boolean hit = id.equals(c.danger) && c.dangerUntil >= now + 40;
        if (!hit && !c.memory.recent(id, now)) return false;
        if (!heavy(mob) || mob.getHealth() <= 2 * CombatRules.estimatedHit(c)
                || !CombatRules.validMob(mob) || CombatRules.ranged(mob) || SpearSpace.armed(mob)
                || !c.free() || c.wolf.isInWater() || c.wolf.isInLava() || c.hasNearbyHostilePlayer(24)) return false;
        var at = c.wolf.getLocation();
        return at.distanceSquared(mob.getLocation()) <= 49 && EdgeEscape.exposed(at, c.wolf.isOnGround());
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
    private static double spare(Companion c, double cap) {
        double coat = 0.0;
        EntityEquipment kit = c.wolf.getEquipment();
        ItemStack body = kit == null ? null : kit.getItem(EquipmentSlot.BODY);
        double share = c.app.armor == null ? 0 : c.app.armor.share(body);
        if (share > 0) {
            coat = Math.min(Vitals.remaining(body) * Vitals.durability(body), cap * share);
            if (share < 1) coat = Math.min(coat, c.wolf.getHealth() * share / (1 - share));
        }

        return c.wolf.getHealth() + c.wolf.getAbsorptionAmount() + coat - c.maxHP() * c.app.cfg.retreat;
    }

    private static double value(LivingEntity e, Attribute type, double fallback) {
        AttributeInstance stat = e.getAttribute(type);
        return stat == null ? fallback : stat.getValue();
    }
}
