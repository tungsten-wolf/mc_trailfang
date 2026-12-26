package dev.trailfang;

import java.util.Locale;

/**
 * How the wolves of this server treat other players. One setting changes the answer to a visitor, the first
 * blow, how long a grudge lasts and how far an enemy is chased, so that they fit together. {@link #NORMAL}
 * is exactly how the wolves behave without the setting.
 *
 * <p>It never changes how a wolf fights, and never what an owner allowed: a friend on the trust list, a
 * team mate and a visitor next to the owner are as safe as before.
 */
enum Temperament {
    /** For playing with friends. */
    LENIENT(1.0 / 3, 0.25, 0.5),
    NORMAL(1, 1, 1),
    /** For servers where players raid each other. */
    EXCLUSIVE(3, 2, 1.5);

    /** Time to get out again after the growl, for a stranger among exclusive wolves. */
    private static final int LEAVE = 100;
    static volatile Temperament now = NORMAL;

    private final double hostile, wary, chase;

    Temperament(double hostile, double wary, double chase) {
        this.hostile = hostile;
        this.wary = wary;
        this.chase = chase;
    }

    static void applySettings(Settings cfg) {
        if (cfg == null) return;
        now = cfg.temperament;
        PursuitPolicy.reach = now.reach(cfg.playerChase);
    }

    static Temperament parse(String raw) {
        return switch (raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT)) {
            case "lenient", "friendly", "관대" -> LENIENT;
            case "exclusive", "hostile", "배타" -> EXCLUSIVE;
            default -> NORMAL;
        };
    }

    String label() {
        return switch (this) {
            case LENIENT -> LocaleText.msg("관대", "lenient");
            case NORMAL -> LocaleText.msg("보통", "normal");
            case EXCLUSIVE -> LocaleText.msg("배타", "exclusive");
        };
    }

    /** Ticks without a fight until an enemy is only a suspect. */
    long hostileTicks(long normal) {
        return Math.round(normal * this.hostile);
    }

    /** Ticks until a suspect is forgotten. */
    long waryTicks(long normal) {
        return Math.round(normal * this.wary);
    }

    /** Shorter chases than 24 blocks looked as if the wolf had lost its enemy. */
    int reach(int normal) {
        return (int) Math.clamp(Math.round(normal * this.chase), 24, 96);
    }

    /** Whether one blow with a weapon on the owner is enough. Two blows are always enough. */
    boolean firstBlow(boolean configured) {
        return configured && this != LENIENT;
    }

    /** Ticks a visitor may stay before {@link HouseRules.Act#LINGER} counts. */
    int delay(Standing.Band band) {
        return this == EXCLUSIVE && band == Standing.NEWCOMER ? LEAVE : band.delay();
    }

    /** Whether a guard growls at someone who only came in. */
    boolean greets(Standing.Band band) {
        return this != LENIENT || band == Standing.WARY || band == Standing.DANGER;
    }

    /** Changes the usual answer. Fire, lava, explosions and the like stay an attack for everybody. */
    HouseRules.Decision judge(HouseRules.Act act, Standing.Band band, boolean repeated, HouseRules.Decision usual) {
        if (this == NORMAL || act.grave() || usual.response() == HouseRules.Response.PASS) return usual;
        boolean trouble = band == Standing.WARY || band == Standing.DANGER;
        if (this == LENIENT) {
            // A known troublemaker is treated as everywhere else, only a nip comes first.
            if (band == Standing.DANGER) return usual;
            if (act == HouseRules.Act.LINGER)
                return new HouseRules.Decision(trouble ? HouseRules.Response.WARN : HouseRules.Response.PASS, 0, 1);
            if (trouble) return new HouseRules.Decision(HouseRules.Response.NUDGE, usual.cost(), 1);
            // Costs no standing either, or a friend who builds here for an hour would be an enemy at the end of it.
            if (act.routine()) return new HouseRules.Decision(HouseRules.Response.NOTICE, 0, 1);
            return repeated ? usual : new HouseRules.Decision(HouseRules.Response.NOTICE, usual.cost() / 2, 1);
        }
        // Someone who feeds the wolves may still come in, but not help himself.
        if (act == HouseRules.Act.LINGER)
            return band == Standing.FAMILIAR ? usual : new HouseRules.Decision(HouseRules.Response.DEFEND, 0, 4);
        if (act == HouseRules.Act.SHOVE) return usual;
        return new HouseRules.Decision(HouseRules.Response.DEFEND, usual.cost(), 4);
    }
}
