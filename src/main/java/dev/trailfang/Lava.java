package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;

/** A poured lava source is both a contact hazard and a possible ambush
 * at the same crossing. These decisions never create new enemies. */
final class Lava {
    private Lava() {}

    private static boolean floor(Location at) {
        if(!Traversal.loaded(at) || at.getBlockY()<=at.getWorld().getMinHeight())return false;
        var block=at.getBlock().getRelative(BlockFace.DOWN);
        return Traversal.footing(block) && !Landing.danger(block.getType()) && !Mechanisms.loose(block);
    }

    // A destination beyond a gap may be a good pathfinding target but
    // cannot be used for a straight launch. Leave deep lava to the rescue.
    private static boolean openDrop(Location a,Location target) {
        if(target==null || !a.getWorld().equals(target.getWorld()))return true;
        var dir=target.toVector().subtract(a.toVector()).setY(0);
        double distance=dir.length();
        if(distance<.01)return false;
        dir.normalize();
        for(double n=.25;n<=Math.min(5,distance+.8);n+=.25){
            var pos=a.clone().add(dir.clone().multiply(n));
            if(!Traversal.loaded(pos))return true;
            if(!floor(pos) && pos.getBlock().getType().isAir() &&
                    pos.getBlock().getRelative(BlockFace.DOWN).getType().isAir() &&
                    !floor(pos.clone().subtract(0,1,0)))return true;
        }
        return false;
    }

    static boolean pad(Companion c,Location from,Location to) {
        if(!floor(to) || !to.getWorld().getWorldBorder().isInside(to) ||
                !c.motion.safeCombatPath(from,to) || c.wolf.collidesAt(to) ||
                Footing.heat(to.getWorld(),to.getX(),to.getY(),to.getZ(),c.wolf.getWidth()*.5+.02))return false;
        var feet=to.getBlock();
        var head=feet.getRelative(BlockFace.UP);
        return feet.isPassable() && !feet.isLiquid() && !Landing.danger(feet.getType()) &&
                head.isPassable() && !head.isLiquid() && !Landing.danger(head.getType());
    }

    static Location ledge(Companion c,Location a,Location target) {
        if(a.getBlock().getType()!=Material.LAVA || a.getY()-a.getBlockY()>.24 ||
                !floor(a) || !Precision.controlled(c.wolf) || c.motion.airborne() ||
                !openDrop(a,target))return null;
        var middle=a.toBlockLocation().add(.5,0,.5);
        Location best=null;
        double gap=Double.MAX_VALUE;
        for(var face:new BlockFace[]{BlockFace.NORTH,BlockFace.EAST,BlockFace.SOUTH,BlockFace.WEST}){
            var to=middle.clone().add(face.getModX(),0,face.getModZ());
            double d=to.distanceSquared(a);
            if(d>=gap || !pad(c,a,to))continue;
            best=to;gap=d;
        }
        return best;
    }

    // A scorch mark belongs to this opponent and this pack. It requires a
    // real contact on a lane with no side exit, not an empty bucket swing.
    static void rememberPour(Companion c,Location a) {
        var hazards=c.app.hazards;
        long t=c.app.time;
        var id=hazards.recentHazardPlacerNear(a,1.4,t);
        if(id==null || !c.grudge.foes.contains(id) || !hazards.pouredNearby(id,a,t,16))return;
        var p=Bukkit.getPlayer(id);
        if(p==null || !Evasion.threat(c,p,a) || !Evasion.visible(c,p))return;
        var spot=hazards.recentPlayerHazard(id,t).clone().subtract(0,.5,0);
        if(!Traversal.loaded(spot) || spot.getBlock().getType()!=Material.LAVA ||
                !NarrowLane.unsafe(spot))return;
        var role=Pack.role(p,c.ownerId);
        role.scorched=spot;role.scorchedUntil=t+180;
    }

    private static boolean scorched(Companion c,Pack.State s,Player p,Location a,Location b,Pathfinder nav,long t) {
        var role=Pack.role(p,c.ownerId);
        var hot=role.scorched;
        if(hot==null || t>role.scorchedUntil || hot.getWorld()!=a.getWorld() ||
                Math.abs(hot.getY()-a.getY())>.12 || hot.distanceSquared(b)>23 ||
                !Traversal.loaded(hot) || !NarrowLane.unsafe(hot) ||
                c.resolve.showingBack(p.getUniqueId(),a,t))return false;
        boolean east=Math.abs(a.getX()-b.getX())>Math.abs(a.getZ()-b.getZ());
        double dx=east?1:0,dz=east?0:1;
        double x=a.getX()-hot.getX(),z=a.getZ()-hot.getZ();
        double ux=b.getX()-hot.getX(),uz=b.getZ()-hot.getZ();
        double dist=x*dx+z*dz;
        if(Math.abs(x*dz-z*dx)>.68 || Math.abs(ux*dz-uz*dx)>1.05 ||
                dist*(ux*dx+uz*dz)>0 || !NarrowLane.unsafe(a))return false;
        Location exit=null;
        if(Math.abs(dist)<3.25){
            double k=Math.copySign(Math.min(2.1,3.5-Math.abs(dist)),dist);
            var q=a.clone().add(dx*k,0,dz*k);
            if(Stride.clear(c,p,a,q) && AfterRetreat.pad(c,s,p,a,q,t) && Traversal.across(c,a,q)!=null)
                exit=q;
        }
        return s.support.guard(c,s,p,a,exit,nav,t);
    }

    // Leave the square while the opponent aims. Walking directly away
    // down the line of sight makes the next pour just as easy.
    static boolean sidestepPour(Companion c,Player p,Location a,Location aim,Pathfinder nav,long t){
        var w=c.wolf;
        var inv=p.getInventory();
        var main=inv.getItemInMainHand().getType();
        var other=inv.getItemInOffHand().getType();
        boolean loaded=main==Material.LAVA_BUCKET || other==Material.LAVA_BUCKET;
        if(!loaded && main!=Material.BUCKET && other!=Material.BUCKET)return false;
        var b=p.getLocation();
        double x=a.getX()-b.getX(),z=a.getZ()-b.getZ(),d=Math.hypot(x,z);
        if(d<.05 || d>9 || Math.abs(b.getY()-a.getY())>1.1 ||
                d<=Tactics.meleeReach(w.getWidth(),p.getWidth()) && t>=c.nextAttack)return false;
        boolean under=aim!=null && Math.abs(a.getY()-aim.getY())<=.8 && a.distanceSquared(aim)<2.56;
        double heading=Math.toRadians(b.getYaw());
        if(!under && (b.getPitch()<8 || z*Math.cos(heading)-x*Math.sin(heading)<.72*d))return false;
        var s=Pack.state(c);
        if(!AfterRetreat.ready(c,s,p,a,t,true,true) || !Evasion.visible(c,p) || Reputation.intervening(c) ||
                Pack.protectOwner(c,s.enemy(p.getUniqueId()),c.owner(),b,s.intent,t))return false;
        if(scorched(c,s,p,a,b,nav,t))return true;
        if(!loaded || d>5.1 || !c.app.hazards.pouredNearby(p.getUniqueId(),a,t,64))return false;
        double best=Double.NEGATIVE_INFINITY;
        Location chosen=null;
        int sign=s.side<0?-1:1;
        x/=d;z/=d;
        for(double side:new double[]{sign,-sign,0}){
            double out=side==0?1.85:Math.clamp(4.5-d,.06,1.3);
            double dx=x*out-z*side*1.78,dz=z*out+x*side*1.78;
            double gain=under ? dx*(a.getX()-aim.getX())+dz*(a.getZ()-aim.getZ()) : 0;
            if(gain<-.15)continue;
            var exit=a.clone().add(dx,0,dz);
            double value=gain+Math.max(Math.abs(dx),Math.abs(dz))*.45+(side==0?-.95:.1)
                    -1.25*Evasion.crowd(c,exit,t);
            if(value<=best || !Stride.clear(c,p,a,exit) || !AfterRetreat.pad(c,s,p,a,exit,t) ||
                    NarrowLane.unsafe(exit) || Traversal.across(c,a,exit)==null ||
                    Traversal.across(c,exit,exit.clone().add(dx*.3,0,dz*.3))==null)continue;
            chosen=exit;best=value;
        }
        return chosen!=null && s.support.guard(c,s,p,a,chosen,nav,t);
    }
}
