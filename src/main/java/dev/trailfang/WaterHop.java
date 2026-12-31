package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.util.Vector;

/**
 * One leap out of the water onto the bank. The game lifts a swimmer at a wall by a small push, and only while the space
 * 0.6 above it is free. That is enough for a bank that is level with the water. At a slab, or at the ordinary river bank
 * whose grass is a block higher, a wolf rose halfway, slid back in and tried again until it was teleported.
 */
final class WaterHop {
    /** Above the water: lower banks the game climbs by itself, higher ones nobody does. */
    private static final double LOW = .3, HIGH = 1.15;
    /** Ticks without headway against the bank before it leaps, in the air at most, and before the next leap. */
    private static final int PRESSED = 4, AIR = 16, REST = 14;
    private static final double FORWARD = .19, MARGIN = .10;
    private Location pad, before;
    private long since = -100, next;
    private int pressed;

    void reset() {
        pad = before = null;
        pressed = 0;
    }

    boolean leaping() {
        return pad != null;
    }

    /** The height of the water at the wolf, or NaN. */
    static double level(Location at) {
        if (!Traversal.loaded(at)) return Double.NaN;
        Block b = at.getBlock();
        if (!ShoreApproach.waterBlock(b)) b = b.getRelative(0, -1, 0);
        if (!ShoreApproach.waterBlock(b) || ShoreApproach.waterBlock(b.getRelative(0, 1, 0))) return Double.NaN;
        return b.getY() + b.getWorld().getFluidData(b.getLocation()).computeHeight(b.getLocation());
    }

    /** The smallest push that carries the feet from here over this height, through the rest of the water and the air. */
    static double push(double feet, double water, double top) {
        for (double v = .3; v <= .64; v += .02) {
            double y = feet, vy = v;
            while (vy > 0) {
                y += vy;
                vy = y < water ? vy * .8 - .005 : (vy - .08) * .98;
            }
            if (y >= top + MARGIN) return v;
        }
        return Double.NaN;
    }

    static boolean high(double water, Location pad) {
        return pad.getY() - water > LOW && pad.getY() - water <= HIGH;
    }

    private static boolean able(Companion c) {
        Wolf w = c.wolf;
        return w.isInWater() && !w.isUnderWater() && !w.isInLava() && !w.isSitting() && !w.isInsideVehicle() && w.hasAI()
            && w.getPassengers().isEmpty() && c.app.cfg.swimSpeed > 0 && !c.diving.active && !c.motion.airborne()
            && !c.transferring && !c.restricted;
    }

    /** Leaps onto this dry place right in front of the wolf. */
    boolean start(Companion c, Location to, long now) {
        if (pad != null || now < next || !able(c)) return pad != null;
        Wolf w = c.wolf;
        Location at = w.getLocation();
        double water = level(at), d = Math.sqrt(OwnerIntent.horizontalSquared(at, to));
        if (Double.isNaN(water) || at.getWorld() != to.getWorld() || !high(water, to) || d < .3 || d > 1.45 || at.getY() < water - .75) return false;
        double push = push(at.getY(), water, to.getY());
        if (Double.isNaN(push)) return false;
        // The body has to rise in front of the bank, and then move in over it.
        Location above = at.clone();
        for (double y = at.getY() + .4; y < to.getY() + MARGIN; y += .4) {
            above.setY(y);
            if (w.collidesAt(above)) return false;
        }
        above.setY(to.getY() + MARGIN);
        for (int i = 0; i <= 3; i++) {
            Location step = above.clone().add((to.getX() - at.getX()) * i / 3, 0, (to.getZ() - at.getZ()) * i / 3);
            if (w.collidesAt(step)) return false;
        }
        if (c.hazardAt(to) || !c.motion.safeCombatPath(at, to)) return false;
        pad = to.clone();
        since = now;
        next = now + REST;
        pressed = 0;
        if (w.getPathfinder().hasPath()) w.getPathfinder().stopPathfinding();
        w.setVelocity(ahead(at, FORWARD).setY(push));
        return true;
    }

    private Vector ahead(Location at, double pace) {
        Vector v = new Vector(pad.getX() - at.getX(), 0, pad.getZ() - at.getZ());
        double d = v.length();
        return d < .05 ? new Vector() : v.multiply(Math.min(pace, d * .6) / d);
    }

    void tick(Companion c, Pack.State s, long now) {
        Wolf w = c.wolf;
        Location at = w.getLocation();
        if (pad != null) {
            // The bank stops the body until the paws are over it. Then it needs its pace back.
            boolean over = at.getWorld() != pad.getWorld() || now - since > AIR || w.isOnGround() && now - since > 2
                || w.isInWater() && now - since > 5 || c.shoved.on(w, now) || c.transferring;
            if (over) {
                reset();
                // A path from the water would lead back into it.
                if (w.isOnGround()) {
                    if (w.getPathfinder().hasPath()) w.getPathfinder().stopPathfinding();
                    c.goal.replan();
                }
            }
            else {
                Vector v = w.getVelocity();
                w.setVelocity(ahead(at, FORWARD).setY(v.getY()));
            }
            return;
        }
        if (!w.isInWater()) {
            before = null;
            pressed = 0;
            return;
        }
        boolean still = before != null && before.getWorld() == at.getWorld() && OwnerIntent.horizontalSquared(before, at) < .0036;
        before = at;
        pressed = still ? pressed + 1 : 0;
        boolean stuck = pressed >= PRESSED;
        // The pathfinder leads around a bank that it takes for a wall. Leap where the straight way crosses it.
        if (!stuck && (now + w.getEntityId()) % 3 != 0 || now < next || !able(c)) return;
        Location wish = wish(c, s);
        Location bank = wish == null ? null : bank(c, at, wish, stuck ? .25 : .8);
        if (bank != null && !stuck && (Math.sqrt(OwnerIntent.horizontalSquared(bank, wish)) > Math.sqrt(OwnerIntent.horizontalSquared(at, wish)) - .5
                || !WaterExit.room(c, bank, wish))) return;
        if ((bank == null || !start(c, bank, now)) && stuck) pressed = 0;
    }

    /** Where the wolf is trying to go. */
    private static Location wish(Companion c, Pack.State s) {
        Wolf w = c.wolf;
        Pathfinder nav = w.getPathfinder();
        if (nav.hasPath()) return PathNodes.end(c, nav.getCurrentPath());
        if (s.controlling && s.goal != null && s.goal.getWorld() == w.getWorld()) return s.goal;
        if (w.getTarget() != null) return w.getTarget().getLocation();
        if (c.sitHome != null) return c.sitHome;
        Player owner = c.owner();
        return owner == null || owner.isInWater() ? null : owner.getLocation();
    }

    private static Location bank(Companion c, Location at, Location wish, double most) {
        double water = level(at);
        if (Double.isNaN(water) || wish.getWorld() != at.getWorld()) return null;
        double x = wish.getX() - at.getX(), z = wish.getZ() - at.getZ(), d = Math.hypot(x, z);
        if (d < .4) return null;
        Location best = null;
        for (int i = -1; i <= 1; i++) for (int j = -1; j <= 1; j++) {
            if (i == 0 && j == 0) continue;
            double toward = (i * x + j * z) / d / Math.hypot(i, j) - (i != 0 && j != 0 ? .2 : 0);
            if (toward <= most) continue;
            Location pad = onto(c, at.toBlockLocation().add(i + .5, 0, j + .5), water);
            if (pad == null || covered(c, pad)) continue;
            most = toward;
            best = pad;
        }
        return best;
    }

    /** Ground in this column that one leap from the water reaches. */
    static Location onto(Companion c, Location column, double water) {
        Location at = column.clone();
        at.setY(Math.ceil(water - .01));
        if (!Traversal.loaded(at)) return null;
        Location pad = Traversal.surface(c, at, 1.01, .01);
        return pad == null || !high(water, pad) || ShoreApproach.water(pad) || Landing.touchesSculk(pad)
            || !Landing.safeStep(pad) ? null : pad;
    }

    /** An enemy with solid ground under his feet meets the wolf there. */
    private static boolean covered(Companion c, Location pad) {
        return c.wolf.getTarget() instanceof Player p && !p.isInWater() && !c.onUrgentMission() && Hunt.inReach(c, p, pad, .4);
    }
}
