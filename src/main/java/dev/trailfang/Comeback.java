package dev.trailfang;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;

/**
 * An opponent whom the pack kills and who is back in the same fight a little later, again and again. Its death wins
 * nothing, and each round costs the pack blood that does not come back with a bed. The households remember this apart
 * from their grudges, because a grudge ends with the death of the opponent.
 */
final class Comeback implements Listener {
    /** A fight goes on after a death if the opponent is back within this time, and it is forgotten after a rest. */
    static final int BACK = 3600, REST = 6000;
    /** Killed while the pack was still at it. */
    private static final int FIGHT = 200;
    /** A bed this close was put there for the fight. */
    static final double NEAR = 64;
    private static final int KEPT = 512;

    static final class Record {
        private long died = -1, last = -REST;
        private int returns;
        private boolean bed;

        /** Only a death in the middle of the fight counts. */
        void died(long now, boolean near) {
            if (this.died >= 0 || now - this.last > FIGHT) return;
            this.died = this.last = now;
            this.bed = near;
        }

        void fights(long now) {
            if (this.died >= 0 && now > this.died) {
                this.returns = now - this.died <= BACK ? this.returns + 1 : 0;
                this.died = -1;
            } else if (now - this.last > REST) this.returns = 0;
            this.last = now;
        }

        /** With a bed next to the fight the first return says enough. */
        boolean stubborn() {
            return this.returns >= (this.bed ? 1 : 2);
        }
    }

    private record Key(UUID player, UUID owner) {}

    private static final Map<Key, Record> records = new HashMap<>();
    private final TrailFang app;

    Comeback(TrailFang app) {
        this.app = app;
        clear();
    }

    static void clear() {
        records.clear();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void died(PlayerDeathEvent e) {
        // The pack itself has forgotten this opponent by now. Its fights are remembered here.
        if (records.isEmpty()) return;
        Player p = e.getEntity();
        long now = this.app.time;
        Location bed = p.getRespawnLocation(false), here = p.getLocation();
        boolean near = bed != null && bed.getWorld() == here.getWorld() && bed.distanceSquared(here) <= NEAR * NEAR;
        records.forEach((key, record) -> {
            if (key.player.equals(p.getUniqueId())) record.died(now, near);
        });
    }

    /** Read without counting a remote sighting as a new fight. */
    static boolean repeated(UUID player, UUID owner, long now) {
        Record r = records.get(new Key(player, owner));
        return r != null && now - r.last <= REST && r.stubborn();
    }

    /** Called while this household fights this opponent. */
    static boolean stubborn(UUID player, UUID owner, long now) {
        Key key = new Key(player, owner);
        if (records.size() >= KEPT && !records.containsKey(key)) records.values().removeIf(r -> now - r.last > REST);
        Record r = records.computeIfAbsent(key, k -> new Record());
        r.fights(now);
        return r.stubborn();
    }
}
