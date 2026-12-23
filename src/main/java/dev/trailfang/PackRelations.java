package dev.trailfang;

import io.papermc.paper.event.entity.EntityMoveEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.AbstractWindCharge;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Tameable;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.projectiles.ProjectileSource;
import org.bukkit.util.Vector;

final class PackRelations implements Listener {
    final TrailFang app;
    static final Map<Companion, PackRelations.Hit> fights = new WeakHashMap<>();
    static Companion striking;
    static LivingEntity victim;

    PackRelations(TrailFang app) {
        this.app = app;
        AiTimer.listen(app, new RangedThreat());
        AiTimer.listen(app, this);
        AiTimer.later(app, () -> {
            for (Player player : Bukkit.getOnlinePlayers()) {
                unlock(app, player);
            }
        });
        AiTimer.every(app, 1L, 2L, this::counter);
    }

    static void unlock(TrailFang app, Player player) {
        if (player.isOnline()) {
            List<NamespacedKey> recipes = new ArrayList<>();
            for (Armor.Tier tier : Armor.TIERS) {
                NamespacedKey recipe = new NamespacedKey(app, "armor_" + tier.ore().name().toLowerCase(Locale.ROOT));
                if (Bukkit.getRecipe(recipe) != null) {
                    recipes.add(recipe);
                }
            }

            player.discoverRecipes(recipes);
        }
    }

    @EventHandler
    public void join(PlayerJoinEvent event) {
        AiTimer.later(this.app, () -> unlock(this.app, event.getPlayer()));
    }

    static void wary(Companion pet, UUID foeId) {
        if (pet.grudge.relent(foeId, pet.app.time)) {
            relented(pet, foeId);
        }
    }

    /** The grudge itself is already lowered. Stop the fight that it caused. */
    static void relented(Companion pet, UUID foeId) {
        pet.pvpTaps.remove(foeId);
        if (foeId.equals(pet.grudge.last)) {
            pet.grudge.hit(null, pet.app.time, 0.0);
        }

        PackRelations.Hit fight = fights.get(pet);
        if (fight != null && foeId.equals(fight.owner)) {
            fights.remove(pet);
        }

        boolean fighting = foeId.equals(pet.focus)
            || pet.wolf.getTarget() instanceof Player foe && foeId.equals(foe.getUniqueId());
        if (fighting) {
            pet.disengage();
        }

        pet.saveGrudge();
        pet.syncAngryTexture(pet.app.time);
    }

    static void seated(Companion pet) {
        Pack.seated(pet);
        pet.clearSitHome();
        pet.sitIdle();
        pet.pvpTaps.clear();
        fights.remove(pet);
        lowerNearby(pet);
        pet.angryHostileNear = false;
        if (pet.wolf.isValid() && !pet.wolf.isDead() && pet.wolf.isAngry()) {
            pet.wolf.setAngry(false);
        }
    }

    static void lowerNearby(Companion pet) {
        for (UUID foeId : List.copyOf(pet.grudge.foes)) {
            Player foe = Bukkit.getPlayer(foeId);
            if (foe != null && PvpManeuvers.within(pet.wolf.getLocation(), foe.getLocation(), 144.0)) {
                wary(pet, foeId);
            }
        }
    }

    static NamespacedKey epoch(TrailFang app) {
        return new NamespacedKey(app, "death_epoch");
    }

    static NamespacedKey deathKey(TrailFang app, UUID playerId) {
        return new NamespacedKey(app, "death_" + playerId);
    }

    static void stamp(Companion pet) {
        if (pet.wolf.isValid() && !Bukkit.getWorlds().isEmpty()) {
            NamespacedKey key = epoch(pet.app);
            PersistentDataContainer data = pet.wolf.getPersistentDataContainer();
            if (pet.grudge.foes.isEmpty()) {
                data.remove(key);
            } else {
                long current = Bukkit.getWorlds().getFirst().getPersistentDataContainer().getOrDefault(key, PersistentDataType.LONG, 0L);
                data.set(key, PersistentDataType.LONG, current);
            }
        }
    }

    static void reconcile(Companion pet) {
        if (!pet.grudge.foes.isEmpty() && !Bukkit.getWorlds().isEmpty()) {
            PersistentDataContainer worldData = Bukkit.getWorlds().getFirst().getPersistentDataContainer();
            long seen = pet.wolf.getPersistentDataContainer().getOrDefault(epoch(pet.app), PersistentDataType.LONG, 0L);

            for (UUID foeId : List.copyOf(pet.grudge.foes)) {
                if (worldData.getOrDefault(deathKey(pet.app, foeId), PersistentDataType.LONG, 0L) > seen) {
                    wary(pet, foeId);
                }
            }

            stamp(pet);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void died(PlayerDeathEvent event) {
        UUID deadId = event.getEntity().getUniqueId();
        if (event.getEntity().isPersistent()) {
            PersistentDataContainer worldData = Bukkit.getWorlds().getFirst().getPersistentDataContainer();
            long next = worldData.getOrDefault(epoch(this.app), PersistentDataType.LONG, 0L) + 1L;
            worldData.set(epoch(this.app), PersistentDataType.LONG, next);
            worldData.set(deathKey(this.app, deadId), PersistentDataType.LONG, next);
        }

        for (Companion pet : List.copyOf(this.app.pets.values())) {
            wary(pet, deadId);
        }
    }

    static boolean enemy(Companion pet, Player foe) {
        if (foe != null
            && foe.isOnline()
            && !foe.isDead()
            && foe.getWorld() == pet.wolf.getWorld()
            && CombatRules.pvpAllowed(foe.getWorld())
            && foe.getGameMode() != GameMode.SPECTATOR
            && foe.getGameMode() != GameMode.CREATIVE
            && !pet.ownerId.equals(foe.getUniqueId())
            && pet.grudge.foes.contains(foe.getUniqueId())
            && !pet.wolf.isAlliedTo(foe)) {
            Player owner = pet.owner();
            return owner != null ? owner.canSee(foe) && !owner.isAlliedTo(foe) : pet.sitHome != null;
        }

        return false;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void hurt(EntityDamageByEntityEvent event) {
        if (!(event.getFinalDamage() <= 0.0)) {
            Entity damager = event.getDamager();
            if (damager instanceof Projectile projectile && projectile.getShooter() instanceof Entity shooterEntity) {
                damager = shooterEntity;
            }

            if (damager instanceof Tameable attackerPet && attackerPet.isTamed() && attackerPet.getOwnerUniqueId() != null) {
                UUID victimOwner = switch (event.getEntity()) {
                    case Player player -> player.getUniqueId();
                    case Tameable pet -> pet.getOwnerUniqueId();
                    default -> null;
                };
                if (victimOwner != null && !victimOwner.equals(attackerPet.getOwnerUniqueId())) {
                    Player attackerOwner = Bukkit.getPlayer(attackerPet.getOwnerUniqueId());

                    for (Companion pet : this.app.pets.values()) {
                        if (pet.ownerId.equals(victimOwner) && enemy(pet, attackerOwner) && PvpManeuvers.within(pet.wolf.getLocation(), attackerPet.getLocation(), 144.0)) {
                            fights.put(pet, new PackRelations.Hit(attackerPet.getUniqueId(), attackerPet.getOwnerUniqueId(), this.app.time + 80L));
                        }
                    }
                }
            }
        }
    }

    static boolean permit(Companion pet, LivingEntity target) {
        return pet != null
            && striking == pet
            && victim == target
            && target instanceof Tameable tame
            && tame.isTamed()
            && tame.getOwnerUniqueId() != null
            && enemy(pet, Bukkit.getPlayer(tame.getOwnerUniqueId()))
            && !target.isInsideVehicle()
            && !target.isAlliedTo(pet.wolf);
    }

    static boolean protectedPet(boolean isProtected, LivingEntity target, Wolf attacker) {
        return isProtected && (striking == null || striking.wolf != attacker || !permit(striking, target));
    }

    void counter() {
        if (!fights.isEmpty()) {
            for (Companion pet : List.copyOf(fights.keySet())) {
                PackRelations.Hit fight = fights.get(pet);
                if (fight != null) {
                    Wolf wolf = pet.wolf;
                    if (this.app.pet(wolf) == pet
                        && this.app.time < fight.end
                        && enemy(pet, Bukkit.getPlayer(fight.owner))
                        && Bukkit.getEntity(fight.pet) instanceof Tameable opponent) {
                        if (opponent.isValid() && !opponent.isDead() && fight.owner.equals(opponent.getOwnerUniqueId()) && wolf.getWorld() == opponent.getWorld()) {
                            if (pet.canFight()
                                && pet.free()
                                && !wolf.isDead()
                                && wolf.isTicking()
                                && opponent.isTicking()
                                && wolf.getWorld().getPVP()
                                && pet.nextAttack <= this.app.time
                                && !opponent.isInsideVehicle()
                                && !opponent.isAlliedTo(wolf)
                                && PvpManeuvers.state(pet).restUntil <= this.app.time
                                && (pet.fireResponse == null || !pet.fireResponse.seeking)) {
                                double reach = Tactics.meleeReach(wolf.getWidth(), opponent.getWidth());
                                if (PvpManeuvers.within(wolf.getLocation(), opponent.getLocation(), reach * reach) && wolf.hasLineOfSight(opponent)) {
                                    striking = pet;
                                    victim = opponent;

                                    try {
                                        if (permit(pet, opponent)) {
                                            pet.nextAttack = this.app.time + this.app.cfg.attackTicks;
                                            this.app.combat.strike(pet, opponent);
                                        }
                                    } finally {
                                        striking = null;
                                        victim = null;
                                    }
                                }
                            }
                            continue;
                        }
                    }

                    fights.remove(pet);
                }
            }
        }
    }

    static List<Hazards.Zone> danger(List<Hazards.Zone> zones, Companion pet) {
        if (pet.grudge.foes.isEmpty()) {
            return zones;
        }

        Location here = pet.wolf.getLocation();
        List<Hazards.Zone> result = zones;

        for (UUID foeId : pet.grudge.foes) {
            Player foe = Bukkit.getPlayer(foeId);
            if (foe != null
                && PvpManeuvers.within(here, foe.getLocation(), 225.0)
                && foe.getInventory().getItemInMainHand().getType() == Material.MACE
                && enemy(pet, foe)) {
                Location foeAt = foe.getLocation();
                Vector velocity = foe.getVelocity();
                double height = foeAt.getY() - here.getY();
                if (!(height < 0.4)
                    && !(height > 13.0)
                    && !(velocity.getY() >= 0.0)
                    && (!(velocity.getY() >= -0.12) || !(foe.getFallDistance() < 1.5))
                    && (!foe.isOnGround() || !(foe.getFallDistance() < 1.5))) {
                    double fallTicks = Math.min(10.0, 2.0 * height / (Math.sqrt(velocity.getY() * velocity.getY() + 0.16 * height) - velocity.getY()));
                    Vector impact = foeAt.toVector().setY(here.getY() + 0.5);
                    Vector travel = new Vector(velocity.getX() * fallTicks, 0.0, velocity.getZ() * fallTicks);
                    if (result == zones) {
                        result = new ArrayList<>(zones);
                    }

                    result.add(new Hazards.Zone(Hazards.Kind.CLOUD, impact, travel, 3.6, 0.0));
                }
            }
        }

        return result;
    }

    static Hazards.Zone project(Hazards.Zone zone, Entity entity) {
        if (zone == null) {
            return null;
        } else if (entity instanceof AreaEffectCloud cloud) {
            return new Hazards.Zone(zone.kind(), zone.from(), zone.travel(), Math.max(zone.radius(), cloud.getRadius() + 1.75), zone.ticks());
        } else if (!(entity instanceof AbstractWindCharge)) {
            return zone;
        }

        Vector velocity = entity.getVelocity();
        double speed = velocity.length();
        if (speed < 0.01) {
            return zone;
        }

        double range = Math.min(16.0, speed * 8.0);

        for (double step = 0.5; step <= range; step += 0.5) {
            Location at = entity.getLocation().add(velocity.clone().multiply(step / speed));
            if (!ShoreApproach.loaded(at) || !at.getBlock().isPassable()) {
                range = step;
                break;
            }
        }

        return new Hazards.Zone(zone.kind(), zone.from(), velocity.clone().multiply(range / speed), 3.8, range / speed);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void move(EntityMoveEvent event) {
        if (event.getEntity() instanceof Wolf wolf) {
            if (wolf.isTamed() && this.app.pet(wolf) != null && this.app.pet(wolf).free() && !wolf.isInLava()) {
                Location from = event.getFrom();
                Location to = event.getTo();
                if (from.getWorld() == to.getWorld() && !(from.distanceSquared(to) > 4.0)) {
                    for (Hazards.Zone zone : this.app.hazards.scan(to)) {
                        if (zone.kind() == Hazards.Kind.CLOUD && zone.clearance(Hazards.body(to)) <= 0.0 && zone.clearance(Hazards.body(from)) > 0.0) {
                            event.setCancelled(true);
                            wolf.getPathfinder().stopPathfinding();
                            return;
                        }
                    }

                    return;
                }

                return;
            }
        }
    }

    record Hit(UUID pet, UUID owner, long end) {
    }
}
