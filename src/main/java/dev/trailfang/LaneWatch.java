package dev.trailfang;

import java.util.List;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/**
 * A sword can cover the whole entrance even though the wolves on the bank
 * are close together. Keep one in sight, and leave enough room to back up.
 * One instance per opponent and owner. No damage, cooldown or target is shared.
 */
final class LaneWatch {
    private static final double TOGETHER = 6.5;
    private static final int MEMORY = 80;
    private Location mouth;
    private double slowDepth;
    private UUID lookout;
    private boolean alongX;
    private int side;
    private long checked = -1000, lastHit = -1000, replied = -1000;
    private int hits, ready;
    private long lastArrow = -1000, hideUntil = -1000, inspectAt;
    private Location shooter, struckAt;

    /** Reuse the pack census. Only a visible ally on this level can support a rush. */
    void plan(List<Companion> group, Pack.Role role, Player enemy, Location at, Vector front, long now) {
        checked = now;
        ready = 0;
        Companion nearest = null;
        double best = Double.POSITIVE_INFINITY;
        boolean x = Math.abs(front.getX()) >= Math.abs(front.getZ());
        double facing = x ? front.getX() : front.getZ();
        int dir = facing < 0 ? -1 : 1;
        boolean watching = Math.abs(facing) >= 0.80 && !enemy.isInWater() && !enemy.isFlying()
            && !Evasion.consuming(enemy) && now - replied > 12;
        for (int i = 0; i < group.size(); i++) {
            Companion mate = group.get(i);
            Pack.Role.Member member = role.positions.get(i);
            Location here = member.at();
            double d2 = here.distanceSquared(at);
            if (d2 > 100 || Math.abs(here.getY() - at.getY()) > 1.5
                || mate.wolf.isSitting() || mate.wolf.isLeashed() || mate.wolf.isInsideVehicle()
                || mate.restricted || mate.transferring || !mate.wolf.hasLineOfSight(enemy)) continue;
            if (d2 <= TOGETHER * TOGETHER) ready++;
            if (!watching || offset(here, at, x, dir) <= 0) continue;
            // Keep the job while the lookout takes a sideways step.
            double score = d2 - (member.id().equals(lookout) ? 12 : 0);
            if (score < best) {
                best = score;
                nearest = mate;
            }
        }
        Location opening = null;
        slowDepth = 0;
        if (nearest != null && !PvpTactics.holdingRanged(enemy)) {
            double reach = BiteWindow.reach(enemy);
            NarrowLane.Mouth lane = NarrowLane.mouth(at, x, dir, reach);
            if (lane != null && (lane.slow() || !role.habits.miss(now))) {
                // Look at the place where the sword meets the wolf. A missed swing
                // cannot open a gap long enough to cross an entire sticky bridge.
                double depth = offset(lane.bank(), at, x, dir);
                double trim = dir * Math.max(0, depth - reach);
                Location entry = lane.slow() ? lane.bank().clone().subtract(x?trim:0,0,x?0:trim) : lane.bank();
                if (Footwork.watched(nearest, enemy, entry, reach + 1)) {
                    opening = lane.bank();
                    if (lane.slow()) slowDepth = depth;
                }
            }
        }
        if (opening == null || mouth == null || mouth.getWorld() != opening.getWorld()
            || mouth.distanceSquared(opening) > 0.01 || x != alongX || side != dir || now - lastHit > MEMORY) {
            hits = 0;
        }
        mouth = opening;
        alongX = x;
        side = dir;
        lookout = opening == null ? null : nearest.wolf.getUniqueId();
    }

    private static double offset(Location here, Location base, boolean x, int dir) {
        return dir * (x ? here.getX() - base.getX() : here.getZ() - base.getZ());
    }

    boolean together(long now) {
        return now >= checked && now - checked <= 4 && ready >= 2;
    }

    boolean covers(Location here, long now) {
        return mouth != null && now >= checked && now - checked <= 4 && here.getWorld() == mouth.getWorld()
            && Math.abs(here.getY() - mouth.getY()) <= 0.6
            && (offset(here, mouth, alongX, side) >= -0.5 || onStrip(here));
    }

    boolean onStrip(Location here) {
        if (mouth == null || slowDepth <= 0 || mouth.getWorld() != here.getWorld()) return false;
        double along = offset(mouth, here, alongX, side);
        return along > 0.5 && along < slowDepth && Math.abs(offset(mouth, here, !alongX, 1)) < 0.8;
    }

    double clearance(double ordinary, boolean lead) {
        return slowDepth > 0 ? Math.max(ordinary, slowDepth + (lead ? 0 : 1.35)) : ordinary;
    }

    void struck(Location wolf, long now) {
        // One swing can hit more than one wolf. Count it only once.
        if (!covers(wolf, now) || now == lastHit || now == replied || wolf.distanceSquared(mouth) > 36) return;
        hits = now - lastHit <= MEMORY ? Math.min(hits + 1, 3) : 1;
        lastHit = now;
    }

    // A group may see a different pack member get hit on the same broken bridge.
    // Hits in a single tick count only once, including a piercing bolt.
    void arrow(Location archer, Location victim, long now) {
        if (now == lastArrow || now == replied || !NarrowLane.brokenDeck(archer, victim)) return;
        boolean repeat = shooter != null && now > lastArrow && now-lastArrow <= 120
            && shooter.getWorld() == archer.getWorld() && shooter.distanceSquared(archer) <= 2.25
            && struckAt.distanceSquared(victim) <= 25;
        shooter = archer.clone();
        struckAt = victim.clone();
        lastArrow = now;
        hideUntil = repeat ? now + 120 : now;
        inspectAt = now + 6;
    }

    boolean seekCover(Location from, Location target, long now) {
        if (shooter == null || now < lastArrow || now >= hideUntil || shooter.getWorld()!=target.getWorld()
            || from.getWorld()!=target.getWorld() || target.distanceSquared(shooter)>2.25
            || from.distanceSquared(struckAt)>81 || from.distanceSquared(target)<12.25
            || from.distanceSquared(target)>196) return false;
        if (now >= inspectAt) {
            inspectAt = now+6;
            if (!NarrowLane.brokenDeck(shooter, struckAt)) {
                shooter = struckAt = null;
                return false;
            }
        }
        // Another route behind the archer is still an attack opportunity.
        double dx = struckAt.getX()-shooter.getX(), dz = struckAt.getZ()-shooter.getZ();
        return (from.getX()-shooter.getX())*dx + (from.getZ()-shooter.getZ())*dz > 0;
    }

    void bite(long now) {
        shooter = struckAt = null;
        replied = now;
        hits = 0;
        mouth = null;
        lookout = null;
    }

    boolean lead(Companion c) {
        return c.wolf.getUniqueId().equals(lookout);
    }

    boolean losing(long now) {
        return hits >= 2 && now - lastHit <= MEMORY;
    }
}
