package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Levelled;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/** Local, reversible orders only. The policy can suggest a direction,
 * never a velocity, untested landing, target, or attack. */
record RallyStep(Location end, Location pad, int phase) {
    static final int RIM=0, FLOW=1, WATER=2, SPLIT=3, RETURN=4, SUPPORT=5;

    private static double distance(Location a,Location b) {
        return Math.sqrt(OwnerIntent.horizontalSquared(a,b));
    }

    private static boolean legal(Companion c,Pack.State s,Player p,Location a) {
        return Traversal.loaded(a) && a.getWorld().getWorldBorder().isInside(a) &&
                Stride.inside(c,p,a) && Perch.guardRoom(c,a) && !c.hazardAt(a) &&
                !Landing.touchesSculk(a) && s.enemy(p.getUniqueId()).tactics.trapCost(a,c.app.time)<=0;
    }

    // No interception through the body and no re-entry into sword reach.
    // While already trapped, accept a lateral move along a wall only if
    // it opens out beyond the player without brushing their body.
    private boolean away(Companion c,Player p,Location a,Location b) {
        if(Stride.clear(c,p,a,end))return true;
        if(phase!=FLOW || !Hunt.inReach(c,p,a,0))return false;
        double d=distance(a,b);
        return distance(end,b)>d+.12 && !CloseRange.crosses(a.getX()-b.getX(),a.getZ()-b.getZ(),
                end.getX()-a.getX(),end.getZ()-a.getZ(),Math.max(1.52,d-.68));
    }

    // A one-cell notch has a supporting block under the paws but no flat
    // route out. Centre on the actual adjacent top, with room to stop on
    // the next one. Recheck the whole arc after a push or block change.
    private boolean jump(Companion c,Pack.State s,Player p,Location a) {
        double rise=pad.getY()-a.getY();
        if(!c.app.cfg.jump || c.wolf.isInWater() || rise>1.01 || rise<-.36 ||
                !legal(c,s,p,pad) || !legal(c,s,p,end) || distance(a,pad)>1.72 ||
                !Traversal.loaded(a) || !Footing.clear(a,end))return false;
        var base=pad.getBlock().getRelative(BlockFace.DOWN);
        if(base.isPassable() || base.isLiquid() || ShoreApproach.waterBlock(base) ||
                Landing.danger(base.getType()) || Mechanisms.loose(base) ||
                Landing.sculkTrigger(base.getType()) || Traversal.surface(c,pad,.01,.01)==null ||
                Traversal.surface(c,end,.01,.01)==null || Traversal.across(c,pad,end)==null ||
                !c.motion.safeCombatPath(a,end))return false;
        var foot=a.clone();
        foot.setY(pad.getY()-1);
        double ceiling=pad.getY()+.31+c.wolf.getHeight();
        if(!LowStep.clearance(c,foot,end,pad.getY(),ceiling))return false;
        return rise<=.60 || !c.wolf.isOnGround() || rise>=.99 && Traversal.surface(c,a,.02,.02)!=null;
    }

    // Floating above a shallow current does not make the bottom deeper.
    // Distinguish actual falling water, sources and water over unsupported air.
    static boolean current(Companion c,Location a) {
        if(!c.wolf.isInWater() || !Traversal.loaded(a) || a.getY()-a.getBlockY()>.84)return false;
        if(a.getBlock().getType().isAir())return WallExit.shore(c,a);
        if(a.getBlock().getType()!=Material.WATER ||
                !(a.getBlock().getBlockData() instanceof Levelled water) ||
                water.getLevel()<=0 || water.getLevel()>=8)return false;
        var feet=a.clone();
        feet.setY(feet.getBlockY());
        return Bank.shallow(c,feet,null);
    }

    private static boolean wade(Companion c,Pack.State s,Player p,Location a,Location to) {
        if(!current(c,a) || a.getBlockY()!=to.getY())return false;
        Location feet=a.clone();
        feet.setY(to.getY());
        if(!Footing.clear(feet,to) || Traversal.clips(a,to,c.wolf.getWidth()*.5,c.wolf.getHeight()))return false;
        var mid=feet.clone().add((to.getX()-feet.getX())*.5,0,(to.getZ()-feet.getZ())*.5);
        if(!legal(c,s,p,mid) || !WallExit.bed(c,p,feet,mid))return false;
        return WallExit.bed(c,p,mid,to);
    }

    private boolean level(Companion c,Pack.State s,Player p,Location a) {
        double len=distance(a,end);
        if(len<.08 || len>(phase==FLOW?4.85:3.61))return false;
        Location brake=end.clone().add((end.getX()-a.getX())*.57/len,0,(end.getZ()-a.getZ())*.57/len);
        if(!legal(c,s,p,brake) || !Footing.clear(a,end) || !c.motion.safeCombatPath(a,end) ||
                !c.motion.safeCombatPath(end,brake))return false;
        if(phase==WATER) {
            if(!c.wolf.isInWater())return false;
            if(a.getY()+1.12<end.getY())return SwimChase.rise(c,p,a,end) && SwimChase.rise(c,p,a,brake);
            return SwimChase.clear(c,p,a,end) && SwimChase.clear(c,p,a,brake);
        }
        if(phase==FLOW)return wade(c,s,p,a,brake);
        if(!c.wolf.isOnGround() || c.wolf.isInWater() || Math.abs(end.getY()-a.getY())>.05 ||
                ShoreApproach.water(end) || ShoreApproach.water(brake) ||
                NarrowLane.unsafe(end) && !NarrowLane.unsafe(a))return false;
        var floor=Traversal.across(c,a,end);
        var stop=Traversal.across(c,end,brake);
        return floor!=null && stop!=null && Math.abs(floor.getY()-a.getY())<=.05 &&
                Math.abs(stop.getY()-a.getY())<=.05;
    }

    boolean safe(Companion c,Pack.State s,Player p,Location a,Location b) {
        return a.getWorld()==end.getWorld() && Traversal.loaded(a) && legal(c,s,p,end) &&
                away(c,p,a,b) && !s.survey.rejected(a,end) &&
                Evasion.crowd(c,end,c.app.time)<.8 &&
                (pad==null ? level(c,s,p,a) : jump(c,s,p,a));
    }

    // Only after find() or resume() checked this exact step in the same tick.
    boolean issue(Companion c,Pack.State s,Player p,Location a) {
        // Aim at the landing first. The runout can be two blocks
        // beyond a glancing hit that is already pushing us off the side.
        Location aim=end;
        if(pad!=null && (end.getX()-pad.getX())*(pad.getX()-a.getX())+
                (end.getZ()-pad.getZ())*(pad.getZ()-a.getZ())>.52 &&
                Stride.clear(c,p,a,pad) && Footing.clear(a,pad) && c.motion.safeCombatPath(a,pad) &&
                !s.survey.rejected(a,pad) && Evasion.crowd(c,pad,c.app.time)<.8 &&
                LowStep.clearance(c,a,pad,pad.getY(),pad.getY()+.31+c.wolf.getHeight()))aim=pad;
        if(!Precision.steer(c.wolf,aim,Pace.WALK))return false;
        if(pad!=null && c.wolf.isOnGround() && pad.getY()-a.getY()>.60 && distance(a,pad)>.42)
            s.footstep.leavePen(c,end);
        if(phase==WATER)SwimChase.shore(c,p,a,end);
        return true;
    }

    private static Location surface(Location at) {
        int top=SwimChase.top(at);
        if(top==Integer.MIN_VALUE)return null;
        var a=at.clone();a.setY(top);
        return a;
    }

    static RallyStep find(Companion c,Pack.State s,Player p,Location a,Location b,Location ally,
                          int phase,int action) {
        double x=a.getX()-b.getX(),z=a.getZ()-b.getZ(),d=Math.hypot(x,z);
        if(d<.12 || !Traversal.loaded(a))return null;
        double x0=x/d,z0=z/d;
        boolean rim=phase==RIM;
        Location level=phase==WATER?surface(a):a.clone();
        if(level==null)return null;
        if(phase==FLOW)level.setY(a.getBlockY());
        double ux=ally==null?x0:ally.getX()-a.getX(),uz=ally==null?z0:ally.getZ()-a.getZ();
        double gap=Math.max(.12,Math.hypot(ux,uz));
        ux/=gap;uz/=gap;
        double best=-Double.MAX_VALUE;
        RallyStep chosen=null;
        int options=rim?4:10;
        for(int k=0;k<options;k++){
            double dx,dz;
            if(rim){
                dx=k==0?1:k==1?-1:0;
                dz=k==2?1:k==3?-1:0;
            }else if(k==0){dx=ux;dz=uz;}
            else if(k==1){dx=x0;dz=z0;}
            else {dx=Math.cos((k-2)*Math.PI/4);dz=Math.sin((k-2)*Math.PI/4);}
            double outward=x0*dx+z0*dz, lateral=x0*dz-z0*dx, toward=ux*dx+uz*dz;
            if(phase==SUPPORT && toward<.08 || phase==RETURN && toward<-.18)continue;
            double score=switch(action){
                case 1 -> 1.4*outward+.24*toward;
                case 2 -> .55*outward+1.15*lateral+.36*toward;
                case 3 -> .55*outward-1.15*lateral+.36*toward;
                case 4 -> 1.42*toward+.14*outward;
                default -> .72*toward+.54*outward+.70*Math.abs(lateral);
            };
            if(score<best-1.36)continue;
            Location end,pad=null;
            if(rim) {
                pad=a.toBlockLocation().add(.5+dx,1,.5+dz);
                end=pad.clone().add(dx*1.11,0,dz*1.11);
                if(Math.abs(a.getY()-a.getBlockY())>.02 || !Traversal.loaded(pad) ||
                        !Traversal.loaded(end))continue;
            }else{
                double length=phase==FLOW?4.32:phase==WATER?(a.getY()+1.12<level.getY()?1.74:2.84):action==5?1.25:1.84;
                end=level.clone().add(dx*length,0,dz*length);
                if(!Traversal.loaded(end))continue;
            }
            if(phase==WATER && Waterline.surface(end)==Integer.MIN_VALUE)score+=1.35;
            if(phase==FLOW && end.getBlock().getType().isAir())score+=.84;
            if(ally!=null && distance(ally,end)<1.22)score-=1.3;
            if(score<=best)continue;
            var plan=new RallyStep(end,pad,phase);
            if(!plan.safe(c,s,p,a,b))continue;
            best=score;
            chosen=plan;
        }
        return chosen;
    }
}
