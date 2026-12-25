package probe;

import io.papermc.paper.math.Position;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.zip.GZIPOutputStream;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.WorldType;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.plugin.java.JavaPlugin;

/** Generates the wilderness of the duel server and cuts the arena's piece of land out of it. */
public final class Cut extends JavaPlugin {
    private static final int X = 99, Y = 51, Z = -81, W = 61, H = 34, SEA = 62;
    private World world;

    @Override public void onEnable() {
        world = WorldCreator.ofKey(new NamespacedKey("guardlab", "wild")).environment(World.Environment.NORMAL).type(WorldType.NORMAL)
                .seed(808182L).generateStructures(true).forcedSpawnPosition(Position.block(23, 67, 28), -162, -9).createWorld();
        // The first batch of the duel server, then west to east. The order can change a tree.
        load(0, 3, -1, 2, () -> column(X - 16 >> 4));
    }

    private void column(int cx) {
        if (cx > X + W + 16 >> 4) { save(); return; }
        load(cx, cx, Z - 16 >> 4, Z + W + 16 >> 4, () -> column(cx + 1));
    }

    private void load(int x0, int x1, int z0, int z1, Runnable next) {
        List<CompletableFuture<Chunk>> chunks = new ArrayList<>();
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) chunks.add(world.getChunkAtAsync(x, z));
        CompletableFuture.allOf(chunks.toArray(new CompletableFuture[0])).thenRun(() -> Bukkit.getScheduler().runTask(this, next));
    }

    private BlockData block(int x, int y, int z) {
        BlockData data = world.getBlockAt(x, y, z).getBlockData();
        Material m = data.getMaterial();
        // The slab is closed below, and the shaft under the small pond with it.
        if (y == Y) return Material.BEDROCK.createBlockData();
        if (y < SEA - 5 && x > X + W / 2 && (m == Material.WATER || m == Material.GLOW_LICHEN)) return Material.STONE.createBlockData();
        if (m == Material.BEE_NEST || m.isAir()) return Material.AIR.createBlockData();
        // Trunks cut off at the edge no longer hold every leaf.
        if (data instanceof Leaves leaves) leaves.setPersistent(true);
        return data;
    }

    private void save() {
        var ids = new LinkedHashMap<String, Integer>();
        int[] cells = new int[W * W * H];
        for (int i = 0; i < cells.length; i++)
            cells[i] = ids.computeIfAbsent(block(X + i % W, Y + i / (W * W), Z + i / W % W).getAsString(), k -> ids.size());
        var file = new File("nature.dat.gz");
        try (var out = new DataOutputStream(new GZIPOutputStream(new FileOutputStream(file)))) {
            out.writeUTF("GuardLab 808182 nature " + X + " " + Y + " " + Z + " " + W + " " + H + " " + W + " v1");
            out.writeInt(ids.size());
            for (var name : ids.keySet()) out.writeUTF(name);
            for (int id : cells) out.writeShort(id);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
        for (var name : ids.keySet()) if (Tag.LEAVES.isTagged(Bukkit.createBlockData(name).getMaterial()) && !name.contains("persistent=true")) throw new IllegalStateException(name);
        getLogger().info("CUT done, " + ids.size() + " kinds of blocks, " + file.length() + " bytes");
        Bukkit.shutdown();
    }
}
