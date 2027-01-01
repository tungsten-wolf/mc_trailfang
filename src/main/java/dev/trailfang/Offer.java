package dev.trailfang;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/**
 * An owner with wolf food in the main hand. They aim at a wolf to feed it, so a calm wolf in front of them holds still
 * instead of clearing the view as it does for someone who digs or builds.
 */
final class Offer {
    private static final Map<Player, Long> offers = new WeakHashMap<>();
    private static final double NEAR = 6.5;
    private static final double CONE = Math.cos(Math.toRadians(30));

    private Offer() {
    }

    /** Every tick, before anything moves a wolf out of the way. */
    static boolean check(Player owner, List<Companion> pack, long now) {
        if (pack.isEmpty() || !InteractionGuard.isWolfMeat(owner.getInventory().getItemInMainHand(), pack.getFirst().app.cfg)) {
            offers.remove(owner);
            return false;
        }
        offers.put(owner, now);
        for (Companion c : pack) {
            // A stroll that began before the owner looked this way.
            if (c.goal != null && !c.goal.busy() && c.rest.spot == null && c.wolf.getPathfinder().hasPath()
                && Decision.optional(c, now) && faces(owner, c)) c.wolf.getPathfinder().stopPathfinding();
        }
        return true;
    }

    static boolean held(Player owner, long now) {
        Long at = offers.isEmpty() || owner == null ? null : offers.get(owner);
        return at != null && now - at <= 2;
    }

    /** Whether this wolf is the one being offered food, or right beside it. */
    static boolean holds(Companion c, long now) {
        if (offers.isEmpty()) return false;
        Player owner = c.owner();
        return held(owner, now) && faces(owner, c);
    }

    private static boolean faces(Player owner, Companion c) {
        Location eye = owner.getEyeLocation(), at = c.wolf.getLocation();
        return at.getWorld() == eye.getWorld()
            && inFront(eye.getDirection(), at.toVector().setY(at.getY() + 0.45).subtract(eye.toVector()));
    }

    static boolean inFront(Vector look, Vector toWolf) {
        double d = toWolf.length();
        return d < NEAR && look.dot(toWolf) >= CONE * d;
    }
}
