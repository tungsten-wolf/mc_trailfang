package dev.trailfang;

import java.util.Objects;
import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;

final class Tactics {
    private Tactics() {
    }

    static boolean guardThreat(double ownerSq, boolean targetsOwner) {
        return ownerSq <= 16.0 || targetsOwner && ownerSq <= 64.0;
    }

    static double reach(double health, double center, double adjustment, double cap) {
        return Math.clamp(center + adjustment * Math.clamp((health - 0.65) / 0.35, -1.0, 1.0), 2.0, cap);
    }

    static int base(
        boolean critical,
        boolean marked,
        boolean shot,
        boolean hit,
        boolean pack,
        boolean dangerous,
        boolean blind,
        boolean near,
        boolean pursuing,
        boolean assist
    ) {
        if (critical) {
            return 150;
        } else if (marked) {
            return 100;
        } else if (shot) {
            return 90;
        } else if (hit) {
            return 80;
        } else if (pack) {
            return 70;
        } else if (dangerous) {
            return 60;
        } else if (blind || near) {
            return 40;
        } else if (pursuing) {
            return 35;
        }

        return assist ? 25 : 0;
    }

    static boolean freeHit(boolean hunted, boolean current, boolean distracted, boolean landed, double distanceSq) {
        return !hunted && current && distracted && landed && distanceSq <= 6.25;
    }

    static int continuity(boolean same, boolean hunted, boolean critical, boolean urgent) {
        return same && !hunted && !critical && !urgent ? 12 : 0;
    }

    static int opportunity(boolean hunted, boolean current, boolean distracted, boolean emergency, double d2, double vx, double vz, double dx, double dz) {
        if (!hunted && !current && !emergency) {
            return distracted && d2 <= 6.25 ? (d2 <= 3.1 ? 24 : 14) : 0;
        }

        return 0;
    }

    static int approachAlignment(boolean emergency, double wolfToEnemyX, double wolfToEnemyZ, double ownerToEnemyX, double ownerToEnemyZ) {
        if (emergency) {
            return 0;
        }

        double a2 = wolfToEnemyX * wolfToEnemyX + wolfToEnemyZ * wolfToEnemyZ;
        double b2 = ownerToEnemyX * ownerToEnemyX + ownerToEnemyZ * ownerToEnemyZ;
        if (!(a2 < 0.25) && !(b2 < 0.25)) {
            double dot = (wolfToEnemyX * ownerToEnemyX + wolfToEnemyZ * ownerToEnemyZ) / Math.sqrt(a2 * b2);
            if (dot > 0.0) {
                return (int)Math.round(dot * 16.0);
            }

            return dot < -0.25 ? (int)Math.round((dot + 0.25) * 12.0) : 0;
        }

        return 0;
    }

    static int score(int base, boolean free, boolean finish, boolean self, int assigned) {
        return base + (free ? 40 : 0) + (finish ? 15 : 0) - (self ? 120 : 0) - 15 * assigned;
    }

    static int tier(int original, boolean self, int assigned) {
        if (self) {
            return 0;
        }

        return original == 2 && assigned > 0 ? 1 : original;
    }

    static boolean safeHits(double ratio, boolean alreadyRetreating, boolean threatened, boolean attackingOther, boolean recentHit, double distanceSq) {
        return ratio >= 0.15 && !alreadyRetreating && freeHit(threatened, true, attackingOther, recentHit, distanceSq);
    }

    static boolean escort(int available, double rangeSq, double guard, boolean replacement) {
        return available > 1 && replacement && rangeSq > Math.max(144.0, guard * guard);
    }

    static Tactics.Response response(
        int hunters, boolean outmatched, boolean hasAlternative, boolean supported, boolean ranged, boolean solo, boolean healthy, long elapsed, double distanceSq
    ) {
        if (hunters == 0) {
            return Tactics.Response.NONE;
        } else if (!outmatched) {
            if (hasAlternative) {
                return Tactics.Response.CROSS;
            } else if (ranged || solo) {
                return Tactics.Response.COUNTER;
            } else if (!healthy) {
                return Tactics.Response.LURE;
            } else if (supported) {
                return elapsed >= 20L && distanceSq <= 6.25 ? Tactics.Response.COUNTER : Tactics.Response.LURE;
            }

            return elapsed >= 14L && distanceSq <= 144.0 ? Tactics.Response.COUNTER : Tactics.Response.LURE;
        }

        return Tactics.Response.WITHDRAW;
    }

    static boolean commitCross(boolean healthy, double targetDistSq, double hunterDist, double targetToHunterSq, double dot) {
        return dot > 0.0 && targetToHunterSq >= (healthy ? 12.25 : 39.0625) ? true : healthy && targetDistSq <= 12.25 && hunterDist > 2.5;
    }

    static double separation(double distance, boolean cross) {
        if (cross) {
            return distance <= 3.5 ? 5.0 - distance : 0.0;
        }

        return distance <= 5.0 ? 7.0 - distance : 0.0;
    }

    /** How far the game lets a mob without a weapon bite past its own body: Mob.DEFAULT_ATTACK_REACH. */
    static final double BITE = Math.sqrt(2.04) - 0.6;

    /** The distance between the centres from which a bite lands whatever the direction. The game compares
     * boxes, so a wolf at a corner of the other body reaches a little farther. That is left to {@link #touches}. */
    static double meleeReach(double wolfWidth, double enemyWidth) {
        return Math.clamp(BITE + (wolfWidth + enemyWidth) * 0.5, 1.1, 2.5);
    }

    /** The game's own rule for a bite (Mob.isWithinMeleeAttackRange): the body, widened sideways and never upwards. */
    static boolean touches(Wolf wolf, LivingEntity enemy) {
        return wolf.getWorld() == enemy.getWorld()
            && wolf.getBoundingBox().expand(BITE, 0.0, BITE).overlaps(enemy.getBoundingBox());
    }

    /** The same for a wolf and a player where they are now. A bite never reaches upwards, so under someone who
     * stands on a block this is a little less than the height between them: no place down here is close enough. */
    static double meleeReach(Wolf wolf, Player enemy) {
        double reach = meleeReach(wolf.getWidth(), enemy.getWidth());
        if (!enemy.isOnGround() || !wolf.isOnGround()) return reach;
        var at = wolf.getLocation();
        var to = enemy.getLocation();
        // Farther away nobody takes this place for close enough, and the way there is planned as usual.
        if (at.getWorld() != to.getWorld() || at.distanceSquared(to) > reach * reach) return reach;
        double up = to.getY() - at.getY();
        return up >= wolf.getHeight() ? Math.min(reach, up - 0.01) : reach;
    }

    static boolean ranged(EntityType type, Material held) {
        return switch (type) {
            case SKELETON, STRAY, PARCHED, BOGGED, WITHER_SKELETON, PIGLIN, PILLAGER, DROWNED -> held == Material.BOW
                || held == Material.CROSSBOW
                || held == Material.TRIDENT;
            case GUARDIAN, ELDER_GUARDIAN, WITCH, SHULKER, BLAZE, GHAST, WITHER, ENDER_DRAGON, EVOKER, ILLUSIONER, BREEZE, SNOW_GOLEM -> true;
            default -> false;
        };
    }

    static final class Memory {
        private UUID previous;
        private UUID hunter;
        private long hitAt;
        private long since;

        void landed(UUID target, long now) {
            this.previous = target;
            this.hitAt = now;
            if (target.equals(this.hunter)) {
                this.since = now;
            }
        }

        boolean recent(UUID target, long now) {
            return target != null && target.equals(this.previous) && now - this.hitAt <= 60L;
        }

        void track(UUID target, long now) {
            if (!Objects.equals(this.hunter, target)) {
                this.hunter = target;
                this.since = now;
            }
        }

        long elapsed(long now) {
            return now - this.since;
        }

        void clear() {
            this.previous = this.hunter = null;
        }
    }

    static final class Picker<T> {
        private int level = -1;
        private int points = Integer.MIN_VALUE;
        private boolean retained;
        private boolean rear;
        private double distance;
        private int entity;
        T best;

        void offer(T target, int tier, int score, boolean current, boolean blind, double distanceSq, int entityId) {
            if (tier >= this.level) {
                if (tier == this.level) {
                    if (score != this.points) {
                        if (score < this.points) {
                            return;
                        }
                    } else if (current != this.retained) {
                        if (!current) {
                            return;
                        }
                    } else if (blind != this.rear) {
                        if (!blind) {
                            return;
                        }
                    } else if (distanceSq > this.distance || distanceSq == this.distance && entityId >= this.entity) {
                        return;
                    }
                }

                this.level = tier;
                this.points = score;
                this.retained = current;
                this.rear = blind;
                this.distance = distanceSq;
                this.entity = entityId;
                this.best = target;
            }
        }
    }

    static enum Response {
        NONE,
        WITHDRAW,
        CROSS,
        LURE,
        COUNTER;
    }
}
