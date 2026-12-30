package probe;

import java.lang.reflect.Method;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Cow;
import org.bukkit.plugin.java.JavaPlugin;

/** A cow still ticking during its death animation must not open another hunt. */
public final class HerdProbe extends JavaPlugin {
    private Object wild;
    private Method prey;
    private Location home;
    private Cow first, second, last;
    private int tick;

    @Override public void onLoad() {
        Config.write("personality.wild.enabled", true, "personality.wild.hunt-range", 24,
                "personality.wild.leave-animals", 2);
    }

    @Override public void onEnable() {
        Bukkit.getScheduler().runTaskTimer(this, this::step, 60, 1);
    }

    private Cow cow(int dx) {
        return home.getWorld().spawn(home.clone().add(dx, 0, 0), Cow.class, a -> {
            a.setAdult();
            a.getAttribute(Attribute.MOVEMENT_SPEED).setBaseValue(0);
        });
    }

    private void check(String name, boolean expected, boolean dying) throws Exception {
        var world = home.getWorld();
        var nearby = world.getNearbyEntitiesByType(Cow.class, home, 24);
        if (nearby.size() != (dying || !last.isDead() ? 3 : 2) || !first.isValid() || !second.isValid()
                || !first.isTicking() || !second.isTicking()
                || dying && !(nearby.contains(last) && last.isDead() && last.isTicking()))
            throw new AssertionError("Wrong herd in " + name);
        Object target = prey.invoke(wild, home, (long)tick);
        if (expected ? target != first && target != second : target != null)
            throw new AssertionError(name + " selected " + target);
        getLogger().info("PROBE ok " + name + ": nearby " + nearby.size() + ", dying " + dying
                + ", selected " + (target != null));
    }

    private void step() {
        try {
            tick++;
            if (tick == 1) {
                var world = Bukkit.getWorlds().getFirst();
                world.setGameRule(org.bukkit.GameRules.SPAWN_MOBS, false);
                home = new Location(world, 8.5, -60, 8.5);
                for (int x=-1; x<=1; x++) for (int z=-1; z<=1; z++) world.getChunkAt(x,z).addPluginChunkTicket(this);
                wild = PatrolProbe.field(Bukkit.getPluginManager().getPlugin("TrailFang"), "wild");
                prey = wild.getClass().getDeclaredMethod("prey", Location.class, long.class);
                prey.setAccessible(true);
            }
            if (tick == 20) {
                first = cow(2);
                second = cow(4);
                last = cow(6);
            }
            if (tick == 40) {
                check("three", true, false);
                last.setHealth(0);
            }
            if (tick == 41) check("two-and-dying", Boolean.getBoolean("beforeHerdFix"), true);
            if (tick == 80) {
                check("two", false, false);
                getLogger().info("PROBE done");
                Bukkit.shutdown();
            }
        } catch (Throwable e) {
            getLogger().log(Level.SEVERE, "PROBE FAIL", e);
            Bukkit.shutdown();
        }
    }
}
