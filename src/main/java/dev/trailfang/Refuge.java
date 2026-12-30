package dev.trailfang;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Wolf;

/**
 * Where a wolf in danger goes when it cannot get to its owner: the nearest safe ground around the wolf itself.
 * Places it can see come first. The search is spread over a few ticks, because a wolf in lava asks every tick.
 */
final class Refuge {
    private static final int REACH = 12, UP = 6, DOWN = 8, FAR_DOWN = 64, REST = 20, KEEP = 48;
    private static final double[] SLICES = {4.5, 7.5, 10, REACH};
    private static final List<int[]> COLUMNS = columns();

    /** Safe ground the wolf stood on lately. The last resort of a search. */
    private Location footing;
    private Location hidden;
    private int slice;
    private long next, last = -100L;

    static List<int[]> columns() {
        List<int[]> all = new ArrayList<>();
        for (int x = -REACH; x <= REACH; x++) for (int z = -REACH; z <= REACH; z++)
            if (x * x + z * z <= REACH * REACH) all.add(new int[]{x, z});
        all.sort(Comparator.comparingInt(c -> c[0] * c[0] + c[1] * c[1]));
        return List.copyOf(all);
    }

    void note(Companion c, long now) {
        if ((now + c.wolf.getEntityId()) % 20L != 0L || !c.wolf.isOnGround() || c.wolf.isInsideVehicle()
            || c.wolf.getFireTicks() > 0 || c.motion.persistentDanger) return;
        Location at = c.wolf.getLocation();
        if (Traversal.loaded(at) && Landing.steady(at)) this.footing = at;
    }

    /** Fire on the wolf itself goes along with it, so another place does not help against that. */
    static boolean helps(RecallClock.Cause cause) {
        return switch (cause) {
            case LAVA, AIR, BLAST, FALL, HAZARD, FREEZE, ESCAPE -> true;
            default -> false;
        };
    }

    /** Check only the open column below a burning, unsupported wolf. A bank beside it is not a pit. */
    static boolean overLava(Companion c) {
        Wolf w = c.wolf;
        if (w.isOnGround() || w.getFireTicks() <= 0 || w.isInWater()
                || c.motion.airborne() || Trek.leads(c, c.app.time)) return false;
        Location at = w.getLocation();
        if (!Traversal.loaded(at) || at.getBlockY() >= at.getWorld().getMaxHeight()) return false;
        int y = at.getBlockY(), bottom = Math.max(at.getWorld().getMinHeight(), y - 2);
        for (int h = y; h >= bottom; h--) {
            Material type = at.getWorld().getBlockAt(at.getBlockX(), h, at.getBlockZ()).getType();
            if (type == Material.LAVA) return true;
            if (!type.isAir()) return false;
        }
        return false;
    }

    Location find(Companion c, RecallClock.Cause cause, long now) {
        if (now - this.last > REST) this.restart();
        this.last = now;
        if (now < this.next) return null;
        Location at = c.wolf.getLocation();
        LivingEntity threat = cause == RecallClock.Cause.ESCAPE ? c.pressure.threat(c.wolf, now) : null;
        List<Hazards.Zone> zones = c.app.hazards.scan(at);
        Location origin = at.toBlockLocation().add(.5, 0, .5);
        double inner = this.slice == 0 ? -1 : SLICES[this.slice - 1], outer = SLICES[this.slice];
        for (int[] column : COLUMNS) {
            double far = Math.hypot(column[0], column[1]);
            if (far <= inner) continue;
            if (far > outer) break;
            int down = cause == RecallClock.Cause.FALL && far <= 2 ? FAR_DOWN : DOWN;
            for (int n = 0; n <= UP + down; n++) {
                int dy = n <= 2 * UP ? (n + 1) / 2 * (n % 2 == 0 ? -1 : 1) : UP - n;
                Location spot = origin.clone().add(column[0], dy, column[1]);
                if (!Traversal.loaded(spot) || !Landing.platform(spot) || !this.fits(c, at, spot, zones, threat)) continue;
                if (sees(c.wolf, spot)) return this.found(at, spot);
                if (this.hidden == null && Landing.roomy(spot)) this.hidden = spot;
            }
        }
        if (++this.slice < SLICES.length) return null;
        Location spot = this.hidden != null && this.fits(c, at, this.hidden, zones, threat) ? this.hidden : this.footing(c, at, zones, threat);
        this.restart();
        this.next = now + REST;
        return spot == null ? null : this.found(at, spot);
    }

    /** Below the world there is no time to search over several ticks. */
    Location fromVoid(Companion c) {
        Location at = c.wolf.getLocation();
        List<Hazards.Zone> zones = c.app.hazards.scan(at);
        Location spot = this.footing(c, at, zones, null);
        if (spot != null) return spot;
        for (int[] column : COLUMNS) {
            int x = at.getBlockX() + column[0], z = at.getBlockZ() + column[1];
            if (!at.getWorld().isChunkLoaded(x >> 4, z >> 4)) continue;
            spot = new Location(at.getWorld(), x + .5, at.getWorld().getHighestBlockYAt(x, z) + 1, z + .5);
            if (Traversal.loaded(spot) && Landing.platform(spot) && this.fits(c, at, spot, zones, null)) return spot;
        }
        return null;
    }

    void restart() {
        this.slice = 0;
        this.hidden = null;
        this.next = 0L;
    }

    private Location found(Location from, Location spot) {
        this.restart();
        Location to = spot.clone();
        to.setYaw(from.getYaw());
        to.setPitch(0F);
        return to;
    }

    private Location footing(Companion c, Location at, List<Hazards.Zone> zones, LivingEntity threat) {
        Location spot = this.footing;
        return spot != null && spot.isWorldLoaded() && spot.getWorld() == at.getWorld() && Step.horizontal(at, spot) <= KEEP * KEEP
            && Traversal.loaded(spot) && Landing.platform(spot) && this.fits(c, at, spot, zones, threat) ? spot : null;
    }

    private boolean fits(Companion c, Location at, Location spot, List<Hazards.Zone> zones, LivingEntity threat) {
        return Landing.steady(spot)
            && WingLanding.loadedBetween(at, spot)
            && (zones.isEmpty() || Hazards.margin(zones, Hazards.body(spot)) >= .75)
            && (threat == null || threat.getWorld() != spot.getWorld() || threat.getLocation().distanceSquared(spot) >= 36)
            && c.pressure.safeReturn(spot, c.wolf, c.app.time)
            && !c.wolf.collidesAt(spot)
            && !c.hazardAt(spot)
            && spot.getWorld().getNearbyLivingEntities(spot, 4, 3, e -> e instanceof Enemy).isEmpty()
            && spot.getWorld().getNearbyLivingEntities(spot, .5, .55, e -> e != c.wolf).isEmpty();
    }

    private static boolean sees(Wolf wolf, Location spot) {
        return wolf.hasLineOfSight(spot.clone().add(0, .5, 0));
    }
}
