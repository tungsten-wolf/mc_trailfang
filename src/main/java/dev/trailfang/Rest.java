package dev.trailfang;

import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;

final class Rest {
    final WaterExit exit = new WaterExit();
    Location spot;
    long next;
    long until;
    long depthCheck;
    long regroupUntil;
    boolean deepOwner;
    boolean wasWet;

    void reset() {
        this.exit.reset();
        this.spot = null;
        this.next = this.until = this.depthCheck = this.regroupUntil = 0L;
        this.deepOwner = this.wasWet = false;
    }

    void tick(Companion c, Player owner, long now) {
        Wolf w = c.wolf;
        boolean steppingOut = this.exit.owns(this.spot, now - 1);
        if (steppingOut) this.spot = null;
        // Keep a short catch-up window even if the owner passes close by
        // on the way up the bank. A vanilla stroke can be the last one.
        if ((steppingOut || this.wasWet) && !w.isInWater() && c.app.cfg.enhancedFollowPathfinding) {
            this.regroupUntil = now + 45;
        }
        if (this.regroupUntil > now && (owner == null || owner.getWorld() != w.getWorld()
                || owner.isInWater() || w.isInWater() || !c.free() || c.inCombat()
                || w.getLocation().distanceSquared(owner.getLocation()) < 7.84))
            this.regroupUntil = 0;
        if (owner != null && c.free()) {
            if (!owner.isUnderWater()) {
                this.deepOwner = false;
                this.depthCheck = 0L;
            } else if (now >= this.depthCheck) {
                this.depthCheck = now + 3L;
                this.deepOwner = !Diving.unlimited(w) && Diving.deep(owner.getEyeLocation());
            }

            if (!c.called()
                && c.escape == null
                && c.kite == null
                && c.intercept == null
                && c.fetch == null
                && c.focus == null
                && w.getTarget() == null
                && !c.retreating
                && !c.pressure.fleeing(now)
                && !c.motion.airborne()
                && now >= c.recallUntil
                && !c.diving.active
                && !w.isInLava()
                && (!owner.isInWater() || this.deepOwner)) {
                boolean wet = w.isInWater();
                if ((wet || steppingOut) && !this.deepOwner && c.app.cfg.enhancedFollowPathfinding) {
                    Location dry = this.exit.step(c, owner, now);
                    if (dry != null) {
                        this.spot = dry;
                        this.wasWet = true;
                        return;
                    }
                }
                if (wet && !(w.getLocation().distanceSquared(owner.getLocation()) >= 25.0)) {
                    if (wet && !this.wasWet) {
                        this.spot = null;
                        this.next = now;
                    }

                    this.wasWet = wet;
                    if (this.spot != null || now >= this.next) {
                        Location at = w.getLocation();
                        Location center = owner.getLocation();
                        if (this.spot != null) {
                            if (now >= this.until
                                || this.spot.getWorld() != w.getWorld()
                                || at.distanceSquared(this.spot) < 0.55
                                || !this.deepOwner && center.distanceSquared(this.spot) > 81.0
                                || !Landing.platform(this.spot)) {
                                this.spot = null;
                            }
                        } else {
                            this.next = now + 12L + Math.floorMod(w.getEntityId(), 9);
                            double base = Math.atan2(at.getZ() - center.getZ(), at.getX() - center.getX());
                            double start = base + ThreadLocalRandom.current().nextDouble(-0.48, 0.48);
                            double best = Double.MAX_VALUE;
                            int checked = 0;

                            for (int r = 1; r <= 6; r++) {
                                for (int i = 0; i < 8; i++) {
                                    double angle = start + Defense.flank(i) * Math.PI / 4.0;
                                    Location cell = at.clone().add(Math.cos(angle) * r, 0.0, Math.sin(angle) * r).toBlockLocation().add(0.5, 0.0, 0.5);
                                    if (Landing.platform(cell) || Landing.platform(cell.add(0.0, 1.0, 0.0))) {
                                        double score = at.distanceSquared(cell) + i * 0.22;
                                        if (!(score >= best)
                                            && c.motion.safePath(at, cell)
                                            && !w.collidesAt(cell)
                                            && w.getWorld().getNearbyLivingEntities(cell, 0.85, 0.7, e -> e != w).isEmpty()) {
                                            if (++checked <= 3 && w.hasLineOfSight(cell.clone().add(0.0, 0.55, 0.0))) {
                                                best = score;
                                                this.spot = cell;
                                                this.until = now + 38L;
                                            }
                                        }
                                    }
                                }

                                if (this.spot != null) {
                                    break;
                                }
                            }
                        }
                    }
                } else {
                    this.spot = null;
                    this.wasWet = wet;
                }
            } else {
                this.spot = null;
                this.wasWet = false;
            }
        } else {
            this.reset();
        }
    }
}
