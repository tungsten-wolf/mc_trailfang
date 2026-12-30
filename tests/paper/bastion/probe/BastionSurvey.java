package probe;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPOutputStream;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.generator.structure.Structure;
import org.bukkit.plugin.java.JavaPlugin;

/** Locate generated structures by their assembled pieces. Never read a player's world. */
public final class BastionSurvey extends JavaPlugin {
    private static final Set<String> KINDS = Set.of("bridge", "hoglin_stable", "treasure", "units");
    private final int copies = Integer.getInteger("lab.copies", 2);
    private final Map<String,Integer> taken = new HashMap<>();
    private final ArrayDeque<Part> pending = new ArrayDeque<>();
    private World world;
    private int cursor;
    private BufferedWriter sites, pieces, surfaces;
    private record Part(String key, int x, int z, BoundingBox box) {}

    @Override public void onEnable() {
        for (World w : Bukkit.getWorlds()) {
            w.setGameRule(org.bukkit.GameRules.SPAWN_MOBS, false);
            if (w.getEnvironment() == World.Environment.NETHER) world = w;
        }
        if (world == null || !world.canGenerateStructures()) throw new IllegalStateException("Need Nether structures");
        Bukkit.getScheduler().runTaskTimer(this,this::step,30,1);
    }

    private void step() {
        try {
            if (sites == null) {
                Bukkit.getServerTickManager().setTickRate(65);
                sites=Files.newBufferedWriter(Path.of("lab-sites.csv"));
                pieces=Files.newBufferedWriter(Path.of("lab-pieces.csv"));
                surfaces = new BufferedWriter(new OutputStreamWriter(new GZIPOutputStream(
                        Files.newOutputStream(Path.of("lab-surfaces.csv.gz"))),StandardCharsets.US_ASCII));
                sites.write("site,seed,cx,cz,minX,minY,minZ,maxX,maxY,maxZ,pieces\n");
                pieces.write("site,id,kind,minX,minY,minZ,maxX,maxY,maxZ\n");
                surfaces.write("site,x,y,z,floor,space\n");
            }
            if (!pending.isEmpty()) {
                inspect(pending.removeFirst());
                return;
            }
            if (taken.values().stream().mapToInt(i->i).sum()==4*copies) {
                sites.close();
                pieces.close();
                surfaces.close();
                getLogger().info("BASTION_OK " + taken);
                done();
                return;
            }
            if (cursor > 96) throw new IllegalStateException("Missing variants " + taken);
            int ix=cursor%10, iz=cursor/10;
            int x = 640 + (ix%2==0?1:-1)*((ix+1)/2)*1792;
            int z = 640 + (iz%2==0?1:-1)*((iz+1)/2)*1792;
            cursor++;
            var found = world.locateNearestStructure(new Location(world,x,60,z),Structure.BASTION_REMNANT,36,false);
            if (found == null) return;
            int cx=found.getLocation().getBlockX()>>4, cz=found.getLocation().getBlockZ()>>4;
            var handle=((CraftWorld)world).getHandle();
            var chunk=handle.getChunk(cx,cz,ChunkStatus.STRUCTURE_STARTS,true);
            for (var start : chunk.getAllStarts().values()) {
                if (start.getPieces().isEmpty() || !(start.getPieces().getFirst() instanceof PoolElementStructurePiece first)) continue;
                String name = id(first);
                getLogger().info("BASTION_FIND " + cursor + " " + cx + " " + cz + " " + name);
                String kind = name.split("/")[0];
                if (!KINDS.contains(kind) || taken.getOrDefault(kind,0)>=copies) continue;
                int number=taken.merge(kind,1,Integer::sum);
                submit(kind+number,cx,cz,start);
                return;
            }
        } catch (Throwable e) {
            getLogger().log(java.util.logging.Level.SEVERE,"BASTION_FAIL",e);
            done();
        }
    }

    private void done() {
        Bukkit.getScheduler().cancelTasks(this);
        Bukkit.shutdown();
    }

    private String id(PoolElementStructurePiece part) {
        String s=part.getElement().toString();
        int at=s.indexOf("bastion/");
        return at<0?"other":s.substring(at+8).split("[^a-z0-9_/]")[0];
    }

    private String box(BoundingBox b) {
        return b.minX()+","+b.minY()+","+b.minZ()+","+b.maxX()+","+b.maxY()+","+b.maxZ();
    }

    private void submit(String key, int cx, int cz, StructureStart start) throws IOException {
        var b=start.getBoundingBox();
        getLogger().info("BASTION_FOUND " + key + " " + box(b) + " " + start.getPieces().size());
        sites.write(key+","+world.getSeed()+","+cx+","+cz+","+box(b)+","+start.getPieces().size()+"\n");
        int i=0;
        for (var p : start.getPieces()) {
            String name = p instanceof PoolElementStructurePiece part ? id(part) : "other";
            pieces.write(key+","+(i++)+","+name+","+box(p.getBoundingBox())+"\n");
        }
        sites.flush();
        pieces.flush();
        for (int x=b.minX()-3>>4; x<=(b.maxX()+3>>4); x++)
            for (int z=b.minZ()-3>>4; z<=(b.maxZ()+3>>4); z++)
                pending.add(new Part(key,x,z,b));
    }

    // Write only candidate standing surfaces, overhead clearance and hazard
    // locations. The fights run inside the actual generated Nether checkpoint.
    private void inspect(Part section) throws IOException {
        var snap=world.getChunkAt(section.x(),section.z()).getChunkSnapshot(false,false,false);
        var b=section.box();
        for (int i=0;i<16;i++) for (int k=0;k<16;k++) {
            int x=section.x()*16+i,z=section.z()*16+k;
            if (x<b.minX()-3 || x>b.maxX()+3 || z<b.minZ()-3 || z>b.maxZ()+3) continue;
            for (int y=Math.max(2,b.minY()-7); y<=Math.min(118,b.maxY()+2); y++) {
                Material surface=snap.getBlockType(i,y-1,k);
                String name=surface.name();
                boolean lava=surface==Material.LAVA;
                if (!surface.isSolid() && !lava) continue;
                int height=0;
                while (height<4 && snap.getBlockType(i,y+height,k).isAir()) height++;
                if (height==0) continue;
                surfaces.write(section.key()+","+x+","+y+","+z+","+name+","+height+"\n");
            }
        }
    }
}
