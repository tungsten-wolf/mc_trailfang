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
import org.bukkit.NamespacedKey;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import org.bukkit.entity.Wolf;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

final class WolfCare {
    /** On a wolf that is silent because of this plugin. */
    static final NamespacedKey HUSHED = new NamespacedKey("trailfang", "hushed");
    /** On a wolf whose voice was looked after once. Up to 3.97 a wolf could be saved mute without a mark. */
    private static final NamespacedKey VOICED = new NamespacedKey("trailfang", "voiced");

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

    private static void ignoreRails(Wolf w) {
        PlatformBridge.clearRailMalus(w);
    }

    /** Up to 3.86 wolves burned for a shorter time. A plugin reload can leave that on a loaded wolf. */
    private void burnLikeAnyWolf() {
        AttributeInstance burn = this.w.getAttribute(Attribute.BURNING_TIME);
        if (burn != null) burn.removeModifier(this.pet.app.burnKey);
    }

    void attach() {
        this.burnLikeAnyWolf();
        PersistentDataContainer data = this.w.getPersistentDataContainer();
        if (data.has(this.pet.app.quietKey, PersistentDataType.BYTE)) {
            this.w.setSilent(false);
            data.remove(this.pet.app.quietKey);
        }
        this.unmute(data);

        Voices.apply(this.w, true);
        ignoreRails(this.w);
    }

    /** A silence that somebody else gave the wolf later on, with a command or a data pack, stays. */
    private void unmute(PersistentDataContainer data) {
        this.pet.restoreStealthSilence();
        if (data.has(HUSHED, PersistentDataType.BYTE) || !data.has(VOICED, PersistentDataType.BYTE) && this.w.isSilent()) {
            this.w.setSilent(false);
        }
        data.remove(HUSHED);
        data.set(VOICED, PersistentDataType.BYTE, (byte) 1);
    }

    void detach() {
        this.pet.restoreStealthSilence();
        this.burnLikeAnyWolf();
        Voices.apply(this.w, false);
    }

    void tick(long now) {
        if ((now + Math.floorMod(this.pet.ownerId.hashCode(), 10)) % 10L == 0L) {
            if (this.pet.muffled()) {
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
                                    Voices.bark(this.w),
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
