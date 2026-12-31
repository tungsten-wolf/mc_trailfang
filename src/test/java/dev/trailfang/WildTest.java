package dev.trailfang;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Animals;

/** Which animals belong to somebody, which chunks are loaded first, and what is remembered about lost guards. Hunts and pups are checked on a real server, see WildProbe. */
public final class WildTest {
    private static int checks;

    private static void check(boolean passed, String message) {
        checks++;
        if (!passed) throw new AssertionError(message);
    }

    /** A meadow with its grass at 63, and blocks on it. */
    private static final class Meadow implements Pen.Ground {
        final Map<List<Integer>, Pen.Cell> blocks = new HashMap<>();
        int loaded = 1000;

        Meadow put(Pen.Cell cell, int x, int y, int z) {
            this.blocks.put(List.of(x, y, z), cell);
            return this;
        }

        /** A square of this half width around the origin. */
        Meadow ring(Pen.Cell cell, int half, int y) {
            for (int i = -half; i <= half; i++) this.put(cell, i, y, -half).put(cell, i, y, half).put(cell, -half, y, i).put(cell, half, y, i);
            return this;
        }

        @Override
        public Pen.Cell at(int x, int y, int z) {
            if (Math.max(Math.abs(x), Math.abs(z)) > this.loaded) return Pen.Cell.UNKNOWN;
            return this.blocks.getOrDefault(List.of(x, y, z), y < 64 ? Pen.Cell.SOLID : Pen.Cell.OPEN);
        }
    }

    private static boolean kept(Meadow m) {
        return new Pen(m).keeps(1, 64, 1);
    }

    private static void pens() {
        check(!kept(new Meadow()), "an animal on a meadow is wild");
        check(kept(new Meadow().ring(Pen.Cell.TALL, 5, 64)), "one behind a fence is not");
        check(kept(new Meadow().ring(Pen.Cell.TALL, 20, 64)), "nor in a large pasture");
        check(!kept(new Meadow().ring(Pen.Cell.TALL, 5, 64).put(Pen.Cell.OPEN, 5, 64, 2)), "a gate that is open lets it out");
        check(!kept(new Meadow().ring(Pen.Cell.SOLID, 5, 64)), "one block high is no obstacle");
        check(kept(new Meadow().ring(Pen.Cell.SOLID, 5, 64).ring(Pen.Cell.SOLID, 5, 65)), "two are");
        check(kept(new Meadow().ring(Pen.Cell.TALL, 5, 64).put(Pen.Cell.SOLID, 4, 64, 0)), "animals do not walk along the top of a fence");
        Meadow pit = new Meadow();
        for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) for (int y = 62; y <= 63; y++) pit.put(Pen.Cell.OPEN, x, y, z);
        check(new Pen(pit).keeps(0, 62, 0), "a pit keeps an animal");
        Meadow lake = new Meadow();
        for (int x = 6; x <= 12; x++) for (int z = -40; z <= 40; z++) lake.put(Pen.Cell.WATER, x, 63, z);
        check(!kept(lake), "water does not");
        Meadow edge = new Meadow();
        edge.loaded = 10;
        check(kept(edge), "in doubt it belongs to somebody");
        Pen pen = new Pen(new Meadow().ring(Pen.Cell.TALL, 5, 64));
        check(pen.keeps(0, 64, 0) && pen.keeps(3, 64, -3) && !pen.keeps(8, 64, 0), "the pen is known for the next animal, the meadow outside is free");
    }

    private static void spiral() {
        Set<List<Integer>> seen = new HashSet<>();
        for (int n = 0; n < 49; n++) {
            int[] at = WildChunks.spiral(n);
            seen.add(List.of(at[0], at[1]));
            int ring = (int) Math.ceil((Math.sqrt(n + 1) - 1) / 2);
            check(Math.max(Math.abs(at[0]), Math.abs(at[1])) == ring, "chunk " + n + " is in ring " + ring);
        }
        check(seen.size() == 49, "every chunk once");
    }

    private static void needs() {
        check(Wild.hungry(false, 15, 4, 8) && !Wild.hungry(false, 16, 4, 8), "they set out below four pieces each");
        check(Wild.hungry(true, 31, 4, 64) && !Wild.hungry(true, 32, 4, 64), "and stop at eight");
        check(Wild.hungry(true, 11, 4, 3) && !Wild.hungry(true, 12, 4, 3) && !Wild.hungry(false, 8, 4, 3), "or when small bags are full");
        check(Wild.hunters(1) == 1 && Wild.hunters(3) == 1 && Wild.hunters(4) == 2 && Wild.hunters(9) == 2, "most of them stay");
    }

    private static void survivors() {
        for (boolean dead : new boolean[] {true, false}) {
            var animal = (Animals) Proxy.newProxyInstance(WildTest.class.getClassLoader(), new Class<?>[]{Animals.class},
                (self, method, args) -> switch (method.getName()) {
                    case "isDead" -> dead;
                    case "isValid" -> dead;
                    case "isTicking" -> true;
                    default -> throw new AssertionError("examined unavailable prey: " + method);
                });
            check(!Wild.huntable(animal), dead ? "a dying animal is not a survivor" : "a removed animal is not a survivor");
        }
    }

    private static World world(UUID id) {
        return (World) Proxy.newProxyInstance(WildTest.class.getClassLoader(), new Class<?>[]{World.class}, (self, method, args) -> switch (method.getName()) {
            case "getUID" -> id;
            case "hashCode" -> id.hashCode();
            case "equals" -> self == args[0];
            default -> null;
        });
    }

    private static void losses() throws Exception {
        Path folder = Files.createTempDirectory("wild"), file = folder.resolve("wild.txt");
        Logger log = Logger.getAnonymousLogger();
        log.setLevel(Level.OFF);
        World home = world(new UUID(2, 1)), nether = world(new UUID(2, 2));
        UUID owner = new UUID(1, 1), other = new UUID(1, 2);
        Losses book = new Losses(file, log);
        book.save();
        check(!Files.exists(file), "no file without a loss");
        Losses.Post post = Losses.Post.at(owner, new Location(home, 10.5, 64, -3.25, 90, 0));
        book.add(post);
        book.add(Losses.Post.at(other, new Location(home, 11, 64, -3)));
        book.save();
        Losses again = new Losses(file, log);
        check(again.size() == 2 && again.near(owner, new Location(home, 0, 64, 0), 32).equals(List.of(post)), "a post is remembered after a restart, for its owner only");
        check(again.near(owner, new Location(nether, 10, 64, -3), 32).isEmpty() && again.near(owner, new Location(home, 100, 64, 0), 32).isEmpty(), "not in another place");
        check(again.remove(post) && !again.remove(post) && again.size() == 1, "one pup for each");
        check(Losses.Post.decode(post.encode() + " true").equals(post), "a row from an older version is still read");
        for (int i = 0; i < 40; i++) again.add(Losses.Post.at(owner, new Location(home, i, 64, 0)));
        check(again.near(owner, new Location(home, 0, 64, 0), 1000).size() == Losses.MOST && again.near(other, new Location(home, 0, 64, 0), 32).size() == 1, "an owner cannot push out the others");
        Files.writeString(file, "nonsense\n" + post.encode() + "\n" + post.encode().replace("10.500", "NaN") + "\n");
        check(new Losses(file, log).size() == 1, "damaged rows are skipped");
        Files.deleteIfExists(file);
        Files.delete(folder);
    }

    private static Might.Body wolf(double health, double coat, double armor, double toughness, int protection, double bite) {
        return new Might.Body(health, coat, coat > 0 ? 1 : 0, armor, toughness, protection, 0, bite);
    }

    private static boolean near(double a, double b) {
        return Math.abs(a - b) < 1e-9;
    }

    private static void might() {
        // Everybody wears nothing: bites it survives, and the damage of its blows. Iron armor and an iron sword, then the best there is.
        Might.Body bare = wolf(40, 0, 0, 0, 0, 4), hurt = wolf(5, 0, 0, 0, 0, 4);
        Might.Blow iron = new Might.Blow(6, false), best = new Might.Blow(11, false);
        Might.Foe knight = new Might.Foe(20, 15, 0, 0), lord = new Might.Foe(20, 20, 12, 16);
        check(near(Might.odds(Collections.nCopies(4, bare), knight, iron, null), 20 / knight.bitten(4) / (160 / 6.0)), "four that are alike count as before");
        check(Might.odds(Collections.nCopies(4, bare), knight, iron, null) < Exile.HOPELESS && Might.odds(Collections.nCopies(4, bare), lord, best, null) > Exile.HOPELESS,
            "four healthy wolves stand up to iron, not to netherite");
        check(Might.odds(Collections.nCopies(4, hurt), lord, iron, null) > Exile.HOPELESS, "four that are nearly dead do not");

        // Each wolf has its own gear.
        Might.Body clad = wolf(40, 0, 20, 3, 0, 7), warded = wolf(40, 0, 20, 3, 4, 7), coated = wolf(40, 64, 11, 0, 0, 4);
        check(near(warded.taken(best), clad.taken(best) * 0.84), "protection IV takes sixteen percent off");
        check(near(coated.lasts(iron, null), 64 / Math.ceil(coated.taken(iron)) + 40 / 6.0), "vanilla wolf armor wears down first, then nothing is left of it");
        check(near(clad.lasts(iron, best), clad.lasts(best, null)), "the harder of what it holds and what it did counts");
        Might.Body feathered = new Might.Body(40, 0, 0, 0, 0, 0, 8, 4);
        check(near(feathered.taken(new Might.Blow(10, true)), 6.8) && near(feathered.taken(iron), 6), "projectile protection helps against arrows only");
        double all = Might.odds(Collections.nCopies(4, clad), lord, best, null), none = Might.odds(Collections.nCopies(4, bare), lord, best, null);
        double mixed = Might.odds(List.of(clad, bare, bare, bare), lord, best, null);
        check(all < mixed && mixed < none, "one in armor is neither all in armor nor none");
        check(near(mixed, Might.odds(List.of(bare, bare, clad, bare), lord, best, null)), "whoever comes first does not matter");
        for (Might.Body more : List.of(hurt, bare, clad, warded, coated)) check(Might.odds(List.of(clad, clad, more), lord, best, null) < Might.odds(List.of(clad, clad), lord, best, null), "one more never makes it worse");

        // How many it takes. The young wear nothing.
        check(Might.need(List.of(bare), bare, knight, iron, null, Exile.EVEN, 1) == 2, "never less than two");
        check(Might.need(List.of(bare), bare, new Might.Foe(2000, 20, 12, 16), best, null, Exile.EVEN, 8) == 8, "up to the limit");
        List<Might.Body> two = List.of(clad, clad);
        int naked = Might.need(two, bare, lord, best, null, Exile.EVEN, 40), armored = Might.need(two, clad, lord, best, null, Exile.EVEN, 40);
        check(naked > armored && armored > 2, "naked young are worth less than their parents: " + naked + " " + armored);
        for (List<Might.Body> grown : List.of(two, List.of(bare, clad, warded), List.of(bare, bare))) for (int most = 2; most <= 40; most++) {
            int n = Might.need(grown, bare, lord, best, null, Exile.EVEN, most);
            List<Might.Body> pack = new ArrayList<>(grown);
            while (pack.size() < n) pack.add(bare);
            check(n == most || Might.odds(pack, lord, best, null) <= Exile.EVEN, "with that many it is a fight: " + n);
        }
    }

    private static void exile() {
        might();
        check(!Exile.due(4, 5, 5, 0) && Exile.due(5, 6, 5, 0), "they come back when enough of them are fit");
        check(!Exile.due(1, 1, 5, Exile.ALONE - 1) && Exile.due(1, 1, 5, Exile.ALONE) && !Exile.due(0, 1, 5, Exile.ALONE), "one alone cannot grow in number and only recovers");
        check(!Exile.due(2, 3, 5, Exile.LONGEST - 1) && Exile.due(2, 3, 5, Exile.LONGEST), "a post is not empty for ever");
        Losses.Post post = new Losses.Post(new UUID(1, 1), new UUID(2, 1), 1.5, 64, -2.25, 90);
        Exile.Row row = new Exile.Row(new UUID(5, 5), 6, 1234567890123L, false, post, Set.of(new UUID(3, 1), new UUID(3, 2)));
        check(Exile.Row.decode(row.encode()).equals(row), "remembered after a restart");
        Exile.Row calm = new Exile.Row(new UUID(5, 5), 6, 1234567890123L, false, post, Set.of());
        check(Exile.Row.decode(calm.encode()).equals(calm), "also when everybody has been forgiven");
        check(row.child().extra() && row.child().band().equals(row.band()) && row.child().need() == 6, "a pup belongs to them, without a post of its own");
        for (String bad : new String[]{"", "nonsense", row.encode().replace("90.0", "NaN"), row.encode().substring(0, 60)}) {
            boolean refused = false;
            try {
                Exile.Row.decode(bad);
            } catch (IllegalArgumentException ex) {
                refused = true;
            }
            check(refused, "damaged: " + bad);
        }
    }

    private static void revenge() {
        Vendetta.Debt debt = new Vendetta.Debt(new UUID(1, 1), new UUID(3, 1), 4, 1234567890123L);
        check(Vendetta.Debt.decode(debt.encode()).equals(debt), "a debt is remembered after a restart");
        for (String bad : new String[]{"", "nonsense", debt.encode() + " 1", debt.encode().replace(" 4 ", " 0 "), debt.encode().replace(" 4 ", " 9999 ")}) {
            boolean refused = false;
            try {
                Vendetta.Debt.decode(bad);
            } catch (IllegalArgumentException ex) {
                refused = true;
            }
            check(refused, "damaged: " + bad);
        }
        check(Vendetta.size(4, 4, true) == 3 && Vendetta.size(8, 8, true) == 3, "at most three set out from hiding, and one stays");
        check(Vendetta.size(2, 2, true) == 2 && Vendetta.size(4, 4, false) == 2 && Vendetta.size(1, 1, false) == 0, "a post keeps at least half of its guards");
        // A villager with five bites left, eight blocks away.
        double need = Vendetta.need(8, 5, 1, 20, false);
        check(Vendetta.need(8, 5, 2, 20, false) < need && Vendetta.need(8, 5, 1, 20, true) > need, "two are faster, and the way there counts once somebody looks");
        check(Vendetta.worth(need, Vendetta.arrival(90, false, false, false, false), false), "nobody arrives from ninety blocks away in time");
        check(!Vendetta.worth(need, Vendetta.arrival(12, false, true, false, false), false), "somebody next to it does");
        check(!Vendetta.worth(1, Vendetta.arrival(40, true, true, false, true), true), "an archer who sees it is there already");
        check(Vendetta.arrival(12, false, false, true, false) > Vendetta.arrival(12, false, false, false, false), "whoever sleeps needs longer");
        check(Vendetta.worth(200, 80, true) && !Vendetta.worth(200, 80, false), "what has begun is finished, unless somebody is close");
        double master = Vendetta.value(false, false, true, 5, false, false), cat = Vendetta.value(true, true, false, 0, false, false);
        check(Vendetta.value(false, false, true, 1, false, false) > cat && cat > Vendetta.value(false, true, false, 0, false, false), "any grown villager, then a pet with a name, then a cow with a name");
        check(Vendetta.value(false, false, true, 5, true, false) > master && Vendetta.value(false, false, true, 1, false, true) < master, "one in a minecart was a lot of work, a child is not");
        check(Vendetta.value(false, false, false, 0, false, false) == 0, "an animal of nobody is left alone");
        check(Exile.passes(0, 0, 80, 5, -80, 5) == 5 && Exile.passes(0, 0, 80, 5, 60, 90) > 70, "a way past the others is told from one that turns off before");
        check(Wild.gatherers(1) == 1 && Wild.gatherers(4) == 2 && Wild.gatherers(5) == 2, "at least half of them stay on guard while the others pick up food");
    }

    public static void main(String[] args) throws Exception {
        revenge();
        exile();
        pens();
        spiral();
        needs();
        survivors();
        losses();
        System.out.println("WILD CHECKS PASSED (" + checks + " assertions).");
    }
}
