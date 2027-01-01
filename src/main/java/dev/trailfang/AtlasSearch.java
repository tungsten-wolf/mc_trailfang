package dev.trailfang;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Looks for a way through walls, floors, water and gaps at once. All costs are ticks, so walking round, climbing,
 * swimming and jumping compete by the time they take. Knows nothing of the server and runs on any thread.
 */
final class AtlasSearch {
    enum Mode { GROUND, WATER, CLIMB }
    enum Way { WALK, HOP, DROP, LEAP, SWIM, CLIMB }
    enum End { FOUND, CLOSED, LIMIT }

    /** Usually the block centre. A rising leap can use the two facing edges instead. */
    record Pad(double x, double y, double z, Mode mode, Way way, double ticks, boolean edge) {
        boolean onRim() {
            return x!=AtlasBody.floor(x)+.5 || z!=AtlasBody.floor(z)+.5;
        }

        Pad atRim(double x,double z) {
            return new Pad(x,y,z,mode,way,ticks,true);
        }
    }
    record Request(int x, int z, double y, int gx, int gz, double gy, boolean jump, boolean climb, boolean dive,
                   int leapDrop, int limit, int leapDetour, boolean spreading, boolean bankRise, int hardDrop) {
        Request(int x, int z, double y, int gx, int gz, double gy, boolean jump, boolean climb, boolean dive,
                int leapDrop, int limit, int leapDetour, boolean spreading, boolean bankRise) {
            this(x,z,y,gx,gz,gy,jump,climb,dive,leapDrop,limit,leapDetour,spreading,bankRise,0);
        }
        Request(int x, int z, double y, int gx, int gz, double gy, boolean jump, boolean climb, boolean dive,
                int leapDrop, int limit, int leapDetour, boolean spreading) {
            this(x,z,y,gx,gz,gy,jump,climb,dive,leapDrop,limit,leapDetour,spreading,false);
        }
        Request(int x, int z, double y, int gx, int gz, double gy, boolean jump, boolean climb, boolean dive,
                int leapDrop, int limit, int leapDetour) {
            this(x,z,y,gx,gz,gy,jump,climb,dive,leapDrop,limit,leapDetour,false);
        }
        Request(int x, int z, double y, int gx, int gz, double gy, boolean jump, boolean climb, boolean dive,
                int leapDrop, int limit) {
            this(x, z, y, gx, gz, gy, jump, climb, dive, leapDrop, limit, 0);
        }
    }
    record Result(End end, List<Pad> pads, double ticks, int expanded) {}

    /** Ticks for one block. Walking is what a wolf that catches up with its owner does. */
    static final double WALK = 3.3, SWIM = 9.5, CLIMB = 6.7, RISE = 7.5, LIFT = 3;
    /** Falls that do not hurt. */
    static final int SOFT = 3;
    /** What one fall that hurts is worth in walking. Counts for the choice only, not for the time of arrival. */
    static final double HARM = 400;
    /** Water takes the fall out of any height, but nobody looks for one deeper than this. */
    static final int DIVE = 40;
    /** The same speed in the air as every other jump over a gap. */
    static final double REACH = .36;
    private static final int REGION = 250;
    private static final int[] DX = {1, 0, -1, 0, 1, -1, -1, 1};
    private static final int[] DZ = {0, 1, 0, -1, 1, 1, -1, -1};
    private static final double BIAS = 1.15;

    private final AtlasBody body;
    private final Request ask;
    private int count;
    private int[] nx = new int[1024], nz = new int[1024], ny = new int[1024], from = new int[1024];
    private byte[] mode = new byte[1024], how = new byte[1024];
    private boolean[] done = new boolean[1024], edge = new boolean[1024];
    private float[] cost = new float[1024];
    private long[] keys = new long[4096];
    private int[] slots = new int[4096];
    private int[] heap = new int[1024];
    private float[] rank = new float[1024];
    private int waiting;

    AtlasSearch(AtlasBody body, Request ask) {
        this.body = body;
        this.ask = ask;
    }

    private static int cell(int sixteenths) {
        return Math.floorDiv(sixteenths, 16);
    }

    private static int round(double y) {
        return (int) Math.round(y * 16);
    }

    Result run() {
        return run(null);
    }

    Result run(BooleanSupplier obsolete) {
        Mode first = this.start();
        if (first == null) return new Result(End.CLOSED, List.of(), 0, 0);
        int expanded = 0;
        while (this.waiting > 0) {
            int n = this.poll();
            if (this.done[n]) continue;
            this.done[n] = true;
            if (this.arrived(n)) {
                var path = this.route(n);
                return new Result(End.FOUND, path, path.getLast().ticks(), expanded);
            }
            if (++expanded > this.ask.limit) return new Result(End.LIMIT, List.of(), 0, expanded);
            // The final reader may have stepped ashore or selected a
            // different target while this search was using the worker.
            if ((expanded & 15) == 0 && (Thread.currentThread().isInterrupted()
                    || obsolete != null && obsolete.getAsBoolean()))
                return new Result(End.LIMIT, List.of(), 0, expanded);
            switch (Mode.values()[this.mode[n]]) {
                case GROUND -> this.ground(n);
                case WATER -> this.water(n);
                case CLIMB -> this.climb(n);
            }
        }
        return new Result(End.CLOSED, List.of(), 0, expanded);
    }

    private Mode start() {
        int x = this.ask.x, z = this.ask.z, y = AtlasBody.floor(this.ask.y + .1);
        if (this.body.at(x, y, z).climb && this.fits(x, y, z)) {
            this.visit(x, z, 16 * y, Mode.CLIMB, Way.CLIMB, -1, 0);
            return Mode.CLIMB;
        }
        if (this.body.at(x, y, z).water) {
            while (this.body.at(x, y + 1, z).water && y < this.ask.y + 12) y++;
            this.visit(x, z, 16 * y, Mode.WATER, Way.SWIM, -1, 0);
            return Mode.WATER;
        }
        double t = this.body.stand(x, z, this.ask.y - 1.2, this.ask.y + .7);
        if (Double.isNaN(t)) return null;
        this.visit(x, z, round(t), Mode.GROUND, Way.WALK, -1, 0);
        return Mode.GROUND;
    }

    /** Next to the target, with nothing between. */
    private boolean arrived(int n) {
        int dx = this.nx[n] - this.ask.gx, dz = this.nz[n] - this.ask.gz;
        double y = this.ny[n] / 16.0;
        if (Math.abs(dx) > 1 || Math.abs(dz) > 1 || Math.abs(y - this.ask.gy) > 1.3) return false;
        if (dx == 0 && dz == 0) return this.mode[n] != Mode.CLIMB.ordinal() || Math.abs(y - this.ask.gy) < .3;
        if (this.mode[n] == Mode.CLIMB.ordinal()) return false;
        double at = Math.max(y, this.ask.gy);
        return this.body.free(this.ask.gx + .5 + dx * .5, this.ask.gz + .5 + dz * .5, at + .3, at + .8);
    }

    static boolean hurts(double from, Pad to) {
        return to.way == Way.DROP && to.mode == Mode.GROUND && from - to.y > SOFT + .01;
    }

    static int hurtful(List<Pad> pads) {
        int falls = 0;
        for (int i = 1; i < pads.size(); i++) if (hurts(pads.get(i - 1).y, pads.get(i))) falls++;
        return falls;
    }

    private List<Pad> route(int n) {
        List<Pad> pads = new ArrayList<>();
        for (int i = n; i >= 0; i = this.from[i]) {
            pads.add(new Pad(this.nx[i] + .5, this.ny[i] / 16.0, this.nz[i] + .5, Mode.values()[this.mode[i]],
                Way.values()[this.how[i]], this.cost[i], this.edge[i]));
        }
        Collections.reverse(pads);
        // The preference affects path selection only. Keep the same arrival
        // estimate and recall timeout on a route with an unavoidable jump.
        if (ask.leapDetour != 0 || ask.hardDrop > 0) {
            double preference = 0;
            for (int i = 1; i < pads.size(); i++) {
                Pad p = pads.get(i);
                if (p.way == Way.LEAP) preference += ask.leapDetour * WALK;
                if (hurts(pads.get(i - 1).y, p)) preference += HARM;
                if (preference != 0) pads.set(i, new Pad(p.x, p.y, p.z, p.mode, p.way, p.ticks - preference, p.edge));
            }
        }
        // Keep one search node per block. Only reconstruct the sub-block
        // positions for a rising leap that could not start at the centre.
        for (int i=1;i<pads.size();i++) {
            Pad lip=pads.get(i-1), end=pads.get(i);
            if (end.way()!=Way.LEAP) continue;
            int dx=(int)(end.x()-lip.x()),dz=(int)(end.z()-lip.z());
            if (end.y == lip.y + 1 && (Math.abs(dx) * Math.abs(dz) == 1
                    || ask.bankRise && Math.abs(dx) * Math.abs(dz) == 2)) {
                // Reach the shelf first. This can be a hop out of water.
                // Walk to the launch point, then off the landing lip.
                Rim turn = Math.abs(dx) == 1 && Math.abs(dz) == 1
                    ? bend(body, AtlasBody.floor(lip.x), (int)lip.y, AtlasBody.floor(lip.z), dx, dz)
                    : rise(body, AtlasBody.floor(lip.x), (int)lip.y, AtlasBody.floor(lip.z), dx, dz);
                if (turn != null) {
                    pads.add(i++, new Pad(turn.x, lip.y, turn.z, Mode.GROUND, Way.WALK, lip.ticks + 4, true));
                    pads.set(i, new Pad(turn.a, end.y, turn.b, Mode.GROUND, Way.LEAP, end.ticks - 3, true));
                    pads.add(++i, new Pad(end.x, end.y, end.z, Mode.GROUND, Way.WALK, end.ticks, true));
                }
                continue;
            }
            if (lip.way()!=Way.WALK) continue;
            if (Math.hypot(dx,dz)<=REACH*AtlasBody.flight(end.y()-lip.y())) continue;
            Rim path=rim(AtlasBody.floor(lip.x()),lip.y(),AtlasBody.floor(lip.z()),dx,dz,end.y());
            if (path!=null) {
                pads.set(i-1,lip.atRim(path.x,path.z));
                pads.set(i,end.atRim(path.a,path.b));
                // A second leap was tested from the centre of this block.
                // Keep a short walk in between, even if the landing and the
                // next takeoff share a column. Both positions are on plain ground.
                if (i + 1 < pads.size() && pads.get(i + 1).way == Way.LEAP)
                    pads.add(++i, new Pad(end.x, end.y, end.z, Mode.GROUND, Way.WALK, end.ticks + 1, true));
            }
        }
        return List.copyOf(pads);
    }

    // ---- open and closed places

    private static long key(int dx, int y, int dz, int mode) {
        return ((long) (dx + 512) << 32) | ((long) (dz + 512) << 20) | ((long) (y + 2048 * 4) << 44) | (mode + 1);
    }

    private int find(long key) {
        int mask = this.keys.length - 1;
        int i = (int) (key * 0x9E3779B97F4A7C15L >>> 40) & mask;
        while (this.keys[i] != 0 && this.keys[i] != key) i = i + 1 & mask;
        return i;
    }

    private void visit(int x, int z, int y, Mode to, Way way, int parent, double g) {
        if (g == Double.POSITIVE_INFINITY) return;
        int dx = x - this.ask.x, dz = z - this.ask.z;
        if (Math.abs(dx) > REGION || Math.abs(dz) > REGION) return;
        long key = key(dx, y, dz, to.ordinal());
        int slot = this.find(key);
        int n;
        if (this.keys[slot] == key) {
            n = this.slots[slot];
            if (this.done[n] || this.cost[n] <= g + 1.0E-3) return;
        } else {
            if (this.count == this.nx.length) this.grow();
            n = this.count++;
            this.nx[n] = x;
            this.nz[n] = z;
            this.ny[n] = y;
            this.mode[n] = (byte) to.ordinal();
            this.keys[slot] = key;
            this.slots[slot] = n;
            if (this.count * 2 > this.keys.length) this.rehash();
        }
        this.cost[n] = (float) g;
        this.from[n] = parent;
        this.how[n] = (byte) way.ordinal();
        double ox = Math.abs(x - this.ask.gx), oz = Math.abs(z - this.ask.gz);
        double flat = Math.max(ox, oz) + .414 * Math.min(ox, oz);
        double h = WALK * flat + 1.6 * Math.max(0, Math.abs(y / 16.0 - this.ask.gy) - flat * .5);
        this.push(n, (float) (g + BIAS * h));
    }

    private void grow() {
        int size = this.count * 2;
        this.nx = Arrays.copyOf(this.nx, size);
        this.nz = Arrays.copyOf(this.nz, size);
        this.ny = Arrays.copyOf(this.ny, size);
        this.from = Arrays.copyOf(this.from, size);
        this.mode = Arrays.copyOf(this.mode, size);
        this.how = Arrays.copyOf(this.how, size);
        this.done = Arrays.copyOf(this.done, size);
        this.edge = Arrays.copyOf(this.edge, size);
        this.cost = Arrays.copyOf(this.cost, size);
    }

    private void rehash() {
        long[] old = this.keys;
        int[] values = this.slots;
        this.keys = new long[old.length * 2];
        this.slots = new int[old.length * 2];
        for (int i = 0; i < old.length; i++) if (old[i] != 0) {
            int slot = this.find(old[i]);
            this.keys[slot] = old[i];
            this.slots[slot] = values[i];
        }
    }

    private void push(int n, float score) {
        if (this.waiting == this.heap.length) {
            this.heap = Arrays.copyOf(this.heap, this.waiting * 2);
            this.rank = Arrays.copyOf(this.rank, this.waiting * 2);
        }
        int i = this.waiting++;
        while (i > 0) {
            int up = (i - 1) >> 1;
            if (this.rank[up] <= score) break;
            this.heap[i] = this.heap[up];
            this.rank[i] = this.rank[up];
            i = up;
        }
        this.heap[i] = n;
        this.rank[i] = score;
    }

    private int poll() {
        int top = this.heap[0], last = this.heap[--this.waiting];
        float score = this.rank[this.waiting];
        int i = 0;
        while (true) {
            int k = 2 * i + 1;
            if (k >= this.waiting) break;
            if (k + 1 < this.waiting && this.rank[k + 1] < this.rank[k]) k++;
            if (this.rank[k] >= score) break;
            this.heap[i] = this.heap[k];
            this.rank[i] = this.rank[k];
            i = k;
        }
        this.heap[i] = last;
        this.rank[i] = score;
        return top;
    }

    // ---- where one can go from here

    private boolean fits(int x, int y, int z) {
        return this.body.free(x + .5, z + .5, y, y + AtlasBody.TALL);
    }

    private boolean surface(int x, int y, int z) {
        AtlasCell c = this.body.at(x, y, z);
        return c.water && !c.danger && !this.body.at(x, y + 1, z).water;
    }

    /** Fire beside this place, or lava that one step to the side leads into. */
    private boolean hot(int x, int y, int z) {
        AtlasCell c = this.body.at(x, y, z);
        return c.danger || c.clear && this.body.at(x, y - 1, z).danger;
    }

    /** Extra time for a place beside something hot. With that on both sides it is no way at all. */
    private double heat(int x, int y, int z) {
        // While swimming the shoulders ride one cell above the river bed.
        // A fire on the bank can spread into the air above the water.
        if (this.body.at(x,y,z).water) {
            // Avoid a sequence of drops to the river bed while a surface path exists.
            if (this.body.at(x,y+1,z).water) return SWIM*2;
            if (this.body.hotLip(x,y+1,z)) return 24;
        }
        boolean near = false;
        for (int i = 0; i < 4; i++) if (this.hot(x + DX[i], y, z + DZ[i])) {
            if (this.hot(x - DX[i], y, z - DZ[i])) return Double.POSITIVE_INFINITY;
            near = true;
        }
        for (int i = 4; i < 8 && !near; i++) near = this.body.at(x + DX[i], y, z + DZ[i]).danger;
        // A dry shoulder further around the rim often avoids several rejected
        // steps. Retain a way out for an animal already within the margin.
        // A new flow can claim the next row while walking to the lip.
        // Leave a one-step buffer if there is enough width on the bank.
        if (!near && ask.spreading) {
            for (int i = -2; i <= 2; i++) for (int j = -2; j <= 2; j++) {
                if (Math.max(Math.abs(i),Math.abs(j)) != 2) continue;
                var edge = body.at(x + i, y, z + j);
                if (edge == AtlasCell.FLOW || edge == AtlasCell.LAVA) return 9;
            }
        }
        return !near ? 0 : this.body.hotLip(x,y,z) ? 32 : 8;
    }

    private double turn(int n, int dx, int dz) {
        int p = this.from[n];
        return p < 0 || (this.nx[n] - this.nx[p]) * dz == (this.nz[n] - this.nz[p]) * dx ? 0 : .5;
    }

    private void ground(int n) {
        int x = this.nx[n], z = this.nz[n], top = this.ny[n], y = cell(top);
        double feet = top / 16.0;
        double base = this.cost[n];
        boolean flat = top % 16 == 0 && this.body.plain(x, y, z);
        boolean[] level = new boolean[4];
        int open = 0;
        for (int i = 0; i < 4; i++) {
            int a = x + DX[i], b = z + DZ[i];
            if (flat && this.body.plain(a, y, b)) {
                level[i] = true;
                this.visit(a, b, top, Mode.GROUND, Way.WALK, n, base + WALK + this.turn(n, DX[i], DZ[i]) + this.heat(a, y, b));
                continue;
            }
            if (!this.beside(n, a, b, feet, base + this.turn(n, DX[i], DZ[i]))) open |= 1 << i;
            else {
                double t = this.body.stand(a, b, feet - AtlasBody.STEP, feet + AtlasBody.STEP);
                level[i] = !Double.isNaN(t);
            }
        }
        if (open != 0) this.edge[n] = true;
        if (flat && ask.bankRise && ask.jump && ask.gy > y + 1.3) {
            for (int i = 0; i < 4; i++) {
                int u = DX[i], v = DZ[i];
                if (!body.at(x + u, y - 1, z + v).water) continue;
                for (int side = -1; side <= 1; side += 2) {
                    int dx = 2 * u + side * v, dz = 2 * v + side * u;
                    if (rise(body, x, y, z, dx, dz) == null) continue;
                    double price = base + 24 + ask.leapDetour * WALK + heat(x + dx, y + 1, z + dz);
                    visit(x + dx, z + dz, top + 16, Mode.GROUND, Way.LEAP, n, price);
                }
            }
        }
        for (int i = 4; i < 8; i++) {
            // Walking across a corner needs support on both sides.
            // The water exit below is a jump with a separate takeoff.
            int side = DX[i] > 0 ? 0 : 2, other = DZ[i] > 0 ? 1 : 3;
            if (!level[side] || !level[other]) {
                if (flat && ask.jump && !level[side] && !level[other] && bend(body, x, y, z, DX[i], DZ[i]) != null) {
                    int a = x + DX[i], b = z + DZ[i];
                    double price = base + 20 + ask.leapDetour * WALK + heat(a, y + 1, b);
                    visit(a, b, top + 16, Mode.GROUND, Way.LEAP, n, price);
                }
                continue;
            }
            int a = x + DX[i], b = z + DZ[i];
            double price = base + WALK * 1.4142 + this.turn(n, DX[i], DZ[i]);
            if (flat && this.body.plain(a, y, b) && this.body.plain(x + DX[i], y, z) && this.body.plain(x, y, z + DZ[i])) {
                this.visit(a, b, top, Mode.GROUND, Way.WALK, n, price + this.heat(a, y, b));
                continue;
            }
            double t = this.body.stand(a, b, feet - AtlasBody.STEP, feet + AtlasBody.STEP);
            if (Double.isNaN(t)) continue;
            double rise = this.body.sweep(x + .5, feet, z + .5, a + .5, t, b + .5);
            if (rise >= 0 && rise <= AtlasBody.STEP) this.visit(a, b, round(t), Mode.GROUND, Way.WALK, n, price + this.heat(a, y, b));
        }
        if (this.ask.climb && this.body.at(x, y, z).climb && this.fits(x, y, z)) this.visit(x, z, 16 * y, Mode.CLIMB, Way.CLIMB, n, base + 1);
        if (this.body.at(x, y, z).water && !this.body.at(x, y, z).danger && this.fits(x, y, z)) this.visit(x, z, 16 * y, Mode.WATER, Way.SWIM, n, base + 1);
        if (open != 0 && this.ask.jump) this.leaps(n, x, z, feet, base, open);
    }

    /** One step to a neighbour. False when the ground ends there. */
    private boolean beside(int n, int a, int b, double feet, double base) {
        double x = this.nx[n] + .5, z = this.nz[n] + .5;
        int y = AtlasBody.floor(feet + 1.0E-4);
        double t = this.body.stand(a, b, feet - 1.1, feet + AtlasBody.HOP);
        // A shelf overhead may hide the floor below it.
        if (!Double.isNaN(t) && t > feet + AtlasBody.STEP && this.body.sweep(x, feet, z, a + .5, t, b + .5) < 0)
            t = this.body.stand(a, b, feet - 1.1, feet + AtlasBody.STEP);
        if (this.ask.climb) for (int up = 0; up >= -1; up--) {
            int k = y + up;
            if (this.body.at(a, k, b).climb && this.fits(a, k, b)
                    && this.body.free((x + a + .5) / 2, (z + b + .5) / 2, feet, feet + AtlasBody.TALL)
                    && this.body.free(a + .5, b + .5, Math.min(k, feet), feet + AtlasBody.TALL))
                this.visit(a, b, 16 * k, Mode.CLIMB, Way.CLIMB, n, base + WALK + 2);
        }
        if (!Double.isNaN(t)) {
            int k = AtlasBody.floor(t + 1.0E-4);
            AtlasCell in = this.body.at(a, k, b);
            double rise = this.body.sweep(x, feet, z, a + .5, t, b + .5);
            if (rise >= 0) {
                boolean hop = rise > AtlasBody.STEP, drop = t < feet - AtlasBody.STEP;
                double price = WALK * this.body.at(a, AtlasBody.floor(t - .05), b).drag * (in.water ? 1.7 : 1)
                    + (hop ? 3 : drop ? 2 : rise > .3 ? .6 : 0) + this.heat(a, k, b);
                this.visit(a, b, round(t), Mode.GROUND, hop ? Way.HOP : drop ? Way.DROP : Way.WALK, n, base + price);
            }
            // The foot of a waterfall, or a column of bubbles over its sunken block.
            for (int w = k; w <= k + 1 && w <= y; w++) {
                AtlasCell pool = this.body.at(a, w, b);
                if (!pool.water || pool.danger || !this.fits(a, w, b)) continue;
                this.visit(a, b, 16 * w, Mode.WATER, Way.SWIM, n, base + SWIM);
                break;
            }
            return true;
        }
        AtlasCell side = this.body.at(a, y, b);
        if (side.water) {
            if (this.fits(a, y, b)) this.visit(a, b, 16 * y, Mode.WATER, Way.SWIM, n, base + SWIM);
            return true;
        }
        if (!this.body.free(a + .5, b + .5, feet, feet + AtlasBody.TALL)) return true;
        this.falls(n, a, b, feet, base);
        return false;
    }

    /** Over the edge, down to the ground or into the water. */
    private void falls(int n, int a, int b, double feet, double base) {
        int y = AtlasBody.floor(feet - 1.0E-4);
        int soft = Math.max(SOFT, this.ask.hardDrop);
        int deepest = this.ask.dive ? DIVE : soft;
        for (int k = 0; k <= deepest; k++, y--) {
            AtlasCell c = this.body.at(a, y, b);
            if (c.danger) return;
            double drop = feet - y;
            if (c.climb) return;
            if (c.water) {
                if (!this.fits(a, y, b)) return;
                this.visit(a, b, 16 * y, Mode.WATER, Way.DROP, n, base + WALK + 5 * Math.sqrt(drop) + (drop > 6 ? 8 : 0));
                return;
            }
            if (c.boxes.length > 0) {
                double t = this.body.stand(a, b, y, y + 1);
                if (Double.isNaN(t) || feet - t > soft + .01 || !this.body.free(a + .5, b + .5, t, feet + AtlasBody.TALL)) return;
                this.visit(a, b, round(t), Mode.GROUND, Way.DROP, n, base + WALK + 5 * Math.sqrt(feet - t) + (feet - t > SOFT + .01 ? HARM : 0) + this.heat(a, AtlasBody.floor(t), b));
                return;
            }
        }
    }

    private record Rim(double x,double z,double a,double b) {}

    // The only dry continuation of a low shelf may be one block up
    // around a tall corner. Move out over the water side before rising
    // past the wall. Test the full arc and both short walks on dry land.
    private static Rim bend(AtlasBody body, int x, int y, int z, int dx, int dz) {
        boolean acrossX = body.at(x + dx, y - 1, z).water;
        int sideX = acrossX ? x : x + dx, sideZ = acrossX ? z + dz : z;
        if ((!acrossX && !body.at(x, y - 1, z + dz).water) || !body.at(sideX, y, sideZ).cube
            || !body.at(sideX, y + 1, sideZ).cube || !body.plain(x, y, z)
            || !body.plain(x + dx, y + 1, z + dz) || body.hotLip(x, y, z)
            || body.hotLip(x + dx, y + 1, z + dz)) return null;
        double sx = x + .5 + dx * (acrossX ? .42 : -.39), sz = z + .5 + dz * (acrossX ? -.39 : .42);
        double a = x + dx + .5 + dx * (acrossX ? .34 : -.37), b = z + dz + .5 + dz * (acrossX ? -.37 : .34);
        if (!body.clearBankTurn(sx, y, sz, a, b)
            || body.sweep(x + .5, y, z + .5, sx, y, sz) < 0
            || body.sweep(a, y + 1, b, x + dx + .5, y + 1, z + dz + .5) < 0
            || !body.arc(sx, y, sz, a, y + 1, b, AtlasBody.flight(1))) return null;
        return new Rim(sx, sz, a, b);
    }

    // The water may run one block farther along a projecting cliff.
    // Only bend around solid stone onto a full block one step higher.
    // A regular walk or single diagonal gets preference.
    private static Rim rise(AtlasBody body, int x, int y, int z, int dx, int dz) {
        int u = dx / 2, v = dz / 2, sideX = dx - 2 * u, sideZ = dz - 2 * v;
        int a = x + dx, b = z + dz;
        if (!body.at(x + u, y - 1, z + v).water || !body.at(x + 2*u, y - 1, z + 2*v).water
                || !body.at(a - u, y + 1, b - v).cube || !body.plain(x, y, z)
                || !body.plain(a, y + 1, b) || body.hotLip(x, y, z) || body.hotLip(a, y + 1, b)) return null;
        double sx = x + .5 + .4*u - .36*sideX, sz = z + .5 + .4*v - .36*sideZ;
        double tx = a + .5 + .3*u - .36*sideX, tz = b + .5 + .3*v - .36*sideZ;
        if (!body.clearRisingTurn(sx, y, sz, tx, tz)
                || body.sweep(x + .5, y, z + .5, sx, y, sz) < 0
                || body.sweep(tx, y + 1, tz, a + .5, y + 1, b + .5) < 0
                || body.burning(x, z, a, b, y) || body.hotDiagonal(sx, sz, tx, tz, y)) return null;
        return new Rim(sx, sz, tx, tz);
    }

    static boolean bankTurn(AtlasBody body, int x, int y, int z) {
        for (int i = 4; i < 8; i++)
            if (bend(body, x, y, z, DX[i], DZ[i]) != null) return true;
        return false;
    }

    // On a rise of one block the ninth vertical step is already the landing.
    // Launch 0.03 inside the lip and aim 0.15 inside the far bank. Even with
    // a one-cell stagger this fits nine strides of at most REACH. Start
    // nearly centred on the short axis so the rear paws stay in the takeoff
    // lane until they rise above adjacent fuel on the third vertical step.
    private Rim rim(int x,double y,int z,int dx,int dz,double t) {
        if (Math.max(Math.abs(dx),Math.abs(dz))!=4 || Math.min(Math.abs(dx),Math.abs(dz))>1
                || t!=y+1 || y!=(int)y || !this.body.plain(x,(int)y,z) || !this.body.plain(x+dx,(int)t,z+dz)) return null;
        double sx=x+.5+Math.signum(dx)*(Math.abs(dx)==4 ? .47 : .01);
        double sz=z+.5+Math.signum(dz)*(Math.abs(dz)==4 ? .47 : .01);
        double ax=x+dx+.5-Math.signum(dx)*(Math.abs(dx)==4 ? .35 : .39);
        double az=z+dz+.5-Math.signum(dz)*(Math.abs(dz)==4 ? .35 : .39);
        if (!this.body.free(sx,sz,y,y+AtlasBody.TALL) || !this.body.free(ax,az,t,t+AtlasBody.TALL)) return null;
        return new Rim(sx,sz,ax,az);
    }

    private void leaps(int n, int x, int z, double feet, double base, int open) {
        base += ask.leapDetour * WALK;
        // A river bed is a walking node too, but a floating wolf cannot push
        // off it until it sinks. Prefer a dry lip if there is one nearby.
        AtlasCell lip=this.body.at(x,AtlasBody.floor(feet),z);
        if (lip.water && lip.boxes.length==0) base+=48;
        boolean hot=this.body.hotLip(x,AtlasBody.floor(feet),z);
        for (int dx = -4; dx <= 4; dx++) for (int dz = -4; dz <= 4; dz++) {
            int far = Math.max(Math.abs(dx), Math.abs(dz));
            if (far < 2 || dx * dx + dz * dz > 20) continue;
            // The first thing under the jump has to be the gap, not more ground to walk on.
            int i = Math.abs(dx) >= Math.abs(dz) ? (dx > 0 ? 0 : 2) : (dz > 0 ? 1 : 3);
            int j = Math.abs(dx) == Math.abs(dz) ? (dz > 0 ? 1 : 3) : i;
            if ((open & 1 << i) == 0 || (open & 1 << j) == 0) continue;
            if (hot && this.body.hotLip(x,AtlasBody.floor(feet),z,dx,dz)) continue;
            int a = x + dx, b = z + dz;
            double t = this.body.stand(a, b, feet - this.ask.leapDrop, feet + 1.01);
            if (Double.isNaN(t)) continue;
            int ticks = AtlasBody.flight(t - feet);
            double distance = Math.hypot(dx, dz);
            if (ticks==0 || this.body.hotLip(a,AtlasBody.floor(t),b)) continue;
            if (distance/ticks>REACH) {
                // Do not shift the destination of a previous leap. Both
                // shoulders must be cool even before the launch is adjusted.
                if (hot || this.how[n]!=Way.WALK.ordinal()) continue;
                Rim q=rim(x,feet,z,dx,dz,t);
                if (q==null || Math.hypot(q.a-q.x,q.b-q.z)>ticks*REACH || this.body.burning(x,z,a,b,feet)
                    || !this.body.arc(q.x,feet,q.z,q.a,t,q.b,ticks)
                    || this.body.hotDiagonal(q.x, q.z, q.a, q.b, feet)) continue;
                double price=base+ticks+14+distance*.5+this.heat(a,AtlasBody.floor(t),b);
                this.visit(a,b,round(t),Mode.GROUND,Way.LEAP,n,price);
                continue;
            }
            double price = base + ticks + 5 + distance * .5 + this.heat(a, AtlasBody.floor(t), b);
            // A jump adds its rise above takeoff to the descent. Prefer a lower
            // takeoff or a higher landing if either is within a short detour.
            if (feet-t>2.01) price+=24;
            if (this.body.arc(x + .5, feet, z + .5, a + .5, t, b + .5, ticks) && !this.body.burning(x, z, a, b, feet)
                    && !this.body.hotDiagonal(x + .5, z + .5, a + .5, b + .5, feet))
                this.visit(a, b, round(t), Mode.GROUND, Way.LEAP, n, price);
        }
    }

    private void water(int n) {
        int x = this.nx[n], z = this.nz[n], y = cell(this.ny[n]);
        double base = this.cost[n];
        boolean lift = this.body.at(x, y, z).lift, top = this.surface(x, y, z);
        AtlasCell above = this.body.at(x, y + 1, z);
        if (above.water && !above.danger && this.fits(x, y + 1, z))
            this.visit(x, z, 16 * (y + 1), Mode.WATER, Way.SWIM, n, base + (lift ? LIFT : RISE));
        if (!top && !lift) {
            AtlasCell below = this.body.at(x, y - 1, z);
            if (below.water && !below.danger && this.fits(x, y - 1, z)) this.visit(x, z, 16 * (y - 1), Mode.WATER, Way.SWIM, n, base + RISE * 1.5);
        }
        for (int i = 0; i < 4; i++) {
            int a = x + DX[i], b = z + DZ[i];
            if (this.surface(a, y, b) && top && this.fits(a, y, b)) this.visit(a, b, 16 * y, Mode.WATER, Way.SWIM, n, base + SWIM + this.heat(a,y,b));
            double t = this.body.stand(a, b, y - .5, y + (top ? 1.01 : .6));
            if (!Double.isNaN(t) && this.body.free(x + .5, z + .5, Math.max(y, t), t + AtlasBody.TALL))
                this.visit(a, b, round(t), Mode.GROUND, t > y + .6 ? Way.HOP : Way.WALK, n, base + SWIM + (t > y + .6 ? 4 : 0)
                    + this.heat(a,AtlasBody.floor(t),b));
            else if (top && this.ask.climb && this.body.at(a, y, b).climb && this.fits(a, y, b))
                this.visit(a, b, 16 * y, Mode.CLIMB, Way.CLIMB, n, base + SWIM);
            else if (top && !this.body.at(a, y, b).water && this.body.at(a, y - 1, b).water && this.surface(a, y - 1, b) && this.fits(a, y - 1, b))
                this.visit(a, b, 16 * (y - 1), Mode.WATER, Way.DROP, n, base + SWIM);
        }
        if (top) for (int i = 4; i < 8; i++) {
            int a = x + DX[i], b = z + DZ[i];
            if (this.surface(a, y, b) && this.surface(a, y, z) && this.surface(x, y, b)
                    && this.fits(a, y, b) && this.fits(a, y, z) && this.fits(x, y, b)) {
                // A diagonal can graze a bank even though both cell centres
                // are dry. Let the two shoulders contribute their heat cost.
                double heat = Math.max(this.heat(a, y, b),
                    Math.max(this.heat(a, y, z), this.heat(x, y, b)));
                this.visit(a, b, 16 * y, Mode.WATER, Way.SWIM, n, base + SWIM * 1.4142 + heat);
            }
        }
        if (this.ask.climb && this.body.at(x, y + 1, z).climb && this.fits(x, y + 1, z))
            this.visit(x, z, 16 * (y + 1), Mode.CLIMB, Way.CLIMB, n, base + CLIMB);
    }

    private void climb(int n) {
        int x = this.nx[n], z = this.nz[n], y = cell(this.ny[n]);
        double base = this.cost[n];
        for (int up = 1; up >= -1; up -= 2) {
            if (this.body.at(x, y + up, z).climb && this.fits(x, y + up, z) && this.body.free(x + .5, z + .5, Math.min(y, y + up), Math.max(y, y + up) + AtlasBody.TALL))
                this.visit(x, z, 16 * (y + up), Mode.CLIMB, Way.CLIMB, n, base + CLIMB);
        }
        double own = this.body.stand(x, z, y - .01, y + .3);
        if (!Double.isNaN(own)) this.visit(x, z, round(own), Mode.GROUND, Way.WALK, n, base + 1);
        AtlasCell below = this.body.at(x, y - 1, z);
        if (below.water && !below.danger && this.fits(x, y - 1, z)) this.visit(x, z, 16 * (y - 1), Mode.WATER, Way.SWIM, n, base + CLIMB);
        else if (!below.climb && Double.isNaN(own)) this.falls(n, x, z, y, base);
        for (int i = 0; i < 4; i++) {
            int a = x + DX[i], b = z + DZ[i];
            double t = this.body.stand(a, b, y - .6, y + 1.01);
            if (!Double.isNaN(t)) {
                double high = Math.max(y, t);
                if (this.body.free(x + .5, z + .5, y, high + AtlasBody.TALL) && this.body.free((x + a + 1) * .5, (z + b + 1) * .5, high, high + AtlasBody.TALL))
                    this.visit(a, b, round(t), Mode.GROUND, Way.CLIMB, n, base + WALK + (t > y ? 5 * (t - y) + 2 : 0));
            } else if (this.body.at(a, y, b).climb && this.fits(a, y, b)
                    && this.body.free((x + a + 1) * .5, (z + b + 1) * .5, y, y + AtlasBody.TALL)) {
                this.visit(a, b, 16 * y, Mode.CLIMB, Way.CLIMB, n, base + WALK * 1.6);
            }
        }
    }
}
