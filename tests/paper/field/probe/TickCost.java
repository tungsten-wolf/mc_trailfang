package probe;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import org.bukkit.Bukkit;

/** Read the last completed tick in the plugin's own diagnostics. No change
 * to AI scheduling, timing state or the start/end of any encounter. */
final class TickCost {
    private final Object sample;
    private final Field total, ai, server;
    private final StringBuilder rows = new StringBuilder("cycle,scene,tick,aiNanos,serverNanos\n");
    private int previous = -1;

    private static Field field(Object object, String name) throws ReflectiveOperationException {
        Field f = object.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    TickCost() throws ReflectiveOperationException {
        var plugin = Bukkit.getPluginManager().getPlugin("TrailFang");
        sample = field(plugin, "tickSample").get(plugin);
        total = field(sample, "totalRecorded");
        ai = field(sample, "lastAiMs");
        server = field(sample, "lastServerMs");
    }

    // First and last setup operations are outside this window. Keep one
    // sequence counter per phase to catch a stale or missed sample.
    void read(int cycle, String scene, int tick) throws ReflectiveOperationException {
        int now = total.getInt(sample);
        if (tick > 1 && now != previous + 1) throw new IllegalStateException("Missed diagnostics tick");
        previous = now;
        rows.append(cycle).append(',').append(scene).append(',').append(tick).append(',')
            .append(Math.round(ai.getDouble(sample) * 1e6)).append(',')
            .append(Math.round(server.getDouble(sample) * 1e6)).append('\n');
    }

    void save() throws java.io.IOException {
        Files.writeString(Path.of("timing.csv"), rows);
    }
}
