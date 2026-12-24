package probe;

import io.papermc.paper.event.player.PlayerArmSwingEvent;
import java.util.Locale;
import java.util.Random;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/** Varied intruders at a guarded place, for training and comparing guards that drive a player away from it.
 * A bite pushes the intruder away from that wolf. It then sometimes backs off for a while, more readily the
 * more it was bitten, and otherwise fights on towards the place. The distance it is driven is the score. */
public final class PostChecks extends GuardChecks {
    private static final int LENGTH = 300, ARRIVED = 60;
    private double x, z, kx, kz, pace, bold, limit, noise, phase, yaw, pitch, far, last, total;
    private int delay, cooldown, swing, retreat, rest, taken, inside;
    private Random fate;

    @Override boolean guarding() { return true; }
    @Override int actions() { return 10; }

    @Override void prepare() {
        begin();
        var rng = new Random(55021L + seed * 1000033L);
        fate = new Random(4391L + seed * 100033L);
        pace = seed % 2 == 0 ? SPRINT : WALK;
        double heading = rng.nextDouble() * Math.PI * 2, gap = 9 + rng.nextDouble() * 5;
        x = gap * Math.cos(heading);
        z = gap * Math.sin(heading);
        delay = 1 + rng.nextInt(5);
        limit = 10 + rng.nextDouble() * 21;
        noise = rng.nextDouble() * 2.4;
        phase = rng.nextDouble() * Math.PI * 2;
        cooldown = 11 + rng.nextInt(5);
        bold = .25 + rng.nextDouble() * .5;
        rest = 12 + rng.nextInt(20);
        kx = kz = far = total = 0;
        retreat = taken = inside = 0;
        swing = 7;
        last = gap;
        owner.place(-30, FLOOR, -30, true);
        enemy.place(x, FLOOR, z, true);
        enemy.bukkit.getInventory().setItemInMainHand(ItemStack.of(Material.DIAMOND_SWORD));
        double side = rng.nextDouble() * Math.PI * 2;
        for (int i = 0; i < COUNT; i++)
            spawn(i, new Location(world, i == 0 && COUNT == 1 ? 0 : 1.6 * Math.cos(side + i * 6.283 / COUNT), FLOOR,
                    i == 0 && COUNT == 1 ? 0 : 1.6 * Math.sin(side + i * 6.283 / COUNT)));
    }

    @Override void play() throws Exception {
        if (t >= LENGTH) {
            outcomes();
            log("result " + String.join(",", scene, "" + seed, "" + COUNT, pace == SPRINT ? "sprint" : "walk",
                    String.format(Locale.ROOT, "%.3f", total / (LENGTH - ARRIVED)), String.format(Locale.ROOT, "%.3f", far),
                    "" + inside, "" + direct, "" + sweep, "" + bites, "" + ports));
            cleanUp();
            return;
        }
        for (Trace tr : traces) tr.path[t] = tr.wolf.getLocation();
        if (t == 5) makeHostile();
        if (swing > 0) swing--;
        if (retreat > 0) retreat--;
        Trace near = traces[0];
        for (Trace tr : traces) if (gap(tr.path[t]) < gap(near.path[t])) near = tr;
        var seen = near.path[Math.max(0, t - delay)];
        double d = Math.max(.01, gap(seen));
        if (t > 5) {
            double mx, mz;
            if (retreat > 0) {
                // Facing the wolves and stepping back from the nearest one.
                double step = .75 * WALK / d;
                mx = (x - seen.getX()) * step;
                mz = (z - seen.getZ()) * step;
            } else {
                double home = Math.hypot(x, z), step = home < 1 ? 0 : (d < 4 ? Math.min(pace, WALK) : pace) / home;
                mx = -x * step;
                mz = -z * step;
            }
            x = Math.clamp(x + mx + kx, -29, 29);
            z = Math.clamp(z + mz + kz, -29, 29);
            kx *= .8;
            kz *= .8;
        }
        enemy.place(x, FLOOR, z, true);
        double away = Math.hypot(x, z);
        all(1.5 * (away - last));
        if (away < 5) all(-.04);
        last = away;
        if (t >= ARRIVED) {
            total += away;
            far = Math.max(far, away);
            if (away < 5) inside++;
        }
        var eye = enemy.bukkit.getEyeLocation();
        var target = eye.clone().setDirection(seen.clone().add(0, .43, 0).toVector().subtract(eye.toVector()));
        if (t == 0) { yaw = target.getYaw(); pitch = target.getPitch(); }
        yaw += Math.clamp(Math.IEEEremainder(target.getYaw() + noise * Math.sin(t * .307 + phase) - yaw, 360), -limit, limit);
        pitch += Math.clamp(target.getPitch() + noise * Math.cos(t * .251 + phase) - pitch, -limit, limit);
        eye.setYaw((float) yaw);
        eye.setPitch((float) pitch);
        enemy.look(eye.clone().add(eye.getDirection().multiply(6)));
        if (swing > 0 || t <= 5) return;
        double best = Double.POSITIVE_INFINITY;
        Wolf victim = null;
        for (Trace tr : traces) {
            var hit = tr.wolf.getBoundingBox().rayTrace(eye.toVector(), eye.getDirection(), 3);
            if (hit != null && hit.getHitPosition().distanceSquared(eye.toVector()) < best) {
                best = hit.getHitPosition().distanceSquared(eye.toVector());
                victim = tr.wolf;
            }
        }
        if (victim == null) return;
        swing = cooldown;
        new PlayerArmSwingEvent(enemy.bukkit, EquipmentSlot.HAND).callEvent();
        enemy.bukkit.attack(victim);
    }

    private double gap(Location at) {
        return Math.hypot(at.getX() - x, at.getZ() - z);
    }

    @Override @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void exchange(EntityDamageByEntityEvent e) {
        if (scene == null || t < 0 || t >= LENGTH || e.getFinalDamage() <= 0) return;
        if (e.getDamager() == enemy.bukkit && pack.contains(e.getEntity())) {
            boolean swept = e.getCause() == DamageCause.ENTITY_SWEEP_ATTACK;
            if (t >= OPEN) { if (swept) sweep++; else direct++; }
            credit(pack.indexOf(e.getEntity()), swept ? -.8 : -1.6, swept ? -.2 : -.4);
        } else if (e.getEntity() == enemy.bukkit && pack.contains(e.getDamager())) {
            if (t >= OPEN) bites++;
            taken++;
            credit(pack.indexOf(e.getDamager()), 1.5, .8);
            var from = e.getDamager().getLocation();
            double d = Math.max(.01, gap(from));
            kx = .3 * (x - from.getX()) / d;
            kz = .3 * (z - from.getZ()) / d;
            if (fate.nextDouble() > bold - .03 * taken) retreat = rest;
        }
    }
}
