package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import com.destroystokyo.paper.entity.ai.GoalKey;
import com.destroystokyo.paper.entity.ai.GoalType;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.util.Vector;

final class TrackGoal extends WolfGoal {
    private final Companion pet;
    private final Wolf w;
    private final TrailFang app;
    private Location anchor;
    private Location lastStop;
    private long stoppedAt;
    private Location previous;
    private UUID destination;
    private long movedAt;
    private long nextPath;
    private double order = 1.0;
    long braked = -100;
    private long plannedAt;
    private int side;
    private int detourAttempt;
    private boolean following;
    private boolean guarding;
    private boolean stealth;
    private boolean running;
    private final Leap leap = new Leap();
    final RoutePilot route = new RoutePilot();
    final SurfaceRun surface = new SurfaceRun();
    final WeakGround.Continue crossing;
    private long closingAt = -100;
    private long orderAt = -100;
    private long spearAt = -100;
    private int spearTarget;
    private long directedAt = -100;
    private int directedTo;
    private static final double STOP = 2.8;
    private static final int[][] SIDES = new int[][]{{1, 0}, {0, 1}, {-1, 0}, {0, -1}, {1, 1}, {-1, 1}, {-1, -1}, {1, -1}};

    TrackGoal(Companion pet) {
        super(pet);
        this.pet = pet;
        this.crossing = new WeakGround.Continue(pet);
        this.w = pet.wolf;
        this.app = pet.app;
        this.side = Math.floorMod(this.w.getEntityId(), SIDES.length);
    }

    void pausePath(long until) {
        this.nextPath = Math.max(this.nextPath, until);
    }

    @Override
    public GoalKey<Wolf> getKey() {
        return this.app.goalKey;
    }

    @Override
    public EnumSet<GoalType> getTypes() {
        // Leave JUMP to vanilla's float goal. It outranks this one, so claiming the
        // flag here would stop following, fighting and escaping in deep water.
        // The vanilla leap stays out because it also needs MOVE.
        return EnumSet.of(GoalType.MOVE, GoalType.LOOK);
    }

    private Entity destination() {
        Decision.refresh(this.pet);
        if (!this.pet.free()) {
            return null;
        } else if (this.pet.escape != null || this.pet.motion.airborne() || this.pet.sidestep.leads(this.app.time)
                || Trek.leads(this.pet, this.app.time)) {
            return this.w;
        } else if (this.pet.sitHome == null) {
            Player owner = this.pet.owner();
            if (owner == null) {
                if (!this.app.dummies.isDummy(this.pet.ownerId)) {
                    return null;
                } else if (this.pet.kite != null) {
                    return this.w;
                }

                LivingEntity dummy = this.app.dummies.entity(this.pet.ownerId, this.w.getWorld());
                if (this.pet.returningToOwner && dummy != null) {
                    return dummy;
                }

                LivingEntity opponent = this.w.getTarget();
                if (opponent != null && this.app.combat.eligible(this.pet, null, opponent)) {
                    return opponent;
                }

                double range = this.following ? 3.2 : 6.0;
                return dummy != null && this.w.getLocation().distanceSquared(dummy.getLocation()) >= range * range ? dummy : null;
            } else if (this.app.burrows.waiting(this.pet, owner)) {
                // The idle places near the owner may lie in the tunnel too.
                this.pet.rest.spot = null;
                Item meal = this.pet.fetch;
                if (meal != null && meal.isValid() && this.app.burrows.allows(this.pet, owner, meal.getLocation())
                        && !Recovery.blockedGoal(this.pet, owner)) return meal;
                return this.app.burrows.spot(this.pet, owner) != null ? owner : null;
            } else if (this.pet.returning(owner)) {
                return owner;
            } else if (this.pet.intercept != null
                && this.pet.intercept.isValid()
                && this.pet.intercept.getWorld() == this.w.getWorld()
                && !CombatRules.protectedMob(this.pet.intercept)) {
                return this.pet.intercept;
            } else if (this.pet.kite != null && this.app.time >= this.pet.runUntil) {
                return this.w;
            }

            LivingEntity opponent = this.w.getTarget();
            if (opponent != null && this.app.combat.eligible(this.pet, owner, opponent)) {
                return opponent;
            } else if (WingLanding.waiting(owner, this.app.time)) {
                // Keep MOVE ahead of vanilla FollowOwner. Escape and combat can still take over.
                return owner;
            } else if (this.pet.called() && !this.pet.rest.deepOwner) {
                return this.w.getLocation().distanceSquared(owner.getLocation()) > 2.25 ? owner : null;
            } else if (!this.pet.rest.deepOwner && this.pet.rest.spot == null) {
                double distance = this.w.getLocation().distanceSquared(owner.getLocation());
                if (!this.pet.inCombat() && !this.pet.retreating && !this.w.isInWater() && distance <= 36.0) {
                    Vector dir = Terrain.tunnelDir(this.app, owner);
                    if (dir != null) {
                        Location wl = this.w.getLocation();
                        Location ol = owner.getLocation();
                        double fwd = Terrain.forwardGap(ol, wl, dir);
                        double lat = Terrain.lateralGap(ol, wl, dir);
                        double dy = wl.getY() - ol.getY();
                        if (Terrain.aheadOrInView(fwd, lat, dy) || Terrain.holdBehind(fwd, lat, dy)) {
                            return owner;
                        }
                    }
                }

                if (this.pet.forages(owner)) {
                    return this.pet.fetch;
                }

                if (FollowPace.needed(this.pet, owner, distance) || resumeSlope(owner, distance) || upBank(owner, distance)
                        || Passage.crossing(this.pet, this.w.getLocation(), owner.getLocation())) {
                    return owner;
                } else if (this.pet.fetch != null
                    && this.pet.fetch.isValid()
                    && this.pet.fetch.getWorld() == this.w.getWorld()
                    && !Recovery.blockedGoal(this.pet, owner)
                    && this.app.time >= this.pet.recallUntil) {
                    return this.pet.fetch;
                }

                boolean urgent = this.pet.retreating || this.app.time < this.pet.recallUntil || this.app.time < this.pet.pursuit.guardUntil;
                if (this.pet.seekingOwnerForCare(owner)) {
                    double careRange = this.following ? 1.8 : 2.2;
                    return distance >= careRange * careRange ? owner : null;
                } else if (urgent) {
                    return Rules.follow(this.following, distance, 3.0) ? owner : null;
                }

                BuildSite site = FollowPace.pressing(this.pet, owner) ? null : BuildSite.of(owner, this.app.time);
                if (site != null && site.holds(this.pet.wolf.getLocation())) return null;
                double stop = site != null ? BuildSite.STOP : STOP;
                return this.following && (distance >= stop * stop || finishingStep(owner, distance)) ? owner : null;
            }

            return owner;
        } else if (this.pet.kite != null) {
            return this.w;
        } else {
            LivingEntity opponent = this.w.getTarget();
            if (opponent instanceof Player && this.app.combat.eligible(this.pet, this.pet.owner(), opponent)) {
                return opponent;
            } else if (this.app.time < this.pet.sitAlertUntil) {
                return null;
            }

            return Landing.platform(this.pet.sitHome) && !this.pet.hazardAt(this.pet.sitHome) ? this.w : null;
        }
    }

    // A leap up a bank briefly brings the ears close to the owner.
    // Stopping the path at its apex leaves the wolf unable to steer
    // through contact with the rest of the pack on the way down.
    private boolean finishingStep(Player owner, double distance) {
        return distance >= 2.25 && !this.w.isOnGround() && !this.w.isInWater() && !this.w.isInLava()
            && this.app.cfg.enhancedFollowPathfinding && this.w.getFallDistance() < .6f
            && this.w.getY() <= owner.getY() + .5 && !owner.isInWater()
            && !this.pet.inCombat() && !this.pet.shoved.on(this.w, this.app.time)
            && !this.pet.diving.active && !this.pet.motion.airborne()
            && this.w.getPathfinder().hasPath() && !owner.isGliding() && !owner.isFlying();
    }

    @Override
    boolean canStart() {
        return this.destination() != null;
    }

    @Override
    boolean canContinue() {
        return this.canStart();
    }

    void reset() {
        this.route.reset();
        this.surface.reset();
        this.closingAt = this.orderAt = this.directedAt = -100;
        this.destination = null;
        this.detourAttempt = 0;
        this.previous = this.anchor = null;
        this.nextPath = 0L;
        this.movedAt = this.app.time;
        this.following = false;
        this.guarding = false;
        this.running = false;
        this.pet.pursuit.reset();
    }

    /** The wolf stands somewhere that its path knows nothing about. */
    void replan() {
        this.previous = null;
        this.nextPath = 0L;
        this.movedAt = this.app.time;
    }

    // The two may briefly come together in the dip of a trail.
    // Rejoin a continuing run up or down the next slope. A stationary
    // owner or wolves idling on the level keep their usual spacing.
    static boolean nextSlope(Location stop, Location now, long age, double gapSq, double range) {
        double near = Math.max(FollowPace.CLOSE, .70 * range);
        return age >= 0 && age <= 48 && gapSq >= near * near && now.getWorld() == stop.getWorld()
            && Math.abs(now.getY() - stop.getY()) >= 1.5 && OwnerIntent.horizontalSquared(stop, now) >= 9.0;
    }

    // The owner turned at the end of a narrow way and ran back past the wolf.
    // It had only just caught up, so the run goes on. Without this it stops
    // for good when the owner halts a step inside the ordinary start distance.
    static boolean ranOn(Location stop, Location now, long age, double gapSq, double range) {
        double near = Math.max(FollowPace.CLOSE, .70 * range);
        return age >= 0 && age <= 48 && gapSq >= near * near && now.getWorld() == stop.getWorld()
            && OwnerIntent.horizontalSquared(stop, now) >= 36.0;
    }

    // A dry patch at the foot of a river wall can be nearer than five
    // blocks to the owner and still leave the wolf one whole slope below.
    // Extend only the walking goal. Do not shorten the recall distance.
    private boolean upBank(Player owner, double gap) {
        if (this.following || this.pet.rest.regroupUntil <= this.app.time || !this.app.cfg.enhancedFollowPathfinding
                || gap < STOP * STOP || gap >= 25 || owner.getY() - this.w.getY() <= 1.5
                || !this.w.isOnGround() || this.w.isInWater() || this.w.isInLava() || owner.isFlying() || owner.isGliding()
                || owner.isInsideVehicle() || owner.isSneaking() || owner.isInWater() || owner.isInLava()
                || this.pet.inCombat() || this.pet.retreating || this.pet.shoved.on(this.w, this.app.time)) return false;
        Location here = owner.getLocation();
        return EdgeStop.support(here, owner.getWidth() * .5 - 1e-6, here.getY()) >= here.getY() - .0625;
    }

    private boolean resumeSlope(Player owner, double gap) {
        if (this.lastStop == null) return false;
        long age = this.app.time - this.stoppedAt;
        if (age > 48) {
            this.lastStop = null;
            return false;
        }
        if (this.following || gap < 25 || !this.app.cfg.enhancedFollowPathfinding || owner.isFlying() || owner.isGliding()
                || owner.isInsideVehicle() || owner.isSneaking() || owner.isInWater() || owner.isInLava()
                || this.pet.inCombat() || this.pet.retreating || this.pet.shoved.on(this.w, this.app.time)) return false;
        Location here = owner.getLocation();
        return (nextSlope(this.lastStop, here, age, gap, this.app.cfg.followDistance)
                || owner.isSprinting() && ranOn(this.lastStop, here, age, gap, this.app.cfg.followDistance))
            && EdgeStop.support(here, owner.getWidth() * .5 - 1e-6, here.getY()) >= here.getY() - .0625;
    }

    @Override
    void end() {
        this.lastStop = null;
        if (this.following && this.running && this.app.cfg.enhancedFollowPathfinding
                && !this.w.isInWater() && !this.pet.inCombat() && !this.pet.retreating) {
            Player owner = this.pet.owner();
            if (owner != null && this.w.getLocation().distanceSquared(owner.getLocation()) <= 9.0) {
                this.lastStop = owner.getLocation();
                this.stoppedAt = this.app.time;
            }
        }
        this.w.getPathfinder().stopPathfinding();
        this.reset();
    }

    long followStall() {
        return this.following ? this.app.time - this.movedAt : 0L;
    }

    /** Whether this goal is taking the wolf somewhere, as opposed to a vanilla one. */
    boolean busy() {
        return this.destination != null;
    }

    /** The speed input of the last path. It stays until the next one, whatever the wolf decides meanwhile. */
    double order() {
        return this.order;
    }

    boolean followingOwner() {
        return this.following;
    }

    /** Vanilla walking speed for a calm follow, catch-up speed for everything else. */
    double followSpeed() {
        return this.following && !this.running ? this.app.cfg.followSpeed : this.app.cfg.catchUpSpeed;
    }

    /** The further behind, the faster. */
    double followSpeed(Location from, Location end) {
        return this.following && this.running && !this.w.isInWater()
            ? FollowPace.speed(this.app.cfg.catchUpSpeed, this.app.cfg.followTopSpeed, Math.sqrt(OwnerIntent.horizontalSquared(from, end)))
            : this.followSpeed();
    }

    void spearStep(Mob mob, long now) {
        this.spearAt = now;
        this.spearTarget = mob.getEntityId();
    }

    /** MOVE sometimes runs every second tick. Recheck the one intervening step after
     * pack orders. Never start a path, attack, or renew the step from this callback. */
    void continueSpearStep(long now) {
        this.pet.spearPause.observe(this.pet, now);
        if (this.pet.spearPause.stride(this.pet, now)) return;
        if (this.spearAt != now - 1 || !this.app.cfg.meleeEntry || this.pet.escape != null
                || !(this.w.getTarget() instanceof Mob mob) || mob.getEntityId() != this.spearTarget
                || mob.getWorld() != this.w.getWorld() || !mob.isValid() || mob.isDead()
                || this.w.getPathfinder().hasPath() || mob.isInsideVehicle()
                || !PiglinGuard.applies(this.pet, mob) && (!this.pet.solo || !SpearSpace.active(mob))) return;
        boolean contact = Tactics.touches(this.w, mob);
        if (!contact || now < this.pet.nextAttack)
            SpearSpace.adjust(this.pet, mob, this.w.getLocation(), now, contact);
        this.spearAt = -100;
    }

    void steeredAt(LivingEntity target, long now) {
        this.directedAt = now;
        this.directedTo = target.getEntityId();
    }

    /** A deliberate brake or short step is not a failed follow. Never carry it over to another target. */
    boolean steering(long now) {
        return now >= this.directedAt && now - this.directedAt <= 2 && this.app.cfg.meleeEntry
            && this.w.getTarget() instanceof Mob mob && mob.getEntityId() == this.directedTo;
    }

    void newOrder(long now) {
        this.orderAt = now;
    }

    /** Some movement goals run every other tick. Make the first step of an urgent order,
     * or recheck a close approach chosen on the last tick, after pack orders are final. */
    void checkContact(Player owner, long now) {
        boolean fresh = this.orderAt == now;
        if ((!fresh && this.closingAt != now - 1) || this.pet.piglin.dodging(now)
                || now < this.pet.nextAttack || this.pet.returningToOwner
                || this.pet.motion.airborne() || this.pet.diving.active
                || this.pet.transferring || this.pet.paused || !this.pet.canFight()) return;
        LivingEntity target = this.w.getTarget();
        if (!(target instanceof Mob mob) || mob.getWorld() != this.w.getWorld()
                || !mob.getUniqueId().equals(this.pet.focus) || owner.getWorld() != mob.getWorld()) return;
        if (fresh) {
            if (!MeleeEntry.pressing(mob, owner)) return;
        } else if (!mob.getUniqueId().equals(this.destination)) return;
        if (!MeleeEntry.ground(this.pet, mob, this.pet.solo && SpearSpace.active(mob))
                || !this.app.combat.eligible(this.pet, owner, target)) return;
        if (!this.contact(target, now, this.w.getPathfinder()) && fresh)
            MeleeEntry.firstStep(this.pet, mob, owner, CombatObservation.Move.START);
    }

    private boolean contact(LivingEntity target, long now, Pathfinder nav) {
        if (!Tactics.touches(this.w, target) || !this.w.hasLineOfSight(target)) return false;
        this.pet.pursuit.reset();
        if (nav.hasPath()) nav.stopPathfinding();
        this.movedAt = now;
        if (target instanceof Mob mob) {
            this.pet.observation.move(CombatObservation.Move.CONTACT, mob, now);
            if (this.route.active() && this.w.isOnGround() && this.app.cfg.meleeEntry && MeleeEntry.melee(mob))
                this.route.reset();
        }
        if (target instanceof Mob m && PiglinGuard.applies(this.pet, m)
                && now >= this.pet.nextAttack && this.pet.piglin.turn(this.pet, m, now)) return true;
        if (now < this.pet.nextAttack) {
            if (target instanceof Mob m) {
                this.pet.observation.bite(CombatObservation.Bite.WAIT, target, now);
                if (SpearSpace.adjust(this.pet, m, this.w.getLocation(), now, true) == MeleeEntry.Step.SHIFT)
                    this.steeredAt(m, now);
            }
        } else if (CombatRules.waitHit(this.pet, target)) {
            if (target instanceof Mob) this.pet.observation.bite(CombatObservation.Bite.IMMUNE, target, now);
            if (target instanceof Mob m && PiglinGuard.applies(this.pet, m)
                    && SpearSpace.adjust(this.pet, m, this.w.getLocation(), now, true) == MeleeEntry.Step.SHIFT)
                this.steeredAt(m, now);
        } else {
            this.app.combat.bite(this.pet, target);
            if (target instanceof Mob m && m.isValid() && !m.isDead()
                    && (SpearSpace.mounted(m) || PiglinGuard.applies(this.pet, m))
                    && SpearSpace.adjust(this.pet, m, this.w.getLocation(), now, true) == MeleeEntry.Step.SHIFT)
                this.steeredAt(m, now);
        }
        return true;
    }

    @Override
    void run() {
        if (this.pet.kite != null || this.pet.piglin.running(this.app.time))
            this.app.combat.coverBite(this.pet);
        if (Trek.leads(this.pet, this.app.time)) {
            this.movedAt = this.app.time;
            this.previous = null;
            this.nextPath = 0L;
            return;
        }
        if (this.pet.piglin.dodging(this.app.time)) return;
        if (this.pet.sidestep.leads(this.app.time) || this.app.cfg.meleeEntry && this.pet.reflex.leads(this.app.time)
                && this.w.getTarget() instanceof Mob) return;
        if (!this.pet.motion.airborne() && !this.pet.diving.active) {
            Entity to = this.destination();
            PvpManeuvers.respond(this.pet, to);
            if (to != null) {
                long now = this.app.time;
                boolean escaping = to == this.w;
                boolean kiting = escaping && this.pet.escape == null && this.pet.kite != null;
                boolean homing = escaping && this.pet.escape == null && this.pet.kite == null && this.pet.sitHome != null;
                boolean rushing = to == this.pet.intercept;
                boolean own = to instanceof Player && Rules.isOwner(to.getUniqueId(), this.pet.ownerId);
                boolean dummyOwner = !own && this.pet.ownerId.equals(this.app.dummies.ownerIdOf(to));
                boolean resting = own && this.pet.rest.spot != null;
                if (resting && this.pet.aside != null && this.pet.aside.leading(this.pet.rest.spot)) {
                    if (this.destination != null) this.reset();
                    return;
                }
                if (own && (WingLanding.waiting((Player)to, now) || this.pet.rest.deepOwner && !resting)) {
                    if (this.w.getPathfinder().hasPath()) {
                        this.w.getPathfinder().stopPathfinding();
                    }

                    if (this.destination != null) {
                        this.reset();
                    }
                } else {
                    Location from = this.w.getLocation();
                    if (escaping && this.pet.escape!=null &&
                        (this.pet.motion.walkLedge(from) || GuardDuty.leaveRose(this.pet,from))) return;
                    Location end = kiting
                        ? this.pet.kite
                        : (homing ? this.pet.sitHome : (escaping ? this.pet.escape : (resting ? this.pet.rest.spot : to.getLocation())));
                    if (end != null && end.getWorld() == this.w.getWorld()) {
                        Vector tunnel = null;
                        boolean nowStealth = own && !resting && !this.pet.inCombat() && !this.pet.retreating && ((Player)to).isSneaking();
                        if (nowStealth != this.stealth) {
                            this.stealth = nowStealth;
                            this.previous = null;
                            this.nextPath = 0L;
                            if (this.w.getPathfinder().hasPath()) {
                                this.w.getPathfinder().stopPathfinding();
                            }
                        }

                        if (own && !resting && !this.pet.inCombat() && !this.pet.retreating && !this.w.isInWater()) {
                            Location outside = this.app.burrows.spot(this.pet, (Player)to);
                            TrailFang.VerticalShaft shaft = this.app.activeShaft((Player)to);
                            Column.Shaft column = this.app.columns.waiting(this.pet, (Player)to);
                            if (outside != null) {
                                end = outside;
                            } else if (column != null || shaft != null && from.getY() >= shaft.topY() - 1.5) {
                                int sx = column != null ? column.x() : shaft.x(), sz = column != null ? column.z() : shaft.z();
                                double dx = from.getX() - (sx + 0.5);
                                double dz = from.getZ() - (sz + 0.5);
                                double hd2 = dx * dx + dz * dz;
                                Location rim = Terrain.rimSpot(this.w, sx, sz, from.getY());
                                // Nowhere to wait beside it: anywhere near will do, rather than a hopeless way up or down.
                                double far = column == null ? 12.25 : rim == null ? 100.0 : 20.25;
                                if (!Terrain.inShaftColumn(from.getX(), from.getZ(), sx, sz) && hd2 >= 2.25 && hd2 <= far) {
                                    if (this.w.getPathfinder().hasPath()) {
                                        this.w.getPathfinder().stopPathfinding();
                                    }

                                    this.w.lookAt(to, 35.0F, 35.0F);
                                    this.movedAt = now;
                                    this.previous = null;
                                    return;
                                }

                                if (rim != null) {
                                    end = rim;
                                }
                            } else {
                                tunnel = Passage.crossing(this.pet, from, end) ? null
                                    : Decision.tunnel(Terrain.tunnelDir(this.app, (Player)to), this.pet);
                                if (tunnel != null) {
                                    Location ol = to.getLocation();
                                    double fwd = Terrain.forwardGap(ol, from, tunnel);
                                    double lat = Terrain.lateralGap(ol, from, tunnel);
                                    double dy = from.getY() - ol.getY();
                                    if (Terrain.holdBehind(fwd, lat, dy)) {
                                        if (this.w.getPathfinder().hasPath()) {
                                            this.w.getPathfinder().stopPathfinding();
                                        }

                                        if (this.w.isOnGround() && fwd > -1.5) {
                                            this.w.setVelocity(Terrain.brakeForward(this.w.getVelocity(), tunnel));
                                        }

                                        this.movedAt = now;
                                        this.previous = null;
                                        return;
                                    }

                                    if (Terrain.aheadOrInView(fwd, lat, dy) && this.w.isOnGround()) {
                                        this.w.setVelocity(Terrain.brakeForward(this.w.getVelocity(), tunnel));
                                    }

                                    Location behind = Terrain.behindSpot(this.w, ol, tunnel);
                                    if (behind != null) {
                                        end = behind;
                                    }
                                }
                            }
                        }

                        if (!to.getUniqueId().equals(this.destination) || this.guarding != resting) {
                            this.w.getPathfinder().stopPathfinding();
                            this.reset();
                            this.guarding = resting;
                            this.destination = to.getUniqueId();
                            this.following = !resting && (own || dummyOwner);
                        }

                        if (this.following) {
                            boolean run = to instanceof Player owner
                                ? FollowPace.run(this.running, this.pet, owner, from)
                                : FollowPace.run(this.running, from.distanceSquared(to.getLocation()), this.pet.inCombat());
                            if (run != this.running) {
                                this.running = run;
                                this.previous = null;
                            }
                        }

                        // A jump can be taller than the progress threshold.
                        // Wait for the landing before counting vertical gain.
                        boolean onFoot = enhancedWalk(own, homing, now);
                        if (this.anchor == null || this.anchor.getWorld() != this.w.getWorld()
                                || advanced(this.anchor, from, !onFoot || this.w.isOnGround() || this.w.isInWater())) {
                            this.movedAt = now;
                            this.anchor = from;
                        }

                        if (escaping) {
                            if (from.distanceSquared(end) > 0.01) {
                                this.w.lookAt(end, 60.0F, 45.0F);
                            }
                        } else if (resting) {
                            this.w.lookAt(end.clone().add(0.0, this.w.getEyeHeight(), 0.0), 30.0F, 25.0F);
                        } else if ((!this.following || !own) && (!this.w.isInWater() || from.distanceSquared(end) < 2.25)) {
                            this.w.lookAt(to, 35.0F, 35.0F);
                        }

                        Pathfinder nav = this.w.getPathfinder();
                        boolean enhancedFollow = this.app.cfg != null && this.app.cfg.initialized && this.app.cfg.enhancedFollowPathfinding;
                        // A packmate can leave just one paw on an entry
                        // without actually triggering a rejected move.
                        if (enhancedFollow && own && this.following && !nowStealth && tunnel == null
                                && (now - this.braked <= 7L || EdgeStop.bankEdge(this.pet, from)
                                    || now - this.movedAt >= 8L && !nav.hasPath()
                                    && (now + this.w.getEntityId()) % 6 < 2)
                                && EdgeStop.regain(this.pet, from, end)) {
                            this.previous = null;
                            this.nextPath = now;
                            return;
                        }
                        if (resting && this.pet.rest.exit.owns(end, now) || homing && this.pet.rest.exit.returning(end, now)) {
                            this.previous = null;
                            this.nextPath = this.movedAt = now;
                            return;
                        }
                        if (enhancedFollow && this.following && this.w.isInWater() && !this.pet.diving.active && !this.pet.rest.deepOwner) {
                            Location nextWaterStep = nav.hasPath() ? PathNodes.next(this.pet, nav.getCurrentPath()) : null;
                            Surf.lift(this.pet, from, nextWaterStep != null ? nextWaterStep : end);
                        }
                        if (homing) {
                            if (GuardDuty.pass(this.pet, from, end, now)) {
                                this.previous = null;
                                this.nextPath = now;
                                return;
                            }
                            if (from.distanceSquared(end) <= 0.7224999999999999 || now - this.movedAt >= 60L) {
                                Pack.sit(this.pet);
                                this.reset();
                                return;
                            }
                        } else if (escaping && from.distanceSquared(end) < (kiting ? 0.35 : 0.49)) {
                            if (nav.hasPath()) {
                                nav.stopPathfinding();
                            }

                            this.movedAt = now;
                            return;
                        }

                        boolean fighting = to instanceof LivingEntity && !this.following && !escaping && !resting && !rushing && !dummyOwner;
                        long stall = now - this.movedAt;
                        if ((!resting || !(from.distanceSquared(end) <= 0.27040000000000003)) && (!rushing || !(from.distanceSquared(end) <= 2.25))) {
                            if (fighting) {
                                LivingEntity target = (LivingEntity)to;
                                boolean evading = this.pet.melee.returning(this.pet, target, from, now);
                                if (!evading && this.contact(target, now, nav)) return;
                                MeleeEntry.Step step = evading ? MeleeEntry.Step.SHIFT
                                    : MeleeEntry.approach(this.pet, target, from, end, now);
                                if (step != MeleeEntry.Step.NORMAL) this.closingAt = now;
                                if (step == MeleeEntry.Step.COAST || step == MeleeEntry.Step.SHIFT) {
                                    this.steeredAt(target, now);
                                    if (nav.hasPath()) nav.stopPathfinding();
                                    this.previous = null;
                                    this.nextPath = now;
                                    this.movedAt = now;
                                    return;
                                }

                                if (this.leap.flying(this.w, now)
                                        || step == MeleeEntry.Step.NORMAL && this.leap.start(this.pet, target, now)) {
                                    this.pet.observation.move(CombatObservation.Move.LEAP, target, now);
                                    this.movedAt = now;
                                    this.previous = null;
                                    return;
                                }

                                if (stall >= Math.min(36, this.app.cfg.stuckTicks)) {
                                    this.pet.pursuit.abandon(this.pet, target);
                                    this.reset();
                                    return;
                                }
                            }

                            boolean routing = this.app.cfg != null && this.app.cfg.initialized && this.app.cfg.routeSearch
                                && (fighting && !(to instanceof Player) || this.following && own && enhancedFollow)
                                && !rushing && !resting && !escaping && !kiting && !nowStealth && tunnel == null;
                            if (this.route.active()) {
                                if (!routing) this.route.reset();
                                else {
                                    this.order = Pace.selected(this.app.cfg, this.following,
                                        this.pet.retreating || now < this.pet.recallUntil, this.followSpeed(from,end), false);
                                    if (this.route.move(this.pet,from,end,this.order,fighting)) return;
                                    this.nextPath = now;
                                    this.previous = null;
                                }
                            }
                            if (now >= Precision.next(this.nextPath, this.pet, from, end, escaping, rushing, resting, fighting, nowStealth, tunnel, routing)) {
                                boolean blocked = stall >= 20L;
                                if (this.following && nav.hasPath() && now - this.plannedAt < 24L && Takeoff.overEdge(this.w)) {
                                    // A path that starts in the air begins at a corner of the body, which may be behind it.
                                    this.nextPath = now + 1L;
                                } else if (!blocked
                                    && (!escaping || homing)
                                    && !rushing
                                    && !this.w.isInWater()
                                    && now - this.plannedAt < 8L
                                    && this.previous != null
                                    && this.previous.getWorld() == end.getWorld()
                                    && reusable(
                                        this.previous.distanceSquared(end),
                                        this.following
                                            && !this.w.isInWater()
                                            && !this.pet.retreating
                                            && now >= this.pet.recallUntil
                                            && from.distanceSquared(end) > 36.0
                                    )
                                    && nav.hasPath()) {
                                    this.nextPath = now + 1L;
                                } else if ((fighting || this.following || homing) && this.pet.far.keep(nav, from, end, now, blocked)) {
                                    this.nextPath = now + 1L;
                                } else if (!rushing && (!escaping || homing) && !this.app.reservePath()) {
                                    if (routing && !fighting) this.route.waitForSlot(now);
                                    if (fighting && !nav.hasPath() && to instanceof Mob mob
                                            && (!blocked || mob.getY() > from.getY() + .1 && mob.getY() <= from.getY() + 1.01))
                                        MeleeEntry.pending(this.pet, mob);
                                    this.nextPath = now + 1L;
                                } else {
                                    Location aim = end;
                                    if (!escaping && !resting && !rushing && blocked) {
                                        int base = this.side;
                                        this.side = (this.side + 1) % SIDES.length;

                                        for (int n = 0; n < 3; n++) {
                                            int[] delta = SIDES[(base + n) % SIDES.length];
                                            Location test = findPlatform(end.clone().toBlockLocation().add(0.5 + delta[0], 0.0, 0.5 + delta[1]));
                                            if (test != null) {
                                                aim = test;
                                                break;
                                            }
                                        }
                                    }

                                    double speed = Pace.selected(this.app.cfg, this.following && !rushing,
                                        this.pet.retreating || now < this.pet.recallUntil, this.followSpeed(from, end), this.w.isInWater());
                                    if (nowStealth) {
                                        speed = Math.min(0.85, this.app.cfg.catchUpSpeed * 0.7)
                                            * (this.w.isInWater() ? this.app.cfg.followSwimSpeed : 1.0);
                                        this.pet.motion.sprint(false);
                                    }
                                    this.order = speed;

                                    if (resting && stall > 18L) {
                                        this.pet.rest.spot = null;
                                        nav.stopPathfinding();
                                    } else {
                                        PathResult path = null;
                                        if (aim != null && (fighting || this.following || homing)) {
                                            FarRoute.Leg leg = this.pet.far.find(this.pet, nav, from, aim, p -> this.usable(p, false));
                                            if (leg.deferred()) {
                                                // The long-path fallback spent this tick's last native query. Queue
                                                // the nearby survey now so rotating fallback aims cannot starve it.
                                                // begin() must still acquire both budgets before reading any terrain.
                                                if (routing && !nav.hasPath()) this.route.begin(this.pet,from,end,speed,fighting,false);
                                                this.nextPath = now + 1L;
                                                return;
                                            }
                                            path = leg.path();
                                            if (this.following && own && !this.running && !this.w.isInWater() && !this.pet.inCombat()) {
                                                PathResult round = Station.around(this.pet, nav, path, from, aim);
                                                if (round != null && this.usable(round, false) && nav.moveTo(round, speed)) {
                                                    this.plannedAt = now;
                                                    this.previous = end;
                                                    this.nextPath = now + 12L;
                                                    return;
                                                }
                                            }
                                        } else if (aim != null) {
                                            path = Routes.pick(nav, aim, this.pet);
                                        }
                                        // Paper allocates a fresh location list for getPoints(). Reuse it
                                        // when checking for hot shoulders on a complete walking route.
                                        List<Location> nodes = routing && path != null && path.canReachFinalPoint()
                                            ? PathNodes.steps(this.pet,path) : null;
                                        boolean direct = this.usable(path, escaping && this.pet.escape != null,nodes);
                                        boolean tight = direct && nodes != null
                                            && this.route.narrow(this.pet,from,end,nodes,path.getNextPointIndex());
                                        if (routing && (tight || !direct || !path.canReachFinalPoint() || stall >= 12)
                                                && this.route.begin(this.pet,from,end,speed,fighting,tight)) {
                                            this.previous = null;
                                            this.nextPath = now + 1;
                                            return;
                                        }
                                        boolean deadEnd = routing && this.route.deadEnd(end,now);
                                        if (deadEnd && !fighting && this.route.waitHere(this.pet,end,direct && path.canReachFinalPoint())) {
                                            this.previous = null;
                                            this.nextPath = now + 4;
                                            return;
                                        }
                                        if (!deadEnd && (fighting || this.following && own) && !rushing && !resting && !escaping && !kiting
                                                && (!direct || !path.canReachFinalPoint()) && (stall >= 2 || !nav.hasPath())
                                                && this.pet.motion.cross(end)) {
                                            this.previous = null;
                                            this.nextPath = now + 3;
                                            return;
                                        }
                                        if (!parkour(
                                                stall,
                                                direct && path.canReachFinalPoint(),
                                                resting || rushing || kiting || escaping,
                                                fighting || this.following || escaping
                                            )
                                            || nav.hasPath() && this.usable(nav.getCurrentPath(), escaping && this.pet.escape != null)
                                            || !this.pet.motion.descend(end, fighting) && (deadEnd || !this.pet.motion.jump(end))) {
                                            if (fighting) {
                                                boolean advancing = direct
                                                    && (path.canReachFinalPoint() || path.getFinalPoint().distance(end) < from.distance(end) - 1.0);
                                                if (this.pet.pursuit.failed(to.getUniqueId(), now, from.distance(end), advancing) && stall >= 12L) {
                                                    this.pet.pursuit.abandon(this.pet, (LivingEntity)to);
                                                    this.reset();
                                                    return;
                                                }
                                            }

                                            if (direct && (!blocked || path.canReachFinalPoint()) && nav.moveTo(path, speed)) {
                                                this.plannedAt = now;
                                                this.previous = end;
                                            } else {
                                                this.previous = null;
                                                this.side = (this.side + 1) % SIDES.length;
                                                if (nav.hasPath() && !this.usable(nav.getCurrentPath(), escaping && this.pet.escape != null)) {
                                                    nav.stopPathfinding();
                                                }

                                                if (!rushing && !resting && (!nav.hasPath() || blocked)) {
                                                    boolean found = false;
                                                    if (enhancedFollow && this.following && !escaping && !this.w.isInWater() && end.getY() - from.getY() < 1.6) {
                                                        double prefSide = (this.w.getEntityId() & 1) == 0 ? 1.0 : -1.0;
                                                        int tried = 0;
                                                        for (Location wide : PvpTactics.findLavaDetourCandidates(this.w, end, prefSide, null)) {
                                                            if (tried++ >= 3 || !this.app.reservePath()) {
                                                                break;
                                                            }
                                                            PathResult widePath = nav.findPath(wide);
                                                            if (this.usable(widePath, false)
                                                                && widePath.canReachFinalPoint()
                                                                && nav.moveTo(widePath, speed)) {
                                                                found = true;
                                                                this.plannedAt = now;
                                                                this.previous = end;
                                                                break;
                                                            }
                                                        }
                                                    }

                                                    for (int nx = 0; !found && nx < 3; nx++) {
                                                        Rules.Offset step = Rules.detour(
                                                            end.getX() - from.getX(), end.getZ() - from.getZ(), this.detourAttempt++
                                                        );
                                                        Location way = findPlatform(from.toBlockLocation().add(step.x() + 0.5, 0.0, step.z() + 0.5));
                                                        if (way != null) {
                                                            if (this.app.reservePath()) {
                                                                PathResult alternate = nav.findPath(way);
                                                                found = this.usable(alternate, escaping && this.pet.escape != null)
                                                                    && alternate.canReachFinalPoint()
                                                                    && nav.moveTo(alternate, speed);
                                                            }
                                                            break;
                                                        }
                                                    }

                                                    if (!found && direct) {
                                                        nav.moveTo(path, speed);
                                                    }
                                                }
                                            }

                                            // Waiting for a better place to join the owner can take long. Leave the shared searches to others.
                                            boolean waiting = this.following && own && stall >= 40L && !nav.hasPath() && !this.pet.inCombat() && !this.pet.retreating;
                                            boolean patient = this.following && own && nav.hasPath() && this.app.crowded();
                                            this.nextPath = now + (waiting ? 8 + Math.floorMod(this.w.getEntityId(), 4) : patient ? 5 : !rushing && !escaping && !fighting ? 2 : 1);
                                        } else {
                                            this.previous = null;
                                            this.nextPath = now + 3L;
                                        }
                                    }
                                }
                            }
                        } else {
                            if (nav.hasPath()) {
                                nav.stopPathfinding();
                            }

                            this.movedAt = now;
                            this.previous = null;
                            this.nextPath = 0L;
                        }
                    }
                }
            }
        }
    }

    private boolean enhancedWalk(boolean own, boolean homing, long now) {
        return (own && this.following || homing && this.pet.rest.exit.landedNearPost(now))
            && !this.pet.retreating && !this.pet.inCombat() && this.app.cfg.enhancedFollowPathfinding;
    }

    static boolean advanced(Location anchor, Location here, boolean vertical) {
        return (vertical ? anchor.distanceSquared(here) : OwnerIntent.horizontalSquared(anchor, here)) > .5625;
    }

    static boolean parkour(long stall, boolean walkable, boolean excluded, boolean travelling) {
        return travelling && !excluded && !walkable && stall >= 12L;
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

    static boolean reusable(double targetShiftSq, boolean distantFollow) {
        return targetShiftSq < (distantFollow ? 0.64 : 0.25);
    }

    boolean usable(PathResult path, boolean escaping) {
        return this.usable(path,escaping,null);
    }

    private boolean usable(PathResult path, boolean escaping, List<Location> known) {
        if (path != null && path.getFinalPoint() != null) {
            List<Location> points = known == null ? PathNodes.steps(this.pet,path) : known;
            int start = Math.max(0, path.getNextPointIndex());
            if (start >= points.size()) {
                return false;
            }

            Location last = this.w.getLocation();
            boolean inDangerNow = escaping && (this.w.isInLava() || this.w.getFireTicks() > 0 || this.pet.hazardAt(last));
            boolean sneak = this.pet.ownerSneaking();
            double drop = FallGuard.limit(this.pet) + 0.05;
            // A fresh flow can close a step beside a safe native path. Keep the normal
            // contact and corridor checks along a settled bank, including during combat.
            boolean spreading = !escaping && this.following && this.app.cfg.routeSearch
                && this.app.cfg.enhancedFollowPathfinding && this.app.hazards != null;

            for (int i = start; i < points.size(); i++) {
                Location point = points.get(i);
                if (i != start || !(point.distanceSquared(last) < 0.04)) {
                    if (sneak && Landing.touchesSculk(point) && !Landing.touchesSculk(last)) {
                        return false;
                    }

                    boolean steppingOut = inDangerNow && i <= start + 5;
                    if (!steppingOut) {
                        if (spreading && i < start+8 && this.app.hazards.changingHeat(point)
                                && Heat.crowding(last,point)) return false;
                        if (!Traversal.edge(last, point, this.pet)) {
                            return false;
                        }

                        if (!Traversal.step(point, this.pet)
                            || (escaping ? !this.pet.motion.safeCombatPath(last, point) : !this.pet.motion.safePath(last, point))) {
                            return false;
                        }
                    } else if (Heat.entering(last, point, this.w.getWidth() * .5 + .035)) {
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
}
