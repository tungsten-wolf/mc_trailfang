package probe;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.bukkit.Material;
import org.bukkit.entity.Husk;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Vindicator;
import org.bukkit.entity.Wolf;
import org.bukkit.entity.Zombie;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;
import static probe.FieldProbe.Y;

/** Immediate melee pressure at normal mob speed. Set each target just once, on release. */
final class EntryLane extends FieldProbe.Lane {
    static final Set<String> SCENES = Set.of("HUSKCHASE","HUSKRUSH","HUSKCLOSE","HUSKBACK",
        "HUSKWALK","HUSKTRIO","HUSKPAIR","HUSKWALL","HUSKLOW","ZOMBIECHASE","AXECHASE",
        "HUSKPATROL","HUSKSPRINT","HUSKCROSS","HUSKGROUP","HUSKBRIDGE","HUSKSTEP","HUSKCOAT",
        "HUSKTURN","HUSKMOAT","HUSKBAR","HUSKREST","HUSKSWAP","HUSKFLANK");
    private static final double X = 13.5;
    private final List<Wolf> pack = new ArrayList<>();
    private final List<Mob> foes = new ArrayList<>();
    private final double angle, gap;
    private final boolean waiting;
    private int firstTarget = -1;
    private double ownerDamage, packDamage;

    EntryLane(FieldProbe app, String kind, int index) {
        super(app,kind,index);
        waiting = switch (kind) {
            case "HUSKPATROL","HUSKSPRINT","HUSKCROSS","HUSKGROUP","HUSKCOAT",
                "HUSKTURN","HUSKMOAT","HUSKBAR","HUSKREST" -> true;
            default -> false;
        };
        angle = patrol() || kind.equals("HUSKWALL") || kind.equals("HUSKSTEP") || kind.equals("HUSKBRIDGE")
            ? 0 : run*2.399963229728653;
        gap = switch (kind) {
            case "HUSKCLOSE" -> 1.35 + .15*(run % 12);
            case "HUSKRUSH", "HUSKTRIO", "HUSKWALL", "HUSKBACK" -> 3.15 + .3*(run % 12);
            case "HUSKPATROL","HUSKCROSS" -> 2.5 + .3*(run % 12);
            case "HUSKSWAP","HUSKFLANK" -> 3.5 + .35*(run % 6);
            case "HUSKGROUP","HUSKSPRINT" -> 5 + .35*(run % 12);
            case "HUSKTURN","HUSKMOAT","HUSKBAR","HUSKREST" -> 8 + .15*(run % 12);
            default -> 7.5 + .4*(run % 12);
        };
    }

    private boolean patrol() {
        return kind.equals("HUSKREST") || kind.equals("HUSKTURN") || kind.equals("HUSKMOAT") || kind.equals("HUSKBAR");
    }

    @Override int length() { return 201; }

    @Override void build() {
        deck(-12,43,23);
        if (kind.equals("HUSKMOAT")) {
            fill(16,19,-1,-23,23,Material.AIR);
        } else if (kind.equals("HUSKBAR")) {
            for (int y=0;y<=2;y++) fill(17,17,y,-23,23,Material.STONE);
        } else if (kind.equals("HUSKBRIDGE")) {
            for (int i : new int[]{-2,2}) {
                fill(16,30,-1,i,i,Material.AIR);
                fill(16,30,-2,i,i,Material.LAVA);
            }
        } else if (kind.equals("HUSKSTEP")) {
            fill(17,17,0,-7,7,Material.STONE);
        } else if (kind.equals("HUSKWALL")) {
            for (int i : new int[]{-2,2})
                for (int y=0;y<=2;y++) fill(5,21,y,i,i,Material.STONE);
            for (int y=0;y<=2;y++) fill(21,21,y,-1,1,Material.STONE);
        }
    }

    @Override void clean() {
        if (kind.equals("HUSKBAR")) for (int y=0;y<=2;y++) fill(17,17,y,-23,23,Material.AIR);
        super.clean();
        for (int dz : new int[]{-23,15}) fill(-12,43,-1,dz,dz+8,Material.AIR);
    }

    private Wolf friend(double along, double side) {
        Wolf w = pet(X+along*Math.cos(angle)-side*Math.sin(angle),along*Math.sin(angle)+side*Math.cos(angle));
        w.setAware(false);
        pack.add(w);
        return w;
    }

    @Override void spawn() throws Exception {
        owner = fake(0,X,0);
        if (crossing()) {
            wolf = friend(gap,0);
            friend(-gap,0);
            return;
        }
        double a = run*1.4142135623730951;
        wolf = kind.equals("HUSKBACK") ? friend(gap+2+run%5,.8*Math.sin(a))
            : friend(2*Math.cos(a),(kind.equals("HUSKWALL") ? 1 : 2)*Math.sin(a));
        if (kind.equals("HUSKCOAT"))
            wolf.getEquipment().setItem(org.bukkit.inventory.EquipmentSlot.BODY,new ItemStack(Material.WOLF_ARMOR));
        if (kind.equals("HUSKTRIO") || kind.equals("HUSKGROUP")) {
            friend(2*Math.cos(a+2.094),2*Math.sin(a+2.094));
            friend(2*Math.cos(a-2.094),2*Math.sin(a-2.094));
        }
        if (waiting) {
            enemy(angle);
            if (kind.equals("HUSKGROUP")) {
                enemy(angle+1.20);
                enemy(angle-1.20);
            }
        }
    }

    private void enemy(double dir) {
        Class<? extends Mob> type = switch (kind) {
            case "AXECHASE" -> Vindicator.class;
            case "ZOMBIECHASE" -> Zombie.class;
            default -> Husk.class;
        };
        Mob m = EntryTrace.spawn(world,at(X+gap*Math.cos(dir),0,gap*Math.sin(dir)),type,run,foes.size(),mob -> {
            if (mob instanceof Zombie zombie) zombie.setAdult();
            mob.getEquipment().clear();
            if (mob instanceof Vindicator) mob.getEquipment().setItemInMainHand(new ItemStack(Material.IRON_AXE));
            mob.setCanPickupItems(false);
            mob.setPersistent(true);
        });
        EntryTrace.mount(m);
        actors.add(m);
        foes.add(m);
        if (waiting) m.setAware(false);
    }

    private boolean crossing() {
        return kind.equals("HUSKSWAP") || kind.equals("HUSKFLANK");
    }

    private void release() {
        if (crossing()) {
            // Two wolves face their own melee pursuer. No orders are assigned to the wolves.
            // In the second control a third mob rushes the owner from a different bearing.
            double behind = (run%2==0?1:-1)*(.62+.12*((run/2)%7));
            enemy(angle+behind);
            enemy(angle+Math.PI+behind);
            if (kind.equals("HUSKFLANK")) enemy(angle-Math.copySign(Math.PI*.5,behind));
        } else if (!waiting) {
            enemy(angle);
            if (kind.equals("HUSKPAIR")) enemy(angle+(run%2==0?1.05:-1.05));
        }
        for (Mob m : foes) {
            m.setAware(true);
            if (patrol()) {
                // A route already in progress when the player draws aggro.
                if (!m.getPathfinder().moveTo(at(X+gap,0,run%2==0?10:-10),1.0))
                    throw new AssertionError("Missing patrol path");
            }
            if (crossing() && foes.indexOf(m) < 2) m.setTarget(pack.get(foes.indexOf(m)));
            else m.setTarget(kind.equals("HUSKCROSS") ? wolf : owner.bukkit);
        }
    }

    @Override void play(int t) {
        if (t == 1) {
            if (kind.equals("HUSKLOW")) wolf.setHealth(15);
            // No assigned defenders in the control for enemy navigation.
            if (!kind.equals("HUSKREST")) for (Wolf w : pack) w.setAware(true);
            release();
        }
        boolean sprint = kind.equals("HUSKSPRINT");
        // Stop scripted input at the first hit so it cannot overwrite the player's knockback.
        if ((sprint && t <= 14 || kind.equals("HUSKWALK") && t <= 31)
                && ownerHits == 0 && !owner.bukkit.isDead()) {
            double step = (sprint ? .27 : .17)*(t-1);
            owner.place(X+step*Math.cos(angle),Y,z+.5+step*Math.sin(angle),true);
        }
        if (firstTarget < 0 && pack.stream().anyMatch(w -> foes.contains(w.getTarget()))) firstTarget = t;
        if (owner.bukkit.isDead() && hazard == 0) hazard = t;
        if (reached < 0 && foes.stream().allMatch(Mob::isDead)) reached = t;
    }

    @Override void hurt(EntityDamageEvent e, int t) {
        super.hurt(e,t);
        if (e.getEntity() == owner.bukkit) ownerDamage += e.getFinalDamage();
        if (pack.contains(e.getEntity())) {
            if (e.getEntity() != wolf) allyHits++;
            packDamage += e.getFinalDamage();
        }
        if (e instanceof EntityDamageByEntityEvent hit && pack.contains(hit.getDamager())
                && foes.contains(e.getEntity())) shots++;
    }

    @Override void close() {
        ownerHp = f(owner.bukkit.getHealth());
        self = owner.bukkit.isDead() ? 1 : 0;
        blocked = (int)foes.stream().filter(e -> !e.isDead()).count();
        super.close();
    }

    @Override String header() { return HEADER+",firstTarget,ownerDamage,packDamage"; }
    @Override String row() { return super.row()+","+firstTarget+","+f(ownerDamage)+","+f(packDamage); }
}
