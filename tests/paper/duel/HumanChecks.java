package probe;

import io.papermc.paper.event.entity.EntityKnockbackEvent;
import io.papermc.paper.event.player.PlayerArmSwingEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import java.util.Objects;
import java.util.Random;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.inventory.ItemStack;

/** An installed TrailSpar opponent plays by key input, not by the escort probe's pursuit rule. */
public final class HumanChecks extends DuelChecks {
    private int run, pattern, ownerHits, wolfHits, attacks, close, firstBite, firstOwnerHit, hits, pushes;
    private double radius, speed, side, phase, x, z, away, distance, walked;
    private String route;
    private Player rival;
    private Location last;
    private Object plugin;
    private String style;
    private static final boolean BOUT = Boolean.getBoolean("bout");
    private static final boolean MOTION = Boolean.getBoolean("measureMotion");
    private Motion humanMotion, botMotion;
    private String conceded;
    private int finish;
    private boolean death;
    @Override boolean refillOwner() { return !BOUT; }
    private double[][] recorded;

    /** Compare observed movement, including knockback. No directions, positions or identities are exported. */
    private static final class Motion {
        private double x, z, yaw, distance, rotation;
        private int intervals, still, fast, side, back, sharp;

        void sample(int tick, double nextX, double nextZ, double nextYaw) {
            if (tick != 0) {
                double dx = nextX - x, dz = nextZ - z, length = Math.hypot(dx, dz);
                double turn = Math.abs(Math.IEEEremainder(nextYaw - yaw, 360));
                intervals++;
                distance += length;
                rotation += turn;
                if (turn >= 15) sharp++;
                if (length >= .25) fast++;
                if (length < .03) still++;
                else {
                    double rad = Math.toRadians(nextYaw);
                    double cosine = (dz * Math.cos(rad) - dx * Math.sin(rad)) / length;
                    if (Math.abs(cosine) <= .5) side++;
                    if (cosine < -.5) back++;
                }
            }
            x = nextX;
            z = nextZ;
            yaw = nextYaw;
        }

        String totals() {
            if (intervals != 220) throw new AssertionError("Unexpected interval count " + intervals);
            return String.format(Locale.ROOT, "%d,%.6f,%.6f,%d,%d,%d,%d,%d",
                    intervals, distance, rotation, still, fast, sharp, side, back);
        }
    }

    private void readTracks() throws IOException {
        try (var lines = Files.lines(Path.of("movement.csv"))) {
            recorded = lines.map(s -> Arrays.stream(s.split(",")).mapToDouble(Double::parseDouble).toArray())
                    .toArray(double[][]::new);
        }
        for (double[] r : recorded) {
            if (r.length != 7 || !Arrays.stream(r).allMatch(Double::isFinite)
                    || Math.hypot(r[0], r[2]) > 16.001 || r[1] < 0 || r[1] > 1.5)
                throw new IOException("Bad recorded movement");
        }
        log("movement tracks " + recorded.length / 221);
    }

    @Override void prepare() {
        resetScene();
        try {
            if (run++ == 0) {
                if (Boolean.getBoolean("recorded")) readTracks();
                plugin = Objects.requireNonNull(getServer().getPluginManager().getPlugin("TrailSpar"));
                Object config = field(fang, "cfg");
                log("ward " + field(config, "ward") + " prediction " + field(config, "wardPrediction"));
                try { log("trajectory " + field(config, "wardTrajectory") + " intent " + field(config, "wardIntent")); }
                catch (NoSuchFieldException old) { log("trajectory LINEAR legacy"); }
                fill(-31, 31, FLOOR, FLOOR + 4, -31, 31, Material.AIR);
                fill(-31, 31, FLOOR - 2, FLOOR - 1, -31, 31, Material.GRASS_BLOCK);
                // The practice partner ends a bout 32 blocks from its origin. Keep even
                // a retreating raider safely on the test floor and inside that radius.
                for (int edge : new int[]{-21, 21}) {
                    fill(edge, edge, FLOOR, FLOOR+3, -21, 21, Material.STONE);
                    fill(-21, 21, FLOOR, FLOOR+3, edge, edge, Material.STONE);
                }
                owner.bukkit.addAttachment(this, "trailspar.use", true);
                enemy.place(27, FLOOR, 27, true); // Not the adversary in this suite.
            }
            ownerHits = wolfHits = attacks = close = hits = pushes = 0;
            if (MOTION) {
                humanMotion = new Motion();
                botMotion = new Motion();
            }
            firstBite = firstOwnerHit = -1;
            away = distance = walked = phase = 0;
            route = scene.substring(0, scene.length() - 1);
            pattern = Integer.getInteger("offset", 0) + (run-1) % Integer.getInteger("repeat") + 1;
            Random random = new Random(7187L * pattern + route.hashCode());
            radius = 3.3 + random.nextDouble() * 2.7;
            speed = .15 + random.nextDouble() * .055;
            side = (pattern & 1) == 0 ? 1 : -1;
            if (owner.bukkit.hasActiveItem()) owner.loose();
            owner.fed = !BOUT && !route.equals("recover");
            if (BOUT) {
                owner.bukkit.setHealth(20);
                owner.bukkit.setSaturation(5);
                owner.bukkit.setExhaustion(0);
                conceded = null;
                death = false;
                log("bout " + scene + " " + pattern);
            }
            owner.bukkit.getInventory().clear();
            owner.bukkit.setSprinting(false);
            owner.bukkit.setFoodLevel(20);
            owner.bukkit.setNoDamageTicks(0);
            x = -.5;
            z = .5;
            owner.place(x, FLOOR, z, true);
            owner.look(new Location(world, x+8, FLOOR+1.4, z));
            if (!Bukkit.dispatchCommand(owner.bukkit, "trailspar start " + random.nextLong()))
                throw new AssertionError("start command");
            rival = Objects.requireNonNull(Bukkit.getPlayerExact("TrailSparBot"), "bot did not join");
            last = rival.getLocation();
            style = field(field(plugin, "bot"), "style").toString();
            int count = scene.charAt(scene.length()-1) - '0';
            for (int i=0; i<count; i++) {
                var pos = new Location(world, x-1.3-random.nextDouble(), FLOOR, z+new double[]{0, 2, -2}[i]);
                pack.add(world.spawn(pos, Wolf.class, w -> {
                    w.setAdult();
                    w.setTamed(true);
                    w.setOwner(owner.bukkit);
                    // The normal plugin stops at a lethal blow. Keep exposure time fixed in this probe.
                    w.getAttribute(Attribute.MAX_HEALTH).setBaseValue(BOUT ? 40 : 400);
                    w.setHealth(BOUT ? 40 : 400);
                }));
            }
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    private void walk() {
        if (recorded != null) {
            // The track is independent of the current round. Supply only the current sample.
            double[] r = recorded[(pattern - 1) * 221 + t];
            x = r[0] - .5;
            z = r[2] + .5;
            owner.place(x, FLOOR + r[1], z, r[6] != 0);
            owner.nms.setYRot((float) r[3]);
            owner.nms.setYHeadRot((float) r[3]);
            owner.nms.setXRot((float) r[4]);
            owner.bukkit.setSprinting(r[5] != 0);
            return;
        }
        if (route.equals("recover") && t == 40) {
            owner.bukkit.setFoodLevel(12);
            owner.bukkit.getInventory().setItemInMainHand(ItemStack.of(Material.COOKED_BEEF));
            owner.draw();
        }
        if (t > 15) {
            double step = route.equals("recover") && t >= 40 && t < 72 ? .043 : speed;
            phase += step / radius;
            double heading = route.equals("switchback") ? 2.05 * Math.sin(phase * 1.65) : phase;
            x += step * Math.cos(heading);
            z += side * step * Math.sin(heading);
        }
        owner.place(x, FLOOR, z, true);
        if (!route.equals("switchback")) owner.look(rival.getEyeLocation());
    }

    @Override void play() throws Exception {
        if (BOUT && conceded != null) {
            finishBout();
            return;
        }
        if (field(plugin, "done") != null) log("match " + field(plugin, "done"));
        if (Boolean.getBoolean("trace") && t % 10 == 0) log("spar " + t + " " + rival.getX() + " " + rival.getY() + " " + rival.getZ() + " " + rival.getHealth());
        if (!rival.isOnline() || rival.isDead()) throw new AssertionError("bout ended early at " + t);
        // Fixed time exposure, as in --escort. Count hit events, not wins.
        if (!BOUT) rival.setHealth(20);
        walk();
        if (t == 12) for (Wolf w : pack) {
            Object c = Objects.requireNonNull(pet(w));
            var foe = c.getClass().getDeclaredMethod("makeHostile", UUID.class);
            foe.setAccessible(true);
            foe.invoke(c, rival.getUniqueId());
        }
        Location here = rival.getLocation();
        if (MOTION) {
            double[] r = recorded[(pattern - 1) * 221 + t];
            humanMotion.sample(t, r[0], r[2], r[3]);
            botMotion.sample(t, here.getX(), here.getZ(), here.getYaw());
            if (t == 220) log("motions " + scene + "," + pattern + "," + style + "," +
                    humanMotion.totals() + "," + botMotion.totals());
        }
        walked += Math.hypot(here.getX()-last.getX(), here.getZ()-last.getZ());
        last = here;
        double d = Math.hypot(x-here.getX(), z-here.getZ());
        distance += d;
        if (d<3.2) close++;
        if (t < 220) return;
        if (BOUT) {
            conceded = "limit";
            finish = t;
            finishBout();
            return;
        }
        if (walked < 1 || !Bukkit.dispatchCommand(owner.bukkit, "trailspar stop") ||
                Bukkit.getPlayerExact("TrailSparBot") != null || field(plugin, "bot") != null)
            throw new AssertionError("walk/cleanup failed " + walked);
        log("result " + String.join(",", scene, ""+pattern, ""+firstOwnerHit, ""+firstBite, ""+ownerHits,
                ""+wolfHits, ""+hits, f(distance/221), f(pushes==0 ? 0 : away/pushes), ""+ports,
                ""+pack.stream().filter(w -> !w.isDead()).count(), ""+close, ""+attacks, f(walked),
                ""+switch (style) { case "PUSH" -> 1; case "CLEAR" -> 2; case "DART" -> 3; default -> 0; }));
        rival = null;
        cleanUp();
    }

    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void death(org.bukkit.event.entity.EntityDeathEvent e) {
        if (BOUT && rival != null && (e.getEntity() == rival || e.getEntity() == owner.bukkit || pack.contains(e.getEntity())))
            death = true;
    }

    private void finishBout() throws Exception {
        // The bot can already have left after a concession. A removed entity can report isDead().
        if (death || rival.getHealth() <= 0 || owner.bukkit.isDead() || pack.stream().anyMatch(Wolf::isDead))
            throw new AssertionError("unexpected death " + conceded + " " + death + " hp " + rival.getHealth() +
                    " online " + rival.isOnline() + " owner " + owner.bukkit.getHealth());
        if (Boolean.getBoolean("trace") && rival.isDead()) log("removed " + rival.isOnline() + " hp " + rival.getHealth());
        if (Bukkit.getPlayerExact("TrailSparBot") != null) Bukkit.dispatchCommand(owner.bukkit, "trailspar stop");
        if (walked < 1 || Bukkit.getPlayerExact("TrailSparBot") != null || field(plugin, "bot") != null)
            throw new AssertionError("bout cleanup");
        log("result " + String.join(",", scene, ""+pattern, conceded, ""+finish, ""+ownerHits,
                ""+wolfHits, ""+hits, ""+attacks, f(walked), style, ""+ports));
        rival = null;
        cleanUp();
    }

    // A cancellation at lethal damage is TrailSpar ending the match. Do not count it as a landed hit.
    @EventHandler(priority=EventPriority.MONITOR)
    public void concession(EntityDamageByEntityEvent e) throws Exception {
        if (!BOUT || rival == null || conceded != null || !e.isCancelled() ||
                !(e.getEntity() instanceof org.bukkit.entity.LivingEntity victim) ||
                e.getFinalDamage() < victim.getHealth() || field(plugin, "done") == null) return;
        if (victim == rival) conceded = "bot";
        else if (e.getDamager() == rival && victim == owner.bukkit) conceded = "owner";
        else if (e.getDamager() == rival && pack.contains(victim)) conceded = "wolf";
        else return;
        finish = t;
    }

    private static String f(double v) { return String.format(Locale.ROOT, "%.3f", v); }

    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void swing(PlayerArmSwingEvent e) {
        if (rival != null && e.getPlayer() == rival) attacks++;
    }

    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void struck(EntityDamageByEntityEvent e) {
        if (rival == null || e.getFinalDamage() <= 0) return;
        if (e.getDamager() == rival && e.getEntity() == owner.bukkit) {
            if (firstOwnerHit < 0) firstOwnerHit = t;
            ownerHits++;
        }
        if (e.getDamager() == rival && pack.contains(e.getEntity())) wolfHits++;
        if (e.getEntity() == rival && pack.contains(e.getDamager())) {
            if (firstBite < 0) firstBite = t;
            hits++;
        }
    }

    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void pushed(EntityKnockbackEvent e) {
        if (rival == null || e.getEntity() != rival) return;
        var k = e.getKnockback();
        double size = Math.hypot(k.getX(), k.getZ());
        if (size < 1e-6) return;
        double dx = rival.getX()-x, dz = rival.getZ()-z;
        pushes++;
        away += (k.getX()*dx + k.getZ()*dz)/size/Math.max(.01,Math.hypot(dx,dz));
    }
}
