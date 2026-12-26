package dev.trailfang;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/**
 * How a pack compares with one player, each wolf with the gear that it wears itself.
 *
 * <p>{@link Siege} asks whether a fight is worth it, {@link Exile} whether to run and how many wolves it takes.
 */
final class Might {
    private Might() {
    }

    /**
     * One wolf: its health, the damage that vanilla wolf armor takes in its place, what weakens a blow and its bite.
     * With a coat the rest of the gear only decides how fast that wears down. Once it breaks, the wolf wears nothing.
     */
    record Body(double health, double coat, double armor, double toughness, int protection, int arrows, double bite) {
        /** What is left of a blow with this raw damage. */
        double taken(Blow blow) {
            double damage = Armor.afterArmor(blow.raw, this.armor, this.toughness);
            return Math.max(0.5, damage * (1 - 0.04 * Math.min(20, this.protection + (blow.arrow ? this.arrows : 0))));
        }

        /** Blows until it is dead, the worse of the two kinds. */
        double lasts(Blow held, Blow seen) {
            double worst = this.lasts(held);
            return seen == null ? worst : Math.min(worst, this.lasts(seen));
        }

        private double lasts(Blow blow) {
            if (this.coat <= 0) return this.health / this.taken(blow);
            return this.coat / Math.ceil(this.taken(blow)) + this.health / Math.max(0.5, blow.raw);
        }

        /** The same wolf when it has recovered. */
        Body healed(double full) {
            return new Body(Math.max(full, this.health), this.coat, this.armor, this.toughness, this.protection, this.arrows, this.bite);
        }
    }

    /** Damage before anything that the wolf wears. */
    record Blow(double raw, boolean arrow) {
    }

    /** The opponent: health and what weakens a bite. */
    record Foe(double health, double armor, double toughness, int protection) {
        static Foe of(Player p, double health) {
            int guard = 0;
            for (ItemStack piece : p.getInventory().getArmorContents()) if (piece != null) guard += piece.getEnchantmentLevel(Enchantment.PROTECTION);
            return new Foe(health, stat(p, Attribute.ARMOR), stat(p, Attribute.ARMOR_TOUGHNESS), guard);
        }

        double bitten(double bite) {
            return Math.max(0.05, Armor.afterArmor(bite, this.armor, this.toughness) * (1 - 0.04 * Math.min(20, this.protection)));
        }
    }

    /** This wolf as it is now. */
    static Body body(Companion c) {
        ItemStack item = c.wolf.getEquipment().getItem(EquipmentSlot.BODY);
        double health = c.wolf.getHealth() + c.wolf.getAbsorptionAmount(), bite = CombatRules.estimatedHit(c);
        // The game counts unbreaking here as on a tool: on average each point of damage is spent once in level + 1 times.
        double coat = item != null && item.getType() == Material.WOLF_ARMOR ? Vitals.remaining(item) * Vitals.durability(item) * (1 + item.getEnchantmentLevel(Enchantment.UNBREAKING)) : 0;
        boolean counts = item != null && !item.isEmpty() && !c.app.armor.disabled(item);
        return new Body(health, coat, stat(c.wolf, Attribute.ARMOR), stat(c.wolf, Attribute.ARMOR_TOUGHNESS),
            counts ? item.getEnchantmentLevel(Enchantment.PROTECTION) : 0, counts ? 2 * item.getEnchantmentLevel(Enchantment.PROJECTILE_PROTECTION) : 0, bite);
    }

    /** One that is born to this wolf, once it has grown up. It wears nothing. */
    static Body newborn(Companion parent) {
        return new Body(parent.maxHP(), 0, base(parent.wolf, Attribute.ARMOR), base(parent.wolf, Attribute.ARMOR_TOUGHNESS), 0, 0, base(parent.wolf, Attribute.ATTACK_DAMAGE));
    }

    /** What the weapon in the hand does. */
    static Blow held(Player p) {
        int edge = p.getInventory().getItemInMainHand().getEnchantmentLevel(Enchantment.SHARPNESS);
        return new Blow(Math.max(1, stat(p, Attribute.ATTACK_DAMAGE)) + (edge > 0 ? 0.5 * edge + 0.5 : 0), false);
    }

    /**
     * Bites the opponent survives for each blow the pack survives. A wolf that lasts longer also bites more often,
     * so the bites of each count as often as the blows it takes.
     */
    static double odds(List<Body> pack, Foe foe, Blow held, Blow seen) {
        double blows = 0, harm = 0;
        for (Body wolf : pack) {
            double lasts = wolf.lasts(held, seen);
            blows += lasts;
            harm += lasts * foe.bitten(wolf.bite);
        }
        return harm <= 0 ? Double.MAX_VALUE : foe.health / (harm / blows) / Math.max(1, blows);
    }

    /**
     * How many wolves it takes for odds this good. The weakest of the grown ones count first, because it is not
     * known which of them will be fit. Whoever is still missing will wear nothing.
     */
    static int need(List<Body> grown, Body newborn, Foe foe, Blow held, Blow seen, double even, int most) {
        List<Body> order = new ArrayList<>(grown);
        order.sort(Comparator.comparingDouble(wolf -> wolf.lasts(held, seen) * foe.bitten(wolf.bite)));
        List<Body> pack = new ArrayList<>();
        int limit = Math.max(2, most);
        for (int n = 1; n < limit; n++) {
            pack.add(n <= order.size() ? order.get(n - 1) : newborn);
            if (n >= 2 && odds(pack, foe, held, seen) <= even) return n;
        }
        return limit;
    }

    static double stat(LivingEntity e, Attribute type) {
        var value = e.getAttribute(type);
        return value == null ? 0 : value.getValue();
    }

    private static double base(LivingEntity e, Attribute type) {
        var value = e.getAttribute(type);
        return value == null ? 0 : value.getBaseValue();
    }
}
