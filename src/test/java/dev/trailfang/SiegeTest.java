package dev.trailfang;

/** When a pack stops trading blows, and how much it risks after that. */
public final class SiegeTest {
    private static int checks;

    private static void check(boolean passed, String message) {
        checks++;
        if (!passed) throw new AssertionError(message);
    }

    private static void exchange() {
        var toll = new Siege.Toll();
        check(!toll.losing(160, 20, 0), "nothing has happened yet");
        toll.hurt(7, 0);
        check(!toll.losing(153, 20, 1), "one blow is bad luck");
        toll.hurt(7, 20);
        check(toll.losing(146, 20, 21), "two blows without a bite cost the pack more than the opponent");
        toll.bite(1.5, 40);
        check(toll.losing(146, 18.5, 41), "one bite does not turn it");
        for (int i = 0; i < 6; i++) toll.bite(1.5, 60 + i * 20);
        check(!toll.losing(146, 9.5, 181), "an opponent bitten that often dies first");

        var even = new Siege.Toll();
        even.hurt(14, 0);
        even.bite(5, 0);
        check(!even.losing(146, 15, 1), "a pack that is ahead goes on as before");
        check(even.losing(20, 15, 2), "the same blows are too much for a pack that is nearly dead");
    }

    private static void memory() {
        var toll = new Siege.Toll();
        toll.hurt(14, 0);
        check(toll.losing(146, 20, 1), "beaten");
        check(toll.losing(146, 20, 600), "half a minute later the pack still knows");
        check(!toll.losing(146, 20, 4000), "after some minutes it tries again");
    }

    private static void risk() {
        var toll = new Siege.Toll();
        double fresh = toll.lead(160, 20);
        check(fresh == 1, "without a wound the pack can afford something");
        double last = fresh;
        for (int i = 1; i <= 4; i++) {
            toll.hurt(7, i);
            double now = toll.lead(160 - 7 * i, 20);
            check(now <= last, "every unanswered blow makes it more careful");
            last = now;
        }
        check(last == 0, "after four of them it takes no risk");
        for (int i = 0; i < 10; i++) toll.bite(1.5, 10);
        check(toll.lead(132, 5) > 0, "bites pay for new risks");
    }

    private static void league() {
        // Four wolves with 160 health. Iron takes about 11 bites and gives 23 blows, diamond 21 and 20.
        check(!Siege.hopeless(false, 11, 23), "iron armor is a fight");
        check(!Siege.hopeless(false, 21, 20), "so is plain diamond");
        check(Siege.hopeless(false, 59, 14), "netherite with Protection IV and Sharpness V is not");
        check(!Siege.hopeless(false, 12, 14), "unless there is little left of whoever wears it");
        check(Siege.hopeless(false, 21, 5), "a pack that has nearly bled out does not finish diamond either");
        check(Siege.hopeless(true, 36, 20) && !Siege.hopeless(false, 36, 20), "it does not change its mind back and forth");
    }

    public static void main(String[] args) {
        exchange();
        memory();
        risk();
        league();
        System.out.println("SiegeTest PASSED (" + checks + " checks)");
    }
}
