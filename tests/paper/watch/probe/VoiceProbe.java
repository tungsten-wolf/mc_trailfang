package probe;

import java.lang.reflect.Field;
import java.util.List;
import java.util.TreeMap;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Wolf;
import org.bukkit.entity.Zombie;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/** What the owner's client hears of a wolf that is hit, and whether a wolf ever stays mute for good. */
public final class VoiceProbe extends JavaPlugin {
    private static final int Y = 101, FAR = 1000;
    private final TreeMap<Integer, Runnable> plan = new TreeMap<>();
    private World world;
    private Fake owner;
    private Wolf wolf;
    private UUID left, old, kept;
    private int tick, end;

    private void check(boolean ok, String what) { this.getLogger().info("PROBE " + (ok ? "ok " : "FAIL ") + what); }
    private void then(int after, Runnable step) { this.end += after; this.plan.put(this.end, step); }

    @Override public void onEnable() {
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            try {
                if (this.tick == 0) this.build();
                this.owner.tick();
                Runnable step = this.plan.get(this.tick++);
                if (step != null) step.run();
            } catch (Throwable e) { e.printStackTrace(); this.check(false, "exception " + e); this.tick = this.end + 6; }
            if (this.tick > this.end + 5) { this.getLogger().info("PROBE done"); Bukkit.shutdown(); }
        }, 60, 1);
    }

    private void floor(int cx) {
        for (int x = -10; x <= 10; x++) for (int z = -10; z <= 10; z++) this.world.getBlockAt(cx + x, Y - 1, z).setType(Material.STONE, false);
    }
    private Wolf spawn(double x, double z) {
        return this.world.spawn(new Location(this.world, x, Y, z), Wolf.class, w -> { w.setAdult(); w.setTamed(true); w.setOwner(this.owner.bukkit); w.setSitting(true); });
    }
    private static Object get(Object of, String name) throws ReflectiveOperationException {
        Field f = of.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(of);
    }
    private static Object app() { return Bukkit.getPluginManager().getPlugin("TrailFang"); }
    private ItemStack mineral(String tier) {
        try {
            Object armor = get(app(), "armor");
            var make = armor.getClass().getDeclaredMethod("createByKey", String.class);
            make.setAccessible(true);
            return (ItemStack) make.invoke(armor, tier);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }
    private Object handle(Entity e) { return ((org.bukkit.craftbukkit.entity.CraftEntity) e).getHandle(); }
    private int timer(Integer to) {
        try {
            Field f = net.minecraft.world.entity.Mob.class.getDeclaredField("ambientSoundTime");
            f.setAccessible(true);
            if (to != null) f.setInt(handle(this.wolf), to);
            return f.getInt(handle(this.wolf));
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }
    private long count(String sound) { return this.owner.heard.stream().filter(sound::equals).count(); }
    private long cries() { return this.owner.heard.stream().filter(s -> s.startsWith("entity.wolf") && (s.endsWith(".hurt") || s.endsWith(".death"))).count(); }

    /** One blow and what was heard of it. */
    private void hit(String armor, ItemStack gear, double damage, DamageType type, int wanted, boolean sneaking) {
        then(25, () -> {
            this.owner.bukkit.setSneaking(sneaking);
            this.wolf.setHealth(40); this.wolf.setNoDamageTicks(0); this.wolf.setFireTicks(0);
            this.wolf.getEquipment().setItem(EquipmentSlot.BODY, gear, true);
        });
        then(5, () -> { this.owner.heard.clear(); this.wolf.damage(damage, DamageSource.builder(type).build()); });
        then(2, () -> {
            List<String> heard = this.owner.heard.stream().filter(s -> s.contains("wolf")).toList();
            check(cries() == wanted && count("entity.wolf.death") == 0 && count("entity.wolf_cute.death") == 0,
                (sneaking ? "hushed, " : "") + armor + ", " + type.getKey().getKey() + " " + damage + ": " + heard);
        });
    }

    private void build() throws Exception {
        this.world = Bukkit.getWorlds().getFirst();
        this.world.setDifficulty(Difficulty.NORMAL);
        this.world.setTime(18000);
        floor(0);
        this.owner = new Fake(new UUID(9, 1), "Owner", this.world, .5, Y, .5);
        this.owner.bukkit.setInvulnerable(true);
        this.wolf = spawn(2.5, .5);
        for (boolean sneak : new boolean[]{false, true}) {
            hit("bare", ItemStack.empty(), 4, DamageType.CACTUS, 1, sneak);
            hit("vanilla armor", new ItemStack(Material.WOLF_ARMOR), 4, DamageType.CACTUS, 0, sneak);
            hit("vanilla armor", new ItemStack(Material.WOLF_ARMOR), 50, DamageType.CACTUS, 0, sneak);
            hit("vanilla armor", new ItemStack(Material.WOLF_ARMOR), 4, DamageType.MAGIC, 1, sneak);
            for (String tier : List.of("leather", "copper", "gold", "chainmail", "turtle", "iron", "diamond", "netherite")) {
                ItemStack gear = mineral(tier);
                if (gear == null) { check(false, "no armor " + tier); continue; }
                hit(tier, gear, 6, DamageType.MOB_ATTACK, 1, sneak);
            }
        }
        // A second, harder blow within the half second after the first makes no sound in the game.
        then(25, () -> { this.owner.bukkit.setSneaking(true); this.wolf.setHealth(40); this.wolf.getEquipment().setItem(EquipmentSlot.BODY, ItemStack.empty(), true); });
        then(5, () -> { this.owner.heard.clear(); this.wolf.damage(2, DamageSource.builder(DamageType.CACTUS).build()); });
        then(2, () -> this.wolf.damage(5, DamageSource.builder(DamageType.CACTUS).build()));
        then(2, () -> { check(cries() == 1, "hushed, two blows in two ticks cry once: " + this.owner.heard); this.owner.bukkit.setSneaking(false); });

        // A calm wolf waits longer for its next bark. With an enemy close it may not wait on.
        then(40, () -> { this.wolf.setHealth(40); timer(1); });
        then(3, () -> timer(-120));
        then(5, () -> check(timer(null) < -300, "a calm wolf waits longer: " + timer(null)));
        then(1, () -> this.world.spawn(new Location(this.world, 2.5, Y, 7.5), Zombie.class, z -> { z.setAI(false); z.setInvulnerable(true); }));
        then(30, () -> {
            check(timer(null) > -130, "an enemy ends the long wait: " + timer(null));
            this.world.getEntitiesByClass(Zombie.class).forEach(Entity::remove);
        });

        // A sneaking owner hushes the wolves near by, not a guard far away.
        then(20, () -> this.owner.bukkit.setSneaking(true));
        then(5, () -> { check(this.wolf.isSilent(), "a sneaking owner hushes the wolf at his side"); this.owner.place(60.5, Y, .5, true); });
        then(5, () -> { check(!this.wolf.isSilent(), "a guard 58 blocks away is not hushed"); this.owner.bukkit.setSneaking(false); });

        // The chunk is saved while the wolf is hushed.
        then(5, () -> {
            this.world.getChunkAt(FAR >> 4, 0).addPluginChunkTicket(this);
            floor(FAR); this.owner.place(FAR + .5, Y, .5, true);
        });
        then(40, () -> {
            this.left = spawn(FAR + 2.5, .5).getUniqueId(); this.old = spawn(FAR + 2.5, 2.5).getUniqueId(); this.kept = spawn(FAR + 2.5, 4.5).getUniqueId();
        });
        then(10, () -> {
            this.owner.bukkit.setSneaking(true);
            // As an earlier version left it: mute, and nothing says why.
            Wolf w = (Wolf) Bukkit.getEntity(this.old);
            w.getPersistentDataContainer().getKeys().stream().filter(k -> k.getNamespace().equals("trailfang")).toList().forEach(w.getPersistentDataContainer()::remove);
        });
        then(5, () -> {
            check(((Wolf) Bukkit.getEntity(this.left)).isSilent(), "hushed before the owner leaves");
            this.world.getChunkAt(FAR >> 4, 0).removePluginChunkTicket(this);
            this.owner.bukkit.teleport(new Location(this.world, .5, Y, .5)); this.owner.place(.5, Y, .5, true);
        });
        then(300, () -> check(Bukkit.getEntity(this.left) == null, "the chunk of the hushed wolf is unloaded"));
        then(1, () -> { this.owner.bukkit.setSneaking(false); this.world.getChunkAt(FAR >> 4, 0).addPluginChunkTicket(this); });
        then(60, () -> {
            for (UUID id : List.of(this.left, this.kept)) {
                Wolf w = (Wolf) Bukkit.getEntity(id);
                check(w != null && !w.isSilent(), "a wolf that was saved while hushed has its voice again");
            }
            Wolf w = (Wolf) Bukkit.getEntity(this.old);
            check(w != null && !w.isSilent(), "a wolf that an earlier version left mute has its voice again");
            // Somebody else's wish afterwards: stays.
            ((Wolf) Bukkit.getEntity(this.kept)).setSilent(true);
            this.world.getChunkAt(FAR >> 4, 0).removePluginChunkTicket(this);
        });
        then(300, () -> { check(Bukkit.getEntity(this.kept) == null, "unloaded again"); this.world.getChunkAt(FAR >> 4, 0).addPluginChunkTicket(this); });
        then(60, () -> check(((Wolf) Bukkit.getEntity(this.kept)).isSilent(), "a wolf that a command silenced stays silent"));
    }
}
