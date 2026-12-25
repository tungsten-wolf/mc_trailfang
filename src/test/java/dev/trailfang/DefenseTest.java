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

    public static void main(String[] args) {
        firstBlow();
        chase();
        corner();
        push();
        System.out.println("[PASS] " + checks + " checks of the owner's defense");
    }
}
