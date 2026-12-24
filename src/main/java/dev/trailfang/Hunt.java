package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import java.util.Comparator;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import static dev.trailfang.Stride.Kind;

/** Interception and contact footwork, called only after the goal's bite check. */
final class Hunt {
    private Hunt() {}
    private static final int KNOCKBACK_LOCK=40, MIN_SETTLE=2;

    // A real push can set both a pull-back order and a separate 40-tick
    // attack lock. Leave the impulse untouched. After landing on safe ground
    // use the regular footwork and the original per-wolf attack timer.
    static void recover(Companion c,Player p,Location from,long t) {
        PvpManeuvers m=PvpManeuvers.state(c);
        if(c.pvpRecoverStage<=0 && m.restUntil<=t)return;
        // Knockback recovery normally finishes on landing. A swimmer may
        // never touch bottom. Recover only at a stable surface, against
        // the actual attacker in bite range, after the impulse has eased.
        if(c.wolf.isInWater()) {
            if(m.restUntil>t && Surf.settled(c,p,from,t,m.restUntil-KNOCKBACK_LOCK))
                m.restUntil=t;
            return;
        }
        if(!c.canFight() || c.wolf.getTarget()!=p || !c.grudge.foes.contains(p.getUniqueId()) ||
                c.wolf.getWorld()!=p.getWorld() || c.kite!=null || c.diving.active ||
                c.motion.airborne() || c.wolf.getFireTicks()>0 || !c.wolf.isOnGround() ||
                c.wolf.isInWater() || c.wolf.isInLava() || !c.wolf.hasLineOfSight(p) ||
                !Stride.inside(c,p,from) || Traversal.pad(c,from)==null &&
                !LowStep.settled(c,p,from,t,m.restUntil-KNOCKBACK_LOCK))return;
        boolean emptyPost=c.sitHome!=null && !c.bag.hasFood();
        double bite=Tactics.meleeReach(c.wolf.getWidth(),p.getWidth());
        // Keep the defensive recovery of a badly hurt wolf outside bite
        // range. A sitting guard without supplies has no healing retreat.
        if(!emptyPost && c.wolf.getHealth()<=c.maxHP()*c.app.cfg.retreat &&
                from.distanceSquared(p.getLocation())>bite*bite)return;
        c.pvpRecoverStage=0;c.pvpRecoverUntil=0;
        if(t>=m.restUntil-KNOCKBACK_LOCK+MIN_SETTLE)m.restUntil=Math.min(m.restUntil,t);
        Pack.State s=Pack.state(c);
        s.next=0;
        s.stride.reset();
    }

    // Diving.move has its own attack branch. A refused strike must not
    // spend a wolf's bite interval. The existing branch retains ownership
    // of the range check, the clock, Combat.strike and the swimming stroke.
    static boolean diveBite(Companion c,org.bukkit.entity.LivingEntity aim) {
        if(!(aim instanceof Player p))return true;
        var w=c.wolf;
        long t=c.app.time;
        var m=PvpManeuvers.state(c);
        if(m.restUntil>t && !steadyDive(c,p,t,m.restUntil-KNOCKBACK_LOCK))return false;
        if(!c.app.combat.eligible(c,c.owner(),p))return false;
        if(m.restUntil>t)m.restUntil=t;
        double facing=0;
        if(p.isBlocking()){
            Location a=w.getLocation(),b=p.getLocation();
            facing=along(a,b,b.getDirection())/Math.max(.01,Math.sqrt(OwnerIntent.horizontalSquared(a,b)));
        }
        return !Duel.waitHit(c,p,facing,Pack.role(p,c.ownerId).positions.size()==1);
    }

    // As on the surface, require a matched blow and a real, spent push.
    // Do not alter the server's velocity or interrupt rescue/disengagement.
    private static boolean steadyDive(Companion c,Player p,long t,long knock) {
        var w=c.wolf;
        if(t-knock<5 || t-knock>=KNOCKBACK_LOCK || !c.diving.active || c.diving.needsRescue ||
                c.rest.deepOwner || c.emergencyRescue || c.motion.airborne() || c.restricted || c.transferring ||
                c.kite!=null || c.intercept!=null || t<c.recallUntil || !w.isInWater() || !w.isUnderWater() ||
                w.isInLava() || w.getFireTicks()>0 || w.isInsideVehicle() || w.isSitting() || w.isLeashed() ||
                !w.getPassengers().isEmpty() || w.getRemainingAir()<Math.max(100,w.getMaximumAir()*.5) ||
                !p.isUnderWater() || !PursuitPolicy.chasing(c,p) || !c.canFight())return false;
        var s=Pack.data.get(c);
        var h=s==null?null:s.enemies.get(p.getUniqueId());
        if(h==null || h.pushed!=knock || h.direct!=knock || h.hurtAt!=knock || h.ownBite>=knock)return false;
        var v=w.getVelocity();
        var a=w.getLocation();
        var b=p.getLocation();
        double bite=Tactics.meleeReach(w.getWidth(),p.getWidth());
        if(!(Math.abs(v.getY())<.18 && v.getX()*v.getX()+v.getZ()*v.getZ()<.18*.18) ||
                !Traversal.loaded(a) || !Traversal.loaded(b) || a.distanceSquared(b)>bite*bite ||
                along(a,b,v)>.04*Math.sqrt(OwnerIntent.horizontalSquared(a,b)) ||
                !Evasion.threat(c,p,a) || !Evasion.visible(c,p) || !Stride.inside(c,p,a) ||
                !Stride.inside(c,p,b) || h.disengage.active(t,b,true) || !Survey.line(c,p,a))return false;
        int top=SwimChase.top(a);
        if(top==Integer.MIN_VALUE)return false;
        Location surface=a.clone();
        surface.setY(top);
        return SwimChase.rise(c,p,a,surface);
    }

    // Use eye-to-box distance, including elevation and the wolf's actual size.
    static boolean inReach(Companion c,Player p,Location at,double margin) {
        BoundingBox box=c.wolf.getBoundingBox();
        Location eye=p.getEyeLocation();
        double dx=Math.max(0,Math.abs(eye.getX()-at.getX())-box.getWidthX()/2);
        double dz=Math.max(0,Math.abs(eye.getZ()-at.getZ())-box.getWidthZ()/2);
        double dy=Math.max(0,Math.max(at.getY()-eye.getY(),eye.getY()-at.getY()-box.getHeight()));
        double reach=Math.max(0,PvpManeuvers.reach(p)+margin);
        return dx*dx+dz*dz+dy*dy<=reach*reach;
    }

    static double across(Location at,Location center,Vector front) {
        return (at.getX()-center.getX())*front.getZ()-(at.getZ()-center.getZ())*front.getX();
    }

    static double along(Location at,Location center,Vector front) {
        return (at.getX()-center.getX())*front.getX()+(at.getZ()-center.getZ())*front.getZ();
    }

    // Sort by each animal's existing position. UUID only breaks exact ties.
    // No need to cross another wolf to obtain an artificial formation slot.
    static void order(Pack.Role role,Location center,Vector front) {
        role.positions.sort(Comparator.comparingDouble((Pack.Role.Member m)->across(m.at(),center,front))
                .thenComparing(Pack.Role.Member::id));
    }

    static int index(Pack.Role role,UUID id) {
        for(int i=0;i<role.positions.size();i++)if(role.positions.get(i).id().equals(id))return i;
        return -1;
    }

    static int side(Companion c,Pack.State s,Pack.Role role,Location from,Location center,Vector front) {
        double offset=across(from,center,front);
        int n=role.positions.size(),i=index(role,c.wolf.getUniqueId());
        if(n>=2 && i>=0 && Math.abs(offset)<1.65 && (2*i+1)!=n)return 2*i+1<n?-1:1;
        return Math.abs(offset)>.27?(offset>0?1:-1):s.side;
    }

    private static boolean waitWing(Pack.Role role,Companion c,int side,Location from,Location center,Vector front) {
        UUID id=c.wolf.getUniqueId();
        double gap=from.distanceSquared(center);
        int rank=index(role,id);
        for(int i=0;i<role.positions.size();i++) {
            var m=role.positions.get(i);
            if(rank==i)continue;
            double lateral=across(m.at(),center,front);
            int other=Math.abs(lateral)<1.65?Integer.compare(2*i+1,role.positions.size()):(lateral>0?1:-1);
            if(other*side<0 || along(m.at(),center,front)<-.6)continue;
            double d2=m.at().distanceSquared(center);
            if(d2<gap-.01 || Math.abs(d2-gap)<=.01 && m.id().compareTo(id)<0)return true;
        }
        return false;
    }

    static Location position(Location base,Vector front,double ahead,double side) {
        return base.clone().add(front.getX()*ahead+front.getZ()*side,0,
                front.getZ()*ahead-front.getX()*side);
    }

    static double crowd(Companion c,Pack.Role role,Location goal,boolean sword) {
        double cost=0;
        double space=sword?2.36:1.05;
        for(var m:role.positions) {
            if(m.id().equals(c.wolf.getUniqueId()))continue;
            double gap=goal.distance(m.at());
            Pack.State mate=Pack.data.get(c.app.pets.get(m.id()));
            if(mate!=null && mate.goal!=null && mate.last>=c.app.time-6 &&
                    mate.goal.getWorld()==goal.getWorld())gap=Math.min(gap,goal.distance(mate.goal));
            cost+=Math.max(0,space-gap)*(sword?1.85:.8);
        }
        return cost;
    }

    static Location ground(Companion c,Player p,Location from,Location requested,Location hazard) {
        if(!Traversal.loaded(requested))return null;
        for(double y:new double[]{from.getY(),from.getY()+1,from.getY()-1}) {
            Location at=requested.clone();
            at.setY(y);
            Location pad=Traversal.pad(c,at);
            if(pad==null || Math.abs(pad.getY()-from.getY())>1.06 || !Stride.inside(c,p,pad) ||
                    PvpTactics.nearAvoid(pad,hazard) || !c.motion.safeCombatPath(from,pad))continue;
            return pad;
        }
        return null;
    }

    // Some Paper implementations return only whole node centres. If a
    // fractional shoulder rounds outside bite range, retry a different cell
    // that still places the wolf beside or behind this opponent.
    private static Location grid(Companion c,Player p,Location here,Location center,Vector front,
                                 Location wish,Location hazard,boolean rear,double bite) {
        Location best=null;
        double min=Double.POSITIVE_INFINITY;
        for(int x=center.getBlockX()-2;x<=center.getBlockX()+2;x++)
            for(int z=center.getBlockZ()-2;z<=center.getBlockZ()+2;z++) {
                if(x==wish.getBlockX() && z==wish.getBlockZ())continue;
                Location a=new Location(center.getWorld(),x+.5,here.getY(),z+.5);
                double gap=OwnerIntent.horizontalSquared(a,center);
                if(gap>bite*bite || gap<.39 || a.distanceSquared(here)<.09)continue;
                double facing=along(a,center,front);
                double cost=a.distanceSquared(wish)+2*Math.max(0,facing+(rear?.5:0));
                if(cost>=min)continue;
                Location pad=ground(c,p,here,a,hazard);
                if(pad==null || pad.distanceSquared(center)>bite*bite)continue;
                best=pad;min=cost;
            }
        return best;
    }

    // A failed path to the player's exact block is not proof that a nearby
    // packmate's approach is blocked. Reuse a visible opening, never a teleport.
    static boolean join(Companion c,Pack.State s,Pack.History h,Player p,Location from,Location center,
                        Pack.Role role,Pathfinder nav,Location hazard) {
        if(s.stride.keep(c,s,p,from,nav,hazard,Kind.JOIN))return true;
        long t=c.app.time;
        if(h.fails<1 && t>=h.blockedUntil || t<s.retryJoin || Hunt.inReach(c,p,from,.38) ||
                role.positions.size()<2 || from.distanceSquared(center)>196)return false;
        s.retryJoin=t+6;
        Location choice=null;
        double best=Double.POSITIVE_INFINITY;
        double distance=from.distance(center);
        for(var member:role.positions) {
            if(member.id().equals(c.wolf.getUniqueId()) || member.at().distance(center)>distance-1.4 ||
                    member.at().distanceSquared(from)>81)continue;
            Companion mate=c.app.pets.get(member.id());
            if(mate==null || (mate.sitHome==null)!=(c.sitHome==null) || !c.wolf.hasLineOfSight(mate.wolf))continue;
            Pack.State other=Pack.data.get(mate);
            if(other!=null && other.avoiding)continue;
            Vector delta=from.toVector().subtract(member.at().toVector()).setY(0);
            if(delta.lengthSquared()<1)continue;
            Location pad=Traversal.pad(c,member.at().clone().add(delta.normalize().multiply(.70)));
            if(!Stride.dry(c,p,pad,hazard) || pad.distance(center)>distance-.5 ||
                    Hunt.inReach(c,p,pad,.12) && pad.distance(center)>Tactics.meleeReach(c.wolf.getWidth(),p.getWidth()))continue;
            double cost=pad.distance(from)+.58*pad.distance(center)+h.tactics.trapCost(pad,t);
            if(cost<best){best=cost;choice=pad;}
        }
        if(!s.stride.issue(c,s,p,from,nav,hazard,choice,Kind.JOIN,6))return false;
        h.check=t+7;h.fails=0;h.blockedUntil=0;
        return true;
    }

    static boolean stableRear(double distance,double forward,boolean backing) {
        return !backing && distance>.63 && forward<=-.77 && forward<-.38*distance;
    }

    // Behind an enemy that walks away, usually after the owner. A curve to its
    // hip is aimed at where it stood, so every new order bends the way again and
    // the wolf only keeps pace. Run straight up its track until the bite.
    static boolean trail(Companion c,Pack.State s,Player p,Location here,Location center,
                         Pack.Role role,Pathfinder nav,long t,double bite) {
        double d=here.distance(center),yaw=Math.toRadians(center.getYaw());
        if(d<=bite || along(here,center,new Vector(-Math.sin(yaw),0,Math.cos(yaw)))>=-.38*d || p.isBlocking() || p.isInWater() || !c.wolf.isOnGround() || c.motion.airborne() ||
                Math.abs(here.getY()-center.getY())>=1.1 || s.duel.openingRate(here,center,t)<.075 ||
                NarrowLane.unsafe(here) || NarrowLane.unsafe(center))return false;
        Location aim=center;
        int count=role.positions.size();
        if(count>1) {
            // Packmates keep their own lanes instead of queueing for one spot.
            Vector way=center.toVector().subtract(here.toVector()).setY(0);
            int i=index(role,c.wolf.getUniqueId());
            double side=i<0?0:Math.clamp(i-(count-1)*.5,-1,1)*.9;
            if(side!=0 && way.lengthSquared()>.01) {
                Location pad=ground(c,p,here,position(center,way.normalize(),0,side),null);
                if(pad!=null)aim=pad;
            }
        }
        if(s.survey.trap(here,aim) || s.enemy(p.getUniqueId()).tactics.trapCost(aim,t)>0)return false;
        return NarrowLane.straight(c,s,aim,nav,t);
    }

    static boolean move(Companion c,Pack.State s,Pack.History h,Player p,Location here,Location center,
                        Vector front,Pack.Role role,Pathfinder nav,Location hazard,boolean urgent,double bite) {
        double d=here.distance(center),reach=PvpManeuvers.reach(p);
        if(d>14 || Math.abs(here.getY()-center.getY())>1.65)return false;
        long t=c.app.time;
        int count=role.positions.size(),i=index(role,c.wolf.getUniqueId());
        double fore=along(here,center,front), lateral=across(here,center,front);
        boolean rear=fore<-.38*Math.max(.1,d);
        Vector prediction=s.duel.retreat(front,d);
        Habits memory=role.habits;
        // Only the leading wolf on each wing anticipates an early turn.
        // Once the normal two-step estimate exists, use the measured motion.
        Vector learned=urgent || p.isBlocking() || prediction!=null || d<reach+3?null:memory.cutoff(front,t);
        if(learned!=null && count>2 && waitWing(role,c,side(c,s,role,here,center,front),here,center,front))
            learned=null;
        if(learned!=null)prediction=learned;
        boolean back=prediction!=null;
        // When a player keeps rotating the crosshair onto one wolf, aim the
        // cut-in along the observed travel line. Reversing sides every time
        // the camera turns would keep that wolf circling outside bite reach.
        Vector track=back?prediction.clone().normalize().multiply(-1):front;
        if(back){
            lateral=across(here,center,track);
            fore=along(here,center,track);
        }
        boolean contact=d<=bite;
        if(!back && hazard==null && trail(c,s,p,here,center,role,nav,t,bite))return true;
        boolean inside=inReach(c,p,here,.23);
        boolean helper=c.wolf.getUniqueId().equals(role.helper);
        boolean sword=h.tactics.wide(p,t);
        boolean respond=!urgent && !p.isBlocking() && hazard==null;
        boolean missed=respond && memory.miss(t) && Vitals.of(c).exposure<.64;
        boolean follow=respond && role.ambush.join(c.wolf.getUniqueId(),t) && !contact &&
                d<=6.6 && c.nextAttack<=t && !h.disengage.beaten(t) && !s.evasion.pressured(t) &&
                along(here,center,front)<.22*d && Evasion.visible(c,p) &&
                !Duel.waitHit(c,p,fore/d,false) && !NarrowLane.unsafe(here) && !NarrowLane.unsafe(center);
        boolean opening=h.tactics.opening(p,t) || missed || follow;
        boolean swap=respond && c.wolf.getUniqueId().equals(role.relay.inside);
        boolean peel=respond && c.wolf.getUniqueId().equals(role.relay.outside) && !rear;
        int obstacle=respond?memory.obstructed(p,center,front,t):0;
        Vector landing=respond && !contact && !rear && d<6.2?memory.landing(t):null;
        boolean divided=count>=2 && !urgent && d<=Math.min(13,reach+(learned!=null?8.6:6.5)) && fore>-.5;
        if(swap || follow || missed && d<6.6 || landing!=null || obstacle!=0 && d<=8.5)divided=true;
        // Only shape an ordinary approach. No change to attack checks, a
        // committed swap, shield pressure or a hazard/owner interception.
        WolfGear gear=s.gear;
        boolean adapt=respond && !contact && !back && !swap && !peel && !helper &&
                !opening && obstacle==0 && landing==null && gear.special() &&
                c.wolf.hasLineOfSight(p) && KitTactics.fit(c,Vitals.of(c),t);
        boolean shieldPair=!urgent && hazard==null && p.isBlocking() && !p.isInWater() &&
                role.pincer.press!=null && c.wolf.hasLineOfSight(p);
        boolean press=shieldPair && c.wolf.getUniqueId().equals(role.pincer.press);
        boolean around=shieldPair && c.wolf.getUniqueId().equals(role.pincer.around);
        boolean runWide=adapt && gear.sprint>0 && Vitals.of(c).speed>1.04 && !rear &&
                !inside && fore>1 && Math.abs(lateral)<reach*.56 && d<=reach+1.9;
        if(!around && !runWide && !contact && !inside && !back && !divided && d>reach+.95)return false;
        if(contact && stableRear(d,fore,back) && (count<2 || Math.abs(lateral)>.42)) {
            s.next=0;s.flank=false;s.avoiding=false;
            Pack.hold(s,nav);
            return true;
        }
        int side=side(c,s,role,here,center,track);
        if(peel)side=role.relay.side;
        else if(swap)side=-role.relay.side;
        else if(obstacle!=0 && !inside && (count<2 || Math.abs(lateral)<1.2))side=-obstacle;
        else if(respond && memory.turning(t)!=0 && !rear && !back && Math.abs(lateral)<.7 && count==1)
            side=memory.turning(t);
        // Already in the one-sided band? Cross it now. Do not wait at the
        // outer edge of a sword while the target takes free swings.
        boolean middle=i>=0 && 2*i+1==count;
        boolean space=!contact && !inside && sword && count>=3 && !urgent && !helper &&
                !opening && !rear && waitWing(role,c,side,here,center,front);
        Kind action;
        double ahead,width;
        int duration;
        if(press && contact && fore>.35) {
            action=Kind.SHOULDER;
            width=.86;ahead=.87;duration=2;
        } else if(around && !rear) {
            action=Kind.REAR;
            width=gear.bite>0?.84:1.04;ahead=gear.sprint>0?-.96:-.82;duration=2;
        } else if((swap || peel || follow || missed && d<6.6 || landing!=null) && !rear) {
            // Trade the exposed shoulder for the blind hip. A ready ally can
            // close from the other side without waiting for a pack cooldown.
            action=peel?Kind.PEEL:landing!=null?Kind.LAND:Kind.RELIEF;
            width=peel?1.39:landing!=null?1.22:.91;
            ahead=peel?-.46:landing!=null?-.25:-.92;
            duration=peel?3:2;
        } else if(space) {
            // Stagger the second approach on each flank. Turning toward the
            // rear, a committed swing or an opening immediately frees it.
            action=Kind.SPACE;
            double ring=Math.min(9,reach+.91+Math.min(1.4,Math.abs(2*i+1-count)*.21));
            double polar=Math.atan2(Math.abs(lateral),fore);
            double angle=Math.min(2.34,Math.max(.66,polar+.74));
            width=ring*Math.sin(angle);
            ahead=ring*Math.cos(angle);
            duration=5;
        } else if(runWide) {
            // Pass one shoulder, then cut in. Never repeat this leg once
            // the wolf reaches either flank or the one-sided melee band.
            action=Kind.WING;
            width=Math.min(5.7,reach+.32+.10*gear.sprint);
            ahead=Math.clamp(fore-4,-.65,.70);
            duration=3;
        } else if(!contact && !inside && !helper && !urgent && !middle && divided &&
                (obstacle!=0 || back || sword || d>reach+1.1) && fore>.45 && Math.abs(lateral)<reach+.22 &&
                !(back && Math.abs(lateral)>=2.13 && fore<3.9)) {
            action=Kind.WING;
            // Take opposite tangents towards the retreat line, then cut in.
            // A moving target changes the end of the arc, never the attack range.
            width=Math.min(6,(back?Math.max(2.45,reach-.22):reach+.48)+Math.min(.85,Math.abs(2*i+1-count)*.11));
            ahead=Math.max(-.8,Math.min(1.3,fore-4.3));
            duration=back?3:5;
        } else if(!rear && fore>.45 && Math.abs(lateral)<.85) {
            action=Kind.SHOULDER;
            width=Math.min(back?1.02:1.22,bite-.19);
            ahead=back?-.40:.08;
            duration=3;
        } else {
            action=Kind.REAR;
            width=count>=2?(sword?1.13:.92):.57;
            ahead=count>=2?-.82:-1.04;
            if(count>=3 && i>=0) {
                // Split a crowded rear arc between the hip and the tail.
                // Do not make all chasers converge on the same two points.
                int depth=Math.min(i,count-1-i);
                if(depth==0) {width=1.33;ahead=-.54;}
                else if(depth==1) {width=.42;ahead=-1.29;}
            }
            duration=3;
        }
        if(adapt && (action==Kind.SHOULDER || action==Kind.REAR)) {
            if(gear.bite>0 && c.nextAttack<=t+4) {
                // Reach the blind hip with time to land the slowing bite.
                ahead=action==Kind.SHOULDER?-.36:-1.04;
                width=action==Kind.SHOULDER?1.02:.75;
            } else if(gear.resistance>0 && action==Kind.SHOULDER) {
                // Close on the inside shoulder instead of crossing the blade.
                ahead=.56;width=.91;
            } else if(gear.sprint>0 && action==Kind.REAR) {
                ahead=-1.19;width=.73;
            }
        }
        if(s.stride.keep(c,s,p,here,nav,hazard,action))return true;
        if(contact && (action==Kind.REAR || press && action==Kind.SHOULDER) && !back &&
                here.distanceSquared(position(center,front,ahead,width*side))<.13) {
            s.next=0;s.flank=false;s.avoiding=false;Pack.hold(s,nav);
            return true;
        }
        Vitals condition=Vitals.of(c);
        // Only rank already eligible approaches. The water, shield,
        // rescue and consumption cases keep their existing priorities.
        boolean separate=respond && d<=5.2 && sword && (action==Kind.REAR || action==Kind.SHOULDER) &&
                Exchange.spacing(c,p,here);
        Exchange.Gap protect=separate?Exchange.nearOwner(c,c.owner(),center):null;
        Location best=null,other=null;
        double bestCost=Double.POSITIVE_INFINITY,otherCost=Double.POSITIVE_INFINITY;
        for(double adjust:new double[]{0,.32,-.31,1.0,-2.0}) {
            int turn=adjust==-2?-side:side;
            double x=width+(adjust==-2?0:adjust),z=ahead;
            if(action==Kind.SHOULDER || action==Kind.REAR) {
                if(adjust==1){x=action==Kind.SHOULDER?.96:1.31;z=action==Kind.SHOULDER?.64:-.43;}
                if(back)z-=.19;
            }
            Location wish=position(center,track,z,turn*x);
            if(action==Kind.LAND)wish.add(landing);
            if(back && (action==Kind.WING || action==Kind.SPACE))wish.add(prediction);
            Location a=ground(c,p,here,wish,hazard);
            if(a==null || a.distanceSquared(here)<.055)continue;
            if((action==Kind.SHOULDER || action==Kind.REAR) && a.distanceSquared(center)>bite*bite)continue;
            if((action==Kind.RELIEF || action==Kind.PEEL || action==Kind.LAND) &&
                    a.distanceSquared(center)>bite*bite && (action!=Kind.LAND ||
                    OwnerIntent.horizontalSquared(a,center)>bite*bite))continue;
            if(action==Kind.SPACE && inReach(c,p,a,.14))continue;
            double cost=(turn==side?Math.abs(adjust):3)+crowd(c,role,a,sword)+h.tactics.trapCost(a,t);
            if(separate)cost+=3.1*Exchange.crossing(c,role,here,a,protect);
            cost+=Trail.penalty(c,a);
            if(obstacle==turn && !inside)cost+=1.8;
            cost+=Routes.terrain(condition,a,a.getY()-here.getY(),Routes.eta(condition,a.distance(here)));
            if(a.getY()>here.getY()+.6 && fore>0 && inside)cost+=2.4;
            if(action==Kind.REAR && along(a,center,front)>-.42)cost+=1;
            if(cost<bestCost){other=best;otherCost=bestCost;best=a;bestCost=cost;}
            else if(cost<otherCost){other=a;otherCost=cost;}
            if(bestCost<.01)break;
        }
        if(s.stride.issue(c,s,p,here,nav,hazard,best,action,duration))return true;
        if(best!=null && s.stride.rounded && (action==Kind.SHOULDER || action==Kind.REAR) && c.app.paths<c.app.cfg.pathBudget) {
            Location node=grid(c,p,here,center,front,best,hazard,action==Kind.REAR,bite);
            if(node!=null)other=node;
        }
        return s.stride.issue(c,s,p,here,nav,hazard,other,action,duration);
    }
}
