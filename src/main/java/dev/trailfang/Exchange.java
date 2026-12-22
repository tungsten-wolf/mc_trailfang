package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import java.util.UUID;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import static dev.trailfang.Stride.Kind;

/** Short, grounded footwork after the bite check, rush and pack orders. */
final class Exchange {
    private Exchange() {}

    // A sweep tests the inflated primary victim box, not a horizontal
    // circle. Extra approach space is separate from the contact limit.
    static boolean close(Location a,Location b,double width,double height,double peerHeight) {
        return a.getWorld()==b.getWorld() && Math.abs(a.getX()-b.getX())<width &&
                Math.abs(a.getZ()-b.getZ())<width && a.getY()<b.getY()+peerHeight+.25 &&
                b.getY()<a.getY()+height+.25;
    }

    // A safe diagonal must clear at least one axis. Test both the
    // requested point and Paper's rounded endpoint against the same body.
    record Gap(Location peer,double limit) {
        boolean clear(Location to) {
            return to!=null && to.getWorld()==peer.getWorld() && (Math.abs(to.getX()-peer.getX())>=limit ||
                    Math.abs(to.getZ()-peer.getZ())>=limit);
        }
    }

    static boolean move(Companion c,Pack.State s,Player p,Location from,Pathfinder nav,long t,Location hazard) {
        if(hazard!=null || p.isInWater() || c.wolf.isInWater() || c.restricted ||
                c.escape!=null || c.retreating || !p.getUniqueId().equals(s.foe))return false;
        Location at=p.getLocation();
        double d=from.distance(at);
        if(d<.18 || d>5.2 || Math.abs(from.getY()-at.getY())>1.1 || Evasion.consuming(p))return false;
        String weapon=p.getInventory().getItemInMainHand().getType().name();
        boolean sword=weapon.endsWith("_SWORD");
        if(!sword && !weapon.endsWith("_AXE"))return false;
        Pack.Role role=Pack.role(p,c.ownerId);
        UUID id=c.wolf.getUniqueId();
        if(role.checked!=t || role.pincer.assigned(id,t) || role.positions.isEmpty() || Hunt.index(role,id)<0 ||
                !Evasion.threat(c,p,from) || !Evasion.visible(c,p) || c.wolf.getTarget()!=p ||
                !CombatRules.pvpAllowed(c.wolf.getWorld()))return false;
        Vector line=from.toVector().subtract(at.toVector()).setY(0);
        if(line.lengthSquared()<.01)return false;
        line.normalize();
        Vector view=at.getDirection().setY(0);
        if(view.lengthSquared()<.001)return false;
        view.normalize();
        double facing=line.dot(view);
        double bite=Tactics.meleeReach(c.wolf.getWidth(),p.getWidth());
        // While a shield is up, allow only a closing step around a
        // nearby ally. Never displace a shield biter or its partner.
        if(p.isBlocking() && (d<=bite+.20 || id.equals(role.pincer.press) ||
                id.equals(role.pincer.around)))return false;
        Pack.History h=s.enemy(p.getUniqueId());
        if(!p.isBlocking() && role.positions.size()==1 && h.pushed==h.direct && t>h.pushed && t-h.pushed<23 &&
                h.ownBite<h.pushed && facing>.52 && d>bite &&
                counter(c,s,h,p,from,at,nav,t,line,view,d,bite,sword,role.habits))return true;
        if(!sword || facing<-.25)return false;
        if(d<=bite && c.nextAttack<=t+2 && (p.getNoDamageTicks()<=p.getMaximumNoDamageTicks()/2+2 ||
                !Duel.waitHit(c,p,facing,role.positions.size()==1)))return false;
        return separate(c,s,p,from,at,role,nav,t,line,view,d,bite);
    }

    private static boolean counter(Companion c,Pack.State s,Pack.History h,Player p,Location from,Location at,
                                   Pathfinder nav,long t,Vector line,Vector view,double d,double bite,boolean sword,Habits habits) {
        long age=t-h.pushed;
        double reach=PvpManeuvers.reach(p);
        if(reach>5 || reach<1)return false;
        // A visibly rising shield gives a brief opening before it blocks.
        boolean opening=habits.miss(t) || p.hasActiveItem() &&
                p.getActiveItem().getType()==org.bukkit.Material.SHIELD;
        // A long flight can use up most of a sword swing. When the first
        // decision is already near the edge, let normal aim evasion and
        // pursuit choose the approach. Do not re-trigger on the way back.
        if(h.turn==0 && age>=8 && d>=reach-.28 && !opening) {
            h.pushed=-9999;
            return false;
        }
        if(d>reach+1.66)return false;
        if(h.turn==0) {
            // Record the first grounded choice only. A short knockback
            // must not turn into a late landing while we are stepping out.
            h.lateLanding=age>=8;
            double lateral=Hunt.across(from,at,view);
            h.turn=Math.abs(lateral)>.22?(lateral>0?1:-1):s.side;
            // Do not pull a pursuing sword into the owner's path.
            Player owner=c.owner();
            if(sword && owner!=null && owner.getWorld()==from.getWorld()) {
                Location other=owner.getLocation();
                double offset=Hunt.across(other,at,line);
                if(other.distanceSquared(from)<10 && Math.abs(offset)>.22)
                    h.turn=offset>0?-1:1;
            }
        }
        // Estimate the next swing from the witnessed blow alone. If a
        // counterbite is available first, cut inside the near shoulder.
        double speed=.245*Vitals.of(c).speed;
        double eta=Math.max(c.nextAttack-t,(d-bite)/speed+1);
        long remaining=(sword?10:16)-age;
        // If a late landing leaves no time to get out of reach, stay
        // on the closer shoulder when the next bite is nearly ready.
        boolean inside=h.lateLanding && d<reach-.28 && remaining<(reach+.18-d)/speed &&
                c.nextAttack<=t+Math.ceil((d-bite)/speed)+2;
        // Repeatedly backing straight into the same sword loses the next
        // exchange. Once grounded, keep some of the outward motion and
        // leave the aim line. Do not defer a bite or an actual opening.
        double brace=h.brace(t);
        boolean weak=c.sitHome!=null && !c.bag.hasFood() &&
                c.wolf.getHealth()<=c.maxHP()*c.app.cfg.retreat;
        if(!opening && !inside && eta>remaining && (h.chain>=2 || weak) && d>bite+.25 && d<reach+1.15 &&
                age<=15) {
            if(s.stride.keep(c,s,p,from,nav,null,Kind.BREAK))return true;
            int first=h.turn;
            for(int side:new int[]{first,-first}){
                Location wish=Hunt.position(at,line,Math.max(reach+.85-.44*brace,d+.75-.54*brace),side*(weak?1.95:1.48));
                Location out=Hunt.ground(c,p,from,wish,null);
                if(out==null || !Perch.guardRoom(c,out) || !Bank.land(from,out) ||
                        ShoreApproach.near(out) || h.tactics.trapCost(out,t)>0)continue;
                if(s.stride.issue(c,s,p,from,nav,null,out,Kind.BREAK,weak?6:4)) {
                    h.turn=side;
                    return true;
                }
            }
        }
        boolean pass=inside || eta<=remaining || d<bite+.32 || age>=14 || opening;
        if(!pass && d>reach+.65 && age>9 && !Hunt.inReach(c,p,from,.45))return false;
        if(!pass) {
            if(s.stride.keep(c,s,p,from,nav,null,Kind.BREAK))return true;
            double fore=Math.max(d+.23-.18*brace,reach+.61-.29*brace);
            if(d>reach+.62)fore=reach+.49-.19*brace;
            for(int side:new int[]{h.turn,-h.turn}) {
                Location wish=Hunt.position(at,line,fore,side*1.65);
                Location goal=Hunt.ground(c,p,from,wish,null);
                if(s.stride.issue(c,s,p,from,nav,null,goal,Kind.BREAK,3)) {
                    h.turn=side;
                    return true;
                }
            }
        }
        if(d>bite+2.15)return false;
        if(s.stride.keep(c,s,p,from,nav,null,Kind.SLIP))return true;
        // Cut across consistent lateral steps. A late return has a
        // tighter line so the first bite is still in reach.
        Vector drift=s.duel.lead(line,d);
        double along=age>=13?-.14:-.48;
        for(int side:new int[]{h.turn,-h.turn}) {
            Location wish=Hunt.position(at,line,along,side*(age>=13?.36:.75));
            if(drift!=null)wish.add(drift);
            Location goal=Hunt.ground(c,p,from,wish,null);
            if(goal!=null && goal.distanceSquared(at)<=bite*bite &&
                    s.stride.issue(c,s,p,from,nav,null,goal,Kind.SLIP,3)) {
                h.turn=side;return true;
            }
        }
        return false;
    }

    private static boolean separate(Companion c,Pack.State s,Player p,Location from,Location at,
                                    Pack.Role role,Pathfinder nav,long t,Vector line,Vector view,double d,double bite) {
        UUID self=c.wolf.getUniqueId();
        double width=c.wolf.getWidth(),height=c.wolf.getHeight();
        Location peer=null;
        double nearest=Double.POSITIVE_INFINITY,limit=0;
        Player owner=c.owner();
        Gap protect=nearOwner(c,owner,at);
        if(protect!=null && (!p.isBlocking() || protect.peer().distanceSquared(at)<9) &&
                close(from,protect.peer(),protect.limit()+.74,height,owner.getBoundingBox().getHeight())) {
            peer=protect.peer();nearest=from.distanceSquared(peer);
            limit=protect.limit();
        }
        // The nearest ready biter keeps its line. Each additional wolf
        // fans out before cutting back toward a free shoulder.
        boolean opening=role.habits.miss(t);
        double eta=d+.24*Math.clamp(c.nextAttack-t,0,8);
        for(var m:role.positions) {
            if(self.equals(m.id()))continue;
            Location pos=m.at();
            double range=pos.distanceSquared(at);
            if(range>24 || p.isBlocking() && range>6.25)continue;
            Companion mate=c.app.pets.get(m.id());
            // A witnessed direct blow gives a ready packmate a short
            // approach. Assigned rescue lanes have already taken priority.
            if(mate!=null && !opening && d<=3.75 && c.nextAttack<=t+4) {
                Pack.State state=Pack.data.get(mate);
                Pack.History recent=state==null?null:state.enemies.get(p.getUniqueId());
                if(recent!=null && t>=recent.direct && t-recent.direct<8)opening=true;
            }
            if(mate==null || !close(from,pos,1.97+.5*(width+mate.wolf.getWidth()),height,mate.wolf.getHeight()))
                continue;
            double other=Math.sqrt(range)+.24*Math.clamp(mate.nextAttack-t,0,8);
            if(eta<other || eta==other && self.compareTo(m.id())<0)continue;
            double gap=from.distanceSquared(pos);
            if(gap<nearest) {
                peer=pos;nearest=gap;
                limit=1.0+(width+mate.wolf.getWidth())*.5;
            }
        }
        if(peer==null)return false;
        Gap gap=new Gap(peer,limit);
        double across=Hunt.across(peer,at,line);
        int side=Math.abs(across)>.18?(across>0?-1:1):Hunt.side(c,s,role,from,at,view);

        // End on a biteable shoulder or leave the reach band entirely.
        // Use a short, clear first leg so a wall hands control back to Hunt.
        double reach=PvpManeuvers.reach(p);
        if(reach>5 || reach<1)return false;
        boolean closeIn=opening && d<=3.75 && c.nextAttack<=t+4;
        boolean fan=!p.isBlocking() && !closeIn && d>2.48 && (d>=reach-.18 || c.nextAttack>t+4);
        if(fan) {
            if(gap.clear(s.goal) && s.stride.keep(c,s,p,from,nav,null,Kind.FAN))return true;
            double along=d>reach+.72?Math.max(reach-.15,d-.64):Math.max(d+.12,reach-.15);
            double tangent=Math.clamp(Math.sqrt(Math.max(0,(reach+.92)*(reach+.92)-along*along)),1.85,2.74);
            Location wish=Hunt.position(at,line,along,side*tangent);
            if(step(c,s,p,from,gap,nav,wish,Kind.FAN))return true;
        }
        if(d>3.08)return false;
        if(gap.clear(s.goal) && s.stride.keep(c,s,p,from,nav,null,Kind.SPLIT))return true;
        Location first=null,second=null,third=null;
        double best=Double.MAX_VALUE,next=Double.MAX_VALUE;
        for(double angle:new double[]{-.54,.26,.75}) {
            double widthOut=Math.sqrt(Math.max(.01,(bite-.12)*(bite-.12)-angle*angle));
            Location wish=Hunt.position(at,line,angle,side*widthOut);
            if(!gap.clear(wish))continue;
            double cost=crossing(c,role,from,wish,protect)+.21*angle;
            if(cost<best) {
                third=second;second=first;next=best;first=wish;best=cost;
            } else if(cost<next) {
                third=second;second=wish;next=cost;
            } else third=wish;
        }
        return first!=null && step(c,s,p,from,gap,nav,first,Kind.SPLIT) ||
                second!=null && step(c,s,p,from,gap,nav,second,Kind.SPLIT) ||
                third!=null && step(c,s,p,from,gap,nav,third,Kind.SPLIT);
    }

    static boolean spacing(Companion c,Player p,Location here) {
        return !c.restricted && !c.retreating && c.escape==null && !c.wolf.isInWater() && !p.isInWater() &&
                c.wolf.isOnGround() && !c.motion.airborne() && c.wolf.getFireTicks()<=0 &&
                c.wolf.getTarget()==p && !Evasion.consuming(p) && Evasion.opponent(c,p,here) &&
                p.getInventory().getItemInMainHand().getType().name().endsWith("_SWORD") &&
                CombatRules.pvpAllowed(c.wolf.getWorld());
    }

    static Gap nearOwner(Companion c,Player owner,Location at) {
        if(owner==null || owner.getWorld()!=at.getWorld() || owner.isDead() ||
                owner.getGameMode()==GameMode.SPECTATOR || owner.getGameMode()==GameMode.CREATIVE)return null;
        Location pos=owner.getLocation();
        return pos.distanceSquared(at)<16?new Gap(pos,1+(c.wolf.getWidth()+owner.getWidth())*.5):null;
    }

    // Estimate relative motion for at most 1.8 blocks on the same floor.
    // Compare the middle and end of each approach, so a separating
    // pair can improve its score even if the two started close.
    static double convergence(Location start,Location goal,Location peer,Location peerGoal,double width) {
        if(start.getWorld()!=peer.getWorld() || Math.abs(start.getY()-peer.getY())>=1.1)return 0;
        double rx=start.getX()-peer.getX(),rz=start.getZ()-peer.getZ();
        double ax=goal.getX()-start.getX(),az=goal.getZ()-start.getZ();
        if(Math.abs(rx)>5.5 || Math.abs(rz)>5.5)return 0;
        double length=Math.sqrt(ax*ax+az*az);
        double steps=Math.min(1.8,length);
        double scale=Math.max(1,length/1.8);
        ax/=scale;az/=scale;
        if(peerGoal!=null && peerGoal.getWorld()==peer.getWorld()) {
            double bx=peerGoal.getX()-peer.getX(),bz=peerGoal.getZ()-peer.getZ();
            double share=Math.min(1,steps/Math.max(.01,Math.sqrt(bx*bx+bz*bz)));
            ax-=bx*share;az-=bz*share;
        }
        double along=Math.clamp(-(rx*ax+rz*az)/Math.max(.001,ax*ax+az*az),.42,1);
        return Math.max(0,width+.1-Math.max(Math.abs(rx+ax*along),Math.abs(rz+az*along)));
    }

    static double crossing(Companion c,Pack.Role role,Location start,Location to,Gap owner) {
        double width=c.wolf.getWidth()*.5;
        double risk=owner==null?0:convergence(start,to,owner.peer(),null,owner.limit());
        UUID id=c.wolf.getUniqueId();
        for(var other:role.positions) {
            if(id.equals(other.id()))continue;
            Companion mate=c.app.pets.get(other.id());
            if(mate==null)continue;
            Pack.State state=Pack.data.get(mate);
            Location goal=state!=null && c.app.time-state.last<=3?state.goal:null;
            risk+=convergence(start,to,other.at(),goal,1+width+.5*mate.wolf.getWidth());
        }
        return risk;
    }

    private static boolean step(Companion c,Pack.State s,Player p,Location from,Gap gap,Pathfinder nav,
                                Location wish,Kind kind) {
        if(!gap.clear(wish) || wish.distanceSquared(gap.peer())<
                Math.min(3.75,from.distanceSquared(gap.peer())+.52))return false;
        Location goal=Hunt.ground(c,p,from,wish,null);
        if(goal==null || goal.distanceSquared(from)>9 || Traversal.walk(c,from,goal,false)==null)return false;
        if(kind==Kind.SPLIT && goal.distance(p.getLocation())>Tactics.meleeReach(c.wolf.getWidth(),p.getWidth()))return false;
        return s.stride.issue(c,s,p,from,nav,null,goal,kind,kind==Kind.FAN?4:3,gap);
    }
}
