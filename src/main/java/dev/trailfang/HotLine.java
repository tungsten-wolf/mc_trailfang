package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/** Shared between the wolves of one owner fighting one player. The first
 * crossing is permitted. A return over the same hot floor is evidence of bait. */
final class HotLine {
    private Location paid;
    private int min, max, farSide, changes;
    private boolean acrossX;
    private long last, seen, first, survey = -1;
    private record Place(boolean rear, long until) {}
    private final Map<UUID, Place> order = new HashMap<>();

    private boolean hot(int x, int z) {
        var w = paid.getWorld();
        return w.isChunkLoaded(x >> 4, z >> 4)
                && w.getBlockAt(x, paid.getBlockY(), z).getType() == Material.MAGMA_BLOCK;
    }
    private int length(int dx, int dz) {
        for (int r = 1; r <= 4; r++)
            if (!hot(paid.getBlockX() + dx * r, paid.getBlockZ() + dz * r)) return r - 1;
        return 4;
    }
    void paid(Companion c, Player p) {
        Location a = c.wolf.getLocation().add(0, -.999, 0);
        if (!Traversal.loaded(a) || a.getBlock().getType() != Material.MAGMA_BLOCK) return;
        long t = c.app.time;
        locate(a, p.getLocation(), t);
    }

    private void locate(Location a, Location foe, long t) {
        if (paid != null && paid.getWorld() == a.getWorld() && paid.getBlockY() == a.getBlockY()
                && a.distanceSquared(paid) < 100 && t - last <= 260 && along(a) >= min && along(a) < max) {
            last = t;
            return;
        }
        paid = a;
        int west = length(-1, 0), east = length(1, 0), north = length(0, -1), south = length(0, 1);
        acrossX = west + east < north + south;
        min = acrossX ? a.getBlockX() - west : a.getBlockZ() - north;
        max = acrossX ? a.getBlockX() + east + 1 : a.getBlockZ() + south + 1;
        if (max - min > 4) {
            paid = null;
            return;
        }
        last = seen = first = t;
        changes = 0;
        farSide = side(foe);
        order.clear();
    }
    private double along(Location q) { return acrossX ? q.getX() : q.getZ(); }
    private double cross(Location q) { return acrossX ? q.getZ() : q.getX(); }
    private int side(Location q) { return along(q) < min - .20 ? -1 : along(q) > max + .20 ? 1 : 0; }

    private boolean strip(Location a, Location b) {
        int normal = Math.floorDiv(min + max - 1, 2);
        double f = (normal + .5 - along(a)) / (along(b) - along(a));
        int at = Location.locToBlock(cross(a) + (cross(b) - cross(a)) * Math.clamp(f, 0, 1));
        if (Math.abs(at - cross(paid)) > 10) return false;
        for (int i = -2; i <= 2; i++)
            if (!(acrossX ? hot(normal, at + i) : hot(at + i, normal))) return false;
        return true;
    }
    // A visible player crossing the strip can warn the rear of the pack
    // while the leaders are still approaching. A glance cannot load a chunk.
    private void observe(Pack.Role role, Location a, Location b, long t) {
        if (survey == t || role.count < 3) return;
        survey = t;
        if (Math.abs(b.getY() - a.getY()) > 1.55) return;
        Location ground = new Location(a.getWorld(), b.getX(), a.getY() - .999, b.getZ());
        if (Traversal.loaded(ground) && ground.getBlock().getType() == Material.MAGMA_BLOCK) locate(ground, b, t);
    }

    private boolean screen(Companion c, Player p, Location b, long t) {
        UUID id = c.wolf.getUniqueId();
        var place = order.get(id);
        if (place != null && t < place.until) return place.rear;
        // Only the guards of this post can cover one another. Review the
        // order after casualties. Do not replace a leader with a follower.
        var team =
                Squad.of(c)
                        .members.stream()
                        .filter(m
                                -> m.sitHome != null && m.canFight() && m.exile == null && m.wolf.getTarget() == p
                                        && !m.wolf.isLeashed() && !m.restricted && m.wolf.getWorld() == b.getWorld()
                                        && m.wolf.getLocation().distanceSquared(b) < 196)
                        .sorted(Comparator.comparingDouble(m -> {
                            Place was = order.get(m.wolf.getUniqueId());
                            return m.wolf.getLocation().distance(b) + (was != null && was.rear ? 2 : 0);
                        }))
                        .toList();
        int leaders = Math.min(4, Math.max(2, team.size() / 2));
        for (int i = 0; i < team.size(); i++)
            order.put(team.get(i).wolf.getUniqueId(), new Place(i >= leaders, t + 14));
        place = order.get(id);
        return place != null && t < place.until && place.rear;
    }

    boolean waitForReturn(Companion c, Pack.State s, Pack.Role role, Player p, Location a, Location b, Pathfinder nav,
            long now, double d, double bite) {
        if (c.sitHome != null && c.app.cfg.squads && c.app.cfg.concert) observe(role, a, b, now);
        if (paid == null || a.getWorld() != paid.getWorld() || now - last > 260
                || !hot(paid.getBlockX(), paid.getBlockZ()))
            return false;
        int from = side(a), to = side(b);
        if (Math.abs(b.getY() - paid.getY() - 1) <= 1.5 && Math.abs(cross(b) - cross(paid)) <= 10 && to != 0) {
            if (farSide != 0 && to != farSide && now > seen) {
                changes++;
                seen = now;
                last = now;
            }
            farSide = to;
        }
        // When the leaders have paid, let the rear guards watch the near landing.
        // Commit them too if the player simply carries on.
        int home = 0;
        if (c.sitHome != null && c.sitHome.getWorld() == a.getWorld()) home = side(c.sitHome);
        var owner = c.owner();
        if (owner != null && !owner.isDead() && owner.getWorld() == a.getWorld()
                && owner.getLocation().distanceSquared(a) < 12 * 12)
            home = side(owner.getLocation());
        double pace = from * (acrossX ? role.drift.x : role.drift.z);
        boolean inbound = pace > .055;
        boolean pursuit = now - first <= 75 || inbound || now - role.bitten <= 35;
        boolean reserve = role.count >= 3 && home == from && pursuit && c.sitHome != null && c.app.cfg.squads
                && c.app.cfg.concert && Math.abs(along(b) - (min + max) * .5) < 11 && screen(c, p, b, now);
        if (now - seen >= Stalemate.QUIET && now - role.clash >= Stalemate.QUIET && !role.siege.spares(now))
            return false;
        if ((!reserve && changes == 0) || now - seen > (reserve ? 196 : 165) || from == 0 || to == from
                || to == 0 && d <= bite + .35 || Math.abs(a.getY() - paid.getY() - 1) > .15
                || Math.abs(b.getY() - a.getY()) > 1.5 || !c.wolf.isOnGround() || c.wolf.isInWater()
                || c.wolf.getFireTicks() > 0 || c.motion.airborne() || s.plunge.flying(c.wolf, now)
                || WeakGround.under(a) || d <= bite || !Landing.safeStep(a) || !strip(a, b))
            return false;
        double edge = from < 0 ? min : max;
        double depth = (along(a) - edge) * from;
        if (depth > (reserve ? 10.2 : 5.6) || depth < .31) return false;
        // Remain out of the sword's reach. Leave the next wolf a separate dry approach.
        double gap = Math.abs(along(b) - edge);
        double back =
                inbound ? Math.clamp(1.18 + .35 * gap, 1.2, 2.3) : Math.clamp(4.08 - gap, reserve ? 2.65 : 1.4, 3.6);
        int slot = 0;
        for (var m : role.positions) {
            if (m.id().equals(c.wolf.getUniqueId())) break;
            if (side(m.at()) == from) slot++;
        }
        double side = (slot % 2 == 0 ? 1 : -1) * (((slot % 5) + 1) / 2) * (inbound ? .98 : 1.28);
        double stride = Math.clamp((back + .58 * (slot / 5) - depth) * from, -1.9, 1.9);
        double offset = Math.clamp(cross(b) + side - cross(a), -1.3, 1.3);
        s.shortcut.reset();
        s.stride.reset();
        s.precision.fine.clearGuide();
        Pack.hold(s, nav);
        s.next = 0;
        s.avoiding = s.flank = false;
        if (Math.hypot(stride, offset) > .58) {
            Location aim = a.clone().add(acrossX ? stride : offset, 0, acrossX ? offset : stride);
            if (Traversal.loaded(aim) && Stride.inside(c, p, aim) && Landing.safeStep(aim)
                    && !NarrowLane.unsafe(c, aim) && c.motion.safeCombatPath(a, aim)
                    && Traversal.walk(c, a, aim, true) != null)
                Precision.steer(c.wolf, aim, Math.min(Pace.WALK, c.app.cfg.chaseSpeed));
        }
        return true;
    }
}
