package dev.trailfang;

/** Ordinary travel and continuous danger have separate waiting periods. */
final class RecallClock {
    enum Cause { NONE, FOLLOW, EVADING, ESCAPE, FREEZE, HAZARD, AIR, LAVA, BLAST, FALL, FIRE }
    private Cause pending=Cause.NONE;
    private long since,last=-2,ready,retry;
    void clear(){ pending=Cause.NONE; retry=0; }
    void landed(long now){ clear(); ready=now+100; }
    boolean due(long now,Cause cause,long stall){
        if(cause==Cause.NONE){clear();return false;}
        boolean follow=cause==Cause.FOLLOW;
        if(pending==Cause.NONE || last+1<now || follow!=(pending==Cause.FOLLOW)){
            since=now;
            retry=0;
        }
        pending=cause;
        last=now;
        // Following can account for real pathfinding time. Never credit an old
        // movement or damage counter to a fresh emergency.
        long elapsed=follow?Math.max(now-since,stall):now-since;
        if(cause==Cause.EVADING || elapsed<60 || now<retry)return false;
        boolean urgent=switch(cause){
            case AIR,LAVA,BLAST,FALL,FIRE -> true;
            default -> false;
        };
        if(!urgent && now<ready)return false;
        retry=now+(urgent?1:5);
        return true;
    }
}
