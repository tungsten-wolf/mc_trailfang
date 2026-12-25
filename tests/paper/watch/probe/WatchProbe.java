package probe;

import java.nio.file.Files;
import java.util.List;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TranslatableComponent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Wolf;
import org.bukkit.plugin.java.JavaPlugin;

/** Visitors come to a guard post while the owner is away. Then the owner logs in, walks up and reads the list. */
public final class WatchProbe extends JavaPlugin {
    private static final int Y = 100;
    private static final UUID OWNER = new UUID(7, 11), VISITOR = new UUID(7, 12);
    private final TreeMap<Integer, Runnable> plan = new TreeMap<>();
    private World world;
    private Fake owner, visitor;
    private Wolf guard, mate, lone;
    private int tick, end;

    private void check(boolean ok, String what) { getLogger().info("PROBE " + (ok ? "ok " : "FAIL ") + what); }
    private void then(int after, Runnable step) { this.end += after; this.plan.put(this.end, step); }

    private Wolf spawn(String name, double x, double z) {
        return this.world.spawn(new Location(this.world, x, Y, z), Wolf.class, w -> {
            w.setAdult();
            w.setTamed(true);
            w.setOwner(Bukkit.getOfflinePlayer(OWNER));
            w.setSitting(true);
            w.setPersistent(true);
            if (name != null) w.customName(Component.text(name));
        });
    }

    private Fake join(UUID id, String name, double x, double z) {
        try {
            return new Fake(id, name, this.world, x, Y, z);
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    private static String plain(Component c) { return PlainTextComponentSerializer.plainText().serialize(c); }
    private List<String> deaths() {
        return this.owner.read.stream().filter(c -> c instanceof TranslatableComponent t && t.key().startsWith("death.")).map(c -> ((TranslatableComponent) c).key()).toList();
    }
    /** What /tf wolves says about visitors. A message takes a tick to arrive. */
    private void list(Consumer<List<String>> then) {
        this.owner.read.clear();
        check(Bukkit.dispatchCommand(this.owner.bukkit, "tf wolves"), "the command runs");
        Bukkit.getScheduler().runTaskLater(this, () -> then.accept(this.events()), 4);
    }

    private List<String> events() {
        var lines = this.owner.read.stream().map(WatchProbe::plain).toList();
        for (String line : lines) getLogger().info("PROBE line " + line);
        int from = -1;
        for (int i = 0; i < lines.size(); i++) if (lines.get(i).startsWith("===")) from = i;
        return lines.isEmpty() || !lines.get(from).contains("자리를 비운") ? List.of() : lines.subList(from + 1, lines.size());
    }
    private long voice(String kind) { return this.owner.heard.stream().filter(s -> s.startsWith("entity.wolf") && s.endsWith("." + kind)).count(); }
    /** The angle between where a wolf looks and a place. */
    private double off(Wolf w, double x, double z) {
        var at = w.getEyeLocation();
        double to = Math.toDegrees(Math.atan2(-(x - at.getX()), z - at.getZ()));
        return Math.abs(Math.IEEEremainder(((net.minecraft.world.entity.LivingEntity) ((org.bukkit.craftbukkit.entity.CraftEntity) w).getHandle()).yHeadRot - to, 360));
    }

    private void script() {
        // The visitor walks up to the chest that a seated wolf guards, and later hits a wolf until it dies.
        then(1, () -> this.visitor = join(VISITOR, "Steve", 3.5, 6.5));
        then(5, () -> this.visitor.look(this.guard.getLocation()));
        then(20, () -> {
            this.visitor.look(this.mate.getEyeLocation());
            this.mate.setHealth(1);
            this.visitor.bukkit.attack(this.mate);
        });
        then(5, () -> check(this.mate.isDead(), "the visitor killed a guard"));
        then(1, () -> this.lone.damage(500, DamageSource.builder(DamageType.LAVA).build()));
        then(5, () -> {
            this.visitor.leave();
            this.visitor = null;
            for (Wolf w : this.world.getEntitiesByClass(Wolf.class)) w.setTarget(null);
        });
        then(110, () -> {
            check(rows().size() == 3, "three events on disk");
            // Far enough for the guards not to notice the owner yet.
            this.owner = join(OWNER, "Alex", 30.5, .5);
        });
        then(60, () -> {
            check(deaths().equals(List.of("death.attack.player", "death.attack.lava")), "both messages at login, in order: " + deaths());
            for (Component c : this.owner.read) getLogger().info("PROBE read " + plain(c) + " " + c.getClass().getSimpleName());
            this.owner.read.clear();
            this.owner.heard.clear();
            check(this.guard.isSitting(), "the guard is back in its seat");
            this.owner.bukkit.setSneaking(true);
            this.owner.place(6.5, Y, .5, true);
        });
        then(100, () -> {
            check(voice("whine") + voice("growl") == 0, "nothing while the owner sneaks");
            this.owner.bukkit.setSneaking(false);
        });
        then(12, () -> check(off(this.guard, 6.5, .5) < 25, "first it looks at the owner, off by " + Math.round(off(this.guard, 6.5, .5))));
        then(30, () -> {
            check(voice("whine") == 1 && voice("growl") == 0, "one whine for a lost mate: " + this.owner.heard);
            check(off(this.guard, 3.5, 6.5) < 25, "then at the place, off by " + Math.round(off(this.guard, 3.5, 6.5)));
            check(this.guard.isSitting(), "still seated");
        });
        then(200, () -> {
            check(voice("whine") == 1, "told only once: " + this.owner.heard);
            check(this.owner.read.isEmpty(), "nothing in the chat: " + this.owner.read);
            list(lines -> check(lines.size() == 3 && lines.stream().anyMatch(s -> s.contains("Steve: 늑대와 싸움, 늑대 1마리 죽음")), "the list has all of it"));
        });
        // A second visitor who only comes too close, while the owner is far away.
        then(10, () -> {
            this.owner.place(60.5, Y, .5, true);
            room(Material.OAK_PLANKS);
            this.visitor = join(UUID.randomUUID(), "Eve", -1.5, 3.5);
        });
        then(120, () -> {
            this.visitor.leave();
            this.visitor = null;
        });
        then(110, () -> rows());
        then(1, () -> {
            for (Wolf w : this.world.getEntitiesByClass(Wolf.class)) w.setTarget(null);
            room(Material.AIR);
            this.owner.heard.clear();
            this.owner.place(3.5, Y, .5, true);
        });
        then(60, () -> {
            check(voice("growl") == 1 && voice("whine") == 0, "one growl for a visitor who was only warned: " + this.owner.heard);
            list(lines -> check(lines.size() == 4 && lines.getFirst().contains("Eve: 늑대가"), "the list names the second visitor first"));
        });
        // With the owner beside it there is nothing to write down.
        then(20, () -> this.visitor = join(VISITOR, "Steve", 3.5, 3.5));
        then(5, () -> this.visitor.look(this.guard.getEyeLocation()));
        then(15, () -> this.visitor.bukkit.attack(this.guard));
        then(110, () -> check(rows().size() == 4, "nothing new with the owner there"));
        then(5, () -> {
            getLogger().info("PROBE done");
            Bukkit.shutdown();
        });
    }

    private List<String> rows() {
        try {
            var rows = Files.readAllLines(Bukkit.getPluginManager().getPlugin("TrailFang").getDataFolder().toPath().resolve("guard-log.txt"));
            getLogger().info("PROBE rows " + rows);
            return rows;
        } catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
    }

    /** A small house, so that the wolf inside knows what it guards. */
    private void room(Material walls) {
        for (int x = -4; x <= 4; x++) for (int z = -3; z <= 5; z++) for (int y = Y; y <= Y + 3; y++) {
            boolean wall = x == -4 || x == 4 || z == -3 || z == 5 || y == Y + 3;
            if (wall) this.world.getBlockAt(x, y, z).setType(walls, false);
        }
    }

    @Override public void onEnable() {
        Bukkit.getScheduler().runTaskLater(this, () -> {
            try {
                this.world = Bukkit.getWorlds().getFirst();
                this.world.setDifficulty(Difficulty.PEACEFUL);
                for (int x = -2; x <= 4; x++) for (int z = -2; z <= 2; z++) this.world.addPluginChunkTicket(x, z, this);
                for (int x = -20; x <= 64; x++) for (int z = -20; z <= 20; z++) for (int y = Y - 1; y < Y + 5; y++)
                    this.world.getBlockAt(x, y, z).setType(y < Y ? Material.STONE : Material.AIR, false);
                this.guard = spawn("Rex", .5, .5);
                this.mate = spawn("초코", 2.5, 4.5);
                this.lone = spawn(null, -12.5, -12.5);
                script();
            } catch (Throwable e) { e.printStackTrace(); check(false, "setup " + e); Bukkit.shutdown(); return; }
            Bukkit.getScheduler().runTaskTimer(this, () -> {
                try {
                    if (this.owner != null) this.owner.tick();
                    if (this.visitor != null) this.visitor.tick();
                    Runnable step = this.plan.remove(++this.tick);
                    if (step != null) step.run();
                } catch (Throwable e) { e.printStackTrace(); check(false, "tick " + this.tick + " " + e); Bukkit.shutdown(); }
            }, 1, 1);
        }, 40);
    }
}
