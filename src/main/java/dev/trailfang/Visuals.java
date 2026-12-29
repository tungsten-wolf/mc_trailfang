package dev.trailfang;

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.Equippable;
import io.papermc.paper.event.player.PlayerTrackEntityEvent;
import io.papermc.paper.event.player.PlayerUntrackEntityEvent;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

final class Visuals implements Listener {
    static final UUID FULL = UUID.fromString("b858db20-b79f-4568-85a6-770a09055001");
    static final UUID LITE = UUID.fromString("b858db20-b79f-4568-85a6-770a09055002");
    private static final String FIRST_PACK = "1f1c177829199a6a5a28a6d3d287af4b04ca241b";
    final TrailFang app;
    private final String url;
    private final String mode;
    private final byte[] hash;
    private final String sha1;
    private final UUID pack;
    private boolean badUrl;
    private final Map<UUID, Visuals.Mode> loaded = new HashMap<>();
    private final Set<Companion> dirty = new LinkedHashSet<>();
    private final Map<Companion, Set<UUID>> overrides = new HashMap<>();

    Visuals(TrailFang app) {
        this.app = app;
        this.mode = app.getConfig().getString("visuals.mode", "auto").toLowerCase(Locale.ROOT);
        if (!Set.of("auto", "local", "local-armor", "off").contains(this.mode)) {
            app.getLogger().warning("Unknown TrailFang visuals.mode: " + this.mode + " (visuals disabled)");
        }

        this.url = app.getConfig().getString("visuals.pack-url", "").trim();
        this.sha1 = app.getConfig().getString("visuals.pack-sha1", "").trim();
        this.hash = parseSha1(this.sha1);
        if (!this.sha1.isEmpty() && this.hash == null) {
            app.getLogger().warning("Invalid TrailFang visuals.pack-sha1; ignoring hash");
        }

        this.pack = app.getConfig().getBoolean("visuals.armor-only", false) ? LITE : FULL;
    }

    static byte[] parseSha1(String hex) {
        if (hex != null && hex.length() == 40) {
            try {
                return HexFormat.of().parseHex(hex);
            } catch (IllegalArgumentException ex) {
                return null;
            }
        } else {
            return null;
        }
    }

    static Visuals.Mode resolve(String setting, Visuals.Mode loaded) {
        return switch (setting) {
            case "auto" -> loaded;
            case "local" -> Visuals.Mode.FULL;
            case "local-armor" -> Visuals.Mode.ARMOR;
            default -> Visuals.Mode.OFF;
        };
    }

    /** The first armor pack was made before turtle scute armor, and so was every full pack. A client shows nothing
     * at all for an asset its pack lacks, so those viewers keep the green dyed armor of the item itself. */
    static boolean drawsTurtle(Visuals.Mode mode, String url, String sha1) {
        return mode == Visuals.Mode.ARMOR && !sha1.equalsIgnoreCase(FIRST_PACK) && !url.contains("TrailFang-3.6.0-Armor");
    }

    static String asset(Visuals.Mode mode, String body) {
        return mode != Visuals.Mode.OFF && body != null && !body.equals("bare") && !body.equals("vanilla") ? body + "_none" : null;
    }

    @EventHandler
    public void join(PlayerJoinEvent event) {
        if (this.mode.equals("auto") && !this.url.isEmpty() && !this.badUrl) {
            Player player = event.getPlayer();
            AiTimer.later(this.app, () -> {
                if (player.isOnline() && !this.badUrl) {
                    try {
                        player.addResourcePack(this.pack, this.url, this.hash, null, false);
                    } catch (IllegalArgumentException ex) {
                        this.badUrl = true;
                        this.app.getLogger().warning("Invalid TrailFang resource pack URL; automatic delivery disabled until restart");
                    }
                }
            });
        }
    }

    @EventHandler
    public void status(PlayerResourcePackStatusEvent event) {
        UUID packId = event.getID();
        if (this.mode.equals("auto") && this.pack.equals(packId)) {
            UUID playerId = event.getPlayer().getUniqueId();
            switch (event.getStatus()) {
                case SUCCESSFULLY_LOADED:
                    this.loaded.put(playerId, FULL.equals(packId) ? Visuals.Mode.FULL : Visuals.Mode.ARMOR);
                    break;
                case DECLINED:
                case FAILED_DOWNLOAD:
                default:
                    this.loaded.remove(playerId);
                    break;
                case ACCEPTED:
                case DOWNLOADED:
                    return;
            }

            for (Companion pet : this.app.pets.values()) {
                if (pet.wolf.getWorld() == event.getPlayer().getWorld()) {
                    this.change(pet);
                }
            }
        }
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) {
        this.loaded.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void track(PlayerTrackEntityEvent event) {
        if (event.getEntity() instanceof Wolf wolf) {
            this.change(this.app.pet(wolf));
        }
    }

    @EventHandler
    public void untrack(PlayerUntrackEntityEvent event) {
        if (event.getEntity() instanceof Wolf wolf) {
            this.change(this.app.pet(wolf));
        }
    }

    public void change(Companion pet) {
        if (pet != null) {
            this.dirty.add(pet);
        }
    }

    private static ItemStack replacement(ItemStack body, String asset) {
        ItemStack shown = body.isEmpty() ? ItemStack.of(Material.WOLF_ARMOR) : body.clone();
        Equippable equippable = Objects.requireNonNull(shown.getData(DataComponentTypes.EQUIPPABLE));
        shown.setData(DataComponentTypes.EQUIPPABLE, equippable.toBuilder().assetId(new NamespacedKey("trailfang", asset)));
        return shown;
    }

    private static ItemStack actualBody(Wolf wolf) {
        return Objects.requireNonNullElseGet(wolf.getEquipment().getItem(EquipmentSlot.BODY), ItemStack::empty);
    }

    private void sync(Companion pet) {
        Wolf wolf = pet.wolf;
        if (this.app.pet(wolf) == pet && wolf.isValid()) {
            Set<UUID> previous = this.overrides.remove(pet);
            Set<UUID> current = new HashSet<>();
            ItemStack body = actualBody(wolf);
            String bodyType = this.app.armor.body(body);
            HashMap<String, ItemStack> shown = new HashMap<>();

            for (Player viewer : wolf.getTrackedBy()) {
                UUID viewerId = viewer.getUniqueId();
                Visuals.Mode viewerMode = resolve(this.mode, this.loaded.getOrDefault(viewerId, Visuals.Mode.OFF));
                String asset = "turtle".equals(bodyType) && !drawsTurtle(viewerMode, this.url, this.sha1) ? null : asset(viewerMode, bodyType);
                if (asset != null) {
                    current.add(viewerId);
                    viewer.sendEquipmentChange(wolf, EquipmentSlot.BODY, shown.computeIfAbsent(asset, key -> replacement(body, key)));
                } else if (previous != null && previous.contains(viewerId)) {
                    viewer.sendEquipmentChange(wolf, EquipmentSlot.BODY, body);
                }
            }

            if (!current.isEmpty()) {
                this.overrides.put(pet, current);
            }
        }
    }

    @EventHandler
    public void finished(ServerTickEndEvent event) {
        if (!this.dirty.isEmpty()) {
            List<Companion> pending = List.copyOf(this.dirty);
            this.dirty.clear();

            for (Companion pet : pending) {
                this.sync(pet);
            }
        }
    }

    void detach(Companion pet) {
        this.dirty.remove(pet);
        Set<UUID> viewers = this.overrides.remove(pet);
        if (viewers != null && pet.wolf.isValid()) {
            for (Player viewer : pet.wolf.getTrackedBy()) {
                if (viewers.contains(viewer.getUniqueId())) {
                    viewer.sendEquipmentChange(pet.wolf, EquipmentSlot.BODY, actualBody(pet.wolf));
                }
            }
        }
    }

    static enum Mode {
        OFF,
        ARMOR,
        FULL;
    }
}
