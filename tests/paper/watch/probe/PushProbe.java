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
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

/**
 * Seated wolves that somebody walks into, and wolves on their way into water. Each has a walled yard of its own.
 * A stranger who keeps pushing a guard off its place loses standing, a friend or an owner does not. The wolf goes back
 * to its place each time, also out of a pool or when somebody stands on it for a while.
 */
public final class PushProbe extends JavaPlugin {
    private static final int Y = 101, START = 80, END = 1000;
    private static final double PACE = .12;
    private final List<Yard> yards = new ArrayList<>();
    private World world;
    private int tick;

    private enum Kind { ONCE, AGAIN, OCCUPY, OWNER, WITH_OWNER, FAR, POOL, FOLLOW, RESCUE }

    private static final class Yard {
        final Kind kind;
        final double z;
        Wolf wolf;
        Fake owner, visitor;
        Location seat;
        int away, back = -1, left = -1, bites, first = -1, wet = -1, near = -1;
        double most, leap;

        Yard(Kind kind, double z) {
            this.kind = kind;
            this.z = z;
        }
    }

    @Override public void onEnable() {
        Bukkit.getServerTickManager().setTickRate(Integer.getInteger("rate", 20));
        Bukkit.getScheduler().runTaskTimer(this, this::step, 60, 1);
    }

    private void step() {
        try {
            this.tick++;
            if (this.tick == 1) {
                this.world = Bukkit.getWorlds().getFirst();
                for (String kind : System.getProperty("kinds", "ONCE,AGAIN,OCCUPY,OWNER,WITH_OWNER,FAR,POOL,FOLLOW,RESCUE").split(",")) this.build(Kind.valueOf(kind));
            }
            for (Yard y : this.yards) {
                if (this.tick >= START) this.play(y, this.tick - START);
                y.owner.tick();
                if (y.visitor != null) y.visitor.tick();
                if (this.tick > START) this.watch(y, this.tick - START);
            }
            if (this.tick == END) this.report();
        } catch (Exception e) {
            this.getLogger().log(java.util.logging.Level.SEVERE, "PROBE FAIL", e);
            Bukkit.shutdown();
        }
    }

    private boolean pool(Kind kind) { return kind == Kind.POOL || swims(kind); }

    /** The owner is in the water, and the wolf is not. */
    private static boolean swims(Kind kind) { return kind == Kind.FOLLOW || kind == Kind.RESCUE; }

    private void build(Kind kind) throws Exception {
        int z = this.yards.size() * 16;
        for (int x = -1; x <= 1; x++) this.world.getChunkAt(x, z >> 4).addPluginChunkTicket(this);
        for (int x = -8; x <= 14; x++) for (int k = z - 6; k <= z + 6; k++) for (int y = Y - 5; y <= Y + 4; y++) {
            boolean rim = x == -8 || x == 14 || k == z - 6 || k == z + 6;
            Material m = y < Y || rim ? Material.STONE : Material.AIR;
            if (this.pool(kind) && x >= 2 && !rim && y >= Y - 3 && y < Y) m = Material.WATER;
            this.world.getBlockAt(x, y, k).setType(m, false);
        }
        Yard y = new Yard(kind, z + .5);
        double far = kind == Kind.WITH_OWNER ? -3.5 : kind == Kind.OWNER || swims(kind) ? -2.5 : 60;
        y.owner = new Fake(new UUID(9, z + 1), "Owner" + this.yards.size(), this.world, far, Y, y.z + (kind == Kind.WITH_OWNER ? 3 : 0));
        if (far == 60) this.world.getBlockAt(60, Y - 1, z).setType(Material.STONE);
        if (kind != Kind.OWNER && kind != Kind.FOLLOW) y.visitor = new Fake(new UUID(8, z + 1), "Guest" + this.yards.size(), this.world, -4.5, Y, y.z);
        y.seat = new Location(this.world, .5, Y, y.z, 90, 0);
        y.wolf = this.world.spawn(y.seat, Wolf.class, w -> {
            w.setAdult();
            w.setTamed(true);
            w.setOwner(y.owner.bukkit);
            w.getAttribute(Attribute.MAX_HEALTH).setBaseValue(40);
            w.setHealth(40);
            w.setSitting(!swims(kind));
            if (!swims(kind)) w.getPersistentDataContainer().set(new NamespacedKey("trailfang", "sit_level"), PersistentDataType.INTEGER, 2);
        });
        this.yards.add(y);
    }

    /** One step towards a place on the floor of the yard. */
    private static void walk(Fake who, double x, double z) {
        Location a = who.bukkit.getLocation();
        double dx = x - a.getX(), dz = z - a.getZ(), d = Math.hypot(dx, dz);
        if (d < .02) return;
        double go = Math.min(1, PACE / d);
        who.place(a.getX() + dx * go, a.getY(), a.getZ() + dz * go, true);
    }

    private void play(Yard y, int t) {
        switch (y.kind) {
            // Through the wolf and back again.
            case ONCE, WITH_OWNER -> walk(y.visitor, t < 60 ? 1.6 : -4.5, t < 60 ? y.z : y.z + (t < 100 ? 2 : 0));
            case OWNER -> walk(y.owner, t < 60 ? 1.6 : -4.5, t < 60 ? y.z : y.z + (t < 100 ? 2 : 0));
            case AGAIN -> {
                int k = t % 160;
                walk(y.visitor, k < 60 ? 1.6 : -4.5, k < 60 || k > 120 ? y.z : y.z + 2);
            }
            case OCCUPY -> {
                walk(y.visitor, t < 300 ? .5 : -4.5, y.z);
                if (t == 300) y.left = t;
            }
            case FAR -> { if (t == 0) y.wolf.setVelocity(new Vector(1.1, .35, 0)); }
            case POOL -> { if (t == 0) y.wolf.setVelocity(new Vector(.8, .35, 0)); }
            // Somebody strikes the owner in the middle of the pool.
            case RESCUE -> {
                y.owner.place(7.5, Y - 1.1, y.z, false);
                y.visitor.place(9.2, Y - 1.1, y.z, false);
                y.visitor.look(y.owner.bukkit.getEyeLocation());
                y.visitor.bukkit.getInventory().setItemInMainHand(new org.bukkit.inventory.ItemStack(Material.IRON_SWORD));
                y.owner.bukkit.setHealth(20);
                if (t % 13 == 0) y.visitor.bukkit.attack(y.owner.bukkit);
            }
            case FOLLOW -> {
                Location a = y.owner.bukkit.getLocation();
                double x = Math.min(10.5, a.getX() + (a.getX() < 2 ? .2 : .1));
                y.owner.place(x, x < 2 ? Y : Y - 1.1, y.z, x < 2);
            }
        }
    }

    private void watch(Yard y, int t) {
        Location at = y.wolf.getLocation();
        double out = Math.hypot(at.getX() - y.seat.getX(), at.getZ() - y.seat.getZ());
        y.most = Math.max(y.most, out);
        if (out > .45) {
            y.away++;
            y.back = -1;
        } else if (y.back < 0 && y.wolf.isSitting()) y.back = t;
        var who = y.visitor == null ? y.owner : y.visitor;
        if (who.bukkit.getHealth() < 20) {
            if (y.bites++ == 0) y.first = t;
            who.bukkit.setHealth(20);
        }
        if (Boolean.getBoolean("trace") && t % 5 == 0) this.getLogger().info(String.format(Locale.ROOT, "note %s %d wolf %.2f %.2f %.2f %s%s%s, person %.2f %.2f, standing %d", y.kind, t, at.getX(), at.getY() - Y, at.getZ() - y.z,
            y.wolf.isSitting() ? "sits" : "stands", y.wolf.isInWater() ? " wet" : "", y.wolf.getPathfinder().hasPath() ? " path" : "", who.bukkit.getX(), who.bukkit.getZ() - y.z, score(y)));
        if (!swims(y.kind)) return;
        if (y.wet < 0) {
            if (y.wolf.isInWater()) y.wet = t;
            else if (!y.wolf.isOnGround()) y.leap = Math.max(y.leap, at.getY() - Y);
        }
        if (y.near < 0 && y.wet >= 0 && at.distance(y.owner.bukkit.getLocation()) < 2.5) y.near = t;
    }

    /** What the household of this yard thinks of the visitor. */
    private static int score(Yard y) {
        String book = y.visitor == null ? null : y.visitor.bukkit.getPersistentDataContainer().get(new NamespacedKey("trailfang", "standing_v1"), PersistentDataType.STRING);
        if (book != null) for (String line : book.split(";")) if (line.startsWith(y.owner.bukkit.getUniqueId().toString())) return Integer.parseInt(line.split(",")[1]);
        return 0;
    }

    private void report() {
        for (Yard y : this.yards) {
            int score = score(y);
            boolean home = y.back >= 0;
            boolean ok = switch (y.kind) {
                case ONCE, WITH_OWNER -> home && score >= 0 && y.bites == 0;
                case OWNER, FAR, POOL -> home && y.bites == 0;
                case AGAIN -> score <= -10;
                case OCCUPY -> home && y.back < y.left + 60;
                case FOLLOW -> y.wet >= 0 && y.leap > .3;
                case RESCUE -> y.bites > 0 && y.leap > .3;
            };
            this.getLogger().info(String.format(Locale.ROOT, "PROBE %s %s: at most %.2f away, away for %d ticks, back at %d%s, standing %d, bites %d%s", ok ? "ok" : "FAIL", y.kind, y.most, y.away, y.back,
                y.left < 0 ? "" : " (free at " + y.left + ")", score, y.bites, swims(y.kind) ? String.format(Locale.ROOT, ", wet at %d, leap %.2f, beside the owner at %d, first bite at %d", y.wet, y.leap, y.near, y.first) : ""));
        }
        this.getLogger().info("PROBE done");
        Bukkit.shutdown();
    }
}
