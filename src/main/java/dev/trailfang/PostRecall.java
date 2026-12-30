package dev.trailfang;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Wolf;
import org.bukkit.persistence.PersistentDataType;

/**
 * Reopen a departed guard's last chunk and its real post. A roster flag is
 * only a request to look. The live wolf, its ownership and its saved seat are
 * checked again before any move. No substitute entity or terrain generation.
 */
final class PostRecall {
    private static final int AT_ONCE = 2;
    private static final int WAIT = 200;
    private static final int RETRIES = 2;
    private final TrailFang app;
    private final Map<UUID, Job> queue = new LinkedHashMap<>();
    private final Map<UUID, Job> active = new LinkedHashMap<>();
    private final Map<UUID, Long> later = new LinkedHashMap<>();

    PostRecall(TrailFang app) {
        this.app = app;
    }

    static boolean far(Location at, Location post, int threshold) {
        return threshold > 0 && post != null && post.getWorld() == at.getWorld()
            && post.distanceSquared(at) >= (double)threshold * threshold;
    }

    static Location post(TrailFang app, Companion c, Wolf w) {
        if (c != null) return c.sitHome;
        return Companion.decodeHome(w.getPersistentDataContainer().get(app.sitHomeKey, PersistentDataType.STRING));
    }

    void request(UUID id, Roster.Entry entry, boolean startup) {
        if (!entry.away() || app.cfg.postRecall == 0 || app.cfg.wildChunks == 0 || active.containsKey(id)
                || later.getOrDefault(id, 0L) > app.time) return;
        queue.put(id, new Job(id, entry, app.time + (startup ? 40 : 6), startup));
    }

    void tick(Map<UUID, Roster.Entry> index) {
        long now = app.time;
        if (now % 200 == 0) later.values().removeIf(t -> t <= now);
        if (now % 5 != 0 || queue.isEmpty() && active.isEmpty()) return;
        var it = queue.values().iterator();
        while (it.hasNext() && active.size() < AT_ONCE) {
            Job job = it.next();
            if (now < job.due) continue;
            it.remove();
            if (!job.current(index) || (job.startup || job.retries > 0) && Bukkit.getEntity(job.id) != null) continue;
            active.put(job.id, job);
            job.due = now + WAIT;
        }
        // Loading entities can synchronously deliver more roster events.
        active.values().removeIf(job -> {
            boolean timeout = now >= job.due;
            if (!timeout && job.current(index) && !job.resolve()) return false;
            if (job.current(index)) {
                later.put(job.id, now + 600);
                // Do not keep chunks open while waiting for a hazard to
                // clear, and never override a cancelled teleport.
                if ((timeout || job.blocked) && job.retries < RETRIES) {
                    job.due = now + WAIT * ++job.retries;
                    job.blocked = false;
                    queue.put(job.id, job);
                }
            }
            app.wild.chunks.release(job);
            return true;
        });
    }

    private final class Job {
        final UUID id;
        final Roster.Entry entry;
        final boolean startup;
        long due;
        int retries;
        boolean blocked;

        Job(UUID id, Roster.Entry entry, long due, boolean startup) {
            this.id = id;
            this.entry = entry;
            this.due = due;
            this.startup = startup;
        }

        boolean current(Map<UUID, Roster.Entry> index) {
            Roster.Entry latest = index.get(id);
            return latest != null && latest.away() && latest.owner().equals(entry.owner())
                && latest.region().equals(entry.region()) && app.cfg.postRecall > 0;
        }

        boolean resolve() {
            var chunks = app.wild.chunks;
            var source = entry.region();
            var world = Bukkit.getWorld(source.world());
            if (world == null || !chunks.hold(this, source) || !world.isChunkLoaded(source.x(), source.z())) return false;
            if (!(world.getEntity(id) instanceof Wolf wolf) || !wolf.isValid()) return false;
            if (!entry.owner().equals(wolf.getOwnerUniqueId()) || wolf.isDead() || !wolf.isTamed()) return true;
            Companion c = app.pet(wolf);
            if (c == null) return false;
            Location post = c.sitHome;
            if (!far(wolf.getLocation(), post, app.cfg.postRecall) || !c.free() || c.paused || c.errand != null
                    || c.exile != null || c.transferring || c.emergencyRescue || c.patrol != null
                    || c.wolf.getTarget() != null || c.motion.airborne() || c.diving.active) return true;
            if (!chunks.hold(this, WildChunks.region(post)) || !Traversal.loaded(post)) return false;
            Location spot = landing(c, post);
            if (spot == null) {
                blocked = true;
                return true;
            }
            c.transferring = true;
            try {
                if (!Landing.transfer(wolf, spot, false)) return true;
            } finally {
                c.transferring = false;
            }
            if (wolf.isValid() && wolf.getWorld() == world && post.equals(c.sitHome)
                    && wolf.getLocation().distanceSquared(spot) < .04) {
                c.motion.reset();
                c.disengage();
                wolf.getPathfinder().stopPathfinding();
                c.sitAlertUntil = app.time;
                c.patrolAfter = app.time + 600;
                if (spot.equals(post)) c.reSitAtHome();
                app.roster.note(wolf);
            }
            return true;
        }
    }

    private static boolean safe(Companion c, Location at) {
        return Landing.platform(at) && !c.hazardAt(at, .65) && !c.wolf.collidesAt(at);
    }

    private static Location landing(Companion c, Location post) {
        if (safe(c, post)) return post;
        Location centre = post.toBlockLocation().add(.5, 0, .5);
        for (int radius=1; radius<=3; radius++) {
            for (int dy : new int[]{0,1,-1}) {
                for (int x=-radius; x<=radius; x++) for (int z=-radius; z<=radius; z++) {
                    if (Math.max(Math.abs(x),Math.abs(z)) != radius) continue;
                    Location at = centre.clone().add(x, dy, z);
                    if (safe(c, at)) return at;
                }
            }
        }
        return null;
    }
}
