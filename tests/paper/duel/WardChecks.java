package probe;

import io.papermc.paper.event.entity.EntityKnockbackEvent;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

/** Keeping an attacker off the owner when a bite pushes it, as it pushes a player.
 * "push": the attacker cares only about the owner. "turn": it turns on the wolf that bit it for 14 ticks.
 * "step": the same as "push", and the owner backs away slowly.
 * "dodge": the same as "push" at a sprint, and it goes round any wolf in its way.
 * A wolf in the line of a swing at the owner takes the blow. The number is the size of the pack. */
public final class WardChecks extends DuelChecks {
    private static final double WALK = .2159, GROUND = .546, AIR = .91;
    private static final int END = 400;
    private int run, ownerHits, wolfHits, blocked, bites, swing, busy, firstBite, firstHit, since, pushes;
    private static final boolean ESCORT = Boolean.getBoolean("escort");
    private static final boolean SWORD = Boolean.getBoolean("serverSword");
    private int swordTries, outOfReach, shieldUp, shieldBlocks, charged;
    private double healthDamage;
    private int ownerSweeps, wolfSweeps;
    // Whole-server tick time, including the actors and this probe. No per-plugin CPU attribution.
    private final double[] timings = ESCORT && Boolean.getBoolean("realtime") && Boolean.getBoolean("packMotion")
            ? new double[180] : null;
    private int measured;

    @EventHandler
    public void tickEnd(com.destroystokyo.paper.event.server.ServerTickEndEvent event) {
        if (timings != null && scene != null && t >= 0 && t < timings.length)
            timings[measured++] = event.getTickDuration();
    }

    private void timings() {
        if (timings == null) return;
        if (measured != timings.length) throw new AssertionError("Incomplete real-time ticks " + measured);
        StringBuilder s = new StringBuilder("timings ").append(scene).append(',').append(pattern);
        for (double ms : timings) s.append(',').append(Math.round(ms * 1000));
        log(s.toString());
        measured = 0;
    }

    private double x, y, z, vx, vy, vz, gaps, away, ox, oz, speed, side;
    private int pattern, bend, close;
    private String path;
    private boolean hasLead, current;
    private long lastTrace = -1;

    // Read an already computed candidate once per pack sighting. Do not call the predictor
    // from the probe or create a new combat role. Steering can still reject this candidate.
    private void traceLead() throws Exception {
        if (!hasLead) return;
        var roles = (Map<?, ?>) field(type("Pack"), "roles");
        if (!(roles.get(enemy.bukkit) instanceof Map<?, ?> owners)) return;
        Object role = owners.get(owner.bukkit.getUniqueId());
        if (role == null) return;
        Object lead = field(role, "ownerLead");
        long seen = (long) field(lead, "seen");
        if (seen <= lastTrace || (long) field(fang, "time") - seen > 2) return;
        lastTrace = seen;
        Location ahead = (Location) field(lead, "ahead");
        if (ahead == null) return;
        Location here = (Location) field(lead, "last");
        double distance = here.distance(ahead);
        if (!(current ? distance == 0 : distance > 0 && distance <= 1.5 + 1e-6)) throw new AssertionError("lead distance " + distance);
        log(String.format(Locale.ROOT, "lead %s %d %d %.4f %.4f %.4f %.4f %.4f",
                scene, pattern, t, here.getX(), here.getZ(), ahead.getX(), ahead.getZ(), distance));
    }
    private Wolf biter;
    private EscortAudit audit;

    // Same two breaks in the attack even if the first contact never lands.
    // This avoids conditioning the return metric on the previous damage.
    private boolean backing() {
        int a = 24 + pattern % 9, b = 88 + pattern % 11;
        return t >= a && t < a + 13 + pattern % 10 || t >= b && t < b + 13 + pattern % 8;
    }

    private int releaseTick() { return 13 + pattern % 17; }

    // Timing control for an isolated Paper test. Keep the same plugin and all
    // earlier decisions. Switch only the two new flags at the scripted event.
    // No server reload, disk write, movement, cooldown or target changes here.
    private static final boolean UNTIL_TURN = Boolean.getBoolean("untilTurn");
    private Object normal, disabled;

    private void cutTurns() throws Exception {
        int stop = switch (path) {
            case "shield" -> 67 + pattern % 16;
            case "release", "bait" -> releaseTick();
            case "feint" -> 24 + pattern % 9;
            default -> throw new IllegalArgumentException(path);
        };
        if (t != 0 && t != stop) return;
        Object current = field(fang, "cfg");
        if (normal == null) {
            normal = current;
            var ctor = type("Settings").getDeclaredConstructor(org.bukkit.configuration.file.FileConfiguration.class);
            ctor.setAccessible(true);
            var file = fang.getConfig();
            String shield = "combat.ward-shield-release", rush = "combat.ward-rush";
            Object a = file.isSet(shield) ? file.get(shield) : null;
            Object b = file.isSet(rush) ? file.get(rush) : null;
            try {
                file.set(shield, false);
                file.set(rush, false);
                disabled = ctor.newInstance(file);
            } finally {
                file.set(shield, a);
                file.set(rush, b);
            }
            for (String key : new String[]{"ward", "wardIntent", "wardPrediction", "wardCooperation"}) {
                if (!Boolean.TRUE.equals(field(normal, key)) || !Boolean.TRUE.equals(field(disabled, key)))
                    throw new AssertionError("Other escort settings must be on: " + key);
            }
        }
        if (t == stop && current != normal) throw new AssertionError("Unexpected pre-turn settings");
        Object next = t == 0 ? normal : disabled;
        if (current != next) {
            var cfg = fang.getClass().getDeclaredField("cfg");
            cfg.setAccessible(true);
            cfg.set(fang, next);
            var clear = type("Pack").getDeclaredMethod("clearWardTurns");
            clear.setAccessible(true);
            clear.invoke(null);
        }
        var actual = field(fang, "cfg");
        if (actual != next || (Boolean) field(actual, "wardRush") != (t == 0)
                || (Boolean) field(actual, "wardShieldRelease") != (t == 0))
            throw new AssertionError("Unexpected transition flags at " + t);
        log("cut " + scene + "," + pattern + "," + t + "," + (t == 0 ? "on" : "off"));
    }

    // The owner's itinerary never depends on the attacker's or the wolves' success.
    private void walk(int tick) {
        double steps = Math.max(0, tick - 5);
        ox = -15.5 + speed * steps;
        oz = .5;
        switch (path) {
            case "bend" -> {
                ox = -15.5 + speed * Math.min(steps, bend);
                oz += side * speed * Math.max(0, steps - bend);
            }
            case "arc" -> {
                double angle = speed * steps / 7;
                ox = 7 * Math.sin(angle);
                oz -= side * 7 * Math.cos(angle);
            }
            case "tight", "sweep", "figure", "kite", "snack", "shield" -> {
                double radius = switch (path) {
                    case "tight" -> 2.1 + (pattern % 7) * .17;
                    case "sweep" -> 4.5 + (pattern % 9) * .3;
                    default -> 3.6 + (pattern % 6) * .27;
                };
                boolean food = path.equals("snack"), blocking = path.equals("shield");
                double pace = path.equals("sweep") ? .2806 : speed;
                int start = 25 + pattern % 16, duration = food ? 32 : 42;
                double distance = pace * steps;
                if (food || blocking) {
                    distance -= (pace - .043) * Math.clamp(tick - start, 0, duration);
                    if (tick == start) {
                        if (food) owner.bukkit.setFoodLevel(12);
                        owner.bukkit.getInventory().setItemInMainHand(new ItemStack(food ? Material.COOKED_BEEF : Material.SHIELD));
                        owner.draw();
                    }
                    if (tick == start + duration && owner.bukkit.hasActiveItem()) owner.loose();
                }
                double angle = distance / radius;
                double sign = path.equals("figure") && ((int) (angle / (2 * Math.PI)) & 1) == 1 ? -1 : 1;
                ox = radius * Math.sin(angle);
                oz += side * sign * radius * (1 - Math.cos(angle));
            }
            case "release", "bait" -> {
                // The shield is already up at first contact. Short or long block, then
                // stand still, cross, withdraw or advance without issuing an attack.
                if (tick == 1) {
                    owner.bukkit.getInventory().setItemInMainHand(new ItemStack(Material.SHIELD));
                    owner.draw();
                }
                if (tick == releaseTick() && owner.bukkit.hasActiveItem()) owner.loose();
                double walk = speed * Math.clamp(tick - releaseTick(), 0, 42);
                ox = .043 * Math.min(steps, releaseTick() - 5);
                switch ((pattern / 17) % 4) {
                    case 1 -> ox += walk;
                    case 2 -> oz -= side * walk;
                    case 3 -> oz += side * walk;
                }
            }
            case "feint" -> {
                double angle = speed * steps / 4;
                ox = 4 * Math.sin(angle);
                oz += side * 4 * (1 - Math.cos(angle));
            }
            case "brake" -> {
                // Sprint, stop for three seconds, then turn sideways.
                ox = -21.5 + .2806 * Math.min(steps, 55);
                oz += side * speed * Math.max(0, steps - 115);
            }
            case "crawl" -> ox = 8.5 - (.065 + .01 * (pattern % 7)) * steps;
            case "restart" -> {
                ox = -8.5 + speed * Math.min(steps, 40) - speed * Math.max(0, steps-112);
                oz += side * .09 * Math.clamp(steps-50, 0, 26);
            }
            case "hold" -> ox = .5;
            case "reverse" -> ox -= 2 * speed * Math.max(0, steps - bend);
            case "sprint" -> ox = -24 + .2806 * steps;
            case "meal" -> {
                ox -= (speed - .043) * Math.clamp(tick - 20, 0, 32);
                if (tick == 20) {
                    owner.bukkit.setFoodLevel(12);
                    owner.bukkit.getInventory().setItemInMainHand(new ItemStack(Material.COOKED_BEEF));
                    owner.draw();
                }
            }
        }
        owner.place(ox, FLOOR, oz, true);
        owner.bukkit.setSprinting((path.equals("sprint") || path.equals("sweep")
                || path.equals("brake") && steps <= 55) && steps > 0);
        if (path.equals("release") || path.equals("bait") || path.equals("feint") || path.equals("crawl") || path.equals("hold") || path.equals("restart")
                || path.equals("meal") || path.equals("kite") || path.equals("shield") || path.equals("snack"))
            owner.look(enemy.bukkit.getEyeLocation());
    }

    @Override void prepare() {
        resetScene();
        if (++run == 1) {
            if (ESCORT) {
                try {
                    Object config = field(fang, "cfg");
                    try { log("cooperation " + field(config, "wardCooperation")); }
                    catch (NoSuchFieldException old) { log("cooperation legacy"); }
                    Object prediction = field(config, "wardPrediction");
                    hasLead = true;
                    log("ward " + field(config, "ward") + " prediction " + prediction);
                    try {
                        String mode = field(config, "wardTrajectory").toString();
                        current = mode.equals("CURRENT");
                        log("trajectory " + mode + " intent " + field(config, "wardIntent"));
                    } catch (NoSuchFieldException previous) {
                        log("trajectory LINEAR legacy");
                    }
                } catch (NoSuchFieldException legacy) {
                    log("classic Ward");
                } catch (Exception failure) {
                    throw new IllegalStateException(failure);
                }
            }
            int edge = ESCORT ? 31 : 14;
            fill(-31, 31, FLOOR, FLOOR + 4, -edge, edge, Material.AIR);
            fill(-31, 31, FLOOR - 2, FLOOR - 1, -edge, edge, Material.GRASS_BLOCK);
        }
        ownerHits = wolfHits = blocked = bites = swing = busy = since = pushes = 0;
        firstBite = firstHit = -1;
        swordTries = outOfReach = shieldUp = shieldBlocks = charged = 0;
        healthDamage = 0;
        ownerSweeps = wolfSweeps = 0;
        gaps = away = vx = vy = vz = 0;
        biter = null;
        // Another side for every run, the same for every JAR.
        x = 16.5;
        y = FLOOR;
        z = .5 + (run * 7 % 11 - 5);
        ox = .5;
        oz = .5;
        double wx = -3.5;
        if (ESCORT) {
            close = 0;
            path = scene.substring(0, scene.length() - 1);
            pattern = Integer.getInteger("offset", 0) + 1 + (run - 1) % Integer.getInteger("repeat");
            // Bait reuses the owner's route and opening positions from release.
            String opening = path.equals("bait") ? "release" : path;
            var random = new Random(7919L * pattern + opening.hashCode());
            side = pattern % 2 == 0 ? 1 : -1;
            speed = .16 + random.nextDouble() * .055;
            bend = path.equals("bend") ? 55 + random.nextInt(40) : 77 + random.nextInt(24);
            if (owner.bukkit.hasActiveItem()) owner.loose();
            owner.fed = !path.equals("meal") && !path.equals("snack");
            owner.bukkit.getInventory().setItemInMainHand(null);
            enemy.bukkit.getInventory().setItemInMainHand(new ItemStack(Material.IRON_SWORD));
            // Alternate a full and a partial push, independently of which side the attacker comes from.
            boolean swap = Boolean.getBoolean("swapResistance");
            var resistance = enemy.bukkit.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
            resistance.setBaseValue((pattern % 4 < 2) != swap ? .4 : 0);
            if (swap) log("resistance " + scene + "," + pattern + "," + Math.round(100 * resistance.getValue()));
            walk(0);
            double angle = switch (path) {
                case "flee" -> Math.PI;
                case "sprint" -> Math.PI / 4;
                default -> Math.PI / 2;
            } + random.nextDouble() - .5;
            double range = 4.2 + random.nextDouble() * 3;
            x = ox + range * Math.cos(angle);
            z = oz + side * range * Math.sin(angle);
            wx = ox - 1 - random.nextDouble() * 3;
        } else owner.place(ox, FLOOR, oz, true);
        enemy.place(x, y, z, true);
        int count = scene.charAt(scene.length() - 1) - '0';
        for (int i = 0; i < count; i++) pack.add(world.spawn(new Location(world, wx - i * .6, FLOOR, oz + new double[]{0, 2, -2, 3.5}[i]), Wolf.class, w -> {
            w.setAdult();
            w.setTamed(true);
            w.setOwner(owner.bukkit);
            w.getAttribute(Attribute.MAX_HEALTH).setBaseValue(ESCORT ? 40 : 400);
            w.setHealth(ESCORT ? 40 : 400);
        }));
    }

    @Override void play() throws Exception {
        if (scene.startsWith("step")) ox = Math.max(-24, .5 - .1 * Math.max(0, t - 60));
        if (t == 0 && ESCORT && Boolean.getBoolean("escortAudit")) {
            int start = switch (path) {
                case "meal" -> 20;
                case "release", "bait" -> 1;
                case "snack", "shield" -> 25 + pattern % 16;
                default -> 0;
            };
            int length = switch (path) {
                case "meal", "snack" -> 32;
                case "shield" -> 42;
                case "release", "bait" -> releaseTick() - 1;
                default -> 0;
            };
            audit = new EscortAudit(this, start, start + length, 180);
        }
        if (UNTIL_TURN) cutTurns();
        if (ESCORT) walk(t);
        else owner.place(ox, FLOOR, oz, true);
        if (t == 5) for (Wolf w : pack) {
            Object c = Objects.requireNonNull(pet(w));
            var foe = c.getClass().getDeclaredMethod("makeHostile", UUID.class);
            foe.setAccessible(true);
            foe.invoke(c, enemy.bukkit.getUniqueId());
        }
        // A player's own legs: full speed on the ground, almost no control while pushed through the air.
        double dx = ox - x, dz = oz - z, d = Math.max(.01, Math.hypot(dx, dz));
        boolean wave = ESCORT && path.equals("feint"), back = wave && backing();
        boolean patient = ESCORT && path.equals("bait");
        boolean waiting = patient && t < releaseTick() + 2 + pattern % 5;
        boolean ground = y <= FLOOR + 1e-6 && vy <= 0;
        boolean turned = !waiting && (scene.startsWith("turn") || ESCORT && !wave && pattern % 3 == 0) && busy > 0;
        if (waiting) {
            // Walk sideways until two to six ticks after the opening, no sprint or swing.
            if (t > 5) {
                double v = (ground ? WALK * (1-GROUND) : .02) * side;
                vx -= dz / d * v;
                vz += dx / d * v;
            }
        } else if (back) {
            // Walk backwards with a side step. Do not sprint backwards or cancel knockback.
            double v = ground ? WALK * (1-GROUND) : .02;
            double sideStep = (t < 80 ? side : -side) * .6;
            vx += (-.8 * dx - sideStep * dz) / d * v;
            vz += (-.8 * dz + sideStep * dx) / d * v;
        } else if (t > 5 && d > 2 && !turned) {
            double legs = ground ? WALK * (1 - GROUND) : .02;
            if (ESCORT && ground) legs *= 1.3;
            if (scene.startsWith("dodge")) {
                legs *= 1.3;
                Wolf in = null;
                for (Wolf w : pack) {
                    double wx = w.getX() - x, wz = w.getZ() - z, wd = Math.hypot(wx, wz);
                    if (wd < 3.5 && (wx * dx + wz * dz) / d / Math.max(.01, wd) > .6 && (in == null || wd < Math.hypot(in.getX() - x, in.getZ() - z))) in = w;
                }
                if (in != null) {
                    // 60 degrees to the side on which the wolf is not.
                    double turn = dx * (in.getZ() - z) - dz * (in.getX() - x) > 0 ? -Math.PI / 3 : Math.PI / 3;
                    double kx = dx * Math.cos(turn) - dz * Math.sin(turn);
                    dz = dx * Math.sin(turn) + dz * Math.cos(turn);
                    dx = kx;
                }
            }
            vx += dx / d * legs;
            vz += dz / d * legs;
        }
        x += vx;
        z = ESCORT ? z + vz : Math.clamp(z + vz, -12, 13);
        y = Math.max(FLOOR, y + vy);
        vx *= ground ? GROUND : AIR;
        vz *= ground ? GROUND : AIR;
        vy = y <= FLOOR ? 0 : (vy - .08) * .98;
        enemy.place(x, y, z, y <= FLOOR);
        if (busy > 0) busy--;
        if (swing > 0) swing--;
        if (turned && biter != null && biter.isValid()) {
            enemy.look(biter.getLocation().add(0, .42, 0));
            if (swing == 0 && biter.getLocation().distance(enemy.bukkit.getLocation()) < 3) {
                enemy.bukkit.attack(biter);
                swing = 13;
            }
        } else {
            enemy.look(owner.bukkit.getLocation().add(0, 1.1, 0));
            if (!waiting && swing == 0 && Math.hypot(ox - x, oz - z) < 3.2) {
                swing = 13;
                var eye = enemy.bukkit.getEyeLocation();
                Vector to = owner.bukkit.getLocation().add(0, 1.1, 0).toVector().subtract(eye.toVector());
                Wolf in = null;
                double near = to.length() - .3;
                for (Wolf w : pack) {
                    if (w.isDead()) continue;
                    var hit = w.getBoundingBox().rayTrace(eye.toVector(), to.clone().normalize(), near);
                    if (hit != null) { in = w; near = hit.getHitPosition().distance(eye.toVector()); }
                }
                if (in != null) {
                    blocked++;
                    enemy.bukkit.attack(in);
                } else {
                    if (!ESCORT) {
                        if (firstHit < 0) firstHit = t;
                        ownerHits++;
                    }
                    if (SWORD) sword(eye, to);
                    else {
                        owner.bukkit.setNoDamageTicks(0);
                        owner.bukkit.damage(1, enemy.bukkit);
                    }
                }
            }
        }
        if (audit != null) audit.observe(owner.bukkit, enemy.bukkit, ownerHits, bites, wolfHits,
                wave ? (back ? "BACK" : "OWNER")
                        : patient ? (waiting ? "PATIENCE" : turned ? "WOLF" : "OWNER") : null);
        if (Math.hypot(ox - x, oz - z) < 3.2) close++;
        if (firstBite >= 0) { since++; gaps += Math.hypot(ox - x, oz - z); }
        if (Boolean.getBoolean("trace") && ESCORT) {
            traceLead();
            for (Wolf w : pack) {
                Object c = pet(w);
                if (c == null) continue;
                var state = type("Pack").getDeclaredMethod("state", c.getClass());
                state.setAccessible(true);
                Object s = state.invoke(null, c);
                Location goal = (Location) field(s, "goal");
                log(String.format(Locale.ROOT, "escort %s %d %d owner %.2f %.2f foe %.2f %.2f wolf %.2f %.2f %s %s hits %d bites %d",
                    scene, pattern, t, ox, oz, x, z, w.getX(), w.getZ(), field(field(s, "motive"), "why"),
                    goal == null ? "-" : f(goal.getX()) + " " + f(goal.getZ()), ownerHits, bites));
            }
        } else if (Boolean.getBoolean("trace") && t % 5 == 0) {
            var s = new StringBuilder(String.format(Locale.ROOT, "track %s %d %d foe %.2f %.2f", scene, run, t, x, z));
            for (Wolf w : pack) s.append(String.format(Locale.ROOT, " w %.2f %.2f", w.getX(), w.getZ()));
            log(s.toString());
        }
        if (t >= (ESCORT ? 180 : END)) {
            timings();
            if (audit != null) audit.report(pattern);
            if (SWORD) log(String.format(Locale.ROOT, "sword %s,%d,%d,%d,%d,%d,%d,%d,%.6f,%d,%d",
                    scene, pattern, swordTries, outOfReach, charged, shieldUp, shieldBlocks, ownerHits, healthDamage, ownerSweeps, wolfSweeps));
            log("result " + String.join(",", scene, "" + (ESCORT ? pattern : run), "" + firstHit, "" + firstBite, "" + ownerHits, "" + blocked, "" + wolfHits,
                    "" + bites, f(since == 0 ? -1 : gaps / since), f(pushes == 0 ? 0 : away / pushes), "" + ports)
                    + (ESCORT ? "," + pack.stream().filter(w -> !w.isDead()).count() + "," + close : ""));
            cleanUp();
        }
    }
    // Preserve the scripted opponent's decisions. Use its real sword, attack cooldown and
    // the owner's normal hurt timer. Positions still follow the fixed client path.
    private void sword(Location eye, Vector to) {
        double reach = enemy.bukkit.getAttribute(Attribute.ENTITY_INTERACTION_RANGE).getValue();
        var box = owner.bukkit.getBoundingBox();
        if (!box.contains(eye.toVector()) && (to.lengthSquared() < 1e-9
                || box.rayTrace(eye.toVector(), to.normalize(), reach) == null)) {
            outOfReach++;
            return;
        }
        if (enemy.bukkit.getInventory().getItemInMainHand().getType() != Material.IRON_SWORD)
            throw new AssertionError("Expected an iron sword");
        swordTries++;
        if (enemy.bukkit.getAttackCooldown() >= .99f) charged++;
        if (owner.bukkit.isBlocking()) shieldUp++;
        var stat = org.bukkit.Statistic.DAMAGE_BLOCKED_BY_SHIELD;
        int before = owner.bukkit.getStatistic(stat);
        enemy.bukkit.attack(owner.bukkit);
        if (owner.bukkit.getStatistic(stat) > before) shieldBlocks++;
    }

    private static String f(double v) { return String.format(Locale.ROOT, "%.2f", v); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void struck(EntityDamageByEntityEvent e) {
        if (scene == null || e.getFinalDamage() <= 0) return;
        if (ESCORT && e.getDamager() == enemy.bukkit && e.getEntity() == owner.bukkit) {
            if (firstHit < 0) firstHit = t;
            if (SWORD) {
                healthDamage += e.getFinalDamage();
                if (e.getCause() == EntityDamageByEntityEvent.DamageCause.ENTITY_SWEEP_ATTACK) ownerSweeps++;
            }
            ownerHits++;
        }
        if (e.getDamager() == enemy.bukkit && pack.contains(e.getEntity())) {
            if (SWORD && e.getCause() == EntityDamageByEntityEvent.DamageCause.ENTITY_SWEEP_ATTACK) wolfSweeps++;
            wolfHits++;
        }
        if (e.getEntity() == enemy.bukkit && pack.contains(e.getDamager())) {
            bites++;
            if (firstBite < 0) firstBite = t;
            biter = (Wolf) e.getDamager();
            busy = 14;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void pushed(EntityKnockbackEvent e) {
        if (scene == null || e.getEntity() != enemy.bukkit) return;
        var k = e.getKnockback();
        double size = Math.hypot(k.getX(), k.getZ());
        if (size < 1e-6) return;
        vx = vx / 2 + k.getX();
        vz = vz / 2 + k.getZ();
        if (y <= FLOOR) vy = .36;
        double dx = x - ox, dz = z - oz;
        pushes++;
        // 1: straight away from the owner. -1: into the arms of the owner.
        away += (k.getX() * dx + k.getZ() * dz) / size / Math.max(.01, Math.hypot(dx, dz));
    }
}
