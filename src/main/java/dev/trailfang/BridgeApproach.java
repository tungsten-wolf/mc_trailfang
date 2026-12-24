package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;

/** An exposed one-block path has no room for a flank. The leader can use
 * a real opening. A follower leaves it room to brake or back out. */
final class BridgeApproach {
    private BridgeApproach() {}

    private static Location along(Location at,boolean x,double side,double axis){
        return new Location(at.getWorld(),x?axis:side,at.getY(),x?side:axis);
    }

    // Honey is a solid but inset walking surface. Use the open cell
    // above it for inspecting the side drops. Keep physical step heights.
    static double plane(Location a){
        return Math.abs(a.getY()-a.getBlockY()-.9375)<.002 && Traversal.loaded(a) &&
                a.getBlock().getType()==org.bukkit.Material.HONEY_BLOCK?a.getBlockY()+1:a.getY();
    }
    static boolean deck(Companion c,Player p,Location at){
        if(!Traversal.loaded(at))return false;
        var floor=at.getBlock().getRelative(BlockFace.DOWN);
        if(floor.getType()!=org.bukkit.Material.HONEY_BLOCK)return floor(c,p,at);
        var top=Traversal.surface(c,at,.001,.064);
        return top!=null && !Landing.touchesSculk(top) && Perch.guardRoom(c,top) &&
                Stride.dry(c,p,top,null);
    }

    static boolean floor(Companion c,Player p,Location at){
        if(!Traversal.loaded(at) || !at.getWorld().getWorldBorder().isInside(at))return false;
        var foot=at.getBlock().getRelative(BlockFace.DOWN);
        return Traversal.footing(foot) && !Landing.danger(foot.getType()) &&
                !Landing.touchesSculk(at) && !c.hazardAt(at) && Perch.guardRoom(c,at) &&
                Stride.dry(c,p,at,null);
    }

    static boolean open(Location side){
        if(!Traversal.loaded(side))return false;
        var foot=side.getBlock().getRelative(BlockFace.DOWN);
        return side.getBlock().isPassable() && (foot.getType().isAir() ||
                foot.getType()==org.bukkit.Material.WATER);
    }

    // Limit the special case to a continuous strip with drops or walls on both
    // sides. Keep the normal doorway, corner and stair planners.
    private static boolean bridge(Companion c,Player p,Location a,Location b,boolean x,double side){
        int start=x?a.getBlockX():a.getBlockZ(),finish=x?b.getBlockX():b.getBlockZ();
        int step=Integer.compare(finish,start);
        if(step==0)return false;
        int thin=0;
        for(int i=start;;i+=step){
            var at=along(a,x,side,i+.5);
            at.setY(plane(a));
            boolean narrow=file(at,x);
            if(!narrow && i!=start && i!=finish || !deck(c,p,at))return false;
            if(narrow)thin++;
            if(i==finish)break;
        }
        return thin>=2;
    }

    static boolean path(Companion c,Pack.State s,Player p,Location from,Location goal,long now){
        goal.setY(plane(from));
        if(!deck(c,p,goal) || s.survey.rejected(from,goal) || s.survey.trap(from,goal) ||
                s.enemy(p.getUniqueId()).tactics.trapCost(goal,now)>0)return false;
        Location last=from;
        int n=Math.max(1,(int)Math.ceil(from.distance(goal)/2.5));
        for(int i=1;i<=n;i++){
            Location wish=from.clone().add((goal.getX()-from.getX())*i/n,0,(goal.getZ()-from.getZ())*i/n);
            Location end=Traversal.across(c,last,wish);
            if(end==null || end.distanceSquared(wish)>.0004 &&
                    (Math.abs(end.getY()-wish.getY())>.063 || Math.abs(plane(end)-plane(from))>.002))
                return false;
            last=end;
        }
        goal.setY(last.getY());
        return true;
    }

    static boolean narrow(Location a,Location b){
        if(a.getWorld()!=b.getWorld() || Math.abs(plane(a)-plane(b))>.05)return false;
        boolean x=Math.abs(a.getX()-b.getX())>=Math.abs(a.getZ()-b.getZ());
        double side=(x?b.getBlockZ():b.getBlockX())+.5;
        if(Math.abs(side-(x?a.getZ():a.getX()))>1)return false;
        double axis=x?a.getX():a.getZ(),delta=(x?b.getX():b.getZ())-axis;
        var middle=along(a,x,side,axis+Math.clamp(delta*.5,-1.5,1.5));
        middle.setY(plane(a));
        return file(middle,x);
    }

    private static boolean file(Location mid,boolean x){
        var left=mid.clone().add(x?0:1,0,x?1:0);
        var right=mid.clone().add(x?0:-1,0,x?-1:0);
        if(open(left) && open(right))return true;
        // Require two high walls for three cells. A single doorway, post
        // or step must leave the ordinary approach available.
        for(int i=-1;i<=1;i++) {
            if(!wall(left.clone().add(x?i:0,0,x?0:i)) ||
                    !wall(right.clone().add(x?i:0,0,x?0:i)))return false;
        }
        return true;
    }

    private static boolean wall(Location at) {
        return Traversal.loaded(at) && !at.getBlock().isPassable() &&
                !at.getBlock().getRelative(BlockFace.UP).isPassable();
    }

    static Location withdraw(Companion c,Pack.State s,Player p,Location a,Location b,long t,double radius){
        if(!Traversal.loaded(a) || !Traversal.loaded(b) || Math.abs(plane(a)-plane(b))>.05 ||
                c.intercept!=null || c.returningToOwner || t<c.recallUntil || !PursuitPolicy.chasing(c,p)
                || s.survey.trap(a,b) || !Survey.supported(p,b))return null;
        long since=t-s.enemy(p.getUniqueId()).ownerHit;
        if(c.sitHome==null && since>=0 && since<=24)return null;
        boolean x=Math.abs(a.getX()-b.getX())>=Math.abs(a.getZ()-b.getZ());
        double side=(x?b.getBlockZ():b.getBlockX())+.5;
        double axis=x?a.getX():a.getZ(),target=x?b.getX():b.getZ();
        double dir=Math.copySign(1,axis-target);
        if(Math.abs(side-(x?a.getZ():a.getX()))>.76 || Math.abs(axis-target)<.86 ||
                !file(along(a,x,side,axis),x) || !file(along(a,x,side,axis+dir),x))return null;
        double n=Math.min(2.36,radius+1.48-Math.abs(axis-target));
        Location end=along(a,x,side,axis+dir*n);
        Location stop=along(a,x,side,axis+dir*(n+.60));
        return path(c,s,p,a,end,t) && path(c,s,p,end,stop,t) && c.motion.safeCombatPath(a,stop)?end:null;
    }

    static Location choose(Companion c,Pack.State s,Player p,Location a,Location b,
                           Pack.Role role,long t,double bite,double radius,BiteWindow window,boolean ready){
        if(Math.abs(plane(a)-plane(b))>.05 || Math.abs(plane(a)-Math.rint(plane(a)))>.01 ||
                !Traversal.loaded(a) || !Traversal.loaded(b) ||
                c.intercept!=null || c.returningToOwner || c.app.time<c.recallUntil ||
                !PursuitPolicy.chasing(c,p) || s.survey.trap(a,b))return null;
        boolean x=Math.abs(a.getX()-b.getX())>=Math.abs(a.getZ()-b.getZ());
        double side=(x?b.getBlockZ():b.getBlockX())+.5;
        double offset=Math.abs(side-(x?a.getZ():a.getX()));
        if(offset>.5+c.wolf.getWidth()*.5-.015)return null;
        double axis=x?a.getX():a.getZ(),target=x?b.getX():b.getZ();
        double dir=Math.copySign(1,axis-target),d=Math.abs(axis-target);
        if(d<bite-.05 || d>10)return null;
        if(!Survey.supported(p,b) || !bridge(c,p,a,b,x,side))return null;
        // On landing one paw may be on the strip while the centre is
        // still above open air. Recover the middle before turning along it.
        if(offset>.45){
            var centre=along(a,x,side,axis);
            return path(c,s,p,a,centre,t)?centre:null;
        }
        // Evaluate the line at the edge of sword range as well as under
        // the wolf. Peeking out from 4.2 blocks is not a safe opening.
        var entry=along(a,x,side,target+dir*Math.min(d,radius+.48));
        // Patience can run out while the blade still covers the entire file.
        // Only a real opening, a bite we can finish, or no retreat justifies that push.
        boolean aimed = window.aimed(c,s,p,entry,b,role,t,bite);
        // A recent hit from this very opponent means the owner is still
        // taking damage at range. Retain the normal rescue push in that case.
        long sinceOwnerHit = t - s.enemy(p.getUniqueId()).ownerHit;
        boolean rescue = c.sitHome == null && sinceOwnerHit >= 0 && sinceOwnerHit <= 24;
        boolean guarded = aimed && !rescue && !Evasion.consuming(p) && !role.habits.miss(t)
                && Footwork.watched(c,p,entry,radius);
        // Its back is turned. Waiting for the next bite is no reason to leave sword range.
        // A short glance can shorten our wait, never buy a bite on cooldown
        // or make a watched approach across a whole sword length safe.
        boolean brief=role.foresight.brief(t);
        if(ready && brief && d<=bite+.25)guarded=false;
        if(!rescue && c.resolve.presses(t) && (!guarded && (ready || c.resolve.chasing(p.getUniqueId(),t)) || NarrowLane.cornered(c,p,a,b)))return null;
        boolean wait=!ready || guarded || !rescue && (window.aimed(c,s,p,a,b,role,t,bite) || aimed) && c.resolve.holds(c,t);
        boolean leaving=!aimed && Hunt.along(a,b,b.getDirection().setY(0))<-.55*d &&
                c.resolve.showingBack(p.getUniqueId(),a,t);
        double gap=wait?radius+(brief || leaving?.95:1.54):Math.min(1.16,bite-.24);
        // A fleeing opponent may be pulling away between real bites.
        // Keep our current distance instead of opening an even larger gap.
        if(!ready && leaving && !p.isBlocking())gap=Math.min(gap,d);
        int aheadCount=0;
        var self=c.wolf.getUniqueId();
        for(var mate:role.positions){
            if(mate.id().equals(self))continue;
            var m=mate.at();
            if(m.getWorld()!=a.getWorld() || Math.abs(m.getY()-a.getY())>.45 ||
                    Math.abs((x?m.getZ():m.getX())-side)>.79)continue;
            double ahead=((x?m.getX():m.getZ())-target)*dir;
            if(ahead<0 || ahead>d+.04 || Math.abs(ahead-d)<=.04 && self.compareTo(mate.id())<0)continue;
            aheadCount++;
            gap=Math.max(gap,ahead+1.72);
        }
        if(!wait && aheadCount==0){
            var end=along(a,x,side,target+dir*gap);
            if(end.distanceSquared(b)>bite*bite || !Survey.line(c,p,end) ||
                    !path(c,s,p,a,end,t))return null;
        }
        // A partner can be almost touching after a jump or knockback.
        // Wait outside reach instead of walking up behind its hind legs.
        if(aheadCount>0)gap=Math.max(gap,radius+(wait?1.54+1.72*aheadCount:1.36));
        if((wait || aheadCount>0) && Math.abs(gap-d)<.28)gap=d;
        double shift=Math.clamp(gap-d,-2.42,2.42);
        for(int i=0;i<4;i++){
            Location aim=along(a,x,side,axis+dir*shift);
            if(path(c,s,p,a,aim,t)){
                // The rear wolf can be beyond the usual seven-block contact
                // radius even though it is exactly where the file needs it.
                if ((guarded || aheadCount>0) && gap==d && d>radius+.5) c.resolve.inFormation(t);
                return aim;
            }
            if(shift<=0)break;
            shift=i==2?0:shift*.55;
        }
        return null;
    }
}
