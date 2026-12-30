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

/**
 * Guards seated side by side, without their owner. They have to get up, pick an opponent, arrive and go home as a team.
 * Every scene has a lane of its own along x, with its own owner. Run it with an older JAR to see the difference.
 */
public final class SquadProbe extends JavaPlugin {
    private static final int Y = 101, START = 60, GAP = 48, LENGTH = 112;
    private static final double WALK = .235;
    private final List<Lane> lanes = new ArrayList<>();
    private World world;
    private int tick, end;

    /** WALL: one of the team cannot see the enemy. THIEF: a visitor breaks the house twice. MARCH: seats one behind the other.
     * TWO: two enemies. HOME: the enemy walks away. TEAMS: the same with a second team nearby. APART: seats too far apart. */
    private enum Kind { WALL, THIEF, MARCH, TWO, HOME, TEAMS, APART }

    private static final class Lane {
        final Kind kind;
        final double z;
        final List<Wolf> wolves = new ArrayList<>();
        final List<Location> seats = new ArrayList<>();
        final List<Fake> foes = new ArrayList<>();
        int[] up, back;
        double[] far;
        double spread = -1;
        int both, fighting, bites;

        Lane(Kind kind, double z) { this.kind = kind; this.z = z; }
    }

    @Override public void onEnable() {
        Bukkit.getServerTickManager().setTickRate(Integer.getInteger("rate", 100));
        Bukkit.getScheduler().runTaskTimer(this, this::step, 60, 1);
    }

    private void step() {
        try {
            if (++this.tick == 1) {
                this.world = Bukkit.getWorlds().getFirst();
                for (String kind : System.getProperty("kinds", "WALL,THIEF,MARCH,TWO,HOME,TEAMS,APART").split(",")) this.build(Kind.valueOf(kind));
                this.end = START + 1300;
            }
            for (Lane l : this.lanes) {
                if (this.tick >= START) this.play(l, this.tick - START);
                for (Fake f : l.foes) f.tick();
                if (this.tick > START) this.watch(l, this.tick - START);
            }
            if (this.tick == this.end) this.report();
        } catch (Exception e) {
            this.getLogger().log(java.util.logging.Level.SEVERE, "PROBE FAIL", e);
            Bukkit.shutdown();
        }
    }

    private static double[][] seats(Kind kind) {
        return switch (kind) {
            case WALL -> new double[][]{{0, 0}, {0, 3}, {-6, 1}};
            case THIEF, TWO -> new double[][]{{0, 0}, {0, 3}, {-3, 0}, {-3, 3}};
            case MARCH -> new double[][]{{0, 0}, {-5, 1}, {-10, 0}};
            case HOME -> new double[][]{{0, 0}, {-3, 2}, {-6, 0}};
            case TEAMS -> new double[][]{{0, 0}, {-2, 2}, {-14, 0}, {-15, 2}};
            case APART -> new double[][]{{0, 0}, {-12, 3}};
        };
    }

    /** The two enemies come from opposite sides. */
    private double at(Kind kind, int foe) {
        return kind == Kind.THIEF ? 3.5 : kind != Kind.TWO ? 20.5 : foe == 0 ? 11.5 : -13.5;
    }

    private void build(Kind kind) throws Exception {
        int z = this.lanes.size() * GAP;
        for (int x = -2; x <= LENGTH >> 4; x++) for (int k = (z - 8) >> 4; k <= (z + 8) >> 4; k++) this.world.getChunkAt(x, k).addPluginChunkTicket(this);
        for (int x = -24; x <= LENGTH; x++) for (int k = z - 8; k <= z + 8; k++) for (int y = Y - 1; y <= Y + 4; y++)
            this.world.getBlockAt(x, y, k).setType(y < Y ? Material.GRASS_BLOCK : Material.AIR, false);
        Lane l = new Lane(kind, z + .5);
        UUID owner = new UUID(9, z + 1);
        for (double[] at : seats(kind)) {
            Location seat = new Location(this.world, at[0] + .5, Y, l.z + at[1], -90, 0);
            l.seats.add(seat);
            l.wolves.add(this.world.spawn(seat, Wolf.class, w -> {
                w.setAdult();
                w.setTamed(true);
                w.setOwner(Bukkit.getOfflinePlayer(owner));
                w.getAttribute(Attribute.MAX_HEALTH).setBaseValue(400);
                w.setHealth(400);
                w.setSitting(true);
                w.getPersistentDataContainer().set(new NamespacedKey("trailfang", "sit_level"), PersistentDataType.INTEGER, 2);
            }));
        }
        if (kind == Kind.WALL) for (int k = z - 2; k <= z + 4; k++) for (int y = Y; y <= Y + 3; y++) this.world.getBlockAt(-4, y, k).setType(Material.STONE);
        // A house, and a visitor in it who takes the wall apart.
        if (kind == Kind.THIEF) for (int x = -6; x <= 5; x++) for (int k = z - 3; k <= z + 6; k++) for (int y = Y; y <= Y + 3; y++)
            if (x == -6 || x == 5 || k == z - 3 || k == z + 6 || y == Y + 3) this.world.getBlockAt(x, y, k).setType(Material.OAK_PLANKS);
        double x = this.at(kind, 0);
        l.foes.add(new Fake(new UUID(8, z + 1), "Foe" + this.lanes.size(), this.world, x, Y, l.z));
        if (kind == Kind.TWO) l.foes.add(new Fake(new UUID(7, z + 1), "Two" + this.lanes.size(), this.world, this.at(kind, 1), Y, l.z + 3));
        for (Fake f : l.foes) f.bukkit.getInventory().setItemInMainHand(new ItemStack(Material.IRON_SWORD));
        l.up = new int[l.wolves.size()];
        l.back = new int[l.wolves.size()];
        l.far = new double[l.wolves.size()];
        java.util.Arrays.fill(l.up, -1);
        java.util.Arrays.fill(l.back, -1);
        this.lanes.add(l);
    }

    private void hostile(Wolf w, Fake f) throws Exception {
        Object plugin = Bukkit.getPluginManager().getPlugin("TrailFang");
        var pets = plugin.getClass().getDeclaredField("pets");
        pets.setAccessible(true);
        Object c = ((java.util.Map<?, ?>) pets.get(plugin)).get(w.getUniqueId());
        var foe = c.getClass().getDeclaredMethod("makeHostile", UUID.class);
        foe.setAccessible(true);
        foe.invoke(c, f.bukkit.getUniqueId());
    }

    private void play(Lane l, int t) throws Exception {
        if (t == 0 && l.kind != Kind.THIEF) for (Wolf w : l.wolves) for (Fake f : l.foes) this.hostile(w, f);
        Fake foe = l.foes.getFirst();
        switch (l.kind) {
            case THIEF -> {
                foe.look(l.seats.getFirst());
                if (t == 0 || t == 200) new BlockBreakEvent(this.world.getBlockAt(5, Y, (int) Math.floor(l.z) + (t == 0 ? 0 : 1)), foe.bukkit).callEvent();
            }
            case HOME, TEAMS -> {
                double x = t < 60 ? 14.5 : Math.min(LENGTH - 4, 14.5 + WALK * (t - 60));
                foe.place(x, Y, l.z, true);
                foe.look(foe.bukkit.getEyeLocation().add(6, 0, 0));
            }
            // Bites do not push them off the lane.
            default -> {
                for (int i = 0; i < l.foes.size(); i++) {
                    l.foes.get(i).place(this.at(l.kind, i), Y, l.z + 3 * i, true);
                    l.foes.get(i).look(l.seats.getFirst());
                }
            }
        }
    }

    private void watch(Lane l, int t) {
        for (int i = 0; i < l.wolves.size(); i++) {
            Wolf w = l.wolves.get(i);
            if (l.up[i] < 0 && !w.isSitting()) l.up[i] = t;
            l.far[i] = Math.max(l.far[i], w.getX());
            if (w.isSitting()) { if (l.back[i] < 0 && l.up[i] >= 0) l.back[i] = t; } else l.back[i] = -1;
        }
        for (Fake f : l.foes) if (f.bukkit.getHealth() < 20) { l.bites++; f.bukkit.setHealth(20); }
        Location at = l.foes.getFirst().bukkit.getLocation();
        double near = l.wolves.stream().mapToDouble(w -> w.getLocation().distance(at)).min().orElse(99);
        if (l.spread < 0 && near < 5) l.spread = l.wolves.stream().mapToDouble(w -> w.getLocation().distance(at)).max().orElse(0) - near;
        long targets = l.wolves.stream().map(Wolf::getTarget).filter(java.util.Objects::nonNull).distinct().count();
        if (targets > 0) l.fighting++;
        if (targets > 1) l.both++;
        if (Boolean.getBoolean("trace") && t % 10 == 0) for (Wolf w : l.wolves) this.getLogger().info(String.format(Locale.ROOT, "note %s %d wolf %.1f %.1f %s %s foe %.1f",
            l.kind, t, w.getX(), w.getZ() - l.z, w.isSitting() ? "sits" : "up", w.getTarget() == null ? "-" : w.getTarget().getName(), at.getX()));
    }

    private static int span(int[] v) {
        return java.util.Arrays.stream(v).max().orElse(0) - java.util.Arrays.stream(v).min().orElse(0);
    }

    private void report() {
        boolean patrol = Bukkit.getPluginManager().getPlugin("TrailFang").getConfig()
            .getInt("combat.guard-pursuit-distance", 0) > 64;
        for (Lane l : this.lanes) {
            boolean all = java.util.Arrays.stream(l.up).allMatch(v -> v >= 0), home = java.util.Arrays.stream(l.back).allMatch(v -> v >= 0);
            boolean ok = switch (l.kind) {
                case WALL -> all && span(l.up) <= 5;
                // The first time one of them gives a warning nip. The second time all of them go.
                case THIEF -> all && java.util.Arrays.stream(l.up).allMatch(v -> v < 210);
                case MARCH -> all && l.spread >= 0 && l.spread < 5;
                case TWO -> all && l.both * 4 < l.fighting;
                // With remote pursuit, only two continue beyond Lure.STAY.
                // The fixture heals every bite, so they abandon this chase.
                case HOME -> all && home && (patrol ? java.util.Arrays.stream(l.far).filter(d -> d > 50).count() == 2
                        && java.util.Arrays.stream(l.far).min().orElseThrow() < 42
                    : java.util.Arrays.stream(l.far).max().orElse(0) - java.util.Arrays.stream(l.far).min().orElse(0) < 8);
                case TEAMS -> Math.max(l.far[0], l.far[1]) > 50 && Math.min(l.far[0], l.far[1]) > 45 && Math.max(l.far[2], l.far[3]) < 42;
                case APART -> l.up[0] >= 0;
            };
            this.getLogger().info(String.format(Locale.ROOT, "PROBE %s %s: up %s, back %s, farthest %s, spread on arrival %.1f, two targets %d of %d, bites %d", ok ? "ok" : "FAIL", l.kind,
                java.util.Arrays.toString(l.up), java.util.Arrays.toString(l.back), java.util.Arrays.toString(java.util.Arrays.stream(l.far).mapToLong(Math::round).toArray()), l.spread, l.both, l.fighting, l.bites));
        }
        this.getLogger().info("PROBE done");
        Bukkit.shutdown();
    }
}
