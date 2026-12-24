package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;
import org.bukkit.util.BoundingBox;

/** One observed falling block directly above a fighting wolf. No inference
 * about the builder and no extra entity search on ordinary combat ticks. */
final class FallingAnvil {
    private final FallingBlock block;
    private final long observed;
    private Location pad;

    private FallingAnvil(FallingBlock block,long now) {
        this.block=block;
        observed=now;
    }

    private static boolean anvil(Material type) {
        return type==Material.ANVIL || type==Material.CHIPPED_ANVIL || type==Material.DAMAGED_ANVIL;
    }

    static void observe(TrailFang app,FallingBlock block) {
        if(app.pets.isEmpty() || !anvil(block.getBlockData().getMaterial()))return;
        var top=block.getLocation();
        var box=block.getBoundingBox();
        for(var w:top.getWorld().getNearbyEntitiesByType(Wolf.class,top.clone().subtract(0,3,0),1,3,1)) {
            if(!(w.getTarget() instanceof Player) || !w.isTamed() || !below(w.getBoundingBox().expand(.55,0,.55),box))continue;
            var c=app.pets.get(w.getUniqueId());
            if(c==null || c.wolf!=w || !c.ownerId.equals(w.getOwnerUniqueId()))continue;
            var s=Pack.data.get(c);
            if(s!=null && (s.falling==null || !s.falling.block.isValid() ||
                    s.falling.block.getY()>box.getMinY()))s.falling=new FallingAnvil(block,app.time);
        }
    }

    static boolean below(BoundingBox body,BoundingBox falling) {
        return body.getMaxY()<=falling.getMinY() && body.getMaxX()>falling.getMinX() &&
                body.getMinX()<falling.getMaxX() && body.getMaxZ()>falling.getMinZ() &&
                body.getMinZ()<falling.getMaxZ();
    }

    boolean expired(Wolf w,long t) {
        return t<observed || t-observed>24 || !block.isValid() || w.getWorld()!=block.getWorld() ||
                w.getTarget()==null || block.getY()<w.getY();
    }

    private static boolean safe(Companion c,Pack.State s,Player p,Location a,Location q) {
        return Traversal.loaded(q) && Perch.guardRoom(c,q) && Bypass.within(c,q) &&
                Stride.dry(c,p,q,null) && !Landing.touchesSculk(q) &&
                s.enemy(p.getUniqueId()).tactics.trapCost(q,c.app.time)<=0 &&
                Evasion.crowd(c,q,c.app.time)<.55 && !c.hazardAt(q) &&
                Stride.clear(c,p,a,q) && c.motion.safeCombatPath(a,q) &&
                Traversal.surface(c,q,.01,.01)!=null && Traversal.walk(c,a,q,true)!=null;
    }

    boolean move(Companion c,Pack.State s,Player p,Location a,Pathfinder nav,long t) {
        var w=c.wolf;
        if(expired(w,t) || !block.canHurtEntities() || !anvil(block.getBlockData().getMaterial()) ||
                !block.hasGravity() || !w.isOnGround() || w.isInWater() || c.hazardAt(a) ||
                !Disengage.eligible(c,s,p,a,false) || c.ownerSneaking() || c.reflex.leads(t) ||
                Reputation.intervening(c))return false;
        var v=block.getVelocity();
        var area=block.getBoundingBox();
        if(v.getY()>=-.02 || Math.hypot(v.getX(),v.getZ())>.02)return false;
        // Stepping out may hide the opponent for one tick. Stay clear
        // until the block lands, even as it passes shoulder height.
        if(!below(w.getBoundingBox(),area)) {
            if(pad==null || s.goal!=pad || pad.distanceSquared(a)>.36 ||
                    !Traversal.loaded(a) || Traversal.surface(c,a,.02,.02)==null)return false;
            Pack.hold(s,nav);
            s.goal=pad;s.next=0;
            return true;
        }
        if(!Evasion.visible(c,p) || !LowStep.clearance(c,a,a,w.getBoundingBox().getMaxY(),
                        area.getMinY()))return false;
        if(pad==null || !safe(c,s,p,a,pad)) {
            pad=null;
            double best=Double.POSITIVE_INFINITY;
            for(int i=0;i<4;i++) {
                int dx=i==0?1:i==1?-1:0,dz=i==2?1:i==3?-1:0;
                double edge=dx==1?area.getMaxX()-a.getX():dx==-1?a.getX()-area.getMinX():
                        dz==1?area.getMaxZ()-a.getZ():a.getZ()-area.getMinZ();
                double distance=edge+w.getWidth()*.5+.10;
                if(distance>=best)continue;
                var q=a.clone().add(dx*distance,0,dz*distance);
                if(!safe(c,s,p,a,q) || !safe(c,s,p,q,q.clone().add(.2*dx,0,.2*dz)))continue;
                pad=q;best=distance;
            }
        }
        if(pad==null || !Precision.steer(w,pad,Math.min(c.app.cfg.fleeSpeed,1.15)))return false;
        Pack.hold(s,nav);s.stride.reset();s.precision.fine.clearGuide();
        s.goal=pad;s.next=0;s.avoiding=true;s.flank=false;
        return true;
    }
}
