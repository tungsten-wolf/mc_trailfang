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
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Seated wolves that are hit by their owner. Each has a walled yard of its own. Where the push leaves a wolf is its
 * place from then on, whatever it wears. A push that is not from the owner does not move the place, and neither does
 * one onto magma.
 */
public final class SeatProbe extends JavaPlugin {
    private static final int Y = 101, HIT = 60, SECOND = 85, LANDED = 125, END = 330;
    private final List<Yard> yards = new ArrayList<>();
    private World world;
    private int tick;

    private enum Kind { BARE, RESISTANT, TWICE, SNEAKING, LEDGE, WALL, DIAGONAL, BUILDING, SHOVED, MAGMA, STANDING, CORNER, NOOK, LAVA, SHORE }

    private static final class Yard {
        final Kind kind;
        final double z;
        Wolf wolf;
        Fake owner;
        Location from, landed;

        Yard(Kind kind, double z) {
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
            for (Yard y : this.yards) y.owner.tick();
            if (this.tick == HIT - 1) for (Yard y : this.yards) if (y.kind == Kind.STANDING) y.wolf.teleport(new Location(this.world, .5, Y, y.z, 90, 0));
            if (this.tick == HIT) for (Yard y : this.yards) this.hit(y);
            if (this.tick == SECOND) for (Yard y : this.yards) if (y.kind == Kind.TWICE) this.hit(y);
            // A standing wolf sets out again soon after.
            for (Yard y : this.yards) if (this.tick == (y.kind == Kind.STANDING ? HIT + 9 : LANDED)) y.landed = y.wolf.getLocation();
            if (this.tick == END) this.report();
        } catch (Exception e) {
            this.getLogger().log(java.util.logging.Level.SEVERE, "PROBE FAIL", e);
            Bukkit.shutdown();
        }
    }

    private void build(Kind kind) throws Exception {
        int z = this.yards.size() * 16;
        for (int x = -1; x <= 1; x++) this.world.getChunkAt(x, z >> 4).addPluginChunkTicket(this);
        for (int x = -6; x <= 12; x++) for (int k = z - 6; k <= z + 6; k++) for (int y = Y - 5; y <= Y + 4; y++) {
            boolean rim = x == -6 || x == 12 || k == z - 6 || k == z + 6;
            Material m = y < Y || rim ? Material.STONE : Material.AIR;
            if (kind == Kind.LEDGE && x >= 1 && !rim && y >= Y - 2) m = Material.AIR;
            if (kind == Kind.WALL && x == 1 && y <= Y + 1) m = Material.STONE;
            if (kind == Kind.MAGMA && x >= 1 && !rim && y == Y - 1) m = Material.MAGMA_BLOCK;
            // Out of a corner, into one, and a pool two steps behind the wolf.
            if (kind == Kind.CORNER && y < Y + 2 && y >= Y && (x == -3 || k == z + 1)) m = Material.STONE;
            if (kind == Kind.NOOK && y < Y + 2 && y >= Y && (x == 3 || k == z + 1)) m = Material.STONE;
            if (kind == Kind.LAVA && x >= 2 && !rim && y == Y - 1) m = Material.LAVA;
            // Pushed next to it, not into it.
            if (kind == Kind.SHORE && x >= 3 && !rim && y == Y - 1) m = Material.LAVA;
            this.world.getBlockAt(x, y, k).setType(m, false);
        }
        Yard y = new Yard(kind, z + .5);
        y.owner = new Fake(new UUID(9, z + 1), "Owner" + this.yards.size(), this.world, kind == Kind.CORNER ? .2 : -1.5, Y, y.z + (kind == Kind.DIAGONAL ? 1.2 : 0));
        y.wolf = this.world.spawn(new Location(this.world, kind == Kind.CORNER ? -1.5 : .5, Y, y.z, 90, 0), Wolf.class, w -> {
            w.setAdult();
            w.setTamed(true);
            w.setOwner(y.owner.bukkit);
            w.getAttribute(Attribute.MAX_HEALTH).setBaseValue(40);
            w.setHealth(40);
            w.setSitting(kind != Kind.STANDING);
            if (kind == Kind.RESISTANT) w.getAttribute(Attribute.KNOCKBACK_RESISTANCE).setBaseValue(.6);
        });
        this.yards.add(y);
    }

    private void hit(Yard y) throws Exception {
        Player p = y.owner.bukkit;
        Location at = y.wolf.getLocation();
        if (y.from == null) y.from = at;
        if (y.kind == Kind.SHOVED) {
            y.wolf.knockback(.38, -1, 0);
            return;
        }
        y.owner.look(at.clone().add(0, .4, 0));
        if (y.kind == Kind.SNEAKING) p.setSneaking(true);
        if (y.kind == Kind.BUILDING) {
            p.getInventory().setItemInMainHand(new ItemStack(Material.STONE_PICKAXE));
            var b = this.world.getBlockAt(-3, Y, at.getBlockZ());
            new BlockPlaceEvent(b, b.getState(), b.getRelative(0, -1, 0), new ItemStack(Material.STONE), p, true, EquipmentSlot.HAND).callEvent();
        }
        p.attack(y.wolf);
        p.setSneaking(false);
    }

    private void report() {
        for (Yard y : this.yards) {
            Location at = y.wolf.getLocation();
            double out = y.landed.getX() - y.from.getX(), side = Math.abs(y.landed.getZ() - y.from.getZ());
            double drift = Math.hypot(at.getX() - y.landed.getX(), at.getZ() - y.landed.getZ());
            double home = Math.hypot(at.getX() - y.from.getX(), at.getZ() - y.from.getZ());
            boolean seated = y.wolf.isSitting();
            boolean ok = switch (y.kind) {
                case BARE, RESISTANT, SNEAKING, NOOK, BUILDING, SHORE -> seated && out > .7 && side < .3 && drift < .3;
                case TWICE -> seated && out > 1.4 && drift < .3;
                case DIAGONAL -> seated && out > .5 && side > .3 && drift < .3;
                case LEDGE -> seated && out > .5 && at.getY() < Y - 1 && drift < .3;
                case WALL -> seated && Math.abs(out) < .8 && drift < .3;
                // The wall is a step behind it. It goes that step and stays there.
                case CORNER -> seated && out < -.15 && side < .3 && drift < .3;
                case LAVA -> seated && at.getX() < 1.5 && y.wolf.getFireTicks() <= 0;
                case SHOVED -> seated && home < .4;
                case MAGMA -> seated && at.getX() < .8;
                case STANDING -> out > .7;
            };
            this.getLogger().info(String.format(Locale.ROOT, "PROBE %s %s: pushed %.2f, sideways %.2f, then moved %.2f, %.2f from the old seat, y %.1f, %s", ok ? "ok" : "FAIL", y.kind, out, side, drift, home, at.getY(), seated ? "seated" : "standing"));
        }
        this.getLogger().info("PROBE done");
        Bukkit.shutdown();
    }
}
