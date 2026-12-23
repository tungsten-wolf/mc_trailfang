package dev.trailfang;

import java.util.Set;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

/** A real crack under the paws takes priority over the current attack route.
 * Give nearby packmates a few ticks to make room on the same strip. */
final class CrackingFloor {
    private Location goal;
    private UUID enemy;
    private long until;

    static void warn(Companion c,Block block,Player p,Set<UUID> affected,long t){
        var s=Pack.state(c);
        var at=c.wolf.getLocation();
        if(!ready(c,s,p,at,t))return;
        var cut=block.getLocation().add(.5,1,.5);
        cut.setY(at.getY());
        var exit=choose(c,s,p,at,cut,t,false);
        if(exit==null || !s.crack.start(c,s,p,at,exit,t))return;
        // Only animals actually between the escape and the next safe pad
        // need to yield. Recheck the current target and feet, not an old slot.
        for(var member:Pack.role(p,c.ownerId).positions){
            if(affected.contains(member.id()))continue;
            var mate=c.app.pets.get(member.id());
            if(mate==null || !c.ownerId.equals(mate.ownerId) || mate.wolf.getTarget()!=p ||
                    mate.wolf.getWorld()!=at.getWorld())continue;
            var feet=mate.wolf.getLocation();
            if(feet.distanceSquared(exit)>2.56 || feet.distanceSquared(cut)<=feet.distanceSquared(exit))continue;
            var state=Pack.state(mate);
            if(state.crack.active(p,t) || !ready(mate,state,p,feet,t))continue;
            var room=choose(mate,state,p,feet,cut,t,true);
            if(room!=null)state.crack.start(mate,state,p,feet,room,t);
        }
    }

    private static boolean ready(Companion c,Pack.State s,Player p,Location a,long t){
        return AfterRetreat.ready(c,s,p,a,t,true) && !Reputation.intervening(c) &&
                !Pack.protectOwner(c,s.enemy(p.getUniqueId()),c.owner(),p.getLocation(),s.intent,t) &&
                Traversal.loaded(a) && !c.hazardAt(a);
    }

    private static boolean clear(Companion c,Pack.State s,Player p,Location a,Location end,long t){
        if(end.getWorld()!=a.getWorld() || a.distanceSquared(end)>5 ||
                !AfterRetreat.pad(c,s,p,a,end,t))return false;
        var reached=Traversal.across(c,a,end);
        if(reached==null || reached.distanceSquared(end)>=.0025)return false;
        double length=Math.sqrt(OwnerIntent.horizontalSquared(a,end));
        if(length<.1)return true;
        var brake=end.clone().add(.36*(end.getX()-a.getX())/length,0,.36*(end.getZ()-a.getZ())/length);
        return Traversal.loaded(brake) && Traversal.surface(c,brake,.03,.03)!=null &&
                Stride.inside(c,p,brake) && Perch.guardRoom(c,brake) && !c.hazardAt(brake) &&
                !Landing.touchesSculk(brake) && c.motion.safeCombatPath(end,brake);
    }

    private static Location choose(Companion c,Pack.State s,Player p,Location a,Location cut,long t,boolean yield){
        var base=yield?a.toBlockLocation().add(.5,0,.5):cut;
        var b=p.getLocation();
        double best=Double.POSITIVE_INFINITY;
        Location chosen=null;
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
            if(x==0 && z==0)continue;
            var q=new Location(a.getWorld(),base.getX()+x,a.getY(),base.getZ()+z);
            if(yield && q.distanceSquared(cut)<=a.distanceSquared(cut)+.3 || !Traversal.loaded(q))continue;
            var to=Traversal.surface(c,q,.55,.55);
            if(to==null || !Stride.clear(c,p,a,to) || !clear(c,s,p,a,to,t))continue;
            double cost=to.distanceSquared(a)+Math.abs(to.getY()-a.getY())+
                    (b.distance(a)-b.distance(to))*.65;
            if(!to.getWorld().getNearbyLivingEntities(to,.55,.75,e->e!=c.wolf && e.isCollidable()).isEmpty())
                cost+=2;
            if(cost<best){best=cost;chosen=to;}
        }
        return chosen;
    }

    private boolean start(Companion c,Pack.State s,Player p,Location a,Location exit,long t){
        if(!s.support.guard(c,s,p,a,exit,c.wolf.getPathfinder(),t))return false;
        enemy=p.getUniqueId();goal=exit;until=t+8;
        return true;
    }

    private boolean active(Player p,long t){
        return goal!=null && t<=until && p.getUniqueId().equals(enemy);
    }

    boolean move(Companion c,Pack.State s,Player p,Location a,long t){
        if(!active(p,t) || !ready(c,s,p,a,t) || !clear(c,s,p,a,goal,t) ||
                !Stride.clear(c,p,a,goal) || a.distanceSquared(goal)<.05){
            goal=null;return false;
        }
        return s.support.guard(c,s,p,a,goal,c.wolf.getPathfinder(),t);
    }

    void carry(Companion c,Pack.State s,long t){
        if(goal==null)return;
        if(t>until || !(c.wolf.getTarget() instanceof Player p) || !active(p,t)){goal=null;return;}
        if(s.goal==goal && s.avoiding)move(c,s,p,c.wolf.getLocation(),t);
    }
}
