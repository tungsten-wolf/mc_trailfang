package dev.trailfang;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.DyeColor;
import org.bukkit.entity.Player;

/**
 * The owner blew a goat horn: this wolf leaves its fight and does not start another one by itself.
 *
 * <p>It ends early when the owner attacks again, and when an enemy still hurts the owner or a wolf after everybody had
 * time to come back. It also ends by itself, so that a forgotten horn never leaves the owner without protection.
 */
final class Truce {
    /** Coming back goes before everything else for this long. A blow in this time does not turn the wolves round. */
    static final long GATHER = 100L;
    static final long LENGTH = 600L;

    private Truce() {
    }

    static boolean active(Companion c) {
        return c.app.time < c.truceUntil;
    }

    static void start(Companion c) {
        c.truceFrom = c.app.time;
        c.truceUntil = c.truceFrom + LENGTH;
    }

    static void end(Companion c) {
        c.truceUntil = 0L;
    }

    /** Somebody attacked. Whoever still does so after the wolves had time to leave has to be fought. */
    static void provoked(Companion c) {
        if (c.app.time >= c.truceFrom + GATHER) end(c);
    }

    static void provoked(TrailFang app, UUID owner) {
        for (Companion c : app.pets.values()) {
            if (c.ownerId.equals(owner)) provoked(c);
        }
    }

    /** The wolves within earshot, seated ones too. A null team means all of them. */
    static List<Companion> hearing(TrailFang app, Player owner, DyeColor team) {
        double reach = TrailFang.HORN_RADIUS * TrailFang.HORN_RADIUS;
        return app.pets.values().stream()
            .filter(c -> c.ownedBy(owner) && (team == null || c.wolf.getCollarColor() == team)
                && c.wolf.getWorld() == owner.getWorld()
                && c.wolf.getLocation().distanceSquared(owner.getLocation()) <= reach)
            .toList();
    }

    /**
     * Ends the fight for the wolves that hear the horn. Players they were fighting are let go, or the wolves would
     * return to them later. A seated wolf only forgets these players: a grudge against somebody else is its own affair.
     */
    static void call(List<Companion> hearing, Player owner, long now) {
        Set<UUID> fought = new HashSet<>();
        double reach = TrailFang.HORN_RADIUS * TrailFang.HORN_RADIUS;
        for (Companion c : hearing) {
            if (!c.free()) continue;
            for (UUID id : c.grudge.foes) {
                Player foe = Bukkit.getPlayer(id);
                if (foe != null && foe.getWorld() == owner.getWorld()
                    && foe.getLocation().distanceSquared(owner.getLocation()) <= reach) fought.add(id);
            }
        }
        for (Companion c : hearing) {
            boolean calmed = false;
            for (UUID id : fought) calmed |= c.grudge.relent(id, now);
            if (calmed) c.saveGrudge();
            if (c.free() || calmed) {
                start(c);
                c.disengage();
            }
        }
    }
}
