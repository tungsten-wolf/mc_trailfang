package probe;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Map;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.sensing.Sensor;
import org.bukkit.craftbukkit.entity.CraftEntity;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Hoglin;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Piglin;
import org.bukkit.entity.Vindicator;

/** Optional paired experiments only. Never reseed Paper's shared generator or change an active actor's ID. */
final class TrialStreams {
    private static final String[] IDS = System.getProperty("trial.wave_ids", "").split(",");
    private final long seed = Long.getLong("trial.actor_seed");
    private final int split = Integer.getInteger("trial.split_tick", -1);
    private final Integer opening = Integer.getInteger("trial.opening");
    private final Integer ambient = Integer.getInteger("trial.ambient_time");
    private final Long sensorSeed = Long.getLong("trial.sensor_seed");
    private final Field soundTime;
    private final Constructor<?> generator;
    private final Field random;
    private final Method getRandom;

    static boolean enabled() { return System.getProperty("trial.actor_seed") != null; }

    String columns() {
        return sensorSeed == null ? "" : ",sensors";
    }

    // Optional paired control only. A brain randomized each first scan before we seeded
    // the entity. Re-run that native initialization once, without touching the scan rates,
    // observations, goals, motion or RNG of the fight. Log phases, not entity identifiers.
    String sensors(Mob actor, int run) throws ReflectiveOperationException {
        if (sensorSeed == null) return "";
        if (!(actor instanceof Piglin || actor instanceof Hoglin)) return ",-";
        var mob = (net.minecraft.world.entity.Mob)((CraftEntity)actor).getHandle();
        Field map = Brain.class.getDeclaredField("sensors");
        Field next = Sensor.class.getDeclaredField("timeToTick");
        map.setAccessible(true);
        next.setAccessible(true);
        var phases = new ArrayList<String>();
        for (Object entry : ((Map<?,?>)map.get(mob.getBrain())).values()) {
            var sensor = (Sensor<?>)entry;
            String name = sensor.getClass().getSimpleName();
            sensor.randomlyDelayStart(RandomSource.create(sensorSeed + 10007L*run + name.hashCode()*131L));
            phases.add(name + "=" + next.getLong(sensor));
        }
        if (phases.isEmpty()) throw new AssertionError("Missing piglin sensors");
        phases.sort(null);
        return "," + String.join("|", phases);
    }

    static void align(World world, int wave) {
        align(world, wave, Integer.parseInt(IDS[wave]));
    }

    // The Nether may allocate entities in other chunks during the pre-roll. Give
    // the fighters their own starting point, before any of them enter the world.
    static void beforeRelease(World world, int wave) {
        int gap = Integer.getInteger("trial.release_gap", 0);
        if (gap > 0) align(world, wave, Integer.parseInt(IDS[wave]) + gap);
    }

    private static void align(World world, int wave, int next) {
        if (wave == 0 && next == 1) return;
        Location scratch = new Location(world, 12.5, FieldProbe.Y+4, .5);
        for (int i=0; i<4096; i++) {
            // These entities are never added to the world.
            int id = world.createEntity(scratch, ArmorStand.class).getEntityId();
            if (id == next-1) return;
            if (id >= next) break;
        }
        throw new AssertionError("Cannot align wave " + wave);
    }

    static void check(FieldProbe.Lane l, int wave) {
        if (l.owner.bukkit.getEntityId() != Integer.parseInt(IDS[wave]))
            throw new AssertionError("Actor numbering changed in wave " + wave);
    }

    TrialStreams() throws ReflectiveOperationException {
        Class<?> entity = Class.forName("net.minecraft.world.entity.Entity");
        random = entity.getDeclaredField("random");
        random.setAccessible(true);
        getRandom = entity.getMethod("getRandom");
        soundTime = ambient == null ? null : Class.forName("net.minecraft.world.entity.Mob").getField("ambientSoundTime");
        generator = Class.forName("ca.spottedleaf.moonrise.common.util.ThreadUnsafeRandom").getConstructor(long.class);
    }

    void sample(FieldProbe.Lane l, int tick) throws ReflectiveOperationException {
        sample(l, tick, l.kind);
    }

    void sample(FieldProbe.Lane l, int tick, String scenario) throws ReflectiveOperationException {
        if (tick != 1 && tick != split) return;
        for (Entity e : l.actors) {
            if (!(e instanceof Mob a) || !a.isValid() || (tick != 1 && !(a instanceof Vindicator))) continue;
            int stream = tick == 1 && opening != null ? opening : l.run;
            Object local = generator.newInstance(seed + stream*10007L + scenario.hashCode()*13L + l.actors.indexOf(a));
            Object handle = a.getClass().getMethod("getHandle").invoke(a);
            // Waiting mobs can already have made a sound before release. Its pitch consumes
            // the same random stream as the melee path timer. Set the initial age only.
            if (soundTime != null && tick == 1) soundTime.setInt(handle, ambient);
            random.set(handle, local);
            if (getRandom.invoke(handle) != local) throw new AssertionError("Cannot isolate actor stream");
        }
    }
}
