package dev.trailfang;

import org.bukkit.entity.Wolf;
import org.bukkit.util.Vector;

/**
 * A wolf that was hit goes where the hit sends it, like every other mob.
 *
 * All the rules that keep a walking wolf away from a drop or from heat are about its own
 * steps. They would also stop it in the air or on the brink after a hit. While a push lasts
 * they are off, so whoever wants to push a wolf over an edge can. Not standing in front of
 * one is up to the wolf.
 */
final class Shoved {
    /** Blocks per tick. Anything weaker does not carry a wolf anywhere. */
    private static final double LEAST = 0.1;
    /** A push is over once the wolf has slid to a halt, and at the latest after this long. */
    private static final double STILL = 0.06;
    private static final int LONGEST = 80, LIFT = 2;

    private long since = -1000;
    private boolean on;
    private int source = -1;

    void push(Vector knockback, long now) {
        push(knockback, now, -1);
    }

    void push(Vector knockback, long now, int source) {
        if (Math.hypot(knockback.getX(), knockback.getZ()) < LEAST) return;
        this.since = now;
        this.source = source;
        this.on = true;
    }

    // A spear can push the wolf even on a hit that did no damage.
    // This is only a time window. Callers must observe the actual landing.
    boolean afterPushFrom(long now, int by) {
        return on && by >= 0 && source == by && now - since >= 6 && now - since <= 14;
    }

    void reset() {
        this.on = false;
        this.source = -1;
    }

    boolean on(Wolf w, long now) {
        if (!this.on) return false;
        long past = now - this.since;
        if (past < 0 || past > LONGEST || w.isInWater() || w.isInLava()) this.on = false;
        else if (past > LIFT && w.isOnGround()) {
            Vector v = w.getVelocity();
            // Its own legs carry it on from here.
            if (past > 14 || Math.hypot(v.getX(), v.getZ()) < STILL) this.on = false;
        }
        return this.on;
    }
}
