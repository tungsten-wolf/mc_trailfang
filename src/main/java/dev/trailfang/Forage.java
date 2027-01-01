package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder.PathResult;
import io.papermc.paper.event.player.PlayerPickEntityEvent;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.kyori.adventure.text.Component;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.BoundingBox;

final class Forage implements Listener {
    private final TrailFang app;
    private final Map<Forage.Cell, Collection<Item>> items = new HashMap<>();
    private long tick = -1L;
    private final Map<UUID, Long> lastPick = new HashMap<>();
    private final Map<UUID, Long> lastSupplyTick = new HashMap<>();
    private final Map<UUID, Long> nextHint = new HashMap<>();

    /** How far from its owner a hungry wolf may be while it goes for food. */
    static final double ROAM = 16;
    /** Food this close to another player is theirs. */
    private static final double THEIRS = 6;
    /** Ticks for the owner to pick up what fell in front of them. */
    private static final int FIRST = 40;
    private static final double MOUTH = 1.5;
    /** Food without a way to it, until when. */
    private final Map<Item, Long> beyond = new WeakHashMap<>();
    private long deathTick = -1L;
    private final List<Location> deaths = new ArrayList<>();
    private final NamespacedKey belongings;

    private Collection<Item> nearby(Location at) {
        if (this.tick != this.app.time) {
            this.tick = this.app.time;
            this.items.clear();
        }

        Forage.Cell cell = new Forage.Cell(at.getWorld().getUID(), at.getBlockX() >> 3, at.getBlockY() >> 3, at.getBlockZ() >> 3);
        return this.items
            .computeIfAbsent(
                cell,
                key -> at.getWorld()
                    .getNearbyEntitiesByType(
                        Item.class, new Location(at.getWorld(), 8 * key.x + 4, 8 * key.y + 4, 8 * key.z + 4), this.app.cfg.pickup + 4, 7.0
                    )
            );
    }

    Forage(TrailFang app) {
        this.app = app;
        this.belongings = new NamespacedKey(app, "belongings");
        new PackRelations(app);
    }

    private static boolean autoForage(Material type) {
        return type == Material.ROTTEN_FLESH;
    }

    /** The only text left here: damaged data needs an administrator, and no particle can say that. */
    private void dataError(Player player) {
        player.sendActionBar(Component.text(LocaleText.msg("먹이 데이터 오류: 서버 관리자에게 문의하세요.", "Food data error: contact an administrator.")));
    }

    // Sneaking next to a wolf with repair material in hand shows whose armor it would mend.
    // Food shows nothing here: crumbs of food mean that a wolf is eating (Pantry.eat).
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void sneak(PlayerToggleSneakEvent event) {
        Player player = event.getPlayer();
        long now = this.app.time;
        if (!event.isSneaking() || player.getGameMode() == GameMode.SPECTATOR || now < this.nextHint.getOrDefault(player.getUniqueId(), 0L)) {
            return;
        }

        this.nextHint.values().removeIf(at -> at <= now);
        ItemStack held = player.getInventory().getItemInMainHand();
        if (this.app.armor == null || held == null || held.isEmpty() || this.app.cfg.heal.containsKey(held.getType())) {
            return;
        }
        Location here = player.getLocation();
        for (Companion pet : this.app.pets.values()) {
            if (supplyEligible(pet, player) && pet.wolf.getLocation().distanceSquared(here) <= 25.0
                && this.app.armor.canRepair(pet.wolf, held.getType())) {
                Cue.chips(player, pet.wolf, held);
                this.nextHint.put(player.getUniqueId(), now + 60L);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void hand(PlayerInteractEntityEvent event) {
        Player player = event.getPlayer();
        if (event.getRightClicked() instanceof Wolf wolf) {
            if (wolf.isTamed() && player.getGameMode() != GameMode.SPECTATOR) {
                if (event.getHand() == EquipmentSlot.OFF_HAND) {
                    if (player.getUniqueId().equals(wolf.getOwnerUniqueId())
                        && this.lastSupplyTick.getOrDefault(player.getUniqueId(), -10L) == this.app.time) {
                        event.setCancelled(true);
                    }
                    return;
                }
                if (event.getHand() != EquipmentSlot.HAND) {
                    return;
                }
                PlayerInventory inventory = player.getInventory();
                ItemStack held = inventory.getItemInMainHand();
                if (!player.getUniqueId().equals(wolf.getOwnerUniqueId())) {
                    if (!wolf.isAdult()) {
                        return;
                    }

                    Double healing = this.app.cfg.heal.get(held.getType());
                    if (healing != null && !(healing <= 0.0)) {
                        Companion visited = this.app.track(wolf);
                        if (visited != null && (visited.grudge.foes.contains(player.getUniqueId()) || visited.grudge.wary.containsKey(player.getUniqueId())
                            || Exile.hides(visited, player.getUniqueId()))) {
                            int outcome = Exile.hides(visited, player.getUniqueId()) ? this.app.wild.exile.appease(visited, player.getUniqueId(), healing)
                                : visited.appease(player.getUniqueId(), healing);
                            if (outcome <= 0) {
                                Cue.refuse(wolf);
                                return;
                            }

                            event.setCancelled(true);
                            this.shareTruce(visited, player, healing);
                            if (player.getGameMode() != GameMode.CREATIVE) {
                                inventory.setItemInMainHand(held.getAmount() <= 1 ? ItemStack.empty() : held.asQuantity(held.getAmount() - 1));
                            }

                            Location at = wolf.getLocation().add(0.0, wolf.getHeight() * 0.6, 0.0);
                            wolf.getWorld().playSound(at, Sound.ENTITY_GENERIC_EAT, 0.75F, 1.0F);
                            if (outcome == 2) {
                                Cue.hearts(wolf, 5);
                                if (!wolf.isSilent()) {
                                    wolf.getWorld().playSound(at, Voices.bark(wolf), 0.7F, Math.min(2.0F, wolf.getSoundPitch() + 0.15F));
                                }
                            } else {
                                Cue.hearts(wolf, 1);
                            }

                            return;
                        }

                        return;
                    }

                    return;
                }

                if (!player.isSneaking()) {
                    return;
                }

                boolean emptyHand = held == null || held.isEmpty();
                boolean isFood = !emptyHand && this.app.cfg.heal.containsKey(held.getType());
                boolean isRepair = !emptyHand && !isFood && this.app.armor != null && Armor.isAnyRepairMaterial(held.getType());
                if (!emptyHand && !isFood && !isRepair) {
                    return;
                }
                if (isFood && !wolf.isAdult()) {
                    return; // Vanilla feeds a pup by hand. It cannot eat from a bag.
                }

                Companion pet = this.app.track(wolf);
                if (pet == null) {
                    return;
                }

                event.setCancelled(true);
                if (this.lastSupplyTick.size() > 64) {
                    this.lastSupplyTick.values().removeIf(t -> this.app.time - t > 10L);
                }
                this.lastSupplyTick.put(player.getUniqueId(), this.app.time);

                if (emptyHand && pet.legacySword != null) {
                    pet.returnLegacy(inventory, inventory.getHeldItemSlot());
                    player.playSound(wolf.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.6F, 1.1F);
                    return;
                }

                if (emptyHand) {
                    if (pet.bag.locked()) {
                        this.dataError(player);
                        return;
                    }
                    if (pet.bag.withdrawTo(inventory) == 0) {
                        Cue.refuse(wolf);
                        return;
                    }

                    pet.fetch = null;
                    pet.nextPickup = this.app.time + 60L;
                    player.playSound(wolf.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.6F, 1.1F);
                } else if (isFood) {
                    if (this.feedPack(player, wolf, held, EquipmentSlot.HAND).itemsGiven() > 0) {
                        player.swingMainHand();
                    } else if (pet.bag.locked()) {
                        this.dataError(player);
                    } else {
                        Cue.refuse(wolf);
                    }
                } else if (this.app.armor.repairPack(player, wolf, held, EquipmentSlot.HAND).wolves() == 0) {
                    Cue.refuse(wolf);
                }
                return;
            }
        }
    }

    private static boolean controllable(Companion pet, Player player) {
        Wolf wolf = pet.wolf;
        return pet.ownedBy(player)
            && wolf.isValid()
            && !wolf.isDead()
            && wolf.getWorld() == player.getWorld()
            && !wolf.isLeashed()
            && !wolf.isInsideVehicle()
            && wolf.hasAI()
            && wolf.isAware();
    }

    private static boolean pickReach(Player player, Wolf wolf) {
        AttributeInstance range = player.getAttribute(Attribute.ENTITY_INTERACTION_RANGE);
        double reach = range == null ? 3.0 : range.getValue();
        if (Double.isFinite(reach) && !(reach < 0.0)) {
            Location eye = player.getEyeLocation();
            BoundingBox box = wolf.getBoundingBox();
            double dx = eye.getX() - Math.clamp(eye.getX(), box.getMinX(), box.getMaxX());
            double dy = eye.getY() - Math.clamp(eye.getY(), box.getMinY(), box.getMaxY());
            double dz = eye.getZ() - Math.clamp(eye.getZ(), box.getMinZ(), box.getMaxZ());
            return dx * dx + dy * dy + dz * dz <= (reach + 0.5) * (reach + 0.5) && player.hasLineOfSight(wolf);
        }

        return false;
    }

    private static boolean supplyEligible(Companion c, Player owner) {
        Wolf w = c.wolf;
        return c.ownedBy(owner) && w.isValid() && !w.isDead() && w.getWorld() == owner.getWorld();
    }

    record PackFeedResult(int wolves, int itemsGiven) {}

    /** One meal is offered to the whole pack, or the visitor would have to feed each wolf while the others attack. */
    private void shareTruce(Companion fed, Player visitor, double healing) {
        UUID id = visitor.getUniqueId();
        Location at = fed.wolf.getLocation();
        for (Companion other : List.copyOf(this.app.pets.values())) {
            if (other != fed
                && other.ownerId.equals(fed.ownerId)
                && other.wolf.isValid()
                && other.wolf.getWorld() == at.getWorld()
                && other.wolf.getLocation().distanceSquared(at) <= 144.0
                && other.grudge.foes.contains(id)
                && other.appease(id, healing) == 2) {
                Cue.hearts(other.wolf, 5);
            }
        }
    }

    /** Feeds the clicked wolf's team. */
    PackFeedResult feedPack(Player owner, Wolf clicked, ItemStack held, EquipmentSlot handSlot) {
        if (owner == null || clicked == null || held == null || held.isEmpty() || !this.app.cfg.heal.containsKey(held.getType())) {
            return new PackFeedResult(0, 0);
        }
        List<Companion> targets = new ArrayList<>();
        for (Companion c : List.copyOf(this.app.pets.values())) {
            if (supplyEligible(c, owner) && c.wolf.isAdult() && !c.bag.locked() && Team.hears(clicked, c.wolf)) {
                targets.add(c);
            }
        }
        if (targets.isEmpty()) {
            return new PackFeedResult(0, 0);
        }
        // One piece per wolf and click, emptiest bag first. Holding right-click keeps feeding.
        targets.sort(java.util.Comparator.comparingInt(c -> c.bag.count()));
        boolean creative = owner.getGameMode() == GameMode.CREATIVE;
        ItemStack one = held.asQuantity(1);
        java.util.Set<UUID> fed = new java.util.HashSet<>();
        int given = 0;

        for (Companion c : targets) {
            if (!creative && given == held.getAmount()) break;
            if (c.bag.accepts(one, false) == 0) continue;
            c.bag.accept(one.clone(), false);
            c.fetch = null;
            c.nextPickup = this.app.time + 60L;
            fed.add(c.wolf.getUniqueId());
            given++;
        }

        if (given > 0) {
            if (!creative) {
                int left = held.getAmount() - given;
                owner.getInventory().setItem(handSlot, left <= 0 ? null : held.asQuantity(left));
            }
            for (Companion c : targets) {
                if (fed.contains(c.wolf.getUniqueId())) {
                    Cue.pleased(c.wolf);
                }
            }
            owner.playSound(clicked.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.65F, 1.15F);
        }
        return new PackFeedResult(fed.size(), given);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void pick(PlayerPickEntityEvent event) {
        Player player = event.getPlayer();
        if (event.getEntity() instanceof Wolf wolf) {
            if (wolf.isTamed()
                && player.getUniqueId().equals(wolf.getOwnerUniqueId())
                && player.getGameMode() != GameMode.SPECTATOR
                && !player.isDead()
                && player.getWorld() == wolf.getWorld()) {
                event.setCancelled(true);
                if (pickReach(player, wolf) && !this.app.syncingPack) {
                    Companion pet = this.app.track(wolf);
                    if (pet == null) {
                        return;
                    }
                    long now = this.app.time;
                    UUID playerId = player.getUniqueId();
                    this.lastPick.values().removeIf(tick -> tick <= now - 4L);
                    if (this.lastPick.containsKey(playerId)) {
                        return;
                    }
                    this.lastPick.put(playerId, now);

                    if (controllable(pet, player)) {
                        boolean sit = !wolf.isSitting();
                        boolean everyone = player.isSneaking();
                        this.app.syncingPack = true;

                        try {
                            for (Companion other : List.copyOf(this.app.pets.values())) {
                                Wolf otherWolf = other.wolf;
                                if (controllable(other, player) && (everyone ? Team.near(wolf, otherWolf) : Team.hears(wolf, otherWolf))) {
                                    if (!sit) {
                                        other.clearSitHome();
                                    }

                                    if (otherWolf.isSitting() == sit) {
                                        if (sit) {
                                            PackRelations.lowerNearby(other);
                                        }
                                    } else {
                                        otherWolf.setSitting(sit);
                                        if (otherWolf.isSitting() == sit) {
                                            if (sit) {
                                                other.sit();
                                            }

                                            this.app.roster.note(otherWolf);
                                        }
                                    }
                                }
                            }
                        } finally {
                            this.app.syncingPack = false;
                        }
                        return;
                    }

                    return;
                }

                return;
            }
        }
    }

    // What a player drops when they die is theirs to come back for.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void died(PlayerDeathEvent event) {
        if (this.deathTick != this.app.time) this.deaths.clear();
        this.deathTick = this.app.time;
        this.deaths.add(event.getEntity().getLocation());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void dropped(ItemSpawnEvent event) {
        if (this.deathTick != this.app.time) return;
        Location at = event.getLocation();
        for (Location death : this.deaths) {
            if (death.getWorld() == at.getWorld() && death.distanceSquared(at) < 9.0) {
                event.getEntity().getPersistentDataContainer().set(this.belongings, PersistentDataType.BYTE, (byte) 1);
                return;
            }
        }
    }

    /** How many pieces of this pile the wolf takes. Rotten flesh is no use to anybody else, so the bag may fill up with it. */
    private int amount(Companion pet, Item item) {
        if (this.app.cfg.groundFood
            && item.isValid()
            && item.getWorld() == pet.wolf.getWorld()
            && item.getPickupDelay() <= 0
            && item.canMobPickup()
            && (item.getOwner() == null || pet.ownerId.equals(item.getOwner()))) {
            ItemStack stack = item.getItemStack();
            if (!this.app.cfg.heal.containsKey(stack.getType())
                || item.getPersistentDataContainer().has(this.belongings, PersistentDataType.BYTE)) return 0;
            boolean thrown = pet.ownerId.equals(item.getThrower());
            if (autoForage(stack.getType()) || thrown && !this.someones(pet, item)) return pet.bag.accepts(stack, true);
            if (item.getTicksLived() < FIRST && !Rations.hungry(pet) || this.someones(pet, item)) return 0;
            return Math.min(pet.bag.accepts(stack, false), Math.max(0, Rations.KEEP - pet.bag.count()));
        }

        return 0;
    }

    private boolean someones(Companion pet, Item item) {
        for (Player p : item.getWorld().getNearbyPlayers(item.getLocation(), THEIRS)) {
            if (!p.getUniqueId().equals(pet.ownerId) && p.getGameMode() != GameMode.SPECTATOR && !p.isDead()) return true;
        }
        return false;
    }

    private double range(Companion pet, boolean hungry) {
        return hungry ? Math.min(ROAM, 2.0 * this.app.cfg.pickup) : this.app.cfg.pickup;
    }

    /** A way that ends at the food and is not much longer than the straight line. */
    static boolean leads(Companion c, PathResult path, Location to) {
        return Routes.usable(c, path, to, true)
            && path.getPoints().size() - path.getNextPointIndex() <= 2.0 * c.wolf.getLocation().distance(to) + 6;
    }

    /** The caller has reserved one search. A way round a wall takes the wide one as well. Null when there is none. */
    static PathResult wayTo(Companion c, Location to) {
        PathResult path = c.wolf.getPathfinder().findPath(to);
        if (!leads(c, path, to) && NavRange.wide(c) && c.app.reserveWidePath()) path = NavRange.findWide(c, to);
        return leads(c, path, to) ? path : null;
    }

    /** A hungry wolf that was told to sit eats what lies in front of it, and stays seated. */
    void atFeet(Companion pet) {
        if (!this.app.cfg.groundFood || !Rations.hungry(pet)) return;
        Location here = pet.wolf.getLocation();
        for (Item item : here.getWorld().getNearbyEntitiesByType(Item.class, here, MOUTH)) {
            if (pet.wolf.hasLineOfSight(item) && this.take(pet, item)) return;
        }
    }

    private boolean reachable(Companion pet, Player owner, Item item) {
        double range = this.range(pet, Rations.hungry(pet));
        return item.getWorld() == owner.getWorld()
                && item.getLocation().distanceSquared(owner.getLocation()) <= (range + 5.0) * (range + 5.0)
                && item.getLocation().distanceSquared(pet.wolf.getLocation()) <= range * range
                && Landing.safeStep(item.getLocation())
            ? Recovery.reachable(pet, owner, item)
            : false;
    }

    void tick(Companion pet, Player owner) {
        Wolf wolf = pet.wolf;
        long now = this.app.time;
        if (!Recovery.blocked(pet, owner)
            && pet.escape == null
            && pet.intercept == null
            && !pet.called()
            && !pet.pressure.fleeing(now)
            && now >= pet.pursuit.guardUntil
            && pet.kite == null
            && now >= pet.escortUntil
            && now >= pet.recallUntil
            && wolf.getTarget() == null) {
            if (pet.fetch != null && (now >= pet.fetchUntil || this.amount(pet, pet.fetch) == 0 || !this.reachable(pet, owner, pet.fetch))) {
                pet.fetch = null;
                pet.nextPickup = now + 20L;
            }

            if (pet.fetch == null && now >= pet.nextPickup) {
                boolean hungry = Rations.hungry(pet) && !this.app.lookout.enemy(pet, now);
                pet.nextPickup = now + (hungry ? 8L : 20L);
                double best = -Double.MAX_VALUE;
                Location here = wolf.getLocation();

                for (Item item : hungry ? this.around(here, this.range(pet, true)) : this.nearby(here)) {
                    if (hungry && now < this.beyond.getOrDefault(item, 0L)) continue;
                    if (!(Math.abs(here.getY() - item.getLocation().getY()) > 3.0) && this.reachable(pet, owner, item) && this.amount(pet, item) != 0) {
                        ItemStack stack = item.getItemStack();
                        double value = pet.bag.heal(stack);
                        value -= wolf.getLocation().distanceSquared(item.getLocation()) * 0.025;
                        // Hunger finds food around a corner, if there is a way.
                        if (value > best && (hungry || wolf.hasLineOfSight(item))) {
                            pet.fetch = item;
                            best = value;
                            pet.fetchUntil = now + (hungry ? 200L : 90L);
                        }
                    }
                }
                if (hungry && pet.fetch != null && pet.fetch.getLocation().distanceSquared(here) > 2.25) {
                    Location to = pet.fetch.getLocation();
                    if (!this.app.reservePath()) {
                        pet.fetch = null;
                        pet.nextPickup = now + 1L;
                    } else {
                        PathResult way = wayTo(pet, to);
                        pet.fetchWay = way;
                        if (way == null) {
                            this.beyond.put(pet.fetch, now + 60L);
                            pet.fetch = null;
                        }
                    }
                }
            }

            Item target = pet.fetch;
            if (target != null && !(wolf.getLocation().distanceSquared(target.getLocation()) > 2.25) && wolf.hasLineOfSight(target)) {
                pet.fetch = null;
                if (pet.free() && pet.ownedBy(owner)) this.take(pet, target);
            }
        } else {
            pet.fetch = null;
        }
    }

    private boolean take(Companion pet, Item target) {
        Wolf wolf = pet.wolf;
        long now = this.app.time;
        int taken = this.amount(pet, target);
        if (taken <= 0) return false;
        ItemStack original = target.getItemStack().clone();
        pet.nextPickup = now + 20L;
        if (!new EntityPickupItemEvent(wolf, target, original.getAmount() - taken).callEvent()) {
            pet.nextPickup = now + 80L;
            return false;
        }
        if (!wolf.isValid() || !pet.ownerId.equals(wolf.getOwnerUniqueId()) || !target.isValid() || !original.equals(target.getItemStack())
            || this.amount(pet, target) != taken || wolf.getLocation().distanceSquared(target.getLocation()) > 2.25) {
            return false;
        }
        ItemStack swapped = pet.bag.accept(original.asQuantity(taken), true);
        boolean fullSwap = swapped != null && taken == original.getAmount();

        try {
            if (!fullSwap) {
                wolf.playPickupItemAnimation(target, taken);
            }
        } finally {
            if (fullSwap) {
                target.setItemStack(swapped);
                target.setOwner(pet.ownerId);
                target.setPickupDelay(30);
                target.setTicksLived(1);
            } else if (taken == original.getAmount()) {
                target.remove();
            } else {
                target.setItemStack(original.asQuantity(original.getAmount() - taken));
            }

            if (!fullSwap && swapped != null) {
                wolf.getWorld().dropItem(wolf.getLocation(), swapped, drop -> {
                    drop.setPickupDelay(30);
                    drop.setOwner(pet.ownerId);
                });
            }
        }

        wolf.getWorld().playSound(wolf.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.45F, 1.2F);
        return true;
    }

    private Collection<Item> around(Location at, double range) {
        return at.getWorld().getNearbyEntitiesByType(Item.class, at, range, 3.5);
    }

    private record Cell(UUID world, int x, int y, int z) {
    }
}
