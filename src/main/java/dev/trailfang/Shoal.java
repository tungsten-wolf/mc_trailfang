package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/** A pack around an enemy who swims. The ordinary census leaves swimmers out,
 * so each wolf used to fight, flee and wait for itself: one was struck again
 * and again while the others kept away. Every blow throws a swimmer further
 * back than it gets before the next one, so a wolf alone never arrives. Two
 * share the blows and do. Gather out of reach, then go in at once and stay. */
final class Shoal {
    static final double RANGE=12;
    /** Seen ahead of him, and beside or behind him. Then how near a rush needs its wolves. */
    private static final double AHEAD=.62, ASIDE=.42, LET_GO=.72, CLOSE=5.6, START=4.7;
    /** A wolf just struck looks after itself first. */
    private static final int STRUCK=24, BREATH=16;
    private static final int RUSH=70, REST=70, TOLL=4;
    record Mate(UUID id,double x,double z,double d,double facing,boolean ready,boolean wet) {}
    private final List<Mate> mates=new ArrayList<>();
    private long counted=-1,until=-1,next=-1;
    private int hits,bites;
    private Mate prey;
    private Location last;
    private Vector drift=new Vector();

    boolean rushing(long t) { return t<until; }

    void struck(long t) {
        if(!rushing(t))return;
        if(++hits>=TOLL*(bites+1))finish(t);
    }

    void bite(long t) {
        if(rushing(t)) {bites++;until=Math.max(until,t+RUSH/2);}
    }

    // He got away or beat them all back. Give up the water for longer then.
    private void finish(long t) { until=t;next=t+(bites==0?3*REST:REST); }

    static double facing(double x,double z,Vector front) {
        double d=Math.hypot(x,z);
        return d<1e-6?1:(x*front.getX()+z*front.getZ())/d;
    }

    private void count(Companion c,Player p,Location center,Vector front,long t) {
        if(counted==t)return;
        long passed=t-counted;
        counted=t;
        observe(center,passed);
        mates.clear();
        Mate first=null;
        double most=0;
        for(Companion m:c.app.pets.values()) {
            if(!c.ownerId.equals(m.ownerId) || !PursuitPolicy.chasing(m,p) || !m.canFight() || m.ownerSneaking())continue;
            var at=m.wolf.getLocation();
            if(at.getWorld()!=center.getWorld() || at.distanceSquared(center)>RANGE*RANGE)continue;
            double x=at.getX()-center.getX(),z=at.getZ()-center.getZ(),d=Math.hypot(x,z);
            var mate=new Mate(m.wolf.getUniqueId(),x,z,d,facing(x,z,front),m.nextAttack<=t+BREATH && m.wolf.hasLineOfSight(p),m.wolf.isInWater());
            mates.add(mate);
            // The nearest one in front of him. Hold on to the last choice for a while.
            double rank=mate.facing-.12*d+(prey!=null && mate.id.equals(prey.id)?.2:0);
            if(mate.facing>AHEAD && d<BiteWindow.reach(p)+2.4 && (first==null || rank>most)) {first=mate;most=rank;}
        }
        prey=first;
        int near=0;
        for(var m:mates)if(m.d<CLOSE)near++;
        if(rushing(t)) {
            if(near<2 || until-t<=1 && bites==0)finish(t);
        } else if(t>=next && !p.isBlocking() && together(mates,drift)) {
            until=t+RUSH;next=until+REST;hits=bites=0;
        }
    }

    // Positions are more reliable than the velocity of a player.
    private void observe(Location center,long passed) {
        if(last==null || last.getWorld()!=center.getWorld() || passed<=0 || passed>10)drift=new Vector();
        else {
            var step=center.toVector().subtract(last.toVector()).multiply(1./passed).setY(0);
            if(step.lengthSquared()<1)drift.multiply(.75).add(step.multiply(.25));
        }
        last=center.clone();
    }

    /** Backing away from a wolf at the pace of a wolf that swims. */
    static boolean outpaces(Mate m,Vector drift) { return -(m.x*drift.getX()+m.z*drift.getZ())>.045*m.d; }

    /** Two that he cannot keep in one view, or three around him. Only wolves
     * that swim already: on the bank they are out of his reach, and may wait. */
    static boolean together(List<Mate> mates,Vector drift) {
        int near=0;
        boolean apart=false;
        for(int i=0;i<mates.size();i++) {
            var m=mates.get(i);
            if(!m.ready || !m.wet || m.d>START || outpaces(m,drift))continue;
            near++;
            for(int j=0;j<i;j++) {
                var o=mates.get(j);
                if(o.ready && o.wet && o.d<=START && !outpaces(o,drift) && m.x*o.x+m.z*o.z<.5*m.d*o.d)apart=true;
            }
        }
        return near>=2 && apart || near>=3;
    }

    /** He follows or strikes another wolf, and this one is not in his view. */
    private boolean free(Companion c,Pack.State s,Pack.History h,Player p,double dot,long t) {
        if(prey==null || !prey.wet || prey.id.equals(c.wolf.getUniqueId()) || p.isBlocking() || t-h.direct<=STRUCK && h.ownBite<h.direct)return false;
        for(var m:mates)if(m.id.equals(c.wolf.getUniqueId()) && outpaces(m,drift))return false;
        return dot<(s.swimmer.swimming(t)?LET_GO:ASIDE);
    }

    boolean close(Companion c,Pack.State s,Pack.History h,Player p,Location a,Location b,Vector front,
                  Pathfinder nav,long t,double d,double bite,double dot) {
        if(d>RANGE || c.ownerSneaking() || Reputation.intervening(c))return false;
        count(c,p,b,front,t);
        if(!c.wolf.hasLineOfSight(p) || !(rushing(t)?d<=CLOSE+1:
                d>bite && d>BiteWindow.reach(p)+.7 && free(c,s,h,p,dot,t)))return false;
        s.swimmer.dare(t);
        return s.swimmer.pursue(c,s,p,a,b,front,nav,t,bite,true);
    }
}
