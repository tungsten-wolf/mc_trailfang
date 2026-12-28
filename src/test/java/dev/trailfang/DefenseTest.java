package dev.trailfang;

import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Material;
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

    private static void escape() {
        check(MeleeSafety.margin(1.31, -1.39, .6, .6) < 0 && Math.hypot(1.31, 1.39) > 1.9,
            "the corner of the attack box can reach beyond the wolf's bite");
        check(MeleeSafety.margin(-1.6, 1, .6, .6) > 0 && MeleeSafety.margin(-1.6, 1, 1.4, .6) < 0,
            "clear one axis, taking the actual body widths into account");
        check(!MeleeSafety.closingIn(1.3, .35, 5) && MeleeSafety.closingIn(.65, .35, 11),
            "leave a clean counter alone, try a side exit when the pursuer will arrive first");
        var at = new Location(null, 0, 0, 0);
        var flight = new MeleeSafety.Flight(1.35, 1.35, -.5, -.5, .6, .6, true, true, false);
        check(flight.tightTurn(36, 6.24) && !flight.tightTurn(36, 6.25) && !flight.tightTurn(36.01, 4)
                && !new MeleeSafety.Flight(1, 1, 0, 0, .6, .6, true, false, false).tightTurn(25, 4)
                && !new MeleeSafety.Flight(1, 1, 0, 0, .6, .6, false, true, true).tightTurn(25, 4),
              "only a critical close pursuit near the owner may open up the first ordinary turn");
        double straight = flight.score(at, new Location(null, 7, 0, 0), null);
        check(straight > flight.score(at, new Location(null, 5, 0, 5), null),
            "an axis exit clears the next swing earlier than a long diagonal");
        check(straight > flight.score(at, new Location(null, 7, 0, 0), new Location(null, 3, 0, 0)),
            "avoid running through the owner if another exit is available");
        check(MeleeSafety.safeFlank(10, 0, 4, -3) && MeleeSafety.safeFlank(0, -9, 2, -4),
            "room on the same side of the player");
        check(!MeleeSafety.safeFlank(8, 0, -4, 0) && !MeleeSafety.safeFlank(8, 0, 4, 0)
                && !MeleeSafety.safeFlank(10, 0, 1, 2) && !MeleeSafety.safeFlank(15, 0, 4, 0),
            "no lure through the player, close landing or lost pursuer");

        check(SpearSpace.relative(.2, -.30) == 10 && SpearSpace.relative(.2, .2) == 0
                && SpearSpace.relative(.2, .4) == 0, "head on, matching pace and separating");
        check(SpearSpace.extent(.6, .85, 0, 0, 0, 1) == .3 && SpearSpace.extent(.6, .85, .125, .6, 0, .8) > .5,
            "keep the corners in the spear projection");
        check(SpearSpace.room(1, .69, .3, .425, true) > 0 && SpearSpace.room(1, .71, .3, .425, true) < 0
                && SpearSpace.room(1, .69, .3, .425, false) < 0,
            "entirely inside, ray starting in the body, or a possible glancing contact");
        check(SpearSpace.retreat(2.8, 8) < SpearSpace.retreat(2.8, 4) && SpearSpace.retreat(.7, 8) == 0,
            "match more of a fast charge, avoid opening a gap under the weapon");
        check(SpearSpace.twoHits(14, .2, .2, 5, .7f) && !SpearSpace.twoHits(15, .2, .2, 5, .7f)
                && SpearSpace.twoHits(15, .2, -.3, 5, .7f) && !SpearSpace.twoHits(7, -.2, -.3, 5, .7f),
              "account for stopping, closing head-on, and a spear moving away");
        var turn = new SpearSpace.Window(-.2, 2.4, 2.5, .4, 1.1, 7, 3, 0, 4, 0, 1);
        check(!turn.dangerous() && turn.turning(3.55) && !turn.turning(3.8),
              "a fast charge just off the shoulder may turn in the next three ticks");
        check(SpearSpace.clearance(3, 0, 6, 0) == 0 && SpearSpace.clearance(3, 0, 0, 6) == 3,
            "the owner may be hit while the wolf is the target");
        var spear = new MeleeSafety.Flight(2, 0, -.2, 0, .6, .6, false, false, true);
        check(spear.inwardCost(at, new Location(null, 3, 0, 0), 4) == 0
                && spear.inwardCost(at, new Location(null, -1, 0, 5), 4)
                   > spear.inwardCost(at, new Location(null, 0, 0, 5), 4),
              "avoid walking into a spear on the first step of a long escape");
        var bystander = new Location(null, 3, 0, 0);
        check(spear.score(at, new Location(null, 0, 0, 7), bystander)
                > spear.score(at, new Location(null, 7, 0, 0), bystander), "keep both lines clear");

        var memory = new MeleeSafety();
        var a = new UUID(0, 66);
        var b = new UUID(0, 99);
        memory.landed(a, 10);
        memory.landed(a, 28);
        check(!memory.recentSwitch(33, 13), "a single opponent is not a switch");
        memory.landed(b, 46);
        check(memory.recentSwitch(51, 13) && !memory.recentSwitch(62, 2)
                && !memory.recentSwitch(80, 12), "move only while recovering, never delay a ready bite");
        memory.landed(b, 64);
        check(memory.recentSwitch(77, 5), "a repeat bite on the new opponent retains the older attacker briefly");
        memory.clear();
        check(!memory.recentSwitch(77, 5), "no cross-teleport or sitting memory");

        var clock = new RecallClock();
        for (int t=0; t<60; t++) {
            var cause = t < 16 ? RecallClock.Cause.EVADING : RecallClock.Cause.ESCAPE;
            check(!clock.due(t, cause, 90), "ordinary rescue still waits for 60 continuous ticks");
            check(clock.earlyEscape(t, t) == (t >= 16 && (t - 16) % 5 == 0), "separate early check and retry");
        }
        check(clock.due(60, RecallClock.Cause.ESCAPE, 0), "failed early search cannot postpone regular rescue");
        clock.landed(60);
        for (int t=61; t<=160; t++) {
            var cause = t < 145 ? RecallClock.Cause.EVADING : RecallClock.Cause.ESCAPE;
            clock.due(t, cause, 0);
            check(!clock.earlyEscape(t, t - 145), "respect recall cooldown and the actual new pursuit");
        }
        clock.clear();
        for (int t=170; t<200; t++) {
            clock.due(t, RecallClock.Cause.FIRE, 0);
            check(!clock.earlyEscape(t, 50), "unrelated danger never gets an early melee rescue");
        }
    }

    private static void piglin() {
        var front = PiglinGuard.Line.of(3, 0, 4, 0);
        var rear = PiglinGuard.Line.of(0, -3, 0, 2);
        var wing = PiglinGuard.Line.of(4, -3, 3, 4);
        check(PiglinGuard.awayFromOwner(front, 1, 2, 1) == -1
                && PiglinGuard.awayFromOwner(front, -1, 2, -1) == 1
                && PiglinGuard.awayFromOwner(PiglinGuard.Line.of(0,3,0,1), 1, -1, 2) == -1,
            "turn away if the piglin chasing us could spear the owner on the next bend");
        check(PiglinGuard.awayFromOwner(front, -1, 2, 1) == -1
                && PiglinGuard.awayFromOwner(front, 1, -1, 1) == 1
                && PiglinGuard.awayFromOwner(front, 1, 2, 3.5) == 1
                && PiglinGuard.awayFromOwner(front, 1, 5, 2) == 1,
            "keep an already safe shoulder when the owner is behind or clear");
        check(front.front() == 3 && !front.flank() && rear.front() == -3 && !rear.flank(),
              "approaching and backing into a wolf are different");
        check(wing.flank() && wing.side() == -5 && Math.abs(wing.front()) < 1e-9,
              "turn either shoulder into an attack, independent of world axes");
        check(front.approach(new Vector(.2, -.9, 0)) > .19
            && front.approach(new Vector(-.2, -.9, 0)) < -.19,
            "a horizontal retreat permits pursuit, downward speed is handled separately");
        var overlap = PiglinGuard.Line.of(0, 0, 0, 0);
        check(Double.isFinite(overlap.front()) && overlap.approach(new Vector()) == 0,
              "a change of target at zero distance does not create a direction");
        var raised = new SpearSpace.Window(-1, 2.5, 2, .3, .1, 9, 1, 10, 6, 0, 1);
        double press = PiglinGuard.approachWeight(true, raised, 2, 16);
        check(press > .5 && press < .9 && PiglinGuard.approachWeight(false, raised, 2, 16) < 0,
              "close through a shoulder when the piglin retreats, leave a live tip room");
        check(PiglinGuard.approachWeight(false, raised, .7, 1) == 0
            && PiglinGuard.approachWeight(false, raised, 3.6, 144) > 0
            && PiglinGuard.approachWeight(false, null, 2.5, 0) < .8,
            "stay inside, bend back when far, and never walk straight in before the windup");
        check(!PiglinGuard.breakOff(3.25, 8) && PiglinGuard.breakOff(3.25, .8)
            && !PiglinGuard.breakOff(1.8, .8) && PiglinGuard.breakOff(4.4, 8),
            "match a fast charge before turning back toward the pack");
        check(SpearFall.approach(2, -.6) == 0 && SpearFall.approach(20, -2) > 0
            && SpearFall.approach(20, -2) <= 12 && SpearFall.approach(64, -2) == -1,
            "the descent warning follows gravity over a limited horizon");
        check(SpearFall.approach(-1, -1) == -1 && SpearFall.approach(4, .1) == -1
            && SpearFall.approach(1.1, -.1) == -1,
            "ignore motion below the wolf, rising attackers and tiny bounces");
    }

    private static void charges() {
        // No target or gaze is required to decide that the wolf is in the lane.
        for (int i = 0; i < 32; i++) {
            double x = Math.cos(i * Math.PI / 16), z = Math.sin(i * Math.PI / 16);
            var lane = PiglinGuard.Line.of(x * 2.6 - z * .4, z * 2.6 + x * .4, x * .2, z * .2);
            check(SpearRun.Carrier.PIGLIN.incoming(lane.front(), lane.side(), .2, true)
                && SpearRun.Carrier.MOUNT.incoming(lane.front(), -lane.side(), .2, true),
                "the same approach from any world direction, on foot or mounted");
            check(!SpearRun.Carrier.FOOT.incoming(-lane.front(), lane.side(), .2, true)
                && !SpearRun.Carrier.MOUNT.incoming(lane.front(), lane.side() * 3, .2, true),
                "a departing charge and one passing outside the wolf's lane");
        }
        check(!SpearRun.Carrier.FOOT.incoming(2, 0, .025, true)
            && !SpearRun.Carrier.PIGLIN.incoming(.3, 0, .21, true)
            && !SpearRun.Carrier.MOUNT.incoming(9, 0, .23, true),
            "a stationary tip, a body already inside and a distant mount");
        check(SpearRun.Carrier.FOOT.incoming(2, .1, .19, false)
            && !SpearRun.Carrier.FOOT.incoming(2, .1, .06, false)
            && SpearRun.Carrier.FOOT.incoming(2, .1, .06, true),
            "when the weapon is carried, react to a rush but not a stroll");
        check(SpearSpace.crossing(3, 0, .32, 0, 1.9)
                && SpearSpace.crossing(0, 3, 0, .32, 1.9)
                && !SpearSpace.crossing(4, 0, .32, 0, 1.9)
                && !SpearSpace.crossing(3, 0, -.45, 0, 1.9)
                && !SpearSpace.crossing(3, 2.2, .52, 0, 1.9)
                && !SpearSpace.crossing(1.95, 0, .04, 0, 1.9),
                "wait for a close crossing, never a pass outside reach or a retreat");
        Shoved lifted = new Shoved();
        lifted.push(new Vector(.43, .3, -.1), 10, 23);
        check(!lifted.afterPushFrom(15, 23) && lifted.afterPushFrom(16, 23)
                && lifted.afterPushFrom(24, 23) && !lifted.afterPushFrom(25, 23),
                "a knockback without damage can still be followed by a landing");
        check(!lifted.afterPushFrom(19, 24) && !lifted.afterPushFrom(19, -1),
                "a different enemy cannot grant an early escape");
        lifted.push(new Vector(.3, 0, .1), 12, 24);
        check(!lifted.afterPushFrom(19, 23) && lifted.afterPushFrom(19, 24),
                "the latest horizontal push replaces the first attacker");
        lifted.reset();
        check(!lifted.afterPushFrom(19, 24), "a completed push cannot start a new escape");
        lifted.push(new Vector(.3, 0, .1), 20);
        check(!lifted.afterPushFrom(28, -1) && !lifted.afterPushFrom(28, 24),
                "a push from an unknown source cannot release the wolf early");
        check(SpearRun.maintains(4, 1, .93) && !SpearRun.maintains(5, 1, .93)
            && !SpearRun.maintains(3, 2, .98) && !SpearRun.maintains(2, 1, .6)
            && !SpearRun.maintains(1, 1, -1),
            "finish the turn only while the same uninterrupted approach continues");
        check(!PiglinGuard.inWindow(5.1, 1, false, false)
                && PiglinGuard.inWindow(5.1, 1, false, true)
                && !PiglinGuard.inWindow(5.9, 1, false, true)
                && !PiglinGuard.inWindow(4, 6, false, true),
            "do not reverse into a visible second rush as retreat expires");
        check(PiglinGuard.inWindow(6.2, 6, true, true)
                && !PiglinGuard.inWindow(6.6, 0, true, true),
            "a distant retreat may bend earlier but still needs a near carrier");
        check(PiglinGuard.arcSign(2, -.12, true, 1) == -1
                && PiglinGuard.arcSign(2, -.02, true, 1) == 1
                && PiglinGuard.arcSign(2, -.12, false, 1) == 1
                && PiglinGuard.arcSign(14, -.12, true, 1) == 1,
            "preserve sideways momentum only until the exit points home");
        check(PiglinGuard.alongEdge(true, -.14, -1)
                && PiglinGuard.alongEdge(true, .14, 1)
                && !PiglinGuard.alongEdge(true, .14, -1)
                && !PiglinGuard.alongEdge(false, .14, 1)
                && !PiglinGuard.alongEdge(true, -.06, -1),
            "only continue an established turn at a drop, never reverse into the spear");
        for (var carrier : SpearRun.Carrier.values()) {
            check(carrier.incoming(2, .25, .2, false)
                    && !carrier.incoming(2, 1.8, .24, false)
                    && !carrier.incoming(-2, 0, .24, true),
                "actual velocity determines the lane for all spear carriers");
        }
    }

    private static void openings() {
        check(SpearPause.nearEnd(286,14,275,170) && !SpearPause.nearEnd(285,14,275,170),
            "gold spear uses delay and the last three ticks");
        check(SpearPause.nearEnd(234,12,225,135) && !SpearPause.nearEnd(234,12,225,230)
                && !SpearPause.nearEnd(12,12,2,0) && !SpearPause.nearEnd(290,14,0,170),
            "read per-item timing, never arm on wind-up or before knockback ends");
        var pause = new SpearPause();
        var gold = Material.GOLDEN_SPEAR;
        pause.sample(21,5,gold,false,false);
        check(!pause.ready(21,5), "seeing a lowered spear is not evidence of exhaustion");
        pause.sample(21,6,gold,true,false);
        pause.sample(21,7,gold,false,false);
        check(!pause.ready(21,7), "ordinary short interruption is not a release");
        pause.sample(21,8,gold,true,true);
        pause.sample(21,9,gold,true,true);
        check(!pause.ready(21,9), "a long held spear is still dangerous");
        for (int i = 0; i <= 12; i++) {
            pause.sample(21,10+i,gold,false,false);
            check(pause.ready(21,10+i) == (i<12) && !pause.ready(22,10+i),
                "opening belongs to one opponent and cannot renew itself");
        }
        pause.sample(21,23,gold,true,true);
        pause.sample(21,24,gold,false,false);
        pause.sample(21,25,gold,true,false);
        check(!pause.ready(21,25), "cancel immediately when the weapon comes back up");
        pause.sample(21,26,gold,true,true);
        pause.sample(22,27,gold,false,false);
        check(!pause.ready(22,27) && !pause.ready(21,27), "a change of opponent cancels the read");
        pause.sample(21,28,gold,true,true);
        pause.sample(21,29,Material.IRON_SPEAR,false,false);
        check(!pause.ready(21,29), "weapon swap cannot manufacture a release");
        pause.sample(21,30,gold,true,true);
        pause.sample(21,32,gold,false,false);
        check(!pause.ready(21,32), "losing a frame breaks continuity");
        // Short re-raises were common. No later cancellation of the same
        // weapon may borrow its previous long thrust.
        for (int hold = 1; hold <= 15; hold++) {
            var watched = new SpearPause();
            watched.sample(32,0,gold,true,true);
            for (int tick = 1; tick <= hold; tick++) {
                watched.sample(32,tick,gold,false,false);
                check(watched.ready(32,tick) == (tick <= 12), "opening ends at the earlier limit");
            }
            watched.sample(32,hold+1,gold,true,false);
            watched.sample(32,hold+2,gold,false,false);
            check(!watched.ready(32,hold+2), "briefly using the same spear cannot reopen a window");
        }
        var turn = new SpearSpace.Shoulder();
        check(turn.prefer(21,0,.01,-1)<0, "use the free side before a turn");
        turn.accepted(21,20,.32);
        check(turn.prefer(21,21,-.03,-1)>0 && turn.prefer(21,23,-.01,-1)>0,
            "tiny fluctuations cannot reverse a short shoulder turn");
        check(turn.prefer(22,21,-.03,-1)<0 && turn.prefer(21,24,-.03,-1)<0
                && turn.prefer(21,21,-.14,-1)<0,
            "a new horse, expired stride or real sideways motion can change direction");
        turn.accepted(23,90,-.5);
        check(turn.prefer(23,92,.099,1)<0 && turn.prefer(23,92,.10,1)>0
                && turn.prefer(23,93,.04,1)<0 && turn.prefer(23,94,.04,1)>0,
            "looking up a recent step never extends its lifetime");
    }

    public static void main(String[] args) {
        openings();
        charges();
        piglin();
        escape();
        meleeEntry();
        firstBlow();
        chase();
        corner();
        push();
        System.out.println("[PASS] " + checks + " checks of the owner's defense");
    }
}
