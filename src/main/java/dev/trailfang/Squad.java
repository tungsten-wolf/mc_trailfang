package dev.trailfang;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/**
 * Guards of one owner that were seated side by side. They get up together, go for the same opponent, wait
 * for each other on the way and go home together. Only the seats decide who belongs to whom, so a team stays
 * the same while its wolves are away from them, and nothing has to be stored.
 *
 * <p>A grudge, a bite timer or a wound still belongs to one wolf. A hurt wolf stays behind or withdraws alone.
 */
final class Squad {
    /** Seats this close belong together, as long as the whole team fits into the span. */
    static final double LINK = 8, SPAN = 16;
    private static final double FLOOR = 4.5;
    /** Waiting for the others: only this far from the opponent, for this many ticks after setting out. */
    private static final double APART = 8, BEHIND = 2, LOST = 14;
    private static final int WAIT = 60;
    /** Speed attribute of a wolf that waits. It trots at about half the pace of the others. */
    static final double TROT = -.15;
    /** Someone who strikes a wolf from this close is its own business, whatever the team is after. */
    private static final double CLOSE = 5;
    private static final int STRUCK = 40;

    private static TrailFang app;
    private static long built = Long.MIN_VALUE;
    private static Map<Companion, Squad> squads = new HashMap<>();
    private static final Map<Player, Trace> traces = new WeakHashMap<>();

    final List<Companion> members = new ArrayList<>();
    private long chosen = Long.MIN_VALUE;
    private UUID focus;

    /** Where an opponent was a moment ago. The server does not know the speed of a player. */
    private static final class Trace {
        Location at, before;
        long since;
    }

    private Squad() {}

    static void clear() {
        app = null;
        squads = new HashMap<>();
        traces.clear();
    }

    static boolean linked(Location a, Location b) {
        return a.getWorld() == b.getWorld() && Math.abs(a.getY() - b.getY()) <= FLOOR && a.distanceSquared(b) <= LINK * LINK;
    }

    /**
     * The closest seats first, and never a team wider than the span. A row of guards along a wall is
     * several teams, not one that empties the whole wall. Returns the number of the team of each seat.
     */
    static int[] group(List<Location> seats) {
        int n = seats.size();
        int[] team = new int[n];
        record Pair(int a, int b, double gap) {}
        List<Pair> pairs = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            team[i] = i;
            for (int j = 0; j < i; j++)
                if (linked(seats.get(i), seats.get(j))) pairs.add(new Pair(j, i, seats.get(i).distanceSquared(seats.get(j))));
        }
        pairs.sort(java.util.Comparator.comparingDouble(Pair::gap));
        for (Pair p : pairs) {
            int a = team[p.a], b = team[p.b];
            if (a == b) continue;
            boolean fits = true;
            for (int i = 0; i < n && fits; i++) for (int j = 0; j < n && fits; j++)
                if (team[i] == a && team[j] == b) fits = seats.get(i).distanceSquared(seats.get(j)) <= SPAN * SPAN;
            if (fits) for (int i = 0; i < n; i++) if (team[i] == b) team[i] = a;
        }
        return team;
    }

    private static boolean on(Companion c) {
        return c.app.cfg != null && c.app.cfg.squads;
    }

    private static void build(TrailFang now) {
        app = now;
        built = now.time;
        squads = new HashMap<>();
        Map<UUID, List<Companion>> guards = new HashMap<>();
        for (Companion c : now.pets.values())
            if (c.wolf.isValid() && !c.wolf.isDead() && c.wolf.isAdult() && !c.wolf.isLeashed() && !c.wolf.isInsideVehicle() && Reputation.station(c) != null)
                guards.computeIfAbsent(c.ownerId, k -> new ArrayList<>()).add(c);
        for (List<Companion> own : guards.values()) {
            // The same teams whatever order the wolves were loaded in.
            own.sort(java.util.Comparator.comparing(c -> c.wolf.getUniqueId()));
            int[] team = group(own.stream().map(Reputation::station).toList());
            Map<Integer, Squad> made = new HashMap<>();
            for (int i = 0; i < team.length; i++) {
                Squad s = made.computeIfAbsent(team[i], k -> new Squad());
                s.members.add(own.get(i));
                squads.put(own.get(i), s);
            }
        }
    }

    /** The team of a guard. A wolf without a seat is alone. */
    static Squad of(Companion c) {
        if (app != c.app || built != c.app.time) build(c.app);
        Squad s = squads.get(c);
        if (s != null) return s;
        s = new Squad();
        s.members.add(c);
        return s;
    }

    /** Whether two guards share the limits of a pursuit. */
    static boolean together(Companion c, Location home, Companion mate, Location post) {
        return on(c) ? of(c).members.contains(mate) : post.getWorld() == home.getWorld() && post.distanceSquared(home) <= 64;
    }

    boolean has(UUID wolf) {
        for (Companion m : this.members) if (m.wolf.getUniqueId().equals(wolf)) return true;
        return false;
    }

    /** The household has turned on a visitor. The whole team of the wolf that was sent goes, also those that saw nothing. */
    static void enlist(Companion c, Player p) {
        if (!on(c)) return;
        for (Companion m : of(c).members)
            if (m != c && !m.grudge.foes.contains(p.getUniqueId()) && Reputation.guard(m, p)) m.makeHostile(p.getUniqueId());
    }

    /** Once a tick, before the wolves decide. One that has set out takes the seated ones of its team along. */
    static void tick(TrailFang now) {
        if (now.cfg == null || !now.cfg.squads) return;
        traces.keySet().removeIf(p -> !p.isOnline());
        List<Companion> out = new ArrayList<>();
        for (Companion c : now.pets.values())
            if (c.sitHome != null && c.wolf.getTarget() instanceof Player p && PursuitPolicy.chasing(c, p) && c.grudge.foes.contains(p.getUniqueId())) out.add(c);
        for (Companion c : out) {
            Player p = (Player) c.wolf.getTarget();
            trace(p, now.time);
            if (!CombatRules.pvpAllowed(p.getWorld())) continue;
            // Within a quarter of a second, but not all in one tick. Wolves that set off in step reach the same place at once.
            for (Companion m : of(c).members) if (m != c && m.wolf.isSitting() && (now.time + m.wolf.getEntityId()) % 5 == 0 && joins(m, p)) {
                m.leavePost(now.time);
                if (m.wolf.isSitting()) continue;
                m.focus = p.getUniqueId();
                m.focusUntil = now.time + 12;
                m.wolf.setTarget(p);
            }
        }
    }

    private static boolean joins(Companion m, Player p) {
        if (m.patrol != null) return false; // the outing staggers its own departures
        if (m.wolf.getLocation().distanceSquared(p.getLocation()) > Companion.SENTRY_SIGHT_RADIUS * Companion.SENTRY_SIGHT_RADIUS
                && of(m).members.stream().anyMatch(c -> GuardPatrol.range(c, p) > 0)) return false;
        double range = PursuitPolicy.limit(m, p) - PursuitPolicy.SLACK;
        return m.grudge.foes.contains(p.getUniqueId()) && Reputation.guard(m, p) && m.app.time >= m.recallUntil
            && !Rules.sentryRetreat(m.retreating, m.wolf.getHealth() / m.maxHP(), m.app.cfg.retreat, m.bag.hasFood())
            && m.wolf.getLocation().distanceSquared(p.getLocation()) <= range * range;
    }

    /** The opponent that the whole team goes for, out of those this wolf may go for. */
    static Player choose(Companion c, List<Player> legal, Player own) {
        if (own == null || legal.size() < 2 || !on(c)) return own;
        Squad s = of(c);
        if (s.members.size() < 2 || struck(c, own)) return own;
        if (s.chosen != c.app.time) {
            s.chosen = c.app.time;
            s.focus = null;
            double best = Double.NEGATIVE_INFINITY;
            for (Player p : legal) {
                double score = 0;
                for (Companion m : s.members)
                    if (m.sitHome != null && m.canFight() && m.grudge.foes.contains(p.getUniqueId()) && m.wolf.getWorld() == p.getWorld())
                        score += Pack.score(m, p, m.wolf.getLocation().distance(p.getLocation()));
                if (score > best) {
                    best = score;
                    s.focus = p.getUniqueId();
                }
            }
        }
        for (Player p : legal) if (p.getUniqueId().equals(s.focus)) return p;
        return own;
    }

    private static boolean struck(Companion c, Player p) {
        Pack.State s = Pack.data.get(c);
        Pack.History h = s == null ? null : s.enemies.get(p.getUniqueId());
        return h != null && c.app.time - h.direct <= STRUCK && c.wolf.getLocation().distanceSquared(p.getLocation()) <= CLOSE * CLOSE;
    }

    private static void trace(Player p, long now) {
        Trace t = traces.computeIfAbsent(p, k -> new Trace());
        if (t.at != null && now - t.since < 10) return;
        t.before = t.at != null && now - t.since <= 20 ? t.at : null;
        t.at = p.getLocation();
        t.since = now;
    }

    /** Whether the opponent gets away from a wolf here at more than a slow walk. */
    private static boolean leaving(Player p, Location here) {
        Trace t = traces.get(p);
        return t == null || t.before == null || t.before.getWorld() != here.getWorld()
            || Math.sqrt(OwnerIntent.horizontalSquared(t.at, here)) - Math.sqrt(OwnerIntent.horizontalSquared(t.before, here)) > .8;
    }

    /**
     * Whether this wolf is ahead of its team and slows down, so that they arrive together. It never stands
     * still, and it stops waiting when a fight has begun, the opponent runs or shoots, or time is up.
     */
    static boolean waits(Companion c) {
        if (c.sitHome == null || !on(c) || !(c.wolf.getTarget() instanceof Player p) || !PursuitPolicy.chasing(c, p)) return false;
        Pack.State s = Pack.data.get(c);
        long now = c.app.time;
        if (s == null || !p.getUniqueId().equals(s.foe) || now - s.started > WAIT) return false;
        Location here = c.wolf.getLocation(), at = p.getLocation();
        double gap = here.distance(at);
        if (gap <= APART) return false;
        Squad team = of(c);
        if (team.members.size() < 2 || PursuitPolicy.ranged(p, c) || leaving(p, here)) return false;
        boolean behind = false;
        for (Companion m : team.members) {
            Pack.State other = Pack.data.get(m);
            Pack.History h = other == null ? null : other.enemies.get(p.getUniqueId());
            if (h != null && now - Math.max(h.direct, h.ownBite) <= WAIT) return false;
            if (m == c || !PursuitPolicy.chasing(m, p)) continue;
            double far = m.wolf.getLocation().distance(at) - gap;
            if (gap + far <= APART) return false;
            behind |= far > BEHIND && far < LOST;
        }
        return behind;
    }
}
