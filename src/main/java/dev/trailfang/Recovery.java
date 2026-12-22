package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;

/** A retreat is still a retreat. Permit a short walk to an existing drop near
 * the owner without granting combat permission or changing the pickup event. */
final class Recovery {
    private Recovery() {}

    static boolean blocked(Companion c,Player owner) {
        if(!c.retreating)return false;
        long t=c.app.time;
        return !Decision.calm(c,t) || c.bag.hasFood() || c.rest.spot!=null ||
                Pack.state(c).vitals.freshHit(t) || owner==null ||
                owner.getWorld()!=c.wolf.getWorld() || owner.isDead() || !owner.isOnline() ||
                owner.isFlying() || owner.isInWater() || owner.isGliding() || owner.isInsideVehicle() ||
                c.wolf.getLocation().distanceSquared(owner.getLocation())>=25 ||
                !c.wolf.hasLineOfSight(owner) || c.app.activeShaft(owner)!=null ||
                WorkSpace.working(owner,t);
    }

    // A pre-emptive break can otherwise latch forever above the configured
    // low-health floor. Only wind down at the owner's side after danger ends.
    static boolean settled(Companion c) {
        Player owner=c.owner();
        return c.retreating && owner!=null && c.fetch==null && !blocked(c,owner) && !owner.isSprinting() &&
                c.wolf.getLocation().distanceSquared(owner.getLocation())<=9 &&
                Pack.safe(c,c.wolf.getLocation()) && !c.app.lookout.enemy(c,c.app.time);
    }

    static boolean reachable(Companion c,Player owner,Item item) {
        if(!c.retreating)return true;
        if(item.getItemStack().getType()!=Material.ROTTEN_FLESH ||
                item.getWorld()!=owner.getWorld() || item.getWorld()!=c.wolf.getWorld())return false;
        Location here=c.wolf.getLocation(),at=item.getLocation();
        double limit=Math.min(3,c.app.cfg.pickup);
        if(limit<=0 || here.distanceSquared(at)>limit*limit || Math.abs(here.getY()-at.getY())>.6 ||
                at.distanceSquared(owner.getLocation())>16 || !Traversal.loaded(at) ||
                !c.wolf.hasLineOfSight(item) || !Pack.safe(c,at) ||
                !Bank.land(here,at) || Traversal.walk(c,here,at,true)==null)return false;
        // Share the same world scan as the warning bark. Do not walk past
        // a known foe just because its most recent hit has expired.
        return !c.app.lookout.enemy(c,c.app.time);
    }

    static boolean blockedGoal(Companion c,Player owner) {
        if(!c.retreating)return false;
        Item item=c.fetch;
        return item==null || c.app.time>=c.fetchUntil || blocked(c,owner) ||
                item.getPickupDelay()>0 || !item.canMobPickup() ||
                item.getOwner()!=null && !c.ownerId.equals(item.getOwner()) ||
                !reachable(c,owner,item);
    }

    private static boolean shortPath(Companion c,Pathfinder.PathResult path,Location here,Location at) {
        if(!Routes.usable(c,path,at,true) || PathNodes.end(c,path).distanceSquared(at)>1)return false;
        Location prev=here;
        double length=0;
        var points=PathNodes.steps(c,path);
        if(points.size()>6)return false;
        for(int i=Math.max(0,path.getNextPointIndex());i<points.size();i++) {
            Location point=points.get(i);
            length+=point.distance(prev);
            if(length>here.distance(at)+1 || Math.abs(point.getY()-here.getY())>.6 ||
                    Traversal.walk(c,prev,point,true)==null)return false;
            prev=point;
        }
        return true;
    }

    // No parkour, long detour, or rush speed to collect a meal. Re-evaluate
    // the actual route on the next tick, even if one was already in progress.
    static void approach(Companion c,Location from,Location end) {
        var nav=c.wolf.getPathfinder();
        if(from.distanceSquared(end)<=2.25) {
            if(nav.hasPath())nav.stopPathfinding();
            return;
        }
        if(nav.hasPath()) {
            if(shortPath(c,nav.getCurrentPath(),from,end))return;
            nav.stopPathfinding();
        }
        if(Precision.steer(c.wolf,end,1.0))return;
        if(!c.app.reservePath())return;
        var path=nav.findPath(end);
        if(shortPath(c,path,from,end))nav.moveTo(path,1.0);
        else {c.fetch=null;c.nextPickup=c.app.time+20;}
    }
}
