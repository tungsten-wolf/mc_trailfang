package probe;

import java.util.Set;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Husk;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Wolf;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;

/** Hold one variable at a time fixed for an approach. FuseLane separately runs
 * live creepers. No changes to attack, goal selection or combat cooldowns. */
final class ContactLane extends FieldProbe.Lane {
    static final Set<String> SCENES = Set.of("LUNGEROOM","LUNGEOPEN","LUNGEWOUND","LUNGEARMED","LUNGESELF",
        "LUNGECROWD","LUNGEEDGE","LUNGESTEP","BOMBCALM","BOMBFRONT","BOMBSELF","BOMBMATE","BOMBTURN",
        "BOMBNAME","BOMBWALL","BOMBSIT");
    private final double side;
    private Mob mob;
    private Wolf mate;
    private int lunges, facing, allyBites, targetedBites, pursuit, samples;
    private int freshAir, hitAir, hurtAt = -100, matched, selfPursuit;
    private long previous = -1;
    private double closest = 99, base = -1, after = -1;
    private int checkAt;

    ContactLane(FieldProbe app, String kind, int index) {
        super(app, kind, index);
        side = (run%2 == 0 ? 1 : -1) * (.15+(run/2%4)*.15);
    }

    @Override int length() { return 75; }

    @Override void build() {
        deck(-10,23,10);
        if (kind.equals("LUNGEEDGE")) fill(3,8,-1,1,5,Material.AIR);
        if (kind.equals("LUNGESTEP")) fill(4,12,0,-6,6,Material.STONE);
        if (kind.equals("BOMBWALL")) for (int i = 0; i < 4; i++) fill(4,4,i,-9,9,Material.STONE);
    }

    @Override void spawn() throws Exception {
        owner = fake(0,.5,0);
        owner.look(at(10,1.6,0));
        wolf = pet(1.8,kind.equals("LUNGEEDGE") ? .17 : side);
        wolf.setAware(false);
        if (kind.equals("LUNGEWOUND")) wolf.setHealth(23);
        if (kind.equals("BOMBSIT")) wolf.setSitting(true);
        if (kind.equals("BOMBMATE")) {
            mate = pet(2.5,-side);
            mate.setAware(false);
        }
    }

    private Husk husk(double x, double z) {
        Husk h = world.spawn(at(x,kind.equals("LUNGESTEP") ? 1 : 0,z),Husk.class,false,e -> {
            e.setAdult();
            e.setPersistent(true);
            e.getEquipment().clear();
            if (kind.equals("LUNGEARMED")) e.getEquipment().setItemInMainHand(ItemStack.of(Material.DIAMOND_AXE));
            // Keep the target reachable and walking. A mob with awareness
            // disabled is intentionally excluded by the threat check.
            e.getAttribute(Attribute.MOVEMENT_SPEED).setBaseValue(kind.equals("LUNGEROOM") ? .015 : .045);
        });
        actors.add(h);
        h.setTarget(kind.equals("LUNGESELF") ? wolf : owner.bukkit);
        return h;
    }

    @Override void play(int t) {
        if (t == 1) {
            wolf.setAware(true);
            if (mate != null) mate.setAware(true);
            if (kind.startsWith("BOMB")) {
                mob = world.spawn(at(7.1+Math.abs(side),0,0),Creeper.class,c -> {
                    c.setAware(false);
                    c.setPersistent(true);
                    if (kind.equals("BOMBNAME")) c.customName(net.kyori.adventure.text.Component.text("Protected"));
                });
                actors.add(mob);
                if (kind.equals("BOMBFRONT")) mob.setTarget(owner.bukkit);
                if (kind.equals("BOMBSELF")) mob.setTarget(wolf);
                if (mate != null) mob.setTarget(mate);
            } else {
                mob = husk(kind.equals("LUNGEROOM") ? 6.03 + .08*(run%5) : 5.05+(run%5)*.11,0);
                if (kind.equals("LUNGECROWD")) husk(5.95,1.7);
            }
        }
        if (kind.equals("BOMBTURN") && t == 11) mob.setTarget(wolf);
        if (mob.isValid()) {
            if (mob.getTarget() == wolf) facing++;
            if (mob instanceof Creeper && mob.getTarget() == (switch (kind) {
                case "BOMBSELF" -> wolf;
                case "BOMBTURN" -> t >= 11 ? wolf : null;
                case "BOMBMATE" -> mate;
                case "BOMBFRONT" -> owner.bukkit;
                default -> null;
            })) matched++;
            if (t == checkAt) after = mob.getLocation().distance(owner.bukkit.getLocation());
            if (wolf.isValid()) closest = Math.min(closest,wolf.getLocation().distance(mob.getLocation()));
        }
    }

    @Override void sample(int t) {
        int before = jumps;
        super.sample(t);
        if (!wolf.isValid()) return;
        if (jumps != before) {
            if (t-hurtAt <= 2) hitAir++;
            else freshAir++;
        }
        try {
            var c = ChoiceLane.pet(wolf);
            if (c == null) return;
            samples++;
            if (ChoiceLane.read(c,"intercept") == mob || wolf.getTarget() == mob) {
                pursuit++;
                if (mob.getTarget() == wolf && t > 11) selfPursuit++;
            }
            var leap = ChoiceLane.read(ChoiceLane.read(c,"goal"),"leap");
            long at = (Long)ChoiceLane.read(leap,"started");
            if (at >= 0 && at != previous) {
                lunges++;
                previous = at;
            }
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    @Override void hurt(EntityDamageEvent e, int tick) {
        super.hurt(e,tick);
        if (e.getEntity() == wolf) hurtAt = tick;
        if (e.getEntity() == mob && e instanceof EntityDamageByEntityEvent hit && hit.getDamager() instanceof Wolf w) {
            if (mate != null && w == mate) allyBites++;
            if (mob.getTarget() == w) targetedBites++;
            if (w == wolf && base < 0) {
                base = mob.getLocation().distance(owner.bukkit.getLocation());
                checkAt = tick + 4;
            }
        }
    }

    @Override String header() {
        return HEADER+",observations,lunges,enemyTracking,pursuitTicks,allyBites,targetedBites,nearest,biteRange,afterRange"
            +",freshAir,hitAir,matchedTarget,selfPursuit";
    }
    @Override String row() {
        return super.row()+","+samples+","+lunges+","+facing+","+pursuit+","+allyBites+","+targetedBites+","
            +f(closest)+","+f(base)+","+f(after)+","+freshAir+","+hitAir+","+matched+","+selfPursuit;
    }
}
