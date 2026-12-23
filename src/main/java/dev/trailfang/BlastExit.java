package dev.trailfang;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.util.Vector;

/** Compare otherwise improving escape routes. Never reject the only exit
 * because it is already in use. This snapshot is local to one decision. */
record BlastExit(Location start,List<Location> occupied) {
    static BlastExit plan(Companion c,Hazards.Zone zone,UUID opponent) {
        if(zone.kind()!=Hazards.Kind.TNT && zone.kind()!=Hazards.Kind.CREEPER)return null;
        var a=c.wolf.getLocation();
        List<Location> taken=new ArrayList<>();
        if(opponent!=null)for(var other:c.app.pets.values()){
            if(c==other || !c.ownerId.equals(other.ownerId) || other.escape==null ||
                    !other.motion.evading(opponent) || other.wolf.getWorld()!=a.getWorld() ||
                    other.escape.getWorld()!=a.getWorld() || !other.wolf.isValid() || other.wolf.isDead() ||
                    other.wolf.getLocation().distanceSquared(a)>64)continue;
            taken.add(other.escape);
            if(taken.size()>=12)break;
        }
        return new BlastExit(a,taken);
    }

    static double shared(double distance) {
        return Math.clamp((2.1-distance)*.78,0,1.45);
    }

    double penalty(Location at){
        double cost=0;
        for(var other:occupied)cost=Math.max(cost,shared(at.distance(other)));
        Vector velocity=at.toVector().subtract(start.toVector()).setY(0);
        if(velocity.lengthSquared()<.04)return cost;
        // One more stride is possible after MoveControl releases the goal.
        var brake=at.clone().add(velocity.normalize().multiply(.92));
        if(!Traversal.loaded(brake) || !Landing.platform(brake) ||
                Footing.heat(brake.getWorld(),brake.getX(),brake.getY(),brake.getZ(),.34) ||
                Mechanisms.loose(brake.clone().subtract(0,1,0).getBlock()))cost+=1.05;
        return cost;
    }
}
