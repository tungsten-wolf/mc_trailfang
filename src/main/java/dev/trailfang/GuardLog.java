package dev.trailfang;

import io.papermc.paper.event.entity.TameableDeathMessageEvent;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;

/**
 * What happened at a guard post while its owner was away (plugins/TrailFang/guard-log.txt).
 *
 * Vanilla tells an owner about the death of a wolf only while that owner is online. The message
 * that nobody got waits here for the next login. Visitors whom a guard warned or bit wait until the
 * owner comes back to the post, where {@link Telling} makes a wolf growl towards the place. Every
 * event is told once. The names and times stay on the list of /tf wolves for a while.
 */
final class GuardLog implements Listener {
    enum Kind {
        /** A message about the death of a wolf that nobody was there to read. */
        DEATH,
        /** A guard growled at a visitor. */
        WARNED,
        /** A guard bit a visitor, who did not fight. */
        BITTEN,
        /** A visitor hurt a guard. */
        FOUGHT
    }

    /** Someone this close hears and sees it. */
    private static final double NEAR = 32;
    /** The same visitor within ten minutes and this far is still the same event. */
    private static final int SAME = 600;
    private static final double PLACE = 48;
    static final int MOST = 20, LISTED = 8;
    private static final long KEEP = 14 * 86400L;
    /** More growls than this at one return are too many. */
    private static final int GROWLS = 3;
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("MM-dd HH:mm");

    static final class Entry {
        final UUID owner;
        long at;
        Kind kind;
        final UUID world;
        final double x, y, z;
        boolean told;
        /** Wolves lost in the event. */
        int lost;
        /** The visitor, or null for the message about a death. */
        final UUID visitor;
        /** The name of the visitor, or the message as JSON. */
        final String text;

        Entry(UUID owner, long at, Kind kind, UUID world, double x, double y, double z, UUID visitor, String text) {
            this.owner = owner;
            this.at = at;
            this.kind = kind;
            this.world = world;
            this.x = x;
            this.y = y;
            this.z = z;
            this.visitor = visitor;
            this.text = text;
        }

        String encode() {
            return String.join(" ", this.owner.toString(), Long.toString(this.at), this.kind.name(), this.world.toString(),
                Double.toString(Math.round(this.x * 10) / 10.0), Double.toString(Math.round(this.y * 10) / 10.0), Double.toString(Math.round(this.z * 10) / 10.0),
                Boolean.toString(this.told), Integer.toString(this.lost), this.visitor == null ? "-" : this.visitor.toString(),
                "=" + Base64.getUrlEncoder().withoutPadding().encodeToString(this.text.getBytes(StandardCharsets.UTF_8)));
        }

        static Entry decode(String row) {
            String[] a = row.split(" ");
            if (a.length != 11 || !a[10].startsWith("=")) throw new IllegalArgumentException();
            Entry e = new Entry(UUID.fromString(a[0]), Long.parseLong(a[1]), Kind.valueOf(a[2]), UUID.fromString(a[3]),
                Double.parseDouble(a[4]), Double.parseDouble(a[5]), Double.parseDouble(a[6]),
                a[9].equals("-") ? null : UUID.fromString(a[9]), new String(Base64.getUrlDecoder().decode(a[10].substring(1)), StandardCharsets.UTF_8));
            e.told = Boolean.parseBoolean(a[7]);
            e.lost = Integer.parseInt(a[8]);
            return e;
        }

        boolean near(Location at) {
            double dx = at.getX() - this.x, dy = at.getY() - this.y, dz = at.getZ() - this.z;
            return at.getWorld() != null && at.getWorld().getUID().equals(this.world) && dx * dx + dy * dy + dz * dz <= PLACE * PLACE;
        }
    }

    private final TrailFang app;
    private final Path file;
    /** Oldest first. */
    private final Map<UUID, List<Entry>> byOwner = new LinkedHashMap<>();
    /** Owners whose wolves still have something to growl about, with the tick of the last growl and their number. */
    private final Map<UUID, long[]> growls = new HashMap<>();
    /** The wolf whose death the server has just reported itself. */
    private UUID announced;
    private boolean dirty;

    GuardLog(TrailFang app) {
        this(app, app.getDataFolder().toPath().resolve("guard-log.txt"));
    }

    GuardLog(TrailFang app, Path file) {
        this.app = app;
        this.file = file;
        if (!Files.isRegularFile(file)) return;
        try {
            for (String row : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                try {
                    Entry e = Entry.decode(row);
                    this.byOwner.computeIfAbsent(e.owner, k -> new ArrayList<>()).add(e);
                } catch (IllegalArgumentException ex) {
                    if (app != null) app.getLogger().warning("Skipped malformed guard event");
                }
            }
        } catch (IOException ex) {
            if (app != null) app.getLogger().warning("Unable to read guard-log.txt: " + ex.getMessage());
        }
    }

    private static long clock() {
        return System.currentTimeMillis() / 1000;
    }

    private boolean active() {
        return this.app != null && this.app.cfg != null && this.app.cfg.guardReport;
    }

    static boolean away(Player owner, Location at) {
        return owner == null || !owner.isOnline() || owner.getWorld() != at.getWorld() || owner.getLocation().distanceSquared(at) > NEAR * NEAR;
    }

    private static boolean guarding(Companion c) {
        return c.sitHome != null || c.wolf.isSitting();
    }

    // -------------------------------------------------------------- what is written down

    /** A guard growled at someone, bit someone or was hurt by someone. */
    static void met(Companion c, Player p, Kind kind) {
        GuardLog log = c.app == null ? null : c.app.guardLog;
        if (log == null || !log.active() || !guarding(c) || c.ownerId.equals(p.getUniqueId()) || c.app.dummies.isDummy(c.ownerId)
            || TrustList.trusted(c.app, c.ownerId, p.getUniqueId())) return;
        log.met(c.ownerId, p.getUniqueId(), p.getName(), p.getLocation(), kind, away(c.owner(), c.wolf.getLocation()), clock());
    }

    void met(UUID owner, UUID visitor, String name, Location at, Kind kind, boolean away, long now) {
        Entry e = this.current(owner, visitor, at, now);
        if (!away) {
            // The owner has come back in the middle of it and sees for themselves.
            if (e != null) {
                e.told = this.dirty = true;
            }
            return;
        }
        if (e == null) {
            e = new Entry(owner, now, kind, at.getWorld().getUID(), at.getX(), at.getY(), at.getZ(), visitor, name);
            this.add(e);
        } else {
            if (now - e.at >= 5 || kind.compareTo(e.kind) > 0) this.dirty = true;
            if (now - e.at >= 5) e.at = now;
            if (kind.compareTo(e.kind) > 0) e.kind = kind;
        }
    }

    /** The event with this visitor that is still going on, or null. */
    private Entry current(UUID owner, UUID visitor, Location at, long now) {
        for (Entry e : this.byOwner.getOrDefault(owner, List.of()).reversed()) {
            if (!e.told && visitor.equals(e.visitor) && now - e.at <= SAME && e.near(at)) return e;
        }
        return null;
    }

    /** The same for a wolf that fell, burned or blew up in the middle of a fight. */
    private Entry foe(Companion c, Location at, long now) {
        for (UUID foe : c.grudge.foes) {
            Entry e = this.current(c.ownerId, foe, at, now);
            if (e != null) return e;
        }
        return null;
    }

    private void add(Entry e) {
        List<Entry> list = this.byOwner.computeIfAbsent(e.owner, k -> new ArrayList<>());
        list.add(e);
        while (list.size() > MOST) list.removeFirst();
        this.dirty = true;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void announced(TameableDeathMessageEvent event) {
        this.announced = event.getEntity().getUniqueId();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void died(EntityDeathEvent event) {
        if (!(event.getEntity() instanceof Wolf w) || !w.isTamed() || w.getOwnerUniqueId() == null) return;
        boolean said = w.getUniqueId().equals(this.announced);
        this.announced = null;
        UUID owner = w.getOwnerUniqueId();
        if (!this.active() || this.app.dummies.isDummy(owner)) return;
        Location at = w.getLocation();
        long now = clock();
        Companion c = this.app.pet(w);
        Player killer = w.getKiller();
        if (c != null && killer != null) met(c, killer, Kind.FOUGHT);
        Entry fight = killer != null ? this.current(owner, killer.getUniqueId(), at, now) : c == null ? null : this.foe(c, at, now);
        if (fight != null) {
            fight.lost++;
            this.dirty = true;
        }
        if (said || Boolean.FALSE.equals(w.getWorld().getGameRuleValue(GameRules.SHOW_DEATH_MESSAGES))) return;
        Component message = w.getCombatTracker().getDeathMessage();
        Player here = Bukkit.getPlayer(owner);
        if (here != null) {
            here.sendMessage(message);
            return;
        }
        this.add(new Entry(owner, now, Kind.DEATH, w.getWorld().getUID(), at.getX(), at.getY(), at.getZ(), null, GsonComponentSerializer.gson().serialize(message)));
    }

    // -------------------------------------------------------------- how the owner learns of it

    @EventHandler
    public void join(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        if (this.active() && this.byOwner.containsKey(p.getUniqueId())) {
            AiTimer.later(this.app, 20, () -> this.deaths(p));
        }
    }

    private void deaths(Player p) {
        if (!p.isOnline()) return;
        for (Entry e : this.byOwner.getOrDefault(p.getUniqueId(), List.of())) {
            if (e.kind != Kind.DEATH || e.told) continue;
            p.sendMessage(message(e));
            e.told = this.dirty = true;
        }
    }

    private static Component message(Entry e) {
        try {
            return GsonComponentSerializer.gson().deserialize(e.text);
        } catch (RuntimeException ex) {
            return Component.text(e.text);
        }
    }

    /** Whether a wolf at this place has something to tell. Asked by every guard, so the answer is mostly a quick no. */
    boolean waiting(UUID owner, Location at, long tick) {
        List<Entry> list = this.byOwner.get(owner);
        if (list == null || !this.active()) return false;
        long[] last = this.growls.get(owner);
        if (last != null && tick - last[0] < Telling.LENGTH + 30) return false;
        for (Entry e : list) if (!e.told && e.visitor != null && e.near(at)) return true;
        return false;
    }

    /** The latest event near this place that nobody has told the owner about. From now on it counts as told. */
    Entry tell(UUID owner, Location at, long tick) {
        long[] last = this.growls.computeIfAbsent(owner, k -> new long[] {-1000, 0});
        if (tick - last[0] > 600) last[1] = 0;
        Entry best = null;
        for (Entry e : this.byOwner.getOrDefault(owner, List.of())) {
            if (e.told || e.visitor == null || !e.near(at)) continue;
            if (last[1] >= GROWLS) e.told = true;
            else best = e;
        }
        this.dirty = true;
        if (best == null) return null;
        best.told = true;
        last[0] = tick;
        last[1]++;
        return best;
    }

    /** For /tf wolves. Whoever reads the list needs no wolf to point it out any more. */
    List<Component> read(UUID owner) {
        List<Component> lines = new ArrayList<>();
        List<Entry> list = this.active() ? this.byOwner.getOrDefault(owner, List.of()) : List.of();
        long now = clock();
        for (Entry e : list.reversed()) {
            if (lines.size() >= LISTED || now - e.at > KEEP) break;
            lines.add(line(e, now));
        }
        for (Entry e : list) if (!e.told) e.told = this.dirty = true;
        return lines;
    }

    static Component line(Entry e, long now) {
        World world = Bukkit.getServer() == null ? null : Bukkit.getWorld(e.world);
        String time = CLOCK.format(Instant.ofEpochSecond(e.at).atZone(ZoneId.systemDefault())) + " (" + ago(now - e.at) + ") ";
        String place = " · " + (world == null ? "?" : world.getName()) + String.format(" (%d, %d, %d)", (int) Math.floor(e.x), (int) Math.floor(e.y), (int) Math.floor(e.z));
        if (e.kind == Kind.DEATH) return Component.text(time, NamedTextColor.GRAY).append(message(e)).append(Component.text(place));
        String what = switch (e.kind) {
            case WARNED -> LocaleText.msg("늑대가 경고함", "warned by a wolf");
            case BITTEN -> LocaleText.msg("늑대가 묾", "bitten by a wolf");
            default -> LocaleText.msg("늑대와 싸움", "fought the wolves");
        };
        if (e.lost > 0) what += LocaleText.msg(", 늑대 " + e.lost + "마리 죽음", ", wolves lost: " + e.lost);
        return Component.text(time + e.text + ": " + what + place, e.kind == Kind.FOUGHT ? NamedTextColor.RED : NamedTextColor.YELLOW);
    }

    static String ago(long seconds) {
        long minutes = Math.max(0, seconds) / 60;
        if (minutes < 1) return LocaleText.msg("방금", "just now");
        if (minutes < 60) return LocaleText.msg(minutes + "분 전", minutes + " min ago");
        if (minutes < 1440) return LocaleText.msg(minutes / 60 + "시간 전", minutes / 60 + " h ago");
        return LocaleText.msg(minutes / 1440 + "일 전", minutes / 1440 + " d ago");
    }

    // -------------------------------------------------------------- the file

    void tick(long tick) {
        if (tick % 100 != 0) return;
        if (tick % 12000 == 0) {
            long now = clock();
            for (List<Entry> list : this.byOwner.values()) this.dirty |= list.removeIf(e -> now - e.at > KEEP);
            this.byOwner.values().removeIf(List::isEmpty);
            this.growls.values().removeIf(last -> tick - last[0] > 600);
        }
        this.save();
    }

    void save() {
        if (!this.dirty || this.file == null) return;
        this.dirty = false;
        List<String> rows = new ArrayList<>();
        for (List<Entry> list : this.byOwner.values()) for (Entry e : list) rows.add(e.encode());
        Path part = this.file.resolveSibling("guard-log.tmp");
        try {
            Files.createDirectories(this.file.getParent());
            Files.write(part, rows, StandardCharsets.UTF_8);
            try {
                Files.move(part, this.file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(part, this.file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            if (this.app != null) this.app.getLogger().warning("Unable to save guard-log.txt: " + ex.getMessage());
        }
    }
}
