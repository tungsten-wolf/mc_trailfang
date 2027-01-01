package dev.trailfang;

import java.util.List;

/**
 * Checks flight and bites in tunnels, and when packmates push each other. Floors are drawn as text and mobs are numbers.
 * Whether a wolf lives through it needs a server: see tests/paper/cave.
 */
public final class BurrowTest {
    private static int checks;

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError("FAILED: " + what);
        checks++;
    }

    /** '#' wall, '^' room for a wolf only, anything else is free. */
    private static Burrow.Ground map(String... rows) {
        return (x, y, z) -> y != 0 || z < 0 || z >= rows.length || x < 0 || x >= rows[z].length() || rows[z].charAt(x) == '#' ? 0
            : rows[z].charAt(x) == '^' ? 1 : 2;
    }

    private static Burrow.Spot at(int x, int z) { return new Burrow.Spot(x, 0, z); }

    private static Burrow.Hunter zombie(double x, int z, int pause) {
        return new Burrow.Hunter(at((int) x, z), x + .5, z + .5, .117, pause, true);
    }

    private static Burrow.Way find(Burrow.Ground g, Burrow.Spot from, Burrow.Hunter... hunters) {
        return Burrow.find(g, from, .3, List.of(hunters), s -> 0);
    }

    private static void testTight() {
        check(Burrow.tight(map("#########", "#.......#", "#########"), at(4, 1)), "a tunnel is tight");
        check(!Burrow.tight((x, y, z) -> y == 0 ? 2 : 0, at(0, 0)), "open ground is not");
        check(Burrow.tight(map("#####", "#...#", "#...#", "#...#", "#####"), at(2, 2)), "a small room is");
    }

    private static void testWays() {
        var bend = map("##########", "#........#", "########.#", "########.#", "#........#", "#.########", "#........#", "##########");
        Burrow.Way way = find(bend, at(4, 1), zombie(1, 1, 0));
        check(way.goal().z() > 1 && !way.cornered(), "round the bend, out of sight");

        var loop = map("##########", "#........#", "#.######.#", "#........#", "##########");
        way = find(loop, at(4, 1), zombie(7, 1, 0));
        check(way.steps().stream().noneMatch(s -> s.x() == 7 && s.z() == 1), "never through the hunter");

        var dead = map("##########", "#........#", "##########");
        way = find(dead, at(6, 1), zombie(4, 1, 0));
        check(way.goal().x() > 4 && way.cornered() && way.ends(), "a dead end is a dead end");
        way = find(dead, at(6, 1), zombie(4, 1, 18));
        check(way.steps().stream().allMatch(s -> s.x() > 4), "nobody fits past a mob in a tunnel, not even after its blow");

        String row = "#" + ".".repeat(18) + "#", wall = "#".repeat(20);
        way = find(map(wall, row, row, row, wall), at(18, 1), zombie(16, 1, 18));
        check(way.goal().x() < 14, "right after a blow there is time to slip past on the other side");

        var crawl = map("##########", "#....^...#", "##########");
        way = find(crawl, at(4, 1), zombie(2, 1, 0));
        check(way.goal().x() > 5 && !way.cornered(), "a tall mob cannot follow through a low gap");
    }

    private static void testGivingGround() {
        check(Burrow.hold(2.5, .117, 0, true), "ready to bite, it waits for the mob");
        check(!Burrow.hold(2.5, .117, 18, true), "just after a bite it goes back");
        check(Burrow.hold(4.5, .117, 18, true), "but only as far as it must");
        check(!Burrow.hold(4.5, .117, 0, false), "with an open way it runs");
    }

    private static void testPushes() {
        SingleFile.Safe open = (x, z) -> true, beam = (x, z) -> Math.abs(z) < .25, post = (x, z) -> false;
        double[] push = SingleFile.turned(.02, .03, open);
        check(push[0] == .02 && push[1] == .03, "on firm ground nothing changes");
        push = SingleFile.turned(.02, .03, beam);
        check(push[0] > .03 && push[1] == 0, "on a beam the push runs along it");
        double[] back = SingleFile.turned(-.02, -.03, beam);
        check(back[0] == -push[0], "and the two part");
        push = SingleFile.turned(0, .03, beam);
        back = SingleFile.turned(0, -.03, beam);
        check(push[0] * back[0] < 0 && push[1] == 0, "side by side as well");
        check(SingleFile.turned(.02, .03, post) == null, "with a drop all round nobody is pushed");

        check(SingleFile.squeeze(null, 100), "a hunted wolf may squeeze past a packmate");
        check(SingleFile.squeeze(100L, 100 + SingleFile.SQUEEZE), "for a moment");
        check(!SingleFile.squeeze(100L, 101 + SingleFile.SQUEEZE), "and then bodies are solid again");
        check(SingleFile.squeeze(100L, 101 + SingleFile.SQUEEZE + SingleFile.AGAIN), "until later");
    }

    public static void main(String[] args) {
        testTight();
        testWays();
        testGivingGround();
        testPushes();
        System.out.println("ALL BURROW CHECKS PASSED (" + checks + " checks).");
    }
}
