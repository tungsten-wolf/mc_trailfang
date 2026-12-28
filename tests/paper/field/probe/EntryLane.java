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
        "HUSKTURN","HUSKMOAT","HUSKBAR","HUSKREST","HUSKSWAP","HUSKFLANK",
        "AXEPASS","AXEGATE","AXENOOK","AXECLOSE","AXENOPAD","AXEBOX","AXESEALED","AXENEAR");
    private static final double X = 13.5;
    private final List<Wolf> pack = new ArrayList<>();
    private final List<Mob> foes = new ArrayList<>();
    private final double angle, gap;
    private final int layout;
    private final boolean waiting;
    final SpearTrial spear;
    final SpearCourse slope;
    final OwnerDodge footwork;
    private int firstTarget = -1;
    private double ownerDamage, packDamage;

    EntryLane(FieldProbe app, String kind, int index) {
        super(app,kind,index);
        layout = Integer.getInteger("trial.layout", run);
        spear = SpearTrial.SCENES.contains(kind) ? new SpearTrial(kind) : null;
        footwork = spear != null && OwnerDodge.enabled() ? new OwnerDodge(kind, run) : null;
        waiting = switch (kind) {
            case "HUSKPATROL","HUSKSPRINT","HUSKCROSS","HUSKGROUP","HUSKCOAT",
                "HUSKTURN","HUSKMOAT","HUSKBAR","HUSKREST" -> true;
            default -> false;
        };
        angle = corridor() || pocket() || patrol() || kind.equals("HUSKWALL") || kind.equals("HUSKSTEP") || kind.equals("HUSKBRIDGE")
            ? 0 : layout*2.399963229728653;
        int grade = Integer.getInteger("trial.spear_slope", 0);
        slope = spear != null && grade != 0 ? new SpearCourse(grade, angle) : null;
        gap = spear != null ? spear.distance(layout) : switch (kind) {
            case "AXEPASS","AXEGATE" -> 3.5 + .32*(layout % 12);
            case "AXENOOK","AXECLOSE","AXENOPAD","AXEBOX","AXESEALED","AXENEAR" -> back() + 1.8 + .17*(layout % 8);
            case "HUSKCLOSE" -> 1.35 + .15*(layout % 12);
            case "HUSKRUSH", "HUSKTRIO", "HUSKWALL", "HUSKBACK" -> 3.15 + .3*(layout % 12);
            case "HUSKPATROL","HUSKCROSS" -> 2.5 + .3*(layout % 12);
            case "HUSKSWAP","HUSKFLANK" -> 3.5 + .35*(layout % 6);
            case "HUSKGROUP","HUSKSPRINT" -> 5 + .35*(layout % 12);
            case "HUSKTURN","HUSKMOAT","HUSKBAR","HUSKREST" -> 8 + .15*(layout % 12);
            default -> 7.5 + .4*(layout % 12);
        };
    }

    private boolean patrol() {
        return kind.equals("HUSKREST") || kind.equals("HUSKTURN") || kind.equals("HUSKMOAT") || kind.equals("HUSKBAR");
    }

    private boolean corridor() { return kind.equals("AXEPASS") || kind.equals("AXEGATE"); }
    private boolean boxed() { return kind.equals("AXEBOX") || kind.equals("AXESEALED") || kind.equals("AXENEAR"); }
    private boolean pocket() { return boxed() || kind.equals("AXENOOK") || kind.equals("AXECLOSE") || kind.equals("AXENOPAD"); }
    private int back() { return kind.equals("AXECLOSE") || kind.equals("AXENEAR") ? 3 : 10; }

    @Override int length() { return 201; }

    @Override org.bukkit.Location at(double x, double y, double dz) {
        return super.at(x, y + (slope == null ? 0 : slope.support(x,dz,.31)), dz);
    }

    @Override void build() {
        if (slope != null) slope.build(this,false);
        else if (FieldProbe.WIDE && spear != null) deck(-25,51,38);
        else deck(-12,43,23);
        if (corridor()) {
            for (int y=0;y<=2;y++) for (int i : new int[]{-1,1}) fill(9,21,y,i,i,Material.STONE);
        } else if (pocket()) {
            int cell = (int)X + back();
            for (int y=0;y<=2;y++) {
                fill(cell-1,cell-1,y,-1,1,Material.STONE);
                for (int i : new int[]{-1,1}) fill(cell,cell+3,y,i,i,Material.STONE);
                if (boxed()) fill(cell+4,cell+4,y,-1,1,Material.STONE);
                if (kind.equals("AXENOPAD") || kind.equals("AXESEALED")) {
                    for (int i : new int[]{-1,1}) {
                        fill((int)X-1,(int)X+1,y,i,i,Material.STONE);
                        block((int)X+i,y,0,Material.STONE);
                    }
                }
            }
        } else if (kind.equals("HUSKMOAT")) {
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
        if (spear != null && owner.bukkit.getWorld() != world && !owner.bukkit.teleport(at(X,0,0)))
            throw new AssertionError("Cannot enter the test dimension");
        if (spear != null && spear.stimulus()) {
            wolf = friend(2.15, 0);
            return;
        }
        if (spear != null && spear.chase()) {
            wolf = friend(gap + 4.1 + .31 * Math.floorMod(layout / 5, 6), .22 * (Math.floorMod(layout / 30,7)-3));
            wolf.setHealth(7);
            return;
        }
        if (spear != null && spear.passing()) {
            double offset = .16 * (Math.floorMod(layout / 12, 5) - 2);
            if (kind.endsWith("MATE")) {
                wolf = friend(1.35, 0);
                friend(3.6, offset);
                friend(2.9, offset > 0 ? -2.35 : 2.35);
            } else wolf = friend(3.15, offset);
            return;
        }
        if (spear != null && spear.falling()) {
            double offset = kind.startsWith("PIGEDGE") ? 2.8 : .18 * Math.floorMod(layout / 12, 7);
            wolf = friend(gap - offset, 0);
            if (kind.equals("PIGWOUND") || kind.equals("PIGEDGELOW")) wolf.setHealth(20);
            return;
        }
        if (spear != null && spear.flank()) {
            wolf = friend(gap - 3.55 - .35 * (layout % 7), 0);
            double lead = switch (kind) {
                case "PIGREAR" -> gap + 2.3;
                case "PIGWING" -> gap - .35;
                default -> 1;
            };
            double offset = kind.equals("PIGREAR") ? .47 : kind.equals("PIGWING") ? 3.3 : 1.25;
            friend(lead, offset);
            friend(lead, -offset);
            return;
        }
        if (spear != null && kind.endsWith("TIP")) {
            // Leave both bodies room to spawn. No charge, cooldown or hit is scripted.
            double separation = (kind.startsWith("RIDER") ? 1.01 : .61) + .1 * (layout % 12);
            wolf = friend(gap - separation, 0);
            return;
        }
        if (spear != null && kind.endsWith("LINE")) {
            wolf = friend(1.2 + layout%8 * .25, 0);
            return;
        }
        if (corridor() || pocket()) {
            wolf = friend(pocket() ? back() : 1.1 + .12*(layout%11),0);
            return;
        }
        if (crossing()) {
            wolf = friend(gap,0);
            friend(-gap,0);
            return;
        }
        double a = layout*1.4142135623730951;
        wolf = kind.equals("HUSKBACK") ? friend(gap+2+layout%5,.8*Math.sin(a))
            : friend(2*Math.cos(a),(kind.equals("HUSKWALL") ? 1 : 2)*Math.sin(a));
        if (kind.equals("HUSKLOW") && Boolean.getBoolean("trial.start_wounded")) wolf.setHealth(15);
        if (kind.equals("HUSKCOAT"))
            wolf.getEquipment().setItem(org.bukkit.inventory.EquipmentSlot.BODY,new ItemStack(Material.WOLF_ARMOR));
        if (kind.equals("HUSKTRIO") || kind.equals("HUSKGROUP") || spear != null && kind.endsWith("PACK")) {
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
            case "AXECHASE","AXEPASS","AXEGATE","AXENOOK","AXECLOSE","AXENOPAD","AXEBOX","AXESEALED","AXENEAR" -> Vindicator.class;
            case "ZOMBIECHASE" -> Zombie.class;
            default -> Husk.class;
        };
        Mob m = EntryTrace.spawn(world,at(X+gap*Math.cos(dir),0,gap*Math.sin(dir)),type,layout,foes.size(),mob -> {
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
        if (spear != null) {
            double x = X+gap*Math.cos(angle), dz = gap*Math.sin(angle);
            double rise = slope == null ? 0 : slope.support(x,dz,kind.startsWith("RIDER") ? .71 : .31);
            foes.add(spear.spawn(this, super.at(x, spear.height(layout)+rise, dz), layout));
            if (kind.endsWith("BUSY")) {
                // A second attacker can occupy the defender before the charge.
                // Neither the wolf's focus nor the attacker's subsequent aim is forced.
                double side = (layout & 1) == 0 ? 1.62 : -1.62;
                var spot = at(X+3.8*Math.cos(angle)-side*Math.sin(angle), 0,
                    3.8*Math.sin(angle)+side*Math.cos(angle));
                var other = EntryTrace.spawn(world, spot, Husk.class, layout, 3, h -> {
                    h.setAdult();
                    h.getEquipment().clear();
                    h.setCanPickupItems(false);
                    h.setPersistent(true);
                });
                other.setTarget(wolf);
                actors.add(other);
                foes.add(other);
            }
            return;
        }
        if (crossing()) {
            // Two wolves face their own melee pursuer. No orders are assigned to the wolves.
            // In the second control a third mob rushes the owner from a different bearing.
            double behind = (layout%2==0?1:-1)*(.62+.12*((layout/2)%7));
            enemy(angle+behind);
            enemy(angle+Math.PI+behind);
            if (kind.equals("HUSKFLANK")) enemy(angle-Math.copySign(Math.PI*.5,behind));
        } else if (!waiting) {
            enemy(angle);
            if (kind.equals("HUSKPAIR")) enemy(angle+(layout%2==0?1.05:-1.05));
        }
        for (Mob m : foes) {
            m.setAware(true);
            if (patrol()) {
                // A route already in progress when the player draws aggro.
                if (!m.getPathfinder().moveTo(at(X+gap,0,layout%2==0?10:-10),1.0))
                    throw new AssertionError("Missing patrol path");
            }
            if (crossing() && foes.indexOf(m) < 2) m.setTarget(pack.get(foes.indexOf(m)));
            else m.setTarget(kind.equals("HUSKCROSS") || pocket() || kind.equals("AXEPASS") ? wolf : owner.bukkit);
        }
    }

    @Override void play(int t) {
        if (t == 1) {
            if (kind.equals("HUSKLOW") && !Boolean.getBoolean("trial.start_wounded")) wolf.setHealth(15);
            if (pocket()) wolf.setHealth(27 + layout%4);
            // No assigned defenders in the control for enemy navigation.
            if (!kind.equals("HUSKREST")) for (Wolf w : pack) w.setAware(true);
            release();
        }
        boolean sprint = kind.equals("HUSKSPRINT") || spear != null && kind.endsWith("RUN");
        int runTicks = spear == null ? 14 : Integer.getInteger("trial.run_ticks", 14);
        double pace = spear == null ? .27 : Double.parseDouble(System.getProperty("trial.run_speed", ".27"));
        // Stop scripted input at the first hit so it cannot overwrite the player's knockback.
        if (footwork == null && (sprint && t <= runTicks || kind.equals("HUSKWALK") && t <= 31)
                && ownerHits == 0 && !owner.bukkit.isDead()) {
            double step = (sprint ? pace : .17)*(t-1);
            owner.place(X+step*Math.cos(angle),Y,z+.5+step*Math.sin(angle),true);
        }
        if (spear != null) spear.ownerStep(this);
        if (footwork != null) footwork.see(this, foes.getFirst(), t);
        if (firstTarget < 0 && pack.stream().anyMatch(w -> foes.contains(w.getTarget()))) firstTarget = t;
        if (spear != null) spear.observe(this, t);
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
                && (foes.contains(e.getEntity()) || spear != null && e.getEntity() == spear.horse)) shots++;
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
