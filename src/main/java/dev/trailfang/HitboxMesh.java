package dev.trailfang;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * Experimental: the ground as one surface made from collision boxes, not from blocks.
 *
 * A wolf's body is a square, and so is every collision box seen from above. Growing each
 * box by half the width of the wolf therefore turns the body into a point, and the places
 * where this point may be are exact rectangles: the grown tops of boxes minus the grown
 * sides of whatever is in the way at that height. Slabs, stairs, posts, panes and open
 * doors need no rules of their own. Two rectangles that share a border are joined when the
 * wolf can step, hop or drop from one to the other.
 *
 * The rectangles are worked out where a search first looks, kept, and shared by all wolves.
 * This class knows nothing about Bukkit, so its geometry can be tested on its own.
 */
final class HitboxMesh {
    static final double HEIGHT = 0.85;
    /** Half of the wolf and a hair, so a route never needs the body to scrape along a wall. */
    static final double HALF = 0.32;
    static final double STEP = 0.6;
    static final double HOP = 1.1;
    static final double DROP = 3.0;
    /** The real body is thinner than HALF. A step is only taken where it really gets a paw on it. */
    private static final double GRIP = 0.021;
    private static final double EPS = 1.0E-4;
    /** The middle of the body may be this far past an edge and still count as being on it. */
    private static final double LIP = 0.1;
    private static final double LEDGE = 1.5;
    private static final double HEAT = 4.0;
    /** Only a bold mesh has ground that hurts a little. A few blocks round it are always better. */
    private static final double PAIN = 3.0;
    private static final int LOWEST = -3;

    /** What is in one block position. Boxes are {x0, y0, z0, x1, y1, z1} within the block. */
    record Shape(double[][] boxes, boolean floor, boolean harmful, boolean closed, boolean sharp, boolean weak) {
        Shape(double[][] boxes, boolean floor, boolean harmful, boolean closed, boolean sharp) {
            this(boxes, floor, harmful, closed, sharp, false);
        }

        Shape(double[][] boxes, boolean floor, boolean harmful, boolean closed) {
            this(boxes, floor, harmful, closed, false);
        }

        static final Shape EMPTY = new Shape(new double[0][], false, false, false);
        static final Shape CUBE = new Shape(new double[][]{{0, 0, 0, 1, 1, 1}}, true, false, false);
        /** Nothing is known about it, such as in a chunk that is not loaded. */
        static final Shape CLOSED = new Shape(CUBE.boxes, false, false, true);
    }

    interface Blocks {
        Shape at(int x, int y, int z);
    }

    record Point(double x, double y, double z) {
        double flat(Point o) {
            return Math.hypot(this.x - o.x, this.z - o.z);
        }
    }

    /** One flat rectangle for the middle of the body. rate is the price of a block walked on it. */
    static final class Rect {
        final double x0, z0, x1, z1, y, rate;
        private final int i, k;
        private List<Portal> portals;

        private Rect(double x0, double z0, double x1, double z1, double y, double rate, int i, int k) {
            this.x0 = x0;
            this.z0 = z0;
            this.x1 = x1;
            this.z1 = z1;
            this.y = y;
            this.rate = rate;
            this.i = i;
            this.k = k;
        }

        private boolean holds(double x, double z, double slack) {
            return x >= this.x0 - slack && x <= this.x1 + slack && z >= this.z0 - slack && z <= this.z1 + slack;
        }
    }

    /** The shared border of two rectangles: x is fixed and z runs from low to high, or the reverse. */
    record Portal(Rect to, boolean alongZ, double line, double low, double high, double rise) {
        boolean leap() {
            return this.rise > STEP + EPS || this.rise < -STEP - EPS;
        }

        /** The heading across the border, into the rectangle that is entered. */
        double nx() {
            return this.alongZ ? Math.signum(this.to.x0 + this.to.x1 - 2 * this.line) : 0;
        }

        double nz() {
            return this.alongZ ? 0 : Math.signum(this.to.z0 + this.to.z1 - 2 * this.line);
        }
    }

    private record Key(int x, int y, int z) {
    }

    private record Box(double x0, double y0, double z0, double x1, double y1, double z1, boolean floor) {
        boolean covers(double x, double z, double grow) {
            return x > this.x0 - grow && x < this.x1 + grow && z > this.z0 - grow && z < this.z1 + grow;
        }
    }

    // Unique across replacement meshes too. Retaining a stamp never retains a world or its map.
    private Object revision = new Object();

    Object revision() {
        return this.revision;
    }

    void retire() {
        this.revision = new Object();
    }

    private final Blocks blocks;
    private final Map<Key, Shape> shapes = new HashMap<>();
    private final Map<Key, List<Rect>> tiles = new HashMap<>();

    HitboxMesh(Blocks blocks) {
        this.blocks = blocks;
    }

    int tiles() {
        return this.tiles.size();
    }

    /** A pane can lose an arm, or a door its other half, when a neighbour changes. */
    void forget(int x, int y, int z) {
        boolean touched = false;
        for (int i = x - 1; i <= x + 1; i++) {
            for (int k = z - 1; k <= z + 1; k++) {
                for (int j = y - 1; j <= y + 1; j++) {
                    touched |= this.shapes.remove(new Key(i, j, k)) != null;
                }
            }
        }
        if (!touched) return;
        this.retire();
        // Tiles consult one column either side, one block above and four below.
        // Portals can enter such a tile from another column, up one level or down three.
        for (int i = x - 3; i <= x + 3; i++) {
            for (int k = z - 3; k <= z + 3; k++) {
                for (int j = y - 3; j <= y + 8; j++) {
                    Key key = new Key(i, j, k);
                    if (Math.abs(i - x) <= 2 && Math.abs(k - z) <= 2 && j >= y - 2 && j <= y + 5) {
                        this.tiles.remove(key);
                    } else {
                        List<Rect> rim = this.tiles.get(key);
                        if (rim != null) for (Rect r : rim) r.portals = null;
                    }
                }
            }
        }
    }

    /** Re-read the next stride, including the landing, in case a silent edit bypassed events. */
    boolean unchanged(Point at, Mark next) {
        Point to = next.at;
        double range = at.flat(to);
        double fraction = range < 1.5 ? 1 : 1.5 / range;
        double x = at.x + (to.x - at.x) * fraction;
        double z = at.z + (to.z - at.z) * fraction;
        if (next.leap && fraction == 1) {
            x += next.nx * 0.6;
            z += next.nz * 0.6;
        }
        double endY = fraction == 1 ? to.y : at.y;
        int low = floor(Math.min(at.y, endY) + EPS) - 1;
        int high = floor(Math.max(at.y, endY) + EPS) + 1;
        for (int i = floor(Math.min(at.x, x) - HALF); i <= floor(Math.max(at.x, x) + HALF); i++) {
            for (int k = floor(Math.min(at.z, z) - HALF); k <= floor(Math.max(at.z, z) + HALF); k++) {
                for (int j = low; j <= high; j++) {
                    Shape known = this.shapes.get(new Key(i, j, k));
                    if (known == null) continue;
                    Shape live = this.blocks.at(i, j, k);
                    if (live == known) continue;
                    if (live.floor != known.floor || live.closed != known.closed || live.harmful != known.harmful || live.sharp != known.sharp || live.weak != known.weak
                            || !Arrays.deepEquals(live.boxes, known.boxes)) {
                        this.forget(i, j, k);
                        return false;
                    }
                }
            }
        }
        return true;
    }

    // ---- surface ----

    private Shape shape(int x, int y, int z) {
        return this.shapes.computeIfAbsent(new Key(x, y, z), at -> this.blocks.at(at.x, at.y, at.z));
    }

    /** All rectangles in this column whose height is within [j, j + 1). */
    List<Rect> tile(int i, int j, int k) {
        Key key = new Key(i, j, k);
        List<Rect> known = this.tiles.get(key);
        if (known == null) {
            this.tiles.put(key, known = this.build(i, j, k));
        }
        return known;
    }

    private List<Rect> build(int i, int j, int k) {
        // Nobody stands inside of a full block.
        if (this.shape(i, j, k) == Shape.CUBE) return List.of();
        boolean flat = true, bare = true, ground = true;
        for (int x = i - 1; x <= i + 1; x++) {
            for (int z = k - 1; z <= k + 1; z++) {
                Shape under = this.shape(x, j - 1, z), here = this.shape(x, j, z);
                ground &= under == Shape.CUBE;
                flat &= under == Shape.CUBE && here == Shape.EMPTY && this.shape(x, j + 1, z) == Shape.EMPTY;
                bare &= under == Shape.EMPTY && here == Shape.EMPTY;
            }
        }
        if (bare) return List.of();
        if (flat) return List.of(new Rect(i, k, i + 1, k + 1, j, 1, i, k));

        List<Box> boxes = this.boxes(i, i + 1, ground ? j : j - 1, j + 1, k, k + 1);
        if (ground) boxes.add(new Box(i - 1, j - 1, k - 1, i + 2, j, k + 2, true));
        double[] xs = lines(boxes, i, true), zs = lines(boxes, k, false);
        int w = xs.length - 1, d = zs.length - 1;
        double near = this.rate(i, j, k);
        double[] height = new double[w * d], rate = new double[w * d];
        for (int b = 0; b < d; b++) {
            for (int a = 0; a < w; a++) {
                double x = (xs[a] + xs[a + 1]) / 2, z = (zs[b] + zs[b + 1]) / 2;
                double y = stand(boxes, x, z, j);
                height[b * w + a] = y;
                if (Double.isNaN(y)) continue;
                boolean held = false;
                for (Box box : boxes) held |= box.floor && Math.abs(box.y1 - y) < EPS && box.covers(x, z, LIP);
                if (!held && this.deep(x, y, z)) height[b * w + a] = Double.NaN;
                rate[b * w + a] = near;
            }
        }
        return merge(xs, zs, height, rate, i, k);
    }

    /** Every box that a body with its middle in this range could touch. */
    private List<Box> boxes(double west, double east, int low, int high, double north, double south) {
        List<Box> boxes = new ArrayList<>();
        for (int x = floor(west - HALF); x <= floor(east + HALF - EPS); x++) {
            for (int z = floor(north - HALF); z <= floor(south + HALF - EPS); z++) {
                for (int y = low; y <= high; y++) {
                    Shape shape = this.shape(x, y, z);
                    // Whatever hurts is kept away from as if it filled its block and a little more.
                    if (shape.harmful) {
                        boxes.add(new Box(x, y, z, x + 1, y + 1.05, z + 1, false));
                        continue;
                    }
                    for (double[] b : shape.boxes) {
                        if (x + b[3] + HALF <= west || x + b[0] - HALF >= east || z + b[5] + HALF <= north || z + b[2] - HALF >= south) continue;
                        boxes.add(new Box(x + b[0], y + b[1], z + b[2], x + b[3], y + b[4], z + b[5], shape.floor));
                    }
                }
            }
        }
        return boxes;
    }

    /** Where anything can change within this block: grown edges, and the real ones of small boxes. */
    private static double[] lines(List<Box> boxes, int start, boolean east) {
        double[] all = new double[2 + boxes.size() * 4];
        int n = 0;
        all[n++] = start;
        all[n++] = start + 1;
        for (Box b : boxes) {
            double low = east ? b.x0 : b.z0, high = east ? b.x1 : b.z1;
            for (double v : new double[]{low - HALF, high + HALF, low - LIP, high + LIP}) {
                if (v > start + EPS && v < start + 1 - EPS) all[n++] = v;
            }
        }
        Arrays.sort(all, 0, n);
        int kept = 1;
        for (int i = 1; i < n; i++) {
            if (all[i] - all[kept - 1] > EPS) all[kept++] = all[i];
        }
        return Arrays.copyOf(all, kept);
    }

    /** The height at which a body with its middle here stands, or NaN. */
    private static double stand(List<Box> boxes, double x, double z, int j) {
        double best = Double.NaN;
        for (Box floor : boxes) {
            double y = floor.y1;
            if (!floor.floor || y < j - EPS || y >= j + 1 - EPS || !(Double.isNaN(best) || y > best) || !floor.covers(x, z, HALF)) continue;
            if (free(boxes, x, z, y, y + HEIGHT)) best = y;
        }
        return best;
    }

    private static boolean free(List<Box> boxes, double x, double z, double low, double high) {
        for (Box b : boxes) {
            if (b.y1 > low + EPS && b.y0 < high - EPS && b.covers(x, z, HALF)) return false;
        }
        return true;
    }

    /** Whether leaving the edge here is a fall that hurts, or one into something that does. */
    private boolean deep(double x, double y, double z) {
        int i = floor(x), k = floor(z), top = floor(y - EPS);
        for (int j = top; j >= floor(y - DROP - EPS); j--) {
            Shape shape = this.shape(i, j, k);
            if (shape.harmful || shape.closed) return true;
            if (shape.boxes.length > 0) return false;
        }
        return true;
    }

    /** The price of walking in this block: beside a deep drop, or beside something that hurts. */
    private double rate(int i, int j, int k) {
        if (this.shape(i, j, k).sharp) return 1 + HEAT;
        if (this.shape(i, j, k).weak || this.shape(i, j - 1, k).weak) return 1 + PAIN;
        boolean ledge = false;
        for (int x = i - 1; x <= i + 1; x++) {
            for (int z = k - 1; z <= k + 1; z++) {
                if (this.shape(x, j, z).harmful || this.shape(x, j - 1, z).harmful) return 1 + HEAT;
                ledge |= (x == i) != (z == k) && this.shape(x, j, z).boxes.length == 0 && this.deep(x + 0.5, j, z + 0.5);
            }
        }
        return ledge ? 1 + LEDGE : 1;
    }

    private static List<Rect> merge(double[] xs, double[] zs, double[] height, double[] rate, int i, int k) {
        int w = xs.length - 1, d = zs.length - 1;
        List<Rect> rects = new ArrayList<>();
        boolean[] used = new boolean[w * d];
        for (int b = 0; b < d; b++) {
            for (int a = 0; a < w; a++) {
                int at = b * w + a;
                if (used[at] || Double.isNaN(height[at])) continue;
                int east = a + 1;
                while (east < w && !used[b * w + east] && same(height[b * w + east], height[at])) east++;
                int south = b + 1;
                grow:
                while (south < d) {
                    for (int x = a; x < east; x++) {
                        if (used[south * w + x] || !same(height[south * w + x], height[at])) break grow;
                    }
                    south++;
                }
                for (int z = b; z < south; z++) Arrays.fill(used, z * w + a, z * w + east, true);
                rects.add(new Rect(xs[a], zs[b], xs[east], zs[south], height[at], rate[at], i, k));
            }
        }
        return rects;
    }

    private static boolean same(double a, double b) {
        return Math.abs(a - b) < EPS;
    }

    // ---- joining ----

    List<Portal> portals(Rect from) {
        if (from.portals == null) {
            List<Portal> found = new ArrayList<>();
            this.join(from, true, from.x0, -1, found);
            this.join(from, true, from.x1, 1, found);
            this.join(from, false, from.z0, -1, found);
            this.join(from, false, from.z1, 1, found);
            from.portals = found;
        }
        return from.portals;
    }

    private void join(Rect from, boolean alongZ, double line, int side, List<Portal> found) {
        int edge = (alongZ ? from.i : from.k) + (side > 0 ? 1 : 0);
        boolean border = same(line, edge);
        int i = from.i + (border && alongZ ? side : 0), k = from.k + (border && !alongZ ? side : 0);
        int level = floor(from.y + EPS);
        for (int j = level + LOWEST; j <= level + 1; j++) {
            for (Rect to : this.tile(i, j, k)) {
                if (to == from) continue;
                double other = alongZ ? side > 0 ? to.x0 : to.x1 : side > 0 ? to.z0 : to.z1;
                double rise = to.y - from.y;
                if (!same(other, line) || rise > HOP || rise < -DROP) continue;
                double low = Math.max(alongZ ? from.z0 : from.x0, alongZ ? to.z0 : to.x0);
                double high = Math.min(alongZ ? from.z1 : from.x1, alongZ ? to.z1 : to.x1);
                if (high - low < (same(rise, 0) ? 0.02 : 3 * GRIP)) continue;
                Portal portal = new Portal(to, alongZ, line, low, high, rise);
                if (this.passable(from, portal, side)) found.add(portal);
            }
        }
    }

    /** Room overhead while rising or falling, and ground to come to rest on after a drop. */
    private boolean passable(Rect from, Portal p, int side) {
        if (Math.abs(p.rise) < EPS) return true;
        double middle = (p.low + p.high) / 2;
        double off = p.rise > 0 ? -side * 0.01 : side * 0.01;
        double x = p.alongZ ? p.line + off : middle, z = p.alongZ ? middle : p.line + off;
        double low = Math.max(from.y, p.to.y), high = low + HEIGHT + (p.rise > STEP + EPS ? 0.1 : 0);
        List<Box> boxes = this.boxes(x, x, floor(Math.min(from.y, p.to.y)) - 1, floor(high), z, z);
        if (!free(boxes, x, z, low, high)) return false;
        if (p.rise >= -STEP - EPS) return true;
        // Coming off one ordinary jump, a tip does not hurt. From higher up it does.
        if (p.rise < -1 - EPS && this.pointed(p.to)) return false;
        double beyond = side * 0.6;
        Rect rest = this.find(p.alongZ ? p.line + beyond : middle, p.to.y, p.alongZ ? middle : p.line + beyond, 0);
        return rest != null && Math.abs(rest.y - p.to.y) <= HOP;
    }

    private boolean pointed(Rect r) {
        int y = floor(r.y);
        for (int i = floor(r.x0 - HALF); i <= floor(r.x1 + HALF - EPS); i++) {
            for (int k = floor(r.z0 - HALF); k <= floor(r.z1 + HALF - EPS); k++) {
                if (this.shape(i, y, k).sharp) return true;
            }
        }
        return false;
    }

    // ---- searching ----

    /** The rectangle under a body here. A body against a wall can be a hair outside of the surface. */
    Rect find(double x, double y, double z, double slack) {
        Rect best = null;
        double least = Double.MAX_VALUE;
        for (int i = floor(x - slack); i <= floor(x + slack); i++) {
            for (int k = floor(z - slack); k <= floor(z + slack); k++) {
                for (int j = floor(y + EPS) - 1; j <= floor(y + EPS) + 1; j++) {
                    for (Rect r : this.tile(i, j, k)) {
                        if (!r.holds(x, z, slack + EPS) || Math.abs(r.y - y) > HOP) continue;
                        double gap = Math.hypot(x - Math.clamp(x, r.x0, r.x1), z - Math.clamp(z, r.z0, r.z1)) * 4 + Math.abs(r.y - y);
                        if (gap < least) {
                            least = gap;
                            best = r;
                        }
                    }
                }
            }
        }
        return best;
    }

    private static final class Visit {
        final Rect rect;
        double cost = Double.POSITIVE_INFINITY, x, z;
        Visit from;
        Portal by;
        boolean done;

        Visit(Rect rect) {
            this.rect = rect;
        }
    }

    private record Open(Visit visit, double cost, double total) implements Comparable<Open> {
        @Override
        public int compareTo(Open o) {
            return Double.compare(this.total, o.total);
        }
    }

    /** A place to pass. leap says that the way there is a hop or a drop, heading for (nx, nz). */
    record Mark(Point at, boolean leap, double nx, double nz) {
        Mark(Point at) {
            this(at, false, 0, 0);
        }
    }

    /** One search that can be spread over several ticks. */
    final class Search {
        final Point start, end;
        private final Object started = revision;
        private final Rect goal;
        private final Map<Rect, Visit> visits = new HashMap<>();
        private final PriorityQueue<Open> open = new PriorityQueue<>();
        private final int limit;
        private Visit found;
        int looked;

        Search(Point start, Point end, int limit) {
            Rect first = find(start.x, start.y, start.z, 0.35);
            this.goal = find(end.x, end.y, end.z, 0.75);
            this.limit = limit;
            this.start = first == null ? start : pull(first, start);
            this.end = this.goal == null ? end : pull(this.goal, end);
            if (first == null || this.goal == null) return;
            Visit visit = new Visit(first);
            visit.cost = 0;
            visit.x = this.start.x;
            visit.z = this.start.z;
            this.visits.put(first, visit);
            this.open.add(new Open(visit, 0, this.start.flat(this.end)));
        }

        /** True once there is an answer. */
        boolean run(int steps) {
            // A queued visit can still point through a portal in a tile that was removed.
            if (this.started != revision) return true;
            while (steps-- > 0 && this.found == null && this.looked < this.limit) {
                Open next = this.open.poll();
                if (next == null) return true;
                Visit at = next.visit;
                if (at.done || next.cost > at.cost + EPS) continue;
                at.done = true;
                this.looked++;
                if (at.rect == this.goal) {
                    this.found = at;
                    break;
                }
                for (Portal p : portals(at.rect)) this.reach(at, p);
            }
            return this.found != null || this.looked >= this.limit || this.open.isEmpty();
        }

        private void reach(Visit at, Portal p) {
            Visit to = this.visits.computeIfAbsent(p.to, Visit::new);
            if (to.done) return;
            // Cross where the straight line to the goal does, or as near to that as possible.
            double here = p.alongZ ? at.x : at.z, along = p.alongZ ? at.z : at.x;
            double far = p.alongZ ? this.end.x : this.end.z, side = p.alongZ ? this.end.z : this.end.x;
            double part = Math.abs(far - here) < EPS ? 0 : Math.clamp((p.line - here) / (far - here), 0, 1);
            double cross = Math.clamp(along + (side - along) * part, p.low, p.high);
            double x = p.alongZ ? p.line : cross, z = p.alongZ ? cross : p.line;
            double cost = at.cost + Math.hypot(x - at.x, z - at.z) * at.rect.rate + price(p);
            if (cost >= to.cost - EPS) return;
            to.cost = cost;
            to.x = x;
            to.z = z;
            to.from = at;
            to.by = p;
            this.open.add(new Open(to, cost, cost + Math.hypot(this.end.x - x, this.end.z - z)));
        }

        boolean arrived() {
            return this.started == revision && this.found != null;
        }

        /** The shortest line through the rectangles that were found, or an empty list. */
        List<Mark> route() {
            if (!this.arrived()) return List.of();
            List<Portal> way = new ArrayList<>();
            for (Visit v = this.found; v.by != null; v = v.from) way.add(v.by);
            Collections.reverse(way);
            return straighten(this.start, tighten(this.start, this.end, way));
        }
    }

    private static double price(Portal p) {
        return p.rise > STEP + EPS ? 1.0 : p.rise < -STEP - EPS ? 0.3 - p.rise * 0.3 : Math.abs(p.rise) * 0.3;
    }

    private static Point pull(Rect r, Point p) {
        return new Point(Math.clamp(p.x, r.x0, r.x1), r.y, Math.clamp(p.z, r.z0, r.z1));
    }

    /** How much of a route leads over ground that hurts a little. */
    double weak(Point start, List<Mark> marks) {
        double sum = 0;
        Point from = start;
        for (Mark mark : marks) {
            Point to = mark.at;
            int parts = Math.max(1, (int) Math.ceil(from.flat(to) / 0.2));
            for (int n = 0; n < parts; n++) {
                double part = (n + 0.5) / parts;
                int i = floor(from.x + (to.x - from.x) * part), j = floor(from.y + (to.y - from.y) * part + EPS), k = floor(from.z + (to.z - from.z) * part);
                if (this.shape(i, j, k).weak || this.shape(i, j - 1, k).weak) sum += from.flat(to) / parts;
            }
            from = to;
        }
        return sum;
    }

    /** Pulls a string tight through all borders. Hops and drops stay as marks of their own. */
    private static List<Mark> tighten(Point start, Point end, List<Portal> way) {
        int n = way.size();
        List<double[]> corners = funnel(start, end, way);
        // Where the tight string crosses each border.
        int leg = 0;
        List<Mark> marks = new ArrayList<>();
        for (int c = 1; c < corners.size(); c++) {
            double[] a = corners.get(c - 1), b = corners.get(c);
            int last = (int) b[2];
            for (; leg < last; leg++) {
                Portal p = way.get(leg);
                double here = p.alongZ ? a[0] : a[1], there = p.alongZ ? b[0] : b[1];
                double part = Math.abs(there - here) < EPS ? 1 : Math.clamp((p.line - here) / (there - here), 0, 1);
                double u = p.alongZ ? a[1] + (b[1] - a[1]) * part : a[0] + (b[0] - a[0]) * part;
                u = Math.clamp(u, p.low, p.high);
                if (p.leap()) {
                    double x = p.alongZ ? p.line : u, z = p.alongZ ? u : p.line;
                    marks.add(new Mark(new Point(x, p.to.y - p.rise, z)));
                    marks.add(new Mark(new Point(x, p.to.y, z), true, p.nx(), p.nz()));
                }
            }
            double y = last < n ? way.get(last).to.y - way.get(last).rise : end.y;
            marks.add(new Mark(new Point(b[0], y, b[1])));
        }
        return marks;
    }

    /** Leaves out corners that only come from the seams between rectangles on open ground. */
    private List<Mark> straighten(Point start, List<Mark> marks) {
        List<Mark> kept = new ArrayList<>();
        Point from = start;
        for (int i = 0; i < marks.size(); i++) {
            Mark mark = marks.get(i), after = i + 1 < marks.size() ? marks.get(i + 1) : null;
            if (!mark.leap && after != null && !after.leap && this.walk(from, after.at)) continue;
            kept.add(mark);
            from = mark.at;
        }
        return kept;
    }

    /** Corners of the tight string as {x, z, number of borders before it}. */
    private static List<double[]> funnel(Point start, Point end, List<Portal> way) {
        int n = way.size();
        double[][] left = new double[n + 1][], right = new double[n + 1][];
        double px = start.x, pz = start.z;
        for (int i = 0; i < n; i++) {
            Portal p = way.get(i);
            double room = Math.clamp((p.high - p.low) * 0.3, same(p.rise, 0) ? 0 : GRIP, 0.1);
            double[] a = p.alongZ ? new double[]{p.line, p.low + room} : new double[]{p.low + room, p.line};
            double[] b = p.alongZ ? new double[]{p.line, p.high - room} : new double[]{p.high - room, p.line};
            boolean first = p.nx() * (a[1] - b[1]) - p.nz() * (a[0] - b[0]) > 0;
            left[i] = first ? a : b;
            right[i] = first ? b : a;
        }
        left[n] = right[n] = new double[]{end.x, end.z};
        List<double[]> corners = new ArrayList<>();
        corners.add(new double[]{px, pz, 0});
        double[] apex = {px, pz}, l = apex, r = apex;
        int li = 0, ri = 0;
        for (int i = 0; i <= n; i++) {
            if (turn(apex, r, right[i]) >= 0) {
                if (equal(apex, r) || turn(apex, l, right[i]) < 0) {
                    r = right[i];
                    ri = i;
                } else {
                    corners.add(new double[]{l[0], l[1], li});
                    apex = l;
                    i = li;
                    r = l = apex;
                    ri = li;
                    continue;
                }
            }
            if (turn(apex, l, left[i]) <= 0) {
                if (equal(apex, l) || turn(apex, r, left[i]) > 0) {
                    l = left[i];
                    li = i;
                } else {
                    corners.add(new double[]{r[0], r[1], ri});
                    apex = r;
                    i = ri;
                    l = r = apex;
                    li = ri;
                }
            }
        }
        corners.add(new double[]{end.x, end.z, n});
        return corners;
    }

    private static boolean equal(double[] a, double[] b) {
        return Math.abs(a[0] - b[0]) < 1.0E-6 && Math.abs(a[1] - b[1]) < 1.0E-6;
    }

    /** Positive when c lies to the left of the line from a to b, looking down with z to the south. */
    private static double turn(double[] a, double[] b, double[] c) {
        return (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0]);
    }

    // ---- walking ----

    /** Whether a body can walk straight from here to there without a hop, a drop or a dearer place. */
    boolean walk(Point from, Point to) {
        Rect at = this.find(from.x, from.y, from.z, 0.35);
        if (at == null || Math.abs(at.y - from.y) > STEP) return false;
        Point p = pull(at, from);
        Rect last = this.find(to.x, to.y, to.z, 0.05);
        double dearest = Math.max(at.rate, last == null ? 1 : last.rate);
        double dx = to.x - p.x, dz = to.z - p.z;
        double part = 0;
        for (int n = 0; n < 400; n++) {
            if (at.holds(to.x, to.z, EPS)) return Math.abs(at.y - to.y) <= STEP;
            double tx = dx > EPS ? (at.x1 - p.x) / dx : dx < -EPS ? (at.x0 - p.x) / dx : Double.MAX_VALUE;
            double tz = dz > EPS ? (at.z1 - p.z) / dz : dz < -EPS ? (at.z0 - p.z) / dz : Double.MAX_VALUE;
            double t = Math.min(tx, tz);
            if (t > 1 || t < part - 1.0E-6) return false;
            part = Math.max(part, t);
            boolean alongZ = tx <= tz;
            double line = alongZ ? dx > 0 ? at.x1 : at.x0 : dz > 0 ? at.z1 : at.z0;
            double u = alongZ ? p.z + dz * t : p.x + dx * t;
            Rect next = null;
            for (Portal q : this.portals(at)) {
                if (q.alongZ == alongZ && same(q.line, line) && !q.leap()
                    && u >= q.low - (same(q.rise, 0) ? 1.0E-3 : -GRIP) && u <= q.high + (same(q.rise, 0) ? 1.0E-3 : -GRIP)) {
                    // At a corner, take the side that the line goes on to.
                    double slope = alongZ ? dz : dx;
                    if (next == null || slope > 0 && u > q.low - EPS && u < q.high - EPS || slope < 0 && u < q.high + EPS && u > q.low + EPS) next = q.to;
                }
            }
            if (next == null || next.rate > dearest) return false;
            at = next;
        }
        return false;
    }

    private static int floor(double v) {
        return (int) Math.floor(v);
    }
}
