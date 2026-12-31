package dev.trailfang;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;

/**
 * No retreat in deep water while the owner is being cut down there. A swimmer escapes nobody: a wounded wolf paddled back
 * to its owner, the enemy came after it with the last of his health, and both died. Together the pack finishes him instead.
 */
final class LastStand {
    /** Ticks since his last blow at the owner or the pack, and how far from the owner he may be thrown meanwhile. */
    private static final int BLOW = 200;
    private static final double NEAR = 9, FINISH = 14;

    /** The enemy whom this wolf has to stop in the water, if there is one. */
    static Player foe(Companion c) {
        Wolf w = c.wolf;
        Player owner = c.owner();
        Pack.State s = Pack.data.get(c);
        if (s == null || owner == null || owner.isDead() || c.sitHome != null || !w.isInWater() || owner.getWorld() != w.getWorld()
            || !Puddle.deep(w) || !Puddle.deep(owner)) return null;
        Location at = owner.getLocation();
        for (var e : s.enemies.entrySet()) {
            if (c.app.time - Math.max(e.getValue().ownerHit, e.getValue().packHit) > BLOW) continue;
            Player p = Bukkit.getPlayer(e.getKey());
            if (p != null && !p.isDead() && p.getWorld() == at.getWorld() && p.getLocation().distanceSquared(at) <= FINISH * FINISH && Puddle.deep(p)) return p;
        }
        return null;
    }

    /** A few bites are missing. Nobody circles, waits or keeps out of reach now: he recovers faster than the wolves do. */
    static boolean finish(Companion c, Player p) {
        return Lure.beaten(p.getHealth(), c.wolf.getLocation(), p.getLocation()) && foe(c) == p;
    }

    /** A wolf alone gives its life only for the last bites. */
    static boolean holds(Companion c) {
        Player p = foe(c);
        if (p == null) return false;
        if (Lure.beaten(p.getHealth(), c.wolf.getLocation(), p.getLocation())) return true;
        for (Companion m : c.app.pets.values())
            if (m != c && c.ownerId.equals(m.ownerId) && m.wolf.isValid() && !m.wolf.isDead() && m.wolf.isInWater() && m.wolf.getWorld() == p.getWorld()
                && m.wolf.getTarget() == p && m.wolf.getLocation().distanceSquared(p.getLocation()) <= NEAR * NEAR) return true;
        return false;
    }
}
