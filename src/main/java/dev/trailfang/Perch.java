package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.data.type.RespawnAnchor;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import static dev.trailfang.Stride.Kind;

/** A ledge with no approach is a place to watch the landing, not a target
 * at the foot of the cliff. Share warnings, but test routes from each wolf. */
final class Perch {
    private Location high;
    private long last=-100,settle,tryClimb;
    private boolean escaping;
    void reset(){high=null;last=-100;settle=tryClimb=0;escaping=false;}

    static final class Watch {
        private Location anchor,rim,lastTop;
        private long topAt;
        private UUID climber;
        private long rimAt;
        private long scan,seen=-100;

        private boolean danger(Location at) {
            return Traversal.loaded(at) && at.getBlock().getType()==Material.RESPAWN_ANCHOR &&
                    at.getBlock().getBlockData() instanceof RespawnAnchor r && r.getCharges()>0;
        }

        private boolean observed(Companion c,Pack.Role role,Player p,Location at) {
            if(sight(c,at))return true;
            for(var m:role.positions) {
                Companion mate=c.app.pets.get(m.id());
                if(mate!=null && mate!=c && mate.wolf.getTarget()==p && mate.canFight() &&
                        mate.wolf.getWorld()==at.getWorld() && sight(mate,at))return true;
            }
            return false;
        }

        private boolean sight(Companion c,Location at) {
            Vector v=c.wolf.getEyeLocation().toVector().subtract(at.toVector());
            if(v.lengthSquared()>14*14)return false;
            double k=Math.max(Math.abs(v.getX()),Math.max(Math.abs(v.getY()),Math.abs(v.getZ())));
            return k<=.52 || c.wolf.hasLineOfSight(at.clone().add(v.multiply(.52/k)));
        }

        Location warning(Companion c,Player p,Location center,Pack.Role role,long t,boolean elevated) {
            if(center.getWorld().isRespawnAnchorWorks() || center.getY()-c.wolf.getLocation().getY()>19)return null;
            if(anchor!=null && (anchor.getWorld()!=center.getWorld() ||
                    center.distanceSquared(anchor)>49 || t-seen>10))anchor=null;
            if(t<scan)return anchor;
            scan=t+2;
            if(anchor!=null && observed(c,role,p,anchor)) {
                if(danger(anchor)){seen=t;return anchor;}
                anchor=null;
            }
            Material hand=p.getInventory().getItemInMainHand().getType();
            if(!elevated && hand!=Material.RESPAWN_ANCHOR && hand!=Material.GLOWSTONE &&
                    p.getInventory().getItemInOffHand().getType()!=Material.RESPAWN_ANCHOR)return anchor;
            Location cell=center.toBlockLocation().add(.5,.5,.5);
            for(int dy=1;dy>=-4;dy--)for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++) {
                Location at=cell.clone().add(x,dy,z);
                if(danger(at) && observed(c,role,p,at)) {
                    anchor=at;seen=t;return at;
                }
            }
            return anchor;
        }

        // A wolf can bite from the edge of a lower stair even when a path
        // ending at the centre of the top block does not exist.
        private boolean useful(Companion c,Player p,Location at,Location center) {
            if(!Traversal.loaded(at) || !Stride.inside(c,p,at))return false;
            double rise=center.getY()-at.getY();
            if(rise<.48 || rise>1.10)return false;
            double bite=Tactics.meleeReach(c.wolf.getWidth(),p.getWidth());
            double horizontal=Math.sqrt(OwnerIntent.horizontalSquared(at,center));
            // Even on the diagonal, a last step on the rim must bring the
            // actual upper position within reach. Never count the lower floor.
            return horizontal<=Math.sqrt(bite*bite-rise*rise)+.99 && Stride.dry(c,p,at,null);
        }

        boolean lead(Companion c,Player p,Location center,Pack.Role role,long t) {
            if(t>=rimAt || rim!=null && (rim.getWorld()!=center.getWorld() ||
                    rim.distanceSquared(center)>6 || !useful(c,p,rim,center))) {
                rimAt=t+10;climber=null;rim=null;
                Location base=center.toBlockLocation().add(.5,-1,.5);
                // A path block or farmland is 1/16 lower than its full block.
                // Flooring before subtracting one would designate flat ground.
                base.setY(Math.floor(center.getY()+.10)-1);
                double cost=Double.POSITIVE_INFINITY;
                for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++) {
                    if(dx==0 && dz==0 || dx*dx+dz*dz>4)continue;
                    Location at=Traversal.pad(c,base.clone().add(dx,0,dz));
                    if(at==null || at.distanceSquared(center)>5.2 || !useful(c,p,at,center))continue;
                    for(var m:role.positions) {
                        double score=m.at().distanceSquared(at);
                        if(score<cost){cost=score;rim=at;climber=m.id();}
                    }
                }
            }
            return c.wolf.getUniqueId().equals(climber);
        }

        // The wolf arrived on the upper stair. Slow the last fraction of
        // a block, only above another safe step and with actual paw support.
        boolean finish(Companion c,Pack.State s,Player p,Location from,Location center,Pathfinder nav) {
            if(rim==null || !c.wolf.getUniqueId().equals(climber) || rim.getWorld()!=from.getWorld() ||
                    from.distanceSquared(rim)>1.15 || Math.abs(from.getY()-rim.getY())>.08 ||
                    Math.abs(center.getY()-rim.getY()-1)>.09 || !Stride.dry(c,p,rim,null))return false;
            double bite=Tactics.meleeReach(c.wolf.getWidth(),p.getWidth());
            if(from.distanceSquared(center)<=bite*bite) {
                s.stride.reset();s.next=0;Pack.hold(s,nav);return true;
            }
            Vector dir=center.toVector().subtract(rim.toVector()).setY(0);
            if(dir.lengthSquared()<.09)return false;
            dir.normalize();
            double span=Math.max(Math.abs(dir.getX()),Math.abs(dir.getZ()));
            double half=c.wolf.getWidth()/2;
            Location end=rim.clone().add(dir.clone().multiply((.5+Math.min(.21,half-.08))/span));
            Location below=rim.clone().add(dir).subtract(0,1,0);
            if(end.distanceSquared(center)>bite*bite || !Stride.dry(c,p,below,null) ||
                    !Stride.inside(c,p,end) || !Footing.clear(from,end) || !c.motion.safeCombatPath(from,end) ||
                    c.hazardAt(end) || c.wolf.collidesAt(end) || !Landing.safeStep(end) ||
                    !Precision.steer(c.wolf,end,from.distanceSquared(end)>.25?.7:.32))return false;
            if(nav.hasPath())nav.stopPathfinding();
            s.stride.reset();s.goal=end;s.next=0;s.controlling=true;
            return true;
        }

        boolean probe(Companion c,Pack.State s,Player p,Location here,Location center,Pathfinder nav,long t,boolean lead) {
            if(t<s.perch.tryClimb || c.app.paths>=c.app.cfg.pathBudget)return false;
            s.perch.tryClimb=t+8;
            // Only accept a route that finishes at the top. Paper may
            // otherwise give a partial route to the very bottom of the post.
            Location top=Traversal.pad(c,center);
            if(top!=null && Math.abs(top.getY()-center.getY())<.45 &&
                    s.stride.issue(c,s,p,here,nav,null,top,Kind.SUMMIT,10))return true;
            // A player's toes may still be supported when the central
            // block is air. Probe a real top within bite range, once.
            double bite=Tactics.meleeReach(c.wolf.getWidth(),p.getWidth());
            if(top==null && Survey.supported(p,center)){
                Location other=null;
                double best=Double.POSITIVE_INFINITY;
                var base=center.toBlockLocation().add(.5,0,.5);
                for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
                    var pad=base.clone().add(dx,0,dz);
                    if(pad.distanceSquared(center)>bite*bite || pad.distanceSquared(here)>=best ||
                            !Stride.dry(c,p,pad,null) || !Survey.line(c,p,pad) || Landing.touchesSculk(pad))continue;
                    other=pad;best=pad.distanceSquared(here);
                }
                if(other!=null && s.stride.issue(c,s,p,here,nav,null,other,Kind.SUMMIT,10))return true;
            }
            return lead && rim!=null && s.stride.issue(c,s,p,here,nav,null,rim,Kind.SUMMIT,10);
        }
    }

    // The bonus pursuit distance expires as soon as the last member backs
    // out of melee. Leave braking room inside the ordinary guard radius.
    static boolean guardRoom(Companion c,Location at) {
        if(c.sitHome==null)return true;
        double r=PursuitPolicy.range(false,false,0)-1.25;
        return c.sitHome.getWorld()==at.getWorld() && c.sitHome.distanceSquared(at)<=r*r;
    }

    static boolean higher(Location here,Location center) {
        double dy=center.getY()-here.getY();
        return dy>=1.72 && dy<=32 && Traversal.loaded(center) &&
                !center.clone().subtract(0,.09,0).getBlock().isPassable();
    }

    boolean move(Companion c,Pack.State s,Player p,Location here,Location center,Vector radial,
                 Pack.Role role,Pathfinder nav,long t,boolean visible) {
        if(c.wolf.isInWater() || c.diving.active || c.wolf.getFireTicks()>0 || c.escape!=null ||
                c.retreating || c.returningHome || c.motion.airborne() || !c.wolf.isOnGround())return false;
        double height=center.getY()-here.getY();
        boolean tall=height>8 && height<=32 && OwnerIntent.horizontalSquared(here,center)<=196;
        if((here.distanceSquared(center)>196 && !tall) || !Stride.inside(c,p,center))return false;
        // The supporting corner can lie in a neighbouring block when
        // the centre of the player's feet is already above open air.
        boolean elevated=higher(here,center) || height>=1.72 && height<=32 &&
                Traversal.loaded(center) && Survey.supported(p,center);
        if(tall && elevated && !visible)visible=Evasion.visible(c,p);
        if(visible && elevated) {
            high=center.clone();last=t;
            role.watch.lastTop=high;role.watch.topAt=t;
        }
        // Only use the pack's recent sighting to wait outside the base.
        // A drop, a lost support or a move off the top ends the hold.
        if(elevated && !visible && role.watch.lastTop!=null && t-role.watch.topAt<=20 &&
                role.watch.lastTop.getWorld()==center.getWorld() &&
                role.watch.lastTop.distanceSquared(center)<.36) {
            high=role.watch.lastTop;last=role.watch.topAt;
        }
        boolean recently=high!=null && high.getWorld()==center.getWorld() && t-last<=20 &&
                high.distanceSquared(center)<.36;
        if(!visible && !recently && !escaping)return false;
        Location blast=visible || recently?role.watch.warning(c,p,center,role,t,elevated):null;
        if(blast!=null && visible && s.blast.anchor(c,p,here,blast))blast=null;
        if(visible && blast==null && role.watch.finish(c,s,p,here,center,nav))return true;
        if(blast==null && (!elevated || !recently))return false;
        boolean scatter=blast!=null;
        if(scatter!=escaping){escaping=scatter;settle=0;}
        if(!scatter && recently && s.stride.keep(c,s,p,here,nav,null,Kind.SUMMIT))return true;
        if(!scatter && visible) {
            boolean lead=role.watch.lead(c,p,center,role,t);
            if(role.watch.probe(c,s,p,here,center,nav,t,lead))return true;
            if(lead)return false; // let the normal approach handle the final step
        }
        Location base=scatter?blast:center;
        double d=Math.sqrt(OwnerIntent.horizontalSquared(here,base));
        double radius=scatter?10.85:tall?5.8:Rush.spear(p.getInventory().getItemInMainHand().getType())?5.35:4.18;
        Kind action=scatter?Kind.SCATTER:Kind.POST;
        if((!scatter || s.goal!=null && s.goal.getWorld()==base.getWorld() &&
                OwnerIntent.horizontalSquared(s.goal,base)>d*d) &&
                s.stride.keep(c,s,p,here,nav,null,action))return true;
        if(d<radius-.38 || !scatter && (d>radius+1.05 || (tall?Evasion.crowd(c,here,t):Hunt.crowd(c,role,here,true))>.4)) {
            if(t>=settle) {
                settle=t+3;
                Vector away=here.toVector().subtract(base.toVector()).setY(0);
                if(away.lengthSquared()<.01)away=radial.clone();
                away.normalize();
                int side=(c.wolf.getEntityId()&1)==0?1:-1;
                Location first=null,second=null;
                double best=Double.POSITIVE_INFINITY,next=best;
                for(double turn:new double[]{0,.43,-.43,.87,-.87,1.32,-1.32}) {
                    Vector direction=away.clone().rotateAroundY(side*turn);
                    Location wish=scatter?here.clone().add(direction.multiply(Math.clamp(radius-d,1.35,5.5))):
                            base.clone().add(direction.multiply(radius));
                    wish.setY(here.getY());
                    Location pad=Hunt.ground(c,p,here,wish,null);
                    if(pad==null || !guardRoom(c,pad) || !Bank.land(here,pad) || here.distanceSquared(pad)<.16 ||
                            scatter && OwnerIntent.horizontalSquared(pad,base)<(d+1)*(d+1))continue;
                    double score=(tall?Evasion.crowd(c,pad,t):Hunt.crowd(c,role,pad,true))+Math.abs(turn)*.72+here.distance(pad)*.08;
                    if(scatter)score-=.55*Math.sqrt(OwnerIntent.horizontalSquared(pad,base));
                    if(score<best){next=best;second=first;first=pad;best=score;}
                    else if(score<next){second=pad;next=score;}
                }
                if(s.stride.issue(c,s,p,here,nav,null,first,action,5) ||
                        s.stride.issue(c,s,p,here,nav,null,second,action,5))return true;
            }
        }
        s.stride.reset();s.next=0;s.flank=false;s.avoiding=false;
        Pack.hold(s,nav);
        return true;
    }
}
