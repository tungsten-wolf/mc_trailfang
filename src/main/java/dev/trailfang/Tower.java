package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/**
 * An archer on a pillar or a roof that no wolf can climb. To stand below it only means to be shot one after the other.
 * The wolves go behind something, or else out of range, and come back as soon as there is a way up or the archer is down.
 */
final class Tower {
    /** Higher than a wolf reaches from the ground. */
    private static final double HIGH = 2.2;
    private static final int LOOK = 20, SURE = 30;
    /** Beyond this an arrow seldom hits a wolf that moves. */
    private static final double RANGE = 26;

    private long looked = -100, since = -1, asked = -100;
    private Location at;

    /** The way is only looked for now and then, by whichever wolf asks first. */
    private boolean closed(Companion c, Location here, Location foe, Pathfinder nav, long now) {
        if (now - this.asked > 60 || this.at != null && (this.at.getWorld() != foe.getWorld() || this.at.distanceSquared(foe) > 4)) this.since = -1;
        this.asked = now;
        if (foe.getY() - here.getY() < HIGH) {
            // This one may stand on the same roof.
            if (Math.abs(foe.getY() - here.getY()) < 1.3 && here.distanceSquared(foe) < 9) this.since = -1;
            return false;
        }
        if (now - this.looked >= LOOK && c.app.reservePath()) {
            this.looked = now;
            this.at = foe;
            var path = nav.findPath(foe);
            boolean open = path != null && path.getFinalPoint() != null && Math.abs(path.getFinalPoint().getY() - foe.getY()) < 1.3
                && path.getFinalPoint().distanceSquared(foe) < 6;
            if (open) this.since = -1;
            else if (this.since < 0) this.since = now;
        }
        return this.since >= 0 && now - this.since >= SURE;
    }

    boolean hide(Companion c, Pack.State s, Player p, Location here, Location foe, Pathfinder nav, long now) {
        if (c.wolf.isInWater() || !c.wolf.isOnGround() || c.motion.airborne() || c.emergencyRescue || !c.free()
            || !this.closed(c, here, foe, nav, now)) return false;
        if (!RangedThreat.cover(c, p, here, nav, now, null, true, 7) && !this.leave(c, p, here, foe, nav, now)) return false;
        s.controlling = s.avoiding = true;
        s.flank = false;
        s.next = 0;
        s.goal = null;
        return true;
    }

    /** No cover anywhere near. The farthest place in the open that it may go to. */
    private boolean leave(Companion c, Player p, Location here, Location foe, Pathfinder nav, long now) {
        double d = Math.sqrt(OwnerIntent.horizontalSquared(here, foe));
        if (d >= RANGE) return false;
        if (nav.hasPath() && (now + c.wolf.getEntityId()) % 10 != 0) return true;
        double base = Math.atan2(here.getZ() - foe.getZ(), here.getX() - foe.getX()), most = d + 1.5;
        Location best = null;
        for (int i = 0; i < 9; i++) for (int far : new int[]{9, 5}) {
            double a = base + (i + 1) / 2 * (i % 2 == 0 ? 1 : -1) * Math.PI / 9;
            Location to = here.clone().add(Math.cos(a) * far, 0, Math.sin(a) * far).toBlockLocation().add(.5, 0, .5);
            to.setY(here.getY());
            double gap = Math.sqrt(OwnerIntent.horizontalSquared(to, foe));
            if (gap <= most || !Traversal.loaded(to) || !Landing.platform(to) || c.hazardAt(to) || !Stride.inside(c, p, to)) continue;
            most = gap;
            best = to;
        }
        if (best == null || !c.app.reservePath()) return nav.hasPath();
        var path = nav.findPath(best);
        return path != null && path.canReachFinalPoint() && nav.moveTo(path, Pace.WALK);
    }
}
