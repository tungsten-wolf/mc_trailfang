package dev.trailfang;

import com.destroystokyo.paper.entity.ai.GoalKey;
import com.destroystokyo.paper.entity.ai.GoalType;
import dev.trailfang.CombatObservation.Defense;
import dev.trailfang.CombatObservation.Move;
import dev.trailfang.MeleeEntry.Step;
import java.util.EnumSet;
import org.bukkit.Location;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Piglin;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.util.Vector;

import static dev.trailfang.Step.horizontal;

/** Move around the piglin that is actually holding the spear. Its own AI decides
 * who draws the charge. A change of victim immediately changes the roles. */
final class PiglinGuard extends WolfGoal {
    private static final double ARC_SQ = 7.5 * 7.5, RETURN_SQ = 11.5 * 11.5;
    private final Companion pet;
    private long dodged = -100, turned = -100, deadline, contactAt = -100, ran = -100;
    private long savedAt = -100;
    private int enemy, shoulder, turning, runningFrom;
    private long lastStep = -100;
    private int circling;

    PiglinGuard(Companion pet) {
        super(pet);
        this.pet = pet;
    }

    // A vanilla leap applies its impulse in start(), even on the tick that
    // TrackGoal takes MOVE. Claim only JUMP before that roll, only on dry ground.
    @Override public GoalKey<Wolf> getKey() { return pet.app.spearGoalKey; }
    @Override public EnumSet<GoalType> getTypes() { return EnumSet.of(GoalType.JUMP); }
    @Override boolean canStart() {
        return (dodging(pet.app.time) || applies(pet, pet.wolf.getTarget()))
            && pet.free() && pet.wolf.isOnGround() && !pet.wolf.isInWater() && !pet.wolf.isInLava();
    }
    @Override void run() {}

    // The next sweep can arrive before the ordinary knockback guard expires.
    // Only accept a walking input after touchdown, never alter the impulse.
    static boolean landed(Companion c, Mob mob) {
        long elapsed = c.melee.sinceHit(mob, c.app.time);
        return c.wolf.isOnGround() && elapsed >= 6 && elapsed <= 14;
    }

    // A push without damage unlocks escape only. A shove by a second
    // enemy must not also unlock a flank or an early counterattack.
    static boolean canRun(Companion c, Mob mob) {
        return landed(c, mob) || c.wolf.isOnGround() && c.shoved.afterPushFrom(c.app.time, mob.getEntityId())
                && c.piglin.ranFrom(mob, c.app.time);
    }

    boolean dodging(long now) { return dodged == now; }

    boolean running(long now) { return ran == now; }

    // The wait cannot restart on each tick or on a different pursuer.
    boolean saveBite(long now) {
        if (now - savedAt >= 18) savedAt = now;
        return now - savedAt < 4;
    }

    // Remember only the last carrier ID. This permits a fresh look when a
    // retreat ends, never a movement request without a visible approach.
    boolean recent(long now) { return now > ran && now-ran <= 12; }

    boolean ranFrom(Mob mob, long now) {
        return runningFrom == mob.getEntityId() && recent(now);
    }

    static boolean applies(Companion c, LivingEntity target) {
        return target instanceof Piglin pig && c.app.cfg.meleeEntry && !c.app.cfg.hitboxMeshCombat
            && !pig.isInsideVehicle() && (SpearSpace.armed(pig) || SpearSpace.active(pig));
    }

    // Horizontal coordinates in the piglin's frame. Positive forward points
    // toward its current victim. Use its gaze during a target transition.
    record Line(double dx, double dz, double gap, double x, double z, double front, double side) {
        static Line of(double dx, double dz, double fx, double fz) {
            double gap = Math.hypot(dx, dz), n = Math.hypot(fx, fz);
            if (n < .05) {
                fx = gap < .05 ? 1 : dx;
                fz = gap < .05 ? 0 : dz;
                n = Math.hypot(fx, fz);
            }
            double x = fx / n, z = fz / n;
            return new Line(dx, dz, gap, x, z, dx*x + dz*z, dz*x - dx*z);
        }

        boolean flank() { return Math.abs(front) <= .61*gap; }
        double approach(Vector v) { return (v.getX()*dx + v.getZ()*dz) / Math.max(.01, gap); }
    }

    static Line line(Location at, Mob mob) {
        LivingEntity target = mob.getTarget();
        double dx = at.getX() - mob.getX(), dz = at.getZ() - mob.getZ();
        if (target != null && target.getWorld() == at.getWorld())
            return Line.of(dx, dz, target.getX()-mob.getX(), target.getZ()-mob.getZ());
        Vector dir = mob.getEyeLocation().getDirection();
        return Line.of(dx, dz, dir.getX(), dir.getZ());
    }

    private int choose(Companion c, Mob mob, Line l, long now) {
        if (mob.getEntityId() != enemy || now-turned > 5 || Math.abs(l.side) > .52) {
            enemy = mob.getEntityId();
            if (Math.abs(l.side) > .12) shoulder = l.side > 0 ? 1 : -1;
            else {
                Vector v = c.wolf.getVelocity();
                double turn = v.getZ()*l.x - v.getX()*l.z;
                shoulder = Math.abs(turn) > .04 ? turn > 0 ? 1 : -1 : (c.wolf.getEntityId() & 1)*2 - 1;
            }
        }
        turned = now;
        return shoulder;
    }

    // If another member is drawing this charge, finish the turn before biting.
    // Recheck contact and attack readiness on the next tick. A blocked step,
    // a vulnerable owner or loss of ground must never reserve a bite.
    boolean turn(Companion c, Mob mob, long now) {
        if (c.solo || !(mob.getTarget() instanceof Wolf mate) || mate == c.wolf
                || !c.ownerId.equals(mate.getOwnerUniqueId()) || !MeleeEntry.ground(c,mob)) return false;
        Location at = c.wolf.getLocation();
        Line l = line(at, mob);
        if (l.front >= -.69*l.gap || l.gap < .28) return false;
        Player p = c.owner();
        if (p == null || p.getWorld() != at.getWorld() || p.isSneaking()
                || p.getLocation().distanceSquared(mob.getLocation()) < 8) return false;
        if (turning != mob.getEntityId() || now-contactAt > 5) {
            turning = mob.getEntityId();
            deadline = now + 8;
        }
        contactAt = now;
        if (now >= deadline) return false;
        int sign = choose(c, mob, l, now);
        double across = sign * 1.42 - l.side;
        double f = .1 - l.front;
        if (!walk(c, p, mob, at, l.x*f-l.z*across, l.z*f+l.x*across, Defense.FLANK)) return false;
        c.goal.spearStep(mob, now);
        c.goal.steeredAt(mob, now);
        return true;
    }

    Step approach(Companion c, Mob mob, Location at, long now, boolean contact) {
        if (dodging(now)) return Step.SHIFT;
        Player owner = c.owner();
        if (owner == null || owner.getWorld() != at.getWorld() || !c.wolf.hasLineOfSight(mob)) return Step.NORMAL;
        Line l = line(at, mob);
        if (l.gap > 13.5) return Step.WALK;
        double rise = mob.getY() - at.getY();
        if (!mob.isOnGround() && rise > 1.25 && mob.getVelocity().getY() < -.18 && l.gap < 5)
            return Step.COAST;
        if (owner.isSneaking() || Math.abs(rise) > 1.26 || !MeleeEntry.ground(c,mob))
            return Step.WALK;
        var w = SpearSpace.active(mob) ? SpearSpace.read(c, mob) : null;
        if (w != null) c.observation.spear(mob, now, w);
        if (l.gap < .25) return Step.COAST;
        boolean self = mob.getTarget() == c.wolf;
        int sign = choose(c, mob, l, now);
        Vector v = mob.getVelocity();
        double closing = l.approach(v);
        if (contact && w != null && w.room() > 0 && l.gap < 1.1 && closing > -.028) {
            c.observation.defense(Defense.INSIDE, now);
            return Step.COAST;
        }
        boolean ok = false;
        if (w != null && (self || l.front > 0 && Math.abs(l.side) < .82))
            ok = run(c, owner, mob, at, l, v, closing, w);
        if (!ok) ok = flank(c, owner, mob, at, l, sign, self, closing, w);
        if (ok) {
            c.goal.spearStep(mob, now);
            return Step.SHIFT;
        }
        c.observation.move(Move.BRAKE, mob, now);
        return Step.COAST;
    }

    private boolean flank(Companion c, Player owner, Mob mob, Location at, Line l, int sign, boolean self,
                          double closing, SpearSpace.Window w) {
        // The victim turns across the approach. Chase a retreat through a shoulder,
        // never straight up the shaft. Packmates head for either side, including
        // when starting behind a piglin which can reverse into them.
        boolean press = closing < -.028 && l.gap < 5.2 && (mob.isOnGround() || mob.getNoDamageTicks() > 7);
        Defense action = press ? Defense.PRESS : Defense.FLANK;
        if (self) {
            // When the next shove could put us off the edge, choose the
            // shoulder with a way back to the pack.
            if (!press && horizontal(at, owner.getLocation()) > 13*13 && l.gap > 1.1
                    && SpearRun.shortRunway(c, at, l.dx*6.5/l.gap, l.dz*6.5/l.gap)) {
                double cross = l.x*(owner.getZ()-at.getZ()) - l.z*(owner.getX()-at.getX());
                if (Math.abs(cross) > 1.2) sign = cross > 0 ? 1 : -1;
            }
            double inward = approachWeight(press, w, l.gap, horizontal(at, owner.getLocation()));
            if (!press && w != null && w.waitTicks() <= 5 && l.gap >= 1.25 && l.gap <= 5
                    && horizontal(at, owner.getLocation()) < 5*5 && c.solo && c.wolf.getHealth() > .5*c.maxHP())
                sign = awayFromOwner(l, sign, owner.getX()-mob.getX(), owner.getZ()-mob.getZ());
            double side = Math.sqrt(1-inward*inward) * sign;
            if (walk(c, owner, mob, at, -l.x*inward - l.z*side, -l.z*inward + l.x*side, action)) return true;
            if (walk(c, owner, mob, at, -l.x*inward + l.z*side, -l.z*inward - l.x*side, action)) return true;
            // If both forward arcs put us in the owner's space, keep moving
            // across the line. Don't freeze with the owner between us and the tip.
            if (horizontal(at, owner.getLocation()) > 4 || !press) return false;
            return walk(c, owner, mob, at, -l.z*sign, l.x*sign, Defense.FLANK)
                || walk(c, owner, mob, at, l.z*sign, -l.x*sign, Defense.FLANK);
        }
        // When it is after the owner there is less time to intercept. Cut
        // across sooner, but still leave a shoulder between us and the tip.
        boolean guard = mob.getTarget() == owner;
        // From behind a moving owner, meet the near shoulder first.
        boolean behind = guard && l.gap > 2.8
            && l.front > Math.hypot(owner.getX()-mob.getX(), owner.getZ()-mob.getZ()) + .5;
        double lateral = sign * (l.flank() || behind ? .82 : guard ? 1.05 : 1.65) - l.side;
        double f = l.front < -.67*l.gap ? .12 - .66*l.front : (behind ? 1.33 : guard ? .28 : .15) - l.front;
        // A moving shoulder crosses the wolf's path before its next turn.
        // Meet it on the owner's side instead of stepping right past it.
        if (guard && !behind && w != null && l.gap < 2.95 && l.front > -.4 && l.front < 1.8
                && Math.abs(l.side) > 1.2) {
            Vector v = mob.getVelocity();
            double speed = v.getX()*l.x+v.getZ()*l.z;
            if (speed > .05) f += Math.min(.56,speed*3.6);
        }
        if (behind && Math.abs(l.side) < .73) {
            lateral = sign * Math.max(1, Math.abs(lateral));
            f = Math.max(f, -Math.abs(lateral)*2.3);
        } else if (!behind && l.front > 0 && Math.abs(l.side) < (guard ? 1.04 : 1.28)) {
            lateral = sign * Math.max(.65, Math.abs(lateral));
            f = Math.max(f, -Math.abs(lateral)*(guard && l.gap > 4.1 ? 1.35 : .92));
        }
        if (walk(c, owner, mob, at, l.x*f - l.z*lateral, l.z*f + l.x*lateral, action)) return true;
        return walk(c, owner, mob, at, -l.z*sign, l.x*sign, Defense.FLANK)
            || walk(c, owner, mob, at, l.z*sign, -l.x*sign, Defense.FLANK);
    }

    // The piglin is aiming at us. If a two-block turn would draw the
    // shaft through the owner, try the other shoulder first. Both
    // choices must still pass the usual terrain and owner checks.
    static int awayFromOwner(Line l, int sign, double ox, double oz) {
        double across = l.x*oz - l.z*ox;
        double ahead = l.x*ox + l.z*oz;
        if (ahead > .25 && ahead < l.gap + 2 && sign*across > .35 && Math.abs(across) < 3.25
                && SpearSpace.clearance(ox,oz,l.dx-2*l.z*sign,l.dz+2*l.x*sign) < 1.3)
            return -sign;
        return sign;
    }

    // The remaining component always goes across the line of attack.
    static double approachWeight(boolean press, SpearSpace.Window w, double gap, double homeSq) {
        if (press) return .8;
        if (w == null || w.waitTicks() > 5 || gap >= 4.8) return gap > 2 ? .58 : .25;
        if (gap < 1.25) return 0;
        return gap > 3 && homeSq > RETURN_SQ ? .23 : -.30;
    }

    static boolean breakOff(double gap, double relative) {
        return gap > 4.15 || relative <= 1.2 && gap > 2.9;
    }

    static boolean inWindow(double gap, int wait, boolean far, boolean wounded) {
        if (far) return gap <= 6.4;
        return wait <= 5 && gap <= (wounded ? 5.8 : 4.7);
    }

    static double arcSign(double cross, double across, boolean leaving, double preferred) {
        // Near the line through the owner, reversing the turn costs several
        // strides. Finish the current bend before choosing the homeward side.
        if (leaving && Math.abs(across) > .067 && Math.abs(cross) < 12) return Math.signum(across);
        return preferred;
    }

    static boolean alongEdge(boolean leaving, double across, double turn) {
        // Keep lateral momentum only if already travelling along this edge.
        return leaving && across*turn > .06;
    }

    // If the tip is about to arrive before we can get inside, preserve as much
    // speed in the same direction as possible. Keep the owner out of the run.
    private boolean run(Companion c, Player owner, Mob mob, Location at, Line l, Vector v, double closing,
                        SpearSpace.Window w) {
        if (closing < .035 || l.gap < .95 || w.room() > 0) return false;
        double home = horizontal(at, owner.getLocation());
        boolean far = home > 15*15 && !c.canFight();
        boolean wounded = home > 9*9 && ranFrom(mob, c.app.time) && c.wolf.getHealth() <= .5*c.maxHP();
        if (!inWindow(l.gap, w.waitTicks(), far, wounded)) return false;
        if (home > RETURN_SQ && c.canFight() && c.wolf.getHealth() >= c.maxHP()*.52
                && (breakOff(l.gap, w.speed()) || home > 14*14 && l.gap > 2.83 && w.speed() < 3.75)) return false;
        double x = v.getX(), z = v.getZ(), speed = Math.hypot(x,z);
        if (closing < .65*speed) return false;
        x /= speed;
        z /= speed;
        double ox = owner.getX() - mob.getX(), oz = owner.getZ() - mob.getZ();
        if (SpearSpace.clearance(ox,oz,l.dx+4*x,l.dz+4*z) < Math.min(2.5,Math.hypot(ox,oz))-.1)
            return false;
        // Curve back towards the pack as the charge slows. Wounded wolves
        // retain the option to run further if they cannot safely turn yet.
        if (!far && home > 13*13 && l.gap > 1.25 && SpearRun.shortRunway(c, at, x*6.4, z*6.4)) {
            double turn = Math.copySign(1, x*oz-z*ox);
            if (walk(c,owner,mob,at,x-z*turn,z+x*turn,Defense.RUN_WITH)) return true;
        }
        if (far && l.gap > 1.7) {
            double cross = x*oz - z*ox;
            boolean leaving = x*ox + z*oz < -1;
            Vector stride = c.wolf.getVelocity();
            double across = x*stride.getZ() - z*stride.getX();
            double preferred = Math.abs(cross) < .7 ? choose(c,mob,l,c.app.time) : Math.signum(cross);
            double sign = arcSign(cross, across, leaving, preferred);
            double turn = sign * (leaving ? .9 : .25);
            if (walk(c,owner,mob,at,x-z*turn,z+x*turn,Defense.RUN_WITH)
                    || walk(c,owner,mob,at,x+z*turn,z-x*turn,Defense.RUN_WITH)) return true;
            // Both shallow turns failed. Leave the unsafe line at a sharper
            // angle, still keeping 55% of the input along the charge.
            turn = sign*1.52;
            if (walk(c,owner,mob,at,x-z*turn,z+x*turn,Defense.RUN_WITH)
                    || walk(c,owner,mob,at,x+z*turn,z-x*turn,Defense.RUN_WITH)) return true;
            // Near a drop even those turns can run out of ground. Follow
            // the edge with a quarter of the stride along the charge. If
            // already clear, never cut back across the path of the tip.
            double offset = x*l.dz - z*l.dx;
            boolean outside = Math.abs(offset) > 1.2;
            double edge = outside ? Math.signum(offset) : sign;
            turn = edge * 3.74;
            if (walk(c,owner,mob,at,x-z*turn,z+x*turn,Defense.RUN_WITH)) return true;
            // If the charge points directly towards the drop, the remaining
            // safe lane may be nearly parallel to the edge. Take it before
            // reversing the bend and crossing the spear again.
            if (alongEdge(leaving, across, edge)
                    && walk(c,owner,mob,at,.06*x-z*edge,.06*z+x*edge,Defense.RUN_WITH)) return true;
            if (outside) return false;
            if (walk(c,owner,mob,at,x+z*turn,z-x*turn,Defense.RUN_WITH)) return true;
        } else if (home > ARC_SQ && l.gap > 2.3 && c.canFight()) {
            double cross = x*oz-z*ox;
            double sign = Math.abs(cross) < .7 ? choose(c,mob,l,c.app.time) : Math.signum(cross);
            boolean leaving = home > 10*10 && x*ox + z*oz < -1;
            double turn = sign * (leaving ? w.speed() > 4 ? .31 : .64 : w.speed() > 4 ? .19 : .38);
            if (walk(c,owner,mob,at,x-z*turn,z+x*turn,Defense.RUN_WITH)) return true;
        }
        return walk(c,owner,mob,at,x,z,Defense.RUN_WITH);
    }

    // A kiting wolf is already the piglin's chosen victim. Cross the path
    // to the owner before the charge, then carry the tip past the other wolves.
    boolean lure(Companion c, Mob mob, Player owner, Location at) {
        if (c.solo || !applies(c,mob) || !MeleeSafety.pursuit(c,mob,owner)
                || !c.wolf.isOnGround() || owner.isSneaking()
                || Math.abs(at.getY()-mob.getY()) > 1.25 || !c.canFight()) return false;
        Line l = line(at,mob);
        if (l.gap < .45 || l.gap > 9.5) return false;
        double hx = owner.getX()-mob.getX(), hz = owner.getZ()-mob.getZ();
        double hazard = SpearSpace.clearance(hx,hz,l.dx+l.x*4,l.dz+l.z*4);
        if (hazard > 2.45) return false;
        int sign = choose(c,mob,l,c.app.time);
        double lateral = l.x*hz - l.z*hx;
        if (Math.abs(lateral) > .1) sign = lateral > 0 ? -1 : 1;
        if (!walk(c, owner, mob, at, -l.z*sign, l.x*sign, Defense.PULL)) return false;
        dodged = c.app.time;
        if (c.wolf.getPathfinder().hasPath()) c.wolf.getPathfinder().stopPathfinding();
        return true;
    }

    boolean peel(Companion c, Mob mob, Player owner, Location at) {
        if (!applies(c,mob) || !SpearSpace.active(mob) || !mob.isOnGround() || !c.wolf.isOnGround()
                || owner.isSneaking() || c.shoved.on(c.wolf, c.app.time) && !canRun(c, mob)
                || Math.abs(mob.getY()-at.getY()) > .4)
            return false;
        var w = SpearSpace.read(c,mob);
        if (w == null) return false;
        Line l = line(at,mob);
        Vector v = mob.getVelocity();
        boolean moved = run(c,owner,mob,at,l,v,l.approach(v),w);
        if (moved) c.observation.spear(mob,c.app.time,w);
        return moved;
    }

    static boolean walk(Companion c, Player owner, Mob mob, Location at, double x, double z, Defense action) {
        double length = Math.hypot(x,z);
        if (length < .06) return false;
        x /= length;
        z /= length;
        PiglinGuard guard = c.piglin;
        long elapsed = c.app.time - guard.lastStep;
        if (action == Defense.FLANK && mob.getEntityId() == guard.circling && elapsed >= 0 && elapsed <= 2
                && c.wolf.getHealth() > c.maxHP() * .5 && horizontal(at,owner.getLocation()) < 12*12) {
            Vector v = c.wolf.getVelocity();
            double pace = Math.hypot(v.getX(),v.getZ());
            double dot = v.getX()*x + v.getZ()*z;
            if (pace > .055 && pace < .24 && dot < .86*pace && dot > -.86*pace) {
                double sx = v.getX()*.63/pace + x*.37, sz = v.getZ()*.63/pace + z*.37;
                double n = Math.hypot(sx,sz);
                double dx = mob.getX()-at.getX(), dz = mob.getZ()-at.getZ();
                // Ease out of the turn only if it won't cut closer across the spear.
                if ((sx*dx+sz*dz)/n <= x*dx+z*dz + .03 && dx*dx+dz*dz > (mob.getTarget()==owner ? 9 : 2.25)
                        && step(c,owner,mob,at,sx/n,sz/n,action)) return true;
            }
        }
        return step(c,owner,mob,at,x,z,action);
    }

    private static boolean step(Companion c, Player owner, Mob mob, Location at, double x, double z, Defense action) {
        PiglinGuard guard = c.piglin;
        if (action == Defense.RUN_WITH || action == Defense.PRESS
                || action == Defense.FLANK && horizontal(at, owner.getLocation()) > 12*12) {
            // Leave room for inertia and knockback after the next stride.
            // On a long chase, leave space to land after a possible second
            // knockback. A wolf in midair cannot correct a step at the lip.
            double reserve = action == Defense.RUN_WITH && horizontal(at, owner.getLocation()) > 10*10 ? 4.3 : 2.9;
            Location prev = at;
            for (double i = 1.4; i <= reserve; i += .7) {
                Location stop = at.clone().add(x*i,0,z*i);
                if (!Traversal.loaded(stop)) return false;
                if (prev.getY() != at.getY() || !Landing.platform(stop)) {
                    stop.setY(prev.getY());
                    stop = Traversal.walk(c, prev, stop, true);
                    if (stop == null || Math.abs(stop.getY()-prev.getY()) > .501) return false;
                }
                if (!c.motion.safeCombatPath(at,stop) || c.hazardAt(stop) || !Footing.clear(at,stop)) return false;
                prev = stop;
            }
        }
        // Do not outrun the horse and surrender the space next to the owner.
        // Wait for forward motion before easing off the movement input.
        double pace = Pace.WALK;
        if (action == Defense.RUN_WITH && mob.isInsideVehicle()
                && horizontal(at,owner.getLocation()) < 42.25) {
            var v = c.wolf.getVelocity();
            if (v.getX()*x + v.getZ()*z > .09) pace = .7;
        }
        // Once moving with the charge, shorten the stride to keep the assigned
        // attacker in reach of a bite. Keep the same heading.
        if (action == Defense.RUN_WITH && mob.getTarget() == owner
                && c.nextAttack <= c.app.time + 2 && c.wolf.getTarget() == mob
                && c.canFight() && horizontal(at, owner.getLocation()) < 25) {
            Vector stride = c.wolf.getVelocity();
            if (stride.getX()*x + stride.getZ()*z > .025) pace = .48;
        }
        if (!MeleeEntry.spearStep(c,owner,at,x,z,pace)) return false;
        long now = c.app.time;
        guard.lastStep = now;
        guard.circling = mob.getEntityId();
        if (!mob.isInsideVehicle() && (action == Defense.PULL || action == Defense.FLANK || action == Defense.RUN_WITH)
                && x*(mob.getX()-at.getX())+z*(mob.getZ()-at.getZ()) < .35) {
            // Keep the nose on the outgoing path rather than whipping the
            // head between both shoulders to stare at a pursuer behind us.
            Vector v = c.wolf.getVelocity();
            double speed = Math.hypot(v.getX(),v.getZ());
            double bias = speed > .06 && v.getX()*x+v.getZ()*z > -.6*speed ? 1.4/speed : 0;
            c.wolf.lookAt(at.clone().add(x+v.getX()*bias,c.wolf.getEyeHeight(),z+v.getZ()*bias), 22F, 12F);
        }
        if (action == Defense.RUN_WITH) {
            c.motion.runningWithSpear();
            c.piglin.ran = now;
            c.piglin.runningFrom = mob.getEntityId();
            c.observation.running(c, mob, x, z);
        }
        if (action == Defense.DROP || action == Defense.RUN_WITH) {
            c.piglin.dodged = now;
            if (c.wolf.getPathfinder().hasPath()) c.wolf.getPathfinder().stopPathfinding();
        }
        c.observation.move(action == Defense.FLANK || action == Defense.PRESS ? Move.WALK : Move.EVADE, mob, now);
        c.observation.defense(action, now);
        return true;
    }
}
