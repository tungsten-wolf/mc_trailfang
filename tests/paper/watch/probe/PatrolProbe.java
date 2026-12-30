package probe;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityTeleportEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/** Straight, pre-generated grass between the post and a survival player. */
public final class PatrolProbe extends JavaPlugin implements Listener {
    private static final int X = 264, Y = -60;
    private static final int RATE = Integer.getInteger("rate", 100);
    private static final int DURATION = Integer.getInteger("duration", 1250);
    private World world;
    private int tick = -120;
    private final List<Lane> lanes = new ArrayList<>();
    private Object plugin;

    private enum Test {
        LONG(499), EDGE(500), OUT(501), SOLO(145), ARMOR(135), BED(135), SWAP(160), NEUTRAL(140),
        FORGIVE(160), INVISIBLE(120), MIXED(145), RETURN(145), FOLLOW(135), CHASE(18), LURE(165),
        WOUND(175), NEWBED(175), FLIER(160),
        FRESH(590), PAIR(590), TIRED(590), CAMP(590), POSTGONE(590), NEWCAMP(590), OUTSIDE(720),
        RECOVER(590), SWAY(610), EXTEND(610), TOWARD(720), MOMENT(590), REAPPEAR(165),
        RAID3(165), RAID6(165), RAID12(165), MEMORY(165), ANCHOR(165), DISGUISE(165),
        PEACE(165), HIDDEN(165), STRONG(165), RECENT(165), RAIDEDGE(480), BLOOD(165), BLEED(165), REPEAT(165), REPEAT12(165), LONG12(480);
        final int range;
        Test(int range) { this.range = range; }
        boolean repeat() { return this == REPEAT || this == REPEAT12; }
        boolean expedition() { return ordinal() >= RAID3.ordinal(); }
        int group() { return this == RAID3 ? 3 : this == RAID12 || this == MEMORY || this == ANCHOR || this == REPEAT12 || this == LONG12 ? 12 : 6; }
    }

    static Object field(Object o, String s) throws Exception {
        var f = o.getClass().getDeclaredField(s);
        f.setAccessible(true);
        return f.get(o);
    }

    static Object pet(Object plugin, Wolf w) throws Exception {
        return ((Map<?,?>)field(plugin,"pets")).get(w.getUniqueId());
    }

    static void hostile(Object c, UUID id) throws Exception {
        var f = c.getClass().getDeclaredMethod("makeHostile", UUID.class);
        f.setAccessible(true);
        f.invoke(c, id);
    }

    static void armor(Fake f) {
        var inv = f.bukkit.getInventory();
        inv.setHelmet(new ItemStack(Material.NETHERITE_HELMET));
        inv.setChestplate(new ItemStack(Material.NETHERITE_CHESTPLATE));
        inv.setLeggings(new ItemStack(Material.NETHERITE_LEGGINGS));
        inv.setBoots(new ItemStack(Material.NETHERITE_BOOTS));
        inv.setItemInMainHand(new ItemStack(Material.NETHERITE_AXE));
        inv.setItemInOffHand(new ItemStack(Material.SHIELD));
    }

    private final class Lane {
        final Test kind;
        final int z;
        final List<Wolf> wolves = new ArrayList<>();
        final List<Location> seats = new ArrayList<>();
        final double[] far = new double[12];
        int bites, ports, lost, empty, when = -1, first = -1, back = -1;
        int launch, low, high, second = -1;
        boolean noRadius;
        boolean unloaded;
        Fake actor;
        Lane(Test test, int row) {
            kind = test;
            z = 648 + 64 * row;
        }

        void prepare(int t) {
            int cx = (X >> 4) + t;
            if (cx <= lastChunk())
                world.getChunkAt(cx, z >> 4).addPluginChunkTicket(PatrolProbe.this);
        }

        int lastChunk() {
            return (X + (kind == Test.EXTEND || kind == Test.SWAY ? 720 : kind.range) + 8) >> 4;
        }

        void build() throws Exception {
            actor = new Fake(new UUID(92,z), "Patrol" + z, world, X + kind.range + .5, Y, z + .5);
            if (kind == Test.ARMOR) armor(actor);
            if (kind == Test.BLOOD || kind == Test.BLEED || kind.repeat())
                actor.bukkit.getInventory().setItemInMainHand(new ItemStack(Material.DIAMOND_SWORD));
            if (kind == Test.BED || kind == Test.CAMP) actor.bukkit.setRespawnLocation(actor.bukkit.getLocation(), true);
            if (kind == Test.INVISIBLE) actor.bukkit.setInvisible(true);
            UUID owner = new UUID(93,z);
            boolean solo = kind == Test.SOLO || kind == Test.EDGE || kind == Test.BED || kind == Test.NEWBED;
            for (int i=0; i < (kind.expedition() ? kind.group() : solo ? 1 : kind == Test.PAIR ? 2 : 3); i++) {
                int line = i%3;
                Location seat = new Location(world, X+.5-1.5*(i/3), Y, z+.5+(line==2?-2:2*line), -90, 0);
                seats.add(seat);
                wolves.add(world.spawn(seat, Wolf.class, w -> {
                    w.setAdult();
                    w.setTamed(true);
                    w.setOwner(Bukkit.getOfflinePlayer(owner));
                    w.setHealth(w.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH).getValue());
                    w.setSitting(kind != Test.FOLLOW);
                }));
            }
        }

        void release() {
            // Only the post remains force-loaded by the fixture. Nothing
            // holds the lane in between once the player's view ends.
            for (int cx=(X >> 4)+1; cx <= lastChunk(); cx++)
                world.removePluginChunkTicket(cx,z>>4,PatrolProbe.this);
        }

        // Sample the actual combat limit without using it to choose any moves.
        // Versions predating patrols or the variable limit have no such reading.
        void radius(Wolf wolf) throws Exception {
            if (noRadius) return;
            Object c = pet(plugin, wolf);
            if (c == null) return;
            try {
                Object leg = field(c,"patrol");
                if (leg == null || (boolean)field(leg,"home")) return;
                int r = (int)field(leg,"range");
                if (launch == 0) launch = low = r;
                low = Math.min(low,r);
                high = Math.max(high,r);
            } catch (NoSuchFieldException legacy) {
                noRadius = true;
            }
        }

        void raid() {
            Wolf victim = wolves.getFirst();
            actor.place(victim.getX()+2.25,Y,victim.getZ(),true);
            actor.look(victim.getLocation());
            double old = victim.getHealth();
            if (victim.getLocation().distanceSquared(actor.bukkit.getLocation()) > 9)
                throw new AssertionError("Out of reach " + kind);
            actor.bukkit.attack(victim);
            if (victim.getHealth() >= old) throw new AssertionError("No raid " + kind);
            actor.place(X+kind.range+.5,Y,z+.5,true);
        }

        void play(int t) throws Exception {
            if (actor == null) return;
            if (t == -16 && kind.repeat()) raid();
            // The patrol fixture isolates dispatch from grudge distribution. Each sentry
            // except in RECENT, BLOOD, BLEED and REPEAT* is explicitly hostile. Only the actual blow is recent.
            if (t == 0 && kind.expedition()) {
                if (kind != Test.RECENT && kind != Test.BLOOD && kind != Test.BLEED && !kind.repeat())
                    for (Wolf w : wolves) hostile(pet(plugin, w), actor.bukkit.getUniqueId());
                if (kind == Test.BLEED) wolves.getLast().setHealth(16);
                if (kind != Test.MEMORY) raid();
                var inv=actor.bukkit.getInventory();
                if (kind == Test.STRONG) armor(actor);
                else if (kind != Test.RAID3 && kind != Test.RECENT) {
                    inv.setHelmet(new ItemStack(Material.IRON_HELMET));
                    inv.setChestplate(new ItemStack(Material.IRON_CHESTPLATE));
                    inv.setLeggings(new ItemStack(Material.IRON_LEGGINGS));
                    inv.setBoots(new ItemStack(Material.IRON_BOOTS));
                    inv.setItemInMainHand(new ItemStack(Material.DIAMOND_SWORD));
                }
                if (kind == Test.ANCHOR) actor.bukkit.setRespawnLocation(actor.bukkit.getLocation(),true);
                if (kind == Test.HIDDEN) actor.bukkit.setInvisible(true);
            }
            if (t == 0 && kind != Test.NEUTRAL && !kind.expedition()) {
                if (kind == Test.TIRED) for (Wolf w : wolves) w.setHealth(30);
                if (kind == Test.RECOVER) wolves.getLast().setHealth(16);
                for (Wolf w : wolves) {
                    if (kind==Test.MIXED && w != wolves.getFirst()) break;
                    hostile(pet(plugin,w),actor.bukkit.getUniqueId());
                }
            }
            if (t == 120 && (kind == Test.SWAP || kind == Test.DISGUISE)) armor(actor);
            if (t == 120 && kind == Test.NEWCAMP) actor.bukkit.setRespawnLocation(actor.bukkit.getLocation(),true);
            if (t == 160 && kind == Test.RECOVER) wolves.getLast().setHealth(40);
            if ((kind == Test.POSTGONE || kind == Test.MOMENT) && t == 120) {
                for (Wolf w : wolves)
                    if (w.getLocation().distanceSquared(seats.getFirst()) <= 64) w.setHealth(16);
            }
            if (kind == Test.MOMENT && t == 132) for (Wolf w : wolves) w.setHealth(40);
            if (t == 120 && kind == Test.WOUND) {
                for (Wolf w : wolves)
                    if (w.getLocation().distanceSquared(seats.getFirst()) > 100) w.setHealth(15);
            }
            if (t == 120 && kind == Test.NEWBED)
                actor.bukkit.setRespawnLocation(seats.getFirst(), true);
            if (t == 120 && kind == Test.FLIER) {
                actor.bukkit.setAllowFlight(true);
                actor.bukkit.setFlying(true);
            }
            if (t == 120 && (kind == Test.FORGIVE || kind == Test.PEACE)) {
                for (Wolf w : wolves) {
                    var grudges = field(pet(plugin,w),"grudge");
                    ((java.util.Set<?>)field(grudges,"foes")).remove(actor.bukkit.getUniqueId());
                }
            }
            if (kind == Test.CHASE && t > 0 && t <= 580)
                actor.place(X+.5 + kind.range + .255*t, Y, z+.5, true);
            if ((kind == Test.LURE || kind == Test.REAPPEAR) && t == 90) actor.place(X+502.5,Y,z+.5,true);
            if (kind == Test.REAPPEAR && t == 1470) actor.place(X+160.5,Y,z+.5,true);
            if (kind == Test.SWAY && t > 0 && t <= 512)
                actor.place(X+.5 + kind.range + .25 * (128-Math.abs(128-t%256)),Y,z+.5,true);
            if (kind == Test.EXTEND && t > 0 && t <= 275)
                actor.place(X+.5 + kind.range + .4*t,Y,z+.5,true);
            if (kind == Test.TOWARD && t > 0 && t <= 325)
                actor.place(X+.5 + kind.range - .4*t,Y,z+.5,true);
            if (kind == Test.RETURN && t == 340) actor.bukkit.setGameMode(org.bukkit.GameMode.SPECTATOR);
            if (!actor.bukkit.isDead()) actor.tick();
            if (t < 0) return;
            if (bites == 0 && kind != Test.CHASE && kind != Test.LURE && kind != Test.REAPPEAR
                    && kind != Test.SWAY && kind != Test.EXTEND && kind != Test.TOWARD &&
                    (actor.bukkit.isDead() || Math.abs(actor.bukkit.getX() - X - .5 - kind.range) > .001))
                throw new AssertionError("Target moved before contact " + kind + " at " + t);
            if (kind.range>=135 && !world.isChunkLoaded((X+72)>>4,z>>4)) unloaded=true;
            boolean all = true, present = false;
            for (int i=0;i<wolves.size();i++) {
                Wolf w = wolves.get(i);
                if (!w.isValid()) { all=false; continue; }
                radius(w);
                double gap = w.getLocation().distance(seats.get(i));
                far[i] = Math.max(far[i], gap);
                if (gap > 4 && first<0) first=t;
                if (gap > 4 && back>0 && second<0) second=t;
                if (gap<=8) present=true;
                if (!w.isSitting() || gap>1.2) all=false;
            }
            if (!present) empty++;
            if (all && first>=0 && back<0) back=t;
            if (t % 100 == 0) {
                Wolf w = wolves.getFirst();
                getLogger().info(String.format(Locale.ROOT, "TRIP %s %d %.2f %.2f %.2f %s %s %s %s %d",kind,t,
                    w.getX()-X-.5,w.getY(),w.getZ()-z-.5,w.isValid(),w.isTicking(),w.isSitting(),w.isValid() && w.getPathfinder().hasPath(),bites));
                for (int i=0; i<wolves.size(); ++i) {
                    Wolf m = wolves.get(i);
                    getLogger().info(String.format(Locale.ROOT, "ROUTE %s %d %d %.2f %.2f %.2f %s %s %.2f",
                        kind,t,i,m.getX()-X-.5,m.getY(),m.getZ()-z-.5,m.isValid(),m.isSitting(),actor.bukkit.getX()-X-.5));
                }
            }
        }

        void report() {
            int sent=0, home=0;
            for (int i=0;i<wolves.size();i++) {
                if (far[i]>10) sent++;
                Wolf w=wolves.get(i);
                if (!w.isValid()) lost++;
                else if (w.isSitting() && w.getLocation().distanceSquared(seats.get(i))<=1.44) home++;
            }
            getLogger().info(String.format(Locale.ROOT,
                "PROBE ok %s: range=%d wolves=%d sent=%d max=%.2f first=%d bites=%d contact=%d home=%d back=%d empty=%d ports=%d lost=%d unloaded=%d launch=%d low=%d high=%d second=%d",
                kind, kind.range, wolves.size(), sent, java.util.Arrays.stream(far).max().orElse(0), first, bites, when, home, back, empty, ports, lost, unloaded?1:0, launch, low, high, second));
        }
    }

    @EventHandler
    public void spawn(org.bukkit.event.entity.CreatureSpawnEvent event) {
        if (!(event.getEntity() instanceof Wolf)) event.setCancelled(true);
    }

    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void bite(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Wolf w) || event.getFinalDamage()<=0) return;
        for (Lane l : lanes) if (l.wolves.contains(w) && l.actor.bukkit == event.getEntity()) {
            l.bites++;
            if (l.when < 0) l.when = tick;
        }
    }

    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void port(EntityTeleportEvent event) {
        if (event.getEntity() instanceof Wolf w)
            for (Lane l : lanes) if (l.wolves.contains(w)) l.ports++;
    }

    @Override public void onEnable() {
        plugin = Bukkit.getPluginManager().getPlugin("TrailFang");
        Bukkit.getPluginManager().registerEvents(this,this);
        Bukkit.getServerTickManager().setTickRate(RATE);
        Bukkit.getScheduler().runTaskTimer(this,this::step,60,1);
    }

    private void step() {
        try {
            if (++tick == -119) {
                world = Bukkit.getWorlds().getFirst();
                world.setTime(1000);
                for (String test : System.getProperty("kinds","LONG,EDGE,OUT").split(","))
                    lanes.add(new Lane(Test.valueOf(test), lanes.size()));
            }
            for (Lane l : lanes) {
                if (tick < -63) l.prepare(tick+119);
                if (tick == -60) l.build();
                if (tick == -30) l.release();
                l.play(tick);
            }
            if (tick == DURATION) {
                for (Lane l : lanes) l.report();
                getLogger().info("PROBE done");
                Bukkit.shutdown();
            }
        } catch (Throwable error) {
            getLogger().log(java.util.logging.Level.SEVERE,"PROBE FAIL",error);
            Bukkit.shutdown();
        }
    }
}
