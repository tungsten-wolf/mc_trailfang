package probe;

import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Wolf;
import org.bukkit.inventory.ItemStack;

import static probe.FieldProbe.Y;

/** The wolf's original chunk must really unload. Check the same UUID after landing becomes possible. */
final class GlideLane extends FieldProbe.Lane {
    private final int cx;
    private UUID id;

    GlideLane(FieldProbe app, String kind, int index) {
        super(app,kind,index);
        cx = switch (kind) {
            case "UNLOADED" -> 14;
            case "RESTGLIDE" -> 23;
            case "TOUCHDOWN" -> 41;
            default -> 32;
        };
    }

    @Override void build() {
        block(24,-1,0,Material.STONE);
        int x = cx*16+8;
        world.getChunkAt(cx,z>>4).addPluginChunkTicket(app);
        fill(x-5,x+5,-1,3,13,Material.STONE);
    }

    @Override void spawn() throws Exception {
        owner = fake(0,24.5,0);
        owner.bukkit.getInventory().setChestplate(new ItemStack(Material.ELYTRA));
        wolf = pet(cx*16+8.5,8);
        if (kind.equals("RESTGLIDE")) wolf.setSitting(true);
        id = wolf.getUniqueId();
    }

    @Override int length() { return 620; }

    @Override void play(int t) {
        boolean landed = kind.equals("TOUCHDOWN") && t >= 310;
        owner.place(24.5,landed ? Y : Y+90,z+.5,landed);
        owner.bukkit.setGliding(!landed);
        if (owner.bukkit.isGliding()==landed) throw new IllegalStateException("Wrong flight state");
        if (t == 1) world.removePluginChunkTicket(cx,z>>4,app);
        if (shots == 0 && t % 20 == 1 && world.isChunkLoaded(cx,z>>4))
            world.unloadChunkRequest(cx,z>>4);
        Entity found = Bukkit.getEntity(id);
        if (!landed && shots > 0 && world.isChunkLoaded(cx,z>>4)) leaks++;
        if (shots == 0 && found == null && !world.isChunkLoaded(cx,z>>4)) shots = t;
        if (shots > 0 && guard == 0 && t >= shots + 35 && !kind.equals("VOIDGLIDE")) {
            deck(13,31,6);
            guard = t;
        }
        if (shots > 0 && found instanceof Wolf w && w.isValid()) {
            if (guard == 0) struck++;
            if (self == 0) self = t;
            if (w != wolf) {
                actors.remove(wolf);
                actors.add(w);
                wolf = w;
            }
            if (reached < 0 && w.getX() < 40) reached = t;
        }
        if (t == length()) {
            if (shots == 0) throw new IllegalStateException("No real chunk unload: " + kind + " lane " + index);
            if (world.isChunkLoaded(cx,z>>4)) blocked++;
            for (var entry : world.getPluginChunkTickets().entrySet())
                if (entry.getKey().getName().equals("TrailFang"))
                    for (var chunk : entry.getValue())
                        if (chunk.getX() == cx && chunk.getZ() == (z>>4)) helped++;
        }
    }

    @Override void port(Location end, int tick) {
        super.port(end,tick);
        if (guard == 0 || end.getBlockY() != Y || end.getBlockX() < 14 || end.getBlockX() > 30
                || Math.abs(end.getBlockZ()-z)>5) unsafe++;
    }

    @Override void close() {
        if (!wolf.isValid()) actors.remove(wolf); // An unloaded wolf is neither dead nor in this world.
        super.close();
    }
}
