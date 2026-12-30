package probe;

import java.util.Set;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.type.Door;
import org.bukkit.block.data.type.Snow;
import org.bukkit.block.data.type.TrapDoor;
import org.bukkit.entity.Husk;
import org.bukkit.entity.Wolf;
import static probe.FieldProbe.Y;
import static org.bukkit.Material.*;

/** Same eastbound 12-block course except for the middle. Never push the wolf. */
final class RoughLane extends FieldProbe.Lane {
    static final Set<String> SCENES = Set.of(
        "LEVEL", "TREADS", "STEEPS", "ROLLING", "LAYERED", "SHALLOWSLAB",
        "HATCHES", "PANELS", "GATEHOUSE", "SALOON", "LOCKEDLEAF",
        "RODROW", "RODBAR", "SPIRES", "CAVEROAD", "DINNER", "CRAGS",
        "COALS", "HOTPAIR", "EMBER", "CAMP", "BRAMBLE", "HOTROOF", "WEAKPAWS",
        "LOWEMBER", "LOWCOAL", "SLOWCOAL", "FIRELINE", "LAVASLOT", "HOTWIDE",
        "BURNWALL", "HOTTURN", "DROPSILL", "HOTCHASE", "SLOPECHASE", "COALCHANGE",
        "SHORTPAD", "COALSHUT", "MIXTRAIL",
        "ANGLEDPAIR", "ANGLEDHATCH", "ANGLEDPEAK", "SKIRT", "MOVETRAIL",
        "PACKCOAL", "PACKCRAGS", "PACKHATCH", "LOWSOUL", "SOULFLAME", "FROSTED",
        "SHORTPOST", "TIGHTROD", "RODGATE", "SOULPIT", "DOORSLAM", "DANGLING",
        "SPILLPAD", "COLLAPSEPAD", "COLDPAWS",
        "SNOWPAD", "SNOWPAIR", "SNOWDEEP", "SNOWLEVEL", "ICICLE", "LOWICICLE",
        "BERRYROOF", "LOWCANYON", "COALROSE", "WOUNDED", "RESERVE", "NARROWPAIR",
        "COALPOOL", "LOWBERRY", "CROOKED", "HALFDOOR", "LOWPANEL",
        "ROADPLAIN", "ROADRIDGE", "ROADHATCH", "ROADDOORS", "ROADCOAL", "ROADROCK", "ROADMIX", "ROADTURN",
        "ROADBUMPS", "ROADHILL", "ROADWAVE", "ROADCLIFF");
    final java.util.List<Wolf> mates = new java.util.ArrayList<>();
    final java.util.Set<Wolf> ported = new java.util.HashSet<>(), finished = new java.util.HashSet<>();
    private int lastMate = -1, allyFalls, allyBurns, hazardHits;
    private double allyDamage;
    private final int sign;
    private int height, over, onHot, side, back, edits, turned, returned = -1;
    private double lastX, lateral;
    private boolean armed;
    private static final boolean WINDOW = Boolean.getBoolean("chase.window");
    private int firstHurt = -1, firstOwnerHurt = -1, hits140, hits60, hits90;
    private final boolean road;
    private int slow, longest, consecutive;
    private double startX;

    RoughLane(FieldProbe app, String kind, int index) {
        super(app,kind,index);
        sign = (run & 1) == 0 ? 1 : -1;
        road = kind.startsWith("ROAD");
    }

    @Override int length() { return WINDOW || road ? 240 : 140; }

    private void row(int x, int h, Material type) { fill(x,x,h,-6,6,type); }

    private void stair(int x, int h, BlockFace face) {
        var data = (Directional)STONE_STAIRS.createBlockData();
        data.setFacing(face);
        for (int i=-6; i<=6; i++) world.getBlockAt(x,Y+h,z+i).setBlockData(data,false);
    }

    private void door(int x, int k, boolean open) {
        for (int h=0; h<=2; h++) row(x,h,STONE);
        var d = (Door)OAK_DOOR.createBlockData();
        d.setFacing(BlockFace.EAST);
        d.setOpen(open);
        d.setHinge(sign>0 ? Door.Hinge.LEFT : Door.Hinge.RIGHT);
        for (var half : Bisected.Half.values()) {
            d.setHalf(half);
            world.getBlockAt(x,Y+(half == Bisected.Half.TOP ? 1 : 0),z+k).setBlockData(d,false);
        }
    }

    private void hatch(int x, boolean top, boolean upright) {
        var b = (TrapDoor)OAK_TRAPDOOR.createBlockData();
        b.setHalf(top ? Bisected.Half.TOP : Bisected.Half.BOTTOM);
        b.setFacing(x%2==0 ? BlockFace.EAST : BlockFace.WEST);
        b.setOpen(upright);
        for (int i=-6; i<=6; i++) world.getBlockAt(x,Y,z+i).setBlockData(b,false);
    }

    private void rod(int x, int h, boolean vertical) {
        var b = (Directional)END_ROD.createBlockData();
        b.setFacing(vertical ? BlockFace.UP : BlockFace.NORTH);
        for (int i=-6; i<=6; i++) world.getBlockAt(x,Y+h,z+i).setBlockData(b,false);
    }

    private void spike(int x, int h) {
        var b = POINTED_DRIPSTONE.createBlockData("[vertical_direction=up,thickness=tip]");
        for (int i=-6; i<=6; i++) world.getBlockAt(x,Y+h,z+i).setBlockData(b,false);
    }

    private void ridge() {
        stair(2,0,BlockFace.EAST);
        fill(3,9,0,-6,6,STONE);
        stair(4,1,BlockFace.EAST);
        fill(5,7,1,-6,6,STONE);
        stair(8,1,BlockFace.WEST);
        stair(10,0,BlockFace.WEST);
    }

    @Override void build() {
        deck(-7,road ? 42 : 23,6);
        switch (kind) {
            case "ROADPLAIN" -> { }
            case "ROADBUMPS" -> {
                for (int x=4;x<30;x+=7) fill(x,x+2,0,-6,6,STONE);
            }
            case "ROADHILL", "ROADCLIFF" -> {
                int edge=kind.equals("ROADCLIFF") ? 1 : 6;
                if (edge==1) {
                    fill(3,28,-1,-6,-2,AIR);
                    fill(3,28,-1,2,6,AIR);
                }
                for (int h=0;h<4;h++) fill(4+h*3,27-h*3,h,-edge,edge,STONE);
            }
            case "ROADWAVE" -> {
                // Shift the crests between lanes independently of the moving owner's turns.
                for (int x=3;x<=30;x++) for (int k=-6;k<=6;k++) {
                    double crest=1.25+.84*Math.sin(.64*x+.43*k+run*.71)+.48*Math.cos(.35*x-k*.7);
                    int depth=(int)Math.round(crest*Math.min(1,Math.min(x-2,31-x)*.35));
                    for (int h=0;h<depth;h++) block(x,h,k,STONE);
                }
            }
            case "ROADRIDGE" -> {
                for (int x : new int[]{2,12,22}) {
                    stair(x,0,BlockFace.EAST);
                    fill(x+1,x+7,0,-6,6,STONE);
                    stair(x+2,1,BlockFace.EAST);
                    fill(x+3,x+5,1,-6,6,STONE);
                    stair(x+6,1,BlockFace.WEST);
                    stair(x+8,0,BlockFace.WEST);
                }
            }
            case "ROADHATCH" -> {
                for (int i=0;i<9;i++) hatch(3+i*3,i%3==1,i%3==2);
            }
            case "ROADDOORS" -> {
                for (int x=4; x<31; x+=5) door(x,(x%2==0 ? 1 : -1)*sign,true);
            }
            case "ROADCOAL" -> {
                for (int x=4;x<30;x+=5) fill(x,x+x%2,-1,-6,6,MAGMA_BLOCK);
            }
            case "ROADROCK" -> {
                for (int x=3;x<30;x+=6) { rod(x,0,false); spike(x+3,0); }
            }
            case "ROADMIX", "ROADTURN" -> {
                for (int x : new int[]{2,17}) {
                    hatch(x,false,false);
                    door(x+3,0,true);
                    row(x+6,-1,MAGMA_BLOCK);
                    rod(x+9,0,false);
                    spike(x+12,0);
                }
            }
            case "LEVEL" -> { }
            case "TREADS" -> {
                for (int i=0; i<4; i++) {
                    stair(3+i,i,BlockFace.EAST);
                    fill(4+i,23,i,-6,6,STONE);
                }
                height=4;
            }
            case "STEEPS" -> {
                for (int i=0; i<4; i++) fill(3+i*2,23,i,-6,6,STONE);
                height=4;
            }
            case "ROLLING" -> ridge();
            case "LAYERED" -> {
                for (int x=2; x<=10; x++) {
                    var b = (Snow)SNOW.createBlockData();
                    b.setLayers(2+Math.floorMod(3*x,7));
                    for (int i=-6; i<=6; i++) world.getBlockAt(x,Y,z+i).setBlockData(b,false);
                }
            }
            case "SHALLOWSLAB" -> {
                row(2,0,WHITE_CARPET); row(3,0,STONE_SLAB);
                row(4,0,DIRT_PATH); row(5,0,SOUL_SAND);
                row(6,0,MUD); row(7,0,FARMLAND);
                row(8,0,STONE_SLAB); row(9,0,WHITE_CARPET);
            }
            case "HATCHES", "PANELS", "ANGLEDHATCH", "PACKHATCH" -> {
                for (int x : new int[]{3,6,9}) hatch(x,x==6,!kind.equals("HATCHES"));
            }
            case "GATEHOUSE", "SALOON", "LOCKEDLEAF" -> {
                int offset = kind.equals("SALOON") ? sign : 0;
                door(4,offset,!kind.equals("LOCKEDLEAF")); door(9,-offset,true);
            }
            case "RODROW", "RODBAR" -> {
                for (int x : new int[]{3,6,9}) rod(x,0,kind.equals("RODROW"));
            }
            case "SPIRES" -> { for (int x : new int[]{3,6,9}) spike(x,0); }
            case "CAVEROAD" -> { spike(3,0); rod(6,0,false); hatch(9,false,true); }
            case "DINNER" -> { row(3,0,CHEST); row(6,0,CAULDRON); row(9,0,CAKE); }
            case "CRAGS", "SLOPECHASE", "PACKCRAGS", "ANGLEDPEAK" -> { ridge(); rod(3,1,false); spike(6,2); row(9,1,WHITE_CARPET); }
            case "MIXTRAIL", "MOVETRAIL" -> {
                hatch(2,false,false); door(4,0,true); row(6,-1,MAGMA_BLOCK);
                rod(8,0,false); spike(10,0);
            }
            case "DROPSILL" -> {
                row(4,0,STONE_SLAB);
                row(5,-1,AIR); row(6,-1,AIR); stair(7,0,BlockFace.EAST); fill(8,23,0,-6,6,STONE);
                height=1;
            }
            case "EMBER" -> fill(5,5,-1,-1,1,MAGMA_BLOCK);
            case "COALS", "HOTTURN", "HOTCHASE", "COALCHANGE", "COALSHUT", "COLDPAWS",
                    "SPILLPAD", "COLLAPSEPAD", "PACKCOAL" -> row(5,-1,MAGMA_BLOCK);
            case "HOTPAIR", "ANGLEDPAIR" -> fill(5,6,-1,-6,6,MAGMA_BLOCK);
            case "SKIRT" -> { row(5,0,STONE_SLAB); row(6,0,DIRT_PATH); hatch(8,false,true); spike(11,0); }
            case "LOWSOUL" -> { fill(3,9,1,-6,6,STONE); row(5,0,SOUL_CAMPFIRE); }
            case "SOULFLAME" -> row(5,0,SOUL_CAMPFIRE);
            case "FROSTED" -> { row(5,-1,POWDER_SNOW); row(5,0,POWDER_SNOW); }
            case "SNOWPAD", "SNOWPAIR", "SNOWDEEP", "SNOWLEVEL" -> {
                int top = kind.equals("SNOWLEVEL") ? -1 : 0;
                int depth = kind.equals("SNOWDEEP") ? 3 : kind.equals("SNOWPAIR") ? 2 : 1;
                row(5,top-depth,STONE);
                for (int i=0; i<depth; i++) row(5,top-i,POWDER_SNOW);
            }
            case "SHORTPOST" -> { row(5,0,COBBLESTONE_WALL); hatch(8,false,true); }
            case "DANGLING", "ICICLE", "LOWICICLE" -> {
                int tip=kind.equals("LOWICICLE") ? 1 : 2;
                if (kind.equals("DANGLING")) row(5,-1,MAGMA_BLOCK);
                else row(5,0,SOUL_CAMPFIRE);
                row(5,tip+1,STONE);
                var b=POINTED_DRIPSTONE.createBlockData("[vertical_direction=down,thickness=tip]");
                for (int k=-6;k<=6;k++) world.getBlockAt(5,Y+tip,z+k).setBlockData(b,false);
            }
            case "TIGHTROD", "RODGATE" -> {
                rod(5,0,true);
                if (kind.equals("TIGHTROD")) for (int h=0;h<=2;h++) {
                    fill(1,10,h,-6,-1,STONE); fill(1,10,h,1,6,STONE);
                } else door(8,0,true);
            }
            case "SOULPIT" -> { row(5,-1,MAGMA_BLOCK); row(6,0,SOUL_FIRE); }
            case "DOORSLAM" -> { hatch(2,false,false); door(5,0,true); }
            case "HOTWIDE" -> fill(4,10,-1,-6,6,MAGMA_BLOCK);
            case "CAMP" -> row(5,0,CAMPFIRE);
            case "BRAMBLE", "BERRYROOF", "LOWBERRY" -> {
                if (!kind.equals("BRAMBLE")) fill(3,9,1,-6,6,STONE);
                var bush=SWEET_BERRY_BUSH.createBlockData("[age=3]");
                for (int i=5;i<=(kind.equals("LOWBERRY") ? 6 : 5);i++) {
                    row(i,-1,DIRT);
                    for (int k=-6;k<=6;k++) world.getBlockAt(i,Y,z+k).setBlockData(bush,false);
                }
            }
            case "CROOKED" -> {
                hatch(3,false,false); door(5,sign,true); spike(8,0); rod(11,0,false);
            }
            case "HALFDOOR" -> {
                row(3,0,STONE_SLAB); door(5,0,true); row(7,0,STONE_SLAB);
                hatch(9,false,true);
            }
            case "LOWPANEL" -> { fill(3,9,1,-6,6,STONE); hatch(5,false,true); }
            case "LOWCANYON", "NARROWPAIR", "WOUNDED", "RESERVE", "COALROSE", "COALPOOL" -> {
                fill(3,9,1,-6,6,STONE);
                if (kind.equals("LOWCANYON") || kind.equals("NARROWPAIR")) {
                    for (int h=0;h<3;h++) {
                        fill(1,11,h,-1,-1,STONE); fill(1,11,h,1,1,STONE);
                    }
                    fill(5,kind.equals("NARROWPAIR") ? 6 : 5,-1,0,0,MAGMA_BLOCK);
                } else row(5,-1,MAGMA_BLOCK);
                if (kind.equals("COALROSE")) { row(6,-1,DIRT); row(6,0,WITHER_ROSE); }
                if (kind.equals("COALPOOL")) { row(6,-2,STONE); row(6,-1,LAVA); }
            }
            case "FIRELINE" -> row(5,0,FIRE);
            case "LAVASLOT" -> { row(5,-2,STONE); row(5,-1,LAVA); }
            case "BURNWALL" -> { row(5,0,SOUL_FIRE); row(6,0,SOUL_FIRE); }
            case "HOTROOF", "WEAKPAWS", "LOWCOAL", "LOWEMBER", "SLOWCOAL" -> {
                fill(3,9,1,-6,6,STONE);
                if (kind.equals("LOWEMBER")) fill(5,5,-1,-1,1,MAGMA_BLOCK);
                else fill(5,kind.equals("SLOWCOAL") ? 7 : kind.equals("LOWCOAL") ? 6 : 5,-1,-6,6,MAGMA_BLOCK);
            }
            case "SHORTPAD" -> { row(5,-1,MAGMA_BLOCK); fill(7,10,-1,-6,6,AIR); }
            default -> throw new IllegalArgumentException(kind);
        }
    }

    @Override void spawn() throws Exception {
        owner = fake(0,1.5,0);
        wolf = pet(.38+(run%7)*.035,((run*7%11)-5)*.065*sign);
        wolf.setAware(false);
        if (kind.equals("WEAKPAWS") || kind.equals("COLDPAWS")) wolf.setHealth(7);
        if (kind.equals("WOUNDED")) wolf.setHealth(17);
        if (kind.equals("RESERVE")) wolf.setHealth(18);
        if (kind.startsWith("PACK")) for (int i : new int[]{-1,1}) {
            Wolf mate=pet(.38,i*1.45);
            mate.setAware(false);
            mates.add(mate);
        }
    }

    @Override void play(int t) {
        if (t==1) {
            wolf.setAware(true);
            for (Wolf mate : mates) mate.setAware(true);
            lastX=wolf.getX();
            startX=lastX;
            boolean chase=kind.endsWith("CHASE");
            if (!road) owner.place(chase ? 15.5 : 17.5,Y+height,z+.5+(kind.startsWith("ANGLED") ? 4.8*sign : 0),true);
            if (chase) {
                Husk foe = EntryTrace.spawn(world,at(18.5,height,0),Husk.class,run,0,h -> {
                    h.getAttribute(Attribute.MOVEMENT_SPEED).setBaseValue(0);
                    h.getAttribute(Attribute.FOLLOW_RANGE).setBaseValue(40);
                    h.setAdult();
                    h.getEquipment().clear();
                    h.setPersistent(true);
                });
                EntryTrace.mount(foe);
                if (WINDOW && foe.getLocation().distanceSquared(at(18.5,height,0))>.000001)
                    throw new IllegalStateException("Unexpected husk placement");
                actors.add(foe);
                foe.setTarget(owner.bukkit);
            }
        }
        if (kind.equals("MOVETRAIL")) owner.place(Math.min(21,13+t*.18),Y,z+.5+1.2*sign*Math.sin(t*.08),true);
        if (road) {
            // A moving target, not a simulated client. Follow the tops of the actual blocks.
            double x=Math.min(39.5,13.5+t*.24);
            double k=kind.equals("ROADTURN") || kind.equals("ROADWAVE") ? 1.65*sign*Math.sin((x-20.5)*.25)
                : kind.equals("ROADCLIFF") ? .75*sign*Math.sin(x*.39)
                : kind.equals("ROADDOORS") ? sign*Math.cos((x-4.5)*Math.PI/5) : 0;
            double top=0;
            int ceiling=kind.equals("ROADHILL") || kind.equals("ROADCLIFF") || kind.equals("ROADWAVE") ? 4 : 2;
            for (int h=0;h<ceiling;h++) {
                var b=world.getBlockAt((int)x,Y+h,(int)Math.floor(z+.5+k));
                if (b.getType()!=OAK_DOOR && !b.isPassable()) top=Math.max(top,b.getBoundingBox().getMaxY()-Y);
            }
            owner.place(x,Y+top,z+.5+k,true);
        }
        if (kind.equals("DOORSLAM") && t==10) { door(5,0,false); edits++; }
        if (!armed && wolf.getX()>2.5 && wolf.getX()<5 && !wolf.isOnGround() && wolf.getY()>Y+.3) {
            armed=true;
            if (kind.equals("COALCHANGE")) { fill(6,7,0,-1,1,FIRE); edits++; }
            if (kind.equals("COALSHUT")) { for (int h=0;h<=2;h++) fill(6,7,h,-1,1,STONE); edits++; }
            if (kind.equals("SPILLPAD")) { world.getBlockAt(7,Y,z).setType(LAVA,true); edits++; }
            if (kind.equals("COLLAPSEPAD")) { fill(6,8,-1,-1,1,AIR); edits++; }
        }
        if (kind.equals("HOTTURN") && turned==0 && (armed || t==25)) {
            turned=t;
            owner.place(-5.5,Y,z+.5,true);
        }
    }

    @Override void sample(int t) {
        super.sample(t);
        for (Wolf mate : mates) if (mate.isValid()) {
            if (mate.getY()<Y-3) allyFalls++;
            if (mate.isInLava() || mate.getFireTicks()>0) allyBurns++;
            if (mate.isOnGround() && !ported.contains(mate) && mate.getX()>=12 && mate.getY()>=Y-.01
                    && finished.add(mate)) lastMate=t;
        }
        if (traced() && wolf.isValid() && reached<0) debug(t);
        if (!wolf.isValid() || ports!=0 || reached>0 || returned>0) return;
        double x=wolf.getX(), delta=x-lastX;
        if (road && t>4) {
            if (delta<.08) {
                slow++;
                longest=Math.max(longest,++consecutive);
            } else consecutive=0;
        }
        if (t>4 && ground && Math.abs(delta)<.02) blocked++;
        if (delta<-.04) back++;
        lastX=x;
        double d=Math.abs(wolf.getZ()-z-.5);
        lateral=Math.max(lateral,d);
        if (x>=5 && x<6) {
            if (d>=1.5) side++;
            if (!ground && wolf.getY()>Y+.1) over++;
            if (ground && wolf.getLocation().subtract(0,.01,0).getBlock().getType()==MAGMA_BLOCK) onHot++;
        }
        if (turned>0 && ground && x<-.45) returned=t;
        if (ground && x>=(road ? 32 : 12) && wolf.getY()>=Y+height-.01) reached=t;
    }

    private static Object field(Object instance,String name) throws ReflectiveOperationException {
        var f=instance.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(instance);
    }

    @Override void hurt(org.bukkit.event.entity.EntityDamageEvent e,int t) {
        super.hurt(e,t);
        // Count from the start through two matched windows. An early hit before the first
        // bite must not disappear when comparing earlier and later arrivals.
        if (WINDOW && e.getEntity()==wolf) {
            if (firstHurt<0) firstHurt=t;
            if (t<=140) hits140++;
            if (firstBite<0 || t<firstBite+60) hits60++;
            if (firstBite<0 || t<firstBite+90) hits90++;
        }
        if (WINDOW && e.getEntity()==owner.bukkit && firstOwnerHurt<0) firstOwnerHurt=t;
        if (mates.contains(e.getEntity())) allyDamage+=e.getFinalDamage();
        if (e.getEntity()==wolf || mates.contains(e.getEntity())) switch (e.getCause()) {
            case FIRE, FIRE_TICK, LAVA, HOT_FLOOR, CONTACT, FALL, FREEZE, WITHER -> hazardHits++;
            default -> { }
        }
        if (Boolean.getBoolean("trace") && index==0 && e.getEntity()==wolf)
            app.getLogger().info("STING "+kind+" "+t+" "+e.getCause()+" "+e.getDamageSource().getDamageType()
                +" "+e.getFinalDamage()+" x"+f(wolf.getX())+" y"+f(wolf.getY()-Y));
    }

    private void debug(int t) {
        var names=org.bukkit.Bukkit.getMobGoals().getRunningGoals(wolf,com.destroystokyo.paper.entity.ai.GoalType.MOVE)
            .stream().map(g->g.getKey().getNamespacedKey().getKey()).sorted().toList();
        String note="";
        try {
            var plugin=org.bukkit.Bukkit.getPluginManager().getPlugin("TrailFang");
            var pet=((java.util.Map<?,?>)field(plugin,"pets")).get(wolf.getUniqueId());
            if (pet!=null) {
                var goal=field(pet,"goal");
                var trek=field(pet,"trek");
                note=" now="+field(plugin,"time")+" trek="+field(trek,"at")+" route="+field(field(goal,"route"),"issued");
                var run=field(goal,"surface");
                var warm=field(goal,"crossing");
                var motion=field(pet,"motion");
                note+=" step="+field(run,"stride")+" arm="+field(warm,"armed")
                    +" hurt="+field(warm,"hit")+" escape="+(field(pet,"escape")!=null)
                    +" cool="+field(motion,"cooldown")+" next="+field(motion,"nextCross");
            }
        } catch (ReflectiveOperationException ignored) { } // Older builds have no surface controller.
        app.getLogger().info("CONTROL "+kind+" "+t+" "+names+note);
    }

    @Override String header() {
        return HEADER+",over,onHot,side,back,offset,edits,turned,returned,hazardHits,mates,packPassed,lastMate,packPorts,allyFalls,allyBurns,allyDamage"
            +(WINDOW ? ",firstHurt,firstOwnerHurt,hits140,hits60,hits90" : "")
            +(road ? ",originX,slow,longest" : "");
    }

    @Override String row() {
        return super.row()+","+over+","+onHot+","+side+","+back+","+f(lateral)+","+edits+","+turned+","+returned
            +","+hazardHits+","+mates.size()+","+finished.size()+","+lastMate+","+ported.size()+","+allyFalls+","+allyBurns+","+f(allyDamage)
            +(WINDOW ? ","+firstHurt+","+firstOwnerHurt+","+hits140+","+hits60+","+hits90 : "")
            +(road ? ","+f(startX)+","+slow+","+longest : "");
    }
}
