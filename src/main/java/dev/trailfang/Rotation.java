package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/** Let fresh sentries take the next opening while the rest spread along the escape route.
 * One plan is shared by a single owner and the actual enemy. No changes to attack timing. */
final class Rotation {
    private record Post(int rank, int size, double bearing, boolean careful) {}
    private Map<UUID, Post> posts = Map.of();
    private long review = -1;
    private boolean wading, wetFront;
    private int rivals;
    private Causeway lane;
    private record Entry(UUID id, double angle, double score, Might.Body body) {}

    void plan(List<Companion> pack, Pack.Role role, Player p, Location target, Vector front, long now) {
        if (pack.size() < 5 || !pack.getFirst().app.cfg.concert || !pack.getFirst().app.cfg.squads
                || !Concert.blade(p)) {
            posts = Map.of();
            review = now;
            return;
        }
        if (now < review) return;
        review = now + 6;
        var pour = pack.getFirst().app.hazards.recentWater(p.getUniqueId(), now);
        wading = pour != null && pour.at().getWorld() == target.getWorld() && pour.at().distanceSquared(target) < 121
                && Spill.water(pour.at()) && !Puddle.deep(p);
        wetFront = wading
                || pour != null && pour.at().getWorld() == target.getWorld()
                        && pour.at().distanceSquared(target) < 225 && now - pour.tick() <= 105
                || p.isInWater();
        // A guard never counts the reserves of another post. The squad map only
        // lives for this pass, so a saved formation never pins an unloaded wolf.
        Map<Squad, List<Entry>> teams = new HashMap<>();
        for (Companion c : pack) {
            var w = c.wolf;
            if (c.sitHome == null || !w.hasLineOfSight(p) || w.isLeashed() || w.isInWater() && !wading
                    || c.exile != null || c.restricted)
                continue;
            Location a = w.getLocation();
            double dx = a.getX() - target.getX(), dz = a.getZ() - target.getZ(), d = Math.max(.1, Math.hypot(dx, dz));
            if (d > 11.5 || Math.abs(a.getY() - target.getY()) > 1.1) continue;
            double dot = (dx * front.getX() + dz * front.getZ()) / d;
            UUID id = w.getUniqueId();
            double cool = Math.max(0, c.nextAttack - now - Math.max(0, d - 1.7) * 3.4);
            double cost = d + Math.max(0, dot) * 1.9 + cool * .28 + Math.max(0, .8 - w.getHealth() / c.maxHP()) * 9;
            if (wading) {
                cost += Math.max(0, .74 - w.getHealth() / c.maxHP()) * 9;
                if (w.isInWater() && d > 4) cost += 1;
                double closing = dx * role.drift.x + dz * role.drift.z;
                cost -= Math.clamp(closing * 1.8, -1.4, 1.4);
            }
            Post old = posts.get(id);
            if (old != null && old.rank < 0) cost -= 1.4;
            if (now - Pack.state(c).enemy(p.getUniqueId()).direct < 12) cost += 2.25;
            teams.computeIfAbsent(Squad.of(c), k -> new ArrayList<>())
                    .add(new Entry(id, Math.atan2(dz, dx), cost, Might.body(c)));
        }
        posts = new HashMap<>();
        if (teams.isEmpty()) return;
        rivals = role.siege.toll.escorts(now);
        lane = wading ? null : Causeway.find(target);
        var foe = Might.Foe.of(p, p.getHealth() + p.getAbsorptionAmount());
        var sword = Might.held(p);
        for (List<Entry> ready : teams.values())
            if (ready.size() >= 5) {
                boolean careful = pack.getFirst().app.cfg.guardSkirmish
                        && Might.odds(ready.stream().map(Entry::body).toList(), foe, sword, null) > 1.18;
                assign(ready, role.berth.on(now) || ready.size() >= 7 && rivals >= 3, careful);
            }
    }

    private void assign(List<Entry> ready, boolean cuts, boolean careful) {
        int n = ready.size();
        int first = careful                           ? 1
                : cuts || lane != null && lane.drop() ? 2
                : wetFront                            ? Math.min(8, 2 + n / 2)
                                                      : Math.min(5, 2 + n / 4);
        List<Entry> chosen = new ArrayList<>();
        while (chosen.size() < first) {
            Entry next = null;
            double low = Double.POSITIVE_INFINITY;
            for (Entry candidate : ready) {
                if (chosen.contains(candidate)) continue;
                double price = candidate.score;
                for (Entry v : chosen)
                    price += Math.max(0, 1.32 - PvpTactics.angleDiff(v.angle, candidate.angle)) * (cuts ? 6 : 2);
                if (price < low) {
                    low = price;
                    next = candidate;
                }
            }
            if (next == null) break;
            posts.put(next.id, new Post(-1 - chosen.size(), n, 0, careful));
            chosen.add(next);
        }
        ready.removeAll(chosen);
        if (ready.isEmpty()) return;
        ready.sort(Comparator.comparingDouble(Entry::angle));
        double spacing = Math.PI * 2 / ready.size();
        double x = 0, z = 0;
        for (int i = 0; i < ready.size(); i++) {
            Entry e = ready.get(i);
            x += Math.cos(e.angle - i * spacing);
            z += Math.sin(e.angle - i * spacing);
        }
        double start = Math.atan2(z, x);
        for (int i = 0; i < ready.size(); i++)
            posts.put(ready.get(i).id, new Post(i, n, start + i * spacing, careful));
    }

    static boolean approaching(Pack.Role role, Location home, Location foe) {
        double dx = home.getX() - foe.getX(), dz = home.getZ() - foe.getZ();
        return dx * role.drift.x + dz * role.drift.z > .047 * Math.hypot(dx, dz);
    }

    // Two converging approaches can force the player to turn. A line of wolves
    // behind one another is still one approach, regardless of pack size.
    boolean converging(Companion c, Pack.Role role, Location a, Location b, double d, long now) {
        if (!wading || now > review + 1 || d > 4.8 || posts.isEmpty()) return false;
        double x = a.getX() - b.getX(), z = a.getZ() - b.getZ();
        for (var m : role.positions) {
            if (!posts.containsKey(m.id()) || m.id().equals(c.wolf.getUniqueId())) continue;
            double dx = m.at().getX() - b.getX(), dz = m.at().getZ() - b.getZ();
            double len = dx * dx + dz * dz;
            if (len < 3.5 * 3.5 && x * dx + z * dz < .3 * Math.sqrt(len) * d) return true;
        }
        return false;
    }

    boolean enough(Companion c, long now) {
        if (!wading || now > review + 1) return false;
        Post post = posts.get(c.wolf.getUniqueId());
        return post != null && !post.careful;
    }

    // Two reserves stay on the way back to a nearby handler. They can be
    // farther from the enemy than the other wolves and still intercept first.
    int shield(Companion c, long now) {
        if (!wading || now > review + 1) return 0;
        Post post = posts.get(c.wolf.getUniqueId());
        return post == null || post.rank < 0 || post.rank > 1 || post.size >= 9 ? 0 : post.rank == 0 ? 1 : -1;
    }

    // Keep some sentries on dry ground instead of committing the whole pack to a delayed crossing.
    int ford(Companion c, long now) {
        if (!wading || now > review + 1 || posts.size() < 5) return 0;
        Post post = posts.get(c.wolf.getUniqueId());
        return post == null ? 0 : post.rank < 0 ? post.size : -post.size;
    }

    static final class Step {
        private Location goal;
        private long sent = -3;

        void track(Pack.State s, Location to, long t) {
            s.goal = goal = to;
            sent = t;
        }

        void carry(Companion c, Pack.State s, Player p, long now) {
            if (now != sent + 1 || goal == null || s.goal != goal || c.wolf.getTarget() != p || c.escape != null
                    || c.kite != null || !c.wolf.isOnGround() || c.wolf.isInWater() || !c.canFight()
                    || c.wolf.getFireTicks() > 0 || c.wolf.getPathfinder().hasPath()
                    || goal.getWorld() != c.wolf.getWorld())
                return;
            var a = c.wolf.getLocation();
            if (a.distanceSquared(goal) < 8.41 && a.distanceSquared(goal) > .03 && Stride.inside(c, p, goal)
                    && !c.hazardAt(goal) && Traversal.walk(c, a, goal, false) != null)
                Precision.steer(c.wolf, goal, Math.min(Pace.WALK, c.app.cfg.chaseSpeed));
        }
    }

    boolean move(Companion c, Pack.State s, Pack.Role role, Player p, Location a, Location b, Pathfinder nav,
            long now, double d, double bite) {
        if (posts.isEmpty() || review + 2 < now || c.sitHome == null || d > 11 || c.wolf.isInWater()
                || !c.wolf.isOnGround() || c.motion.airborne() || c.wolf.getFireTicks() > 0 || !Concert.blade(p)
                || c.wolf.isLeashed() || Math.abs(a.getY() - b.getY()) > .75 || NarrowLane.unsafe(c, a)
                || NarrowLane.unsafe(c, b) || PvpTactics.holdingRanged(p)
                || GuardDuty.webbed(a, c.wolf.getWidth() * .5) || role.siege.spares(now) || !Stride.inside(c, p, a)
                || !c.wolf.hasLineOfSight(p))
            return false;
        Post post = posts.get(c.wolf.getUniqueId());
        if (post == null) return false;
        int slot = post.rank;
        var owner = c.owner();
        if (owner != null && owner.getWorld() == b.getWorld() && owner.getLocation().distanceSquared(b) < 3.65 * 3.65)
            return false;
        boolean close = slot < 0;
        if (post.careful && close) {
            boolean urgent = owner != null && owner.getWorld() == b.getWorld()
                    && owner.getLocation().distanceSquared(b) < 38
                    && (now - s.enemy(p.getUniqueId()).ownerHit < 38 || approaching(role, owner.getLocation(), b));
            boolean opening = p.getAttackCooldown() <= .45 || p.isHandRaised() || WorkSpace.busy(p, now);
            if (!urgent && (!opening || c.wolf.getHealth() < .64 * c.maxHP())) close = false;
        }
        if (lane != null && lane.line(c, s, p, role, a, b, slot, close, nav, now)) return true;
        if ((wetFront || owner != null && owner.getLocation().distanceSquared(b) < 18 * 18) && rivals < 3
                && !post.careful && !role.berth.on(now) && lane == null && !close && d < 5.6
                && (now - role.bitten <= 18 || p.getAttackCooldown() < .48) && c.wolf.getHealth() > .52 * c.maxHP()
                && c.nextAttack <= now + 8)
            close = true;
        if (close && d < bite && s.cling.had()) return false;
        double delta = Math.atan2(a.getZ() - b.getZ(), a.getX() - b.getX());
        double lead = close ? Math.clamp((d - 1.25) * 3.4, 1, 8) : 8;
        double aim = close || slot < 0
                ? delta
                : delta + Math.clamp(Math.IEEEremainder(post.bearing - delta, Math.PI * 2), -.67, .67);
        double r =
                close ? 1.08 : Math.min(5.8, BiteWindow.reach(p) + (post.careful ? 1.85 : 1.04) + .25 * (slot % 2));
        if (close && slot < -1 && d > 3.4) aim += .26 * (slot % 2 == 0 ? 1 : -1);
        double x = b.getX() + Math.clamp(role.drift.x * lead, -1.62, 1.62) + r * Math.cos(aim);
        double z = b.getZ() + Math.clamp(role.drift.z * lead, -1.62, 1.62) + r * Math.sin(aim);
        Location target = new Location(a.getWorld(), x, a.getY(), z);
        Location q = Cling.way(c, s, p, a, target, now);
        if (q == null || NarrowLane.unsafe(c, q) || !Bank.land(a, q)) return false;
        if (!close && d > 4.1 && q.distanceSquared(b) < 3.55 * 3.55) return false;
        if (a.distanceSquared(q) > .055 && !Precision.steer(c.wolf, q, Math.min(Pace.WALK, c.app.cfg.chaseSpeed)))
            return false;
        Pack.hold(s, nav);
        s.stride.reset();
        s.precision.fine.clearGuide();
        s.turns.track(s, q, now);
        s.avoiding = s.flank = false;
        s.next = 0;
        return s.motive.set(close ? Motive.Why.PACK_BITE : Motive.Why.PACK_COVER, now);
    }
}
