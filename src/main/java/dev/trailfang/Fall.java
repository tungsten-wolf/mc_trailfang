package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.data.Levelled;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

final class Fall {
    private Location top;
    private Location splash;
    private Location target;
    private Location previous;
    private long seen;
    private long until;
    private long launch;
    private long next;
    private boolean wet;
    private boolean water;

    void reset() {
        this.top = this.splash = this.target = this.previous = null;
        this.wet = false;
        this.next = 0L;
    }

    boolean active() {
        return this.target != null;
    }

    static int ticks(double height, double vy) {
        for (int i = 1; i <= 60; i++) {
            height += vy;
            if (height <= 0.0) {
                return i;
            }

            vy = (vy - 0.08) * 0.98;
        }

        return 61;
    }

    static Vector correction(Vector v, Vector offset, int remaining) {
        Vector desired = offset.clone().setY(0).multiply(1.0 / Math.max(1, remaining));
        if (desired.lengthSquared() > 0.0625) {
            desired.normalize().multiply(0.25);
        }

        return Motion.steerAir(v, desired, 0.032);
    }

    private static boolean source(Location at) {
        Block b = at.getBlock();
        return Waterline.wet(b.getType()) && (!(b.getBlockData() instanceof Levelled l) || l.getLevel() == 0);
    }

    static boolean pool(Location pad) {
        if (Landing.safeStep(pad) && pad.getWorld().getWorldBorder().isInside(pad) && pad.getBlock().isPassable() && !pad.getBlock().isLiquid()) {
            Location at = pad.clone().subtract(0.0, 1.0, 0.0);
            if (Landing.safeStep(at) && source(at)) {
                Material floor = at.clone().subtract(0.0, 1.0, 0.0).getBlock().getType();
                if (!Landing.danger(floor) && floor != Material.BUBBLE_COLUMN) {
                    for (int i = 0; i < 4; i++) {
                        Location side = at.clone().add(i == 0 ? 1.0 : (i == 1 ? -1.0 : 0.0), 0.0, i == 2 ? 1.0 : (i == 3 ? -1.0 : 0.0));
                        if (!Landing.safeStep(side)) {
                            return false;
                        }
                    }

                    return true;
                }

                return false;
            }

            return false;
        } else {
            return false;
        }
    }

    static double cost(Material floor, double height) {
        if (Waterline.wet(floor)) {
            return -100.0;
        } else if (floor == Material.SLIME_BLOCK) {
            return -15.0;
        }

        double factor = floor == Material.HAY_BLOCK ? 0.2 : (floor.name().endsWith("_BED") ? 0.5 : 1.0);
        return Math.max(0.0, height - 3.0) * factor;
    }

    private static boolean clear(Wolf w, Location p) {
        return Landing.safeStep(p) && p.getWorld().getWorldBorder().isInside(p) && !w.collidesAt(p);
    }

    private static boolean route(Wolf w, Location start, Location pad, Vector velocity, boolean jump) {
        Location p = start.clone();
        Vector v = velocity.clone();
        int n = ticks(p.getY() - pad.getY(), v.getY());
        if (n > 60) {
            return false;
        }

        for (int i = 0; i < n; i++) {
            if (!jump || i > 0) {
                v = correction(v, pad.toVector().subtract(p.toVector()), n - i);
            }

            double dy = Math.max(v.getY(), pad.getY() - p.getY());
            int parts = Math.max(1, (int)Math.ceil(Math.abs(dy) * 2.0));

            for (int j = 0; j < parts; j++) {
                p.add(v.getX() / parts, dy / parts, v.getZ() / parts);
                if (!clear(w, p)) {
                    return false;
                }
            }

            v.setX(v.getX() * 0.91).setZ(v.getZ() * 0.91).setY((v.getY() - 0.08) * 0.98);
        }

        return p.distanceSquared(pad) < 0.12;
    }

    private Location choose(Companion c, Location here, boolean jump) {
        Wolf w = c.wolf;
        Vector v = w.getVelocity();
        Location best = null;
        double score = Double.MAX_VALUE;
        int radius = jump ? 2 : 5;
        Location center = (jump ? this.splash : here).toBlockLocation().add(0.5, 0.0, 0.5);

        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                Location pad = center.clone().add(x, 0.0, z);
                if (pad.getWorld().isChunkLoaded(pad.getBlockX() >> 4, pad.getBlockZ() >> 4)) {
                    pad.setY(Math.floor(here.getY()));
                    double dx = pad.getX() - here.getX();
                    double dz = pad.getZ() - here.getZ();
                    double distance = Math.hypot(dx, dz);
                    if (!(distance > 6.0)) {
                        for (int i = 0; i < 64; i++) {
                            pad.subtract(0.0, 1.0, 0.0);
                            if (pad.getBlockY() <= pad.getWorld().getMinHeight() + 1) {
                                break;
                            }

                            Block block = pad.getBlock();
                            if (!block.isPassable() || block.isLiquid() || Waterline.wet(block.getType()) || Landing.danger(block.getType())) {
                                Material floor = block.getType();
                                pad.add(0.0, 1.0, 0.0);
                                boolean liquid = Waterline.wet(floor);
                                double drop = here.getY() - pad.getY();
                                if ((!jump || liquid && !(drop < 4.0) && !(Math.abs(pad.getY() - this.splash.getY()) > 2.0))
                                    && !(drop < 0.1)
                                    && c.motion.safePath(here, pad)) {
                                    int n = ticks(drop, jump ? 0.42 : v.getY());
                                    if (n >= 2
                                        && !(distance > n * 0.25 + 0.3)
                                        && (
                                            jump
                                                || !(distance > 1.8)
                                                || !(Math.hypot(v.getX(), v.getZ()) > 0.22)
                                                || !(v.getX() * dx + v.getZ() * dz < -0.15 * distance)
                                        )) {
                                        double rank = cost(floor, drop + w.getFallDistance()) + distance * 0.25;
                                        if (!(rank >= score)
                                            && (liquid ? pool(pad) : Landing.platform(pad) || floor.name().endsWith("_BED") && Landing.safeStep(pad))) {
                                            Vector velocity = jump ? new Vector(dx / n, 0.42, dz / n) : v;
                                            if ((!jump || !(distance / n > 0.32) && Landing.platform(here) && !(w.getWidth() > 0.95))
                                                && route(w, here, pad, velocity, jump)) {
                                                best = pad;
                                                score = rank;
                                            }
                                        }
                                    }
                                }
                                break;
                            }
                        }
                    }
                }
            }
        }

        return best;
    }

    boolean tick(Companion c, Player p, boolean roaming, boolean otherFlight) {
        Wolf w = c.wolf;
        long now = c.app.time;
        if (roaming && !w.isInLava() && !w.isGliding() && !w.hasPotionEffect(PotionEffectType.LEVITATION)) {
            Location here = w.getLocation();
            if (p != null) {
                Location b = p.getLocation();
                if (this.previous != null && (this.previous.getWorld() != b.getWorld() || this.previous.distanceSquared(b) > 25.0)) {
                    this.top = this.splash = null;
                }

                this.previous = b;
                if (!p.isInWater() && !Waterline.wet(b.getBlock().getType())) {
                    if (!p.isFlying() && !p.isGliding() && (this.top == null || p.isOnGround() || now - this.seen >= 55L || b.getY() > this.top.getY())) {
                        this.top = b;
                        this.seen = now;
                    }
                } else {
                    if (!this.wet
                        && this.top != null
                        && this.top.getWorld() == b.getWorld()
                        && now - this.seen < 55L
                        && this.top.getY() - b.getY() >= 4.0
                        && this.top.distanceSquared(b) < 4200.0
                        && !p.isFlying()
                        && !p.isGliding()) {
                        this.splash = b;
                        this.until = now + 60L;
                        this.next = now;
                    }

                    this.top = null;
                }

                this.wet = p.isInWater() || Waterline.wet(b.getBlock().getType());
            } else {
                this.top = this.splash = null;
                this.wet = false;
            }

            if (w.isInWater() || w.isOnGround() && now > this.launch + 2L) {
                this.target = null;
            }

            if (!otherFlight && !w.isInWater()) {
                if (this.target != null && (this.target.getWorld() != w.getWorld() || now - this.launch > 65L || this.water && !pool(this.target))) {
                    this.target = null;
                }

                Vector v = w.getVelocity();
                if (this.target == null) {
                    if (now < this.next) {
                        return false;
                    }

                    boolean jump = w.isOnGround();
                    if (jump) {
                        if (!c.app.cfg.jump
                            || this.splash == null
                            || now > this.until
                            || this.splash.getWorld() != w.getWorld()
                            || p == null
                            || p.getLocation().distanceSquared(this.splash) > 64.0
                            || c.inCombat()
                            || c.retreating
                            || w.getHealth() < c.maxHP() * 0.5
                            || w.getNoDamageTicks() > 0) {
                            return false;
                        }

                        this.next = now + 3L;
                    } else {
                        if (v.getY() > -0.12) {
                            return false;
                        }

                        if (w.getFallDistance() < 3.0F) {
                            int depth = Math.max(1, (int)Math.ceil(4.0F - w.getFallDistance()) - 1);

                            for (int i = 1; i <= depth; i++) {
                                Location below = here.clone().subtract(0.0, i, 0.0);
                                if (below.getBlockY() < here.getWorld().getMinHeight()) {
                                    break;
                                }

                                if (!below.getBlock().isPassable() || below.getBlock().isLiquid()) {
                                    return false;
                                }
                            }
                        }

                        this.next = now + 4L;
                    }

                    this.target = this.choose(c, here, jump);
                    if (this.target == null) {
                        return false;
                    }

                    this.water = Waterline.wet(this.target.clone().subtract(0.0, 1.0, 0.0).getBlock().getType());
                    this.launch = now;
                    w.getPathfinder().stopPathfinding();
                    if (jump) {
                        this.splash = null;
                        int n = ticks(here.getY() - this.target.getY(), 0.42);
                        w.setVelocity(this.target.toVector().subtract(here.toVector()).multiply(1.0 / n).setY(0.42));
                        return true;
                    }
                }

                double dy = here.getY() - this.target.getY();
                if (dy < -0.5) {
                    this.target = null;
                    return false;
                }

                w.setVelocity(correction(v, this.target.toVector().subtract(here.toVector()), ticks(dy, v.getY())));
                return true;
            }

            return false;
        } else {
            this.reset();
            return false;
        }
    }
}
