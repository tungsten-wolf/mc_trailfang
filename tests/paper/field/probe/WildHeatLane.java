package probe;

import org.bukkit.Material;
import org.bukkit.block.Block;
import static probe.FieldProbe.Y;

/** One source in the same frozen forest crop as the unlit control. No additional fuel. */
final class WildHeatLane extends GroveLane {
    private final boolean lava;
    private int sx, sy, sz;
    private int fires, flows, before, close, occupied, contact;
    private int lit, overlap, streak, longest;
    private int takeoff, placed;
    private final boolean second = Boolean.getBoolean("bank.fire");
    private final boolean raised = Boolean.getBoolean("raised.fire");
    private int bankFire, bankLit, bankOverlap;

    WildHeatLane(FieldProbe app,String kind,int index) {
        super(app,kind,index);
        lava=kind.startsWith("LAVA");
    }

    @Override void build() {
        super.build();
        // Search from the path midpoint. Prefer a neighbouring flammable surface for a fire.
        // On a gully the takeoff bank is the only continuous approach to the jump.
        int best=Integer.MAX_VALUE;
        int target=kind.endsWith("GULLY") ? bank : (crop%2==0 ? 1 : -1);
        for (int x=4;x<=12;x++) for (int k=-7;k<=7;k++) {
            int h=naturalHeight(x,k);
            if (h<LO+1 || h>HI-1) continue;
            var base=world.getBlockAt(x,Y+h-1,z+k);
            var top=world.getBlockAt(x,Y+h,z+k);
            if (!base.getType().isSolid() || !top.isPassable() || top.isLiquid()) continue;
            int score=Math.abs(x-(kind.endsWith("GULLY") ? 6 : 8))*3+Math.abs(k-target)*4;
            if (!lava && !fuel(top)) score+=19;
            if (score>=best) continue;
            best=score;
            sx=x; sy=h; sz=k;
        }
        if (best==Integer.MAX_VALUE) throw new IllegalStateException("No dry starting cell on crop "+run);
    }

    private static boolean fuel(Block at) {
        for (int dx=-1;dx<=1;dx++) for (int dz=-1;dz<=1;dz++) for (int h=-1;h<=1;h++) {
            if ((dx!=0 || h!=0 || dz!=0) && at.getRelative(dx,h,dz).getType().isFlammable()) return true;
        }
        return false;
    }

    @Override void play(int t) {
        if (t==1) {
            world.getBlockAt(sx,Y+sy,z+sz).setType(lava?Material.LAVA:Material.FIRE,true);
            shots++;
        }
        // Separate stress test. Reproduce ignition on the last block of
        // litter before the gap, whether or not the wolf has reached it.
        if (kind.equals("RUSHGULLY") && t==32) {
            if (crop!=253 || sx!=5 || sy!=1 || sz!=4) throw new IllegalStateException("Unexpected bank");
            var fuel=world.getBlockAt(5,Y+1,z+3);
            if (fuel.getType()==Material.FIRE) lit=1;
            if (wolf.getBoundingBox().overlaps(org.bukkit.util.BoundingBox.of(fuel))) overlap=1;
            block(5,1,3,Material.FIRE);
            shots++;
        }
        // Recreate a flame observed just over the gap. Keep the original
        // ignition too. A wolf that never launches never triggers this edit.
        if ((raised || kind.equals("CROSSGULLY")) && placed==0 && ports==0 && wolf.isValid()) {
            if (crop!=(raised ? lava ? 257 : 234 : 2438) || sx!=6 || sy!=0 || sz!=(lava?-4:4))
                throw new IllegalStateException("Unexpected lip");
            if (wolf.isOnGround()) takeoff=0;
            else if (takeoff==0 && wolf.getX()>4.5 && wolf.getX()<7.5 && wolf.getY()>Y+.3
                    && wolf.getY()<Y+.5 && wolf.getVelocity().getY()>0) takeoff=t;
            // In the double-spread control, the inner bank caught fire one
            // tick before the paws cleared it. Record overlap independently.
            if (second && bankFire==0 && takeoff>0 && t==takeoff+1) {
                var lip=world.getBlockAt(6,Y,z+3);
                if (lip.getType()==Material.FIRE) bankLit=1;
                if (wolf.getBoundingBox().overlaps(org.bukkit.util.BoundingBox.of(lip))) bankOverlap=1;
                block(6,0,3,Material.FIRE);
                bankFire=t;
                shots++;
            }
            if (takeoff>0 && t-takeoff+1==fireAge()) {
                // Two natural fires caught the rear paws on the next row up.
                // Recreate them on the mirrored banks of the two original crops.
                int x=raised?6:7, h=raised?1:0, side=lava?-3:3;
                var gap=world.getBlockAt(x,Y+h,z+side);
                if (gap.getType()==Material.FIRE) lit=1;
                if (wolf.getBoundingBox().overlaps(org.bukkit.util.BoundingBox.of(gap))) overlap=1;
                block(x,h,side,Material.FIRE);
                placed=t;
                shots++;
            }
        }
        super.play(t);
    }

    private int fireAge() { return 3+Math.floorMod(run-crop,6); }

    boolean inside(Block b) {
        return b.getWorld()==world && b.getX()>=-6 && b.getX()<=23 && Math.abs(b.getZ()-z)<=9
                && b.getY()>=Y+LO && b.getY()<=Y+HI;
    }

    void spread(Block b,boolean liquid,int tick) {
        if (!inside(b)) return;
        if (liquid) flows++;
        else fires++;
        if (traced() || Boolean.getBoolean("trace") && System.getProperty("fixed.crop")!=null)
            app.getLogger().info("SPREAD "+kind+" "+run+" "+tick+" "+b.getX()
            +" "+(b.getY()-Y)+" "+(b.getZ()-z)+" "+(liquid ? "lava" : "fire"));
        if (wolf.isValid() && ports==0 && reached<0) {
            before++;
            var box=wolf.getBoundingBox();
            if (box.overlaps(org.bukkit.util.BoundingBox.of(b))) {
                occupied++;
                if (Boolean.getBoolean("trace")) app.getLogger().info("REACHED_BODY "+kind+" "+run+" "+tick+" at "
                    +b.getX()+" "+(b.getY()-Y)+" "+(b.getZ()-z));
            }
            if (box.getCenter().distanceSquared(b.getLocation().add(.5,.5,.5).toVector())<=9) close++;
        }
    }

    @Override void sample(int t) {
        super.sample(t);
        if (!wolf.isValid()) return;
        var box=wolf.getBoundingBox();
        for (int x=(int)Math.floor(box.getMinX()); x<=Math.floor(box.getMaxX()); x++)
            for (int y=(int)Math.floor(box.getMinY()+.001); y<=Math.floor(box.getMaxY()); y++)
                for (int k=(int)Math.floor(box.getMinZ()); k<=Math.floor(box.getMaxZ()); k++) {
                    var m=world.getBlockAt(x,y,k).getType();
                    if (m==Material.FIRE || m==Material.SOUL_FIRE || m==Material.LAVA) {
                        contact++;
                        longest=Math.max(longest,++streak);
                        return;
                    }
                }
        streak=0;
    }

    @Override String header() {
        return super.header()+",seedX,seedY,seedZ,spread,flow,propagating,advancing,within3,occupied,hotBox,thermalDamage,reunited"
            +(kind.equals("RUSHGULLY") ? ",alreadyLit,forcedOverlap,maxContact" : "")
            +(raised || kind.equals("CROSSGULLY") ? ",alreadyLit,forcedOverlap,maxContact,fireAge,placed,firstAir" : "")
            +(second ? ",bankFire,bankLit,bankOverlap" : "");
    }

    @Override String row() {
        return super.row()+","+sx+","+sy+","+sz+","+fires+","+flows+","+before+","+before+","+close
            +","+occupied+","+contact+","+f(thermal)+","+reached
            +(kind.equals("RUSHGULLY") ? ","+lit+","+overlap+","+longest : "")
            +(raised || kind.equals("CROSSGULLY") ? ","+lit+","+overlap+","+longest+","+fireAge()+","+placed
                +","+(placed>0 ? takeoff : 0) : "")
            +(second ? ","+bankFire+","+bankLit+","+bankOverlap : "");
    }
}
