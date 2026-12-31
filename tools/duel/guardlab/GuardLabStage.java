package lab;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.*;
import org.bukkit.block.data.type.Ladder;
import org.bukkit.util.BoundingBox;

/** Ground for one scene: grass over stone, and whatever the scene puts there. Everything is put back at
 * every start. Like the nature arena it only takes a site that was empty when it was first used. */
final class GuardLabStage implements GuardLabSite {
    static final int R=30,RIM=R+1;
    private static final int W=2*RIM+1,H=40,AREA=W*W;
    private final World world;
    private final int cx,base,feet,glass;
    private final boolean open;
    private final BlockData[] plan=new BlockData[AREA*H];
    private final BlockData air=Material.AIR.createBlockData();

    /** Behind glass in the air, or open on the flat ground of the practice world. */
    GuardLabStage(World world,Path folder,int cx,boolean open) throws IOException {
        this.world=world;
        this.cx=cx;
        this.open=open;
        base=open?world.getMinHeight():51;
        feet=open?base+4:64;
        glass=open?feet-1:79;
        clear();
        var marker=folder.resolve(open?"village.txt":"stage.txt");
        String mark=world.getUID()+" "+cx;
        if(Files.exists(marker) && Files.readString(marker).equals(mark))return;
        for(int x=-RIM;x<=RIM;x++)for(int z=-RIM;z<=RIM;z++)for(int y=open?feet:base;y<base+H;y++)
            if(!world.getBlockAt(cx+x,y,z).getType().isAir())throw new IOException("The site at "+(cx+x)+" "+y+" "+z+" is occupied");
        Files.writeString(marker,mark);
    }
    public int x(){return cx;}
    public int z(){return 0;}
    public int base(){return base;}
    public int rim(){return RIM;}
    public int glass(){return glass;}
    private static int column(int x,int z){return (z+RIM)*W+x+RIM;}
    private int index(int x,int y,int z){return (feet+y-base)*AREA+column(x,z);}
    void clear(){
        var bedrock=Material.BEDROCK.createBlockData();
        var under=(open?Material.DIRT:Material.STONE).createBlockData();
        var grass=Material.GRASS_BLOCK.createBlockData();
        var pane=Material.GLASS.createBlockData();
        for(int x=-RIM;x<=RIM;x++)for(int z=-RIM;z<=RIM;z++)for(int y=base;y<base+H;y++){
            boolean edge=!open && Math.max(Math.abs(x),Math.abs(z))==RIM;
            plan[(y-base)*AREA+column(x,z)]=edge?y<=glass?pane:air:y==base?bedrock:y<feet-1?under:y==feet-1?grass:air;
        }
    }
    /** Heights are from the feet of somebody on the grass: -1 is the grass itself. */
    void put(int x,int y,int z,BlockData data){plan[index(x,y,z)]=data;}
    void put(int x,int y,int z,Material m){put(x,y,z,m.createBlockData());}
    void fill(int x1,int x2,int y1,int y2,int z1,int z2,Material m){
        var data=m.createBlockData();
        for(int x=x1;x<=x2;x++)for(int z=z1;z<=z2;z++)for(int y=y1;y<=y2;y++)put(x,y,z,data);
    }
    void walls(int x1,int x2,int z1,int z2,int high,Material m){
        for(int x=x1;x<=x2;x++)for(int z=z1;z<=z2;z++)if(x==x1 || x==x2 || z==z1 || z==z2)fill(x,x,0,high-1,z,z,m);
    }
    void ladder(int x,int z,int high,BlockFace out){
        var data=(Ladder)Material.LADDER.createBlockData();
        data.setFacing(out);
        for(int y=0;y<high;y++)put(x,y,z,data);
    }
    void vines(int x,int z,int high,BlockFace on){
        var data=(MultipleFacing)Material.VINE.createBlockData();
        data.setFace(on,true);
        for(int y=0;y<high;y++)put(x,y,z,data);
    }
    int build(){
        int changed=0;
        for(int i=0;i<plan.length;i++){
            var b=world.getBlockAt(cx+i%AREA%W-RIM,base+i/AREA,i%AREA/W-RIM);
            var data=plan[i];
            if(b.getType()==data.getMaterial() && (data.getMaterial().isOccluding() || b.getBlockData().equals(data)))continue;
            b.setBlockData(data,false);
            changed++;
        }
        return changed;
    }
    BoundingBox bounds(){return new BoundingBox(cx-RIM,base,-RIM,cx+RIM+1,base+H,RIM+1);}
    public int ground(int x,int z){
        for(int y=H-1;y>0;y--)if(plan[y*AREA+column(x,z)].getMaterial().isSolid())return base+y;
        return base;
    }
    public boolean dry(int x,int z){
        int y=ground(x,z)+1-base;
        return y>=H || plan[y*AREA+column(x,z)].getMaterial().isAir();
    }
    public Location stand(int x,int z){return at(x,ground(x,z)+1-feet,z);}
    Location at(double x,double y,double z){return new Location(world,cx+x+.5,feet+y,z+.5,-90,0);}
}
