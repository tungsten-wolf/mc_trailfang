package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/** One short movement order. A successful native path may still end on the
 * wrong side of the requested fractional waypoint (Paper uses grid nodes).
 * Validate that endpoint and the path before replacing a useful order. */
final class Stride {
    enum Kind { SHOULDER, REAR, WING, SPACE, BANK, SHORE, WADE, CLIMB, ALIGN, JOIN, PEEL, RELIEF, LAND, SCREEN, WIDE, CUT, RESCUE, SPLIT, FAN, SLIP, BREAK, POST, SCATTER, SUMMIT, WAYPOINT }
    private Location goal,focus;
    private Kind kind;
    private long until;
    private boolean local;
    private double heading;
    boolean rounded;

    void reset(){goal=focus=null;kind=null;until=0;local=false;}

    // Do not leave a previous entry running if the bank, target or escape
    // route changed. A new order from an emergency controller owns its path.
    void cancelPerch(Companion c,Pack.State s,Pathfinder nav) {
        if(kind==Kind.SUMMIT && !c.wolf.isOnGround() && !c.wolf.isInWater())return;
        if(kind==Kind.POST || kind==Kind.SCATTER || kind==Kind.SUMMIT)cancelOwned(c,s,nav);
    }

    boolean waypoint(){return kind==Kind.WAYPOINT;}

    void cancelWaypoint(Companion c,Pack.State state,Pathfinder nav){
        if(waypoint())cancelOwned(c,state,nav);
    }

    void cancelShore(Companion c,Pack.State state,Pathfinder nav) {
        if(kind==Kind.SHORE)cancelOwned(c,state,nav);
    }

    void cancelWade(Companion c,Pack.State state,Pathfinder nav) {
        if(kind==Kind.WADE)cancelOwned(c,state,nav);
    }

    void cancelExchange(Companion c,Pack.State state,Pathfinder nav) {
        if(exchange(kind))cancelOwned(c,state,nav);
    }

    private static boolean exchange(Kind k) {
        return k==Kind.SLIP || k==Kind.BREAK || k==Kind.SPLIT || k==Kind.FAN;
    }

    private void cancelOwned(Companion c,Pack.State state,Pathfinder nav) {
        if(goal==null || state.goal!=goal)return;
        if(!local && nav.hasPath()) {
            Location end=PathNodes.end(c,nav.getCurrentPath());
            if(end!=null && end.getWorld()==goal.getWorld() && end.distanceSquared(goal)<.01)
                nav.stopPathfinding();
        }
        reset();state.goal=null;state.next=0;state.controlling=false;
    }

    boolean towardWater(Pack.State s) {
        return kind==Kind.WADE && goal!=null && goal==s.goal && ShoreApproach.water(goal);
    }

    static boolean inside(Companion c,Player p,Location at) {
        Location origin=c.sitHome;
        if(origin==null) {
            Player owner=c.owner();
            if(owner==null)return true;
            origin=owner.getLocation();
        }
        int limit=PursuitPolicy.limit(c,p);
        return limit>0 && PvpManeuvers.within(at,origin,limit*limit);
    }

    static boolean dry(Companion c,Player p,Location at,Location hazard) {
        return at!=null && !PvpTactics.nearAvoid(at,hazard) && inside(c,p,at) &&
                Traversal.pad(c,at)!=null;
    }

    private static boolean outside(Kind action) {return action==Kind.SHORE || action==Kind.SCREEN || action==Kind.WIDE || action==Kind.FAN || action==Kind.BREAK || action==Kind.WAYPOINT;}

    // Check the closest point on the whole segment, including Paper paths
    // that skip intermediate nodes. A pushed wolf may leave an unsafe band.
    static boolean clear(Companion c,Player p,Location from,Location end) {
        Location eye=p.getEyeLocation();
        Vector delta=end.toVector().subtract(from.toVector()).setY(0);
        if(delta.lengthSquared()<.001)return true;
        Vector offset=eye.toVector().subtract(from.toVector()).setY(0);
        double t=Math.clamp(offset.dot(delta)/delta.lengthSquared(),0,1);
        if(Hunt.inReach(c,p,from,.14))return t<.001;
        Location at=from.clone().add(delta.multiply(t));
        at.setY(from.getY()+(end.getY()-from.getY())*t);
        return !Hunt.inReach(c,p,at,.13);
    }

    private static boolean clearRoute(Companion c,Player p,Location from,Pathfinder nav) {
        var path=nav.getCurrentPath();
        if(path==null)return false;
        return clearRoute(c,p,from,path);
    }

    static boolean clearRoute(Companion c,Player p,Location from,Pathfinder.PathResult path) {
        var points=PathNodes.steps(c,path);
        for(int i=Math.max(0,path.getNextPointIndex());i<points.size();i++) {
            Location at=points.get(i);
            if(at.getWorld()!=from.getWorld() || !clear(c,p,from,at))return false;
            from=at;
        }
        return true;
    }

    // A valid direct line to shore does not guarantee that Paper's actual
    // intermediate nodes still have support after the terrain changes.
    private boolean wetRoute(Companion c,Player p,Location from,Pathfinder nav,Location hazard) {
        if(local || !nav.hasPath())return true;
        var path=nav.getCurrentPath();
        Location end=PathNodes.end(c,path);
        if(end==null || end.getWorld()!=goal.getWorld() || end.distanceSquared(goal)>=.01)return false;
        var points=PathNodes.steps(c,path);
        for(int i=Math.max(0,path.getNextPointIndex());i<points.size();i++) {
            Location step=points.get(i);
            if(!Bank.wadable(c,p,from,step,hazard))return false;
            from=step;
        }
        return true;
    }

    boolean keep(Companion c,Pack.State s,Player p,Location from,Pathfinder nav,Location hazard,Kind action) {
        if(kind!=action || goal==null || goal!=s.goal || goal.getWorld()!=from.getWorld())return false;
        Location center=p.getLocation();
        boolean wade=kind==Kind.WADE;
        boolean safe=wade ? Bank.wadable(c,p,from,goal,hazard) && wetRoute(c,p,from,nav,hazard) &&
                (!ShoreApproach.water(goal) || goal.distance(center)<=Tactics.meleeReach(c.wolf.getWidth(),p.getWidth()) &&
                        Bank.exit(c,p,goal,hazard)) :
                dry(c,p,goal,hazard) && (local ? Traversal.walk(c,from,goal,false)!=null :
                        Routes.continuePath(c,s,nav,c.app.time,hazard));
        if(safe && kind==Kind.BANK && goal.distance(center)>Tactics.meleeReach(c.wolf.getWidth(),p.getWidth()))
            safe=!Bank.exposed(c,p,goal,.10);
        if(safe && outside(kind))safe=!Hunt.inReach(c,p,goal,.14) &&
                (local?clear(c,p,from,goal):clearRoute(c,p,from,nav));
        if(safe && (kind==Kind.SLIP || kind==Kind.SPLIT))
            safe=goal.distance(center)<=Tactics.meleeReach(c.wolf.getWidth(),p.getWidth());
        if(!safe) {
            if(wade || exchange(kind)) {cancelOwned(c,s,nav);return false;}
            if(nav.hasPath())nav.stopPathfinding();
            reset();s.goal=null;s.next=0;s.controlling=false;
            return false;
        }
        double moved=center.distanceSquared(focus);
        double turn=Math.abs(Math.IEEEremainder(center.getYaw()-heading,360));
        // The same approach, same opponent and an undisturbed path need
        // no duplicate lookup. Terrain, range and hazards were checked above.
        // The first sign of movement restores the short pursuit interval.
        int extra=!local && moved<.012 && turn<8 && !wade &&
                !exchange(action) &&
                action!=Kind.PEEL && action!=Kind.RELIEF && action!=Kind.LAND &&
                action!=Kind.ALIGN && action!=Kind.CLIMB && action!=Kind.JOIN ?
                (from.distanceSquared(goal)>9?9:4) : 0;
        if(c.app.time>=until+extra || moved>.65 || turn>43 && kind!=Kind.SUMMIT && !waypoint() ||
                from.distanceSquared(goal)<.12)return false;
        return local ? Precision.steer(c.wolf,goal,wade?swimSpeed(c):Pace.WALK) : nav.hasPath();
    }

    private static double swimSpeed(Companion c) {
        return c.app.cfg.chaseSpeed*c.app.cfg.swimSpeed;
    }

    static boolean forward(Location from,Location wish,Location end,double tolerance) {
        if(end==null || end.getWorld()!=from.getWorld() || end.distanceSquared(wish)>tolerance*tolerance)return false;
        Vector line=wish.toVector().subtract(from.toVector()).setY(0);
        Vector step=end.toVector().subtract(from.toVector()).setY(0);
        return step.lengthSquared()>.04 && step.dot(line)>.30*line.lengthSquared();
    }

    boolean issue(Companion c,Pack.State s,Player p,Location from,Pathfinder nav,Location hazard,
                  Location wish,Kind action,int ticks) {
        return issue(c,s,p,from,nav,hazard,wish,action,ticks,null);
    }

    boolean issue(Companion c,Pack.State s,Player p,Location from,Pathfinder nav,Location hazard,
                  Location wish,Kind action,int ticks,Exchange.Gap gap) {
        rounded=false;
        if(gap!=null && !gap.clear(wish))return false;
        boolean wet=action==Kind.WADE;
        boolean climb=action==Kind.SUMMIT || action==Kind.WAYPOINT;
        if(wish==null || from.distanceSquared(wish)<.055 ||
                !(wet?Bank.wadable(c,p,from,wish,hazard):dry(c,p,wish,hazard)))return false;
        if(outside(action) && Hunt.inReach(c,p,wish,.18))return false;
        Location actual=null;
        boolean direct=false;
        if(c.app.reservePath()) {
            var route=climb || action==Kind.CLIMB || action==Kind.JOIN ?
                    NavRange.find(c,nav,wish):nav.findPath(wish);
            if(Routes.usable(c,route,wish,!wet)) {
                Location end=PathNodes.end(c,route);
                rounded=end.distanceSquared(wish)>.0025;
                boolean ok=forward(from,wish,end,action==Kind.SPLIT || action==Kind.SLIP?.62:
                        action==Kind.REAR || action==Kind.SHOULDER?.72:.94) &&
                        (wet ? Bank.wadable(c,p,from,end,hazard):dry(c,p,end,hazard));
                if(ok && action==Kind.SCATTER)ok=Perch.guardRoom(c,end);
                if(ok && climb){
                    ok=Math.abs(end.getY()-wish.getY())<.5;
                    if(ok && wish.getY()>p.getLocation().getY()+.6)
                        ok=end.distanceSquared(wish)<.05 && Survey.line(c,p,end);
                }
                if(ok && gap!=null)ok=gap.clear(end);
                if(ok && outside(action))ok=!Hunt.inReach(c,p,end,.16);
                if(ok && (action==Kind.SPLIT || action==Kind.SLIP || action==Kind.RESCUE || action==Kind.PEEL || action==Kind.RELIEF || action==Kind.LAND || action==Kind.REAR || action==Kind.SHOULDER || action==Kind.BANK || wet)) {
                    double bite=Tactics.meleeReach(c.wolf.getWidth(),p.getWidth());
                    Location enemy=p.getLocation();
                    if(action==Kind.LAND)ok=OwnerIntent.horizontalSquared(end,enemy)<=bite*bite;
                    else if(wish.distanceSquared(enemy)<=bite*bite)ok=end.distanceSquared(enemy)<=bite*bite;
                    else if(action==Kind.BANK?Bank.exposed(c,p,end,.12):
                            !(wet && c.wolf.isInWater() && !ShoreApproach.water(end)) && Hunt.inReach(c,p,end,.06))ok=false;
                    if(ok && wet && ShoreApproach.water(end))
                        ok=ShoreApproach.water(wish) && Bank.exit(c,p,end,hazard);
                }
                if(ok && action==Kind.SPACE)ok=!Hunt.inReach(c,p,end,.08);
                if(ok) {
                    Location prev=from;
                    double len=0;
                    double limit=climb?NavRange.detour(from.distance(wish)):from.distance(wish)*1.65+1.5;
                    var points=PathNodes.steps(c,route);
                    for(int i=Math.max(0,route.getNextPointIndex());i<points.size();i++) {
                        Location step=points.get(i);
                        len+=step.distance(prev);
                        if(climb && (step.getY()-prev.getY()>1.10 ||
                                action==Kind.WAYPOINT && (prev.getY()-step.getY()>1.10 || NarrowLane.unsafe(step) ||
                                        s.survey.rejected(prev,step) || s.survey.trap(prev,step) ||
                                        s.enemy(p.getUniqueId()).tactics.trapCost(step,c.app.time)>0) ||
                                step.getY()-prev.getY()>.60 && !LowStep.overhead(c,prev,step,step.getY()) ||
                                Landing.touchesSculk(step) || !Perch.guardRoom(c,step)) ||
                                action==Kind.SCATTER && !Perch.guardRoom(c,step) || outside(action) && !clear(c,p,prev,step) || len>limit || PvpTactics.nearAvoid(step,hazard) ||
                                !wet && prev.distanceSquared(step)<=9.60 && Math.abs(prev.getY()-step.getY())<=.60 &&
                                        Traversal.walk(c,prev,step,false)==null ||
                                !inside(c,p,step) || wet && !Bank.wadable(c,p,prev,step,hazard) ||
                                action==Kind.SPACE && !Hunt.inReach(c,p,prev,0) && Hunt.inReach(c,p,step,0)) {
                            ok=false;
                            break;
                        }
                        prev=step;
                    }
                }
                if(ok && (wet ? nav.moveTo(route,swimSpeed(c)) :
                        nav.moveTo(route,Pace.WALK)))actual=end;
            }
        }
        // No path budget, an obstructed grid centre or a rounded-away turn:
        // allow only a short, fully swept walk with the existing controller.
        if(actual==null && !wet && action!=Kind.WAYPOINT && (!outside(action) || clear(c,p,from,wish)) && from.distanceSquared(wish)<=8.41 && c.wolf.isOnGround() &&
                !c.wolf.isInWater() && !c.motion.airborne() && c.wolf.getFireTicks()<=0 &&
                c.motion.safeCombatPath(from,wish) && Traversal.walk(c,from,wish,false)!=null &&
                Precision.steer(c.wolf,wish,Pace.WALK)) {
            if(nav.hasPath())nav.stopPathfinding();
            direct=true;
            actual=wish;
        }
        // Paper may refuse a water node. Only the short, directly checked
        // approach to a supported lip is eligible for local steering.
        if(actual==null && wet && from.distanceSquared(wish)<=8.41 &&
                Waterline.crossing(from,wish)!=Integer.MIN_VALUE &&
                (c.wolf.isOnGround() || c.wolf.isInWater()) &&
                (!ShoreApproach.water(wish) || wish.distance(p.getLocation())<=Tactics.meleeReach(c.wolf.getWidth(),p.getWidth())
                        && Bank.exit(c,p,wish,hazard)) && Precision.steer(c.wolf,wish,swimSpeed(c))) {
            if(nav.hasPath())nav.stopPathfinding();
            direct=true;
            actual=wish;
        }
        if(actual==null)return false;
        local=direct;
        s.goal=goal=actual;
        focus=p.getLocation();
        heading=focus.getYaw();
        kind=action;
        until=c.app.time+ticks;
        s.next=0;s.failed=0;s.validateAt=c.app.time+1;
        s.controlling=true;s.avoiding=false;
        s.flank=action==Kind.WIDE || action==Kind.WING || action==Kind.SPACE;
        return true;
    }
}
