package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.entity.Player;

/**
 * Last visible steps in one owner/opponent pair. These short signals may change
 * the next Ward step. They never acquire a target, order a bite or move a wolf.
 */
final class WardTurn {
    static final double JOIN = 8.5;
    static final double ROOM = 4;
    private static final double RANGE = 8;
    private static final int TURN_AWAY = 9;
    private static final int RELEASE = 60;
    private static final int PRESS = 24;
    private static final int RETURN = 32;
    private static final long NONE = -1000;
    private long seen = NONE, lowered = NONE, closing = NONE, backing = NONE;
    private long checked = NONE;
    private boolean room;
    private boolean raised, hadShield, hadRush;
    private Location home, foe;
    double vx, vz;

    void reset() {
        checked = seen = lowered = closing = backing = NONE;
        home = foe = null;
        room = raised = hadShield = hadRush = false;
        vx = vz = 0;
    }

    /** Signed speed along the current line to the owner. The owner's own stride
     * cannot turn a stationary enemy or a lateral pass into a charge. */
    private static double approach(Location before, Location at, Location here, long ticks) {
        double dx = (at.getX() - before.getX()) / ticks, dz = (at.getZ() - before.getZ()) / ticks;
        double x = here.getX() - at.getX(), z = here.getZ() - at.getZ();
        double speed = Math.hypot(dx, dz);
        if (speed < .10 || speed > .46) return 0;
        double toward = (dx*x + dz*z) / Math.max(.1, Math.hypot(x, z));
        return Math.abs(toward) >= .60 * speed ? toward : 0;
    }

    private static boolean continuous(Location a, Location b, long ticks) {
        return a != null && a.getWorld() == b.getWorld() && Math.abs(a.getY() - b.getY()) <= 1.3
                && OwnerIntent.horizontalSquared(a, b) <= .64 * ticks * ticks;
    }

    /** One observation per pack and tick, even when different wolves take the lead. */
    boolean observe(Location here, Location at, boolean blocking, boolean shield, boolean rush, long now) {
        double gap = OwnerIntent.horizontalSquared(here, at);
        boolean facing = Cling.facing(here, at) > .65;
        if (seen == now) {
            // A player can act between two wolves' turns. Do not sample a second stride.
            if (!continuous(home, here, 1) || !continuous(foe, at, 1)) {
                reset();
                return false;
            }
            if (blocking) lowered = NONE;
            else if (raised && shield && hadShield) lowered = now;
            raised = blocking;
        } else {
            long dt = now - seen;
            boolean fresh = dt > 0 && dt <= 4 && continuous(home, here, dt) && continuous(foe, at, dt);
            // Use only visible strides. An old pursuit track may include movement behind a wall.
            if (fresh) {
                double keep = Math.pow(.4, dt);
                vx = keep * vx + (1 - keep) * (at.getX() - foe.getX()) / dt;
                vz = keep * vz + (1 - keep) * (at.getZ() - foe.getZ()) / dt;
            } else vx = vz = 0;
            if (!fresh || !shield || !hadShield || blocking) lowered = NONE;
            else if (raised) lowered = now;
            if (!fresh || !rush || !hadRush) {
                closing = backing = NONE;
            } else if (facing) {
                double v = approach(foe, at, here, dt);
                if (v >= .11) closing = now;
                if (v < -.1 && now - closing <= PRESS) backing = now;
            }
            raised = blocking;
            hadShield = shield;
            hadRush = rush;
            seen = now;
            home = here;
            foe = at;
        }
        boolean close = gap <= Ward.PRESSURE * Ward.PRESSURE;
        // Keep the owner's side during a brief backstep, but do not follow a retreat
        // indefinitely. A fresh approach is required to start another window.
        boolean charge = rush && (now - closing <= PRESS || close && facing && now - backing <= RETURN);
        // Step into place while the shield is still up. A player waiting for it
        // to go down may be circling or standing still rather than rushing.
        boolean cover = shield && (raised || now - lowered < RELEASE);
        // Beyond the immediate threat, let go once it has turned away.
        // A momentary glance aside mid-charge need not break the line.
        return gap <= RANGE * RANGE && (cover || charge) && (close || now - closing < TURN_AWAY || facing);
    }

    boolean guard(Companion c, Player owner, Player enemy, Location here, Location at, long now) {
        Settings cfg = c.app.cfg;
        if ((!cfg.wardShieldRelease && !cfg.wardRush) || Campaign.move(owner, now) == Campaign.Move.LEAVE
                || Campaign.ordered(owner, now) || Math.abs(here.getY() - at.getY()) > 1.8
                || OwnerIntent.horizontalSquared(here, at) > Ward.NEAR * Ward.NEAR
                || owner.isInsideVehicle() || owner.isFlying() || owner.isGliding()
                || !PvpManeuvers.attack(c, enemy) || !owner.canSee(enemy) || owner.isAlliedTo(enemy)
                || !c.wolf.hasLineOfSight(enemy) || !c.wolf.hasLineOfSight(owner)) return false;
        if (!observe(here, at, owner.isBlocking(), cfg.wardShieldRelease, cfg.wardRush, now)) return false;
        // Leave doors to ordinary footwork. No new wait or route for the pack.
        if (checked != now) {
            checked = now;
            room = CollisionPlane.reserveLocalScan(c.app) && !NarrowLane.singleFile(at, here);
        }
        return room;
    }

    /** An opponent can brake or reverse. Meet it at most three steps ahead. */
    static double lead(double distance) {
        return Math.clamp((distance - 1.4) / .3, 0, 3);
    }

    /** Front wolves close the gap. Wolves still recovering leave them some room. */
    static double distance(long remaining, boolean clear) {
        // Once the owner has room, a recovering wolf need not lead its pack back
        // into sword range. The other wolves keep their own positions and timers.
        if (clear && remaining > 5) return Math.min(3.45, 1.24 + .22 * (remaining - 5));
        return Math.clamp(1.06 + (remaining - 3) * .09, 1.06, 2.45);
    }
}
