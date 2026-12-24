package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.entity.Wolf;

/**
 * A bounded choice between ordinary footwork options in the last approach.
 * Only trained tables live here. A policy cannot set a target, move a wolf,
 * override a failed clearance check, or change how an attack is resolved.
 */
final class RushPolicy {
    static final String TAG = "trailfang.learned";
    static final int STATES = 64, ACTIONS = 10;
    private int choice, sign, zone;
    private double tilt;
    private long until, lastHit = -100;
    private final boolean guard;
    /** A guard's table asked for ordinary combat instead of footwork. */
    boolean plain;

    RushPolicy(boolean guard) {
        this.guard = guard;
    }

    void reset() {
        choice = sign = 0;
        plain = guard;
        until = 0;
        lastHit = -100;
    }

    static int context(int band, double cross, double opening, double strafe, boolean hit) {
        int gait = Math.abs(strafe) > .075 && Math.abs(strafe) > .78 * Math.abs(opening)
                ? 3 : opening > .068 ? 2 : opening < -.068 ? 1 : 0;
        return (gait * 4 + band) * 4 + (Math.abs(cross) > .46 ? 2 : 0) + (hit ? 1 : 0);
    }

    // Fitted in the isolated Paper runner. Action 0 keeps the original rush.
    private static final String TABLE = "1101883318110402112030301131090680822120252108010181483012220104";

    // The last two gaits describe an opponent withdrawing or strafing.
    // Until first contact, choose an entry trained for a timely first bite.
    private static final String ENTRY = "11312134003001038280433082220302";

    static int choose(int state, boolean opening) {
        return (opening && state>=32 ? ENTRY.charAt(state-32) : TABLE.charAt(state)) - '0';
    }

    int plan(Wolf wolf, Pack.State s, Pack.History history, Location a, Location b, long tick,
             double distance, boolean near, double cross, double opening, int hand, Location post) {
        int band = !wolf.isOnGround() ? 3 : near ? 2 : distance < 3.18 ? 1 : 0;
        if (tick >= until || history.direct != lastHit || band != zone) {
            lastHit = history.direct;
            zone = band;
            double strafe = s.duel.lateralRate(a,b,tick);
            boolean hurt = history.direct > history.ownBite && tick - history.direct <= 32;
            int state = context(band, cross, opening, strafe, hurt);
            choice = guard && post == null ? GuardFootwork.solo(wolf.getUniqueId(), state) : choose(state, history.ownBite < s.started);
            plain = guard && choice == 0;
            until = tick + (near ? 3 : 5);
            var v = wolf.getVelocity();
            double lateral = (v.getX() * (a.getZ()-b.getZ()) - v.getZ() * (a.getX()-b.getX())) / distance;
            int moving = Math.abs(lateral) < .04 ? hand : lateral > 0 ? 1 : -1;
            int outside = Math.abs(cross) < .12 ? moving : cross > 0 ? 1 : -1;
            int drift = Math.abs(strafe) < .065 ? outside : strafe > 0 ? 1 : -1;
            if (guard && post != null) {
                // Which way round the player brings this wolf between the player and the post.
                double px = post.getX() - b.getX(), pz = post.getZ() - b.getZ(), far = Math.max(.01, Math.hypot(px, pz));
                double x = (a.getX() - b.getX()) / distance, z = (a.getZ() - b.getZ()) / distance;
                drift = px * z - pz * x > 0 ? 1 : -1;
                choice = GuardFootwork.post(wolf.getUniqueId(),
                        GuardFootwork.context(band, cross, (px * x + pz * z) / far, drift == outside, hurt));
                plain = choice == 0;
            }
            sign = switch (choice) {
                case 1, 7, 8 -> moving;
                case 2, 3 -> outside;
                case 4 -> drift;
                case 5 -> -drift;
                case 6 -> -moving;
                default -> hand;
            };
            double slope = switch (choice) {
                case 1 -> 2.80;
                case 2 -> 2.06;
                case 3 -> .74;
                case 4 -> 1.15;
                case 5 -> 1.58;
                case 6 -> 1.81;
                case 7 -> .35;
                case 8 -> 1.56;
                case 9 -> .21;
                default -> 1;
            };
            tilt = choice == 0 ? 0 : slope * (.89 + s.random.nextDouble() * .22);
        }
        return choice == 0 ? hand : sign;
    }

    double slope(double base) {
        return choice == 0 ? base : tilt;
    }

    // Shorter or wider waypoints around the same body. The final
    // destination always stays half a block behind the opponent.
    double shoulder() {
        return switch (choice) {
            case 1, 2, 5 -> 1.29;
            case 3, 7, 9 -> .76;
            default -> 1;
        };
    }
}
