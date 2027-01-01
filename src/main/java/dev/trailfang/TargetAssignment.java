package dev.trailfang;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.Guardian;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Warden;
import org.bukkit.entity.Wolf;
import org.bukkit.util.Vector;

/** Chooses which enemy each wolf of one owner fights, guards against or avoids this tick. */
final class TargetAssignment {
    /** Blocks from the owner at which wolves meet a mob that comes to hit them. */
    static final double MEET = 12.0;
    private final TrailFang app;
    private final Combat combat;

    TargetAssignment(TrailFang app, Combat combat) {
        this.app = app;
        this.combat = combat;
    }

    private static boolean backingAway(Player p, CombatContext state, Location now, List<Companion> pack) {
        if (p.isSprinting() && state.last != null && state.last.getWorld() == now.getWorld()) {
            double moved = now.distance(state.last);
            Vector look = now.getDirection().setY(0);
            boolean hasLook = look.lengthSquared() > 1.0E-6;
            if (hasLook) {
                look.normalize();
            }

            boolean rangedWeapon = CombatRules.holdingRanged(p);

            for (Companion c : pack) {
                LivingEntity t = c.wolf.getTarget();
                if (t != null && t.getWorld() == now.getWorld()) {
                    Location pos = t.getLocation();
                    Vector toEnemy = pos.toVector().subtract(now.toVector()).setY(0);
                    double dot = hasLook && toEnemy.lengthSquared() > 1.0E-6 ? look.dot(toEnemy.normalize()) : -1.0;
                    if (Rules.backingAway(true, moved, pos.distance(state.last), pos.distance(now), dot, rangedWeapon)) {
                        return OwnerIntent.retreat(true, p, state, now, pack);
                    }
                }
            }

            return false;
        }

        return false;
    }

    void assign(Player owner, List<Companion> pack, boolean changed) {
        CombatContext ctx = this.combat.context(owner);
        OwnerIntent.reengage(ctx, owner, pack);
        new Round(owner, pack, ctx, changed).run();
    }

    /** One owner's assignment for one tick. The fields are what the phases below hand to each other. */
    private final class Round {
        private final Player owner;
        private final List<Companion> pack;
        private final CombatContext ctx;
        private final long now = app.time;
        private final boolean quiet, flight;
        private final Location center;
        private final double range = app.cfg.chaseLimit;

        private final List<Companion> available = new ArrayList<>();
        /** Wolves that a mob is hunting right now. */
        private final Map<Companion, Urgency.Hunt> hunts = new LinkedHashMap<>();
        private Vector view;
        private boolean critical;

        private final List<Threat> targets = new ArrayList<>();
        /** Enemies that cannot reach the owner, worth attacking only when one bite kills them. */
        private final Set<UUID> finishOnly = new HashSet<>();
        private final Set<UUID> pursuedTrials = new HashSet<>();
        private final Set<UUID> highSpeed = new HashSet<>();
        private int closeHunters;
        private int fastHunters;
        private int ownerHunters;
        private boolean fuseThreat;
        private boolean nearbyBomb;
        private Companion patrol;
        private double patrolDistance = Double.POSITIVE_INFINITY;
        private boolean alert;

        private Coverage coverage;
        private Companion guard;
        private Triage.Aid relief;
        private boolean volley, exposedOwner;
        private boolean commanded;
        private boolean defendingPack;
        private boolean watch;
        private int[] load;
        private int[] sides;
        /** The wolf already on an enemy that only one may attack. */
        private Companion[] holders;
        private final Map<Companion, Threat> orders = new LinkedHashMap<>();
        private final Map<Companion, Threat> ownHunters = new HashMap<>();
        private final Map<UUID, List<Companion>> helpers = new HashMap<>();

        Round(Player owner, List<Companion> pack, CombatContext ctx, boolean changed) {
            this.owner = owner;
            this.pack = pack;
            this.ctx = ctx;
            this.quiet = ctx.localScan(this.now, changed, combat.urgency.tracked(owner.getUniqueId()));
            ctx.quietUntil = 0L;
            this.center = owner.getLocation();
            this.flight = WingLanding.waiting(owner, now);
        }

        void run() {
            if (this.ownerRetreating()) {
                this.leaveWithOwner();
                return;
            }

            this.collectAvailable();
            if (available.isEmpty()) {
                return;
            }

            this.collectThreats();
            if (targets.isEmpty() && !nearbyBomb && hunts.isEmpty()) {
                this.standDown();
                this.offerPatrol();
                return;
            }

            this.chooseGuard();
            this.pickTargets();
            this.offerBites();
            this.sendOrders();
            this.answerHunters();
            this.offerPatrol();
            if (app.cfg.meleeEntry) {
                for (Companion pet : available) pet.goal.checkContact(owner, now);
            }
        }

        private boolean ownerRetreating() {
            boolean pvpActive = pack.stream()
                .anyMatch(pet -> pet.wolf.getTarget() instanceof Player || !pet.grudge.foes.isEmpty() && pet.hasNearbyHostilePlayer(PursuitPolicy.range(true)));
            boolean scouting = !pvpActive && !owner.isSneaking() && !flight;
            if (scouting && owner.isOnGround() && !owner.isInWater() && !owner.isInsideVehicle()
                    && !owner.isFlying() && now - ctx.hurtAt > 6) {
                if (ctx.travel == null) ctx.travel = new TravelGuard();
                ctx.travel.observe(center, now);
            } else {
                ctx.travel = null;
            }
            watch = scouting
                && !owner.hasPotionEffect(org.bukkit.potion.PotionEffectType.NIGHT_VISION)
                && owner.getEyeLocation().getBlock().getLightLevel() <= 7;
            boolean scheduled = now % 5L == 0L;
            boolean fleeing = false;
            boolean stillRunning = false;
            if (pvpActive) {
                ctx.runUntil = 0L;
                ctx.retreatStreak = 0;
            } else if (scheduled) {
                boolean away = backingAway(owner, ctx, center, pack);
                if (away) {
                    ctx.retreatStreak = Math.min(10, ctx.retreatStreak + 1);
                } else {
                    ctx.retreatStreak = 0;
                }

                fleeing = Rules.genuineRetreat(ctx.retreatStreak, now - ctx.lastOrder < 60L);
                stillRunning = ctx.runUntil > now
                    && owner.isSprinting()
                    && ctx.last != null
                    && ctx.last.getWorld() == center.getWorld()
                    && OwnerIntent.horizontalSquared(ctx.last, center) > 0.36
                    && now - ctx.lastOrder >= 10L;
                if (stillRunning) {
                    Vector look = center.getDirection().setY(0);
                    Vector step = center.toVector().subtract(ctx.last.toVector()).setY(0);
                    if (look.lengthSquared() > 1.0E-6 && step.lengthSquared() > 1.0E-6 && look.normalize().dot(step.normalize()) < 0.25) {
                        stillRunning = false;
                    }
                }
            }

            if (scheduled || ctx.last == null) {
                ctx.last = center;
            }

            if (!pvpActive && (fleeing || stillRunning)) {
                ctx.runUntil = now + 36L;
                ctx.mark = null;
                ctx.shots.clear();
            }

            return !pvpActive && ctx.runUntil > now;
        }

        private void leaveWithOwner() {
            for (Companion c : pack) {
                if (OwnerIntent.canLeave(c)) {
                    c.runUntil = ctx.runUntil;
                    c.intercept = null;
                    OwnerIntent.flee(c, ctx.runUntil);
                    c.motion.stepHeight(true);
                }
            }
        }

        private void collectAvailable() {
            for (Companion pet : pack) {
                if (pet.sitHome == null) {
                    pet.guardDuty = false;
                    pet.kite = null;
                    if (pet.canFight() && !Cohesion.returning(pet, owner, pet.returning(owner))) {
                        Urgency.Hunt hunt = combat.urgency.hunt(pet.wolf);
                        Mob hunter = hunt.closest();
                        pet.memory.track(hunter == null ? null : hunter.getUniqueId(), now);
                        if (!pet.odds.leave(pet, hunt)
                            && !(hunter instanceof Creeper)
                            && !(hunter instanceof Warden)
                            && !(hunter instanceof EnderDragon)) {
                            if (hunter != null) {
                                hunts.put(pet, hunt);
                            }

                            available.add(pet);
                        } else {
                            pet.disengage();
                            pet.fetch = null;
                        }
                    } else if (pet.focus != null || pet.wolf.getTarget() != null) {
                        pet.disengage();
                    }
                }
            }

            for (Companion pet : available) {
                pet.solo = available.size() == 1;
            }
        }

        private double watchRadius() {
            return app.cfg.guardRadius + (watch ? 2.0 : 0.0);
        }

        private Set<LivingEntity> scanNearby() {
            double lookAhead = ctx.travel == null ? 0 : ctx.travel.extra();
            double radius = quiet && hunts.isEmpty() && !critical && ctx.shots.isEmpty() && now % 5L != 0L
                ? Math.min(range, Math.max(12.0, Math.max(app.cfg.assistRadius, watchRadius() + lookAhead)))
                : range;
            LinkedHashSet<LivingEntity> nearby = new LinkedHashSet<>(
                owner.getWorld().getNearbyLivingEntities(center, radius, radius, e -> e instanceof Mob || e instanceof Player)
            );
            // Only a live pursuit may extend beyond the ordinary scan. Reuse
            // the active target on quiet ticks without widening every scan.
            for (Companion c : available) {
                LivingEntity t = c.wolf.getTarget();
                if (t != null && t.getWorld() == owner.getWorld() && t.getUniqueId().equals(c.focus) && CombatRules.trial(t)) {
                    pursuedTrials.add(c.focus);
                    nearby.add(t);
                }
            }
            ShoreApproach.add(nearby, available, center);
            combat.urgency.addHunters(owner, nearby);

            for (Urgency.Hunt hunt : hunts.values()) {
                nearby.add(hunt.closest());
            }

            if (ctx.remoteMark(ctx.mark, now) && Bukkit.getEntity(ctx.mark) instanceof Mob m && m.getWorld() == owner.getWorld()) {
                nearby.add(m);
            }

            if (app.cfg.assistRadius > 0.0) {
                for (LivingEntity e : List.copyOf(nearby)) {
                    if (e instanceof Player p
                        && p != owner
                        && e.getLocation().distanceSquared(center) <= app.cfg.assistRadius * app.cfg.assistRadius) {
                        combat.urgency.addHunters(p, nearby);
                    }
                }
            }

            if (critical) {
                for (UUID id : ctx.shots.keySet()) {
                    if (Bukkit.getEntity(id) instanceof Mob m && m.getWorld() == owner.getWorld()) {
                        nearby.add(m);
                    }
                }
            }

            for (UUID id : ctx.attackers) {
                if (Bukkit.getEntity(id) instanceof Mob mob && mob.getTarget() == owner) {
                    nearby.add(mob);
                }
            }

            for (Entry<UUID, Long> entry : ctx.packAttackers.entrySet()) {
                if (entry.getValue() > now
                    && Bukkit.getEntity(entry.getKey()) instanceof Mob mob
                    && mob.isValid()
                    && !mob.isDead()
                    && mob.getWorld() == owner.getWorld()) {
                    nearby.add(mob);
                }
            }

            return nearby;
        }

        private void collectThreats() {
            view = center.getDirection().setY(0);
            if (view.lengthSquared() > 0.001) {
                view.normalize();
            }

            critical = Urgency.critical(owner, app.cfg.critical);
            for (LivingEntity entity : this.scanNearby()) {
                if (entity.isValid() && !entity.isDead() && !entity.isMarkedInvulnerable() && entity != owner && !entity.isAlliedTo(owner)) {
                    Location loc = entity.getLocation();
                    double d2 = loc.distanceSquared(center);
                    if (entity instanceof Player foe) {
                        this.considerPlayer(foe, loc, d2);
                    } else if (entity instanceof Creeper bomb) {
                        this.considerCreeper(bomb, d2);
                    } else if (CombatRules.validMob(entity)) {
                        this.considerMob((Mob)entity, loc, d2);
                    }
                }
            }

            ctx.overwhelmed = Defense.overwhelmed(ownerHunters, available.size());
            alert = ctx.alarm.active(now, critical, Defense.overwhelmed(closeHunters, available.size()) ? 3 : 0, fastHunters, fuseThreat);
        }

        private void considerPlayer(Player foe, Location loc, double d2) {
            UUID id = foe.getUniqueId();
            if (d2 <= PursuitPolicy.group(foe, available) * PursuitPolicy.group(foe, available)
                && available.stream().anyMatch(pet -> pet.grudge.foes.contains(id))) {
                boolean rangedFoe = PvpTactics.holdingRanged(foe) || app.hazards.recentlyShot(id, now);
                targets.add(new Threat(foe, loc, 110, 2, null, false, null, true, true, false, rangedFoe));
            }
        }

        private void considerCreeper(Creeper bomb, double d2) {
            if (CombatRules.protectedMob(bomb) || combat.rescue.skipRescue(owner.getUniqueId(), bomb, now)) return;
            if (d2 <= 16.0 && bomb.getFuseTicks() > 0) fuseThreat = true;
            if (CreeperRescue.guardable(bomb.getTarget() == owner, d2, range, combat.rescue.spent(bomb))) {
                nearbyBomb = true;
                return;
            }
            // A quiet creeper does not reserve the owner's guard or displace
            // another order. Hand it to one free wolf after the normal round.
            if (nearbyBomb || flight || !CreeperRescue.inPatrol(bomb, d2, app.cfg.guardRadius, range)) return;
            for (Companion pet : available) {
                if (hunts.containsKey(pet) || pet.restricted || pet.diving.active || pet.motion.airborne()
                        || pet.wolf.getHealth() < pet.maxHP()*.5 || pet.wolf.isInWater()
                        || !CreeperRescue.unwatched(pet, bomb) || !pet.wolf.hasLineOfSight(bomb)) continue;
                double cost = pet.wolf.getLocation().distanceSquared(bomb.getLocation());
                if (pet.intercept == bomb) cost -= 9;
                if (cost < patrolDistance) {
                    patrolDistance = cost;
                    patrol = pet;
                }
            }
        }

        private void offerPatrol() {
            if (nearbyBomb || patrol == null || patrol.focus != null || patrol.wolf.getTarget() != null
                    || patrol.escape != null || patrol.kite != null || patrol.called()) return;
            patrol.guardDuty = true;
            patrol.rest.spot = null;
        }

        private void considerMob(Mob mob, Location loc, double d2) {
            UUID id = mob.getUniqueId();
            LivingEntity aims = mob.getTarget();
            boolean marked = now < ctx.markUntil && id.equals(ctx.mark);
            if (mob instanceof Guardian guardian && guardian.hasLaser()) {
                combat.firedAt(mob, aims);
            }

            boolean shot = ctx.fired(id, now);
            boolean packHurt = ctx.hurtPack(id, now);
            boolean hit = aims == owner && ctx.attackers.contains(id) || packHurt;
            boolean aggro = aims == owner || hit || shot;
            boolean fast = aims == owner && combat.urgency.urgent(owner, mob);
            boolean emergency = Urgency.respond(aggro, critical, fast);
            boolean distant = ctx.remoteMark(id, now);
            boolean ranged = CombatRules.ranged(mob);
            boolean rangedThreat = ranged && (aggro || aims instanceof Wolf wolf && owner.getUniqueId().equals(wolf.getOwnerUniqueId()));
            boolean urgent = hit || emergency || distant || rangedThreat;
            boolean allyUrgent = !aggro && aims instanceof Player p && p != owner && (ranged || combat.urgency.urgent(p, mob));
            boolean trial = CombatRules.trial(mob);
            int limit = trial && pursuedTrials.contains(id) ? CombatRules.trialRange(app.cfg.chaseLimit) : app.cfg.chaseLimit;
            if (d2 <= limit * limit || urgent || allyUrgent) {
                // A rear threat already attacking the owner or pack is never
                // screened out. Orders, recent hits and shots keep their priority.
                boolean idle = aims == null && !aggro && !marked;
                double guardRadius = app.cfg.guardRadius;
                double maximum = watchRadius() + (ctx.travel == null ? 0 : ctx.travel.extra());
                boolean visible = !marked && !shot && !hit && (idle || aims == owner)
                    && (watch || ctx.travel != null && ctx.travel.extra() > 0) && d2 <= maximum * maximum
                    && !mob.isInvisible() && CombatRules.hostile(mob)
                    && (owner.hasLineOfSight(mob) || available.stream().anyMatch(c -> c.wolf.hasLineOfSight(mob)));
                double shift = visible && ctx.travel != null ? ctx.travel.adjust(app, owner, center, loc) : 0;
                double radius = TravelGuard.radius(watchRadius(), range, shift, idle);
                boolean early = visible && (watch || shift > 0) && d2 <= radius * radius;
                boolean inside = d2 <= guardRadius * guardRadius && (!idle || shift >= 0 || d2 <= radius * radius);
                // A trial spider is a combatant in daylight too. Do not wait
                // for the chamber mob to threaten this particular player.
                boolean check = !trial && (aims == owner || idle && (early || inside && CombatRules.hostile(mob)));
                ThreatCheck.Reach weapon = check ? ThreatCheck.weapon(mob) : null;
                boolean capable = !check || ctx.routes.canThreaten(app, mob, owner, ranged, now, weapon);
                // Seeing a mob on the route authorizes an earlier assignment.
                // Keep the normal closing path unless the fight itself is urgent.
                if (capable && aims == owner && (watch && early
                        || weapon != null && ThreatCheck.attackFrom(mob, owner, loc, false, weapon))) {
                    urgent = true;
                }

                if (!capable && !marked && !hit && !shot) {
                    finishOnly.add(id);
                }

                if (capable) {
                    if (fast) {
                        highSpeed.add(id);
                    }

                    if (aims == owner && d2 <= range * range) {
                        ownerHunters++;
                    }

                    if (aims == owner && d2 <= 16.0) {
                        closeHunters++;
                    }

                    if (fast && d2 <= 144.0) {
                        fastHunters++;
                    }
                }

                if (capable && aggro && (d2 <= 36.0 || emergency && (d2 <= 144.0 || hit || shot))) {
                    for (Companion pet : available) {
                        pet.protectUntil = now + 8L;
                    }
                }

                boolean member = aims instanceof Wolf other
                    && other.isTamed()
                    && !other.isDead()
                    && owner.getUniqueId().equals(other.getOwnerUniqueId());
                if (member) {
                    combat.urgency.track(mob, aims);
                }

                if (trial || marked || !(!aggro && aims instanceof Player ally) || ally == owner) {
                    boolean close = trial || early && capable || inside && (aggro || member || CombatRules.hostile(mob));
                    if ((marked || aggro || close || member)
                        && (
                            marked
                                || aggro
                                || member
                                || !mob.isInvisible()
                                    && (owner.hasLineOfSight(mob) || !available.stream().noneMatch(pet -> pet.wolf.hasLineOfSight(mob)))
                        )
                        && (!finishOnly.contains(id) || !available.stream().noneMatch(pet -> ThreatCheck.lethal(CombatRules.estimatedHit(pet), mob)))) {
                        Vector delta = loc.toVector().subtract(center.toVector()).setY(0);
                        boolean blind = aggro && delta.lengthSquared() > 1.0E-5 && view.dot(delta.normalize()) < 0.5;
                        int base = Tactics.base(critical && aggro, marked, shot, hit, member, fast, blind, close, aggro, false);
                        if (ranged) {
                            base = Math.max(base, rangedThreat ? 95 : 60);
                        }

                        if (idle && capable) base += (int)Math.round(4 * shift);
                        int tier = (!critical || !aggro) && !hit ? (marked ? 2 : 1) : 3;
                        boolean screen = !trial && capable && aims == owner && !marked && !shot && !hit && !urgent && !early && !blind;
                        Threat t = new Threat(
                            mob,
                            loc,
                            base,
                            tier,
                            member ? aims.getUniqueId() : null,
                            screen,
                            null,
                            urgent,
                            member || aims == owner,
                            blind,
                            ranged
                        );
                        targets.add(t);
                    }
                } else if (app.cfg.assistRadius > 0.0
                    && ally.getWorld() == owner.getWorld()
                    && ally.getLocation().distanceSquared(center) <= app.cfg.assistRadius * app.cfg.assistRadius) {
                    targets.add(new Threat(mob, loc, 25, 0, null, false, ally, allyUrgent, true, false, ranged));
                }
            }
        }

        private void standDown() {
            for (Companion pet : available) {
                if (pet.focus != null || pet.wolf.getTarget() != null) {
                    pet.disengage();
                }
            }

            ctx.quietUntil = now + 5L;
        }

        /** Keeps the nearest free wolf beside the owner while a creeper is close. */
        private void chooseGuard() {
            if (nearbyBomb) {
                double nearest = Double.POSITIVE_INFINITY;

                for (Companion pet : available) {
                    if (!hunts.containsKey(pet) && !pet.restricted && !pet.diving.active && !pet.motion.airborne()) {
                        double d = pet.wolf.getLocation().distanceSquared(center);
                        if (d < nearest) {
                            nearest = d;
                            guard = pet;
                        }
                    }
                }
            }

            for (Companion pet : available) {
                pet.guardDuty = pet == guard;
            }

            if (guard != null) {
                guard.escortUntil = now + 6L;
                guard.fetch = null;
                guard.rest.spot = null;
            }
        }

        private Companion holder(Threat t) {
            if (!CombatRules.fearsWolves(t.entity)) return null;
            Companion nearest = null;
            double best = Double.POSITIVE_INFINITY;
            for (Companion pet : available) {
                double d = pet.wolf.getLocation().distanceSquared(t.loc);
                if (d < best && pet != guard && t.entity.getUniqueId().equals(pet.focus) && pet.wolf.getTarget() == t.entity) {
                    nearest = pet;
                    best = d;
                }
            }
            return nearest;
        }

        /** On its way to hit the owner by hand. */
        private boolean charging(Threat t) {
            return t.ally == null && !t.ranged && t.entity instanceof Mob m && m.getTarget() == owner && !finishOnly.contains(m.getUniqueId());
        }

        /** How far from the owner a wolf goes to meet this enemy. */
        private double meeting(Threat t, double reach) {
            return charging(t) ? Math.max(reach, Math.min(MEET, reach + 4)) : reach;
        }

        private void pickTargets() {
            coverage = new Coverage(available.size());
            load = new int[targets.size()];
            sides = new int[targets.size()];
            holders = new Companion[targets.size()];

            for (int i = 0; i < sides.length; i++) {
                Threat threat = targets.get(i);
                sides[i] = bearing(center, threat.loc);
                holders[i] = this.holder(threat);
                if (threat.ally == null) {
                    coverage.observe(sides[i]);
                }
            }

            defendingPack = targets.stream().anyMatch(threat -> threat.ally == null);
            if (targets.isEmpty()) {
                return;
            }
            commanded = targets.stream().anyMatch(t -> t.entity instanceof Player
                || now < ctx.markUntil && t.entity.getUniqueId().equals(ctx.mark));
            volley = !commanded && !nearbyBomb && !alert && targets.size() > 1
                && targets.stream().filter(t -> t.ranged && t.ally == null).limit(2).count() == 2;
            if (!commanded && !nearbyBomb && pack.size() > 1) {
                exposedOwner = ownerHunters > 0 && targets.size() > 1 && Triage.ownerReserve(owner) < .62;
                // Some mobs land a hit while their navigation reports no path.
                int pressure = ownerHunters;
                if (now - ctx.hurtAt <= 24 && pressure == 0 && targets.stream().anyMatch(t ->
                        t.entity instanceof Mob m && m.getTarget() == owner && m.getUniqueId().equals(ctx.attacker))) {
                    pressure = 1;
                }
                boolean exposed = targets.stream().anyMatch(t -> t.entity instanceof Mob m
                    && m.getTarget() == owner && t.loc.distanceSquared(center) <= 4);
                relief = Triage.choose(owner, available, targets, hunts.keySet(), pressure,
                    critical || alert || fastHunters > 0 || exposed, now);
            }
            available.sort(Comparator.comparingInt(pet -> pet == guard ? -2
                : relief != null && relief.helper() == pet ? -1 : pet.focus != null ? 0 : 1));

            if (!commanded && !nearbyBomb && !flight && available.size() > 1 && targets.size() > 1 && ownerHunters > 0) {
                this.screenHunters();
            }
            for (Companion pet : available) {
                if (orders.containsKey(pet)) continue;
                Integer best = new Choice(pet).best();
                if (best != null) {
                    Threat selected = targets.get(best);
                    if (pet.wolf.getUniqueId().equals(selected.hunted)) {
                        ownHunters.put(pet, selected);
                        if (CombatRules.fearsWolves(selected.entity)) load[best]++;
                    } else {
                        this.send(pet, best);
                    }
                }
            }
        }

        private void send(Companion pet, int index) {
            load[index]++;
            coverage.send(sides[index]);
            orders.put(pet, targets.get(index));
        }

        /** A wolf busy with its own hunter can take the last unguarded side in the
         * ordinary pass even when it has no time to get back. Match the nearest
         * incoming melee threats first, with at most one responder per threat.
         * The normal pass still assigns helpers and wolves covering their own rear. */
        private void screenHunters() {
            List<Integer> incoming = new ArrayList<>();
            for (int i = 0; i < targets.size(); i++) {
                Threat t = targets.get(i);
                if (charging(t) && t.loc.distanceSquared(center) <= 64 && !CombatRules.fearsWolves(t.entity)) {
                    incoming.add(i);
                }
            }
            if (incoming.isEmpty()) return;
            incoming.sort(Comparator.comparingDouble(i -> targets.get(i).loc.distanceSquared(center)));
            List<Choice> guards = new ArrayList<>();
            for (Companion pet : available) {
                if (pet.restricted || pet.diving.active || relief != null && relief.helper() == pet
                        || Triage.reserve(pet) < .55) continue;
                guards.add(new Choice(pet));
            }
            for (int i : incoming) {
                if (guards.isEmpty()) break;
                Threat t = targets.get(i);
                if (!t.entity.hasLineOfSight(owner)) continue;
                // Estimate who can meet this mob on its approach to the owner.
                Location meet = t.loc.clone().multiply(.7).add(center.clone().multiply(.3));
                Choice responder = null;
                double best = Double.POSITIVE_INFINITY;
                for (Choice choice : guards) {
                    Companion pet = choice.pet;
                    double cost = Triage.interceptCost(choice.here.distance(meet), pet.nextAttack - now,
                        t.entity.getUniqueId().equals(pet.focus));
                    if (cost < best && choice.consider(i, t, false) && pet.wolf.hasLineOfSight(t.entity)) {
                        responder = choice;
                        best = cost;
                    }
                }
                if (responder != null) {
                    this.send(responder.pet, i);
                    guards.remove(responder);
                }
            }
        }

        /** Let a free escort and an attacker trade places without spending another coverage slot. */
        private void offerBites() {
            if (orders.isEmpty() || orders.size() == available.size() || available.size() < 2) return;
            for (Companion from : available) {
                Threat t = orders.get(from);
                if (t == null || !(t.entity instanceof Mob) || t.hunted != null || t.ally != null
                        || from == guard || hunts.containsKey(from) || now < from.nextAttack
                        || !Tactics.touches(from.wolf, t.entity) || CombatRules.waitHit(from, t.entity)) continue;
                BiteTurn turn = BiteTurn.offer(from, t.entity, owner);
                if (turn == null || !from.wolf.hasLineOfSight(t.entity)) continue;
                Companion best = null;
                double score = .40;
                for (Companion mate : available) {
                    if (mate == guard || orders.containsKey(mate) || hunts.containsKey(mate)
                            || mate.wolf.getTarget() != null || mate.focus != null) continue;
                    double dot = turn.angle(mate, now);
                    if (dot > score && combat.legal(mate, owner, t.entity, t.urgent)
                            && !mate.pursuit.avoid(mate, t.entity, mate.wolf.getLocation(), t.loc)) {
                        best = mate;
                        score = dot;
                    }
                }
                if (best != null) {
                    orders.remove(from);
                    orders.put(best, t);
                }
            }
        }

        private void sendOrders() {
            for (Companion pet : available) {
                Threat chosen = orders.get(pet);
                if (chosen == null) {
                    if (!ownHunters.containsKey(pet) || !pet.counter || pet.wolf.getTarget() != ownHunters.get(pet).entity) {
                        if (coverage.active() && !hunts.containsKey(pet) && !pet.restricted) {
                            pet.disengage();
                            pet.fetch = null;
                            pet.escortUntil = now + 8L;
                        } else if (pet.focus != null || pet.wolf.getTarget() != null) {
                            pet.disengage();
                        }
                    }
                } else {
                    boolean pressing = Alarm.priority(
                        alert,
                        chosen.entity instanceof Mob m && m.getTarget() == owner,
                        chosen.loc.distanceSquared(center),
                        highSpeed.contains(chosen.entity.getUniqueId()),
                        ctx.alarm.repeat(chosen.entity.getUniqueId(), now)
                    );
                    if (pressing) {
                        pet.protectUntil = now + 6L;
                    }

                    if (!ctx.overwhelmed
                        && !pressing
                        && chosen.screen
                        && Defense.shouldHold(false, true, false, chosen.loc.distanceSquared(center), meeting(chosen, pet.reach()))) {
                        pet.disengage();
                    } else if (attack(pet, chosen, false, pressing || finishOnly.contains(chosen.entity.getUniqueId())) && chosen.hunted != null) {
                        helpers.computeIfAbsent(chosen.entity.getUniqueId(), k -> new ArrayList<>()).add(pet);
                    }
                }
            }
        }

        /** Lets a hunted wolf counter its hunter, or move away while the pack covers it. */
        private void answerHunters() {
            for (Entry<Companion, Urgency.Hunt> entry : hunts.entrySet()) {
                Companion pet = entry.getKey();
                Mob hunter = entry.getValue().closest();
                if (pet.canFight() && hunter.getTarget() == pet.wolf) {
                    boolean cross = orders.containsKey(pet) && pet.focus != null && pet.wolf.getTarget() != null;
                    boolean covered = false;
                    Location enemy = hunter.getLocation();
                    if (!cross) {
                        for (Companion helper : helpers.getOrDefault(hunter.getUniqueId(), List.of())) {
                            if (helper.wolf.getTarget() == hunter
                                && helper.wolf.getLocation().distanceSquared(enemy) <= 25.0
                                && helper.wolf.hasLineOfSight(hunter)) {
                                covered = true;
                                break;
                            }
                        }
                    }

                    Threat self = ownHunters.get(pet);
                    double dist = pet.wolf.getLocation().distanceSquared(enemy);
                    boolean outmatched = pet.odds.leave(pet, entry.getValue());
                    Tactics.Response action = Tactics.response(
                        entry.getValue().count(),
                        outmatched,
                        cross,
                        covered,
                        CombatRules.ranged(hunter),
                        pet.solo,
                        pet.wolf.getHealth() >= pet.maxHP() * 0.5,
                        pet.memory.elapsed(now),
                        dist
                    );
                    boolean markedSelf = now < ctx.markUntil && hunter.getUniqueId().equals(ctx.mark);
                    if (self == null && CombatRules.fearsWolves(hunter) && this.answered(pet, hunter)) {
                        continue;
                    }
                    boolean criticalCounter = critical && !outmatched;
                    boolean markedCounter = markedSelf
                        && !covered
                        && pet.wolf.getHealth() >= pet.maxHP() * 0.5
                        && !outmatched
                        && (pet.solo || pet.memory.elapsed(now) >= 8L || dist <= 6.25);
                    if (action != Tactics.Response.COUNTER && !criticalCounter && !markedCounter
                        || self == null
                        || !combat.legal(pet, owner, hunter, self.urgent)
                        || !attack(pet, self, true)) {
                        if (pet.counter) {
                            pet.disengage();
                        }

                        pet.motion.evadeHunter(hunter, action == Tactics.Response.CROSS, covered);
                    }
                }
            }
        }

        private boolean answered(Companion pet, Mob hunter) {
            return available.stream().anyMatch(other -> other != pet && other.wolf.getTarget() == hunter);
        }

        /** Scores every threat for one wolf. */
        private final class Choice {
            private final Companion pet;
            private final UUID wolf;
            private final Location here;
            private final double hp;
            private final double reach;
            private final double homeSq;
            private final double power;
            private final Vector travel;
            private final boolean hunted, careful;
            private final Tactics.Picker<Integer> pick = new Tactics.Picker<>();

            Choice(Companion pet) {
                this.pet = pet;
                this.wolf = pet.wolf.getUniqueId();
                this.here = pet.wolf.getLocation();
                this.hp = pet.wolf.getHealth() / pet.maxHP();
                this.reach = pet.reach(this.hp);
                this.homeSq = this.here.distanceSquared(center);
                this.power = CombatRules.estimatedHit(pet);
                this.travel = pet.wolf.getVelocity();
                this.hunted = hunts.containsKey(pet);
                this.careful = Rations.careful(pet);
            }

            Integer best() {
                for (int i = 0; i < targets.size(); i++) {
                    this.consider(i, targets.get(i), true);
                }
                return pick.best;
            }

            private boolean consider(int i, Threat t, boolean score) {
                UUID id = t.entity.getUniqueId();
                boolean current = id.equals(pet.focus);
                boolean marked = now < ctx.markUntil && id.equals(ctx.mark);
                boolean worthLeaving = here.distanceSquared(center) < 100.0
                    || marked
                    || t.urgent
                    || t.engaged
                    || t.tier >= 2
                    || t.entity instanceof Player
                    || pursuedTrials.contains(id)
                    || ctx.remoteMark(id, now);
                // Hurt and short of food: only what threatens the owner or the pack, or what the owner ordered.
                boolean picksFight = careful && !marked && !t.engaged && !t.urgent && t.tier < 2 && !(t.entity instanceof Player);
                if (!worthLeaving || picksFight || pet.restricted && !current) {
                    return false;
                }
                if (finishOnly.contains(id) && !ThreatCheck.lethal(power, t.entity)) {
                    return false;
                }

                double ownerSq = t.loc.distanceSquared(center);
                boolean rapid = highSpeed.contains(id);
                boolean aimsAtOwner = t.entity instanceof Mob attacker && attacker.getTarget() == owner;
                boolean repeat = ctx.alarm.repeat(id, now);
                boolean priority = Alarm.priority(alert, aimsAtOwner || repeat, ownerSq, rapid, repeat);
                boolean defend = pet == guard && t.ally == null && Tactics.guardThreat(ownerSq, aimsAtOwner);
                if (!this.guardMayLeave(t, id, ownerSq, priority, defend) || !this.healthyEnough(t, ownerSq, rapid)) {
                    return false;
                }

                boolean self = wolf.equals(t.hunted);
                if (!this.open(i, t, ownerSq, self, priority, rapid) || !this.permitted(t, ownerSq)) {
                    return false;
                }

                if (score) this.score(i, t, id, ownerSq, current, self, priority, rapid, repeat, defend);
                return true;
            }

            private boolean guardMayLeave(Threat t, UUID id, double ownerSq, boolean priority, boolean defend) {
                if (pet != guard) {
                    return true;
                }
                boolean ownerSafe = !alert || closeHunters <= 0 && !fuseThreat || ownerSq <= 36.0 || priority || ctx.attackers.contains(id);
                return ownerSafe && (available.size() <= 1 || defend || t.tier == 3);
            }

            private boolean healthyEnough(Threat t, double ownerSq, boolean rapid) {
                return hp >= 0.5
                    || ownerSq <= Cohesion.engageLimit(144.0, pet, owner, t.entity)
                    || t.tier == 3
                    || t.ranged
                    || rapid;
            }

            /** Whether this threat still has room for another wolf. */
            private boolean open(int i, Threat t, double ownerSq, boolean self, boolean priority, boolean rapid) {
                // It runs from the first wolf and shoots at the second. One is enough, and the rest stay with the owner.
                if (CombatRules.fearsWolves(t.entity) && (load[i] > 0 || holders[i] != null && holders[i] != pet)) {
                    return false;
                }
                if (self && (!hunted || hunts.get(pet).closest() != t.entity)) {
                    return false;
                }
                // Do not send the owner's remaining cover after the helper when its
                // own opponent turns on it. If the helper could not go, keep the slot open.
                if (!self && relief != null && t.entity == relief.enemy() && load[i] > 0
                        && (ownerHunters > 0 || hunted)) return false;
                boolean room = self
                    || t.entity instanceof Player
                    || priority
                    || (rapid || charging(t)) && load[i] == 0
                    || !coverage.full(sides[i], t.tier == 3);
                return room && (ctx.overwhelmed || priority || !t.screen || ownerSq <= meeting(t, reach) * meeting(t, reach));
            }

            private boolean permitted(Threat t, double ownerSq) {
                if (flight && here.distanceSquared(t.loc) > WingLanding.LOCAL_THREAT_SQ) return false;
                if (t.entity instanceof Player) {
                    if (!combat.legal(pet, owner, t.entity)) {
                        return false;
                    }
                } else {
                    int limit = PursuitPolicy.allowed(app.cfg.chaseLimit, t.entity, pet);
                    if (careful && !(now < ctx.markUntil && t.entity.getUniqueId().equals(ctx.mark))) limit = Math.min(limit, Rations.LEASH);
                    if ((!t.urgent || CombatRules.trial(t.entity)) && Math.max(homeSq, ownerSq) > limit * limit
                        || pet.wolf.isAlliedTo(t.entity)
                        || pet.pursuit.avoid(pet, t.entity, here, t.loc)) return false;
                }
                return t.ally == null
                    || !hunted && !defendingPack && Defense.help(pet, owner, t.ally, (Mob)t.entity, combat.fired(t.ally, (Mob)t.entity));
            }

            // One of two threats may be about to pass the wolf. The owner’s
            // orders and protecting an injured wolf still take precedence.
            private boolean crossingFirst(Threat t, double ownerSq, double distance) {
                if (targets.size() < 2 || !pet.solo || !app.cfg.meleeEntry || app.cfg.hitboxMeshCombat
                        || commanded || flight || pet.restricted || nearbyBomb || volley || hp <= .5
                        || distance > 16 || ownerSq > 42.25 || !charging(t) || !(t.entity instanceof Mob close)) return false;
                if (SpearSpace.mounted(close) && SpearSpace.active(close)) {
                    var v = close.getVehicle().getVelocity();
                    double x = owner.getX()-close.getX(), z = owner.getZ()-close.getZ();
                    if (v.getX()*x + v.getZ()*z < .055*Math.hypot(x,z) || pet.nextAttack > now+4
                            || !pet.wolf.hasLineOfSight(close) || !close.hasLineOfSight(owner)) return false;
                    if (hunted) {
                        Mob hunter = hunts.get(pet).closest();
                        return distance <= 3.25*3.25 && hunts.get(pet).count() == 1
                            && !SpearSpace.armed(hunter) && !CombatRules.ranged(hunter)
                            && (pet.wolf.getTarget() == close || Tactics.touches(pet.wolf, close)
                                || pet.wolf.isOnGround() && !pet.shoved.on(pet.wolf, now)
                                    && !Tactics.touches(pet.wolf, hunter));
                    }
                    for (Threat other : targets)
                        if (other != t && charging(other) && other.loc.distanceSquared(center) > 2.75*2.75
                                && other.entity instanceof Mob slower && !SpearSpace.armed(slower)) return true;
                    return false;
                }
                if (hunted || ownerSq > 25 || SpearSpace.armed(close)) return false;
                for (Threat other : targets) {
                    if (other == t || !(other.entity instanceof Mob carrier) || !charging(other)
                            || carrier.hasActiveItem() || carrier.isInsideVehicle()
                            || other.loc.distanceSquared(center) < 8*8 || here.distanceSquared(other.loc) < 6*6
                            || !SpearSpace.armed(carrier)) continue;
                    if (pet.wolf.hasLineOfSight(carrier) && pet.wolf.hasLineOfSight(close)
                            && close.hasLineOfSight(owner)) return true;
                }
                return false;
            }

            private void score(
                int i, Threat t, UUID id, double ownerSq,
                boolean current, boolean self, boolean priority, boolean rapid, boolean repeat, boolean defend
            ) {
                double distance = here.distanceSquared(t.loc);
                boolean free = Tactics.freeHit(hunted, current, t.engaged, pet.memory.recent(id, now), distance);
                boolean avoidSelf = self && !t.ranged && !pet.solo;
                int score = Tactics.score(
                        PvpIntent.priority(t.base, pet, t.entity),
                        free,
                        t.entity.getHealth() + t.entity.getAbsorptionAmount() <= power,
                        avoidSelf,
                        load[i]
                    )
                    + Tactics.continuity(current, hunted, critical, t.urgent)
                    - (self ? 0 : coverage.penalty(sides[i]));
                int tier = Tactics.tier(t.tier, avoidSelf, load[i]);
                if (!self && crossingFirst(t,ownerSq,distance)) {
                    tier = Math.max(tier,4);
                    score += 55;
                }
                if (!self && defend) {
                    tier = Math.max(3, tier);
                    score += ownerSq <= 16.0 ? 140 : 60;
                } else if (rapid && load[i] == 0) {
                    tier = Math.max(2, tier);
                    score += 65;
                }

                if (!self && charging(t) && load[i] == 0) {
                    // One wolf for each before two for any. A bitten mob turns on the wolf, so the one still on its way
                    // to the owner matters more than finishing the last.
                    double left = Math.sqrt(ownerSq);
                    tier = Math.max(left <= MEET ? 3 : 2, tier);
                    score += 20 + (int)Math.round(4 * Math.max(0, MEET - left) - 3 * Math.min(MEET, Math.sqrt(distance)));
                }

                if (!self && t.ally == null) {
                    if (priority) {
                        tier = 4;
                    }

                    score += Alarm.bonus(priority, repeat, current, hunted, load[i], distance);
                }

                boolean emergencyPick = critical || priority || t.urgent || defend || t.tier >= 2;
                score += Tactics.opportunity(
                    hunted,
                    current,
                    !self && t.engaged,
                    emergencyPick,
                    distance,
                    travel.getX(),
                    travel.getZ(),
                    t.loc.getX() - here.getX(),
                    t.loc.getZ() - here.getZ()
                );
                score += Tactics.approachAlignment(
                    emergencyPick,
                    t.loc.getX() - here.getX(),
                    t.loc.getZ() - here.getZ(),
                    t.loc.getX() - center.getX(),
                    t.loc.getZ() - center.getZ()
                );
                // Do not chase one retreating archer while another has a clear shot at
                // the owner. Choose just one fit responder, still subject to the normal checks.
                if (volley && t.ranged && !self && load[i] == 0 && t.entity instanceof Mob archer
                        && archer.getTarget() == owner && !pet.restricted && Triage.reserve(pet) >= .55
                        && pet.wolf.hasLineOfSight(archer) && archer.hasLineOfSight(owner)) {
                    tier = 4;
                    score += 30;
                }
                // The wolf still has to reach the attacker. Recheck a close threat before
                // chasing the mob that last hurt a packmate after it has changed targets.
                if (exposedOwner && !self && load[i] == 0 && charging(t) && ownerSq <= 36
                        && !pet.restricted && Triage.reserve(pet) >= .55 && pet.wolf.hasLineOfSight(t.entity)
                        && t.entity.hasLineOfSight(owner)) {
                    tier = 5;
                    score = Triage.coverScore(ownerSq, distance, current);
                }
                if (relief != null && relief.helper() == pet && relief.enemy() == t.entity) {
                    tier = 5;
                } else if (self && !commanded && !critical && !alert && t.entity instanceof Mob hunter
                        && (Triage.protectSelf(pet, hunter, now) || !flight && !nearbyBomb && ownerHunters == 0
                        && relief == null && hunts.size() > 1 && MeleeEntry.counter(pet, hunts.get(pet), hunter, distance, now))) {
                    tier = 5;
                }
                pick.offer(i, tier, score, current, t.blind, distance, t.entity.getEntityId());
            }
        }
    }

    private static int bearing(Location center, Location target) {
        return Coverage.side(target.getX() - center.getX(), target.getZ() - center.getZ());
    }

    private boolean attack(Companion c, Threat t, boolean counter) {
        return this.attack(c, t, counter, false);
    }

    private boolean attack(Companion c, Threat t, boolean counter, boolean pressing) {
        c.counter = counter;
        c.urgent = t.urgent || pressing;
        c.assisting = t.ally == null ? null : t.ally.getUniqueId();
        c.fetch = null;
        c.focus = t.entity.getUniqueId();
        c.focusUntil = this.app.time + 12L;
        if (c.wolf.getTarget() != t.entity) {
            c.wolf.setTarget(t.entity);
            if (app.cfg.meleeEntry && t.entity instanceof Mob && c.wolf.getTarget() == t.entity) c.goal.newOrder(app.time);
        }

        if (c.wolf.getTarget() == t.entity) {
            return true;
        }

        c.disengage();
        return false;
    }

    record Threat(
        LivingEntity entity,
        Location loc,
        int base,
        int tier,
        UUID hunted,
        boolean screen,
        Player ally,
        boolean urgent,
        boolean engaged,
        boolean blind,
        boolean ranged
    ) {
    }
}
