package dev.trailfang;

import io.papermc.paper.event.entity.EntityToggleSitEvent;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Location;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockSupport;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

/** Separate a standing guard's temporary actions from owner instructions. */
final class GuardDuty implements Listener {
    private final TrailFang app;
    GuardDuty(TrailFang app) { this.app=app; }

    // Losing the pursuit beyond the post radius ends combat. The same
    // visible sword can still be between the wolf and its assigned seat.
    // Walk around its reach without reacquiring a target or moving the post.
    static boolean pass(Companion c, Location at, Location home, long now) {
        Wolf w = c.wolf;
        if (w.getTarget()!=null || w.isInWater() || !w.isOnGround() || w.isInLava() ||
                w.isSitting() || w.getFireTicks()>0 || c.grudge.foes.isEmpty() ||
                c.restricted || c.transferring || c.retreating || c.emergencyRescue ||
                c.escape!=null || c.intercept!=null || c.kite!=null || c.motion.airborne() ||
                c.sitHome!=home || !PvpManeuvers.state(c).returning || !c.free() ||
                !CombatRules.pvpAllowed(w.getWorld()) || c.hazardAt(at) || !Precision.controlled(w))return false;
        double hx=home.getX()-at.getX(), hz=home.getZ()-at.getZ();
        double length=Math.hypot(hx,hz);
        if (length<4)return false;
        hx/=length; hz/=length;
        Player foe=null;
        double nearest=9, room=0;
        for (var id:c.grudge.foes) {
            var p=Bukkit.getPlayer(id);
            if (!Evasion.opponent(c,p,at))continue;
            var b=p.getLocation();
            double dx=b.getX()-at.getX(), dz=b.getZ()-at.getZ(), d=Math.hypot(dx,dz);
            if (Math.abs(b.getY()-at.getY())>1.55 || d>=nearest || d<.01 ||
                    dx*hx+dz*hz<=0 || !Evasion.visible(c,p) || !BiteWindow.armed(c,Pack.state(c),p,at,now))continue;
            double pad=BiteWindow.reach(p)+w.getWidth()*.5+.73;
            if (Math.abs(dx*hz-dz*hx)>=pad || OwnerIntent.horizontalSquared(b,home)<(pad+.5)*(pad+.5))continue;
            foe=p;
            nearest=d;
            room=pad;
        }
        if (foe==null)return false;
        var b=foe.getLocation();
        double nx=(at.getX()-b.getX())/nearest, nz=(at.getZ()-b.getZ())/nearest;
        double cross=nx*hz-nz*hx;
        double side=Math.abs(cross)<.02 ? ((w.getEntityId()&1)==0?1:-1) : Math.signum(cross);
        double away=Math.clamp((room+.12-nearest)*.9,-.86,1.15);
        for (int sign=1;sign>=-1;sign-=2) {
            double dx=nx*away-nz*side*sign, dz=nz*away+nx*side*sign;
            double scale=1.88/Math.hypot(dx,dz);
            Location pad=at.clone().add(dx*scale,0,dz*scale);
            if (!Traversal.loaded(pad) || !at.getWorld().getWorldBorder().isInside(pad) ||
                    Traversal.surface(c,pad,.01,.01)==null || Landing.touchesSculk(pad) ||
                    c.hazardAt(pad) || Traversal.walk(c,at,pad,true)==null ||
                    !c.motion.safeCombatPath(at,pad))continue;
            if (!Precision.steer(w,pad,Pace.WALK))return false;
            if (w.getPathfinder().hasPath())w.getPathfinder().stopPathfinding();
            return true;
        }
        return false;
    }

    // Step off a visibly cracking floor while still on it. Only one level
    // step; keep an existing movement order or a bite that is already possible.
    static boolean loose(Companion c,Pack.State s,Player p,Location from,Location enemy,long now,double bite) {
        Wolf w=c.wolf;
        if(c.sitHome==null || !WorkSpace.cracking(p,from,now) || !w.isOnGround() ||
                w.getTarget()!=p || w.isSitting() || w.isInWater() || w.getFireTicks()>0 ||
                c.diving.active || c.motion.airborne() || c.kite!=null || c.restricted ||
                c.escape!=null || c.retreating || c.returningHome || !c.canFight() ||
                !Evasion.threat(c,p,from) || !Evasion.visible(c,p) || !CombatRules.pvpAllowed(w.getWorld()) ||
                Math.abs(from.getY()-from.getBlockY())>.01 || !Stride.dry(c,p,from,null))return false;
        double gap=from.distance(enemy);
        if(gap<=bite || gap>5.5)return false;
        var nav=w.getPathfinder();
        if(nav.hasPath())return s.stride.keep(c,s,p,from,nav,null,Stride.Kind.POST);
        var middle=from.toBlockLocation().add(.5,0,.5);
        Location best=null;double cost=Double.POSITIVE_INFINITY;
        for(int i=0;i<4;i++) {
            int dx=i==0?1:i==1?-1:0,dz=i==2?1:i==3?-1:0;
            Location pad=middle.clone().add(dx,0,dz);
            if(pad.distance(enemy)<gap-.15 || !Perch.guardRoom(c,pad) || !Stride.dry(c,p,pad,null) ||
                    !Bank.land(from,pad) || !c.motion.safeCombatPath(from,pad) ||
                    Traversal.walk(c,from,pad,false)==null ||
                    Traversal.surface(c,pad.clone().add(.25*dx,0,.25*dz),.01,.01)==null)continue;
            double score=Evasion.crowd(c,pad,now)+Math.abs(pad.distance(enemy)-gap)*.6+from.distance(pad)*.25;
            if(score<cost){best=pad;cost=score;}
        }
        return best!=null && s.stride.issue(c,s,p,from,nav,null,best,Stride.Kind.POST,3);
    }

    // A web impedes movement. A pointed tip is unsafe to fall onto. Neither
    // burns a standing wolf. Landing, teleport and route checks keep their
    // original exclusions, as do real heat, explosives and other dangers.
    static boolean escape(Material m) {
        return m!=Material.COBWEB && m!=Material.POINTED_DRIPSTONE && Landing.danger(m);
    }
    private static final double[] TURNS={0,.785,-.785,1.571,-1.571,2.356,-2.356,Math.PI};
    // Local steering can leave a cell already touching the body, never
    // authorize a path into fresh webbing. Full floor and free headroom only.
    static boolean webbed(Location a,double half) {
        return touching(a,half,Material.COBWEB);
    }

    static boolean touching(Location a,double half,Material type) {
        int y=a.getBlockY();
        for(int x=Location.locToBlock(a.getX()-half);x<=Location.locToBlock(a.getX()+half);x++)
            for(int z=Location.locToBlock(a.getZ()-half);z<=Location.locToBlock(a.getZ()+half);z++)
                if(a.getWorld().isChunkLoaded(x>>4,z>>4) &&
                        a.getWorld().getBlockAt(x,y,z).getType()==type)return true;
        return false;
    }

    static Location wayOut(Companion c,Location from,double dx,double dz,double half) {
        return wayOut(c,from,dx,dz,half,Material.COBWEB);
    }

    private static Location wayOut(Companion c,Location from,double dx,double dz,double half,Material leaving) {
        var world=from.getWorld();
        int y=from.getBlockY();
        for(int n=1;n<=11;n++) {
            Location a=from.clone().add(dx*n*.16,0,dz*n*.16);
            if(!Traversal.loaded(a) || !world.getWorldBorder().isInside(a) ||
                    c.wolf.collidesAt(a) || !c.motion.safeCombatPath(from,a))return null;
            boolean tangled=false;
            for(int x=Location.locToBlock(a.getX()-half);x<=Location.locToBlock(a.getX()+half);x++)
                for(int z=Location.locToBlock(a.getZ()-half);z<=Location.locToBlock(a.getZ()+half);z++) {
                    if(!world.isChunkLoaded(x>>4,z>>4))return null;
                    var floor=world.getBlockAt(x,y-1,z);
                    if(Landing.danger(floor.getType()) || !floor.getBlockData().isFaceSturdy(BlockFace.UP,BlockSupport.FULL))
                        return null;
                    var body=world.getBlockAt(x,y,z);
                    if(body.getType()==leaving) {
                        if(Math.abs(from.getX()-x-.5)>.5+half || Math.abs(from.getZ()-z-.5)>.5+half)return null;
                        tangled=true;
                    } else if(body.isLiquid() || Landing.danger(body.getType()))return null;
                    var top=world.getBlockAt(x,y+1,z);
                    if(top.isLiquid() || Landing.danger(top.getType()))return null;
                }
            // A paw can be clear after .16 or .32 while a .48 stride
            // already crosses into the far wall or the opposite web.
            // Keep the original minimum for Brink's dry heat-buffer test.
            if(!tangled && (n>=3 || (dx==0 || dz==0) && touching(from,half,leaving))){
                if(!c.hazardAt(a))return a;
                if(leaving!=Material.WITHER_ROSE)return null;
            }
        }
        return null;
    }

    // A non-solid flower can already overlap one paw. Leave only cells
    // touching the animal now. Never allow transit through a new rose.
    static boolean leaveRose(Companion c,Location a){
        var w=c.wolf;
        double half=w.getWidth()*.5-.001;
        if(!w.isOnGround() || w.isInWater() || w.isInLava() || w.getFireTicks()>0 ||
                w.isSitting() || w.isLeashed() || w.isInsideVehicle() || !c.free() ||
                c.emergencyRescue || c.transferring || c.diving.active || c.motion.airborne() ||
                Math.abs(a.getY()-a.getBlockY())>.02 || !touching(a,half,Material.WITHER_ROSE) ||
                Hazards.explosiveThreat(c.app.hazards.scan(a),Hazards.body(a))!=null)return false;
        Location best=null;
        double cost=Double.POSITIVE_INFINITY;
        for(double angle:TURNS){
            double x=Math.cos(angle),z=Math.sin(angle);
            var exit=wayOut(c,a,x,z,half,Material.WITHER_ROSE);
            if(exit==null || Landing.touchesSculk(exit))continue;
            var brake=exit.clone().add(x*.31,0,z*.31);
            if(!Traversal.loaded(brake) || Traversal.surface(c,brake,.05,.05)==null ||
                    Traversal.across(c,exit,brake)==null)continue;
            double score=exit.distanceSquared(a);
            if(c.escape!=null && c.escape.getWorld()==a.getWorld())score+=.025*exit.distanceSquared(c.escape);
            if(score<cost){cost=score;best=exit;}
        }
        if(best==null || !Precision.steer(w,best,c.app.cfg.fleeSpeed))return false;
        if(w.getPathfinder().hasPath())w.getPathfinder().stopPathfinding();
        return true;
    }

    private static boolean tangled(Companion c,Location from,double half) {
        Wolf w=c.wolf;
        return half>.01 && Math.abs(from.getY()-from.getBlockY())<=.01 &&
                webbed(from,half) && w.isOnGround() && !w.isInWater() && !w.isInLava() &&
                w.getFireTicks()<=0 && !c.diving.active && !c.motion.airborne() &&
                c.escape==null && c.kite==null && c.intercept==null && !c.emergencyRescue &&
                !c.transferring && !c.restricted && !c.retreating && !c.returningHome &&
                !c.returningToOwner && c.app.time>=c.recallUntil &&
                !w.isSitting() && !w.isLeashed() && !w.isInsideVehicle();
    }

    // A melee hold on the current spot must not hide a usable way out.
    // The regular guard branch still owns the move and checks the route.
    static boolean needsExit(Companion c,Player p,Location from) {
        Wolf w=c.wolf;
        if(!tangled(c,from,w.getWidth()*.5-.001) || !PursuitPolicy.chasing(c,p) ||
                !Evasion.threat(c,p,from) || !Evasion.visible(c,p))return false;
        double bite=Tactics.meleeReach(w,p);
        return from.distanceSquared(p.getLocation())>bite*bite || !w.hasLineOfSight(p);
    }

    // The edges of a web are aligned with the grid, regardless of where
    // the opponent moved. Prefer a short exit that doesn't close the gap.
    static Location opening(Companion c,Player p,Location from,Location enemy,double half) {
        double start=from.distance(enemy),best=Double.POSITIVE_INFINITY;
        Location chosen=null;
        for(int i=0;i<4;i++) {
            int dx=i==0?1:i==1?-1:0,dz=i==2?1:i==3?-1:0;
            Location a=wayOut(c,from,dx,dz,half);
            if(a==null || !Stride.inside(c,p,a))continue;
            double score=from.distance(a)+1.25*Math.max(0,start-a.distance(enemy));
            if(score<best){chosen=a;best=score;}
        }
        if(chosen!=null)return chosen;
        double heading=Math.atan2(enemy.getZ()-from.getZ(),enemy.getX()-from.getX());
        for(double turn:TURNS) {
            Location a=wayOut(c,from,Math.cos(heading+turn),Math.sin(heading+turn),half);
            if(a!=null && Stride.inside(c,p,a))return a;
        }
        return null;
    }

    static boolean untangle(Companion c,Player p,Location from,Location enemy,double distance,double bite) {
        Wolf w=c.wolf;
        double half=w.getWidth()*.5-.001;
        if(!tangled(c,from,half) || distance<=bite && w.hasLineOfSight(p))return false;
        Location exit=opening(c,p,from,enemy,half);
        if(p!=null && (exit==null || exit.distanceSquared(enemy)+.05<distance*distance)){
            var lower=StairExit.choose(c,Pack.state(c),p,from,enemy,true);
            if(lower!=null)exit=lower;
        }
        // If sealed in, never issue a new route through the surrounding
        // web. Check again on the next decision. Vanilla owns the slowdown.
        if(!Precision.steer(w,exit==null?from:exit,Pace.WALK))return false;
        if(w.getPathfinder().hasPath())w.getPathfinder().stopPathfinding();
        return true;
    }

    /** Escapes cobwebs during general non-PvP following toward the owner/goal. */
    static boolean untangleFollow(Companion c, Location from, Location goal, double speed) {
        Wolf w = c.wolf;
        double half = w.getWidth() * .5 - .001;
        if (!tangled(c, from, half) || goal == null || goal.getWorld() != from.getWorld() || !Precision.controlled(w)) {
            return false;
        }
        boolean sneak = c.ownerSneaking();
        double startDist = from.distance(goal);
        Location chosen = null;
        double best = Double.POSITIVE_INFINITY;
        for (int i = 0; i < 4; i++) {
            int dx = i == 0 ? 1 : i == 1 ? -1 : 0, dz = i == 2 ? 1 : i == 3 ? -1 : 0;
            Location a = wayOut(c, from, dx, dz, half);
            if (a == null || (sneak && Landing.touchesSculk(a))) continue;
            double score = from.distance(a) + 0.55 * (a.distance(goal) - startDist);
            if (score < best) {
                best = score;
                chosen = a;
            }
        }
        if (chosen == null) {
            double heading = Math.atan2(goal.getZ() - from.getZ(), goal.getX() - from.getX());
            for (double turn : TURNS) {
                Location a = wayOut(c, from, Math.cos(heading + turn), Math.sin(heading + turn), half);
                if (a != null && (!sneak || !Landing.touchesSculk(a))) {
                    chosen = a;
                    break;
                }
            }
        }
        if (chosen == null || !Precision.steer(w, chosen, speed)) return false;
        if (w.getPathfinder().hasPath()) w.getPathfinder().stopPathfinding();
        return true;
    }

    // The normal bank plan had no route. Wait for a real stall, recover
    // support under our paws first, then consider a short dry move toward
    // a visible partner. Never authorize a new wade or a charge at the target.
    static boolean rejoinBank(Companion c,Pack.State s,Pack.History h,Player p,Location here,
                              Location enemy,Pack.Role role,long now,double distance,double reach) {
        Wolf wolf=c.wolf;
        if(c.sitHome==null || distance>14 || distance<reach+3 ||
                !PursuitPolicy.chasing(c,p) || !wolf.isOnGround() || wolf.isInWater() ||
                wolf.getFireTicks()>0 || c.diving.active || c.motion.airborne() || c.kite!=null ||
                s.evasion.pressured(now) || wolf.getPathfinder().hasPath() || Vitals.of(c).exposure>=.74)
            return false;
        if(s.bankOrigin==null || s.bankOrigin.getWorld()!=here.getWorld() || s.bankLast<s.started ||
                now-s.bankLast>16 || s.bankOrigin.distanceSquared(here)>.25) {
            s.bankOrigin=here.clone();
            s.bankSince=now;
        }
        s.bankLast=now;
        if(now-s.bankSince<32 || c.app.paths>=c.app.cfg.pathBudget)return false;
        s.bankSince=now;
        Location pad=regain(c,p,here);
        if(pad!=null && !Hunt.inReach(c,p,pad,1.) && Hunt.crowd(c,role,pad,true)==0 &&
                h.tactics.trapCost(pad,now)<=0 && Precision.steer(wolf,pad,Pace.WALK))return true;
        Location visible=null;
        double nearest=Double.POSITIVE_INFINITY;
        for(var m:role.positions) {
            if(m.id().equals(wolf.getUniqueId()) || m.at().getWorld()!=here.getWorld())continue;
            double gap=m.at().distanceSquared(here);
            if(gap<12.25 || gap>144 || gap>=nearest || m.at().distanceSquared(enemy)>(distance-1)*(distance-1))
                continue;
            Companion mate=c.app.pets.get(m.id());
            if(mate==null || mate.sitHome==null || !c.ownerId.equals(mate.ownerId) ||
                    !PursuitPolicy.chasing(mate,p) || !wolf.hasLineOfSight(mate.wolf) ||
                    !mate.wolf.hasLineOfSight(p))continue;
            visible=m.at();
            nearest=gap;
        }
        if(visible==null)return false;
        Location step=bankStep(c,p,here,enemy,visible,reach,h,role,now);
        return step!=null && s.stride.issue(c,s,p,here,wolf.getPathfinder(),null,step,Stride.Kind.BANK,6);
    }

    private static final double[] BANK_STEPS={2.8,1.8,1.25};
    private static final double[] BANK_TURNS={0,.35,-.35,.7,-.7,1.04,-1.04};

    static Location bankStep(Companion c,Player p,Location from,Location enemy,Location mate,
                             double reach,Pack.History h,Pack.Role role,long now) {
        var direction=mate.toVector().subtract(from.toVector()).setY(0);
        if(direction.lengthSquared()<12.25)return null;
        direction.normalize();
        double distance=from.distance(enemy),toMate=from.distance(mate);
        Location result=null;
        double best=Double.POSITIVE_INFINITY;
        for(double len:BANK_STEPS)for(double turn:BANK_TURNS) {
            var want=from.clone().add(direction.clone().rotateAroundY(turn).multiply(len));
            var pad=Hunt.ground(c,p,from,want,null);
            if(pad==null || pad.distance(enemy)>distance+.45 || pad.distance(enemy)<reach+1.35 ||
                    pad.distanceSquared(mate)<7.84 || pad.distance(mate)>toMate-.8 ||
                    Hunt.crowd(c,role,pad,true)>0 || h.tactics.trapCost(pad,now)>0 ||
                    !Bank.land(from,pad) || !Stride.dry(c,p,pad,null) || c.hazardAt(pad) ||
                    Traversal.walk(c,from,pad,true)==null)continue;
            double cost=pad.distance(enemy)+.5*pad.distance(mate)+Math.abs(turn)*.25;
            if(cost<best){best=cost;result=pad;}
        }
        return result;
    }

    // Standing on a lip can leave one paw over water or air. Routes that
    // require dry support then reject even the first step. Re-centre on the
    // full block already underfoot. Never step across a gap or onto a new ledge.
    static Location regain(Companion c,Player p,Location from) {
        var w=c.wolf;
        double half=w.getWidth()*.5-.001;
        int y=from.getBlockY();
        if(half<=.05 || half>=.49 || Math.abs(from.getY()-y)>.01 ||
                !Traversal.loaded(from) || c.hazardAt(from) || w.collidesAt(from) ||
                Traversal.surface(c,from,.01,.01)!=null)return null;
        var world=from.getWorld();
        Location best=null;
        double nearest=.81;
        for(int x=Location.locToBlock(from.getX()-half);x<=Location.locToBlock(from.getX()+half);x++)
            for(int z=Location.locToBlock(from.getZ()-half);z<=Location.locToBlock(from.getZ()+half);z++) {
                if(!world.isChunkLoaded(x>>4,z>>4))return null;
                var floor=world.getBlockAt(x,y-1,z);
                if(Landing.danger(floor.getType()) || floor.isLiquid() || !Traversal.footing(floor))continue;
                Location a=new Location(world,x+.5,y,z+.5);
                double gap=a.distanceSquared(from);
                if(gap>=nearest || gap<.04 || !Stride.inside(c,p,a) ||
                        Traversal.surface(c,a,.01,.01)==null || !c.motion.safeCombatPath(from,a))continue;
                boolean ok=true;
                for(int n=1;n<=6;n++){
                    Location q=from.clone().add((a.getX()-from.getX())*n/6,0,(a.getZ()-from.getZ())*n/6);
                    if(!world.getWorldBorder().isInside(q) || w.collidesAt(q) || q.getBlock().isLiquid()
                            || Landing.danger(q.getBlock().getType()) || c.hazardAt(q)){ok=false;break;}
                }
                if(ok){nearest=gap;best=a;}
            }
        return best;
    }

    @EventHandler(priority=EventPriority.LOWEST)
    public void endStep(com.destroystokyo.paper.event.server.ServerTickEndEvent e){Coat.finish();}

    @EventHandler
    public void shutdown(org.bukkit.event.server.PluginDisableEvent e){
        if(e.getPlugin()==app)Coat.finish();
    }

    @EventHandler(priority=EventPriority.NORMAL,ignoreCancelled=true)
    public void step(com.destroystokyo.paper.event.entity.EntityJumpEvent e){
        if(!(e.getEntity() instanceof Wolf w))return;
        var c=app.pets.get(w.getUniqueId());
        if(c==null || c.wolf!=w)return;
        var state=Pack.data.get(c);
        if (w.isOnGround() && !w.isInWater() && !w.isInLava() && w.getFireTicks() <= 0
                && w.getNoDamageTicks() == 0 && Decision.resting(c)) {
            // An idle stroll that needs a jump may simply end here.
            if (w.getPathfinder().hasPath()) w.getPathfinder().stopPathfinding();
            e.setCancelled(true);
            return;
        }
        if(c.trek!=null && c.trek.walking(app.time)) { e.setCancelled(true); return; }
        if(c.goal!=null && c.goal.surface.steering(app.time) && !c.motion.airborne()
                && c.escape==null && w.getNoDamageTicks()==0 && w.getTarget()==null
                && w.isOnGround() && !w.isInWater() && !w.getPathfinder().hasPath()) {
            e.setCancelled(true);
            return;
        }
        if(state!=null && (state.precision.fine.walking(c) || state.precision.mesh.walking(c) || state.vault.walking(c) || state.relief.walking(c) || state.shortcut.walking(c) ||
                !state.vault.leaping(c) && !state.relief.leaping(c) && !state.shortcut.leaping(c) && NarrowLane.unsafeJump(c)))e.setCancelled(true);
    }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void lifted(com.destroystokyo.paper.event.entity.EntityJumpEvent e){
        if(!(e.getEntity() instanceof Wolf w))return;
        var c=app.pets.get(w.getUniqueId());
        if(c==null || c.wolf!=w)return;
        var state=Pack.data.get(c);
        if(state!=null)state.footstep.lift(c);
    }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void transport(org.bukkit.event.entity.EntityTeleportEvent e){
        if(!(e.getEntity() instanceof Wolf w))return;
        Companion c=app.pets.get(w.getUniqueId());
        if(c==null || c.wolf!=w)return;
        var state=Pack.data.get(c);
        if(state!=null)state.seat.transported(c);
    }

    // Vanilla SitWhenOrderedToGoal can sit a tame wolf with an absent owner
    // whenever its higher-priority chase yields (e.g. to escape a blast).
    // Do not convert that pose into a new post or forgive its existing foe.
    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=true)
    public void automaticSeat(EntityToggleSitEvent e) {
        if(app.syncingPack || !(e.getEntity() instanceof Wolf w))return;
        Companion pet=app.pets.get(w.getUniqueId());
        if(pet==null || pet.wolf!=w || pet.sitHome==null || pet.returningHome ||
                pet.transferring || !pet.ownerId.equals(w.getOwnerUniqueId()))return;
        var owner=Bukkit.getPlayer(pet.ownerId);
        if(owner!=null && owner.getWorld()==w.getWorld())return;
        // The absent-owner goal also calls stand after a cancelled sit.
        // A standing pet has no pose to change. Do not let this no-op
        // consume the one toggle available for a real order this tick.
        if(!e.getSittingState() && (w.isSitting() || !RestingPost.walking(pet)))return;
        e.setCancelled(true);
        if(pet.escape!=null)Pack.state(pet).seatBlocked=app.time;
    }
}
