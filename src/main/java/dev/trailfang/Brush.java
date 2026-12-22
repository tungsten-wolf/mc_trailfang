package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Speleothem;
import org.bukkit.util.BoundingBox;

/** Extra walking clearance at a stem, never at a wall, pad or landing. */
final class Brush {
    private Brush(){}
    static final int WEST=1,EAST=2,NORTH=4,SOUTH=8;
    static final double FLEX=1./16, PLAN=3./64;
    private static final double EPS=.00001;
    static double trim(int sides,int side){return (sides&side)==0?0:FLEX;}
    static boolean soft(Block b,BoundingBox box){
        Material type=b.getType();
        if(type==Material.POINTED_DRIPSTONE){
            return b.getBlockData() instanceof Speleothem point && !point.isWaterlogged() &&
                    point.getVerticalDirection()==BlockFace.UP &&
                    point.getThickness()==Speleothem.Thickness.FRUSTUM &&
                    box.getWidthX()<=.50001 && box.getWidthZ()<=.50001;
        }
        return (type==Material.BAMBOO || type==Material.END_ROD || type.name().endsWith("_CHAIN")) &&
                box.getWidthX()<=.25001 && box.getWidthZ()<=.25001 &&
                box.getHeight()>.6 && !ShoreApproach.waterBlock(b) && !Landing.danger(type);
    }

    // Pick just the flank parallel to local travel. Retain the full leading
    // face. The centre segment must stay on this same side of the stalk.
    static int side(double x,double z,double dx,double dz,double r,BoundingBox b){
        // Only the portion level with the stalk needs clearance.
        // The wolf may still be lining up before its shoulder gets there.
        if(Math.abs(dz)>=Math.abs(dx) && Math.abs(dz)>EPS){
            double a=(b.getMinZ()-r-z)/dz,d=(b.getMaxZ()+r-z)/dz;
            double lo=Math.max(0,Math.min(a,d)),hi=Math.min(1,Math.max(a,d));
            if(lo>hi)return 0;
            if(x+Math.min(dx*lo,dx*hi)>=b.getMaxX()+r-FLEX-EPS)return WEST;
            if(x+Math.max(dx*lo,dx*hi)<=b.getMinX()-r+FLEX+EPS)return EAST;
        }
        if(Math.abs(dx)>=Math.abs(dz) && Math.abs(dx)>EPS){
            double a=(b.getMinX()-r-x)/dx,d=(b.getMaxX()+r-x)/dx;
            double lo=Math.max(0,Math.min(a,d)),hi=Math.min(1,Math.max(a,d));
            if(lo>hi)return 0;
            if(z+Math.min(dz*lo,dz*hi)>=b.getMaxZ()+r-FLEX-EPS)return NORTH;
            if(z+Math.max(dz*lo,dz*hi)<=b.getMinZ()-r+FLEX+EPS)return SOUTH;
        }
        return 0;
    }
    static boolean hit(double x,double z,double dx,double dz,double r,BoundingBox b){
        return Traversal.crosses(x,z,dx,dz,b.getMinX()-r,b.getMinZ()-r,
                b.getMaxX()+r,b.getMaxZ()+r);
    }
    // Vanilla ignores an obstacle if the *starting* box is already inside it.
    // Retain the same contact while turning so inertia cannot push farther in.
    // Re-read the block before doing so, including removal or replacement.
    static int contact(Companion c,int sides){
        if(sides==0)return 0;
        var w=c.wolf;
        Location at=w.getLocation();
        if(!Traversal.loaded(at) || w.getWidth()<.45 || w.getWidth()>1 || !w.collidesAt(at))return 0;
        double x=at.getX(),z=at.getZ(),r=w.getWidth()*.5-EPS;
        int mask=0;
        for(int i=Location.locToBlock(x-r);i<=Location.locToBlock(x+r);i++)
            for(int k=Location.locToBlock(z-r);k<=Location.locToBlock(z+r);k++){
                if(!at.getWorld().isChunkLoaded(i>>4,k>>4))return 0;
                for(int j=at.getBlockY();j<=Location.locToBlock(at.getY()+w.getHeight()-EPS);j++){
                    var cell=CollisionPlane.sample(at.getWorld(),i,j,k);
                    if(cell.air)continue;
                    Block b=cell.block;
                    for(var shape:cell.boxes){
                        if(j+shape.getMaxY()<=at.getY()+EPS || j+shape.getMinY()>=at.getY()+w.getHeight()-EPS ||
                                !hit(x-i,z-k,0,0,r,shape) || !soft(b,shape))continue;
                        if(x-i>=shape.getMaxX()+r-FLEX-EPS)mask|=WEST;
                        if(x-i<=shape.getMinX()-r+FLEX+EPS)mask|=EAST;
                        if(z-k>=shape.getMaxZ()+r-FLEX-EPS)mask|=NORTH;
                        if(z-k<=shape.getMinZ()-r+FLEX+EPS)mask|=SOUTH;
                    }
                }
            }
        return mask&sides;
    }

    // If a new block closed the far end, leave a narrow contact along
    // the stem. Require a fully clear stopping place on the same floor.
    static Location clearEnd(Companion c,Location at,Location target,int sides){
        boolean northSouth=(sides&(WEST|EAST))!=0;
        double diff=northSouth?target.getZ()-at.getZ():target.getX()-at.getX();
        for(double sign:new double[]{Math.copySign(1,diff),-Math.copySign(1,diff)}){
            for(double d:new double[]{.92,.54,.28}){
                var pad=at.clone().add(northSouth?0:sign*d,0,northSouth?sign*d:0);
                if(!Traversal.loaded(pad) || c.wolf.collidesAt(pad) || lane(c,at,pad)<0)continue;
                return pad;
            }
        }
        return null;
    }

    // A short waypoint can stop just before the trailing paw clears the
    // stem. Do not enter a gap closed by a solid face immediately beyond it.
    private static boolean openEnd(Companion c,Location end,BoundingBox box,int i,int k,
                                    double dx,double dz,double r,int flank){
        Location out=end.clone();
        if((flank&(WEST|EAST))!=0){
            double z=k+(dz>0?box.getMaxZ()+r:box.getMinZ()-r);
            if((end.getZ()-z)*dz>=0)return true;
            out.setZ(z+Math.copySign(.01,dz));
        }else{
            double x=i+(dx>0?box.getMaxX()+r:box.getMinX()-r);
            if((end.getX()-x)*dx>=0)return true;
            out.setX(x+Math.copySign(.01,dx));
        }
        return Traversal.loaded(out) && Bypass.within(c,out) && !Landing.touchesSculk(out) &&
                (Traversal.surface(c,out,.01,.01)!=null || lane(c,end,out,false)>=0);
    }

    // Return the faces needed for the next movement only. -1 means no
    // supported lane. A future section can need clearance before we reach it.
    static int lane(Companion c,Location from,Location end){
        return lane(c,from,end,true);
    }
    // One extra sweep for the far edge. A second offset stalk may
    // extend a little beyond the first. Never recurse beyond this pass.
    private static int lane(Companion c,Location from,Location end,boolean checkEnd){
        var w=c.wolf;
        if(!w.isOnGround() || !Coat.available(w) || w.getWidth()<.45 || w.getWidth()>1 ||
                !Traversal.loaded(from) || !Traversal.loaded(end) || from.getWorld()!=end.getWorld() ||
                Math.abs(from.getY()-end.getY())>EPS ||
                Math.abs(from.getY()-Math.rint(from.getY()))>EPS ||
                !Bypass.within(c,end) || !Footing.clear(from,end) || !c.motion.safeCombatPath(from,end))return -1;
        double x=from.getX(),z=from.getZ(),dx=end.getX()-x,dz=end.getZ()-z;
        double length=Math.hypot(dx,dz),r=w.getWidth()*.5-EPS,h=w.getHeight();
        if(length>3.1 || length<EPS || h<=0 || h>1.5)return -1;
        var world=from.getWorld();
        int y=(int)Math.rint(from.getY());
        double next=Math.min(1,.62/length);
        int sides=0;
        boolean brush=false;
        for(int i=Location.locToBlock(Math.min(x,x+dx)-r);i<=Location.locToBlock(Math.max(x,x+dx)+r);i++)
            for(int k=Location.locToBlock(Math.min(z,z+dz)-r);k<=Location.locToBlock(Math.max(z,z+dz)+r);k++){
                if(!Traversal.crosses(x,z,dx,dz,i-r,k-r,i+1+r,k+1+r))continue;
                if(!world.isChunkLoaded(i>>4,k>>4))return -1;
                var below=CollisionPlane.sample(world,i,y-1,k);
                if(below.danger || !below.footing())return -1;
                for(int j=y-1;j<=y+1;j++){
                    var cell=j==y-1?below:CollisionPlane.sample(world,i,j,k);
                    Block b=cell.block;
                    Material m=cell.type;
                    if(cell.air)continue;
                    if(cell.liquid || j>=y && cell.waterBlock() ||
                            m!=Material.POINTED_DRIPSTONE && cell.danger)return -1;
                    for(var shape:cell.boxes){
                        if(j+shape.getMinY()>=y+h-EPS || j+shape.getMaxY()<=y+EPS)continue;
                        if(!hit(x-i,z-k,dx,dz,r,shape))continue;
                        if(!soft(b,shape) || hit(x-i,z-k,dx,dz,r-FLEX,shape))return -1;
                        brush=true;
                        if(!hit(x-i,z-k,dx*next,dz*next,r,shape))continue;
                        int flank=side(x-i,z-k,dx*next,dz*next,r,shape);
                        if(flank==0 || checkEnd && !hit(x-i,z-k,0,0,r,shape) &&
                                !openEnd(c,end,shape,i,k,dx,dz,r,flank))return -1;
                        sides|=flank;
                    }
                }
            }
        if(!brush)return -1;
        int count=Math.max(1,(int)Math.ceil(length/.15));
        Location last=from;
        for(int n=0;n<=count;n++){
            Location a=from.clone().add(dx*n/count,0,dz*n/count);
            var body=BoundingBox.of(a,r-FLEX,0,r-FLEX).expand(0,0,0,0,h,0);
            if(!world.getWorldBorder().isInside(a) || w.wouldCollideUsing(body) ||
                    Traversal.hazard(c,a) || Landing.touchesSculk(a) || !c.motion.safePath(last,a))return -1;
            last=a;
        }
        return sides;
    }
}
