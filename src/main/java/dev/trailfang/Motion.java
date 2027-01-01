package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import io.papermc.paper.block.fluid.FluidData;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Fluid;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.attribute.AttributeModifier.Operation;
import org.bukkit.block.Block;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Warden;
import org.bukkit.entity.Wolf;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

final class Motion {
    private final Companion pet;
    private final TrailFang app;
    private final Wolf w;
    private boolean stepping;
    private boolean stepBoosted;
    private boolean sprinting;
    private final NamespacedKey stepKey;
    private final NamespacedKey speedKey;
    static final NamespacedKey STROKE = new NamespacedKey("trailfang", "swimming");
    static final NamespacedKey STRIDE = new NamespacedKey("trailfang", "combat_speed");
    private double efficiency;
    private static final float FORD_COST = 1;
    private float[] dearWater;
    /** The ground bonus on the wolf now, 0 while it follows, swims, sits or idles. */
    double stride;
    private Location landing, takeoff;
    private long vault=-100, riseUntil, brakeUntil;
    final Fall fall = new Fall();
    private long launched;
    private int flightTicks = 12;
    private long nextCross;
    private long cooldown;
    private long fleeUntil;
    private long nextEscape;
    private long nextHop;
    private int climbStall;
    private UUID fleeingFrom;
    private UUID pursuer;
    private UUID lastCharge;
    private long lastChargeAt;
    private int lastFuse;
    private boolean descending;
    private boolean bombing;
    boolean needsRescue;
    boolean blastRescue;
    boolean persistentDanger;
    private boolean evading;
    boolean fleeingFuse;
    private UUID blastOpponent;
    private UUID rollingCart;
    private UUID escapeFoe;
    private Location ledge;
    private ContactExit contact;

    boolean evading(UUID foe) {
        return evading && foe.equals(escapeFoe);
    }
    private List<Hazards.Zone> zones = List.of();
    private long reevaluate;
    // A sideways exit may leave the owner in a spear charge. Once clear, allow a wider turn.
    private static final int[] LURE = {0, 30, -30, 60, -60, 85, -85, 105, -105, 125, -125};
    private static final int[] TURNS = new int[]{0, 30, -30, 60, -60, 85, -85};

    Motion(Companion pet) {
        this.pet = pet;
        this.app = pet.app;
        this.w = pet.wolf;
        this.stepKey = new NamespacedKey(this.app, "escape_step");
        this.speedKey = new NamespacedKey(this.app, "emergency_speed");
    }

    static double stepBonus(double current) {
        return Math.max(0.0, 1.0 - current);
    }

    void applyStepModifier(boolean active) {
        if (this.stepBoosted != active) {
            AttributeInstance attr = this.w.getAttribute(Attribute.STEP_HEIGHT);
            if (attr != null) {
                if (attr.getModifier(this.stepKey) != null) {
                    attr.removeModifier(this.stepKey);
                }

                double boost = stepBonus(attr.getValue());
                if (active && boost > 0.0) {
                    attr.addTransientModifier(new AttributeModifier(this.stepKey, boost, Operation.ADD_NUMBER, EquipmentSlotGroup.ANY));
                }

                this.stepBoosted = active;
            }
        }
    }

    void stepHeight(boolean enabled) {
        this.stepping = enabled;
        if (!enabled) {
            this.climbStall = 0;
            this.applyStepModifier(false);
        }
    }

    private void ledgeHop() {
        Step.hop(this.pet);
    }

    static boolean urgent(long now, long runUntil, long protectUntil, boolean escaping, boolean intercepting) {
        return escaping || intercepting || now < runUntil || now < protectUntil;
    }

    void urgency(boolean roaming) {
        long now = this.app.time;
        boolean escaping = this.pet.escape != null || this.pet.pressure.fleeing(now) || this.pet.retreating && now < this.pet.dangerUntil;
        boolean intercepting = this.pet.intercept != null;
        boolean active = roaming && Pace.following(this.pet)
            && !this.pet.ownerSneaking()
            && this.app.cfg.emergencySpeed > 0.0
            && urgent(now, this.pet.runUntil, this.pet.protectUntil, escaping, intercepting)
            && this.pet.kite == null
            && !this.airborne()
            && !this.pet.diving.active
            && this.w.isOnGround()
            && !this.w.isInWater()
            && !this.w.isInLava();
        this.sprint(active);
    }

    void sprint(boolean enabled) {
        if (this.sprinting != enabled) {
            AttributeInstance attr = this.w.getAttribute(Attribute.MOVEMENT_SPEED);
            if (attr != null) {
                attr.removeModifier(this.speedKey);
                if (enabled) {
                    attr.addTransientModifier(
                        new AttributeModifier(this.speedKey, this.app.cfg.emergencySpeed, Operation.MULTIPLY_SCALAR_1, EquipmentSlotGroup.ANY)
                    );
                }

                this.sprinting = enabled;
            }
        }
    }

    // Only modify vanilla's in-water input and drag, never land speed or
    // attack resistance. Let the game accelerate, turn and brake the wolf.
    // This transient key coexists with equipment and is removed on detach.
    void water() {
        this.ford(this.pet.wades());
        water(this.w.isInWater() && !this.w.isInsideVehicle() && !this.w.isInLava()
                ? this.wading() ? Pace.wading(this.worn()) : Pace.efficiency(this.w.isOnGround(), this.worn()) : 0);
    }

    /** While the pack fights in a puddle, a step into it is only a slow step for the pathfinder. */
    private void ford(boolean on) {
        if (on == (this.dearWater != null)) return;
        if (on) this.dearWater = PlatformBridge.waterMalus(this.w, FORD_COST, 0);
        else {
            PlatformBridge.waterMalus(this.w, this.dearWater[0], this.dearWater[1]);
            this.dearWater = null;
        }
    }

    /** In a fight on the bottom of water that is one block deep. */
    private boolean wading() {
        return this.w.isOnGround() && this.w.getTarget() != null && this.app.cfg.swimSpeed > 0
                && !ShoreApproach.water(this.w.getLocation().add(0, 1, 0));
    }

    /** Water movement efficiency from equipment and other plugins, without our own stroke. */
    private double worn() {
        AttributeInstance attr = this.w.getAttribute(Attribute.WATER_MOVEMENT_EFFICIENCY);
        if (attr == null) return 0;
        double sum = attr.getBaseValue();
        for (AttributeModifier m : attr.getModifiers()) {
            if (m.getOperation() == Operation.ADD_NUMBER && !STROKE.equals(m.getKey())) sum += m.getAmount();
        }
        return sum;
    }

    /** What Depth Strider or turtle scute armor adds to a dive. */
    double fins() {
        AttributeInstance attr = this.w.getAttribute(Attribute.WATER_MOVEMENT_EFFICIENCY);
        return attr == null ? 1 : Diving.fins(this.worn(), attr.getValue());
    }

    // Every movement order stays at vanilla's 1.0. The bonus is one attribute
    // modifier, so no order can multiply it and it never reaches the water.
    void stride() {
        double bonus = !Pace.working(this.pet) ? 0 : Squad.waits(this.pet) ? Squad.TROT : this.app.cfg.combatSpeed;
        if (Pace.working(this.pet) && this.evadingMobs()) {
            // On the way to the owner the order itself is faster. The two together stay within the evading speed.
            double order = this.pet.goal == null ? 1 : Math.max(1, this.pet.goal.order());
            bonus = Math.max(0, (1 + Math.max(this.app.cfg.evadeSpeed, this.app.cfg.combatSpeed)) / order - 1);
        }
        stride(bonus);
    }

    /** Running from a mob or for a creeper. Not in front of a hostile player, where the pace is part of the balance. */
    private boolean evadingMobs() {
        return (this.pet.escape != null || this.pet.kite != null || this.pet.intercept != null)
            && !(this.w.getTarget() instanceof Player) && this.pet.grudge.foes.isEmpty() && this.pet.sitHome == null;
    }

    // A direct walk has replaced the old path. Its 1.0 input already
    // observes the evade cap, so do not divide by the last follow order.
    void runningWithSpear() {
        if (this.pet.sitHome != null || !this.pet.grudge.foes.isEmpty() || this.w.getTarget() instanceof Player) return;
        if (evadingMobs() || this.pet.retreating || this.w.getHealth() <= .5 * this.pet.maxHP())
            stride(Math.max(this.app.cfg.evadeSpeed, this.app.cfg.combatSpeed));
    }

    boolean fleeingMob() {
        return this.fleeingFrom != null && this.app.time < this.fleeUntil && !this.evading;
    }

    private void stride(double value) {
        if (this.stride == value && (value == 0 || this.app.time % 20 != 0)) return;
        WolfGear.change(this.w.getAttribute(Attribute.MOVEMENT_SPEED), STRIDE, value, Operation.MULTIPLY_SCALAR_1);
        this.stride = value;
    }

    private void water(double value) {
        // Reconcile a removed key once a second while still in the water.
        if (this.efficiency == value && (value == 0 || this.app.time % 20 != 0)) return;
        WolfGear.change(this.w.getAttribute(Attribute.WATER_MOVEMENT_EFFICIENCY),
                STROKE, value, Operation.ADD_NUMBER);
        this.efficiency = value;
    }

    void reset() {
        ford(false);
        water(0);
        stride(0);
        this.fall.reset();
        this.stepHeight(false);
        this.sprint(false);
        this.landing = null;
        this.descending = false;
        this.pursuer = null;
        this.lastCharge = null;
        this.fleeingFrom = null;
        this.blastOpponent = null;
        this.rollingCart = null;
        this.escapeFoe = null;
        this.ledge = null;
        this.contact = null;
        this.cooldown = this.app.time + 10L;
        this.launched = 0L;
        this.takeoff = null;
        this.bombing = false;
        this.fleeingFuse = false;
        this.needsRescue = this.evading = this.blastRescue = this.persistentDanger = false;
        this.zones = List.of();
        this.reevaluate = 0L;
        this.fleeUntil = 0L;
    }

    boolean airborne() {
        return this.landing != null || this.fall.active() || this.pet != null && (this.pet.hop.leaping() || this.pet.trek != null && this.pet.trek.airborne());
    }

    boolean safePath(Location from, Location to) {
        return this.zones.isEmpty() || Hazards.safeProgress(BlastRisk.leg(this.zones, this.pet, from, to), Hazards.body(from), Hazards.body(to));
    }

    boolean safeCombatPath(Location from, Location to) {
        if (this.app != null && this.app.mechanisms != null && !this.app.mechanisms.clear(from, to)) return false;
        return this.zones.isEmpty() || Hazards.safeCombatProgress(BlastRisk.leg(this.zones, this.pet, from, to), Hazards.body(from), Hazards.body(to));
    }

    static boolean tooLate(double margin, double ticks, boolean blocked) {
        return blocked || ticks > 0.0 && ticks <= Math.ceil((0.5 - margin) / 0.34);
    }

    static boolean imminent(Hazards.Kind kind, double margin, double ticks, boolean blocked) {
        return kind != Hazards.Kind.TNT && kind != Hazards.Kind.SHOT && kind != Hazards.Kind.CHARGE
            ? false
            : ticks <= 0.0 || tooLate(margin, ticks, blocked && ticks <= 6.0);
    }

    private void dodge(Location at, Hazards.Zone hazard) {
        this.pet.intercept = null;
        this.pet.fetch = null;
        this.fleeUntil = this.app.time + 10L;
        if (hazard.kind() == Hazards.Kind.HEAT && (this.w.isInLava() || ShoreApproach.lava(at))) {
            Lava.rememberPour(this.pet, at);
        }
        if (this.pet.sitHome != null) {
            this.pet.sitAlertUntil = Math.max(this.pet.sitAlertUntil, this.app.time + 60L);
            if (hazard.kind()==Hazards.Kind.HEAT && GuardDuty.touching(at,this.w.getWidth()*.5,Material.WITHER_ROSE))
                Pack.state(this.pet).rosePost=this.pet.sitHome;
        }

        Vector body = Hazards.body(at);
        this.escapeFoe = hazard.kind()!=Hazards.Kind.TNT && hazard.kind()!=Hazards.Kind.CREEPER ? null :
                this.w.getTarget() instanceof Player p ? p.getUniqueId() :
                BlastRisk.assessedOpponent(this.pet,this.app.time);
        boolean heat=hazard.kind()==Hazards.Kind.HEAT;
        // A command can put fire in a cached route without sending a block
        // event. Share the observed cell with the next search on first escape.
        if (heat && !this.evading && this.app.atlas != null) {
            Vector p = hazard.from();
            var world = at.getWorld();
            int x = p.getBlockX(), y = p.getBlockY(), z = p.getBlockZ();
            if (y >= world.getMinHeight() && y < world.getMaxHeight() && world.isChunkLoaded(x >> 4, z >> 4))
                this.app.atlas.changed(world.getBlockAt(x, y, z));
        }
        boolean stuck=heat && this.evading && Pack.state(this.pet).progress.stuck(this.app.time,10);
        if(this.contact!=null && (!heat || this.contact.goal()!=this.pet.escape)) {
            if(this.contact.goal()==this.pet.escape)this.pet.escape=null;
            this.contact=null;
        }
        boolean keepExisting = this.evading && !stuck
            && this.pet.escape != null
            && this.pet.escape.getWorld() == at.getWorld()
            && this.pet.escape.distanceSquared(at) >= 1.0
            && Hazards.margin(this.zones, Hazards.body(this.pet.escape)) > 0.5
            && !Footing.heat(at.getWorld(), this.pet.escape.getX(), this.pet.escape.getY(), this.pet.escape.getZ(), 0.45);
        if (!keepExisting && (!this.evading || this.app.time >= this.reevaluate || this.pet.escape == null || this.pet.escape.distanceSquared(at) < 0.8)) {
            Location prev = this.pet.escape;
            var plan = BlastExit.plan(this.pet,hazard,this.escapeFoe);
            Location next = heat && this.pet.goal!=null && this.pet.goal.route.leavingBanks(this.app.time)
                && !(this.w.getTarget() instanceof Player) && !this.pet.shoved.on(this.w,this.app.time)
                ? Heat.ahead(this.pet,at,this.zones) : null;
            if (next==null) next = Hazards.exit(this.w, this.zones, hazard,plan);
            if (next == null) {
                next = Hazards.fallbackExit(this.w, this.zones,plan);
            }

            this.ledge = hazard.kind() == Hazards.Kind.HEAT ? Lava.ledge(this.pet, at, next) : null;
            if (this.ledge != null) next = this.ledge;
            // Give an ordinary level exit from a single rose its usual
            // first step. Only replace it after an actual stall.
            boolean levelRose=heat && !stuck && next!=null && Math.abs(next.getY()-at.getY())<.03 &&
                    at.getBlock().getType()==Material.WITHER_ROSE;
            this.contact=heat && this.ledge==null && !levelRose ? ContactExit.find(this.pet,at) : null;
            if(this.contact!=null)next=this.contact.goal();
            this.pet.escape = next;
            this.reevaluate = this.app.time + 6L;
            if (prev == null || next == null || prev.getWorld() != next.getWorld() || prev.distanceSquared(next) > 2.25) {
                this.w.getPathfinder().stopPathfinding();
            }
        }

        UUID cart = this.app.hazards.carts.single(hazard,this.zones,body);
        this.rollingCart = !this.evading || cart != null && cart.equals(this.rollingCart) ? cart : null;
        this.fleeingFuse = hazard.kind() == Hazards.Kind.CREEPER;
        if (this.fleeingFuse) {
            for (Creeper bomb : this.app.hazards.creepers(at)) {
                if (bomb.getTarget() == this.w) {
                    this.pursuer = bomb.getUniqueId();
                    break;
                }
            }
        }
        this.evading = true;
        this.blastOpponent = hazard.kind() == Hazards.Kind.TNT ? BlastRisk.assessedOpponent(this.pet,this.app.time) : null;
        this.blastRescue = imminent(hazard.kind(), hazard.clearance(body), hazard.eta(body), this.pet.escape == null);
        this.persistentDanger = true;
        // The panic of a burnt animal keeps the goals of this plugin from running, so this cannot wait for them.
        if (heat && (this.walkLedge(at) || WeakGround.leave(this.pet,at) || Heat.turnAway(this.pet,at,hazard))) return;
        if (this.w.isInLava()) {
            this.w.setJumping(true);
        }

        if (this.pet.escape != null) {
            if (this.w.isInLava()) {
                // An exit chosen above the edge may point back across the gap.
                // Check from the actual pool before the first swimming stroke.
                Location shore = heat ? Lava.ledge(this.pet, at, this.pet.escape) : null;
                if (shore != null) this.pet.escape = shore;
                this.swimOut(at,this.pet.escape);
            } else if (this.w.isOnGround() && !this.airborne()) {
                Vector direction = this.pet.escape.toVector().subtract(at.toVector()).setY(0);
                if (!(direction.lengthSquared() < 0.02)) {
                    direction.normalize();
                    if (!dangerAhead(at, direction.clone().multiply(0.8))) {
                        this.w.lookAt(this.pet.escape.clone().add(0.0, 0.4, 0.0), 75.0F, 35.0F);
                    }
                }
            }
        }
    }

    private void swimOut(Location at,Location exit) {
        Vector out = exit.toVector().subtract(at.toVector()).setY(0);
        if (out.lengthSquared() > 0.02) {
            out.normalize().multiply(0.24);
            this.w.setVelocity(new Vector(out.getX(), Math.max(this.w.getVelocity().getY(), 0.34), out.getZ()));
        }
    }

    boolean walkLedge(Location at) {
        if(this.contact!=null) {
            if(this.contact.walk(this.pet,at))return true;
            // A changed wall, lost support or a different danger invalidates
            // the goal too. Do not send navigation to the discarded pad.
            if(this.pet.escape==this.contact.goal()) {
                this.pet.escape=null;
                this.reevaluate=this.app.time;
            }
            this.contact=null;
        }
        if (this.ledge == null || this.ledge != this.pet.escape || this.ledge.getWorld() != at.getWorld()
            || this.ledge.distanceSquared(at) > 3 || !Lava.pad(this.pet, at, this.ledge)) return false;
        this.w.getPathfinder().stopPathfinding();
        return Precision.steer(this.w, this.ledge, this.app.cfg.fleeSpeed);
    }

    void evadeHunter(Mob hunter, boolean cross, boolean covered) {
        if (this.pet.piglin.dodging(this.app.time)) return;
        if (!this.airborne() && this.pet.escape == null && this.pet.intercept == null && !CombatRules.ranged(hunter)) {
            Location here = this.w.getLocation();
            Location enemy = hunter.getLocation();
            if (this.zones.isEmpty() && SpearRun.cover(this.pet, hunter)) return;
            if (hunter instanceof org.bukkit.entity.Piglin && this.zones.isEmpty()
                    && this.pet.piglin.lure(this.pet, hunter, this.pet.owner(), here)) {
                this.pet.kite = here;
                this.pet.fetch = null;
                return;
            }
            double distance = here.distance(enemy);
            this.pet.fetch = null;
            boolean healthy = this.w.getHealth() >= this.pet.maxHP() * 0.5;
            // Ready, and the mob at the throat of the owner is within a leap. Whoever hunts the wolf can wait.
            if (healthy && this.zones.isEmpty() && this.app.time >= this.pet.nextAttack && this.w.getTarget() instanceof Mob near
                    && near.getTarget() != null && near.getTarget() == this.pet.owner() && !(near instanceof Creeper)
                    && !CombatRules.ranged(near) && near.getLocation().distanceSquared(here) <= 9
                    && near.getLocation().distanceSquared(near.getTarget().getLocation()) <= 25) {
                this.pet.kite = null;
                return;
            }
            if (healthy && this.zones.isEmpty() && this.pet.burrow.press(this.pet, hunter, distance)) {
                this.pet.kite = here;
                return;
            }
            if (cross && this.w.getTarget() != null) {
                Location target = this.w.getTarget().getLocation();
                if (target.getWorld() != here.getWorld()) {
                    return;
                }

                Vector toward = target.toVector().subtract(here.toVector()).setY(0);
                Vector outward = here.toVector().subtract(enemy.toVector()).setY(0);
                if (Tactics.commitCross(healthy, here.distanceSquared(target), distance, target.distanceSquared(enemy), toward.dot(outward))
                        || Triage.cover(this.pet, this.w.getTarget(), here, target)) {
                    return;
                }
            }

            double length = Tactics.separation(distance, cross && healthy);
            if (length <= 0.0) {
                if (!cross && covered && distance <= 7.0) {
                    this.pet.kite = here;
                }
            } else {
                Player owner = this.pet.owner();
                if (owner != null) {
                    MeleeSafety.Flight flight = this.app.cfg.meleeEntry && SpearSpace.active(hunter)
                        && MeleeSafety.pursuit(this.pet, hunter, owner)
                        ? this.pet.melee.flight(this.pet, hunter, here, enemy) : null;
                    this.pet.kite = this.escapeRoute(here, enemy, owner.getLocation(), (int)Math.ceil(length), flight);
                    if (this.pet.kite != null && flight != null)
                        this.pet.observation.defense(CombatObservation.Defense.PULL, this.app.time);
                    if (this.pet.kite != null) {
                        this.stepHeight(true);
                        this.faceEscape(here, this.pet.kite, flight != null && flight.spear());
                    }
                }
            }
        }
    }

    void evadeSentryFoe(Player foe, Location home) {
        if (!this.airborne() && this.pet.escape == null && this.pet.intercept == null) {
            Location here = this.w.getLocation();
            Location enemy = foe.getLocation();
            if (enemy.getWorld() == here.getWorld()) {
                if (here.distanceSquared(enemy) >= 100.0) {
                    this.pet.kite = null;
                } else {
                    Location route = this.escapeRoute(here, enemy, home, 7);
                    if (route == null) {
                        route = this.escapeRoute(here, enemy, null, 7);
                    }

                    if (route != null) {
                        this.pet.kite = route;
                        this.stepHeight(true);
                        this.faceEscape(here, route, false);
                    }
                }
            }
        }
    }

    private void faceEscape(Location at, Location goal, boolean spear) {
        if (this.w.isOnGround() && !this.airborne() && !this.w.isInWater()) {
            Vector v = goal.toVector().subtract(at.toVector()).setY(0);
            if (v.lengthSquared() > 0.1
                && !dangerAhead(at, v.clone().normalize().multiply(0.75))
                && Math.hypot(this.w.getVelocity().getX(), this.w.getVelocity().getZ()) < 0.38) {
                if (spear) {
                    Vector moving = this.w.getVelocity().setY(0);
                    if (moving.lengthSquared() > .0064 && v.dot(moving) > 0) {
                        v.normalize().add(moving.normalize().multiply(1.4));
                    }
                    this.w.lookAt(at.clone().add(v).add(0,this.w.getEyeHeight(),0), 22F, 12F);
                } else {
                    this.w.lookAt(goal.clone().add(0.0, 0.4, 0.0), 70.0F, 35.0F);
                }
            }
        }
    }

    private Location escapeRoute(Location at, Location enemy, Location owner, int length) {
        return escapeRoute(at, enemy, owner, length, null);
    }

    private Location escapeRoute(Location at, Location enemy, Location owner, int length, MeleeSafety.Flight flight) {
        return escapeRoute(at, enemy, owner, length, flight, false);
    }

    private Location escapeRoute(Location at, Location enemy, Location owner, int length, MeleeSafety.Flight flight,
                                 boolean divert) {
        double angle = Math.atan2(at.getZ() - enemy.getZ(), at.getX() - enemy.getX());
        Location step = this.quickStep(at, angle);
        double before = at.distanceSquared(enemy);
        if (step == null
            || !(step.distanceSquared(enemy) > before)
            || owner != null && !(step.distanceSquared(owner) <= Math.max(121.0, at.distanceSquared(owner)))) {
            Location route = null;
            double score = 0.0;
            boolean boxedIn = !this.blastRescue && before>=20.25 && Manners.pocket(at);
            double minimum = boxedIn ? Math.max(16, Math.pow(Math.sqrt(before)-.8,2)) : before;
            double ownerSq = owner == null ? 0.0 : at.distanceSquared(owner);
            boolean lance = flight != null && flight.spear();
            boolean turnAway = flight != null && flight.tightTurn(ownerSq, before) && this.pet.retreating
                && !this.app.combat.urgency.tracked(this.pet.ownerId);
            boolean outrun = lance && (this.pet.retreating || this.pet.pressure.fleeing(this.app.time))
                && this.w.getHealth() <= this.pet.maxHP() * .5 && !this.app.combat.urgency.tracked(this.pet.ownerId);
            double radius = outrun ? 15.5 : turnAway ? 14.5 : lance ? 13 : 11;
            double limit = Math.max(radius * radius, ownerSq + 1);

            for (int turn : lance ? LURE : divert ? EdgeEscape.TURNS : TURNS) {
                double dir = angle + Math.toRadians(turn);

                for (int n = length; n >= 1; n--) {
                    Location candidate = at.clone().add(Math.cos(dir) * n, 0.0, Math.sin(dir) * n).toBlockLocation().add(0.5, 0.0, 0.5);
                    if ((Landing.platform(candidate) || Landing.platform(candidate.add(0.0, 1.0, 0.0)) || Landing.platform(candidate.add(0.0, -2.0, 0.0)))
                        && (owner == null || candidate.distanceSquared(owner) <= limit)) {
                        double gain = candidate.distanceSquared(enemy) - minimum;
                        double value = gain - Math.abs(turn) * (boxedIn?.015:.05);
                        if (flight != null) {
                            if (value <= 0 && (!lance || before < 36 || gain < -2.6 * Math.sqrt(before))) continue;
                            double cost = outrun && before < 8 * 8 ? flight.inwardCost(at, candidate, before) : 0;
                            value = Math.max(.01, value + flight.score(at, candidate, owner) - cost);
                        }
                        if (!(value <= score) && Footing.clear(at, candidate) && this.safePath(at, candidate) && !this.w.collidesAt(candidate)) {
                            if (!this.w.hasLineOfSight(candidate.clone().add(0.0, 0.6, 0.0))) {
                                // A high score on the far side of a wall can pin a wolf
                                // indefinitely. Look for a shorter landing on this ray.
                                if (!this.blastRescue) continue;
                                value *= 0.25;
                            }

                            if (owner != null && candidate.distanceSquared(owner) < 4.0) {
                                value *= 0.35;
                            }

                            boolean end = divert && EdgeEscape.deadEnd(at, candidate);
                            if (end) value *= .15;
                            if (divert && EdgeEscape.across(at, candidate, owner)) value *= .25;

                            // Do not trade both exits for a fraction of a block when
                            // already clear. Close attacks and blasts still need distance.
                            boolean boxed = !this.blastRescue && Manners.pocket(candidate);
                            if (boxed && before>=20.25) continue;
                            if (boxed) value *= .43;
                            if (value > score) {
                                route = candidate;
                                score = value;
                            }
                            if (!boxed && !end) break;
                        }
                    }
                }
            }

            if (divert && (route == null || at.distanceSquared(route) <= 3.25)) {
                Location past = EdgeEscape.slip(this.pet, at, enemy, owner, before);
                if (past != null) {
                    this.nextEscape = this.app.time + Math.min(18, 3 * Math.round(at.distance(past)));
                    return past;
                }
            }
            return route;
        }

        return step;
    }

    private void endDodge() {
        this.fleeingFuse = false;
        this.evading = false;
        this.blastOpponent = null;
        this.rollingCart = null;
        this.escapeFoe = null;
        this.ledge = null;
        this.contact = null;
        this.nextEscape = 0L;
        this.pet.escape = null;
        this.fleeUntil = 0L;
    }

    /** Stop the old escape path when the pursuer changes targets. A cold
     * creeper may already be missing from the cell's list of lit fuses. */
    private boolean watchCreeper(Player owner, Location at, Iterable<LivingEntity> enemies) {
        if (owner == null || owner.getWorld() != at.getWorld() || this.pet.retreating
                || this.pet.pressure.fleeing(this.app.time)) return false;
        if (this.fleeingFrom != null && this.pet.escape != null && this.app.time < this.fleeUntil
                && at.getWorld().getEntity(this.fleeingFrom) instanceof Creeper bomb && bomb.isValid()
                && bomb.getTarget() == owner && !bomb.isIgnited()
                && (bomb.getFuseTicks() <= 0 || CreeperRescue.outside(bomb, at))) {
            this.fleeUntil = this.app.time;
            this.fleeingFrom = null;
            this.pet.escape = null;
            this.w.getPathfinder().stopPathfinding();
            if (bomb.getFuseTicks() <= 0 && this.pet.canFight() && this.pet.focus == null && this.w.getTarget() == null
                    && !this.pet.called() && !this.pet.paused && !this.pet.diving.active
                    && this.app.time >= this.pet.runUntil && this.pet.kite == null
                    && !Cohesion.returning(this.pet, owner, this.pet.returning(owner))
                    && bomb.getLocation().distanceSquared(owner.getLocation()) <= Math.min(64, this.app.cfg.chaseLimit * this.app.cfg.chaseLimit)
                    && this.app.combat.rescue.sweep(this.pet, bomb)) return true;
        }
        // Stay clear until the fuse goes out. Check for competing hazards
        // again next tick, before resuming an intercept or taking another step.
        if (this.pet.sitHome != null || this.pet.restricted || this.pet.paused || !this.w.isOnGround()
                || this.app.time < this.pet.recallUntil || this.airborne()) return false;
        for (LivingEntity e : enemies) {
            if (e instanceof Creeper bomb && bomb.isValid() && bomb.getTarget() == owner && !bomb.isIgnited()
                    && bomb.getFuseTicks() > 0 && CreeperRescue.outside(bomb, at)
                    && bomb.getLocation().distanceSquared(owner.getLocation()) < 81 && Landing.safeStep(at)) {
                this.pet.escape = at;
                this.pet.intercept = null;
                this.nextEscape = 0;
                this.fleeUntil = this.app.time + 1;
                this.w.getPathfinder().stopPathfinding();
                this.w.lookAt(bomb, 60, 30);
                return true;
            }
        }
        return false;
    }

    // A charged creeper can still be in the danger index as it stops
    // hissing. Avoid running through the owner while the fuse unwinds.
    private boolean slowing(Location at) {
        var nearby = this.app.hazards.creepers(at);
        if (nearby.size() != 1) return false;
        Creeper bomb = nearby.getFirst();
        if (!bomb.isValid() || !bomb.isPowered() || bomb.isIgnited() || bomb.getExplosionRadius() > 3) return false;
        int fuse = bomb.getFuseTicks();
        boolean cooling = bomb.getUniqueId().equals(this.lastCharge)
            && CreeperFlight.cooling(this.app.time - this.lastChargeAt, this.lastFuse, fuse, bomb.getMaxFuseTicks());
        this.lastCharge = bomb.getUniqueId();
        this.lastChargeAt = this.app.time;
        this.lastFuse = fuse;
        if (!cooling || at.distanceSquared(bomb.getLocation()) < 64
                || this.pet.sitHome != null || this.pet.retreating || this.pet.restricted
                || this.pet.pressure.fleeing(this.app.time) || this.airborne() || !this.w.isOnGround()) return false;
        Player owner = this.pet.owner();
        if (owner == null || owner.getWorld() != at.getWorld() || owner.getLocation().distanceSquared(bomb.getLocation()) > 121
                || bomb.getTarget() != this.w && bomb.getTarget() != owner || !Landing.safeStep(at)) return false;
        this.pet.escape = at;
        this.pet.intercept = null;
        this.nextEscape = 0;
        this.fleeUntil = this.app.time + 1;
        if (this.w.getPathfinder().hasPath()) this.w.getPathfinder().stopPathfinding();
        this.w.lookAt(bomb, 60, 30);
        return true;
    }

    void dangers() {
        Location at = this.w.getLocation();
        this.needsRescue = this.blastRescue = this.persistentDanger = false;
        this.zones = PackRelations.danger(this.app.hazards.scan(at), this.pet);
        boolean combatActive = this.w.getTarget() != null || this.pet.focus != null;
        if (!combatActive && !this.zones.isEmpty() && this.pet.trek!=null && this.pet.trek.crossingGap())
            this.zones=Heat.besideFall(at,this.zones);
        boolean landing = this.pet.trek!=null && this.pet.trek.landing(this.app.time) && !this.w.isOnGround();
        Hazards.Zone immediate = this.zones.isEmpty() ? null : Hazards.threat(BlastRisk.alert(this.zones, this.pet, at),
            Hazards.body(at), combatActive || landing);

        if (immediate == null
            && (
                this.w.isInLava()
                    || this.w.isInPowderedSnow()
                    // A walking warning must not interrupt a turn in the air before
                    // the movement guard (.035) has even reached the hot corner.
                    || (Footing.heat(at.getWorld(), at.getX(), at.getY(), at.getZ(),
                        this.w.getWidth() * 0.5 + (landing ? 0 : .05)) && !Heat.overhang(this.pet, at))
                    || GuardDuty.escape(at.getBlock().getType())
                    || GuardDuty.escape(at.clone().subtract(0.0, 1.0, 0.0).getBlock().getType())
            ) && !WeakGround.settled(this.pet, at)
              && !(landing && (this.pet.trek.aboveHeat(this.w,at,this.app.time,this.w.getWidth()*.5)
                    || this.pet.trek.finishLeap(this.w,this.app.time)))) {
            immediate = Hazards.localHeatZone(at);
            if (immediate != null) {
                ArrayList<Hazards.Zone> combined = new ArrayList<>(this.zones.size() + 1);
                combined.addAll(this.zones);
                combined.add(immediate);
                this.zones = combined;
            }
        }

        if (immediate == null) {
            immediate = Heat.incoming(this.pet, at);
            if (immediate != null) {
                var danger = new ArrayList<>(this.zones);
                danger.add(immediate);
                this.zones = danger;
            }
        }
        if (immediate == null && !this.zones.isEmpty()) {
            immediate = Hazards.explosiveThreat(BlastRisk.alert(this.zones, this.pet, at), Hazards.body(at));
        }
        if (immediate != null) {
            // The explosion escape used to consume *every* in-reach fuse before a
            // rescue could be considered. Heat, TNT and incoming missiles still win.
            if (immediate.kind() == Hazards.Kind.CREEPER && this.app.combat.rescue.protect(this.pet, this.app.hazards.creepers(at))) {
                this.endDodge();
                return;
            }
            if (landing && !combatActive && immediate.kind()==Hazards.Kind.HEAT && this.w.isInLava()) {
                Location bank=this.pet.trek.risingExit(this.pet,at,this.app.time);
                if (bank!=null) {
                    Lava.rememberPour(this.pet,at);
                    this.w.setJumping(true);
                    this.swimOut(at,bank);
                    return;
                }
            }
            if (immediate.kind() == Hazards.Kind.CREEPER && this.slowing(at)) return;
            this.dodge(at, immediate);
        } else {
            if (this.evading) {
                if (this.pet.escape != null
                    && !this.fleeingFuse
                    && !BlastRisk.cleared(this.pet, this.app.time, this.blastOpponent)
                    && !this.app.hazards.carts.stopped(this.rollingCart)
                    && this.app.time < this.fleeUntil
                    && at.getWorld() == this.pet.escape.getWorld()
                    && at.distanceSquared(this.pet.escape) > 0.64) {
                    return;
                }

                if (this.fleeingFuse) this.w.getPathfinder().stopPathfinding();
                this.endDodge();
            }

            Player owner = this.pet.owner();
            LivingEntity worst = this.pet.pressure.threat(this.w, this.app.time);
            boolean explosion = false;
            double best = worst == null ? Double.NEGATIVE_INFINITY : 50.0;
            LinkedHashSet<LivingEntity> enemies = new LinkedHashSet<>(this.app.hazards.creepers(at));
            Urgency.Hunt hunt = this.app.combat.urgency.hunt(this.w);
            if (hunt.closest() != null
                && (
                    this.pet.odds.leave(this.pet, hunt)
                        || this.pet.retreating
                        || owner == null
                        || !this.w.isAdult()
                        || hunt.closest() instanceof Warden
                        || hunt.closest() instanceof Creeper
                )) {
                enemies.add(hunt.closest());
            }

            // The cell index drops a creeper as soon as the fuse goes cold.
            // Keep only the same live pursuer while it still targets this wolf.
            if (this.pursuer != null) {
                if (at.getWorld().getEntity(this.pursuer) instanceof Creeper b && b.isValid()
                        && b.getTarget() == this.w && b.getLocation().distanceSquared(at) <= 225) enemies.add(b);
                else this.pursuer = null;
            }

            if (this.pet.retreating
                && this.pet.danger != null
                && this.app.time < this.pet.dangerUntil
                && Bukkit.getEntity(this.pet.danger) instanceof Mob m
                && m.getWorld() == this.w.getWorld()) {
                enemies.add(m);
            }

            for (LivingEntity e : enemies) {
                if (e != this.w && e.isValid() && !e.isDead()) {
                    double d2 = e.getLocation().distanceSquared(at);
                    boolean creeper = e instanceof Creeper c
                        && Rules.fuse(c.getFuseTicks(), c.getMaxFuseTicks(), c.isIgnited())
                        && CreeperFlight.inBlast(c, owner, d2);
                    if ((
                            creeper
                                || e instanceof Mob m
                                    && (
                                        m.getTarget() == this.w
                                            || this.pet.retreating && this.app.time < this.pet.dangerUntil && e.getUniqueId().equals(this.pet.danger)
                                    )
                        )
                        && (creeper || !(d2 > 144.0) || this.w.hasLineOfSight(e) && (owner == null || !(at.distanceSquared(owner.getLocation()) > 100.0)))) {
                        double score = (creeper ? 300 : 90) - d2;

                        if (creeper && owner != null && e.getLocation().distanceSquared(owner.getLocation()) <= 9.0) {
                            score += 120.0;
                        }

                        if (score > best) {
                            best = score;
                            worst = e;
                            explosion = creeper;
                        }
                    }
                }
            }

            if (explosion) {
                // A hunter may become primed between the cell scan and its attack.
                if (this.app.combat.rescue.protect(this.pet, enemies) || this.slowing(at)) return;
                this.blastRescue = true;
            }

            if (!explosion && !this.app.hazards.spears(at).isEmpty()) {
                if (this.zones.isEmpty() && SpearFall.dodge(this.pet, owner, at)) return;
                if (this.pet.spearRun.evade(this.pet, owner, at, this.zones.isEmpty())) return;
            }

            if (worst == null && this.watchCreeper(owner, at, enemies)) return;
            if (worst == null && this.app.combat.rescue.sweep(this.pet)) {
                this.pet.escape = null;
            } else {
                this.pet.intercept = null;
                if (worst == null) {
                    if (this.app.time >= this.fleeUntil || this.pet.escape != null && at.distanceSquared(this.pet.escape) < 1.0) {
                        this.pet.escape = null;
                    }

                    if (hunt.count() == 1 && this.pet.escape == null && this.pet.canFight()) {
                        Mob threat = hunt.closest();
                        this.app.combat.repel(this.pet, owner, threat);
                        if (threat.isValid()
                            && !threat.isDead()
                            && threat.getTarget() == this.w
                            && !this.pet.solo
                            && !this.pet.counter
                            && this.pet.kite == null
                            && at.distanceSquared(threat.getLocation()) <= 25.0) {
                            this.evadeHunter(threat, this.w.getTarget() != null, false);
                        }
                    }
                } else {
                    if (this.pet.escape == null || !worst.getUniqueId().equals(this.fleeingFrom)) {
                        this.nextEscape = 0L;
                        this.fleeingFrom = worst.getUniqueId();
                        this.w.getPathfinder().stopPathfinding();
                    }

                    this.fleeUntil = this.app.time + (explosion ? 12 : 18);
                    boolean charging = !explosion && this.app.cfg.meleeEntry && worst instanceof Mob spear
                        && SpearSpace.active(spear);
                    Mob hunter = !explosion && (this.pet.retreating || this.pet.pressure.fleeing(this.app.time) || charging)
                        && MeleeSafety.pursuit(this.pet, worst, owner) ? (Mob)worst : null;
                    // A running wolf loses nothing by it, and one in a corner has nothing else.
                    if (!explosion && this.pet.burrow.bite(this.pet, owner, worst)) this.nextEscape = this.app.time;
                    if (!explosion && this.pet.escape != null && this.pet.burrow.settled(this.app.time)) return;
                    if (hunter != null && charging && hunt.count() == 1 && hunt.closest() == hunter
                            && this.zones.isEmpty() && this.pet.piglin.peel(this.pet, hunter, owner, at)) {
                        this.pet.escape = at;
                        this.nextEscape = 0;
                        this.pet.fetch = null;
                        return;
                    }
                    if (hunter != null && this.zones.isEmpty() && this.pet.melee.hold(this.pet, hunter, at, owner.getLocation(), hunt)) {
                        this.pet.escape = at;
                        this.nextEscape = 0;
                        this.pet.fetch = null;
                        if (this.w.getPathfinder().hasPath()) this.w.getPathfinder().stopPathfinding();
                        return;
                    }
                    if (this.pet.escape == null
                        || this.app.time >= this.nextEscape
                        || this.bombing != explosion
                        || !(at.distanceSquared(this.pet.escape) > 2.0)) {
                        this.bombing = explosion;
                        this.nextEscape = this.app.time + 6L;
                        Location threat = worst.getLocation();
                        MeleeSafety.Flight flight = hunter == null ? null : this.pet.melee.flight(this.pet, hunter, at, threat);
                        if (flight != null && (flight.restart() || flight.spear())) this.nextEscape = this.app.time + 2;
                        Burrow.Way way = explosion || !this.zones.isEmpty() ? null
                            : this.pet.burrow.flee(this.pet, worst, hunt, owner, at);
                        if (way != null) {
                            this.pet.fetch = null;
                            this.pet.escape = way.steps().size() < 2 ? at : Burrow.goal(way, at.getWorld());
                            this.nextEscape = this.app.time + 4;
                            this.pet.observation.defense(way.cornered() ? CombatObservation.Defense.STAND : CombatObservation.Defense.EXIT, this.app.time);
                            if (way.steps().size() > 1) this.faceEscape(at, this.pet.escape, false);
                            else this.w.lookAt(worst, 60, 40);
                            if (way.cornered() && owner != null && this.pet.pressure.fleeing(this.app.time)
                                    && this.pet.pressure.failed(this.w, this.app.time)) this.needsRescue = true;
                            return;
                        }
                        Location route = worst instanceof Creeper bomb
                            && (bomb.isPowered() || this.pursuer != null
                                || hunt.count() <= 1 && this.pet.focus == null && this.w.getTarget() == null)
                            ? CreeperFlight.step(this.pet, bomb, owner, at, threat) : null;
                        if (route != null) {
                            if (this.pet.escape != null && this.pet.escape.distanceSquared(route) > 9)
                                this.w.getPathfinder().stopPathfinding();
                            this.nextEscape = this.app.time + 4;
                            this.fleeUntil = this.app.time + 3;
                        } else {
                            boolean divert = owner != null && !explosion && worst == hunt.closest()
                                && this.pet.odds.pursuedBy(worst.getUniqueId());
                            route = this.escapeRoute(at, threat, !explosion && owner != null ? owner.getLocation() : null, 7, flight, divert);
                        }
                        if (route == null && !explosion && owner != null) {
                            route = this.escapeRoute(at, threat, null, 7, flight);
                        }
                        boolean leavingCorner = false;
                        if (flight != null && (route == null || at.distanceSquared(route) < 1)) {
                            Location open = this.pet.melee.opening(this.pet, hunter, at, threat, owner.getLocation(), hunt);
                            if (open != null) {
                                route = open;
                                leavingCorner = true;
                                this.nextEscape = this.app.time + 9;
                            }
                        }

                        this.pet.fetch = null;
                        this.pet.escape = route != null ? route : at;
                        if (route != null) {
                            if (flight != null) this.pet.observation.defense(leavingCorner ? CombatObservation.Defense.EXIT
                                : flight.spear() ? CombatObservation.Defense.PULL
                                : flight.restart() ? CombatObservation.Defense.RESTART : CombatObservation.Defense.AXIS, this.app.time);
                            this.faceEscape(at, route, flight != null && flight.spear());
                        } else if (owner != null && this.pet.pressure.fleeing(this.app.time) && this.pet.pressure.failed(this.w, this.app.time)) {
                            this.needsRescue = true;
                        }
                    }
                }
            }
        }
    }

    private Location quickStep(Location at, double angle) {
        if (this.w.isOnGround() && !this.w.isInWater() && !this.w.isInLava() && !this.airborne()) {
            double x = Math.cos(angle);
            double z = Math.sin(angle);
            Location here = at.toBlockLocation().add(0.5, 0.0, 0.5);
            int dx = Math.abs(x) >= Math.abs(z) ? (x > 0.0 ? 1 : -1) : 0;
            int dz = dx == 0 ? (z > 0.0 ? 1 : -1) : 0;
            Location up = here.clone().add(dx, 1.0, dz);
            return Landing.platform(up)
                    && Footing.clear(at, up)
                    && this.safePath(at, up)
                    && !(Math.abs(up.getY() - at.getY() - 1.0) > 0.06)
                    && !this.w.collidesAt(up)
                    && here.clone().add(0.0, 1.0, 0.0).getBlock().isPassable()
                ? up
                : null;
        }

        return null;
    }

    private static boolean airColumn(Location pos) {
        if (Landing.safeStep(pos) && pos.getBlockY() + 2 < pos.getWorld().getMaxHeight()) {
            for (int y = 0; y <= 2; y++) {
                Block b = pos.clone().add(0.0, y, 0.0).getBlock();
                if (!b.isPassable() || b.isLiquid() || Landing.danger(b.getType())) {
                    return false;
                }
            }

            return true;
        }

        return false;
    }

    static boolean canDescend(double hp, double max, int height, int limit, double safe, double multiplier) {
        if (!(max <= 0.0) && height >= 3 && height <= limit && height <= 5) {
            double minimum = height == 3 ? 0.55 : (height == 4 ? 0.75 : 0.85);
            if (hp < max * minimum) {
                return false;
            }

            double risk = Math.ceil(Math.max(0.0, height + 0.5 - safe) * Math.max(0.0, multiplier));
            return hp - risk >= Math.max(4.0, max * (height > 3 ? 0.6 : 0.45));
        }

        return false;
    }

    boolean descend(Location goal, boolean fighting) {
        if (!fighting && Decision.resting(this.pet)) return false;
        int limit = Math.min(this.app.cfg.maxDrop, FallGuard.limit(this.pet));
        if (limit >= 3
            && !this.airborne()
            && this.app.time >= this.cooldown
            && this.w.isOnGround()
            && !this.w.isInWater()
            && !this.w.isInLava()
            && !(this.w.getWidth() > 0.95)
            && !(this.w.getHeight() > 1.15)
            && !this.pet.retreating) {
            Location here = this.w.getLocation();
            if (!(here.getY() - goal.getY() < 2.5) && !(this.w.getHealth() < this.pet.maxHP() * 0.55)) {
                Vector delta = goal.toVector().subtract(here.toVector()).setY(0);
                if (delta.lengthSquared() < 0.5) {
                    return false;
                }

                int x = Math.abs(delta.getX()) >= Math.abs(delta.getZ()) ? (delta.getX() > 0.0 ? 1 : -1) : 0;
                int z = x == 0 ? (delta.getZ() > 0.0 ? 1 : -1) : 0;
                Location center = here.toBlockLocation().add(0.5, 0.0, 0.5);
                if (!(Math.abs(center.getY() - here.getY()) > 0.08) && Landing.platform(center) && airColumn(center)) {
                    Location edge = center.clone().add(x, 0.0, z);
                    if (airColumn(edge) && edge.getWorld().getWorldBorder().isInside(edge)) {
                        for (int depth = 1; depth <= limit; depth++) {
                            Location at = edge.clone().subtract(0.0, depth, 0.0);
                            if (!Landing.safeStep(at) || !at.getBlock().isPassable() || at.getBlock().isLiquid()) {
                                return false;
                            }

                            if (Landing.platform(at)) {
                                AttributeInstance safe = this.w.getAttribute(Attribute.SAFE_FALL_DISTANCE);
                                AttributeInstance factor = this.w.getAttribute(Attribute.FALL_DAMAGE_MULTIPLIER);
                                if (canDescend(
                                        this.w.getHealth(),
                                        this.pet.maxHP(),
                                        depth,
                                        limit,
                                        safe == null ? 3.0 : safe.getValue(),
                                        factor == null ? 1.0 : factor.getValue()
                                    )
                                    && !(at.distanceSquared(goal) >= here.distanceSquared(goal))
                                    && !(at.getY() < goal.getY() - 1.0)
                                    && !this.w.collidesAt(at)
                                    && this.safePath(here, at)
                                    && !(Hazards.margin(this.zones, Hazards.body(at)) <= 0.0)
                                    && at.getWorld().getNearbyLivingEntities(at, 0.55, 0.75, e -> e != this.w).isEmpty()) {
                                    Player owner = this.pet.owner();
                                    if (!fighting && owner != null) {
                                        TrailFang.VerticalShaft shaft = this.app.activeShaft(owner);
                                        if (shaft != null && Terrain.inShaftColumn(at.getX(), at.getZ(), shaft.x(), shaft.z())) {
                                            return false;
                                        }
                                    }

                                    this.descending = true;
                                    this.landing = at;
                                    this.launched = this.app.time;
                                    this.cooldown = this.app.time + 22L;
                                    this.w.getPathfinder().stopPathfinding();
                                    Vector move = at.toVector().subtract(here.toVector()).setY(0).normalize().multiply(0.28);
                                    this.w.setVelocity(move.setY(0.1));
                                    return true;
                                }

                                return false;
                            }
                        }

                        return false;
                    }

                    return false;
                }

                return false;
            } else {
                return false;
            }
        } else {
            return false;
        }
    }

    static Vector steerAir(Vector current, Vector desired, double acceleration) {
        Vector change = desired.clone().subtract(current).setY(0);
        if (change.lengthSquared() > acceleration * acceleration) {
            change.normalize().multiply(acceleration);
        }

        return current.clone().add(change);
    }

    private boolean angled(Location here, Location center, Location goal, int x, int z) {
        Location probe = center.clone().add(x, -1.0, z);
        if (Landing.safeStep(probe) && probe.getBlock().isPassable()) {
            for (int[] shift : new int[][]{{2, 2}, {2, 1}, {1, 2}, {3, 1}, {1, 3}}) {
                Location pad = center.clone().add(x * shift[0], 0.0, z * shift[1]);
                if (!(pad.distanceSquared(goal) >= here.distanceSquared(goal))
                    && !(pad.distanceSquared(here) > 12.5)
                    && Landing.platform(pad)
                    && airColumn(pad)
                    && this.safePath(here, pad)
                    && !this.w.collidesAt(pad)
                    && pad.getWorld().getNearbyLivingEntities(pad, 0.5, 0.6, e -> e != this.w).isEmpty()) {
                    Vector route = pad.toVector().subtract(here.toVector()).setY(0);
                    Vector toward = goal.toVector().subtract(here.toVector()).setY(0);
                    if (!(route.clone().normalize().dot(toward.normalize()) < 0.91)) {
                        boolean gap = false;
                        boolean clear = true;
                        double half = this.w.getWidth() * 0.5;

                        for (int n = 1; n < 12 && clear; n++) {
                            Location mid = here.clone().add(route.clone().multiply(n / 12.0));

                            for (double a : new double[]{-half, half}) {
                                for (double b : new double[]{-half, half}) {
                                    Location corner = mid.clone().add(a, 0.0, b);
                                    if (!airColumn(corner) || !corner.getWorld().getWorldBorder().isInside(corner)) {
                                        clear = false;
                                    }
                                }
                            }

                            if (!clear) {
                                break;
                            }

                            Block floor = mid.clone().subtract(0.0, 1.0, 0.0).getBlock();
                            if (floor.isLiquid() || Landing.danger(floor.getType())) {
                                clear = false;
                            }

                            if (floor.isPassable()) {
                                gap = true;
                            }
                        }

                        if (clear && gap && Heat.arc(this.pet, here, pad)) {
                            this.takeoff = here;
                            this.landing = pad;
                            this.descending = false;
                            this.launched = this.app.time;
                            this.cooldown = this.app.time + 15L;
                            this.w.getPathfinder().stopPathfinding();
                            this.w.setVelocity(route.multiply(0.08333333333333333).setY(0.42));
                            return true;
                        }
                    }
                }
            }

            return false;
        }

        return false;
    }

    /** Use the same vertical impulse and air steering as a level jump, with the actual time to touchdown. */
    boolean cross(Location goal) {
        return cross(goal, false);
    }

    boolean cross(Location goal, boolean exact) {
        if (!canCross()) return false;
        this.nextCross = this.app.time + 2;
        Location from = this.w.getLocation();
        Crossing.Plan plan = exact ? Crossing.exact(this.pet, from, goal) : Crossing.choose(this.pet, from, goal);
        return launch(from,plan,false);
    }

    boolean canCross() {
        long now = this.app.time;
        return this.app.cfg.jump && now >= this.cooldown && now >= this.nextCross && !this.airborne()
            && this.w.isOnGround() && !this.w.isInLava() && this.w.getWidth() <= .95 && this.w.getHeight() <= 1.15;
    }

    boolean overWeak() {
        return this.vault==this.launched && this.landing!=null && this.takeoff!=null && !this.w.isOnGround()
            && this.app.time-this.launched<=this.flightTicks;
    }

    // One block up means a shorter flight. Wait for a planted step on the
    // next terrace, then allow the usual grounded checks to consider the next rise.
    boolean ascend(Location from, Crossing.Plan plan) {
        if (!this.launch(from,plan,true)) return false;
        this.cooldown=this.launched+this.flightTicks+1;
        return true;
    }

    boolean launch(Location from, Crossing.Plan plan, boolean obstacle) {
        if (plan == null || Decision.resting(this.pet)) return false;
        long now = this.app.time;
        if (obstacle) this.vault=now;
        this.riseUntil=now+plan.hold();
        this.takeoff = from;
        this.landing = plan.landing();
        this.descending = false;
        this.launched = now;
        this.flightTicks = plan.ticks();
        this.brakeUntil=plan.brake() ? now+this.flightTicks-4 : 0;
        this.cooldown = now + Math.max(12, this.flightTicks + (obstacle && this.w.getTarget()==null ? 0 : 1));
        this.w.getPathfinder().stopPathfinding();
        along(this.w, from, this.landing);
        Vector launch = plan.hold()>0 ? new Vector() :
            this.landing.toVector().subtract(from.toVector()).multiply(1.0 / this.flightTicks);
        this.w.setVelocity(launch.setY(.42));
        return true;
    }

    boolean jump(Location goal) {
        if (this.airborne()) return true;
        if (Decision.resting(this.pet)) return false;
        if (this.pet.shoved.on(this.w, this.app.time)) return false;
        this.flightTicks = 12;
        if (this.app.cfg.jump
            && this.app.time >= this.cooldown
            && this.w.isOnGround()
            && !this.w.isInWater()
            && !this.w.isInLava()
            && !(this.w.getWidth() > 0.95)
            && !(this.w.getHeight() > 1.15)) {
            Location here = this.w.getLocation();
            double dx = goal.getX() - here.getX();
            double dz = goal.getZ() - here.getZ();
            if (!(Math.max(Math.abs(dx), Math.abs(dz)) < 1.55) && !(Math.abs(goal.getY() - here.getY()) > 2.5)) {
                boolean xAxis = Math.abs(dx) > Math.abs(dz);
                if (Math.min(Math.abs(dx), Math.abs(dz)) > 0.42 * Math.max(Math.abs(dx), Math.abs(dz))) {
                    Location origin = here.toBlockLocation().add(0.5, 0.0, 0.5);
                    if (Math.abs(here.getY() - origin.getY()) < 0.08
                        && Landing.platform(origin)
                        && airColumn(origin)
                        && this.angled(here, origin, goal, dx > 0.0 ? 1 : -1, dz > 0.0 ? 1 : -1)) {
                        return true;
                    }

                    if (Math.min(Math.abs(dx), Math.abs(dz)) > 0.7 * Math.max(Math.abs(dx), Math.abs(dz))) {
                        return false;
                    }
                }

                int x = xAxis ? (dx > 0.0 ? 1 : -1) : 0;
                int z = xAxis ? 0 : (dz > 0.0 ? 1 : -1);
                Location center = here.toBlockLocation().add(0.5, 0.0, 0.5);
                Location edge = center.clone().add(x, -1.0, z);
                if (edge.getWorld().isChunkLoaded(edge.getBlockX() >> 4, edge.getBlockZ() >> 4)
                    && edge.getBlockY() >= edge.getWorld().getMinHeight()
                    && edge.getBlock().isPassable()) {
                    if (!(Math.abs(here.getY() - center.getY()) > 0.08) && Landing.platform(center) && airColumn(center)) {
                        double lateral = xAxis ? here.getZ() - center.getZ() : here.getX() - center.getX();
                        int offset = 1;

                        while (offset <= 3) {
                            Location pos = center.clone().add(x * offset, 0.0, z * offset);
                            if (airColumn(pos) && pos.getWorld().getWorldBorder().isInside(pos)) {
                                if (Landing.platform(pos)) {
                                    if (!this.safePath(here, pos) || !Heat.arc(this.pet, here, pos)) {
                                        return false;
                                    }

                                    if (Rules.jumpSpan(offset - 1, true, true)
                                        && !(pos.distanceSquared(goal) >= here.distanceSquared(goal))
                                        && !this.w.collidesAt(pos)
                                        && pos.getWorld().getNearbyLivingEntities(pos, 0.35, 0.45, e -> e != this.w).isEmpty()) {
                                        double distance = here.distance(pos);
                                        if (!(distance > 3.55) && !(distance < 1.25)) {
                                            if (Math.abs(lateral) > 0.18) {
                                                Vector v = this.w.getVelocity();
                                                this.w.lookAt(pos.clone().add(0.0, 0.35, 0.0), 50.0F, 25.0F);
                                                if (xAxis) {
                                                    v.setZ(-lateral * 0.22).setX(0);
                                                } else {
                                                    v.setX(-lateral * 0.22).setZ(0);
                                                }

                                                this.w.getPathfinder().stopPathfinding();
                                                this.w.setVelocity(v);
                                                return true;
                                            }

                                            Vector launch = pos.toVector().subtract(here.toVector()).setY(0).normalize().multiply(Rules.gapSpeed(distance, 12));
                                            this.takeoff = here;
                                            this.landing = pos;
                                            this.descending = false;
                                            this.launched = this.app.time;
                                            this.cooldown = this.app.time + 15L;
                                            this.w.getPathfinder().stopPathfinding();
                                            this.w.setVelocity(launch.setY(0.42));
                                            return true;
                                        }

                                        return false;
                                    }

                                    return false;
                                }

                                Block below = pos.clone().subtract(0.0, 1.0, 0.0).getBlock();
                                if (below.isPassable() && !below.isLiquid() && !Landing.danger(below.getType())) {
                                    offset++;
                                    continue;
                                }

                                return false;
                            }

                            return false;
                        }

                        return false;
                    }

                    return false;
                }

                return false;
            } else {
                return false;
            }
        } else {
            return false;
        }
    }

    /** Nose first over a gap. Whoever the wolf would rather look at has to wait until it lands. */
    static void along(Wolf w, Location from, Location to) {
        double dx = to.getX() - from.getX(), dz = to.getZ() - from.getZ();
        if (dx * dx + dz * dz < .04) return;
        w.setRotation((float) Math.toDegrees(Math.atan2(-dx, dz)), to.getY() > from.getY() + .5 ? -20 : 15);
        Location here = w.getLocation();
        double d = Math.hypot(dx, dz);
        w.lookAt(new Location(w.getWorld(), here.getX() + dx / d * 6, here.getY() + .35, here.getZ() + dz / d * 6), 60, 35);
    }

    private void guide() {
        long age = this.app.time - this.launched;
        if (this.landing.getWorld() != this.w.getWorld()
            || this.pet.shoved.on(this.w, this.app.time)
            || age > (this.descending ? 24 : 16)
            || age > (this.descending ? 7 : 2) && this.w.isOnGround()
            || this.w.isInWater()) {
            this.landing = null;
        } else if (age > 0L) {
            if (!this.descending && this.takeoff != null && age < this.flightTicks
                    && Crossing.changed(this.pet, this.landing)) {
                Crossing.Plan escape = Crossing.redirect(this.pet, this.takeoff, this.landing, (int)age);
                if (escape != null) {
                    this.riseUntil=0;
                    this.brakeUntil=0;
                    this.landing = escape.landing();
                    this.flightTicks = escape.ticks();
                }
            }
            if (this.takeoff != null && !this.descending && this.w.getTarget() == null) along(this.w, this.takeoff, this.landing);
            Vector diff = this.landing.toVector().subtract(this.w.getLocation().toVector()).setY(0);
            if (diff.length() > 4.5) {
                this.landing = null;
            } else {
                double speed = this.descending ? Math.min(0.28, diff.length() * 0.65) :
                    this.app.time<this.riseUntil ? 0 :
                    Crossing.targetSpeed(diff.length(),this.flightTicks-(int)age,this.app.time<this.brakeUntil);
                if (diff.lengthSquared() > 1.0E-4) {
                    diff.normalize().multiply(speed);
                }

                Vector corrected = steerAir(this.w.getVelocity(), diff, this.descending ? 0.045 : 0.065);
                this.w.setVelocity(corrected);
            }
        }
    }

    static boolean dangerAhead(Location at, Vector delta) {
        return dangerAhead(at, delta, FallGuard.HARMLESS);
    }

    static boolean dangerAhead(Location at, Vector delta, int limit) {
        double dist = Math.hypot(delta.getX(), delta.getZ());
        int samples = Math.max(1, (int)Math.ceil(dist * 3.0));
        int lastX = Integer.MIN_VALUE;
        int lastZ = Integer.MIN_VALUE;

        for (int i = 1; i <= samples; i++) {
            Location probe = at.clone().add(delta.getX() * i / samples, 0.0, delta.getZ() * i / samples);
            if (probe.getBlockX() != lastX || probe.getBlockZ() != lastZ) {
                lastX = probe.getBlockX();
                lastZ = probe.getBlockZ();
                if (!Landing.safeStep(probe) || !probe.getWorld().getWorldBorder().isInside(probe)) {
                    return true;
                }

                if (probe.getBlock().isPassable()) {
                    boolean support = false;
                    int y = 1;

                    while (true) {
                        if (y <= limit) {
                            if (probe.getBlockY() - y < probe.getWorld().getMinHeight()) {
                                return true;
                            }

                            Block floor = probe.clone().subtract(0.0, y, 0.0).getBlock();
                            if (Landing.danger(floor.getType())) {
                                return true;
                            }

                            if (floor.isPassable() && !Waterline.wet(floor.getType())) {
                                y++;
                                continue;
                            }

                            support = true;
                        }

                        if (!support) {
                            if (!Terrain.cornerSupport(probe)) {
                                return true;
                            }

                            lastX = Integer.MIN_VALUE;
                        }
                        break;
                    }
                }
            }
        }

        return false;
    }

    void safety(boolean roaming) {
        if (!this.fall.tick(this.pet, this.pet.owner(), roaming, this.landing != null)) {
            boolean diving = this.pet.diving.move(this.pet, roaming);
            if (this.app.cfg.current && this.w.isInWater() && !this.w.isInsideVehicle()) {
                this.resistFlow();
            }

            if (!roaming) {
                this.landing = null;
            } else {
                // Only while Diving moves the wolf by velocity. setRotation switches off the vanilla
                // turn toward the next path point for that tick, so on a path the wolf would keep
                // facing its own momentum. With Depth Strider it then swims straight on forever.
                if (this.w.isInWater() && diving) {
                    Diving.face(this.w);
                }

                if (this.landing != null) {
                    this.guide();
                } else {
                    if (!this.w.isOnGround()
                        && !this.w.isInWater()
                        && !this.w.isInLava()
                        && this.w.getFallDistance() > 0.6
                        && this.w.getFallDistance() < 1.6
                        && this.w.getPathfinder().hasPath()
                        && this.w.getNoDamageTicks() == 0) {
                        PathResult path = this.w.getPathfinder().getCurrentPath();
                        Location next = path == null ? null : PathNodes.next(this.pet, path);
                        Vector v = this.w.getVelocity();
                        if (next != null
                            && next.getWorld() == this.w.getWorld()
                            && Landing.platform(next)
                            && next.distanceSquared(this.w.getLocation()) < 9.0
                            && this.safePath(this.w.getLocation(), next)) {
                            Vector dir = next.toVector().subtract(this.w.getLocation().toVector()).setY(0);
                            double speed = Math.hypot(v.getX(), v.getZ());
                            if (speed > 0.05 && speed < 0.36 && dir.lengthSquared() > 0.16 && dir.dot(v) > 0.0) {
                                this.w.setVelocity(steerAir(v, dir.normalize().multiply(speed), 0.024));
                            }
                        }
                    }

                    this.ledgeHop();
                    if (!this.w.isInWater() && !this.w.isInLava() && !Shortcut.over(this.pet) && !this.pet.shoved.on(this.w, this.app.time)) {
                        if (this.w.getNoDamageTicks() > 0 && this.w.getFallDistance() < 1.6) {
                            Location here = this.w.getLocation();
                            Vector push = this.w.getVelocity();
                            double dx = push.getX();
                            double dz = push.getZ();
                            if (dx * dx + dz * dz > 9.0E-4
                                && !Footing.heat(here.getWorld(), here.getX(), here.getY(), here.getZ(), 0.34)
                                && !Footing.deep(here.getWorld(), here.getX(), here.getY(), here.getZ())
                                && !Footing.clear(here, here.clone().add(dx * 2.1, 0.0, dz * 2.1))) {
                                boolean safeX = Footing.clear(here, here.clone().add(dx * 2.1, 0.0, 0.0));
                                boolean safeZ = Footing.clear(here, here.clone().add(0.0, 0.0, dz * 2.1));
                                if (!safeX || safeZ && Math.abs(dz) > Math.abs(dx)) {
                                    push.setX(0);
                                }

                                if (!safeZ || safeX && Math.abs(dx) >= Math.abs(dz)) {
                                    push.setZ(0);
                                }

                                this.w.setVelocity(push);
                                this.w.getPathfinder().stopPathfinding();
                                return;
                            }
                        }

                        if (this.w.isOnGround()) {
                            Vector v = this.w.getVelocity();
                            double speed = Math.hypot(v.getX(), v.getZ());
                            if (!(speed < 0.025)) {
                                Location feet = this.w.getLocation();
                                if (!Footing.heat(feet.getWorld(), feet.getX(), feet.getY(), feet.getZ(), 0.34)) {
                                    Vector dir = v.clone().setY(0).normalize();
                                    Vector scan = dir.clone().multiply(Rules.brakeRange(speed));
                                    Vector nearScan = dir.clone().multiply(0.45);
                                    int drop = FallGuard.limit(this.pet);
                                    if (dangerAhead(feet, scan, drop) || !Footing.clear(feet, feet.clone().add(scan), drop)) {
                                        boolean immediate = dangerAhead(feet, nearScan, drop) || !Footing.clear(feet, feet.clone().add(nearScan), drop);
                                        if (!immediate && this.w.getPathfinder().hasPath()) {
                                            return;
                                        }

                                        if (Terrain.steerAroundEdge(this.w, v)) {
                                            return;
                                        }

                                        double scale = immediate ? 0.08 : Math.min(1.0, 0.13 / speed);
                                        this.w.setVelocity(v.setX(v.getX() * scale).setZ(v.getZ() * scale));
                                        if (immediate) {
                                            this.w.getPathfinder().stopPathfinding();
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private void resistFlow() {
        World world = this.w.getWorld();
        BoundingBox box = this.w.getBoundingBox();
        Vector flow = new Vector();
        // EntityFluidInteraction visits x/y/z, accumulating maximum depth.
        // Just a paw in shallow water contributes less at a stream seam.
        double depth = 0;
        for (int x = (int)Math.floor(box.getMinX() + .001); x < box.getMaxX() - .001; x++) {
            for (int y = (int)Math.floor(box.getMinY() + .001); y < box.getMaxY() - .001; y++) {
                for (int z = (int)Math.floor(box.getMinZ() + .001); z < box.getMaxZ() - .001; z++) {
                    if (!world.isChunkLoaded(x >> 4, z >> 4)) return;
                    FluidData data = world.getFluidData(x, y, z);
                    if (data.getFluidType() != Fluid.WATER) continue;
                    Location pos = new Location(world, x, y, z);
                    double submersion = y + data.computeHeight(pos) - box.getMinY();
                    if (submersion < .001) continue;
                    depth = Math.max(depth, submersion);
                    Vector impulse = data.computeFlowDirection(pos);
                    flow.add(depth < .4 ? impulse.multiply(depth) : impulse);
                }
            }
        }

        if (flow.lengthSquared() >= 1.0E-5) {
            this.w.setVelocity(counterCurrent(this.w.getVelocity(), flow));
        }
    }

    // Paper 26.4 normalizes the combined flow for non-player mobs and adds
    // .014 blocks/tick once. Remove 98% of that impulse only. Scaling the
    // wolf's velocity, even while idle, would also erase real knockback.
    static Vector counterCurrent(Vector velocity, Vector flow) {
        Vector result = velocity.clone();
        if (flow.lengthSquared() < 1.0E-5) return result;
        return result.subtract(flow.clone().normalize().multiply(.014 * .98));
    }
}
