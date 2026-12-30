package probe;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.bukkit.block.Block;
import org.bukkit.util.BoundingBox;
import static org.bukkit.Material.*;
import static probe.FieldProbe.Y;

/** Lava is the only placed heat. Count actual lava ignitions separately from fire spreading. */
final class IgnitionLane extends SpreadLane {
    static final Set<String> SCENES=Set.of("LAVABRUSH","LAVACUT","LAVAWOODS","LAVAWOOL","LAVAPLANKS","LAVASTONE");
    private record Spark(int tick,boolean walking,boolean near,boolean body) {}
    private final Map<Block,Spark> pending=new HashMap<>();
    private int sparks, during, nearby, onWolf;
    private double channelGap=Double.POSITIVE_INFINITY;
    private final boolean channel;

    IgnitionLane(FieldProbe app,String kind,int index) {
        super(app,kind,index);
        channel=kind.equals("LAVAWOOL") || kind.equals("LAVAPLANKS") || kind.equals("LAVASTONE");
    }

    @Override void build() {
        super.build();
        fill(4,12,-1,-4,4,switch (kind) {
            case "LAVASTONE" -> STONE;
            case "LAVAPLANKS" -> OAK_PLANKS;
            default -> RED_WOOL;
        });
        if (channel || kind.equals("LAVACUT")) {
            fill(5,11,-1,sign,sign,AIR);
        } else if (kind.equals("LAVAWOODS")) {
            for (int x=5;x<=11;x+=2) {
                for (int h=0;h<4;h++) block(x,h,sign*4,OAK_LOG);
                fill(x-1,x+1,3,-4,4,OAK_LEAVES);
            }
        } else {
            for (int x=5;x<=11;x+=2) for (int k : new int[]{-2,2}) {
                block(x,0,k,OAK_LEAVES);
                block(x,1,k,OAK_LEAVES);
            }
        }
    }

    void spark(Block b,int t) {
        if (b.getWorld()!=world || b.getY()<Y-2 || b.getY()>Y+4 || b.getX()<0 || b.getX()>18
                || Math.abs(b.getZ()-z)>width || b.getType()==FIRE) return;
        boolean walking=wolf.isValid() && t>=release && ports==0 && reunited<0;
        BoundingBox fire=BoundingBox.of(b);
        pending.putIfAbsent(b,new Spark(t,walking,walking && wolf.getBoundingBox().getCenter().distanceSquared(fire.getCenter())<=9,
            walking && wolf.getBoundingBox().overlaps(fire)));
    }

    @Override void play(int t) {
        if (t==1) {
            if (channel || kind.equals("LAVACUT")) seed(8,-1,sign,LAVA);
            else if (kind.equals("LAVAWOODS")) seed(8,0,sign*2,LAVA);
            else {
                seed(8,0,3,LAVA);
                seed(8,0,-3,LAVA);
            }
        }
        if (t==release) wolf.setAware(true);
        if (t>=release) lead(t-release);
    }

    @Override void sample(int t) {
        if (channel && t>=release && ports==0 && reunited<0 && wolf.isValid()) {
            // Horizontal distance to the rim of the whole channel, even before it fills.
            BoundingBox b=wolf.getBoundingBox();
            double dx=Math.max(0,Math.max(5-b.getMaxX(),b.getMinX()-12));
            double dz=Math.max(0,Math.max(z+sign-b.getMaxZ(),b.getMinZ()-(z+sign+1)));
            channelGap=Math.min(channelGap,Math.hypot(dx,dz));
        }
        super.sample(t);
        // BlockIgniteEvent is sent before the change. Confirm it at the next
        // sample. An attempt that never left fire on the block does not count.
        for (var e:pending.entrySet()) {
            Block b=e.getKey();
            if (b.getType()!=FIRE) continue;
            Spark s=e.getValue();
            sparks++;
            if (s.walking) during++;
            if (s.near) nearby++;
            if (s.body) onWolf++;
            if (traced() || channel && Boolean.getBoolean("trace")) app.getLogger().info("SPARK "+kind+" "+run+" "+s.tick+" "+b.getX()
                +" "+(b.getY()-Y)+" "+(b.getZ()-z));
        }
        pending.clear();
    }

    @Override String header() { return super.header()+",sparks,sparkWay,sparkNear,sparkBody"+(channel ? ",channelGap":""); }
    @Override String row() { return super.row()+","+sparks+","+during+","+nearby+","+onWolf
        +(channel ? ","+(Double.isFinite(channelGap) ? f(channelGap) : "") : ""); }
}
