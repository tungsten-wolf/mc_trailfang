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
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

/**
 * Wild guards that would all be killed run, hide and come back when there are enough of them.
 *
 * <p>They leave their posts only when the fight cannot be won and has already cost blood, and never while their
 * owner is near. In hiding they make no sound, bite nobody they ran from and move on when they are found. They
 * hunt and breed there like any other camp of {@link Wild}, until they could face that player. Then every wolf
 * returns to its own post, and is that player's enemy again. A post is not left empty for ever: after a while
 * they return as they are.
 */
final class Exile {
    /** What a wolf in hiding keeps in mind. */
    record Row(UUID band, int need, long since, boolean extra, Losses.Post post, Set<UUID> foes) {
        String encode() {
            return this.band + " " + this.need + " " + this.since + " " + this.extra + " "
                + this.foes.stream().map(UUID::toString).collect(Collectors.joining(",")) + " " + this.post.encode();
        }

        static Row decode(String raw) {
            String[] a = raw.split(" ", 6);
            if (a.length != 6) throw new IllegalArgumentException();
            Set<UUID> foes = new LinkedHashSet<>();
            for (String id : a[4].split(",")) foes.add(UUID.fromString(id));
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
    /** Milliseconds, so that a restart does not begin the time again. */
    static final long LONGEST = 60 * 60_000L, ALONE = 20 * 60_000L;
    private static final double HOUSEHOLD = 32, OWNER = 48, SEEN = 24, FOUND = 10;
    private static final int AGAIN = 100, WALK = 2400;
    private static final int[] AWAY = {72, 56, 40, 28};

    private static final class Band {
        Location spot;
        long picked = -1000;
        int waited;
        final Set<Roster.Region> held = new HashSet<>();
    }

    private record Fall(UUID owner, Location at, long time) {}
    private record Blow(double damage, long time) {}

    private final TrailFang app;
    private final WildChunks chunks;
    private final Losses losses;
    private final NamespacedKey key;
    private final Map<UUID, Band> bands = new HashMap<>();
    private final List<Fall> falls = new ArrayList<>();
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

    void struck(Player foe, double damage) {
        this.blows.merge(foe.getUniqueId(), new Blow(damage, this.app.time), (a, b) -> new Blow(Math.max(a.damage, b.damage), b.time));
    }

    // -------------------------------------------------------------- who is too strong

    /** Bites this opponent survives for each blow that the pack survives. */
    static double odds(double bites, double blow, double packHealth) {
        return bites / Math.max(1, packHealth / Math.max(0.5, blow));
    }

    /** How many healthy wolves are a match for it. */
    static int need(double bites, double blow, double wolfHealth, int most) {
        return (int) Math.clamp(Math.ceil(bites * Math.max(0.5, blow) / (wolfHealth * EVEN)), 2, Math.max(2, most));
    }

    private static double stat(LivingEntity e, Attribute type) {
        var value = e.getAttribute(type);
        return value == null ? 0 : value.getValue();
    }

    private static double bite(Companion c, Player p) {
        double guard = 0;
        for (ItemStack piece : p.getInventory().getArmorContents()) if (piece != null) guard += piece.getEnchantmentLevel(Enchantment.PROTECTION);
        return Math.max(0.05, Armor.afterArmor(CombatRules.estimatedHit(c), stat(p, Attribute.ARMOR), stat(p, Attribute.ARMOR_TOUGHNESS)) * (1 - 0.04 * Math.min(20, guard)));
    }

    /** The hardest blow seen lately, whatever it holds now. */
    private double blow(Companion c, Player p) {
        int edge = p.getInventory().getItemInMainHand().getEnchantmentLevel(Enchantment.SHARPNESS);
        double now = Armor.afterArmor(Math.max(1, stat(p, Attribute.ATTACK_DAMAGE)) + (edge > 0 ? 0.5 * edge + 0.5 : 0),
            stat(c.wolf, Attribute.ARMOR), stat(c.wolf, Attribute.ARMOR_TOUGHNESS));
        Blow seen = this.blows.get(p.getUniqueId());
        return seen == null ? now : Math.max(now, seen.damage);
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
            if (seen.contains(c) || c.sitHome == null || this.app.dummies.isDummy(c.ownerId) || !(c.wolf.getTarget() instanceof Player p)
                || p.getUniqueId().equals(c.ownerId) || c.sitHome.getWorld() != c.wolf.getWorld()) continue;
            List<Companion> all = this.household(c, c.sitHome);
            seen.addAll(all);
            List<Companion> grown = all.stream().filter(m -> m.wolf.isAdult()).toList();
            if (grown.isEmpty() || grown.stream().anyMatch(this::ownerNear)) continue;
            double health = 0, full = 0;
            for (Companion m : grown) {
                health += m.wolf.getHealth() + m.wolf.getAbsorptionAmount();
                full += m.maxHP();
            }
            double bite = bite(c, p), blow = this.blow(c, p);
            if (odds((p.getHealth() + p.getAbsorptionAmount()) / bite, blow, health) <= HOPELESS) continue;
            boolean fallen = this.falls.stream().anyMatch(f -> f.owner.equals(c.ownerId) && f.at.getWorld() == c.sitHome.getWorld() && f.at.distance(c.sitHome) <= HOUSEHOLD * 2);
            if (!fallen && health > full * BLED) continue;
            int need = need(stat(p, Attribute.MAX_HEALTH) / bite, blow, full / grown.size(), this.app.cfg.wildPack);
            this.flee(all, p, need, now);
        }
    }

    // -------------------------------------------------------------- running

    private void flee(List<Companion> all, Player p, int need, long now) {
        Companion first = all.getFirst();
        UUID id = first.exile == null ? UUID.randomUUID() : first.exile.band;
        Band band = this.bands.computeIfAbsent(id, k -> new Band());
        if (now - band.picked < AGAIN) return;
        Location spot = this.hideout(first.wolf.getLocation(), p, first.sitHome);
        if (spot == null) {
            // Nowhere to go. Then they fight on.
            if (first.exile == null) this.bands.remove(id);
            else band.picked = now;
            return;
        }
        for (Companion c : all) {
            Losses.Post heir = this.app.wild.inheritance(c.wolf);
            Location post = Reputation.station(c);
            Set<UUID> foes = new LinkedHashSet<>(c.exile == null ? Set.of() : c.exile.foes);
            foes.add(p.getUniqueId());
            Row old = c.exile;
            this.set(c, old != null ? new Row(id, Math.max(need, old.need), old.since, old.extra, old.post, Set.copyOf(foes))
                : new Row(id, need, System.currentTimeMillis(), false,
                    heir != null ? heir : Losses.Post.at(c.ownerId, post, SitLevel.of(c.wolf) == SitLevel.POST), Set.copyOf(foes)));
            if (c.grudge.foes.remove(p.getUniqueId())) c.saveGrudge();
        }
        this.move(band, all, spot, now);
    }

    private void move(Band band, List<Companion> all, Location spot, long now) {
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
            this.walkers.put(c, now + WALK);
        }
    }

    /** Every tick, for a wolf that runs. */
    void run(Companion c, long now) {
        Errand e = c.errand;
        double gap = c.wolf.getLocation().distance(e.place);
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

    /** A place out of sight and away from the enemy, on ground that is loaded. */
    private Location hideout(Location from, Player p, Location home) {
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
                if (home != null && home.getWorld() == world && home.distance(spot) < 24) score -= 3;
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
        this.blows.values().removeIf(b -> now - b.time > FALLEN);
        if (this.app.cfg.wildPack > 0) this.threats(now);
        Map<UUID, List<Companion>> all = new LinkedHashMap<>();
        for (Companion c : List.copyOf(this.app.pets.values())) {
            if (c.exile == null) continue;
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
            if (now % 100 == 0) this.progress(band, wolves);
        });
        this.escort(now);
    }

    /** An enemy this close to a wolf in hiding, or null. */
    Player near(Companion c, double range) {
        if (c.exile == null) return null;
        for (UUID id : c.exile.foes) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && Reputation.actor(p) && p.getWorld() == c.wolf.getWorld() && p.getLocation().distanceSquared(c.wolf.getLocation()) <= range * range) return p;
        }
        return null;
    }

    private void watch(Band band, List<Companion> wolves, long now) {
        if (now - band.picked < AGAIN) return;
        for (Companion c : wolves) {
            Player p = this.near(c, SEEN);
            if (p == null) continue;
            double gap = p.getLocation().distance(c.wolf.getLocation());
            boolean running = c.errand != null && c.errand.place != null;
            // On the run only somebody who stands in the way matters.
            if (running ? gap > FOUND || p.getLocation().distance(c.errand.place) > c.wolf.getLocation().distance(c.errand.place) : gap > FOUND && !p.hasLineOfSight(c.wolf)) continue;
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
            if (c.errand != null && c.errand.place != null) return;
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
            if (post.posted()) SitLevel.post(c.wolf);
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
    }
}
