package dev.trailfang;

import java.util.UUID;
import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.AbstractSkeleton;
import org.bukkit.entity.AbstractVillager;
import org.bukkit.entity.Boat;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Drowned;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Minecart;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Piglin;
import org.bukkit.entity.Pillager;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Tameable;
import org.bukkit.entity.ThrownPotion;
import org.bukkit.entity.Warden;
import org.bukkit.entity.Wolf;
import org.bukkit.entity.ZombieVillager;
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.entity.EntityDamageEvent.DamageModifier;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.util.Vector;

/** Stateless combat checks and knockback maths shared by the combat classes. */
final class CombatRules {
    private CombatRules() {
    }

    static boolean carrier(Entity vehicle) {
        return vehicle instanceof Boat || vehicle instanceof Minecart;
    }

    static boolean curing(LivingEntity e) {
        return e instanceof ZombieVillager patient && patient.isConverting();
    }

    static boolean protectedMob(LivingEntity e) {
        return e instanceof Mob mob
            && (mob instanceof AbstractVillager || curing(mob) || carrier(mob.getVehicle()) || mob.customName() != null);
    }

    static boolean pvpAllowed(World world) {
        return world != null && !Boolean.FALSE.equals(world.getGameRuleValue(GameRules.PVP));
    }

    static boolean validMob(LivingEntity t) {
        return t instanceof Mob
            && !(t instanceof Tameable tame && tame.isTamed())
            && !(t instanceof Creeper)
            && !(t instanceof Warden)
            && !(t instanceof EnderDragon)
            && !protectedMob(t);
    }

    static boolean ranged(Mob mob) {
        Material held = Material.AIR;
        if (mob instanceof AbstractSkeleton || mob instanceof Piglin || mob instanceof Drowned || mob instanceof Pillager) {
            EntityEquipment gear = mob.getEquipment();
            if (gear != null) {
                held = gear.getItemInMainHand().getType();
            }
        }

        return Tactics.ranged(mob.getType(), held);
    }

    /** Every skeleton runs from wolves, in vanilla too. */
    static boolean fearsWolves(LivingEntity e) {
        return e instanceof AbstractSkeleton;
    }

    /** Paper records the origin on the entity, even after its spawner has
     * gone idle. Never infer it from the room, species, name or proximity. */
    static boolean trial(LivingEntity entity) {
        return entity instanceof Mob && entity.getEntitySpawnReason() == SpawnReason.TRIAL_SPAWNER;
    }

    static int trialRange(int normal) {
        return normal + (normal + 1) / 2;
    }

    static boolean hostile(Mob mob) {
        if (trial(mob)) return true;
        if (!(mob instanceof Enemy)) {
            return false;
        }

        return switch (mob.getType()) {
            case ENDERMAN, PIGLIN, ZOMBIFIED_PIGLIN, SPIDER, CAVE_SPIDER -> mob.isAggressive();
            default -> true;
        };
    }

    static boolean holdingRanged(Player p) {
        PlayerInventory inv = p.getInventory();
        return isRangedWeapon(inv.getItemInMainHand().getType()) || isRangedWeapon(inv.getItemInOffHand().getType());
    }

    static boolean isMeleeWeapon(Material m) {
        String kind = m.name();
        return kind.endsWith("_SWORD") || kind.endsWith("_AXE") || kind.endsWith("_SPEAR") || m == Material.MACE || m == Material.TRIDENT;
    }

    static boolean isRangedWeapon(Material m) {
        return m == Material.BOW || m == Material.CROSSBOW || m == Material.TRIDENT;
    }

    static boolean waitHit(Companion c, LivingEntity victim) {
        return PvpManeuvers.waitShield(
            Alarm.waitHit(victim.getNoDamageTicks(), victim.getMaximumNoDamageTicks(), victim.getLastDamage(), estimatedHit(c)), c, victim
        );
    }

    static double estimatedHit(Companion c) {
        AttributeInstance stat = c.wolf.getAttribute(Attribute.ATTACK_DAMAGE);
        double raw = stat == null ? 4.0 : stat.getValue();
        return raw + Armor.boost(c);
    }

    static Entity source(Entity entity) {
        return entity instanceof Projectile arrow && arrow.getShooter() instanceof Entity shooter ? shooter : entity;
    }

    static boolean countsAsAttack(double finalDamage, boolean mobToOwner, double blocking) {
        return finalDamage > 0.0 || mobToOwner && blocking < 0.0;
    }

    static double shieldReduction(EntityDamageByEntityEvent e) {
        DamageModifier modifier = DamageModifier.BLOCKING;
        return e.isApplicable(modifier) ? e.getDamage(modifier) : 0.0;
    }

    static boolean through(TrailFang app, Projectile shot, Entity target) {
        if (target instanceof Wolf wolf && wolf.isTamed() && !(shot instanceof ThrownPotion)) {
            UUID owner = wolf.getOwnerUniqueId();
            UUID shooter = shot.getShooter() instanceof Player p ? p.getUniqueId() : shot.getOwnerUniqueId();
            return owner != null && shooter != null && (owner.equals(shooter) || TrustList.trusted(app, owner, shooter));
        }

        return false;
    }

    static boolean directPlayerAttack(DamageCause cause, boolean isPlayer, boolean pvp) {
        if (isPlayer && pvp) {
            switch (cause) {
                case ENTITY_ATTACK:
                case ENTITY_SWEEP_ATTACK:
                case PROJECTILE:
                case MAGIC:
                case ENTITY_EXPLOSION:
                case SONIC_BOOM:
                case CUSTOM:
                    return true;
            }
        }

        return false;
    }

    static boolean blockMount(boolean inCombat, boolean hasTarget, boolean fleeing) {
        return inCombat || hasTarget || fleeing;
    }

    static Vector away(Location origin, LivingEntity victim) {
        Vector v = victim.getLocation().toVector().subtract(origin.toVector()).setY(0);
        if (v.lengthSquared() < 1.0E-5) {
            v = origin.getDirection().setY(0);
        }

        return v.lengthSquared() < 1.0E-5 ? new Vector(0, 0, 1) : v.normalize();
    }

    static Vector away(Player owner, LivingEntity victim) {
        return away(owner.getLocation(), victim);
    }

    /** An owner's harmless hit moves every wolf equally far. Armor and enchantments resist enemies, not the owner. */
    static final double OWNER_PUSH = .38;

    static double ownerPush(Wolf wolf) {
        AttributeInstance held = wolf.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
        return OWNER_PUSH / (1.0 - (held == null ? 0.0 : Math.clamp(held.getValue(), 0.0, 0.95)));
    }

    static Vector outward(Vector before, Vector away) {
        return away.clone().multiply(Math.hypot(before.getX(), before.getZ())).setY(before.getY());
    }

    /** The same push at a player, leaning at most this far away from what the wolf protects. More would show. */
    private static final double LEAN = Math.toRadians(40);

    static Vector lean(Vector before, Vector away) {
        double mag = Math.hypot(before.getX(), before.getZ());
        if (mag < 1.0E-6) return before;
        double from = Math.atan2(before.getZ(), before.getX());
        double turn = Math.IEEEremainder(Math.atan2(away.getZ(), away.getX()) - from, 2 * Math.PI);
        double to = from + Math.clamp(turn, -LEAN, LEAN);
        return new Vector(Math.cos(to) * mag, before.getY(), Math.sin(to) * mag);
    }

    /** The same push, turned away from what the wolf protects. One that would go towards it goes past its side instead. */
    static Vector deflect(Vector before, Vector away) {
        double mag = Math.hypot(before.getX(), before.getZ());
        if (mag < 1.0E-6) {
            return outward(before, away);
        }

        Vector flat = new Vector(before.getX() / mag, 0.0, before.getZ() / mag);
        if (flat.dot(away) >= 0.25) {
            return outward(before, away);
        }

        Vector left = new Vector(-away.getZ(), 0.0, away.getX());
        Vector side = left.dot(flat) >= 0.0 ? left : left.multiply(-1);
        Vector dir = side.multiply(0.92).add(away.clone().multiply(0.39)).normalize();
        return dir.multiply(mag).setY(before.getY());
    }
}
