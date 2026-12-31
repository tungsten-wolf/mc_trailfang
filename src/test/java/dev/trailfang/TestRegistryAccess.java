package dev.trailfang;

import io.papermc.paper.datacomponent.DataComponentType;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.Set;
import net.kyori.adventure.key.Key;
import org.bukkit.Color;
import org.bukkit.Keyed;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.BlockType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.potion.PotionEffectTypeCategory;

/** Minimal offline RegistryAccess stub used strictly inside the test JVM. */
@SuppressWarnings({"removal", "deprecation", "unchecked"})
public final class TestRegistryAccess implements RegistryAccess {
    private static <T> T stub(Class<T> api, java.util.function.BiFunction<String, Object[], Object> fn) {
        return api.cast(Proxy.newProxyInstance(api.getClassLoader(), new Class<?>[]{api}, (o, m, a) -> switch (m.getName()) {
            case "equals" -> o == a[0];
            case "hashCode" -> System.identityHashCode(o);
            case "toString" -> api.getSimpleName();
            default -> fn.apply(m.getName(), a);
        }));
    }

    /** Looking a sound up twice gives the same object, as on a server. */
    private static final Map<Key, Sound> SOUNDS = new java.util.concurrent.ConcurrentHashMap<>();

    private static final ItemStack EMPTY_STACK = new ItemStack() {
        @Override public Material getType() { return Material.AIR; }
        @Override public int getAmount() { return 0; }
        @Override public boolean isEmpty() { return true; }
    };

    private static <T extends Keyed> Registry<T> empty() {
        return stub(Registry.class, (n, a) -> null);
    }

    @Override
    public <T extends Keyed> Registry<T> getRegistry(Class<T> type) {
        return empty();
    }

    @Override
    public <T extends Keyed> Registry<T> getRegistry(RegistryKey<T> key) {
        if (key == RegistryKey.ATTRIBUTE) {
            return stub(Registry.class, (n, a) -> {
                if (!"getOrThrow".equals(n) && !"get".equals(n)) return null;
                Key id = (Key) a[0];
                return stub(Attribute.class, (m, b) -> switch (m) {
                    case "key" -> id;
                    case "getKey" -> NamespacedKey.minecraft(id.value());
                    default -> null;
                });
            });
        }
        if (key == RegistryKey.BLOCK) {
            return stub(Registry.class, (n, a) -> {
                if (!"getOrThrow".equals(n) && !"get".equals(n)) return null;
                Key id = (Key) a[0];
                boolean air = Set.of("air", "cave_air", "void_air").contains(id.value());
                return stub(BlockType.Typed.class, (m, b) -> switch (m) {
                    case "isAir" -> air;
                    // Fuels used in the offline travel fixtures. Paper supplies its own registry.
                    case "isFlammable" -> Set.of("red_wool", "white_wool", "oak_leaves",
                        "oak_planks", "white_carpet", "short_grass").contains(id.value());
                    case "hasGravity" -> Set.of("sand", "red_sand", "gravel", "suspicious_sand",
                        "suspicious_gravel", "anvil", "chipped_anvil", "damaged_anvil",
                        "dragon_egg").contains(id.value()) || id.value().endsWith("_concrete_powder");
                    case "isOccluding" -> !air;
                    case "isSolid" -> Set.of("stone", "glass", "magma_block").contains(id.value());
                    case "getSlipperiness" -> 0.6F;
                    case "key" -> id;
                    case "getKey" -> NamespacedKey.minecraft(id.value());
                    default -> null;
                });
            });
        }
        if (key == RegistryKey.ITEM) {
            return stub(Registry.class, (n, a) -> {
                if (!"getOrThrow".equals(n) && !"get".equals(n)) return null;
                Key id = (Key) a[0];
                return stub(ItemType.Typed.class, (m, b) -> switch (m) {
                    case "key" -> id;
                    case "getKey" -> NamespacedKey.minecraft(id.value());
                    case "createItemStack" -> EMPTY_STACK;
                    case "isEdible" -> false;
                    default -> null;
                });
            });
        }
        if (key == RegistryKey.DATA_COMPONENT_TYPE) {
            return stub(Registry.class, (n, a) -> {
                if (!"getOrThrow".equals(n) && !"get".equals(n)) return null;
                Key id = (Key) a[0];
                return Proxy.newProxyInstance(
                    DataComponentType.class.getClassLoader(),
                    new Class<?>[]{DataComponentType.Valued.class, DataComponentType.NonValued.class},
                    (o, m, b) -> switch (m.getName()) {
                        case "equals" -> o == b[0];
                        case "hashCode" -> System.identityHashCode(o);
                        case "toString" -> id.asString();
                        case "key" -> id;
                        case "getKey" -> NamespacedKey.minecraft(id.value());
                        case "isPersistent" -> true;
                        default -> null;
                    }
                );
            });
        }
        if (key == RegistryKey.SOUND_EVENT) {
            return stub(Registry.class, (n, a) -> {
                if (!"getOrThrow".equals(n) && !"get".equals(n)) return null;
                Key id = (Key) a[0];
                // Not computeIfAbsent: the first stub initializes Sound, which looks up every other sound.
                Sound made = stub(Sound.class, (m, b) -> switch (m) {
                    case "key", "location" -> id;
                    case "getKey" -> NamespacedKey.minecraft(id.value());
                    default -> null;
                });
                Sound known = SOUNDS.putIfAbsent(id, made);
                return known != null ? known : made;
            });
        }
        if (key == RegistryKey.MOB_EFFECT) {
            return stub(Registry.class, (n, a) -> {
                if (!"getOrThrow".equals(n) && !"get".equals(n)) return null;
                Key id = (Key) a[0];
                return new PotionEffectType() {
                    @Override public PotionEffect createEffect(int duration, int amplifier) { return new PotionEffect(this, duration, amplifier); }
                    @Override public boolean isInstant() { return false; }
                    @Override public PotionEffectTypeCategory getCategory() { return PotionEffectTypeCategory.NEUTRAL; }
                    @Override public Color getColor() { return Color.WHITE; }
                    @Override public double getDurationModifier() { return 1.0; }
                    @Override public int getId() { return id.value().hashCode(); }
                    @Override public String getName() { return id.value(); }
                    @Override public Map<Attribute, AttributeModifier> getEffectAttributes() { return Map.of(); }
                    @Override public double getAttributeModifierAmount(Attribute attribute, int effectAmplifier) { return 0.0; }
                    @Override public Category getEffectCategory() { return Category.NEUTRAL; }
                    @Override public NamespacedKey getKey() { return NamespacedKey.minecraft(id.value()); }
                    @Override public Key key() { return id; }
                    @Override public String getTranslationKey() { return "effect.minecraft." + id.value(); }
                    @Override public String translationKey() { return "effect.minecraft." + id.value(); }
                    @Override public boolean is(io.papermc.paper.registry.TypedKey<PotionEffectType> key) { return key != null && id.equals(key.key()); }
                    @Override public boolean is(Key other) { return id.equals(other); }
                    @Override public boolean is(io.papermc.paper.registry.tag.TagKey<PotionEffectType> tagKey) { return false; }
                };
            });
        }
        return empty();
    }
}
