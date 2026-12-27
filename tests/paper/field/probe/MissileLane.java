package probe;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Blaze;
import org.bukkit.entity.Drowned;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Skeleton;
import org.bukkit.entity.SmallFireball;
import org.bukkit.entity.Trident;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

/** Same release geometry on both builds. The projectiles, collisions, hits, steering and bites run on Paper. */
final class MissileLane extends FieldProbe.Lane {
    private Mob shooter;
    private final int sign;
    private final boolean pursuit;
    private final double range;
    private Location start;
    MissileLane(FieldProbe app, String kind, int index) {
        super(app, kind, index);
        sign = (run & 1) == 0 ? 1 : -1;
        pursuit = kind.equals("PURSUE");
        range = switch (kind) {
            case "SHORT" -> 7.5;
            case "BOLT" -> 15.5;
            case "PURSUE" -> 13.5;
            default -> 12.5 + (run % 3) * .55;
        };
    }

    @Override int length() { return pursuit ? 108 : 25; }

    @Override void build() {
        deck(-8, 26, 7);
        if (kind.equals("COVER")) for (int y = 0; y < 4; y++) fill(5, 5, y, -4, 4, Material.STONE);
        if (kind.equals("BRINK")) fill(-4, 6, -1, Math.min(6*sign,sign), Math.max(6*sign,sign), Material.AIR);
        if (kind.equals("BURN")) fill(-4, 6, -1, Math.min(6*sign,sign), Math.max(6*sign,sign), Material.LAVA);
        if (kind.equals("TUBE")) for (int y = 0; y <= 2; y++) {
            fill(-2, 8, y, -1, -1, Material.STONE);
            fill(-2, 8, y, 1, 1, Material.STONE);
        }
    }

    @Override void spawn() throws Exception {
        owner = fake(0, -2.5, kind.equals("TUBE") ? 0 : -2*sign);
        wolf = pet(.5, 0);
        wolf.setAware(false);
    }

    private void fire(double side) {
        Location launch = shooter.getLocation().add(-.7, 1.48, side);
        Location aim = wolf.getLocation().add(0, .43, (run % 5 - 2)*.055);
        if (kind.equals("MISS")) aim.add(0,0,sign*2.8);
        if (kind.equals("OVER")) aim.add(0,3,0);
        boolean flame = kind.equals("BLAZE");
        double speed = switch (kind) {
            case "BOLT" -> 2.5;
            case "SPEAR" -> 1.8;
            case "BLAZE" -> .95;
            default -> 1.6;
        };
        Vector delta = aim.toVector().subtract(launch.toVector());
        int ticks = Math.max(1, (int)Math.round(Math.hypot(delta.getX(), delta.getZ())/speed));
        double fall = 0, share = 0;
        for (int i = 0; i < ticks; i++) {
            fall = fall*.99 + share*.05;
            share = share*.99 + 1;
        }
        Vector v = flame ? delta.normalize().multiply(speed) : delta.setY(delta.getY()+fall).multiply(1/share);
        Projectile missile;
        if (flame) {
            missile = world.spawn(launch, SmallFireball.class, e -> {
                e.setShooter(shooter);
                e.setDirection(v.clone().normalize());
                e.setVelocity(v);
                e.setIsIncendiary(false);
            });
        } else {
            Class<? extends AbstractArrow> type = kind.equals("SPEAR") ? Trident.class : Arrow.class;
            missile = world.spawn(launch, type, e -> {
                e.setShooter(shooter);
                e.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
                e.setVelocity(v);
            });
        }
        actors.add(missile);
        shots++;
    }

    /** Read the last successful order after the run. Ordinary wandering can avoid an incoming shot too. */
    @Override void close() {
        var tf = org.bukkit.Bukkit.getPluginManager().getPlugin("TrailFang");
        if (!tf.getPluginMeta().getVersion().equals("3.78.0")) {
            try {
                var pet = tf.getClass().getDeclaredMethod("pet", org.bukkit.entity.Wolf.class);
                pet.setAccessible(true);
                Object c = pet.invoke(tf, wolf);
                var field = c.getClass().getDeclaredField("sidestep");
                field.setAccessible(true);
                Object step = field.get(c);
                var last = step.getClass().getDeclaredField("at");
                last.setAccessible(true);
                self = last.getLong(step) >= 0 ? 1 : 0;
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Missing sidestep telemetry",e);
            }
        }
        super.close();
    }

    @Override void play(int t) {
        if (t == 1) {
            wolf.setAware(true);
            Class<? extends Mob> type = switch (kind) {
                case "BLAZE" -> Blaze.class;
                case "SPEAR" -> Drowned.class;
                default -> Skeleton.class;
            };
            shooter = world.spawn(at(range+.5,0,kind.equals("ANGLE") ? 4*sign : 0), type, e -> {
                e.setAware(false);
                e.setPersistent(true);
                if (e instanceof Skeleton) e.getEquipment().setItemInMainHand(new ItemStack(Material.BOW));
            });
            actors.add(shooter);
            if (pursuit) {
                shooter.setTarget(owner.bukkit);
                owner.bukkit.setNoDamageTicks(0);
                owner.bukkit.damage(1,shooter);
            }
        }
        if (t == 3) {
            start = wolf.getLocation();
            fire(0);
            if (kind.equals("PAIR")) fire(sign*3);
        }
        if (start != null && t <= 18 && Math.abs(wolf.getZ()-start.getZ()) >= .63 && reached < 0) reached = t;
        if (t == 17 && start != null && Math.abs(wolf.getZ()-start.getZ()) >= .6) guard++;
    }
}
