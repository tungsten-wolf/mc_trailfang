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
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.projectiles.ProjectileSource;
import org.bukkit.util.Vector;

final class PackRelations implements Listener {
    final TrailFang app;
    static final Map<Companion, PackRelations.Hit> fights = new WeakHashMap<>();
    private static final int RESPONSE_TICKS = 80;
    private static final int COVER_TICKS = 26;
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
        names.put(event.getPlayer().getUniqueId(), event.getPlayer().getName());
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
        if (pet.app.wild != null) pet.app.wild.vendetta.settle(pet.ownerId, foeId);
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

    // A tame wolf may stop inheriting a player's team while that player
    // is offline. Resolve the name once, but consult current entries for
    // every decision: a scoreboard change takes effect during a fight.
    private static final Map<UUID, String> names = new WeakHashMap<>();

    static boolean onTeam(UUID id, Player other) {
        var board = Bukkit.getScoreboardManager().getMainScoreboard();
        var team = board.getEntityTeam(other);
        if (team == null) return false;
        var player = Bukkit.getPlayer(id);
        if (player != null) return team.hasEntity(player);
        String name = names.computeIfAbsent(id, key -> {
            String known = Bukkit.getOfflinePlayer(key).getName();
            return known == null ? key.toString() : known;
        });
        return team.hasEntry(name);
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
            return owner != null
                    ? owner.canSee(foe) && foe.canSee(owner) && !owner.isAlliedTo(foe) && !foe.isAlliedTo(owner)
                    : pet.sitHome != null && !onTeam(pet.ownerId, foe);
        }

        return false;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void hurt(EntityDamageByEntityEvent event) {
        if (!(event.getFinalDamage() > 0)) return;
        Entity damager = event.getDamager();
        if (damager instanceof Projectile shot && shot.getShooter() instanceof Entity entity) damager = entity;
        if (!(damager instanceof Tameable attacker) || !attacker.isTamed()) return;
        UUID id = attacker.getOwnerUniqueId();
        UUID victimOwner = switch (event.getEntity()) {
            case Player player -> player.getUniqueId();
            case Tameable pet -> pet.getOwnerUniqueId();
            default -> null;
        };
        if (id == null || victimOwner == null || id.equals(victimOwner)) return;
        Player player = Bukkit.getPlayer(id);
        boolean direct = event.getDamager() == attacker && event.getCause() == DamageCause.ENTITY_ATTACK;

        // Count a dog's bite as part of this fight's cost, never as a sword swing.
        if (direct && player != null && this.app.cfg.guardSkirmish && attacker instanceof Wolf wolf
                && event.getEntity() instanceof Wolf hit) {
            Companion guard = this.app.pet(hit);
            if (guard != null && guard.sitHome != null && guard.exile == null && enemy(guard, player)
                    && separate(guard, attacker, id)) {
                Pack.role(player, guard.ownerId)
                        .siege.toll.countered(wolf.getUniqueId(), event.getFinalDamage(), this.app.time);
            }
        }
        boolean handler = direct && event.getEntity() instanceof Player && attacker instanceof Wolf;
        boolean assist = handler && player != null && app.cfg.ward && app.cfg.wardCooperation && app.cfg.squads;
        List<Companion> witnesses = assist ? new ArrayList<>() : List.of();
        Location seen = attacker.getLocation();
        Companion responder = null;
        double best = Double.POSITIVE_INFINITY;
        for (Companion pet : this.app.pets.values()) {
            if (!pet.ownerId.equals(victimOwner) || !PvpManeuvers.within(pet.wolf.getLocation(), seen, 144.0)
                    || !ready(pet) || !separate(pet, attacker, id))
                continue;
            if (!enemy(pet, player)) {
                if (handler && postAttack(pet, attacker)) {
                    // Only one standing follower borrows a counter when its
                    // owner is bitten by a sentry. Do not enlist the whole pack.
                    double d = pet.wolf.getLocation().distance(seen);
                    double cost = Math.max(d * 3.5, pet.nextAttack - app.time)
                            + (pet.wolf.hasLineOfSight(attacker) ? 0 : 18) + d;
                    if (cost < best) {
                        best = cost;
                        responder = pet;
                    }
                }
                continue;
            }
            Hit prior = fights.get(pet);
            if (!handler && prior != null && prior.intercepting(app.time)) continue;
            fights.put(pet, new Hit(attacker.getUniqueId(), id, this.app.time + RESPONSE_TICKS));
            if (assist && pet.sitHome != null && pet.wolf.getTarget() == player && pet.wolf.hasLineOfSight(attacker)
                    && pet.wolf.getLocation().distanceSquared(seen) < 8 * 8)
                witnesses.add(pet);
        }
        if (responder != null)
            fights.put(responder, new Hit(attacker.getUniqueId(), id, app.time + RESPONSE_TICKS, Response.ANSWER));
        if (assist) protect(witnesses, (Wolf) attacker, player, app.time);
    }

    /** Prefer a short response to a real bite on the handler. The guards
     * which are already on the swordsman stay there when a reserve can help.
     * Nothing in here creates a target, grudge, or extra attack. */
    private static void protect(List<Companion> witnesses, Wolf attacker, Player foe, long now) {
        if (witnesses.isEmpty()) return;
        Location danger = attacker.getLocation();
        witnesses.sort(java.util.Comparator.comparingDouble(c -> {
            double d = c.wolf.getLocation().distance(danger);
            double wait = Math.max(0, c.nextAttack - now - Math.max(0, d - 1.8) * 3.5);
            double front = Tactics.touches(c.wolf, foe) && !CombatRules.waitHit(c, foe) ? 2.6 : 0;
            return d + .25 * wait + front + (1 - c.wolf.getHealth() / c.maxHP()) * 2;
        }));
        int n = witnesses.size() >= 7 ? 2 : 1;
        for (int i = 0; i < n; i++) {
            Companion c = witnesses.get(i);
            fights.put(c, new Hit(attacker.getUniqueId(), foe.getUniqueId(), now + RESPONSE_TICKS, Response.COVER));
        }
    }

    static Wolf threat(Companion c, Player foe, long now) {
        Hit hit = fights.get(c);
        if (hit == null || !hit.intercepting(now) || !hit.owner.equals(foe.getUniqueId())) return null;
        return Bukkit.getEntity(hit.pet) instanceof Wolf rival && opponent(c, rival) ? rival : null;
    }

    /** A raised guard may bite an intruder while its owner is offline. The
     * victim's followers may answer that particular attacker. This grants
     * neither a new grudge nor permission to hunt down its packmates. */
    private static boolean postAttack(Companion pet, Tameable target) {
        if (!(target instanceof Wolf wolf) || pet.sitHome != null || !ready(pet)) return false;
        Companion guard = pet.app.pet(wolf);
        if (guard == null || guard.sitHome == null || !ready(guard) || !guard.grudge.foes.contains(pet.ownerId)
                || !guard.ownerId.equals(wolf.getOwnerUniqueId()))
            return false;
        Player player = pet.owner();
        if (player == null || player.getGameMode() == GameMode.CREATIVE || !player.canSee(wolf)
                || player.isAlliedTo(wolf) || wolf.isAlliedTo(player))
            return false;
        Player tamer = Bukkit.getPlayer(guard.ownerId);
        if (tamer == null) return !onTeam(guard.ownerId, player);
        return tamer.isOnline() && !tamer.isDead() && tamer.getWorld() == player.getWorld()
                && tamer.getGameMode() != GameMode.CREATIVE && tamer.getGameMode() != GameMode.SPECTATOR
                && player.canSee(tamer) && tamer.canSee(player) && !player.isAlliedTo(tamer)
                && !tamer.isAlliedTo(player);
    }

    private static boolean ready(Companion c) {
        return c.exile == null && !c.restricted && !c.paused && !c.returningHome && c.canFight()
                && !PlatformBridge.orderedToSit(c.wolf);
    }

    private static boolean separate(Companion pet, Tameable target, UUID owner) {
        Wolf wolf = pet.wolf;
        if (owner == null || owner.equals(pet.ownerId) || !pet.ownerId.equals(wolf.getOwnerUniqueId())
                || wolf.getWorld() != target.getWorld() || !CombatRules.pvpAllowed(wolf.getWorld())
                || !wolf.getWorld().getPVP() || !target.isValid() || target.isDead() || wolf.isAlliedTo(target)
                || target.isAlliedTo(wolf) || TrustList.trusted(pet.app, pet.ownerId, owner)
                || TrustList.trusted(pet.app, owner, pet.ownerId))
            return false;
        // A tame animal may inherit its owner's team even when an operator
        // has explicitly put the two wolves on one team.
        var board = Bukkit.getScoreboardManager().getMainScoreboard();
        var team = board.getEntityTeam(wolf);
        if (team != null && team.hasEntity(target)) return false;
        Player handler = pet.owner();
        if (handler != null && !handler.canSee(target)) return false;
        if (target instanceof Wolf rival) {
            if (!rival.isAdult() || !rival.getPassengers().isEmpty() || rival.isSitting()
                    || PlatformBridge.orderedToSit(rival) || rival.isLeashed() || rival.isInsideVehicle())
                return false;
            Companion other = pet.app.pet(rival);
            if (other != null
                    && (other.paused || other.restricted || other.returningHome || other.exile != null
                            || other.recallUntil > pet.app.time || Truce.active(other)))
                return false;
        }
        return true;
    }

    // Leave a bite ready while a swordsman is about to enter reach. There
    // is little value in trading scratches with the escort in that window.
    private static boolean openBite(Companion c, Tameable rival, UUID id) {
        if (c.sitHome == null || !c.app.cfg.guardSkirmish) return false;
        Player player = Bukkit.getPlayer(id);
        if (!enemy(c, player) || !c.wolf.hasLineOfSight(player)) return false;
        if (Tactics.touches(c.wolf, player) && !CombatRules.waitHit(c, player)) return true;
        if (!c.app.cfg.concert || !c.app.cfg.squads || Pack.role(player, c.ownerId).count < 7
                || rival.getHealth() + rival.getAbsorptionAmount() <= 5 || !Concert.blade(player))
            return false;
        Location target = player.getLocation(), here = c.wolf.getLocation();
        return Math.abs(here.getY() - target.getY()) <= 1.65 && here.distanceSquared(target) <= 13.69;
    }

    private static boolean opponent(Companion pet, Tameable target) {
        Hit hit = fights.get(pet);
        if (hit == null || hit.end <= pet.app.time || !hit.pet.equals(target.getUniqueId())
                || !hit.owner.equals(target.getOwnerUniqueId()) || !target.isTamed() || !ready(pet)
                || !separate(pet, target, hit.owner))
            return false;
        return hit.response == Response.ANSWER ? postAttack(pet, target) : enemy(pet, Bukkit.getPlayer(hit.owner));
    }

    static boolean permit(Companion pet, LivingEntity target) {
        return pet != null && striking == pet && victim == target && target instanceof Tameable tame && tame.isTamed()
                && tame.getOwnerUniqueId() != null && opponent(pet, tame) && !target.isInsideVehicle()
                && !target.isAlliedTo(pet.wolf);
    }

    static boolean protectedPet(boolean isProtected, LivingEntity target, Wolf attacker) {
        return isProtected && (striking == null || striking.wolf != attacker || !permit(striking, target));
    }

    void counter() {
        if (fights.isEmpty()) return;
        long now = this.app.time;
        for (Companion pet : List.copyOf(fights.keySet())) {
            Hit hit = fights.get(pet);
            Wolf wolf = pet.wolf;
            if (hit == null || now >= hit.end || this.app.pet(wolf) != pet
                    || !(Bukkit.getEntity(hit.pet) instanceof Tameable rival) || !opponent(pet, rival)) {
                fights.remove(pet);
                continue;
            }
            if (pet.nextAttack > now || !wolf.isTicking() || !rival.isTicking() || rival.isInsideVehicle()
                    || PvpManeuvers.state(pet).restUntil > now || pet.fireResponse != null && pet.fireResponse.seeking
                    || !Tactics.touches(wolf, rival) || !wolf.hasLineOfSight(rival) || CombatRules.waitHit(pet, rival)
                    || !hit.intercepting(now) && openBite(pet, rival, hit.owner))
                continue;
            striking = pet;
            victim = rival;
            try {
                if (permit(pet, rival)) {
                    pet.nextAttack = now + this.app.cfg.attackTicks;
                    this.app.combat.strike(pet, rival);
                    // Do not spend the same incident on a second bite. A new
                    // hit can immediately earn its own response.
                    fights.remove(pet, hit);
                }
            } finally {
                striking = null;
                victim = null;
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

    private enum Response {
        NORMAL, // a known adversary
        COVER, // intercept for the first 26 of the 80 ticks
        ANSWER // only the exact sentry that bit this handler
    }

    record Hit(UUID pet, UUID owner, long end, Response response) {
        Hit(UUID pet, UUID owner, long end) { this(pet, owner, end, Response.NORMAL); }
        boolean intercepting(long now) {
            return response == Response.COVER && now < end - RESPONSE_TICKS + COVER_TICKS;
        }
    }
}
