package probe;

import io.papermc.paper.event.entity.EntityKnockbackEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.bukkit.Difficulty;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Wolf;
import org.bukkit.entity.Zombie;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDamageByEntityEvent;

/** Keeping four real zombies off an owner who stands still. The number is the size of the pack.
 * "zombie": they never die, so the push alone counts. "mortal": with the health of the game. */
public final class MobChecks extends DuelChecks {
    private static final int END = 400;
    private final List<Zombie> mobs = new ArrayList<>();
    private int run, ownerHits, wolfHits, bites, pushes;
    private double away, size;

    @Override void prepare() {
        resetScene();
        if (++run == 1) {
            fill(-31, 31, FLOOR, FLOOR + 4, -14, 14, Material.AIR);
            fill(-31, 31, FLOOR - 2, FLOOR - 1, -14, 14, Material.GRASS_BLOCK);
            world.setDifficulty(Difficulty.NORMAL);
        }
        mobs.forEach(Zombie::remove);
        mobs.clear();
        ownerHits = wolfHits = bites = pushes = 0;
        away = size = 0;
        owner.place(.5, FLOOR, .5, true);
        enemy.place(-28.5, FLOOR, 12.5, true);
        int count = scene.charAt(scene.length() - 1) - '0';
        for (int i = 0; i < count; i++) pack.add(world.spawn(new Location(world, -1.5, FLOOR, .5 + new double[]{0, 2, -2, 3.5}[i]), Wolf.class, w -> {
            w.setAdult();
            w.setTamed(true);
            w.setOwner(owner.bukkit);
            w.getAttribute(Attribute.MAX_HEALTH).setBaseValue(400);
            w.setHealth(400);
        }));
        for (int i = 0; i < 4; i++) {
            // Another side for every run, the same for every JAR.
            double turn = run * 2.4 + i * .5;
            mobs.add(world.spawn(new Location(world, .5 + 10 * Math.cos(turn), FLOOR, .5 + 10 * Math.sin(turn)), Zombie.class, z -> {
                z.setAdult();
                z.setShouldBurnInDay(false);
                z.setRemoveWhenFarAway(false);
                z.getEquipment().clear();
                if (scene.startsWith("mortal")) return;
                z.getAttribute(Attribute.MAX_HEALTH).setBaseValue(400);
                z.setHealth(400);
            }));
        }
    }

    @Override void play() {
        owner.place(.5, FLOOR, .5, true);
        if (t == 5) for (Zombie z : mobs) z.setTarget(owner.bukkit);
        if (t >= END) {
            log("result " + String.join(",", scene, "" + run, "" + ownerHits, "" + wolfHits, "" + bites,
                    f(pushes == 0 ? 0 : away / pushes), f(pushes == 0 ? 0 : size / pushes), "" + ports));
            mobs.forEach(Zombie::remove);
            mobs.clear();
            cleanUp();
        }
    }
    private static String f(double v) { return String.format(Locale.ROOT, "%.3f", v); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void struck(EntityDamageByEntityEvent e) {
        if (scene == null) return;
        if (mobs.contains(e.getDamager())) {
            if (e.getEntity() == owner.bukkit) {
                ownerHits++;
                e.setDamage(.01);
            } else if (pack.contains(e.getEntity())) wolfHits++;
        }
        if (pack.contains(e.getDamager()) && mobs.contains(e.getEntity())) bites++;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void pushed(EntityKnockbackEvent e) {
        if (scene == null || !mobs.contains(e.getEntity())) return;
        var k = e.getKnockback();
        double much = Math.hypot(k.getX(), k.getZ());
        if (much < 1e-6) return;
        double dx = e.getEntity().getX() - .5, dz = e.getEntity().getZ() - .5;
        pushes++;
        size += much;
        // 1: straight away from the owner. -1: into the arms of the owner.
        away += (k.getX() * dx + k.getZ() * dz) / much / Math.max(.01, Math.hypot(dx, dz));
    }
}
