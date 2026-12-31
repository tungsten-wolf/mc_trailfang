package lab;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;
import org.bukkit.*;
import org.bukkit.block.data.BlockData;

/** The default arena: a piece of the wilderness, cut out with its river bank,
 * wooded hill and meadow and set behind glass in the practice world. It stands
 * far from the flat arena and only on a site that was empty when first built. */
final class GuardLabNature implements GuardLabSite {
    static final int X=320,Z=0,R=30,RIM=R+1,BASE=51,GLASS=79,LID=90;
    private static final int W=2*R+1,H=34,AREA=W*W;
    private static final String FORMAT="GuardLab 808182 nature 99 51 -81 61 34 61 v1";
    private final World world;
    private final Path marker;
    private final BlockData[] original=new BlockData[AREA*H];
    private final int[] ground=new int[AREA];
    private final BlockData air=Material.AIR.createBlockData(),glass=Material.GLASS.createBlockData();

    GuardLabNature(World world,Path folder) throws IOException {
        this.world=world;
        marker=folder.resolve("nature.txt");
        var source=getClass().getResourceAsStream("/nature.dat.gz");
        if(source==null)throw new IOException("No piece of land in this build");
        try(source;var in=new DataInputStream(new GZIPInputStream(source))){
            if(!FORMAT.equals(in.readUTF()))throw new IOException("Wrong piece of land");
            var kinds=new BlockData[in.readInt()];
            for(int i=0;i<kinds.length;i++)kinds[i]=Bukkit.createBlockData(in.readUTF());
            for(int i=0;i<original.length;i++){
                var data=original[i]=kinds[in.readUnsignedShort()];
                Material m=data.getMaterial();
                // Trees are not ground. Nobody should start on one.
                if(m.isSolid() && !Tag.LEAVES.isTagged(m) && !Tag.LOGS.isTagged(m))ground[i%AREA]=BASE+i/AREA;
            }
            if(in.read()!=-1)throw new IOException("Trailing data in the piece of land");
        }
        if(Files.exists(marker) && Files.readString(marker).equals(world.getUID().toString()))return;
        for(int x=X-RIM;x<=X+RIM;x++)for(int z=Z-RIM;z<=Z+RIM;z++)for(int y=BASE;y<=LID;y++)
            if(!world.getBlockAt(x,y,z).getType().isAir())throw new IOException("The site at "+x+" "+y+" "+z+" is occupied");
        Files.writeString(marker,world.getUID().toString());
        build();
    }
    public int x(){return X;}
    public int z(){return Z;}
    public int base(){return BASE;}
    public int rim(){return RIM;}
    public int glass(){return GLASS;}
    private static int column(int x,int z){return (z+R)*W+x+R;}
    /** Height of the natural ground, or of the river bed. Coordinates from the middle. */
    public int ground(int x,int z){return ground[column(x,z)];}
    public boolean dry(int x,int z){
        int y=ground(x,z)+1-BASE;
        return y>=H || original[y*AREA+column(x,z)].getMaterial()!=Material.WATER;
    }
    public Location stand(int x,int z){return new Location(world,X+x+.5,ground(x,z)+1,Z+z+.5,-90,0);}
    static boolean contains(Location at){return Math.abs(at.getBlockX()-X)<=RIM && Math.abs(at.getBlockZ()-Z)<=RIM;}
    /** Puts every block back. The whole volume belongs to the arena, as with the flat one. */
    int build(){
        int changed=0;
        for(int x=-RIM;x<=RIM;x++)for(int z=-RIM;z<=RIM;z++){
            boolean rim=Math.max(Math.abs(x),Math.abs(z))==RIM;
            int top=Math.min(LID,Math.max(rim?GLASS:BASE+H-1,world.getHighestBlockYAt(X+x,Z+z)));
            for(int y=BASE;y<=top;y++){
                var data=rim?y<=GLASS?glass:air:y<BASE+H?original[(y-BASE)*AREA+column(x,z)]:air;
                var b=world.getBlockAt(X+x,y,Z+z);
                if(b.getType()==data.getMaterial() && (data.getMaterial().isOccluding() || b.getBlockData().equals(data)))continue;
                b.setBlockData(data,false);
                changed++;
            }
        }
        return changed;
    }
}
