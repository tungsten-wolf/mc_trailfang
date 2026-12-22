package dev.trailfang;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.util.Vector;
import java.util.*;

/** Pause failed targets individually, so other threats can still be dealt with. */
final class Pursuit {
    private record Blocked(Vector position,long until) {}
    private final Map<UUID,Blocked> ignored=new HashMap<>();
    long guardUntil;
    private UUID current;
    private int failures;
    private double best;
    private long improved;

    static boolean airborneTarget(boolean ground,boolean water,boolean flying,double height,double horizontalSq) {
        return !ground && !water && height>3 && (flying || horizontalSq<16);
    }
    boolean avoid(Companion c,LivingEntity enemy) {
        return avoid(c,enemy,c.wolf.getLocation(),enemy.getLocation());
    }
    boolean avoid(Companion c,LivingEntity enemy,Location here,Location there) {
        long now=c.app.time;
        UUID id=enemy.getUniqueId();
        double gap=here.distanceSquared(there);
        Blocked pause=ignored.get(id);
        if (pause!=null) {
            if (gap<=4 && c.wolf.hasLineOfSight(enemy)) {
                ignored.remove(id);
                return false;
            }
            if (now<pause.until && pause.position.distanceSquared(there.toVector())<9) return true;
            ignored.remove(id);
        }
        double height=there.getY()-here.getY();
        boolean flying=enemy instanceof Ghast || enemy instanceof EnderDragon || enemy instanceof Wither
                || enemy instanceof Phantom || enemy instanceof Vex || enemy instanceof Blaze;
        if (!airborneTarget(enemy.isOnGround(),enemy.isInWater(),flying,height,gap-height*height)) return false;
        guardUntil=now+40;
        return true;
    }
    boolean failed(UUID target,long now,double distance,boolean usable) {
        if (!target.equals(current) || distance<best-1) {
            current=target;
            improved=now;
            best=distance;
            failures=0;
        }
        failures=usable ? 0 : failures+1;
        return failures>=3 || now-improved>=50;
    }
    void reset() { current=null; failures=0; }
    void abandon(Companion c, LivingEntity enemy) {
        reset();
        long now=c.app.time;
        ignored.values().removeIf(b->now>=b.until);
        ignored.put(enemy.getUniqueId(),new Blocked(enemy.getLocation().toVector(),now+100));
        guardUntil=now+100;
        c.disengage();
        c.fetch=null;
        c.wolf.getPathfinder().stopPathfinding();
    }
    static int targetY(double hereY,double endY,double distance,double total) {
        double shift=total>1e-6?(endY-hereY)*Math.min(1,distance/total):0;
        return (int)Math.floor(hereY+Math.clamp(shift,-8,8));
    }
    // Use loaded intermediate goals for long shots outside the ordinary pathfinder range.
    static Location waypoint(Location here,Location end) {
        Vector dir=end.toVector().subtract(here.toVector()).setY(0);
        double totalSq=dir.lengthSquared();
        if (totalSq<=14*14) return end;
        double total=Math.sqrt(totalSq);
        dir.multiply(1.0/total);
        for (int distance:new int[]{12,9,6,4}) {
            int baseY=targetY(here.getY(),end.getY(),distance,total);
            for (int side:new int[]{0,2,-2}) {
                Location aim=here.clone().add(dir.getX()*distance-dir.getZ()*side,0,dir.getZ()*distance+dir.getX()*side)
                        .toBlockLocation().add(.5,0,.5);
                aim.setY(baseY);
                for (int y:new int[]{0,1,-1,2,-2,3,-3}) {
                    Location at=aim.clone().add(0,y,0);
                    if (Landing.platform(at) || Landing.safeStep(at) && at.getBlock().getType()==Material.WATER) return at;
                }
            }
        }
        return null;
    }
}
