package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import io.papermc.paper.datacomponent.DataComponentTypes;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/**
 * The normal strike check runs before the movement goal. Only start a
 * close approach with a usable bite and a route that actually reaches it.
 * Otherwise step out, or stop short. No timer or attack is issued here.
 */
final class BiteWindow {
    private final CloseRange close=new CloseRange();
    private long last=-100,probe;
    private Location exit,bridgeStep;
    private double radius;
    private boolean blocked;

    static double reach(Player player){
        double r=PvpManeuvers.reach(player);
        var item=player.getInventory().getItemInMainHand();
        if(item==null || item.getType().isAir())return r;
        double component=PlatformBridge.itemMaxAttackReach(item,-1);
        if(component>=0)return Math.max(component,r);
        return Rush.spear(item.getType())?Math.max(r,Rush.TIP):r;
    }

    // Player's eyes to the nearest part of the full standing body.
    // A transient coat adjustment during a brush pass never buys range.
    static double gap(double x,double y,double z,double half,double height){
        x=Math.max(0,Math.abs(x)-half);
        y=Math.max(-y,Math.max(0,y-height));
        z=Math.max(0,Math.abs(z)-half);
        return Math.sqrt(x*x+y*y+z*z);
    }
    static double gap(Companion c,Location eye,Location at){
        return gap(eye.getX()-at.getX(),eye.getY()-at.getY(),eye.getZ()-at.getZ(),
                .5*c.wolf.getWidth(),c.wolf.getHeight());
    }
    private static double flat(Location a,Location b){return OwnerIntent.horizontalSquared(a,b);}

    // This check can only permit ordinary steering, never a strike.
    // Sweep the whole approach as far as the first biteable surface.
    private boolean direct(Companion c,Player p,Location a,Location b,double bite){
        double d=Math.sqrt(flat(a,b)),dy=b.getY()-a.getY();
        if(d<.01 || Math.abs(dy)>1.01)return false;
        double offset=Math.sqrt(Math.max(0,(bite-.09)*(bite-.09)-dy*dy));
        double dx=(b.getX()-a.getX())/d,dz=(b.getZ()-a.getZ())/d;
        double distance=Math.max(.05,d-offset);
        Location start=a;
        for(double done=0;done<distance;){
            done=Math.min(distance,done+2.5);
            Location wish=a.clone().add(dx*done,0,dz*done);
            wish.setY(start.getY());
            Location end=Traversal.across(c,start,wish);
            if(end==null && Brush.lane(c,start,wish)>=0)end=wish;
            if(end==null || !Stride.inside(c,p,end))return false;
            start=end;
        }
        return start.distanceSquared(b)<bite*bite && Survey.line(c,p,start);
    }

    // A complete Paper path can confirm a jump to an upper platform
    // beyond the single walking layer. Reject partial routes to its foot.
    private boolean climb(Companion c,Pack.State s,Player p,Location a,Location b,
                          Pathfinder nav,long t,double bite){
        if(b.getY()-a.getY()>3.05 || b.getY()-a.getY()<-2.10 || !Traversal.loaded(b))return false;
        var path=nav.hasPath()?nav.getCurrentPath():null;
        boolean live=path!=null && path.canReachFinalPoint() && PathNodes.end(c,path)!=null &&
                PathNodes.end(c,path).distanceSquared(b)<.98;
        if(!live){
            if(t<probe || !c.app.reservePath())return false;
            probe=t+5;
            path=NavRange.find(c,nav,b);
        }
        if(path==null || !path.canReachFinalPoint() || !Routes.usable(c,path,b,true))return false;
        Location end=PathNodes.end(c,path);
        if(end==null || end.distanceSquared(b)>bite*bite || !Stride.dry(c,p,end,null) ||
                !Survey.line(c,p,end))return false;
        var steps=PathNodes.steps(c,path);
        double length=0;
        double limit=Math.abs(a.getY()-b.getY())>.62?NavRange.detour(a.distance(b)):Math.max(6,a.distance(b)*1.85);
        Location prev=a;
        for(int i=Math.max(0,path.getNextPointIndex());i<steps.size();i++){
            var at=steps.get(i);
            length+=prev.distance(at);
            if(length>limit || !Stride.inside(c,p,at) ||
                    !Traversal.step(at,c) || !Traversal.edge(prev,at,c) ||
                    Math.abs(at.getY()-prev.getY())>1.10 || !c.motion.safeCombatPath(prev,at) ||
                    s.survey.rejected(a,at))return false;
            prev=at;
        }
        if(!live && !nav.moveTo(path,Pace.WALK))return false;
        s.stride.reset();s.goal=end;s.next=0;s.controlling=true;s.flank=s.avoiding=false;
        return true;
    }

    // A dry, supported path over water is still a land approach. The
    // generic shore fallback rejects every candidate next to a wet cell.
    // Reuse the full path-to-bite check, including all intermediate nodes.
    boolean bridge(Companion c,Pack.State s,Player p,Location a,Location b,Pathfinder nav,long t,double bite){
        var w=c.wolf;
        if(!w.isOnGround() || w.isInWater() || w.isInLava() || w.isSitting() || w.isLeashed() ||
                w.isInsideVehicle() || w.getFireTicks()>0 || c.emergencyRescue || c.restricted ||
                c.transferring || c.diving.active || c.motion.airborne() || !PursuitPolicy.chasing(c,p) ||
                c.nextAttack>t || Math.abs(a.getY()-b.getY())>.60 || !Stride.inside(c,p,b) ||
                !Perch.guardRoom(c,b) || s.survey.trap(a,b) || s.survey.wary(s,p,a,b,t))return false;
        var role=Pack.role(p,c.ownerId);
        if(Duel.waitHit(c,p,1,role.positions.size()==1))return false;
        return climb(c,s,p,a,b,nav,t,bite);
    }

    // Don't cut across the reach boundary to reach an apparently safe
    // endpoint. If pressed into it, accept only a separating first step.
    static boolean outward(double x,double z,double dx,double dz,double keep){
        double d=dx*dx+dz*dz;
        if(d<1e-8)return false;
        double dot=x*dx+z*dz;
        if(dot>=-1e-8)return true;
        double f=Math.min(1,-dot/d);
        double tx=x+dx*f,tz=z+dz*f;
        return tx*tx+tz*tz>=keep*keep;
    }
    private Location away(Companion c,Pack.State s,Player p,Location a,Location target,Location eye){
        double dx=a.getX()-target.getX(),dz=a.getZ()-target.getZ();
        double dist=Math.hypot(dx,dz),start=gap(c,eye,a);
        double brace=s.enemy(p.getUniqueId()).brace(c.app.time);
        if(start>radius+.61-.45*brace && dist>=radius+.85-.30*brace)return null;
        double heading=Math.atan2(dz,dx);
        double length=Math.clamp(radius+1.34-.76*brace-dist,.74-.48*brace,2.43);
        int side=s.side==0?1:s.side;
        Location best=null;
        double score=-1e9;
        for(double size:new double[]{length,Math.min(length,.96),.49}){
            for(double turn:new double[]{0,.55*side,-.55*side,1.09*side,-1.09*side,Math.PI/2,-Math.PI/2,
                    -heading,Math.PI/2-heading,Math.PI-heading,-Math.PI/2-heading}){
                double angle=heading+turn;
                double x=size*Math.cos(angle),z=size*Math.sin(angle);
                if(!outward(dx,dz,x,z,radius+.55))continue;
                var wish=a.clone().add(x,0,z);
                if(s.survey.rejected(a,wish) || !Traversal.loaded(wish) ||
                        !Stride.inside(c,p,wish) || !Perch.guardRoom(c,wish))continue;
                Location at=Traversal.across(c,a,wish);
                if(at==null || !c.motion.safeCombatPath(a,at) || Landing.touchesSculk(at) ||
                        Traversal.surface(c,at,.02,.02)==null)continue;
                double d=gap(c,eye,at);
                if(d<=start+.02 || start>=radius && d<radius+.03)continue;
                double value=d-.2*Math.abs(turn)-.31*Evasion.crowd(c,at,c.app.time);
                if(value>score){best=at;score=value;}
                if(turn==0 && value>d-.08)return best;
            }
            if(best!=null)return best;
        }
        return best;
    }
    // A long flight can leave just two or three grounded ticks before the
    // next swing. Use the first one to move across the aimed line as well
    // as away. Keep the original strike, cooldown and airborne behaviour.
    private boolean breakLine(Companion c,Pack.State s,Player p,Location a,Location b,
                              Pack.Role role,Pathfinder nav,long t,double bite,boolean ready){
        Pack.History h=s.enemy(p.getUniqueId());
        long age=t-h.direct;
        if(h.pushed!=h.direct || h.ownBite>=h.direct || age<=0 || age>26 ||
                h.chain<2 && age<8 || role.habits.miss(t) || !weapon(c,s,p,a,b,t))return false;
        String tool=p.getInventory().getItemInMainHand().getType().name();
        if(!tool.endsWith("_SWORD") && !tool.endsWith("_AXE"))return false;
        double dx=a.getX()-b.getX(),dz=a.getZ()-b.getZ(),d=Math.hypot(dx,dz);
        if(d<.1 || d>radius+.93 || Math.abs(a.getY()-b.getY())>.65)return false;
        double distance=a.distance(b);
        if(ready && !exposed(c,distance,bite,1,true,false,tool.endsWith("_AXE"),age))return false;
        double yaw=Math.toRadians(b.getYaw()),fx=-Math.sin(yaw),fz=Math.cos(yaw);
        double along=dx*fx+dz*fz,lateral=dx*fz-dz*fx;
        double half=.5*c.wolf.getWidth()*(Math.abs(fx)+Math.abs(fz));
        Location eye=p.getEyeLocation();
        if(!inLine(lateral,along,0,half) ||
                !level(along,eye.getY()-a.getY(),c.wolf.getHeight(),half,b.getPitch()))return false;
        // A jump over a high lip gives the same blade another clear swing.
        // Keep the sidestep available for one more swing only if the lip
        // is still between us and a target standing on the same level.
        if(age>(h.chain<2?13:16)){
            if(Math.abs(a.getY()-b.getY())>.08 || d<=bite+.12 || gap(c,eye,a)>=radius)return false;
            var lip=a.clone().add(-.62*dx/d,.60,-.62*dz/d);
            if(!Traversal.loaded(lip) || !c.wolf.collidesAt(lip) ||
                    c.wolf.collidesAt(lip.clone().add(0,.40,0)))return false;
        }
        int first=h.turn;
        if(first==0)first=Math.abs(lateral)>.10?(lateral>0?1:-1):s.side==0?1:s.side;
        double ux=dx/d,uz=dz/d,start=gap(c,eye,a),goal=radius+1.34-.76*h.brace(t);
        for(double width:new double[]{1.62,1.08,.72}){
            double out=Math.max(.10,Math.sqrt(Math.max(0,goal*goal-width*width))-d);
            double scale=Math.min(1,2.43/Math.hypot(out,width));
            for(int side:new int[]{first,-first}){
                Location wish=a.clone().add(scale*(ux*out+uz*side*width),0,scale*(uz*out-ux*side*width));
                if(!Traversal.loaded(wish) || s.survey.rejected(a,wish) || !Stride.inside(c,p,wish) ||
                        !Perch.guardRoom(c,wish) || Hunt.crowd(c,role,wish,false)>.36 ||
                        h.tactics.trapCost(wish,t)>0)continue;
                Location at=Traversal.across(c,a,wish);
                if(at==null || Math.abs(at.getY()-a.getY())>.60 || !c.motion.safeCombatPath(a,at) ||
                        Landing.touchesSculk(at) || Traversal.surface(c,at,.02,.02)==null ||
                        gap(c,eye,at)<Math.max(start+.03,radius+.08))continue;
                if(Math.abs((at.getX()-b.getX())*fz-(at.getZ()-b.getZ())*fx)<=half+.22)continue;
                h.turn=side;
                watchedAt=slip=cut=advance=-100;
                exit=at;
                return separate(c,s,a,nav,t);
            }
        }
        if(ready && h.chain>=2 && start<radius && p.getNoDamageTicks()<=p.getMaximumNoDamageTicks()/2 &&
                close.alongWall(c,s,p,a,b,role,nav,t,bite,first)){
            blocked=false;
            return true;
        }
        return false;
    }

    // Having a route to the enemy is not enough. A sword trained on the
    // approach can hit again before a grounded wolf crosses the gap.
    // Use the last observed blow, never the player's attack meter.
    private static boolean exposed(Companion c,double distance,double bite,double facing,boolean focused,
                           boolean missed,boolean axe,long since){
        if(distance<=bite+.12 || facing<=(focused?.49:.68))return false;
        double ticks=1+Math.ceil((distance-bite)/Pace.ground(c));
        if(missed && ticks<=9)return false;
        return since<0 || since+ticks>(axe?16:10);
    }

    // Crossing time must include the ground the opponent gives up.
    // A small yaw error is not an opening for the entire approach.
    static boolean tooSlow(double distance,double bite,double receding,long since,boolean axe,boolean missed,double speed){
        if(distance<=bite+.10 || receding<.075)return false;
        double ticks=1+Math.ceil((distance-bite)/Math.max(.01,speed-receding));
        if(missed && ticks<=9)return false;
        return since<0 || since+ticks>(axe?16:10);
    }

    private static boolean trackedRetreat(Companion c,Pack.State s,Player p,Location a,Location b,
                                          Pack.Role role,long t,double bite,double reach) {
        double rate=s.duel.openingRate(a,b,t);
        // A short pause or a small change of angle can hide the next
        // step. Keep the last observation only while the sword stays up.
        boolean recent=s.duel.recentRetreat(t);
        if(rate<.075 && (!recent || rate<-.05))return false;
        if(!Footwork.watched(c,p,a,reach) && !follows(c,p,a,reach) || p.isBlocking() || p.isInWater() ||
                !armed(c,s,p,a,t) || !Evasion.visible(c,p) ||
                s.evasion.pressured(t) || c.ownerSneaking() || c.reflex.leads(t))return false;
        // Backpedalling through a jump does not open a blade crossing.
        // A real platform, a drop or a climb still uses the terrain plan.
        double rise=b.getY()-a.getY();
        if(Math.abs(rise)>.95 && (rise<0 || rise>1.31 || Survey.supported(p,b) ||
                !Survey.supported(p,b.clone().subtract(0,rise,0))))return false;
        var h=s.enemy(p.getUniqueId());
        if(Pack.protectOwner(c,h,c.owner(),b,s.intent,t))return false;
        boolean axe=p.getInventory().getItemInMainHand().getType().name().endsWith("_AXE");
        if(rate>=.075)s.duel.rememberRetreat(t);
        return tooSlow(a.distance(b),bite,Math.max(rate,.075),t-h.direct,axe,role.habits.miss(t),Pace.ground(c));
    }

    // The centre may just leave the 60 degree cone while a shoulder
    // remains visible. Test the cone against the near edge of the body.
    private static boolean follows(Companion c,Player p,Location a,double reach){
        var eye=p.getEyeLocation();
        var line=a.toVector().subtract(eye.toVector()).setY(a.getY()+c.wolf.getHeight()*.5-eye.getY());
        double forward=eye.getDirection().dot(line);
        if(forward<=0 || line.lengthSquared()>(reach+1.45)*(reach+1.45))return false;
        double offset=Math.sqrt(Math.max(0,line.lengthSquared()-forward*forward));
        return offset*.866025403784-forward*.5<=c.wolf.getWidth()*.5;
    }

    // The weapon threatens a narrow line, not the entire half of the
    // arena the player is facing. Use observed yaw only, for a short
    // anticipation of a turn toward this wolf.
    static boolean inLine(double lateral,double ahead,double yawRate,double half){
        if(ahead<=0)return false;
        double limit=half+.22;
        if(Math.abs(lateral)<=limit)return true;
        double shift=Math.clamp(yawRate*ahead*1.35,-.59,.59);
        return Math.abs(lateral+shift)<=limit-.08;
    }

    // Project the box onto the vertical axis of the opponent's view.
    // Allow a small correction. A look well over the animal or down
    // at the ground should not start a lateral run in open space.
    static boolean level(double ahead,double drop,double height,double width,double degrees){
        double pitch=Math.toRadians(degrees),v=Math.sin(pitch),u=Math.cos(pitch);
        double centre=(drop-height*.5)*u-ahead*v;
        return Math.abs(centre)<=.5*height*Math.abs(u)+width*Math.abs(v)+.30+.04*ahead;
    }

    static boolean weapon(Companion c,Pack.State s,Player p,Location a,Location b,long t){
        return Math.abs(a.getY()-b.getY())<=.95 && armed(c,s,p,a,t);
    }

    static boolean armed(Companion c,Pack.State s,Player p,Location a,long t){
        if(Evasion.consuming(p) || !Evasion.opponent(c,p,a) || !p.hasLineOfSight(c.wolf))return false;
        var item=p.getInventory().getItemInMainHand();
        if(item==null)return false;
        String kind=item.getType().name();
        long age=t-s.enemy(p.getUniqueId()).direct;
        return kind.endsWith("_SWORD") || kind.endsWith("_AXE") || kind.equals("MACE") ||
                kind.endsWith("_SPEAR") || kind.equals("TRIDENT") ||
                age>=0 && age<=36 && !PvpTactics.isRangedWeapon(item.getType());
    }

    private final BridgeStep ridge=new BridgeStep();
    private java.util.UUID seenBlade;
    private long bladeAt=-100;

    // Briefly remember a visible blade while a block is in the hand.
    // This only delays a straight file entry. A turn still opens the lane.
    private boolean bridgeWeapon(Companion c,Pack.State s,Player p,Location a,Location b,long t){
        var item=p.getInventory().getItemInMainHand();
        if(item==null)return false;
        var type=item.getType();
        if(weapon(c,s,p,a,b,t)){
            if(type.name().endsWith("_SWORD") || type.name().endsWith("_AXE")){
                seenBlade=p.getUniqueId();bladeAt=t;
            }
            return true;
        }
        return seenBlade!=null && seenBlade.equals(p.getUniqueId()) && t>=bladeAt && t-bladeAt<=18 &&
                (type.isAir() || type.isBlock()) && !Evasion.consuming(p) &&
                Evasion.opponent(c,p,a) && p.hasLineOfSight(c.wolf);
    }

    boolean over(Companion c,Pack.State s,Player p,Location a,Pathfinder nav,long t){
        return ridge.keep(c,s,p,a,nav,t);
    }

    // A flat retreat cannot leave a pocket against the raised block.
    // Look behind only on an exposed strip and only outside bite range.
    boolean obstacle(Companion c,Pack.State s,Player p,Location a,Pathfinder nav,long t,
                     Disengage lost,boolean visible){
        if(over(c,s,p,a,nav,t))return true;
        if(!visible || p.getWorld()!=a.getWorld() || p.isInWater())return false;
        var b=p.getLocation();
        double f=flat(a,b);
        if(f>64 || Math.abs(a.getY()-b.getY())>.05 || !BridgeApproach.narrow(a,b))return false;
        double bite=Tactics.meleeReach(c.wolf.getWidth(),p.getWidth());
        if(f<=bite*bite || !bridgeWeapon(c,s,p,a,b,t) || ShoreApproach.water(b))return false;
        boolean x=Math.abs(a.getX()-b.getX())>=Math.abs(a.getZ()-b.getZ());
        double dir=Math.copySign(1,x?a.getX()-b.getX():a.getZ()-b.getZ());
        if(!BridgeStep.blockedAt(a,x,dir))return false;
        radius=reach(p);
        var role=Pack.role(p,c.ownerId);
        if(role.watch.warning(c,p,b,role,t,false)!=null)return false;
        double d=Math.sqrt(f);
        long age=t-s.enemy(p.getUniqueId()).direct;
        if(!lost.active(t,b,true)){
            if(d>radius+1.54)return false;
            var entry=b.clone().add((a.getX()-b.getX())*Math.min(1,(radius+.48)/d),0,
                    (a.getZ()-b.getZ())*Math.min(1,(radius+.48)/d));
            if((age<0 || age>16) && !aimed(c,s,p,entry,b,role,t,bite))return false;
        }
        if(!ridge.back(c,s,p,a,b,nav,t,x,dir))return false;
        watchedAt=slip=cut=last=-100;
        exit=bridgeStep=null;blocked=false;
        return true;
    }

    // A jump without a path should not re-open a measured sword lane.
    boolean vulnerable(Companion c,Pack.State s,Player p,Location a,Location b,Location pad,long t,double bite){
        if(!Hunt.inReach(c,p,pad,.35) || !bridgeWeapon(c,s,p,a,b,t))return false;
        var role=Pack.role(p,c.ownerId);
        radius=reach(p);
        double d=Math.max(.01,Math.sqrt(flat(a,b)));
        double step=Math.min(1,(radius+.48)/d);
        var at=b.clone().add((a.getX()-b.getX())*step,a.getY()-b.getY(),(a.getZ()-b.getZ())*step);
        return aimed(c,s,p,at,b,role,t,bite) || c.nextAttack>t+7 ||
                Duel.waitHit(c,p,1,role.positions.size()==1);
    }

    // Just enough separation for a short sidestep. Avoid a standing
    // order to orbit at a fixed radius.
    static double radial(double distance,double reach,double width){
        return Math.clamp(reach+.56-distance,-.48,Math.min(.18,width*.22));
    }
    private int lane;
    private long watchedAt=-100,slip=-100,cut=-100,advance=-100;
    private double previousGap;
    private java.util.UUID watched;
    private double bearing,initial;
    private boolean reversed;

    private Location slip(Companion c,Pack.State s,Player p,Location a,Location b,
                          Pack.Role role,boolean turn){
        double x=a.getX()-b.getX(),z=a.getZ()-b.getZ(),d=Math.hypot(x,z);
        if(d<.01)return null;
        double ux=x/d,uz=z/d;
        Location eye=p.getEyeLocation();
        double start=gap(c,eye,a);
        for(double width:new double[]{turn?.82:.96,.69,.52}){
            double away=radial(d,radius,width);
            for(int side:new int[]{lane,-lane}){
                double dx=ux*away+uz*side*width,dz=uz*away-ux*side*width;
                Location wish=a.clone().add(dx,0,dz);
                if(!outward(x,z,dx,dz,radius+.56) || s.survey.rejected(a,wish) ||
                        !Traversal.loaded(wish) || !Stride.inside(c,p,wish) || !Perch.guardRoom(c,wish) ||
                        Hunt.crowd(c,role,wish,false)>.36)continue;
                Location at=Traversal.across(c,a,wish);
                if(at==null || Math.abs(at.getY()-a.getY())>.60 || Landing.touchesSculk(at) ||
                        Traversal.surface(c,at,.02,.02)==null ||
                        gap(c,eye,at)<Math.min(start+.02,radius+.12))continue;
                lane=side;
                return at;
            }
        }
        return null;
    }

    // A short dodge, an optional change of foot if the sword tracks it,
    // and one direct diagonal through a checked shoulder. Keep that side
    // during the cut so camera motion cannot restart the dodge every tick.
    private boolean approach(Companion c,Pack.State s,Player p,Location a,Location b,
                             Pack.Role role,Pathfinder nav,long t,double bite){
        double d=Math.sqrt(flat(a,b));
        if(d<.01 || s.survey.trap(a,b))return retreat(c,s,p,a,b,nav,t);
        double yaw=Math.toRadians(b.getYaw());
        var front=new org.bukkit.util.Vector(-Math.sin(yaw),0,Math.cos(yaw));
        double along=Hunt.along(a,b,front),lateral=Hunt.across(a,b,front);
        var h=s.enemy(p.getUniqueId());
        boolean start=!p.getUniqueId().equals(watched) || t-watchedAt>4 || t<watchedAt ||
                h.direct>watchedAt || lane==0;
        double yawRate=start || t==watchedAt?0:Math.IEEEremainder(yaw-bearing,2*Math.PI)/(t-watchedAt);
        if(start){
            watched=p.getUniqueId();slip=cut=-100;reversed=false;
            lane=Hunt.side(c,s,role,a,b,front);
            if(lane==0)lane=1;
        }
        watchedAt=t;bearing=yaw;
        long age=t-h.direct;
        boolean axe=p.getInventory().getItemInMainHand().getType().name().endsWith("_AXE");
        double width=.5*c.wolf.getWidth()*(Math.abs(front.getX())+Math.abs(front.getZ()));
        boolean risk=d<=radius+1.15 &&
                exposed(c,a.distance(b),bite,along/d,age<=36 || role.habits.focused(c.wolf.getUniqueId(),t),
                        role.habits.miss(t),axe,age) &&
                inLine(lateral,along,yawRate,width) &&
                level(along,p.getEyeLocation().getY()-a.getY(),c.wolf.getHeight(),width,b.getPitch());
        // Do not start a second outward dodge in the final strides
        // of a checked entry while the player is already losing aim.
        // A fresh hit, a stall or an obstacle cancels this immediately.
        double gap=a.distance(b);
        boolean finish=!start && advance>=t-2 && advance<t && h.direct<advance && previousGap-gap>.018 &&
                gap<=bite+.85 && Math.abs(lateral)>.22;
        // A turning head can be following the sidestep perfectly. Recheck
        // the line before crossing the reach boundary even during a cut.
        boolean tracked=risk && Math.abs(lateral)<.19 && d>bite+.45;
        if((t>=cut || tracked) && risk && !finish){
            if(slip<0){
                slip=t;initial=yaw;reversed=false;
                if(Math.abs(lateral)>.15)lane=lateral>0?1:-1;
                else if(Math.abs(yawRate)>.035)lane=yawRate>0?1:-1;
            }
            double turn=Math.IEEEremainder(yaw-initial,2*Math.PI);
            if(!reversed && t-slip>=2 && lane*turn<-.10 && Math.abs(lateral)<width+.12){
                lane=-lane;reversed=true;
            }
            if(t-slip<(reversed?5:3)){
                exit=slip(c,s,p,a,b,role,reversed);
                if(exit!=null)return separate(c,s,a,nav,t);
            }
            // If still looking straight down both lines, do not feed a
            // stationary sword or repeat the same sidestep around the arena.
            if(tracked || Math.abs(lateral)<.23 && Math.abs(yawRate)<.03 && d>bite+.45){
                // In a corner there may be no separating step. Never
                // stand still there if an open shoulder is reachable.
                slip=cut=-100;exit=away(c,s,p,a,b,p.getEyeLocation());
                if(exit!=null)return separate(c,s,a,nav,t);
            }
        }
        if(t>=cut){
            if(Math.abs(lateral)>.33)lane=lateral>0?1:-1;
            if(slip>=0 || risk)cut=t+7;
            slip=-100;
        }
        if(close.cut(c,s,p,a,b,role,nav,t,bite,lane,finish)){
            advance=t;previousGap=gap;
            blocked=false;return true;
        }
        cut=-100;
        if(risk || d>bite+.6)return retreat(c,s,p,a,b,nav,t);
        blocked=false;
        return close.follow(c,s,p,a,b,role,nav,t,bite,false);
    }

    // A player fenced in by four full cubes may be reachable from
    // the top of one of them. Never request a path down into the cell.
    private Location rim(Companion c,Pack.State s,Player p,Location a,Location b,Pack.Role role,double bite){
        if(Math.abs(a.getY()-b.getY())>.04 || Math.abs(b.getY()-b.getBlockY())>.01 ||
                !Traversal.loaded(b) || !Survey.supported(p,b))return null;
        Location middle=b.toBlockLocation().add(.5,0,.5),best=null;
        double score=Double.POSITIVE_INFINITY;
        for(int i=0;i<4;i++){
            var side=middle.clone().add(i==0?1:i==1?-1:0,0,i==2?1:i==3?-1:0);
            if(!Traversal.loaded(side) || !Survey.plug(side.getBlock()))return null;
            Location top=side.add(0,1,0);
            if(top.distanceSquared(b)>bite*bite || !Stride.dry(c,p,top,null) ||
                    !LowStep.overhead(c,top.clone().subtract(0,1,0),top,top.getY()) ||
                    !Perch.guardRoom(c,top) || !Survey.line(c,p,top) || Landing.touchesSculk(top) ||
                    s.enemy(p.getUniqueId()).tactics.trapCost(top,c.app.time)>0)continue;
            double cost=a.distance(top)+1.4*Hunt.crowd(c,role,top,false);
            if(cost<score){score=cost;best=top;}
        }
        return best;
    }

    private Location lip;
    private java.util.UUID observer;
    private long left=-100;

    private boolean watching(Companion c,Pack.State s,Player p,Location a,Location b,
                             Pack.Role role,long t,double bite){
        if(lip==null)return false;
        if(t>=left && t-left<=24 && p.getUniqueId().equals(observer) && a.getWorld()==lip.getWorld() &&
                flat(a,lip)<6.25 && a.getY()<lip.getY()-.6 && Math.abs(lip.getY()-b.getY())<.06 &&
                gap(c,p.getEyeLocation(),a)>radius+.08 && !c.hazardAt(a) &&
                Traversal.surface(c,a,.02,.02)!=null && !s.survey.trap(a,a) &&
                weapon(c,s,p,lip,b,t) && aimed(c,s,p,lip,b,role,t,bite) &&
                laneEnd(c,p,lip,b,bite)!=null)return true;
        lip=null;return false;
    }

    // Inside a one-wide approach both rear hips may be inside solid
    // walls. A nearer point on the same floor can already reach the bite.
    private Location laneEnd(Companion c,Player p,Location a,Location b,double bite){
        double dx=a.getX()-b.getX(),dz=a.getZ()-b.getZ();
        boolean x=Math.abs(dx)>=Math.abs(dz);
        double dy=a.getY()-b.getY(),side=(x?b.getBlockZ():b.getBlockX())+.5;
        double lateral=side-(x?b.getZ():b.getX());
        if(Math.abs(dy)>.95 || Math.abs(side-(x?a.getZ():a.getX()))>1.25 ||
                Math.abs(a.getY()-a.getBlockY())>.01)return null;
        double reach=Math.sqrt(Math.max(0,(bite-.18)*(bite-.18)-dy*dy-lateral*lateral));
        if(reach<.72)return null;
        double span=Math.copySign(reach,x?dx:dz);
        var end=new Location(a.getWorld(),x?b.getX()+span:side,a.getY(),x?side:b.getZ()+span);
        var left=end.clone().add(x?0:1,0,x?1:0);
        if(!Traversal.loaded(left) || !Survey.plug(left.getBlock()))return null;
        var right=end.clone().add(x?0:-1,0,x?-1:0);
        if(!Traversal.loaded(right) || !Survey.plug(right.getBlock()) ||
                !Stride.dry(c,p,end,null) || !Perch.guardRoom(c,end) || !Survey.line(c,p,end))return null;
        return end;
    }

    boolean aimed(Companion c,Pack.State s,Player p,Location at,Location b,
                          Pack.Role role,long t,double bite){
        double x=at.getX()-b.getX(),z=at.getZ()-b.getZ(),d=Math.hypot(x,z);
        if(d<.01 || d>radius+1.15)return false;
        double angle=Math.toRadians(b.getYaw()),fx=-Math.sin(angle),fz=Math.cos(angle);
        double along=x*fx+z*fz;
        long age=t-s.enemy(p.getUniqueId()).direct;
        boolean axe=p.getInventory().getItemInMainHand().getType().name().endsWith("_AXE");
        double half=.5*c.wolf.getWidth()*(Math.abs(fx)+Math.abs(fz));
        return exposed(c,at.distance(b),bite,along/d,age<=36 || role.habits.focused(c.wolf.getUniqueId(),t),
                       role.habits.miss(t),axe,age) && inLine(x*fz-z*fx,along,0,half) &&
                level(along,p.getEyeLocation().getY()-at.getY(),c.wolf.getHeight(),half,b.getPitch());
    }

    private boolean enter(Companion c,Pack.State s,Player p,Location a,Location b,Location end,
                          Pack.Role role,Pathfinder nav,long t,double bite){
        if(s.survey.trap(a,end) || s.survey.rejected(a,end) || Hunt.crowd(c,role,end,false)>.36 ||
                s.enemy(p.getUniqueId()).tactics.trapCost(end,t)>0)return false;
        boolean x=Math.abs(a.getX()-b.getX())>=Math.abs(a.getZ()-b.getZ());
        Location line=new Location(a.getWorld(),x?a.getX():end.getX(),a.getY(),x?end.getZ():a.getZ());
        // Evaluate stepping back onto the aimed line as well as the
        // current shoulder. Don't alternate a dodge and its exact undo.
        if((aimed(c,s,p,a,b,role,t,bite) || aimed(c,s,p,line,b,role,t,bite)) && c.resolve.holds(c,t)){
            double dx=x?Math.copySign(1,a.getX()-b.getX()):0;
            double dz=x?0:Math.copySign(1,a.getZ()-b.getZ());
            var out=Disengage.down(c,s,p,a,a.clone().add(dx*1.36,0,dz*1.36));
            if(out!=null && gap(c,p.getEyeLocation(),out)>radius+.12 &&
                    Hunt.crowd(c,role,out,false)<=.36){
                observer=p.getUniqueId();lip=a.clone();left=t;
                exit=out;return separate(c,s,a,nav,t);
            }
            return retreat(c,s,p,a,b,nav,t);
        }
        Location aim=end;
        if(!close.safe(c,s,p,a,b,end,bite)){
            if(flat(a,line)<.01 || !Stride.inside(c,p,line) || !Perch.guardRoom(c,line) ||
                    s.survey.rejected(a,line) || Landing.touchesSculk(line) ||
                    Hunt.crowd(c,role,line,false)>.36 ||
                    s.enemy(p.getUniqueId()).tactics.trapCost(line,t)>0)return false;
            Location at=Traversal.across(c,a,line);
            if(at==null || Math.abs(at.getY()-line.getY())>.02 || !close.safe(c,s,p,at,b,end,bite))return false;
            aim=at;
        }
        if(!close.steer(c,s,a,aim,nav,t,0))return false;
        advance=t;previousGap=a.distance(b);blocked=false;
        return true;
    }

    void carry(Companion c,Pack.State s,long now){
        var w=c.wolf;
        if(!(w.getTarget() instanceof Player p) || !p.getUniqueId().equals(s.foe))return;
        var h=s.enemies.get(s.foe);
        if(!w.isOnGround()){
            if(h!=null && h.pushed==h.direct && now>=h.direct && now-h.direct<16)h.airborne=now;
            return;
        }
        if(!s.controlling || s.goal!=null ||
                w.getPathfinder().hasPath() || w.isInWater() || w.isInLava() ||
                w.getFireTicks()>0 || w.isLeashed() || w.isInsideVehicle() || w.isSitting() ||
                c.escape!=null || c.kite!=null || c.transferring || c.restricted || c.motion.airborne() ||
                c.diving.active || c.retreating || c.returningHome || c.emergencyRescue || c.intercept!=null ||
                !c.free() || !c.canFight() || p.getWorld()!=w.getWorld() ||
                c.returningToOwner || now<c.recallUntil)return;
        Location a=w.getLocation();
        // A goal can skip the first grounded tick. Only use that tick
        // for an aimed, confirmed melee push with no other path to run.
        // Recovery and the first possible bite stay with PvpTrackGoal.
        if(h!=null && h.airborne==now-1 && h.pushed==h.direct && last<now &&
                h.ownBite<h.direct && !s.avoiding && !s.evasion.pressured(now) &&
                PvpManeuvers.state(c).restUntil>now && !p.isInWater() && w.hasLineOfSight(p) &&
                Precision.controlled(w) && PursuitPolicy.chasing(c,p) && Stride.inside(c,p,a) &&
                Traversal.pad(c,a)!=null && PvpTactics.aimedHazardBlock(p)==null){
            var role=Pack.role(p,c.ownerId);
            var b=p.getLocation();
            double bite=Tactics.meleeReach(w.getWidth(),p.getWidth());
            if(role.positions.size()==1 && !ShoreApproach.water(b) && Stride.inside(c,p,b) &&
                    a.distanceSquared(b)>(bite+.12)*(bite+.12) &&
                    (c.sitHome!=null && !c.bag.hasFood() || w.getHealth()>c.maxHP()*c.app.cfg.retreat)){
                radius=reach(p);
                if(breakLine(c,s,p,a,b,role,w.getPathfinder(),now,bite,c.nextAttack<=now+1))return;
            }
        }
        if(h!=null && h.direct>last && blocked)return;
        if(!blocked){close.carry(c,s,p,a,now);return;}
        if(last!=now-1 || exit==null || a.getWorld()!=exit.getWorld() || flat(a,exit)<.27)return;
        if(exit==bridgeStep){
            Location target=p.getLocation();
            double bite=Tactics.meleeReach(w.getWidth(),p.getWidth());
            if(p.isInWater() || ShoreApproach.water(target) || !w.hasLineOfSight(p) ||
                    !bridgeWeapon(c,s,p,a,target,now) || s.evasion.pressured(now) || flat(a,target)<=bite*bite ||
                    PvpTactics.aimedHazardBlock(p)!=null || !Stride.inside(c,p,a) || !Stride.inside(c,p,target))return;
            var role=Pack.role(p,c.ownerId);
            boolean ready=c.nextAttack<=now && !Duel.waitHit(c,p,1,role.positions.size()==1);
            var checked=BridgeApproach.choose(c,s,p,a,target,role,now,bite,radius,this,ready);
            if(checked!=null && checked.distanceSquared(exit)<.49)Precision.steer(w,checked,Pace.WALK);
            return;
        }
        Location b=p.getLocation();
        if(outward(a.getX()-b.getX(),a.getZ()-b.getZ(),exit.getX()-a.getX(),exit.getZ()-a.getZ(),radius+.56) &&
                !s.survey.rejected(a,exit) && Traversal.across(c,a,exit)!=null && Stride.inside(c,p,exit))
            Precision.steer(w,exit,Pace.WALK);
    }
    // A post or tip can support one paw above an adjacent full block.
    // Neither counts as a new standing destination.
    // Reuse the swept dismount check, aimed away from the weapon.
    private Location offPost(Companion c,Pack.State s,Player p,Location a,Location b,Location eye){
        if(a.getY()-a.getBlockY()<.01)return Brink.down(c,s,p,a,b);
        var post=Traversal.perch(c,a);
        if(post==null)return null;
        double x=a.getX()-b.getX(),z=a.getZ()-b.getZ();
        double start=gap(c,eye,a),heading=Math.atan2(z,x);
        for(double turn:new double[]{0,.61,-.61,1.22,-1.22,Math.PI/2,-Math.PI/2}){
            double ux=Math.cos(heading+turn),uz=Math.sin(heading+turn);
            for(double size:new double[]{.82,1.18,.52}){
                Location step=Traversal.dismount(c,a,a.clone().add(ux*size,0,uz*size),post);
                if(step==null || step.getY()>a.getY()-.12 || !Stride.inside(c,p,step) ||
                        !Perch.guardRoom(c,step) || s.survey.rejected(a,step) ||
                        gap(c,eye,step)<Math.min(start+.02,radius+.10))continue;
                return step;
            }
        }
        return null;
    }
    boolean retreat(Companion c,Pack.State s,Player p,Location a,Location b,Pathfinder nav,long t){
        Location eye=p.getEyeLocation();
        boolean keep=blocked && t-last<=2 && s.enemy(p.getUniqueId()).direct<=last &&
                exit!=null && exit.getWorld()==a.getWorld() &&
                flat(a,exit)>.40 && gap(c,eye,exit)>gap(c,eye,a)+.18 &&
                outward(a.getX()-b.getX(),a.getZ()-b.getZ(),exit.getX()-a.getX(),exit.getZ()-a.getZ(),radius+.56) &&
                !s.survey.rejected(a,exit) && Traversal.across(c,a,exit)!=null && Stride.inside(c,p,exit);
        if(!keep)exit=away(c,s,p,a,b,eye);
        if(exit==null)exit=offPost(c,s,p,a,b,eye);
        if(exit==null && !nav.hasPath() && b.getY()>=a.getY() && b.getY()-a.getY()<=1.36)
            exit=StairExit.choose(c,s,p,a,b,false);
        if(exit==null && s.support.waiting(c,s,p,a,b,nav,t,radius)){
            blocked=false;return true;
        }
        return separate(c,s,a,nav,t);
    }
    private boolean separate(Companion c,Pack.State s,Location a,Pathfinder nav,long t){
        last=t;blocked=true;s.next=0;s.stride.reset();s.flank=s.avoiding=false;
        Pack.hold(s,nav);
        s.precision.fine.clearGuide();
        Precision.steer(c.wolf,exit==null?a:exit,Pace.WALK);
        return true;
    }

    boolean guard(Companion c,Pack.State s,Player p,Location a,Pathfinder nav,long t){
        var wolf=c.wolf;
        if(!Precision.controlled(wolf) || wolf.getTarget()!=p || !c.free() || !c.canFight() ||
                wolf.isInWater() || wolf.isInLava() || c.restricted || c.transferring ||
                c.escape!=null || c.kite!=null || c.retreating || c.returningHome ||
                wolf.isSitting() || wolf.isLeashed() || wolf.isInsideVehicle() ||
                c.diving.active || c.motion.airborne() || !wolf.isOnGround() || wolf.getFireTicks()>0 ||
                c.emergencyRescue || wolf.getWidth()>1 || wolf.getHeight()>1.5)return false;
        var b=p.getLocation();
        if(a.getWorld()!=b.getWorld())return false;
        double f=flat(a,b);
        if(f>196)return false;
        radius=reach(p);
        boolean near=f<=(radius+1.96)*(radius+1.96);
        boolean narrow=f<=100 && f>1 && BridgeApproach.narrow(a,b);
        if(!near && !narrow || !Stride.inside(c,p,a) || !Stride.inside(c,p,b))return false;
        double bite=Tactics.meleeReach(wolf.getWidth(),p.getWidth());
        var role=Pack.role(p,c.ownerId);
        boolean visible=wolf.hasLineOfSight(p);
        double dy=b.getY()-a.getY();
        if(visible && role.watch.warning(c,p,b,role,t,dy>=1.72)!=null)return false;
        double facing=Hunt.along(a,b,b.getDirection().setY(0))/Math.max(.01,Math.sqrt(f));
        boolean ready=c.nextAttack<=t && !Duel.waitHit(c,p,facing,role.positions.size()==1);
        boolean held=near && close.attached(p,a,b,t,bite,visible,s.enemy(p.getUniqueId()));
        // On a single file an opponent turning back can cover both
        // shoulders. Make room down the checked centre before rejoining
        // the queue. Never cut off a ready bite or an owner rescue.
        // At the edge of a swim, finish getting ashore before changing direction.
        if(t-s.wetLast>12 && narrow && visible && f<(radius+.72)*(radius+.72) && (f>bite*bite || !ready) &&
                !p.isInWater() && !ShoreApproach.water(b) && Footwork.watched(c,p,a,radius) &&
                bridgeWeapon(c,s,p,a,b,t)){
            var clear=BridgeApproach.withdraw(c,s,p,a,b,t,radius);
            if(clear!=null){
                watchedAt=slip=cut=-100;
                exit=clear;bridgeStep=null;
                return separate(c,s,a,nav,t);
            }
        }
        Location deck=held?null:NarrowLane.middle(c,a);
        if(deck!=null){
            watchedAt=slip=cut=-100;
            exit=deck;bridgeStep=null;
            return separate(c,s,a,nav,t);
        }
        if(!held && visible && f>bite*bite && f<=(radius+3)*(radius+3) &&
                !p.isInWater() && !s.evasion.pressured(t)){
            var wait=StepAcross.waitOut(c,s,p,a,b,t,bite,radius,this);
            if(wait!=null){
                watchedAt=slip=cut=-100;
                exit=wait;bridgeStep=null;
                return separate(c,s,a,nav,t);
            }
        }
        if(narrow && !held && visible && f>bite*bite && !p.isInWater() && !ShoreApproach.water(b) &&
                bridgeWeapon(c,s,p,a,b,t) && !s.evasion.pressured(t)){
            Location file=BridgeApproach.choose(c,s,p,a,b,role,t,bite,radius,this,ready);
            if(file==null && BridgeStep.facing(c,s,p,a,b,role,t,bite,radius,this))file=a;
            if(file!=null){
                watchedAt=slip=cut=-100;
                // Once stopped, tiny corrections to the middle can send
                // MoveControl past it and start another turn every tick.
                if(exit!=null && exit==bridgeStep && last<=t && t-last<=2 &&
                        exit.getWorld()==a.getWorld() && flat(a,file)<.19*.19 &&
                        flat(a,exit)<.32*.32)file=a;
                exit=bridgeStep=file;
                return separate(c,s,a,nav,t);
            }
        }
        if(!near)return false;
        boolean water=p.isInWater() || ShoreApproach.water(b);
        // Bank already preserves a bite from solid ground and validates a
        // wading exit. Never leave that spot merely because a hit landed.
        if(held && water){blocked=false;return false;}
        if(!water && !held && visible && f>bite*bite &&
                trackedRetreat(c,s,p,a,b,role,t,bite,radius)) {
            watchedAt=slip=cut=advance=-100;
            return retreat(c,s,p,a,b,nav,t);
        }
        if(held){
            watchedAt=slip=cut=-100;
            boolean contact=a.distanceSquared(b)<=bite*bite;
            // A recent bite is not permission to chase a recoil through the sword.
            // Keep contact on the far shoulder, or get out if neither side is open.
            if(!ready && !water && weapon(c,s,p,a,b,t) && Footwork.watched(c,p,a,radius)
                    && !Pack.protectOwner(c,s.enemy(p.getUniqueId()),c.owner(),b,s.intent,t)){
                if(contact && close.follow(c,s,p,a,b,role,nav,t,bite,true,true)){
                    blocked=false;return true;
                }
                return retreat(c,s,p,a,b,nav,t);
            }
            if(contact && s.survey.move(c,s,p,a,b,role,t,bite,true)){blocked=false;return true;}
            if(close.follow(c,s,p,a,b,role,nav,t,bite,true)){blocked=false;return true;}
            if(contact){blocked=false;return false;}
        }
        if(!water && !held && f>bite*bite){
            if(s.survey.descend(c,s,p,a,t) || s.survey.unbox(c,s,p,a,b,t)){blocked=false;return true;}
        }
        if(!water && !held && visible && breakLine(c,s,p,a,b,role,nav,t,bite,ready))return true;
        // Between two bites the wolf keeps out of the weapon's reach. In a
        // narrow way that lets a fleeing enemy go and blocks the wolves behind.
        if(!held && c.resolve.presses(t) && NarrowLane.unsafe(a)){blocked=false;return false;}
        if(!ready)return retreat(c,s,p,a,b,nav,t);
        if(water){
            blocked=false;
            return false;
        }
        boolean wary=visible && s.survey.wary(s,p,a,b,t);
        // The foot of an elevated platform can be well inside melee
        // range even though the only safe stairs start on another side.
        if(!held && !wary && dy>bite && dy<=8 && Survey.supported(p,b) &&
                (s.stride.keep(c,s,p,a,nav,null,Stride.Kind.SUMMIT) ||
                 visible && role.watch.probe(c,s,p,a,b,nav,t,role.watch.lead(c,p,b,role,t)))){
            blocked=false;return true;
        }
        if(!held && visible && watching(c,s,p,a,b,role,t,bite)){
            exit=null;return separate(c,s,a,nav,t);
        }
        boolean straight=visible && !wary && direct(c,p,a,b,bite);
        boolean armed=visible && !wary && weapon(c,s,p,a,b,t);
        Location end=armed && !held && a.distanceSquared(b)>bite*bite?laneEnd(c,p,a,b,bite):null;
        Location rim=!held && visible && !wary && f>bite*bite && end==null?rim(c,s,p,a,b,role,bite):null;
        boolean footwork=straight && armed;
        if(!footwork)watchedAt=slip=cut=-100;
        s.survey.checking=!straight;
        boolean handled;
        try{handled=s.survey.move(c,s,p,a,b,role,t,bite,visible,footwork || end!=null || rim!=null);}
        finally{s.survey.checking=false;}
        if(handled){blocked=false;return true;}
        if(rim!=null && !s.survey.trap(a,a)){
            if(armed && aimed(c,s,p,a,b,role,t,bite))return retreat(c,s,p,a,b,nav,t);
            if(s.goal!=null && s.goal.getWorld()==a.getWorld() && s.goal.distanceSquared(rim)<.05 &&
                    s.stride.keep(c,s,p,a,nav,null,Stride.Kind.SUMMIT)){
                blocked=false;return true;
            }
            if(t>=probe && c.app.paths<c.app.cfg.pathBudget){
                probe=t+5;
                if(s.stride.issue(c,s,p,a,nav,null,rim,Stride.Kind.SUMMIT,10)){
                    blocked=false;return true;
                }
            }
            return retreat(c,s,p,a,b,nav,t);
        }
        if((end!=null || footwork || straight) && Hunt.trail(c,s,p,a,b,role,nav,t,bite)){blocked=false;return true;}
        if(end!=null && enter(c,s,p,a,b,end,role,nav,t,bite))return true;
        if(footwork){
            // Leave space for the closer packmate while starting out.
            if(f>3.46*3.46 && role.positions.size()>1 && Exchange.move(c,s,p,a,nav,t,null)){
                blocked=false;return true;
            }
            return approach(c,s,p,a,b,role,nav,t,bite);
        }
        if(straight){
            blocked=false;
            return close.follow(c,s,p,a,b,role,nav,t,bite,false);
        }
        if(!wary && !s.survey.trap(a,b) && climb(c,s,p,a,b,nav,t,bite)){blocked=false;return true;}
        return retreat(c,s,p,a,b,nav,t);
    }
}
