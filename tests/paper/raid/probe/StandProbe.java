package probe;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Wolf;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

/**
 * Places in the wild arena where guards used to stand and look, or only took blows. A player without a client stands
 * there in diamond armor, faces the nearest guard and strikes it with every recovered swing. The scenes come from
 * rounds that a real player won.
 */
public final class StandProbe extends JavaPlugin {
    private record Act(int tick, int x, int y, int z, Material block) {}

    /** wolves: where they start, or null for the posts that GuardLab gives them. */
    private record Scene(String name, int guards, double[] player, double[] wolves, List<Act> acts) {}

    private static final List<Scene> SCENES = List.of(
            new Scene("creep", 4, at(350.7, 67, 5.7), at(347.2, 66, 8.7), List.of(new Act(1, 349, 67, 9, Material.LAVA))),
            new Scene("scoop", 4, at(350.7, 67, 7.6), at(349.6, 67, 11.4), List.of(new Act(1, 349, 67, 9, Material.LAVA),
                    new Act(40, 349, 67, 9, Material.AIR), new Act(46, 349, 67, 11, Material.LAVA))),
            new Scene("stream", 4, at(317.5, 64, 29.5), at(308.4, 63, 29.5), List.of(new Act(1, 305, 62, 27, Material.WATER),
                    new Act(2, 307, 63, 24, Material.WATER), new Act(3, 311, 63, 23, Material.WATER), new Act(4, 314, 63, 27, Material.WATER))),
            new Scene("slope", 4, at(298.5, 65, -3.5), null, List.of()),
            new Scene("slope2", 4, at(298.5, 66, -6.5), null, List.of()),
            new Scene("slope3", 4, at(298.5, 67, -9.5), null, List.of()),
            new Scene("wall", 4, at(350.5, 67, 11.5), null, List.of()),
            new Scene("pit", 1, at(324.87, 66, 30.26), at(325.5, 64, 30.5), IntStream.range(0, 18)
                    .filter(i -> i / 2 != 4).mapToObj(i -> new Act(1, 324 + i / 6, 64 + i % 2, 29 + i / 2 % 3, Material.GRASS_BLOCK)).toList()));

    private static final int START = 10, SETTLE = 80, READY = 400, SWING = 13;

    private final List<Scene> scenes = new ArrayList<>();
    private final Map<UUID, Vector> was = new HashMap<>();
    private final int each = Integer.getInteger("each", 600);
    private Fake player;
    private World world;
    private int t, k, at = -1, bites, hits, first, lava, still, seen;

    private static double[] at(double x, double y, double z) {
        return new double[] {x, y, z};
    }

    @Override
    public void onEnable() {
        var names = List.of(System.getProperty("scenes", "creep,scoop,stream,slope,slope2,slope3,wall,pit").split(","));
        for (int i = 0; i < Integer.getInteger("times", 1); i++) for (var s : SCENES) if (names.contains(s.name)) scenes.add(s);
        Bukkit.getServerTickManager().setTickRate(Integer.getInteger("rate", 100));
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            try {
                tick();
            } catch (Exception e) {
                getLogger().log(java.util.logging.Level.SEVERE, "PROBE FAIL", e);
                Bukkit.shutdown();
            }
        }, 40, 1);
    }

    private void tick() throws Exception {
        t++;
        if (player == null) {
            if (t < SETTLE) return;
            world = Bukkit.getWorld("practice");
            player = new Fake(new UUID(7, 7), "Visitor", world, 320.5, 80, .5);
            t = 0;
            return;
        }
        player.tick();
        if (!player.bukkit.isDead() && player.bukkit.getHealth() < 20) {
            if (k > 0 && bites++ == 0) first = k;
            player.bukkit.setHealth(20);
        }
        if (t == 5) Bukkit.dispatchCommand(player.bukkit, "guard arena nature");
        if (t < READY) return;
        int phase = (t - READY) % (each + SETTLE);
        if (phase == 0) next();
        // A round has to end before the next one puts the land back.
        else if (phase == START) check(Bukkit.dispatchCommand(player.bukkit, "guard " + scenes.get(at).guards));
        else if (phase == SETTLE - 1) place(scenes.get(at));
        else if (phase >= SETTLE) play(scenes.get(at));
    }

    private void next() {
        if (at >= 0) getLogger().info(String.format(Locale.ROOT, "PROBE result %s bites %d hits %d first %d lava %d standing %.0f%%",
                scenes.get(at).name, bites, hits, first, lava, 100. * still / Math.max(1, seen)));
        if (++at >= scenes.size()) {
            getLogger().info("PROBE done");
            Bukkit.shutdown();
            return;
        }
        bites = hits = first = lava = still = seen = k = 0;
        was.clear();
        var kit = player.bukkit.getInventory();
        kit.setItem(0, ItemStack.of(Material.IRON_SWORD));
        kit.setArmorContents(new ItemStack[] {ItemStack.of(Material.DIAMOND_BOOTS), ItemStack.of(Material.DIAMOND_LEGGINGS),
                ItemStack.of(Material.DIAMOND_CHESTPLATE), ItemStack.of(Material.DIAMOND_HELMET)});
        Bukkit.dispatchCommand(player.bukkit, "guard stop");
    }

    private void check(boolean done) {
        if (!done) getLogger().severe("PROBE FAIL no round");
    }

    private List<Wolf> guards() {
        return world.getEntitiesByClass(Wolf.class).stream().filter(w -> w.isTamed() && !w.isDead())
                .sorted(Comparator.comparing(w -> w.getCollarColor().name())).toList();
    }

    private void place(Scene s) {
        player.place(s.player[0], s.player[1], s.player[2], true);
        if (s.wolves == null) return;
        int i = 0;
        check(guards().size() == s.guards);
        for (var w : guards()) w.teleport(new Location(world, s.wolves[0] + .5 * (i % 2), s.wolves[1], s.wolves[2] + .4 * (i++ / 2)));
    }

    private void play(Scene s) {
        k++;
        player.place(s.player[0], s.player[1], s.player[2], true);
        for (var a : s.acts) if (a.tick == k) act(a);
        var here = player.bukkit.getLocation();
        var guards = guards();
        guards.stream().min(Comparator.comparingDouble(w -> w.getLocation().distanceSquared(here))).ifPresent(w -> {
            player.look(w.getLocation().add(0, .4, 0));
            if (k % SWING == 0 && w.getLocation().distance(here) < 3 && player.bukkit.hasLineOfSight(w)) {
                hits++;
                player.bukkit.attack(w);
            }
        });
        for (var w : guards) {
            if (w.isInLava()) lava++;
            // Nobody dies, so that every round has the same length.
            if (w.getHealth() < 12) w.setHealth(40);
            var now = w.getLocation().toVector();
            var before = was.put(w.getUniqueId(), now);
            seen++;
            if (before != null && before.distance(now) < .02) still++;
        }
    }

    /** Empties a bucket like a player, takes lava back into it, or sets a block. */
    private void act(Act a) {
        var hand = player.bukkit.getInventory();
        var b = world.getBlockAt(a.x, a.y, a.z);
        if (a.block == Material.AIR) hand.setItemInMainHand(ItemStack.of(Material.LAVA_BUCKET));
        if (a.block == Material.LAVA || a.block == Material.WATER) {
            new PlayerBucketEmptyEvent(player.bukkit, b, b.getRelative(BlockFace.DOWN), BlockFace.UP, Material.valueOf(a.block + "_BUCKET"),
                    ItemStack.of(Material.BUCKET), EquipmentSlot.HAND).callEvent();
            hand.setItemInMainHand(ItemStack.of(a.block == Material.LAVA ? Material.BUCKET : Material.IRON_SWORD));
        }
        b.setType(a.block);
    }
}
