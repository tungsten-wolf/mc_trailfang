package dev.trailfang;

import io.papermc.paper.event.entity.EntityCollideWithEntityEvent;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.util.Vector;

final class SingleFile implements Listener {
    private final TrailFang app;
    private final Map<UUID, Boolean> openFloor = new HashMap<>();
    private long lastCheck = -1L;

    SingleFile(TrailFang app) {
        this.app = app;
    }

    static boolean samePack(UUID a, UUID b) {
        return a != null && a.equals(b);
    }

    static boolean allowPush(boolean grounded, boolean activeLine, boolean danger, int supportedCells) {
        return grounded && !activeLine && !danger && supportedCells == 9;
    }

    static boolean safeNeighbor(boolean wall, boolean flat, boolean stepUp, boolean stepDown, boolean hazard) {
        return !hazard && (wall || flat || stepUp || stepDown);
    }

    private static boolean safeCell(Location cell) {
        Block at = cell.getBlock();
        if (!Landing.danger(at.getType()) && !at.isLiquid()) {
            Block below = cell.clone().subtract(0.0, 1.0, 0.0).getBlock();
            if (Landing.danger(below.getType())) {
                return false;
            } else if (!at.isPassable()) {
                return true;
            } else if (Landing.platform(cell)) {
                return true;
            }

            return !Landing.platform(cell.clone().add(0.0, 1.0, 0.0)) && !Landing.platform(cell.clone().add(0.0, 2.0, 0.0))
                ? Landing.platform(cell.clone().subtract(0.0, 1.0, 0.0)) || Landing.platform(cell.clone().subtract(0.0, 2.0, 0.0))
                : true;
        }

        return false;
    }

    private boolean room(Wolf w) {
        Companion c = this.app.pet(w);
        if (c != null && !w.isInsideVehicle() && !w.isLeashed()) {
            Location at = w.getLocation().toBlockLocation().add(0.5, 0.0, 0.5);
            boolean steppingUp = w.getVelocity().getY() > 0.0 && w.getFallDistance() < 0.5 && !w.isInWater() && !c.motion.airborne();
            boolean grounded = (w.isOnGround() || steppingUp) && !w.isInWater() && !c.motion.airborne();
            if (grounded && c.escape == null && c.kite == null && c.intercept == null) {
                boolean danger = Hazards.margin(this.app.hazards.scan(at), Hazards.body(at)) < 2.0;
                int supported = 0;

                for (int x = -1; x <= 1; x++) {
                    for (int z = -1; z <= 1; z++) {
                        Location cell = at.clone().add(x, 0.0, z);
                        if (x == 0 && z == 0 ? !Landing.platform(cell) && !steppingUp : !safeCell(cell)) {
                            return false;
                        }

                        supported++;
                    }
                }

                return allowPush(grounded, false, danger, supported);
            }

            return false;
        }

        return false;
    }

    private boolean open(Wolf w) {
        if (this.lastCheck != this.app.time) {
            this.lastCheck = this.app.time;
            this.openFloor.clear();
        }

        return this.openFloor.computeIfAbsent(w.getUniqueId(), id -> this.room(w));
    }

    private static void separate(Wolf w, double dx) {
        if (!w.isSitting() && w.hasAI()) {
            Vector velocity = w.getVelocity();
            if (Math.hypot(velocity.getX(), velocity.getZ()) < 0.04) {
                w.setVelocity(velocity.setX(dx));
            }
        }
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
                    if (this.open(a) && this.open(b)) {
                        if (a.getLocation().distanceSquared(b.getLocation()) < 0.0025) {
                            double sign = a.getEntityId() < b.getEntityId() ? 1.0 : -1.0;
                            separate(a, 0.055 * sign);
                            separate(b, -0.055 * sign);
                        }
                    } else {
                        event.setCancelled(true);
                    }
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
