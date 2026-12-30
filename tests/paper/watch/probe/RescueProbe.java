package probe;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Husk;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Wolves in trouble. The first group falls into a pit while its owner cannot be reached: it must get out alive to safe
 * ground nearby. LAND is the owner beside the pit, to whom the wolf still goes. The second group burns, and somebody
 * hits it: the owner and a trusted friend put the fire out without hurting or pushing the wolf.
 */
public final class RescueProbe extends JavaPlugin {
    private static final int Y = 101, FALL = 60, END = 700;
    private final List<Scene> scenes = new ArrayList<>();
    private World world;
    private int tick, prepared;
    private final int pairs = Integer.getInteger("rescue.pairs", 0);
    private final boolean missingFloor = pairs > 0 && Boolean.getBoolean("rescue.noRepair");

    private enum Kind {
        LAND, FLYING, AWAY, GUARD, GUARD_AWAY, SNOW, WATER, ROOF, VOID, VOID_AWAY, VOID_GUARD,
        CLICK, SEATED, SNEAK, SPEAR, FRIEND, FOE, STRANGER, COLD, FOE_FAR;
        boolean guard() { return this.name().startsWith("GUARD"); }
        boolean pit() { return this.ordinal() < CLICK.ordinal(); }
        boolean below() { return this.name().startsWith("VOID"); }
    }

    private static final class Scene {
        Kind kind;
        double z, health, moved, far, swingDamage;
        int home = -1, out = -1, died = -1;
        Fake owner, other;
        Wolf wolf;
        LivingEntity foe;
        Location seat;
        float burning;
        boolean lit;
    }

    @Override public void onEnable() { Bukkit.getScheduler().runTaskTimer(this, this::step, 60, 1); }

    private void step() {
        try {
            // Preparing all the chunks in the first tick can trigger Paper's watchdog on a busy host.
            if (this.prepared < (pairs > 0 ? 2 * pairs : Kind.values().length)) {
                this.world = Bukkit.getWorlds().getFirst();
                int cz = 4 * this.prepared++;
                for (int x = -2; x <= 2; x++) for (int k = -2; k <= 2; k++)
                    this.world.getChunkAt(x, cz + k).addPluginChunkTicket(this);
                return;
            }
            this.tick++;
            if (this.tick == 1) {
                if (pairs == 0) {
                    for (Kind kind : Kind.values()) this.build(kind);
                } else {
                    for (int i = 0; i < pairs; i++) {
                        this.build(Kind.GUARD);
                        this.build(Kind.GUARD_AWAY);
                    }
                }
            }
            for (Scene s : this.scenes) {
                if (s.owner != null) s.owner.tick();
                if (s.other != null) s.other.tick();
                if (s.kind.pit()) this.pit(s); else this.burn(s);
            }
            if (this.tick == END) this.report();
        } catch (Throwable e) {
            this.getLogger().log(Level.SEVERE, "PROBE FAIL", e);
            Bukkit.shutdown();
        }
    }

    private void fill(int x1, int x2, int y1, int y2, int z1, int z2, Material m) {
        for (int x = x1; x <= x2; x++) for (int y = y1; y <= y2; y++) for (int z = z1; z <= z2; z++) this.world.getBlockAt(x, y, z).setType(m, false);
    }

    private void build(Kind kind) throws Exception {
        int z = this.scenes.size() * 64;
        Scene s = new Scene();
        s.kind = kind;
        s.z = z + .5;
        this.fill(-14, 14, Y - 6, Y - 1, z - 14, z + 14, Material.STONE);
        this.fill(-14, 14, Y, Y + 12, z - 14, z + 14, Material.AIR);
        if (kind.pit() && !kind.below()) {
            // Four deep: no wolf climbs out of this by itself.
            this.fill(4, 5, Y - 4, Y - 1, z, z + 1, Material.AIR);
            if (kind == Kind.ROOF) this.fill(-14, 14, Y + 2, Y + 2, z - 14, z + 14, Material.STONE);
        }
        s.owner = new Fake(new UUID(12, z + 1), "Owner" + this.scenes.size(), this.world, -1.5, Y, s.z);
        s.wolf = this.world.spawn(new Location(this.world, kind.pit() ? 4 : .5, Y, kind.guard() ? z + 3.5 : s.z, 90, 0), Wolf.class, w -> {
            w.setTamed(true);
            w.setOwner(s.owner.bukkit);
            w.setAdult();
            w.getAttribute(Attribute.MAX_HEALTH).setBaseValue(40);
            w.setHealth(40);
            w.setSitting(kind.guard() || kind == Kind.VOID_GUARD || kind == Kind.SEATED);
        });
        if (kind == Kind.FRIEND || kind == Kind.STRANGER) s.other = new Fake(new UUID(13, z + 1), "Other" + this.scenes.size(), this.world, 2.5, Y, s.z);
        // Without anybody near, Paper lets an unharmed wolf move only once a second.
        if (kind == Kind.GUARD_AWAY) (s.other = new Fake(new UUID(13, z + 1), pairs == 0 ? "Guest" : "Guest" + z, this.world, -13, Y, z - 13)).bukkit.setGameMode(org.bukkit.GameMode.CREATIVE);
        this.scenes.add(s);
    }

    private void pit(Scene s) {
        Wolf w = s.wolf;
        if (this.tick == FALL - 20 && s.kind.name().endsWith("AWAY")) {
            s.owner.leave();
            s.owner = null;
        }
        if (s.owner != null && this.tick >= FALL - 20 && s.kind != Kind.LAND && !s.kind.guard() && s.kind != Kind.VOID_GUARD) {
            s.owner.bukkit.setAllowFlight(true);
            s.owner.bukkit.setFlying(true);
            s.owner.place(-1.5, Y + (s.kind == Kind.VOID ? 60 : 8), s.z, false);
        }
        int z = (int) Math.floor(s.z);
        if (this.tick == FALL) {
            s.seat = w.getLocation();
            if (s.kind.guard()) {
                // The floor opens under its seat.
                this.fill(3, 4, Y - 4, Y - 1, z + 3, z + 4, Material.AIR);
                this.fill(3, 4, Y - 4, Y - 3, z + 3, z + 4, Material.LAVA);
            } else if (s.kind.below()) w.teleport(new Location(this.world, 24, this.world.getMinHeight() - 60, s.z));
            else {
                Material in = s.kind == Kind.SNOW ? Material.POWDER_SNOW : s.kind == Kind.WATER ? Material.WATER : Material.LAVA;
                this.fill(4, 5, Y - 4, s.kind == Kind.WATER ? Y - 2 : Y - 3, z, z + 1, in);
                w.teleport(new Location(this.world, 5, Y - 4, z + 1));
                if (s.kind == Kind.WATER) {
                    this.fill(4, 5, Y - 1, Y - 1, z, z + 1, Material.STONE);
                    w.setRemainingAir(0);
                }
            }
        }
        // The ground is whole again: the guard goes home.
        if (s.kind.guard() && !missingFloor && this.tick == FALL + 150) this.fill(3, 4, Y - 4, Y - 1, z + 3, z + 4, Material.STONE);
        if (this.tick <= FALL || s.died >= 0) return;
        if (!w.isValid() || w.isDead()) { s.died = this.tick - FALL; return; }
        Location at = w.getLocation();
        if (s.kind.guard() && Boolean.getBoolean("rescue.trace") && this.tick <= FALL + 170) this.trace(s, at);
        if (pairs > 0 && this.tick % 10 == 0 && s.home < 0) this.post(s, at);
        if (s.home < 0 && s.kind.guard() && this.tick > FALL + 150 && w.isSitting()) {
            if (!missingFloor && at.distance(s.seat) < 1.2) s.home = this.tick - FALL;
            if (missingFloor && at.distance(s.seat) <= 6 && w.getFireTicks() <= 0 && w.isOnGround()
                    && !w.isInLava() && at.getBlock().getRelative(0, -1, 0).getType() == Material.STONE) {
                s.home = this.tick - FALL;
                getLogger().info("PIT_REPLACEMENT " + this.scenes.indexOf(s) + " " + s.home + " " + at.distance(s.seat));
            }
        }
        if (s.out < 0 && this.tick > FALL + 5 && at.getY() >= Y - .1 && at.getY() < Y + 5) {
            s.out = this.tick - FALL;
            s.far = Math.hypot(at.getX() - s.seat.getX(), at.getZ() - s.seat.getZ());
        }
        w.setFireTicks(Math.min(w.getFireTicks(), 20));
    }

    // Read the existing counters only. A bob above the surface is easy to miss in the summary.
    private static Object read(Object owner, String key) throws ReflectiveOperationException {
        var f = owner.getClass().getDeclaredField(key);
        f.setAccessible(true);
        return f.get(owner);
    }

    private void post(Scene s, Location at) {
        try {
            var app = Bukkit.getPluginManager().getPlugin("TrailFang");
            var pet = app.getClass().getDeclaredMethod("pet", Wolf.class);
            pet.setAccessible(true);
            Object c = pet.invoke(app, s.wolf);
            var seat = (Location) read(c, "sitHome");
            String home = seat == null ? "-" : String.format(Locale.ROOT, "%.2f/%.2f/%.2f",
                    seat.getX(), seat.getY()-Y, seat.getZ()-s.z);
            this.getLogger().info(String.format(Locale.ROOT,
                    "PIT_BACK %d %d %.2f %.2f %.2f %b %b %s %s %b %b %b %b %s",
                    this.scenes.indexOf(s), this.tick-FALL, at.getX(), at.getY()-Y, at.getZ()-s.z,
                    s.wolf.isSitting(), s.wolf.getPathfinder().hasPath(), home, read(c, "sitAlertUntil"),
                    read(c, "escape") != null, read(c, "errand") != null, s.wolf.getTarget() != null,
                    s.wolf.isOnGround(), read(c, "unsteadyUntil")));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private void trace(Scene s, Location at) {
        try {
            var app = Bukkit.getPluginManager().getPlugin("TrailFang");
            var pet = app.getClass().getDeclaredMethod("pet", Wolf.class);
            pet.setAccessible(true);
            Object c = pet.invoke(app, s.wolf);
            if (c == null) throw new IllegalStateException("Missing guard");
            Object clock = read(c, "clock");
            this.getLogger().info(String.format(Locale.ROOT,
                    "PIT %s %d %.3f %.3f %.3f %.1f %d %b %b %b %s %s %s %s %s",
                    s.kind, this.tick - FALL, at.getX(), at.getY() - Y, at.getZ() - s.z,
                    s.wolf.getHealth(), s.wolf.getFireTicks(), s.wolf.isInLava(), s.wolf.isSitting(), s.wolf.isOnGround(),
                    read(clock, "pending"), read(clock, "since"), read(clock, "last"), read(clock, "retry"),
                    read(read(c, "refuge"), "slice")));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private void burn(Scene s) {
        Wolf w = s.wolf;
        Player p = s.other != null ? s.other.bukkit : s.owner.bukkit;
        if (this.tick == FALL - 1) {
            if (s.kind == Kind.FRIEND) s.owner.bukkit.performCommand("tf trust add " + p.getName());
            if (!w.isSitting()) w.teleport(new Location(this.world, .5, Y, s.z, 90, 0));
            if (s.kind != Kind.COLD) w.setFireTicks(200);
            if (s.kind == Kind.FOE || s.kind == Kind.FOE_FAR) {
                // Keep the same body size and aim. A random baby or panic step can put the
                // nearest point of the husk just outside the player's three-block reach.
                double x = s.kind == Kind.FOE ? 1.4 : 1.9;
                s.foe = this.world.spawn(new Location(this.world, x, Y, s.z), Husk.class, false, h -> {
                    h.setAdult();
                    h.setAI(false);
                    h.getEquipment().clear();
                });
            }
        }
        if (this.tick == FALL) {
            // The fire has just hurt it, and that would hide the hit.
            w.setNoDamageTicks(0);
            s.health = w.getHealth();
            (s.other != null ? s.other : s.owner).look(s.foe == null ? w.getLocation().add(0, .5, 0)
                : new Location(this.world, .5, Y + .62, s.z));
            if (s.foe != null) {
                var eye = p.getEyeLocation();
                double reach = p.getAttribute(Attribute.ENTITY_INTERACTION_RANGE).getValue();
                boolean inRange = s.foe.getBoundingBox().rayTrace(eye.toVector(), eye.getDirection(), reach) != null;
                if (inRange != (s.kind == Kind.FOE)
                        || w.getBoundingBox().rayTrace(eye.toVector(), eye.getDirection(), reach) == null)
                    throw new IllegalStateException("Invalid swing setup for " + s.kind);
            }
            p.setSneaking(s.kind == Kind.SNEAK);
            p.getInventory().setItemInMainHand(new ItemStack(s.kind == Kind.SPEAR ? Material.IRON_SPEAR : Material.IRON_SWORD));
            double before = s.foe == null ? 0 : s.foe.getHealth();
            if (s.kind == Kind.SPEAR) s.owner.nms.stabAttack(net.minecraft.world.entity.EquipmentSlot.MAINHAND,
                ((org.bukkit.craftbukkit.entity.CraftEntity) w).getHandle(), 5F, true, true, false);
            else p.attack(w);
            // A later bite by the wolf does not demonstrate that the owner's sword got through.
            if (s.foe != null) s.swingDamage = before - s.foe.getHealth();
            s.burning = w.getFireTicks();
            s.health -= w.getHealth();
            s.moved = Math.hypot(w.getVelocity().getX(), w.getVelocity().getZ());
        }
    }

    private void report() {
        for (Scene s : this.scenes) {
            boolean ok;
            String text;
            if (s.kind.pit()) {
                Location at = s.wolf.getLocation();
                boolean home = !s.kind.guard() || s.home > 0;
                ok = s.died < 0 && s.out > 0 && s.far < 16 && home;
                text = String.format(Locale.ROOT, "out after %d ticks, %.1f blocks away, died %d%s", s.out, s.far, s.died, s.kind.guard() ? ", home again " + s.home : "");
            } else {
                boolean helped = s.kind != Kind.STRANGER && s.kind != Kind.COLD;
                boolean pushed = s.moved > .1;
                boolean hurt = s.health > 0;
                ok = helped ? s.burning <= 0 && !pushed && !hurt && (s.foe == null || (s.swingDamage > 0) == (s.kind == Kind.FOE))
                    : s.kind == Kind.COLD ? pushed && !hurt : s.burning > 0 && hurt;
                text = String.format(Locale.ROOT, "fire %.0f, speed %.2f, damage %.1f, burning time x%.2f%s", s.burning, s.moved, s.health,
                    s.wolf.getAttribute(Attribute.BURNING_TIME).getValue(), s.foe == null ? "" : ", sword damage to foe " + s.swingDamage);
                ok &= s.wolf.getAttribute(Attribute.BURNING_TIME).getValue() == 1;
            }
            this.getLogger().info("PROBE " + (ok ? "ok " : "FAIL ") + s.kind + ": " + text);
        }
        this.getLogger().info("PROBE done");
        Bukkit.shutdown();
    }
}
