package dev.trailfang;

import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.util.Vector;

final class Urgency implements Listener {
    private final TrailFang app;
    private final Map<UUID, Set<UUID>> hunters = new HashMap<>();
    private final Map<UUID, UUID> targets = new HashMap<>();
    private final Map<UUID, Urgency.Sample> samples = new HashMap<>();
    static final Urgency.Hunt NONE = new Urgency.Hunt(null, List.of());

    Urgency(TrailFang app) {
        this.app = app;
    }

    static boolean critical(Player owner, double ratio) {
        AttributeInstance max = owner.getAttribute(Attribute.MAX_HEALTH);
        return low(owner.getHealth(), max == null ? 20.0 : max.getValue(), ratio);
    }

    static boolean low(double hp, double max, double ratio) {
        return hp > 0.0 && hp <= ratio * max;
    }

    static boolean respond(boolean targeted, boolean critical, boolean dangerousOrFast) {
        return targeted && (critical || dangerousOrFast);
    }

    static boolean dangerous(EntityType type, double damage) {
        if (!(damage >= 8.0)) {
            switch (type) {
                case RAVAGER:
                case VINDICATOR:
                case EVOKER:
                case VEX:
                case PIGLIN_BRUTE:
                case HOGLIN:
                case ZOGLIN:
                case WITHER:
                case ENDER_DRAGON:
                case ELDER_GUARDIAN:
                case BLAZE:
                case GHAST:
                case WITCH:
                case WITHER_SKELETON:
                    break;
                default:
                    return false;
            }
        }

        return true;
    }

    static boolean closing(Vector v, Vector toPlayer, double threshold) {
        double projection = v.dot(toPlayer);
        return projection > 0.0 && projection * projection >= threshold * threshold * toPlayer.lengthSquared();
    }

    static boolean fast(double attribute, Vector v, double threshold) {
        return attribute >= 0.3 || v.getX() * v.getX() + v.getZ() * v.getZ() >= threshold * threshold;
    }

    boolean urgent(Player target, Mob enemy) {
        if (enemy.getTarget() == target && target.getWorld() == enemy.getWorld()) {
            AttributeInstance attack = enemy.getAttribute(Attribute.ATTACK_DAMAGE);
            if (dangerous(enemy.getType(), attack == null ? 0.0 : attack.getValue())) {
                return true;
            }

            Vector pos = enemy.getLocation().toVector();
            Vector toward = target.getLocation().toVector().subtract(pos);
            Urgency.Sample old = this.samples.get(enemy.getUniqueId());
            long now = this.app.time;
            if (old != null && old.at == now) {
                return old.fastUntil > now;
            }

            long until = old == null ? 0L : old.fastUntil;
            Vector velocity = enemy.getVelocity();
            AttributeInstance speed = enemy.getAttribute(Attribute.MOVEMENT_SPEED);
            boolean rapid = fast(speed == null ? 0.0 : speed.getValue(), velocity, this.app.cfg.fastApproach);
            if (old != null && now > old.at && now - old.at <= 10L) {
                Vector measured = pos.clone().subtract(old.point).multiply(1.0 / (now - old.at));
                if (measured.lengthSquared() < 9.0 && fast(0.0, measured, this.app.cfg.fastApproach)) {
                    rapid = true;
                }

                if (measured.lengthSquared() < 9.0 && measured.dot(toward) > velocity.dot(toward)) {
                    velocity = measured;
                }
            }

            if (rapid || closing(velocity, toward, this.app.cfg.fastApproach)) {
                until = now + 32L;
            }

            this.samples.put(enemy.getUniqueId(), new Urgency.Sample(pos, now, until));
            return now < until;
        }

        return false;
    }

    private void forget(UUID id) {
        UUID player = this.targets.remove(id);
        if (player != null) {
            this.app.combat.lostTarget(player, id);
        }

        this.samples.remove(id);
        if (player != null) {
            this.changed(player);
            Set<UUID> set = this.hunters.get(player);
            set.remove(id);
            if (set.isEmpty()) {
                this.hunters.remove(player);
            }
        }
    }

    void track(Mob mob, LivingEntity target) {
        UUID id = mob.getUniqueId();
        if (target == null || !target.getUniqueId().equals(this.targets.get(id))) {
            this.forget(id);
            if (target instanceof Player || target instanceof Wolf w && w.isTamed()) {
                this.targets.put(id, target.getUniqueId());
                this.hunters.computeIfAbsent(target.getUniqueId(), k -> new HashSet<>()).add(id);
                this.changed(target.getUniqueId());
            }
        }
    }

    private void changed(UUID id) {
        Companion c = this.app.pets.get(id);
        if (c != null) {
            this.app.combat.request(c.ownerId);
        } else if (Bukkit.getPlayer(id) != null) {
            this.app.combat.request(id);
        }
    }

    boolean tracked(UUID id) {
        return this.hunters.containsKey(id);
    }

    Urgency.Hunt hunt(Wolf wolf) {
        if (!this.tracked(wolf.getUniqueId())) {
            return NONE;
        }

        Set<LivingEntity> incoming = new LinkedHashSet<>();
        this.addHunters(wolf, incoming);
        Mob first = null;
        List<Mob> mobs = new ArrayList<>();
        double best = Double.POSITIVE_INFINITY;
        Location here = wolf.getLocation();

        for (LivingEntity enemy : incoming) {
            double sq = enemy.getLocation().distanceSquared(here);
            if (!(sq > 144.0) || wolf.hasLineOfSight(enemy)) {
                if (sq < best) {
                    first = (Mob)enemy;
                    best = sq;
                }

                mobs.add((Mob)enemy);
            }
        }

        return mobs.isEmpty() ? NONE : new Urgency.Hunt(first, mobs);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void targeting(EntityTargetLivingEntityEvent event) {
        if (event.getEntity() instanceof Mob mob) {
            this.track(mob, event.getTarget());
        }
    }

    @EventHandler
    public void removed(EntityRemoveFromWorldEvent event) {
        if (event.getEntity() instanceof Mob mob) {
            this.forget(mob.getUniqueId());
        }
    }

    void addHunters(LivingEntity player, Set<LivingEntity> nearby) {
        Set<UUID> ids = this.hunters.get(player.getUniqueId());
        if (ids != null) {
            for (UUID id : List.copyOf(ids)) {
                if (Bukkit.getEntity(id) instanceof Mob m && m.isValid() && m.getTarget() == player && player.getWorld() == m.getWorld()) {
                    nearby.add(m);
                } else {
                    this.forget(id);
                }
            }
        }
    }

    /** A mob that hunts this player is this near. */
    boolean closeTo(Player player, double range) {
        if (player == null || !this.tracked(player.getUniqueId())) return false;
        Set<LivingEntity> near = new LinkedHashSet<>();
        this.addHunters(player, near);
        Location at = player.getLocation();
        for (LivingEntity m : near) if (m.getLocation().distanceSquared(at) <= range * range) return true;
        return false;
    }

    /** Mobs now hunting one wolf, and the nearest of them. */
    record Hunt(Mob closest, List<Mob> mobs) {
        int count() {
            return this.mobs.size();
        }
    }

    private record Sample(Vector point, long at, long fastUntil) {
    }
}
