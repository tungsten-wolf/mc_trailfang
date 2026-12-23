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

    /** Only this owner and opponent share the place being cut. Check
     * each wolf's own exit, including a wolf getting up as digging starts. */
    static final class Split {
        private Location cut;
        private long until;

        void signal(Location at,long t){cut=at;until=t+20;}
        void cancel(Block b){
            if(cut!=null && cut.getWorld()==b.getWorld() && b.getX()==cut.getBlockX() &&
                    b.getZ()==cut.getBlockZ() && b.getY()+1==cut.getBlockY())cut=null;
        }

        // A rebuilt strip must no longer strand the wolf at the first
        // side pocket. Walk only along an unbroken, level approach to a
        // real bite, with the same opponent visibly facing away.
        boolean rejoined(Companion c,Pack.State s,Player p,Location a,Location b,double d,double bite,long t){
            if(cut==null || t>until+280 || t<=until || cut.getWorld()!=a.getWorld() ||
                    cut.distanceSquared(a)>12.25 || d>bite+2.85 || d<=bite || Math.abs(a.getY()-b.getY())>.08 ||
                    !c.resolve.showingBack(p.getUniqueId(),a,t) || !ready(c,s,p,a,t) || p.isBlocking() ||
                    c.nextAttack>t+4 || s.evasion.pressured(t) || PursuitPolicy.ranged(p,c) ||
                    Hunt.along(a,b,b.getDirection().setY(0))>-.68*d || !Survey.supported(p,b))return false;
            var goal=a.clone().add(b.toVector().subtract(a.toVector()).multiply((d-bite+.32)/d));
            if(!AfterRetreat.pad(c,s,p,a,goal,t) || !Survey.line(c,p,goal) || Traversal.across(c,a,goal)==null ||
                    !AfterRetreat.pad(c,s,p,goal,b,t) || Traversal.across(c,goal,b)==null)return false;
            var nav=c.wolf.getPathfinder();
            return s.stride.keep(c,s,p,a,nav,null,Stride.Kind.SHOULDER) ||
                    s.stride.issue(c,s,p,a,nav,null,goal,Stride.Kind.SHOULDER,4);
        }

        private static boolean gap(Location a){
            if(!Traversal.loaded(a) || a.getBlockY()<a.getWorld().getMinHeight()+2)return false;
            var floor=a.clone().subtract(0,1,0).getBlock();
            return floor.getType().isAir() && floor.getRelative(org.bukkit.block.BlockFace.DOWN).getType().isAir();
        }

        boolean leave(Companion c,Pack.State s,Player p,Location a,long t){
            if(!c.wolf.isOnGround() || Math.abs(a.getY()-a.getBlockY())>.02)return false;
            // At a lip the centre can be in empty space while two paws still
            // touch the deck. Re-centre on that exact face before walking.
            if(a.distanceSquared(p.getLocation())<36 && gap(a) && ready(c,s,p,a,t)){
                var pad=Brink.toes(c,p,a);
                if(pad!=null && Stride.clear(c,p,a,pad))
                    return s.support.guard(c,s,p,a,pad,c.wolf.getPathfinder(),t);
            }
            if(cut==null || t>until || a.getWorld()!=cut.getWorld() || a.distanceSquared(cut)>3 ||
                    Math.abs(a.getY()-cut.getY())>.02 || !Traversal.loaded(cut) ||
                    !Traversal.footing(cut.clone().subtract(0,1,0).getBlock()) || !ready(c,s,p,a,t))return false;
            int x=a.getBlockX()-cut.getBlockX(),z=a.getBlockZ()-cut.getBlockZ();
            if(x==0 && z==0){
                var out=choose(c,s,p,a,cut,t,false);
                return out!=null && s.crack.start(c,s,p,a,out,t);
            }
            if(Math.abs(x)+Math.abs(z)!=1)return false;
            // Only the far tip of a bridge with no other way off. A block
            // next to a normal road is not evidence of a trap.
            var tile=cut.clone().add(x,0,z);
            if(!gap(tile.clone().add(x,0,z)) || !gap(tile.clone().add(z,0,-x)) ||
                    !gap(tile.clone().add(-z,0,x)))return false;
            var exit=cut.clone().subtract(x,0,z);
            return Stride.clear(c,p,a,exit) && clear(c,s,p,a,exit,t) &&
                    s.crack.start(c,s,p,a,exit,t);
        }
    }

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
            // An isolated tile beside the crack is tempting but leaves no
            // escape once the player removes the connector.
            if(!yield && Split.gap(to.clone().add(x,0,z)))cost+=4;
            if(!to.getWorld().getNearbyLivingEntities(to,.55,.75,e->e!=c.wolf && e.isCollidable()).isEmpty())
                cost+=2;
            if(cost<best){best=cost;chosen=to;}
        }
        return chosen;
    }

    private boolean start(Companion c,Pack.State s,Player p,Location a,Location exit,long t){
        if(!s.support.guard(c,s,p,a,exit,c.wolf.getPathfinder(),t))return false;
        enemy=p.getUniqueId();goal=exit;until=t+10;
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
