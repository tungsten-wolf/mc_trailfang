package probe;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityTeleportEvent;
import org.bukkit.plugin.java.JavaPlugin;

/** Separate loaded lanes, new actors for each scene. The test world and all actors are disposable. */
public final class FieldProbe extends JavaPlugin implements Listener {
    static final boolean WIDE = Boolean.getBoolean("trial.spear_wide");
    static final int Y = Boolean.getBoolean("trial.nether") ?
        (System.getProperty("body.depth") == null ? 144 : 192) : 120, SPACING = WIDE ? 96 : 80;
    private static final int WARM = 56;
    private final List<Lane> lanes = new ArrayList<>();
    private final List<String> kinds = Arrays.asList(System.getProperty("scenes").split(","));
    private final int cycles = Integer.getInteger("cycles", 1);
    private final int offset = Integer.getInteger("offset", 0);
    private final int repeat = Integer.getInteger("repeat", 4);
    private static final boolean TRACE = Boolean.getBoolean("trace");
    World world;
    private int phase, time = -WARM - 1;
    private int lead = Integer.getInteger("trial.lead", 0);
    private TickCost timing;
    private EntryTrace entry;
    private final int observe = Integer.getInteger("observe",0);
    private String schema;

    @Override public void onEnable() {
        world = Bukkit.getWorlds().getFirst();
        if (Boolean.getBoolean("trial.nether")) {
            world.setGameRule(org.bukkit.GameRules.SPAWN_MOBS, false);
            world = Bukkit.getWorlds().stream().filter(w -> w.getEnvironment() == World.Environment.NETHER)
                .findFirst().orElseThrow();
        }
        world.setDifficulty(Difficulty.NORMAL);
        if (TrialStreams.enabled() && !world.setGameRule(org.bukkit.GameRules.MOB_DROPS, false))
            throw new IllegalStateException("Cannot isolate random drops");
        if (world.getEnvironment() == World.Environment.NORMAL) {
            world.setTime(18000);
            world.setStorm(false);
            world.setGameRule(org.bukkit.GameRules.ADVANCE_TIME, false);
            world.setGameRule(org.bukkit.GameRules.ADVANCE_WEATHER, false);
        }
        world.setGameRule(org.bukkit.GameRules.NATURAL_HEALTH_REGENERATION, false);
        if (!world.setGameRule(org.bukkit.GameRules.SPAWN_MOBS, false))
            throw new IllegalStateException("Cannot isolate natural spawns");
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getScheduler().runTaskTimer(this, this::step, 45, 1);
    }

    private Lane scene(String kind, int number) {
        if (kind.startsWith("FLOOD_")) return new FloodLane(this,kind,number);
        if (kind.startsWith("EMBER_")) return new EmberLane(this,kind,number);
        if (kind.equals("BODY_SURVEY")) return new DeltaSurvey(this,kind,number);
        if (kind.startsWith("BODY_") && System.getProperty("body.team") != null)
            return new TeamLane(this,kind,number);
        if (kind.startsWith("BODY_") && System.getProperty("body.pack") != null)
            return new PackBodyLane(this,kind,number);
        if (kind.startsWith("BODY_")) return new BodyLane(this,kind,number);
        if (kind.startsWith("PLEA") || kind.startsWith("COAT") || kind.equals("SHEARS") || kind.equals("CRACK"))
            return new SoundLane(this, kind, number);
        if (kind.equals("GROVE") || kind.equals("GULLY")) return new GroveLane(this,kind,number);
        if (kind.equals("PAWOPEN") || kind.equals("PAWLEDGE") || kind.equals("PAWNOTCH"))
            return new PawFireLane(this,kind,number);
        if (kind.endsWith("GROVE") || kind.endsWith("GULLY")) return new WildHeatLane(this,kind,number);
        if (kind.equals("IRONCHECK") || kind.equals("GOLDCHECK") || kind.equals("IRONPACE")
                || kind.equals("GOLDPACE") || kind.equals("GOLDFALL"))
            return new SpearCalibration(this, kind, number);
        if (EntryLane.SCENES.contains(kind) || SpearTrial.SCENES.contains(kind)) return new EntryLane(this,kind,number);
        if (AtlasLane.SCENES.contains(kind)) return new AtlasLane(this, kind, number);
        if (RouteLane.SCENES.contains(kind)) return new RouteLane(this, kind, number);
        if (RoughLane.SCENES.contains(kind)) return new RoughLane(this, kind, number);
        if (IgnitionLane.SCENES.contains(kind)) return new IgnitionLane(this,kind,number);
        if (SpreadLane.SCENES.contains(kind)) return Boolean.getBoolean("heat.pack")
                ? new PackSpreadLane(this, kind, number) : new SpreadLane(this, kind, number);
        if (StrollLane.SCENES.contains(kind)) return new StrollLane(this, kind, number);
        if (ChoiceLane.SCENES.contains(kind)) return new ChoiceLane(this, kind, number);
        if (IdleLane.SCENES.contains(kind)) return new IdleLane(this,kind,number);
        if (ContactLane.SCENES.contains(kind)) return new ContactLane(this, kind, number);
        if (DimensionLane.SCENES.contains(kind)) return new DimensionLane(this, kind, number);
        if (FuseLane.SCENES.contains(kind)) return new FuseLane(this, kind, number);
        if (DirectionLane.SCENES.contains(kind)) return new DirectionLane(this, kind, number);
        if (MonsterLane.knows(kind)) return new MonsterLane(this, kind, number);
        if (HomeLane.SCENES.contains(kind)) return new HomeLane(this, kind, number);
        if (TriageLane.SCENES.contains(kind)) return new TriageLane(this, kind, number);
        return switch (kind) {
            case "UNLOADED", "RESTGLIDE", "VOIDGLIDE", "TOUCHDOWN" -> new GlideLane(this, kind, number);
            case "WINGS", "GLIDE", "SHELF", "EMBERS", "NOSPOT", "STALE", "PLAIN", "WALL", "OPEN",
                    "INTACT", "SEAT", "LEASH", "DOOR", "DETACHED", "HIGHGLIDE", "CRUISE", "ICEPAD",
                    "LEAVES", "DROPTREE", "OVERHANG", "ISLAND", "DRIFT", "WINGWALL", "PACKWALL", "BLOCKED",
                    "NEARWALL", "SWITCH", "SIEGED", "LONGOPEN", "CANCELLED", "GLASS" -> new RecallLane(this, kind, number);
            case "ARROW", "ANGLE", "BOLT", "SHORT", "SPEAR", "BLAZE", "PAIR", "COVER", "MISS", "OVER",
                    "BURN", "BRINK", "TUBE", "PURSUE" -> new MissileLane(this, kind, number);
            case "ARCHER", "RAIDER", "FIRESTORM", "HOMING", "CROSSFIRE" -> new RangeLane(this, kind, number);
            case "SOLO", "TRIO", "BOWGUARD", "INJURED", "EXPOSED", "ARMORED",
                 "MIXBARE", "MIXIRON", "MIXPLATE", "MIXAID" -> new SkirmishLane(this, kind, number);
            default -> new TrailLane(this, kind, number);
        };
    }

    private int prepared;

    private void step() {
        try {
            boolean batch = WIDE || kinds.getFirst().startsWith("BODY_");
            if (batch && prepared < repeat) {
                // Prepare the larger arena in batches before recording any encounter.
                for (int x=-2; x<=3; x++) for (int z=(WIDE ? -3 : -2); z<=2; z++)
                    world.getChunkAt(x,(prepared*SPACING >> 4)+z).addPluginChunkTicket(this);
                prepared++;
                return;
            }
            if (lead > 0) {
                if (lead == Integer.getInteger("trial.lead")) Bukkit.getServerTickManager().setTickRate(Integer.getInteger("rate", 80));
                lead--;
                return;
            }
            if (time == -WARM - 1 && phase == 0 && Boolean.getBoolean("trailfang.measure"))
                timing = new TickCost();
            if (time == -WARM - 1 && phase == 0 && Boolean.getBoolean("entry"))
                entry = new EntryTrace();
            if (timing != null && time > 0) timing.read(phase / kinds.size(), lanes.getFirst().kind, time);
            time++;
            if (time == -WARM) {
                if (phase == 0) {
                    Bukkit.getServerTickManager().setTickRate(Integer.getInteger("rate", 80));
                    if (!batch) for (int i = 0; i < repeat; i++)
                        for (int x = -2; x <= 3; x++) for (int z = -2; z <= 2; z++)
                            world.getChunkAt(x, (i * SPACING >> 4) + z).addPluginChunkTicket(this);
                }
                for (int i = 0; i < repeat; i++) {
                    Lane l = scene(kinds.get(phase % kinds.size()), i);
                    if (phase == 0 && i == 0) {
                        schema = l.header();
                        getLogger().info("PROBE " + schema);
                    }
                    if (!l.header().equals(schema)) throw new IllegalArgumentException("Run different CSV schemas separately");
                    lanes.add(l);
                    l.build();
                }
            }
            if (time == -WARM + 3 && TrialStreams.enabled()) TrialStreams.align(world, phase);
            if (time == 1 && TrialStreams.enabled()) TrialStreams.beforeRelease(world, phase);
            for (Lane l : lanes) {
                if (time == -WARM + 3) {
                    l.spawn();
                    if (TrialStreams.enabled() && l.index == 0) TrialStreams.check(l, phase);
                }
                if (l instanceof EntryLane test && time > 1 && test.footwork != null)
                    test.footwork.input(test, time);
                if (l instanceof TeamLane team && time > 1) team.input(time);
                if (l instanceof FloodLane flood) flood.input(time);
                if (l instanceof EmberLane duel) duel.input(time);
                if (l.owner != null) l.owner.tick();
                else if (!(l instanceof DimensionLane)) continue;
                if (time > 0) {
                    l.play(time);
                    l.sample(time);
                    if (entry != null) entry.sample(l,time);
                }
            }
            if (time >= (observe > 0 ? observe : lanes.getFirst().length())) {
                for (Lane l : lanes) {
                    if (entry != null) entry.finish(l);
                    l.close();
                    getLogger().info("PROBE " + l.row());
                }
                lanes.clear();
                time = -WARM - 1;
                if (++phase == kinds.size()*cycles) {
                    if (timing != null) timing.save();
                    if (entry != null) entry.close();
                    getLogger().info("PROBE done");
                    Bukkit.getScheduler().cancelTasks(this);
                    Bukkit.shutdown();
                }
            }
        } catch (Throwable error) {
            getLogger().log(java.util.logging.Level.SEVERE, "PROBE FAIL", error);
            Bukkit.getScheduler().cancelTasks(this);
            Bukkit.shutdown();
        }
    }

    abstract static class Lane {
        final FieldProbe app;
        final World world;
        final String kind;
        final int index, run, z;
        final List<Entity> actors = new ArrayList<>();
        Fake owner;
        Wolf wolf;
        int ports, firstPort = -1, unsafe, reached = -1, bites, firstBite = -1, wolfHits, ownerHits;
        int burns, lava, falls, lost, jumps, shots, struck, allyHits, breakSounds, whines, leaks;
        int helped, self, guard, hazard, blocked;
        double distance = -1, far, peak, damage;
        String ownerHp = "", mateHp = "";
        boolean ground;
        static final String HEADER = "scene,run,ports,firstPort,unsafe,portDistance,arrived,bites,firstBite,"
            + "wolfHits,ownerHits,burnTicks,lavaTicks,fallTicks,lost,jumps,furthest,peak,wolfDamage,"
            + "shots,struck,allyHits,breakSounds,whines,leaks,helped,self,guard,hazard,blocked,ownerHp,mateHp";

        Lane(FieldProbe app, String kind, int index) {
            this.app = app;
            this.world = app.world;
            this.kind = kind;
            this.index = index;
            int sequence = app.offset + app.phase / app.kinds.size() * app.repeat + index;
            this.run = kind.equals("GROVE") || kind.equals("GULLY") ? Integer.getInteger("fixed.crop",sequence) : sequence;
            this.z = index * SPACING;
        }

        Location at(double x, double y, double dz) {
            return new Location(world, x, Y + y, z + .5 + dz);
        }

        void block(int x, int y, int dz, Material type) {
            world.getBlockAt(x, Y + y, z + dz).setType(type, false);
        }

        void fill(int a, int b, int y, int low, int high, Material type) {
            for (int i = a; i <= b; i++) for (int k = low; k <= high; k++) block(i, y, k, type);
        }

        void deck(int a, int b, int width) {
            fill(a, b, -1, -width, width, Material.STONE);
        }

        void clean() {
            for (int x = -12; x <= 43; x++) for (int k = -14; k <= 14; k++) for (int y = -5; y <= 6; y++) {
                var b = world.getBlockAt(x, Y + y, z + k);
                if (!b.getType().isAir()) b.setType(Material.AIR, false);
            }
        }

        UUID ownerId(int role) {
            return new UUID(379, 1000L * app.phase + 100 * role + index + 1);
        }

        Fake fake(int role, double x, double dz) throws Exception {
            UUID id = ownerId(role);
            return new Fake(id, "Field" + id.getLeastSignificantBits(), world, x, Y, z + .5 + dz);
        }

        Wolf pet(double x, double dz) {
            Wolf w = world.spawn(at(x, 0, dz), Wolf.class, entity -> {
                entity.setAdult();
                entity.setTamed(true);
                entity.setOwner(owner.bukkit);
                entity.getAttribute(Attribute.MAX_HEALTH).setBaseValue(40);
                entity.setHealth(40);
            });
            actors.add(w);
            return w;
        }

        void spawn() throws Exception {
            owner = fake(0, 1.5, 0);
            wolf = pet(.5, 0);
        }

        abstract void build();
        abstract void play(int t);
        abstract int length();

        boolean traced() { return TRACE && index == Integer.getInteger("trace.lane", 0); }

        void sample(int t) {
            if (!wolf.isValid()) return;
            if (wolf.getTarget() != null && !actors.contains(wolf.getTarget()))
                throw new AssertionError("Unscripted opponent " + kind + " " + wolf.getTarget().getType());
            Location a = wolf.getLocation();
            if (wolf.isInLava()) lava++;
            if (wolf.getFireTicks() > 0) burns++;
            if (a.getY() < Y - 3 && !(kind.equals("DROPTREE") && a.getY() == world.getMinHeight()+4
                    && a.clone().subtract(0,1,0).getBlock().getType() == Material.GRASS_BLOCK)) falls++;
            if (ground && !wolf.isOnGround() && wolf.getVelocity().getY() > .14) jumps++;
            ground = wolf.isOnGround();
            far = Math.max(far, a.getX());
            peak = Math.max(peak, a.getY() - Y);
            if (traced()) app.getLogger().info(String.format(Locale.ROOT,
                "TRACE %s %d x%.3f y%.3f z%.3f vx%.3f vy%.3f vz%.3f ground=%s path=%s hp=%.1f target=%s",
                kind, t, a.getX(), a.getY()-Y, a.getZ()-z-.5, wolf.getVelocity().getX(),
                wolf.getVelocity().getY(), wolf.getVelocity().getZ(), ground, wolf.getPathfinder().hasPath(),
                wolf.getHealth(), wolf.getTarget() == null ? "-" : wolf.getTarget().getType()));
        }

        void close() {
            for (Entity e : actors) {
                if (e instanceof Wolf && (!e.isValid() || e.isDead())) lost++;
                e.remove();
            }
            owner.leave();
            for (Entity e : world.getNearbyEntities(at(12, 0, 0), 34, 27, 34)) {
                if (e instanceof Projectile || e instanceof Mob || e instanceof org.bukkit.entity.Item) e.remove();
            }
            clean();
        }

        String header() { return HEADER; }

        String row() {
            return String.join(",", kind, ""+run, ""+ports, ""+firstPort, ""+unsafe, f(distance), ""+reached,
                ""+bites, ""+firstBite, ""+wolfHits, ""+ownerHits, ""+burns, ""+lava, ""+falls, ""+lost,
                ""+jumps, f(far), f(peak), f(damage), ""+shots, ""+struck, ""+allyHits, ""+breakSounds,
                ""+whines, ""+leaks, ""+helped, ""+self, ""+guard, ""+hazard, ""+blocked, ownerHp, mateHp);
        }

        static String f(double n) { return String.format(Locale.ROOT, "%.3f", n); }

        void port(Location end, int tick) {
            ports++;
            if (firstPort < 0) {
                firstPort = tick;
                distance = end.distance(owner.bukkit.getLocation());
            }
            if (TRACE) app.getLogger().info("PORT " + kind + " " + tick + " " + end.toVector());
        }

        double thermal;

        void hurt(EntityDamageEvent e, int tick) {
            if (e.getEntity() == wolf) {
                wolfHits++;
                damage += e.getFinalDamage();
                switch (e.getCause()) {
                    case FIRE, FIRE_TICK, LAVA -> {
                        thermal += e.getFinalDamage();
                        if (TRACE && e.getCause()!=EntityDamageEvent.DamageCause.FIRE_TICK) {
                            app.getLogger().info("HEAT_HIT "+kind+" "+run+" "+tick+" "+e.getCause()
                                +" "+f(wolf.getX())+" "+f(wolf.getY()-Y)+" "+f(wolf.getZ()-z-.5));
                            if (e instanceof org.bukkit.event.entity.EntityDamageByBlockEvent hit && hit.getDamager()!=null) {
                                var block=hit.getDamager();
                                app.getLogger().info("HEAT_BLOCK "+kind+" "+run+" "+tick+" "+block.getType()
                                    +" "+block.getX()+" "+(block.getY()-Y)+" "+(block.getZ()-z));
                            }
                        }
                    }
                    default -> { }
                }
                if (e instanceof EntityDamageByEntityEvent b && b.getDamager() instanceof Projectile) struck++;
            } else if (e.getEntity() == owner.bukkit) ownerHits++;
            else if (e instanceof EntityDamageByEntityEvent b && b.getDamager() == wolf) {
                bites++;
                if (firstBite < 0) firstBite = tick;
            }
        }
    }

    private Lane lane(Entity e) {
        int i = (int)Math.round(e.getZ() / SPACING);
        return time > 0 && i >= 0 && i < lanes.size() ? lanes.get(i) : null;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void bred(org.bukkit.event.entity.CreatureSpawnEvent e) {
        if (e.getEntity() instanceof org.bukkit.entity.Shulker child
                && e.getSpawnReason() == org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.BREEDING
                && lane(child) instanceof RangeLane encounter && encounter.kind.equals("HOMING"))
            encounter.offspring(child);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void jump(com.destroystokyo.paper.event.entity.EntityJumpEvent event) {
        if (lane(event.getEntity()) instanceof IdleLane rest && rest.wolf==event.getEntity() && time>=rest.request) {
            rest.attempts++;
            if (event.isCancelled()) rest.cancelled++;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void launched(org.bukkit.event.entity.ProjectileLaunchEvent e) {
        if (lane(e.getEntity()) instanceof RangeLane encounter) encounter.fired(e.getEntity());
    }

    // Do not let a column of liquid below a clipped forest survive into the following trial.
    @EventHandler(ignoreCancelled = true)
    public void limitFlow(org.bukkit.event.block.BlockFromToEvent e) {
        int i = (int)Math.round((double)e.getBlock().getZ() / SPACING);
        if (i>=0 && i<lanes.size() && lanes.get(i) instanceof WildHeatLane wild
                && !wild.inside(e.getToBlock())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void flowed(org.bukkit.event.block.BlockFromToEvent e) {
        int i = (int)Math.round((double)e.getBlock().getZ() / SPACING);
        if (time > 0 && i >= 0 && i < lanes.size() && lanes.get(i) instanceof TrailLane trail) trail.flow(e);
        if (e.getBlock().getType() == org.bukkit.Material.LAVA) spread(e.getToBlock(),true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void lit(org.bukkit.event.block.BlockSpreadEvent e) {
        if (e.getNewState().getType() == org.bukkit.Material.FIRE) spread(e.getBlock(),false);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void ignited(org.bukkit.event.block.BlockIgniteEvent e) {
        if (e.getCause()!=org.bukkit.event.block.BlockIgniteEvent.IgniteCause.LAVA) return;
        int i=(int)Math.round((double)e.getBlock().getZ()/SPACING);
        if (time>0 && i>=0 && i<lanes.size() && lanes.get(i) instanceof IgnitionLane lane)
            lane.spark(e.getBlock(),time);
    }

    private void spread(org.bukkit.block.Block block, boolean lava) {
        int i = (int)Math.round((double)block.getZ() / SPACING);
        if (time<=0 || i<0 || i>=lanes.size()) return;
        if (lanes.get(i) instanceof SpreadLane lane) lane.spread(block,lava,time);
        if (lanes.get(i) instanceof WildHeatLane wild) wild.spread(block,lava,time);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void teleported(EntityTeleportEvent e) {
        Lane l = lane(e.getEntity());
        if (entry != null && e.getEntity() instanceof Wolf w && e.getTo() != null) entry.port(l, time, w, e.getTo());
        if (l instanceof HomeLane home) home.crossingPort(e.getEntity(),e.getTo());
        if (l instanceof RouteLane route && route.mates.contains(e.getEntity())) route.packPorts++;
        if (l instanceof RoughLane rough && e.getEntity() instanceof Wolf m && rough.mates.contains(m)) rough.ported.add(m);
        if (l instanceof PackSpreadLane pack && e.getEntity() instanceof Wolf m && pack.mates.contains(m)) pack.ported.add(m);
        if (l instanceof PackBodyLane pack && e.getTo() != null) pack.ported(e.getEntity(), time);
        if (l instanceof TeamLane team && e.getTo() != null) team.ported(e.getEntity(), time);
        if (l != null && l.wolf != null && e.getEntity().getUniqueId().equals(l.wolf.getUniqueId()) && e.getTo() != null) l.port(e.getTo(), time);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void cancel(EntityDamageByEntityEvent e) {
        Lane l = lane(e.getEntity());
        if (l instanceof FuseLane bomb && bomb.cancel(e)) e.setCancelled(true);
        if (l != null && l.kind.equals("CANCELLED") && e.getEntity() == l.owner.bukkit) {
            l.shots++;
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void separate(EntityDamageByEntityEvent e) {
        if (lane(e.getEntity()) instanceof BodyLane body && body.silence(e)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void impulse(io.papermc.paper.event.entity.EntityKnockbackEvent e) {
        if (lane(e.getEntity()) instanceof TeamLane team) team.force(e, time);
        if (e.getEntity() instanceof Wolf && lane(e.getEntity()) instanceof BodyLane body
                && body.wolf == e.getEntity()) body.impulse(time);
        if (TrialStreams.enabled() && e.getEntity() instanceof org.bukkit.entity.Player
                && lane(e.getEntity()) instanceof BodyLane body && body.owner.bukkit == e.getEntity()) {
            body.ownerPushed();
            var v=e.getKnockback();
            getLogger().info("BODY_OWNER_PUSH "+body.kind+" "+body.run+" "+time+" "
                    +Lane.f(v.getX())+" "+Lane.f(v.getY())+" "+Lane.f(v.getZ()));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void brake(io.papermc.paper.event.entity.EntityMoveEvent event) {
        if (event.isCancelled() && event.getEntity() instanceof Wolf && lane(event.getEntity()) instanceof BodyLane body
                && body.wolf == event.getEntity()) body.brake(time,event.getFrom(),event.getTo());
    }

    // A plugin can still steer an unaware animal before the first tick. Hold
    // its starting block only during setup, never after releasing the mob.
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void lineUp(io.papermc.paper.event.entity.EntityMoveEvent e) {
        if (time>0 || !(e.getEntity() instanceof Wolf w)) return;
        int i=(int)Math.round(w.getZ()/SPACING);
        if(i>=0 && i<lanes.size() && (lanes.get(i) instanceof BodyLane || lanes.get(i) instanceof EmberLane || lanes.get(i) instanceof FloodLane)
                && lanes.get(i).actors.contains(w)
                && e.getFrom().distanceSquared(e.getTo())>1e-12) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void start(org.bukkit.event.block.BlockDamageEvent e) {
        if (lane(e.getPlayer()) instanceof HomeLane home) home.start(e);
    }
    @EventHandler
    public void abort(org.bukkit.event.block.BlockDamageAbortEvent e) {
        if (lane(e.getPlayer()) instanceof HomeLane home) home.abort();
    }
    @EventHandler
    public void crack(io.papermc.paper.event.block.BlockBreakProgressUpdateEvent e) {
        if (e.getProgress()>0 && lane(e.getEntity()) instanceof HomeLane home) home.crack();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void prime(org.bukkit.event.entity.ExplosionPrimeEvent e) {
        if (lane(e.getEntity()) instanceof FuseLane l && e.getEntity() instanceof org.bukkit.entity.Creeper bomb)
            l.explode(bomb, time);
    }

    @EventHandler(ignoreCancelled = true)
    public void terrain(org.bukkit.event.entity.EntityExplodeEvent e) {
        if (lane(e.getEntity()) instanceof FuseLane) e.blockList().clear();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void hurt(EntityDamageEvent e) {
        Lane l = lane(e.getEntity());
        if (l != null) {
            if (entry != null) entry.hit(l,time,e);
            l.hurt(e,time);
        }
    }
}
