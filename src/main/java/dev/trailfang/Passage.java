package dev.trailfang;

import java.util.*;
import org.bukkit.Location;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Openable;
import org.bukkit.util.Vector;

/** Give the wolf already entering a narrow stretch a moment to clear it.
 * No reservation to renew, and no queue for emergencies, combat in reach
 * or retreat. A stuck leader cannot keep the others waiting indefinitely. */
final class Passage {
    private long began=-9999,cooldown;
    private Location entry;
    private long nextDoorCheck = -1;
    private record Opening(Location center, int x, int z) {
        double past(Location a) {
            return (a.getX()-center.getX())*x + (a.getZ()-center.getZ())*z;
        }
        double offset(Location a) {
            return (a.getZ()-center.getZ())*x - (a.getX()-center.getX())*z;
        }
        Location point(double along, double side) {
            return center.clone().add(x*along-z*side, 0, z*along+x*side);
        }
        boolean stillOpen(Location from, Location owner) {
            if (from.getWorld()!=center.getWorld() || from.distanceSquared(center)>25
                    || past(owner)<.75 || past(from)>=1.14 || Math.abs(offset(from))>4
                    || !Traversal.loaded(center)) return false;
            var leaf=center.getBlock();
            return WorkSpace.doorway(leaf.getType()) && leaf.getBlockData() instanceof Openable door && door.isOpen();
        }
    }
    private Opening opening, recent;
    private long yieldUntil = -1, seen = -1, arrived = -200;

    static void notice(org.bukkit.entity.Player owner, List<Companion> pack, long now) {
        if (pack.isEmpty() || now%2!=0 || owner.isGliding() || owner.isFlying()) return;
        var leaf = owner.getLocation().getBlock();
        if (!WorkSpace.doorway(leaf.getType()) || !(leaf.getBlockData() instanceof Openable d)
                || !d.isOpen() || !(d instanceof Directional facing)) return;
        boolean east = facing.getFacing().getModX()!=0;
        for (Companion c : pack) {
            if (c.sitHome!=null || c.wolf.getWorld()!=owner.getWorld() || c.inCombat()) continue;
            double before = east ? leaf.getX()+.5-c.wolf.getX() : leaf.getZ()+.5-c.wolf.getZ();
            if (Math.abs(before)<.5 || Math.abs(before)>9) continue;
            Passage q=Pack.state(c).passage;
            q.recent=opening(leaf,d,east,before>0 ? 1 : -1);
            q.seen=now+72;
        }
    }

    // A short normal follow may otherwise stop *inside* the open leaf: the
    // owner is already closer than STOP. Only active on the owner-follow goal.
    static boolean crossing(Companion c, Location from, Location end) {
        if (c.sitHome != null || c.wolf.getTarget() instanceof org.bukkit.entity.Player
                || from.getWorld() != end.getWorld() || Math.abs(from.getY()-end.getY()) > 1.25
                || !c.wolf.isOnGround() || c.wolf.isInWater()) return false;
        double distance = from.distanceSquared(end);
        if (distance < .81 || distance > 144) return false;
        Passage q = Pack.state(c).passage;
        if (c.app.time < q.nextDoorCheck) return q.opening != null;
        boolean approaching = q.opening == null;
        // A player turning just beyond the door should not strand the last wolf.
        if (q.opening == null || !q.opening.stillOpen(from, end)) {
            q.opening = c.app.time<=q.seen && q.recent!=null && q.recent.stillOpen(from,end)
                ? q.recent : openDoor(from, end);
        }
        if (q.opening != null && c.hasNearbyHostilePlayer(PursuitPolicy.range(true))) q.opening = null;
        if (q.opening != null && approaching && c.app.time-q.arrived>=130) q.arrived=c.app.time;
        q.nextDoorCheck = c.app.time + (q.opening == null ? 5 : 1);
        return q.opening != null;
    }

    /** A closed door may have already spent most of the normal follow timer.
     * Let a real crossing finish once. Never reset the timer or extend an emergency. */
    static boolean walkingThrough(Companion c, org.bukkit.entity.Player owner) {
        Passage q = Pack.state(c).passage;
        return q.opening != null && c.app.time <= q.nextDoorCheck+2 && c.app.time-q.arrived<82
            && c.goal.followingOwner() && !c.inCombat() && q.opening.stillOpen(c.wolf.getLocation(),owner.getLocation());
    }

    static boolean straddles(double wolf, double owner, double side) {
        return Math.abs(owner) > .75 && wolf * Math.signum(owner) < 1.13 && Math.abs(side) < .96;
    }

    private static Opening openDoor(Location from, Location end) {
        double dx = end.getX()-from.getX(), dz = end.getZ()-from.getZ();
        int n = (int)Math.ceil(Math.max(Math.abs(dx), Math.abs(dz))*2);
        if (n < 1) return null;
        int lastX = Integer.MIN_VALUE, lastZ = Integer.MIN_VALUE;
        for (int i = 0; i <= n; i++) {
            int x = Location.locToBlock(from.getX()+dx*i/n), z = Location.locToBlock(from.getZ()+dz*i/n);
            if (x == lastX && z == lastZ) continue;
            lastX=x;
            lastZ=z;
            if (!from.getWorld().isChunkLoaded(x>>4,z>>4)) return null;
            var b = from.getWorld().getBlockAt(x, from.getBlockY(), z);
            if (!WorkSpace.doorway(b.getType()) || !(b.getBlockData() instanceof Openable d)
                    || !d.isOpen() || !(d instanceof Directional facing)) continue;
            boolean east = facing.getFacing().getModX() != 0;
            double along = east ? dx : dz;
            if (Math.abs(along) < .6) continue;
            double a = east ? from.getX()-x-.5 : from.getZ()-z-.5;
            double side = east ? from.getZ()-z-.5 : from.getX()-x-.5;
            if (!straddles(a, a+along, side-Math.min(0,a/along)*(east ? dz : dx))) continue;
            return opening(b,d,east,along > 0 ? 1 : -1);
        }
        return null;
    }

    private static Opening opening(org.bukkit.block.Block b, Openable d, boolean east, int dir) {
        Location center = b.getLocation().add(.5, 0, .5);
        // The open door takes up a thin strip on one side of the opening.
        if (d instanceof org.bukkit.block.data.type.Door) {
            Vector edge = b.getBoundingBox().getCenter();
            if (east) center.add(0,0,Math.copySign(.095, center.getZ()-edge.getZ()));
            else center.add(Math.copySign(.095, center.getX()-edge.getX()),0,0);
        }
        return new Opening(center, east ? dir : 0, east ? 0 : dir);
    }

    // When the player is far beyond a doorway, heading straight for them again can
    // wedge the following wolf against the jamb. Line up before the front paws reach it.
    static boolean align(Companion c, Location from, Location end, double dx, double dz, double speed) {
        if (c.inCombat() || c.called() || c.wolf.getTarget()!=null || c.wolf.getNoDamageTicks()>0
                || !c.wolf.isOnGround() || Math.abs(from.getY()-from.getBlockY())>.22) return false;
        boolean east=Math.abs(dx)>Math.abs(dz);
        double forward=east?dx:dz;
        if (Math.abs(forward)<.8) return false;
        int dir=forward>0?1:-1;
        int here=east?from.getBlockX():from.getBlockZ();
        double a=east?from.getX():from.getZ(), b=east?from.getZ():from.getX();
        double slope=(east?dz:dx)/forward;
        for (int i=-1;i<=4;i++) {
            int along=here+i*dir;
            double gap=(along+.5-a)*dir;
            if (gap < -.97 || gap > 4.2) continue;
            double projected=b+(along+.5-a)*slope;
            int across=Location.locToBlock(projected);
            for (int j=0;j<5;j++) {
                int off=across+(j%2==0 ? j/2 : -(j+1)/2);
                if (Math.abs(off+.5-projected)>1.65) continue;
                int x=east?along:off, z=east?off:along;
                var w=from.getWorld();
                if (!w.isChunkLoaded(x>>4,z>>4)) continue;
                var cell=CollisionPlane.sample(w,x,from.getBlockY(),z);
                if (cell.air || !WorkSpace.doorway(cell.type)
                        || !(cell.block.getBlockData() instanceof org.bukkit.block.data.type.Door d)
                        || !d.isOpen() || (d.getFacing().getModX()!=0)!=east) continue;
                if (j!=0) {
                    // The opening is beside a wall on the intended line. Never veer into
                    // a neighbouring room just because its door happens to be open.
                    int u=east?along:across, v=east?across:along;
                    if (!w.isChunkLoaded(u>>4,v>>4) || !CollisionPlane.sample(w,u,from.getBlockY(),v).fullCube())
                        continue;
                }
                Opening door=opening(cell.block,d,east,dir);
                if (door.past(end)<1.25 || Math.abs(door.offset(from))>2.4 || c.hasNearbyHostilePlayer(PursuitPolicy.range(true)))
                    return false;
                return centre(c,from,door,gap,speed);
            }
        }
        return false;
    }

    private static boolean centre(Companion c,Location from,Opening door,double gap,double speed) {
        double side=door.offset(from);
        var v=c.wolf.getVelocity();
        double drift=v.getZ()*door.x-v.getX()*door.z;
        // Leave room for the last bit of lateral velocity. Do not step into the
        // opening until the entire width fits between the frame and the open leaf.
        Location aim;
        if (gap>.76 && (Math.abs(side)>.095 || Math.abs(side+drift)>.096)) {
            double along=Math.max(-.015,gap-1.12);
            double correction=Math.max(-.16,Math.min(.16,-drift*1.35));
            aim=door.point(-gap+along,correction);
        } else {
            double correction=Math.max(-.08,Math.min(.08,-drift*1.4));
            aim=door.point(Math.min(1.15,-gap+1.08),correction);
        }
        double d=Math.sqrt(Step.horizontal(from,aim));
        if (d<.02) return false;
        if (d>2.45) aim=from.clone().add(aim.toVector().subtract(from.toVector()).multiply(2.45/d));
        if (Traversal.walk(c,from,aim,false)==null || Landing.touchesSculk(aim)
                || !c.motion.safeCombatPath(from,aim)) return false;
        if (d<.65) speed*=Math.min(1,Math.sqrt(Math.max(.08,(d-.025)/.28)));
        return SurfaceRun.order(c,aim,speed);
    }

    /** The pack does not assemble outside a PvE door. If two shoulders meet
     * at the frame, the nearer one continues and the other leaves half a step. */
    static boolean pass(Companion c, Location from, Location owner) {
        Passage q = Pack.state(c).passage;
        Opening door = q.opening;
        if (door == null || c.inCombat() || c.retreating || c.called() || c.wolf.isInWater()
                || c.wolf.getTarget()!=null || Math.abs(from.getY()-door.center.getY())>.12) return false;
        double ahead = door.past(from), side = door.offset(from);
        if (ahead < -1.85 || ahead > 1.14 || Math.abs(side) > 1.1) return false;
        long now = c.app.time;
        // A full-length native route already has good clearance. Short follow
        // paths need help when the owner stops just outside or turns the corner.
        if (ahead < -.59 && now >= q.yieldUntil+6 && c.app.pets.size()>1) {
            for (var mate : from.getWorld().getNearbyEntitiesByType(org.bukkit.entity.Wolf.class, from, .89)) {
                if (mate == c.wolf || !c.ownerId.equals(mate.getOwnerUniqueId()) || mate.isSitting()
                        || mate.isLeashed() || mate.getTarget()!=null) continue;
                Location at = mate.getLocation();
                if (door.past(at)<ahead-.30 || door.past(at)>-.30 || Math.abs(door.offset(at))>1
                        || !mate.isAware() || !mate.isOnGround()) continue;
                double closer = at.distanceSquared(door.center)-from.distanceSquared(door.center);
                if (closer < -.08 || Math.abs(closer)<=.08 && mate.getEntityId()<c.wolf.getEntityId()) {
                    q.yieldUntil=now+7;
                    break;
                }
            }
        }
        boolean yielding = ahead < -.59 && now < q.yieldUntil;
        if (!yielding && Math.abs(door.offset(owner))<.8
                && (door.past(owner)>4 || ahead>-.45 || Math.abs(side)<.11)) return false;
        Location step = yielding ? door.point(-1.82,Math.copySign(.59,side))
            : ahead < -.60 && Math.abs(side)>.105 ? door.point(-.95,0)
            : door.point(1.22,0);
        if (Traversal.walk(c,from,step,true)==null) {
            if (!yielding) return false;
            step = door.point(-1.5,side);
            if (Traversal.walk(c,from,step,true)==null) return false;
        }
        if (!Precision.steer(c.wolf,step,Pace.WALK)) return false;
        if (c.wolf.getPathfinder().hasPath()) c.wolf.getPathfinder().stopPathfinding();
        return true;
    }

    static boolean waiting(Companion c,Location from,Location end) {
        long t=c.app.time;
        if(c.app.pets.size()<2 || c.retreating || c.called() || c.fetch!=null ||
                Decision.urgent(c,t) || !c.wolf.isOnGround() || c.wolf.isInWater() ||
                c.wolf.getWorld()!=end.getWorld())return false;
        Passage q=Pack.state(c).passage;
        if(t<q.cooldown)return false;
        Vector line=end.toVector().subtract(from.toVector()).setY(0);
        if(line.lengthSquared()<5)return false;
        line.normalize();
        Location at=from.clone().add(line.clone().multiply(1.06));
        double rx=line.getZ()*.83,rz=-line.getX()*.83;
        if(!Traversal.loaded(at) || !wall(at.clone().add(rx,0,rz)) ||
                !wall(at.clone().subtract(rx,0,rz)) || Traversal.walk(c,from,at,true)==null)return false;
        for(Companion m:c.app.pets.values()) {
            if(m==c || m.wolf.getWorld()!=from.getWorld() || !m.ownerId.equals(c.ownerId) ||
                    (c.sitHome==null)!=(m.sitHome==null) || !m.free() ||
                    c.wolf.getTarget()!=m.wolf.getTarget() || m.retreating || m.escape!=null)continue;
            Location a=m.wolf.getLocation();
            double ahead=Hunt.along(a,from,line);
            if(Math.abs(a.getY()-from.getY())>.65 || Math.abs(Hunt.across(a,from,line))>.62 ||
                    ahead>1.56 || ahead<-.06 || ahead<=.06 && m.wolf.getUniqueId().compareTo(c.wolf.getUniqueId())>=0)continue;
            if(q.entry==null || q.entry.getWorld()!=at.getWorld() || q.entry.distanceSquared(at)>.81) {
                q.entry=at;q.began=t;
            }
            if(t-q.began>=5) {
                q.cooldown=t+12;q.entry=null;
                return false;
            }
            var nav=c.wolf.getPathfinder();
            if(nav.hasPath())nav.stopPathfinding();
            return true;
        }
        q.entry=null;
        return false;
    }

    private static boolean wall(Location at) {
        if(!Traversal.loaded(at))return false;
        var b=at.getBlock();
        return !b.isPassable() && !b.isLiquid() && !b.getCollisionShape().getBoundingBoxes().isEmpty();
    }
}
