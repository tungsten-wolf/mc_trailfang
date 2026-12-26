package probe;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Wolf;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

/** The same visitors under personality.temperament. -Dtemper=lenient, normal or exclusive. */
public final class TemperamentProbe extends JavaPlugin {
    private static final int Y = 101, START = 60, GAP = 64, SECOND = 300, END = START + 600;
    private static final String TEMPER = System.getProperty("temper", "normal");
    private World world;
    private int tick;
    private final List<Lane> lanes = new ArrayList<>();

    /** GUEST: a stranger stays in the house. THIEF: a stranger breaks a block of it, and another one later. BLOW: a player hits the owner once, and later twice. */
    private enum Kind { GUEST, THIEF, BLOW }

    private static final class Lane {
        final Kind kind;
        final double z;
        final List<Wolf> wolves = new ArrayList<>();
        Fake foe, owner;
        /** Wolves after the visitor at the same time, and bites, before and after the second time. */
        final int[] after = new int[2], bites = new int[2];
        final boolean[] growled = new boolean[2];

        Lane(Kind kind, double z) { this.kind = kind; this.z = z; }
    }

    @Override public void onLoad() { Config.write("personality.temperament", TEMPER); }

    @Override public void onEnable() {
        Bukkit.getServerTickManager().setTickRate(Integer.getInteger("rate", 100));
        Bukkit.getScheduler().runTaskTimer(this, this::step, 60, 1);
    }

    private void step() {
        try {
            if (++this.tick == 1) {
                this.world = Bukkit.getWorlds().getFirst();
                for (Kind kind : Kind.values()) this.build(kind);
            }
            for (Lane l : this.lanes) {
                if (this.tick >= START) this.play(l, this.tick - START);
                l.foe.tick();
                if (l.owner != null) l.owner.tick();
            }
            if (this.tick == END) this.report();
        } catch (Exception e) {
            this.getLogger().log(java.util.logging.Level.SEVERE, "PROBE FAIL", e);
            Bukkit.shutdown();
        }
    }

    private void build(Kind kind) throws Exception {
        int z = this.lanes.size() * GAP;
        for (int x = -2; x <= 2; x++) for (int k = (z - 24) >> 4; k <= (z + 24) >> 4; k++) this.world.getChunkAt(x, k).addPluginChunkTicket(this);
        for (int x = -24; x <= 24; x++) for (int k = z - 16; k <= z + 16; k++) for (int y = Y - 1; y <= Y + 4; y++)
            this.world.getBlockAt(x, y, k).setType(y < Y ? Material.GRASS_BLOCK : Material.AIR, false);
        Lane l = new Lane(kind, z + .5);
        this.lanes.add(l);
        UUID owner = new UUID(9, z + 1);
        if (kind == Kind.BLOW) l.owner = new Fake(owner, "Owner" + z, this.world, .5, Y, l.z);
        for (int i = 0; i < 4; i++) l.wolves.add(this.world.spawn(new Location(this.world, .5 - 3 * (i / 2), Y, l.z + 3 * (i % 2), -90, 0), Wolf.class, w -> {
            w.setAdult();
            w.setTamed(true);
            w.setOwner(Bukkit.getOfflinePlayer(owner));
            w.getAttribute(Attribute.MAX_HEALTH).setBaseValue(400);
            w.setHealth(400);
            if (kind == Kind.BLOW) return;
            w.setSitting(true);
            w.getPersistentDataContainer().set(new NamespacedKey("trailfang", "sit_level"), PersistentDataType.INTEGER, 2);
        }));
        if (kind != Kind.BLOW) for (int x = -6; x <= 5; x++) for (int k = z - 3; k <= z + 6; k++) for (int y = Y; y <= Y + 3; y++)
            if (x == -6 || x == 5 || k == z - 3 || k == z + 6 || y == Y + 3) this.world.getBlockAt(x, y, k).setType(Material.OAK_PLANKS);
        l.foe = new Fake(new UUID(8, z + 1), "Visitor" + z, this.world, 3.5, Y, l.z);
        if (kind == Kind.BLOW) l.foe.bukkit.getInventory().setItemInMainHand(new ItemStack(Material.IRON_SWORD));
    }

    private void play(Lane l, int t) {
        int part = t < SECOND ? 0 : 1;
        l.foe.place(l.kind == Kind.BLOW ? 2.5 : 3.5, Y, l.z, true);
        l.foe.look(l.wolves.getFirst().getLocation());
        switch (l.kind) {
            case GUEST -> { }
            case THIEF -> { if (t == 0 || t == SECOND) new BlockBreakEvent(this.world.getBlockAt(5, Y, (int) Math.floor(l.z) + part), l.foe.bukkit).callEvent(); }
            case BLOW -> {
                l.owner.place(.5, Y, l.z, true);
                if (t == 20 || t == SECOND || t == SECOND + 20) l.foe.bukkit.attack(l.owner.bukkit);
                l.owner.bukkit.setHealth(20);
            }
        }
        l.after[part] = Math.max(l.after[part], (int) l.wolves.stream().filter(w -> w.getTarget() == l.foe.bukkit).count());
        if (l.foe.bukkit.getHealth() < 20) { l.bites[part]++; l.foe.bukkit.setHealth(20); }
        if (l.foe.heard.stream().anyMatch(s -> s.contains("growl"))) l.growled[part] = true;
        l.foe.heard.clear();
    }

    private void report() {
        for (Lane l : this.lanes) {
            int first = l.after[0], second = l.after[1];
            boolean ok = switch (TEMPER) {
                case "lenient" -> first == 0 && l.bites[0] == 0 && (l.kind == Kind.BLOW ? second == 4 : second == 0 && l.bites[1] == 0) && (l.kind != Kind.GUEST || !l.growled[0]);
                case "exclusive" -> first == 4 && l.bites[0] > 1;
                default -> switch (l.kind) {
                    case GUEST -> first == 0 && second == 0 && l.bites[0] + l.bites[1] == 0 && l.growled[0];
                    case THIEF -> first <= 1 && l.bites[0] <= 1 && second > 1;
                    case BLOW -> first == 4;
                };
            };
            this.getLogger().info(String.format(Locale.ROOT, "PROBE %s %s %s: at first %d wolves after the visitor, %d bites, growl %s; later %d wolves, %d bites, growl %s",
                ok ? "ok" : "FAIL", TEMPER, l.kind, first, l.bites[0], l.growled[0], second, l.bites[1], l.growled[1]));
        }
        this.getLogger().info("PROBE done");
        Bukkit.shutdown();
    }
}
