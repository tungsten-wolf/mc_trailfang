package probe;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Wolf;
import org.bukkit.entity.Zombie;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * How much wear unbreaking saves on wolf armor, with equipment.unbreaking-as-armor on and off, next to what the game
 * itself saves on a chestplate and on a pickaxe.
 */
public final class WearProbe extends JavaPlugin {
    private static final int HITS = Integer.getInteger("hits", 4000);
    private World world;
    private Zombie dummy;
    private int tick;

    @Override public void onEnable() { Bukkit.getScheduler().runTaskTimer(this, this::step, 60, 1); }

    private static Object app() { return Bukkit.getPluginManager().getPlugin("TrailFang"); }

    private void say(boolean ok, String text, Object... args) {
        this.getLogger().info("PROBE " + (ok ? "ok " : "FAIL ") + String.format(Locale.ROOT, text, args));
    }

    private static ItemStack mineral() throws Exception {
        var f = app().getClass().getDeclaredField("armor");
        f.setAccessible(true);
        Object armor = f.get(app());
        var m = armor.getClass().getDeclaredMethod("createByKey", String.class);
        m.setAccessible(true);
        return (ItemStack) m.invoke(armor, "iron");
    }

    private Wolf wolf(ItemStack gear, int level) {
        if (level > 0) gear.addUnsafeEnchantment(Enchantment.UNBREAKING, level);
        return this.world.spawn(new Location(this.world, .5, -60, .5), Wolf.class, w -> {
            w.setAdult();
            w.setTamed(true);
            w.setOwner(Bukkit.getOfflinePlayer(new UUID(9, 1)));
            w.setSitting(true);
            w.getEquipment().setItem(EquipmentSlot.BODY, gear);
        });
    }

    private static ItemStack worn(Wolf w) { return w.getEquipment().getItem(EquipmentSlot.BODY); }

    private static int loss(ItemStack item) { return item.getItemMeta() instanceof Damageable d ? d.getDamage() : 0; }

    private static void renew(Wolf w) {
        ItemStack item = worn(w);
        item.editMeta(Damageable.class, d -> d.setDamage(0));
        w.getEquipment().setItem(EquipmentSlot.BODY, item, true);
        w.setHealth(w.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH).getValue());
        w.setNoDamageTicks(0);
    }

    /** Wear per hit. A blow is one of the ways the game wears armor down. */
    private double wear(ItemStack gear, int level, DamageType type, double damage) {
        Wolf w = this.wolf(gear, level);
        double sum = 0;
        boolean kept = true;
        for (int i = 0; i < HITS; i++) {
            renew(w);
            w.damage(damage, DamageSource.builder(type).build());
            sum += loss(worn(w));
            kept &= worn(w).getEnchantmentLevel(Enchantment.UNBREAKING) == level;
        }
        if (!kept) this.say(false, "the enchantment of level %d is gone after %s", level, type.getKey().getKey());
        w.remove();
        return sum / HITS;
    }

    /** What the game does to any other item. */
    private double game(Material what, int level) {
        double sum = 0;
        for (int i = 0; i < HITS; i++) {
            ItemStack item = new ItemStack(what);
            if (level > 0) item.addUnsafeEnchantment(Enchantment.UNBREAKING, level);
            sum += loss(item.damage(4, (LivingEntity) this.dummy));
        }
        return sum / HITS / 4;
    }

    private void compare(boolean armor) throws Exception {
        String mode = armor ? "as armor" : "as tool";
        for (int level = 1; level <= 3; level++) {
            double want = this.game(armor ? Material.DIAMOND_CHESTPLATE : Material.DIAMOND_PICKAXE, level);
            this.one(mode, "vanilla, blow of 1", level, want, () -> new ItemStack(Material.WOLF_ARMOR), DamageType.MOB_ATTACK, 1);
            this.one(mode, "vanilla, blow of 7", level, want, () -> new ItemStack(Material.WOLF_ARMOR), DamageType.MOB_ATTACK, 7);
            this.one(mode, "vanilla, thorns", level, want, () -> new ItemStack(Material.WOLF_ARMOR), DamageType.THORNS, 3);
            this.one(mode, "iron, blow of 9", level, want, WearProbe::mineral, DamageType.MOB_ATTACK, 9);
        }
        Wolf w = this.wolf(new ItemStack(Material.WOLF_ARMOR), 3);
        double health = w.getHealth();
        w.damage(2, DamageSource.builder(DamageType.MAGIC).build());
        this.say(loss(worn(w)) == 0 && w.getHealth() < health && worn(w).getEnchantmentLevel(Enchantment.UNBREAKING) == 3, "%s: magic goes past the armor and leaves it as it was", mode);
        int blows = 0;
        while (!worn(w).isEmpty() && blows++ < 500) {
            w.setNoDamageTicks(0);
            w.damage(5, DamageSource.builder(DamageType.MOB_ATTACK).build());
        }
        double most = 64 / 5. / this.game(armor ? Material.DIAMOND_CHESTPLATE : Material.DIAMOND_PICKAXE, 3);
        this.say(worn(w).isEmpty() && !w.isDead() && blows > most * .5 && blows < most * 1.9, "%s: unbreaking 3 breaks after %d blows of 5, about %.0f expected", mode, blows, most);
        w.remove();
    }

    private interface Gear { ItemStack make() throws Exception; }

    private void one(String mode, String name, int level, double want, Gear gear, DamageType type, double damage) throws Exception {
        double bare = this.wear(gear.make(), 0, type, damage), share = this.wear(gear.make(), level, type, damage) / bare;
        this.say(bare > 0 && Math.abs(share - want) < .035, "%s, unbreaking %d, %s: %.3f of the wear is left, the game's own item %.3f (%.2f per hit without)", mode, level, name, share, want, bare);
    }

    private void set(boolean armor) throws Exception {
        Path file = Path.of("plugins/TrailFang/config.yml");
        String text = Files.readString(file);
        Files.writeString(file, text.replaceAll("unbreaking-as-armor: \\w+", "unbreaking-as-armor: " + armor));
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "tf reload");
    }

    private void step() {
        try {
            if (++this.tick == 1) {
                this.world = Bukkit.getWorlds().getFirst();
                this.dummy = this.world.spawn(new Location(this.world, 6, -60, 6), Zombie.class, z -> z.setAI(false));
            }
            if (this.tick == 20) this.compare(true);
            if (this.tick == 22) this.set(false);
            if (this.tick == 30) this.compare(false);
            if (this.tick == 32) this.set(true);
            if (this.tick < 40) return;
            this.one("as armor again", "vanilla, blow of 7", 3, this.game(Material.DIAMOND_CHESTPLATE, 3), () -> new ItemStack(Material.WOLF_ARMOR), DamageType.MOB_ATTACK, 7);
        } catch (Throwable e) {
            this.getLogger().log(java.util.logging.Level.SEVERE, "PROBE FAIL", e);
        }
        this.getLogger().info("PROBE done");
        Bukkit.shutdown();
    }
}
