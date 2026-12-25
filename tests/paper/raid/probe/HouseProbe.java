package probe;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Openable;
import org.bukkit.entity.Wolf;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * The cottage of the wilderness with its four guards, and a visitor who does there what a real player did.
 * pool: fights them on a floor that a bucket has flooded, and wades from place to place.
 * lava, gravel: never strikes, but walls every guard in and then fills the hole.
 * guest: walks about and builds a wall in the room. Nobody may be bitten for that.
 */
public final class HouseProbe extends JavaPlugin {
    private static final int GAP = 100, REACH = 4;
    private static final double WADE = .1, WALK = .2;
    /** Places in the flooded room, and how the visitor goes round them. */
    private static final double[][] ROUND = {{26.5, 13.5}, {24.5, 9.5}, {27.5, 10.5}, {29.5, 13.5}, {31.5, 13.5}, {27.5, 12.5}, {23.5, 13.5}};

    private record Deed(double second, int x, int y, int z, Material what) {}

    private static List<Deed> deeds(Material plain, String text) {
        return java.util.Arrays.stream(text.trim().split("; ")).map(line -> {
            var p = line.split("[ ,]");
            return new Deed(Double.parseDouble(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3]),
                    p.length > 4 ? Material.valueOf(p[4]) : plain);
        }).toList();
    }

    private static final Map<String, Double> START = Map.of("lava", 33., "gravel", 21.);
    private static final Map<String, double[][]> WALKS = Map.of(
            "lava", new double[][] {{33, 29.5, 13.5}, {34, 30.5, 11.5}, {40, 30.5, 10.5}, {41, 30.5, 9.5}, {46.5, 32.5, 10.5}, {53, 33.5, 9.5}, {57, 32.5, 12.5},
                    {58.5, 29.5, 13.5}, {73, 28.5, 11.5}, {74, 26.5, 9.5}, {91.5, 26.5, 12.5}, {99, 27.5, 14.5}, {101.5, 25.5, 13.5}, {147, 27.5, 10.5},
                    {148, 30.5, 10.5}, {166, 26.5, 12.5}, {173, 29.5, 13.5}, {183, 29.5, 10.5}, {189, 27.5, 9.5}},
            "gravel", new double[][] {{21, 28.5, 16.5}, {23, 29.5, 12.5}, {26, 31.5, 12.5}, {44, 31.5, 15.5}, {51, 28.5, 17.5}, {58, 29.5, 16.5}, {63, 30.5, 14.5},
                    {70, 29.5, 9.5}, {80, 28.5, 12.5}, {97, 30.5, 11.5}, {107, 28.5, 10.5}, {108, 25.5, 10.5}, {111, 27.5, 11.5}, {119, 26.5, 8.5}, {124, 27.5, 12.5},
                    {142, 26.5, 12.5}, {150, 25.5, 10.5}, {156, 26.5, 9.5}, {179, 26.5, 9.5}});
    /** Two rounds of 2026-12-26. All guards died in both, and none of them did anything about it. */
    private static final Map<String, List<Deed>> DEEDS = Map.of(
            "lava", deeds(Material.GRASS_BLOCK, "35.8 29,67,6; 36.0 29,67,7; 36.2 29,67,8; 37.1 29,67,9; 38.3 33,67,9; 38.6 32,67,9; 38.9 31,67,9; 39.4 30,67,9; 41.0 30,67,7; "
                    + "42.7 31,67,7; 44.1 31,68,7; 44.4 30,68,7; 44.9 29,68,8; 46.0 30,68,9; 46.7 31,68,9; 48.0 32,67,7; 48.1 33,67,7; 49.0 33,67,8; "
                    + "50.2 32,68,7; 50.8 32,68,9; 51.4 33,68,8; 59.4 29,67,12; 60.0 29,68,12; 61.1 31,67,12; 61.6 31,68,12; 63.8 30,67,11; "
                    + "65.7 29,67,13; 66.5 31,67,13; 67.2 31,67,14; 67.7 29,67,14; 68.5 31,68,14; 68.7 31,68,13; 69.4 29,68,14; 69.7 29,68,13; "
                    + "70.5 30,68,11; 76.1 25,67,9; 78.4 24,67,8; 79.2 26,67,8; 80.6 24,68,8; 82.5 26,67,7; 83.1 24,67,7; 83.8 24,68,7; 84.7 26,68,7; "
                    + "85.5 26,68,8; 86.0 25,68,9; 87.2 25,68,6; 96.2 25,67,12; 97.5 26,67,12; 98.2 27,67,13; 98.9 26,67,14; 100.0 25,67,14; "
                    + "101.5 23,67,13; 102.0 24,67,14; 103.5 23,67,12; 104.6 23,67,11; 105.2 24,67,10; 105.5 25,67,11; 106.8 25,68,11; "
                    + "111.5 24,68,10; 113.5 23,68,11; 120.0 24,67,12; 120.7 24,68,12; 131.7 25,68,11; 136.1 24,69,10; 137.9 24,68,11 LAVA; "
                    + "138.6 24,69,11; 154.5 31,67,8; 154.9 31,68,8; 160.9 33,69,8; 162.9 32,68,8 LAVA; 163.9 32,69,8; 175.9 30,67,13; "
                    + "176.2 30,68,13; 179.5 30,68,14 LAVA; 180.3 30,69,14; 192.8 25,68,8 LAVA; 194.1 25,69,8; 195.0 25,69,7"),
            "gravel", deeds(Material.GRASS_BLOCK, "23.5 29,67,12; 24.4 30,67,11; 27.4 33,67,12; 28.1 32,67,11; 29.7 29,67,14; 29.9 29,67,13; 31.8 33,67,13; 33.0 31,67,11; "
                    + "33.8 33,67,14; 35.0 32,67,13; 35.5 31,67,12; 39.6 30,67,13; 42.4 31,67,14; 43.5 31,68,12; 43.9 30,68,13; 44.5 32,68,13; "
                    + "46.6 31,68,14; 63.3 31,68,13 GRAVEL; 63.7 31,68,13 GRAVEL; 71.6 29,67,8; 72.8 30,67,9; 74.0 31,67,8; 74.8 30,67,7; "
                    + "76.0 30,68,7; 76.6 31,68,8; 77.3 30,68,9; 78.2 29,68,8; 99.0 30,68,8 GRAVEL; 99.4 30,68,8 GRAVEL; 108.0 24,67,8; "
                    + "112.8 26,67,8; 115.0 25,67,7; 117.7 26,67,9; 118.3 24,67,9; 119.5 25,67,8; 125.2 26,67,12; 125.6 26,67,11; 126.2 26,67,10; "
                    + "127.7 24,67,12; 128.1 24,67,11; 129.4 25,67,13; 130.6 24,67,10; 133.3 25,67,9; 134.7 25,67,12; 153.2 25,68,12; 153.6 26,68,11; "
                    + "154.2 24,68,11; 155.1 24,68,10; 156.0 26,68,10; 157.1 25,68,9; 164.1 25,69,12; 164.5 25,69,11; 190.4 25,68,11 WATER; "
                    + "191.2 25,69,10"));

    private final List<String> scenes = new ArrayList<>();
    private final int each = Integer.getInteger("each", 4000);
    private final boolean trace = Boolean.getBoolean("trace");
    private Fake player;
    private World world;
    private int t, k = -1, at = -1, idle, bites, hits, near, close, step, stage, sealed, first;
    private final Set<UUID> gone = new HashSet<>();
    private List<Wolf> pack = List.of();
    private int most;

    @Override
    public void onEnable() {
        var names = System.getProperty("scenes", "pool,lava,gravel,guest").split(",");
        for (int i = 0; i < Integer.getInteger("times", 1); i++) scenes.addAll(List.of(names));
        Bukkit.getServerTickManager().setTickRate(Integer.getInteger("rate", 100));
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            try {
                tick();
            } catch (Exception e) {
                getLogger().log(java.util.logging.Level.SEVERE, "PROBE FAIL", e);
                Bukkit.shutdown();
            }
        }, 200, 1);
    }

    private void tick() throws Exception {
        t++;
        if (player == null) player = new Fake(new UUID(7, 7), "Visitor", Bukkit.getWorld("practice"), .5, 80, .5);
        player.bukkit.setFallDistance(0);
        player.tick();
        if (k < 0) {
            if (++idle == GAP) next();
            if (idle < GAP) return;
            // The wilderness takes a while to load, and the guards have to be found before the round begins.
            if (player.bukkit.getWorld() == Bukkit.getWorld("practice")) {
                if (idle % GAP == 0) Bukkit.dispatchCommand(player.bukkit, "guard wild");
            } else if (idle % GAP == GAP - 1 && (pack = guards()).size() == 4) begin();
            if (idle > 40 * GAP) throw new IllegalStateException("no house");
            return;
        }
        k++;
        if (!player.bukkit.isDead() && player.bukkit.getHealth() < 20) {
            var cause = player.bukkit.getLastDamageCause();
            if (cause instanceof EntityDamageByEntityEvent e && e.getDamager() instanceof Wolf) {
                if (bites++ == 0) first = k;
            } else if (trace) getLogger().info("PROBE note " + k + " hurt by " + (cause == null ? "nothing" : cause.getCause()));
            player.bukkit.setHealth(20);
        }
        for (var w : pack) {
            if (w.isDead() || !w.isValid()) {
                if (gone.add(w.getUniqueId()) && trace) getLogger().info("PROBE note " + k + " dead " + w.getCollarColor());
                continue;
            }
            if (w.getWorld() == world && w.getLocation().distance(player.bukkit.getLocation()) < REACH) close++;
        }
        near++;
        if (scenes.get(at).equals("pool")) pool();
        else if (scenes.get(at).equals("guest")) guest();
        else seal(scenes.get(at));
        if (trace && k % 20 == 0) trace();
        if (k >= (scenes.get(at).equals("pool") || scenes.get(at).equals("guest") ? 1800 : each) || gone.size() == 4) next();
    }

    private void trace() {
        var b = new StringBuilder();
        for (var w : pack) if (w.isValid()) b.append(String.format(Locale.ROOT, " | %s %.0f,%.0f,%.0f hp%.0f d%.1f%s%s%s", w.getCollarColor().name().substring(0, 2),
                w.getX(), w.getY(), w.getZ(), w.getHealth(), w.getLocation().distance(player.bukkit.getLocation()),
                w.getTarget() == null ? " -" : " T", w.isInWater() ? "w" : "", w.isSitting() ? "s" : ""));
        var p = player.bukkit.getLocation();
        getLogger().info(String.format(Locale.ROOT, "PROBE note %d %.0f,%.0f,%.0f b%d h%d%s", k, p.getX(), p.getY(), p.getZ(), bites, hits, b));
    }

    private void next() {
        if (at >= 0) getLogger().info(String.format(Locale.ROOT, "PROBE result %s ticks %d bites %d first %d hits %d near %.2f walled %d dead %d",
                scenes.get(at), k, bites, first, hits, 1. * close / Math.max(1, near), most, gone.size()));
        k = -1;
        if (++at >= scenes.size()) {
            getLogger().info("PROBE done");
            Bukkit.shutdown();
            return;
        }
        idle = GAP;
        Bukkit.dispatchCommand(player.bukkit, "guard stop");
        if (at > 0) Bukkit.dispatchCommand(player.bukkit, "guard wild");
    }

    private void begin() {
        world = player.bukkit.getWorld();
        // The client would confirm its arrival. Until then nothing can hurt it.
        player.nms.hasChangedDimension();
        // Without a client the chunks around it do not tick by themselves.
        for (int x = 0; x <= 3; x++) for (int z = -1; z <= 2; z++) world.addPluginChunkTicket(x, z, this);
        k = bites = first = hits = near = close = step = stage = sealed = 0;
        gone.clear();
        most = 0;
        for (int x : new int[] {27, 28}) for (int y : new int[] {67, 68}) {
            var door = world.getBlockAt(x, y, 15);
            if (door.getBlockData() instanceof Openable o) {
                o.setOpen(true);
                door.setBlockData(o, false);
            }
        }
        var kit = player.bukkit.getInventory();
        kit.clear();
        kit.setItem(0, ItemStack.of(Material.DIAMOND_SWORD));
        kit.setArmorContents(new ItemStack[] {ItemStack.of(Material.DIAMOND_BOOTS), ItemStack.of(Material.DIAMOND_LEGGINGS),
                ItemStack.of(Material.DIAMOND_CHESTPLATE), ItemStack.of(Material.DIAMOND_HELMET)});
    }

    private List<Wolf> guards() {
        return player.bukkit.getWorld().getEntitiesByClass(Wolf.class).stream().filter(w -> w.isTamed() && !w.isDead())
                .sorted(Comparator.comparing(w -> w.getCollarColor().name())).toList();
    }

    /** One step towards a place. True once there. */
    private boolean walk(double x, double z, double pace) {
        var a = player.bukkit.getLocation();
        double dx = x - a.getX(), dz = z - a.getZ(), d = Math.hypot(dx, dz);
        if (d <= pace) return true;
        double nx = a.getX() + dx / d * pace, nz = a.getZ() + dz / d * pace;
        player.place(nx, floor(nx, nz), nz, true);
        return false;
    }

    private double floor(double x, double z) {
        for (int y = 69; y > 60; y--) {
            var b = world.getBlockAt((int) Math.floor(x), y, (int) Math.floor(z));
            if (!b.isPassable() && !(b.getBlockData() instanceof Openable)) return y + b.getBoundingBox().getMaxY() - b.getY();
        }
        return 67;
    }

    private void strike() {
        var here = player.bukkit.getLocation();
        pack.stream().filter(w -> w.isValid() && !w.isDead()).min(Comparator.comparingDouble(w -> w.getLocation().distanceSquared(here))).ifPresent(w -> {
            player.look(w.getLocation().add(0, .4, 0));
            if (k % 13 == 0 && player.bukkit.getEyeLocation().distance(w.getLocation().add(0, .4, 0)) < 3 && player.bukkit.hasLineOfSight(w)) {
                hits++;
                player.bukkit.attack(w);
            }
            // Same length for every round, so nobody dies here.
            if (w.getHealth() < 12) w.setHealth(40);
        });
    }

    private void pool() {
        if (stage == 0) {
            if (walk(28, 17.5, WALK)) stage = 1;
        } else if (stage == 1) {
            if (walk(26.5, 12.5, WALK)) stage = 2;
            strike();
        } else if (stage == 2) {
            strike();
            if (++step < 60) return;
            step = 0;
            stage = 3;
            if (!Boolean.getBoolean("dry")) pour(world.getBlockAt(24, 67, 12), Material.WATER);
        } else {
            strike();
            var spot = ROUND[(stage - 3) % ROUND.length];
            if (walk(spot[0], spot[1], WADE) && ++step > 50) {
                step = 0;
                stage++;
            }
        }
    }

    private void guest() {
        if (stage == 0) {
            if (walk(28, 17.5, WALK)) stage = 1;
        } else if (stage == 1) {
            if (walk(28, 12.5, WALK)) stage = 2;
        } else if (++step % 8 == 0 && step <= 80) set(world.getBlockAt(26 + step / 8 % 5, 67 + (step - 8) / 40, 8), Material.OAK_PLANKS);
    }

    /** Repeats what a real player did: second, x, y, z and what. A visitor who gets bitten carries on all the same. */
    private void seal(String with) {
        if (stage == 0) {
            if (walk(28, 17.5, WALK)) stage = 1;
            return;
        }
        double now = START.get(with) + step++ / 20.;
        double[] spot = null;
        for (var w : WALKS.get(with)) if (w[0] <= now) spot = w;
        if (spot != null) walk(spot[1], spot[2], WALK);
        while (stage <= DEEDS.get(with).size() && DEEDS.get(with).get(stage - 1).second <= now) {
            var d = DEEDS.get(with).get(stage++ - 1);
            var b = world.getBlockAt(d.x, d.y, d.z);
            player.look(b.getLocation().add(.5, .5, .5));
            if (d.what == Material.WATER || d.what == Material.LAVA) pour(b, d.what);
            else if (d.what == Material.AIR) b.setType(Material.AIR);
            else set(b, d.what);
        }
        sealed = (int) pack.stream().filter(w -> w.isValid() && !w.isDead() && walled(w)).count();
        most = Math.max(most, sealed);
    }

    private static boolean walled(Wolf w) {
        return room(w) <= 6;
    }

    /** How many cells the wolf can still walk to, up to 30. */
    private static int room(Wolf w) {
        var seen = new HashSet<Block>();
        var open = new java.util.ArrayDeque<Block>(List.of(w.getLocation().getBlock()));
        seen.add(open.peek());
        while (!open.isEmpty() && seen.size() < 30) {
            var b = open.poll();
            for (var f : List.of(BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST)) for (int up = -1; up <= 1; up++) {
                var to = b.getRelative(f).getRelative(0, up, 0);
                if (!to.isPassable() || to.getRelative(0, -1, 0).isPassable() || up > 0 && !b.getRelative(0, 1, 0).isPassable()
                        || up < 0 && !b.getRelative(f).isPassable()) continue;
                if (seen.add(to)) open.add(to);
            }
        }
        return seen.size();
    }

    /** Sets a block like a player. A body in the way refuses it. */
    private void set(Block b, Material what) {
        if (!b.isReplaceable()) return;
        if (what.isSolid() && what != Material.GRAVEL && !world.getNearbyEntities(b.getBoundingBox().getVolume() > 0 ? b.getBoundingBox()
                : org.bukkit.util.BoundingBox.of(b)).stream().filter(e -> e instanceof org.bukkit.entity.LivingEntity).toList().isEmpty()) return;
        var hand = ItemStack.of(what);
        player.bukkit.getInventory().setItemInMainHand(hand);
        var before = b.getState();
        b.setType(what);
        new BlockPlaceEvent(b, before, b.getRelative(BlockFace.DOWN), hand, player.bukkit, true, EquipmentSlot.HAND).callEvent();
    }

    private void pour(Block b, Material what) {
        player.bukkit.getInventory().setItemInMainHand(ItemStack.of(Material.valueOf(what + "_BUCKET")));
        new PlayerBucketEmptyEvent(player.bukkit, b, b.getRelative(BlockFace.DOWN), BlockFace.UP, Material.valueOf(what + "_BUCKET"),
                ItemStack.of(Material.BUCKET), EquipmentSlot.HAND).callEvent();
        b.setType(what);
        player.bukkit.getInventory().setItemInMainHand(ItemStack.of(scenes.get(at).equals("pool") ? Material.DIAMOND_SWORD : Material.BUCKET));
    }
}
