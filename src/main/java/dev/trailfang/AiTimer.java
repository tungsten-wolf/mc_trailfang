package dev.trailfang;

import java.lang.reflect.Method;
import java.util.Arrays;
import org.bukkit.Bukkit;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.plugin.EventExecutor;

/**
 * Measures the main-thread time TrailFang spends each tick and splits it by where it was spent.
 *
 * <p>Every entry point into the plugin goes through here: the main tick, mob goals ({@link WolfGoal}),
 * listeners ({@link #listen}) and scheduled tasks ({@link #later}, {@link #every}). Register new
 * listeners and tasks the same way, or /tf diagnostics will under-report them. Nested work is
 * charged to the inner part only, so the parts add up to the total without double counting.
 */
final class AiTimer {
    enum Part {
        MAIN,
        GOALS,
        EVENTS,
        TASKS
    }

    private static final long[] SPENT = new long[Part.values().length];
    private static Thread owner = Thread.currentThread();
    private static Part open;
    private static long since;

    private AiTimer() {
    }

    /** Clears old measurements and binds the timer to the calling (server) thread. */
    static void reset() {
        owner = Thread.currentThread();
        open = null;
        Arrays.fill(SPENT, 0L);
    }

    static void run(Part part, Runnable work) {
        if (Thread.currentThread() != owner) {
            work.run();
            return;
        }
        Part outer = enter(part);
        try {
            work.run();
        } finally {
            leave(outer);
        }
    }

    /** Starts charging time to {@code part}. Pass the result to {@link #leave} in a finally block. */
    static Part enter(Part part) {
        Part outer = open;
        charge();
        open = part;
        return outer;
    }

    static void leave(Part outer) {
        charge();
        open = outer;
    }

    private static void charge() {
        long now = System.nanoTime();
        if (open != null) {
            SPENT[open.ordinal()] += now - since;
        }
        since = now;
    }

    /** Nanoseconds per {@link Part} since the previous call. */
    static long[] drain() {
        charge();
        long[] spent = SPENT.clone();
        Arrays.fill(SPENT, 0L);
        return spent;
    }

    static void later(TrailFang app, Runnable work) {
        Bukkit.getScheduler().runTask(app, () -> run(Part.TASKS, work));
    }

    static void later(TrailFang app, long delay, Runnable work) {
        Bukkit.getScheduler().runTaskLater(app, () -> run(Part.TASKS, work), delay);
    }

    static void every(TrailFang app, long delay, long period, Runnable work) {
        Bukkit.getScheduler().runTaskTimer(app, () -> run(Part.TASKS, work), delay, period);
    }

    /** Same as PluginManager.registerEvents, with every handler timed. */
    static void listen(TrailFang app, Listener listener) {
        for (Class<?> type = listener.getClass(); Listener.class.isAssignableFrom(type); type = type.getSuperclass()) {
            for (Method method : type.getDeclaredMethods()) {
                if (method.isAnnotationPresent(EventHandler.class) && !method.isBridge()) {
                    register(app, listener, method);
                }
            }
        }
    }

    private static void register(TrailFang app, Listener listener, Method method) {
        method.setAccessible(true);
        EventHandler handler = method.getAnnotation(EventHandler.class);
        Class<? extends Event> type = method.getParameterTypes()[0].asSubclass(Event.class);
        EventExecutor call = EventExecutor.create(method, type);
        Bukkit.getPluginManager().registerEvent(type, listener, handler.priority(), (target, event) -> {
            if (!type.isInstance(event)) {
                return; // Handler lists are shared with sibling events such as other damage types.
            }
            if (Thread.currentThread() != owner) {
                call.execute(target, event);
                return;
            }
            Part outer = enter(Part.EVENTS);
            try {
                call.execute(target, event);
            } finally {
                leave(outer);
            }
        }, app, handler.ignoreCancelled());
    }
}
