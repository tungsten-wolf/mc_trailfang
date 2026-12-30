package probe;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.GZIPInputStream;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;

/** 25 x 25 Nether fragments. The standard 16 layers can be extended down
 * to the bottom of the survey (world Y=18) for the depth comparison. */
record DeltaCut(int ownerX,int ownerZ,int side,String voxels) {
    private static final DeltaCut[] ALL=new DeltaCut[24];
    private static BlockData[] palette;

    static DeltaCut get(FieldProbe app,int run) {
        if(palette==null) {
            try(var reader=new BufferedReader(new InputStreamReader(
                    new GZIPInputStream(app.getResource("deltas.csv.gz")),StandardCharsets.US_ASCII))) {
                palette=Arrays.stream(reader.readLine().split(";"))
                    .map(Bukkit::createBlockData).toArray(BlockData[]::new);
                for(int i=0;i<ALL.length;i++) {
                    var cells=reader.readLine().split(",");
                    int depth = "full".equals(System.getProperty("body.depth")) ? Integer.parseInt(cells[3])-17 : 8;
                    if(Integer.parseInt(cells[0])!=i || depth<8 || depth>60 || cells[12].length()!=625*(depth+8))
                        throw new IllegalArgumentException("Damaged sample "+i);
                    if(System.getProperty("body.depth")!=null)
                        app.getLogger().info("BODY_DEPTH "+i+" "+FieldProbe.Y+" "+depth);
                    ALL[i]=new DeltaCut(Integer.parseInt(cells[7]),Integer.parseInt(cells[8]),
                                         Integer.parseInt(cells[11]),cells[12]);
                }
            } catch(IOException e){throw new UncheckedIOException(e);}
        }
        return ALL[Math.floorMod(run,ALL.length)];
    }

    private int bottom() {return 7-voxels.length()/625;}

    void place(BodyLane lane) {
        int index=0;
        int base=bottom();
        for(int h=base;h<=7;h++)for(int z=-13;z<=13;z++)for(int x=-13;x<=13;x++){
            if(h==base || Math.abs(x)==13 || Math.abs(z)==13) {
                lane.block(6+x,h,z,Material.BLACKSTONE);
                continue;
            }
            BlockData data=palette[voxels.charAt(index++)-'A'];
            if(!data.getMaterial().isAir())
                lane.world.getBlockAt(6+x,FieldProbe.Y+h,lane.z+z).setBlockData(data,false);
        }
    }

    void clear(BodyLane lane) {
        for(int y=bottom();y<=7;y++)lane.fill(-7,19,y,-13,13,Material.AIR);
    }
}
