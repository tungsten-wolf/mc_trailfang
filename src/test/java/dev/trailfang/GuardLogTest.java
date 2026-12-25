package dev.trailfang;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.World;

/** What a guard remembers for its owner, how often it is told, and what survives a restart. */
public final class GuardLogTest {
    private static final UUID OWNER = new UUID(1, 1), STEVE = new UUID(1, 2), EVE = new UUID(1, 3), HOME = new UUID(1, 4);
    private static int checks;

    private static void check(boolean passed, String message) {
        checks++;
        if (!passed) throw new AssertionError(message);
    }

    private static World world(UUID id) {
        return (World) Proxy.newProxyInstance(World.class.getClassLoader(), new Class<?>[] {World.class},
            (self, method, args) -> method.getName().equals("getUID") ? id : method.getName().equals("hashCode") ? (Object) id.hashCode() : method.getName().equals("equals") ? self == args[0] : null);
    }

    private static Location at(World w, double x) {
        return new Location(w, x, 64, 0);
    }

    private static void rows() {
        GuardLog.Entry e = new GuardLog.Entry(OWNER, 1234, GuardLog.Kind.FOUGHT, HOME, 1.25, 64, -7.5, STEVE, "Steve 이름 =");
        e.lost = 2;
        e.told = true;
        GuardLog.Entry back = GuardLog.Entry.decode(e.encode());
        check(back.encode().equals(e.encode()) && back.text.equals(e.text) && back.lost == 2 && back.told && back.visitor.equals(STEVE), "a row reads back as it was");
        GuardLog.Entry death = GuardLog.Entry.decode(new GuardLog.Entry(OWNER, 1, GuardLog.Kind.DEATH, HOME, 0, 0, 0, null, "{\"text\":\"a b\"}").encode());
        check(death.visitor == null && death.text.equals("{\"text\":\"a b\"}"), "a message has no visitor");
        for (String bad : List.of("", "x", e.encode() + " y", e.encode().replace("FOUGHT", "PLAYED"))) {
            boolean refused = false;
            try {
                GuardLog.Entry.decode(bad);
            } catch (IllegalArgumentException ex) {
                refused = true;
            }
            check(refused, "refuses " + bad);
        }
    }

    private static List<GuardLog.Entry> read(Path file) throws Exception {
        return Files.exists(file) ? Files.readAllLines(file).stream().map(GuardLog.Entry::decode).toList() : List.of();
    }

    private static void visits(Path folder) throws Exception {
        World home = world(HOME), nether = world(new UUID(1, 5));
        Path file = folder.resolve("guard-log.txt");
        GuardLog log = new GuardLog(null, file);
        log.save();
        check(!Files.exists(file), "no file without an event");

        log.met(OWNER, STEVE, "Steve", at(home, 3), GuardLog.Kind.WARNED, false, 1000);
        log.save();
        check(read(file).isEmpty(), "the owner was there");
        log.met(OWNER, STEVE, "Steve", at(home, 3), GuardLog.Kind.WARNED, true, 1000);
        log.met(OWNER, STEVE, "Steve", at(home, 9), GuardLog.Kind.FOUGHT, true, 1060);
        log.met(OWNER, STEVE, "Steve", at(home, 9), GuardLog.Kind.BITTEN, true, 1070);
        log.save();
        List<GuardLog.Entry> rows = read(file);
        check(rows.size() == 1 && rows.getFirst().kind == GuardLog.Kind.FOUGHT && rows.getFirst().at == 1070 && rows.getFirst().x == 3, "one visit, its worst moment and where it began");

        log.met(OWNER, EVE, "Eve", at(home, 3), GuardLog.Kind.WARNED, true, 1080);
        log.met(OWNER, STEVE, "Steve", at(nether, 3), GuardLog.Kind.WARNED, true, 1090);
        log.met(OWNER, STEVE, "Steve", at(home, 3), GuardLog.Kind.WARNED, true, 3000);
        log.save();
        check(read(file).size() == 4, "someone else, another world and another hour are other events");

        // The owner comes back while Steve is still there.
        log.met(OWNER, STEVE, "Steve", at(home, 3), GuardLog.Kind.FOUGHT, false, 3010);
        log.save();
        check(read(file).get(3).told && !read(file).get(0).told, "what the owner sees needs no telling");
        check(log.tell(EVE, at(home, 0), 10) == null, "nothing for another owner");
        check(log.tell(OWNER, at(home, 500), 10) == null, "nothing far from the place");

        GuardLog again = new GuardLog(null, file);
        GuardLog.Entry first = again.tell(OWNER, at(home, 0), 100), second = again.tell(OWNER, at(home, 0), 200);
        check(first.text.equals("Eve") && second.text.equals("Steve"), "after a restart, the latest first");
        check(again.tell(OWNER, at(home, 0), 300) == null, "and every event only once");
        again.save();
        check(read(file).stream().filter(e -> !e.told).count() == 1, "only the one in the other world is left");
    }

    private static void many(Path folder) throws Exception {
        World home = world(HOME);
        Path file = folder.resolve("many.txt");
        GuardLog log = new GuardLog(null, file);
        for (int i = 0; i < 30; i++) log.met(OWNER, new UUID(2, i), "P" + i, at(home, 1), GuardLog.Kind.WARNED, true, 5000 + i);
        log.save();
        check(read(file).size() == GuardLog.MOST && read(file).getLast().text.equals("P29"), "the oldest make room");
        int told = 0;
        for (int i = 0; i < 10; i++) if (log.tell(OWNER, at(home, 0), 100 + 100 * i) != null) told++;
        check(told == 3, "three growls at one return, not twenty: " + told);
        log.save();
        check(read(file).stream().allMatch(e -> e.told), "the others are only on the list");
    }

    private static void words() {
        String before = LocaleText.language;
        LocaleText.language = "ko";
        check(GuardLog.ago(5).equals("방금") && GuardLog.ago(150).equals("2분 전") && GuardLog.ago(7300).equals("2시간 전") && GuardLog.ago(200000).equals("2일 전"), "how long ago");
        LocaleText.language = before;
        Location eye = new Location(null, 0, 65, 0, 0, 0);
        Location far = Telling.place(eye, 0, 65, 40), under = Telling.place(eye, 0.1, 20, 1);
        check(far.getZ() == 4 && far.getX() == 0, "it looks that way");
        check(under.getY() > 63, "and not at its own feet");
    }

    public static void main(String[] args) throws Exception {
        Path folder = Files.createTempDirectory("guard-log");
        try {
            rows();
            visits(folder);
            many(folder);
            words();
        } finally {
            try (var files = Files.list(folder)) {
                for (Path f : files.toList()) Files.delete(f);
            }
            Files.delete(folder);
        }
        System.out.println("GuardLogTest PASSED (" + checks + " checks)");
    }
}
