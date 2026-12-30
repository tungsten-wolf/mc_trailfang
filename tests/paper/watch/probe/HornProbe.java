package probe;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import org.bukkit.Bukkit;
import org.bukkit.DyeColor;
import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Husk;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * What a goat horn does to a fight. Several owners with three wolves each fight at the same time, far apart, and blow
 * the horn at tick 0. Bites are counted from the damage events, in the five seconds after the horn and in the 25 after that.
 *
 * <p>mobs: harmless husks that chase the owner. order: the same, and the owner strikes one at tick 200. hurt: the husks do
 * hurt the owner. player: a hostile player who stays near. dye: only the blue wolf is called. guard: seated wolves that
 * got up against a player. again: like player, and the player strikes the owner again at tick 300.
 * {@code -Dkinds=hurt,hurt} chooses the fights and {@code -Dtrace=true} writes down how far the wolves are.
 */
public final class HornProbe extends JavaPlugin implements Listener {
    private static final int Y = 101, HORN = 160, END = HORN + 700;
    private static final boolean REPORT_HURT = Boolean.getBoolean("reportHurt");
    private final List<Fight> fights = new ArrayList<>();
    private World world;
    private int tick;

    @Override public void onEnable() {
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getScheduler().runTaskTimer(this, this::step, 60, 1);
    }

    private final class Fight {
        final String name;
        final int x;
        final Fake owner;
        Fake foe;
        final List<LivingEntity> foes = new ArrayList<>();
        final List<Wolf> wolves = new ArrayList<>();
        final List<Location> seats = new ArrayList<>();
        final List<int[]> bites = new ArrayList<>(); // tick after the horn, wolf
        final double[] near = {999, 999, 999}; // how close each wolf came to the owner in the five seconds after the horn
        final List<String> places = new ArrayList<>();
        final StringBuilder path = new StringBuilder(); // how far each wolf is from the owner, every second after the horn

        Fight(int n, String name) throws Exception {
            this.name = name;
            this.x = n * 160;
            for (int cx = (this.x - 24) >> 4; cx <= (this.x + 24) >> 4; cx++) for (int cz = -2; cz <= 1; cz++) world.getChunkAt(cx, cz).addPluginChunkTicket(HornProbe.this);
            for (int bx = -22; bx <= 22; bx++) for (int bz = -22; bz <= 22; bz++) world.getBlockAt(this.x + bx, Y - 1, bz).setType(Material.STONE, false);
            this.owner = new Fake(new UUID(9, 10 + n), "Owner" + n, world, this.x + .5, Y, -13.5);
            this.owner.bukkit.getAttribute(Attribute.MAX_HEALTH).setBaseValue(400);
            this.owner.bukkit.setHealth(400);
            boolean guard = name.equals("guard");
            for (int i = 0; i < 3; i++) {
                int k = i;
                this.wolves.add(world.spawn(new Location(world, this.x - 1.5 + 2 * i, Y, guard ? 0 : -11), Wolf.class, w -> {
                    w.setAdult();
                    w.setTamed(true);
                    w.setOwner(this.owner.bukkit);
                    w.setCollarColor(k == 2 ? DyeColor.BLUE : DyeColor.RED);
                    w.getAttribute(Attribute.MAX_HEALTH).setBaseValue(400);
                    w.setHealth(400);
                    w.setSitting(guard);
                }));
            }
            if (this.players()) {
                this.foe = new Fake(new UUID(9, 100 + n), "Foe" + n, world, this.x + .5, Y, guard ? 4.5 : 1.5);
                this.foe.bukkit.getAttribute(Attribute.MAX_HEALTH).setBaseValue(1000);
                this.foe.bukkit.setHealth(1000);
            } else {
                for (int i = 0; i < 2; i++) this.foes.add(world.spawn(new Location(world, this.x - 1 + 3 * i, Y, 1), Husk.class, h -> {
                    h.setAdult();
                    h.getEquipment().clear();
                    h.getAttribute(Attribute.MAX_HEALTH).setBaseValue(1000);
                    h.setHealth(1000);
                    h.getAttribute(Attribute.ATTACK_DAMAGE).setBaseValue(name.equals("hurt") ? 3 : 0);
                    h.setTarget(this.owner.bukkit);
                }));
            }
        }

        boolean players() { return List.of("player", "dye", "guard", "again").contains(this.name); }

        void step(int t) {
            this.owner.tick();
            if (this.foe != null) this.foe.tick();
            if (t == -HORN + 30) for (Wolf w : this.wolves) this.seats.add(w.getLocation());
            if (this.players() && (t == -HORN + 40 || t == -HORN + 60)) (this.name.equals("guard") ? this.wolves.get(0) : this.owner.bukkit).damage(4, this.foe.bukkit);
            if (!this.players() && t == -HORN + 40) this.foes.getFirst().damage(1, this.owner.bukkit);
            if (t == 0) {
                this.owner.bukkit.getInventory().setItemInMainHand(new ItemStack(Material.GOAT_HORN));
                this.owner.bukkit.getInventory().setItemInOffHand(this.name.equals("dye") ? new ItemStack(Material.BLUE_DYE) : null);
                this.owner.nms.connection.handleUseItem(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, tick, 0, -60));
            }
            if (t == 200 && this.name.equals("order")) this.foes.getFirst().damage(1, this.owner.bukkit);
            if ((t == 300 || t == 320) && this.name.equals("again")) this.owner.bukkit.damage(4, this.foe.bukkit);
            if (t >= 0 && t <= 200 && t % 20 == 0) {
                this.path.append(' ').append(t / 20).append(':');
                for (Wolf w : this.wolves) this.path.append(Math.round(w.getLocation().distance(this.owner.bukkit.getLocation()))).append('/');
            }
            if (REPORT_HURT && this.name.equals("hurt") && t >= 0 && t <= 200 && t % 5 == 0) {
                StringBuilder spot = new StringBuilder();
                for (Wolf w : this.wolves) {
                    this.location(spot, w);
                    spot.append(',').append(w.getPathfinder().hasPath() ? 1 : 0)
                        .append(',').append(w.getTarget() != null ? 1 : 0);
                }
                this.location(spot, this.owner.bukkit);
                for (LivingEntity foe : this.foes) this.location(spot, foe);
                this.places.add(t + spot.toString());
            }
            if (t > 0 && t <= 100) for (int i = 0; i < 3; i++) this.near[i] = Math.min(this.near[i], this.wolves.get(i).getLocation().distance(this.owner.bukkit.getLocation()));
        }

        private void location(StringBuilder out, LivingEntity e) {
            Location at = e.getLocation();
            out.append(',').append(Math.round(1000 * (at.getX() - this.x - .5)))
                    .append(',').append(Math.round(1000 * (at.getY() - Y)))
                    .append(',').append(Math.round(1000 * (at.getZ() + 13.5)));
        }

        /** Bites from one tick to another. {@code blue}: 1 only the blue wolf, 0 only the red ones, -1 all. */
        int bites(int from, int to, int blue) {
            return (int) this.bites.stream().filter(b -> b[0] > from && b[0] <= to && (blue < 0 || (b[1] == 2) == (blue == 1))).count();
        }

        void report() {
            for (String row : this.places) HornProbe.this.getLogger().info("PROBE hurt_path " + row);
            int before = this.bites(-HORN, 0, -1), leaving = this.bites(1, 99, -1), quiet = this.bites(99, 600, -1);
            double far = this.name.equals("dye") ? this.near[2] : Math.max(this.near[0], Math.max(this.near[1], this.near[2]));
            String all = this.name + ": bites " + before + " before, " + leaving + " in 5 s, " + quiet + " in the next 25 s, the last wolf came within " + String.format("%.1f", far)
                + ", at " + this.bites.stream().map(b -> b[0]).filter(b -> b > 0).limit(12).toList();
            if (Boolean.getBoolean("trace")) HornProbe.this.getLogger().info("PROBE trace " + this.name + this.path);
            boolean fought = before > 0, near = far < 6;
            check(all, switch (this.name) {
                case "mobs", "player" -> fought && near && leaving == 0 && quiet == 0;
                case "order" -> fought && near && this.bites(1, 199, -1) == 0 && this.bites(199, 300, -1) > 0;
                case "hurt" -> fought && near && leaving == 0 && quiet > 0;
                case "again" -> fought && near && this.bites(1, 300, -1) == 0 && this.bites(300, 500, -1) > 0;
                case "dye" -> fought && near && this.bites(1, 600, 1) == 0 && this.bites(1, 600, 0) > 0;
                default -> {
                    boolean seated = true;
                    for (int i = 0; i < 3; i++) seated &= this.wolves.get(i).isSitting() && this.wolves.get(i).getLocation().distance(this.seats.get(i)) < 1;
                    check("guard: back in their places " + seated, seated);
                    yield fought && leaving == 0 && quiet == 0;
                }
            });
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void bitten(EntityDamageByEntityEvent e) {
        for (Fight f : this.fights) {
            int wolf = f.wolves.indexOf(e.getDamager());
            if (wolf >= 0) f.bites.add(new int[]{this.tick - HORN, wolf});
        }
    }

    private void step() {
        try {
            if (this.tick++ == 0) {
                this.world = Bukkit.getWorlds().getFirst();
                this.world.setGameRule(GameRules.SPAWN_MOBS, false);
                for (String name : System.getProperty("kinds", "mobs,order,hurt,player,dye,guard,again").split(",")) this.fights.add(new Fight(this.fights.size(), name));
            }
            for (Fight f : this.fights) f.step(this.tick - HORN);
            if (this.tick == END) {
                for (Fight f : this.fights) f.report();
                this.getLogger().info("PROBE done");
                Bukkit.shutdown();
            }
        } catch (Exception e) {
            this.getLogger().log(java.util.logging.Level.SEVERE, "PROBE FAIL", e);
            Bukkit.shutdown();
        }
    }

    private void check(String what, boolean ok) {
        this.getLogger().info("PROBE " + (ok ? "ok " : "FAIL ") + what);
    }
}
