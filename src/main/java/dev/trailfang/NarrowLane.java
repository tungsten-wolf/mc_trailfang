package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;

/** A dry surface can be a valid walking path and a poor place to fight.
 * Decide before the next ordinary charge, never during an actual jump. */
final class NarrowLane {
    private NarrowLane(){}

    // A broad inset top still belongs to the floor cell. A fence, tip,
    // vertical hatch or side of a stair must never turn into a deck.
    private static double inset(Block block){
        if(block.isLiquid() || block.getType().isAir() || Landing.danger(block.getType()))return 0;
        var parts=block.getCollisionShape().getBoundingBoxes();
        if(parts.size()!=1)return 0;
        var box=parts.iterator().next();
        double y=box.getMaxY();
        return y>=.5 && y<1 && box.getMinY()==0 &&
                box.getMinX()<=.12 && box.getMaxX()>=.88 &&
                box.getMinZ()<=.12 && box.getMaxZ()>=.88?y:0;
    }

    private static Location center(Location feet){
        var q=feet.toBlockLocation().add(.5,0,.5);
        double dy=feet.getY()-q.getY();
        if(dy>=.499 && Math.abs(dy-inset(feet.getBlock()))<.002)q.add(0,1,0);
        return q;
    }

    private static boolean solid(Block b){
        var m=b.getType();
        return !m.isAir() && !b.isLiquid() && !Landing.danger(m) &&
                (!ShoreApproach.waterBlock(b) || b.getBlockData() instanceof org.bukkit.block.data.type.Leaves) &&
                (Traversal.footing(b) || inset(b)>0);
    }

    // A line of TNT over a drop can be removed instantly from the far
    // bank. Its width is no protection. Ordinary supported TNT is left
    // to the explosion and hazard controllers.
    static boolean fragile(Location at){
        if(!Traversal.loaded(at) || at.getBlockY()<at.getWorld().getMinHeight()+3)return false;
        var floor=at.getBlock().getRelative(BlockFace.DOWN);
        if(floor.getType()!=Material.TNT)return Mechanisms.loose(floor);
        var under=floor.getRelative(BlockFace.DOWN);
        return !solid(under) && !solid(under.getRelative(BlockFace.DOWN));
    }

    // 0 = an exit to the side, 1 = open drop or liquid, 2 = wall.
    private static int side(Location q){
        if(!Traversal.loaded(q))return 0;
        var feet=q.getBlock();
        var floor=feet.getRelative(BlockFace.DOWN);
        if(!feet.isPassable()){
            var above=feet.getRelative(BlockFace.UP);
            if(solid(feet) && above.getType().isAir() && above.getRelative(BlockFace.UP).getType().isAir())
                return 0;
            return 2;
        }
        if(feet.isLiquid())return 1;
        if(solid(floor))return 0;
        // A raised walkway over normal grass still allows a short drop.
        if(floor.getType().isAir() && floor.getY()>q.getWorld().getMinHeight() &&
                solid(floor.getRelative(BlockFace.DOWN)))return 0;
        return floor.getType().isAir() || floor.isLiquid() || Landing.danger(floor.getType())?1:0;
    }

    private static Location shift(Location q,boolean x,double by){
        return q.clone().add(x?by:0,0,x?0:by);
    }

    private static int width(Location q,boolean x){
        int left=side(shift(q,!x,-1));
        if(left==0)return 0;
        int right=side(shift(q,!x,1));
        if(right==0 || !Traversal.loaded(q) || !solid(q.getBlock().getRelative(BlockFace.DOWN)))return 0;
        return Math.min(left,right);
    }

    /** An isolated doorway is safe to walk through, but two wolves cannot
     * spread across it. Check only the short line of an active interception. */
    static boolean singleFile(Location a, Location b) {
        double dx = b.getX() - a.getX(), dz = b.getZ() - a.getZ();
        boolean x = Math.abs(dx) >= Math.abs(dz);
        int steps = Math.max(1, (int) Math.ceil(Math.max(Math.abs(dx), Math.abs(dz))));
        for (int i = 0; i <= steps; i++) {
            double f = (double) i / steps;
            Location cell = a.clone().add(dx * f, (b.getY() - a.getY()) * f, dz * f);
            if (!Traversal.loaded(cell) || width(cell, x) == 2) return true;
        }
        return false;
    }

    // Two consecutive exposed cells or a three-cell walled passage.
    // One doorway or a single post on a normal floor is not a bridge.
    private static boolean thin(Location q,boolean x){
        int type=width(q,x);
        if(type==0)return false;
        int prev=width(shift(q,x,-1),x),next=width(shift(q,x,1),x);
        return type==1 ? prev!=0 || next!=0 : prev!=0 && next!=0;
    }

    /** The same for a wolf that fights in a puddle: the water beside it is room to stand in, not a drop. */
    static boolean unsafe(Companion c,Location at){return c.wades() ? Puddle.narrow(c,at) : unsafe(at);}

    static boolean unsafe(Location at){
        if(!Traversal.loaded(at))return true;
        Location q=center(at);
        return fragile(q) || thin(q,true) || thin(q,false);
    }

    record Mouth(Location bank, boolean slow) {}

    // A player who reaches the very first block of the bank still covers
    // the jump up the last stair. Recheck the bridge and stairs in place.
    static Location crest(Location target,boolean x,int direction){
        if(!Traversal.loaded(target))return null;
        Location q=center(target);
        if(width(q,x)!=0 || !StairExit.below(q,x,direction))return null;
        var back=shift(q,x,-direction);
        if(thin(back,x))return q;
        // The sword still covers the same climb one tread farther down.
        back.add(0,1,0);
        return StairExit.below(back,x,direction) && back.getBlock().getType().isAir()
                && thin(shift(back,x,-direction),x) ? q : null;
    }

    private static boolean slows(Location q) {
        var m = q.getBlock().getRelative(BlockFace.DOWN).getType();
        return m == Material.HONEY_BLOCK || m == Material.SOUL_SAND || m == Material.MUD;
    }

    /** A sword may cover the entrance itself, or the stretch of slow floor just beyond it. */
    static Mouth mouth(Location target, boolean x, int direction, double reach) {
        if (!Traversal.loaded(target)) return null;
        Location q = center(target);
        if (!thin(q, x)) return null;
        boolean slow = slows(q);
        for (int step = 1; step <= (slow ? 9 : Math.min(6, reach + 1.25)); step++) {
            Location next = shift(q, x, direction * step);
            if (!Traversal.loaded(next) || !next.getBlock().isPassable() || next.getBlock().isLiquid()
                || !solid(next.getBlock().getRelative(BlockFace.DOWN)) || fragile(next)) return null;
            if (width(next, x) == 0) return new Mouth(next, slow);
            slow |= slows(next);
        }
        return null;
    }

    private record Post(boolean alongX, int away) {}

    // A thin horizontal bar over air is not room for all four paws. A real
    // one-block step below the lip still leaves an ordinary way to land.
    private static boolean ledge(Location side) {
        if (!Traversal.loaded(side)) return false;
        var feet = side.getBlock();
        var base = feet.getRelative(BlockFace.DOWN);
        return feet.isPassable() && !solid(base) && !base.isLiquid()
            && base.getY()>side.getWorld().getMinHeight() && !solid(base.getRelative(BlockFace.DOWN));
    }

    /** A vertical rod can stop forward motion while the jump carries the wolf sideways. */
    private static Post fencedIn(Location a) {
        if (!Traversal.loaded(a) || a.getBlock().getType()!=Material.END_ROD
            || a.getY()-a.getBlockY()>.015 || !StepAcross.rod(a.getBlock())) return null;
        Location cell = center(a);
        double dx=a.getX()-cell.getX(), dz=a.getZ()-cell.getZ();
        boolean x=Math.abs(dx)>=Math.abs(dz);
        int away=(x?dx:dz)<0 ? -1 : 1;
        return rail(cell,x,away);
    }

    private static Post rail(Location cell, boolean x, int away) {
        if (!ledge(shift(cell,!x,1)) && !ledge(shift(cell,!x,-1))) return null;
        Location beyond=shift(cell,x,-away);
        if (!Traversal.loaded(beyond)) return null;
        if (StepAcross.rod(beyond.getBlock()) || ledge(beyond)) return new Post(x,away);
        return null;
    }

    static boolean exposedPost(Location q,boolean x) {
        return Traversal.loaded(q) && StepAcross.rod(q.getBlock())
            && (ledge(shift(q,!x,-1)) || ledge(shift(q,!x,1)));
    }

    static boolean blockedSides(Location q,boolean x) {
        return ledge(shift(q,!x,1)) && ledge(shift(q,!x,-1));
    }

    static boolean lowObstacle(Block b) {
        return b.getType()==Material.LECTERN || LowStep.point(b);
    }

    // A suspended bar across a narrow crest can trigger an unplanned
    // vanilla jump. Test the transverse shape and both landing margins,
    // not whether the block material happens to be opaque.
    private static boolean crossbar(Location cell, boolean alongX) {
        if(!Traversal.loaded(cell))return false;
        var b=cell.getBlock();
        if(b.getType().isAir() || b.isLiquid())return false;
        for(var box:b.getCollisionShape().getBoundingBoxes()){
            double lo=alongX?box.getMinZ():box.getMinX();
            double hi=alongX?box.getMaxZ():box.getMaxX();
            double depth=alongX?box.getWidthX():box.getWidthZ();
            if(depth>.38 || lo>=.78 || hi<=.22 || box.getMinY()>=.83 || box.getMaxY()<=.21)continue;
            if(blockedSides(cell,alongX) && solid(b.getRelative(BlockFace.DOWN)))return true;
        }
        return false;
    }

    static boolean barred(Location a,Location b) {
        if(a.getWorld()!=b.getWorld() || Math.abs(a.getY()-b.getY())>1.52 || !Traversal.loaded(a))return false;
        double dx=b.getX()-a.getX(),dz=b.getZ()-a.getZ();
        boolean x=Math.abs(dx)>=Math.abs(dz);
        double gap=Math.abs(x?dx:dz);
        if(gap>8.6 || Math.abs(x?dz:dx)>1.36)return false;
        var mid=center(a);
        if(!blockedSides(mid,x))return false;
        int dir=(x?dx:dz)<0?-1:1;
        int count=Math.min(6,Math.abs(x?a.getBlockX()-b.getBlockX():a.getBlockZ()-b.getBlockZ()));
        for(int i=0;i<=count;i++) {
            var cell=shift(mid,x,i*dir);
            if(!Traversal.loaded(cell))return false;
            if(crossbar(cell,x))return true;
            // Do not treat a different ledge beyond a usable shoulder
            // or a change of level as part of our current one-block line.
            if(i>0 && (!blockedSides(cell,x) || !solid(cell.getBlock().getRelative(BlockFace.DOWN))))
                return false;
        }
        return false;
    }

    static boolean guardBar(Companion c,Pack.State s,Player p,Location a,Location b,Pathfinder nav,long t) {
        if(!c.wolf.isOnGround() || !barred(a,b) || c.hazardAt(a) || !Perch.guardRoom(c,a) ||
                !AfterRetreat.ready(c,s,p,a,t,p.getUniqueId().equals(c.focus)))return false;
        boolean x=Math.abs(b.getX()-a.getX())>=Math.abs(b.getZ()-a.getZ());
        double dir=Math.copySign(1,x?a.getX()-b.getX():a.getZ()-b.getZ());
        double reach=BiteWindow.reach(p);
        var exit=OwnerIntent.horizontalSquared(a,b)>(reach+1.56)*(reach+1.56)
                ? null : out(c,s,p,a,b,x,dir,true,t,reach,reach+1.82);
        return s.support.guard(c,s,p,a,exit,nav,t);
    }

    private static boolean unplanned(Companion c,Player p,Location a) {
        if (!Traversal.loaded(a) || a.getY()-a.getBlockY()>.5)return false;
        var b=p.getLocation();
        boolean x=Math.abs(b.getX()-a.getX())>=Math.abs(b.getZ()-a.getZ());
        int dir=(x?b.getX()-a.getX():b.getZ()-a.getZ())>=0?1:-1;
        var v=c.wolf.getVelocity();
        if((x?v.getX():v.getZ())*dir<-.04)return false;
        Location q=center(a);
        for(int i=0;i<2;i++,q=shift(q,x,dir)){
            if(!Traversal.loaded(q))break;
            var block=q.getBlock();
            if(StepAcross.rod(block)){
                if(!exposedPost(q,x))continue;
                var state=Pack.data.get(c);
                return state==null || !state.footstep.crossing.prepared(c,a,state.goal);
            }
            // Paper can initiate a jump of its own after a route was
            // rejected. Do not jump sideways off a one-wide approach.
            if(lowObstacle(block) && blockedSides(q,x) && StepAcross.ahead(c,a,x,dir))
                return StepAcross.early(c,p,a,shift(q,x,dir)) || !new StepAcross().plan(c,a,b,false);
        }
        return false;
    }

    // Only a pursuit jump. Water, rescue, following an owner and a verified
    // isolated obstacle with a real landing keep the ordinary movement.
    private static boolean leavingSteps(Companion c,Player p,Location at) {
        var s=Pack.data.get(c);
        return s!=null && s.support.guarding(s,p,at,c.app.time) && Pack.role(p,c.ownerId).lane.atSteps(at,c.app.time);
    }

    static boolean unsafeJump(Companion c) {
        var w=c.wolf;
        return w.getTarget() instanceof Player p && !w.isInWater() && !w.isInLava()
            && w.getFireTicks()<=0 && !w.isLeashed() && !w.isInsideVehicle() && !w.isSitting()
            && !c.diving.active && !c.emergencyRescue && c.kite==null && c.intercept==null && c.escape==null
            && !c.retreating && !c.returningHome && !c.returningToOwner && c.app.time>=c.recallUntil
            && PursuitPolicy.chasing(c,p) && (leavingSteps(c,p,w.getLocation()) ||
                    fencedIn(w.getLocation())!=null || barred(w.getLocation(),p.getLocation()) ||
                    unplanned(c,p,w.getLocation()));
    }

    static boolean backFromPost(Companion c, Pack.State s, Player p, Location a, Pathfinder nav, long now) {
        if (!c.wolf.isOnGround() || !Traversal.loaded(a) || a.getY()-a.getBlockY()>.015) return false;
        Location enemy=p.getLocation();
        Post post=fencedIn(a);
        boolean before=post==null;
        if (before) {
            double dx=enemy.getX()-a.getX(), dz=enemy.getZ()-a.getZ();
            boolean x=Math.abs(dx)>=Math.abs(dz);
            if (Math.abs(x?dz:dx)>.82 || Math.abs(enemy.getY()-a.getY())>1) return false;
            int away=(x?dx:dz)<0 ? 1 : -1;
            Location next=shift(a,x,-away);
            if (!Traversal.loaded(next) || !StepAcross.rod(next.getBlock())) return false;
            post=rail(center(next),x,away);
        }
        if (post==null || !AfterRetreat.ready(c,s,p,a,now,p.getUniqueId().equals(c.focus))
            || c.hazardAt(a) || GuardDuty.webbed(a,c.wolf.getWidth()*.5)
            || s.survey.trap(a,a) || !Perch.guardRoom(c,a)) return false;
        if (post.away()*(post.alongX()?enemy.getX()-a.getX():enemy.getZ()-a.getZ())>.15) return false;
        double reach=BiteWindow.reach(p);
        Location exit=before && OwnerIntent.horizontalSquared(a,enemy)>(reach+1.6)*(reach+1.6) ? null
            : out(c,s,p,a,enemy,post.alongX(),post.away(),true,now,reach,reach+1.82);
        return s.support.guard(c,s,p,a,exit,nav,now);
    }

    // Two consecutive unsupported cells on an exposed one-wide approach.
    // A single seam, a broad floor and a side path all leave a way forward.
    static boolean brokenDeck(Location archer, Location from) {
        if (archer.getWorld() != from.getWorld() || !Traversal.loaded(archer) || !Traversal.loaded(from)
            || Math.abs(from.getY()-archer.getY())>1.25) return false;
        double dx=from.getX()-archer.getX(), dz=from.getZ()-archer.getZ();
        boolean x=Math.abs(dx)>=Math.abs(dz);
        double along=x?dx:dz;
        if (Math.abs(x?dz:dx)>1.35 || Math.abs(along)<3.5 || Math.abs(along)>12) return false;
        Location at=center(archer);
        int holes=0;
        for (int i=1;i<Math.abs(along);i++) {
            Location q=shift(at,x,Math.copySign(i,along));
            if (!Traversal.loaded(q) || side(shift(q,!x,-1))!=1 || side(shift(q,!x,1))!=1) return false;
            var floor=q.getBlock().getRelative(BlockFace.DOWN);
            if (floor.isLiquid() || !q.getBlock().isPassable()) return false;
            boolean stepDown=floor.getType().isAir() && floor.getY()>archer.getWorld().getMinHeight()
                && solid(floor.getRelative(BlockFace.DOWN));
            holes=solid(floor) || stepDown ? 0 : holes+1;
            if (holes==2) return true;
        }
        return false;
    }

    /** Keep the bank open. On slow ground back out while still outside bite range. */
    static boolean screen(Companion c, Pack.State s, Player p, Location a, Pathfinder nav, long t) {
        Pack.Role role = Pack.role(p, c.ownerId);
        LaneWatch lane = role.lane;
        if (!lane.covers(a,t) || !AfterRetreat.laneReady(c,s,p,a,t)
            || PursuitPolicy.ranged(p,c) || !Perch.guardRoom(c,a) || c.hazardAt(a)
            || GuardDuty.webbed(a,c.wolf.getWidth()*.5) || s.survey.trap(a,a)
            || !Traversal.loaded(a)) return false;
        if(!Evasion.visible(c,p)) {
            // Move only relative to the last observed lip and the rest of the pack.
            if (!lane.onSteps(a)) return false;
            Location clear = lane.makeRoom(c,s,p,a,role,t);
            if (clear==null) clear=lane.vantage(c,s,p,a,t);
            return (clear!=null || Traversal.surface(c,a,.02,.02)!=null || StairExit.onLip(c,a)) &&
                    s.support.guard(c,s,p,a,clear,nav,t);
        }
        Location b = p.getLocation();
        double gap = Math.sqrt(OwnerIntent.horizontalSquared(a,b));
        double reach = BiteWindow.reach(p);
        boolean lead = lane.lead(c);
        boolean back = !lead && lane.losing(t);
        boolean strip = lane.onStrip(a);
        boolean steps=lane.atSteps(a,t);
        double keep = lane.clearance(reach + (lead ? (steps?2:1.25) : back ? 4.75 : 2.3),lead);
        if ((!steps && gap > Math.max(reach + (lead ? 2.8 : 5.0),keep+1.25)) || a.distance(b) <= Tactics.meleeReach(c.wolf,p)
            || !Stride.inside(c,p,b) || role.watch.warning(c,p,b,role,t,false) != null) return false;
        boolean x = Math.abs(b.getX()-a.getX()) >= Math.abs(b.getZ()-a.getZ());
        double dir = Math.copySign(1,x ? a.getX()-b.getX() : a.getZ()-b.getZ());
        boolean supported = Traversal.surface(c,a,.02,.02,true,true)!=null;
        if (lane.onSteps(a)) {
            if(supported && lane.counter(c,s,p,a,b,role,t))return true;
            double room = BiteWindow.gap(c,p.getEyeLocation(),a) - reach;
            // Leave space for the descending lookout before the sword reaches the upper tread.
            double drop = b.getY()-a.getY();
            boolean withdraw = drop < 1.5 && (!lead || room < 2.25)
                    || drop < 2.5 && (room < (lead?.16:.28) || lane.closing(c,p,a,b,reach,t));
            Location down = withdraw || !supported ? StairExit.choose(c,s,p,a,b,false) : null;
            if (down==null) down=lane.makeRoom(c,s,p,a,role,t);
            if (down==null && !withdraw) down=lane.vantage(c,s,p,a,t);
            if (!supported && down==null && !StairExit.onLip(c,a)) return false;
            c.resolve.watching(t);
            return s.support.guard(c,s,p,a,down,nav,t);
        }
        boolean vacate = steps && !strip && (!lead || gap < keep+.55 || !supported);
        if (!vacate && lead && steps && supported && !strip && lane.lineUp(c,s,p,a,nav,t,reach))return true;
        Location exit = vacate ? StairExit.choose(c,s,p,a,b,false) : null;
        if (exit == null && supported && gap < keep) exit = out(c,s,p,a,b,x,dir,strip,t,reach,keep);
        if (exit == null && !vacate && !strip && gap < keep) exit = StairExit.choose(c,s,p,a,b,false);
        if (!supported && exit == null && !(steps && StairExit.onLip(c,a))) return false;
        c.resolve.watching(t);
        if (exit == null && !strip && !steps && gap >= keep && s.support.move(c,s,p,a,b,nav,t,reach,back)) return true;
        return s.support.guard(c,s,p,a,exit,nav,t);
    }

    /** In sword reach on a narrow way, with no step back but an open step forward. */
    static boolean cornered(Companion c, Player p, Location a, Location b) {
        double d=a.distance(b);
        if(d<.9 || d>BiteWindow.reach(p)+.6 || p.isBlocking() || PursuitPolicy.ranged(p,c)
            || Math.abs(a.getY()-b.getY())>.6 || !c.wolf.isOnGround() || c.motion.airborne() || !unsafe(a)) return false;
        var step=b.clone().subtract(a).multiply(.8/d);
        step.setY(0);
        var on=a.clone().add(step);
        return Traversal.walk(c,a,a.clone().subtract(step),true)==null
            && Traversal.walk(c,a,on,true)!=null && c.motion.safeCombatPath(a,on);
    }

    /** Runs straight after an enemy on a way with no room to flank it.
     * Aiming beside its hip there means a goal it has already left, and a short stop at every goal.
     * An enemy that looks back, even for a moment, gets the usual careful approach. */
    static boolean runDown(Companion c, Pack.State s, Player p, Location a, Location b, Pathfinder nav,
                           double fore, double bite, long now) {
        double d=a.distance(b);
        if(d<=bite || d>14 || fore>=-.35*d || Math.abs(a.getY()-b.getY())>=1.1
            || p.isBlocking() || PursuitPolicy.ranged(p,c) || !c.wolf.isOnGround() || c.motion.airborne()
            || !c.resolve.chasing(p.getUniqueId(),now) || !unsafe(b) || !unsafe(a)
            || s.survey.trap(a,b) || s.enemy(p.getUniqueId()).tactics.trapCost(b,now)>0) return false;
        // A navigation path straight at the enemy can start a sideways jump
        // during a turn. Leave a raised obstacle on a narrow deck to StepAcross.
        boolean x=Math.abs(b.getX()-a.getX())>=Math.abs(b.getZ()-a.getZ());
        int dir=(x?b.getX()-a.getX():b.getZ()-a.getZ())>=0?1:-1;
        var cell=a.toBlockLocation().add(.5,0,.5);
        for(int i=0;i<2;i++,cell=shift(cell,x,dir)){
            if(!Traversal.loaded(cell))return false;
            if((lowObstacle(cell.getBlock()) || StepAcross.rod(cell.getBlock())) && blockedSides(cell,x))return false;
        }
        return straight(c,s,b,nav,now);
    }

    /** One path to where the enemy is now, renewed as it moves.
     * A real path, not steering. Goals run every other tick, and steering alone halves the speed. */
    static boolean straight(Companion c, Pack.State s, Location b, Pathfinder nav, long now) {
        if(s.chased==null || s.goal!=s.chased || !nav.hasPath() || s.chased.getWorld()!=b.getWorld() || s.chased.distanceSquared(b)>.36
            || !Routes.continuePath(c,s,nav,now,null)) {
            if(!c.app.reservePath()) return false;
            var route=NavRange.find(c,nav,b);
            // Beside water the search gives up early even on a straight way. The short steps still work there.
            if(!Routes.usable(c,route,b,true)
                || !nav.moveTo(route,c.app.cfg.chaseSpeed)) return false;
            s.stride.reset();
            s.goal=s.chased=b.clone();
            s.validateAt=now+1;
        }
        s.precision.fine.clearGuide();
        s.next=0;
        s.controlling=true;
        s.avoiding=s.flank=false;
        return true;
    }

    /** The middle of the narrow way whose edge the wolf hangs on after a hit. Null when it stands well.
     * No route starts beside the way, so it would stay there for as long as the enemy keeps away. */
    static Location middle(Companion c,Location a){
        if(!Traversal.loaded(a) || solid(a.getBlock().getRelative(BlockFace.DOWN)))return null;
        double half=c.wolf.getWidth()*.5,best=half;
        Location deck=null;
        for(boolean x:new boolean[]{true,false}){
            double at=x?a.getX():a.getZ(),in=at-Math.floor(at);
            for(int side:new int[]{-1,1}){
                double gap=side<0?in:1-in;
                if(gap>=best)continue;
                var q=shift(center(a),x,side);
                if(!Traversal.loaded(q) || !q.getBlock().isPassable() || q.getBlock().isLiquid() || !thin(q,!x))continue;
                best=gap;
                deck=a.clone();
                if(x)deck.setX(q.getX());else deck.setZ(q.getZ());
            }
        }
        return deck;
    }

    // Check only the cells on the intended line. This also works on the
    // last stair just before an exposed platform. Never load a new chunk.
    private static boolean ahead(Location a,Location b,boolean x){
        double dx=b.getX()-a.getX(),dz=b.getZ()-a.getZ(),len=Math.hypot(dx,dz);
        if(len<.9)return false;
        int y=(int)Math.round(b.getY());
        for(int i=0;i<=4;i++){
            double part=Math.min(1,(i+.35)/len);
            var at=new Location(a.getWorld(),a.getX()+dx*part,y,a.getZ()+dz*part);
            if(!Traversal.loaded(at))break;
            if(fragile(at) || thin(at,x))return true;
            if(part==1)break;
        }
        return false;
    }

    private static Location out(Companion c,Pack.State s,Player p,Location a,Location b,
                                boolean x,double dir,boolean on,long t,double reach,double clearance){
        double d=Math.sqrt(OwnerIntent.horizontalSquared(a,b));
        double centre=(x?a.getBlockZ():a.getBlockX())+.5;
        double offset=centre-(x?a.getZ():a.getX());
        if(!on && d>clearance || on && d>reach+6.5 && Math.abs(offset)<.16 &&
                thin(shift(a,x,dir*2.25),x) && thin(shift(a,x,dir*3.25),x))return null;
        double length=on?2.26:Math.clamp(clearance+.28-d,.4,2.26);
        var role=Pack.role(p,c.ownerId);
        if(on){
            // Preserve the order. A rear wolf makes room first.
            for(var mate:role.positions){
                if(mate.id().equals(c.wolf.getUniqueId()))continue;
                var loc=mate.at();
                if(loc.getWorld()!=a.getWorld() || Math.abs(loc.getY()-a.getY())>1.1 ||
                        Math.abs((x?loc.getZ():loc.getX())-centre)>.83)continue;
                double rear=dir*(x?loc.getX()-a.getX():loc.getZ()-a.getZ());
                if(rear>0 || rear==0 && mate.id().compareTo(c.wolf.getUniqueId())>0)
                    length=Math.min(length,Math.max(0,rear-1.55));
                else length=Math.max(length,Math.min(2.86,1.58+Math.max(0,1.55+rear)));
            }
        }
        if(on && length<.18 && d<reach+1.52)length=Math.min(1.35,reach+1.55-d);
        if(length<.18 && Math.abs(offset)<.16)return null;
        for(double part:new double[]{1,.65,.35,0}){
            var wish=shift(a,x,dir*length*part);
            if(on)wish=shift(wish,!x,offset);
            if(wish.distanceSquared(a)<.018 || !Traversal.loaded(wish))continue;
            Location goal=Traversal.across(c,a,wish);
            if(goal==null || Math.abs(goal.getY()-a.getY())>.60 ||
                    OwnerIntent.horizontalSquared(goal,b)+.15<d*d ||
                    !AfterRetreat.pad(c,s,p,a,goal,t) || !fragile(a) && fragile(goal))continue;
            // Brake on an actual surface, including when at the end of a bridge.
            var extra=shift(goal,x,part==0?0:dir*.58);
            if(!AfterRetreat.pad(c,s,p,goal,extra,t) ||
                    Traversal.across(c,goal,extra)==null || !fragile(a) && fragile(extra))continue;
            return goal;
        }
        return null;
    }

    static boolean avoid(Companion c,Pack.State s,Player p,Location a,Pathfinder nav,long t){
        var b=p.getLocation();
        if(!Precision.controlled(c.wolf) || p.isInWater() || a.getWorld()!=b.getWorld() ||
                Math.abs(a.getY()-b.getY())>1.36 ||
                !Traversal.loaded(a) || !Traversal.loaded(b))return false;
        double f=OwnerIntent.horizontalSquared(a,b);
        double bite=Tactics.meleeReach(c.wolf,p);
        if(f>196 || a.distanceSquared(b)<=bite*bite || f<.81)return false;
        boolean x=Math.abs(b.getX()-a.getX())>=Math.abs(b.getZ()-a.getZ());
        double dir=Math.copySign(1,x?a.getX()-b.getX():a.getZ()-b.getZ());
        var mid=center(a);
        boolean on=fragile(mid) || thin(mid,x);
        var deck=b;
        if(Math.abs(a.getY()-b.getY())>.08 && !Survey.supported(p,b)){
            deck=b.clone();deck.setY(mid.getY());
        }
        if(!on && !ahead(a,deck,x) && !unsafe(deck))return false;
        if(!AfterRetreat.ready(c,s,p,a,t) || !Stride.inside(c,p,b) || !Perch.guardRoom(c,a) ||
                c.hazardAt(a) || GuardDuty.webbed(a,c.wolf.getWidth()*.5) ||
                !solid(mid.getBlock().getRelative(BlockFace.DOWN)) || s.survey.trap(a,a) ||
                Traversal.surface(c,a,.02,.02,true,true)==null)return false;
        var role=Pack.role(p,c.ownerId);
        if(role.watch.warning(c,p,b,role,t,false)!=null)return false;
        if(!c.resolve.holds(c,t))return false;
        double reach=BiteWindow.reach(p);
        Location exit=out(c,s,p,a,b,x,dir,on,t,reach,reach+1.82);
        if(exit==null && !on)exit=StairExit.choose(c,s,p,a,b,false);
        if(exit==null && !on && s.support.move(c,s,p,a,b,nav,t,reach,false))return true;
        return s.support.guard(c,s,p,a,exit,nav,t);
    }
}
