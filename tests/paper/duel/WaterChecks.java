package probe;

import io.papermc.paper.event.entity.EntityKnockbackEvent;
import io.papermc.paper.event.player.PlayerArmSwingEvent;
import java.util.*;
import net.minecraft.world.phys.Vec3;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.data.Bisected;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

/** Everything that water does to a wolf, with real health on all sides. The players swim with the game's own physics
 * and are thrown back by bites and blows. They see a wolf a few ticks late and turn at a limited rate.
 *
 * Scene names are kind, optional "Weed" (seagrass and kelp on the bed, like every natural river), wolves, "s" and seed.
 * hold: a swordsman treads water in the middle of a lake. The owner stands on the bank.
 * raid: the owner treads water and the swordsman swims at the owner. chase: the same, and the owner swims for the bank.
 * escort: a raid on an owner whose wolves have had time to swim up.
 * lip: guards sit on the bank, and the swordsman strikes them from the water. shore: he stands on the bank, the wolves swim.
 * boat: he sits in a boat in the middle of the lake. dive: he strikes from below the surface.
 * river: he stands on the other side of a river two blocks deep. flee: he swims away over the lake.
 * drowned, trident, guardian: monsters against an owner in the lake. deep: drowned against an owner on the lake bed.
 * climb: the owner stands on the bank, or walks on, and the wolves come out of the water. land: they come out for an enemy
 * on the bank. The seed gives the bank: level with the water, a block higher, broken ground, slabs, a shallow shelf.
 * post: water two blocks deep is poured over seated guards. ice: a wolf under a sheet of ice with one hole. */
public final class WaterChecks extends DuelChecks {
    private static final int LENGTH = Integer.getInteger("length", 700), R = 10, SEEN = 4, WAIT = 160;
    private String kind;
    private boolean weed;
    private String suit;
    private int count, seed, aimed, cooldown, bitesDone, blows, ownerBlows, wetTicks, drowned, firstBite, side, boatTurn;
    private double foeLoss, ownerLoss, wolfLoss, air, yaw, pitch;
    private boolean foeDead, ownerDead;
    private Random rng;
    private final Map<Wolf, int[]> climbs = new HashMap<>();
    private Boat boat;
    private Vector shove;
    private final List<Mob> mobs = new ArrayList<>();
    private final Map<LivingEntity, Deque<Location>> trail = new HashMap<>();

    @Override boolean guarding() { return kind.equals("lip") || kind.equals("post"); }
    @Override boolean mortal() { return true; }
    @Override boolean refillOwner() { return false; }

    private boolean climbing() { return kind.equals("climb") || kind.equals("land"); }

    private boolean fight() { return !kind.equals("climb") && mobs.isEmpty() && !kind.equals("post") && !kind.equals("ice"); }

    @Override void prepare() {
        resetScene();
        kind = scene.replaceAll("(Weed)?(Mail|Fins)?[0-9]+s[0-9]+$", "");
        // The same wolf armor without and with Depth Strider III.
        suit = scene.contains("Fins") ? "Fins" : scene.contains("Mail") ? "Mail" : "";
        weed = scene.contains("Weed");
        String[] n = scene.substring(kind.length()).replaceAll("Weed|Mail|Fins", "").split("s");
        count = Integer.parseInt(n[0]);
        seed = Integer.parseInt(n[1]);
        rng = new Random(991L * seed + 17);
        cooldown = 20;
        aimed = bitesDone = blows = ownerBlows = wetTicks = drowned = boatTurn = 0;
        foeLoss = ownerLoss = wolfLoss = 0;
        air = 1;
        firstBite = -1;
        foeDead = ownerDead = false;
        side = rng.nextBoolean() ? 1 : -1;
        trail.clear();
        world.setTime(18000);
        for (Entity e : world.getEntities()) if (e instanceof Item || e instanceof ExperienceOrb) e.remove();
        boolean river = kind.equals("river");
        int depth = river ? 2 : 4, wide = river ? 3 : R;
        fill(-20, 20, FLOOR, FLOOR + 6, -20, 20, Material.AIR);
        fill(-20, 20, FLOOR - 6, FLOOR - 1, -20, 20, Material.STONE);
        fill(-20, 20, FLOOR - 1, FLOOR - 1, -20, 20, Material.GRASS_BLOCK);
        // Room behind the bank for an owner who is thrown back again and again.
        fill(-20, 20, FLOOR - 6, FLOOR - 1, -60, -21, Material.STONE);
        fill(-20, 20, FLOOR, FLOOR + 6, -60, -21, Material.AIR);
        fill(river ? -20 : -R, river ? 20 : R, FLOOR - depth, FLOOR - 1, -wide, wide, Material.WATER);
        if (weed) for (int x = river ? -20 : -R; x <= (river ? 20 : R); x++) for (int z = -wide; z <= wide; z++) {
            double q = rng.nextDouble();
            int y = FLOOR - depth;
            if (q < .45) fill(x, x, y, y, z, z, Material.SEAGRASS);
            else if (q < .6) for (int i = 0; i < 2; i++) {
                var data = (Bisected) Material.TALL_SEAGRASS.createBlockData();
                data.setHalf(i == 0 ? Bisected.Half.BOTTOM : Bisected.Half.TOP);
                world.getBlockAt(x, y + i, z).setBlockData(data, false);
            } else if (q < .75) {
                int high = 1 + rng.nextInt(depth);
                fill(x, x, y, y + high - 1, z, z, Material.KELP_PLANT);
                fill(x, x, y + high - 1, y + high - 1, z, z, Material.KELP);
            }
        }
        climbs.clear();
        if (climbing()) switch (seed % 5) {
            case 1 -> fill(-R, R, FLOOR - 1, FLOOR - 1, -R, R, Material.AIR);
            case 2 -> {
                for (int x = -20; x <= 20; x++) for (int z = -R - 7; z <= -R + 2; z++) {
                    if (z > -R - 1 && rng.nextInt(R + 3 + z) == 0 && rng.nextInt(3) == 0) fill(x, x, FLOOR - 4, FLOOR - 1, z, z, Material.GRASS_BLOCK);
                    if (z <= -R - 1 && z > -R - 6 && rng.nextInt(3) == 0) fill(x, x, FLOOR, FLOOR, z, z, rng.nextInt(4) == 0 ? Material.OAK_LEAVES : Material.GRASS_BLOCK);
                }
            }
            case 3 -> fill(-20, 20, FLOOR, FLOOR, -R - 1, -R - 1, Material.STONE_SLAB);
            case 4 -> fill(-R, R, FLOOR - 4, FLOOR - 2, -R, -R + 2, Material.SAND);
            default -> { }
        }
        if (kind.equals("ice")) {
            fill(-R, R, FLOOR - 1, FLOOR - 1, -R, R, Material.PACKED_ICE);
            fill(3, 4, FLOOR - 1, FLOOR - 1, 0, 1, Material.WATER);
        }
        double a = rng.nextDouble() * Math.PI * 2;
        boolean wetOwner = Set.of("raid", "chase", "escort", "drowned", "trident", "guardian", "deep").contains(kind);
        Location own = wetOwner ? new Location(world, rng.nextDouble() * 3 - 1, FLOOR - (kind.equals("deep") ? 4 : 1.2), rng.nextDouble() * 3 - 1)
            : new Location(world, side * 4, FLOOR, -R - 4.5);
        if (kind.equals("river")) own = new Location(world, side * 3, FLOOR, -9);
        if (kind.equals("climb")) own = new Location(world, side * 1.5, FLOOR, -R - 7.5);
        if (kind.equals("post")) own = new Location(world, 18, FLOOR, 18);
        Location foe = switch (kind) {
            case "escort" -> own.clone().add(8 * Math.cos(a), 0, 8 * Math.sin(a));
            case "raid", "chase" -> own.clone().add(5.5 * Math.cos(a), 0, 5.5 * Math.sin(a));
            case "lip" -> new Location(world, .5, FLOOR - 1.2, -6);
            case "shore" -> new Location(world, .5, FLOOR, -R - 1);
            case "land" -> new Location(world, .5, FLOOR, -R - 8.5);
            case "river" -> new Location(world, .5, FLOOR, 6.5);
            case "flee" -> new Location(world, .5, FLOOR - 1.2, -7);
            case "dive" -> new Location(world, .5, FLOOR - 3, .5);
            default -> new Location(world, .5, FLOOR - 1.2, .5);
        };
        boolean monsters = Set.of("drowned", "trident", "guardian", "deep", "post", "ice").contains(kind);
        if (monsters) foe = new Location(world, -19, FLOOR, 19);
        for (Fake f : List.of(owner, enemy)) {
            f.bukkit.setHealth(20);
            f.bukkit.setRemainingAir(300);
            f.nms.setDeltaMovement(Vec3.ZERO);
            f.bukkit.setNoDamageTicks(0);
            var iron = new ItemStack[] {ItemStack.of(Material.IRON_BOOTS), ItemStack.of(Material.IRON_LEGGINGS), ItemStack.of(Material.IRON_CHESTPLATE), ItemStack.of(Material.IRON_HELMET)};
            f.bukkit.getInventory().setArmorContents(iron);
        }
        owner.place(own.getX(), own.getY(), own.getZ(), !wetOwner);
        enemy.place(foe.getX(), foe.getY(), foe.getZ(), false);
        enemy.bukkit.getInventory().setItemInMainHand(ItemStack.of(monsters ? Material.STICK : Material.DIAMOND_SWORD));
        if (kind.equals("boat")) {
            boat = (Boat) world.spawnEntity(new Location(world, .5, FLOOR - .4, .5), EntityType.OAK_BOAT);
            boat.addPassenger(enemy.bukkit);
        }
        for (int i = 0; i < count; i++) {
            double w = (i - (count - 1) / 2.) * 1.4;
            Location at = switch (kind) {
                case "lip" -> new Location(world, .5 + w, FLOOR, -R - .7 - .8 * (i % 2));
                case "post" -> new Location(world, 14.5 + (i % 3) * 1.2, FLOOR, 1.2 * (i / 3));
                case "ice" -> new Location(world, -4, FLOOR - 2.2, 0);
                case "river" -> new Location(world, w, FLOOR, -7);
                case "climb", "land" -> new Location(world, .5 + w, FLOOR - (seed % 5 == 1 ? 1.6 : .6), -5 + 1.1 * (i % 2));
                case "shore" -> new Location(world, .5 + w, FLOOR - .6, -5 + .7 * (i % 2));
                default -> new Location(world, (kind.equals("raid") || kind.equals("chase") || kind.equals("escort") || monsters ? 0 : side * 3) + w, FLOOR, -R - 2.5);
            };
            pack.add(world.spawn(at, Wolf.class, v -> {
                v.setAdult();
                v.setTamed(true);
                v.setOwner(guarding() ? Bukkit.getOfflinePlayer(guardOwner) : owner.bukkit);
                v.setSitting(guarding());
                v.getAttribute(Attribute.MAX_HEALTH).setBaseValue(40);
                v.setHealth(40);
                if (!suit.isEmpty()) {
                    var armor = ItemStack.of(Material.WOLF_ARMOR);
                    if (suit.equals("Fins")) armor.addUnsafeEnchantment(org.bukkit.enchantments.Enchantment.DEPTH_STRIDER, 3);
                    v.getEquipment().setItem(EquipmentSlot.BODY, armor);
                }
            }));
        }
        if (Set.of("drowned", "trident", "deep").contains(kind)) for (int i = 0; i < 3; i++) {
            double b = a + i * 2.1;
            mobs.add(world.spawn(new Location(world, 6 * Math.cos(b), FLOOR - 3.5, 6 * Math.sin(b)), Drowned.class, m -> {
                m.setAdult();
                m.setTarget(owner.bukkit);
            }));
            mobs.getLast().getEquipment().setItemInMainHand(kind.equals("trident") ? ItemStack.of(Material.TRIDENT) : null);
        }
        if (kind.equals("guardian")) for (int i = 0; i < 2; i++) {
            double b = a + i * 3;
            mobs.add(world.spawn(new Location(world, 5 * Math.cos(b), FLOOR - 3, 5 * Math.sin(b)), Guardian.class, m -> m.setTarget(owner.bukkit)));
        }
        yaw = 180;
        pitch = 0;
    }

    /** One tick of the game's own movement. Input is relative to where the player looks. */
    private void drive(Fake f, double ahead, double aside, boolean up, boolean sprint) {
        Location from = f.bukkit.getLocation();
        if (up && f.bukkit.isInWater()) f.nms.setDeltaMovement(f.nms.getDeltaMovement().add(0, .04, 0));
        f.nms.setSprinting(sprint);
        f.nms.travel(new Vec3(aside * .98, 0, ahead * .98));
        Location to = f.bukkit.getLocation();
        f.nms.setKnownMovement(new Vec3(to.getX() - from.getX(), to.getY() - from.getY(), to.getZ() - from.getZ()));
        f.nms.level().getChunkSource().move(f.nms);
        if (from.distanceSquared(to) > 1e-9) new PlayerMoveEvent(f.bukkit, from, to).callEvent();
    }

    /** Swim or walk towards a place without turning the head. Negative pace backs away from it. */
    private void go(Fake f, Location to, double pace, boolean up) {
        Location at = f.bukkit.getLocation();
        double dx = to.getX() - at.getX(), dz = to.getZ() - at.getZ(), d = Math.max(.01, Math.hypot(dx, dz)), y = Math.toRadians(f.nms.getYRot());
        double fx = -Math.sin(y), fz = Math.cos(y);
        drive(f, pace * (dx * fx + dz * fz) / d, pace * (dx * fz - dz * fx) / d, up, false);
    }

    private Location seen(LivingEntity e) {
        var q = trail.get(e);
        return q == null || q.isEmpty() ? e.getLocation() : q.peekFirst();
    }

    /** Turn at most 26 degrees and strike once the crosshair has been on something for two ticks. */
    private void sword(LivingEntity at) {
        Location eye = enemy.bukkit.getEyeLocation(), to = seen(at).clone().add(0, at.getHeight() * .55, 0);
        double dx = to.getX() - eye.getX(), dy = to.getY() - eye.getY(), dz = to.getZ() - eye.getZ();
        double want = Math.toDegrees(Math.atan2(-dx, dz)), turn = ((want - yaw) % 360 + 540) % 360 - 180;
        yaw += Math.clamp(turn, -26, 26);
        pitch += Math.clamp(-Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz))) - pitch, -26, 26);
        enemy.nms.setYRot((float) yaw);
        enemy.nms.setYHeadRot((float) yaw);
        enemy.nms.setXRot((float) pitch);
        var hit = world.rayTrace(eye, enemy.bukkit.getEyeLocation().getDirection(), 3, FluidCollisionMode.NEVER, true, .05, e -> e instanceof LivingEntity && e != enemy.bukkit);
        LivingEntity on = hit != null && hit.getHitEntity() instanceof LivingEntity l && (pack.contains(l) || l == owner.bukkit) ? l : null;
        aimed = on == null ? 0 : aimed + 1;
        if (--cooldown > 0 || aimed < 2) return;
        cooldown = 13;
        new PlayerArmSwingEvent(enemy.bukkit, EquipmentSlot.HAND).callEvent();
        shove = null;
        enemy.bukkit.attack(on);
        // The server leaves it to the client to throw a player back.
        if (on == owner.bukkit && shove != null) owner.nms.setDeltaMovement(owner.nms.getDeltaMovement().add(shove.getX(), shove.getY(), shove.getZ()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void thrown(EntityKnockbackEvent e) { if (scene != null && e.getEntity() == owner.bukkit) shove = e.getKnockback(); }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void harm(EntityDamageEvent e) {
        if (scene == null || e.getFinalDamage() <= 0) return;
        double loss = e.getFinalDamage();
        if (e.getEntity() == enemy.bukkit || e.getEntity() == owner.bukkit) {
            boolean foe = e.getEntity() == enemy.bukkit;
            if (foe) foeLoss += loss; else ownerLoss += loss;
            if (foe && e instanceof EntityDamageByEntityEvent b && pack.contains(b.getDamager())) { bitesDone++; if (firstBite < 0) firstBite = t; }
            if (!foe && e instanceof EntityDamageByEntityEvent) ownerBlows++;
            if (loss >= ((Player) e.getEntity()).getHealth()) {
                e.setDamage(0);
                if (foe) foeDead = true; else ownerDead = true;
            }
        } else if (pack.contains(e.getEntity())) {
            wolfLoss += loss;
            if (e.getCause() == EntityDamageEvent.DamageCause.DROWNING) drowned++;
            if (e instanceof EntityDamageByEntityEvent b) {
                blows++;
                if (e.getEntity() instanceof Wolf w && w.isInWater()) wetTicks++;
            }
        } else if (mobs.contains(e.getEntity()) && e instanceof EntityDamageByEntityEvent b && pack.contains(b.getDamager())) {
            foeLoss += loss;
            bitesDone++;
            if (firstBite < 0) firstBite = t;
        }
    }

    private int alive() { int n = 0; for (Wolf w : pack) if (w.isValid() && !w.isDead()) n++; return n; }

    @Override void play() throws Exception {
        for (Wolf w : pack) follow(w);
        follow(owner.bukkit);
        if (t == 2 && !kind.equals("post") && !kind.equals("ice") && mobs.isEmpty()) {
            if (kind.equals("raid") || kind.equals("chase") || kind.equals("escort") || kind.equals("climb")) {} else engage();
        }
        if (kind.equals("post") && t == 2) engagePost();
        moveOwner();
        if (fight()) foe();
        else enemy.place(-19, FLOOR, 19, true);
        if (kind.equals("post") && t == 20) {
            // Someone floods the pit in which the guards sit.
            fill(12, 19, FLOOR, FLOOR + 1, -2, -2, Material.GLASS); fill(12, 19, FLOOR, FLOOR + 1, 4, 4, Material.GLASS);
            fill(12, 12, FLOOR, FLOOR + 1, -2, 4, Material.GLASS); fill(19, 19, FLOOR, FLOOR + 1, -2, 4, Material.GLASS);
            fill(13, 18, FLOOR, FLOOR + 1, -1, 3, Material.WATER);
        }
        for (Wolf w : pack) if (w.isValid() && !w.isDead()) air = Math.min(air, w.getRemainingAir() / (double) w.getMaximumAir());
        if (climbing()) for (Wolf w : pack) climb(w);
        if (Boolean.getBoolean("trace") && t % 4 == 0) {
            var p = enemy.bukkit.getLocation(); var o = owner.bukkit.getLocation();
            log(String.format(Locale.ROOT, "at %d foe %.1f %.1f %.1f hp %.0f owner %.1f %.1f %.1f hp %.0f", t, p.getX(), p.getY(), p.getZ(), enemy.bukkit.getHealth(), o.getX(), o.getY(), o.getZ(), owner.bukkit.getHealth()));
            for (Wolf w : pack) if (w.isValid()) {
                var s = ((Map<?, ?>) field(type("Pack"), "data")).get(pet(w));
                log(String.format(Locale.ROOT, "wolf %d %d %.1f %.1f %.1f hp %.0f air %d %s%s %s", t, pack.indexOf(w), w.getX(), w.getY(), w.getZ(), w.getHealth(), w.getRemainingAir(),
                    w.getTarget() == null ? "-" : w.getTarget().getName(), w.isInWater() ? " wet" : "", s == null ? "" : why(s)));
            }
            for (Mob m : mobs) if (m.isValid()) log(String.format(Locale.ROOT, "mob %d %.1f %.1f %.1f hp %.0f", t, m.getX(), m.getY(), m.getZ(), m.getHealth()));
        }
        boolean clear = !mobs.isEmpty() && mobs.stream().noneMatch(m -> m.isValid() && !m.isDead());
        if (t >= (climbing() ? 300 : LENGTH) || climbing() && pack.stream().allMatch(w -> climbs.get(w)[1] >= 0) || foeDead || ownerDead || alive() == 0 || clear) {
            log("result " + String.join(",", scene, kind + (weed ? "Weed" : "") + suit, "" + count, "" + seed, foeDead || clear ? "wolves" : ownerDead ? "owner" : alive() == 0 ? "lost" : "none", "" + t,
                "" + (count - alive()), String.format(Locale.ROOT, "%.1f,%.1f,%.1f", foeLoss, ownerLoss, wolfLoss), "" + bitesDone, "" + blows, "" + wetTicks, "" + ownerBlows,
                "" + firstBite, "" + drowned, String.format(Locale.ROOT, "%.2f", air), "" + ports,
                String.format(Locale.ROOT, "%.1f", climbs.values().stream().mapToInt(c -> (c[1] < 0 ? t : c[1]) - (c[0] < 0 ? c[1] < 0 ? 0 : c[1] : c[0])).average().orElse(0)),
                "" + climbs.values().stream().mapToInt(c -> c[2]).sum()));
            if (boat != null) { boat.eject(); boat.remove(); boat = null; }
            for (Mob m : mobs) m.remove();
            mobs.clear();
            for (Entity e : world.getEntities()) if (e instanceof Trident) e.remove();
            cleanUp();
        }
    }

    /** From the first touch of the bank until the wolf has stood on dry ground for a while, and how often it slid back in. */
    private void climb(Wolf w) {
        int[] c = climbs.computeIfAbsent(w, k -> new int[] {-1, -1, 0, 0, 0});
        if (c[1] >= 0 || !w.isValid()) return;
        boolean wet = w.isInWater();
        if (c[0] < 0 && wet && ((org.bukkit.craftbukkit.entity.CraftEntity) w).getHandle().horizontalCollision) c[0] = t;
        if (wet && c[3] > 0) c[2]++;
        c[3] = wet ? 0 : c[3] + 1;
        c[4] = !wet && w.isOnGround() ? c[4] + 1 : 0;
        if (c[4] >= 8) c[1] = t - 7;
    }

    private Object why(Object s) throws Exception {
        Object m = field(s, "motive");
        for (var f : m.getClass().getDeclaredFields()) if (f.getType().isEnum()) { f.setAccessible(true); return f.get(m); }
        return "";
    }

    private void engagePost() throws Exception {
        for (Wolf w : pack) {
            Object c = pet(w);
            var post = c.getClass().getDeclaredMethod("setSitHome", Location.class);
            post.setAccessible(true);
            post.invoke(c, w.getLocation());
        }
    }

    private void follow(LivingEntity e) {
        var q = trail.computeIfAbsent(e, k -> new ArrayDeque<>());
        q.add(e.getLocation());
        while (q.size() > SEEN) q.removeFirst();
    }

    private void moveOwner() {
        var at = owner.bukkit.getLocation();
        if (kind.equals("post")) { owner.place(18, FLOOR, 18, true); return; }
        if (kind.equals("ice")) { owner.place(3.5, FLOOR, -1.5, true); return; }
        if (!mobs.isEmpty()) {
            // Works on in the lake. On the bed it has a door or a potion to breathe.
            owner.bukkit.setRemainingAir(300);
            drive(owner, 0, 0, !kind.equals("deep") && at.getY() < FLOOR - 1.2, false);
            return;
        }
        if (kind.equals("climb") && seed % 10 >= 5 && t > 20 && at.getZ() > -19) {
            owner.look(at.clone().add(0, 1.6, -5));
            drive(owner, 1, 0, false, false);
            return;
        }
        if (kind.equals("raid") || kind.equals("escort")) drive(owner, 0, 0, at.getY() < FLOOR - 1.2, false);
        else if (kind.equals("chase") && t > 10) {
            Location bank = new Location(world, at.getX(), FLOOR, -R - 8);
            owner.look(bank.clone().add(0, 1.6, 0));
            boolean lip = at.getZ() < -R + 1.2 && owner.bukkit.isInWater();
            if (at.getZ() < -R - 5) drive(owner, 0, 0, false, false);
            else {
                if (lip) owner.nms.setDeltaMovement(owner.nms.getDeltaMovement().multiply(1, 0, 1).add(0, .3, 0));
                drive(owner, 1, 0, at.getY() < FLOOR - 1.1, false);
            }
        } else drive(owner, 0, 0, owner.bukkit.isInWater() && at.getY() < FLOOR - 1.2, false);
    }

    private void foe() {
        Location at = enemy.bukkit.getLocation();
        LivingEntity near = null;
        double gap = 99;
        for (Wolf w : pack) if (w.isValid() && !w.isDead()) {
            double d = w.getLocation().distance(at);
            if (d < gap) { gap = d; near = w; }
        }
        if (near == null) return;
        boolean float0 = at.getY() < FLOOR - 1.2;
        LivingEntity prey = near;
        switch (kind) {
            case "raid", "chase", "escort" -> {
                if (kind.equals("escort") && t < WAIT) { drive(enemy, 0, 0, float0, false); return; }
                double d = owner.bukkit.getLocation().distance(at);
                // The owner comes first. A wolf that is in the way or biting gets every blow that the owner is out of reach of.
                if (d < 3.3 || gap > 2.6) prey = owner.bukkit;
                sword(prey);
                boolean lip = enemy.bukkit.isInWater() && at.getZ() < -R + 1.2 && owner.bukkit.getZ() < -R;
                if (lip) enemy.nms.setDeltaMovement(enemy.nms.getDeltaMovement().multiply(1, 0, 1).add(0, .3, 0));
                go(enemy, owner.bukkit.getLocation(), d > 2.2 ? 1 : 0, float0);
            }
            case "hold" -> {
                sword(near);
                Location home = new Location(world, .5, FLOOR, .5);
                if (gap < 2.4 && at.distance(home) < 6) go(enemy, near.getLocation(), -1, float0);
                else go(enemy, home, at.distance(home) > 1.5 ? 1 : 0, float0);
            }
            case "lip" -> {
                sword(near);
                // In for a blow, and back out of reach until the sword is ready.
                double line = t % 60 < 35 ? -R + 1.6 : -R + 4.2;
                go(enemy, new Location(world, near.getX(), FLOOR, line), Math.clamp(at.distance(new Location(world, near.getX(), at.getY(), line)), 0, 1), float0);
            }
            case "shore" -> {
                sword(near);
                Location spot = new Location(world, Math.clamp(near.getX(), -7, 7), FLOOR, near.getZ() < -R - .2 ? -R - 2.5 : -R - .7);
                go(enemy, spot, Math.clamp(at.distance(spot), 0, 1), false);
            }
            case "land" -> {
                sword(near);
                go(enemy, at, 0, false);
            }
            case "river" -> {
                sword(near);
                Location spot = new Location(world, Math.clamp(near.getX(), -8, 8), FLOOR, near.getZ() > 3.6 ? 6 : 4.4);
                go(enemy, spot, Math.clamp(at.distance(spot), 0, 1), false);
            }
            case "boat" -> {
                sword(near);
                if (t % 80 == 0) boatTurn = rng.nextInt(3) - 1;
                boat.setVelocity(new Vector(-at.getX() * .01 + boatTurn * .05, Math.min(0, boat.getVelocity().getY()), -at.getZ() * .01));
            }
            case "dive" -> {
                sword(near);
                enemy.bukkit.setRemainingAir(300);
                go(enemy, near.getLocation(), near.isInWater() && gap > 2.6 ? 1 : gap < 2 ? -1 : 0, at.getY() < FLOOR - 3);
            }
            case "flee" -> {
                sword(near);
                go(enemy, new Location(world, side * 3, FLOOR, 8), at.getZ() > 7 ? 0 : 1, float0);
            }
            default -> throw new IllegalStateException(kind);
        }
    }
}
