package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/** Short, local prediction during an existing PvP goal. No target selection.
 * All times are server ticks. Aim describes the weapon, motion describes
 * its sweep. A gliding player can look in a different direction from travel. */
final class Rush {
    static final double TIP=4.5;
    private static final double HORIZON=8;
    private record Sample(long tick, Location at, Vector motion) {}
    private record Threat(UUID id, double time, Vector normal, double offset, boolean drop) {
        boolean outward(Vector step) {
            // Do not cross the incoming line to reach an apparently good endpoint.
            return drop ? clearance(step)>=Math.abs(offset)-.05 : offset*normal.dot(step)>=-.22;
        }
        double clearance(Vector step) {
            double along=normal.dot(step);
            if(!drop)return Math.abs(offset+along);
            return Math.sqrt(Math.max(0,offset*offset+step.lengthSquared()+2*along*offset));
        }
    }
    private final Map<UUID,Sample> samples=new HashMap<>();
    private Threat first,second;
    private UUID source;
    private Location start,goal;
    private boolean local,swimming;
    private long until,checked=-9999;
    private boolean brace,slipping;

    static boolean spear(Material m) {
        return m==Material.WOODEN_SPEAR || m==Material.STONE_SPEAR || m==Material.COPPER_SPEAR ||
                m==Material.GOLDEN_SPEAR || m==Material.IRON_SPEAR || m==Material.DIAMOND_SPEAR ||
                m==Material.NETHERITE_SPEAR;
    }

    void reset() {
        samples.clear();
        first=second=null;source=null;start=goal=null;checked=-9999;slipping=false;
    }

    void begin(long t) {
        first=second=null;
        brace=false;
        // Goal updates can be two ticks apart. A missed observation at
        // an actual check (including an occlusion) always breaks the pair.
        if(!samples.isEmpty())samples.values().removeIf(s->s.tick!=checked || t-s.tick>2 || t<s.tick);
        checked=t;
    }

    private Vector velocity(Player p,Location at,long t) {
        UUID id=p.getUniqueId();
        Sample last=samples.get(id);
        if(last!=null && t==last.tick)return last.motion;
        // A player velocity packet can be stale. Prefer consecutive visible
        // positions, including a stop. Never turn a discontinuity into a rush.
        Vector v=last!=null && last.at.getWorld()==at.getWorld() ?
                at.toVector().subtract(last.at.toVector()).multiply(1./(t-last.tick)) : p.getVelocity();
        if(!Double.isFinite(v.lengthSquared()) || v.lengthSquared()>36)v=new Vector();
        samples.put(id,new Sample(t,at,v));
        return v;
    }

    void observe(Companion c,Player p,Location from,long t) {
        boolean spin=p.isRiptiding();
        Material main=p.getInventory().getItemInMainHand().getType();
        boolean active=p.hasActiveItem() && spear(p.getActiveItem().getType());
        boolean lance=active || spear(main);
        if(!spin && !lance && main!=Material.MACE)return;
        Location at=p.getLocation();
        if(at.getWorld()!=from.getWorld() || from.distanceSquared(at)>40*40 ||
                !Evasion.opponent(c,p,from) || !p.isValid() || p.isMarkedInvulnerable() ||
                !CombatRules.pvpAllowed(from.getWorld()) || !Evasion.visible(c,p))return;
        Vector v=velocity(p,at,t);
        boolean slow=v.lengthSquared()<.04;
        if(slow && (spin || !active || p.isGliding()))return;
        UUID id=p.getUniqueId();
        Vector body=c.wolf.getBoundingBox().getCenter();
        Threat danger;
        if(slow) {
            danger=braced(c,p,body,v,t);
        } else if(!spin && !lance) {
            danger=slam(p,at,v,body);
        } else {
            if(!spin && !active && !p.isGliding() && v.lengthSquared()<.30)return;
            Location eye=p.getEyeLocation();
            Vector dir=eye.getDirection();
            if(!spin && dir.dot(v)<.40*v.length())return;
            Vector delta=body.subtract(spin?p.getBoundingBox().getCenter():eye.toVector());
            double radius=spin?.98:active?1.08:.84;
            danger=cross(id,delta,v,dir,spin,radius);
            if(danger==null && id.equals(source) && t<until && start.getWorld()==from.getWorld()) {
                // Stay clear until the weapon passes the vacated lane. A
                // turning attacker must still threaten it on this very tick.
                Vector shift=start.toVector().subtract(from.toVector());
                danger=cross(id,delta.clone().add(shift),v,dir,spin,radius);
                if(danger!=null)danger=new Threat(id,danger.time,danger.normal,
                        danger.offset-shift.dot(danger.normal),danger.drop);
            }
            if(danger==null) {
                // A crossing wolf may run into the line even though it is
                // clear now. Only extrapolate its actual next few footfalls.
                Vector step=c.wolf.getVelocity().setY(0);
                if(step.lengthSquared()>.003 && step.lengthSquared()<=.25) {
                    double lead=Math.clamp((delta.dot(v)-(spin?0:TIP*dir.dot(v)))/v.lengthSquared(),0,4);
                    Vector shift=step.multiply(lead);
                    danger=cross(id,delta.clone().add(shift),v,dir,spin,radius);
                    if(danger!=null)danger=new Threat(id,danger.time,danger.normal,
                            danger.offset-shift.dot(danger.normal),danger.drop);
                }
            }
        }
        if(danger==null)return;
        // A moving charge takes precedence over a stationary point.
        if(first==null || !slow && (brace || danger.time<first.time)) {
            second=first;first=danger;brace=slow;
        }
        else if(second==null || danger.time<second.time)second=danger;
    }

    // An opponent holding a spear still can use the approaching wolf's
    // own speed. Slip toward the shoulder only while closing on a levelled
    // weapon. Do not let a stationary player keep the wolf at a distance.
    private Threat braced(Companion c,Player p,Vector body,Vector v,long t) {
        Location eye=p.getEyeLocation();
        Vector look=eye.getDirection(),gap=body.subtract(eye.toVector());
        double along=gap.dot(look);
        if(along<4 || along>6.4 || Math.abs(look.getY())>.68)return null;
        Vector lateral=new Vector(look.getZ(),0,-look.getX()).normalize();
        boolean continuing=slipping && p.getUniqueId().equals(source) && t<until;
        double closing=v.clone().subtract(c.wolf.getVelocity().setY(0)).dot(look);
        if(!continuing && (closing<.18 || along>TIP+.45+closing*5))return null;
        if(gap.lengthSquared()-along*along>(continuing?2.25:.36))return null;
        return new Threat(p.getUniqueId(),Math.max(0,(along-TIP)/Math.max(.18,closing)),lateral,lateral.dot(gap),false);
    }

    // Continuous closest approach along each track, including between ticks.
    // The three tracks cover the normal 2..4.5 spear interval. The margin
    // includes the body and small steering errors, not extra attack range.
    private Threat cross(UUID id,Vector delta,Vector v,Vector dir,boolean spin,double radius) {
        if(delta.dot(v)<=0)return null;
        double speed2=v.lengthSquared();
        for(double reach=spin?0:TIP;reach>=0;reach-=1.25) {
            if(!spin && reach<2)break;
            Vector gap=delta.clone().subtract(dir.clone().multiply(reach));
            double time=gap.dot(v)/speed2;
            if(time<-.65 || time>HORIZON+radius/Math.sqrt(speed2))continue;
            time=Math.clamp(time,0,HORIZON);
            gap.subtract(v.clone().multiply(time));
            if(gap.lengthSquared()>radius*radius)continue;
            Vector side=new Vector(v.getZ(),0,-v.getX());
            if(side.lengthSquared()<speed2*.015)return radial(id,time,gap);
            side.normalize();
            return new Threat(id,time,side,side.dot(gap),false);
        }
        return null;
    }

    @SuppressWarnings("deprecation")
    private Threat slam(Player p,Location at,Vector v,Vector body) {
        double height=at.getY()-body.getY();
        if(p.isOnGround() || p.isInWater() || p.isInsideVehicle() || v.getY()>-.30 ||
                height<.65 || height<1.8 && p.getFallDistance()<1.25)return null;
        // Estimate the drop to melee height, not the moment of landing.
        double dy=Math.max(0,height-1.15);
        double time=p.isGliding()?dy/-v.getY():2*dy/(Math.sqrt(v.getY()*v.getY()+.12*dy)-v.getY());
        if(time>HORIZON)return null;
        Vector miss=body.subtract(at.toVector()).subtract(v.clone().multiply(time)).setY(0);
        if(miss.lengthSquared()>2.4*2.4)return null;
        return radial(p.getUniqueId(),time,miss);
    }

    private Threat radial(UUID id,double time,Vector miss) {
        miss.setY(0);
        double distance=miss.length();
        Vector away=distance>.025?miss.normalize():new Vector(1,0,0);
        return new Threat(id,time,away,distance,true);
    }

    // No jumps or entries into water. Surface turns must remain shallow
    // throughout, even when the two endpoints are in the same water level.
    private Location safe(Companion c,Player focus,Location from,Location to,Location hazard,boolean wet) {
        if(to==null || to.getWorld()!=from.getWorld() || from.distanceSquared(to)>9 ||
                !Traversal.loaded(to) || !Stride.inside(c,focus,to) || PvpTactics.nearAvoid(to,hazard) ||
                !c.motion.safeCombatPath(from,to))return null;
        if(hazard!=null && PvpTactics.nearAvoid(from.clone().add(to).multiply(.5),hazard))return null;
        if(!wet)return Traversal.walk(c,from,to,false);
        if(Math.abs(from.getY()-to.getY())>.4)return null;
        int n=Math.max(1,(int)Math.ceil(from.distance(to)/.22));
        for(int i=1;i<=n;i++) {
            Location a=from.clone().add(to.toVector().subtract(from.toVector()).multiply((double)i/n));
            if(!Evasion.shallow(c,a,hazard) || c.wolf.collidesAt(a))return null;
        }
        return to;
    }

    private boolean usable(Companion c,Player focus,Location from,Location dest,Location hazard,
                           boolean wet,Pathfinder.PathResult path) {
        if(path==null || path.getPoints().size()>5 || !Routes.usable(c,path,dest,!wet))return false;
        Location end=PathNodes.end(c,path);
        Vector actual=end.toVector().subtract(from.toVector()).setY(0);
        if(!Stride.forward(from,dest,end,.80) || !first.outward(actual) ||
                actual.lengthSquared()>.64 && first.clearance(actual)<.73)return false;
        Vector aim=dest.toVector().subtract(from.toVector()).setY(0).normalize();
        Location prev=from;
        double length=0;
        var points=PathNodes.steps(c,path);
        for(int i=Math.max(0,path.getNextPointIndex());i<points.size();i++) {
            Location at=points.get(i);
            if(at.distanceSquared(prev)<.04)continue;
            length+=prev.distance(at);
            if(length>3.25 || at.toVector().subtract(prev.toVector()).dot(aim)<-.03 ||
                    safe(c,focus,prev,at,hazard,wet)==null)return false;
            prev=at;
        }
        return true;
    }

    void release(Companion c,Pack.State s,Pathfinder nav) {
        if(goal!=null && s.goal==goal) {
            if(!local && nav.hasPath()) {
                var current=nav.getCurrentPath();
                Location end=current==null?null:PathNodes.end(c,current);
                if(end!=null && end.getWorld()==goal.getWorld() &&
                        end.distanceSquared(goal)<.01)nav.stopPathfinding();
            }
            s.controlling=false;s.goal=null;s.next=0;
        }
        goal=start=null;source=null;slipping=false;
    }

    private boolean keep(Companion c,Pack.State s,Player focus,Location from,Pathfinder nav,
                         long t,Location hazard,boolean wet) {
        if(first==null || slipping!=brace || !first.id.equals(source) || t>=until || wet!=swimming || goal!=s.goal ||
                goal.getWorld()!=from.getWorld())return false;
        Vector step=goal.toVector().subtract(from.toVector()).setY(0);
        if(!first.outward(step) || first.clearance(step)<.77 || second!=null && second.clearance(step)<.68)return false;
        if((local || step.lengthSquared()<.09) && safe(c,focus,from,goal,hazard,wet)==null)return false;
        if(step.lengthSquared()<.09) {
            if(nav.hasPath())nav.stopPathfinding();
            return true;
        }
        return local ? Precision.steer(c.wolf,goal,Pace.WALK) :
                nav.hasPath() && usable(c,focus,from,goal,hazard,wet,nav.getCurrentPath());
    }

    boolean dodge(Companion c,Pack.State s,Player focus,Location from,Pathfinder nav,
                  long t,Location hazard,boolean wet) {
        if(goal!=null) {
            if(keep(c,s,focus,from,nav,t,hazard,wet))return true;
            release(c,s,nav);
        }
        if(first==null)return false;
        Vitals condition=Vitals.of(c);
        Location best=null,other=null;
        double score=Double.NEGATIVE_INFINITY;
        double stride=wet?1.45:first.drop?2.35:1.96;
        int preferred=Math.abs(first.offset)>.08?(first.offset>0?1:-1):s.side;
        for(int side:new int[]{preferred,-preferred}) {
            Vector axis=first.normal.clone().multiply(side);
            Vector tangent=new Vector(axis.getZ(),0,-axis.getX());
            for(int i=0;i<(first.drop?5:4);i++) {
                // A wall or a crossing second attack can leave just a diagonal
                // exit. For a vertical impact the passage itself also works.
                Vector step=axis.clone().multiply(i==0?stride:i==1?1.03:1.20);
                if(i==2 || i==3)step.add(tangent.clone().multiply(i==2?1.12:-1.12));
                if(i==4)step=tangent.clone().multiply(stride);
                if(brace && i==0)step.add(tangent.clone().multiply(side*.94));
                double gap=first.clearance(step);
                if(gap<.77 || !first.outward(step))continue;
                Location at=safe(c,focus,from,from.clone().add(step),hazard,wet);
                if(at==null)continue;
                double value=gap-.32*Evasion.crowd(c,at,t);
                boolean crossed=second!=null && second.clearance(step)<.86;
                if(crossed)value-=3*Math.max(0,1.1-second.clearance(step));
                if(!wet)value-=Routes.terrain(condition,at,at.getY()-from.getY(),Routes.eta(condition,step.length()));
                if(!Double.isFinite(value))continue;
                if(value>score) {other=best;best=at;score=value;}
                else if(other==null)other=at;
                if(!crossed)break;
            }
        }
        for(Location at:new Location[]{best,other}) {
            if(at==null)continue;
            local=!wet && Precision.steer(c.wolf,at,Pace.WALK);
            if(local) {
                if(nav.hasPath())nav.stopPathfinding();
            } else {
                if(!c.app.reservePath())break;
                var path=nav.findPath(at);
                if(!usable(c,focus,from,at,hazard,wet,path) ||
                        !nav.moveTo(path,wet?c.app.cfg.chaseSpeed*c.app.cfg.swimSpeed:Pace.WALK))continue;
                at=PathNodes.end(c,path);
            }
            start=from.clone();source=first.id;swimming=wet;
            slipping=brace;
            until=t+(brace?5:Math.min(11,Math.max(4,(int)Math.ceil(first.time)+3)));
            s.stride.reset();
            s.goal=goal=at;s.controlling=true;
            s.next=0;s.flank=s.avoiding=false;
            return true;
        }
        return false;
    }
}
