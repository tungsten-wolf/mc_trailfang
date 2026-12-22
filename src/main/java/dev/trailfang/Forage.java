package dev.trailfang;

import io.papermc.paper.event.player.PlayerPickEntityEvent;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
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
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.util.BoundingBox;

final class Forage implements Listener {
    private final TrailFang app;
    private final Map<Forage.Cell, Collection<Item>> items = new HashMap<>();
    private long tick = -1L;
    private final Map<UUID, Long> lastPick = new HashMap<>();
    private final Map<UUID, Long> lastSupplyTick = new HashMap<>();
    private final Map<UUID, Long> nextHint = new HashMap<>();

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
        new PackRelations(app);
    }

    private static boolean autoForage(Material type) {
        return type == Material.ROTTEN_FLESH;
    }

    /** The only text left here: damaged data needs an administrator, and no particle can say that. */
    private void dataError(Player player) {
        player.sendActionBar(Component.text(LocaleText.msg("먹이 데이터 오류: 서버 관리자에게 문의하세요.", "Food data error: contact an administrator.")));
    }

    /** Whether the held item, or an empty hand, would do something to this wolf while sneaking. */
    private ItemStack offer(Companion pet, ItemStack held) {
        if (held == null || held.isEmpty()) {
            return pet.bag.locked() ? null : pet.bag.first();
        } else if (this.app.cfg.heal.containsKey(held.getType())) {
            return pet.wolf.isAdult() && pet.bag.accepts(held.asQuantity(1), false) > 0 ? held : null;
        }

        return this.app.armor != null && this.app.armor.canRepair(pet.wolf, held.getType()) ? held : null;
    }

    // Sneaking next to a wolf shows what a right-click would move: food into the bag, food out
    // of it, or repair material onto the armor.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void sneak(PlayerToggleSneakEvent event) {
        Player player = event.getPlayer();
        long now = this.app.time;
        if (!event.isSneaking() || player.getGameMode() == GameMode.SPECTATOR || now < this.nextHint.getOrDefault(player.getUniqueId(), 0L)) {
            return;
        }

        this.nextHint.values().removeIf(at -> at <= now);
        ItemStack held = player.getInventory().getItemInMainHand();
        Location here = player.getLocation();
        for (Companion pet : this.app.pets.values()) {
            if (supplyEligible(pet, player) && pet.wolf.getLocation().distanceSquared(here) <= 25.0) {
                ItemStack item = this.offer(pet, held);
                if (item != null) {
                    Cue.crumbs(player, pet.wolf, item);
                    this.nextHint.put(player.getUniqueId(), now + 60L);
                }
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
                        if (visited != null && (visited.grudge.foes.contains(player.getUniqueId()) || visited.grudge.wary.containsKey(player.getUniqueId()))) {
                            int outcome = visited.appease(player.getUniqueId(), healing);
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
                                    wolf.getWorld().playSound(at, Sound.ENTITY_WOLF_AMBIENT, 0.7F, Math.min(2.0F, wolf.getSoundPitch() + 0.15F));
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
                    ItemStack first = pet.bag.first();
                    ItemStack shown = first == null ? null : first.asQuantity(1);
                    if (shown == null || pet.bag.withdrawTo(inventory) == 0) {
                        Cue.refuse(wolf);
                        return;
                    }

                    pet.fetch = null;
                    pet.nextPickup = this.app.time + 60L;
                    Cue.crumbs(player, wolf, shown);
                    player.playSound(wolf.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.6F, 1.1F);
                } else if (isFood) {
                    if (this.feedPack(player, wolf.getLocation(), held, EquipmentSlot.HAND).itemsGiven() > 0) {
                        player.swingMainHand();
                    } else if (pet.bag.locked()) {
                        this.dataError(player);
                    } else {
                        Cue.refuse(wolf);
                    }
                } else if (this.app.armor.repairPack(player, wolf.getLocation(), held, EquipmentSlot.HAND).wolves() == 0) {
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

    PackFeedResult feedPack(Player owner, Location center, ItemStack held, EquipmentSlot handSlot) {
        if (owner == null || center == null || held == null || held.isEmpty() || !this.app.cfg.heal.containsKey(held.getType())) {
            return new PackFeedResult(0, 0);
        }
        List<Companion> targets = new java.util.ArrayList<>();
        for (Companion c : List.copyOf(this.app.pets.values())) {
            if (supplyEligible(c, owner) && c.wolf.isAdult() && !c.bag.locked() && c.wolf.getLocation().distanceSquared(center) <= 144.0) {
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
            owner.playSound(center, Sound.ENTITY_ITEM_PICKUP, 0.65F, 1.15F);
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
                        int level = SitLevel.of(wolf);
                        Location center = wolf.getLocation();
                        this.app.syncingPack = true;

                        try {
                            for (Companion other : List.copyOf(this.app.pets.values())) {
                                Wolf otherWolf = other.wolf;
                                if (controllable(other, player) && !(otherWolf.getLocation().distanceSquared(center) > 144.0)) {
                                    // The clicked wolf always obeys. A posted wolf ignores orders meant for the resting pack.
                                    if (other != pet && (sit ? SitLevel.onDuty(other) : SitLevel.of(otherWolf) > level)) {
                                        continue;
                                    }

                                    if (!sit && other.sitHome != null) {
                                        other.clearSitHome();
                                    }

                                    if (otherWolf.isSitting() == sit) {
                                        if (!sit) {
                                            SitLevel.clear(otherWolf);
                                        } else {
                                            PackRelations.lowerNearby(other);
                                        }
                                    } else {
                                        boolean posted = sit && SitLevel.onDuty(other);
                                        otherWolf.setSitting(sit);
                                        if (otherWolf.isSitting() == sit) {
                                            if (!posted) {
                                                SitLevel.clear(otherWolf);
                                            }

                                            if (sit) {
                                                other.sit();
                                            } else {
                                                other.clearSitHome();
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

    private int amount(Companion pet, Item item) {
        if (item.isValid()
            && item.getWorld() == pet.wolf.getWorld()
            && item.getPickupDelay() <= 0
            && item.canMobPickup()
            && (item.getOwner() == null || pet.ownerId.equals(item.getOwner()))) {
            ItemStack stack = item.getItemStack();
            return autoForage(stack.getType()) && this.app.cfg.heal.containsKey(stack.getType()) ? pet.bag.accepts(stack, true) : 0;
        }

        return 0;
    }

    private boolean reachable(Companion pet, Player owner, Item item) {
        double range = this.app.cfg.pickup;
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
                pet.nextPickup = now + 20L;
                double best = -Double.MAX_VALUE;
                Location here = wolf.getLocation();

                for (Item item : this.nearby(here)) {
                    if (!(Math.abs(here.getY() - item.getLocation().getY()) > 3.0) && this.reachable(pet, owner, item) && this.amount(pet, item) != 0) {
                        ItemStack stack = item.getItemStack();
                        double value = pet.bag.heal(stack);
                        value -= wolf.getLocation().distanceSquared(item.getLocation()) * 0.025;
                        if (value > best && wolf.hasLineOfSight(item)) {
                            pet.fetch = item;
                            best = value;
                            pet.fetchUntil = now + 90L;
                        }
                    }
                }
            }

            Item target = pet.fetch;
            if (target != null && !(wolf.getLocation().distanceSquared(target.getLocation()) > 2.25) && wolf.hasLineOfSight(target)) {
                pet.fetch = null;
                int taken = this.amount(pet, target);
                if (taken > 0) {
                    ItemStack original = target.getItemStack().clone();
                    pet.nextPickup = now + 20L;
                    if (!new EntityPickupItemEvent(wolf, target, original.getAmount() - taken).callEvent()) {
                        pet.nextPickup = now + 80L;
                    } else if (pet.free()
                        && pet.ownedBy(owner)
                        && target.isValid()
                        && original.equals(target.getItemStack())
                        && this.amount(pet, target) == taken
                        && !(wolf.getLocation().distanceSquared(target.getLocation()) > 2.25)) {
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
                    }
                }
            }
        } else {
            pet.fetch = null;
        }
    }

    private record Cell(UUID world, int x, int y, int z) {
    }
}
