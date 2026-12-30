package probe;

import com.destroystokyo.paper.entity.ai.VanillaGoal;
import io.papermc.paper.event.entity.EntityKnockbackEvent;
import io.papermc.paper.event.entity.EntityPushedByEntityAttackEvent;
import io.papermc.paper.event.player.PlayerArmSwingEvent;
import java.lang.reflect.Field;
import java.util.*;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.*;
import org.bukkit.entity.minecart.ExplosiveMinecart;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.CrossbowMeta;
import org.bukkit.plugin.java.JavaPlugin;

/** Disposable Paper-only scenes. Uses the same mock players as pursuit, never a live world. */
public class DuelChecks extends JavaPlugin implements Listener {
    static final int FLOOR = 100, OPEN = 190;
    World world;
    Fake owner, enemy;
    final UUID guardOwner = UUID.randomUUID();
    JavaPlugin fang;
    private final ArrayDeque<String> plans = new ArrayDeque<>();
    final List<Wolf> pack = new ArrayList<>();
    final Set<UUID> fallen = new HashSet<>();
    private final Map<Wolf, Integer> atLip = new HashMap<>();
    String scene;
    int t, gapTicks, longest, bites, direct, sweep, ports, packed, first, missed, strikeAt, blind;
    private Block cut;
    private int digAt;
    private ExplosiveMinecart cart;
    private EnderCrystal near, far;
    int idleZone, primedZone, better, stale, worse, ignored, arrows, fireZone, fastZone;
    final List<Arrow> bolts=new ArrayList<>();

    @Override public void onEnable() {
        if (!Boolean.getBoolean("duelChecks")) throw new IllegalStateException("Isolated runs only");
        getServer().getPluginManager().registerEvents(this, this);
        if (strikes != null) getServer().getPluginManager().registerEvents(strikes, this);
        Bukkit.getScheduler().runTaskLater(this, () -> {
            try {
                world = Bukkit.getWorlds().getFirst();
                if (!Boolean.getBoolean("preloadArena")) {
                    startChecks();
                    return;
                }
                // Prepare the same sixteen chunks before starting any scene.
                // Never block the server thread while new light data is built.
                var ready = new ArrayList<java.util.concurrent.CompletableFuture<Chunk>>();
                for (int x = -2; x <= 1; x++) for (int z = -2; z <= 1; z++)
                    ready.add(world.getChunkAtAsync(x, z, true));
                java.util.concurrent.CompletableFuture.allOf(ready.toArray(java.util.concurrent.CompletableFuture[]::new))
                    .whenComplete((unused, error) -> Bukkit.getScheduler().runTask(this, () -> {
                        if (error != null) fail(error);
                        else {
                            log("prepared " + ready.size());
                            startChecks();
                        }
                    }));
            } catch (Throwable e) { fail(e); }
        }, 40);
    }

    private void startChecks() {
        try {
            fang = (JavaPlugin) getServer().getPluginManager().getPlugin("TrailFang");
            owner = new Fake("TrialOwner", world, -8, FLOOR, .5);
            enemy = new Fake("TrialEnemy", world, 8, FLOOR, .5);
            for (int x = -2; x <= 1; x++) for (int z = -2; z <= 1; z++)
                world.addPluginChunkTicket(x, z, this);
            world.setDifficulty(Difficulty.NORMAL);
            world.setGameRule(org.bukkit.GameRules.SPAWN_MOBS, false);
            for (String name : System.getProperty("scenes").split(","))
                for (int i = 0; i < Integer.getInteger("repeat"); i++) plans.add(name);
            log("version " + (fang == null ? "standalone" : fang.getPluginMeta().getVersion()));
            if (fang != null && Boolean.getBoolean("escort")) {
                Object cfg = field(fang, "cfg");
                try { log("release " + field(cfg, "wardShieldRelease") + " rush " + field(cfg, "wardRush")); }
                catch (NoSuchFieldException old) { log("no escort transitions"); }
            }
            Bukkit.getScheduler().runTaskTimer(this, this::tick, 30, 1);
            if (!Boolean.getBoolean("realtime")) Bukkit.getServerTickManager().requestGameToSprint(500000);
        } catch (Throwable e) { fail(e); }
    }

    // "far": bites from beyond the plugin's own reach, which must stay 0. "longer than vanilla": those the game itself would not have landed.
    final StrikeAudit strikes = Boolean.getBoolean("packExposure") ? new StrikeAudit() : null;

    // Observe the actual attacking wolf. Comparing all three pushes with the position
    // of the first wolf in the list would mistake formation angles for rotation.
    final class StrikeAudit implements Listener {
        private final Map<UUID, Integer> last = new HashMap<>();
        private int landed, intervals, pushes, shortest;
        private double farthest, angle, strength, vertical;
        private EntityKnockbackEvent sample;
        private org.bukkit.util.Vector before;

        void reset() {
            sample = null;
            before = null;
            last.clear();
            landed = intervals = pushes = 0;
            shortest = Integer.MAX_VALUE;
            farthest = angle = strength = vertical = 0;
        }

        @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
        public void bite(EntityDamageByEntityEvent event) {
            if (scene == null || event.getFinalDamage() <= 0 || !(event.getEntity() instanceof Player player)
                    || !(event.getDamager() instanceof Wolf w) || !pack.contains(w)) return;
            int tick = Bukkit.getCurrentTick();
            Integer previous = last.put(w.getUniqueId(), tick);
            if (previous != null) {
                shortest = Math.min(shortest, tick-previous);
                intervals++;
            }
            landed++;
            farthest = Math.max(farthest, w.getLocation().distance(player.getLocation()));
        }

        @EventHandler(priority=EventPriority.LOWEST, ignoreCancelled=true)
        public void original(EntityKnockbackEvent event) {
            if (scene != null && event.getEntity() instanceof Player
                    && event instanceof EntityPushedByEntityAttackEvent by && pack.contains(by.getPushedBy())) {
                sample = event;
                before = event.getKnockback().clone();
            }
        }

        @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
        public void finalPush(EntityKnockbackEvent event) {
            if (sample != event) return;
            var after = event.getKnockback();
            double x = before.getX(), z = before.getZ(), a = after.getX(), b = after.getZ();
            double size = Math.hypot(x, z);
            if (size > 1e-7) angle = Math.max(angle, Math.toDegrees(Math.atan2(Math.abs(x*b-z*a), x*a+z*b)));
            strength = Math.max(strength, Math.abs(size - Math.hypot(a, b)));
            vertical = Math.max(vertical, Math.abs(before.getY()-after.getY()));
            pushes++;
            sample = null;
            before = null;
        }

        String fields() {
            return String.format(Locale.ROOT, "%d,%d,%d,%.8f,%d,%.8f,%.10g,%.10g",
                    landed, intervals, intervals == 0 ? -1 : shortest, farthest, pushes, angle, strength, vertical);
        }
    }

    private int bitten;
    private final int[] beyond = new int[2];
    private int far(int kind) { return beyond[kind]; }

    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void body(EntityDamageByEntityEvent e) throws Exception {
        if (!(e.getDamager() instanceof Wolf w) || !(e.getEntity() instanceof LivingEntity target)) return;
        var mob = (net.minecraft.world.entity.Mob) w.getClass().getMethod("getHandle").invoke(w);
        var other = (net.minecraft.world.entity.LivingEntity) target.getClass().getMethod("getHandle").invoke(target);
        bitten++;
        double reach = Math.clamp(1.30 + (w.getWidth() + target.getWidth()) / 2, 1.6, 2.75);
        if (w.getLocation().distance(target.getLocation()) > reach + 1e-6) beyond[0]++;
        if (!mob.isWithinMeleeAttackRange(other)) beyond[1]++;
    }

    void fail(Throwable e) {
        e.printStackTrace(System.out);
        log("failed");
        Bukkit.shutdown();
    }
    void log(String msg) { getLogger().info("DUELCHECK " + msg); }
    void fill(int ax, int bx, int ay, int by, int az, int bz, Material material) {
        var data = material.createBlockData();
        if (data instanceof org.bukkit.block.data.type.Leaves leaves) leaves.setPersistent(true);
        for (int x = ax; x <= bx; x++) for (int y = ay; y <= by; y++)
            for (int z = az; z <= bz; z++) world.getBlockAt(x, y, z).setBlockData(data, false);
    }
    /** Whether the opponent keeps its wounds. */
    boolean mortal() { return false; }
    boolean refillOwner() { return true; }
    boolean guarding() { return Boolean.getBoolean("guard") || crystal(); }
    boolean crystal() { return scene.startsWith("crystal"); }
    boolean archer() { return scene.startsWith("archer"); }
    boolean bank() { return scene.startsWith("bank"); }
    boolean leaves() { return scene.startsWith("cut") || scene.equals("abort"); }
    void resetScene() {
        scene = plans.removeFirst();
        if (strikes != null) strikes.reset();
        t = -1;
        direct = sweep = ports = gapTicks = longest = bites = packed = missed = blind = 0;
        strikeAt = 16;
        first = -1;
        cut = null;
        digAt = -1;
        idleZone = primedZone = better = stale = worse = ignored = arrows = fireZone = fastZone = 0;
        fallen.clear();
        atLip.clear();
    }
    void prepare() {
        resetScene();
        int f = FLOOR;
        fill(-18, 18, f-6, f+5, -15, 15, Material.AIR);
        fill(-18, 18, f-6, f-6, -15, 15, Material.STONE);
        if (bank()) {
            fill(-16, 16, f-3, f-1, -14, -1, Material.GRASS_BLOCK);
            fill(-16, 16, f-3, f-2, 0, 2, Material.GRAVEL);
            fill(-16, 16, f-3, f-3, 3, 13, Material.GRAVEL);
            fill(-16, 16, f-2, f-1, 3, 13, Material.WATER);
            fill(-16, 16, f-1, f-1, 0, 2, Material.WATER);
            if (scene.equals("bankwall")) fill(-1, 1, f, f+2, -1, -1, Material.GLASS);
        } else if (leaves()) {
            fill(-14, 0, f-1, f-1, 0, 0, Material.JUNGLE_LEAVES);
            fill(4, 12, f-1, f-1, 0, 0, Material.STONE);
        } else if (archer()) {
            fill(0,0,f-5,f-1,-13,13,Material.GLASS);
            for (int i=1;i<=4;i++) fill(i,i,f-5,f-1-i,0,2,Material.GRASS_BLOCK);
            fill(-1,-1,f-1,f-1,0,0,Material.JUNGLE_LEAVES);
            fill(-3,-2,f-1,f-1,0,0,Material.HONEY_BLOCK);
            fill(-7,-4,f-1,f-1,0,0,Material.COMPOSTER);
        } else if (scene.equals("corner")) {
            fill(-16, 0, f-1, f-1, 0, 0, Material.GLASS);
            fill(0, 0, f-1, f-1, 1, 14, Material.GLASS);
        } else if (crystal()) {
            fill(-16, 16, f-1, f-1, -14, 14, Material.OBSIDIAN);
        } else if (scene.startsWith("cart")) {
            fill(-16, 16, f-1, f-1, -14, 14, Material.STONE);
            fill(2,2,f,f,3,10,Material.RAIL);
            cart = world.spawn(new Location(world,2.5,f+.0625,4.5), ExplosiveMinecart.class);
        } else if (scene.equals("blind")) {
            fill(-16, 16, f-1, f-1, -14, 14, Material.STONE);
            fill(-16, 16, f, f+4, 2, 2, Material.STONE);
        } else throw new IllegalArgumentException(scene);

        owner.place(leaves() ? -1.5 : -8.5, f, bank() ? -4.5 : .5, true);
        enemy.bukkit.getInventory().setItemInMainHand(ItemStack.of(leaves() ? Material.IRON_AXE : crystal() ? Material.END_CRYSTAL : Material.DIAMOND_SWORD));
        if (archer()) loadCrossbow(!scene.contains("snap"));
        int wolves = scene.equals("corner") || scene.endsWith("4") ? 4 : scene.equals("blind") ? 3 : 1;
        for (int i = 0; i < wolves; i++) {
            double x = bank() ? .5 + new double[]{0,-1.15,1.15,2.30}[i] : archer() ? .5 : .5 - i*1.2;
            double y = bank() ? f-.62 : f;
            double z = bank() ? .32 : archer() ? 3.1+i*1.1 : .5;
            pack.add(world.spawn(new Location(world,x,y,z),Wolf.class,w -> {
                w.setAdult();
                w.setTamed(true);
                w.setOwner(guarding() ? Bukkit.getOfflinePlayer(guardOwner) : owner.bukkit);
                w.setSitting(guarding() && !bank());
                int health = scene.equals("crystallow") ? 8 : 400;
                w.getAttribute(Attribute.MAX_HEALTH).setBaseValue(health);
                w.setHealth(health);
            }));
            if (guarding()) Bukkit.getMobGoals().removeGoal(pack.getLast(),VanillaGoal.SIT_WHEN_ORDERED_TO);
        }
    }
    static Object field(Object object, String name) throws Exception {
        var type = object instanceof Class<?> c ? c : object.getClass();
        Field f = type.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(object instanceof Class<?> ? null : object);
    }
    Object pet(Wolf wolf) throws Exception { return ((Map<?,?>) field(fang,"pets")).get(wolf.getUniqueId()); }
    Class<?> type(String name) throws Exception {
        return Class.forName("dev.trailfang." + name, true, fang.getClass().getClassLoader());
    }
    void engage() throws Exception {
        for (Wolf w : pack) {
            Object c = Objects.requireNonNull(pet(w));
            if (guarding()) {
                var post = c.getClass().getDeclaredMethod("setSitHome", Location.class);
                post.setAccessible(true);
                post.invoke(c,w.getLocation());
            }
            var hostile = c.getClass().getDeclaredMethod("makeHostile", UUID.class);
            hostile.setAccessible(true);
            hostile.invoke(c,enemy.bukkit.getUniqueId());
        }
        if (!guarding()) owner.bukkit.damage(3,enemy.bukkit);
    }
    void tick() {
        try {
            owner.tick();
            enemy.tick();
            if (!mortal()) enemy.bukkit.setHealth(20);
            if (refillOwner()) owner.bukkit.setHealth(20);
            if (scene == null) {
                // Role expires after 100 idle ticks, checked every 40. Leave three
                // extra sweeps between bouts when testing a fresh pack's first decisions.
                if (t++ < (Boolean.getBoolean("freshPack") ? 145 : 25)) return;
                if (plans.isEmpty()) {
                    log("body bites " + bitten + " far " + far(0) + " longer than vanilla " + far(1));
                    log("done");
                    Bukkit.shutdown();
                } else {
                    if (Boolean.getBoolean("freshPack")) {
                        // The sweep normally runs in Pack.tick. There are no wolves during the pause.
                        var expire = type("Pack$Role").getDeclaredMethod("expire", long.class);
                        expire.setAccessible(true);
                        expire.invoke(null, (long) field(fang, "time"));
                        if (((Map<?, ?>) field(type("Pack"), "roles")).containsKey(enemy.bukkit))
                            throw new AssertionError("A previous fight still has a shared Role");
                    }
                    prepare();
                }
                return;
            }
            t++;
            play();
        } catch (Throwable e) { fail(e); }
    }
    void play() throws Exception {
        owner.place(leaves() ? -1.5 : -8.5,FLOOR,bank() ? -4.5 : .5,true);
        boolean open = t >= OPEN;
        double x = .5, y = FLOOR, z = .5;
        if (bank()) {
            if (!open || scene.equals("bankturn")) {
                y -= 2;
                z = 3.3 + (open ? Math.min(1.35,(t-OPEN)*.065) : 0.);
            } else {
                z = -1.25 - Math.min(8, (t-OPEN)*.13);
            }
        } else if (archer()) { x=-2.5; y-=.0625; }
        else if (leaves()) x = guarding() ? 4.65 : Math.max(4.65, 6.15 - Math.max(0,t-12)*.25);
        else if (scene.equals("corner"))
            z = open ? 3.05 + Math.min(9, (t-OPEN)*.15) : Math.max(3.05, 9.5 - Math.max(0,t-20)*.14);
        else if (scene.startsWith("cart") || crystal()) z = 5.5;
        else z = 4.5 + Math.clamp((t-30)*.12,0.,6.);
        enemy.place(x,y,z,true);
        var pos = enemy.bukkit.getLocation();
        var nearest = pack.stream().min(Comparator.comparingDouble(w -> w.getLocation().distanceSquared(pos))).orElseThrow();
        if (open && archer()) enemy.look(pos.clone().add(-8,1.62,0));
        else if (open) enemy.look(pos.clone().add(0,1.62,bank() && !scene.equals("bankturn") ? -8 : 8));
        else if (leaves() && (guarding() || t>=17)) enemy.look(new Location(world,.94,FLOOR-.01,.5));
        else enemy.look(nearest.getLocation().add(0,.42,0));
        if (t == (guarding() ? 1 : 5)) engage();
        if (leaves()) dig();
        if (scene.equals("blind")) observe();
        if (scene.equals("cart")) checkCart();
        if (scene.equals("carttrigger")) trigger();
        if (crystal()) checkCrystal();
        if (t >= 10 && !open && !archer() && !crystal() && !scene.equals("carttrigger")) measure();
        int first = scene.contains("slow") ? 30 : scene.contains("mid") ? 22 : 14;
        if (archer() && !scene.contains("snap") && t>first && t<OPEN && (t-first+6)%32==0) loadCrossbow(true);
        if (archer() && t>=first && t<OPEN && (t-first)%32==0 && enemy.bukkit.hasLineOfSight(nearest)) {
            loadCrossbow(false);
            var eye=enemy.bukkit.getEyeLocation();
            var bolt=world.spawn(eye.clone().subtract(0,.1,0),Arrow.class, arrow -> {
                arrow.setShooter(enemy.bukkit);
                arrow.setVelocity(eye.getDirection().multiply(3.15));
            });
            bolts.add(bolt);
        }
        for (Wolf w : pack) {
            if (w.getY() < FLOOR-3.0) fallen.add(w.getUniqueId());
            if (Boolean.getBoolean("trace") && t%2==0) trace(w);
        }
        if (t >= (leaves() || scene.equals("carttrigger") ? 65 : scene.equals("blind") ? 100 : 310)) finish();
    }
    void loadCrossbow(boolean charged) {
        var bow=ItemStack.of(Material.CROSSBOW);
        if (charged) bow.editMeta(CrossbowMeta.class, meta -> meta.addChargedProjectile(ItemStack.of(Material.ARROW)));
        enemy.bukkit.getInventory().setItemInMainHand(bow);
    }
    void dig() {
        var miner = enemy.bukkit;
        var tool = miner.getInventory().getItemInMainHand();
        // Guards rise on staggered ticks. Begin on the first fighting tick.
        if (digAt<0 && (guarding() ? t>=2 && (pack.getFirst().getTarget()==miner || t>=10) : t==18)) {
            digAt=t;
            Wolf lead = pack.getFirst();
            cut = lead.getLocation().subtract(0,.1,0).getBlock();
            if (!lead.isOnGround() || lead.getTarget()!=miner || cut.getType()!=Material.JUNGLE_LEAVES ||
                    cut.getBoundingBox().rayTrace(miner.getEyeLocation().toVector(),
                        miner.getEyeLocation().getDirection(),4.5)==null) {
                missed++;
                cut=null;
            } else new BlockDamageEvent(miner,cut,BlockFace.UP,tool,false).callEvent();
        }
        if (digAt>=0 && t==digAt+4 && cut!=null) {
            if (scene.equals("abort")) new BlockDamageAbortEvent(miner,cut,tool).callEvent();
            else if (new BlockBreakEvent(cut,miner).callEvent()) cut.setType(Material.AIR,false);
        }
    }
    // The closer crystal threatens the wolf first. After removal only
    // the crystal next to the player remains. Read the active decision
    // for this tick, never a previous estimate or a training-only policy.
    void checkCrystal() throws Exception {
        if (t==10) near=world.spawn(new Location(world,2.5,FLOOR,.5),EnderCrystal.class);
        if (t==12) far=world.spawn(new Location(world,.5,FLOOR,7.5),EnderCrystal.class);
        if (t==14) {near.remove(); near=null;}
        if (t==42) {far.remove(); far=null;}
        if (t<11 || t>=42) return;
        Wolf w=pack.getFirst();
        Object c=pet(w);
        Object state=((Map<?,?>)field(type("Pack"),"data")).get(c);
        Object blast=field(state,"blast");
        if (!field(blast,"assessed").equals(field(fang,"time"))) return;
        boolean safe=(boolean)field(blast,"advance");
        boolean fleeing=field(c,"escape")!=null;
        if (safe) {better++; if(fleeing) stale++;}
        else {worse++; if(!fleeing) ignored++;}
        if (Boolean.getBoolean("trace"))log("blast "+t+" "+safe+" "+fleeing+" "+
                field(blast,"guardCost")+" "+field(blast,"attackerCost"));
    }
    void checkCart() throws Exception {
        if (t==110) cart.setFuseTicks(25);
        if (t<=10 || t>120 || t==110) return;
        if (inDanger()) {
            if (t<110) idleZone++;
            else primedZone++;
        }
        if (t==120) { cart.remove(); cart=null; }
    }
    // Shoot past a sensor point and remove the arrow before collision.
    // Only the arrow on fire should warn the sentry about the idle cart.
    void trigger() throws Exception {
        if (t==10 || t==20) {
            bolts.add(world.spawn(cart.getLocation().add(6,.35,0),Arrow.class, a -> {
                a.setGravity(false);
                a.setVelocity(new org.bukkit.util.Vector(-1.6,0,0));
                if (t==20) a.setFireTicks(40);
            }));
        }
        if (t==11 && inDanger()) idleZone++;
        if (t==21 && inDanger()) fireZone++;
        if (t==12 || t==22) bolts.removeLast().remove();
        if (t==30) cart.setVelocity(new org.bukkit.util.Vector(0,0,.3));
        if (t==31 && inDanger()) fastZone++;
        if (t==32) { cart.remove(); cart=null; }
    }
    boolean inDanger() throws Exception {
        Object hazards=field(fang,"hazards");
        var scan=hazards.getClass().getDeclaredMethod("scan",Location.class);
        scan.setAccessible(true);
        for (Object z:(List<?>)scan.invoke(hazards,cart.getLocation())) {
            if (field(z,"kind").toString().equals("TNT")) return true;
        }
        return false;
    }
    void observe() throws Exception {
        if (t<31 || pack.stream().anyMatch(w -> w.hasLineOfSight(enemy.bukkit))) return;
        Object owners = ((Map<?,?>)field(type("Pack"),"roles")).get(enemy.bukkit);
        if (owners==null) return;
        Object role = ((Map<?,?>)owners).get(owner.bukkit.getUniqueId());
        if (role!=null && (boolean)field(field(role,"foresight"),"retreating")) blind++;
    }
    void measure() throws Exception {
        var eye=enemy.bukkit.getEyeLocation();
        var pos=enemy.bukkit.getLocation();
        int close=0;
        for (Wolf w : pack) {
            var here = w.getLocation();
            if (Math.abs(here.getZ()-.3)<.012 && w.isInWater()) {
                longest=Math.max(longest,atLip.merge(w,1,Integer::sum));
            } else atLip.remove(w);
            var box = w.getBoundingBox();
            double dx = Math.max(0,Math.abs(eye.getX()-here.getX())-w.getWidth()/2);
            double dz = Math.max(0,Math.abs(eye.getZ()-here.getZ())-w.getWidth()/2);
            double dy = Math.max(0,Math.max(box.getMinY()-eye.getY(), eye.getY()-box.getMaxY()));
            if (dx*dx+dy*dy+dz*dz<=9 && w.hasLineOfSight(enemy.bukkit)) {
                close++;
                double bite=1.05+(w.getWidth()+enemy.bukkit.getWidth())*.5;
                if (here.distanceSquared(pos)>bite*bite || (long)field(pet(w),"nextAttack")>(long)field(fang,"time")) gapTicks++;
            }
        }
        if (close>=3) packed++;
        if (leaves() || scene.equals("blind") || scene.equals("crystal") || t<strikeAt) return;
        var ray = world.rayTrace(eye,eye.getDirection(),3,FluidCollisionMode.NEVER,true,0,pack::contains);
        if (ray!=null && ray.getHitEntity() instanceof Wolf w) {
            new PlayerArmSwingEvent(enemy.bukkit,EquipmentSlot.HAND).callEvent();
            enemy.bukkit.attack(w);
            strikeAt=t+13;
        }
    }
    void trace(Wolf w) throws Exception {
        var state=((Map<?,?>)field(type("Pack"),"data")).get(pet(w));
        Location goal=state==null ? null : (Location)field(state,"goal");
        log(String.format(Locale.ROOT,"trace %s %d %d %.2f %.2f %.2f %s%s%s %s",scene,t,pack.indexOf(w),
            w.getX(),w.getY(),w.getZ(),w.isSitting()?"S":w.getTarget()==null?"-":"T",w.isInWater()?"W":"-",w.isOnGround()?"G":"-",
            goal==null?"-":String.format(Locale.ROOT,"%.2f %.2f %.2f",goal.getX(),goal.getY(),goal.getZ())));
    }
    @EventHandler(ignoreCancelled=true) public void spawn(CreatureSpawnEvent e) {
        if (e.getSpawnReason()!=CreatureSpawnEvent.SpawnReason.CUSTOM) e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void port(EntityTeleportEvent e) {
        if (scene==null || !pack.contains(e.getEntity())) return;
        ports++;
        Location a=e.getFrom(), b=e.getTo();
        if (b==null) return;
        double before=-1, after=-1;
        if (enemy!=null && enemy.bukkit.getWorld()==a.getWorld() && b.getWorld()==a.getWorld()) {
            Location foe=enemy.bukkit.getLocation();
            before=foe.distance(a);
            after=foe.distance(b);
        }
        log(String.format(Locale.ROOT,"port %s,%d,%d,%.3f,%.3f,%.3f,%.3f,%.3f,%.3f,%.3f,%.3f",
            scene,t,pack.indexOf(e.getEntity()),a.getX(),a.getY(),a.getZ(),b.getX(),b.getY(),b.getZ(),before,after));
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true) public void damage(EntityDamageByEntityEvent e) {
        if (scene==null || e.getFinalDamage()<=0) return;
        if (bolts.contains(e.getDamager()) && pack.contains(e.getEntity())) arrows++;
        if (e.getDamager()==enemy.bukkit && pack.contains(e.getEntity()) && t<OPEN) {
            if (e.getCause()==EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK) sweep++;
            else if (e.getCause()==EntityDamageEvent.DamageCause.ENTITY_ATTACK) direct++;
        }
        if (e.getEntity()==enemy.bukkit && pack.contains(e.getDamager())) {
            if (t<OPEN) bites++;
            else if (first<0) first=t-OPEN;
        }
    }
    void finish() {
        log("result " + String.join(",",scene,""+direct,""+sweep,""+bites,""+gapTicks,""+longest,
                ""+packed,""+fallen.size(),""+ports,""+first,""+missed,""+blind,""+idleZone,""+primedZone,
              ""+better,""+stale,""+worse,""+ignored,""+arrows,""+fireZone,""+fastZone));
        cleanUp();
    }
    void cleanUp() {
        scene=null;
        for (Arrow bolt:bolts) bolt.remove();
        bolts.clear();
        for (Wolf w:pack) w.remove();
        pack.clear();
        t=0;
    }
}
