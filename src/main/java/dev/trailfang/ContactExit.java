package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockSupport;

/** A route out of a hazardous plant must start where the paws actually are.
 * Its first tile cannot be treated like a new, forbidden destination. */
final class ContactExit {
    private static final BlockFace[] STEPS={BlockFace.NORTH,BlockFace.SOUTH,BlockFace.WEST,BlockFace.EAST};
    private final Location start,end;
    private final BlockFace side;
    private final long since;

    private ContactExit(Location from,Location pad,BlockFace face,long t) {
        start=from.clone();end=pad;side=face;since=t;
    }

    private static boolean able(Companion c) {
        var w=c.wolf;
        return c.free() && !c.transferring && !c.restricted && !c.diving.active &&
                !c.emergencyRescue && !c.motion.airborne() && !w.isInLava() && !w.isInWater() &&
                w.getFireTicks()<=0 && w.getWidth()<=1 && w.getHeight()<=1 && Precision.controlled(w);
    }

    private static boolean plant(Material m) {
        return m==Material.WITHER_ROSE || m==Material.SWEET_BERRY_BUSH;
    }

    private static boolean floor(Block b) {
        return !b.isLiquid() && !ShoreApproach.waterBlock(b) && !Landing.danger(b.getType()) &&
                !Mechanisms.loose(b) && b.getBlockData().isFaceSturdy(BlockFace.UP,BlockSupport.FULL);
    }

    private static boolean clean(Block b) {
        return b.isPassable() && !b.isLiquid() && !ShoreApproach.waterBlock(b) && !Landing.danger(b.getType())
                && !Landing.sculkTrigger(b.getType());
    }

    // Stay in one column until the first edge. Both the landing and
    // the next tile must be supported, with the full descent clear.
    private static Location pad(Companion c,Location a,BlockFace side) {
        int dx=side.getModX(),dz=side.getModZ();
        double radius=c.wolf.getWidth()*.5;
        var edge=a.clone().add(dx,0,dz);
        if(!Traversal.loaded(edge) || !Traversal.loaded(edge.clone().add(dx,0,dz)))return null;
        var tile=edge.getBlock();
        int drop=0;
        while(drop<=2 && clean(tile.getRelative(BlockFace.DOWN))) {
            drop++;tile=tile.getRelative(BlockFace.DOWN);
        }
        if(drop>2 || !floor(tile.getRelative(BlockFace.DOWN)))return null;
        var next=tile.getRelative(side);
        if(!floor(next.getRelative(BlockFace.DOWN)))return null;
        for(int i=0;i<=drop+1;i++)
            if(!clean(tile.getRelative(0,i,0)) || !clean(next.getRelative(0,i,0)))return null;
        var goal=tile.getLocation().add(.5,0,.5);
        if(dx==0)goal.setX(a.getX());else goal.setZ(a.getZ());
        var brake=goal.clone().add(dx,0,dz);
        goal.add(dx*.23,0,dz*.23);
        if(dx==0 && Math.abs(goal.getX()-tile.getX()-.5)+radius>.50001 ||
                dz==0 && Math.abs(goal.getZ()-tile.getZ()-.5)+radius>.50001 ||
                !Perch.guardRoom(c,goal) || !Perch.guardRoom(c,brake) ||
                !c.motion.safeCombatPath(a,goal) || !c.motion.safeCombatPath(goal,brake) ||
                !Footing.clear(a,goal) || Landing.touchesSculk(goal) || Landing.touchesSculk(brake) ||
                Traversal.surface(c,goal,.01,.01)==null || Traversal.walk(c,goal,brake,true)==null)return null;
        return goal;
    }

    static ContactExit find(Companion c,Location at) {
        if(!c.wolf.isOnGround() || Math.abs(at.getY()-at.getBlockY())>.01 || !able(c) ||
                !Traversal.loaded(at) || at.getBlockY()-3<=at.getWorld().getMinHeight() ||
                at.getBlockY()+1>=at.getWorld().getMaxHeight() || !plant(at.getBlock().getType()) ||
                !floor(at.getBlock().getRelative(BlockFace.DOWN)) ||
                !clean(at.getBlock().getRelative(BlockFace.UP)) ||
                Hazards.explosiveThreat(c.app.hazards.scan(at),Hazards.body(at))!=null)return null;
        ContactExit best=null;
        for(var face:STEPS) {
            Location q=pad(c,at,face);
            if(q!=null && (best==null || q.distanceSquared(at)<best.end.distanceSquared(at)))
                best=new ContactExit(at,q,face,c.app.time);
        }
        return best;
    }

    Location goal() { return end; }

    boolean walk(Companion c,Location at) {
        if(c.escape!=end || end.getWorld()!=at.getWorld() || c.app.time-since>24 || !able(c) ||
                Math.abs(at.getY()-start.getY())>.02 || !Traversal.loaded(at) || !Traversal.loaded(start) ||
                !plant(start.getBlock().getType()) || !floor(start.getBlock().getRelative(BlockFace.DOWN)) ||
                !clean(start.getBlock().getRelative(BlockFace.UP)) ||
                Hazards.explosiveThreat(c.app.hazards.scan(at),Hazards.body(at))!=null)return false;
        // The centre enters the next cell while the rear paws may
        // still be on the lip. Recheck both columns from the original
        // support, with the current lateral offset, until the paws clear.
        int dx=side.getModX(),dz=side.getModZ();
        double remaining=(end.getX()-at.getX())*dx+(end.getZ()-at.getZ())*dz;
        if(remaining<.12 || remaining>1.8 ||
                (at.getBlockX()!=start.getBlockX() || at.getBlockZ()!=start.getBlockZ()) &&
                (at.getBlockX()!=end.getBlockX() || at.getBlockZ()!=end.getBlockZ()))return false;
        var from=start.clone();
        if(dx==0)from.setX(at.getX());else from.setZ(at.getZ());
        var goal=pad(c,from,side);
        if(goal==null || goal.getBlockY()!=end.getBlockY())return false;
        var nav=c.wolf.getPathfinder();
        if(nav.hasPath())nav.stopPathfinding();
        return Precision.steer(c.wolf,goal,Math.min(1.15,c.app.cfg.fleeSpeed));
    }
}
