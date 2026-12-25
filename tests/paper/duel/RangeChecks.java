package probe;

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

/** How far away an opponent still has the attention of the wolves. It never fights back and looks away.
 * "seen": stands 20 blocks from sitting guards, in plain sight. "wall": the same behind a wall.
 * "near" and "far": walks to 30 and 55 blocks from the post and stays there.
 * "gone": walks on for 110 blocks. "back": walks to 75 blocks, then comes back to 20.
 * "walkNear" and "walkFar": like "near" and "far", away from an owner who stands still. */
public final class RangeChecks extends DuelChecks {
    private static final double WALK = .235;
    private int run, count, bites, first, held, late, away, empty, home;
    private double farthest;

    @Override boolean guarding() { return !scene.startsWith("walk"); }
    private boolean is(String name) { return scene.regionMatches(true, scene.startsWith("walk") ? 4 : 0, name, 0, name.length()); }
    private int end() { return is("gone") ? 1200 : is("seen") || is("wall") ? 400 : 900; }

    @Override void prepare() {
        resetScene();
        if (++run == 1) for (int x = 2; x <= 8; x++) for (int z = -1; z <= 0; z++) world.addPluginChunkTicket(x, z, this);
        fill(-12, 130, FLOOR, FLOOR + 3, -7, 7, Material.AIR);
        fill(-12, 130, FLOOR - 2, FLOOR - 1, -7, 7, Material.GRASS_BLOCK);
        if (is("wall")) fill(10, 10, FLOOR, FLOOR + 3, -7, 6, Material.STONE);
        bites = held = late = away = empty = 0;
        first = home = -1;
        farthest = 0;
        count = scene.endsWith("3") ? 3 : 1;
        owner.place(guarding() ? -11 : -2.5, FLOOR, guarding() ? 6.5 : .5, true);
        enemy.place(x(), FLOOR, .5, true);
        for (int i = 0; i < count; i++) pack.add(world.spawn(new Location(world, .5, FLOOR, .5 + new double[]{0, 2, -2}[i]), Wolf.class, w -> {
            w.setAdult();
            w.setTamed(true);
            w.setOwner(guarding() ? Bukkit.getOfflinePlayer(guardOwner) : owner.bukkit);
            w.setSitting(guarding());
            w.getAttribute(Attribute.MAX_HEALTH).setBaseValue(400);
            w.setHealth(400);
        }));
    }

    private double x() {
        if (is("seen") || is("wall")) return 20.5;
        double out = 6.5 + WALK * Math.max(0, t - 10);
        if (is("back")) return out <= 75.5 ? out : Math.max(20.5, 151 - out);
        return Math.min(is("near") ? 30.5 : is("far") ? 55.5 : 118, out);
    }

    @Override void play() throws Exception {
        enemy.place(x(), FLOOR, .5, true);
        enemy.look(enemy.bukkit.getEyeLocation().add(6, 0, 0));
        if (t == 5) for (Wolf w : pack) {
            Object c = Objects.requireNonNull(pet(w));
            // In "seen" and "wall" they are left sitting. The plugin sets the post when they get up.
            if (guarding() && !is("seen") && !is("wall")) {
                var post = c.getClass().getDeclaredMethod("setSitHome", Location.class);
                post.setAccessible(true);
                post.invoke(c, w.getLocation());
            }
            var foe = c.getClass().getDeclaredMethod("makeHostile", UUID.class);
            foe.setAccessible(true);
            foe.invoke(c, enemy.bukkit.getUniqueId());
        }
        double most = 0;
        for (Wolf w : pack) most = Math.max(most, w.getX() - .5);
        farthest = Math.max(farthest, most);
        if (t > 10 && pack.stream().anyMatch(w -> w.getTarget() == enemy.bukkit)) held++;
        if (most > 16) away++;
        if (pack.stream().allMatch(w -> w.getX() > 12)) empty++;
        if (guarding() && t > 100 && home < 0 && pack.stream().allMatch(Wolf::isSitting)) home = t;
        if (Boolean.getBoolean("trace") && t % 20 == 0) for (Wolf w : pack) log(String.format(Locale.ROOT,
                "track %s %d wolf %.1f target %s sit %s enemy %.1f", scene, t, w.getX(), w.getTarget() != null, w.isSitting(), x()));
        if (t >= end()) {
            log("result " + String.join(",", scene, "" + run, "" + bites, "" + first, "" + late, "" + held,
                    String.format(Locale.ROOT, "%.1f", farthest), "" + away, "" + empty, "" + home, "" + ports));
            cleanUp();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void bite(EntityDamageByEntityEvent e) {
        if (scene == null || e.getEntity() != enemy.bukkit || !(e.getDamager() instanceof Wolf)) return;
        bites++;
        if (first < 0) first = t;
        if (t > end() - 200) late++;
    }
}
