package dev.trailfang;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;

/** A private team sent only to the owner and trusted friends via PlatformBridge. Never alters server scoreboards. */
final class OwnerContact {
    private final TrailFang app;
    private final String name = "tf" + UUID.randomUUID().toString().substring(0, 12);
    private final Map<UUID, View> views = new HashMap<>();
    private boolean unsupported;
    private boolean dirty;

    OwnerContact(TrailFang app) {
        this.app = app;
    }

    void markDirty() {
        this.dirty = true;
    }

    static boolean inRange(double distanceSq, boolean present) {
        double limit = present ? 52.0 : 48.0;
        return distanceSq <= limit * limit;
    }

    void sync() {
        if (this.unsupported) return;
        if (!PlatformBridge.ownerCollisionEnabled || (this.app.cfg != null && this.app.cfg.initialized && !this.app.cfg.ownerCollisionPacket)) {
            if (!this.views.isEmpty()) {
                close();
            }
            return;
        }
        if (!this.dirty && this.app.time % 4L != 0L) return;
        this.dirty = false;
        HashMap<UUID, Set<String>> wanted = new HashMap<>();
        Map<UUID, List<Player>> viewers = new HashMap<>();
        for (Companion c : this.app.pets.values()) {
            String entry = c.wolf.getUniqueId().toString();
            for (Player p : viewers.computeIfAbsent(c.ownerId, this::viewers)) {
                if (p.getWorld() != c.wolf.getWorld()) continue;
                View current = this.views.get(p.getUniqueId());
                boolean present = current != null && current.viewer == p && current.wolves.contains(entry);
                if (inRange(c.wolf.getLocation().distanceSquared(p.getLocation()), present)
                    && p.getScoreboard().getEntryTeam(entry) == null
                    && p.getScoreboard().getTeam(this.name) == null) {
                    wanted.computeIfAbsent(p.getUniqueId(), k -> new TreeSet<>()).add(entry);
                }
            }
        }
        this.update(wanted);
    }

    /** The owner and the friends added with /tf trust. Reputation alone does not count. */
    List<Player> viewers(UUID ownerId) {
        List<Player> out = new ArrayList<>();
        Player owner = Bukkit.getPlayer(ownerId);
        if (owner != null) out.add(owner);
        if (this.app.trust != null) {
            for (TrustList.TrustedFriend friend : this.app.trust.list(ownerId)) {
                Player p = Bukkit.getPlayer(friend.id());
                if (p != null) out.add(p);
            }
        }
        out.removeIf(p -> !p.isOnline() || p.isDead() || p.getGameMode() == GameMode.SPECTATOR);
        return out;
    }

    void close() {
        this.update(Map.of());
        this.views.clear();
    }

    private void update(Map<UUID, Set<String>> wanted) {
        PlatformBridge.TeamPacketApi api = PlatformBridge.teamPacketApi();
        if (api == null) {
            this.views.clear();
            return;
        }
        try {
            Iterator<Entry<UUID, View>> it = this.views.entrySet().iterator();
            while (it.hasNext()) {
                Entry<UUID, View> entry = it.next();
                View v = entry.getValue();
                if (Bukkit.getPlayer(entry.getKey()) == v.viewer && v.viewer.isOnline()) {
                    Set<String> next = wanted.get(entry.getKey());
                    if (next == null || next.isEmpty()) {
                        api.sendTeam(v.viewer, v.team, false);
                        it.remove();
                    } else if (!v.wolves.equals(next)) {
                        Collection<String> members = api.members(v.team);
                        for (String old : new ArrayList<>(v.wolves)) {
                            if (!next.contains(old)) {
                                v.wolves.remove(old);
                                members.remove(old);
                                api.sendEntry(v.viewer, v.team, old, false);
                            }
                        }
                        for (String added : next) {
                            if (v.wolves.add(added)) {
                                members.add(added);
                                api.sendEntry(v.viewer, v.team, added, true);
                            }
                        }
                    }
                } else {
                    it.remove();
                }
            }

            for (Entry<UUID, Set<String>> entry : wanted.entrySet()) {
                if (!this.views.containsKey(entry.getKey())) {
                    Player p = Bukkit.getPlayer(entry.getKey());
                    if (p != null) {
                        Set<String> members = new TreeSet<>(entry.getValue());
                        Object team = api.createTeam(this.name, members);
                        api.sendTeam(p, team, true);
                        this.views.put(entry.getKey(), new View(p, members, team));
                    }
                }
            }
        } catch (RuntimeException | LinkageError | ReflectiveOperationException ex) {
            this.unsupported = true;
            PlatformBridge.mark(PlatformBridge.Capability.OWNER_COLLISION, PlatformBridge.State.FALLBACK, ex.getClass().getSimpleName());
            this.app.getLogger().log(Level.WARNING, "Owner collision packet unavailable", ex);
        }
    }

    private record View(Player viewer, Set<String> wolves, Object team) {}
}
