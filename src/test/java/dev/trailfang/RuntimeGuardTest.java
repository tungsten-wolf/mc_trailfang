package dev.trailfang;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.entity.Wolf;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.plugin.EventExecutor;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.objenesis.ObjenesisStd;

/** Checks that all plugin work is timed ({@link AiTimer}) and that one error stays contained. */
public final class RuntimeGuardTest {
    private static final ObjenesisStd OBJENESIS = new ObjenesisStd();
    private static final List<Registration> REGISTERED = new ArrayList<>();
    private static final List<LogRecord> LOGGED = new ArrayList<>();
    private static int assertions;

    private record Registration(Class<? extends Event> type, Listener listener, EventPriority priority,
                                EventExecutor executor, boolean ignoreCancelled) {
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError("FAILED: " + what);
        }
        assertions++;
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (self, method, args) ->
            switch (method.getName()) {
                case "equals" -> self == args[0];
                case "hashCode" -> System.identityHashCode(self);
                case "toString" -> type.getSimpleName();
                default -> handler.invoke(self, method, args);
            }));
    }

    private static void set(Class<?> owner, Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static TrailFang app() throws ReflectiveOperationException {
        LOGGED.clear();
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override public void publish(LogRecord entry) { LOGGED.add(entry); }
            @Override public void flush() { }
            @Override public void close() { }
        });
        TrailFang app = OBJENESIS.newInstance(TrailFang.class);
        set(JavaPlugin.class, app, "logger", logger);
        set(TrailFang.class, app, "pets", new LinkedHashMap<UUID, Companion>());
        set(TrailFang.class, app, "failed", new HashSet<UUID>());
        app.faults = new Faults(logger);
        return app;
    }

    private static Companion companion(TrailFang app, Runnable onValidityCheck) throws ReflectiveOperationException {
        UUID id = UUID.randomUUID();
        Wolf wolf = proxy(Wolf.class, (self, method, args) -> switch (method.getName()) {
            case "getUniqueId" -> id;
            case "getEntityId" -> 1;
            case "isValid" -> {
                onValidityCheck.run();
                yield false;
            }
            case "isDead" -> true;
            default -> method.getReturnType() == boolean.class ? false : null;
        });
        Companion pet = OBJENESIS.newInstance(Companion.class);
        set(Companion.class, pet, "app", app);
        set(Companion.class, pet, "wolf", wolf);
        app.pets.put(id, pet);
        return pet;
    }

    private static void spin(long millis) {
        long until = System.nanoTime() + millis * 1_000_000L;
        while (System.nanoTime() < until) {
            Thread.onSpinWait();
        }
    }

    private static double ms(long[] spent, AiTimer.Part part) {
        return spent[part.ordinal()] / 1e6;
    }

    private static void nestedTimeIsCountedOnce() {
        AiTimer.reset();
        long before = System.nanoTime();
        AiTimer.run(AiTimer.Part.MAIN, () -> {
            spin(10);
            AiTimer.run(AiTimer.Part.EVENTS, () -> spin(20));
            spin(10);
        });
        double wall = (System.nanoTime() - before) / 1e6;
        long[] spent = AiTimer.drain();
        double main = ms(spent, AiTimer.Part.MAIN);
        double events = ms(spent, AiTimer.Part.EVENTS);
        check(main >= 20 && events >= 20, "both parts are charged");
        check(main + events <= wall, "nested time is not counted twice");
        spin(5);
        check(ms(AiTimer.drain(), AiTimer.Part.MAIN) == 0, "time outside TrailFang is not counted");
    }

    private static void otherThreadsAreIgnored() throws InterruptedException {
        AiTimer.reset();
        Thread other = new Thread(() -> AiTimer.run(AiTimer.Part.TASKS, () -> spin(5)));
        other.start();
        other.join();
        check(ms(AiTimer.drain(), AiTimer.Part.TASKS) == 0, "asynchronous work does not count as tick time");
    }

    public static class Animal extends Event {
        private static final HandlerList HANDLERS = new HandlerList();
        @Override public HandlerList getHandlers() { return HANDLERS; }
        public static HandlerList getHandlerList() { return HANDLERS; }
    }

    public static final class Dog extends Animal {
    }

    private static final class Ears implements Listener {
        int heard;

        @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
        public void hear(Dog event) {
            this.heard++;
            spin(10);
        }
    }

    private static void listenersAreTimed() throws Exception {
        TrailFang app = app();
        AiTimer.reset();
        REGISTERED.clear();
        Ears ears = new Ears();
        AiTimer.listen(app, ears);
        check(REGISTERED.size() == 1, "one handler registered");
        Registration hear = REGISTERED.getFirst();
        check(hear.type == Dog.class && hear.priority == EventPriority.HIGH && hear.ignoreCancelled,
            "the @EventHandler settings are kept");
        hear.executor.execute(ears, new Animal());
        check(ears.heard == 0, "a sibling event from a shared handler list is ignored");
        hear.executor.execute(ears, new Dog());
        check(ears.heard == 1 && ms(AiTimer.drain(), AiTimer.Part.EVENTS) >= 10, "the handler runs and is timed");
    }

    /** Registers every listener class of the plugin and expects each @EventHandler method exactly once. */
    private static void everyPluginListenerRegisters() throws Exception {
        TrailFang app = app();
        Path classes = Path.of(TrailFang.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        List<String> names;
        if (Files.isDirectory(classes)) {
            try (var files = Files.list(classes.resolve("dev/trailfang"))) {
                names = files.map(file -> file.getFileName().toString()).toList();
            }
        } else {
            try (var jar = new java.util.jar.JarFile(classes.toFile())) {
                names = jar.stream().map(entry -> entry.getName().replace("dev/trailfang/", "")).toList();
            }
        }
        int listeners = 0;
        for (String name : names) {
            if (!name.endsWith(".class") || name.contains("/")) {
                continue;
            }
            Class<?> type = Class.forName("dev.trailfang." + name.replace(".class", ""), false, TrailFang.class.getClassLoader());
            if (!Listener.class.isAssignableFrom(type) || type.isInterface()) {
                continue;
            }
            int handlers = 0;
            for (Method method : type.getDeclaredMethods()) {
                handlers += method.isAnnotationPresent(EventHandler.class) ? 1 : 0;
            }
            REGISTERED.clear();
            AiTimer.listen(app, (Listener) OBJENESIS.newInstance(type));
            check(REGISTERED.size() == handlers, type.getSimpleName() + " registers " + handlers + " handlers");
            listeners++;
        }
        check(listeners >= 20, "listener classes were found");
    }

    /** Listeners and tasks that skip AiTimer would be missing from /tf diagnostics again. */
    private static void nothingBypassesTheTimer() throws Exception {
        try (var files = Files.list(Path.of("src/main/java/dev/trailfang"))) {
            for (Path file : files.toList()) {
                String name = file.getFileName().toString();
                String source = Files.readString(file);
                check(name.equals("AiTimer.java") || !source.contains(".registerEvents("), name + " uses AiTimer.listen");
                check(name.equals("AiTimer.java") || name.equals("TrailFang.java") || !source.contains("getScheduler()"),
                    name + " uses AiTimer.later or AiTimer.every");
                check(name.equals("WolfGoal.java") || !source.contains("implements Goal<"), name + " extends WolfGoal");
            }
        }
    }

    private static void goalErrorPausesOneWolf() throws Exception {
        TrailFang app = app();
        AiTimer.reset();
        Companion broken = companion(app, () -> { });
        Companion healthy = companion(app, () -> { });
        int[] runs = new int[2];
        WolfGoal bad = goal(broken, () -> {
            runs[0]++;
            spin(2);
            throw new NoSuchMethodError("Pathfinder.moveTo");
        });
        WolfGoal good = goal(healthy, () -> runs[1]++);
        for (int i = 0; i < 3; i++) {
            bad.tick();
            good.tick();
        }
        check(broken.paused && !healthy.paused, "only the failing wolf is paused");
        check(runs[0] == 1 && runs[1] == 3, "the paused goal is inert and the other wolf goes on");
        check(!bad.shouldActivate() && good.shouldActivate(), "a paused goal never activates");
        check(LOGGED.size() == 1 && LOGGED.getFirst().getThrown() instanceof NoSuchMethodError, "the error is logged once");
        check(ms(AiTimer.drain(), AiTimer.Part.GOALS) >= 2, "goal time is counted");
    }

    private static WolfGoal goal(Companion pet, Runnable work) {
        return new WolfGoal(pet) {
            @Override boolean canStart() { return true; }
            @Override void run() { work.run(); }
            @Override public com.destroystokyo.paper.entity.ai.GoalKey<Wolf> getKey() { return null; }
            @Override public java.util.EnumSet<com.destroystokyo.paper.entity.ai.GoalType> getTypes() {
                return java.util.EnumSet.noneOf(com.destroystokyo.paper.entity.ai.GoalType.class);
            }
        };
    }

    /** Runs the real main tick with the first wolf and most subsystems broken (the fixtures are bare). */
    private static void tickSurvivesErrors() throws Exception {
        TrailFang app = app();
        set(TrailFang.class, app, "hazards", OBJENESIS.newInstance(Hazards.class));
        set(TrailFang.class, app, "contact", OBJENESIS.newInstance(OwnerContact.class));
        set(TrailFang.class, app, "lookout", new WolfCare.Lookout());
        app.combat = new Combat(app);
        app.existing = OBJENESIS.newInstance(ExistingWolves.class);
        app.roster = OBJENESIS.newInstance(Roster.class);
        int[] reached = new int[1];
        Companion broken = companion(app, () -> {
            throw new NoSuchMethodError("Wolf.isValid");
        });
        companion(app, () -> reached[0]++);

        Method tick = TrailFang.class.getDeclaredMethod("tick");
        tick.setAccessible(true);
        tick.invoke(app);
        check(app.failed.contains(broken.wolf.getUniqueId()), "the failing wolf is marked");
        check(!app.pets.containsKey(broken.wolf.getUniqueId()), "the failing wolf is released");
        check(reached[0] > 0, "the wolf after the failing one still gets its turn");
        Map<String, Integer> faults = app.faults.counts();
        check(faults.keySet().stream().anyMatch(step -> step.startsWith("hazards")), "a failing step is recorded");
        check(faults.keySet().stream().anyMatch(step -> step.startsWith("roster")), "later steps still run: " + faults);

        int logged = LOGGED.size();
        tick.invoke(app);
        check(LOGGED.size() == logged && faults.values().stream().anyMatch(count -> count == 2),
            "a repeated failure is counted, not logged again");
    }

    public static void main(String[] args) throws Exception {
        PluginManager plugins = proxy(PluginManager.class, (self, method, given) -> {
            if (method.getName().equals("registerEvent")) {
                @SuppressWarnings("unchecked")
                Class<? extends Event> type = (Class<? extends Event>) given[0];
                REGISTERED.add(new Registration(type, (Listener) given[1], (EventPriority) given[2],
                    (EventExecutor) given[3], (boolean) given[5]));
            }
            return null;
        });
        set(Bukkit.class, null, "server", proxy(Server.class, (self, method, given) ->
            method.getName().equals("getPluginManager") ? plugins
                : method.getReturnType() == int.class ? 0 : method.getReturnType() == boolean.class ? false : null));

        nestedTimeIsCountedOnce();
        otherThreadsAreIgnored();
        listenersAreTimed();
        everyPluginListenerRegisters();
        nothingBypassesTheTimer();
        goalErrorPausesOneWolf();
        tickSurvivesErrors();
        System.out.println("RuntimeGuardTest PASSED (" + assertions + " assertions)");
    }
}
