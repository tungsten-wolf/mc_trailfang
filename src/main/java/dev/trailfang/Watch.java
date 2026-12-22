package dev.trailfang;

import java.util.List;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/** Small head movements while free. No forced sitting, delayed food or pause
 * in a return order. Resting here simply yields to ordinary wolf goals. */
final class Watch {
    private long battle=-9999,calm=-9999,next;
    private boolean checked;
    private Location last;
    static int caution(Companion c) {
        int seed=c.wolf.getUniqueId().hashCode();
        int mixed=seed*0x9e3779b9;
        return Math.floorMod(mixed^(mixed>>>16),11);
    }
    void remember(Companion c,long now) {
        var foe=c.wolf.getTarget();
        if(foe==null || c.sitHome!=null || c.transferring || !c.free())return;
        battle=now;checked=false;calm=-9999;
        if((now+c.wolf.getEntityId())%4==0 && foe.getWorld()==c.wolf.getWorld() &&
                c.wolf.hasLineOfSight(foe))last=foe.getLocation();
    }

    private static Companion lagging(List<Companion> pack,Companion c,Location here) {
        Companion far=null;
        double best=30;
        for(Companion m:pack) {
            if(m==c || m.sitHome!=null || m.wolf.getWorld()!=here.getWorld() || !m.free() ||
                    m.retreating || m.inCombat() || m.escape!=null || m.fetch!=null)continue;
            double gap=m.wolf.getLocation().distanceSquared(here);
            if(gap>best && gap<196 && c.wolf.hasLineOfSight(m.wolf)){best=gap;far=m;}
        }
        return far;
    }

    void idle(Companion c,Player owner,List<Companion> pack,Location here,long now,long still) {
        if(!WorkSpace.available(c,now) || c.wolf.getPathfinder().hasPath() || c.wolf.getWorld()!=here.getWorld() ||
                c.wolf.getLocation().distanceSquared(here)>21 || !c.wolf.hasLineOfSight(owner))return;
        if(calm<0)calm=now;
        int alert=caution(c);
        boolean after=!checked && now-battle<140 && now-calm>=3 && now-calm<=14;
        if(!after && (still<26 || now<next))return;
        Location at=c.wolf.getLocation();
        if(!Pack.safe(c,at) || Landing.touchesSculk(at))return;
        next=now+110-5*alert+Math.floorMod(now+13*alert,36);
        Location look=null;
        if(after) {
            checked=true;
            if(last!=null && last.getWorld()==at.getWorld() && last.distanceSquared(at)<81)
                look=last.clone().add(0,.65,0);
            last=null;
        } else {
            Companion behind=lagging(pack,c,here);
            if(behind!=null)look=behind.wolf.getEyeLocation();
            else if(still<58 || Math.floorMod(now/8+alert,4)==0)return;
        }
        if(look==null) {
            Vector dir=at.toVector().subtract(here.toVector()).setY(0);
            if(dir.lengthSquared()<.4)return;
            dir.normalize().rotateAroundY((alert-5)*.15+Math.sin(now*.11)*.5);
            look=at.clone().add(dir.multiply(2.7)).add(0,.6,0);
        }
        if(Traversal.loaded(look) && c.wolf.hasLineOfSight(look))
            c.wolf.lookAt(look,14+alert,12);
    }
}
