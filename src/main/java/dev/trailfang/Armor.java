package dev.trailfang;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.CustomModelData;
import io.papermc.paper.datacomponent.item.DamageResistant;
import io.papermc.paper.datacomponent.item.DyedItemColor;
import io.papermc.paper.datacomponent.item.TooltipDisplay;
import io.papermc.paper.datacomponent.item.Equippable;
import io.papermc.paper.event.entity.EntityEquipmentChangedEvent;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.attribute.AttributeModifier.Operation;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.tag.DamageTypeTags;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockDispenseArmorEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.entity.EntityDamageEvent.DamageModifier;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.inventory.PrepareGrindstoneEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.inventory.PrepareSmithingEvent;
import org.bukkit.event.inventory.SmithItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerItemMendEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.GrindstoneInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.SmithingInventory;
import org.bukkit.inventory.SmithingTransformRecipe;
import org.bukkit.inventory.RecipeChoice.MaterialChoice;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.view.AnvilView;

final class Armor implements Listener {
    static final List<Armor.Tier> TIERS = List.of(
        new Armor.Tier(Material.LEATHER, "가죽", 7, 3, 0, 10050871, -1, 0.25, 80, 15),
        new Armor.Tier(Material.COPPER_INGOT, "구리", 10, 5, 0, 15239002, 12809293, 0.5, 176, 8),
        new Armor.Tier(Material.GOLD_INGOT, "금", 11, 7, 0, 16769851, 16766525, 0.75, 112, 25),
        new Armor.Tier(Material.CHAINMAIL_BOOTS, "사슬", 12, 8, 0, 8885151, -1, 0.875, 240, 12),
        new Armor.Tier(Material.TURTLE_SCUTE, "거북 인갑", 9, 0, 0, 4695610, -1, 0, 320, 0),
        new Armor.Tier(Material.IRON_INGOT, "철", 15, 10, 0, 15198183, 13949151, 1.0, 240, 9),
        new Armor.Tier(Material.DIAMOND, "다이아몬드", 18, 15, 2, 3010513, 4447449, 1.5, 528, 10),
        new Armor.Tier(Material.NETHERITE_INGOT, "네더라이트", 20, 18, 3, 4471613, 5327194, 2.0, 592, 15)
    );
    /**
     * The tier of an item is read from its armor modifier. Items made before 3.43.1 use OLD_ARMOR_KEY with
     * {@link Tier#oldArmor}. The amounts of the two generations overlap (old iron 10, new copper 10), so the
     * new amounts need a key of their own. Changing an amount again needs another key.
     */
    private static final String ARMOR_KEY = "mineral_defense";
    private static final String OLD_ARMOR_KEY = "mineral_armor";
    /** Turtle scute armor of the first build of 3.89.0. */
    private static final AttributeModifier FIRST_SHELL = modifier(ARMOR_KEY, 13);
    private static final Map<String, Armor.Tier> BY_ID = new HashMap<>();
    private final Map<AttributeModifier, Armor.Tier> byArmor = new HashMap<>();
    private final TrailFang app;
    private final AttributeModifier retiredArmor;
    private final AttributeModifier retiredToughness;
    private final List<NamespacedKey> recipes = new ArrayList<>();
    private ItemStack upgrade;
    private static final Set<String> BOOKS;
    private boolean reflecting;

    Armor(TrailFang app) {
        this.app = app;

        for (Armor.Tier t : TIERS) {
            this.byArmor.put(modifier(ARMOR_KEY, t.armor), t);
            if (t.oldArmor > 0) {
                this.byArmor.put(modifier(OLD_ARMOR_KEY, t.oldArmor), t);
            }
        }

        this.byArmor.put(FIRST_SHELL, tier("turtle"));
        this.retiredArmor = modifier(OLD_ARMOR_KEY, 12.0);
        this.retiredToughness = modifier("mineral_toughness", 1.0);
    }

    private boolean retired(ItemStack stack) {
        if (stack != null && stack.getType() == Material.LEATHER_HORSE_ARMOR && stack.hasItemMeta()) {
            ItemMeta meta = stack.getItemMeta();
            Collection<AttributeModifier> armor = meta.getAttributeModifiers(Attribute.ARMOR);
            Collection<AttributeModifier> toughness = meta.getAttributeModifiers(Attribute.ARMOR_TOUGHNESS);
            return armor != null && toughness != null && armor.contains(this.retiredArmor) && toughness.contains(this.retiredToughness);
        }

        return false;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void equip(PlayerInteractEntityEvent e) {
        if (e.getRightClicked() instanceof Wolf w) {
            Player p = e.getPlayer();
            ItemStack hand = p.getInventory().getItem(e.getHand());
            if (this.retired(hand)) {
                e.setCancelled(true);
            } else if (this.disabled(hand)) {
                e.setCancelled(true);
                Cue.refuse(w);
            } else if (w.isTamed()
                && w.isValid()
                && !w.isDead()
                && !p.isSneaking()
                && hand != null
                && !hand.isEmpty()
                && p.getGameMode() != GameMode.SPECTATOR
                && p.getUniqueId().equals(w.getOwnerUniqueId())) {
                EntityEquipment equipment = w.getEquipment();
                if (equipment != null) {
                    ItemStack body = equipment.getItem(EquipmentSlot.BODY);
                    Armor.Tier t = this.disabled(body) ? null : tier(this.body(body));
                    if (t != null && hand.getType() == repairMaterial(t)) {
                        if (legacy(body, t)) {
                            body = normalize(body, t);
                        }

                        int current = loss(body);
                        if (current > 0) {
                            e.setCancelled(true);
                            ItemStack updated = normalize(body, t);
                            updated.setData(DataComponentTypes.DAMAGE, fieldRepaired(current, t.durability()));
                            equipment.setItem(EquipmentSlot.BODY, updated, true);
                            if (p.getGameMode() != GameMode.CREATIVE) {
                                p.getInventory().setItem(e.getHand(), hand.getAmount() <= 1 ? ItemStack.empty() : hand.asQuantity(hand.getAmount() - 1));
                            }

                            w.getWorld().playSound(w.getLocation(), Sound.ITEM_WOLF_ARMOR_REPAIR, SoundCategory.NEUTRAL, 1.0F, 1.0F);
                            if (e.getHand() == EquipmentSlot.HAND) {
                                p.swingMainHand();
                            } else {
                                p.swingOffHand();
                            }
                        }
                    }
                }
            }
        }
    }

    record PackRepairResult(int wolves, int itemsUsed, boolean hadMatchingArmor) {}

    static boolean isAnyRepairMaterial(Material mat) {
        if (mat == null) return false;
        if (mat == Material.ARMADILLO_SCUTE) return true;
        for (Armor.Tier t : TIERS) {
            if (repairMaterial(t) == mat) return true;
        }
        return false;
    }

    String describeArmor(Wolf wolf) {
        if (wolf == null) return LocaleText.msg("갑옷 없음", "No Armor");
        EntityEquipment eq = wolf.getEquipment();
        if (eq == null) return LocaleText.msg("갑옷 없음", "No Armor");
        ItemStack item = eq.getItem(EquipmentSlot.BODY);
        String key = this.body(item);
        if (key == null || "bare".equals(key)) {
            return LocaleText.msg("갑옷 없음", "No Armor");
        }
        Armor.Tier t = WolfForge.tier(key);
        if (t == null) {
            return LocaleText.msg("갑옷 없음", "No Armor");
        }
        int max = Math.max(1, t.durability());
        int dmg = Math.clamp((long) loss(item), 0, max);
        int pct = (int) Math.round(100.0 * (max - dmg) / max);
        return LocaleText.armorTierLabel(key, t.name()) + " " + pct + "%"
            + (this.disabled(item) ? LocaleText.msg(" (사용 안 함)", " (disabled)") : "");
    }

    /** Whether this material would repair the armor that the wolf wears now. */
    boolean canRepair(Wolf wolf, Material material) {
        EntityEquipment eq = wolf.getEquipment();
        if (eq == null) return false;
        ItemStack worn = eq.getItem(EquipmentSlot.BODY);
        Armor.Tier tier = WolfForge.tier(this.body(worn));
        return tier != null && !this.disabled(worn) && repairMaterial(tier) == material && loss(worn) > 0;
    }

    /** Repairs the armor of the clicked wolf's team, the most damaged piece first. */
    PackRepairResult repairPack(Player owner, Wolf clicked, ItemStack held, EquipmentSlot handSlot) {
        if (owner == null || clicked == null || held == null || held.isEmpty() || clicked.getWorld() != owner.getWorld()) {
            return new PackRepairResult(0, 0, false);
        }
        Material mat = held.getType();
        if (!isAnyRepairMaterial(mat)) {
            return new PackRepairResult(0, 0, false);
        }
        boolean creative = owner.getGameMode() == GameMode.CREATIVE;
        int available = creative ? Integer.MAX_VALUE : held.getAmount();
        record Candidate(Companion comp, Armor.Tier tier) {}
        List<Candidate> matching = new ArrayList<>();
        for (Companion c : List.copyOf(this.app.pets.values())) {
            Wolf w = c.wolf;
            if (!c.ownedBy(owner) || !w.isValid() || w.isDead() || !Team.hears(clicked, w)) continue;
            EntityEquipment eq = w.getEquipment();
            if (eq == null) continue;
            ItemStack body = eq.getItem(EquipmentSlot.BODY);
            Armor.Tier t = WolfForge.tier(this.body(body));
            if (t != null && !this.disabled(body) && repairMaterial(t) == mat) {
                matching.add(new Candidate(c, t));
            }
        }
        if (matching.isEmpty()) {
            return new PackRepairResult(0, 0, false);
        }

        Set<UUID> repairedWolves = new java.util.HashSet<>();
        int used = 0;
        while (available > 0) {
            Candidate worst = null;
            double worstRatio = 0.0;
            int worstLoss = 0;
            ItemStack worstItem = null;
            for (Candidate cand : matching) {
                EntityEquipment eq = cand.comp.wolf.getEquipment();
                if (eq == null) continue;
                ItemStack body = eq.getItem(EquipmentSlot.BODY);
                if (cand.tier != WolfForge.VANILLA && legacy(body, cand.tier)) {
                    body = normalize(body, cand.tier);
                }

                int cur = loss(body);
                if (cur <= 0) continue;
                double ratio = (double) cur / Math.max(1, cand.tier.durability());
                if (ratio > worstRatio) {
                    worstRatio = ratio;
                    worst = cand;
                    worstLoss = cur;
                    worstItem = body;
                }
            }
            if (worst == null) break;

            int nextDamage = worst.tier == WolfForge.VANILLA
                ? Math.max(0, worstLoss - 8)
                : fieldRepaired(worstLoss, worst.tier.durability());
            ItemStack updated = worst.tier == WolfForge.VANILLA
                ? worstItem.clone()
                : normalize(worstItem, worst.tier);
            updated.setData(DataComponentTypes.DAMAGE, nextDamage);
            worst.comp.wolf.getEquipment().setItem(EquipmentSlot.BODY, updated, true);
            repairedWolves.add(worst.comp.wolf.getUniqueId());
            used++;
            if (!creative) {
                available--;
            }
            Location at = worst.comp.wolf.getLocation().add(0.0, worst.comp.wolf.getHeight() * 0.65, 0.0);
            worst.comp.wolf.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, at, 3, 0.25, 0.2, 0.25, 0.0);
        }

        if (used > 0) {
            if (!creative) {
                int left = held.getAmount() - used;
                owner.getInventory().setItem(handSlot, left <= 0 ? null : held.asQuantity(left));
            }
            clicked.getWorld().playSound(clicked.getLocation(), Sound.ITEM_WOLF_ARMOR_REPAIR, SoundCategory.NEUTRAL, 1.0F, 1.05F);
            if (handSlot == EquipmentSlot.HAND) {
                owner.swingMainHand();
            } else {
                owner.swingOffHand();
            }
        }
        return new PackRepairResult(repairedWolves.size(), used, true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void dispense(BlockDispenseArmorEvent e) {
        if (e.getTargetEntity() instanceof Wolf && (this.retired(e.getItem()) || this.disabled(e.getItem()))) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void changed(EntityEquipmentChangedEvent e) {
        if (e.getEntity() instanceof Wolf w && e.getEquipmentChanges().containsKey(EquipmentSlot.BODY)) {
            Companion c = this.app.pet(w);
            if (c != null) {
                c.checkArmor = true;
                this.app.visuals.change(c);
            }
        }
    }

    static String mineral(Armor.Tier tier) {
        String material = tier.ore.name();
        int end = material.indexOf(95);
        return (end < 0 ? material : material.substring(0, end)).toLowerCase(Locale.ROOT);
    }

    String body(ItemStack item) {
        if (item != null && !item.isEmpty()) {
            Equippable gear = item.getData(DataComponentTypes.EQUIPPABLE);
            if (gear == null || !NamespacedKey.minecraft("armadillo_scute").equals(gear.assetId())) {
                return null;
            } else if (item.getType() == Material.WOLF_ARMOR) {
                return "vanilla";
            } else if (item.getType() != Material.LEATHER_HORSE_ARMOR) {
                return null;
            }

            Collection<AttributeModifier> stats = item.getItemMeta().getAttributeModifiers(Attribute.ARMOR);
            if (stats != null) {
                for (AttributeModifier stat : stats) {
                    Armor.Tier tier = this.byArmor.get(stat);
                    if (tier != null) {
                        return mineral(tier);
                    }
                }
            }

            return null;
        }

        return "bare";
    }

    private static void icon(ItemStack item, Armor.Tier tier) {
        item.setData(DataComponentTypes.CUSTOM_MODEL_DATA, CustomModelData.customModelData().addString("trailfang:" + mineral(tier)));
    }

    void checkEquipped(Companion c, Player owner) {
        EntityEquipment equipment = c.wolf.getEquipment();
        if (equipment != null) {
            ItemStack body = equipment.getItem(EquipmentSlot.BODY);
            if (this.retired(body)) {
                if (owner != null) {
                    int slot = owner.getInventory().firstEmpty();
                    if (slot >= 0) {
                        ItemStack copy = body.clone();
                        equipment.setItem(EquipmentSlot.BODY, ItemStack.empty(), true);

                        try {
                            owner.getInventory().setItem(slot, copy);
                            c.checkArmor = false;
                        } catch (RuntimeException ex) {
                            equipment.setItem(EquipmentSlot.BODY, copy, true);
                            throw ex;
                        }
                    }
                }
            } else {
                c.checkArmor = false;
                if (body != null && body.getType() == Material.LEATHER_HORSE_ARMOR) {
                    DyedItemColor dye = body.getData(DataComponentTypes.DYED_COLOR);
                    Armor.Tier tier = tier(this.body(body));
                    if (tier != null) {
                        boolean oldColor = dye != null && tier.previous == dye.color().asRGB();
                        boolean oldIcon = !body.hasData(DataComponentTypes.CUSTOM_MODEL_DATA);
                        if (!oldColor && !oldIcon && !legacy(body, tier)) {
                            return;
                        }

                        ItemStack updated = normalize(body, tier);
                        if (oldIcon) {
                            icon(updated, tier);
                        }

                        if (oldColor) {
                            updated.setData(DataComponentTypes.DYED_COLOR, DyedItemColor.dyedItemColor(Color.fromRGB(tier.color)));
                        }

                        equipment.setItem(EquipmentSlot.BODY, updated, true);
                    }
                }
            }
        }
    }

    private static Enchantment bite() {
        return RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT).get(NamespacedKey.fromString("trailfang:bite"));
    }

    static int bites(ItemStack gear) {
        Enchantment e = bite();
        return e == null ? 0 : Math.clamp((long)gear.getEnchantmentLevel(e), 0, 3);
    }

    ItemStack createItem(Armor.Tier t) {
        ItemStack wolf = ItemStack.of(Material.WOLF_ARMOR);
        Equippable equipment = Objects.requireNonNull(wolf.getData(DataComponentTypes.EQUIPPABLE));
        ItemStack out = ItemStack.of(Material.LEATHER_HORSE_ARMOR);
        out.editMeta(meta -> {
            meta.itemName(Component.text(LocaleText.armorItemName(mineral(t), t.name)));
            meta.addAttributeModifier(Attribute.ARMOR, modifier(ARMOR_KEY, t.armor));
            if (t.tough > 0) {
                meta.addAttributeModifier(Attribute.ARMOR_TOUGHNESS, modifier("mineral_toughness", t.tough));
            }
            if (t.aquatic()) {
                meta.lore(shellLore());
            }
        });
        out.setData(DataComponentTypes.EQUIPPABLE, equipment.toBuilder().damageOnHurt(false).canBeSheared(true));
        out.setData(DataComponentTypes.ITEM_MODEL, NamespacedKey.minecraft("wolf_armor"));
        out.setData(DataComponentTypes.DYED_COLOR, DyedItemColor.dyedItemColor(Color.fromRGB(t.color)));
        icon(out, t);
        return normalize(out, t);
    }

    /** Nothing else on the item tells how it works. */
    private static List<Component> shellLore() {
        long percent = Math.round(100 * SHELL_SHARE);
        return List.of(line("받는 피해의 " + percent + "%를 갑옷이 대신 받습니다", "Takes " + percent + "% of the damage itself"),
            line("잠수하면 10초 동안 숨이 차지 않습니다", "Water Breathing for the first 10 seconds of a dive"));
    }

    private static Component line(String ko, String en) {
        return Component.text(LocaleText.msg(ko, en), NamedTextColor.BLUE).decoration(TextDecoration.ITALIC, false);
    }

    ItemStack createByKey(String canonical) {
        if (canonical == null) {
            return null;
        } else if ("none".equals(canonical)) {
            return ItemStack.empty();
        } else if ("vanilla".equals(canonical)) {
            return ItemStack.of(Material.WOLF_ARMOR);
        }

        Armor.Tier t = tier(canonical);
        return t == null ? null : this.createItem(t);
    }

    void register() {
        if (!WolfGear.mineralArmorEnabled) {
            return;
        }
        for (Armor.Tier t : TIERS) {
            NamespacedKey key = new NamespacedKey(this.app, "armor_" + t.ore.name().toLowerCase(Locale.ROOT));
            ItemStack out = this.createItem(t);
            Recipe recipe;
            if (t.ore() == Material.NETHERITE_INGOT) {
                this.upgrade = out.clone();
                recipe = new SmithingTransformRecipe(
                    key,
                    out,
                    new MaterialChoice(Material.NETHERITE_UPGRADE_SMITHING_TEMPLATE),
                    new MaterialChoice(Material.LEATHER_HORSE_ARMOR),
                    new MaterialChoice(Material.NETHERITE_INGOT),
                    false
                );
            } else if (t.aquatic()) {
                // The shape of the armadillo scute armor. A turtle shell has no boots to go with it.
                recipe = new ShapedRecipe(key, out).shape("M  ", "MMM", "M M").setIngredient('M', t.ore());
            } else {
                String prefix = t.ore() == Material.GOLD_INGOT ? "GOLDEN" : mineral(t).toUpperCase(Locale.ROOT);
                Material ing = repairMaterial(t);
                recipe = new ShapedRecipe(key, out)
                    .shape(" H ", "MBM", " B ")
                    .setIngredient('H', Material.valueOf(prefix + "_HELMET"))
                    .setIngredient('B', Material.valueOf(prefix + "_BOOTS"))
                    .setIngredient('M', ing);
            }

            if (Bukkit.addRecipe(recipe)) {
                this.recipes.add(key);
            } else {
                this.app.getLogger().warning("Recipe already registered " + key);
            }
        }
    }

    private static AttributeModifier modifier(String key, double amount) {
        return new AttributeModifier(new NamespacedKey("trailfang", key), amount, Operation.ADD_NUMBER, EquipmentSlotGroup.BODY);
    }

    void close() {
        for (NamespacedKey key : this.recipes) {
            Bukkit.removeRecipe(key);
        }
        this.recipes.clear();
    }

    static ItemStack gear(Companion c) {
        ItemStack item = c.wolf.getEquipment().getItem(EquipmentSlot.BODY);
        return item != null && WolfForge.valid(c.app.armor, item) ? item : null;
    }

    boolean isMineral(ItemStack item) {
        if (item != null && item.getType() == Material.LEATHER_HORSE_ARMOR) {
            String id = this.body(item);
            return tier(id) != null;
        }

        return false;
    }

    /**
     * Mineral armor while equipment.mineral-armor-enabled is false. The item is left as it is, on a wolf or in
     * a chest, so it works again when the setting comes back. Until then it cannot be put on, and a wolf that
     * already wears it gets nothing from it.
     */
    boolean disabled(ItemStack item) {
        return !WolfGear.mineralArmorEnabled && this.isMineral(item);
    }

    static Armor.Tier tier(String id) {
        return BY_ID.get(id);
    }

    static double attack(String id) {
        Armor.Tier t = tier(id);
        return t == null ? 0.0 : t.bonus();
    }

    static int fromSharpness(int n) {
        return (Math.clamp((long)n, 0, 5) + 1) / 2;
    }

    static int slowTicks(int bite) {
        return WolfGear.biteSlowTicks(bite);
    }

    static double bonus(double base, int bite) {
        return base + WolfGear.biteBonus(Math.clamp((long)bite, 0, 3));
    }

    static double boost(Companion c) {
        ItemStack item = c.wolf.getEquipment().getItem(EquipmentSlot.BODY);
        if (item != null && item.getType() == Material.LEATHER_HORSE_ARMOR) {
            Armor.Tier t = c.app.armor.disabled(item) ? null : tier(c.app.armor.body(item));
            return t == null ? 0.0 : bonus(t.bonus(), bites(item));
        }

        return WolfForge.vanillaBonus(item);
    }

    static int wear(double finalDamage) {
        return finalDamage > 0.0 ? Math.max(1, (int)Math.floor(finalDamage / 4.0)) : 0;
    }

    static int mend(int damage, boolean mending) {
        return mending ? Math.max(0, damage - 3) : damage;
    }

    static Wolf killer(DamageSource source, LivingEntity victim) {
        if (victim instanceof Enemy && !CombatRules.protectedMob(victim)) {
            return source.getDirectEntity() instanceof Wolf w && source.getCausingEntity() == w && w.isTamed() && !w.isDead() && !w.isAlliedTo(victim)
                ? w
                : null;
        }

        return null;
    }

    static int repaired(int damage, int max) {
        return Math.max(0, damage - max / 4);
    }

    static int fieldRepaired(int damage, int max) {
        return Math.max(0, damage - Math.max(1, max / 5));
    }

    static int crackStage(int damage, int max) {
        if (max <= 0) {
            return 0;
        }

        double rem = (double)Math.max(0, max - damage) / max;
        if (rem <= 0.25) {
            return 3;
        } else if (rem <= 0.5) {
            return 2;
        }

        return rem <= 0.75 ? 1 : 0;
    }

    static int afterHit(int damage, int max, double amount) {
        return damage + Math.min(max, wear(amount)) >= max ? -1 : damage + wear(amount);
    }

    static int transferred(int loss, int before, int after) {
        return Math.clamp((long)((int)Math.ceil((double)loss * after / before)), 0, after - 1);
    }

    private static int loss(ItemStack item) {
        return Objects.requireNonNullElse(item.getData(DataComponentTypes.DAMAGE), 0);
    }

    private static boolean legacy(ItemStack item, Armor.Tier t) {
        return item.containsEnchantment(Enchantment.SHARPNESS)
            || item.hasData(DataComponentTypes.UNBREAKABLE)
            || !item.hasData(DataComponentTypes.DAMAGE)
            || !Objects.equals(item.getData(DataComponentTypes.MAX_DAMAGE), t.durability())
            || !currentArmor(item, t)
            || !colorHidden(item)
            || t.ore() == Material.NETHERITE_INGOT && !item.hasData(DataComponentTypes.DAMAGE_RESISTANT);
    }

    private static boolean colorHidden(ItemStack item) {
        TooltipDisplay shown = item.getData(DataComponentTypes.TOOLTIP_DISPLAY);
        return shown != null && shown.hiddenComponents().contains(DataComponentTypes.DYED_COLOR);
    }

    /** The dye only gives the armor its look on the wolf. Nobody dyed it, so the item does not mention a color. */
    private static void hideColor(ItemStack item) {
        if (colorHidden(item)) return;
        TooltipDisplay shown = item.getData(DataComponentTypes.TOOLTIP_DISPLAY);
        TooltipDisplay.Builder next = TooltipDisplay.tooltipDisplay();
        if (shown != null) {
            next.splitLines(shown.splitLines()).hideTooltip(shown.hideTooltip()).hiddenComponents(shown.hiddenComponents());
        }
        item.setData(DataComponentTypes.TOOLTIP_DISPLAY, next.addHiddenComponents(DataComponentTypes.DYED_COLOR));
    }

    /** Armor made before 3.75.1 still shows its color. */
    private void hideColors(Inventory in) {
        ItemStack[] items = in.getContents();
        for (int i = 0; i < items.length; i++) {
            ItemStack item = items[i];
            if (item != null && item.getType() == Material.LEATHER_HORSE_ARMOR && tier(this.body(item)) != null && !colorHidden(item)) {
                hideColor(item);
                in.setItem(i, item);
            }
        }
    }

    @EventHandler
    public void joined(PlayerJoinEvent e) {
        this.hideColors(e.getPlayer().getInventory());
    }

    @EventHandler(ignoreCancelled = true)
    public void opened(InventoryOpenEvent e) {
        this.hideColors(e.getInventory());
        this.hideColors(e.getPlayer().getInventory());
    }

    private static boolean currentArmor(ItemStack item, Armor.Tier t) {
        Collection<AttributeModifier> stats = item.getItemMeta().getAttributeModifiers(Attribute.ARMOR);
        return stats != null && stats.contains(modifier(ARMOR_KEY, t.armor));
    }

    private static ItemStack normalize(ItemStack original, Armor.Tier t) {
        if (t == WolfForge.VANILLA) {
            return WolfForge.normalize(original.clone());
        }

        ItemStack item = original.clone();
        int damage = loss(original);
        int oldMax = Objects.requireNonNullElse(original.getData(DataComponentTypes.MAX_DAMAGE), 0);
        if (oldMax > 0 && oldMax != t.durability()) {
            damage = transferred(damage, oldMax, t.durability());
        }

        if (!currentArmor(item, t)) {
            item.editMeta(meta -> {
                meta.removeAttributeModifier(Attribute.ARMOR, modifier(OLD_ARMOR_KEY, t.oldArmor));
                if (t.aquatic()) {
                    meta.removeAttributeModifier(Attribute.ARMOR, FIRST_SHELL);
                }
                // Toughness goes back in last, so the tooltip lists armor first as on a new item.
                Collection<AttributeModifier> toughness = meta.getAttributeModifiers(Attribute.ARMOR_TOUGHNESS);
                meta.removeAttributeModifier(Attribute.ARMOR_TOUGHNESS);
                meta.addAttributeModifier(Attribute.ARMOR, modifier(ARMOR_KEY, t.armor));
                if (toughness != null) {
                    toughness.forEach(old -> meta.addAttributeModifier(Attribute.ARMOR_TOUGHNESS, old));
                }
            });
        }

        if (t.aquatic() && !shellLore().equals(item.lore())) {
            item.lore(shellLore());
        }

        if (item.containsEnchantment(Enchantment.SHARPNESS)) {
            int level = fromSharpness(item.getEnchantmentLevel(Enchantment.SHARPNESS));
            item.removeEnchantment(Enchantment.SHARPNESS);
            if (level > bites(item)) {
                item.addUnsafeEnchantment(bite(), level);
            }
        }

        for (Enchantment e : List.of(
            Enchantment.SMITE, Enchantment.BANE_OF_ARTHROPODS, Enchantment.FIRE_ASPECT, Enchantment.LOOTING, Enchantment.SWEEPING_EDGE
        )) {
            item.removeEnchantment(e);
        }

        item.unsetData(DataComponentTypes.UNBREAKABLE);
        if (t.ore() == Material.NETHERITE_INGOT) {
            DamageResistant fireproof = Material.NETHERITE_INGOT.getDefaultData(DataComponentTypes.DAMAGE_RESISTANT);
            if (fireproof != null) {
                item.setData(DataComponentTypes.DAMAGE_RESISTANT, fireproof);
            }
        }

        hideColor(item);
        item.setData(DataComponentTypes.MAX_STACK_SIZE, 1);
        item.setData(DataComponentTypes.MAX_DAMAGE, t.durability());
        item.setData(DataComponentTypes.DAMAGE, Math.clamp((long)damage, 0, t.durability() - 1));
        return WolfForge.normalize(item);
    }

    /** A shear, a swap and a cancelled durability event are not breaks. Confirm the empty slot next tick. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void shell(io.papermc.paper.event.entity.EntityDamageItemEvent e) {
        if (!(e.getEntity() instanceof Wolf w) || !w.isTamed() || e.getDamage() <= 0
                || e.getItem().getType() != Material.WOLF_ARMOR
                || loss(e.getItem()) + e.getDamage() < Vitals.durability(e.getItem())
                || w.getEquipment().getItem(EquipmentSlot.BODY).getType() != Material.WOLF_ARMOR) return;
        Location at = w.getLocation();
        UUID owner = w.getOwnerUniqueId();
        AiTimer.later(this.app, () -> {
            if (!w.isValid() || w.isDead() || w.getWorld() != at.getWorld() || !Objects.equals(owner, w.getOwnerUniqueId())
                    || !w.getEquipment().getItem(EquipmentSlot.BODY).isEmpty()) return;
            Companion c = this.app.pet(w);
            if (c != null) OwnerCall.vanillaBreak(c, at);
        });
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void worn(EntityDamageEvent e) {
        if (e.getEntity() instanceof Wolf w && w.isTamed() && !(e.getFinalDamage() <= 0.0)) {
            switch (e.getCause()) {
                case VOID:
                case SUICIDE:
                case KILL:
                case STARVATION:
                    return;
                default:
                    EntityEquipment equipment = w.getEquipment();
                    ItemStack current = equipment.getItem(EquipmentSlot.BODY);
                    Armor.Tier t = this.disabled(current) ? null : tier(this.body(current));
                    if (t != null) {
                        if (legacy(current, t)) {
                            current = normalize(current, t);
                        }

                        int units = Math.min(t.durability(), t.aquatic() ? shellWear(e) : wear(e.getFinalDamage()));
                        if (units == 0) {
                            return;
                        }
                        int level = current.getEnchantmentLevel(Enchantment.UNBREAKING);
                        int spent = Unbreaking.spent(units, level);

                        if (spent != 0) {
                            int i = loss(current);
                            int prevStage = crackStage(i, t.durability());
                            int damage = i + spent;
                            if (damage >= t.durability()) {
                                damage = -1;
                            }

                            Location at = w.getLocation().add(0.0, w.getHeight() * 0.5, 0.0);
                            if (damage < 0) {
                                equipment.setItem(EquipmentSlot.BODY, ItemStack.empty(), true);
                                OwnerCall.local(this.app.pet(w), at, Sound.ITEM_WOLF_ARMOR_BREAK, 1.0F, 1.0F);
                                w.getWorld().spawnParticle(Particle.ITEM, at, 16, 0.3, 0.25, 0.3, 0.08, current);
                            } else {
                                ItemStack updated = normalize(current, t);
                                updated.setData(DataComponentTypes.DAMAGE, damage);
                                equipment.setItem(EquipmentSlot.BODY, updated, true);
                                int nextStage = crackStage(damage, t.durability());
                                if (nextStage > prevStage) {
                                    w.getWorld().playSound(at, Sound.ITEM_WOLF_ARMOR_CRACK, 1.0F, 1.0F);
                                    w.getWorld().spawnParticle(Particle.ITEM, at, 6 + 4 * nextStage, 0.25, 0.2, 0.25, 0.06, updated);
                                } else {
                                    // Under the wolf's own cry, which the game plays at full volume. Only vanilla armor keeps the pain away.
                                    w.getWorld().playSound(at, Sound.ITEM_WOLF_ARMOR_DAMAGE, 0.4F, 1.0F);
                                }
                            }
                        }
                    }
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void killed(EntityDeathEvent e) {
        Wolf w = killer(e.getDamageSource(), e.getEntity());
        if (w != null) {
            EntityEquipment equipment = w.getEquipment();
            ItemStack item = equipment.getItem(EquipmentSlot.BODY);
            Armor.Tier t = this.disabled(item) ? null : tier(this.body(item));
            if (t != null) {
                if (legacy(item, t)) {
                    item = normalize(item, t);
                }

                int damage = mend(loss(item), item.containsEnchantment(Enchantment.MENDING));
                if (damage != loss(item)) {
                    ItemStack next = normalize(item, t);
                    next.setData(DataComponentTypes.DAMAGE, damage);
                    equipment.setItem(EquipmentSlot.BODY, next, true);
                }
            }
        }
    }

    private boolean ours(SmithingInventory inv) {
        ItemStack tpl = inv.getInputTemplate();
        ItemStack mat = inv.getInputMineral();
        ItemStack base = inv.getInputEquipment();
        return tpl != null
            && tpl.getType() == Material.NETHERITE_UPGRADE_SMITHING_TEMPLATE
            && mat != null
            && mat.getType() == Material.NETHERITE_INGOT
            && base != null
            && base.getType() == Material.LEATHER_HORSE_ARMOR;
    }

    private boolean diamond(ItemStack item) {
        return item != null && item.getAmount() == 1 && "diamond".equals(this.body(item));
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void prepareUpgrade(PrepareSmithingEvent e) {
        SmithingInventory inv = e.getInventory();
        if (this.ours(inv)) {
            ItemStack old = inv.getInputEquipment();
            if (!this.diamond(old)) {
                e.setResult(null);
            } else if (e.getResult() != null) {
                old = normalize(old, tier("diamond"));
                ItemStack next = this.upgrade.clone();
                next.addUnsafeEnchantments(old.getEnchantments());
                next.setData(DataComponentTypes.DAMAGE, transferred(loss(old), tier("diamond").durability(), tier("netherite").durability()));
                Component name = old.getData(DataComponentTypes.CUSTOM_NAME);
                if (name != null) {
                    next.setData(DataComponentTypes.CUSTOM_NAME, name);
                }

                Integer repair = old.getData(DataComponentTypes.REPAIR_COST);
                if (repair != null) {
                    next.setData(DataComponentTypes.REPAIR_COST, repair);
                }

                e.setResult(next);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void upgraded(SmithItemEvent e) {
        if (this.ours(e.getInventory()) && !this.diamond(e.getInventory().getInputEquipment())) {
            e.setCancelled(true);
        }
    }

    static int joinedLoss(int left, int right, int max) {
        return Math.max(0, left + right - max - max * 12 / 100);
    }

    static int nextWorkCost(int left, int right) {
        return Math.min(39, 1 + 2 * Math.max(Math.max(0, left), Math.max(0, right)));
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void blockCraftRepair(PrepareItemCraftEvent e) {
        if (e.getInventory().getResult() != null) {
            for (ItemStack item : e.getInventory().getMatrix()) {
                if (this.isMineral(item)) {
                    e.getInventory().setResult(null);
                    return;
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void blockGrindstoneCombine(PrepareGrindstoneEvent e) {
        GrindstoneInventory inv = e.getInventory();
        ItemStack top = inv.getUpperItem();
        ItemStack bottom = inv.getLowerItem();
        if (top != null && !top.isEmpty() && bottom != null && !bottom.isEmpty() && (this.isMineral(top) || this.isMineral(bottom))) {
            e.setResult(null);
        }
    }

    private static int rename(AnvilView view, ItemStack result) {
        String name = view.getRenameText();
        if (name != null && name.length() <= 50) {
            Component before = result.getData(DataComponentTypes.CUSTOM_NAME);
            if (name.isBlank()) {
                if (before == null) {
                    return 0;
                }

                result.unsetData(DataComponentTypes.CUSTOM_NAME);
            } else {
                Component prior = before == null ? result.getData(DataComponentTypes.ITEM_NAME) : before;
                if (prior != null && name.equals(PlainTextComponentSerializer.plainText().serialize(prior))) {
                    return 0;
                }

                result.setData(DataComponentTypes.CUSTOM_NAME, Component.text(name));
            }

            return 1;
        }

        return 0;
    }

    static boolean allowedBook(String key) {
        return WolfForge.books(BOOKS.contains(key), key);
    }

    static Material repairMaterial(Armor.Tier t) {
        return t.ore() == Material.CHAINMAIL_BOOTS ? Material.IRON_NUGGET : t.ore();
    }

    static int merge(int old, int fromBook, int limit) {
        return Math.min(limit, old == fromBook ? old + 1 : Math.max(old, fromBook));
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void book(PrepareAnvilEvent e) {
        ItemStack left = e.getInventory().getItem(0);
        ItemStack right = e.getInventory().getItem(1);
        if (WolfForge.anvil(this, left, right) && left.getAmount() == 1) {
            Armor.Tier t = WolfForge.tier(this.body(left));
            ItemStack result = normalize(left, t);
            if (right != null && !right.isEmpty()) {
                if (this.disabled(left)) {
                    e.setResult(null);
                    return;
                }

                if (right.getType() != repairMaterial(t)) {
                    int cost = 0;
                    Map<Enchantment, Integer> incoming;
                    if (right.getAmount() == 1 && WolfForge.valid(this, right) && WolfForge.tier(this.body(right)) == t) {
                        ItemStack other = normalize(right, t);
                        int loss = joinedLoss(loss(result), loss(other), t.durability());
                        if (loss < loss(result)) {
                            result.setData(DataComponentTypes.DAMAGE, loss);
                            cost = 2;
                        }

                        incoming = WolfGear.armorEnchantingEnabled ? other.getEnchantments() : Map.of();
                    } else {
                        if (!WolfGear.armorEnchantingEnabled
                            || right.getType() != Material.ENCHANTED_BOOK
                            || right.getAmount() != 1
                            || !(right.getItemMeta() instanceof EnchantmentStorageMeta book)) {
                            e.setResult(null);
                            return;
                        }

                        incoming = book.getStoredEnchants();
                    }

                    for (Entry<Enchantment, Integer> entry : incoming.entrySet()) {
                        Enchantment ench = entry.getKey();
                        if ((
                                WolfForge.fromArmor(ench, right, result)
                                    || ench.getKey().getNamespace().equals("minecraft") && allowedBook(ench.getKey().getKey())
                            )
                            && !result.getEnchantments()
                                .keySet()
                                .stream()
                                .anyMatch(other -> !other.equals(ench) && (ench.conflictsWith(other) || other.conflictsWith(ench)))) {
                            int prev = result.getEnchantmentLevel(ench);
                            int level = merge(prev, entry.getValue(), ench.getMaxLevel());
                            if (level > prev) {
                                result.addUnsafeEnchantment(ench, level);
                                cost += level;
                            }
                        }
                    }

                    if (cost == 0) {
                        e.setResult(null);
                    } else {
                        AnvilView view = e.getView();
                        cost += rename(view, result);
                        int leftPrior = Objects.requireNonNullElse(left.getData(DataComponentTypes.REPAIR_COST), 0);
                        int rightPrior = Objects.requireNonNullElse(right.getData(DataComponentTypes.REPAIR_COST), 0);
                        cost += leftPrior + rightPrior;
                        if (cost >= view.getMaximumRepairCost() && view.getPlayer().getGameMode() != GameMode.CREATIVE) {
                            e.setResult(null);
                        } else {
                            result.setData(DataComponentTypes.REPAIR_COST, nextWorkCost(leftPrior, rightPrior));
                            e.setResult(result);
                            view.setRepairItemCountCost(1);
                            view.setRepairCost(cost);
                        }
                    }
                } else if (loss(result) == 0) {
                    e.setResult(null);
                } else {
                    result.setData(DataComponentTypes.DAMAGE, repaired(loss(result), t.durability()));
                    AnvilView view = e.getView();
                    view.setRepairItemCountCost(1);
                    view.setRepairCost(1 + rename(view, result));
                    e.setResult(result);
                }
            }
        }
    }

    private int extra(ItemStack item, Enchantment ench) {
        return ench.getActiveSlotGroups().stream().anyMatch(group -> group.test(EquipmentSlot.BODY)) ? 0 : item.getEnchantmentLevel(ench);
    }

    static double afterArmor(double damage, double armor, double toughness) {
        double points = Math.min(20.0, Math.max(armor * 0.2, armor - damage / (2.0 + toughness * 0.25)));
        return damage * (1.0 - points / 25.0);
    }

    static double reducedDamage(double raw, double armor, double toughness, double factor, boolean bypassesArmor) {
        if (!(raw <= 0.0) && factor < 1.0) {
            if (!bypassesArmor && !(armor <= 0.0)) {
                double target = afterArmor(raw, armor, toughness) * factor;
                double lo = 0.0;
                double hi = raw;

                for (int i = 0; i < 20; i++) {
                    double mid = 0.5 * (lo + hi);
                    if (afterArmor(mid, armor, toughness) < target) {
                        lo = mid;
                    } else {
                        hi = mid;
                    }
                }

                return 0.5 * (lo + hi);
            }

            return raw * factor;
        }

        return raw;
    }

    /** Turtle scute armor stands between the two kinds. Armadillo scute armor takes a whole blow in place of the wolf
     * and mineral armor only softens it. This softens it a little and takes most of what is left:
     * a wolf of 40 health falls to the 15th blow of 9, as it does in an armadillo coat. */
    static final double SHELL_SHARE = 0.63;

    /** How much of a blow this armor takes itself until it breaks. */
    double share(ItemStack item) {
        if (item == null || item.isEmpty()) return 0;
        if (item.getType() == Material.WOLF_ARMOR) return 1;
        Armor.Tier t = this.disabled(item) ? null : tier(this.body(item));
        return t != null && t.aquatic() ? SHELL_SHARE : 0;
    }

    /** What even armadillo scute armor lets through: magic, drowning, thorns and the like. */
    private static boolean shelled(EntityDamageEvent e) {
        return !DamageTypeTags.BYPASSES_WOLF_ARMOR.isTagged(e.getDamageSource().getDamageType());
    }

    /** As with armadillo scute armor, one point of durability for each point of damage the shell took. */
    private static int shellWear(EntityDamageEvent e) {
        return shelled(e) ? (int) Math.ceil(e.getFinalDamage() * SHELL_SHARE / (1 - SHELL_SHARE)) : 0;
    }

    // Ordinary damage is already reduced by the game. A mineral coat
    // supplies the same armor curve once for the extra damage types that
    // an armadillo coat protects against, using the world's live tags.
    static double mineralBase(double raw, double armor, double toughness, boolean bypass, boolean covered) {
        return bypass && covered && raw > 0.0 && armor > 0.0 ? afterArmor(raw, armor, toughness) : raw;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void protection(EntityDamageEvent e) {
        if (e.getEntity() instanceof Wolf w && !(e.getDamage() <= 0.0)) {
            Companion c = this.app.pet(w);
            if (c != null) {
                if (this.disabled(w.getEquipment().getItem(EquipmentSlot.BODY)) && e.isApplicable(DamageModifier.MAGIC)) {
                    e.setDamage(DamageModifier.MAGIC, 0.0); // The game itself counts protection on body armor.
                }

                ItemStack item = gear(c);
                if (item != null) {
                    int ep = this.extra(item, Enchantment.PROTECTION);
                    switch (e.getCause()) {
                        case VOID:
                        case SUICIDE:
                        case KILL:
                        case STARVATION:
                            return;
                        case FALL:
                            ep += 3 * this.extra(item, Enchantment.FEATHER_FALLING);
                            break;
                        case FIRE_TICK:
                        case FIRE:
                        case LAVA:
                        case HOT_FLOOR:
                            ep += 2 * this.extra(item, Enchantment.FIRE_PROTECTION);
                        case DROWNING:
                        case FREEZE:
                        case MAGIC:
                        case POISON:
                        case WITHER:
                        case SONIC_BOOM:
                        case DRAGON_BREATH:
                        case CRAMMING:
                        case FLY_INTO_WALL:
                        default:
                            break;
                        case ENTITY_EXPLOSION:
                        case BLOCK_EXPLOSION:
                            ep += 2 * this.extra(item, Enchantment.BLAST_PROTECTION);
                            break;
                        case PROJECTILE:
                            ep += 2 * this.extra(item, Enchantment.PROJECTILE_PROTECTION);
                    }

                    double factor = 1.0 - 0.04 * Math.min(20, ep);
                    Tier t = tier(this.body(item));
                    boolean covered = shelled(e);
                    boolean bypass = DamageTypeTags.BYPASSES_ARMOR.isTagged(e.getDamageSource().getDamageType());
                    if (t != null && t.aquatic() && covered) factor *= 1.0 - SHELL_SHARE;

                    boolean mineral = t != null && !t.aquatic();
                    if (factor < 1.0 || mineral && bypass && covered) {
                        AttributeInstance armorAttr = w.getAttribute(Attribute.ARMOR);
                        AttributeInstance toughAttr = w.getAttribute(Attribute.ARMOR_TOUGHNESS);
                        double armor = armorAttr == null ? 0.0 : armorAttr.getValue();
                        double tough = toughAttr == null ? 0.0 : toughAttr.getValue();
                        double raw = mineral ? mineralBase(e.getDamage(), armor, tough, bypass, covered) : e.getDamage();
                        e.setDamage(reducedDamage(raw, armor, tough, factor, bypass));
                    }
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void noXpRepair(PlayerItemMendEvent e) {
        if (this.isMineral(e.getItem())) {
            e.setCancelled(true);
        }
    }

    /** The game itself also counts thorns on body armor. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void disabledThorns(EntityDamageByEntityEvent e) {
        if (e.getCause() == DamageCause.THORNS && e.getDamager() instanceof Wolf w && this.disabled(w.getEquipment().getItem(EquipmentSlot.BODY))) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void thorns(EntityDamageByEntityEvent e) {
        if (!this.reflecting
            && e.getEntity() instanceof Wolf w
            && !(e.getFinalDamage() <= 0.0)
            && e.getDamageSource().getCausingEntity() instanceof LivingEntity attacker
            && attacker != w
            && !attacker.getUniqueId().equals(w.getOwnerUniqueId())
            && !attacker.isAlliedTo(w)
            && !CombatRules.protectedMob(attacker)
            && !(attacker instanceof Player)) {
            Companion c = this.app.pet(w);
            ItemStack item = c == null ? null : gear(c);
            ThreadLocalRandom random = ThreadLocalRandom.current();
            if (item != null && !(random.nextDouble() >= 0.15 * this.extra(item, Enchantment.THORNS))) {
                this.reflecting = true;

                try {
                    attacker.damage(random.nextInt(1, 5), DamageSource.builder(DamageType.THORNS).withDirectEntity(w).withCausingEntity(w).build());
                } finally {
                    this.reflecting = false;
                }
            }
        }
    }

    static {
        for (Armor.Tier t : TIERS) {
            BY_ID.put(mineral(t), t);
        }

        // No mending (2026-12-31, Wolfgang). Armor which already has it keeps it, see mend(), but does not pass it on.
        BOOKS = Set.of(
            "protection", "blast_protection", "fire_protection", "projectile_protection", "feather_falling", "thorns", "knockback", "unbreaking"
        );
    }

    /** The affinity is what the game calls enchantability, with the values of player armor. See {@link WolfForge#roll}.
     * The enchanting table does not take armor whose affinity is 0. */
    record Tier(Material ore, String name, int armor, int oldArmor, int tough, int color, int previous, double bonus, int durability, int affinity) {
        /** Turtle scute armor: takes most of a blow itself and gives the breath of a turtle helmet. */
        boolean aquatic() {
            return this.ore == Material.TURTLE_SCUTE;
        }
    }
}
