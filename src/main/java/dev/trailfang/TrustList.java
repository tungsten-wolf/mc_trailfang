package dev.trailfang;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Persistent per-owner manual friend trust list (plugins/TrailFang/trust.txt).
 * Trusted players are treated like allies for house guarding, reputation, and wolf combat.
 */
final class TrustList {
    record TrustedFriend(UUID id, String name) {}

    private final Path file;
    private final TrailFang app;
    // ownerId -> (friendId -> lastKnownName)
    private final Map<UUID, Map<UUID, String>> byOwner = new LinkedHashMap<>();

    TrustList(TrailFang app) {
        this(app, app == null || app.getDataFolder() == null ? null : app.getDataFolder().toPath().resolve("trust.txt"));
    }

    TrustList(TrailFang app, Path file) {
        this.app = app;
        this.file = file;
        load();
    }

    private void load() {
        if (this.file == null || !Files.isRegularFile(this.file)) return;
        try {
            for (String line : Files.readAllLines(this.file, StandardCharsets.UTF_8)) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
                String[] parts = trimmed.split(" ", 3);
                if (parts.length < 2) continue;
                try {
                    UUID owner = UUID.fromString(parts[0]);
                    UUID friend = UUID.fromString(parts[1]);
                    String name = parts.length >= 3 && !parts[2].isBlank() ? parts[2].trim() : friend.toString();
                    if (!owner.equals(friend)) {
                        this.byOwner.computeIfAbsent(owner, k -> new LinkedHashMap<>()).put(friend, name);
                    }
                } catch (IllegalArgumentException ignored) {
                }
            }
        } catch (IOException ex) {
            if (this.app != null) {
                this.app.getLogger().warning("Unable to read trust.txt: " + ex.getMessage());
            }
        }
    }

    static boolean trusted(TrailFang app, UUID owner, UUID other) {
        return app != null && app.trust != null && app.trust.isTrusted(owner, other);
    }

    synchronized boolean isTrusted(UUID owner, UUID other) {
        if (owner == null || other == null || owner.equals(other)) return false;
        Map<UUID, String> map = this.byOwner.get(owner);
        return map != null && map.containsKey(other);
    }

    synchronized boolean add(UUID owner, UUID friend, String name) {
        if (owner == null || friend == null || owner.equals(friend)) return false;
        String cleanName = (name == null || name.isBlank()) ? friend.toString() : name.trim().replace('\n', ' ').replace('\r', ' ');
        Map<UUID, String> map = this.byOwner.computeIfAbsent(owner, k -> new LinkedHashMap<>());
        String prev = map.put(friend, cleanName);
        boolean added = prev == null;
        if (added || !cleanName.equals(prev)) {
            save();
        }
        return added;
    }

    synchronized boolean remove(UUID owner, UUID friend) {
        if (owner == null || friend == null) return false;
        Map<UUID, String> map = this.byOwner.get(owner);
        if (map == null || map.remove(friend) == null) return false;
        if (map.isEmpty()) {
            this.byOwner.remove(owner);
        }
        save();
        return true;
    }

    synchronized UUID findTrustedByName(UUID owner, String name) {
        if (owner == null || name == null || name.isBlank()) return null;
        Map<UUID, String> map = this.byOwner.get(owner);
        if (map == null) return null;
        String low = name.trim().toLowerCase(Locale.ROOT);
        for (Map.Entry<UUID, String> e : map.entrySet()) {
            if (e.getValue().toLowerCase(Locale.ROOT).equals(low)) {
                return e.getKey();
            }
        }
        return null;
    }

    synchronized List<TrustedFriend> list(UUID owner) {
        Map<UUID, String> map = this.byOwner.get(owner);
        if (map == null || map.isEmpty()) return List.of();
        List<TrustedFriend> out = new ArrayList<>(map.size());
        map.forEach((id, name) -> out.add(new TrustedFriend(id, name)));
        return out;
    }

    synchronized void save() {
        if (this.file == null) return;
        try {
            if (this.file.getParent() != null) {
                Files.createDirectories(this.file.getParent());
            }
            List<String> lines = new ArrayList<>();
            this.byOwner.forEach((owner, friends) ->
                friends.forEach((friend, name) -> lines.add(owner + " " + friend + " " + name))
            );
            Path tmp = this.file.resolveSibling("trust.tmp");
            Files.write(tmp, lines, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, this.file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(tmp, this.file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            if (this.app != null) {
                this.app.getLogger().warning("Unable to save trust.txt: " + ex.getMessage());
            }
        }
    }

    void close() {
        save();
    }
}
