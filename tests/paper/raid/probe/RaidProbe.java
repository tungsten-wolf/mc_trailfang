package probe;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/** Someone without a client owns the wolves and runs /guard raid, again and again. */
public final class RaidProbe extends JavaPlugin implements Listener {
    /** Raiders, wolves, what the owner does and what the raiders wear. */
    private record Round(int raiders, int wolves, String owner, boolean diamond) {}
    private static final boolean FLAT = "flat".equals(System.getProperty("arena"));
    private static final int LONGEST = Integer.getInteger("raidTimeout", 2400);
    private final List<Round> rounds = new ArrayList<>();
    private World world;
    private Fake owner;
    private int round = -1, t, seen, first, shoved;
    private double fastest, closest, start, pushed;
    private Location before;
    private boolean bad;

    private void check(boolean ok, String what) {
        bad |= !ok;
        getLogger().info("PROBE " + (ok ? "ok " : "FAIL ") + what);
    }

    @Override public void onEnable() {
        world = Bukkit.getWorlds().getFirst();
        for (String s : System.getProperty("rounds", "1:3:stand,1:3:fight,2:4:fight:diamond,1:1:wall,1:2:box,1:2:stop,1:2:quit").split(",")) {
            var p = s.split(":");
            for (int i = 0; i < Integer.getInteger("times", 1); i++) rounds.add(new Round(Integer.parseInt(p[0]), Integer.parseInt(p[1]), p[2], p.length > 3));
        }
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getScheduler().runTaskTimer(this, this::tick, 40, 1);
        Bukkit.getServerTickManager().setTickRate(Integer.getInteger("rate", 20));
    }

    private void join() throws Exception {
        owner = new Fake(new UUID(7, 21), "Keeper", world, -5.5, 80, .5);
    }

    private List<Player> raiders() {
        return Bukkit.getOnlinePlayers().stream().filter(p -> p != owner.bukkit).map(p -> (Player) p).toList();
    }

    private void begin() throws Exception {
        if (++round >= rounds.size()) {
            var saved = new File(world.getWorldFolder(), "playerdata").list((d, n) -> n.endsWith(".dat"));
            check(saved == null || saved.length <= 1, "nothing is saved for a raider: " + (saved == null ? 0 : saved.length));
            if (!owner.bukkit.isOnline()) join();
            owner.read.clear();
            Bukkit.dispatchCommand(owner.bukkit, "tf wolves");
            Bukkit.getScheduler().runTaskLater(this, () -> {
                var list = owner.read.stream().map(PlainTextComponentSerializer.plainText()::serialize).filter(s -> s.contains("늑대") && !s.contains("/guard")).toList();
                check(list.size() == 1 && !list.getFirst().contains("마리"), "no practice wolf is left on the owner's list: " + list);
                others(0);
            }, 5);
            return;
        }
        var r = rounds.get(round);
        if (owner == null || !owner.bukkit.isOnline()) join();
        if (owner.bukkit.isDead()) owner.bukkit.spigot().respawn();
        t = seen = shoved = 0;
        lastStruck = -99;
        hp = 20;
        runs = 0;
        first = -1;
        fastest = pushed = start = 0;
        closest = 99;
        before = null;
        owner.read.clear();
        var kit = owner.bukkit.getInventory();
        kit.clear();
        kit.setItem(0, ItemStack.of(Material.IRON_SWORD));
        kit.setArmorContents(new ItemStack[] {ItemStack.of(Material.IRON_BOOTS), ItemStack.of(Material.IRON_LEGGINGS), ItemStack.of(Material.IRON_CHESTPLATE), ItemStack.of(Material.IRON_HELMET)});
        check(Bukkit.dispatchCommand(owner.bukkit, "guard raid " + (r.diamond ? "diamond " : "") + r.raiders + " " + r.wolves), "command " + r);
        home = owner.bukkit.getLocation();
        var own = world.getEntitiesByClass(Wolf.class).stream().filter(w -> owner.bukkit.equals(w.getOwner())).toList();
        check(own.size() == r.wolves && own.stream().noneMatch(Wolf::isSitting), "wolves stand by their owner: " + own.size());
        river = r.owner.equals("river") ? river() : null;
        if (r.owner.equals("wall") || r.owner.equals("box")) {
            // A pen too high to strike over from the hill beside it. One way in, on the side away from most of the arena, or none at all.
            var middle = owner.bukkit.getLocation().getBlock();
            for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) for (int y = -1; y <= 5; y++)
                if ((Math.abs(x) == 2 || Math.abs(z) == 2) && !(r.owner.equals("wall") && x == -2 && z == 0 && y >= 0)) middle.getRelative(x, y, z).setType(Material.STONE);
        }
    }

    /** Deep water four blocks from the nearest bank, where an owner treads water. */
    private Location river;
    private Location river() {
        Location best = null;
        double most = 1e9;
        for (int x = (int) home.getX() - 30; x <= home.getX() + 30; x++) for (int z = (int) home.getZ() - 28; z <= home.getZ() + 28; z++) {
            var top = world.getHighestBlockAt(x, z);
            if (top.getType() != Material.WATER || top.getRelative(0, -1, 0).getType() != Material.WATER) continue;
            int bank = 9;
            for (int i = -5; i <= 5; i++) for (int k = -5; k <= 5; k++) if (world.getHighestBlockAt(x + i, z + k).getType() != Material.WATER) bank = Math.min(bank, Math.max(Math.abs(i), Math.abs(k)));
            double cost = Math.abs(bank - 4) * 20 + Math.hypot(x - home.getX(), z - home.getZ());
            if (cost < most) { most = cost; best = top.getLocation().add(.5, .3, .5); }
        }
        getLogger().info("PROBE river " + best + " cost " + most);
        return best;
    }

    /** The other rounds share the arena. Each starts on a site that someone dug up and built on. */
    private static final String[] OTHERS = {"arena nature", "2", "owner", "neutral", "diamond 4", "arena flat", "1", "raid 1 1", "arena nature", "4"};
    private void others(int i) {
        // An owner who ran may stand at the rim, where the test would dig outside the arena.
        if (i == 0) owner.place(home.getX(), home.getY(), home.getZ(), true);
        if (i == OTHERS.length) {
            getLogger().info("PROBE done");
            Bukkit.shutdown();
            return;
        }
        if (OTHERS[i].startsWith("arena")) {
            Bukkit.dispatchCommand(owner.bukkit, "guard " + OTHERS[i]);
            wild = OTHERS[i].endsWith("nature");
            others(i + 1);
            return;
        }
        var under = owner.bukkit.getLocation().getBlock().getRelative(3, -1, 2);
        var kept = new ArrayList<org.bukkit.block.BlockState>();
        boolean nature = under.getX() > 200;
        // Right after a change of arena the owner still stands in the other one, which nobody puts back now.
        if (nature == wild) for (var b : List.of(under, under.getRelative(0, -2, 0), under.getRelative(1, 4, 0), under.getRelative(5, nature ? 20 : 4, 5))) kept.add(b.getState());
        if (nature == wild) {
            under.setType(Material.LAVA, false);
            under.getRelative(0, -2, 0).setType(Material.AIR, false);
            under.getRelative(1, 4, 0).setType(Material.CHEST);
            under.getRelative(5, nature ? 20 : 4, 5).setType(Material.OBSIDIAN);
        }
        check(Bukkit.dispatchCommand(owner.bukkit, "guard " + OTHERS[i]), "command guard " + OTHERS[i]);
        check(kept.stream().allMatch(k -> k.getBlock().getBlockData().equals(k.getBlockData())), "the land is whole again");
        var pack = world.getEntitiesByClass(Wolf.class);
        int wanted = switch (OTHERS[i]) { case "owner" -> 2; case "neutral", "raid 1 1" -> 1; default -> Integer.parseInt(OTHERS[i].substring(OTHERS[i].length() - 1)); };
        check(pack.size() == wanted && pack.stream().allMatch(w -> w.getLocation().getBlock().isPassable() && !w.isInWater() && w.getLocation().add(0, -1, 0).getBlock().isSolid()), "wolves stand on the ground: " + pack.size());
        Bukkit.getScheduler().runTaskLater(this, () -> {
            check(owner.bukkit.isOnline() && !owner.bukkit.isDead() || OTHERS[i].matches(".*[1-4]"), "still there");
            Bukkit.dispatchCommand(owner.bukkit, "guard stop");
            check(world.getEntitiesByClass(Wolf.class).isEmpty(), "no wolf is left after guard " + OTHERS[i]);
            if (owner.bukkit.isDead()) owner.bukkit.spigot().respawn();
            Bukkit.getScheduler().runTaskLater(this, () -> others(i + 1), 10);
        }, 60);
    }

    private void end(String why) throws Exception {
        var r = rounds.get(round);
        var line = owner.read.stream().map(PlainTextComponentSerializer.plainText()::serialize).filter(s -> s.contains("내가 맞음")).toList();
        getLogger().info(String.format(Locale.ROOT, "PROBE result %s | %s | from %.1f, seen %d, first hit %d, nearest %.2f, fastest %.3f, shoved %d by %.2f | %s",
                r, why, start, seen, first, closest, fastest, shoved, shoved == 0 ? 0 : pushed / shoved, line));
        check(line.size() == 1, "one closing line");
        if (!r.owner.equals("quit")) check(owner.read.stream().filter(c -> c.toString().contains("multiplayer.player.joined") && c.toString().contains("Raider")).count() == r.raiders, "the server says that someone joined");
        check(raiders().isEmpty(), "no raider is left online");
        check(world.getEntitiesByClass(Wolf.class).isEmpty(), "no wolf is left");
        check(fastest < .75, "nobody outruns a player");
        if (r.owner.equals("box")) check(first < 0 && closest < 6, "it waits outside a closed pen");
        getLogger().info(String.format(Locale.ROOT, "PROBE result server tick: mean %.2f ms, longest %.1f ms", spent / Math.max(1, ticks), worst));
        spent = worst = ticks = 0;
        begin();
    }

    private org.bukkit.Location home;
    private boolean wild = !FLAT;
    private double hp = 20;
    private int runs;
    private double heading;
    /** Hit once, the owner sprints away from the nearest raider for eight seconds, the way a real player did, then catches his breath. */
    private void run(List<Player> foes) {
        if (owner.bukkit.getHealth() < hp && runs == 0) runs = 220;
        hp = owner.bukkit.getHealth();
        if (runs > 0) runs--;
        boolean go = runs > 60 && !foes.isEmpty() && !owner.bukkit.isDead();
        owner.bukkit.setSprinting(go);
        if (!go) return;
        var at = owner.bukkit.getLocation();
        var foe = foes.stream().min(java.util.Comparator.comparingDouble(f -> f.getLocation().distanceSquared(at))).get().getLocation();
        double best = -1e9, bx = 0, by = 0, bz = 0, turn = heading;
        for (int i = 0; i < 32; i++) {
            double a = i * Math.PI / 16, x = at.getX() + Math.cos(a) * .28, z = at.getZ() + Math.sin(a) * .28, y = ground(x, at.getY(), z);
            if (Double.isNaN(y)) continue;
            double score = Math.cos(a - heading) * .8;
            // Room ahead counts most, then the raider behind.
            for (int k = 1; k <= 8; k++) {
                double fx = at.getX() + Math.cos(a) * k, fz = at.getZ() + Math.sin(a) * k;
                if (Double.isNaN(ground(fx, y, fz))) break;
                score += .3;
                if (k == 6) score += .25 * Math.hypot(fx - foe.getX(), fz - foe.getZ());
            }
            if (score > best) { best = score; bx = x; by = y; bz = z; turn = a; }
        }
        if (best < -1e8) return;
        heading = turn;
        owner.place(bx, by, bz, true);
    }
    /** Height to stand at in this column, one step up or two down from here, or NaN. */
    private double ground(double x, double from, double z) {
        for (int y = (int) Math.floor(from) + 1; y >= from - 2; y--) {
            var b = world.getBlockAt((int) Math.floor(x), y, (int) Math.floor(z));
            if (b.isPassable() && !b.isLiquid() && b.getRelative(0, 1, 0).isPassable() && b.getRelative(0, -1, 0).getType().isOccluding()) return y;
        }
        return Double.NaN;
    }

    private void tick() {
        try {
            if (round >= rounds.size()) { owner.tick(); return; }
            if (round < 0) {
                // The owner has been here for a while before the first command.
                if (owner == null) join();
                owner.tick();
                if (t == 30) {
                    check(Bukkit.dispatchCommand(owner.bukkit, "guard arena " + (FLAT ? "flat" : "nature")), "the arena can be chosen");
                    var at = owner.bukkit.getLocation();
                    check(FLAT == (Math.abs(at.getX()) < 30) && at.getBlock().isPassable() && at.clone().add(0, -1, 0).getBlock().isSolid(), "it stands on the ground of the arena " + at.toVector());
                }
                if (++t > 60) begin();
                return;
            }
            t++;
            var r = rounds.get(round);
            if (!owner.bukkit.isOnline()) { if (t % 40 == 0) end("quit"); return; }
            var foes = raiders();
            if (!foes.isEmpty()) {
                var foe = foes.getFirst();
                double d = foe.getLocation().distance(owner.bukkit.getLocation());
                if (seen == 0) {
                    seen = t;
                    start = d;
                    check(d >= 14, "it comes from afar");
                }
                var gear = r.diamond ? "DIAMOND_" : "IRON_";
                if (t == seen + 30) check(foe.getInventory().getItemInMainHand().getType().name().equals(gear + "SWORD")
                        && java.util.Arrays.stream(foe.getInventory().getArmorContents()).allMatch(i -> i != null && i.getType().name().startsWith(gear))
                        && java.util.Arrays.stream(foe.getInventory().getStorageContents()).filter(java.util.Objects::nonNull).count() == 2, "it carries a sword, an axe and full armour only, " + gear);
                closest = Math.min(closest, d);
                var at = foe.getLocation();
                if (before != null && foe == last && t - seen > 25 && t - lastHurt > 12) fastest = Math.max(fastest, Math.hypot(at.getX() - before.getX(), at.getZ() - before.getZ()));
                if (t == lastStruck + 4) { pushed += at.distance(owner.bukkit.getLocation()) - struckAt; shoved++; }
                before = at;
                last = foe;
                if ((r.owner.equals("fight") || river != null) && !foe.isDead()) {
                    owner.look(foe.getLocation().add(0, 1.1, 0));
                    if (t % 13 == 0 && d < 3 && owner.bukkit.hasLineOfSight(foe)) {
                        lastStruck = t;
                        struckAt = d;
                        owner.bukkit.attack(foe);
                    }
                }
                if (Boolean.getBoolean("trace") && t % 4 == 0) getLogger().info(String.format(Locale.ROOT, "track %d %.2f %.2f %.2f yaw %.0f hp %.1f sprint %b | %.1f", t, at.getX(), at.getY(), at.getZ(), at.getYaw(), foe.getHealth(), foe.isSprinting(), d));
            }
            if (r.owner.equals("run")) run(foes);
            // Swims there in a few seconds and treads water.
            if (river != null && seen > 0 && !owner.bukkit.isDead()) {
                var at = owner.bukkit.getLocation();
                double left = Math.hypot(river.getX() - at.getX(), river.getZ() - at.getZ()), go = Math.min(left, .28) / Math.max(left, .01);
                double x = at.getX() + (river.getX() - at.getX()) * go, z = at.getZ() + (river.getZ() - at.getZ()) * go;
                var top = world.getHighestBlockAt((int) Math.floor(x), (int) Math.floor(z));
                float yaw = owner.bukkit.getYaw();
                owner.place(x, top.getY() + (top.isLiquid() ? .3 : 1), z, !top.isLiquid());
                if (left < 1) owner.nms.setYRot(yaw);
            }
            owner.tick();
            boolean over = owner.read.stream().map(PlainTextComponentSerializer.plainText()::serialize).anyMatch(s -> s.contains("내가 맞음"));
            if (r.owner.equals("stop") && seen > 0 && t == seen + 100 || r.owner.equals("box") && seen > 0 && t == seen + 500) Bukkit.dispatchCommand(owner.bukkit, "guard stop");
            if (r.owner.equals("quit") && seen > 0 && t == seen + 100) {
                getLogger().info("PROBE result " + r + " leaves with " + foes.size() + " raider online");
                owner.leave();
                t = 0;
                owner.read.clear();
                owner.read.add(net.kyori.adventure.text.Component.text("내가 맞음"));
                return;
            }
            if (over && ++after > 5 || t > LONGEST) {
                after = 0;
                if (t > LONGEST) { check(false, "it ends"); Bukkit.dispatchCommand(owner.bukkit, "guard stop"); }
                end(owner.bukkit.isDead() ? "owner dead" : "over at " + t);
            }
        } catch (Exception e) {
            getLogger().log(java.util.logging.Level.SEVERE, "PROBE FAIL", e);
            Bukkit.shutdown();
        }
    }
    private Player last;
    private double spent, worst;
    private int ticks;
    @EventHandler public void time(com.destroystokyo.paper.event.server.ServerTickEndEvent e) {
        if (seen == 0) return;
        ticks++;
        spent += e.getTickDuration();
        worst = Math.max(worst, e.getTickDuration());
    }
    private int after, lastHurt, lastStruck = -9;
    private double struckAt;

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void hurt(EntityDamageByEntityEvent e) {
        if (owner == null) return;
        Entity by = e.getDamager();
        if (e.getEntity() == owner.bukkit && by instanceof Player && first < 0) first = t - seen;
        if (e.getEntity() instanceof Player p && p != owner.bukkit) lastHurt = t;
    }
}
