package dev.trailfang;

import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

/**
 * How firmly a wolf was told to sit. A middle click seats the pack for a rest; a right click posts one
 * wolf. Raising a wolf with a middle click also raises the seated wolves around it, but never one
 * that was seated more firmly than the wolf that was clicked.
 *
 * <p>Only {@link #POST} is stored, so wolves seated before 3.45.0 count as {@link #PACK}. A guard that
 * gets up to chase an intruder or because it was hurt keeps its level; only an order from the owner removes it.
 */
final class SitLevel {
    static final int PACK = 1;
    static final int POST = 2;
    /** Beyond this many blocks a resting wolf goes back to its place instead of setting out for its owner. */
    private static final double OWNER_NEAR = 50.0;
    private static final NamespacedKey KEY = new NamespacedKey("trailfang", "sit_level");

    private SitLevel() {
    }

    static int of(Wolf wolf) {
        return wolf.getPersistentDataContainer().getOrDefault(KEY, PersistentDataType.INTEGER, PACK) >= POST ? POST : PACK;
    }

    static void post(Wolf wolf) {
        wolf.getPersistentDataContainer().set(KEY, PersistentDataType.INTEGER, POST);
    }

    static void clear(Wolf wolf) {
        PersistentDataContainer data = wolf.getPersistentDataContainer();
        if (data.has(KEY, PersistentDataType.INTEGER)) {
            data.remove(KEY);
        }
    }

    /** Whether a seated wolf that gets hurt sits down in the same place again. */
    static boolean keepsPlace(Companion pet) {
        if (of(pet.wolf) == POST) {
            return true;
        }

        Player owner = pet.owner(); // Null as well when offline or in another world.
        return owner == null || owner.getLocation().distanceSquared(pet.wolf.getLocation()) > OWNER_NEAR * OWNER_NEAR;
    }

    /** A posted wolf that is up only because of an intruder or a danger, and will sit down again. */
    static boolean onDuty(Companion pet) {
        return !pet.wolf.isSitting() && pet.sitHome != null && of(pet.wolf) == POST;
    }
}
