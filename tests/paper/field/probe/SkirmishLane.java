package probe;

import java.util.ArrayList;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Skeleton;
import org.bukkit.entity.Wolf;
import org.bukkit.entity.Zombie;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;

/** Normal health, incoming damage and death at 20 TPS. Only set targets on the opening tick. */
final class SkirmishLane extends FieldProbe.Lane {
    private final List<Mob> enemies = new ArrayList<>();
    private final List<Mob> pursuers = new ArrayList<>();
    private final List<Wolf> pack = new ArrayList<>();
    private final boolean rescue, varied;
    private final double rotation, mateX, mateZ;
    private Wolf wounded;
    private Mob threat;

    SkirmishLane(FieldProbe app, String kind, int number) {
        super(app, kind, number);
        varied = kind.startsWith("MIX");
        rotation = varied ? run * 2.399963229728653 : 0;
        double d = varied ? 5 + (run/3 % 5)*.5 : 6;
        mateX = 12.5 - d*Math.cos(rotation);
        mateZ = -d*Math.sin(rotation);
        rescue = varied || kind.equals("INJURED") || kind.equals("EXPOSED") || kind.equals("ARMORED");
    }

    @Override int length() { return 180; }
    @Override void build() { deck(-12, 43, 14); }

    @Override void spawn() throws Exception {
        owner = fake(0, 12.5, 0);
        wolf = friend(12.5 - 2*Math.cos(rotation), -2*Math.sin(rotation));
        if (kind.equals("TRIO")) {
            friend(10.5, -2);
            friend(10.5, 2);
        }
        if (rescue) wounded = friend(mateX, mateZ);
        if (kind.equals("MIXIRON")) {
            var gear = owner.bukkit.getInventory();
            gear.setHelmet(new ItemStack(Material.IRON_HELMET));
            gear.setChestplate(new ItemStack(Material.IRON_CHESTPLATE));
            gear.setLeggings(new ItemStack(Material.IRON_LEGGINGS));
            gear.setBoots(new ItemStack(Material.IRON_BOOTS));
        } else if (kind.equals("ARMORED") || kind.equals("MIXPLATE")) {
            var gear = owner.bukkit.getInventory();
            gear.setHelmet(new ItemStack(Material.DIAMOND_HELMET));
            gear.setChestplate(new ItemStack(Material.DIAMOND_CHESTPLATE));
            gear.setLeggings(new ItemStack(Material.DIAMOND_LEGGINGS));
            gear.setBoots(new ItemStack(Material.DIAMOND_BOOTS));
        }
    }

    private Wolf friend(double x, double z) {
        Wolf w = pet(x,z);
        pack.add(w);
        w.setAware(false);
        return w;
    }

    private Mob enemy(boolean bow, double x, double dz, LivingEntity target) {
        Class<? extends Mob> type = bow ? Skeleton.class : Zombie.class;
        Mob m = world.spawn(at(x,0,dz), type, mob -> {
            if (mob instanceof Zombie zombie) zombie.setAdult();
            mob.getEquipment().clear();
            if (bow) mob.getEquipment().setItemInMainHand(new ItemStack(Material.BOW));
            mob.setPersistent(true);
            mob.setCanPickupItems(false);
        });
        actors.add(m);
        enemies.add(m);
        m.setTarget(target);
        return m;
    }

    private void start() {
        for (Wolf w : pack) w.setAware(true);
        if (owner.bukkit.getHealth() != 20 || wolf.getHealth() != 40) throw new AssertionError("Initial health");
        if (rescue) {
            // Both sides start one step from contact. The first real bite or hit can change this setup.
            wounded.setHealth(varied ? 14 + run/7 % 5 : 16);
            double angle = varied ? rotation + run * 1.13 : run * 2.4;
            double distance = varied ? 1.25 + .2*(run/5 % 4) : 1.3;
            for (int i = 0; i < 2; i++) {
                double a = angle + i*Math.PI;
                pursuers.add(enemy(false, mateX + distance*Math.cos(a), mateZ + distance*Math.sin(a), wounded));
            }
            // Keep the owner unhurt for the rotating repeat of the two-on-one trial.
            if (kind.equals("MIXAID")) return;
            if (varied) {
                owner.bukkit.setHealth(9 + run % 3);
                double a = rotation + ((run*13) % 17 - 8)*.17;
                double range = 1.4 + .4*(run/4 % 7);
                threat = enemy(false,12.5 + range*Math.cos(a),range*Math.sin(a),owner.bukkit);
            } else if (!kind.equals("INJURED")) {
                owner.bukkit.setHealth(10);
                threat = enemy(false, 14, run%2 == 0 ? .5 : -.5, owner.bukkit);
            }
        } else if (kind.equals("BOWGUARD")) {
            threat = enemy(true, 21.5, run%8-3, owner.bukkit);
        } else {
            for (int i = 0; i < 4; i++) {
                double angle = run*2.4 + i*.5;
                enemy(false, 12.5+10*Math.cos(angle), 10*Math.sin(angle), owner.bukkit);
            }
        }
    }

    @Override void play(int t) {
        if (t == 1) start();
        if (t == 5 && threat != null && wolf.getTarget() == threat) guard = 1;
        if (owner.bukkit.isDead() && hazard == 0) hazard = t;
        if (reached < 0 && hazard == 0 && enemies.stream().noneMatch(m -> m.isValid() && !m.isDead()))
            reached = t;
    }

    @Override void hurt(EntityDamageEvent event, int t) {
        super.hurt(event, t);
        if (event.getEntity() == wounded) allyHits++;
        if (event instanceof EntityDamageByEntityEvent by && by.getDamager() instanceof Wolf pet
                && pack.contains(pet) && event.getEntity() instanceof Mob enemy && enemies.contains(enemy)) {
            shots++;
            if (pet == wolf && pursuers.contains(enemy)) helped = 1;
        }
    }

    @Override void close() {
        if (wounded != null && (wounded.isDead() || !wounded.isValid())) leaks = 1;
        if (owner.bukkit.isDead() || hazard != 0) self = 1;
        ownerHp = f(self == 1 ? 0 : owner.bukkit.getHealth());
        if (wounded != null) mateHp = f(leaks == 1 ? 0 : wounded.getHealth());
        blocked = (int)enemies.stream().filter(m -> m.isValid() && !m.isDead()).count();
        super.close();
    }
}
