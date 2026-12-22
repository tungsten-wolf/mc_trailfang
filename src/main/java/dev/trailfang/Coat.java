package dev.trailfang;

import java.util.IdentityHashMap;
import org.bukkit.entity.Wolf;

/**
 * Paper's movement solver takes the current AABB, then rebuilds the full
 * box from dimensions and position in setPos. Trim only the flank touching
 * a verified stem. Never change entity dimensions, scale or position.
 */
final class Coat {
    private Coat() {}

    private record Pending(PlatformBridge.BoxApi api, Object mob, Object original, Object pressed) {
        void restore() {
            try {
                // Do not undo a move, teleport, pose change or another plugin's update.
                if (api.box().invoke(mob) == pressed) {
                    api.replace().invoke(mob, original);
                }
            } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
                disabled = true;
                PlatformBridge.mark(PlatformBridge.Capability.COAT_TRIM, PlatformBridge.State.FALLBACK, unavailable.getClass().getSimpleName());
            }
        }
    }

    private static final IdentityHashMap<Wolf, Pending> pending = new IdentityHashMap<>();
    private static boolean disabled;

    static boolean available(Wolf w) {
        return !disabled && PlatformBridge.coatTrimEnabled && PlatformBridge.boxApi(w) != null;
    }

    static void restore(Wolf w) {
        var p = pending.remove(w);
        if (p != null) p.restore();
    }

    // If the entity did not move (e.g. another goal stopped it) vanilla
    // can skip setPos. Always restore that case before the tick ends.
    static void finish() {
        if (pending.isEmpty()) return;
        for (var p : pending.values()) p.restore();
        pending.clear();
    }

    static boolean press(Wolf w, int sides) {
        restore(w);
        if (sides == 0) return true;
        if (!available(w)) return false;
        var api = PlatformBridge.boxApi(w);
        if (api == null) return false;
        var b = w.getBoundingBox();
        var at = w.getLocation();
        if (Math.abs(b.getWidthX() - w.getWidth()) > .00001 || Math.abs(b.getWidthZ() - w.getWidth()) > .00001 ||
                Math.abs(b.getCenterX() - at.getX()) > .00001 || Math.abs(b.getCenterZ() - at.getZ()) > .00001 ||
                Math.abs(b.getMinY() - at.getY()) > .00001 || Math.abs(b.getHeight() - w.getHeight()) > .00001) {
            return false;
        }
        try {
            Object mob = api.handle().invoke(w), original = api.box().invoke(mob);
            Object narrow = api.create().newInstance(
                    b.getMinX() + Brush.trim(sides, Brush.WEST), b.getMinY(), b.getMinZ() + Brush.trim(sides, Brush.NORTH),
                    b.getMaxX() - Brush.trim(sides, Brush.EAST), b.getMaxY(), b.getMaxZ() - Brush.trim(sides, Brush.SOUTH));
            api.replace().invoke(mob, narrow);
            // CraftBukkit may copy the supplied box when constraining its size.
            var p = new Pending(api, mob, original, api.box().invoke(mob));
            pending.put(w, p);
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            disabled = true;
            PlatformBridge.mark(PlatformBridge.Capability.COAT_TRIM, PlatformBridge.State.FALLBACK, unavailable.getClass().getSimpleName());
            return false;
        }
    }
}
