package dev.trailfang;

import java.util.*;
import org.bukkit.Location;
import org.bukkit.util.Vector;

/** Give the wolf already entering a narrow stretch a moment to clear it.
 * No reservation to renew, and no queue for emergencies, combat in reach
 * or retreat. A stuck leader cannot keep the others waiting indefinitely. */
final class Passage {
    private long began=-9999,cooldown;
    private Location entry;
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
