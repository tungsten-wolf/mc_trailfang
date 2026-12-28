package probe;

import io.papermc.paper.datacomponent.DataComponentTypes;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import static probe.FieldProbe.Y;

/** The spectator stands by the owner, outside normal sound range. No client sound settings are simulated. */
final class SoundLane extends FieldProbe.Lane {
    Fake witness;
    org.bukkit.entity.Wolf second, third;

    SoundLane(FieldProbe app, String kind, int index) { super(app, kind, index); }
    @Override int length() { return 23; }

    private boolean boundary() { return kind.endsWith("FAR") || kind.endsWith("EDGE"); }
    @Override void build() { deck(boundary() ? -30 : -5, boundary() ? 53 : 38, 6); }

    static ItemStack mineral(String name) throws Exception {
        var plugin = Bukkit.getPluginManager().getPlugin("TrailFang");
        var f = plugin.getClass().getDeclaredField("armor");
        f.setAccessible(true);
        var armor = f.get(plugin);
        var create = armor.getClass().getDeclaredMethod("createByKey", String.class);
        create.setAccessible(true);
        return (ItemStack)create.invoke(armor, name);
    }

    @Override void spawn() throws Exception {
        if (boundary()) {
            owner = fake(0,-24.5,0);
            wolf = pet(-25.5,0);
        } else super.spawn();
        witness = fake(1, boundary() ? destination() : 32.5, 3);
        if (kind.equals("PLEAPACK")) { second = pet(.5,2); third = pet(.5,-2); }
        if (kind.startsWith("COAT") || kind.equals("SHEARS") || kind.equals("CRACK")) {
            ItemStack item = kind.startsWith("COATIRON") ? mineral("iron") : new ItemStack(Material.WOLF_ARMOR);
            item.setData(DataComponentTypes.DAMAGE, item.getData(DataComponentTypes.MAX_DAMAGE) - (kind.equals("CRACK") ? 30 : 1));
            wolf.getEquipment().setItem(EquipmentSlot.BODY, item, true);
        }
    }

    private double destination() {
        return kind.endsWith("NEAR") ? 4.5 : kind.endsWith("EDGE") ? 34.5 : kind.endsWith("FAR") ? 49.5 : 32.5;
    }

    @Override void play(int t) {
        witness.tick();
        if (t == 1) {
            owner.place(destination(), Y, z+.5, true);
            owner.onSound = packet -> {
                String key = packet.getSound().value().location().getPath();
                if (!key.endsWith(".whine") && !key.endsWith("wolf_armor.break")) return;
                var from = owner.bukkit.getEyeLocation();
                var offset = new org.bukkit.util.Vector(packet.getX(),packet.getY(),packet.getZ()).subtract(from.toVector());
                var toWolf = wolf.getLocation().subtract(from).toVector();
                if (distance < 0) distance = offset.length();
                if (offset.length() <= 3.8 && offset.dot(toWolf) > 0 && packet.getVolume() >= .99f &&
                        packet.getSource() == net.minecraft.sounds.SoundSource.NEUTRAL) helped++;
            };
            owner.heard.clear();
            witness.heard.clear();
        }
        if (kind.equals("PLEASNEAK")) owner.nms.setShiftKeyDown(true);
        if (t == 2) {
            if (kind.equals("PLEABURST")) {
                wolf.setNoDamageTicks(0);
                wolf.damage(32);
            } else if (kind.equals("PLEAPACK")) {
                wolf.setHealth(6);
                second.setHealth(6);
                third.setHealth(6);
            } else if (kind.startsWith("PLEA")) wolf.setHealth(6);
            else if (kind.equals("SHEARS")) wolf.getEquipment().setItem(EquipmentSlot.BODY, ItemStack.empty(), true);
            else {
                wolf.setNoDamageTicks(0);
                wolf.damage(6);
            }
        }
    }

    private static int count(Fake f, String key) {
        return (int) f.heard.stream().filter(v -> !v.startsWith("stop ") && v.endsWith(key)).count();
    }

    @Override void close() {
        breakSounds = count(owner, "wolf_armor.break");
        whines = count(owner, ".whine");
        leaks = count(witness, "wolf_armor.break") + count(witness, ".whine");
        if (wolf.getEquipment().getItem(EquipmentSlot.BODY).isEmpty()) reached = 1;
        if (Boolean.getBoolean("trace")) app.getLogger().info("SOUNDS " + kind + " " + owner.heard + " vs " + witness.heard);
        witness.leave();
        super.close();
        if (boundary()) {
            fill(-30,-13,-1,-6,6,Material.AIR);
            fill(44,53,-1,-6,6,Material.AIR);
        }
    }
}
