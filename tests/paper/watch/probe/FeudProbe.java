package probe;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Cat;
import org.bukkit.entity.Cow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Minecart;
import org.bukkit.entity.Pig;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import org.bukkit.entity.Villager;
import org.bukkit.entity.Wolf;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Wild guards that take revenge at the base of a player whom they cannot beat (personality.wild.revenge). Every scene has a place of its own
 * along z on the flat world: four guards at x 0 and a base at x 130, with a house, villagers, pets and animals that belong to nobody.
 * -Dscenes=AWAY,HOME,... picks the scenes, -Dlast the ticks that are played, -Dhide=true lets the pack run first.
 */
public final class FeudProbe extends JavaPlugin implements org.bukkit.event.Listener {
    private static final int Y = -60, START = 100, GAP = 480, BASE = 130;
    private static final int LAST = Integer.getInteger("last", 6000);
    private static final boolean HIDE = Boolean.getBoolean("hide"), TRACE = Boolean.getBoolean("trace");

    /**
     * AWAY: the enemy is far away. OFFLINE: it is not on the server. ROUTINE: it works at home, leaves for a while and hurries back when a pet dies.
     * HOME: it stays at home and works. IDLE: it stays at home and looks around. SLEEP: it lies in its bed. BOW: it stays at home with a bow.
     * DOGS: its dogs are at home, it is not. NEAR: the base is next to a post of the owner. NOBED: it has no bed, but lives there. FARM: it works in the open next to its house.
     * DAZED: it stands in the open next to its house and nobody sits at the screen until a second after something bites.
     * ROUGH: like AWAY, with lava, fire, cacti, magma, water and walls on the way.
     */
    private enum Scene { AWAY, OFFLINE, ROUTINE, HOME, IDLE, SLEEP, BOW, DOGS, NEAR, NOBED, FARM, DAZED, ROUGH }

    private static final class Lane {
        final Scene scene;
        final double z;
        final UUID owner, id;
        final List<Wolf> wolves = new ArrayList<>();
        final List<Location> seats = new ArrayList<>();
        /** What may be bitten, and what may not. */
        final Map<LivingEntity, String> dear = new LinkedHashMap<>(), other = new LinkedHashMap<>();
        final List<String> killed = new ArrayList<>(), wrong = new ArrayList<>();
        Fake foe;
        Location bed;
        Wolf hunted;
        long seen = -1000;
        int chasing, hurry, shift, alarm = -1, away, first = -1, bites, hits, out, worth, calm;
        double least = 1, x, tx, tz;
        int dead;

        Lane(Scene scene, double z) { this.scene = scene; this.z = z; this.owner = new UUID(9, (long) z); this.id = new UUID(8, (long) z); }
    }

    private final List<Lane> lanes = new ArrayList<>();
    private World world;
    private Fake somebody;
    private int tick, most;

    @Override public void onLoad() {
        Config.write("personality.wild.enabled", true, "personality.wild.max-loaded-chunks", Integer.getInteger("chunks", 25), "personality.wild.max-pack", 8);
    }

    @Override public void onEnable() {
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getServerTickManager().setTickRate(Integer.getInteger("rate", 400));
        Bukkit.getScheduler().runTaskTimer(this, this::step, 60, 1);
    }

    private void step() {
        try {
            if (++this.tick == 1) {
                this.world = Bukkit.getWorlds().getFirst();
                this.world.setDifficulty(Difficulty.EASY);
                this.world.setViewDistance(5);
                this.world.setSimulationDistance(5);
                this.world.setGameRule(org.bukkit.GameRules.SPAWN_MOBS, false);
                this.world.setGameRule(org.bukkit.GameRules.ADVANCE_TIME, false);
                for (String s : System.getProperty("scenes", "AWAY,OFFLINE").split(",")) {
                    Lane l = new Lane(Scene.valueOf(s), this.lanes.size() * GAP + 8.5);
                    l.shift = this.lanes.size() * 1000 + Integer.getInteger("shift", 0);
                    this.lanes.add(l);
                    for (int x = -4; x <= 13; x++) for (int z = -5; z <= 5; z++) this.world.getChunkAt(x, ((int) l.z >> 4) + z).addPluginChunkTicket(this);
                }
                this.world.setTime(this.lanes.stream().anyMatch(l -> l.scene == Scene.SLEEP) ? 15000 : 6000);
                this.somebody = new Fake(new UUID(6, 1), "Somebody", this.world, -3000, Y, 0);
            }
            if (this.tick == 40) for (Lane l : this.lanes) this.build(l);
            this.somebody.tick();
            if (this.tick >= START) for (Lane l : this.lanes) this.play(l, this.tick - START);
            this.most = Math.max(this.most, this.world.getPluginChunkTickets().getOrDefault(app(), List.of()).size());
            if (this.tick == START + LAST) this.report();
        } catch (Throwable e) {
            this.getLogger().log(java.util.logging.Level.SEVERE, "PROBE FAIL", e);
            Bukkit.shutdown();
        }
    }

    // -------------------------------------------------------------- the place

    private <T extends LivingEntity> T put(Lane l, Class<T> type, double x, double z, String name, boolean dear, Consumer<T> how) {
        T e = this.world.spawn(new Location(this.world, l.x + x + .5, Y, l.z + z), type, a -> { if (a instanceof org.bukkit.entity.Ageable g) g.setAdult(); how.accept(a); });
        (dear ? l.dear : l.other).put(e, name);
        return e;
    }

    private void wall(Lane l, int x0, int z0, int x1, int z1, int high, Material m) {
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) if (x == x0 || x == x1 || z == z0 || z == z1)
            for (int y = 0; y < high; y++) this.world.getBlockAt((int) l.x + x, Y + y, (int) Math.floor(l.z) + z).setType(m);
    }

    private static void own(Tameable t, UUID who) {
        t.setTamed(true);
        t.setOwner(Bukkit.getOfflinePlayer(who));
        if (t instanceof org.bukkit.entity.Sittable s) s.setSitting(true);
    }

    private void build(Lane l) throws Exception {
        l.x = l.scene == Scene.NEAR ? 40 : BASE;
        for (LivingEntity e : this.world.getNearbyLivingEntities(new Location(this.world, 60, Y, l.z), 160)) if (!(e instanceof Player)) e.remove();
        for (int i = 0; i < 4; i++) {
            Location seat = new Location(this.world, .5 + 2 * (i % 2), Y, l.z + 2 * (i / 2), -90, 0);
            l.seats.add(seat);
            l.wolves.add(this.world.spawn(seat, Wolf.class, w -> {
                w.setAdult();
                own(w, l.owner);
                w.setHealth(w.getAttribute(Attribute.MAX_HEALTH).getValue());
                w.getPersistentDataContainer().set(new NamespacedKey("trailfang", "sit_level"), PersistentDataType.INTEGER, 2);
            }));
        }
        // A house with a doorway, and the bed in it.
        this.wall(l, -5, -5, 5, 5, 3, Material.OAK_PLANKS);
        int bz = (int) Math.floor(l.z), bx = (int) l.x;
        for (int y = 0; y < 2; y++) this.world.getBlockAt(bx - 5, Y + y, bz).setType(Material.AIR);
        for (BlockFace way : new BlockFace[]{BlockFace.SELF, BlockFace.EAST}) {
            Block b = this.world.getBlockAt(bx + 2 + way.getModX(), Y, bz + 3);
            var data = (org.bukkit.block.data.type.Bed) Material.RED_BED.createBlockData();
            data.setFacing(BlockFace.EAST);
            data.setPart(way == BlockFace.SELF ? org.bukkit.block.data.type.Bed.Part.FOOT : org.bukkit.block.data.type.Bed.Part.HEAD);
            b.setBlockData(data, false);
        }
        l.bed = new Location(this.world, bx + 3, Y, bz + 3);
        this.world.getBlockAt(bx + 3, Y, bz - 3).setType(Material.CRAFTING_TABLE);
        if (l.scene == Scene.FARM) this.world.getBlockAt(bx - 12, Y, bz - 14).setType(Material.CRAFTING_TABLE);
        if (l.scene == Scene.ROUGH) this.rough(l);
        // Inside the house, in the yard, behind a fence.
        this.put(l, Cat.class, 0, 1, "cat", true, c -> own(c, l.id));
        for (int i = 0; i < 3; i++) this.villager(l, -9 - 2 * i, 8, i == 0 ? 5 : i == 1 ? 2 : 0, true);
        this.put(l, Cat.class, -8, -6, "named cat", true, c -> { own(c, l.id); c.customName(Component.text("Nabi")); });
        this.put(l, Cow.class, -12, -8, "named cow", true, c -> { c.customName(Component.text("Bessie")); c.setAI(false); });
        Minecart cart = this.world.spawn(new Location(this.world, l.x - 13, Y, l.z + 1), Minecart.class);
        cart.addPassenger(this.put(l, Villager.class, -13, 1, "villager in a minecart", true, v -> {}));
        this.wall(l, 8, -4, 14, 4, 1, Material.OAK_FENCE);
        for (int i = 0; i < 2; i++) this.villager(l, 11, -2 + 3 * i, 5, false);
        this.put(l, Cat.class, -7, 3, "cat of somebody else", false, c -> own(c, new UUID(77, 7)));
        this.put(l, Cat.class, -7, -3, "cat of the owner", false, c -> own(c, l.owner));
        for (int i = 0; i < 3; i++) this.put(l, Pig.class, -6 + 2 * i, -10, "pig", false, c -> c.setAI(false));
        this.put(l, org.bukkit.entity.IronGolem.class, 0, 20, "golem", false, g -> g.setAI(false));
        if (l.scene == Scene.DOGS) for (int i = 0; i < 4; i++) this.put(l, Wolf.class, -9 + i, 2, "dog", true, w -> { own(w, l.id); w.setSitting(false); w.setAI(false); });
        if (l.scene != Scene.OFFLINE) this.join(l);
    }

    private void rough(Lane l) {
        var rng = new java.util.Random(Long.getLong("seed", 1) * 31 + l.shift);
        for (int n = 0; n < 110; n++) {
            int x = 8 + rng.nextInt(104), z = (int) Math.floor(l.z) - 32 + rng.nextInt(64), kind = rng.nextInt(7), size = 1 + rng.nextInt(3);
            for (int i = 0; i < size; i++) for (int j = 0; j < size; j++) {
                Block floor = this.world.getBlockAt(x + i, Y - 1, z + j), top = floor.getRelative(BlockFace.UP);
                switch (kind) {
                    case 0, 1 -> { floor.setType(Material.LAVA, false); top.setType(Material.AIR, false); }
                    case 2 -> { floor.setType(Material.NETHERRACK, false); top.setType(Material.FIRE, false); }
                    case 3 -> { if (i % 2 == 0 && j % 2 == 0) { floor.setType(Material.SAND, false); top.setType(Material.CACTUS, false); top.getRelative(BlockFace.UP).setType(Material.CACTUS, false); } }
                    case 4 -> floor.setType(Material.MAGMA_BLOCK, false);
                    case 5 -> { for (int d = 1; d <= 3; d++) this.world.getBlockAt(x + i, Y - d, z + j).setType(d == 3 ? Material.STONE : Material.WATER, false); top.setType(Material.AIR, false); }
                    default -> { for (int d = 0; d < 3; d++) this.world.getBlockAt(x + i, Y + d, z + j).setType(Material.COBBLESTONE, false); }
                }
            }
        }
    }

    private void villager(Lane l, double x, double z, int level, boolean dear) {
        this.put(l, Villager.class, x, z, dear ? "villager " + level : "villager behind a fence", dear, v -> {
            if (level > 0) { v.setProfession(Villager.Profession.LIBRARIAN); v.setVillagerExperience(250); v.setVillagerLevel(level); }
            v.setAI(false);
        });
    }

    private void join(Lane l) throws Exception {
        boolean home = switch (l.scene) { case AWAY, DOGS, NEAR, NOBED, ROUGH -> false; default -> true; };
        l.foe = new Fake(l.id, "Knight" + (int) (l.z / GAP), this.world, l.x + (l.scene == Scene.DAZED ? -14 : home ? 0 : 300), Y, l.z - (l.scene == Scene.DAZED ? 14 : 0));
        if (l.scene != Scene.NOBED) l.foe.bukkit.setRespawnLocation(l.bed, true);
        var kit = l.foe.bukkit.getInventory();
        var sword = new ItemStack(l.scene == Scene.BOW ? Material.BOW : Material.NETHERITE_SWORD);
        if (l.scene != Scene.BOW) sword.addEnchantment(Enchantment.SHARPNESS, 5);
        kit.setItemInMainHand(sword);
        EquipmentSlot[] slots = {EquipmentSlot.FEET, EquipmentSlot.LEGS, EquipmentSlot.CHEST, EquipmentSlot.HEAD};
        String[] plates = {"BOOTS", "LEGGINGS", "CHESTPLATE", "HELMET"};
        for (int i = 0; i < 4; i++) {
            ItemStack a = new ItemStack(Material.valueOf("NETHERITE_" + plates[i]));
            a.addEnchantment(Enchantment.PROTECTION, 4);
            kit.setItem(slots[i], a);
        }
        l.tx = l.foe.bukkit.getX();
        l.tz = l.z;
    }

    // -------------------------------------------------------------- TrailFang from inside

    private static Object field(Object of, String name) throws Exception {
        var f = of.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(of);
    }

    private static Object call(Object of, String name, Class<?>[] types, Object... args) throws Exception {
        var m = of.getClass().getDeclaredMethod(name, types);
        m.setAccessible(true);
        return m.invoke(of, args);
    }

    private static org.bukkit.plugin.Plugin app() { return Bukkit.getPluginManager().getPlugin("TrailFang"); }

    private static Object companion(Wolf w) throws Exception { return ((Map<?, ?>) field(app(), "pets")).get(w.getUniqueId()); }

    private static Object wild(String part) throws Exception { return field(field(app(), "wild"), part); }

    private static int owed(Lane l) throws Exception { return (int) call(wild("vendetta"), "owed", new Class<?>[]{UUID.class, UUID.class}, l.owner, l.id); }

    private static String doing(Wolf w) throws Exception {
        Object c = companion(w), errand = c == null ? null : field(c, "errand");
        if (c == null) return "-";
        if (errand == null) return field(c, "exile") == null ? "-" : "hides";
        Object raid = field(errand, "raid"), victim = field(errand, "victim"), place = field(errand, "place");
        return (raid == null ? "" : field(raid, "phase") + " ") + (victim != null ? "at " + ((Entity) victim).getName() : place != null ? "to " + ((Location) place).toVector().toBlockVector() : "?");
    }

    // -------------------------------------------------------------- what the enemy does

    @org.bukkit.event.EventHandler(ignoreCancelled = true) public void harmed(org.bukkit.event.entity.EntityDamageEvent e) {
        if (TRACE && e.getEntity() instanceof Wolf w) for (Lane l : this.lanes) if (l.wolves.contains(w))
            this.getLogger().info("note " + l.scene + " " + (this.tick - START) + String.format(Locale.ROOT, " harmed %.1f %.1f %.1f by %s, %.1f of %.1f", w.getX(), w.getY(), w.getZ() - l.z, e.getCause(), e.getFinalDamage(), w.getHealth()));
    }

    @org.bukkit.event.EventHandler public void death(org.bukkit.event.entity.EntityDeathEvent e) {
        for (Lane l : this.lanes) {
            if (e.getEntity() instanceof Wolf w && l.wolves.contains(w)) {
                l.dead++;
                this.getLogger().info("note " + l.scene + " " + (this.tick - START) + " lost a wolf at " + w.getLocation().toVector() + " to " + e.getDamageSource().getDamageType().getKey());
            }
            String dear = l.dear.get(e.getEntity()), other = l.other.get(e.getEntity());
            // It also hits its own animals when it shoots at the wolves.
            if (dear == null && other == null || !(e.getDamageSource().getCausingEntity() instanceof Wolf)) continue;
            (dear != null ? l.killed : l.wrong).add(dear != null ? dear : other);
            if (dear != null) l.worth += dear.contains("cat") || dear.contains("dog") ? 10 : dear.contains("named") ? 8 : dear.endsWith("0") ? 3 : 10;
            // The game tells the owner of a pet.
            if (e.getEntity() instanceof Tameable && l.alarm < 0) l.alarm = this.tick;
            if (l.first < 0) l.first = this.tick - START;
            if (TRACE) this.getLogger().info("note " + l.scene + " " + (this.tick - START) + " killed " + (dear != null ? dear : "WRONG " + other));
        }
    }

    @org.bukkit.event.EventHandler(ignoreCancelled = true) public void hurt(org.bukkit.event.entity.EntityDamageByEntityEvent e) {
        for (Lane l : this.lanes) {
            if (l.foe != null && e.getEntity() == l.foe.bukkit && e.getDamager() instanceof Wolf w && l.wolves.contains(w)) l.bites++;
            if (e.getEntity() instanceof Wolf w && l.wolves.contains(w)) l.hits++;
        }
    }

    /** As if the last key had been pressed a minute ago. The server counts that by the clock on the wall. */
    private static void nap(Lane l) throws Exception {
        for (Class<?> k = l.foe.nms.getClass(); k != null; k = k.getSuperclass()) {
            try {
                var f = k.getDeclaredField("lastActionTime");
                f.setAccessible(true);
                f.setLong(l.foe.nms, f.getLong(l.foe.nms) - Math.max(0, 60000 - l.foe.bukkit.getIdleDuration().toMillis()));
                return;
            } catch (NoSuchFieldException e) { }
        }
        throw new IllegalStateException("no lastActionTime");
    }

    private boolean sees(Lane l, Wolf w) {
        Player p = l.foe.bukkit;
        double gap = p.getLocation().distance(w.getLocation());
        if (gap > 40 || p.isSleeping() || !p.hasLineOfSight(w)) return false;
        var way = w.getLocation().toVector().subtract(p.getLocation().toVector()).normalize();
        return gap < 5 || way.dot(p.getEyeLocation().getDirection().setY(0).normalize()) > .35;
    }

    private void play(Lane l, int t) throws Exception {
        if (t == 0) {
            for (Wolf w : l.wolves) {
                Object bag = field(companion(w), "bag");
                call(bag, "accept", new Class<?>[]{ItemStack.class, boolean.class}, new ItemStack(Material.BEEF, 16), false);
            }
            call(wild("vendetta"), "owe", new Class<?>[]{UUID.class, UUID.class, int.class}, l.owner, l.id, Integer.getInteger("owed", 24));
            if (l.scene == Scene.NOBED) for (int i = 0; i < 95; i++) {
                l.foe.nms.setPos(l.x, Y, l.z);
                call(wild("vendetta"), "sample", new Class<?>[]{});
                l.foe.nms.setPos(l.x + 300, Y, l.z);
            }
            if (HIDE) {
                Player p = l.foe.bukkit;
                Location was = p.getLocation();
                l.foe.nms.setPos(8, Y, l.z);
                List<Object> all = new ArrayList<>();
                for (Wolf w : l.wolves) all.add(companion(w));
                call(wild("exile"), "flee", new Class<?>[]{List.class, Player.class, int.class, long.class}, all, p, 6, (long) field(app(), "time"));
                l.foe.nms.setPos(was.getX(), was.getY(), was.getZ());
            }
        }
        if (t == 20) for (int x = -4; x <= 13; x++) for (int z = -5; z <= 5; z++) this.world.removePluginChunkTicket(x, ((int) l.z >> 4) + z, this);
        int out = 0;
        for (Wolf w : l.wolves) {
            if (w.isDead() || !w.isValid()) continue;
            if (!w.isSitting()) out++;
            l.least = Math.min(l.least, w.getHealth() / w.getAttribute(Attribute.MAX_HEALTH).getValue());
            if (TRACE && t % 40 == 0) this.getLogger().info(String.format(Locale.ROOT, "note %s %d wolf %.1f %.1f %s hp %.0f %s owed %d foe %s %s", l.scene, t, w.getX(), w.getZ() - l.z, w.isSitting() ? "sits" : "up", w.getHealth(), doing(w), owed(l),
                l.foe == null ? "-" : Math.round(l.foe.bukkit.getX()) + " " + Math.round(l.foe.bukkit.getZ() - l.z), l.hunted != null ? "chases" : ""));
        }
        l.out = Math.max(l.out, out);
        if (l.foe == null) return;
        this.live(l, t);
        l.foe.bukkit.setHealth(20);
        l.foe.tick();
    }

    private void live(Lane l, int t) throws Exception {
        Player p = l.foe.bukkit;
        if (l.scene == Scene.SLEEP) {
            if (!p.isSleeping()) p.sleep(l.bed, true);
            // Bitten, it wakes up, looks for the wolf for a moment and lies down again.
            return;
        }
        Location at = p.getLocation();
        if (l.bites == 0) l.calm = t;
        // Whoever comes back to the screen needs a second to see what is going on.
        if (l.scene == Scene.DAZED && t - l.calm < 20) {
            nap(l);
            return;
        }
        p.resetIdleDuration();
        if (t % 5 == 0 || l.hunted != null) for (Wolf w : l.wolves) if (!w.isDead() && this.sees(l, w) && (l.hunted == null || l.hunted.isDead() || w.getLocation().distance(at) < l.hunted.getLocation().distance(at) - 2)) l.hunted = w;
        double speed = .2;
        if (l.hunted != null) {
            if (l.hunted.isDead() || l.hunted.getLocation().distance(at) > 40) l.hunted = null;
            else {
                if (p.hasLineOfSight(l.hunted)) l.seen = t;
                if (t - l.seen > 100) l.hunted = null;
            }
        }
        if (l.hunted != null) {
            l.chasing++;
            Location w = l.hunted.getLocation();
            double gap = w.distance(at);
            l.foe.look(w.clone().add(0, .4, 0));
            if (l.scene == Scene.BOW) {
                if (t % 22 == 0 && gap < 40) p.launchProjectile(Arrow.class, w.clone().add(0, .5, 0).toVector().subtract(p.getEyeLocation().toVector()).normalize().multiply(3)).setCritical(true);
                return;
            }
            if (gap < 3 && t % 13 == 0) p.attack(l.hunted);
            l.tx = w.getX();
            l.tz = w.getZ();
            speed = gap < 1.5 ? 0 : .28;
        } else if (l.alarm >= 0 && t < l.alarm - START + 1200 && l.scene == Scene.ROUTINE) {
            // Something is wrong at home.
            l.hurry++;
            l.tx = l.x - 8;
            l.tz = l.z;
            speed = .34;
        } else {
            if (l.alarm >= 0 && t >= l.alarm - START + 1200) l.alarm = -1;
            boolean mine = l.scene == Scene.ROUTINE && (t + l.shift) % 4000 >= 1500;
            if (mine) { l.tx = l.x + 60; l.tz = l.z + 90; }
            else if (l.scene == Scene.ROUTINE || l.scene == Scene.HOME || l.scene == Scene.IDLE || l.scene == Scene.FARM || l.scene == Scene.DAZED || l.scene == Scene.BOW) {
                boolean table = l.scene == Scene.HOME || l.scene == Scene.FARM || l.scene == Scene.ROUTINE && t % 800 < 600;
                if (l.scene == Scene.FARM) { l.tx = l.x - 14; l.tz = l.z - 14; }
                else if (table) { l.tx = l.x + 3; l.tz = l.z - 1; }
                else if (t % 200 == 0) { l.tx = l.x - 8 + 6 * Math.sin(t); l.tz = l.z + 7 * Math.cos(t); }
                double left = Math.hypot(l.tx - at.getX(), l.tz - at.getZ());
                if (left < 1) {
                    if (table) {
                        Block b = l.scene == Scene.FARM ? this.world.getBlockAt((int) l.x - 12, Y, (int) Math.floor(l.z) - 14) : this.world.getBlockAt((int) l.x + 3, Y, (int) Math.floor(l.z) - 3);
                        l.foe.look(b.getLocation().add(.5, .5, .5));
                        if (t % 8 == 0) new org.bukkit.event.player.PlayerInteractEvent(p, org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK, p.getInventory().getItemInMainHand(), b, BlockFace.SOUTH).callEvent();
                    } else if (t % 40 == 0) {
                        double a = t * 1.7;
                        l.foe.look(at.clone().add(9 * Math.cos(a), 1, 9 * Math.sin(a)));
                    }
                }
            }
        }
        double dx = l.tx - at.getX(), dz = l.tz - at.getZ(), left = Math.hypot(dx, dz);
        if (left > .5 && speed > 0) l.foe.place(at.getX() + dx / left * Math.min(left, speed), Y, at.getZ() + dz / left * Math.min(left, speed), true);
        else l.foe.nms.setOnGround(true);
    }

    private void report() throws Exception {
        for (Lane l : this.lanes) {
            boolean raid = switch (l.scene) { case AWAY, ROUTINE, NOBED, SLEEP, ROUGH -> true; default -> false; };
            boolean none = l.scene == Scene.OFFLINE || l.scene == Scene.NEAR || l.scene == Scene.BOW || l.scene == Scene.DOGS;
            boolean ok = l.wrong.isEmpty() && l.dead == 0 && (!raid || !l.killed.isEmpty()) && (l.scene != Scene.DAZED || l.bites > 0) && (!none || l.killed.isEmpty() && l.bites == 0);
            this.getLogger().info(String.format(Locale.ROOT, "PROBE %s %s: killed %d worth %d %s, wrong %s, first at %d, wolves dead %d, least health %.2f, hits %d, bites %d, chased %d, hurried %d, at once %d, owed %d", ok ? "ok" : "FAIL", l.scene,
                l.killed.size(), l.worth, l.killed, l.wrong, l.first, l.dead, l.least, l.hits, l.bites, l.chasing, l.hurry, l.out, owed(l)));
        }
        this.getLogger().info("PROBE " + (this.most <= 25 ? "ok" : "FAIL") + " chunks: at most " + this.most);
        this.getLogger().info("PROBE done");
        Bukkit.shutdown();
    }
}
