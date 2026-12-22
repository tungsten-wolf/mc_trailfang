package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/** Approach the low side of a lip, then leave the actual ascent to Step/Paper. */
final class Ledge {
    private Ledge() {}

    // This replaces only Step.attempt's stall threshold. The block's top,
    // headroom, jump eligibility, one-block limit and assist cooldown are
    // checked by Step exactly as before. No new attributes or velocity writes.
    static int delay(int normal,Companion c,Location from,int x,int z) {
        if(c.escape!=null || c.kite!=null || c.diving.active || c.motion.airborne() ||
                c.wolf.getFireTicks()>0 || c.wolf.isInWater() || c.wolf.isInLava() ||
                !c.wolf.isOnGround() || !c.free())return normal;
        Location top=new Location(from.getWorld(),x+.5,from.getBlockY()+1,z+.5);
        if(!Footing.clear(from,top) || !c.motion.safeCombatPath(from,top) ||
                top.getY()-from.getY()>1.01 || Traversal.pad(c,top)==null)return normal;
        if(c.wolf.getTarget() instanceof Player p && c.canFight() && c.grudge.foes.contains(p.getUniqueId()) &&
                p.getWorld()==from.getWorld() && Stride.inside(c,p,top) &&
                !p.isBlocking() && c.wolf.hasLineOfSight(p) &&
                (Hunt.inReach(c,p,from,.55) || Hunt.inReach(c,p,top,.12)) &&
                Campaign.facing(p.getLocation(),from)>.1)return 0;
        return Math.min(2,normal);
    }

    static boolean move(Companion c,Pack.State s,Player p,Location here,Location center,Vector front,
                        Vector radial,Pack.Role role,Pathfinder nav,Location hazard) {
        if(!c.wolf.isOnGround() || c.motion.airborne() || c.diving.active ||
                c.wolf.isInWater() || c.wolf.getFireTicks()>0 ||
                center.getY()-here.getY()>2.15 || center.getY()-here.getY()<-.7)return false;
        if(s.stride.keep(c,s,p,here,nav,hazard,Stride.Kind.ALIGN) ||
                s.stride.keep(c,s,p,here,nav,hazard,Stride.Kind.CLIMB))return true;
        Location lip=null;
        for(double len:new double[]{.53,.89,1.28,1.64}) {
            Location next=here.clone().subtract(radial.clone().multiply(len));
            if(!Traversal.loaded(next))return false;
            var b=next.getBlock();
            if(b.isPassable())continue;
            if(b.isLiquid() || Landing.danger(b.getType()) || Traversal.irregular(b.getType()))return false;
            Location top=next.toBlockLocation().add(.5,1,.5);
            if(top.getY()-here.getY()<=.60 || !Stride.dry(c,p,top,hazard) || !Step.clear(top.getWorld(),
                    top.getBlockX(),here.getBlockY(),top.getBlockZ()))return false;
            lip=top;
            break;
        }
        if(lip==null)return false;
        boolean exposed=Hunt.inReach(c,p,lip,.35) && Campaign.facing(center,here)>.10 && !p.isBlocking();
        // A clear step away from the front is better than sidetracking a wolf
        // that can already climb unseen behind a player.
        if(!exposed && center.getY()-here.getY()>.6)return false;
        int side=Hunt.side(c,s,role,here,center,front);
        double sx=radial.getZ(),sz=-radial.getX();
        Location sideTop=null;
        for(int turn:new int[]{side,-side}) {
            Location across=lip.clone().add(sx*turn,0,sz*turn).toBlockLocation().add(.5,0,.5);
            if(across.distanceSquared(lip)<.1 || !Traversal.loaded(across))continue;
            Location level=across.clone().subtract(0,1,0);
            Location low=Traversal.surface(c,level,.60,.24);
            if(low!=null && Stride.dry(c,p,low,hazard)) {
                if(Traversal.walk(c,here,low,false)!=null &&
                        s.stride.issue(c,s,p,here,nav,hazard,low,Stride.Kind.ALIGN,5))return true;
                // The diagonal clips the high block. Align parallel to it.
                Location lane=here.clone().add(sx*turn,0,sz*turn);
                Location safe=Traversal.walk(c,here,lane,false);
                if(safe!=null && Traversal.walk(c,safe,low,false)!=null &&
                        s.stride.issue(c,s,p,here,nav,hazard,safe,Stride.Kind.ALIGN,4))return true;
            }
            if(sideTop==null && exposed && Stride.dry(c,p,across,hazard) &&
                    Step.clear(across.getWorld(),across.getBlockX(),here.getBlockY(),across.getBlockZ()) &&
                    Footing.clear(here,across) && c.motion.safeCombatPath(here,across))sideTop=across;
        }
        return sideTop!=null && s.stride.issue(c,s,p,here,nav,hazard,sideTop,Stride.Kind.CLIMB,5);
    }
}
