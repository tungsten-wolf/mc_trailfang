package dev.trailfang;

import java.util.List;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/** Reading an opponent's habit, and the way round to the back of one that walks backwards. */
public final class ForesightTest {
    private static int checks;

    private static void check(boolean passed, String message) {
        checks++;
        if (!passed) throw new AssertionError(message);
    }

    /** An opponent on a line with one wolf that stays three blocks west of it. */
    private static final class Script {
        final Foresight reading = new Foresight();
        double x = 10;
        long now = 1000;

        void run(int ticks, double pace, boolean watching) {
            for (int i = 0; i < ticks; i++) {
                x += pace;
                now++;
                var wolf = new Pack.Role.Member(new UUID(0, 1), new Location(null, x - 3, 64, 0));
                reading.observe(List.of(wolf), new Location(null, x, 64, 0), new Vector(watching ? -1 : 1, 0, 0), now);
            }
        }
    }

    private static void habits() {
        Script s = new Script();
        s.run(40, 0.2, false);
        check(!s.reading.backing(s.now), "running away is not backing");
        s.run(14, 0, true);
        check(!s.reading.brief(s.now), "one turn is no habit");
        s.run(35, 0.2, false);
        s.run(6, 0, true);
        check(s.reading.brief(s.now), "the second turn is expected to be as short as the first");
        s.run(30, 0, true);
        check(!s.reading.brief(s.now), "one that stays longer than before holds the place");
        s.run(35, 0.2, false);
        s.run(8, 0, true);
        check(!s.reading.brief(s.now), "and is not trusted to leave soon the next time");

        Script guard = new Script();
        for (int i = 0; i < 4; i++) {
            guard.run(30, 0, true);
            guard.run(15, 0, false);
        }
        guard.run(5, 0, true);
        check(!guard.reading.brief(guard.now), "looking away without leaving is not hit and run");

        Script back = new Script();
        back.run(8, 0.15, true);
        check(!back.reading.backing(back.now), "a step back is not a habit");
        back.run(12, 0.15, true);
        check(back.reading.backing(back.now), "it backs away with the weapon up");
        check(back.reading.walk().getX() > 0.1, "and the direction is known");
        back.run(5, 0, true);
        check(back.reading.backing(back.now), "a short stop does not end it");
        back.run(30, 0, true);
        check(!back.reading.backing(back.now), "standing does");
        back.run(20, -0.15, true);
        check(!back.reading.backing(back.now), "coming closer is not backing");
        back.run(25, .18, true);
        check(back.reading.backing(back.now), "backing again before cover");
        back.reading.loseSight();
        check(!back.reading.backing(back.now) && back.reading.walk().lengthSquared()==0, "no motion through a wall");
        back.x += 2;
        back.run(6,.18,true);
        check(!back.reading.backing(back.now), "reacquisition starts a new observation");
        back.run(15,.18,true);
        check(back.reading.backing(back.now), "backing resumes with enough fresh evidence");
        back.reading.observe(List.of(), new Location(null,9,64,0), new Vector(1,0,0), ++back.now);
        check(!back.reading.backing(back.now), "an empty group cannot observe a target");
    }

    private static List<Location> way(WolfBehaviorTest.Lane lane, Location from) {
        Location at = lane.walker.at;
        Location eye = at.clone().add(0, 1.62, 0);
        return Ambush.route(lane.stage.pet(), (Player) lane.walker.entity, from, at, at, eye, new Vector(-1, 0, 0), 3);
    }

    private static void routes() throws Exception {
        WolfBehaviorTest.Lane open = new WolfBehaviorTest.Lane(WolfBehaviorTest.Way.OPEN, 6.5, 7.5).enemy(14.5, 0.5);
        Location from = new Location(open.walker.at.getWorld(), 9.5, 64, 2.5);
        List<Location> way = way(open, from);
        check(!way.isEmpty() && way.getLast().getX() > 15, "ends behind the opponent");
        for (Location step : way) {
            double dx = step.getX() - 14.5, dz = step.getZ() - 0.5, d = Math.hypot(dx, dz);
            check(d >= 3.4 || dx > -0.3 * d, "stays out of the sword: " + step);
        }

        // A wall north of the direct line. South is as far, but in view.
        WolfBehaviorTest.Lane wall = new WolfBehaviorTest.Lane(WolfBehaviorTest.Way.OPEN, 6.5, 7.5).enemy(14.5, 0.5);
        for (int x = 7; x <= 12; x++) wall.wall(x, 3);
        CollisionPlane.beginTick(++wall.stage.pet().app.time);
        way = way(wall, new Location(wall.walker.at.getWorld(), 5.5, 64, 1.5));
        int covered = 0;
        for (Location step : way) if (step.getX() > 6 && step.getX() < 13 && step.getZ() > 4) covered++;
        check(covered >= 4, "goes behind the wall: " + way);

        for (WolfBehaviorTest.Way narrow : new WolfBehaviorTest.Way[]{WolfBehaviorTest.Way.HALL, WolfBehaviorTest.Way.BRIDGE}) {
            WolfBehaviorTest.Lane lane = new WolfBehaviorTest.Lane(narrow, 9.5, 8.2).enemy(17.5, 0.5);
            check(way(lane, new Location(lane.walker.at.getWorld(), 9.5, 64, 0.5)).isEmpty(), "no way round in a lane: " + narrow);
        }
    }

    private static void rearBite() throws Exception {
        var wolf = new UUID(0, 11);
        var mate = new UUID(0, 12);
        var at = new Location(null, 2, 64, 6, 0, 0);
        var front = at.clone().add(0,0,1);
        var rear = at.clone().subtract(0,0,1);
        var move = new Ambush();
        var hunter = Ambush.class.getDeclaredField("hunter");
        hunter.setAccessible(true);
        hunter.set(move, wolf);
        move.bite(mate,rear,at,5);
        check(move.active() && !move.join(wolf,5), "only the selected wolf can signal");
        move.bite(wolf,front,at,10);
        check(!move.active() && !move.join(mate,11), "a frontal bite ends the approach without a rear opening");
        hunter.set(move,wolf);
        move.bite(wolf,rear,at,50);
        check(!move.active() && move.join(mate,50) && !move.join(wolf,51), "a real rear bite can free a packmate");
        check(move.join(mate,79) && !move.join(mate,80), "the opening expires");
        move.end(53,0);
        check(!move.join(mate,54), "lost sight or disabling prediction cancels the signal");
    }

    public static void main(String[] args) throws Exception {
        habits();
        routes();
        rearBite();
        System.out.println("ForesightTest PASSED (" + checks + " checks)");
    }
}
