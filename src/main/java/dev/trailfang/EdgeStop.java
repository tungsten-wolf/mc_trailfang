package dev.trailfang;

import io.papermc.paper.event.entity.EntityMoveEvent;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Wolf;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

/** Protect the last foothold when coasting or pressed by a passing mob. */
final class EdgeStop {
    private EdgeStop() {}

    static boolean losingFooting(Companion c, Location from, Location to, double half) {
        Wolf w = c.wolf;
        boolean same = from.getBlockX() == to.getBlockX() && from.getBlockZ() == to.getBlockZ();
        double paws = w.getWidth() * .5 - 1e-6;
        if (w.getFallDistance() > .78) return false;
        if (landingStep(c, from, to, paws) || walkingOff(c, from, to, paws)) return true;
        boolean shifted = !Footing.sameBox(from.getX(), from.getY(), from.getZ(), to.getX(), to.getY(), to.getZ(), paws);
        if (same && !shifted) return false;
        if (shifted && w.isOnGround() && losesBank(from, to, paws)) return true;
        if (!passive(c, from, to)) return false;

        // Only look up neighbours when stepping into unsupported space.
        World world = from.getWorld();
        int floor = Location.locToBlock(from.getY() + .001) - 1;
        if (floor < world.getMinHeight() || floor >= world.getMaxHeight()
            || !world.isChunkLoaded(to.getBlockX() >> 4, to.getBlockZ() >> 4)
            || !world.getBlockAt(to.getBlockX(), floor, to.getBlockZ()).isPassable()) {
            return false;
        }
        double dx = to.getX() - from.getX(), dz = to.getZ() - from.getZ();
        if (same) {
            return losesEdge(from, to, paws) && !WayDown.planned(c, to) && !Shortcut.over(c)
                && pressed(w, from, dx, dz, false);
        }
        if (!pressed(w, from, dx, dz, true)) return false;
        // The centre may be above a harmless step while one paw is over lava.
        for (int x = to.getBlockX() - 1; x <= to.getBlockX() + 1; x++) {
            for (int z = to.getBlockZ() - 1; z <= to.getBlockZ() + 1; z++) {
                if (Math.abs(to.getX() - x - .5) > .5 + half || Math.abs(to.getZ() - z - .5) > .5 + half) continue;
                if (Footing.deep(world, x + .5, from.getY(), z + .5)) return true;
            }
        }
        return false;
    }

    // During one physics tick the vertical part of a fall may touch a
    // real top face and the horizontal part then clear it entirely. The
    // next tick would start unsupported, too late for a walking check.
    private static boolean landingStep(Companion c, Location from, Location to, double paws) {
        Wolf w = c.wolf;
        double y = to.getY();
        if (from.getY() <= y + 1e-6 || !w.isOnGround() || w.isInWater() || w.isInLava()
                || c.goal == null || !c.app.cfg.enhancedFollowPathfinding || c.goal.busy()
                || c.sitHome != null || c.retreating || c.inCombat() || w.getTarget() != null
                || c.motion.airborne() || c.diving.active || c.app.time < c.dropsUntil
                || c.shoved.on(w, c.app.time) || c.escape != null || c.kite != null
                || c.intercept != null || c.fetch != null || c.called()
                || !Traversal.loaded(to) || !Traversal.loaded(from)) return false;
        int floor = Location.locToBlock(y - 1e-6);
        if (floor < to.getWorld().getMinHeight()) return false;
        var under = CollisionPlane.sample(to.getWorld(), to.getBlockX(), floor, to.getBlockZ());
        if (under.fullCube() || under.waterBlock()) return false;
        var owner = c.owner();
        if (owner == null || owner.getWorld() != to.getWorld() || owner.getY() < y - .6
                || owner.isInWater() || owner.isGliding() || owner.isFlying()) return false;
        // Even a painless two-block slip can leave the wolf unable
        // to follow the owner uphill. Never interrupt a planned drop.
        double bottom = takeoffFloor(y, owner.getY() > y + AtlasBody.STEP);
        if (support(to, paws, bottom) >= bottom - .001
                || Math.abs(support(from, paws, y) - y) > 1e-6
                || WayDown.planned(c, to) || Shortcut.over(c)) return false;
        Location landing = from.clone();
        landing.setY(y);
        return !w.collidesAt(landing) && !Heat.touches(landing, .34);
    }

    // A block in the column may be a vertical trapdoor or the tip of a
    // rod. Its collision shape need not be under the paws. Also test the
    // last step on the same block, e.g. coasting round an icy bend.
    static boolean walkingOff(Companion c, Location from, Location to, double paws) {
        Wolf w = c.wolf;
        long now = c.app.time;
        if (!w.isOnGround() || w.isInWater() || Math.abs(from.getY() - to.getY()) > 1e-6
                || c.sitHome != null || c.inCombat() || c.retreating || w.getTarget() != null
                || now < c.dropsUntil || c.motion.airborne() || c.diving.active
                || Trek.leads(c, now) && !c.trek.walking(now)) return false;

        World world = from.getWorld();
        double y = from.getY();
        int x = to.getBlockX(), z = to.getBlockZ(), floor = Location.locToBlock(y - 1e-6);
        if (floor < world.getMinHeight() || floor >= world.getMaxHeight()
                || !world.isChunkLoaded(x >> 4, z >> 4)) return false;
        // Most steps cost only a lookup in the current tick's collision plane.
        if (CollisionPlane.sample(world, x, floor, z).fullCube()) return false;
        double safe = y - FallGuard.HARMLESS;
        double landing = support(to, paws, safe);
        if (landing >= y - .60 || support(from, paws, y) < y - 1e-6
                || WayDown.planned(c, to) || Shortcut.over(c)) return false;
        // A dry destination alone does not guarantee a dry stroll.
        // An aim behind a packmate can take the last paw off the bank.
        // Stop at that step only, never once the wolf is already falling.
        if (c.goal != null && !c.goal.busy() && !c.goal.followingOwner()) {
            if (landing >= safe - .001 && Station.tooLow(c, from, landing) && !c.shoved.on(w, now)) return true;
            int bottom = Math.max(world.getMinHeight(), Location.locToBlock(Math.max(landing, safe)));
            for (int h = floor; h >= bottom; --h) {
                var block = CollisionPlane.sample(world, x, h, z);
                if (block.passable && block.waterBlock() && Station.dryRest(c, c.owner(), from)) return true;
            }
        }
        if (landing >= safe - 1e-6) {
            // A rod two blocks down may be under a paw now but behind it
            // by the time gravity brings the wolf there. Allow for drag
            // and the last stride, without modifying a real fall.
            double carry = coast(y - landing);
            Location ahead = to.clone().add((to.getX() - from.getX()) * carry, 0,
                    (to.getZ() - from.getZ()) * carry);
            // A narrow cap can catch a foot but leave nowhere to turn.
            // A resting wolf has no reason to descend to a perch like
            // that. Keep the actual footprint for a deliberate crossing.
            boolean roaming = c.goal != null && !c.goal.followingOwner() && !Trek.leads(c, now)
                && c.escape == null && c.intercept == null && c.fetch == null && !c.called();
            if (support(ahead, paws, safe, roaming) >= safe - 1e-6) return false;
        }
        // Keep voluntary entry into actual water and ladders. A waterlogged
        // closed shape beside a ledge does not prove there is a pool below.
        for (int h = floor; h >= world.getMinHeight() && h >= Location.locToBlock(safe) - 1; h--) {
            var cell = CollisionPlane.sample(world, x, h, z);
            if (cell.passable && cell.waterBlock() || org.bukkit.Tag.CLIMBABLE.isTagged(cell.type)) return false;
        }
        return true;
    }

    // Contact with the pack can leave only the back paw on a bridge
    // entrance. A new route starts at the centre of an unsupported cell.
    // Walk back onto one of the actual faces still touching the body.
    static boolean bankEdge(Companion c, Location at) {
        if (!c.wolf.isOnGround() || c.wolf.isInWater() || !Traversal.loaded(at)
                || at.getBlockY() <= at.getWorld().getMinHeight()) return false;
        return CollisionPlane.sample(at.getWorld(), at.getBlockX(), at.getBlockY() - 1, at.getBlockZ()).waterBlock()
            || perched(c, at);
    }

    // A path node can still ask for a step up with only a few millimetres
    // resting on the side of the trail. A single nudge during that jump
    // would put the wolf beyond the lower face. Walk back in first.
    static boolean perched(Companion c, Location at) {
        return perched(c, at, c.wolf.getWidth() * .25);
    }

    // The apex of an ordinary jump is just over 1.25 blocks. A
    // three-block descent on foot can hurt after a missed step up.
    static double takeoffFloor(double feet, boolean uphill) {
        return feet - FallGuard.HARMLESS + (uphill ? 1.26 : 0.0);
    }

    private static boolean perched(Companion c, Location at, double half) {
        if (at.getBlockY() <= at.getWorld().getMinHeight() || !Traversal.loaded(at)) return false;
        var below = CollisionPlane.sample(at.getWorld(), at.getBlockX(), at.getBlockY() - 1, at.getBlockZ());
        if (below.fullCube() || below.waterBlock() || c.app.time < c.dropsUntil || c.diving.active
                || c.escape != null || c.kite != null || c.trek.active() || c.shoved.on(c.wolf, c.app.time)) return false;
        var owner = c.goal != null && c.goal.followingOwner() ? c.owner() : null;
        boolean up = owner != null && owner.getWorld() == at.getWorld() && owner.getY() > at.getY() + AtlasBody.STEP;
        double floor = takeoffFloor(at.getY(), up);
        // Near a higher wall even a small amount of sideways momentum
        // can take the last paw off the edge before the jump lands.
        double landing = support(at, up ? .035 : half, floor);
        if (landing >= floor - .001 && (c.goal == null || c.goal.followingOwner()
                || !Station.tooLow(c, at, landing))) return false;
        return !WayDown.planned(c, at) && !Shortcut.over(c);
    }

    // After the owner stops there can be no path left. Do not leave the
    // wolf balanced on a sliver of a cliff waiting for the next shove.
    static boolean steady(Companion c, Location from) {
        Wolf w = c.wolf;
        if ((c.app.time + w.getEntityId()) % 3 != 0 || c.goal == null || c.goal.busy()
                || c.sitHome != null || c.intercept != null || c.fetch != null || c.called()
                || c.paused || c.returningHome || c.transferring || c.patrol != null || c.errand != null
                || !perched(c, from, .035) || w.getPathfinder().hasPath()) return false;
        var p = c.owner();
        return p != null && p.getWorld() == from.getWorld() && regain(c, from, p.getLocation());
    }

    static boolean regain(Companion c, Location from, Location owner) {
        Wolf w = c.wolf;
        if (!w.isOnGround() || w.isInWater() || w.isInLava() || w.getTarget() != null
                || c.inCombat() || c.retreating || c.motion.airborne() || c.sitHome != null
                || w.getFireTicks() > 0 || c.shoved.on(w, c.app.time) || !Traversal.loaded(from)
                || !Precision.controlled(w)) return false;
        double y = from.getY(), half = w.getWidth() * .5 - 1e-6;
        if (support(from, .035, y) >= y - .001 || support(from, half, y) < y - .001) return false;
        Location aim = null;
        double best = Double.POSITIVE_INFINITY;
        for (int x = Location.locToBlock(from.getX() - half); x <= Location.locToBlock(from.getX() + half); x++) {
            for (int z = Location.locToBlock(from.getZ() - half); z <= Location.locToBlock(from.getZ() + half); z++) {
                Location q = new Location(w.getWorld(), x + .5, y, z + .5);
                double score = q.distanceSquared(from) + .05 * q.distanceSquared(owner);
                if (score >= best || !Traversal.loaded(q) || Landing.touchesSculk(q)
                        || Traversal.surface(c, q, .001, .001) == null || !c.motion.safeCombatPath(from, q)
                        || Traversal.clips(from, q, half, w.getHeight())) continue;
                boolean clear = true;
                for (int i = 1; i < 5; i++) {
                    Location next = from.clone().add((q.getX() - from.getX()) * i / 5, 0, (q.getZ() - from.getZ()) * i / 5);
                    if (support(next, half, y) < y - .001 || w.collidesAt(next) || c.hazardAt(next)) {
                        clear = false;
                        break;
                    }
                }
                if (clear) {
                    aim = q;
                    best = score;
                }
            }
        }
        return aim != null && SurfaceRun.order(c, aim, Math.min(Pace.WALK, c.app.cfg.followSpeed));
    }

    static double coast(double drop) {
        return Math.min(5.5, .6 * Math.sqrt(2 * Math.max(0, drop) / .08));
    }

    // The warning box may cover lava both before and after a short step.
    // Check the actual paws when the last sliver of solid footing disappears.
    // Leave a running jump, an ongoing fall and lateral travel along the lip alone.
    static boolean losesBank(Location from, Location to, double paws) {
        double y = from.getY();
        if (Math.abs(y - to.getY()) > 1e-6) return false;
        World world = from.getWorld();
        int floor = Location.locToBlock(y - 1e-6);
        int x = to.getBlockX(), z = to.getBlockZ();
        return floor >= world.getMinHeight() && floor < world.getMaxHeight()
            && world.isChunkLoaded(x >> 4, z >> 4)
            && Heat.burns(world.getBlockAt(x, floor, z).getType())
            && support(to, paws, y) < y - 1e-6 && support(from, paws, y) >= y - 1e-6;
    }

    private static boolean passive(Companion c, Location from, Location to) {
        Wolf w = c.wolf;
        return c.sitHome == null && c.app.time >= c.dropsUntil && !c.inCombat() && !c.retreating
            && w.getTarget() == null && w.isCollidable() && !w.isInWater() && !c.motion.airborne()
            && (!Trek.leads(c, c.app.time) || c.trek.offCourse(from, to));
    }

    // The centre may already be outside the lip. In the last fraction of a
    // block a sideways contact can change the landing column. Only challenge
    // the step when the entire footprint would actually lose its support.
    static boolean losesEdge(Location from, Location to, double paws) {
        World world = from.getWorld();
        double y = from.getY();
        if (Math.abs(to.getY() - y) > 1e-6
            || !Footing.deep(world, to.getX(), y, to.getZ(), FallGuard.HARMLESS - 1)
            || support(from, paws, y) < y - 1e-6 || support(to, paws, y) >= y - 1e-6) return false;
        // A three-block drop is normally harmless. A mob jumping back up can
        // push a falling wolf sideways onto deeper ground or into lava.
        for (int x = to.getBlockX() - 1; x <= to.getBlockX() + 1; x++) {
            for (int z = to.getBlockZ() - 1; z <= to.getBlockZ() + 1; z++) {
                if (Footing.deep(world, x + .5, y, z + .5)) return true;
            }
        }
        return false;
    }

    private static boolean pressed(Wolf w, Location from, double dx, double dz, boolean separating) {
        // A taller mob can touch the shoulders from one block higher.
        // Just before losing the very last foothold, also allow for one
        // block of separation below. A jumping mob can close it in the fall.
        double x = from.getX(), y = from.getY(), z = from.getZ(), r = w.getWidth() * .5 + .035;
        BoundingBox body = new BoundingBox(x - r, separating ? y : y - 1, z - r, x + r, y + w.getHeight(), z + r);
        return !from.getWorld().getNearbyLivingEntities(from, .98, 1.1, e -> e instanceof Mob other && other != w
            && other.getWidth() >= 1.2 && other.isCollidable() && other.getTarget() == null
            && (!separating || (from.getX() - other.getX()) * dx + (from.getZ() - other.getZ()) * dz > 0)
            && other.getBoundingBox().overlaps(body)
            && !w.getCollidableExemptions().contains(other.getUniqueId())
            && !other.getCollidableExemptions().contains(w.getUniqueId())).isEmpty();
    }

    // A sequence of rejected steps can store the shove until the first
    // unblocked tick. Leave both tangential motion and real knockback alone.
    private static void deflect(Companion c, Location from, Location to, boolean forced) {
        if (!forced && !passive(c, from, to)) return;
        Wolf w = c.wolf;
        double dx = to.getX() - from.getX(), dz = to.getZ() - from.getZ();
        Vector v = w.getVelocity();
        if (removePush(v, dx, dz) && (forced || pressed(w, from, dx, dz, true))) w.setVelocity(v);
    }

    static boolean removePush(Vector v, double dx, double dz) {
        double projection = v.getX() * dx + v.getZ() * dz;
        if (projection <= 0 || dx * dx + dz * dz < 1e-7) return false;
        double factor = projection / (dx * dx + dz * dz);
        v.setX(v.getX() - factor * dx).setZ(v.getZ() - factor * dz);
        return true;
    }

    /** Top surface actually beneath a paw. A solid may project above its own block. */
    static double support(Location at, double half, double bottom) {
        return support(at, half, bottom, false);
    }

    static double support(Location at, double half, double bottom, boolean roaming) {
        World world = at.getWorld();
        double x = at.getX(), z = at.getZ(), best = Double.NEGATIVE_INFINITY;
        int lowest = Math.max(world.getMinHeight(), Location.locToBlock(bottom) - 1);
        int highest = Math.min(at.getBlockY(), world.getMaxHeight() - 1);
        for (int i = Location.locToBlock(x - half); i <= Location.locToBlock(x + half); i++) {
            for (int j = Location.locToBlock(z - half); j <= Location.locToBlock(z + half); j++) {
                if (!world.isChunkLoaded(i >> 4, j >> 4)) continue;
                for (int h = lowest; h <= highest; h++) {
                    for (BoundingBox b : CollisionPlane.boxes(world, i, h, j)) {
                        if (roaming && (b.getWidthX() < .375 || b.getWidthZ() < .375
                                || b.getMinX() + i > x || b.getMaxX() + i < x
                                || b.getMinZ() + j > z || b.getMaxZ() + j < z)) continue;
                        double y = h + b.getMaxY();
                        if (y <= at.getY() + 1e-6 && y > best && b.getMinX() + i < x + half && b.getMaxX() + i > x - half
                            && b.getMinZ() + j < z + half && b.getMaxZ() + j > z - half) best = y;
                    }
                }
            }
        }
        return best;
    }

    // Paper has already run gravity and accumulated fall distance when this event
    // fires. Cancelling an unsupported descent repeatedly puts the body back at
    // the same Y while velocity and the server's fall counter keep increasing.
    static void brake(Companion c, EntityMoveEvent event, Location from, Location to, boolean forced) {
        Wolf wolf = c.wolf;
        deflect(c, from, to, forced);
        double drop = from.getY() - to.getY();
        if (drop <= 1e-6) {
            if (forced && Math.abs(drop) <= 1e-6 && wolf.isOnGround() && !wolf.isInWater()
                    && c.sitHome == null && !c.inCombat() && c.goal != null) c.goal.braked = c.app.time;
            event.setCancelled(true);
            return;
        }
        double pad = support(from, wolf.getWidth() * .5 - 1e-6, to.getY());
        if (pad < from.getY() - 1e-6) {
            Location down = to.clone();
            down.setX(from.getX());
            down.setZ(from.getZ());
            down.setY(Math.max(to.getY(), pad));
            event.setTo(down);
            if (pad > to.getY()) wolf.setFallDistance(rejected(wolf.getFallDistance(), pad - to.getY()));
            return;
        }
        event.setCancelled(true);
        wolf.setFallDistance(rejected(wolf.getFallDistance(), drop));
        var v = wolf.getVelocity();
        if (v.getY() < 0) wolf.setVelocity(v.setY(0));
    }

    static float rejected(float before, double undo) {
        return (float) Math.max(0, before - Math.max(0, undo));
    }
}
