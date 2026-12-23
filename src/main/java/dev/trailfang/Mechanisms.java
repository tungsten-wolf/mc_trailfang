package dev.trailfang;

import java.util.*;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.data.Ageable;
import org.bukkit.entity.EntityType;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.type.Door;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.util.BoundingBox;

/** A withdrawn piston or a plate between doors can leave an apparently
 * walkable square that disappears before the wolf can cross it. */
final class Mechanisms {
    private record Cell(UUID world,int x,int y,int z) {}
    private record Stroke(Cell cell,long tick,long until,BoundingBox box,boolean unstable) {}
    private final Map<Cell,Stroke> recent=new LinkedHashMap<>();
    private static final int LIMIT=96;
    private static final BlockFace[] SIDES={BlockFace.NORTH,BlockFace.EAST,BlockFace.SOUTH,BlockFace.WEST};

    static int memory(long period) {
        return period>0 && period<=30?(int)Math.clamp(period*2+4,14,40):14;
    }

    void expire(long t) {
        if(!recent.isEmpty())recent.values().removeIf(h -> t>h.until);
    }

    void extended(BlockPistonExtendEvent e,long t) {
        var face=e.getDirection();
        if(face.getModY()!=0)return;
        note(e.getBlock(),face,t);
        for(Block moved:e.getBlocks())note(moved,face,t);
    }

    private void note(Block base,BlockFace face,long t) {
        World w=base.getWorld();
        int dx=face.getModX(),dz=face.getModZ();
        int x=base.getX()+dx,y=base.getY(),z=base.getZ()+dz;
        if(!w.isChunkLoaded((x+dx)>>4,(z+dz)>>4) || y<w.getMinHeight()+2 || y>=w.getMaxHeight()-1)return;
        var key=new Cell(w.getUID(),x,y,z);
        Stroke last=recent.remove(key);
        var beyond=w.getBlockAt(x+dx,y,z+dz);
        // A solid stop or a safe landing one step down is not a cliff.
        if(!Landing.danger(beyond.getType()) && (!beyond.isPassable() ||
                floor(beyond.getRelative(BlockFace.DOWN)) ||
                beyond.getRelative(BlockFace.DOWN).isPassable() &&
                !Landing.danger(beyond.getRelative(BlockFace.DOWN).getType()) &&
                floor(beyond.getRelative(BlockFace.DOWN,2))))return;
        if(recent.size()>=LIMIT)recent.remove(recent.keySet().iterator().next());
        recent.put(key,new Stroke(key,t,t+memory(last==null?0:t-last.tick),
                new BoundingBox(x-.39,y-.84,z-.39,x+1.39,y+1,z+1.39),false));
    }

    private static boolean floor(Block b) {
        return !Landing.danger(b.getType()) && Traversal.footing(b);
    }

    static boolean seals(BlockFace side,BlockFace facing,Door.Hinge hinge) {
        int sign=hinge==Door.Hinge.LEFT?1:-1;
        return side.getModX()==-sign*facing.getModZ() && side.getModZ()==sign*facing.getModX();
    }

    // Check the actual powered orientation, not the name or current open flag.
    // Walking past an ordinary doorway or standing on a loose plate is fine.
    private static boolean cage(Block plate) {
        for(var side:SIDES) {
            if(!plate.getWorld().isChunkLoaded((plate.getX()+side.getModX())>>4,
                    (plate.getZ()+side.getModZ())>>4))return false;
            if(!(plate.getRelative(side).getBlockData() instanceof Door d) ||
                    d.getHalf()!=Bisected.Half.BOTTOM || !seals(side,d.getFacing(),d.getHinge()))return false;
        }
        return true;
    }

    // A gravity block perched on a banner or a sign over a shaft can
    // disappear as a group. Ordinary sand on a beach is still solid ground.
    static boolean loose(Block floor) {
        var type=floor.getType();
        if(type!=Material.BRITTLE_ICE && !type.hasGravity() ||
                floor.getY()<floor.getWorld().getMinHeight()+2)return false;
        var support=floor.getRelative(BlockFace.DOWN);
        if(type==Material.BRITTLE_ICE){
            // A scheduled crack can finish even if the rule changes.
            if(support.getType()!=Material.BRITTLE_ICE && floor(support))return false;
            if(floor.getBlockData() instanceof Ageable age && age.getAge()>0)return true;
            return !Boolean.FALSE.equals(floor.getWorld().getGameRuleValue(GameRule.MOB_GRIEFING)) &&
                    !Tag.ENTITY_TYPES_DOES_NOT_BREAK_BRITTLE_ICE.isTagged(EntityType.WOLF);
        }
        if(!support.isPassable() || support.isLiquid())return false;
        var below=support.getRelative(BlockFace.DOWN);
        return below.isPassable() && !below.isLiquid();
    }

    private void inspect(Location a,long t) {
        var w=a.getWorld();
        int y=a.getBlockY();
        if(y<=w.getMinHeight() || y>=w.getMaxHeight()-1)return;
        for(int x=a.getBlockX()-2;x<=a.getBlockX()+2;x++)
            for(int z=a.getBlockZ()-2;z<=a.getBlockZ()+2;z++) {
                if(!w.isChunkLoaded(x>>4,z>>4))continue;
                var b=w.getBlockAt(x,y,z);
                boolean door=b.getType().name().endsWith("_PRESSURE_PLATE") && cage(b);
                if(!door && !loose(w.getBlockAt(x,y-1,z)))continue;
                var key=new Cell(w.getUID(),x,y,z);
                double r=door?.47:.34;
                recent.remove(key);
                if(recent.size()>=LIMIT)recent.remove(recent.keySet().iterator().next());
                recent.put(key,new Stroke(key,t,t+12,new BoundingBox(x-r,y-.7,z-r,x+1+r,y+1.8,z+1+r),!door));
            }
    }

    // A route may leave the stroke, but never enter or cross it. Test the
    // whole segment, including shortcuts where Paper skipped a grid node.
    static boolean crosses(BoundingBox box,Location a,Location b) {
        if(box.contains(b.toVector()))return true;
        var start=a.toVector();
        var v=b.toVector().subtract(start);
        if(box.contains(start))return v.dot(start.subtract(box.getCenter()))<0;
        return v.lengthSquared()>1.e-8 && box.rayTrace(start,v,v.length())!=null;
    }

    private static boolean unstable(Location a) {
        return Traversal.loaded(a) && a.getBlockY()>a.getWorld().getMinHeight() &&
                loose(a.getBlock().getRelative(BlockFace.DOWN));
    }

    // A wolf can be pushed onto cracking ice. Permit a straight exit
    // through this same patch, ending on a verified, solid square.
    private static boolean leaving(Location a,Location b) {
        if(a.distanceSquared(b)>19 || Math.abs(a.getY()-b.getY())>.06 ||
                a.getBlockX()!=b.getBlockX() && a.getBlockZ()!=b.getBlockZ() ||
                !unstable(a) || !Traversal.loaded(b) || unstable(b) ||
                !floor(b.getBlock().getRelative(BlockFace.DOWN)))return false;
        int dx=Integer.compare(b.getBlockX(),a.getBlockX()),dz=Integer.compare(b.getBlockZ(),a.getBlockZ());
        int length=Math.abs(a.getBlockX()-b.getBlockX())+Math.abs(a.getBlockZ()-b.getBlockZ());
        for(int n=1;n<length;n++)if(!unstable(a.clone().add(dx*n,0,dz*n)))return false;
        return true;
    }

    private Stroke obstruction(Location a,Location b) {
        if(recent.isEmpty() || b==null || a.getWorld()!=b.getWorld())return null;
        for(var h:recent.values()) {
            var k=h.cell;
            if(Math.abs(a.getX()-k.x-.5)>12 || Math.abs(a.getZ()-k.z-.5)>12 ||
                    Math.abs(a.getY()-k.y)>2 || !k.world.equals(a.getWorld().getUID()))continue;
            if(crosses(h.box,a,b) && !(h.unstable && leaving(a,b)))return h;
        }
        return null;
    }

    boolean clear(Location a,Location b) {return obstruction(a,b)==null;}

    /** A bounded, flat detour around a cycling piston. The next step is
     * rechecked on every tick and other combat decisions resume after it. */
    static final class Passage {
        private static final int[][] DIR={{1,0},{-1,0},{0,1},{0,-1}};
        private Cell gate;
        private long retry,until,check;
        private int x,y,z;
        private final Deque<Location> turns=new ArrayDeque<>();
        private Location target;

        void reset() {gate=null;target=null;turns.clear();retry=until=0;}

        private record Point(Location at,Point prev) {}
        private static boolean step(Companion c,Player p,Location a,Location b) {
            return Traversal.loaded(b) && Stride.dry(c,p,b,null) && !Landing.touchesSculk(b) &&
                    !c.hazardAt(b) && Stride.clear(c,p,a,b) && Bypass.walk(c,a,b)!=null;
        }

        private void find(Companion c,Player p,Location a,Location b,Stroke h,long t) {
            if(t<retry || !c.app.reservePath())return;
            retry=t+12;
            var queue=new ArrayDeque<Point>();
            var seen=new HashSet<Long>();
            queue.add(new Point(a,null));
            // Look for a way past, not a route all the way into the player's reach.
            var dir=b.toVector().subtract(a.toVector()).setY(0);
            if(dir.lengthSquared()<.001)return;
            dir.normalize();
            while(!queue.isEmpty() && seen.size()<112) {
                Point v=queue.remove();
                var u=v.at;
                if(v.prev!=null && u.toVector().subtract(h.box.getCenter()).dot(dir)>1.6 &&
                        c.app.mechanisms.clear(u,b)) {
                    do { turns.addFirst(v.at);v=v.prev; } while(v.prev!=null);
                    target=b.clone();until=t+90;
                    return;
                }
                for(var side:DIR) {
                    int x=u.getBlockX()+side[0],z=u.getBlockZ()+side[1];
                    if(Math.abs(x-h.cell.x)>6 || Math.abs(z-h.cell.z)>6 ||
                            !seen.add(((long)x<<32) ^ (z&0xffffffffL)))continue;
                    var next=new Location(a.getWorld(),x+.5,a.getY(),z+.5);
                    if(step(c,p,u,next))queue.add(new Point(next,v));
                }
            }
        }

        private boolean getOff(Companion c,Pack.State s,Player p,Location a,long t) {
            Location best=null;
            double gap=Double.POSITIVE_INFINITY;
            for(var side:SIDES){
                for(int n=1;n<=4;n++){
                    var q=a.toBlockLocation().add(.5+side.getModX()*n,0,.5+side.getModZ()*n);
                    if(!Traversal.loaded(q))break;
                    if(unstable(q))continue;
                    double cost=q.distanceSquared(a)+Evasion.crowd(c,q,t);
                    if(cost<gap && step(c,p,a,q)){best=q;gap=cost;}
                    break;
                }
            }
            if(best==null)return false;
            reset();
            return s.support.guard(c,s,p,a,best,c.wolf.getPathfinder(),t);
        }

        boolean avoid(Companion c,Pack.State s,Player p,Location a,Location b,long t) {
            var watch=c.app.mechanisms;
            if(watch==null)return false;
            if(t>=check || x!=a.getBlockX() || y!=a.getBlockY() || z!=a.getBlockZ()) {
                x=a.getBlockX();y=a.getBlockY();z=a.getBlockZ();check=t+8;
                watch.inspect(a,t);
            }
            if(watch.recent.isEmpty()) {
                if(gate!=null)reset();
                return false;
            }
            if(unstable(a) && AfterRetreat.ready(c,s,p,a,t,true) && !Reputation.intervening(c) &&
                    getOff(c,s,p,a,t))return true;
            var prev=gate==null?null:watch.recent.get(gate);
            if(gate!=null && prev==null || target!=null && (target.getWorld()!=b.getWorld() ||
                    target.distanceSquared(b)>6.25 || t>until))reset();
            var h=turns.isEmpty()?watch.obstruction(a,b):prev;
            if(h==null)h=watch.obstruction(a,s.goal);
            if(h==null)h=watch.obstruction(a,a.clone().add(c.wolf.getVelocity().setY(0).multiply(5)));
            if(h==null || !h.cell.world.equals(a.getWorld().getUID()) ||
                    h.box.getCenter().distanceSquared(a.toVector())>49 ||
                    !AfterRetreat.ready(c,s,p,a,t,true) || Reputation.intervening(c))return false;
            if(!h.cell.equals(gate)){reset();gate=h.cell;}
            if(turns.isEmpty())find(c,p,a,b,h,t);
            var nav=c.wolf.getPathfinder();
            while(!turns.isEmpty() && a.distanceSquared(turns.peek())<.056)turns.remove();
            if(!turns.isEmpty()) {
                var next=turns.peek();
                if(step(c,p,a,next))return s.support.guard(c,s,p,a,next,nav,t);
                turns.clear();
            }
            if(watch.clear(a,b) && watch.clear(a,s.goal) &&
                    watch.clear(a,a.clone().add(c.wolf.getVelocity().setY(0).multiply(5)))){
                reset();return false;
            }
            // Leave braking room and a clear square behind the front wolf.
            var away=a.toVector().subtract(h.box.getCenter()).setY(0);
            double d=away.length();
            if(d<.01 || d>2.3)return s.support.guard(c,s,p,a,null,nav,t);
            var back=a.clone().add(away.multiply((2.5-d)/d));
            if(!step(c,p,a,back))back=null;
            return s.support.guard(c,s,p,a,back,nav,t);
        }
    }
}
