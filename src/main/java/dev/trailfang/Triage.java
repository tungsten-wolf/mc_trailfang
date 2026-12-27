package dev.trailfang;

import java.util.List;
import java.util.Set;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.inventory.ItemStack;

/**
 * One decision per owner and assignment round. Only ranks live threats already admitted by CombatRules.
 * Neither an attacker's identity nor a wolf's memory gets copied into someone else's history.
 */
final class Triage {
    private Triage() {}

    /** A comparison of reserves, not an estimate of hit points after an actual attack. */
    static double reserve(double health, double max, double protection) {
        return Math.clamp(health / Math.max(1, max), 0, 1) + .70 * Math.clamp(protection, 0, 1);
    }

    static double reserve(Companion c) {
        return reserve(c.wolf.getHealth(), c.maxHP(), Vitals.of(c).guard);
    }

    static double ownerReserve(Player owner) {
        double max = ThreatCheck.attr(owner, Attribute.MAX_HEALTH);
        if (max <= 0) max = 20;
        double armor = Math.clamp(ThreatCheck.attr(owner, Attribute.ARMOR)/20
                + ThreatCheck.attr(owner, Attribute.ARMOR_TOUGHNESS)/30, 0, 1);
        // Use the actual equipped attributes, discounting pieces about to break.
        double usable = 0;
        int pieces = 0;
        if (armor > 0 && owner.getEquipment() != null) {
            for (ItemStack item : owner.getEquipment().getArmorContents()) {
                if (item == null || item.getType().isAir() || item.getType() == Material.ELYTRA) continue;
                usable += Math.min(1, .15 + 4*Vitals.remaining(item));
                pieces++;
            }
        }
        if (pieces > 0) armor *= usable/pieces;
        return reserve(owner.getHealth(), max, .54*armor + Math.min(.4, owner.getAbsorptionAmount()/max));
    }

    /** The previous target keeps a small lead to avoid changing direction every round. */
    static int coverScore(double ownerSq, double approachSq, boolean current) {
        return (int)Math.round(260 - 12*Math.sqrt(ownerSq) - 5*Math.sqrt(approachSq)) + (current ? 8 : 0);
    }

    /** Walking and the bite timer run together. The distance is to a possible
     * meeting point, not a change to the path, movement speed or actual reach. */
    static double interceptCost(double distance, long wait, boolean continuing) {
        double approach = Math.max(0, distance - 1.2);
        return Math.max(approach, wait * .24) + .2 * distance - (continuing ? .7 : 0);
    }

    static boolean closeEnough(double approachSq, double ownerSq, long wait) {
        return approachSq <= 16 && ownerSq <= 36 && wait <= 6;
    }

    /** Delay an optional sidestep while a fit wolf can soon bite the owner's attacker.
     * This never overrides withdrawal, impact, emergency escape or the actual bite check. */
    static boolean cover(Companion c, LivingEntity goal, Location here, Location to) {
        if (!(goal instanceof Mob m) || !(m.getTarget() instanceof Player p) || !c.ownedBy(p)
                || p.getWorld() != to.getWorld() || c.retreating || c.restricted
                || !closeEnough(here.distanceSquared(to), p.getLocation().distanceSquared(to), c.nextAttack - c.app.time)
                || CombatRules.ranged(m) || !CombatRules.validMob(m)) return false;
        return reserve(c) >= .68 && ownerReserve(p) <= .90 && c.wolf.hasLineOfSight(m);
    }

    static boolean canSpare(double owner, double mate, int guards, int attackers) {
        return attackers == 0 || guards > attackers || attackers == 1 && owner >= mate + .38;
    }

    /** A battered wolf should deal with its own hunter before crossing to another fight. */
    static boolean protectSelf(Companion c, Mob hunter, long now) {
        if (!hunter.getUniqueId().equals(c.danger) || now + 44 > c.dangerUntil) return false;
        double own = reserve(c);
        // A wolf that has barely cleared one hunter should not immediately run
        // into another. Extra caution ends with the pursuit or a change of orders.
        return own < .56 && hunter.getLocation().distanceSquared(c.wolf.getLocation()) <= (own < .43 ? 144 : 25);
    }

    record Aid(Companion helper, Mob enemy, double cost) {}

    /**
     * Prefer one wolf already close enough to relieve a hurt packmate. Leave the last
     * defender with the owner in an emergency. A hidden, unreachable or unconfirmed
     * enemy never earns this priority. Normal checks still apply when orders are sent.
     */
    static Aid choose(Player owner, List<Companion> available, List<TargetAssignment.Threat> threats,
                      Set<Companion> hunted, int attackers, boolean emergency, long now) {
        if (threats.stream().noneMatch(t -> t.hunted() != null)) return null;
        Location center = owner.getLocation();
        int guards = 0;
        for (Companion c : available) {
            if (!hunted.contains(c) && !c.guardDuty && !c.restricted && !c.diving.active
                    && c.wolf.getLocation().distanceSquared(center) <= 144 && reserve(c) >= .5
                    && c.wolf.hasLineOfSight(owner)) guards++;
        }
        if (attackers > 0 && guards == 0 || emergency && guards <= Math.max(1, attackers)) return null;
        Aid best = null;
        double home = attackers > 0 ? ownerReserve(owner) : 1;
        for (var t : threats) {
            if (t.hunted() == null || !(t.entity() instanceof Mob mob)
                    || !(mob.getTarget() instanceof Wolf victim)
                    || !victim.getUniqueId().equals(t.hunted())) continue;
            Companion mate = available.getFirst().app.pet(victim);
            if (mate == null || mate.paused || mate.sitHome != null || !mate.ownedBy(owner)
                    || !mob.getUniqueId().equals(mate.danger) || now + 44 > mate.dangerUntil
                    || victim.getLocation().distanceSquared(t.loc()) > (t.ranged() ? 144 : 36)) continue;
            double ally = reserve(mate);
            if (ally > .75 || ally > .55 && mate.memory.recent(mob.getUniqueId(), now)
                    || !canSpare(home, ally, guards, attackers)) continue;

            for (Companion c : available) {
                if (c == mate || c.guardDuty || c.restricted || c.diving.active
                        || c.wolf.isAlliedTo(mob) || c.wolf.getTarget() instanceof Player) continue;
                // Only cross under pressure when no healthier wolf can help and home is clear.
                if (hunted.contains(c) && (guards > 0 || attackers > 0 || reserve(c) < .62)) continue;
                Location from = c.wolf.getLocation();
                double distance = from.distanceSquared(t.loc());
                if (distance > 144 || Math.abs(from.getY() - t.loc().getY()) > 3
                        || !c.wolf.hasLineOfSight(mob) || c.pursuit.avoid(c, mob, from, t.loc())) continue;
                double own = reserve(c);
                if (own < Math.max(.55, ally + .08)) continue;
                // One intact coat can outweigh a small head start. Retain a helper already on its way.
                boolean continuing = mob.getUniqueId().equals(c.focus) && c.wolf.getTarget() == mob;
                double cost = Math.sqrt(distance) + 9*ally - 6*own - (continuing ? 1.8 : 0);
                if (best == null || cost < best.cost()
                        || cost == best.cost() && c.wolf.getEntityId() < best.helper().wolf.getEntityId()) {
                    best = new Aid(c, mob, cost);
                }
            }
        }
        return best;
    }
}
