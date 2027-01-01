package probe;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.DyeColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Item;
import org.bukkit.entity.Wolf;
import org.bukkit.entity.Zombie;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Food: shared inside a team only, taken from the ground, looked for by hurt wolves, and how a wolf behaves that is
 * short of it. In AIM an owner puts down a block, takes beef in hand and keeps aiming at the wolf in front. Every
 * scene has its own owner and place. -Dground=false turns pickup.ground-food off, -Dcopies sets the wolves of AIM.
 */
public final class FeedProbe extends JavaPlugin {
    private static final int Y = 101, APART = 80, END = 420;
    private static final boolean GROUND = !"false".equals(System.getProperty("ground"));
    private static final int COPIES = Integer.getInteger("copies", 8);
    private World world;
    private int tick, places;
    private final List<Fake> players = new ArrayList<>();
    private final Map<Integer, List<Runnable>> plan = new java.util.TreeMap<>();
    private final List<Runnable> always = new ArrayList<>();

    @Override public void onLoad() { if (!GROUND) Config.write("pickup.ground-food", false); }
    @Override public void onEnable() { Bukkit.getScheduler().runTaskTimer(this, this::step, 60, 1); }

    private void step() {
        try {
            if (++this.tick == 1) this.build();
            for (Fake p : this.players) if (p.bukkit.isOnline() && !p.bukkit.isDead()) p.tick();
            this.always.forEach(Runnable::run);
            this.plan.getOrDefault(this.tick, List.of()).forEach(Runnable::run);
            if (this.tick == END) {
                this.getLogger().info("PROBE done");
                Bukkit.shutdown();
            }
        } catch (Exception e) {
            this.getLogger().log(java.util.logging.Level.SEVERE, "PROBE FAIL", e);
            Bukkit.shutdown();
        }
    }

    private void build() throws Exception {
        this.world = Bukkit.getWorlds().getFirst();
        this.world.setTime(18000);
        this.world.setGameRule(org.bukkit.GameRules.ADVANCE_TIME, false);
        this.world.setGameRule(org.bukkit.GameRules.SPAWN_MOBS, false);
        this.share();
        this.pile("GROUND a healthy wolf keeps eight pieces", 40, 0, null, 8, false);
        this.pile("THROWN food from its owner fills the bag", 40, 0, "owner", 20, false);
        this.pile("GUEST food next to another player stays", 40, 0, "guest", 0, false);
        this.pile("HURT a wolf near death finds food 13 blocks away behind a wall", 10, 0, null, 8, true);
        this.pile("WORN a wolf at 60% does the same", 24, 0, null, 8, true);
        this.pile("FED but not with food in its bag", 24, 1, null, 0, true);
        this.belongings();
        this.seated();
        for (boolean fed : new boolean[] {true, false}) for (boolean aimed : new boolean[] {false, true}) this.fight(fed, aimed);
        this.aim(true);
        this.aim(false);
    }

    private final class Place {
        final int x = 40 + APART * FeedProbe.this.places++;
        final Fake owner;

        Place() throws Exception {
            for (int i = -2; i <= 2; i++) for (int j = -2; j <= 2; j++) world.getChunkAt((this.x >> 4) + i, j).addPluginChunkTicket(FeedProbe.this);
            for (int i = -24; i <= 24; i++) for (int j = -24; j <= 24; j++) world.getBlockAt(this.x + i, Y - 1, j).setType(Material.STONE, false);
            this.owner = this.player("Owner", 0, 0);
        }

        Fake player(String name, double dx, double dz) throws Exception {
            Fake p = new Fake(new UUID(9, players.size() + 1), name + players.size(), world, this.x + .5 + dx, Y, .5 + dz);
            players.add(p);
            return p;
        }

        Location at(double dx, double dz) { return new Location(world, this.x + .5 + dx, Y, .5 + dz); }

        Wolf wolf(double dx, double dz, double health, DyeColor color, boolean sits) {
            return world.spawn(this.at(dx, dz), Wolf.class, w -> {
                w.setAdult();
                w.setTamed(true);
                w.setOwner(this.owner.bukkit);
                w.setCollarColor(color);
                w.getAttribute(Attribute.MAX_HEALTH).setBaseValue(40);
                w.setHealth(health);
                w.setSitting(sits);
            });
        }

        Item drop(Material food, int amount, double dx, double dz, UUID thrower) {
            return world.dropItem(this.at(dx, dz).add(0, .1, 0), new ItemStack(food, amount), i -> {
                i.setVelocity(new org.bukkit.util.Vector());
                i.setPickupDelay(0);
                if (thrower != null) i.setThrower(thrower);
            });
        }
    }

    private void share() throws Exception {
        Place p = new Place();
        Wolf full = p.wolf(2, 0, 40, DyeColor.RED, true), red = p.wolf(2, 2, 40, DyeColor.RED, true), blue = p.wolf(0, 2, 40, DyeColor.BLUE, true);
        this.at(10, () -> this.give(full, 20));
        this.at(120, () -> this.check("SHARE red shares with red and not with blue " + this.food(full) + "/" + this.food(red) + "/" + this.food(blue),
            this.food(red) == 10 && this.food(blue) == 0));
    }

    private void pile(String what, double health, int bag, String whose, int wanted, boolean far) throws Exception {
        Place p = new Place();
        Wolf w = p.wolf(-2, 0, health, DyeColor.RED, false);
        if ("guest".equals(whose)) p.player("Guest", 5, 3);
        if (far) for (int z = -3; z <= 3; z++) for (int y = 0; y < 3; y++) world.getBlockAt(p.x - 8, Y + y, z).setType(Material.STONE, false);
        Item[] pile = new Item[2];
        this.at(20, () -> {
            if (bag > 0) this.give(w, bag);
            double dx = far ? -14 : 4;
            pile[0] = p.drop(Material.BEEF, 20, dx, 0, "owner".equals(whose) ? p.owner.bukkit.getUniqueId() : null);
            pile[1] = p.drop(Material.BREAD, 5, dx, 1, "owner".equals(whose) ? p.owner.bukkit.getUniqueId() : null);
        });
        // A wolf that eats makes room for more, so a hurt one may come back for a few.
        int[] first = {-1};
        this.always.add(() -> {
            if (first[0] < 0 && pile[0] != null && (!pile[0].isValid() || pile[0].getItemStack().getAmount() < 20)) first[0] = this.tick - 20;
        });
        this.at(400, () -> {
            int left = pile[0].isValid() ? pile[0].getItemStack().getAmount() : 0, taken = 20 - left;
            int want = GROUND ? wanted : 0;
            this.check(what + ": took " + taken + " after " + first[0] + " ticks, health " + Math.round(w.getHealth()),
                (want == 0 || far ? taken >= want && (want > 0 || taken == 0) : taken == want) && pile[1].isValid() && pile[1].getItemStack().getAmount() == 5);
        });
    }

    private void belongings() throws Exception {
        Place p = new Place();
        p.wolf(-2, 0, 20, DyeColor.RED, false);
        Fake dies = p.player("Dies", 3, 0);
        dies.bukkit.getInventory().addItem(new ItemStack(Material.BEEF, 20));
        this.at(20, () -> dies.bukkit.setHealth(0));
        this.at(400, () -> this.check("DEATH what a dead player dropped stays", world.getNearbyEntitiesByType(Item.class, p.at(0, 0), 20).stream()
            .filter(i -> i.getItemStack().getType() == Material.BEEF).mapToInt(i -> i.getItemStack().getAmount()).sum() == 20));
    }

    private void seated() throws Exception {
        Place p = new Place();
        Wolf w = p.wolf(-8, 0, 20, DyeColor.RED, true);
        Location seat = w.getLocation();
        this.at(20, () -> p.drop(Material.BEEF, 4, -7, 0, null));
        this.at(300, () -> this.check("SEAT a hurt seated wolf eats in its place, health " + Math.round(w.getHealth()),
            w.getHealth() > 20 == GROUND && w.isSitting() && w.getLocation().distance(seat) < .6));
    }

    /** A hurt wolf and a zombie that has noticed nobody, or one that comes for the owner. */
    private void fight(boolean fed, boolean aimed) throws Exception {
        Place p = new Place();
        Wolf w = p.wolf(-2, 0, 24, DyeColor.RED, false);
        boolean[] bit = new boolean[1];
        Zombie[] foe = new Zombie[1];
        this.at(5, () -> { if (fed) { this.give(w, 32); } });
        this.at(20, () -> {
            w.setHealth(20);
            foe[0] = world.spawn(p.at(7, 0), Zombie.class, z -> { z.setAdult(); z.setShouldBurnInDay(false); });
        });
        this.always.add(() -> {
            if (foe[0] == null || !foe[0].isValid()) return;
            p.owner.bukkit.setHealth(20);
            foe[0].setTarget(aimed ? p.owner.bukkit : null);
            // The same wound all the time. The food heals it otherwise.
            if (this.tick < 200 && w.isValid()) w.setHealth(20);
            bit[0] |= foe[0].getHealth() < 20;
        });
        this.at(200, () -> this.check("FIGHT a hurt wolf " + (fed ? "with" : "without") + " food and a zombie " + (aimed ? "after its owner" : "that stands about") + ": bit " + bit[0],
            bit[0] == (fed || aimed)));
    }

    /** With beef in hand after a block was placed, or with the next block in hand. */
    private void aim(boolean food) throws Exception {
        List<double[]> moved = new ArrayList<>();
        for (int i = 0; i < COPIES; i++) {
            Place p = new Place();
            Wolf w = p.wolf(0, 2.5, 40, DyeColor.RED, false);
            double[] far = new double[2];
            moved.add(far);
            Location[] from = new Location[1];
            int start = 60 + i * 7;
            this.always.add(() -> {
                if (this.tick < start || this.tick > start + 120) return;
                if (this.tick == start) {
                    p.owner.place(w.getX(), Y, w.getZ() - 2.5, true);
                    p.owner.look(w.getLocation().add(0, .4, 0));
                    p.owner.bukkit.getInventory().setItemInMainHand(new ItemStack(Material.STONE, 8));
                    Location beside = w.getLocation().add(1.6, 0, 0);
                    p.owner.build(beside.getBlockX(), Y - 1, beside.getBlockZ());
                    if (food) p.owner.bukkit.getInventory().setItemInMainHand(new ItemStack(Material.BEEF, 8));
                    from[0] = w.getLocation();
                }
                // The crosshair stays where the wolf was. It follows it only while it is still within reach of a small turn.
                Location aim = food ? w.getLocation() : from[0].clone();
                p.owner.look(aim.add(0, .4, 0));
                // A wolf that is looked at for two seconds comes closer. That is not getting out of the way.
                if (this.tick <= start + 38) far[0] = Math.max(far[0], Math.sqrt(square(w.getLocation(), from[0])));
                far[1] = Math.max(far[1], w.getLocation().distance(p.owner.bukkit.getLocation()));
            });
        }
        this.at(END - 5, () -> {
            long stayed = moved.stream().filter(m -> m[0] < .5).count();
            double far = moved.stream().mapToDouble(m -> m[1]).max().orElse(0);
            String what = "AIM " + (food ? "beef" : "stone") + " in hand: " + stayed + " of " + COPIES + " stayed, farthest from the owner " + Math.round(far * 10) / 10.0;
            if (food) this.check(what, stayed == COPIES && far < 3.5);
            else this.check(what, stayed < COPIES);
        });
    }

    private static double square(Location a, Location b) {
        double x = a.getX() - b.getX(), z = a.getZ() - b.getZ();
        return x * x + z * z;
    }

    private void at(int when, Runnable what) { this.plan.computeIfAbsent(when, k -> new ArrayList<>()).add(what); }

    private void give(Wolf w, int amount) {
        this.bag(w, bag -> {
            var accept = bag.getClass().getDeclaredMethod("accept", ItemStack.class, boolean.class);
            accept.setAccessible(true);
            accept.invoke(bag, new ItemStack(Material.COOKED_BEEF, amount), false);
        });
    }

    private int food(Wolf w) {
        int[] n = new int[1];
        this.bag(w, bag -> {
            var count = bag.getClass().getDeclaredMethod("count");
            count.setAccessible(true);
            n[0] = (int) count.invoke(bag);
        });
        return n[0];
    }

    private interface Use { void on(Object bag) throws Exception; }

    private void bag(Wolf w, Use use) {
        try {
            Object pets = get(Bukkit.getPluginManager().getPlugin("TrailFang"), "pets");
            use.on(get(((Map<?, ?>) pets).get(w.getUniqueId()), "bag"));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static Object get(Object of, String name) throws Exception {
        Field f = of.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(of);
    }

    private void check(String what, boolean ok) { this.getLogger().info("PROBE " + (ok ? "ok " : "FAIL ") + what); }
}
