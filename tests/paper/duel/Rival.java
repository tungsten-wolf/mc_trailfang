package probe;

import java.util.Random;
import java.util.function.IntUnaryOperator;
import org.bukkit.Location;

/** The rival lives only in the headless experiment. The policy receives a
 * delayed position, its own last swing and confirmed combat events. The
 * runner owns aim, reach, collision checks and actual damage. */
final class Rival {
    private final Random rng;
    private final IntUnaryOperator choose;
    private final double stride;
    private final boolean combo;
    private boolean stick;
    boolean stick(){return stick;}
    private double vx, vz, goalX, goalZ, prevX, prevZ;
    private int expires, wait, lastSwing = -100, lastHit = -100, side;

    Rival(int seed, IntUnaryOperator choose, boolean combo) {
        rng = new Random(7169L + seed * 7_891_021L);
        this.choose = choose;
        this.combo = combo;
        stride = (combo ? .154 : .161) + .052 * rng.nextDouble();
        side = rng.nextBoolean() ? 1 : -1;
    }

    void hit(int tick) { lastHit = tick; }
    void bitten() { lastHit = -100; }
    void swung(int tick) { lastSwing = tick; }
    boolean ready(int tick) { return tick >= 7 && tick - lastSwing >= wait; }
    double dx() { return vx; }
    double dz() { return vz; }

    void walk(int tick, Location observed, double x, double z, int cadence) {
        double rx = observed.getX() - x, rz = observed.getZ() - z;
        double gap = Math.max(.001, Math.hypot(rx, rz));
        double fx = rx / gap, fz = rz / gap;
        double cross = fx * (observed.getZ() - prevZ) - fz * (observed.getX() - prevX);
        prevX = observed.getX();
        prevZ = observed.getZ();
        if (tick < 2) return;
        if (tick >= expires) {
            int range = gap < 1.7 ? 0 : gap < 3.1 ? 1 : gap < 4.65 ? 2 : 3;
            int state = range * 8 + (Math.abs(cross) > .112 ? 4 : 0)
                    + (tick - lastHit <= 28 ? 2 : 0) + (tick - lastSwing >= cadence - 2 ? 1 : 0);
            int action = choose.applyAsInt(state);
            stick = action >= 14;
            action %= 14;
            // Two swing windows for every movement. No swing is possible
            // until the cursor is on the body and reach is legal.
            wait = (action & 1) == 0 ? Math.max(11, cadence - 2) : Math.min(17, cadence + 2);
            int gait = action / 2;
            if (Math.abs(cross) > .055) side = cross > 0 ? 1 : -1;
            double forward = switch (gait) {
                case 1 -> -1;
                case 2, 3 -> -.707;
                case 4, 5, 6 -> 0;
                default -> 1.09;
            };
            double lateral = switch (gait) {
                case 2 -> .707;
                case 3 -> -.707;
                case 4 -> 1;
                case 5 -> -1;
                default -> 0;
            };
            goalX = stride * (forward * fx - lateral * side * fz);
            goalZ = stride * (forward * fz + lateral * side * fx);
            expires = tick + (combo ? 3 + rng.nextInt(4) : 5 + rng.nextInt(6));
        }
        // Blend changes of direction. Keep the entire encounter inside the
        // generated flat patch. The simulated player cannot cross its rim.
        vx = Math.clamp(.54 * vx + .46 * goalX, -18 - x, 18 - x);
        vz = Math.clamp(.54 * vz + .46 * goalZ, -18 - z, 18 - z);
    }
}
