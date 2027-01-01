package probe;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/** Someone without a client starts every /guard try scene, does roughly what it says and stops it again. */
public final class SceneProbe extends JavaPlugin implements Listener {
    private static final List<String> ALL = List.of("water", "late", "build", "push", "fire", "meal", "team", "climb", "coats", "dig", "horn", "fort", "bow", "forage", "revenge");
    private final List<String> scenes = Arrays.asList(System.getProperty("scenes", String.join(",", ALL)).split(","));
    private World world;
    private Fake owner;
    private int n = -1, t, bites, hits, doused, wolfDeaths, teleports, away;
    private int idle;
    private long began;
    private Location start, bed;
    private double low;
    private String story = "";
    /** Ticks in which two wolves stood in each other, flew without looking there, ran on after a fire, or stood near the owner. Blocks placed. */
    private int merged, astray, scared, near, laid;
    private double top;
    private final java.util.Map<Wolf, Location> was = new java.util.HashMap<>();

    /** How the wolves look to somebody who watches them. */
    private void watch(Player p) {
        for (int i = 0; i < pack.size(); i++) {
            var w = pack.get(i);
            if (!w.isValid()) continue;
            Location at = w.getLocation(), old = was.put(w, at);
            for (int k = i + 1; k < pack.size(); k++) if (pack.get(k).isValid() && pack.get(k).getLocation().distance(at) < .45) merged++;
            if (at.distance(p.getLocation()) < 3) near++;
            if (old == null) continue;
            double dx = at.getX() - old.getX(), dz = at.getZ() - old.getZ(), v = Math.hypot(dx, dz);
            if (v > 1.5) continue;
            top = Math.max(top, v);
            if (!w.isOnGround() && !w.isInWater() && v > .12) {
                double turn = Math.toDegrees(Math.atan2(-dx, dz)) - w.getBodyYaw();
                if (Math.abs(((turn % 360) + 540) % 360 - 180) > 50) astray++;
            }
            if (w.getFireTicks() <= 0 && v > .36) scared++;
        }
    }
    private List<Wolf> pack = List.of();
    private final List<Location> seats = new ArrayList<>();

    private void check(boolean ok, String what) { getLogger().info("PROBE " + (ok ? "ok " : "FAIL ") + what); }

    @Override public void onEnable() {
        world = Bukkit.getWorlds().getFirst();
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getServerTickManager().setTickRate(Integer.getInteger("rate", 200));
        Bukkit.getScheduler().runTaskTimer(this, this::tick, 40, 1);
    }

    private static int length(String scene) {
        return switch (scene) { case "revenge" -> 3600; case "forage" -> 1800; case "build" -> 700; case "climb", "coats", "dig", "fort", "bow", "water", "late", "horn" -> 900; default -> 400; };
    }

    private void tick() {
        try {
            if (owner == null) {
                owner = new Fake(new UUID(7, 22), "Tester", world, -5.5, 80, .5);
                bed = new Location(world, 5, -60, 5);
                owner.bukkit.setRespawnLocation(bed, true);
                next();
                return;
            }
            if (n >= scenes.size()) return;
            if (t == 0 && !pack.stream().allMatch(w -> w.isValid() && w.getTicksLived() > 5)) {
                owner.tick();
                if (++idle == 4000) throw new IllegalStateException("The wolves of " + scenes.get(n) + " never move");
                return;
            }
            if (t == 0) getLogger().info("PROBE ok " + scenes.get(n) + " comes to life in " + (System.nanoTime() - began) / 1_000_000 + " ms");
            t++;
            var p = owner.bukkit;
            String s = scenes.get(n);
            if (!p.isDead()) act(s, p);
            watch(p);
            owner.tick();
            if (t == 5) owner.read.clear(); // What was said before the scene leaves the server late.
            boolean over = t > 5 && owner.read.stream().map(PlainTextComponentSerializer.plainText()::serialize).anyMatch(m -> m.contains("어땠나요"));
            if (t == length(s) || over && t > 0) end(s, over);
        } catch (Throwable e) {
            getLogger().log(java.util.logging.Level.SEVERE, "PROBE FAIL", e);
            Bukkit.shutdown();
        }
    }

    private void last() {
        owner.drain();
        var lines = owner.read.stream().map(PlainTextComponentSerializer.plainText()::serialize).toList();
        check(lines.stream().filter(l -> l.matches(".*\\[\\d+\\. .*")).count() == ALL.size(), "the menu lists every scene");
        for (var l : lines) getLogger().info("menu " + l);
        Bukkit.dispatchCommand(owner.bukkit, "guard 1");
        check(world.getEntitiesByClass(Wolf.class).size() == 1, "a duel still starts");
        Bukkit.dispatchCommand(owner.bukkit, "guard stop");
        getLogger().info("PROBE done");
        Bukkit.shutdown();
    }

    private void next() {
        if (++n >= scenes.size()) {
            Bukkit.dispatchCommand(owner.bukkit, "guard note 사다리에서  조금 어색함");
            Bukkit.dispatchCommand(owner.bukkit, "guard try");
            Bukkit.getScheduler().runTaskLater(this, this::last, 5);
            return;
        }
        var p = owner.bukkit;
        if (p.isDead()) p.spigot().respawn();
        p.setHealth(20);
        t = bites = hits = doused = wolfDeaths = teleports = away = merged = astray = scared = near = laid = 0;
        top = 0;
        was.clear();
        low = 1;
        story = "";
        owner.drain();
        owner.read.clear();
        owner.heard.clear();
        var kit = p.getInventory();
        kit.clear();
        kit.setItem(0, ItemStack.of(Material.IRON_SWORD));
        kit.setArmorContents(new ItemStack[] {ItemStack.of(Material.IRON_BOOTS), null, ItemStack.of(Material.IRON_CHESTPLATE), ItemStack.of(Material.IRON_HELMET)});
        String s = scenes.get(n);
        idle = 0;
        long before = began = System.nanoTime();
        Bukkit.dispatchCommand(p, "guard try " + s);
        long ms = (System.nanoTime() - before) / 1_000_000;
        start = p.getLocation();
        pack = List.copyOf(world.getEntitiesByClass(Wolf.class));
        seats.clear();
        for (var w : pack) seats.add(w.getLocation());
        int wanted = switch (s) { case "climb" -> 2; case "water", "late", "build", "fire", "meal", "horn", "dig" -> 3; default -> 4; };
        check(pack.size() == wanted, s + " starts with " + pack.size() + " wolves in " + ms + " ms");
        check(pack.stream().allMatch(w -> w.getLocation().getBlock().isPassable() && !w.isInWater() && !w.getLocation().add(0, -1, 0).getBlock().isPassable()), s + " wolves stand on the ground");
        check(start.getBlock().isPassable() && start.clone().add(0, 1, 0).getBlock().isPassable(), s + " the player has room at " + start.toVector());
        if (s.equals("coats")) getLogger().info("PROBE result coats " + pack.stream().map(w -> w.getEquipment().getItem(EquipmentSlot.BODY)).map(i -> i.getType() + " " + i.getItemMeta().getAsString().length()).toList());
    }

    /** Towards a point in a straight line, at the pace of a player. */
    private void go(double x, double y, double z, double pace) {
        var at = owner.bukkit.getLocation();
        double dx = x - at.getX(), dy = y - at.getY(), dz = z - at.getZ(), d = Math.sqrt(dx * dx + dy * dy + dz * dz), k = d < pace ? 1 : pace / d;
        owner.place(at.getX() + dx * k, at.getY() + dy * k, at.getZ() + dz * k, true);
    }
    private Wolf nearest(double range) {
        Wolf best = null;
        for (var w : pack) if (w.isValid() && w.getLocation().distance(owner.bukkit.getLocation()) < range && owner.bukkit.hasLineOfSight(w)
                && (best == null || w.getLocation().distance(owner.bukkit.getLocation()) < best.getLocation().distance(owner.bukkit.getLocation()))) best = w;
        return best;
    }
    private double sx(double x) { return 640.5 + x; }

    private void act(String s, Player p) throws Exception {
        for (var w : pack) if (w.isValid()) low = Math.min(low, w.getHealth() / w.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH).getValue());
        if (Boolean.getBoolean("trace") && (t < 100 && t % 6 == 0 || t % 50 == 0)) getLogger().info("TRACE " + t + where(s) + pack.stream().map(w -> (w.isSitting() ? "sits " : "stands ")).toList());
        switch (s) {
            case "water" -> { if (t > 20) { double x = Math.min(sx(8), p.getX() + .12); owner.place(x, x < sx(-2.5) ? 64 : 62.9, .5, false); } fight(p); }
            case "late", "horn" -> {
                if (s.equals("late")) owner.place(p.getX(), 62.9, p.getZ(), false);
                fight(p);
            }
            case "push" -> { if (t >= 40 && t % 60 == 40 && t / 60 < 4) {
                int i = t / 60;
                var w = pack.stream().sorted(java.util.Comparator.comparingDouble(Entity::getZ)).toList().get(i);
                owner.place(w.getX() - 1.6, 64, w.getZ(), true);
                owner.look(w.getLocation().add(0, .4, 0));
                p.attack(w);
                if (Boolean.getBoolean("trace")) getLogger().info("TRACE " + w.isValid() + " " + w.getNoDamageTicks() + " " + w.isValid() + " age " + w.getTicksLived() + " cool " + p.getAttackCooldown() + " dmg " + p.getAttribute(org.bukkit.attribute.Attribute.ATTACK_DAMAGE).getValue() + " " + w.getOwner() + " direct " + w.getLocation() + p.getLocation());
                story += " hit " + w.getCollarColor() + " " + w.getVelocity().length();
            } }
            case "fire" -> { if (t == 80) for (var w : pack) {
                boolean burns = w.getFireTicks() > 0;
                double hp = w.getHealth();
                owner.look(w.getLocation());
                p.attack(w);
                if (burns && w.getFireTicks() <= 0 && w.getHealth() == hp) doused++;
            } }
            case "climb" -> {
                double x = p.getX() - 640.5;
                if (t > 40 && t < 400) { if (x < 2.4) go(sx(2.5), 64, .5, .2); else if (p.getY() < 72 && x < 3) go(sx(2.6), 72, .5, .12); else go(sx(15), 72, .5, .2); }
                if (t == 420) story += where("across");
                if (t > 420 && t < 700) { if (p.getY() > 70 && x < 19) go(sx(19.5), 72, .5, .25); else if (p.getY() > 63) go(sx(20), 63, .5, .5); else if (x < 28) go(sx(28), 63, .5, .1); }
                if (t == 700) story += where("water");
            }
            case "dig" -> {
                // Fourteen blocks in at the pace of somebody who digs, and out again. Then up the steps, and down the cliff.
                int n = (t - 41) / 8, x = 2 + n / 2;
                if (t > 40 && x < 16) {
                    owner.place(Math.min(sx(x - 1.5), sx(x - 1)), 64, .5, true);
                    var b = world.getBlockAt(640 + x, 65 - n % 2, 0);
                    owner.look(b.getLocation().add(.5, .5, .5));
                    if (t % 8 == 0 && !b.isPassable()) { new org.bukkit.event.block.BlockBreakEvent(b, p).callEvent(); b.setType(Material.AIR, false); }
                    top = Math.max(top, pack.stream().filter(w -> w.getY() < 65.5 && w.getX() > sx(1.6) && Math.abs(w.getZ() - .5) < 1).count());
                }
                if (t == 265) story += where("digging") + " in the tunnel at most " + (int) top;
                if (t > 265 && t < 380) go(sx(-2), 64, .5, .2);
                if (t == 440) story += where("out");
                if (t > 440 && t < 520) go(sx(6), 64, -12.5, .2);
                if (t > 520 && t < 620) { double z = p.getZ(); go(sx(6), z < -8.6 ? 64 : z < -7.6 ? 65 : z < -6.6 ? 66 : 68, 5.5, .2); if (p.getZ() > -9 && p.getZ() < -5) owner.place(p.getX(), 64 + Math.clamp((int) Math.floor(p.getZ()) + 10, 0, 4), p.getZ(), true); }
                if (t == 660) story += where("on top");
                if (t == 661) owner.place(sx(6), 64, 10.5, true);
                if (t == 860) story += where("below");
            }
            case "coats" -> {
                var turtle = pack.stream().filter(w -> w.getCollarColor() == org.bukkit.DyeColor.RED).findFirst().get();
                if (t == 80) owner.place(turtle.getX() - 1.5, 64, turtle.getZ(), true);
                if (t == 82) { p.getInventory().setItemInMainHand(null); owner.click(turtle, net.minecraft.world.InteractionHand.MAIN_HAND); }
                if (t > 100) { if (p.getX() < sx(13)) go(sx(13), 64, .5, .15); else go(sx(13), 57, .5, .08); p.setRemainingAir(300); p.setHealth(20); }
                if (t == 700) story = String.format(Locale.ROOT, "turtle at depth %.1f, %.1f from the owner, sits %s", 64 - turtle.getY(), turtle.getLocation().distance(p.getLocation()), turtle.isSitting());
            }
            case "fort" -> { for (int i = 0; t == 5 && i < 9; i++) if (p.getInventory().getItem(i) != null && p.getInventory().getItem(i).getType() == Material.NETHERITE_SWORD) p.getInventory().setHeldItemSlot(i);
                if (t > 40) { go(sx(.5), 64, 1.5, .15); var w = nearest(3.2); if (w != null) { owner.look(w.getLocation().add(0, .4, 0)); if (t % 14 == 0) p.attack(w); } } p.setHealth(Math.min(20, p.getHealth() + .05)); }
            case "build" -> {
                // Along the white edge, twice around, always from the inside.
                if (t < 40 || t % 9 != 0 || laid >= 64) break;
                int i = laid % 32, side = i / 8, k = i % 8, x = side == 0 ? k : side == 1 ? 8 : side == 2 ? 8 - k : 0, z = side == 0 ? -4 : side == 1 ? k - 4 : side == 2 ? 4 : 4 - k;
                p.getInventory().setItemInMainHand(ItemStack.of(Material.OAK_PLANKS, 64));
                owner.place(sx(Math.clamp(x, 2, 6)), 64, .5 + Math.clamp(z, -2, 2), true);
                owner.look(new Location(world, sx(x), 64, z + .5));
                owner.build(640 + x, 63 + laid / 32, z);
                laid++;
                if (world.getBlockAt(640 + x, 64 + (laid - 1) / 32, z).getType() != Material.OAK_PLANKS) story += " no " + x + "," + z;
            }
            case "bow" -> { if (Boolean.getBoolean("pillar") && t == 60) { for (int y = 64; y < 67; y++) world.getBlockAt(p.getLocation().getBlockX(), y, p.getLocation().getBlockZ()).setType(Material.DIRT); owner.place(p.getLocation().getBlockX() + .5, 67, p.getLocation().getBlockZ() + .5, true); }
                var w = nearest(40); if (w != null && t % 25 == 0) { owner.look(w.getLocation().add(0, .4, 0)); p.launchProjectile(Arrow.class, w.getLocation().add(0, .5 + Math.pow(w.getLocation().distance(p.getLocation()) / 3, 2) * .025, 0).toVector().subtract(p.getEyeLocation().toVector()).normalize().multiply(3)); } }
            case "forage" -> { if (t == 5) story = "items " + items(); away = Math.max(away, (int) pack.stream().filter(w -> !w.isSitting()).count()); if (t % 100 == 0 && t <= 1700) story += " " + items(); }
            case "revenge" -> away = Math.max(away, (int) pack.stream().filter(w -> !w.isSitting()).count());
            default -> { }
        }
    }
    private int items() { return world.getEntitiesByClass(Item.class).size(); }
    private String where(String what) {
        var s = new StringBuilder(" " + what + ":");
        for (var w : pack) s.append(String.format(Locale.ROOT, " (%.1f %.1f %.1f)", w.getX() - 640.5, w.getY() - 64, w.getZ() - .5));
        return s.toString();
    }
    private void fight(Player p) {
        for (var foe : Bukkit.getOnlinePlayers()) if (foe != p && !foe.isDead() && foe.getLocation().distance(p.getLocation()) < 3 && t % 13 == 0) { owner.look(foe.getLocation().add(0, 1, 0)); p.attack(foe); }
    }

    @EventHandler(priority = org.bukkit.event.EventPriority.MONITOR) public void trace(org.bukkit.event.entity.EntityDamageEvent e) { if (Boolean.getBoolean("trace")) getLogger().info("TRACE " + t + " " + e.getEntity().getName() + " " + e.getCause() + " " + e.getFinalDamage() + " " + e.isCancelled() + " " + e.getEntity().getVelocity()); }
    @EventHandler(priority = org.bukkit.event.EventPriority.MONITOR) public void trace(io.papermc.paper.event.player.PrePlayerAttackEntityEvent e) { if (Boolean.getBoolean("trace")) getLogger().info("TRACE " + t + " swing " + e.isCancelled() + " " + e.willAttack()); }
    @EventHandler(priority = org.bukkit.event.EventPriority.MONITOR) public void trace(org.bukkit.event.entity.ProjectileHitEvent e) { if (Boolean.getBoolean("trace")) getLogger().info("TRACE " + t + " arrow " + e.getEntity().getLocation().toVector() + " " + e.getHitEntity() + " " + e.getHitBlock()); }
    @EventHandler(priority = org.bukkit.event.EventPriority.MONITOR) public void trace(org.bukkit.event.player.PlayerInteractEntityEvent e) { if (Boolean.getBoolean("trace")) getLogger().info("TRACE " + t + " click " + e.isCancelled() + " " + ((Wolf) e.getRightClicked()).isSitting()); }
    @EventHandler public void death(org.bukkit.event.entity.EntityDeathEvent e) {
        if (e.getEntity() instanceof Wolf w && pack.contains(w)) wolfDeaths++;
        else if (!(e.getEntity() instanceof Player)) story += " " + t + ":" + e.getEntity().getName();
    }
    @EventHandler(priority = org.bukkit.event.EventPriority.MONITOR, ignoreCancelled = true) public void moved(org.bukkit.event.entity.EntityTeleportEvent e) { if (pack.contains(e.getEntity())) { if (teleports < 4 && Boolean.getBoolean("trace")) getLogger().log(java.util.logging.Level.INFO, "TRACE tp to " + e.getTo() + " " + e.isCancelled(), new Throwable()); teleports++; story += String.format(Locale.ROOT, " teleport at %d from %.1f %.1f %.1f, player %.1f %.1f", t, e.getFrom().getX() - 640.5, e.getFrom().getY() - 64, e.getFrom().getZ() - .5, owner.bukkit.getX() - 640.5, owner.bukkit.getY() - 64); } }
    @EventHandler(ignoreCancelled = true) public void hurt(org.bukkit.event.entity.EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof Wolf w && pack.contains(w)) bites++;
        if (e.getEntity() instanceof Wolf w && pack.contains(w)) hits++;
    }

    private void end(String s, boolean over) {
        var p = owner.bukkit;
        if (s.equals("push")) for (int i = 0; i < pack.size(); i++) story += String.format(Locale.ROOT, " %s %.2f,%.2f sits %s", pack.get(i).getCollarColor(), pack.get(i).getX() - seats.get(i).getX(), pack.get(i).getZ() - seats.get(i).getZ(), pack.get(i).isSitting());
        if (s.equals("forage") || s.equals("revenge")) story += ", home again " + pack.stream().filter(Wolf::isSitting).count() + ", at most away " + away;
        if (s.equals("meal")) check(owner.heard.contains("entity.generic.eat"), "the hurt wolf eats");
        if (s.equals("fire")) check(doused == 3, "a click puts the fire out: " + doused);
        if (s.equals("revenge")) check(story.contains(":"), "the pack takes revenge");
        getLogger().info(String.format(Locale.ROOT, "PROBE result %s after %d%s: player %.0f hp, wolves lost %d, lowest %.2f, bites %d, hits %d, teleports %d, merged %d, astray %d, scared %d, near %d, top %.2f |%s", s, t, over ? " by itself" : "", p.getHealth(), wolfDeaths, low, bites, hits, teleports, merged, astray, scared, near, top, story));
        if (!over) Bukkit.dispatchCommand(p, "guard stop");
        if (n % 2 == 0) Bukkit.dispatchCommand(p, "guard note " + (n % 4 == 0 ? "good" : "odd"));
        Bukkit.getScheduler().runTask(this, () -> {
            check(world.getEntitiesByClass(Wolf.class).isEmpty() && Bukkit.getOnlinePlayers().size() == 1 && world.getEntities().stream().noneMatch(e -> !(e instanceof Player)), s + " leaves nobody behind");
            var kit = p.getInventory();
            boolean same = Arrays.stream(kit.getStorageContents()).filter(java.util.Objects::nonNull).count() <= 1 && kit.getBoots() != null && kit.getBoots().getType() == Material.IRON_BOOTS
                && (kit.getLeggings() == null || kit.getLeggings().isEmpty()) && kit.getChestplate().getType() == Material.IRON_CHESTPLATE && kit.getHelmet().getType() == Material.IRON_HELMET;
            check(same, s + " gives everything back " + (same ? "" : Arrays.toString(kit.getContents())));
            check(p.getRespawnLocation(false) != null && p.getRespawnLocation(false).distance(bed) < 2, s + " keeps the respawn point");
            check(!getServer().getPluginManager().getPlugin("TrailFang").getConfig().getBoolean("personality.wild.enabled"), s + " leaves the wild side off");
            // TrailFang keeps some for a few seconds by itself.
            check(world.getPluginChunkTickets().keySet().stream().noneMatch(app -> app.getName().equals("GuardLab")), s + " lets go of the ground");
            next();
        });
        t = -1000000;
    }
}
