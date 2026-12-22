package dev.trailfang;

import java.util.Map;
import java.util.WeakHashMap;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/**
 * The way a player walks, which is often not the way it looks.
 *
 * In a tunnel "behind the owner" decides where the wolves go. An owner that
 * looks back at them while it walks on must not turn front and back around.
 */
final class Heading {
    /** Blocks per tick. Slower than sneaking is standing. */
    private static final double WALK = 0.05;
    /** The direction stays valid for this long after the last step. */
    private static final int KEEP = 60;

    private static final Map<Player, Heading> players = new WeakHashMap<>();

    private Location last;
    private long lastAt;
    private Vector way;
    private long walkedAt;

    private Heading() {
    }

    /** A unit vector, or null when the player has not walked lately. */
    static Vector of(Player player, long now) {
        return players.computeIfAbsent(player, key -> new Heading()).at(player.getLocation(), now);
    }

    private Vector at(Location here, long now) {
        long passed = now - this.lastAt;
        if (this.last == null || this.last.getWorld() != here.getWorld() || passed < 0 || passed > 20) {
            this.way = null;
        } else if (passed > 0) {
            Vector step = here.toVector().subtract(this.last.toVector()).setY(0);
            double length = step.length();
            if (length >= WALK * passed && length < 1.5 * passed) {
                step.multiply(1.0 / length);
                Vector mixed = this.way == null || this.way.dot(step) < 0.0 ? step : this.way.multiply(0.6).add(step.multiply(0.4));
                this.way = mixed.normalize();
                this.walkedAt = now;
            }
        }

        if (this.last == null || passed != 0) {
            this.last = here;
            this.lastAt = now;
        }

        return this.way == null || now - this.walkedAt > KEEP ? null : this.way.clone();
    }
}
