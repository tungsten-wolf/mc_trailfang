package probe;

import java.util.Set;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Husk;
import org.bukkit.entity.Wolf;
import static probe.FieldProbe.Y;

/** Real server movement. Only the owner and the terrain are scripted after the start. */
final class RouteLane extends FieldProbe.Lane {
    static final Set<String> SCENES = Set.of("FLATROAD", "BACKTRACK", "FORKPAD", "SIDELIP", "ROOFLIP",
        "DOGLEG", "RISER", "TURNPIER", "SIDEWALK", "TRENCH", "SWITCHBANK", "STONEPASS", "WINDING",
        "BARRICADE", "UNDERPASS", "BLINDEND", "BURNPIT", "RETURNING", "NOBRIDGE",
        "WIDEFIRE", "WIDELAVA", "WIDEBREAK", "WIDECLOSE", "WIDEFLARE", "WIDEPOUR",
        "WIDESPARK", "WIDEDRIP", "WIDECINDER", "WIDESTREAM",
        "WIDEIGNITE", "WIDEBUCKET", "FLOORCUT", "FLOORFIRE", "FLOORLAVA",
        "EDGESHORT", "EDGEDEEP", "EDGESIDE", "EDGELOW",
        "RIMUP", "RIMSHIFT", "RIMFIRE", "RIMLAVA", "RIMROOF", "RIMWIDE", "RIMBREAK", "RIMIGNITE", "RIMPOUR",
        "RIVERBED", "RIDGES", "FORKCHASE", "HUNTPIER", "WALKFORK", "FORKRETURN", "AIRRETURN",
        "MOVEBRIDGE", "PACKPIERS", "PACKTREK", "CURVEDBANK", "LOWGATE", "TIPTOE",
        "ALPINE", "QUARRY", "LAVAARCH", "FOUNDRY", "SPIRALHILL", "BURIED", "LOSTLIP", "CRUMBLE",
        "CLIFFTRAIL", "LANDSLIDE", "CANOPY", "LOWARCH", "OVERGAP", "LIPSTAIR",
        "BRANCHCUT", "SHIFTROOF", "SPLITRAMP", "NARROWLAVA", "TRAPPIER", "WALKAROUND",
        "NEWBRIDGE", "DOWSE", "UNSEAL", "LATEPIER", "HOTSWAP", "CARPET", "TWINLEVEL",
        "EAVES", "DEEPROOF", "RAISEDCOVER",
        "LIPWALL", "HIGHBANK", "LOWBANK", "BANKTURN", "SHORTBANK", "FIERYBANK", "CLOSEDBANK");
    final int sign;
    int height;
    double travel;
    int back, lastMove, targetTicks, turned, firstTarget = -1;
    int packArrival = -1, packFalls, packPorts, packBurns;
    int airTicks, release, changedZ, stationaryAir, longestAir;
    int landAt=-1;
    double landingHeight, landingSide, fallDamage;
    double editX, editZ;
    final java.util.List<Wolf> mates = new java.util.ArrayList<>();
    Husk enemy;
    Location before;

    RouteLane(FieldProbe app, String kind, int index) {
        super(app, kind, index);
        sign = (run & 1) == 0 ? 1 : -1;
    }

    @Override int length() { return 170; }

    private boolean later() { return kind.equals("WIDECINDER") || kind.equals("WIDESTREAM"); }
    private boolean corner() { return kind.equals("WIDESPARK") || kind.equals("WIDEDRIP") || later(); }
    private boolean downhill() { return kind.startsWith("EDGE"); }
    private boolean rising() { return kind.startsWith("RIM"); }
    private boolean changeRim() {
        return kind.equals("RIMBREAK") || kind.equals("RIMIGNITE") || kind.equals("RIMPOUR");
    }

    void strip(int from, int to, int y, int a, int b, Material type) {
        fill(from, to, y, Math.min(a*sign,b*sign), Math.max(a*sign,b*sign), type);
    }

    void pad(int from, int to, int a, int b) {
        strip(from, to, -1, a, b, Material.STONE);
    }

    void wall(int from, int to, int a, int b) {
        for (int y = 0; y < 3; y++) strip(from, to, y, a, b, Material.STONE);
    }

    // Procedural trials vary lateral separation, lip length, height and landing width independently.
    private void islands() {
        var random = new java.util.SplittableRandom(5081759L + run * 0x9e3779b97f4a7c15L);
        int dz = random.nextInt(-5,6);
        for (int i=0; i<2; i++) {
            int x = i == 0 ? 6 : 9;
            int hw = random.nextInt(2);
            int half = kind.equals("RIDGES") ? random.nextInt(-1,2) : 0;
            strip(x,x+1,half == 1 ? 0 : -1,dz-hw,dz+hw,half==0 ? Material.STONE : Material.STONE_SLAB);
            dz = Math.clamp(dz+random.nextInt(-2,3),-5,5);
        }
    }

    @Override void build() {
        deck(-7, 4, 5);
        if (rising()) {
            height=1;
            // The far bank is a block higher. Test a straight jump, a staggered
            // one, a burning shoulder and three courses the wolf must refuse.
            if (kind.equals("RIMSHIFT")) {
                strip(4,4,-1,-5,5,Material.AIR);
                pad(4,4,1,1);
                strip(8,8,0,2,2,Material.STONE);
                strip(9,22,0,-5,5,Material.STONE);
            } else if (kind.equals("RIMFIRE")) {
                deck(5,5,5);
                pad(6,6,3,5);
                strip(5,5,0,4,4,Material.FIRE);
                strip(9,9,0,3,5,Material.STONE);
                strip(10,22,0,-5,5,Material.STONE);
            } else {
                strip(kind.equals("RIMWIDE")?9:8,22,0,-5,5,Material.STONE);
                if (kind.equals("RIMLAVA")) strip(5,7,-2,-6,6,Material.LAVA);
                if (kind.equals("RIMROOF")) strip(6,7,2,-6,6,Material.STONE);
            }
            return;
        }
        if (downhill()) {
            height = kind.equals("EDGESHORT") ? -2 : -3;
            strip(8,22,height-1,-5,5,Material.STONE);
            if (kind.equals("EDGESIDE")) strip(8,11,height,2,4,Material.STONE);
            return;
        }
        deck(12, 22, 6);
        switch (kind) {
            case "FLATROAD", "RETURNING" -> deck(5, 11, 5);
            case "FLOORCUT", "FLOORFIRE", "FLOORLAVA" -> deck(5, 8, 5);
            case "RIVERBED", "RIDGES" -> islands();
            case "ALPINE", "QUARRY" -> {
                strip(3,4,0,-5,5,Material.STONE);
                strip(6,7,0,2,5,Material.STONE);
                strip(9,10,0,0,3,Material.STONE);
                if (kind.equals("ALPINE")) {
                    strip(9,10,1,0,3,Material.STONE);
                    fill(12,22,0,-6,6,Material.STONE);
                    height = 1;
                }
            }
            case "SPIRALHILL" -> {
                strip(2,2,0,3,5,Material.STONE_SLAB);
                strip(3,4,0,-5,5,Material.STONE);
                wall(3,4,-5,2);
                strip(3,4,1,3,5,Material.STONE_SLAB);
                strip(6,9,1,2,5,Material.STONE);
                strip(8,9,2,2,5,Material.STONE);
                strip(11,22,2,-5,5,Material.STONE);
                height=3;
            }
            case "BURIED" -> {
                pad(5,6,-4,-3);
                strip(8,11,-2,-5,-3,Material.STONE);
                wall(3,4,-1,5);
                strip(3,5,1,-5,-2,Material.STONE);
            }
            case "CANOPY", "LOWARCH", "OVERGAP" -> {
                deck(7,11,5);
                strip(kind.equals("OVERGAP") ? 5 : 7,9,kind.equals("LOWARCH") ? 1 : 2,-5,5,Material.STONE);
            }
            case "BRANCHCUT", "SHIFTROOF" -> {
                pad(6,7,-5,5);
                pad(9,10,-5,5);
            }
            case "SPLITRAMP" -> {
                strip(2,4,0,1,5,Material.STONE);
                strip(3,4,1,3,5,Material.STONE);
                strip(6,7,1,3,5,Material.STONE_SLAB);
                strip(9,10,0,3,5,Material.STONE);
                wall(6,7,-2,1);
            }
            case "EAVES", "DEEPROOF", "RAISEDCOVER" -> {
                strip(1,kind.equals("DEEPROOF") ? 5 : 4,2,-5,5,Material.STONE);
                strip(7,22,0,-5,5,Material.STONE);
                if (kind.equals("RAISEDCOVER")) {
                    wall(2,2,-5,1);
                    strip(7,9,3,-5,5,Material.STONE);
                }
                height=1;
            }
            case "LIPWALL", "HIGHBANK", "LOWBANK", "BANKTURN", "SHORTBANK", "FIERYBANK", "CLOSEDBANK" -> {
                int rise = kind.equals("HIGHBANK") ? 1 : kind.equals("LOWBANK") ? -1 : 0;
                int lip = kind.equals("SHORTBANK") ? 6 : 7;
                boolean turn = kind.equals("BANKTURN");
                strip(lip,lip,rise-1,turn ? 3 : -5,5,Material.STONE);
                strip(lip+1,22,rise,-5,5,Material.STONE);
                height = rise+1;
                if (kind.equals("FIERYBANK")) strip(lip,lip,rise,-5,5,Material.FIRE);
                if (kind.equals("CLOSEDBANK")) wall(lip+1,lip+2,-5,5);
            }
            case "NEWBRIDGE" -> deck(9,11,5);
            case "UNSEAL" -> {
                deck(5,11,5);
                wall(5,6,-5,5);
            }
            case "LATEPIER" -> pad(6,7,-1,1);
            case "HOTSWAP" -> {
                pad(6,8,-5,5);
                deck(10,11,5);
            }
            case "CARPET" -> {
                pad(6,8,-5,-3);
                deck(10,11,5);
                strip(3,4,0,-5,5,Material.WHITE_CARPET);
                strip(6,8,0,-5,-3,Material.WHITE_CARPET);
            }
            case "TWINLEVEL" -> {
                // Walk under the bridge, turn back up the stairs, then cross above the original path.
                pad(5,7,0,5);
                strip(6,6,0,4,5,Material.STONE);
                strip(5,5,1,4,5,Material.STONE);
                strip(3,4,2,-5,5,Material.STONE);
                strip(5,6,2,-5,-3,Material.STONE);
                strip(9,11,1,-5,-3,Material.STONE);
                fill(12,22,0,-6,6,Material.STONE);
                height = 1;
            }
            case "NARROWLAVA", "DOWSE" -> {
                deck(5,11,5);
                strip(5,10,0,-5,0,Material.LAVA);
                strip(5,10,0,2,5,Material.FIRE);
            }
            case "TRAPPIER" -> {
                pad(6,7,-5,1);
                pad(9,10,-4,4);
                strip(8,8,-4,-2,6,Material.LAVA);
            }
            case "WALKAROUND" -> {
                pad(5,11,4,5);
                deck(7,11,3);
            }
            case "LIPSTAIR" -> {
                pad(5,5,-1,1);
                strip(5,5,0,1,4,Material.STONE);
                strip(6,6,1,3,4,Material.STONE);
                strip(9,11,2,3,4,Material.STONE);
                fill(12,22,2,-6,6,Material.STONE);
                height=3;
            }
            case "LAVAARCH" -> {
                deck(7,11,5);
                strip(5,6,-4,-6,2,Material.LAVA);
            }
            case "FOUNDRY" -> {
                strip(2,3,0,-5,1,Material.FIRE);
                pad(6,8,2,5);
                pad(10,11,2,5);
            }
            case "LOSTLIP", "CRUMBLE" -> {
                pad(6,7,-4,4);
                pad(9,10,-5,5);
            }
            case "CLIFFTRAIL" -> {
                pad(5,6,3,5);
                pad(9,11,3,5);
                wall(1,2,0,5);
                strip(4,6,0,3,5,Material.STONE_SLAB);
            }
            case "LANDSLIDE" -> {
                deck(5,11,5);
                wall(5,6,-5,-2);
            }
            case "MOVEBRIDGE" -> {
                pad(5,11,-1,1);
                pad(5,11,4,5);
            }
            case "LOWGATE" -> {
                pad(6, 11, 3, 5);
                wall(1, 2, -5, 5);
                strip(1, 2, 0, -3, -2, Material.AIR);
            }
            case "TIPTOE" -> {
                pad(6, 7, 4, 4);
                pad(9, 10, 2, 2);
            }
            case "SIDELIP", "SWITCHBANK" -> {
                pad(6, 8, 4, 5);
                if (kind.equals("SWITCHBANK")) pad(6, 8, -5, -3);
                deck(10, 11, 5);
            }
            case "BACKTRACK" -> {
                wall(3, 4, -5, 4);
                wall(-2, 2, 3, 4);
                strip(-3, -1, -1, 5, 6, Material.STONE);
                pad(6, 11, 3, 5);
            }
            case "FORKPAD", "FORKCHASE", "WALKFORK", "FORKRETURN", "AIRRETURN", "PACKTREK", "CURVEDBANK" -> {
                pad(6, 7, -1, 1);
                pad(6, 9, 5, 5);
                pad(11, 11, 3, 5);
            }
            case "ROOFLIP" -> {
                deck(7, 11, 5);
                strip(4, 7, 2, -5, 2, Material.STONE);
            }
            case "DOGLEG", "PACKPIERS", "HUNTPIER" -> {
                pad(6, 8, 0, 1);
                pad(8, 9, 4, 5);
                pad(11, 11, 3, 5);
            }
            case "TURNPIER" -> {
                pad(6, 6, 2, 2);
                pad(6, 8, 5, 5);
                pad(10, 10, 3, 3);
            }
            case "RISER" -> {
                strip(6, 7, 0, 3, 5, Material.STONE);
                strip(9, 10, 0, 1, 3, Material.STONE);
                strip(9, 10, 1, 1, 3, Material.STONE_SLAB);
                fill(12, 22, 0, -6, 6, Material.STONE);
                height = 1;
            }
            case "TRENCH" -> {
                pad(5, 6, 4, 5);
                pad(9, 11, -4, 5);
            }
            case "SIDEWALK" -> {
                pad(5, 7, 4, 4);
                pad(7, 7, -3, 3);
                pad(8, 11, -3, -3);
            }
            case "STONEPASS" -> {
                deck(5, 11, 5);
                wall(4, 5, -5, 3);
                wall(9, 10, -3, 5);
            }
            case "WINDING" -> {
                deck(5, 11, 5);
                wall(4, 5, -5, 3);
                wall(9, 10, -3, 5);
                strip(4, 6, 0, 4, 5, Material.STONE);
                strip(7, 11, 0, -5, -4, Material.STONE_SLAB);
            }
            case "BARRICADE" -> {
                deck(5, 11, 6);
                strip(5, 6, 0, -6, 3, Material.LAVA);
                strip(9, 10, 0, -3, 6, Material.FIRE);
            }
            case "UNDERPASS" -> {
                deck(5, 11, 6);
                wall(5, 6, -6, 3);
                strip(5, 6, 0, -1, 0, Material.AIR);
            }
            case "BLINDEND" -> pad(6, 7, -1, 1);
            case "BURNPIT" -> {
                deck(7, 11, 5);
                fill(5, 6, -3, -6, 6, Material.LAVA);
            }
            case "NOBRIDGE", "WIDEFIRE", "WIDELAVA", "WIDEBREAK", "WIDECLOSE", "WIDEFLARE", "WIDEPOUR",
                    "WIDEIGNITE", "WIDEBUCKET" -> deck(8, 11, 5);
            case "WIDESPARK", "WIDEDRIP", "WIDECINDER", "WIDESTREAM" -> {
                // A diagonal approach like the one by the burning forest ledge. The
                // hot corner appears behind the far shoulder just after the wolf jumps.
                deck(5,5,5);
                pad(6,6,3,5);
                pad(9,9,3,5);
                deck(10,11,5);
                strip(6,6,0,4,4,Material.FIRE);
            }
            default -> throw new IllegalArgumentException(kind);
        }
    }

    @Override void spawn() throws Exception {
        owner = fake(0, 1.5, 0);
        wolf = pet(.38 + (run % 7)*.035, ((run*7 % 11)-5)*.065*sign);
        if (kind.equals("EDGELOW")) wolf.setHealth(1);
        wolf.setAware(false);
        if (kind.equals("PACKPIERS") || kind.equals("PACKTREK")) {
            for (int i : new int[]{-1,1}) {
                Wolf m = pet(.38,i*1.45);
                m.setAware(false);
                mates.add(m);
            }
        }
    }

    private boolean returning() {
        return kind.equals("RETURNING") || kind.equals("FORKRETURN") || kind.equals("AIRRETURN");
    }

    private void hunt() {
        enemy = EntryTrace.spawn(world,at(18.5,0,0), Husk.class, run, 0, h -> {
            h.getAttribute(Attribute.MOVEMENT_SPEED).setBaseValue(0);
            h.getAttribute(Attribute.FOLLOW_RANGE).setBaseValue(40);
            h.setAdult();
            h.getEquipment().clear();
            h.setPersistent(true);
        });
        EntryTrace.mount(enemy);
        actors.add(enemy);
        enemy.setTarget(owner.bukkit);
    }

    @Override void play(int t) {
        if (t == 1) {
            wolf.setAware(true);
            before = wolf.getLocation();
            boolean hunt = kind.equals("FORKCHASE") || kind.equals("HUNTPIER");
            owner.place(hunt ? 15.5 : 17.5, Y + height, z+.5, true);
            for (Wolf m : mates) m.setAware(true);
            if (hunt) hunt();
        }
        // Change the approach, not the distant jump. Commands can alter a floor
        // without a BlockBreakEvent to invalidate the copied route.
        if (kind.startsWith("FLOOR") && shots==0 && ports==0 && wolf.isValid()
                && wolf.getX()>=4.05+.15*(run%8)) {
            Location p=wolf.getLocation();
            editX=p.getX();
            editZ=p.getZ()-z-.5;
            release=t;
            if (kind.equals("FLOORCUT")) strip(6,7,-1,-1,1,Material.AIR);
            else {
                if (kind.equals("FLOORFIRE")) block(6,-1,0,Material.NETHERRACK);
                world.getBlockAt(6,Y,z).setType(kind.equals("FLOORFIRE") ? Material.FIRE : Material.LAVA,true);
            }
            shots++;
        }
        // Change one tile across a three-block gap after the wolf has actually taken off.
        // Neither the planned destination nor any plugin state controls the stimulus.
        if ((kind.startsWith("WIDE") || changeRim()) && shots == 0 && wolf.getX() < 8 && wolf.getX() > 3
                && !wolf.isOnGround() && wolf.getY() > Y+.30
                && ++airTicks == (kind.equals("WIDEFLARE") || kind.equals("WIDEPOUR") ? 2+run%8
                        : later() ? 3+run/2%4 : corner() ? 1+run/2%2 : 1)) {
            int lane = wolf.getLocation().getBlockZ();
            changedZ = lane-z;
            release = t;
            switch (kind) {
                case "RIMBREAK" -> world.getBlockAt(8,Y,lane).setType(Material.AIR,false);
                case "RIMIGNITE" -> world.getBlockAt(8,Y+1,lane).setType(Material.FIRE,false);
                case "RIMPOUR" -> world.getBlockAt(8,Y+1,lane).setType(Material.LAVA,false);
                case "WIDEIGNITE", "WIDEBUCKET" -> {
                    // Unavoidable placement. Measure whether a direct hit
                    // also costs the landing. No natural spread in this test.
                    var cell=wolf.getLocation().getBlock();
                    if (!wolf.getBoundingBox().overlaps(org.bukkit.util.BoundingBox.of(cell)))
                        throw new IllegalStateException("missed the body on takeoff");
                    cell.setType(kind.equals("WIDEIGNITE") ? Material.FIRE : Material.LAVA,false);
                }
                case "WIDESPARK", "WIDEDRIP", "WIDECINDER", "WIDESTREAM" -> {
                    changedZ = 3*sign;
                    strip(6,6,0,3,3,kind.equals("WIDESPARK") || kind.equals("WIDECINDER") ? Material.FIRE : Material.LAVA);
                }
                case "WIDEFIRE", "WIDEFLARE" -> world.getBlockAt(8,Y,lane).setType(Material.FIRE,false);
                case "WIDELAVA", "WIDEPOUR" -> world.getBlockAt(8,Y,lane).setType(Material.LAVA,false);
                case "WIDEBREAK" -> world.getBlockAt(8,Y-1,lane).setType(Material.AIR,false);
                case "WIDECLOSE" -> { for (int y=0; y<3; y++) world.getBlockAt(8,Y+y,lane).setType(Material.STONE,false); }
            }
            shots++;
        }
        if (corner() && release>0 && t==release+28) {
            strip(6,6,0,3,4,Material.AIR);
            previousEdits=-1;
        }
        if (kind.equals("WALKFORK")) owner.place(Math.min(21.5,12.5+.20*t),Y,z+.5, true);
        if (kind.equals("CURVEDBANK")) {
            double a = Math.min(t*.043, Math.PI);
            owner.place(14+5*(1-Math.cos(a))*.5,Y,z+.5-sign*5*Math.sin(a),true);
        }
        if (t == 22 + run%7) {
            switch (kind) {
                case "DOWSE" -> { strip(5,10,0,-5,5,Material.AIR); shots++; }
                case "NEWBRIDGE" -> { pad(5,8,-2,2); shots++; }
                case "UNSEAL" -> { strip(5,6,0,-1,1,Material.AIR); shots++; }
                case "LATEPIER" -> { pad(9,10,-1,1); shots++; }
                case "HOTSWAP" -> { strip(10,10,0,-5,1,Material.FIRE); shots++; }
            }
        }
        if (t==11 && (kind.equals("BRANCHCUT") || kind.equals("SHIFTROOF"))) {
            if (kind.equals("BRANCHCUT")) strip(9,10,-1,-5,1,Material.AIR);
            else strip(8,9,2,-5,1,Material.STONE);
            shots++;
        }
        if (kind.equals("LOSTLIP") && t==13) {
            strip(6,7,-1,-4,2,Material.AIR);
            shots++;
        }
        if (kind.equals("CRUMBLE") && t==17) {
            strip(9,10,-1,-2,2,Material.AIR);
            shots++;
        }
        if (kind.equals("LANDSLIDE") && t==9) {
            strip(6,7,-1,-5,2,Material.AIR);
            strip(8,8,-1,-5,4,Material.AIR);
            shots++;
        }
        if (kind.equals("MOVEBRIDGE") && t == 9) {
            strip(6,10,-1,-1,1,Material.AIR);
            shots++;
        }
        if (enemy != null && wolf.getTarget() == enemy) {
            if (firstTarget < 0) firstTarget = t;
            targetTicks++;
        }
        if (kind.equals("SWITCHBANK") && t == 9) {
            strip(6, 8, -1, -5, -3, Material.AIR);
            shots++;
        }
        if (returning() && turned==0 && (kind.equals("AIRRETURN") ? !wolf.isOnGround()
                && wolf.getY()>Y+.6 || t>=50 : t==12)) {
            turned = t;
            owner.place(-5.5,Y,z+.5,true);
        }
    }

    private static Object field(Object source, String key) throws ReflectiveOperationException {
        var f = source.getClass().getDeclaredField(key);
        f.setAccessible(true);
        return f.get(source);
    }

    static String status(Wolf wolf, int z) throws ReflectiveOperationException {
        var plugin = org.bukkit.Bukkit.getPluginManager().getPlugin("TrailFang");
        var pet = ((java.util.Map<?,?>)field(plugin,"pets")).get(wolf.getUniqueId());
        if (pet == null) return "absent";
        var goal = field(pet,"goal");
        var pilot = field(goal,"route");
        String action = field(pet,"escape") != null ? "escape" :
            field(pilot,"search") != null ? "search" : field(pilot,"route") != null ? "route" :
            field(pilot,"destination") != null ? "quota" : "native";
        Location aim = (Location)field(pilot,"stride");
        try {
            var trek=field(pet,"trek");
            var pads=(java.util.List<?>)field(trek,"pads");
            int next=(int)field(trek,"next");
            if (pads!=null && next<pads.size()) {
                Object to=pads.get(next);
                action+=" atlas "+field(to,"way")+" "+f((double)field(to,"x"))+" "+f((double)field(to,"z")-z-.5)
                    +" fly="+field(trek,"flying")+" at="+field(trek,"at");
            }
        } catch (NoSuchFieldException ignored) { } // Historical builds have no Atlas.
        return action+" i"+field(pilot,"cursor")+" t"+field(pilot,"issued")+" r"+field(pilot,"retry")+
            (aim==null?"":" aim "+f(aim.getX())+" "+f(aim.getZ()-z-.5));
    }

    private final boolean record = traced();
    private boolean inspect = record;
    private int previousEdits = -1;

    @Override void hurt(org.bukkit.event.entity.EntityDamageEvent e,int tick) {
        super.hurt(e,tick);
        if (e.getEntity()==wolf && e.getCause()==org.bukkit.event.entity.EntityDamageEvent.DamageCause.FALL)
            fallDamage+=e.getFinalDamage();
    }

    // Run-length encoded horizontal rows. Store the actual scripted map only when it changes.
    private void layout(int t) {
        var rows = new StringBuilder();
        for (int y=-4; y<=3; y++) for (int k=-6; k<=6; k++) {
            for (int x=-7; x<=22;) {
                Material m = world.getBlockAt(x,Y+y,z+k).getType();
                int start = x++;
                while (x<=22 && world.getBlockAt(x,Y+y,z+k).getType() == m) x++;
                if (!m.isAir()) rows.append(" ").append(start).append(",").append(x-1).append(",")
                    .append(y).append(",").append(k).append(",").append(m.name());
            }
        }
        app.getLogger().info("LAYOUT "+kind+" "+t+rows);
        previousEdits = shots;
    }

    // Optional per-lane approach trace. A teleport while still waiting
    // for the first route must not be counted as a failed air turn.
    private void approach(int t) {
        try {
            var plugin=org.bukkit.Bukkit.getPluginManager().getPlugin("TrailFang");
            var pet=((java.util.Map<?,?>)field(plugin,"pets")).get(wolf.getUniqueId());
            if (pet==null) return;
            Object goal=field(pet,"goal"), trek=field(pet,"trek"), job=field(trek,"job");
            var pads=(java.util.List<?>)field(trek,"pads");
            int next=(int)field(trek,"next");
            Object pad=pads==null || next>=pads.size()?null:pads.get(next);
            long now=(long)field(plugin,"time");
            app.getLogger().info("APPROACH "+String.join(",",kind,""+run,""+t,
                    f(wolf.getX()),f(wolf.getY()-Y),f(wolf.getZ()-z-.5),""+wolf.isOnGround(),
                    ""+wolf.getPathfinder().hasPath(),""+field(goal,"following"),
                    ""+(now==(long)field(trek,"soughtAt")),""+(job!=null),""+field(trek,"bad"),
                    ""+field(trek,"failures"),""+Math.max(0,(long)field(trek,"retry")-now),
                    pad==null?"NONE":""+field(pad,"way"),""+field(trek,"flying"),
                    ""+shots,""+ports));
        } catch (ReflectiveOperationException ex) {
            diagnose=false;
        }
    }
    private boolean diagnose=Boolean.getBoolean("trace");

    @Override void sample(int t) {
        if (diagnose && corner() && wolf.isValid()) approach(t);
        if (record) {
            if (shots != previousEdits) layout(t);
            Location p = owner.bukkit.getLocation();
            app.getLogger().info("LEADER "+kind+" "+t+" "+f(p.getX())+" "+f(p.getY()-Y)+" "+f(p.getZ()-z-.5));
        }
        if (inspect) try {
            app.getLogger().info("GUIDE "+kind+" "+t+" "+status(wolf,z));
        } catch (ReflectiveOperationException ignored) {
            inspect = false; // Historical releases have no route state.
        }
        super.sample(t);
        if (!mates.isEmpty()) {
            boolean all = wolf.isValid() && ground && wolf.getX()>=12;
            for (Wolf m : mates) {
                if (m.getY()<Y-3) packFalls++;
                if (m.isInLava() || m.getFireTicks()>0) packBurns++;
                all &= m.isValid() && m.isOnGround() && m.getX()>=12;
            }
            if (all && packArrival<0 && ports+packPorts==0) packArrival = t;
        }
        if (!wolf.isValid() || ports > 0 || reached > 0) return;
        Location pos = wolf.getLocation();
        if ((downhill() || rising()) && ground && pos.getX()>7 && landAt<0) {
            landAt=t;
            landingHeight=pos.getY()-Y;
            landingSide=pos.getZ()-z-.5;
        }
        if (corner()) {
            stationaryAir = !ground && pos.distanceSquared(before)<1e-8 ? stationaryAir+1 : 0;
            longestAir = Math.max(longestAir,stationaryAir);
        }
        double step = Math.hypot(pos.getX()-before.getX(), pos.getZ()-before.getZ());
        travel += step;
        if (pos.getX() < before.getX() - .04) back++;
        if (step > .025) lastMove = t;
        if (t >= 10 && ground && step < .02) blocked++;
        if (ground && pos.getY() >= Y+height-.01 &&
                (returning() ? turned>0 && pos.getX() < -.45 : pos.getX() >= 12)) reached = t;
        before = pos;
    }

    @Override String header() {
        return HEADER + ",travel,backTicks,lastMove,firstTarget,targetTicks,turned,packArrival,packPorts,packFalls,packBurns"
            + (kind.startsWith("WIDE") || rising() ? ",release,airTicks,changedZ,thermalDamage"
               : Boolean.getBoolean("trace") ? ",thermalDamage" : "") + (corner() ? ",hover" : "")
            + (kind.startsWith("FLOOR") ? ",editAt,editX,editZ" : "")
            + (downhill() || rising() ? ",landAt,landingHeight,landingSide,fallDamage" : "");
    }

    @Override String row() {
        return super.row() + "," + f(travel) + "," + back + "," + lastMove + "," + firstTarget + "," + targetTicks
            + "," + turned + "," + packArrival + "," + packPorts + "," + packFalls + "," + packBurns
            + (kind.startsWith("WIDE") || rising() ? ","+release+","+airTicks+","+changedZ+","+f(thermal)
               : Boolean.getBoolean("trace") ? ","+f(thermal) : "") + (corner() ? ","+longestAir : "")
            + (kind.startsWith("FLOOR") ? ","+release+","+f(editX)+","+f(editZ) : "")
            + (downhill() || rising() ? ","+landAt+","+f(landingHeight)+","+f(landingSide)+","+f(fallDamage) : "");
    }
}
