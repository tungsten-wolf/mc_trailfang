package dev.trailfang;

import org.bukkit.entity.Player;

/**
 * What the food in its bag means to a wolf. Wolves do not heal on their own, so a wound without a meal stays. A hurt
 * wolf with nothing to eat looks for food in earnest ({@link #hungry}), and the less it carries, the earlier it leaves
 * fights that nobody forced on it ({@link #careful}).
 */
final class Rations {
    /** Food that heals this much, three steaks, is as good as a full bag. */
    static final double PLENTY = 24;
    /** Pieces that a wolf keeps from the ground. The rest of a pile stays for the owner. */
    static final int KEEP = 8;
    /** Below this share of its health a wolf without food is hungry. */
    private static final double HURT = 0.7;
    /** How much earlier than combat.retreat-ratio a wolf with an empty bag becomes careful. */
    private static final double EARLY = 0.35;
    /** A careful wolf goes this far from its owner for a mob, and this far after a player. */
    static final int LEASH = 12, CHASE = 24;

    private Rations() {
    }

    /** 0 with plenty of food, 1 with none. */
    static double shortage(double healing) {
        return Math.clamp(1 - healing / PLENTY, 0, 1);
    }

    static double shortage(Companion c) {
        return shortage(c.bag.supply());
    }

    static boolean careful(double hp, double retreat, double shortage) {
        return shortage > 0 && hp < retreat + EARLY * shortage;
    }

    /** It defends its owner, its pack and its post as before. It starts no fights and does not go far for one. */
    static boolean careful(Companion c) {
        double hp = c.wolf.getHealth() / c.maxHP();
        return hp < c.app.cfg.retreat + EARLY && careful(hp, c.app.cfg.retreat, shortage(c));
    }

    static boolean hungry(Companion c) {
        return c.wolf.getHealth() < HURT * c.maxHP() && c.wolf.isAdult() && !c.bag.locked() && !c.bag.hasFood();
    }

    /** Hungry, and the owner holds out something to eat. */
    static boolean offered(Companion c, Player owner) {
        return Offer.held(owner, c.app.time) && hungry(c);
    }
}
