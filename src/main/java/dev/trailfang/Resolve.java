package dev.trailfang;

import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/**
 * Whether a wolf follows its enemy onto a narrow way or into water.
 *
 * Several rules keep a wolf out of such places, because a player who waits
 * there with a weapon has the better position. That is only true while the
 * player stands and faces the wolf, so every one of those rules asks here
 * first. Turning away opens a pursuit. On an exposed strip a covered approach
 * can still veto a timed push. The answer belongs to the enemy, not to
 * the kind of ground, so changing between a bridge and the water next to it
 * does not start the wait again.
 */
final class Resolve {
    /** The chase goes on for this long after the enemy last showed its back. */
    static final int CHASE = 60;
    /** Time until a push is eligible. A little different for each wolf. */
    static final int PATIENCE = 20;
    /** How long it then keeps trying, unless the enemy hits it. */
    static final int PUSH = 100;
    /** An enemy must keep its back turned for this long. A glance aside is no flight. */
    private static final int SIGNS = 5;
    /** An enemy that has faced the wolf for this long has stopped fleeing. */
    private static final int FACED = 12;
    /** Blocks per tick away from the wolf. */
    private static final double LEAVING = 0.06;
    /** An enemy slower than this for this long has settled where it is. */
    private static final double SLOW = 0.08;
    private static final int SETTLED = 30;
    /** Rules ask every other tick. A longer pause ends a stand-off. */
    private static final int STEP = 4;
    /**
     * The part of a pause that is taken off the time already waited. An enemy that
     * hops between places the wolf avoids uses up its patience almost as fast as
     * one that stays in the first.
     */
    private static final double FORGIVE = 0.2;
    /** A wolf that covers this distance in this time is on its way, with or without a path. */
    private static final double STRIDE = 1.2;
    private static final int STRIDE_TIME = 30;
    /** At this distance on the same level a wolf that stands still is waiting for its turn. */
    private static final double NEAR = 7.0;

    /** A wolf with no way back keeps pushing for this long after it was last cornered. */
    private static final int CORNERED = 12;

    /** The rush goes on for this long after two wolves were last that near. */
    private static final int RUSH = 40;

    private UUID foe;
    private Location last;
    private Vector drift = new Vector();
    private long lastAt = -100;
    private int back;
    private int facing;
    private long restlessAt = -1000;
    private long chaseUntil;
    private double held;
    private long heldAt = -1000;
    private long pushedAt = -1000;
    private long pushUntil;
    private long rushUntil;
    private Location mark;
    private long movedAt = -1000;
    private long nearAt = -1000;

    void tick(Companion c, long now) {
        LivingEntity target = c.wolf.getTarget();
        if (target == null) {
            this.foe = null;
            this.mark = null;
            return;
        }

        Location from = c.wolf.getLocation();
        if (this.mark == null || this.mark.getWorld() != from.getWorld()) {
            this.mark = from;
        } else if (this.mark.distanceSquared(from) >= STRIDE * STRIDE) {
            this.mark = from;
            this.movedAt = now;
        }

        if (target instanceof Player enemy && enemy.getWorld() == from.getWorld()) {
            this.observe(c, enemy, from, now);
        } else {
            this.foe = null;
        }
    }

    private void observe(Companion c, Player enemy, Location from, long now) {
        Location at = enemy.getLocation();
        if (!enemy.getUniqueId().equals(this.foe)) {
            this.foe = enemy.getUniqueId();
            this.last = null;
            this.back = this.facing = 0;
            this.restlessAt = now;
            this.chaseUntil = this.pushUntil = this.rushUntil = 0L;
            this.held = 0.0;
            this.heldAt = -1000L;
        }

        long passed = now - this.lastAt;
        if (this.last == null || this.last.getWorld() != at.getWorld() || passed > 10) {
            this.drift = new Vector();
        } else if (passed > 0) {
            Vector step = at.toVector().subtract(this.last.toVector()).setY(0).multiply(1.0 / passed);
            if (step.lengthSquared() < 1.0) {
                this.drift.multiply(0.75).add(step.multiply(0.25));
            }
        }
        this.last = at;
        this.lastAt = now;
        if (this.drift.lengthSquared() > SLOW * SLOW) {
            this.restlessAt = now;
        }

        if (Math.abs(at.getY() - from.getY()) < 1.6 && at.distanceSquared(from) <= NEAR * NEAR && c.wolf.hasLineOfSight(enemy)) {
            this.nearAt = now;
        }

        LaneWatch lane = Pack.role(enemy, c.ownerId).lane;
        if (lane.covers(from, now)) {
            this.rushUntil = this.pushUntil = now;
            this.held = 0;
        } else if (lane.together(now)) {
            this.rushUntil = now + RUSH;
        }

        Vector away = at.toVector().subtract(from.toVector()).setY(0);
        Vector look = at.getDirection().setY(0);
        if (away.lengthSquared() < 1.0E-4 || look.lengthSquared() < 1.0E-6) {
            return;
        }

        double seen = -look.normalize().dot(away.normalize());
        boolean leaving = this.drift.dot(away) > LEAVING;
        this.back = seen < 0.2 && leaving || seen < -0.35 ? this.back + 1 : 0;
        this.facing = seen > 0.6 && !leaving ? this.facing + 1 : 0;
        if (this.back >= SIGNS) {
            this.chaseUntil = now + CHASE;
        } else if (this.facing >= FACED && !Pack.role(enemy, c.ownerId).foresight.brief(now)) {
            this.chaseUntil = Math.min(this.chaseUntil, now);
        }

        if (now < this.pushUntil) {
            Pack.History history = Pack.state(c).enemy(this.foe);
            if (history.direct >= this.pushedAt && history.disengage.beaten(now)) {
                // It got the better of this attempt. Wait for the next one.
                this.pushUntil = now;
                this.held = 0.0;
            } else if (history.ownBite >= this.pushedAt) {
                this.pushUntil = history.ownBite + PUSH;
            }
        }

        // With its back to an obstacle or a drop, standing off only means taking every swing.
        if (NarrowLane.cornered(c, enemy, from, at)) {
            this.pushUntil = Math.max(this.pushUntil, now + CORNERED);
        }
    }

    /** The rear of a file is participating. Preserve the separate pursuit and water timers. */
    void inFormation(long now) {
        this.nearAt = now;
    }

    void watching(long now) {
        this.heldAt = now;
        this.held = 0;
        this.rushUntil = this.pushUntil = now;
    }
    /** Asked by a rule that is about to keep the wolf back. True while it still may. */
    boolean holds(Companion c, long now) {
        if (this.presses(now) || now < this.pushUntil) {
            return false;
        }

        long gap = now - this.heldAt;
        this.held = gap <= STEP ? this.held + gap : Math.max(0.0, this.held - gap * FORGIVE);
        this.heldAt = now;
        if (this.held < this.patience(c)) {
            return true;
        }

        this.pushedAt = now;
        this.pushUntil = now + PUSH;
        return false;
    }

    // A pack rush or a timed push is not evidence that this particular
    // opponent has kept its back turned.
    boolean showingBack(UUID id, Location from, long now) {
        if (!id.equals(foe) || now<lastAt || now-lastAt>2 || back<SIGNS ||
                last==null || last.getWorld()!=from.getWorld()) return false;
        if (back>=2*SIGNS) return true;
        double x=last.getX()-from.getX(), z=last.getZ()-from.getZ();
        return x*drift.getX()+z*drift.getZ()>LEAVING*Math.hypot(x,z);
    }

    /** Whether this opponent has lately run or turned away, and has not faced the wolf since. */
    boolean chasing(UUID id, long now) {
        return id.equals(foe) && now < chaseUntil;
    }

    /** Whether the wolf stays on the enemy, even between two bites. */
    boolean presses(long now) {
        return now < this.chaseUntil || now < this.rushUntil || now < this.pushUntil;
    }

    private int patience(Companion c) {
        return PATIENCE + Math.floorMod(c.wolf.getEntityId() * 7, 21);
    }

    /** Whether the enemy stays about where it is, so that even a slow swimmer gets there. */
    boolean settled(Companion c, long now) {
        return now - this.restlessAt >= (this.held < this.patience(c) ? SETTLED : SETTLED / 2);
    }

    /** The enemy's speed in blocks per tick, without the vertical part. */
    double pace() {
        return this.drift.length();
    }

    /**
     * Whether the wolf takes part in the fight although it has no path. Fine
     * steering on narrow ground, the wait in front of it and the place behind
     * another wolf never have one.
     */
    boolean engaged(Companion c, long now) {
        return now - this.heldAt <= 4 || now - this.nearAt <= 2 || now - this.movedAt <= STRIDE_TIME && c.wolf.isOnGround();
    }
}
