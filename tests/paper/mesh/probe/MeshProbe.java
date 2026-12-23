package probe;

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityTeleportEvent;
import org.bukkit.plugin.java.JavaPlugin;

/** Wolves cross ground made of odd shapes. plan.txt: "ground mode wolves repeats [first]" per line. */
public final class MeshProbe extends JavaPlugin implements Listener {
    static final int F = 100;
    static final double START = -12.5, END = 12.5;
    final ArrayDeque<Runnable> queue = new ArrayDeque<>();
    final boolean dump = System.getProperty("dump") != null;
    World world;
    Fake owner, enemy;
    Trial trial;
    int settle;
    Field combatMode;

    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
        Bukkit.getScheduler().runTaskLater(this, this::prepare, 40);
    }

    void prepare() {
        try {
            world = Bukkit.getWorlds().getFirst();
            try {
                var type = Class.forName("dev.trailfang.MeshRoute", true, plugin().getClass().getClassLoader());
                combatMode = type.getDeclaredField("combat");
                combatMode.setAccessible(true);
            } catch (ClassNotFoundException | NoSuchFieldException older) {
                // Builds before the split log the total only.
            }
            world.setDifficulty(Difficulty.NORMAL);
            world.setTime(18000);
            for (int x = -4; x <= 4; x++) for (int z = -3; z <= 3; z++) world.addPluginChunkTicket(x, z, this);
            owner = new Fake("ProbeOwner", world, 0.5, F, -40.5);
            enemy = new Fake("ProbeEnemy", world, 40.5, F, 40.5);
            if (Boolean.getBoolean("pane")) {
                Bukkit.getScheduler().runTaskLater(this, this::checkPane, 15);
                return;
            }
            for (String line : Files.readAllLines(Path.of("plan.txt"))) {
                String[] p = line.trim().split("\\s+");
                if (p.length < 4 || p[0].startsWith("#")) continue;
                int first = p.length > 4 ? Integer.parseInt(p[4]) : 0;
                for (int i = 0; i < Integer.parseInt(p[3]); i++) {
                    int run = first + i;
                    queue.add(() -> trial = new Trial(p[0], p[1], Integer.parseInt(p[2]), run));
                }
            }
            say("ready " + queue.size() + " trials");
            Bukkit.getScheduler().runTaskTimer(this, this::tick, 40, 1);
            if (Boolean.getBoolean("realtime")) Bukkit.getServerTickManager().setTickRate(20);
            else Bukkit.getServerTickManager().requestGameToSprint(2_000_000);
        } catch (Throwable t) {
            t.printStackTrace();
            Bukkit.shutdown();
        }
    }

    void say(String s) {
        System.out.println("PROBE " + s);
    }

    /** Break only the stone. The neighbouring pane must lose its arm without a manual refresh. */
    void checkPane() {
        try {
            fill(-7, 7, F - 3, F + 3, -4, 4, Material.AIR);
            fill(-7, 7, F - 1, F - 1, -4, 4, Material.STONE);
            var pane = world.getBlockAt(0, F, 0);
            var stone = world.getBlockAt(0, F, -1);
            stone.setType(Material.STONE, true);
            var data = (org.bukkit.block.data.MultipleFacing) Material.GLASS_PANE.createBlockData();
            var north = org.bukkit.block.BlockFace.NORTH;
            data.setFace(north, true);
            pane.setBlockData(data, true);
            var app = plugin();
            var meshes = get(app, "meshes");
            call(meshes, "forget", world);
            Object map = call(meshes, "of", world, (long) get(app, "time"));
            var point = Class.forName("dev.trailfang.HitboxMesh$Point", true, app.getClass().getClassLoader());
            var create = point.getDeclaredConstructor(double.class, double.class, double.class);
            create.setAccessible(true);
            Object a = create.newInstance(-2.5, (double) F, 0.05);
            Object b = create.newInstance(2.5, (double) F, 0.05);
            boolean before = (boolean) call(map, "walk", a, b);
            if (before || !owner.bukkit.breakBlock(stone)) throw new AssertionError("Invalid pane setup");
            Bukkit.getScheduler().runTaskLater(this, () -> {
                try {
                    boolean connected = ((org.bukkit.block.data.MultipleFacing) pane.getBlockData()).hasFace(north);
                    Object after = call(meshes, "of", world, (long) get(app, "time"));
                    boolean opened = (boolean) call(after, "walk", a, b);
                    call(meshes, "forget", world);
                    Object fresh = call(meshes, "of", world, (long) get(app, "time"));
                    boolean expected = (boolean) call(fresh, "walk", a, b);
                    if (connected || !stone.getType().isAir() || !expected) throw new AssertionError("Pane did not open");
                    say("PANE before " + before + " after " + opened + " fresh " + expected + " sameMap " + (map == after));
                    say("done");
                } catch (Throwable t) {
                    t.printStackTrace();
                } finally {
                    Bukkit.shutdown();
                }
            }, 3);
        } catch (Throwable t) {
            t.printStackTrace();
            Bukkit.shutdown();
        }
    }

    static org.bukkit.plugin.Plugin plugin() {
        return Bukkit.getPluginManager().getPlugin("TrailFang");
    }

    void fill(int x0, int x1, int y0, int y1, int z0, int z1, Material m) {
        fill(x0, x1, y0, y1, z0, z1, m.createBlockData());
    }

    void fill(int x0, int x1, int y0, int y1, int z0, int z1, org.bukkit.block.data.BlockData d) {
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) for (int y = y0; y <= y1; y++) world.getBlockAt(x, y, z).setBlockData(d, false);
    }

    void tick() {
        try {
            owner.tick();
            enemy.tick();
            owner.bukkit.setHealth(20);
            enemy.bukkit.setHealth(20);
            if (trial != null) {
                if (trial.step()) return;
                trial.close();
                trial = null;
                settle = 30;
            } else if (settle > 0) {
                settle--;
            } else if (!queue.isEmpty()) {
                queue.poll().run();
            } else {
                say("done");
                Bukkit.shutdown();
            }
        } catch (Throwable t) {
            t.printStackTrace(System.out);
            if (trial != null) trial.close();
            trial = null;
            settle = 30;
        }
    }

    static Object get(Object o, String name) throws Exception {
        for (Class<?> k = o.getClass(); k != null; k = k.getSuperclass()) {
            for (Field f : k.getDeclaredFields()) {
                if (f.getName().equals(name)) {
                    f.setAccessible(true);
                    return f.get(o);
                }
            }
        }
        throw new NoSuchFieldException(name);
    }

    static Object call(Object o, String name, Object... a) throws Exception {
        for (Class<?> k = o.getClass(); k != null; k = k.getSuperclass()) {
            for (Method m : k.getDeclaredMethods()) {
                if (m.getName().equals(name) && m.getParameterCount() == a.length) {
                    m.setAccessible(true);
                    return m.invoke(o, a);
                }
            }
        }
        throw new NoSuchMethodException(name);
    }

    static Object pet(Wolf w) throws Exception {
        return ((Map<?, ?>) get(plugin(), "pets")).get(w.getUniqueId());
    }

    static Object mesh(Wolf w) throws Exception {
        Method state = Class.forName("dev.trailfang.Pack", true, plugin().getClass().getClassLoader()).getDeclaredMethod("state", pet(w).getClass());
        state.setAccessible(true);
        return get(get(state.invoke(null, pet(w)), "precision"), "mesh");
    }

    /** Builds the ground between START and END. The wolves start in the west. */
    void build(String ground, int run) {
        try {
            call(get(plugin(), "meshes"), "forget", world);
        } catch (Exception old) {
            // A version without the mesh.
        }
        fill(-24, 24, F - 6, F + 6, -24, 24, Material.AIR);
        fill(-24, 24, F - 1, F - 1, -24, 24, Material.STONE);
        Random random = new Random(run * 7919L + ground.hashCode());
        switch (ground) {
            case "cut", "gravel", "silent", "cactus" -> {
                fill(-7, 7, F - 6, F - 1, -24, 24, Material.AIR);
                fill(-7, 7, F - 1, F - 1, 0, 0, Material.GLASS);
                if (ground.equals("gravel")) {
                    fill(0, 3, F - 2, F - 2, 0, 0, Material.OAK_PLANKS);
                    fill(0, 3, F - 1, F - 1, 0, 0, Material.GRAVEL);
                }
            }
            case "open" -> {
            }
            // Thin posts everywhere, 0.75 of a block apart at the closest.
            case "rods" -> {
                for (int x = -8; x <= 8; x++) for (int z = -14; z <= 14; z++) if (random.nextInt(100) < 45) fill(x, x, F, F + 1, z, z, Material.END_ROD);
            }
            case "fences" -> {
                for (int x = -8; x <= 8; x += 2) for (int z = -14; z <= 14; z++) if (Math.floorMod(x / 2 + z, 2) == 0) world.getBlockAt(x, F, z).setType(Material.OAK_FENCE, false);
            }
            // Furniture: whatever a player leaves about in a base.
            case "clutter" -> {
                String[] kinds = {"smooth_stone_slab", "oak_stairs[facing=east]", "oak_stairs[facing=north]", "chest", "end_rod", "lectern", "flower_pot", "brewing_stand", "white_carpet", "iron_bars", "oak_fence", "anvil", "lantern", "stone", "hopper", "oak_trapdoor[open=true]", "bell", "white_bed", "enchanting_table"};
                for (int x = -8; x <= 8; x++) for (int z = -14; z <= 14; z++) if (random.nextInt(100) < 40) fill(x, x, F, F, z, z, Bukkit.createBlockData("minecraft:" + kinds[random.nextInt(kinds.length)]));
            }
            // A wall with one opening that a pane narrows down, and a long way round.
            case "narrow" -> {
                fill(0, 0, F, F + 2, -22, 24, Material.STONE);
                fill(0, 0, F, F + 2, 1, 1, Material.AIR);
                fill(0, 0, F, F + 1, 1, 1, Bukkit.createBlockData("minecraft:oak_trapdoor[open=true,facing=south]"));
            }
            // Up on stairs and slabs to a terrace, across it and down again.
            case "terrace" -> {
                fill(-4, 4, F, F + 1, -24, 24, Material.STONE);
                fill(-6, -6, F, F, -24, 24, Bukkit.createBlockData("minecraft:oak_stairs[facing=east]"));
                fill(-5, -5, F, F, -24, 24, Material.STONE);
                fill(-5, -5, F + 1, F + 1, -24, 24, Bukkit.createBlockData("minecraft:oak_stairs[facing=east]"));
                fill(5, 5, F, F, -24, 24, Material.STONE);
                fill(5, 5, F + 1, F + 1, -24, 24, Material.SMOOTH_STONE_SLAB);
                fill(6, 6, F, F, -24, 24, Material.STONE);
                fill(7, 7, F, F, -24, 24, Material.SMOOTH_STONE_SLAB);
            }
            case "chestbridge" -> {
                fill(-6, 6, F - 6, F - 1, -24, 24, Material.AIR);
                fill(-6, 6, F - 1, F - 1, 0, 0, Bukkit.createBlockData("minecraft:chest"));
            }
            case "bridge" -> {
                fill(-6, 6, F - 6, F - 1, -24, 24, Material.AIR);
                fill(-6, 6, F - 1, F - 1, 4, 4, Material.STONE);
            }
            case "wall" -> fill(0, 0, F, F + 2, -14, 24, Material.STONE);
            case "lava" -> fill(-3, 3, F - 1, F - 1, -10, 24, Material.LAVA);
            case "hills" -> {
                for (int x = -8; x <= 8; x++) for (int z = -24; z <= 24; z++) if (random.nextInt(100) < 25) world.getBlockAt(x, F, z).setType(Material.STONE, false);
            }
            default -> throw new IllegalArgumentException(ground);
        }
    }

    final class Trial {
        final String ground, mode;
        final int run;
        final List<Wolf> wolves = new ArrayList<>();
        final double[] walked;
        final int[] arrived;
        final Location[] last;
        int t = -1, ports, falls, still, meshed, combatTicks;
        double time, gap;
        int gaps;
        int ticks;
        final boolean changing;
        int changedAt = -1, changed, steeredAfter;
        boolean hurt;
        final double[] tickTimes = new double[430];

        double tickPercentile(double fraction) {
            if (ticks == 0) return 0;
            return tickTimes[(int) Math.ceil(ticks * fraction) - 1];
        }

        Trial(String ground, String mode, int n, int run) {
            this.ground = ground;
            this.mode = mode;
            this.run = run;
            this.changing = List.of("cut", "gravel", "silent", "cactus").contains(ground);
            if (changing && n != 1) throw new IllegalArgumentException("One wolf per change trial");
            build(ground, run);
            this.walked = new double[n];
            this.arrived = new int[n];
            this.last = new Location[n];
            java.util.Arrays.fill(this.arrived, -1);
            // The owner waits next to the wolves until they are ready.
            owner.place(!mode.equals("chase") ? START + 1.5 : START - 4, F, 0.5, true);
            enemy.place(!mode.equals("chase") ? 40.5 : END, F, !mode.equals("chase") ? 40.5 : 0.5, true);
            for (int i = 0; i < n; i++) {
                wolves.add(world.spawn(new Location(world, START - 1.2 * (i / 3), F, 0.5 + (i % 3 - 1) * (n == 1 ? 0 : 1.2)), Wolf.class, w -> {
                    w.setAdult();
                    w.setTamed(true);
                    w.setOwner(owner.bukkit);
                    w.setSitting(false);
                    w.getAttribute(Attribute.MAX_HEALTH).setBaseValue(400);
                    w.setHealth(400);
                }));
            }
        }

        Location goal() {
            return new Location(world, END, F, 0.5);
        }

        void change() {
            changedAt = t;
            for (int x = 0; x < 4; x++) {
                var floor = world.getBlockAt(x, F - 1, 0);
                switch (ground) {
                    case "cut" -> { if (owner.bukkit.breakBlock(floor)) changed++; }
                    case "gravel" -> { if (owner.bukkit.breakBlock(floor.getRelative(0, -1, 0))) changed++; }
                    case "silent" -> { floor.setType(Material.AIR, false); changed++; }
                    case "cactus" -> { floor.getRelative(0, 1, 0).setType(Material.CACTUS, false); changed++; }
                }
            }
        }

        boolean step() throws Exception {
            t++;
            boolean follow = !mode.equals("chase");
            if (mode.equals("follow") && t == 30) owner.place(END, F, 0.5, true);
            // The owner strolls to the other side and back, straight through whatever stands there.
            if (mode.equals("walk") && t >= 30) {
                double p = (t - 30) * 0.216 % 48;
                owner.place(START + 1.5 + (p < 24 ? p : 48 - p), F, 0.5, true);
            }
            if (!follow) {
                if (t == 5) for (Wolf w : wolves) call(pet(w), "makeHostile", enemy.bukkit.getUniqueId());
                if (t == 20 || t == 32) owner.bukkit.damage(3, enemy.bukkit);
                enemy.look(enemy.bukkit.getLocation().add(9, 1.6, 0));
            }
            // A wolf that has just been spawned is not on the ground yet and would refuse to look for a path.
            if (t == 10 && wolves.size() == 1 && follow) plans();
            if (t < 30) return true;
            Player to = follow ? owner.bukkit : enemy.bukkit;
            boolean all = true;
            for (int i = 0; i < wolves.size(); i++) {
                Wolf w = wolves.get(i);
                Location at = w.getLocation();
                if (changing && changedAt < 0 && at.getX() >= -4.5 && at.getX() < -1.5) change();
                if (changing && w.getHealth() < 399.99) hurt = true;
                if (last[i] != null && arrived[i] < 0) {
                    double step = Math.hypot(at.getX() - last[i].getX(), at.getZ() - last[i].getZ());
                    walked[i] += step;
                    if (step < 0.03) still++;
                }
                last[i] = at;
                if (at.getY() < F - 1.5) falls++;
                if (mode.equals("walk")) {
                    gap += at.distance(to.getLocation());
                    gaps++;
                    continue;
                }
                double reach = follow ? 3.4 : 2.0;
                if (arrived[i] < 0 && at.distance(to.getLocation()) < reach) arrived[i] = t - 30;
                all &= arrived[i] >= 0;
            }
            for (int i = 0; i < wolves.size(); i++) {
                Wolf w = wolves.get(i);
                Location at = w.getLocation();
                try {
                    Object route = mesh(w);
                    if ((boolean) call(route, "steering", (long) get(plugin(), "time"))) {
                        meshed++;
                        if (combatMode != null && combatMode.getBoolean(route)) combatTicks++;
                        if (changedAt >= 0) steeredAfter++;
                    }
                } catch (NoSuchFieldException old) {
                    // A version without the mesh.
                }
                if (dump && i == 0) {
                    var path = w.getPathfinder().getCurrentPath();
                    Object mesh = mesh(w);
                    say(String.format("  t=%d %.2f %.2f %.2f v=%.3f ground=%s path=%s next=%s marks=%s", t, at.getX(), at.getY() - F, at.getZ(), Math.hypot(w.getVelocity().getX(), w.getVelocity().getZ()), w.isOnGround(), path == null ? "-" : path.getPoints().size(), get(mesh, "next"), get(mesh, "marks")));
                    if (t % 20 == 0) {
                        StringBuilder b = new StringBuilder("  near");
                        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
                            var block = at.getBlock().getRelative(x, 0, z);
                            if (!block.isEmpty()) b.append(' ').append(block.getX()).append(',').append(block.getZ()).append(' ').append(block.getBlockData().getAsString()).append(block.getCollisionShape().getBoundingBoxes());
                        }
                        say(b.toString());
                    }
                }
            }
            return t < (changing ? 185 : 430) && (!all || mode.equals("walk"));
        }

        void close() {
            double way = 0;
            int got = 0, sum = 0;
            if (mode.equals("walk")) {
                got = wolves.size();
                way = gap / gaps * got;
            }
            for (int i = 0; i < wolves.size(); i++) {
                if (arrived[i] < 0) continue;
                got++;
                way += walked[i];
                sum += arrived[i];
            }
            if (changing) {
                say("CHANGE " + ground + " " + mode + " #" + run + " tick " + changedAt + " blocks " + changed
                    + " after " + steeredAfter + " hurt " + hurt + " floor " + world.getBlockAt(0, F - 1, 0).getType());
            }
            Arrays.sort(tickTimes, 0, ticks);
            say(String.format("%-11s %-6s n%d #%d arrived %d/%d ticks %.0f way %.1f still %d ports %d falls %d meshed %d ms/tick %.3f p50 %.3f p95 %.3f followMesh %d combatMesh %d", ground, mode, wolves.size(), run, got, wolves.size(), got == 0 ? -1 : (double) sum / got, got == 0 ? -1 : way / got, still, ports, falls, meshed, ticks == 0 ? 0 : time / ticks, tickPercentile(.50), tickPercentile(.95),
                    combatMode == null ? -1 : meshed - combatTicks, combatMode == null ? -1 : combatTicks));
            for (Wolf w : wolves) w.remove();
        }

        /** What one search on the mesh costs, on new and on known ground, and how long its route is. */
        void plans() {
            try {
                Wolf w = wolves.getFirst();
                Location from = w.getLocation(), to = goal();
                Class<?> kind = Class.forName("dev.trailfang.HitboxMeshes", true, plugin().getClass().getClassLoader());
                Constructor<?> make = kind.getDeclaredConstructor();
                make.setAccessible(true);
                Class<?> point = Class.forName("dev.trailfang.HitboxMesh$Point", true, kind.getClassLoader());
                Constructor<?> p = point.getDeclaredConstructor(double.class, double.class, double.class);
                p.setAccessible(true);
                Object a = p.newInstance(from.getX(), from.getY(), from.getZ()), b = p.newInstance(to.getX(), to.getY(), to.getZ());
                double[][] samples = new double[2][12];
                double[] length = new double[1];
                int looked = 0;
                for (int n = 0; n < 12; n++) {
                    Object mesh = call(make.newInstance(), "of", world, 1L);
                    Constructor<?> search = Class.forName("dev.trailfang.HitboxMesh$Search", true, kind.getClassLoader()).getDeclaredConstructors()[0];
                    search.setAccessible(true);
                    for (int k = 0; k < 2; k++) {
                        long start = System.nanoTime();
                        Object s = search.newInstance(mesh, a, b, 6000);
                        call(s, "run", Integer.MAX_VALUE);
                        List<?> marks = (List<?>) call(s, "route");
                        double took = (System.nanoTime() - start) / 1e6;
                        samples[k][n] = took;
                        looked = (int) get(s, "looked");
                        length[0] = 0;
                        double x = from.getX(), z = from.getZ();
                        for (Object m : marks) {
                            Object at = get(m, "at");
                            double nx = (double) get(at, "x"), nz = (double) get(at, "z");
                            length[0] += Math.hypot(nx - x, nz - z);
                            x = nx;
                            z = nz;
                        }
                    }
                }
                for (double[] trial : samples) Arrays.sort(trial);
                double cold = (samples[0][5] + samples[0][6]) / 2;
                double warm = (samples[1][5] + samples[1][6]) / 2;
                say(String.format("PLAN %-11s #%d mesh way %.1f cold %.3f ms warm %.3f ms looked %d (median of 12)", ground, run, length[0], cold, warm, looked));
            } catch (ClassNotFoundException old) {
                // A version without the mesh.
            } catch (Exception e) {
                e.printStackTrace(System.out);
            }
        }
    }

    @EventHandler
    public void end(ServerTickEndEvent e) {
        if (trial != null && trial.t > 30) {
            trial.time += e.getTickDuration();
            trial.tickTimes[trial.ticks++] = e.getTickDuration();
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void spawn(CreatureSpawnEvent e) {
        if (e.getSpawnReason() != CreatureSpawnEvent.SpawnReason.CUSTOM) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void port(EntityTeleportEvent e) {
        if (trial != null && trial.wolves.contains(e.getEntity())) trial.ports++;
    }
}
