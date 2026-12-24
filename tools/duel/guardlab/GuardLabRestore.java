package lab;

import java.io.*;
import java.nio.file.*;
import java.util.zip.*;
import org.bukkit.*;
import org.bukkit.block.*;
import org.bukkit.util.BlockVector;

/** The original block palette for exactly the surveyed cottage, including air.
 * Verify the new survey against the existing reference. Keep a standalone
 * native backup of the house and its contents on every new trial. */
final class GuardLabRestore {
    private static final int X=19,Y=63,Z=4,DX=18,DY=15,DZ=16;
    private static final String FORMAT="GuardLab 808182 house 19 63 4 18 15 16 v1";
    private static final int SIZE=DX*DY*DZ;
    private final World world;
    private final Path original,archives;
    private GuardLabGround ground;

    GuardLabRestore(World world,Path folder){
        this.world=world;
        original=folder.resolve("wild-original.dat.gz");
        archives=folder.resolve("house-backups");
    }
    private Block block(int i){
        return world.getBlockAt(X+i%DX,Y+i/(DX*DZ),Z+i/DX%DZ);
    }
    private void check()throws IOException{
        if(world.getSeed()!=GuardLabHouse.SEED || !world.getKey().toString().equals("guardlab:wild"))
            throw new IOException("Wrong cottage world");
        for(int x=X>>4;x<=(X+DX-1)>>4;x++)for(int z=Z>>4;z<=(Z+DZ-1)>>4;z++)
            if(!world.isChunkLoaded(x,z))throw new IOException("Cottage site unavailable");
    }
    // Only on the very first construction, after GuardLabHouse.checkSite.
    void capture()throws IOException{
        check();
        try(var data=new DataOutputStream(new GZIPOutputStream(Files.newOutputStream(original,StandardOpenOption.CREATE_NEW)))){
            data.writeUTF(FORMAT);
            for(int i=0;i<SIZE;i++)data.writeUTF(block(i).getBlockData().getAsString());
        }
    }
    static boolean contains(Block b){
        return b.getX()>=X && b.getX()<X+DX && b.getY()>=Y && b.getY()<Y+DY && b.getZ()>=Z && b.getZ()<Z+DZ;
    }
    private void read()throws IOException{
        if(ground!=null)return;
        var survey=new GuardLabGround(world,archives.getParent());
        try(var data=new DataInputStream(new GZIPInputStream(Files.newInputStream(original)))){
            if(!FORMAT.equals(data.readUTF()))throw new IOException("Wrong cottage reference");
            for(int i=0;i<SIZE;i++){
                if(!survey.reference(block(i)).getAsString().equals(data.readUTF()))
                    throw new IOException("Survey differs from original cottage at "+block(i).getLocation());
            }
            if(data.read()!=-1)throw new IOException("Trailing cottage data");
        }
        ground=survey;
    }
    static void archive(World world,Path file,int x,int y,int z,int dx,int dy,int dz)throws IOException{
        var manager=Bukkit.getStructureManager();
        var archive=manager.createStructure();
        var size=new BlockVector(dx,dy,dz);
        archive.fill(new Location(world,x,y,z),size,false);
        if(!archive.getSize().equals(size) || archive.getPaletteCount()!=1)
            throw new IOException("Invalid structure archive");
        try(var stream=Files.newOutputStream(file)){manager.saveStructure(stream,archive);}
        try(var stream=Files.newInputStream(file)){
            var saved=manager.loadStructure(stream);
            if(!saved.getSize().equals(size) || saved.getPaletteCount()!=1 ||
                    saved.getPalettes().getFirst().getBlocks().size()!=dx*dy*dz)
                throw new IOException("Incomplete structure archive");
        }
    }
    Path rebuild()throws IOException{
        check();
        read();
        Files.createDirectories(archives);
        Path temp=Files.createTempFile(archives,"house-"+System.currentTimeMillis()+"-",".part");
        archive(world,temp,X,Y,Z,DX,DY,DZ);
        Path backup=temp.resolveSibling(temp.getFileName().toString().replace(".part",".nbt"));
        Files.move(temp,backup);
        ground.rebuild(backup);
        return backup;
    }
}
