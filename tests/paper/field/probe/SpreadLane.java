package probe;

import java.util.Set;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.util.BoundingBox;
import static probe.FieldProbe.Y;
import static org.bukkit.Material.*;

/** Vanilla scheduled ticks propagate every source. Count actual spread/flow events separately from placement. */
class SpreadLane extends FieldProbe.Lane {
    static final Set<String> SCENES = Set.of("BRUSHFIRE","FIREBANK","FIREPASS","GRASSFIRE",
        "LAVAFAN","LAVAFALL","LAVARUN","LAVAPASS","LAVARISE","LAVASEAM",
        "FLASHOVER","LAVAHEAD","LAVASTEP","LAVACHUTE","FIRERIDGE",
        "LAVAPLAIN","LAVAVALLEY","LAVASURGE",
        "FIRENEAR","FIRESQUEEZE","FIREWIND","FIRECROSS",
        "LAVASKEW","LAVARAIN","LAVACREST","LAVADROP");
    private static final boolean TRACE=Boolean.getBoolean("trace");
    private static final boolean DRY_OWNER=Boolean.getBoolean("heat.dryOwner");
    private double waitingX;
    final int sign, release, width;
    int spreads, flows, first = -1, last = -1, front, occupied, contact, seen, crossing;
    int reunited=-1, advancing;
    double closest = 99;

    SpreadLane(FieldProbe app, String kind, int index) {
        super(app,kind,index);
        sign=(run&1)==0 ? 1 : -1;
        release = 10 + (run*7)%23;
        width=switch (kind) {
            case "LAVAPLAIN","LAVAVALLEY","LAVASURGE","LAVASKEW","LAVARAIN","LAVACREST","LAVADROP" -> 14;
            default -> 8;
        };
    }
    @Override int length() { return 190; }

    @Override void build() {
        deck(-6,23,width);
        fill(-6,23,-2,-width,width,STONE);
        if (!kind.startsWith("LAVA")) {
            // Leave a stone bypass. Wool and an unburnable base let fire spread without a fall into the void.
            fill(4,12,-1,-3,3,RED_WOOL);
            for (int x=5; x<=11; x++) {
                block(x,-1,sign*2,NETHERRACK);
                if (kind.equals("FIREPASS") || kind.equals("FIREWIND")) block(x,-1,-sign*2,NETHERRACK);
                if (kind.equals("FIRENEAR") || kind.equals("FIRESQUEEZE")) block(x,-1,sign,NETHERRACK);
                if (kind.equals("FIRESQUEEZE")) block(x,-1,-sign,NETHERRACK);
                if (kind.equals("BRUSHFIRE")) block(x,0,sign,OAK_LEAVES);
                if (kind.equals("GRASSFIRE")) block(x,0,sign,SHORT_GRASS);
            }
        }
        if (kind.endsWith("PASS") || kind.equals("LAVASEAM") || kind.equals("LAVAVALLEY")) {
            fill(3,3,0,-6,6,STONE_SLAB);
            fill(4,4,0,-6,6,WHITE_CARPET);
            if (kind.equals("LAVASEAM")) fill(7,7,-1,-1,1,MAGMA_BLOCK);
        }
        if (kind.equals("FLASHOVER")) block(8,-1,0,NETHERRACK);
        if (kind.equals("LAVACREST")) {
            fill(3,3,0,-8,8,STONE_SLAB);
            fill(4,11,0,-8,8,STONE);
            fill(12,12,0,-8,8,STONE_SLAB);
        }
        if (kind.equals("LAVADROP")) fill(5,5,-1,-4,4,MAGMA_BLOCK);
        if (kind.equals("LAVASTEP") || kind.equals("FIRERIDGE")) {
            fill(3,3,0,-6,6,STONE_SLAB);
            fill(4,10,0,-6,6,STONE);
            fill(11,11,0,-6,6,STONE_SLAB);
            if (kind.equals("FIRERIDGE")) {
                fill(4,10,0,-3,3,RED_WOOL);
                for (int x=5;x<=9;x++) block(x,0,2*sign,NETHERRACK);
            }
        }
        if (kind.equals("LAVACHUTE")) {
            // The spill reaches the path from the end of a real elevated channel.
            fill(7,9,1,Math.min(sign*3,sign*6),Math.max(sign*3,sign*6),STONE);
            for (int x : new int[]{7,9}) fill(x,x,2,Math.min(sign*3,sign*6),Math.max(sign*3,sign*6),STONE);
            block(8,2,sign*6,STONE);
        }
    }

    void seed(int x,int h,int k,Material m) {
        var b=world.getBlockAt(x,Y+h,z+k);
        if (wolf.getBoundingBox().overlaps(BoundingBox.of(b))) hazard++;
        b.setType(m,true);
        shots++;
    }

    @Override void spawn() throws Exception {
        owner=fake(0,1.5,0);
        wolf=pet(.38+(run%7)*.035,((run*7%11)-5)*.065*sign);
        wolf.setAware(false);
    }

    @Override void play(int t) {
        int start=switch (kind) {
            case "LAVAHEAD","FLASHOVER","LAVASURGE","FIREWIND" -> release+10+run%4;
            case "LAVACREST","LAVADROP" -> release+7+run%7;
            default -> 1;
        };
        if (t==start) {
            switch (kind) {
                case "LAVAFAN" -> seed(8,0,sign*2,LAVA);
                case "LAVAFALL" -> seed(7,3,sign,LAVA);
                case "LAVARUN", "LAVAPLAIN" -> seed(8,0,sign,LAVA);
                case "LAVAPASS", "LAVAVALLEY" -> { seed(8,0,3,LAVA); seed(8,0,-3,LAVA); }
                case "LAVARISE" -> seed(6,1,sign*2,LAVA);
                case "LAVASEAM" -> seed(7,0,sign*2,LAVA);
                case "LAVAHEAD", "LAVASURGE" -> seed(8,0,0,LAVA);
                case "FLASHOVER" -> seed(8,0,0,FIRE);
                case "LAVASTEP" -> seed(7,1,sign*2,LAVA);
                case "LAVACHUTE" -> seed(8,2,sign*4,LAVA);
                case "LAVASKEW" -> seed(8,0,sign*3,LAVA);
                case "LAVARAIN" -> seed(8,3,0,LAVA);
                case "LAVACREST" -> seed(8,1,sign,LAVA);
                case "LAVADROP" -> seed(9,0,sign,LAVA);
                case "FIRENEAR","FIRESQUEEZE" -> {
                    for (int x=5;x<=11;x+=2) {
                        seed(x,0,sign,FIRE);
                        if (kind.equals("FIRESQUEEZE")) seed(x,0,-sign,FIRE);
                    }
                }
                case "FIRERIDGE" -> { for (int x=5; x<=9; x+=2) seed(x,1,2*sign,FIRE); }
                default -> {
                    for (int x=5; x<=11; x+=2) {
                        seed(x,0,2*sign,FIRE);
                        if (kind.equals("FIREPASS") || kind.equals("FIREWIND")) seed(x,0,-2*sign,FIRE);
                    }
                }
            }
        }
        if (t==release) wolf.setAware(true);
        if (t>=release) lead(t-release);
    }

    void lead(int elapsed) {
        if (elapsed==0) {
            double offset=kind.equals("FIRECROSS") || kind.equals("LAVASKEW") ? sign*4.8 : 0;
            // Lava flowing off the raised platform can reach a stationary
            // owner near the end. The control moves only the waiting spot.
            owner.place(DRY_OWNER ? 21.5 : 17.5,Y,z+.5+offset,true);
            waitingX=owner.bukkit.getX();
        }
    }

    boolean atEnd(int t) { return t>=release; }

    void spread(Block b,boolean lava,int t) {
        if (b.getWorld()!=world || b.getY()<Y-2 || b.getY()>Y+4 || b.getX()<0 ||
                b.getX()>18 || Math.abs(b.getZ()-z)>width) return;
        if (lava) flows++;
        else spreads++;
        if (traced()) app.getLogger().info("SPREAD "+kind+" "+run+" "+t+" "+b.getX()
            +" "+(b.getY()-Y)+" "+(b.getZ()-z)+" "+(lava ? "lava" : "fire"));
        if (first<0) first=t;
        last=t;
        if (Math.abs(b.getZ()-z)<=1 && b.getY()>=Y && b.getY()<=Y+1) front++;
        if (wolf.isValid() && t>=release && ports==0 && reunited<0) advancing++;
        if (wolf.isValid() && ports==0 && reached<0) {
            var box=wolf.getBoundingBox();
            if (box.overlaps(BoundingBox.of(b))) {
                occupied++;
                if (TRACE) app.getLogger().info("REACHED_BODY "+kind+" "+run+" "+t+" at "+b.getX()
                    +" "+(b.getY()-Y)+" "+(b.getZ()-z));
            }
            var distance=box.getCenter().distance(b.getLocation().add(.5,.5,.5).toVector());
            closest=Math.min(closest,distance);
            if (distance<=3) seen++;
            if (t>=release) crossing++;
        }
    }

    @Override void sample(int t) {
        super.sample(t);
        if (!wolf.isValid()) return;
        var box=wolf.getBoundingBox();
        boolean touching=false;
        for (int x=(int)Math.floor(box.getMinX()); x<=Math.floor(box.getMaxX()); x++)
            for (int y=(int)Math.floor(box.getMinY()+.001); y<=Math.floor(box.getMaxY()); y++)
                for (int k=(int)Math.floor(box.getMinZ()); k<=Math.floor(box.getMaxZ()); k++) {
                    var m=world.getBlockAt(x,y,k).getType();
                    if (m==FIRE || m==SOUL_FIRE || m==LAVA) touching=true;
                }
        if (touching) contact++;
        if (atEnd(t) && ports==0 && reunited<0 && ground && wolf.getY()>=Y-.01
                && wolf.getLocation().distanceSquared(owner.bukkit.getLocation())<=4.5*4.5)
            reunited=t-release+1;
        if (t>=release && ports==0 && reached<0 && ground && wolf.getX()>=12 && wolf.getY()>=Y-.01)
            reached=t-release+1;
    }

    @Override String header() {
        return HEADER+",release,spread,flow,firstSpread,lastSpread,front,occupied,hotBox,thermalDamage,within3,closest,propagating,reunited,advancing"
            +(DRY_OWNER ? ",waitingX" : "");
    }
    @Override String row() {
        return super.row()+","+release+","+spreads+","+flows+","+first+","+last+","+front+","+occupied+","
            +contact+","+f(thermal)+","+seen+","+f(closest)+","+crossing+","+reunited+","+advancing
            +(DRY_OWNER ? ","+f(waitingX) : "");
    }
}
