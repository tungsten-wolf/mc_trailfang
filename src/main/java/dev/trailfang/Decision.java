package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/** Live vetoes shared by optional actions. Never latch an action across a new
 * order, transfer, danger or target. Higher-priority goals keep their own timers. */
final class Decision {
    private Decision() {}

    static boolean urgent(Companion c,long now) {
        return c.transferring || c.returningHome || c.returningToOwner ||
                c.escape!=null || c.kite!=null || c.intercept!=null || c.urgent ||
                now<c.recallUntil || now<c.runUntil || now<c.escortUntil ||
                now<c.pursuit.guardUntil || c.pressure.fleeing(now) ||
                c.rest.deepOwner || c.diving.active || c.motion.airborne() ||
                c.wolf.getFireTicks()>0 || c.wolf.isInLava() || c.wolf.isInPowderedSnow();
    }

    // A retreat can still collect a safe meal. It cannot join an idle action.
    static boolean calm(Companion c,long now) {
        return c.sitHome==null && !urgent(c,now) && !c.inCombat() &&
                c.wolf.getTarget()==null && c.free() && c.wolf.isOnGround() && !c.wolf.isInWater();
    }

    private static boolean unoccupied(Companion c,long now) {
        return !c.retreating && !c.called() && c.fetch==null && calm(c,now);
    }

    static boolean optional(Companion c,long now) {
        return c.rest.spot==null && unoccupied(c,now);
    }

    // A spot chosen for a stroll can replace a follow between two steering
    // ticks. Recheck at takeoff. A committed landing, danger or a new task
    // must keep control even if the old spot has not yet been cleared.
    static boolean resting(Companion c) {
        if (c.rest == null || c.wolf.getTarget() != null || c.escape != null || c.kite != null
                || c.intercept != null || c.emergencyRescue || c.retreating || c.motion.airborne()) return false;
        if (c.rest.spot != null || c.rest.deepOwner) return true;
        if (c.goal == null || c.goal.followingOwner() || !unoccupied(c,c.app.time)) return false;
        Player owner = c.owner();
        return owner != null && owner.getWorld() == c.wolf.getWorld()
            && c.wolf.getLocation().distanceSquared(owner.getLocation()) <= 9;
    }

    // An event can arrive between assignment and the goal reading its target.
    // WorkSpace.clear only releases destinations owned by work or idle steps.
    // Leave the original shore, diving, escape and recall state alone.
    static void refresh(Companion c) {
        if(c.rest.spot!=null && !unoccupied(c,c.app.time))WorkSpace.clear(c);
    }

    // TrackGoal has already checked the active shaft. Suppress the automatic
    // waiting lane only for a confirmed gaze call along a clear level passage.
    static Vector tunnel(Vector lane,Companion c) {
        if(lane==null || !c.called() || !calm(c,c.app.time))return lane;
        Player owner=c.owner();
        if(owner==null || owner.getWorld()!=c.wolf.getWorld() || owner.isSneaking() ||
                WorkSpace.working(owner,c.app.time) || c.app.activeShaft(owner)!=null ||
                c.app.digDirection(owner,lane)!=null)return lane;
        Location here=c.wolf.getLocation(),at=owner.getLocation();
        double d=here.distance(at);
        if(d<=1.5 || d>4 || Math.abs(at.getY()-here.getY())>.51 ||
                !c.wolf.hasLineOfSight(owner) || !Pack.safe(c,at))return lane;
        // Stop short of the owner. The normal call distance remains 1.5.
        Vector delta=at.toVector().subtract(here.toVector());
        Location end=here.clone().add(delta.multiply((d-1)/d));
        return Traversal.walk(c,here,end,true)!=null && Traversal.pad(c,end)!=null ? null : lane;
    }
}
