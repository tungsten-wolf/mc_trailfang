package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/** Short, level swim under a blocked surface. Never dive to get around a wall.
 * Low air, owner-led dives and emergency handling remain with Diving/Motion. */
final class AirPocket {
    private Location opening;
    private long last=-100;

    boolean continuing(long t){return opening!=null && t==last+1;}
    void reset(){opening=null;retry=until=0;last=-100;}
    private long retry,until;

    private static boolean water(Companion c,Location a,Location hazard){
        if(!Traversal.loaded(a) || !a.getWorld().getWorldBorder().isInside(a) ||
                a.getBlock().getType()!=Material.WATER || c.hazardAt(a) || PvpTactics.nearAvoid(a,hazard) ||
                !Perch.guardRoom(c,a) || c.wolf.getTarget() instanceof Player p && !Stride.inside(c,p,a))return false;
        Material below=a.clone().subtract(0,1,0).getBlock().getType();
        return below!=Material.MAGMA_BLOCK && below!=Material.LAVA && !Landing.danger(below);
    }

    static boolean open(Companion c,Location a,Location hazard){
        if(!water(c,a,hazard))return false;
        Location head=a.clone();
        head.setY(a.getBlockY()+1);
        return head.getBlock().isPassable() && !head.getBlock().isLiquid() && !c.hazardAt(head) &&
                !PvpTactics.nearAvoid(head,hazard) && !c.wolf.collidesAt(head) &&
                !c.wolf.collidesAt(head.clone().subtract(0,.45,0));
    }

    static boolean passage(Companion c,Location from,Location to,Location hazard){
        return open(c,to,hazard) && clear(c,from,to,hazard);
    }

    private static boolean clear(Companion c,Location from,Location to,Location hazard){
        if(!c.wolf.isInWater() || !c.wolf.isUnderWater() || from.getWorld()!=to.getWorld() ||
                from.distanceSquared(to)>12.25 || from.getBlockY()!=to.getBlockY() ||
                !Footing.clear(from,to) || !c.motion.safePath(from,to))return false;
        boolean shallow=from.clone().subtract(0,1,0).getBlock().getType()!=Material.WATER;
        int count=Math.max(1,(int)Math.ceil(from.distance(to)/.15));
        double dx=to.getX()-from.getX(),dz=to.getZ()-from.getZ();
        Location prev=from;
        for(int i=0;i<=count;i++){
            Location a=from.clone().add(dx*i/count,0,dz*i/count);
            if(!water(c,a,hazard) || c.wolf.collidesAt(a) ||
                    shallow && a.clone().subtract(0,1,0).getBlock().getType()==Material.WATER ||
                    Traversal.clips(prev,a,c.wolf.getWidth()*.5,c.wolf.getHeight()))return false;
            prev=a;
        }
        return true;
    }

    static Location approach(Companion c,Location at,Location exit,Location hazard){
        if(at.getWorld()!=exit.getWorld() || !open(c,exit,hazard) || at.getBlockY()!=exit.getBlockY())return null;
        Location end=exit.clone();end.setY(at.getY());
        if(clear(c,at,end,hazard))return end;
        // At a one-wide opening the diagonal can shave the corner. Align
        // inside the previous water cell only after checking both legs.
        for(int face=0;face<4;face++){
            Location turn=end.clone().add(face==0?1:face==1?-1:0,0,face==2?1:face==3?-1:0);
            if(turn.distanceSquared(at)<.018 || turn.distanceSquared(at)>=end.distanceSquared(at) ||
                    !clear(c,at,turn,hazard) || !clear(c,turn,end,hazard))continue;
            return turn;
        }
        return null;
    }

    static Location find(Companion c,Location at,Location hazard){
        if(!c.wolf.isInWater() || !c.wolf.isUnderWater() || !water(c,at,hazard) || open(c,at,hazard))return null;
        var above=at.clone().add(0,1,0).getBlock();
        // A deeper water column has no roof at this level. Ascend normally.
        if(above.getType()==Material.WATER || above.isLiquid())return null;
        Location best=null;
        double nearest=12.25;
        for(int ring=1;ring<=3;ring++){
            for(int x=-ring;x<=ring;x++)for(int z=-ring;z<=ring;z++){
                if(Math.max(Math.abs(x),Math.abs(z))!=ring)continue;
                var a=new Location(at.getWorld(),at.getBlockX()+x+.5,at.getY(),at.getBlockZ()+z+.5);
                double d=a.distanceSquared(at);
                if(d<nearest && approach(c,at,a,hazard)!=null){nearest=d;best=a;}
            }
            if(best!=null)break;
        }
        return best;
    }

    boolean swim(Companion c,Location at,Location hazard){
        var w=c.wolf;
        if(!w.isUnderWater() || !w.isInWater() || w.isInLava() || w.getRemainingAir()<100 ||
                w.getFireTicks()>0 || !c.free() || c.escape!=null || c.kite!=null || c.retreating ||
                c.returningHome || c.returningToOwner || c.emergencyRescue || c.motion.airborne() ||
                c.diving.active || c.rest.deepOwner || c.recallUntil>c.app.time || c.app.cfg.swimSpeed<=0){
            opening=null;return false;
        }
        long now=c.app.time;
        Location goal=opening==null || now>until || open(c,at,hazard)?null:approach(c,at,opening,hazard);
        if(goal==null)opening=null;
        if(opening==null){
            if(now<retry)return false;
            retry=now+5;
            opening=find(c,at,hazard);
            if(opening==null)return false;
            until=now+24;
            goal=approach(c,at,opening,hazard);
        }
        if(goal==null || !Precision.steer(w,goal,Math.min(1.2,c.app.cfg.chaseSpeed*c.app.cfg.swimSpeed)))return false;
        last=hazard==null?now:-100;
        if(w.getPathfinder().hasPath())w.getPathfinder().stopPathfinding();
        return true;
    }
}
