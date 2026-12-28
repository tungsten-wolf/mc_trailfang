package dev.trailfang;

import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;

/** An owner was actually hurt. A route to them can still be faster than a recall. */
final class Distress {
    private UUID foe;
    private Location here, there;
    private long next, lastFailure, ready;

    void reset() {
        here = there = null;
        foe = null;
        next = 0;
    }

    void landed(long now) {
        reset();
        ready = now + 45;
    }

    static boolean reachable(double endSq, boolean visible) {
        return endSq <= 3.1 && visible;
    }

    private boolean way(Companion c, Player p, Location target) {
        var path = c.wolf.getPathfinder().findPath(target);
        Location end = PathNodes.end(c, path);
        return end != null && end.getWorld() == target.getWorld() && Traversal.loaded(end)
            && reachable(end.distanceSquared(target), end.distanceSquared(target) < .6
                || end.distanceSquared(target) <= 3.1 && p.hasLineOfSight(end.clone().add(0, .6, 0)))
            && c.goal.usable(path, false);
    }

    /** A far target may be beyond the native search radius on unobstructed ground.
     * Confirm a continuous walk only after two failed queries, without issuing a move. */
    private static boolean clearWalk(Companion c, Player p, Location from, Location to) {
        double distance = Math.sqrt(Step.horizontal(from,to));
        if (distance > 48 || distance < 4 || Math.abs(from.getY()-to.getY()) > 1.5
                || !c.wolf.hasLineOfSight(p)) return false;
        int n = (int)Math.ceil(distance / 2.8);
        Location prev = from;
        for (int i = 1; i <= n; i++) {
            Location point = new Location(from.getWorld(), from.getX() + (to.getX()-from.getX())*i/n,
                    prev.getY(), from.getZ() + (to.getZ()-from.getZ())*i/n);
            prev = Traversal.walk(c,prev,point,true);
            if (prev == null) return false;
        }
        return reachable(prev.distanceSquared(to),true);
    }

    boolean blocked(Companion c, Player p, long now) {
        if (!c.app.cfg.adaptive || now < ready || now < next) return false;
        CombatContext combat = c.app.combat.context(p);
        UUID id = combat.attacker;
        if (id == null || now - combat.hurtAt > 40 || now < combat.hurtAt || c.retreating || c.restricted
                || c.intercept != null || c.pressure.fleeing(now) || c.motion.airborne() || c.shoved.on(c.wolf, now)
                || c.diving.active || c.rest.deepOwner || !c.canFight() || Step.guard(c)
                || !(Bukkit.getEntity(id) instanceof LivingEntity enemy) || !enemy.isValid() || enemy.isDead()
                || enemy.getWorld() != p.getWorld() || !p.canSee(enemy)
                || (enemy instanceof Player opponent
                    ? !c.grudge.foes.contains(id) || !c.app.combat.legal(c, p, opponent)
                    : !(enemy instanceof Mob mob) || !CombatRules.validMob(mob)
                        || mob.getTarget() != p && (now - combat.hurtAt > 16 || mob.getTarget() != null))) {
            reset();
            return false;
        }
        Location at = c.wolf.getLocation(), owner = p.getLocation();
        boolean local = c.wolf.isTicking() && WingLanding.loadedBetween(at, owner);
        if (local && !c.wolf.isOnGround() && !c.wolf.isInWater()
                || at.distanceSquared(owner) < 16 && c.wolf.hasLineOfSight(p)
                || at.distanceSquared(enemy.getLocation()) < 16 && c.wolf.hasLineOfSight(enemy)
                || c.app.combat.ordered(c, p) && !id.equals(c.focus)
                || !local && (at.distanceSquared(owner) < 24*24 || c.wolf.isTicking() && c.wolf.getPathfinder().hasPath())) {
            reset();
            return false;
        }
        // Never pathfind across missing chunks. At a distance a stopped chunk or
        // unloaded corridor needs a second stationary observation, just like a failed path.
        // An exhausted pathfinding budget is never a failure.
        if (local && !c.app.reservePath()) return false;
        next = now + 6;
        if (local && way(c, p, owner)) {
            here = null;
            next = now + 10;
            return false;
        }
        boolean stuck = id.equals(foe) && here != null && here.getWorld() == at.getWorld()
            && now - lastFailure >= 6 && now - lastFailure <= 16 && there.distanceSquared(owner) <= 9
            && here.distanceSquared(at) < 1.5;
        if (stuck && local && clearWalk(c, p, at, owner)) {
            here = null;
            next = now + 10;
            return false;
        }
        foe = id;
        here = at;
        there = owner;
        lastFailure = now;
        return stuck;
    }
}
