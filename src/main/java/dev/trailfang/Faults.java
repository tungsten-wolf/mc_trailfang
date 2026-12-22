package dev.trailfang;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Keeps one failing step of the main tick from stopping the others.
 *
 * <p>LinkageError is included because a changed Paper API shows up as NoSuchMethodError and the
 * like, which a RuntimeException handler misses. Other errors, such as OutOfMemoryError, pass
 * through. Each step logs its first failure of a kind; later ones are only counted, since the step
 * is retried every tick.
 */
final class Faults {
    private final Logger logger;
    private final Map<String, Integer> counts = new LinkedHashMap<>();

    Faults(Logger logger) {
        this.logger = logger;
    }

    void run(String step, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException | LinkageError ex) {
            String key = step + ": " + ex.getClass().getSimpleName();
            if (this.counts.merge(key, 1, Integer::sum) == 1) {
                this.logger.log(Level.SEVERE, "TrailFang step failed, the rest keeps running (" + step
                    + "). Repeats are only counted in /tf diagnostics.", ex);
            }
        }
    }

    /** Failure counts by step and error type, oldest first. */
    Map<String, Integer> counts() {
        return this.counts;
    }
}
