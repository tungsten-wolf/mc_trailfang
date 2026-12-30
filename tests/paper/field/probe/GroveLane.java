package probe;

import java.io.DataInputStream;
import java.io.IOException;
import java.util.SplittableRandom;
import java.util.zip.GZIPInputStream;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.data.BlockData;
import static probe.FieldProbe.Y;

/** Rotated crops from the repository's frozen wilderness arena. Select starts before spawning any actors. */
class GroveLane extends FieldProbe.Lane {
    private static final int SIDE = 61, AREA = SIDE*SIDE;
    static final int LO = -10, HI = 16;
    private static final int[] surface = new int[AREA];
    private static BlockData[] scene;
    private final int dx, dz;
    private int startX, startZ, level, finish;
    int bank;
    final int crop;
    private final boolean cleft;
    private int roughness, wet;
    private double length;
    private org.bukkit.Location last;

    GroveLane(FieldProbe app,String kind,int index) {
        super(app,kind,index);
        cleft = kind.endsWith("GULLY");
        // Keep unique run numbers for spread/damage logs even when we deliberately
        // replay the same bank in every lane.
        crop = Integer.getInteger("fixed.crop",run);
        dx = switch (crop & 3) { case 0 -> 1; case 1 -> -1; default -> 0; };
        dz = switch (crop & 3) { case 2 -> 1; case 3 -> -1; default -> 0; };
    }

    private static void load() throws IOException {
        if (scene != null) return;
        try (var file = GroveLane.class.getResourceAsStream("/nature.dat.gz");
             var in = new DataInputStream(new GZIPInputStream(file))) {
            if (!"GuardLab 808182 nature 99 51 -81 61 34 61 v1".equals(in.readUTF()))
                throw new IOException("Expected GuardLab 808182");
            var palette = new BlockData[in.readInt()];
            for (int i=0; i<palette.length; i++) palette[i] = Bukkit.createBlockData(in.readUTF());
            scene = new BlockData[AREA*34];
            for (int i=0; i<scene.length; i++) {
                Material m = (scene[i] = palette[in.readUnsignedShort()]).getMaterial();
                if (m.isSolid() && !Tag.LEAVES.isTagged(m) && !Tag.LOGS.isTagged(m)) surface[i%AREA] = i/AREA+1;
            }
            if (in.read()!=-1) throw new IOException("Unexpected data after arena");
        }
    }

    private int column(int x, int k) {
        return (startZ+x*dz+k*dx)*SIDE + startX+x*dx-k*dz;
    }

    int naturalHeight(int x,int k) { return surface[column(x,k)]-level; }

    private boolean open(int column) {
        int y = surface[column];
        for (int i = y; i < y+2; i++) {
            Material m = scene[i*AREA+column].getMaterial();
            if (m.isSolid() || m==Material.WATER) return false;
        }
        return true;
    }

    private void choose() {
        var dice = new SplittableRandom(3911903L + crop*0x9e3779b97f4a7c15L);
        for (int tries=0; tries<5000; tries++) {
            startX = dice.nextInt(9,52);
            startZ = dice.nextInt(9,52);
            int endX = startX+23*dx, endZ = startZ+23*dz;
            if (endX<0 || endZ<0 || endX>=SIDE || endZ>=SIDE) continue;
            var first = column(0,0);
            var end = column(17,0);
            if (!open(first) || !open(end) || Math.abs(surface[first]-surface[end])>6) continue;
            bank = dice.nextBoolean() ? 4 : -4;
            level = surface[first];
            finish = surface[end]-level;
            if (cleft && (!open(column(6,bank)) || !open(column(9,bank))
                    || Math.abs(surface[column(6,bank)]-surface[column(9,bank)])>1)) continue;
            roughness = wet = 0;
            for (int x=1; x<=17; x++) {
                int p = column(x,0);
                roughness += Math.abs(surface[p]-surface[column(x-1,0)]);
                if (scene[surface[p]*AREA+p].getMaterial()==Material.WATER) wet++;
            }
            return;
        }
        throw new IllegalStateException("No pair of dry endpoints");
    }

    @Override void build() {
        try { load(); } catch (IOException e) { throw new IllegalStateException(e); }
        choose();
        for (int x=-6; x<=23; x++) for (int k=-9; k<=9; k++) {
            if (cleft && x>=6 && x<=9 && (Math.abs(k-bank)>1 || x==7 || x==8)) continue;
            for (int h=LO; h<=HI; h++) {
                int sy = level+h;
                if (sy>=34) continue;
                var b = scene[Math.max(0,sy)*AREA+column(x,k)];
                if (!b.getMaterial().isAir()) world.getBlockAt(x,Y+h,z+k).setBlockData(b,false);
            }
        }
    }

    @Override void clean() {
        for (int x=-7; x<=24; x++) for (int k=-10; k<=10; k++) for (int h=LO-1; h<=HI; h++) {
            var b = world.getBlockAt(x,Y+h,z+k);
            if (!b.getType().isAir()) b.setType(Material.AIR,false);
        }
    }

    @Override int length() { return 180; }
    @Override void spawn() throws Exception {
        owner = fake(0,1.5,0);
        wolf = pet(.5,0);
        wolf.setAware(false);
    }

    @Override void play(int t) {
        if (t==1) {
            owner.place(17.5,Y+finish,z+.5,true);
            last=wolf.getLocation();
            wolf.setAware(true);
        }
    }

    @Override void sample(int t) {
        int prior=falls;
        super.sample(t);
        if (!wolf.isValid()) return;
        // The riverbed can legitimately be well below the start. Count a real fall or leaving the crop.
        falls = prior + (wolf.getFallDistance()>3 || wolf.getY()<Y+LO ? 1 : 0);
        var p=wolf.getLocation();
        if (ports==0 && reached<0) {
            if (Boolean.getBoolean("trace") && t%3==1) {
                try {
                    app.getLogger().info("CROP "+kind+" "+run+" "+t+" "+f(p.getX())+" "+f(p.getY()-Y)
                        +" "+f(p.getZ()-z-.5)+" "+ground+" "+wolf.getPathfinder().hasPath()+" "+RouteLane.status(wolf,z));
                } catch (ReflectiveOperationException ignored) { /* Older versions have no route state. */ }
            }
            double step=Math.hypot(last.getX()-p.getX(),last.getZ()-p.getZ());
            length+=step;
            if (ground && step<.02 && t>=10) blocked++;
            if (ground && p.distanceSquared(owner.bukkit.getLocation())<=4.5*4.5) reached=t;
        }
        last=p;
    }

    @Override String header() { return HEADER+",travel,startX,startZ,dx,dz,height,relief,water,lip"; }
    @Override String row() {
        return super.row()+","+f(length)+","+startX+","+startZ+","+dx+","+dz+","+finish+","+roughness
            +","+wet+","+(cleft?bank:0);
    }
}
