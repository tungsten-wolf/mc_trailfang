package dev.trailfang;

import java.util.ArrayList;
import java.util.List;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

final class PvpTactics {
    static final double PILLAR_DY = 1.6;
    static final double STANDOFF_MIN = 5.2;
    static final double STANDOFF_IDEAL = 5.8;
    static final double STANDOFF_MAX = 7.2;
    static final double SUSPECT_RADIUS = 8.0;
    static final double ALLY_CLUMP_DIST = 1.9;
    static final double CHOKE_HOLD_MIN = 4.2;
    static final double TIGHT_ORBIT_RADIUS = 0.72;
    static final double WIDE_ORBIT_RADIUS = 1.48;
    static final double PULLBACK_MIN_DIST = 3.4;
    static final double FLEE_RESET_DIST = 4.3;
    static final double FAR_ARCHER_MIN = 11.5;
    static final double FAR_ARCHER_IDEAL = 13.5;
    static final double FAR_ARCHER_MAX = 16.5;
    static final double AIM_AVOID_RADIUS = 2.2;

    private PvpTactics() {
    }

    static boolean isRangedWeapon(Material m) {
        return m == Material.BOW || m == Material.CROSSBOW || m == Material.TRIDENT;
    }

    static boolean holdingRanged(Player p) {
        PlayerInventory inv = p.getInventory();
        return isRangedWeapon(inv.getItemInMainHand().getType()) || isRangedWeapon(inv.getItemInOffHand().getType());
    }

    static boolean isFireTool(Material m) {
        return m == Material.FLINT_AND_STEEL || m == Material.LAVA_BUCKET || m == Material.FIRE_CHARGE;
    }

    static boolean holdingFireTool(Player p) {
        PlayerInventory inv = p.getInventory();
        return isFireTool(inv.getItemInMainHand().getType()) || isFireTool(inv.getItemInOffHand().getType());
    }

    static boolean pillaring(double wolfY, double playerY, boolean reachable) {
        return !reachable && playerY - wolfY >= 1.6;
    }

    static boolean inStandoffBand(double horizontalDistSq) {
        return horizontalDistSq >= 27.040000000000003 && horizontalDistSq <= 51.84;
    }

    static double orbitRadius(int slot) {
        return slot == 0 ? 0.72 : 1.48;
    }

    static double orbitAngle(double backAngle, int slot, int packSize, double orbitSide, boolean inFront) {
        double side = orbitSide >= 0.0 ? 1.0 : -1.0;
        if (slot == 0) {
            return inFront ? backAngle + side * 1.28 : backAngle;
        } else if (packSize <= 2) {
            return backAngle + side * 1.35;
        }

        int ring = (slot + 1) / 2;
        double sign = slot % 2 == 1 ? 1.0 : -1.0;
        double step = (Math.PI * 2) / packSize;
        return backAngle + sign * ring * step;
    }

    static int nextRecoverStage(int stage, long now, long until, double distSq, double frontDot) {
        if (stage == 1) {
            return now < until && !(distSq >= 11.559999999999999) ? 1 : 2;
        } else if (stage != 2) {
            return 0;
        }

        return now < until && !(frontDot <= -0.15) ? 2 : 0;
    }

    static double shieldSurroundAngle(double frontAngle, int slot, int packSize, double weaveDir) {
        return packSize <= 1 ? frontAngle + Math.PI + (weaveDir >= 0.0 ? 0.35 : -0.35) : frontAngle + slot * (Math.PI * 2) / packSize;
    }

    static Vector arrowSidestep(Vector arrowPos, Vector arrowVel, Vector wolfPos) {
        double vx = arrowVel.getX();
        double vy = arrowVel.getY();
        double vz = arrowVel.getZ();
        double speedSq = vx * vx + vy * vy + vz * vz;
        if (speedSq < 0.12) {
            return null;
        }

        double hLen = Math.hypot(vx, vz);
        if (hLen < 1.0E-4) {
            return null;
        }

        double initDx = wolfPos.getX() - arrowPos.getX();
        double initDz = wolfPos.getZ() - arrowPos.getZ();
        if (initDx * vx + initDz * vz <= 0.0) {
            return null;
        }

        double px = -vz / hLen;
        double pz = vx / hLen;
        double sx = arrowPos.getX();
        double sy = arrowPos.getY();
        double sz = arrowPos.getZ();
        double svx = vx;
        double svy = vy;
        double svz = vz;
        double bestHorizSq = Double.MAX_VALUE;
        double bestOx = 0.0;
        double bestOz = 0.0;
        boolean threat = false;

        for (int tick = 1; tick <= 24; tick++) {
            double nx = sx + svx;
            double ny = sy + svy;
            double nz = sz + svz;

            for (double f : new double[]{0.5, 1.0}) {
                double cx = sx + (nx - sx) * f;
                double cy = sy + (ny - sy) * f;
                double cz = sz + (nz - sz) * f;
                double ox = wolfPos.getX() - cx;
                double oy = wolfPos.getY() - cy;
                double oz = wolfPos.getZ() - cz;
                double hSq = ox * ox + oz * oz;
                if (Math.abs(oy) <= 2.35 && hSq <= 6.5024999999999995 && hSq < bestHorizSq) {
                    bestHorizSq = hSq;
                    bestOx = ox;
                    bestOz = oz;
                    threat = true;
                }
            }

            sx = nx;
            sy = ny;
            sz = nz;
            svx *= 0.99;
            svy = svy * 0.99 - 0.05;
            svz *= 0.99;
        }

        if (!threat) {
            return null;
        }

        double proj = bestOx * px + bestOz * pz;
        double side = Math.abs(proj) > 0.04 ? (proj >= 0.0 ? 1.0 : -1.0) : 1.0;
        return new Vector(px * side, 0.0, pz * side);
    }

    static Vector predictedRearPoint(Vector foePos, Vector lookDir, Vector foeMotion, Vector wolfPos, double baseRearDist) {
        Vector look = lookDir.clone().setY(0);
        boolean hasLook = look.lengthSquared() > 1.0E-6;
        if (hasLook) {
            look.normalize();
        }

        Vector motion = foeMotion == null ? new Vector() : foeMotion.clone().setY(0);
        double backAlongLook = hasLook ? Math.max(0.0, -motion.dot(look)) : 0.0;
        Vector wolfToFoe = foePos.clone().subtract(wolfPos).setY(0);
        double awayFromWolf = wolfToFoe.lengthSquared() > 1.0E-6 ? Math.max(0.0, motion.dot(wolfToFoe.normalize())) : 0.0;
        double retreatSpeed = Math.max(backAlongLook, awayFromWolf);
        double extraRear = Math.min(2.5, retreatSpeed * 9.5);
        double leadTicks = retreatSpeed > 0.025 ? 8.5 : 4.0;
        Vector leadShift = motion.clone().multiply(leadTicks);
        if (leadShift.lengthSquared() > 10.240000000000002) {
            leadShift.normalize().multiply(3.2);
        }

        Vector out = foePos.clone().add(leadShift);
        if (hasLook) {
            out.subtract(look.multiply(baseRearDist + extraRear));
        }

        return out;
    }

    static boolean isDeadFront(Vector lookDir, double dx, double dz) {
        double lLen = Math.hypot(lookDir.getX(), lookDir.getZ());
        double dLen = Math.hypot(dx, dz);
        if (!(lLen < 1.0E-6) && !(dLen < 1.0E-6)) {
            double dot = (lookDir.getX() * dx + lookDir.getZ() * dz) / (lLen * dLen);
            return dot > 0.58;
        }

        return false;
    }

    static double flankAngle(double backAngle, int slot, int packSize, double currentSideSign) {
        if (packSize <= 1) {
            return backAngle + (currentSideSign >= 0.0 ? 0.55 : -0.55);
        } else if (packSize == 2) {
            return backAngle + (slot == 0 ? 1.3 : -1.3);
        } else if (slot == 0) {
            return backAngle;
        }

        int ring = (slot + 1) / 2;
        double sign = slot % 2 == 1 ? 1.0 : -1.0;
        double step = (Math.PI * 2) / packSize;
        return backAngle + sign * ring * step;
    }

    static double angleDiff(double a, double b) {
        double d = (a - b) % (Math.PI * 2);
        if (d > Math.PI) {
            d -= Math.PI * 2;
        }

        if (d < -Math.PI) {
            d += Math.PI * 2;
        }

        return Math.abs(d);
    }

    static boolean narrowSpan(int openNeg, int openPos) {
        return openNeg + openPos + 1 <= 2;
    }

    static boolean shouldSpreadOut(boolean clumped, double sectorAngleDiff, boolean higherPriority) {
        return clumped && (!higherPriority || sectorAngleDiff > 0.7);
    }

    static boolean shouldFlank(boolean blocking, double frontDot, double distSq, double reach) {
        if (blocking && frontDot > 0.35) {
            return true;
        }

        double commit = reach + 0.5;
        return distSq > commit * commit && distSq <= 72.25 && frontDot > 0.45;
    }

    static int hazardPriority(Material m) {
        return switch (m) {
            case LAVA -> 3;
            case FIRE, SOUL_FIRE -> 2;
            case CAMPFIRE, SOUL_CAMPFIRE, MAGMA_BLOCK, SWEET_BERRY_BUSH, CACTUS -> 1;
            default -> 0;
        };
    }

    static boolean suspiciousCause(DamageCause cause) {
        return switch (cause) {
            case FIRE, FIRE_TICK, LAVA, HOT_FLOOR, SUFFOCATION, FALLING_BLOCK, DROWNING, CRAMMING, FREEZE, CONTACT, CAMPFIRE, FALL, BLOCK_EXPLOSION -> true;
            default -> false;
        };
    }

    static Vector hazardPushDirection(Location foeLoc, Location ownerAnchor, Location preferredHazard) {
        World world = foeLoc.getWorld();
        if (world == null) {
            return null;
        }

        int bestPri = 0;
        double bestDistSq = Double.MAX_VALUE;
        Location bestLoc = null;
        if (preferredHazard != null && preferredHazard.getWorld() == world) {
            int bx = preferredHazard.getBlockX();
            int by = preferredHazard.getBlockY();
            int bz = preferredHazard.getBlockZ();
            if (world.isChunkLoaded(bx >> 4, bz >> 4)) {
                int pri = hazardPriority(world.getBlockAt(bx, by, bz).getType());
                double d2 = foeLoc.distanceSquared(preferredHazard);
                if (pri >= 2 && d2 >= 0.25 && d2 <= 30.25) {
                    bestPri = pri + 1;
                    bestDistSq = d2;
                    bestLoc = preferredHazard;
                }
            }
        }

        int fx = foeLoc.getBlockX();
        int fy = foeLoc.getBlockY();
        int fz = foeLoc.getBlockZ();

        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                if (dx != 0 || dz != 0) {
                    int x = fx + dx;
                    int z = fz + dz;
                    if (world.isChunkLoaded(x >> 4, z >> 4)) {
                        for (int dy = -2; dy <= 1; dy++) {
                            int y = fy + dy;
                            if (y >= world.getMinHeight() && y < world.getMaxHeight()) {
                                int pri = hazardPriority(world.getBlockAt(x, y, z).getType());
                                if (pri != 0 && pri >= bestPri) {
                                    double cx = x + 0.5;
                                    double cy = y + 0.5;
                                    double cz = z + 0.5;
                                    double hdx = cx - foeLoc.getX();
                                    double hdz = cz - foeLoc.getZ();
                                    double d2 = hdx * hdx + hdz * hdz;
                                    if (!(d2 < 0.25) && !(d2 > 25.0) && (pri > bestPri || d2 < bestDistSq)) {
                                        bestPri = pri;
                                        bestDistSq = d2;
                                        bestLoc = new Location(world, cx, cy, cz);
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (bestLoc == null) {
            return null;
        }

        Vector dir = new Vector(bestLoc.getX() - foeLoc.getX(), 0.0, bestLoc.getZ() - foeLoc.getZ());
        if (dir.lengthSquared() < 1.0E-6) {
            return null;
        }

        dir.normalize();
        if (ownerAnchor != null && ownerAnchor.getWorld() == world) {
            Vector toOwner = new Vector(ownerAnchor.getX() - foeLoc.getX(), 0.0, ownerAnchor.getZ() - foeLoc.getZ());
            if (toOwner.lengthSquared() <= 9.0 && toOwner.lengthSquared() > 1.0E-6 && dir.dot(toOwner.normalize()) > 0.7) {
                return null;
            }
        }

        return dir;
    }

    static boolean hasLineOfSight(World world, Location fromEye, Location toEye) {
        Vector delta = toEye.toVector().subtract(fromEye.toVector());
        double dist = delta.length();
        if (dist < 0.1) {
            return true;
        }

        RayTraceResult hit = world.rayTraceBlocks(fromEye, delta.multiply(1.0 / dist), dist, FluidCollisionMode.NEVER, true);
        return hit == null;
    }

    static double strafeSide(long tick, int entityId, long shotAge) {
        long phase = Math.floorMod(entityId * 3L, 22L);
        double side = ((tick + phase) / 11L & 1L) == 0L ? 1.0 : -1.0;
        if (shotAge >= 0L && shotAge <= 7L) {
            side = -side;
        }

        return side;
    }

    static Location findStrafeSpot(Wolf w, Player foe, long tick, long shotAge) {
        World world = w.getWorld();
        Location wl = w.getLocation();
        Location fl = foe.getLocation();
        double dx = fl.getX() - wl.getX();
        double dz = fl.getZ() - wl.getZ();
        double dist = Math.hypot(dx, dz);
        if (!(dist <= 2.8) && !(dist > 22.0)) {
            double fx = dx / dist;
            double fz = dz / dist;
            double px = -fz;
            double pz = fx;
            double side = strafeSide(tick, w.getEntityId(), shotAge);
            double fwd = Math.min(dist - 0.6, 3.6);
            double lat = dist > 6.0 ? 2.8 : 2.1;
            double[][] attempts = new double[][]{{side, lat}, {-side, lat}, {side, lat * 0.55}, {-side, lat * 0.55}};

            for (double[] a : attempts) {
                double cx = wl.getX() + fx * fwd + px * (a[0] * a[1]);
                double cz = wl.getZ() + fz * fwd + pz * (a[0] * a[1]);
                Location spot = resolvePlatform(world, cx, wl.getY(), cz);
                if (spot != null && !w.collidesAt(spot) && !isChokepoint(spot)) {
                    return spot;
                }
            }

            return null;
        }

        return null;
    }

    static Location findStandoffSpot(Wolf w, Player foe, Location anchor, double maxRange, int slot, int packSize, boolean weave, long tick, long shotAge) {
        World world = w.getWorld();
        Location wl = w.getLocation();
        Location fl = foe.getLocation();
        double baseAngle = Math.atan2(wl.getZ() - fl.getZ(), wl.getX() - fl.getX());
        double slotOffset = packSize <= 1 ? 0.0 : slot * ((Math.PI * 2) / packSize);
        double weaveOffset = weave ? strafeSide(tick, w.getEntityId(), shotAge) * 0.55 : 0.0;
        double[] radii = new double[]{5.8, 5.4, 6.5};
        double[] angles = new double[]{0.0, 0.5, -0.5, 1.0, -1.0, 1.6, -1.6, Math.PI};
        Location best = null;
        double bestScore = Double.MAX_VALUE;

        for (double r : radii) {
            for (double delta : angles) {
                double ang = baseAngle + slotOffset + weaveOffset + delta;
                double cx = fl.getX() + Math.cos(ang) * r;
                double cz = fl.getZ() + Math.sin(ang) * r;
                Location spot = resolvePlatform(world, cx, wl.getY(), cz);
                if (spot != null && (anchor == null || anchor.getWorld() != world || !(spot.distanceSquared(anchor) > maxRange * maxRange))) {
                    double hd2 = horizDistSq(spot, fl);
                    if (inStandoffBand(hd2)) {
                        double score = spot.distanceSquared(wl) + Math.abs(Math.sqrt(hd2) - 5.8) * 2.0;
                        if (weave && spot.distanceSquared(wl) < 2.25) {
                            score += 8.0;
                        }

                        if (score < bestScore) {
                            bestScore = score;
                            best = spot;
                        }
                    }
                }
            }

            if (best != null) {
                break;
            }
        }

        return best;
    }

    static Location aimedHazardBlock(Player foe) {
        if (!holdingFireTool(foe)) {
            return null;
        }

        RayTraceResult hit = foe.rayTraceBlocks(5.5, FluidCollisionMode.NEVER);
        if (hit != null && hit.getHitBlock() != null) {
            Block target = hit.getHitBlockFace() != null ? hit.getHitBlock().getRelative(hit.getHitBlockFace()) : hit.getHitBlock();
            return target.getLocation().add(0.5, 0.0, 0.5);
        }

        return null;
    }

    static boolean nearAvoid(Location spot, Location avoidAim) {
        return avoidAim != null && avoidAim.getWorld() == spot.getWorld() && horizDistSq(spot, avoidAim) < 4.840000000000001;
    }

    static Location dodgeAimSpot(Wolf w, Player foe, Location avoidAim, double weaveDir) {
        if (avoidAim == null) {
            return null;
        }

        World world = w.getWorld();
        Location wl = w.getLocation();
        Location fl = foe.getLocation();
        double awayAng = Math.atan2(wl.getZ() - avoidAim.getZ(), wl.getX() - avoidAim.getX());
        double side = weaveDir >= 0.0 ? 1.0 : -1.0;
        double[] deltas = new double[]{side * 0.75, -side * 0.75, 0.0, side * 1.4, -side * 1.4};
        double[] radii = new double[]{3.0, 3.8, 2.5};
        Location best = null;
        double bestScore = Double.MAX_VALUE;

        for (double d : deltas) {
            double ang = awayAng + d;

            for (double r : radii) {
                Location spot = resolvePlatform(world, avoidAim.getX() + Math.cos(ang) * r, wl.getY(), avoidAim.getZ() + Math.sin(ang) * r);
                if (spot != null && !w.collidesAt(spot) && !isChokepoint(spot) && !nearAvoid(spot, avoidAim)) {
                    double score = horizDistSq(spot, fl) * 0.4 + horizDistSq(spot, wl) * 0.6;
                    if (score < bestScore) {
                        bestScore = score;
                        best = spot;
                    }
                }
            }
        }

        return best;
    }

    static List<Location> findLavaDetourCandidates(Wolf w, Player foe, double weaveDir, Location avoidAim) {
        return findLavaDetourCandidates(w, foe.getLocation(), weaveDir, avoidAim);
    }

    static List<Location> findLavaDetourCandidates(Wolf w, Location fl, double weaveDir, Location avoidAim) {
        World world = w.getWorld();
        Location wl = w.getLocation();
        if (fl == null || fl.getWorld() != world) {
            return List.of();
        }
        double dx = fl.getX() - wl.getX();
        double dz = fl.getZ() - wl.getZ();
        double dist = Math.hypot(dx, dz);
        if (!(dist < 0.5) && !(dist > 28.0)) {
            double fx = dx / dist;
            double fz = dz / dist;
            double px = -fz;
            double pz = fx;
            double side = weaveDir >= 0.0 ? 1.0 : -1.0;
            double[] sides = new double[]{side, -side};
            double[] lats = new double[]{3.6, 5.2, 6.8};
            double[] fwds = new double[]{Math.min(dist, 2.6), Math.min(dist + 0.5, 4.4), 0.6};
            List<Location> out = new ArrayList<>(12);

            for (double s : sides) {
                for (double lat : lats) {
                    for (double fwd : fwds) {
                        double cx = wl.getX() + fx * fwd + px * (s * lat);
                        double cz = wl.getZ() + fz * fwd + pz * (s * lat);
                        Location spot = resolvePlatform(world, cx, wl.getY(), cz);
                        if (spot != null
                            && !w.collidesAt(spot)
                            && !isChokepoint(spot)
                            && !nearAvoid(spot, avoidAim)
                            && !Footing.heat(world, spot.getX(), spot.getY(), spot.getZ(), 0.6)) {
                            out.add(spot);
                            break;
                        }
                    }
                }
            }

            return out;
        }

        return List.of();
    }

    static Location findChaoticRearApproach(Wolf w, Player foe, Vector foeMotion, int packSize, double weaveDir, double weaveMag, Location avoidAim) {
        World world = w.getWorld();
        Location wl = w.getLocation();
        Location fl = foe.getLocation();
        Vector look = fl.getDirection().setY(0);
        if (look.lengthSquared() > 1.0E-6) {
            look.normalize();
        }

        Vector rearGoal = predictedRearPoint(fl.toVector(), look, foeMotion, wl.toVector(), packSize <= 1 ? 1.15 : 0.95);
        double dx = rearGoal.getX() - wl.getX();
        double dz = rearGoal.getZ() - wl.getZ();
        double dist = Math.hypot(dx, dz);
        if (!(dist <= 1.75) && !(dist > 28.0)) {
            double fx = dx / dist;
            double fz = dz / dist;
            double px = -fz;
            double pz = fx;
            double side = weaveDir >= 0.0 ? 1.0 : -1.0;
            double fwd = Math.min(dist - 0.2, dist > 6.0 ? 2.45 : 1.65);
            double lat = (dist > 5.5 ? 4.5 : 3.4) * Math.clamp(weaveMag, 1.0, 1.7);
            double[][] attempts = new double[][]{{side, lat}, {-side, lat}, {side, lat * 0.65}, {-side, lat * 0.65}, {side, lat * 0.38}, {-side, lat * 0.38}};
            Location frontFallback = null;

            for (double[] a : attempts) {
                double cx = wl.getX() + fx * fwd + px * (a[0] * a[1]);
                double cz = wl.getZ() + fz * fwd + pz * (a[0] * a[1]);
                Location spot = resolveExactPlatform(world, cx, wl.getY(), cz, w);
                if (spot != null && !isChokepoint(spot) && !nearAvoid(spot, avoidAim)) {
                    if (!(dist <= 5.2) || !isDeadFront(look, spot.getX() - fl.getX(), spot.getZ() - fl.getZ())) {
                        return spot;
                    }

                    if (frontFallback == null) {
                        frontFallback = spot;
                    }
                }
            }

            return frontFallback;
        }

        return null;
    }

    static Location findTightRearSpot(
        Wolf w, Player foe, Vector foeMotion, int slot, int packSize, double weaveDir, double weaveMag, boolean inFront, Vector hazardPush, Location avoidAim
    ) {
        World world = w.getWorld();
        Location wl = w.getLocation();
        Location fl = foe.getLocation();
        Vector look = fl.getDirection().setY(0);
        if (look.lengthSquared() < 1.0E-6) {
            return null;
        }

        look.normalize();
        double backAngle = slot == 0 && hazardPush != null ? Math.atan2(-hazardPush.getZ(), -hazardPush.getX()) : Math.atan2(-look.getZ(), -look.getX());
        double side = weaveDir >= 0.0 ? 1.0 : -1.0;
        boolean solo = packSize <= 1;
        Vector motion = foeMotion == null ? new Vector() : foeMotion.clone().setY(0);
        double backAlongLook = Math.max(0.0, -motion.dot(look));
        Vector wolfToFoe = fl.toVector().subtract(wl.toVector()).setY(0);
        double awayFromWolf = wolfToFoe.lengthSquared() > 1.0E-6 ? Math.max(0.0, motion.dot(wolfToFoe.normalize())) : 0.0;
        double retreatSpeed = Math.max(backAlongLook, awayFromWolf);
        double leadTicks = retreatSpeed > 0.025 ? 4.5 : 2.0;
        Vector centerShift = motion.clone().multiply(leadTicks);
        if (centerShift.lengthSquared() > 1.8225000000000002) {
            centerShift.normalize().multiply(1.35);
        }

        double extraRear = Math.min(0.75, retreatSpeed * 3.5);
        double centerX = fl.getX() + centerShift.getX() - look.getX() * extraRear;
        double centerZ = fl.getZ() + centerShift.getZ() - look.getZ() * extraRear;
        double juke = side * Math.clamp(weaveMag, 0.9, 1.65) * (solo ? 0.24 : (slot == 0 ? 0.34 : 0.48));
        double targetAngle;
        double baseR;
        if (inFront) {
            targetAngle = backAngle + side * (solo ? 1.32 : 1.44);
            baseR = solo ? 0.84 : 0.8;
        } else if (!solo && slot != 0) {
            double fan = (slot % 2 == 1 ? 1.0 : -1.0) * Math.min(1.65, 0.72 * ((slot + 1) / 2));
            targetAngle = backAngle + fan + juke * 0.55;
            baseR = 0.74;
        } else {
            targetAngle = backAngle + juke;
            baseR = 0.66;
        }

        double[] radii = new double[]{baseR, baseR + 0.34, baseR + 0.68};
        double[] offsets = solo ? new double[]{0.0, 0.28 * side, -0.28 * side, 0.55 * side, -0.55 * side} : new double[]{0.0, 0.35, -0.35, 0.75, -0.75};
        Location fallback = null;

        for (double off : offsets) {
            double ang = targetAngle + off;

            for (double r : radii) {
                double cx = centerX + Math.cos(ang) * r;
                double cz = centerZ + Math.sin(ang) * r;
                Location spot = resolveExactPlatform(world, cx, fl.getY(), cz, w);
                if (spot != null && !isChokepoint(spot) && !nearAvoid(spot, avoidAim)) {
                    if (!isDeadFront(look, spot.getX() - fl.getX(), spot.getZ() - fl.getZ())) {
                        return spot;
                    }

                    if (fallback == null) {
                        fallback = spot;
                    }
                }
            }
        }

        return fallback;
    }

    static Location findShieldSurroundSpot(Wolf w, Player foe, Vector foeMotion, int slot, int packSize, double weaveDir, Location avoidAim) {
        if (packSize <= 1) {
            return findTightRearSpot(w, foe, foeMotion, 0, 1, weaveDir, 1.15, false, null, avoidAim);
        }

        World world = w.getWorld();
        Location fl = foe.getLocation();
        Vector look = fl.getDirection().setY(0);
        if (look.lengthSquared() < 1.0E-6) {
            return null;
        }

        look.normalize();
        Vector motion = foeMotion == null ? new Vector() : foeMotion.clone().setY(0);
        Vector lead = motion.multiply(4.0);
        if (lead.lengthSquared() > 2.25) {
            lead.normalize().multiply(1.5);
        }

        double centerX = fl.getX() + lead.getX();
        double centerZ = fl.getZ() + lead.getZ();
        double frontAngle = Math.atan2(look.getZ(), look.getX());
        double targetAngle = shieldSurroundAngle(frontAngle, slot, packSize, weaveDir);
        double[] radii = new double[]{0.72, 0.95, 1.25};
        double[] offsets = new double[]{0.0, 0.3, -0.3, 0.65, -0.65};

        for (double off : offsets) {
            double ang = targetAngle + off;

            for (double r : radii) {
                double cx = centerX + Math.cos(ang) * r;
                double cz = centerZ + Math.sin(ang) * r;
                Location spot = resolveExactPlatform(world, cx, fl.getY(), cz, w);
                if (spot != null && !isChokepoint(spot) && !nearAvoid(spot, avoidAim)) {
                    return spot;
                }
            }
        }

        return null;
    }

    static boolean isFullyConcealed(World world, Location foeEye, Location spot) {
        if (world != null && foeEye != null && spot != null && foeEye.getWorld() == world && spot.getWorld() == world) {
            Location highEye = foeEye.clone().add(0.0, 0.85, 0.0);
            Location topCenter = spot.clone().add(0.0, 0.75, 0.0);
            if (hasLineOfSight(world, foeEye, topCenter) || hasLineOfSight(world, highEye, topCenter)) {
                return false;
            } else if (hasLineOfSight(world, foeEye, spot.clone().add(0.0, 0.25, 0.0))) {
                return false;
            }

            double r = 0.46;
            double[][] corners = new double[][]{{r, r}, {r, -r}, {-r, r}, {-r, -r}};

            for (double[] c : corners) {
                Location corner = spot.clone().add(c[0], 0.65, c[1]);
                if (hasLineOfSight(world, foeEye, corner) || hasLineOfSight(world, highEye, corner)) {
                    return false;
                }
            }

            return true;
        }

        return false;
    }

    static Location findCoverSpot(Wolf w, Player foe, Location anchor, double maxRange) {
        World world = w.getWorld();
        Location wl = w.getLocation();
        Location fl = foe.getLocation();
        Location foeEye = foe.getEyeLocation();
        Location best = null;
        double bestScore = Double.MAX_VALUE;
        int wx = wl.getBlockX();
        int wz = wl.getBlockZ();

        for (int dx = -11; dx <= 11; dx++) {
            for (int dz = -11; dz <= 11; dz++) {
                int d2 = dx * dx + dz * dz;
                if (d2 <= 121) {
                    int x = wx + dx;
                    int z = wz + dz;
                    if (world.isChunkLoaded(x >> 4, z >> 4)) {
                        Location base = resolvePlatform(world, x + 0.5, wl.getY(), z + 0.5);
                        if (base != null
                            && !w.collidesAt(base)
                            && (anchor == null || anchor.getWorld() != world || !(base.distanceSquared(anchor) > maxRange * maxRange))) {
                            Location spot = base;
                            double toFoeX = fl.getX() - base.getX();
                            double toFoeZ = fl.getZ() - base.getZ();
                            double toFoeLen = Math.hypot(toFoeX, toFoeZ);
                            if (toFoeLen > 0.5) {
                                Location tucked = base.clone().add(-(toFoeX / toFoeLen) * 0.16, 0.0, -(toFoeZ / toFoeLen) * 0.16);
                                if (!w.collidesAt(tucked) && !Footing.heat(world, tucked.getX(), tucked.getY(), tucked.getZ(), 0.36)) {
                                    spot = tucked;
                                }
                            }

                            if (isFullyConcealed(world, foeEye, spot)) {
                                double wallBonus = 0.0;
                                if (toFoeLen > 0.5) {
                                    int bx = Location.locToBlock(spot.getX() + toFoeX / toFoeLen * 0.95);
                                    int bz = Location.locToBlock(spot.getZ() + toFoeZ / toFoeLen * 0.95);
                                    int by = spot.getBlockY();
                                    if (world.isChunkLoaded(bx >> 4, bz >> 4)) {
                                        if (!world.getBlockAt(bx, by, bz).isPassable()) {
                                            wallBonus -= 3.5;
                                        }

                                        if (by + 1 < world.getMaxHeight() && !world.getBlockAt(bx, by + 1, bz).isPassable()) {
                                            wallBonus -= 4.5;
                                        }
                                    }
                                }

                                double score = spot.distanceSquared(wl) + Math.abs(spot.distance(fl) - 8.5) * 1.2 + wallBonus;
                                if (score < bestScore) {
                                    bestScore = score;
                                    best = spot;
                                }
                            }
                        }
                    }
                }
            }
        }

        return best;
    }

    static Location findFarArcherSpot(Wolf w, Player foe, Location anchor, double maxRange, int slot, int packSize, double weaveDir) {
        return findFarArcherSpot(w, foe, anchor, maxRange, slot, packSize, weaveDir, 0.0);
    }

    static Location findFarArcherSpot(
        Wolf w, Player foe, Location anchor, double maxRange, int slot, int packSize, double weaveDir, double extraDist
    ) {
        World world = w.getWorld();
        Location wl = w.getLocation();
        Location fl = foe.getLocation();
        double baseAngle = Math.atan2(wl.getZ() - fl.getZ(), wl.getX() - fl.getX());
        double slotOffset = packSize <= 1 ? 0.0 : slot * ((Math.PI * 2) / packSize);
        double weaveOffset = (weaveDir >= 0.0 ? 1.0 : -1.0) * 0.55;
        double shift = Math.max(0.0, extraDist);
        double minR = FAR_ARCHER_MIN + shift;
        double idealR = FAR_ARCHER_IDEAL + shift;
        double maxR = FAR_ARCHER_MAX + shift;
        double minSq = minR * minR;
        double maxSq = maxR * maxR;
        double[] radii = shift > 0.0
            ? new double[]{idealR, minR + 0.7, maxR - 1.3, FAR_ARCHER_IDEAL}
            : new double[]{13.5, 12.2, 15.2};
        double[] deltas = new double[]{0.0, 0.4, -0.4, 0.9, -0.9, 1.5, -1.5, Math.PI};
        Location best = null;
        double bestScore = Double.MAX_VALUE;

        for (double r : radii) {
            boolean fallbackBand = shift > 0.0 && r == FAR_ARCHER_IDEAL;
            double loSq = fallbackBand ? FAR_ARCHER_MIN * FAR_ARCHER_MIN : minSq;
            double hiSq = fallbackBand ? FAR_ARCHER_MAX * FAR_ARCHER_MAX : maxSq;
            double targetR = fallbackBand ? FAR_ARCHER_IDEAL : idealR;
            for (double d : deltas) {
                double ang = baseAngle + slotOffset + weaveOffset + d;
                Location spot = resolvePlatform(world, fl.getX() + Math.cos(ang) * r, wl.getY(), fl.getZ() + Math.sin(ang) * r);
                if (spot != null
                    && !w.collidesAt(spot)
                    && !isChokepoint(spot)
                    && (anchor == null || anchor.getWorld() != world || !(spot.distanceSquared(anchor) > maxRange * maxRange))) {
                    double hd2 = horizDistSq(spot, fl);
                    if (!(hd2 < loSq) && !(hd2 > hiSq)) {
                        double score = spot.distanceSquared(wl) + Math.abs(Math.sqrt(hd2) - targetR) * 2.0;
                        if (score < bestScore) {
                            bestScore = score;
                            best = spot;
                        }
                    }
                }
            }

            if (best != null) {
                break;
            }
        }

        return best;
    }

    static PvpTactics.ArrowDodge findIncomingArrowDodge(Wolf w, Location avoidAim, double preferredSide) {
        World world = w.getWorld();
        Location wl = w.getLocation();
        Vector body = wl.toVector().add(new Vector(0.0, 0.45, 0.0));
        Vector bestDodge = null;
        double closestSq = Double.MAX_VALUE;

        for (AbstractArrow arrow : world.getNearbyEntitiesByType(AbstractArrow.class, wl, 28.0, 16.0, 28.0)) {
            if (arrow.isValid() && !arrow.isDead() && !arrow.isInBlock() && !arrow.isOnGround()) {
                Vector dodge = arrowSidestep(arrow.getLocation().toVector(), arrow.getVelocity(), body);
                if (dodge != null) {
                    double d2 = arrow.getLocation().distanceSquared(wl);
                    if (d2 < closestSq) {
                        closestSq = d2;
                        bestDodge = dodge;
                    }
                }
            }
        }

        if (bestDodge == null) {
            return null;
        }

        double firstSign = 1.0;

        for (double sign : new double[]{firstSign, -firstSign}) {
            Vector dir = bestDodge.clone().multiply(sign);

            for (double dist : new double[]{3.6, 2.7, 4.4}) {
                double cx = wl.getX() + dir.getX() * dist;
                double cz = wl.getZ() + dir.getZ() * dist;
                Location spot = resolvePlatform(world, cx, wl.getY(), cz);
                if (spot != null && !w.collidesAt(spot) && !isChokepoint(spot) && !nearAvoid(spot, avoidAim)) {
                    return new PvpTactics.ArrowDodge(spot, dir);
                }
            }
        }

        return null;
    }

    static Location findOrbitSpot(Wolf w, Player foe, int slot, int packSize, double orbitSide, boolean inFront, Vector hazardPush, List<Location> allies) {
        World world = w.getWorld();
        Location fl = foe.getLocation();
        double backAngle;
        if (slot == 0 && hazardPush != null) {
            backAngle = Math.atan2(-hazardPush.getZ(), -hazardPush.getX());
        } else {
            Vector look = fl.getDirection().setY(0);
            if (look.lengthSquared() < 1.0E-6) {
                return null;
            }

            look.normalize();
            backAngle = Math.atan2(-look.getZ(), -look.getX());
        }

        double targetAngle = orbitAngle(backAngle, slot, packSize, orbitSide, inFront);
        double baseR = slot == 0 && inFront ? 1.45 : orbitRadius(slot);
        double[] radii = slot == 0 ? new double[]{baseR, baseR + 0.35, baseR + 0.7} : new double[]{baseR, baseR + 0.45, Math.max(1.15, baseR - 0.25)};
        double[] offsets = new double[]{0.0, 0.35, -0.35, 0.75, -0.75};
        double allyGapSq = 2.1025;
        Location fallback = null;

        for (double off : offsets) {
            double ang = targetAngle + off;

            for (double r : radii) {
                double cx = fl.getX() + Math.cos(ang) * r;
                double cz = fl.getZ() + Math.sin(ang) * r;
                Location spot = resolveExactPlatform(world, cx, fl.getY(), cz, w);
                if (spot != null && !isChokepoint(spot)) {
                    if (slot == 0 || !tooCloseToAlly(spot, allies, allyGapSq)) {
                        return spot;
                    }

                    if (fallback == null) {
                        fallback = spot;
                    }
                }
            }
        }

        return fallback;
    }

    static Location findPullbackSpot(Wolf w, Player foe, double orbitSide, Location avoidAim) {
        World world = w.getWorld();
        Location wl = w.getLocation();
        Location fl = foe.getLocation();
        double awayAngle = Math.atan2(wl.getZ() - fl.getZ(), wl.getX() - fl.getX());
        double side = orbitSide >= 0.0 ? 1.0 : -1.0;
        double curSq = horizDistSq(wl, fl);
        double[] radii = new double[]{5.0, 4.4, 5.8};
        double[] deltas = new double[]{side * 0.55, -side * 0.55, 0.0, side * 1.0, -side * 1.0};

        for (double delta : deltas) {
            double ang = awayAngle + delta;

            for (double r : radii) {
                Location spot = resolvePlatform(world, fl.getX() + Math.cos(ang) * r, wl.getY(), fl.getZ() + Math.sin(ang) * r);
                if (spot != null && !w.collidesAt(spot) && !isChokepoint(spot) && !nearAvoid(spot, avoidAim)) {
                    double d2 = horizDistSq(spot, fl);
                    if (d2 >= Math.max(curSq + 0.6, 14.44)) {
                        return spot;
                    }
                }
            }
        }

        return null;
    }

    static Location findRearLoopSpot(Wolf w, Player foe, double orbitSide, int slot, double frontDot) {
        World world = w.getWorld();
        Location fl = foe.getLocation();
        Vector look = fl.getDirection().setY(0);
        if (look.lengthSquared() < 1.0E-6) {
            return null;
        }

        look.normalize();
        double backAngle = Math.atan2(-look.getZ(), -look.getX());
        double side = orbitSide >= 0.0 ? 1.0 : -1.0;
        double targetAngle = frontDot > 0.1 ? backAngle + side * 1.45 : backAngle + (slot == 0 ? 0.0 : side * 0.55);
        double baseR = frontDot > 0.1 ? 3.0 : (slot == 0 ? 1.45 : 1.95);
        double[] radii = new double[]{baseR, baseR + 0.6, Math.max(1.2, baseR - 0.5)};
        double[] deltas = new double[]{0.0, 0.35, -0.35, 0.7};

        for (double d : deltas) {
            double ang = targetAngle + d;

            for (double r : radii) {
                Location spot = resolvePlatform(world, fl.getX() + Math.cos(ang) * r, fl.getY(), fl.getZ() + Math.sin(ang) * r);
                if (spot != null && !w.collidesAt(spot) && !isChokepoint(spot)) {
                    return spot;
                }
            }
        }

        return null;
    }

    static Location findFlankSpot(Wolf w, Player foe, int slot, int packSize, Vector hazardPush, List<Location> allies) {
        World world = w.getWorld();
        Location wl = w.getLocation();
        Location fl = foe.getLocation();
        double targetAngle = desiredAngle(wl, fl, slot, packSize, hazardPush);
        if (!Double.isFinite(targetAngle)) {
            return null;
        }

        double[] radii = packSize >= 2 ? new double[]{2.6, 3.2, 2.1} : new double[]{2.2, 2.8, 1.7};
        double[] offsets = new double[]{0.0, 0.35, -0.35, 0.7, -0.7};
        Location fallback = null;

        for (double off : offsets) {
            double ang = targetAngle + off;

            for (double r : radii) {
                Location spot = resolvePlatform(world, fl.getX() + Math.cos(ang) * r, fl.getY(), fl.getZ() + Math.sin(ang) * r);
                if (spot != null && !w.collidesAt(spot) && !isChokepoint(spot)) {
                    if (!tooCloseToAlly(spot, allies)) {
                        return spot;
                    }

                    if (fallback == null) {
                        fallback = spot;
                    }
                }
            }
        }

        return fallback;
    }

    static double desiredAngle(Location wl, Location fl, int slot, int packSize, Vector hazardPush) {
        if (hazardPush != null && slot == 0) {
            return Math.atan2(-hazardPush.getZ(), -hazardPush.getX());
        }

        Vector look = fl.getDirection().setY(0);
        if (look.lengthSquared() < 1.0E-6) {
            return Double.NaN;
        }

        look.normalize();
        double backAngle = Math.atan2(-look.getZ(), -look.getX());
        Vector toWolf = new Vector(wl.getX() - fl.getX(), 0.0, wl.getZ() - fl.getZ());
        double cross = look.getX() * toWolf.getZ() - look.getZ() * toWolf.getX();
        return flankAngle(backAngle, slot, packSize, cross);
    }

    private static boolean tooCloseToAlly(Location spot, List<Location> allies) {
        return tooCloseToAlly(spot, allies, 3.61);
    }

    private static boolean tooCloseToAlly(Location spot, List<Location> allies, double minSq) {
        if (allies != null && !allies.isEmpty()) {
            for (Location ally : allies) {
                if (ally.getWorld() == spot.getWorld() && spot.distanceSquared(ally) < minSq) {
                    return true;
                }
            }

            return false;
        }

        return false;
    }

    private static boolean blockedAt(World world, int x, int y, int z) {
        if (!world.isChunkLoaded(x >> 4, z >> 4)) {
            return false;
        }

        return y >= world.getMinHeight() && y + 1 < world.getMaxHeight()
            ? !world.getBlockAt(x, y, z).isPassable() || !world.getBlockAt(x, y + 1, z).isPassable()
            : true;
    }

    private static boolean isDropOff(World world, int x, int y, int z) {
        if (!world.isChunkLoaded(x >> 4, z >> 4)) {
            return false;
        } else if (y >= world.getMinHeight() && y < world.getMaxHeight() && !world.getBlockAt(x, y, z).isPassable()) {
            return false;
        }

        for (int dy = 1; dy >= -2; dy--) {
            int cy = y + dy;
            if (cy < world.getMinHeight()) {
                return true;
            }

            if (cy < world.getMaxHeight()) {
                Location check = new Location(world, x + 0.5, cy, z + 0.5);
                if (Landing.platform(check) && hazardPriority(check.getBlock().getType()) == 0) {
                    return false;
                }
            }
        }

        return true;
    }

    static boolean isNarrowTunnel(Location loc) {
        World world = loc.getWorld();
        if (world == null) {
            return false;
        }

        int bx = loc.getBlockX();
        int by = loc.getBlockY();
        int bz = loc.getBlockZ();
        if (!world.isChunkLoaded(bx >> 4, bz >> 4)) {
            return false;
        }

        boolean ceiling = by + 2 < world.getMaxHeight() && !world.getBlockAt(bx, by + 2, bz).isPassable()
            || by + 3 < world.getMaxHeight() && !world.getBlockAt(bx, by + 3, bz).isPassable();
        if (!ceiling) {
            return false;
        }

        int openNegX = 0;
        int openPosX = 0;
        int openNegZ = 0;
        int openPosZ = 0;
        boolean wallNegX = false;
        boolean wallPosX = false;
        boolean wallNegZ = false;
        boolean wallPosZ = false;

        for (int i = 1; i <= 2; i++) {
            if (!wallNegX) {
                if (blockedAt(world, bx - i, by, bz)) {
                    wallNegX = true;
                } else {
                    openNegX++;
                }
            }

            if (!wallPosX) {
                if (blockedAt(world, bx + i, by, bz)) {
                    wallPosX = true;
                } else {
                    openPosX++;
                }
            }

            if (!wallNegZ) {
                if (blockedAt(world, bx, by, bz - i)) {
                    wallNegZ = true;
                } else {
                    openNegZ++;
                }
            }

            if (!wallPosZ) {
                if (blockedAt(world, bx, by, bz + i)) {
                    wallPosZ = true;
                } else {
                    openPosZ++;
                }
            }
        }

        boolean narrowX = wallNegX && wallPosX && narrowSpan(openNegX, openPosX);
        boolean narrowZ = wallNegZ && wallPosZ && narrowSpan(openNegZ, openPosZ);
        return narrowX || narrowZ;
    }

    static boolean isNarrowBridge(Location loc) {
        World world = loc.getWorld();
        if (world == null) {
            return false;
        }

        int bx = loc.getBlockX();
        int by = loc.getBlockY();
        int bz = loc.getBlockZ();
        if (!world.isChunkLoaded(bx >> 4, bz >> 4)) {
            return false;
        }

        boolean dropNegX = isDropOff(world, bx - 1, by, bz) || isDropOff(world, bx - 2, by, bz);
        boolean dropPosX = isDropOff(world, bx + 1, by, bz) || isDropOff(world, bx + 2, by, bz);
        if (dropNegX && dropPosX) {
            int safeX = (isDropOff(world, bx - 1, by, bz) ? 0 : 1) + (isDropOff(world, bx + 1, by, bz) ? 0 : 1);
            if (safeX <= 1) {
                return true;
            }
        }

        boolean dropNegZ = isDropOff(world, bx, by, bz - 1) || isDropOff(world, bx, by, bz - 2);
        boolean dropPosZ = isDropOff(world, bx, by, bz + 1) || isDropOff(world, bx, by, bz + 2);
        if (dropNegZ && dropPosZ) {
            int safeZ = (isDropOff(world, bx, by, bz - 1) ? 0 : 1) + (isDropOff(world, bx, by, bz + 1) ? 0 : 1);
            if (safeZ <= 1) {
                return true;
            }
        }

        return false;
    }

    static boolean isChokepoint(Location loc) {
        return isNarrowTunnel(loc) || isNarrowBridge(loc);
    }

    static boolean isDeepWater(boolean inWater, int depth, int waterSides) {
        return inWater && (depth >= 2 || waterSides >= 3);
    }

    static boolean isWaterCamping(Location loc) {
        World world = loc.getWorld();
        if (world == null) {
            return false;
        }

        int bx = loc.getBlockX();
        int by = loc.getBlockY();
        int bz = loc.getBlockZ();
        if (!world.isChunkLoaded(bx >> 4, bz >> 4)) {
            return false;
        }

        boolean feetWater = world.getBlockAt(bx, by, bz).getType() == Material.WATER;
        boolean belowWater = by - 1 >= world.getMinHeight() && world.getBlockAt(bx, by - 1, bz).getType() == Material.WATER;
        if (!feetWater && !belowWater) {
            return false;
        }

        int depth = 0;

        for (int dy = 0; dy <= 3; dy++) {
            int y = (feetWater ? by : by - 1) - dy;
            if (y < world.getMinHeight() || world.getBlockAt(bx, y, bz).getType() != Material.WATER) {
                break;
            }

            depth++;
        }

        int sides = 0;
        int wy = feetWater ? by : by - 1;

        for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            int nx = bx + d[0];
            int nz = bz + d[1];
            if (world.isChunkLoaded(nx >> 4, nz >> 4) && world.getBlockAt(nx, wy, nz).getType() == Material.WATER) {
                sides++;
            }
        }

        return isDeepWater(true, depth, sides);
    }

    static Location findOpenStandoffSpot(Wolf w, Player foe, Location anchor, double maxRange, int slot, int packSize, List<Location> allies) {
        World world = w.getWorld();
        Location wl = w.getLocation();
        Location fl = foe.getLocation();
        double baseAngle = Math.atan2(wl.getZ() - fl.getZ(), wl.getX() - fl.getX());
        double slotOffset = packSize <= 1 ? 0.0 : (slot % 2 == 0 ? 1 : -1) * 0.45 * ((slot + 1) / 2);
        double[] radii = new double[]{5.0, 4.4, 6.0, 7.0};
        double[] deltas = new double[]{0.0, 0.4, -0.4, 0.85, -0.85, 1.35, -1.35};
        Location best = null;
        double bestScore = Double.MAX_VALUE;

        for (double r : radii) {
            for (double d : deltas) {
                double ang = baseAngle + slotOffset + d;
                Location spot = resolvePlatform(world, fl.getX() + Math.cos(ang) * r, wl.getY(), fl.getZ() + Math.sin(ang) * r);
                if (spot != null
                    && !isChokepoint(spot)
                    && (anchor == null || anchor.getWorld() != world || !(spot.distanceSquared(anchor) > maxRange * maxRange))) {
                    double hd2 = horizDistSq(spot, fl);
                    if (!(hd2 < 17.64) && !(hd2 > 51.84)) {
                        double clumpPenalty = tooCloseToAlly(spot, allies) ? 18.0 : 0.0;
                        double score = spot.distanceSquared(wl) + clumpPenalty + Math.abs(Math.sqrt(hd2) - 5.2) * 2.0;
                        if (score < bestScore) {
                            bestScore = score;
                            best = spot;
                        }
                    }
                }
            }

            if (best != null) {
                break;
            }
        }

        return best;
    }

    static Location spreadMoveAim(Wolf w, Location from, Location aim, List<Location> allies) {
        if (allies != null && !allies.isEmpty() && !isChokepoint(from)) {
            double repX = 0.0;
            double repZ = 0.0;
            double nearSq = 4.840000000000001;
            int count = 0;

            for (Location al : allies) {
                if (al.getWorld() == from.getWorld()) {
                    double dx = from.getX() - al.getX();
                    double dz = from.getZ() - al.getZ();
                    double d2 = dx * dx + dz * dz;
                    if (!(d2 >= nearSq)) {
                        double d = Math.sqrt(Math.max(0.04, d2));
                        double weight = (2.2 - d) / d;
                        repX += dx * weight;
                        repZ += dz * weight;
                        count++;
                    }
                }
            }

            if (count == 0) {
                return null;
            }

            double len = Math.hypot(repX, repZ);
            if (len < 1.0E-4) {
                return null;
            }

            double shift = 1.5;
            Location shifted = resolvePlatform(w.getWorld(), aim.getX() + repX / len * shift, aim.getY(), aim.getZ() + repZ / len * shift);
            return shifted != null && !w.collidesAt(shifted) ? shifted : null;
        }

        return null;
    }

    private static Location resolveExactPlatform(World world, double x, double baseY, double z, Wolf w) {
        int bx = (int)Math.floor(x);
        int bz = (int)Math.floor(z);
        if (!world.isChunkLoaded(bx >> 4, bz >> 4)) {
            return null;
        }

        int by = (int)Math.floor(baseY);

        for (int dy : new int[]{0, 1, -1, 2, -2}) {
            Location center = new Location(world, bx + 0.5, by + dy, bz + 0.5);
            if (Landing.platform(center) && hazardPriority(center.getBlock().getType()) == 0 && !Footing.heat(world, x, by + dy, z, 0.38)) {
                Location exact = new Location(world, x, by + dy, z);
                if (!w.collidesAt(exact)) {
                    return exact;
                }

                if (!Footing.heat(world, center.getX(), by + dy, center.getZ(), 0.38) && !w.collidesAt(center)) {
                    return center;
                }
            }
        }

        return null;
    }

    private static Location resolvePlatform(World world, double x, double baseY, double z) {
        int bx = (int)Math.floor(x);
        int bz = (int)Math.floor(z);
        if (!world.isChunkLoaded(bx >> 4, bz >> 4)) {
            return null;
        }

        int by = (int)Math.floor(baseY);

        for (int dy : new int[]{0, 1, -1, 2, -2}) {
            Location loc = new Location(world, bx + 0.5, by + dy, bz + 0.5);
            if (Landing.platform(loc) && hazardPriority(loc.getBlock().getType()) == 0 && !Footing.heat(world, loc.getX(), by + dy, loc.getZ(), 0.38)) {
                return loc;
            }
        }

        return null;
    }

    static double horizDistSq(Location a, Location b) {
        double dx = a.getX() - b.getX();
        double dz = a.getZ() - b.getZ();
        return dx * dx + dz * dz;
    }

    record ArrowDodge(Location spot, Vector dashDir) {
    }
}
