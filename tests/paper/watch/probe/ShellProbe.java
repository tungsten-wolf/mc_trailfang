package probe;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Drowned;
import org.bukkit.entity.Wolf;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/** Turtle scute armor next to no armor, with and without Depth Strider III and Respiration III. One pool for each wolf. */
public final class ShellProbe extends JavaPlugin {
    private static final int LENGTH = 76, DEPTH = 12, FLOOR = 100, TOP = FLOOR + DEPTH;
    private int failed;

    private final class Lane {
        final String name;
        final int z;
        final Fake owner;
        Wolf wolf;
        Drowned foe;
        Location last;
        final List<Double> steps = new ArrayList<>();
        double fastest, gap, widest, nearest;
        int choking = -1, under;
        int air = 300, bitten = -1, reached = -1;
        double health;

        Lane(String name, int row, World world) throws Exception {
            this.name = name;
            this.z = row * 14;
            for (int x = -4; x <= LENGTH; x++) for (int dz = -4; dz <= 4; dz++) for (int y = FLOOR; y <= TOP; y++) {
                boolean wall = x == -4 || x == LENGTH || Math.abs(dz) == 4 || y == FLOOR;
                world.getBlockAt(x, y, this.z + dz).setType(wall ? Material.STONE : Material.WATER, false);
            }
            this.owner = new Fake(new UUID(7, row + 1), "Swimmer" + row, world, 1, TOP + .3, this.z + .5);
        }

        void spawn(double x, double y) throws Exception {
            if (this.wolf != null) this.wolf.remove();
            ItemStack gear = gear(this.name);
            this.wolf = this.owner.bukkit.getWorld().spawn(new Location(this.owner.bukkit.getWorld(), x, y, this.z + .5), Wolf.class, w -> {
                w.setAdult();
                w.setTamed(true);
                w.setOwner(this.owner.bukkit);
                if (gear != null) w.getEquipment().setItem(EquipmentSlot.BODY, gear);
            });
            this.last = null;
            this.steps.clear();
            this.fastest = this.widest = 0;
        }

        /** The best average over one second, in blocks a second. */
        void pace() {
            Location now = this.wolf.getLocation();
            if (this.last != null) this.steps.add(now.distance(this.last));
            this.last = now;
            int n = this.steps.size();
            if (n >= 20 && this.steps.subList(n - 20, n).stream().allMatch(s -> s < 1.5))
                this.fastest = Math.max(this.fastest, this.steps.subList(n - 20, n).stream().mapToDouble(Double::doubleValue).sum());
            this.gap = now.distance(this.owner.bukkit.getLocation());
            this.widest = Math.max(this.widest, this.gap);
        }
    }

    private final List<Lane> lanes = new ArrayList<>();
    private int tick;

    private static ItemStack gear(String name) throws Exception {
        if (name.equals("bare")) return null;
        Object app = Bukkit.getPluginManager().getPlugin("TrailFang");
        var f = app.getClass().getDeclaredField("armor");
        f.setAccessible(true);
        var m = f.get(app).getClass().getDeclaredMethod("createByKey", String.class);
        m.setAccessible(true);
        ItemStack item = (ItemStack) m.invoke(f.get(app), name.startsWith("turtle") ? "turtle" : "iron");
        if (name.endsWith("enchanted")) {
            item.addUnsafeEnchantment(Enchantment.DEPTH_STRIDER, 3);
            item.addUnsafeEnchantment(Enchantment.RESPIRATION, 3);
        }
        return item;
    }

    private void check(boolean good, String what) {
        if (!good) this.failed++;
        this.getLogger().info("PROBE " + (good ? "ok   " : "FAIL ") + what);
    }


    @Override public void onEnable() { Bukkit.getScheduler().runTaskTimer(this, this::step, 40, 1); }

    private void step() {
        try {
            run(++this.tick);
        } catch (Throwable t) {
            t.printStackTrace();
            check(false, "exception " + t);
            finish();
        }
    }

    private void finish() {
        this.getLogger().info("PROBE done: " + this.failed + " failed");
        this.tick = Integer.MIN_VALUE;
        Bukkit.shutdown();
    }

    private void run(int t) throws Exception {
        if (t < 0) return;
        if (t == 1) {
            World world = Bukkit.getWorlds().getFirst();
            world.setDifficulty(Difficulty.EASY);
            world.setGameRule(org.bukkit.GameRules.SPAWN_MOBS, false);
            String[] names = {"bare", "iron enchanted", "turtle", "turtle enchanted"};
            for (int i = 0; i < names.length; i++) this.lanes.add(new Lane(names[i], i, world));
        }
        for (Lane l : this.lanes) {
            l.owner.tick();
            l.owner.bukkit.setRemainingAir(300);
            l.owner.bukkit.setHealth(20);
        }
        // 1. Following an owner who swims away on the surface, 5.6 blocks a second for 60 blocks.
        if (t == 20) for (Lane l : this.lanes) l.spawn(2, TOP);
        if (t > 60 && t <= 420) for (Lane l : this.lanes) {
            l.owner.place(1 + Math.min(64, (t - 60) * .28), TOP + .3, l.z + .5, false);
            l.pace();
            if (l.reached < 0 && t > 290 && l.gap < 6) l.reached = t - 60;
        }
        if (t == 420) {
            for (Lane l : this.lanes) report(l, "surface");
            check(cruise(2) > cruise(0) && cruise(2) < cruise(0) * 1.2, "turtle scute swims a little faster than no armor");
            check(cruise(3) > cruise(2) * 1.1 && cruise(3) > cruise(1) * .9, "and Depth Strider III works on it");
        }
        // 2. The owner dives, swims a little along the bottom and stays there.
        if (t == 430) for (Lane l : this.lanes) { l.owner.place(1, TOP + .3, l.z + .5, false); l.spawn(2, TOP); l.reached = -1; l.air = 300; l.nearest = 99; }
        if (t > 470 && t <= 1100) for (Lane l : this.lanes) {
            int s = t - 470;
            double y = Math.max(FLOOR + 2, TOP - s * .15), x = 3 + Math.min(8, Math.max(0, s - 100) * .1);
            l.owner.nms.setSwimming(true);
            l.owner.place(x, y, l.z + .5, false);
            l.pace();
            l.air = Math.min(l.air, l.wolf.getRemainingAir());
            if (y <= FLOOR + 2 && l.reached < 0 && l.gap < 4) l.reached = s;
            if (l.wolf.isUnderWater()) l.under++;
        }
        if (t == 1100) {
            for (Lane l : this.lanes) report(l, "bottom");
            for (Lane l : this.lanes.subList(2, 4)) {
                check(l.reached > 0, l.name + " reaches its owner on the bottom");
                check(l.wolf.getHealth() >= l.wolf.getAttribute(Attribute.MAX_HEALTH).getValue(), l.name + " comes up in time, health " + l.wolf.getHealth());
            }
        }
        // 3. A drowned on the bottom, the owner up on the edge.
        if (t == 1110) for (Lane l : this.lanes) {
            l.owner.place(3, TOP + 1, l.z + 4.5, true);
            l.spawn(6, TOP);
            l.foe = l.wolf.getWorld().spawn(new Location(l.wolf.getWorld(), 9.5, FLOOR + 2, l.z + .5), Drowned.class, d -> { d.setAI(false); d.setAdult(); d.setGravity(false); });
        }
        if (t > 1150 && t <= 1650) for (Lane l : this.lanes) {
            if (l.foe.isDead()) { if (l.health >= 0) { l.health = -(t - 1150); } continue; }
            if (t == 1160) l.owner.bukkit.attack(l.foe); // The wolf helps its owner.
            if (l.bitten < 0 && l.foe.getLastDamageCause() instanceof org.bukkit.event.entity.EntityDamageByEntityEvent e && e.getDamager() == l.wolf) l.bitten = t - 1150;
        }
        if (t == 1650) {
            for (Lane l : this.lanes) this.getLogger().info("PROBE data drowned " + l.name + ": first bite tick " + l.bitten + ", dead tick " + (l.health < 0 ? (int) -l.health : -1));
            check(this.lanes.get(2).foe.isDead(), "turtle scute wolf kills a drowned on the bottom");
        }
        // 4. Held under for a minute. Taking the armor off ends it.
        if (t == 1660) for (Lane l : this.lanes) {
            l.owner.place(3, TOP + 1, l.z + 4.5, true);
            l.spawn(30.5, TOP);
            l.wolf.teleport(new Location(l.wolf.getWorld(), 30.5, TOP + 1, l.z + 4.5));
            for (int x = 29; x <= 31; x++) for (int dz = -1; dz <= 1; dz++) for (int y = FLOOR + 1; y <= FLOOR + 5; y++)
                if (x != 30 || dz != 0 || y == FLOOR + 5) l.wolf.getWorld().getBlockAt(x, y, l.z + dz).setType(Material.GLASS, false);
            l.wolf.setSitting(true);
            l.wolf.setAI(false);
        }
        if (t == 1700) for (Lane l : this.lanes) l.wolf.teleport(new Location(l.wolf.getWorld(), 30.5, FLOOR + 2, l.z + .5));
        if (t > 1700 && t <= 2300) for (Lane l : this.lanes) if (l.choking < 0 && l.wolf.getRemainingAir() < 300) l.choking = t - 1700;
        if (t == 2300) {
            for (Lane l : this.lanes) this.getLogger().info("PROBE data held " + l.name + ": breath runs down from tick " + l.choking + ", air " + l.wolf.getRemainingAir() + ", health " + l.wolf.getHealth() + (l.wolf.isDead() ? ", dead" : ""));
            int from = this.lanes.get(2).choking;
            check(this.lanes.get(0).choking < 10 && from >= 180 && from <= 205, "turtle scute gives the 10 seconds of a turtle helmet, " + from + " ticks");
            check(this.lanes.get(3).wolf.getRemainingAir() > this.lanes.get(2).wolf.getRemainingAir(), "and Respiration III works on it");
            finish();
        }
    }

    /** Blocks a second between the third and the tenth second of the chase, when nobody has caught up yet. A burst does not count. */
    private double cruise(int lane) { return cruise(this.lanes.get(lane)); }
    private static double cruise(Lane l) { return l.steps.size() < 200 ? 0 : l.steps.subList(60, 200).stream().mapToDouble(Double::doubleValue).sum() / 7; }

    private void report(Lane l, String scene) {
        this.getLogger().info(String.format("PROBE data %s %s: cruise %.2f, fastest second %.2f, widest gap %.1f, gap at the end %.1f, close again tick %d, least air %d, ticks under water %d", scene, l.name, cruise(l), l.fastest, l.widest, l.gap, l.reached, l.air, l.under));
    }
}
