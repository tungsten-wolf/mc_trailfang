package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.util.Vector;

/** Standing on the owner's side, and not running after someone who only runs away. */
public final class WardTest {
    private static int checks;

    private static void check(boolean ok, String message) {
        checks++;
        if (!ok) throw new AssertionError("FAILED: " + message);
    }

    private static double[] gaps(double from, double step) {
        double[] gaps = new double[7];
        for (int i = 0; i < gaps.length; i++) gaps[i] = from + step * i;
        return gaps;
    }

    public static void main(String[] args) {
        check(Ward.place(0, 1) == 0, "one wolf stands on the line to the owner");
        for (int n = 1; n <= 4; n++) for (int i = 0; i < n; i++) {
            check(Math.abs(Ward.place(i, n) + Ward.place(n - 1 - i, n)) < 1e-9, "as many on one side as on the other");
            // The push goes the opposite way. Every one of them has to send the attacker off.
            check(Math.cos(Ward.place(i, n)) > 0.4, "every bite pushes away from the owner, " + n + " wolves");
        }

        Location owner = new Location(null, 0, 64, 0);
        Location foe = new Location(null, 4, 64, 0);
        check(Math.abs(Ward.push(new Location(null, 3, 64, 0), foe, owner) - 1) < 1e-9, "a bite from the owner's side sends it straight off");
        check(Math.abs(Ward.push(new Location(null, 5, 64, 0), foe, owner) + 1) < 1e-9, "one from behind sends it at the owner");
        check(Math.abs(Ward.push(new Location(null, 4, 64, 1), foe, owner)) < 1e-9, "one from the side does neither");
        // Yaw 90 looks to the west, at the owner.
        Location coming = new Location(null, 5, 64, 0, 90, 0), leaving = new Location(null, 5, 64, 0, -90, 0);
        Drift still = new Drift(), away = new Drift(), to = new Drift();
        away.x = 0.2;
        to.x = -0.2;
        check(Ward.after(coming, owner, to, 9999), "someone who comes for the owner");
        check(Ward.after(coming, owner, still, 9999), "or stands and looks at the owner");
        check(!Ward.after(coming, owner, away, 9999), "but not someone who backs off");
        check(!Ward.after(leaving, owner, still, 9999), "nor someone who looks elsewhere");
        check(Ward.after(leaving, owner, away, 20), "unless the owner was hit just now");
        check(!Ward.after(leaving, owner, away, 60), "that is forgotten after a while");
        check(!Ward.after(new Location(null, 12, 64, 0, 90, 0), owner, to, 0), "far away the pack fights as usual");
        check(!Ward.after(new Location(null, 5, 70, 0, 90, 0), owner, to, 0), "and on another floor");

        Vector out = new Vector(1, 0, 0);
        for (int turn = 0; turn < 360; turn += 15) {
            double a = Math.toRadians(turn);
            Vector push = CombatRules.deflect(new Vector(0.4 * Math.cos(a), 0.3, 0.4 * Math.sin(a)), out);
            check(push.getX() > 0.1, "a monster is never pushed at the owner, bitten from " + turn);
            check(Math.abs(Math.hypot(push.getX(), push.getZ()) - 0.4) < 1e-9 && push.getY() == 0.3, "and no harder than by the game");
        }

        check(Lure.leaving(gaps(32, 1.5), 7), "someone who walks away from the post");
        check(!Lure.leaving(gaps(32, 1.5), 6), "is watched for three seconds first");
        check(!Lure.leaving(gaps(24, 1.5), 7), "within forty blocks everybody fights");
        check(!Lure.leaving(gaps(40, 0.2), 7), "someone who fights out there is not running");
        check(!Lure.leaving(gaps(50, -1.5), 7), "nor is someone who comes");

        Location runner = new Location(null, 40, 64, 0), near = new Location(null, 28, 64, 0);
        check(Lure.beaten(6, near, runner), "nobody close by lets someone go who runs with his last hearts");
        check(!Lure.beaten(14, near, runner), "someone in good health is left to one of them");
        check(!Lure.beaten(6, new Location(null, 10, 64, 0), runner), "and a guard far behind goes back to its post");

        check(Cage.sign(4, 1) == Cage.Sign.NONE, "the walls of a house that was there before are no cage");
        check(Cage.sign(1, 2) == Cage.Sign.WARN, "two blocks beside a sitting wolf earn a growl");
        check(Cage.sign(3, 3) == Cage.Sign.CAGE, "with three sides closed it gets up");
        System.out.println("WardTest PASSED (" + checks + " checks)");
    }
}
