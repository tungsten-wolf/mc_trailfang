package dev.trailfang;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;

final class Rules {
    static boolean isOwner(UUID target, UUID owner) {
        return owner.equals(target);
    }

    static boolean protectedHit(boolean enabled, boolean owner, boolean sneaking) {
        return enabled && owner && !sneaking;
    }

    static double meal(double hp, double max, double missing, double value, long now, long next) {
        return !(hp <= 0.0) && !(max - hp < missing) && now >= next ? Math.max(0.0, Math.min(max - hp, value)) : 0.0;
    }

    static boolean retreat(boolean was, double hp, double limit) {
        return was ? hp < limit + 0.2 : hp <= limit;
    }

    static boolean sentryRetreat(boolean was, double hp, double limit, boolean hasFood) {
        return hasFood && retreat(was, hp, limit);
    }

    static boolean commitOverReturn(
        double wolfToOwnerSq,
        double wolfToTargetSq,
        double targetToOwnerSq,
        double chaseLimit,
        boolean ownerCritical,
        boolean markedOrUrgent,
        boolean finishable,
        boolean rangedOrPlayer,
        boolean alreadyReturning
    ) {
        double maxSq = chaseLimit * chaseLimit;
        if (wolfToOwnerSq > maxSq && !markedOrUrgent) {
            return false;
        } else if (!alreadyReturning || !(wolfToOwnerSq > 56.25) || markedOrUrgent && wolfToTargetSq <= 16.0) {
            if (ownerCritical && wolfToOwnerSq >= 100.0 && targetToOwnerSq > 64.0 && wolfToTargetSq > 9.0) {
                return false;
            } else if (wolfToTargetSq <= 30.25) {
                return true;
            } else if (finishable || markedOrUrgent || rangedOrPlayer) {
                return wolfToOwnerSq <= maxSq * 1.15;
            }

            return wolfToTargetSq < wolfToOwnerSq * 0.72 && wolfToOwnerSq <= maxSq ? true : wolfToOwnerSq < 100.0;
        }

        return false;
    }

    static boolean follow(boolean moving, double squared, double start) {
        return squared > (moving ? 5.0625 : start * start);
    }

    static boolean rescue(double d, double far, long stalled, int wait, boolean emergency) {
        return emergency || d >= far * far || stalled >= wait && d > 16.0;
    }

    static Rules.Offset detour(double dx, double dz, int n) {
        double length = Math.hypot(dx, dz);
        if (length < 0.1) {
            dx = 1.0;
            dz = 0.0;
            length = 1.0;
        }

        double side = (n % 2 == 0 ? 1 : -1) * (2 + Math.floorMod(n / 2, 3));
        return new Rules.Offset((int)Math.round((dx - side * dz) / length), (int)Math.round((dz + side * dx) / length));
    }

    static int share(int from, int to, int cap, boolean needsFood) {
        int transfer = (from - to) / 2;
        if (needsFood && from > 0 && to == 0) {
            transfer = Math.max(1, transfer);
        }

        return Math.max(0, Math.min(transfer, cap - to));
    }

    static boolean withdrawing(boolean sprint, double moved, double before, double after) {
        return sprint && moved >= 0.6 && after > before + 0.4;
    }

    static boolean backingAway(boolean sprint, double moved, double before, double after, double facingDot, boolean rangedWeapon) {
        if (!withdrawing(sprint, moved, before, after)) {
            return false;
        }

        return facingDot >= 0.15 ? false : !rangedWeapon || facingDot < -0.25;
    }

    static boolean genuineRetreat(int streak, boolean recentOrder) {
        return streak >= (recentOrder ? 3 : 2);
    }

    static boolean fuse(int ticks, int max, boolean lit) {
        return ticks > 0 && (ticks >= Math.max(2, max / 5) || max - ticks <= 16 || lit);
    }

    static double brakeRange(double speed) {
        return Math.clamp(speed * 2.0 + speed * speed / 0.6 + 0.32, 0.35, 3.5);
    }

    static double gapSpeed(double distance, int remaining) {
        return Math.clamp(distance / Math.max(1, remaining), 0.0, 0.39);
    }

    static boolean jumpSpan(int empty, boolean safeLanding, boolean clearArc) {
        return empty >= 1 && empty <= 2 && safeLanding && clearArc;
    }

    private Rules() {
    }

    static final class Grudge {
        /** Under {@link Temperament#NORMAL}. */
        private static final long HOSTILE = 6000L, WARY = 24000L;
        UUID last;
        final Set<UUID> foes = new LinkedHashSet<>();
        final Map<UUID, Long> hostileUntil = new HashMap<>();
        final Map<UUID, Long> wary = new LinkedHashMap<>();
        private double damage;
        // Food from a foe is only accepted once they have stopped attacking for this long.
        static final long TRUCE_TICKS = 200L;
        private final Map<UUID, Long> harmed = new HashMap<>();
        private final Map<UUID, Long> offered = new HashMap<>();
        private final ArrayDeque<Rules.Grudge.Hit> recent = new ArrayDeque<>();
        private final Map<UUID, ArrayDeque<Rules.Grudge.Hit>> suspectHits = new HashMap<>();

        private static long hostileTicks() {
            return Temperament.now.hostileTicks(HOSTILE);
        }

        private static long waryTicks() {
            return Temperament.now.waryTicks(WARY);
        }

        boolean neutralForAid(UUID id) {
            return !this.foes.contains(id) && !this.wary.containsKey(id);
        }

        private void resetHits() {
            this.last = null;
            this.damage = 0.0;
            this.recent.clear();
        }

        int suspect(UUID player, long now, double dealt) {
            if (player == null || !(dealt > 0.0) || !Double.isFinite(dealt)) {
                return 0;
            } else if (this.foes.contains(player)) {
                this.harm(player, now);
                this.renew(player, now);
                return 0;
            }

            boolean alreadyWary = this.wary.containsKey(player);
            this.wary.put(player, now + waryTicks());
            ArrayDeque<Rules.Grudge.Hit> q = this.suspectHits.computeIfAbsent(player, k -> new ArrayDeque<>());

            while (!q.isEmpty() && now - q.peekFirst().tick() > 200L) {
                q.removeFirst();
            }

            q.addLast(new Rules.Grudge.Hit(now, dealt));
            double sum = 0.0;

            for (Rules.Grudge.Hit h : q) {
                sum += h.value();
            }

            if (alreadyWary && q.size() >= 2 && sum >= 5.0) {
                q.clear();
                this.suspectHits.remove(player);
                this.makeHostile(player, now);
                return 2;
            }

            return 1;
        }

        boolean makeHostile(UUID attacker, long now) {
            if (attacker == null) {
                return false;
            }

            this.resetHits();
            boolean changed = this.wary.remove(attacker) != null;
            if (this.foes.add(attacker)) {
                changed = true;
            }

            this.hostileUntil.put(attacker, now + hostileTicks());
            this.harm(attacker, now);
            return changed;
        }

        boolean hit(UUID attacker, long now, double dealt) {
            if (attacker == null) {
                this.resetHits();
                return false;
            } else if (!(dealt > 0.0) || !Double.isFinite(dealt)) {
                return false;
            } else if (this.foes.contains(attacker)) {
                this.resetHits();
                this.harm(attacker, now);
                this.renew(attacker, now);
                return false;
            }

            if (!attacker.equals(this.last)) {
                this.resetHits();
            }

            while (!this.recent.isEmpty() && now - this.recent.peekFirst().tick() > 200L) {
                this.damage = this.damage - this.recent.removeFirst().value();
            }

            if (this.recent.isEmpty()) {
                this.damage = 0.0;
            }

            this.recent.addLast(new Rules.Grudge.Hit(now, dealt));
            this.damage += dealt;
            this.last = attacker;
            this.renew(attacker, now);
            if (this.recent.size() >= 2 && !(this.damage < 5.0)) {
                this.resetHits();
                this.wary.remove(attacker);
                this.foes.add(attacker);
                this.hostileUntil.put(attacker, now + hostileTicks());
                this.harm(attacker, now);
                return true;
            }

            return false;
        }

        /** A foe attacked again: earlier food no longer counts. */
        void harm(UUID foe, long now) {
            if (this.foes.contains(foe)) {
                this.harmed.put(foe, now);
                this.offered.remove(foe);
            }
        }

        /** The foe is hostile no more, but stays suspect. */
        boolean relent(UUID foe, long now) {
            if (!this.foes.remove(foe)) {
                return false;
            }

            this.hostileUntil.remove(foe);
            this.harmed.remove(foe);
            this.offered.remove(foe);
            this.wary.put(foe, now + waryTicks());
            return true;
        }

        void renew(UUID target, long now) {
            if (target != null) {
                if (this.foes.contains(target)) {
                    this.hostileUntil.put(target, now + hostileTicks());
                } else if (this.wary.containsKey(target)) {
                    this.wary.put(target, now + waryTicks());
                }
            }
        }

        static long appeaseTicks(double heal) {
            return heal > 0.0 && Double.isFinite(heal) ? Math.round(heal * 200.0) : 0L;
        }

        /** 0: refused, 1: accepted, 2: the wolf is ready to let go of this grudge step. */
        int appease(UUID player, long now, double heal) {
            long cut = appeaseTicks(heal);
            if (player == null || cut <= 0L) {
                return 0;
            }

            if (this.foes.contains(player)) {
                Long last = this.harmed.get(player);
                if (last != null && now - last < TRUCE_TICKS) {
                    return 0;
                }

                // Kept apart from hostileUntil, which a chase renews every second.
                if (this.offered.merge(player, cut, Long::sum) < hostileTicks()) {
                    return 1;
                }

                this.relent(player, now);
                return 2;
            }

            Long until = this.wary.get(player);
            if (until == null) {
                return 0;
            }

            long next = until - cut;
            if (next <= now) {
                this.wary.remove(player);
                if (player.equals(this.last)) {
                    this.resetHits();
                }

                return 2;
            }

            this.wary.put(player, next);
            return 1;
        }

        /** Grudges fade with time, near or far. Only an ongoing fight keeps them fresh. */
        boolean decay(long now, Set<UUID> tense) {
            boolean changed = false;

            for (UUID id : List.copyOf(this.foes)) {
                if (tense.contains(id)) {
                    this.hostileUntil.put(id, now + hostileTicks());
                } else if (now >= this.hostileUntil.computeIfAbsent(id, k -> now + hostileTicks())) {
                    this.relent(id, now);
                    changed = true;
                }
            }

            Iterator<Entry<UUID, Long>> waryIt = this.wary.entrySet().iterator();

            while (waryIt.hasNext()) {
                Entry<UUID, Long> entry = waryIt.next();
                if (tense.contains(entry.getKey())) {
                    entry.setValue(now + waryTicks());
                } else if (now >= entry.getValue()) {
                    if (entry.getKey().equals(this.last)) {
                        this.resetHits();
                    }

                    waryIt.remove();
                    changed = true;
                }
            }

            return changed;
        }

        // id:ticks left:epoch second of the save. The last part lets a grudge fade while
        // the wolf is unloaded. Data saved before 3.39.0 has no such part.
        private static long wallClock() {
            return System.currentTimeMillis() / 1000L;
        }

        String encodeHostile(long now) {
            return this.encodeHostile(now, wallClock());
        }

        String encodeHostile(long now, long second) {
            List<String> out = new ArrayList<>();

            for (UUID id : this.foes) {
                long left = Math.max(1L, this.hostileUntil.getOrDefault(id, now + hostileTicks()) - now);
                out.add(id + ":" + left + ":" + second);
            }

            return String.join(",", out);
        }

        String encodeWary(long now) {
            return this.encodeWary(now, wallClock());
        }

        String encodeWary(long now, long second) {
            List<String> out = new ArrayList<>();

            for (Entry<UUID, Long> entry : this.wary.entrySet()) {
                long left = Math.max(1L, entry.getValue() - now);
                out.add(entry.getKey() + ":" + left + ":" + second);
            }

            return String.join(",", out);
        }

        private record Saved(UUID id, long left) {
            static Saved parse(String token, long full, long second) {
                String[] part = token.split(":");
                long left = part.length < 2 ? full : Math.clamp(Long.parseLong(part[1]), 1L, full);
                if (part.length > 2) {
                    left -= 20L * Math.max(0L, second - Long.parseLong(part[2]));
                }

                return new Saved(UUID.fromString(part[0]), left);
            }
        }

        void loadHostile(String raw, long now) {
            this.loadHostile(raw, now, wallClock());
        }

        void loadHostile(String raw, long now, long second) {
            if (raw != null && !raw.isEmpty()) {
                for (String token : raw.split(",")) {
                    if (!token.isEmpty()) {
                        try {
                            Saved saved = Saved.parse(token, hostileTicks(), second);
                            if (saved.left > 0L) {
                                this.foes.add(saved.id);
                                this.hostileUntil.put(saved.id, now + saved.left);
                                this.wary.remove(saved.id);
                            } else if (saved.left + waryTicks() > 0L) {
                                this.wary.put(saved.id, now + saved.left + waryTicks());
                            }
                        } catch (IllegalArgumentException ex) {
                        }
                    }
                }
            }
        }

        void loadWary(String raw, long now) {
            this.loadWary(raw, now, wallClock());
        }

        void loadWary(String raw, long now, long second) {
            if (raw != null && !raw.isEmpty()) {
                for (String token : raw.split(",")) {
                    if (!token.isEmpty()) {
                        try {
                            Saved saved = Saved.parse(token, waryTicks(), second);
                            if (saved.left > 0L && !this.foes.contains(saved.id)) {
                                this.wary.put(saved.id, now + saved.left);
                            }
                        } catch (IllegalArgumentException ex) {
                        }
                    }
                }
            }
        }

        void clear() {
            this.resetHits();
            this.suspectHits.clear();
            this.foes.clear();
            this.hostileUntil.clear();
            this.harmed.clear();
            this.offered.clear();
            this.wary.clear();
        }

        private record Hit(long tick, double value) {
        }
    }

    record Offset(int x, int z) {
    }
}
