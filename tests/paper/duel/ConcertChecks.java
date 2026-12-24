package probe;

import io.papermc.paper.event.player.PlayerArmSwingEvent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;
import java.util.Random;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/** A pack against one swordsman who watches the nearest wolf, with a turn rate, a reaction delay and changing moods:
 * holding, backing off, walking at a wolf. On flat ground, in a pool and behind pits and cobwebs.
 * Here the swordsman always knows where every wolf is. In "view" scenes, flat ground too, it only knows
 * the wolves that were on its screen a moment ago or have just bitten it, and looks round when it sees none.
 * In the pool and trap scenes the swordsman stays in the bad ground for the first half and then steps out of it. */
public final class ConcertChecks extends DuelChecks {
    private static final int COUNT = Integer.getInteger("wolves", 4), LENGTH = 600, LEAVE = 300, MEMORY = 15;
    private static final double WALK = .2159;
    private final Wolf[] wolves = new Wolf[COUNT];
    private final Location[][] path = new Location[COUNT][LENGTH + 2];
    private final boolean[] outside = new boolean[COUNT];
    private final int[] hits = new int[2], cuts = new int[2], bitten = new int[2];
    private String kind;
    private double x, z, kx, kz, limit, noise, phase, yaw, pitch, total, strafe;
    private int seed, delay, cooldown, swing, mood, moodUntil, entries, soloFront, lastEntry, stuck, rear, away;
    private int[] entered = new int[COUNT], known = new int[COUNT];
    private Random rng;

    @Override boolean guarding() { return true; }

    /** Scene names are arm, kind and seed: offopen12, newpool12, newtrap12. */
    @Override void prepare() {
        resetScene();
        String arm = scene.substring(0, 3);
        kind = scene.substring(3).replaceAll("[0-9]", "");
        seed = Integer.parseInt(scene.replaceAll("[^0-9]", ""));
        try {
            var cfg = field(fang, "cfg");
            var on = cfg.getClass().getDeclaredField("concert");
            on.setAccessible(true);
            on.setBoolean(cfg, !arm.equals("off"));
        } catch (NoSuchFieldException e) {
            if (!arm.equals("off")) throw new IllegalStateException("Use a build with the concert", e);
        } catch (Exception e) { throw new IllegalStateException(e); }
        rng = new Random(77003L + seed * 1000033L);
        fill(-24, 24, FLOOR, FLOOR + 4, -24, 24, Material.AIR);
        fill(-24, 24, FLOOR - 4, FLOOR - 1, -24, 24, Material.GRASS_BLOCK);
        if (kind.equals("pool")) fill(-4, 4, FLOOR - 2, FLOOR - 1, -4, 4, Material.WATER);
        if (kind.equals("trap")) for (int i = -4; i <= 4; i++) for (int k = -4; k <= 4; k++) {
            int ring = Math.max(Math.abs(i), Math.abs(k));
            if (ring < 2 || rng.nextDouble() > .5) continue;
            if (rng.nextDouble() < .35) fill(i, i, FLOOR, FLOOR, k, k, Material.COBWEB);
            else fill(i, i, FLOOR - 1 - rng.nextInt(2), FLOOR - 1, k, k, Material.AIR);
        }
        x = z = .5;
        // Every other opponent is quick: it reacts and turns like a practised player.
        boolean quick = seed % 2 == 0;
        delay = quick ? 1 + rng.nextInt(2) : 2 + rng.nextInt(4);
        limit = quick ? 32 + rng.nextDouble() * 20 : 14 + rng.nextDouble() * 20;
        noise = rng.nextDouble() * (quick ? .8 : 2.4);
        phase = rng.nextDouble() * Math.PI * 2;
        cooldown = 13;
        kx = kz = total = 0;
        mood = moodUntil = entries = soloFront = stuck = rear = away = 0;
        lastEntry = -100;
        swing = 7;
        Arrays.fill(hits, 0);
        Arrays.fill(cuts, 0);
        Arrays.fill(bitten, 0);
        Arrays.fill(outside, true);
        Arrays.fill(entered, -100);
        Arrays.fill(known, 0);
        owner.place(-23, FLOOR, -23, true);
        enemy.place(x, height(), z, true);
        enemy.bukkit.getInventory().setItemInMainHand(ItemStack.of(Material.DIAMOND_SWORD));
        double side = rng.nextDouble() * Math.PI * 2;
        for (int i = 0; i < COUNT; i++) {
            var at = new Location(world, .5 + 8 * Math.cos(side) + 1.3 * (i % 2), FLOOR, .5 + 8 * Math.sin(side) + 1.3 * (i / 2));
            wolves[i] = world.spawn(at, Wolf.class, w -> {
                w.setAdult();
                w.setTamed(true);
                w.setOwner(Bukkit.getOfflinePlayer(guardOwner));
                w.setSitting(true);
                w.getAttribute(Attribute.MAX_HEALTH).setBaseValue(400);
                w.setHealth(400);
            });
            pack.add(wolves[i]);
        }
    }

    private boolean flat() { return kind.equals("open") || kind.equals("view"); }
    private boolean inside() { return !flat() && t < LEAVE; }
    private double height() {
        return kind.equals("pool") && Math.abs(x - .5) < 4.4 && Math.abs(z - .5) < 4.4 ? FLOOR - 1.2 : FLOOR;
    }
    private double gap(Location at) { return Math.hypot(at.getX() - x, at.getZ() - z); }

    private void engage(Wolf w) throws Exception {
        Object c = pet(w);
        var home = c.getClass().getDeclaredMethod("setSitHome", Location.class);
        home.setAccessible(true);
        home.invoke(c, w.getLocation());
        var foe = c.getClass().getDeclaredMethod("makeHostile", UUID.class);
        foe.setAccessible(true);
        foe.invoke(c, enemy.bukkit.getUniqueId());
    }

    @Override void play() throws Exception {
        if (t >= LENGTH) {
            log("result " + String.join(",", scene, "" + seed, kind, "" + COUNT, "" + hits[0], "" + cuts[0], "" + bitten[0],
                    "" + hits[1], "" + cuts[1], "" + bitten[1], "" + rear, "" + entries, "" + soloFront, "" + stuck,
                    String.format(Locale.ROOT, "%.2f", total / LENGTH), "" + away, "" + ports));
            cleanUp();
            return;
        }
        for (int i = 0; i < COUNT; i++) path[i][t] = wolves[i].getLocation();
        if (t == 5) for (Wolf w : wolves) engage(w);
        if (swing > 0) swing--;
        int near = 0;
        for (int i = 0; i < COUNT; i++) if (gap(path[i][t]) < gap(path[near][t])) near = i;
        boolean lost = false;
        if (kind.equals("view")) {
            // A screen shows about 50 degrees to either side.
            int first = -1;
            for (int i = 0; i < COUNT; i++) {
                if (facing(path[i][t]) > .64) known[i] = t;
                if (t - known[i] <= MEMORY && (first < 0 || gap(path[i][t]) < gap(path[first][t]))) first = i;
            }
            lost = first < 0;
            if (!lost) near = first;
        }
        var seen = path[near][Math.max(0, t - delay)];
        double d = Math.max(.01, gap(seen));
        if (t >= moodUntil) {
            mood = rng.nextInt(4);
            strafe = rng.nextBoolean() ? 1 : -1;
            moodUntil = t + 40 + rng.nextInt(80);
        }
        double mx = 0, mz = 0, ux = (seen.getX() - x) / d, uz = (seen.getZ() - z) / d;
        boolean leaving = !flat() && !inside() && Math.max(Math.abs(x - .5), Math.abs(z - .5)) < 10 && t < LEAVE + 90;
        if (leaving) {
            // Out of the bad ground and on to open grass, still watching the wolves.
            mx = Math.cos(phase) * WALK * .8;
            mz = Math.sin(phase) * WALK * .8;
        } else if (mood == 1 && d < 5) { mx = -ux * WALK * .75; mz = -uz * WALK * .75; }
        else if (mood == 2 && d > 2) { mx = ux * WALK; mz = uz * WALK; }
        else if (mood == 3) { mx = uz * strafe * WALK * .6; mz = -ux * strafe * WALK * .6; }
        // It stays inside a patch of about three blocks while it uses the ground.
        double bound = inside() ? 1.2 : 19, slow = kind.equals("pool") && height() < FLOOR ? .5 : 1;
        x = Math.clamp(x + mx * slow + kx, .5 - bound, .5 + bound);
        z = Math.clamp(z + mz * slow + kz, .5 - bound, .5 + bound);
        kx *= .8;
        kz *= .8;
        enemy.place(x, height(), z, true);
        total += gap(path[near][t]);
        if (lost) {
            double a = Math.toRadians(yaw + strafe * 60);
            seen = new Location(world, x - 4 * Math.sin(a), FLOOR, z + 4 * Math.cos(a));
        }
        aim(seen);
        watch();
        if (swing > 0 || t <= 5) return;
        var eye = enemy.bukkit.getEyeLocation();
        double best = Double.POSITIVE_INFINITY;
        Wolf victim = null;
        for (Wolf w : wolves) {
            var hit = w.getBoundingBox().rayTrace(eye.toVector(), eye.getDirection(), 3);
            if (hit == null || hit.getHitPosition().distanceSquared(eye.toVector()) >= best || !enemy.bukkit.hasLineOfSight(w)) continue;
            best = hit.getHitPosition().distanceSquared(eye.toVector());
            victim = w;
        }
        if (victim == null) return;
        swing = cooldown;
        new PlayerArmSwingEvent(enemy.bukkit, EquipmentSlot.HAND).callEvent();
        enemy.bukkit.attack(victim);
    }

    private void aim(Location seen) {
        var eye = enemy.bukkit.getEyeLocation();
        var target = eye.clone().setDirection(seen.clone().add(0, .43, 0).toVector().subtract(eye.toVector()));
        if (t == 0) { yaw = target.getYaw(); pitch = target.getPitch(); }
        yaw += Math.clamp(Math.IEEEremainder(target.getYaw() + noise * Math.sin(t * .307 + phase) - yaw, 360), -limit, limit);
        pitch += Math.clamp(target.getPitch() + noise * Math.cos(t * .251 + phase) - pitch, -limit, limit);
        eye.setYaw((float) yaw);
        eye.setPitch((float) pitch);
        enemy.look(eye.clone().add(eye.getDirection().multiply(6)));
    }

    private double facing(Location at) {
        double d = Math.max(.01, gap(at)), a = Math.toRadians(yaw);
        return (-(at.getX() - x) * Math.sin(a) + (at.getZ() - z) * Math.cos(a)) / d;
    }

    /** An entry comes from beyond 4.2 blocks to within 3, as counted in the recorded duels. */
    private void watch() {
        double least = 99;
        for (int i = 0; i < COUNT; i++) {
            var at = path[i][t];
            double d = gap(at);
            least = Math.min(least, d);
            if (t > 20 && d < 4.2 && gap(path[i][t - 20]) < 4.2 && at.distanceSquared(path[i][t - 20]) < .16) stuck++;
            if (d > 4.2) outside[i] = true;
            else if (d < 3 && outside[i]) {
                outside[i] = false;
                entries++;
                entered[i] = t;
                boolean alone = true;
                for (int k = 0; k < COUNT; k++) if (k != i && (t - entered[k] <= 8 || gap(path[k][t]) < 3)) alone = false;
                if (alone && facing(at) > .7) soloFront++;
            }
        }
        if (least > 6.5) away++;
        if (Boolean.getBoolean("trace")) {
            var line = new StringBuilder("path " + scene + " " + t + String.format(Locale.ROOT, " %.2f,%.2f,%.0f", x, z, yaw));
            for (int i = 0; i < COUNT; i++) line.append(String.format(Locale.ROOT, " %.2f,%.2f,%.2f", path[i][t].getX(), path[i][t].getY() - FLOOR, path[i][t].getZ()));
            log(line.toString());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void exchange(EntityDamageByEntityEvent e) {
        if (scene == null || t < 0 || t >= LENGTH || e.getFinalDamage() <= 0) return;
        int half = t < LEAVE ? 0 : 1;
        if (e.getDamager() == enemy.bukkit && pack.contains(e.getEntity())) {
            if (e.getCause() == DamageCause.ENTITY_SWEEP_ATTACK) cuts[half]++;
            else hits[half]++;
        } else if (e.getEntity() == enemy.bukkit && pack.contains(e.getDamager())) {
            bitten[half]++;
            known[pack.indexOf(e.getDamager())] = t;
            var from = e.getDamager().getLocation();
            if (facing(from) < .3) rear++;
            double d = Math.max(.01, gap(from));
            kx = .3 * (x - from.getX()) / d;
            kz = .3 * (z - from.getZ()) / d;
        }
        if (Boolean.getBoolean("trace")) log("hurt " + scene + " " + t + " " + (e.getEntity() == enemy.bukkit ? "bite " + pack.indexOf(e.getDamager()) : "hit " + pack.indexOf(e.getEntity())));
    }
}
