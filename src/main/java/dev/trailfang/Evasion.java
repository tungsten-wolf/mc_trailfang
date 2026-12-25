package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import java.util.UUID;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

/** A real, visible sight line can preempt an old walking order, never a bite. */
final class Evasion {
    private final Rush rush=new Rush();
    private UUID source;
    private long seen=-9999,ready,until;
    private int lastSide;
    private Location goal;
    private boolean active,local;
    /** What the last react() did, for Motive. */
    Motive.Why why=Motive.Why.DODGE;

    void reset() {rush.reset();source=null;seen=-9999;ready=until=0;goal=null;active=local=false;}
    private boolean because(Motive.Why reason) {why=reason;return true;}
    boolean pressured(long t) {return t-seen<=8;}

    // Paper can run this goal on alternating ticks. Treat a continuous
    // sight line as one dodge, but an actual miss, loss of visibility or a
    // different shooter starts a new response on the very next observation.
    private boolean acquired(Player enemy,long t) {
        if(enemy==null){source=null;return false;}
        boolean fresh=!enemy.getUniqueId().equals(source) || t<seen || t-seen>2;
        seen=t;source=enemy.getUniqueId();
        return fresh;
    }

    private static boolean projectile(Material item) {
        return PvpTactics.isRangedWeapon(item) || item==Material.SPLASH_POTION ||
                item==Material.LINGERING_POTION || item==Material.WIND_CHARGE;
    }

    static boolean opponent(Companion c,Player enemy,Location here) {
        return threat(c,enemy,here) && !enemy.isBlocking();
    }

    static boolean threat(Companion c,Player enemy,Location here) {
        return enemy!=null && enemy.getWorld()==here.getWorld() &&
                enemy.isOnline() && !enemy.isDead() && enemy.getGameMode()!=GameMode.SPECTATOR &&
                enemy.getGameMode()!=GameMode.CREATIVE && !enemy.getUniqueId().equals(c.ownerId) &&
                c.grudge.foes.contains(enemy.getUniqueId()) && !c.wolf.isAlliedTo(enemy);
    }

    static boolean visible(Companion c,Player enemy) {
        Player owner=c.owner();
        return (owner==null || owner.canSee(enemy) && !owner.isAlliedTo(enemy)) &&
                c.wolf.hasLineOfSight(enemy) && enemy.hasLineOfSight(c.wolf);
    }

    // Eating or drinking temporarily occupies the attack input. Merely
    // holding the item is not enough. Rush and other shooters are independent.
    static boolean consuming(Player p) {
        if(!p.hasActiveItem())return false;
        Material item=p.getActiveItem().getType();
        return item.isEdible() || item==Material.POTION;
    }

    static boolean aimed(Companion c, Player enemy,Location here) {
        if(!opponent(c,enemy,here) || consuming(enemy))return false;
        Location eye=enemy.getEyeLocation();
        double d2=here.distanceSquared(eye);
        if(d2>110*110) return false;
        var inv=enemy.getInventory();
        Material main=inv.getItemInMainHand().getType();
        boolean longRange=projectile(main) || projectile(inv.getItemInOffHand().getType());
        double reach=longRange ? 110 : PvpManeuvers.reach(enemy)+1.20;
        // A visible cast down from a perch can lift a stationary guard.
        // Reuse the ordinary line-of-sight sidestep. Never intercept a
        // hook or change the impulse, and never treat the rod as a shot.
        if(!longRange && eye.getY()-here.getY()>4 &&
                (main==Material.FISHING_ROD || inv.getItemInOffHand().getType()==Material.FISHING_ROD))
            reach=32;
        if(!longRange && Rush.spear(main))reach=Math.max(reach,Rush.TIP);
        if(d2>(reach+1)*(reach+1)) return false;
        BoundingBox hit=c.wolf.getBoundingBox().clone().expand(.13,.11,.13);
        Vector dir=eye.getDirection();
        if(!hit.contains(eye.toVector()) && hit.rayTrace(eye.toVector(),dir,reach)==null) return false;
        return visible(c,enemy);
    }

    private Player shooter(Companion c,Player focus,Location from) {
        long t=c.app.time;
        rush.begin(t);
        rush.observe(c,focus,from,t);
        Player aim=aimed(c,focus,from)?focus:null;
        // One pass over the existing grievances. Aiming at us from
        // the front must not hide a different opponent diving from behind.
        if(c.grudge.foes.size()>1) {
            for(UUID id:c.grudge.foes) {
                if(id.equals(focus.getUniqueId()))continue;
                if(from.getWorld().getEntity(id) instanceof Player p) {
                    rush.observe(c,p,from,t);
                    if(aim==null && aimed(c,p,from))aim=p;
                }
            }
        }
        return aim;
    }

    static boolean safe(Companion c,Location from,Location to,Location hazard,Player focus) {
        if(to==null || to.getWorld()!=from.getWorld() || PvpTactics.nearAvoid(to,hazard) ||
                !Traversal.loaded(to) || ShoreApproach.near(c,to) || !c.motion.safeCombatPath(from,to)) return false;
        if(c.sitHome!=null) {
            double limit=PvpManeuvers.limit(c,focus);
            if(!PvpManeuvers.within(to,c.sitHome,limit*limit)) return false;
        }
        return Traversal.pad(c,to)!=null && Footing.clear(from,to);
    }

    static double crowd(Companion c,Location to,long t) {
        double cost=0;
        Player owner=c.owner();
        if(owner!=null && owner.getWorld()==to.getWorld())
            cost+=Math.max(0,1.2-owner.getLocation().distance(to))*2;
        for(Companion m:c.app.pets.values()) {
            if(m==c || !m.ownerId.equals(c.ownerId) || m.wolf.getWorld()!=to.getWorld()) continue;
            double gap=m.wolf.getLocation().distance(to);
            Pack.State other=Pack.data.get(m);
            if(other!=null && other.goal!=null && t-other.last<9 && other.goal.getWorld()==to.getWorld())
                gap=Math.min(gap,other.goal.distance(to));
            cost+=Math.max(0,1.8-gap)*1.55;
        }
        return cost;
    }

    private boolean execute(Companion c,Pack.State s,Pathfinder nav,Location from,Player focus,
                            Location target,Location hazard,Vector lateral,int side,long t) {
        if(target==null)return false;
        // A larger pack may already have used the shared search allowance.
        // This candidate passed the full short body sweep. Ask the same vanilla
        // controller for a single step, without creating a new global path.
        if(!c.app.reservePath()) {
            if(!Precision.steer(c.wolf,target,Pace.WALK))return false;
            if(nav.hasPath())nav.stopPathfinding();
            s.goal=goal=target;
            lastSide=side;
            s.controlling=active=local=true;
            s.flank=false;s.next=0;
            until=t+4;ready=t+7;
            return true;
        }
        var path=nav.findPath(target);
        if(!Routes.usable(c,path,target,true))return false;
        Location end=PathNodes.end(c,path);
        Vector delta=end.toVector().subtract(from.toVector());
        if(delta.dot(lateral)*side<.60 || delta.lengthSquared()>9 || !safe(c,from,end,hazard,focus)) return false;
        double length=0;
        Location prev=from;
        var points=PathNodes.steps(c,path);
        for(int i=Math.max(0,path.getNextPointIndex());i<points.size();i++) {
            Location p=points.get(i);
            if(p.distanceSquared(from)<.05)continue;
            length+=prev.distance(p);
            if(length>3.6 || PvpTactics.nearAvoid(p,hazard) || ShoreApproach.near(c,p) ||
                    p.toVector().subtract(from.toVector()).dot(lateral)*side<-.15) return false;
            prev=p;
        }
        // Do not take a winding route that first walks back under the crosshair.
        if(!nav.moveTo(path,Pace.WALK)) return false;
        local=false;
        lastSide=side;
        s.goal=goal=end;
        s.flank=false;
        s.controlling=active=true;
        s.next=0;
        until=t+4;
        ready=t+7;
        return true;
    }

    static boolean shallow(Companion c,Location p,Location hazard) {
        if(!Traversal.loaded(p) || p.getBlock().getType()!=Material.WATER || PvpTactics.nearAvoid(p,hazard) ||
                !p.getWorld().getWorldBorder().isInside(p) || !Landing.safeStep(p) || c.hazardAt(p))return false;
        var floor=p.clone().subtract(0,1,0).getBlock();
        var head=p.clone().add(0,1,0).getBlock();
        return !floor.isLiquid() && !floor.isPassable() && !Traversal.irregular(floor.getType()) &&
                !head.isLiquid() && head.isPassable();
    }

    // Keep a swimming wolf at the surface. Never turn an aim dodge into a
    // dive, pull a sentry away, or start a crossing from the bank.
    boolean swim(Companion c,Pack.State s,Player focus,Location from,Pathfinder nav,long t,Location hazard) {
        if(c.sitHome!=null || c.diving.active || c.motion.airborne() || !shallow(c,from,hazard) ||
                c.wolf.isUnderWater() || c.wolf.getRemainingAir()<80 || !(c.app.cfg.swimSpeed>0)) {
            rush.release(c,s,nav);
            return false;
        }
        Player p=shooter(c,focus,from);
        if(rush.dodge(c,s,focus,from,nav,t,hazard,true)) {active=local=false;return true;}
        boolean fresh=acquired(p,t);
        if(p==null)return false;
        if(!fresh && t<ready) {
            if(!active || goal==null || !nav.hasPath())return false;
            if(shallow(c,goal,hazard))return true;
            nav.stopPathfinding();active=false;goal=s.goal=null;
        }
        Vector dir=p.getEyeLocation().getDirection().setY(0);
        if(dir.lengthSquared()<.001)return false;
        dir.normalize();
        ready=t+3;
        for(int side:new int[]{s.side,-s.side}) {
            Location at=from.clone().add(side*dir.getZ()*1.38,0,-side*dir.getX()*1.38);
            if(!shallow(c,at,hazard) || !c.motion.safeCombatPath(from,at) || !c.app.reservePath())continue;
            var path=nav.findPath(at);
            if(!Routes.usable(c,path,at,false))continue;
            Location end=PathNodes.end(c,path);
            var points=PathNodes.steps(c,path);
            if(end.distanceSquared(from)<.49 || points.size()>4 || points.stream().anyMatch(a->!shallow(c,a,hazard)))continue;
            if(!PvpManeuvers.move(nav,path,c.app.cfg.chaseSpeed*c.app.cfg.swimSpeed,c))continue;
            local=false;
            s.goal=goal=end;s.controlling=active=true;
            until=t+3;ready=t+6;
            return true;
        }
        return false;
    }

    // Only the rush part of react(), for a wolf that Reflex leads through arrows.
    boolean rushed(Companion c,Pack.State s,Player focus,Location from,Pathfinder nav,long t,Location hazard) {
        shooter(c,focus,from);
        return rush.dodge(c,s,focus,from,nav,t,hazard,false);
    }

    boolean react(Companion c, Pack.State s,Player focus,Location from,Pathfinder nav,long t,Location hazard) {
        return react(c,s,focus,from,nav,t,hazard,null);
    }

    boolean react(Companion c, Pack.State s,Player focus,Location from,Pathfinder nav,long t,Location hazard,Pincer order) {
        return react(c,s,focus,from,nav,t,hazard,order,null,false);
    }
    boolean react(Companion c,Pack.State s,Player focus,Location from,Pathfinder nav,long t,
                  Location hazard,Pincer order,Disengage lost,boolean visible) {
        why=Motive.Why.DODGE;
        boolean pressing = lost!=null && c.resolve.presses(t) && !Pack.role(focus,c.ownerId).lane.covers(from,t)
                && NarrowLane.unsafe(c,from);
        if(c.motion.airborne() || c.diving.active || !c.wolf.isOnGround() || c.wolf.getFireTicks()>0) {
            rush.release(c,s,nav);
            // Committing to a chase suppresses withdrawal, not the walking input
            // for a jump that has already taken off and still has a safe landing.
            why=Motive.Why.STEP;
            return hazard==null && lost!=null && (!pressing && s.survey.window.over(c,s,focus,from,nav,t) ||
                    s.footstep.crossing.follow(c,s,focus,from,t));
        }
        Player p=shooter(c,focus,from);
        if(rush.dodge(c,s,focus,from,nav,t,hazard,false)) {active=local=false;return true;}
        if(p!=null && PvpTactics.holdingRanged(p))why=Motive.Why.ARROW;
        if(lost!=null && hazard==null && (p==null || p==focus) &&
                s.footstep.crossing.exposed(c,s,focus,from,t,visible)){
            why=Motive.Why.STANCE;
            active=local=false;return true;
        }
        if(lost!=null && visible && hazard==null && (p==null || p==focus) &&
                !lost.beaten(t) && BridgeBend.archer(c,s,focus,from,nav,t,p==focus)){
            why=Motive.Why.NARROW;
            active=local=false;return true;
        }
        if(lost!=null && visible && hazard==null && (p==null || p==focus) &&
                !projectile(focus.getInventory().getItemInOffHand().getType()) &&
                BridgeBend.guard(c,s,focus,from,nav,t)){
            why=Motive.Why.NARROW;
            active=local=false;return true;
        }
        if(pressing && !lost.beaten(t)) lost=null;
        // shooter() also reports an aimed melee weapon. Only a different
        // attacker or a ranged threat takes precedence over disengaging.
        if(hazard==null && lost!=null && (p==null || p==focus &&
                !projectile(p.getInventory().getItemInMainHand().getType()) &&
                !projectile(p.getInventory().getItemInOffHand().getType())) &&
                (s.footstep.crossing.follow(c,s,focus,from,t) ||
                        s.survey.window.obstacle(c,s,focus,from,nav,t,lost,visible) ||
                        visible && s.footstep.crossing.pocket(c,s,focus,from,t) ||
                        lost.move(c,s,focus,from,nav,t,visible))){
            why=Motive.Why.WITHDRAW;
            active=local=false;return true;
        }
        s.support.release(c,s,focus,nav);
        // A real rush and an active withdrawal have already had priority.
        // Let Pack's existing web exit run before a stationary melee guard.
        if(hazard==null && GuardDuty.needsExit(c,focus,from) &&
                (p==null || p==focus && !projectile(p.getInventory().getItemInMainHand().getType())
                && !projectile(p.getInventory().getItemInOffHand().getType()))){
            active=local=false;
            return false;
        }
        // Keep the mouth of a narrow approach free for a retreat.
        if(hazard==null && lost!=null && (p==null || p==focus &&
                !projectile(p.getInventory().getItemInMainHand().getType()) &&
                !projectile(p.getInventory().getItemInOffHand().getType())) &&
                (NarrowLane.screen(c,s,focus,from,nav,t) ||
                 visible && s.footwork.choose(c,s,focus,from,nav,t) ||
                 NarrowLane.avoid(c,s,focus,from,nav,t) || visible && s.support.idle(c,s,focus,from,nav,t))){
            why=Motive.Why.STANCE;
            active=local=false;return true;
        }
        // Ordinary movement orders (including lateral slips) share the
        // same approach test. Projectile dodges retain priority.
        if(hazard==null && s.survey.window.guard(c,s,focus,from,nav,t)){
            why=Motive.Why.STANCE;
            active=local=false;return true;
        }
        // An ordinary sidestep across a narrow threshold can repeat
        // forever. Keep the verified passage while the same melee foe
        // is aiming. Rush, ranged threats and emergencies still lead.
        if(order!=null && hazard==null && (p==null || p==focus) &&
                !projectile(focus.getInventory().getItemInMainHand().getType()) &&
                !projectile(focus.getInventory().getItemInOffHand().getType()) &&
                s.survey.committed(focus,from,t)){
            active=local=false;return false;
        }
        boolean fresh=acquired(p,t);
        if(order!=null && (p==null || p==focus && !projectile(p.getInventory().getItemInMainHand().getType())
                && !projectile(p.getInventory().getItemInOffHand().getType())) &&
                (order.move(c,s,focus,from,nav,t,hazard,p!=null) && because(Motive.Why.PINCER) ||
                 Exchange.move(c,s,focus,from,nav,t,hazard) && because(Motive.Why.SPACING))) {
            active=local=false;
            return true;
        }
        if(active) {
            boolean valid=goal!=null && goal==s.goal && (local || nav.hasPath()) && safe(c,from,goal,hazard,focus)
                    && (local ? Traversal.walk(c,from,goal,false)!=null : Traversal.edge(from,goal,c));
            if(valid && !fresh && t<until && !focus.isBlocking() && (p!=null || !consuming(focus)) &&
                    from.distanceSquared(goal)>.14
                    && (!local || Precision.steer(c.wolf,goal,Pace.WALK))) return true;
            active=local=false;
            if(!valid && goal==s.goal) {
                if(nav.hasPath())nav.stopPathfinding();
                s.goal=null;
                ready=0;
            }
            s.next=0;
        }
        if(p==null || !fresh && t<ready) return false;
        // At this range a sidestep only gives an archer time for the next arrow.
        if(p==focus && PvpTactics.holdingRanged(p) && from.distanceSquared(p.getLocation())<=Reflex.CHARGE*Reflex.CHARGE)return false;
        Vitals v=Vitals.of(c);
        Vector dir=p.getEyeLocation().getDirection().setY(0);
        if(dir.lengthSquared()<.001)dir=from.toVector().subtract(p.getLocation().toVector()).setY(0);
        if(dir.lengthSquared()<.001)dir.setZ(1);
        dir.normalize();
        Vector lateral=new Vector(dir.getZ(),0,-dir.getX());
        double d=from.distance(p.getLocation());
        Vector prediction=p==focus?s.duel.retreat(dir,d):null;
        boolean backing=prediction!=null;
        boolean intercept=p==focus && d<=4.85 && (Hunt.inReach(c,p,from,.60) ||
                backing && Hunt.inReach(c,p,from,1.45));
        // Cross the line of aim while closing to the shoulder. A purely
        // lateral hop just outside bite range gives the opponent a free hit.
        double advance=intercept ? Math.clamp(d-(backing?.41:.76)-.10*v.exposure,-.09,2.64) :
                d>4 ? .69 : Math.clamp((d-1.45)*.48-.23*v.exposure,-.16,.50);
        double width=intercept && backing ? 1.06 : d>4 ? Math.clamp(1.72*v.speed,1.28,2.15) : 1.21;
        Location first=null,second=null;
        double best=Double.POSITIVE_INFINITY;
        int preferred=lastSide==0?s.side:(s.random.nextBoolean()?lastSide:-lastSide),aSide=0;
        if(intercept) {
            Pack.Role role=Pack.role(p,c.ownerId);
            if(backing || role.positions.size()>1)
                preferred=Hunt.side(c,s,role,from,p.getLocation(),backing?prediction.normalize().multiply(-1):dir);
        }
        for(int side:new int[]{preferred,-preferred}) {
            for(int choice=0;choice<(intercept?3:2);choice++) {
                double stride=choice==0?width:choice==1?.94:1.27;
                Location test=from.clone().add(lateral.clone().multiply(side*stride))
                        .subtract(dir.clone().multiply(choice==2?0:advance));
                if(!safe(c,from,test,hazard,focus))continue;
                Location stand=Traversal.walk(c,from,test,false);
                if(stand==null)continue;
                double cost=crowd(c,stand,t)+Routes.terrain(v,stand,stand.getY()-from.getY(),Routes.eta(v,stride));
                if(intercept && side!=preferred)cost+=.45;
                if(d>4 && Traversal.sheltered(stand))cost-=1.2;
                if(cost<best) {second=first;first=stand;aSide=side;best=cost;}
                else second=stand;
                break;
            }
        }
        if(execute(c,s,nav,from,focus,first,hazard,lateral,aSide,t) ||
                execute(c,s,nav,from,focus,second,hazard,lateral,-aSide,t))return true;
        ready=t+2; // blocked or shared path budget exhausted
        return false;
    }
}
