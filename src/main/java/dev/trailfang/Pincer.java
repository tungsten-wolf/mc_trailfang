package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import io.papermc.paper.event.entity.EntityKnockbackEvent;
import io.papermc.paper.event.entity.EntityPushedByEntityAttackEvent;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.util.Vector;
import static dev.trailfang.Stride.Kind;

/** One owner and one existing opponent. Preserve each animal's side across
 * navigation updates. A relief order never changes aggression or bite timers. */
final class Pincer {
    private UUID victim,relief;
    UUID press,around;
    private long signal=-9999,planned=-9999;
    private final Map<UUID,Integer> lanes=new HashMap<>();
    private final Map<UUID,Double> extra=new HashMap<>();
    private Vector track;
    private double speed;
    private int shoulder;

    // Re-evaluate the screen after an actual kit change. Retain the flanks
    // already in motion and never erase a live request for help.
    void changed(UUID id) {
        lanes.entrySet().removeIf(e->Math.abs(e.getValue())!=1);
        if(id.equals(relief))relief=null;
    }

    static final class Events implements Listener {
        private final TrailFang app;
        Events(TrailFang app){this.app=app;}
        @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
        public void knock(EntityKnockbackEvent e) {
            if(e.isCancelled() || !(e instanceof EntityPushedByEntityAttackEvent hit) ||
                    !(hit.getPushedBy() instanceof Player p) || !(e.getEntity() instanceof Wolf w) ||
                    e.getCause()!=EntityKnockbackEvent.Cause.ENTITY_ATTACK &&
                    e.getCause()!=EntityKnockbackEvent.Cause.DAMAGE)return;
            Companion c=app.pets.get(w.getUniqueId());
            if(c!=null) {
                // Only pair an actual horizontal impulse with the matching
                // direct melee hit. A sweep can also emit ENTITY_ATTACK here.
                Pack.State s=Pack.data.get(c);
                Pack.History h=s==null?null:s.enemies.get(p.getUniqueId());
                Vector impulse=e.getKnockback();
                double horizontal=impulse.getX()*impulse.getX()+impulse.getZ()*impulse.getZ();
                if(h!=null && h.direct==app.time && horizontal>1e-6 && Double.isFinite(horizontal)) {
                    var attr=w.getAttribute(org.bukkit.attribute.Attribute.KNOCKBACK_RESISTANCE);
                    h.recordResistance(app.time,attr==null?0:attr.getValue());
                    if(impulse.lengthSquared()>.04 && horizontal>.01)h.impulse(app.time);
                }
                if(impulse.lengthSquared()>.04)alert(c,p);
            }
        }
    }

    static void alert(Companion c,Player p) {
        Wolf w=c.wolf;
        if(!w.isTamed() || w.isDead() || w.isSitting() || c.ownerId.equals(p.getUniqueId()) ||
                !c.grudge.foes.contains(p.getUniqueId()) || p.getWorld()!=w.getWorld() ||
                !CombatRules.pvpAllowed(w.getWorld()) || w.isAlliedTo(p) || !p.isOnline() || p.isDead() ||
                p.getGameMode()==org.bukkit.GameMode.CREATIVE || p.getGameMode()==org.bukkit.GameMode.SPECTATOR)return;
        Player owner=c.owner();
        if(owner!=null && (!owner.canSee(p) || owner.isAlliedTo(p)))return;
        Pack.Role role=Pack.role(p,c.ownerId);
        Pincer order=role.pincer;
        long t=c.app.time;
        if(order.signal==t && w.getUniqueId().equals(order.victim))return;
        order.victim=w.getUniqueId();
        order.signal=t;
        order.relief=null;
        role.checked=t-1;
        role.assistUntil=0;
        // Let Combat decide whether any idle packmate can legally engage.
        c.app.combat.request(c.ownerId);
    }

    private static boolean able(Companion m,Player p) {
        return m.kite==null && m.escape==null && !m.diving.active && !m.motion.airborne() &&
                m.wolf.getFireTicks()<=0 && !m.restricted && m.wolf.isOnGround() &&
                m.grudge.foes.contains(p.getUniqueId()) && !m.wolf.isAlliedTo(p) &&
                m.wolf.hasLineOfSight(p);
    }

    private void support(List<Companion> group,Companion c,Player p,Location center,Vector front,long t) {
        if(t<signal || t-signal>=14){relief=victim=null;return;}
        Companion hurt=c.app.pets.get(victim);
        if(hurt==null || hurt.wolf.isDead() || hurt.wolf.getWorld()!=center.getWorld() ||
                !hurt.grudge.foes.contains(p.getUniqueId()) || hurt.wolf.getLocation().distanceSquared(center)>144) {
            victim=relief=null;signal=-9999;return;
        }
        Location hit=hurt.wolf.getLocation();
        double lane=Hunt.across(hit,center,front);
        UUID selected=null;
        double best=Double.MAX_VALUE;
        for(Companion m:group) {
            if(m==hurt || (m.sitHome==null)!=(hurt.sitHome==null) || !able(m,p) ||
                    m.sitHome!=null && m.sitHome.distanceSquared(hurt.sitHome)>64)continue;
            UUID id=m.wolf.getUniqueId();
            Location at=m.wolf.getLocation();
            Vitals v=Vitals.of(m);
            if(v.exposure>.78 || v.freshHit(t) || m.wolf.getHealth()<=m.maxHP()*m.app.cfg.retreat)continue;
            double gap=at.distance(center);
            if(gap>14)continue;
            double score=gap+.25*Math.max(0,m.nextAttack-t)+v.exposure*2+
                    .65*Math.signum(lane)*Math.clamp(Hunt.across(at,center,front),-1,1)-
                    (id.equals(relief)?1.3:0)-(Hunt.along(at,center,front)<0?.7:0)-
                    KitTactics.relief(m,v,at,center,front,t);
            if(score<best || score==best && id.compareTo(selected)<0) {best=score;selected=id;}
        }
        if(selected!=null && !selected.equals(relief)) {
            var member=c.app.pets.get(selected);
            Pack.State state=Pack.state(member);
            state.next=0;
            state.stride.reset();
            shoulder=Math.abs(lane)>.15?(lane>0?-1:1):
                    Hunt.across(member.wolf.getLocation(),center,front)<0?-1:1;
        }
        relief=selected;
    }

    // While one eligible wolf is already in contact, use the shield as
    // cover for a short turn by a second wolf. No one waits to take a bite.
    private void shield(List<Companion> group,Player p,Location center,Vector front,long t) {
        UUID last=press;
        press=around=null;
        if(!p.isBlocking() || p.isInWater() || group.size()<2)return;
        Companion close=null;
        double best=Double.NEGATIVE_INFINITY;
        for(Companion m:group) {
            WolfGear gear=Pack.state(m).gear;
            if(gear.resistance==0 || !able(m,p) || !KitTactics.fit(m,Vitals.of(m),t))continue;
            Location at=m.wolf.getLocation();
            double d=at.distance(center), fore=Hunt.along(at,center,front);
            if(d>Tactics.meleeReach(m.wolf.getWidth(),p.getWidth()) || fore<.45 || fore<d*.38)continue;
            double score=gear.resistance+.4*fore+(m.wolf.getUniqueId().equals(last)?.65:0);
            if(score>best){best=score;close=m;}
        }
        if(close==null)return;
        best=Double.NEGATIVE_INFINITY;
        for(Companion m:group) {
            if(m==close || (m.sitHome==null)!=(close.sitHome==null) ||
                    m.sitHome!=null && m.sitHome.distanceSquared(close.sitHome)>64 ||
                    !able(m,p) || !KitTactics.fit(m,Vitals.of(m),t))continue;
            Location at=m.wolf.getLocation();
            double gap=at.distance(center);
            if(gap>5.5 || Math.abs(at.getY()-center.getY())>1.1)continue;
            WolfGear gear=Pack.state(m).gear;
            double score=-gap-.15*Math.max(0,m.nextAttack-t)+(gap<3?.45*gear.bite:.4*gear.sprint);
            if(score>best){best=score;around=m.wolf.getUniqueId();}
        }
        if(around!=null)press=close.wolf.getUniqueId();
    }

    // Do not dispatch another helper through a lower priority decision for
    // the same knockback. Leave unrelated exchanges and emergencies alone.
    void coordinate(Pack.Role role,Player p,long t) {
        if(relief==null || p.isBlocking() || p.isInWater() || PvpTactics.holdingRanged(p))return;
        role.helper=relief;
        role.assistUntil=t+1;
        if(victim.equals(role.relay.outside))role.relay.inside=relief;
        if(relief.equals(role.relay.outside))role.relay.outside=role.relay.inside=null;
    }

    void plan(List<Companion> group,Companion c,Player p,Location center,Vector front,Habits memory,long t) {
        support(group,c,p,center,front,t);
        shield(group,p,center,front,t);
        Vector v=memory.backstep(t);
        boolean continuous=planned>=t-2 && planned<=t;
        planned=t;
        if(v==null || group.size()<2 || p.isBlocking() || p.isInWater() || PvpTactics.holdingRanged(p)) {
            lanes.clear();track=null;return;
        }
        speed=v.length();
        v.normalize().multiply(-1);
        if(!continuous || track==null || track.dot(v)<.74)lanes.clear();
        track=v;
        List<Companion> guards=new ArrayList<>(),escorts=new ArrayList<>();
        for(Companion m:group)if(able(m,p))(m.sitHome==null?escorts:guards).add(m);
        Map<UUID,Integer> next=new HashMap<>();
        extra.clear();
        assign(escorts,p,center,front,next);
        assign(guards,p,center,front,next);
        lanes.clear();lanes.putAll(next);
    }

    private void assign(List<Companion> group,Player p,Location center,Vector front,Map<UUID,Integer> next) {
        if(group.size()<2)return;
        group.sort(Comparator.comparingDouble((Companion m)->Hunt.across(m.wolf.getLocation(),center,track))
                .thenComparing(m->m.wolf.getUniqueId()));
        boolean equipped=false;
        for(var m:group)if(Pack.state(m).gear.special()){equipped=true;break;}
        Companion screen=null;
        double best=Double.POSITIVE_INFINITY;
        for(Companion m:group) {
            UUID id=m.wolf.getUniqueId();
            Location at=m.wolf.getLocation();
            if(id.equals(relief) || Hunt.along(at,center,track)<.5 || at.distanceSquared(center)<2.89)continue;
            boolean prior=lanes.containsKey(id) && Math.abs(lanes.get(id))!=1;
            boolean watched=Hunt.along(at,center,front)>1 && Math.abs(Hunt.across(at,center,front))<.22;
            if(watched && equipped)watched=Evasion.aimed(m,p,at);
            double score=KitTactics.screen(m,planned)+Math.abs(Hunt.across(at,center,track))+.035*at.distance(center)-
                    (prior?12:0)-(id.equals(victim)?3:0)-(watched?5:0);
            if(score<best){screen=m;best=score;}
        }
        int left=0,right=0;
        for(int i=0;i<group.size();i++) {
            Companion m=group.get(i);
            UUID id=m.wolf.getUniqueId();
            if(m==screen){next.put(id,0);continue;}
            int prior=lanes.getOrDefault(id,0);
            double x=Hunt.across(m.wolf.getLocation(),center,track);
            int side=Math.abs(prior)==1?prior:Math.abs(x)>1.8?(x>0?1:-1):
                    2*i+1<group.size()?-1:2*i+1>group.size()?1:left<=right?-1:1;
            if(id.equals(relief) && Math.abs(x)<1.25)side=shoulder;
            if(side<0)left++;else right++;
            next.put(id,side);
        }
        // Wider outer runners should not collapse onto a single path.
        int l=left,r=0;
        for(var m:group) {
            UUID id=m.wolf.getUniqueId();
            int side=next.get(id);
            if(side!=0)extra.put(id,Math.min(2.35,1.30*(side<0?--l:r++)));
        }
        if(screen!=null && left+right==1)next.put(screen.wolf.getUniqueId(),left==1?2:-2);
    }

    private static boolean navigate(Companion c,Pack.State s,Player p,Location from,Location center,
                                    Vector axis,double fore,double width,Location hazard,Pathfinder nav,Kind kind) {
        Location wish=Hunt.ground(c,p,from,Hunt.position(center,axis,fore,width),hazard);
        if(wish==null || Math.abs(wish.getY()-from.getY())>.60)return false;
        return s.stride.issue(c,s,p,from,nav,hazard,wish,kind,kind==Kind.RESCUE?2:4);
    }

    boolean assigned(UUID id,long t) {
        return planned==t && (lanes.containsKey(id) || id.equals(relief));
    }

    boolean move(Companion c,Pack.State s,Player p,Location from,Pathfinder nav,long t,Location hazard,boolean aimed) {
        UUID id=c.wolf.getUniqueId();
        if(!assigned(id,t))return false;
        Location center=p.getLocation();
        double d=from.distance(center),reach=PvpManeuvers.reach(p);
        if(d>14 || d<=Tactics.meleeReach(c.wolf.getWidth(),p.getWidth()) || !able(c,p) ||
                Math.abs(center.getY()-from.getY())>1.1 || ShoreApproach.near(center) ||
                p.isBlocking() || reach>8)return false;
        if(!lanes.containsKey(id)) {
            Vector axis=center.getDirection().setY(0);
            if(axis.lengthSquared()<.01)return false;
            axis.normalize();
            if(s.stride.keep(c,s,p,from,nav,hazard,Kind.RESCUE))return true;
            return navigate(c,s,p,from,center,axis,-.86,.91*shoulder,hazard,nav,Kind.RESCUE) ||
                    navigate(c,s,p,from,center,axis,-.62,-.91*shoulder,hazard,nav,Kind.RESCUE);
        }

        int lane=lanes.get(id);
        double fore=Hunt.along(from,center,track),side=Hunt.across(from,center,track);
        if(lane==0 || Math.abs(lane)==2) {
            // Shadow at the edge of the player's actual interaction range.
            // If the player is already on top of us, leave by the near side.
            double width=lane==0?(aimed?1.42:.65)*s.side:lane*1.12;
            double radius=reach+.95;
            double depth=Math.sqrt(Math.max(1,radius*radius-width*width));
            if(s.stride.keep(c,s,p,from,nav,hazard,Kind.SCREEN))return true;
            if(!Hunt.inReach(c,p,from,.32) && d<radius+.20 && !aimed) {
                s.next=0;Pack.hold(s,nav);return true;
            }
            if(navigate(c,s,p,from,center,track,depth,width,hazard,nav,Kind.SCREEN) ||
                    navigate(c,s,p,from,center,track,radius+.25,0,hazard,nav,Kind.SCREEN))return true;
            s.next=0;Pack.hold(s,nav);return true;
        }

        double lateral=lane*side;
        // Run past the shoulder before turning inward. The return leg leads
        // a moving hip rather than chasing the spot the player just vacated.
        // When the wing is already alongside a combo, intercept now.
        // The front wolf still shadows outside attack range.
        boolean interrupt=id.equals(relief);
        if(fore<.57-2.7*speed || interrupt && fore<1.45 && lateral>1.0) {
            // Faster runners reach the crossing sooner. A ready bite aims
            // for the nearer hip instead of overshooting the moving target.
            double pace=.215;
            if(s.gear.sprint>0)pace*=Math.clamp(Vitals.of(c).speed,.75,1.45);
            double lead=Math.clamp((lateral-.6)/pace,0,15)*speed;
            if(s.gear.bite>0 && c.nextAttack<=t+4 && KitTactics.fit(c,Vitals.of(c),t))
                lead=Math.max(0,lead-.09*s.gear.bite);
            if(s.stride.keep(c,s,p,from,nav,hazard,Kind.CUT))return true;
            return navigate(c,s,p,from,center,track,-1.25-lead,lane*.62,hazard,nav,Kind.CUT) ||
                    navigate(c,s,p,from,center,track,-1.15-lead,lane*1.15,hazard,nav,Kind.CUT);
        }
        if(s.stride.keep(c,s,p,from,nav,hazard,Kind.WIDE))return true;
        double width=reach+1.02+(interrupt?0:extra.getOrDefault(id,0.))+Math.min(.70,Math.abs(lane*side)*.06);
        double ahead=-1.6-Math.min(2.6,speed*11);
        if(navigate(c,s,p,from,center,track,ahead,lane*width,hazard,nav,Kind.WIDE) ||
                navigate(c,s,p,from,center,track,1.6,lane*(width+.38),hazard,nav,Kind.WIDE) ||
                navigate(c,s,p,from,center,track,Math.max(.3,fore-.65),lane*width,hazard,nav,Kind.WIDE))return true;
        // An impassable flank hands control back to obstacle navigation.
        return false;
    }
}
