package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;

/** Move a reserve into the path of a wolf that has just bitten its handler.
 * The choice of attacker and the right to return a bite belong to PackRelations. */
final class PackCover {
    private PackCover() {}

    static boolean screen(
            Companion c, Pack.State s, Player foe, Player owner, Location here, Pathfinder nav, long now) {
        if (owner == null || !c.app.cfg.ward || !c.app.cfg.wardCooperation || !c.app.cfg.squads || c.sitHome == null)
            return false;
        Wolf rival = PackRelations.threat(c, foe, now);
        if (rival == null) return false;
        Wolf w = c.wolf;
        if (!w.isOnGround() && !w.isInWater() || w.isInLava() || w.getFireTicks() > 0 || w.isUnderWater()
                || c.reflex.leads(now) || c.motion.airborne() || c.diving.active || c.ownerSneaking()
                || Puddle.deep(w) || c.app.cfg.swimSpeed <= 0 && w.isInWater() || NarrowLane.unsafe(c, here)
                || !w.hasLineOfSight(rival))
            return false;
        Location home = owner.getLocation(), a = rival.getLocation();
        if (a.distanceSquared(home) > 4.8 * 4.8 || here.distanceSquared(home) > 8.5 * 8.5
                || Math.abs(a.getY() - here.getY()) > 1.15 || here.distanceSquared(a) > 7.8 * 7.8
                || !Stride.inside(c, foe, a))
            return false;
        if (Tactics.touches(w, foe) && !CombatRules.waitHit(c, foe) && c.nextAttack <= now + 1
                && (foe.getHealth() + foe.getAbsorptionAmount() <= 4
                        || home.distanceSquared(foe.getLocation()) < 6.25))
            return false;
        // Aim to stand between the two without cutting straight through the owner.
        double x = home.getX() - a.getX(), z = home.getZ() - a.getZ(), d = Math.max(.1, Math.hypot(x, z));
        double tie = Math.min(.86, Math.max(.12, d - .82));
        double side =
                (x * (here.getZ() - a.getZ()) - z * (here.getX() - a.getX()) < 0 ? -1 : 1) * (d < 1.42 ? .88 : .52);
        Location q = new Location(home.getWorld(), a.getX() + (x * tie - z * side) / d, here.getY(),
                a.getZ() + (z * tie + x * side) / d);
        Location to = Cling.way(c, s, foe, here, q, now);
        if (to == null || to.distanceSquared(home) < .46 || NarrowLane.unsafe(c, to) || !Stride.inside(c, foe, to)
                || c.hazardAt(to) || !c.motion.safeCombatPath(here, to))
            return false;
        if (w.isInWater()) {
            if (!Bank.flooded(c, foe, here, to)) return false;
        } else if (!Bank.land(here, to) || Spill.water(to))
            return false;
        double speed =
                Math.min(Pace.WALK, c.app.cfg.chaseSpeed) * (w.isInWater() ? Math.min(1, c.app.cfg.swimSpeed) : 1);
        if (here.distanceSquared(to) > .08 && !Precision.steer(w, to, speed)) return false;
        Pack.hold(s, nav);
        s.stride.reset();
        s.precision.fine.clearGuide();
        s.turns.track(s, to, now);
        s.avoiding = s.flank = false;
        s.next = 0;
        return s.motive.set(Motive.Why.PET_SCREEN, now);
    }
}
