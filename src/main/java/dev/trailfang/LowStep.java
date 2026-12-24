package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Speleothem;
import org.bukkit.entity.Wolf;
import org.bukkit.util.BoundingBox;

/** A low obstacle is a possible route across the ground. It does not
 * grant a higher step. Request one ordinary jump near a checked lip. */
final class LowStep {
    static final double RISE=.9999;
    private static final NamespacedKey KEY=new NamespacedKey("trailfang","low_step");
    private long jumped=-100;
    private Location landing;
    final StepAcross crossing=new StepAcross();

    static boolean shortRise(double rise){return rise>.60001 && rise<=RISE;}
    static boolean point(Block b){
        return b.getType()==Material.POINTED_DRIPSTONE &&
                b.getBlockData() instanceof Speleothem p && p.getVerticalDirection()==BlockFace.UP &&
                p.getThickness()==Speleothem.Thickness.TIP && !p.isWaterlogged();
    }
    static boolean low(Block b,BoundingBox box){
        Material m=b.getType();
        if(box.getMaxY()>RISE || b.isLiquid() || ShoreApproach.waterBlock(b))return false;
        if(m==Material.POINTED_DRIPSTONE)return point(b);
        // A narrow post on the base of a brewing stand still lifts a paw.
        // The sweep checks headroom and solid ground beneath the entire step.
        return m!=Material.BAMBOO && m!=Material.BAMBOO_SAPLING && !Landing.danger(m);
    }
    // The ordinary landing check deliberately rejects pointed dripstone.
    // A wolf already resting on a dry tip can recover from the same
    // attacker's push without choosing this point as a path or rest pad.
    static boolean settled(Companion c,org.bukkit.entity.Player p,Location at,long t,long knock){
        if(t-knock<5 || t-knock>=40 || !Traversal.loaded(at) || Math.abs(at.getY()-at.getBlockY()-.6875)>.002 ||
                !eligible(c) || c.intercept!=null || t<c.recallUntil || !PursuitPolicy.chasing(c,p) ||
                !Evasion.threat(c,p,at) || !Evasion.visible(c,p))return false;
        var state=Pack.data.get(c);
        var h=state==null?null:state.enemies.get(p.getUniqueId());
        // Pincer pairs a push with a direct hit. A later hit can update
        // direct without creating a new impulse or changing this lock.
        if(h==null || h.pushed!=knock || h.direct<knock || h.direct>t || h.ownBite>=knock)return false;
        var w=c.wolf;
        var v=w.getVelocity();
        if(!(Math.abs(v.getY())<.10 && v.getX()*v.getX()+v.getZ()*v.getZ()<.10*.10))return false;
        Location goal=p.getLocation();
        double bite=Tactics.meleeReach(w.getWidth(),p.getWidth());
        if(at.distanceSquared(goal)>bite*bite || !Traversal.loaded(goal) || !Survey.supported(p,goal) ||
                !Survey.line(c,p,at) || Landing.touchesSculk(at))return false;
        var box=Traversal.perch(c,at);
        if(box==null || !point(at.getWorld().getBlockAt(Location.locToBlock(box.getCenterX()),
                at.getBlockY(),Location.locToBlock(box.getCenterZ()))))return false;
        return Traversal.surface(c,at,.002,.002,true,true)!=null && !h.disengage.active(t,goal,true);
    }

    // Remove only the obsolete key if an earlier version left it on a live wolf.
    static void clear(Wolf w){
        var height=w.getAttribute(Attribute.STEP_HEIGHT);
        if(height!=null && height.getModifier(KEY)!=null)height.removeModifier(KEY);
    }
    // A precise approach may intentionally end with a paw on a low,
    // upright tip. This only permits an already requested vanilla jump.
    // It does not turn points into normal navigation or resting surfaces.
    static boolean pointRise(Companion c,Location at,Location turn,Location target){
        if(turn==null || target==null || at.getWorld()!=turn.getWorld() ||
                at.getWorld()!=target.getWorld() || Math.abs(turn.getY()-at.getY()-.6875)>.002 ||
                Math.abs(at.getY()-at.getBlockY())>.002 || target.getY()-at.getY()<=1.01 ||
                OwnerIntent.horizontalSquared(at,turn)>1.45*1.45 ||
                !eligible(c) || c.retreating || c.returningHome || c.returningToOwner ||
                c.app.time<c.recallUntil || c.intercept!=null || c.wolf.getPathfinder().hasPath() ||
                !Traversal.loaded(at) || !Traversal.loaded(turn) || !Traversal.loaded(target))return false;
        var w=c.wolf;
        var p=w.getTarget() instanceof org.bukkit.entity.Player player?player:null;
        double bite=Tactics.meleeReach(w.getWidth(),p==null?.6:p.getWidth());
        if(turn.distanceSquared(target)>bite*bite || at.distanceSquared(target)<=bite*bite)return false;
        if(p!=null){
            if(!PursuitPolicy.chasing(c,p) || !c.canFight())return false;
            Location center=p.getLocation();
            if(center.getY()-at.getY()<=1.01 || turn.distanceSquared(center)>bite*bite ||
                    !Traversal.loaded(center) || !Survey.supported(p,center) || !Survey.line(c,p,turn))return false;
        }
        var box=Traversal.perch(c,turn);
        if(box==null || !point(at.getWorld().getBlockAt(Location.locToBlock(box.getCenterX()),
                at.getBlockY(),Location.locToBlock(box.getCenterZ()))))return false;
        var jump=w.getAttribute(Attribute.JUMP_STRENGTH);
        var fall=w.getAttribute(Attribute.SAFE_FALL_DISTANCE);
        var gravity=w.getAttribute(Attribute.GRAVITY);
        if(jump!=null && Math.abs(jump.getValue()-.42)>.001 || fall!=null && fall.getValue()<3 ||
                gravity!=null && Math.abs(gravity.getValue()-.08)>.001 ||
                w.hasPotionEffect(org.bukkit.potion.PotionEffectType.JUMP_BOOST) ||
                w.hasPotionEffect(org.bukkit.potion.PotionEffectType.LEVITATION))return false;
        var state=Pack.data.get(c);
        if(!Bypass.within(c,turn) || !Perch.guardRoom(c,turn) || state!=null && state.survey.rejected(at,turn) ||
                Landing.touchesSculk(turn) || !overhead(c,at,turn,turn.getY()) ||
                Traversal.surface(c,at,.01,.01)==null)return false;
        Location step=Traversal.across(c,at,turn);
        return step!=null && step.distanceSquared(turn)<.0001 &&
                Traversal.dismount(c,turn,at,box)!=null;
    }

    // The legacy full-block helper also sees the bounding box of a chest,
    // honey, or a block above a shallow starting step. Keep fractional
    // rises out of its three-tick step-height assist.
    static boolean platform(Location top,Companion c,Location from,Location target){
        var block=top.getBlock().getRelative(BlockFace.DOWN);
        if(block.getBoundingBox().getMaxY()-from.getY()<1-1e-5){
            var state=Pack.data.get(c);
            if(state!=null)state.footstep.approach(c,from,target);
            return false;
        }
        return Landing.platform(top) || Traversal.leafPad(c,top);
    }

    private static boolean eligible(Companion c){
        var w=c.wolf;
        return w.isOnGround() && w.isValid() && !w.isDead() && w.isAware() && w.hasAI() &&
                !w.isSitting() && !w.isLeashed() && !w.isInsideVehicle() && w.getPassengers().isEmpty() &&
                !w.isInWater() && !w.isInLava() && w.getFireTicks()<=0 && !c.restricted &&
                !c.transferring && !c.motion.airborne() && !c.diving.active && !c.emergencyRescue &&
                c.escape==null && c.kite==null && c.free() && !c.ownerSneaking();
    }

    // Check the height of the whole body at the apex above the leading
    // and trailing paws. The animal may arrive at a lip already moving.
    static boolean overhead(Companion c,Location start,Location end,double top){
        return clearance(c,start,end,top,start.getY()+1.30+c.wolf.getHeight());
    }

    static boolean clearance(Companion c,Location start,Location end,double top,double ceiling){
        return clearance(c,start,end,top,ceiling,false);
    }

    static boolean clearance(Companion c,Location start,Location end,double top,double ceiling,boolean water){
        double x=start.getX(),z=start.getZ(),dx=end.getX()-x,dz=end.getZ()-z;
        double half=c.wolf.getWidth()*.5-1e-5;
        var world=start.getWorld();
        if(ceiling>=world.getMaxHeight())return false;
        for(int i=Location.locToBlock(Math.min(x,x+dx)-half);i<=Location.locToBlock(Math.max(x,x+dx)+half);i++)
            for(int k=Location.locToBlock(Math.min(z,z+dz)-half);k<=Location.locToBlock(Math.max(z,z+dz)+half);k++){
                if(!world.isChunkLoaded(i>>4,k>>4))return false;
                for(int j=Location.locToBlock(top)-1;j<=Location.locToBlock(ceiling);j++){
                    var cell=CollisionPlane.sample(world,i,j,k);
                    if(cell.air)continue;
                    if(cell.liquid && (!water || cell.type!=Material.WATER) && j>=Location.locToBlock(top) &&
                            Traversal.crosses(x-i,z-k,dx,dz,-half,-half,1+half,1+half))return false;
                    for(var box:cell.boxes)
                        if(j+box.getMinY()<ceiling && j+box.getMaxY()>top+1e-5 &&
                                Traversal.crosses(x-i,z-k,dx,dz,box.getMinX()-half,
                                box.getMinZ()-half,box.getMaxX()+half,box.getMaxZ()+half))return false;
                }
            }
        return true;
    }

    // Earliest contact with a collision face expanded by the real body.
    // The ray must already have passed the two-axis segment test.
    private static double entry(double x,double z,double ux,double uz,BoundingBox b,double half){
        double along=0;
        if(Math.abs(ux)>1e-7)along=Math.max(along,((ux>0?b.getMinX()-half:b.getMaxX()+half)-x)/ux);
        if(Math.abs(uz)>1e-7)along=Math.max(along,((uz>0?b.getMinZ()-half:b.getMaxZ()+half)-z)/uz);
        return along;
    }

    private Location pad(Companion c,Location from,double ux,double uz,double length,double near,double top,
                         boolean crossing,Location goal){
        var state=Pack.data.get(c);
        // A low upright tip is never the landing. Find dry footing beyond
        // its far edge. Unsupported gaps belong to the normal rescue logic.
        for(double d=near+.20;d<=Math.min(length+.08,near+1.53);d+=.105){
            var wish=from.clone().add(ux*d,0,uz*d);
            if(!Traversal.loaded(wish))return null;
            var stand=Traversal.surface(c,wish,1.00001,.04);
            if(stand==null || (crossing?Math.abs(stand.getY()-from.getY())>.05:
                    Math.abs(stand.getY()-top)>.005))continue;
            if(!Bypass.within(c,stand) || !Perch.guardRoom(c,stand) || Landing.touchesSculk(stand) ||
                    state!=null && state.survey.rejected(from,stand) && !state.survey.vaultPad(goal,stand) ||
                    c.wolf.getTarget() instanceof org.bukkit.entity.Player p && !Stride.inside(c,p,stand) ||
                    !Footing.clear(from,stand) || !c.motion.safeCombatPath(from,stand) ||
                    !overhead(c,from,stand,top) || c.wolf.collidesAt(from.clone().add(0,1.27,0)))return null;
            if(crossing && Traversal.across(c,from,stand)==null)return null;
            return stand;
        }
        return null;
    }

    private Location choose(Companion c,Location from,Location to){
        var w=c.wolf;
        double x=from.getX(),z=from.getZ(),dx=to.getX()-x,dz=to.getZ()-z;
        double len=Math.hypot(dx,dz);
        if(!(len>.18) || !Double.isFinite(len))return null;
        double ux=dx/len,uz=dz/len;
        var velocity=w.getVelocity();
        double travel=velocity.getX()*ux+velocity.getZ()*uz;
        double across=Math.abs(velocity.getX()*uz-velocity.getZ()*ux);
        if(travel<-.025 || travel>.53 || across>Math.max(.085,travel*.86) ||
                Math.abs(velocity.getY())>.16)return null;
        double ahead=Math.min(len,Math.clamp(.165+travel*1.85,.17,.68));
        double half=w.getWidth()*.5-1e-5;
        dx=ux*ahead;dz=uz*ahead;
        double nearest=Double.POSITIVE_INFINITY,top=0;
        var world=from.getWorld();
        boolean crossing=false;
        for(int i=Location.locToBlock(Math.min(x,x+dx)-half);i<=Location.locToBlock(Math.max(x,x+dx)+half);i++)
            for(int k=Location.locToBlock(Math.min(z,z+dz)-half);k<=Location.locToBlock(Math.max(z,z+dz)+half);k++){
                if(!world.isChunkLoaded(i>>4,k>>4))return null;
                for(int j=from.getBlockY();j<=Location.locToBlock(from.getY()+1-1e-5);j++){
                    Block b=world.getBlockAt(i,j,k);
                    if(b.getType().isAir() || b.isLiquid())continue;
                    for(var box:b.getCollisionShape().getBoundingBoxes()){
                        double y=j+box.getMaxY(),rise=y-from.getY();
                        if(rise<=.60001 || rise>1.00001 ||
                                !Traversal.crosses(x-i,z-k,dx,dz,box.getMinX()-half,box.getMinZ()-half,
                                box.getMaxX()+half,box.getMaxZ()+half))continue;
                        if(!Traversal.support(b.getType(),box) && !point(b))return null;
                        double dist=entry(x-i,z-k,ux,uz,box,half);
                        if(dist>nearest+.001 || Math.abs(nearest-dist)<.001 && y<=top)continue;
                        nearest=dist;top=y;crossing=point(b);
                    }
                }
            }
        if(!Double.isFinite(nearest))return null;
        var step=w.getAttribute(Attribute.STEP_HEIGHT);
        if(step!=null && step.getValue()>=top-from.getY()-1e-5)return null;
        return pad(c,from,ux,uz,len,nearest,top,crossing,to);
    }

    void approach(Companion c,Location from,Location to){
        long t=c.app.time;
        if(to==null || from.getWorld()!=to.getWorld() || t-jumped<10 || !eligible(c) ||
                !Traversal.loaded(from) || !Traversal.loaded(to))return;
        var step=Step.states.get(c);
        if(step!=null && t<step.next)return;
        var end=crossing.prepared(c,from,to)?to:choose(c,from,to);
        if(end==null)return;
        if(step==null){step=new Step();Step.states.put(c,step);}
        press(c,step,end,t);
    }

    // WallExit has checked the rim and the dry floor beyond it.
    void leavePen(Companion c,Location end){
        long t=c.app.time;
        if(t-jumped<10 || !eligible(c))return;
        var step=Step.states.computeIfAbsent(c,k->new Step());
        if(t>=step.next)press(c,step,end,t);
    }

    private void press(Companion c,Step step,Location end,long t){
        // Step.hop releases the button. Share its own cooldown so a second
        // route cannot issue another request on the following tick.
        c.wolf.setJumping(true);
        step.pressed=true;step.next=t+10;
        jumped=t;landing=end;
    }

    // Fine steering normally suppresses hopping in a narrow passage.
    // Exempt only the current checked landing, on the same heading.
    boolean requested(Companion c,Location at,Location turn){
        long age=c.app.time-jumped;
        if(landing==null || age<0 || age>1 || at.getWorld()!=landing.getWorld() ||
                turn.getWorld()!=at.getWorld() || landing.distanceSquared(at)>6.25)return false;
        double x=landing.getX()-at.getX(),z=landing.getZ()-at.getZ();
        if(x*(turn.getX()-at.getX())+z*(turn.getZ()-at.getZ())<=0)return false;
        if(landing==turn && crossing.prepared(c,at,turn))return true;
        double top=landing.getY();
        if(Math.abs(top-at.getY())<.06)top=at.getY()+.6875;
        return Traversal.surface(c,landing,.01,.01)!=null && !Landing.touchesSculk(landing) &&
                overhead(c,at,landing,top) && c.motion.safeCombatPath(at,landing);
    }

    // A rising paw is not a new walking surface. Remember the *actual*
    // jump event and only the very next, already chosen Paper node.
    private Location takeoff,lip;
    private java.util.UUID foe;
    private long lifted;

    void lift(Companion c){
        takeoff=lip=null;
        var w=c.wolf;
        if(!eligible(c) || c.retreating || c.returningHome || c.returningToOwner ||
                c.intercept!=null || c.app.time<c.recallUntil || w.getWidth()>1 || w.getHeight()>1)return;
        var nav=w.getPathfinder();
        var path=nav.hasPath()?nav.getCurrentPath():null;
        if(path==null){
            crossing.lift(c);
            var state=Pack.data.get(c);
            if(state!=null && w.getTarget()==null)state.precision.fine.takeoff(c,this);
            return;
        }
        crossing.clear();
        Location a=w.getLocation(),b=PathNodes.next(c,path);
        if(b==null || a.getWorld()!=b.getWorld() || b.getY()-a.getY()<=.60 ||
                b.getY()-a.getY()>1.00001 || OwnerIntent.horizontalSquared(a,b)>1.75*1.75 ||
                !Traversal.loaded(a) || !Traversal.loaded(b))return;
        var target=w.getTarget();
        foe=target==null?null:target.getUniqueId();
        takeoff=a;lip=b.clone();lifted=c.app.time;
    }

    boolean airborne(Companion c,long now){
        return lip!=null && now>=lifted && now-lifted<=9 && !c.wolf.isOnGround();
    }

    // A new block, a different path, a shove, or falling short of the
    // lip ends this exception. Never issue an extra jump or a direction.
    boolean ascending(Companion c,Location here,Location next,long now){
        if(!airborne(c,now) || next==null || next.getWorld()!=lip.getWorld() ||
                here.getWorld()!=lip.getWorld() || next.distanceSquared(lip)>.0001 ||
                here.getY()-takeoff.getY()<.30 || here.getY()-takeoff.getY()>1.30 ||
                OwnerIntent.horizontalSquared(here,lip)>OwnerIntent.horizontalSquared(takeoff,lip)+.02 ||
                !Traversal.loaded(takeoff) || !Traversal.loaded(here) || !Traversal.loaded(lip))return false;
        var w=c.wolf;
        var target=w.getTarget();
        if(!java.util.Objects.equals(foe,target==null?null:target.getUniqueId()) ||
                w.isInWater() || w.isInLava() || w.getFireTicks()>0 || w.isSitting() ||
                w.isLeashed() || w.isInsideVehicle() || !w.getPassengers().isEmpty() ||
                !w.isValid() || w.isDead() || !w.hasAI() || !w.isAware() ||
                c.restricted || c.transferring || c.emergencyRescue || c.motion.airborne() ||
                c.diving.active || c.escape!=null || c.kite!=null || c.retreating ||
                c.intercept!=null || c.returningHome || c.returningToOwner ||
                now<c.recallUntil || !c.free() || c.ownerSneaking())return false;
        if(target instanceof org.bukkit.entity.Player p){
            var state=Pack.data.get(c);
            var h=state==null?null:state.enemies.get(foe);
            if(h!=null && (h.direct>=lifted || h.pushed>=lifted) ||
                    !PursuitPolicy.chasing(c,p) || !Stride.inside(c,p,lip) || !c.canFight())return false;
        }
        var v=w.getVelocity();
        if(v.getY()<-.29 || v.getY()>.36 || v.getX()*v.getX()+v.getZ()*v.getZ()>.55*.55 ||
                v.getX()*(lip.getX()-here.getX())+v.getZ()*(lip.getZ()-here.getZ())<-.035)return false;
        Location line=here.clone();
        line.setY(takeoff.getY());
        return Bypass.within(c,lip) && Perch.guardRoom(c,lip) && !Landing.touchesSculk(lip) &&
                !c.hazardAt(lip) && Traversal.surface(c,takeoff,.01,.01)!=null &&
                Traversal.surface(c,lip,.01,.01)!=null && Footing.clear(takeoff,lip) &&
                c.motion.safeCombatPath(takeoff,lip) && overhead(c,takeoff,lip,lip.getY()) &&
                overhead(c,line,lip,lip.getY());
    }

    void tick(Companion c,long t){
        crossing.carry(c,t);
        if(lip!=null && (t-lifted>9 || t>lifted && c.wolf.isOnGround()))takeoff=lip=null;
        if(landing!=null && t-jumped>1)landing=null;
        var w=c.wolf;
        if(t-jumped<10 || !w.isOnGround() || w.isInWater() || w.isSitting())return;
        var nav=w.getPathfinder();
        if(!nav.hasPath())return;
        var path=nav.getCurrentPath();
        var at=path==null?null:PathNodes.next(c,path);
        if(at!=null && at.getWorld()==w.getWorld())approach(c,w.getLocation(),at);
    }
}
