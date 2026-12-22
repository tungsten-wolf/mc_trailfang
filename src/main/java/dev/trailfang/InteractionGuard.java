package dev.trailfang;

import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.event.player.PlayerTrackEntityEvent;
import io.papermc.paper.event.player.PlayerUntrackEntityEvent;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

/**
 * Two-tier owner right-click guard for tamed wolves.
 *
 * Tier 1 (Pure Paper API, always active in USABLE_ITEMS mode):
 *   Cancels PlayerInteractEntityEvent completely when the owner right-clicks their wolf
 *   while holding a right-click-usable item (food, bow, crossbow, shield, potion, pearl,
 *   goat horn, trident, bucket, etc.) — while preserving every wolf-specific interaction
 *   (healing/breeding meat, sneaking pantry storage, armor equip/repair, dye, shears, lead, name tag).
 *
 * Tier 2 (Optional client-side passthrough via PlatformBridge):
 *   Temporarily sends an empty DATA_OWNERUUID_ID metadata packet exclusively to the owner
 *   while they hold a blocked usable item, so the vanilla client's Wolf.mobInteract returns
 *   InteractionResult.PASS and immediately starts bow draw / eating / shield block / pearl throw
 *   even with the crosshair directly on the wolf. Automatically degrades to Tier 1 if unavailable.
 */
final class InteractionGuard implements Listener {
    private static final double RANGE_ENTER_SQ = 48.0 * 48.0;
    private static final double RANGE_EXIT_SQ = 54.0 * 54.0;

    // Only items that do something when used in the air. Flint and steel, fire charges, brushes,
    // bone meal and filled maps do not. Lava is left out on purpose: passing the click through
    // the wolf could pour it at the wolf's feet.
    private static final Set<Material> RIGHT_CLICK_TOOLS = EnumSet.of(
        Material.BOW,
        Material.CROSSBOW,
        Material.TRIDENT,
        Material.WOODEN_SPEAR,
        Material.STONE_SPEAR,
        Material.COPPER_SPEAR,
        Material.GOLDEN_SPEAR,
        Material.IRON_SPEAR,
        Material.DIAMOND_SPEAR,
        Material.NETHERITE_SPEAR,
        Material.SHIELD,
        Material.SPYGLASS,
        Material.GOAT_HORN,
        Material.FISHING_ROD,
        Material.CARROT_ON_A_STICK,
        Material.WARPED_FUNGUS_ON_A_STICK,
        Material.ENDER_PEARL,
        Material.ENDER_EYE,
        Material.WIND_CHARGE,
        Material.SNOWBALL,
        Material.EGG,
        Material.BLUE_EGG,
        Material.BROWN_EGG,
        Material.SPLASH_POTION,
        Material.LINGERING_POTION,
        Material.EXPERIENCE_BOTTLE,
        Material.FIREWORK_ROCKET,
        Material.WRITABLE_BOOK,
        Material.WRITTEN_BOOK,
        Material.MAP,
        Material.BUCKET,
        Material.WATER_BUCKET,
        Material.POWDER_SNOW_BUCKET,
        Material.MILK_BUCKET,
        Material.COD_BUCKET,
        Material.SALMON_BUCKET,
        Material.PUFFERFISH_BUCKET,
        Material.TROPICAL_FISH_BUCKET,
        Material.AXOLOTL_BUCKET,
        Material.TADPOLE_BUCKET
    );

    private static final Set<Material> VANILLA_CONSUMABLES = EnumSet.of(
        Material.APPLE,
        Material.GOLDEN_APPLE,
        Material.ENCHANTED_GOLDEN_APPLE,
        Material.BREAD,
        Material.CARROT,
        Material.GOLDEN_CARROT,
        Material.POTATO,
        Material.BAKED_POTATO,
        Material.POISONOUS_POTATO,
        Material.BEETROOT,
        Material.BEETROOT_SOUP,
        Material.MUSHROOM_STEW,
        Material.RABBIT_STEW,
        Material.SUSPICIOUS_STEW,
        Material.MELON_SLICE,
        Material.SWEET_BERRIES,
        Material.GLOW_BERRIES,
        Material.CHORUS_FRUIT,
        Material.COOKIE,
        Material.PUMPKIN_PIE,
        Material.DRIED_KELP,
        Material.COD,
        Material.COOKED_COD,
        Material.SALMON,
        Material.COOKED_SALMON,
        Material.TROPICAL_FISH,
        Material.PUFFERFISH,
        Material.SPIDER_EYE,
        Material.HONEY_BOTTLE,
        Material.POTION,
        Material.MILK_BUCKET,
        Material.OMINOUS_BOTTLE,
        Material.BEEF,
        Material.COOKED_BEEF,
        Material.PORKCHOP,
        Material.COOKED_PORKCHOP,
        Material.MUTTON,
        Material.COOKED_MUTTON,
        Material.CHICKEN,
        Material.COOKED_CHICKEN,
        Material.RABBIT,
        Material.COOKED_RABBIT,
        Material.ROTTEN_FLESH
    );

    private static final Set<Material> WOLF_MEAT = EnumSet.of(
        Material.BEEF,
        Material.COOKED_BEEF,
        Material.PORKCHOP,
        Material.COOKED_PORKCHOP,
        Material.MUTTON,
        Material.COOKED_MUTTON,
        Material.CHICKEN,
        Material.COOKED_CHICKEN,
        Material.RABBIT,
        Material.COOKED_RABBIT,
        Material.ROTTEN_FLESH
    );

    /** The rest of vanilla's wolf_food. It heals and breeds wolves by hand but does not go into the bag. */
    private static final Set<Material> WOLF_SIDE_DISH = EnumSet.of(
        Material.COD,
        Material.COOKED_COD,
        Material.SALMON,
        Material.COOKED_SALMON,
        Material.TROPICAL_FISH,
        Material.PUFFERFISH,
        Material.RABBIT_STEW
    );

    private final TrailFang app;
    // ownerId -> (wolfId -> Wolf currently spoofed as non-owned on owner's client)
    private final Map<UUID, Map<UUID, Wolf>> spoofed = new HashMap<>();

    InteractionGuard(TrailFang app) {
        this.app = app;
    }

    static boolean isAir(ItemStack item) {
        if (item == null) return true;
        Material type = item.getType();
        return type == Material.AIR || type == Material.CAVE_AIR || type == Material.VOID_AIR || item.getAmount() <= 0;
    }

    static boolean isWolfMeat(ItemStack item, Settings cfg) {
        if (isAir(item)) return false;
        Material m = item.getType();
        if (WOLF_MEAT.contains(m)) return true;
        return cfg != null && cfg.heal != null && cfg.heal.containsKey(m);
    }

    /** Everything a vanilla wolf eats from a hand. Only {@link #isWolfMeat} also goes into the bag. */
    static boolean isWolfFood(ItemStack item, Settings cfg) {
        return !isAir(item) && (WOLF_SIDE_DISH.contains(item.getType()) || isWolfMeat(item, cfg));
    }

    static boolean isConsumable(ItemStack item) {
        if (isAir(item)) return false;
        if (VANILLA_CONSUMABLES.contains(item.getType())) return true;
        try {
            if (item.hasData(DataComponentTypes.CONSUMABLE) || item.hasData(DataComponentTypes.FOOD)) {
                return true;
            }
        } catch (LinkageError | RuntimeException ignored) {
        }
        return false;
    }

    static boolean isRightClickUsableItem(ItemStack item) {
        if (isAir(item)) return false;
        Material type = item.getType();
        if (RIGHT_CLICK_TOOLS.contains(type) || VANILLA_CONSUMABLES.contains(type)) {
            return true;
        }
        try {
            if (item.hasData(DataComponentTypes.CONSUMABLE)
                || item.hasData(DataComponentTypes.BLOCKS_ATTACKS)
                || item.hasData(DataComponentTypes.INSTRUMENT)) {
                return true;
            }
        } catch (LinkageError | RuntimeException ignored) {
        }
        return false;
    }

    /**
     * Returns true when the given item is specifically intended for wolf management
     * (collar dye, shears, lead, name tag, wolf/mineral armor equip, or armor repair material).
     */
    boolean isWolfUtilityItem(Wolf wolf, ItemStack item) {
        if (isAir(item)) return false;
        Material m = item.getType();
        if (m == Material.SHEARS || m == Material.LEAD || m == Material.NAME_TAG
            || m == Material.WOLF_ARMOR || m == Material.ARMADILLO_SCUTE
            || m.name().endsWith("_DYE")) {
            return true;
        }
        if (this.app.armor != null && this.app.armor.isMineral(item)) {
            return true;
        }
        // Check mineral repair material when worn armor is damaged
        if (wolf != null && this.app.armor != null) {
            EntityEquipment eq = wolf.getEquipment();
            if (eq != null) {
                ItemStack body = eq.getItem(EquipmentSlot.BODY);
                Armor.Tier tier = Armor.tier(this.app.armor.body(body));
                if (tier != null && !this.app.armor.disabled(body) && m == Armor.repairMaterial(tier)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static double wolfMaxHp(Wolf wolf) {
        try {
            AttributeInstance attr = wolf.getAttribute(Attribute.MAX_HEALTH);
            if (attr != null) return Math.max(1.0, attr.getValue());
        } catch (RuntimeException ignored) {
        }
        return 40.0;
    }

    private static boolean wolfCanEatOrBreed(Wolf wolf, boolean inCombat) {
        if (wolf.getHealth() + 0.05 < wolfMaxHp(wolf)) {
            return true;
        }
        if (inCombat) {
            return false;
        }
        try {
            if (!wolf.isAdult()) return !wolf.getAgeLock(); // Meat makes a pup grow faster.
            return wolf.canBreed() && wolf.getAge() == 0 && !wolf.isLoveMode();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    boolean isOwnerInCombat(Player owner, Companion pet) {
        if (pet != null && (pet.inCombat() || pet.wolf.getTarget() != null || pet.retreating)) {
            return true;
        }
        if (owner == null) return false;
        try {
            if (owner.getNoDamageTicks() > 0) return true;
            Location loc = owner.getLocation();
            if (loc.getWorld() != null) {
                for (LivingEntity e : loc.getWorld().getNearbyLivingEntities(loc, 10.0, 6.0, 10.0,
                        ent -> ent instanceof Enemy || (ent instanceof Player p && p != owner))) {
                    if (e instanceof Mob m && e instanceof Enemy && this.threatens(m, owner)) return true;
                    if (pet != null && e instanceof Player p && pet.grudge.foes.contains(p.getUniqueId())) return true;
                }
            }
        } catch (RuntimeException ignored) {
        }
        return false;
    }

    // A monster behind a wall or below the floor is not a fight. It must be after this pack and see its owner.
    private boolean threatens(Mob mob, Player owner) {
        LivingEntity target = mob.getTarget();
        boolean ours = target == owner || target instanceof Wolf w && owner.getUniqueId().equals(w.getOwnerUniqueId());
        return ours && mob.hasLineOfSight(owner);
    }

    private boolean isUsableModeActive() {
        return this.app.cfg != null && this.app.cfg.initialized
            && this.app.cfg.sitBlockMode == Settings.SitBlockMode.USABLE_ITEMS;
    }

    private boolean shouldOffhandBlock(Player owner, Companion pet, ItemStack offHand, boolean inCombat) {
        if (!isRightClickUsableItem(offHand)) return false;
        Settings.OffhandBlockMode mode = (this.app.cfg != null && this.app.cfg.initialized)
            ? this.app.cfg.offhandBlockMode
            : Settings.OffhandBlockMode.COMBAT;
        if (mode == Settings.OffhandBlockMode.NEVER) return false;
        if (mode == Settings.OffhandBlockMode.ALWAYS) return true;
        // COMBAT mode: block offhand shield/usable in combat, or offhand consumable when player is hungry/injured.
        if (inCombat) return true;
        if (isConsumable(offHand) && owner != null) {
            try {
                if (owner.getFoodLevel() < 20) return true;
                AttributeInstance max = owner.getAttribute(Attribute.MAX_HEALTH);
                if (max != null && owner.getHealth() + 0.5 < max.getValue()) return true;
            } catch (RuntimeException ignored) {
            }
        }
        return false;
    }

    /**
     * Core decision shared between Tier 1 (server event cancellation) and Tier 2 (client metadata passthrough).
     */
    boolean shouldBlockInteraction(Player owner, Wolf wolf, ItemStack mainHand, ItemStack offHand, boolean sneaking) {
        if (!isUsableModeActive() || owner == null || wolf == null) return false;
        if (owner.getGameMode() == GameMode.SPECTATOR) return false;
        if (!wolf.isTamed() || !owner.getUniqueId().equals(wolf.getOwnerUniqueId())) return false;

        // 1. Dedicated wolf utility items (or sneaking with any armor repair material for bulk pack repair) ALWAYS interact normally.
        if (isWolfUtilityItem(wolf, mainHand) || (sneaking && !isAir(mainHand) && Armor.isAnyRepairMaterial(mainHand.getType()))) {
            return false;
        }
        if (sneaking && Looks.handles(this.app.cfg, mainHand)) return false;

        Companion pet = this.app.pet(wolf);
        boolean inCombat = isOwnerInCombat(owner, pet);

        // 2. Wolf meat in main hand: allow sneaking pantry storage, healing, and peaceful breeding;
        //    otherwise block so player can eat their own steak without sitting the wolf!
        if (isWolfFood(mainHand, this.app.cfg)) {
            if (sneaking && isWolfMeat(mainHand, this.app.cfg)) return false;
            return !wolfCanEatOrBreed(wolf, inCombat);
        }

        // 3. Any other right-click-usable item in main hand (bow, food, shield, pearl, potion, horn, bucket, etc.)
        if (isRightClickUsableItem(mainHand)) {
            return true;
        }

        // 4. Main hand is empty or a non-usable item (sword, pickaxe, block, etc.):
        //    Check offhand policy (e.g. Sword + Shield / Offhand Golden Apple during combat).
        if (isWolfUtilityItem(wolf, offHand)) {
            return false;
        }
        if (isWolfFood(offHand, this.app.cfg) && wolfCanEatOrBreed(wolf, inCombat)) {
            return false;
        }
        return shouldOffhandBlock(owner, pet, offHand, inCombat);
    }

    // -------------------------------------------------------------------------
    // Tier 1: Pure Paper API complete interaction cancellation
    // -------------------------------------------------------------------------
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInteract(PlayerInteractEntityEvent event) {
        if (!isUsableModeActive()) return;
        if (!(event.getRightClicked() instanceof Wolf wolf) || !wolf.isTamed()) return;
        Player owner = event.getPlayer();
        if (!owner.getUniqueId().equals(wolf.getOwnerUniqueId())) return;

        PlayerInventory inv = owner.getInventory();
        ItemStack mainHand = inv.getItemInMainHand();
        ItemStack offHand = inv.getItemInOffHand();
        if (shouldBlockInteraction(owner, wolf, mainHand, offHand, owner.isSneaking())) {
            event.setCancelled(true);
        }
    }

    // -------------------------------------------------------------------------
    // Tier 2: Client-side OWNERUUID metadata passthrough sync
    // -------------------------------------------------------------------------
    private boolean tier2Active() {
        return isUsableModeActive()
            && this.app.cfg != null && this.app.cfg.passthroughOwnerUse
            && PlatformBridge.isOwnerPassthroughAvailable();
    }

    void sync() {
        if (!tier2Active()) {
            if (!this.spoofed.isEmpty()) {
                restoreAll();
            }
            return;
        }
        if (this.app.time % 4L != 0L) return;

        Set<UUID> seenOwners = new HashSet<>();
        for (Companion c : this.app.pets.values()) {
            if (seenOwners.add(c.ownerId)) {
                Player owner = Bukkit.getPlayer(c.ownerId);
                if (owner != null && owner.isOnline()) {
                    PlayerInventory inv = owner.getInventory();
                    syncOwner(owner, inv.getItemInMainHand(), inv.getItemInOffHand(), owner.isSneaking());
                } else {
                    this.spoofed.remove(c.ownerId);
                }
            }
        }
        // Clean up owners with no remaining tracked wolves
        this.spoofed.keySet().removeIf(id -> !seenOwners.contains(id));
    }

    void syncOwner(Player owner, ItemStack mainHand, ItemStack offHand, boolean sneaking) {
        if (owner == null || !owner.isOnline()) return;
        UUID ownerId = owner.getUniqueId();
        if (!tier2Active()) {
            restoreOwner(owner);
            return;
        }

        Map<UUID, Wolf> current = this.spoofed.get(ownerId);
        Set<UUID> desired = null;
        Location ownerLoc = owner.getLocation();

        for (Companion c : this.app.pets.values()) {
            if (!ownerId.equals(c.ownerId)) continue;
            Wolf w = c.wolf;
            if (!w.isValid() || w.isDead() || w.getWorld() != owner.getWorld()) continue;

            boolean already = current != null && current.containsKey(w.getUniqueId());
            double limitSq = already ? RANGE_EXIT_SQ : RANGE_ENTER_SQ;
            if (w.getLocation().distanceSquared(ownerLoc) > limitSq) continue;

            if (shouldBlockInteraction(owner, w, mainHand, offHand, sneaking)) {
                if (desired == null) desired = new HashSet<>();
                desired.add(w.getUniqueId());
                if (!already) {
                    if (PlatformBridge.sendOwnerPassthrough(owner, w, true)) {
                        if (current == null) {
                            current = new HashMap<>();
                            this.spoofed.put(ownerId, current);
                        }
                        current.put(w.getUniqueId(), w);
                    }
                }
            }
        }

        if (current != null && !current.isEmpty()) {
            Iterator<Map.Entry<UUID, Wolf>> it = current.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<UUID, Wolf> entry = it.next();
                if (desired == null || !desired.contains(entry.getKey())) {
                    Wolf w = entry.getValue();
                    if (w.isValid() && !w.isDead() && w.getWorld() == owner.getWorld()) {
                        PlatformBridge.sendOwnerPassthrough(owner, w, false);
                    }
                    it.remove();
                }
            }
            if (current.isEmpty()) {
                this.spoofed.remove(ownerId);
            }
        }
    }

    void restoreWolf(Wolf wolf) {
        if (wolf == null) return;
        UUID wid = wolf.getUniqueId();
        Iterator<Map.Entry<UUID, Map<UUID, Wolf>>> it = this.spoofed.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Map<UUID, Wolf>> entry = it.next();
            Wolf removed = entry.getValue().remove(wid);
            if (removed != null) {
                Player owner = Bukkit.getPlayer(entry.getKey());
                if (owner != null && owner.isOnline() && removed.isValid() && owner.getWorld() == removed.getWorld()) {
                    PlatformBridge.sendOwnerPassthrough(owner, removed, false);
                }
                if (entry.getValue().isEmpty()) {
                    it.remove();
                }
            }
        }
    }

    void restoreOwner(Player owner) {
        if (owner == null) return;
        Map<UUID, Wolf> map = this.spoofed.remove(owner.getUniqueId());
        if (map == null || map.isEmpty() || !owner.isOnline()) return;
        for (Wolf w : map.values()) {
            if (w.isValid() && !w.isDead() && w.getWorld() == owner.getWorld()) {
                PlatformBridge.sendOwnerPassthrough(owner, w, false);
            }
        }
    }

    void restoreAll() {
        for (Map.Entry<UUID, Map<UUID, Wolf>> entry : Map.copyOf(this.spoofed).entrySet()) {
            Player owner = Bukkit.getPlayer(entry.getKey());
            if (owner != null && owner.isOnline()) {
                for (Wolf w : entry.getValue().values()) {
                    if (w.isValid() && !w.isDead() && w.getWorld() == owner.getWorld()) {
                        PlatformBridge.sendOwnerPassthrough(owner, w, false);
                    }
                }
            }
        }
        this.spoofed.clear();
    }

    int activeSpoofedCount() {
        int sum = 0;
        for (var map : this.spoofed.values()) sum += map.size();
        return sum;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSlotChange(PlayerItemHeldEvent event) {
        if (!tier2Active()) return;
        Player p = event.getPlayer();
        PlayerInventory inv = p.getInventory();
        syncOwner(p, inv.getItem(event.getNewSlot()), inv.getItemInOffHand(), p.isSneaking());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSwapHands(PlayerSwapHandItemsEvent event) {
        if (!tier2Active()) return;
        Player p = event.getPlayer();
        syncOwner(p, event.getMainHandItem(), event.getOffHandItem(), p.isSneaking());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onToggleSneak(PlayerToggleSneakEvent event) {
        if (!tier2Active()) return;
        Player p = event.getPlayer();
        PlayerInventory inv = p.getInventory();
        ItemStack main = inv.getItemInMainHand();
        ItemStack off = inv.getItemInOffHand();
        if (isWolfMeat(main, this.app.cfg) || isWolfMeat(off, this.app.cfg)
            || (!isAir(main) && Armor.isAnyRepairMaterial(main.getType()))) {
            syncOwner(p, main, off, event.isSneaking());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTrack(PlayerTrackEntityEvent event) {
        if (!tier2Active()) return;
        if (!(event.getEntity() instanceof Wolf wolf) || !wolf.isTamed()) return;
        Player p = event.getPlayer();
        if (!p.getUniqueId().equals(wolf.getOwnerUniqueId())) return;
        // Re-apply 1 tick later so our spoof arrives right after the server's initial entity metadata packet.
        AiTimer.later(this.app, () -> {
            if (p.isOnline() && wolf.isValid()) {
                PlayerInventory inv = p.getInventory();
                Map<UUID, Wolf> cur = this.spoofed.get(p.getUniqueId());
                if (cur != null) cur.remove(wolf.getUniqueId());
                syncOwner(p, inv.getItemInMainHand(), inv.getItemInOffHand(), p.isSneaking());
            }
        });
    }

    @EventHandler
    public void onUntrack(PlayerUntrackEntityEvent event) {
        if (event.getEntity() instanceof Wolf wolf) {
            Map<UUID, Wolf> cur = this.spoofed.get(event.getPlayer().getUniqueId());
            if (cur != null) {
                cur.remove(wolf.getUniqueId());
                if (cur.isEmpty()) this.spoofed.remove(event.getPlayer().getUniqueId());
            }
        }
    }

    @EventHandler
    public void onEntityRemove(EntityRemoveFromWorldEvent event) {
        if (event.getEntity() instanceof Wolf wolf) {
            UUID wid = wolf.getUniqueId();
            this.spoofed.values().removeIf(map -> {
                map.remove(wid);
                return map.isEmpty();
            });
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        this.spoofed.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        this.spoofed.remove(event.getPlayer().getUniqueId());
    }
}
