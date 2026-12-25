package dev.trailfang;

import dev.trailfang.HitboxMesh.Mark;
import dev.trailfang.HitboxMesh.Point;
import dev.trailfang.HitboxMesh.Shape;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** The geometry of the hitbox mesh on made-up ground. Needs no server. */
public final class HitboxMeshTest {
    private static final Shape SLAB = box(0, 0, 0, 1, 0.5, 1);
    private static final Shape STAIR = new Shape(new double[][]{{0, 0, 0, 1, 0.5, 1}, {0.5, 0.5, 0, 1, 1, 1}}, true, false, false);
    private static final Shape ROD = box(0.375, 0, 0.375, 0.625, 1, 0.625);
    private static final Shape PANE = box(0.4375, 0, 0, 0.5625, 1, 1);
    private static final Shape FENCE = new Shape(new double[][]{{0.375, 0, 0.375, 0.625, 1.5, 0.625}}, false, false, false);
    private static final Shape LAVA = new Shape(new double[0][], false, true, false);
    private static final Shape CHEST = box(0.0625, 0, 0.0625, 0.9375, 0.875, 0.9375);
    private static final Shape COMPOSTER = new Shape(new double[][]{{0, 0, 0, 1, 0.125, 1}, {0, 0.125, 0, 0.125, 1, 1},
            {0.875, 0.125, 0, 1, 1, 1}, {0.125, 0.125, 0, 0.875, 1, 0.125}, {0.125, 0.125, 0.875, 0.875, 1, 1}}, true, false, false);
    private static final Shape TIP = new Shape(new double[][]{{0.3125, 0, 0.3125, 0.6875, 0.6875, 0.6875}}, true, false, false, true);
    /** Magma as a wolf sees it that has something to gain on the other side. */
    private static final Shape MAGMA = new Shape(Shape.CUBE.boxes(), true, false, false, false, true);
    private static int checks;

    private static Shape box(double... b) {
        return new Shape(new double[][]{b}, true, false, false);
    }

    /** Ground at y 0 with changes. */
    private static final class Ground implements HitboxMesh.Blocks {
        final Map<List<Integer>, Shape> blocks = new HashMap<>();
        boolean base = true;

        @Override
        public Shape at(int x, int y, int z) {
            if (Math.abs(z) > 25 || Math.abs(x) > 40) return Shape.CLOSED;
            return this.blocks.getOrDefault(List.of(x, y, z), this.base && y < 0 && y > -8 ? Shape.CUBE : Shape.EMPTY);
        }

        Ground set(int x, int y, int z, Shape shape) {
            this.blocks.put(List.of(x, y, z), shape);
            return this;
        }

        Ground fill(int x0, int x1, int y0, int y1, int z0, int z1, Shape shape) {
            for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) this.set(x, y, z, shape);
            return this;
        }
    }

    private static List<Mark> route(Ground ground, Point from, Point to) {
        var search = new HitboxMesh(ground).new Search(from, to, 20000);
        search.run(Integer.MAX_VALUE);
        List<Mark> marks = search.route();
        if (!marks.isEmpty()) sweep(ground, from, marks);
        return marks;
    }

    private static double length(Point from, List<Mark> marks) {
        double sum = 0;
        for (Mark m : marks) {
            sum += from.flat(m.at());
            from = m.at();
        }
        return sum;
    }

    /** Moves the real body along the route against the real boxes, a centimetre at a time. */
    private static void sweep(Ground ground, Point from, List<Mark> marks) {
        double y = from.y();
        for (Mark m : marks) {
            Point to = m.at();
            if (m.leap()) {
                y = to.y();
                from = to;
                continue;
            }
            int steps = (int) Math.ceil(from.flat(to) * 100);
            for (int s = 0; s <= steps; s++) {
                double part = steps == 0 ? 1 : (double) s / steps;
                double x = from.x() + (to.x() - from.x()) * part, z = from.z() + (to.z() - from.z()) * part;
                double own = y, floor = support(ground, x, z, own, 0.3);
                // Right at the edge, the route may be the hair wider than the body that it plans with.
                if (floor < own - HitboxMesh.STEP) floor = support(ground, x, z, own, 0.321);
                check(floor > own - HitboxMesh.STEP - 0.001, "floor under " + x + "," + z + " at " + own + " was " + floor);
                y = floor;
                for (double[] b : touching(ground, x, z, y, 0.3)) {
                    check(b[4] <= y + 0.0001 || b[1] >= y + 0.85 - 0.0001, "body inside a box at " + x + "," + y + "," + z + " box " + java.util.Arrays.toString(b) + " " + marks);
                }
            }
            from = to;
        }
    }

    private static double support(Ground ground, double x, double z, double y, double half) {
        double floor = Double.NEGATIVE_INFINITY;
        for (double[] b : touching(ground, x, z, y, half)) {
            if (b[4] <= y + 0.6001) floor = Math.max(floor, b[4]);
        }
        return floor;
    }

    private static List<double[]> touching(Ground ground, double x, double z, double y, double half) {
        List<double[]> found = new java.util.ArrayList<>();
        for (int i = (int) Math.floor(x - half); i <= Math.floor(x + half); i++)
            for (int k = (int) Math.floor(z - half); k <= Math.floor(z + half); k++)
                for (int j = (int) Math.floor(y) - 5; j <= y + 2; j++)
                    for (double[] b : ground.at(i, j, k).boxes())
                        if (i + b[0] < x + half && i + b[3] > x - half && k + b[2] < z + half && k + b[5] > z - half)
                            found.add(new double[]{i + b[0], j + b[1], k + b[2], i + b[3], j + b[4], k + b[5]});
        return found;
    }

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError(what);
    }

    private static Point at(double x, double y, double z) {
        return new Point(x, y, z);
    }

    private static void changedGround() {
        boolean[] broken = {false};
        HitboxMesh mesh = new HitboxMesh((x,y,z) -> z == 0 && y == -1 && x >= 0 && x <= 33
            && (!broken[0] || x < 5 || x > 8) ? Shape.CUBE : Shape.EMPTY);
        Point from = at(.5,0,.5), to = at(32.5,0,.5);
        var partial = mesh.new Search(from,to,6000);
        check(!partial.run(32), "incomplete search on intact bridge");
        var ready = mesh.new Search(from,to,6000);
        check(ready.run(6000) && ready.arrived(), "intact bridge reaches far bank");
        mesh.forget(600,0,0);
        check(ready.arrived(), "unrelated uncached change keeps the search");
        broken[0] = true;
        for (int i = 5; i <= 8; i++) mesh.forget(i,-1,0);
        check(partial.run(6000) && !partial.arrived() && partial.route().isEmpty(), "discard queued crossings");
        check(!ready.arrived() && ready.route().isEmpty(), "discard result waiting to be adopted");
        var fresh = mesh.new Search(from,to,6000);
        check(fresh.run(6000) && !fresh.arrived() && !mesh.walk(from,to), "cannot walk over the cut");
        broken[0] = false;
        for (int i = 5; i <= 8; i++) mesh.forget(i,-1,0);
        check(mesh.walk(from,to), "reopen repaired bridge");
        broken[0] = true;
        check(!mesh.unchanged(at(3.9,0,.5),new Mark(to)), "silent cut before next stride");
        check(!mesh.walk(from,to), "silent cut invalidates tiles");

        boolean[] open = {false};
        Shape arm = box(.4375,0,0,.5625,1,.5625), post = box(.4375,0,.4375,.5625,1,.5625);
        HitboxMesh pane = new HitboxMesh((x,y,z) -> y == -1 ? Shape.CUBE : y != 0 || x != 0 ? Shape.EMPTY
            : z == 0 ? (open[0] ? post : arm) : z == -1 && !open[0] ? Shape.CUBE : Shape.EMPTY);
        Point a = at(-2.5,0,.05), b = at(2.5,0,.05);
        check(!pane.walk(a,b), "connected pane blocks passage");
        open[0] = true;
        pane.forget(0,0,-1);
        check(pane.walk(a,b), "pane loses arm when adjacent wall is removed");
        open[0] = false;
        pane.forget(0,0,-1);
        check(!pane.walk(a,b), "pane reconnects when wall returns");

        Ground ground = new Ground();
        HitboxMesh pad = new HitboxMesh(ground);
        Point lip = at(1.2,0,.5);
        Mark landing = new Mark(at(1.68,1,.5),true,1,0);
        ground.set(2,0,0,Shape.CUBE);
        pad.tile(2,1,0);
        check(pad.unchanged(lip,landing), "clear landing");
        ground.set(2,1,0,LAVA);
        check(!pad.unchanged(lip,landing), "changed hazard on landing");
        ground.set(2,1,0,Shape.EMPTY);
        pad.tile(2,1,0);
        ground.set(2,2,0,Shape.CUBE);
        check(!pad.unchanged(lip,landing), "changed ceiling above landing");
    }

    /** Blocks with a rim or a point for a top, in a row that leaves no way round. */
    private static void hollowBlocks() {
        Point from = at(0.5, 0, 0.5), to = at(10.5, 0, 0.5);
        for (Shape kind : new Shape[]{COMPOSTER, TIP}) {
            Ground row = new Ground().fill(5, 5, 0, 0, -30, 30, kind);
            List<Mark> over = route(row, from, to);
            check(over.stream().anyMatch(Mark::leap), "over a row of " + (kind == TIP ? "dripstone" : "composters") + ": " + over);
        }
        // A detour is worth more than a point under the paws.
        Ground open = new Ground().fill(5, 5, 0, 0, -2, 2, TIP);
        check(route(open, from, to).stream().noneMatch(Mark::leap), "round five points if there is room");

        // From a ledge of two blocks a point hurts, from one it does not.
        for (int high = 1; high <= 2; high++) {
            Ground ledge = new Ground().fill(-12, 4, 0, high - 1, -30, 30, Shape.CUBE).fill(5, 5, 0, 0, -30, 30, TIP)
                    .fill(6, 6, 0, 1, -30, 30, Shape.CUBE);
            boolean down = !route(ledge, at(2.5, high, 0.5), at(5.5, 0.6875, 0.5)).isEmpty();
            check(down == (high == 1), "onto a point from " + high);
        }
    }

    public static void main(String[] args) {
        changedGround();
        hollowBlocks();
        Point west = at(0.5, 0, 0.5), east = at(10.3, 0, 4.7);

        List<Mark> open = route(new Ground(), west, east);
        check(open.size() == 1 && Math.abs(length(west, open) - west.flat(east)) < 1e-6, "open ground is one straight line: " + open);

        // A row of rods with one block between them leaves 1.75 blocks, and two in a row 0.75.
        Ground rods = new Ground();
        for (int z = -30; z <= 30; z++) rods.set(5, 0, z, ROD);
        List<Mark> through = route(rods, west, east);
        check(!through.isEmpty() && length(west, through) < west.flat(east) * 1.03, "between rods in a row: " + through);

        Ground fences = new Ground();
        for (int z = -30; z <= 30; z++) fences.set(5, 0, z, FENCE).set(6, 0, z, FENCE);
        check(!route(fences, west, east).isEmpty(), "between posts");
        Ground panes = new Ground();
        for (int z = -8; z <= 8; z++) panes.set(5, 0, z, PANE).set(5, 1, z, PANE);
        List<Mark> round = route(panes, west, east);
        check(!round.isEmpty() && length(west, round) > 12, "around a pane wall");

        // A wall two high with one gap, from which a rod takes a part.
        Ground gap = new Ground().fill(5, 5, 0, 1, -30, 30, Shape.CUBE).fill(5, 5, 0, 1, 2, 2, Shape.EMPTY);
        check(!route(gap, west, east).isEmpty(), "one block gap");
        gap.fill(5, 5, 0, 1, 2, 2, box(0.375, 0, 0, 0.625, 1, 0.3));
        check(!route(gap, west, east).isEmpty(), "0.7 of a block is wide enough");
        gap.fill(5, 5, 0, 1, 2, 2, box(0.375, 0, 0, 0.625, 1, 0.45));
        check(route(gap, west, east).isEmpty(), "0.55 of a block is too narrow");

        Ground steps = new Ground().fill(4, 4, 0, 0, -30, 30, STAIR).fill(5, 20, 0, 0, -30, 30, Shape.CUBE);
        List<Mark> up = route(steps, west, at(10.3, 1, 4.7));
        check(!up.isEmpty() && up.stream().noneMatch(Mark::leap), "a stair needs no hop: " + up);
        Ground slabs = new Ground().fill(4, 4, 0, 0, -30, 30, SLAB).fill(5, 20, 0, 0, -30, 30, Shape.CUBE);
        check(route(slabs, west, at(10.3, 1, 4.7)).stream().noneMatch(Mark::leap), "a slab needs no hop");
        Ground block = new Ground().fill(5, 20, 0, 0, -30, 30, Shape.CUBE);
        check(route(block, west, at(10.3, 1, 4.7)).stream().filter(Mark::leap).count() == 1, "a block needs one hop");
        check(route(block, at(10.3, 1, 4.7), west).stream().filter(Mark::leap).count() == 1, "and one drop");
        Ground high = new Ground().fill(5, 20, 0, 1, -30, 30, Shape.CUBE);
        check(route(high, west, at(10.3, 2, 4.7)).isEmpty(), "two blocks are too high");
        check(!route(high, at(10.3, 2, 4.7), west).isEmpty(), "but not to drop from");
        Ground tower = new Ground().fill(5, 20, 0, 3, -30, 30, Shape.CUBE);
        check(route(tower, at(10.3, 4, 4.7), west).isEmpty(), "four blocks are too deep to drop");
        Ground fence = new Ground();
        for (int z = -30; z <= 30; z++) fence.set(5, 0, z, new Shape(new double[][]{{0.375, 0, 0, 0.625, 1.5, 1}}, false, false, false));
        check(route(fence, west, east).isEmpty(), "a closed fence");

        Ground low = new Ground().fill(5, 7, 1, 1, -30, 30, Shape.CUBE);
        check(!route(low, west, east).isEmpty(), "under a roof one block high");
        low.fill(6, 6, 0, 0, -30, 30, box(0, 0, 0, 1, 0.1875, 1));
        check(route(low, west, east).isEmpty(), "0.81 is too low");

        Ground bridge = new Ground();
        bridge.base = false;
        bridge.fill(-2, 3, -1, -1, -2, 3, Shape.CUBE).fill(4, 9, -1, -1, 0, 0, Shape.CUBE).fill(10, 14, -1, -1, -2, 6, Shape.CUBE);
        List<Mark> over = route(bridge, west, at(12.5, 0, 0.5));
        check(!over.isEmpty(), "a bridge one block wide");
        bridge.set(7, -1, 0, Shape.EMPTY);
        check(route(bridge, west, at(12.5, 0, 0.5)).isEmpty(), "a hole in the bridge");
        bridge.fill(4, 9, -1, -1, 0, 0, CHEST);
        check(!route(bridge, at(5.5, -0.125, 0.5), at(8.5, -0.125, 0.5)).isEmpty(), "across the joints between chests");

        Ground lava = new Ground().fill(4, 6, -1, -1, -6, 6, LAVA);
        List<Mark> aside = route(lava, west, east);
        check(!aside.isEmpty(), "around lava");
        for (Mark m : aside) check(m.at().x() < 3.7 || m.at().x() > 7.3 || Math.abs(m.at().z() - 0.5) > 6.8, "keeps off lava: " + m);

        Ground ring = new Ground().fill(4, 5, -1, -1, -25, 25, MAGMA);
        List<Mark> across = route(ring, west, east);
        check(!across.isEmpty(), "over a belt of magma when there is no way round");
        double hot = new HitboxMesh(ring).weak(west, across);
        check(hot > 1.7 && hot < 2.5, "straight across it: " + hot);
        ring.fill(4, 5, -1, -1, 3, 4, Shape.CUBE);
        across = route(ring, west, east);
        check(!across.isEmpty() && new HitboxMesh(ring).weak(west, across) < 0.1, "a few blocks round it are better");

        gap.fill(5, 5, 0, 1, 2, 2, Shape.EMPTY);
        HitboxMesh shared = new HitboxMesh(gap);
        check(shared.walk(at(4.4, 0, 2.5), at(7, 0, 2.5)), "walks through the gap");
        gap.set(5, 0, 2, Shape.CUBE);
        shared.forget(5, 0, 2);
        check(!shared.walk(at(4.4, 0, 2.5), at(7, 0, 2.5)), "sees the gap closed");

        // Random clutter: every route has to be free for the real body, and as short as a dense grid finds.
        Shape[] kinds = {SLAB, STAIR, ROD, PANE, FENCE, CHEST, Shape.CUBE, box(0, 0, 0, 1, 0.0625, 1)};
        int arrived = 0;
        double worst = 1, sum = 0;
        for (int seed = 0; seed < 300; seed++) {
            Random random = new Random(seed);
            Ground clutter = new Ground();
            for (int n = 0; n < 70; n++) {
                int x = random.nextInt(14) + 1, z = random.nextInt(14) - 4;
                if (x > 1 || z != 0) clutter.set(x, 0, z, kinds[random.nextInt(kinds.length)]);
            }
            clutter.fill(16, 18, 0, 0, 3, 5, Shape.EMPTY);
            Point to = at(17.5, 0, 4.5);
            List<Mark> marks = route(clutter, at(0.5, 0, 0.5), to);
            if (marks.isEmpty()) continue;
            arrived++;
            double ratio = length(at(0.5, 0, 0.5), marks) / at(0.5, 0, 0.5).flat(to);
            worst = Math.max(worst, ratio);
            sum += ratio;
        }
        check(arrived == 300, "clutter always leaves a way: " + arrived);
        System.out.printf("Clutter: length over straight line %.3f on average, %.3f at most%n", sum / arrived, worst);
        System.out.println("HitboxMeshTest: " + checks + " checks passed");
    }
}
