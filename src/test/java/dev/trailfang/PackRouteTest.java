package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import dev.trailfang.WolfBehaviorTest.Lane;
import dev.trailfang.WolfBehaviorTest.Way;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Door;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import static dev.trailfang.WolfBehaviorTest.EAST;
import static dev.trailfang.WolfBehaviorTest.WEST;

/** Pack decisions at an entrance and real Pathfinder call counts during deferred searches. */
public final class PackRouteTest {
    private static int checks;

    private static void check(boolean passed, String message) {
        checks++;
        if (!passed) throw new AssertionError(message);
    }

    private static Lane duel(Way way, double depth) throws Exception {
        Lane lane = new Lane(way, 2.5, 1.2, -0.1).enemy(5 + depth, 0.5);
        lane.fights = true;
        return lane;
    }

    private static void entrance() throws Exception {
        int blows = 0, attacks = 0;
        for (double depth : new double[]{1.5, 2.0, 2.25, 2.5, 2.75}) {
            Lane lane = duel(Way.BRIDGE, depth);
            double lateral = 0;
            int exposed = 0;
            for (int t = 0; t < 400; t++) {
                lane.step(5 + depth, 0.5, WEST);
                double gap = lane.nearest().at.distance(lane.walker.at);
                if (gap > 1.65 && gap < 3.3) exposed++;
                for (var w : lane.stage.wolves) lateral = Math.max(lateral, Math.abs(w.at.getZ() - 0.5));
            }
            System.out.printf("Bridge +%.2f  attacks=%d  received=%d  exposed=%d%n", depth, lane.bites, lane.hits, exposed);
            check(!lane.recalled(), "a deliberate wait must not trigger teleport");
            check(lateral > 0.9, "the pack has room to move on the bank " + depth);
            check(exposed < 20, "wolves linger in sword reach " + depth);
            check(lane.hits <= 1, "repeated unanswered hits " + depth);
            blows += lane.hits;
            attacks += lane.bites;
        }
        System.out.println("Five defended entrances  attacks=" + attacks + "  received=" + blows);
        for (double depth : new double[]{1.5, 2.5}) {
            for (int delay : new int[]{165, 220, 300}) {
                Lane lane = duel(Way.BRIDGE, depth);
                for (int t = 0; t < delay; t++) lane.step(5 + depth, 0.5, WEST);
                int before = lane.bites, first = -1;
                lane.fights = false;
                for (int t = 0; t < 140; t++) {
                    lane.step(5 + depth + 0.21 * Math.min(t,48), 0.5, EAST);
                    if (lane.bites > before && first < 0) first = t;
                }
                System.out.println("Retreat +" + depth + "  start=" + delay + "  firstAttack=" + first);
                check(first >= 0 && first < 110 && !lane.recalled(), "lost chase after defending " + delay);
            }
        }
    }

    /** The waiting timer is not an opening. A genuine turn is. */
    private static void longBridge() throws Exception {
        Lane lane = duel(Way.BRIDGE, 9.5);
        for (int t=0; t<220; t++) lane.step(14.5,.5,WEST);
        System.out.printf("Deep bridge: received=%d, bites=%d, distance=%.2f%n", lane.hits,lane.bites,
                lane.nearest().at.distance(lane.walker.at));
        check(lane.hits==0 && lane.bites==0, "do not force a timed rush through a watched file");
        check(!lane.recalled(), "a checked hold on a long bridge is deliberate");
        lane.fights=false;
        for (int t=0; t<110; t++) lane.step(Math.min(18,14.5+.18*t),.5,EAST);
        check(lane.bites>0 && !lane.recalled(), "follow a real opening on the same long bridge");
    }

    /** The pack waited at the entrance and the opponent walks off. Staying close behind is not enough. */
    private static void runDown() throws Exception {
        for (Way way : new Way[]{Way.BRIDGE, Way.HALL}) for (double pace : new double[]{0.25, 0.32}) {
            Lane lane = duel(way, 2.5);
            for (int t = 0; t < 250; t++) lane.step(7.5, 0.5, WEST);
            lane.fights = false;
            int before = lane.bites, direct = 0;
            // A wolf in a fight covers about .29 blocks a tick. It catches the slower runner.
            // The faster one stops before leaving its owner's defence radius, and a
            // straight chase must then close the gap.
            double wolf = Pace.progress(1 + Pace.BONUS);
            int run = pace > wolf ? 78 : 112;
            for (int t = 0; t < run; t++) {
                lane.step(7.5 + pace * t, 0.5, EAST);
                if (lane.stage.pack.stream().map(Pack::state).anyMatch(s -> s.chased != null && s.goal == s.chased)) direct++;
            }
            double gap = lane.nearest().at.distance(lane.walker.at);
            check(gap < 6.8 + Math.max(0, pace - wolf) * run && !lane.recalled(),
                "keep up with a runner without a teleport " + way + " " + pace + " gap " + gap);
            check(pace > wolf ? lane.bites == before : lane.bites > before,
                "catch the slower runner and not the faster one " + way + " " + pace + " bites " + (lane.bites - before));
            double x = 7.5 + pace * (run-1);
            for (int t = 0; t < 155; t++) lane.step(x, 0.5, EAST);
            System.out.println("Run down " + way + " " + pace + "  attacks=" + (lane.bites - before) + "  direct=" + direct);
            check(lane.bites - before >= 10, "the pack trails a fleeing enemy " + way + " " + pace);
            check(direct > run * .5, "the pack does not run straight after it " + pace);
            for (int t = 0; t < 3; t++) lane.step(x, 0.5, WEST);
            check(lane.stage.pack.stream().map(Pack::state).noneMatch(s -> s.chased != null && s.goal == s.chased),
                "an enemy that turned round is not run down");
        }
        // A curve to the hip of someone who walks off never closes the gap.
        Lane open = duel(Way.OPEN, 2.5);
        open.fights = false;
        int before = open.bites, direct = 0;
        for (int t = 0; t < 150; t++) {
            open.step(7.5 + 0.15 * t, 0.5, EAST);
            if (open.stage.pack.stream().map(Pack::state).anyMatch(s -> s.chased != null && s.goal == s.chased)) direct++;
        }
        System.out.println("Run down on open ground  attacks=" + (open.bites - before) + "  direct=" + direct);
        check(direct > 20 && open.bites > before, "catch an enemy that walks after someone else on open ground");
        for (int t = 0; t < 3; t++) open.step(7.5 + 0.15 * 149, 0.5, WEST);
        check(open.stage.pack.stream().map(Pack::state).noneMatch(s -> s.chased != null && s.goal == s.chased),
            "flank again once it turns round");
    }

    /** An attack on the owner makes the attacker urgent. The jump over a low obstacle must still be allowed. */
    private static void focus() throws Exception {
        Lane lane = duel(Way.BRIDGE, 2.5);
        lane.step(7.5, 0.5, EAST);
        Companion c = lane.stage.pet();
        var foe = c.wolf.getTarget();
        c.makeHostile(foe.getUniqueId());
        c.urgent = true;
        c.focus = foe.getUniqueId();
        c.focusUntil = c.app.time + 100;
        check(c.onUrgentMission() && !StepAcross.distracted(c), "the owner's attacker is the one to cross to");
        c.focus = c.ownerId;
        check(c.onUrgentMission() && StepAcross.distracted(c), "urgent business with someone else comes first");
        c.urgent = false;
        check(!StepAcross.distracted(c), "nothing urgent");

        Player p = (Player)lane.walker.entity;
        Location at = lane.walker.at.clone(), a = at.clone().subtract(2, 0, 0);
        lane.stage.wolf().at.set(a.getX(), a.getY(), a.getZ());
        check(!NarrowLane.cornered(c, p, a, at), "room to step back");
        lane.wall(4, 0);
        CollisionPlane.beginTick(++c.app.time);
        a.setX(5.4);
        lane.stage.wolf().at.setX(5.4);
        check(NarrowLane.cornered(c, p, a, at), "a wall behind and the enemy in front");
        lane.wall(6, 0);
        CollisionPlane.beginTick(++c.app.time);
        check(!NarrowLane.cornered(c, p, a, at), "no way forward either");
    }

    /** The opponent tracks the nearest wolf, then walks out onto the bank still swinging. */
    private static void bait() throws Exception {
        for (Way way : new Way[]{Way.BRIDGE, Way.CAUSEWAY, Way.HALL}) {
            Lane lane = duel(way, 2.5);
            double x = 7.5;
            for (int t = 0; t < 200; t++) lane.step(x, 0.5, yaw(lane, x));
            check(lane.hits <= 2, "tracking sword keeps landing hits " + way);
            int before = lane.bites;
            for (int t = 0; t < 150; t++) {
                x = Math.max(2.5, x - 0.18);
                lane.step(x, 0.5, yaw(lane, x));
            }
            check(lane.bites > before && !lane.recalled(), "the pack ignores an opening on " + way);
        }
    }

    private static double yaw(Lane lane, double x) {
        Location a = lane.nearest().at;
        return Math.toDegrees(Math.atan2(x - a.getX(), a.getZ() - 0.5));
    }

    private static void slowFloor() throws Exception {
        Lane lane = duel(Way.BRIDGE, 5.5);
        Location enemy = lane.walker.at.clone();
        check(NarrowLane.mouth(enemy, true, -1, 3) == null, "ordinary bridge still permits a committed rush");
        for (int i=6; i<=10; i++) lane.stage.game.blocks.put(CombatScenarioTest.cell(i,63,0), Material.HONEY_BLOCK);
        NarrowLane.Mouth stop = NarrowLane.mouth(enemy, true, -1, 3);
        check(stop != null && stop.slow() && stop.bank().getBlockX()==4, "look back to the last bank on honey");
        for (int i=0; i<6; i++) lane.step(10.5,0.5,WEST);
        var mate = lane.stage.pet();
        var foe = (Player)lane.walker.entity;
        LaneWatch plan = Pack.role(foe,mate.ownerId).lane;
        Location onDeck = enemy.clone().subtract(3,0,0);
        check(plan.covers(onDeck,mate.app.time), "leave the sticky strip if already on it");
        check(!plan.covers(enemy.clone().add(1,0,0),mate.app.time), "no recall of a wolf behind its enemy");
        check(!plan.covers(onDeck.clone().add(0,0,1),mate.app.time), "do not recall a wolf on a separate path");
        check(plan.clearance(4.25,true)>=6 && plan.clearance(5.3,false)>6, "followers give the leader braking room");
        for (int i=0; i<6; i++) lane.step(10.5,0.5,EAST);
        check(!plan.covers(onDeck,mate.app.time), "release after a turn");
    }

    private static void stairs() throws Exception {
        Lane lane = duel(Way.BRIDGE, 2.5);
        var map = lane.stage.game.blocks;
        Location top = lane.walker.at.clone().subtract(3,0,0);
        check(!StairExit.below(top,true,-1), "a flat bank is not a stair");
        map.put(CombatScenarioTest.cell(3,63,0), Material.AIR);
        check(!StairExit.below(top,true,-1), "one low block is not a staircase");
        map.put(CombatScenarioTest.cell(2,63,0), Material.AIR);
        map.put(CombatScenarioTest.cell(2,62,0), Material.AIR);
        check(StairExit.below(top,true,-1), "the two adjacent steps are supported");
        check(NarrowLane.crest(top,true,-1)!=null, "last block after leaving the bridge");
        check(NarrowLane.crest(top,true,1)==null, "an enemy looking back has left the entry clear");
        check(NarrowLane.crest(top,false,-1)==null, "a perpendicular line does not block a flank");
        var first=top.clone().subtract(1,1,0);
        check(NarrowLane.crest(first,true,-1)==null, "one step below the enemy is not enough");
        for(int y=61;y<=63;y++)map.put(CombatScenarioTest.cell(1,y,0),Material.AIR);
        map.put(CombatScenarioTest.cell(1,60,0),Material.STONE);
        check(NarrowLane.crest(first,true,-1)!=null, "the enemy stepped down one tread from the bridge");
        map.put(CombatScenarioTest.cell(4,63,0),Material.TNT);
        check(NarrowLane.crest(first,true,-1)==null, "fragile blocks cannot extend a bank");
        map.put(CombatScenarioTest.cell(4,63,0),Material.STONE);
        map.put(CombatScenarioTest.cell(4,64,0),Material.COBWEB);
        check(NarrowLane.crest(first,true,-1)==null, "a blocked lip disconnects the bridge");
        map.put(CombatScenarioTest.cell(4,64,0),Material.AIR);
        Companion wolf=lane.stage.pet();
        var lower=top.clone().subtract(2,2,0);
        lane.stage.wolf().at.set(lower.getX(),lower.getY(),lower.getZ());
        var foe=(Player)lane.walker.entity;
        lane.walker.at.set(top.getX(),top.getY(),top.getZ());
        lane.walker.at.setYaw((float)WEST);
        lane.walker.at.setPitch(55);
        var role=new Pack.Role();
        var id=wolf.wolf.getUniqueId();
        role.positions.add(new Pack.Role.Member(id,lower));
        var west=new Vector(-1,0,0);
        role.lane.plan(List.of(wolf),role,foe,foe.getLocation(),west,101);
        check(role.lane.covers(lower,101),"the next jump would enter the watched crest");
        check(!role.lane.covers(lower.clone().add(0,0,3),101),"the warning does not include a different route");
        check(!role.lane.covers(lower.clone().subtract(0,1,0),101),"an unrelated level is not included");
        check(!role.lane.covers(lower,106),"stale stair warning");
        lane.walker.at.setYaw((float)EAST);
        role.lane.plan(List.of(wolf),role,foe,foe.getLocation(),new Vector(1,0,0),102);
        check(!role.lane.covers(lower,102),"turning away opens the stairs");
        lane.walker.at.setYaw((float)WEST);
        role.lane.plan(List.of(wolf),role,foe,foe.getLocation(),west,103);
        check(role.lane.covers(lower,103),"watch resumes after the player looks back");
        // Seen again, then hidden by the lip. Keep only the last known
        // warning briefly and never keep renewing it from hidden movement.
        lane.walker.at.setX(6.5);
        check(!wolf.wolf.hasLineOfSight(foe),"the top actually hides the enemy");
        for (int t=104;t<=115;t++) role.lane.plan(List.of(wolf),role,foe,foe.getLocation(),west,t);
        check(role.lane.covers(lower,115) && !role.lane.together(115),"an occluded guard can wait, not rush");
        check(!role.lane.covers(lower,116),"a stale warning cannot extend itself");
        role.lane.plan(List.of(wolf),role,foe,foe.getLocation(),west,116);
        check(!role.lane.covers(lower,116),"stop waiting after twelve ticks");
        lane.walker.at.setX(top.getX());
        role.lane.plan(List.of(wolf),role,foe,foe.getLocation(),west,117);
        check(role.lane.covers(lower,117),"fresh sight after an occlusion");
        map.put(CombatScenarioTest.cell(2,61,0),Material.LAVA);
        role.lane.plan(List.of(wolf),role,foe,foe.getLocation(),west,118);
        check(!role.lane.covers(lower,118),"recheck after the last stair is lost");
        check(!StairExit.below(top,true,-1),"lava cannot support a retreat");
        map.put(CombatScenarioTest.cell(2,61,0),Material.STONE);
        map.put(CombatScenarioTest.cell(3,63,0),Material.COBWEB);
        check(!StairExit.below(top,true,-1),"a webbed stair is not an exit");
    }

    private static void briefTurn() throws Exception {
        Lane lane = duel(Way.BRIDGE, 2.5);
        lane.step(7.5, .5, EAST);
        var c=lane.stage.pet();
        var foe=(Player)lane.walker.entity;
        var id=foe.getUniqueId();
        var from=c.wolf.getLocation();
        check(c.wolf.getTarget()==foe,"the test has a pursuit target");
        var pause=new Resolve();
        for(int t=1;t<=9;t++)pause.tick(c,t);
        check(!pause.showingBack(id,from,9),"a quick turn in place may bait a jump");
        pause.tick(c,10);
        check(pause.showingBack(id,from,10),"a sustained opening permits the crossing");
        check(!pause.showingBack(c.wolf.getUniqueId(),from,10),"do not transfer a sighting to another opponent");
        check(!pause.showingBack(id,from,13),"discard a stale view");
        lane.walker.at.setYaw((float)WEST);
        pause.tick(c,11);
        check(!pause.showingBack(id,from,11),"the blade now covers the exit");
        lane.walker.at.setYaw((float)EAST);
        for(int t=12;t<=16;t++){
            lane.walker.at.add(.2,0,0);
            pause.tick(c,t);
        }
        check(pause.showingBack(id,from,16),"follow a player actively leaving sooner");
        var side=new Resolve();
        for(int t=1;t<=5;t++){
            lane.walker.at.add(0,0,.15);
            side.tick(c,t);
        }
        check(!side.showingBack(id,from,5),"sideways movement is not a retreat");
    }

    private static void arrows() throws Exception {
        Lane lane = duel(Way.BRIDGE, 8.15);
        Location target = lane.walker.at.clone();
        Location first = target.clone().subtract(7,0,0), second = first.clone().subtract(1,0,0);
        LaneWatch watch = new LaneWatch();
        check(!NarrowLane.brokenDeck(target, first), "ordinary bridge to archer stays open");
        var blocks = lane.stage.game.blocks;
        var gap = CombatScenarioTest.cell(10,63,0);
        blocks.put(gap,Material.AIR);
        blocks.put(CombatScenarioTest.cell(10,62,0),Material.AIR);
        check(!NarrowLane.brokenDeck(target, first), "a one-cell gap may be jumpable");
        blocks.put(CombatScenarioTest.cell(9,63,0),Material.AIR);
        check(!NarrowLane.brokenDeck(target, first), "a one-step descent still has ground");
        blocks.put(CombatScenarioTest.cell(9,62,0),Material.AIR);
        check(NarrowLane.brokenDeck(target, first), "two missing supports over a drop");
        watch.arrow(target,first,40);
        watch.arrow(target,second,40);
        check(!watch.seekCover(first,target,41), "a piercing bolt is not two shots");
        watch.arrow(target,second,83);
        check(watch.seekCover(first,target,84), "an ally saw a second shot on this strip");
        check(!watch.seekCover(target.clone().add(4,0,0),target,84), "an ally behind the shooter can still attack");
        check(!watch.seekCover(first,target.clone().add(2,0,0),85), "leave cover when the shooter moves");
        blocks.put(gap,Material.STONE);
        check(!watch.seekCover(first,target,90), "a repaired floor cancels cover");
        blocks.put(gap,Material.AIR);
        watch.arrow(target,second,105);
        watch.arrow(target,first,150);
        check(watch.seekCover(first,target,151), "new shots can restore the warning");
        watch.bite(152);
        check(!watch.seekCover(second,target,153), "a bite cancels the warning");
        watch.arrow(target,first,154);
        watch.arrow(target,second,196);
        check(!watch.seekCover(first,target,317), "do not stay hidden indefinitely");
        blocks.put(CombatScenarioTest.cell(10,63,-1),Material.STONE);
        check(!NarrowLane.brokenDeck(target,first), "a side exit ends the one-wide deck");
    }

    private static void signals() throws Exception {
        Lane lane = duel(Way.BRIDGE, 2.5);
        for (int i=0; i<5; i++) lane.step(7.5, 0.5, WEST);
        Companion first = lane.stage.pet();
        Player foe = (Player)lane.walker.entity;
        Pack.Role role = Pack.role(foe, first.ownerId);
        long now = first.app.time;
        Location a = first.wolf.getLocation();
        check(role.lane.covers(a, now), "the opening is in reach");
        check(lane.stage.pack.stream().filter(role.lane::lead).count() == 1, "one lookout");
        var wolves = lane.stage.wolves;
        WolfBehaviorTest.hurt(lane.stage, lane.walker, wolves.get(0), DamageCause.ENTITY_ATTACK);
        WolfBehaviorTest.hurt(lane.stage, lane.walker, wolves.get(1), DamageCause.ENTITY_SWEEP_ATTACK);
        check(!role.lane.losing(now), "one swing was counted twice");
        var self=first.wolf.getUniqueId();
        var other=lane.stage.pack.get(1).wolf.getUniqueId();
        check(!role.habits.hitMate(self,now), "the victim cannot claim another wolf was hit");
        check(role.habits.hitMate(other,now), "the direct blow leaves a brief opening for another wolf");
        check(!role.habits.hitMate(other,now+1), "no opening without a fresh sighting");
        var observations=new Habits();
        var west=new Vector(-1,0,0);
        observations.observe(foe,foe.getLocation(),west,false,14);
        observations.hurt(self,14);
        observations.observe(foe,foe.getLocation(),west,false,19);
        check(observations.hitMate(other,19), "a recent blow at a visible opponent");
        observations.observe(foe,foe.getLocation(),west,false,20);
        check(!observations.hitMate(other,20), "a stale blow is not an opening");
        lane.step(7.5, 0.5, WEST);
        WolfBehaviorTest.hurt(lane.stage, lane.walker, wolves.get(1), DamageCause.ENTITY_ATTACK);
        check(role.lane.losing(first.app.time), "a second hit on another wolf shares the warning");
        check(!lane.stage.pack.stream().anyMatch(c ->
            Pack.state(c).enemy(foe.getUniqueId()).disengage.beaten(c.app.time)), "individual damage was copied");
        check(!role.lane.losing(first.app.time + 81), "the warning expired");
        role.lane.bite(first.app.time);
        check(!role.lane.losing(first.app.time) && !role.lane.covers(a, first.app.time), "a bite ends the warning");

        Lane wall = new Lane(Way.OPEN, 2.5, 4.5).enemy(7.5, 0.5);
        for (int z = -3; z <= 3; z++) wall.wall(3, z);
        wall.step(7.5, 0.5, WEST);
        var c = wall.stage.pet();
        var enemy = (Player)wall.walker.entity;
        var group = Pack.role(enemy, c.ownerId);
        group.plan(c, enemy, enemy.getLocation(), new Vector(-1,0,0), c.app.time);
        check(group.positions.size() == 2 && !group.lane.together(c.app.time), "a wolf behind a wall is not backup");
    }

    /** The tracker prepays the first query. Count the calls that really reach Paper. */
    private static final class Queries {
        final Lane lane = new Lane(Way.OPEN, 2.5).enemy(24.5, 0.5);
        final Companion c = lane.stage.pet();
        final TrailFang app = c.app;
        final Location start = c.wolf.getLocation();
        final Location end = lane.walker.at.clone();
        final List<Double> xs = new ArrayList<>();
        final Pathfinder finder;

        Queries() throws Exception {
            lane.stage.wolf().target = lane.walker.entity;
            var delegate = c.wolf.getPathfinder();
            finder = (Pathfinder)Proxy.newProxyInstance(Pathfinder.class.getClassLoader(), new Class<?>[]{Pathfinder.class},
                (self, method, args) -> {
                    if (method.getName().equals("findPath")) xs.add(((Location)args[0]).getX());
                    return method.invoke(delegate, args);
                });
        }

        FarRoute.Leg find(int remaining) {
            int before = xs.size();
            app.paths = app.cfg.pathBudget - remaining;
            check(app.reservePath(), "tracker reservation");
            var leg = c.far.find(c, finder, start, end, p -> true);
            check(xs.size() - before <= remaining, "search count exceeds budget " + xs);
            check(xs.size() - before == app.paths - (app.cfg.pathBudget - remaining), "budget mismatch " + xs);
            return leg;
        }

        void tick() {
            CollisionPlane.beginTick(++app.time);
            app.terrain.tick(app.time);
        }

        void addWall() {
            app.terrain.ask(start, end, app.time);
            for (int t=0; t<15; t++) tick();
            var way = app.terrain.route(start, end, app.time);
            check(way != null && way.steps().size() > 12, "shared map ready");
            int x = way.steps().get(12).getBlockX();
            for (int z = -5; z <= 5; z++) lane.wall(x, z);
            tick();
        }
    }

    private static void routeGround() throws Exception {
        Queries q = new Queries();
        q.tick();
        World delegate = q.start.getWorld();
        int[] reads = {0};
        World world = (World)Proxy.newProxyInstance(World.class.getClassLoader(), new Class<?>[]{World.class},
            (self, method, args) -> {
                if (method.getName().equals("isChunkLoaded")) return (int)args[0] == 0 && (int)args[1] == 0;
                if (method.getName().equals("getBlockAt")) {
                    int x = (int)args[0], y = (int)args[1], z = (int)args[2];
                    if (x < 0 || x >= 16 || z < 0 || z >= 16) throw new AssertionError("read unloaded chunk");
                    reads[0]++;
                    return delegate.getBlockAt(x,y+100,z);
                }
                return method.invoke(delegate,args);
            });
        Location start = new Location(world,2.5,-36,2.5);
        RouteGround ground = new RouteGround(q.c,start,false,null);
        var floor = new RouteSearch.Pad(2,-36*16,2);
        check(floor.equals(ground.at(start)), "negative y floor");
        int before = reads[0];
        check(before>0 && ground.at(start).equals(floor) && reads[0]==before, "query cache");
        check(ground.stand(-1,floor.y(),2)==null && !ground.gap(16,floor.y(),2)
            && ground.stand(2,floor.y(),16)==null && reads[0]==before, "unloaded edge is not a gap");
        check(ground.at(start.clone().add(0,.5,0))==null, "airborne start");
        var wide = new RouteGround(q.c,start,true,null);
        check(wide.stand(0,floor.y(),2)==null && wide.stand(2,floor.y(),2)!=null, "wide shoulder");
        q.lane.stage.game.blocks.put(CombatScenarioTest.cell(5,64,2),Material.LAVA);
        RouteGround hot = new RouteGround(q.c,start,false,null);
        check(hot.stand(5,floor.y(),2)==null && hot.stand(4,floor.y(),2)==null
            && hot.stand(3,floor.y(),2)!=null, "lava and shoulder buffer");
        var end = new RouteSearch.Pad(10,floor.y(),3);
        var search = new RouteSearch(hot,floor,end,true);
        check(search.advance(100)==RouteSearch.Status.FOUND && search.path().stream().noneMatch(s ->
            Math.abs(s.pad().x()-5)<=1 && Math.abs(s.pad().z()-2)<=1), "cut through a hot shoulder");
    }

    private static void terrain() throws Exception {
        var base=new BoundingBox(0,0,0,1,.5,1);
        var upper=new BoundingBox(.5,.5,0,1,1,1);
        var corner=new BoundingBox(.5,.5,.5,1,1,1);
        var opposite=new BoundingBox(0,.5,0,.5,1,.5);
        check(RouteGround.composite(Material.OAK_STAIRS,new BoundingBox[]{base,upper},.335)==16,
            "two adjacent paws carry the body on a tread");
        check(RouteGround.composite(Material.OAK_STAIRS,new BoundingBox[]{corner,base},.335)<0,
            "one high corner cannot carry the wolf");
        check(RouteGround.composite(Material.STONE,new BoundingBox[]{opposite,base,corner},.335)<0,
            "diagonal corners are not a continuous tread");
        check(RouteGround.composite(Material.OAK_STAIRS,new BoundingBox[]{upper},.335)<0,
            "missing lower step");
        check(RouteGround.composite(Material.POINTED_DRIPSTONE,new BoundingBox[]{base,upper},.335)<0,
            "point is never a stable pad");
        check(WeakGround.spare(18,40) && !WeakGround.spare(17.99,40)
            && WeakGround.spare(10,20) && !WeakGround.spare(9.99,20), "reserve after a short strip");
        check(WeakGround.is(Material.SWEET_BERRY_BUSH) && WeakGround.is(Material.MAGMA_BLOCK)
            && !WeakGround.is(Material.LAVA) && !WeakGround.is(Material.FIRE)
            && !WeakGround.is(Material.CACTUS), "weak ground whitelist");
        double pace=3.12/12, distance=0;
        for (int i=1;i<=12;i++) {
            distance+=pace;
            if (i==8) check(distance>2.32,"hind paws have cleared the raised lid before descent");
            if (i<12) pace=Crossing.drift(pace,3.12-distance,12-i,i==1,true);
        }
        check(Math.abs(distance-3.12)<.001 && pace<.16,"brake inside the checked landing area");
        var zone=new Heat.Banks(-8,-3,-8,3,-36,-36,4,-16,0,1,0);
        check(zone.covers(-9,-37,-6) && !zone.covers(-9,-38,-6)
            && !zone.covers(-9,-36,-7) && zone.covers(-8,-36,0),"negative bank bounds");
        var flow=new Heat.Banks(8,1,8,1,64,64,9,1,0,17,0);
        check(!flow.covers(1,64,0) && flow.covers(2,64,0) && !flow.covers(1,64,-1),
            "a wolf within a projected front may move away from the source");
        Queries q=new Queries();
        var animal=q.lane.stage.wolf();
        animal.at.set(4.25,64,.5);
        Location from=animal.at.clone(), goal=from.clone().add(12,0,0);
        var blocks=q.lane.stage.game.blocks;
        q.tick();
        check(ObstacleJump.plan(q.c,from,goal,1,0,12)==null,"never vault a player");
        animal.target=null;
        check(ObstacleJump.plan(q.c,from,goal,1,0,12)==null,"no jumping on flat ground");
        check(Heat.closing(from,goal)==null,"do not turn a dry path into a detour");
        blocks.put(CombatScenarioTest.cell(10,64,2),Material.LAVA);
        var single=Heat.closing(from,goal);
        check(single!=null && single.covers(10,64,0),"a source two blocks away can flood the landing");
        q.lane.stage.game.levels.put(CombatScenarioTest.cell(10,64,2),3);
        check(Heat.closing(from,goal)==null,"a shallow fringe does not start another full projection");
        blocks.put(CombatScenarioTest.cell(10,64,-2),Material.LAVA);
        q.lane.stage.game.levels.put(CombatScenarioTest.cell(10,64,-2),3);
        var closing=Heat.closing(from,goal);
        check(closing!=null && closing.covers(10,64,0) && !closing.covers(10,64,7),
            "opposite flows close the centre but leave a dry shoulder");
        blocks.put(CombatScenarioTest.cell(10,64,1),Material.STONE);
        check(Heat.closing(from,goal)==null,"retaining wall blocks inward flow");
        q.lane.stage.game.levels.clear();
        blocks.remove(CombatScenarioTest.cell(10,64,-2));
        check(Heat.closing(from,goal)==null,"a screened source does not reach the route");
        blocks.remove(CombatScenarioTest.cell(10,64,1));
        blocks.remove(CombatScenarioTest.cell(10,64,2));
        blocks.put(CombatScenarioTest.cell(10,64,0),Material.LAVA);
        check(Heat.closing(from,goal)!=null,"direct source on a running line");
        blocks.remove(CombatScenarioTest.cell(10,64,0));
        blocks.put(CombatScenarioTest.cell(10,64,1),Material.FIRE);
        var shoulder=from.clone().add(6,0,-.3);
        var closer=shoulder.clone().add(0,0,.35);
        check(Heat.crowding(shoulder,closer) && !Heat.crowding(closer,shoulder)
            && !Heat.crowding(closer,closer.clone().add(.25,0,0)), "move alongside or away, never deeper into a hot margin");
        blocks.put(CombatScenarioTest.cell(10,63,0),Material.RED_WOOL);
        var fuel=from.clone().add(6,0,0);
        check(Heat.closing(from,goal)!=null && Heat.exposed(from,fuel),
            "fire one block aside threatens wool during a stroll");
        check(!Heat.exposed(fuel,fuel.clone().subtract(1,0,0)), "do not interrupt walking away");
        blocks.remove(CombatScenarioTest.cell(10,63,0));
        check(!Heat.exposed(from,fuel), "stone without fuel keeps its normal stroll checks");
        blocks.put(CombatScenarioTest.cell(10,63,0),Material.RED_WOOL);
        check(Heat.exposed(from,fuel.clone().subtract(1,0,0)), "check the edge of a combustible floor");
        blocks.remove(CombatScenarioTest.cell(10,64,1));
        for (int side : new int[]{-1,1}) {
            blocks.put(CombatScenarioTest.cell(10,63,side),Material.LAVA);
            var channel=Heat.closing(from,goal);
            check(channel!=null && channel.covers(10,64,0) && !channel.covers(10,64,-4*side),
                "an open channel can ignite its wool bank, leaving a dry bypass");
            blocks.put(CombatScenarioTest.cell(10,64,side),Material.STONE);
            check(Heat.closing(from,goal)==null, "do not project fire through a stone cover");
            blocks.remove(CombatScenarioTest.cell(10,64,side));
            blocks.remove(CombatScenarioTest.cell(10,63,0));
            check(Heat.closing(from,goal)==null, "no ignition warning along an unbroken stone bank");
            blocks.put(CombatScenarioTest.cell(10,63,0),Material.RED_WOOL);
            blocks.remove(CombatScenarioTest.cell(10,63,side));
        }
        blocks.remove(CombatScenarioTest.cell(10,63,0));
        movingHeat(q,from,goal);
        var ledge=from.clone().add(.25,0,0);
        var far=ledge.clone().add(3,0,0);
        check(Crossing.forwardLip(q.c,ledge,far,12)!=null
            && Crossing.forwardLip(q.c,ledge,ledge.clone().add(2,0,0),12)==null,
            "take a later stride on the same long-gap takeoff only");
        blocks.put(CombatScenarioTest.cell(5,66,0),Material.STONE);
        q.tick();
        check(Crossing.forwardLip(q.c,ledge,far,12)==null,"never pass through a mid-gap roof");
        blocks.remove(CombatScenarioTest.cell(5,66,0));
        blocks.put(CombatScenarioTest.cell(5,63,0),Material.MAGMA_BLOCK);
        blocks.put(CombatScenarioTest.cell(6,63,0),Material.MAGMA_BLOCK);
        q.tick();
        var jump=ObstacleJump.plan(q.c,from,goal,1,0,12);
        check(jump!=null && jump.ticks()==12 && jump.landing().getX()>7.4
            && jump.landing().getX()<=7.8,"flight across two blocks of magma");
        check(new RouteGround(q.c,from,false,closing).at(ledge)==null,
            "bank detours leave clearance at a second hot edge");
        check(new RouteGround(q.c,from,false,closing).at(ledge.clone().subtract(1,0,0))!=null,
            "dry shoulder outside the magma margin stays available");
        animal.target=q.lane.walker.entity;
        check(ObstacleJump.plan(q.c,from,goal,1,0,12)==null,"no obstacle jump in PvP");
        animal.target=null;
        blocks.put(CombatScenarioTest.cell(5,66,0),Material.STONE);
        q.tick();
        check(ObstacleJump.plan(q.c,from,goal,1,0,12)==null,"low roof at the apex");
        blocks.remove(CombatScenarioTest.cell(5,66,0));
        blocks.put(CombatScenarioTest.cell(4,65,0),Material.STONE);
        q.tick();
        check(ObstacleJump.plan(q.c,from,goal,1,0,12)==null,"the first vertical step also needs headroom");
        blocks.remove(CombatScenarioTest.cell(4,65,0));
        blocks.put(CombatScenarioTest.cell(7,64,0),Material.WITHER_ROSE);
        q.tick();
        check(ObstacleJump.plan(q.c,from,goal,1,0,12)==null,"no withering landing after weak ground");
        blocks.remove(CombatScenarioTest.cell(7,64,0));
        for (var danger : List.of(Material.LAVA,Material.FIRE,Material.SOUL_FIRE,Material.LAVA_CAULDRON)) {
            blocks.put(CombatScenarioTest.cell(6,64,0),danger);
            q.tick();
            check(ObstacleJump.plan(q.c,from,goal,1,0,12)==null,"no leap across "+danger);
        }
        blocks.remove(CombatScenarioTest.cell(6,64,0));
        blocks.put(CombatScenarioTest.cell(8,63,0),Material.AIR);
        q.tick();
        check(ObstacleJump.plan(q.c,from,goal,1,0,12)==null,"landing needs supported stopping room");
    }

    private static void movingHeat(Queries q, Location from, Location goal) {
        var blocks=q.lane.stage.game.blocks;
        var levels=q.lane.stage.game.levels;
        check(Heat.fuel(Material.LEAF_LITTER) && !Heat.fuel(Material.STONE),"fire in leaf litter");
        blocks.put(CombatScenarioTest.cell(6,64,0),Material.FIRE);
        Vector stride=new Vector(.16,0,0);
        check(Heat.spreadAhead(q.c,from,stride)==null,"stone on the approach does not carry fire");
        blocks.put(CombatScenarioTest.cell(5,64,0),Material.LEAF_LITTER);
        var warning=Heat.spreadAhead(q.c,from,stride);
        check(warning!=null && warning.from().getBlockX()==6 && warning.kind()==Hazards.Kind.HEAT,
            "warn before the next patch of litter ignites");
        check(Heat.spreadAhead(q.c,from,new Vector(-.16,0,0))==null
            && Heat.spreadAhead(q.c,from,new Vector(0,0,.16))==null
            && Heat.spreadAhead(q.c,from,new Vector())==null,"keep the retreat and parallel lane open");
        blocks.put(CombatScenarioTest.cell(6,64,0),Material.SOUL_FIRE);
        check(Heat.spreadAhead(q.c,from,stride)==null,"soul fire still needs the direct check, not a spread prediction");
        blocks.remove(CombatScenarioTest.cell(5,64,0));
        var lavaAhead=CombatScenarioTest.cell(6,64,0);
        blocks.put(lavaAhead,Material.LAVA);
        var initial=Heat.spreadAhead(q.c,from,stride);
        check(initial!=null && initial.from().getBlockX()==6 && initial.radius()==Hazards.heatRadius(Material.LAVA),
            "a walk chosen before a pour must turn before the first flow event");
        q.c.retreating=true;
        check(Heat.spreadAhead(q.c,from,stride)==null,"a possible spill alone should not redirect an active retreat");
        q.c.retreating=false;
        q.c.escape=goal;
        check(Heat.spreadAhead(q.c,from,stride)==null,"do not replace an existing escape with a predicted spill");
        q.c.escape=null;
        check(Heat.spreadAhead(q.c,from,new Vector(-.16,0,0))==null && Heat.spreadAhead(q.c,from,new Vector(0,0,.16))==null,
            "a covered side or receding source should not stop dry parallel travel");
        blocks.put(CombatScenarioTest.cell(5,64,0),Material.STONE);
        check(Heat.spreadAhead(q.c,from,stride)==null,"a wall blocks the first spill");
        blocks.remove(CombatScenarioTest.cell(5,64,0));
        levels.put(lavaAhead,6);
        check(Heat.spreadAhead(q.c,from,stride)==null,"do not extrapolate a settled fringe");
        levels.remove(lavaAhead);
        blocks.remove(lavaAhead);
        var shoulder=from.clone().add(.25,0,0);
        var walker=q.lane.stage.wolf();
        var oldRoute=walker.route;
        for (int side : new int[]{-1,1}) {
            var source=CombatScenarioTest.cell(6,64,side);
            blocks.put(source,Material.LAVA);
            walker.route=List.of();
            check(Heat.spreadAhead(q.c,shoulder,stride)==null,"do not project an ended walk past its stop");
            walker.route=List.of(goal);
            var warningSide=Heat.spreadAhead(q.c,shoulder,stride);
            check(warningSide!=null && warningSide.from().getBlockZ()==side,
                "the lane next to a fresh source can fill on the first fluid tick");
            check(Heat.spreadAhead(q.c,shoulder.clone().add(0,.9,0),new Vector(.16,.2,0))==null,
                "the last part of a high step leaves the lower row behind");
            blocks.put(lavaAhead,Material.STONE);
            check(Heat.spreadAhead(q.c,shoulder,stride)==null,"a solid bank blocks side flow");
            blocks.remove(lavaAhead);
            levels.put(source,5);
            check(Heat.spreadAhead(q.c,shoulder,stride)==null,"parallel travel past the edge of a flow");
            levels.remove(source);
            blocks.remove(source);
        }
        walker.route=oldRoute;
        blocks.put(CombatScenarioTest.cell(2,64,0),Material.LAVA);
        check(Heat.spreadAhead(q.c,from,new Vector(-.11,0,0))!=null,"the opposite approach also sees the leading edge");
        blocks.remove(CombatScenarioTest.cell(2,64,0));
        Location high=from.clone().add(0,1.1,0);
        blocks.put(CombatScenarioTest.cell(4,64,0),Material.FIRE);
        check(Heat.belowFlight(high,.34,.85) && !Heat.belowFlight(from,.34,.85),"clear a flame only above its full height");
        blocks.put(CombatScenarioTest.cell(3,65,0),Material.LAVA);
        check(!Heat.belowFlight(high,.34,.85),"a raised side flow can still touch the paws");
        blocks.remove(CombatScenarioTest.cell(4,64,0));
        blocks.remove(CombatScenarioTest.cell(3,65,0));
        Location downhill=goal.clone().subtract(0,4,0);
        blocks.put(CombatScenarioTest.cell(10,61,0),Material.LAVA);
        check(Heat.closing(from,downhill)==null,"a pool under intact rock is not an exposed bank");
        for (int y=62; y<=63; y++) blocks.put(CombatScenarioTest.cell(10,y,0),Material.AIR);
        var bank=Heat.closing(from,downhill);
        check(bank!=null && bank.covers(10,61,0) && !bank.covers(10,64,0),
            "a descending approach measures the front at its own elevation");
        blocks.put(CombatScenarioTest.cell(9,64,1),Material.LAVA);
        var both=Heat.closing(from,downhill);
        check(both!=null && both.covers(9,64,1) && both.covers(10,61,0) && !both.covers(10,66,0),
            "a lower source cannot hide the upper rim of a cascade");
        blocks.remove(CombatScenarioTest.cell(9,64,1));
        for (int y=61; y<=63; y++) blocks.remove(CombatScenarioTest.cell(10,y,0));

        var world=from.getWorld();
        blocks.put(CombatScenarioTest.cell(10,64,1),Material.LAVA);
        blocks.put(CombatScenarioTest.cell(10,63,1),Material.LAVA);
        var stream=new Hazards.Zone(Hazards.Kind.HEAT,new Vector(10.5,64.5,1.5),new Vector(),
            Hazards.heatRadius(Material.LAVA),0);
        var shot=new Hazards.Zone(Hazards.Kind.SHOT,new Vector(10.5,64.5,1.5),new Vector(1,0,0),1,3);
        var warnings=List.of(stream,shot);
        levels.put(CombatScenarioTest.cell(10,63,1),8);
        blocks.put(CombatScenarioTest.cell(10,62,1),Material.AIR);
        check(Heat.besideFall(from,warnings)==warnings,"lava source always keeps its full alert");
        levels.put(CombatScenarioTest.cell(10,64,1),3);
        var aside=Heat.besideFall(from,warnings);
        check(aside.get(0).radius()==1.35 && aside.get(1)==shot && warnings.get(0).radius()==2.65,
            "flow drains into a shaft without changing the shared alerts");
        blocks.remove(CombatScenarioTest.cell(10,62,1));
        check(Heat.besideFall(from,warnings)==warnings,"short fall onto solid rock can spread sideways");
        blocks.put(CombatScenarioTest.cell(10,63,1),Material.AIR);
        check(!Heat.draining(world.getBlockAt(10,64,1)),"one empty cell is not an open shaft");
        blocks.put(CombatScenarioTest.cell(10,62,1),Material.AIR);
        check(Heat.draining(world.getBlockAt(10,64,1)),"a fresh flow above an open shaft");
        blocks.put(CombatScenarioTest.cell(10,63,1),Material.LAVA);
        blocks.put(CombatScenarioTest.cell(10,62,1),Material.LAVA);
        levels.put(CombatScenarioTest.cell(10,62,1),12);
        check(Heat.draining(world.getBlockAt(10,64,1)),"a continuous falling column drains");
        blocks.put(CombatScenarioTest.cell(9,64,1),Material.LAVA);
        var source=world.getBlockAt(9,64,1);
        check(Heat.outlet(source,from) && !Heat.outlet(source,goal),"the column must drain away from the approach");
        blocks.put(CombatScenarioTest.cell(9,64,0),Material.LAVA);
        check(!Heat.outlet(source,from),"a second lateral flow overrides the draining side");
        blocks.remove(CombatScenarioTest.cell(9,64,0));
        blocks.remove(CombatScenarioTest.cell(9,64,1));
        levels.put(CombatScenarioTest.cell(10,63,1),6);
        check(!Heat.draining(world.getBlockAt(10,64,1)),"a horizontal bend can still advance");
        for (int y=62; y<=64; y++) {
            blocks.remove(CombatScenarioTest.cell(10,y,1));
            levels.remove(CombatScenarioTest.cell(10,y,1));
        }

        Hazards fresh=new Hazards();
        fresh.tick(100);
        var across=new Location(world,15.5,64,.5);
        blocks.put(CombatScenarioTest.cell(20,64,0),Material.LAVA);
        check(!fresh.advancingLava(across),"a settled pool does not hurry a waiting wolf");
        blocks.put(CombatScenarioTest.cell(21,64,0),Material.LAVA);
        fresh.flow(new org.bukkit.event.block.BlockFromToEvent(world.getBlockAt(21,64,0),BlockFace.WEST));
        blocks.remove(CombatScenarioTest.cell(21,64,0));
        check(fresh.advancingLava(across) && fresh.changingHeat(goal),
            "new lava reaches across the chunk border and the alert bucket");
        check(!fresh.advancingLava(across.clone().add(0,3,0)),"floor separation limits the warning");
        blocks.remove(CombatScenarioTest.cell(20,64,0));
        check(!fresh.advancingLava(across),"do not hurry after a flow has been removed");
        blocks.put(CombatScenarioTest.cell(20,64,0),Material.LAVA);
        fresh.tick(180);
        check(!fresh.advancingLava(across) && !fresh.changingHeat(goal),"expires after four seconds");
        blocks.remove(CombatScenarioTest.cell(20,64,0));
    }

    private static void routeQuota() throws Exception {
        Queries q = new Queries();
        var app = q.app;
        check(app.cfg.routeSearch, "old configurations enable the dry terrain planner");
        var config = CombatScenarioTest.emptyConfig();
        config.set("movement.route-search",false);
        var legacy = new Settings(config);
        check(!legacy.routeSearch && legacy.jump && legacy.enhancedFollowPathfinding,
            "disabling the new survey must preserve previous jump and follow settings");
        for (int paths : new int[]{1,3,4,5,6,14,80}) for (int scans : new int[]{0,1,4,5,6,24}) {
            int slice = TrailFang.routeAllowance(paths,scans);
            int admitted = Math.min(6,scans>0 ? Math.min(paths,scans) : paths);
            check(slice>=48 && slice<=72 && admitted*slice<=288,"server expansion cap");
        }
        q.tick();
        app.paths = app.cfg.pathBudget;
        check(!app.reserveRouteSlice() && CollisionPlane.scansThisTick()==0,
            "a full path budget must not consume a local scan");
        app.paths = 0;
        for (int i=0; i<6; i++) check(app.reserveRouteSlice(), "unexpected throttle "+i);
        check(!app.reserveRouteSlice() && app.paths==6 && CollisionPlane.scansThisTick()==6,
            "more than six slices in one tick");
        q.tick();
        app.paths = 0;
        check(app.reserveRouteSlice(), "a new tick restores the slice allowance");
        check(app.cfg.maxLocalScansPerTick > 0, "test requires the normal scan budget");
        for (int i=1; i<app.cfg.maxLocalScansPerTick; i++) check(CollisionPlane.reserveLocalScan(app), "scan "+i);
        check(!app.reserveRouteSlice() && app.paths==1, "scan throttle spent a path");
        q.tick();
        app.paths = 0;
        check(app.reserveRouteSlice(), "a delayed search can resume");
    }

    private static void budget() throws Exception {
        Queries q = new Queries();
        q.addWall();
        var map = q.app.terrain.route(q.start, q.end, q.app.time).map();
        var paused = q.find(1);
        check(paused.deferred() && paused.path() == null, "wait for another slot");
        check(q.app.terrain.size() == 1 && q.xs.equals(List.of(14.5)), "depleted budget rejected a valid map");
        q.tick();
        var other = q.app.terrain.route(q.start.clone().add(1,0,0), q.end, q.app.time);
        check(other != null && other.map() == map, "a second wolf still has the same map");
        var shorter = q.find(1);
        check(shorter.partial() && !shorter.deferred() && shorter.path().canReachFinalPoint()
            && q.xs.equals(List.of(14.5,9.5)), "resume with seven steps " + q.xs);

        Queries two = new Queries();
        two.addWall();
        var immediate = two.find(2);
        check(immediate.partial() && two.xs.equals(q.xs), "two slots reach the same waypoint immediately");

        Queries failed = new Queries();
        for (int z=-8; z<=8; z++) for (int x : new int[]{17,30}) failed.lane.wall(x,z);
        for (int x=17; x<=30; x++) for (int z : new int[]{-8,8}) failed.lane.wall(x,z);
        check(failed.find(1).deferred() && failed.xs.equals(List.of(24.5)), "direct path used its single slot");
        failed.tick();
        check(failed.find(1).partial() && failed.xs.equals(List.of(24.5,14.5)), "ordinary fallback resumed");
        System.out.println("Slots 1+1 and 2  " + q.xs + "  ordinary fallback  " + failed.xs);
    }

    private static void unsupported() throws Exception {
        Queries q = new Queries();
        Location air = q.end.clone().add(0,6,0);
        check(TerrainMap.from(air,1) == null, "no map without a start");
        TerrainMaps maps = new TerrainMaps();
        for (int i = 0; i < 4; i++) maps.ask(q.start, air, 1);
        if (ManagementFactory.getThreadMXBean() instanceof com.sun.management.ThreadMXBean bean
            && bean.isThreadAllocatedMemorySupported() && bean.isThreadAllocatedMemoryEnabled()) {
            long thread = Thread.currentThread().threadId();
            long start = bean.getThreadAllocatedBytes(thread);
            for (int i = 0; i < 16; i++) maps.ask(q.start, air, 1);
            long bytes = bean.getThreadAllocatedBytes(thread) - start;
            System.out.println("Unsupported root, 16 same-tick requests after warmup, allocated bytes " + bytes);
            check(bytes < 1_000_000, "allocated map arrays for an unsupported destination");
            start = bean.getThreadAllocatedBytes(thread);
            for (int i = 0; i < 16; i++) maps.ask(q.start, air, i + 2);
            bytes = bean.getThreadAllocatedBytes(thread) - start;
            System.out.println("Unsupported root, 16 distinct ticks, allocated bytes " + bytes);
            check(bytes < 3_000_000, "preflight failed to reject unsupported destinations");
        }
        check(maps.size() == 0, "no entries for a floating target");
        q.lane.stage.game.blocks.put(CombatScenarioTest.cell(24,69,0), Material.STONE);
        maps.ask(q.start, air, 18);
        check(maps.size() == 1, "new support immediately usable next tick");
        Location water = air.clone().add(4,0,0);
        q.lane.stage.game.blocks.put(CombatScenarioTest.cell(28,70,0), Material.WATER);
        check(TerrainMap.from(water,20) != null, "water surface is a valid start");
        q.lane.stage.game.blocks.put(CombatScenarioTest.cell(28,71,0), Material.WATER);
        q.lane.stage.game.blocks.put(CombatScenarioTest.cell(28,72,0), Material.WATER);
        check(TerrainMap.from(water,21) == null, "no start in deep water without air");
    }

    private static void returnsAndHazards() {
        var swim=new Disengage();
        check(!swim.veer(10,2.6,3) && !swim.veer(23,2.7,3), "measure the swimming gap first");
        check(swim.veer(24,2.7,3), "an equally fast pursuer calls for a side exit");
        check(!swim.veer(38,3.27,3), "a working retreat needs no turn");
        check(!swim.veer(60,2.8,3), "do not join separate sightings");
        check(swim.veer(74,2.9,3) && !swim.veer(75,4.8,3), "turn only inside the danger band");
        swim.clear();
        check(!swim.veer(80,2.9,3), "a new exchange starts without a side preference");

        check(!Hazards.cartDanger(false,false,new Vector(),0), "an idle TNT cart is not a burning fuse");
        check(!Hazards.cartDanger(false,false,new Vector(.05,0,.04),0), "slow rail drift");
        check(Hazards.cartDanger(true,false,new Vector(),0), "lit fuse");
        check(Hazards.cartDanger(false,true,new Vector(),0), "fire and lava");
        check(Hazards.cartDanger(false,false,new Vector(.08,0,.06),0), "horizontal impact speed");
        check(Hazards.cartDanger(false,false,new Vector(0,-.25,0),1), "falling cart");
        check(Hazards.cartDanger(false,false,new Vector(),3), "just before impact");

        double lead=BridgeBend.limit(2.55,4.6,.3,0);
        check(lead<0 && Math.hypot(2.55,lead+.3)>=4.5999, "the sword reaches across a bend");
        check(BridgeBend.limit(2.55,4.6,.3,2)<lead-3, "leave room to retreat past two packmates");
        check(Math.abs(BridgeBend.limit(7,4.6,0,0)-2.4)<1.e-6, "a long first arm needs no detour");
    }

    private static void movingHazards() {
        check(Mechanisms.memory(0) == 14 && Mechanisms.memory(1) == 14, "a lone stroke expires");
        check(Mechanisms.memory(8) == 20 && Mechanisms.memory(20) == 40, "wait through the next stroke");
        check(Mechanisms.memory(31) == 14, "two isolated events do not create a permanent barrier");
        var role = new Pack.Role();
        role.checked = 12;
        check(!role.expired(112) && role.expired(113), "normal pack memory");
        role.scorchedUntil = 192;
        check(!role.expired(180) && role.expired(193), "a pause at a lava choke outlasts a formation");
        var blade = new BoundingBox(0, 0, 0, 1, 1, 1);
        var left = new Location(null, -.5, .5, .5);
        var right = new Location(null, 1.5, .5, .5);
        var in = new Location(null, .25, .5, .5);
        check(Mechanisms.crosses(blade, left, right), "no long shortcut through the swept volume");
        check(Mechanisms.crosses(blade, left, in), "endpoint inside a stroke");
        check(!Mechanisms.crosses(blade, in, left), "allow walking back out of the edge");
        check(Mechanisms.crosses(blade, in, right), "no exit through the far side");
        check(!Mechanisms.crosses(blade, left.clone().add(0, 1, 0), right.clone().add(0, 1, 0)),
              "an unrelated floor stays open");
        check(Mechanisms.seals(BlockFace.NORTH, BlockFace.WEST, Door.Hinge.LEFT), "left hinge meets plate");
        check(!Mechanisms.seals(BlockFace.NORTH, BlockFace.WEST, Door.Hinge.RIGHT), "open away from plate");
        check(Mechanisms.seals(BlockFace.NORTH, BlockFace.EAST, Door.Hinge.RIGHT), "mirrored enclosure");
        var offset = new Vector(5, 0, 0);
        var path = new Vector(-12, 0, 0);
        check(CartWatch.closing(offset, path, 3.6), "crossing an unlit stack");
        check(!CartWatch.closing(offset, new Vector(-1, 0, 0), 3.6), "short of the stack");
        check(!CartWatch.closing(offset, new Vector(0, 0, 5), 3.6), "passing alongside");
        check(!CartWatch.closing(offset, new Vector(), 3.6), "standing still");
        check(offset.getX() == 5 && path.getX() == -12, "inputs unchanged");
        check(BlastExit.shared(.2) > BlastExit.shared(1.5) && BlastExit.shared(2.2) == 0,
              "only overlapping escape routes lose priority");
        check(Disengage.window(13, 5, .72, .25, false), "time left for one short step after landing");
        check(!Disengage.window(13, 10, .72, .25, false), "not enough time");
        check(!Disengage.window(13, 5, .72, -.05, false), "the player broke off the chase");
        check(!Disengage.window(13, 5, .85, .25, false), "never span the full reach gap");
        check(!Disengage.window(35, 5, .5, .25, false), "separate hits are not a combo");
    }

    private static void cornersAndCarts() {
        check(WallExit.trapped(10, -1, -1), "west and north block retreat");
        check(WallExit.trapped(5, 1, 1), "mirror the direction of the push");
        check(!WallExit.trapped(10, 1, 1), "two walls on the player's side leave an exit");
        check(!WallExit.trapped(3, 1, 1) && !WallExit.trapped(12, -1, -1), "parallel walls");
        check(Enclosure.closing(0, 4, 7), "a new third wall");
        check(!Enclosure.closing(0, 4, 3) && !Enclosure.closing(0, 2, 3), "no pen in an open lane");
        check(Disengage.window(13, 5, .72, 0, true), "counter a stationary player only if pinned");
        check(!Disengage.window(13, 5, .72, 0, false), "no stationary rush on open ground");
        check(!Disengage.window(13, 10, .72, 0, true), "a corner cannot extend the bite window");
        check(!Disengage.window(13, 5, .72, -.05, true), "do not chase out of a corner");
        check(CartWatch.rearBuffer(1.4, true) == 2.62, "leave a minimum buffer at a shield");
        check(Math.abs(CartWatch.rearBuffer(2.5, true) - 3.66) < 1.e-6, "widen with the gap");
        check(CartWatch.rearBuffer(4, true) == 3.72 && CartWatch.rearBuffer(1.4, false) == 3.72,
                "keep the full buffer at a distance or without a shield");
        var from = new Vector(5, 0, 0);
        var step = new Vector(-2.36, 0, 0);
        check(!CartWatch.closing(from, step, 2.62), "the bite alone would fit");
        check(CartWatch.closing(from, step.multiply(1.15), 2.31), "reject a short stop at the rail");
    }

    private static void progressAndOpenings() {
        var movement = new MoveProgress();
        var pos = new Location(null, .30, 80, .30);
        for (int i=0;i<=10;i++) {
            pos.setY(80 + Math.sin(i*.31));
            movement.sample(pos,i,i==0 || i==10);
        }
        check(movement.stuck(10,10), "rising and landing at the same lip is not escape");
        pos.setX(1.0);
        movement.sample(pos,11,true);
        check(!movement.stuck(11,10), "snapshot is independent of a reused mutable position");
        check(!MoveProgress.moved(.40,.40) && MoveProgress.moved(.45,.45), "measure diagonal displacement");
        movement.sample(pos,40,true);
        check(!movement.stuck(40,10), "a new observation cannot inherit an old stall");
        movement.sample(pos,39,true);
        check(!movement.stuck(39,2) && !movement.stuck(45,2), "rewind and stale progress");
        movement.reset();
        check(!movement.stuck(39,0), "release the observation when idle");
        for (int tick=0;tick<=12;tick++) {
            pos.setY(tick==0 ? 80 : tick>=11 ? 81 : 80+Math.sin(tick*.17)*1.25);
            movement.sample(pos,tick,tick==0 || tick>=11);
        }
        check(!movement.stuck(12,10), "a new top after a vertical jump gives the wolf time to cross");
        for (int tick=13;tick<=21;tick++) movement.sample(pos,tick,true);
        check(movement.stuck(21,10), "a genuine stall on the new support still counts");
        pos.setY(80);
        movement.sample(pos,22,true);
        check(!movement.stuck(22,10), "a dry step down changes the support");
        for(int tick=23;tick<=34;tick++) {
            pos.setY(80+.1*(tick%2));
            movement.sample(pos,tick,true);
        }
        check(movement.stuck(34,10), "minor footing noise cannot keep resetting progress");

        var duel = new Duel();
        var here = new Location(null, 0, 80, 0);
        var enemy = new Location(null, 3, 80, 0);
        duel.observe(enemy,10,true);
        duel.observe(enemy.add(.24,0,0),12,true);
        check(duel.openingRate(here,enemy,12)==0, "one step is not a retreat");
        duel.observe(enemy.add(.24,0,0),14,true);
        check(Math.abs(duel.openingRate(here,enemy,15)-.12)<1e-6, "radial retreat in blocks per tick");
        check(duel.openingRate(enemy.clone().add(0,0,3),enemy,15)==0, "strafe is not retreat");
        check(duel.openingRate(enemy.clone().add(3,0,0),enemy,15)<0, "opponent closing on another shoulder");
        check(duel.openingRate(here,enemy,17)==0, "do not extrapolate through missing observations");
        duel.rememberRetreat(14);
        duel.observe(enemy,16,true);
        check(duel.recentRetreat(16), "one short pause while still visible");
        duel.observe(enemy,17,false);
        duel.observe(enemy,18,true);
        check(!duel.recentRetreat(18), "a wall invalidates the remembered step");
        duel.rememberRetreat(18);
        duel.observe(enemy.add(4,0,0),20,true);
        check(!duel.recentRetreat(20) && duel.openingRate(here,enemy,20)==0, "reject displaced samples");
        check(BiteWindow.tooSlow(2.85,1.65,.12,0,false,false,Pace.GRASS), "sword recovers before contact");
        check(BiteWindow.tooSlow(2.85,1.65,.12,0,true,false,Pace.GRASS), "even a fresh axe recovers before a long approach");
        check(!BiteWindow.tooSlow(2.75,1.65,.12,0,true,false,Pace.GRASS), "a fresh axe leaves time over a shorter gap");
        check(!BiteWindow.tooSlow(2.85,1.65,.12,0,true,false,Pace.progress(1.07)), "enchantments count in the crossing estimate");
        check(!BiteWindow.tooSlow(1.65,1.65,.19,90,false,false,Pace.GRASS), "never suppress a reachable bite");
        check(!BiteWindow.tooSlow(2.2,1.65,.10,90,false,true,Pace.GRASS), "short opening after a miss");
        check(BiteWindow.tooSlow(2.8,1.65,.23,90,false,true,Pace.GRASS), "a miss does not permit an endless chase");
        check(!BiteWindow.tooSlow(2.8,1.65,0,90,false,false,Pace.GRASS), "stationary stance uses the usual rules");

        var body = new BoundingBox(0,80,0,.6,80.85,.6);
        var falling = new BoundingBox(.59,83,.2,1.57,83.98,1.18);
        check(FallingAnvil.below(body,falling), "even a grazing anvil matters");
        check(!FallingAnvil.below(body,falling.clone().shift(.02,0,0)), "adjacent fall is not overhead");
        check(!FallingAnvil.below(body,falling.clone().shift(0,-4,0)), "block has passed the wolf");
    }

    private static void learningBoundary() throws Exception {
        Lane lane = new Lane(Way.OPEN, 6.5, 1.5).enemy(11.5, .5);
        var stage = lane.stage;
        Companion leader = stage.pet(), other = stage.pack.get(1);
        var a = stage.wolf();
        var b = stage.wolves.get(1);
        Player p = (Player) lane.walker.entity;
        var squad = java.util.Set.of(RushTrial.TAG, RushPolicy.TAG, RushFormation.TAG);
        a.target = b.target = p;
        check(!Rally.trained(leader), "ordinary guards do not run the sparring policy");
        a.tags = java.util.Set.of(RushTrial.TAG);
        check(!Rally.trained(leader), "raw charge does not use recovery learning");
        a.tags = java.util.Set.of(RushPolicy.TAG);
        check(!Rally.trained(leader), "one leftover tag cannot enable training");
        a.tags = squad;
        check(Rally.trained(leader), "explicitly opted-in fighter");
        check(!Rally.teammate(leader, other, p), "do not commandeer an ordinary wolf");
        b.tags = java.util.Set.of(RushTrial.TAG, RushPolicy.TAG);
        check(!Rally.teammate(leader, other, p), "other solo trials stay independent");
        b.tags = squad;
        check(Rally.teammate(leader, other, p), "visible active packmate on the same target");
        b.sitting = true;
        check(!Rally.teammate(leader, other, p), "sitting order comes first");
        b.sitting = false;
        b.target = null;
        check(!Rally.teammate(leader, other, p), "stopped pursuit cancels support");
        b.target = p;
        other.sitHome = b.at.clone();
        check(!Rally.teammate(leader, other, p), "home and roaming groups stay separate");
        other.sitHome = null;
        other.returningToOwner = true;
        check(!Rally.teammate(leader, other, p), "recall cancels support");
        other.returningToOwner = false;
        var used = new java.util.BitSet();
        for (int i=0; i<Rally.STATES; i++) {
            int key = Rally.context(i/8, (i&4)!=0, (i&2)!=0, (i&1)!=0);
            int action = Rally.choose(a.uuid, key);
            check(!used.get(key) && action>=0 && action<Rally.ACTIONS, "distinct valid rally state " + key);
            used.set(key);
        }
        var s = Pack.state(leader);
        s.foe = p.getUniqueId();
        var route = new RallyStep(a.at.clone().add(-1.5,0,0), null, RallyStep.RETURN);
        check(route.safe(leader,s,p,a.at,lane.walker.at), "checked dry route");
        var unsafe = new RallyStep(a.at.clone().add(2.4,0,0), null, RallyStep.RETURN);
        check(!unsafe.safe(leader,s,p,a.at,lane.walker.at), "a reunion is no excuse to cross a blade");
        stage.game.blocks.put(CombatScenarioTest.cell(5,64,0), Material.STONE);
        check(!route.safe(leader,s,p,a.at,lane.walker.at), "a new obstruction cancels a decision");
    }

    private static void postFootwork() throws Exception {
        Lane lane = new Lane(Way.OPEN, 6.5).enemy(11.5, .5);
        var c = lane.stage.pet();
        var wolf = lane.stage.wolf();
        c.sitHome = wolf.at.clone();
        check(!RushTrial.active(c), "a post guard keeps to ordinary combat by default");
        var config = CombatScenarioTest.emptyConfig();
        config.set("combat.post-footwork", true);
        c.app.cfg = new Settings(config);
        check(RushTrial.active(c), "an opted-in post guard may use the learned steps");
        check(!Rally.trained(c), "a post guard never runs the sparring recovery");
        c.sitHome = null;
        check(!RushTrial.active(c), "a wolf with its owner keeps to ordinary combat");
        wolf.tags = java.util.Set.of(RushTrial.TAG);
        check(RushTrial.active(c), "sparring tags still work on their own");
    }

    private static void streamSeam() throws Exception {
        Lane lane = new Lane(Way.OPEN, 6.5).enemy(11.5, .5);
        var stage = lane.stage;
        Companion c = stage.pet();
        var at = stage.wolf().at.clone();
        at.setX(6.12);
        var water = CombatScenarioTest.cell(5,64,0);
        var below = CombatScenarioTest.cell(5,63,0);
        check(!WallExit.shore(c,at), "a dry threshold needs the dry surface check");
        stage.game.blocks.put(water, Material.WATER);
        for (int level : new int[]{0, 1, 7, 8, 15}) {
            stage.game.levels.put(water, level);
            check(WallExit.shore(c,at)==(level>0 && level<8), "stream edge, water level " + level);
        }
        stage.game.levels.put(water, 4);
        for (var block : new Material[]{Material.AIR, Material.WATER, Material.LAVA, Material.MAGMA_BLOCK}) {
            stage.game.blocks.put(below, block);
            check(!WallExit.shore(c,at), "an unsafe riverbed cancels the step: " + block);
        }
        stage.game.blocks.put(below, Material.STONE);
        stage.game.blocks.put(CombatScenarioTest.cell(6,65,0), Material.STONE);
        check(!WallExit.shore(c,at), "low overhang on the dry side");
        stage.game.blocks.put(CombatScenarioTest.cell(6,65,0), Material.AIR);
        stage.game.blocks.put(CombatScenarioTest.cell(6,63,1), Material.AIR);
        at.setZ(.87);
        check(!WallExit.shore(c,at), "the corner under a single paw still matters");
    }

    private static void shallows() throws Exception {
        Lane lane = new Lane(Way.OPEN, 6.5).enemy(11.5, .5);
        var stage = lane.stage;
        var c = stage.pet();
        var state = Pack.state(c);
        Player p = (Player)lane.walker.entity;
        stage.wolf().target = p;
        state.foe = p.getUniqueId();
        var a = stage.wolf().at;
        var b = lane.walker.at;
        b.setYaw(-90);
        var end = b.clone().subtract(1.12,0,0);
        for (int x=9; x<=12; x++) {
            long cell=CombatScenarioTest.cell(x,64,0);
            stage.game.blocks.put(cell,Material.WATER);
            stage.game.levels.put(cell, 6);
        }
        for(int i=0;i<42;i++)c.resolve.tick(c,++c.app.time);
        long t=c.app.time;
        check(SwimChase.ford(c,state,p,a,b,end,t), "turn and cross a supported thin current");
        b.setYaw(90);
        check(!SwimChase.ford(c,state,p,a,b,end,t), "the player turning back cancels the stroke immediately");
        b.setYaw(-90);
        var history=state.enemy(state.foe);
        history.direct=t;
        check(!SwimChase.ford(c,state,p,a,b,end,t), "a recent direct hit vetoes a ford");
        history.direct=-9999;
        long cell=CombatScenarioTest.cell(9,64,0);
        for(int level : new int[]{0,8,15}) {
            stage.game.levels.put(cell,level);
            check(!SwimChase.ford(c,state,p,a,b,end,t), "no sources or falling water along a ford " + level);
        }
        stage.game.levels.put(cell,6);
        long support=CombatScenarioTest.cell(9,63,0);
        for (var below : new Material[]{Material.AIR,Material.LAVA,Material.MAGMA_BLOCK,Material.WATER}) {
            stage.game.blocks.put(support,below);
            check(!SwimChase.ford(c,state,p,a,b,end,t), "no broken or unsafe ford bed " + below);
        }
        stage.game.blocks.put(support,Material.STONE);
        stage.game.blocks.put(CombatScenarioTest.cell(9,65,0), Material.STONE);
        check(!SwimChase.ford(c,state,p,a,b,end,t), "a blocked head cancels the whole crossing");
        stage.game.blocks.put(CombatScenarioTest.cell(9,65,0), Material.AIR);
        check(SwimChase.ford(c,state,p,a,b,end,t), "recheck the changed crossing");
        check(!SwimChase.ford(c,state,p,a,b,b.clone().add(.8,0,0),t), "no shortcut through the player");
        check(!SwimChase.ford(c,state,p,a,b,b.clone().add(-2.4,0,0),t), "end in real bite range");
    }

    private static void lookoutSteps() throws Exception {
        Lane lane = new Lane(Way.OPEN, 6.5).enemy(11.5, .5);
        var stage = lane.stage;
        var c = stage.pet();
        Player p = (Player)lane.walker.entity;
        var a = stage.wolf().at;
        var sight = lane.walker.at.clone().add(0,4.6,0);
        var next = a.clone().add(1,1,0);
        long t = ++c.app.time;
        long step = CombatScenarioTest.cell(7,64,0);
        check(PvpTrackGoal.lookout(c,p,a,sight,t)==null, "a memory cannot invent a step");
        stage.game.blocks.put(step, Material.STONE);
        var pad=PvpTrackGoal.lookout(c,p,a,sight,++c.app.time);
        check(pad!=null && pad.distanceSquared(next)<.001, "one step above the archer's blind spot");
        long head = CombatScenarioTest.cell(7,65,0);
        stage.game.blocks.put(head,Material.GLASS);
        check(PvpTrackGoal.lookout(c,p,a,sight,++c.app.time)==null, "cancel when glass closes in");
        stage.game.blocks.put(head,Material.AIR);
        var near = sight.clone().subtract(1.1,0,0);
        check(PvpTrackGoal.lookout(c,p,a,near,++c.app.time)==null, "no blind entry into weapon reach");
        for(var obstacle : new Material[]{Material.MAGMA_BLOCK, Material.WATER, Material.LAVA, Material.AIR}){
            stage.game.blocks.put(step,obstacle);
            check(PvpTrackGoal.lookout(c,p,a,sight,++c.app.time)==null, "changed stair: "+obstacle);
        }
        stage.game.blocks.put(step,Material.STONE);
        check(PvpTrackGoal.lookout(c,p,a,sight,++c.app.time)!=null, "return to a clear step");
    }

    public static void main(String[] args) throws Exception {
        learningBoundary();
        postFootwork();
        streamSeam();
        shallows();
        lookoutSteps();
        progressAndOpenings();
        cornersAndCarts();
        movingHazards();
        returnsAndHazards();
        budget();
        unsupported();
        signals();
        slowFloor();
        stairs();
        briefTurn();
        arrows();
        entrance();
        longBridge();
        runDown();
        focus();
        bait();
        RouteSearchTest.verify();
        routeGround();
        terrain();
        routeQuota();
        check(CombatScenarioTest.FAILURES.isEmpty(), "errors during simulation " + CombatScenarioTest.FAILURES);
        System.out.println("PackRouteTest PASSED (" + checks + " checks)");
    }
}
