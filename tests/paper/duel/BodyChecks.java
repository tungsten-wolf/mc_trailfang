package probe;

import io.papermc.paper.event.entity.EntityKnockbackEvent;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDamageByEntityEvent;

/** Whether a wolf fights with the body the game gives it, and stays near what it guards.
 * "lure": a player walks away from a guarded post for 110 blocks and never fights back.
 * "decoy": the same, but it stops after 24 blocks, waits and comes back.
 * "shove" and "plain": a player with and without lava beside it. Records the push of each bite.
 * "ledge": a player at the edge of a platform one block high, looking away.
 * The player is never moved by a bite; the push is read from the event. */
public final class BodyChecks extends DuelChecks {
    private static final double LURE = .235;
    private static final int END = 1100;
    private int run, count, hurt, last, gap, home;
    private double farthest, push, bend;
    private int pushes, away, empty;

    @Override boolean guarding() { return true; }
    private boolean lure() { return scene.startsWith("lure") || scene.startsWith("decoy"); }

    @Override void prepare() {
        resetScene();
        run++;
        if (run == 1) for (int x = 2; x <= 8; x++) for (int z = -1; z <= 0; z++) world.addPluginChunkTicket(x, z, this);
        fill(-12, 130, FLOOR, FLOOR + 3, -7, 7, Material.AIR);
        fill(-12, 130, FLOOR - 2, FLOOR - 1, -7, 7, Material.GRASS_BLOCK);
        if (scene.startsWith("shove")) fill(4, 8, FLOOR - 1, FLOOR - 1, 3, 4, Material.LAVA);
        if (scene.startsWith("ledge")) fill(5, 8, FLOOR, FLOOR, -1, 2, Material.STONE);
        hurt = pushes = away = empty = 0;
        farthest = push = bend = 0;
        last = gap = home = -1;
        count = scene.endsWith("3") ? 3 : 1;
        owner.place(-11, FLOOR, 6.5, true);
        enemy.place(6.5, FLOOR, .5, true);
        for (int i = 0; i < count; i++) pack.add(world.spawn(new Location(world, .5, FLOOR, .5 + new double[]{0, 2, -2}[i]), Wolf.class, w -> {
            w.setAdult();
            w.setTamed(true);
            w.setOwner(Bukkit.getOfflinePlayer(guardOwner));
            w.setSitting(true);
            w.getAttribute(Attribute.MAX_HEALTH).setBaseValue(400);
            w.setHealth(400);
        }));
    }

    @Override void play() throws Exception {
        double x = lure() ? Math.min(118, 6.5 + LURE * Math.max(0, t - 10)) : 5.4 + (scene.startsWith("ledge") ? 0 : 1);
        if (scene.startsWith("decoy") && t > 10) x = t < 420 ? Math.min(30.5, x) : Math.max(4.5, 30.5 - LURE * (t - 420));
        enemy.place(x, FLOOR + (scene.startsWith("ledge") ? 1 : 0), .5, true);
        enemy.look(enemy.bukkit.getEyeLocation().add(6, 0, 0));
        if (t == 5) for (Wolf w : pack) {
            Object c = Objects.requireNonNull(pet(w));
            var post = c.getClass().getDeclaredMethod("setSitHome", Location.class);
            post.setAccessible(true);
            post.invoke(c, w.getLocation());
            var foe = c.getClass().getDeclaredMethod("makeHostile", UUID.class);
            foe.setAccessible(true);
            foe.invoke(c, enemy.bukkit.getUniqueId());
        }
        double most = 0;
        for (Wolf w : pack) most = Math.max(most, w.getX() - .5);
        farthest = Math.max(farthest, most);
        if (most > 16) away++;
        if (pack.stream().allMatch(w -> w.getX() > 12)) empty++;
        if (lure() && t > 100 && home < 0 && pack.stream().allMatch(Wolf::isSitting)) home = t;
        if (t >= (lure() ? END : 300)) {
            log("result " + String.join(",", scene, "" + run, "" + hurt, "" + gap, f(farthest), "" + away, "" + home,
                    "" + pushes, f(pushes == 0 ? 0 : push / pushes), f(pushes == 0 ? 0 : bend / pushes), "" + ports, "" + empty));
            cleanUp();
        }
    }
    private static String f(double v) { return String.format(Locale.ROOT, "%.3f", v); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void bite(EntityDamageByEntityEvent e) {
        if (scene == null || e.getEntity() != enemy.bukkit || !(e.getDamager() instanceof Wolf)) return;
        hurt++;
        if (count == 1 && last >= 0) gap = gap < 0 ? t - last : Math.min(gap, t - last);
        last = t;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void pushed(EntityKnockbackEvent e) {
        if (scene == null || e.getEntity() != enemy.bukkit || pack.isEmpty()) return;
        var k = e.getKnockback();
        double size = Math.hypot(k.getX(), k.getZ());
        if (size < 1e-6) return;
        // Only one wolf bites in the scenes that compare the direction.
        double dx = enemy.bukkit.getX() - pack.getFirst().getX(), dz = enemy.bukkit.getZ() - pack.getFirst().getZ();
        pushes++;
        push += size;
        bend += Math.toDegrees(Math.acos(Math.clamp((k.getX() * dx + k.getZ() * dz) / size / Math.max(1e-6, Math.hypot(dx, dz)), -1, 1)));
    }
}
