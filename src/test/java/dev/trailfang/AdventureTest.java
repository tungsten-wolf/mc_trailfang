package dev.trailfang;

import java.util.List;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Skeleton;
import org.bukkit.entity.WitherSkeleton;
import org.bukkit.entity.Zombie;
import org.bukkit.util.Vector;

/**
 * Travelling with the owner and fighting mobs: jumps on the run, the pace of catching up, columns and shafts, places to
 * wait, falls, and which wolf goes for which mob.
 */
public final class AdventureTest {
    private static int checks;

    private static void check(boolean passed, String message) {
        checks++;
        if (!passed) throw new AssertionError("FAILED: " + message);
    }

    private static boolean near(double a, double b) {
        return Math.abs(a - b) < 1e-6;
    }

    private static void jumps() {
        check(near(Takeoff.run(0.3 * 0.6 * 0.91, 0.6), 0.3), "the velocity left after friction gives back the pace");
        check(Takeoff.run(2, 0.6) < 0.4, "a shove is not a run");
        check(Takeoff.lead(0.35) > Takeoff.lead(0.2), "a faster wolf leaves the ground earlier");
        check(Takeoff.lead(0.35) > 0.9 && Takeoff.lead(0.35) < 1.2, "a run needs about a block, " + Takeoff.lead(0.35));
        check(Takeoff.slipperiness(Material.STONE) == 0.6 && Takeoff.slipperiness(Material.PACKED_ICE) > 0.9, "ice is slippery");
    }

    private static void field() {
        check(Heat.burns(Material.FIRE) && Heat.burns(Material.SOUL_FIRE)
            && Heat.burns(Material.LAVA) && Heat.burns(Material.LAVA_CAULDRON), "unconditional heat includes all lava levels");
        check(!Heat.burns(Material.WATER) && !Heat.burns(Material.MAGMA_BLOCK), "weak-ground policy remains separate");
        check(Heat.clearingBank(1,0,.25,new Vector(0,0,.14)), "walking parallel to a bank is safe");
        check(Heat.clearingBank(-1,0,.25,new Vector(.14,0,0)), "leaving the bank is safe");
        check(!Heat.clearingBank(-1,0,.25,new Vector(-.14,0,0)), "approaching from negative coordinates");
        check(!Heat.clearingBank(1,1,.50,new Vector(.12,0,.12)), "the near corner can catch a shoulder");
        check(!Heat.clearingBank(2,0,2.25,new Vector()), "warn before the first flow update");
        check(!Heat.clearingBank(.9,0,.16,new Vector(-.1,0,0)), "a wet edge leaves too little room to coast");
        check(Crossing.flight(0)==12 && Crossing.flight(.5)==10 && Crossing.flight(1)==9, "intersect the lip on descent");
        check(Crossing.flight(-1)==14 && Crossing.flight(-.5)==13, "extra time when landing lower");
        check(Crossing.flight(1.2)==0 && Crossing.flight(-2)==0 && Crossing.flight(Double.NaN)==0, "reject blind drops and impossible rises");
        Vector flight = new Vector(.2,.333,0);
        Vector turn = Motion.steerAir(flight,new Vector(-.3,1,.25),.065);
        check(near(turn.getY(),flight.getY()) && near(turn.distance(flight),.065), "changing pads never restarts a jump");

        double naked = Triage.reserve(10,20,0);
        double plated = Triage.reserve(10,20,.54);
        double injured = Triage.reserve(14,40,0);
        double protectedMate = Triage.reserve(14,40,.54*.48);
        check(!Triage.canSpare(naked,injured,1,1) && Triage.canSpare(plated,injured,1,1), "a protected owner can spare one wolf");
        check(!Triage.canSpare(plated,protectedMate,1,1) && Triage.canSpare(plated,protectedMate,2,1), "an intact coat buys time");
        check(!Triage.canSpare(plated,injured,2,2), "keep coverage under simultaneous pressure");
        check(Triage.canSpare(naked,injured,1,0), "a quiet flank frees the helper");
        check(Triage.coverScore(4,16,false) > Triage.coverScore(25,9,true)
            && Triage.coverScore(9,9,true) > Triage.coverScore(9,9,false), "nearest danger without constant retargeting");
        check(Triage.closeEnough(16, 36, 6) && Triage.closeEnough(2,9,-7), "time to stay on the attacker");
        check(!Triage.closeEnough(16.01, 9, 0) && !Triage.closeEnough(1, 36.01, 0)
            && !Triage.closeEnough(1,9,7), "no cover commitment for a distant enemy or a long wait");
        check(Triage.reserve(18,40,.54*.48) > Triage.reserve(18,40,.05), "a nearly broken coat counts less");

        var arrow = new Missiles.Flight(new Location(null,7,.5,0),.78);
        var wolf = new Location(null,0,0,0);
        for (int i=1; i<=9; i++) arrow.add(new Vector(7-i,.5,0));
        check(arrow.approaching(wolf) && !arrow.approaching(new Location(null,9,0,0)), "ignore a passing shot");
        check(arrow.clearance(wolf,.85,new Vector(),0,0)<0, "incoming projectile intersects a stationary body");
        check(arrow.clearance(wolf,.85,new Vector(),0,.11)>0, "sideways steps can clear the path");
        check(arrow.clearance(new Location(null,0,-2,0),.85,new Vector(),0,0)>0, "ignore overhead shots");
        var blocked = new Missiles.Flight(new Location(null,4,.55,0),.78);
        blocked.add(new Vector(2,.55,0));
        check(blocked.clearance(wolf,.85,new Vector(),0,0)>0, "the shot ends at the wall");
        check(!Distress.reachable(2,false) && !Distress.reachable(4,true) && Distress.reachable(2,true),
            "a nearby endpoint separated by a solid wall does not reach the owner");

        var clock = new RecallClock();
        for (int i=0; i<14; i++) check(!clock.due(i,RecallClock.Cause.WINGS,0), "allow some walking time with wings");
        check(clock.due(14,RecallClock.Cause.WINGS,0), "equipped wings allow a prompt safe landing");
        clock.landed(14);
        for (int i=15; i<44; i++) check(!clock.due(i,RecallClock.Cause.WINGS,0), "avoid repeated wing recalls");
        check(clock.due(44,RecallClock.Cause.WINGS,0), "a long flight can continue");
        clock.landed(44);
        check(clock.due(45,RecallClock.Cause.HELP,0), "confirmed distress is not ordinary travel");
        for (int i=46; i<144; i++) check(!clock.due(i,RecallClock.Cause.FOLLOW,0), "ordinary recall retains its cooldown");
        check(clock.due(144,RecallClock.Cause.FOLLOW,0), "normal follow cooldown expires on schedule");
    }

    private static void pace() throws Exception {
        Settings cfg = new Settings(CombatScenarioTest.emptyConfig());
        check(near(3.96 * cfg.followTopSpeed * cfg.followTopSpeed, 7.2), "catching up reaches 7.2 blocks a second");
        double evade = 1 + cfg.evadeSpeed;
        check(near(3.96 * evade * evade, 7.0), "running from mobs and for creepers is 7 blocks a second");
        double run = cfg.catchUpSpeed, top = cfg.followTopSpeed;
        check(FollowPace.speed(run, top, 5) == run && near(FollowPace.speed(run, top, 14), top) && near(FollowPace.speed(run, top, 40), top), "faster only with a gap");
        double last = run;
        for (double gap = 0; gap < 20; gap += 0.5) {
            double now = FollowPace.speed(run, top, gap);
            check(now >= last && now - last < 0.02, "without a sudden change");
            last = now;
        }
        check(FollowPace.speed(1.5, top, 20) == 1.5, "a faster catch-up-speed is kept");
        check(cfg.combatFallWeak, "weak guard against falls in a fight");
        check(Pace.selected(cfg, false, true, top, false) == Pace.WALK, "never against an opponent");
    }

    private static void columns() {
        check(Column.under(0.5, 65, 0.5, 0, 64, 0), "the block underfoot");
        check(Column.under(0.5, 65.6, 0.5, 0, 64, 0), "and in the middle of a jump");
        check(!Column.under(0.5, 65, 0.5, 2, 64, 0) && !Column.under(0.5, 65, 0.5, 0, 65, 0), "not one beside or in front");
        UUID world = new UUID(0, 1);
        Column.Shaft up = new Column.Shaft(world, 0, 0, 64, true, 100), down = new Column.Shaft(world, 0, 0, 64, false, 100);
        check(!up.holds(0.5, 65, 0.5, 0) && up.holds(0.5, 66, 0.5, 0), "one block is a step, two a column");
        check(!up.holds(0.5, 60, 0.5, 0) && down.holds(0.5, 60, 0.5, 0), "a shaft goes down");
        check(!up.holds(4.5, 70, 0.5, 0), "over once the owner has walked off");
        check(!up.holds(0.5, 70, 0.5, 100), "and it ends");
        check(up.continues(world, 1, 0, true, 0) && !up.continues(world, 3, 0, true, 0) && !up.continues(world, 0, 0, false, 0), "the same column or a new one");
    }

    private static void views() {
        double cone = Math.cos(Math.toRadians(40));
        Vector ahead = new Vector(0, 0, 1);
        check(Station.inView(ahead, new Vector(0.5, -1, 3), cone), "in the way of the view");
        check(!Station.inView(ahead, new Vector(3, -1, 0.5), cone) && !Station.inView(ahead, new Vector(0, 0, -2), cone), "beside and behind is not");
        check(!Station.inView(ahead, new Vector(0, 0, 9), cone), "nor far away");
        check(Station.highest(List.of(new Location(null, 0, 70, 0), new Location(null, 0, 64, 0), new Location(null, 0, 66, 0)), 1) == 66, "only what is still ahead");
    }

    private static void falls() throws Exception {
        check(FallGuard.limit(40, 40, 5, 3, 1) == 5, "a healthy wolf takes five blocks");
        check(FallGuard.limit(20, 40, 5, 3, 1) == 3, "a hurt one does not");
        check(FallGuard.limit(40, 40, 4, 3, 1) == 4, "max-drop still counts");

        WolfBehaviorTest.Stage calm = new WolfBehaviorTest.Stage(3.5);
        check(FallGuard.limit(calm.pet()) == 3, "no harmful drop on a walk");
        CombatScenarioTest.Actor zombie = calm.hunter(Zombie.class, 6.5, 0.5, calm.owner);
        calm.wolf().target = zombie.entity;
        check(FallGuard.limit(calm.pet()) == 5, "a little in a fight with a mob");
        calm.wolf().target = calm.owner.entity;
        check(FallGuard.limit(calm.pet()) == 3, "and none against a player");
    }

    private static void creepers() {
        Vector look = new Vector(0, 0, 1);
        check(CreeperRescue.behind(look, new Vector(0, 0, -5)) && CreeperRescue.behind(look, new Vector(5, 0, 0)), "behind and beside");
        check(!CreeperRescue.behind(look, new Vector(1, 0, 5)) && !CreeperRescue.behind(look, new Vector()), "not in front");
        check(CreeperRescue.inTime(4, 5.5, 30, true) && !CreeperRescue.inTime(4, 5.5, 12, true), "a run of five blocks needs a long fuse");
        check(!CreeperRescue.inTime(4, 7, 30, true), "seven are too far");
    }

    private static int on(WolfBehaviorTest.Stage stage, CombatScenarioTest.Actor mob) {
        return (int) stage.wolves.stream().filter(w -> w.target == mob.entity).count();
    }

    private static void sharing() throws Exception {
        check(CombatRules.fearsWolves(mock(Skeleton.class)) && CombatRules.fearsWolves(mock(WitherSkeleton.class)), "skeletons run from wolves");
        check(!CombatRules.fearsWolves(mock(Zombie.class)) && !CombatRules.fearsWolves(mock(Creeper.class)), "others do not");

        WolfBehaviorTest.Stage archer = new WolfBehaviorTest.Stage(2.5, 3.5, 4.5);
        CombatScenarioTest.Actor skeleton = archer.hunter(Skeleton.class, 8.5, 0.5, archer.owner);
        int most = 0;
        for (int i = 0; i < 40; i++) {
            archer.run(1, 0);
            most = Math.max(most, on(archer, skeleton));
        }
        check(most == 1, "one wolf for a skeleton, not " + most);

        WolfBehaviorTest.Stage crowd = new WolfBehaviorTest.Stage(1.5, 2.5, 3.5);
        List<CombatScenarioTest.Actor> zombies = List.of(crowd.hunter(Zombie.class, 9.5, 0.5, crowd.owner),
            crowd.hunter(Zombie.class, 0.5, 9.5, crowd.owner), crowd.hunter(Zombie.class, 0.5, -8.5, crowd.owner));
        crowd.run(12, 0);
        for (CombatScenarioTest.Actor zombie : zombies) check(on(crowd, zombie) == 1, "one wolf goes out to each zombie");
    }

    private static <T extends LivingEntity> T mock(Class<T> type) {
        return type.cast(java.lang.reflect.Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (self, method, args) -> null));
    }

    public static void main(String[] args) throws Exception {
        jumps();
        field();
        pace();
        columns();
        views();
        falls();
        creepers();
        sharing();
        System.out.println("AdventureTest passed, " + checks + " checks");
    }
}
