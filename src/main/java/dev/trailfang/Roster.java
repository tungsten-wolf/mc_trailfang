package dev.trailfang;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.event.world.EntitiesUnloadEvent;

final class Roster implements Listener {
    static final int MISSING_LIMIT = 3;
    private final Path file;
    private final TrailFang app;
    private final Map<UUID, Roster.Entry> index = new LinkedHashMap<>();
    private final Map<UUID, Set<UUID>> byOwner = new HashMap<>();
    private final Map<UUID, Integer> missing = new HashMap<>();
    private final Map<Roster.Region, Long> retry = new HashMap<>();
    private final Map<Roster.Region, Long> tickets = new HashMap<>();
    private final Set<Roster.Region> pending = new HashSet<>();
    private final ConcurrentLinkedQueue<Roster.Ready> ready = new ConcurrentLinkedQueue<>();
    private final ExecutorService writer = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("TrailFang-roster").factory());
    private final Object ioLock = new Object();
    private boolean dirty;
    private long saveSeq;
    private long writtenSeq;
    private volatile boolean saving;
    private volatile boolean saveFailed;

    Roster(TrailFang app) {
        this.app = app;
        this.file = app.getDataFolder().toPath().resolve("wolves.txt");
        if (Files.exists(this.file)) {
            try {
                for (String row : Files.readAllLines(this.file, StandardCharsets.UTF_8)) {
                    try {
                        Map.Entry<UUID, Roster.Entry> pair = Roster.Entry.decode(row);
                        this.putIndex(pair.getKey(), pair.getValue());
                    } catch (IllegalArgumentException ex) {
                        app.getLogger().warning("Skipped malformed wolf location");
                    }
                }
            } catch (IOException ex) {
                throw new UncheckedIOException(ex);
            }
        }
    }

    private Roster.Entry putIndex(UUID id, Roster.Entry e) {
        Roster.Entry prev = this.index.put(id, e);
        if (prev != null && !prev.owner.equals(e.owner)) {
            this.dropOwner(prev.owner, id);
        }

        this.byOwner.computeIfAbsent(e.owner, k -> new LinkedHashSet<>()).add(id);
        return prev;
    }

    private Roster.Entry removeIndex(UUID id) {
        Roster.Entry prev = this.index.remove(id);
        if (prev != null) {
            this.dropOwner(prev.owner, id);
        }

        this.missing.remove(id);
        return prev;
    }

    private void dropOwner(UUID owner, UUID id) {
        Set<UUID> owned = this.byOwner.get(owner);
        if (owned != null && owned.remove(id) && owned.isEmpty()) {
            this.byOwner.remove(owner);
        }
    }

    static boolean pruneMissing(int misses) {
        return misses >= 3;
    }

    void note(Wolf w) {
        if (w.isTamed() && w.getOwnerUniqueId() != null && !w.isDead()) {
            this.missing.remove(w.getUniqueId());
            Location l = w.getLocation();
            Roster.Region region = new Roster.Region(w.getWorld().getUID(), l.getBlockX() >> 4, l.getBlockZ() >> 4);
            Companion c = this.app.pet(w);
            Roster.Entry e = new Roster.Entry(
                w.getOwnerUniqueId(),
                region,
                !w.isSitting()
                    && (c == null || c.sitHome == null)
                    && !w.isLeashed()
                    && !w.isInsideVehicle()
                    && w.getPassengers().isEmpty()
                    && w.hasAI()
                    && w.isAware(),
                l.getBlockY() >> 4,
                plainName(w)
            );
            if (!e.equals(this.putIndex(w.getUniqueId(), e))) {
                this.dirty = true;
            }
        }
    }

    static String plainName(Wolf w) {
        Component name = w.customName();
        return name == null ? "" : PlainTextComponentSerializer.plainText().serialize(name).strip();
    }

    void remove(Wolf w) {
        if (this.removeIndex(w.getUniqueId()) != null) {
            this.dirty = true;
        }
    }

    void seed(ExistingWolves.Hint hint) {
        if (!this.index.containsKey(hint.wolf())) {
            this.putIndex(hint.wolf(), hint.entry());
            this.dirty = true;
        }
    }

    Map<UUID, Roster.Entry> ownedEntries(UUID owner) {
        Set<UUID> ids = this.byOwner.get(owner);
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        Map<UUID, Roster.Entry> out = new LinkedHashMap<>();
        for (UUID id : ids) {
            Roster.Entry e = this.index.get(id);
            if (e != null && owner.equals(e.owner)) {
                out.put(id, e);
            }
        }
        return out;
    }

    private List<String> snapshot() {
        List<String> data = new ArrayList<>(this.index.size());
        this.index.forEach((id, e) -> data.add(e.encode(id)));
        return data;
    }

    private boolean writeFile(List<String> data, long seq) {
        synchronized (this.ioLock) {
            if (seq < this.writtenSeq) {
                return true;
            }

            Path tmp = this.file.resolveSibling("wolves.tmp");

            try {
                Files.write(tmp, data, StandardCharsets.UTF_8);

                try {
                    Files.move(tmp, this.file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException ex) {
                    Files.move(tmp, this.file, StandardCopyOption.REPLACE_EXISTING);
                }

                this.writtenSeq = seq;
                return true;
            } catch (IOException ex) {
                this.app.getLogger().warning("Unable to save wolf locations: " + ex.getMessage());
                return false;
            }
        }
    }

    boolean flush() {
        if (this.saveFailed) {
            this.saveFailed = false;
            this.dirty = true;
        }

        if (!this.dirty) {
            return true;
        }

        long seq = ++this.saveSeq;
        if (this.writeFile(this.snapshot(), seq)) {
            this.dirty = false;
            return true;
        }

        return false;
    }

    private void saveAsync() {
        if (this.dirty && !this.saving) {
            List<String> data = this.snapshot();
            long seq = ++this.saveSeq;
            this.dirty = false;
            this.saving = true;

            try {
                this.writer.submit(() -> {
                    try {
                        if (!this.writeFile(data, seq)) {
                            this.saveFailed = true;
                        }
                    } finally {
                        this.saving = false;
                    }
                });
            } catch (RejectedExecutionException ex) {
                this.saving = false;
                this.dirty = true;
            }
        }
    }

    @EventHandler
    public void unload(EntitiesUnloadEvent event) {
        for (Entity entity : event.getEntities()) {
            if (entity instanceof Wolf w) {
                this.note(w);
            }
        }
    }

    @EventHandler
    public void load(EntitiesLoadEvent event) {
        for (Entity entity : event.getEntities()) {
            if (entity instanceof Wolf w && w.isTamed()) {
                AiTimer.later(this.app, () -> this.app.track(w));
            }
        }
    }

    @EventHandler
    public void changed(PlayerChangedWorldEvent event) {
        this.seek(event.getPlayer(), true);
    }

    @EventHandler
    public void join(PlayerJoinEvent event) {
        AiTimer.later(this.app, () -> this.seek(event.getPlayer(), true));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void teleported(PlayerTeleportEvent event) {
        AiTimer.later(this.app, () -> this.seek(event.getPlayer(), true));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void respawn(PlayerRespawnEvent event) {
        AiTimer.later(this.app, () -> this.seek(event.getPlayer(), true));
    }

    static boolean canLoadFor(boolean sameWorld, boolean gliding, boolean flying, boolean inLava) {
        return !sameWorld || !gliding && !flying && !inLava;
    }

    private void seek(Player p, boolean urgent) {
        if (p.isOnline() && !p.isDead() && p.getGameMode() != GameMode.SPECTATOR) {
            Set<UUID> owned = this.byOwner.get(p.getUniqueId());
            if (owned != null && !owned.isEmpty()) {
                UUID ownerWorld = p.getWorld().getUID();
                Boolean glideLanding = null;

                for (UUID id : new ArrayList<>(owned)) {
                    Roster.Entry entry = this.index.get(id);
                    if (entry != null && entry.owner.equals(p.getUniqueId())) {
                        if (Bukkit.getEntity(id) instanceof Wolf w && w.isValid()) {
                            if (w.isTamed() && entry.owner.equals(w.getOwnerUniqueId())) {
                                Companion pet = this.app.track(w);
                                if (pet != null && pet.free()) {
                                    boolean different = w.getWorld() != p.getWorld();
                                    if (different && (urgent || this.app.time >= pet.dimensionCheck)) {
                                        pet.dimensionCheck = this.app.time + 5L;
                                        pet.recall(p);
                                    }
                                }
                            } else {
                                this.remove(w);
                                if (w.isTamed()) {
                                    this.note(w);
                                }
                            }
                        } else if (entry.follows && !this.app.failed.contains(id)) {
                            boolean same = entry.region.world.equals(ownerWorld);
                            if (canLoadFor(same, p.isGliding(), p.isFlying(), p.isInLava())) {
                                this.request(entry.region, urgent);
                            } else if (this.app.cfg.adaptive && same && p.isGliding() && !p.isFlying() && !p.isInLava() && WingLanding.worn(p)) {
                                if (glideLanding == null) glideLanding = WingLanding.possible(p, this.app.time);
                                if (glideLanding) this.request(entry.region, urgent);
                            }
                        }
                    }
                }
            }
        }
    }

    private void request(Roster.Region r, boolean urgent) {
        if (this.pending.size() < 4 && !this.pending.contains(r) && !this.tickets.containsKey(r) && this.retry.getOrDefault(r, 0L) <= this.app.time) {
            World world = Bukkit.getWorld(r.world);
            if (world != null) {
                this.pending.add(r);
                this.retry.put(r, this.app.time + 1200L);
                world.getChunkAtAsync(r.x, r.z, false, urgent).whenComplete((chunk, error) -> this.ready.add(new Roster.Ready(r, chunk, error)));
            }
        }
    }

    /** Whether this has a ticket for the chunk. */
    boolean holds(Roster.Region r) {
        return this.tickets.containsKey(r);
    }

    private void release(Roster.Region r) {
        World world = Bukkit.getWorld(r.world);
        if (world != null) {
            world.removePluginChunkTicket(r.x, r.z, this.app);
        }
    }

    void tick() {
        if (this.saveFailed) {
            this.saveFailed = false;
            this.dirty = true;
        }

        Roster.Ready done;
        while ((done = this.ready.poll()) != null) {
            Roster.Region r = done.region;
            this.pending.remove(r);
            if (done.error == null && done.chunk != null && Bukkit.getWorld(r.world) != null) {
                Chunk chunk = done.chunk;
                if (chunk.addPluginChunkTicket(this.app)) {
                    this.tickets.put(r, this.app.time + 140L);
                }

                boolean found = false;

                for (Entity e : chunk.getEntities()) {
                    if (e instanceof Wolf w && w.isTamed()) {
                        this.app.track(w);
                        found = true;
                    }
                }

                if (found) {
                    this.retry.put(r, this.app.time + 240L);
                }

                AiTimer.later(this.app, () -> {
                    Set<UUID> owners = new HashSet<>();
                    World world = Bukkit.getWorld(r.world);
                    boolean entitiesReady = world != null && world.isChunkLoaded(r.x, r.z) && chunk.isEntitiesLoaded();

                    for (Map.Entry<UUID, Roster.Entry> pair : new ArrayList<>(this.index.entrySet())) {
                        Roster.Entry entry = pair.getValue();
                        if (entry.region.equals(r)) {
                            UUID id = pair.getKey();
                            owners.add(entry.owner);
                            if (entitiesReady && entry.follows) {
                                if (Bukkit.getEntity(id) instanceof Wolf wx && wx.isValid()) {
                                    this.missing.remove(id);
                                } else {
                                    int count = this.missing.getOrDefault(id, 0) + 1;
                                    if (pruneMissing(count)) {
                                        this.removeIndex(id);
                                        this.dirty = true;
                                    } else {
                                        this.missing.put(id, count);
                                    }
                                }
                            }
                        }
                    }

                    for (UUID uuid : owners) {
                        Player px = Bukkit.getPlayer(uuid);
                        if (px != null) {
                            this.seek(px, true);
                        }
                    }
                });
            }
        }

        this.tickets.entrySet().removeIf(entry -> {
            if (entry.getValue() > this.app.time) {
                return false;
            }

            this.release(entry.getKey());
            return true;
        });
        if (this.app.time % 20L == 0L) {
            this.retry.values().removeIf(at -> at <= this.app.time);

            for (Player p : Bukkit.getOnlinePlayers()) {
                this.seek(p, false);
            }
        }

        if (this.app.time % 200L == 0L) {
            this.saveAsync();
        }
    }

    void close() {
        for (Companion c : this.app.pets.values()) {
            if (c.wolf.isValid()) {
                this.note(c.wolf);
            }
        }

        for (Roster.Region r : this.tickets.keySet()) {
            this.release(r);
        }

        this.writer.shutdown();

        try {
            this.writer.awaitTermination(2L, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }

        this.flush();
    }

    /** Height is kept per 16-block section so that ordinary walking does not rewrite the file. */
    record Entry(UUID owner, Roster.Region region, boolean follows, int section, String name) {
        static final int UNKNOWN = Integer.MIN_VALUE;

        Entry(UUID owner, Roster.Region region, boolean follows) {
            this(owner, region, follows, UNKNOWN, "");
        }

        String encode(UUID wolf) {
            String row = wolf + " " + this.owner + " " + this.region.world + " " + this.region.x + " " + this.region.z + " " + this.follows;
            return this.section == UNKNOWN
                ? row
                : row + " " + this.section + " =" + Base64.getUrlEncoder().withoutPadding().encodeToString(this.name.getBytes(StandardCharsets.UTF_8));
        }

        /** Rows written before 3.39.0 have six fields. */
        static Map.Entry<UUID, Roster.Entry> decode(String line) {
            String[] a = line.split(" ");
            if ((a.length == 6 || a.length == 8 && a[7].startsWith("=")) && (a[5].equals("true") || a[5].equals("false"))) {
                return Map.entry(
                    UUID.fromString(a[0]),
                    new Roster.Entry(
                        UUID.fromString(a[1]),
                        new Roster.Region(UUID.fromString(a[2]), Integer.parseInt(a[3]), Integer.parseInt(a[4])),
                        Boolean.parseBoolean(a[5]),
                        a.length == 6 ? UNKNOWN : Integer.parseInt(a[6]),
                        a.length == 6 ? "" : new String(Base64.getUrlDecoder().decode(a[7].substring(1)), StandardCharsets.UTF_8)
                    )
                );
            }

            throw new IllegalArgumentException();
        }
    }

    record Ready(Roster.Region region, Chunk chunk, Throwable error) {
    }

    record Region(UUID world, int x, int z) {
    }
}
