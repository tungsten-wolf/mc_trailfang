package dev.trailfang;

import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.entity.Wolf;

/** A second, independently trained decision for two to four sparring
 * wolves. Observations come from this owner and opponent only. Each wolf
 * makes its own choice without reading another animal's hit timer. */
final class RushFormation {
    static final String TAG = "trailfang.squad";
    static final int STATES = 120, ACTIONS = 8;
    private static final String TABLE =
            "75007140770577754305721035457464" +
            "42077502750772437332727470770714" +
            "14061101420704075241444417441747" +
            "640470000205670467666770";
    private int choice, sign, oldBand = -1, oldCount;
    private long until;
    private double tilt;
    private final boolean guard;
    /** A guard's table asked for ordinary combat instead of footwork. */
    boolean plain;

    RushFormation(boolean guard) {
        this.guard=guard;
    }

    static int context(int size, int band, boolean watched, boolean close, boolean behind) {
        int zone = band==4 ? 12+size-2 : (size-2)*4+band;
        return zone*8 + (watched?4:0) + (close?2:0) + (behind?1:0);
    }

    static int choose(UUID wolf, int state) {
        return TABLE.charAt(state)-'0';
    }

    void reset() {
        oldBand=-1;
        choice=sign=0;
        plain=guard;
        until=0;
    }

    int plan(Pack.State s, Pack.Role role, Wolf wolf, Location a, Location b,
             double distance, double ahead, double cross, boolean near, long tick, int hand) {
        int size=role.positions.size();
        if(size<2 || size>4 || tick<role.checked || tick-role.checked>1) {
            reset();
            return hand;
        }
        int band=near && ahead<=0?4:near?3:distance<3.18?2:distance<4.17?1:0;
        if(tick>=until || oldCount!=size || oldBand!=band) {
            var id=wolf.getUniqueId();
            double ux=(a.getX()-b.getX())/distance, uz=(a.getZ()-b.getZ())/distance;
            boolean close=false, behind=false, present=false;
            double occupied=0;
            double fx=-Math.sin(Math.toRadians(b.getYaw())), fz=Math.cos(Math.toRadians(b.getYaw()));
            double nearest=Double.POSITIVE_INFINITY;
            var rear=RushTrial.rear(b,a.getY());
            for(var mate:role.positions) {
                if(id.equals(mate.id())) {present=true; continue;}
                var m=mate.at();
                if(m.getWorld()!=a.getWorld() || Math.abs(m.getY()-a.getY())>1.5)continue;
                double dx=m.getX()-a.getX(), dz=m.getZ()-a.getZ();
                double gap=dx*dx+dz*dz;
                if(band==4){
                    double error=OwnerIntent.horizontalSquared(m,rear);
                    nearest=Math.min(nearest,error);
                    if(error<1.95)occupied+=((m.getX()-rear.getX())*fz-(m.getZ()-rear.getZ())*fx)/(.18+error);
                    continue;
                }
                if(gap<1.65*1.65)close=true;
                if(OwnerIntent.horizontalSquared(m,b)+.36<distance*distance)behind=true;
                // Positive means the +hand exit is occupied. Nearby allies
                // weigh more than a wolf already beyond the opponent.
                if(gap<25)occupied+=(dx*uz-dz*ux)/(.36+gap);
            }
            if(!present){reset();return hand;}
            // Four bodies can close both exits. Keep the wolf's own dodge
            // if it is being tracked or already has a clear final step.
            if(size==4 && band<4 && ((!close && distance<3.18) || (band==2 && Math.abs(cross)<.85))){
                reset();
                return hand;
            }
            boolean watched=ahead>0 && Math.abs(cross)<.88;
            if(band==4){
                // There is no reason to split an unoccupied rear target.
                // In this zone the flags describe our own alignment, how
                // full the slot is and which animal is closer to the slot.
                double own=OwnerIntent.horizontalSquared(a,rear);
                if(nearest>1.26*1.26 || own<=.38*.38 && own<=nearest) {
                    reset();
                    return hand;
                }
                watched=Math.abs(cross)<.36;
                close=nearest<.62*.62;
                behind=own>nearest;
            }
            int state=context(size,band,watched,close,behind);
            choice=guard?GuardFootwork.pack(id,state):choose(id,state);
            plain=guard && choice==0;
            int clear=Math.abs(occupied)<.06?hand:occupied>0?-1:1;
            int outside=Math.abs(cross)<.25?clear:cross>0?1:-1;
            sign=switch(choice) {
                case 1,2,3,7 -> clear;
                case 4,5 -> outside;
                default -> hand;
            };
            if(band==4){
                oldBand=band;
                oldCount=size;
                until=tick+3;
                return hand;
            }
            double slope=switch(choice) {
                case 1 -> 2.48;
                case 2 -> 1.42;
                case 3 -> .43;
                case 4 -> 2.25;
                case 5 -> .64;
                case 6 -> .24;
                case 7 -> 3.26;
                default -> 0;
            };
            tilt=choice==0?0:slope*(.90+.20*s.random.nextDouble());
            oldBand=band;
            oldCount=size;
            until=tick+(near?4:6);
        }
        return choice==0 || band==4?hand:sign;
    }

    // A teammate already covers the half-block spot. Approach an
    // adjacent shoulder for up to three ticks. Never cut through the
    // player. The caller tests the entire move and braking area again.
    Location space(Location a,Location b,double x,double z,double fx,double fz,
                   Location goal,Pack.Role group,UUID self) {
        if(oldBand!=4 || choice==0)return goal;
        double spread=switch(choice){
            case 1,4 -> .40;
            case 2,5 -> .71;
            case 3 -> .98;
            case 7 -> .84;
            default -> 0;
        };
        double depth=choice==6?.58:choice==7?.38:0;
        double sx=sign*spread*fz-(.5+depth)*fx;
        double sz=-sign*spread*fx-(.5+depth)*fz;
        if(CloseRange.crosses(x,z,sx-x,sz-z,.395))return goal;
        double best=oldCount==4 ? gap(group,self,b,sx,sz) : Double.POSITIVE_INFINITY;
        if(best<.76*.76) {
            // Do not walk into an occupied shoulder. Keep the centre when
            // available, otherwise find space on the same side of the body.
            double lateral=x*fz-z*fx;
            int hand=Math.abs(lateral)<.18?sign:lateral>0?1:-1;
            for(int k=0;k<4;k++){
                double side=hand*switch(k){case 0 -> 0;case 1 -> .42;case 2 -> .98;default -> .25;};
                double back=k==3?1.12:.5;
                double dx=side*fz-back*fx, dz=-side*fx-back*fz;
                double room=gap(group,self,b,dx,dz);
                if(room<=best+.09 || CloseRange.crosses(x,z,dx-x,dz-z,.395))continue;
                best=room; sx=dx; sz=dz;
                if(best>=1.09*1.09)break;
            }
        }
        return b.clone().add(sx,a.getY()-b.getY(),sz);
    }

    private static double gap(Pack.Role group,UUID self,Location b,double x,double z) {
        double closest=Double.POSITIVE_INFINITY;
        for(var mate:group.positions){
            if(self.equals(mate.id()))continue;
            var at=mate.at();
            if(at.getWorld()!=b.getWorld() || Math.abs(at.getY()-b.getY())>1.5)continue;
            double dx=at.getX()-b.getX()-x, dz=at.getZ()-b.getZ()-z;
            closest=Math.min(closest,dx*dx+dz*dz);
        }
        return closest;
    }

    double slope(double solo,double distance,double cross) {
        double angle=choice==0?solo:tilt;
        // In a small pack a wide second cut leaves too long a gap
        // between the first bite and the arrival of its partner.
        // Shorten only the part already clear of the player's aim.
        if(oldCount<=3 && oldBand>=0 && distance<3.18 && Math.abs(cross)>.77)
            angle=Math.min(angle,.74);
        return angle;
    }

    double shoulder(double solo) {
        return switch(choice) {
            case 1,4,7 -> 1.32;
            case 3,5,6 -> .77;
            case 2 -> 1;
            default -> solo;
        };
    }
}
