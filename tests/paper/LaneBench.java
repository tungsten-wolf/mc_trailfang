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
    private record Scene(double depth, int turn, boolean diamond, boolean flat, Obstacle obstacle) {
        Scene(double depth, int turn, boolean diamond, boolean flat) { this(depth,turn,diamond,flat,null); }
    }
    private PrintWriter scores;
    private int scene, tick, next, lastSwing, hits, bites, firstHit, firstBite, firstChase, contact, crossed, targeting;
    private double nearest, lateral;
    private boolean active, rim, bolts, rails, obstacles, stairs, posts, turns, levelOnly, longBridge;
    private int jumps, cancelled, firstPackTarget, packTicks;
    private final Set<UUID> fell = new HashSet<>();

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
        boolean lecterns = settings.size()>2 && settings.get(2).equals("12");
        longBridge = settings.size()>2 && settings.get(2).equals("11");
        boolean crossOnly = settings.size()>2 && settings.get(2).equals("9");
        rails = crossOnly || settings.size()>2 && settings.get(2).equals("3");
        bolts = settings.size()>2 && settings.get(2).equals("2");
        posts = settings.size()>2 && settings.get(2).equals("6");
        turns = settings.size()>2 && settings.get(2).equals("7");
        levelOnly = settings.size()>2 && settings.get(2).equals("8");
        obstacles = lecterns || posts || turns || settings.size()>2 && settings.get(2).equals("4");
        stairs = levelOnly || settings.size()>2 && settings.get(2).equals("5");
        boolean entryOnly = settings.size()>2 && settings.get(2).equals("10");
        rim = entryOnly || stairs || bolts || settings.size()>2 && settings.get(2).equals("1");
        for (int r=0;r<repeat;r++) {
            if (obstacles) {
                for (var obstacle : lecterns ? Obstacle.lecterns() : posts ? Obstacle.posts() : turns ? Obstacle.turns() : Obstacle.cases())
                    scenes.add(new Scene(obstacle.distance(),-1,false,obstacle.wide(),obstacle));
                continue;
            }
            if (longBridge) {
                scenes.add(new Scene(9.5,-1,false,false));
                scenes.add(new Scene(9.5,120,false,false));
                continue;
            }
            if (entryOnly) {
                scenes.add(new Scene(5.5,-2,false,false));
                continue;
            }
            if (stairs) {
                // Stop at the lip, step down, reach level ground, look away, or run back.
                if (levelOnly) scenes.add(new Scene(5.5,-4,false,false));
                else for (int turn=-2;turn>=-6;turn--) scenes.add(new Scene(5.5,turn,false,false));
                continue;
            }
            if (rails) {
                if (!crossOnly) {
                    scenes.add(new Scene(4.86,-1,false,false));
                    scenes.add(new Scene(3.06,-1,false,false));
                }
                // Both corner cases have the same coordinates. The depth
                // labels distinguish a sword from a crossbow in old files.
                scenes.add(new Scene(2.63,-1,false,false));
                scenes.add(new Scene(2.64,-1,false,false));
                if (!crossOnly) scenes.add(new Scene(4.86,-1,false,true));
                continue;
            }
            if (bolts) {
                for(double depth : new double[]{4.5,5.5,8.1,8.15}) scenes.add(new Scene(depth,-1,false,false));
                continue;
            }
            if (rim) {
                for (double d : new double[]{2.5,4.5,5.5,5.85}) scenes.add(new Scene(d,-1,false,false));
                scenes.add(new Scene(5.5,150,false,false));
                scenes.add(new Scene(5.5,-2,false,false));
                continue;
            }
            for (double d : new double[]{1.5,2.0,2.25,2.5,2.75,5.5,9.5}) scenes.add(new Scene(d,-1,false,false));
            for (double d : new double[]{1.5,2.5}) scenes.add(new Scene(d,100,false,false));
            scenes.add(new Scene(2.5,100,true,false));
            // -2 walks back towards the pack from tick 100, still facing and swinging.
            scenes.add(new Scene(2.5,-2,false,false));
            scenes.add(new Scene(2.5,-1,false,true));
        }
        scores = new PrintWriter("results.csv");
        scores.println("scene,depth,turn,diamond,flat,ticks,wolfHitsReceived,playerHitsReceived,firstHit,firstBite,firstAfterMove,exposedTicks,enteredTicks,targetTicks,closest,maxLateral"
            +(rails || obstacles || stairs || longBridge?",jumps,cancelled,falls":"")+(obstacles?",shape,offset,condition":"")
            +(longBridge?",firstPackTarget,packTicks":""));
        begin();
    }

    private void begin() throws Exception {
        Scene s = scenes.get(scene);
        var sword = rails ? (s.depth>3 ? Material.END_ROD : s.depth==2.63 ? Material.NETHERITE_SWORD : Material.CROSSBOW) : bolts ? Material.CROSSBOW : rim ? Material.NETHERITE_SWORD : Material.IRON_SWORD;
        player.getInventory().setItemInMainHand(new ItemStack(sword));
        boolean cups = bolts && s.depth>8.12;
        String[] args = s.diamond ? new String[]{"diamond","3","bite"} : new String[]{obstacles ? "1" : cups ? "2" : rim || rails ? "4" : "3"};
        guard.getCommand("guard").execute(player,"guard",args);
        if (player.getInventory().getItemInMainHand().getType() != sword) throw new AssertionError("inventory");
        var field = guard.getClass().getDeclaredField("pack");
        field.setAccessible(true);
        pack = ((Map<?,?>)field.get(guard)).keySet().stream().map(Wolf.class::cast).toList();
        if (pack.size()!=(obstacles ? 1 : cups ? 2 : rim || rails ? 4 : 3)) throw new AssertionError("pack size");
        player.getAttribute(Attribute.MAX_HEALTH).setBaseValue(256);
        player.setHealth(256);
        Location contactPoint=null;
        if (obstacles) contactPoint=s.obstacle.build(world,posts);
        else if (rails) buildRail(s);
        else if (rim) buildRim(cups);
        else for (int x=-14;x<=20;x++) for (int z=-12;z<=12;z++) {
            boolean hole = !s.flat && x>=5 && z!=0;
            for (int y=76;y<=84;y++) {
                var b=world.getBlockAt(x,y,z);
                Material material = hole || y>79 ? Material.AIR : y==79 ? Material.GRASS_BLOCK : Material.STONE;
                if (b.getType()!=material) b.setType(material,false);
            }
        }
        double[] start = {2.5,1.2,-.1};
        jumps=cancelled=0;
        fell.clear();
        firstPackTarget=-1;
        packTicks=0;
        if (obstacles) {
            Wolf wolf=pack.getFirst();
            if (!wolf.teleport(contactPoint) || wolf.collidesAt(contactPoint)) throw new AssertionError("blocked spawn");
        } else if (rails) {
            boolean cross=s.depth<3;
            for (int i=0;i<4;i++) pack.get(i).teleport(new Location(world,
                cross ? 5.926+i*.81 : 4.074-i*.72,80,cross ? .678 : .35,cross?35:-90,0));
        } else if (bolts) {
            for (int i=0;i<pack.size();i++) pack.get(i).teleport(new Location(world,21.5-(i/2),84-(i/2),-1.5+(i%2),-90,0));
        } else if (rim) {
            for (int i=0;i<4;i++) pack.get(i).teleport(new Location(world,16.5-i*.9,80,-1.5+(i%2)*.8,-90,0));
        } else for (int i=0;i<3;i++) pack.get(i).teleport(new Location(world,start[i],80,.5,-90,0));
        firstBite = firstHit = firstChase = lastSwing = -1;
        contact = hits = bites = crossed = targeting = tick = 0;
        nearest = 100;
        lateral = 0;
        active = true;
        aim(s);
    }

    // Mirror the western approach from the live practice arena. Mirror the X block
    // index too, so that the leaves start at 22 and the glass bank is 21.
    private void buildRim(boolean cups) {
        for(int x=11;x<=31;x++) for(int z=-12;z<=10;z++) for(int y=76;y<=86;y++) {
            int step = x>=18 && x<=20 && z>=-2 && z<=0 ? x-17 : 0;
            Material mat = x<21 && y<=79+step ? (y==79+step ? Material.GRASS_BLOCK : Material.STONE)
                : x==21 && y<=83 ? Material.GLASS : x==22 && z==-2 && y==83 ? Material.JUNGLE_LEAVES
                : cups && x>=25 && x<=28 && z==-2 && y==83 ? Material.COMPOSTER
                : x>=23 && x<=29 && z==-2 && y==83 ? Material.HONEY_BLOCK
                : bolts && x==30 && z==-2 && y==83 ? Material.JUNGLE_LEAVES : Material.AIR;
            var b = world.getBlockAt(x,y,z);
            if (mat==Material.JUNGLE_LEAVES) {
                var data=(org.bukkit.block.data.type.Leaves)mat.createBlockData();
                data.setPersistent(true);
                b.setBlockData(data,false);
            } else if (b.getType()!=mat) b.setType(mat,false);
        }
    }

    private void buildRail(Scene s) {
        for (int x=-4;x<=16;x++) for (int z=-8;z<=8;z++) for(int y=75;y<84;y++) {
            Material m=y==79 && (s.flat || z==0 || x==3 && z<0)?Material.GLASS:Material.AIR;
            var b=world.getBlockAt(x,y,z);
            if(m!=b.getType()) b.setType(m,false);
        }
        for(int i=s.depth<3?3:4;i<=(s.flat?4:s.depth<3?5:6);i++)
            world.getBlockAt(i,80,0).setType(Material.END_ROD,false);
        if(s.depth<3) for(int x=4;x<=5;x++) for(int z=1;z<=5;z++) {
            var data=(org.bukkit.block.data.Directional)Material.END_ROD.createBlockData();
            data.setFacing(org.bukkit.block.BlockFace.EAST);
            world.getBlockAt(x,79,z).setBlockData(data,false);
        }
    }

    @EventHandler(priority=EventPriority.MONITOR)
    public void jump(com.destroystokyo.paper.event.entity.EntityJumpEvent event) {
        if (active && (rails || obstacles || stairs || longBridge) && pack.contains(event.getEntity())) {
            if(event.isCancelled()) cancelled++; else jumps++;
        }
    }

    private boolean flight(Scene s) { return s.turn>=0 && tick>=s.turn || stairs && s.turn<=-5 && tick>=222; }

    private Wolf aim(Scene s) {
        boolean running = flight(s);
        double x = 5+s.depth+(running ? Math.min(18-5-s.depth,(tick-s.turn)*.21) : 0);
        if (s.turn == -2 && tick>=100) x = Math.max(2.5, x - (tick-100)*.18);
        if (obstacles) {
            s.obstacle.update(world,tick);
            if (turns) bot.setPos(.5,80,-s.obstacle.enemyX());
            else bot.setPos(s.obstacle.enemyX(),80,.5);
        } else if (rails) {
            if (s.depth<3) bot.setPos(4.54,79.625,2.63);
            else bot.setPos(4+s.depth,80,s.depth==3.06?.01:.35);
        } else if (rim) {
            // Let the guards see the player at the bank first, as in a real pursuit.
            x = Math.min(22+s.depth, (bolts?26.5:21.5)+.24*tick);
            if (running && !stairs) x=Math.min(29.5,x+(tick-s.turn)*.09);
            if (s.turn<=-2 && tick>=100) {
                double stop=s.turn==-3?20.5:s.turn==-4?17.5:21.5;
                x=Math.max(stop,x-(tick-100)*.065);
                if (s.turn==-6 && running) x=Math.min(29.5,x+(tick-222)*.1);
            }
            double y=x<21?Math.max(80,Math.floor(x)+63):x<23 || x>=30 || bolts && s.depth>8.12 && x>=25 && x<29?84:83.9375;
            bot.setPos(x,y,bolts ? -1.58 : -1.35);
        } else bot.setPos(x,80,.5);
        Wolf near = null;
        double best = Double.POSITIVE_INFINITY;
        var eyes = player.getEyeLocation();
        for (Wolf w : pack) {
            if (!w.isValid() || w.isDead() || w.getY()<76 || !player.hasLineOfSight(w)) continue;
            double d = gap(eyes,w.getBoundingBox());
            if (d < best) { near=w; best=d; }
        }
        if (near != null) {
            boolean away = running || rim && x<22+s.depth && tick<30 || obstacles && !s.obstacle.watches(tick);
            Vector aim = away ? (turns ? new Vector(0,0,-1) : new Vector(1,0,0)) : near.getBoundingBox().getCenter().subtract(eyes.toVector());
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
        if ((event.getDamager()==player || event.getDamager() instanceof org.bukkit.entity.Arrow arrow
                && arrow.getShooter()==player) && pack.contains(event.getEntity())) {
            hits++;
            if (firstHit<0) firstHit=tick;
        }
        if (event.getEntity()==player && pack.contains(event.getDamager())) {
            bites++;
            if (firstBite<0) firstBite=tick;
            Scene s = scenes.get(scene);
            if (flight(s) && firstChase<0) firstChase=tick-(stairs?222:s.turn);
            if (s.turn<=-2 && s.turn>=-4 && tick>=100 && firstChase<0) firstChase=tick-100;
            if (obstacles && tick>=Obstacle.CHANGE && firstChase<0 &&
                    (s.obstacle.mode()==Obstacle.Mode.REOPEN || s.obstacle.mode()==Obstacle.Mode.TURN_AWAY))
                firstChase=tick-Obstacle.CHANGE;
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
            if (rails || obstacles || stairs || longBridge) for (Wolf v : pack) if (v.getY()<78) fell.add(v.getUniqueId());
            if (pack.stream().anyMatch(v -> v.getTarget()==player)) targeting++;
            if (longBridge && pack.stream().allMatch(v -> v.isValid() && v.getTarget()==player)) {
                if (firstPackTarget<0) firstPackTarget=tick;
                packTicks++;
            }
            if (pack.stream().anyMatch(v -> v.isValid() && (obstacles?s.obstacle.crossed(turns?-v.getZ():v.getX()):v.getX()>=(rim?22:5)))) crossed++;
            for (Wolf v : pack) if (v.isValid()) lateral=Math.max(lateral,Math.abs((turns?v.getX():v.getZ())-(rim?-1.5:.5)));
            if (w!=null) {
                double distance=gap(player.getEyeLocation(),w.getBoundingBox());
                nearest=Math.min(nearest,distance);
                if (bolts && tick>=18) {
                    contact++;
                    if (lastSwing<0 || tick-lastSwing>=42) {
                        Vector v=w.getBoundingBox().getCenter().subtract(player.getEyeLocation().toVector());
                        player.launchProjectile(org.bukkit.entity.Arrow.class,v.normalize().multiply(3.15));
                        lastSwing=tick;
                    }
                } else if (!rails && !bolts && !flight(s) && (!obstacles || s.obstacle.watches(tick))
                        && distance<=player.getAttribute(Attribute.ENTITY_INTERACTION_RANGE).getValue()) {
                    contact++;
                    if (tick>=12 && (lastSwing<0 || tick-lastSwing>=13)) {
                        player.swingMainHand();
                        player.attack(w);
                        lastSwing=tick;
                    }
                }
            }
            if (++tick >= (obstacles ? 110 : stairs ? 335 : rails ? 170 : bolts ? 450 : rim ? 315 : s.turn<0 ? 200 : s.turn+115) || pack.stream().noneMatch(Wolf::isValid)) endScene(s);
        } catch (Throwable error) { fail(error); }
    }

    private void endScene(Scene s) {
        if (targeting<tick/2 && fell.isEmpty()) throw new AssertionError("inactive guards in scene "+scene+", targeting "+targeting+"/"+tick+", closest "+nearest);
        if (bolts && lastSwing<0) throw new AssertionError("no shots in scene "+scene);
        active=false;
        scores.printf(Locale.ROOT,"%d,%.2f,%d,%s,%s,%d,%d,%d,%d,%d,%d,%d,%d,%d,%.3f,%.3f%s%n",
            scene,s.depth,s.turn,s.diamond,s.flat,tick,hits,bites,firstHit,firstBite,firstChase,contact,crossed,targeting,nearest,lateral,
            (rails || obstacles || stairs || longBridge ? ","+jumps+","+cancelled+","+fell.size() : "")+
            (obstacles ? ","+s.obstacle.label()+","+s.obstacle.across()+","+s.obstacle.mode() : "")+
            (longBridge ? ","+firstPackTarget+","+packTicks : ""));
        scores.flush();
        if (bolts) for (var arrow : world.getEntitiesByClass(org.bukkit.entity.Arrow.class)) arrow.remove();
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
