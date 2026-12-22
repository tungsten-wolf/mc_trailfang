package dev.trailfang;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/** Scaffolding has a different collision shape for an animal already
 * inside. Leave along the real ground; never use the frame as a floor. */
final class ScaffoldExit {
    private static final double COAST=1.02;
    private ScaffoldExit(){}

    static boolean touches(Location a,double r){
        var w=a.getWorld();
        for(int x=Location.locToBlock(a.getX()-r);x<=Location.locToBlock(a.getX()+r);x++)
            for(int z=Location.locToBlock(a.getZ()-r);z<=Location.locToBlock(a.getZ()+r);z++)
                if(w.isChunkLoaded(x>>4,z>>4) &&
                        w.getBlockAt(x,a.getBlockY(),z).getType()==Material.SCAFFOLDING)return true;
        return false;
    }

    private static boolean layer(Location q,double r){
        var world=q.getWorld();
        int y=q.getBlockY();
        if(y-1<world.getMinHeight() || y+2>=world.getMaxHeight())return false;
        for(int x=Location.locToBlock(q.getX()-r);x<=Location.locToBlock(q.getX()+r);x++)
            for(int z=Location.locToBlock(q.getZ()-r);z<=Location.locToBlock(q.getZ()+r);z++){
                if(!world.isChunkLoaded(x>>4,z>>4))return false;
                var below=world.getBlockAt(x,y-1,z);
                if(!Traversal.footing(below) || below.getType()==Material.SCAFFOLDING ||
                        Landing.danger(below.getType()) || ShoreApproach.waterBlock(below))return false;
                var b=world.getBlockAt(x,y,z);
                if(!b.getType().isAir() && (b.getType()!=Material.SCAFFOLDING ||
                        b.isLiquid() || ShoreApproach.waterBlock(b)) ||
                        !world.getBlockAt(x,y+1,z).getType().isAir() ||
                        !world.getBlockAt(x,y+2,z).getType().isAir())return false;
            }
        return true;
    }

    // Only check an exit after a stall. Start within the frame and end
    // outside. The wolf's own collision query must agree at every step.
    static boolean clear(Companion c,Location a,Location pad){
        var w=c.wolf;
        double r=w.getWidth()*.5-.00001;
        if(r<.04 || r>.5 || w.getHeight()>1 || !Traversal.loaded(a) || !Traversal.loaded(pad) ||
                a.getWorld()!=pad.getWorld() || a.getY()!=a.getBlockY() || pad.getY()!=a.getY() ||
                !touches(a,r) || touches(pad,r) || !Bypass.within(c,pad) ||
                !Perch.guardRoom(c,pad) || !Footing.clear(a,pad) || !c.motion.safeCombatPath(a,pad) ||
                Traversal.surface(c,pad,.01,.01)==null)return false;
        double dx=pad.getX()-a.getX(),dz=pad.getZ()-a.getZ(),d=Math.hypot(dx,dz);
        if(d<.08 || d>2.85)return false;
        int samples=(int)Math.ceil((d+COAST)/.10);
        for(int i=0;i<=samples;i++){
            double f=(1+COAST/d)*i/samples;
            var q=a.clone().add(f*dx,0,f*dz);
            if(!Traversal.loaded(q) || !q.getWorld().getWorldBorder().isInside(q) ||
                    !layer(q,r) || w.collidesAt(q) || !Perch.guardRoom(c,q) ||
                    !Bypass.within(c,q) || c.hazardAt(q) || Landing.touchesSculk(q) ||
                    f>=1 && touches(q,r))return false;
        }
        return true;
    }

    static Location choose(Companion c,Player p,Location a,double half,Location last){
        if(!touches(a,half-.00001))return null;
        if(last!=null)return Brink.secure(c,p,a,last) && clear(c,a,last)?last:null;
        var b=p.getLocation();
        double best=Double.POSITIVE_INFINITY;
        Location chosen=null;
        // Prefer a short way out. No long route through scaffolding.
        for(int i=-2;i<=2;i++)for(int j=-2;j<=2;j++){
            Location pad=a.toBlockLocation().add(i+.5,0,j+.5);
            double d=pad.distance(a);
            if(d<.45 || d>2.85 || !Traversal.loaded(pad) || touches(pad,half))continue;
            double cost=d+.54*(pad.distance(b)-a.distance(b));
            if(cost>=best || !Brink.secure(c,p,a,pad) || !clear(c,a,pad))continue;
            double f=Math.clamp(((b.getX()-a.getX())*(pad.getX()-a.getX())+
                    (b.getZ()-a.getZ())*(pad.getZ()-a.getZ()))/(d*d),0,1+COAST/d);
            var q=a.clone().add((pad.getX()-a.getX())*f,0,(pad.getZ()-a.getZ())*f);
            var stop=a.clone().add((pad.getX()-a.getX())*(1+COAST/d),0,(pad.getZ()-a.getZ())*(1+COAST/d));
            if(!Stride.inside(c,p,stop) || Hunt.inReach(c,p,q,.25))continue;
            best=cost;chosen=pad;
        }
        return chosen;
    }

    /** Escapes scaffolding frames during general non-PvP following toward the owner/goal. */
    static boolean escapeFollow(Companion c, Location from, Location goal, double speed) {
        var w = c.wolf;
        double half = w.getWidth() * .5;
        if (goal == null || from == null || from.getWorld() != goal.getWorld()
                || !w.isOnGround() || w.isInWater() || w.isInLava() || w.getFireTicks() > 0
                || !Precision.controlled(w) || !touches(from, half - .00001)) {
            return false;
        }
        double startDist = from.distance(goal);
        double best = Double.POSITIVE_INFINITY;
        Location chosen = null;
        for (int i = -2; i <= 2; i++) {
            for (int j = -2; j <= 2; j++) {
                Location pad = from.toBlockLocation().add(i + .5, 0, j + .5);
                double d = pad.distance(from);
                if (d < .45 || d > 2.85 || !Traversal.loaded(pad) || touches(pad, half)) continue;
                double cost = d + 0.54 * (pad.distance(goal) - startDist);
                if (cost >= best || !clear(c, from, pad)) continue;
                best = cost;
                chosen = pad;
            }
        }
        if (chosen == null || !Precision.steer(w, chosen, speed)) return false;
        if (w.getPathfinder().hasPath()) w.getPathfinder().stopPathfinding();
        return true;
    }
}
