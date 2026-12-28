package dev.trailfang;

import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.util.Vector;

/** When a wolf takes a blow or a chase for an attack on its owner, how it bites back, and when it leaps out of a corner. */
public final class DefenseTest {
    private static final UUID WORLD = new UUID(1, 1);
    private static int checks;

    private static void check(boolean passed, String message) {
        checks++;
        if (!passed) throw new AssertionError(message);
    }

    private static BattleMemory.Blow blow(long at, double damage, boolean armed) {
        return new BattleMemory.Blow(at, at, null, BattleMemory.Kind.DIRECT, damage, false, armed);
    }

    private static void firstBlow() {
        check(new BattleMemory().observe(WORLD, blow(10, 1, true), false, false) == BattleMemory.Reaction.DEFEND, "one blow with a weapon is an attack, however little it hurts");
        check(new BattleMemory().observe(WORLD, blow(10, 1, false), false, false) == BattleMemory.Reaction.WATCH, "a bare hand may have slipped");
        check(new BattleMemory().observe(WORLD, blow(10, 1, true), false, true) == BattleMemory.Reaction.WATCH, "someone who fights beside the owner may have missed");
        BattleMemory twice = new BattleMemory();
        twice.observe(WORLD, blow(10, 3, false), false, false);
        check(twice.observe(WORLD, blow(30, 3, false), false, false) == BattleMemory.Reaction.DEFEND, "a second hard blow is no accident");
        BattleMemory same = new BattleMemory();
        same.observe(WORLD, blow(10, 1, false), false, false);
        check(same.observe(WORLD, blow(11, 1, true), false, false) == BattleMemory.Reaction.DEFEND, "the armed report of one blow counts");
    }

    private static void chase() {
        Location owner = new Location(null, 0, 64, 0);
        check(Campaign.closing(new Location(null, 9, 64, 0), new Location(null, 7, 64, 0), owner, 10), "an enemy that runs at the owner is a chaser");
        check(!Campaign.closing(new Location(null, 9, 64, 0), new Location(null, 9, 64, 2), owner, 10), "one that fights sideways is not");
        check(!Campaign.closing(new Location(null, 9, 64, 0), new Location(null, 8.5, 64, 0), owner, 10), "one that strolls is not");
        check(!Campaign.closing(new Location(null, 9, 64, 0), new Location(null, 7, 64, 0), owner, 0), "two samples in one tick say nothing");
    }

    private static void corner() {
        check(Breakout.cornered(2, 40, 5), "two blows without an answer");
        check(!Breakout.cornered(1, 40, 5), "one is not enough");
        check(!Breakout.cornered(3, -4, 5), "a wolf that bit since then can fight");
        check(!Breakout.cornered(3, 40, 27), "an old blow is over");
        check(Breakout.near(2, 0, 2) && !Breakout.near(1, 0, 1) && !Breakout.near(3, 0, 3), "the distances of the vanilla leap");
        check(!Breakout.near(2, 2, 2), "nobody on a roof is bitten from a hop");
    }

    private static void push() {
        Vector before = new Vector(.4, .36, 0);
        Vector none = CombatRules.lean(before, new Vector(1, 0, 0));
        check(none.distance(before) < 1e-9, "a push that already goes outwards stays");
        Vector small = CombatRules.lean(before, new Vector(Math.cos(.3), 0, Math.sin(.3)));
        check(Math.abs(Math.atan2(small.getZ(), small.getX()) - .3) < 1e-9, "a small turn is made in full");
        for (Vector away : new Vector[] {new Vector(0, 0, 1), new Vector(0, 0, -1), new Vector(-1, 0, .01)}) {
            Vector v = CombatRules.lean(before, away);
            double turn = Math.toDegrees(Math.abs(Math.atan2(v.getZ(), v.getX())));
            check(turn > 39.9 && turn < 40.1, "never more than 40 degrees");
            check(Math.abs(Math.hypot(v.getX(), v.getZ()) - .4) < 1e-9 && v.getY() == .36, "the strength of the game");
            check(v.dot(away) > before.dot(away), "and towards the outside");
        }
        Vector still = new Vector(0, .1, 0);
        check(CombatRules.lean(still, new Vector(1, 0, 0)).equals(still), "nothing to turn");
    }

    private static void meleeEntry() {
        double reach = Tactics.meleeReach(.6, .6);
        var coast = MeleeEntry.Step.COAST;
        var walk = MeleeEntry.Step.WALK;
        var normal = MeleeEntry.Step.NORMAL;
        check(MeleeEntry.decide(3, reach, 0, -.3, 13, true, false) == coast,
            "a target knocked into the air will not keep flying away for the full cooldown");
        check(MeleeEntry.decide(3, reach, 0, .04, 29, true, false) == coast,
            "configured longer cooldown also leaves a gap against a pursuer");
        check(MeleeEntry.decide(3, reach, 0, .04, 13, false, true) == walk,
            "close the distance when the owner is in danger");
        check(MeleeEntry.decide(2.15, reach, .16, 0, 0, true, false) == coast,
            "allow the last step of a full run to bring the wolf to the target");
        check(MeleeEntry.decide(2.15, reach, 0, 0, 0, true, false) == walk,
            "resume on measured distance if friction stopped us short");
        check(MeleeEntry.decide(2.35, reach, .15, .06, 0, false, true) == walk,
            "do not brake early while someone is about to be hit");
        check(MeleeEntry.decide(3.95, reach, .14, 0, 0, false, false) == normal,
            "a distant stationary target still permits the usual leap roll");
        check(MeleeEntry.decide(3.95, reach, .14, .08, 0, false, false) == walk,
            "do not overshoot a closing enemy");
        check(MeleeEntry.decide(3.2, reach, .12, -.10, 1, true, false) == normal,
            "a retreating target leaves landing room");
        for (int i=1; i<=210; i++) {
            double gap = reach + i*.01;
            check(MeleeEntry.decide(gap, reach, 0, 0, 0, true, false) != coast,
                "a stationary pair cannot hold indefinitely once a bite is ready");
        }
    }

    public static void main(String[] args) {
        meleeEntry();
        firstBlow();
        chase();
        corner();
        push();
        System.out.println("[PASS] " + checks + " checks of the owner's defense");
    }
}
