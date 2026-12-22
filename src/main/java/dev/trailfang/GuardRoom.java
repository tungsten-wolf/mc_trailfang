package dev.trailfang;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.Door;
import org.bukkit.block.data.type.Gate;

/** Local, bounded room test for seated guards. No coordinates, regions,
 * world names or block palettes are special. Never load a missing chunk. */
final class GuardRoom {
    private static final int R=16,N=R*2+1,START=R*N+R,LIMIT=256;
    private static final int[] SIDE={1,-1,N,-N};
    private final byte[] cells=new byte[N*N];
    private final short[] pending=new short[LIMIT];
    private final World world;
    private final int ox,oz,floor;
    private final boolean enclosed;

    GuardRoom(Location seat){
        world=seat.getWorld();ox=seat.getBlockX();oz=seat.getBlockZ();floor=seat.getBlockY();
        enclosed=covered(ox,oz) && fill();
    }
    private boolean loaded(int x,int z){return world.isChunkLoaded(x>>4,z>>4);}
    private boolean covered(int x,int z){
        if(!loaded(x,z) || floor<=world.getMinHeight())return false;
        for(int y=floor+2;y<=floor+12 && y<world.getMaxHeight();y++){
            var c=CollisionPlane.sample(world,x,y,z);
            if(c.air || c.passable || c.block.getBlockData() instanceof org.bukkit.block.data.type.Leaves)continue;
            for(var box:c.boxes)
                if(box.getWidthX()>.90 && box.getWidthZ()>.90)return true;
        }
        return false;
    }
    // The doorway is the threshold even with both leaves open. A carpet,
    // torch, thin decorative part or ordinary step cannot close a room.
    private boolean wall(int x,int z){
        var feet=CollisionPlane.sample(world,x,floor,z);
        if(!feet.air){
            var data=feet.block.getBlockData();
            if(data instanceof Door || data instanceof Gate)return true;
            if(!feet.passable)for(var box:feet.boxes)
                if(box.getMaxY()>.60 && (box.getWidthX()>.90 || box.getWidthZ()>.90))return true;
        }
        Block below=world.getBlockAt(x,floor-1,z);
        return below.getType().isSolid() && below.getBoundingBox().getMaxY()>floor+.45;
    }
    private boolean fill(){
        if(wall(ox,oz))return false;
        int head=0,end=1;pending[0]=START;cells[START]=1;
        while(head<end){
            int i=pending[head++];
            for(int step:SIDE){
                int k=i+step;
                if(cells[k]!=0)continue;
                int dx=k%N-R,dz=k/N-R,x=ox+dx,z=oz+dz;
                if(!loaded(x,z))return false;
                if(wall(x,z)){cells[k]=2;continue;}
                if(Math.abs(dx)>=R || Math.abs(dz)>=R || end==LIMIT)return false;
                cells[k]=1;pending[end++]=(short)k;
            }
        }
        return end>=9;
    }
    private int cell(Location p){
        if(p.getWorld()!=world)return 0;
        int x=p.getBlockX()-ox,z=p.getBlockZ()-oz;
        return Math.abs(x)>R || Math.abs(z)>R?0:cells[START+x+z*N];
    }
    boolean intact(){return enclosed;}
    boolean seat(Location p){return enclosed && p.getBlockY()==floor && cell(p)==1;}
    boolean structure(Block block){
        if(!enclosed || block.getWorld()!=world || !loaded(block.getX(),block.getZ()))return false;
        int h=block.getY()-floor;
        if(h< -1 || h>12 || cell(block.getLocation())==0 || block.getType().isAir())return false;
        if(h<=4)return true;
        // Tall pitched roofs can be well above the walkable storey.
        return !block.isPassable() && !(block.getBlockData() instanceof org.bukkit.block.data.type.Leaves)
                && covered(block.getX(),block.getZ());
    }
    boolean inside(Location p){
        double h=p.getY()-floor;
        return enclosed && h>=-.16 && h<=1.40 && cell(p)==1 && covered(p.getBlockX(),p.getBlockZ());
    }
    // The centre of primed TNT stops about half a block before a wall.
    // Only accept contact with the protected face in the incoming direction.
    boolean contact(Location p,Location origin){
        if(!enclosed || p.getWorld()!=world)return false;
        if(origin==null)return againstWall(p);
        double x=p.getX()-origin.getX(),z=p.getZ()-origin.getZ();
        return LaunchedTnt.incoming(x,z) && property(p.clone().add(Math.copySign(.51,x),0,0)) ||
                LaunchedTnt.incoming(z,x) && property(p.clone().add(0,0,Math.copySign(.51,z)));
    }
    boolean againstWall(Location p){
        if(!enclosed || p.getWorld()!=world || p.getBlockY()<floor-1 || p.getBlockY()>floor+4)return false;
        for(int i=0;i<4;i++){
            var side=p.clone().add(i==0?1:i==1?-1:0,0,i==2?1:i==3?-1:0);
            if(cell(side)==2)return true;
        }
        return false;
    }
    boolean property(Location p){
        int h=p.getBlockY()-floor;
        return enclosed && h>=-1 && h<=4 && cell(p)!=0;
    }
}
