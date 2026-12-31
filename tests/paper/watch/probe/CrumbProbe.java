package probe;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.InteractionHand;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Cow;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Wolf;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.plugin.java.JavaPlugin;

/** Crumbs of food may reach the owner's client only while the wolf eats. */
public final class CrumbProbe extends JavaPlugin {
    private static final int Y = 101;
    private World world;
    private Fake owner;
    private Wolf wolf;
    private int tick;

    @Override public void onEnable() { Bukkit.getScheduler().runTaskTimer(this, this::step, 60, 1); }

    private void step() {
        try {
            this.tick++;
            if (this.tick == 1) this.build();
            this.owner.tick();
            switch (this.tick) {
                case 40 -> this.sneak(new ItemStack(Material.COOKED_BEEF, 8));
                case 45 -> this.crumbs("sneaking with food in hand", false);
                case 46 -> this.click();
                case 50 -> { this.check("the wolf took the food", this.food() == 1); this.crumbs("putting food into the bag", false); }
                case 110 -> this.sneak(null);
                case 115 -> this.crumbs("sneaking empty-handed next to a full bag", false);
                case 116 -> this.click();
                case 120 -> { this.check("the food came back", this.food() == 0); this.crumbs("taking food out of the bag", false); }
                case 121 -> this.kill();
                case 125 -> { this.check("the hunter kept the meat", this.food() > 0); this.crumbs("putting a kill into the bag", false); }
                case 130 -> { this.owner.crumbs.clear(); this.wolf.setHealth(this.wolf.getHealth() - 12); }
                case 160 -> { this.check("the hurt wolf ate", this.owner.heard.contains("entity.generic.eat")); this.crumbs("eating", true); }
                case 170 -> {
                    ItemStack armor = new ItemStack(Material.WOLF_ARMOR);
                    armor.editMeta(Damageable.class, m -> m.setDamage(20));
                    this.wolf.getEquipment().setItem(EquipmentSlot.BODY, armor);
                }
                case 180 -> { this.wolf.setHealth(20); this.owner.crumbs.clear(); this.sneak(new ItemStack(Material.ARMADILLO_SCUTE, 2)); }
                case 185 -> {
                    this.check("sneaking with scutes still shows the damaged armor " + this.owner.crumbs, this.owner.crumbs.stream().anyMatch(s -> s.contains("scute")));
                    this.getLogger().info("PROBE done");
                    Bukkit.shutdown();
                }
                default -> { }
            }
        } catch (Exception e) {
            this.getLogger().log(java.util.logging.Level.SEVERE, "PROBE FAIL", e);
            Bukkit.shutdown();
        }
    }

    private void build() throws Exception {
        this.world = Bukkit.getWorlds().getFirst();
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) this.world.getChunkAt(x, z).addPluginChunkTicket(this);
        for (int x = -10; x <= 10; x++) for (int z = -10; z <= 10; z++) this.world.getBlockAt(x, Y - 1, z).setType(Material.STONE, false);
        this.owner = new Fake(new UUID(9, 1), "Owner", this.world, .5, Y, .5);
        this.wolf = this.world.spawn(new Location(this.world, 2.5, Y, .5), Wolf.class, w -> {
            w.setAdult();
            w.setTamed(true);
            w.setOwner(this.owner.bukkit);
            w.setSitting(true);
        });
    }

    /** The server changes the pose from a client packet and calls this event first. */
    private void sneak(ItemStack held) {
        this.owner.bukkit.getInventory().setItemInMainHand(held);
        this.owner.look(this.wolf.getLocation().add(0, .4, 0));
        new PlayerToggleSneakEvent(this.owner.bukkit, true).callEvent();
        this.owner.bukkit.setSneaking(true);
    }

    private void click() {
        this.owner.click(this.wolf, InteractionHand.MAIN_HAND);
        this.owner.bukkit.setSneaking(false);
    }

    /** The last bite of a hunt. */
    private void kill() throws Exception {
        Cow cow = this.world.spawn(this.wolf.getLocation().add(1, 0, 0), Cow.class, c -> { c.setAdult(); c.setAI(false); c.setHealth(1); });
        Object wild = get(Bukkit.getPluginManager().getPlugin("TrailFang"), "wild");
        var bite = wild.getClass().getDeclaredMethod("bite", this.companion().getClass(), LivingEntity.class);
        bite.setAccessible(true);
        bite.invoke(wild, this.companion(), cow);
    }

    private Object companion() throws Exception {
        return ((Map<?, ?>) get(Bukkit.getPluginManager().getPlugin("TrailFang"), "pets")).get(this.wolf.getUniqueId());
    }

    private int food() throws Exception {
        Object bag = get(this.companion(), "bag");
        var count = bag.getClass().getDeclaredMethod("count");
        count.setAccessible(true);
        return (int) count.invoke(bag);
    }

    private static Object get(Object of, String name) throws Exception {
        Field f = of.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(of);
    }

    private void crumbs(String when, boolean wanted) {
        boolean food = this.owner.crumbs.stream().anyMatch(s -> s.contains("beef"));
        this.check(when + (wanted ? " shows" : " shows no") + " crumbs " + this.owner.crumbs, food == wanted);
        this.owner.crumbs.clear();
    }

    private void check(String what, boolean ok) { this.getLogger().info("PROBE " + (ok ? "ok " : "FAIL ") + what); }
}
