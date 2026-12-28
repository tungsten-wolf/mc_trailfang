package probe;

import java.util.Set;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Husk;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import static probe.FieldProbe.Y;

/** Move the owner independently of yaw before revealing the mob. Never change
 * the wolf's path, target, attack speed or position after it spawns. */
final class DirectionLane extends FieldProbe.Lane {
    static final Set<String> SCENES = Set.of("WALKWAY","SPRINTWAY","LOOKBACKWAY","STRAFEWAY",
        "TURNWAY","CAVEWAY","VISIONWAY","HUNTWAY","LIVEWAY","BOTHWAY","REARWAY","CLOSEREARWAY",
        "HUNTREARWAY","HITREARWAY","PACKREARWAY","SIDEWAY","STILLWAY","STOPWAY","JOLTWAY",
        "HOLEWAY","WALLWAY","SNEAKWAY","TURNBACKWAY","FARWAY","CURVEWAY","HUNTRUNWAY");
    private static final double ORIGIN = 11.5;
    private static final int SHOW = 10;
    private final int sign;
    private final double speed;
    private Husk enemy, other;
    private int assigned = -1, last = -1, lit, vision, chosen, rearTicks, incidental;
    private double gap = -1, biteGap = -1;

    DirectionLane(FieldProbe app, String kind, int index) {
        super(app, kind, index);
        sign = (run & 1) == 0 ? 1 : -1;
        speed = sprint() ? .28 : kind.equals("SNEAKWAY") ? .09 : .20;
    }

    private boolean sprint() { return kind.equals("SPRINTWAY") || kind.equals("HUNTRUNWAY"); }

    @Override String header() {
        return "scene,run,light,nightVision,firstTarget,lastTarget,firstTargetGap,firstChoice,rearTicks,"
            + "incidental,firstBite,biteGap,bites,ownerHits,wolfHits,fallTicks,lost,ports";
    }

    @Override String row() {
        return String.join(",", kind, ""+run, ""+lit, ""+vision, ""+assigned, ""+last,
            f(gap), ""+chosen, ""+rearTicks, ""+incidental, ""+firstBite, f(biteGap),
            ""+bites, ""+ownerHits, ""+wolfHits, ""+falls, ""+lost, ""+ports);
    }

    @Override void build() {
        deck(-10, 34, 13);
        fill(-12, 38, 4, -14, 14, Material.STONE);
        if (!kind.equals("CAVEWAY") && !kind.equals("VISIONWAY")) {
            fill(2, 20, -1, -5, 5, Material.SEA_LANTERN);
        }
        if (kind.equals("WALLWAY")) {
            for (int h = 0; h < 4; h++) fill(11+5*sign, 11+5*sign, h, -13, 13, Material.STONE);
        }
        if (kind.equals("HOLEWAY")) block(11+2*sign,-1,0,Material.AIR);
    }

    @Override void spawn() throws Exception {
        owner = fake(0, x(0), dz(0));
        if (kind.equals("VISIONWAY"))
            owner.bukkit.addPotionEffect(new PotionEffect(PotionEffectType.NIGHT_VISION, 400, 0));
        wolf = pet(x(0) + sign * .5, dz(0) + .9);
        wolf.setAware(false);
    }

    private double x(int tick) {
        if (kind.equals("CURVEWAY")) return ORIGIN + sign * 4 * Math.sin(.05 * Math.min(tick-SHOW, 25));
        if (kind.equals("STILLWAY")) return ORIGIN;
        if (kind.equals("STOPWAY")) return ORIGIN + sign * speed * Math.min(0, tick - SHOW + 4);
        if (kind.equals("JOLTWAY")) return ORIGIN - (tick < SHOW ? sign * 4 : 0);
        if (kind.equals("TURNWAY") || kind.equals("TURNBACKWAY")) {
            int d = tick - SHOW + 4;
            return ORIGIN + sign * speed * (Math.min(0, d) -
                (kind.equals("TURNBACKWAY") ? Math.min(24, Math.max(0, d)) - 4 : 0));
        }
        int elapsed = Math.min(kind.equals("HOLEWAY") ? 5 : kind.equals("FARWAY") ? 12 :
            kind.equals("WALLWAY") ? 10 : 25, tick - SHOW);
        return ORIGIN + sign * speed * elapsed;
    }

    private double dz(int tick) {
        if (kind.equals("CURVEWAY")) return sign * 4 * (1 - Math.cos(.05 * Math.min(tick-SHOW, 25)));
        return kind.equals("TURNWAY") ? sign * speed * Math.clamp(tick - SHOW, -4, 22) : 0;
    }

    private Husk add(double dx, double dz, boolean hunter) {
        Husk h = world.spawn(at(ORIGIN + sign * dx, 0, sign * dz), Husk.class, mob -> {
            mob.setAdult();
            mob.getEquipment().clear();
            mob.setCanPickupItems(false);
            mob.setPersistent(true);
            if (!kind.equals("LIVEWAY")) mob.getAttribute(Attribute.MOVEMENT_SPEED).setBaseValue(0);
            if (!hunter) mob.getAttribute(Attribute.FOLLOW_RANGE).setBaseValue(2);
        });
        actors.add(h);
        if (hunter) h.setTarget(kind.equals("PACKREARWAY") ? wolf : owner.bukkit);
        return h;
    }

    private void reveal() {
        lit = owner.bukkit.getEyeLocation().getBlock().getLightLevel();
        vision = owner.bukkit.hasPotionEffect(PotionEffectType.NIGHT_VISION) ? 1 : 0;
        if (kind.equals("BOTHWAY")) other = add(-7, 0, false);
        boolean hostile = kind.startsWith("HUNT") || kind.equals("LIVEWAY") || kind.equals("PACKREARWAY");
        double dx = switch (kind) {
            case "STILLWAY", "STOPWAY", "JOLTWAY" -> 11.25;
            case "HOLEWAY" -> 12.7;
            case "CURVEWAY" -> 12.5;
            case "TURNWAY", "SIDEWAY" -> 0;
            case "CAVEWAY", "VISIONWAY" -> 14.8;
            case "FARWAY" -> 15.5;
            case "CLOSEREARWAY" -> -5.5;
            case "BOTHWAY" -> 9.25;
            case "TURNBACKWAY" -> 8.2;
            case "REARWAY" -> -8.2;
            default -> kind.contains("REAR") ? -9.25 : 13.5;
        };
        double dz = switch (kind) {
            case "TURNWAY" -> 12.8;
            case "SIDEWAY" -> 11.4;
            case "CURVEWAY" -> 5;
            default -> 0;
        };
        enemy = add(dx, dz, hostile);
        if (kind.equals("HITREARWAY")) owner.bukkit.damage(1, enemy);
    }

    @Override int length() {
        return switch (kind) {
            case "STILLWAY", "STOPWAY", "JOLTWAY", "WALLWAY", "HOLEWAY", "TURNBACKWAY", "REARWAY",
                    "FARWAY", "SNEAKWAY", "SIDEWAY" -> 66;
            default -> 170;
        };
    }

    @Override void play(int t) {
        if (t == 1) wolf.setAware(true);
        owner.place(x(t), Y, z + .5 + dz(t), true);
        owner.bukkit.setSprinting(sprint());
        owner.bukkit.setSneaking(kind.equals("SNEAKWAY"));
        if (kind.equals("LOOKBACKWAY")) owner.look(at(ORIGIN - sign * 17, 1.5, 0));
        if (kind.equals("STRAFEWAY")) owner.look(at(x(t), 1.5, 13));
        if (kind.equals("STILLWAY")) owner.look(at(ORIGIN + sign * 16, 1.5, (t%5-2)*3));
        if (t == SHOW) reveal();
        if (t < SHOW) return;
        if (firstBite < 0 && enemy.getTarget() == owner.bukkit && !kind.startsWith("HUNT")
                && !kind.equals("LIVEWAY") && !kind.equals("HITREARWAY") && !kind.equals("PACKREARWAY")) incidental++;
        if (wolf.getTarget() != enemy && (other == null || wolf.getTarget() != other)) return;
        if (assigned < 0) {
            assigned = t;
            gap = wolf.getTarget().getLocation().distance(owner.bukkit.getLocation());
            chosen = wolf.getTarget() == other ? -1 : 1;
        }
        if (wolf.getTarget() == other) rearTicks++;
        last = t;
    }

    @Override void hurt(org.bukkit.event.entity.EntityDamageEvent e, int tick) {
        super.hurt(e, tick);
        if (biteGap < 0 && firstBite == tick)
            biteGap = e.getEntity().getLocation().distance(owner.bukkit.getLocation());
    }
}
