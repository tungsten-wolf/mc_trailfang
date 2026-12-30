package probe;

import java.util.ArrayList;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.entity.Blaze;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Pillager;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Shulker;
import org.bukkit.entity.Skeleton;
import org.bukkit.inventory.ItemStack;

/** Open encounters. Only the initial target is given. Aim, timing, retargeting and collisions belong to Paper. */
final class RangeLane extends FieldProbe.Lane {
    private final List<Mob> shooters = new ArrayList<>();
    private final int side;

    RangeLane(FieldProbe app, String kind, int index) {
        super(app,kind,index);
        side = run % 2 == 0 ? 1 : -1;
    }

    @Override void build() { deck(-12,43,14); }
    @Override int length() { return 175; }

    @Override void spawn() throws Exception {
        owner = fake(0,-4.5,3*side);
        wolf = pet(.5,0);
        wolf.setAware(false);
    }

    private void enemy(Class<? extends Mob> type, double x, double dz) {
        Mob mob = world.spawn(at(x,0,dz), type, e -> {
            e.setPersistent(true);
            if (e instanceof Skeleton) e.getEquipment().setItemInMainHand(new ItemStack(Material.BOW));
            if (e instanceof Pillager) e.getEquipment().setItemInMainHand(new ItemStack(Material.CROSSBOW));
            e.setCanPickupItems(false);
        });
        actors.add(mob);
        shooters.add(mob);
        mob.setTarget(wolf);
    }

    @Override void play(int t) {
        if (t == 1) {
            wolf.setAware(true);
            double x = 12.5 + (run % 4);
            // Match the earlier four starts in the middle band and extend
            // both ends by four blocks without changing the original suite.
            if (Boolean.getBoolean("range.bands")) x += 4 * ((run / 4) % 3 - 1);
            switch(kind) {
                case "ARCHER" -> enemy(Skeleton.class,x,side*1.5);
                case "RAIDER" -> enemy(Pillager.class,x,side*1.5);
                case "FIRESTORM" -> enemy(Blaze.class,x,side*1.5);
                case "HOMING" -> enemy(Shulker.class,x,side*1.5);
                case "CROSSFIRE" -> {
                    enemy(Skeleton.class,x,6*side);
                    enemy(Skeleton.class,x,-6*side);
                }
                default -> throw new IllegalArgumentException(kind);
            }
        }
        if (Boolean.getBoolean("trace") && index == 0 && !shooters.isEmpty()) {
            var m = shooters.getFirst();
            var hand = m.getEquipment().getItemInMainHand();
            boolean loaded = hand.getItemMeta() instanceof org.bukkit.inventory.meta.CrossbowMeta b && b.hasChargedProjectiles();
            app.getLogger().info("AIM " + kind + " " + t + " " + f(m.getLocation().distance(wolf.getLocation()))
                + " " + (m.getTarget()==wolf) + " " + m.getActiveItemUsedTime() + " " + loaded + " " + shots
                + " " + f(wolf.getLocation().getY()-FieldProbe.Y) + " " + wolfHits + " " + bites);
        }
        if (reached < 0 && shooters.stream().allMatch(e -> !e.isValid() || e.isDead())) reached = t;
    }

    // On Paper a shulker hit by its own projectile may reproduce. This is
    // part of the encounter. Do not discard a trial when that happens.
    void offspring(Shulker child) {
        shooters.add(child);
        actors.add(child);
        hazard++;
    }

    void fired(Projectile p) {
        if (!(p.getShooter() instanceof Mob m) || !shooters.contains(m)) return;
        actors.add(p);
        shots++;
        if (m.getTarget() == wolf) self++;
        if (m.getTarget() == owner.bukkit) guard++;
    }
}
