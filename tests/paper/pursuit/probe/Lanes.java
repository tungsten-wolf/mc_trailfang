package probe;

import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

/** Wolves on ways one block wide. plan.txt: "ground mode wolves repeats" per line. */
public final class Lanes extends JavaPlugin implements Listener {
    static final int F = 100;
    final ArrayDeque<Runnable> queue = new ArrayDeque<>();
    World world; Fake owner, enemy; Trial trial; int settle; boolean dump = System.getProperty("dump") != null;

    @Override public void onEnable() { getServer().getPluginManager().registerEvents(this, this); Bukkit.getScheduler().runTaskLater(this, this::prepare, 40); }
    void prepare() {
        try {
            world = Bukkit.getWorlds().getFirst(); world.setDifficulty(Difficulty.NORMAL); world.setTime(18000);
            for (int x = -6; x <= 6; x++) for (int z = -3; z <= 3; z++) world.addPluginChunkTicket(x, z, this);
            fill(-70, 70, F - 12, F + 6, -30, 30, Material.AIR);
            owner = new Fake("ProbeOwner", world, 0.5, F, -26.5); enemy = new Fake("ProbeEnemy", world, 60.5, F, 26.5);
            for (String line : Files.readAllLines(Path.of("plan.txt"))) {
                String[] p = line.trim().split("\\s+"); if (p.length < 4 || p[0].startsWith("#")) continue;
                for (int i = 0; i < Integer.parseInt(p[3]); i++) { int run = i; queue.add(() -> trial = new Trial(p[0], p[1], Integer.parseInt(p[2]), run)); }
            }
            say("ready " + queue.size() + " trials, TrailFang " + (plugin() == null ? "none" : plugin().getPluginMeta().getVersion()));
            Bukkit.getScheduler().runTaskTimer(this, this::tick, 40, 1);
            if (System.getProperty("realtime") == null) Bukkit.getServerTickManager().requestGameToSprint(2_000_000);
        } catch (Throwable t) { t.printStackTrace(); Bukkit.shutdown(); }
    }
    void say(String s) { System.out.println("PROBE " + s); }
    org.bukkit.plugin.Plugin plugin() { return Bukkit.getPluginManager().getPlugin("TrailFang"); }
    void fill(int x0, int x1, int y0, int y1, int z0, int z1, Material m) { var d = m.createBlockData(); for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) for (int y = y0; y <= y1; y++) world.getBlockAt(x, y, z).setBlockData(d, false); }
    void tick() {
        try {
            owner.tick(); enemy.tick(); owner.bukkit.setHealth(20); enemy.bukkit.setHealth(20);
            if (trial != null) { if (trial.step()) return; trial.close(); trial = null; settle = 30; }
            else if (settle > 0) settle--;
            else if (!queue.isEmpty()) queue.poll().run();
            else { say("done"); Bukkit.shutdown(); }
        } catch (Throwable t) { t.printStackTrace(System.out); if (trial != null) trial.close(); trial = null; settle = 30; }
    }
    static Object get(Object o, String name) throws Exception {
        for (Class<?> k = o.getClass(); k != null; k = k.getSuperclass()) for (Field f : k.getDeclaredFields()) if (f.getName().equals(name)) { f.setAccessible(true); return f.get(o); }
        throw new NoSuchFieldException(name);
    }
    static Object call(Object o, String name, Object... a) throws Exception {
        for (Class<?> k = o instanceof Class<?> c ? c : o.getClass(); k != null; k = k.getSuperclass()) for (Method m : k.getDeclaredMethods()) if (m.getName().equals(name) && m.getParameterCount() == a.length) { m.setAccessible(true); return m.invoke(o instanceof Class<?> ? null : o, a); }
        throw new NoSuchMethodException(name);
    }
    Object pet(Wolf w) throws Exception { return ((Map<?, ?>) get(plugin(), "pets")).get(w.getUniqueId()); }

    final class Trial {
        final String ground, mode; final int run; final List<Wolf> wolves = new ArrayList<>(); int t = -1, bites, hits, ports, first = -1, near, overlap, swing; double far; StringBuilder line = new StringBuilder(); int limit; boolean own, bow;
        final double start = -40.5;
        Trial(String ground, String mode, int n, int run) {
            this.ground = ground; this.mode = mode; this.run = run; random = new Random(run * 7919L + n * 31 + ground.hashCode()); own = mode.startsWith("follow"); bow = mode.startsWith("bow"); limit = own ? 480 : bow ? 300 : mode.equals("hold") || mode.equals("walkout") || mode.equals("leave") ? 600 : mode.equals("away") || mode.equals("watch") || mode.equals("back") ? 200 : mode.startsWith("kite") ? 600 : mode.equals("duel") || mode.equals("human") ? 400 : mode.equals("hop") ? 480 : 240;
            fill(-70, 70, F - 6, F + 6, -14, 14, Material.AIR);
            fill(-70, 70, F - 6, F - 6, -14, 14, Material.STONE);
            if (ground.equals("mouthhall")) { fill(-60, 60, F - 1, F - 1, -12, 12, Material.STONE); fill(-31, 60, F, F + 2, -3, -1, Material.STONE); fill(-31, 60, F, F + 2, 1, 3, Material.STONE); }
            else if (ground.equals("mouth")) { fill(-60, -32, F - 1, F - 1, -12, 12, Material.STONE); fill(-31, 60, F - 1, F - 1, 0, 0, Material.STONE); }
            else if (ground.startsWith("rod") || ground.startsWith("lectern")) { boolean flat = ground.equals("rodflat"); fill(-60, 60, F - 1, F - 1, flat ? -12 : 0, flat ? 12 : 0, Material.GLASS); world.getBlockAt(-37, F, 0).setType(ground.startsWith("lectern") ? Material.LECTERN : Material.END_ROD, false); if (ground.endsWith("hole")) fill(-36, -34, F - 1, F - 1, 0, 0, Material.AIR); if (ground.endsWith("lava")) world.getBlockAt(-36, F, 0).setType(Material.LAVA, false); if (ground.endsWith("roof")) world.getBlockAt(-37, F + 2, 0).setType(Material.GLASS, false); }
            else if (ground.equals("bridge")) fill(-60, 60, F - 1, F - 1, 0, 0, Material.STONE);
            else if (ground.equals("causeway")) { fill(-60, 60, F - 5, F - 1, -12, 12, Material.WATER); fill(-60, 60, F - 1, F - 1, 0, 0, Material.STONE); fill(-61, -61, F - 5, F - 1, -13, 13, Material.STONE); fill(61, 61, F - 5, F - 1, -13, 13, Material.STONE); fill(-61, 61, F - 5, F - 1, -13, -13, Material.STONE); fill(-61, 61, F - 5, F - 1, 13, 13, Material.STONE); }
            else { fill(-60, 60, F - 1, F - 1, -12, 12, Material.STONE); if (!ground.equals("open")) { int h = ground.equals("tunnel") ? 1 : 2; fill(-60, 60, F, F + h, -3, -1, Material.STONE); fill(-60, 60, F, F + h, 1, 3, Material.STONE); if (h == 1) fill(-60, 60, F + 2, F + 2, -3, 3, Material.STONE); } }
            owner.place(own ? start + 3 : start - 5, F, 0.5, true); enemy.place(60.5, F, 0.5, true); enemy.bukkit.getInventory().setItemInMainHand(ItemStack.of(own ? Material.AIR : bow ? Material.BOW : Material.IRON_SWORD)); if (bow) enemy.bukkit.getInventory().setItem(9, ItemStack.of(Material.ARROW, 64));
            for (int i = 0; i < n; i++) wolves.add(world.spawn(new Location(world, start - 1.2 * i, F, 0.5), Wolf.class, w -> { w.setAdult(); w.setTamed(true); w.setOwner(owner.bukkit); w.setSitting(false); w.getAttribute(Attribute.MAX_HEALTH).setBaseValue(400); w.setHealth(400); }));
        }
        final Set<UUID> fallen = new HashSet<>(); int b250 = -1, h250 = -1; int delay; final Random random; Location spot;
        void strike(boolean hit) { new io.papermc.paper.event.player.PlayerArmSwingEvent(enemy.bukkit, org.bukkit.inventory.EquipmentSlot.HAND).callEvent(); if (hit) { hits++; nearest().setNoDamageTicks(0); enemy.bukkit.attack(nearest()); } else misses++; }
        int misses; boolean turned(int k) { return (k - 250) % 55 >= 40; }
        double ex(int t) {
            if (own) { double p = Math.max(0, t - 20) * .216 % 150; return start + 3 + (p < 75 ? p : 150 - p); }
            if (bow) return start + (mode.equals("bownear") ? 9 : 20);
            if (mode.equals("flee")) return start + 8 + Math.max(0, t - 45) * .21;
            if (mode.equals("far")) return start + 18;
            if (mode.equals("away")) return start + 8; if (mode.equals("watch") || mode.equals("back")) return start + 6.96; if (mode.startsWith("kite")) { double q = start + 12; for (int k = 250; k <= t; k++) if (!turned(k)) q += mode.equals("kitesprint") ? .28 : .21; return q; }
            if (mode.equals("walkout")) return Math.max(-34.5, start + 12 - Math.max(0, t - 250) * .18);
            if (mode.equals("leave")) return start + 12 + Math.max(0, t - 250) * .21;
            return start + 12;
        }
        Wolf nearest() { Wolf b = null; for (Wolf w : wolves) if (b == null || w.getLocation().distanceSquared(enemy.bukkit.getLocation()) < b.getLocation().distanceSquared(enemy.bukkit.getLocation())) b = w; return b; }
        boolean step() throws Exception {
            t++; Fake who = own ? owner : enemy; double x = ex(t), z = .5; double y = F;
            if (mode.equals("hop") && t >= 40) { int n = t / 40, k = t % 40; double p = Math.min(1, k / 8.0); z += 2.2 * (n % 2 == 1 ? p : 1 - p); if (Math.floor(z) != 0) y = F - 1.5; }
            who.place(x, y, z, true);
            if (!own) owner.place(start - 5, F, 0.5, true);
            if (own) { boolean out = Math.max(0, t - 20) * .216 % 150 < 75; boolean east = out != mode.equals("followback"); who.look(new Location(world, x + (east ? 9 : -9), F + 1.6, z)); }
            else if (mode.equals("flee") || mode.equals("away") || mode.startsWith("kite") && t >= 250 && !turned(t) || mode.equals("back") && t < 60 || mode.equals("leave") && t >= 250) who.look(new Location(world, x + 9, F + 1.6, z));
            else { Location a = nearest().getLocation(); who.look(a.clone().add(0, .42, 0));
                if (bow && t > 45) { int k = (t - 46) % 24; if (k == 0) enemy.draw(); if (k == 22) { double d = a.distance(enemy.bukkit.getLocation()); Location aim = a.clone().add(0, .42 + .025 * Math.pow(d / 3, 2), 0); if (spot != null) aim.add(a.clone().subtract(spot).toVector().setY(0).multiply(d / 3)); who.look(aim); enemy.loose(); misses++; } spot = a; }
                if (mode.equals("duel") && t > 45 && --swing <= 0 && nearest().getLocation().distance(enemy.bukkit.getLocation()) < 3.2) { swing = 13; strike(true); }
                if ((mode.equals("human") || mode.startsWith("kite") && (t < 250 || turned(t)) || mode.equals("watch") || mode.equals("back") && t >= 60 || mode.equals("hold") || mode.equals("walkout") || mode.equals("leave")) && t > 45) { swing--; boolean in = nearest().getLocation().distance(enemy.bukkit.getLocation()) < 3.2;
                    if (delay > 0) { if (--delay == 0) { swing = 13; strike(in && random.nextDouble() < .8); } } else if (in && swing <= 0) delay = 3 + random.nextInt(4); } }
            if (!own && plugin() == null && t >= 5) for (Wolf w : wolves) if (w.getTarget() == null) w.setTarget(enemy.bukkit);
            if (!own && t == 5 && plugin() != null) for (Wolf w : wolves) call(pet(w), "makeHostile", enemy.bukkit.getUniqueId());
            if (!own && !Boolean.getBoolean("nodmg") && (t == 20 || t == 32)) owner.bukkit.damage(3, enemy.bukkit);
            for (Wolf w : wolves) if (w.getLocation().getY() < F - 1.6) fallen.add(w.getUniqueId()); if (t == 250) { b250 = bites; h250 = hits; }
            double least = 99; for (Wolf w : wolves) { double d = w.getLocation().distance(who.bukkit.getLocation()); least = Math.min(least, d); far = Math.max(far, d); }
            if (least < 2.5) near++; if (least < .6) overlap++;
            if (t % 10 == 9) line.append(String.format("%.0f ", wolves.getFirst().getLocation().distance(who.bukkit.getLocation())));
            if (dump) { Wolf w = wolves.get(Integer.getInteger("who", 0)); Object c = plugin() == null ? null : pet(w); Location a = w.getLocation(); var path = w.getPathfinder().getCurrentPath(); Object s = c == null ? null : call(Class.forName("dev.trailfang.Pack", true, plugin().getClass().getClassLoader()), "state", c);
                StringBuilder b = new StringBuilder(); if (path != null) { b.append(path.getNextPointIndex()).append("/").append(path.getPoints().size()); for (Location q : path.getPoints()) b.append(String.format(" %.1f,%.0f,%.1f", q.getX(), q.getY(), q.getZ())); }
                Object goal = c == null ? null : get(c, "goal"); StringBuilder run = new StringBuilder(); for (var g : Bukkit.getMobGoals().getRunningGoals(w)) run.append(g.getKey().getNamespacedKey().getKey()).append(' ');
                say(String.format("%s t=%d w=%.2f,%.2f,%.2f v=%.3f,%.3f foe=%.2f d=%.1f target=%s goals=[%s] path=%s sgoal=%s ctl=%s focus=%s | %s", ground + "-" + mode, t, a.getX(), a.getY() - F, a.getZ(), w.getVelocity().getX(), w.getVelocity().getZ(), x, least, w.getTarget() == null ? "-" : w.getTarget().getName(), run, b, s == null ? null : get(s, "goal") instanceof Location q ? String.format("%.1f,%.1f", q.getX(), q.getZ()) : "-", s == null ? null : get(s, "controlling"), c == null ? null : get(c, "focus") != null, dbg())); }
            return t < limit && wolves.getFirst().isValid();
        }
        String dbg() { try { Class<?> k = Class.forName("dev.trailfang.Dbg", true, plugin().getClass().getClassLoader()); StringBuilder b = (StringBuilder) k.getField("log").get(null); String r = b.toString(); b.setLength(0); return r; } catch (Throwable e) { return ""; } }
        void close() { for (Entity e : world.getEntitiesByClass(AbstractArrow.class)) e.remove(); say(String.format("%-9s %-10s n%d #%d first %4d bites %2d hits %2d miss %2d near %3d ports %2d overlap %3d far %4.1f falls %d at250 %d/%d | %s", ground, mode, wolves.size(), run, first, bites, hits, misses, near, ports, overlap, far, fallen.size(), b250, h250, line)); for (Wolf w : wolves) w.remove(); }
    }
    @EventHandler(priority = EventPriority.MONITOR) public void target(EntityTargetEvent e) { if (dump && trial != null && trial.wolves.contains(e.getEntity())) { StringBuilder b = new StringBuilder(); for (var q : new Throwable().getStackTrace()) if (q.getClassName().startsWith("dev.trailfang")) b.append(q.getFileName()).append(':').append(q.getLineNumber()).append(' '); say("TARGET t=" + trial.t + " " + (e.getTarget() == null ? "none" : e.getTarget().getName()) + " " + e.getReason() + " cancelled=" + e.isCancelled() + " by " + b); } }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true) public void shot(EntityDamageByEntityEvent e) { if (trial != null && trial.bow && e.getDamager() instanceof AbstractArrow && trial.wolves.contains(e.getEntity())) { trial.hits++; trial.line.append(String.format("[%d:%.1f] ", trial.t, e.getEntity().getLocation().distance(trial.bow ? enemy.bukkit.getLocation() : e.getEntity().getLocation()))); } }
    @EventHandler(ignoreCancelled = true) public void spawn(CreatureSpawnEvent e) { if (e.getSpawnReason() != CreatureSpawnEvent.SpawnReason.CUSTOM) e.setCancelled(true); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true) public void port(EntityTeleportEvent e) { if (trial != null && trial.wolves.contains(e.getEntity())) trial.ports++; }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true) public void bite(EntityDamageByEntityEvent e) { if (trial != null && e.getEntity() == enemy.bukkit && e.getDamager() instanceof Wolf) { trial.bites++; if (trial.first < 0) trial.first = trial.t; } }
}
