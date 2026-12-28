package probe;

import io.papermc.paper.datacomponent.DataComponentTypes;
import java.util.Set;
import org.bukkit.Material;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Wolf;
import org.bukkit.entity.Zombie;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/**
 * Switch a single piece of evidence while keeping the threats and positions fixed.
 * The opening hit is a real damage event. Set health after it so all loadouts start
 * the decision at the same health. Only LIVE and DUAL use mobile hostile mobs.
 */
final class TriageLane extends FieldProbe.Lane {
    static final Set<String> SCENES = Set.of("TALONE","THEALTHY","TDANGER","TBARE","TPLATE","TCOAT",
        "TFRAY","TABSORB","TORDER","THELD","TFIT","TSWAP","TSELF","TARMED","TLOW","TLIVE","TDUAL");
    private final int sign;
    private final boolean mobile, pair, hunted;
    private Wolf mate, second;
    private Zombie assailant, threat, hunter;
    private int switches, last;
    TriageLane(FieldProbe app, String kind, int index) {
        super(app, kind, index);
        sign = run % 2 == 0 ? 1 : -1;
        mobile = kind.equals("TLIVE") || kind.equals("TDUAL");
        pair = kind.equals("TFIT") || kind.equals("TSWAP") || kind.equals("TDUAL");
        hunted = kind.equals("TSELF") || kind.equals("TARMED") || kind.equals("TLOW");
    }
    @Override void build() { deck(-11, 20, 13); }
    @Override int length() { return mobile ? 105 : 45; }

    private Zombie attacker(double x, double dz, LivingEntity victim) {
        Zombie m = world.spawn(at(x,0,dz*sign), Zombie.class, e -> {
            e.setAdult();
            e.setAware(mobile || victim == owner.bukkit);
            if (!mobile) e.getAttribute(org.bukkit.attribute.Attribute.MOVEMENT_SPEED).setBaseValue(0);
            e.setPersistent(true);
            e.setCanPickupItems(false);
            e.getEquipment().clear();
        });
        actors.add(m);
        m.setTarget(victim);
        return m;
    }

    private static void armor(Wolf w, boolean frayed) {
        ItemStack coat = new ItemStack(Material.WOLF_ARMOR);
        if (frayed) coat.setData(DataComponentTypes.DAMAGE, coat.getData(DataComponentTypes.MAX_DAMAGE)-1);
        w.getEquipment().setItem(EquipmentSlot.BODY, coat, true);
    }

    @Override void spawn() throws Exception {
        owner = fake(0, 1.5, 0);
        wolf = pet(.5, pair ? -1.2*sign : 0);
        mate = pet(-4.5, 0);
        wolf.setAware(false);
        mate.setAware(false);
        if (pair) {
            second = pet(.5,1.2*sign);
            second.setAware(false);
            armor(kind.equals("TFIT") ? wolf : second, false);
        }
        if (hunted) wolf.setHealth(kind.equals("TLOW") ? 10 : 20);
        mate.setHealth(Math.min(40, startingHealth()+2));
        if (kind.equals("TARMED")) armor(wolf,false);
        if (kind.equals("THELD")) wolf.setLeashHolder(owner.bukkit);
        if (Set.of("TPLATE","TCOAT","TFRAY","TABSORB").contains(kind)) {
            var inv = owner.bukkit.getInventory();
            inv.setHelmet(new ItemStack(Material.DIAMOND_HELMET));
            inv.setChestplate(new ItemStack(Material.DIAMOND_CHESTPLATE));
            inv.setLeggings(new ItemStack(Material.DIAMOND_LEGGINGS));
            inv.setBoots(new ItemStack(Material.DIAMOND_BOOTS));
        }
    }

    private double startingHealth() {
        return switch(kind) {
            case "THEALTHY" -> 38;
            case "TBARE","TPLATE","TCOAT","TFRAY","TABSORB" -> 14;
            case "TLIVE","TDUAL" -> 15;
            default -> 10;
        };
    }

    private void start() {
        wolf.setAware(true);
        mate.setAware(true);
        if (pair) second.setAware(true);
        assailant = attacker(-6,0,mate);
        if (!kind.equals("TALONE") && !kind.equals("TLIVE") && !hunted) {
            threat = attacker(4.1,0,owner.bukkit);
            if (!kind.equals("TORDER")) {
                owner.bukkit.setNoDamageTicks(0);
                owner.bukkit.damage(1,threat);
            } else threat.damage(1,owner.bukkit);
            owner.bukkit.setHealth(switch(kind) {
                case "TDANGER" -> 5;
                case "TBARE","TPLATE","TCOAT","TFRAY","TABSORB" -> 10;
                default -> 20;
            });
        }
        if (hunted) {
            hunter = attacker(.5,1.6,wolf);
            wolf.setNoDamageTicks(0);
            wolf.damage(2,hunter);
            wolf.setHealth(kind.equals("TLOW") ? 8 : 18);
        }
        mate.setNoDamageTicks(0);
        mate.damage(2,assailant);
        mate.setHealth(startingHealth());
        if (kind.equals("TCOAT") || kind.equals("TFRAY")) armor(mate,kind.equals("TFRAY"));
        if (kind.equals("TABSORB")) {
            mate.getAttribute(org.bukkit.attribute.Attribute.MAX_ABSORPTION).setBaseValue(16);
            mate.setAbsorptionAmount(14);
            if (mate.getAbsorptionAmount() < 13) throw new AssertionError("No absorption");
        }
    }

    private int decision(Wolf pet) {
        var target = pet.getTarget();
        if (target == null) return 0;
        return target == assailant ? 1 : target == threat ? 2 : target == hunter ? 3 : 4;
    }

    @Override void play(int t) {
        if (t == 1) start();
        if (t <= 5 && threat != null && !mobile) {
            if (threat.getTarget() != owner.bukkit) throw new AssertionError("Owner no longer threatened");
            if (!threat.isAware()) throw new AssertionError("Attacker not alert");
        }
        int which = decision(wolf);
        if (Boolean.getBoolean("trace") && index == 1 && t%2==0) app.getLogger().info("WOUNDED " + kind + " " + t
            + " x=" + f(mate.getX()) + " z=" + f(mate.getZ()-z-.5) + " choice=" + decision(mate)
            + " ally=" + which + " chased=" + (assailant.getTarget()==mate));
        if (t == 15 && pair && decision(second) == 1 && which == 1) struck++;
        if (t == 5) {
            helped = which == 1 ? 1 : 0;
            guard = which == 2 ? 1 : 0;
            self = which == 3 ? 1 : 0;
            if (pair) {
                hazard = decision(second) == 1 ? 1 : 0;
                blocked = decision(second) == 2 ? 1 : 0;
            }
        }
        if (t >= 5 && t <= 20 && which > 0) {
            if (last > 0 && which != last) switches++;
            last = which;
        }
        if (Boolean.getBoolean("trace") && index == 0 && (t == 5 || t == 15 || t == 30)) {
            app.getLogger().info("TRIAGE " + kind + " " + t + " focus=" + which + " next="
                + (pair ? decision(second) : 0) + " ally=" + mate.getHealth() + " owner=" + owner.bukkit.getHealth()
                + " hunted=" + (assailant.getTarget()==mate) + " tamed=" + wolf.isTamed());
        }
    }

    @Override void hurt(EntityDamageEvent e, int t) {
        super.hurt(e,t);
        if (e.getEntity() == mate) {
            allyHits++;
            if (Boolean.getBoolean("trace") && t>1) app.getLogger().info("MATE " + kind + " " + run + " " + t
                + " cause=" + e.getCause() + " damage=" + e.getFinalDamage()
                + " from=" + (e instanceof EntityDamageByEntityEvent by ?
                (by.getDamager() == assailant ? "pursuer" : by.getDamager() == threat ? "threat" : by.getDamager().getType()) : "-")
                + " target=" + decision(wolf) + " gap=" + f(mate.getLocation().distance(assailant.getLocation())));
        }
        if (e.getEntity() == assailant && e instanceof EntityDamageByEntityEvent b
                && (b.getDamager() == wolf || b.getDamager() == second)) {
            if (reached < 0) reached = t;
            shots++;
        }
    }

    @Override void close() {
        leaks = switches;
        super.close();
    }
}
