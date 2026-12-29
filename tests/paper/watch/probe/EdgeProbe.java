package probe;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Wolf;
import org.bukkit.entity.Zombie;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Pairs of a wild and a tamed wolf beside lava, beside a drop and on flat ground. Each is hit up to three times
 * by a zombie behind it, every second one with the push of an enchanted sword. Both must take the same way.
 */
public final class EdgeProbe extends JavaPlugin {
    private static final int Y = 101, HIT = 42, END = 140;
    private static final String[] KINDS = {"lava", "drop", "flat"};
    private final List<Scene> scenes = new ArrayList<>();
    private World world;
    private int tick;

    private static final class Scene {
        final String name;
        final boolean tamed, hard;
        final double x, z;
        Wolf wolf;
        Zombie zombie;
        double last, reach = -9;
        int hover, fell;

        Scene(String kind, boolean tamed, int n, double z) {
            this.name = kind + (tamed ? "-tamed-" : "-wild-") + n;
            this.tamed = tamed;
            this.hard = n % 2 == 1;
            this.x = -0.6 - 0.05 * n;
            this.z = z;
        }
    }

    @Override public void onEnable() { Bukkit.getScheduler().runTaskTimer(this, this::step, 60, 1); }

    private void step() {
        this.tick++;
        if (this.tick == 1) {
            this.world = Bukkit.getWorlds().getFirst();
            for (String kind : KINDS) for (int n = 0; n < 6; n++) for (boolean tamed : new boolean[] {false, true}) this.build(kind, tamed, n);
        }
        if (this.tick == HIT - 2) for (Scene s : this.scenes) s.wolf.teleport(new Location(this.world, s.x, Y, s.z, -90, 0));
        if (this.tick == HIT || this.tick == HIT + 12 || this.tick == HIT + 24) for (Scene s : this.scenes) this.hit(s);
        if (this.tick >= HIT && this.tick < END) for (Scene s : this.scenes) this.look(s);
        if (this.tick == END) this.report();
    }

    private void build(String kind, boolean tamed, int n) {
        int z = this.scenes.size() * 14;
        for (int x = -1; x <= 0; x++) this.world.getChunkAt(x, z >> 4).addPluginChunkTicket(this);
        for (int x = -6; x <= 8; x++) for (int k = z - 5; k <= z + 5; k++) for (int y = Y - 11; y <= Y + 7; y++) {
            Material m = Material.AIR;
            if (x == -6 || x == 8 || k == z - 5 || k == z + 5) m = y <= Y ? Material.STONE : m;
            else if (x < 0 || kind.equals("flat")) m = y < Y ? Material.STONE : m;
            else if (kind.equals("lava")) m = y == Y - 1 ? Material.LAVA : y < Y ? Material.STONE : m;
            this.world.getBlockAt(x, y, k).setType(m, false);
        }
        Scene s = new Scene(kind, tamed, n, z + .5);
        s.wolf = this.world.spawn(new Location(this.world, s.x, Y, s.z, -90, 0), Wolf.class, w -> {
            w.setAdult();
            w.getAttribute(Attribute.MAX_HEALTH).setBaseValue(40);
            if (tamed) {
                w.setTamed(true);
                w.setOwner(Bukkit.getOfflinePlayer(new UUID(5, 7)));
            } else w.setHealth(40);
        });
        s.zombie = this.world.spawn(new Location(this.world, -3, Y, s.z, -90, 0), Zombie.class, q -> {
            q.setAI(false);
            q.setInvulnerable(true);
            q.setSilent(true);
            q.setAdult();
        });
        this.scenes.add(s);
    }

    private void hit(Scene s) {
        Location at = s.wolf.getLocation();
        if (s.wolf.isDead() || at.getY() < Y - 0.1 || at.getX() > 0.4) return;
        s.zombie.teleport(new Location(this.world, at.getX() - 2.2, at.getY(), s.z, -90, 0));
        s.wolf.damage(3, s.zombie);
        if (s.hard) s.wolf.knockback(.5, -1, 0);
    }

    private void look(Scene s) {
        if (s.wolf.isDead()) return;
        Location at = s.wolf.getLocation();
        // A wolf that has just been rescued from the lava stands on stone before the game says so.
        boolean stands = at.getY() == Math.rint(at.getY()) && at.clone().subtract(0, .5, 0).getBlock().isSolid();
        if (!stands && !s.wolf.isOnGround() && !s.wolf.isInLava() && Math.abs(at.getY() - s.last) < 1e-6) s.hover++;
        s.last = at.getY();
        if (this.tick < HIT + 12) s.reach = Math.max(s.reach, at.getX());
        if (at.getY() < Y - 0.5 && s.fell == 0) s.fell = this.tick - HIT;
    }

    private void report() {
        int wild = 0, tamed = 0, hover = 0;
        for (Scene s : this.scenes) {
            if (s.fell > 0 && s.tamed) tamed++;
            if (s.fell > 0 && !s.tamed) wild++;
            if (s.tamed) hover += s.hover;
            this.getLogger().info(String.format(Locale.ROOT, "SCENE %s fell=%d hover=%d reach=%.2f", s.name, s.fell, s.hover, s.reach));
        }
        this.getLogger().info("PROBE " + (tamed == wild ? "ok " : "FAIL ") + "over the edge: wild " + wild + ", tamed " + tamed + " of 12");
        this.getLogger().info("PROBE " + (hover == 0 ? "ok " : "FAIL ") + "ticks a tamed wolf hung in the air: " + hover);
        this.getLogger().info("PROBE done");
        Bukkit.shutdown();
    }
}
