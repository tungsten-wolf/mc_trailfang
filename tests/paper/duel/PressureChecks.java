package probe;

import java.util.*;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Bisected.Half;
import org.bukkit.block.data.type.Door;
import org.bukkit.entity.*;
import org.bukkit.entity.minecart.ExplosiveMinecart;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;
import org.bukkit.attribute.Attribute;

/** Disposable moving hazards, pursuit, and timed openings. No live server commands. */
public final class PressureChecks extends DuelChecks {
    private int cycles, cut, isolated, chain, worst, shots, still, panic, crowd, blastHits, escaped, near, passed;
    private final Set<UUID> crossed = new HashSet<>();
    private final Set<UUID> stepped = new HashSet<>();
    private int caught, wither, home, coast, shared;
    private int pours, lava, burn, burning, lifted;
    private Block source;
    private final List<ExplosiveMinecart> carts = new ArrayList<>();
    private final Map<UUID, Integer> stopped = new HashMap<>();
    private final Map<UUID, Location> previous = new HashMap<>();
    private double blastLoss;
    private Block power, digging;
    private Location aim;
    private final Deque<Location> track = new ArrayDeque<>();

    private boolean gate() {
        return scene != null && switch (scene) {
            case "piston","piston4","wide","idle","detour" -> true;
            default -> false;
        };
    }
    private boolean broken() { return scene.equals("neck") || scene.equals("edge") || scene.equals("cancel"); }
    private boolean twin() { return scene.equals("twin"); }
    // The shield stays pointed at the carts even if a wolf gets behind it.
    private boolean coversRail() {
        return switch (scene) {
            case "facing","watching","late","close","ignited","solo","alone" -> true;
            default -> false;
        };
    }
    private final Map<String,Integer> fuseTrials=new HashMap<>();
    private int fuseAt,beforeFuse;
    private boolean lateFuse() { return scene.equals("late") || scene.equals("ignited"); }
    private boolean explosives() { return twin() || coversRail() || scene.equals("cache") || scene.equals("fan") || scene.equals("scatter") || scene.equals("stack") || scene.equals("drift"); }
    private boolean pool() { return scene.equals("shore") || scene.equals("skirmish") || scene.equals("shooter"); }
    private boolean plate() { return scene.equals("snare") || scene.equals("plate") || scene.equals("hall"); }
    private boolean sand() { return scene.equals("sand") || scene.equals("dune"); }
    private boolean rose() { return scene.equals("rose") || scene.equals("brush") || scene.equals("thorn"); }
    private boolean returning() { return scene.equals("post") || scene.equals("blockade") || scene.equals("nearpost"); }
    private boolean bridgePour() { return scene.equals("sluice") || scene.equals("timed") || scene.equals("drybridge"); }
    private boolean ice() {
        return switch(scene) {
            case "brittle","sheet","cold","packed","icepath","cracking","iceguard" -> true;
            default -> false;
        };
    }
    private int width() { return scene.equals("sheet") ? 2 : 0; }

    private boolean shelf() { return scene.equals("shelf"); }
    private boolean bucket() { return shelf() || bridgePour() || scene.equals("pour") || scene.equals("splash") || scene.equals("bluff"); }
    private Location post() { return new Location(world,.5,FLOOR,scene.equals("nearpost")?14.5:-21.5); }

    private void doors(boolean build) {
        world.getBlockAt(0,FLOOR,0).setType(build ? Material.OAK_PRESSURE_PLATE : Material.AIR,false);
        if (scene.equals("plate")) return;
        for (var side : new BlockFace[]{BlockFace.WEST, BlockFace.EAST, BlockFace.NORTH, BlockFace.SOUTH}) {
            if (scene.equals("hall") && side!=BlockFace.EAST) continue;
            var b = world.getBlockAt(side.getModX(),FLOOR,side.getModZ());
            var d = (Door) Material.OAK_DOOR.createBlockData();
            d.setFacing(switch (side) {
                case WEST -> BlockFace.SOUTH;
                case EAST -> BlockFace.NORTH;
                case NORTH -> BlockFace.WEST;
                default -> BlockFace.EAST;
            });
            d.setHinge(Door.Hinge.LEFT);
            for (var half : new Half[]{Half.BOTTOM,Half.TOP}) {
                d.setHalf(half);
                var block=half==Half.BOTTOM ? b : b.getRelative(BlockFace.UP);
                if (build) block.setBlockData(d,false);
                else block.setType(Material.AIR,false);
            }
        }
    }

    @Override void prepare() {
        resetScene();
        if (bucket()) {
            world.setStorm(false);
            world.setThundering(false);
            if (!world.setGameRule(GameRules.ADVANCE_WEATHER, false))
                throw new IllegalStateException("Cannot fix the weather for contact measurements");
        }
        // Stagger ignition across approach, bite and recovery. Independent
        // counters keep each scene reproducible when run on its own.
        beforeFuse=0;
        fuseAt=lateFuse() ? 82+4*((fuseTrials.merge(scene,1,Integer::sum)-1)%22) : -1;
        cycles = cut = isolated = chain = worst = shots = still = panic = crowd = 0;
        blastHits = escaped = near = passed = 0;
        blastLoss = 0;
        previous.clear();
        stopped.clear();
        crossed.clear();
        stepped.clear();
        caught=wither=home=coast=shared=0;
        pours=lava=burn=burning=0;
        lifted=-100;
        source=null;
        aim = null;
        track.clear();
        power = digging = null;
        int f = FLOOR;
        fill(-18,18,f-7,f+5,-16,16,Material.AIR);
        fill(-18,18,f-7,f-7,-16,16,Material.STONE);
        int count = switch (scene) {
            case "piston", "solo", "alone", "rim", "flat", "trail", "shore", "edge", "neck", "cancel", "rose", "brush", "thorn" -> 1;
            case "shooter" -> 3;
            default -> 4;
        };
        if (ice()) {
            if (scene.equals("cracking")) count=1;
            int b=width();
            fill(-b,b,f-1,f-1,-12,12,Material.GLASS);
            if (scene.equals("iceguard")) fill(0,0,f,f,4,7,Material.JUNGLE_LEAVES);
            if (scene.equals("packed")) fill(-b,b,f-2,f-2,0,3,Material.STONE);
            if (scene.equals("icepath")) {
                fill(-3,-3,f-1,f-1,-3,5,Material.GLASS);
                for (int z : new int[]{-3,5}) fill(-3,-1,f-1,f-1,z,z,Material.GLASS);
            }
            fill(-b,b,f-1,f-1,0,3,scene.equals("cold") ? Material.ICE : Material.BRITTLE_ICE);
        } else if (shelf()) {
            count=1;
            fill(0,0,f-1,f-1,0,1,Material.JUNGLE_LEAVES);
            fill(-6,-4,f-1,f-1,1,3,Material.STONE);
        } else if (bridgePour()) {
            count=1;
            fill(0,0,f-1,f-1,-11,11,Material.GLASS);
        } else if (returning()) {
            count=1;
            fill(-10,10,f-1,f+3,-27,29,Material.AIR);
            fill(-10,10,f-1,f-1,-27,29,Material.GRASS_BLOCK);
            if (scene.equals("blockade")) fill(-3,3,f,f+2,9,9,Material.OAK_LEAVES);
        } else if (gate()) {
            int low = scene.equals("wide") ? -8 : 0;
            fill(low,0,f-1,f-1,-14,14,Material.GLASS);
            if (scene.equals("detour")) {
                fill(-4,-4,f-1,f-1,-4,4,Material.GLASS);
                for (int z : new int[]{-4,4}) fill(-4,-1,f-1,f-1,z,z,Material.GLASS);
            }
            var piston = (Directional) Material.PISTON.createBlockData();
            piston.setFacing(BlockFace.WEST);
            world.getBlockAt(1,f,0).setBlockData(piston, false);
            fill(-1,2,f+1,f+1,0,0,Material.JUNGLE_LEAVES);
            power = world.getBlockAt(2,f,0);
        } else if (sand()) {
            fill(-12,12,f-1,f-1,-13,13,Material.GRASS_BLOCK);
            fill(-2,2,f-4,f-4,-1,2,Material.STONE);
            fill(-2,2,f-2,f-2,-1,2,scene.equals("sand") ? Material.WHITE_WALL_BANNER : Material.SANDSTONE);
            fill(-2,2,f-1,f-1,-1,2,Material.SAND);
        } else if (plate()) {
            fill(-12,12,f-1,f-1,-13,13,Material.GRASS_BLOCK);
            doors(true);
        } else if (broken()) {
            fill(0,0,f-1,f-1,-12,0,Material.GLASS);
            fill(0,0,f-1,f-1,0,1,Material.DIRT);
            fill(-2,2,f-1,f-1,4,9,Material.STONE);
            if (scene.equals("edge")) {
                fill(1,1,f-1,f-1,0,0,Material.GLASS);
                fill(0,0,f-1,f-1,1,1,Material.AIR);
            }
        } else if (pool()) {
            fill(-17,17,f-1,f-1,-14,0,Material.GRASS_BLOCK);
            fill(-17,17,f-3,f-3,1,12,Material.GRAVEL);
            fill(-17,17,f-2,f-1,1,12,Material.WATER);
            fill(-17,17,f-2,f-2,1,3,Material.GRAVEL);
            if (scene.equals("shooter")) {
                fill(0,0,f-1,f-1,2,3,Material.JUNGLE_LEAVES);
                fill(0,0,f,f,2,2,Material.JUNGLE_LEAVES);
            }
        } else if (explosives()) {
            fill(-16,16,f-1,f-1,twin() ? -3 : scene.equals("fan") ? -1 : scene.equals("scatter") ? -2 : -13,13,Material.STONE);
            fill(0,0,f,f,-1,9,Material.RAIL);
        } else {
            fill(-16,16,f-1,f-1,-13,scene.equals("rim") ? 9 : 15,Material.GRASS_BLOCK);
        }
        if (scene.equals("splash")) {
            fill(-9,9,f-2,f-2,-7,-6,Material.STONE);
            fill(-9,9,f-1,f-1,-7,-6,Material.WATER);
        }
        var hand = scene.equals("iceguard") ? Material.DIAMOND_SWORD : bucket() ? Material.LAVA_BUCKET : gate() || plate() || sand() || ice() ? Material.BUCKET : broken() ? Material.IRON_SHOVEL :
                explosives() ? Material.SHIELD : Material.DIAMOND_SWORD;
        // Never let one lethal blast leave the shared mock player dead for the
        // rest of the suite. Raising max health does not confer invulnerability.
        enemy.bukkit.getAttribute(Attribute.MAX_HEALTH).setBaseValue(explosives() ? 400 : 20);
        enemy.bukkit.getInventory().setItemInMainHand(ItemStack.of(hand));
        if (scene.equals("shooter")) loadCrossbow(true);
        for (int i=0; i<count; i++) {
            double x = .5 + (gate() || plate() || broken() ? 0 : new double[]{0,-1.3,1.3,2.6}[i]);
            double z = gate() || plate() ? -4.5 - i*1.12 : broken() ? 1.5 : pool() ? -.6 : .5;
            if (scene.equals("edge")) { x = .45; z = 1.14; }
            if (scene.equals("brush")) x=.88;
            if (returning()) z=24.5;
            if (bridgePour()) z=-1.5;
            if (shelf()) {x=.7;z=.44;}
            if (ice()) {x=.5;z=scene.equals("cracking")?.5:-4.5-i*1.16;}
            if (explosives() || sand()) { z = scene.equals("scatter") ? .45 : -5; }
            if (scene.equals("fan")) {
                x=new double[]{.7,-.2,.12,-1.4}[i];
                z=new double[]{.44,-.36,.84,1.06}[i];
            }
            if (twin()) {
                x=new double[]{1.7,1.12,-1.14,-1.7}[i];
                z=new double[]{-1.56,-1.19,-1.26,-1.68}[i];
            }
            pack.add(world.spawn(new Location(world,x,f,z),Wolf.class,w -> {
                w.setAdult();
                w.setTamed(true);
                w.setOwner(guarding() ? Bukkit.getOfflinePlayer(guardOwner) : owner.bukkit);
                w.setSitting(guarding());
                w.getAttribute(Attribute.MAX_HEALTH).setBaseValue(400);
                w.setHealth(400);
            }));
            if (guarding() && !rose() && !returning())
                Bukkit.getMobGoals().removeGoal(pack.getLast(),com.destroystokyo.paper.entity.ai.VanillaGoal.SIT_WHEN_ORDERED_TO);
        }
    }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void extended(BlockPistonExtendEvent e) {
        if (gate() && e.getBlock().getX()==1 && e.getBlock().getZ()==0 && e.getBlock().getY()==FLOOR) cycles++;
    }

    private void switchGate() {
        if (scene.equals("idle")) return;
        if (t<180 && t%3==0) power.setType(t%6==0 ? Material.REDSTONE_BLOCK : Material.AIR,true);
        if (t==180) power.setType(Material.AIR,true);
    }

    private void mine() {
        var p=enemy.bukkit;
        var tool=p.getInventory().getItemInMainHand();
        if (t==6 || t==46 && scene.equals("neck")) {
            var b = world.getBlockAt(0,FLOOR-1,t==6 ? 0 : 1);
            enemy.look(b.getLocation().add(.5,1,.88));
            if (b.getBoundingBox().rayTrace(p.getEyeLocation().toVector(),p.getEyeLocation().getDirection(),4.5)==null ||
                    b.getType()!=Material.DIRT || !new BlockDamageEvent(p,b,BlockFace.UP,tool,false).callEvent()) {
                missed++;
                return;
            }
            digging=b;
        }
        if (digging!=null) enemy.look(digging.getLocation().add(.5,1,.88));
        if ((t==22 || t==62) && digging!=null) {
            if (scene.equals("cancel")) new BlockDamageAbortEvent(p,digging,tool).callEvent();
            else if (new BlockBreakEvent(digging,p).callEvent()) {
                cut++;
                digging.setType(Material.AIR,false);
            }
            digging=null;
        }
        if (t==OPEN) fill(0,0,FLOOR-1,FLOOR-1,0,3,Material.DIRT);
        if (t==23 && pack.getFirst().getZ()>.99) isolated++;
    }

    private void cart() {
        boolean drift=scene.equals("drift");
        boolean pile=scene.equals("stack") || scene.equals("cache") || coversRail();
        if (t==(pile ? 1 : twin() || scene.equals("fan") ? 7 : 27)) {
            int n=pile ? 6 : twin() ? 2 : 1;
            for(int i=0; i<n; i++) {
                var c=world.spawn(new Location(world,.5,FLOOR+.0625,twin() ? .5 : scene.equals("fan") ? 1.5 : 2.5), ExplosiveMinecart.class);
                carts.add(c);
                if (drift) c.setVelocity(new Vector(0,0,.21));
                else if (!pile) c.setFuseTicks(twin() ? 6 : scene.equals("fan") ? 9 : 12);
            }
        }
        if (drift && t==31) carts.getFirst().setVelocity(new Vector());
        if (scene.equals("stack") && t==38) carts.getFirst().setFuseTicks(12);
        if (lateFuse() && t==fuseAt) {
            beforeFuse=bites;
            if (!carts.getFirst().isValid()) throw new AssertionError("No cart left to light");
            carts.getFirst().setFuseTicks(12);
            if (!carts.getFirst().isIgnited()) throw new AssertionError("Cart failed to ignite");
        }
        if (t==100 && !scene.equals("cache") && !coversRail() || t==184 && lateFuse()) for (var c:carts) c.remove();
    }

    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void contain(EntityExplodeEvent e) {
        if (carts.contains(e.getEntity())) e.blockList().clear();
    }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void wilt(EntityDamageEvent e) {
        if (scene==null || !pack.contains(e.getEntity()) || e.getFinalDamage()<=0) return;
        switch (e.getCause()) {
            case WITHER -> wither++;
            case LAVA -> lava++;
            case FIRE_TICK -> burn++;
            default -> {}
        }
    }

    // Aim three ticks before use. The ray must hit an accessible floor,
    // and the wolf is free to step off the square until the actual pour.
    private void pour(Wolf target) {
        var p=enemy.bukkit;
        boolean timed=scene.equals("timed");
        int phase=timed ? (t==lifted+12 ? 15 : t>=lifted+18 && target.getZ()>=1.85 ? 7 : 0) : t%23;
        if (t==OPEN || phase==15) {
            if (source!=null) source.setType(Material.AIR,false);
            source=null;
            p.getInventory().setItemInMainHand(ItemStack.of(t>=OPEN ? Material.BUCKET : Material.LAVA_BUCKET));
        }
        if (shelf() && t==OPEN) fill(-3,-1,FLOOR-1,FLOOR-1,1,1,Material.JUNGLE_LEAVES);
        if (t>=OPEN) return;
        if (shelf()) {
            if (t!=7) return;
            enemy.look(new Location(world,.08,FLOOR,.7));
        } else if (bridgePour()) {
            // Repeat the pour at one square, even while the dog waits.
            enemy.look(new Location(world,.5,FLOOR,2.5));
            if (phase!=7 || scene.equals("drybridge")) return;
        } else {
            if (phase==4) aim=target.getLocation().getBlock().getLocation().add(.5,0,.5);
            if (phase>=4 && phase<=7) enemy.look(aim);
            if (phase!=7 || scene.equals("bluff")) return;
        }
        var hit=p.rayTraceBlocks(4.5,FluidCollisionMode.NEVER);
        if (hit==null || hit.getHitBlockFace()!=BlockFace.UP || hit.getHitBlock().getY()!=FLOOR-1) return;
        var next=hit.getHitBlock().getRelative(BlockFace.UP);
        if (!next.isEmpty() || org.bukkit.util.BoundingBox.of(next).overlaps(p.getBoundingBox())) return;
        if (!new org.bukkit.event.player.PlayerBucketEmptyEvent(p,next,hit.getHitBlock(),BlockFace.UP,
                Material.LAVA_BUCKET,ItemStack.of(Material.BUCKET),org.bukkit.inventory.EquipmentSlot.HAND).callEvent()) return;
        pours++;lifted=t;
        next.setType(Material.LAVA,false);
        source=next;
        p.getInventory().setItemInMainHand(ItemStack.of(Material.BUCKET));
    }

    private void garden() throws Exception {
        var w=pack.getFirst();
        if (t==2) {
            Object c=pet(w);
            var post = c.getClass().getDeclaredMethod("setSitHome", Location.class);
            post.setAccessible(true);
            post.invoke(c,w.getLocation());
            w.setSitting(true);
        }
        if (t==24 || t==OPEN) {
            var plant=t==24 ? Material.WITHER_ROSE : Material.AIR;
            int x=scene.equals("brush") ? 1 : 0;
            world.getBlockAt(x,FLOOR,0).setType(plant,false);
            if (scene.equals("thorn"))
                for(int i=-1;i<=1;i++)for(int z=-1;z<=1;z++)if(z>=0)
                    world.getBlockAt(i,FLOOR,z).setType(plant,false);
        }
        if (t>=24 && t<OPEN) {
            var box=w.getBoundingBox();
            for(int x=(int)Math.floor(box.getMinX());x<=Math.floor(box.getMaxX());x++)
                for(int z=(int)Math.floor(box.getMinZ());z<=Math.floor(box.getMaxZ());z++)
                    if(world.getBlockAt(x,FLOOR,z).getType()==Material.WITHER_ROSE){caught++;return;}
        }
        if (t==310 && w.isSitting() && w.getLocation().distanceSquared(new Location(world,
                scene.equals("brush")?.88:.5,FLOOR,.5))<.75) home=1;
    }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void pressure(EntityDamageByEntityEvent e) {
        if (scene==null || e.getFinalDamage()<=0) return;
        if (pack.contains(e.getEntity())) {
            if (e.getCause()==EntityDamageEvent.DamageCause.ENTITY_EXPLOSION) {
                blastHits++;
                blastLoss+=e.getFinalDamage();
            }
            if (e.getDamager()==enemy.bukkit && e.getCause()==EntityDamageEvent.DamageCause.ENTITY_ATTACK)
                worst=Math.max(worst,++chain);
        }
        if (e.getEntity()==enemy.bukkit && pack.contains(e.getDamager())) chain=0;
    }

    private void shoot(Wolf target) {
        int phase=t%32;
        if (phase==10) loadCrossbow(true);
        if (phase==18) aim=target.getLocation().add(0,.42,0);
        if (phase>=18 && phase<=24) enemy.look(aim);
        if (phase!=24) return;
        loadCrossbow(false);
        shots++;
        var eye=enemy.bukkit.getEyeLocation();
        bolts.add(world.spawn(eye.clone().subtract(0,.1,0),Arrow.class, arrow -> {
            arrow.setShooter(enemy.bukkit);
            arrow.setVelocity(eye.getDirection().multiply(3.15));
        }));
    }

    // Start a displaced sentry, with the owner's real offline sit goal still present.
    // The opponent stands between the dog and its post just outside the pursuit limit.
    private void sentry() throws Exception {
        var w=pack.getFirst();
        if (t==2) {
            w.setSitting(false);
            var c=Objects.requireNonNull(pet(w));
            var set=c.getClass().getDeclaredMethod("setSitHome", Location.class);
            set.setAccessible(true);
            set.invoke(c,post());
            if (!scene.equals("nearpost")) {
                var hostile=c.getClass().getDeclaredMethod("makeHostile", UUID.class);
                hostile.setAccessible(true);
                hostile.invoke(c,enemy.bukkit.getUniqueId());
            }
        }
        if (t>=7 && t<OPEN && !scene.equals("nearpost")) measure();
        if (t>=3 && w.isSitting() && w.getLocation().distanceSquared(post())<=.7225) home=1;
    }

    @Override void play() throws Exception {
        var foe=enemy.bukkit;
        if (!foe.isValid() || foe.isDead() || !enemy.nms.isAlive()) throw new AssertionError("Inactive opponent " + scene + " " + t);
        if (explosives()) foe.setHealth(400);
        if (guarding()) owner.place(-12.5,FLOOR,-6.5,true);
        else owner.place(.5,FLOOR,-4.25,true);
        boolean open=t>=OPEN;
        boolean shooter=scene.equals("shooter");
        boolean chase=scene.equals("rim") || scene.equals("flat") || scene.equals("trail");
        double x=.5, y=FLOOR, z=gate() ? 6.5 : broken() ? 4.45 : 5;
        if (scene.equals("iceguard")) {z=4.6; y+=1;}
        if (scene.equals("close") || scene.equals("ignited") || scene.equals("alone")) z=3.9;
        if (scene.equals("fan")) z=2.6;
        if (twin()) {x=1.65;z=-.32;}
        if (bucket()) z=bridgePour()?4.42:3.75;
        if (shelf()) {x=-3.7;z=1.76;}
        if (returning()) z=open ? 28.5 : 21.84;
        if (explosives() && open) z=5+Math.min(4,(t-OPEN)*.09);
        if (pool()) {
            if (shooter) z=3.35;
            else {
                z = 3.42 + .72*Math.sin(t*.069);
                if (scene.equals("skirmish")) x+=2.4*Math.sin(t*.053);
                y-=1;
            }
            if (open) {
                x=.5; y=FLOOR; z=-1.5;
            }
        }
        if (chase) {
            var at=pack.getFirst().getLocation();
            if (scene.equals("trail")) {
                track.addLast(at);
                if (track.size()>4) track.removeFirst();
                at=track.peekFirst();
            }
            double dx=at.getX()-foe.getX(), dz=at.getZ()-foe.getZ();
            double d=Math.hypot(dx,dz), step=Math.clamp(d-1.94,0,.28)/Math.max(.01,d);
            x=t==0 ? .50 : Math.clamp(foe.getX()+(open ? 0 : step*dx),-14,14);
            z=t==0 ? -2.20 : Math.clamp(foe.getZ()+(open ? -.18 : step*dz),-11,scene.equals("rim") ? 8 : 14);
            if (t==0) strikeAt=7;
        }
        enemy.place(x,y,z,true);
        var pos=foe.getLocation();
        var nearest=pack.stream().min(Comparator.comparingDouble(w -> w.getLocation().distanceSquared(pos))).orElseThrow();
        if (open && shelf()) enemy.look(pos.clone().add(-8,1.62,0));
        else if (open) enemy.look(pos.clone().add(0,1.62,pool() || chase ? -8 : 8));
        else if (coversRail() && (!scene.equals("watching") || t<105))
            enemy.look(new Location(world,.5,FLOOR+.4,2.5));
        else if (scene.equals("trail")) enemy.look(track.peekFirst().clone().add(0,.42,0));
        else if (pool() && !shooter && t%55<13) enemy.look(pos.clone().add(6,1,0));
        else enemy.look(nearest.getLocation().add(0,.42,0));
        if (gate()) switchGate();
        if (plate() && t==OPEN) doors(false);
        if (sand() && t==30 && scene.equals("sand")) {
            for(int u=-2;u<=2;u++)for(int v=-1;v<=2;v++)
                world.getBlockAt(u,FLOOR-2,v).setType(Material.AIR,true);
        }
        if (sand() && t==60 && scene.equals("sand") && world.getBlockAt(0,FLOOR-1,0).getType()==Material.SAND)
            throw new AssertionError("Sand stayed up");
        if (sand() && t==OPEN) fill(-2,2,FLOOR-1,FLOOR-1,-1,2,Material.GRASS_BLOCK);
        if (ice() && t==OPEN) fill(-width(),width(),FLOOR-1,FLOOR-1,0,3,Material.GLASS);
        if (returning()) sentry();
        else if (rose()) garden();
        else if (t==2) engage();
        if (broken()) mine();
        if (explosives()) {
            if (t==3) enemy.draw();
            if (t==22 && !twin() && !scene.equals("fan") && !foe.isBlocking()) throw new AssertionError("Shield never raised");
            if (t==OPEN) {
                enemy.loose();
                foe.getInventory().setItemInMainHand(ItemStack.of(Material.BUCKET));
            }
            cart();
        }
        if (shooter && !open) shoot(nearest);
        if (bucket()) pour(nearest);
        if (t==OPEN && shooter) foe.getInventory().setItemInMainHand(ItemStack.of(Material.BUCKET));
        if (t>=7 && !open && (chase || pool() && !shooter || scene.equals("iceguard"))) measure();
        int panicNow=0;
        var exits=new ArrayList<Location>();
        for (Wolf w : pack) {
            var at=w.getLocation();
            var id=w.getUniqueId();
            if (at.getY()<=FLOOR-3) fallen.add(id);
            if (t>=5 && t<OPEN) {
                if (bucket() && w.getFireTicks()>0) burning++;
                if (bridgePour() && t>15 && at.getZ()>=1.65) near++;
                if ((gate() || plate() || sand()) && at.getZ()>3 && at.getY()>=FLOOR-.25 && crossed.add(id)) passed++;
                if (ice() && Math.abs(at.getBlockX())<=width() && at.getBlockZ()>=0 && at.getBlockZ()<=3 &&
                        at.getY()>=FLOOR-.15) stepped.add(id);
                if (ice() && at.getZ()>=4 && at.getY()>=FLOOR-.15 && crossed.add(id)) passed++;
                if (sand() && at.getBlockX()>=-2 && at.getBlockX()<=2 &&
                        at.getBlockZ()>=-1 && at.getBlockZ()<=2) {
                    if (at.getY()>=FLOOR-.2) stepped.add(id);
                    if (at.getY()<=FLOOR-2.8) caught++;
                }
                if (plate() && at.getBlockX()==0 && at.getBlockZ()==0 && at.getBlockY()==FLOOR) {
                    stepped.add(id);
                    if (scene.equals("snare") && world.getBlockAt(0,FLOOR,1).getBoundingBox().getMaxZ()<=1.2)
                        caught++;
                }
                if (t>=15 && !fallen.contains(id) && w.hasLineOfSight(foe)) {
                    var prev=previous.get(id);
                    if (prev==null || prev.distanceSquared(at)>.09) {
                        previous.put(id,at);
                        stopped.put(id,0);
                    } else still=Math.max(still,stopped.merge(id,1,Integer::sum));
                }
                if (explosives()) {
                    var c=pet(w);
                    if (c!=null && field(c,"escape")!=null) {
                        panicNow++;
                        var flee=(Location)field(c,"escape");
                        if(exits.stream().anyMatch(b -> b.distanceSquared(flee)<.64))shared++;
                        exits.add(flee);
                        if (scene.equals("drift") && t>=32) panic++;
                        if (scene.equals("drift") && t>=33 && t<=40 && carts.getFirst().isValid()
                                && !carts.getFirst().isIgnited() && carts.getFirst().getVelocity().lengthSquared()<.0016)coast++;
                    }
                    if ((scene.equals("stack") && t<38 || scene.equals("cache") ||
                        coversRail() && (!lateFuse() || t<fuseAt)) &&
                            at.distanceSquared(carts.getFirst().getLocation())<4) near++;
                }
            }
            if (Boolean.getBoolean("trace") && (t%2==0 || t<45)) trace(w);
            if (chase && Boolean.getBoolean("trace") && !open)
                log("pursue "+scene+" "+t+" "+String.format(Locale.ROOT,"%.2f %.2f %.2f",x,z,pos.distance(at))+" "+direct);
        }
        if (panicNow>0) escaped++;
        if (panicNow>=3) crowd++;
        if (t>=310) {
            String row=String.join(",",scene,""+direct,""+sweep,""+bites,""+gapTicks,""+fallen.size(),
                    ""+ports,""+first,""+cycles,""+cut,""+missed,""+isolated,""+worst,""+shots,""+arrows,
                    ""+still,""+panic,""+crowd,""+blastHits,""+(int)Math.round(blastLoss*10),""+escaped,""+near,""+passed,
                    ""+stepped.size(),""+caught,""+wither,""+home,""+coast,""+shared,
                    ""+pours,""+lava,""+burn,""+burning);
            if (coversRail()) row+=","+fuseAt+","+(lateFuse()?beforeFuse:bites);
            log("result "+row);
            for (var c:carts) c.remove();
            carts.clear();
            cleanUp();
        }
    }
}
