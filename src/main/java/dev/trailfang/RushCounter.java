package dev.trailfang;

import java.util.UUID;
import org.bukkit.Location;

/** One short response to a verified string of unanswered blows.
 * A choice lasts through the landing, never through another hit. */
final class RushCounter {
    static final int STATES=24, ACTIONS=8;
    private static final String TABLE="232223322232223202026202";
    private UUID foe;
    private long blow=-100;
    private int action, side;
    private boolean done;

    static int context(double distance,double cross,double opening,int chain) {
        int gap=distance<2.45?0:distance<3.32?1:2;
        return gap*8+(Math.abs(cross)>.45?4:0)+(opening<-.07?2:0)+(chain>=3?1:0);
    }

    static int choose(int state) {
        return TABLE.charAt(state)-'0';
    }

    Location step(Pack.History h,UUID target,Location a,double x,double z,double d,
                  double ahead,double cross,double opening,int hand,long tick) {
        long age=tick-h.direct;
        if(h.direct!=h.pushed || h.chain<2 || h.ownBite>=h.direct || age<3 || age>17)return null;
        if(!target.equals(foe) || blow!=h.direct) {
            if(d<1.85 || d>3.84 || ahead<d*.70 || age>11)return null;
            action=choose(context(d,cross,opening,h.chain));
            side=Math.abs(cross)>.18?(cross>0?1:-1):hand;
            foe=target;
            blow=h.direct;
            done=false;
        }
        if(d<1.75 || d>4.54 || ahead<d*.50)done=true;
        if(done || action==0)return null;
        // Positive is away from the blade. All points are short walking
        // orders, rechecked against the floor and the braking area.
        double out=switch(action) {
            case 1 -> -.99;
            case 2 -> .99;
            case 3 -> .73;
            case 4 -> .21;
            case 5 -> age<11?.93:-.52;
            case 6 -> age<11?.36:-.25;
            default -> -.69;
        };
        double around=side*Math.sqrt(1-out*out);
        return a.clone().add(1.56*(out*x+around*z)/d,0,1.56*(out*z-around*x)/d);
    }
}
