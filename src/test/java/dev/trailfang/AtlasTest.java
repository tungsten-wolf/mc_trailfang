package dev.trailfang;

import dev.trailfang.AtlasSearch.End;
import dev.trailfang.AtlasSearch.Mode;
import dev.trailfang.AtlasSearch.Pad;
import dev.trailfang.AtlasSearch.Request;
import dev.trailfang.AtlasSearch.Result;
import dev.trailfang.AtlasSearch.Way;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

/** Ways through walls, floors, water and gaps, without a server. */
public final class AtlasTest {
    private static final AtlasCell STONE = AtlasCell.shape(0, 0, 0, 1, 1, 1);
    private static final AtlasCell SLAB = AtlasCell.shape(0, 0, 0, 1, .5, 1);
    private static int checks;

    private static final class Ground implements AtlasBody.Cells {
        final Map<Long, AtlasCell> cells = new HashMap<>();

        static long key(int x, int y, int z) {
            return (x + 500L) * 1_000_000 + (y + 100L) * 1000 + z + 500;
        }

        Ground fill(int x1, int x2, int y1, int y2, int z1, int z2, AtlasCell c) {
            for (int x = x1; x <= x2; x++) for (int y = y1; y <= y2; y++) for (int z = z1; z <= z2; z++) this.cells.put(key(x, y, z), c);
            return this;
        }

        @Override
        public AtlasCell at(int x, int y, int z) {
            // Below everything there is only the void.
            return y < -40 ? AtlasCell.HOT : this.cells.getOrDefault(key(x, y, z), AtlasCell.AIR);
        }

        Result go(int gx, double gy, int gz) {
            return this.go(gx, gy, gz, true, true);
        }

        Result go(int gx, double gy, int gz, boolean jump, boolean climb) {
            return new AtlasSearch(new AtlasBody(this), new Request(0, 0, 0, gx, gz, gy, jump, climb, true, 24000)).run();
        }
    }

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError(what);
    }

    private static boolean uses(Result r, Way way) {
        return r.pads().stream().anyMatch(p -> p.way() == way);
    }

    private static Ground start() {
        return new Ground().fill(-3, 3, -1, -1, -3, 3, STONE);
    }

    public static void main(String[] args) {
        plain();
        steps();
        ladder();
        gaps();
        fire();
        water();
        closed();
        flight();
        random();
        System.out.println("AtlasTest passed: " + checks + " checks");
    }

    private static void plain() {
        Ground g = start().fill(4, 30, -1, -1, -3, 3, STONE).fill(10, 10, 0, 2, -3, 2, STONE);
        Result r = g.go(25, 0, 0);
        check(r.end() == End.FOUND, "round a wall");
        check(r.pads().stream().allMatch(p -> p.way() == Way.WALK && p.y() == 0), "on foot");
        check(r.pads().stream().anyMatch(p -> p.x() == 10.5 && p.z() == 3.5), "through the opening");
        for (int i = 1; i < r.pads().size(); i++) {
            Pad a = r.pads().get(i - 1), b = r.pads().get(i);
            check(Math.abs(a.x() - b.x()) <= 1 && Math.abs(a.z() - b.z()) <= 1 && b.ticks() > a.ticks(), "one block after another");
        }
    }

    private static void steps() {
        Ground g = start();
        // Half a block at a time up to a height of three.
        for (int i = 0; i < 6; i++) {
            g.fill(4 + i, 4 + i, -1, i / 2 - 1, -1, 1, STONE);
            if (i % 2 == 0) g.fill(4 + i, 4 + i, i / 2, i / 2, -1, 1, SLAB);
            else g.fill(4 + i, 4 + i, i / 2, i / 2, -1, 1, STONE);
        }
        g.fill(10, 16, 2, 2, -1, 1, STONE);
        Result r = g.go(14, 3, 0);
        check(r.end() == End.FOUND && !uses(r, Way.HOP) && !uses(r, Way.LEAP), "slabs need no jump");
        g = start().fill(4, 12, 0, 0, -3, 3, STONE);
        check(uses(g.go(10, 1, 0), Way.HOP), "a whole block does");
        g = start().fill(4, 12, 0, 1, -3, 3, STONE);
        check(g.go(10, 2, 0).end() == End.CLOSED, "two are too high");
    }

    private static void ladder() {
        Ground g = start().fill(4, 12, -1, 7, -3, 3, STONE);
        check(g.go(8, 8, 0).end() == End.CLOSED, "a bare wall");
        AtlasCell rung = AtlasCell.LADDER;
        g.fill(3, 3, 0, 7, 1, 1, rung);
        Result r = g.go(8, 8, 0);
        check(r.end() == End.FOUND && uses(r, Way.CLIMB), "up the ladder");
        check(g.go(8, 8, 0, true, false).end() == End.CLOSED, "unless climbing is off");
        // The same way back down.
        Ground down = new Ground().fill(-3, 0, -9, -1, -3, 3, STONE).fill(1, 1, -8, -1, 1, 1, rung).fill(1, 12, -9, -9, -3, 3, STONE);
        r = down.go(8, -8, 0);
        check(r.end() == End.FOUND && uses(r, Way.CLIMB), "down the ladder");
        // Real rungs are three pixels thick, and a wolf just fits beside them.
        AtlasBody thin = new AtlasBody((x, y, z) -> x == 0 && z == 0 ? AtlasCell.shape(.8125, 0, 0, 1, 1, 1) : AtlasCell.AIR);
        check(thin.free(.5, .5, 0, .87), "room beside the rungs");
    }

    private static void gaps() {
        for (int gap = 1; gap <= 4; gap++) {
            Ground g = start().fill(4 + gap, 14 + gap, -1, -1, -3, 3, STONE);
            Result r = g.go(9 + gap, 0, 0);
            check((r.end() == End.FOUND) == (gap <= 3), "gap of " + gap);
            if (gap <= 3) check(uses(r, Way.LEAP), "leaps");
            check(g.go(9 + gap, 0, 0, false, true).end() == End.CLOSED, "gap-jump off");
        }
        // A low roof over the gap stops the jump.
        Ground low = start().fill(6, 16, -1, -1, -3, 3, STONE).fill(-3, 16, 1, 1, -3, 3, STONE);
        check(low.go(12, 0, 0).end() == End.CLOSED, "low roof");
    }

    private static void fire() {
        Ground g = start().fill(6, 16, -1, -1, -3, 3, STONE).fill(4, 5, -4, -4, -9, 9, AtlasCell.HOT);
        check(g.go(12, 0, 0).end() == End.CLOSED, "nobody jumps over lava");
        g = start().fill(4, 16, -1, -1, -3, 3, STONE).fill(6, 9, 0, 0, -3, -1, AtlasCell.HOT).fill(6, 9, 0, 0, 1, 3, AtlasCell.HOT);
        check(g.go(12, 0, 0).end() == End.CLOSED, "nor walks between two fires");
        g = start().fill(4, 16, -1, -1, -3, 3, STONE).fill(6, 9, 0, 0, -3, 0, AtlasCell.HOT);
        Result r = g.go(12, 0, 0);
        check(r.end() == End.FOUND && r.pads().stream().noneMatch(p -> p.x() > 6 && p.x() < 10 && p.z() < 2), "but round one, with room");
    }

    private static void water() {
        Ground cliff = start().fill(4, 10, -14, -14, -3, 3, STONE).fill(11, 20, -14, -11, -3, 3, STONE);
        check(cliff.go(15, -10, 0).end() == End.CLOSED, "ten blocks down");
        cliff.fill(4, 10, -13, -11, -3, 3, AtlasCell.WATER);
        Result r = cliff.go(15, -10, 0);
        check(r.end() == End.FOUND && r.pads().stream().anyMatch(p -> p.way() == Way.DROP && p.mode() == Mode.WATER), "into the pool");
        check(uses(r, Way.SWIM), "and across it");
        Ground fall = start().fill(4, 12, -1, 5, -3, 3, STONE).fill(4, 4, 0, 5, 0, 0, AtlasCell.WATER);
        check(fall.go(9, 6, 0).end() == End.FOUND, "up a waterfall");
    }

    private static void closed() {
        Ground g = start().fill(20, 25, -1, -1, -3, 3, STONE);
        Result r = g.go(22, 0, 0);
        check(r.end() == End.CLOSED && r.pads().isEmpty(), "no way");
        Ground wide = new Ground().fill(-150, 150, -1, -1, -150, 150, STONE);
        check(wide.go(100, 40, 100).end() == End.LIMIT, "gives up in time");
    }

    private static void flight() {
        check(AtlasBody.flight(0) == 12 && AtlasBody.flight(1) > 6 && AtlasBody.flight(1.3) == 0, "how long a jump lasts");
        AtlasBody b = new AtlasBody(start());
        check(b.sweep(.5, 0, .5, 2.5, 0, .5) == 0, "level");
        check(b.sweep(.5, 0, .5, 6.5, 0, .5) < 0, "over the edge");
    }

    /** Whatever ground there is, every place on the way holds a wolf and every leap is open. */
    private static void random() {
        Random random = new Random(7);
        int found = 0;
        for (int run = 0; run < 300; run++) {
            Ground g = start();
            for (int i = 0; i < 260; i++) {
                int x = random.nextInt(18) - 1, y = random.nextInt(5) - 3, z = random.nextInt(13) - 6;
                if (Math.abs(x) < 2 && Math.abs(z) < 2) continue;
                g.fill(x, x, y, y, z, z, random.nextInt(9) == 0 ? AtlasCell.HOT : random.nextInt(5) == 0 ? SLAB : STONE);
            }
            Result r = g.go(12 + random.nextInt(4), random.nextInt(3) - 1, random.nextInt(9) - 4);
            if (r.end() != End.FOUND) continue;
            found++;
            AtlasBody body = new AtlasBody(g);
            for (int i = 1; i < r.pads().size(); i++) {
                Pad a = r.pads().get(i - 1), b = r.pads().get(i);
                check(body.free(b.x(), b.z(), b.y(), b.y() + .85), "room at every place");
                check(!Double.isNaN(body.floorAt(b.x(), b.z(), b.y() - .1, b.y() + .1)), "ground at every place");
                if (b.way() == Way.LEAP)
                    check(body.arc(a.x(), a.y(), a.z(), b.x(), b.y(), b.z(), AtlasBody.flight(b.y() - a.y())), "open leaps");
                check(a.y() - b.y() <= 3.01, "no fall that hurts");
            }
        }
        check(found > 40, "enough ways to check: " + found);
    }
}
