package dev.trailfang;

import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent;
import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import io.papermc.paper.event.player.PlayerTrackEntityEvent;
import io.papermc.paper.event.player.PlayerUntrackEntityEvent;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Ensures the wolf's tail angle always reflects its actual health for its owner,
 * even while the wolf is angry / in combat on the server.
 *
 * In vanilla Minecraft clients, Wolf.getTailAngle() locks to a fixed horizontal
 * angle (1.5393804F) whenever wolf.isAngry() is true, hiding health completely.
 * By suppressing only the anger synched metadata exclusively on the owner's client
 * right after each tick's dirty-data sync (ServerTickEndEvent), the owner always sees
 * the live health-based tail angle while other players still see the angry wolf normally.
 */
final class OwnerTailDisplay implements Listener {
    private record Entry(Wolf wolf, Object lastAngerValue) {}

    private final TrailFang app;
    // ownerId -> (wolfId -> last anger value suppressed for this owner)
    private final Map<UUID, Map<UUID, Entry>> suppressed = new HashMap<>();

    OwnerTailDisplay(TrailFang app) {
        this.app = app;
    }

    private boolean isActive() {
        return this.app.cfg != null
            && this.app.cfg.initialized
            && this.app.cfg.ownerHealthTailInCombat
            && PlatformBridge.isOwnerCalmTailAvailable();
    }

    private static boolean isTrackedByOwner(Wolf wolf, Player owner) {
        try {
            Collection<Player> tracked = wolf.getTrackedBy();
            return tracked != null && tracked.contains(owner);
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    @EventHandler
    public void onTickEnd(ServerTickEndEvent event) {
        syncTickEnd();
    }

    void syncTickEnd() {
        if (!isActive()) {
            if (!this.suppressed.isEmpty()) {
                restoreAll();
            }
            return;
        }

        Set<UUID> liveWolves = new HashSet<>();
        for (Companion c : this.app.pets.values()) {
            Wolf w = c.wolf;
            if (w == null || !w.isValid() || w.isDead() || !w.isTamed()) continue;
            UUID wid = w.getUniqueId();
            liveWolves.add(wid);

            Player owner = Bukkit.getPlayer(c.ownerId);
            if (owner == null || !owner.isOnline() || owner.getWorld() != w.getWorld() || !isTrackedByOwner(w, owner)) {
                Map<UUID, Entry> ownerMap = this.suppressed.get(c.ownerId);
                if (ownerMap != null) {
                    ownerMap.remove(wid);
                    if (ownerMap.isEmpty()) {
                        this.suppressed.remove(c.ownerId);
                    }
                }
                continue;
            }

            if (w.isAngry()) {
                Object liveAnger = PlatformBridge.readAngerMetadata(w);
                if (liveAnger == null) continue;
                Map<UUID, Entry> ownerMap = this.suppressed.get(c.ownerId);
                Entry prev = ownerMap == null ? null : ownerMap.get(wid);
                if (prev == null || !Objects.equals(prev.lastAngerValue, liveAnger)) {
                    if (PlatformBridge.sendOwnerCalmTail(owner, w, true)) {
                        if (ownerMap == null) {
                            ownerMap = new HashMap<>();
                            this.suppressed.put(c.ownerId, ownerMap);
                        }
                        ownerMap.put(wid, new Entry(w, liveAnger));
                    }
                }
            } else {
                Map<UUID, Entry> ownerMap = this.suppressed.get(c.ownerId);
                if (ownerMap != null) {
                    ownerMap.remove(wid);
                    if (ownerMap.isEmpty()) {
                        this.suppressed.remove(c.ownerId);
                    }
                }
            }
        }

        if (!this.suppressed.isEmpty()) {
            Iterator<Map.Entry<UUID, Map<UUID, Entry>>> it = this.suppressed.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<UUID, Map<UUID, Entry>> entry = it.next();
                Player owner = Bukkit.getPlayer(entry.getKey());
                if (owner == null || !owner.isOnline()) {
                    it.remove();
                    continue;
                }
                entry.getValue().keySet().removeIf(wid -> !liveWolves.contains(wid));
                if (entry.getValue().isEmpty()) {
                    it.remove();
                }
            }
        }
    }

    void forceSyncWolf(Player owner, Wolf wolf) {
        if (!isActive() || owner == null || !owner.isOnline() || wolf == null || !wolf.isValid() || wolf.isDead()) {
            return;
        }
        if (owner.getWorld() != wolf.getWorld() || !owner.getUniqueId().equals(wolf.getOwnerUniqueId())) {
            return;
        }
        if (!isTrackedByOwner(wolf, owner) || !wolf.isAngry()) {
            return;
        }
        Object liveAnger = PlatformBridge.readAngerMetadata(wolf);
        if (liveAnger != null && PlatformBridge.sendOwnerCalmTail(owner, wolf, true)) {
            this.suppressed.computeIfAbsent(owner.getUniqueId(), k -> new HashMap<>())
                .put(wolf.getUniqueId(), new Entry(wolf, liveAnger));
        }
    }

    void restoreWolf(Wolf wolf) {
        if (wolf == null) return;
        UUID wid = wolf.getUniqueId();
        Iterator<Map.Entry<UUID, Map<UUID, Entry>>> it = this.suppressed.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Map<UUID, Entry>> entry = it.next();
            Entry removed = entry.getValue().remove(wid);
            if (removed != null) {
                Player owner = Bukkit.getPlayer(entry.getKey());
                if (owner != null && owner.isOnline() && removed.wolf.isValid() && !removed.wolf.isDead()
                    && owner.getWorld() == removed.wolf.getWorld() && removed.wolf.isAngry()) {
                    PlatformBridge.sendOwnerCalmTail(owner, removed.wolf, false);
                }
                if (entry.getValue().isEmpty()) {
                    it.remove();
                }
            }
        }
    }

    void restoreAll() {
        for (Map.Entry<UUID, Map<UUID, Entry>> entry : Map.copyOf(this.suppressed).entrySet()) {
            Player owner = Bukkit.getPlayer(entry.getKey());
            if (owner != null && owner.isOnline()) {
                for (Entry e : entry.getValue().values()) {
                    if (e.wolf.isValid() && !e.wolf.isDead() && owner.getWorld() == e.wolf.getWorld() && e.wolf.isAngry()) {
                        PlatformBridge.sendOwnerCalmTail(owner, e.wolf, false);
                    }
                }
            }
        }
        this.suppressed.clear();
    }

    int activeSuppressedCount() {
        int sum = 0;
        for (Map<UUID, Entry> map : this.suppressed.values()) {
            sum += map.size();
        }
        return sum;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTrack(PlayerTrackEntityEvent event) {
        if (!isActive()) return;
        if (!(event.getEntity() instanceof Wolf wolf) || !wolf.isTamed()) return;
        Player p = event.getPlayer();
        if (!p.getUniqueId().equals(wolf.getOwnerUniqueId())) return;
        Map<UUID, Entry> ownerMap = this.suppressed.get(p.getUniqueId());
        if (ownerMap != null) {
            ownerMap.remove(wolf.getUniqueId());
        }
        AiTimer.later(this.app, () -> forceSyncWolf(p, wolf));
    }

    @EventHandler
    public void onUntrack(PlayerUntrackEntityEvent event) {
        if (event.getEntity() instanceof Wolf wolf) {
            Map<UUID, Entry> ownerMap = this.suppressed.get(event.getPlayer().getUniqueId());
            if (ownerMap != null) {
                ownerMap.remove(wolf.getUniqueId());
                if (ownerMap.isEmpty()) {
                    this.suppressed.remove(event.getPlayer().getUniqueId());
                }
            }
        }
    }

    @EventHandler
    public void onEntityRemove(EntityRemoveFromWorldEvent event) {
        if (event.getEntity() instanceof Wolf wolf) {
            UUID wid = wolf.getUniqueId();
            this.suppressed.values().removeIf(map -> {
                map.remove(wid);
                return map.isEmpty();
            });
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        this.suppressed.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        this.suppressed.remove(event.getPlayer().getUniqueId());
    }
}
