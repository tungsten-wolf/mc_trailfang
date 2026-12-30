package dev.trailfang;

import java.util.*;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;

/** Local path through offset stems and short dry ledges. The search axes are
 * cut at the real collision boundaries after allowing for the wolf's width.
 * Therefore even the thin open interval between two stems gets a centreline. */
final class FineRoute {
    private static final double EPS=.00001, RANGE=5.75;
    private Location target,turn,anchor,entry;
    private long next,issued=-999,since;
    private long interrupted=Long.MIN_VALUE;
    boolean interrupted(long tick){return interrupted==tick;}
    boolean guiding(long now) { return following && turn!=null && now-issued<=2; }
    private boolean corner;
    private double pace;
    private Location seenBank;
    private UUID chasing;
    private boolean following,leaving;
    private int lastSides;
    private long contactTick=-999;

    private boolean prepare(Companion c,int sides){
        int keep=Brush.contact(c,lastSides);
        lastSides=keep|sides;
        contactTick=c.app.time;
        return Coat.press(c.wolf,lastSides);
    }

    private record Rect(double left,double north,double right,double south){}
    private record Node(int index,double cost) implements Comparable<Node>{
        public int compareTo(Node other){return Double.compare(cost,other.cost);}
    }
    private record Way(Location at,boolean corner,int sides){}

    private static Way test(Companion c,Location from,Location wish,boolean corner){
        var at=Traversal.across(c,from,wish);
        if(at!=null)return new Way(at,corner,0);
        int sides=Brush.lane(c,from,wish);
        return sides<0?null:new Way(wish,corner,sides);
    }

    // When a turn falls inside a stem, keep walking along the side
    // already touched. Never cross a new face or turn back before a jam.
    private Way skim(Companion c,Location from,Location end){
        int sides=Brush.contact(c,lastSides);
        if(sides==0 || Math.abs(from.getY()-end.getY())>EPS)return null;
        boolean alongZ=(sides&(Brush.WEST|Brush.EAST))!=0;
        double dx=end.getX()-from.getX(),dz=end.getZ()-from.getZ();
        double forward=alongZ?dz:dx;
        if(Math.abs(forward)<.35)return null;
        for(double reach:new double[]{.71,.92,.52,.30}){
            if(reach>Math.abs(forward)+.1)continue;
            double d=Math.copySign(reach,forward);
            var out=from.clone().add(alongZ?0:d,0,alongZ?d:0);
            if(!Traversal.loaded(out) || c.wolf.collidesAt(out))continue;
            int needed=Brush.lane(c,from,out);
            if(needed>0 && (needed&~sides)==0)return new Way(out,true,needed);
        }
        return null;
    }

    // Decide cheaply before allocating a graph, also when navigation
    // failed several blocks before the first thin obstruction.
    private static boolean relevant(Location from,Location to,double half){
        double x=from.getX(),z=from.getZ(),dx=to.getX()-x,dz=to.getZ()-z;
        double scale=Math.min(1,RANGE/Math.max(.01,Math.hypot(dx,dz)));
        dx*=scale;dz*=scale;
        var world=from.getWorld();
        int y=from.getBlockY();
        for(int i=Location.locToBlock(Math.min(x,x+dx)-half);i<=Location.locToBlock(Math.max(x,x+dx)+half);i++)
            for(int k=Location.locToBlock(Math.min(z,z+dz)-half);k<=Location.locToBlock(Math.max(z,z+dz)+half);k++){
                if(!Traversal.crosses(x,z,dx,dz,i-half,k-half,i+1+half,k+1+half) ||
                        !world.isChunkLoaded(i>>4,k>>4))continue;
                Block b=world.getBlockAt(i,y,k);
                Material m=b.getType();
                // Hinges already have their own alignment, opening and jam logic.
                if(m.isAir() || b.isLiquid() || m.name().endsWith("_DOOR") ||
                        m.name().endsWith("_TRAPDOOR") || m.name().endsWith("_FENCE_GATE"))continue;
                for(var box:b.getCollisionShape().getBoundingBoxes()){
                    if(LowStep.low(b,box) && LowStep.shortRise(box.getMaxY()) ||
                            Math.min(box.getWidthX(),box.getWidthZ())<.5 && box.getMaxY()>.6)return true;
                }
            }
        return false;
    }

    private static final class Map2d {
        private final Location from,to;
        private final double half,height,x,z,minX,maxX,minZ,maxZ;
        private final List<Rect> walls=new ArrayList<>();
        private final boolean brush;
        private double[] xs,zs;
        private int width,home;
        private int[] prev;

        Map2d(Companion c,Location here,Location end){
            from=here;to=end;x=here.getX();z=here.getZ();
            brush=c.wolf.getWidth()>=.45 && Coat.available(c.wolf);
            half=c.wolf.getWidth()*.5-EPS;height=c.wolf.getHeight();
            minX=Math.max(x-RANGE,Math.min(x,end.getX())-2.1);
            maxX=Math.min(x+RANGE,Math.max(x,end.getX())+2.1);
            minZ=Math.max(z-RANGE,Math.min(z,end.getZ())-2.1);
            maxZ=Math.min(z+RANGE,Math.max(z,end.getZ())+2.1);
        }
        private void wall(double a,double b,double c,double d){
            if(a-half>=maxX || b-half>=maxZ || c+half<=minX || d+half<=minZ)return;
            walls.add(new Rect(a-half,b-half,c+half,d+half));
        }
        private void cell(int i,int y,int k){
            var world=from.getWorld();
            if(!world.isChunkLoaded(i>>4,k>>4)){wall(i,k,i+1,k+1);return;}
            var under=CollisionPlane.sample(world,i,y-1,k);
            if(under.danger || !under.footing()){
                wall(i,k,i+1,k+1);return;
            }
            var cell=CollisionPlane.sample(world,i,y,k);
            Block b=cell.block;
            Material m=cell.type;
            if(cell.air)return;
            if(cell.liquid || cell.waterBlock() ||
                    m!=Material.POINTED_DRIPSTONE && cell.danger){
                wall(i,k,i+1,k+1);return;
            }
            for(var box:cell.boxes){
                if(box.getMinY()>=height-EPS || box.getMaxY()<=EPS)continue;
                if(LowStep.low(b,box) && (height+box.getMaxY()<=1 ||
                        CollisionPlane.sample(world,i,y+1,k).air))continue;
                double gap=brush && m!=Material.POINTED_DRIPSTONE && Brush.soft(b,box)?Brush.PLAN:0;
                // A turn can start inside the planning margin while the
                // physical flank is still clear. Give only that stem the
                // full allowance so the route has a valid starting node.
                if(gap>0 && Brush.hit(x-i,z-k,0,0,half-gap,box))gap=Brush.FLEX;
                wall(i+box.getMinX()+gap,k+box.getMinZ()+gap,i+box.getMaxX()-gap,k+box.getMaxZ()-gap);
            }
        }

        private double[] axis(boolean east,double low,double high,double start,double end){
            TreeSet<Double> edges=new TreeSet<>(),lines=new TreeSet<>();
            edges.add(low);edges.add(high);
            for(Rect r:walls){
                double a=east?r.left:r.north,b=east?r.right:r.south;
                if(a>low && a<high)edges.add(a);
                if(b>low && b<high)edges.add(b);
            }
            double last=low;
            for(double b:edges){
                if(b-last>EPS*4){
                    lines.add((last+b)*.5);
                    if(b-last>.22){lines.add(last+.06);lines.add(b-.06);}
                }
                last=b;
            }
            lines.add(start);
            lines.add(Math.clamp(end,low,high));
            return lines.stream().mapToDouble(Double::doubleValue).toArray();
        }
        private int index(double a,double b){
            return Arrays.binarySearch(xs,a)+width*Arrays.binarySearch(zs,b);
        }
        private double x(int i){return xs[i%width];}
        private double z(int i){return zs[i/width];}

        private boolean map(){
            int y=from.getBlockY();
            for(int i=Location.locToBlock(minX-half);i<=Location.locToBlock(maxX+half);i++)
                for(int k=Location.locToBlock(minZ-half);k<=Location.locToBlock(maxZ+half);k++){
                    cell(i,y,k);
                    if(walls.size()>128)return false;
                }
            xs=axis(true,minX,maxX,x,to.getX());
            zs=axis(false,minZ,maxZ,z,to.getZ());
            width=xs.length;
            if(width*zs.length>18000)return false;
            home=index(x,z);
            prev=new int[width*zs.length];
            Arrays.fill(prev,-1);
            for(Rect r:walls){
                for(int k=0;k<zs.length;k++)if(zs[k]>r.north && zs[k]<r.south)
                    for(int i=0;i<width;i++)if(xs[i]>r.left && xs[i]<r.right)prev[k*width+i]=-2;
            }
            return prev[home]==-1;
        }
        // Rectilinear shortest paths between adjacent free intervals. The
        // predecessor chain is smoothed only after a full swept-body check.
        private int closest(){
            int best=home;
            double dx=to.getX(),dz=to.getZ();
            double score=Math.hypot(dx-x,dz-z)-.045;
            double[] cost=new double[prev.length];Arrays.fill(cost,Double.POSITIVE_INFINITY);
            cost[home]=0;prev[home]=home;
            var work=new PriorityQueue<Node>();
            work.add(new Node(home,0));
            int[] sides={-1,1,-width,width};
            while(!work.isEmpty()){
                Node n=work.remove();int a=n.index;
                if(n.cost>cost[a]+EPS)continue;
                double value=Math.hypot(dx-x(a),dz-z(a))+cost[a]*.055;
                if(value<score){score=value;best=a;}
                if(value==cost[a]*.055)break;
                for(int dir:sides){
                    int b=a+dir;
                    if(b<0 || b>=prev.length || prev[b]==-2 ||
                            dir==1 && a%width==width-1 || dir==-1 && a%width==0)continue;
                    double d=n.cost+Math.abs(x(b)-x(a))+Math.abs(z(b)-z(a));
                    if(d>=cost[b]-EPS)continue;
                    cost[b]=d;prev[b]=a;work.add(new Node(b,d));
                }
            }
            return best;
        }
        private boolean clear(double dx,double dz){
            for(Rect r:walls)if(Traversal.crosses(x,z,dx,dz,r.left,r.north,r.right,r.south))return false;
            return true;
        }
        Way first(Companion c){
            if(!CollisionPlane.reserveLocalScan(c.app))return null;
            if(!map())return null;
            int best=closest(),attempts=0;
            for(int i=best;i!=home;i=prev[i]){
                double dx=x(i)-x,dz=z(i)-z;
                double d=Math.hypot(dx,dz);
                if(d<.015 || !clear(dx,dz))continue;
                double fraction=Math.min(1,2.6/d);
                Location wish=from.clone().add(dx*fraction,0,dz*fraction);
                boolean bend=fraction==1 && i!=best;
                Way step=test(c,from,wish,bend);
                if(step!=null){
                    // A late diagonal can reach a corner with the leading
                    // face still blocked. Align before the turn, leaving the
                    // last half step to cross on a parallel heading.
                    if(bend && d>.74 && d<2.5 && Math.abs(step.at.getY()-from.getY())<EPS &&
                            Math.min(Math.abs(dx),Math.abs(dz))>.08 &&
                            Math.min(Math.abs(dx),Math.abs(dz))<d*.33 && Brush.lane(c,from,wish)>=0){
                        Location earlier=wish.clone();
                        if(Math.abs(dx)<Math.abs(dz))earlier.add(0,0,-Math.copySign(.48,dz));
                        else earlier.add(-Math.copySign(.48,dx),0,0);
                        if(Traversal.across(c,from,earlier)!=null)return new Way(earlier,true,0);
                    }
                    return step;
                }
                if(++attempts>=4)break;
            }
            return null;
        }
    }

    // Preserve momentum through a bend. A waypoint can pass underneath
    // the wolf between two movement updates, especially on narrow lanes.
    static boolean passed(double dx,double dz,double rx,double rz){
        return rx*dx+rz*dz<=0 && rx*rx+rz*rz<.69*.69;
    }
    private boolean reached(Location from){
        if(!corner && distance(from,turn)<.55)return true;
        double rx=turn.getX()-from.getX(),rz=turn.getZ()-from.getZ();
        return rx*rx+rz*rz<.075*.075 ||
                passed(turn.getX()-entry.getX(),turn.getZ()-entry.getZ(),rx,rz);
    }
    private static double distance(Location a,Location b){
        return Math.hypot(a.getX()-b.getX(),a.getZ()-b.getZ());
    }
    // Vanilla checks the whole occupied block for an automatic jump.
    // A stem can share a block with a clear passage. Only veto that hop
    // during our own verified walking input, never a leap or a rescue.
    boolean walking(Companion c){
        if(turn==null || c.app.time-issued>1 || !c.wolf.isOnGround() || c.escape!=null ||
                c.kite!=null || c.wolf.getFireTicks()>0 || c.transferring || c.emergencyRescue ||
                c.diving.active || c.motion.airborne() || c.wolf.isInWater() || c.wolf.isInLava() ||
                c.wolf.isSitting() || c.wolf.isLeashed() || c.wolf.isInsideVehicle())return false;
        Location at=c.wolf.getLocation();
        var state=Pack.data.get(c);
        if(Takeoff.requested(c,at,turn) || state!=null && state.footstep.requested(c,at,turn))return false;
        if(guided && (chasing==null || c.wolf.getTarget()!=null &&
                chasing.equals(c.wolf.getTarget().getUniqueId())) && LowStep.pointRise(c,at,turn,target))return false;
        return turn.getWorld()==at.getWorld() && !c.wolf.getPathfinder().hasPath() &&
                Math.abs(at.getY()-turn.getY())<=LowStep.RISE &&
                ((!c.wolf.collidesAt(at) || leaving && distance(at,turn)<.24 && !c.wolf.collidesAt(turn)) &&
                    Traversal.across(c,at,turn)!=null || Brush.lane(c,at,turn)>=0);
    }
    boolean bank(Companion c,Location from,Location pad,Location enemy){
        if(!move(c,from,pad,1.2))return false;
        seenBank=enemy.clone();
        return true;
    }

    // A Paper goal can run on alternate ticks. MoveControl consumes its
    // input every tick. Renew just one missing walking input, never an attack.
    void carry(Companion c,Pack.State s,long now){
        if(lastSides!=0){
            // A jump or knockback can start at a stem. Until that exact
            // flank clears, keep its collision boundary, even in midair.
            // Only the grounded branch below can issue walking input.
            if(now!=contactTick+1 || c.wolf.isInWater() ||
                    c.wolf.isInLava() || c.transferring || c.wolf.isInsideVehicle() || c.wolf.isSitting())
                lastSides=0;
            else prepare(c,0);
        }
        s.survey.window.carry(c,s,now);
        if(turn==null || issued!=now-1 || target==null || c.restricted || !c.free() ||
                c.escape!=null || c.kite!=null || c.transferring || c.emergencyRescue ||
                c.diving.active || c.motion.airborne() || c.retreating || c.intercept!=null ||
                c.returningHome || c.returningToOwner || c.app.time<c.recallUntil)return;
        var w=c.wolf;
        if(w.getPathfinder().hasPath() || !w.isOnGround() || w.isInWater() || w.isInLava() ||
                w.getFireTicks()>0 || w.isLeashed() || w.isInsideVehicle() || w.isSitting())return;
        Location at=w.getLocation();
        if(at.getWorld()!=turn.getWorld() || at.getWorld()!=target.getWorld() ||
                distance(at,turn)>3 || !Bypass.within(c,at))return;
        if(chasing!=null){
            if(!(w.getTarget() instanceof org.bukkit.entity.Player p) || !p.getUniqueId().equals(chasing) ||
                    !PursuitPolicy.chasing(c,p) || s.goal!=null || !s.controlling ||
                    at.distanceSquared(p.getLocation())<2.8)return;
            if(seenBank==null){
                if(p.isInWater() || p.getLocation().distanceSquared(target)>.85*.85)return;
            }else if(!p.isInWater() || !w.hasLineOfSight(p) || s.evasion.pressured(now) ||
                    p.getLocation().distanceSquared(seenBank)>.85*.85 || !Bank.land(at,turn) ||
                    !Stride.dry(c,p,target,null))return;
        }else if(!following || w.getTarget()!=null || c.sitHome!=null || !c.goal.followingOwner() ||
                c.owner()==null || c.owner().getWorld()!=at.getWorld() || c.ownerSneaking())return;
        Location aim=turn;
        if(guided && (distance(at,turn)<.36 || reached(at) || !s.survey.renew(at,turn,now)))return;
        if(!guided && (distance(at,turn)<.60 || reached(at))){
            // Only extend a straight walking segment if it remains open
            // past the next waypoint. Momentum can cross it in a single tick.
            double dx=turn.getX()-entry.getX(),dz=turn.getZ()-entry.getZ();
            double length=Math.hypot(dx,dz);
            if(length<.04 || Math.abs(turn.getY()-at.getY())>.01 ||
                    (target.getX()-at.getX())*dx+(target.getZ()-at.getZ())*dz<length*.75)return;
            aim=at.clone().add(dx*.68/length,0,dz*.68/length);
            // Line up before the opening, then stay parallel to the wall
            // instead of continuing the approach angle across the lane.
            if(Math.abs(dx)*3<Math.abs(dz))aim.setX(turn.getX());
            if(Math.abs(dz)*3<Math.abs(dx))aim.setZ(turn.getZ());
        }
        Way step=test(c,at,aim,corner);
        // The next line can be blocked a few centimetres before the
        // entrance. Finish aligning at the current point if still ahead.
        if(step==null && aim!=turn && distance(at,turn)>.11 &&
                !passed(turn.getX()-entry.getX(),turn.getZ()-entry.getZ(),
                        turn.getX()-at.getX(),turn.getZ()-at.getZ())){
            aim=turn;
            step=test(c,at,aim,corner);
        }
        if(step==null && lastSides!=0 && (step=skim(c,at,target))!=null){
            entry=at.clone();aim=turn=step.at;corner=true;
        }
        if(step==null || !prepare(c,step.sides))return;
        if(Precision.steer(w,aim,pace))s.footstep.approach(c,at,aim);
        else Coat.restore(w);
    }
    private boolean guided;
    boolean guided(Companion c,Location from,Location at,Location enemy,double speed){
        Location step=Traversal.across(c,from,at);
        if(step==null || Math.abs(step.getY()-at.getY())>.01 ||
                !prepare(c,0) || !Precision.steer(c.wolf,step,speed))return false;
        entry=from.clone();turn=step;target=enemy.clone();corner=guided=true;
        seenBank=null;pace=speed;leaving=false;
        following=c.wolf.getTarget()==null && c.sitHome==null && c.goal.followingOwner();
        chasing=c.wolf.getTarget()==null?null:c.wolf.getTarget().getUniqueId();
        Pack.state(c).footstep.approach(c,from,turn);
        issued=c.app.time;
        return true;
    }
    private StepAcross jump;

    // Only a real, uncancelled takeoff for our own most recent walk.
    // No player target or path may be borrowed by a different controller.
    void takeoff(Companion c,LowStep step){
        jump=null;
        if(turn==null || target==null || guided || leaving || chasing!=null || c.sitHome!=null ||
                c.app.time<issued || c.app.time-issued>1 || c.wolf.getTarget()!=null)return;
        var a=c.wolf.getLocation();
        if(!step.requested(c,a,turn))return;
        var attempt=new StepAcross();
        if(attempt.startWalk(c,a,target))jump=attempt;
    }

    void clearGuide(){turn=target=null;jump=null;guided=false;}
    void brake(Companion c,Location here){
        clearGuide();
        Precision.steer(c.wolf,here,Pace.WALK);
    }

    boolean move(Companion c,Location from,Location end,double speed){
        if(jump!=null){
            if(target!=null && target.getWorld()==end.getWorld() && target.distanceSquared(end)<.25 &&
                    jump.walk(c,from,speed))return true;
            jump=null;
        }
        if(guided){turn=target=null;guided=false;anchor=null;}
        long now=c.app.time;
        var w=c.wolf;
        if(now<next || !w.isOnGround() || w.isInWater() || w.isInLava() ||
                w.isLeashed() || !c.free() || w.isInsideVehicle() || c.restricted ||
                c.diving.active || c.motion.airborne() || w.getFireTicks()>0 ||
                c.escape!=null || c.kite!=null || c.transferring || !Traversal.loaded(from) ||
                from.getWorld()!=end.getWorld() || Math.abs(end.getY()-from.getY())>1.01 ||
                distance(from,end)<.6 || !Bypass.within(c,from) || w.getWidth()>1 || w.getHeight()>1.5)return false;
        if(now-issued>2 || target==null || target.getWorld()!=end.getWorld() || distance(target,end)>.85){
            if(lastSides==0 || anchor==null || anchor.getWorld()!=from.getWorld())anchor=null;
            turn=null;
        }
        if(anchor==null || distance(anchor,from)>.15){anchor=from.clone();since=now;}
        if(now-since>19){turn=null;anchor=null;next=now+6;return false;}
        if(turn!=null && (reached(from) || distance(from,turn)>3))turn=null;
        Way checked=turn==null?null:test(c,from,turn,corner);
        if(checked==null && lastSides!=0 && (checked=skim(c,from,end))!=null){
            entry=from.clone();turn=checked.at;target=end.clone();corner=true;leaving=false;
        }
        if(turn!=null && checked==null){
            // A changing collision shape cancels the old input immediately.
            // Never turn the cancellation into another command in this tick.
            turn=null;interrupted=now;next=now+1;
            return false;
        }
        if(turn==null){
            Location off=lastSides==0?PointEdge.exit(c,from,end):null;
            leaving=off!=null;
            if(off!=null)checked=new Way(off,true,0);
            else if(lastSides!=0 && now-since>=3 && w.collidesAt(from) &&
                    (off=Brush.clearEnd(c,from,end,lastSides))!=null)checked=new Way(off,true,lastSides);
            else{
                if(!relevant(from,end,w.getWidth()*.5+.07)){next=now+3;return false;}
                checked=new Map2d(c,from,end).first(c);
            }
            if(checked==null){next=now+5;return false;}
            entry=from.clone();turn=checked.at;corner=checked.corner;target=end.clone();
        }
        if(!prepare(c,checked.sides))return false;
        if(!Precision.steer(w,turn,speed)){Coat.restore(w);return false;}
        seenBank=null;pace=speed;
        chasing=w.getTarget() instanceof org.bukkit.entity.Player p?p.getUniqueId():null;
        following=chasing==null && w.getTarget()==null && c.sitHome==null && c.goal.followingOwner();
        Pack.state(c).footstep.approach(c,from,turn);
        if(w.getPathfinder().hasPath())w.getPathfinder().stopPathfinding();
        issued=now;
        return true;
    }
}
