package probe;

import io.papermc.paper.event.player.PlayerArmSwingEvent;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Random;
import java.util.UUID;
import java.util.function.ToIntBiFunction;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/** Varied attackers against an owner who does not fight back, for training and comparing guard footwork.
 * An attacker walks or sprints in from any side, hits the owner, and turns on a wolf that bit it only for
 * a while and only sometimes. It aims with a delay and a limited turning speed. It is never pushed.
 * Every seed fixes these conditions for both arms. No real player, world or match is replayed. */
public class GuardChecks extends DuelChecks {
    static final int COUNT = Integer.getInteger("wolves", 1), END = 300;
    private static final String BASE = System.getProperty("base");
    static final double WALK = .2159, SPRINT = .2806;
    record Step(int tick, int state, int action) {}

    static final class Trace {
        final ArrayList<Step> steps = new ArrayList<>();
        final double[] reward = new double[END + 2];
        final Location[] path = new Location[END + 2];
        final Random rng;
        Wolf wolf;

        Trace(long seed) { rng = new Random(seed); }
    }

    final Trace[] traces = new Trace[COUNT];
    boolean collect, hostile;
    int seed;
    private boolean built, chase, late;
    private int delay, cooldown, attention, busy, swing, focus, ownerHits, beforeBite, firstOwner, firstBite, held;
    private double x, z, ox, oz, heading, pace, stubborn, limit, noise, phase, yaw, pitch, strafe;
    private Random fate;

    private int choose(UUID id, int state) {
        for (Trace tr : traces) if (tr.wolf != null && tr.wolf.getUniqueId().equals(id)) {
            if (t < 0 || t >= END) return 0;
            int action = tr.rng.nextInt(actions());
            // A second round of training mostly follows the first table and varies single decisions.
            if (BASE != null && tr.rng.nextDouble() < .6) action = BASE.charAt(state) - '0';
            if (!tr.steps.isEmpty() && tr.steps.getLast().tick() == t) tr.steps.removeLast();
            tr.steps.add(new Step(t, state, action));
            return action;
        }
        throw new IllegalStateException("No such wolf");
    }

    int actions() { return COUNT == 1 ? 10 : 8; }

    void begin() {
        resetScene();
        hostile = false;
        String arm = scene.substring(0, 3);
        seed = Integer.parseInt(scene.substring(3));
        collect = arm.equals("fit");
        try {
            var cfg = field(fang, "cfg");
            var on = cfg.getClass().getDeclaredField("contactFootwork");
            on.setAccessible(true);
            on.setBoolean(cfg, !arm.equals("off"));
            if (collect) {
                var hook = type("GuardFootwork").getDeclaredField("experiment");
                hook.setAccessible(true);
                hook.set(null, (ToIntBiFunction<UUID, Integer>) this::choose);
            }
        } catch (NoSuchFieldException e) {
            if (!arm.equals("off")) throw new IllegalStateException("Use a build with guard footwork", e);
        } catch (Exception e) { throw new IllegalStateException(e); }
        if (!built) {
            fill(-31, 31, FLOOR, FLOOR + 4, -31, 31, Material.AIR);
            fill(-31, 31, FLOOR - 2, FLOOR - 1, -31, 31, Material.GRASS_BLOCK);
            built = true;
        }
    }

    void spawn(int i, Location at) {
        Wolf wolf = world.spawn(at, Wolf.class, w -> {
            w.setAdult();
            w.setTamed(true);
            w.setOwner(guarding() ? Bukkit.getOfflinePlayer(guardOwner) : owner.bukkit);
            w.setSitting(guarding());
            w.getAttribute(Attribute.MAX_HEALTH).setBaseValue(400);
            w.setHealth(400);
        });
        traces[i] = new Trace(328933L + seed * 100033L + 809L * i);
        traces[i].wolf = wolf;
        pack.add(wolf);
    }

    @Override void prepare() {
        begin();
        var rng = new Random(77003L + seed * 1000033L);
        fate = new Random(9176L + seed * 100033L);
        chase = seed % 2 == 1;
        late = seed % 5 == 0;
        pace = seed / 2 % 2 == 0 ? SPRINT : WALK;
        heading = rng.nextDouble() * Math.PI * 2;
        double gap = chase ? 6 + rng.nextDouble() * 5 : 11 + rng.nextDouble() * 6;
        ox = chase ? 8 * Math.cos(heading) : 0;
        oz = chase ? 8 * Math.sin(heading) : 0;
        x = ox + gap * Math.cos(heading);
        z = oz + gap * Math.sin(heading);
        delay = 1 + rng.nextInt(5);
        limit = 10 + rng.nextDouble() * 21;
        noise = rng.nextDouble() * 2.4;
        phase = rng.nextDouble() * Math.PI * 2;
        cooldown = 11 + rng.nextInt(5);
        attention = 8 + rng.nextInt(20);
        stubborn = rng.nextDouble() * .45;
        strafe = rng.nextDouble() * .16;
        busy = ownerHits = beforeBite = held = 0;
        swing = 7;
        focus = firstOwner = firstBite = -1;
        owner.place(ox, FLOOR, oz, true);
        enemy.place(x, FLOOR, z, true);
        enemy.bukkit.getInventory().setItemInMainHand(ItemStack.of(Material.DIAMOND_SWORD));
        double side = rng.nextDouble() * Math.PI * 2, far = 1.5 + rng.nextDouble() * 6.5;
        for (int i = 0; i < COUNT; i++) {
            double turn = side + i * 1.3;
            var at = new Location(world, ox + far * Math.cos(turn), FLOOR, oz + far * Math.sin(turn));
            spawn(i, at);
        }
    }

    void makeHostile() throws Exception {
        hostile = true;
        for (Trace tr : traces) {
            Object c = pet(tr.wolf);
            if (guarding()) {
                var home = c.getClass().getDeclaredMethod("setSitHome", Location.class);
                home.setAccessible(true);
                home.invoke(c, tr.wolf.getLocation());
            }
            var foe = c.getClass().getDeclaredMethod("makeHostile", UUID.class);
            foe.setAccessible(true);
            foe.invoke(c, enemy.bukkit.getUniqueId());
        }
    }

    void all(double gain) {
        for (Trace tr : traces) tr.reward[t] += gain;
    }

    void credit(int actor, double own, double shared) {
        for (int i = 0; i < COUNT; i++) traces[i].reward[t] += i == actor ? own : shared;
    }

    @Override void play() throws Exception {
        if (t >= END) {
            outcomes();
            log("result " + String.join(",", scene, "" + seed, "" + COUNT, chase ? "chase" : "stand",
                    pace == SPRINT ? "sprint" : "walk", "" + firstOwner, "" + firstBite, "" + beforeBite, "" + ownerHits,
                    "" + direct, "" + sweep, "" + bites, "" + held, "" + ports));
            cleanUp();
            return;
        }
        for (Trace tr : traces) tr.path[t] = tr.wolf.getLocation();
        if (chase && t > 5 && Math.hypot(ox, oz) < 28 && (t < 150)) {
            double walk = .8 * WALK;
            ox -= walk * Math.cos(heading);
            oz -= walk * Math.sin(heading);
        }
        owner.place(ox, FLOOR, oz, true);
        if (t == 5 && !late) makeHostile();
        if (busy > 0 && --busy == 0) focus = -1;
        if (swing > 0) swing--;
        boolean fighting = focus >= 0;
        var seen = fighting ? traces[focus].path[Math.max(0, t - delay)] : owner.bukkit.getLocation();
        double dx = seen.getX() - x, dz = seen.getZ() - z, d = Math.max(.01, Math.hypot(dx, dz));
        if (t > 5) {
            double want = fighting ? 2.3 : 2.1, step = Math.clamp(d - want, fighting ? -WALK * .7 : 0, fighting ? WALK : pace);
            double around = fighting ? strafe * Math.sin(phase + t * .11) : 0;
            x = Math.clamp(x + (dx * step - dz * around) / d, -29, 29);
            z = Math.clamp(z + (dz * step + dx * around) / d, -29, 29);
        }
        enemy.place(x, FLOOR, z, true);
        var eye = enemy.bukkit.getEyeLocation();
        var aim = seen.clone().add(0, fighting ? .43 : 1.2, 0);
        var target = eye.clone().setDirection(aim.toVector().subtract(eye.toVector()));
        if (t == 0) { yaw = target.getYaw(); pitch = target.getPitch(); }
        yaw += Math.clamp(Math.IEEEremainder(target.getYaw() + noise * Math.sin(t * .307 + phase) - yaw, 360), -limit, limit);
        pitch += Math.clamp(target.getPitch() + noise * Math.cos(t * .251 + phase) - pitch, -limit, limit);
        eye.setYaw((float) yaw);
        eye.setPitch((float) pitch);
        enemy.look(eye.clone().add(eye.getDirection().multiply(6)));
        if (fighting) { held++; all(.035); }
        else if (d < 3) all(-.05);
        if (Boolean.getBoolean("trace") && t % 5 == 0) for (Trace tr : traces) log(String.format(Locale.ROOT,
                "track %s %d wolf %.2f,%.2f attacker %.2f,%.2f owner %.2f,%.2f %s", scene, t, tr.path[t].getX(), tr.path[t].getZ(),
                x, z, ox, oz, fighting ? "busy" : "owner"));
        if (swing == 0 && t > 5) attack(eye);
    }

    // Whatever the crosshair meets first within three blocks takes the hit, a wolf in between included.
    private void attack(Location eye) throws Exception {
        var ray = eye.getDirection();
        double best = Double.POSITIVE_INFINITY;
        Wolf victim = null;
        for (Trace tr : traces) {
            var hit = tr.wolf.getBoundingBox().rayTrace(eye.toVector(), ray, 3);
            if (hit == null) continue;
            double far = hit.getHitPosition().distanceSquared(eye.toVector());
            if (far < best) { best = far; victim = tr.wolf; }
        }
        var body = owner.bukkit.getBoundingBox().rayTrace(eye.toVector(), ray, 3);
        boolean owned = body != null && body.getHitPosition().distanceSquared(eye.toVector()) < best;
        if (!owned && victim == null) return;
        swing = cooldown;
        new PlayerArmSwingEvent(enemy.bukkit, EquipmentSlot.HAND).callEvent();
        if (!owned) {
            enemy.bukkit.attack(victim);
            return;
        }
        owner.bukkit.setNoDamageTicks(0);
        owner.bukkit.damage(1, enemy.bukkit);
        ownerHits++;
        if (firstOwner < 0) firstOwner = t;
        if (firstBite < 0) beforeBite++;
        all(-7);
        if (!hostile) makeHostile();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void exchange(EntityDamageByEntityEvent e) {
        if (scene == null || t < 0 || t >= END || e.getFinalDamage() <= 0) return;
        if (e.getDamager() == enemy.bukkit && pack.contains(e.getEntity())) {
            boolean swept = e.getCause() == DamageCause.ENTITY_SWEEP_ATTACK;
            if (t >= OPEN) { if (swept) sweep++; else direct++; }
            credit(pack.indexOf(e.getEntity()), swept ? -1.5 : -3, swept ? -.4 : -.8);
        } else if (e.getEntity() == enemy.bukkit && pack.contains(e.getDamager())) {
            if (t >= OPEN) bites++;
            int actor = pack.indexOf(e.getDamager());
            credit(actor, 3, 1.5);
            if (firstBite < 0) firstBite = t;
            if (focus < 0 ? fate.nextDouble() >= stubborn : fate.nextDouble() < .35) focus = actor;
            if (focus >= 0) busy = attention;
        }
    }

    void outcomes() {
        if (collect) for (int i = 0; i < COUNT; i++) outcomes(traces[i], 4 * seed + i);
    }

    private void outcomes(Trace trace, int stream) {
        var steps = trace.steps;
        for (int k = 0; k < steps.size(); k++) {
            var step = steps.get(k);
            var next = k + 1 < steps.size() ? steps.get(k + 1) : null;
            int end = next == null ? END : next.tick();
            double gain = 0, discount = 1;
            for (int u = step.tick(); u < end; u++) {
                gain += discount * trace.reward[u];
                discount *= .951;
            }
            log("step " + stream + "," + step.tick() + "," + step.state() + "," + step.action() + ","
                    + Math.round(gain * 100000) + "," + (end - step.tick()) + "," + (next == null ? -1 : next.state()));
        }
    }
}
