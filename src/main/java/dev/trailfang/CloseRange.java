package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/** Walk the nearer shoulder in short arcs. Contact belongs to one
 * opponent and ends on a real separation or a blocked approach. */
final class CloseRange {
    private UUID enemy;
    private Location previous,aim;
    private int hand;
    private long seen=-100,contact=-100,issued=-100;
    private double dx,dz;
    private boolean entering;

    // A successful bite also separates the two bodies. On a short, visible
    // recoil keep following the same shoulder. An incoming blow ends that
    // privilege and must be evaluated again after landing.
    static boolean following(double gap,double bite,long lost,long bitten,long struck){
        if(lost<0 || lost>9 || gap>bite+.86)return false;
        if(lost==0 && gap<=bite)return true;
        if(struck>=0 && struck<=lost && struck<=bitten)return false;
        if(bitten>=0 && bitten<=10 && bitten<struck)return true;
        return lost<=5 && gap<=bite+.50;
    }
    boolean attached(Player p,Location here,Location center,long t,double bite,boolean visible,Pack.History h){
        if(!visible || !p.getUniqueId().equals(enemy) || t-seen>4 ||
                previous==null || previous.getWorld()!=here.getWorld() || previous.distanceSquared(center)>3){
            enemy=p.getUniqueId();contact=issued=-100;hand=0;previous=null;
        }
        if(!visible)return false;
        if(t>seen){
            dx=dz=0;
            if(previous!=null){
                dx=(center.getX()-previous.getX())/(t-seen);
                dz=(center.getZ()-previous.getZ())/(t-seen);
                if(Math.hypot(dx,dz)>.38)dx=dz=0;
            }
            previous=center.clone();seen=t;
        }
        double squared=here.distanceSquared(center);
        if(squared<=bite*bite)contact=t;
        if(!following(Math.sqrt(squared),bite,t-contact,t-h.ownBite,t-h.direct)){hand=0;return false;}
        return true;
    }

    // Avoid taking a chord through the player's body, including
    // a sudden turn while moving. Go around in successive short arcs.
    static double turn(double angle,double goal,double limit){
        return angle+Math.clamp(Math.IEEEremainder(goal-angle,2*Math.PI),-limit,limit);
    }
    static boolean crosses(double x,double z,double vx,double vz,double radius){
        double f=Math.clamp(-(x*vx+z*vz)/Math.max(1e-8,vx*vx+vz*vz),0,1);
        double u=x+vx*f,v=z+vz*f;
        return u*u+v*v<Math.min(radius*radius,x*x+z*z)-1e-5;
    }
    boolean safe(Companion c,Pack.State s,Player p,Location a,Location b,Location goal,double bite){
        if(goal==null || goal.distanceSquared(b)>bite*bite || s.survey.rejected(a,goal) ||
                !Stride.inside(c,p,goal) || !Traversal.loaded(goal) || Landing.touchesSculk(goal) ||
                crosses(a.getX()-b.getX(),a.getZ()-b.getZ(),goal.getX()-a.getX(),goal.getZ()-a.getZ(),
                        (p.getWidth()+c.wolf.getWidth())*.5+.06))return false;
        Location start=a;
        double reach=Math.sqrt(OwnerIntent.horizontalSquared(a,goal));
        if(reach>3.04){
            if(reach>6.04)return false;
            Location mid=a.clone().add((goal.getX()-a.getX())*.5,0,(goal.getZ()-a.getZ())*.5);
            start=Traversal.across(c,a,mid);
            if(start==null || Math.abs(start.getY()-a.getY())>.04 || Landing.touchesSculk(start))return false;
        }
        var end=Traversal.across(c,start,goal);
        return end!=null && Math.abs(end.getY()-goal.getY())<.04 &&
                c.motion.safeCombatPath(a,goal) && Survey.line(c,p,goal);
    }
    // Approach along a straight diagonal to the open hip. The endpoint
    // is already in bite range. Validate the entire walk, including the
    // second leg of a longer entry, before issuing any movement.
    boolean cut(Companion c,Pack.State s,Player p,Location a,Location b,Pack.Role role,
                Pathfinder nav,long t,double bite,int lane,boolean finish){
        double x=a.getX()-b.getX(),z=a.getZ()-b.getZ(),d=Math.hypot(x,z);
        if(d<.01 || d>5.9 || Math.abs(a.getY()-b.getY())>.95)return false;
        double yaw=Math.toRadians(b.getYaw());
        double facing=(z*Math.cos(yaw)-x*Math.sin(yaw))/d;
        double side=(x*Math.cos(yaw)+z*Math.sin(yaw))/d;
        double lead=Math.min(2.2,Math.max(1,d-.9));
        double height=b.getY()-a.getY();
        double span=Math.min(finish?.86:1.08,Math.sqrt(Math.max(0,bite*bite-height*height))-.23);
        if(span<.74)return false;
        Location chosen=null;
        int shoulder=lane;
        double best=Double.MAX_VALUE;
        // A rear approach is already safe. Close in from behind instead
        // of crossing in front just to take the opposite flank.
        for(int sign:new int[]{lane,-lane}){
            for(int option=0;option<3;option++){
                double ahead=facing<-.53?.91:option==2?.27:finish?-.13:-.27;
                double offset=sign*(facing<-.53?.28:span);
                Location wish=a.clone().add(-x+(x*ahead+z*offset)/d,0,-z+(z*ahead-x*offset)/d);
                if(option==0){
                    if(dx*dx+dz*dz<.0001)continue;
                    wish.add(lead*dx,0,lead*dz);
                    // The moving hip must still leave room on the same
                    // shoulder. A side-step by the player can erase it.
                    if(facing>=-.53 && sign*((wish.getX()-b.getX())*z-
                            (wish.getZ()-b.getZ())*x)/d<.82)continue;
                    if((wish.getZ()-b.getZ())*Math.cos(yaw)-(wish.getX()-b.getX())*Math.sin(yaw)>0)continue;
                }
                if(!safe(c,s,p,a,b,wish,bite-.025))continue;
                double cost=Hunt.crowd(c,role,wish,false)+(sign==lane?0:.3)+
                        Math.max(0,-side*sign)*.8+(option==2?.42:option*.045);
                if(cost<best){best=cost;chosen=wish;shoulder=sign;}
                break;
            }
            if(chosen!=null && best<.23)break;
        }
        if(chosen==null && facing>-.53){
            // A player can back up flush against two walls. In that
            // case there is no rear hip. Take the reachable side along
            // a wall, without crossing the body or taking a wider arc.
            for(int i=0;i<4;i++){
                double u=(i==0?1:i==1?-1:0)*span,v=(i==2?1:i==3?-1:0)*span;
                double across=(u*z-v*x)/d;
                if(Math.abs(across)<.48 || (u*x+v*z)/d<-.15)continue;
                int sign=across>0?1:-1;
                Location wish=b.clone().add(u,0,v);
                wish.setY(a.getY());
                if(!safe(c,s,p,a,b,wish,bite-.025))continue;
                double cost=Hunt.crowd(c,role,wish,false)+(sign==lane?0:.18)+
                        .54*(v*Math.cos(yaw)-u*Math.sin(yaw))-.38*Math.abs(across);
                if(cost<best){best=cost;chosen=wish;shoulder=sign;}
            }
        }
        return chosen!=null && steer(c,s,a,chosen,nav,t,shoulder);
    }

    boolean steer(Companion c,Pack.State s,Location a,Location chosen,Pathfinder nav,long t,int shoulder){
        s.stride.reset();s.next=0;s.flank=s.avoiding=false;
        Pack.hold(s,nav);
        s.precision.fine.clearGuide();
        if(!Precision.steer(c.wolf,chosen,Pace.WALK))return false;
        s.footstep.approach(c,a,chosen);
        hand=shoulder;aim=chosen;issued=t;entering=true;
        return true;
    }
    // Pinned against one or two walls, aim first for the near shoulder
    // along the wall. A far hip can keep the wolf in line for the only
    // two ground ticks it has. Require a complete path to a real bite.
    boolean alongWall(Companion c,Pack.State s,Player p,Location a,Location b,Pack.Role role,
                      Pathfinder nav,long t,double bite,int lane){
        double x=a.getX()-b.getX(),z=a.getZ()-b.getZ(),d=Math.hypot(x,z);
        double y=b.getY()-a.getY();
        if(d<=bite || d>3.65 || Math.abs(y)>.28 || s.survey.trap(a,b))return false;
        double arm=Math.sqrt((bite-.075)*(bite-.075)-y*y);
        Location chosen=null;
        double best=.32;
        int sign=lane;
        for(int axis=0;axis<2;axis++){
            double across=axis==0?x:z;
            if(Math.abs(across)<.58)continue;
            double out=Math.copySign(.52,across);
            Location wall=a.clone().add(axis==0?out:0,0,axis==1?out:0);
            if(!Traversal.loaded(wall) || !c.wolf.collidesAt(wall))continue;
            double side=Math.clamp(across,-arm,arm);
            Location wish=b.clone().add(axis==0?side:0,-y,axis==1?side:0);
            double dx=wish.getX()-a.getX(),dz=wish.getZ()-a.getZ();
            double turn=(dx*z-dz*x)/d;
            if(Math.abs(turn)<.48 || !safe(c,s,p,a,b,wish,bite-.04) ||
                    !Perch.guardRoom(c,wish) || s.enemy(p.getUniqueId()).tactics.trapCost(wish,t)>0)continue;
            double gain=Math.abs(turn)/Math.hypot(dx,dz)-Hunt.crowd(c,role,wish,false);
            if(turn*lane>0)gain+=.06;
            if(gain>best){chosen=wish;best=gain;sign=turn>0?1:-1;}
        }
        if(chosen==null)return false;
        Pack.hold(s,nav);
        s.stride.reset();s.next=0;s.flank=s.avoiding=false;
        s.precision.fine.clearGuide();
        if(!Precision.steer(c.wolf,chosen,Pace.WALK))return false;
        hand=sign;aim=chosen;issued=t;entering=true;
        return true;
    }

    boolean follow(Companion c,Pack.State s,Player p,Location a,Location b,Pack.Role role,
                   Pathfinder nav,long t,double bite,boolean held){
        return follow(c,s,p,a,b,role,nav,t,bite,held,false);
    }

    boolean follow(Companion c,Pack.State s,Player p,Location a,Location b,Pack.Role role,
                   Pathfinder nav,long t,double bite,boolean held,boolean dodge){
        entering=false;
        double height=Math.abs(b.getY()-a.getY());
        if(height>1.03 || p.isInWater() || ShoreApproach.water(b) || s.survey.trap(a,b) ||
                !held && p.isBlocking())return false;
        double distance=Math.sqrt(OwnerIntent.horizontalSquared(a,b));
        if(!held && (distance>3.46 || distance<bite))return false;
        double yaw=Math.toRadians(b.getYaw());
        Vector front=new Vector(-Math.sin(yaw),0,Math.cos(yaw));
        double lateral=Hunt.across(a,b,front),forward=Hunt.along(a,b,front);
        // Already on a quiet rear hip. Another tiny step toward an
        // ideal angle only wastes footing and can restart a circle.
        if(held && distance>.72 && forward<-.75*distance && a.distanceSquared(b)<=bite*bite &&
                dx*dx+dz*dz<.0025 && (role.positions.size()<2 || Hunt.crowd(c,role,a,false)<.12)){
            s.stride.reset();s.next=0;s.flank=s.avoiding=false;
            aim=null;issued=-100;
            Pack.hold(s,nav);
            s.precision.fine.brake(c,a);
            return true;
        }
        if(hand==0 || Math.abs(lateral)>.48 && forward<.25 && hand*lateral<0)
            hand=Math.abs(lateral)>.18?(lateral>0?1:-1):Hunt.side(c,s,role,a,b,front);
        if(hand==0)hand=1;
        double angle=Math.atan2(lateral,forward);
        double radius=Math.min(Math.sqrt(Math.max(0,bite*bite-height*height))-.12,1.08);
        if(radius<.68)return false;
        // After a bite, gain on the moving shoulder before completing
        // the turn. A wide arc while the victim recoils only opens the gap.
        double receding=-((a.getX()-b.getX())*dx+(a.getZ()-b.getZ())*dz)/Math.max(.01,distance);
        boolean catchUp=held && !dodge && (distance>bite-.23 || receding>.085);
        if(catchUp)radius=Math.min(radius,.83);
        int n=role.positions.size(),rank=Hunt.index(role,c.wolf.getUniqueId());
        double goal=n<2?2.96:n==2?2.38:rank<=0 || rank==n-1?1.98:2.82;
        Location chosen=null;
        double best=Double.MAX_VALUE;
        for(int side:new int[]{hand,-hand}){
            double end=side*goal;
            if(forward>0 && side*lateral<0)end=side*1.5;
            for(double arc:catchUp?new double[]{.73,.46,.23}:new double[]{1.26,.86,.52,.30}){
                double k=turn(angle,end,arc);
                double r=radius+(n>1?.08:0);
                Location wish=Hunt.position(b,front,r*Math.cos(k),r*Math.sin(k));
                wish.setY(a.getY());
                double lead=catchUp?2.0:1.45;
                wish.add(lead*dx,0,lead*dz);
                if(!safe(c,s,p,a,b,wish,bite-.025)){
                    if(!catchUp || dx*dx+dz*dz<.0001)continue;
                    // The predicted hip can be inside the current body
                    // during a recoil. Try the visible hip before giving up.
                    wish.subtract(lead*dx,0,lead*dz);
                    if(!safe(c,s,p,a,b,wish,bite-.025))continue;
                }
                // Between bites do not shuffle in front of the weapon, or walk
                // into the same sweep as a packmate. Reuse the checked shoulder.
                if(dodge && (Footwork.watched(c,p,wish,bite) ||
                        a.distanceSquared(wish)<.20 || Hunt.crowd(c,role,wish,false)>.22))continue;
                double score=.82*Math.cos(k)+(side==hand?0:.34)+.55*Hunt.crowd(c,role,wish,dodge);
                if(score<best){chosen=wish;best=score;}
                if(n<2)break;
            }
            if(n<2 && chosen!=null)break;
        }
        if(chosen==null && (!held || dodge))return false;
        // If a wall rules out both sides, keep an existing biteable spot.
        // Never walk into a sealed slot just to complete a circle.
        if(chosen==null && a.distanceSquared(b)>bite*bite)return false;
        s.stride.reset();s.next=0;s.flank=s.avoiding=false;
        Pack.hold(s,nav);
        s.precision.fine.clearGuide();
        aim=null;issued=-100;
        if(chosen!=null && a.distanceSquared(chosen)>.044){
            double speed=a.distanceSquared(chosen)<.24?.66:Pace.WALK;
            if(Precision.steer(c.wolf,chosen,speed)){s.footstep.approach(c,a,chosen);aim=chosen;issued=t;}
        }else Precision.steer(c.wolf,a,Pace.WALK);
        return true;
    }
    void carry(Companion c,Pack.State s,Player p,Location a,long now){
        if(now!=issued+1 || aim==null || !p.getUniqueId().equals(enemy) ||
                aim.getWorld()!=a.getWorld() || a.distanceSquared(aim)<.16 || !c.wolf.hasLineOfSight(p))return;
        Location b=p.getLocation();
        double bite=Tactics.meleeReach(c.wolf.getWidth(),p.getWidth());
        if((c.nextAttack>now || Duel.waitHit(c,p,1,false)) && BiteWindow.weapon(c,s,p,a,b,now)
                && Footwork.watched(c,p,a,BiteWindow.reach(p))
                && (a.distanceSquared(b)>bite*bite || Footwork.watched(c,p,aim,bite)))return;
        if(previous!=null && previous.distanceSquared(b)<.36 &&
                (entering || a.distanceSquared(b)<(bite+.86)*(bite+.86)) &&
                safe(c,s,p,a,b,aim,bite))Precision.steer(c.wolf,aim,Pace.WALK);
    }
}
