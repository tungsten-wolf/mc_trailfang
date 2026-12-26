package dev.trailfang;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/**
 * Everybody goes after an opponent for the first forty blocks. Someone who only keeps running from
 * there is no danger to the post any more, but the guards that run after it leave the post open to
 * the next one. So one team sees it off if another team guards the same place, and everybody else goes back.
 * Nobody is sent out alone: with a single team, all of it goes back. (Without teams, one wolf sees it off.)
 * A guard that is alone goes no farther either. Someone who strikes on the way back is fighting, not
 * running: then they stay together, and nobody is left alone with the weapon.
 * They also stay together after someone with only a few hearts left.
 */
final class Lure {
    /** Guards that stay fight no farther from their post than this. */
    static final int STAY = 40;
    /** Posts this close together guard the same place. */
    private static final int NEAR = 16;
    /** From here on, and with this much ground gained over a while, somebody is leaving. */
    private static final double OUT = 36, GAINED = 5;
    private static final int SPAN = 60, STEP = 10;
    /** It comes back, or the owner is hit: everybody fights again. */
    private static final double BACK = 32;
    private static final int FORGET = 1200;
    private static final double WEAK = 8, CLOSE = 20;

    private static final Map<Player, Map<UUID, Lure>> known = new WeakHashMap<>();

    private final double[] gaps = new double[SPAN / STEP + 1];
    private int filled;
    private long sampled = -9999, seen = -9999;
    private boolean on;
    /** The one that goes after it, and with it the team of that wolf. */
    private UUID follower;

    static void clear() {
        known.clear();
    }

    /** Whether this guard leaves the opponent to somebody else once it is out. */
    static boolean stays(Companion c, Player p) {
        if (c.sitHome == null || !c.app.cfg.lure) return false;
        var byOwner = known.get(p);
        Lure lure = byOwner == null ? null : byOwner.get(c.ownerId);
        if (lure == null || !lure.on || lure.follower != null && (c.app.cfg.squads ? Squad.of(c).has(lure.follower) : c.wolf.getUniqueId().equals(lure.follower))) return false;
        if (beaten(p.getHealth(), c.wolf.getLocation(), p.getLocation())) return false;
        if (c.app.cfg.squads)
            for (Companion m : Squad.of(c).members)
                if (m != c && PursuitPolicy.chasing(m, p) && beaten(p.getHealth(), m.wolf.getLocation(), p.getLocation())) return false;
        return true;
    }

    /** Someone who runs off with his last hearts eats behind the next hill and comes back whole. Whoever is close to him stays close. */
    static boolean beaten(double health, Location wolf, Location foe) {
        return health <= WEAK && wolf.getWorld() == foe.getWorld() && wolf.toVector().distanceSquared(foe.toVector()) <= CLOSE * CLOSE;
    }

    /** Distances from the post, one every ten ticks, the newest last. */
    static boolean leaving(double[] gaps, int filled) {
        return filled == gaps.length && gaps[filled - 1] > OUT && gaps[filled - 1] - gaps[0] >= GAINED;
    }

    private void sample(double gap, long now) {
        if (now - this.sampled < STEP) return;
        if (now - this.sampled > 2 * STEP) this.filled = 0;
        this.sampled = now;
        if (this.filled == this.gaps.length) {
            System.arraycopy(this.gaps, 1, this.gaps, 0, this.gaps.length - 1);
            this.filled--;
        }
        this.gaps[this.filled++] = gap;
    }

    static void afterTick(TrailFang app) {
        long now = app.time;
        if (!app.cfg.lure) {
            known.clear();
            return;
        }
        Map<Player, Map<UUID, List<Companion>>> chased = new HashMap<>();
        for (Companion c : app.pets.values())
            if (c.sitHome != null && c.wolf.getTarget() instanceof Player p && c.sitHome.getWorld() == p.getWorld() && PursuitPolicy.chasing(c, p))
                chased.computeIfAbsent(p, k -> new HashMap<>()).computeIfAbsent(c.ownerId, k -> new ArrayList<>()).add(c);
        chased.forEach((p, byOwner) -> byOwner.forEach((owner, guards) ->
            known.computeIfAbsent(p, k -> new HashMap<>()).computeIfAbsent(owner, k -> new Lure()).look(app, p, guards, now)));
        for (var entry : known.entrySet()) {
            Player p = entry.getKey();
            entry.getValue().entrySet().removeIf(e -> now - e.getValue().seen > FORGET || now < e.getValue().seen
                || e.getValue().on && e.getValue().over(app, p, e.getKey(), now));
        }
        known.values().removeIf(Map::isEmpty);
    }

    /** When the opponent last hit one of these. */
    private static long blow(List<Companion> guards, Player p) {
        long last = -9999;
        for (Companion c : guards) {
            Pack.State s = Pack.data.get(c);
            Pack.History h = s == null ? null : s.enemies.get(p.getUniqueId());
            if (h != null) last = Math.max(last, h.direct);
        }
        return last;
    }

    private void look(TrailFang app, Player p, List<Companion> guards, long now) {
        this.seen = now;
        if (this.on) {
            // Hit out there all alone. It comes back as well.
            if (this.follower != null && now - blow(guards, p) <= 2) this.follower = null;
            return;
        }
        Location at = p.getLocation();
        double gap = Double.MAX_VALUE;
        for (Companion c : guards) gap = Math.min(gap, Math.sqrt(c.sitHome.distanceSquared(at)));
        this.sample(gap, now);
        if (now - blow(guards, p) <= SPAN || !leaving(this.gaps, this.filled) || PursuitPolicy.shots().active(p.getUniqueId(), guards.getFirst().ownerId)) return;
        this.on = true;
        this.follower = null;
        // The one that is closest to it anyway, if that leaves anybody at the post.
        Companion first = null;
        for (Companion c : guards)
            if (first == null || c.wolf.getLocation().distanceSquared(at) < first.wolf.getLocation().distanceSquared(at)) first = c;
        for (Companion c : app.pets.values())
            if (c != first && c.ownerId.equals(first.ownerId) && remains(c, first.sitHome)
                && (!app.cfg.squads || !Squad.of(first).members.contains(c))) {
                this.follower = first.wolf.getUniqueId();
                break;
            }
    }

    /** Whether this guard can look after the place. Another team may still be sitting there, one of the same team is up. */
    private static boolean remains(Companion c, Location home) {
        Location post = c.app.cfg.squads ? Reputation.station(c) : c.sitHome;
        return post != null && post.getWorld() == home.getWorld() && post.distanceSquared(home) <= NEAR * NEAR
            && (c.canFight() || c.app.cfg.squads && c.wolf.isSitting());
    }

    private boolean over(TrailFang app, Player p, UUID owner, long now) {
        if (!p.isOnline() || p.isDead() || PursuitPolicy.shots().active(p.getUniqueId(), owner)) return true;
        Location at = p.getLocation();
        for (Companion c : app.pets.values()) {
            if (c.sitHome == null || !c.ownerId.equals(owner) || c.sitHome.getWorld() != at.getWorld()) continue;
            if (c.sitHome.distanceSquared(at) < BACK * BACK && c.grudge.foes.contains(p.getUniqueId())) return true;
        }
        return false;
    }
}
