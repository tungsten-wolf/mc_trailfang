package dev.trailfang;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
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
import java.util.WeakHashMap;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.AbstractVillager;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import org.bukkit.entity.Villager;
import org.bukkit.entity.Wolf;
import org.bukkit.entity.ZombieVillager;

/**
 * What wild guards do about a player whom they cannot beat: they go to where that player lives and kill what
 * is dear to it there, while it is somewhere else.
 *
 * <p>The wolves come first. A raid only begins when nobody could arrive before the bites are done, and it is over as
 * soon as somebody comes near, a wolf is hurt or a few animals are dead. Each death of a guard is paid for with a few
 * lives, then they are even. Nothing happens while that player is offline, and food given to the wolves ends it.
 */
final class Vendetta {
    /** Lives for a guard that was killed, and for a pack that had to run. */
    static final int LIFE = 4, FLIGHT = 2, MOST = 24;
    /** Milliseconds, so that a restart does not begin the time again. */
    private static final long LASTS = 3 * 60 * 60_000L;
    private static final int PARTY = 3, KILLS = 4;
    private static final double FIT = 0.8, HURT = 0.6;
    /** Ticks between two raids, so that nobody can wait for the next one. */
    private static final int REST = 2400, SURPRISE = 3600, FIRST = 600, TRY = 1200;
    private static final int LURK = 1800, STRIKE = 1200, MARCH = 4800, STUCK = 100;
    /** Around the bed. */
    private static final double BASE = 40, HEIGHT = 12;
    /** The posts and the bed of the owner have to be this far away, and the enemy from the wolves that set out. */
    private static final double OURS = 48, CLEAR = 40;
    /** Ground that a sprinting and jumping player covers in a tick. */
    private static final double SPRINT = 0.36, RUN = 0.29;
    /** Ticks of head start that a wolf wants to have, and those in which nobody has noticed anything. */
    static final int LEAD = 40, UNAWARE = 30, ASLEEP = 60;
    private static final double CLOSE = 12;
    /** A raider that somebody could see from here is gone before they come. Whoever moves about at home is noticed from farther away. */
    private static final double NOTICED = 24, AT_HOME = 34;
    /** Seconds without a key or a turn of the head after which nobody seems to sit at the screen. */
    private static final int DAZED = 30;
    /** Samples of ten seconds in one place after which a player lives there. */
    private static final int LIVES = 90, SAMPLE = 200, CELLS = 64;
    /** Chunks with posts that stay loaded for one debt while the enemy is online. */
    private static final int POSTS = 2;

    record Debt(UUID owner, UUID foe, int left, long until) {
        String encode() {
            return this.owner + " " + this.foe + " " + this.left + " " + this.until;
        }

        static Debt decode(String row) {
            String[] a = row.split(" ");
            if (a.length != 4) throw new IllegalArgumentException();
            Debt d = new Debt(UUID.fromString(a[0]), UUID.fromString(a[1]), Integer.parseInt(a[2]), Long.parseLong(a[3]));
            if (d.left < 1 || d.left > MOST) throw new IllegalArgumentException();
            return d;
        }
    }

    enum Phase { MARCH, LURK, STRIKE, AWAY }

    private record Pair(UUID owner, UUID foe) {}
    private record Cell(UUID world, int x, int z) {}

    private static final class Haunt {
        int count;
        Location at;
    }

    /** One party on its way. */
    static final class Raid {
        final UUID owner, foe;
        final Location lair;
        final List<Companion> party;
        final long begun;
        Phase phase = Phase.MARCH;
        long since;
        /** Where they wait out of sight. */
        Location cover;
        int taken;
        /** Something has been bitten, so everybody around may know. */
        boolean alarmed;
        final Map<LivingEntity, Long> refused = new WeakHashMap<>();
        final Set<LivingEntity> marked = new HashSet<>();

        Raid(UUID owner, UUID foe, Location lair, List<Companion> party, long now) {
            this.owner = owner;
            this.foe = foe;
            this.lair = lair;
            this.party = new ArrayList<>(party);
            this.begun = this.since = now;
        }

        void turn(Phase phase, long now) {
            this.phase = phase;
            this.since = now;
        }
    }

    private final TrailFang app;
    private final Path file;
    private final Map<Pair, Debt> debts = new LinkedHashMap<>();
    private final Map<Pair, Long> next = new HashMap<>();
    private final Map<UUID, Map<Cell, Haunt>> haunts = new HashMap<>();
    private final List<Raid> raids = new ArrayList<>();
    /** Pairs where a raider was caught. That enemy is not bitten itself any more. */
    private final Set<Pair> warned = new HashSet<>();
    private boolean dirty;

    Vendetta(TrailFang app, Path file) {
        this.app = app;
        this.file = file;
        if (!Files.isRegularFile(file)) return;
        try {
            for (String row : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                try {
                    Debt d = Debt.decode(row);
                    this.debts.put(new Pair(d.owner, d.foe), d);
                } catch (IllegalArgumentException ex) {
                    app.getLogger().warning("Skipped malformed row in " + file.getFileName());
                }
            }
        } catch (IOException ex) {
            app.getLogger().warning("Unable to read " + file.getFileName() + ": " + ex.getMessage());
        }
    }

    void save() {
        if (!this.dirty) return;
        this.dirty = false;
        Path part = this.file.resolveSibling(this.file.getFileName() + ".tmp");
        try {
            Files.createDirectories(this.file.getParent());
            Files.write(part, this.debts.values().stream().map(Debt::encode).toList(), StandardCharsets.UTF_8);
            try {
                Files.move(part, this.file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(part, this.file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            this.dirty = true;
            this.app.getLogger().warning("Unable to save " + this.file.getFileName() + ": " + ex.getMessage());
        }
    }

    // -------------------------------------------------------------- what is owed

    private boolean enabled() {
        return this.app.cfg.wild && this.app.cfg.revenge;
    }

    void owe(UUID owner, UUID foe, int lives) {
        if (!this.enabled() || owner.equals(foe)) return;
        Pair key = new Pair(owner, foe);
        Debt old = this.debts.get(key);
        if (old == null) this.next.put(key, this.app.time + FIRST);
        this.debts.put(key, new Debt(owner, foe, Math.min(MOST, lives + (old == null ? 0 : old.left)), System.currentTimeMillis() + LASTS));
        this.dirty = true;
    }

    int owed(UUID owner, UUID foe) {
        Debt d = this.debts.get(new Pair(owner, foe));
        return d == null ? 0 : d.left;
    }

    private void paid(Raid r) {
        Pair key = new Pair(r.owner, r.foe);
        Debt d = this.debts.get(key);
        if (d == null) return;
        if (d.left <= 1) this.drop(key);
        else this.debts.put(key, new Debt(d.owner, d.foe, d.left - 1, d.until));
        this.dirty = true;
    }

    private void drop(Pair key) {
        if (this.debts.remove(key) != null) this.dirty = true;
        this.app.wild.chunks.release(key);
        this.warned.remove(key);
    }

    /** Without anybody near, the ground under the posts would fall asleep, and the guards with it. */
    private void vigil(Debt d) {
        Pair key = new Pair(d.owner, d.foe);
        Set<Roster.Region> wanted = new LinkedHashSet<>();
        Player foe = Bukkit.getPlayer(d.foe);
        Location lair = foe == null ? null : this.lair(foe, foe.getWorld());
        if (lair != null) for (Companion c : this.app.pets.values()) {
            // Those in hiding are kept awake anyway.
            if (!c.ownerId.equals(d.owner) || c.exile != null || this.app.dummies.isDummy(d.owner)) continue;
            Location post = Reputation.station(c);
            if (near(post, lair, this.app.cfg.revengeRange) && wanted.size() < POSTS) wanted.add(WildChunks.region(post));
        }
        this.app.wild.chunks.retain(key, wanted);
        for (Roster.Region region : wanted) this.app.wild.chunks.hold(key, region);
    }

    /** Fed, forgiven, trusted or killed: they are even. */
    void settle(UUID owner, UUID foe) {
        Pair key = new Pair(owner, foe);
        this.drop(key);
        this.next.remove(key);
        for (Raid r : this.raids) if (r.owner.equals(owner) && r.foe.equals(foe) && r.phase != Phase.AWAY) this.leave(r, this.app.time);
    }

    // -------------------------------------------------------------- where somebody lives

    private void sample() {
        Set<UUID> foes = new HashSet<>();
        for (Debt d : this.debts.values()) foes.add(d.foe);
        this.haunts.keySet().retainAll(foes);
        for (UUID id : foes) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || p.isDead()) continue;
            Location at = p.getLocation();
            Map<Cell, Haunt> known = this.haunts.computeIfAbsent(id, k -> new HashMap<>());
            Cell cell = new Cell(at.getWorld().getUID(), at.getBlockX() >> 5, at.getBlockZ() >> 5);
            Haunt h = known.computeIfAbsent(cell, k -> new Haunt());
            h.count++;
            h.at = at;
            if (known.size() > CELLS) known.values().stream().min(Comparator.comparingInt(x -> x.count)).ifPresent(x -> known.values().remove(x));
        }
    }

    /** The bed, or else the place where that player has been seen for a quarter of an hour. */
    private Location lair(Player foe, World world) {
        Location bed = foe.getRespawnLocation(false);
        if (bed != null && bed.getWorld() == world) return bed;
        Haunt best = null;
        for (Haunt h : this.haunts.getOrDefault(foe.getUniqueId(), Map.of()).values())
            if (h.count >= LIVES && h.at.getWorld() == world && (best == null || h.count > best.count)) best = h;
        return best == null ? null : best.at.clone();
    }

    /** Nobody takes revenge next door to those it guards. */
    private boolean ours(UUID owner, Location at, double range) {
        Player o = Bukkit.getPlayer(owner);
        if (o != null) {
            Location bed = o.getRespawnLocation(false);
            if (near(bed, at, range) || near(o.getLocation(), at, range)) return true;
        }
        for (Companion c : this.app.pets.values()) {
            if (!c.ownerId.equals(owner)) continue;
            Location post = c.exile != null && c.exile.post().world().equals(at.getWorld().getUID()) ? c.exile.post().in(at.getWorld())
                : c.exile == null ? Reputation.station(c) : null;
            if (near(post, at, range)) return true;
        }
        return false;
    }

    private static boolean near(Location a, Location b, double range) {
        return a != null && a.getWorld() == b.getWorld() && a.distanceSquared(b) <= range * range;
    }

    // -------------------------------------------------------------- who gets in the way

    /** Everybody who would mind. */
    private boolean stranger(UUID owner, Player p) {
        if (p.isDead() || p.getUniqueId().equals(owner) || p.getGameMode() == GameMode.SPECTATOR || p.getGameMode() == GameMode.CREATIVE) return false;
        Player o = Bukkit.getPlayer(owner);
        return !TrustList.trusted(this.app, owner, p.getUniqueId()) && (o == null ? !PackRelations.onTeam(owner, p) : !o.isAlliedTo(p));
    }

    private boolean fair(Player p, UUID owner) {
        return p != null && p.isOnline() && !p.isDead() && (p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE)
            && CombatRules.pvpAllowed(p.getWorld()) && this.stranger(owner, p);
    }

    static double arrival(double distance, boolean aware, boolean sees, boolean asleep, boolean shoots) {
        if (shoots && sees && distance < 48) return 0;
        return distance / SPRINT + (aware || sees ? 0 : UNAWARE) + (asleep ? ASLEEP : 0);
    }

    /** The way there only counts when somebody can see it. Then come the bites. */
    static double need(double distance, double bites, int hands, int pause, boolean seen) {
        return (seen ? distance / RUN : 0) + (bites - 1) * Math.max(10, pause / (double) hands);
    }

    /** Whether the bites are done before anybody arrives, with time left to get away. */
    static boolean worth(double need, double arrival, boolean begun) {
        return arrival >= (begun ? Math.min(need, 30) : need) + LEAD;
    }

    /** Whether this bite is over before the first player can be here. */
    private boolean worth(Raid r, Companion c, LivingEntity e, boolean begun) {
        Location at = e.getLocation(), here = c.wolf.getLocation();
        double bites = bites(c, e);
        int hands = Math.max(r.phase == Phase.LURK ? Math.min(2, r.party.size()) : 1, 1 + (int) this.mates(r, c, e));
        for (Player p : at.getWorld().getPlayers()) {
            if (!this.stranger(r.owner, p)) continue;
            double d = Math.min(p.getLocation().distance(at), begun ? p.getLocation().distance(here) : 9999);
            if (d > 200) continue;
            boolean sees = d < 48 && !p.isSleeping() && (clear(p.getEyeLocation(), at.clone().add(0, 0.7, 0))
                || r.party.stream().anyMatch(m -> m.wolf.isValid() && m.wolf.getWorld() == p.getWorld() && m.wolf.getLocation().distanceSquared(p.getLocation()) < 48 * 48 && p.hasLineOfSight(m.wolf)));
            if (!worth(need(here.distance(at), bites, hands, this.app.cfg.attackTicks, sees), arrival(d, r.alarmed, sees, p.isSleeping(), PvpTactics.holdingRanged(p)), begun)) return false;
        }
        return true;
    }

    private long mates(Raid r, Companion c, LivingEntity e) {
        return r.party.stream().filter(m -> m != c && m.errand != null && m.errand.victim == e).count();
    }

    private static boolean clear(Location eye, Location to) {
        var way = to.toVector().subtract(eye.toVector());
        double d = way.length();
        return d < 0.1 || eye.getWorld().rayTraceBlocks(eye, way, d, FluidCollisionMode.NEVER, true) == null;
    }

    // -------------------------------------------------------------- what hurts most

    /** How much its owner will miss it. Zero for everything that is left alone. */
    static double value(boolean pet, boolean named, boolean villager, int level, boolean riding, boolean baby) {
        double v = pet ? 10 : villager ? baby ? 6 : 14 + 1.5 * Math.max(0, level) : named ? 8 : riding ? 6 : 0;
        if (v == 0) return 0;
        return v + (pet && named ? 3 : villager && named ? 2 : 0) + (riding && (pet || villager || named) ? 2 : 0);
    }

    private double value(Raid r, LivingEntity e) {
        if (!(e instanceof Mob mob) || e.isDead() || !e.isValid() || e.isInvulnerable() || e instanceof Creeper) return 0;
        Tameable tame = e instanceof Tameable t && t.isTamed() ? t : null;
        // Pets of somebody else have done nothing.
        if (tame != null && !r.foe.equals(tame.getOwnerUniqueId())) return 0;
        boolean named = e.customName() != null, riding = e.isInsideVehicle() && !(e.getVehicle() instanceof LivingEntity);
        // Strong ones fight back, and so does a monster that is free to walk.
        if (Might.stat(e, Attribute.MAX_HEALTH) > 50 || e instanceof Monster && !riding && mob.hasAI() && mob.isAware() && !(e instanceof ZombieVillager)) return 0;
        int level = e instanceof Villager v && v.getProfession() != Villager.Profession.NONE && v.getProfession() != Villager.Profession.NITWIT ? v.getVillagerLevel() : 0;
        return value(tame != null, named, e instanceof AbstractVillager || e instanceof ZombieVillager z && z.isConverting(), level, riding, e instanceof org.bukkit.entity.Ageable a && !a.isAdult());
    }

    private static double bites(Companion c, LivingEntity e) {
        double bite = Armor.afterArmor(CombatRules.estimatedHit(c), Might.stat(e, Attribute.ARMOR), Might.stat(e, Attribute.ARMOR_TOUGHNESS));
        return Math.ceil((e.getHealth() + e.getAbsorptionAmount()) / Math.max(0.5, bite));
    }

    /** Wolves of the enemy that would come to help. */
    private boolean defended(Raid r, LivingEntity e) {
        int dogs = 0;
        for (Wolf w : e.getWorld().getNearbyEntitiesByType(Wolf.class, e.getLocation(), 16))
            if (w.isTamed() && w.isAdult() && !w.isDead() && r.foe.equals(w.getOwnerUniqueId())) dogs++;
        return dogs * 2 > r.party.size();
    }

    private LivingEntity prey(Raid r, Companion c, long now) {
        record Pick(LivingEntity e, double score) {}
        List<Pick> all = new ArrayList<>();
        for (LivingEntity e : r.lair.getWorld().getNearbyLivingEntities(r.lair, BASE, HEIGHT, BASE, e -> e instanceof Mob)) {
            if (r.refused.getOrDefault(e, 0L) > now) continue;
            double v = this.value(r, e);
            if (v <= 0 || this.mates(r, c, e) >= 2) continue;
            all.add(new Pick(e, v / (need(c.wolf.getLocation().distance(e.getLocation()), bites(c, e), 1, this.app.cfg.attackTicks, true) + 60)));
        }
        all.sort(Comparator.comparingDouble(Pick::score).reversed());
        int looked = 0;
        for (Pick p : all) {
            Location at = p.e.getLocation();
            if (this.ours(r.owner, at, 24) || this.defended(r, p.e) || !this.worth(r, c, p.e, false)) continue;
            if (this.reaches(c, p.e)) return p.e;
            r.refused.put(p.e, now + 600);
            if (++looked >= 3) break;
        }
        return null;
    }

    /** Behind a closed door or a fence it is safe. */
    private boolean reaches(Companion c, LivingEntity e) {
        if (Tactics.touches(c.wolf, e) && c.wolf.hasLineOfSight(e)) return true;
        var path = NavRange.find(c, c.wolf.getPathfinder(), e.getLocation());
        if (path == null) path = NavRange.findWide(c, e.getLocation());
        else if (path.getFinalPoint() == null || path.getFinalPoint().distance(e.getLocation()) > 2.2) path = NavRange.findWide(c, e.getLocation());
        if (path == null || path.getFinalPoint() == null) return false;
        Location end = path.getFinalPoint().clone().add(0.5, 0, 0.5);
        double reach = Tactics.meleeReach(c.wolf, e);
        return end.distance(e.getLocation()) <= reach + 0.4 && clear(end.add(0, 0.68, 0), e.getEyeLocation());
    }

    // -------------------------------------------------------------- a bite for the enemy itself

    /**
     * It sleeps, or it stands in the open and has done nothing for a while. One bite, and then away.
     * Someone who only works turns round in time: that cost a wolf and brought no bite.
     */
    private boolean unguarded(Raid r, Companion c, Player foe) {
        if (!Reputation.actor(foe) || PvpTactics.holdingRanged(foe) || c.wolf.getHealth() < c.maxHP() * 0.9 || this.warned.contains(new Pair(r.owner, r.foe))) return false;
        if (Might.body(c).lasts(Might.held(foe), null) < 3) return false;
        for (Player p : foe.getWorld().getPlayers())
            if (p != foe && this.stranger(r.owner, p) && p.getLocation().distanceSquared(foe.getLocation()) < 24 * 24) return false;
        if (foe.isSleeping()) return true;
        // Nobody gets out of a house past the one who lives there.
        if (foe.getLocation().getBlock().getLightFromSky() < 15) return false;
        return foe.getIdleDuration().toSeconds() >= DAZED;
    }

    // -------------------------------------------------------------- raids

    static boolean raiding(Companion c) {
        return c.errand != null && c.errand.raid != null;
    }

    int count() {
        return this.raids.size();
    }

    void tick(long now) {
        if (!this.enabled()) {
            if (!this.raids.isEmpty()) this.stop();
            return;
        }
        if (now % SAMPLE == 0) {
            long time = System.currentTimeMillis();
            for (Debt d : List.copyOf(this.debts.values())) if (d.until < time) this.drop(new Pair(d.owner, d.foe));
            this.sample();
        }
        if (now % 100 == 0) {
            for (Debt d : List.copyOf(this.debts.values())) {
                this.vigil(d);
                this.launch(d, now);
            }
            this.save();
        }
        this.raids.removeIf(r -> this.step(r, now));
    }

    private void launch(Debt d, long now) {
        Pair key = new Pair(d.owner, d.foe);
        if (now < this.next.computeIfAbsent(key, k -> now + FIRST) || this.raids.stream().anyMatch(r -> r.owner.equals(d.owner))) return;
        Player foe = Bukkit.getPlayer(d.foe);
        if (!this.fair(foe, d.owner)) return;
        this.next.put(key, now + 200);
        Location lair = this.lair(foe, foe.getWorld());
        if (lair == null || this.ours(d.owner, lair, OURS)) return;
        List<Companion> party = this.party(d.owner, foe, lair);
        if (party.isEmpty()) return;
        Raid r = new Raid(d.owner, d.foe, lair, party, now);
        this.app.wild.exile.depart(party, d.foe);
        for (Companion c : List.copyOf(r.party)) {
            c.leavePost(now);
            if (c.wolf.isSitting()) {
                r.party.remove(c);
                continue;
            }
            this.order(r, c, lair, null, now);
        }
        if (!r.party.isEmpty()) this.raids.add(r);
    }

    /** From a hideout nearly all may go. From a post most of them stay, and one that is alone does. */
    static int size(int fit, int all, boolean hidden) {
        return Math.min(PARTY, hidden ? all > 3 ? Math.min(fit, all - 1) : fit : Math.min(fit, all / 2));
    }

    private List<Companion> party(UUID owner, Player foe, Location lair) {
        double range = this.app.cfg.revengeRange;
        List<Companion> best = List.of();
        double least = range;
        Set<Object> seen = new HashSet<>();
        for (Companion c : List.copyOf(this.app.pets.values())) {
            if (!c.ownerId.equals(owner) || c.wolf.getWorld() != lair.getWorld() || Reputation.station(c) == null || this.app.dummies.isDummy(owner)) continue;
            boolean hidden = c.exile != null;
            List<Companion> team = hidden ? this.app.wild.exile.band(c.exile.band()) : Squad.of(c).members;
            if (!seen.add(hidden ? c.exile.band() : Squad.of(c)) || team.isEmpty()) continue;
            // Trouble at home comes first.
            if (hidden && !this.app.wild.exile.settled(c.exile.band(), this.app.time)) continue;
            if (team.stream().anyMatch(m -> m.inCombat() || m.wolf.getTarget() != null || near(m.wolf.getLocation(), foe.getLocation(), CLEAR))) continue;
            List<Companion> fit = new ArrayList<>();
            int grown = 0;
            for (Companion m : team) {
                if (!m.wolf.isAdult()) continue;
                grown++;
                if (m.wolf.isSitting() && m.errand == null && Reputation.ready(m) && m.wolf.isTicking() && m.wolf.getHealth() >= m.maxHP() * FIT) fit.add(m);
            }
            double gap = c.wolf.getLocation().distance(lair);
            int count = size(fit.size(), grown, hidden);
            if (count < 1 || gap > least) continue;
            fit.sort(Comparator.comparingDouble((Companion m) -> -m.wolf.getHealth()));
            best = List.copyOf(fit.subList(0, count));
            least = gap;
        }
        return best;
    }

    private void order(Raid r, Companion c, Location place, LivingEntity victim, long now) {
        c.errand = new Errand(r, place, victim, now);
        c.sitAlertUntil = Math.max(c.sitAlertUntil, now + 5);
    }

    /** One is lost, taken along by its owner, or has more urgent things to do. */
    private boolean gone(Raid r, Companion c) {
        return !c.wolf.isValid() || c.wolf.isDead() || c.exile == null || c.sitHome == null || c.errand == null || c.errand.raid != r;
    }

    private boolean step(Raid r, long now) {
        for (Companion c : r.party) if (c.wolf.isDead() || c.wolf.getHealth() < c.maxHP() * HURT) this.warned.add(new Pair(r.owner, r.foe));
        r.party.removeIf(c -> this.gone(r, c));
        if (r.party.isEmpty()) {
            this.end(r, now);
            return true;
        }
        this.awake(r);
        if (now % 5 != 0) return false;
        Player foe = Bukkit.getPlayer(r.foe);
        if (!this.fair(foe, r.owner) || foe.getWorld() != r.lair.getWorld() || this.owed(r.owner, r.foe) == 0
            || r.party.stream().anyMatch(c -> Truce.active(c) || now < c.recallUntil || c.wolf.getHealth() < c.maxHP() * HURT)) {
            this.leave(r, now);
            this.end(r, now);
            return true;
        }
        for (Companion c : r.party) {
            Player chase = this.app.wild.exile.pursuer(c);
            if (chase != null && !(c.errand.victim instanceof Player)) {
                this.leave(r, now);
                this.end(r, now);
                return true;
            }
        }
        if (this.spotted(r)) {
            this.leave(r, now);
            this.end(r, now);
            return true;
        }
        switch (r.phase) {
            case MARCH -> this.march(r, now);
            case LURK -> this.lurk(r, foe, now);
            case STRIKE -> this.strike(r, foe, now);
            case AWAY -> { }
        }
        if (r.phase != Phase.AWAY) return false;
        this.end(r, now);
        return true;
    }

    /** Somebody is awake and near enough to come for them. They do not wait until that player is upon them. */
    private boolean spotted(Raid r) {
        for (Companion c : r.party) {
            if (c.errand.victim instanceof Player) continue;
            Location here = c.wolf.getLocation();
            for (Player p : here.getWorld().getPlayers()) {
                if (!this.stranger(r.owner, p) || p.isSleeping() || p.getIdleDuration().toSeconds() >= DAZED) continue;
                double gap = p.getLocation().distance(here);
                boolean home = p.getUniqueId().equals(r.foe) && near(p.getLocation(), r.lair, BASE);
                if (gap <= (home ? AT_HOME : NOTICED) && (p.hasLineOfSight(c.wolf) || gap <= CLOSE)) return true;
            }
        }
        return false;
    }

    /** The ground ahead of the wolves and under those they are after. */
    private void awake(Raid r) {
        Set<Roster.Region> wanted = new LinkedHashSet<>();
        for (Companion c : r.party) {
            Location here = c.wolf.getLocation();
            PlatformBridge.wake(c.wolf);
            wanted.add(WildChunks.region(here));
            LivingEntity victim = c.errand.victim;
            Location to = victim != null ? victim.getLocation() : c.errand.place;
            if (victim != null) {
                PlatformBridge.wake(victim);
                wanted.add(WildChunks.region(to));
            }
            var v = to.toVector().subtract(here.toVector()).setY(0);
            if (v.lengthSquared() > 1) {
                v.normalize();
                for (int stride : new int[]{6, 14, 22}) wanted.add(WildChunks.region(here.clone().add(v.getX() * stride, 0, v.getZ() * stride)));
            }
        }
        if (r.phase != Phase.MARCH) for (int n = 0; n < 5; n++) {
            int[] d = {n == 1 ? 1 : n == 2 ? -1 : 0, n == 3 ? 1 : n == 4 ? -1 : 0};
            Roster.Region mid = WildChunks.region(r.lair);
            wanted.add(new Roster.Region(mid.world(), mid.x() + d[0], mid.z() + d[1]));
        }
        this.app.wild.chunks.retain(r, wanted);
        for (Roster.Region region : wanted) this.app.wild.chunks.hold(r, region);
    }

    private void march(Raid r, long now) {
        if (now - r.since > MARCH) {
            r.turn(Phase.AWAY, now);
            return;
        }
        boolean there = true;
        for (Companion c : r.party) {
            Location here = c.wolf.getLocation();
            double gap = here.distance(r.lair);
            if (r.cover == null && gap < 60) r.cover = this.cover(r, here);
            if (r.cover != null && c.errand.place != r.cover) this.order(r, c, r.cover, null, now);
            Location to = c.errand.place;
            boolean arrived = r.cover != null && here.distance(to) < 5;
            if (!arrived && c.errand.stuck(here.distance(to), now)) {
                // As near as it gets.
                if (gap > 72) {
                    r.turn(Phase.AWAY, now);
                    return;
                }
                arrived = true;
            }
            there &= arrived;
        }
        if (there) r.turn(Phase.LURK, now);
    }

    /** Close to the base, but not in view of it. */
    private Location cover(Raid r, Location from) {
        World world = r.lair.getWorld();
        double bearing = Math.atan2(from.getZ() - r.lair.getZ(), from.getX() - r.lair.getX());
        Location best = from.clone(), eye = r.lair.clone().add(0, 1.6, 0);
        double most = -99;
        for (int far : new int[]{36, 44, 28}) for (int i = 0; i < 9; i++) {
            double turn = (i + 1) / 2 * (i % 2 == 0 ? 1 : -1) * Math.PI / 10, a = bearing + turn;
            Location spot = Exile.floor(world, (int) Math.floor(r.lair.getX() + Math.cos(a) * far), (int) Math.floor(r.lair.getZ() + Math.sin(a) * far), from.getY(), 20);
            if (spot == null) continue;
            double score = (clear(eye, spot.clone().add(0, 0.7, 0)) ? 0 : 4) - Math.abs(turn) - Math.abs(far - 36) / 8.0;
            for (Player p : world.getNearbyPlayers(spot, 24)) if (this.stranger(r.owner, p)) score -= 4;
            if (score > most) {
                most = score;
                best = spot;
            }
        }
        return best;
    }

    private void lurk(Raid r, Player foe, long now) {
        if (now - r.since > LURK) {
            r.turn(Phase.AWAY, now);
            return;
        }
        if (now % 20 != 0) return;
        Companion first = r.party.getFirst();
        LivingEntity prey = this.prey(r, first, now);
        if (prey != null) {
            this.order(r, first, null, prey, now);
            r.turn(Phase.STRIKE, now);
            return;
        }
        // It stays at home. Then it is the one to be bitten, by a single wolf.
        if (now - r.since < 200 || foe.getLocation().distanceSquared(first.wolf.getLocation()) > 56 * 56) return;
        for (Companion c : r.party) if (this.unguarded(r, c, foe) && this.reaches(c, foe)) {
            this.order(r, c, null, foe, now);
            r.turn(Phase.STRIKE, now);
            return;
        }
    }

    private void strike(Raid r, Player foe, long now) {
        for (LivingEntity e : List.copyOf(r.marked)) {
            if (!e.isDead()) continue;
            r.marked.remove(e);
            r.taken++;
            this.paid(r);
        }
        if (r.taken >= KILLS || now - r.since > STRIKE || this.owed(r.owner, r.foe) == 0) {
            r.turn(Phase.AWAY, now);
            return;
        }
        boolean busy = false;
        for (Companion c : r.party) {
            LivingEntity e = c.errand.victim;
            if (e instanceof Player p) {
                double d = p.getLocation().distance(c.wolf.getLocation());
                if (c.errand.struck || c.errand.stuck(d, now) || d > 2.5 && !this.unguarded(r, c, p)) {
                    r.turn(Phase.AWAY, now);
                    return;
                }
                return;
            }
            if (e != null) {
                Location at = e.getLocation();
                boolean over = e.isDead() || !e.isValid();
                if (!over && !this.worth(r, c, e, true)) {
                    r.turn(Phase.AWAY, now);
                    return;
                }
                if (!over && (c.errand.stuck(at.distance(c.wolf.getLocation()), now) || this.app.wild.refuses(e))) {
                    r.refused.put(e, now + 1200);
                    over = true;
                }
                if (!over) {
                    busy = true;
                    continue;
                }
            }
            LivingEntity next = now % 10 == 0 || e != null ? this.prey(r, c, now) : null;
            if (next != null) {
                this.order(r, c, null, next, now);
                busy = true;
            } else if (e != null) this.order(r, c, r.cover == null ? c.wolf.getLocation() : r.cover, null, now);
        }
        if (!busy) r.turn(Phase.AWAY, now);
    }

    void bitten(Companion c, LivingEntity e) {
        Raid r = c.errand == null ? null : c.errand.raid;
        if (r == null) return;
        c.errand.struck = r.alarmed = true;
        if (!(e instanceof Player)) r.marked.add(e);
    }

    /** Everybody runs, each for itself, and home when nobody follows. */
    private void leave(Raid r, long now) {
        r.turn(Phase.AWAY, now);
    }

    private void end(Raid r, long now) {
        for (LivingEntity e : r.marked) if (e.isDead()) {
            r.taken++;
            this.paid(r);
        }
        r.marked.clear();
        this.app.wild.chunks.release(r);
        List<Companion> left = r.party.stream().filter(c -> !this.gone(r, c)).toList();
        if (!left.isEmpty()) this.app.wild.exile.comeBack(left, now);
        this.next.put(new Pair(r.owner, r.foe), now + (r.taken > 0 ? REST + ThreadLocalRandom.current().nextInt(SURPRISE) : TRY + ThreadLocalRandom.current().nextInt(TRY)));
    }

    void stop() {
        long now = this.app.time;
        for (Raid r : List.copyOf(this.raids)) this.end(r, now);
        this.raids.clear();
        for (Pair key : this.debts.keySet()) this.app.wild.chunks.release(key);
    }
}
