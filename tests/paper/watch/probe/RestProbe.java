package probe;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.world.InteractionHand;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

/**
 * Standing wolves around a calm owner. The first scenes count how long a wolf stands still in a corner. In the others
 * the owner builds with the packets of a real client, and a click that a wolf blocks is counted. A click that would hit
 * the wolf itself is sent to the wolf, as the client does.
 */
public final class RestProbe extends JavaPlugin implements Listener {
    private static final int Y = 101, COPIES = Integer.getInteger("copies", 3), WOLVES = Integer.getInteger("wolves", 4), END = 1000, WARM = 100;
    private static final boolean TRACE = Boolean.getBoolean("trace");
    private final List<Yard> yards = new ArrayList<>();
    private World world;
    private int tick;

    private enum Kind {
        ROOM, SMALL, FURNISHED, WALK_IN, ALLEY, FAR_CORNER, BUSY,
        WALL, FLOOR, PARTITION, FIRST, SEATED;
        boolean builds() { return this.ordinal() >= WALL.ordinal(); }
    }

    private final class Yard {
        final Kind kind;
        final int z;
        final List<Wolf> wolves = new ArrayList<>();
        final List<Location> before = new ArrayList<>();
        final Deque<int[]> plan = new ArrayDeque<>();
        Fake owner;
        int still, corner, samples, longest;
        int[] run = new int[WOLVES];
        int clicks, blocked, onWolf, placed, waited, worst, since = -1, sat;
        String where = "";

        Yard(Kind kind, int z) {
            this.kind = kind;
            this.z = z;
        }

        void set(int x, int y, int k, Material m) { RestProbe.this.world.getBlockAt(x, Y + y, this.z + k).setType(m, false); }

        void room(int half, int height) {
            for (int x = -half - 1; x <= half + 1; x++) for (int k = -half - 1; k <= half + 1; k++) for (int y = 0; y <= height; y++)
                if (y == height || Math.abs(x) == half + 1 || Math.abs(k) == half + 1) this.set(x, y, k, Material.OAK_PLANKS);
        }

        void build() throws Exception {
            for (int x = -1; x <= 1; x++) for (int k = -1; k <= 1; k++) RestProbe.this.world.getChunkAt(x, (this.z >> 4) + k).addPluginChunkTicket(RestProbe.this);
            for (int x = -14; x <= 14; x++) for (int k = -14; k <= 14; k++) for (int y = -3; y <= 5; y++) this.set(x, y, k, y < 0 || Math.max(Math.abs(x), Math.abs(k)) == 14 ? Material.STONE : Material.AIR);
            double ox = .5, oz = .5, r = 2;
            switch (this.kind) {
                case ROOM -> { this.room(3, 3); r = 3; }
                case SMALL -> { this.room(2, 3); r = 2; }
                case BUSY -> { this.room(4, 3); r = 4; }
                case FURNISHED -> {
                    this.room(3, 3);
                    r = 2;
                    // Tables and barrels along two walls leave gaps between them.
                    for (int k : new int[]{-3, -1, 1, 3}) this.set(3, 0, k, Material.CRAFTING_TABLE);
                    for (int k : new int[]{-2, 0, 2}) this.set(-3, 0, k, Material.BOOKSHELF);
                }
                case WALK_IN -> { this.room(3, 3); this.set(-4, 0, 0, Material.AIR); this.set(-4, 1, 0, Material.AIR); ox = -10; r = 1; }
                case ALLEY -> {
                    // Two blocks wide and closed at the east end.
                    for (int x = 0; x <= 7; x++) for (int y = 0; y <= 2; y++) { this.set(x, y, -1, Material.STONE); this.set(x, y, 2, Material.STONE); }
                    for (int k = 0; k <= 1; k++) for (int y = 0; y <= 2; y++) this.set(7, y, k, Material.STONE);
                    ox = 1.5;
                }
                case FAR_CORNER -> { this.room(6, 3); ox = -3.5; oz = -3.5; }
                case WALL -> { for (int x = -6; x <= 6; x++) for (int y = 0; y < 2; y++) this.plan.add(new int[]{x, y, 2}); }
                case FLOOR -> { for (int k = 1; k <= 3; k++) for (int x = -3; x <= 3; x++) this.plan.add(new int[]{k % 2 == 0 ? -x : x, 0, k}); }
                case PARTITION -> { this.room(4, 3); for (int x = -4; x <= 4; x++) for (int y = 0; y < 2; y++) this.plan.add(new int[]{x, y, 1}); }
                case FIRST -> this.plan.add(new int[]{0, 0, 3});
                // A click on a seated wolf is an order until the owner has placed something.
                case SEATED -> { this.plan.add(new int[]{2, 0, 3}); this.plan.add(new int[]{0, 0, 3}); }
            }
            this.owner = new Fake(new UUID(9, this.z + 1), "Rest" + RestProbe.this.yards.size(), RestProbe.this.world, ox, Y, this.z + oz);
            if (this.kind.builds() || this.kind == Kind.BUSY) this.owner.bukkit.getInventory().setItemInMainHand(new ItemStack(Material.COBBLESTONE, 64));
            for (int i = 0; i < WOLVES; i++) {
                double x = ((i & 1) == 0 ? r : -r) + .5, k = ((i & 2) == 0 ? r : -r) + .5;
                switch (this.kind) {
                    case WALK_IN -> x -= 10;
                    case ALLEY -> { x = 6.5 - i / 2; k = i % 2 + .5; }
                    case FAR_CORNER -> { x = i < 2 ? 6.5 : 4.5; k = i % 2 == 0 ? 6.5 : 4.5; }
                    case WALL, FLOOR, PARTITION -> { x = i * 1.3 - 2; k = i % 2 + 1.5; }
                    case FIRST, SEATED -> { x = i == 0 ? .5 : 3.5 - 7 * (i % 2); k = i == 0 ? 3.5 : i - 1.5; }
                    default -> { }
                }
                Location at = new Location(RestProbe.this.world, x, Y, this.z + k, i * 90, 0);
                this.wolves.add(RestProbe.this.world.spawn(at, Wolf.class, w -> {
                    w.setAdult();
                    w.setTamed(true);
                    w.setOwner(this.owner.bukkit);
                    w.setSitting(this.kind == Kind.SEATED);
                }));
                this.before.add(at);
            }
        }

        boolean solid(Location at, double dx, double dz) {
            var b = at.clone().add(dx, .3, dz).getBlock();
            return !b.isPassable();
        }

        boolean cornered(Location at) {
            return (this.solid(at, .95, 0) || this.solid(at, -.95, 0)) && (this.solid(at, 0, .95) || this.solid(at, 0, -.95));
        }

        void sample() {
            for (int i = 0; i < this.wolves.size(); i++) {
                Location at = this.wolves.get(i).getLocation(), old = this.before.set(i, at);
                boolean still = at.distanceSquared(old) < .0004, in = still && this.cornered(at);
                this.run[i] = in ? this.run[i] + 1 : 0;
                if (TRACE && (in && this.run[i] % 60 == 59 || this.since >= 0 && (RestProbe.this.tick - 60 - this.since) % 20 == 19)) RestProbe.this.getLogger().info(String.format(Locale.ROOT, "TRACE %s/%d t%d wolf %d id " + this.wolves.get(i).getEntityId() + " at %.2f %.2f %.2f, sits %b, %s, owner %.1f, next %s", this.kind, this.z / 48,
                    RestProbe.this.tick, i, at.getX(), at.getY() - Y, at.getZ() - this.z, this.wolves.get(i).isSitting(), in ? "corner " + this.run[i] : still ? "still" : "moving", this.owner.bukkit.getX(), this.plan.isEmpty() ? "-" : java.util.Arrays.toString(this.plan.peek())));
                this.longest = Math.max(this.longest, this.run[i]);
                if (RestProbe.this.tick < WARM) continue;
                this.samples++;
                if (still) this.still++;
                if (in) this.corner++;
            }
        }

        void walk() {
            double t = RestProbe.this.tick - 60;
            // In through the door and three steps on.
            if (this.kind == Kind.WALK_IN && t >= 0 && t <= 60) this.owner.place(-10 + t * .2, Y, this.z + .5, true);
            if (this.kind == Kind.BUSY && t > 0 && t % 12 == 0) {
                int n = (int) (t / 12);
                var b = RestProbe.this.world.getBlockAt(2 - n / 2 % 3, Y + 1, this.z - 5);
                this.owner.look(b.getLocation().add(.5, .5, .5));
                if (n % 2 == 0) { this.click(b); this.clicks = this.blocked = this.onWolf = this.placed = 0; }
                else b.setType(Material.AIR, false);
            }
        }

        Wolf hit(Vector from, Vector to) {
            Vector ray = to.clone().subtract(from);
            Wolf first = null;
            double near = ray.length();
            for (Wolf w : this.wolves) {
                var h = w.getBoundingBox().rayTrace(from, ray, near);
                if (h != null) { near = h.getHitPosition().distance(from); first = w; }
            }
            return first;
        }

        boolean click(org.bukkit.block.Block cell) {
            this.owner.bukkit.getInventory().getItemInMainHand().setAmount(64);
            this.clicks++;
            Vector top = new Vector(cell.getX() + .5, cell.getY(), cell.getZ() + .5);
            this.owner.look(top.toLocation(RestProbe.this.world));
            Wolf w = this.hit(this.owner.bukkit.getEyeLocation().toVector(), top);
            if (w != null) {
                this.onWolf++;
                boolean sat = w.isSitting();
                this.owner.click(w, InteractionHand.MAIN_HAND);
                Bukkit.getScheduler().runTaskLater(RestProbe.this, () -> { if (!sat && w.isSitting() && this.kind != Kind.SEATED) { this.sat++; w.setSitting(false); } }, 2);
                return false;
            }
            this.owner.build(cell.getX(), cell.getY() - 1, cell.getZ());
            return !cell.isEmpty();
        }

        void work() {
            int t = RestProbe.this.tick - 60;
            if (t < 0 || this.plan.isEmpty()) return;
            int[] next = this.plan.peek();
            // Side step along the wall while the hands keep building.
            double x = this.owner.bukkit.getX(), want = Math.max(-5, Math.min(5, next[0])) + .5;
            if (this.kind == Kind.PARTITION) want = Math.max(-2, Math.min(3, next[0])) + .5;
            Location goal = new Location(RestProbe.this.world, next[0] + .5, Y + next[1], this.z + next[2] + .5);
            if (Math.abs(want - x) > .05) this.owner.place(x + Math.max(-.2, Math.min(.2, want - x)), Y, this.owner.bukkit.getZ(), true);
            this.owner.look(goal);
            // Looks at the place for a moment before the first click.
            if (t < 20) return;
            if (t % 8 != 0 && (this.since < 0 || (t - this.since) % 4 != 0)) return;
            if (this.click(RestProbe.this.world.getBlockAt(next[0], Y + next[1], this.z + next[2]))) {
                if (this.since >= 0) { this.waited += t - this.since; this.worst = Math.max(this.worst, t - this.since); }
                this.since = -1;
                this.placed++;
                this.plan.poll();
            } else {
                this.blocked++;
                if (this.since < 0) this.since = t;
            }
        }
    }

    @Override public void onEnable() {
        this.getServer().getPluginManager().registerEvents(this, this);
        Bukkit.getScheduler().runTaskTimer(this, this::step, 60, 1);
    }

    @EventHandler public void spawn(CreatureSpawnEvent e) { if (e.getSpawnReason() != CreatureSpawnEvent.SpawnReason.CUSTOM) e.setCancelled(true); }

    private void step() {
        try {
            this.tick++;
            if (this.tick == 1) {
                Bukkit.getServerTickManager().setTickRate(100);
                this.world = Bukkit.getWorlds().getFirst();
                String only = System.getProperty("kinds");
                for (Kind kind : Kind.values()) for (int i = 0; i < COPIES; i++) {
                    if (only != null && !List.of(only.split(",")).contains(kind.name())) continue;
                    Yard y = new Yard(kind, this.yards.size() * 48);
                    this.yards.add(y);
                    y.build();
                }
            }
            for (Yard y : this.yards) {
                y.owner.tick();
                if (y.kind.builds()) y.work(); else y.walk();
                y.sample();
            }
            if (this.tick == END) this.report();
        } catch (Exception e) {
            this.getLogger().log(java.util.logging.Level.SEVERE, "PROBE FAIL", e);
            Bukkit.shutdown();
        }
    }

    private void report() {
        for (Kind kind : Kind.values()) {
            int corner = 0, samples = 0, longest = 0, still = 0, clicks = 0, blocked = 0, wolf = 0, placed = 0, worst = 0, sat = 0, left = 0, waited = 0, seated = 0;
            for (Yard y : this.yards) if (y.kind == kind) {
                corner += y.corner; samples += y.samples; still += y.still; longest = Math.max(longest, y.longest);
                clicks += y.clicks; blocked += y.blocked; wolf += y.onWolf; placed += y.placed; sat += y.sat; waited += y.waited;
                worst = Math.max(worst, y.worst); left += y.plan.size();
                for (Wolf w : y.wolves) if (w.isSitting()) seated++;
            }
            if (samples == 0) continue;
            double share = 100.0 * corner / samples;
            boolean ok = kind.builds() ? left == 0 && worst <= 40 && sat == 0 && seated == (kind == Kind.SEATED ? COPIES * WOLVES : 0) : share < 5;
            this.getLogger().info(String.format(Locale.ROOT, "PROBE %s %s: %s", ok ? "ok" : "FAIL", kind, kind.builds()
                ? String.format(Locale.ROOT, "%d placed, %d of %d clicks blocked (%d on a wolf, %d told to sit), %d ticks lost, longest %d, %d left, %d seated", placed, blocked, clicks, wolf, sat, waited, worst, left, seated)
                : String.format(Locale.ROOT, "%.1f%% of the time still in a corner, %.1f%% still, longest %d ticks", share, 100.0 * still / samples, longest)));
        }
        this.getLogger().info("PROBE done");
        Bukkit.shutdown();
    }
}
