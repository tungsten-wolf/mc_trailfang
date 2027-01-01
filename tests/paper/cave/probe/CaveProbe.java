package probe;

import java.util.*;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Tight places: a wounded wolf that has to get away from mobs, a pack that fights in a tunnel, and wolves of one
 * owner that stand inside each other. Every scene is drawn as a map, played several times at once and averaged.
 * Run it with two JARs and compare.
 *
 * <pre>
 * #  stone   .  floor   _  a drop of ten   ~  water three deep   L  lava
 * ^  a gap one block high   S  skeleton
 * O  owner   W  healthy wolf   w  wounded wolf   Z  zombie after the wounded wolf   H  zombie after the owner
 * </pre>
 */
public final class CaveProbe extends JavaPlugin implements Listener {
    private static final int Y = 101, LANE = 48, SETTLE = 40;

    private enum Scene {
        /** The way home is free, but it is one block wide, or it winds. */
        TUNNEL(8, 300, 2, "#######################", "#O...........w..Z.....#", "#######################"),
        BEND(8, 300, 2, "################", "#O....##.....###", "#####.##.###.###", "###...##.#...###", "###.####.#.#####", "###......#.w..Z#", "##########.#####", "##########.....#", "###############"),
        /** The mob is on the way home. There is another way round. */
        LOOP(8, 400, 2, "##################", "#O.....Z..w......#", "####.###########.#", "####.............#", "##################"),
        /** A side pocket. The way out first leads towards the mob. */
        ALCOVE(8, 300, 2, "#####################", "#O.................Z#", "############.########", "############.########", "############w########", "#####################"),
        /** No way out except past the mob. */
        DEADEND(8, 300, 2, "################", "#O........Z...w#", "################"),
        WIDE(8, 300, 2, "################", "#O........Z...w#", "#.............#", "################"),
        ROOM(8, 400, 3, "#################", "###########.....#", "###########.....#", "#O.......Z....w.#", "###########.....#", "###########.....#", "#################"),
        ROOMS(8, 400, 3, "#################", "###########.....#", "#O.......Z......#", "#######.###...w.#", "#######.........#", "###########.....#", "#################"),
        TWO(8, 400, 3, "######################", "####....###......#####", "#O...........#.w...Z.#", "####...#..........####", "#######....##...Z#####", "######################"),
        /** A way on behind the owner, and one that only a wolf fits through. */
        PAST(8, 400, 2, "########################", "#.........O......w..Z..#", "########################"),
        CRAWL(8, 300, 2, "################", "#O........Z...w#", "#.############^#", "#.............^#", "################"),
        BOW(8, 300, 3, "########################", "###########..........S.#", "#O..............w......#", "######...#########.....#", "######...#########.....#", "########################"),
        /** Healthy packmates stand between the wounded wolf and the way home. */
        JAM(8, 300, 2, "######################", "#O.......WWw..Z......#", "######################"),

        FIGHT(8, 500, 2, "########################", "#.WWWO.............HHH.#", "########################"),
        FIGHTSOLO(8, 500, 2, "########################", "#.W.O..............HH..#", "########################"),
        FIGHTWIDE(8, 500, 2, "########################", "#..WWO.............HHH.#", "#...W..................#", "########################"),
        FIGHTBEND(8, 500, 2, "################", "#WWWO....#######", "########.#######", "########.#HHH.##", "########......##", "################"),
        FIGHTROOM(8, 500, 3, "###################", "#######.....#######", "#######.WW..#######", "#H.H.....O.....H.H#", "#######..W..#######", "#######.....#######", "###################"),
        FIGHTLONG(8, 500, 2, "########################", "#.WWWO.............HHH.#", "#......................#", "########################"),
        PITS(8, 500, 6, "##################", "#......_...._...H#", "#.WWO.........H..#", "#..W..._...._....#", "#............._.H#", "##################"),

        /** Walking together. Nobody is in danger. */
        BRIDGE(6, 400, 6, "______________________________________", "______________________________________", "...____________________________......", ".WWO.................................", "WW.____________________________......", "______________________________________", "______________________________________"),
        DECK(6, 400, 6, "______________________________________", "..._____________________________......", "W.W...................................", "..WO..................................", "W.....................................", "..._____________________________......", "______________________________________"),
        POND(6, 400, 6, "....~~~~~~~~~~~~~~~~~~~~~~~~~~~~......", "W.W.~~~~~~~~~~~~~~~~~~~~~~~~~~~~......", "..WO~~~~~~~~~~~~~~~~~~~~~~~~~~~~......", "W...~~~~~~~~~~~~~~~~~~~~~~~~~~~~......", "....~~~~~~~~~~~~~~~~~~~~~~~~~~~~......"),
        LEDGE(6, 400, 6, "______________", "_............_", "_..WWO.......#", "#..WW........_", "______________"),
        /** Four wounded wolves on open ground. */
        FLIGHT(6, 300, 8, "......................", "......................", "..............ww...Z..", "...O..........ww......", "...................Z..", "......................", "......................");

        final int runs, ticks, height;
        final String[] map;

        Scene(int runs, int ticks, int height, String... map) {
            this.runs = runs;
            this.ticks = ticks;
            this.height = height;
            this.map = map;
        }

        boolean flee() { return this.ordinal() <= JAM.ordinal() || this == FLIGHT; }
        boolean walks() { return this == BRIDGE || this == DECK || this == POND; }
    }

    private final class Lane {
        final Scene scene;
        final int run, z;
        final Random dice;
        Fake owner;
        double ox, oy, oz;
        final List<Wolf> pack = new ArrayList<>(), weak = new ArrayList<>();
        final List<Mob> mobs = new ArrayList<>();
        final Map<String, Double> sums = new LinkedHashMap<>();
        final Map<String, Integer> touching = new HashMap<>();

        Lane(Scene scene, int run, int z) {
            this.scene = scene;
            this.run = run;
            this.z = z;
            this.dice = new Random(31L * scene.ordinal() + run);
        }

        void count(String key, double value) { this.sums.merge(key, value, Double::sum); }
    }

    private final List<Lane> lanes = new ArrayList<>();
    private World world;
    private int tick, end;

    @Override public void onEnable() {
        this.world = Bukkit.getWorlds().getFirst();
        this.world.setDifficulty(Difficulty.NORMAL);
        this.world.setTime(18000);
        this.world.setGameRule(org.bukkit.GameRules.SPAWN_MOBS, false);
        for (Entity e : this.world.getEntities()) if (e instanceof Mob) e.remove();
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getScheduler().runTaskTimer(this, this::step, 60, 1);
    }

    private void step() {
        try {
            if (this.tick == 0) this.build();
            this.tick++;
            int t = this.tick - SETTLE;
            for (Lane l : this.lanes) {
                l.owner.tick();
                l.owner.bukkit.setHealth(20);
                if (t == 0) this.mobs(l);
                if (t < 1 || t > l.scene.ticks) continue;
                if (l.scene.walks()) {
                    l.ox = Math.min(l.ox + .2, l.scene.map[0].length() - 3.5);
                    l.owner.place(l.ox, l.oy, l.oz, true);
                }
                for (Mob m : l.mobs) if (m.isValid() && !l.weak.isEmpty() && (m.getTarget() == null || !m.getTarget().isValid() || m.getTarget() == l.owner.bukkit)) {
                    l.weak.stream().filter(Wolf::isValid).min(Comparator.comparingDouble(w -> w.getLocation().distanceSquared(m.getLocation()))).ifPresent(w -> hunt(m, w));
                }
                this.sample(l, t);
                if (t == l.scene.ticks) this.close(l);
            }
            if (this.tick > this.end) this.report();
        } catch (Exception e) {
            this.getLogger().log(java.util.logging.Level.SEVERE, "PROBE FAIL", e);
            Bukkit.shutdown();
        }
    }

    private void build() throws Exception {
        String wanted = System.getProperty("scenes", "all");
        Set<String> only = new HashSet<>(Arrays.asList(wanted.split(",")));
        int n = 0, runs = Integer.getInteger("runs", 0);
        for (Scene s : Scene.values()) {
            if (!wanted.equals("all") && !only.contains(s.name())) continue;
            for (int i = 0; i < (runs > 0 ? runs : s.runs); i++) this.open(new Lane(s, i, LANE * n++));
            this.end = Math.max(this.end, SETTLE + s.ticks + 2);
        }
        Bukkit.getServerTickManager().setTickRate(Float.parseFloat(System.getProperty("rate", "60")));
    }

    private void set(int x, int y, int z, Material m) { this.world.getBlockAt(x, y, z).setType(m, false); }

    private void open(Lane l) throws Exception {
        this.lanes.add(l);
        String[] map = l.scene.map;
        for (int x = -1; x <= 3; x++) for (int k = -1; k <= 1; k++) this.world.getChunkAt(x, (l.z >> 4) + k).addPluginChunkTicket(this);
        for (int x = -3; x < 42; x++) for (int k = -3; k < map.length + 3; k++) {
            char c = k < 0 || k >= map.length || x < 0 || x >= map[k].length() ? (l.scene.height > 5 ? '.' : '#') : map[k].charAt(x);
            if (l.scene.height > 5 && (k < 0 || k >= map.length) && map[0].charAt(0) == '_') c = '_';
            int roof = Y + l.scene.height;
            for (int y = Y - 12; y < Y + 9; y++) {
                boolean rock = c == '#' ? y < Y + 3 || l.scene.height < 6 : y < Y && (c != '_' || y < Y - 10) || y >= roof && l.scene.height < 6;
                Material m = rock ? Material.STONE : Material.AIR;
                if (c == '^' && y == Y + 1) m = Material.STONE;
                if (c == '~' && y < Y && y >= Y - 3) m = Material.WATER;
                this.set(x, y, l.z + k, m);
            }
        }
        int pet = 0;
        for (int k = 0; k < map.length; k++) for (int x = 0; x < map[k].length(); x++) {
            char c = map[k].charAt(x);
            if (c != 'O') continue;
            l.ox = x + .5;
            l.oy = Y;
            l.oz = l.z + k + .5;
            l.owner = new Fake(new UUID(77, this.lanes.size()), "P" + this.lanes.size(), this.world, l.ox, l.oy, l.oz);
        }
        for (int k = 0; k < map.length; k++) for (int x = 0; x < map[k].length(); x++) {
            char c = map[k].charAt(x);
            if (c != 'W' && c != 'w') continue;
            double j = l.scene.map.length == 3 ? 0 : .15;
            Wolf wolf = this.world.spawn(new Location(this.world, x + .5 + (l.dice.nextDouble() - .5) * .3, Y, l.z + k + .5 + (l.dice.nextDouble() - .5) * j), Wolf.class, w -> {
                w.setAdult();
                w.setTamed(true);
                w.setOwner(l.owner.bukkit);
                w.getAttribute(Attribute.MAX_HEALTH).setBaseValue(40);
                w.setHealth(40);
                w.setAI(c == 'W' || l.scene == Scene.FLIGHT);
            });
            l.pack.add(wolf);
            if (c == 'w') l.weak.add(wolf);
        }
    }

    private void mobs(Lane l) {
        String[] map = l.scene.map;
        // Wolves drift towards their owner while the plugin loads. Everyone starts from the map.
        int i = 0;
        for (int k = 0; k < map.length; k++) for (int x = 0; x < map[k].length(); x++) {
            char c = map[k].charAt(x);
            if (c == 'W' || c == 'w') {
                Wolf w = l.pack.get(i++);
                w.teleport(new Location(this.world, x + .5 + (l.dice.nextDouble() - .5) * .3, Y, l.z + k + .5));
                w.setAI(true);
                w.setHealth(c == 'w' ? 10 : 40);
            }
            if (c == 'S') {
                l.mobs.add(this.world.spawn(new Location(this.world, x + .5, Y, l.z + k + .5), Skeleton.class));
                continue;
            }
            if (c != 'Z' && c != 'H') continue;
            Zombie zombie = this.world.spawn(new Location(this.world, x + .5 + (l.dice.nextDouble() - .5) * .5, Y, l.z + k + .5), Zombie.class, z -> {
                z.setAdult();
                z.setShouldBurnInDay(false);
                z.getEquipment().clear();
                z.setCanPickupItems(false);
                z.getAttribute(Attribute.SPAWN_REINFORCEMENTS).setBaseValue(0);
            });
            for (Entity rider : zombie.getPassengers()) rider.remove();
            if (zombie.getVehicle() != null) zombie.getVehicle().remove();
            l.mobs.add(zombie);
            if (c == 'H') hunt(zombie, l.owner.bukkit);
        }
    }

    /** setTarget alone raises no event, so the plugin would not learn of the hunt before the first blow. */
    private static void hunt(Mob m, org.bukkit.entity.LivingEntity prey) {
        m.setTarget(prey);
        new org.bukkit.event.entity.EntityTargetLivingEntityEvent(m, prey, org.bukkit.event.entity.EntityTargetEvent.TargetReason.CLOSEST_ENTITY).callEvent();
    }

    private void sample(Lane l, int t) {
        for (int i = 0; i < l.pack.size(); i++) for (int k = i + 1; k < l.pack.size(); k++) {
            Wolf a = l.pack.get(i), b = l.pack.get(k);
            if (!a.isValid() || !b.isValid()) continue;
            Location p = a.getLocation(), q = b.getLocation();
            // The bodies are .6 wide. Less than .36 apart they look like one wolf.
            boolean inside = Math.max(Math.abs(p.getX() - q.getX()), Math.abs(p.getZ() - q.getZ())) < .36 && Math.abs(p.getY() - q.getY()) < .6;
            String pair = i + ":" + k;
            int run = inside ? l.touching.merge(pair, 1, Integer::sum) : 0;
            if (!inside) l.touching.remove(pair);
            l.count("inside", inside ? 1 : 0);
            if (run == 20) l.count("stuck inside 1s", 1);
        }
        long alive = l.mobs.stream().filter(Mob::isValid).count();
        if (!l.mobs.isEmpty() && !l.scene.flee()) l.count("mob ticks", alive);
        for (Wolf w : l.weak) {
            if (!w.isValid()) continue;
            double near = l.mobs.stream().filter(Mob::isValid).mapToDouble(m -> m.getLocation().distance(w.getLocation())).min().orElse(99);
            if (near < 2) l.count("ticks in reach", 1);
        }
        if (l.scene.walks()) for (Wolf w : l.pack) if (w.isValid() && t == l.scene.ticks) l.count("arrived", w.getLocation().distance(l.owner.bukkit.getLocation()) < 7 ? 1 : 0);
        for (Wolf w : l.pack) if (w.isValid() && w.getLocation().getY() < Y - 4) { l.count("fell", 1); w.remove(); }
        if (Boolean.getBoolean("trace") && (Integer.getInteger("traceRun", 0) < 0 || l.run == Integer.getInteger("traceRun", 0)) && t % Integer.getInteger("every", 5) == 0) {
            StringBuilder out = new StringBuilder("TRACE " + l.scene + " " + t);
            for (Wolf w : l.pack) out.append(String.format(Locale.ROOT, " | w %.1f,%.1f,%.1f hp%.0f %s%s", w.getX(), w.getY() - Y, w.getZ() - l.z, w.getHealth(), w.getTarget() == null ? "-" : "T", w.isValid() ? "" : " dead"));
            for (Mob m : l.mobs) if (m.isValid()) out.append(String.format(Locale.ROOT, " | z %.1f,%.1f hp%.0f %s", m.getX(), m.getZ() - l.z, m.getHealth(), m.getTarget() == null ? "-" : m.getTarget() instanceof Wolf ? "wolf" : "owner"));
            this.getLogger().info(out.toString());
        }
    }

    private void close(Lane l) {
        for (Wolf w : l.pack) l.count("wolves lost", w.isValid() ? 0 : 1);
        for (Mob m : l.mobs) {
            l.count("mobs left", m.isValid() ? 1 : 0);
            m.remove();
        }
    }

    private Lane lane(Entity e) {
        int n = Math.floorDiv(e.getLocation().getBlockZ() + 12, LANE), t = this.tick - SETTLE;
        return n >= 0 && n < this.lanes.size() && t > 0 && t <= this.lanes.get(n).scene.ticks ? this.lanes.get(n) : null;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void teleported(EntityTeleportEvent e) {
        Lane l = this.lane(e.getEntity());
        if (l != null && e.getEntity() instanceof Wolf) l.count("teleports", 1);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void hurt(EntityDamageEvent e) {
        Lane l = this.lane(e.getEntity());
        if (l == null) return;
        if (e.getEntity() instanceof Wolf w) l.count(l.weak.contains(w) ? "hits on wounded" : "hits on wolves", 1);
        else if (e.getEntity() == l.owner.bukkit) l.count("owner hits", 1);
        else if (e instanceof EntityDamageByEntityEvent by && by.getDamager() instanceof Wolf) l.count("bites", 1);
    }

    private void report() {
        Map<Scene, Map<String, Double>> all = new EnumMap<>(Scene.class);
        Map<Scene, Integer> runs = new EnumMap<>(Scene.class);
        for (Lane l : this.lanes) {
            runs.merge(l.scene, 1, Integer::sum);
            l.sums.forEach((key, s) -> all.computeIfAbsent(l.scene, k -> new TreeMap<>()).merge(key, s, Double::sum));
        }
        all.forEach((scene, row) -> {
            StringBuilder out = new StringBuilder("PROBE " + scene);
            row.forEach((key, r) -> out.append(String.format(Locale.ROOT, " | %s %.2f", key, r / runs.get(scene))));
            this.getLogger().info(out.toString());
        });
        this.getLogger().info("PROBE done");
        Bukkit.shutdown();
    }
}
