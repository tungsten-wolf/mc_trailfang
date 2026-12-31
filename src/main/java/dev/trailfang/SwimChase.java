package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Levelled;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.util.Vector;

/** An equipped wolf may pursue along an open surface. The usual combat
 * controller still attacks, Diving alone may request a descent, and a
 * failed check returns control to the existing bank / recovery logic. */
final class SwimChase {
    /** A wolf with Depth Strider follows a swimmer it can see this far. */
    static final double RANGE=40;
    private static final double DIRECT=14;
    /** Leave the water for a while when the gap has not shrunk for this long. */
    private static final int HOPELESS=200;

    private Location stroke;
    private long sent=-100;
    private boolean leg, wading;

    private static boolean ready(Companion c,Pack.State s,Player p,Location from){
        var w=c.wolf;
        return (s.gear.depth>0 || c.app.time-s.swimmer.daredAt<=2) && c.app.cfg.swimSpeed>0 && c.app.cfg.chaseSpeed>0 &&
                !c.diving.active && !c.motion.airborne() && !c.returningHome && !c.restricted &&
                !c.transferring && !c.emergencyRescue && !c.retreating && c.escape==null &&
                !c.returningToOwner && c.intercept==null && PursuitPolicy.chasing(c,p) &&
                c.kite==null && c.app.time>=c.recallUntil && !s.surf.air.continuing(c.app.time) &&
                w.getTarget()==p && w.getFireTicks()<=0 && !w.isInLava() &&
                (w.isInWater() || w.isOnGround()) && !w.isSitting() && !w.isLeashed() &&
                !w.isInsideVehicle() && w.getPassengers().isEmpty() && w.hasAI() && w.isAware() &&
                w.getRemainingAir()>=Math.max(100,w.getMaximumAir()*.5) && c.free() && c.canFight() &&
                from.getWorld()==p.getWorld() && Stride.inside(c,p,from) && Precision.controlled(w);
    }

    // Find the breathing plane above an actual water column. Never use
    // a waterlogged wall, an open drop, a bubble column or a covered pool.
    static int top(Location at){
        if(!Traversal.loaded(at))return Integer.MIN_VALUE;
        var b=at.getBlock();
        if(!Waterline.wet(b.getType()))b=b.getRelative(BlockFace.DOWN);
        if(!Waterline.wet(b.getType()))return Integer.MIN_VALUE;
        for(int i=0;i<4;i++){
            if(b.getY()+2>=at.getWorld().getMaxHeight())break;
            var next=b.getRelative(BlockFace.UP);
            if(!Waterline.wet(next.getType()))
                return next.isPassable() && !next.isLiquid()?next.getY():Integer.MIN_VALUE;
            b=next;
        }
        return Integer.MIN_VALUE;
    }

    private static boolean atRisk(Companion c,Player p,Location a){
        return !Traversal.loaded(a) || !a.getWorld().getWorldBorder().isInside(a) ||
                !Stride.inside(c,p,a) || !Perch.guardRoom(c,a) || !Landing.safeStep(a) ||
                c.hazardAt(a);
    }

    private static boolean open(Companion c,Player p,Location a){
        var surface=a.getBlock();
        var fluid=surface.getRelative(BlockFace.DOWN);
        if(!surface.isPassable() || surface.isLiquid() || ShoreApproach.waterBlock(surface) ||
                !Traversal.loaded(a.clone().subtract(0,1,0)) ||
                fluid.getBlockData() instanceof Levelled l && l.getLevel()>=8)return false;
        var below=fluid.getRelative(BlockFace.DOWN);
        if(!Waterline.wet(below.getType()) && (below.isPassable() || below.isLiquid() ||
                below.getType()==Material.MAGMA_BLOCK || Landing.danger(below.getType())))return false;
        var wet=a.clone().subtract(0,.5,0);
        return !c.hazardAt(wet) && Landing.safeStep(wet) && Stride.inside(c,p,wet) &&
                Perch.guardRoom(c,wet);
    }

    // A dry prefix and a dry exit are allowed. Require continuous support
    // or swimmable water under the complete line to a reachable bite.
    static boolean clear(Companion c,Player p,Location from,Location goal){
        if(from.getWorld()!=goal.getWorld() || !Traversal.loaded(from) || !Traversal.loaded(goal) ||
                from.distanceSquared(goal)>16*16 || !c.motion.safeCombatPath(from,goal))return false;
        int y=goal.getBlockY();
        var start=from.clone();start.setY(y);
        if(Math.abs(y-from.getY())>(c.wolf.isInWater()?1.12:.06) ||
                !Footing.clear(start,goal))return false;
        double dx=goal.getX()-from.getX(),dz=goal.getZ()-from.getZ();
        int count=Math.max(1,(int)Math.ceil(Math.hypot(dx,dz)/.23));
        boolean touched=false,water=false;
        int lastX=Integer.MIN_VALUE,lastZ=Integer.MIN_VALUE;
        double half=c.wolf.getWidth()*.5,height=c.wolf.getHeight();
        Location prev=start;
        for(int i=0;i<=count;i++){
            var a=start.clone().add(dx*i/count,0,dz*i/count);
            if(!Traversal.loaded(a) || c.wolf.collidesAt(a) || Traversal.clips(prev,a,half,height))return false;
            if(a.getBlockX()!=lastX || a.getBlockZ()!=lastZ || i==count){
                lastX=a.getBlockX();lastZ=a.getBlockZ();
                if(atRisk(c,p,a))return false;
                water=Waterline.wet(a.getBlock().getRelative(BlockFace.DOWN).getType());
                if(water){
                    if(!open(c,p,a))return false;
                    touched=true;
                }else{
                    var pad=Traversal.pad(c,a);
                    if(pad==null || Math.abs(pad.getY()-y)>.01)return false;
                }
            }
            prev=a;
        }
        return touched;
    }

    // A retreat may begin with the wolf's feet two blocks below the
    // breathing plane. It can reach the top before or after moving sideways.
    // Require both the surface corridor and open water below it in either case.
    static boolean rise(Companion c,Player p,Location from,Location goal){
        double dy=goal.getY()-from.getY();
        if(dy<=0 || dy>4 || goal.getY()!=goal.getBlockY() || goal.getWorld()!=from.getWorld() ||
                OwnerIntent.horizontalSquared(from,goal)>6 || !Traversal.loaded(from) ||
                !Traversal.loaded(goal) || !c.motion.safeCombatPath(from,goal))return false;
        double dx=goal.getX()-from.getX(),dz=goal.getZ()-from.getZ();
        int steps=Math.max(1,(int)Math.ceil(Math.hypot(dx,dz)/.21));
        double half=c.wolf.getWidth()*.5-.00001;
        int left=0,right=0,front=0,back=0;
        for(int i=0;i<=steps;i++){
            Location a=from.clone().add(dx*i/steps,0,dz*i/steps);
            int x0=Location.locToBlock(a.getX()-half),x1=Location.locToBlock(a.getX()+half);
            int z0=Location.locToBlock(a.getZ()-half),z1=Location.locToBlock(a.getZ()+half);
            if(i>0 && i<steps && x0==left && x1==right && z0==front && z1==back)continue;
            left=x0;right=x1;front=z0;back=z1;
            if(atRisk(c,p,a))return false;
            var world=a.getWorld();
            for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++){
                if(!world.isChunkLoaded(x>>4,z>>4))return false;
                Material floor=world.getBlockAt(x,a.getBlockY()-1,z).getType();
                if(floor==Material.MAGMA_BLOCK || Landing.danger(floor))return false;
                for(int y=a.getBlockY();y<goal.getBlockY();y++){
                    var b=world.getBlockAt(x,y,z);
                    if(!Waterline.wet(b.getType()) ||
                            b.getBlockData() instanceof Levelled l && l.getLevel()>=8)return false;
                }
            }
        }
        return clear(c,p,from.clone().add(0,dy,0),goal);
    }

    // At a checked shore lip, ask the normal swim controller for the
    // same lift as the return-to-land path. Do not jump in open water.
    static void shore(Companion c,Player p,Location from,Location goal){
        if(!c.wolf.isInWater() || c.wolf.isUnderWater() || goal.getY()<=from.getY()+.12)return;
        double d=Math.sqrt(OwnerIntent.horizontalSquared(from,goal));
        if(d<.1)return;
        double fraction=Math.min(1,1.21/d);
        var pad=from.clone().add(fraction*(goal.getX()-from.getX()),goal.getY()-from.getY(),
                fraction*(goal.getZ()-from.getZ()));
        if(Traversal.loaded(pad) && !ShoreApproach.water(pad) && Stride.dry(c,p,pad,null) &&
                !Landing.touchesSculk(pad) && Perch.guardRoom(c,pad))Surf.lift(c,from,pad);
    }

    private Location bank,splash;
    private long entryAt=-100;

    // The only caller has checked the equipment, the opponent, the
    // surface corridor and a dry exit. No global change to fall safety.
    private boolean launch(Companion c,Pack.State s,Location from,Location aim,long now){
        if(!steer(c,aim))return false;
        var nav=c.wolf.getPathfinder();
        if(nav.hasPath())nav.stopPathfinding();
        s.stride.reset();s.precision.fine.clearGuide();
        if(Math.abs(from.getBlockX()-aim.getBlockX())+Math.abs(from.getBlockZ()-aim.getBlockZ())==2)
            bank=from.clone();
        s.goal=splash=aim;entryAt=now;
        s.controlling=true;s.flank=s.avoiding=false;s.next=0;
        return true;
    }

    // Footing.deep samples only through y-4 (air immediately above
    // the water). Accept this exact outward step on the issuing tick,
    // checking the landing again after any intervening block changes.
    static boolean edge(boolean deep,Companion c,Location from,Location to){
        if(!deep)return false;
        var s=Pack.data.get(c);
        if(s==null || s.gear.depth<=0 || !s.controlling || s.avoiding || s.goal==null || s.goal!=s.swimmer.splash ||
                c.app.time!=s.swimmer.entryAt || c.escape!=null || c.kite!=null || c.intercept!=null ||
                c.restricted || c.emergencyRescue || c.transferring || c.diving.active ||
                c.retreating || c.returningHome || c.returningToOwner || c.app.time<c.recallUntil ||
                c.wolf.getFireTicks()>0 || !c.wolf.isOnGround() || c.wolf.isSitting() ||
                c.wolf.isLeashed() || c.wolf.isInsideVehicle() || c.wolf.getPathfinder().hasPath())return true;
        var bank=s.swimmer.bank;
        var aim=s.swimmer.splash;
        if(bank==null || bank.getWorld()!=from.getWorld() || from.getWorld()!=to.getWorld() ||
                bank.distanceSquared(from)>.0025 || from.distanceSquared(to)>.40*.40 ||
                Math.abs(from.getY()-to.getY())>.01 || from.getBlockY()-aim.getBlockY()!=4)return true;
        int dx=to.getBlockX()-from.getBlockX(),dz=to.getBlockZ()-from.getBlockZ();
        if(Math.abs(dx)+Math.abs(dz)!=1 || from.getBlockX()+2*dx!=aim.getBlockX() ||
                from.getBlockZ()+2*dz!=aim.getBlockZ())return true;
        var target=c.wolf.getTarget();
        if(!java.util.Objects.equals(s.foe,target==null?null:target.getUniqueId()))return true;
        var p=target instanceof Player player?player:null;
        if(p!=null && (!p.isInWater() || !PursuitPolicy.chasing(c,p) ||
                s.enemy(p.getUniqueId()).direct>=s.swimmer.entryAt))return true;
        for(int n=-1;n<=2;n++)for(int j=-1;j<=1;j++)
            if(!pool(c,p,aim.clone().add(n*dx+j*dz,0,n*dz+j*dx),4))return true;
        return false;
    }

    private static boolean steer(Companion c,Location goal){
        double pace=c.app.cfg.chaseSpeed*(c.wolf.isInWater()?c.app.cfg.swimSpeed:1);
        return Precision.steer(c.wolf,apart(c,goal),Math.min(Pace.WALK,pace));
    }

    private static final double ROOM=.75;
    /** Swimming wolves push each other much less than walking ones. Two with the same goal would end up inside each other. */
    private static Location apart(Companion c,Location goal){
        Wolf w=c.wolf;
        if(!w.isInWater())return goal;
        Location at=w.getLocation();
        double x=0,z=0;
        for(var e:w.getWorld().getNearbyEntities(at,ROOM,.6,ROOM)){
            if(!(e instanceof Wolf mate) || e==w || !mate.isInWater() || c.app.pet(mate)==null)continue;
            double dx=at.getX()-mate.getX(),dz=at.getZ()-mate.getZ(),d=Math.hypot(dx,dz);
            if(d>=ROOM)continue;
            if(d<.05){
                // In exactly the same spot each takes its own side.
                double side=w.getEntityId()<mate.getEntityId()?1:-1,gx=goal.getX()-at.getX(),gz=goal.getZ()-at.getZ(),g=Math.max(.01,Math.hypot(gx,gz));
                dx=-gz/g*side;dz=gx/g*side;d=1;
            }
            x+=dx/d*(1-d/ROOM+.3);z+=dz/d*(1-d/ROOM+.3);
        }
        if(x==0 && z==0)return goal;
        double gx=goal.getX()-at.getX(),gz=goal.getZ()-at.getZ(),g=Math.hypot(gx,gz);
        if(g>.01){gx/=g;gz/=g;}
        Location to=goal.clone();
        double reach=Math.max(1,g);
        to.setX(at.getX()+(gx+x*1.2)*reach);to.setZ(at.getZ()+(gz+z*1.2)*reach);
        return to;
    }

    // The surface planner starts at water level. Before letting a
    // swimmer step off a high bank, require a real landing area, a route
    // to the swimmer and a separate way out onto dry land.
    private static boolean pool(Companion c,Player p,Location at,int height){
        if(atRisk(c,p,at))return false;
        var world=at.getWorld();
        for(int j=-2;j<=height+1;j++){
            var b=world.getBlockAt(at.getBlockX(),at.getBlockY()+j,at.getBlockZ());
            if(j<0){
                if(!Waterline.wet(b.getType()) ||
                        b.getBlockData() instanceof Levelled level && level.getLevel()!=0)return false;
            }else if(!b.getType().isAir())return false;
        }
        var bottom=at.clone().subtract(0,3,0).getBlock();
        return bottom.getType()!=Material.MAGMA_BLOCK && !Landing.danger(bottom.getType()) &&
                open(c,p,at) && !c.hazardAt(at.clone().subtract(0,1.5,0));
    }

    private static boolean ashore(Companion c,Player p,Location first,int dx,int dz){
        for(int i=1;i<=16;i++){
            var pad=first.clone().add(i*dx,0,i*dz);
            if(!Traversal.loaded(pad) || !Perch.guardRoom(c,pad) || !Stride.inside(c,p,pad))return false;
            if(Waterline.wet(pad.getBlock().getRelative(BlockFace.DOWN).getType()))continue;
            return Stride.dry(c,p,pad,null) && !Landing.touchesSculk(pad) && clear(c,p,first,pad);
        }
        return false;
    }

    static Location entry(Companion c,Player p,Location from,Location enemy,int y){
        var w=c.wolf;
        int drop=from.getBlockY()-y;
        if(drop<1 || drop>4 || !w.isOnGround() || w.isInWater() || w.getWidth()>1 || w.getHeight()>1 ||
                Math.abs(from.getY()-from.getBlockY())>.01 || from.getWorld()!=enemy.getWorld() ||
                !Traversal.loaded(from) || !Traversal.loaded(enemy) || y<from.getWorld().getMinHeight()+3 ||
                from.getBlockY()+1>=from.getWorld().getMaxHeight())return null;
        // The centre crosses into air before the trailing paws leave
        // the bank. Finish only this same, still safe, outward stride.
        if(!Stride.dry(c,p,from,null)){
            var state=Pack.data.get(c);
            if(state==null || state.goal==null || state.goal!=state.swimmer.splash ||
                    !state.controlling || state.avoiding || c.app.time-state.swimmer.entryAt>2)return null;
            var last=state.swimmer.bank;
            var goal=state.swimmer.splash;
            if(last==null || last.getWorld()!=from.getWorld() || last.getY()!=from.getY() ||
                    OwnerIntent.horizontalSquared(last,from)>.81 || goal.getBlockY()!=y ||
                    2*from.getBlockX()!=last.getBlockX()+goal.getBlockX() ||
                    2*from.getBlockZ()!=last.getBlockZ()+goal.getBlockZ())return null;
            from=last;
        }
        if(!Stride.dry(c,p,from,null) || !Traversal.footing(from.getBlock().getRelative(BlockFace.DOWN)) ||
                Landing.touchesSculk(from) || Traversal.surface(c,from,.01,.01)==null)return null;
        var v=w.getVelocity();
        if(Math.abs(v.getY())>.16 || v.getX()*v.getX()+v.getZ()*v.getZ()>.40*.40)return null;
        var origin=from.toBlockLocation().add(.5,0,.5);
        var goal=enemy.clone();goal.setY(y);
        for(int i=0;i<4;i++){
            int dx=i==0?1:i==1?-1:0,dz=i==2?1:i==3?-1:0;
            double ahead=dx*(enemy.getX()-origin.getX())+dz*(enemy.getZ()-origin.getZ());
            if(ahead<1.8 || Math.abs(v.getX()*dz-v.getZ()*dx)>.12 || v.getX()*dx+v.getZ()*dz<-.04)continue;
            var first=origin.clone().add(dx,-drop,dz);
            if(!pool(c,p,first,drop))continue;
            boolean safe=true;
            // The body and its existing sideways momentum can cross a
            // cell boundary. Check both shoulders and the entire runout.
            for(int n=0;n<4 && safe;n++)for(int j=-1;j<=1;j++){
                if(n==0 && j==0)continue;
                if(!pool(c,p,first.clone().add(n*dx+j*dz,0,n*dz+j*dx),drop)){safe=false;break;}
            }
            if(!safe || !clear(c,p,first,goal) ||
                    !(ashore(c,p,first,dx,dz) || ashore(c,p,first,dz,-dx) || ashore(c,p,first,-dz,dx)))continue;
            var aim=first.clone().add(dx,0,dz);
            if(c.motion.safeCombatPath(from,aim) && !w.collidesAt(aim))return aim;
        }
        return null;
    }

    private static boolean turned(Companion c,Pack.State s,Player p,Location a,Location b,long t){
        double dx=a.getX()-b.getX(),dz=a.getZ()-b.getZ();
        double behind=-b.getDirection().setY(0).dot(new Vector(dx,0,dz));
        var h=s.enemy(p.getUniqueId());
        return behind>.15*Math.hypot(dx,dz) && t-h.packHit>16 && t-h.direct>16 &&
                (c.resolve.showingBack(p.getUniqueId(),a,t) || c.resolve.settled(c,t));
    }

    // A player standing in a thin current is on the riverbed. Planning
    // a full block higher leaves a dry pursuer parked outside the stream.
    // Recheck the view, the opening, the bite and the complete runout.
    static boolean ford(Companion c,Pack.State s,Player p,Location a,Location b,Location goal,long t){
        if(!Traversal.loaded(a) || a.getWorld()!=b.getWorld() || a.getWorld()!=goal.getWorld() ||
                !turned(c,s,p,a,b,t) || !Evasion.visible(c,p) || c.wolf.isUnderWater() ||
                Math.abs(a.getY()-b.getBlockY())>.61 || a.getY()+.02<b.getBlockY() ||
                b.getY()-b.getBlockY()>.55 || !Traversal.loaded(b) ||
                !Waterline.wet(b.getBlock().getType()) || !Traversal.loaded(goal) ||
                !Stride.inside(c,p,b) || !Stride.inside(c,p,goal) ||
                s.survey.rejected(a,goal) || s.enemy(p.getUniqueId()).tactics.trapCost(goal,t)>0 ||
                Evasion.crowd(c,goal,t)>.84 || !Perch.guardRoom(c,goal))return false;
        var bed=b.clone();bed.setY(b.getBlockY());
        if(!Bank.shallow(c,bed,null) || !(bed.getBlock().getBlockData() instanceof Levelled l) ||
                l.getLevel()<=0 || l.getLevel()>=8 || goal.getY()!=bed.getY())return false;
        double bite=Tactics.meleeReach(c.wolf,p);
        if(goal.distanceSquared(b)>bite*bite || a.distanceSquared(b)<=bite*bite)return false;
        var start=a.clone();start.setY(bed.getY());
        double dx=goal.getX()-a.getX(),dz=goal.getZ()-a.getZ(),len=Math.hypot(dx,dz);
        if(len<.26 || len>8.35 || !c.motion.safeCombatPath(a,goal))return false;
        var stop=goal.clone().add(.46*dx/len,0,.46*dz/len);
        if(!Traversal.loaded(stop) || !c.motion.safeCombatPath(goal,stop) ||
                CloseRange.crosses(a.getX()-b.getX(),a.getZ()-b.getZ(),
                        stop.getX()-a.getX(),stop.getZ()-a.getZ(),(p.getWidth()+c.wolf.getWidth())*.5+.03))return false;
        int steps=(int)Math.ceil((len+.46)/2.8);
        var prev=start;
        for(int i=1;i<=steps;i++){
            var at=start.clone().add((stop.getX()-start.getX())*i/steps,0,(stop.getZ()-start.getZ())*i/steps);
            if(!WallExit.bed(c,p,prev,at))return false;
            prev=at;
        }
        return true;
    }

    private boolean cross(Companion c,Pack.State s,Player p,Location from,Location center,Pathfinder nav,long now){
        double dx=from.getX()-center.getX(),dz=from.getZ()-center.getZ(),d=Math.hypot(dx,dz);
        if(d<1 || d>9 || !Waterline.wet(center.getBlock().getType()) || center.getBlockY()!=from.getBlockY() ||
                !turned(c,s,p,from,center,now))return false;
        int side=s.side==0?1:s.side;
        for(int hand:new int[]{side,-side,0}){
            Location goal=center.clone();
            goal.setY(center.getBlockY());
            goal.add((1.12*dx+.56*hand*dz)/d,0,(1.12*dz-.56*hand*dx)/d);
            if(ford(c,s,p,from,center,goal,now)){
                leg=false;
                wading=swim(c,s,p,from,goal,nav,now);
                return wading;
            }
        }
        return false;
    }

    boolean pursue(Companion c,Pack.State s,Player p,Location from,Location center,Vector front,
                   Pathfinder nav,long now,double bite,boolean wet){
        stroke=null;
        var w=c.wolf;
        if(!ready(c,s,p,from) || !Traversal.loaded(center) || from.distanceSquared(center)>RANGE*RANGE)return false;
        wading=false;
        if(wet && cross(c,s,p,from,center,nav,now))return true;
        if(wet)observe(center,now);
        if(from.distanceSquared(center)>DIRECT*DIRECT)return wet && follow(c,s,p,from,center,nav,now);
        int y=wet?top(center):w.isInWater()?top(from):from.getBlockY();
        if(y==Integer.MIN_VALUE || !wet && Math.abs(y-center.getY())>.06 ||
                wet && y-center.getY()>bite+.42 && s.gear.breath==0 && !c.app.cfg.dive)return false;
        if(wet && !w.isInWater() && from.getY()-y>.95){
            if(s.gear.depth<=0 && from.getY()-y>2.05 || !p.isInWater() || !w.hasLineOfSight(p) || s.evasion.pressured(now) ||
                    c.rest.deepOwner || c.diving.needsRescue ||
                    s.enemy(p.getUniqueId()).disengage.active(now,center,true))return false;
            var aim=entry(c,p,from,center,y);
            return aim!=null && launch(c,s,from,aim,now);
        }
        // Skip the expensive corridor test on ordinary dry ground.
        if(!wet && !w.isInWater() && !ShoreApproach.cross(from,center))return false;
        double d=Math.sqrt(OwnerIntent.horizontalSquared(from,center));
        if(d<=bite && !w.isInWater() && from.distanceSquared(center)<=bite*bite &&
                Stride.dry(c,p,from,null))return false;
        int side=s.side==0?1:s.side;
        double rear=d<3.5?.73:.42;
        // Leave the far shoulder free for a partner. A plain swimmer is
        // slow to reverse, so close to bite range before aiming behind.
        boolean approach=wet && s.gear.depth==0 && w.isInWater() && d>bite+.18 &&
                Pack.role(p,c.ownerId).positions.size()>1;
        for(int turn:new int[]{side,-side,0}){
            var goal=center.clone();
            goal.setY(y);
            if(turn!=0 && approach){
                double dx=(from.getX()-center.getX())/d,dz=(from.getZ()-center.getZ())/d;
                goal.add(.35*dx+turn*.56*dz,0,.35*dz-turn*.56*dx);
            }else if(turn!=0)goal.add(-rear*front.getX()+turn*.5*front.getZ(),0,
                    -rear*front.getZ()-turn*.5*front.getX());
            if(!Traversal.loaded(goal) || !clear(c,p,from,goal))continue;
            boolean afloat=Waterline.wet(goal.getBlock().getRelative(BlockFace.DOWN).getType());
            var stance=afloat?goal.clone().subtract(0,.52,0):goal;
            if(stance.distanceSquared(center)>bite*bite && (turn!=0 || !afloat ||
                    s.gear.breath==0 && !c.app.cfg.dive))continue;
            if(w.collidesAt(stance) || !Stride.inside(c,p,stance) || c.hazardAt(stance))continue;
            leg=false;
            return swim(c,s,p,from,goal,nav,now);
        }
        return wet && d>3.5 && follow(c,s,p,from,center,nav,now);
    }

    boolean swimming(long now){return now>=sent && now-sent<=2;}

    /** A wolf without Depth Strider goes in only for an enemy this close. */
    static final double SHORT=10;
    // Two seconds of level swimming. Against a swimmer the vertical
    // difference between feet is often 1.4 even on a level shoreline.
    // Count the horizontal crossing and bound the height separately.
    private static final double MOVING=.10;
    private static final double SHORT_CROSSING=40*MOVING;
    /** It gives up when it neither gets closer nor bites for this long, and rests as long. */
    private static final int TIRED=100;
    private long daredAt=-100,nearerAt,dryUntil;
    private double nearest;

    // Water is no safe place to wait for the pack to leave. A plain wolf
    // keeps to the bank first, like before, but not for as long as the
    // enemy likes. It never jumps in after one that is on its way: the
    // enemy would be out on the other side while the wolf still paddles.
    boolean dares(Companion c,Pack.State s,Player p,Location from,Location center,long now,double bite,boolean wet){
        if(!wet || now<dryUntil || !c.wolf.hasLineOfSight(p))return false;
        double d=from.distance(center);
        if(d>SHORT || d>bite+1 && c.resolve.pace()>MOVING)return false;
        // A successful escape should not immediately turn into another
        // long swim at the same watched sword. Keep short crossings, a
        // real opening and the equipped swimmer's independent pursuit.
        if(!c.wolf.isInWater() && c.wolf.isOnGround() && s.wetLast>=0 && now-s.wetLast<100 &&
                d>SHORT_CROSSING && s.gear.depth==0 && !c.onUrgentMission() &&
                s.enemy(p.getUniqueId()).direct>=s.wetSince && BiteWindow.armed(c,s,p,from,now) &&
                Hunt.along(from,center,center.getDirection())>.42*d)return false;
        if(now-daredAt>4){
            // Ask both every time. The wait counts from the first splash.
            boolean held=c.resolve.holds(c,now);
            boolean near=Math.abs(from.getY()-center.getY())<=1.5 &&
                    OwnerIntent.horizontalSquared(from,center)<=SHORT_CROSSING*SHORT_CROSSING;
            if(held || !near && !c.resolve.settled(c,now) || Vitals.of(c).exposure>=.77)return false;
            nearest=d;nearerAt=now;
        }else if(d<nearest-.5 || d<=bite){
            nearest=Math.min(nearest,d);nearerAt=now;
        }else if(now-nearerAt>TIRED){
            dryUntil=now+TIRED;
            return false;
        }
        daredAt=now;
        return true;
    }

    /** Goes in because the enemy is busy with another wolf. */
    void dare(long now) { daredAt=now; }

    private boolean swim(Companion c,Pack.State s,Player p,Location from,Location goal,Pathfinder nav,long now){
        if(nav.hasPath())nav.stopPathfinding();
        if(!steer(c,goal))return false;
        shore(c,p,from,goal);
        s.stride.reset();s.precision.fine.clearGuide();
        s.goal=stroke=goal;s.controlling=true;s.flank=s.avoiding=false;s.next=0;
        sent=now;
        return true;
    }

    private Location last;
    private Vector drift=new Vector();
    private long lastAt=-100,followed=-100,closerAt,restUntil,searchAt;
    private double closest,turn;

    // Positions are more reliable than the velocity of a player.
    private void observe(Location center,long now){
        if(last==null || last.getWorld()!=center.getWorld() || now-lastAt>20 || now<lastAt){
            drift=new Vector();turn=0;
        }else if(now>lastAt){
            var step=center.toVector().subtract(last.toVector()).multiply(1./(now-lastAt)).setY(0);
            if(step.lengthSquared()<1)drift.multiply(.7).add(step.multiply(.3));
        }
        last=center.clone();lastAt=now;
    }

    // Too far away for a stroke to the bite, or something floats in between.
    // Swim a checked stretch of the surface toward where the enemy is going.
    private boolean follow(Companion c,Pack.State s,Player p,Location from,Location center,Pathfinder nav,long now){
        if(now<restUntil || now<searchAt)return false;
        double d=Math.sqrt(OwnerIntent.horizontalSquared(from,center));
        if(now-followed>20 || d<closest-1){closest=d;closerAt=now;}
        followed=now;
        if(now-closerAt>HOPELESS){
            restUntil=now+HOPELESS;
            return false;
        }
        int y=c.wolf.isInWater()?top(from):from.getBlockY();
        if(y==Integer.MIN_VALUE)return false;
        var aim=center.toVector().add(drift.clone().multiply(Math.min(20,d*2)));
        double angle=Math.atan2(aim.getZ()-from.getZ(),aim.getX()-from.getX());
        // Keep to the side that already leads around an obstacle.
        double side=turn<0?-1:1;
        for(double bend:new double[]{0,.4*side,-.4*side,.8*side,-.8*side,1.2*side,-1.2*side})
            for(double length:new double[]{8,4}){
                double reach=Math.min(length,Math.max(3,d-1));
                var goal=from.clone().add(reach*Math.cos(angle+bend),0,reach*Math.sin(angle+bend));
                goal.setY(y);
                if(!clear(c,p,from,goal))continue;
                turn=bend;leg=true;
                return swim(c,s,p,from,goal,nav,now);
            }
        searchAt=now+10;
        return false;
    }

    // MoveControl consumes a position in one tick. Repeat only an owned
    // request in the intervening tick and re-read the target and water.
    void tick(Companion c,Pack.State s,long now){
        if(stroke==null || sent>=now)return;
        var goal=stroke;stroke=null;
        var w=c.wolf;
        if(now!=sent+1 || s.goal!=goal || !s.controlling || s.avoiding ||
                !(w.getTarget() instanceof Player p) || !p.getUniqueId().equals(s.foe) ||
                w.getPathfinder().hasPath() || !w.hasLineOfSight(p))return;
        var from=w.getLocation();
        if(!ready(c,s,p,from) || from.getWorld()!=goal.getWorld())return;
        if(wading){
            if(ford(c,s,p,from,p.getLocation(),goal,now))steer(c,goal);
            return;
        }
        if(leg){
            if(clear(c,p,from,goal))steer(c,goal);
            return;
        }
        var center=p.getLocation();
        if(OwnerIntent.horizontalSquared(goal,center)>2.25 || center.getY()>goal.getY()+.6 ||
                goal.getY()-center.getY()>2.07 && s.gear.breath==0 && !c.app.cfg.dive ||
                !clear(c,p,from,goal))return;
        if(steer(c,goal))shore(c,p,from,goal);
    }
}
