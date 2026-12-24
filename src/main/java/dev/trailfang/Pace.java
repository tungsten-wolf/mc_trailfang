package dev.trailfang;

/** Vanilla Wolf melee and follow goals both use 1.0. A speed input scales
 * both forward motion and acceleration. Keep the owner's exceptions at
 * the point where the current movement destination is known. Equipment
 * is handled by the entity attribute, never multiplied into this value. */
final class Pace {
    static final double WALK = 1.0;
    /** Default of movement.combat-speed-bonus. The distance covered grows with the square of the
     * movement speed: 1.15 gives about 5.2 blocks a second, still slower than a sprinting player (5.6). */
    static final double BONUS = .15;
    // Paper 26.4, 0.30 movement on grass. Allow for acceleration on
    // the first tick separately. This is an ETA, never applied as velocity.
    static final double GRASS = .198;
    // Still water, adult, no equipment. At input 1.0 and base .30,
    // .24 grip gives (.02 + .28*.24)*.30 / (1-.8+.254*.24)
    // = .10026 blocks per tick. Vanilla halves the effect off the bed.
    static final double WATER_GRIP = .24;
    // Depth Strider already supplies part of the grip. Fill the same share of
    // what is left at every level. Adding the full value would reach the
    // attribute's limit at level II and make it exactly as fast as level III.
    static double efficiency(boolean grounded, double worn) {
        return (grounded ? WATER_GRIP : 2 * WATER_GRIP) * (1 - Math.clamp(worn, 0, 1));
    }

    /** Whether this wolf is on guard or in a fight on land, and may use the small ground bonus.
     * Following the owner has its own speeds and swimming its own correction. */
    static boolean working(Companion c) {
        var w = c.wolf;
        if (w.isInWater() || w.isInLava() || w.isInsideVehicle() || w.isSitting() || following(c)) return false;
        return w.getTarget() != null || c.sitHome != null || c.escape != null || c.intercept != null
                || c.kite != null || c.returningHome;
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
