package dev.trailfang;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Location;

/** What one owner is fighting: the marked target, recent attackers and retreat state. */
final class CombatContext {
    static final long MELEE_MARK_TICKS = 360L;
    static final long RANGED_MARK_TICKS = 600L;
    UUID mark;
    UUID attacker;
    long hurtAt = -100;
    long nextPlea;
    final Set<UUID> attackers = new HashSet<>();
    final Alarm alarm = new Alarm();
    boolean ranged;
    boolean overwhelmed;
    final ThreatCheck routes = new ThreatCheck();
    long markUntil;
    long runUntil;
    long quietUntil;
    long lastOrder;
    int retreatStreak;
    Location last;
    TravelGuard travel;
    final Map<UUID, Long> shots = new HashMap<>();
    final Map<UUID, Long> packAttackers = new HashMap<>();

    void lost(UUID mob) {
        if (this.attackers.remove(mob)) {
            this.shots.remove(mob);
        }
    }

    void designate(UUID id, boolean projectile, long now) {
        this.mark = id;
        this.ranged = projectile;
        this.markUntil = now + (projectile ? RANGED_MARK_TICKS : MELEE_MARK_TICKS);
        this.lastOrder = now;
        this.runUntil = 0L;
        this.retreatStreak = 0;
    }

    void designate(UUID id, boolean projectile, boolean sweep, long now) {
        if (sweep && this.mark != null && now < this.markUntil && !this.mark.equals(id)) {
            this.lastOrder = now;
            this.runUntil = 0L;
            this.retreatStreak = 0;
        } else {
            this.designate(id, projectile, now);
        }
    }

    boolean remoteMark(UUID id, long now) {
        return this.ranged && this.mark != null && this.mark.equals(id) && now < this.markUntil;
    }

    boolean localScan(long now, boolean changed, boolean hunted) {
        return !changed && !hunted && now < this.quietUntil && now >= this.runUntil && now >= this.markUntil && this.attackers.isEmpty();
    }

    boolean fired(UUID mob, long now) {
        return this.shots.getOrDefault(mob, 0L) > now;
    }

    void remember(UUID mob, long now) {
        this.shots.put(mob, now + 120L);
    }

    boolean hurtPack(UUID mob, long now) {
        return this.packAttackers.getOrDefault(mob, 0L) > now;
    }

    void notePackHit(UUID mob, long now) {
        this.packAttackers.put(mob, now + 120L);
    }
}
