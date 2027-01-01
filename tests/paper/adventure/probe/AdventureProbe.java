package probe;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Skeleton;
import org.bukkit.entity.Wolf;
import org.bukkit.entity.Zombie;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityTeleportEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

/**
 * Travelling with wolves, and mobs along the way. Every scene is played several times at once, each in a lane of
 * its own, and reports averages. Run it with two JARs and compare.
 */
public final class AdventureProbe extends JavaPlugin implements Listener {
    private static final int Y = 101, DEPTH = 16, LANE = 64, SETTLE = 40;
    private final List<Lane> lanes = new ArrayList<>();
    private World world;
    private int tick, end;

    private enum Scene {
        /** The owner sprints over flat ground with a head start. */
        FLAT(5, 260), FLATJUMP(5, 260),
        /** The same over single blocks, over a long hill of steps, and over rough natural ground. */
        BUMPS(5, 260), HILL(5, 260), ROUGH(6, 260),
        PILLAR(6, 500), SHAFT(6, 500),
        /** The owner stands beside boulders, or walks along a ridge. */
        IDLE(6, 700), RIDGE(6, 260),
        CLIFF(6, 320), BRIDGE(6, 320),
        MINE(6, 400), QUARRY(6, 400),
        /** The wolf cannot walk to the owner, who stands on a narrow or rough place and later on a wide one. */
        NARROW(4, 420), CRAGS(4, 420),
        /** A tunnel one wide and two high. The owner digs, comes back out and walks on. */
        BURROW(4, 760),
        /** The same down a stair, and one that opens into a cave where the owner stays. */
        DESCENT(4, 560), CAVERN(4, 560),
        /** A zombie comes up behind the owner in the tunnel. */
        AMBUSH(6, 560),
        /** The owner waits below a cliff of four, of six with and without Feather Falling IV, and of eight. */
        DROP4(4, 260), DROP6(4, 260), FEATHER6(4, 260), FEATHER8(4, 260),
        /** The ground below is too narrow to be fetched to: four, seven with Feather Falling IV, and two cliffs of four. */
        LEAN4(4, 500), LEAN7(4, 500), LEAN44(4, 1700),
        /** Four cliffs of four in a row, one with a ramp some way off, and a run down ledges of three. */
        STEPS4(4, 620), RAMP(4, 320), LEDGES(6, 300),
        /** Steep natural ground with cliffs, at a run. */
        MOUNTAIN(10, 420),
        SKELETON(8, 300), CREEPER(8, 300), CREEPERS(6, 400), ZOMBIES(16, 400), FUSE(6, 160), LEDGE(12, 400);

        final int runs, ticks;

        Scene(int runs, int ticks) {
            this.runs = runs;
            this.ticks = ticks;
        }
    }

    private final class Lane {
        final Scene scene;
        final int run;
        final double z;
        final Random dice;
        Fake owner;
        final List<Wolf> pack = new ArrayList<>();
        final List<Mob> mobs = new ArrayList<>();
        final Map<UUID, Location> last = new HashMap<>();
        final Map<String, double[]> sums = new java.util.LinkedHashMap<>();
        final Map<UUID, Double> fell = new HashMap<>();
        final List<double[]> speeds = new ArrayList<>();
        int stage;

        Lane(Scene scene, int run, double z) {
            this.scene = scene;
            this.run = run;
            this.z = z;
            this.dice = new Random(31L * scene.ordinal() + run);
        }

        void add(String key, double value) {
            double[] s = this.sums.computeIfAbsent(key, k -> new double[2]);
            s[0] += value;
            s[1]++;
        }

        /** A total rather than an average. */
        void count(String key, double value) {
            double[] s = this.sums.computeIfAbsent(key, k -> new double[] {0, 1});
            s[0] += value;
        }

        void least(String key, double value) {
            double[] s = this.sums.computeIfAbsent(key, k -> new double[] {value, 1});
            s[0] = Math.min(s[0], value);
        }

        void most(String key, double value) {
            double[] s = this.sums.computeIfAbsent(key, k -> new double[] {0, 1});
            s[0] = Math.max(s[0], value);
        }
    }

    @Override public void onEnable() {
        this.world = Bukkit.getWorlds().getFirst();
        this.world.setDifficulty(Difficulty.NORMAL);
        this.world.setTime(18000);
        // Only mobs introduced by a scene may join its fight.
        this.world.setGameRule(org.bukkit.GameRules.SPAWN_MOBS, false);
        for (Entity e : this.world.getEntities()) if (e instanceof Mob) e.remove();
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getScheduler().runTaskTimer(this, this::step, 60, 1);
    }

    private void step() {
        try {
            if (this.tick == 0) this.build();
            this.tick++;
            for (Lane l : this.lanes) {
                l.owner.tick();
                l.owner.bukkit.setHealth(20);
                if (this.tick <= SETTLE || this.tick > SETTLE + l.scene.ticks) continue;
                this.play(l, this.tick - SETTLE);
                this.sample(l, this.tick - SETTLE);
                if (this.tick == SETTLE + l.scene.ticks) this.close(l);
            }
            if (this.tick > this.end) this.report();
        } catch (Exception e) {
            this.getLogger().log(java.util.logging.Level.SEVERE, "PROBE FAIL", e);
            Bukkit.shutdown();
        }
    }

    // ---- ground

    private void set(int x, int y, double z, Material m) {
        this.world.getBlockAt(x, y, (int)Math.floor(z)).setType(m, false);
    }

    /** Feet height on the column. */
    private double top(double x, double z) {
        int y = Y + 14;
        while (y > Y - DEPTH && this.world.getBlockAt((int)Math.floor(x), y - 1, (int)Math.floor(z)).isPassable()) y--;
        return y;
    }

    private void build() throws Exception {
        String wanted = System.getProperty("scenes", "all");
        Set<String> only = new HashSet<>(Arrays.asList(wanted.split(",")));
        int n = 0;
        for (Scene s : Scene.values()) {
            if (!wanted.equals("all") && !only.contains(s.name())) continue;
            for (int i = 0; i < Integer.getInteger("runs", s.runs); i++) this.open(new Lane(s, i, LANE * n++ + .5));
            this.end = Math.max(this.end, SETTLE + s.ticks + 5);
        }
        // Everything that waits for the real clock is short, the rest may run as fast as the machine allows.
        Bukkit.getServerTickManager().setTickRate(Float.parseFloat(System.getProperty("rate", "60")));
    }

    private void open(Lane l) throws Exception {
        this.lanes.add(l);
        int z = (int)Math.floor(l.z), length = length(l.scene);
        for (int x = -2; x <= length / 16 + 1; x++) for (int k = -2; k <= 2; k++) this.world.getChunkAt(x, (z >> 4) + k).addPluginChunkTicket(this);
        for (int x = -12; x <= length; x++) for (int k = -12; k <= 12; k++) this.ground(l, x, k);
        this.actors(l);
    }

    private static int length(Scene s) {
        return switch (s) {
            case FLAT, FLATJUMP, BUMPS, HILL, ROUGH, MOUNTAIN -> 125;
            case CLIFF, BRIDGE, RIDGE, STEPS4, LEDGES -> 80;
            default -> 45;
        };
    }

    private void ground(Lane l, int x, int k) {
        int height = switch (l.scene) {
            case BUMPS -> x > 4 && x % 7 < 3 ? 1 : 0;
            case HILL -> x < 6 ? 0 : Math.min(10, (x - 6) / 3 % 20 < 10 ? (x - 6) / 3 % 20 : 19 - (x - 6) / 3 % 20);
            case ROUGH, CRAGS -> rough(l, x, k);
            case IDLE -> Math.hypot(x, k) > 2.5 && Math.floorMod(x * 7 + k * 13 + l.run * 5, 11) < 3 ? 1 : 0;
            case RIDGE -> Math.abs(k) <= 3 && x >= 6 && x % 24 >= 6 && x % 24 <= 16 ? Math.abs(k) == 3 || x % 24 == 6 || x % 24 == 16 ? 1 : 2 : 0;
            case CLIFF -> k > 1 ? -DEPTH : 0;
            case BRIDGE -> x > 2 && x < 60 && (k < -1 || k > 1) ? -DEPTH : 0;
            case LEDGE -> k > 3 || k < -3 ? -10 : 0;
            case NARROW -> x > 8 && x < 30 && k != 0 || x > 4 && x <= 8 ? -DEPTH : 0;
            case MOUNTAIN -> x < 3 ? 0 : mountain(l, x, k);
            case DROP4 -> x > 5 ? -4 : 0;
            case DROP6, FEATHER6 -> x > 5 ? -6 : 0;
            case FEATHER8 -> x > 5 ? -8 : 0;
            case LEAN4, LEAN7, LEAN44 -> x <= 5 ? 0 : k != 0 && k != 1 ? -DEPTH : l.scene == Scene.LEAN7 ? -7 : l.scene == Scene.LEAN44 && x > 14 ? -8 : -4;
            case STEPS4 -> -4 * Math.clamp((x + 6) / 12, 0, 4);
            case RAMP -> x <= 5 ? 0 : k < -8 ? Math.max(-4, -(x - 5)) : -4;
            case LEDGES -> -3 * Math.clamp((x + 2) / 8, 0, 5);
            default -> 0;
        };
        if (l.scene == Scene.CRAGS && x < 10) height = x > 4 ? -DEPTH : 0;
        if (l.scene == Scene.CRAGS && x >= 28) height = 0;
        double z = l.z + k;
        for (int y = Y - DEPTH - 2; y < Y + 14; y++) this.set(x, y, z, y < Y + height ? Material.STONE : Material.AIR);
        if (l.scene == Scene.MINE) for (int y = Y; y < Y + 5; y++) if (x > 3 || Math.abs(k) > 1 || y > Y + 2) this.set(x, y, z, Material.STONE);
        if (l.scene == Scene.BURROW || l.scene == Scene.DESCENT || l.scene == Scene.CAVERN || l.scene == Scene.AMBUSH) for (int y = Y; y < Y + 7; y++) if (x > 3) this.set(x, y, z, Material.STONE);
        if (l.scene == Scene.CAVERN && x >= 16 && x <= 26 && Math.abs(k) <= 5) for (int y = Y; y < Y + 5; y++) this.set(x, y, z, Material.AIR);
        // A bank three high in the open. The wolves start between it and the owner.
        if (l.scene == Scene.QUARRY) for (int y = Y; y < Y + 3; y++) if (x > 3) this.set(x, y, z, Material.STONE);
    }

    private static int mountain(Lane l, int x, int k) {
        double v = Math.sin(x * .23 + l.run) * 4 + Math.sin(k * .37 + l.run * 2) * 2.5 + Math.sin((x - k) * .51 + l.run * .7) * 2;
        return Math.clamp((int)Math.round(v) + Math.floorMod(Math.floorDiv(x, 3) * 5 + Math.floorDiv(k, 3) * 3, 4), -DEPTH + 2, 12);
    }

    private static int rough(Lane l, int x, int k) {
        double v = Math.sin(x * .55 + l.run) + Math.sin(k * .6 + l.run * 2) + Math.sin((x + k) * .31 + l.run * .7);
        return l.scene == Scene.CRAGS ? (int)Math.round(v * 2.2) + Math.floorMod(x * 5 + k * 3, 3) : (int)Math.round(v * .9) + 2;
    }

    private void actors(Lane l) throws Exception {
        l.owner = new Fake(new UUID(77, this.lanes.size()), "P" + this.lanes.size(), this.world, .5, this.top(.5, l.z), l.z);
        int wolves = switch (l.scene) {
            case FLAT, FLATJUMP, BUMPS, HILL, ROUGH, PILLAR, SHAFT, RIDGE, NARROW, CRAGS, FUSE, LEAN4, LEAN7, LEAN44, DROP4, DROP6, FEATHER6, FEATHER8, STEPS4, RAMP, LEDGES -> 1;
            case CREEPER -> 2;
            case CLIFF, BRIDGE, SKELETON -> 4;
            default -> 3;
        };
        for (int i = 0; i < wolves; i++) {
            double x = l.scene == Scene.NARROW || l.scene == Scene.CRAGS ? -4 : -1.5 - i % 2, z = l.z + new double[] {0, 1, -1, 0}[i];
            if (l.scene == Scene.MINE) { x = -1.5 - i; z = l.z; }
            if (l.scene == Scene.QUARRY) { x = 3.2; z = l.z + i - 1; }
            if (l.scene == Scene.IDLE) { x = .5 + 1.5 * Math.cos(i * 2.1); z = l.z + 1.5 * Math.sin(i * 2.1); }
            l.pack.add(this.world.spawn(new Location(this.world, x, l.scene == Scene.MINE ? Y : this.top(x, z), z), Wolf.class, w -> {
                w.setAdult();
                w.setTamed(true);
                w.setOwner(l.owner.bukkit);
                w.getAttribute(Attribute.MAX_HEALTH).setBaseValue(40);
                w.setHealth(40);
                if (l.scene == Scene.FEATHER6 || l.scene == Scene.FEATHER8 || l.scene == Scene.LEAN7) {
                    ItemStack coat = new ItemStack(Material.WOLF_ARMOR);
                    coat.addUnsafeEnchantment(org.bukkit.enchantments.Enchantment.FEATHER_FALLING, 4);
                    w.getEquipment().setItem(EquipmentSlot.BODY, coat);
                }
            }));
        }
    }

    // ---- what happens

    private void walk(Lane l, double speed, double stop) {
        Location at = l.owner.bukkit.getLocation();
        double x = Math.min(stop, at.getX() + speed);
        l.owner.bukkit.setSprinting(speed > .25 && x < stop);
        l.owner.place(x, this.top(x, at.getZ()), at.getZ(), true);
    }

    private void play(Lane l, int t) {
        var p = l.owner.bukkit;
        switch (l.scene) {
            // Eight blocks of lead before the wolf notices.
            case FLAT, BUMPS, HILL, ROUGH -> {
                if (t == 1) l.owner.place(14.5, this.top(14.5, l.z), l.z, true);
                this.walk(l, .28, 115);
            }
            case FLATJUMP -> {
                if (t == 1) l.owner.place(14.5, this.top(14.5, l.z), l.z, true);
                this.walk(l, .355, 115);
            }
            case RIDGE -> {
                // Round low hills, which lie on the straight line between the wolf and its owner.
                double x = Math.min(75, p.getX() + .2), way = x % 24;
                l.owner.place(x, Y, l.z + (way < 5 ? way : way < 18 ? 5 : Math.max(0, 23 - way)), true);
            }
            case CLIFF -> {
                double x = Math.min(60, p.getX() + .25), z = l.z + .8 * Math.sin(x * .5);
                l.owner.place(x, Y, z, true);
            }
            case BRIDGE -> {
                double x = t < 260 ? Math.min(55, p.getX() + .25) : Math.max(0, p.getX() - .25);
                l.owner.place(x, Y, l.z + .5 * Math.sin(t * .1), true);
            }
            case PILLAR -> {
                if (t % 10 == 0 && t <= 140) {
                    Block b = this.world.getBlockAt(0, (int)this.top(.5, l.z), (int)Math.floor(l.z));
                    var before = b.getState();
                    l.owner.place(.5, b.getY() + 1, l.z, true);
                    b.setType(Material.COBBLESTONE, false);
                    new BlockPlaceEvent(b, before, b.getRelative(0, -1, 0), new ItemStack(Material.COBBLESTONE), p, true, EquipmentSlot.HAND).callEvent();
                } else l.owner.place(.5, p.getY(), l.z, true);
                p.getLocation().setPitch(80);
            }
            case SHAFT -> {
                if (t % 12 == 0 && t <= 168) {
                    Block b = this.world.getBlockAt(0, (int)Math.floor(p.getY()) - 1, (int)Math.floor(l.z));
                    l.owner.look(b.getLocation().add(.5, .5, .5));
                    new BlockDamageEvent(p, b, org.bukkit.block.BlockFace.UP, new ItemStack(Material.IRON_PICKAXE), false).callEvent();
                    new BlockBreakEvent(b, p).callEvent();
                    b.setType(Material.AIR, false);
                    l.owner.place(.5, b.getY(), l.z, true);
                } else l.owner.place(.5, p.getY(), l.z, true);
            }
            case IDLE, SKELETON, CREEPER, CREEPERS, ZOMBIES, FUSE, LEDGE -> l.owner.place(l.scene == Scene.FUSE ? -10.5 : .5, this.top(.5, l.z), l.z, true);
            case MINE, QUARRY -> this.mine(l, t);
            case BURROW, DESCENT, CAVERN, AMBUSH -> this.burrow(l, t);
            case LEAN4, LEAN7 -> l.owner.place(13.5, this.top(13.5, l.z), l.z, true);
            case LEAN44 -> l.owner.place(22.5, this.top(22.5, l.z), l.z, true);
            case DROP4, DROP6, FEATHER6, FEATHER8 -> l.owner.place(11.5, this.top(11.5, l.z), l.z, true);
            case STEPS4, RAMP -> this.walk(l, .2, l.scene == Scene.RAMP ? 16 : 52);
            case LEDGES -> this.walk(l, .28, 48);
            case MOUNTAIN -> this.walk(l, .28, 105);
            case NARROW -> l.owner.place(t < 200 ? 18.5 : 36.5, Y, l.z, true);
            case CRAGS -> {
                double x = t < 200 ? 19.5 : 36.5;
                l.owner.place(x, this.top(x, l.z), l.z, true);
            }
        }
        this.fight(l, t);
    }

    /** A tunnel three wide and three high, or the face of a hill, one block after another. */
    private void mine(Lane l, int t) {
        var p = l.owner.bukkit;
        int n = (t - 1) / 14, depth = n / 9, i = n % 9, x = 4 + depth, y = Y + 2 - i / 3, k = i % 3 - 1;
        Block b = this.world.getBlockAt(x, y, (int)Math.floor(l.z) + k);
        l.owner.place(x - 2.0, Y, l.z, true);
        l.owner.look(b.getLocation().add(.5, .5, .5));
        if (t % 14 == 1) new BlockDamageEvent(p, b, org.bukkit.block.BlockFace.WEST, new ItemStack(Material.IRON_PICKAXE), false).callEvent();
        else if (t % 14 == 0) {
            new BlockBreakEvent(b, p).callEvent();
            b.setType(Material.AIR, false);
        } else new io.papermc.paper.event.block.BlockBreakProgressUpdateEvent(b, (t % 14) / 14F, p).callEvent();
    }

    /** One wide and two high, eight ticks for a block. */
    private void burrow(Lane l, int t) {
        var p = l.owner.bukkit;
        boolean down = l.scene == Scene.DESCENT;
        int per = down ? 3 : 2, blocks = down ? 12 : l.scene == Scene.CAVERN ? 12 : l.scene == Scene.AMBUSH ? 14 : 22, z = (int)Math.floor(l.z);
        int n = (t - 1) / 8, depth = n / per, i = n % per;
        if (depth < blocks) {
            int floor = down ? Y - depth : Y;
            l.owner.place(2.5 + depth, floor, l.z, true);
            Block b = this.world.getBlockAt(4 + depth, floor + 1 - i, z);
            if (depth == 0) l.owner.place(2.7, floor, l.z, true);
            l.owner.look(b.getLocation().add(.5, .5, .5));
            if (b.isPassable()) return;
            if (t % 8 == 1) new BlockDamageEvent(p, b, org.bukkit.block.BlockFace.WEST, new ItemStack(Material.IRON_PICKAXE), false).callEvent();
            else if (t % 8 == 0) {
                new BlockBreakEvent(b, p).callEvent();
                b.setType(Material.AIR, false);
            } else new io.papermc.paper.event.block.BlockBreakProgressUpdateEvent(b, (t % 8) / 8F, p).callEvent();
            return;
        }
        if (l.scene == Scene.AMBUSH) {
            l.stage = 3;
            if (l.mobs.isEmpty()) {
                Zombie foe = this.world.spawn(new Location(this.world, p.getX() - 6, Y, l.z), Zombie.class, m -> { m.setAdult(); m.getEquipment().clear(); });
                // A plugin that sets a target sends no event, but a zombie that sees somebody does.
                new org.bukkit.event.entity.EntityTargetLivingEntityEvent(foe, p, org.bukkit.event.entity.EntityTargetEvent.TargetReason.CLOSEST_PLAYER).callEvent();
                foe.setTarget(p);
                l.mobs.add(foe);
            }
            return;
        }
        l.stage = 1;
        if (l.scene == Scene.CAVERN) {
            double x = Math.min(21.5, p.getX() + .2);
            l.owner.place(x, Y, l.z, true);
            if (x == 21.5) l.stage = 3;
        } else if (!down) {
            if (t < 8 * per * blocks + 60) return;
            double x = Math.max(-8, p.getX() - .2);
            l.owner.place(x, Y, x < 1 ? Math.min(l.z + 9, p.getZ() + .15) : l.z, true);
            if (x < 2) l.stage = 3;
        }
    }

    private <T extends Mob> T spawn(Lane l, Class<T> type, double x, double k, double health) {
        T mob = this.world.spawn(new Location(this.world, x, this.top(x, l.z + k), l.z + k), type, m -> {
            m.setRemoveWhenFarAway(false);
            if (m instanceof Zombie z) {
                z.setAdult();
                z.setShouldBurnInDay(false);
                z.getEquipment().clear();
            }
            if (health > 0) {
                m.getAttribute(Attribute.MAX_HEALTH).setBaseValue(health);
                m.setHealth(health);
            }
        });
        mob.setTarget(l.owner.bukkit);
        l.mobs.add(mob);
        return mob;
    }

    private void fight(Lane l, int t) {
        switch (l.scene) {
            case SKELETON -> {
                if (t == 1) this.spawn(l, Skeleton.class, 9.5, l.run - 3, 200);
                for (Mob m : l.mobs) if (m.getTarget() == null) m.setTarget(l.owner.bukkit);
            }
            case CREEPER, CREEPERS -> {
                // Behind the back of an owner who looks towards +x. CREEPERS has one in front as well.
                if (t == 1) {
                    double turn = Math.PI + (l.run - 3.5) * .2;
                    this.spawn(l, Creeper.class, .5 + 11 * Math.cos(turn), 11 * Math.sin(turn), 0);
                    if (l.scene == Scene.CREEPERS) this.spawn(l, Creeper.class, .5 + 11 * Math.cos(turn + 1.2), 11 * Math.sin(turn + 1.2), 0);
                }
                l.owner.look(new Location(this.world, 20, Y + 1.6, l.z));
                for (Mob m : l.mobs) if (m.isValid()) l.least("closest to owner", m.getLocation().distance(l.owner.bukkit.getLocation()));
            }
            case ZOMBIES -> {
                if (t == 1) for (int i = 0; i < 4; i++) {
                    double turn = l.run * 2.4 + i * .5;
                    this.spawn(l, Zombie.class, .5 + 11 * Math.cos(turn), 11 * Math.sin(turn), 0);
                }
            }
            case FUSE -> {
                if (t == 1) {
                    Location w = l.pack.getFirst().getLocation();
                    l.owner.place(-10.5, Y, l.z, true);
                    Creeper c = this.spawn(l, Creeper.class, w.getX() + 1.8, w.getZ() - l.z, 0);
                    c.setTarget(l.pack.getFirst());
                    c.setMaxFuseTicks(60);
                    c.setIgnited(true);
                }
            }
            case LEDGE -> {
                // Zombies on a strip seven blocks wide, ten above the ground.
                if (t == 1) for (int i = 0; i < 3; i++) this.spawn(l, Zombie.class, 10.5 + i, i - 1, 60);
            }
            default -> { }
        }
    }

    @EventHandler public void stray(org.bukkit.event.entity.CreatureSpawnEvent e) {
        if (e.getSpawnReason() != org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.CUSTOM) e.setCancelled(true);
    }

    // ---- what is counted

    private void sample(Lane l, int t) {
        Location o = l.owner.bukkit.getLocation();
        int targeting = 0;
        for (Wolf w : l.pack) {
            if (!w.isValid()) continue;
            Location at = w.getLocation(), before = l.last.put(w.getUniqueId(), at);
            double moved = before == null ? 0 : Math.hypot(at.getX() - before.getX(), at.getZ() - before.getZ());
            double gap = Math.hypot(at.getX() - o.getX(), at.getZ() - o.getZ());
            if (w.getTarget() != null) targeting++;
            switch (l.scene) {
                case FLAT, FLATJUMP, BUMPS, HILL, ROUGH -> {
                    if (t == 60) l.stage = 1;
                    if (t > 20 && at.getX() < 110) l.speeds.add(new double[] {moved, at.getX()});
                    if (t > 40 && gap > 6 && at.getX() < 110) {
                        l.add("blocks/s", moved * 20);
                        l.add("stalled %", moved < .08 ? 100 : 0);
                    }
                    if (t == 160) l.add("gap at 8 s", gap);
                }
                case PILLAR, SHAFT -> {
                    if (t == l.scene.ticks) {
                        l.add("height from start", at.getY() - Y);
                        l.add("sideways", gap);
                    }
                    if (t > 200) l.add("wandering blocks/s", moved * 20);
                }
                case IDLE, RIDGE -> {
                    l.add("above owner %", at.getY() - o.getY() > .6 ? 100 : 0);
                    if (l.scene == Scene.RIDGE) l.add("gap", gap);
                }
                case CLIFF, BRIDGE -> {
                    l.add("gap", gap);
                    if (at.getY() < Y - 1.5 && l.fell.putIfAbsent(w.getUniqueId(), 1.0) == null) l.count("fell", 1);
                }
                case LEDGE -> {
                    if (at.getY() < Y - 1.5 && l.fell.putIfAbsent(w.getUniqueId(), 1.0) == null) l.count("fell", 1);
                }
                case MINE, QUARRY -> {
                    if (t > 40) l.add("wolf in view %", inView(l, w) ? 100 : 0);
                    if (Boolean.getBoolean("verbose") && t > 40 && inView(l, w)) this.getLogger().info(String.format(Locale.ROOT, "VIEW %s%d t=%d %s wolf %.1f %.1f %.1f owner %.1f %.1f %.1f moving %s", l.scene, l.run, t, w.getUniqueId().toString().substring(0, 4), w.getX(), w.getY() - Y, w.getZ() - l.z, l.owner.bukkit.getX(), l.owner.bukkit.getY() - Y, l.owner.bukkit.getZ() - l.z, w.getPathfinder().hasPath()));
                    if (t > 60) l.add("gap", gap);
                }
                case NARROW, CRAGS -> {
                    if (t == 199) l.add("beside owner while narrow", gap < 6 ? 1 : 0);
                    if (t == l.scene.ticks) l.add("beside owner when wide", gap < 6 ? 1 : 0);
                }
                case BURROW, DESCENT, CAVERN, AMBUSH -> {
                    if (l.stage < 3) {
                        l.add("inside %", at.getX() > 4.2 ? 100 : 0);
                        l.most("deepest", at.getX() - 4);
                        if (at.getX() <= 4.2) l.add("in the mouth %", at.getX() > 2 && Math.abs(at.getZ() - l.z) < .8 ? 100 : 0);
                        if (at.getX() <= 4.2) l.add("gap to mouth", Math.hypot(at.getX() - 3.5, at.getZ() - l.z));
                    }
                    if (t == l.scene.ticks) l.add("beside owner at the end", gap < 9 ? 1 : 0);
                }
                case LEAN4, LEAN7, LEAN44, DROP4, DROP6, FEATHER6, FEATHER8, STEPS4, RAMP, LEDGES, MOUNTAIN -> {
                    if (gap < 5 && Math.abs(at.getY() - o.getY()) < 2 && l.stage == 0 && t > 5) { l.stage = 1; l.add("joined at s", t / 20.0); }
                    if (t == l.scene.ticks) l.add("beside owner at the end", gap < 9 && Math.abs(at.getY() - o.getY()) < 2 ? 1 : 0);
                }
                case FUSE -> {
                    if (t > 6 && t < 40) l.most("top blocks/s", this.recent(l, moved) * 20);
                }
                case CREEPER, CREEPERS -> l.most("top blocks/s", this.recent(l, moved) * 20);
                default -> { }
            }
        }
        if (Boolean.getBoolean("trace") && l.run == Integer.getInteger("traceRun", 0)) for (Wolf w : l.pack) {
            Location at = w.getLocation();
            Vector v = w.getVelocity();
            this.getLogger().info(String.format(Locale.ROOT, "TRACE %s %d x=%.2f y=%.2f z=%.2f v=%.3f,%.3f,%.3f ground=%s path=%s owner=%.1f,%.1f", l.scene, t, at.getX(), at.getY() - Y, at.getZ() - l.z,
                v.getX(), v.getY(), v.getZ(), w.isOnGround(), w.getPathfinder().hasPath(), o.getX(), o.getY() - Y));
        }
        if (Boolean.getBoolean("verbose") && l.scene.name().startsWith("CREEPER")) for (Mob m : l.mobs) if (m instanceof Creeper c && c.isValid() && (t % 10 == 0 || c.getFuseTicks() > 0 && c.getFuseTicks() % 6 == 1)) {
            StringBuilder out = new StringBuilder();
            for (Wolf w : l.pack) out.append(String.format(Locale.ROOT, " %.1f", w.getLocation().distance(c.getLocation())));
            this.getLogger().info(String.format(Locale.ROOT, "BOMB %s%d t=%d owner=%.1f at=%s fuse=%d hp=%.0f wolves%s", l.scene, l.run, t, c.getLocation().distance(o),
                c.getTarget() == null ? "none" : c.getTarget() instanceof Wolf ? "wolf" : "owner", c.getFuseTicks(), c.getHealth(), out));
        }
        if (l.scene == Scene.SKELETON && t > 20) {
            l.add("wolves on it", targeting);
            l.most("most at once", targeting);
        }
    }

    /** Average of the last five ticks, for lanes with few wolves. */
    private double recent(Lane l, double moved) {
        l.speeds.add(new double[] {moved > 1 ? 0 : moved});
        int n = l.speeds.size(), step = l.pack.size();
        if (n < 5 * step) return 0;
        double sum = 0;
        for (int i = 0; i < 5; i++) sum += l.speeds.get(n - 1 - i * step)[0];
        return sum / 5;
    }

    /** Within 40 degrees of where the owner looks, closer than six blocks and not behind stone. */
    private static boolean inView(Lane l, Wolf w) {
        Location eye = l.owner.bukkit.getEyeLocation();
        Vector to = w.getLocation().add(0, .4, 0).toVector().subtract(eye.toVector());
        double d = to.length();
        return d < 6 && eye.getDirection().dot(to) > Math.cos(Math.toRadians(40)) * d && l.owner.bukkit.hasLineOfSight(w);
    }

    private void close(Lane l) {
        for (Wolf w : l.pack) l.count("wolves lost", w.isValid() ? 0 : 1);
        for (Mob m : l.mobs) {
            if (l.scene == Scene.AMBUSH || l.scene == Scene.ZOMBIES || l.scene == Scene.CREEPER || l.scene == Scene.CREEPERS) l.count("mobs left", m.isValid() ? 1 : 0);
            m.remove();
        }
    }

    private Lane lane(Entity e) {
        int n = (int)Math.floor((e.getZ() + LANE / 2.0) / LANE);
        return n >= 0 && n < this.lanes.size() && this.tick > SETTLE && this.tick <= SETTLE + this.lanes.get(n).scene.ticks ? this.lanes.get(n) : null;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void teleported(EntityTeleportEvent e) {
        Lane l = this.lane(e.getEntity());
        if (l == null || !(e.getEntity() instanceof Wolf)) return;
        l.count("teleports", 1);
        if (Boolean.getBoolean("verbose")) this.getLogger().info("teleport " + l.scene + l.run + " t=" + (this.tick - SETTLE) + " " + e.getFrom().toVector() + " -> " + e.getTo().toVector());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void hurt(EntityDamageEvent e) {
        Lane l = this.lane(e.getEntity());
        if (l == null) return;
        if (e.getEntity() instanceof Wolf) {
            l.count(e.getCause() == EntityDamageEvent.DamageCause.FALL ? "fall damage" : "wolf damage", e.getFinalDamage());
            if (e.getCause() == EntityDamageEvent.DamageCause.FALL) {
                l.count("hard landings", 1);
                l.most("deepest fall", e.getEntity().getFallDistance());
                if (Boolean.getBoolean("verbose")) this.getLogger().info(String.format(Locale.ROOT, "FALL %s%d t=%d fell %.2f damage %.1f", l.scene, l.run, this.tick - SETTLE, e.getEntity().getFallDistance(), e.getDamage()));
            }
        } else if (e.getEntity() == l.owner.bukkit) {
            l.count("owner hits", 1);
            if (Boolean.getBoolean("verbose")) this.getLogger().info("HIT " + l.scene + l.run + " t=" + (this.tick - SETTLE));
            l.count("owner damage", e.getFinalDamage());
        } else if (e instanceof EntityDamageByEntityEvent by && by.getDamager() instanceof Wolf) {
            l.count("bites", 1);
            if (l.fell.putIfAbsent(e.getEntity().getUniqueId(), 1.0) == null) {
                l.add("gap to owner at first bite", e.getEntity().getLocation().distance(l.owner.bukkit.getLocation()));
                if (Boolean.getBoolean("verbose")) this.getLogger().info(String.format(Locale.ROOT, "FIRST %s%d t=%d gap=%.1f", l.scene, l.run, this.tick - SETTLE, e.getEntity().getLocation().distance(l.owner.bukkit.getLocation())));
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void exploded(EntityExplodeEvent e) {
        Lane l = this.lane(e.getEntity());
        if (l == null) return;
        e.blockList().clear();
        l.count("explosions", 1);
        l.count("blast within 5 of owner", e.getLocation().distance(l.owner.bukkit.getLocation()) < 5 ? 1 : 0);
    }

    private void report() {
        Map<Scene, Map<String, double[]>> all = new EnumMap<>(Scene.class);
        for (Lane l : this.lanes) {
            var row = all.computeIfAbsent(l.scene, k -> new java.util.LinkedHashMap<>());
            l.sums.forEach((key, s) -> {
                double[] r = row.computeIfAbsent(key, k -> new double[2]);
                r[0] += s[0] / s[1];
                r[1]++;
            });
        }
        all.forEach((scene, row) -> {
            StringBuilder out = new StringBuilder("PROBE " + scene);
            // Something that never happened in a lane counts as zero there.
            row.forEach((key, r) -> out.append(String.format(Locale.ROOT, " | %s %.2f", key, r[0] / (key.contains("%") || key.contains("/s") || key.contains("gap") ? r[1] : Integer.getInteger("runs", scene.runs)))));
            this.getLogger().info(out.toString());
        });
        this.getLogger().info("PROBE done");
        Bukkit.shutdown();
    }
}
