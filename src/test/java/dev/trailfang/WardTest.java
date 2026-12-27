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

    private static void escortTransitions() {
        Location home = new Location(null, 0, 64, 0);
        Location far = new Location(null, 0, 64, 6, 180, 0);
        Location close = far.clone().subtract(0, 0, 1);
        check(Ward.lookAhead(1, 0) && Ward.lookAhead(0, 5), "no partner to watch the owner's next step");
        check(!Ward.lookAhead(2, 0) && !Ward.lookAhead(3, 5) && Ward.lookAhead(3, 6),
                "companions keep a ready wolf facing the current contact");
        WardTurn waiting = new WardTurn();
        Location edge = far.clone().add(0, 0, 2);
        check(waiting.observe(home, edge, true, true, false, 3), "prepare while the attacker waits out the shield");
        check(!waiting.observe(home, edge.clone().add(0, 0, .01), true, true, false, 4),
                "the raised shield cannot extend the eight-block screen");
        check(waiting.observe(home, edge, false, true, false, 5), "actual shield release on the edge");
        for (int i = 6; i < 65; i++)
            check(waiting.observe(home, edge, false, true, false, i), "temporary screen after a block");
        check(!waiting.observe(home, edge, false, true, false, 65), "no extra tick at the end of a block");
        Location back = edge.clone();
        back.setYaw(0);
        check(!waiting.observe(home, back, true, true, false, 66), "ignore a distant player looking away");
        check(!waiting.observe(home, edge, true, false, true, 67), "rush alone cannot infer a stationary charge");

        WardTurn a = new WardTurn();
        check(!a.observe(home, far, false, true, true, 10), "no direction on first sight");
        check(!a.observe(home.clone().add(0, 0, .22), far, false, true, true, 11),
                "the owner alone closed the gap");
        a.observe(home, far, true, true, false, 12);
        check(a.observe(home, far, false, true, false, 14), "actual end of block");
        check(a.observe(home, far, false, true, false, 14), "share one reading within a tick");
        check(!a.observe(home, far, false, false, false, 15), "off on reload");
        check(!a.observe(home, far, false, true, false, 16), "no stale release after reload");
        a.observe(home, far, true, true, false, 17);
        check(!a.observe(home, far, false, true, false, 26), "no release after lost sight");
        a.observe(home, far, true, true, false, 27);
        check(!a.observe(home.clone().add(0, 0, 3), far, false, true, false, 28),
                "owner jumped across the fight");
        a.observe(home, far, true, true, false, 29);
        check(!a.observe(home, close.clone().subtract(0, 0, 2), false, true, false, 30),
                "do not predict after a discontinuity in enemy motion");
        a.observe(home, far, true, true, false, 32);
        for (int t = 33; t <= 155; t++) a.observe(home, far, false, true, false, t);
        check(!a.observe(home, far, false, true, false, 156), "shield transition expires");

        a.observe(home, close, true, true, false, 180);
        check(a.observe(home, close, false, true, false, 180), "lowering between two observers is visible immediately");
        check(a.vx == 0 && a.vz == 0, "no invented same-tick stride");
        check(!a.observe(home.clone().add(4, 0, 0), close, false, true, false, 180),
                "sudden movement between observers clears the turn");

        WardTurn turn = new WardTurn();
        Location away = far.clone();
        away.setYaw(0);
        turn.observe(home, far, true, true, true, 100);
        check(!turn.observe(home, away, false, true, true, 101), "do not chase a distant back after release");
        Location closer = far.clone().subtract(0, 0, .2);
        check(turn.observe(home, closer, false, true, true, 102), "notice a new charge");
        closer = closer.clone();
        closer.setYaw(0);
        for (int t = 103; t <= 110; t++)
            check(turn.observe(home, closer, false, true, true, t), "a brief glance away during a charge");
        check(!turn.observe(home, closer, false, true, true, 111), "let a turned opponent go");
        WardTurn b = new WardTurn();
        b.observe(home, close, false, true, true, 20);
        Location step = close.clone().subtract(0, 0, .24);
        check(b.observe(home, step, false, true, true, 21), "charge at the owner");
        check(b.observe(home, close, false, true, true, 22), "brief backstep");
        check(b.observe(home, step, false, true, true, 23), "second entry");
        for (int t = 24; t < 90; t++) b.observe(home, step, false, true, true, t);
        check(!b.observe(home, step, false, true, true, 90), "no permanent pressure from one attack");
        Location lateral = step.clone().add(.23, 0, 0);
        check(!b.observe(home, lateral, false, true, true, 91), "strafe across the owner's view");
        Location other = lateral.clone().subtract(0, 0, .24);
        other.setYaw(0);
        check(!b.observe(home, other, false, true, true, 92), "foe facing away");
        check(!b.observe(home, step, false, true, true, 8), "tick counter reset");
        check(!a.observe(home, far, false, true, true, 157), "a second pack has its own memory");
        check(WardTurn.distance(0, true) < WardTurn.distance(17, true) && WardTurn.distance(0, true) < 1.9,
                "step back in as the bite comes ready");
        check(WardTurn.distance(18, true) > WardTurn.distance(18, false)
                && WardTurn.distance(5, true) == WardTurn.distance(5, false),
                "give a ready companion room, close up when the owner is within reach");
        check(WardTurn.distance(60, true) <= 3.5 && WardTurn.lead(20) == 3 && WardTurn.lead(1) == 0,
                "bounded placement and no lead at contact");
    }

    private static void movingOwner() {
        OwnerLead lead = new OwnerLead();
        Location start = new Location(null, 0, 64, 0);
        check(!lead.observe(start, 1), "no path on the first sighting");
        check(!lead.observe(start.clone().add(.2, 0, 0), 2), "one stride might be a shove");
        Location here = start.clone().add(.6, 0, 0);
        check(lead.observe(here, 4), "observations one and two ticks apart agree");
        Location next = lead.forecast(here);
        check(next.getX() > .6 && next.getX() <= 2.1 && next.getZ() == 0, "lead along the owner's walk");
        check(here.getX() == .6, "never move the owner's recorded position");
        check(!lead.observe(new Location(null, .6, 64, .2), 5), "turn drops the old prediction");
        check(lead.observe(new Location(null, .6, 64, .4), 6), "two steps in the new direction");
        check(!lead.observe(new Location(null, .6, 64, .2), 7), "never extrapolate through a reversal");
        check(!lead.observe(new Location(null, .6, 64, .2), 8), "stop immediately");
        check(!lead.observe(new Location(null, 4, 64, .2), 9), "teleport or large knockback");
        check(!lead.observe(new Location(null, 4.3, 64, .2), 10), "a teleport cannot seed a direction");
        Location sprint = new Location(null, 4.6, 64, .2);
        check(lead.observe(sprint, 11) && lead.forecast(sprint).getX() <= 6.1, "cap the sprint lead");
        check(!lead.observe(new Location(null, 4.64, 64, .2), 12), "eating slows the owner down immediately");
        check(lead.observe(new Location(null, 4.68, 64, .2), 13), "slow walking works too");
        check(!lead.observe(new Location(null, 4.72, 64.4, .2), 14), "do not predict airborne steps");
        check(!lead.observe(new Location(null, 4.84, 64.4, .2), 17), "a stale sighting is lost");
        Location attacker = new Location(null, 4, 64, 0);
        check(Ward.intercept(attacker, start, next, false, 0) == 0, "do not delay a ready bite");
        check(Ward.intercept(attacker, start, null, true, 10) == 0, "no path means classic Ward");
        check(Ward.intercept(attacker, start, new Location(null, 6, 64, 0), false, 10) == 0,
                "never turn the line through the attacker");
        double far = Ward.intercept(attacker, start, start, false, 18);
        double near = Ward.intercept(attacker, start, start, false, 2);
        check(near > 0 && near < far && far <= 3.5, "come back in as the next bite draws near");
        check(Ward.intercept(attacker, start, next, true, 0) <= attacker.getX() - next.getX(),
                "even after a shove, never aim beyond the owner");
    }

    private static Location loop(double angle, double radius) {
        return new Location(null, 2 + radius * Math.sin(angle), 64, -1 - radius * Math.cos(angle));
    }

    private static void turns() {
        for (double w : new double[]{.065, -.065, .12, -.12}) {
            double r = .21 / Math.abs(w);
            for (int[] ticks : new int[][]{{1,2,3,4,5,6}, {1,3,5,7,9,11}, {1,3,4,6,7,9}}) {
                OwnerLead lead = new OwnerLead();
                for (int i=0; i<ticks.length; i++) {
                    boolean ok = lead.observe(loop(w*ticks[i], r), ticks[i]);
                    check(ok == (i >= 2), "two strides before leading");
                    check(lead.turning() == (i >= 3), "two angular observations before bending");
                }
                int now = ticks[ticks.length-1];
                Location here = loop(w*now, r), truth = loop(w*(now+6), r);
                Location forecast = lead.forecast(here);
                check(OwnerIntent.horizontalSquared(forecast, truth) < 1e-12, "recover the arc and horizon");
                check(OwnerIntent.horizontalSquared(lead.forecast(here, OwnerLead.Trajectory.LINEAR), truth) > .01,
                        "linear baseline uses the last chord");
                check(lead.forecast(here, OwnerLead.Trajectory.CURRENT) == here, "current baseline");
                check(!lead.observe(here, now+1) && !lead.turning(), "pause drops angular history");
            }
        }
        OwnerLead sprint = new OwnerLead();
        for (int i=0; i<9; i++) sprint.observe(loop(.1*i, 3), i);
        Location start = loop(.8, 3), capped = sprint.forecast(start);
        check(OwnerIntent.horizontalSquared(start, capped) < 2.25 &&
                OwnerIntent.horizontalSquared(capped, loop(1.3, 3)) < 1e-12, "cap the arc length, not the chord");
        check(!sprint.observe(loop(1.3, 3), 10) && !sprint.turning(), "a large displacement cancels the bend");
        OwnerLead zig = new OwnerLead();
        Location p = new Location(null,0,64,0);
        zig.observe(p, 0);
        for (int i=1; i<20; i++) {
            p = p.clone().add(.2, 0, (i & 1)==0 ? .008 : -.008);
            zig.observe(p, i);
            check(!zig.turning(), "alternating sidesteps must not seed a circle");
        }
    }

    private static void intent() {
        Campaign.Approach a = new Campaign.Approach();
        check(!a.press(true,true,false,false,1,.8,.75), "one step is a possible feint");
        check(a.press(true,true,false,false,1,.8,.75), "confirmed closing");
        check(!a.press(true,true,false,false,1,.8,.39), "sideways, still looking");
        check(!a.press(true,true,false,false,1,.8,.75), "first step after the turn");
        check(!a.press(true,true,true,false,1,.8,.75), "food or shield takes precedence");
        check(!a.press(true,true,false,true,1,.8,.75), "a recent blow may move the owner");
        check(!a.press(false,true,false,false,1,.8,.75), "stale sighting, fall or new opponent");
        check(!a.press(true,false,false,false,1,.8,.75), "no sight through walls");
        check(!a.press(true,true,false,false,.4,.8,.75), "not looking at this enemy");
    }

    private static void relay() {
        // No new target, no wider reach. Never lengthen a short or rejected intercept.
        for (double distance : new double[]{0, .95, 1.4, 1.6, 2.2, 3, 3.5}) {
            for (long remaining : new long[]{-10, 0, 1, 5, 6, 18}) {
                check(Ward.meet(distance, remaining, Ward.Support.NONE) == distance,
                        "solo, stale census or cooperation disabled");
                for (Ward.Support help : new Ward.Support[]{Ward.Support.NEARBY, Ward.Support.COVERED}) {
                    double actual = Ward.meet(distance, remaining, help);
                    check(actual <= distance && actual >= 0, "never move a meeting point away from the attacker");
                    check(actual == (help == Ward.Support.NEARBY && remaining <= 5 ? Math.min(distance, 1.6) : distance),
                            "only step in near the next bite and with the front still open");
                }
            }
        }
        Location home = new Location(null, 0, 64, 0), at = new Location(null, 5, 64, 0);
        Location otherSide = new Location(null, 6, 64, 0);
        check(Ward.meet(Ward.intercept(at, home, otherSide, true, 3), 3, Ward.Support.NEARBY) == 0,
                "a teammate must never allow a prediction through the opponent");
        check(Ward.meet(Ward.intercept(at, home, home, false, 0), 0, Ward.Support.COVERED) == 0,
                "first bite remains at the actual position");
    }

    public static void main(String[] args) {
        relay();
        turns();
        intent();
        movingOwner();
        escortTransitions();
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
