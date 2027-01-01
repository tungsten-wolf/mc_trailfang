package dev.trailfang;

import org.bukkit.entity.Wolf;

final class PackVoices {
    static double frequency(int n) { return Math.max(.1, 1.0 / (1 + .68 * Math.max(0, n - 1))); }
    private boolean waiting;
    private int size = 1;
    /** The rate by which the current wait was stretched. */
    private double stretched = 1.0;

    static double effectiveFrequency(Companion c, int size, boolean alert) {
        Settings cfg = c == null || c.app == null ? null : c.app.cfg;
        if (cfg == null || !cfg.initialized) {
            return size <= 1 ? 1.0 : frequency(size);
        }
        return switch (cfg.voiceMode) {
            case VANILLA -> 1.0;
            case QUIET -> size <= 1 ? 1.0 : frequency(size);
            case LOW_FREQUENCY -> alert
                ? (size <= 1 ? 1.0 : frequency(size))
                : Math.max(0.02, cfg.lowFrequencyBarkScale * frequency(size));
        };
    }

    void tick(Companion c, long tick) {
        if (!PlatformBridge.ambientTimerEnabled) return;
        Wolf w = c.wolf;
        if ((tick + w.getEntityId()) % 40 == 0) {
            size = 1;
            var world = w.getWorld();
            var at = w.getLocation();
            for (var other : c.app.pets.values()) {
                if (other == c || !other.ownerId.equals(c.ownerId) || !other.wolf.isValid()
                        || other.wolf.getWorld() != world) continue;
                if (other.wolf.getLocation().distanceSquared(at) <= 256) size++;
            }
        }
        boolean alert = c.care != null && c.care.isWarned() || c.inCombat();
        double rate = effectiveFrequency(c, size, alert);
        // A calm wolf may have minutes left to wait. That wait must not go on into a fight.
        if (waiting && rate > stretched * 1.05) {
            PlatformBridge.shortenAmbientWait(w, stretched / rate);
            stretched = rate;
        }
        if (rate >= 0.999) {
            waiting = false;
            return;
        }
        boolean before = waiting;
        waiting = PlatformBridge.adjustAmbientSoundTime(w, rate, waiting);
        if (waiting && !before) stretched = rate;
    }
}
