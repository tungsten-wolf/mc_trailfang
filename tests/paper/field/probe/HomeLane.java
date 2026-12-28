package probe;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.Rail;
import org.bukkit.block.data.type.Door;
import org.bukkit.entity.Wolf;
import org.bukkit.entity.minecart.RideableMinecart;
import org.bukkit.event.block.BlockDamageAbortEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import static probe.FieldProbe.Y;

/** Ordinary following and owner interactions, with the same start and actual Paper walking in both builds. */
final class HomeLane extends FieldProbe.Lane {
    static final Set<String> SCENES = Set.of("AIRTRIP","LOWTRIP","SKIPTRIP","CLIFFTRIP",
        "HITTRIP","WALKTRIP","SWOOPTRIP","PACKTRIP","HOVERTRIP","EMBERTRIP","LOCALTRIP","DANGERTRIP","GUARDTRIP","CART","CARTROLL","CARTSIT","CARTSTAND","PUSH","WALLPUSH","SITPUSH",
        "DIG","TUNNELDIG","BRINKDIG","ABORTDIG","SEATDIG","SIDEDIG","SLABDIG",
        "ALCOVE","SITALCOVE","BAYROOM","BAYROOMCHASE","BAYDEAD","BAYDEADCHASE","BAY","BAYCHASE","BLINDALLEY","SHORTBAY","HALLWAY","ROAM","HILL","HILLPATH","FLATPATH","HIGHREST",
        "REALDIG","OTHERDIG","OTHERTAPDIG","FASTMINEDIG","STOPDIG","CANCELDIG","REALSLABDIG","LAVADIG",
        "WALKPASS","BENDPASS","SHORTPASS","CLOSEPASS","RUSHDOORPASS","MONSTERPASS","TUNNELPUSH","BOXPUSH",
        "CAGEDPUSH","OPENBOXPUSH","TWICEBOXPUSH","OFFSETBOXPUSH","SEATEDGEPUSH","SEATCORNERPUSH","SEATLAVAPUSH",
        "CORNERPUSH","POCKETPUSH","EDGEPUSH","LAVAPUSH","FIREPUSH","MAGMAPUSH","SNOWPUSH","FARFIREPUSH",
        "SIDELAVAPUSH","TRAPPEDPUSH","SNEAKPUSH","FOEPUSH",
        "PASS","THREEPASS","NEARPASS","SHUTDOOR","REOPEN","TURNPASS","GATEPASS");
    private final boolean trip, dig, push, cart, passage;
    private final List<Wolf> pack = new ArrayList<>();
    private final List<Integer> times = new ArrayList<>();
    private RideableMinecart ride;
    private org.bukkit.entity.Husk hunter;
    private int detached, flyingTarget, flightPath;
    private double atLift, closest=100;
    private int trapped, pushedAgainst;
    private boolean bay() { return kind.startsWith("BAY") || kind.equals("SHORTBAY") || kind.equals("BLINDALLEY"); }
    private int endWall() { return kind.equals("SHORTBAY") ? 7 : 10; }
    private int boards, aboard, out, cross, gap, clear = -1, back, high, corner, landing, blockedPath;
    private double beforeLand, aside, moved;
    private BoundingBox zone;
    private Location start;
    private boolean pushed;
    private int clearCell = -1;
    private Fake miner;
    private int dug, cracks, starts, aborts, opened=-1, early, brokenAt=-1, overWhenBroken, passagesByPort;
    private final int side;

    HomeLane(FieldProbe app, String kind, int index) {
        super(app, kind, index);
        trip = kind.endsWith("TRIP");
        dig = kind.endsWith("DIG");
        push = kind.endsWith("PUSH");
        cart = kind.startsWith("CART");
        passage = kind.endsWith("PASS") || Set.of("SHUTDOOR","REOPEN").contains(kind);
        side = (run & 1) == 0 ? 1 : -1;
    }

    @Override String header() {
        return "scene,run,ports,firstPort,airPorts,landTick,arrived,airTravel,entered,riderTicks,exitTick,crossed,"
            + "doorSpan,firstClear,returnTicks,highTicks,cornerTicks,peak,aside,move,blockedPath,burnTicks,fallTicks,"
            + "lost,jumps,seated,ownerPush,cracks,digs,aborted,dug,openTick,earlyCross,lavaTicks,brokenAt,overWhenBroken,passagePorts,flyingTarget,flightPath,detached,atLift,nearCorner,wallTicks,opponentGap,attacksTaken,damageTaken,firstCellExit";
    }
    @Override String row() {
        return String.join(",", kind, ""+run, ""+ports, ""+firstPort, ""+unsafe, ""+landing, ""+reached, f(beforeLand),
            ""+boards, ""+aboard, ""+out, ""+cross, ""+gap, ""+clear, ""+back, ""+high, ""+corner, f(peak),
            f(aside), f(moved), ""+blockedPath, ""+burns, ""+falls, ""+lost, ""+jumps, ""+guard, pushed?"1":"0",""+cracks,""+starts,""+aborts,""+dug,""+opened,""+early,""+lava,""+brokenAt,""+overWhenBroken,""+passagesByPort,""+flyingTarget,""+flightPath,""+detached,f(atLift),""+trapped,""+pushedAgainst,f(closest),""+wolfHits,f(damage),""+clearCell);
    }

    private void door(boolean open) {
        if (kind.equals("GATEPASS")) {
            var g = (org.bukkit.block.data.type.Gate)Material.OAK_FENCE_GATE.createBlockData();
            g.setFacing(BlockFace.EAST);
            g.setOpen(open);
            world.getBlockAt(4,Y,z).setBlockData(g,false);
            return;
        }
        for (int y=0; y<2; y++) {
            Door d = (Door)Material.OAK_DOOR.createBlockData();
            d.setFacing(BlockFace.EAST);
            d.setHinge(side == 1 ? Door.Hinge.LEFT : Door.Hinge.RIGHT);
            d.setHalf(y==0 ? Bisected.Half.BOTTOM : Bisected.Half.TOP);
            d.setOpen(open);
            world.getBlockAt(4,Y+y,z).setBlockData(d,false);
        }
    }

    @Override void build() {
        deck(-10,42,10);
        if (kind.equals("CLIFFTRIP")) fill(3,24,-1,-10,10,Material.AIR);
        if (trip) landing = kind.equals("WALKTRIP") ? 160 : 135;
        if (passage) {
            for (int y=0; y<3; y++) fill(4,4,y,-10,10,Material.STONE);
            block(4,1,0,Material.AIR);
            door(!Set.of("SHUTDOOR","REOPEN").contains(kind) && !walkDoor());
        }
        if (Set.of("EDGEPUSH","SEATEDGEPUSH","TRAPPEDPUSH","SNEAKPUSH","FOEPUSH").contains(kind))
            fill(3,10,-1,-4,4,Material.AIR);
        if (kind.equals("LAVAPUSH") || kind.equals("SEATLAVAPUSH")) fill(3,5,-1,-3,3,Material.LAVA);
        if (kind.equals("SIDELAVAPUSH")) fill(1,6,-1,side,side,Material.LAVA);
        if (kind.equals("MAGMAPUSH")) fill(3,5,-1,-3,3,Material.MAGMA_BLOCK);
        if (kind.equals("SNOWPUSH")) fill(3,5,-1,-3,3,Material.POWDER_SNOW);
        if (kind.equals("FIREPUSH") || kind.equals("FARFIREPUSH")) block(kind.startsWith("FAR")?8:4,0,0,Material.FIRE);
        if (cart) {
            for (int k=-6;k<=6;k++) {
                Rail r = (Rail)Material.RAIL.createBlockData();
                r.setShape(Rail.Shape.NORTH_SOUTH);
                world.getBlockAt(2,Y,z+k).setBlockData(r,false);
            }
        }
        if (kind.equals("BRINKDIG")) {
            fill(1,3,-1,1,4,Material.AIR);
            fill(1,3,0,-3,-1,Material.FIRE);
        }
        if (kind.equals("LAVADIG")) {
            for (int k : new int[]{-1,1}) fill(1,4,-1,k,k,Material.LAVA);
        }
        if (kind.endsWith("SLABDIG")) block(2,-1,0,Material.STONE_SLAB);
        for (int y=0; y<3; y++) {
            if (kind.equals("TUNNELDIG") || kind.equals("HALLWAY") || kind.equals("TUNNELPUSH") || kind.equals("BOXPUSH") || kind.equals("OFFSETBOXPUSH"))
                for(int k : new int[]{-1,1}) fill(-8,8,y,k,k,Material.STONE);
            if (bay()) {
                int wall=endWall();
                if (kind.startsWith("BAYROOM")) {
                    fill(wall,wall,y,-8,8,Material.STONE);
                    for (int dz : new int[]{-4,4}) fill(-2,wall,y,dz,dz,Material.STONE);
                } else if (kind.startsWith("BAYDEAD")) {
                    fill(wall,wall,y,-8,8,Material.STONE);
                    for (int dz : new int[]{-1,1}) fill(6,wall,y,dz,dz,Material.STONE);
                } else {
                fill(wall,wall,y,-8,8,Material.STONE);
                fill(1,wall,y,side,side,Material.STONE);
                if (kind.equals("BLINDALLEY")) fill(6,wall,y,-side,-side,Material.STONE);
                }
            }
            if (kind.endsWith("ALCOVE")) {
                fill(3,3,y,-4,4,Material.STONE);
                fill(1,3,y,side,side,Material.STONE);
                if (run%4>1) fill(1,3,y,-side,-side,Material.STONE);
            }
            if (kind.endsWith("CORNERPUSH") || kind.equals("POCKETPUSH")) {
                int end = kind.endsWith("CORNERPUSH") ? 3 : 5;
                fill(end,end,y,-4,4,Material.STONE);
                fill(1,end,y,side,side,Material.STONE);
            }
            if (kind.equals("TRAPPEDPUSH")) {
                for (int k : new int[]{-1,1}) fill(0,2,y,k,k,Material.STONE);
            }
            if (heldExit()) {
                fill(1,3,y,-1,-1,Material.STONE);
                fill(1,3,y,1,1,Material.STONE);
                block(3,y,0,Material.STONE);
            }
            if (kind.equals("WALLPUSH") || kind.equals("BOXPUSH") || kind.equals("OFFSETBOXPUSH")) fill(3,3,y,-5,5,Material.STONE);
        }
        if (kind.equals("HILL")) {
            for (int x=-6; x<=8; x++) for(int k=-6;k<=6;k++)
                if (Math.abs(k)>=2 || x>3 || x < -1) block(x,0,k,Material.STONE);
        }
        if (kind.equals("HILLPATH")) fill(4,4,0,-7,7,Material.STONE);
        if (kind.equals("HIGHREST")) fill(2,3,0,-1,1,Material.STONE);
    }

    private boolean heldExit() {
        return kind.equals("CAGEDPUSH") || kind.equals("OPENBOXPUSH") || kind.equals("TWICEBOXPUSH");
    }

    @Override void spawn() throws Exception {
        owner = bay() ? fake(0,1.5,-side*.5) : fake(0,heldExit() ? 1.5 : .5,kind.equals("SIDEDIG") ? 2 : 0);
        if (kind.equals("FOEPUSH")) {
            owner.place(.5,Y,z+3.5,true);
            miner=fake(1,.5,0);
        }
        if (naturalDig()) {
            miner = kind.startsWith("OTHER") ? fake(1,2.5,2) : owner;
            miner.bukkit.getInventory().setItemInMainHand(ItemStack.of(
                kind.equals("FASTMINEDIG") ? Material.IRON_PICKAXE : Material.WOODEN_PICKAXE));
        }
        wolf = pet(trip ? 1.5 : kind.equals("OFFSETBOXPUSH") ? 2.16+.10*(run%6) : 2.5, 0);
        pack.add(wolf);
        if (passage && !Set.of("PASS","SHUTDOOR").contains(kind) || kind.equals("PACKTRIP")) {
            pack.add(pet(1.1,kind.equals("TURNPASS") ? 2*side : .35*side));
            pack.add(pet(-1.8,-1.3*side));
        }
        if (trip) owner.bukkit.getInventory().setChestplate(new ItemStack(Material.ELYTRA));
        for (Wolf member:pack) {
            member.setAware(false);
            times.add(-1);
        }
        if (bay()) wolf.setHealth(8);
        if (kind.equals("SITALCOVE")) wolf.setSitting(true);
        if (kind.equals("HIGHREST")) wolf.teleport(at(2.5,1,0));
        if (Set.of("SITPUSH","CARTSIT","CARTSTAND","SEATDIG","SEATEDGEPUSH","SEATCORNERPUSH","SEATLAVAPUSH").contains(kind)) wolf.setSitting(true);
    }

    private boolean naturalDig() {
        return Set.of("REALDIG","OTHERDIG","OTHERTAPDIG","FASTMINEDIG","STOPDIG","CANCELDIG",
            "REALSLABDIG","LAVADIG").contains(kind);
    }

    // Use the same game mode action as a survival client. Observe the genuine
    // Paper damage, progress, abort and break events, including another miner.
    private void mine(int t) {
        if (miner!=owner) miner.tick();
        var b=world.getBlockAt(2,Y-1,z);
        miner.look(b.getLocation().add(.5,.8,.5));
        Action action=null;
        if (t==4) action=Action.START_DESTROY_BLOCK;
        if (t==5 && (kind.equals("OTHERTAPDIG") || kind.equals("STOPDIG"))) action=Action.ABORT_DESTROY_BLOCK;
        if (!kind.equals("STOPDIG") && !kind.equals("OTHERTAPDIG") && !kind.equals("CANCELDIG")
                && t==(kind.equals("FASTMINEDIG")?12:29)) action=Action.STOP_DESTROY_BLOCK;
        if (action!=null) miner.nms.gameMode.handleBlockBreakAction(new BlockPos(2,Y-1,z), action,
            Direction.UP, world.getMaxHeight(), t);
        if (b.getType().isAir() && dug==0) {
            dug=1;
            brokenAt=t;
            overWhenBroken=zone.overlaps(wolf.getBoundingBox())?1:0;
        }
    }

    void start(org.bukkit.event.block.BlockDamageEvent e) {
        if (miner==null || e.getPlayer()!=miner.bukkit || e.getBlock().getX()!=2) return;
        starts++;
        if (kind.equals("CANCELDIG")) e.setCancelled(true);
    }
    void crack() { cracks++; }
    void abort() { aborts++; }
    @Override void close() {
        if (miner!=null && miner!=owner) miner.leave();
        super.close();
    }

    private boolean walkDoor() { return Set.of("WALKPASS","BENDPASS","SHORTPASS","CLOSEPASS","RUSHDOORPASS","MONSTERPASS").contains(kind); }

    @Override int length() {
        if (trip) return kind.equals("EMBERTRIP") ? 355 : 215;
        if (kind.equals("ROAM") || kind.equals("HILL")) return 580;
        if (kind.equals("SHUTDOOR")) return 56;
        if (kind.equals("BENDPASS") && Boolean.getBoolean("extended.door")) return 220;
        if (cart) return 52;
        if (kind.equals("SEATDIG")) return 95;
        if (push || dig) return 46;
        return 110;
    }

    @Override void play(int t) {
        if (t==1) {
            for (Wolf member:pack) member.setAware(true);
            start = wolf.getLocation();
            if (bay()) {
                hunter=world.spawn(at(-.5,0,0),org.bukkit.entity.Husk.class,m->{
                    m.setAdult();
                    m.getEquipment().clear();
                    if (!kind.endsWith("CHASE"))
                        m.getAttribute(org.bukkit.attribute.Attribute.MOVEMENT_SPEED).setBaseValue(0);
                });
                actors.add(hunter);
                hunter.setTarget(wolf);
                wolf.damage(1,hunter);
            }
            zone = new BoundingBox(2,Y-1,z,3,Y+1,z+1);
            if (passage && !walkDoor()) owner.place(kind.equals("NEARPASS") ? 6.7 : 12.5,Y,z+.5,true);
        }
        if (trip) {
            int lift=kind.equals("WALKTRIP") ? 26 : 1;
            if (t<lift) {
                owner.place(10.5,Y,z+.5,true);
                return;
            }
            if (t==lift) atLift=wolf.getX();
            boolean glide = t<landing-19 && !(kind.equals("SKIPTRIP") && t>=70 && t<80);
            boolean low = Set.of("GUARDTRIP","LOCALTRIP","DANGERTRIP","LOWTRIP","HITTRIP","SWOOPTRIP").contains(kind);
            double height = (low ? 1.4 : 12) * Math.min(1,Math.max(0,(landing-t)/20.0));
            double x = switch(kind) {
                case "WALKTRIP" -> 10.5 + (t-lift)*.32;
                case "SWOOPTRIP" -> 1.5+Math.min(50,t)*.32;
                case "HOVERTRIP" -> 26.5;
                default -> 1.5+t*.32;
            };
            owner.place(Math.min(38.5,x),Y+height,z+.5,t>=landing);
            owner.bukkit.setGliding(glide);
            if (glide && !owner.bukkit.isGliding()) throw new IllegalStateException("No glide");
            if ((kind.equals("HITTRIP") || kind.equals("SWOOPTRIP")) && t==42) {
                hunter=world.spawn(at(17,0,0),org.bukkit.entity.Husk.class);
                hunter.getAttribute(org.bukkit.attribute.Attribute.MOVEMENT_SPEED).setBaseValue(0);
                actors.add(hunter);
                hunter.setTarget(owner.bukkit);
                owner.bukkit.damage(3,hunter);
            }
            if (kind.equals("EMBERTRIP") && t==10) wolf.setFireTicks(160);
            if ((kind.equals("LOCALTRIP") || kind.equals("DANGERTRIP") || kind.equals("GUARDTRIP")) && t==12) {
                hunter=world.spawn(at(kind.equals("GUARDTRIP")?3.25:kind.equals("LOCALTRIP")?7.0:12.5,0,0),org.bukkit.entity.Husk.class);
                hunter.getAttribute(org.bukkit.attribute.Attribute.MOVEMENT_SPEED).setBaseValue(0);
                actors.add(hunter);
                hunter.setTarget(owner.bukkit);
                owner.bukkit.damage(2,hunter);
            }
            if (hunter!=null && t==105) hunter.remove();
            if (t<landing) {
                beforeLand=Math.max(beforeLand,wolf.getX()-atLift);
                if (pack.stream().anyMatch(w -> w.getTarget()!=null)) flyingTarget++;
                if (t>lift+3 && pack.stream().anyMatch(w -> w.getPathfinder().hasPath())) flightPath++;
                if (pack.stream().anyMatch(w -> w.getX()>atLift+5)) detached++;
            } else if (reached<0 && pack.stream().allMatch(w -> w.getLocation().distanceSquared(owner.bukkit.getLocation())<25)) reached=t;
        }
        if (cart) {
            if (t==4) {
                ride=world.spawn(at(2.5,0,-3*side),RideableMinecart.class);
                actors.add(ride);
                if (kind.equals("CARTROLL")) ride.setVelocity(new Vector(0,0,.38*side));
                else ride.addPassenger(wolf);
            }
            if (t==19 && kind.equals("CARTSTAND")) wolf.setSitting(false);
            if (wolf.getVehicle()==ride && ride!=null) { boards=1; aboard++; }
            else if (aboard>0 && out==0) out=t;
        }
        if (kind.equals("REOPEN") && t==14 || walkDoor() && t==12) { door(true); opened=t; }
        if (walkDoor()) {
            double end=kind.equals("SHORTPASS")?6.15:kind.equals("BENDPASS")?6.6:12.5;
            double dz=kind.equals("BENDPASS")? Math.min(3.5,Math.max(0,t-32)*.19)*side : 0;
            owner.place(Math.min(end,.5+t*(kind.equals("RUSHDOORPASS")?.28:.19)),Y,z+.5+dz,true);
            if (kind.equals("MONSTERPASS") && t==33) {
                var mob=world.spawn(at(12.5,0,0),org.bukkit.entity.Husk.class);
                actors.add(mob);
                mob.setTarget(owner.bukkit);
            }
            if (kind.equals("CLOSEPASS") && t==31) door(false);
        }
        if (passage) {
            if (Boolean.getBoolean("trace") && t%4==0 && cross<pack.size())
                app.getLogger().info("POS " + kind + " " + run + " " + t + " " + f(owner.bukkit.getX()) + " " +
                    pack.stream().map(w -> f(w.getX()) + "/" + f(w.getZ()-z-.5) + "/" + (w.getPathfinder().hasPath()?1:0)).toList());
            for (int i=0;i<pack.size();i++) if (times.get(i)<0 && pack.get(i).getX()>5.3) {
                times.set(i,t);
                cross++;
                if ((walkDoor() || kind.equals("REOPEN") || kind.equals("SHUTDOOR")) && opened<0) early++;
                if (reached<0) reached=t;
                gap=t-reached;
            }
        }
        if (t==18 && heldExit() && !kind.equals("CAGEDPUSH")) owner.place(.5,Y,z+.5,true);
        if (t==4 && push || t==15 && kind.equals("TWICEBOXPUSH")) {
            Fake hitter = kind.equals("FOEPUSH") ? miner : owner;
            hitter.look(wolf.getEyeLocation());
            if (kind.equals("SNEAKPUSH")) owner.bukkit.setSneaking(true);
            Vector before = wolf.getVelocity();
            hitter.bukkit.attack(wolf);
            pushed |= wolf.getVelocity().subtract(before).length()>.05;
        }
        if (naturalDig()) mine(t);
        if (dig && !naturalDig() && t>=4 && t<=18) {
            var b=world.getBlockAt(2,Y-1,z);
            owner.look(b.getLocation().add(.5,.85,.5));
            if (t==4) {
                new BlockDamageEvent(owner.bukkit,b,BlockFace.UP,new ItemStack(Material.IRON_PICKAXE),false).callEvent();
                if (kind.equals("ABORTDIG"))
                    new BlockDamageAbortEvent(owner.bukkit,b,new ItemStack(Material.IRON_PICKAXE)).callEvent();
            }
        }
        if (kind.endsWith("PATH") && t==4) {
            if (!wolf.getPathfinder().moveTo(at(6.5,0,0),1)) blockedPath++;
        }
        if (push && Boolean.getBoolean("trace") && t>=4 && (t<19 || t%4==0)) {
            app.getLogger().info("NUDGE "+kind+" "+run+" "+t+" "+f(wolf.getX())+" "+f(wolf.getZ()-z-.5)
                +" "+f(owner.bukkit.getX())+" "+f(wolf.getVelocity().getX())+" "+wolf.getPathfinder().hasPath());
        }
        if (push || dig) {
            boolean vacated = !zone.overlaps(wolf.getBoundingBox());
            if (t>4 && clearCell<0 && vacated) clearCell=t;
            boolean free = vacated && (!push || kind.equals("TUNNELPUSH") || kind.equals("BOXPUSH")
                || kind.equals("TRAPPEDPUSH") || Math.abs(wolf.getZ()-z-.5)>.72);
            if (t>4 && clear<0 && free) clear=t;
            if (clear>=0 && !free) back++;
        }
        if (wolf.isOnGround() && wolf.getY()>Y+.6) high++;
        if (bay() && wolf.isValid()) {
            double across=(wolf.getZ()-z-.5)*side;
            double edge = kind.startsWith("BAYROOM") ? 3-Math.abs(across) : Math.abs(across);
            if (wolf.getX()<=endWall() && wolf.getX()>endWall()-1.03 && Math.abs(across)<7) {
                pushedAgainst++;
                if (edge<.66) corner++;
            }
            if (wolf.getX()<=endWall() && wolf.getX()>endWall()-1.55 && edge<1.10) trapped++;
            closest=Math.min(closest,hunter.getLocation().distance(wolf.getLocation()));
            if (t<65 && hunter.isValid() && hunter.getTarget()!=wolf && wolf.isValid()) hunter.setTarget(wolf);
        }
        if (kind.endsWith("ALCOVE") && wolf.getX()>1.85 && Math.abs(wolf.getZ()-z-.5)<.85) corner++;
        if (kind.endsWith("ALCOVE") && reached<0 && wolf.getX()<1.4) reached=t;
        if (kind.endsWith("PATH") && reached<0 && wolf.getX()>5.4) reached=t;
        aside = Math.max(aside, Math.abs(wolf.getZ()-z-.5));
        moved = Math.max(moved, start.distance(wolf.getLocation()));
        if (t==length()) {
            guard=wolf.isSitting()?1:0;
            if (passage && Boolean.getBoolean("trace") && (cross<pack.size() || passagesByPort>0))
                app.getLogger().info("DOOR " + kind + " " + run + " " + pack.stream().map(w ->
                    f(w.getX()) + "/" + f(w.getZ()-z-.5) + "/" + w.getPathfinder().hasPath()).toList());
        }
    }

    void crossingPort(org.bukkit.entity.Entity e,Location end) {
        if (passage && pack.contains(e) && end!=null && end.getX()>=5.0 && e.getX()<5.0) passagesByPort++;
    }
    @Override void port(Location end,int t) {
        if (trip && t<landing) unsafe++;
        super.port(end,t);
    }
}
