package dev.trailfang;

/**
 * Where the body of an adult wolf fits and what carries it, from collision boxes alone.
 * The same questions are asked of the stored ground, on a thread of its own, and of the live world.
 */
final class AtlasBody {
    interface Cells {
        AtlasCell at(int x, int y, int z);
    }

    /** Half the width of a wolf and its height, with room for rounding. A ladder leaves .3125. */
    static final double HALF = .305, TALL = .87;
    /** A wolf that heads for something further off keeps this much to its sides. */
    private static final double WIDE = .4;
    /** A wolf walks up this much, and jumps up that much. */
    static final double STEP = .6, HOP = 1.13;
    static final double BLOCKED = -1, GAP = -2;
    private static final double EPS = 1.0E-4;

    private final Cells cells;

    AtlasBody(Cells cells) {
        this.cells = cells;
    }

    AtlasCell at(int x, int y, int z) {
        return cells.at(x, y, z);
    }

    static int floor(double v) {
        return (int) Math.floor(v);
    }

    /** The highest top under the feet between two heights, or NaN. */
    double floorAt(double px, double pz, double low, double high) {
        double best = Double.NaN;
        for (int x = floor(px - HALF); x <= floor(px + HALF); x++) for (int z = floor(pz - HALF); z <= floor(pz + HALF); z++) {
            for (int y = floor(high + EPS); y >= floor(low - EPS) - 1; y--) {
                double[] b = cells.at(x, y, z).boxes;
                for (int i = 0; i < b.length; i += 6) {
                    double top = y + b[i + 4];
                    if (top > high + EPS || top < low - EPS || top <= best || !over(b, i, x, z, px, pz, HALF)) continue;
                    best = top;
                }
            }
        }
        return best;
    }

    private static boolean over(double[] b, int i, int x, int z, double px, double pz, double half) {
        return x + b[i] < px + half - EPS && x + b[i + 3] > px - half + EPS
            && z + b[i + 2] < pz + half - EPS && z + b[i + 5] > pz - half + EPS;
    }

    /** Whether nothing solid or harmful is in the way of a body between two heights. */
    boolean free(double px, double pz, double low, double high) {
        return this.free(px, pz, low, high, HALF);
    }

    private boolean free(double px, double pz, double low, double high, double half) {
        for (int x = floor(px - half); x <= floor(px + half); x++) for (int z = floor(pz - half); z <= floor(pz + half); z++) {
            // A fence reaches half a block into the space above it.
            for (int y = floor(low + EPS) - 1; y <= floor(high - EPS); y++) {
                AtlasCell c = cells.at(x, y, z);
                if (c.danger && y >= floor(low + EPS)) return false;
                double[] b = c.boxes;
                for (int i = 0; i < b.length; i += 6) {
                    if (y + b[i + 4] > low + EPS && y + b[i + 1] < high - EPS && over(b, i, x, z, px, pz, half)) return false;
                }
            }
        }
        return true;
    }

    /** Whether the place rests on something that burns, pricks or is only a post. */
    private boolean bad(int x, int z, double top) {
        for (int y = floor(top - EPS); y >= floor(top - EPS) - 1; y--) {
            AtlasCell c = cells.at(x, y, z);
            if (c.boxes.length == 0) continue;
            double highest = 0;
            for (int i = 4; i < c.boxes.length; i += 6) highest = Math.max(highest, y + c.boxes[i]);
            if (highest >= top - EPS) return c.danger || c.poor;
        }
        return false;
    }

    /** The highest place to stand in the middle of this column between two heights, or NaN. */
    double stand(int x, int z, double low, double high) {
        double px = x + .5, pz = z + .5, top = high;
        for (int tries = 0; tries < 4; tries++) {
            top = floorAt(px, pz, low, top);
            if (Double.isNaN(top)) return top;
            if (!bad(x, z, top) && free(px, pz, top, top + TALL)) return top;
            top -= .01;
        }
        return Double.NaN;
    }

    /** A full block with two empty ones above it. */
    boolean plain(int x, int y, int z) {
        return cells.at(x, y - 1, z).cube && cells.at(x, y, z).clear && cells.at(x, y + 1, z).clear;
    }

    /**
     * Carries the body along a straight line. The result is the highest single rise on the way,
     * BLOCKED, or GAP when nothing holds it up for a moment before the end.
     */
    double sweep(double x0, double y0, double z0, double x1, double y1, double z1) {
        return this.sweep(x0, y0, z0, x1, y1, z1, HALF);
    }

    /** The same with room to spare, for a line across several blocks. */
    double broad(double x0, double y0, double z0, double x1, double y1, double z1) {
        return this.sweep(x0, y0, z0, x1, y1, z1, WIDE);
    }

    private double sweep(double x0, double y0, double z0, double x1, double y1, double z1, double half) {
        double length = Math.hypot(x1 - x0, z1 - z0);
        int n = Math.max(1, (int) Math.ceil(length / .2));
        double h = y0, most = 0, bx = x0, bz = z0;
        for (int k = 1; k <= n; k++) {
            double u = (double) k / n, px = x0 + (x1 - x0) * u, pz = z0 + (z1 - z0) * u;
            double t = floorAt(px, pz, h - STEP, h + HOP);
            if (Double.isNaN(t)) {
                // Over the edge. What is left of the way has to be open down to the end.
                if (y1 > h - STEP) return GAP;
                for (; k <= n; k++) {
                    u = (double) k / n;
                    if (!free(x0 + (x1 - x0) * u, z0 + (z1 - z0) * u, k == n ? y1 : h - .1, h + TALL, half)) return BLOCKED;
                }
                return most;
            }
            double rise = t - h;
            if (rise > STEP) {
                if (!free(bx, bz, h, t + TALL, half)) return BLOCKED;
                most = Math.max(most, rise);
            } else if (rise > 0) most = Math.max(most, rise);
            h = t;
            if (!free(px, pz, h, h + TALL, half)) return BLOCKED;
            bx = px;
            bz = pz;
        }
        return Math.abs(h - y1) < .15 ? most : y1 < h - STEP ? most : BLOCKED;
    }

    /** Ticks until a jump comes down to this height above the start, or zero if it never gets there. */
    static int flight(double rise) {
        double y = 0, v = .42, peak = 0;
        for (int tick = 1; tick <= 40; tick++) {
            y += v;
            peak = Math.max(peak, y);
            if (v < 0 && y <= rise + .001) return peak >= rise ? tick : 0;
            v = (v - .08) * .98;
        }
        return 0;
    }

    /** The whole body along a jump, tick by tick. The server moves it up before it moves it on. */
    boolean arc(double x0, double y0, double z0, double x1, double y1, double z1, int ticks) {
        double y = y0, v = .42;
        for (int i = 1; i <= ticks; i++) {
            double next = i == ticks ? y1 : y + v;
            double low = Math.min(y, next), high = Math.max(y, next) + TALL;
            for (int k = 0; k <= 1; k++) {
                double u = (i - 1 + k) / (double) ticks;
                if (!free(x0 + (x1 - x0) * u, z0 + (z1 - z0) * u, i == ticks || i == 1 ? Math.max(low, i == 1 ? y0 : y1) : low, high)) return false;
            }
            y = next;
            v = (v - .08) * .98;
        }
        return true;
    }

    /** Nobody jumps over fire or lava. The next push of a mob would be the last. */
    boolean burning(int x, int z, int a, int b, double feet) {
        int steps = Math.max(Math.abs(a - x), Math.abs(b - z));
        int y = floor(feet + .01);
        for (int i = 1; i < steps; i++) {
            int px = x + Math.round((a - x) * (float) i / steps), pz = z + Math.round((b - z) * (float) i / steps);
            for (int k = 1; k <= 12; k++) {
                AtlasCell c = cells.at(px, y - k, pz);
                if (c.danger) return true;
                if (c.boxes.length > 0 || c.water) break;
            }
        }
        return false;
    }
}
