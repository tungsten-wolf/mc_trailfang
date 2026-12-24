package dev.trailfang;

import com.destroystokyo.paper.entity.Pathfinder;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/** Keep a fighting lane on dry ground. The wolf can show itself on the
 * open side of a choke. No player input, new target, attack or jump. */
final class Footwork {
    private static final int CLEAR=0, RISE=1, STOP=2;
    private static final double SPACE=1.08;
    private Location goal,watch,mouth,occupant;
    private long started,sent=-100,showAgain,holdUntil,quietUntil;
    private int side;
    private boolean sidestep;

    void reset(){
        goal=watch=mouth=occupant=null;started=showAgain=holdUntil=quietUntil=0;sent=-100;side=0;sidestep=false;
    }

    private static double flat(Location a,Location b){return OwnerIntent.horizontalSquared(a,b);}

    // Total 60 degrees, in 3-D from the eyes to the centre of the wolf.
    // The caller also checks mutual visibility. Never turn the player's view.
    static boolean watched(Companion c,Player p,Location a,double reach){
        var eye=p.getEyeLocation();
        double dx=a.getX()-eye.getX(), dz=a.getZ()-eye.getZ();
        double dy=a.getY()+c.wolf.getHeight()*.5-eye.getY();
        double range=Math.min(6,reach+1.25);
        if(dx*dx+dz*dz>range*range)return false;
        var v=p.getLocation().getDirection();
        double dot=dx*v.getX()+dy*v.getY()+dz*v.getZ();
        return dot>0 && dot*dot+1e-8>=.75*(dx*dx+dy*dy+dz*dz);
    }

    // Sweep the whole body on one plane. A walkable adjacent block can
    // share a support seam. A missing shoulder beyond a diagonal cannot.
    // This query is deliberately local; final orders use Traversal too.
    private static int sweep(Location a,double dx,double dz,double half){
        double x=a.getX(),z=a.getZ(),y=a.getY();
        int base=a.getBlockY();
        if(y-base>.12501 || Math.abs(dx)>3.8 || Math.abs(dz)>3.8)return STOP;
        var world=a.getWorld();
        double r=half-.00001;
        int result=CLEAR;
        for(int i=Location.locToBlock(Math.min(x,x+dx)-r);i<=Location.locToBlock(Math.max(x,x+dx)+r);i++)
            for(int k=Location.locToBlock(Math.min(z,z+dz)-r);k<=Location.locToBlock(Math.max(z,z+dz)+r);k++){
                if(!Traversal.crosses(x-i,z-k,dx,dz,-r,-r,1+r,1+r))continue;
                if(!world.isChunkLoaded(i>>4,k>>4) || base<=world.getMinHeight() ||
                        base+2>=world.getMaxHeight())return STOP;
                var ground=CollisionPlane.sample(world,i,base-1,k);
                Material m=ground.type;
                if(ground.air || m==Material.TNT || m==Material.HONEY_BLOCK || m==Material.SOUL_SAND ||
                        ground.danger || !ground.footing())return STOP;
                var b=CollisionPlane.sample(world,i,base,k);
                m=b.type;
                if(b.air)continue;
                if(m==Material.COBWEB || m==Material.TNT || b.liquid || b.waterBlock() ||
                        m!=Material.POINTED_DRIPSTONE && b.danger)return STOP;
                for(var part:b.boxes){
                    if(!Traversal.crosses(x-i,z-k,dx,dz,part.getMinX()-r,part.getMinZ()-r,
                            part.getMaxX()+r,part.getMaxZ()+r))continue;
                    if(part.getMaxY()<=y-base+.00001)continue;
                    if(part.getMaxY()>y-base+.60001)result=RISE;
                    else if(result==CLEAR)result=STOP;
                }
            }
        return result;
    }

    private static int room(Location a,double ux,double uz,double r){
        if(sweep(a,0,0,r)!=CLEAR)return -1;
        int n=sweep(a,uz*SPACE,-ux*SPACE,r)==CLEAR?1:0;
        return n+(sweep(a,-uz*SPACE,ux*SPACE,r)==CLEAR?1:0);
    }

    // A two-block bridge can provide the same lateral travel split
    // across the two sides. Reserve room for a real turn between posts.
    private static final int OPEN=0, SPLIT=1, PINCH=2;
    private static int squeezed(Location q,double ux,double uz,double r){
        if(room(q,ux,uz,r)!=0)return OPEN;
        for(int i=1;i<=5;i++){
            double left=.20*i,right=1.20-left;
            if(sweep(q,left*uz,-left*ux,r)==CLEAR &&
                    sweep(q,-right*uz,right*ux,r)==CLEAR)return SPLIT;
        }
        return PINCH;
    }

    // Confirm more than a full doorway plus the wolf's width before
    // deciding that the approach is a choke. A single door or
    // post with space on one side should not turn into a no-go region.
    static boolean tight(Location a,double ux,double uz,double d,double r){
        int run=0;
        boolean splitBetween=false;
        double reach=Math.min(d-1.12,5.2);
        if(reach<2.56 || sweep(a,ux*Math.min(3,reach),uz*Math.min(3,reach),r+SPACE)==CLEAR &&
                (reach<=3 || sweep(a.clone().add(ux*3,0,uz*3),ux*(reach-3),uz*(reach-3),r+SPACE)==CLEAR))return false;
        for(double along=reach;along>=.65;along-=.96){
            var q=a.clone().add(ux*along,0,uz*along);
            // A slit between two posts can fit a stationary body yet
            // leave less than a single stride for the turn.
            int section=squeezed(q,ux,uz,r);
            if(section!=PINCH)section=Math.max(section,squeezed(q.clone().add(ux*.13,0,uz*.13),ux,uz,r));
            if(section!=PINCH)section=Math.max(section,squeezed(q.clone().add(-ux*.13,0,-uz*.13),ux,uz,r));
            boolean closed=section==PINCH;
            // A tiny widening between two pinches may fit a turn only
            // by adding the left and right halves together. It does not
            // provide a side exit. A real opening breaks the sequence.
            if(closed && splitBetween)return true;
            splitBetween=section==SPLIT && run>0;
            run=closed?run+1:0;
            if(run>=3)return true;
        }
        // The starting corner itself must never close an exit to wider ground.
        return false;
    }

    // A lateral move changes the angle of the approach. Recheck the same
    // opening against the live blocks while the opponent stays in it.
    private boolean entrance(Location a,Location b,long t,double ux,double uz,double d,double r){
        if(Math.abs(a.getY()-b.getY())>.08){mouth=occupant=null;return false;}
        if(mouth!=null && mouth.getWorld()==a.getWorld() && occupant.getWorld()==b.getWorld() &&
                t>=sent && t-sent<=3 && flat(a,mouth)<10 && flat(b,occupant)<1.36 &&
                Math.abs(occupant.getY()-b.getY())<.08 && Math.abs(mouth.getY()-a.getY())<.08 &&
                Traversal.loaded(mouth)){
            double length=Math.sqrt(flat(mouth,b));
            if(length>.5 && tight(mouth,(b.getX()-mouth.getX())/length,
                    (b.getZ()-mouth.getZ())/length,length,r))return true;
        }
        mouth=occupant=null;
        if(!tight(a,ux,uz,d,r))return false;
        mouth=a.clone();occupant=b.clone();return true;
    }

    private static boolean uphill(Location a,Location at,double r){
        if(at==null || a.getWorld()!=at.getWorld() || flat(a,at)>3.1*3.1)return false;
        return at.getY()-a.getY()>.60001 ||
                sweep(a,at.getX()-a.getX(),at.getZ()-a.getZ(),r)==RISE;
    }

    private static boolean leap(Companion c,Pack.State s,Location a,Location b,
                                double ux,double uz,double d,double r,Pathfinder nav){
        double near=Math.min(3.0,Math.max(.42,d-1.18));
        if(sweep(a,ux*near,uz*near,r)==RISE ||
                b.getY()-a.getY()>.60 && c.wolf.getTarget() instanceof Player target && Survey.supported(target,b))return true;
        if(nav.hasPath()){
            var path=nav.getCurrentPath();
            if(path!=null && uphill(a,PathNodes.next(c,path),r))return true;
        }
        return s.controlling && !s.avoiding && uphill(a,s.goal,r);
    }

    private static boolean ready(Companion c,Pack.State s,Player p,Location a,Location b,long t){
        if(!AfterRetreat.ready(c,s,p,a,t) || !Evasion.visible(c,p) ||
                PursuitPolicy.ranged(p,c) || PvpTactics.aimedHazardBlock(p)!=null ||
                !Traversal.loaded(a) || !Traversal.loaded(b) || !Stride.inside(c,p,b) ||
                GuardDuty.needsExit(c,p,a) || GuardDuty.webbed(a,c.wolf.getWidth()*.5) ||
                c.hazardAt(a) && !AfterRetreat.shoulder(c,a) || Landing.touchesSculk(a) || s.survey.trap(a,a) ||
                !Perch.guardRoom(c,a) || NarrowLane.unsafe(a))return false;
        // An actual hit from a perch already gives Survey the direction
        // to avoid and rules out a frontal climb. Preserve its checked
        // bite from the ground, or its withdrawal if no such flank exists.
        if(b.getY()-a.getY()>.70 && s.survey.wary(s,p,a,b,t))return false;
        var owner=c.sitHome==null?c.owner():null;
        if(owner!=null && Pack.protectOwner(c,s.enemy(p.getUniqueId()),owner,b,Campaign.move(owner,t),t))
            return false;
        var role=Pack.role(p,c.ownerId);
        return role.watch.warning(c,p,b,role,t,false)==null;
    }

    // Test support and the room required to stop, even if the target is
    // only one step away. Never take a chord through the attacker's reach.
    private static boolean safe(Companion c,Pack.State s,Player p,Location a,Location q,Location b,
                                long t,double reach,double r){
        double dx=q.getX()-a.getX(),dz=q.getZ()-a.getZ(),length=Math.hypot(dx,dz);
        double keep=reach+.50;
        double before=flat(a,b),after=flat(q,b);
        if(length<.12 || length>3.05 || !Traversal.loaded(q) || q.getY()>a.getY()+.001 || a.getY()-q.getY()>.12501 ||
                after<keep*keep && (!Hunt.inReach(c,p,a,0) || after<before+1.45) || !BiteWindow.outward(a.getX()-b.getX(),a.getZ()-b.getZ(),dx,dz,keep) ||
                sweep(a,dx,dz,r)!=CLEAR || NarrowLane.unsafe(q))return false;
        var beyond=q.clone().add(.58*dx/length,0,.58*dz/length);
        if(sweep(q,beyond.getX()-q.getX(),beyond.getZ()-q.getZ(),r)!=CLEAR ||
                !AfterRetreat.pad(c,s,p,a,q,t) || !AfterRetreat.pad(c,s,p,q,beyond,t) ||
                NarrowLane.unsafe(beyond) || !Survey.line(c,p,q) && !Hunt.inReach(c,p,a,.08) || Evasion.crowd(c,q,t)>.50 ||
                Traversal.walk(c,a,q,true)==null || Traversal.walk(c,q,beyond,true)==null)return false;
        for(var m:Pack.role(p,c.ownerId).positions){
            if(m.id().equals(c.wolf.getUniqueId()) || m.at().getWorld()!=a.getWorld() ||
                    Math.abs(a.getY()-m.at().getY())>1.05)continue;
            if(flat(beyond,m.at())<.85*.85 || flat(q,m.at())<.85*.85 ||
                    !BiteWindow.outward(a.getX()-m.at().getX(),a.getZ()-m.at().getZ(),dx,dz,.82))return false;
        }
        return true;
    }

    private Location select(Companion c,Pack.State s,Player p,Location a,Location b,long t,
                            double ux,double uz,double d,double reach,double r,boolean around){
        double best=-1e9;
        int direction=side!=0?side:s.side;
        int chosen=0;
        Location pick=null;
        // First try one short turn with a walkable line past the lip.
        // Otherwise draw the opponent into view at the open end of the lane.
        double spacing=around?reach+.72:reach+1.70;
        double back=Math.clamp(spacing-d,around?0:.18,2.40);
        for(int i=0;i<8;i++){
            int sign=(i&1)==0?direction:-direction;
            double offset=switch(i/2){
                case 0->around?.96:1.32;
                case 1->around?1.53:.72;
                case 2->around?2.05:0;
                default->around?1.40:1.86;
            };
            if(offset==0 && (i%2==1 || back<.45))continue;
            double away=i>=6?Math.max(.64,back-.40):back;
            double span=Math.hypot(offset,away);
            if(span<.44 || span>3.04)continue;
            double dx=uz*sign*offset-ux*away,dz=-ux*sign*offset-uz*away;
            if(sweep(a,dx,dz,r)!=CLEAR)continue;
            var q=a.clone().add(dx,0,dz);
            q.setY(a.getBlockY());
            double dist=Math.sqrt(flat(q,b));
            if(mouth!=null && mouth.getWorld()==q.getWorld() && flat(q,mouth)>8.4)continue;
            if(dist<reach+.50 || dist>Math.max(d+.76,reach+2.78))continue;
            double qx=(b.getX()-q.getX())/dist,qz=(b.getZ()-q.getZ())/dist;
            if(around){
                double n=Math.min(2.85,dist-1.38);
                if(sweep(q,qx*n,qz*n,r+.055)!=CLEAR || tight(q,qx,qz,dist,r))continue;
            }
            int sides=room(q,qx,qz,r);
            if(sides<1)continue;
            boolean exit=sweep(q,-qx*SPACE,-qz*SPACE,r)==CLEAR;
            double value=2.1*sides+(exit?.72:0)-Math.abs(dist-spacing)*.77-span*.30+
                    (sign==direction?.13:0)+(offset>.1?.22:0);
            if(value<=best || !safe(c,s,p,a,q,b,t,reach,r))continue;
            pick=q;best=value;chosen=sign;
        }
        if(pick!=null)side=chosen;
        return pick;
    }

    // The first choice can be cut off on both diagonals (e.g. several
    // offset tips). Use a shorter flat exit instead of waiting on the lip.
    private Location separate(Companion c,Pack.State s,Player p,Location a,Location b,long t,
                              double ux,double uz,double d,double reach,double r){
        int first=side==0?s.side:side;
        double score=-1e9;
        Location best=null;
        for(int i=0;i<9;i++){
            double angle=(i+1)/2*(Math.PI/8)*(i%2==0?first:-first);
            double away=Math.cos(angle),lateral=Math.sin(angle);
            double dx=-ux*away+uz*lateral,dz=-uz*away-ux*lateral;
            for(double step:new double[]{1.58,.93,2.32,.52}){
                double x=dx*step,z=dz*step;
                if(sweep(a,x,z,r)!=CLEAR)continue;
                var q=a.clone().add(x,0,z);
                q.setY(a.getBlockY());
                double after=Math.sqrt(flat(q,b));
                if(after<d+.05 || after>Math.max(d+1.20,reach+2.45))continue;
                int space=room(q,ux,uz,r);
                double value=(after>=reach+.50?5:0)+space+Math.abs(lateral)*.52-
                        Math.abs(after-reach-1)*.75-step*.20;
                if(value<=score || !safe(c,s,p,a,q,b,t,reach,r))continue;
                score=value;best=q;
            }
        }
        return best;
    }

    private boolean own(Pack.State s){return goal!=null && s.goal==goal && s.controlling && s.avoiding;}
    private void release(Pack.State s){
        if(own(s)){s.goal=null;s.next=0;s.avoiding=s.controlling=s.flank=false;}
        goal=null;
    }

    private boolean send(Companion c,Pack.State s,Pathfinder nav,Location q,long t){
        Pack.hold(s,nav);
        if(!Precision.steer(c.wolf,q,Pace.WALK)){reset();s.controlling=false;return false;}
        s.stride.reset();s.precision.fine.clearGuide();
        s.goal=goal=q;s.controlling=s.avoiding=true;s.flank=false;s.next=0;sent=t;
        return true;
    }

    private boolean fresh(Companion c,Pack.State s,Player p,Location a,Location b,long t,
                          double reach,double r){
        if(!own(s) || watch==null || watch.getWorld()!=b.getWorld() || goal.getWorld()!=a.getWorld() ||
                t<started || t-started>11 || t-sent>2 || flat(watch,b)>1.15*1.15 ||
                flat(a,goal)<.19 || c.wolf.getPathfinder().hasPath())return false;
        var h=s.enemy(p.getUniqueId());
        return h.pushed<started && h.direct<started && safe(c,s,p,a,goal,b,t,reach,r);
    }

    // A single intervening tick can repeat an instruction only while the
    // same target, footing, clearance and direction of travel remain valid.
    void carry(Companion c,Pack.State s,Player p,long t){
        if(t!=sent+1 || !own(s) || !p.getUniqueId().equals(s.foe))return;
        var a=c.wolf.getLocation();var b=p.getLocation();
        if(a.getWorld()!=b.getWorld() || a.distanceSquared(b)<=4 || !ready(c,s,p,a,b,t))return;
        double reach=BiteWindow.reach(p);
        if(sidestep && !watched(c,p,a,reach))return;
        if(fresh(c,s,p,a,b,t,reach,Math.max(.30,c.wolf.getWidth()*.5)))
            Precision.steer(c.wolf,goal,Pace.WALK);
    }

    boolean choose(Companion c,Pack.State s,Player p,Location a,Pathfinder nav,long t){
        var b=p.getLocation();
        if(a.getWorld()!=b.getWorld() || p.isInWater() || Math.abs(a.getY()-b.getY())>1.36 ||
                a.getY()-a.getBlockY()>.12501 || !p.getUniqueId().equals(s.foe)){
            release(s);return false;
        }
        double f=flat(a,b);
        double bite=Tactics.meleeReach(c.wolf.getWidth(),p.getWidth());
        if(f<=bite*bite || f>8.50*8.50 || !Traversal.loaded(a) || !Traversal.loaded(b)){
            release(s);return false;
        }
        double d=Math.sqrt(f),ux=(b.getX()-a.getX())/d,uz=(b.getZ()-a.getZ())/d;
        double reach=BiteWindow.reach(p),r=Math.max(.30,c.wolf.getWidth()*.5);
        boolean close=watched(c,p,a,reach);
        boolean jump=close && leap(c,s,a,b,ux,uz,d,r,nav);
        // Clear approaches keep their old movement, including contact
        // pressure from behind. Do not probe every distant corridor each tick.
        if(!jump && !own(s) && t<quietUntil)return false;
        boolean closed=entrance(a,b,t,ux,uz,d,r);
        // A junction may have one good shoulder, even when the passage
        // ahead is only one cell wide. Stop reserving that junction once
        // the opponent has really turned. The route still has to pass
        // the usual footing, braking, and melee checks.
        if (closed && !close && !p.isBlocking() && c.resolve.showingBack(p.getUniqueId(),a,t)
                && Hunt.along(a,b,b.getDirection())<-.40*d && Evasion.visible(c,p)) {
            mouth=occupant=null;
            release(s);
            return false;
        }
        boolean hold=holdUntil>t && watch!=null && watch.getWorld()==b.getWorld() &&
                flat(b,watch)<1.45*1.45 && d<=reach+2.18 && !close &&
                watched(c,p,a,reach+1) && leap(c,s,a,b,ux,uz,d,r,nav);
        if(!(jump || closed || hold) || !ready(c,s,p,a,b,t)){
            mouth=occupant=null;release(s);
            if(d>5.25)quietUntil=t+3;
            return false;
        }
        if(fresh(c,s,p,a,b,t,reach,r))return send(c,s,nav,goal,t);
        release(s);
        boolean atRange=d>=reach+.76;
        if((hold || closed) && !jump && atRange && (t<showAgain || d>=reach+3.50)){
            return send(c,s,nav,a.clone(),t);
        }
        Location q=jump && !closed?select(c,s,p,a,b,t,ux,uz,d,reach,r,true):null;
        sidestep=q!=null;
        if(q==null)q=select(c,s,p,a,b,t,ux,uz,d,reach,r,false);
        if(q==null && jump)q=separate(c,s,p,a,b,t,ux,uz,d,reach,r);
        // Without an open stance, leave verified stair descents, corner
        // escapes and urgent jumps to the existing movement policy.
        if(q==null && (!closed || d<reach+.50))return false;
        watch=b.clone();started=t;
        if(!sidestep)showAgain=t+26;
        if(jump)holdUntil=t+14;
        return send(c,s,nav,q==null?a.clone():q,t);
    }
}
