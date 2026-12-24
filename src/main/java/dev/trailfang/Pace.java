package dev.trailfang;

/** Vanilla Wolf melee and follow goals both use 1.0. A speed input scales
 * both forward motion and acceleration. Keep the owner's exceptions at
 * the point where the current movement destination is known. Equipment
 * is handled by the entity attribute, never multiplied into this value. */
final class Pace {
    static final double WALK = 1.0;
    // Paper 26.4, 0.30 movement on grass. Allow for acceleration on
    // the first tick separately. This is an ETA, never applied as velocity.
    static final double GRASS = .198;
    // Still water, adult, no equipment. At input 1.0 and base .30,
    // .24 grip gives (.02 + .28*.24)*.30 / (1-.8+.254*.24)
    // = .10026 blocks per tick. Vanilla halves the effect off the bed.
    static final double WATER_GRIP = .24;
    static double efficiency(boolean grounded) {
        return grounded ? WATER_GRIP : 2 * WATER_GRIP;
    }

    private Pace() {}

    static double progress(double speed) {
        return GRASS * Math.clamp(speed * speed, .16, 1.80);
    }

    static double ground(Companion c) {
        return progress(Vitals.of(c).speed);
    }

    static boolean following(Companion c) {
        return c.goal != null && c.goal.followingOwner() && c.wolf.getTarget() == null
                && c.sitHome == null && c.escape == null && c.kite == null && c.intercept == null
                && !c.returningHome && !c.diving.active;
    }

    static double selected(Settings cfg, boolean owner, boolean urgent, double follow, boolean swimming) {
        if (!owner) return WALK;
        return (urgent ? cfg.followReturnSpeed : follow) * (swimming ? cfg.followSwimSpeed : 1.0);
    }
}
