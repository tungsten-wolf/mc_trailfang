package probe;

import java.util.ArrayList;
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
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

/** Wild guards that run from an enemy in less simple places, and that make peace again. -Dscenes=ARCHER,CAVE,... picks the scenes. */
public final class HideProbe extends JavaPlugin implements org.bukkit.event.Listener {
    private static final int Y = -60, START = 100, GAP = 480, LAST = Integer.getInteger("last", 1600);
    private static final boolean TRACE = Boolean.getBoolean("trace");

    /**
     * ARCHER: the enemy shoots from a pillar that no wolf gets on. CAVE: a low hall with many walls. NETHER: the Nether as it is.
     * FEED: the enemy brings food to those in hiding. TRUST: the owner trusts the enemy while they hide.
     */
    private enum Scene { ARCHER, CAVE, NETHER, FEED, TRUST }

    private static final class Lane {
        final Scene scene;
        final double z;
        final UUID owner, id;
        final List<Wolf> wolves = new ArrayList<>();
        final List<Location> seats = new ArrayList<>();
        World world;
        double y = Y;
        Fake foe, boss;
        int dead, hid = -1, back = -1, fed, shots;
        double far;

        Lane(Scene scene, double z) { this.scene = scene; this.z = z; this.owner = new UUID(9, (long) z); this.id = new UUID(8, (long) z); }
    }

    private final List<Lane> lanes = new ArrayList<>();
    private Fake somebody;
    private int tick;

    @Override public void onLoad() { Config.write("personality.wild.enabled", true, "personality.wild.max-loaded-chunks", 81, "personality.wild.max-pack", 8); }

    @Override public void onEnable() {
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getServerTickManager().setTickRate(Integer.getInteger("rate", 400));
        Bukkit.getScheduler().runTaskTimer(this, this::step, 60, 1);
    }

    private void step() {
        try {
            if (++this.tick == 1) {
                for (World w : Bukkit.getWorlds()) {
                    w.setDifficulty(Difficulty.EASY);
                    w.setViewDistance(6);
                    w.setSimulationDistance(6);
                    w.setGameRule(org.bukkit.GameRules.SPAWN_MOBS, false);
                }
                for (String s : System.getProperty("scenes", "ARCHER,CAVE,NETHER,FEED,TRUST").split(",")) {
                    Lane l = new Lane(Scene.valueOf(s), this.lanes.size() * GAP + 8.5);
                    l.world = l.scene == Scene.NETHER ? Bukkit.getWorlds().stream().filter(World::hasCeiling).findFirst().orElseThrow() : Bukkit.getWorlds().getFirst();
                    this.lanes.add(l);
                    for (int x = -6; x <= 6; x++) for (int z = -6; z <= 6; z++) l.world.getChunkAt(x, ((int) l.z >> 4) + z).addPluginChunkTicket(this);
                }
                this.somebody = new Fake(new UUID(6, 1), "Somebody", Bukkit.getWorlds().getFirst(), -3000, Y, 0);
            }
            if (this.tick == 40) for (Lane l : this.lanes) this.build(l);
            this.somebody.tick();
            if (this.tick >= START) for (Lane l : this.lanes) this.play(l, this.tick - START);
            if (this.tick == START + LAST) this.report();
        } catch (Throwable e) {
            this.getLogger().log(java.util.logging.Level.SEVERE, "PROBE FAIL", e);
            Bukkit.shutdown();
        }
    }

    private static boolean room(World w, int x, int y, int z) {
        return w.getBlockAt(x, y - 1, z).getType().isSolid() && w.getBlockAt(x, y, z).isEmpty() && w.getBlockAt(x, y + 1, z).isEmpty() && w.getBlockAt(x, y + 2, z).isEmpty();
    }

    private void build(Lane l) throws Exception {
        int x0 = 0, z0 = (int) Math.floor(l.z);
        if (l.scene == Scene.NETHER) {
            // Solid ground of six by six, somewhere in the middle.
            search: for (int r = 0; r < 90; r += 3) for (int x = -r; x <= r; x += 3) for (int z = z0 - r; z <= z0 + r; z += 3) for (int y = 33; y < 110; y++) {
                boolean good = true;
                for (int i = -5; i <= 3 && good; i++) for (int k = 0; k < 3 && good; k++) good = room(l.world, x + i, y, z + k);
                if (good) { x0 = x; z0 = z; l.y = y; break search; }
            }
            if (l.y == Y) throw new IllegalStateException("no ground");
        }
        for (LivingEntity e : l.world.getNearbyLivingEntities(new Location(l.world, x0, l.y, z0), 90)) if (!(e instanceof Player)) e.remove();
        if (l.scene == Scene.CAVE) {
            Random dice = new Random(Integer.getInteger("seed", 7));
            for (int x = -12; x <= 60; x++) for (int z = z0 - 30; z <= z0 + 30; z++) {
                boolean edge = x == -12 || x == 60 || z == z0 - 30 || z == z0 + 30;
                l.world.getBlockAt(x, Y + 4, z).setType(Material.STONE);
                l.world.getBlockAt(x, Y + 5, z).setType(Material.STONE);
                boolean pillar = edge || (x < -6 || x > 6 || Math.abs(z - z0) > 5) && dice.nextInt(9) == 0;
                for (int y = 0; pillar && y < 4; y++) l.world.getBlockAt(x, Y + y, z).setType(Material.STONE);
            }
        }
        for (int i = 0; i < 4; i++) {
            Location seat = new Location(l.world, x0 + .5 + 2 * (i % 2), l.y, z0 + .5 + 2 * (i / 2), -90, 0);
            l.seats.add(seat);
            l.wolves.add(l.world.spawn(seat, Wolf.class, w -> {
                w.setAdult();
                w.setTamed(true);
                w.setOwner(Bukkit.getOfflinePlayer(l.owner));
                w.setHealth(w.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH).getValue());
                w.setSitting(true);
                w.getPersistentDataContainer().set(new NamespacedKey("trailfang", "sit_level"), PersistentDataType.INTEGER, 2);
            }));
        }
        double fx = x0 - 5, fy = l.y;
        if (l.scene == Scene.ARCHER) {
            fx = x0 - 14.5;
            fy = l.y + 6;
            for (int y = 0; y < 6; y++) l.world.getBlockAt(x0 - 15, (int) l.y + y, z0).setType(Material.STONE);
        } else if (l.scene == Scene.FEED || l.scene == Scene.TRUST) fx = x0 - 300;
        l.foe = new Fake(l.id, "Knight" + this.lanes.indexOf(l), l.world, fx, fy, z0 + .5);
        var kit = l.foe.bukkit.getInventory();
        var sword = new ItemStack(l.scene == Scene.ARCHER ? Material.BOW : l.scene == Scene.FEED ? Material.COOKED_BEEF : Material.NETHERITE_SWORD, l.scene == Scene.FEED ? 64 : 1);
        if (sword.getType() == Material.NETHERITE_SWORD) sword.addEnchantment(Enchantment.SHARPNESS, 5);
        kit.setItemInMainHand(sword);
        EquipmentSlot[] slots = {EquipmentSlot.FEET, EquipmentSlot.LEGS, EquipmentSlot.CHEST, EquipmentSlot.HEAD};
        String[] plates = {"BOOTS", "LEGGINGS", "CHESTPLATE", "HELMET"};
        for (int i = 0; i < 4; i++) {
            ItemStack a = new ItemStack(Material.valueOf("NETHERITE_" + plates[i]));
            a.addEnchantment(Enchantment.PROTECTION, 4);
            kit.setItem(slots[i], a);
        }
        if (l.scene == Scene.TRUST) l.boss = new Fake(l.owner, "Boss", l.world, -400, Y, l.z);
    }

    // -------------------------------------------------------------- TrailFang from inside

    private static Object field(Object of, String name) throws Exception {
        var f = of.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(of);
    }

    private static org.bukkit.plugin.Plugin app() { return Bukkit.getPluginManager().getPlugin("TrailFang"); }

    private static Object companion(Wolf w) throws Exception { return ((Map<?, ?>) field(app(), "pets")).get(w.getUniqueId()); }

    private static String doing(Wolf w) throws Exception {
        Object c = companion(w), errand = c == null ? null : field(c, "errand"), place = errand == null ? null : field(errand, "place");
        String more = "";
        if (Boolean.getBoolean("deep") && errand != null && place != null) {
            var free = c.getClass().getDeclaredMethod("free");
            free.setAccessible(true);
            Object motion = field(c, "motion");
            var air = motion.getClass().getDeclaredMethod("airborne");
            air.setAccessible(true);
            var way = w.getPathfinder().findPath((Location) place);
            more = " free " + free.invoke(c) + " escape " + field(c, "escape") + " air " + air.invoke(motion) + " lost " + field(errand, "lost") + " turns " + field(errand, "turns") + " then " + (field(errand, "then") != null)
                + " way " + (way == null || way.getFinalPoint() == null ? "none" : way.getFinalPoint().toVector().toBlockVector() + " " + way.getPoints().size()) + " on " + w.getLocation().getBlock().getType() + "/" + w.getLocation().add(0, -.5, 0).getBlock().getType() + " paused " + field(c, "paused");
        }
        return Bukkit.getMobGoals().getRunningGoals(w).stream().map(g -> g.getKey().getNamespacedKey().getKey()).toList() + (w.getPathfinder().hasPath() ? " path" : "") + (place == null ? "" : " to " + ((Location) place).toVector().toBlockVector()) + more;
    }

    private static boolean hides(Wolf w) throws Exception { Object c = companion(w); return c != null && field(c, "exile") != null; }

    private static void hostile(Wolf w, Fake f) throws Exception {
        Object c = companion(w);
        var foe = c.getClass().getDeclaredMethod("makeHostile", UUID.class);
        foe.setAccessible(true);
        foe.invoke(c, f.bukkit.getUniqueId());
    }

    @org.bukkit.event.EventHandler public void death(org.bukkit.event.entity.EntityDeathEvent e) {
        for (Lane l : this.lanes) if (e.getEntity() instanceof Wolf w && l.wolves.contains(w)) l.dead++;
    }

    // -------------------------------------------------------------- scenes

    private void play(Lane l, int t) throws Exception {
        Player p = l.foe.bukkit;
        List<Wolf> alive = l.wolves.stream().filter(w -> !w.isDead() && w.isValid()).toList();
        if (l.boss != null) l.boss.tick();
        if (alive.isEmpty()) return;
        boolean all = true;
        for (Wolf w : alive) all &= hides(w);
        if (all && l.hid < 0) l.hid = t;
        if (l.hid >= 0) l.far = Math.max(l.far, alive.stream().mapToDouble(w -> w.getLocation().distance(l.seats.getFirst())).min().orElse(0));
        if (TRACE && t % 20 == 0) for (Wolf w : alive) this.getLogger().info(String.format(Locale.ROOT, "note %s %d wolf %.1f %.1f %.1f %s hp %.0f %s target %s", l.scene, t, w.getX(), w.getY() - l.y, w.getZ() - l.seats.getFirst().getZ(), w.isSitting() ? "sits" : "up", w.getHealth(), hides(w) ? "hides" : "", (w.getTarget() == null ? "-" : w.getTarget().getName()) + " " + doing(w) + " foe " + Math.round(p.getX() - l.seats.getFirst().getX()) + " " + Math.round(p.getY() - l.y) + " " + Math.round(p.getZ() - l.seats.getFirst().getZ())));
        switch (l.scene) {
            case ARCHER -> {
                Wolf at = alive.stream().min(java.util.Comparator.comparingDouble(w -> w.getLocation().distance(p.getLocation()))).orElseThrow();
                if (t >= 20 && t % 22 == 0 && at.getLocation().distance(p.getLocation()) < 60 && p.hasLineOfSight(at)) {
                    var way = at.getLocation().add(at.getVelocity().multiply(8)).add(0, .5, 0).toVector().subtract(p.getEyeLocation().toVector());
                    l.foe.look(at.getLocation());
                    Arrow a = p.launchProjectile(Arrow.class, way.normalize().multiply(3).add(new org.bukkit.util.Vector(0, .0083 * at.getLocation().distance(p.getEyeLocation()), 0)));
                    a.setCritical(true);
                    a.setDamage(5);
                    l.shots++;
                }
            }
            case CAVE, NETHER -> {
                if (t == 20) for (Wolf w : alive) hostile(w, l.foe);
                if (t == 60) l.wolves.getFirst().damage(1000, p);
                if (t > 60 && t < 460) {
                    Wolf at = alive.stream().min(java.util.Comparator.comparingDouble(w -> w.getLocation().distance(p.getLocation()))).orElseThrow();
                    double dx = at.getX() - p.getX(), dz = at.getZ() - p.getZ(), gap = Math.hypot(dx, dz);
                    double x = p.getX() + dx / gap * .28, z = p.getZ() + dz / gap * .28;
                    // Goes where a wolf could go.
                    int y = (int) Math.floor(p.getY());
                    for (int up : new int[]{0, 1, -1, -2, -3}) if (gap > 1.5 && room(l.world, (int) Math.floor(x), y + up, (int) Math.floor(z))) {
                        l.foe.place(x, y + up, z, true);
                        break;
                    }
                    l.foe.look(at.getLocation());
                    if (gap < 3 && t % 13 == 0 && p.hasLineOfSight(at)) p.attack(at);
                }
                if (t == 460) l.foe.nms.setPos(l.seats.getFirst().getX() - 5, l.y, l.seats.getFirst().getZ());
            }
            case FEED, TRUST -> {
                if (t == 0) {
                    List<Object> pack = new ArrayList<>();
                    for (Wolf w : alive) pack.add(companion(w));
                    Object exile = field(field(app(), "wild"), "exile");
                    var flee = exile.getClass().getDeclaredMethod("flee", List.class, Player.class, int.class, long.class);
                    flee.setAccessible(true);
                    l.foe.nms.setPos(-8, Y, l.z);
                    flee.invoke(exile, pack, p, 6, (long) field(app(), "time"));
                    l.foe.nms.setPos(-300, Y, l.z);
                }
                boolean seated = alive.stream().allMatch(Wolf::isSitting);
                if (l.scene == Scene.TRUST) {
                    if (t == 500) this.getLogger().info("note trust " + Bukkit.dispatchCommand(l.boss.bukkit, "tf trust " + p.getName()));
                } else if (t > 500 && l.back < 0) {
                    Wolf w = alive.getFirst();
                    if (seated || w.getLocation().distance(p.getLocation()) < 3) {
                        // Slowly, with food in the hand.
                        l.foe.bukkit.setSneaking(true);
                        if (w.getLocation().distance(p.getLocation()) > 3 && t % 40 == 0) l.foe.nms.setPos(w.getX() - 2, Y, w.getZ());
                        l.foe.look(w.getLocation());
                        if (t % 40 == 0 && hides(w)) { l.foe.click(w, net.minecraft.world.InteractionHand.MAIN_HAND); l.fed = 64 - p.getInventory().getItemInMainHand().getAmount(); }
                    }
                }
                if (t > 500 && l.back < 0 && !alive.stream().anyMatch(w -> { try { return hides(w); } catch (Exception e) { return true; } })
                    && alive.stream().allMatch(w -> w.isSitting() && l.seats.stream().anyMatch(s -> s.distance(w.getLocation()) < 1.5))) l.back = t;
            }
        }
        p.setHealth(20);
        l.foe.tick();
    }

    private void report() throws Exception {
        for (Lane l : this.lanes) {
            boolean ok = switch (l.scene) {
                case ARCHER -> l.hid > 0 && l.dead <= 1 && l.far > 24;
                case CAVE, NETHER -> l.hid > 0 && l.dead <= 2 && l.far > 12;
                case FEED, TRUST -> l.back > 0 && l.dead == 0;
            };
            this.getLogger().info(String.format(Locale.ROOT, "PROBE %s %s: hid at %d, dead %d of 4, went %.1f away, back at %d, fed %d, shots %d, at y %.0f", ok ? "ok" : "FAIL", l.scene, l.hid, l.dead, l.far, l.back, l.fed, l.shots, l.y));
        }
        this.getLogger().info("PROBE done");
        Bukkit.shutdown();
    }
}
