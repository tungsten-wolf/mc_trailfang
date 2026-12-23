package dev.trailfang;

import java.util.List;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/**
 * What an opponent is likely to do next, read from what it did in this fight.
 *
 * It belongs to one owner's pack and one opponent, like Habits, and is forgotten
 * with it. Only visible movement counts: the place, the way it looks and how these
 * change. A habit is expected again only after it was seen, and only for as long as
 * it lasted before. An opponent that does something else is treated as unknown.
 */
final class Foresight {
    /** Cosine of the angle within which the opponent watches the nearest wolf. */
    private static final double WATCHING = 0.5;
    /** Blocks per tick away from the wolf it looks at. */
    private static final double LEAVING = 0.06;
    /** Backing for this long is no longer a single dodge. */
    private static final int BACKING = 12;
    /** Running this far with the back turned makes the next turn part of hit and run. */
    private static final double RAN = 1.2;
    /** Someone who stands and faces for longer than this holds the place. */
    private static final int LONGEST = 34;
    private static final int GRACE = 5;
    private static final int MEMORY = 200;

    private Location last;
    private long seen = -1000;
    private double vx, vz;
    private int backing;
    private boolean retreating;

    private boolean facing = true;
    private long changed = -1000;
    private double ran;
    private int turns;
    private final int[] faced = new int[3];
    private int count;

    // Never infer speed or an about-turn from two points separated by a blind interval.
    void loseSight() {
        last = null;
        seen = -1000;
        facing = true;
        retreating = false;
        vx = vz = ran = 0;
        backing = turns = count = 0;
    }

    void observe(List<Pack.Role.Member> pack, Location at, Vector front, long now) {
        if (pack.isEmpty()) {
            loseSight();
            return;
        }
        long gap = now - this.seen;
        if (gap <= 0) return;
        double dx = 0, dz = 0;
        boolean known = this.last != null && this.last.getWorld() == at.getWorld() && gap <= 20;
        if (known) {
            dx = (at.getX() - this.last.getX()) / gap;
            dz = (at.getZ() - this.last.getZ()) / gap;
            // A pearl or a teleport says nothing about walking.
            if (dx * dx + dz * dz > 1) known = false;
        }
        this.last = at.clone();
        this.seen = now;
        if (!known || gap > MEMORY) {
            this.vx = this.vz = this.ran = 0;
            this.backing = this.turns = this.count = 0;
            this.retreating = false;
            this.facing = true;
            this.changed = now;
            return;
        }
        double keep = Math.pow(0.75, gap);
        this.vx = this.vx * keep + dx * (1 - keep);
        this.vz = this.vz * keep + dz * (1 - keep);

        Location wolf = null;
        double best = Double.MAX_VALUE;
        for (var member : pack) {
            if (member.at().getWorld() != at.getWorld()) continue;
            double d = OwnerIntent.horizontalSquared(member.at(), at);
            if (d < best) {
                best = d;
                wolf = member.at();
            }
        }
        if (wolf == null || best < 0.01) return;
        double d = Math.sqrt(best), ux = (wolf.getX() - at.getX()) / d, uz = (wolf.getZ() - at.getZ()) / d;
        double look = front.getX() * ux + front.getZ() * uz;
        double away = -(this.vx * ux + this.vz * uz);

        // Whom it watches may change while it backs off, so compare the walk with the view as well.
        boolean back = this.vx * front.getX() + this.vz * front.getZ() < -LEAVING;
        this.backing = back && (look > WATCHING || this.retreating) ? (int) Math.min(30, this.backing + gap)
            : (int) Math.max(0, this.backing - gap);
        this.retreating = this.backing >= BACKING || this.retreating && this.backing > 0;

        if (!this.facing && away > 0) this.ran += Math.hypot(dx, dz) * gap;
        boolean watches = look > WATCHING || look > 0 && this.facing;
        if (watches != this.facing && now - this.changed >= 3) {
            if (this.facing) {
                // The end of a stop between two runs.
                if (this.turns > 0) this.faced[this.count++ % this.faced.length] = (int) (now - this.changed);
                this.ran = 0;
            } else if (this.ran >= RAN) {
                this.turns++;
            } else {
                this.turns = this.count = 0;
            }
            this.facing = watches;
            this.changed = now;
        }
    }

    /** Whether it walks backwards while it watches the pack. */
    boolean backing(long now) {
        return this.retreating && now - this.seen <= 4;
    }

    /** Its walk, in blocks per tick. */
    Vector walk() {
        return new Vector(this.vx, 0, this.vz);
    }

    /** It turned round to strike and will run on in a moment, as it did before. */
    boolean brief(long now) {
        if (now - this.seen > 4 || !this.facing || this.turns < 2 || this.count == 0) return false;
        int longest = 0;
        for (int i = 0; i < Math.min(this.count, this.faced.length); i++) longest = Math.max(longest, this.faced[i]);
        return longest <= LONGEST && now - this.changed <= longest + GRACE;
    }
}
