package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Speleothem;

/** A short jump over a low obstacle on solid terrain. Shares the gap jump's launch and air control. */
final class ObstacleJump {
    private ObstacleJump() {}

    private static final double EPS = .00001;
    // Try a normal running stride first. The longer spans fit two blocks of magma.
    // The closer ones leave different braking room between consecutive obstacles.
    private static final double[] SPANS = {3.12, 3.54, 3.38, 3.24, 2.78, 2.43, 2.32, 2.20, 2.10, 1.82, 1.43, 1.17};

    // At level height a full block fits under the paws only between the third and
    // eighth vertical steps. Shorten the last walking stride to centre that interval
    // on the block. A narrower face, e.g. a raised flap, may need a short run-up.
    static boolean lineUp(Companion c,Location a,double dx,double dz,double speed) {
        if (Math.abs(a.getY()-a.getBlockY())>.001 || !c.wolf.isOnGround()) return false;
        double half=c.wolf.getWidth()*.5;
        for (double ahead=.38; ahead<=2.6; ahead+=.46) {
            Location q=a.clone().add(dx*ahead,0,dz*ahead);
            if (!Traversal.loaded(q)) return false;
            var cell=CollisionPlane.sample(q.getWorld(),q.getBlockX(),q.getBlockY(),q.getBlockZ());
            if (cell.air) continue;
            var m=cell.type;
            boolean whole=m==Material.CAMPFIRE || m==Material.SOUL_CAMPFIRE || m==Material.SWEET_BERRY_BUSH
                || m==Material.POWDER_SNOW;
            if (!whole && (cell.fullCube() || cell.danger && !LowStep.point(cell.block)
                    || m.name().endsWith("_STAIRS") || m.name().endsWith("_DOOR"))) return false;
            double front=Double.POSITIVE_INFINITY, rear=Double.NEGATIVE_INFINITY;
            if (whole) front=rear=.5;
            for (var b : cell.boxes) {
                if (b.getMaxY()<=.6 || b.getMaxY()>1 || !Traversal.crosses(a.getX()-q.getBlockX(),
                        a.getZ()-q.getBlockZ(),dx*2.6,dz*2.6,b.getMinX()-half,b.getMinZ()-half,
                        b.getMaxX()+half,b.getMaxZ()+half)) continue;
                double centre=.5+(b.getCenterX()-.5)*dx+(b.getCenterZ()-.5)*dz;
                double radius=(b.getWidthX()*Math.abs(dx)+b.getWidthZ()*Math.abs(dz))*.5;
                front=Math.min(front,centre-radius);
                rear=Math.max(rear,centre+radius);
            }
            if (!Double.isFinite(front)) return false;
            double along=(q.getBlockX()+.5-a.getX())*dx+(q.getBlockZ()+.5-a.getZ())*dz+(front+rear)*.5-.5;
            double left=along-1.42;
            if (Math.abs(left)<.045 || left>.82 || left<-.69) return false;
            Location lip=a.clone().add(dx*left,0,dz*left);
            if (Traversal.walk(c,a,lip,false)==null || !c.motion.safeCombatPath(a,lip)
                    || !LowStep.overhead(c,lip,lip.clone().add(dx,0,dz),a.getY()+1)) return false;
            var v=c.wolf.getVelocity();
            double forward=v.getX()*dx+v.getZ()*dz;
            if (left<0) {
                // After stepping off a high block the animal can land against the next rim.
                // Back up on foot only to a verified launch, leaving room for inertia.
                if (c.wolf.getTarget()!=null || c.wolf.getNoDamageTicks()>0 || !c.motion.canCross()
                        || forward<-.04 && left>forward*1.8) return false;
                Location behind=lip.clone().add(-dx*.24,0,-dz*.24);
                if (Traversal.walk(c,a,behind,false)==null || Landing.touchesSculk(behind)
                        || !a.getWorld().getNearbyLivingEntities(lip,.55,.65,e -> e!=c.wolf).isEmpty()
                        || trySpans(c,lip,dx,dz,3.99,0)==null) return false;
                left=-left;
                forward=-forward;
            }
            // Leave half of the residual velocity for the final step. A fast approach
            // otherwise coasts right past the narrow takeoff window between two orders.
            double want=Math.max(.002,(left>.32 ? left*.76 : left)-forward);
            var movement=c.wolf.getAttribute(org.bukkit.attribute.Attribute.MOVEMENT_SPEED);
            if (movement==null || movement.getValue()<=0) return false;
            double input=Math.min(speed,Math.sqrt(want)/movement.getValue());
            return SurfaceRun.order(c,lip,input);
        }
        return false;
    }

    static Crossing.Plan plan(Companion c, Location from, Location goal, double dx, double dz, double distance) {
        if (!c.motion.canCross() || !Crossing.allowed(c,from,goal) || c.app.hazards.lavaMoves(from)
                || !LowStep.clearance(c,from,from,from.getY(),from.getY()+.42+c.wolf.getHeight())
                || Traversal.jumpPad(c,from,.04,.04)==null || Landing.touchesSculk(from)) return null;
        // A close face after the last landing may leave no run-up. From rest the wolf
        // can rise first and start travelling on the third tick, at normal air acceleration.
        for (int hold=0; hold<=2; hold+=2) {
            if (hold>0 && c.wolf.getVelocity().setY(0).lengthSquared()>.09*.09) break;
            var plan=trySpans(c,from,dx,dz,distance,hold);
            if (plan!=null) return plan;
        }
        // Crossing a strip diagonally can leave a rear paw above the last hot tile at
        // touchdown. Try the shorter perpendicular crossing within the same launch limits.
        if (Math.min(Math.abs(dx),Math.abs(dz))>.08) {
            double x=Math.abs(dx)>=Math.abs(dz) ? Math.signum(dx) : 0;
            double z=x==0 ? Math.signum(dz) : 0;
            if (WeakGround.under(from.clone().add(x*1.3,0,z*1.3)))
                return trySpans(c,from,x,z,distance*(x*dx+z*dz),0);
        }
        return null;
    }

    private static final double[] CLIMB = {2.78,3.12,2.43,2.32,2.20,1.93,1.56};
    private static final double SIDE=.20;
    private static final double FORWARD=Math.sqrt(1-SIDE*SIDE);

    static Crossing.Plan ascend(Companion c,Location from,Location end,double dx,double dz,double d) {
        var v=c.wolf.getVelocity();
        if (v.getX()*dx+v.getZ()*dz<.09 || Math.abs(v.getX()*dz-v.getZ()*dx)>.09
                || !Crossing.allowed(c,from,end) || c.app.hazards.lavaMoves(from)
                || Traversal.jumpPad(c,from,.04,.04)==null || Landing.touchesSculk(from)) return null;
        var direct=trySpans(c,from,dx,dz,d,0,true);
        double progress=direct==null ? 0 : Math.sqrt(Step.horizontal(from,direct.landing()));
        if (d<7 || progress>=2.2-EPS) return direct;
        // On a broken slope the second rise can cut a running stride short.
        // Try a small turn with the current drift first. Only take a side
        // landing if it gains ground along the owner's original bearing.
        double side=Math.copySign(SIDE,dx*v.getZ()-dz*v.getX());
        for (int i=0; i<2; i++,side=-side) {
            var turn=trySpans(c,from,dx*FORWARD-dz*side,dz*FORWARD+dx*side,d*FORWARD,0,true);
            if (turn!=null && Math.sqrt(Step.horizontal(from,turn.landing()))*FORWARD>progress+.05) return turn;
        }
        return direct;
    }

    private static Crossing.Plan trySpans(Companion c, Location from, double dx,double dz,double distance,int hold) {
        return trySpans(c,from,dx,dz,distance,hold,false);
    }

    private static Crossing.Plan trySpans(Companion c, Location from, double dx,double dz,double distance,int hold,boolean climb) {
        Crossing.Plan shortRunway=null;
        for (double span : climb ? CLIMB : SPANS) {
            if (span > distance-.45) continue;
            if (hold>0 && span>2.43) continue;
            var pad = Traversal.jumpPad(c,from.clone().add(dx*span,0,dz*span),1.001,1.001);
            if (pad==null || !Landing.safeStep(pad) || Landing.touchesSculk(pad)) continue;
            double rise=pad.getY()-from.getY();
            // The downward axis is resolved before the last horizontal step.
            // Reach the upper surface with a paw to spare, including on a diagonal.
            if (climb && (Math.abs(rise-1)>.001
                    || Traversal.jumpPad(c,pad.clone().add(-.28*dx,0,-.28*dz),.03,.03)==null)) continue;
            int ticks=Crossing.flight(rise);
            if (ticks==0 || span/ticks>.36 || !c.motion.safeCombatPath(from,pad)) continue;
            var opponent=c.wolf.getTarget();
            if (opponent!=null && Step.horizontal(pad,opponent.getLocation())<Shortcut.AWAY*Shortcut.AWAY)
                continue;
            // An empty patch on top of the obstruction is not enough. The wolf must be able to stop
            // on clear ground beyond it and must not share a landing with another animal.
            var brake=pad.clone().add(dx*.38,0,dz*.38);
            if (!stoppingRoom(c,pad,brake,dx,dz) || !Landing.safeStep(brake)
                    || Landing.touchesSculk(brake) || !c.motion.safeCombatPath(pad,brake)
                    || !Heat.arc(c,from,brake)) continue;
            boolean brakeEarly=!clear(c,from,dx,dz,span,rise,ticks,hold,climb,false);
            if (brakeEarly && (opponent!=null || climb || hold!=0 || Math.abs(rise)>.001 || span<2.78
                    || !clear(c,from,dx,dz,span,rise,ticks,hold,climb,true))) continue;
            if (!pad.getWorld().getNearbyLivingEntities(pad,.48,.65,e -> e!=c.wolf).isEmpty()) continue;
            var choice=new Crossing.Plan(pad,ticks,hold,brakeEarly);
            if (rise>.6 && Traversal.walk(c,pad,pad.clone().add(dx*.85,0,dz*.85),false)==null) {
                // On an uphill flight the landing comes three ticks sooner. Prefer enough
                // room to shed forward momentum before the next upright obstacle.
                if (shortRunway==null) shortRunway=choice;
                continue;
            }
            return choice;
        }
        return shortRunway;
    }

    private static boolean stoppingRoom(Companion c,Location pad,Location brake,double dx,double dz) {
        double half=c.wolf.getWidth()*.5;
        for (int i=-1;i<=1;i+=2) for (int k=-1;k<=1;k+=2)
            if (Footing.deep(brake.getWorld(),brake.getX()+i*half,brake.getY(),brake.getZ()+k*half,0))
                return false;
        if (Traversal.surface(c,brake,.06,.06)!=null || Traversal.walk(c,pad,brake,false)!=null) return true;
        // A leading paw may already be on the next tread. Walk all the way to firm support.
        Location beyond=brake.clone().add(dx*.44,0,dz*.44);
        return Traversal.surface(c,brake,.60,.06,true,false)!=null && Traversal.walk(c,pad,beyond,false)!=null
            && Landing.safeStep(beyond) && !Landing.touchesSculk(beyond) && c.motion.safeCombatPath(pad,beyond);
    }

    // Paper displaces vertically before horizontally. Test both sweeps, including the rear paw
    // on descent. A ray through the centre of the wolf misses the top of an upright trapdoor.
    private static boolean clear(Companion c,Location from,double dx,double dz,double span,double rise,int ticks,int hold,
                                 boolean climb,boolean brake) {
        double half=c.wolf.getWidth()*.5+(hold==0?.018:-EPS), height=c.wolf.getHeight()+.025;
        double y=0, v=.42, pos=0, speed=hold==0 ? span/ticks : 0;
        boolean crossed=climb;
        for (int i=1; i<=ticks; i++) {
            double nextY=i==ticks ? rise : y+v;
            double x=from.getX()+dx*pos, z=from.getZ()+dz*pos;
            if (brake && pos+speed>span+.01) return false;
            double end=Math.min(span,pos+speed);
            if (i==ticks && span-end>.01) return false;
            if (!from.getWorld().getWorldBorder().isInside(from.clone().add(dx*end,nextY,dz*end))) return false;
            int vertical=sweep(from.getWorld(),x,z,0,0,half,from.getY()+Math.min(y,nextY),
                from.getY()+Math.max(y,nextY)+height,brake);
            if (vertical<0) return false;
            int horizontal=sweep(from.getWorld(),x,z,dx*(end-pos),dz*(end-pos),half,
                from.getY()+nextY,from.getY()+nextY+height,brake);
            if (horizontal<0) return false;
            crossed |= horizontal>0;
            pos=end;
            if (i<ticks && i>=hold) speed=Crossing.drift(speed,span-pos,ticks-i,i==1,brake);
            y=nextY;
            v=(v-.08)*.98;
        }
        return crossed;
    }

    private static boolean shallow(World w,int x,int y,int z) {
        if (y-2<w.getMinHeight()) return false;
        var base=CollisionPlane.sample(w,x,y-1,z);
        if (base.type==Material.POWDER_SNOW) base=CollisionPlane.sample(w,x,y-2,z);
        return base.fullCube() && !base.danger && !Landing.sculkTrigger(base.type);
    }

    /** -1 blocked, 0 clear, 1 cleared an obstacle. No liquid, exposed fire or missing floor. */
    private static int sweep(World world,double x,double z,double dx,double dz,double half,double bottom,double top,boolean brake) {
        int low=Location.locToBlock(bottom)-2, high=Location.locToBlock(top);
        if (low<world.getMinHeight() || high>=world.getMaxHeight()) return -1;
        int hit=0;
        for (int i=Location.locToBlock(x+Math.min(0,dx)-half); i<=Location.locToBlock(x+Math.max(0,dx)+half); i++)
            for (int k=Location.locToBlock(z+Math.min(0,dz)-half); k<=Location.locToBlock(z+Math.max(0,dz)+half); k++) {
                if (!Traversal.crosses(x,z,dx,dz,i-half,k-half,i+1+half,k+1+half)) continue;
                if (!world.isChunkLoaded(i>>4,k>>4)) return -1;
                boolean base=false;
                for (int j=high; j>=low; j--) {
                    var cell=CollisionPlane.sample(world,i,j,k);
                    if (cell.air) continue;
                    Material m=cell.type;
                    boolean weak=WeakGround.is(m);
                    // Snow may have an empty shape. Clear the entire cell
                    // and require known solid ground one or two layers down.
                    if (m==Material.POWDER_SNOW) {
                        if (brake || bottom<j+1-EPS || !shallow(world,i,j,k)) return -1;
                        hit=1;
                        base=true;
                        break;
                    }
                    // A hanging tip is overhead, never a foothold. Check the
                    // actual voxel boxes below, including the rising head.
                    boolean tip=m==Material.POINTED_DRIPSTONE && (LowStep.point(cell.block)
                        || j>=bottom && cell.block.getBlockData() instanceof Speleothem p
                            && p.getVerticalDirection()==BlockFace.DOWN && !p.isWaterlogged());
                    if (cell.liquid || cell.waterBlock() || cell.danger && !weak && !tip
                            || Landing.sculkTrigger(m) || m==Material.HONEY_BLOCK || m==Material.SLIME_BLOCK) return -1;
                    if (weak) {
                        // Reserve early air control for a change at the far edge
                        // of hot ground. Front-loading the jump can trap us there.
                        if (brake) return -1;
                        // Campfires have a low collision box but damage entities anywhere in the cell.
                        double safe=m==Material.MAGMA_BLOCK ? 1.05 : 1;
                        if (bottom<j+safe-EPS) return -1;
                        hit=1;
                    }
                    for (var box : cell.boxes) {
                        if (!Traversal.crosses(x,z,dx,dz,i+box.getMinX()-half,k+box.getMinZ()-half,
                                i+box.getMaxX()+half,k+box.getMaxZ()+half)) continue;
                        if (j+box.getMaxY()>bottom+EPS && j+box.getMinY()<top-EPS) return -1;
                        if (j+box.getMaxY()<=bottom+EPS && (cell.fullCube() || Traversal.support(m,box))) {
                            base=true;
                        }
                        if (j+box.getMaxY()<bottom-EPS && !cell.fullCube()) hit=1;
                    }
                    if (base && cell.fullCube()) break;
                }
                if (!base) return -1;
            }
        return hit;
    }
}
