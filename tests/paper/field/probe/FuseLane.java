package probe;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.minecraft.world.InteractionHand;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Wolf;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;

/** Actual creeper AI, fuse, server damage and knockback. Only block damage is suppressed. */
final class FuseLane extends FieldProbe.Lane {
    static final Set<String> SCENES = Set.of("NEARFUSE","CLOSEFUSE","EDGEFUSE","LETHALFUSE","POWERFUSE",
        "RUNFUSE","LATEFUSE","BIGFUSE","QUICKFUSE","BACKSTOP","TWOFUSES","HOLDFUSE","DROPFUSE",
        "SHIELDFUSE","TINYFUSE","TANKFUSE","WALLFUSE","NAMEFUSE","SITFUSE","WEAKFUSE","CANCELFUSE",
        "COOLFUSE","FRONTFUSE","REARFUSE","CHASEFUSE","TEAMFUSE","CHARGEFRONT","FALLFUSE","TIGHTFUSE",
        "TAGCHASE","TAGFRONT","TAGPOWER","CALMFREE","CALMHELD","CALMSTART","CALMBLOCK",
        "LITFREE","LITHELD","LITSTART","LITBLOCK","LITLOWER","LITTURN");
    private final List<Wolf> pack = new ArrayList<>();
    private final boolean live, charged, shield;
    private final int switchAt, pursueAt;
    private final int fixedTag = Integer.getInteger("fixed.tag", -1);
    private int held;
    private final boolean shieldTest;
    private int covering, active, equipped;
    private final double gap, side;
    private Creeper bomb, other;
    private int grounded, fired=-1, boom=-1, onFuse, otherHit, died, refused, left=-1, heldTicks;
    private double initial, finalGap=-1, ownerDamage, nearest=100, maxGap, health;
    private int aimedBites, litCounter, chasingWolf, chasingOwner, leadingHome;

    FuseLane(FieldProbe app, String kind, int index) {
        super(app,kind,index);
        shieldTest=kind.startsWith("CALM") || kind.startsWith("LIT");
        // In a separate stress test only, hold the targeting choice for a
        // range of times, including long pursuits beyond the owner.
        // Keep each observation's run number distinct even for repeated layouts.
        int layout = fixedTag >= 0 ? fixedTag : run;
        switchAt=kind.startsWith("TAG") ? 26+4*((layout/2)%16) : -1;
        pursueAt=kind.equals("TAGCHASE") ? 12 : 19;
        live=switchAt>0 || Set.of("FRONTFUSE","REARFUSE","CHASEFUSE","TEAMFUSE","CHARGEFRONT").contains(kind);
        charged=Set.of("POWERFUSE","RUNFUSE","CHARGEFRONT","TWOFUSES","LATEFUSE","TIGHTFUSE","FALLFUSE","TAGPOWER").contains(kind);
        shield=Set.of("HOLDFUSE","DROPFUSE","SHIELDFUSE").contains(kind);
        side=(layout&1)==0 ? 1 : -1;
        gap=(switch(kind) {
            case "CALMFREE","CALMHELD","CALMSTART","CALMBLOCK" -> 6.6;
            case "LITFREE","LITHELD","LITSTART","LITBLOCK","LITLOWER","LITTURN" -> 3.28;
            case "FRONTFUSE","REARFUSE","TEAMFUSE","TAGFRONT" -> 8.5;
            case "CHARGEFRONT","TAGPOWER" -> 9.0;
            case "CHASEFUSE","TAGCHASE" -> 5.2;
            case "TWOFUSES" -> 4.5;
            case "TINYFUSE","TANKFUSE","LETHALFUSE" -> 4.72;
            case "BIGFUSE","RUNFUSE","POWERFUSE","LATEFUSE","FALLFUSE" -> 5.8;
            case "TIGHTFUSE" -> 2.2;
            case "EDGEFUSE" -> 4.04;
            case "WALLFUSE" -> 2.76;
            case "NEARFUSE" -> 1.55;
            case "BACKSTOP" -> 3.05;
            case "HOLDFUSE","DROPFUSE","SHIELDFUSE" -> 3.28;
            default -> 2.58;
        }) + .055*((layout/2)%3);
    }

    @Override String header() {
        return "scene,run,initialGap,firstFuse,firstBite,remaining,bites,fuseBites,otherBites,refused,"
            +"exploded,blastGap,maxGap,minGap,ownerDamage,ownerDied,wolfDamage,lost,shieldTicks,health,ports,grounded,"
            +"aimedBites,litCounter,chasingWolf,chasingOwner,leadingHome"+(switchAt>0?",switchAt,forcedTarget":"")
            +(shieldTest?",equipped,activeItem,covering":"")+(fixedTag>=0?",tagLayout":"");
    }

    @Override String row() {
        return String.join(",",kind,""+run,f(initial),""+fired,""+firstBite,""+left,""+bites,
            ""+onFuse,""+otherHit,""+refused,""+boom,f(finalGap),f(maxGap),f(nearest),f(ownerDamage),
            ""+died,f(damage),""+lost,""+heldTicks,f(health),""+ports,""+grounded,
            ""+aimedBites,""+litCounter,""+chasingWolf,""+chasingOwner,""+leadingHome)
            +(switchAt>0?","+switchAt+","+held:"")+(shieldTest?","+equipped+","+active+","+covering:"")
            +(fixedTag>=0?","+fixedTag:"");
    }

    @Override void build() {
        deck(-12,34,14);
        if (kind.equals("WALLFUSE")) for (int h=0; h<=3; h++) fill(1,1,h,-6,6,Material.OBSIDIAN);
        if (kind.equals("BACKSTOP")) for (int h=0; h<=3; h++) fill(4,4,h,-3,3,Material.OBSIDIAN);
    }

    private Wolf add(double x, double z) {
        Wolf w=pet(x,z);
        w.setAware(false);
        pack.add(w);
        return w;
    }

    @Override void spawn() throws Exception {
        owner=fake(0,.5,0);
        owner.look(at(kind.equals("REARFUSE")?-10:14,1.6,0));
        if (shield || shieldTest && !kind.endsWith("FREE"))
            owner.bukkit.getInventory().setItemInMainHand(ItemStack.of(Material.SHIELD));
        if (kind.equals("TANKFUSE")) owner.bukkit.getInventory().setArmorContents(new ItemStack[]{
            ItemStack.of(Material.NETHERITE_BOOTS),ItemStack.of(Material.NETHERITE_LEGGINGS),
            ItemStack.of(Material.NETHERITE_CHESTPLATE),ItemStack.of(Material.NETHERITE_HELMET)});
        if (kind.equals("LETHALFUSE")) owner.bukkit.setHealth(5);
        health=owner.bukkit.getHealth();
        double x=live || kind.startsWith("CALM") || kind.equals("RUNFUSE") || kind.equals("LATEFUSE") ? 1.5 : gap+.5-.9;
        if (kind.equals("WALLFUSE")) x=2.45;
        wolf=add(x,side*.62);
        if (kind.equals("SITFUSE")) wolf.setSitting(true);
        if (kind.equals("WEAKFUSE")) wolf.setHealth(5);
        if (kind.equals("TEAMFUSE") || kind.equals("CANCELFUSE")) {
            add(x,-side*.66);
            add(x+.89,-side*1.09);
        }
        // Let the server resolve contact with the floor before lighting a standing
        // creeper. FALLFUSE separately covers the instant it drops into reach.
        bomb=spawnBomb(.5+gap,0,charged);
        if (kind.equals("TWOFUSES")) {
            other=spawnBomb(.5+gap-.92,side*1.40,false);
            other.setExplosionRadius(1);
        }
    }

    private Creeper spawnBomb(double x,double z, boolean powered) {
        Creeper e=world.spawn(at(x,0,z),Creeper.class,c -> {
            c.setPowered(powered);
            c.setAware(false);
            if (!live) {
                c.getAttribute(Attribute.MOVEMENT_SPEED).setBaseValue(0);
                c.getAttribute(Attribute.FOLLOW_RANGE).setBaseValue(1);
            }
            if (kind.equals("BIGFUSE")) c.setExplosionRadius(5);
            if (kind.equals("COOLFUSE")) c.setExplosionRadius(0);
            if (kind.equals("QUICKFUSE") || kind.equals("LATEFUSE")) c.setMaxFuseTicks(6);
            if (kind.equals("NAMEFUSE")) c.customName(net.kyori.adventure.text.Component.text("Protected"));
            c.setPersistent(true);
        });
        actors.add(e);
        return e;
    }

    @Override int length() { return live?135:shieldTest?85:shield?68:46; }

    // Start both kinds of encounter at tick 26, after a real shield can
    // have been raised for 16 ticks. No pre-ignition attack in LIT trials.
    private void release(int t) {
        boolean early=kind.endsWith("BLOCK") || kind.equals("LITLOWER") || kind.equals("LITTURN");
        if (t==1 && early || t==26 && kind.endsWith("START"))
            owner.nms.startUsingItem(InteractionHand.MAIN_HAND);
        if (t==26) {
            if (bites!=0 || early && heldTicks<16) throw new AssertionError("Invalid release state");
            equipped=owner.bukkit.getInventory().getItemInMainHand().getType()==Material.SHIELD?1:0;
            active=owner.bukkit.hasActiveItem()?1:0;
            covering=owner.bukkit.isBlocking()?1:0;
            initial=bomb.getLocation().distance(owner.bukkit.getLocation());
            if (kind.startsWith("LIT")) {
                bomb.setAware(true);
                bomb.ignite();
            } else bomb.setTarget(owner.bukkit);
            wolf.setAware(true);
        }
        if (t==30 && kind.equals("LITLOWER")) owner.nms.stopUsingItem();
        if (t==30 && kind.equals("LITTURN")) owner.look(at(-9,1.6,0));
        if (owner.bukkit.isBlocking()) heldTicks++;
    }

    @Override void play(int t) {
        if (shieldTest) release(t);
        else if (t==1) {
            if (shield) owner.nms.startUsingItem(InteractionHand.MAIN_HAND);
            for (Wolf w : pack) w.setAware(true);
            if (kind.equals("FALLFUSE")) bomb.teleport(at(.5+gap,1,0));
            initial=bomb.getLocation().distance(owner.bukkit.getLocation());
            bomb.setAware(true);
            if (live) bomb.setTarget(owner.bukkit);
            else if (!shield) bomb.ignite();
            if (other != null) {
                other.setAware(true);
                other.ignite();
            }
        }
        if (shield) {
            if (t==26) {
                if (!owner.bukkit.isBlocking() || heldTicks<16) throw new AssertionError("No shield");
                bomb.ignite();
            }
            if (t==30 && kind.equals("DROPFUSE")) owner.nms.stopUsingItem();
            if (t==30 && kind.equals("SHIELDFUSE")) owner.look(at(-9,1.6,0));
            if (owner.bukkit.isBlocking()) heldTicks++;
        }
        if (owner.bukkit.isDead()) died=1;
        if (bomb.isValid()) {
            if (switchAt>0 && t>=pursueAt && t<=switchAt) {
                var target=t<switchAt ? wolf : owner.bukkit;
                if (bomb.getTarget()!=target) bomb.setTarget(target);
                if (t<switchAt && bomb.getTarget()==wolf) held++;
            }
            double d=bomb.getLocation().distance(owner.bukkit.getLocation());
            if (bomb.getTarget() == owner.bukkit) chasingOwner++;
            if (bomb.getTarget() instanceof Wolf w && pack.contains(w)) {
                chasingWolf++;
                if (w.getLocation().distanceSquared(owner.bukkit.getLocation()) < 4) leadingHome++;
            }
            if (live && Boolean.getBoolean("trace")) {
                String aim=bomb.getTarget()==owner.bukkit ? "p" : bomb.getTarget() instanceof Wolf w ? "w"+pack.indexOf(w) : "-";
                var positions = new StringBuilder();
                for (var w : pack) positions.append(" ").append(f(w.getX())).append(" ").append(f(w.getZ()-z-.5));
                app.getLogger().info("FUSE_TICK "+kind+" "+run+" "+t+" "+f(bomb.getX())+" "
                    +f(bomb.getZ()-z-.5)+" "+bomb.getFuseTicks()+" "+aim+" "+bites+positions);
            }
            nearest=Math.min(nearest,d);
            if (firstBite>=0) maxGap=Math.max(maxGap,d);
            if (bomb.getFuseTicks()>0 && fired<0) fired=t;
        }
    }

    boolean cancel(EntityDamageByEntityEvent e) {
        if (!kind.equals("CANCELFUSE") || refused>0 || e.getEntity()!=bomb
                || !(e.getDamager() instanceof Wolf w) || !pack.contains(w)) return false;
        refused++;
        return true;
    }

    void explode(Creeper mob,int t) {
        if (mob==bomb) {
            boom=t;
            finalGap=mob.getLocation().distance(owner.bukkit.getLocation());
        }
    }

    @Override void hurt(EntityDamageEvent e,int tick) {
        if (e.getEntity()==owner.bukkit) ownerDamage+=e.getFinalDamage();
        else if (e.getEntity() instanceof Wolf w && pack.contains(w)) damage+=e.getFinalDamage();
        if (!(e instanceof EntityDamageByEntityEvent hit) || !(hit.getDamager() instanceof Wolf w) || !pack.contains(w)) return;
        if (e.getEntity()==other) otherHit++;
        if (e.getEntity()!=bomb) return;
        bites++;
        if (bomb.getTarget() == w) {
            if (bomb.getFuseTicks() > 0 || bomb.isIgnited()) litCounter++;
            else aimedBites++;
        }
        if (bomb.getFuseTicks()>0) onFuse++;
        if (firstBite<0) {
            firstBite=tick;
            grounded=bomb.isOnGround()?1:0;
            left=bomb.getMaxFuseTicks()-bomb.getFuseTicks();
        }
    }
}
