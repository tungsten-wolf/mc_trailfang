package dev.trailfang;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.ShulkerBullet;
import org.bukkit.entity.SmallFireball;
import org.bukkit.util.Vector;

/** Track only live shots from mobs. A volley shares its projected paths between nearby wolves for one tick. */
final class Missiles {
    static final int HORIZON = 14;
    private final Map<UUID, Projectile> flying = new HashMap<>();
    private final Map<Cell, List<Flight>> nearby = new HashMap<>();
    private final Map<UUID, Flight> paths = new HashMap<>();
    private record Cell(UUID world, int x, int y, int z) {}

    void add(Projectile p) {
        if ((p instanceof AbstractArrow || p instanceof SmallFireball || p instanceof ShulkerBullet)
                && p.getShooter() instanceof Mob)
            flying.put(p.getUniqueId(), p);
    }

    void remove(Entity e) {
        if (e instanceof Projectile && !flying.isEmpty()) flying.remove(e.getUniqueId());
    }

    private static boolean stopped(Projectile p) {
        return !p.isValid() || p.isDead() || p.isOnGround() || p instanceof AbstractArrow a && a.isInBlock()
            || p.getTicksLived() > 100 || !(p.getShooter() instanceof Mob);
    }

    void tick() {
        if (!flying.isEmpty()) flying.values().removeIf(Missiles::stopped);
        nearby.clear();
        paths.clear();
    }

    boolean active() { return !flying.isEmpty(); }

    List<Flight> near(Location from) {
        if (flying.isEmpty()) return List.of();
        var w = from.getWorld();
        var cell = new Cell(w.getUID(),from.getBlockX()>>4,from.getBlockY()>>4,from.getBlockZ()>>4);
        return nearby.computeIfAbsent(cell, key -> {
            List<Flight> result = new ArrayList<>();
            Location center = new Location(w, key.x*16+8, key.y*16+8, key.z*16+8);
            var shots = flying.size() <= 32 ? flying.values() : w.getNearbyEntitiesByType(Projectile.class,center,34,25,34);
            for (Projectile p : shots) {
                if (p.getWorld()!=w || p.getTicksLived() < 1 || !flying.containsKey(p.getUniqueId())) continue;
                Location at = p.getLocation();
                if (Math.abs(at.getX()-center.getX())>34 || Math.abs(at.getY()-center.getY())>25
                        || Math.abs(at.getZ()-center.getZ())>34) continue;
                Flight shot = paths.computeIfAbsent(p.getUniqueId(), id -> trace(p));
                if (shot.length > 0) result.add(shot);
            }
            return result;
        });
    }

    /** Re-sample every tick. An accelerating fireball or homing bullet need not keep its old heading. */
    private static Flight trace(Projectile p) {
        Location at = p.getLocation();
        Vector v = p.getVelocity();
        Flight f = new Flight(at, p instanceof SmallFireball ? .95 : .78);
        boolean arrow = p instanceof AbstractArrow;
        Vector accel = p instanceof SmallFireball b ? b.getAcceleration() : null;
        int horizon = p instanceof ShulkerBullet ? 7 : HORIZON;
        for (int i=1; i<=horizon; i++) {
            double d = v.length();
            if (!(d > .04 && d <= 6)) break;
            Location next = at.clone().add(v);
            if (!WingLanding.loadedBetween(at,next) || !Traversal.loaded(next)) break;
            var hit = at.getWorld().rayTraceBlocks(at,v,d,FluidCollisionMode.NEVER,true);
            if (hit != null) {
                f.add(hit.getHitPosition());
                break;
            }
            f.add(next.toVector());
            if (arrow) {
                v.multiply(p.isInWater() ? .6 : .99);
                if (p.hasGravity()) v.setY(v.getY()-.05);
            } else if (accel != null) v.add(accel).multiply(.95);
            at = next;
        }
        return f;
    }

    /** Distance to the finite segment, not to the ray beyond a wall or behind the projectile. */
    static final class Flight {
        private final Vector[] points = new Vector[HORIZON+1];
        private int length;
        final double radius;
        Flight(Location origin, double radius) {
            points[0] = origin.toVector();
            this.radius = radius;
        }
        void add(Vector q) { points[++length] = q; }
        Vector direction() { return points[1].clone().subtract(points[0]).setY(0); }

        boolean approaching(Location q) {
            Vector origin = points[0];
            double x = q.getX()-origin.getX(), z = q.getZ()-origin.getZ();
            double dx = points[1].getX()-origin.getX(), dz = points[1].getZ()-origin.getZ();
            return x*x+z*z <= 676 && x*dx+z*dz >= -.08;
        }

        /** Negative clearance means the swept shot comes within the wolf's body and collision margin. */
        double clearance(Location from, double height, Vector velocity, double ax, double az) {
            double least = Double.POSITIVE_INFINITY;
            double x = from.getX(), z = from.getZ(), vx = velocity.getX(), vz = velocity.getZ();
            for (int i = 1; i <= length; i++) {
                x += vx + ax;
                z += vz + az;
                vx = (vx+ax)*.546;
                vz = (vz+az)*.546;
                Vector a = points[i-1], b = points[i];
                double dx = b.getX()-a.getX(), dz = b.getZ()-a.getZ();
                double u = Math.clamp(((x-a.getX())*dx+(z-a.getZ())*dz)/Math.max(1.e-8,dx*dx+dz*dz),0,1);
                double h = a.getY()+(b.getY()-a.getY())*u-from.getY();
                double above = Math.max(0,Math.max(-h,h-height));
                if (above > .45) continue;
                double ex = a.getX()+dx*u-x, ez = a.getZ()+dz*u-z;
                least = Math.min(least,ex*ex+ez*ez);
            }
            return Math.sqrt(least)-radius;
        }
    }
}
