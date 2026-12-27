package probe;

import io.papermc.paper.event.entity.EntityKnockbackEvent;
import io.papermc.paper.event.player.PlayerArmSwingEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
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
    private EscortAudit audit;
    private static final boolean BOUT = Boolean.getBoolean("bout");
    private static final boolean MOTION = Boolean.getBoolean("measureMotion");
    private Motion humanMotion, botMotion;
    private String conceded;
    private int finish;
    private boolean death;
    private int fallHits, hotHits, trapped, offRoad;
    private static final boolean AFTER = Boolean.getBoolean("ridgeReturn");
    private int portsDuring;
    private List<Wolf> stranded;
    private boolean hazards() {
        return "ridge".equals(route) || "embers".equals(route) || "silk".equals(route);
    }
    @Override boolean refillOwner() { return !BOUT; }
    private double[][] recorded;
    private static final String OPPONENT = System.getProperty("opponent", "");
    private static final String PROFILE = System.getProperty("trackProfile", "");
    private static final List<String> STYLES = List.of("PUSH", "CLEAR", "DART");

    // TrailSpar's public seed argument already determines both these choices.
    // Re-sample that argument, never the player's route or the wolves' starting positions.
    // The actual style and observation delay are validated after each normal start.
    private static long opponent(long seed) {
        if (!OPPONENT.isEmpty()) {
            // Keep the original draw if its style already matches. Otherwise
            // draw from an independent stream, using only the initial style.
            int wanted = STYLES.indexOf(OPPONENT);
            Random choices = new Random(seed ^ 0x64A712C9E1L);
            for (int i=0; i<500; i++) {
                long next = i == 0 ? seed : choices.nextLong();
                if (new Random(next).nextInt(3) == wanted) return next;
            }
            throw new IllegalArgumentException("Unknown opponent " + OPPONENT);
        }
        if (PROFILE.isEmpty()) return seed;
        String[] parts = PROFILE.split("-");
        int target = STYLES.indexOf(parts[0].toUpperCase(Locale.ROOT));
        boolean quick = parts[1].equals("quick");
        Random candidates = new Random(seed ^ 0x369DA5F077L);
        for (int i=0; i<500; i++) {
            long value = candidates.nextLong();
            Random brain = new Random(value);
            if (value != seed && brain.nextInt(3) == target && brain.nextBoolean() == quick) return value;
        }
        throw new IllegalStateException("Missing seed for " + PROFILE);
    }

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
                try { log("cooperation " + field(config, "wardCooperation")); }
                catch (NoSuchFieldException old) { log("cooperation legacy"); }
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
                // The level is just a two-block floating pad. Close the space below and
                // beside each trench before carving it. Nobody should walk into the void.
                if (scene.startsWith("ridge")) fill(0, 14, FLOOR-6, FLOOR-3, -7, 7, Material.STONE);
                // The owner and bot start on a three-wide solid lane. The side areas are
                // away from every spawn location. No one is returned to the lane mid-round.
                if (scene.startsWith("ridge") || scene.startsWith("embers") || scene.startsWith("silk")) {
                    for (int side : new int[]{-1, 1}) {
                        int lo = side < 0 ? -6 : 2, hi = side < 0 ? -2 : 6;
                        if (scene.startsWith("ridge")) {
                            fill(1, 13, FLOOR-5, FLOOR-1, lo, hi, Material.AIR);
                        } else if (scene.startsWith("silk")) {
                            fill(1, 13, FLOOR, FLOOR, lo, hi, Material.COBWEB);
                        } else fill(1, 13, FLOOR-1, FLOOR-1, lo, hi, Material.MAGMA_BLOCK);
                    }
                }
                if (scene.startsWith("gate")) {
                    // A single-block gap. All participants start with a clear view along the middle.
                    fill(3, 3, FLOOR, FLOOR+2, -6, -1, Material.STONE);
                    fill(3, 3, FLOOR, FLOOR+2, 1, 6, Material.STONE);
                } else if (scene.startsWith("grove")) {
                    for (int side : new int[]{-1, 1}) {
                        for (int trunk : new int[]{-1, 1, 6})
                            fill(trunk, trunk, FLOOR, FLOOR+3, 4*side, 4*side, Material.OAK_LOG);
                        fill(6, 6, FLOOR, FLOOR+3, 2*side, 2*side, Material.OAK_LOG);
                    }
                }
                owner.bukkit.addAttachment(this, "trailspar.use", true);
                enemy.place(27, FLOOR, 27, true); // Not the adversary in this suite.
            }
            ownerHits = wolfHits = attacks = close = hits = pushes = 0;
            fallHits = hotHits = trapped = offRoad = 0;
            if (MOTION) {
                humanMotion = new Motion();
                botMotion = new Motion();
            }
            firstBite = firstOwnerHit = -1;
            away = distance = walked = phase = 0;
            route = scene.substring(0, scene.length() - 1);
            pattern = Integer.getInteger("offset", 0) + (run-1) % Integer.getInteger("repeat") + 1;
            int start = Integer.getInteger("ridgeStart", pattern);
            if (route.equals("ridge")) log("trench " + scene + "," + pattern + "," + start);
            Random random = new Random(7187L * start + route.hashCode());
            radius = route.equals("grove") ? 4.35 + random.nextDouble() : 3.3 + random.nextDouble() * 2.7;
            speed = .15 + random.nextDouble() * .055;
            side = (start & 1) == 0 ? 1 : -1;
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
            if (route.equals("block")) owner.bukkit.setCooldown(Material.SHIELD, 0);
            owner.bukkit.setSprinting(false);
            owner.bukkit.setFoodLevel(20);
            owner.bukkit.setNoDamageTicks(0);
            x = -.5;
            z = .5;
            owner.place(x, FLOOR, z, true);
            owner.look(new Location(world, x+8, FLOOR+1.4, z));
            if (!Bukkit.dispatchCommand(owner.bukkit, "trailspar start " + opponent(random.nextLong())))
                throw new AssertionError("start command");
            rival = Objects.requireNonNull(Bukkit.getPlayerExact("TrailSparBot"), "bot did not join");
            last = rival.getLocation();
            style = field(field(plugin, "bot"), "style").toString();
            if (!OPPONENT.isEmpty() && !OPPONENT.equals(style)) throw new AssertionError("Unexpected style " + style);
            if (!PROFILE.isEmpty()) {
                int delay = (int) field(field(plugin, "bot"), "delay");
                String actual = style.toLowerCase(Locale.ROOT) + (delay <= 7 ? "-quick" : "-slow");
                if (recorded == null || !actual.equals(PROFILE) || delay < 6 || delay > 9)
                    throw new AssertionError("Unmatched opponent " + PROFILE + " " + style + " " + delay);
                log("profile " + scene + "," + pattern + "," + PROFILE + "," + delay);
            }
            int count = scene.charAt(scene.length()-1) - '0';
            for (int i=0; i<count; i++) {
                var pos = new Location(world, x-1.3-random.nextDouble(), FLOOR, z+new double[]{0, 2, -2, 3.5}[i]);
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

    private int lowerShield() { return 30 + pattern % 24; }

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
        if (route.equals("block") && t == 15) {
            owner.bukkit.getInventory().setItemInMainHand(ItemStack.of(Material.SHIELD));
            owner.draw();
        }
        if (route.equals("recover") && t == 40) {
            owner.bukkit.setFoodLevel(12);
            owner.bukkit.getInventory().setItemInMainHand(ItemStack.of(Material.COOKED_BEEF));
            owner.draw();
        }
        if (route.equals("gate") || hazards()) {
            int steps = Math.max(0, t-15) % 120;
            x = -.5 + speed * Math.min(steps, 120-steps);
        } else if (t > 15) {
            boolean slow = route.equals("recover") && t >= 40 && t < 72
                    || route.equals("block") && t < lowerShield();
            double step = slow ? .043 : speed;
            phase += step / radius;
            double heading = route.equals("switchback") ? 2.05 * Math.sin(phase * 1.65) : phase;
            x += step * Math.cos(heading);
            z += side * step * Math.sin(heading);
        }
        owner.place(x, FLOOR, z, true);
        if (route.equals("gate") || route.equals("grove") || hazards()) {
            // A scripted owner must never be placed in or through a pillar.
            for (int ix=Location.locToBlock(x-.3); ix<=Location.locToBlock(x+.3); ix++)
                for (int iz=Location.locToBlock(z-.3); iz<=Location.locToBlock(z+.3); iz++)
                    if (!world.getBlockAt(ix, FLOOR, iz).isPassable())
                        throw new AssertionError("Blocked owner path " + scene + " " + t);
        }
        if (!route.equals("switchback")) owner.look(rival.getEyeLocation());
    }

    @Override void play() throws Exception {
        if (AFTER && t > 220) {
            // The bout is over. Walk the owner out along the lane and watch
            // normal following without telling a wolf to move or teleport.
            x = Math.min(18.5, x + .19);
            owner.place(x, FLOOR, .5, true);
            if (t == 480) {
                if (pack.stream().anyMatch(w -> w.isDead() || !w.isValid() || w.getY() < FLOOR-5.01))
                    throw new AssertionError("Missing escort in the recovery interval");
                long back = stranded.stream().filter(w -> w.getY() >= FLOOR-.01).count();
                long near = stranded.stream().filter(w -> w.getY() >= FLOOR-.01 &&
                        w.getLocation().distanceSquared(owner.bukkit.getLocation()) <= 64).count();
                log("homecheck " + scene + "," + pattern + "," + portsDuring + "," + (ports-portsDuring)
                        + "," + stranded.size() + "," + back + "," + near);
                finishCourse();
            }
            return;
        }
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
        if (t == 0 && Boolean.getBoolean("escortAudit")) {
            boolean recovery = route.equals("recover");
            audit = route.equals("block") ? new EscortAudit(this, 15, lowerShield(), 220)
                    : new EscortAudit(this, recovery ? 40 : 0, recovery ? 72 : 0, 220);
        }
        if (audit != null) audit.observe(owner.bukkit, rival, ownerHits, hits, wolfHits,
                Boolean.getBoolean("escortWindows") ? field(plugin, "bot") : null);
        // TrailSpar acts before this sample. Lower after the sample, so the first
        // unblocked sample includes the first swing after release. Axes may end it earlier.
        if (route.equals("block") && t + 1 == lowerShield() && owner.bukkit.hasActiveItem()) owner.loose();
        if (d<3.2) close++;
        if (hazards()) {
            if (route.equals("ridge") && here.getY() < FLOOR-5.01)
                throw new AssertionError("Rival escaped the bottom of the trench");
            for (Wolf w : pack) {
                if (!w.isValid() || w.isDead()) continue;
                if (route.equals("ridge") && w.getY() < FLOOR-5.01)
                    throw new AssertionError("Wolf escaped the bottom of the trench");
                if (w.getY() < FLOOR-1) offRoad++;
                if (w.getLocation().getBlock().getType() == Material.COBWEB) trapped++;
            }
        }
        if (t < 220) return;
        if (audit != null) audit.report(pattern);
        if (BOUT) {
            conceded = "limit";
            finish = t;
            finishBout();
            return;
        }
        if (hazards()) log("terrain " + scene + "," + pattern + "," + fallHits + "," + hotHits + "," + trapped + "," + offRoad);
        if (walked < 1 || !Bukkit.dispatchCommand(owner.bukkit, "trailspar stop") ||
                Bukkit.getPlayerExact("TrailSparBot") != null || field(plugin, "bot") != null)
            throw new AssertionError("walk/cleanup failed " + walked);
        if (AFTER) {
            portsDuring = ports;
            stranded = pack.stream().filter(w -> w.getY() < FLOOR-1).toList();
            rival = null;
            return;
        }
        finishCourse();
    }

    private void finishCourse() {
        log("result " + String.join(",", scene, ""+pattern, ""+firstOwnerHit, ""+firstBite, ""+ownerHits,
                ""+wolfHits, ""+hits, f(distance/221), f(pushes==0 ? 0 : away/pushes), ""+ports,
                ""+pack.stream().filter(w -> !w.isDead()).count(), ""+close, ""+attacks, f(walked),
                ""+switch (style) { case "PUSH" -> 1; case "CLEAR" -> 2; case "DART" -> 3; default -> 0; }));
        rival = null;
        cleanUp();
    }

    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void trackReturn(org.bukkit.event.entity.EntityTeleportEvent e) throws Exception {
        if (scene == null || !"ridge".equals(route) || !pack.contains(e.getEntity()) || e.getTo() == null) return;
        Object c = pet((Wolf) e.getEntity());
        // Collect the originating plugin methods in addition to the base probe's raw count.
        // Observe the event after cancellation checks. Never interfere with the return itself.
        String stack = StackWalker.getInstance().walk(frames -> frames
                .filter(f -> f.getClassName().startsWith("dev.trailfang."))
                .map(f -> f.getClassName().substring("dev.trailfang.".length()) + "." + f.getMethodName())
                .limit(10).collect(java.util.stream.Collectors.joining(">")));
        log("return " + String.join(",", scene, ""+pattern, ""+t, ""+pack.indexOf(e.getEntity()),
                f(e.getFrom().getY()-FLOOR), f(e.getTo().getY()-FLOOR), ""+field(c, "transferring"),
                ""+field(c, "emergencyRescue"), stack));
    }

    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void danger(org.bukkit.event.entity.EntityDamageEvent e) {
        if (rival == null || !hazards() || e.isCancelled() || e.getFinalDamage() <= 0 || !pack.contains(e.getEntity())) return;
        switch (e.getCause()) {
            case FALL -> fallHits++;
            case HOT_FLOOR -> hotHits++;
            default -> {}
        }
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
