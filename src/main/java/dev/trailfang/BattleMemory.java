package dev.trailfang;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.UUID;

/**
 * A wolf remembers the opponent separately in each direction. A blow to the
 * owner and a blow to another wolf count together. A return blow never does.
 * This memory holds no reference to a world, player or entity.
 */
final class BattleMemory {
    static final int LONG = 1200, SHORT = 200, RAPID = 100;
    static final int GROUP = 3;
    // Ordered by strength when multiple victims report the same action.
    enum Kind { DIRECT, CONTACT, ARROW, UNCERTAIN, STRAY }
    enum Reaction { IGNORE, WATCH, DEFEND }

    /** origin is the projectile ID, or null for a swing or a placed hazard.
     * release is the launch / placement tick. It stays constant across victims. */
    record Blow(long at, long release, UUID origin, Kind kind, double damage, boolean emergency, boolean armed) {
        Blow(long at, long release, UUID origin, Kind kind, double damage, boolean emergency) {
            this(at, release, origin, kind, damage, emergency, false);
        }
        boolean sameAction(Blow b) {
            if (origin != null && origin.equals(b.origin)) return true;
            if (origin != null && b.origin != null) return Math.abs(release - b.release) <= GROUP;
            if (kind == Kind.CONTACT && b.kind == Kind.CONTACT)
                return Math.abs(release - b.release) <= GROUP;
            // The server can emit several damage callbacks for one attack.
            return Math.abs(at - b.at) <= GROUP;
        }
        boolean stronger(Blow b) {
            if (kind != b.kind) return kind.ordinal() < b.kind.ordinal();
            if (emergency != b.emergency) return emergency;
            if (armed != b.armed) return armed;
            return damage > b.damage;
        }
    }

    private final Deque<Blow> blows = new ArrayDeque<>();
    private UUID world;

    void clear() { blows.clear(); }

    Reaction observe(UUID dimension, Blow blow, boolean hostile, boolean helper) {
        if (blow.kind == Kind.STRAY || !Double.isFinite(blow.damage) || blow.damage < 0)
            return Reaction.IGNORE;
        if (!dimension.equals(world) || !blows.isEmpty() && blow.at < blows.getLast().at) {
            clear();
            world = dimension;
        }
        if (hostile) {
            clear();
            return Reaction.DEFEND;
        }
        while (!blows.isEmpty() && blow.at - blows.getFirst().at > LONG) blows.removeFirst();
        // A piercing arrow can hit its intended victim after crossing another one.
        // Upgrade the evidence for that action, never add the damage together.
        for (var it = blows.descendingIterator(); it.hasNext();) {
            Blow other = it.next();
            if (!blow.sameAction(other)) continue;
            if (!blow.stronger(other)) return Reaction.IGNORE;
            it.remove();
            break;
        }
        blows.addLast(blow);
        int direct = 0, quick = 0, arrows = 0, possible = 0, hazards = 0;
        double shortDamage = 0, longDamage = 0, arrowDamage = 0;
        for (Blow b : blows) {
            long age = blow.at - b.at;
            if (b.kind == Kind.DIRECT) {
                longDamage += b.damage;
                if (age <= SHORT) {
                    direct++;
                    shortDamage += b.damage;
                }
                if (age <= RAPID) quick++;
            }
            if (age <= SHORT && b.kind == Kind.ARROW) {
                arrows++;
                arrowDamage += b.damage;
                if (age <= RAPID) quick++;
            }
            if (age <= RAPID && b.kind == Kind.UNCERTAIN) possible++;
            if (age <= SHORT && b.kind == Kind.CONTACT) hazards++;
        }
        // An arrow without a reliable aim record needs a second independent
        // contact. Known crossfire was excluded before reaching the ledger.
        boolean repeatedShots = arrows > 0 && direct + arrows >= 2 && shortDamage + arrowDamage >= 8;
        boolean defend = switch (blow.kind) {
            // A weapon swung at the owner is an attack. Someone who has just fought beside
            // the owner may still have missed.
            case DIRECT -> blow.emergency || blow.armed && !helper || longDamage >= 8 && (!helper || direct >= 2)
                    || direct >= 2 && shortDamage >= 5 || quick + possible >= 3 || repeatedShots;
            case ARROW -> repeatedShots || quick >= 3;
            // Contact means a new fire/lava placement on an occupied block,
            // immediately followed by actual damage. Lingering flames don't count.
            case CONTACT -> hazards >= 2;
            // Splash damage and ambiguous hits never
            // borrow the 8-point shortcut. Require separate repeated actions.
            case UNCERTAIN -> possible >= 3;
            case STRAY -> false;
        };
        if (!defend) return Reaction.WATCH;
        clear();
        return Reaction.DEFEND;
    }
}
