package probe;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.inventory.ItemStack;

/** Known PvP opponent, no damage and no steering feedback. Exercise the actual server decision,
 * without teaching a scenario name or a desired answer to the plugin. */
public final class IntentChecks extends DuelChecks {
    private Method update, move, confirm, clear;
    private Object companion;
    private int sample, n, screens, advancing, leaving, neutral, first, active;
    private double side, speed;

    private Method method(String name, Class<?>... types) throws Exception {
        Method m = type("Campaign").getDeclaredMethod(name, types);
        m.setAccessible(true);
        return m;
    }

    @Override void prepare() {
        resetScene();
        try {
            if (update == null) {
                fill(-22, 22, FLOOR, FLOOR + 4, -15, 15, Material.AIR);
                fill(-22, 22, FLOOR - 2, FLOOR - 1, -15, 15, Material.GRASS_BLOCK);
                update = method("update", Player.class, List.class);
                move = method("move", Player.class, long.class);
                confirm = method("confirm", Player.class, Player.class, boolean.class, long.class);
                clear = method("clear", Player.class);
            }
            clear.invoke(null, owner.bukkit);
        } catch (Exception ex) { throw new IllegalStateException(ex); }
        int runs = Integer.getInteger("repeat");
        n = 1 + sample++ % runs;
        side = (n & 1) == 0 ? 1 : -1;
        speed = .155 + (n % 5) * .012;
        screens = advancing = leaving = neutral = active = 0;
        first = -1;
        if (owner.bukkit.hasActiveItem()) owner.loose();
        owner.bukkit.getInventory().clear();
        owner.fed = !scene.equals("eat");
        owner.bukkit.setSprinting(false);
        owner.place(0, FLOOR, .5, true);
        enemy.place(scene.equals("leave") || scene.equals("back") ? 3.0 : 7.0, FLOOR, .5, true);
        Wolf w = world.spawn(new Location(world, -4, FLOOR, .5), Wolf.class, wolf -> {
            wolf.setAdult();
            wolf.setTamed(true);
            wolf.setOwner(owner.bukkit);
            wolf.setAI(false);
        });
        pack.add(w);
    }

    @Override void play() throws Exception {
        int steps = Math.max(0, t - 10);
        boolean run = scene.equals("leave");
        double x = 0, z = .5;
        switch (scene) {
            case "charge" -> x = steps * speed;
            case "strafe" -> {
                double angle = speed * steps / 7;
                x = 7 * (1 - Math.cos(angle));
                z += side * 7 * Math.sin(angle);
            }
            case "feint" -> {
                x = Math.min(steps, 5) * speed;
                z += side * Math.max(0, steps - 5) * speed;
            }
            case "back" -> x = -steps * speed;
            case "leave" -> x = -steps * .27;
            case "push" -> x = steps >= 10 ? 1.85 : 0;
            case "eat", "raise", "draw" -> {
                if (t == 10) {
                    Material kit = switch (scene) {
                        case "eat" -> Material.COOKED_BEEF;
                        case "raise" -> Material.SHIELD;
                        default -> Material.BOW;
                    };
                    owner.bukkit.getInventory().setItemInMainHand(ItemStack.of(kit));
                    owner.bukkit.getInventory().setItem(8, ItemStack.of(Material.ARROW, 8));
                    if (scene.equals("eat")) owner.bukkit.setFoodLevel(12);
                    owner.draw();
                }
                x = steps * .043;
            }
        }
        owner.place(x, FLOOR, z, true);
        owner.bukkit.setSprinting(run && steps > 0);
        if (!run || steps == 0) owner.look(enemy.bukkit.getEyeLocation());
        if (t < 4) return;
        Wolf w = pack.getFirst();
        if (t == 4) {
            companion = Objects.requireNonNull(pet(w));
            Method hostile = companion.getClass().getDeclaredMethod("makeHostile", UUID.class);
            hostile.setAccessible(true);
            hostile.invoke(companion, enemy.bukkit.getUniqueId());
        }
        if (w.getTarget() != enemy.bukkit) w.setTarget(enemy.bukkit);
        long now = (long) field(fang, "time");
        update.invoke(null, owner.bukkit, List.of(companion));
        if (scene.equals("order") && t == 25)
            confirm.invoke(null, owner.bukkit, enemy.bukkit, false, now);
        String decision = move.invoke(null, owner.bukkit, now).toString();
        if (t >= 10 && !decision.equals("NEUTRAL") && first < 0) first = t;
        if (Boolean.getBoolean("trace")) log("intent " + scene + " " + n + " " + t + " " + decision);
        if (t < 25) return;
        if (owner.bukkit.hasActiveItem()) active++;
        switch (decision) {
            case "ADVANCE" -> advancing++;
            case "SCREEN" -> screens++;
            case "LEAVE" -> leaving++;
            default -> neutral++;
        }
        if (t == 30) {
            log("result " + String.join(",", scene, "" + n, "" + first, "" + advancing, "" + screens,
                    "" + leaving, "" + neutral, "" + active, "" + ports));
            cleanUp();
        }
    }
}
