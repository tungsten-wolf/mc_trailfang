package probe;

import java.util.Locale;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityTeleportEvent;
import org.bukkit.event.world.EntitiesUnloadEvent;
import org.bukkit.plugin.java.JavaPlugin;

/** Separate source and post chunks, with no player holding either one. */
public final class PostProbe extends JavaPlugin implements Listener {
    private static final int X = 552, Y = -60;
    private int tick;
    private World world;
    private Object plugin;
    private enum Test { FAR, EXACT, NEAR, SEATED, FOLLOWER, BURNING, BLOCKED, CANCEL, POSTOUT, CLEARED }
    private static class Case {
        UUID id;
        Location post, start;
        int unloaded, moved, attempts, loaded;
        double miss = -1;
        double actual;
        boolean unsafe;
    }
    private final Case[] rows = new Case[Test.values().length];

    @Override public void onEnable() {
        plugin = Bukkit.getPluginManager().getPlugin("TrailFang");
        Bukkit.getPluginManager().registerEvents(this,this);
        Bukkit.getServerTickManager().setTickRate(Integer.getInteger("rate", 100));
        Bukkit.getScheduler().runTaskTimer(this,this::step,60,1);
    }

    private void place(Test k) throws Exception {
        double z = 808.5 + k.ordinal()*64;
        Case r = rows[k.ordinal()] = new Case();
        r.start = new Location(world,X+.5,Y,z);
        int gap = k == Test.NEAR ? 95 : k == Test.EXACT ? 96 : 160;
        r.post = r.start.clone().add(gap,0,0);
        for (Location at : new Location[]{r.start,r.post}) at.getChunk().addPluginChunkTicket(this);
        if (k == Test.BURNING || k == Test.BLOCKED || k == Test.CLEARED) {
            int radius = k == Test.BURNING ? 0 : 4;
            for (int i=-radius; i<=radius; i++) for (int j=-radius; j<=radius; j++) {
                r.post.clone().add(i,-1,j).getBlock().setType(Material.NETHERRACK,false);
                r.post.clone().add(i,0,j).getBlock().setType(Material.FIRE,false);
            }
        }
        Wolf wolf = world.spawn(r.start,Wolf.class,w -> {
            w.setTamed(true);
            w.setOwner(Bukkit.getOfflinePlayer(new UUID(85, k.ordinal()+1)));
            w.setAdult();
            // Hold the measured distance without disabling AI, awareness or
            // the normal unload/load lifecycle. Only this fixture has speed 0.
            w.getAttribute(org.bukkit.attribute.Attribute.MOVEMENT_SPEED).setBaseValue(0);
            w.setSitting(k==Test.SEATED);
        });
        r.id=wolf.getUniqueId();
    }

    private void post(Test k) throws Exception {
        Case r=rows[k.ordinal()];
        Wolf w=(Wolf)Bukkit.getEntity(r.id);
        Object c=PatrolProbe.pet(plugin,w);
        if (k!=Test.FOLLOWER && k!=Test.SEATED) {
            var f=c.getClass().getDeclaredMethod("setSitHome",Location.class);
            f.setAccessible(true);
            f.invoke(c,r.post);
            var clock=c.getClass().getDeclaredField("sitAlertUntil");
            clock.setAccessible(true);
            clock.setLong(c,Long.MAX_VALUE);
        }
        Object roster=PatrolProbe.field(plugin,"roster");
        var note=roster.getClass().getDeclaredMethod("note",Wolf.class);
        note.setAccessible(true);
        note.invoke(roster,w);
    }

    private void drop(Location at) {
        int x=at.getBlockX()>>4, z=at.getBlockZ()>>4;
        world.removePluginChunkTicket(x,z,this);
        world.unloadChunkRequest(x,z);
    }

    @EventHandler public void spawn(CreatureSpawnEvent e) {
        if (!(e.getEntity() instanceof Wolf)) e.setCancelled(true);
    }

    @EventHandler public void unload(EntitiesUnloadEvent e) {
        for (var entity:e.getEntities()) if (entity instanceof Wolf w)
            for (var r:rows) if (r!=null && w.getUniqueId().equals(r.id) && r.unloaded==0) {
                r.unloaded=tick;
                r.actual=w.getLocation().distance(r.post);
                getLogger().info("DEPART "+w.getLocation()+" distance="+r.actual+" seat="+w.isSitting());
            }
    }

    @EventHandler(priority=EventPriority.HIGH)
    public void stop(EntityTeleportEvent e) {
        if (!(e.getEntity() instanceof Wolf w)) return;
        for (Test k:Test.values()) {
            var r=rows[k.ordinal()];
            if (r==null || !w.getUniqueId().equals(r.id)) continue;
            r.attempts++;
            if (k==Test.CANCEL) e.setCancelled(true);
        }
    }

    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void transferred(EntityTeleportEvent e) {
        if (!(e.getEntity() instanceof Wolf w)) return;
        for (var r:rows) if (r!=null && w.getUniqueId().equals(r.id)) {
            Location at=e.getTo();
            if (r.unloaded==0) throw new IllegalStateException("premature relocation");
            r.moved=tick;
            r.miss=at.distance(r.post);
            r.unsafe=at.getBlock().getType()==Material.FIRE || at.getBlock().isLiquid() || !at.clone().subtract(0,1,0).getBlock().isSolid();
        }
    }

    private void report() {
        for (Test k:Test.values()) {
            var r=rows[k.ordinal()];
            if (r.unloaded==0 || r.unsafe || Math.abs(r.actual - r.start.distance(r.post)) > .001)
                throw new IllegalStateException("bad fixture or unsafe landing " + k);
            Wolf w=(Wolf)Bukkit.getEntity(r.id);
            getLogger().info(String.format(Locale.ROOT,
                "PROBE ok %s: distance=%.2f unloaded=%d loaded=%d attempts=%d moved=%d miss=%.3f active=%d sitting=%d",
                k,r.actual,r.unloaded,r.loaded,r.attempts,r.moved,r.miss,w!=null?1:0,w!=null && w.isSitting()?1:0));
        }
        getLogger().info("PROBE done");
        Bukkit.shutdown();
    }

    private void step() {
        try {
            if (++tick==1) world=Bukkit.getWorlds().getFirst();
            for (Test k:Test.values()) {
                if(tick==k.ordinal()+2) place(k);
                if(tick==30) post(k);
                var r=rows[k.ordinal()];
                if (tick==45 && k==Test.POSTOUT) drop(r.post);
                if (tick==100+k.ordinal()*20) drop(r.start);
                if (tick==400 && k==Test.CLEARED)
                    for (int i=-4;i<=4;i++) for (int j=-4;j<=4;j++)
                        r.post.clone().add(i,0,j).getBlock().setType(Material.AIR,false);
                if (tick==650 && k==Test.POSTOUT) r.post.getChunk().addPluginChunkTicket(this);
                if (r!=null && r.unloaded>0 && r.loaded==0 && Bukkit.getEntity(r.id) instanceof Wolf w && w.isValid())
                    r.loaded=tick;
            }
            if (tick==Integer.getInteger("duration",800)) report();
        } catch (Throwable error) {
            getLogger().log(java.util.logging.Level.SEVERE,"PROBE FAIL",error);
            Bukkit.shutdown();
        }
    }
}
