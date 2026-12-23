package dev.trailfang;

import java.util.*;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.entity.minecart.ExplosiveMinecart;
import org.bukkit.util.Vector;

/** Per scan tick. A rail pile is poor footing before ignition, not an
 * explosion. Only a positively observed, stopped cart ends a movement alarm. */
final class CartWatch {
    record Rail(UUID world,int x,int y,int z) {}
    private final Map<Hazards.Zone,UUID> rolling=new IdentityHashMap<>();
    private final Map<UUID,Rail> parked=new HashMap<>();
    private final Map<Rail,Integer> counts=new HashMap<>();
    private final Map<Rail,Vector> piles=new LinkedHashMap<>();

    void reset(){
        rolling.clear();parked.clear();counts.clear();piles.clear();
    }

    void still(ExplosiveMinecart cart,Vector from){
        Rail rail=new Rail(cart.getWorld().getUID(),from.getBlockX(),from.getBlockY(),from.getBlockZ());
        // Two adjacent scan cells can report the same minecart.
        if(parked.putIfAbsent(cart.getUniqueId(),rail)==null && counts.merge(rail,1,Integer::sum)==3)
            piles.put(rail,from.clone());
    }

    void moving(Hazards.Zone zone,ExplosiveMinecart cart){
        rolling.put(zone,cart.getUniqueId());
    }

    UUID single(Hazards.Zone zone,List<Hazards.Zone> hazards,Vector body){
        UUID id=rolling.get(zone);
        if(id==null)return null;
        for(var other:hazards)
            if(other!=zone && other.clearance(body)<=.65)return null;
        return id;
    }

    boolean stopped(UUID id){
        if(id==null)return false;
        var rail=parked.get(id);
        return rail!=null && counts.get(rail)==1;
    }

    static boolean closing(Vector offset,Vector delta,double radius){
        double n=delta.lengthSquared();
        if(n<1.e-6)return false;
        double f=Math.clamp(-offset.dot(delta)/n,0,1);
        if(f<=0)return false;
        return offset.clone().add(delta.clone().multiply(f)).lengthSquared()<radius*radius;
    }

    // When the shield faces an unlit pile, the back can be in biting range
    // from a dry square beyond the player. Leave room to brake, and send
    // only the nearest wolf on that side. Never change a fuse warning.
    static double rearBuffer(double gap,boolean blocking) {
        return blocking ? Math.clamp(gap+1.16,2.62,3.72) : 3.72;
    }

    private static boolean freeShoulder(Pack.Role role,Companion c,Location target,Vector center,double distance) {
        UUID self=c.wolf.getUniqueId();
        for(var mate:role.positions){
            if(self.equals(mate.id()) || mate.at().getWorld()!=target.getWorld())continue;
            if(mate.at().toVector().distanceSquared(center)<3.72*3.72)return false;
            double d=mate.at().distance(target);
            if((d<distance || d==distance && mate.id().compareTo(self)<0) &&
                    Hunt.along(mate.at(),target,target.getDirection())<-.63*d)return false;
        }
        return true;
    }

    // Stay out of cramming range, spread around a stack and leave a
    // usable retreat. Do not scatter a whole pack over a lone parked cart.
    boolean circle(Companion c,Pack.State s,Player p,Location a,Location b,long t){
        if(piles.isEmpty() || !AfterRetreat.ready(c,s,p,a,t,true) || Reputation.intervening(c) ||
                c.hazardAt(a) || !Evasion.visible(c,p))return false;
        Vector center=null;
        Rail rail=null;
        double best=6.25*6.25;
        for(var entry:piles.entrySet()){
            if(!entry.getKey().world.equals(a.getWorld().getUID()))continue;
            var point=entry.getValue();
            double d=point.distanceSquared(a.toVector());
            if(d<best && Math.abs(point.getY()-a.getY())<1.3){best=d;center=point;rail=entry.getKey();}
        }
        if(center==null || !BlastRisk.loaded(a.getWorld(),center,a,.4))return false;
        Vector offset=a.toVector().subtract(center).setY(0);
        double radius=offset.length();
        if(radius>4.75 && !closing(offset,b.toVector().subtract(a.toVector()).setY(0),4.05))return false;
        var eye=c.wolf.getEyeLocation();
        var ray=center.clone().add(new Vector(0,.3,0)).subtract(eye.toVector());
        if(ray.lengthSquared()>.01 && eye.getWorld().rayTraceBlocks(eye,ray,ray.length(),
                FluidCollisionMode.NEVER,true)!=null)return false;
        double angle=Math.atan2(offset.getZ(),offset.getX());
        var foe=b.toVector().subtract(center).setY(0);
        double cross=offset.getX()*foe.getZ()-offset.getZ()*foe.getX();
        double side=Math.abs(cross)>.42?Math.copySign(1,cross):s.side==0?1:s.side;
        double score=Double.NEGATIVE_INFINITY;
        Location chosen=null;
        var role=Pack.role(p,c.ownerId);
        // A clean arc to the opponent now exists, outside the danger area.
        if(radius>=3.8 && !closing(offset,b.toVector().subtract(a.toVector()).setY(0),3.6) &&
                center.distanceSquared(b.toVector())>12.96)return false;
        // The pile can shield the front, but not the far shoulder. Commit
        // only when the last step to a rear bite also stays clear of the rail.
        double d=a.distance(b),bite=Tactics.meleeReach(c.wolf.getWidth(),p.getWidth());
        // The attack was resolved before movement. Spend the bite cooldown
        // on the open side of the defender, away from the pile. Do not
        // follow a turn of the shield back into the carts.
        boolean tight=foe.lengthSquared()<2.25*2.25;
        long age=t-s.enemy(p.getUniqueId()).ownBite;
        if(tight && age>=0 && age<=2 && radius<3.72) {
            role.rail=rail;
            role.railUntil=t+32;
        }
        if(radius<(tight?5.32:4.4) && radius>.2 && c.nextAttack>t && d<(tight?4.3:bite+1.65) &&
                offset.dot(a.toVector().subtract(b.toVector()))>0) {
            for(double length:new double[]{2.45,1.65,.9}){
                var away=a.clone().add(offset.clone().multiply(length/radius));
                if(Stride.clear(c,p,a,away) && AfterRetreat.pad(c,s,p,a,away,t) &&
                        Traversal.walk(c,a,away,true)!=null && Evasion.crowd(c,away,t)<.8)
                    return s.support.guard(c,s,p,a,away,c.wolf.getPathfinder(),t);
            }
        }
        if(d<=bite)return false;
        if((!tight || !rail.equals(role.rail) || t>=role.railUntil) &&
                d<bite+2.65 && c.nextAttack<=t && Math.abs(a.getY()-b.getY())<.12 &&
                p.getNoDamageTicks()<=p.getMaximumNoDamageTicks()/2 &&
                c.resolve.showingBack(p.getUniqueId(),a,t) && Hunt.along(a,b,b.getDirection())<-.63*d){
            var delta=b.toVector().subtract(a.toVector()).setY(0).multiply((d-bite+.16)/d);
            var to=a.clone().add(delta);
            double keep=rearBuffer(foe.length(),p.isBlocking());
            if(!closing(offset,delta,keep) && (keep>=3.72 ||
                    freeShoulder(role,c,b,center,d) && !closing(offset,delta.clone().multiply(1.15),2.31)) &&
                    AfterRetreat.pad(c,s,p,a,to,t) && Survey.line(c,p,to) &&
                    Evasion.crowd(c,to,t)<.65 && Traversal.across(c,a,to)!=null)
                return s.support.guard(c,s,p,a,to,c.wolf.getPathfinder(),t);
        }
        double keep=PvpManeuvers.reach(p)+.9;
        for(double turn:new double[]{.46,-.46,.28,-.28,0}){
            double dir=angle+side*turn;
            double ux=Math.cos(dir),uz=Math.sin(dir);
            // Widen the arc only where the player's reach cuts across it.
            double along=ux*foe.getX()+uz*foe.getZ();
            double across=uz*foe.getX()-ux*foe.getZ();
            double r=tight ? Math.clamp(radius,4.68,5.06) : Math.clamp(radius,4.1,4.55);
            if(Math.abs(across)<keep)
                r=Math.clamp(along+Math.sqrt(keep*keep-across*across),r,6.05);
            var to=new Location(a.getWorld(),center.getX()+r*ux,a.getY(),center.getZ()+r*uz);
            var delta=to.toVector().subtract(a.toVector()).setY(0);
            if(delta.lengthSquared()>5.29)to=a.clone().add(delta.normalize().multiply(2.3));
            double gap=to.toVector().subtract(center).setY(0).length();
            if(gap<Math.min(radius+.1,3.78) || !Stride.clear(c,p,a,to) ||
                    !AfterRetreat.pad(c,s,p,a,to,t) || Traversal.across(c,a,to)==null ||
                    NarrowLane.unsafe(to))continue;
            double value=Math.min(gap,4.35)*.46-to.distance(b)*.32+(turn>0?.52:0);
            for(var mate:role.positions){
                if(!c.wolf.getUniqueId().equals(mate.id()) && mate.at().getWorld()==a.getWorld())
                    value-=Math.max(0,1.8-to.distance(mate.at()))*.95;
            }
            if(value>score){score=value;chosen=to;}
        }
        return s.support.guard(c,s,p,a,chosen,c.wolf.getPathfinder(),t);
    }
}
