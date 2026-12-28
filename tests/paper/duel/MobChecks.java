package probe;

import io.papermc.paper.event.entity.EntityKnockbackEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import org.bukkit.Difficulty;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Wolf;
import org.bukkit.entity.Zombie;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDamageByEntityEvent;

/** Keeping four real zombies off an owner who stands still. The number is the size of the pack.
 * "zombie": they never die, so the push alone counts. "mortal": with the health of the game. */
public final class MobChecks extends DuelChecks {
    private static final int END = 400;
    private final List<Zombie> mobs = new ArrayList<>();
    private int run, ownerHits, wolfHits, bites, pushes;
    private double away, size;
    private final boolean tracePack = Boolean.getBoolean("trace");
    private final String formation = System.getProperty("mob.formation", "group");
    private final Long seed = Long.getLong("mob.seed");
    private final boolean moves = Boolean.getBoolean("mob.moves");
    private int firstMove, firstHit;
    private String move;
    private long clock;

    // Optional paired control, isolated to disposable test actors. Preserve natural spawns by default.
    private <T extends Mob> T spawn(Location loc, Class<T> type, Consumer<T> setup) {
        if (seed == null) return world.spawn(loc, type, setup);
        T actor = world.spawn(loc, type, false, setup);
        int slot = pack.size() + mobs.size();
        if (actor.getEntityId() != 128 + 96 * run + slot) throw new AssertionError("Entity ID changed");
        if (actor instanceof Zombie) {
            double resistance = (Math.floorMod(run * 37L + seed + slot * 17L, 100) + .5) * .0005;
            actor.getAttribute(Attribute.KNOCKBACK_RESISTANCE).setBaseValue(resistance);
        }
        try {
            Object handle = actor.getClass().getMethod("getHandle").invoke(actor);
            var random = Class.forName("net.minecraft.world.entity.Entity").getDeclaredField("random");
            random.setAccessible(true);
            var local = Class.forName("ca.spottedleaf.moonrise.common.util.ThreadUnsafeRandom")
                .getConstructor(long.class).newInstance(seed + run * 10007L + slot);
            random.set(handle, local);
            if (random.get(handle) != local) throw new AssertionError("Cannot isolate actor stream");
        } catch (ReflectiveOperationException ex) { throw new IllegalStateException(ex); }
        return actor;
    }

    private void align() {
        int expected = 128 + 96 * run;
        for (int i=0; i<4096; i++) {
            int id = world.createEntity(new Location(world, .5, FLOOR, .5), ArmorStand.class).getEntityId();
            if (id == expected-1) return;
            if (id >= expected) break;
        }
        throw new AssertionError("Unable to align test actors");
    }

    private void observeDefense() throws Exception {
        if (t == 0) clock = (long) field(fang, "time");
        if (firstMove >= 0) return;
        for (Wolf wolf : pack) {
            Object c = pet(wolf);
            if (c == null) continue;
            Object report = field(c, "observation");
            Object chosen;
            try { chosen = field(report, "defense"); }
            catch (NoSuchFieldException olderVersion) { move = "UNAVAILABLE"; return; }
            if (chosen == null) continue;
            firstMove = (int) ((long) field(report, "defenseAt") - clock);
            move = chosen.toString();
            return;
        }
    }

    // Only the probe's own lane indices and positions, never player identities.
    private void formation(String event) {
        if (!tracePack || pack.size()!=3) return;
        StringBuilder text = new StringBuilder("MOBTRACE ").append(scene).append(" ").append(run).append(" ")
            .append(t).append(" ").append(owner.bukkit.getEyeLocation().getBlock().getLightLevel()).append(" ").append(event);
        for (Wolf w : pack) text.append(" w").append(pack.indexOf(w)).append(">").append(mobs.indexOf(w.getTarget()))
            .append("/").append(f(w.getX()-.5)).append("/").append(f(w.getZ()-.5));
        for (Zombie z : mobs) text.append(" z").append(mobs.indexOf(z)).append(">")
            .append(z.getTarget()==owner.bukkit?"o":pack.indexOf(z.getTarget()))
            .append("/").append(f(z.getX()-.5)).append("/").append(f(z.getZ()-.5));
        getLogger().info(text.toString());
    }

    @Override void prepare() {
        resetScene();
        if (++run == 1) {
            fill(-31, 31, FLOOR, FLOOR + 4, -14, 14, Material.AIR);
            fill(-31, 31, FLOOR - 2, FLOOR - 1, -14, 14, Material.GRASS_BLOCK);
            world.setDifficulty(Difficulty.NORMAL);
            int time = Integer.getInteger("mob.time", -1);
            if (time>=0) {
                world.setGameRule(org.bukkit.GameRules.ADVANCE_TIME, false);
                world.setTime(time);
            }
        }
        mobs.forEach(Zombie::remove);
        mobs.clear();
        ownerHits = wolfHits = bites = pushes = 0;
        firstMove = firstHit = -1;
        move = "NONE";
        away = size = 0;
        owner.place(.5, FLOOR, .5, true);
        enemy.place(-28.5, FLOOR, 12.5, true);
        int count = scene.charAt(scene.length() - 1) - '0';
        if (seed != null) align();
        for (int i = 0; i < count; i++) pack.add(spawn(new Location(world, -1.5, FLOOR, .5 + new double[]{0, 2, -2, 3.5}[i]), Wolf.class, w -> {
            w.setAdult();
            w.setTamed(true);
            w.setOwner(owner.bukkit);
            w.getAttribute(Attribute.MAX_HEALTH).setBaseValue(400);
            w.setHealth(400);
        }));
        for (int i = 0; i < 4; i++) {
            // Another side for every run, the same for every JAR.
            double radius = 10;
            double turn = run * 2.4 + i * .5;
            if (formation.equals("ring")) {
                turn = run * 2.4 + i * Math.PI / 2;
            } else if (formation.equals("stagger")) {
                radius = 7 + ((run + 3 * i) % 6) + .25 * i;
                turn = run * 2.4 + i * 1.13;
            }
            mobs.add(spawn(new Location(world, .5 + radius * Math.cos(turn), FLOOR, .5 + radius * Math.sin(turn)), Zombie.class, z -> {
                z.setAdult();
                z.setShouldBurnInDay(false);
                z.setRemoveWhenFarAway(false);
                z.getEquipment().clear();
                if (scene.startsWith("mortal")) return;
                z.getAttribute(Attribute.MAX_HEALTH).setBaseValue(400);
                z.setHealth(400);
            }));
        }
    }

    @Override void play() throws Exception {
        if (moves && !move.equals("UNAVAILABLE")) observeDefense();
        owner.place(.5, FLOOR, .5, true);
        if (t == 5) for (Zombie z : mobs) z.setTarget(owner.bukkit);
        if (tracePack && t%4==0 && t<125) formation("position");
        if (t >= END) {
            if (moves) log("moves " + scene + "," + run + "," + pack.getFirst().getEntityId() + "," +
                clock + "," + firstHit + "," + firstMove + "," + move);
            log("result " + String.join(",", scene, "" + run, "" + ownerHits, "" + wolfHits, "" + bites,
                    f(pushes == 0 ? 0 : away / pushes), f(pushes == 0 ? 0 : size / pushes), "" + ports));
            mobs.forEach(Zombie::remove);
            mobs.clear();
            cleanUp();
        }
    }
    private static String f(double v) { return String.format(Locale.ROOT, "%.3f", v); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void struck(EntityDamageByEntityEvent e) {
        if (scene == null) return;
        if (mobs.contains(e.getDamager())) {
            if (e.getEntity() == owner.bukkit) {
                if (tracePack) formation("hit"+mobs.indexOf(e.getDamager()));
                if (firstHit < 0) firstHit = t;
                ownerHits++;
                e.setDamage(.01);
            } else if (pack.contains(e.getEntity())) wolfHits++;
        }
        if (pack.contains(e.getDamager()) && mobs.contains(e.getEntity())) {
            if (tracePack) formation("bite"+pack.indexOf(e.getDamager())+"-"+mobs.indexOf(e.getEntity()));
            bites++;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void pushed(EntityKnockbackEvent e) {
        if (scene == null || !mobs.contains(e.getEntity())) return;
        var k = e.getKnockback();
        double much = Math.hypot(k.getX(), k.getZ());
        if (much < 1e-6) return;
        double dx = e.getEntity().getX() - .5, dz = e.getEntity().getZ() - .5;
        pushes++;
        size += much;
        // 1: straight away from the owner. -1: into the arms of the owner.
        away += (k.getX() * dx + k.getZ() * dz) / much / Math.max(.01, Math.hypot(dx, dz));
    }
}
