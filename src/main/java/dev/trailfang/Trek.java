package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import dev.trailfang.AtlasSearch.Mode;
import dev.trailfang.AtlasSearch.Pad;
import dev.trailfang.AtlasSearch.Way;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.util.Vector;

/**
 * Takes one wolf along a way that the ordinary pathfinding does not find: over ladders and vines, across wide gaps,
 * down into water, through caves and mazes. {@link Atlas} looks for the way in the background while the wolf goes on
 * as usual. Close to the end the usual rules take over again. Never used against players.
 */
final class Trek {
    private enum Kind { FOLLOW, HUNT }

    /** Ticks without an ordinary way before a search is worth it. */
    private static final int PATIENCE = 3;
    /** A longer way than this is not worth walking when the owner can be joined instead. */
    static final int LONGEST = 200;
    private static final int STUCK = 22;
    private static final double RANGE = 72;
    private static final int LIMIT = 24000;

    private Kind kind;
    private Atlas.Job job;
    private Location asked;
    private List<Pad> pads;
    private int next;
    private Location goal;
    private World world;
    private long at = -100, movedAt, retry, launched, checked = -100, soughtAt = -100;
    private int bad, failures;
    private Location anchor;
    private boolean flying;
    private int flight;
    
    private Location aim;

    /** True in a tick in which this moves the wolf. Everything else that would steer it waits. */
    boolean leads(long now) {
        return this.at == now;
    }

    static final boolean LOG = System.getenv("TREKLOG") != null; //DBG
    private void log(long now, String m) { if (LOG) System.out.println("TREK " + now + " " + Integer.toHexString(this.hashCode() & 0xfff) + " " + m); } //DBG

    static boolean leads(Companion c, long now) {
        return c.trek != null && c.trek.leads(now);
    }

    boolean active() {
        return this.pads != null;
    }

    boolean airborne() {
        return this.pads != null && this.flying;
    }

    /** The game hops whenever a block holds any shape at all. On stairs and slabs that only costs time. */
    boolean walking(long now) {
        return this.leads(now) && !this.flying && this.next < this.pads.size() && this.pads.get(this.next).way() == Way.WALK
            && this.pads.get(this.next).mode() == Mode.GROUND;
    }

    /** Whether to let the wolf arrive on foot. */
    boolean promising(long now) {
        return this.pads != null ? this.left() <= LONGEST : this.job != null && now - this.job.asked < 20;
    }

    private double left() {
        return this.pads.getLast().ticks() - this.pads.get(Math.min(this.next, this.pads.size() - 1)).ticks();
    }

    void stop() {
        if (this.job != null) this.job.dropped = true;
        this.job = null;
        this.pads = null;
        this.flying = false;
        this.aim = null;
        this.bad = 0;
    }

    private boolean give(long now, int pause) {
        if (LOG) log(now, "give next=" + this.next + "/" + this.pads.size() + " " + (this.next < this.pads.size() ? this.pads.get(this.next) : "end") + " moved=" + this.movedAt + " by " + StackWalker.getInstance().walk(f -> f.skip(1).findFirst().get().getLineNumber())); //DBG
        this.stop();
        this.retry = now + pause;
        return false;
    }

    private boolean fit(Companion c, Player owner, long now) {
        Wolf w = c.wolf;
        return c.free() && w.getWidth() <= .62 && w.getHeight() <= .87 && c.sitHome == null && c.escape == null && c.kite == null
            && c.intercept == null && !c.diving.active && !c.rest.deepOwner && c.rest.spot == null && !c.transferring && !c.paused
            && !c.shoved.on(w, now) && !c.motion.needsRescue && !c.motion.persistentDanger && !c.motion.blastRescue && !c.ownerSneaking() && w.getFireTicks() <= 0 && !w.isInLava() && !w.isInPowderedSnow()
            && !c.reflex.leads(now) && !c.piglin.dodging(now) && !(w.getTarget() instanceof Player)
            && (this.flying || !c.motion.airborne()) && Precision.controlled(w)
            && (owner == null || !WingLanding.waiting(owner, now) && c.app.columns.waiting(c, owner) == null);
    }

    /** Runs once in a tick, before the usual care for ledges and speed. */
    boolean tick(Companion c, Player owner, long now) {
        Settings cfg = c.app.cfg;
        if (cfg == null || !cfg.trek || !this.fit(c, owner, now)) {
            this.stop();
            return false;
        }
        if (c.sidestep.leads(now)) return false;
        Location from = c.wolf.getLocation();
        LivingEntity foe = c.wolf.getTarget();
        Kind want = foe instanceof Mob ? Kind.HUNT : foe == null && owner != null && (this.pads != null || c.goal.followingOwner()) ? Kind.FOLLOW : null;
        LivingEntity to = want == Kind.HUNT ? foe : want == Kind.FOLLOW ? owner : null;
        if (to == null || to.getWorld() != from.getWorld() || !to.isValid() || this.world != from.getWorld()
                || want == Kind.HUNT && (owner == null || !c.canFight() || !c.app.combat.eligible(c, owner, foe))) {
            this.stop();
            this.world = from.getWorld();
            return false;
        }
        if (want != this.kind) {
            // In the air or on a ladder the old way is still the best one to land from.
            if (this.pads != null && this.midway(c)) return this.drive(c, from, now);
            this.stop();
            this.kind = want;
            this.retry = Math.min(this.retry, now);
        }
        Location end = to.getLocation();
        double gap = from.distance(end);
        boolean level = Math.abs(end.getY() - from.getY()) < 1.3;
        boolean near = level && gap < (want == Kind.HUNT ? 3.2 : 2.9) && c.wolf.hasLineOfSight(to);
        if (near && !this.midway(c)) {
            this.stop();
            this.failures = 0;
            return false;
        }
        this.collect(c, from, now);
        if (this.pads == null) {
            if (this.wanted(c, from, end, gap, now)) this.ask(c, from, end, now);
            return false;
        }
        // The target has moved on. Go along the known way until the new one is there.
        double moved = this.goal.distance(end);
        if (this.job == null && now >= this.soughtAt + 10 && moved > Math.max(1.5, this.left() / AtlasSearch.WALK * .2) && !this.midway(c))
            this.ask(c, from, end, now);
        if (moved > 12 && this.job == null && now > this.soughtAt + 30) return this.give(now, 5);
        return this.drive(c, from, now);
    }

    private boolean midway(Companion c) {
        if (this.pads == null || this.next >= this.pads.size()) return false;
        return this.flying || this.pads.get(this.next).mode() == Mode.CLIMB || !c.wolf.isOnGround() && !c.wolf.isInWater();
    }

    /** Whether the game's own way there is no use. */
    private boolean wanted(Companion c, Location from, Location end, double gap, long now) {
        if (this.job != null || now < this.retry || gap < 3.5 && Math.abs(end.getY() - from.getY()) < 1.3 || gap > RANGE) {
            return false;
        }
        if (!c.wolf.isOnGround() && !c.wolf.isInWater() && !c.wolf.isClimbing()) return false;
        PathResult path = c.wolf.getPathfinder().hasPath() ? c.wolf.getPathfinder().getCurrentPath() : null;
        boolean good = c.goal.route.steering(now) && !c.goal.route.status().equals("SEARCH")
            || path != null && path.canReachFinalPoint() && path.getFinalPoint() != null
                && path.getFinalPoint().distanceSquared(end) < 12.25 && c.goal.followStall() < 14;
        this.bad = good ? 0 : this.bad + 1;
        return this.bad >= PATIENCE;
    }

    private void ask(Companion c, Location from, Location end, long now) {
        AtlasBody body = c.app.atlas.live(from.getWorld());
        int gx = end.getBlockX(), gz = end.getBlockZ();
        double gy = end.getY();
        if (!body.at(gx, end.getBlockY(), gz).water && !body.at(gx, end.getBlockY(), gz).climb) {
            // Someone in the middle of a jump, or with a foot over the edge.
            double t = body.floorAt(end.getX(), end.getZ(), gy - 3.2, gy + .1);
            if (!Double.isNaN(t)) gy = t;
        }
        int x = from.getBlockX(), z = from.getBlockZ();
        double y = from.getY();
        if (this.pads != null) {
            // Start a little ahead, so that the wolf need not turn back when the answer comes.
            Pad ahead = this.pads.get(Math.min(this.next, this.pads.size() - 1));
            x = AtlasBody.floor(ahead.x());
            z = AtlasBody.floor(ahead.z());
            y = ahead.y();
        }
        else if (Double.isNaN(body.stand(x, z, y - 1.2, y + .7)) && !body.at(x, AtlasBody.floor(y + .1), z).water
                && !body.at(x, AtlasBody.floor(y + .1), z).climb) {
            // With more than half of the body over an edge. Begin where the feet still are.
            double least = .9 * .9;
            for (int a = from.getBlockX() - 1; a <= from.getBlockX() + 1; a++) for (int b = from.getBlockZ() - 1; b <= from.getBlockZ() + 1; b++) {
                double d = square(a + .5 - from.getX()) + square(b + .5 - from.getZ());
                if (d >= least || Double.isNaN(body.stand(a, b, y - .3, y + .3))) continue;
                least = d;
                x = a;
                z = b;
            }
        }
        Settings cfg = c.app.cfg;
        this.soughtAt = now;
        this.job = c.app.atlas.ask(from.getWorld(), new AtlasSearch.Request(x, z, y, gx, gz, gy, cfg.jump, cfg.trekClimb,
            cfg.trekDive && c.wolf.getHealth() > 6, LIMIT), now);
        this.asked = end.clone();
    }

    private void collect(Companion c, Location from, long now) {
        if (this.job == null || this.job.result == null) return;
        AtlasSearch.Result found = this.job.result;
        if (LOG) log(now, "found " + found.end() + " pads=" + found.pads().size() + " ticks=" + (int) found.ticks() + " exp=" + found.expanded() + " after=" + (now - this.job.asked) + " ms=" + this.job.nanos / 1e6 + " ask=" + this.job.ask + " hp=" + c.wolf.getHealth() + " rounds=" + this.job.rounds + " " + c.app.atlas.fault); //DBG
        if (LOG && found.pads().size() < 60) for (Pad p : found.pads()) System.out.print(p.way() + "/" + p.mode() + "(" + p.x() + "," + p.y() + "," + p.z() + ") "); //DBG
        this.job = null;
        if (found.end() != AtlasSearch.End.FOUND || found.pads().size() < 2) {
            if (this.pads == null) {
                this.failures = Math.min(5, this.failures + 1);
                this.retry = now + (10L << this.failures);
            }
            return;
        }
        if (this.kind == Kind.FOLLOW && found.ticks() > LONGEST * 1.5) {
            this.retry = now + 40;
            return;
        }
        int nearest = -1;
        double least = 1.6 * 1.6;
        for (int i = 0; i < Math.min(8, found.pads().size()); i++) {
            Pad p = found.pads().get(i);
            if (Math.abs(p.y() - from.getY()) > 1.2) continue;
            double d = square(p.x() - from.getX()) + square(p.z() - from.getZ());
            if (d < least) {
                least = d;
                nearest = i;
            }
        }
        if (nearest < 0 || this.midway(c)) {
            this.retry = now + 2;
            return;
        }
        this.pads = found.pads();
        this.next = Math.min(nearest, this.pads.size() - 1);
        if (this.next == 0 || this.next + 1 < this.pads.size() && least < .45 * .45) this.next++;
        this.goal = this.asked;
        this.anchor = from;
        this.movedAt = now;
        this.flying = false;
        this.aim = null;
        this.checked = -100;
    }

    private static double square(double v) {
        return v * v;
    }

    private boolean drive(Companion c, Location from, long now) {
        if (this.next >= this.pads.size()) return this.give(now, 4);
        if (this.anchor.distanceSquared(from) > .3) {
            this.anchor = from;
            this.movedAt = now;
        } else if (now - this.movedAt > STUCK) {
            c.app.atlas.forget(from.getWorld(), from.getBlockX() >> 4, from.getBlockZ() >> 4);
            return this.give(now, 12 << Math.min(3, this.failures++));
        }
        Wolf w = c.wolf;
        if (w.getPathfinder().hasPath()) w.getPathfinder().stopPathfinding();
        c.goal.route.reset();
        AtlasBody body = c.app.atlas.live(from.getWorld());
        if (this.flying) return this.fly(c, from, now);

        this.advance(c, body, from);
        if (this.next >= this.pads.size()) return this.give(now, 4);
        Pad to = this.pads.get(this.next), last = this.pads.get(this.next - 1);
        if (now - this.checked >= 4 || now < this.checked) {
            this.checked = now;
            if (!this.stillThere(body, to)) {
                // Commands and other plugins change blocks without telling anyone.
                c.app.atlas.forget(from.getWorld(), AtlasBody.floor(to.x()) >> 4, AtlasBody.floor(to.z()) >> 4);
                return this.give(now, 0);
            }
        }
        boolean moved = switch (to.way()) {
            case LEAP -> this.leap(c, body, from, last, to, now);
            case DROP -> this.drop(c, from, to, now);
            case CLIMB -> this.climb(c, from, last, to);
            default -> last.mode() == Mode.WATER || to.mode() == Mode.WATER ? this.swim(c, from, last, to) : this.walk(c, body, from, now);
        };
        if (!moved) return this.give(now, 2);
        this.at = now;
        if (LOG && now % 4 == 0) log(now, String.format("at %.2f %.2f %.2f v=%.2f,%.2f,%.2f g=%b w=%b next=%d %s", from.getX(), from.getY(), from.getZ(), c.wolf.getVelocity().getX(), c.wolf.getVelocity().getY(), c.wolf.getVelocity().getZ(), c.wolf.isOnGround(), c.wolf.isInWater(), this.next, to)); //DBG
        return true;
    }

    /** The place ahead may have been broken, set alight or built over since the search. */
    private boolean stillThere(AtlasBody body, Pad to) {
        int x = AtlasBody.floor(to.x()), z = AtlasBody.floor(to.z()), y = AtlasBody.floor(to.y() + .01);
        return switch (to.mode()) {
            case GROUND -> !Double.isNaN(body.stand(x, z, to.y() - .15, to.y() + .15));
            case WATER -> body.at(x, y, z).water && !body.at(x, y, z).danger;
            case CLIMB -> body.at(x, y, z).climb;
        };
    }

    private void advance(Companion c, AtlasBody body, Location from) {
        while (this.next < this.pads.size()) {
            Pad to = this.pads.get(this.next);
            double d = Math.hypot(to.x() - from.getX(), to.z() - from.getZ()), dy = from.getY() - to.y();
            boolean leapNext = this.next + 1 < this.pads.size() && this.pads.get(this.next + 1).way() == Way.LEAP;
            boolean there = switch (to.mode()) {
                case GROUND -> c.wolf.isInWater() && !leapNext ? d < .6 && dy > -.35 && dy < 1.05 : c.wolf.isOnGround() && Math.abs(dy) < .3 && d < (leapNext ? .3 : to.edge() ? .38 : .5);
                case WATER -> d < .6 && dy > -.35 && dy < 1.05;
                case CLIMB -> d < .4 && Math.abs(dy) < .35;
            };
            if (!there && to.mode() == Mode.GROUND && c.wolf.isOnGround() && !leapNext && this.next + 1 < this.pads.size()) {
                // Already past it on the way to the one after.
                Pad after = this.pads.get(this.next + 1);
                there = after.mode() == Mode.GROUND && after.way() == Way.WALK && Math.abs(from.getY() - after.y()) < .3
                    && d < 1.5 && Math.hypot(after.x() - from.getX(), after.z() - from.getZ()) < .75;
            }
            if (!there) return;
            this.next++;
        }
    }

    private double speed(Companion c) {
        double left = this.left() / AtlasSearch.WALK;
        if (this.kind == Kind.HUNT) return Pace.WALK;
        Settings cfg = c.app.cfg;
        return Pace.selected(cfg, true, c.retreating || c.app.time < c.recallUntil, FollowPace.speed(cfg.catchUpSpeed, cfg.followTopSpeed, left), false);
    }

    private boolean steer(Companion c, double x, double y, double z, double speed) {
        Location to = new Location(c.wolf.getWorld(), x, y, z);
        this.aim = to;
        return c.motion.safePath(c.wolf.getLocation(), to) && Precision.steer(c.wolf, to, speed);
    }

    private boolean walk(Companion c, AtlasBody body, Location from, long now) {
        Pad to = this.pads.get(this.next);
        double speed = this.speed(c);
        if (!c.wolf.isOnGround()) return this.steer(c, to.x(), to.y(), to.z(), speed);
        // Look along the way for the last place that a straight line reaches, and head for that.
        Pad best = to;
        if (to.way() == Way.WALK) for (int i = this.next + 1; i < this.pads.size() && i <= this.next + 6; i++) {
            Pad p = this.pads.get(i);
            if (p.way() != Way.WALK || p.mode() != Mode.GROUND || Math.abs(p.y() - from.getY()) > 2.5) break;
            double rise = body.broad(from.getX(), from.getY(), from.getZ(), p.x(), p.y(), p.z());
            if (rise < 0 || rise > AtlasBody.STEP || !this.dry(body, from, p)) break;
            best = p;
            this.next = i;
        }
        if (to.edge() || best.edge()) {
            boolean ends = this.next + 1 >= this.pads.size() || this.pads.get(this.next + 1).way() != Way.WALK;
            if (ends) speed = Math.min(speed, 1.0);
        }
        return this.steer(c, best.x(), best.y(), best.z(), speed);
    }

    /** A straight line may cut a corner over a pit that the way itself goes round. */
    private boolean dry(AtlasBody body, Location from, Pad to) {
        double dx = to.x() - from.getX(), dz = to.z() - from.getZ();
        int n = Math.max(1, (int) Math.ceil(Math.hypot(dx, dz) / .4));
        double h = from.getY();
        for (int i = 1; i < n; i++) {
            double x = from.getX() + dx * i / n, z = from.getZ() + dz * i / n;
            double t = body.stand(AtlasBody.floor(x), AtlasBody.floor(z), h - .7, h + .7);
            if (Double.isNaN(t)) return false;
            h = t;
        }
        return true;
    }

    private boolean drop(Companion c, Location from, Pad to, long now) {
        double dx = to.x() - from.getX(), dz = to.z() - from.getZ(), d = Math.hypot(dx, dz);
        Wolf w = c.wolf;
        if (w.isOnGround()) {
            this.movedAt = Math.min(this.movedAt, now);
            return this.steer(c, to.x(), to.y(), to.z(), Math.min(this.speed(c), 1.05));
        }
        // Falling. Stay over the middle of the place below.
        Vector v = w.getVelocity();
        Vector want = d < .02 ? new Vector() : new Vector(dx / d, 0, dz / d).multiply(Math.min(.24, d * .5));
        w.setVelocity(Motion.steerAir(v, want, .06));
        this.movedAt = now;
        return !to.mode().equals(Mode.WATER) || from.getY() > to.y() - 1.5;
    }

    private boolean leap(Companion c, AtlasBody body, Location from, Pad last, Pad to, long now) {
        Wolf w = c.wolf;
        double off = Math.hypot(last.x() - from.getX(), last.z() - from.getZ());
        if (!w.isOnGround()) return off < 1.5;
        if (off > .34) return this.steer(c, last.x(), last.y(), last.z(), Math.min(this.speed(c), .8));
        double dx = to.x() - from.getX(), dz = to.z() - from.getZ();
        int ticks = AtlasBody.flight(to.y() - from.getY());
        if (ticks == 0 || Math.hypot(dx, dz) / ticks > AtlasSearch.REACH + .03) {
            return off >= .1 && this.steer(c, last.x(), last.y(), last.z(), .6);
        }
        if (!body.arc(from.getX(), from.getY(), from.getZ(), to.x(), to.y(), to.z(), ticks)) return false;
        Location pad = new Location(from.getWorld(), to.x(), to.y(), to.z());
        if (!c.motion.safePath(from, pad)) return false;
        // Another wolf stands there. It moves on in a moment.
        if (!from.getWorld().getNearbyLivingEntities(pad, .42, .65, e -> e != w).isEmpty()) return true;
        w.lookAt(pad.clone().add(0, .35, 0), 60, 35);
        w.setVelocity(new Vector(dx / ticks, .42, dz / ticks));
        this.flying = true;
        this.flight = ticks;
        this.launched = now;
        return true;
    }

    private boolean fly(Companion c, Location from, long now) {
        Wolf w = c.wolf;
        Pad to = this.pads.get(this.next);
        int age = (int) (now - this.launched);
        if (age > 1 && (w.isOnGround() || w.isInWater()) || age > this.flight + 12) {
            this.flying = false;
            double d = Math.hypot(to.x() - from.getX(), to.z() - from.getZ());
            if (d > 1 || Math.abs(from.getY() - to.y()) > .6) return this.give(now, 2);
            // Dig in, as the next place may be a jump away again.
            Vector v = w.getVelocity();
            w.setVelocity(v.setX(v.getX() * .35).setZ(v.getZ() * .35));
            this.next++;
            this.movedAt = now;
            this.at = now;
            return this.next < this.pads.size() || this.give(now, 0);
        }
        if (age > 0) {
            Vector way = new Vector(to.x() - from.getX(), 0, to.z() - from.getZ());
            double d = way.length();
            if (d > .01) way.multiply(Rules.gapSpeed(d, this.flight - age) / d);
            w.setVelocity(Motion.steerAir(w.getVelocity(), way, .065));
        }
        this.movedAt = now;
        this.at = now;
        return true;
    }

    /** Up and down ladders and vines at the pace of a player, and off the top onto the floor. */
    private boolean climb(Companion c, Location from, Pad last, Pad to) {
        Wolf w = c.wolf;
        double dx = to.x() - from.getX(), dz = to.z() - from.getZ(), d = Math.hypot(dx, dz), dy = to.y() - from.getY();
        if (to.mode() == Mode.CLIMB && last.mode() != Mode.CLIMB && d > .45 && w.isOnGround()) {
            return this.steer(c, to.x(), to.y(), to.z(), Math.min(this.speed(c), 1.0));
        }
        double up, over;
        if (to.mode() == Mode.CLIMB) {
            up = dy > .05 ? CLIMB_UP : dy < -.05 ? -.15 : .08;
            over = Math.min(d, Math.max(.03, Math.min(.12, d * .4)));
        } else {
            // Off the ladder. First high enough, then across.
            up = dy > -.02 ? Math.min(.24, Math.max(.1, dy + .12)) : w.getVelocity().getY();
            over = dy > .25 ? .03 : .2;
            if (w.isOnGround() && Math.abs(dy) < .3) return this.steer(c, to.x(), to.y(), to.z(), 1.0);
        }
        Vector v = d < .003 ? new Vector() : new Vector(dx / d * over, 0, dz / d * over);
        w.setVelocity(v.setY(up));
        w.setFallDistance(0);
        this.face(w, to, last);
        return true;
    }

    static final double CLIMB_UP = .16;

    /** Nose to the wall it climbs. */
    private void face(Wolf w, Pad to, Pad last) {
        double dx = 0, dz = 0;
        for (int i = this.next; i < this.pads.size() && dx * dx + dz * dz < .1; i++) {
            dx = this.pads.get(i).x() - last.x();
            dz = this.pads.get(i).z() - last.z();
        }
        if (dx * dx + dz * dz < .1) return;
        w.setRotation((float) Math.toDegrees(Math.atan2(-dx, dz)), to.y() > last.y() ? -35 : 25);
    }

    private boolean swim(Companion c, Location from, Pad last, Pad to) {
        Wolf w = c.wolf;
        double dx = to.x() - from.getX(), dz = to.z() - from.getZ(), d = Math.hypot(dx, dz), dy = to.y() - from.getY();
        if (last.mode() == Mode.WATER && to.mode() == Mode.WATER && d < .35 && Math.abs(to.y() - last.y()) > .5) {
            // Straight up a waterfall or a column of bubbles, or down to a passage.
            Vector v = w.getVelocity();
            double pull = Math.min(.05, d * .3);
            v.setX(d < .02 ? 0 : dx / d * pull).setZ(d < .02 ? 0 : dz / d * pull);
            v.setY(dy > 0 ? Math.max(v.getY(), .15) : Math.min(v.getY(), -.12));
            w.setVelocity(v);
            return true;
        }
        if (to.mode() == Mode.GROUND && w.isInWater() && d < 1.35 && from.getY() < to.y() + .05) {
            // Paws on the bank.
            Vector v = w.getVelocity();
            w.setVelocity(v.setY(Math.max(v.getY(), Math.min(.34, .16 + .2 * Math.max(0, dy)))));
        }
        return this.steer(c, to.x(), Math.max(to.y(), from.getY()), to.z(), this.speed(c));
    }

    /** What the watching tools show. */
    String status() {
        return this.pads == null ? "NONE" : this.flying ? "LEAP" : this.next < this.pads.size() ? this.pads.get(this.next).way().name() : "END";
    }
}
