package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.entity.Player;

/** Extra warning on the owner's path. The distance to a bite is always real. */
final class TravelGuard {
    static final double MAX_EXTRA = 2.5;
    private final OwnerLead steps = new OwnerLead();
    private Location ahead;
    private boolean moving, checked;

    void observe(Location center, long now) {
        moving = steps.observe(center, now);
        checked = false;
        ahead = null;
    }

    double extra() { return moving ? MAX_EXTRA : 0; }

    /** Let the same pack use one check of the owner's next stride, including a bend.
     * Do not spend the terrain budget until a visible candidate needs it. */
    double adjust(TrailFang app, Player owner, Location center, Location enemy) {
        if (!moving) return 0;
        if (!checked) {
            checked = true;
            if (!CollisionPlane.reserveLocalScan(app)) return 0;
            Location next = steps.forecast(center);
            double half = owner.getWidth() * .5;
            if (steps.turning() ? steps.clearArc(center, next, half) : OwnerLead.clear(center, next, half)) {
                ahead = next;
            }
        }
        if (ahead == null) return 0;
        return offset(ahead.getX() - center.getX(), ahead.getZ() - center.getZ(),
            enemy.getX() - center.getX(), enemy.getZ() - center.getZ());
    }

    /** The side of the path keeps its usual radius. Behind, only pass over
     * unengaged enemies. The caller always keeps a close circle around the owner. */
    static double offset(double dx, double dz, double x, double z) {
        double stride = Math.hypot(dx, dz), gap = Math.hypot(x, z);
        if (stride < .3 || gap < .01) return 0;
        double cosine = (dx * x + dz * z) / (stride * gap);
        double weight = Math.clamp((Math.abs(cosine) - .35) / .65, 0, 1);
        return weight * (cosine < 0 ? -Math.min(1.5, stride) : Math.min(MAX_EXTRA, stride * 5 / 3));
    }

    static double radius(double base, double limit, double adjustment, boolean idle) {
        double change = idle ? adjustment : Math.max(0, adjustment);
        return Math.min(limit, Math.max(Math.min(base, 4), base + change));
    }
}
