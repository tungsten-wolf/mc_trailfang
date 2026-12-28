package probe;

import java.io.BufferedWriter;
import java.io.IOException;
import java.util.Set;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.component.KineticWeapon;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.craftbukkit.entity.CraftEntity;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Piglin;
import org.bukkit.entity.Wolf;
import org.bukkit.entity.Zombie;
import org.bukkit.entity.ZombieHorse;
import org.bukkit.entity.memory.MemoryKey;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;
import static probe.EntryTrace.name;
import static probe.EntryTrace.r;

/** Natural weapon AI with one initial target. PIGDIVE starts with a spear in use. */
final class SpearTrial {
    static final Set<String> SCENES = Set.of("RIDERSPEAR","RIDERPACK","RIDERHUNT","RIDERRUN",
        "PIGSPEAR","PIGPACK","PIGHUNT","PIGRUN","FOOTSPEAR","RIDERBLADE","PIGBLADE","RIDERLINE","PIGLINE",
        "RIDERTIP","PIGTIP","PIGLURE","PIGREAR","PIGWING","PIGDROP","PIGDIVE","PIGWOUND","PIGPLUNGE",
        "PIGEDGE","PIGEDGELOW","PIGSCREEN","PIGMATE","PIGBUSY","PIGFAR","PIGRIM","PIGHOME","RIDERSCREEN","RIDERMATE","RIDERBUSY",
        "TESTMAIN","TESTOFF","TESTDROP","TESTAWAY","TESTCROSS","TESTSLOW","TESTBLADE","TESTSTILL");
    private static final int[] HEIGHTS = {6, 10, 14, 18, 24, 32, 40, 52, 64, 76, 88, 104};
    private static final int[] HIGH = {49, 63, 77, 93, 104, 121, 133, 145, 157, 170, 183, 190};
    private boolean primed;
    static final String ASPECT = "scene,run,serverTick,from,to,target,active,elapsed,mx,my,mz,vx,vy,vz,ground,"
        + "eyeY,headX,headY,headZ,dx,dy,dz,aimX,aimZ,closing,hp,damage";
    static final String HEADER = "scene,run,enemy,mount,weapon,alive,mounted,uses,using,firstUse,ownerTarget,wolfTarget,maxSpeed,endHp,horseHp,horseBites";
    static final String EVENTS = "scene,run,serverTick,attacker,victim,damageType,damage,vehicle,target,held,active,elapsed,gap,speed";
    private static final boolean OWNER_MOTION = Boolean.getBoolean("trial.owner_motion");
    private static final boolean ARMORED = Boolean.getBoolean("trial.spear_armor");
    static final String CONTACTS = "scene,run,serverTick,attacker,victim,forward,receiving,relative,factor,base,raw,finalDamage,min,max,margin,projected,back,front,inside,elapsed,delay"
        + (OWNER_MOTION ? ",lookX,lookY,lookZ,ownerDX,ownerDY,ownerDZ,prevX,prevY,prevZ,curX,curY,curZ" : "");
    private Vec3 before, current, step;
    private final String kind;
    private final boolean rider, pig;
    private final Material weapon;
    private Mob fighter;
    ZombieHorse horse;
    private int alive, mounted, uses, using, firstUse = -1, ownerTarget, wolfTarget, horseBites;
    private double speed;
    private boolean active;

    SpearTrial(String kind) {
        this.kind = kind;
        rider = kind.startsWith("RIDER");
        pig = kind.startsWith("PIG");
        weapon = kind.endsWith("BLADE") ? pig ? Material.GOLDEN_SWORD : Material.IRON_SWORD
            : pig ? Material.GOLDEN_SPEAR : Material.IRON_SPEAR;
    }

    boolean falling() { return kind.equals("PIGDROP") || kind.equals("PIGDIVE")
        || kind.equals("PIGWOUND") || kind.equals("PIGPLUNGE") || kind.startsWith("PIGEDGE"); }
    boolean flank() { return kind.equals("PIGLURE") || kind.equals("PIGREAR") || kind.equals("PIGWING"); }
    boolean passing() { return kind.endsWith("SCREEN") || kind.endsWith("MATE") || kind.endsWith("BUSY"); }
    boolean chase() { return kind.equals("PIGRIM") || kind.equals("PIGFAR") || kind.equals("PIGHOME"); }
    boolean stimulus() { return kind.startsWith("TEST"); }
    double distance(int layout) {
        if (kind.equals("PIGHOME")) return 9.5 + Math.floorMod(layout, 10)*.7;
        if (stimulus()) return 5.1;
        if (chase()) return (kind.equals("PIGRIM") ? 14 : 9.5) + Math.floorMod(layout, 5)*.44;
        if (kind.startsWith("PIGEDGE")) return 7.5;
        if (falling()) return 4.25;
        if (flank()) return 6.2 + .27 * (layout % 10);
        return kind.endsWith("TIP") ? 5 : 7 + .65 * (layout % 12);
    }
    int height(int layout) {
        int[] heights = kind.equals("PIGPLUNGE") ? HIGH : HEIGHTS;
        return falling() ? heights[Math.floorMod(layout, heights.length)] : 0;
    }

    Mob spawn(EntryLane l, Location at, int layout) {
        if (rider) {
            horse = EntryTrace.spawn(at.getWorld(), at, ZombieHorse.class, layout, 1, h -> {
                h.setAdult();
                h.setPersistent(true);
            });
            l.actors.add(horse);
        }
        Class<? extends Mob> type = pig ? Piglin.class : Zombie.class;
        fighter = EntryTrace.spawn(at.getWorld(), at, type, layout, 0, m -> {
            if (m instanceof Piglin p) {
                p.setAdult();
                if (at.getWorld().getEnvironment() != org.bukkit.World.Environment.NETHER) p.setImmuneToZombification(true);
            }
            if (m instanceof Zombie z) z.setAdult();
            m.getEquipment().clear();
            if (stimulus()) m.setAware(false);
            else m.getEquipment().setItemInMainHand(new ItemStack(weapon));
            if (ARMORED && !stimulus()) armor(m, pig);
            m.setCanPickupItems(false);
            m.setPersistent(true);
            // The top half of this height sweep starts outside the normal despawn radius.
            if (kind.equals("PIGPLUNGE")) m.setRemoveWhenFarAway(false);
        });
        l.actors.add(fighter);
        if (stimulus()) return fighter;
        if (rider && (!horse.addPassenger(fighter) || fighter.getVehicle() != horse))
            throw new AssertionError("Rider failed to mount");
        var target = kind.endsWith("HUNT") || kind.endsWith("LINE") || kind.endsWith("TIP")
            || falling() || flank() || chase() || kind.endsWith("MATE")
            ? l.wolf : l.owner.bukkit;
        if (fighter instanceof Piglin p) p.setMemory(MemoryKey.ANGRY_AT, target.getUniqueId());
        fighter.setTarget(target);
        if (kind.equals("PIGDIVE") || kind.equals("PIGWOUND") || chase()) prime(l.wolf);
        if (kind.startsWith("PIGEDGE")) {
            // Preset horizontal launch only. The server supplies the fall speed,
            // air drag, aim after release and all subsequent combat.
            prime(l.wolf);
            var direction = l.wolf.getLocation().subtract(at).toVector().setY(0).normalize();
            double speed = .18 + .035 * Math.floorMod(layout / 12, 7);
            fighter.setVelocity(direction.multiply(speed));
        }
        return fighter;
    }

    // Stress fixture. One aim and start of item use, either on release or during a long fall.
    // No subsequent rotation, velocity, gravity, immunity or damage changes.
    /** Ordinary, unenchanted equipment. Do not change attributes or the mount. */
    static void armor(Mob monster, boolean gold) {
        var equipment = monster.getEquipment();
        equipment.setHelmet(new ItemStack(gold ? Material.GOLDEN_HELMET : Material.IRON_HELMET));
        equipment.setChestplate(new ItemStack(gold ? Material.GOLDEN_CHESTPLATE : Material.IRON_CHESTPLATE));
        equipment.setLeggings(new ItemStack(gold ? Material.GOLDEN_LEGGINGS : Material.IRON_LEGGINGS));
        equipment.setBoots(new ItemStack(gold ? Material.GOLDEN_BOOTS : Material.IRON_BOOTS));
    }

    private void prime(Wolf target) {
        primed = true;
        if (fighter.hasActiveItem()) return;
        var mob = (net.minecraft.world.entity.Mob)((CraftEntity)fighter).getHandle();
        var start = fighter.getLocation().setDirection(target.getEyeLocation().toVector().subtract(fighter.getEyeLocation().toVector()));
        mob.setYRot(start.getYaw());
        mob.setYHeadRot(start.getYaw());
        mob.setXRot(start.getPitch());
        mob.startUsingItem(net.minecraft.world.InteractionHand.MAIN_HAND);
    }

    // Record the geometry at damage time, before a successful bite can switch the target.
    void aspect(EntryLane l, BufferedWriter out, int t, Entity source, EntityDamageEvent event) throws IOException {
        Entity victim = event.getEntity();
        if (!(source == fighter && (victim instanceof Wolf || victim == l.owner.bukkit)
                || source instanceof Wolf && victim == fighter)) return;
        Entity other = source == fighter ? victim : source;
        var mob = (net.minecraft.world.entity.Mob)((CraftEntity)fighter).getHandle();
        var head = mob.getHeadLookAngle();
        var movement = KineticWeapon.getMotion(((CraftEntity)other).getHandle());
        var v = fighter.getVelocity();
        var rel = other.getLocation().subtract(fighter.getLocation());
        var aim = fighter.getTarget() == null ? null : fighter.getTarget().getLocation().subtract(fighter.getLocation());
        out.write(kind+","+l.run+","+t+","+name(l,source)+","+name(l,victim)+","+name(l,fighter.getTarget())+","
            + (fighter.hasActiveItem()?1:0)+","+fighter.getActiveItemUsedTime()+","
            + r(fighter.getX())+","+r(fighter.getY()-FieldProbe.Y)+","+r(fighter.getZ()-l.z-.5)+","
            + r(v.getX())+","+r(v.getY())+","+r(v.getZ())+","+(fighter.isOnGround()?1:0)+","
            + r(fighter.getEyeLocation().getY()-FieldProbe.Y)+","+r(head.x)+","+r(head.y)+","+r(head.z)+","
            + r(rel.getX())+","+r(rel.getY())+","+r(rel.getZ())+","
            + (aim==null ? "," : r(aim.getX())+","+r(aim.getZ()))+","+r(-movement.dot(head))+","
            + r(((org.bukkit.entity.LivingEntity)victim).getHealth())+","+r(event.getFinalDamage())+"\n");
    }

    private double speed() {
        var v = (fighter.isInsideVehicle() ? fighter.getVehicle() : fighter).getVelocity();
        return Math.hypot(v.getX(), v.getZ());
    }

    // There is no client sending a stop packet. Do not leave the previous sprint
    // velocity on the fake player after it stops. Observe actual displacement following
    // knockback too. This updates only the server's motion sample, never the impulse.
    void ownerStep(EntryLane lane) {
        if (!OWNER_MOTION) return;
        var player = lane.owner.nms;
        before = current == null ? player.position() : current;
        current = player.position();
        step = current.subtract(before);
        if (step.lengthSqr() > 4 && !player.isDeadOrDying())
            throw new AssertionError("Discontinuous owner movement");
        player.setKnownMovement(step);
    }

    private static String point(Vec3 v, EntryLane lane) {
        return v.x + "," + (v.y-FieldProbe.Y) + "," + (v.z-lane.z-.5);
    }

    // Isolated input checks. The zombie is unaware, receives equipment after
    // spawning, then a single prescribed impulse. Keep out of combat totals.
    private void stimulate(EntryLane l, int tick) {
        if (tick == 2) {
            if (kind.equals("TESTOFF")) fighter.getEquipment().setItemInOffHand(new ItemStack(weapon));
            else fighter.getEquipment().setItemInMainHand(new ItemStack(weapon));
        }
        if (tick == 3 && kind.equals("TESTDROP")) fighter.getEquipment().clear();
        if (tick != 4 || kind.equals("TESTSTILL")) return;
        var v = l.wolf.getLocation().subtract(fighter.getLocation()).toVector().setY(0).normalize();
        if (kind.equals("TESTAWAY")) v.multiply(-1);
        if (kind.equals("TESTCROSS")) v.rotateAroundY(Math.PI / 2);
        fighter.setVelocity(v.multiply(kind.equals("TESTSLOW") ? .04 : .43));
    }

    void observe(EntryLane l, int tick) {
        if (fighter.isDead() || !fighter.isValid()) return;
        if (stimulus()) stimulate(l, tick);
        // End the threat at a known time to measure return. This is not a kill.
        if (kind.equals("PIGHOME") && tick == 101) {
            fighter.remove();
            return;
        }
        if (kind.equals("PIGPLUNGE") && !primed && fighter.getY() <= FieldProbe.Y + 54) prime(l.wolf);
        if (l.owner.bukkit.getWorld() != fighter.getWorld() || l.wolf.getWorld() != fighter.getWorld())
            throw new AssertionError("Combatants in different dimensions");
        if (fighter instanceof Piglin p && p.isConverting()) throw new AssertionError("Piglin converting");
        alive++;
        if (rider && fighter.getVehicle() == horse) mounted++;
        if (fighter.getTarget() == l.owner.bukkit) ownerTarget++;
        if (fighter.getTarget() instanceof Wolf) wolfTarget++;
        boolean now = fighter.hasActiveItem() && fighter.getActiveItem().getType() == weapon;
        if (now && !active) {
            if (firstUse < 0) firstUse = tick;
            uses++;
        }
        if (now) using++;
        active = now;
        speed = Math.max(speed, speed());
    }

    void hit(EntryLane l, BufferedWriter log, BufferedWriter contacts, int t, Entity source, EntityDamageEvent e) throws IOException {
        if (source instanceof Wolf && e.getEntity() == horse) horseBites++;
        if (source == null || source != fighter && source != horse) return;
        Mob by = (Mob)source;
        log.write(kind + "," + l.run + "," + t + "," + name(l,by) + "," + name(l,e.getEntity()) + ","
            + e.getDamageSource().getDamageType().getKey().getKey() + "," + r(e.getFinalDamage()) + ","
            + name(l, by.getVehicle()) + "," + name(l,by.getTarget()) + "," + by.getEquipment().getItemInMainHand().getType()
            + "," + by.getActiveItem().getType() + "," + by.getActiveItemUsedTime() + ","
            + r(by.getLocation().distance(e.getEntity().getLocation())) + "," + r(speed()) + "\n");
        if (source == fighter && e.getDamageSource().getDamageType().getKey().getKey().equals("spear"))
            contact(l, contacts, t, e);
    }

    // Test instrumentation only. The production AI has to estimate this from the Paper API.
    private void contact(EntryLane l, BufferedWriter out, int tick, EntityDamageEvent e) throws IOException {
        var mob = (net.minecraft.world.entity.Mob)((CraftEntity)fighter).getHandle();
        var other = ((CraftEntity)e.getEntity()).getHandle();
        var item = mob.getMainHandItem();
        var kinetic = item.get(DataComponents.KINETIC_WEAPON);
        if (kinetic == null) throw new AssertionError("Missing kinetic component");
        var attack = mob.getAttackRangeWith(item);
        var origin = mob.getEyePosition();
        var ray = mob.getHeadLookAngle();
        var look = mob.getLookAngle();
        double forward = KineticWeapon.getMotion(mob).dot(look);
        double receiving = KineticWeapon.getMotion(other).dot(look);
        if (OWNER_MOTION && other == l.owner.nms && Math.abs(step.dot(look)*20 - receiving) > .0001)
            throw new AssertionError("Player speed no longer matches the measured movement");
        double min = attack.effectiveMinRange(mob);
        double max = attack.effectiveMaxRange(mob) + Math.max(0, mob.getKnownMovement().dot(ray));
        var box = other.getBoundingBox();
        double mid = box.getCenter().subtract(origin).dot(ray);
        double half = (box.getXsize()*Math.abs(ray.x) + box.getYsize()*Math.abs(ray.y)
            + box.getZsize()*Math.abs(ray.z))*.5;
        out.write(kind + "," + l.run + "," + tick + "," + name(l,fighter) + "," + name(l,e.getEntity())
            + "," + forward + "," + receiving + "," + Math.max(0,forward-receiving)
            + "," + (double)kinetic.damageMultiplier() + "," + mob.getAttributeBaseValue(Attributes.ATTACK_DAMAGE)
            + "," + e.getDamage() + "," + e.getFinalDamage() + "," + min + "," + max + "," + attack.hitboxMargin()
            + "," + mid + "," + (mid-half) + "," + (mid+half) + "," + (box.contains(origin.add(ray.scale(min))) ? 1 : 0)
            + "," + fighter.getActiveItemUsedTime() + "," + kinetic.delayTicks()
            + (OWNER_MOTION ? "," + look.x + "," + look.y + "," + look.z + ","
                + step.x + "," + step.y + "," + step.z + "," + point(before, l) + "," + point(current, l) : "") + "\n");
    }

    void finish(EntryLane l, BufferedWriter out) throws IOException {
        if (kind.equals("PIGPLUNGE") && (!primed || alive < 30 || using < 14))
            throw new AssertionError("Long fall did not reach the charge window");
        out.write(kind + "," + l.run + "," + name(l,fighter) + "," + name(l,horse) + "," + weapon + ","
            + alive + "," + mounted + "," + uses + "," + using + "," + firstUse + "," + ownerTarget + ","
            + wolfTarget + "," + r(speed) + "," + r(fighter.getHealth()) + ","
            + (horse == null ? "" : r(horse.getHealth())) + "," + horseBites + "\n");
    }
}
