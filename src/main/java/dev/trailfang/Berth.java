package dev.trailfang;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.bukkit.Location;

/**
 * Room between the wolves when one swing cuts everybody who stands together.
 *
 * Without Sweeping Edge a wolf beside the victim loses half a heart, and it pays to crowd in.
 * With it the whole pack takes nearly the full blow. The pack finds out from the first such cut.
 * From then on only two wolves are close to the opponent at a time, on opposite sides and so far
 * apart that no swing reaches both. Bites can hurt someone only every ten ticks, and two wolves
 * that take turns are enough for that. The others wait out of reach until one of them has to go.
 */
final class Berth {
    static final int MOST = 2;
    /** Damage of a sweep before armor. A plain one does 1. */
    private static final double DEEP = 2.5;
    /** Nobody shows that enchantment. After this long the pack risks it again. */
    private static final int KEEP = 1200;
    /** A swing cuts everything within one block of the box of its victim, so 1.6 blocks from middle to middle. */
    static final double SWING = 1.6;
    /** Where two wolves stand: as an angle from the back of the opponent, and as a distance from its middle. */
    static final double SIDE = 1.25, ROUND = 1.2;

    private long until;

    void cut(double damage, long now) {
        if (damage >= DEEP) this.until = now + KEEP;
    }

    boolean on(long now) {
        return now < this.until;
    }

    /** Whether one swing reaches both. */
    static boolean together(Location a, Location b) {
        return Math.abs(a.getX() - b.getX()) < SWING && Math.abs(a.getZ() - b.getZ()) < SWING;
    }

    /** Too many have a hold. Those that came first stay, the others make room. Returns how many are left. */
    static int clear(List<Companion> group, long now) {
        List<Cling> holds = new ArrayList<>();
        for (Companion c : group) if (Pack.state(c).cling.had()) holds.add(Pack.state(c).cling);
        holds.sort(Comparator.comparingLong(Cling::since));
        while (holds.size() > MOST) holds.removeLast().leave(now);
        return holds.size();
    }
}
