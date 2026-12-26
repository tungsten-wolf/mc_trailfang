package dev.trailfang;

import dev.trailfang.HouseRules.Act;
import dev.trailfang.HouseRules.Decision;
import dev.trailfang.HouseRules.Response;
import java.util.Set;
import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;

/** What one word in config.yml changes about visitors, grudges and chases, and what it must not change. */
public final class TemperamentTest {
    private static final int STRANGER = 0, FED = 10, FRIEND = 30, WARY = -15, DANGER = -40;
    private static int checks;

    private static void check(boolean passed, String message) {
        checks++;
        if (!passed) throw new AssertionError(message);
    }

    private static Settings settings(String word) {
        YamlConfiguration c = new YamlConfiguration();
        if (word != null) c.set("personality.temperament", word);
        return new Settings(c);
    }

    private static void words() {
        check(settings(null).temperament == Temperament.NORMAL && !settings(null).wild, "without the setting nothing changes, and nobody goes wild");
        check(settings("lenient").temperament == Temperament.LENIENT && settings("관대").temperament == Temperament.LENIENT, "lenient");
        check(settings(" Exclusive ").temperament == Temperament.EXCLUSIVE && settings("배타").temperament == Temperament.EXCLUSIVE, "exclusive");
        for (String word : new String[]{"lenient", "normal", "exclusive", "보통"}) check(settings(word).problems.isEmpty(), word + " is a known word");
        check(settings("angry").temperament == Temperament.NORMAL && settings("angry").problems.size() == 1, "an unknown word is reported");
    }

    private static Decision with(Temperament t, Act act, int score, boolean repeated) {
        Temperament.now = t;
        try {
            return HouseRules.decide(act, score, repeated);
        } finally {
            Temperament.now = Temperament.NORMAL;
        }
    }

    private static void visitors() {
        for (Act act : Act.values()) for (boolean repeated : new boolean[]{false, true}) {
            Decision usual = with(Temperament.NORMAL, act, STRANGER, repeated);
            Decision lenient = with(Temperament.LENIENT, act, STRANGER, repeated), exclusive = with(Temperament.EXCLUSIVE, act, STRANGER, repeated);
            check(lenient.response().compareTo(usual.response()) <= 0 && lenient.cost() <= usual.cost(), "lenient is never harsher: " + act);
            check(exclusive.response().compareTo(usual.response()) >= 0, "exclusive is never milder: " + act);
            if (act.grave()) check(lenient.equals(usual) && exclusive.equals(usual) && usual.response() == Response.DEFEND, "nobody puts up with " + act);
            // Building in the house of a friend for an hour.
            if (act.routine() && act != Act.LINGER) check(lenient.response() == Response.NOTICE && lenient.cost() == 0, "only a growl for " + act);
            for (Temperament t : Temperament.values())
                if (act.routine()) check(with(t, act, FRIEND, repeated).response() == Response.PASS, "a trusted friend is free to do " + act);
        }
        check(with(Temperament.LENIENT, Act.LINGER, STRANGER, true).response() == Response.PASS, "a guest is ignored");
        check(with(Temperament.LENIENT, Act.BREAK, DANGER, false).response() == Response.DEFEND, "a dangerous visitor is still driven out");
        check(with(Temperament.LENIENT, Act.BREAK, WARY, true).response() == Response.NUDGE, "a troublemaker is nipped");
        check(with(Temperament.LENIENT, Act.TNT, STRANGER, true).response() == Response.DEFEND, "TNT once more is no accident");
        Decision theft = with(Temperament.EXCLUSIVE, Act.OPEN, STRANGER, false);
        check(theft.response() == Response.DEFEND && theft.count() == 4, "the first chest brings everybody");
        check(with(Temperament.EXCLUSIVE, Act.OPEN, FED, false).response() == Response.DEFEND, "also for someone who fed them");
        check(with(Temperament.EXCLUSIVE, Act.LINGER, STRANGER, false).response() == Response.DEFEND, "a stranger has to leave");
        check(with(Temperament.EXCLUSIVE, Act.LINGER, FED, false).response() == Response.WARN, "someone who fed them is only growled at");
        check(Temperament.EXCLUSIVE.delay(Standing.NEWCOMER) - Standing.NEWCOMER.warning() >= 80, "after the growl there is time to leave");
        check(!Temperament.LENIENT.greets(Standing.NEWCOMER) && Temperament.LENIENT.greets(Standing.WARY) && Temperament.EXCLUSIVE.greets(Standing.NEWCOMER), "who is growled at");
    }

    private static long anger(Temperament t) {
        Temperament.now = t;
        try {
            Rules.Grudge g = new Rules.Grudge();
            UUID foe = new UUID(1, 2);
            g.makeHostile(foe, 0);
            long at = 0;
            while (g.foes.contains(foe)) g.decay(at += 100, Set.of());
            check(g.wary.containsKey(foe), "a suspect after that");
            return at;
        } finally {
            Temperament.now = Temperament.NORMAL;
        }
    }

    private static void grudges() {
        check(anger(Temperament.NORMAL) == 6000 && anger(Temperament.LENIENT) == 2000 && anger(Temperament.EXCLUSIVE) == 18000, "how long they stay angry");
        // An angry wolf that is loaded again under a milder setting calms down with it.
        Rules.Grudge angry = new Rules.Grudge(), calm = new Rules.Grudge();
        UUID foe = new UUID(1, 2);
        Temperament.now = Temperament.EXCLUSIVE;
        angry.makeHostile(foe, 0);
        String row = angry.encodeHostile(0, 100);
        Temperament.now = Temperament.LENIENT;
        calm.loadHostile(row, 0, 100);
        check(calm.hostileUntil.get(foe) == 2000, "never longer than the setting allows");
        Temperament.now = Temperament.NORMAL;
    }

    private static void fights() {
        check(Temperament.NORMAL.reach(64) == 64 && Temperament.LENIENT.reach(64) == 32 && Temperament.EXCLUSIVE.reach(64) == 96, "how far they chase");
        check(Temperament.LENIENT.reach(24) == 24 && Temperament.EXCLUSIVE.reach(96) == 96, "within the limits of the setting");
        check(Temperament.NORMAL.firstBlow(true) && !Temperament.LENIENT.firstBlow(true) && Temperament.EXCLUSIVE.firstBlow(true) && !Temperament.EXCLUSIVE.firstBlow(false), "the first blow");
        Temperament.applySettings(settings("exclusive"));
        check(PursuitPolicy.reach == 96 && Temperament.now == Temperament.EXCLUSIVE, "applied with the settings");
        Temperament.applySettings(settings(null));
        check(PursuitPolicy.reach == PursuitPolicy.DEFAULT && Temperament.now == Temperament.NORMAL, "and taken back with them");
    }

    public static void main(String[] args) {
        words();
        visitors();
        grudges();
        fights();
        System.out.println("TEMPERAMENT CHECKS PASSED (" + checks + " assertions).");
    }
}
