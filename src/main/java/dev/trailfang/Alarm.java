package dev.trailfang;

import java.util.*;

final class Alarm {
    private long last=-100, until;
    private final Map<UUID,Long> strikes=new HashMap<>(), repeated=new HashMap<>();
    void hit(UUID id,long now) {
        if (now-last<=30) until=now+35;
        last=now;
        if (now-strikes.getOrDefault(id,-100L)<=45) repeated.put(id,now+45);
        strikes.put(id,now);
    }
    boolean repeat(UUID id,long now) { return repeated.getOrDefault(id,0L)>now; }
    boolean active(long now,boolean critical,int close,int fast,boolean fuse) {
        if (now%40==0) {
            strikes.values().removeIf(at->now-at>45);
            repeated.values().removeIf(end->end<=now);
        }
        if (close>=3 || fast>=2 || fuse) until=Math.max(until,now+16);
        return critical || now<until;
    }
    static boolean priority(boolean alarm,boolean owner,double sq,boolean rapid,boolean repeat) {
        return owner && alarm && (sq<=16 || sq<=64 && (rapid || repeat));
    }
    static int bonus(boolean priority,boolean repeat,boolean current,boolean hunted,int load,double distanceSq) {
        return (priority?45:0)+(repeat && load==0?55:0)+(current && !hunted?(distanceSq<=3.1?48:14):0);
    }
    static boolean waitHit(int ticks,int max,double last,double damage) {
        return max>0 && ticks>max/2 && last>=damage;
    }
}
