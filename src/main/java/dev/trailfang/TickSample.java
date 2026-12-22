package dev.trailfang;

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;

/**
 * Rolling tick diagnostics for TrailFang. The AI time is everything {@link AiTimer} saw in the tick.
 * The server's own path following and entity ticking for wolves are not part of it.
 * Always tracks lightweight latest-tick / rolling metrics so /trailfang diagnostics
 * works on demand, and logs periodic 600-tick summaries when diagnostics.measure-ticks is true.
 */
final class TickSample implements Listener {
    private static final int WINDOW = 600;
    private final TrailFang app;
    private final double[] ai = new double[WINDOW];
    private final double[] server = new double[WINDOW];
    /** Milliseconds per {@link AiTimer.Part}, by part and then by tick. */
    private final double[][] parts = new double[AiTimer.Part.values().length][WINDOW];
    private boolean periodicLog;
    private int count;
    private int totalRecorded;
    private int lastActive = -1;
    private boolean ticked;
    private double lastAiMs;
    private double lastServerMs;
    private double peakAiMs;
    private long slowTicks;

    TickSample(TrailFang app) {
        this(app, true);
    }

    TickSample(TrailFang app, boolean periodicLog) {
        this.app = app;
        this.periodicLog = periodicLog;
    }

    void setPeriodicLog(boolean enabled) {
        this.periodicLog = enabled;
    }

    /** Marks that the plugin ran this tick; {@link #end} skips ticks where it did not. */
    void ticked() {
        this.ticked = true;
    }

    record Snapshot(int samples, int activeWolves, double lastAiMs, double medianAiMs, double p95AiMs,
                    double peakAiMs, double medianServerMs, double p95ServerMs, long slowTicks,
                    long cacheHits, long cacheMisses, double cacheHitRate, long cacheInvalidations,
                    long localScans, long throttledScans, Map<AiTimer.Part, Double> averageMs) {}

    Snapshot snapshot() {
        int active = 0;
        for (var c : app.pets.values()) {
            if (c.wolf.isTicking() && c.free()) active++;
        }
        int n = Math.min(totalRecorded, WINDOW);
        if (n <= 0) {
            return new Snapshot(0, active, lastAiMs, 0, 0, peakAiMs, 0, 0, slowTicks,
                    CollisionPlane.totalHits(), CollisionPlane.totalMisses(), CollisionPlane.hitRate(),
                    CollisionPlane.totalInvalidations(), CollisionPlane.totalLocalScans(), CollisionPlane.totalThrottledScans(), averages(n));
        }
        double[] aiCopy = Arrays.copyOf(ai, n);
        double[] srvCopy = Arrays.copyOf(server, n);
        Arrays.sort(aiCopy);
        Arrays.sort(srvCopy);
        int mid = Math.max(0, (n - 1) / 2);
        int p95 = Math.min(n - 1, (int) Math.floor(n * 0.95));
        return new Snapshot(n, active, lastAiMs, aiCopy[mid], aiCopy[p95], peakAiMs,
                srvCopy[mid], srvCopy[p95], slowTicks,
                CollisionPlane.totalHits(), CollisionPlane.totalMisses(), CollisionPlane.hitRate(),
                CollisionPlane.totalInvalidations(), CollisionPlane.totalLocalScans(), CollisionPlane.totalThrottledScans(), averages(n));
    }

    private Map<AiTimer.Part, Double> averages(int n) {
        Map<AiTimer.Part, Double> averages = new EnumMap<>(AiTimer.Part.class);
        for (AiTimer.Part part : AiTimer.Part.values()) {
            averages.put(part, Arrays.stream(parts[part.ordinal()], 0, n).average().orElse(0));
        }
        return averages;
    }

    @EventHandler
    public void end(ServerTickEndEvent event) {
        long[] spent = AiTimer.drain();
        if (!ticked) return;
        ticked = false;
        int active = 0;
        for (var c : app.pets.values()) {
            if (c.wolf.isTicking() && c.free()) active++;
        }
        double aiMs = Arrays.stream(spent).sum() / 1e6;
        double srvMs = event.getTickDuration();
        lastAiMs = aiMs;
        lastServerMs = srvMs;
        if (aiMs > peakAiMs) peakAiMs = aiMs;
        if (aiMs >= 5.0) slowTicks++;
        if (periodicLog && lastActive != active) {
            count = 0;
            lastActive = active;
        }
        ai[count] = aiMs;
        server[count] = srvMs;
        for (int part = 0; part < spent.length; part++) {
            parts[part][count] = spent[part] / 1e6;
        }
        totalRecorded++;
        if (++count < WINDOW) return;
        if (periodicLog) {
            double[] aiCopy = Arrays.copyOf(ai, WINDOW);
            double[] srvCopy = Arrays.copyOf(server, WINDOW);
            Arrays.sort(aiCopy);
            Arrays.sort(srvCopy);
            app.getLogger().info(String.format(Locale.ROOT,
                    "600 ticks, active wolves=%d, TrailFang median/p95/peak=%.4f/%.4f/%.3f ms, server median/p95=%.3f/%.3f ms, collision cache=%.1f%% (%d hits), local scans=%d (throttled=%d), average ms by part=%s",
                    active, aiCopy[299], aiCopy[569], peakAiMs, srvCopy[299], srvCopy[569],
                    CollisionPlane.hitRate(), CollisionPlane.totalHits(),
                    CollisionPlane.totalLocalScans(), CollisionPlane.totalThrottledScans(), describe(averages(WINDOW))));
        }
        count = 0;
    }

    static String describe(Map<AiTimer.Part, Double> averages) {
        StringBuilder text = new StringBuilder();
        averages.forEach((part, ms) -> text.append(text.isEmpty() ? "" : ", ")
                .append(part.name().toLowerCase(Locale.ROOT)).append(String.format(Locale.ROOT, " %.4f", ms)));
        return text.toString();
    }
}
