package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Levelled;
import org.bukkit.util.Vector;

/** Fire and lava. A route across weak ground, an escape or a jump must never grant permission to enter these. */
final class Heat {
    private Heat() {}

    // One tile of flow plus room for an adult wolf to stop short of the spreading edge.
    private static final double WARNING = 1.75;

    static boolean burns(Material m) {
        return m == Material.LAVA || m == Material.LAVA_CAULDRON || m == Material.FIRE || m == Material.SOUL_FIRE;
    }

    /** A nearby source, converging flows or a fire on fuel can close a seemingly dry lane.
     * This is a preference for a dry detour, never permission to enter a hot cell. */
    record Banks(int x0,int z0,int x1,int z1,int low,int high,int reach,int sx,int sz,int ex,int ez) {
        private int distance(int x,int z) {
            int dx=Math.max(0,Math.max(x0-x,x-x1)), dz=Math.max(0,Math.max(z0-z,z-z1));
            return dx+dz;
        }

        boolean covers(int x,int h,int z) {
            if (h<low-1 || h>high+1) return false;
            int limit=reach;
            // When the projected front already includes an endpoint, leave just enough
            // room to walk outwards. All actual heat checks still apply at both ends.
            if (reach>=7) {
                limit=Math.min(limit,distance(sx,sz)+Math.abs(x-sx)+Math.abs(z-sz)-1);
                limit=Math.min(limit,distance(ex,ez)+Math.abs(x-ex)+Math.abs(z-ez)-1);
            }
            return distance(x,z)<=limit;
        }
    }

    static Banks closing(Location a,Location b) {
        double dx=b.getX()-a.getX(), dz=b.getZ()-a.getZ(), length=Math.hypot(dx,dz);
        if (length<6 || length>24 || Math.abs(a.getY()-b.getY())>7 || !Traversal.loaded(a)) return null;
        dx/=length;
        dz/=length;
        int x0=Integer.MAX_VALUE,z0=x0,x1=Integer.MIN_VALUE,z1=x1,reach=0;
        World w=a.getWorld();
        boolean fast=w.getEnvironment()==World.Environment.NETHER;
        int y=a.getBlockY();
        int low=Integer.MAX_VALUE, high=Integer.MIN_VALUE;
        boolean slope=Math.abs(a.getY()-b.getY())>1;
        for (int r=2; r<length-1 && r<=12; r++) {
            int floor=slope ? Location.locToBlock(a.getY()+(b.getY()-a.getY())*r/length+.5) : y;
            if (floor<=w.getMinHeight()+2 || floor>=w.getMaxHeight()-2) continue;
            int sides=0, danger=0;
            boolean ahead=false;
            int l=Integer.MAX_VALUE,n=l,h=Integer.MIN_VALUE,s=h;
            int bottom=l, top=h;
            for (int k=-3; k<=3; k++) {
                int x=Location.locToBlock(a.getX()+r*dx-k*dz),z=Location.locToBlock(a.getZ()+r*dz+k*dx);
                if (!w.isChunkLoaded(x>>4,z>>4)) continue;
                Block cell=w.getBlockAt(x,floor,z);
                Material m=cell.getType();
                if (!fast && !slope && k==0 && m!=Material.LAVA) continue;
                // A shallow lava channel cannot flow uphill, but may ignite a
                // wooden bank. Treat the exposed air above it like a spreading
                // flame only when the inner cell below is combustible.
                boolean channel=!fast && !slope && Math.abs(k)<=2 && m.isAir()
                    && w.getBlockAt(x,y-1,z).getType()==Material.LAVA;
                // A source just below a descending tread is hidden from a level ray.
                // Search down through air or up to the next exposed surface, never
                // through a solid floor to a separate pool in a cave.
                if (!channel && m!=Material.LAVA && m!=Material.FIRE && (fast || slope || !cell.isPassable())) {
                    int dir=slope && cell.isPassable() ? -1 : 1;
                    cell=w.getBlockAt(x,floor+dir,z);
                    m=cell.getType();
                    if (slope && m!=Material.LAVA && m!=Material.FIRE && (dir<0)==cell.isPassable()) {
                        cell=w.getBlockAt(x,floor+2*dir,z);
                        m=cell.getType();
                    }
                }
                if (!channel && m!=Material.LAVA && m!=Material.FIRE) continue;
                // Measure a fast flow from its source or the base of a fall. Counting a
                // fresh seven blocks from every fringe would cover both banks twice.
                if (m==Material.LAVA && fast && cell.getBlockData() instanceof Levelled data
                        && data.getLevel()>0 && data.getLevel()<8) continue;
                int innerX=Location.locToBlock(x+.5+Math.signum(k)*dz);
                int innerZ=Location.locToBlock(z+.5-Math.signum(k)*dx);
                if (!w.isChunkLoaded(innerX>>4,innerZ>>4)) continue;
                Block inner=w.getBlockAt(innerX,cell.getY(),innerZ);
                if (m==Material.LAVA ? !slope && !inner.isPassable() && inner.getType()!=Material.LAVA
                        : !slope && !fuel(inner.getType()) && !fuel(w.getBlockAt(innerX,cell.getY()-1,innerZ).getType()))
                    continue;
                int exposed=slope ? cell.getY() : y;
                bottom=Math.min(bottom,exposed);
                top=Math.max(top,exposed);
                sides |= k<0 ? 1 : 2;
                // Even two blocks to the side, one source can flow onto the
                // edge of the chosen landing before the wolf touches down.
                if (!fast && Math.abs(k)<=2 && m==Material.LAVA && cell.getBlockData() instanceof Levelled liquid
                        && (liquid.getLevel()==0 || liquid.getLevel()>=8)) ahead=true;
                int radius=channel || m==Material.FIRE ? 3 : fast ? 9 : cell.getY()>y ? 5 : 4;
                danger=Math.max(danger,radius);
                l=Math.min(l,x); n=Math.min(n,z); h=Math.max(h,x); s=Math.max(s,z);
            }
            if (sides==0 || sides!=3 && danger==4 && !ahead) continue;
            // Opposite banks can spill onto different treads. A shallow fringe
            // discarded above must not change the height of an earlier source.
            low=Math.min(low,bottom);
            high=Math.max(high,top);
            x0=Math.min(x0,l); z0=Math.min(z0,n); x1=Math.max(x1,h); z1=Math.max(z1,s);
            reach=Math.max(reach,danger);
        }
        if (reach==0) return null;
        if (reach==9) {
            // A ledge may have space for the projected flow, but less room to brake.
            // Test the cross-section first rather than spending a whole search on an
            // impossible turn. Never reduce the projection below the final liquid edge.
            boolean east=Math.abs(dx)>=Math.abs(dz);
            int midX=x0+(x1-x0)/2, midZ=z0+(z1-z0)/2;
            while (reach>=7 && !shoulder(w,east ? midX : x0-reach-1,y,east ? z0-reach-1 : midZ)
                    && !shoulder(w,east ? midX : x1+reach+1,y,east ? z1+reach+1 : midZ)) reach--;
            if (reach<7) return null;
        }
        Banks banks=new Banks(x0,z0,x1,z1,low,high,reach,a.getBlockX(),a.getBlockZ(),b.getBlockX(),b.getBlockZ());
        if (banks.covers(a.getBlockX(),y,a.getBlockZ()) || banks.covers(b.getBlockX(),b.getBlockY(),b.getBlockZ())) return null;
        return banks;
    }

    private static boolean shoulder(World w,int x,int y,int z) {
        return !Footing.deep(w,x+.5,y,z+.5,1);
    }

    // A stream pouring into an open shaft beside a jump does not spread sideways
    // like a new pool on the landing. Check the outlet, not just the liquid level.
    // Only the warning radius changes. Keep the swept body, hot lips and braking tests.
    static java.util.List<Hazards.Zone> besideFall(Location at,java.util.List<Hazards.Zone> zones) {
        World w=at.getWorld();
        java.util.List<Hazards.Zone> result=null;
        for (int i=0;i<zones.size();i++) {
            var zone=zones.get(i);
            if (zone.kind()!=Hazards.Kind.HEAT || zone.radius()!=Hazards.heatRadius(Material.LAVA)) continue;
            var v=zone.from();
            int x=v.getBlockX(),y=v.getBlockY(),z=v.getBlockZ();
            if (y>at.getBlockY() || y<=w.getMinHeight()+2 || Math.abs(x-at.getBlockX())>6
                    || Math.abs(z-at.getBlockZ())>6 || !w.isChunkLoaded(x>>4,z>>4)) continue;
            if (!draining(w.getBlockAt(x,y,z))) continue;
            if (result==null) result=new java.util.ArrayList<>(zones);
            result.set(i,new Hazards.Zone(zone.kind(),v,zone.travel(),1.35,zone.ticks()));
        }
        return result==null ? zones : result;
    }

    static boolean draining(Block flow) {
        if (flow.getY()<=flow.getWorld().getMinHeight()+2 || flow.getType()!=Material.LAVA
                || !(flow.getBlockData() instanceof Levelled liquid) || liquid.getLevel()==0) return false;
        var drain=flow.getRelative(0,-1,0);
        var below=flow.getRelative(0,-2,0);
        // Just after spilling over the rim both cells can still be air.
        if (drain.isEmpty() && below.isEmpty()) return true;
        if (drain.getType()!=Material.LAVA || !(drain.getBlockData() instanceof Levelled level)
                || level.getLevel()<8) return false;
        return below.isEmpty() || below.getType()==Material.LAVA && below.getBlockData() instanceof Levelled down
            && down.getLevel()>=8;
    }

    // A source spilling off the far side of a ledge may otherwise send a wolf
    // back and forth every time the column grows one block deeper. Only discount
    // that warning on approach to a surveyed jump, never an advancing front.
    static boolean outlet(Block source,Location at) {
        if (!(source.getBlockData() instanceof Levelled liquid) || liquid.getLevel()!=0) return false;
        World world=source.getWorld();
        int x=source.getX(), z=source.getZ(), y=source.getY();
        double dx=x+.5-at.getX(), dz=z+.5-at.getZ();
        boolean away=false;
        for (int i=0;i<4;i++) {
            int u=i==0 ? 1 : i==1 ? -1 : 0, v=i==2 ? 1 : i==3 ? -1 : 0;
            if (!world.isChunkLoaded((x+u)>>4,(z+v)>>4)) return false;
            Block out=world.getBlockAt(x+u,y,z+v);
            if (out.getType()!=Material.LAVA) continue;
            if (dx*u+dz*v<=0 || !draining(out)) return false;
            away=true;
        }
        return away;
    }

    // A calm wolf can wander back onto wool or leaves after reaching its owner.
    // Reject a voluntary approach on combustible ground, but let it walk away.
    static boolean exposed(Location from,Location to) {
        if (from.getWorld()!=to.getWorld() || !Traversal.loaded(to)) return true;
        World w=to.getWorld();
        int x=to.getBlockX(),y=to.getBlockY(),z=to.getBlockZ();
        // Include the seam between stone and fuel. On the last step a paw can
        // already be over the neighbouring block while the centre is on stone.
        if (!kindling(w,x,y,z)) return false;
        for (int i=x-2;i<=x+2;i++) for (int k=z-2;k<=z+2;k++) {
            if (!w.isChunkLoaded(i>>4,k>>4)) continue;
            double dx=from.getX()-i-.5,dz=from.getZ()-k-.5;
            if (dx*dx+dz*dz<=(i-x)*(i-x)+(k-z)*(k-z)) continue;
            for (int h=y-1;h<=y+1;h++) if (burns(w.getBlockAt(i,h,k).getType())) return true;
        }
        return false;
    }

    // Leaf litter spreads fire on the forest floor even on servers whose
    // Material.isFlammable() returns false for it.
    static boolean fuel(Material m) {
        return m==Material.LEAF_LITTER || m.isFlammable();
    }

    private static boolean fuel(World w,int x,int y,int z) {
        return y>=w.getMinHeight() && y<w.getMaxHeight() && w.isChunkLoaded(x>>4,z>>4)
            && (y>w.getMinHeight() && fuel(w.getBlockAt(x,y-1,z).getType()) || fuel(w.getBlockAt(x,y,z).getType()));
    }

    // Fire on dirt can spread back from adjacent logs or leaves. Only apply the
    // wider warning where there is actual fuel, never to a parallel stone lane.
    private static boolean kindling(World w,int x,int y,int z) {
        return fuel(w,x,y,z) || fuel(w,x-1,y,z) || fuel(w,x+1,y,z)
            || fuel(w,x,y,z-1) || fuel(w,x,y,z+1);
    }

    // A new flow can enter the warning radius just as the wolf passes the end of a bank.
    // Prefer the direction of travel only if the whole exit increases the safety margin.
    static Location ahead(Companion c, Location from,java.util.List<Hazards.Zone> zones) {
        var v=c.wolf.getVelocity().setY(0);
        if (v.lengthSquared()<.01 || !c.wolf.isOnGround() || !Traversal.loaded(from)
                || Footing.heat(from.getWorld(),from.getX(),from.getY(),from.getZ(),.40)) return null;
        for (var zone : zones) if (zone.kind()!=Hazards.Kind.HEAT) return null;
        v.normalize();
        Location last=from;
        Vector body=Hazards.body(from);
        double before=Hazards.margin(zones,body), start=before;
        for (int i=1; i<=12; i++) {
            Location next=from.clone().add(v.clone().multiply(.36*i));
            Vector point=Hazards.body(next);
            double margin=Hazards.margin(zones,point);
            // At the tangent the centre of a block can be slightly ahead of the wolf.
            // Allow rounding here only well outside contact range, never a turn inwards.
            double tolerance=i==1 && start>-.8 ? .04 : .001;
            if (margin<before-tolerance || i>=2 && margin<start || !Hazards.safeProgress(zones,body,point)
                    || !Traversal.loaded(next) || !next.getWorld().getWorldBorder().isInside(next)
                    || !Landing.platform(next) || c.wolf.collidesAt(next) || Landing.touchesSculk(next)
                    || !Footing.clear(last,next) || !LowStep.clearance(c,last,next,from.getY(),
                        from.getY()+c.wolf.getHeight()) || !c.motion.safeCombatPath(last,next)) return null;
            if (margin>.80 && i>=6 && !c.hazardAt(next)) return next;
            last=next;
            body=point;
            before=margin;
        }
        return null;
    }

    /** Actual footprint, including a diagonal corner. Ignore the mild hazards that WeakGround may cross. */
    static boolean touches(Location at, double half) {
        return touches(at,half,null);
    }

    static boolean touches(Location at,double half,Trek departure) {
        World world = at.getWorld();
        int h = Location.locToBlock(at.getY() + .001);
        if (h <= world.getMinHeight() || h + 1 >= world.getMaxHeight()) return true;
        for (int x = Location.locToBlock(at.getX() - half); x <= Location.locToBlock(at.getX() + half); x++)
            for (int z = Location.locToBlock(at.getZ() - half); z <= Location.locToBlock(at.getZ() + half); z++) {
                if (!world.isChunkLoaded(x >> 4, z >> 4)) return true;
                for (int y = h - 1; y <= h + 1; y++) {
                    Material m=world.getBlockAt(x,y,z).getType();
                    if (burns(m) && !(m==Material.FIRE && departure!=null && departure.leavingFire(x,y,z))) return true;
                }
            }
        return false;
    }

    /** A single spread could cover the next paw placement. Being inside the warning
     * margin allows walking out or parallel to the edge, not cutting further in. */
    static boolean crowding(Location from, Location to) {
        if (!touches(to,.92)) return false;
        if (from.getWorld()!=to.getWorld() || !touches(from,.92)) return true;
        World world=to.getWorld();
        int feet=Location.locToBlock(to.getY()+.001);
        if (feet<=world.getMinHeight() || feet+1>=world.getMaxHeight()) return true;
        for (int x=Location.locToBlock(to.getX()-.92);x<=Location.locToBlock(to.getX()+.92);x++)
            for (int z=Location.locToBlock(to.getZ()-.92);z<=Location.locToBlock(to.getZ()+.92);z++) {
                if (!world.isChunkLoaded(x>>4,z>>4)) return true;
                if (clearance(to,x,z)+1e-6>=clearance(from,x,z)) continue;
                for (int y=feet-1;y<=feet+1;y++) if (burns(world.getBlockAt(x,y,z).getType())) return true;
            }
        return false;
    }

    private static double clearance(Location p,int x,int z) {
        double dx=Math.max(0,Math.abs(p.getX()-x-.5)-.5);
        double dz=Math.max(0,Math.abs(p.getZ()-z-.5)-.5);
        return dx*dx+dz*dz;
    }

    // A new fire or flow just below a wolf already in flight is not a
    // collision. Cancelling this stride would leave it hanging over the
    // gap until it loses the momentum needed to reach the far bank.
    static boolean belowFlight(Location p,double half,double height) {
        World world=p.getWorld();
        int feet=p.getBlockY(), head=Location.locToBlock(p.getY()+height+.02);
        if (feet<=world.getMinHeight() || head>=world.getMaxHeight()) return false;
        boolean below=false;
        for (int x=Location.locToBlock(p.getX()-half);x<=Location.locToBlock(p.getX()+half);x++)
            for (int z=Location.locToBlock(p.getZ()-half);z<=Location.locToBlock(p.getZ()+half);z++) {
                if (!world.isChunkLoaded(x>>4,z>>4)) return false;
                Material m=world.getBlockAt(x,feet-1,z).getType();
                if (m==Material.FIRE || m==Material.SOUL_FIRE || m==Material.LAVA) below=true;
                else if (GuardDuty.escape(m)) return false;
                for (int y=feet;y<=head;y++) if (GuardDuty.escape(world.getBlockAt(x,y,z).getType())) return false;
            }
        return below;
    }

    /** An escape can start inside heat but cannot enter it again after clearing the edge. */
    static boolean entering(Location from, Location to, double half) {
        if (from.getWorld() != to.getWorld()) return true;
        double dx = to.getX() - from.getX(), dy = to.getY() - from.getY(), dz = to.getZ() - from.getZ();
        int n = Math.max(1, (int)Math.ceil(Math.max(Math.abs(dx), Math.abs(dz)) / .25));
        if (n > 128) return true;
        boolean hot = touches(from, half);
        for (int i = 1; i <= n; i++) {
            double u = (double)i / n;
            boolean next = touches(i == n ? to : from.clone().add(dx*u, dy*u, dz*u), half);
            if (!hot && next) return true;
            hot = next;
        }
        return false;
    }

    /** Check the full width of a leap, including the exposed bottom of a gap and the head at its apex. */
    static boolean arc(Companion c, Location from, Location to) {
        return arc(c,from,to,.035,null);
    }

    static boolean arc(Companion c, Location from, Location to, double margin,Trek departure) {
        if (to.getWorld() != from.getWorld()) return false;
        if (touches(from,.92,departure) || touches(to,.92)) return false;
        World world = from.getWorld();
        int top = Location.locToBlock(from.getY() + 1.28 + c.wolf.getHeight());
        int foot = from.getBlockY();
        if (top >= world.getMaxHeight() || foot <= world.getMinHeight()) return false;
        double dx = to.getX()-from.getX(), dz = to.getZ()-from.getZ(), half = c.wolf.getWidth()*.5 + margin;
        int n = Math.max(1, (int)Math.ceil(Math.hypot(dx, dz) * 5));
        if (n > 36) return false;
        int lx = 0, hx = 0, lz = 0, hz = 0;
        for (int i = 0; i <= n; i++) {
            double x = from.getX()+dx*i/n, z = from.getZ()+dz*i/n;
            int a = Location.locToBlock(x-half), b = Location.locToBlock(x+half);
            int d = Location.locToBlock(z-half), e = Location.locToBlock(z+half);
            if (i > 0 && lx == a && hx == b && lz == d && hz == e) continue;
            lx = a; hx = b; lz = d; hz = e;
            for (int u = a; u <= b; u++) for (int v = d; v <= e; v++) {
                if (!world.isChunkLoaded(u >> 4, v >> 4)) return false;
                for (int h = top; h >= Math.max(world.getMinHeight(), foot - 12); h--) {
                    Block block = world.getBlockAt(u, h, v);
                    if (burns(block.getType())) return false;
                    if (h < foot && (!block.isPassable() || block.isLiquid())) break;
                }
            }
        }
        return true;
    }

    // Along a bank, project the current drift through the next stride. Use the near face, not block centres.
    // Always warn a stationary wolf and one within braking distance even if it is starting to turn away.
    static boolean clearingBank(double dx, double dz, double distanceSq, Vector velocity) {
        if (distanceSq <= .45*.45 || Math.hypot(velocity.getX(), velocity.getZ()) <= .06) return false;
        double rx = Math.max(0, Math.abs(dx - velocity.getX()*3.5)-.5);
        double rz = Math.max(0, Math.abs(dz - velocity.getZ()*3.5)-.5);
        return rx*rx + rz*rz > .435*.435;
    }

    // A flame can advance onto the next patch of fuel between regular scans.
    // A newly placed lava source can also flow before any fluid event has
    // been seen, even if the original path would stop short of the source.
    // Six times the residual ground velocity looks about one block ahead at
    // running speed. Check the forward faces and any source which could
    // spill sideways onto that step, without looking through a retaining wall.
    static Hazards.Zone spreadAhead(Companion c,Location at,Vector v) {
        double dx=v.getX(),dz=v.getZ();
        if (dx*dx+dz*dz<=.0025) return null;
        int x=Location.locToBlock(at.getX()+dx*6),z=Location.locToBlock(at.getZ()+dz*6),y=at.getBlockY();
        World w=at.getWorld();
        if (y<w.getMinHeight() || y>=w.getMaxHeight() || !w.isChunkLoaded(x>>4,z>>4)) return null;
        // A step up can finish between samples. A lateral spill on the
        // lower tread will not reach the new row. Still check the front.
        boolean level=at.getY()+v.getY()<y+1;
        if (Math.abs(dx)>=Math.abs(dz)*.5) {
            var warning=advancing(c,at,x,y,z,(int)Math.signum(dx),0,level);
            if (warning!=null) return warning;
        }
        return Math.abs(dz)>=Math.abs(dx)*.5 ? advancing(c,at,x,y,z,0,(int)Math.signum(dz),level) : null;
    }

    private static Hazards.Zone advancing(Companion c,Location at,int nextX,int y,int nextZ,int dx,int dz,boolean level) {
        World world=at.getWorld();
        int x=nextX+dx,z=nextZ+dz;
        if (clearance(at,x,z)>WARNING*WARNING || !world.isChunkLoaded(x>>4,z>>4)) return null;
        Block ahead=world.getBlockAt(x,y,z);
        Material type=ahead.getType();
        if (type==Material.FIRE) return fuel(world,nextX,y,nextZ) ? warning(ahead,type) : null;
        // Keep an active retreat. Fights already monitor actual heat and
        // recent flows, including the direct warning in incoming().
        if (c.inCombat() || c.retreating) return null;
        if (type==Material.LAVA) {
            Block next=world.getBlockAt(nextX,y,nextZ);
            return next.isPassable() && !next.isLiquid() && spills(ahead,at) ? warning(ahead,type) : null;
        }
        // A dry row beside a source can fill on the first fluid tick. Look
        // along a continuing walk, never extrapolate the last step of a
        // finished path past its destination and send a resting wolf away.
        if (!level || !c.wolf.getPathfinder().hasPath()
                || !type.isAir() && (!ahead.isPassable() || ahead.isLiquid())) return null;
        Block side=sideSource(at,x+dz,y,z+dx);
        if (side==null) side=sideSource(at,x-dz,y,z-dx);
        return side==null ? null : warning(side,Material.LAVA);
    }

    private static Hazards.Zone warning(Block source,Material type) {
        Vector center=new Vector(source.getX()+.5,source.getY()+.45,source.getZ()+.5);
        return new Hazards.Zone(Hazards.Kind.HEAT,center,new Vector(),Hazards.heatRadius(type),0);
    }

    private static Block sideSource(Location at,int x,int y,int z) {
        World world=at.getWorld();
        if (clearance(at,x,z)>WARNING*WARNING || !world.isChunkLoaded(x>>4,z>>4)) return null;
        Block side=world.getBlockAt(x,y,z);
        return side.getType()==Material.LAVA && spills(side,at) ? side : null;
    }

    // Do not extrapolate a settled fringe. Later fluid events are tracked by Hazards.
    private static boolean spills(Block source,Location at) {
        return source.getBlockData() instanceof Levelled liquid && liquid.getLevel()==0 && !outlet(source,at);
    }

    // When a step is cancelled at a burning cliff, the yaw is rolled back too.
    // Let the ordinary move controller finish the turn before striding out.
    static boolean turnAway(Companion c,Location at,Hazards.Zone hazard) {
        var w=c.wolf;
        if (c.escape==null || c.escape.getWorld()!=at.getWorld() || !w.isOnGround() || w.isInWater() || w.isInLava()
                || c.motion.airborne() || c.focus!=null || w.getTarget()!=null || c.shoved.on(w,c.app.time)) return false;
        double angle=Math.toRadians(at.getYaw());
        double dx=c.escape.getX()-at.getX(),dz=c.escape.getZ()-at.getZ();
        if (dz*Math.cos(angle)-dx*Math.sin(angle)>=0) return false;
        var source=hazard.from();
        int x=source.getBlockX(),y=source.getBlockY(),z=source.getBlockZ();
        var world=at.getWorld();
        return world.isChunkLoaded(x>>4,z>>4) && y>=world.getMinHeight() && y<world.getMaxHeight()
            && world.getBlockAt(x,y,z).getType()==Material.FIRE && Precision.controlled(w)
            && SurfaceRun.order(c,c.escape,Math.min(.03,c.app.cfg.fleeSpeed));
    }

    private static boolean stillSource(Block b) {
        return b.getType() == Material.LAVA && b.getBlockData() instanceof Levelled liquid && liquid.getLevel() == 0;
    }

    // A still source lower than the floor cannot flow uphill. Look four ticks
    // ahead, to the next wide scan. This never authorizes entering the lava.
    private static boolean stableBank(Companion c, Location at) {
        var w = c.wolf;
        if (!w.isOnGround() || w.isInWater() || w.isInLava() || w.isInPowderedSnow() || w.getFireTicks() > 0
            || at.getY() - at.getBlockY() > 1e-4 || c.app.hazards.advancingLava(at)) return false;
        return supportedLine(at, w.getVelocity());
    }

    static boolean supportedLine(Location at, Vector v) {
        World world = at.getWorld();
        int y = at.getBlockY() - 1;
        if (y <= world.getMinHeight() || y + 2 >= world.getMaxHeight()
            || Math.abs(v.getX()) > .5 || Math.abs(v.getZ()) > .5) return false;
        int previousX = 0, previousZ = 0;
        for (int t = 0; t <= 4; t++) {
            int x = Location.locToBlock(at.getX() + t * v.getX());
            int z = Location.locToBlock(at.getZ() + t * v.getZ());
            if (t > 0 && x == previousX && z == previousZ) continue;
            if (!world.isChunkLoaded(x >> 4, z >> 4)) return false;
            Material floor = world.getBlockAt(x, y, z).getType();
            if (!floor.isOccluding() || GuardDuty.escape(floor)) return false;
            previousX = x;
            previousZ = z;
        }
        return true;
    }

    // Before the wolf engages, avoid cancelling the intercept just because
    // its shoulder projects over a calm pool. Be cautious again in melee.
    static boolean overhang(Companion c, Location at) {
        var w = c.wolf;
        if (w.getTarget() != null || c.focus != null || c.app.combat.urgency.tracked(w.getUniqueId())
            || c.danger != null && c.app.time <= c.dangerUntil || !stableBank(c, at)) return false;
        World world = at.getWorld();
        int y = at.getBlockY();
        double body = w.getWidth() * .5;
        // An opponent closing on the owner can still turn and shove this
        // wolf. In that case only disregard the extra .05 warning margin.
        if (c.owner() != null && c.app.combat.urgency.tracked(c.ownerId)
            && Footing.heat(world, at.getX(), at.getY(), at.getZ(), body)) return false;
        double half = body + .05;
        boolean pool = false;
        for (int x = Location.locToBlock(at.getX() - half); x <= Location.locToBlock(at.getX() + half); x++) {
            for (int z = Location.locToBlock(at.getZ() - half); z <= Location.locToBlock(at.getZ() + half); z++) {
                if (!world.isChunkLoaded(x >> 4, z >> 4) || GuardDuty.escape(world.getBlockAt(x, y, z).getType())
                    || GuardDuty.escape(world.getBlockAt(x, y + 1, z).getType())) return false;
                Block b = world.getBlockAt(x, y - 1, z);
                if (stillSource(b)) pool = true;
                else if (GuardDuty.escape(b.getType())) return false;
            }
        }
        return pool;
    }

    /** A fluid level, including a falling one, is still LAVA. Also see flows that predate our event history. */
    static Hazards.Zone incoming(Companion c, Location at) {
        World world = at.getWorld();
        if (c.wolf.isInLava() || c.motion.airborne() || !Traversal.loaded(at)) return null;
        // A wolf swimming along the bank can brush flames one level above
        // the water, even when it never climbs out onto the burning shore.
        boolean swimming=c.wolf.isInWater();
        if (swimming ? c.wolf.getTarget()!=null || c.focus!=null || c.app.hazards==null
                || !c.app.hazards.changingHeat(at) : !c.wolf.isOnGround()) return null;
        // A block can change after the previous scan. Look one ordinary step ahead on every walk.
        boolean wide = swimming || (c.app.time + c.wolf.getEntityId()) % 4 == 0;
        double step = c.wolf.getWidth()*.5 + .38;
        double range = swimming ? 1.05 : wide ? WARNING : step;
        boolean checkedBank = false, supported = false;
        int y = at.getBlockY();
        double leastSq = Double.POSITIVE_INFINITY;
        Vector source = null;
        double radius = 0;
        int cx = at.getBlockX(), cz = at.getBlockZ();
        int firstZ = Location.locToBlock(at.getZ()-range);
        int right = Location.locToBlock(at.getX()+range), back = Location.locToBlock(at.getZ()+range);
        for (int x = Location.locToBlock(at.getX()-range); x <= right; x++) {
            for (int z = firstZ; z <= back; z++) {
                if (!wide && x == cx && z == cz) continue;
                int sx = Math.abs(x-cx), sz = Math.abs(z-cz);
                boolean outer = sx == 2 || sz == 2;
                if (sx == 2 && sz == 2) continue;
                double dx = x+.5-at.getX(), dz = z+.5-at.getZ();
                double ex = Math.max(0, Math.abs(dx)-.5), ez = Math.max(0, Math.abs(dz)-.5);
                double distanceSq = ex*ex + ez*ez;
                if (distanceSq > range*range || distanceSq >= leastSq
                        || !world.isChunkLoaded(x >> 4, z >> 4)) continue;
                boolean above = Math.abs(dx) < .8 && Math.abs(dz) < .8;
                int high = swimming ? Math.min(world.getMaxHeight()-1,y+1)
                        : !wide || outer ? y : Math.min(world.getMaxHeight()-1, y + (above ? 4 : 1));
                int low = wide && y>world.getMinHeight() ? y-1 : y;
                for (int h = low; h <= high; h++) {
                    Block b = world.getBlockAt(x,h,z);
                    Material type = b.getType();
                    if (swimming && type!=Material.FIRE && type!=Material.SOUL_FIRE) continue;
                    if (h<y && (type!=Material.FIRE && type!=Material.LAVA && type!=Material.SOUL_FIRE
                            || !world.getBlockAt(x,y,z).isPassable())) continue;
                    // A large warning on a level stone path can make a wolf dodge a
                    // parallel row of fire straight into the lava on the opposite side.
                    if ((type == Material.FIRE || type == Material.SOUL_FIRE)
                            && (distanceSq <= step*step || wide && (h!=y ? distanceSq<1.6*1.6
                                : type==Material.FIRE && distanceSq<1.3*1.3 && kindling(world,x,h,z)))) {
                        // Permit parallel travel. The forward component must close on the near face.
                        Vector v = c.wolf.getVelocity();
                        if (type==Material.FIRE && distanceSq>.48*.48 && c.trek!=null && c.trek.leavingFire(x,h,z)) continue;
                        // Do not wait beside fuel for the next ignition to reach the paws.
                        boolean waiting=wide && type==Material.FIRE && v.getX()*v.getX()+v.getZ()*v.getZ()<.001
                            && distanceSq<1.2*1.2 && kindling(world,x,h,z);
                        if (!waiting && Math.copySign(ex, dx)*v.getX() + Math.copySign(ez, dz)*v.getZ() <= .003) continue;
                    } else if (type == Material.LAVA) {
                        if (h < y && stillSource(b)) {
                            if (!checkedBank) {
                                supported = stableBank(c, at);
                                checkedBank = true;
                            }
                            if (supported) continue;
                        }
                        // React before the first flow update, but never to a pool behind a retaining wall.
                        if (outer) {
                            int mx = sx == 2 ? (x+cx)/2 : x;
                            int mz = sz == 2 ? (z+cz)/2 : z;
                            if (!world.isChunkLoaded(mx >> 4, mz >> 4)
                                    || !world.getBlockAt(mx, y, mz).isPassable()) break;
                        }
                        // Only interrupt a fight beside a lower bank when the wolf could
                        // actually step into it or the bank is still advancing.
                        if (!above && clearingBank(dx, dz, distanceSq, c.wolf.getVelocity())) {
                            if ((h>=y || c.wolf.getTarget()!=null || c.focus!=null) && !c.app.hazards.lavaMoves(at)) break;
                            // Match the shorter warning from besideFall in the live scan too.
                            if (h<=y && distanceSq>1 && c.trek!=null && c.trek.crossingGap()
                                    && (draining(b) || c.wolf.getTarget()==null && c.focus==null && outlet(b,at))) continue;
                        }
                    } else {
                        if (!type.isAir() && !b.isPassable()) break;
                        continue;
                    }
                    source = new Vector(x+.5, y+.45, z+.5);
                    radius = Hazards.heatRadius(type);
                    leastSq = distanceSq;
                    break;
                }
            }
        }
        if (source!=null) return new Hazards.Zone(Hazards.Kind.HEAT,source,new Vector(),radius,0);
        // A planned takeoff has its own approach and live sweep. Only skip the
        // prediction in that case, never the direct warning above.
        if (swimming || c.focus!=null || c.wolf.getTarget()!=null || c.trek!=null && c.trek.crossingGap()) return null;
        return spreadAhead(c,at,c.wolf.getVelocity());
    }
}
