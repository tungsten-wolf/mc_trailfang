package dev.trailfang;

import dev.trailfang.RouteSearch.Step;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/** Travelling around a broken walking path. Sidesteps, escaping and combat decisions stay with TrackGoal. */
final class RoutePilot {
    private Location destination, origin;
    private RouteSearch search;
    private List<Step> route;
    private int cursor;
    private long started, retry, moved, decision, issued = -100, attempt = -100;
    private Location anchor, stride, closed;
    private double pace;
    private boolean fighting, wide, buffer, hazardous, screened;
    private int finalLeap;
    private int leapDetour;
    private long queued = -100;
    private boolean copied, joining;
    private long checkBanks, bankStride=-100;
    private Heat.Banks banks;
    private Location uphill;
    private double nearest;
    private long gained, observed;

    boolean active() { return destination != null; }
    // A fluid update can invalidate the next node between the last order and the next danger scan.
    boolean leavingBanks(long now) { return now-bankStride<=3; }
    boolean committed(long now) {
        return leavingBanks(now) || active() && (banks!=null || buffer ||
            route!=null && cursor<=finalLeap && now-decision<=3);
    }
    String status() { return route == null ? "SEARCH" : copied ? "SHARED" : "ROUTE"; }
    // During a survey the ordinary ledge helper must not jump blindly towards the owner.
    Location stepAim(long now) { return now-issued<=1 ? stride : null; }
    boolean steering(long now) { return active() && now-issued <= 2; }

    void reset() {
        banks=null;
        uphill=null;
        destination = origin = anchor = stride = closed = null;
        search = null;
        route = null;
        retry = 0;
        issued = attempt = queued = -100;
        joining = copied = false;
    }

    private boolean release(long now, int delay) {
        reset();
        retry = now+delay;
        return false;
    }

    boolean deadEnd(Location end, long now) {
        return closed != null && now < retry && closed.getWorld() == end.getWorld() && closed.distanceSquared(end) < 1;
    }

    static boolean eligible(Companion c, boolean fighting) {
        var w = c.wolf;
        return c.app.cfg.routeSearch && (fighting ? !c.app.cfg.hitboxMeshCombat
                : c.app.cfg.enhancedFollowPathfinding && !c.app.cfg.hitboxMeshFollow)
            && !(w.getTarget() instanceof Player) && c.free() && c.sitHome == null
            && c.escape == null && c.kite == null && c.intercept == null && !c.diving.active && !c.rest.deepOwner && c.rest.spot == null
            && !c.shoved.on(w,c.app.time) && !w.isInWater() && !w.isInLava() && w.getFireTicks() <= 0
            && w.getWidth() <= .95 && w.getHeight() <= 1.15 && Precision.controlled(w);
    }

    // A waiting packmate can reuse a recently solved route. Never copy a partial frontier,
    // a second-hand route, a combat target or a speed. Each wolf checks its own entry,
    // all subsequent strides, the occupied landing and the jump from its actual feet.
    static void share(List<Companion> pack, Player owner, long now) {
        RoutePilot scout = null;
        for (Companion c : pack) {
            RoutePilot r = c.goal.route;
            if (r.route != null && !r.fighting && !r.copied && !r.buffer && r.finalLeap > 0
                    && now-r.started <= 24 && r.destination.getWorld() == owner.getWorld()
                    && r.destination.distanceSquared(owner.getLocation()) < 1) {
                scout = r;
                break;
            }
        }
        if (scout == null) return;
        Location entry = RouteGround.at(owner.getWorld(),scout.route.getFirst().pad(),false);
        for (Companion c : pack) {
            RoutePilot r = c.goal.route;
            if (r.route != null || now-r.queued > 2 || !c.goal.followingOwner() || now < r.retry
                    || !c.app.cfg.jump || !c.wolf.isOnGround() || c.wolf.getPathfinder().hasPath()
                    || c.wolf.getTarget()!=null || c.ownerSneaking() || c.rest.spot!=null
                    || c.motion.airborne() || c.motion.fall.active() || c.sidestep.leads(now) || !eligible(c,false)
                    || scout.leapDetour != FollowPace.leapDetour(c, false)) continue;
            Location here = c.wolf.getLocation();
            if (here.getWorld()!=entry.getWorld() || Math.abs(here.getY()-entry.getY())>.03
                    || here.distanceSquared(entry)>3.0*3.0 || !clear(c,here,entry)
                    || Traversal.walk(c,here,entry,false)==null) continue;
            r.reset();
            r.fighting = r.wide = r.buffer = false;
            r.copied = r.joining = true;
            r.destination = scout.destination;
            r.route = scout.route;
            r.finalLeap = scout.finalLeap;
            r.leapDetour = scout.leapDetour;
            r.cursor = 1;
            r.started = r.moved = now;
            r.anchor = here;
        }
    }

    void waitForSlot(long now) { queued = now; }

    // Repeated detours into a known dead end defeat the normal recall timer. Do not veto
    // a complete native path over terrain the dry search cannot model, such as shallow water.
    boolean waitHere(Companion c, Location end, boolean complete) {
        if (!deadEnd(end,c.app.time) || complete && !hazardous || !eligible(c,false)
                || !c.wolf.isOnGround() || c.hazardAt(c.wolf.getLocation())) return false;
        var nav = c.wolf.getPathfinder();
        if (nav.hasPath()) nav.stopPathfinding();
        return true;
    }

    // A reachable native route can still bounce between a lava bank and a wall of fire.
    // Check straight corridors too. Three hot shoulders justify the wider survey.
    boolean narrow(Companion c, Location from, Location end, List<Location> points, int start) {
        if (c.app.time < retry || !c.wolf.isOnGround()) return false;
        double sq = from.distanceSquared(end);
        if (sq < 16 || sq > 24*24 || Math.abs(from.getY()-end.getY()) > .03) return false;
        int count = 0;
        for (int i = Math.max(0,start); i < points.size() && i < 36; i++) {
            Location q = points.get(i);
            if (Footing.heat(q.getWorld(),q.getX(),q.getY(),q.getZ(),.7) && ++count >= 3) return true;
        }
        return false;
    }

    boolean begin(Companion c, Location from, Location end, double speed, boolean combat, boolean margin) {
        long now = c.app.time;
        double sq = from.distanceSquared(end);
        if (now < retry && (closed == null || deadEnd(end,now))) return false;
        if (sq < 2.25 || sq > 24*24 || Math.abs(end.getY()-from.getY()) > 7
                || !c.wolf.isOnGround() || !eligible(c,combat) || !Traversal.loaded(end)) return false;
        fighting = combat;
        closed = null;
        wide = buffer = margin;
        screened = margin || banks!=null;
        finalLeap = -1;
        origin = from.clone();
        destination = end.clone();
        started = now;
        return move(c,from,end,speed,combat);
    }

    boolean avoidBanks(Companion c,Location from,Location end,double speed,boolean combat) {
        long now=c.app.time;
        if (now<checkBanks || now<retry || active() || !c.wolf.isOnGround()
                || !eligible(c,combat) || !Traversal.loaded(end)) return false;
        checkBanks=now+8;
        banks=Heat.closing(from,end);
        if (banks==null) return false;
        if (begin(c,from,end,speed,combat,false)) return true;
        banks=null;
        return false;
    }

    // A winding trail beneath a canopy can loop for a long time while every individual
    // stride counts as movement. Measure progress towards a stationary uphill owner.
    boolean uphill(Companion c,Location from,Location end,double speed) {
        long now=c.app.time;
        if (now<retry || active() || end.getY()-from.getY()<.65 || !c.wolf.isOnGround()
                || !eligible(c,false) || c.wolf.getTarget()!=null || !c.goal.followingOwner()) return false;
        double distance=from.distance(end);
        if (distance<4.5 || distance>24) return false;
        if (uphill==null || now-observed>18 || uphill.getWorld()!=end.getWorld() || uphill.distanceSquared(end)>1
                || distance<nearest-.45) {
            uphill=end.clone();
            nearest=distance;
            gained=now;
        }
        observed=now;
        if (now-gained<14) return false;
        uphill=null;
        return begin(c,from,end,speed,false,false);
    }

    /** A deferred frontier stays intact across ticks and alternate goal updates. */
    private boolean prepare(Companion c, Location from, long now) {
        if (attempt == now) return true;
        attempt = now;
        if (now-started > (fighting ? 32 : 48) || origin.distanceSquared(from) > 1.44) return release(now,3);
        if (!c.app.reserveRouteSlice()) {
            if (!fighting) waitForSlot(now);
            return true;
        }
        // An incomplete path can stop before the first hot tile. Inspect the line once,
        // without relying on the native path's partial endpoint.
        if (!screened) {
            screened = true;
            wide = buffer = Math.abs(destination.getY()-from.getY()) < .03
                && Heat.entering(from,destination,c.wolf.getWidth()*.5+.035);
        }
        if (search == null) {
            RouteGround ground = new RouteGround(c,from,wide,banks);
            var start = ground.at(from);
            var goal = ground.at(destination);
            if (start == null || goal == null || start.equals(goal)) {
                if (wide) { wide = false; return true; }
                return release(now,12);
            }
            boolean jumps = c.app.cfg.jump && !wide && banks == null;
            leapDetour = jumps ? FollowPace.leapDetour(c, fighting) : 0;
            search = new RouteSearch(ground, start, goal, jumps, leapDetour);
        }
        int allowance = TrailFang.routeAllowance(c.app.cfg.pathBudget,c.app.cfg.maxLocalScansPerTick);
        RouteSearch.Status status = search.advance(allowance);
        if (status == RouteSearch.Status.SEARCHING) return true;
        // A wide passage may lead to an obligatory gap. Try an inset walking path to the lip.
        if (status == RouteSearch.Status.BLOCKED && wide) {
            search = null;
            wide = false;
            return true;
        }
        if (status != RouteSearch.Status.FOUND) {
            if (banks!=null) {
                // A projected flood can cover a dry exit. Retry against the live shore
                // before letting a native path squeeze between fire and lava. Keep the
                // usual closed-route hold if that second search also has no safe exit.
                if (!Heat.entering(from,destination,c.wolf.getWidth()*.5+.035)) return release(now,2);
                banks=null;
                search=null;
                wide=buffer=true;
                return true;
            }
            Location aim = destination;
            boolean isolated = !wide && status == RouteSearch.Status.BLOCKED;
            hazardous = buffer;
            release(now,isolated ? 16 : 30);
            if (isolated) {
                closed = aim;
            }
            return false;
        }
        route = search.path();
        for (int i=1; i<route.size(); i++) if (route.get(i).jump()) finalLeap = i;
        search = null;
        cursor = 1;
        anchor = from.clone();
        moved = now;
        return true;
    }

    boolean move(Companion c, Location from, Location end, double speed, boolean combat) {
        long now = c.app.time;
        if (fighting != combat || !eligible(c,combat) || destination.getWorld() != from.getWorld()
                || destination.distanceSquared(end) > (combat ? 4 : 12.25)
                || now-started > 180) return release(now,0);
        decision = now;
        stride = null;
        if (!c.wolf.isOnGround()) {
            if (route == null && now-started <= 18) return true;
            if (route != null && now-moved < 18) {
                climb(c,from,speed,now);
                return true;
            }
            return release(now,2);
        }
        if (route == null) {
            if (c.wolf.getPathfinder().hasPath()) c.wolf.getPathfinder().stopPathfinding();
            if (!prepare(c,from,now)) return false;
            if (route == null) return true;
        }
        // Under contention, keep the checked walk off the last pad. A pack that stops
        // there until Paper grants another path can block its own landing.
        if (finalLeap > 0 && cursor > finalLeap
                && (combat || !c.app.crowded() || from.distanceSquared(end) <= 16)) return release(now,3);
        if (anchor.distanceSquared(from) > .25) {
            moved = now;
            anchor = from.clone();
        }
        if (now-moved > 11) return release(now,14);
        if (c.wolf.getPathfinder().hasPath()) c.wolf.getPathfinder().stopPathfinding();
        if (joining) {
            Location entry = RouteGround.at(from.getWorld(),route.getFirst().pad(),false);
            if (from.distanceSquared(entry) > .46*.46) return walk(c,from,entry,speed,now);
            joining = false;
        }
        while (cursor < route.size()) {
            Step next = route.get(cursor);
            Location at = RouteGround.at(from.getWorld(),next.pad(),wide);
            if (next.jump()) {
                Location lip = RouteGround.at(from.getWorld(),route.get(cursor-1).pad(),false);
                if (!c.app.cfg.jump || !solid(c,at) || !solid(c,lip)) return release(now,0);
                double offset = from.distanceSquared(lip);
                if (offset < .42*.42) {
                    if (c.motion.cross(at,true)) {
                        issued = now;
                        cursor++;
                        return true;
                    }
                    // A packmate or cooldown may clear shortly. A closed roof or newly exposed
                    // lava requires a new route now, before the ordinary stuck timer expires.
                    int ticks = Crossing.flight(at.getY()-lip.getY());
                    if (!Crossing.corridor(c,lip,at,ticks,true)) {
                        lip=Crossing.forwardLip(c,lip,at,ticks);
                        if (lip==null) return release(now,0);
                        offset=from.distanceSquared(lip);
                    }
                    if (offset < .08*.08) return true;
                }
                return walk(c,from,lip,Math.min(speed,.72),now);
            }
            boolean launch = cursor+1 < route.size() && route.get(cursor+1).jump();
            boolean rise = !launch && cursor+1 < route.size() && route.get(cursor+1).pad().y()>next.pad().y()+9
                && aligned(cursor);
            boolean bend = cursor+1 < route.size() && !launch && !rise && turns(cursor);
            // Do not stall on the outside corner of a fast flow. The following stride
            // still needs full live clearance, including footing on the inside of the bend.
            boolean flowing=bend && banks!=null && !combat;
            if (from.distanceSquared(at) < (launch ? .40*.40 : rise ? 1 : flowing ? .39*.39 : bend ? .26*.26 : .46*.46)
                    || !launch && passed(from,at)) {
                cursor++;
                continue;
            }
            // Round off collinear portions only. Never cut a corner across a missing support.
            Location aim = at;
            if (!launch && Math.abs(from.getY()-at.getY()) < .01 && cursor+1 < route.size()) {
                var prev = route.get(cursor-1).pad();
                var here = next.pad();
                var then = route.get(cursor+1).pad();
                if (then.y()==here.y() && then.x()-here.x()==here.x()-prev.x()
                        && then.z()-here.z()==here.z()-prev.z() && solid(c,at)) {
                    Location farther = RouteGround.at(from.getWorld(),then,wide);
                    if (from.distanceSquared(farther) <= 2.95*2.95 && (!wide || !turns(cursor+1))) aim = farther;
                }
            }
            if (bend && from.distanceSquared(at)<1.21) speed = Math.min(speed, flowing ? 1.17 : .92);
            if (aim != at && clear(c,from,aim)) return steer(c,aim,speed,now);
            return walk(c,from,at,speed,now);
        }
        return release(now,4);
    }

    // The ordinary jump goal can leave the ground a stride before a ledge. Keep
    // looking at the planned upper step through the jump without searching in mid-air.
    private void climb(Companion c, Location from, double speed, long now) {
        if (c.wolf.getNoDamageTicks()>0 || c.motion.fall.active()) return;
        for (int i = cursor; i < route.size() && i <= cursor+1; i++) {
            if (route.get(i).jump()) return;
            var low = route.get(i-1).pad();
            var top = route.get(i).pad();
            if (top.y() <= low.y()+9) continue;
            Location at = RouteGround.at(from.getWorld(),top,wide);
            double dy = at.getY()-from.getY();
            if (dy < -.75 || dy > 1.01 || OwnerIntent.horizontalSquared(from,at) > 1.8*1.8
                    || !solid(c,at) || !c.motion.safePath(from,at)
                    || Heat.entering(from,at,c.wolf.getWidth()*.5+.035)
                    || !LowStep.clearance(c,from,at,at.getY(),at.getY()+c.wolf.getHeight()+.31)) return;
            if (Precision.steer(c.wolf,at,speed)) issued = now;
            return;
        }
    }

    private boolean aligned(int i) {
        var a = route.get(i-1).pad();
        var b = route.get(i).pad();
        var d = route.get(i+1).pad();
        return (d.x()-b.x())*(b.x()-a.x()) + (d.z()-b.z())*(b.z()-a.z()) > 0;
    }

    private boolean turns(int i) {
        if (i+1 >= route.size()) return false;
        var a = route.get(i-1).pad();
        var b = route.get(i).pad();
        var d = route.get(i+1).pad();
        return d.x()-b.x() != b.x()-a.x() || d.z()-b.z() != b.z()-a.z();
    }

    private boolean passed(Location from, Location at) {
        if (cursor+1 >= route.size() || route.get(cursor+1).jump()) return false;
        Location to = RouteGround.at(from.getWorld(),route.get(cursor+1).pad(),wide);
        // Takeoff can clear the face before the goal ticks at its base. Compare the new
        // support directly, never an airborne height or a new path command.
        if (Math.abs(from.getY()-at.getY())>.05) {
            return Math.abs(from.getY()-to.getY())<=.05 && from.distanceSquared(to)<.85*.85;
        }
        if (from.distanceSquared(at)>1.4*1.4) return false;
        return from.distanceSquared(to) < at.distanceSquared(to) && (from.getX()-at.getX())*(to.getX()-at.getX())
            + (from.getZ()-at.getZ())*(to.getZ()-at.getZ()) > .01;
    }

    private static boolean solid(Companion c, Location p) {
        return Traversal.loaded(p) && p.getWorld().getWorldBorder().isInside(p)
            && Landing.safeStep(p) && !Heat.touches(p,c.wolf.getWidth()*.5+.035)
            && !c.wolf.collidesAt(p) && Traversal.surface(c,p,.03,.03) != null;
    }

    private static boolean clear(Companion c, Location from, Location at) {
        return from.distanceSquared(at) <= 3.1*3.1 && solid(c,at)
            && Traversal.edge(from,at,c) && c.motion.safePath(from,at)
            && !Heat.entering(from,at,c.wolf.getWidth()*.5+.035);
    }

    // Paper may tick the goal only every other tick. MoveControl consumes an order in one tick.
    // Recheck the same stride once between decisions. Do not repeat a jump or take a new turn here.
    void maintain(Companion c, long now) {
        if (decision+1 != now || route != null && (stride == null || issued+1 != now)
                || !c.wolf.isOnGround() || c.wolf.getPathfinder().hasPath()
                || !eligible(c,fighting) || c.motion.airborne() || c.motion.fall.active() || c.sidestep.leads(now)
                || fighting && c.app.cfg.meleeEntry && c.reflex.leads(now)
                || c.rest.spot != null || c.ownerSneaking()) return;
        var to = fighting ? c.wolf.getTarget() : c.owner();
        if (to == null || !to.isValid() || to.getWorld() != destination.getWorld()
                || c.wolf.getWorld() != destination.getWorld() || !fighting && (c.wolf.getTarget() != null
                || to instanceof Player p && WingLanding.waiting(p,now))
                || destination.distanceSquared(to.getLocation()) > (fighting ? 4 : 12.25)) return;
        // A goal can skip this tick. Do not send one more stride past a target already in reach.
        if (fighting && c.app.cfg.meleeEntry && to instanceof org.bukkit.entity.Mob mob
                && MeleeEntry.melee(mob) && Tactics.touches(c.wolf,mob) && c.wolf.hasLineOfSight(mob)) return;
        Location from = c.wolf.getLocation();
        if (route == null) {
            prepare(c,from,now);
            return;
        }
        double coast = wide ? .13 : .37;
        if (from.distanceSquared(stride) > coast*coast && clear(c,from,stride)) Precision.steer(c.wolf,stride,pace);
    }

    private boolean walk(Companion c, Location from, Location at, double speed, long now) {
        if (!clear(c,from,at)) return release(now,2);
        return steer(c,at,speed,now);
    }

    private boolean steer(Companion c, Location at, double speed, long now) {
        if (!Precision.steer(c.wolf,at,speed)) return release(now,2);
        stride = at;
        pace = speed;
        issued = now;
        if (banks!=null) bankStride=now;
        return true;
    }
}
