package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.data.Levelled;
import org.bukkit.entity.Player;
import com.destroystokyo.paper.entity.Pathfinder;

/** At a normal river bank the dry node is one block ABOVE the water cell.
 * Check the supporting blocks, not just the air at the navigation node.
 * No motion, swimming or landing rule is changed here. */
final class Waterline {
    private Waterline() {}

    /** Water that a wolf swims in. Rivers and lakes are full of plants, and such a block does not report WATER as its type. */
    static boolean wet(Material type) {
        return type==Material.WATER || type==Material.SEAGRASS || type==Material.TALL_SEAGRASS ||
                type==Material.KELP || type==Material.KELP_PLANT;
    }

    static int surface(Location at) {
        if(!Traversal.loaded(at))return Integer.MIN_VALUE;
        if(Waterline.wet(at.getBlock().getType()))return at.getBlockY()+1;
        if(Waterline.wet(at.clone().subtract(0,1,0).getBlock().getType()))return at.getBlockY();
        return Integer.MIN_VALUE;
    }

    static boolean pool(Companion c,Location point,Location hazard) {
        int top=surface(point);
        if(top==Integer.MIN_VALUE || point.getY()>top+.05)return false;
        Location water=point.toBlockLocation().add(.5,0,.5);
        water.setY(top-1);
        if(!Bank.shallow(c,water,hazard))return false;
        var fluid=water.getBlock().getBlockData();
        if(fluid instanceof Levelled level && level.getLevel()!=0)return false;
        Location head=point.clone();
        head.setY(top);
        return Traversal.loaded(head) && Landing.safeStep(head) && !c.wolf.collidesAt(head) &&
                !PvpTactics.nearAvoid(head,hazard) && !c.hazardAt(head);
    }

    // Only switch to the raised-bank test if a wet endpoint and the lip
    // share a surface. Keep the original level transition for a flooded path.
    static int crossing(Location from,Location to) {
        int a=surface(from), b=surface(to);
        int top=Math.max(a,b);
        if(top==Integer.MIN_VALUE || a!=Integer.MIN_VALUE && a!=top || b!=Integer.MIN_VALUE && b!=top)
            return Integer.MIN_VALUE;
        if(a==Integer.MIN_VALUE && Math.abs(from.getY()-top)>.05 ||
                b==Integer.MIN_VALUE && Math.abs(to.getY()-top)>.05 ||
                Math.max(from.getY(),to.getY())>top+.05 ||
                Math.min(from.getY(),to.getY())<top-1.001)return Integer.MIN_VALUE;
        return top;
    }

    // Once a short opening closes, steer to solid ground instead of swimming
    // parallel to a retreating opponent. The existing bite check runs first.
    static boolean leave(Companion c,Pack.State s,Player p,Location here,Pathfinder nav,Location hazard,double bite) {
        int top=surface(here);
        if(top==Integer.MIN_VALUE)return false;
        if(!s.stride.towardWater(s) && s.stride.keep(c,s,p,here,nav,hazard,Stride.Kind.WADE))return true;
        Location center=p.getLocation();
        Location origin=here.toBlockLocation().add(.5,0,.5);
        origin.setY(top);
        Location best=null;
        double cost=Double.POSITIVE_INFINITY;
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++) {
            if(dx*dx+dz*dz>5 || dx==0 && dz==0)continue;
            Location pad=origin.clone().add(dx,0,dz);
            if(!Stride.dry(c,p,pad,hazard) || ShoreApproach.water(pad))continue;
            double gap=center.distance(pad);
            double score=here.distance(pad)+s.surf.penalty(pad,c.app.time);
            score+=Math.max(0,center.distance(here)-gap)*1.7;
            if(dx!=0 && dz!=0)score+=.36;
            if(gap> bite && Hunt.inReach(c,p,pad,.15))score+=.5;
            if(score<cost && Bank.wadable(c,p,here,pad,hazard)) {
                best=pad;
                cost=score;
            }
        }
        return best!=null && s.stride.issue(c,s,p,here,nav,hazard,best,Stride.Kind.WADE,5);
    }

    static boolean clear(Companion c,Player enemy,Location from,Location to,Location hazard,int top) {
        Location start=from.clone(),end=to.clone();
        start.setY(top);end.setY(top);
        if(!Footing.clear(start,end) || !c.motion.safeCombatPath(start,end))return false;
        double distance=start.distance(end);
        int samples=Math.max(1,(int)Math.ceil(distance/.18));
        double wet=0;
        // Commit to at most the near strip when entering. Keep the longer
        // escape available for a wolf already knocked into the river.
        double limit=surface(from)==Integer.MIN_VALUE?1.35:2.35;
        int x=Integer.MIN_VALUE,z=Integer.MIN_VALUE;
        boolean water=false;
        for(int i=0;i<=samples;i++) {
            double f=i/(double)samples;
            Location at=start.clone().add((end.getX()-start.getX())*f,0,(end.getZ()-start.getZ())*f);
            if(!Traversal.loaded(at) || !at.getWorld().getWorldBorder().isInside(at) ||
                    !Stride.inside(c,enemy,at) || PvpTactics.nearAvoid(at,hazard) || c.wolf.collidesAt(at))return false;
            if(at.getBlockX()!=x || at.getBlockZ()!=z || i==samples) {
                x=at.getBlockX();z=at.getBlockZ();
                water=surface(at)==top;
                if(water) {
                    if(!pool(c,at,hazard))return false;
                } else {
                    Location pad=Traversal.pad(c,at);
                    if(pad==null || Math.abs(pad.getY()-top)>.05)return false;
                }
            }
            if(water)wet+=distance/samples;
            if(wet>limit)return false;
        }
        return true;
    }
}
