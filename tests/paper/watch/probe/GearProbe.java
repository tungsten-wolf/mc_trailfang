package probe;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Wolf;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/** Strikes wolves in different gear until they die and compares the number of blows with what TrailFang expects. */
public final class GearProbe extends JavaPlugin {
    private static final int Y = -60;
    private final List<Case> cases = new ArrayList<>();
    private World world;
    private Fake foe;
    private int tick;

    private static final class Case {
        final String name;
        final Wolf wolf;
        double expected, bite;
        int blows;

        Case(String name, Wolf wolf) { this.name = name; this.wolf = wolf; }
    }

    @Override public void onEnable() { Bukkit.getScheduler().runTaskTimer(this, this::step, 60, 1); }

    private static Object field(Object of, String name) throws Exception {
        var f = of.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(of);
    }

    private static Object call(Class<?> type, Object on, String name, Object... args) throws Exception {
        for (var m : type.getDeclaredMethods()) {
            if (!m.getName().equals(name) || m.getParameterCount() != args.length) continue;
            boolean fits = true;
            for (int i = 0; i < args.length; i++) if (args[i] != null && !m.getParameterTypes()[i].isPrimitive() && !m.getParameterTypes()[i].isInstance(args[i])) fits = false;
            if (!fits) continue;
            m.setAccessible(true);
            return m.invoke(on, args);
        }
        throw new NoSuchMethodException(name);
    }

    private static Object app() { return Bukkit.getPluginManager().getPlugin("TrailFang"); }

    private static Class<?> might() throws Exception { return Class.forName("dev.trailfang.Might", true, app().getClass().getClassLoader()); }

    private void add(String name, ItemStack gear, Map<Enchantment, Integer> enchantments) {
        if (gear != null) enchantments.forEach(gear::addUnsafeEnchantment);
        this.cases.add(new Case(name, this.world.spawn(new Location(this.world, .5 + 4 * this.cases.size(), Y, .5), Wolf.class, w -> {
            w.setAdult();
            w.setTamed(true);
            w.setOwner(Bukkit.getOfflinePlayer(new UUID(9, this.cases.size() + 1)));
            w.setHealth(w.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH).getValue());
            w.setSitting(true);
            if (gear != null) w.getEquipment().setItem(EquipmentSlot.BODY, gear);
        })));
    }

    private static ItemStack mineral(String tier) throws Exception {
        Object armor = field(app(), "armor");
        return (ItemStack) call(armor.getClass(), armor, "createByKey", tier);
    }

    /** Unbreaking is a matter of luck. */
    private static boolean ok(Case c) {
        double luck = c.name.contains("unbreaking") ? .35 : 0;
        return c.wolf.isDead() && c.blows >= c.expected * (1 - luck) - .01 && c.blows <= c.expected * (1.05 + luck) + 1;
    }

    private void step() {
        try {
            if (++this.tick == 1) {
                this.world = Bukkit.getWorlds().getFirst();
                this.world.setDifficulty(Difficulty.EASY);
                this.world.setGameRule(org.bukkit.GameRules.SPAWN_MOBS, false);
                this.foe = new Fake(new UUID(8, 3), "Knight", this.world, 0, Y, 30);
                ItemStack sword = new ItemStack(Material.DIAMOND_SWORD);
                sword.addEnchantment(Enchantment.SHARPNESS, 3);
                this.foe.bukkit.getInventory().setItemInMainHand(sword);
            }
            if (this.tick == 20) {
                this.add("bare", null, Map.of());
                this.add("iron", mineral("iron"), Map.of());
                this.add("iron, protection 4", mineral("iron"), Map.of(Enchantment.PROTECTION, 4));
                this.add("turtle", mineral("turtle"), Map.of());
                this.add("netherite, protection 4", mineral("netherite"), Map.of(Enchantment.PROTECTION, 4));
                this.add("vanilla", new ItemStack(Material.WOLF_ARMOR), Map.of());
                this.add("vanilla, protection 4", new ItemStack(Material.WOLF_ARMOR), Map.of(Enchantment.PROTECTION, 4));
                this.add("vanilla, unbreaking 3", new ItemStack(Material.WOLF_ARMOR), Map.of(Enchantment.UNBREAKING, 3));
            }
            this.foe.tick();
            if (this.tick < 60) return;
            Object held = call(might(), null, "held", this.foe.bukkit);
            double raw = (double) call(held.getClass(), held, "raw");
            boolean alive = false;
            for (Case c : this.cases) {
                if (c.wolf.isDead()) continue;
                if (this.tick == 60) {
                    Object body = call(might(), null, "body", ((Map<?, ?>) field(app(), "pets")).get(c.wolf.getUniqueId()));
                    c.expected = (double) call(body.getClass(), body, "lasts", held, null);
                    c.bite = (double) call(body.getClass(), body, "bite");
                }
                c.wolf.setNoDamageTicks(0);
                c.blows++;
                c.wolf.damage(raw, this.foe.bukkit);
                alive |= !c.wolf.isDead();
            }
            if (alive && this.tick < 400) return;
            for (Case c : this.cases) this.getLogger().info(String.format(Locale.ROOT, "PROBE %s %s: expected %.2f blows of %.1f, took %d, bite %.1f",
                ok(c) ? "ok" : "FAIL", c.name, c.expected, raw, c.blows, c.bite));
        } catch (Throwable e) {
            this.getLogger().log(java.util.logging.Level.SEVERE, "PROBE FAIL", e);
        }
        this.getLogger().info("PROBE done");
        Bukkit.shutdown();
    }
}
