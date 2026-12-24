package lab;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;
import org.bukkit.*;
import org.bukkit.block.*;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.util.BoundingBox;

/** Clean survey shipped with the local lab. Never learn the terrain from a
 * player's current world. The only writer runs inside an explicit new trial. */
final class GuardLabGround {
    private static final int X=GuardLabHouse.X-36,Z=GuardLabHouse.Z-36,Y=44,W=73,H=48,AREA=W*W;
    static final int MIN_CX=X>>4,MAX_CX=(X+W-1)>>4,MIN_CZ=Z>>4,MAX_CZ=(Z+W-1)>>4;
    private static final String FORMAT="GuardLab 808182 ground -9 44 -26 73 48 73 v1";
    private static final BoundingBox BOUNDS=new BoundingBox(X,Y,Z,X+W,Y+H,Z+W);
    private final BlockData[] original=new BlockData[AREA*H];
    private final int[] ceiling=new int[AREA];
    private final World world;
    private final Path archives;

    GuardLabGround(World world,Path folder)throws IOException{
        this.world=world;
        archives=folder.resolve("ground-backups");
        var source=getClass().getResourceAsStream("/wild-ground.dat.gz");
        if(source==null)throw new IOException("No clean terrain survey");
        try(source;var in=new DataInputStream(new GZIPInputStream(source))){
            if(!FORMAT.equals(in.readUTF()))throw new IOException("Wrong terrain survey");
            int count=in.readInt();
            if(count<=0 || count>4096)throw new IOException("Invalid terrain palette");
            var blocks=new BlockData[count];
            for(int i=0;i<count;i++)blocks[i]=Bukkit.createBlockData(in.readUTF());
            for(int i=0;i<original.length;i++){
                int id=in.readUnsignedShort();
                if(id>=count)throw new IOException("Unknown terrain block");
                original[i]=blocks[id];
                if(!original[i].getMaterial().isAir())ceiling[i%AREA]=Y+i/AREA;
            }
            if(in.read()!=-1)throw new IOException("Trailing terrain data");
        }
    }
    private static int index(int x,int y,int z){
        return (y-Y)*AREA+(z-Z)*W+(x-X);
    }
    private static int index(Block b){return index(b.getX(),b.getY(),b.getZ());}
    BlockData reference(Block b){return original[index(b)];}

    // This is the enclosed building. The old house archive also includes
    // shrubs, the steps, the porch and part of the path. Those are outdoors.
    private static boolean indoors(Block b){
        int x=b.getX(),z=b.getZ(),y=b.getY();
        return x>=20 && x<=35 && z>=5 && z<=15 && y>=66 && y<76-Math.abs(z-10);
    }
    private record Change(Block block,BlockData data,TileState tile){}
    private static final class Region {
        int x0=X+W,y0=Y+H,z0=Z+W,x1=X,y1=Y,z1=Z;
        void include(Block b){
            x0=Math.min(x0,b.getX());x1=Math.max(x1,b.getX());
            y0=Math.min(y0,b.getY());y1=Math.max(y1,b.getY());
            z0=Math.min(z0,b.getZ());z1=Math.max(z1,b.getZ());
        }
    }
    private static void include(Map<Long,Region> parts,Block b){
        if(!GuardLabRestore.contains(b))
            parts.computeIfAbsent(Chunk.getChunkKey(b.getX()>>4,b.getZ()>>4),key->new Region()).include(b);
    }
    private static boolean inside(Block b){return BOUNDS.contains(b.getX(),b.getY(),b.getZ());}

    // Back up every changed position and every retained outdoor inventory.
    // Compact each affected chunk to its bounding box. A part is at most
    // 16 x 48 x 16 and retains native structure NBT, including tile contents.
    private void save(Map<Long,Region> parts,Path house)throws IOException{
        Files.createDirectories(archives);
        Path dir=Files.createDirectory(archives.resolve(house.getFileName().toString().replace(".nbt","")));
        var rows=new ArrayList<String>();
        rows.add("file,x,y,z,width,height,depth");
        int n=0;
        for(var box:parts.values()){
            String name="part-"+(++n)+".nbt";
            int dx=box.x1-box.x0+1,dy=box.y1-box.y0+1,dz=box.z1-box.z0+1;
            GuardLabRestore.archive(world,dir.resolve(name),box.x0,box.y0,box.z0,dx,dy,dz);
            rows.add(name+","+box.x0+","+box.y0+","+box.z0+","+dx+","+dy+","+dz);
        }
        Path file=dir.resolve("parts.csv");
        Files.write(file,rows,StandardOpenOption.CREATE_NEW);
        if(!Files.readAllLines(file).equals(rows))throw new IOException("Incomplete terrain index");
    }
    void rebuild(Path house)throws IOException{
        long started=System.nanoTime();
        var parts=new LinkedHashMap<Long,Region>();
        var keep=new BitSet(original.length);
        var lids=new BitSet(original.length);
        var tiles=new HashMap<Integer,TileState>();
        for(int cx=MIN_CX;cx<=MAX_CX;cx++)for(int cz=MIN_CZ;cz<=MAX_CZ;cz++){
            if(!world.isChunkLoaded(cx,cz))throw new IOException("Survey chunk unavailable");
            for(var state:world.getChunkAt(cx,cz).getTileEntities(false)){
                if(!(state instanceof TileState tile))continue;
                Block b=state.getBlock();
                if(!inside(b))continue;
                if(indoors(b) || !(state instanceof InventoryHolder || state instanceof EnderChest)){
                    tiles.put(index(b),tile);continue;
                }
                keep.set(index(b));
                include(parts,b);
                Block front=null;
                if(state instanceof Chest || state instanceof EnderChest)front=b.getRelative(BlockFace.UP);
                if(state instanceof ShulkerBox && b.getBlockData() instanceof Directional facing)
                    front=b.getRelative(facing.getFacing());
                if(front!=null && inside(front) && !indoors(front))lids.set(index(front));
            }
        }
        var changes=new ArrayList<Change>();
        var air=Material.AIR.createBlockData();
        for(int z=Z;z<Z+W;z++)for(int x=X;x<X+W;x++){
            int column=index(x,Y,z);
            int top=Math.max(ceiling[column],world.getHighestBlockYAt(x,z,HeightMap.WORLD_SURFACE));
            for(int y=Y,i=column;y<=top && y<Y+H;y++,i+=AREA){
                if(keep.get(i))continue;
                Block b=world.getBlockAt(x,y,z);
                BlockData target=original[i];
                if(lids.get(i) && target.getMaterial().isSolid())target=air;
                TileState tile=tiles.get(i);
                if(tile==null && b.getBlockData().equals(target))continue;
                changes.add(new Change(b,target,tile));
                include(parts,b);
            }
        }
        save(parts,house);
        // No writes or entity removals before both archives have been verified.
        for(var e:world.getNearbyEntities(BOUNDS,t->t instanceof EnderCrystal || t instanceof TNTPrimed)){
            if(BOUNDS.contains(e.getX(),e.getY(),e.getZ()))e.remove();
        }
        for(var edit:changes){
            if(edit.tile==null)continue;
            // Never call Chest.getInventory() on a double chest. The other
            // half may belong to an outdoor store and must retain its items.
            if(edit.tile instanceof Chest chest)chest.getBlockInventory().clear();
            else if(edit.tile instanceof InventoryHolder holder)holder.getInventory().clear();
            edit.block.setType(Material.AIR,false);
        }
        for(var edit:changes)edit.block.setBlockData(edit.data,false);
        Bukkit.getLogger().info("[GuardLab] Wild ground restored blocks="+changes.size()+
                " kept="+keep.cardinality()+" parts="+parts.size()+
                " ms="+(System.nanoTime()-started)/1_000_000+" backup="+house.getFileName());
    }
}
