package probe;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.InteractionHand;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Wolf;
import org.bukkit.entity.Zombie;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.plugin.java.JavaPlugin;

/** What each enchantment an anvil may offer really does on armadillo scute armor, next to iron armor ("-Dcoat=iron").
 * Every enchantment gets a wolf of its own, and "none" is the armor without any. */
public final class CoatProbe extends JavaPlugin implements org.bukkit.event.Listener {
    private static final String KIND = System.getProperty("coat", "vanilla");
    private static final int Y = -60;
    static final List<String> NAMES = List.of("protection", "blast_protection", "fire_protection", "projectile_protection", "feather_falling",
        "thorns", "knockback", "unbreaking", "respiration", "aqua_affinity", "depth_strider", "soul_speed", "frost_walker", "binding_curse", "vanishing_curse");
    private static final Map<String, DamageType> HARM = new LinkedHashMap<>();
    static {
        HARM.put("bite", DamageType.MOB_ATTACK); HARM.put("arrow", DamageType.ARROW); HARM.put("blast", DamageType.EXPLOSION); HARM.put("lava", DamageType.LAVA);
        HARM.put("burning", DamageType.ON_FIRE); HARM.put("magma", DamageType.HOT_FLOOR); HARM.put("fall", DamageType.FALL); HARM.put("magic", DamageType.MAGIC);
        HARM.put("wither", DamageType.WITHER); HARM.put("drown", DamageType.DROWN); HARM.put("freeze", DamageType.FREEZE); HARM.put("thorns", DamageType.THORNS);
    }
    private World world;
    private Fake owner;
    private int tick;
    private final Map<String, Wolf> land = new LinkedHashMap<>();
    private final Map<String, List<String>> found = new LinkedHashMap<>();
    private final Map<String, Boolean> ice = new LinkedHashMap<>();
    private int bites;
    private final Map<String, Integer> pushes = new java.util.TreeMap<>();
    private Wolf fighter;
    private Zombie foe;
    private Map<String, String> plain;

    @Override public void onEnable() { Bukkit.getPluginManager().registerEvents(this, this); Bukkit.getScheduler().runTaskTimer(this, this::step, 60, 1); }

    private int dropped;
    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.MONITOR)
    public void died(org.bukkit.event.entity.EntityDeathEvent e) { for (ItemStack i : e.getDrops()) if (i.getType() == Material.WOLF_ARMOR || i.getType() == Material.LEATHER_HORSE_ARMOR) this.dropped++; }

    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.MONITOR, ignoreCancelled = true)
    public void bit(org.bukkit.event.entity.EntityDamageByEntityEvent e) { if (e.getEntity() == this.foe && e.getDamager() == this.fighter) this.bites++; }
    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.MONITOR, ignoreCancelled = true)
    public void pushed(io.papermc.paper.event.entity.EntityKnockbackEvent e) { if (e.getEntity() == this.foe) this.pushes.merge(e.getCause().name(), 1, Integer::sum); }

    private void fight(String name) throws Exception {
        if (this.fighter != null) { this.fighter.remove(); this.foe.remove(); }
        this.bites = 0;
        this.owner.place(0, Y, -8, true);
        this.fighter = wolf(name, 1.5, -8, false);
        this.foe = this.world.spawn(new Location(this.world, 0, Y, -5.5), Zombie.class, q -> { q.setAdult(); q.setShouldBurnInDay(false); q.getAttribute(Attribute.MAX_HEALTH).setBaseValue(400); q.setHealth(400); });
        Bukkit.getScheduler().runTaskLater(this, () -> { this.owner.look(this.foe.getLocation()); this.owner.bukkit.attack(this.foe); this.pushes.clear(); }, 20);
    }

    private ItemStack coat(String name) throws Exception {
        ItemStack s = ItemStack.of(Material.WOLF_ARMOR);
        if (!KIND.equals("vanilla")) {
            Object app = Bukkit.getPluginManager().getPlugin("TrailFang");
            var f = app.getClass().getDeclaredField("armor"); f.setAccessible(true); Object armor = f.get(app);
            var m = armor.getClass().getDeclaredMethod("createByKey", String.class); m.setAccessible(true);
            s = (ItemStack) m.invoke(armor, KIND);
        }
        if (!name.equals("none")) { Enchantment e = ench(name); s.addUnsafeEnchantment(e, e.getMaxLevel()); }
        return s;
    }

    private static Enchantment ench(String name) { return Registry.ENCHANTMENT.get(NamespacedKey.minecraft(name)); }
    private static ItemStack worn(Wolf w) { return w.getEquipment().getItem(EquipmentSlot.BODY); }
    private static double value(Wolf w, Attribute a) { var i = w.getAttribute(a); return i == null ? 0 : i.getValue(); }

    private Wolf wolf(String name, double x, double z, boolean sit) throws Exception {
        ItemStack gear = coat(name);
        return this.world.spawn(new Location(this.world, x, Y, z), Wolf.class, w -> {
            w.setAdult(); w.setTamed(true); w.setOwner(this.owner.bukkit); w.setSitting(sit); w.setAI(true);
            w.getEquipment().setItem(EquipmentSlot.BODY, gear);
            w.getEquipment().setDropChance(EquipmentSlot.BODY, 2); // As when the owner puts it on.
        });
    }

    /** Health and durability lost to one blow of 8, averaged for unbreaking and thorns. */
    private String harm(Wolf w, DamageType type) {
        double health = 0, wear = 0;
        int n = 40;
        for (int i = 0; i < n; i++) {
            ItemStack fresh = worn(w); fresh.editMeta(m -> ((Damageable) m).setDamage(0)); w.getEquipment().setItem(EquipmentSlot.BODY, fresh);
            w.setHealth(w.getAttribute(Attribute.MAX_HEALTH).getValue()); w.setNoDamageTicks(0);
            double before = w.getHealth();
            w.damage(8, DamageSource.builder(type).build());
            health += before - w.getHealth();
            wear += ((Damageable) worn(w).getItemMeta()).getDamage();
        }
        return String.format(Locale.ROOT, "%.2f/%.1f", health / n, wear / n);
    }

    private void step() {
        try {
            this.tick++;
            if (this.tick == 1) {
                this.world = Bukkit.getWorlds().getFirst();
                this.world.setGameRule(org.bukkit.GameRules.SPAWN_MOBS, false);
                // A wolf in a chunk that does not tick has its armor on but none of its values.
                for (int cx = -2; cx < 8; cx++) for (int cz = -2; cz < 4; cz++) this.world.addPluginChunkTicket(cx, cz, this);
                this.owner = new Fake(new UUID(8, 4), "Owner", this.world, 0, Y, -6);
                int x = 0;
                List<String> all = new ArrayList<>(NAMES); all.addFirst("none");
                for (String name : all) {
                    this.found.put(name, new ArrayList<>());
                    for (int dx = -1; dx < 2; dx++) for (int dz = -1; dz < 2; dz++) {
                        this.world.getBlockAt(x + dx, Y - 1, 20 + dz).setType(Material.SOUL_SAND);
                        if (dz != 0) this.world.getBlockAt(x + dx, Y - 1, 30 + dz).setType(Material.WATER);
                    }
                    this.land.put(name, wolf(name, x + .5, 10.5, true));
                    this.land.put(name + " soul", wolf(name, x + .5, 20.5, true));
                    this.land.put(name + " ice", wolf(name, x - .5, 30.5, false));
                    x += 6;
                }
            }
            if (this.owner != null) this.owner.tick();
            if (this.tick >= 20 && this.tick < 28) for (String name : this.found.keySet()) this.land.get(name + " ice").setVelocity(new org.bukkit.util.Vector(.2, 0, 0));
            if (this.tick == 32) {
                int x = 0;
                for (String name : this.found.keySet()) {
                    int n = 0;
                    for (int dx = -1; dx < 2; dx++) for (int dz = -1; dz < 2; dz++) if (this.world.getBlockAt(x + dx, Y - 1, 30 + dz).getType() == Material.FROSTED_ICE) n++;
                    this.ice.put(name, n > 0);
                    x += 6;
                }
            }
            if (this.tick == 40) {
                for (String name : this.found.keySet()) {
                    Map<String, String> got = new LinkedHashMap<>();
                    Wolf w = this.land.get(name), soul = this.land.get(name + " soul"), ice = this.land.get(name + " ice");
                    for (var h : HARM.entrySet()) got.put(h.getKey(), harm(w, h.getValue()));
                    for (var a : Map.of("water speed", Attribute.WATER_MOVEMENT_EFFICIENCY, "breath", Attribute.OXYGEN_BONUS, "digging in water", Attribute.SUBMERGED_MINING_SPEED).entrySet()) got.put(a.getKey(), "" + value(w, a.getValue()));
                    got.put("on soul sand", String.format(Locale.ROOT, "%.3f", value(soul, Attribute.MOVEMENT_SPEED)));
                    got.put("ice", "" + this.ice.get(name));
                    Zombie z = this.world.spawn(w.getLocation().add(0, 0, 1), Zombie.class, q -> { q.setAdult(); q.setAI(false); q.setShouldBurnInDay(false); });
                    double before = z.getHealth(); boolean back = false;
                    for (int i = 0; i < 60; i++) {
                        w.setHealth(20); w.setNoDamageTicks(0); z.setNoDamageTicks(0); z.setHealth(before);
                        ItemStack f = worn(w); f.editMeta(m -> ((Damageable) m).setDamage(0)); w.getEquipment().setItem(EquipmentSlot.BODY, f);
                        z.attack(w); back |= z.getHealth() < before;
                    }
                    got.put("strikes back", "" + back);
                    z.remove();
                    this.owner.bukkit.getInventory().setItemInMainHand(ItemStack.of(Material.SHEARS));
                    this.owner.place(soul.getX(), Y, soul.getZ() - 1.5, true);
                    ItemStack kept = worn(soul).clone();
                    this.owner.click(soul, InteractionHand.MAIN_HAND);
                    got.put("shears take it off", "" + worn(soul).isEmpty());
                    if (worn(soul).isEmpty()) { soul.getEquipment().setItem(EquipmentSlot.BODY, kept); soul.getEquipment().setDropChance(EquipmentSlot.BODY, 2); }
                    soul.setHealth(1); soul.setNoDamageTicks(0); this.dropped = 0;
                    soul.damage(100, DamageSource.builder(DamageType.MAGIC).build());
                    got.put("left behind on death", "" + this.dropped);
                    if (this.plain == null) { this.plain = got; this.getLogger().info("PROBE data none: " + got); continue; }
                    List<String> odd = this.found.get(name);
                    got.forEach((k, v) -> { if (!v.equals(this.plain.get(k))) odd.add(k + " " + this.plain.get(k) + " -> " + v); });
                    this.getLogger().info("PROBE data " + name + ": " + (odd.isEmpty() ? "NOTHING" : odd));
                }
            }
            // One wolf at a time bites a zombie its owner has hit. What the plugin adds to the push comes a tick later.
            if (this.tick == 60) { for (Wolf w : this.world.getEntitiesByClass(Wolf.class)) w.remove(); this.fight("none"); }
            if (this.tick == 160) { this.getLogger().info("PROBE data bites none: " + this.bites + ", pushes " + this.pushes); this.fight("knockback"); }
            if (this.tick < 260) return;
            this.getLogger().info("PROBE data bites knockback: " + this.bites + ", pushes " + this.pushes);
        } catch (Throwable e) {
            this.getLogger().log(java.util.logging.Level.SEVERE, "PROBE FAIL", e);
        }
        this.getLogger().info("PROBE done");
        Bukkit.shutdown();
    }
}
