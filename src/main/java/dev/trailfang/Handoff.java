package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/** If the other guards cannot reach the same fight yet, pull the swordsman
 * to them instead of standing at the tip of the blade. */
final class Handoff {
    private long out = -1, last = -30;
    private Location goal;
    void reset() {
        out = -1;
        last = -30;
        goal = null;
    }

    boolean leave(Companion c, Pack.State s, Pack.Role role, Player p, Location a, Location b, Pathfinder nav,
            long now, double d, double bite) {
        var w = c.wolf;
        if (c.sitHome == null || d > 8.5 || !c.app.cfg.guardSkirmish || c.sitHome.getWorld() != a.getWorld()
                || !Concert.blade(p) || c.restricted || c.retreating || c.returningHome || c.exile != null
                || !w.isOnGround() && !w.isInWater() || w.isUnderWater() || w.isInWater() && c.app.cfg.swimSpeed <= 0
                || w.isInLava() || w.getFireTicks() > 0 || w.getRemainingAir() < 160 || c.motion.airborne()
                || w.isLeashed() || c.diving.active || c.reflex.leads(now) || Math.abs(a.getY() - b.getY()) > 2.5)
            return false;
        if (role.siege.holds(c, now)) return false;
        var h = s.enemy(p.getUniqueId());
        if (p.getHealth() + p.getAbsorptionAmount() <= 6 || d <= bite && c.nextAttack <= now + 1
                || !Stride.inside(c, p, a) || c.ownerSneaking())
            return false;
        Player handler = c.owner();
        Location home = handler != null && handler.getWorld() == a.getWorld() && !handler.isDead()
                ? handler.getLocation()
                : null;
        double gap = home == null ? Double.MAX_VALUE : home.distanceSquared(b);
        boolean risk = gap < 18 || gap < 39 && (now - h.ownerHit < 25 || Rotation.approaching(role, home, b));
        boolean spent = w.getHealth() <= .55 * c.maxHP() && Might.body(c).lasts(Might.held(p), null) <= 2.55;
        if (risk && !spent) {
            out = -1;
            return false;
        }
        boolean burned = role.exchange.losing(now) || role.siege.spares(now);
        if (!spent && !burned && (role.count >= 7 || !w.isInWater() && now - h.direct > 32)) return false;
        // While the player can attack the handler on dry ground, an isolated
        // guard can still interrupt. Do not trade that opening for a longer duel.
        if (home != null && gap < 18 * 18 && role.count >= 3 && !w.isInWater() && !p.isInWater() && !burned) {
            var pool = c.app.hazards.recentWater(p.getUniqueId(), now);
            if (pool == null || pool.at().getWorld() != a.getWorld() || pool.at().distanceSquared(a) > 225
                    || !Spill.water(pool.at()))
                return false;
        }
        Location cover = home != null && gap < 146 ? home : c.sitHome;
        double best = 100;
        if (c.app.cfg.squads && c.app.cfg.concert)
            for (var mate : Squad.of(c).members) {
                if (mate == c || mate.sitHome == null || !mate.canFight() || mate.wolf.isLeashed() || mate.restricted
                        || mate.wolf.getTarget() != p || mate.exile != null || mate.retreating
                        || mate.wolf.getWorld() != a.getWorld())
                    continue;
                Location m = mate.wolf.getLocation();
                double r = m.distanceSquared(b);
                if (r >= best || Math.abs(m.getY() - b.getY()) > 1.3 || !mate.wolf.hasLineOfSight(p)) continue;
                best = r;
                cover = m;
            }
        if (risk && (best > 6.76 || gap < 9)) {
            out = -1;
            return false;
        }
        if (!spent && best < 15.21 || (!spent && !burned && p.getAttackCooldown() < .44 && d <= 3.25)) {
            out = -1;
            return false;
        }
        if (now > out) {
            if (d > (spent ? 5.8 : 4.72) || now - last < 5 || !spent && now - role.bitten < 15) return false;
            out = now + (spent ? 37 : 11);
        }
        if (d >= (spent ? 5.33 : 4.91) && !w.isInWater() && !NarrowLane.unsafe(c, a) && Landing.safeStep(a)
                && !Rotation.approaching(role, a, b) && now - h.direct < 58 && now - s.started > 15 && !risk) {
            Pack.hold(s, nav);
            s.stride.reset();
            s.precision.fine.clearGuide();
            s.avoiding = s.flank = false;
            s.next = 0;
            return s.motive.set(Motive.Why.PACK_SWAP, now);
        }
        if (d > 6.3 && !w.isInWater()) return false;
        if (now - last <= 4 && goal != null && s.goal == goal && a.distanceSquared(goal) > .19
                && goal.distanceSquared(b) > d * d + .3 && send(c, s, p, a, goal, nav, now))
            return true;
        double x = a.getX() - b.getX(), z = a.getZ() - b.getZ(), length = Math.hypot(x, z);
        if (length < .10) return false;
        x /= length;
        z /= length;
        double cx = cover.getX() - a.getX(), cz = cover.getZ() - a.getZ(), len = Math.max(1, Math.hypot(cx, cz));
        double turn = Math.clamp((x * cz - z * cx) / len, -.87, .87);
        for (int i = 0; i < 9; i++) {
            double angle = turn + s.side * ((i + 1) / 2) * (i % 2 == 0 ? .48 : -.48);
            if (Math.abs(angle) > 1.59) continue;
            double ux = x * Math.cos(angle) - z * Math.sin(angle), uz = z * Math.cos(angle) + x * Math.sin(angle);
            double step = i < 4 ? 2.24 : 1.38;
            Location q = a.clone().add(ux * step, 0, uz * step);
            if (!Traversal.loaded(q) || !Stride.inside(c, p, q) || home != null && q.distanceSquared(home) < 1.3
                    || DropRim.open(q.clone().add(ux, 0, uz), 2))
                continue;
            if (send(c, s, p, a, q, nav, now)) {
                last = now;
                return true;
            }
        }
        return false;
    }

    private boolean send(Companion c, Pack.State s, Player p, Location a, Location q, Pathfinder nav, long now) {
        var w = c.wolf;
        if (!Traversal.loaded(q) || !Stride.inside(c, p, q) || !c.motion.safeCombatPath(a, q) || c.hazardAt(q))
            return false;
        if (w.isInWater()) {
            if (!Bank.flooded(c, p, a, q)) return false;
        } else {
            if (Spill.water(q) || NarrowLane.unsafe(c, q) || !Bank.land(a, q)) return false;
            q = Traversal.walk(c, a, q, true);
            if (q == null || !Stride.inside(c, p, q)) return false;
        }
        double speed =
                Math.min(Pace.WALK, c.app.cfg.chaseSpeed) * (w.isInWater() ? Math.min(1, c.app.cfg.swimSpeed) : 1);
        if (!Precision.steer(w, q, speed)) return false;
        Pack.hold(s, nav);
        s.stride.reset();
        s.precision.fine.clearGuide();
        s.turns.track(s, q, now);
        goal = q;
        s.avoiding = s.flank = false;
        s.next = 0;
        return s.motive.set(Motive.Why.PACK_SWAP, now);
    }
}
