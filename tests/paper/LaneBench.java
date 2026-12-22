package lab;

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import java.io.PrintWriter;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

/** Only for a fresh, isolated, whitelisted local test world. Never put this in the duel server. */
public final class LaneBench extends JavaPlugin implements Listener {
    private World world;
    private ServerPlayer bot;
    private Player player;
    private JavaPlugin guard;
    private List<Wolf> pack = List.of();
    private final List<Scene> scenes = new ArrayList<>();
    private record Scene(double depth, int turn, boolean diamond, boolean flat) {}
    private PrintWriter scores;
    private int scene, tick, next, lastSwing, hits, bites, firstHit, firstBite, firstChase, contact, crossed, targeting;
    private double nearest, lateral;
    private boolean active;

    @Override public void onEnable() {
        if (!Files.isRegularFile(Path.of("isolated-lane.test")) || !Bukkit.getIp().equals("127.0.0.1")
            || !Bukkit.hasWhitelist() || Bukkit.getPort() == 25565 || !Bukkit.getOnlinePlayers().isEmpty())
            throw new IllegalStateException("Refusing to run outside the bench");
        getServer().getPluginManager().registerEvents(this,this);
        Bukkit.getScheduler().runTaskLater(this, () -> {
            try { start(); } catch (Throwable error) { fail(error); }
        }, 30);
    }

    private void start() throws Exception {
        world = Bukkit.getWorlds().getFirst();
        if (!world.getName().equals("practice")) throw new IllegalStateException("Unexpected world");
        for (int x=-2;x<=1;x++) for (int z=-2;z<=1;z++) world.setChunkForceLoaded(x,z,true);
        guard = (JavaPlugin)Bukkit.getPluginManager().getPlugin("GuardLab");
        ServerLevel level = ((CraftWorld)world).getHandle();
        GameProfile profile = new GameProfile(UUID.randomUUID(),"BridgeFoe");
        bot = new ServerPlayer(level.getServer(),level,profile,ClientInformation.createDefault());
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        connection.channel = new EmbeddedChannel();
        connection.address = new InetSocketAddress("127.0.0.1",0);
        bot.connection = new ServerGamePacketListenerImpl(level.getServer(),connection,bot,CommonListenerCookie.createInitial(profile,false));
        bot.setPos(-5.5,80,.5);
        player = bot.getBukkitEntity();
        level.getServer().getPlayerList().getPlayersByUUID().put(player.getUniqueId(),bot);
        level.addNewPlayer(bot);
        List<String> settings = Files.readAllLines(Path.of("isolated-lane.test"));
        Bukkit.getServerTickManager().setTickRate(Float.parseFloat(settings.get(0)));
        int repeat = Integer.parseInt(settings.get(1));
        for (int r=0;r<repeat;r++) {
            for (double d : new double[]{1.5,2.0,2.25,2.5,2.75,5.5,9.5}) scenes.add(new Scene(d,-1,false,false));
            for (double d : new double[]{1.5,2.5}) scenes.add(new Scene(d,100,false,false));
            scenes.add(new Scene(2.5,100,true,false));
            // -2 walks back towards the pack from tick 100, still facing and swinging.
            scenes.add(new Scene(2.5,-2,false,false));
            scenes.add(new Scene(2.5,-1,false,true));
        }
        scores = new PrintWriter("results.csv");
        scores.println("scene,depth,turn,diamond,flat,ticks,wolfHitsReceived,playerHitsReceived,firstHit,firstBite,firstAfterMove,exposedTicks,enteredTicks,targetTicks,closest,maxLateral");
        begin();
    }

    private void begin() throws Exception {
        Scene s = scenes.get(scene);
        player.getInventory().setItemInMainHand(new ItemStack(Material.IRON_SWORD));
        String[] args = s.diamond ? new String[]{"diamond","3","bite"} : new String[]{"3"};
        guard.getCommand("guard").execute(player,"guard",args);
        if (player.getInventory().getItemInMainHand().getType() != Material.IRON_SWORD) throw new AssertionError("inventory");
        var field = guard.getClass().getDeclaredField("pack");
        field.setAccessible(true);
        pack = ((Map<?,?>)field.get(guard)).keySet().stream().map(Wolf.class::cast).toList();
        if (pack.size()!=3) throw new AssertionError("pack size");
        player.getAttribute(Attribute.MAX_HEALTH).setBaseValue(256);
        player.setHealth(256);
        for (int x=-14;x<=20;x++) for (int z=-12;z<=12;z++) {
            boolean hole = !s.flat && x>=5 && z!=0;
            for (int y=76;y<=84;y++) {
                var b=world.getBlockAt(x,y,z);
                Material material = hole || y>79 ? Material.AIR : y==79 ? Material.GRASS_BLOCK : Material.STONE;
                if (b.getType()!=material) b.setType(material,false);
            }
        }
        double[] start = {2.5,1.2,-.1};
        for (int i=0;i<3;i++) pack.get(i).teleport(new Location(world,start[i],80,.5,-90,0));
        firstBite = firstHit = firstChase = lastSwing = -1;
        contact = hits = bites = crossed = targeting = tick = 0;
        nearest = 100;
        lateral = 0;
        active = true;
        aim(s);
    }

    private boolean flight(Scene s) { return s.turn>=0 && tick>=s.turn; }

    private Wolf aim(Scene s) {
        boolean running = flight(s);
        double x = 5+s.depth+(running ? Math.min(18-5-s.depth,(tick-s.turn)*.21) : 0);
        if (s.turn == -2 && tick>=100) x = Math.max(2.5, x - (tick-100)*.18);
        bot.setPos(x,80,.5);
        Wolf near = null;
        double best = Double.POSITIVE_INFINITY;
        var eyes = player.getEyeLocation();
        for (Wolf w : pack) {
            if (!w.isValid() || w.isDead() || w.getY()<76 || !player.hasLineOfSight(w)) continue;
            double d = gap(eyes,w.getBoundingBox());
            if (d < best) { near=w; best=d; }
        }
        if (near != null) {
            Vector aim = running ? new Vector(1,0,0) : near.getBoundingBox().getCenter().subtract(eyes.toVector());
            Location view=eyes.setDirection(aim);
            bot.setYRot(view.getYaw());
            bot.setXRot(view.getPitch());
        }
        return near;
    }

    static double gap(Location p,BoundingBox b) {
        double dx = p.getX()-Math.clamp(p.getX(),b.getMinX(),b.getMaxX());
        double dy = p.getY()-Math.clamp(p.getY(),b.getMinY(),b.getMaxY());
        double dz = p.getZ()-Math.clamp(p.getZ(),b.getMinZ(),b.getMaxZ());
        return Math.sqrt(dx*dx+dy*dy+dz*dz);
    }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void damage(EntityDamageByEntityEvent event) {
        if (!active || event.getFinalDamage()<=0) return;
        if (event.getDamager()==player && pack.contains(event.getEntity())) {
            hits++;
            if (firstHit<0) firstHit=tick;
        }
        if (event.getEntity()==player && pack.contains(event.getDamager())) {
            bites++;
            if (firstBite<0) firstBite=tick;
            Scene s = scenes.get(scene);
            if (flight(s) && firstChase<0) firstChase=tick-s.turn;
            if (s.turn == -2 && tick>=100 && firstChase<0) firstChase=tick-100;
        }
    }

    @EventHandler public void step(ServerTickEndEvent event) {
        try {
            if (scores==null) return;
            if (!active) {
                if (next>0 && --next==0) begin();
                return;
            }
            Scene s = scenes.get(scene);
            Wolf w = aim(s);
            bot.doTick();
            if (player.isDead()) throw new AssertionError("player died");
            if (pack.stream().anyMatch(v -> v.getTarget()==player)) targeting++;
            if (pack.stream().anyMatch(v -> v.isValid() && v.getX()>=5)) crossed++;
            for (Wolf v : pack) if (v.isValid()) lateral=Math.max(lateral,Math.abs(v.getZ()-.5));
            if (w!=null) {
                double distance=gap(player.getEyeLocation(),w.getBoundingBox());
                nearest=Math.min(nearest,distance);
                if (!flight(s) && distance<=player.getAttribute(Attribute.ENTITY_INTERACTION_RANGE).getValue()) {
                    contact++;
                    if (tick>=12 && (lastSwing<0 || tick-lastSwing>=13)) {
                        player.swingMainHand();
                        player.attack(w);
                        lastSwing=tick;
                    }
                }
            }
            if (++tick >= (s.turn<0 ? 200 : s.turn+115) || pack.stream().noneMatch(Wolf::isValid)) endScene(s);
        } catch (Throwable error) { fail(error); }
    }

    private void endScene(Scene s) {
        active=false;
        scores.printf(Locale.ROOT,"%d,%.2f,%d,%s,%s,%d,%d,%d,%d,%d,%d,%d,%d,%d,%.3f,%.3f%n",
            scene,s.depth,s.turn,s.diamond,s.flat,tick,hits,bites,firstHit,firstBite,firstChase,contact,crossed,targeting,nearest,lateral);
        scores.flush();
        guard.getCommand("guard").execute(player,"guard",new String[]{"stop"});
        if (++scene==scenes.size()) {
            scores.close();
            scores=null;
            getLogger().info("LANE_BENCH_COMPLETE");
            Bukkit.shutdown();
        } else next=6;
    }

    private void fail(Throwable error) {
        active=false;
        next=-1;
        getLogger().log(java.util.logging.Level.SEVERE,"LANE_BENCH_FAILED",error);
        Bukkit.shutdown();
    }
}
