package probe;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.protocol.game.ServerboundPickItemFromEntityPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import org.bukkit.Bukkit;
import org.bukkit.DyeColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Wolf;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * An owner gives orders to two red wolves and a blue one with the packets of a real client: middle clicks with and
 * without sneaking, right clicks with food and repair material, and a goat horn. Another red wolf sits out of range.
 */
public final class TeamProbe extends JavaPlugin {
    private static final int Y = 101;
    private final List<Wolf> wolves = new ArrayList<>(); // red, red, blue, red and far away
    private World world;
    private Fake owner;
    private int tick;
    private Location seat;

    @Override public void onEnable() { Bukkit.getScheduler().runTaskTimer(this, this::step, 60, 1); }

    private void step() {
        try {
            this.tick++;
            if (this.tick == 1) this.build();
            this.owner.tick();
            switch (this.tick) {
                case 40 -> this.pick(0, false);
                case 50 -> { this.seats("middle click on red raises red", false, false, true, true); this.pick(0, false); }
                case 60 -> { this.seats("and seats red", true, true, true, true); this.pick(2, false); }
                case 70 -> { this.seats("middle click on blue raises blue", true, true, false, true); this.pick(0, true); }
                case 80 -> { this.seats("sneaking middle click raises both teams", false, false, false, true); this.pick(0, true); }
                case 90 -> { this.seats("and seats both", true, true, true, true); this.owner.click(this.wolves.get(1), InteractionHand.MAIN_HAND); }
                case 100 -> { this.seats("right click raises one wolf", true, false, true, true); this.owner.click(this.wolves.get(1), InteractionHand.MAIN_HAND); }
                case 110 -> { this.seats("and seats it", true, true, true, true); this.use(new ItemStack(Material.COOKED_BEEF, 8)); }
                case 120 -> {
                    this.left("food goes to the red team in range", 6);
                    for (Wolf w : this.wolves) {
                        ItemStack armor = new ItemStack(Material.WOLF_ARMOR);
                        armor.editMeta(Damageable.class, m -> m.setDamage(8));
                        w.getEquipment().setItem(EquipmentSlot.BODY, armor);
                    }
                }
                case 130 -> this.use(new ItemStack(Material.ARMADILLO_SCUTE, 8));
                case 140 -> {
                    this.left("repairs go to the red team in range", 6);
                    this.check("the blue armor stays damaged", this.damage(0) == 0 && this.damage(1) == 0 && this.damage(2) == 8 && this.damage(3) == 8);
                    for (Wolf w : this.wolves) w.getEquipment().setItem(EquipmentSlot.BODY, null);
                    this.owner.bukkit.getInventory().setItemInMainHand(null);
                    this.pick(0, true);
                }
                case 160 -> this.horn(new ItemStack(Material.BLUE_DYE));
                case 162 -> { this.called("a horn with blue dye calls blue", false, false, true); this.owner.bukkit.setCooldown(Material.GOAT_HORN, 0); }
                case 320 -> this.horn(null);
                case 322 -> { this.called("a horn alone calls everybody", true, true, true); this.owner.bukkit.getInventory().setItemInMainHand(null); }
                case 480 -> this.wolves.forEach(w -> w.setSitting(true));
                case 500 -> { this.seat = this.wolves.get(0).getLocation(); this.wolves.get(0).damage(2); }
                case 502 -> this.check("a hit raises a seated wolf", !this.wolves.get(0).isSitting());
                case 640 -> {
                    this.check("it is back in its place although its owner is near", this.wolves.get(0).isSitting() && this.wolves.get(0).getLocation().distance(this.seat) < .6);
                    this.owner.bukkit.performCommand("tf wolves");
                }
                case 645 -> {
                    String said = String.join("\n", this.owner.read.stream().map(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()::serialize).toList());
                    this.check("/tf wolves names the teams", said.contains("[빨간색 · ") && said.contains("[파란색 · "));
                    this.getLogger().info("PROBE done");
                    Bukkit.shutdown();
                }
                default -> { }
            }
        } catch (Exception e) {
            this.getLogger().log(java.util.logging.Level.SEVERE, "PROBE FAIL", e);
            Bukkit.shutdown();
        }
    }

    private void build() throws Exception {
        this.world = Bukkit.getWorlds().getFirst();
        for (int x = -1; x <= 2; x++) for (int z = -1; z <= 1; z++) this.world.getChunkAt(x, z).addPluginChunkTicket(this);
        for (int x = -10; x <= 30; x++) for (int z = -10; z <= 10; z++) this.world.getBlockAt(x, Y - 1, z).setType(Material.STONE, false);
        this.owner = new Fake(new UUID(9, 1), "Owner", this.world, .5, Y, .5);
        double[][] at = {{2, 0}, {2, 2}, {0, 2}, {20, 0}};
        for (int i = 0; i < at.length; i++) {
            int n = i;
            this.wolves.add(this.world.spawn(new Location(this.world, .5 + at[i][0], Y, .5 + at[i][1]), Wolf.class, w -> {
                w.setAdult();
                w.setTamed(true);
                w.setOwner(this.owner.bukkit);
                w.setCollarColor(n == 2 ? DyeColor.BLUE : DyeColor.RED);
                w.setSitting(true);
            }));
        }
    }

    /** Goes next to the wolf, which may have moved, and presses the middle button on it. */
    private void pick(int wolf, boolean sneaking) {
        this.approach(wolf);
        this.owner.bukkit.setSneaking(sneaking);
        this.owner.nms.connection.handlePickItemFromEntity(new ServerboundPickItemFromEntityPacket(this.wolves.get(wolf).getEntityId(), false));
        this.owner.bukkit.setSneaking(false);
    }

    private void approach(int wolf) {
        Location at = this.wolves.get(wolf).getLocation();
        this.owner.place(at.getX() - 1.5, Y, at.getZ(), true);
        this.owner.look(at.add(0, .4, 0));
    }

    private void use(ItemStack held) {
        this.approach(0);
        this.owner.bukkit.getInventory().setItemInMainHand(held);
        this.owner.bukkit.setSneaking(true);
        this.owner.click(this.wolves.get(0), InteractionHand.MAIN_HAND);
        this.owner.bukkit.setSneaking(false);
    }

    private void horn(ItemStack other) {
        this.owner.bukkit.getInventory().setItemInMainHand(new ItemStack(Material.GOAT_HORN));
        this.owner.bukkit.getInventory().setItemInOffHand(other);
        this.owner.nms.connection.handleUseItem(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, this.tick, 0, -60));
    }

    /** Which wolves answered the horn, read from the plugin itself. */
    private void called(String what, boolean... wanted) throws Exception {
        var app = Bukkit.getPluginManager().getPlugin("TrailFang");
        var pets = app.getClass().getDeclaredField("pets");
        pets.setAccessible(true);
        StringBuilder got = new StringBuilder();
        boolean ok = true;
        for (int i = 0; i < wanted.length; i++) {
            Object pet = ((java.util.Map<?, ?>) pets.get(app)).get(this.wolves.get(i).getUniqueId());
            var until = pet.getClass().getDeclaredField("calledUntil");
            until.setAccessible(true);
            var time = app.getClass().getDeclaredField("time");
            time.setAccessible(true);
            boolean called = until.getLong(pet) > time.getLong(app);
            got.append(called ? " called" : " -");
            ok &= called == wanted[i];
        }
        this.check(what + ":" + got, ok);
    }

    private int damage(int wolf) {
        return ((Damageable) this.wolves.get(wolf).getEquipment().getItem(EquipmentSlot.BODY).getItemMeta()).getDamage();
    }

    private void left(String what, int amount) {
        int n = this.owner.bukkit.getInventory().getItemInMainHand().getAmount();
        this.check(what + ": " + n + " left", n == amount);
    }

    private void seats(String what, boolean... wanted) {
        StringBuilder got = new StringBuilder();
        boolean ok = true;
        for (int i = 0; i < wanted.length; i++) {
            boolean sits = this.wolves.get(i).isSitting();
            got.append(sits ? " sits" : " stands");
            ok &= sits == wanted[i];
        }
        this.check(what + ":" + got, ok);
    }

    private void check(String what, boolean ok) {
        this.getLogger().info("PROBE " + (ok ? "ok " : "FAIL ") + what);
    }
}
