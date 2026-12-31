package dev.trailfang;

import java.util.List;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

/** One short walk, after an owner's push or off a real block being mined.
 * A dangerous nudge from the owner becomes a walk before the impulse is applied. */
final class StepAside {
    private static final double[] SHORT = {1.45, 2.05}, EXIT = {1.45, 2.05, 3};
    private final Vector digging;
    private final UUID source;
    private long until;
    private boolean steering;
    private final Location origin;
    private final Vector axis;
    private final long began;
    private Location spot, hold, exitCell;
    private long retry, settledUntil;
    private boolean clear, narrowExit;

    private StepAside(Companion c, Vector digging, Player by) {
        this.digging = digging;
        this.began = c.app.time;
        this.until = began + 40;
        this.source = by.getUniqueId();
        this.origin = c.wolf.getLocation();
        this.axis = origin.toVector().subtract(by.getLocation().toVector()).setY(0);
        if (axis.lengthSquared() < .001) axis.copy(by.getLocation().getDirection()).setY(0);
        if (axis.lengthSquared() > .001) axis.normalize();
        else axis.setX(1);
    }

    private static void replace(Companion c, StepAside next) {
        if (c.aside != null) c.aside.release(c);
        c.aside = next;
    }

    static void pushed(Companion c, Player owner, Vector push) {
        if (c.sitHome == null && c.free() && c.ownedBy(owner) && Math.hypot(push.getX(), push.getZ()) > .02)
            replace(c, new StepAside(c, null, owner));
    }

    /** Use the actual direction, including momentum. Stop checking at a wall.
     * An ordinary wall or a through corridor is not a corner. */
    static boolean instead(Companion c, Player owner, Vector push) {
        if (c == null || !c.ownedBy(owner)) return false;
        // One that sits goes wherever its owner pushes it, also towards lava or over an edge.
        // So does one that has just got up next to that lava, and is only on its way back to its seat.
        if (c.wolf.isSitting() || c.sitHome != null && c.wolf.getTarget() == null || !c.free()) return false;
        double speed = Math.hypot(push.getX(), push.getZ());
        boolean posted = c.sitHome != null;
        if (speed <= .02 || !unsafe(c.wolf, push, speed, !posted)) return false;
        StepAside prior = c.aside;
        if (c.sitHome == null && prior != null && prior.exitCell != null && prior.hold != null
                && prior.source.equals(owner.getUniqueId()) && prior.origin.getWorld() == c.wolf.getWorld()
                && prior.origin.distanceSquared(c.wolf.getLocation()) < 1) {
            // Keep the original square while waiting. A second tap must not
            // move the reference to a paw already over the edge of that square.
            prior.until = c.app.time + 40;
            prior.retry = c.app.time;
            return true;
        }
        StepAside cue = new StepAside(c, null, owner);
        // A wolf can already straddle the last two cells of a cul-de-sac.
        // Clear the one pinned against the wall, even when the centre of its
        // body just passed the seam before the player tapped it.
        Location cell = cue.origin.toBlockLocation().add(.5,0,.5);
        double toe = c.wolf.getWidth() * .48 / speed;
        Location edge = cue.origin.clone().add(push.getX()*toe,0,push.getZ()*toe).toBlockLocation().add(.5,0,.5);
        if ((edge.getBlockX()!=cell.getBlockX() || edge.getBlockZ()!=cell.getBlockZ())
                && Manners.corner(edge) && !Manners.corner(cell)) cell = edge;
        cell.setY(cue.origin.getY());
        cue.exitCell = cell;
        if (posted) {
            // A hazard may already have woken a seated pet. Keep the sit order
            // even then, and never relocate a sentry away from its post.
            if (Enclosure.ready(c) && c.wolf.getTarget() == null && !Reputation.intervening(c)
                    && c.sitHome.getWorld() == c.wolf.getWorld() && c.sitHome.distanceSquared(cue.origin) <= 2.25) {
                RestingPost seat = Pack.state(c).seat;
                BoundingBox occupied = c.wolf.getBoundingBox().expand(.1, 0, .1);
                if (!seat.makeRoom(c, occupied::overlaps, c.app.time)) {
                    Location exit = cue.choose(c, cue.origin, owner.getLocation(), List.of());
                    if (exit != null) seat.nudge(c, exit, c.app.time);
                }
            }
            return true;
        }
        replace(c, cue);
        return true;
    }

    /** {@code corners} also counts a push into a corner. A wolf with a place to keep is pushed there like
     * anywhere else, except in the middle of a fight. */
    private static boolean unsafe(Wolf wolf, Vector push, double speed, boolean corners) {
        Location from = wolf.getLocation();
        if (corners && Manners.corner(from)) return true;
        double reach = Math.min(12, speed * 7.5 + .3);
        double dx = push.getX()/speed, dz = push.getZ()/speed;
        double half = wolf.getWidth() * .48;
        int steps = (int)Math.ceil(reach * 5);
        for (int i=1; i<=steps; i++) {
            double d = reach*i/steps;
            Location p = from.clone().add(dx*d,0,dz*d);
            if (!Landing.safeStep(p) || !p.getWorld().getWorldBorder().isInside(p)) return true;
            if (!p.getBlock().isPassable()) break;
            if (corners && Manners.pocket(p) || Footing.deep(p.getWorld(),p.getX(),p.getY(),p.getZ())
                    || Footing.heat(p.getWorld(),p.getX(),p.getY(),p.getZ(),half)
                    || !Landing.safeStep(p.clone().add(-dz*half,0, dx*half))
                    || !Landing.safeStep(p.clone().add( dz*half,0,-dx*half))) return true;
        }
        return false;
    }

    static boolean over(BoundingBox body, Vector cell) {
        return body.getMinX() < cell.getX()+.5 && body.getMaxX() > cell.getX()-.5
            && body.getMinZ() < cell.getZ()+.5 && body.getMaxZ() > cell.getZ()-.5;
    }

    boolean matches(UUID miner, Block floor) {
        return digging != null && source.equals(miner) && origin.getWorld()==floor.getWorld()
            && digging.getBlockX()==floor.getX() && digging.getBlockY()==floor.getY() && digging.getBlockZ()==floor.getZ();
    }

    static void mined(Companion c, Player miner, Block floor, long until) {
        if (c.sitHome != null || !c.free() || c.wolf.getWorld()!=floor.getWorld()) return;
        if (c.aside != null && c.aside.matches(miner.getUniqueId(), floor)) {
            c.aside.until = until;
        } else {
            Vector cell = floor.getLocation().toVector().add(new Vector(.5,.5,.5));
            if (over(c.wolf.getBoundingBox(),cell) && Math.abs(c.wolf.getY()-cell.getY()-.5)<=.56) {
                replace(c, new StepAside(c,cell,miner));
                c.aside.until = until;
            }
        }
    }

    private boolean clearOf(Wolf wolf, Location at) {
        if (digging != null) {
            BoundingBox body = wolf.getBoundingBox().shift(at.toVector().subtract(wolf.getLocation().toVector()));
            return !over(body.expand(.08,0,.08), digging);
        }
        if (exitCell != null && narrowExit) {
            BoundingBox body = wolf.getBoundingBox().shift(at.toVector().subtract(wolf.getLocation().toVector()));
            return !over(body, exitCell.toVector());
        }
        return Math.abs(Hunt.across(at,origin,axis)) > .87
            || narrowExit && Math.abs(Hunt.along(at,origin,axis)) > .91;
    }

    private boolean safe(Companion c, Location at, Location to, List<Companion> pack) {
        if (!Traversal.loaded(to) || !c.motion.safeCombatPath(at,to) || Landing.touchesSculk(to)
                || Footing.heat(to.getWorld(),to.getX(),to.getY(),to.getZ(),.37)
                || !to.getWorld().getNearbyLivingEntities(to,.56,.8,e -> e != c.wolf).isEmpty()) return false;
        for (Companion m : pack) {
            if (m == c || m.aside == null || m.aside.spot == null) continue;
            Location taken = m.aside.spot;
            if (taken.getWorld() == to.getWorld() && taken.distanceSquared(to) < 1) return false;
        }
        Location stand = Traversal.walk(c,at,to,true);
        if (stand != null) return stand.distanceSquared(to)<.04 && !c.wolf.collidesAt(to);
        // Already inside the ordinary fire buffer? A short, level exit may
        // run parallel to the fire, provided the actual paws never cross it.
        if (digging==null && exitCell==null || at.getY()!=to.getY() || !Heat.touches(at,.66) || c.hazardAt(to)
                || !Footing.clear(at,to,0) || Heat.entering(at,to,.4)) return false;
        int n = (int)Math.ceil(at.distance(to)*8);
        for (int i=1; i<=n; i++) {
            Location p = at.clone().add(to.toVector().subtract(at.toVector()).multiply((double)i/n));
            if (!Traversal.loaded(p) || !Landing.platform(p) || c.wolf.collidesAt(p)
                    || Landing.touchesSculk(p) || Footing.heat(p.getWorld(),p.getX(),p.getY(),p.getZ(),.4)) return false;
        }
        return true;
    }

    private Location choose(Companion c, Location from, Location owner, List<Companion> pack) {
        Location best = null;
        double cost = Double.POSITIVE_INFINITY;
        narrowExit = false;
        int sign = (c.wolf.getEntityId() & 1)==0 ? 1 : -1;
        double[] radii = (digging != null || exitCell!=null) && Heat.touches(from,.66) ? EXIT : SHORT;
        // Idle movement may already have taken a step before the next AI tick.
        // Keep the original cell as reference so a 1-block exit isn't rounded
        // past the last free tile and into the owner's feet.
        Location center = exitCell != null && from.distanceSquared(origin)<1 ? exitCell : from;
        for (int i=0; i<8; i++) {
            double turn = sign * (i+2) * Math.PI/4;
            for (double length : radii) {
                Location to = center.clone().add(Math.cos(turn)*length, 0, Math.sin(turn)*length)
                    .toBlockLocation().add(.5,0,.5);
                to.setY(from.getY());
                double d = center.distance(to);
                if (d<.85 || d>3.1 || to.distanceSquared(owner)<.87 || !Traversal.loaded(to)
                        || WorkSpace.doorway(to.getBlock().getType())) continue;
                // In a one-wide tunnel, vacate the original square only when
                // there is no side exit. Never squeeze through the owner.
                boolean narrow = digging == null && Math.abs(Hunt.across(to,origin,axis)) <= .87;
                if (narrow) {
                    Location anchor = exitCell != null ? exitCell : origin;
                    double along = Hunt.along(to,anchor,axis);
                    if (Math.abs(along) <= .91 || Hunt.along(to,owner,axis) < .92
                            || exitCell != null && along>0 && Manners.corner(to)) continue;
                } else if (!clearOf(c.wolf,to)) continue;
                double score = Math.abs(1.95-d) + Math.abs(Hunt.along(to,from,axis))*.6
                    + (Manners.poor(to) ? 2 : 0) + (narrow ? 8 : 0);
                if (score >= cost) continue;
                Location stand = Traversal.surface(c,to,.56,.55);
                if (stand == null || stand.getY() > Math.max(from.getY(),owner.getY())+.12
                        || !safe(c,from,stand,pack)) continue;
                best = stand;
                narrowExit = narrow;
                cost = score;
            }
        }
        return best;
    }

    boolean walk(Companion c, Player owner, List<Companion> pack, long now) {
        Wolf w = c.wolf;
        if (now < began || now>until || !c.free() || c.sitHome != null || c.retreating || c.called()
                || c.inCombat() || c.fetch != null || w.getTarget() != null || Decision.urgent(c,now)
                || w.getWorld()!=origin.getWorld() || WingLanding.waiting(owner,now)) return false;
        Location at = w.getLocation();
        if (at.distanceSquared(origin)>36 || at.distanceSquared(owner.getLocation())>64) return false;
        if (!w.isOnGround() || w.isInWater() || c.shoved.on(w,now)) return now-began<18;
        if (c.rest.spot!=null) return false;
        if (clearOf(w,at)) {
            // Let all four paws clear the block, then leave the work line alone briefly.
            if (!clear) { clear=true; settledUntil=now+15; }
            if (now>=settledUntil && digging==null) return false;
            if (spot==null) spot=at;
        } else {
            clear=false;
            if (spot!=null && at.distanceSquared(spot)<.01) spot=null;
            if (spot==null && now>=retry) {
                spot=choose(c,at,owner.getLocation(),pack);
                retry=now+5;
            }
        }
        if (spot!=null) {
            if (clear && at.distanceSquared(spot)<=.14 &&
                    (c.hazardAt(at) || Heat.touches(at,.39))) return false;
            if ((!clear || at.distanceSquared(spot)>.14) && !safe(c,at,spot,pack)) { spot=null; return false; }
            c.rest.spot=spot;
            boolean there = clear && at.distanceSquared(spot)<.14;
            steering = there || Precision.steer(w, spot, Pace.WALK);
        } else if (exitCell != null && !c.hazardAt(at)) {
            // The only exit may be where the owner stands. Keep ordinary
            // tunnel following from walking through them between retries.
            c.rest.spot = hold = at;
            steering = true;
        }
        if (steering && (spot != null || hold != null) && w.getPathfinder().hasPath())
            w.getPathfinder().stopPathfinding();
        return true;
    }

    boolean leading(Location to) {
        return to != null && (spot == to || hold == to) && steering;
    }

    void release(Companion c) {
        if (c.rest.spot == spot || c.rest.spot == hold) c.rest.spot = null;
        hold = null;
    }
}
