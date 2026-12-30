package dev.trailfang;

import dev.trailfang.RouteSearch.Pad;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;

/**
 * A search owns a small, lazy snapshot of dry columns. Retain only primitive classifications,
 * never live blocks, ticketed chunks or collision shapes. All executed legs are checked live.
 */
final class RouteGround implements RouteSearch.Ground {
    private static final byte AIR = -1, SOLID = -2, BLOCKED = -3, HOT = -4, DOOR_X = -5, DOOR_Z = -6;
    private static final int BELOW = 21, ABOVE = 11;
    // 24 blocks to the destination, nine for detours, plus rounding and shoulder probes.
    private static final int RADIUS = 38;
    private final byte[][][] columns = new byte[2*RADIUS+1][][];
    private final int left, north;
    private final World world;
    private final Companion pet;
    private final boolean wide;
    private final Heat.Banks banks;
    private final int origin;
    private final double half, height;

    RouteGround(Companion c, Location from, boolean wide, Heat.Banks banks) {
        this.banks=banks;
        this.wide = wide;
        pet = c;
        world = from.getWorld();
        origin = from.getBlockY();
        left = from.getBlockX()-RADIUS;
        north = from.getBlockZ()-RADIUS;
        half = c.wolf.getWidth() * .5 + .035;
        height = c.wolf.getHeight();
    }

    static Location at(World world, Pad p, boolean wide) {
        double offset = wide ? 0 : .5;
        return new Location(world,p.x()+offset,p.y()/16.0,p.z()+offset);
    }

    Pad at(Location point) {
        int h = (int)Math.round(point.getY()*16);
        double offset = wide ? .5 : 0;
        Pad p = stand(Location.locToBlock(point.getX()+offset),h,Location.locToBlock(point.getZ()+offset));
        return p != null && Math.abs(p.y()-h) <= 1 ? p : null;
    }

    private int tile(int x, int y, int z) {
        int i = y - origin + BELOW;
        if (i < 0 || i > BELOW+ABOVE || y < world.getMinHeight() || y >= world.getMaxHeight()) return BLOCKED;
        int u = x-left, v = z-north;
        if (u<0 || v<0 || u>2*RADIUS || v>2*RADIUS) return BLOCKED;
        if (columns[u]==null) columns[u] = new byte[2*RADIUS+1][];
        byte[] column = columns[u][v];
        if (column == null) {
            if (!world.getWorldBorder().isInside(new Location(world, x+.5, y, z+.5))) return BLOCKED;
            column = new byte[BELOW+ABOVE+1];
            columns[u][v] = column;
        }
        if (column[i] != 0) return column[i];
        if (!world.isChunkLoaded(x>>4, z>>4)) return BLOCKED;
        return column[i] = classify(CollisionPlane.sample(world, x, y, z));
    }

    private byte classify(CollisionPlane.Cell cell) {
        if (cell.air) return AIR;
        Material m = cell.type;
        // A bank detour must also leave room beside a second, weaker hot patch.
        // Otherwise the live paw check rejects the corner halfway through the turn.
        if (Heat.burns(m) || banks!=null && WeakGround.is(m)) return HOT;
        if (cell.danger || cell.liquid || m == Material.SCULK_SENSOR || m == Material.SCULK_SHRIEKER
                || m == Material.CALIBRATED_SCULK_SENSOR || m == Material.SLIME_BLOCK
                || m == Material.HONEY_BLOCK || m == Material.ICE || m == Material.PACKED_ICE
                || m == Material.BLUE_ICE || m == Material.FROSTED_ICE) return BLOCKED;
        if (cell.fullCube()) return 16;
        if (cell.waterBlock()) return BLOCKED;
        if (cell.passable && cell.boxes.length == 0) return AIR;
        // An open door still has a leaf. Admit only the axis of the opening, never a diagonal.
        if (!wide && m.name().endsWith("_DOOR")
                && cell.block.getBlockData() instanceof org.bukkit.block.data.type.Door door && door.isOpen()) {
            for (var box : cell.boxes)
                if (box.getMinX()<.5+half-.03 && box.getMaxX()>.5-half+.03
                        && box.getMinZ()<.5+half-.03 && box.getMaxZ()>.5-half+.03) return SOLID;
            return door.getFacing().getModX()!=0 ? DOOR_X : DOOR_Z;
        }
        if (cell.boxes.length == 1) {
            var b = cell.boxes[0];
            if (b.getMinX() <= .5-half && b.getMinZ() <= .5-half && b.getMaxX() >= .5+half
                    && b.getMaxZ() >= .5+half && b.getMaxY() <= 1 && Traversal.support(m,b)) {
                int h = (int)Math.round(b.getMaxY()*16);
                if (h > 0 && Math.abs(h/16.0-b.getMaxY()) < .001) return (byte)h;
            }
        }
        if (!wide && cell.boxes.length>1) return composite(m,cell.boxes,half);
        return SOLID;
    }

    // A stair tread carries two paws at its upper level and the rest no more than
    // one ordinary step below. Do not fill in a missing corner or stand on a post.
    static byte composite(Material m,org.bukkit.util.BoundingBox[] boxes,double half) {
        double top=0;
        for (var box : boxes) top=Math.max(top,box.getMaxY());
        int cap=(int)Math.round(top*16);
        if (cap<=0 || cap>16 || Math.abs(top-cap/16.0)>.001) return SOLID;
        int paws=0;
        for (int i=0; i<=4; i++) {
            double x=i==0 ? .5 : .5+(i<=2 ? -half : half);
            double z=i==0 ? .5 : .5+((i&1)==0 ? -half : half);
            double y=0;
            for (var b : boxes)
                if (b.getMinX()<=x && b.getMaxX()>=x && b.getMinZ()<=z && b.getMaxZ()>=z
                        && Traversal.support(m,b)) y=Math.max(y,b.getMaxY());
            if (y==0 || top-y>.6 || i==0 && y!=top) return SOLID;
            if (i!=0 && y==top) paws|=1<<(i-1);
        }
        // Two diagonal high points do not form a usable tread.
        return Integer.bitCount(paws)>=2 && paws!=0b1001 && paws!=0b0110 ? (byte)cap : SOLID;
    }

    // Where a normal path hugs fire, try the intersections of four dry blocks. Even a two-block
    // strip has a centreline here. This mode admits no gap jumps or changes of level.
    @Override public Pad stand(int x, int h, int z) {
        Pad p = top(x,h,z);
        if (p == null || banks!=null && banks.covers(x,p.y()>>4,z)) return null;
        if (!wide) {
            // Reject hot shoulders while planning. Discovering an unusable lip in
            // the last stride sends the native pathfinder back to the same edge.
            return hotLip(p) ? null : p;
        }
        if (p.y() != h) return null;
        for (int a = x-1; a <= x; a++) for (int b = z-1; b <= z; b++) {
            if (a == x && b == z) continue;
            Pad next = top(a,h,b);
            if (next == null || next.y() != h) return null;
        }
        return p;
    }

    private Pad top(int x, int h, int z) {
        for (int y = (h+15)>>4; y >= (h-17)>>4; y--) {
            int cap = tile(x,y,z);
            if (cap <= 0) continue;
            int top = 16*y+cap;
            if (Math.abs(top-h)>16 || Math.abs(top-16*origin)>7*16) continue;
            int body=tile(x,y+1,z);
            if ((body==AIR || cap==16 && (body==DOOR_X || body==DOOR_Z))
                    && (cap/16.0+height <= 2 || tile(x,y+2,z) == AIR))
                return new Pad(x,top,z);
        }
        return null;
    }

    @Override public boolean walk(Pad a, Pad b) {
        int first=tile(a.x(),a.y()>>4,a.z()), next=tile(b.x(),b.y()>>4,b.z());
        if ((first==DOOR_X || next==DOOR_X) && a.z()!=b.z()
                || (first==DOOR_Z || next==DOOR_Z) && a.x()!=b.x()) return false;
        if (a.x() != b.x() && a.z() != b.z()) {
            if (a.y() != b.y() || wide && (turnCost(a)>1 || turnCost(b)>1)) return false;
            Pad p = stand(a.x(),a.y(),b.z()), q = stand(b.x(),a.y(),a.z());
            if (p == null || q == null || p.y() != a.y() || q.y() != a.y()) return false;
        }
        if (a.y() == b.y()) return true;
        double top = Math.max(a.y(),b.y())/16.0;
        double roof = (b.y()-a.y()>9 ? a.y()/16.0+1.30 : top) + height;
        int last = Location.locToBlock(roof-1e-5);
        if (space(a.x(),a.z(),a.y(),last) && space(b.x(),b.z(),b.y(),last)) return true;
        // Under a flat canopy the head can meet the underside on the way up. A wolf
        // still fits on the next full tread. This is a normal step, never a gap.
        return b.y()==a.y()+16 && (a.y()&15)==0 && height<.96 && last==(a.y()>>4)+2
            && stepRoof(a,last) && stepRoof(b,last);
    }

    private boolean stepRoof(Pad p,int last) {
        int roof=tile(p.x(),last,p.z());
        return (roof==AIR || roof==16) && space(p.x(),p.z(),p.y(),last-1);
    }

    private boolean space(int x, int z, int top, int last) {
        for (int y = (top+15)>>4; y <= last; y++) if (tile(x,y,z) != AIR) return false;
        return true;
    }

    @Override public boolean gap(int x, int h, int z) {
        int y = h>>4;
        return tile(x,y,z) == AIR && tile(x,y-1,z) == AIR && tile(x,y-2,z) == AIR;
    }

    // A mob slows to turn. Avoid doing so within a fluid warning radius when there
    // is space to make the turn earlier. The live escape and braking rules still run.
    @Override public double turnCost(Pad a) {
        if (!wide) return .14;
        int y = a.y() >> 4;
        for (int x=a.x()-2; x<=a.x()+1; x++) for (int z=a.z()-2; z<=a.z()+1; z++) {
            if (tile(x,y,z)==HOT || tile(x,y-1,z)==HOT) return 4;
        }
        return .35;
    }

    @Override public boolean arc(Pad a, Pad b) {
        int apex = Location.locToBlock(a.y()/16.0 + 1.30 + height);
        int top = Math.max(a.y(), b.y());
        int foot = a.y()>>4;
        boolean covered = false;
        for (int x = Math.min(a.x(),b.x()); x <= Math.max(a.x(),b.x()); x++) {
            for (int z = Math.min(a.z(),b.z()); z <= Math.max(a.z(),b.z()); z++) {
                if (!Traversal.crosses(a.x()+.5-x,a.z()+.5-z,b.x()-a.x(),b.z()-a.z(),
                        -half,-half,1+half,1+half)) continue;
                if (!space(x,z,top,apex)) {
                    if (tile(x,apex,z) <= 0 || !space(x,z,top,apex-1)) return false;
                    covered = true;
                }
                // A low obstacle is also unsafe if it hides fire, flowing lava or a liquid landing.
                for (int y = ((top+15)>>4) - 1; y >= foot-12; y--) {
                    int t = tile(x,y,z);
                    if (t < 0 && t != AIR || t > 0 && 16*y+t > top) return false;
                    if (t > 0) break;
                }
            }
        }
        if (!covered) return true;
        Location from=at(world,a,false), to=at(world,b,false);
        int ticks=Crossing.flight((b.y()-a.y())/16.0);
        return Crossing.canopy(pet,from,to,ticks) || Crossing.forwardLip(pet,from,to,ticks)!=null;
    }

    // A lateral flow or ignition can move one block before the far lip is reached.
    private boolean hotLip(Pad pad) {
        int y=pad.y()>>4;
        for (int x=pad.x()-1;x<=pad.x()+1;x++) for (int z=pad.z()-1;z<=pad.z()+1;z++)
            if (tile(x,y,z)==HOT || tile(x,y-1,z)==HOT || tile(x,y+1,z)==HOT) return true;
        return false;
    }
}
