package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/**
 * The one place where a wolf leaps near a player: pinned in a corner, hit again and again without a bite of its own.
 * Every blow already throws it into the air and it touches the ground for a single tick in between, so there is no
 * walking out. The hop is the vanilla one. It goes at the player when a bite can follow, else to the most open side.
 */
final class Breakout {
    /** Two blows without an answer, the last one recent. */
    private static final int BLOWS = 2;
    private static final long RECENT = 26;
    private static final int SIDES = 16;
    /** How far the hop carries on level ground. */
    private static final double HOP = 2.6;
    /** A hop that gains less room than this is not worth it. */
    private static final double GAIN = .6;

    /** The jump strength of a wolf. */
    private static final double JUMP = .42;
    private static final int FLIGHT = 9;
    private static final double RISE = .5, OVER = .25;

    private Breakout() {
    }

    static boolean leap(Companion c, Pack.State s, Pack.History h, Player p, Location a, Location b, long t) {
        var w = c.wolf;
        double x = b.getX() - a.getX(), y = b.getY() - a.getY(), z = b.getZ() - a.getZ();
        if (above(x, y, z) && h.chain > 0 && h.direct > h.ownBite && t - h.direct <= RECENT && c.nextAttack <= t + 2
                && w.isOnGround() && !w.isInWater() && w.hasLineOfSight(p) && !w.collidesAt(a.clone().add(0, .9, 0))) {
            w.setVelocity(w.getVelocity().setY(JUMP));
            return true;
        }
        if (!w.isOnGround() || w.isInWater() || !cornered(h.chain, h.direct - h.ownBite, t - h.direct)
                || !Hunt.inReach(c, p, a, 0)) return false;
        int walls = Enclosure.walls(a, w.getWidth() * .5, w.getHeight());
        if (!WallExit.trapped(walls, -x, -z) && Integer.bitCount(walls) < 3) return false;
        if (near(x, y, z) && Leap.landing(c, a, x, z)) {
            go(c, h, x, z);
            return true;
        }
        double best = Math.hypot(x, z) + GAIN, dx = 0, dz = 0;
        for (int i = 0; i < SIDES; i++) {
            double turn = 2 * Math.PI * i / SIDES, u = Math.cos(turn) * HOP, v = Math.sin(turn) * HOP;
            double left = Math.hypot(x - u, z - v);
            if (left > best && Leap.landing(c, a, u, v)) {
                best = left;
                dx = u;
                dz = v;
            }
        }
        if (dx == 0 && dz == 0) return false;
        go(c, h, dx, dz);
        return true;
    }

    private static void go(Companion c, Pack.History h, double dx, double dz) {
        var w = c.wolf;
        double d = Math.hypot(dx, dz), floor = w.getLocation().getY();
        w.setVelocity(Leap.velocity(w.getVelocity(), dx, dz));
        climb(c, h, new Vector(dx / d, 0, dz / d), floor, h.direct, FLIGHT);
    }

    /**
     * The edge of a pit or a step stops the wolf on its way up. It goes on over the edge once its paws are high enough,
     * like a mob that jumps up a block. A new blow ends it.
     */
    private static void climb(Companion c, Pack.History h, Vector way, double floor, long blow, int left) {
        AiTimer.later(c.app, 1, () -> {
            var w = c.wolf;
            if (left <= 0 || !w.isValid() || w.isOnGround() && left < FLIGHT || w.isInWater() || h.direct != blow || !c.canFight()) return;
            Vector v = w.getVelocity();
            double along = v.dot(way);
            if (along < OVER && w.getLocation().getY() - floor >= RISE)
                w.setVelocity(v.add(way.clone().multiply(OVER - along)));
            climb(c, h, way, floor, blow, left - 1);
        });
    }

    /** @param unanswered ticks from the wolf's last bite to the last blow, @param age ticks since that blow */
    static boolean cornered(int blows, long unanswered, long age) {
        return blows >= BLOWS && unanswered > 0 && age >= 0 && age <= RECENT;
    }

    /**
     * Someone on the rim of a pit strikes down at a wolf that cannot reach up. An ordinary jump brings the teeth to the
     * feet on the rim for a few ticks.
     */
    static boolean above(double x, double y, double z) {
        return y > 1.1 && y <= 2.4 && x * x + z * z <= 1.4 * 1.4;
    }

    /** The distances of the vanilla leap, at a player who can be bitten from the floor. */
    static boolean near(double x, double y, double z) {
        double d = x * x + z * z;
        return d >= 4 && d <= 16 && Math.abs(y) <= 1.1;
    }
}
