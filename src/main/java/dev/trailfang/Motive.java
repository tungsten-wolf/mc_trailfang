package dev.trailfang;

/**
 * Which rule moves a wolf right now, and what keeps its bite back.
 *
 * Only written, never read by a rule: it exists for people who watch a fight. GuardLab copies it into its
 * recordings, and the viewer translates the names. Renaming one needs a change in tools/duel/replay.template.html.
 */
final class Motive {
    enum Why {
        // Going for the opponent.
        BITE, CHASE, APPROACH, PRESS, CLING, JOIN, RELIEF, STRIKE, STALEMATE, RUN_DOWN, HUNT, COUNTER, RUSH, SHOAL, SWIM, BLAST,
        // Taking a place first.
        RING, PACK_BITE, PACK_COVER, PACK_SWAP, PET_SCREEN, STREAM_BITE, STREAM_EDGE, BANK_RESCUE, BANK_HOLD, HOT_LINE, SIEGE, NAG, DOOR, FEINT, STALK, DECOY, WARD, VERGE, FLANK, ORBIT, SHIELD, PERCH, COVER, STANDOFF, SCREEN, STANCE, PINCER, SPACING,
        // Keeping out of harm.
        JUKE, DODGE, ARROW, WITHDRAW, RECOVER, LAVA, HAZARD, LEAP, WALL_EXIT, WAY_DOWN, KEEP_OFF, SHORE_WAIT,
        // Getting over the ground.
        VAULT, SHORTCUT, PUDDLE, BANK, NARROW, DETOUR, STEP, PATROL, POST_RETURN, FREE,
        // Why a wolf within reach does not bite yet.
        FRONT, GRACE, ANGLE
    }

    Why why, pause;
    long at = -100, since, pausedAt = -100;

    /** Always true, so that a rule can return it. */
    boolean set(Why next, long now) {
        if (next != this.why || now - this.at > 4) this.since = now;
        this.why = next;
        this.at = now;
        return true;
    }

    /** The last order still stands. */
    void keep(long now) {
        if (this.why != null && now - this.at <= 12) this.at = now;
    }

    void pause(Why reason, long now) {
        this.pause = reason;
        this.pausedAt = now;
    }
}
