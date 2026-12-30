package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;

/** Follow the tops of nearby shapes with ordinary walking input, keeping momentum over seams.
 * Only a short straight run is owned here. Turns and unknown terrain go back to the pathfinder. */
final class SurfaceRun {
    private long issued=-100, stride=-100, since, retry, probe;
    private Location anchor, destination;
    private boolean combat;
    private static final double STEP=.18;
    private static final int STRIDES=15;

    void reset() {
        issued=stride=-100;
        retry=probe=0;
        destination=anchor=null;
    }

    boolean steering(long now) { return now-stride<=1 && destination!=null; }

    private static boolean available(Companion c,boolean fighting) {
        var w=c.wolf;
        if (Trek.leads(c,c.app.time) || !RoutePilot.eligible(c,fighting) || c.motion.airborne() || c.retreating || c.restricted
                || c.emergencyRescue || c.transferring || c.fetch!=null || c.ownerSneaking()
                || c.app.time<c.recallUntil || c.sidestep.leads(c.app.time) || c.goal.route.active()
                || c.goal.route.leavingBanks(c.app.time)
                || c.rest.spot!=null || c.piglin.dodging(c.app.time)
                || c.app.cfg.meleeEntry && c.reflex.leads(c.app.time)) return false;
        return fighting ? w.getTarget() instanceof Mob : c.goal.followingOwner() && w.getTarget()==null;
    }

    /** Test a narrow ray first. A flat path never pays for a full sweep. */
    private static boolean near(Location a,double dx,double dz,double length) {
        var w=a.getWorld();
        int y=a.getBlockY(), lastX=Integer.MIN_VALUE,lastZ=Integer.MIN_VALUE;
        if (y<=w.getMinHeight() || y>=w.getMaxHeight()) return false;
        for (double s=0; s<=length; s+=.64) {
            int x=Location.locToBlock(a.getX()+dx*s), z=Location.locToBlock(a.getZ()+dz*s);
            if (x==lastX && z==lastZ) continue;
            lastX=x; lastZ=z;
            if (!w.isChunkLoaded(x>>4,z>>4)) return false;
            for (int h=y-1; h<=y; h++) {
                var cell=CollisionPlane.sample(w,x,h,z);
                if (cell.air) continue;
                if (Heat.burns(cell.type) || cell.liquid) return false;
                if (h==y && cell.fullCube() && offsetDoor(w,x,h,z,Math.abs(dx)>Math.abs(dz))) return true;
                // FineRoute can thread upright rods without losing speed to a jump.
                if (cell.type==Material.END_ROD && cell.boxes.length==1 && cell.boxes[0].getHeight()>.9
                        && (Math.abs(dx)>.90 && (rodGap(w,x,h,z-1) || rodGap(w,x,h,z+1))
                            || Math.abs(dz)>.90 && (rodGap(w,x-1,h,z) || rodGap(w,x+1,h,z)))) continue;
                if (cell.shaped() || WeakGround.is(cell.type) || cell.type==Material.POWDER_SNOW) return true;
            }
        }
        return false;
    }

    private static boolean rodGap(World w,int x,int y,int z) {
        if (!w.isChunkLoaded(x>>4,z>>4)) return false;
        var neighbour=CollisionPlane.sample(w,x,y,z);
        return neighbour.air || neighbour.type==Material.END_ROD && neighbour.boxes.length==1
            && neighbour.boxes[0].getHeight()>.9;
    }

    private static boolean offsetDoor(World w,int x,int y,int z,boolean east) {
        for (int j=-1;j<=1;j+=2) {
            int a=east?x:x+j, b=east?z+j:z;
            if (w.isChunkLoaded(a>>4,b>>4) && WorkSpace.doorway(CollisionPlane.sample(w,a,y,b).type)) return true;
        }
        return false;
    }

    boolean move(Companion c,Location from,Location end,boolean fighting) {
        long now=c.app.time;
        if (now<retry || now<probe || !Traversal.loaded(from) || !available(c,fighting)) return false;
        double d=Math.sqrt(Step.horizontal(from,end));
        if (d<(fighting ? 5.5 : 2.6) || d>48) return false;
        if (anchor==null || anchor.getWorld()!=from.getWorld() || now-issued>3 || anchor.distanceSquared(from)>.16) {
            anchor=from.clone();
            since=now;
        } else if (now-since>8) {
            reset();
            retry=now+12;
            return false;
        }
        boolean active=now-issued<=2 && destination!=null && combat==fighting && destination.getWorld()==end.getWorld()
            && destination.distanceSquared(end)<9;
        // The companion's tick may already have renewed the order before Paper calls the goal.
        if (active && stride==now && !c.wolf.getPathfinder().hasPath() && destination.distanceSquared(end)<.25) {
            issued=now;
            return true;
        }
        double x=(end.getX()-from.getX())/d, z=(end.getZ()-from.getZ())/d;
        if (!active) {
            if (!c.wolf.isOnGround()) return false;
            double look=c.wolf.getPathfinder().hasPath() ? 3.5 : 12;
            if (!near(from,x,z,Math.min(d-.5,look))) {
                if (!fighting && d>5 && c.motion.canCross() && bank(from,x,z)) {
                    if (!CollisionPlane.reserveLocalScan(c.app)) return false;
                    var plan=ObstacleJump.ascend(c,from,end,x,z,d);
                    if (plan!=null) return c.motion.ascend(from,plan);
                    return false;
                }
                probe=now+3;
                return false;
            }
        }
        if (!CollisionPlane.reserveLocalScan(c.app)) return false;
        combat=fighting;
        if (!run(c,from,end,d,x,z,active)) {
            destination=null;
            probe=now+2;
            return false;
        }
        destination=end.clone();
        issued=stride=now;
        return true;
    }

    private static boolean bank(Location from,double dx,double dz) {
        int y=from.getBlockY();
        World w=from.getWorld();
        if (y+2>=w.getMaxHeight() || from.getY()-y>.001) return false;
        for (double t=1;t<3.5;t+=.66) {
            int x=Location.locToBlock(from.getX()+t*dx),z=Location.locToBlock(from.getZ()+t*dz);
            if (!w.isChunkLoaded(x>>4,z>>4)) return false;
            var step=CollisionPlane.sample(w,x,y,z);
            if (step.air) continue;
            return step.fullCube() && !step.danger && CollisionPlane.sample(w,x,y+1,z).air
                && CollisionPlane.sample(w,x,y+2,z).air;
        }
        return false;
    }

    // A single MoveControl order lasts only one tick. Recheck the ground on the intervening
    // tick. Do not renew orders if the owner turned or another goal took the animal away.
    void maintain(Companion c,long now) {
        if (issued+1!=now || destination==null || c.wolf.getPathfinder().hasPath() || !available(c,combat)) return;
        var target=combat ? c.wolf.getTarget() : c.owner();
        if (target==null || !target.isValid() || target.getWorld()!=destination.getWorld()
                || c.wolf.getWorld()!=target.getWorld() || target instanceof Player p && WingLanding.waiting(p,now)) return;
        Location here=c.wolf.getLocation(), goal=target.getLocation();
        double d=Math.sqrt(Step.horizontal(here,goal));
        if (destination.distanceSquared(goal)>2.25 || d<(combat ? 6 : 3.2) || !Traversal.loaded(here)
                || !CollisionPlane.reserveLocalScan(c.app)) return;
        if (run(c,here,goal,d,(goal.getX()-here.getX())/d,(goal.getZ()-here.getZ())/d,true)) stride=now;
    }

    // A continuous line of iron bars can be walked lengthwise. It never
    // counts as a general landing pad, a jump target or room to fight.
    private static boolean railing(Companion c, Location from, Location end,
            double dx, double dz, double d, double speed) {
        boolean east = Math.abs(dx) > Math.abs(dz);
        double along = east ? dx : dz;
        if (Math.abs(along) < .94 || from.getY() - from.getBlockY() > .001
                || Math.abs(end.getY() - from.getY()) > .6) return false;
        int sign = along > 0 ? 1 : -1;
        double centre = (east ? from.getBlockZ() : from.getBlockX()) + .5;
        double offset = centre - (east ? from.getZ() : from.getX());
        World world = from.getWorld();
        int y = from.getBlockY() - 1;
        boolean found = false;
        // Check both connections, not merely a material or a thin post.
        var side = east ? org.bukkit.block.BlockFace.EAST : org.bukkit.block.BlockFace.SOUTH;
        for (int i = 0; i <= 2; i++) {
            int x = from.getBlockX() + (east ? i * sign : 0);
            int z = from.getBlockZ() + (east ? 0 : i * sign);
            if (!world.isChunkLoaded(x >> 4, z >> 4)) return false;
            var cell = CollisionPlane.sample(world, x, y, z);
            if (cell.fullCube() && !cell.danger) continue;
            if (cell.type != Material.IRON_BARS || cell.waterBlock()
                    || !(cell.block.getBlockData() instanceof org.bukkit.block.data.MultipleFacing bar)
                    || !bar.hasFace(side) || !bar.hasFace(side.getOppositeFace())) return false;
            found = true;
        }
        if (!found) return false;
        // Centre before committing to the thin part when the pack has
        // displaced this wolf towards a shoulder of the entry block.
        double advance = Math.abs(offset) > .25 ? 0 : Math.min(1.85, d - 1.1) * sign;
        Location aim = from.clone().add(east ? advance : offset, 0, east ? offset : advance);
        if (!c.motion.safeCombatPath(from, aim)) return false;
        double half = c.wolf.getWidth() * .5 - 1e-6;
        Location last = from;
        for (int i = 1; i <= 10; i++) {
            double f = i / 10.0;
            Location q = from.clone().add((aim.getX() - from.getX()) * f, 0, (aim.getZ() - from.getZ()) * f);
            if (!Traversal.loaded(q) || !world.getWorldBorder().isInside(q)
                    || !Landing.safeStep(q) || Landing.touchesSculk(q) || c.hazardAt(q)
                    || EdgeStop.support(q, half, q.getY()) < q.getY() - .001
                    || c.wolf.collidesAt(q) || Traversal.clips(last, q, half, c.wolf.getHeight())) return false;
            last = q;
        }
        return order(c, aim, Math.min(Pace.WALK, speed));
    }

    private boolean run(Companion c,Location from,Location end,double d,double x,double z,boolean active) {
        var w=c.wolf;
        double speed=combat ? Pace.WALK : c.goal.followSpeed(from,end);
        if (!w.isOnGround()) {
            // A descending tread can take a few ticks to reach. Never steer a knockback or a fall.
            if (!active || w.getFallDistance()>1.01 || w.getVelocity().getY()>.01 || w.getNoDamageTicks()>0) return false;
            if (!combat && coast(c,from,x,z)) return true;
            if (w.getFallDistance()>.65) return false;
            Location pad=Traversal.surface(c,from.clone().add(x*.62,0,z*.62),.55,1.01,true,false);
            return pad!=null && c.motion.safeCombatPath(from,pad) && order(c,pad,speed);
        }

        if (!combat && Passage.align(c,from,end,x,z,speed)) return true;
        if (!combat && railing(c,from,end,x,z,d,speed)) return true;

        Location last=from;
        double clear=0;
        boolean feature=false;
        int count=(int)Math.min(STRIDES,Math.floor((d-.6)/STEP));
        for (int i=1; i<=count; i++) {
            Location q=from.clone().add(x*i*STEP,0,z*i*STEP);
            q.setY(last.getY());
            // The ground flag can survive for one tick after the last paw cleared
            // the upper half of a stair. The first sample can then be two half-steps
            // lower. Only accept that drop at an already committed walking pace.
            double down=i==1 && active && w.getNoDamageTicks()==0 ? 1.01 : .60;
            Location top=Traversal.surface(c,q,.6,down,true,false);
            if (top==null || Landing.touchesSculk(top) || Traversal.clips(last,top,w.getWidth()*.5,w.getHeight())
                    || !c.motion.safePath(last,top)) break;
            if (top.getY()>last.getY()+.0001 && w.collidesAt(last.clone().add(0,top.getY()-last.getY(),0))) break;
            feature |= Math.abs(top.getY()-last.getY())>.0001;
            last=top;
            clear=i*STEP;
        }
        if (clear<1.36 && clear+STEP<=count*STEP+.001 && d>=3.1) {
            var plan=ObstacleJump.plan(c,from,end,x,z,d);
            if (plan!=null) return c.motion.launch(from,plan,true);
            if (c.app.cfg.jump && ObstacleJump.lineUp(c,from,x,z,speed)) return true;
            if (WeakGround.stride(c,from,end,x,z,speed)) return true;
        }
        if (clear<.52 || !c.motion.safeCombatPath(from,last)) return false;
        if (!feature && !near(from,x,z,Math.min(d-.5,12))) return false;
        // Supplying a high target here makes vanilla jump at the upper half of a stair.
        last.setY(from.getY());
        return order(c,last,speed);
    }

    /** Keep a running start on the next terrace without taking over the walking path. */
    static void descend(Companion c, Player owner) {
        var w=c.wolf;
        if (w.isOnGround() || owner==null || w.getWorld()!=owner.getWorld() || w.getNoDamageTicks()>0
                || w.getFallDistance()<.01 || w.getFallDistance()>1 || !w.getPathfinder().hasPath()
                || !available(c,false) || WingLanding.waiting(owner,c.app.time)) return;
        Location from=w.getLocation(), goal=owner.getLocation();
        double height=from.getY()-from.getBlockY();
        // Walked off an integer-height top. Do not steer the descent from a jump.
        if (Math.abs(height+w.getFallDistance()-1)>.01 || w.getVelocity().getY()>=0) return;
        double d=Math.sqrt(Step.horizontal(from,goal));
        if (d<6 || d>48 || !CollisionPlane.reserveLocalScan(c.app)) return;
        coast(c,from,(goal.getX()-from.getX())/d,(goal.getZ()-from.getZ())/d);
    }

    /** Keep momentum down a flight of steps with the same air control as Trek.coast.
     * A continuous dry stairway under the paws is required, including the run-out. */
    private static boolean coast(Companion c, Location from, double dx, double dz) {
        var v=c.wolf.getVelocity();
        double pace=v.getX()*dx+v.getZ()*dz;
        if (pace<.09 || pace>.34 || Math.abs(v.getX()*dz-v.getZ()*dx)>.08) return false;
        Location last=Traversal.surface(c,from,.03,1.01,true,false);
        if (last==null || Landing.touchesSculk(last)) return false;
        double high=from.getY();
        for (int i=1;i<=8;i++) {
            Location q=from.clone().add(dx*.19*i,0,dz*.19*i);
            q.setY(last.getY());
            Location next=Traversal.surface(c,q,.60,.60,true,false);
            if (next==null || next.getY()<from.getY()-1.55 || Landing.touchesSculk(next)
                    || !c.motion.safePath(last,next) || Traversal.clips(last,next,c.wolf.getWidth()*.5,c.wolf.getHeight()))
                return false;
            high=Math.max(high,next.getY());
            last=next;
        }
        if (!c.motion.safeCombatPath(from,last) || !Footing.clear(from,last)
                || !LowStep.clearance(c,from,last,high,high+c.wolf.getHeight())) return false;
        double wanted=Math.min(.32,pace*1.7);
        c.wolf.setVelocity(Motion.steerAir(v,new org.bukkit.util.Vector(dx*wanted,0,dz*wanted),.06));
        return true;
    }

    static boolean order(Companion c,Location aim,double speed) {
        var nav=c.wolf.getPathfinder();
        if (nav.hasPath()) nav.stopPathfinding();
        return Precision.steer(c.wolf,aim,speed);
    }
}
