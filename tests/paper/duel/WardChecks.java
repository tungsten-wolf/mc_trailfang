package probe;

import io.papermc.paper.event.entity.EntityKnockbackEvent;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.util.Vector;

/** Keeping an attacker off the owner when a bite pushes it, as it pushes a player.
 * "push": the attacker cares only about the owner. "turn": it turns on the wolf that bit it for 14 ticks.
 * "step": the same as "push", and the owner backs away slowly.
 * "dodge": the same as "push" at a sprint, and it goes round any wolf in its way.
 * A wolf in the line of a swing at the owner takes the blow. The number is the size of the pack. */
public final class WardChecks extends DuelChecks {
    private static final double WALK = .2159, GROUND = .546, AIR = .91;
    private static final int END = 400;
    private int run, ownerHits, wolfHits, blocked, bites, swing, busy, firstBite, firstHit, since, pushes;
    private double x, y, z, vx, vy, vz, gaps, away, ox;
    private Wolf biter;

    @Override void prepare() {
        resetScene();
        if (++run == 1) {
            fill(-31, 31, FLOOR, FLOOR + 4, -14, 14, Material.AIR);
            fill(-31, 31, FLOOR - 2, FLOOR - 1, -14, 14, Material.GRASS_BLOCK);
        }
        ownerHits = wolfHits = blocked = bites = swing = busy = since = pushes = 0;
        firstBite = firstHit = -1;
        gaps = away = vx = vy = vz = 0;
        biter = null;
        // Another side for every run, the same for every JAR.
        x = 16.5;
        y = FLOOR;
        z = .5 + (run * 7 % 11 - 5);
        ox = .5;
        owner.place(ox, FLOOR, .5, true);
        enemy.place(x, y, z, true);
        int count = scene.charAt(scene.length() - 1) - '0';
        for (int i = 0; i < count; i++) pack.add(world.spawn(new Location(world, -3.5 - i * .6, FLOOR, .5 + new double[]{0, 2, -2, 3.5}[i]), Wolf.class, w -> {
            w.setAdult();
            w.setTamed(true);
            w.setOwner(owner.bukkit);
            w.getAttribute(Attribute.MAX_HEALTH).setBaseValue(400);
            w.setHealth(400);
        }));
    }

    @Override void play() throws Exception {
        if (scene.startsWith("step")) ox = Math.max(-24, .5 - .1 * Math.max(0, t - 60));
        owner.place(ox, FLOOR, .5, true);
        if (t == 5) for (Wolf w : pack) {
            Object c = Objects.requireNonNull(pet(w));
            var foe = c.getClass().getDeclaredMethod("makeHostile", UUID.class);
            foe.setAccessible(true);
            foe.invoke(c, enemy.bukkit.getUniqueId());
        }
        // A player's own legs: full speed on the ground, almost no control while pushed through the air.
        double dx = ox - x, dz = .5 - z, d = Math.max(.01, Math.hypot(dx, dz));
        boolean ground = y <= FLOOR + 1e-6 && vy <= 0, turned = scene.startsWith("turn") && busy > 0;
        if (t > 5 && d > 2 && !turned) {
            double legs = ground ? WALK * (1 - GROUND) : .02;
            if (scene.startsWith("dodge")) {
                legs *= 1.3;
                Wolf in = null;
                for (Wolf w : pack) {
                    double wx = w.getX() - x, wz = w.getZ() - z, wd = Math.hypot(wx, wz);
                    if (wd < 3.5 && (wx * dx + wz * dz) / d / Math.max(.01, wd) > .6 && (in == null || wd < Math.hypot(in.getX() - x, in.getZ() - z))) in = w;
                }
                if (in != null) {
                    // 60 degrees to the side on which the wolf is not.
                    double turn = dx * (in.getZ() - z) - dz * (in.getX() - x) > 0 ? -Math.PI / 3 : Math.PI / 3;
                    double kx = dx * Math.cos(turn) - dz * Math.sin(turn);
                    dz = dx * Math.sin(turn) + dz * Math.cos(turn);
                    dx = kx;
                }
            }
            vx += dx / d * legs;
            vz += dz / d * legs;
        }
        x += vx;
        z = Math.clamp(z + vz, -12, 13);
        y = Math.max(FLOOR, y + vy);
        vx *= ground ? GROUND : AIR;
        vz *= ground ? GROUND : AIR;
        vy = y <= FLOOR ? 0 : (vy - .08) * .98;
        enemy.place(x, y, z, y <= FLOOR);
        if (busy > 0) busy--;
        if (swing > 0) swing--;
        if (turned && biter != null && biter.isValid()) {
            enemy.look(biter.getLocation().add(0, .42, 0));
            if (swing == 0 && biter.getLocation().distance(enemy.bukkit.getLocation()) < 3) {
                enemy.bukkit.attack(biter);
                swing = 13;
            }
        } else {
            enemy.look(owner.bukkit.getLocation().add(0, 1.1, 0));
            if (swing == 0 && Math.hypot(ox - x, .5 - z) < 3.2) {
                swing = 13;
                var eye = enemy.bukkit.getEyeLocation();
                Vector to = owner.bukkit.getLocation().add(0, 1.1, 0).toVector().subtract(eye.toVector());
                Wolf in = null;
                double near = to.length() - .3;
                for (Wolf w : pack) {
                    var hit = w.getBoundingBox().rayTrace(eye.toVector(), to.clone().normalize(), near);
                    if (hit != null) { in = w; near = hit.getHitPosition().distance(eye.toVector()); }
                }
                if (in != null) {
                    blocked++;
                    enemy.bukkit.attack(in);
                } else {
                    if (firstHit < 0) firstHit = t;
                    owner.bukkit.setNoDamageTicks(0);
                    owner.bukkit.damage(1, enemy.bukkit);
                    ownerHits++;
                }
            }
        }
        if (firstBite >= 0) { since++; gaps += Math.hypot(ox - x, .5 - z); }
        if (Boolean.getBoolean("trace") && t % 5 == 0) {
            var s = new StringBuilder(String.format(Locale.ROOT, "track %s %d %d foe %.2f %.2f", scene, run, t, x, z));
            for (Wolf w : pack) s.append(String.format(Locale.ROOT, " w %.2f %.2f", w.getX(), w.getZ()));
            log(s.toString());
        }
        if (t >= END) {
            log("result " + String.join(",", scene, "" + run, "" + firstHit, "" + firstBite, "" + ownerHits, "" + blocked, "" + wolfHits,
                    "" + bites, f(since == 0 ? -1 : gaps / since), f(pushes == 0 ? 0 : away / pushes), "" + ports));
            cleanUp();
        }
    }
    private static String f(double v) { return String.format(Locale.ROOT, "%.2f", v); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void struck(EntityDamageByEntityEvent e) {
        if (scene == null || e.getFinalDamage() <= 0) return;
        if (e.getDamager() == enemy.bukkit && pack.contains(e.getEntity())) wolfHits++;
        if (e.getEntity() == enemy.bukkit && pack.contains(e.getDamager())) {
            bites++;
            if (firstBite < 0) firstBite = t;
            biter = (Wolf) e.getDamager();
            busy = 14;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void pushed(EntityKnockbackEvent e) {
        if (scene == null || e.getEntity() != enemy.bukkit) return;
        var k = e.getKnockback();
        double size = Math.hypot(k.getX(), k.getZ());
        if (size < 1e-6) return;
        vx = vx / 2 + k.getX();
        vz = vz / 2 + k.getZ();
        if (y <= FLOOR) vy = .36;
        double dx = x - ox, dz = z - .5;
        pushes++;
        // 1: straight away from the owner. -1: into the arms of the owner.
        away += (k.getX() * dx + k.getZ() * dz) / size / Math.max(.01, Math.hypot(dx, dz));
    }
}
