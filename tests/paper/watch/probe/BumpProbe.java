package probe;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

/** Diagnostic alongside SeatProbe. Differentiate the outward impulse from
 * where a standing, freely moving wolf happens to be nine ticks later.
 * The separate seated trial leaves positions and momentum alone, and
 * alternates ordinary and sneaking attacks at the same seat. */
public final class BumpProbe extends JavaPlugin implements Listener {
    private static final boolean SEATED = "seat".equals(System.getProperty("temper"));
    private static final int Y = 101, ROUNDS = 12, LANES = 8, STEP = SEATED ? 335 : 80;
    private final List<Lane> lanes = new ArrayList<>();
    private int tick;
    private World world;

    private static final class Lane {
        final int id;
        final Location start;
        Fake owner;
        Wolf wolf;
        boolean reset, sneak;
        Location from;
        int contacts, cancelled;
        StringBuilder samples;

        Lane(int id, Location start) {
            this.id = id;
            this.start = start;
        }
    }

    @Override public void onEnable() {
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getScheduler().runTaskTimer(this, this::step, 60, 1);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void observed(EntityDamageByEntityEvent e) {
        for (Lane lane : lanes) if (e.getEntity() == lane.wolf && e.getDamager() == lane.owner.bukkit) {
            lane.contacts++;
            if (e.isCancelled()) lane.cancelled++;
        }
    }

    private void step() {
        try {
            int round = tick / STEP;
            int t = tick++ % STEP + 1;
            if (t == 1 && round == 0) {
                world = Bukkit.getWorlds().getFirst();
                for (int i = 0; i < LANES; i++) build(i);
            }
            for (Lane a : lanes) {
                if (t == 1) spawn(a, round);
                a.owner.tick();
                if (!SEATED && t == 59) {
                    if (!a.wolf.teleport(a.start)) throw new AssertionError("position");
                    if (a.reset) {
                        a.wolf.getPathfinder().stopPathfinding();
                        a.wolf.setVelocity(new Vector());
                    }
                }
                if (t == 60) hit(a);
                if (t > 60 && t <= 72) record(a);
                if (SEATED && (t == 125 || t == 330)) record(a);
                if (t == (SEATED ? 330 : 73)) {
                    // An owner who crouches explicitly opts out of friendly-fire
                    // protection. At ordinary strength bare hands deal one HP.
                    int finalLoss = mm(40 - a.wolf.getHealth());
                    if (!a.wolf.isValid() || a.wolf.isSitting() != SEATED || a.wolf.isDead()
                            || !a.sneak && finalLoss != 0)
                        throw new AssertionError("round=" + round + " lane=" + a.id + " valid=" + a.wolf.isValid()
                                + " sitting=" + a.wolf.isSitting() + " loss=" + finalLoss);
                    if (SEATED) a.samples.append(' ').append(finalLoss);
                    getLogger().info("PROBE ok "+round+"_"+a.id+": "+a.samples);
                    a.wolf.remove();
                    a.wolf = null;
                }
            }
            if (tick == ROUNDS * STEP) {
                getLogger().info("PROBE done");
                Bukkit.shutdown();
            }
        } catch (Throwable err) {
            getLogger().log(java.util.logging.Level.SEVERE, "PROBE FAIL", err);
            Bukkit.shutdown();
        }
    }

    private void build(int id) throws Exception {
        int z = (id + 1) * 16;
        for (int x = -1; x <= 1; x++) world.getChunkAt(x, z >> 4).addPluginChunkTicket(this);
        for (int x = -6; x <= 12; x++) for (int k = z - 6; k <= z + 6; k++) for (int y = Y - 5; y <= Y + 4; y++) {
            boolean wall = x == -6 || x == 12 || k == z - 6 || k == z + 6;
            world.getBlockAt(x, y, k).setType(y < Y || wall ? Material.STONE : Material.AIR, false);
        }
        Lane a = new Lane(id, new Location(world, .5, Y, z + .5, 90, 0));
        a.owner = new Fake(new UUID(9, z + 1), "Tap"+id, world, -1.5, Y, z + .5);
        lanes.add(a);
    }

    private void spawn(Lane a, int round) {
        boolean alternate = ((round + a.id) & 1) != 0;
        a.reset = !SEATED && alternate;
        a.sneak = SEATED && alternate;
        a.contacts = a.cancelled = 0;
        a.wolf = world.spawn(a.start, Wolf.class, w -> {
            w.setAdult();
            w.setTamed(true);
            w.setOwner(a.owner.bukkit);
            w.getAttribute(Attribute.MAX_HEALTH).setBaseValue(40);
            w.setHealth(40);
            w.setSitting(SEATED);
        });
    }

    private static int mm(double v) {
        return Math.toIntExact(Math.round(v * 1000));
    }

    private void hit(Lane a) throws Exception {
        a.from = a.wolf.getLocation();
        var at = a.from;
        var dir = at.clone().subtract(a.owner.bukkit.getLocation()).toVector().setY(0).normalize();
        a.owner.look(at.clone().add(0, .4, 0));
        Vector v = a.wolf.getVelocity();
        boolean route = a.wolf.getPathfinder().hasPath();
        boolean grounded = a.wolf.isOnGround();
        if (a.wolf.getHealth() != 40) throw new AssertionError("unexpected health before hit");
        if (a.sneak) a.owner.bukkit.setSneaking(true);
        try {
            a.owner.bukkit.attack(a.wolf);
        } finally {
            if (a.sneak) a.owner.bukkit.setSneaking(false);
        }
        Vector after = a.wolf.getVelocity();
        a.samples = new StringBuilder(String.format(Locale.ROOT, "%d %d %d %d %d %d %d %d %d %d %d %d",
                a.reset?1:0, a.contacts, route?1:0, grounded?1:0, mm(at.getX()-a.start.getX()), mm(at.getZ()-a.start.getZ()),
                mm(v.getX()), mm(v.getZ()), mm(after.getX()), mm(after.getZ()), mm(v.dot(dir)), mm(after.dot(dir))));
        if (SEATED) a.samples.append(a.sneak ? " 1" : " 0").append(' ').append(a.cancelled)
                .append(' ').append(mm(40 - a.wolf.getHealth()));
    }

    private void record(Lane a) {
        Location p = a.wolf.getLocation();
        a.samples.append(' ').append(mm(p.getX()-a.from.getX())).append(' ').append(mm(p.getZ()-a.from.getZ()));
    }
}
