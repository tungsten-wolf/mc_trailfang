package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;

/** A poured lava source is both a contact hazard and a possible ambush
 * at the same crossing. These decisions never create new enemies. */
final class Lava {
    private Lava() {}

    private static boolean floor(Location at) {
        if(!Traversal.loaded(at) || at.getBlockY()<=at.getWorld().getMinHeight())return false;
        var block=at.getBlock().getRelative(BlockFace.DOWN);
        return Traversal.footing(block) && !Landing.danger(block.getType()) && !Mechanisms.loose(block);
    }

    // A destination beyond a gap may be a good pathfinding target but
    // cannot be used for a straight launch. Leave deep lava to the rescue.
    private static boolean openDrop(Location a,Location target) {
        if(target==null || !a.getWorld().equals(target.getWorld()))return true;
        var dir=target.toVector().subtract(a.toVector()).setY(0);
        double distance=dir.length();
        if(distance<.01)return false;
        dir.normalize();
        for(double n=.25;n<=Math.min(5,distance+.8);n+=.25){
            var pos=a.clone().add(dir.clone().multiply(n));
            if(!Traversal.loaded(pos))return true;
            if(!floor(pos) && pos.getBlock().getType().isAir() &&
                    pos.getBlock().getRelative(BlockFace.DOWN).getType().isAir() &&
                    !floor(pos.clone().subtract(0,1,0)))return true;
        }
        return false;
    }

    static boolean pad(Companion c,Location from,Location to) {
        if(!floor(to) || !to.getWorld().getWorldBorder().isInside(to) ||
                !c.motion.safeCombatPath(from,to) || c.wolf.collidesAt(to) ||
                Footing.heat(to.getWorld(),to.getX(),to.getY(),to.getZ(),c.wolf.getWidth()*.5+.02))return false;
        var feet=to.getBlock();
        var head=feet.getRelative(BlockFace.UP);
        return feet.isPassable() && !feet.isLiquid() && !Landing.danger(feet.getType()) &&
                head.isPassable() && !head.isLiquid() && !Landing.danger(head.getType());
    }

    private static boolean pawOverLava(Location at, double paws) {
        int floor = at.getBlockY() - 1;
        for (int i = Location.locToBlock(at.getX() - paws); i <= Location.locToBlock(at.getX() + paws); i++) {
            for (int j = Location.locToBlock(at.getZ() - paws); j <= Location.locToBlock(at.getZ() + paws); j++) {
                if (at.getWorld().isChunkLoaded(i >> 4, j >> 4)
                    && at.getWorld().getBlockAt(i, floor, j).getType() == Material.LAVA) return true;
            }
        }
        return false;
    }

    // A landing can leave the centre over a lower pool while the edge
    // of one paw still rests on a dry block. Walk back onto that very
    // block, never across the pool to a different candidate.
    static Location regain(Companion c, Location at) {
        var w = c.wolf;
        if (!w.isOnGround() || w.isInWater() || w.isInLava() || c.motion.airborne()
            || c.shoved.on(w, c.app.time) || at.getY() - at.getBlockY() > 1e-6
            || at.getBlockY() <= at.getWorld().getMinHeight()
            || !Precision.controlled(w)) return null;
        double x = at.getX(), z = at.getZ(), paws = w.getWidth() * .5 - 1e-6;
        if (!Heat.burns(at.getBlock().getRelative(BlockFace.DOWN).getType())) {
            var v = w.getVelocity();
            if (v.getX() * v.getX() + v.getZ() * v.getZ() > .0036 || !pawOverLava(at, paws)) return null;
            // When only a paw overhangs, don't interrupt a retreat from a heavy hunter.
            for (var enemy : c.app.combat.urgency.hunt(w).mobs()) {
                if (Odds.heavy(enemy)) return null;
            }
        }
        Location best = null;
        double nearest = Double.MAX_VALUE;
        for (int i = Location.locToBlock(x - paws); i <= Location.locToBlock(x + paws); i++) {
            for (int j = Location.locToBlock(z - paws); j <= Location.locToBlock(z + paws); j++) {
                Location p = new Location(at.getWorld(), i + .5, at.getY(), j + .5);
                double d = p.distanceSquared(at);
                if (d >= nearest || !pad(c, at, p) || !p.getBlock().getRelative(BlockFace.DOWN).getType().isOccluding()
                    || Heat.entering(at, p, paws)) continue;
                best = p;
                nearest = d;
            }
        }
        return best;
    }

    static Location ledge(Companion c,Location a,Location target) {
        if(a.getBlock().getType()!=Material.LAVA) return regain(c, a);
        if(a.getY()-a.getBlockY()>.24 ||
                !floor(a) || !Precision.controlled(c.wolf) || c.motion.airborne() ||
                !openDrop(a,target))return null;
        var middle=a.toBlockLocation().add(.5,0,.5);
        Location best=null;
        double gap=Double.MAX_VALUE;
        for(var face:new BlockFace[]{BlockFace.NORTH,BlockFace.EAST,BlockFace.SOUTH,BlockFace.WEST}){
            var to=middle.clone().add(face.getModX(),0,face.getModZ());
            double d=to.distanceSquared(a);
            if(d>=gap || !pad(c,a,to))continue;
            best=to;gap=d;
        }
        return best;
    }

    // A scorch mark belongs to this opponent and this pack. It requires a
    // real contact on a lane with no side exit, not an empty bucket swing.
    static void rememberPour(Companion c,Location a) {
        var hazards=c.app.hazards;
        long t=c.app.time;
        var id=hazards.recentHazardPlacerNear(a,1.4,t);
        if(id==null || !c.grudge.foes.contains(id) || !hazards.pouredNearby(id,a,t,16))return;
        var p=Bukkit.getPlayer(id);
        if(p==null || !Evasion.threat(c,p,a) || !Evasion.visible(c,p))return;
        var spot=hazards.recentPlayerHazard(id,t).clone().subtract(0,.5,0);
        if(!Traversal.loaded(spot) || spot.getBlock().getType()!=Material.LAVA ||
                !NarrowLane.unsafe(spot))return;
        var role=Pack.role(p,c.ownerId);
        role.scorched=spot;role.scorchedUntil=t+180;
    }

    private static boolean scorched(Companion c,Pack.State s,Player p,Location a,Location b,Pathfinder nav,long t) {
        var role=Pack.role(p,c.ownerId);
        Location hot = t <= role.scorchedUntil ? role.scorched : null;
        // Even if nobody stepped in it, don't rush straight back onto a
        // crossing we can see this foe just flooded. A feint leaves no mark.
        var hazards = c.app.hazards;
        if (hazards.pouredNearby(p.getUniqueId(), a, t, 32)) {
            var spot = hazards.recentPlayerHazard(p.getUniqueId(), t).clone().subtract(0, .5, 0);
            if (Traversal.loaded(spot) && NarrowLane.unsafe(spot)
                    && c.wolf.hasLineOfSight(spot.clone().add(0, .4, 0))) hot = spot;
        }
        if(hot==null || hot.getWorld()!=a.getWorld() ||
                Math.abs(hot.getY()-a.getY())>.12 || hot.distanceSquared(b)>23 ||
                !Traversal.loaded(hot) || !NarrowLane.unsafe(hot) ||
                c.resolve.showingBack(p.getUniqueId(),a,t))return false;
        boolean east=Math.abs(a.getX()-b.getX())>Math.abs(a.getZ()-b.getZ());
        double dx=east?1:0,dz=east?0:1;
        double x=a.getX()-hot.getX(),z=a.getZ()-hot.getZ();
        double ux=b.getX()-hot.getX(),uz=b.getZ()-hot.getZ();
        double dist=x*dx+z*dz;
        if(Math.abs(x*dz-z*dx)>.68 || Math.abs(ux*dz-uz*dx)>1.05 ||
                dist*(ux*dx+uz*dz)>0 || !NarrowLane.unsafe(a))return false;
        Location exit=null;
        if(Math.abs(dist)<3.25){
            double k=Math.copySign(Math.min(2.1,3.5-Math.abs(dist)),dist);
            var q=a.clone().add(dx*k,0,dz*k);
            if(Stride.clear(c,p,a,q) && AfterRetreat.pad(c,s,p,a,q,t) && Traversal.across(c,a,q)!=null)
                exit=q;
        }
        return s.support.guard(c,s,p,a,exit,nav,t);
    }

    /** Lava in one of the squares around the paws, or one step up, reaches them next. */
    private static double flow(Location at){
        double least=9;
        var world=at.getWorld();
        int x=at.getBlockX(),y=at.getBlockY(),z=at.getBlockZ();
        for(int i=x-3;i<=x+3;i++)for(int j=z-3;j<=z+3;j++)for(int k=y;k<=y+1;k++){
            if(!world.isChunkLoaded(i>>4,j>>4) || world.getBlockAt(i,k,j).getType()!=Material.LAVA)continue;
            double dx=Math.max(0,Math.abs(i+.5-at.getX())-.5),dz=Math.max(0,Math.abs(j+.5-at.getZ())-.5);
            least=Math.min(least,Math.hypot(dx,dz));
        }
        return least;
    }

    /** How near a spreading flow may come, how far to go, and the shortest gain worth a move. */
    private static final double NEAR=1.35,GAIN=.6;
    private static final double[] AWAY={3,2};
    private static final int WAYS=12,TRIES=3,HURRY=14;

    // A wolf that waited beside an opponent used to watch the lava come
    // down the hill for three seconds and moved only once it burned. Go
    // out of its way, towards the opponent where both are possible.
    static boolean creeping(Companion c,Player p,Location a,Pathfinder nav,long t){
        var w=c.wolf;
        if(w.isInLava() || w.getFireTicks()>0 || w.isInWater() || !Precision.controlled(w))return false;
        var s=Pack.state(c);
        if(s.refuge!=null){
            if(t<s.refugeUntil && nav.hasPath() && s.refuge.getWorld()==a.getWorld() && flow(s.refuge)>NEAR)return true;
            s.refuge=null;
        }
        if(!w.isOnGround() || c.motion.airborne() || !c.app.hazards.lavaMoves(a))return false;
        double now=flow(a);
        var b=p.getLocation();
        return now<=NEAR && leave(c,s,a,b,nav,t,q->Math.min(flow(q),3)-now-GAIN-.08*q.distance(b)+.08*a.distance(b));
    }

    /** Walks to the spot nearby that is worth the most, if one is worth more than nothing. */
    private static boolean leave(Companion c,Pack.State s,Location a,Location b,Pathfinder nav,long t,
                                 java.util.function.ToDoubleFunction<Location> worth){
        record Spot(Location at,double value){}
        var spots=new java.util.ArrayList<Spot>();
        double heading=Math.atan2(b.getZ()-a.getZ(),b.getX()-a.getX());
        for(double size:AWAY)for(int i=0;i<WAYS;i++){
            double turn=heading+2*Math.PI*i/WAYS;
            var q=stand(c,a.clone().add(size*Math.cos(turn),0,size*Math.sin(turn)));
            if(q==null)continue;
            double value=worth.applyAsDouble(q)-.35*Evasion.crowd(c,q,t);
            if(value>0)spots.add(new Spot(q,value));
        }
        spots.sort(java.util.Comparator.comparingDouble(q->-q.value));
        for(var spot:spots.subList(0,Math.min(TRIES,spots.size()))){
            if(!c.app.reservePath())return false;
            var route=nav.findPath(spot.at);
            if(route==null || !route.canReachFinalPoint() || !cool(c,a,route) || !nav.moveTo(route,Pace.WALK))continue;
            s.stride.reset();s.precision.fine.clearGuide();
            s.goal=null;s.controlling=s.avoiding=true;s.flank=false;s.next=0;
            s.refuge=spot.at;s.refugeUntil=t+HURRY;
            return true;
        }
        return false;
    }

    /** The floor at this place, up to one block higher or two lower, without lava beside it. */
    private static Location stand(Companion c,Location q){
        if(!Traversal.loaded(q))return null;
        for(int up=1;up>=-2;up--){
            var at=q.clone().add(0,up,0);
            at.setY(at.getBlockY());
            if(!floor(at))continue;
            var top=at.getBlock().getRelative(BlockFace.DOWN).getBoundingBox();
            at.setY(top.getMaxY());
            var body=at.getBlock();
            return !c.wolf.collidesAt(at) && !body.isLiquid() && !body.getRelative(BlockFace.UP).isLiquid() &&
                    !Landing.danger(body.getType()) &&
                    !Footing.heat(at.getWorld(),at.getX(),at.getY(),at.getZ(),c.wolf.getWidth()*.5+.02)?at:null;
        }
        return null;
    }

    /** Whether no step of this way comes nearer to lava than the wolf stands now. */
    private static boolean cool(Companion c,Location a,com.destroystokyo.paper.entity.Pathfinder.PathResult route){
        double now=Math.min(flow(a),.9)-.35;
        for(var step:PathNodes.steps(c,route))
            if(step.getBlock().getType()==Material.LAVA || step.distanceSquared(a)>.5 && flow(step)<now)return false;
        return true;
    }

    // Leave the square while the opponent aims. Walking directly away
    // down the line of sight makes the next pour just as easy.
    static boolean sidestepPour(Companion c,Player p,Location a,Location aim,Pathfinder nav,long t){
        var w=c.wolf;
        var inv=p.getInventory();
        var main=inv.getItemInMainHand().getType();
        var other=inv.getItemInOffHand().getType();
        boolean loaded=main==Material.LAVA_BUCKET || other==Material.LAVA_BUCKET;
        if(!loaded && main!=Material.BUCKET && other!=Material.BUCKET)return false;
        var b=p.getLocation();
        double x=a.getX()-b.getX(),z=a.getZ()-b.getZ(),d=Math.hypot(x,z);
        if(d<.05 || d>9 || Math.abs(b.getY()-a.getY())>1.1 ||
                d<=Tactics.meleeReach(w,p) && t>=c.nextAttack)return false;
        boolean under=aim!=null && Math.abs(a.getY()-aim.getY())<=.8 && a.distanceSquared(aim)<2.56;
        double heading=Math.toRadians(b.getYaw());
        if(!under && (b.getPitch()<8 || z*Math.cos(heading)-x*Math.sin(heading)<.87*d))return false;
        var s=Pack.state(c);
        if(!AfterRetreat.ready(c,s,p,a,t,true,true) || !Evasion.visible(c,p) || Reputation.intervening(c) ||
                Pack.protectOwner(c,s.enemy(p.getUniqueId()),c.owner(),b,s.intent,t))return false;
        if(scorched(c,s,p,a,b,nav,t))return true;
        if(!loaded || d>5.35)return false;
        // Leave the threatened block on whichever axis can clear it first.
        // Keep useful momentum. Cut across the aim at close range and favour
        // getting out of pouring range if the opponent is already farther away.
        double best = Double.NEGATIVE_INFINITY;
        Location chosen = null;
        x /= d;
        z /= d;
        var velocity = w.getVelocity();
        double ax = under ? a.getX() - aim.getX() : 0;
        double az = under ? a.getZ() - aim.getZ() : 0;
        for (int i = 0; i < 8; i++) {
            double dx = Math.cos(i * Math.PI / 4) * 1.9;
            double dz = Math.sin(i * Math.PI / 4) * 1.9;
            double outward = dx * x + dz * z;
            double lateral = dz * x - dx * z;
            if (Math.hypot(d * x + dx, d * z + dz) < 1.05 || outward < -1.2 && d < 2) continue;
            var exit = a.clone().add(dx, 0, dz);
            double momentum = dx * velocity.getX() + dz * velocity.getZ();
            double clearance = Math.max(Math.abs(ax + velocity.getX() + dx * .42),
                                        Math.abs(az + velocity.getZ() + dz * .42));
            double value = 7 * momentum + 3 * clearance + outward * (d >= 3.5 ? 1.6 : .3)
                    + .72 * Math.abs(lateral) - .75 * Evasion.crowd(c, exit, t);
            if (value <= best || !Stride.clear(c, p, a, exit) || !AfterRetreat.pad(c, s, p, a, exit, t)
                    || NarrowLane.unsafe(exit) || Traversal.across(c, a, exit) == null
                    || Traversal.across(c, exit, exit.clone().add(dx * .3, 0, dz * .3)) == null) continue;
            chosen = exit;
            best = value;
        }
        if(chosen!=null)return s.support.guard(c,s,p,a,chosen,nav,t);
        // On a hillside no such step is level enough. Walk to the side of where the bucket points.
        double lx=-Math.sin(heading),lz=Math.cos(heading);
        return leave(c,s,a,b,nav,t,q->Math.abs((q.getX()-b.getX())*lz-(q.getZ()-b.getZ())*lx)-
                Math.abs((a.getX()-b.getX())*lz-(a.getZ()-b.getZ())*lx)-.9);
    }
}
