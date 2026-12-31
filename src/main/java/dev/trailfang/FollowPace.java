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

    /** The gap at which a run starts to get faster, and the one from which it is as fast as it gets. */
    static final double STRETCH = 8.0;
    static final double FASTEST = 14.0;

    /** Extra walking distance worth taking to avoid each gap on an ordinary follow. */
    static final int LEAP_DETOUR = 4;

    static int leapDetour(Companion c, boolean combat) {
        if (combat || c.called() || c.emergencyRescue || c.wolf.getTarget() != null) return 0;
        Player owner = c.owner();
        return owner != null && !pressing(c, owner) && !nearFlow(c, owner, c.wolf.getLocation()) ? LEAP_DETOUR : 0;
    }

    private FollowPace() {
    }

    /** Order for a run after an owner this far ahead. */
    static double speed(double run, double top, double gap) {
        return run + Math.max(0, top - run) * Math.clamp((gap - STRETCH) / (FASTEST - STRETCH), 0, 1);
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
        boolean pressing = pressing(c, owner);
        BuildSite site = pressing ? null : BuildSite.of(owner, c.app.time);
        if (site != null) return site.holds(c.wolf.getLocation()) ? 2 * BuildSite.START : c.goal.followingOwner() ? BuildSite.STOP : BuildSite.START;
        return start(c.app.cfg.followDistance, c.goal.followingOwner() || pressing);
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
        // Behind the wall that is being built the wolf is out of sight, but not lost.
        if (start >= BuildSite.START) return false;
        if (sq >= 25 && c.rest != null && c.app.time < c.rest.regroupUntil) return true;
        if (sq>=3.6*3.6 && nearFlow(c,owner,c.wolf.getLocation())) return true;
        return needed(sq, false, start) && !c.wolf.hasLineOfSight(owner);
    }

    private static boolean nearFlow(Companion c,Player owner,Location from) {
        return c.app.cfg.routeSearch && c.app.cfg.enhancedFollowPathfinding && c.app.hazards!=null
            && c.app.hazards.advancingLava(from) && !owner.isInLava() && !owner.isGliding()
            && !owner.isFlying() && !c.ownerSneaking() && !c.wolf.isInLava() && !c.inCombat();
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
            || pressing(c, owner)
            || nearFlow(c,owner,from);
        return run(running, from.distanceSquared(owner.getLocation()), hurried);
    }
}
