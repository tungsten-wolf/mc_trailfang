package dev.trailfang;

import java.util.UUID;

/** Footwork of a wolf guarding a place, fitted for driving a player further away from it.
 * It uses the steps of the sparring policy. Action 0 leaves the step to ordinary guard combat,
 * which also covers every situation where training found no clear gain. */
final class GuardFootwork {
    private static final String POST = "8277043311800003000400004010000000440030542000060000020180100000";

    private GuardFootwork() {}

    static int post(UUID wolf, int state) {
        return POST.charAt(state) - '0';
    }

    /** {@code between} is 1 when the wolf stands between the player and the post, and -1 when the player does.
     * {@code open} tells whether turning towards the post also leaves the player's aim. */
    static int context(int band, double cross, double between, boolean open, boolean hit) {
        int bearing = between > .6 ? 0 : between < -.35 ? 3 : open ? 1 : 2;
        return (bearing * 4 + band) * 4 + (Math.abs(cross) > .46 ? 2 : 0) + (hit ? 1 : 0);
    }
}
