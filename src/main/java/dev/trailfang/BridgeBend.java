package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;

/** A one-block bridge with a right-angle turn. Distance along the file is
 * signed at the bend, but the opponent's weapon still reaches diagonally. */
final class BridgeBend {
    private BridgeBend(){}

    private record Bend(Location corner,int dx,int dz,int backX,int backZ,double span) {
        Location point(double u){
            return u>=0?corner.clone().add(u*dx,0,u*dz):corner.clone().add(-u*backX,0,-u*backZ);
        }
        double position(Location a){
            double x=a.getX()-corner.getX(),z=a.getZ()-corner.getZ();
            double along=x*dx+z*dz,back=x*backX+z*backZ;
            if(Math.abs(a.getY()-corner.getY())>.5 || Math.min(along,back)<-.79 ||
                    Math.min(along,back)>.79 || along>span)return Double.NaN;
            return along>back?Math.max(0,along):-Math.max(0,back);
        }
    }

    private static boolean strip(Location q,int x,int z){
        return BridgeApproach.open(q.clone().add(-z,0,x)) && BridgeApproach.open(q.clone().add(z,0,-x))
                && Traversal.loaded(q) && Traversal.footing(q.getBlock().getRelative(BlockFace.DOWN));
    }

    // Search backwards from the wolf only if it is on the same arm as
    // the player. Otherwise the intersection of their two files is fixed.
    private static Bend find(Location a,Location b,boolean x){
        int dir=Integer.compare(x?b.getBlockX():b.getBlockZ(),x?a.getBlockX():a.getBlockZ());
        if(dir==0)return null;
        int dx=x?dir:0,dz=x?0:dir;
        double offset=(x?a.getZ()-b.getBlockZ():a.getX()-b.getBlockX())-.5;
        var q=new Location(a.getWorld(),(x?a.getBlockX():b.getBlockX())+.5,a.getY(),
                (x?b.getBlockZ():a.getBlockZ())+.5);
        if(Math.abs(offset)<.8){
            for(int i=0;i<=5 && !BridgeApproach.open(q.clone().add(-dx,0,-dz));i++){
                if(i==5 || !strip(q,dx,dz))return null;
                q.subtract(dx,0,dz);
            }
        }else if(Math.abs(offset)>9 || !BridgeApproach.open(q.clone().add(-dx,0,-dz)))return null;
        double span=(b.getX()-q.getX())*dx+(b.getZ()-q.getZ())*dz;
        if(span<1.5 || span>10 || !Traversal.loaded(q) ||
                !Traversal.footing(q.getBlock().getRelative(BlockFace.DOWN)))return null;
        boolean left=BridgeApproach.open(q.clone().add(-dz,0,dx));
        if(left==BridgeApproach.open(q.clone().add(dz,0,-dx)))return null;
        int backX=left?dz:-dz,backZ=left?-dx:dx;
        var bend=new Bend(q,dx,dz,backX,backZ,span);
        double here=bend.position(a);
        if(!Double.isFinite(here))return null;
        // A doorway, a T junction or two strips separated by air don't count.
        for(int i=1;i<=Math.round(span);i++)if(!strip(bend.point(i),dx,dz))return null;
        for(int i=1;i<=Math.max(2,Math.round(-here));i++)if(!strip(bend.point(-i),backX,backZ))return null;
        return bend;
    }

    static double limit(double span,double gap,double lateral,int ahead){
        double lead=span>=gap?span-gap:-Math.sqrt(gap*gap-span*span)-Math.max(0,lateral);
        return lead-1.58*ahead;
    }

    // A bow across a missing inside corner can be reachable along two
    // connected arms. Follow their centres. Never jump the diagonal.
    static boolean archer(Companion c,Pack.State s,Player p,Location a,Pathfinder nav,long t,boolean aimed){
        var hand=p.getInventory().getItemInMainHand().getType();
        if(hand!=Material.CROSSBOW && hand!=Material.BOW || p.isBlocking())return false;
        var b=p.getLocation();
        double bite=Tactics.meleeReach(c.wolf.getWidth(),p.getWidth());
        if(a.distanceSquared(b)>100 || a.distanceSquared(b)<=bite*bite || ShoreApproach.water(b) ||
                !AfterRetreat.ready(c,s,p,a,t,true) || !Evasion.visible(c,p) ||
                !Stride.inside(c,p,b) || Reputation.intervening(c) ||
                Math.abs(BridgeApproach.plane(a)-BridgeApproach.plane(b))>.04 ||
                Math.abs(Math.rint(BridgeApproach.plane(a))-BridgeApproach.plane(a))>.01 ||
                !Survey.supported(p,b) || c.hazardAt(a))return false;
        if(BridgeApproach.open(a) && c.app.hazards.shotAge(p.getUniqueId(),t)<50){
            // With one paw on the glass the centre may still be over open air.
            for(int i=0;i<4;i++){
                int dx=i==0?1:i==1?-1:0,dz=i==2?1:i==3?-1:0;
                var mid=a.toBlockLocation().add(.5+dx,0,.5+dz);
                if(a.distanceSquared(mid)<.96 && BridgeApproach.path(c,s,p,a,mid,t) &&
                        s.support.guard(c,s,p,a,mid,nav,t))return true;
            }
        }
        // Allow a first dodge, but do not wait forever under a held bow.
        // The per-tick projectile reflex still has first choice. The route
        // below checks each actual leg for traps, not the diagonal to the foe.
        if(aimed || Footwork.watched(c,p,a,5)){
            int shot=Reflex.ticksToShot(p);
            long age=c.app.hazards.shotAge(p.getUniqueId(),t);
            if(age<2 || age>35 && (aimed && t-s.started<14 || shot>=0 && shot<=4 && t-s.started<24))return false;
        }
        var role=Pack.role(p,c.ownerId);
        return along(c,s,p,a,b,role,nav,t,bite,true) || along(c,s,p,a,b,role,nav,t,bite,false);
    }

    private static boolean along(Companion c,Pack.State s,Player p,Location a,Location b,
                                 Pack.Role role,Pathfinder nav,long t,double bite,boolean x){
        int dx=b.getBlockX()-a.getBlockX(),dz=b.getBlockZ()-a.getBlockZ();
        int length=Math.abs(x?dx:dz),side=Math.abs(x?dz:dx);
        if(length==0 || length+side>10)return false;
        int fx=x?Integer.signum(dx):0,fz=x?0:Integer.signum(dz);
        int rx=x?0:-Integer.signum(dx),rz=x?-Integer.signum(dz):0;
        var corner=new Location(a.getWorld(),(x?a.getBlockX():b.getBlockX())+.5,BridgeApproach.plane(a),
                (x?b.getBlockZ():a.getBlockZ())+.5);
        double span=(b.getX()-corner.getX())*fx+(b.getZ()-corner.getZ())*fz;
        var bend=new Bend(corner,fx,fz,rx,rz,span);
        if(side>0 && !BridgeApproach.open(corner.clone().add(rx+fx,0,rz+fz)))return false;
        int narrow=0;
        for(int i=1;i<=length;i++){
            var cell=bend.point(i);
            if(BridgeApproach.open(cell.clone().add(-fz,0,fx)) &&
                    BridgeApproach.open(cell.clone().add(fz,0,-fx)))narrow++;
        }
        if(narrow<Math.min(2,length) || side==0 && length<2)return false;
        for(int i=-side;i<=length;i++)if(!BridgeApproach.deck(c,p,bend.point(i)))return false;
        double u=side==0?(a.getX()-corner.getX())*fx+(a.getZ()-corner.getZ())*fz:bend.position(a);
        if(!Double.isFinite(u))return false;
        double want=span-Math.min(1.08,bite-.24);
        var self=c.wolf.getUniqueId();
        for(var mate:role.positions){
            var at=mate.at();
            if(mate.id().equals(self) || at.getWorld()!=a.getWorld() || Math.abs(at.getY()-a.getY())>.3)continue;
            double offset=(at.getX()-corner.getX())*fz-(at.getZ()-corner.getZ())*fx;
            if(side==0 && Math.abs(offset)>.75)continue;
            double other=side==0?(at.getX()-corner.getX())*fx+(at.getZ()-corner.getZ())*fz:bend.position(at);
            if(other>u+.04 || Math.abs(other-u)<=.04 && self.compareTo(mate.id())>0)
                want=Math.min(want,other-1.32);
        }
        if(side>0 && u<-.58 && want>0)want=0;
        double advance=Math.clamp(want-u,0,2.35);
        var to=advance<.18?a.clone():bend.point(u+advance);
        if(!BridgeApproach.path(c,s,p,a,to,t))return false;
        if(advance>.28 && s.stride.issue(c,s,p,a,nav,null,to,Stride.Kind.ALIGN,3))return true;
        return s.support.guard(c,s,p,a,to,nav,t);
    }

    static boolean guard(Companion c,Pack.State s,Player p,Location a,Pathfinder nav,long t){
        var b=p.getLocation();
        if(Math.abs(a.getY()-b.getY())>.05 || Math.abs(a.getY()-Math.rint(a.getY()))>.01 ||
                a.distanceSquared(b)>121 || p.isInWater() || !Traversal.loaded(a) ||
                !Traversal.loaded(b) || !BiteWindow.weapon(c,s,p,a,b,t))return false;
        // At least two open sides on either arm, including the corner.
        int sides=BridgeApproach.open(a.clone().add(1,0,0))?1:0;
        if(BridgeApproach.open(a.clone().add(-1,0,0)))sides++;
        if(BridgeApproach.open(a.clone().add(0,0,1)))sides++;
        if(sides<2 && (sides==0 || !BridgeApproach.open(a.clone().add(0,0,-1))))return false;
        var turn=find(a,b,true);
        if(turn==null)turn=find(a,b,false);
        if(turn==null || !AfterRetreat.ready(c,s,p,a,t,true) || !Stride.inside(c,p,b) ||
                !Evasion.visible(c,p) || !Survey.supported(p,b) || Reputation.intervening(c))return false;
        double reach=BiteWindow.reach(p);
        double entry=limit(turn.span,reach+.55,0,0);
        if(!Footwork.watched(c,p,turn.point(entry),reach) &&
                !Footwork.watched(c,p,turn.point(Math.max(0,entry)),reach) &&
                !Footwork.watched(c,p,a,reach))return false;
        var role=Pack.role(p,c.ownerId);
        double bite=Tactics.meleeReach(c.wolf.getWidth(),p.getWidth());
        if(c.nextAttack<=t && a.distanceSquared(b)<=bite*bite &&
                !Duel.waitHit(c,p,1,role.positions.size()==1))return false;
        var self=c.wolf.getUniqueId();
        double here=turn.position(a);
        int ahead=0;
        for(var mate:role.positions){
            if(self.equals(mate.id()) || mate.at().getWorld()!=a.getWorld())continue;
            double other=turn.position(mate.at());
            if(other>here+.05 || Math.abs(other-here)<=.05 && self.compareTo(mate.id())>0)ahead++;
        }
        double lateral=(b.getX()-turn.corner.getX())*turn.backX+(b.getZ()-turn.corner.getZ())*turn.backZ;
        double want=limit(turn.span,reach+1.6,lateral,ahead);
        // Never steer across the missing inside corner. Finish one leg
        // near its centre before turning and leave room for normal braking.
        if(Math.abs(here)>.28 && here*want<0)want=0;
        double delta=Math.clamp(want-here,-2.35,2.35);
        if(Math.abs(delta)<.28)delta=0;
        for(int i=0;i<4;i++,delta*=.54){
            var to=turn.point(here+delta);
            if(delta!=0 && !BridgeApproach.floor(c,p,turn.point(here+delta+Math.copySign(.35,delta))))continue;
            if(delta>0 && BiteWindow.gap(c,p.getEyeLocation(),to)<reach+.52)break;
            if(!BridgeApproach.path(c,s,p,a,to,t))continue;
            if(delta==0 && a.distanceSquared(to)<.08)to=a.clone();
            if(s.support.guard(c,s,p,a,to,nav,t)){
                c.resolve.inFormation(t);
                return true;
            }
            break;
        }
        return false;
    }
}
