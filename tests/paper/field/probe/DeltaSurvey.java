package probe;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.GZIPOutputStream;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Biome;

/** Read unmodified chunks in the disposable Nether below the bedrock roof.
 * Collect one snapshot per tick without placing any test blocks in the crop. */
final class DeltaSurvey extends FieldProbe.Lane {
    private static final int SIDE=10, BOTTOM=18, TOP=105;
    private final Map<String,Integer> palette=new LinkedHashMap<>();
    private DataOutputStream samples;
    private int cx, cz;

    DeltaSurvey(FieldProbe app,String kind,int i){super(app,kind,i);}

    @Override void build() {
        if(index!=0 || world.getEnvironment()!=World.Environment.NETHER)
            throw new IllegalArgumentException("One lane in the Nether required");
        // Dummy actors for the field harness are above the roof.
        deck(-4,8,4);
        var result=world.locateNearestBiome(new Location(world,384,55,384),2048,16,8,Biome.BASALT_DELTAS);
        if(result==null)throw new IllegalStateException("No basalt deltas near crop");
        cx=(result.getLocation().getBlockX()>>4)-SIDE/2;
        cz=(result.getLocation().getBlockZ()>>4)-SIDE/2;
        try {
            samples=new DataOutputStream(new GZIPOutputStream(Files.newOutputStream(Path.of("survey.gz"))));
            samples.writeLong(world.getSeed());
            for(int x:new int[]{cx,cz,SIDE,BOTTOM,TOP})samples.writeInt(x);
        } catch(IOException e){throw new UncheckedIOException(e);}
    }

    @Override int length(){return SIDE*SIDE;}

    @Override void play(int t) {
        int a=cx+(t-1)%SIDE, b=cz+(t-1)/SIDE;
        var snap=world.getChunkAt(a,b).getChunkSnapshot(false,true,false);
        try {
            for(int y=BOTTOM;y<=TOP;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++) {
                String block=snap.getBlockData(x,y,z).getAsString();
                int code=palette.computeIfAbsent(block,k->palette.size());
                if(code>=32768)throw new IllegalArgumentException("Palette overflow");
                samples.writeShort(code | (snap.getBiome(x,y,z)==Biome.BASALT_DELTAS ? 32768 : 0));
            }
            if(t==length()){
                samples.writeUTF(String.join("\n",palette.keySet()));
                samples.close();
            }
        } catch(IOException e){throw new UncheckedIOException(e);}
    }
}
