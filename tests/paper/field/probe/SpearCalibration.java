package probe;

import java.lang.reflect.Field;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.component.KineticWeapon;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Material;
import org.bukkit.craftbukkit.entity.CraftEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Piglin;
import org.bukkit.entity.Zombie;
import org.bukkit.entity.ZombieHorse;
import org.bukkit.inventory.ItemStack;

/**
 * Isolated calibration only, no wolf decisions. Invoke the server's real contact scan once
 * through the body's centre. This is never part of a fight or its statistics.
 */
final class SpearCalibration extends FieldProbe.Lane {
    private static final double[] DISTANCES = {.3, .5, .65, .69, .71, .85, .99, 1.1, 1.5, 2, 2.5, 2.7, 3};
    private static final int[] SPEEDS = {-6, -2, 0, 4, 7};
    private static final int[] DESCENT = {0, 10, 16, 24, 32, 40, 48, 52, 56, 60, 64, 66};
    private static final double[][] MOTION = {{0, 0}, {0, 5.9}, {0, -5.9}, {8, -8}, {8, -9}};
    private static final double[] DELTAS = {-1, 0, .25, .5, .6, .7, .75, .8, .85, .875, .89, .9, .91, .92,
        .95, 1, 1.1, 1.25, 1.42, 1.45, 1.5, 2, 3, 4};
    private String result;

    SpearCalibration(FieldProbe app, String kind, int index) {
        super(app, kind, index);
    }

    @Override int length() { return 1; }
    @Override void build() { deck(-12, 12, 12); }
    @Override void spawn() throws Exception {
        owner = fake(0, -8, -8);
        wolf = pet(.5, 0);
        wolf.setAware(false);
    }

    @Override void play(int t) {
        try { measure(); }
        catch (ReflectiveOperationException ex) { throw new IllegalStateException(ex); }
    }

    private void measure() throws ReflectiveOperationException {
        boolean parallel = kind.endsWith("PACE");
        boolean falling = kind.equals("GOLDFALL");
        double distance = parallel || falling ? 1.5 : DISTANCES[Math.floorMod(run, DISTANCES.length)];
        double stride = parallel ? 4 + 2 * Math.floorMod(run / DELTAS.length, 3) : 4;
        double receiving = parallel ? stride - DELTAS[Math.floorMod(run, DELTAS.length)]
            : SPEEDS[Math.floorMod(run / DISTANCES.length, SPEEDS.length)];
        boolean mounted = kind.startsWith("IRON");
        Mob fighter = mounted ? world.spawn(at(.5, 0, 0), Zombie.class, false, z -> z.setAdult())
            : world.spawn(at(.5, 0, 0), Piglin.class, false, p -> { p.setAdult(); p.setImmuneToZombification(true); });
        actors.add(fighter);
        fighter.setAware(false);
        fighter.getEquipment().clear();
        fighter.getEquipment().setItemInMainHand(new ItemStack(mounted ? Material.IRON_SPEAR : Material.GOLDEN_SPEAR));
        if (mounted) {
            var horse = world.spawn(at(.5, 0, 0), ZombieHorse.class, false, h -> h.setAdult());
            actors.add(horse);
            if (!horse.addPassenger(fighter)) throw new AssertionError("Missing mount");
        }
        var mob = (net.minecraft.world.entity.Mob)((CraftEntity)fighter).getHandle();
        var w = ((CraftEntity)wolf).getHandle();
        mob.setYRot(0);
        mob.setYHeadRot(0);
        mob.setXRot(falling ? 40 : 0);
        var target = mob.getEyePosition().add(0, -wolf.getHeight()*.5, distance);
        if (falling) target = mob.getEyePosition().add(mob.getHeadLookAngle().scale(distance))
            .add(0, -wolf.getHeight()*.5, 0);
        w.setPos(target.x,target.y,target.z);
        // Keep displacement of the reach segment zero while changing only the speed used for damage.
        Field motion = net.minecraft.world.entity.Entity.class.getDeclaredField("lastKnownSpeed");
        motion.setAccessible(true);
        double fall = DESCENT[Math.floorMod(run, DESCENT.length)];
        double[] wolfSpeed = MOTION[Math.floorMod(run / DESCENT.length, MOTION.length)];
        motion.set(mob.getRootVehicle(), falling ? new Vec3(0,-fall/20,0) : new Vec3(0,0,stride/20));
        motion.set(w, falling ? new Vec3(0,wolfSpeed[0]/20,wolfSpeed[1]/20) : new Vec3(0,0,receiving/20.));
        mob.setDeltaMovement(Vec3.ZERO);
        var item = mob.getMainHandItem();
        var charge = item.get(DataComponents.KINETIC_WEAPON);
        var range = mob.getAttackRangeWith(item);
        if (charge == null) throw new AssertionError("Missing spear");
        double forward = KineticWeapon.getMotion(mob).dot(mob.getLookAngle());
        double back = KineticWeapon.getMotion(w).dot(mob.getLookAngle());
        double hp = wolf.getHealth();
        charge.damageEntities(item, item.getUseDuration(mob)-charge.delayTicks()-1, mob,
                              net.minecraft.world.entity.EquipmentSlot.MAINHAND);
        result = kind + "," + run + "," + distance + "," + forward + "," + back + ","
            + range.effectiveMinRange(mob) + "," + range.effectiveMaxRange(mob) + "," + range.hitboxMargin() + ","
            + mob.getAttributeBaseValue(Attributes.ATTACK_DAMAGE) + "," + (double)charge.damageMultiplier() + ","
            + wolf.getWidth() + "," + (hp - wolf.getHealth())
            + (falling ? "," + fall + "," + wolfSpeed[0] + "," + wolfSpeed[1] + "," + hp : "");
    }

    @Override String header() {
        return "scene,run,centre,forward,receiving,min,max,margin,base,factor,width,hpLost"
            + (kind.equals("GOLDFALL") ? ",fall,up,z,hp" : "");
    }

    @Override String row() { return result; }
}
