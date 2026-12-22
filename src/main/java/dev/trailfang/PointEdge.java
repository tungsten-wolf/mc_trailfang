package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockSupport;
import org.bukkit.util.BoundingBox;

/** A tip can widen below a new segment, or leave a paw balanced on
 * the lip of the frustum. Only moves off an existing contact use this. */
final class PointEdge {
    private PointEdge(){}
    private static final double EPS=.00001;
    static Location exit(Companion c,Location from,Location end){
        if(Math.abs(from.getY()-Math.rint(from.getY()))>EPS)return null;
        double x=from.getX(),z=from.getZ(),r=c.wolf.getWidth()*.5-EPS;
        int y=from.getBlockY();
        var world=from.getWorld();
        for(int i=Location.locToBlock(x-r);i<=Location.locToBlock(x+r);i++)
            for(int k=Location.locToBlock(z-r);k<=Location.locToBlock(z+r);k++){
                if(!world.isChunkLoaded(i>>4,k>>4))return null;
                var at=world.getBlockAt(i,y,k);
                var below=world.getBlockAt(i,y-1,k);
                boolean perch=below.getType()==Material.POINTED_DRIPSTONE && LowStep.point(at);
                if(!perch && at.getType()!=Material.POINTED_DRIPSTONE && at.getType()!=Material.BAMBOO)continue;
                var stem=perch?below:at;
                for(var part:stem.getCollisionShape().getBoundingBoxes()){
                    if(!Brush.soft(stem,part) || !Brush.hit(x-i,z-k,0,0,r,part))continue;
                    var box=part.clone().shift(i,stem.getY(),k);
                    if(perch && Math.abs(box.getMaxY()-from.getY())<EPS)
                        return descend(c,from,end,box,r);
                    if(!perch && !Brush.hit(x-i,z-k,0,0,r-Brush.FLEX,part))
                        return release(c,from,box,r);
                }
            }
        return null;
    }
    // The new geometry overlaps the start. Leave by the nearest face,
    // without borrowing extra clearance or pushing through the centre.
    private static Location release(Companion c,Location from,BoundingBox b,double r){
        double x=from.getX(),z=from.getZ();
        double[] edges={x+r-b.getMinX(),b.getMaxX()+r-x,z+r-b.getMinZ(),b.getMaxZ()+r-z};
        for(int i=0;i<4;i++){
            double gap=edges[i];
            if(gap<=0 || gap>Brush.FLEX)continue;
            for(double space:new double[]{.16,.05,.012}){
                double step=(gap+space)*(i%2==0?-1:1);
                var wish=from.clone().add(i<2?step:0,0,i<2?0:step);
                var next=Traversal.across(c,from,wish);
                if(next!=null && Math.abs(next.getY()-from.getY())<EPS &&
                        !c.wolf.collidesAt(next) && !Landing.touchesSculk(next))return next;
            }
        }
        return null;
    }
    private static Location descend(Companion c,Location from,Location goal,BoundingBox top,double r){
        double angle=Math.atan2(goal.getZ()-from.getZ(),goal.getX()-from.getX());
        for(double turn:new double[]{0,.42,-.42,.84,-.84,1.26,-1.26,1.57,-1.57,2.36,-2.36,Math.PI}){
            double dx=Math.cos(angle+turn),dz=Math.sin(angle+turn);
            for(double len:new double[]{1.04,.68}){
                Location exit=down(c,from,top,r,dx*len,dz*len);
                if(exit!=null)return exit;
            }
        }
        return null;
    }
    private static Location down(Companion c,Location from,BoundingBox top,double r,double dx,double dz){
        var world=from.getWorld();
        var w=c.wolf;
        int steps=(int)Math.ceil(Math.hypot(dx,dz)/.09);
        Location last=from,high=from;
        boolean off=false;
        for(int i=1;i<=steps;i++){
            Location head=from.clone().add(dx*i/steps,0,dz*i/steps);
            if(!Traversal.loaded(head) || !world.getWorldBorder().isInside(head) ||
                    !Bypass.within(c,head) || w.collidesAt(head) ||
                    Traversal.clips(high,head,r+EPS,w.getHeight()))return null;
            high=head;
            boolean over=Brush.hit(head.getX(),head.getZ(),0,0,r,top);
            if(over && off)return null;
            var foot=head.clone().subtract(0,1,0);
            var floor=foot.getBlock().getRelative(BlockFace.DOWN);
            if(Landing.danger(floor.getType()) || ShoreApproach.waterBlock(floor) ||
                    !floor.getBlockData().isFaceSturdy(BlockFace.UP,BlockSupport.FULL))return null;
            Location a=head;
            if(!over){
                off=true;
                // Look up from the lower floor, so a low point has to have
                // a genuine dry foundation. No normal landing rule changes.
                a=Traversal.surface(c,foot,LowStep.RISE,0,true,true);
                if(a==null || a.getY()>last.getY()+EPS || from.getY()-a.getY()>1+EPS ||
                        Traversal.clips(last,a,r+EPS,w.getHeight()))return null;
            }
            if(!c.motion.safePath(last,a) || Landing.touchesSculk(a))return null;
            last=a;
        }
        return off && Bypass.within(c,last) && Footing.clear(from,last) &&
                c.motion.safeCombatPath(from,last)?last:null;
    }
}
