package dev.trailfang;

import java.util.List;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.AbstractSkeleton;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Pillager;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/** Step out of the path of a mob's projectile without abandoning the current target or increasing speed. */
final class Sidestep {
    private long at = -100;
    private Vector way;
    private int watching;
    private long seen, raised;

    boolean leads(long now) { return at == now; }

    void tick(Companion c, long now) {
        var w = c.wolf;
        Missiles missiles = c.app.hazards.missiles;
        boolean aiming = w.getTarget() instanceof Pillager || w.getTarget() instanceof AbstractSkeleton;
        if (!missiles.active() && !aiming || c.app.cfg.arrowDodgeMode == Settings.ArrowDodgeMode.OFF
                || c.escape != null || c.intercept != null || c.sitHome != null || c.motion.airborne()
                || c.diving.active || c.reflex.leads(now) || c.shoved.on(w,now)
                || w.getFireTicks() > 0 || w.isInLava() || w.isInWater() || !w.isOnGround()
                || w.getTarget() instanceof Player || w.getTarget() != null && now >= c.nextAttack
                    && Tactics.touches(w,w.getTarget()) && w.hasLineOfSight(w.getTarget())) return;
        Location from = w.getLocation();
        List<Missiles.Flight> shots = missiles.near(from);
        if (shots.isEmpty()) {
            if (aiming) anticipate(c, from, now);
            return;
        }
        Vector speed = w.getVelocity();
        double push = Pace.ground(c) * (1-.546);
        Vector plan = speed.clone().setY(0);
        // A MoveControl order expires after one tick. Predict coasting, not another
        // full step, unless an independent path would actually supply that step.
        if (at < now - 2 && w.getPathfinder().hasPath() && plan.lengthSquared() > .0009)
            plan.normalize().multiply(push);
        else plan.zero();
        double closest = 0;
        Missiles.Flight threat = null;
        for (var f : shots) {
            if (!f.approaching(from)) continue;
            double clearance = f.clearance(from,w.getHeight(),speed,plan.getX(),plan.getZ());
            if (clearance < closest) {
                closest = clearance;
                threat = f;
            }
        }
        if (threat == null) {
            if (aiming && shots.stream().noneMatch(f -> f.approaching(from))) anticipate(c, from, now);
            return;
        }
        Vector flight = threat.direction();
        if (flight.lengthSquared() < .001) return;
        flight.normalize();
        int side = (w.getEntityId() & 1) == 0 ? 1 : -1;
        boolean keep = at >= now - 2 && way != null;
        if (keep) side = way.getZ()*flight.getX()-way.getX()*flight.getZ() >= 0 ? 1 : -1;
        Vector best = null;
        Location spot = null;
        double gain = .03;
        for (int turn : new int[]{side,-side}) for (double share : new double[]{1,.8}) {
            double along = -Math.sqrt(1-share*share);
            Vector heading = new Vector(flight.getX()*along - turn*flight.getZ()*share, 0,
                    flight.getZ()*along + turn*flight.getX()*share);
            double clearance = .35;
            for (var f : shots) {
                if (!f.approaching(from)) continue;
                clearance = Math.min(clearance, f.clearance(from,w.getHeight(),speed,
                        heading.getX()*push, heading.getZ()*push));
            }
            double value = clearance - closest;
            if (keep && way.dot(heading) < 0) value -= .22;
            if (w.getTarget() != null && share < 1 && clearance >= .08) value += .04;
            if (value <= gain || clearance < closest + .025) continue;
            Location pad = pad(c,from,heading,now);
            if (pad == null) continue;
            best = heading;
            spot = pad;
            gain = value;
        }
        if (spot != null) move(c, spot, best, now);
    }

    /** Once a visible weapon is drawn, curve the next few steps. No read of a mob's firing timer. */
    private void anticipate(Companion c, Location from, long now) {
        var w = c.wolf;
        if (!(w.getTarget() instanceof Mob enemy) || enemy.getTarget() != w || !c.canFight() || c.restricted
                || c.kite != null || c.ownerSneaking() || enemy.getWorld() != w.getWorld()) return;
        var delta = enemy.getLocation().subtract(from).toVector().setY(0);
        double d = delta.length();
        if (d < .4 || d > 12 || !w.hasLineOfSight(enemy)) return;
        boolean crossbow = enemy instanceof Pillager;
        boolean loading = crossbow && enemy.hasActiveItem()
                && enemy.getActiveItem().getType() == Material.CROSSBOW;
        if (loading) {
            if (c.nextAttack > now + 12 || d < 1.85) return;
        } else if (crossbow) {
            if (enemy.getEquipment() == null || !Reflex.loaded(enemy.getEquipment().getItemInMainHand())) return;
        } else if (!enemy.hasActiveItem() || enemy.getActiveItem().getType() != Material.BOW
                || enemy.getActiveItemUsedTime() < 14) return;
        if (loading || watching != enemy.getEntityId() || now - seen > 3) {
            watching = enemy.getEntityId();
            raised = now;
        }
        seen = now;
        if (now - raised > (crossbow ? 42 : 8)) return;
        // Do not give up a bite already within reach. During recovery, make
        // room to react to the bolt instead of backing straight down its line.
        boolean recovering = c.nextAttack > now + 3;
        double forward;
        if (loading) {
            // Close while the crossbow is visibly empty. Do not give up the next bite to keep orbiting.
            forward = .98;
        } else if (crossbow) {
            if (recovering) forward = d > 3.25 ? .5 : d > 2 ? -.18 : -.52;
            else forward = d > 3.05 && now - raised > 16 ? .68 : .98;
        } else {
            forward = d > 6 ? .78 : d > 3.65 ? .46 : recovering ? -.65 : .1;
        }
        double across = Math.sqrt(1-forward*forward);
        delta.normalize();
        int side = (w.getEntityId() & 1) == 0 ? 1 : -1;
        if (at >= now-2 && way != null)
            side = delta.getX()*way.getZ() - delta.getZ()*way.getX() >= 0 ? 1 : -1;
        for (int turn : new int[]{side,-side}) {
            Vector step = new Vector(delta.getX()*forward - turn*delta.getZ()*across, 0,
                    delta.getZ()*forward + turn*delta.getX()*across);
            Location spot = pad(c,from,step,now);
            if (spot != null) {
                move(c,spot,step,now);
                return;
            }
        }
    }

    private void move(Companion c, Location spot, Vector best, long now) {
        var w = c.wolf;
        var nav = w.getPathfinder();
        if (Precision.steer(w,spot,Pace.WALK)) {
            if (nav.hasPath()) nav.stopPathfinding();
        } else {
            if (!c.app.reservePath()) return;
            var path = nav.findPath(spot);
            if (path == null || !path.canReachFinalPoint() || !c.goal.usable(path,false)
                    || !nav.moveTo(path,Pace.WALK)) return;
        }
        way = best;
        at = now;
    }

    private static Location pad(Companion c, Location from, Vector heading, long now) {
        for (double length : new double[]{1.55, 1.03}) {
            Location to = from.clone().add(heading.getX()*length,0,heading.getZ()*length);
            Location end = Traversal.walk(c,from,to,true);
            if (end == null || Math.abs(end.getY()-from.getY()) > .55 || !c.motion.safeCombatPath(from,end)
                    || Landing.touchesSculk(end) || Evasion.crowd(c,end,now) > .7
                    || Traversal.surface(c,end.clone().add(.32*heading.getX(),0,.32*heading.getZ()),.55,.55) == null
                    || !end.getWorld().getNearbyLivingEntities(end,.48,.65,e -> e != c.wolf).isEmpty()) continue;
            return end;
        }
        return null;
    }
}
