package probe;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Enderman;
import org.bukkit.entity.Husk;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Wolf;
import org.bukkit.entity.Zombie;
import org.bukkit.entity.ZombieVillager;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import static probe.FieldProbe.Y;

/** Isolate the first bite, ambient light, and the exact tick a conversion starts. */
final class MonsterLane extends FieldProbe.Lane {
    static final Set<String> ANGLES=Set.of("PAIRBITE","LONEBITE","WIDEBITE","BADPAIR","SEATBITE","FARBITE",
        "LIVEBITE","FINISHBITE","ANGLEBITE","DOWNBITE","PACKBITE");
    static final Set<String> LIGHT=Set.of("CAVE","LIT","VISION","NIGHT","SNEAKCAVE","HIDDENCAVE","NEUTRAL",
        "HUNTDARK","HUNTLIT","HUNTVISION","DARKWALK","LITWALK","VISIONWALK","UNREACHABLE","ONELAMP");
    static final Set<String> CURES=Set.of("CURING","TREAT","UNTREATED","PATIENT","CUREHIT","RECOVER");
    private final boolean angles, light, walking;
    private final List<Wolf> pack = new ArrayList<>();
    private Mob enemy;
    private Wolf mate;
    private int assigned=-1, lastTarget=-1, after, pursuing, conversion=-1, level, vision;
    private double firstDot=-2, firstGap=-1, separation, outward=-2, frontGap=-1;
    private final int side;
    private Location contact;
    private Vector away;

    MonsterLane(FieldProbe app, String kind, int index) {
        super(app, kind, index);
        angles=ANGLES.contains(kind);
        light=LIGHT.contains(kind);
        walking=kind.endsWith("WALK") || kind.equals("LIVEBITE");
        side=(run & 1)==0 ? 1 : -1;
    }
    static boolean knows(String name) { return ANGLES.contains(name) || LIGHT.contains(name) || CURES.contains(name); }

    @Override String header() {
        return "scene,run,light,nightVision,firstTarget,lastTarget,bites,firstBite,attackDot,pushDot,"
            + "firstGap,extraGap,firstTargetGap,conversionTick,treatmentBites,pursuitTicks,"
            + "ownerHits,wolfHits,wolfDamage,lost,falls,ports";
    }

    @Override String row() {
        return String.join(",",kind,""+run,""+level,""+vision,""+assigned,""+lastTarget,""+bites,""+firstBite,
            f(firstDot),f(outward),f(firstGap),f(separation),f(frontGap),""+conversion,""+after,
            ""+pursuing,""+ownerHits,""+wolfHits,f(damage),""+lost,""+falls,""+ports);
    }

    @Override void build() {
        deck(-10,32,10);
        if (light && !kind.equals("NIGHT")) {
            fill(-12,32,4,-14,14,Material.STONE);
            if (kind.contains("LIT") || kind.equals("ONELAMP"))
                fill(-1,1,-1,-1,1,Material.SEA_LANTERN);
            if (kind.equals("HIDDENCAVE") || kind.equals("UNREACHABLE"))
                for(int y=0;y<=3;y++) fill(5,5,y,-10,10,Material.STONE);
        }
    }

    private Wolf add(double x, double dz) {
        Wolf w = pet(x,dz);
        w.setAware(false);
        pack.add(w);
        return w;
    }

    private double centre() {
        if (angles) return kind.equals("FARBITE")? 7.8 : 2.9 + .08*(run%3);
        if (!light) return 3.9;
        return kind.startsWith("HUNT") || walking || kind.equals("UNREACHABLE") ? 10.25 : 11.8;
    }

    @Override void spawn() throws Exception {
        owner=fake(0,.5,0);
        owner.look(at(14,1.6,0));
        if (kind.contains("VISION")) owner.bukkit.addPotionEffect(new PotionEffect(PotionEffectType.NIGHT_VISION,500,0));
        if (kind.equals("SNEAKCAVE")) owner.bukkit.setSneaking(true);
        if (angles) {
            double x=centre();
            double good = kind.equals("WIDEBITE") ? 2.85 : kind.equals("BADPAIR") ? -.86 : .99;
            double dz = kind.equals("BADPAIR") ? -.90 : kind.equals("ANGLEBITE") ? .74 : .12;
            boolean flip = (run%4>=2) && !kind.equals("LONEBITE");
            if (flip) mate=add(x-good,dz*side);
            wolf=add(x+1.01,-side*.15);
            if (!flip && !kind.equals("LONEBITE")) mate=add(x-good,dz*side);
            if (kind.equals("SEATBITE")) mate.setSitting(true);
            if (kind.equals("DOWNBITE")) mate.setHealth(3);
            if (kind.equals("PACKBITE")) add(x+.54,side*.95);
        } else {
            wolf=add(1.6,side*(light?.64:.20));
            if (!light && kind.equals("PATIENT")) {
                add(2.7,-1);
                add(4.6,1);
            }
        }
    }

    private <T extends Mob> T spawnEnemy(Class<T> type) {
        T m=world.spawn(at(centre(),0,0),type,e -> {
            if (e instanceof Zombie u) u.setAdult();
            e.getEquipment().clear();
            e.setCanPickupItems(false);
            // Keep Mob AI and pathfinding intact for ThreatCheck. The controlled
            // geometry fixes walking speed only. A real hit still imparts knockback.
            if (!walking) e.getAttribute(Attribute.MOVEMENT_SPEED).setBaseValue(0);
            if (idleHostile()) e.getAttribute(Attribute.FOLLOW_RANGE).setBaseValue(2);
            e.setPersistent(true);
            if (kind.equals("FINISHBITE")) e.setHealth(1);
        });
        actors.add(m);
        return m;
    }

    private boolean idleHostile() {
        return light && !kind.startsWith("HUNT") && !walking && !kind.equals("UNREACHABLE");
    }

    private void treat(int t) {
        ZombieVillager patient=(ZombieVillager)enemy;
        patient.setConversionTime(650);
        if(!patient.isConverting()) throw new AssertionError("No conversion");
        conversion=t;
    }

    @Override int length() { return light ? 118 : angles && !walking ? 33 : 78; }

    @Override void play(int t) {
        if (t==1) {
            for (Wolf w : pack) w.setAware(true);
            level=owner.bukkit.getEyeLocation().getBlock().getLightLevel();
            vision=owner.bukkit.hasPotionEffect(PotionEffectType.NIGHT_VISION)?1:0;
            if (kind.equals("NEUTRAL")) enemy=spawnEnemy(Enderman.class);
            else if (!light && !angles) enemy=spawnEnemy(ZombieVillager.class);
            else enemy=spawnEnemy(Husk.class);
            if (Set.of("CURING","PATIENT","CUREHIT","RECOVER").contains(kind)) treat(t);
            if (!idleHostile()) enemy.setTarget(owner.bukkit);
            if (kind.equals("CUREHIT")) owner.bukkit.damage(2,enemy);
        }
        if (idleHostile() && firstBite<0 && enemy.getTarget()==owner.bukkit)
            throw new AssertionError("The neutral control acquired the owner: " + kind);
        if (t==14 && kind.equals("TREAT")) treat(t);
        if (t==25 && kind.equals("RECOVER")) {
            ((ZombieVillager)enemy).setConversionTime(-1);
            enemy.setTarget(owner.bukkit);
        }
        if (kind.equals("PATIENT") && t==4) wolf.setTarget(enemy);
        boolean active=pack.stream().anyMatch(w -> w.getTarget()==enemy);
        if (active) {
            if (assigned<0) { assigned=t; frontGap=enemy.getLocation().distance(owner.bukkit.getLocation()); }
            lastTarget=t;
            if (enemy instanceof ZombieVillager v && v.isConverting() && t>conversion+2) pursuing++;
        }
        if (firstBite>=0 && t>firstBite && enemy.isValid()) {
            Vector delta=enemy.getLocation().toVector().subtract(contact.toVector()).setY(0);
            if (t<=firstBite+9) separation=Math.max(separation,delta.dot(away));
            if (delta.lengthSquared()>.001 && outward == -2) outward=delta.normalize().dot(away);
        }
    }

    @Override void hurt(EntityDamageEvent e, int tick) {
        if (e.getEntity()==enemy && e instanceof EntityDamageByEntityEvent hit && hit.getDamager() instanceof Wolf w && pack.contains(w)) {
            if (firstBite<0) {
                firstBite=tick;
                contact=enemy.getLocation();
                firstGap=contact.distance(owner.bukkit.getLocation());
                away=contact.toVector().subtract(owner.bukkit.getLocation().toVector()).setY(0).normalize();
                Vector toward=contact.toVector().subtract(w.getLocation().toVector()).setY(0);
                firstDot=toward.lengthSquared()>.00001?toward.normalize().dot(away):0;
            }
            bites++;
            if (enemy instanceof ZombieVillager v && v.isConverting()) after++;
        } else if (pack.contains(e.getEntity())) {
            wolfHits++;
            damage+=e.getFinalDamage();
        } else if (e.getEntity()==owner.bukkit) ownerHits++;
    }
}
