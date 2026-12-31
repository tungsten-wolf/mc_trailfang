package dev.trailfang;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.stream.Collectors;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.persistence.PersistentDataType;

/**
 * Wild guards that would all be killed run, hide and come back when there are enough of them.
 *
 * <p>After a confirmed attack a losing group can leave before the first death. An owner in
 * immediate danger still comes first. Hidden wolves keep quiet and move if found. They
 * hunt and breed there like any other camp of {@link Wild}, until they could face that player. Then every wolf
 * returns to its own post, and is that player's enemy again. A post is not left empty for ever: after a while
 * they return as they are.
 */
final class Exile {
    /** Written instead of an enemy when all of them have been forgiven. */
    private static final UUID NOBODY = new UUID(0, 0);

    /** What a wolf in hiding keeps in mind. */
    record Row(UUID band, int need, long since, boolean extra, Losses.Post post, Set<UUID> foes) {
        String encode() {
            return this.band + " " + this.need + " " + this.since + " " + this.extra + " "
                + (this.foes.isEmpty() ? Set.of(NOBODY) : this.foes).stream().map(UUID::toString).collect(Collectors.joining(",")) + " " + this.post.encode();
        }

        static Row decode(String raw) {
            String[] a = raw.split(" ", 6);
            if (a.length != 6) throw new IllegalArgumentException();
            Set<UUID> foes = new LinkedHashSet<>();
            for (String id : a[4].split(",")) foes.add(UUID.fromString(id));
            foes.remove(NOBODY);
            return new Row(UUID.fromString(a[0]), Integer.parseInt(a[1]), Long.parseLong(a[2]), Boolean.parseBoolean(a[3]), Losses.Post.decode(a[5]), Set.copyOf(foes));
        }

        /** One that is born in hiding. It has no post of its own yet. */
        Row child() {
            return new Row(this.band, this.need, this.since, true, this.post, this.foes);
        }
    }

    /** So many more bites than the pack survives blows: nothing to win, as in {@link Siege}. */
    static final double HOPELESS = 2.2;
    /** About even is a fight again. */
    static final double EVEN = 1.1;
    /** Health of the pack from which nobody waits for the first death. */
    private static final double BLED = 0.6, FIT = 0.9;
    private static final int FALLEN = 1200;
    private static final int STRONGEST = 160;
    /** Milliseconds, so that a restart does not begin the time again. */
    static final long LONGEST = 60 * 60_000L, ALONE = 20 * 60_000L;
    private static final double HOUSEHOLD = 32, OWNER = 48, SEEN = 24, FOUND = 10;
    private static final int AGAIN = 100, WALK = 2400;
    private static final int[] AWAY = {72, 56, 40, 28}, BELOW = {44, 32, 22, 14};
    /** How far from its posts a band may move from one hideout to the next. */
    private static final double ASTRAY = 160;
    /** So far from the others a raider with somebody behind it passes. */
    private static final double BERTH = 56;
    /** How many times a raider turns aside while somebody is still behind it. */
    private static final int DETOURS = 16;

    private static final class Band {
        Location spot;
        long picked = -1000;
        UUID droveAway;
        long brokeOff;
        double price;
        int waited;
        /** Food from an enemy, in the same measure as for a grudge. */
        final Map<UUID, Long> offered = new HashMap<>();
        final Set<Roster.Region> held = new HashSet<>();
    }

    private record Fall(UUID owner, Location at, long time) {}
    private record Blow(double raw, boolean arrow, long time) {}

    private final TrailFang app;
    private final WildChunks chunks;
    private final Losses losses;
    private final NamespacedKey key;
    private final Map<UUID, Band> bands = new HashMap<>();
    private final List<Fall> falls = new ArrayList<>();
    private record Enemy(UUID owner, UUID player) {}
    private final Map<Enemy, Long> raids = new HashMap<>();
    private final Map<UUID, Blow> blows = new HashMap<>();
    /** Wolves on a long way, and until when their chunk is kept loaded. */
    private final Map<Companion, Long> walkers = new WeakHashMap<>();

    Exile(TrailFang app, WildChunks chunks, Losses losses) {
        this.app = app;
        this.chunks = chunks;
        this.losses = losses;
        this.key = new NamespacedKey(app, "exile");
    }

    // -------------------------------------------------------------- what the wolves remember

    /** Someone this wolf hides from. It does not take offence at anything until it is back. */
    static boolean hides(Companion c, UUID player) {
        return c.exile != null && c.exile.foes.contains(player);
    }

    void tracked(Companion c) {
        String raw = c.wolf.getPersistentDataContainer().get(this.key, PersistentDataType.STRING);
        if (raw == null) return;
        try {
            c.exile = Row.decode(raw);
        } catch (IllegalArgumentException ex) {
            c.wolf.getPersistentDataContainer().remove(this.key);
            return;
        }
        // Loaded after the setting was switched off.
        if (!this.app.cfg.wild) AiTimer.later(this.app, () -> {
            if (c.exile != null && c.wolf.isValid()) this.dismiss(c);
        });
    }

    void write(Wolf w, Row row) {
        if (row == null) w.getPersistentDataContainer().remove(this.key);
        else w.getPersistentDataContainer().set(this.key, PersistentDataType.STRING, row.encode());
    }

    private void set(Companion c, Row row) {
        c.exile = row;
        this.write(c.wolf, row);
    }

    /** Home again, or taken along by the owner: the enemy is an enemy again. */
    private void forgetAll(Companion c) {
        Row row = c.exile;
        this.set(c, null);
        if (!Truce.active(c))
            for (UUID foe : row.foes) c.makeHostile(foe);
    }

    List<Companion> band(UUID id) {
        List<Companion> all = new ArrayList<>();
        for (Companion c : this.app.pets.values()) if (c.exile != null && c.exile.band.equals(id) && c.wolf.isValid()) all.add(c);
        return all;
    }

    /** Whether there are still too few of them. */
    boolean growing(Companion c) {
        return c.exile != null && this.band(c.exile.band).size() < c.exile.need;
    }

    void fell(Companion c) {
        this.falls.add(new Fall(c.ownerId, c.wolf.getLocation(), this.app.time));
    }

    /** Raw damage, because the next wolf that it hits may wear something else. */
    void struck(Player foe, double raw, boolean arrow) {
        // A weak follow-up cannot renew a hard hit indefinitely.
        this.blows.merge(foe.getUniqueId(), new Blow(raw, arrow, this.app.time),
                (a, b) -> a.raw > b.raw && b.time - a.time <= STRONGEST ? a : b);
    }

    // -------------------------------------------------------------- who is too strong

    /** Only a confirmed hostile blow can change dispatch or trigger an early withdrawal.
     * A sighting or a warning is not a reason for an expedition. */
    void raided(UUID owner, UUID foe, long now) { this.raids.put(new Enemy(owner, foe), now); }

    boolean raider(UUID owner, UUID foe, long now) {
        Long at = this.raids.get(new Enemy(owner, foe));
        return at != null && now - at <= FALLEN;
    }

    private boolean ownerNear(Companion c) {
        Player o = c.owner();
        return o != null && !o.isDead() && o.getWorld() == c.wolf.getWorld() && o.getLocation().distanceSquared(c.wolf.getLocation()) <= OWNER * OWNER;
    }

    /** Everybody who guards the same place, pups included. */
    private List<Companion> household(Companion of, Location post) {
        List<Companion> all = new ArrayList<>();
        for (Companion c : this.app.pets.values()) {
            if (!c.ownerId.equals(of.ownerId) || !c.wolf.isValid() || c.wolf.isLeashed() || c.wolf.isInsideVehicle()) continue;
            Location at = Reputation.station(c);
            boolean near = at != null && at.getWorld() == post.getWorld() && at.distanceSquared(post) <= HOUSEHOLD * HOUSEHOLD;
            if (of.exile == null ? near && c.exile == null : c.exile != null && c.exile.band.equals(of.exile.band)) all.add(c);
        }
        return all;
    }

    private void threats(long now) {
        Set<Companion> seen = new HashSet<>();
        for (Companion c : List.copyOf(this.app.pets.values())) {
            if (seen.contains(c) || c.sitHome == null || c.exile != null || this.app.dummies.isDummy(c.ownerId)) continue;
            Player p = this.opponent(c, now);
            if (p == null || p.getUniqueId().equals(c.ownerId) || c.sitHome.getWorld() != c.wolf.getWorld()) continue;
            List<Companion> all = this.household(c, c.sitHome);
            seen.addAll(all);
            List<Companion> grown = all.stream().filter(m -> m.wolf.isAdult()).toList();
            if (grown.isEmpty() || !Reputation.guard(c, p) || Truce.active(c)) continue;
            // Do not abandon an owner in direct danger.
            if (grown.stream().anyMatch(this::ownerNear)) {
                Player owner = c.owner();
                if (owner == null || owner.getWorld() != p.getWorld()
                        || p.getLocation().distanceSquared(owner.getLocation()) <= 12 * 12)
                    continue;
            }
            double health = 0, full = 0;
            for (Companion m : grown) {
                health += m.wolf.getHealth() + m.wolf.getAbsorptionAmount();
                full += m.maxHP();
            }
            // The hardest blow seen lately counts, whatever it holds now.
            Blow last = this.blows.get(p.getUniqueId());
            Might.Blow held = Might.held(p),
                       hit = last == null || now - last.time > STRONGEST ? null
                                                                         : new Might.Blow(last.raw, last.arrow);
            double odds = Might.odds(grown.stream().map(Might::body).toList(),
                    Might.Foe.of(p, p.getHealth() + p.getAbsorptionAmount()), held, hit);
            odds *= GuardStrength.opposition(c, p);
            boolean chased = now - this.raids.getOrDefault(new Enemy(c.ownerId, p.getUniqueId()), -1000L) <= 55;
            boolean losing = chased && odds > .33
                    && Pack.role(p, c.ownerId)
                               .siege.toll.beingPickedOff(health, p.getHealth() + p.getAbsorptionAmount(), now);
            if (!losing && odds <= (chased ? 1.25 : HOPELESS)) continue;
            boolean fallen = this.falls.stream().anyMatch(f -> f.owner.equals(c.ownerId) && f.at.getWorld() == c.sitHome.getWorld() && f.at.distance(c.sitHome) <= HOUSEHOLD * 2);
            if (!fallen && health > full * BLED && !chased) continue;
            int need = Might.need(grown.stream().map(m -> Might.body(m).healed(m.maxHP())).toList(), Might.newborn(grown.getFirst()),
                Might.Foe.of(p, Might.stat(p, Attribute.MAX_HEALTH)), held, hit, EVEN, this.app.cfg.wildPack);
            this.flee(all, p, need, now);
            if (c.exile != null && losing) {
                Band group = this.bands.get(c.exile.band);
                if (group != null && group.picked == now) {
                    group.droveAway = p.getUniqueId();
                    group.price = odds;
                    group.brokeOff = now;
                }
            }
        }
    }

    /** Whom it fights, or who has just hurt this pack from where no wolf gets. */
    private Player opponent(Companion c, long now) {
        if (c.wolf.getTarget() instanceof Player p) return p;
        for (UUID id : c.grudge.foes) {
            if (now - this.raids.getOrDefault(new Enemy(c.ownerId, id), -1000L) > 55) continue;
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.getWorld() == c.wolf.getWorld() && p.getLocation().distanceSquared(c.wolf.getLocation()) <= 64 * 64) return p;
        }
        return null;
    }

    // -------------------------------------------------------------- raids of {@link Vendetta}

    /** Whether this band has been in its hideout for a while. */
    boolean settled(UUID id, long now) {
        Band band = this.bands.get(id);
        if (band == null || now - band.picked < 600) return false;
        for (Companion c : this.band(id)) if (c.errand != null && c.errand.place != null || this.near(c, SEEN) != null) return false;
        return true;
    }

    /** Those who go on a raid keep as quiet as those who hide. A guard gets its post back at the end. */
    void depart(List<Companion> party, UUID foe) {
        UUID id = UUID.randomUUID();
        for (Companion c : party) {
            if (c.exile != null) {
                if (c.exile.foes.contains(foe)) continue;
                Set<UUID> foes = new LinkedHashSet<>(c.exile.foes);
                foes.add(foe);
                Row old = c.exile;
                this.set(c, new Row(old.band, old.need, old.since, old.extra, old.post, Set.copyOf(foes)));
            } else {
                this.set(c, new Row(id, 1, System.currentTimeMillis(), false, Losses.Post.at(c.ownerId, Reputation.station(c)), Set.of(foe)));
                this.bands.computeIfAbsent(id, k -> new Band()).picked = this.app.time;
            }
            if (c.grudge.foes.remove(foe)) c.saveGrudge();
        }
    }

    /** Back to where they came from, but not straight away while somebody is behind them. */
    void comeBack(List<Companion> party, long now) {
        for (Companion c : party) {
            Player foe = this.near(c, 48);
            Location seat = c.sitHome, aside = foe == null || seat == null || foe.isSleeping() ? null : this.hideout(c.wolf.getLocation(), foe, seat, BERTH);
            c.errand = new Errand(aside == null ? seat : aside, now);
            if (aside != null) c.errand.then = seat;
            this.walkers.put(c, now + 2 * WALK);
        }
    }

    // -------------------------------------------------------------- peace

    /** Crouching, with food in the hand and no blow for ten seconds. Nobody could feed them if they ran from that. */
    private boolean offering(Companion c, Player p) {
        return p.isSneaking() && this.app.cfg.heal.getOrDefault(p.getInventory().getItemInMainHand().getType(), 0.0) > 0
            && this.app.time - this.raids.getOrDefault(new Enemy(c.ownerId, p.getUniqueId()), -1000L) >= Rules.Grudge.TRUCE_TICKS;
    }

    /** Food for a wolf in hiding counts as it would for one that fights. 0: refused, 1: accepted, 2: forgiven. */
    int appease(Companion c, UUID player, double healing) {
        Band band = this.bands.computeIfAbsent(c.exile.band, k -> new Band());
        long cut = Rules.Grudge.appeaseTicks(healing);
        if (cut <= 0) return 0;
        if (band.offered.merge(player, cut, Long::sum) < Rules.Grudge.hostileTicks()) return 1;
        band.offered.remove(player);
        this.forgive(c.ownerId, player);
        return 2;
    }

    void forgive(UUID owner, UUID player) {
        for (Companion c : List.copyOf(this.app.pets.values())) {
            if (!c.ownerId.equals(owner) || !hides(c, player)) continue;
            Set<UUID> foes = new LinkedHashSet<>(c.exile.foes);
            foes.remove(player);
            Row old = c.exile;
            // Without an enemy there is no reason to wait for more of them.
            this.set(c, new Row(old.band, foes.isEmpty() ? 1 : old.need, old.since, old.extra, old.post, Set.copyOf(foes)));
        }
        this.app.wild.vendetta.settle(owner, player);
    }

    // -------------------------------------------------------------- running

    private void flee(List<Companion> all, Player p, int need, long now) {
        Companion first = all.getFirst();
        UUID id = first.exile == null ? UUID.randomUUID() : first.exile.band;
        Band band = this.bands.computeIfAbsent(id, k -> new Band());
        if (now - band.picked < AGAIN) return;
        // The seat in the last hideout is not the post, which is where the enemy waits for them.
        World here = first.wolf.getWorld();
        Location post = first.exile == null ? first.sitHome : first.exile.post.world().equals(here.getUID()) ? first.exile.post.in(here) : null;
        Location spot = below(first.wolf.getLocation()) ? this.burrow(first, p) : null;
        if (spot == null) spot = this.hideout(first.wolf.getLocation(), p, post, 24);
        boolean fresh = first.exile == null;
        if (spot == null) {
            // Nowhere to go. Then they fight on.
            if (first.exile == null) this.bands.remove(id);
            else band.picked = now;
            return;
        }
        for (Companion c : all) {
            Losses.Post heir = this.app.wild.inheritance(c.wolf);
            Location seat = Reputation.station(c);
            Set<UUID> foes = new LinkedHashSet<>(c.exile == null ? Set.of() : c.exile.foes);
            foes.add(p.getUniqueId());
            Row old = c.exile;
            this.set(c, old != null ? new Row(id, Math.max(need, old.need), old.since, old.extra, old.post, Set.copyOf(foes))
                : new Row(id, need, System.currentTimeMillis(), false,
                    heir != null ? heir : Losses.Post.at(c.ownerId, seat), Set.copyOf(foes)));
            if (c.grudge.foes.remove(p.getUniqueId())) c.saveGrudge();
        }
        // Below ground there are few ways out, and none to spare for a last look.
        this.move(band, all, spot, fresh && !below(first.wolf.getLocation()), now);
        // One enemy cannot run after all of them when each takes another way first.
        if (below(first.wolf.getLocation())) for (int i = 1; i < all.size(); i++) {
            Companion c = all.get(i);
            Location aside = this.burrow(c, p, i);
            if (aside == null || c.errand == null || c.errand.place == null || aside.distance(spot) < 12) continue;
            Errand on = new Errand(aside, now);
            on.then = c.errand.place;
            c.errand = on;
        }
        if (fresh) this.app.wild.vendetta.owe(first.ownerId, p.getUniqueId(), Vendetta.FLIGHT);
    }

    private void move(Band band, List<Companion> all, Location spot, boolean bold, long now) {
        band.spot = spot;
        band.picked = now;
        List<Location> seats = seats(spot, all.size(), List.of());
        for (int i = 0; i < all.size(); i++) {
            Companion c = all.get(i);
            c.disengage();
            c.leavePost(now);
            if (c.wolf.isSitting()) continue;
            Location seat = i < seats.size() ? seats.get(i) : spot;
            c.setSitHome(seat);
            c.errand = new Errand(seat, now);
            c.errand.bold = bold;
            this.walkers.put(c, now + WALK);
        }
    }

    /** Every tick, for a wolf that runs. */
    void run(Companion c, long now) {
        Errand e = c.errand;
        if (c.exile != null && now - e.since < WALK) {
            Player chase = this.pursuer(c);
            if (chase != null) {
                if (!PursuitPolicy.ranged(chase, c) && c.wolf.hasLineOfSight(chase)) e.seen(now);
                e.carry(c, now);
                return;
            }
        }
        // A pursuer has given up. Stay within sight for a short time, well beyond a sword.
        // An injured wolf or one facing a bow continues on to the actual refuge.
        if (e.bold && c.exile != null && now - e.since < 330 && c.wolf.getHealth() >= .61 * c.maxHP() && c.wolf.isOnGround()
                && c.wolf.getFireTicks() <= 0 && !c.wolf.isInWater()) {
            Player foe = this.near(c, 36);
            if (foe != null && !PursuitPolicy.ranged(foe, c)
                    && (c.wolf.hasLineOfSight(foe)
                            || e.listening(now) && c.wolf.getLocation().distanceSquared(foe.getLocation())
                                >= square(watchRange(c, foe) - .5))
                    && Landing.safeStep(c.wolf.getLocation()) && !NarrowLane.unsafe(c, c.wolf.getLocation())) {
                if (c.wolf.hasLineOfSight(foe)) e.seen(now);
                e.watch(now);
                return;
            }
        }
        double gap = c.wolf.getLocation().distance(e.place);
        // The others found a way that this one does not have. Any other place is better than standing here.
        if (e.lost > 0 && e.turns < DETOURS && c.exile != null) {
            Player foe = this.near(c, 48);
            Location aside = foe == null ? null : this.burrow(c, foe);
            if (aside != null && aside.distance(c.wolf.getLocation()) > 3) {
                Errand on = new Errand(aside, now);
                on.then = e.then == null ? e.place : e.then;
                on.turns = e.turns + 1;
                c.errand = on;
                return;
            }
        }
        if (e.then != null) {
            if (gap >= 3 && !e.stuck(gap, now) && now - e.since <= WALK / 2) return;
            // Nobody has followed this far, or it is no use. Else it goes on, or it would show the way to the others.
            Player foe = e.turns < DETOURS ? this.near(c, 40) : null;
            Location aside = foe == null || !foe.hasLineOfSight(c.wolf) ? null : this.hideout(c.wolf.getLocation(), foe, e.then, BERTH);
            this.walkers.put(c, now + 2 * WALK);
            Errand on = new Errand(aside == null ? e.then : aside, now);
            if (aside != null) {
                on.then = e.then;
                on.turns = e.turns + 1;
            }
            c.errand = on;
            return;
        }
        if (gap < 0.8) {
            this.app.wild.finish(c);
        } else if (e.stuck(gap, now) || now - e.since > WALK) {
            // This is as far as it gets.
            Location here = c.wolf.getLocation();
            if (Landing.platform(here) && c.wolf.isOnGround()) {
                c.setSitHome(here);
                this.app.wild.finish(c);
            }
        }
    }

    /** The ground in this column closest to this height, or null. Below a roof that is not the surface. */
    static Location floor(World world, int x, int z, double height, int span) {
        if (!world.isChunkLoaded(x >> 4, z >> 4)) return null;
        if (!world.hasCeiling()) {
            int y = world.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES) + 1;
            Location top = new Location(world, x + 0.5, y, z + 0.5);
            if (Math.abs(y - height) <= span && Landing.platform(top)) return top;
        }
        for (int i = 0; i <= 2 * Math.min(12, span); i++) {
            Location at = new Location(world, x + 0.5, Math.floor(height) + (i + 1) / 2 * (i % 2 == 0 ? 1 : -1), z + 0.5);
            if (Landing.platform(at)) return at;
        }
        return null;
    }

    private static boolean below(Location at) {
        return at.getWorld().hasCeiling() || at.getWorld().getHighestBlockYAt(at, HeightMap.MOTION_BLOCKING_NO_LEAVES) > at.getY() + 4;
    }

    /** In a cave most places are behind rock. Only one with a way to it is any use. */
    private Location burrow(Companion c, Player p) {
        return this.burrow(c, p, 0);
    }

    /** The turn makes those of one band look in different directions. */
    private Location burrow(Companion c, Player p, int turn) {
        World world = c.wolf.getWorld();
        Location from = c.wolf.getLocation(), foe = p.getLocation(), best = null;
        double bearing = Math.atan2(from.getZ() - foe.getZ(), from.getX() - foe.getX()) + (turn + 1) / 2 * (turn % 2 == 0 ? 1 : -1) * Math.PI / 4;
        double most = from.distance(foe) + 6;
        int asked = turn == 0 ? 0 : 4;
        for (int far : BELOW) for (int i = 0; i < 9 && asked < 10; i++) {
            double a = bearing + (i + 1) / 2 * (i % 2 == 0 ? 1 : -1) * Math.PI / 7;
            Location spot = floor(world, (int) Math.floor(from.getX() + Math.cos(a) * far), (int) Math.floor(from.getZ() + Math.sin(a) * far), from.getY(), 8);
            if (spot == null || spot.distance(foe) <= most) continue;
            asked++;
            var path = NavRange.find(c, c.wolf.getPathfinder(), spot);
            Location end = path == null ? null : path.getFinalPoint();
            if (end == null) continue;
            end = end.clone().add(0.5, 0, 0.5);
            // Also half of the way there is a way out.
            if (end.distance(foe) <= most || !Landing.platform(end)) continue;
            most = end.distance(foe) + 4;
            best = end;
        }
        return best;
    }

    /** How far a line passes by this point. */
    static double passes(double x, double z, double ax, double az, double bx, double bz) {
        double dx = bx - ax, dz = bz - az, length = dx * dx + dz * dz;
        double t = length < 1e-6 ? 0 : Math.clamp(((x - ax) * dx + (z - az) * dz) / length, 0, 1);
        return Math.hypot(ax + t * dx - x, az + t * dz - z);
    }

    /** A place out of sight and away from the enemy, on ground that is loaded. Neither it nor the way there is this close to the home. */
    private Location hideout(Location from, Player p, Location home, double berth) {
        World world = from.getWorld();
        Location foe = p.getLocation();
        double bearing = Math.atan2(from.getZ() - foe.getZ(), from.getX() - foe.getX());
        Location best = null;
        double most = -99;
        for (int far : AWAY) {
            for (int i = 0; i < 15; i++) {
                double turn = (i + 1) / 2 * (i % 2 == 0 ? 1 : -1) * Math.PI / 12, a = bearing + turn;
                int x = (int) Math.floor(from.getX() + Math.cos(a) * far), z = (int) Math.floor(from.getZ() + Math.sin(a) * far);
                if (!world.isChunkLoaded(x >> 4, z >> 4)) continue;
                int y = world.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES) + 1;
                Location spot = new Location(world, x + 0.5, y, z + 0.5);
                if (Math.abs(y - from.getY()) > 24 || !Landing.platform(spot) || spot.distance(foe) < far) continue;
                double score = far / 12.0 - Math.abs(turn);
                if (world.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING) + 1 > y) score += 2;
                Location eye = p.getEyeLocation(), head = spot.clone().add(0, 0.7, 0);
                if (world.rayTraceBlocks(eye, head.toVector().subtract(eye.toVector()), eye.distance(head), org.bukkit.FluidCollisionMode.NEVER, true) != null) score += 3;
                if (home != null && home.getWorld() == world) {
                    double astray = home.distance(spot);
                    if (astray < 24) score -= 8;
                    // Whoever follows would find the others.
                    if (berth > 24 && passes(home.getX(), home.getZ(), from.getX(), from.getZ(), spot.getX(), spot.getZ()) < berth) score -= 8;
                    score -= Math.max(0, astray - ASTRAY) / 8;
                }
                for (Player other : world.getNearbyPlayers(spot, SEEN)) if (other != p && other.getGameMode() != GameMode.SPECTATOR) score -= 3;
                if (score > most) {
                    most = score;
                    best = spot;
                }
            }
        }
        return best;
    }

    /** Free places to sit around this one, itself included. */
    static List<Location> seats(Location around, int count, List<Location> taken) {
        List<Location> found = new ArrayList<>(), used = new ArrayList<>(taken);
        for (int ring = 0; ring <= 5 && found.size() < count; ring++) {
            int n = Math.max(1, ring * 5);
            for (int i = 0; i < n && found.size() < count; i++) {
                double a = i * Math.PI * 2 / n;
                for (int up : new int[]{0, 1, -1}) {
                    Location at = around.clone().add(Math.cos(a) * ring * 1.5, up, Math.sin(a) * ring * 1.5);
                    if (used.stream().anyMatch(u -> u.distanceSquared(at) < 1.4 * 1.4) || !Landing.platform(at)) continue;
                    found.add(at);
                    used.add(at);
                    break;
                }
            }
        }
        return found;
    }

    // -------------------------------------------------------------- hiding

    void tick(long now) {
        for (Companion c : this.app.pets.values()) {
            if (c.exile == null) continue;
            if (c.wolf.getTarget() instanceof Player p && hides(c, p.getUniqueId())) c.disengage();
            c.hush(now + 5);
        }
        if (now % 20 != 0) return;
        this.falls.removeIf(f -> now - f.time > FALLEN);
        this.blows.values().removeIf(b -> now - b.time > STRONGEST);
        this.raids.values().removeIf(t -> now - t > FALLEN);
        if (this.app.cfg.wildPack > 0) this.threats(now);
        Map<UUID, List<Companion>> all = new LinkedHashMap<>();
        for (Companion c : List.copyOf(this.app.pets.values())) {
            if (c.exile == null) continue;
            // Trusted in the meantime.
            for (UUID foe : c.exile.foes) if (TrustList.trusted(this.app, c.ownerId, foe)) {
                this.forgive(c.ownerId, foe);
                break;
            }
            // It follows its owner now.
            if (c.sitHome == null && !c.wolf.isSitting() || this.app.cfg.wildPack == 0) this.forgetAll(c);
            else all.computeIfAbsent(c.exile.band, k -> new ArrayList<>()).add(c);
        }
        this.bands.entrySet().removeIf(e -> {
            if (all.containsKey(e.getKey())) return false;
            this.chunks.release(e.getValue());
            return true;
        });
        all.forEach((id, wolves) -> {
            Band band = this.bands.computeIfAbsent(id, k -> new Band());
            this.watch(band, wolves, now);
            if (now % 100 == 0 && wolves.stream().allMatch(m -> m.exile != null)) this.progress(band, wolves);
        });
        this.escort(now);
    }

    /** An enemy this close to a wolf in hiding, or null. */
    Player near(Companion c, double range) {
        if (c.exile == null) return null;
        Player nearest = null;
        Location here = c.wolf.getLocation();
        double limit = range * range;
        for (UUID id : c.exile.foes) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || p.getWorld() != here.getWorld() || !Reputation.actor(p) || this.offering(c, p)) continue;
            double gap = p.getLocation().distanceSquared(here);
            if (gap > limit || c.wolf.isAlliedTo(p) || TrustList.trusted(app, c.ownerId, id)) continue;
            Player owner = c.owner();
            if (owner == null ? PackRelations.onTeam(c.ownerId, p) : owner.isAlliedTo(p) || !owner.canSee(p))
                continue;
            nearest = p;
            limit = gap;
        }
        return nearest;
    }

    private static double square(double value) { return value * value; }

    // Only shorten the retreat on good footing against a melee fighter.
    // A spear or mace can still be a threat with space between the two.
    static double watchRange(double health, boolean stable, Material weapon) {
        return health >= .75 && stable && weapon != Material.MACE && !weapon.name().endsWith("_SPEAR")
                ? 6.75 : 9.5;
    }

    private static double watchRange(Companion c, Player p) {
        Wolf w = c.wolf;
        boolean stable = w.isOnGround() && !w.isInWater() && !w.isInLava() && w.getFireTicks() <= 0;
        return watchRange(w.getHealth() / c.maxHP(), stable, p.getInventory().getItemInMainHand().getType());
    }

    Player pursuer(Companion c) {
        Player p = this.near(c, 13);
        if (p != null && c.errand != null && c.errand.place != null && c.wolf.getHealth() >= .64 * c.maxHP()
                && !PursuitPolicy.ranged(p, c) && c.wolf.getLocation().distanceSquared(p.getLocation()) > square(watchRange(c, p)))
            return null;
        return p != null
                        && (c.wolf.hasLineOfSight(p)
                                || !p.isSneaking() && p.getLocation().distanceSquared(c.wolf.getLocation()) < 25)
                ? p
                : null;
    }

    // Seeing the same enemy injured or stripped of armour can bring an early end to hiding.
    private boolean rematch(List<Companion> wolves, long now) {
        if (wolves.stream().anyMatch(c -> Truce.active(c) || now < c.recallUntil)) return false;
        for (Companion scout : wolves) {
            if (!scout.wolf.isAdult() || scout.wolf.getHealth() < .55 * scout.maxHP()) continue;
            Player p = this.near(scout, 32);
            if (p == null || !p.getWorld().getPVP() || !CombatRules.pvpAllowed(p.getWorld())
                    || !scout.wolf.hasLineOfSight(p) || !this.raider(scout.ownerId, p.getUniqueId(), now))
                continue;
            var grown = wolves.stream().filter(m -> m.wolf.isAdult()).toList();
            var present = grown.stream()
                               .filter(m
                                       -> m.wolf.isValid() && !m.wolf.isDead() && m.wolf.hasAI() && m.wolf.isAware()
                                               && m.ownerId.equals(m.wolf.getOwnerUniqueId())
                                               && m.exile.foes.contains(p.getUniqueId()) && !m.wolf.isAlliedTo(p)
                                               && m.wolf.getWorld() == p.getWorld()
                                               && m.wolf.getHealth() >= .55 * m.maxHP()
                                               && m.wolf.getLocation().distanceSquared(p.getLocation()) <= 32 * 32
                                               && !m.wolf.isLeashed() && !m.wolf.isInsideVehicle() && !m.restricted
                                               && !m.paused && !m.retreating && m.escape == null
                                               && m.wolf.getFireTicks() <= 0 && !m.wolf.isInLava())
                               .toList();
            var able = present.stream().filter(m -> m.wolf.hasLineOfSight(p)).toList();
            if (able.isEmpty()) continue;
            var ready = able.stream().map(Might::body).toList();
            Blow last = this.blows.get(p.getUniqueId());
            var hit = last == null || now - last.time > STRONGEST ? null : new Might.Blow(last.raw, last.arrow);
            double cost =
                    Might.odds(ready, Might.Foe.of(p, p.getHealth() + p.getAbsorptionAmount()), Might.held(p), hit);
            cost *= GuardStrength.opposition(scout, p);
            if (!scout.exile.post.world().equals(p.getWorld().getUID())) continue;
            Location post = scout.exile.post.in(p.getWorld());
            if (!Double.isFinite(cost)
                    || cost * GuardStrength.equipment(p) * GuardStrength.risk(p, scout, post) > .73)
                return false;
            var band = this.bands.get(scout.exile.band);
            if (band == null || grown.stream().anyMatch(m -> m.wolf.getWorld() != p.getWorld())) continue;
            // The first contact was already cheaper on paper than in the
            // exchange. Do not walk straight back into an unchanged fight.
            if (p.getUniqueId().equals(band.droveAway) && now - band.brokeOff < 480 && cost > band.price * .80)
                continue;
            // Visible fighters alone must pass the test. Healthy members
            // that see this scout can follow it home. They still need to
            // acquire their own target. Do not relay around a second corner.
            List<Companion> group = able;
            if (present.size() > able.size() && able.contains(scout) && !PursuitPolicy.ranged(p, scout)) {
                group = new ArrayList<>(able);
                Location signal = scout.wolf.getLocation();
                Set<Companion> visible = new HashSet<>(able);
                for (Companion m : present) {
                    if (visible.contains(m) || !m.ownerId.equals(scout.ownerId)
                            || m.wolf.getHealth() < .65 * m.maxHP()
                            || m.wolf.isInWater() || !m.wolf.isOnGround() || m.motion.airborne()
                            || m.wolf.getLocation().distanceSquared(signal) > 12 * 12
                            || !m.wolf.hasLineOfSight(scout.wolf) || this.near(m, 32) != p) continue;
                    group.add(m);
                }
            }
            this.home(band, group);
            int left = (int) group.stream().filter(m -> m.exile == null).count();
            if (left == 0) return false;
            for (Companion m : wolves) {
                Row row = m.exile;
                if (row == null) continue;
                int need = Math.max(row.need - left, Math.min(row.need, wolves.size() - left));
                if (need != row.need) this.set(m, new Row(row.band, need, row.since, row.extra, row.post, row.foes));
            }
            this.app.combat.request(scout.ownerId);
            return true;
        }
        return false;
    }

    private void watch(Band band, List<Companion> wolves, long now) {
        if (now - band.picked >= 60 && this.rematch(wolves, now)) return;
        if (now - band.picked < AGAIN) return;
        for (Companion c : wolves) {
            Player p = Vendetta.raiding(c) ? null : this.near(c, SEEN);
            if (p == null) continue;
            double gap = p.getLocation().distance(c.wolf.getLocation());
            // One on the run gets away by itself. The others only move when the place is no good any more.
            boolean running = c.errand != null && c.errand.place != null;
            if (running ? band.spot == null || c.errand.place.distance(band.spot) > SEEN || p.getLocation().distance(c.errand.place) > SEEN : gap > FOUND && !p.hasLineOfSight(c.wolf)) continue;
            this.flee(wolves, p, c.exile.need, now);
            return;
        }
    }

    /** Time to go home? */
    static boolean due(int fit, int all, int need, long waited) {
        return fit >= need || waited >= LONGEST || all < 2 && fit == all && waited >= ALONE;
    }

    private void progress(Band band, List<Companion> wolves) {
        // Pups do not grow in a chunk that is not loaded.
        for (Companion c : wolves) if (!c.wolf.isAdult() && c.wolf.isSitting()) this.keep(band, c.wolf.getLocation());
        List<Companion> grown = wolves.stream().filter(c -> c.wolf.isAdult()).toList();
        if (grown.isEmpty()) return;
        Row row = grown.getFirst().exile;
        int fit = 0;
        for (Companion c : grown) {
            if (c.errand != null && (c.errand.place != null || c.errand.raid != null)) return;
        }
        if (row.need <= 1 && grown.stream().allMatch(c -> c.exile.post.near(c.wolf.getLocation(), 3))) {
            // Back from a raid, and at the post already.
            for (Companion c : grown) this.forgetAll(c);
            return;
        }
        for (Companion c : grown) {
            if (c.wolf.getHealth() >= c.maxHP() * FIT) fit++;
        }
        if (due(fit, wolves.size(), row.need, System.currentTimeMillis() - row.since)) this.home(band, grown);
        else band.waited = 0;
    }

    private void keep(Band band, Location at) {
        Roster.Region r = WildChunks.region(at);
        if (!band.held.contains(r) && this.chunks.hold(band, r)) band.held.add(r);
    }

    private void home(Band band, List<Companion> grown) {
        boolean ready = true;
        for (Companion c : grown) {
            World world = Bukkit.getWorld(c.exile.post.world());
            if (world != c.wolf.getWorld()) continue;
            Location post = c.exile.post.in(world);
            this.keep(band, post);
            ready &= world.isChunkLoaded(post.getBlockX() >> 4, post.getBlockZ() >> 4);
        }
        // The ground around the posts has to be there before anybody is given a place on it.
        if (!ready && ++band.waited <= 10) return;
        List<Location> taken = new ArrayList<>();
        for (Companion c : this.app.pets.values()) {
            Location at = c.exile == null && c.wolf.getWorld() == grown.getFirst().wolf.getWorld() ? Reputation.station(c) : null;
            if (at != null) taken.add(at);
        }
        for (boolean extra : new boolean[]{false, true}) for (Companion c : grown) {
            if (c.exile == null || c.exile.extra != extra) continue;
            Losses.Post post = c.exile.post;
            if (extra) {
                // First the posts of those who died here.
                List<Losses.Post> empty = this.losses.near(c.ownerId, post.in(c.wolf.getWorld()), HOUSEHOLD);
                if (!empty.isEmpty()) {
                    post = empty.getFirst();
                    this.losses.remove(post);
                }
            }
            Location seat = post.in(c.wolf.getWorld());
            if (taken.stream().anyMatch(t -> t.getWorld() == seat.getWorld() && t.distanceSquared(seat) < 1)) {
                List<Location> free = seats(seat, 1, taken);
                if (!free.isEmpty()) seat.set(free.getFirst().getX(), free.getFirst().getY(), free.getFirst().getZ());
            }
            taken.add(seat);
            this.app.wild.sit(c.wolf, false);
            if (c.wolf.isSitting()) continue;
            c.setSitHome(seat);
            if (c.errand != null) this.app.wild.finish(c);
            this.forgetAll(c);
            this.walkers.put(c, this.app.time + WALK);
        }
        band.waited = 0;
    }

    /** The chunk under a wolf on its way stays loaded, whether or not a player is near. */
    private void escort(long now) {
        this.walkers.entrySet().removeIf(e -> {
            Companion c = e.getKey();
            this.chunks.release(c);
            if (!c.wolf.isValid() || c.wolf.isSitting() || now > e.getValue()) return true;
            this.chunks.hold(c, WildChunks.region(c.wolf.getLocation()));
            return false;
        });
    }

    private void dismiss(Companion c) {
        Location post = c.exile.post.in(c.wolf.getWorld());
        if (c.exile.post.world().equals(c.wolf.getWorld().getUID()) && c.wolf.isAdult() && Reputation.station(c) != null) {
            this.app.wild.sit(c.wolf, false);
            if (!c.wolf.isSitting()) c.setSitHome(post);
        }
        this.forgetAll(c);
    }

    /** The setting was switched off. */
    void stop() {
        for (Companion c : List.copyOf(this.app.pets.values())) {
            if (c.exile != null) this.dismiss(c);
        }
        for (Companion c : this.walkers.keySet()) this.chunks.release(c);
        for (Band b : this.bands.values()) this.chunks.release(b);
        this.walkers.clear();
        this.bands.clear();
        this.raids.clear();
        this.blows.clear();
        this.falls.clear();
    }
}
