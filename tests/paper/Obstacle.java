package lab;

import java.util.ArrayList;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.type.Speleothem;

/** One active guard. Test the actual takeoff, not just the planner's answer. */
record Obstacle(int kind, boolean wide, double distance, double across, Mode mode, boolean north) {
    Obstacle(int kind,boolean wide,double distance,double across,Mode mode) {
        this(kind,wide,distance,across,mode,false);
    }
    enum Mode { CHASE, ROOF, HOLE, LAVA, REOPEN, WATCH, TURN_AWAY, TURN_BACK }
    static final int CHANGE = 44;
    private static final String[] NAMES = {"tipA","tipB","tipC","deskN","deskS","deskE","deskW","rod"};

    static List<Obstacle> cases() {
        List<Obstacle> cases = new ArrayList<>();
        for (int id=0;id<7;id++) for (boolean wide : new boolean[]{false,true})
            cases.add(new Obstacle(id,wide,.311,.5,Mode.CHASE));
        for (double d : new double[]{.311,.42,.655,1.05,1.55})
            cases.add(new Obstacle(7,false,d,.5,Mode.CHASE));
        for (double z : new double[]{.39,.61}) cases.add(new Obstacle(7,false,.311,z,Mode.CHASE));
        cases.add(new Obstacle(7,true,.311,.5,Mode.CHASE));
        for (Mode m : Mode.values()) if (m!=Mode.CHASE)
            for (int id : new int[]{0,3,7}) cases.add(new Obstacle(id,false,.311,.5,m));
        return cases;
    }

    static List<Obstacle> lecterns() {
        return cases().stream().filter(o -> o.mode==Mode.CHASE && !o.wide && o.kind>=3 && o.kind<=6).toList();
    }

    static List<Obstacle> posts() {
        List<Obstacle> cases = new ArrayList<>();
        for (Mode mode : new Mode[]{Mode.WATCH,Mode.TURN_AWAY,Mode.TURN_BACK})
            for (double offset : new double[]{.5,.39,.61})
                cases.add(new Obstacle(7,false,.311,offset,mode));
        return cases;
    }

    static List<Obstacle> turns() {
        List<Obstacle> cases = new ArrayList<>();
        for (Mode mode : new Mode[]{Mode.TURN_BACK,Mode.TURN_AWAY})
            for (int id : new int[]{0,1,2,3,7})
                cases.add(new Obstacle(id,false,.311,.5,mode,true));
        return cases;
    }

    // When moving north the same cell occupies [-x-1, -x] in Z.
    // Read the new collision shape; dripstone offsets depend on position.
    private org.bukkit.block.Block at(World world,int x,int y,int z) {
        return north ? world.getBlockAt(z,y,-x-1) : world.getBlockAt(x,y,z);
    }

    String label() { return NAMES[kind]; }
    private int column() { return kind<3 ? 4+kind : 5; }
    boolean crossed(double x) { return x>=column()+1.3; }
    boolean watches(int tick) {
        return mode==Mode.WATCH || mode==Mode.TURN_AWAY && tick<CHANGE || mode==Mode.TURN_BACK && tick>=7;
    }
    double enemyX() {
        return column()+switch(mode) {
            case WATCH, TURN_AWAY, TURN_BACK -> 3.46;
            default -> 4.45;
        };
    }
    void update(World world,int tick) {
        if (mode==Mode.REOPEN && tick==CHANGE) at(world,column(),82,0).setType(Material.AIR,false);
    }

    Location build(World world,boolean brokenBack) {
        for (int x=-4;x<=16;x++) for (int z=-5;z<=5;z++) for (int y=75;y<84;y++) {
            Material m=y==79 && (wide || z==0) ? Material.GLASS : Material.AIR;
            var b=at(world,x,y,z);
            if (m!=b.getType()) b.setType(m,false);
        }
        int x=column();
        if (brokenBack) at(world,x-1,79,0).setType(Material.AIR,false);
        var b=at(world,x,80,0);
        if (kind<3) {
            var tip=(Speleothem)Material.POINTED_DRIPSTONE.createBlockData();
            tip.setVerticalDirection(BlockFace.UP);
            tip.setThickness(Speleothem.Thickness.TIP);
            b.setBlockData(tip,false);
        } else if (kind==7) b.setType(Material.END_ROD,false);
        else {
            var desk=(Directional)Material.LECTERN.createBlockData();
            desk.setFacing(new BlockFace[]{BlockFace.NORTH,BlockFace.SOUTH,BlockFace.EAST,BlockFace.WEST}[kind-3]);
            b.setBlockData(desk,false);
        }
        if (mode==Mode.ROOF || mode==Mode.REOPEN) at(world,x,82,0).setType(Material.GLASS,false);
        if (mode==Mode.HOLE) for (int k=1;k<=3;k++) at(world,x+k,79,0).setType(Material.AIR,false);
        if (mode==Mode.LAVA) at(world,x+1,80,0).setType(Material.LAVA,false);
        double face=b.getCollisionShape().getBoundingBoxes().stream()
            .filter(q->q.getMaxY()>.60 && q.getMinY()<.85).mapToDouble(box -> north ? 1-box.getMaxZ() : box.getMinX()).min().orElseThrow();
        double x0=x+face-distance, y0=kind>=3 && kind<=6?80.125:80;
        return north ? new Location(world,across,y0,-x0,180,0) : new Location(world,x0,y0,across,-90,0);
    }
}
