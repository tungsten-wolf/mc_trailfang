package dev.trailfang;

import java.util.ArrayDeque;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/** Finish an ordinary swim even when the owner has already stopped within
 * the follow radius. Only the short surface path belongs to this controller. */
final class WaterExit {
    private static final int RANGE = 11, SIDE = 2 * RANGE + 1;
    private static final int[] DELTA = {1, -1, SIDE, -SIDE};
    private final ArrayDeque<Location> path = new ArrayDeque<>();
    private Location pad, anchor, failed, destination;
    private long last = -100, progress, retry, avoid, started, passed;
    private int surface;
    private long lifted = -100, returning = -100;
    private boolean guard;
    private Location approach;
    private long arrived, walking;

    void reset() {
        path.clear();
        pad = anchor = failed = destination = null;
        last = lifted = returning = walking = -100;
        approach = null;
        retry = avoid = 0;
    }

    boolean owns(Location at, long now) {
        return at != null && at == pad && now == last;
    }

    // A real waypoint has been passed. A failed turn or repeated bobbing
    // at the same lip never authorises an indefinite recall delay.
    boolean advancing(Location at, long now) {
        return owns(at, now) && passed > started && now - passed <= 14 && now - started <= 110;
    }

    // On leaving shallow flowing water the feet can be dry for several
    // ticks while still vertically level with the face of the bank.
    // Only keep the last checked stroke, never start a route in midair.
    boolean finishing(Companion c, long now) {
        if (pad == null || last != now - 1 || now - lifted > 15 || path.peekFirst() != pad) return false;
        var w = c.wolf;
        Location at = w.getLocation();
        if (at.getWorld() != pad.getWorld() || w.getFallDistance() >= .7) return false;
        double d = OwnerIntent.horizontalSquared(at, pad);
        if (!w.isOnGround()) return now - lifted <= 14 && Math.abs(pad.getY() - at.getY()) < 1.05 && d < 1.75;
        // One paw on the bank can count as a landing with most of the
        // body still over water. Keep the next few dry steps on the pad.
        return d > .045 && d < .85 && Math.abs(pad.getY() - at.getY()) < .001
            && EdgeStop.support(at, .035, at.getY()) < at.getY() - .001;
    }

    private void abandon(long now, boolean stuck) {
        if (stuck) {
            failed = pad;
            avoid = now + 56;
        }
        path.clear();
        pad = destination = null;
        lifted = -100;
        retry = now + (stuck ? 1 : 4);
    }

    private static boolean clear(Companion c, Location water) {
        // A waterlogged lower slab can support the swimmer. Neither a
        // waterlogged wall nor a low deck can be traversed in the same way.
        return Traversal.loaded(water) && ShoreApproach.waterBlock(water.getBlock())
            && water.getWorld().getWorldBorder().isInside(water)
            && Landing.safeStep(water) && !c.wolf.collidesAt(water);
    }

    private static Location bank(Companion c, Location at) {
        if (!Traversal.loaded(at) || !Landing.safeStep(at) || ShoreApproach.waterBlock(at.getBlock())
                || ShoreApproach.waterBlock(at.clone().subtract(0, 1, 0).getBlock())) return null;
        Location level = Traversal.surface(c, at, .501, .19);
        // The grass beside a river is often a block higher than its water.
        return level != null || at.getBlock().isPassable() ? level : Traversal.surface(c, at, 1.001, .19);
    }

    // A single dry square at the bottom of a cliff can be the nearest
    // bank and still strand the whole pack. Prefer an exit with at least
    // one usable dry step. Very near the goal even a single block helps.
    static double exitCost(double base, double distanceSq, boolean room) {
        if (room) return base;
        // A tiny island next to the owner is usable. A pocket far from
        // them with only water behind it cannot finish the follow.
        return distanceSq <= 25.0 ? base + 10.0 : Double.POSITIVE_INFINITY;
    }

    static boolean room(Companion c, Location landing, Location home) {
        if (landing.distanceSquared(home) < 2.25) return true;
        for (int d : DELTA) {
            Location beside = landing.clone().add(Math.abs(d) == 1 ? d : 0, 0, d / SIDE);
            if (!Traversal.loaded(beside)) continue;
            Location pad = Traversal.surface(c, beside, 1.001, 1.001);
            if (pad != null && !ShoreApproach.water(pad)
                    && !Landing.touchesSculk(pad)) return true;
        }
        return c.sitHome == null && c.app.cfg.trek && c.app.cfg.jump && c.app.atlas != null
            && landing.getY() == landing.getBlockY() && !Landing.touchesSculk(landing)
            && AtlasSearch.bankTurn(c.app.atlas.live(landing.getWorld()), landing.getBlockX(),
                landing.getBlockY(), landing.getBlockZ());
    }

    // Flood connected water at the current breathing height. Each node is a
    // block centre. Never cut diagonally through the wall of a small cove.
    private boolean find(Companion c, Location at, Location owner, long now) {
        int base = SIDE * RANGE + RANGE, best = -1;
        int[] prev = new int[SIDE * SIDE], queue = new int[SIDE * SIDE];
        queue[0] = prev[base] = base;
        int next = 1, head = 0;
        double cost = Double.POSITIVE_INFINITY;
        Location chosen = null;
        int turn = Math.floorMod(c.wolf.getEntityId(), 4);
        for (int d = 1; d <= RANGE && d <= cost && head < next; d++) {
            int stop = next;
            while (head < stop) {
                int pos = queue[head++];
                for (int j = 0; j < 4; j++) {
                    int idx = pos + DELTA[(turn + j) % 4];
                    if (prev[idx] != 0) continue;
                    prev[idx] = pos;
                    Location sample = cell(at, idx);
                    if (!Traversal.loaded(sample)) continue;
                    if (ShoreApproach.waterBlock(sample.getBlock())) {
                        if (clear(c, sample)) queue[next++] = idx;
                        continue;
                    }
                    sample.setY(surface);
                    double gap = OwnerIntent.horizontalSquared(sample, owner);
                    if (gap > 100 || d + .16 * gap >= cost) continue;
                    Location landing = bank(c, sample);
                    if (landing == null || now < avoid && failed != null && failed.getWorld() == at.getWorld()
                            && failed.distanceSquared(landing) < .25) continue;
                    // Leaving beside the owner beats swimming across to an
                    // unrelated shore. A level shelf beats a high lip.
                    double score = d + .16 * gap + Math.max(0, landing.getY() - surface) * 2;
                    if (score < cost) score = exitCost(score, landing.distanceSquared(owner), room(c, landing, owner));
                    if (score < cost) {
                        cost = score;
                        best = pos;
                        chosen = landing;
                    }
                }
            }
        }
        if (chosen == null) return false;
        started = passed = now;
        destination = owner;
        pad = chosen;
        path.addFirst(chosen);
        for (int i = best; i != base; i = prev[i]) path.addFirst(cell(at, i));
        anchor = at;
        progress = now;
        return true;
    }

    private Location cell(Location at, int i) {
        return new Location(at.getWorld(), at.getBlockX() + i % SIDE - RANGE + .5,
            surface - .47, at.getBlockZ() + i / SIDE - RANGE + .5);
    }

    boolean landedNearPost(long now) {
        return guard && now >= last && now - last <= 120;
    }

    boolean returning(Location home, long now) {
        return guard && (returning == now && destination == home && pad != null
                || walking == now && approach == home);
    }

    // Slow the last few steps before sitting. Nestling into the assigned
    // spot helps the next swimmer file past without repeatedly standing up.
    boolean arrive(Companion c, long now) {
        var w = c.wolf;
        Location seat = c.sitHome;
        if (!landedNearPost(now) || seat == null || !Enclosure.ready(c)
                || w.getTarget() != null || c.inCombat() || c.pressure.fleeing(now)
                || c.sidestep.leads(now) || c.shoved.on(w, now) || c.errand != null || c.exile != null
                || c.sitAlertUntil > now || !Precision.controlled(w)
                || !c.free() || !c.app.cfg.enhancedFollowPathfinding) return false;
        Location here = w.getLocation();
        if (seat.getWorld() != here.getWorld() || Math.abs(seat.getY() - here.getY()) > .04) return false;
        double distance = here.distance(seat);
        if (distance > 1.85 || distance < .15 || c.hazardAt(here) || c.hazardAt(seat)) return false;
        if (approach != seat) {
            arrived = now;
            approach = seat;
        }
        if (now - arrived >= 20) return false;
        Location end = Traversal.walk(c, here, seat, true);
        if (end == null || Math.abs(end.getY() - seat.getY()) > .04 || ShoreApproach.water(end)
                || Landing.touchesSculk(end) || !c.motion.safeCombatPath(here, seat)) return false;
        double speed = Math.min(c.app.cfg.followSpeed, Math.clamp(distance * .75, .36, .94));
        if (!SurfaceRun.order(c, seat, speed)) return false;
        walking = now;
        return true;
    }

    // The guard goes back to its actual post. Do not issue orders for a
    // seated guard, during a pursuit, or when a flooded post needs repair.
    void toPost(Companion c, long now) {
        var w = c.wolf;
        if (!c.app.cfg.enhancedFollowPathfinding || c.sitHome == null
                || !w.isInWater() && !finishing(c, now)
                || now < c.sitAlertUntil || now < c.recallUntil
                || c.errand != null || c.exile != null || c.retreating || c.fetch != null
                || c.emergencyRescue || c.pressure.fleeing(now) || c.diving.active || c.motion.airborne()
                || w.getTarget() != null || !c.free() || c.sitHome.getWorld() != w.getWorld()
                || !Traversal.loaded(c.sitHome) || !Landing.platform(c.sitHome)
                || c.hazardAt(c.sitHome) || ShoreApproach.water(c.sitHome)) return;
        if (swim(c, c.sitHome, w.getWidth(), true, now) != null) returning = now;
    }

    Location step(Companion c, Player owner, long now) {
        if (owner.isInWater() || owner.isInLava() || owner.isFlying() || owner.isGliding()
                || owner.isInsideVehicle() || owner.getWorld() != c.wolf.getWorld() || WingLanding.waiting(owner, now)) {
            reset();
            return null;
        }
        return swim(c, owner.getLocation(), owner.getWidth(), false, now);
    }

    private Location swim(Companion c, Location home, double width, boolean post, long now) {
        var w = c.wolf;
        if (!w.isInWater() && !finishing(c, now)) return null;
        // Vanilla bobbing can leave the water flag false for a few ticks
        // without a single horizontal step. Keep the progress clock while
        // waiting at the same lip. Never resume a stale route or landing.
        if (guard != post || post && destination != null && destination != home
                || now - last > 1 && (pad != null || now - last > 8)) reset();
        guard = post;
        last = now;
        if (w.isUnderWater()
                || w.getRemainingAir() < 100 || w.getFireTicks() > 0 || c.motion.needsRescue
                || c.paused || c.restricted || c.transferring || c.shoved.on(w, now)
                || c.sidestep.leads(now) || c.inCombat() || c.trek.active() || !Precision.controlled(w)
                || c.app.cfg.followSwimSpeed <= 0) {
            reset();
            return null;
        }

        Location at = w.getLocation();
        double gap = at.distanceSquared(home);
        // Start only with a supported owner. Once committed, a nearby
        // step up should not send a swimmer back toward the vertical face.
        if (gap > 144 || pad == null && EdgeStop.support(home, width * .5 - 1e-6, home.getY()) < home.getY() - .0625
                || destination != null && (destination.getWorld() != w.getWorld()
                || Math.abs(destination.getY() - home.getY()) > 3.5
                || OwnerIntent.horizontalSquared(destination, home) > 9)) {
            reset();
            return null;
        }
        if (anchor == null || anchor.getWorld() != w.getWorld() || OwnerIntent.horizontalSquared(at, anchor) > .16) {
            anchor = at;
            progress = now;
        }
        if (pad == null) {
            // Farther out, honour an ordinary path while it is making progress.
            if (now < retry || (gap > 36 || w.getPathfinder().hasPath() && gap >= 9)
                    && now - progress < 14 && !c.trek.retryBank(now)) return null;
            surface = at.getBlockY() + 1;
            if (!Traversal.loaded(at)) return null;
            if (!ShoreApproach.waterBlock(at.getBlock())) surface--;
            if (!clear(c, cell(at, RANGE * SIDE + RANGE)) || !c.app.reserveSurface()
                    || !CollisionPlane.reserveLocalScan(c.app)) return null;
            if (!find(c, at, home, now)) {
                retry = now + 16 + Math.floorMod(w.getEntityId(), 8);
                return null;
            }
        }
        if (now - progress > 18 || now - passed > 28 || now - started > 135) {
            abandon(now, true);
            return null;
        }

        while (path.size() > 1 && OwnerIntent.horizontalSquared(at, path.getFirst()) < .15) {
            path.removeFirst();
            passed = now;
        }
        Location aim = path.getFirst();
        boolean out = aim == pad;
        // A block can change while swimming. Check before every order,
        // including the supporting shape under the final two paws.
        if (out && w.isInWater() && high(aim)) {
            WaterHop hop = c.hop;
            // Close to the wall it leaps. Farther off it keeps swimming at the level of the water.
            if (OwnerIntent.horizontalSquared(at, aim) < 1.2 && hop.start(c, aim, now)) {
                lifted = passed = now;
                return pad;
            }
        }
        if (c.hop.leaping()) return pad;
        if (OwnerIntent.horizontalSquared(at, aim) > 3.24
                || (out ? !standing(c) : !clear(c, aim) || c.hazardAt(aim))
                || !c.motion.safeCombatPath(at, aim)
                || !(out && high(aim)) && Traversal.clips(at, aim, w.getWidth() * .5, w.getHeight())) {
            abandon(now, false);
            return null;
        }
        double speed = Math.min(Pace.WALK, c.app.cfg.catchUpSpeed) * c.app.cfg.followSwimSpeed;
        if (w.getPathfinder().hasPath()) w.getPathfinder().stopPathfinding();
        if (!Precision.steer(w, aim, speed)) {
            abandon(now, false);
            return null;
        }
        if (out && w.isInWater()) {
            lifted = now;
            Surf.lift(c, at, aim);
        }
        return pad;
    }

    private boolean high(Location to) {
        return WaterHop.high(surface - .11, to);
    }

    private boolean standing(Companion c) {
        Location sample = pad.clone();
        sample.setY(surface);
        Location current = bank(c, sample);
        return current != null && Math.abs(current.getY() - pad.getY()) < .001;
    }
}
