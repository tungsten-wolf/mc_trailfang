package dev.trailfang;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;

/** Only an owner's explicit request can move a seated wolf. Hold one recorded
 * chunk at a time per owner, using the same bounded tickets as post recovery. */
final class SeatRecall {
    private static final int TIMEOUT = 200;
    private static final int TICKET_WAIT = 600;
    private final TrailFang app;
    private final LinkedHashMap<UUID, Request> requests = new LinkedHashMap<>();

    SeatRecall(TrailFang app) {
        this.app = app;
    }

    private record Seat(UUID id, Roster.Region source) {}

    private static final class Request {
        final UUID owner;
        final UUID world;
        final ArrayDeque<Seat> seats = new ArrayDeque<>();
        int arrived;
        int total;
        long queueLimit;
        long until;

        Request(Player p) {
            owner = p.getUniqueId();
            world = p.getWorld().getUID();
        }
    }

    static String code(UUID id) {
        return id.toString().substring(0, 8);
    }

    static boolean candidate(Roster.Entry entry) {
        return !entry.follows() && !entry.away();
    }

    static boolean matches(String token, UUID wolf) {
        return code(wolf).equalsIgnoreCase(token) || wolf.toString().equalsIgnoreCase(token);
    }

    List<String> choices(Player p) {
        if (requests.containsKey(p.getUniqueId())) return List.of("cancel");
        if (app.cfg.wildChunks == 0) return List.of();
        List<String> result = new ArrayList<>();
        result.add("all");
        app.roster.ownedEntries(p.getUniqueId()).forEach((id, entry) -> {
            if (candidate(entry) && Bukkit.getEntity(id) == null) result.add(code(id));
        });
        return result;
    }

    private static void tell(Player p, String ko, String en, NamedTextColor color) {
        p.sendMessage(Component.text(LocaleText.msg(ko, en), color));
    }

    private static boolean ready(Player p) {
        return p != null && p.isOnline() && !p.isDead() && p.getGameMode() != GameMode.SPECTATOR
            && !p.isGliding() && !p.isFlying() && !p.isInLava();
    }

    void start(Player p, String token) {
        if ("cancel".equalsIgnoreCase(token)) {
            boolean stopped = stop(p.getUniqueId());
            tell(p, stopped ? "남은 호출을 취소했습니다." : "진행 중인 호출이 없습니다.",
                    stopped ? "Cancelled the remaining recalls." : "No recalls in progress.", NamedTextColor.YELLOW);
            return;
        }
        if (!ready(p) || WingLanding.waiting(p, app.time)) {
            tell(p, "안전하게 착지한 뒤 불러 주세요.", "Land safely before calling your wolves.", NamedTextColor.YELLOW);
            return;
        }
        if (app.cfg.wildChunks == 0) {
            tell(p, "서버의 청크 불러오기 한도가 0입니다.", "The server's chunk ticket limit is zero.", NamedTextColor.YELLOW);
            return;
        }
        UUID owner = p.getUniqueId();
        if (requests.containsKey(owner)) {
            tell(p, "이미 부르고 있습니다. /tf recall cancel 로 중단할 수 있습니다.",
                    "A recall is in progress. Use /tf recall cancel to stop it.", NamedTextColor.YELLOW);
            return;
        }
        Request job = new Request(p);
        boolean all = "all".equalsIgnoreCase(token);
        app.roster.ownedEntries(owner).forEach((id, entry) -> {
            if (candidate(entry) && (all || matches(token, id)) && Bukkit.getEntity(id) == null)
                job.seats.addLast(new Seat(id, entry.region()));
        });
        int n = job.seats.size();
        if (n == 0) {
            tell(p, "부를 수 있는 언로드된 늑대가 없습니다. /tf wolves 에서 다시 확인하세요.",
                    "No matching unloaded wolf. Check /tf wolves.", NamedTextColor.YELLOW);
        } else if (!all && n > 1) {
            tell(p, "번호가 겹칩니다. /tf wolves 에서 한 마리를 클릭하세요.",
                    "Ambiguous ID. Click a wolf in /tf wolves.", NamedTextColor.YELLOW);
        } else {
            job.total = n;
            requests.put(owner, job);
            tell(p, "앉아 있는 늑대를 확인합니다. 대상 " + n + "마리",
                    "Checking " + n + " recorded wolf(s) for a sitting order.", NamedTextColor.AQUA);
        }
    }

    boolean stop(UUID owner) {
        Request request = requests.remove(owner);
        if (request == null) return false;
        app.wild.chunks.release(request);
        return true;
    }

    void close() {
        for (UUID id : List.copyOf(requests.keySet())) stop(id);
    }

    private void finish(Request job, Player p) {
        if (requests.get(job.owner) != job || !stop(job.owner) || p == null || !p.isOnline()) return;
        int skipped = job.total - job.arrived;
        tell(p, "호출 완료 · 도착 " + job.arrived + "마리 · 건너뜀 " + skipped + "마리",
                "Recall complete · arrived " + job.arrived + " · skipped " + skipped,
                skipped == 0 ? NamedTextColor.GREEN : NamedTextColor.YELLOW);
    }

    void tick(Map<UUID, Roster.Entry> index) {
        if (requests.isEmpty() || (app.time & 1) != 0) return;
        // A teleport can trigger ownership, roster and player events.
        for (Request job : List.copyOf(requests.values())) {
            if (requests.get(job.owner) != job) continue;
            Player p = Bukkit.getPlayer(job.owner);
            if (app.cfg.wildChunks == 0 || !ready(p) || !job.world.equals(p.getWorld().getUID())
                    || WingLanding.waiting(p, app.time)) {
                finish(job, p);
                continue;
            }
            Seat seat = job.seats.getFirst();
            Roster.Entry e = index.get(seat.id);
            if (job.queueLimit == 0) job.queueLimit = app.time + TICKET_WAIT;
            Result result = Result.SKIP;
            try {
                result = resolve(job, seat, e, p);
            } finally {
                if (result != Result.WAIT) {
                    if (result == Result.ARRIVED) job.arrived++;
                    job.seats.removeFirst();
                    app.wild.chunks.release(job);
                    job.queueLimit = job.until = 0;
                    if (result == Result.BUSY && requests.get(job.owner) == job) {
                        tell(p, "청크 불러오기 한도가 가득 찼습니다. 잠시 후 다시 불러 주세요.",
                                "The chunk ticket limit is full. Try calling again later.", NamedTextColor.YELLOW);
                        finish(job, p);
                    } else if (job.seats.isEmpty()) finish(job, p);
                    // Rotate only the original request. A listener may already
                    // have cancelled or replaced it during the teleport.
                    else if (requests.get(job.owner) == job) requests.putLast(job.owner, job);
                }
            }
        }
    }

    private enum Result { WAIT, ARRIVED, SKIP, BUSY }

    private Result resolve(Request job, Seat seat, Roster.Entry e, Player p) {
        if ((job.until != 0 && app.time >= job.until) || e == null || !candidate(e) || !e.owner().equals(job.owner)
                || !e.region().equals(seat.source)) return Result.SKIP;
        var source = Bukkit.getWorld(seat.source.world());
        if (source == null) return Result.SKIP;
        var chunks = app.wild.chunks;
        // Waiting for another patrol's ticket is not a failed lookup.
        // Give the wolf its own lookup budget only once a slot is reserved.
        if (!chunks.hold(job, seat.source)) return app.time < job.queueLimit ? Result.WAIT : Result.BUSY;
        if (job.until == 0) job.until = app.time + TIMEOUT;
        if (!chunks.holds(seat.source)) return Result.WAIT;
        if (!(source.getEntity(seat.id) instanceof Wolf wolf) || !wolf.isValid()) return Result.WAIT;
        if (!job.owner.equals(wolf.getOwnerUniqueId()) || !seat.source.equals(WildChunks.region(wolf.getLocation())))
            return Result.SKIP;
        Companion c = app.track(wolf);
        return c != null && requests.get(job.owner) == job && ready(p)
                && job.world.equals(p.getWorld().getUID()) && c.callFromSeat(p) ? Result.ARRIVED : Result.SKIP;
    }
}
