package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/** A bucket can erase the wolf's speed advantage while the sword can still reach.
 * Keep a way out of the sheet. The water is checked again after every pickup. */
final class Spill {
    private Location source, way;
    private long next, until, sent = -3, repeat = -1, poured = -999;
    private Location last, baseline;
    private long quiet, cover = -1;
    private long defend = -1, press = -1;
    private int turn;
    private double lastX, lastZ;
    private boolean advancing;

    static final class Exchange {
        private long last = -200, spent = -1;
        private int hits;
        void hit(long t) {
            if (t - last > 74) hits = 0;
            if (t == last) return;
            last = t;
            if (++hits >= 3) spent = t + 80;
        }
        void bite(long t) {
            hits = Math.max(0, hits - 2);
            if (hits == 0) spent = -1;
        }
        boolean losing(long t) { return t < spent; }
    }

    void clear() {
        source = way = last = baseline = null;
        next = until = lap = 0;
        turn = 0;
        lastX = lastZ = 0;
        sent = -3;
        poured = -999;
        repeat = -1;
        press = cover = defend = -1;
        advancing = false;
    }

    private void dry() {
        source = way = baseline = null;
        next = until = lap = 0;
        turn = 0;
        advancing = false;
        cover = defend = press = -1;
    }

    /** Rotation needs five guards. Fewer cannot cover one another while they walk
     * round the water, and the owner is hit twice as often meanwhile. */
    static final int FEW = 4;
    private static final double GUARDED = 12;

    // The owner comes before the wolves. Next to the owner a few guards go
    // straight through a poured puddle instead of backing off or trading places.
    static boolean standFast(Companion c, Pack.Role role, Player p, Player owner, Location foe, long now) {
        return few(role.count) && c.sitHome != null && owner != null && owner.isOnline() && !owner.isDead()
                && owner.getWorld() == foe.getWorld() && owner.getLocation().distanceSquared(foe) < GUARDED * GUARDED
                && c.app.hazards.recentWater(p.getUniqueId(), now) != null;
    }

    static boolean few(int guards) { return guards <= FEW; }

    static boolean water(Location a) { return Traversal.loaded(a) && a.getBlock().getType() == Material.WATER; }

    private static double radius(Location a, Location b) {
        return Math.abs(a.getX() - b.getX()) + Math.abs(a.getZ() - b.getZ());
    }

    private boolean facingFlow(Location from, Location to) {
        if (water(from) || water(to)) return true;
        double dx = to.getX() - from.getX(), dz = to.getZ() - from.getZ();
        int n = Math.min(15, 1 + (int) (Math.hypot(dx, dz) * 1.6));
        for (int i = 1; i < n; i++) {
            double f = (double) i / n;
            Location at = from.clone().add(f * dx, 0, f * dz);
            if (water(at)) return true;
        }
        return false;
    }

    // In a shallow pool several healthy guards can close together. If the
    // player is backing onto dry ground we want to get around the water, too.
    private boolean commit(Companion c, Pack.Role role, Player p, Location a, Location b, long t, double d) {
        if (c.sitHome == null || Puddle.deep(p) || Math.abs(a.getY() - b.getY()) > 1.1 || d > 10.5) return false;
        if (baseline == null || b.getWorld() != baseline.getWorld() || b.distanceSquared(baseline) > 2.56) {
            baseline = b.clone();
            quiet = t;
        }
        Player owner = c.owner();
        int turn = role.rotation.ford(c, t);
        if (owner != null && !owner.isDead() && owner.getWorld() == a.getWorld()) {
            Location home = owner.getLocation();
            double range = home.distanceSquared(b);
            boolean threat = Rotation.approaching(role, home, b);
            double dx = home.getX() - b.getX(), dz = home.getZ() - b.getZ();
            double x = dx - 12 * role.drift.x, z = dz - 12 * role.drift.z;
            boolean hit = t - Pack.state(c).enemy(p.getUniqueId()).ownerHit <= 28;
            double toward = dx * role.drift.x + dz * role.drift.z;
            if (range < 10.6 || range < 56 && threat && x * x + z * z < 26 || range < 24 && hit && t - poured > 18)
                cover = t + 16;
            if (t <= cover && range < 46 && (toward > -.21 || range < 13 || hit)
                    && (turn >= 0 || d < 5.5 || range < 16))
                return true;
            if (role.rotation.shield(c, t) != 0 && range < 76) defend = t + 7;
        }
        double hp = c.wolf.getHealth() / c.maxHP();
        double opponent = p.getHealth() + p.getAbsorptionAmount();
        boolean weak = opponent < 7 || Might.stat(p, org.bukkit.attribute.Attribute.ARMOR) < 7;
        boolean together = role.rotation.enough(c, t);
        if (hp < .24 && !weak) return false;
        if (weak && role.count >= 2 && hp >= .21) return true;
        if (together && t - quiet >= 22 && d < 8.2) press = t + 25;
        if (hp > .41 && !role.berth.on(t) && !role.siege.spares(t) && role.count >= 4 && d <= 6.3) {
            int ready = 0;
            for (var m : role.positions)
                if (m.at().distanceSquared(b) < 25 && Math.abs(m.at().getY() - b.getY()) < 1.2) ++ready;
            if (ready >= 3 && (t - role.bitten < 19 || t - quiet > 10 || p.getAttackCooldown() < .43 || ready >= 4))
                return true;
        }
        if (together && (t <= press || opponent <= 10.5 && d < 6.6 || t - role.bitten <= 14 && d < 4.5)) return true;
        if (hp < .45 || role.siege.spares(t)) return false;
        if (turn > 0) {
            if (d <= 3.55 && c.nextAttack <= t + 7 && (turn >= 8 || p.getAttackCooldown() < .43)) return true;
            if (!water(b) && !p.isInWater() && t - poured > 10) return false;
            if (turn >= 8)
                return t - quiet >= 13 || t - role.bitten <= 14 || role.concert.ready(p, t) > 5 || d <= 5.5;
            if (role.exchange.losing(t)) return false;
            return together && (role.rotation.converging(c, role, a, b, d, t) || t - role.bitten < 13 && d < 5.2);
        }
        return false;
    }

    // Send the guards on the outside around the spill while their pack still
    // covers the near bank. Stay on the chosen side through the next turn.
    private int flank;
    private double axis, sector;
    private long lap;
    private void deploy(Companion c, Pack.Role role, Location a, long t) {
        if (lap != 0 || c.sitHome == null || c.sitHome.getWorld() != a.getWorld()) return;
        if (role.count < 5 || role.rotation.ford(c, t) == 0) return;
        Location h = c.sitHome;
        double x = source.getX() - h.getX(), z = source.getZ() - h.getZ(), r = Math.hypot(x, z);
        if (r < 2.25) return;
        axis = Math.atan2(z, x);
        double lateral = (a.getZ() - h.getZ()) * x - (a.getX() - h.getX()) * z;
        int side = lateral > 0 ? 1 : -1;
        int rank = 0;
        for (var v : role.positions) {
            if (v.id().equals(c.wolf.getUniqueId())) continue;
            double wing = (v.at().getZ() - h.getZ()) * x - (v.at().getX() - h.getX()) * z;
            if (wing * side > lateral * side || (wing == lateral && v.id().compareTo(c.wolf.getUniqueId()) < 0))
                rank++;
        }
        lap = -1;
        if (rank >= (role.count < 9 ? 1 : 2)) return;
        sector = rank == 0 ? .32 : .99;
        flank = side;
        lap = Math.min(poured + 132, t + 112);
    }

    private boolean circle(
            Companion c, Pack.State s, Pack.Role role, Player p, Location a, Location b, Pathfinder nav, long t) {
        deploy(c, role, a, t);
        if (lap <= t || a.distanceSquared(source) > 145 || p.getHealth() + p.getAbsorptionAmount() < 8) return false;
        var owner = c.owner();
        if (owner != null && !owner.isDead() && owner.getWorld() == a.getWorld()
                && owner.getLocation().distanceSquared(b) < 15 && a.distanceSquared(b) < 40)
            return false;
        if (a.distanceSquared(b) < 19 && !facingFlow(a, b) && t - poured > 9) return false;
        double angle = Math.atan2(a.getZ() - source.getZ(), a.getX() - source.getX());
        double remaining = flank * Math.IEEEremainder(angle - axis, Math.PI * 2);
        if (remaining < -2.5) remaining += 2 * Math.PI;
        if (remaining <= sector + .12) {
            lap = -1;
            return false;
        }
        double radius = radius(a, source);
        double goal = axis + flank * Math.max(sector, remaining - (radius < 6 ? .18 : .38));
        double dx = Math.cos(goal), dz = Math.sin(goal);
        double scale = 8.85 / (Math.abs(dx) + Math.abs(dz));
        double tx = source.getX() + scale * dx - a.getX(), tz = source.getZ() + scale * dz - a.getZ();
        double len = Math.hypot(tx, tz);
        if (len < .16) return false;
        double f = Math.min(1, 1.9 / len);
        Location q = a.clone().add(tx * f, 0, tz * f);
        if (!c.wolf.isInWater() && water(q) || q.distanceSquared(b) < 10) return false;
        if (!step(c, s, p, a, q, nav, c.wolf.isInWater())) return false;
        way = q;
        advancing = false;
        next = 0;
        return true;
    }

    private boolean screen(
            Companion c, Pack.State s, Pack.Role role, Player p, Location a, Location b, Pathfinder nav, long t) {
        if (t > defend || t <= cover || c.wolf.getHealth() < .35 * c.maxHP()) return false;
        int side = role.rotation.shield(c, t);
        var owner = c.owner();
        if (side == 0 || owner == null || owner.isDead() || owner.getWorld() != a.getWorld()) return false;
        var h = owner.getLocation();
        double x = b.getX() - h.getX(), z = b.getZ() - h.getZ(), len = Math.hypot(x, z);
        if (len < 3.4 || len > 9 || Math.abs(h.getY() - a.getY()) > .8) return false;
        x /= len;
        z /= len;
        double r = Math.clamp(len - 4.22, -.1, 2.6);
        double tx = h.getX() + r * x - z * 1.12 * side - a.getX();
        double tz = h.getZ() + r * z + x * 1.12 * side - a.getZ();
        double scale = Math.min(1, 1.87 / Math.max(.01, Math.hypot(tx, tz)));
        Location q = a.clone().add(tx * scale, 0, tz * scale);
        if (!step(c, s, p, a, q, nav, true)) return false;
        way = q;
        advancing = false;
        next = 0;
        return true;
    }

    Motive.Why motive() { return advancing ? Motive.Why.STREAM_BITE : Motive.Why.STREAM_EDGE; }

    private boolean close(
            Companion c, Pack.State s, Pack.Role role, Player p, Location a, Location b, Pathfinder nav, long t) {
        if (t < next && advancing && way != null && a.distanceSquared(way) > .13
                && way.distanceSquared(b) < a.distanceSquared(b) && step(c, s, p, a, way, nav, true))
            return true;
        next = 0;
        double x = b.getX() - a.getX(), z = b.getZ() - a.getZ(), d = Math.hypot(x, z);
        if (d < 1.45) return false;
        double lead = Math.clamp((d - 1.38) * (c.wolf.isInWater() ? 8 : 4), 1, 14);
        x += Math.clamp(role.drift.x * lead, -1.78, 1.78);
        z += Math.clamp(role.drift.z * lead, -1.78, 1.78);
        d = Math.hypot(x, z);
        if (d < .8) return false;
        double scale = Math.min(2.12, d - .64) / d;
        Location q = a.clone().add(x * scale, 0, z * scale);
        if (!step(c, s, p, a, q, nav, true)) return false;
        way = q;
        advancing = true;
        next = t + 3;
        until = t + 3;
        return true;
    }

    boolean move(Companion c, Pack.State s, Pack.Role role, Player p, Location a, Location b, Pathfinder nav, long t,
            double d, double bite) {
        if (d <= bite || c.sitHome == null || !c.app.cfg.squads || !c.app.cfg.concert) return false;
        var w = c.wolf;
        var observed = c.app.hazards.recentWater(p.getUniqueId(), t);
        Location pour = observed == null ? null : observed.at();
        if (pour == null) {
            if (source != null) dry();
            return false;
        }
        if (pour.getWorld() == a.getWorld() && a.distanceSquared(pour) < 225 && water(pour)
                && (last == null || observed.tick() != poured || !last.equals(pour))) {
            if (observed.tick() - poured < 100 && t - observed.tick() < 28 && last != null
                    && last.getWorld() == a.getWorld() && last.distanceSquared(pour) < 144)
                repeat = t + 44;
            lap = 0;
            last = source = pour;
            poured = observed.tick();
            turn = 0;
            way = null;
            next = 0;
        }
        // With a bucket in hand the player cannot make a fully cooled sword hit.
        // Don't back off each time the same opponent replaces the source.
        if (t < repeat || p.getInventory().getItemInMainHand().getType() == Material.BUCKET) {
            way = null;
            next = 0;
            return false;
        }
        if (source == null) return false;
        if (source.getWorld() != a.getWorld() || source.distanceSquared(a) > 256
                || Math.abs(a.getY() - source.getY()) > 2 || !water(source)) {
            dry();
            return false;
        }
        if (Math.abs(a.getY() - b.getY()) > 1.16 || Puddle.deep(p) || !Concert.blade(p)) return false;
        if (c.restricted || c.returningHome || c.retreating || c.exile != null || w.isLeashed()
                || !Stride.inside(c, p, a))
            return false;
        if (!w.isOnGround() && !w.isInWater() || w.isUnderWater() || w.getRemainingAir() < 120 || c.motion.airborne()
                || c.diving.active || w.getFireTicks() > 0 || w.isInLava() || Puddle.deep(w)
                || c.app.cfg.swimSpeed <= 0)
            return false;
        boolean wet = w.isInWater() || water(a);
        boolean under = d < 3.82;
        if (d > 5.45 && circle(c, s, role, p, a, b, nav, t)) return true;
        if (commit(c, role, p, a, b, t, d)) {
            if (close(c, s, role, p, a, b, nav, t)) return true;
            next = 0;
            way = null;
            return false;
        }
        if (screen(c, s, role, p, a, b, nav, t)) return true;
        if (d < 2.5 && p.getNoDamageTicks() < 13 && t + 3 >= c.nextAttack) return false;
        if (advancing) {
            advancing = false;
            way = null;
            next = 0;
        }
        if (t < next) {
            if (way == null) return false;
            if (t <= until && a.distanceSquared(way) > .12
                    && (!under || way.distanceSquared(b) > a.distanceSquared(b)) && step(c, s, p, a, way, nav, wet))
                return true;
            next = 0;
        }
        next = t + 4;
        way = null;
        double radius = radius(a, source);
        boolean losing = role.count < 8 && role.exchange.losing(t);
        if (!wet && !losing && !facingFlow(a, b) && radius > 3.6 && (t - poured >= 32 || radius > 8)) return false;
        double dx = b.getX() - a.getX(), dz = b.getZ() - a.getZ();
        double len = Math.hypot(dx, dz);
        if (len < .01) return false;
        dx /= len;
        dz /= len;
        boolean small = role.count < 8;
        if (losing && !wet && t - quiet > 23 && !facingFlow(a, b)) return false;
        if (!wet && d > 9 && !facingFlow(a, b)) return false;
        if (turn == 0) {
            double side = dz * (source.getX() - a.getX()) - dx * (source.getZ() - a.getZ());
            turn = Math.abs(side) < .4 ? s.side : side > 0 ? 1 : -1;
        }
        // Look for a dry pad in a few steps. Never order a blind leap or add velocity.
        double best = -100;
        Location pick = null;
        for (int i = 0; i < 12; i++) {
            double angle = (i % 2 == 0 ? 1 : -1) * turn * ((i + 1) / 2) * Math.PI / 6;
            double x = dx * Math.cos(angle) - dz * Math.sin(angle);
            double z = dz * Math.cos(angle) + dx * Math.sin(angle);
            double dist = wet ? 2.0 : 2.25;
            Location q = a.clone().add(x * dist, 0, z * dist);
            double reach = q.distance(b);
            if (reach < (small ? 4.45 : 3.9) && (!losing || reach < d + .5) || !under && !Stride.clear(c, p, a, q))
                continue;
            if (!Traversal.loaded(q) || !Stride.inside(c, p, q)) continue;
            boolean damp = water(q);
            if (damp && !wet) continue;
            double out = radius(q, source);
            boolean dry = !damp;
            double score = (dry ? 4 : 0)
                    + (wet || radius < 6.6 ? Math.min(8.5, out) - Math.min(8.5, radius) : 0) * 1.1
                    - .80 * Math.abs(reach - (small ? 5.45 : 4.55)) + .25 * (turn * Math.sin(angle))
                    + .25 * (x * lastX + z * lastZ);
            if (dry && out >= 7.75) score += small ? 1.8 : 1.1;
            if (losing && d < 6) score += Math.min(reach, 6) * 1.7;
            if (small && dry && radius(b, source) > 4.5 && !facingFlow(q, b)) score += 4.8;
            if (losing && dry && c.sitHome != null && c.sitHome.getWorld() == a.getWorld())
                score -= q.distance(c.sitHome) * .55;
            if (small && t - poured < 54) score += 2 * (Math.min(8.5, out) - Math.min(8.5, radius));
            if (!wet && out < 7.1 && out < radius && t - poured < 32) continue;
            if (!dry && out < radius + .1 && (!losing || reach < d + .6)) continue;
            if (score <= best || !walk(c, p, a, q, wet)) continue;
            if (!damp && (!Landing.safeStep(q) || NarrowLane.unsafe(c, q))) continue;
            double crowd = 0;
            for (var m : role.positions)
                if (!w.getUniqueId().equals(m.id())) {
                    double gap = m.at().distanceSquared(q);
                    if (gap < 2.25) crowd += 1.75 - gap * .7;
                }
            if (score - crowd <= best) continue;
            pick = q;
            best = score - crowd;
        }
        if (pick != null && step(c, s, p, a, pick, nav, wet)) {
            way = pick;
            until = t + 5;
            lastX = (pick.getX() - a.getX()) * .5;
            lastZ = (pick.getZ() - a.getZ()) * .5;
            return true;
        }
        if (!wet && !under && d < 10 && Landing.safeStep(a) && !NarrowLane.unsafe(c, a)
                && (losing || facingFlow(a, b))) {
            Pack.hold(s, nav);
            s.avoiding = s.flank = false;
            s.stride.reset();
            s.precision.fine.clearGuide();
            s.next = 0;
            next = t;
            return true;
        }
        return false;
    }

    private static boolean walk(Companion c, Player p, Location a, Location q, boolean wet) {
        if (wet) return Bank.flooded(c, p, a, q);
        return !water(q) && c.motion.safeCombatPath(a, q) && Traversal.walk(c, a, q, true) != null && Bank.land(a, q);
    }

    void carry(Companion c, Pack.State s, Player p, long now) {
        var w = c.wolf;
        if (sent + 1 != now || way == null || s.goal != way || w.getTarget() != p || c.escape != null
                || c.kite != null || !c.canFight() || w.isInLava() || w.isUnderWater() || w.getFireTicks() > 0
                || c.motion.airborne() || !w.isOnGround() && !w.isInWater() || way.getWorld() != w.getWorld()
                || source == null || !water(source))
            return;
        Location a = w.getLocation();
        if (a.distanceSquared(way) > .10 && a.distanceSquared(way) < 8.41
                && walk(c, p, a, way, advancing || w.isInWater()))
            Precision.steer(w, way,
                    Math.min(Pace.WALK, c.app.cfg.chaseSpeed)
                            * (w.isInWater() ? Math.min(1, c.app.cfg.swimSpeed) : 1));
    }

    private boolean step(Companion c, Pack.State s, Player p, Location a, Location q, Pathfinder nav, boolean wet) {
        if (a.distanceSquared(q) > 7.3 || !Stride.inside(c, p, q) || !walk(c, p, a, q, wet)) return false;
        double pace = Math.min(Pace.WALK, c.app.cfg.chaseSpeed)
                * (c.wolf.isInWater() ? Math.min(1, c.app.cfg.swimSpeed) : 1);
        if (!Precision.steer(c.wolf, q, pace)) return false;
        if (nav.hasPath()) nav.stopPathfinding();
        s.stride.reset();
        s.precision.fine.clearGuide();
        s.next = 0;
        s.goal = q;
        s.controlling = true;
        s.flank = s.avoiding = false;
        sent = c.app.time;
        return true;
    }
}
