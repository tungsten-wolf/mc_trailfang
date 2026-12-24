package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/** Opt-in sparring only. A decision requests a short escape or rendezvous.
 * No controller can change a bite, use another wolf's cooldown or claim a
 * destination after the route or command that justified it has changed. */
final class Rally {
    static final int STATES=48, ACTIONS=6;
    private static final String TABLE = "350200034455544500000000004000050255000400550000";
    static int choose(UUID wolf, int state) {
        return TABLE.charAt(state)-'0';
    }

    private RallyStep step;
    private long probe, until, sent=-100, recovering=-100;
    private UUID partner;

    static int context(int phase,boolean pressed,boolean alone,boolean watched){
        return phase*8+(pressed?4:0)+(alone?2:0)+(watched?1:0);
    }

    static boolean trained(Companion c) {
        var tags=c.wolf.getScoreboardTags();
        return tags.contains(RushTrial.TAG) && tags.contains(RushPolicy.TAG);
    }

    static boolean teammate(Companion c,Companion m,Player p) {
        return m!=null && m!=c && c.ownerId.equals(m.ownerId) && (c.sitHome==null)==(m.sitHome==null)
                && trained(m) && m.wolf.getScoreboardTags().contains(RushFormation.TAG)
                && m.wolf.isValid() && !m.wolf.isDead() && !m.wolf.isSitting() && !m.wolf.isLeashed()
                && m.canFight() && !m.onUrgentMission() && !m.restricted && !m.transferring
                && PursuitPolicy.chasing(m,p) && !Reputation.intervening(m);
    }

    private static boolean ready(Companion c,Pack.State s,Player p,Location a,long now) {
        return trained(c) && !c.onUrgentMission() && !c.ownerSneaking() && !c.diving.active &&
                !c.reflex.leads(now) && !Reputation.intervening(c) && !PursuitPolicy.ranged(p,c) &&
                Evasion.threat(c,p,a) && Disengage.eligible(c,s,p,a,true) &&
                (Evasion.visible(c,p) || WallExit.exposed(c,s,p,a,now)) &&
                !c.hazardAt(a) && !c.wolf.isInLava() &&
                !(c.wolf.isInWater() && now-s.enemy(p.getUniqueId()).direct>10 &&
                        c.resolve.showingBack(p.getUniqueId(),a,now));
    }

    private boolean resume(Companion c,Pack.State s,Player p,Location a,Location b,long now) {
        if(step==null || now>until || now>sent+3 || s.goal!=step.end() || !s.controlling || !s.avoiding ||
                a.getWorld()!=step.end().getWorld() || OwnerIntent.horizontalSquared(a,step.end())<.16)return false;
        if(partner!=null) {
            var mate=c.app.pets.get(partner);
            if(!c.wolf.getScoreboardTags().contains(RushFormation.TAG) || !teammate(c,mate,p) ||
                    !c.wolf.hasLineOfSight(mate.wolf) || a.distanceSquared(mate.wolf.getLocation())>256)return false;
        }
        return step.safe(c,s,p,a,b) && step.issue(c,s,p,a);
    }

    void carry(Companion c,Pack.State s,Player p,long now) {
        if(step==null || now!=sent+1 || s.goal!=step.end() || !p.getUniqueId().equals(s.foe) ||
                c.wolf.getPathfinder().hasPath())return;
        var a=c.wolf.getLocation();
        var b=p.getLocation();
        if(!ready(c,s,p,a,now) || Pack.protectOwner(c,s.enemy(s.foe),c.owner(),b,s.intent,now) ||
                !resume(c,s,p,a,b,now))step=null;
    }

    // Waiting at a watched bottleneck is useful, standing directly
    // behind the first wolf is not. Yield on the broad side only while
    // that same teammate and enemy remain in sight.
    private boolean shoulder(Companion c,Pack.State s,Player p,Location a,Location b,
                             Pathfinder nav,double d,long now){
        var w=c.wolf;
        if(!w.getScoreboardTags().contains(RushFormation.TAG) || !w.isOnGround() ||
                d>8.6 || d<BiteWindow.reach(p)+.58 || Math.abs(a.getY()-b.getY())>.1 ||
                !Evasion.visible(c,p) || s.evasion.pressured(now) || !BiteWindow.armed(c,s,p,a,now))return false;
        var role=Pack.role(p,c.ownerId);
        if(role.checked!=now || role.positions.size()<2 || role.positions.size()>4)return false;
        double dx=(a.getX()-b.getX())/d,dz=(a.getZ()-b.getZ())/d;
        var id=w.getUniqueId();
        var ahead=a.clone().add(-1.76*dx,0,-1.76*dz);
        if(!Traversal.loaded(ahead))return false;
        for(var m:role.positions){
            var at=m.at();
            if(m.id().equals(id) || at.getWorld()!=a.getWorld() ||
                    at.distanceSquared(a)>2.6*2.6 || at.distanceSquared(b)>d*d+.05 ||
                    Math.abs(at.distanceSquared(b)-d*d)<.05 && id.compareTo(m.id())<0)continue;
            var mate=c.app.pets.get(m.id());
            if(!teammate(c,mate,p) || !w.hasLineOfSight(mate.wolf) ||
                    !NarrowLane.unsafe(at) && !NarrowLane.unsafe(ahead))continue;
            if(!Traversal.loaded(a) || Landing.touchesSculk(a) || !Perch.guardRoom(c,a) ||
                    !Stride.dry(c,p,a,null) || s.survey.trap(a,a))return false;
            Location hold=null;
            if(at.distanceSquared(a)<1.58*1.58 || NarrowLane.unsafe(a)){
                int hand=(a.getX()-at.getX())*dz-(a.getZ()-at.getZ())*dx>=0?1:-1;
                for(int side:new int[]{hand,-hand,0}){
                    double back=side==0?1.54:.82;
                    var pad=a.clone().add(back*dx+side*1.53*dz,0,back*dz-side*1.53*dx);
                    if(NarrowLane.unsafe(pad))continue;
                    var order=new RallyStep(pad,null,RallyStep.RETURN);
                    if(order.safe(c,s,p,a,b)){
                        hold=pad;
                        break;
                    }
                }
            }
            c.resolve.inFormation(now);
            return s.support.guard(c,s,p,a,hold,nav,now);
        }
        return false;
    }

    boolean move(Companion c,Pack.State s,Player p,Location a,Location b,
                 Pathfinder nav,long now,double bite,double facing) {
        if(step==null && now<probe && !c.wolf.getScoreboardTags().contains(RushFormation.TAG))return false;
        var w=c.wolf;
        if(!ready(c,s,p,a,now)) {
            step=null;
            return false;
        }
        double d=a.distance(b);
        boolean wet=w.isInWater();
        var h=s.enemy(s.foe);
        boolean pressed=h.ownBite<h.direct && now>=h.direct && now-h.direct<=26;
        boolean watched=facing>.61;
        boolean clearBite=d<=bite+.06 && (c.nextAttack<=now || !watched || b.getY()-a.getY()<.60) ||
                !wet && !watched && d<=bite+1.04 && w.isOnGround();
        if(!clearBite && resume(c,s,p,a,b,now)){
            sent=now;
            return true;
        }
        step=null;
        if(!clearBite && watched && !wet && shoulder(c,s,p,a,b,nav,d,now))return true;
        if(now<probe || clearBite || !wet && !w.isOnGround())return false;
        probe=now+4;
        boolean low=b.getY()-a.getY()>.60 && b.getY()-a.getY()<1.32;
        boolean stuck=s.progress.stuck(now,10) && d<5.65;
        boolean rim=!wet && (low || stuck && pressed) && d<5.7 &&
                Enclosure.walls(a,w.getWidth()*.5,w.getHeight())!=0;
        boolean rough=wet || rim;
        boolean recent=now<=recovering;
        if(!rough && !recent && !pressed && !stuck && !p.isInWater() && now-s.started>28 && now-h.packHit>26)return false;

        // Only a visible active packmate fighting the very same opponent
        // can be a reference. Prefer solid footing, never a distant owner.
        Location ally=null;
        UUID id=null;
        boolean inWater=false;
        double score=Double.POSITIVE_INFINITY;
        if(w.getScoreboardTags().contains(RushFormation.TAG))for(var m:c.app.pets.values()){
            if(!teammate(c,m,p))continue;
            var at=m.wolf.getLocation();
            double dist=at.distance(a);
            if(dist>16 || !w.hasLineOfSight(m.wolf))continue;
            boolean pressured=at.distanceSquared(b)<14 && d>4.8;
            double rank=dist+(pressured?-7:m.wolf.isInWater()?3:0);
            if(rank<score){
                score=rank;
                ally=at;
                id=m.wolf.getUniqueId();
                inWater=m.wolf.isInWater();
            }
        }
        double gap=ally==null?Double.POSITIVE_INFINITY:a.distance(ally);
        boolean alone=gap>4.25;
        int phase;
        if(rim)phase=RallyStep.RIM;
        else if(wet && (pressed || stuck || watched && d<4.35 || alone && ally!=null || recent && d>3.5))
            phase=RallyStep.current(c,a)?RallyStep.FLOW:RallyStep.WATER;
        else if(ally!=null && !wet && gap>3.75 && recent && !inWater)phase=RallyStep.RETURN;
        else if(ally!=null && !wet && gap>5.6 && d<5.6 && !inWater &&
                (pressed || stuck || watched && d<3.5))phase=RallyStep.SPLIT;
        else if(ally!=null && !wet && gap>5.6 && d>4.8 && ally.distance(b)<4.35 &&
                (inWater || Math.abs(ally.getY()-a.getY())>.58 || stuck || now-h.packHit<=26 || now-s.started<=28))phase=RallyStep.SUPPORT;
        else return false;

        if(rough && (pressed || stuck || watched && d<4.35))recovering=now+48;
        int action=choose(w.getUniqueId(),context(phase,pressed,alone,watched));
        probe=now+(rough?7:9);
        if(action==0)return false;
        var order=RallyStep.find(c,s,p,a,b,ally,phase,action);
        if(order==null || !order.issue(c,s,p,a))return false;
        if(phase==RallyStep.SPLIT)recovering=now+29;
        s.stride.reset();
        s.precision.fine.clearGuide();
        Pack.hold(s,nav);
        s.rushTrial.reset();
        s.goal=order.end();
        s.next=0;
        s.avoiding=true;
        s.flank=false;
        step=order;
        partner=phase>=RallyStep.SPLIT || action==4?id:null;
        sent=now;
        until=now+(rim?15:wet?13:8);
        return true;
    }
}
