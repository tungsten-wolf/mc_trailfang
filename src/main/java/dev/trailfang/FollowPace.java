package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.entity.Player;

/**
 * When a wolf sets off after its owner, and how fast.
 *
 * A calm wolf behaves like a vanilla one: it lets the owner walk a few blocks
 * away and then trots after them at normal speed. It closes up early and runs
 * only when something is wrong, when it is swimming, or when it has fallen behind.
 */
final class FollowPace {
    /** Start distance used whenever the pair is not calm. */
    static final double CLOSE = 5.0;
    /** Fraction of the start distance that still counts when the owner is out of sight. */
    static final double HIDDEN = 0.6;
    /** A gap this wide starts a run, which lasts until the wolf is back within CLOSE. */
    static final double BEHIND = 10.0;

    private FollowPace() {
    }

    /** Anything that makes a loose, slow follow the wrong choice. */
    static boolean pressing(Companion c, Player owner) {
        long now = c.app.time;
        return c.inCombat()
            || c.retreating
            || c.urgent
            || c.angryHostileNear
            || now < c.recallUntil
            || now < c.pursuit.guardUntil
            || c.wolf.isInWater()
            || owner.isInWater()
            || c.app.combat.urgency.tracked(owner.getUniqueId())
            || Urgency.critical(owner, c.app.cfg.critical);
    }

    static double start(double configured, boolean pressing) {
        return pressing ? Math.min(CLOSE, configured) : configured;
    }

    /** Distance at which this wolf starts to follow. A wolf already on its way keeps the close limit. */
    static double start(Companion c, Player owner) {
        return start(c.app.cfg.followDistance, c.goal.followingOwner() || pressing(c, owner));
    }

    static boolean needed(double sq, boolean visible, double start) {
        double limit = visible ? start : start * HIDDEN;
        return sq >= limit * limit;
    }

    static boolean needed(Companion c, Player owner, double sq) {
        double start = start(c, owner);
        if (needed(sq, true, start)) {
            return true;
        }

        return needed(sq, false, start) && !c.wolf.hasLineOfSight(owner);
    }

    static boolean run(boolean running, double sq, boolean hurried) {
        double limit = running ? CLOSE : BEHIND;
        return hurried || sq >= limit * limit;
    }

    static boolean run(boolean running, Companion c, Player owner, Location from) {
        boolean hurried = owner.isSprinting()
            || owner.isGliding()
            || owner.isFlying()
            || owner.isInsideVehicle()
            || pressing(c, owner);
        return run(running, from.distanceSquared(owner.getLocation()), hurried);
    }
}
