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

    record Missing(int x, int z) {}

    // A straightened walk can skip several pads. The far end may still be
    // there after a command or a spreading fire removes the next foothold.
    // Recheck only the next few strides, including both shoulders.
    Missing interruption(double x, double y, double z, double tx, double tz) {
        double dx = tx - x, dz = tz - z, length = Math.hypot(dx, dz);
        if (length < .02) return null;
        double reach = Math.min(1.45, length);
        int n = (int) Math.ceil(reach / .25);
        for (int i = 1; i <= n; i++) {
            double u = reach * i / (length * n), px = x + dx * u, pz = z + dz * u;
            double top = floorAt(px, pz, y - STEP, y + STEP);
            if (Double.isNaN(top) || bad(floor(px), floor(pz), top) || !free(px, pz, top, top + TALL))
                return new Missing(floor(px), floor(pz));
            y = top;
        }
        return null;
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
        int lastX=0, lastZ=0, lastRight=0, lastBack=0, lastLow=0, lastHigh=0;
        for (int i = 1; i <= ticks; i++) {
            double next = i == ticks ? y1 : y + v;
            double low = Math.min(y, next), high = Math.max(y, next) + TALL;
            for (int k = 0; k <= 1; k++) {
                double u = (i - 1 + k) / (double) ticks;
                double x=x0+(x1-x0)*u, z=z0+(z1-z0)*u;
                if (!free(x,z,low,high)) return false;
                // Horizontal motion happens at the new height. The rear paw
                // sweeps vertically at the old position, not the new one.
                double margin=HALF+.02;
                int left=floor(x-margin), right=floor(x+margin), front=floor(z-margin), back=floor(z+margin);
                int foot=floor((k==0?low:next)+EPS), head=floor((k==0?high:next+TALL)-EPS);
                if (i==1 && k==0 || left!=lastX || right!=lastRight || front!=lastZ || back!=lastBack
                        || foot!=lastLow || head!=lastHigh) {
                    if (spill(left,right,front,back,foot,head)) return false;
                    lastX=left; lastRight=right; lastZ=front; lastBack=back; lastLow=foot; lastHigh=head;
                }
            }
            y = next;
            v = (v - .08) * .98;
        }
        return true;
    }

    // The short rising turn at a river corner passes very close to
    // the wall. In addition to arc(), test both orders of horizontal
    // collision resolution after each vertical step. Require dry air
    // throughout: a new current would change the flight time.
    boolean clearBankTurn(double x, double y, double z, double a, double b) {
        int ticks = flight(1);
        double v = .42, height = y, x0 = x, z0 = z;
        if (!dryAir(x, z, y, y + TALL)) return false;
        for (int k = 1; k <= ticks; k++) {
            height = k == ticks ? y + 1 : height + v;
            double x1 = x + (a - x) * k / ticks, z1 = z + (b - z) * k / ticks;
            if (!dryAir(x0, z1, height, height + TALL) || !dryAir(x1, z0, height, height + TALL)
                || !dryAir(x1, z1, height, height + TALL)) return false;
            x0 = x1;
            z0 = z1;
            v = (v - .08) * .98;
        }
        return true;
    }

    // A farther corner needs two blocks along the shore and one
    // inwards. Lead with the longer stride, then turn in. This changes
    // horizontal input only. Both the search and the live launch run
    // the same nine vertical steps at ordinary jump height.
    static double bankStride(double delta, double cross, double u) {
        return delta * u * (1 + (Math.abs(delta) > Math.abs(cross) ? .55 : -.78) * (1 - u));
    }

    boolean clearRisingTurn(double x, double y, double z, double a, double b) {
        int ticks = flight(1);
        double v = .42, height = y, x0 = x, z0 = z;
        for (int k = 1; k <= ticks; k++) {
            double next = k == ticks ? y + 1 : height + v;
            double x1 = x + bankStride(a - x, b - z, (double) k / ticks);
            double z1 = z + bankStride(b - z, a - x, (double) k / ticks);
            if (Math.hypot(x1 - x0, z1 - z0) > AtlasSearch.REACH
                    || !dryAir(x0, z0, Math.min(height, next), Math.max(height, next) + TALL)
                    || !dryAir(x0, z1, next, next + TALL) || !dryAir(x1, z0, next, next + TALL)
                    || !dryAir(x1, z1, next, next + TALL)) return false;
            x0 = x1;
            z0 = z1;
            height = next;
            v = (v - .08) * .98;
        }
        return true;
    }

    // A steering correction uses the air drag of a dry jump. Check both
    // direct contact and fluid that could reach it from a neighbour.
    boolean dryAir(double x, double z, double low, double high) {
        if (!free(x, z, low, high)) return false;
        int left = floor(x - HALF), right = floor(x + HALF), front = floor(z - HALF), back = floor(z + HALF);
        int feet = floor(low + EPS), head = floor(high - EPS);
        for (int i = left; i <= right; i++) for (int j = front; j <= back; j++)
            for (int h = feet; h <= head; h++) if (cells.at(i, h, j).water) return false;
        return !spill(left, right, front, back, feet, head);
    }

    // A flow can advance sideways into the body between takeoff and touchdown.
    // Only a neighbour of the actual flight volume, at that tick's height, counts.
    private boolean spill(int left,int right,int front,int back,int low,int high) {
        for (int x=left;x<=right;x++) for (int z=front;z<=back;z++) for (int y=low;y<=high;y++) {
            if (!cells.at(x,y,z).clear) continue;
            AtlasCell above=cells.at(x,y+1,z);
            if (above==AtlasCell.LAVA || above==AtlasCell.FLOW || sideways(x-1,y,z) || sideways(x+1,y,z)
                    || sideways(x,y,z-1) || sideways(x,y,z+1)) return true;
        }
        return false;
    }

    // Fluid already spilling down a shaft does not start a new fan in midair.
    // The occupied column remains forbidden at every height.
    private boolean sideways(int x,int y,int z) {
        AtlasCell cell=cells.at(x,y,z);
        return cell==AtlasCell.LAVA || cell==AtlasCell.FLOW && cells.at(x,y-1,z).boxes.length>0;
    }

    // A pad at a block centre needs the same dry margin as Heat.arc. Check the
    // copied world during search too, so the next request can find a different lip.
    boolean hotLip(int x, int y, int z) {
        return hotLip(x,y,z,0,0);
    }

    // The only heat from which a launch can open the distance without
    // crossing an edge is a flame diagonally behind the takeoff.
    static boolean behind(int x,int z,int dx,int dz) {
        return Math.abs(x)==1 && Math.abs(z)==1 && x*dx<=0 && z*dz<=0 && (dx!=0 || dz!=0);
    }

    boolean hotLip(int x,int y,int z,int dx,int dz) {
        for (int i=x-1;i<=x+1;i++) for (int j=z-1;j<=z+1;j++)
            for (int h=y-1;h<=y+1;h++) {
                AtlasCell cell=cells.at(i,h,j);
                if (cell==AtlasCell.FIRE && h==y && behind(i-x,j-z,dx,dz)) continue;
                if (cell==AtlasCell.FIRE || cell==AtlasCell.HOT || cell==AtlasCell.LAVA || cell==AtlasCell.FLOW) return true;
            }
        return false;
    }

    // Match the column sweep in Heat.arc when choosing a diagonal. Its
    // shoulders can pass over a flame hidden below a neighbouring ledge
    // even though the centre line only crosses air and stone.
    boolean hotDiagonal(double x, double z, double a, double b, double feet) {
        if (x == a || z == b) return false;
        int foot = floor(feet), top = floor(feet + 1.28 + TALL);
        double half = HALF + .12;
        int n = (int)Math.ceil(Math.hypot(a - x, b - z) * 5);
        int left = 0, right = -1, back = 0, front = -1;
        for (int i = 0; i <= n; i++) {
            double px = x + (a - x) * i / n, pz = z + (b - z) * i / n;
            int lo = floor(px - half), hi = floor(px + half);
            int near = floor(pz - half), far = floor(pz + half);
            for (int u = lo; u <= hi; u++) for (int v = near; v <= far; v++) {
                if (u >= left && u <= right && v >= back && v <= front) continue;
                for (int h = top; h >= foot - 12; h--) {
                    AtlasCell cell = cells.at(u, h, v);
                    if (cell == AtlasCell.FIRE || cell == AtlasCell.HOT || cell == AtlasCell.LAVA || cell == AtlasCell.FLOW) return true;
                    if (h < foot && (cell.boxes.length > 0 || cell.water)) break;
                }
            }
            left = lo; right = hi; back = near; front = far;
        }
        return false;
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
