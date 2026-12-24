package dev.trailfang;

import java.util.UUID;

/** Footwork of ordinary guards in contact, fitted for keeping an attacker off the owner
 * and, for a wolf guarding a place, for driving the attacker further away from it.
 * The states and steps are those of the sparring tables, but an owner who is hit costs more than any
 * bite earns, and action 0 leaves the step to ordinary guard combat instead of the untrained rush. */
final class GuardFootwork {
    private static final String SOLO = "1101883318110402112030301131090680822120252108010181483012220104";
    private static final String PACK =
            "75007140770577754305721035457464" +
            "42077502750772437332727470770714" +
            "14061101420704075241444417441747" +
            "640470000205670467666770";
    private static final String POST = "0000000000000000000000000000000000000000000000000000000000000000";

    private GuardFootwork() {}

    static int solo(UUID wolf, int state) {
        return SOLO.charAt(state) - '0';
    }

    static int pack(UUID wolf, int state) {
        return PACK.charAt(state) - '0';
    }

    static int post(UUID wolf, int state) {
        return POST.charAt(state) - '0';
    }

    /** The place of a post guard. {@code between} is 1 when the wolf stands between the player and the post
     * and -1 when the player does. {@code open} tells whether turning towards the post also leaves the player's aim. */
    static int context(int band, double cross, double between, boolean open, boolean hit) {
        int bearing = between > .6 ? 0 : between < -.35 ? 3 : open ? 1 : 2;
        return (bearing * 4 + band) * 4 + (Math.abs(cross) > .46 ? 2 : 0) + (hit ? 1 : 0);
    }
}
