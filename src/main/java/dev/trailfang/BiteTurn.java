package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.util.Vector;

/** A short-lived comparison at contact. No queue, extra reach, or new knockback. */
record BiteTurn(LivingEntity target, Player owner, Location contact, Vector away, double power) {
    static BiteTurn offer(Companion from, LivingEntity target, Player owner) {
        if (!(target instanceof Enemy) || !(target instanceof Mob) || from.sitHome != null
                || owner == null || owner.getWorld() != target.getWorld() || !CombatRules.validMob(target)) return null;
        Location at = target.getLocation(), home = owner.getLocation();
        double gap = at.distanceSquared(home);
        if (gap > 25 || gap < .16 || Step.horizontal(at, home) < .09) return null;
        Vector out = CombatRules.away(home, target);
        if (direction(from.wolf.getLocation(), at, out) >= -.12) return null;
        double hit = CombatRules.estimatedHit(from);
        return ThreatCheck.lethal(hit, target) ? null : new BiteTurn(target, owner, at, out, hit);
    }

    static double direction(Location from, Location at, Vector away) {
        double x = at.getX() - from.getX(), z = at.getZ() - from.getZ();
        double d = Math.hypot(x, z);
        return d < .08 ? 0 : (x * away.getX() + z * away.getZ()) / d;
    }

    double angle(Companion m, long now) {
        Wolf w = m.wolf;
        if (m.paused || m.sitHome != null || !m.ownedBy(owner) || !w.isTicking() || !m.canFight()
                || m.restricted || m.kite != null || m.diving.active || m.motion.airborne()
                || m.app.cfg.meleeEntry && MeleeEntry.dodging(m, now)
                || m.transferring || m.returningToOwner || now < m.nextAttack || now < m.runUntil
                || !Tactics.touches(w, target) || CombatRules.waitHit(m, target)) return -1;
        double dot = direction(w.getLocation(), contact, away);
        return dot > .40 && CombatRules.estimatedHit(m) >= power * .8 && w.hasLineOfSight(target) ? dot : -1;
    }

    /** A second wolf which already has orders can still take this bite at the last moment. */
    static Companion ready(Companion c, LivingEntity target) {
        if (!(target instanceof Enemy) || c.app.pets.size() < 2) return c;
        BiteTurn turn = offer(c, target, c.owner());
        if (turn == null) return c;
        Companion best = c;
        double score = .40;
        for (Wolf w : turn.contact.getWorld().getNearbyEntitiesByType(Wolf.class, turn.contact, 2.8)) {
            if (w == c.wolf || w.getTarget() != target || !c.ownerId.equals(w.getOwnerUniqueId())) continue;
            Companion m = c.app.pet(w);
            if (m == null) continue;
            double dot = turn.angle(m, c.app.time);
            if (dot > score && c.app.combat.eligible(m, turn.owner, target)) {
                best = m;
                score = dot;
            }
        }
        return best;
    }
}
