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
    private long at = -100, movedAt, retry, launched, soughtAt = -100;
    private int bad, failures;
    private Location anchor;
    private boolean flying, running, risingTurn;
    /** Ticks a wolf waits for the one before it on a ladder or a landing. */
    private static final int TURN = 30;
    private long queued = -100, queuedSince;
    private int flight;
    private AirTurn turn;

    private Location aim, launch, alternate, impact;
    private long hitAt, strokeAt = -1;
    private long lastWet = -100, nearer, bankRetry;
    private long dryStart;
    private boolean bankAscent;
    private Pad lip;
    private double bestGap;
    /** How long a follower without any way gets to be fetched in another manner before it may take a fall that hurts. */
    private static final int LAST_RESORT = 100;
    private Location strandedAt;
    private long stranded, strandedSeen = -1000, hardAsked = -1000;

    /** True in a tick in which this moves the wolf. Everything else that would steer it waits. */
    boolean leads(long now) {
        return this.at == now;
    }


    static boolean leads(Companion c, long now) {
        return c.trek != null && c.trek.leads(now);
    }

    boolean active() {
        return this.pads != null;
    }

    boolean airborne() {
        return this.pads != null && this.flying;
    }

    boolean crossingGap() {
        return this.kind==Kind.FOLLOW && this.pads!=null && this.next<this.pads.size()
            && (this.pads.get(this.next).way()==Way.LEAP
                || this.next+1<this.pads.size() && this.pads.get(this.next+1).way()==Way.LEAP);
    }

    boolean leavingFire(int x,int y,int z) {
        if (!crossingGap() || this.flying) return false;
        int i=this.pads.get(this.next).way()==Way.LEAP ? this.next : this.next+1;
        if (i<1) return false;
        Pad lip=this.pads.get(i-1), end=this.pads.get(i);
        return y==AtlasBody.floor(lip.y()) && AtlasBody.behind(x-AtlasBody.floor(lip.x()),z-AtlasBody.floor(lip.z()),
            (int)(end.x()-lip.x()),(int)(end.z()-lip.z()));
    }

    // A danger radius may reach the wolf from beside the gap while the actual air
    // corridor is still dry. Handing control to a walking escape here drops the
    // last part of the leap. fly() keeps checking the live lip and any new heat.
    boolean landing(long now) {
        return airborne() && this.launch!=null && this.next<this.pads.size()
            && this.pads.get(this.next).mode()==Mode.GROUND && now>this.launched && now-this.launched<=this.flight;
    }

    boolean aboveHeat(Wolf w,Location at,long now,double half) {
        return landing(now) && this.pads.get(this.next).way()==Way.LEAP && !w.isOnGround() && !w.isInLava()
            && at.getY()>=this.launch.getY()+1 && Heat.belowFlight(at,half,w.getHeight());
    }

    // A flame can ignite the paws in midair. A ground escape cannot steer over
    // the remaining gap. Keep only this flight and its live landing checks.
    boolean finishLeap(Wolf w,long now) {
        return this.impact!=null && this.hitAt>=this.launched && landing(now)
            && this.pads.get(this.next).way()==Way.LEAP && !w.isOnGround() && !w.isInWater() && !w.isInLava();
    }

    // A bucket placed on a rising wolf can interrupt the flight for two ticks.
    // Swim out normally, but keep the dry bank as the target if the wolf is
    // already heading there. A bad landing or a deeper pool needs a fresh exit.
    Location risingExit(Companion c,Location at,long now) {
        if (!landing(now) || this.impact==null || this.hitAt<this.launched || now-this.launched>3
                || this.kind!=Kind.FOLLOW || this.alternate!=null || this.pads.get(this.next).way()!=Way.LEAP
                || this.world!=at.getWorld() || at.getY()<=this.launch.getY() || c.wolf.isOnGround()) return null;
        Vector v=c.wolf.getVelocity();
        Pad p=this.pads.get(this.next);
        Location end=new Location(this.world,p.x(),p.y(),p.z());
        if (v.getY()<=0 || v.getX()*(p.x()-at.getX())+v.getZ()*(p.z()-at.getZ())<=.05
                || Crossing.changed(c,end) || Heat.touches(end,.92)) return null;
        this.strokeAt=now;
        return end;
    }

    // The move guard can reject the first strides if a fire spreads after takeoff.
    // With the launch still underfoot, stop pushing into that same corner every tick.
    // Keep the remaining vertical motion and steer back to the checked takeoff.
    void braked(Wolf w, Location from, long now) {
        if (!landing(now) || now-this.launched>4 || this.alternate!=null || this.launch.getWorld()!=from.getWorld()
                || Step.horizontal(from,this.launch)>1.44 || !Traversal.loaded(this.launch)
                || !Landing.safeStep(this.launch) || w.collidesAt(this.launch)
                || Heat.entering(from,this.launch,w.getWidth()*.5+.035)) return;
        Location below=from.clone();
        below.setY(this.launch.getY()-.05);
        if (!w.collidesAt(below)) return;
        this.alternate=this.launch.clone();
        this.turn = null;
        this.flight=AtlasBody.flight(0);
    }

    // Paper can report the direct hit before the movement event. Rewinding an
    // already burnt wolf over a pit then costs both the burn and the fall.
    void struck(Location at, long now) {
        if (this.airborne()) {
            this.impact = at;
            this.hitAt = now;
        }
    }

    boolean reachedLip(Location from, Location to, long now) {
        if (!this.airborne() || this.impact == null || this.hitAt != now || this.impact.getWorld() != to.getWorld()
                || this.impact.distanceSquared(to) > 1e-6 || to.getY() >= from.getY()
                || now - this.launched < this.flight - 3 || this.next >= this.pads.size()) return false;
        Pad pad = this.pads.get(this.next);
        if (pad.mode() != Mode.GROUND || !Footing.deep(from.getWorld(),from.getX(),from.getY(),from.getZ())) return false;
        Location lip = this.alternate != null ? this.alternate : new Location(to.getWorld(),pad.x(),pad.y(),pad.z());
        return Traversal.loaded(lip) && Step.horizontal(from,lip) > Step.horizontal(to,lip)
            && Step.horizontal(to,lip) <= 1.45 && lip.clone().subtract(0,.05,0).getBlock().getType().isSolid();
    }

    /** The game hops whenever a block holds any shape at all. On stairs and slabs that only costs time. */
    boolean walking(long now) {
        return this.pads != null && this.leads(now) && !this.flying && this.next < this.pads.size() && this.pads.get(this.next).way() == Way.WALK
            && this.pads.get(this.next).mode() == Mode.GROUND;
    }

    /** Whether to let the wolf arrive on foot. */
    boolean promising(long now) {
        return this.pads != null ? this.left() <= LONGEST : this.job != null && this.failures == 0 && now - this.job.asked < 20;
    }

    private double left() {
        return this.pads.getLast().ticks() - this.pads.get(Math.min(this.next, this.pads.size() - 1)).ticks();
    }

    void stop() {
        if (this.job != null) this.job.release();
        this.job = null;
        this.pads = null;
        this.lip = null;
        this.flying = false;
        this.aim = null;
        this.launch = this.alternate = this.impact = null;
        this.turn = null;
        this.bad = 0;
    }

    private boolean give(long now, int pause) {
        this.stop();
        this.retry = now + pause;
        return false;
    }

    private boolean fit(Companion c, Player owner, long now) {
        Wolf w = c.wolf;
        // A clear run uses MoveControl without a vanilla path. Don't mistake that for a
        // dead end, or replace a checked landing or fire detour with a stale snapshot.
        if (!this.flying) {
            var state=Pack.data.get(c);
            if (c.goal.surface.steering(now) || c.goal.route.committed(now)
                    || state!=null && state.precision.fine.guiding(now)) return false;
        }
        return c.free() && w.getWidth() <= .62 && w.getHeight() <= .87 && c.sitHome == null && c.escape == null && c.kite == null
            && c.intercept == null && !c.diving.active && !c.rest.deepOwner && c.rest.spot == null && !c.transferring && !c.paused
            && !c.shoved.on(w, now) && !c.motion.needsRescue && !c.motion.persistentDanger && !c.motion.blastRescue && !c.ownerSneaking()
            && (this.strokeAt==now || !w.isInLava() && (w.getFireTicks()<=0 || this.finishLeap(w,now))) && !w.isInPowderedSnow()
            && !c.reflex.leads(now) && !c.piglin.dodging(now) && !(w.getTarget() instanceof Player)
            && (this.flying || !c.motion.airborne()) && Precision.controlled(w)
            && (owner == null || !WingLanding.waiting(owner, now) && c.app.columns.waiting(c, owner) == null && !c.app.burrows.waiting(c, owner));
    }

    /** Runs once in a tick, before the usual care for ledges and speed. */
    boolean tick(Companion c, Player owner, long now) {
        Settings cfg = c.app.cfg;
        if (cfg == null || !cfg.trek || c.app.atlas == null || !this.fit(c, owner, now)) {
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
            if (this.pads != null && this.midway(c)) return this.drive(c, owner, from, now);
            this.stop();
            this.kind = want;
            this.retry = Math.min(this.retry, now);
        }
        Location end = to.getLocation();
        double gap = from.distance(end);
        boolean level = Math.abs(end.getY() - from.getY()) < 1.3;
        boolean near = level && gap < (want == Kind.HUNT ? 3.2 : 2.9) && c.wolf.hasLineOfSight(to);
        if (near && !this.midway(c) && !this.clearBank(c, owner, from, end)) {
            this.stop();
            this.failures = 0;
            this.strandedAt = null;
            return false;
        }
        if (!this.flying) this.collect(c, from, now);
        if (this.pads == null) {
            // Whoever digs straight down is not to be followed over the edge.
            if (this.wanted(c, from, end, gap, now) && (want == Kind.HUNT || c.app.activeShaft(owner) == null)) this.ask(c, from, end, now);
            return false;
        }
        // The target has moved on. Go along the known way until the new one is there.
        double moved = this.goal.distance(end);
        if (this.job == null && now >= this.soughtAt + 10 && moved > Math.max(1.5, this.left() / AtlasSearch.WALK * .2) && !this.midway(c))
            this.ask(c, from, end, now);
        if (moved > 12 && this.job == null && now > this.soughtAt + 30) return this.give(now, 5);
        return this.drive(c, owner, from, now);
    }

    // A bank route can already contain one final, ordinary block step.
    // Dropping it as soon as the owner's eyes come into view stops the
    // entire pack on the last single square of the staircase.
    private boolean clearBank(Companion c, Player owner, Location from, Location end) {
        if (!bankAscent || kind != Kind.FOLLOW || pads == null || next != pads.size() - 1
                || c.called() || c.inCombat() || c.retreating || !c.app.cfg.enhancedFollowPathfinding
                || !c.wolf.isOnGround() || c.wolf.isInWater() || owner.isInWater() || owner.isGliding()
                || owner.isFlying() || owner.isInsideVehicle() || !owner.isOnGround()) return false;
        Pad step = pads.get(next);
        if (!lastStep(from, end, step)) return false;
        Location spot = new Location(from.getWorld(), step.x(), step.y(), step.z());
        return Traversal.loaded(spot) && Landing.platform(spot) && !Manners.poor(spot)
            && !Landing.touchesSculk(spot) && !Heat.entering(from, spot, .4)
            && c.motion.safePath(from, spot);
    }

    static boolean lastStep(Location from, Location end, Pad step) {
        if (step.mode() != Mode.GROUND || step.way() != Way.HOP || step.onRim()) return false;
        double rise = step.y() - from.getY();
        if (rise <= .6 || rise > 1.001 || Math.abs(end.getY() - step.y()) > .0625) return false;
        double away = square(end.getX() - step.x()) + square(end.getZ() - step.z());
        return away >= .81 && away <= 3.24
            && square(step.x() - from.getX()) + square(step.z() - from.getZ()) <= 1.69;
    }

    private boolean midway(Companion c) {
        if (this.pads == null || this.next >= this.pads.size()) return false;
        return this.flying || this.pads.get(this.next).mode() == Mode.CLIMB || !c.wolf.isOnGround() && !c.wolf.isInWater();
    }

    /** Whether the game's own way there is no use. */
    private boolean wanted(Companion c, Location from, Location end, double gap, long now) {
        // A search started under a shelf can be closed even though the first
        // dry block opens a turn. Its backoff would otherwise outlive the short
        // regroup window. Credit each real change of footing at most once.
        long until = c.rest.regroupUntil;
        if (this.kind == Kind.FOLLOW && until > now && until != this.dryStart
                && end.getY() - from.getY() > 1.5 && c.wolf.isOnGround() && !c.wolf.isInWater()
                && !c.called() && !c.inCombat() && !c.retreating && c.app.cfg.jump) {
            this.dryStart = until;
            if (this.job != null && !this.job.ask.bankRise()) {
                this.job.release();
                this.job = null;
            }
            this.failures = 0;
            this.retry = Math.min(this.retry, now);
        }
        if (this.failures > 1 && this.asked != null && this.asked.getWorld() == end.getWorld() && this.asked.distanceSquared(end) > 36) {
            // Somewhere else now, so the answer may be another one.
            this.failures = 1;
            this.retry = Math.min(this.retry, now + 5);
        }
        if (this.job != null || now < this.retry && !this.lastResort(c, from, end, now) || gap < 3.5 && Math.abs(end.getY() - from.getY()) < 1.3 || gap > RANGE) {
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

    /** No search found a way down to the owner for a while, and nothing else has brought the wolf there. */
    private boolean lastResort(Companion c, Location from, Location end, long now) {
        return this.kind == Kind.FOLLOW && this.pads == null && this.strandedAt != null && now - this.stranded >= LAST_RESORT
            && now - this.hardAsked >= LAST_RESORT && this.strandedAt.getWorld() == from.getWorld() && this.strandedAt.distanceSquared(from) < 64
            && from.getY() - end.getY() > FallGuard.HARMLESS && c.wolf.isOnGround() && !c.wolf.isInWater() && FallGuard.lastResort(c) > 0;
    }

    private void strand(Location from, long now) {
        if (this.strandedAt == null || now - this.strandedSeen > 400 || this.strandedAt.getWorld() != from.getWorld() || this.strandedAt.distanceSquared(from) >= 64) {
            this.strandedAt = from;
            this.stranded = now;
        }
        this.strandedSeen = now;
    }

    private void ask(Companion c, Location from, Location end, long now) {
        int hard = this.lastResort(c, from, end, now) ? FallGuard.lastResort(c) : 0;
        if (hard > 0) this.hardAsked = now;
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
            cfg.trekDive && c.wolf.getHealth() > 6, leapDrop(c), LIMIT, FollowPace.leapDetour(c, this.kind == Kind.HUNT),
            c.app.hazards.advancingLava(from), this.kind == Kind.FOLLOW && now < c.rest.regroupUntil
                && !c.inCombat() && !c.retreating && !c.called(), hard), now);
        this.asked = end.clone();
    }

    private void collect(Companion c, Location from, long now) {
        if (this.job == null || this.job.result == null) return;
        AtlasSearch.Result found = this.job.result;
        boolean fromBank = this.job.ask.bankRise();
        this.job.release();
        this.job = null;
        if (found.end() != AtlasSearch.End.FOUND || found.pads().size() < 2) {
            if (this.pads == null) {
                if (this.kind == Kind.FOLLOW) this.strand(from, now);
                this.failures = Math.min(5, this.failures + 1);
                this.retry = now + (10L << this.failures);
            }
            return;
        }
        if (this.kind == Kind.HUNT && this.pads == null && ordinary(found, from)) {
            // The tactics that got it here know better how to close in on open ground.
            this.retry = now + 30;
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
        if (AtlasSearch.hurtful(this.pads) == 0) this.strandedAt = null;
        this.bankAscent = fromBank;
        this.next = Math.min(nearest, this.pads.size() - 1);
        if (this.next == 0 || this.next + 1 < this.pads.size() && least < .45 * .45) this.next++;
        this.goal = this.asked;
        this.anchor = from;
        this.movedAt = now;
        this.flying = false;
        this.aim = null;
    }

    /** Nothing here that the wolf could not do by itself, and no great detour either. */
    private static boolean ordinary(AtlasSearch.Result found, Location from) {
        for (Pad p : found.pads()) if (p.way() != Way.WALK && p.way() != Way.HOP) return false;
        Pad end = found.pads().getLast();
        return found.ticks() < 15 + 1.6 * AtlasSearch.WALK * Math.hypot(end.x() - from.getX(), end.z() - from.getZ());
    }

    private static double square(double v) {
        return v * v;
    }

    boolean retryBank(long now) {
        return now < bankRetry;
    }

    // A swim stroke can cover more than half a block vertically and
    // land back in the same water. Keep the ordinary 3-D test for
    // climbing, diving, waterfalls and real changes of waypoint.
    private boolean blockedLip(Wolf wolf, Location from, Pad next, long now) {
        if (kind != Kind.FOLLOW || !wolf.isInWater()) return false;
        double gap = Math.hypot(next.x() - from.getX(), next.z() - from.getZ());
        if (gap > 1.65) return false;
        boolean bank = next.mode() == Mode.GROUND && (next.way() == Way.WALK || next.way() == Way.HOP)
            && next.y() > from.getY();
        // A submerged pad just under a jetty can look open to a swimmer
        // already underneath it. A wolf stuck on the outside bobs against
        // the rim instead. Don't time out a real dive or a vertical column.
        boolean rim = next.mode() == Mode.WATER && next.way() == Way.SWIM
            && gap >= .6 && !wolf.isUnderWater() && Math.abs(next.y() - from.getY()) <= 1.5;
        if (!bank && !rim) return false;
        if (lip != next || now - lastWet > 18 || gap < bestGap - .16) {
            lip = next;
            nearer = now;
            bestGap = gap;
        }
        lastWet = now;
        if (now - nearer < STUCK) return false;
        bankRetry = now + 30;
        return true;
    }

    // Another wolf may push us down a step while the route is active.
    // A jump from the lower floor cannot clear a two-block wall. Measure
    // the actual rise on contact, not the rise between planned waypoints.
    static boolean missedStep(double y, Pad to) {
        double rise = to.y() - y;
        return to.mode() == Mode.GROUND && (to.way() == Way.HOP || to.way() == Way.WALK)
            && rise > 1 && AtlasBody.flight(rise) == 0;
    }

    private boolean drive(Companion c, Player owner, Location from, long now) {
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
        c.goal.surface.reset();
        AtlasBody body = c.app.atlas.live(from.getWorld());
        if (this.flying) return this.fly(c, from, now);

        this.advance(c, body, from);
        if (this.next >= this.pads.size()) return this.give(now, 4);
        Pad to = this.pads.get(this.next), last = this.pads.get(this.next - 1);
        if (kind == Kind.FOLLOW && last.mode() == Mode.GROUND && w.isOnGround() && !w.isInWater()
                && missedStep(from.getY(), to)) return this.give(now, 2);
        if (blockedLip(w, from, to, now)) return this.give(now, 34);
        // A new waypoint needs a fresh check, even just after another one.
        if (!this.stillThere(body, to)) {
            return this.invalid(c, from, AtlasBody.floor(to.x()), AtlasBody.floor(to.z()), now);
        }
        if (to.way() == Way.WALK && to.mode() == Mode.GROUND && last.mode() == Mode.GROUND
                && w.isOnGround() && !w.isInWater()) {
            var missing = body.interruption(from.getX(), from.getY(), from.getZ(), to.x(), to.z());
            if (missing != null) return this.invalid(c, from, missing.x(), missing.z(), now);
        }
        boolean soft = !c.wolf.isOnGround() && !c.wolf.isInWater() && to.mode() == Mode.GROUND && to.way() != Way.CLIMB && to.way() != Way.LEAP
            && last.mode() == Mode.GROUND && from.getY() > to.y() + .02;
        boolean moved = soft ? this.coast(c, body, from, now) : switch (to.way()) {
            case LEAP -> this.leap(c, body, from, last, to, now);
            case DROP -> this.drop(c, from, to, now);
            case CLIMB -> this.climb(c, from, last, to);
            default -> last.mode() == Mode.WATER || to.mode() == Mode.WATER || w.isInWater() && to.y()>from.getY()
                ? this.swim(c, owner, from, last, to)
                : this.stride(c, body, from, now) || this.walk(c, body, from, now);
        };
        if (!moved) return this.give(now, 2);
        this.at = now;
        return true;
    }

    private boolean invalid(Companion c, Location from, int x, int z, long now) {
        c.app.atlas.forget(from.getWorld(), x >> 4, z >> 4);
        // Stop carrying the last walking command into the missing cell.
        // Leave vertical motion and any movement away from the edge intact.
        Wolf w = c.wolf;
        if (w.isOnGround() && !w.isInWater()) {
            Vector v = w.getVelocity();
            if (v.getX() * (x + .5 - from.getX()) + v.getZ() * (z + .5 - from.getZ()) > 0) {
                w.setVelocity(v.setX(v.getX() * .2).setZ(v.getZ() * .2));
                this.at = now;
            }
        }
        return this.give(now, 0);
    }

    /** The place ahead may have been broken, set alight or built over since the search. */
    private boolean stillThere(AtlasBody body, Pad to) {
        int x = AtlasBody.floor(to.x()), z = AtlasBody.floor(to.z()), y = AtlasBody.floor(to.y() + .01);
        return switch (to.mode()) {
            case GROUND -> to.onRim() ? body.plain(x,y,z) && body.free(to.x(),to.z(),to.y(),to.y()+AtlasBody.TALL)
                : !Double.isNaN(body.stand(x, z, to.y() - .15, to.y() + .15));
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
            // The path may touch a river bed one step below the surface.
            // The paddling wolf reaches the same column without sinking.
            if (!there && to.mode()==Mode.GROUND && d<.6 && dy>=1.05 && dy<2.05 && !leapNext
                    && c.wolf.isInWater() && this.next+1<this.pads.size()) {
                Pad after=this.pads.get(this.next+1);
                there = after.mode()!=Mode.CLIMB && after.y()>=to.y()
                    && body.free(to.x(),to.z(),to.y(),from.getY()+AtlasBody.TALL);
            }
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
        Location here=c.wolf.getLocation();
        // The waypoint can be several blocks ahead. A new ignition between the
        // endpoints must invalidate the shortcut even if both ends are still dry.
        boolean close=Heat.crowding(here,to);
        if (close || here.distanceSquared(to)>1 && c.app.hazards.changingHeat(here) && Heat.entering(here,to,.90)) {
            if (!close || !this.crossingGap() || Heat.touches(to,.92,this) || Heat.entering(here,to,.48)) return false;
        }
        return c.motion.safePath(here, to) && Precision.steer(c.wolf, to, speed);
    }

    private boolean walk(Companion c, AtlasBody body, Location from, long now) {
        Pad to = this.pads.get(this.next);
        double speed = this.speed(c);
        if (!c.wolf.isOnGround()) return this.steer(c, to.x(), to.y(), to.z(), speed);
        // Look along the way for the last place that a straight line reaches, and head for that.
        int first = this.next;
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
            // A long straight approach can end on a lip. Only slow down for the
            // final alignment, while there is still room to brake before takeoff.
            boolean runway = this.kind==Kind.FOLLOW && this.next+1<this.pads.size()
                && this.pads.get(this.next+1).way()==Way.LEAP
                && square(best.x()-from.getX())+square(best.z()-from.getZ())>1.6*1.6;
            if (ends && !runway) speed = Math.min(speed, 1.0);
        }
        // At a hot corner approach the far half of the lip. Stay within the
        // same support block and leave room for both shoulders to pass.
        if (this.crossingGap() && this.next+1<this.pads.size() && this.pads.get(this.next+1).way()==Way.LEAP
                && Math.abs(from.getY()-best.y())<.1 && square(best.x()-from.getX())+square(best.z()-from.getZ())>1) {
            int x=AtlasBody.floor(best.x()),y=AtlasBody.floor(best.y()),z=AtlasBody.floor(best.z());
            for (int i=-1;i<=1;i+=2) for (int j=-1;j<=1;j+=2) {
                if (body.at(x+i,y,z+j)!=AtlasCell.FIRE || !this.leavingFire(x+i,y,z+j)) continue;
                double a=best.x()-i*.14,b=best.z()-j*.14;
                double rise=body.broad(from.getX(),from.getY(),from.getZ(),a,best.y(),b);
                if (rise>=0 && rise<=AtlasBody.STEP && this.steer(c,a,best.y(),b,speed)) return true;
            }
        }
        if (this.steer(c, best.x(), best.y(), best.z(), speed)) return true;
        // A geometrically clear shortcut can shave the shoulder of a
        // newly flowing bank. Keep the checked bend instead of asking for
        // the same shortcut again. All candidates passed the same sweep.
        while (this.next > first) {
            Pad step = this.pads.get(--this.next);
            if (this.steer(c, step.x(), step.y(), step.z(), speed)) return true;
        }
        return false;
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

    /**
     * Takes a step up in its run. The game would walk against the block, stop, hop and speed up again.
     * The jump starts early enough to clear the edge and comes down as far on as the ground there allows.
     */
    private boolean stride(Companion c, AtlasBody body, Location from, long now) {
        Wolf w = c.wolf;
        Pad to = this.pads.get(this.next);
        if (!w.isOnGround() || w.isInWater() || to.mode() != Mode.GROUND || to.way() != Way.HOP) return false;
        int ticks = AtlasBody.flight(to.y() - from.getY());
        if (ticks == 0) return false;
        double most = Math.min(AtlasSearch.REACH, this.speed(c) * .26);
        int end = -1;
        for (int i = this.next; i < this.pads.size() && i <= this.next + 3; i++) {
            Pad p = this.pads.get(i);
            if (i > this.next && (p.way() != Way.WALK || p.mode() != Mode.GROUND || Math.abs(p.y() - to.y()) > .01)) break;
            double d = Math.hypot(p.x() - from.getX(), p.z() - from.getZ());
            if (d / ticks > most || !this.stillThere(body, p)) break;
            if (d / ticks >= .14 && body.arc(from.getX(), from.getY(), from.getZ(), p.x(), p.y(), p.z(), ticks)) end = i;
            else if (i > this.next) break;
            else end = -1;
        }
        // Too close for a run. Then straight up along the wall and over the edge.
        if (end < 0 && Math.hypot(to.x() - from.getX(), to.z() - from.getZ()) < 1.15
            && body.free(from.getX(), from.getZ(), from.getY(), to.y() + .3 + AtlasBody.TALL)
            && body.free(to.x(), to.z(), to.y(), to.y() + .3 + AtlasBody.TALL)) end = this.next;
        else if (end < 0) return false;
        Pad p = this.pads.get(end);
        double dx = p.x() - from.getX(), dz = p.z() - from.getZ(), d = Math.hypot(dx, dz);
        Location pad = new Location(from.getWorld(), p.x(), p.y(), p.z());
        if (!c.motion.safePath(from, pad) || Heat.entering(from, pad, w.getWidth()*.5+.035)) return false;
        w.setVelocity(new Vector(dx / ticks, .42, dz / ticks));
        this.face(w, dx, dz, 0);
        this.next = end;
        this.flying = true;
        this.launch = from;
        this.alternate = null;
        this.turn = null;
        this.flight = ticks;
        this.launched = now;
        this.risingTurn = false;
        this.running = true;
        return true;
    }

    private void face(Wolf w, double dx, double dz, float pitch) {
        w.setRotation((float) Math.toDegrees(Math.atan2(-dx, dz)), pitch);
    }

    /** Off a step or a slope of steps. It keeps its pace and comes down on the furthest place that it can reach. */
    private boolean coast(Companion c, AtlasBody body, Location from, long now) {
        Vector v = c.wolf.getVelocity();
        Pad best = null;
        int time = 0;
        double high = from.getY(), before = this.pads.get(this.next).y();
        for (int i = this.next; i < this.pads.size() && i <= this.next + 3; i++) {
            Pad p = this.pads.get(i);
            if (p.mode() != Mode.GROUND || i > this.next && p.way() != Way.WALK && p.way() != Way.DROP || p.y() > before + .01
                || i > this.next && high - p.y() > 2.3) break;
            if (!this.stillThere(body, p)) break;
            before = p.y();
            int ticks = 0;
            double y = high, fall = Math.min(v.getY(), 0);
            while (y > p.y() + .001 && ticks < 40) {
                y += fall;
                fall = (fall - .08) * .98;
                ticks++;
            }
            double d = Math.hypot(p.x() - from.getX(), p.z() - from.getZ()) - (i > this.next ? .15 : 0);
            if (best != null && (d / Math.max(1, ticks) > .33 || !body.free((from.getX() + p.x()) / 2, (from.getZ() + p.z()) / 2, Math.max(p.y(), (high + p.y()) / 2 - .3), high + AtlasBody.TALL)
                || !body.free(p.x(), p.z(), p.y(), high + AtlasBody.TALL))) break;
            best = p;
            time = Math.max(1, ticks);
            this.next = i;
        }
        if (best == null) return false;
        double dx = best.x() - from.getX(), dz = best.z() - from.getZ(), d = Math.hypot(dx, dz);
        Vector want = d < .02 ? new Vector() : new Vector(dx / d, 0, dz / d).multiply(Math.min(.33, d / time));
        c.wolf.setVelocity(Motion.steerAir(v, want, .06));
        this.movedAt = now;
        return true;
    }

    private boolean drop(Companion c, Location from, Pad to, long now) {
        double dx = to.x() - from.getX(), dz = to.z() - from.getZ(), d = Math.hypot(dx, dz);
        Wolf w = c.wolf;
        if (w.isOnGround()) {
            // Health, a target or another fall since may have changed the answer.
            if (from.getY() - to.y() > Math.max(AtlasSearch.SOFT, FallGuard.lastResort(c) + .01) && (this.pads.get(this.next).mode() != Mode.WATER
                    || !c.app.atlas.live(from.getWorld()).free(to.x(), to.z(), to.y() + 1, from.getY() + AtlasBody.TALL))) return false;
            return this.steer(c, to.x(), to.y(), to.z(), from.getY() - to.y() > 1.3 ? Math.min(this.speed(c), 1.05) : this.speed(c));
        }
        // Falling. Stay over the middle of the place below.
        Vector v = w.getVelocity();
        Vector want = d < .02 ? new Vector() : new Vector(dx / d, 0, dz / d).multiply(Math.min(.24, d * .5));
        w.setVelocity(Motion.steerAir(v, want, .06));
        if (!w.isInWater()) this.movedAt = now;
        return !to.mode().equals(Mode.WATER) || from.getY() > to.y() - 1.5;
    }

    // The ordinary jump reaches 1.25 above takeoff. Paper charges one point
    // of damage on a three-block descent after that jump. A walk off the same
    // lip costs nothing. Recheck before taking off in case health changed.
    static int leapDrop(Companion c) {
        return Math.min(c.app.cfg.maxDrop, Math.min(AtlasSearch.SOFT,FallGuard.limit(c)-1));
    }

    private boolean leap(Companion c, AtlasBody body, Location from, Pad last, Pad to, long now) {
        if (Decision.resting(c)) return false;
        Wolf w = c.wolf;
        double off = Math.hypot(last.x() - from.getX(), last.z() - from.getZ());
        if (!w.isOnGround()) return off < 1.5;
        int span = last.onRim() && to.onRim() && to.y() == last.y() + 1
            ? Math.abs(AtlasBody.floor(last.x()) - AtlasBody.floor(to.x()))
              * Math.abs(AtlasBody.floor(last.z()) - AtlasBody.floor(to.z())) : 0;
        boolean curved = span == 2;
        boolean corner = span == 1 || curved;
        if (corner) {
            if (!c.app.cfg.jump || !this.stillThere(body, last)) return false;
            if (off > .09) return this.steer(c, last.x(), last.y(), last.z(), Math.clamp(off * 2, .35, .8));
            if (curved ? !body.clearRisingTurn(from.getX(), from.getY(), from.getZ(), to.x(), to.z())
                    : !body.clearBankTurn(from.getX(), from.getY(), from.getZ(), to.x(), to.z()))
                return off > .035 && this.steer(c, last.x(), last.y(), last.z(), .35);
        }
        if (off > .34) return this.steer(c, last.x(), last.y(), last.z(), Math.min(this.speed(c), .8));
        if (from.getY()-to.y()>leapDrop(c)+.01) return false;
        double dx = to.x() - from.getX(), dz = to.z() - from.getZ();
        int ticks = AtlasBody.flight(to.y() - from.getY());
        if (ticks == 0 || Math.hypot(dx, dz) / ticks > AtlasSearch.REACH + .03) {
            return off >= .1 && this.steer(c, last.x(), last.y(), last.z(), .6);
        }
        if (to.onRim()) {
            // Vertical collision is resolved before the last horizontal
            // stride. Check the paw overlap from the actual launch position.
            if (!stillThere(body,last) || Math.abs(from.getY()-last.y())>.01) return false;
            double u = (ticks - 1.0) / ticks;
            double x = curved ? from.getX() + AtlasBody.bankStride(dx, dz, u) : to.x() - dx / ticks;
            double z = curved ? from.getZ() + AtlasBody.bankStride(dz, dx, u) : to.z() - dz / ticks;
            double reach=.5+w.getWidth()*.5-.04;
            if (Math.abs(x-AtlasBody.floor(to.x())-.5)>reach || Math.abs(z-AtlasBody.floor(to.z())-.5)>reach)
                return off>.1 && this.steer(c,last.x(),last.y(),last.z(),.6);
        }
        boolean clear = curved || body.arc(from.getX(), from.getY(), from.getZ(), to.x(), to.y(), to.z(), ticks);
        boolean hot = body.burning(from.getBlockX(), from.getBlockZ(), AtlasBody.floor(to.x()), AtlasBody.floor(to.z()), from.getY());
        if (!clear || hot) {
            // The planner leaves five millimetres beside the shoulders.
            // A bump against a wall on a single landing can use all that
            // clearance. Walk to the checked centre and try the arc again.
            // Never launch from a rejected position or enlarge the jump.
            if (!hot && kind == Kind.FOLLOW && last.mode() == Mode.GROUND && !last.onRim()
                    && off >= .035 && Math.abs(last.y() - from.getY()) < .01
                    && from.getBlockX() == AtlasBody.floor(last.x()) && from.getBlockZ() == AtlasBody.floor(last.z())
                    && !body.free(from.getX(), from.getZ(), from.getY(), from.getY() + AtlasBody.TALL)
                    && body.plain(from.getBlockX(), from.getBlockY(), from.getBlockZ())
                    && body.arc(last.x(), last.y(), last.z(), to.x(), to.y(), to.z(), ticks)
                    && this.steer(c, last.x(), last.y(), last.z(), .45)) return true;
            c.app.atlas.forget(from.getWorld(), from.getBlockX() >> 4, from.getBlockZ() >> 4);
            return false;
        }
        Location pad = new Location(from.getWorld(), to.x(), to.y(), to.z());
        // Long diagonal leaps have more lateral travel in a single tick. The
        // interpolation alone can miss a burning corner at the top of a step.
        if (!Heat.arc(c, from, pad, .12, this)) {
            // A small approach error can put the extra outside shoulder
            // over a flame below the ledge. Re-align on the same safe block.
            if (off < .035 || last.onRim() || Math.abs(last.y() - from.getY()) > .01) return false;
            Location centre = new Location(from.getWorld(), last.x(), last.y(), last.z());
            if (!body.plain(centre.getBlockX(), centre.getBlockY(), centre.getBlockZ())
                    || !Heat.arc(c, centre, pad, .12, this) || !body.arc(last.x(), last.y(), last.z(), to.x(), to.y(), to.z(), ticks)) return false;
            return this.steer(c, last.x(), last.y(), last.z(), .45);
        }
        if (!c.motion.safePath(from, pad) || Heat.entering(from, pad, w.getWidth()*.5+.035)) return false;
        // Another wolf is on its way there or stands there. It moves on in a moment.
        if (this.queue(c, pad, now)) return true;
        if (!from.getWorld().getNearbyLivingEntities(pad, .42, .65, e -> e != w).isEmpty()) return true;
        Motion.along(w, from, pad);
        this.risingTurn = curved;
        w.setVelocity(curved
            ? new Vector(AtlasBody.bankStride(dx, dz, 1.0 / ticks), .42, AtlasBody.bankStride(dz, dx, 1.0 / ticks))
            : new Vector(dx / ticks, .42, dz / ticks));
        this.flying = true;
        this.launch = from;
        this.alternate = null;
        this.turn = null;
        this.flight = ticks;
        this.launched = now;
        this.running = false;
        return true;
    }

    /** Turns at the same place: one lands and makes room, then the next one jumps. Nobody waits for long. */
    private boolean queue(Companion c, Location pad, long now) {
        boolean taken = false;
        for (Companion m : c.app.pets.values()) {
            if (m == c || !m.ownerId.equals(c.ownerId) || !m.wolf.isValid() || m.wolf.getWorld() != pad.getWorld()) continue;
            Location at = m.wolf.getLocation();
            if (Math.abs(at.getY() - pad.getY()) < .7 && Step.horizontal(at, pad) < .75 * .75) {
                taken = true;
                if (m.wolf.isOnGround()) Manners.vacate(m, now);
            } else if (m.trek != null && m.trek.airborne() && m.trek.next < m.trek.pads.size()) {
                Pad to = m.trek.pads.get(m.trek.next);
                taken |= square(to.x() - pad.getX()) + square(to.z() - pad.getZ()) < .75 * .75 && Math.abs(to.y() - pad.getY()) < .7;
            }
        }
        return this.waits(taken, now);
    }

    /** Somebody is right above on the same ladder. */
    private boolean below(Companion c, Location from, long now) {
        boolean taken = false;
        for (Companion m : c.app.pets.values()) {
            if (m == c || !m.ownerId.equals(c.ownerId) || !m.wolf.isValid() || m.wolf.getWorld() != from.getWorld()) continue;
            Location at = m.wolf.getLocation();
            double above = at.getY() - from.getY();
            taken |= Step.horizontal(at, from) < .6 * .6 && (above > .02 && above < 1.05
                || Math.abs(above) <= .02 && m.wolf.getEntityId() < c.wolf.getEntityId()) && !m.wolf.isSitting();
        }
        return this.waits(taken, now);
    }

    private boolean waits(boolean taken, long now) {
        if (now - this.queued > 5) this.queuedSince = now;
        if (!taken) return false;
        this.queued = now;
        return now - this.queuedSince < TURN;
    }

    static double airControl(int age) { return age<=2 ? .2 : .1; }

    private boolean fly(Companion c, Location from, long now) {
        Wolf w = c.wolf;
        Pad to = this.pads.get(this.next);
        int age = (int) (now - this.launched);
        if (age > 1 && (w.isOnGround() || w.isInWater()) || age > this.flight + 12) {
            this.flying = false;
            this.turn = null;
            if (this.alternate != null) {
                if (w.isOnGround()) {
                    Vector v = w.getVelocity();
                    w.setVelocity(v.setX(v.getX()*.35).setZ(v.getZ()*.35));
                }
                return this.give(now, 2);
            }
            double d = Math.hypot(to.x() - from.getX(), to.z() - from.getZ());
            if (d > 1 || Math.abs(from.getY() - to.y()) > .6) {
                // Short of it, or on the step before. The way still goes on from there.
                if (!this.running || !this.resume(from)) return this.give(now, 2);
            } else {
                this.next++;
                boolean on = this.running && this.next < this.pads.size() && this.pads.get(this.next).way() != Way.LEAP
                    && !(this.pads.get(this.next).way() == Way.DROP && from.getY() - this.pads.get(this.next).y() > 1.3);
                Vector v = w.getVelocity();
                // Dig in, as the next place may be a jump away again.
                if (!on) w.setVelocity(v.setX(v.getX() * .35).setZ(v.getZ() * .35));
            }
            this.movedAt = now;
            this.at = now;
            return this.next < this.pads.size() || this.give(now, 0);
        }
        if (this.launch != null) Motion.along(w, this.launch, this.alternate != null ? this.alternate : new Location(from.getWorld(), to.x(), to.y(), to.z()));
        if (age > 0 && this.strokeAt!=now) {
            Vector velocity = w.getVelocity();
            if (age < this.flight && this.launch != null && to.mode() == Mode.GROUND) {
                Location pad = this.alternate != null ? this.alternate : new Location(from.getWorld(), to.x(), to.y(), to.z());
                var body = c.app.atlas.live(from.getWorld());
                if (this.alternate == null && to.way() == Way.LEAP && w.getWidth() <= 2 * AtlasBody.HALF
                        && (this.turn != null || age >= AirTurn.ANTICIPATE && from.getY() >= this.launch.getY() + .73
                        && (age <= AirTurn.LOOK ? Heat.touches(from, 2.25) : Heat.belowFlight(from, .6, w.getHeight())))) {
                    this.turn = Heat.touches(pad, .92) ? null : AirTurn.choose(body, from, velocity, to, age, this.flight, this.turn);
                } else this.turn = null;
                // Only a freshly checked turn all the way to the original dry pad
                // can replace the straight approach test. Always check support.
                if (this.alternate != null ? Crossing.changed(c,pad)
                        : !this.stillThere(body, to) || this.turn == null && Heat.entering(from, pad, w.getWidth() * .5 + .035)) {
                    this.turn = null;
                    Crossing.Plan escape = Crossing.redirect(c,this.launch,pad,age,this.flight);
                    if (escape != null) {
                        this.alternate = escape.landing();
                        this.flight = escape.ticks();
                    }
                }
            }
            double x = this.alternate == null ? to.x() : this.alternate.getX();
            double z = this.alternate == null ? to.z() : this.alternate.getZ();
            if (this.risingTurn && this.launch != null && this.turn == null && this.alternate == null && age < this.flight) {
                double dx = x - this.launch.getX(), dz = z - this.launch.getZ();
                double u = (age + 1.0) / this.flight;
                double tx = this.launch.getX() + AtlasBody.bankStride(dx, dz, u);
                double tz = this.launch.getZ() + AtlasBody.bankStride(dz, dx, u);
                Vector desired = AirTurn.aim(tx - from.getX(), tz - from.getZ(), 1);
                w.setVelocity(Motion.steerAir(velocity, desired, airControl(age)));
                this.movedAt = this.at = now;
                return true;
            }
            Vector way = this.turn != null && age < this.turn.until() ? this.turn.heading()
                : AirTurn.aim(x - from.getX(), z - from.getZ(), this.flight - age);
            w.setVelocity(Motion.steerAir(velocity, way, airControl(age)));
        }
        this.movedAt = now;
        this.at = now;
        return true;
    }

    /** The place on the way that the wolf stands on now. */
    private boolean resume(Location from) {
        for (int i = Math.min(this.next, this.pads.size() - 1); i >= Math.max(0, this.next - 4); i--) {
            Pad p = this.pads.get(i);
            if (p.mode() != Mode.GROUND || Math.abs(p.y() - from.getY()) > .3
                || square(p.x() - from.getX()) + square(p.z() - from.getZ()) > .8 * .8) continue;
            this.next = Math.min(i + 1, this.pads.size() - 1);
            return true;
        }
        return false;
    }

    /** Up and down ladders and vines at the pace of a player, and off the top onto the floor. */
    private boolean climb(Companion c, Location from, Pad last, Pad to) {
        Wolf w = c.wolf;
        double dx = to.x() - from.getX(), dz = to.z() - from.getZ(), d = Math.hypot(dx, dz), dy = to.y() - from.getY();
        if (to.mode() == Mode.CLIMB && last.mode() != Mode.CLIMB && d > .45 && w.isOnGround()) {
            return this.steer(c, to.x(), to.y(), to.z(), Math.min(this.speed(c), 1.0));
        }
        double up, over;
        boolean hold = to.mode() == Mode.CLIMB && dy > .05 && this.below(c, from, c.app.time);
        if (hold && w.isOnGround()) return true;
        if (hold) {
            up = .08;
            over = Math.min(d, .05);
        } else if (to.mode() == Mode.CLIMB) {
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
        this.face(w, dx, dz, to.y() > last.y() ? -35 : 25);
    }

    private boolean swim(Companion c, Player owner, Location from, Pad last, Pad to) {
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
        // Match the vanilla path's follow order when taking over a surface swim.
        // The distance-based land order already has a catch-up bonus. Multiplying
        // it again would give a spurious speed burst on a long detour.
        boolean together = this.kind == Kind.FOLLOW && last.mode() == Mode.WATER && to.mode() == Mode.WATER
                && to.way() == Way.SWIM && Math.abs(last.y() - to.y()) < .5
                && w.isInWater() && owner != null && owner.isInWater() && !owner.isInsideVehicle()
                && Pace.following(c) && !c.inCombat();
        double pace = together
                ? Pace.selected(c.app.cfg, true, c.retreating || c.app.time < c.recallUntil, c.goal.followSpeed(), true)
                : this.speed(c);
        return this.steer(c, to.x(), Math.max(to.y(), from.getY()), to.z(), pace);
    }

    // A route may own the steering while a second body pushes across its edge.
    // Only override a walking step if it crosses a block boundary away from the next pad.
    boolean offCourse(Location from, Location to) {
        if (this.pads == null || this.flying || this.next >= this.pads.size()) return false;
        Pad aim = this.pads.get(this.next);
        if (aim.mode() != Mode.GROUND || (aim.way() != Way.WALK && aim.way() != Way.HOP)) return false;
        return crossesAway(from.getX(), to.getX(), aim.x()) || crossesAway(from.getZ(), to.getZ(), aim.z());
    }

    static boolean crossesAway(double from, double to, double aim) {
        return Location.locToBlock(from) != Location.locToBlock(to) && (aim - from) * (to - from) <= 0;
    }
    /** What the watching tools show. */
    String status() {
        return this.pads == null ? "NONE" : this.flying ? "LEAP" : this.next < this.pads.size() ? this.pads.get(this.next).way().name() : "END";
    }
}
