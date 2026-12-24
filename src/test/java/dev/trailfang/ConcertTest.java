package dev.trailfang;

import java.util.EnumSet;
import java.util.Random;

/** The circle a pack keeps around an opponent, and the order of its attacks. */
public final class ConcertTest {
    private static int checks;

    private static void check(boolean passed, String message) {
        checks++;
        if (!passed) throw new AssertionError(message);
    }

    private static double apart(double a, double b) {
        return Math.abs(Math.IEEEremainder(a - b, Math.PI * 2));
    }

    private static void circle() {
        double[] pair = Concert.places(new double[] {0, 0.4});
        check(Math.abs(apart(pair[0], pair[1]) - Math.PI) < 1e-9, "two wolves stand on opposite sides");
        check(apart(pair[0], 0) < Math.PI / 2 && apart(pair[1], 0.4) < Math.PI / 2, "neither passes the other on the way there");
        double[] even = {-2.5, -2.5 + Math.PI / 2, -2.5 + Math.PI, -2.5 + 3 * Math.PI / 2};
        double[] kept = Concert.places(even);
        for (int i = 0; i < 4; i++) check(apart(even[i], kept[i]) < 1e-9, "a pack that is spread out stays where it is");
        Random random = new Random(5);
        for (int run = 0; run < 200; run++) {
            int n = 2 + random.nextInt(4);
            double[] at = random.doubles(n, -Math.PI, Math.PI).sorted().toArray(), to = Concert.places(at);
            for (int i = 0; i < n; i++) {
                check(Math.abs(apart(to[i], to[(i + 1) % n]) - Math.PI * 2 / n) < 1e-9, "places are evenly apart");
            }
        }
    }

    private static void order() {
        for (int seed = 0; seed < 20; seed++) {
            Concert.Chooser chooser = new Concert.Chooser(new Random(seed));
            var seen = EnumSet.noneOf(Concert.Play.class);
            Concert.Play last = null;
            int row = 0;
            for (int i = 0; i < 300; i++) {
                Concert.Play play = chooser.next();
                row = play == last ? row + 1 : 1;
                last = play;
                seen.add(play);
                check(row <= 2, "no attack comes three times in a row");
                // One attack always works. It still must not become the only one.
                chooser.credit(play, play == Concert.Play.PINCER ? 1 : -1);
            }
            check(seen.size() == 4, "attacks keep changing");
            check(chooser.worth(Concert.Play.PINCER) > chooser.worth(Concert.Play.SURGE), "what works is worth more");
        }
    }

    public static void main(String[] args) {
        circle();
        order();
        System.out.println("ConcertTest PASSED (" + checks + " checks)");
    }
}
