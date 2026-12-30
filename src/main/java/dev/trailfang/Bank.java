package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import static dev.trailfang.Stride.Kind;

/** A bank is useful cover and an attack surface. No blind crossings of deep
 * water. A wade requires a floor, air, an exit and permission along the route. */
final class Bank {
    private Bank() {}

    static boolean shallow(Companion c,Location at,Location hazard) {
        if(!Evasion.shallow(c,at,hazard) || c.wolf.collidesAt(at))return false;
        var block=at.clone().subtract(0,1,0).getBlock();
        return block.getBlockData().isFaceSturdy(org.bukkit.block.BlockFace.UP,
                org.bukkit.block.BlockSupport.FULL);
    }

    private static boolean canWade(Companion c) {
        return !c.diving.active && !c.motion.airborne() && !c.wolf.isUnderWater() &&
                c.wolf.getRemainingAir()>=100 && c.app.cfg.swimSpeed>0 && c.wolf.getFireTicks()<=0;
    }

    static boolean wadable(Companion c,Player p,Location from,Location end,Location hazard) {
        return wadable(c, p, from, end, hazard, false);
    }

    // A bucket flooded a level floor. The wolf is on the bed, not on the raised
    // bank used by Waterline. Every wet column still needs a solid base and air.
    static boolean flooded(Companion c, Player p, Location from, Location end) {
        return wadable(c, p, from, end, null, true);
    }

    private static boolean wadable(
            Companion c, Player p, Location from, Location end, Location hazard, boolean flooded) {
        if(!canWade(c) || !Traversal.loaded(from) || !Traversal.loaded(end) ||
                from.getWorld()!=end.getWorld() || !Stride.inside(c,p,end) || from.distanceSquared(end)>25 ||
                !Footing.clear(from,end) || !c.motion.safeCombatPath(from,end))return false;
        int top = flooded ? Integer.MIN_VALUE : Waterline.crossing(from, end);
        if(top!=Integer.MIN_VALUE)return Waterline.clear(c,p,from,end,hazard,top);
        if(Math.abs(from.getY()-end.getY())>.62)return false;
        int n=Math.max(1,(int)Math.ceil(from.distance(end)/.22));
        double wet=0;
        int x=Integer.MIN_VALUE,z=Integer.MIN_VALUE;
        boolean water=false;
        for(int i=0;i<=n;i++) {
            double f=(double)i/n;
            Location a=from.clone().multiply(1-f).add(end.getX()*f,end.getY()*f,end.getZ()*f);
            if(!Traversal.loaded(a) || PvpTactics.nearAvoid(a,hazard) || c.wolf.collidesAt(a))return false;
            if(a.getBlockX()!=x || a.getBlockZ()!=z || i==n) {
                x=a.getBlockX();z=a.getBlockZ();
                water=a.getBlock().getType()==Material.WATER;
                if(water ? !shallow(c,a,hazard) : Traversal.pad(c,a)==null)return false;
            }
            if(water)wet+=from.distance(end)/n;
            if(wet>2.35)return false;
        }
        return true;
    }

    // A dry shortcut across an intervening pool must fail even if the path
    // happens to report only its last node.
    static boolean land(Location from,Location end) {
        double length=from.distance(end);
        if(length>32)return false;
        int n=(int)Math.ceil(length/.32);
        for(int i=1;i<=n;i++) {
            double f=(double)i/n;
            Location a=from.clone().add((end.getX()-from.getX())*f,(end.getY()-from.getY())*f,
                    (end.getZ()-from.getZ())*f);
            if(!Traversal.loaded(a))return false;
            if(!ShoreApproach.water(a))continue;
            // The chord between two jump nodes cuts through the upper
            // block. Only its own solid leaf support can mask this sample.
            Location high=from.getY()>end.getY()?from:end;
            if(Math.abs(Math.abs(from.getY()-end.getY())-1)>.001 ||
                    a.getBlockX()!=high.getBlockX() || a.getBlockZ()!=high.getBlockZ() ||
                    high.getY()!=a.getBlockY()+1 || Traversal.openWater(a))return false;
        }
        return true;
    }

    static boolean exit(Companion c,Player p,Location point,Location hazard) {
        int top=Waterline.surface(point);
        for(int i=0;i<4;i++) {
            for(int d=1;d<=2;d++) {
                Location dry=point.clone().add(i==0?d:i==1?-d:0,0,i==2?d:i==3?-d:0);
                if(Stride.dry(c,p,dry,hazard) && wadable(c,p,point,dry,hazard))return true;
                if(top!=Integer.MIN_VALUE && Math.abs(dry.getY()-top)>.05) {
                    dry.setY(top);
                    if(Stride.dry(c,p,dry,hazard) && wadable(c,p,point,dry,hazard))return true;
                }
            }
        }
        return false;
    }

    static boolean exposed(Companion c,Player p,Location at,double margin) {
        double weapon=Rush.spear(p.getInventory().getItemInMainHand().getType()) &&
                c.wolf.hasLineOfSight(p)?Math.max(0,Rush.TIP-PvpManeuvers.reach(p)):0;
        return Hunt.inReach(c,p,at,margin+weapon);
    }

    // Once both fighters are dry, they may be on opposite banks.
    // Stay on this bank and close the distance in stages until the normal melee plan can see
    // a dry line. Never replace this detour with a swim at the player.
    static boolean skirt(Companion c,Pack.State s,Player p,Location from,Location target,
                         Pack.Role role,Pathfinder nav,long t,double d){
        if(s.wetLast<0 || t-s.wetLast>260 || !c.wolf.isOnGround() || c.wolf.isInWater() ||
                c.wolf.getFireTicks()>0 || c.motion.airborne() || c.diving.active ||
                c.retreating || c.ownerSneaking() || c.onUrgentMission() || c.restricted || c.reflex.leads(t) ||
                Math.abs(from.getY()-target.getY())>.65 || !PursuitPolicy.chasing(c,p) ||
                !Stride.inside(c,p,target) || !Evasion.visible(c,p) ||
                !ShoreApproach.cross(from,target))return false;
        double length=Math.min(5.8,d-BiteWindow.reach(p)-1.65);
        if(length<2.0)return false;
        if(s.stride.keep(c,s,p,from,nav,null,Kind.SHORE))return true;
        // A paw can still hang over water after climbing onto the bank.
        // Use the supported block already underfoot before chaining dry paths.
        Location solid=GuardDuty.regain(c,p,from);
        if(solid!=null && !Landing.touchesSculk(solid) && !exposed(c,p,solid,.75) &&
                Hunt.crowd(c,role,solid,true)==0 && s.enemy(p.getUniqueId()).tactics.trapCost(solid,t)<=0 &&
                Precision.steer(c.wolf,solid,Pace.WALK)){
            s.stride.reset();
            Pack.hold(s,nav);
            s.next=0;
            return true;
        }
        if(t<s.bankProbe)return false;
        s.bankProbe=t+4;
        double dx=target.getX()-from.getX(), dz=target.getZ()-from.getZ();
        boolean longerX=Math.abs(dx)>Math.abs(dz);
        for(int i=0;i<2;i++){
            boolean alongX=i==0?longerX:!longerX;
            double delta=alongX?dx:dz;
            if(Math.abs(delta)<.82)continue;
            double step=Math.clamp(delta,-length,length);
            var wish=from.clone().add(alongX?step:0,0,alongX?0:step).toBlockLocation().add(.5,0,.5);
            var pad=Hunt.ground(c,p,from,wish,null);
            if(pad==null || pad.distance(target)>d-.04 || !land(from,pad) ||
                    !Perch.guardRoom(c,pad) || Landing.touchesSculk(pad) ||
                    Hunt.crowd(c,role,pad,true)>0 || exposed(c,p,pad,.74) ||
                    s.enemy(p.getUniqueId()).tactics.trapCost(pad,t)>0)continue;
            if(s.stride.issue(c,s,p,from,nav,null,pad,Kind.SHORE,13))return true;
        }
        return false;
    }

    // Close long sight lines in dry stages. A whole pack must not wait at
    // home because none of the near-bank positions was inside the first scan.
    private static boolean stage(Companion c,Pack.State s,Player p,Location here,Location center,
                                 Vector radial,Pack.Role role,Pathfinder nav,Location hazard) {
        if(!c.wolf.hasLineOfSight(p) || !c.wolf.isOnGround() || c.returningHome ||
                c.retreating || c.escape!=null || !Stride.inside(c,p,center))return false;
        if(s.stride.keep(c,s,p,here,nav,hazard,Kind.BANK))return true;
        if(c.app.time<s.bankProbe)return false;
        s.bankProbe=c.app.time+5;
        Location dryStep=null;
        int side=(c.wolf.getEntityId()&1)==0?1:-1;
        for(double turn:new double[]{.17*side,0,-.38*side,.55*side}) {
            Location wish=here.clone().add(radial.clone().rotateAroundY(turn).multiply(-8));
            Location pad=Hunt.ground(c,p,here,wish,hazard);
            if(pad!=null && pad.distance(center)<here.distance(center)-3 && land(here,pad) &&
                    !exposed(c,p,pad,.35) && Hunt.crowd(c,role,pad,true)<1){
                if(s.stride.issue(c,s,p,here,nav,hazard,pad,Kind.BANK,9))return true;
                if(dryStep==null || turn==0)dryStep=pad;
            }
        }
        // A swimmer can leave a dry wolf facing a field of low points.
        // Retain the approved staging pad. No new wade or approach to water.
        if(dryStep!=null && hazard==null && !nav.hasPath() && !c.wolf.isInWater() &&
                !s.evasion.pressured(c.app.time) && Vitals.of(c).exposure<.74 &&
                s.precision.fine.bank(c,here,dryStep,center)){
            s.stride.reset();s.goal=null;s.next=0;s.controlling=true;s.bankProbe=c.app.time+1;
            return true;
        }
        return false;
    }

    // A hit can push a swimmer onto the bank but leave its hind legs in
    // reach. Finish moving clear before resuming normal bank approaches.
    private static boolean clearLip(Companion c,Pack.State s,Player p,Location here,Location center,
                                    Vector radial,Pack.Role role,Pathfinder nav) {
        if(!c.wolf.isOnGround() || !c.wolf.hasLineOfSight(p) || c.retreating || c.returningHome ||
                c.escape!=null || !Stride.inside(c,p,center))return false;
        double range=Rush.spear(p.getInventory().getItemInMainHand().getType())?
                Math.max(Rush.TIP,PvpManeuvers.reach(p)):PvpManeuvers.reach(p);
        double d=Math.sqrt(OwnerIntent.horizontalSquared(here,center));
        if(d>range+3.0)return false;
        if(d>=range+1.15 && !exposed(c,p,here,.55) && Stride.dry(c,p,here,null) &&
                Hunt.crowd(c,role,here,true)<.6) {
            s.stride.reset();s.flank=false;s.avoiding=false;s.next=0;
            c.resolve.inFormation(c.app.time);
            Pack.hold(s,nav);c.wolf.lookAt(p,30,25);
            return true;
        }
        if(s.goal!=null && s.goal.getWorld()==center.getWorld() &&
                !exposed(c,p,s.goal,.55) && s.stride.keep(c,s,p,here,nav,null,Kind.SCREEN))return true;
        for(double turn:new double[]{.22*s.side,-.22*s.side,0,.6*s.side,-.6*s.side}) {
            Location wish=center.clone().add(radial.clone().rotateAroundY(turn).multiply(range+1.85));
            Location pad=Hunt.ground(c,p,here,wish,null);
            if(pad==null || !land(here,pad) || exposed(c,p,pad,.65) ||
                    Hunt.crowd(c,role,pad,true)>1.2 || !Perch.guardRoom(c,pad))continue;
            if(s.stride.issue(c,s,p,here,nav,null,pad,Kind.SCREEN,5))return true;
        }
        return false;
    }

    /** A loaded crossbow on an island covers a short stretch of the bank.
     * Avoid weaving straight into the channel. Keep a usable dry approach. */
    static final class Archer {
        private long until,turn;
        private int side;
        private Location from;
        void reset(){until=turn=-1;from=null;side=0;}

        boolean move(Companion c,Pack.State s,Player p,Location a,Location b,Pathfinder nav,long t){
            if(c.app.cfg.arrowDodgeMode==Settings.ArrowDodgeMode.OFF || c.pvpCover ||
                    !PvpTactics.holdingRanged(p) || !AfterRetreat.ready(c,s,p,a,t,true) ||
                    Reputation.intervening(c) || c.hazardAt(a) || !Evasion.visible(c,p) ||
                    !ShoreApproach.cross(a,b) || !BlastRisk.loaded(a.getWorld(),b.toVector(),a,.5))return false;
            double x=a.getX()-b.getX(),z=a.getZ()-b.getZ(),d=Math.hypot(x,z);
            if(d<2 || d>12)return false;
            x/=d;z/=d;
            var facing=b.getDirection().setY(0);
            if(facing.lengthSquared()<.01 || facing.normalize().dot(new Vector(x,0,z))<.38)return false;
            if(Reflex.ticksToShot(p)>=0 && Math.abs(facing.getX()*z-facing.getZ()*x)*d<1.6){
                until=t+9;from=b;
            }
            if(t>until || from==null || from.getWorld()!=a.getWorld() || from.distanceSquared(b)>2.25)return false;
            if(nav.hasPath()){
                var path=nav.getCurrentPath();
                var end=path==null?null:PathNodes.end(c,path);
                if(end!=null && end.distanceSquared(b)<2.56 && Routes.usable(c,path,b,true))return false;
            }
            if(t>=turn || side==0){
                side=side==0?(s.side==0?1:s.side):-side;turn=t+18;
            }
            // Aim first for a place where the arrow cannot reach the body.
            if(RangedThreat.cover(c,p,a,nav,t,null,true)){
                s.stride.reset();s.goal=null;s.controlling=s.avoiding=true;s.next=0;return true;
            }
            for(double length:new double[]{2.14,1.34,.82})for(double away:new double[]{.14,.62})
                for(int sign:new int[]{side,-side}){
                    var q=a.clone().add(z*length*sign+x*away,0,-x*length*sign+z*away);
                    if(!AfterRetreat.pad(c,s,p,a,q,t) || !Stride.clear(c,p,a,q) || !land(a,q) ||
                            NarrowLane.unsafe(q) || Evasion.crowd(c,q,t)>.86 || Traversal.across(c,a,q)==null)continue;
                    var brake=q.clone().add(z*.45*sign,0,-x*.45*sign);
                    if(!AfterRetreat.pad(c,s,p,q,brake,t) || !land(q,brake) || Traversal.across(c,q,brake)==null)continue;
                    side=sign;
                    return s.support.guard(c,s,p,a,q,nav,t);
                }
            return false;
        }
    }

    /** The vanilla coat keeps drying when the feet move. While a visible
     * swimmer covers the shore we can move along a dry part of the bank
     * instead of waiting for the whole animation with no path. */
    static final class Drying {
        private int side;
        private long until, last=-100;

        void reset() { side=0; until=0; last=-100; }

        boolean move(Companion c,Pack.State s,Player p,Location a,Location b,
                     Vector radial,double distance,double facing,Pathfinder nav,long t) {
            var w=c.wolf;
            if(!w.isWet() || w.isInWater() || w.isInRain() || w.isUnderWater() || !p.isInWater() ||
                    facing<.5 || distance>10 || Math.abs(a.getY()-b.getY())>1.8 ||
                    nav.hasPath() || c.reflex.leads(t) || c.diving.needsRescue ||
                    Reputation.intervening(c) || !AfterRetreat.onFoot(c,p,a,t,true,false) ||
                    !BiteWindow.armed(c,s,p,a,t) || !Evasion.visible(c,p) || !Stride.inside(c,p,b) ||
                    c.hazardAt(a) || Landing.touchesSculk(a) || NarrowLane.unsafe(a) ||
                    !Stride.dry(c,p,a,null) || exposed(c,p,a,.48))return false;
            if(t-last>3) {
                // Let an active approach, retreat or impulse finish.
                var v=w.getVelocity();
                if(v.getX()*v.getX()+v.getZ()*v.getZ()>.0036)return false;
                side=s.side==0?1:s.side;
                until=t+8;
            } else if(t>=until) {
                side=-side;
                until=t+10;
            }
            for(int hand:new int[]{side,-side}) {
                double away=distance>6.4?-.64:.14;
                var delta=new Vector(radial.getZ()*hand,0,-radial.getX()*hand)
                        .multiply(1.26).add(radial.clone().multiply(away));
                var step=a.clone().add(delta);
                var brake=step.clone().add(delta.normalize().multiply(.48));
                if(!clear(c,s,p,a,step,t) || !clear(c,s,p,step,brake,t))continue;
                if(!s.support.guard(c,s,p,a,step,nav,t))return false;
                side=hand; last=t;
                return true;
            }
            return false;
        }

        private static boolean clear(Companion c,Pack.State s,Player p,Location a,Location q,long t) {
            return AfterRetreat.pad(c,s,p,a,q,t) && !exposed(c,p,q,.55) && Stride.clear(c,p,a,q)
                    && land(a,q) && !NarrowLane.unsafe(q) && Evasion.crowd(c,q,t)<.75
                    && Traversal.across(c,a,q)!=null;
        }
    }

    // A swimmer can point a sword up at the entire lip while staying
    // below the wolf's bite. Judge the approach before the direct swim
    // controller takes it, even when Depth Strider makes the water fast.
    static boolean defended(Companion c,Pack.State s,Player p,Location a,Location b,Vector radial,
                            double facing,Pack.Role role,Pathfinder nav,long t,double bite){
        var w=c.wolf;
        boolean watched=t<=role.lipThreatUntil && role.lipThreat!=null && role.lipThreat.getWorld()==b.getWorld()
                && role.lipThreat.distanceSquared(b)<10.24 && !c.resolve.showingBack(p.getUniqueId(),a,t);
        if(!p.isInWater() || facing<.5 && !watched || c.diving.active || c.motion.airborne() || c.rest.deepOwner ||
                c.diving.needsRescue || c.emergencyRescue || c.escape!=null || c.kite!=null ||
                c.intercept!=null || c.returningHome || c.returningToOwner || c.retreating ||
                c.restricted || c.transferring || w.getFireTicks()>0 || w.getTarget()!=p ||
                !c.canFight() || !Stride.inside(c,p,b) || !PursuitPolicy.chasing(c,p) ||
                !BiteWindow.armed(c,s,p,a,t) || !Evasion.visible(c,p))return false;
        double reach=BiteWindow.reach(p);
        if(!exposed(c,p,a,2.6) || a.distanceSquared(b)<=bite*bite && c.nextAttack<=t &&
                !Duel.waitHit(c,p,facing,role.positions.isEmpty()))return false;
        var h=s.enemy(p.getUniqueId());
        boolean recent=t-h.direct<=32 && h.direct>h.ownBite;
        // A swimmer looking elsewhere is still reachable. A blade aimed
        // at the wolf next to us, however, can cover the very same bank.
        // Share a short warning only, never a packmate's hit timer.
        var eye=p.getEyeLocation();
        if(recent || w.getBoundingBox().clone().expand(.38,.32,.38)
                .rayTrace(eye.toVector(),eye.getDirection(),reach+2.75)!=null){
            role.lipAimUntil=t+6;
            role.lipWitness=w.getUniqueId();
            if(facing>=.5 && !recent && t+12>role.lipThreatUntil){
                role.lipThreat=b;role.lipThreatUntil=t+12;
            }
        }else if(!watched && (t>role.lipAimUntil || w.getUniqueId().equals(role.lipWitness) ||
                a.getY()-b.getY()<=bite-.3 && !Footwork.watched(c,p,a,reach)))return false;
        if(w.isInWater()){
            if(w.isUnderWater() || w.getRemainingAir()<100 || s.surf.air.continuing(t))return false;
            return s.surf.leave(c,s,p,a,nav,null,bite);
        }
        if(clearLip(c,s,p,a,b,radial,role,nav))return true;
        if(w.isOnGround() && exposed(c,p,a,.55)){
            for(double turn:new double[]{0,.56,-.56,1.08,-1.08}){
                var q=a.clone().add(radial.clone().rotateAroundY(turn).multiply(1.85));
                if(Stride.clear(c,p,a,q) && AfterRetreat.pad(c,s,p,a,q,t) && land(a,q) &&
                        Traversal.across(c,a,q)!=null && Evasion.crowd(c,q,t)<.86)
                    return s.support.guard(c,s,p,a,q,nav,t);
            }
        }
        // No room to spread out on this piece of bank. Do not replace a
        // safe, dry stance with a dive straight through the same blade.
        if(!w.isOnGround() || exposed(c,p,a,.45) || !Stride.dry(c,p,a,null) ||
                !Perch.guardRoom(c,a) || c.hazardAt(a) || Landing.touchesSculk(a))return false;
        s.stride.reset();s.precision.fine.clearGuide();s.next=0;s.flank=s.avoiding=false;
        Pack.hold(s,nav);
        c.resolve.inFormation(t);
        return Precision.steer(w,a,1.);
    }

    static boolean move(Companion c,Pack.State s,Pack.History h,Player p,Location here,Location center,
                        Vector front,Vector radial,Pack.Role role,Pathfinder nav,Location hazard,
                        boolean urgent,boolean lure,double bite) {
        boolean swimming=c.wolf.isInWater();
        double d=here.distance(center);
        if(c.diving.active || c.motion.airborne() || c.wolf.getFireTicks()>0) {
            s.stride.cancelWade(c,s,nav);
            return false;
        }
        long t=c.app.time;
        boolean opening=h.tactics.opening(p,t);
        if(swimming) {
            if(t-h.direct<=16)role.wetFocusUntil=t+24;
            role.wader=c.wolf.getUniqueId();role.wadeUntil=t+6;
        }
        if(d>24 || Math.abs(here.getY()-center.getY())>2 ||
                swimming && (!canWade(c) || !shallow(c,here,hazard) && !Waterline.pool(c,here,hazard))) {
            s.stride.cancelWade(c,s,nav);
            if(swimming)return s.surf.leave(c,s,p,here,nav,hazard,bite);
            return d>24 && (p.isInWater() || ShoreApproach.water(center)) &&
                    stage(c,s,p,here,center,radial,role,nav,hazard);
        }
        Location exit=lure && !urgent && c.wolf.hasLineOfSight(p)?role.habits.bank(t,center):null;
        if(exit!=null && !Stride.dry(c,p,exit,hazard))exit=null;
        boolean inBite=d<=bite && c.wolf.hasLineOfSight(p);
        if(!swimming && !urgent && !opening && !inBite && hazard==null && p.isInWater() &&
                t-s.wetLast<=120 && t-h.direct<=120 && h.direct>=s.wetSince &&
                clearLip(c,s,p,here,center,radial,role,nav))return true;
        // Already biting from a safe dry rear position. A new heading, a
        // moving opponent, a crowded spot or a hazard reopens movement now.
        if(inBite && !swimming && hazard==null && Hunt.stableRear(d,Hunt.along(here,center,front),
                s.duel.retreat(front,d)!=null) && Stride.dry(c,p,here,null) &&
                Hunt.crowd(c,role,here,h.tactics.wide(p,t))==0 && h.tactics.trapCost(here,t)<=0) {
            s.stride.reset();
            s.next=0;s.flank=false;s.avoiding=false;
            Pack.hold(s,nav);
            return true;
        }
        // A short visible opening or immediate owner danger justifies a
        // wade. One pursuer commits, the others retain the bank. A wet wolf
        // can still bite, but must not chase a moving swimmer indefinitely.
        boolean slot=t>=role.wadeUntil || c.wolf.getUniqueId().equals(role.wader);
        boolean wade=slot && (urgent || opening && t>=role.wetFocusUntil && t-h.direct>16) && d<=4.5 && c.wolf.hasLineOfSight(p) &&
                (swimming ? t-s.wetSince<20 && !inBite && t-h.ownBite>6 : !inBite && t-s.wetLast>=24) &&
                (p.isInWater() || ShoreApproach.water(center)) && canWade(c) && Vitals.of(c).exposure<.77;
        if(swimming || wade && s.stride.towardWater(s)) {
            if(slot) {role.wader=c.wolf.getUniqueId();role.wadeUntil=t+6;}
        }
        if(!wade && s.stride.towardWater(s))s.stride.cancelWade(c,s,nav);
        if(swimming && !wade) return s.surf.leave(c,s,p,here,nav,hazard,bite);
        if((!opening && !urgent || s.goal!=null && s.goal.getWorld()==center.getWorld() &&
                (s.goal.distanceSquared(center)<=bite*bite || d>4.5 && s.goal.distanceSquared(center)<=4.5*4.5))
                && s.stride.keep(c,s,p,here,nav,hazard,Kind.BANK))return true;
        if(wade && s.stride.keep(c,s,p,here,nav,hazard,Kind.WADE))return true;
        s.stride.cancelWade(c,s,nav);
        int side=Hunt.side(c,s,role,here,center,front);
        boolean sword=h.tactics.wide(p,t);
        Location first=null,second=null;
        double best=Double.POSITIVE_INFINITY,next=Double.POSITIVE_INFINITY;
        boolean firstWet=false,secondWet=false;
        // At a raised lip, the water surface is not the wolf's standing
        // height. Test a nearer supported spot while the meal is visible.
        // Both the outward and return segments still need a shallow floor.
        if(wade && opening && !swimming && Evasion.consuming(p) && hazard==null &&
                here.getY()-center.getY()>.60 && here.getY()-center.getY()<=1.05 &&
                Waterline.pool(c,center,null) && !ShoreApproach.water(here)) {
            Location toe=center.clone().add(radial.clone().multiply(bite-.20));
            toe.setY(here.getY()-.50);
            if(toe.distanceSquared(center)<=bite*bite && Waterline.surface(toe)==here.getBlockY() &&
                    Waterline.pool(c,toe,null) && exit(c,p,toe,null) &&
                    wadable(c,p,here,toe,null) && h.tactics.trapCost(toe,t)<=0) {
                first=toe;firstWet=true;
                best=2+here.distance(toe)*.16+Hunt.crowd(c,role,toe,sword);
            }
        }
        // Sample the near lip before extending the search. Prefer a bite from
        // solid ground, then a short wade. Never jump off a shelf to reach food.
        for(double distance:new double[]{1.28,1.54,2.25,3.9,5.4,7.2,10,13}) {
            if(distance>bite && (inBite || best<5) || distance>d+3.5 && distance>4)break;
            for(double turn:new double[]{.38,-.38,0,.85,-.85,1.48,-1.48,2.15,-2.15,Math.PI}) {
                if(distance>2 && Math.abs(turn)>1.25)continue;
                Location wish=center.clone().add(radial.clone().rotateAroundY(turn*side).multiply(distance));
                wish.setY(here.getY());
                if(!Traversal.loaded(wish) || !Stride.inside(c,p,wish) || PvpTactics.nearAvoid(wish,hazard))continue;
                Location pad=Hunt.ground(c,p,here,wish,hazard);
                boolean water=pad==null && wade && distance<=bite &&
                        (shallow(c,wish,hazard) || Waterline.pool(c,wish,hazard));
                if(water)pad=wish;
                if(pad==null || here.distanceSquared(pad)<.07)continue;
                boolean crossing=swimming || water;
                boolean close=pad.distanceSquared(center)<=bite*bite;
                if((inBite || water) && !close)continue;
                if(crossing && (!wadable(c,p,here,pad,hazard) || water && !exit(c,p,pad,hazard)))continue;
                if(!crossing && d<=4 && !land(here,pad))continue;
                if(!close && exposed(c,p,pad,.26))continue;
                // If a swimmer is unreachable, move along the bank at the
                // edge of their reach, close to a likely exit and near cover.
                double cost=close?(water?2:0):8+distance*.44;
                cost+=Math.abs(turn)*.43+here.distance(pad)*.16+Hunt.crowd(c,role,pad,sword || !close);
                cost+=h.tactics.trapCost(pad,t)+Routes.terrain(Vitals.of(c),pad,pad.getY()-here.getY(),
                        Routes.eta(Vitals.of(c),pad.distance(here)));
                if(exit!=null && !water)cost+=Math.min(2.3,.78*pad.distance(exit));
                if(turn<0)cost+=.27;
                if(!close && Traversal.sheltered(pad))cost-=1.25;
                if(close && Hunt.along(pad,center,front)>.35)cost+=.48;
                if(cost<best) {
                    second=first;next=best;secondWet=firstWet;
                    first=pad;best=cost;firstWet=crossing;
                } else if(cost<next) {second=pad;next=cost;secondWet=crossing;}
            }
        }
        int duration=opening?3:6;
        if(s.stride.issue(c,s,p,here,nav,hazard,first,firstWet?Kind.WADE:Kind.BANK,duration) ||
                s.stride.issue(c,s,p,here,nav,hazard,second,secondWet?Kind.WADE:Kind.BANK,duration)) {
            if(s.stride.towardWater(s)) {role.wader=c.wolf.getUniqueId();role.wadeUntil=t+6;}
            h.fails=0;h.blockedUntil=0;
            return true;
        }
        // The exact lip can be in bite range while both rounded nodes fall
        // short. Approach on dry ground outside sword reach, then retry the
        // last few steps at full precision. Never charge blindly into a pool.
        if(!swimming && (opening || urgent) && d>4.25 && d<=12 && c.wolf.hasLineOfSight(p)) {
            double edge=PvpManeuvers.reach(p)+.75;
            for(double turn:new double[]{0,.45,-.45}) {
                Location wish=center.clone().add(radial.clone().rotateAroundY(turn*side).multiply(edge));
                Location pad=Hunt.ground(c,p,here,wish,hazard);
                if(pad==null || pad.distance(center)>Math.min(4.5,d-.4) || exposed(c,p,pad,.15) ||
                        !land(here,pad) || Hunt.crowd(c,role,pad,sword)>1)continue;
                if(s.stride.issue(c,s,p,here,nav,hazard,pad,Kind.BANK,4))return true;
            }
        }
        // Without fine steering, avoid alternating between this safe edge
        // and the distant bait fallback while the same opening is visible.
        if(!swimming && opening && d<=4.5 && s.stride.rounded && first!=null &&
                first.distanceSquared(center)<=bite*bite && !Hunt.inReach(c,p,here,.12) &&
                Stride.dry(c,p,here,hazard)) {
            s.stride.reset();Pack.hold(s,nav);s.next=0;return true;
        }
        if(inBite && !swimming) {Pack.hold(s,nav);s.next=0;return true;}
        return !swimming && d>14 && p.isInWater() &&
                stage(c,s,p,here,center,radial,role,nav,hazard);
    }
}
