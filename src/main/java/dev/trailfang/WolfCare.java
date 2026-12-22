package dev.trailfang;

import java.lang.reflect.Method;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.attribute.AttributeModifier.Operation;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import org.bukkit.entity.Wolf;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

final class WolfCare {
    private final Companion pet;
    private final Wolf w;
    private boolean warned;
    private long nextBark;

    boolean isWarned() {
        return this.warned;
    }

    WolfCare(Companion pet) {
        this.pet = pet;
        this.w = pet.wolf;
    }

    static double burnFactor(double reduction) {
        return 1.0 - Math.clamp(reduction, 0.0, 0.95);
    }

    private static void ignoreRails(Wolf w) {
        PlatformBridge.clearRailMalus(w);
    }

    void attach() {
        AttributeInstance burn = this.w.getAttribute(Attribute.BURNING_TIME);
        if (burn != null) {
            burn.removeModifier(this.pet.app.burnKey);
            if (this.pet.app.cfg.burnReduction > 0.0) {
                burn.addTransientModifier(
                    new AttributeModifier(
                        this.pet.app.burnKey, burnFactor(this.pet.app.cfg.burnReduction) - 1.0, Operation.MULTIPLY_SCALAR_1, EquipmentSlotGroup.ANY
                    )
                );
            }
        }

        PersistentDataContainer data = this.w.getPersistentDataContainer();
        if (data.has(this.pet.app.quietKey, PersistentDataType.BYTE)) {
            this.w.setSilent(false);
            data.remove(this.pet.app.quietKey);
        }

        Voices.apply(this.w, true);
        ignoreRails(this.w);
    }

    void detach() {
        this.pet.restoreStealthSilence();
        AttributeInstance burn = this.w.getAttribute(Attribute.BURNING_TIME);
        if (burn != null) {
            burn.removeModifier(this.pet.app.burnKey);
        }

        Voices.apply(this.w, false);
    }

    void tick(long now) {
        if ((now + Math.floorMod(this.pet.ownerId.hashCode(), 10)) % 10L == 0L) {
            if (this.pet.ownerSneaking()) {
                if (this.warned) {
                    this.warned = false;
                    Voices.apply(this.w, true);
                }
            } else {
                boolean alert = this.pet.app.lookout.enemy(this.pet, now);
                if (alert != this.warned) {
                    this.warned = alert;
                    Voices.apply(this.w, !alert);
                    if (alert && !this.w.isSilent() && now >= this.nextBark) {
                        this.nextBark = now + 80L;
                        if (this.pet.app.lookout.first(this.pet.ownerId, now)) {
                            this.w
                                .getWorld()
                                .playSound(
                                    this.w.getLocation(),
                                    this.w.isAdult() ? Sound.ENTITY_WOLF_AMBIENT : Sound.ENTITY_BABY_WOLF_AMBIENT,
                                    SoundCategory.NEUTRAL,
                                    0.75F,
                                    this.w.getSoundPitch()
                                );
                        }
                    }
                }
            }
        }
    }

    static final class Lookout {
        private final Map<WolfCare.Lookout.Cell, Collection<LivingEntity>> cache = new HashMap<>();
        private final Set<UUID> barked = new HashSet<>();
        private long tick;

        void reset(long now) {
            if (this.tick != now) {
                this.tick = now;
                this.cache.clear();
                this.barked.clear();
            }
        }

        boolean first(UUID owner, long now) {
            this.reset(now);
            return this.barked.add(owner);
        }

        boolean enemy(Companion c, long now) {
            this.reset(now);
            Location at = c.wolf.getLocation();
            World world = at.getWorld();
            WolfCare.Lookout.Cell cell = new WolfCare.Lookout.Cell(world.getUID(), at.getBlockX() >> 3, at.getBlockY() >> 3, at.getBlockZ() >> 3);

            for (LivingEntity e : this.cache
                .computeIfAbsent(
                    cell,
                    k -> world.getNearbyLivingEntities(
                        new Location(world, k.x * 8 + 4, k.y * 8 + 4, k.z * 8 + 4),
                        14.0,
                        14.0,
                        ex -> ex instanceof Enemy || ex instanceof Player || ex instanceof Mob mx && mx.getTarget() != null
                    )
                )) {
                if (e != c.wolf
                    && e.isValid()
                    && !e.isDead()
                    && e.getWorld() == world
                    && !e.isAlliedTo(c.wolf)
                    && !(e.getLocation().distanceSquared(at) > 100.0)) {
                    if (!(e instanceof Player p)) {
                        if (e instanceof Mob m && (!(m instanceof Tameable t) || !t.isTamed())) {
                            LivingEntity aim = m.getTarget();
                            if (CombatRules.hostile(m)
                                || aim == c.wolf
                                || aim != null
                                    && (c.ownerId.equals(aim.getUniqueId()) || aim instanceof Wolf other && c.ownerId.equals(other.getOwnerUniqueId()))) {
                                return true;
                            }
                        }
                    } else if (c.grudge.foes.contains(p.getUniqueId())
                        && !TrustList.trusted(c.app, c.ownerId, p.getUniqueId())
                        && p.getGameMode() != GameMode.SPECTATOR
                        && p.getGameMode() != GameMode.CREATIVE) {
                        return true;
                    }
                }
            }

            return false;
        }

        private record Cell(UUID world, int x, int y, int z) {
        }
    }
}
