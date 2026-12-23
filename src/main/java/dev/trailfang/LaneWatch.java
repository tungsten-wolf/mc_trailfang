package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import java.util.List;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/**
 * A sword can cover the whole entrance even though the wolves on the bank
 * are close together. Keep one in sight, and leave enough room to back up.
 * One instance per opponent and owner. No damage, cooldown or target is shared.
 */
final class LaneWatch {
    private static final double TOGETHER = 6.5;
    private static final int MEMORY = 80;
    // A short descent can hide the crest. Hidden movement never renews this warning.
    private static final int COVER = 12;
    private Location mouth, lastSeen;
    private long closingUntil = -1000;
    private double slowDepth;
    private UUID lookout;
    private boolean alongX,stairs;
    private int stepCount;
    private int side;
    private long observed = -1000;
    private long checked = -1000, lastHit = -1000, replied = -1000;
    private int hits, ready;
    private long lastArrow = -1000, hideUntil = -1000, inspectAt;
    private Location shooter, struckAt;

    /** Reuse the pack census. Only a visible ally on this level can support a rush. */
    void plan(List<Companion> group, Pack.Role role, Player enemy, Location at, Vector front, long now) {
        checked = now;
        ready = 0;
        Companion nearest = null;
        double best = Double.POSITIVE_INFINITY;
        boolean nearCrest = stairs && mouth!=null && now>=observed && now-observed<=COVER && mouth.getWorld()==at.getWorld()
            && Math.abs(mouth.getY()-at.getY())<.1 && mouth.distanceSquared(at)<4
            && (alongX?front.getX():front.getZ())*side>.35;
        boolean x = nearCrest ? alongX : Math.abs(front.getX()) >= Math.abs(front.getZ());
        double facing = x ? front.getX() : front.getZ();
        int dir = facing < 0 ? -1 : 1;
        boolean watching = (nearCrest || Math.abs(facing) >= 0.80) && !enemy.isInWater() && !enemy.isFlying()
            && !Evasion.consuming(enemy) && now - replied > 12;
        boolean downhill = false, visible = false;
        for (int i = 0; i < group.size(); i++) {
            Companion mate = group.get(i);
            Pack.Role.Member member = role.positions.get(i);
            Location here = member.at();
            double d2 = here.distanceSquared(at);
            if (d2 > 100 || Math.abs(here.getY() - at.getY()) > 3.1
                || mate.wolf.isSitting() || mate.wolf.isLeashed() || mate.wolf.isInsideVehicle()
                || mate.restricted || mate.transferring || !mate.wolf.hasLineOfSight(enemy)) continue;
            visible=true;
            if (d2 <= TOGETHER * TOGETHER && Math.abs(here.getY() - at.getY()) <= 1.5) ready++;
            if (!watching || offset(here, at, x, dir) <= 0) continue;
            if (at.getY()-here.getY()>.55) downhill=true;
            // Keep the job while the lookout takes a sideways step.
            double score = d2 - (member.id().equals(lookout) ? 12 : 0);
            if (score < best) {
                best = score;
                nearest = mate;
            }
        }
        // Stepping behind a lip can momentarily hide the player from the
        // whole pack. Keep only the last seen entrance, not a moving target.
        if (!visible && !group.isEmpty() && stairs && mouth!=null && mouth.getWorld()==at.getWorld() &&
                now>=observed && now-observed<=COVER && StairExit.below(mouth,alongX,side))return;
        if (visible && watching && lastSeen!=null && lastSeen.getWorld()==at.getWorld()
                && now>=observed && now-observed<=4 && lastSeen.distanceSquared(at)<4) {
            double motion=offset(at,lastSeen,x,dir);
            if (motion>.025) closingUntil=now+6;
            else if(motion<-.025) closingUntil=-1000;
        } else closingUntil=-1000;
        lastSeen=visible ? at.clone() : null;
        observed=now;
        Location opening = null;
        slowDepth = 0;
        stairs = false;
        if (nearest != null && !PvpTactics.holdingRanged(enemy)) {
            double reach = BiteWindow.reach(enemy);
            NarrowLane.Mouth lane = NarrowLane.mouth(at, x, dir, reach);
            if (lane != null && (lane.slow() || !role.habits.miss(now))) {
                // Look at the place where the sword meets the wolf. A missed swing
                // cannot open a gap long enough to cross an entire sticky bridge.
                double depth = offset(lane.bank(), at, x, dir);
                double trim = dir * Math.max(0, depth - reach);
                Location entry = lane.slow() ? lane.bank().clone().subtract(x?trim:0,0,x?0:trim) : lane.bank();
                if (Footwork.watched(nearest, enemy, entry, reach + 1)) {
                    opening = lane.bank();
                    if (lane.slow()) slowDepth = depth;
                    stairs = depth <= reach+3.5 && StairExit.below(opening,x,dir);
                }
            } else if (lane == null && downhill) {
                var top = NarrowLane.crest(at,x,dir);
                if (top!=null && (Footwork.watched(nearest,enemy,top.clone().add(x?dir:0,-.5,x?0:dir),reach)
                        || Footwork.watched(nearest,enemy,nearest.wolf.getLocation(),reach))) {
                    opening=top;
                    stairs=true;
                }
            }
        }
        if (opening == null || mouth == null || mouth.getWorld() != opening.getWorld()
            || mouth.distanceSquared(opening) > 0.01 || x != alongX || side != dir || now - lastHit > MEMORY) {
            hits = 0;
        }
        mouth = opening;
        stepCount = stairs ? StairExit.depth(mouth,x,dir) : 0;
        alongX = x;
        side = dir;
        lookout = opening == null ? null : nearest.wolf.getUniqueId();
    }

    private static double offset(Location here, Location base, boolean x, int dir) {
        return dir * (x ? here.getX() - base.getX() : here.getZ() - base.getZ());
    }

    boolean together(long now) {
        return now >= checked && now - checked <= 4 && ready >= 2;
    }

    boolean covers(Location here, long now) {
        return mouth != null && now >= checked && now - checked <= 4 && now>=observed && now-observed<=COVER
            && here.getWorld() == mouth.getWorld()
            && (onSteps(here) || Math.abs(here.getY() - mouth.getY()) <= 0.6
                && (offset(here, mouth, alongX, side) >= -0.5 || onStrip(here)));
    }

    boolean onSteps(Location here) {
        if (!stairs || mouth==null || here.getWorld()!=mouth.getWorld()) return false;
        double drop=mouth.getY()-here.getY();
        return drop>.6 && drop<stepCount+.1 && Math.abs(offset(here,mouth,alongX,side)-drop)<.9
            && Math.abs(offset(here,mouth,!alongX,1))<2.81;
    }

    boolean atSteps(Location here,long now) {
        return stairs && covers(here,now) && Math.abs(offset(here,mouth,!alongX,1))<2.81;
    }

    // As the attacker walks over the crest, the sword reaches one tread lower
    // before our next jump could finish. Only a recently seen advance counts.
    boolean closing(Companion c,Player p,Location here,Location at,double reach,long now) {
        if (!stairs || mouth==null || now>closingUntil || Math.abs(at.getY()-mouth.getY())>.1
                || Math.abs(offset(at,mouth,!alongX,1))>.7 || Math.abs(offset(at,mouth,alongX,side))>.95) return false;
        // The sentry has a clear route back. It may hold the second tread
        // until the advancing opponent is actually crossing the bank.
        if (lead(c) && offset(at,mouth,alongX,side)<=.01) return false;
        var next=mouth.clone().add(alongX?side*.65:0,p.getEyeHeight()-1,alongX?0:side*.65);
        return BiteWindow.gap(c,next,here)<reach+.55;
    }

    // A sight line from the back of a tread can clear the lip above.
    // This small shift also shortens the first step out if the opponent advances.
    Location vantage(Companion c,Pack.State s,Player p,Location here,long now) {
        if (!lead(c) || here.getY()!=here.getBlockY() || !onSteps(here)) return null;
        double drop=mouth.getY()-here.getY();
        if (drop!=2) return null;
        double shift=drop+.26-offset(here,mouth,alongX,side);
        if (shift>.86) return null;
        // After an advance has stopped, face the opening from the same tread.
        // Never cross the sword to get there. Bound the entire stride and braking
        // space by their closest possible point to the attacker's eye.
        double across=-offset(here,mouth,!alongX,1);
        if (now>closingUntil && Math.abs(across)>.34 && c.wolf.hasLineOfSight(p)) {
            double back=side*Math.max(0,shift);
            var line=here.clone().add(alongX?back:across,0,alongX?across:back);
            var brake=line.clone().add(alongX?0:Math.copySign(.17,across),0,alongX?Math.copySign(.17,across):0);
            var eye=p.getEyeLocation();
            var near=here.clone();
            near.setX(Math.clamp(eye.getX(),Math.min(here.getX(),brake.getX()),Math.max(here.getX(),brake.getX())));
            near.setZ(Math.clamp(eye.getZ(),Math.min(here.getZ(),brake.getZ()),Math.max(here.getZ(),brake.getZ())));
            if (BiteWindow.gap(c,eye,near)>BiteWindow.reach(p)+.22
                    && AfterRetreat.pad(c,s,p,here,line,now) && AfterRetreat.pad(c,s,p,line,brake,now)
                    && Evasion.crowd(c,line,now)<.5 && Footing.clear(here,line)
                    && Traversal.walk(c,here,line,true)!=null && Traversal.walk(c,line,brake,true)!=null) return line;
        }
        if (shift<.18) return null;
        Location at=here.clone().add(alongX?side*shift:0,0,alongX?0:side*shift);
        Location brake=at.clone().add(alongX?side*.16:0,0,alongX?0:side*.16);
        if (!AfterRetreat.pad(c,s,p,here,at,now) || !AfterRetreat.pad(c,s,p,at,brake,now)
                || Evasion.crowd(c,at,now)>.75 || Traversal.walk(c,here,brake,true)==null) return null;
        return at;
    }

    // Vacate a landing before the next wolf comes down, even if the
    // stair hides the opponent. Only pack positions determine the turn.
    Location makeRoom(Companion c,Pack.State s,Player p,Location here,Pack.Role role,long now) {
        if (!onSteps(here) || here.getY()!=here.getBlockY())return null;
        if (mouth.getY()-here.getY()==1 && !lead(c)) {
            Location lower=StairExit.choose(c,s,p,here,mouth,false,true);
            if (lower!=null)return lower;
        }
        for (var mate : role.positions) {
            double drop=mate.at().getY()-here.getY();
            if (drop<.9 || drop>2.1 || mate.at().getWorld()!=here.getWorld() ||
                    Math.abs(offset(here,mate.at(),alongX,side)-drop)>1.1) continue;
            double delta=offset(here,mate.at(),!alongX,1);
            if (Math.abs(delta)>1.2)continue;
            if (mouth.getY()-here.getY()<=3) {
                Location lower=StairExit.choose(c,s,p,here,mouth,false,true);
                if (lower!=null)return lower;
            }
            int turn=delta<-.04 ? -1 : delta>.04 ? 1 : offset(here,mouth,!alongX,1)<0?-1:1;
            return StairExit.side(c,s,p,here,mouth,alongX,turn,now);
        }
        return null;
    }

    // A single rise can put the wolf directly in bite range. Be ready for
    // an opening, but do not commit to a series of jumps through a sword.
    boolean counter(Companion c,Pack.State s,Player p,Location a,Location b,Pack.Role role,long now){
        if(!onSteps(a) || c.nextAttack>now+4 || p.isBlocking() || a.getY()!=a.getBlockY() ||
                s.evasion.pressured(now) || PvpTactics.aimedHazardBlock(p)!=null ||
                Duel.waitHit(c,p,1,role.positions.size()==1))return false;
        var next=a.toBlockLocation().add(.5-(alongX?side:0),1,.5-(alongX?0:side));
        double bite=Tactics.meleeReach(c.wolf.getWidth(),p.getWidth());
        if(next.distanceSquared(b)>bite*bite || !Traversal.loaded(next))return false;
        double reach=BiteWindow.reach(p);
        if(!role.habits.hitMate(c.wolf.getUniqueId(),now) && !role.habits.miss(now) &&
                (Footwork.watched(c,p,a,reach) || Footwork.watched(c,p,next,reach)))return false;
        if(!AfterRetreat.pad(c,s,p,a,next,now) || !LowStep.overhead(c,a,next,next.getY()) ||
                !Survey.line(c,p,next) || Evasion.crowd(c,next,now)>.5)return false;
        var nav=c.wolf.getPathfinder();
        if(s.goal!=null && s.goal.getWorld()==next.getWorld() && s.goal.distanceSquared(next)<.01 &&
                s.stride.keep(c,s,p,a,nav,null,Stride.Kind.SHOULDER))return true;
        return s.stride.issue(c,s,p,a,nav,null,next,Stride.Kind.SHOULDER,6);
    }

    // When the opponent is deep on a sticky bridge the lookout has room
    // to face the entrance. Stay on the bank with a clear line of retreat.
    boolean lineUp(Companion c,Pack.State s,Player p,Location a,Pathfinder nav,long t,double reach){
        if(slowDepth<reach+2 || a.getY()!=mouth.getY() || Math.abs(offset(a,mouth,alongX,1))>.55)return false;
        var edge=mouth.clone().subtract(alongX?side*.31:0,0,alongX?0:side*.31);
        if(a.distanceSquared(edge)<.0225 && !Hunt.inReach(c,p,a,1.6)){
            c.resolve.watching(t);
            return s.support.guard(c,s,p,a,null,nav,t);
        }
        if(Evasion.crowd(c,edge,t)>1.4 || Hunt.inReach(c,p,edge,1.6) || !AfterRetreat.pad(c,s,p,a,edge,t) ||
                !Footing.clear(a,edge) || Traversal.walk(c,a,edge,true)==null)return false;
        c.resolve.watching(t);
        return s.support.guard(c,s,p,a,edge,nav,t);
    }

    boolean onStrip(Location here) {
        if (mouth == null || slowDepth <= 0 || mouth.getWorld() != here.getWorld()) return false;
        double along = offset(mouth, here, alongX, side);
        return along > 0.5 && along < slowDepth && Math.abs(offset(mouth, here, !alongX, 1)) < 0.8;
    }

    double clearance(double ordinary, boolean lead) {
        return slowDepth > 0 ? Math.max(ordinary, slowDepth + (lead ? 0 : 1.35)) : ordinary;
    }

    void struck(Location wolf, long now) {
        // One swing can hit more than one wolf. Count it only once.
        if (!covers(wolf, now) || now == lastHit || now == replied || wolf.distanceSquared(mouth) > 36) return;
        hits = now - lastHit <= MEMORY ? Math.min(hits + 1, 3) : 1;
        lastHit = now;
    }

    // A group may see a different pack member get hit on the same broken bridge.
    // Hits in a single tick count only once, including a piercing bolt.
    void arrow(Location archer, Location victim, long now) {
        if (now == lastArrow || now == replied || !NarrowLane.brokenDeck(archer, victim)) return;
        boolean repeat = shooter != null && now > lastArrow && now-lastArrow <= 120
            && shooter.getWorld() == archer.getWorld() && shooter.distanceSquared(archer) <= 2.25
            && struckAt.distanceSquared(victim) <= 25;
        shooter = archer.clone();
        struckAt = victim.clone();
        lastArrow = now;
        hideUntil = repeat ? now + 120 : now;
        inspectAt = now + 6;
    }

    boolean seekCover(Location from, Location target, long now) {
        if (shooter == null || now < lastArrow || now >= hideUntil || shooter.getWorld()!=target.getWorld()
            || from.getWorld()!=target.getWorld() || target.distanceSquared(shooter)>2.25
            || from.distanceSquared(struckAt)>81 || from.distanceSquared(target)<12.25
            || from.distanceSquared(target)>196) return false;
        if (now >= inspectAt) {
            inspectAt = now+6;
            if (!NarrowLane.brokenDeck(shooter, struckAt)) {
                shooter = struckAt = null;
                return false;
            }
        }
        // Another route behind the archer is still an attack opportunity.
        double dx = struckAt.getX()-shooter.getX(), dz = struckAt.getZ()-shooter.getZ();
        return (from.getX()-shooter.getX())*dx + (from.getZ()-shooter.getZ())*dz > 0;
    }

    void bite(long now) {
        shooter = struckAt = null;
        replied = now;
        lastSeen = null;
        closingUntil = -1000;
        hits = 0;
        mouth = null;
        lookout = null;
    }

    boolean lead(Companion c) {
        return c.wolf.getUniqueId().equals(lookout);
    }

    boolean losing(long now) {
        return hits >= 2 && now - lastHit <= MEMORY;
    }
}
