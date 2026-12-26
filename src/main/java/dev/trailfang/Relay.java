package dev.trailfang;

import java.util.List;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/** Choose a pair, never a global attack token. The bite check has already
 * taken place when the footwork runs. Facing a raised shield stays unrestricted. */
final class Relay {
    UUID outside,inside;
    int side;
    private long until;
    void select(List<Companion> group,Player p,Location center,Vector front,Habits memory,long t) {
        if(group.size()<2 || p.isBlocking() || Puddle.deep(p)) {outside=inside=null;return;}
        Companion relief=null,partner=null;
        double best=0;
        for(Companion c:group) {
            Location from=c.wolf.getLocation();
            if(from.distanceSquared(center)>18 || !c.wolf.hasLineOfSight(p))continue;
            UUID id=c.wolf.getUniqueId();
            double face=Hunt.along(from,center,front);
            Pack.State state=Pack.state(c);
            Pack.History h=state.enemies.get(p.getUniqueId());
            boolean hurt=h!=null && t-h.hurtAt<=12;
            boolean focus=memory.focused(id,t);
            boolean turned=memory.turning(t)!=0 && face>1 && Hunt.inReach(c,p,from,.6);
            if(!hurt && !focus && !turned && (c.nextAttack<=t+5 || face<.1 || h==null || t-h.ownBite>12))continue;
            Vitals v=Vitals.of(c);
            double score=(focus?4:0)+(hurt?3:0)+(turned?1:0)+Math.clamp((c.nextAttack-t)/16.,0,1)+
                    v.exposure+(v.fragile?1:0)+(id.equals(outside)&&t<until?.75:0)+.19*face;
            if(score>best || score==best && relief!=null && id.compareTo(relief.wolf.getUniqueId())<0) {
                best=score;relief=c;
            }
        }
        if(relief==null){outside=inside=null;return;}
        Location from=relief.wolf.getLocation();
        double across=Hunt.across(from,center,front);
        int lane=Math.abs(across)>.24?(across>0?1:-1):Pack.state(relief).side;
        if(lane==0)lane=(relief.wolf.getEntityId()&1)==0?1:-1;
        best=Double.NEGATIVE_INFINITY;
        for(Companion c:group) {
            if(c==relief || c.nextAttack>t+5 || c.wolf.getLocation().distanceSquared(center)>64 ||
                    !c.wolf.hasLineOfSight(p) || Pack.state(c).evasion.pressured(t))continue;
            Vitals v=Vitals.of(c);
            if(v.fragile || v.exposure>.56 || v.freshHit(t))continue;
            Location a=c.wolf.getLocation();
            UUID id=c.wolf.getUniqueId();
            double score=2*v.readiness()-.015*Watch.caution(c)-.28*a.distance(center)-.19*Math.max(0,c.nextAttack-t)
                    -.65*Math.clamp(Hunt.across(a,center,front)*lane,-1,1)
                    +(id.equals(inside)&&t<until?.75:0)+.28*KitTactics.relief(c,v,a,center,front,t);
            if(score>best || score==best && partner!=null && id.compareTo(partner.wolf.getUniqueId())<0) {
                best=score;partner=c;
            }
        }
        if(partner==null){outside=inside=null;return;}
        UUID old=outside;
        outside=relief.wolf.getUniqueId();inside=partner.wolf.getUniqueId();
        if(!outside.equals(old) || t>=until || memory.turning(t)!=0) {side=lane;until=t+5;}
    }
}
