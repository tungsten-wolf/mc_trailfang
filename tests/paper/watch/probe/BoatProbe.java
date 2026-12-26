package probe;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.world.InteractionHand;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Wolf;
import org.bukkit.event.entity.EntityTameEvent;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Wolves and boats. An empty boat is put on top of a wolf, which is how the game loads an animal. Only the wild wolf
 * may be aboard afterwards. ABOARD is a wolf that already sat in a boat before it was tamed: its owner's click frees
 * the seat. SAIL is an owner who rows down a channel while the wolf has to keep up without a seat.
 */
public final class BoatProbe extends JavaPlugin {
    private static final int Y = 101, LOAD = 60, CLICK = 100, LAND = 330, END = 520, FAR = 70;
    private final List<Scene> scenes = new ArrayList<>();
    private World world;
    private int tick;

    private enum Kind { STANDING, SEATED, CHEST, RAFT, WILD, CART, ABOARD, SAIL }

    private static final class Scene {
        final Kind kind;
        final double z;
        Wolf wolf;
        Fake owner;
        Entity vehicle;
        boolean rode, ownerRode;
        double farthest;

        Scene(Kind kind, double z) {
            this.kind = kind;
            this.z = z;
        }
    }

    @Override public void onEnable() { Bukkit.getScheduler().runTaskTimer(this, this::step, 60, 1); }

    private void step() {
        try {
            this.tick++;
            if (this.tick == 1) {
                this.world = Bukkit.getWorlds().getFirst();
                for (Kind kind : Kind.values()) this.build(kind);
            }
            for (Scene s : this.scenes) {
                s.owner.tick();
                if (this.tick == LOAD) this.load(s);
                if (this.tick > LOAD && s.wolf.isInsideVehicle()) s.rode = true;
                if (s.kind == Kind.ABOARD && this.tick == CLICK - 10) {
                    s.wolf.setTamed(true);
                    s.wolf.setOwner(s.owner.bukkit);
                    new EntityTameEvent(s.wolf, s.owner.bukkit).callEvent();
                }
                if (s.kind == Kind.ABOARD && this.tick == CLICK) {
                    s.owner.look(s.vehicle.getLocation());
                    s.owner.click(s.vehicle, InteractionHand.MAIN_HAND);
                }
                if (s.kind == Kind.SAIL && this.tick > LOAD) this.sail(s);
            }
            if (this.tick == END) this.report();
        } catch (Exception e) {
            this.getLogger().log(java.util.logging.Level.SEVERE, "PROBE FAIL", e);
            Bukkit.shutdown();
        }
    }

    private void build(Kind kind) throws Exception {
        int z = this.scenes.size() * 24, end = kind == Kind.SAIL ? FAR + 12 : 12;
        for (int x = -1; x <= end >> 4; x++) this.world.getChunkAt(x, z >> 4).addPluginChunkTicket(this);
        for (int x = -8; x <= end; x++) for (int k = z - 7; k <= z + 7; k++) for (int y = Y - 5; y <= Y + 4; y++) {
            boolean rim = x == -8 || x == end || k == z - 7 || k == z + 7;
            boolean water = kind == Kind.SAIL && x > 3 && x < FAR && !rim && y < Y && y > Y - 5;
            this.world.getBlockAt(x, y, k).setType(water ? Material.WATER : y < Y || rim ? Material.STONE : Material.AIR, false);
        }
        Scene s = new Scene(kind, z + .5);
        s.owner = new Fake(new UUID(8, z + 1), "Sailor" + this.scenes.size(), this.world, -1.5, Y, s.z);
        s.wolf = this.world.spawn(new Location(this.world, .5, Y, s.z, 90, 0), Wolf.class, w -> {
            w.setAdult();
            if (kind != Kind.WILD && kind != Kind.ABOARD) {
                w.setTamed(true);
                w.setOwner(s.owner.bukkit);
                w.setSitting(kind != Kind.STANDING && kind != Kind.SAIL);
            }
        });
        this.scenes.add(s);
    }

    private void load(Scene s) {
        EntityType type = switch (s.kind) {
            case CHEST -> EntityType.OAK_CHEST_BOAT;
            case RAFT -> EntityType.BAMBOO_RAFT;
            case CART -> EntityType.MINECART;
            default -> EntityType.OAK_BOAT;
        };
        Location at = s.kind == Kind.SAIL ? new Location(this.world, 5, Y, s.z, -90, 0) : s.wolf.getLocation();
        s.vehicle = this.world.spawnEntity(at, type);
        if (s.kind == Kind.SAIL) s.vehicle.addPassenger(s.owner.bukkit);
        // A cart only scoops animals up while it rolls. The owner's own hand is close enough here.
        if (s.kind == Kind.CART) s.vehicle.addPassenger(s.wolf);
    }

    /** Eight blocks a second, the speed of a rowed boat. The server leaves a boat with a player in it to the client. */
    private void sail(Scene s) throws Exception {
        if (this.tick < LAND) {
            s.ownerRode |= s.owner.bukkit.getVehicle() == s.vehicle;
            double x = Math.min(FAR - 1.5, 5 + (this.tick - LOAD) * .4);
            var boat = (net.minecraft.world.entity.Entity) s.vehicle.getClass().getMethod("getHandle").invoke(s.vehicle);
            boat.setPos(x, Y - .3, s.z);
            s.owner.nms.level().getChunkSource().move(s.owner.nms);
            s.farthest = Math.max(s.farthest, s.wolf.getLocation().distance(s.owner.bukkit.getLocation()));
        } else if (this.tick == LAND) {
            s.owner.bukkit.leaveVehicle();
            s.owner.place(FAR + 3, Y, s.z, true);
        }
    }

    private void report() {
        for (Scene s : this.scenes) {
            boolean aboard = s.wolf.isInsideVehicle();
            double gap = s.wolf.getLocation().distance(s.owner.bukkit.getLocation());
            boolean ok = s.wolf.isValid() && switch (s.kind) {
                case STANDING, SEATED, CHEST, RAFT -> !s.rode;
                case WILD, CART -> aboard;
                case ABOARD -> s.rode && !aboard;
                case SAIL -> s.ownerRode && !s.rode && gap < 12;
            };
            this.getLogger().info(String.format(Locale.ROOT, "PROBE %s %s: rode %s, aboard at the end %s, %.1f from the owner, farthest %.1f, %s",
                ok ? "ok" : "FAIL", s.kind, s.rode, aboard, gap, s.farthest, s.wolf.isSitting() ? "seated" : "standing"));
        }
        this.getLogger().info("PROBE done");
        Bukkit.shutdown();
    }
}
