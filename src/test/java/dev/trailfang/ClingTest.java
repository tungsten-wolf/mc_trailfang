package dev.trailfang;

import java.util.Random;
import org.bukkit.Location;

/** Holding on to an opponent, slipping past one that runs at a wolf, and seeing that a packmate is beaten. */
public final class ClingTest {
    private static final double SPEED = 0.25;
    private static int checks;

    private static void check(boolean passed, String message) {
        checks++;
        if (!passed) throw new AssertionError(message);
    }

    private static double off(double a, double b) {
        return Math.abs(Math.IEEEremainder(a - b, Math.PI * 2));
    }

    private static void places() {
        check(Cling.place(0, 1) == 0, "one wolf goes right behind the opponent");
        for (int n = 2; n <= 8; n++) {
            double sum = 0;
            for (int i = 0; i < n; i++) {
                double place = Cling.place(i, n);
                sum += place;
                check(Math.abs(place) <= 1.9 + 1e-9, "nobody stands in front of its face");
                check(i == 0 || place > Cling.place(i - 1, n), "they keep the order they are in");
            }
            check(Math.abs(sum) < 1e-9, "both sides get the same number");
        }
        check(Cling.patience(0) < Cling.patience(1) && Cling.patience(1) < Cling.patience(3), "company makes a wolf stay longer");
    }

    /** Wherever a wolf starts, it gets round to the back and never walks through the opponent. */
    private static void wayRound() {
        Random random = new Random(3);
        for (int run = 0; run < 500; run++) {
            double start = random.nextDouble(-Math.PI, Math.PI), r = random.nextDouble(0.8, 2.4), yaw = random.nextDouble(-Math.PI, Math.PI);
            double x = r * Math.cos(start), z = r * Math.sin(start), fx = Math.cos(yaw), fz = Math.sin(yaw);
            int side = Cling.round(x, z, fx, fz) < 0 ? 1 : -1, ticks = 0;
            for (; ticks < 40 && (off(Cling.round(x, z, fx, fz), 0) > 0.35 || Math.hypot(x, z) > 1.0); ticks++) {
                double[] to = Cling.step(x, z, fx, fz, 0, side, 0.6);
                double dx = to[0] - x, dz = to[1] - z, d = Math.hypot(dx, dz), part = d < SPEED ? 1 : SPEED / d;
                check(!CloseRange.crosses(x, z, dx * part, dz * part, 0.44), "round the opponent and not through it");
                x += dx * part;
                z += dz * part;
            }
            check(ticks < 24, "gets behind in time: " + ticks);
        }
    }

    private static void turningBack() {
        double beside = Math.PI - 0.8;
        check(Cling.cuts(beside, -0.3, 2) == Cling.cuts(-beside, 0.3, 2), "the same on both sides");
        check(Cling.cuts(beside, -0.3, 2) != Cling.cuts(beside, 0.3, 2), "only when the face comes towards the wolf");
        check(!Cling.cuts(beside, 0.05, 2) && !Cling.cuts(beside, -0.05, 2), "a slow turn can be outrun");
        check(!Cling.cuts(0.3, 0.3, 2) && !Cling.cuts(0.3, -0.3, 2), "nothing to cut right behind it");
        check(!Cling.cuts(beside, -0.3, 12) && !Cling.cuts(beside, 0.3, 12), "there is time to go on round while the weapon is not ready");
    }

    private static Location at(double x, double z) {
        return new Location(null, x, 0, z, 0, 0);
    }

    /** The opponent looks to positive z. */
    private static void holding() {
        Location center = at(0, 0), behind = at(0, -1.2), front = at(0, 1.5);
        Pack.History h = new Pack.History();
        Cling cling = new Cling();
        cling.observe(h, at(0, 4), center, true, 0, 5, 100, 100);
        check(!cling.on(100), "no hold from four blocks away");
        h.ownBite = 101;
        cling.observe(h, front, center, true, 0, 12, 119, 101);
        check(cling.on(101), "a bite is a hold");
        cling.observe(h, front, center, false, 0, 12, 119, 102);
        check(!cling.on(102), "not without solid ground or a target");
        for (int t = 103; t < 200; t++) cling.observe(h, behind, center, true, 0, 5, 119, t);
        check(cling.on(199), "stays on as long as it is behind");
        check(!cling.on(203), "an old look is worth nothing");
        for (int t = 200; t < 240; t++) cling.observe(h, at(0, -3), center, true, 0, 0, 119, t);
        check(!cling.on(239), "a wolf that no longer gets there has lost it");

        cling.reset();
        h = new Pack.History();
        for (int t = 300; t < 306; t++) cling.observe(h, behind, center, true, 0, 3, 312, t);
        check(cling.on(305), "behind the opponent without a bite");
        for (int t = 306; t < 312; t++) cling.observe(h, front, center, true, 0, 1, 320, t);
        check(!cling.on(311), "seen, and the weapon comes first: time to go");

        for (int others = 0; others <= 3; others++) {
            cling.reset();
            h = new Pack.History();
            int hits = 0;
            for (int t = 400; t < 460; t++) {
                if (t % 13 == 0) h.direct = t;
                cling.observe(h, behind, center, true, others, 5, 0, t);
                if (t % 13 == 0) hits++;
                check(cling.on(t) == hits < Cling.patience(others), "lets go after " + Cling.patience(others) + " hits without a bite");
            }
        }
    }

    private static void running() {
        check(Juke.dashes(5, 0, 0.28, 0, 0, 3.3), "a sprint straight at the wolf");
        check(!Juke.dashes(5, 0, 0.2, 0, 0, 3.3), "walking is no dash");
        check(!Juke.dashes(5, 0, -0.28, 0, 0, 3.3), "away from the wolf");
        check(!Juke.dashes(0, 5, 0.28, 0, 0, 3.3), "past the wolf");
        check(!Juke.dashes(4, 0, 0.28, 0, 12, 3.3), "a weapon that is not ready in time");
        check(Juke.dashes(7, 0, 0.28, 0, 12, 3.3), "it is ready when the opponent gets there");

        Drift drift = new Drift();
        Location q = at(0, 0);
        drift.follow(q, 1);
        check(!drift.known, "nothing to compare with yet");
        for (int i = 1; i <= 3; i++) {
            q = at(i * 0.28, 0);
            q.setYaw(i * 10);
            drift.follow(q, 1);
        }
        check(drift.known && drift.vx > 0.25 && drift.vx > drift.x, "a sudden start is noticed at once");
        check(Math.abs(drift.vz) < 1e-9 && drift.turn > Math.toRadians(9), "so is a turn");
        drift.follow(at(50, 0), 30);
        check(!drift.known && drift.vx == 0, "old places do not count");
    }

    private static void beaten() {
        Pack.History h = new Pack.History();
        check(!Relief.beaten(h, 100), "nobody was hit");
        h.chain = 2;
        h.direct = 100;
        check(Relief.beaten(h, 120) && !Relief.beaten(h, 200), "for a while after the last hit");
        h.ownBite = 110;
        check(!Relief.beaten(h, 120), "a wolf that bites back needs no help");
        h.ownBite = 50;
        h.chain = 1;
        check(!Relief.beaten(h, 120), "one hit is only a hit");
    }

    public static void main(String[] args) {
        places();
        wayRound();
        turningBack();
        holding();
        running();
        beaten();
        System.out.println("ClingTest PASSED (" + checks + " checks)");
    }
}
