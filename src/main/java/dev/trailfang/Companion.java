package dev.trailfang;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

final class Companion {
    final TrailFang app;
    final Wolf wolf;
    /** Set after an error. The wolf keeps its vanilla behaviour until it is loaded again. */
    boolean paused;
    final UUID ownerId;
    final TrackGoal goal;
    final PiglinGuard piglin;
    final SpearRun spearRun = new SpearRun();
    final SpearSpace.Shoulder shoulder = new SpearSpace.Shoulder();
    final SpearPause spearPause = new SpearPause();
    final PvpTrackGoal pvpGoal;
    final Motion motion;
    final WolfCare care;
    final Rest rest = new Rest();
    final PackVoices voices36 = new PackVoices();
    long crowdedUntil;
    long pushedAt = -1L;
    final Diving diving = new Diving();
    final WaterHop hop = new WaterHop();
    final Shoved shoved = new Shoved();
    StepAside aside;
    Fright fright;
    final Pantry bag;
    final Rules.Grudge grudge = new Rules.Grudge();
    ItemStack legacySword;
    boolean solo;
    boolean guardDuty;
    Mob riposte;
    long nextMeal;
    long nextAttack;
    /** Until when the feet of the opponent are in a puddle, so that shallow water counts as ground. */
    long wadeUntil = -1L;
    /** Until when a checked way may lead over an edge that costs a little health. */
    long dropsUntil = -1L;
    /** When it last took a fall that hurt, see {@link FallGuard#lastResort}. */
    long hurtfulFall = -FallGuard.PAUSE;
    long recallUntil;
    long nextPickup;
    long fetchUntil;
    Location escape;
    Location kite;
    final Tactics.Memory memory = new Tactics.Memory();
    final MeleeSafety melee = new MeleeSafety();
    final Cranny cranny = new Cranny();
    boolean restricted;
    boolean counter;
    long escortUntil;
    long calledUntil;
    long truceFrom, truceUntil; // Truce
    long battleUntil;
    long lastSeparation = -1L;
    final Call gaze = new Call();
    long dimensionCheck;
    Item fetch;
    /** The way that {@link Forage} found to it. */
    com.destroystokyo.paper.entity.Pathfinder.PathResult fetchWay;
    UUID focus;
    UUID danger;
    long nextGrowl;
    long nextWhine;
    long nextLowHpWhine;
    private long nextDistantWhine;
    UUID assisting;
    Creeper intercept;
    long runUntil;
    boolean urgent;
    long protectUntil;
    /** Since when, and when last, the search for a wide pad beside an owner with elytra found nothing. */
    private long padless = -1L, padlessAt;
    final Rejoin rejoin = new Rejoin();
    final Distress distress = new Distress();
    final Pressure pressure = new Pressure();
    final Odds odds = new Odds();
    final Reflex reflex = new Reflex();
    final Sidestep sidestep = new Sidestep();
    final Trek trek = new Trek();
    final CombatObservation observation = new CombatObservation();
    final Resolve resolve = new Resolve();
    final Pressure.Ride ride = new Pressure.Ride();
    /** A sitting guard notices a known enemy this close even behind a wall. */
    static final double SENTRY_DETECT_RADIUS = 12.0;
    /** And this far away if it sees the enemy. */
    static final double SENTRY_SIGHT_RADIUS = 24.0;
    /** And this far away if a neighbour is already after the enemy. */
    static final double SENTRY_ALERT_RADIUS = 32.0;
    Location sitHome;
    GuardPatrol.Leg patrol;
    long patrolAfter;
    long sitAlertUntil;
    long postRepairUntil;
    private long unsteadyUntil;
    boolean returningHome;
    Location pvpPost;
    long pvpPostUntil;
    long pvpUnreachableUntil;
    boolean pvpCover;
    boolean angryHostileNear;
    int pvpRecoverStage;
    int pvpFrontHoldTicks;
    long pvpRecoverUntil;
    long pvpOrbitLockUntil;
    long pvpKnockbackTick = -10L;
    long pvpWeaveFlipAt;
    double pvpOrbitSide = 1.0;
    double pvpWeaveDir = 1.0;
    double pvpWeaveMag = 1.25;
    final Map<UUID, Long> pvpTaps = new HashMap<>();
    boolean emergencyRescue;
    boolean refuging;
    final Refuge refuge = new Refuge();
    boolean transferring;
    private Location seatDestination;
    boolean alreadyRescuedFromFire;
    final RecallClock clock = new RecallClock();
    final Pursuit pursuit = new Pursuit();
    final FarRoute far = new FarRoute();
    long focusUntil;
    long dangerUntil;
    boolean retreating;
    boolean returningToOwner;
    boolean stealthSilent;
    private long hushedUntil;
    boolean checkArmor = true;
    Fire fireResponse;
    /** What a guard has left its post for by itself, see {@link Wild}. */
    Errand errand;
    /** Set while it hides from somebody, see {@link Exile}. */
    Exile.Row exile;

    boolean inCombat() {
        return this.focus != null
            || this.intercept != null
            || this.kite != null
            || this.escape != null
            || this.app.time < this.battleUntil
            || this.app.time < this.protectUntil;
    }

    boolean engagedAway() {
        return this.inCombat() && !this.retreating && !this.pressure.fleeing(this.app.time);
    }

    boolean called() {
        return this.app.time < this.calledUntil && !this.inCombat() && !this.retreating;
    }

    double reach() {
        return this.reach(this.wolf.getHealth() / this.maxHP());
    }

    double reach(double ratio) {
        return Defense.engage(this.guardDuty, ratio, this.app.cfg.engageDistance, this.app.cfg.guardAdjustment, this.app.cfg.guardRadius);
    }

    boolean ownerSneaking() {
        if (this.inCombat()) {
            return false;
        }

        Player p = this.owner();
        return p != null && p.isSneaking();
    }

    /** An owner who sneaks hushes the wolves around him. A guard far away would not give him away. */
    boolean muffled() {
        Player p = this.ownerSneaking() ? this.owner() : null;
        return p != null && p.getLocation().distanceSquared(this.wolf.getLocation()) <= Looks.HUSH_RANGE_SQ;
    }

    /** Silent for a moment, so that another wolf can be heard. Pain is still voiced, as it is while sneaking. */
    void hush(long until) {
        this.hushedUntil = Math.max(this.hushedUntil, until);
        this.mute();
    }

    /**
     * The game saves the silence with the wolf, and a chunk is saved before its wolves are released.
     * The mark is saved along with it, so that {@link WolfCare#attach} can lift a silence of ours later.
     */
    private void mute() {
        if (!this.stealthSilent && !this.wolf.isSilent()) {
            this.wolf.getPersistentDataContainer().set(WolfCare.HUSHED, PersistentDataType.BYTE, (byte) 1);
            this.wolf.setSilent(true);
            this.stealthSilent = true;
        }
    }

    /** Also for a wolf that is leaving the world: it may be saved once more. */
    void restoreStealthSilence() {
        if (this.stealthSilent) {
            this.wolf.setSilent(false);
            this.wolf.getPersistentDataContainer().remove(WolfCare.HUSHED);
            this.stealthSilent = false;
        }
    }

    /** Every tick, whatever else the wolf is doing, or a hush outlives its reason. */
    private void voice(long now) {
        if (now < this.hushedUntil || this.muffled()) this.mute();
        else this.restoreStealthSilence();
    }

    boolean hazardAt(Location loc) {
        return hazardAt(loc,.35);
    }

    /** Something other than standing heat is about to hurt here. */
    boolean blastAt(Location loc) {
        List<Hazards.Zone> zones = BlastRisk.route(this.app.hazards.scan(loc), this, loc);
        Vector body = Hazards.body(loc);
        return Hazards.threat(zones, body, true) != null || Hazards.explosiveThreat(zones, body) != null;
    }

    boolean hazardAt(Location loc,double margin) {
        if (loc != null && loc.getWorld() != null) {
            List<Hazards.Zone> zones = BlastRisk.route(this.app.hazards.scan(loc), this, loc);
            Vector body = Hazards.body(loc);
            if (Hazards.threat(zones, body) == null && Hazards.explosiveThreat(zones, body) == null) {
                return Footing.heat(loc.getWorld(), loc.getX(), loc.getY(), loc.getZ(), this.wolf.getWidth() * 0.5 + margin)
                    ? true
                    : Landing.danger(loc.getBlock().getType()) || Landing.danger(loc.clone().subtract(0.0, 1.0, 0.0).getBlock().getType());
            }

            return true;
        }

        return false;
    }

    void cueGrowl(long now) {
        if (now >= this.nextGrowl && !this.wolf.isSilent() && this.wolf.isValid() && !this.wolf.isDead() && !this.muffled()) {
            this.nextGrowl = now + 70L;
            this.wolf.getWorld().playSound(this.wolf.getLocation(), Voices.growl(this.wolf), SoundCategory.NEUTRAL, 0.75F, this.wolf.getSoundPitch());
        }
    }

    void cueWhine(long now) {
        this.cueWhine(now, this.wolf.getHealth() / this.maxHP());
    }

    // Damage events run before the reported health has fallen.
    void cueWhine(long now, double remaining) {
        if (now >= this.nextWhine && !this.wolf.isSilent() && this.wolf.isValid() && !this.wolf.isDead() && !this.muffled()) {
            this.nextWhine = now + 100L;
            if (remaining <= this.app.cfg.lowHealthWhineRatio) {
                OwnerCall.local(this, this.wolf.getLocation(), Voices.whine(this.wolf), .7F, this.wolf.getSoundPitch());
            } else {
                this.wolf.getWorld().playSound(this.wolf.getLocation(), Voices.whine(this.wolf), SoundCategory.NEUTRAL, 0.7F, this.wolf.getSoundPitch());
            }
        }
    }

    void clearTactics() {
        this.rest.reset();
        this.aside = null;
        this.diving.reset();
        this.hop.reset();
        this.memory.clear();
        this.melee.clear();
        this.kite = null;
        this.guardDuty = false;
        this.escortUntil = this.calledUntil = 0L;
        this.counter = this.restricted = this.solo = false;
    }

    Companion(TrailFang app, Wolf w) {
        this.app = app;
        this.wolf = w;
        this.ownerId = Objects.requireNonNull(w.getOwnerUniqueId());
        PersistentDataContainer pdc = w.getPersistentDataContainer();
        byte[] raw = pdc.get(app.swordKey, PersistentDataType.BYTE_ARRAY);
        if (raw != null) {
            this.legacySword = ItemStack.deserializeBytes(raw);
        }

        this.care = new WolfCare(this);
        this.grudge.loadHostile(pdc.get(app.grudgeKey, PersistentDataType.STRING), app.time);
        this.grudge.loadWary(pdc.get(app.waryKey, PersistentDataType.STRING), app.time);
        Location loadedHome = decodeHome(pdc.get(app.sitHomeKey, PersistentDataType.STRING));
        if (loadedHome != null && loadedHome.getWorld() == w.getWorld() && !w.isSitting()) {
            this.sitHome = loadedHome;
        } else if (pdc.has(app.sitHomeKey, PersistentDataType.STRING)) {
            pdc.remove(app.sitHomeKey);
        }

        this.bag = new Pantry(this);
        this.motion = new Motion(this);
        this.goal = new TrackGoal(this);
        this.piglin = new PiglinGuard(this);
        this.pvpGoal = new PvpTrackGoal(this);
        this.rest.next = app.time + Math.floorMod(w.getEntityId(), 9);
        this.nextPickup = app.time + Math.floorMod(w.getEntityId(), 20);
        PackRelations.reconcile(this);
    }

    void returnLegacy(PlayerInventory inv, int slot) {
        if (this.legacySword != null && slot >= 0) {
            ItemStack existing = inv.getItem(slot);
            if (existing == null || existing.isEmpty()) {
                inv.setItem(slot, this.legacySword.clone());
                PersistentDataContainer data = this.wolf.getPersistentDataContainer();
                data.remove(this.app.swordKey);
                data.remove(this.app.lockKey);
                this.legacySword = null;
            }
        }
    }

    void saveGrudge() {
        PackRelations.stamp(this);
        if (this.wolf.isValid()) {
            PersistentDataContainer pdc = this.wolf.getPersistentDataContainer();
            if (this.grudge.foes.isEmpty()) {
                pdc.remove(this.app.grudgeKey);
            } else {
                pdc.set(this.app.grudgeKey, PersistentDataType.STRING, this.grudge.encodeHostile(this.app.time));
            }

            if (this.grudge.wary.isEmpty()) {
                pdc.remove(this.app.waryKey);
            } else {
                pdc.set(this.app.waryKey, PersistentDataType.STRING, this.grudge.encodeWary(this.app.time));
            }
        }
    }

    void hit(UUID attacker, double damage) {
        if (TrustList.trusted(this.app, this.ownerId, attacker) || Exile.hides(this, attacker)) {
            return;
        }
        if (this.grudge.hit(attacker, this.app.time, damage)) {
            this.saveGrudge();
        }
    }

    static String encodeHome(Location loc) {
        return loc != null && loc.getWorld() != null
            ? String.format(Locale.ROOT, "%s:%.3f:%.3f:%.3f", loc.getWorld().getUID(), loc.getX(), loc.getY(), loc.getZ())
            : null;
    }

    static Location decodeHome(String raw) {
        if (raw != null && !raw.isEmpty()) {
            String[] parts = raw.split(":");
            if (parts.length != 4) {
                return null;
            }

            try {
                World world = Bukkit.getWorld(UUID.fromString(parts[0]));
                if (world == null) {
                    return null;
                }

                double x = Double.parseDouble(parts[1]);
                double y = Double.parseDouble(parts[2]);
                double z = Double.parseDouble(parts[3]);
                return Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z) ? new Location(world, x, y, z) : null;
            } catch (IllegalArgumentException ex) {
                return null;
            }
        } else {
            return null;
        }
    }

    void saveSitHome() {
        if (this.wolf.isValid()) {
            PersistentDataContainer pdc = this.wolf.getPersistentDataContainer();
            String encoded = encodeHome(this.sitHome);
            if (encoded == null) {
                pdc.remove(this.app.sitHomeKey);
            } else {
                pdc.set(this.app.sitHomeKey, PersistentDataType.STRING, encoded);
            }
        }
    }

    void setSitHome(Location loc) {
        this.postRepairUntil = 0;
        this.sitHome = loc == null ? null : loc.clone();
        this.saveSitHome();
    }

    void clearSitHome() {
        boolean had = this.sitHome != null;
        this.postRepairUntil = 0;
        this.sitHome = null;
        this.sitAlertUntil = 0L;
        if (had) {
            this.saveSitHome();
        }
    }

    void makeHostile(UUID attacker) {
        if (TrustList.trusted(this.app, this.ownerId, attacker) || Exile.hides(this, attacker)) {
            return;
        }
        Truce.provoked(this);
        if (this.grudge.makeHostile(attacker, this.app.time)) {
            this.saveGrudge();
        }
    }

    boolean seekingOwnerForCare(Player owner) {
        if (this.app.cfg == null || !this.app.cfg.initialized || !this.app.cfg.lowHealthSeekOwner) {
            return false;
        }
        if (owner == null
            || !this.free()
            || this.sitHome != null
            || this.ownerSneaking()
            || this.escape != null
            || this.kite != null
            || this.intercept != null
            || (this.motion != null && this.motion.airborne())
            || (this.diving != null && this.diving.active)
            || (this.rest != null && this.rest.deepOwner)
            || this.wolf.getTarget() != null
            || this.focus != null) {
            return false;
        }
        double ratio = this.wolf.getHealth() / this.maxHP();
        return ratio <= this.app.cfg.lowHealthWhineRatio && (!this.bag.hasFood() || this.retreating) || Rations.offered(this, owner);
    }

    int appease(UUID player, double heal) {
        boolean hostile = this.grudge.foes.contains(player);
        int res = this.grudge.appease(player, this.app.time, heal);
        if (hostile && res == 2) {
            PackRelations.relented(this, player);
        } else if (res > 0) {
            this.saveGrudge();
        }

        return res;
    }

    int suspect(UUID attackerId, double damage) {
        return Pack.suspect(this, attackerId, damage);
    }

    void wakeFromSit(long now) {
        this.leavePost(now);
        this.cueGrowl(now);
    }

    /** Gets up for a moment and remembers where to sit down again. */
    void leavePost(long now) {
        if (this.sitHome == null) {
            // The floor can disappear several ticks before a seated guard wakes.
            // Keep the last grounded position instead of recording a point in midair.
            Location seat = this.wolf.isSitting() && !this.wolf.isOnGround()
                ? Pack.state(this).seat.kept(this) : null;
            this.setSitHome(seat == null ? this.wolf.getLocation() : seat);
        }

        this.sitAlertUntil = Math.max(this.sitAlertUntil, now + 100L);
        if (this.wolf.isSitting()) {
            this.wolf.setSitting(false);
            AiTimer.later(this.app, () -> {
                if (this.wolf.isValid()) {
                    this.app.roster.note(this.wolf);
                }
            });
        }
    }

    /**
     * Water lifts a sitting wolf to its feet and fire chases it off, without a word from anyone. It is still
     * on duty: it keeps its place, fights from there and sits down again when the floor is dry.
     */
    void floated() {
        Location seat = Pack.state(this).seat.kept(this);
        this.setSitHome(seat == null ? this.wolf.getLocation() : seat);
        this.sitAlertUntil = Math.max(this.sitAlertUntil, this.app.time + 20L);
        // The game would seat it again wherever it stands, and that looks like a new order from the owner.
        AiTimer.later(this.app, () -> {
            if (this.wolf.isValid() && this.sitHome != null && !this.wolf.isSitting()) {
                this.app.syncingPack = true;
                try {
                    this.wolf.setSitting(false);
                } finally {
                    this.app.syncingPack = false;
                }
            }
        });
    }

    /**
     * A seated wolf that gets hurt keeps its order and returns to its place. Knockback would carry a wolf
     * that sat down right away off its place, so it waits a second after a hit.
     */
    void hurtOnDuty(long now) {
        this.unsteadyUntil = now + 20L;
        if (this.wolf.isSitting()) {
            this.leavePost(now);
        }
    }

    void reSitAtHome() {
        if (this.app.time < this.unsteadyUntil) {
            return;
        }

        Location post = this.sitHome;
        boolean afterSwim = post != null && this.rest != null && this.rest.exit.landedNearPost(this.app.time)
                && post.getWorld() == this.wolf.getWorld() && this.wolf.getLocation().distanceSquared(post) <= .7225;
        this.clearSitHome();
        this.wolf.getPathfinder().stopPathfinding();
        this.sitIdle();
        if (!this.wolf.isSitting() && this.wolf.isValid() && !this.wolf.isDead()) {
            this.returningHome = true;

            try {
                this.wolf.setSitting(true);
            } finally {
                this.returningHome = false;
            }

            // Getting up and sitting down in one tick is refused, and another plugin may refuse too.
            // A guard left standing without a post would never look at an enemy again.
            if (!this.wolf.isSitting() && this.sitHome == null) {
                this.setSitHome(post);
                return;
            }

            if (afterSwim && this.wolf.isSitting()) Pack.state(this).seat.returned(post, this.app.time);
            AiTimer.later(this.app, () -> {
                if (this.wolf.isValid()) {
                    this.app.roster.note(this.wolf);
                }
            });
        }
    }

    static boolean recordTapWindow(Map<UUID, Long> taps, UUID attacker, long now) {
        if (attacker == null) {
            return false;
        }

        taps.values().removeIf(exp -> exp <= now);
        Long prev = taps.get(attacker);
        if (prev != null && prev > now) {
            taps.remove(attacker);
            return true;
        }

        taps.put(attacker, now + 240L);
        return false;
    }

    boolean recordPvpTap(UUID attacker, long now) {
        return recordTapWindow(this.pvpTaps, attacker, now);
    }

    boolean hasNearbyHostilePlayer(double radius) {
        if (!this.grudge.foes.isEmpty() && CombatRules.pvpAllowed(this.wolf.getWorld())) {
            double r2 = radius * radius;
            Location wl = this.wolf.getLocation();

            for (UUID id : this.grudge.foes) {
                Player foe = Bukkit.getPlayer(id);
                if (foe != null
                    && foe.isOnline()
                    && !foe.isDead()
                    && foe.getWorld() == this.wolf.getWorld()
                    && foe.getGameMode() != GameMode.CREATIVE
                    && foe.getGameMode() != GameMode.SPECTATOR
                    && !this.ownerId.equals(id)
                    && foe.getLocation().distanceSquared(wl) <= r2) {
                    return true;
                }
            }

            return false;
        }

        return false;
    }

    void syncAngryTexture(long now) {
        if (this.wolf.isValid() && !this.wolf.isDead()) {
            boolean activeFight = this.focus != null && this.wolf.getTarget() != null;
            if (this.grudge.foes.isEmpty()) {
                this.angryHostileNear = false;
            } else if (activeFight && this.wolf.getTarget() instanceof Player) {
                this.angryHostileNear = true;
            } else if ((now + this.wolf.getEntityId()) % 5L == 0L) {
                this.angryHostileNear = this.hasNearbyHostilePlayer(24.0);
            }

            boolean showAngry = activeFight || this.angryHostileNear;
            if (showAngry) {
                if (!this.wolf.isAngry() || (now + this.wolf.getEntityId()) % 40L == 0L) {
                    LivingEntity currentTarget = this.wolf.getTarget();
                    this.wolf.setAngry(true);
                    if (currentTarget != null && this.wolf.getTarget() != currentTarget) {
                        this.wolf.setTarget(currentTarget);
                    }
                }
            } else if (this.wolf.getTarget() == null && this.focus == null && this.wolf.isAngry()) {
                this.wolf.setAngry(false);
            }
        }
    }

    void sitIdle() {
        this.motion.sprint(false);
        this.clearTactics();
        this.pressure.clear();
        this.pursuit.reset();
        this.rejoin.reset();
        this.protectUntil = 0L;
        this.pvpUnreachableUntil = 0L;
        this.pvpFrontHoldTicks = 0;
        this.intercept = null;
        this.runUntil = 0L;
        this.danger = null;
        this.escape = null;
        this.fetch = null;
        this.disengage();
    }

    void sit() {
        PackRelations.seated(this);
    }

    boolean ownedBy(Player p) {
        return this.wolf.isTamed() && this.ownerId.equals(p.getUniqueId()) && this.ownerId.equals(this.wolf.getOwnerUniqueId());
    }

    Player owner() {
        Player p = Bukkit.getPlayer(this.ownerId);
        return p != null && p.isOnline() && !p.isDead() && p.getGameMode() != GameMode.SPECTATOR && p.getWorld() == this.wolf.getWorld() && this.ownedBy(p)
            ? p
            : null;
    }

    double maxHP() {
        AttributeInstance stat = this.wolf.getAttribute(Attribute.MAX_HEALTH);
        return stat == null ? 40.0 : Math.max(1.0, stat.getValue());
    }

    boolean free() {
        return this.wolf.isValid()
            && !this.wolf.isDead()
            && this.wolf.hasAI()
            && this.wolf.isAware()
            && !this.wolf.isSitting()
            && !this.wolf.isLeashed()
            && !this.wolf.isInsideVehicle()
            && this.wolf.getPassengers().isEmpty();
    }

    boolean wades() { return this.app.time < this.wadeUntil; }

    boolean canFight() {
        if (this.cranny.striking) return this.wolf.isAdult() && this.free() && !Truce.active(this);
        boolean lastStand = this.sitHome != null && !this.bag.hasFood();
        return !this.retreating
            && (lastStand || !this.pressure.fleeing(this.app.time))
            && this.escape == null
            && this.intercept == null
            && this.app.time >= this.recallUntil
            && !Truce.active(this)
            && this.wolf.isAdult()
            && this.free();
    }

    void disengage() {
        this.kite = null;
        this.pvpPost = null;
        this.pvpPostUntil = 0L;
        this.pvpCover = false;
        this.pvpRecoverStage = 0;
        this.pvpRecoverUntil = 0L;
        this.pvpFrontHoldTicks = 0;
        this.counter = false;
        this.focus = null;
        this.urgent = false;
        this.assisting = null;
        this.focusUntil = 0L;
        if (this.wolf.getTarget() != null) {
            this.wolf.setTarget(null);
        }
    }

    void updateChaoticWeave(long now, long shotAge) {
        boolean vanillaDodge = this.app.cfg != null && this.app.cfg.initialized
            && this.app.cfg.arrowDodgeMode == Settings.ArrowDodgeMode.VANILLA;
        boolean freshShot = !vanillaDodge && shotAge >= 0L && shotAge <= 2L && now > this.pvpWeaveFlipAt - 6L;
        if (now >= this.pvpWeaveFlipAt || freshShot) {
            ThreadLocalRandom rng = ThreadLocalRandom.current();
            if (freshShot || rng.nextDouble() < (vanillaDodge ? 0.65 : 0.86)) {
                this.pvpWeaveDir = -this.pvpWeaveDir;
            }

            this.pvpWeaveMag = vanillaDodge ? 0.85 + rng.nextDouble() * 0.45 : 1.05 + rng.nextDouble() * 0.65;
            this.pvpWeaveFlipAt = now + (vanillaDodge ? rng.nextInt(14, 25) : rng.nextInt(8, 17));
        }
    }

    void forceWeaveFlip(long now) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        this.pvpWeaveDir = -this.pvpWeaveDir;
        this.pvpWeaveMag = 1.05 + rng.nextDouble() * 0.65;
        this.pvpWeaveFlipAt = now + rng.nextInt(8, 17);
    }

    void onPvpKnockback(long now) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        if (now - this.pvpKnockbackTick >= 4L) {
            this.pvpOrbitSide = -this.pvpOrbitSide;
            this.pvpWeaveDir = -this.pvpWeaveDir;
            this.pvpKnockbackTick = now;
        }

        this.pvpOrbitLockUntil = now + 24L;
        this.pvpWeaveFlipAt = 0L;
        this.pvpRecoverStage = 1;
        this.pvpRecoverUntil = now + rng.nextInt(11, 17);
        this.wolf.getPathfinder().stopPathfinding();
    }

    void withdraw(long until) {
        OwnerIntent.independent(this, until);
        this.recallUntil = Math.max(this.recallUntil, until);
        this.fetch = null;
        this.disengage();
    }

    void tick() {
        this.voice(this.app.time);
        Station.checkStroll(this);
        this.motion.water();
        // Treatment can begin between two target scans. End an existing chase on the next tick.
        if (CombatRules.curing(this.wolf.getTarget())) this.disengage();
        this.motion.stride();
        this.resolve.tick(this, this.app.time);
        Pack.tick(this);
        this.reflex.tick(this, this.app.time);
        WorkSpace.clear(this);
        if (!PvpManeuvers.observeFire(this)) {
            long now = this.app.time;
            if (this.wolf.getFireTicks() <= 0 || this.wolf.isInLava()) {
                this.alreadyRescuedFromFire = false;
            }

            if (this.sitHome == null && now >= this.dimensionCheck && this.free()) {
                Player online = Bukkit.getPlayer(this.ownerId);
                if (online != null && online.getWorld() != this.wolf.getWorld() && !WingLanding.waiting(online, now)) {
                    this.dimensionCheck = now + 5L;
                    if (this.recall(online)) {
                        return;
                    }
                }
            }

            if (!this.wolf.isTicking()) {
                Player p = this.owner();
                if (this.sitHome != null
                    || p == null
                    || !this.free()
                    || this.motion.fall.active()
                    || WingLanding.waiting(p, now)
                    || this.app.burrows.waiting(this, p)
                    || this.rest.deepOwner
                    || p.isUnderWater() && !Diving.unlimited(this.wolf) && Diving.deep(p.getEyeLocation())
                    || this.wolf.getLocation().distanceSquared(p.getLocation()) < 25.0) {
                    this.clock.clear();
                } else if (this.distress.blocked(this, p, now)) {
                    if (this.recall(p, false, false, true)) this.app.combat.request(this.ownerId);
                } else if (this.app.cfg.adaptive && WingLanding.worn(p)) {
                    if (this.clock.due(now, RecallClock.Cause.WINGS, 0L)) this.rejoin(p);
                } else if (this.clock.due(now, RecallClock.Cause.FOLLOW, 0L)) {
                    this.recall(p);
                }
            } else {
                if (this.focus != null || this.intercept != null || this.kite != null || this.escape != null) {
                    this.battleUntil = now + 40L;
                    this.calledUntil = 0L;
                }

                if (this.ride.pending()) {
                    Entity vehicle = this.wolf.getVehicle();
                    if (this.ride.consume(vehicle == null ? null : vehicle.getUniqueId()) && this.wolf.leaveVehicle()) {
                        this.app.roster.note(this.wolf);
                        this.app.combat.request(this.ownerId);
                    }
                }

                // Told to get up, or hurt: a standing wolf does not stay aboard.
                if (CombatRules.carrier(this.wolf.getVehicle()) && !PlatformBridge.orderedToSit(this.wolf) && this.wolf.leaveVehicle()) {
                    this.wolf.setSitting(false);
                    this.app.roster.note(this.wolf);
                }

                this.care.tick(now);
                this.voices36.tick(this, now);
                this.syncAngryTexture(now);
                if (this.wolf.isSitting()) {
                    this.sitIdle();
                    if ((now + this.wolf.getEntityId()) % 2L == 0L
                        && !this.wolf.isLeashed()
                        && !this.wolf.isInsideVehicle()
                        && this.wolf.hasAI()
                        && this.wolf.isAware()
                        && (this.wolf.isInLava() || this.wolf.getFireTicks() > 0 || this.wolf.isInPowderedSnow()
                            || this.hazardAt(this.wolf.getLocation()) && !Pack.state(this).seat.dares(this, this.wolf.getLocation()))) {
                        this.wakeFromSit(now);
                    }

                    if (this.wolf.isSitting()
                        && (now + this.wolf.getEntityId()) % 5L == 0L
                        && !this.grudge.foes.isEmpty()
                        && !this.wolf.isLeashed()
                        && !this.wolf.isInsideVehicle()
                        && this.wolf.hasAI()
                        && this.wolf.isAware()
                        && CombatRules.pvpAllowed(this.wolf.getWorld())) {
                        Player foe = this.sentryThreat();
                        if (foe != null) {
                            this.wakeFromSit(now);
                            this.focus = foe.getUniqueId();
                            this.focusUntil = now + 12L;
                            this.wolf.setTarget(foe);
                        }
                    }
                }

                Player p = this.owner();
                if (this.legacySword != null && p != null && (now + this.wolf.getEntityId()) % 20L == 0L) {
                    this.returnLegacy(p.getInventory(), p.getInventory().firstEmpty());
                }

                if (this.checkArmor && (p != null || (now + this.wolf.getEntityId()) % 20L == 0L)) {
                    this.app.armor.checkEquipped(this, p);
                }

                if ((p != null || this.sitHome != null || this.app.cfg.wild && this.wolf.isSitting() || this.app.dummies.isDummy(this.ownerId)) && (now + this.wolf.getEntityId()) % 4L == 0L) {
                    this.bag.eat(now);
                }

                double hp = this.wolf.getHealth() / this.maxHP();
                boolean wasRetreating = this.retreating;
                if (this.sitHome != null) {
                    this.restricted = false;
                    this.retreating = Vitals.retreat(Rules.sentryRetreat(this.retreating, hp, this.app.cfg.retreat, this.bag.hasFood()), this);
                } else {
                    this.restricted = hp <= this.app.cfg.retreat && !this.retreating && p != null && this.app.combat.safeToContinue(this, p, hp);
                    this.retreating = Vitals.retreat(!this.restricted && Rules.retreat(this.retreating, hp, this.app.cfg.retreat), this);
                }

                if (!wasRetreating && this.retreating && this.free()) {
                    this.cueWhine(now);
                }

                if (p != null
                    && this.seekingOwnerForCare(p)
                    && now >= this.nextLowHpWhine) {
                    boolean near = this.wolf.getLocation().distanceSquared(p.getLocation()) <= 30.25;
                    if (near) {
                        if (!this.wolf.isInWater()) this.wolf.lookAt(p.getEyeLocation(), 40.0F, 30.0F);
                        this.cueWhine(now);
                        this.nextLowHpWhine = now + this.app.cfg.lowHealthWhineIntervalTicks + Math.floorMod(this.wolf.getEntityId(), 25);
                    } else if (now >= this.nextDistantWhine) {
                        this.nextDistantWhine = OwnerCall.plea(this, p, now)
                            ? now + this.app.cfg.lowHealthWhineIntervalTicks + Math.floorMod(this.wolf.getEntityId(), 25)
                            : Math.max(now + 10, this.nextWhine);
                    }
                }

                if ((now + this.wolf.getEntityId()) % 20L == 0L && (!this.grudge.foes.isEmpty() || !this.grudge.wary.isEmpty())) {
                    Set<UUID> tense = new HashSet<>();
                    if (this.focus != null && (this.grudge.foes.contains(this.focus) || this.grudge.wary.containsKey(this.focus))) {
                        tense.add(this.focus);
                    }

                    if (this.grudge.decay(now, tense)) {
                        this.saveGrudge();
                    }
                }

                boolean roaming = this.free();
                if (this.sitHome != null) {
                    if (roaming && this.sitHome.getWorld() == this.wolf.getWorld()) {
                        Player foe = ShoreApproach.guard(this, this.sitHome, 40);
                        if (foe != null) {
                            Location fl = foe.getLocation();
                            if (fl.distanceSquared(this.sitHome) <= 100.0 || fl.distanceSquared(this.wolf.getLocation()) <= 100.0) {
                                this.sitAlertUntil = Math.max(this.sitAlertUntil, now + 40L);
                            }

                            if (this.canFight()) {
                                this.kite = null;
                                this.focus = foe.getUniqueId();
                                this.focusUntil = now + 12L;
                                if (this.wolf.getTarget() != foe) {
                                    this.wolf.setTarget(foe);
                                }
                            } else {
                                if (this.focus != null || this.wolf.getTarget() != null) {
                                    this.disengage();
                                }

                                this.motion.evadeSentryFoe(foe, this.sitHome);
                            }
                        } else {
                            this.kite = null;
                            if (this.focus != null || this.wolf.getTarget() != null) {
                                this.disengage();
                            }

                            if (this.errand == null && this.escape == null && now >= this.sitAlertUntil && now >= this.unsteadyUntil) {
                                boolean homeSafe = Landing.platform(this.sitHome) && !this.hazardAt(this.sitHome);
                                if (homeSafe) {
                                    if (this.rest.exit.arrive(this, now)) return;
                                    if (this.wolf.getLocation().distanceSquared(this.sitHome) <= 0.7224999999999999) {
                                        if (Pack.state(this).seat.settle(this, now)) return;
                                        this.reSitAtHome();
                                        return;
                                    }
                                } else {
                                    Location wl = this.wolf.getLocation();
                                    if (Landing.platform(wl) && !this.hazardAt(wl)) {
                                        return;
                                    }
                                }
                            }
                        }
                    } else {
                        Step.preserve(this);
                    }
                }

                if (!roaming || p == null && this.sitHome == null && !this.app.dummies.isDummy(this.ownerId)) {
                    this.clearTactics();
                    this.intercept = null;
                    this.runUntil = 0L;
                    this.fetch = null;
                    this.escape = null;
                    if (this.focus != null || this.wolf.getTarget() != null) {
                        this.disengage();
                    }
                }

                if (roaming) {
                    this.motion.dangers();
                    this.sidestep.tick(this, now);
                    if ((this.escape != null || this.retreating) && (this.wolf.getTarget() != null || this.focus != null)) {
                        this.disengage();
                    }
                }

                this.motion
                    .stepHeight(roaming && (this.escape != null || this.kite != null || this.retreating || now < this.runUntil || this.pressure.fleeing(now)));
                if (this.sitHome == null) {
                    this.rest.tick(this, p, now);
                } else if (roaming && now >= this.unsteadyUntil) {
                    this.rest.exit.toPost(this, now);
                }

                if (!roaming) this.trek.stop();
                if (!roaming || !this.trek.tick(this, p, now)) {
                    this.motion.urgency(roaming);
                    this.motion.safety(roaming);
                    if (roaming && this.goal.route.active()) this.goal.route.maintain(this,now);
                    if (roaming && this.goal.surface.steering(now)) this.goal.surface.maintain(this,now);
                    else if (roaming) SurfaceRun.descend(this,p);
                }
                if (roaming && p != null && this.sitHome == null) {
                    boolean busy = this.motion.fall.active();
                    if (!busy
                        && (now + this.wolf.getEntityId()) % 4L == 0L
                        && !this.called()
                        && !this.diving.active
                        && !this.rest.deepOwner
                        && this.rest.spot == null
                        && (this.wolf.getLocation().distanceSquared(p.getLocation()) < 25.0
                            || Rations.hungry(this) && this.wolf.getLocation().distanceSquared(p.getLocation()) < Forage.ROAM * Forage.ROAM)) {
                        this.app.forage.tick(this, p);
                    }

                    RecallClock.Cause cause = this.reason(p, busy);
                    if (cause != RecallClock.Cause.FOLLOW && cause != RecallClock.Cause.WINGS) {
                        this.rejoin.reset();
                    }

                    if (this.clock.due(now, cause, 0L)
                            && !(cause == RecallClock.Cause.FOLLOW && Passage.walkingThrough(this, p))) {
                        if (cause == RecallClock.Cause.FOLLOW || cause == RecallClock.Cause.WINGS) {
                            this.rejoin(p);
                        } else if (cause == RecallClock.Cause.HELP) {
                            if (this.recall(p, false, false, true)) this.app.combat.request(this.ownerId);
                        } else if (!this.recall(p)) {
                            this.takeRefuge(cause);
                        }
                    } else if (cause == RecallClock.Cause.ESCAPE && !busy
                            && this.clock.earlyEscape(now, this.pressure.elapsed(now))) {
                        Mob hunter = this.melee.rescue(this, p);
                        if (hunter != null && this.recall(p, false, true, false, hunter))
                            this.observation.defense(CombatObservation.Defense.RESCUE, now);
                    }
                } else {
                    this.rejoin.reset();
                    this.distress.reset();
                    if ((now + this.wolf.getEntityId()) % 20L == 0L && this.wolf.isSitting()) this.app.forage.atFeet(this);
                    // A guard, or a wolf whose owner is away, has only its surroundings to go to.
                    RecallClock.Cause cause = roaming ? this.harm() : RecallClock.Cause.NONE;
                    if (cause == RecallClock.Cause.HAZARD && !this.hazardAt(this.wolf.getLocation())) cause = RecallClock.Cause.NONE;
                    boolean overLava = roaming && cause == RecallClock.Cause.NONE && Refuge.overLava(this);
                    if (this.clock.refugeDue(now, cause, overLava)) this.takeRefuge(cause);
                }
                this.refuge.note(this, now);
            }
        }
    }

    /** Harm to the body of the wolf, whoever and wherever its owner is. */
    private RecallClock.Cause harm() {
        if (this.app.cfg.adaptive && this.motion.blastRescue) {
            return RecallClock.Cause.BLAST;
        } else if (this.wolf.isInLava()) {
            return RecallClock.Cause.LAVA;
        } else if (!this.app.cfg.adaptive
            || !this.wolf.isUnderWater()
            || Diving.unlimited(this.wolf)
            || !this.diving.needsRescue && this.wolf.getRemainingAir() > 20) {
            if (this.app.cfg.emergencyRescue
                && !this.wolf.isOnGround()
                && !this.wolf.isInWater()
                && this.wolf.getFallDistance() >= 3.0F
                && this.wolf.getVelocity().getY() < 0.0
                && !Trek.leads(this, this.app.time)) {
                return RecallClock.Cause.FALL;
            } else if (this.app.cfg.adaptive && this.motion.persistentDanger) {
                return RecallClock.Cause.HAZARD;
            } else if (this.wolf.isInPowderedSnow()) {
                return RecallClock.Cause.FREEZE;
            }
            return RecallClock.Cause.NONE;
        } else {
            return RecallClock.Cause.AIR;
        }
    }

    private RecallClock.Cause reason(Player p, boolean busy) {
        RecallClock.Cause harm = this.harm();
        if (harm != RecallClock.Cause.NONE) return harm;
        if (!this.app.cfg.adaptive || !this.motion.needsRescue && !this.pressure.failed(this.wolf, this.app.time)) {
            if (this.app.cfg.emergencyRescue
                && !this.alreadyRescuedFromFire
                && PvpManeuvers.calm(this.wolf.getFireTicks(), this) > 0
                && !this.wolf.hasPotionEffect(PotionEffectType.FIRE_RESISTANCE)) {
                return RecallClock.Cause.FIRE;
            } else if (this.app.cfg.adaptive && this.pressure.fleeing(this.app.time) && this.pressure.threat(this.wolf, this.app.time) != null) {
                return RecallClock.Cause.EVADING;
            }

            // Escape from immediate harm still has priority. Do not follow a flyover,
            // even via a blocked route, a short wing fold or an old recall timer.
            if (WingLanding.waiting(p, this.app.time)) {
                this.distress.reset();
                return RecallClock.Cause.NONE;
            }

            if (!busy && this.escape == null && !Trek.leads(this, this.app.time) && this.distress.blocked(this, p, this.app.time)) {
                return RecallClock.Cause.HELP;
            }

            if (this.app.columns.waiting(this, p) != null) {
                return RecallClock.Cause.NONE;
            }

            double d2 = this.wolf.getLocation().distanceSquared(p.getLocation());
            if (!busy && !this.rest.deepOwner && this.escape == null && this.needsFollow(p, d2)) {
                if (this.rest.exit.advancing(this.rest.spot, this.app.time)) return RecallClock.Cause.NONE;
                if (d2 < 48 * 48 && this.trek.promising(this.app.time)) {
                    // It is on its way over a ladder or a gap, however far round that leads.
                    this.clock.clear();
                    return RecallClock.Cause.NONE;
                }

                Location at = this.wolf.getLocation();
                boolean wings = this.app.cfg.adaptive && d2 >= 81 && WingLanding.worn(p);
                if ((!wings || d2 < 256) && this.rejoin
                    .progress(Math.sqrt(d2), at.getX(), at.getY(), at.getZ(), this.goal.followingOwner() && this.travelling())) {
                    this.clock.clear();
                }

                return wings ? RecallClock.Cause.WINGS : RecallClock.Cause.FOLLOW;
            }

            return RecallClock.Cause.NONE;
        }

        return RecallClock.Cause.ESCAPE;
    }

    /** To safe ground nearby, because the owner is out of reach. A null cause is the void below the world. */
    private boolean takeRefuge(RecallClock.Cause cause) {
        boolean fallen = cause == null;
        if (!this.app.cfg.emergencyRescue || this.transferring || !fallen && (!Refuge.helps(cause) || !this.free())) return false;
        Location spot = fallen ? this.refuge.fromVoid(this) : this.refuge.find(this, cause, this.app.time);
        this.transferring = this.refuging = true;
        try {
            if (!Landing.transfer(this.wolf, spot, fallen)) return false;
        } finally {
            this.transferring = this.refuging = false;
        }
        this.settle(30L);
        // The post may be repaired while the guard is getting clear. A safe post
        // can be used immediately. Only replacing an unsafe one needs to wait.
        if (this.sitHome != null) this.postRepairUntil = this.app.time + 100;
        this.app.roster.note(this.wolf);
        return true;
    }

    /** The place changed under the wolf: nothing it had planned fits any more. */
    private void settle(long pause) {
        this.battleUntil = this.calledUntil = 0L;
        this.ride.clear();
        this.clearTactics();
        this.pressure.clear();
        this.pursuit.reset();
        this.rejoin.reset();
        this.app.contact.markDirty();
        this.app.visuals.change(this);
        this.intercept = null;
        this.recallUntil = 0L;
        this.withdraw(this.app.time + pause);
        this.wolf.getPathfinder().stopPathfinding();
        this.motion.reset();
        this.goal.reset();
        this.escape = null;
        this.clock.landed(this.app.time);
        this.distress.landed(this.app.time);
    }

    boolean returning(Player p) {
        double sq = this.wolf.getLocation().distanceSquared(p.getLocation());
        if (this.rest.deepOwner) {
            this.returningToOwner = false;
            return false;
        } else if (sq <= 56.25) {
            this.returningToOwner = false;
            return false;
        } else if (this.forages(p)) {
            this.returningToOwner = false;
            return false;
        }

        LivingEntity target = this.wolf.getTarget();
        if (target != null
            && target.isValid()
            && !target.isDead()
            && target.getWorld() == this.wolf.getWorld()
            && this.canFight()
            && this.app.combat.eligible(this, p, target)) {
            double wolfToTargetSq = this.wolf.getLocation().distanceSquared(target.getLocation());
            double targetToOwnerSq = target.getLocation().distanceSquared(p.getLocation());
            boolean critical = Urgency.critical(p, this.app.cfg.critical);
            boolean markedOrUrgent = this.urgent || target instanceof Player || CombatRules.trial(target)
                    || this.app.combat.isMarked(p, target) || this.app.combat.ordered(this, p);
            double hit = CombatRules.estimatedHit(this);
            AttributeInstance maxAttr = target.getAttribute(Attribute.MAX_HEALTH);
            double tMax = maxAttr == null ? 20.0 : Math.max(1.0, maxAttr.getValue());
            double tHp = target.getHealth() + target.getAbsorptionAmount();
            boolean finishable = tHp <= hit * 2.0 || tHp <= tMax * 0.35;
            boolean rangedOrPlayer = target instanceof Player || target instanceof Mob m && CombatRules.ranged(m);
            boolean commit = Cohesion.commit(
                Rules.commitOverReturn(
                    sq,
                    wolfToTargetSq,
                    targetToOwnerSq,
                    PvpManeuvers.allowedRange(this.app.cfg.chaseLimit, target, this),
                    critical,
                    markedOrUrgent,
                    finishable,
                    rangedOrPlayer,
                    this.returningToOwner
                ),
                this,
                p,
                target
            );
            this.returningToOwner = !commit;
            return this.returningToOwner;
        }

        boolean far = Rejoin.priority(sq, sq >= 100.0 && this.app.combat.ordered(this, p));
        if (!far) {
            this.returningToOwner = false;
        }

        return far;
    }

    /** A hungry wolf finishes the way to food it has found before it catches up. */
    boolean forages(Player owner) {
        return this.fetch != null && this.fetch.isValid() && this.fetch.getWorld() == this.wolf.getWorld()
            && this.app.time >= this.recallUntil && this.app.time < this.fetchUntil && this.wolf.getTarget() == null
            && this.wolf.getLocation().distanceSquared(owner.getLocation()) < Forage.ROAM * Forage.ROAM
            && Rations.hungry(this) && !Recovery.blockedGoal(this, owner);
    }

    boolean needsFollow(Player p, double sq) {
        if (this.app.burrows.waiting(this, p)) {
            return false;
        } else if (this.forages(p)) {
            return false;
        } else if (this.returning(p)) {
            return true;
        } else if (!FollowPace.needed(this, p, sq)) {
            return false;
        }

        LivingEntity target = this.wolf.getTarget();
        return this.intercept == null
            && this.kite == null
            && (
                target == null
                    || !this.canFight()
                    || !this.app.combat.eligible(this, p, target)
                    || !this.wolf.getPathfinder().hasPath() && !this.steered() && !(this.wolf.getLocation().distanceSquared(target.getLocation()) <= 4.0)
            );
    }

    /** On narrow ground a wolf walks by fine steering and has no path. */
    private boolean travelling() {
        return this.wolf.getPathfinder().hasPath() || this.wolf.isOnGround();
    }

    /** Whether the wolf fights without a path. All of these end by themselves when nothing comes of it. */
    private boolean steered() {
        return this.reflex.leads(this.app.time)
            || Trek.leads(this, this.app.time)
            || this.goal.steering(this.app.time)
            || this.goal.route.steering(this.app.time)
            || this.goal.surface.steering(this.app.time)
            || Pack.state(this).precision.mesh.steering(this.app.time)
            || Pack.state(this).vault.steering(this.app.time)
            || Pack.state(this).swimmer.swimming(this.app.time)
            || Pack.state(this).standsBack(this.app.time)
            || this.resolve.engaged(this, this.app.time);
    }

    boolean onUrgentMission() {
        return this.urgent && this.focus != null && this.app.time < this.focusUntil && this.canFight() && this.wolf.getTarget() != null;
    }

    // An explicit, one-shot permission for the selected sitting wolf and
    // this safe destination only. Other seated teleports stay blocked.
    boolean callingSeat(Location to) {
        return transferring && seatDestination != null && to != null
                && to.getWorld() == seatDestination.getWorld() && to.distanceSquared(seatDestination) < 1.0E-8;
    }

    /** Beyond this a standing wolf is not simply walking beside its owner. */
    private static final double BESIDE = 12;

    /** Whether the owner can call it with {@link #call}: it sits where it was told to, or stands somewhere else. */
    boolean callable(Player p) {
        Wolf w = this.wolf;
        return seated(p) || calm(p) && !w.isSitting() && !PlatformBridge.orderedToSit(w) && free()
                && (w.getWorld() != p.getWorld() || w.getLocation().distanceSquared(p.getLocation()) > BESIDE * BESIDE);
    }

    boolean call(Player p) {
        return seated(p) ? callFromSeat(p) : callable(p) && recall(p);
    }

    private boolean seated(Player p) {
        return calm(p) && wolf.isSitting() && PlatformBridge.orderedToSit(wolf);
    }

    private boolean calm(Player p) {
        Wolf w = this.wolf;
        return ownedBy(p) && w.isValid() && !w.isDead() && w.hasAI() && w.isAware()
                && !w.isInsideVehicle() && !w.isLeashed() && w.getPassengers().isEmpty()
                && !paused && !returningHome && !transferring && !emergencyRescue && exile == null && errand == null
                && sitHome == null && patrol == null && w.getTarget() == null && !inCombat();
    }

    boolean callFromSeat(Player p) {
        Wolf w = this.wolf;
        if (!seated(p)) return false;
        Location spot = Landing.near(this, p, app.hazards, false, true);
        if (spot == null) return false;
        UUID id = w.getUniqueId();
        transferring = true;
        seatDestination = spot.clone();
        try {
            if (!Landing.transfer(w, spot, false)) return false;
        } finally {
            seatDestination = null;
            transferring = false;
        }
        // Paper can replace the entity wrapper on a dimension change. A
        // cancelled move must leave the original order and post untouched.
        if (!(Bukkit.getEntity(id) instanceof Wolf moved) || moved.getWorld() != spot.getWorld()
                || moved.getLocation().distanceSquared(spot) > .04 || !p.getUniqueId().equals(moved.getOwnerUniqueId())) return false;
        Companion match = app.track(moved);
        if (match == null || !match.ownedBy(p)) return false;
        Pack.state(match).seat.discard();
        match.clearSitHome();
        match.settle(20);
        moved.setSitting(false);
        app.roster.note(moved);
        return true;
    }

    boolean recall(Player p) {
        return this.recall(p, false, false);
    }

    /** Only to catch up, so there is time to wait for a good place. */
    private boolean rejoin(Player p) {
        return this.recall(p, false, true);
    }

    boolean rescueFromVoid() {
        if (Step.guard(this)) {
            return Step.rescue(this) || this.takeRefuge(null);
        }

        Player p = Bukkit.getPlayer(this.ownerId);
        if (p == null) return this.takeRefuge(null);
        if (!this.emergencyRescue && this.wolf.isValid() && !this.wolf.isDead()) {
            this.emergencyRescue = true;

            try {
                return this.recall(p, true, false) || this.takeRefuge(null);
            } finally {
                this.emergencyRescue = false;
            }
        } else {
            return false;
        }
    }

    Player sentryThreat() {
        Location here = this.wolf.getLocation();
        Player foe = this.findSentryFoe(here, SENTRY_ALERT_RADIUS);
        if (foe == null) {
            return null;
        }
        double gap = here.distanceSquared(foe.getLocation());
        if (gap <= SENTRY_DETECT_RADIUS * SENTRY_DETECT_RADIUS
            || gap <= SENTRY_SIGHT_RADIUS * SENTRY_SIGHT_RADIUS && !foe.isInvisible() && this.wolf.hasLineOfSight(foe)) {
            return foe;
        }
        return Cohesion.sentryAlert(this, foe, here) ? foe : null;
    }

    Player findSentryFoe(Location anchor, double radius) {
        if (!this.grudge.foes.isEmpty() && CombatRules.pvpAllowed(this.wolf.getWorld())) {
            double maxSq = radius * radius;
            Player best = null;
            double bestSq = Double.MAX_VALUE;
            Location wl = this.wolf.getLocation();

            for (UUID id : this.grudge.foes) {
                Player foe = Bukkit.getPlayer(id);
                if (foe != null
                    && foe.isOnline()
                    && !foe.isDead()
                    && foe.getWorld() == this.wolf.getWorld()
                    && foe.getGameMode() != GameMode.CREATIVE
                    && foe.getGameMode() != GameMode.SPECTATOR
                    && !this.wolf.isAlliedTo(foe)
                    && !TrustList.trusted(this.app, this.ownerId, id)
                    && !this.ownerId.equals(id)
                    && !(foe.getLocation().distanceSquared(anchor) > maxSq)) {
                    double d = foe.getLocation().distanceSquared(wl);
                    if (d < bestSq) {
                        bestSq = d;
                        best = foe;
                    }
                }
            }

            return best;
        }

        return null;
    }

    private boolean recall(Player p, boolean emergency, boolean choosy) {
        return this.recall(p, emergency, choosy, false);
    }

    /** Elytra are worn in mines and on bridges, too, where no wide pad exists. A wolf in danger then takes the place
     * it would take beside any other owner. One that only follows tries every sample of the wide search first. */
    private Location wingSpot(Player p, boolean emergency, boolean choosy, boolean help, boolean different) {
        boolean danger = emergency || help || !choosy && !different;
        long now = this.app.time;
        Location spot = WingLanding.find(this, p, this.app.hazards, emergency || help || !choosy);
        if (spot != null) {
            this.padless = -1L;
            return spot;
        }
        if (!danger) {
            if (this.padless < 0L || now - this.padlessAt > 40L) this.padless = now;
            this.padlessAt = now;
            // It may already stand on the nearest pad while the owner is on ice or among fires.
            if (WingLanding.find(this, p, this.app.hazards, true) != null) this.padless = -1L;
            return this.padless < 0L || now - this.padless < WingLanding.SEARCH ? null
                : Landing.near(this, p, this.app.hazards, false, true);
        }
        return different ? Landing.across(this, p, this.app.hazards)
            : help ? Landing.help(this, p, this.app.hazards)
            : Landing.near(this, p, this.app.hazards, emergency, choosy);
    }

    private boolean recall(Player p, boolean emergency, boolean choosy, boolean help) {
        return this.recall(p, emergency, choosy, help, null);
    }

    private boolean recall(Player p, boolean emergency, boolean choosy, boolean help, Mob hunter) {
        if (Step.guard(this)) {
            return false;
        } else if (!emergency && this.sitHome != null) {
            return false;
        } else if (!p.isOnline() || p.isDead() || !this.ownedBy(p) || !emergency && !this.free() || p.getGameMode() == GameMode.SPECTATOR) {
            return false;
        } else if (this.transferring) {
            return false;
        }

        boolean different = this.wolf.getWorld() != p.getWorld();
        Location spot = hunter != null ? Landing.flank(this, p, this.app.hazards, hunter.getLocation())
            : WingLanding.worn(p) ? this.wingSpot(p, emergency, choosy, help, different)
            : different ? Landing.across(this, p, this.app.hazards)
            : help ? Landing.help(this, p, this.app.hazards)
            : Landing.near(this, p, this.app.hazards, emergency, choosy);
        boolean defending = help || this.app.time < this.protectUntil && this.app.time >= this.runUntil && !different;
        this.transferring = true;

        try {
            if (!Landing.transfer(this.wolf, spot, emergency)) {
                return false;
            }
        } finally {
            this.transferring = false;
        }

        this.alreadyRescuedFromFire = this.wolf.getFireTicks() > 0;
        if (different && Bukkit.getEntity(this.wolf.getUniqueId()) instanceof Wolf moved && moved.getWorld() == p.getWorld()) {
            Companion fresh = this.app.track(moved);
            if (fresh != null && fresh != this) {
                fresh.alreadyRescuedFromFire = moved.getFireTicks() > 0;
                fresh.clock.landed(this.app.time);
                this.app.roster.note(moved);
                return true;
            }
        }

        this.settle(!different && !defending ? 30 : 0);
        Companion rebound = this.app.pets.get(this.wolf.getUniqueId());
        if (rebound != null && rebound != this) {
            rebound.clock.landed(this.app.time);
        }

        if (this.wolf.isValid() && this.wolf.getWorld() == p.getWorld()) {
            this.app.roster.note(this.wolf);
        }

        return true;
    }
}
