package dev.trailfang;

import io.papermc.paper.event.entity.EntityCollideWithEntityEvent;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.util.Vector;

/**
 * Who pushes whom. Two wolves of one pack push each other apart like any other mobs, on land, in water, in a fight and in
 * flight. There are three exceptions, and the third one ends by itself:
 * a push towards a drop or something hot is turned along the edge, and only left out when there is no safe side at all;
 * a planned jump is not knocked off its line; and a hunted wolf in a tunnel may squeeze past the packmates in its way.
 */
final class SingleFile implements Listener {
    /** Vanilla pushes this hard at most. */
    private static final double PUSH = .05;
    /** How far the middle of a pushed wolf may end up. The body is .3 wide to each side. */
    private static final double[] AHEAD = {.3, .6};
    static final int SQUEEZE = 30, AGAIN = 60;

    private final TrailFang app;
    private final Map<UUID, Long> squeezing = new HashMap<>();

    SingleFile(TrailFang app) {
        this.app = app;
    }

    static boolean samePack(UUID a, UUID b) {
        return a != null && a.equals(b);
    }

    /** Somewhere a wolf can be pushed to. */
    interface Safe { boolean at(double dx, double dz); }

    private static boolean clear(Safe safe, double dx, double dz) {
        double length = Math.hypot(dx, dz);
        if (length < 1e-4) return true;
        for (double d : AHEAD) if (!safe.at(dx / length * d, dz / length * d)) return false;
        return true;
    }

    /** The push itself when it is safe, else the part of it that runs along the edge, else null. */
    static double[] turned(double dx, double dz, Safe safe) {
        if (clear(safe, dx, dz)) return new double[]{dx, dz};
        boolean x = clear(safe, 1, 0) && clear(safe, -1, 0), z = clear(safe, 0, 1) && clear(safe, 0, -1);
        if (x == z) return null;
        double length = Math.hypot(dx, dz);
        // Side by side on a beam. Each one needs a direction along it, and the two must differ.
        if (x) return new double[]{Math.abs(dx) < .01 ? dz < 0 ? -length : length : Math.copySign(length, dx), 0};
        return new double[]{0, Math.abs(dz) < .01 ? dx < 0 ? -length : length : Math.copySign(length, dz)};
    }

    /** A hunted wolf gets this long to squeeze past, then bodies are solid again for a while. */
    static boolean squeeze(Long since, long now) {
        return since == null || now - since <= SQUEEZE || now - since > SQUEEZE + AGAIN;
    }

    private static boolean safe(Location at, double dx, double dz) {
        World w = at.getWorld();
        double px = at.getX() + dx, pz = at.getZ() + dz;
        int x = Location.locToBlock(px), y = Location.locToBlock(at.getY() + .2), z = Location.locToBlock(pz);
        if (!w.isChunkLoaded(x >> 4, z >> 4)) return false;
        if (Footing.heat(w, px, at.getY(), pz, .35)) return false;
        var feet = CollisionPlane.sample(w, x, y, z);
        if (feet.danger) return false;
        if (feet.liquid || !feet.passable) return true;
        for (int d = 1; d <= 3; d++) {
            var floor = CollisionPlane.sample(w, x, y - d, z);
            if (floor.danger) return false;
            if (floor.liquid || !floor.passable) return true;
        }
        return false;
    }

    private static void nudge(Wolf w, double[] push) {
        if (push == null || w.isSitting() || !w.hasAI() || w.isInsideVehicle()) return;
        w.setVelocity(w.getVelocity().add(new Vector(push[0], 0, push[1])));
    }

    /** True when the game may push the two apart itself. */
    private boolean solid(Wolf a, Wolf b) {
        Companion one = this.app.pet(a), two = this.app.pet(b);
        if (one == null || two == null) return true;
        if (one.motion.airborne() || two.motion.airborne()) return false;
        if (this.squeezes(one, two) || this.squeezes(two, one)) return false;
        Location at = a.getLocation(), other = b.getLocation();
        double dx = at.getX() - other.getX(), dz = at.getZ() - other.getZ();
        double far = Math.max(Math.abs(dx), Math.abs(dz));
        boolean inside = far < .05;
        if (inside) {
            // The game leaves two bodies in one spot alone.
            dx = a.getEntityId() < b.getEntityId() ? 1 : -1;
            dz = 0;
            far = 1;
        }
        double scale = PUSH * Math.min(1, 1 / Math.sqrt(far)) / Math.sqrt(far);
        dx *= scale;
        dz *= scale;
        boolean calm = clear((x, z) -> safe(at, x, z), dx, dz) && clear((x, z) -> safe(other, x, z), -dx, -dz);
        if (calm && !inside) return true;
        nudge(a, turned(dx, dz, (x, z) -> safe(at, x, z)));
        nudge(b, turned(-dx, -dz, (x, z) -> safe(other, x, z)));
        return false;
    }

    /** Only while hunted, only where there is no way around, and only for a moment. */
    private boolean squeezes(Companion c, Companion other) {
        long now = this.app.time;
        if (c.escape == null || other.escape != null || !c.cranny.leaves(now)) return false;
        Long since = this.squeezing.get(c.wolf.getUniqueId());
        if (!squeeze(since, now)) return false;
        if (since == null || now - since > SQUEEZE) {
            this.squeezing.values().removeIf(t -> now - t > SQUEEZE + AGAIN);
            this.squeezing.put(c.wolf.getUniqueId(), now);
        }
        return true;
    }

    static Vector giveWay(Vector delta, Vector current) {
        delta = delta.clone().setY(0);
        if (!(delta.lengthSquared() < 1.0E-6) && !(current.lengthSquared() > 0.35)) {
            delta.normalize();
            double nudge = Math.min(0.084, Math.max(0.0, 0.105 - current.dot(delta)));
            return current.clone().add(delta.multiply(nudge));
        }

        return current;
    }

    private void letPass(Entity a, Entity b) {
        Wolf w = (Wolf)(a instanceof Wolf ? a : b);
        Player walker = (Player)(a instanceof Player ? a : b);
        Companion c = this.app.pet(w);
        if (c != null && c.pushedAt != this.app.time && c.free() && w.isOnGround() && !c.motion.airborne()) {
            Location at = w.getLocation();
            Vector delta = at.toVector().subtract(walker.getLocation().toVector()).setY(0);
            if (delta.lengthSquared() < 1.0E-6) {
                delta = walker.getLocation().getDirection().setY(0);
            }

            Vector v = giveWay(delta, w.getVelocity());
            Vector step = v.clone().setY(0);
            if (!(step.lengthSquared() < 1.0E-4)) {
                step.normalize().multiply(0.72);
                Location next = at.clone().add(step);
                if (Landing.platform(next) && c.motion.safePath(at, next) && !w.collidesAt(next)) {
                    c.pushedAt = this.app.time;
                    w.setVelocity(v);
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void collision(EntityCollideWithEntityEvent event) {
        List<Entity> pair = event.getEntities();
        if (pair.size() == 2) {
            if (!this.walksThrough(pair.get(0), pair.get(1)) && !this.walksThrough(pair.get(1), pair.get(0))) {
                if (pair.get(0) instanceof Wolf a
                    && pair.get(1) instanceof Wolf b
                    && a.isTamed()
                    && b.isTamed()
                    && samePack(a.getOwnerUniqueId(), b.getOwnerUniqueId())) {
                    if (!this.solid(a, b)) event.setCancelled(true);
                }
            } else {
                event.setCancelled(true);
                this.letPass(pair.get(0), pair.get(1));
            }
        }
    }

    private boolean walksThrough(Entity a, Entity b) {
        return a instanceof Wolf w && b instanceof Player p && w.isTamed() && this.app.pet(w) != null
            && (p.getUniqueId().equals(w.getOwnerUniqueId()) || TrustList.trusted(this.app, w.getOwnerUniqueId(), p.getUniqueId()));
    }
}
