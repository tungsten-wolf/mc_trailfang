package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import com.destroystokyo.paper.entity.ai.GoalKey;
import com.destroystokyo.paper.entity.ai.GoalType;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.util.Vector;

final class PvpTrackGoal extends WolfGoal {
    private final Companion pet;
    private final Wolf w;
    private final TrailFang app;
    private UUID destination;
    private Location anchor;
    private Location prevFoeLoc;
    private long prevFoeTick;
    private Vector foeMotion = new Vector();
    private long movedAt;
    private long nextPath;
    private long retryTargetUntil = -1L;
    private int detourAttempt;
    private Location archerSight, lookoutStep;
    private long sightAt, peekUntil, nextPeek;

    PvpTrackGoal(Companion pet) {
        super(pet);
        this.pet = pet;
        this.w = pet.wolf;
        this.app = pet.app;
    }

    @Override
    public GoalKey<Wolf> getKey() {
        return this.app.pvpGoalKey;
    }

    @Override
    public EnumSet<GoalType> getTypes() {
        return EnumSet.of(GoalType.MOVE, GoalType.LOOK, GoalType.JUMP);
    }

    private Player targetPlayer() {
        if (this.pet.free() && this.pet.escape == null && this.pet.kite == null && !this.pet.motion.airborne() && !this.pet.diving.active) {
            if (this.pet.intercept != null && this.pet.intercept.isValid() && this.pet.intercept.getWorld() == this.w.getWorld()) {
                return null;
            }

            Player owner = this.pet.owner();
            if (this.pet.sitHome == null) {
                if (this.app.dummies.isDummy(this.pet.ownerId)) {
                    if (this.pet.returningToOwner) {
                        return null;
                    }
                } else if (owner == null || this.pet.returning(owner)) {
                    return null;
                }
            }

            if (this.w.getTarget() instanceof Player foe) {
                return this.app.combat.eligible(this.pet, owner, foe) ? foe : null;
            }

            return null;
        }

        return null;
    }

    @Override
    boolean canStart() {
        return this.targetPlayer() != null;
    }

    @Override
    boolean canContinue() {
        return this.targetPlayer() != null;
    }

    void reset() {
        this.destination = null;
        this.archerSight = this.lookoutStep = null;
        this.sightAt = this.peekUntil = this.nextPeek = -1000;
        this.anchor = null;
        this.prevFoeLoc = null;
        this.prevFoeTick = 0L;
        this.foeMotion = new Vector();
        this.detourAttempt = 0;
        this.nextPath = 0L;
        this.retryTargetUntil = -1L;
        this.movedAt = this.app.time;
    }

    @Override
    void end() {
        this.w.getPathfinder().stopPathfinding();
        this.pet.pvpPost = null;
        this.pet.pvpPostUntil = 0L;
        this.pet.pvpCover = false;
        this.pet.pvpFrontHoldTicks = 0;
        this.reset();
    }

    private void trackFoeMotion(Location end, long now) {
        long dt = now - this.prevFoeTick;
        if (this.prevFoeLoc != null && this.prevFoeLoc.getWorld() == end.getWorld() && dt > 0L && dt <= 6L) {
            double vx = Math.clamp((end.getX() - this.prevFoeLoc.getX()) / dt, -0.7, 0.7);
            double vz = Math.clamp((end.getZ() - this.prevFoeLoc.getZ()) / dt, -0.7, 0.7);
            this.foeMotion = new Vector(vx * 0.75 + this.foeMotion.getX() * 0.25, 0.0, vz * 0.75 + this.foeMotion.getZ() * 0.25);
        } else if (this.prevFoeLoc == null || this.prevFoeLoc.getWorld() != end.getWorld() || dt > 6L) {
            this.foeMotion = new Vector();
        }

        if (this.prevFoeLoc == null || dt > 0L) {
            this.prevFoeLoc = end.clone();
            this.prevFoeTick = now;
        }
    }

    private Settings.ArrowDodgeMode arrowDodgeMode() {
        return this.app.cfg != null && this.app.cfg.initialized
            ? this.app.cfg.arrowDodgeMode
            : Settings.ArrowDodgeMode.AWARE;
    }

    /** Age of this enemy's last shot, delayed by this wolf's reaction time in aware mode. */
    private long noticedShot(long shotAge) {
        return this.arrowDodgeMode() == Settings.ArrowDodgeMode.AWARE ? Reflex.perceived(shotAge) : shotAge;
    }

    private double unreachableRangedExtraDistance() {
        return this.arrowDodgeMode() == Settings.ArrowDodgeMode.VANILLA
            ? this.app.cfg.vanillaUnreachableRangedExtraDistance
            : 0.0;
    }

    private boolean tryDodgeIncomingArrow(Player foe, Location from, Pathfinder nav, long now, Location avoidAim) {
        Settings.ArrowDodgeMode mode = this.arrowDodgeMode();
        // In aware mode Reflex has already handled the arrows this tick.
        if (mode != Settings.ArrowDodgeMode.VANILLA || this.w.isInWater() || this.w.isInLava()) {
            return false;
        }
        PvpTactics.ArrowDodge dodge = PvpTactics.findIncomingArrowDodge(this.w, avoidAim, this.pet.pvpWeaveDir);
        if (dodge == null) {
            return false;
        }
        Vector dir = dodge.dashDir();
        Vector toFoe = foe.getLocation().toVector().subtract(from.toVector()).setY(0);
        if (toFoe.lengthSquared() > 1.0E-4) {
            double cross = toFoe.getX() * dir.getZ() - toFoe.getZ() * dir.getX();
            this.pet.pvpWeaveDir = cross >= 0.0 ? 1.0 : -1.0;
            this.pet.pvpWeaveFlipAt = now + 16L;
        }

        // VANILLA mode: naturally trot aside using ordinary ground pathfinding.
        if (now >= this.nextPath) {
            PathResult p = nav.findPath(dodge.spot());
            if (this.usable(p)) {
                PvpManeuvers.move(nav, p, this.app.cfg.chaseSpeed, this.pet);
            }
            this.nextPath = now + 4L;
        }
        this.w.lookAt(foe, 30.0F, 25.0F);
        this.movedAt = now;
        return true;
    }

    @Override
    void run() {
        Player foe = this.targetPlayer();
        if (foe != null) {
            long now = this.app.time;
            Location from = this.w.getLocation();
            Location end = foe.getLocation();
            if (end.getWorld() == this.w.getWorld()) {
                if (!foe.getUniqueId().equals(this.destination)) {
                    this.w.getPathfinder().stopPathfinding();
                    this.reset();
                    this.pet.pvpUnreachableUntil = 0L;
                    this.destination = foe.getUniqueId();
                }

                if (from.distanceSquared(end)<14*14 && PvpTactics.holdingRanged(foe) &&
                        (now - this.sightAt >= 4 || now<this.peekUntil) && Evasion.visible(this.pet, foe)) {
                    this.archerSight = foe.getEyeLocation();
                    this.sightAt = now;
                }
                this.trackFoeMotion(end, now);
                if (this.anchor == null || this.anchor.getWorld() != this.w.getWorld() || this.anchor.distanceSquared(from) > 0.5625) {
                    this.movedAt = now;
                    this.anchor = from;
                }

                if (!this.w.isInWater() || from.distanceSquared(end) < 2.25) {
                    this.w.lookAt(foe, 35.0F, 35.0F);
                }

                long shotAge = this.noticedShot(this.app.hazards.shotAge(foe.getUniqueId(), now));
                this.pet.updateChaoticWeave(now, shotAge);
                Location avoidAim = PvpTactics.aimedHazardBlock(foe);
                Pathfinder nav = this.w.getPathfinder();
                Motive motive = Pack.state(this.pet).motive;
                this.pet.reflex.fight(foe, avoidAim, now);
                if (Lava.creeping(this.pet, foe, from, nav, now)) {
                    motive.set(Motive.Why.LAVA, now);
                    this.pet.reflex.pause(now + 2L);
                    this.movedAt = this.nextPath = now;
                    return;
                }
                if (this.app.hazards.pours(foe.getUniqueId())
                        && Lava.sidestepPour(this.pet, foe, from, avoidAim, nav, now)) {
                    motive.set(Motive.Why.LAVA, now);
                    this.pet.reflex.pause(now + 2L);
                    this.movedAt = this.nextPath = now;
                    return;
                }
                if (this.dodgeAimedHazard(foe, from, nav, now, avoidAim)) {
                    motive.set(Motive.Why.HAZARD, now);
                    this.pet.reflex.pause(now + 3L);
                    this.movedAt = now;
                    return;
                }

                var state = Pack.state(this.pet);
                var history = state.enemies.get(foe.getUniqueId());
                if (avoidAim == null && history != null && history.disengage.counter(
                        this.pet,state,history,foe,from,end,this.foeMotion,nav,now)) {
                    motive.set(Motive.Why.COUNTER, now);
                    this.movedAt = this.nextPath = now;
                    return;
                }
                if (this.handleKnockbackRecovery(foe, from, nav, now, avoidAim)) {
                    motive.set(Motive.Why.RECOVER, now);
                    this.pet.reflex.pause(now + 3L);
                    return;
                }

                if (this.pet.reflex.leads(now)) {
                    motive.set(Motive.Why.ARROW, now);
                    if (Pack.state(this.pet).evasion.rushed(this.pet, Pack.state(this.pet), foe, from, nav, now, avoidAim)) {
                        this.pet.reflex.pause(now + 3L);
                    }

                    this.movedAt = now;
                    this.nextPath = now;
                    return;
                }

                long stall = now - this.movedAt;
                double reach = Tactics.meleeReach(this.w,foe);
                double d2 = from.distanceSquared(end);
                double fDot = frontDot(foe, from);
                boolean blocking = foe.isBlocking();
                boolean inReach = Tactics.touches(this.w, foe) && this.w.hasLineOfSight(foe);
                PvpTrackGoal.PackContext packCtx = this.pvpPackContext(foe, from);
                boolean solo = packCtx.size <= 1;
                if (!inReach && d2 > 10.240000000000002 && this.tryDodgeIncomingArrow(foe, from, nav, now, avoidAim)) {
                    motive.set(Motive.Why.ARROW, now);
                    return;
                }

                if (inReach) {
                    this.pet.pursuit.reset();
                    this.pet.pvpPost = null;
                    this.pet.pvpCover = false;
                    this.pet.pvpUnreachableUntil = 0L;
                    this.movedAt = now;
                    boolean holdDeadFront = (!blocking || solo)
                        && fDot > 0.7
                        && d2 > 0.42250000000000004
                        && !this.w.isInWater()
                        && this.pet.pvpFrontHoldTicks < 0;
                    if (holdDeadFront) {
                        this.pet.pvpFrontHoldTicks++;
                        motive.pause(Motive.Why.FRONT, now);
                    } else {
                        this.pet.pvpFrontHoldTicks = 0;
                        if (now < this.pet.nextAttack) {
                            // The cooldown is recorded by itself.
                        } else if (Duel.waitHit(this.pet, foe, fDot, solo)) {
                            motive.pause(Motive.Why.GRACE, now);
                        } else if (Pack.state(this.pet).ward.holds(this.pet, foe, now)) {
                            motive.pause(Motive.Why.ANGLE, now);
                        } else {
                            this.pet.nextAttack = now + this.app.cfg.attackTicks;
                            Pack.role(foe, this.pet.ownerId).bite(now);
                            this.app.combat.strike(this.pet, foe);
                        }
                    }
                } else {
                    this.pet.pvpFrontHoldTicks = 0;
                }

                if (this.standstill(foe, from, end, nav, motive, now, avoidAim)) {
                    motive.set(Motive.Why.CHASE, now);
                    this.nextPath = now + 1L;
                    return;
                }

                if (ShoreApproach.active(this.pet) | this.handleUnreachablePvp(foe, from, nav, now, avoidAim)) {
                    if (motive.at != now) motive.set(this.pet.pvpPost == null ? Motive.Why.SHORE_WAIT : this.pet.pvpCover ? Motive.Why.COVER : Motive.Why.STANDOFF, now);
                    return;
                }

                motive.set(Motive.Why.CHASE, now);

                // Only the way there. From here on, the tactics below choose the ground.
                if (d2 > MeshRoute.APPROACH * MeshRoute.APPROACH && Pack.state(this.pet).precision.mesh.move(this.pet, from, end, this.app.cfg.chaseSpeed, true)) {
                    this.nextPath = now + 1L;
                    return;
                }

                if (now < this.nextPath) {
                    return;
                }

                if (this.pet.far.keep(nav, from, end, now, stall >= 20L)) {
                    this.nextPath = now + 1L;
                    return;
                }

                if (this.app.paths >= this.app.cfg.pathBudget) {
                    this.nextPath = now + 1L;
                    return;
                }

                boolean chaotic = false;
                Location aim = end;
                boolean directRetry = this.retryTargetUntil >= now;
                this.retryTargetUntil = -1L;
                if (!directRetry && !this.w.isInWater()) {
                    Location tactical = this.pvpCombatAim(foe, from, packCtx, fDot, d2, reach, blocking, now, avoidAim);
                    if (tactical != null) {
                        double hitWaypointSq = d2 > PvpManeuvers.threshold(foe) ? 1.5625 : 0.07840000000000001;
                        if (from.distanceSquared(tactical) <= hitWaypointSq) {
                            if (!(d2 > PvpManeuvers.threshold(foe))) {
                                this.nextPath = now + 1L;
                                return;
                            }

                            this.pet.forceWeaveFlip(now);
                            Location flipped = this.pvpCombatAim(foe, from, packCtx, fDot, d2, reach, blocking, now, avoidAim);
                            if (flipped != null && from.distanceSquared(flipped) > 0.25) {
                                tactical = flipped;
                            }
                        }

                        aim = tactical;
                        chaotic = true;
                    }
                }

                double speed = chaotic ? this.app.cfg.fleeSpeed : this.app.cfg.chaseSpeed;
                if (this.w.isInWater()) {
                    speed *= this.app.cfg.swimSpeed;
                }

                // A tactical aim already underfoot can return above without spending a path.
                if (!this.app.reservePath()) {
                    this.nextPath = now + 1L;
                    return;
                }
                FarRoute.Leg leg = this.pet.far.find(this.pet, nav, from, aim, this::usable);
                if (leg.deferred()) {
                    if (!chaotic) this.retryTargetUntil = now + 8L;
                    this.nextPath = now + 1L;
                    return;
                }
                PathResult path = leg.path();
                boolean direct = this.usable(path);
                boolean usedAlternate = chaotic || leg.partial();
                if (chaotic && (!direct || !path.canReachFinalPoint())) {
                    if (!this.app.reservePath()) {
                        this.retryTargetUntil = now + 8L;
                        this.nextPath = now + 1L;
                        return;
                    }
                    chaotic = false;
                    leg = this.pet.far.find(this.pet, nav, from, end, this::usable);
                    if (leg.deferred()) {
                        this.retryTargetUntil = now + 8L;
                        this.nextPath = now + 1L;
                        return;
                    }
                    path = leg.path();
                    direct = this.usable(path);
                    usedAlternate = leg.partial();
                }

                if (!TrackGoal.parkour(stall, direct && path.canReachFinalPoint(), false, true)
                    || nav.hasPath() && this.usable(nav.getCurrentPath())
                    || !this.pet.motion.descend(end, true) && !this.pet.motion.jump(end)) {
                    boolean endIsChoke = PvpTactics.isChokepoint(end) && this.pet.resolve.holds(this.pet, now);
                    boolean endInHeat = Footing.heat(this.w.getWorld(), end.getX(), end.getY(), end.getZ(), 0.55);
                    boolean entersTrap = direct && endIsChoke && !PvpTactics.isChokepoint(from) && pathEntersChokepoint(path);
                    boolean cantReach = !direct
                        || !usedAlternate && !path.canReachFinalPoint()
                        || foe.getY() - from.getY() >= 1.6 && path.getFinalPoint() != null && path.getFinalPoint().getY() < foe.getY() - 1.1;
                    if (!entersTrap
                        && cantReach
                        && foe.getY() - from.getY() < 1.6
                        && !endIsChoke
                        && (this.pet.wades() || !PvpTactics.isWaterCamping(end))
                        && !this.w.isInWater()) {
                        for (Location detour : PvpTactics.findLavaDetourCandidates(this.w, foe, this.pet.pvpWeaveDir, avoidAim)) {
                            if (!this.app.reservePath()) {
                                break;
                            }

                            PathResult detourPath = nav.findPath(detour);
                            if (this.usable(detourPath)
                                && detourPath.canReachFinalPoint()
                                && PvpManeuvers.move(nav, detourPath, this.app.cfg.fleeSpeed, this.pet)) {
                                this.nextPath = now + 3L;
                                return;
                            }
                        }

                        this.pet.pvpUnreachableUntil = now + 35L;
                        this.movedAt = now;
                        this.nextPath = now + 2L;
                        return;
                    }

                    if (!entersTrap
                        && (
                            !cantReach
                                || !(foe.getY() - from.getY() >= 1.6) && !endIsChoke && !endInHeat && (this.pet.wades() || !PvpTactics.isWaterCamping(end)) && stall < 16L
                        )) {
                        boolean blocked = stall >= 20L;
                        if (direct && (!blocked || path.canReachFinalPoint()) && PvpManeuvers.move(nav, path, speed, this.pet)) {
                            this.nextPath = now + (chaotic ? 2 : 1);
                            return;
                        }

                        if (nav.hasPath() && !this.usable(nav.getCurrentPath())) {
                            nav.stopPathfinding();
                        }

                        if (!nav.hasPath() || blocked) {
                            boolean found = false;

                            for (int n = 0; n < 3; n++) {
                                Rules.Offset off = Rules.detour(end.getX() - from.getX(), end.getZ() - from.getZ(), this.detourAttempt++);
                                Location way = findPlatform(from.toBlockLocation().add(off.x() + 0.5, 0.0, off.z() + 0.5));
                                if (way != null) {
                                    if (this.app.reservePath()) {
                                        PathResult alternate = nav.findPath(way);
                                        found = this.usable(alternate)
                                            && alternate.canReachFinalPoint()
                                            && PvpManeuvers.move(nav, alternate, speed, this.pet);
                                    }
                                    break;
                                }
                            }

                            if (!found && direct && path.canReachFinalPoint()) {
                                PvpManeuvers.move(nav, path, speed, this.pet);
                            }
                        }

                        this.nextPath = now + 1L;
                        return;
                    }

                    this.pet.pvpUnreachableUntil = now + 45L;
                    this.movedAt = now;
                    this.nextPath = now + 2L;
                    return;
                }

                this.nextPath = now + 3L;
                return;
            }
        }
    }

    /** A wolf that waits for longer than this behind a hill or high above waits for nothing. */
    private static final int WAITED = 60, STRIDE = 80;
    private Location stood;
    private long stoodSince, strideUntil, strideAt;

    /**
     * Each rule for standing still has its reason: a blade at the end of a narrow way, a bank, a bad place to
     * jump. None of them holds for minutes, behind a hill or on a ledge high above the opponent. Then the
     * plain way there comes first for a few seconds, or as far as it leads.
     */
    private boolean standstill(Player foe, Location from, Location end, Pathfinder nav, Motive motive, long now, Location avoidAim) {
        boolean below = from.getY() - end.getY() > 2.5;
        boolean unseen = below || !this.w.hasLineOfSight(foe);
        boolean waits = unseen && avoidAim == null && !PvpTactics.holdingRanged(foe) && !this.pet.pvpCover
            && motive.why != Motive.Why.STALK && motive.why != Motive.Why.DECOY && motive.why != Motive.Why.ARROW && motive.why != Motive.Why.SIEGE && motive.why != Motive.Why.NAG;
        if (!waits) this.strideUntil = 0;
        if (!waits || this.stood == null || this.stood.getWorld() != from.getWorld() || this.stood.distanceSquared(from) > 0.36) {
            this.stood = from;
            this.stoodSince = now;
        } else if (now - this.stoodSince >= WAITED && now >= this.strideUntil) {
            this.strideUntil = now + STRIDE;
            this.stoodSince = now;
        }
        if (now >= this.strideUntil) return false;
        if (now < this.strideAt) return true;
        if (!this.app.reservePath()) return true;
        this.strideAt = now + 10;
        PathResult path = nav.findPath(end);
        double drop = 3.05 + Math.clamp((this.w.getHealth() - 14) * 0.2, 0, 4);
        if (path == null || path.getFinalPoint() == null || !this.usable(path, drop, true) || !nav.moveTo(path, Pace.WALK)) {
            this.strideUntil = 0;
            return false;
        }
        this.pet.dropsUntil = now + 12;
        return true;
    }

    /** Steps out of a hazard the foe is aiming at. True when this tick is spent dodging. */
    private boolean dodgeAimedHazard(Player foe, Location from, Pathfinder nav, long now, Location avoidAim) {
        if (avoidAim == null || this.w.isInWater() || !PvpManeuvers.dodge(PvpTactics.nearAvoid(from, avoidAim), this.pet, from, now)) {
            return false;
        }
        if (now < this.nextPath) {
            return true;
        }

        Location dodge = PvpTactics.dodgeAimSpot(this.w, foe, avoidAim, this.pet.pvpWeaveDir);
        if (dodge != null) {
            PathResult p = nav.findPath(dodge);
            if (this.usable(p) && PvpManeuvers.move(nav, p, this.app.cfg.fleeSpeed, this.pet)) {
                this.nextPath = now + 2L;
                return true;
            }
        }
        return false;
    }

    private PvpTrackGoal.PackContext pvpPackContext(Player foe, Location from) {
        boolean petDummy = this.app.dummies.isDummy(this.pet.ownerId);
        List<Companion> group = new ArrayList<>();

        for (Companion other : this.app.pets.values()) {
            if (other.wolf.isValid() && !other.wolf.isDead()) {
                boolean samePack = other.ownerId.equals(this.pet.ownerId) || petDummy && this.app.dummies.isDummy(other.ownerId);
                if (samePack && other.wolf.getTarget() == foe) {
                    group.add(other);
                }
            }
        }

        if (group.stream().noneMatch(c -> c.wolf == this.w)) {
            group.add(this.pet);
        }

        group.sort(Comparator.comparing(c -> c.wolf.getUniqueId()));
        int slot = 0;

        for (int i = 0; i < group.size(); i++) {
            if (group.get(i).wolf == this.w) {
                slot = i;
                break;
            }
        }

        List<Location> allies = new ArrayList<>(Math.max(0, group.size() - 1));
        boolean clumpedLower = false;
        double clumpSq = 3.61;

        for (int ix = 0; ix < group.size(); ix++) {
            if (ix != slot) {
                Location al = group.get(ix).wolf.getLocation();
                allies.add(al);
                if (ix < slot && al.getWorld() == from.getWorld() && al.distanceSquared(from) < clumpSq) {
                    clumpedLower = true;
                }
            }
        }

        return new PvpTrackGoal.PackContext(slot, group.size(), allies, clumpedLower);
    }

    private List<Location> nearbyPackAllies(Location from) {
        List<Location> allies = new ArrayList<>();

        for (Companion other : this.app.pets.values()) {
            if (other.wolf != this.w && other.ownerId.equals(this.pet.ownerId) && other.free() && other.wolf.getWorld() == this.w.getWorld()) {
                Location al = other.wolf.getLocation();
                if (al.distanceSquared(from) <= 9.0) {
                    allies.add(al);
                }
            }
        }

        return allies;
    }

    private static double frontDot(Player foe, Location wolfLoc) {
        Vector look = foe.getLocation().getDirection().setY(0);
        Vector toWolf = wolfLoc.toVector().subtract(foe.getLocation().toVector()).setY(0);
        return !(look.lengthSquared() < 1.0E-6) && !(toWolf.lengthSquared() < 1.0E-6) ? look.normalize().dot(toWolf.normalize()) : 0.0;
    }

    private static boolean pathEntersChokepoint(PathResult path) {
        if (path == null) {
            return false;
        }

        List<Location> points = path.getPoints();
        int start = Math.max(0, path.getNextPointIndex());

        for (int i = start; i < points.size(); i++) {
            if (PvpTactics.isChokepoint(points.get(i))) {
                return true;
            }
        }

        return false;
    }

    private double pvpMaxRange() {
        return this.pet.sitHome == null && this.app.dummies.isDummy(this.pet.ownerId)
            ? this.app.dummies.combatRange()
            : PvpManeuvers.limit(this.pet, this.w.getTarget());
    }

    private Location pvpAnchor(Location fallback) {
        if (this.pet.sitHome != null) {
            return this.pet.sitHome;
        }

        Player owner = this.pet.owner();
        if (owner != null) {
            return owner.getLocation();
        }

        Location dummyLoc = this.app.dummies.anchor(this.pet.ownerId, this.w.getWorld());
        return dummyLoc != null ? dummyLoc : fallback;
    }

    // A covered stair can keep refreshing its own hiding place.
    // After a quiet interval look back one safe step at a time toward
    // the last sighting. Never read a hidden opponent's aim to choose it.
    private boolean peek(Player foe, Location at, Pathfinder nav, long now) {
        boolean climbing = now<peekUntil;
        if (archerSight==null || now-sightAt<50 || now-sightAt>200 ||
                at.getWorld()!=archerSight.getWorld() || !climbing && (now<nextPeek || !pet.pvpCover ||
                pet.pvpPost==null || at.getWorld()!=pet.pvpPost.getWorld() ||
                at.distanceSquared(pet.pvpPost)>1.44) ||
                !w.isOnGround() || w.isInWater() || w.isInLava() || w.getFireTicks()>0 ||
                pet.onUrgentMission() || pet.ownerSneaking() || pet.restricted || pet.transferring ||
                pet.hazardAt(at) || !Traversal.loaded(at) || !Traversal.loaded(archerSight) ||
                !PursuitPolicy.chasing(pet,foe) || !pet.canFight() || w.isSitting() || w.isLeashed() ||
                w.isInsideVehicle() || !w.getPassengers().isEmpty() || Reputation.intervening(pet))return false;
        if (!app.cfg.jump || w.getRemainingAir()<100 || w.getFreezeTicks()>0 ||
                !w.isAware() || !w.hasAI() || w.getTarget()!=foe || w.isUnderWater() ||
                now - pet.pvpKnockbackTick < 12 || !Stride.inside(pet,foe,at) ||
                NarrowLane.fragile(at) || !Perch.guardRoom(pet,at) ||
                GuardDuty.webbed(at,w.getWidth()*.5) || Landing.touchesSculk(at) ||
                Traversal.surface(pet,at,.02,.02)==null) return false;
        double dy=archerSight.getY()-at.getY();
        if (dy<3.25 || dy>6.25 || Math.abs(at.getY()-at.getBlockY())>.02) return false;
        if(!climbing)nextPeek=now+10;
        Location pad=lookout(pet,foe,at,archerSight,now);
        if(pad==null || !app.reservePath())return false;
        var route=nav.findPath(pad);
        var aim=PathNodes.end(pet,route);
        if (aim==null || aim.getWorld()!=at.getWorld() || aim.distanceSquared(pad)>.01 ||
                !route.canReachFinalPoint() || !usable(route) || PathNodes.steps(pet,route).size()>2 ||
                !PvpManeuvers.move(nav,route,Pace.WALK,pet))return false;
        lookoutStep=pad;
        pet.pvpCover=false;
        pet.pvpPost=null;
        if(!climbing){
            peekUntil=now+42;
            nextPeek=now+84;
        }
        nextPath=now+3;
        movedAt=now;
        return true;
    }

    static Location lookout(Companion pet,Player foe,Location at,Location archerSight,long now) {
        if(at.getWorld()!=archerSight.getWorld() || !Traversal.loaded(archerSight) ||
                !Traversal.loaded(at))return null;
        Wolf w=pet.wolf;
        int x=Integer.signum(archerSight.getBlockX()-at.getBlockX());
        int z=Integer.signum(archerSight.getBlockZ()-at.getBlockZ());
        boolean along=Math.abs(archerSight.getX()-at.getX())>=Math.abs(archerSight.getZ()-at.getZ());
        int dx=along?x:0, dz=along?0:z;
        var pad=at.toBlockLocation().add(.5+dx,1,.5+dz);
        if(!Traversal.loaded(pad) || !Stride.inside(pet,foe,pad) || !Perch.guardRoom(pet,pad) ||
                Landing.touchesSculk(pad) || NarrowLane.fragile(pad) || pet.hazardAt(pad) ||
                !Footing.clear(at,pad) || !pet.motion.safeCombatPath(at,pad) ||
                Traversal.surface(pet,pad,.02,.02)==null || Evasion.crowd(pet,pad,now)>.8 ||
                OwnerIntent.horizontalSquared(archerSight,pad)<4*4 ||
                GuardDuty.webbed(pad,w.getWidth()*.5) || !Landing.safeStep(pad) ||
                ShoreApproach.water(pad) || Mechanisms.loose(pad.clone().subtract(0,1,0).getBlock()) ||
                !LowStep.clearance(pet,at,pad,pad.getY(),pad.getY()+.31+w.getHeight()))return null;
        return pad;
    }

    private boolean handleUnreachablePvp(Player foe, Location from, Pathfinder nav, long now, Location avoidAim) {
        if (Pack.combat(this.pet, foe, from, nav, now, avoidAim)) {
            return true;
        } else if (ShoreApproach.shore(this.pet, foe, from, nav, now, avoidAim)) {
            return false;
        }

        Location fl = foe.getLocation();
        boolean pillarHeight = fl.getY() - from.getY() >= 1.6;
        boolean chokeTrap = (PvpTactics.isChokepoint(fl) || !this.w.isInWater() && !this.pet.wades() && PvpTactics.isWaterCamping(fl))
            && this.pet.resolve.holds(this.pet, now);
        boolean groundBlocked = now < this.pet.pvpUnreachableUntil;
        long shotAge = this.app.hazards.shotAge(foe.getUniqueId(), now);
        boolean rangedFoe = PvpTactics.holdingRanged(foe) || shotAge < 100L;
        shotAge = this.noticedShot(shotAge);
        if (!pillarHeight && !chokeTrap && !groundBlocked) {
            this.pet.pvpPost = null;
            this.pet.pvpCover = false;
            return false;
        }

        if (now >= this.pet.pvpUnreachableUntil && pillarHeight && !chokeTrap) {
            if (this.pet.pvpPost == null) {
                return false;
            }

            if ((now + this.w.getEntityId()) % 20L == 0L) {
                this.pet.pvpPost = null;
                this.pet.pvpCover = false;
                return false;
            }
        }

        Location anchor = this.pvpAnchor(from);
        if (rangedFoe && (pillarHeight || groundBlocked)) {
            if (now<peekUntil && (now==sightAt || avoidAim!=null || this.pet.onUrgentMission() ||
                    this.pet.ownerSneaking() || !PursuitPolicy.chasing(this.pet,foe)))peekUntil=now;
            if (now<peekUntil && nav.hasPath()) {
                var aim=PathNodes.end(this.pet, nav.getCurrentPath());
                if (aim==null || aim.getWorld()!=lookoutStep.getWorld() ||
                        aim.distanceSquared(lookoutStep)>.01)peekUntil=now;
                else if (Traversal.loaded(aim) && !this.pet.hazardAt(aim) && Landing.safeStep(aim) &&
                        Traversal.surface(this.pet,aim,.02,.02)!=null && this.pet.motion.safeCombatPath(from,aim))
                    return true;
                else {
                    nav.stopPathfinding();
                    peekUntil=now;
                }
            }
            if (now<peekUntil && !w.isOnGround())return true;
            if (avoidAim==null && peek(foe,from,nav,now))return true;
            peekUntil=now;
            Location foeEye = foe.getEyeLocation();
            boolean needCover = this.pet.pvpPost == null
                || !this.pet.pvpCover
                || now >= this.pet.pvpPostUntil
                || this.pet.pvpPost.getWorld() != this.w.getWorld()
                || !PvpTactics.isFullyConcealed(this.w.getWorld(), foeEye, this.pet.pvpPost);
            if (needCover && (this.pet.pvpPost == null || this.pet.pvpCover || now >= this.pet.pvpPostUntil)) {
                Location cover = PvpTactics.findCoverSpot(this.w, foe, anchor, this.pvpMaxRange());
                if (cover != null) {
                    this.pet.pvpPost = cover;
                    this.pet.pvpCover = true;
                    this.pet.pvpPostUntil = now + 45L;
                } else {
                    this.pet.pvpCover = false;
                }
            }

            if (this.pet.pvpPost != null && this.pet.pvpCover && this.pet.pvpPost.getWorld() == this.w.getWorld()) {
                if (from.distanceSquared(this.pet.pvpPost) <= 0.0625 && PvpTactics.isFullyConcealed(this.w.getWorld(), foeEye, from)) {
                    if (nav.hasPath()) {
                        nav.stopPathfinding();
                    }

                    this.movedAt = now;
                    return true;
                }

                if (from.distanceSquared(this.pet.pvpPost) > 1.44 && this.tryDodgeIncomingArrow(foe, from, nav, now, avoidAim)) {
                    return true;
                }

                if (now >= this.nextPath) {
                    PathResult p = nav.findPath(this.pet.pvpPost);
                    if (this.usable(p) && p.canReachFinalPoint()) {
                        PvpManeuvers.move(nav, p, this.app.cfg.fleeSpeed, this.pet);
                    } else {
                        this.pet.pvpCover = false;
                        this.pet.pvpPost = null;
                    }

                    this.nextPath = now + 2L;
                }

                this.movedAt = now;
                return true;
            }

            if (this.tryDodgeIncomingArrow(foe, from, nav, now, avoidAim)) {
                return true;
            }

            double extraFar = this.unreachableRangedExtraDistance();
            double minFar = PvpTactics.FAR_ARCHER_MIN + extraFar;
            double hd2 = PvpTactics.horizDistSq(from, fl);
            boolean needFar = this.pet.pvpPost == null
                || this.pet.pvpCover
                || now >= this.pet.pvpPostUntil
                || this.pet.pvpPost.getWorld() != this.w.getWorld()
                || hd2 < minFar * minFar
                || from.distanceSquared(this.pet.pvpPost) <= 2.25;
            if (needFar) {
                PvpTrackGoal.PackContext ctx = this.pvpPackContext(foe, from);
                Location farSpot = PvpTactics.findFarArcherSpot(
                    this.w, foe, anchor, this.pvpMaxRange(), ctx.slot, ctx.size, this.pet.pvpWeaveDir, extraFar
                );
                if (farSpot != null) {
                    this.pet.pvpPost = farSpot;
                    this.pet.pvpCover = false;
                    this.pet.pvpPostUntil = now + (extraFar > 0.0 ? 28L : 18L);
                }
            }

            if (this.pet.pvpPost != null && this.pet.pvpPost.getWorld() == this.w.getWorld()) {
                if (now >= this.nextPath) {
                    PathResult p = nav.findPath(this.pet.pvpPost);
                    if (this.usable(p)) {
                        PvpManeuvers.move(nav, p, this.app.cfg.fleeSpeed, this.pet);
                    }

                    this.nextPath = now + 2L;
                }

                this.w.lookAt(foe, 45.0F, 35.0F);
                this.movedAt = now;
                return true;
            }
        }

        if (chokeTrap) {
            if (rangedFoe && this.tryDodgeIncomingArrow(foe, from, nav, now, avoidAim)) {
                return true;
            }

            PvpTrackGoal.PackContext ctx = this.pvpPackContext(foe, from);
            boolean wolfInChoke = PvpTactics.isChokepoint(from);
            double hd2x = PvpTactics.horizDistSq(from, fl);
            if (!rangedFoe
                && !wolfInChoke
                && hd2x >= 17.64
                && hd2x <= 51.84
                && !ctx.clumpedWithLower
                && (this.pet.pvpPost == null || from.distanceSquared(this.pet.pvpPost) <= 1.44)) {
                if (nav.hasPath()) {
                    nav.stopPathfinding();
                }

                this.w.lookAt(foe, 45.0F, 35.0F);
                this.pet.cueGrowl(now);
                this.movedAt = now;
                return true;
            }

            boolean refreshWeave = rangedFoe
                && (shotAge <= 2L || this.pet.pvpPost == null || from.distanceSquared(this.pet.pvpPost) <= 1.9599999999999997);
            if (refreshWeave
                || this.pet.pvpPost == null
                || this.pet.pvpCover
                || now >= this.pet.pvpPostUntil
                || this.pet.pvpPost.getWorld() != this.w.getWorld()
                || PvpTactics.isChokepoint(this.pet.pvpPost)) {
                double extraFarChoke = this.unreachableRangedExtraDistance();
                Location openSpot = null;
                if (rangedFoe && extraFarChoke > 0.0) {
                    openSpot = PvpTactics.findFarArcherSpot(
                        this.w, foe, anchor, this.pvpMaxRange(), ctx.slot, ctx.size, this.pet.pvpWeaveDir, extraFarChoke
                    );
                }
                if (openSpot == null) {
                    openSpot = rangedFoe
                        ? PvpTactics.findStandoffSpot(this.w, foe, anchor, this.pvpMaxRange(), ctx.slot, ctx.size, true, now, shotAge)
                        : PvpTactics.findOpenStandoffSpot(this.w, foe, anchor, this.pvpMaxRange(), ctx.slot, ctx.size, ctx.allies);
                }
                if (openSpot != null && !PvpTactics.isChokepoint(openSpot)) {
                    this.pet.pvpPost = openSpot;
                    this.pet.pvpCover = false;
                    this.pet.pvpPostUntil = now + (rangedFoe ? 12 : 35);
                } else if (wolfInChoke && from.distanceSquared(fl) <= 12.25) {
                    return false;
                }
            }

            if (this.pet.pvpPost != null && this.pet.pvpPost.getWorld() == this.w.getWorld()) {
                if (now >= this.nextPath) {
                    PathResult p = nav.findPath(this.pet.pvpPost);
                    if (this.usable(p)) {
                        PvpManeuvers.move(nav, p, rangedFoe ? this.app.cfg.fleeSpeed : this.app.cfg.chaseSpeed, this.pet);
                    }

                    this.nextPath = now + 2L;
                }

                this.w.lookAt(foe, 45.0F, 35.0F);
                this.movedAt = now;
                return true;
            }

            if (!wolfInChoke) {
                if (nav.hasPath()) {
                    nav.stopPathfinding();
                }

                this.w.lookAt(foe, 45.0F, 35.0F);
                this.pet.cueGrowl(now);
                this.movedAt = now;
                return true;
            }
        }

        if (pillarHeight || groundBlocked) {
            double hd2xx = PvpTactics.horizDistSq(from, fl);
            if (!rangedFoe && PvpTactics.inStandoffBand(hd2xx) && (this.pet.pvpPost == null || from.distanceSquared(this.pet.pvpPost) <= 1.44)) {
                if (nav.hasPath()) {
                    nav.stopPathfinding();
                }

                this.w.lookAt(foe, 45.0F, 35.0F);
                this.pet.cueGrowl(now);
                this.movedAt = now;
                return true;
            }

            boolean refreshWeavex = rangedFoe
                && (shotAge <= 2L || this.pet.pvpPost == null || from.distanceSquared(this.pet.pvpPost) <= 1.9599999999999997);
            if (refreshWeavex
                || this.pet.pvpPost == null
                || this.pet.pvpCover
                || now >= this.pet.pvpPostUntil
                || this.pet.pvpPost.getWorld() != this.w.getWorld()) {
                PvpTrackGoal.PackContext ctxx = this.pvpPackContext(foe, from);
                Location spot = PvpTactics.findStandoffSpot(this.w, foe, anchor, this.pvpMaxRange(), ctxx.slot, ctxx.size, rangedFoe, now, shotAge);
                if (spot != null) {
                    this.pet.pvpPost = spot;
                    this.pet.pvpCover = false;
                    this.pet.pvpPostUntil = now + (rangedFoe ? 12 : 35);
                }
            }

            if (this.pet.pvpPost != null && this.pet.pvpPost.getWorld() == this.w.getWorld()) {
                if (now >= this.nextPath) {
                    PathResult p = nav.findPath(this.pet.pvpPost);
                    if (this.usable(p)) {
                        PvpManeuvers.move(nav, p, rangedFoe ? this.app.cfg.fleeSpeed : this.app.cfg.chaseSpeed, this.pet);
                    }

                    this.nextPath = now + 2L;
                }

                this.w.lookAt(foe, 45.0F, 35.0F);
                this.movedAt = now;
                return true;
            }
        }

        return false;
    }

    private boolean handleKnockbackRecovery(Player foe, Location from, Pathfinder nav, long now, Location avoidAim) {
        Hunt.recover(this.pet, foe, from, now);
        if (this.pet.pvpRecoverStage <= 0) {
            return false;
        } else if (this.w.isInWater()) {
            this.pet.pvpRecoverStage = 0;
            return false;
        }

        Location fl = foe.getLocation();
        double distSq = PvpTactics.horizDistSq(from, fl);
        if (now < this.pet.pvpRecoverUntil && !(distSq >= 18.49)) {
            if (now >= this.nextPath) {
                Location pull = PvpTactics.findPullbackSpot(this.w, foe, this.pet.pvpWeaveDir, avoidAim);
                if (pull == null) {
                    this.pet.pvpRecoverStage = 0;
                    this.pet.pvpRecoverUntil = 0L;
                    return false;
                }

                PathResult p = nav.findPath(pull);
                if (!this.usable(p)) {
                    this.pet.pvpRecoverStage = 0;
                    this.pet.pvpRecoverUntil = 0L;
                    return false;
                }

                PvpManeuvers.move(nav, p, this.app.cfg.fleeSpeed, this.pet);
                this.nextPath = now + 2L;
            }

            this.movedAt = now;
            return true;
        }

        this.pet.pvpRecoverStage = 0;
        this.pet.pvpRecoverUntil = 0L;
        this.pet.updateChaoticWeave(now, 0L);
        return false;
    }

    private Location pvpCombatAim(
        Player foe, Location from, PvpTrackGoal.PackContext ctx, double fDot, double d2, double reach, boolean blocking, long now, Location avoidAim
    ) {
        if (!RangedThreat.weave(foe, d2)) {
            return null;
        } else if (PvpManeuvers.shield(blocking, foe, d2) && ctx.size >= 2 && d2 <= 25.0) {
            return PvpTactics.findShieldSurroundSpot(this.w, foe, this.foeMotion, ctx.slot, ctx.size, this.pet.pvpWeaveDir, avoidAim);
        } else if (d2 > PvpManeuvers.threshold(foe)) {
            return PvpTactics.findChaoticRearApproach(this.w, foe, this.foeMotion, ctx.size, this.pet.pvpWeaveDir, this.pet.pvpWeaveMag, avoidAim);
        }

        Location fl = foe.getLocation();
        Location anchor = this.pvpAnchor(from);
        Vector hazardPush = PvpTactics.hazardPushDirection(fl, anchor, this.app.hazards.recentPlayerHazard(foe.getUniqueId(), now));
        boolean alignHazard = false;
        if (hazardPush != null && ctx.slot == 0 && d2 <= 49.0 && d2 > reach * reach * 0.65) {
            Vector wolfToFoe = fl.toVector().subtract(from.toVector()).setY(0);
            alignHazard = wolfToFoe.lengthSquared() > 1.0E-6 && wolfToFoe.normalize().dot(hazardPush) < 0.45;
        }

        boolean inFront = ctx.size <= 1 ? fDot > 0.15 : fDot > 0.25;
        return PvpTactics.findTightRearSpot(
            this.w, foe, this.foeMotion, ctx.slot, ctx.size, this.pet.pvpWeaveDir, this.pet.pvpWeaveMag, inFront, alignHazard ? hazardPush : null, avoidAim
        );
    }

    private static Location findPlatform(Location base) {
        for (int dy : new int[]{0, 1, -1}) {
            Location test = dy == 0 ? base : base.clone().add(0.0, dy, 0.0);
            if (Landing.platform(test)) {
                return test;
            }
        }

        return null;
    }

    private boolean usable(PathResult path) {
        return this.usable(path, 3.05, false);
    }

    /** pressed: against a corner, where the first short step only slides along the wall. */
    private boolean usable(PathResult path, double drop, boolean pressed) {
        if (path != null && path.getFinalPoint() != null) {
            List<Location> points = PathNodes.steps(this.pet, path);
            int start = Math.max(0, path.getNextPointIndex());
            if (start >= points.size()) {
                return false;
            }

            Location last = this.w.getLocation();

            for (int i = start; i < points.size(); i++) {
                Location point = points.get(i);
                if (i != start || !(point.distanceSquared(last) < 0.04)) {
                    boolean slides = pressed && i == start && OwnerIntent.horizontalSquared(last, point) < 1.44 && Math.abs(last.getY() - point.getY()) < 0.1;
                    if (!slides && !Traversal.edge(last, point, this.pet)) {
                        return false;
                    }

                    if (!Traversal.step(point, this.pet) || Counterplay.pitted(this.pet, point) || !this.pet.motion.safeCombatPath(last, point)) {
                        return false;
                    }

                    if (last.getY() - point.getY() > drop && !point.getBlock().isLiquid()) {
                        return false;
                    }

                    last = point;
                }
            }

            return true;
        }

        return false;
    }

    private record PackContext(int slot, int size, List<Location> allies, boolean clumpedWithLower) {
    }
}
