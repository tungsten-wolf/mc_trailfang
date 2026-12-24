package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.CrossbowMeta;
import org.bukkit.util.Vector;

/**
 * What a wolf that is fighting a player does about arrows, in "aware" mode.
 *
 * It weaves while an enemy draws a bow, and it leaves the line of an arrow one tick
 * after the shot. A standing wolf needs about four ticks to clear an arrow that covers
 * three blocks per tick, so inside 12 blocks only a wolf that is already moving
 * sideways gets away in time.
 *
 * Neither part asks what the wolf can see: the shooter may be behind it, invisible or
 * out of sight. The weave does stop while a wall fully covers the wolf, because no
 * arrow can arrive and a weaving wolf would never walk around that wall.
 *
 * Goals run every other tick, which is too slow here. {@link #tick} runs every tick
 * before the entities move, and PvpTrackGoal leaves the walking to it while it leads.
 */
final class Reflex {
    /** Ticks an arrow has flown when the wolf reacts (0.05 s). */
    static final int DELAY = 1;
    /** Inside this distance the bite comes first. */
    private static final double CLOSE = 3.2;
    /** Farther away there is enough time to react to the arrow itself. */
    private static final double FAR = 32.0;
    /** A draw is a threat when its line passes this close to the wolf. */
    private static final double AIM = 3.0;
    /** From here on an arrow arrives too soon: circle through the first shots, then close in. */
    private static final double NEAR = 10.0;
    private static final int CIRCLE = 40;
    /** This near, an arrow takes two ticks and hits a weaving wolf as well. Only the bite helps. */
    static final double CHARGE = 6.5;
    /** After an arrow hit it inside NEAR, weaving does not help against this archer. Run at it for this long. */
    private static final int SORE = 60;
    // Four ticks to build lateral momentum on grass. Do not change side
    // in the final draw or steer straight into the just-released arrow.
    private static final int CUT = 4;
    private static final double RELEASE = 7.0;
    private static final double RUN_IN = 4.15;
    /** Distance between the centres of wolf and arrow that is surely a miss. */
    private static final double MISS = 0.9;
    private static final int HORIZON = 24;
    /** Give the route planner a turn when weaving brings the wolf no closer. */
    private static final int STUCK = 60;

    private Player foe;
    private Location avoid;
    private long fightAt = Long.MIN_VALUE / 2;
    private long ledAt = Long.MIN_VALUE / 2;
    private long pausedUntil;
    private Location spot;
    private Vector escape;
    private int side = 1;
    private long flipAt;
    private long cutUntil;
    private UUID cutting;
    private long fullSince = -1;
    private long struckAt = Long.MIN_VALUE / 2;

    private UUID chased;
    private double closest;
    private long closerAt;
    private long lastWeave = Long.MIN_VALUE / 2;
    private long plainUntil;
    private int plain = STUCK;

    /** Called by the fight goal each time it runs. */
    void fight(Player enemy, Location hazard, long now) {
        this.foe = enemy;
        this.avoid = hazard;
        this.fightAt = now;
    }

    /** An arrow hit the wolf. */
    void struck(long now) {
        this.struckAt = now;
    }

    /** Whether this controller moves the wolf in this tick. */
    boolean leads(long now) {
        return this.ledAt == now;
    }

    /** Lets another escape finish first. */
    void pause(long until) {
        this.pausedUntil = until;
    }

    /** The age of an enemy's last shot as a wolf perceives it. */
    static long perceived(long age) {
        return age == Long.MAX_VALUE || age < DELAY ? Long.MAX_VALUE : age - DELAY;
    }

    void tick(Companion c, long now) {
        if (now - this.fightAt > 2 || now < this.pausedUntil || !ready(c)) {
            this.release(c);
            return;
        }

        Location from = c.wolf.getLocation();
        Location there = this.foe.getLocation();
        if (there.getWorld() != from.getWorld() || from.distanceSquared(there) <= CLOSE * CLOSE || inCover(c, from)) {
            this.release(c);
            return;
        }

        Vector plan = this.weave(c, from, there, now);
        this.escape = this.sidestep(c, from, plan);
        Vector heading = this.escape != null ? this.escape : plan;
        Location to = heading == null ? null : this.step(c, from, heading);
        if (to == null && this.escape == null && plan != null) {
            // Something is in the way on this side.
            this.side = -this.side;
            plan = this.weave(c, from, there, now);
            to = plan == null ? null : this.step(c, from, plan);
        }

        if (to == null || !go(c, to)) {
            this.release(c);
            return;
        }

        this.take(c, to, now);
    }

    private static boolean ready(Companion c) {
        Wolf w = c.wolf;
        return c.app.cfg.arrowDodgeMode == Settings.ArrowDodgeMode.AWARE
            && w.isValid() && !w.isDead() && c.free()
            && !w.isInWater() && !w.isInLava() && w.getFireTicks() <= 0
            && !w.isSitting() && !w.isInsideVehicle()
            && !c.motion.airborne() && !c.diving.active;
    }

    /** A wolf that reached its cover stays there. */
    private static boolean inCover(Companion c, Location from) {
        return c.pvpCover && c.pvpPost != null && c.pvpPost.getWorld() == from.getWorld() && from.distanceSquared(c.pvpPost) <= 1.44;
    }

    private void take(Companion c, Location to, long now) {
        Pack.State s = Pack.state(c);
        s.stride.reset();
        s.precision.fine.clearGuide();
        s.goal = this.spot = to;
        s.controlling = true;
        s.flank = s.avoiding = false;
        s.next = 0;
        this.ledAt = now;
    }

    private void release(Companion c) {
        this.escape = null;
        if (this.spot == null) {
            return;
        }

        Pack.State s = Pack.state(c);
        if (s.goal == this.spot) {
            s.goal = null;
            s.controlling = false;
            s.next = 0;
        }
        this.spot = null;
    }

    private static boolean go(Companion c, Location to) {
        Pathfinder nav = c.wolf.getPathfinder();
        double speed = c.app.cfg.fleeSpeed;
        if (Precision.steer(c.wolf, to, speed)) {
            if (nav.hasPath()) {
                nav.stopPathfinding();
            }
            return true;
        }

        // Without direct steering, a one-step path does the same a little later.
        Pathfinder.PathResult path = nav.findPath(to);
        return path != null && PvpManeuvers.move(nav, path, speed, c);
    }

    /** The next stretch of ground in this direction, or null if the wolf must not walk there. */
    private Location step(Companion c, Location from, Vector heading) {
        for (double length : new double[]{1.5, 0.9}) {
            Location to = Traversal.walk(c, from, from.clone().add(heading.getX() * length, 0.0, heading.getZ() * length), false);
            if (to != null && Evasion.safe(c, from, to, this.avoid, this.foe)) {
                return to;
            }
        }
        return null;
    }

    // ---- before the shot -----------------------------------------------------------------

    /** The direction to run while an enemy draws, or null to leave the approach alone. */
    private Vector weave(Companion c, Location from, Location there, long now) {
        Player archer = this.archer(c, from);
        boolean coast = archer == null && now <= this.cutUntil && this.foe.getUniqueId().equals(this.cutting);
        if (archer == null) {
            this.fullSince = -1;
            if (!coast) return null;
            archer = this.foe;
        }

        Pack.State s = Pack.state(c);
        boolean steppingBack = s.avoiding && s.controlling && s.goal != this.spot;
        if (steppingBack || c.pvpCover || !c.wolf.hasLineOfSight(archer)) {
            return null;
        }

        Vector ahead = flat(from, there);
        Vector line = flat(archer.getLocation(), from);
        if (ahead == null || line == null) {
            return null;
        }

        Vector across = new Vector(-line.getZ(), 0.0, line.getX());
        double gap = Math.hypot(there.getX() - from.getX(), there.getZ() - from.getZ());
        if (coast) return gap > RELEASE + .8 ? across.multiply(this.side) : ahead;
        int wait = ticksToShot(archer);
        this.fullSince = wait > 0 ? -1 : this.fullSince < 0 ? now : this.fullSince;
        double pace = Pace.ground(c);
        double share;
        if (now < c.pvpUnreachableUntil) {
            if (gap < PvpTactics.FAR_ARCHER_MIN - 1.0) {
                return null;
            }
            share = 1.0;
        } else if (this.stuck(gap, now)) {
            return null;
        } else if (!archer.equals(this.foe)) {
            // Running at one enemy across the aim of another is a weave already.
            if (Math.abs(ahead.dot(across)) > 0.7) {
                return null;
            }
            share = 0.75;
        } else if (gap <= CHARGE || gap <= RUN_IN + wait * pace * .96 ||
                   gap <= NEAR && now - this.struckAt <= SORE) {
            return ahead;
        } else if (wait <= CUT) {
            share = this.fullSince < 0 || now - this.fullSince < CIRCLE ? 1.0 : .80;
            if (wait <= 1) {
                this.cutUntil = now + CUT;
                this.cutting = archer.getUniqueId();
            }
        } else {
            // Approach far enough to close after the shot. Spend the
            // remaining movement across the line of aim.
            double available = Math.max(.2, (wait - CUT) * pace);
            double toward = Math.clamp((gap - RELEASE) / available, .08, 1.);
            share = gap < NEAR + 1 ? Math.sqrt(1 - toward * toward) : .55;
        }

        if (now >= this.flipAt && (this.flipAt == 0 || wait > CUT + 2 ||
                this.fullSince >= 0 && now - this.fullSince > CUT + 2)) {
            ThreadLocalRandom random = ThreadLocalRandom.current();
            if (random.nextDouble() < 0.85) {
                this.side = -this.side;
            }
            this.flipAt = now + random.nextInt(10, 23);
        }
        return across.multiply(this.side * share).add(ahead.multiply(Math.sqrt(1.0 - share * share)));
    }

    /** The enemy whose draw endangers this wolf. Its own opponent comes first. */
    private Player archer(Companion c, Location from) {
        if (threatens(c, this.foe, from)) {
            return this.foe;
        }

        Player found = null;
        double nearest = Double.MAX_VALUE;
        for (UUID id : c.grudge.foes) {
            if (!id.equals(this.foe.getUniqueId()) && from.getWorld().getEntity(id) instanceof Player p && threatens(c, p, from)) {
                double d2 = p.getLocation().distanceSquared(from);
                if (d2 < nearest) {
                    nearest = d2;
                    found = p;
                }
            }
        }
        return found;
    }

    private static boolean threatens(Companion c, Player p, Location from) {
        if (ticksToShot(p) < 0 || !Evasion.opponent(c, p, from)) {
            return false;
        }

        Location eye = p.getEyeLocation();
        double dx = from.getX() - eye.getX();
        double dz = from.getZ() - eye.getZ();
        if (dx * dx + dz * dz > FAR * FAR) {
            return false;
        }

        Vector look = eye.getDirection().setY(0);
        if (look.lengthSquared() < 1.0E-4) {
            return false;
        }

        look.normalize();
        return look.getX() * dx + look.getZ() * dz > 0.0 && Math.abs(look.getX() * dz - look.getZ() * dx) <= AIM;
    }

    /** Ticks until this player can shoot with full force, or -1 when not about to shoot. */
    static int ticksToShot(Player p) {
        if (p.hasActiveItem()) {
            ItemStack item = p.getActiveItem();
            int used = p.getActiveItemUsedTime();
            if (item.getType() == Material.BOW) {
                return Math.max(0, 20 - used);
            } else if (item.getType() == Material.CROSSBOW) {
                return Math.max(0, 25 - 5 * item.getEnchantmentLevel(Enchantment.QUICK_CHARGE) - used) + 2;
            } else if (item.getType() == Material.TRIDENT && item.getEnchantmentLevel(Enchantment.RIPTIDE) == 0) {
                return Math.max(0, 10 - used);
            }
        }

        return loaded(p.getInventory().getItemInMainHand()) || loaded(p.getInventory().getItemInOffHand()) ? 0 : -1;
    }

    private static boolean loaded(ItemStack item) {
        return item.getType() == Material.CROSSBOW && item.getItemMeta() instanceof CrossbowMeta bow && bow.hasChargedProjectiles();
    }

    /** True while the planner has a turn, because weaving did not bring the wolf closer. */
    private boolean stuck(double gap, long now) {
        if (now < this.plainUntil) {
            return true;
        }

        boolean fresh = !this.foe.getUniqueId().equals(this.chased);
        if (fresh) {
            this.plain = STUCK;
            this.chased = this.foe.getUniqueId();
        }
        if (fresh || now - this.lastWeave > STUCK || gap < this.closest - 1.0) {
            this.closest = gap;
            this.closerAt = now;
        }
        this.lastWeave = now;
        if (now - this.closerAt <= STUCK) {
            return false;
        }

        // A longer turn each time: the way around may lead away from the enemy first.
        this.plainUntil = now + this.plain;
        this.plain = Math.min(this.plain * 2, 480);
        this.closest = Double.MAX_VALUE;
        return true;
    }

    // ---- after the shot ------------------------------------------------------------------

    /** The direction that clears the arrows in the air, or null when the wolf is not in their way. */
    private Vector sidestep(Companion c, Location from, Vector plan) {
        Wolf w = c.wolf;
        List<AbstractArrow> arrows = new ArrayList<>();
        AbstractArrow first = null;
        double nearest = Double.MAX_VALUE;
        for (AbstractArrow arrow : from.getWorld().getNearbyEntitiesByType(AbstractArrow.class, from, 28.0, 16.0, 28.0)) {
            if (!arrow.isValid() || arrow.isDead() || arrow.isInBlock() || arrow.isOnGround() || arrow.getTicksLived() < DELAY) {
                continue;
            }

            Location at = arrow.getLocation();
            Vector v = arrow.getVelocity();
            if (v.lengthSquared() >= 0.12 && (from.getX() - at.getX()) * v.getX() + (from.getZ() - at.getZ()) * v.getZ() > 0.0) {
                arrows.add(arrow);
                double d2 = at.distanceSquared(from);
                if (d2 < nearest) {
                    nearest = d2;
                    first = arrow;
                }
            }
        }

        if (first == null) {
            return null;
        }

        Vector speed = w.getVelocity().setY(0);
        double push = this.push(c);
        Vector now = plan != null ? plan : this.escape != null ? this.escape : speed.lengthSquared() > 1.0E-3 ? speed.clone().normalize() : new Vector();
        double clear = clearance(arrows, from, w.getHeight(), speed, now, push);
        if (clear >= MISS) {
            return plan == null ? this.escape : null;
        }

        Vector flight = first.getVelocity().setY(0);
        if (flight.lengthSquared() < 1.0E-4) {
            return null;
        }

        flight.normalize();
        Vector best = null;
        double value = clear + 0.02;
        int turn = this.side;
        for (int s : new int[]{this.side, -this.side}) {
            Vector across = new Vector(-flight.getZ() * s, 0.0, flight.getX() * s);
            for (double share : new double[]{1.0, 0.75}) {
                // Slightly toward the shooter, never along with the arrow.
                Vector way = across.clone().multiply(share).subtract(flight.clone().multiply(Math.sqrt(1.0 - share * share)));
                double miss = Math.min(clearance(arrows, from, w.getHeight(), speed, way, push), MISS + 0.1);
                if (miss > value && this.step(c, from, way) != null) {
                    value = miss;
                    best = way;
                    turn = s;
                }
            }
        }

        if (best != null && turn != this.side) {
            // Keep weaving the way it dodged.
            this.side = turn;
            this.flipAt += 6;
        }
        return best;
    }

    /** Blocks per tick the wolf gains in each tick at a run, on ordinary ground. */
    private double push(Companion c) {
        AttributeInstance attribute = c.wolf.getAttribute(Attribute.MOVEMENT_SPEED);
        double speed = (attribute == null ? 0.3 : attribute.getValue()) * c.app.cfg.fleeSpeed;
        return speed * speed * 0.98;
    }

    /** The smallest distance to any of the arrows while the wolf runs in this direction. */
    private static double clearance(List<AbstractArrow> arrows, Location from, double height, Vector speed, Vector heading, double push) {
        double least = Double.MAX_VALUE;
        for (AbstractArrow arrow : arrows) {
            Location at = arrow.getLocation();
            least = Math.min(least, clearance(at.toVector(), arrow.getVelocity(), from.toVector(), height, speed, heading, push));
        }
        return least;
    }

    static double clearance(Vector arrow, Vector flight, Vector wolf, double height, Vector speed, Vector heading, double push) {
        double ax = arrow.getX(), ay = arrow.getY(), az = arrow.getZ();
        double vx = flight.getX(), vy = flight.getY(), vz = flight.getZ();
        double x = wolf.getX(), z = wolf.getZ();
        double sx = speed.getX(), sz = speed.getZ();
        double least = Double.MAX_VALUE;
        for (int tick = 0; tick < HORIZON; tick++) {
            sx += push * heading.getX();
            sz += push * heading.getZ();
            x += sx;
            z += sz;
            sx *= 0.546;
            sz *= 0.546;
            // The wolf moves first, then the arrow flies its whole step.
            for (int i = 0; i <= 8; i++) {
                double f = i / 8.0;
                double y = ay + vy * f - wolf.getY();
                if (y >= -0.5 && y <= height + 0.5) {
                    least = Math.min(least, Math.hypot(ax + vx * f - x, az + vz * f - z));
                }
            }
            ax += vx;
            ay += vy;
            az += vz;
            vx *= 0.99;
            vy = vy * 0.99 - 0.05;
            vz *= 0.99;
            if ((x - ax) * vx + (z - az) * vz < 0.0) {
                break;
            }
        }
        return least;
    }

    private static Vector flat(Location from, Location to) {
        Vector v = new Vector(to.getX() - from.getX(), 0.0, to.getZ() - from.getZ());
        return v.lengthSquared() < 1.0E-6 ? null : v.normalize();
    }
}
