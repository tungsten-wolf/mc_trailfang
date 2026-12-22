package dev.trailfang;

import java.io.File;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Lightweight localization for TrailFang display names and admin command messages.
 * Defaults to Korean ("ko") to preserve exact 3.35.33 behavior; supports "en" and
 * per-key overrides in config.yml under locale.enchantment-names / locale.armor-names.
 */
final class LocaleText {
    private LocaleText() {}

    static volatile String language = "ko";
    private static volatile Map<String, String> enchantOverrides = Map.of();
    private static volatile Map<String, String> armorOverrides = Map.of();

    private static final Map<String, String> KO_ENCHANTS = Map.of(
            "bite", "물어뜯기",
            "sprint", "질주",
            "resistance", "저항"
    );
    private static final Map<String, String> EN_ENCHANTS = Map.of(
            "bite", "Bite",
            "sprint", "Sprint",
            "resistance", "Resistance"
    );

    private static final Map<String, String> KO_ARMORS = Map.of(
            "leather", "가죽",
            "copper", "구리",
            "gold", "금",
            "chainmail", "사슬",
            "iron", "철",
            "diamond", "다이아몬드",
            "netherite", "네더라이트",
            "vanilla", "바닐라"
    );
    private static final Map<String, String> EN_ARMORS = Map.of(
            "leather", "Leather",
            "copper", "Copper",
            "gold", "Gold",
            "chainmail", "Chainmail",
            "iron", "Iron",
            "diamond", "Diamond",
            "netherite", "Netherite",
            "vanilla", "Vanilla"
    );

    static void applySettings(Settings cfg) {
        if (cfg == null) return;
        language = cfg.language;
        enchantOverrides = cfg.enchantmentNames;
        armorOverrides = cfg.armorNames;
    }

    static boolean isEnglish() {
        return "en".equalsIgnoreCase(language);
    }

    static String enchantmentName(String key) {
        if (key == null) return "";
        String norm = key.toLowerCase(Locale.ROOT);
        String custom = enchantOverrides.get(norm);
        if (custom != null && !custom.isBlank()) return custom;
        Map<String, String> table = isEnglish() ? EN_ENCHANTS : KO_ENCHANTS;
        return table.getOrDefault(norm, key);
    }

    static String armorTierLabel(String key, String fallback) {
        if (key == null) return fallback;
        String norm = key.toLowerCase(Locale.ROOT);
        String custom = armorOverrides.get(norm);
        if (custom != null && !custom.isBlank()) return custom;
        Map<String, String> table = isEnglish() ? EN_ARMORS : KO_ARMORS;
        return table.getOrDefault(norm, fallback);
    }

    static String armorItemName(String key, String fallbackTierName) {
        String tier = armorTierLabel(key, fallbackTierName);
        return isEnglish() ? tier + " Wolf Armor" : tier + " 늑대 갑옷";
    }

    static String msg(String ko, String en) {
        return isEnglish() ? en : ko;
    }

    /**
     * Reads optional pre-existing plugins/TrailFang/config.yml during Paper bootstrap
     * (before onEnable runs) so bootstrap-registered enchantment display names and toggles
     * can honor admin configuration cleanly.
     */
    record BootstrapOptions(boolean customEnchantments, boolean quietSoundVariants,
                            String language, Map<String, String> enchantNames) {
        String enchantName(String key) {
            String custom = enchantNames.get(key);
            if (custom != null && !custom.isBlank()) return custom;
            return "en".equalsIgnoreCase(language)
                    ? EN_ENCHANTS.getOrDefault(key, key)
                    : KO_ENCHANTS.getOrDefault(key, key);
        }
    }

    static BootstrapOptions readBootstrapOptions(File dataDirectory) {
        try {
            if (dataDirectory != null) {
                File cfgFile = new File(dataDirectory, "config.yml");
                if (cfgFile.isFile()) {
                    return readBootstrapOptions(YamlConfiguration.loadConfiguration(cfgFile));
                }
            }
        } catch (RuntimeException | LinkageError ignored) {
            // Fall back cleanly to 3.35.33 defaults during bootstrap.
        }
        return new BootstrapOptions(true, true, "ko", Map.of());
    }

    static BootstrapOptions readBootstrapOptions(FileConfiguration cfg) {
        boolean customEnchants = true;
        boolean quietVoices = true;
        String lang = "ko";
        Map<String, String> overrides = new HashMap<>();
        if (cfg != null) {
            customEnchants = cfg.getBoolean("equipment.custom-enchantments-enabled", true);
            quietVoices = cfg.getBoolean("compatibility.quiet-sound-variants", true);
            lang = normalizeLanguage(cfg.getString("locale.language", "ko"));
            ConfigurationSection sec = cfg.getConfigurationSection("locale.enchantment-names");
            if (sec != null) {
                for (String k : sec.getKeys(false)) {
                    String v = sec.getString(k);
                    if (v != null && !v.isBlank()) {
                        overrides.put(k.toLowerCase(Locale.ROOT), v.trim());
                    }
                }
            }
        }
        return new BootstrapOptions(customEnchants, quietVoices, lang, Map.copyOf(overrides));
    }

    static String normalizeLanguage(String raw) {
        if (raw == null) return "ko";
        String low = raw.trim().toLowerCase(Locale.ROOT);
        return low.startsWith("en") ? "en" : "ko";
    }
}
