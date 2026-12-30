package dev.trailfang;

/** Ordinary travel and continuous danger have separate waiting periods. */
final class RecallClock {
    enum Cause { NONE, FOLLOW, WINGS, HELP, EVADING, ESCAPE, FREEZE, HAZARD, AIR, LAVA, BLAST, FALL, FIRE }
    private Cause pending=Cause.NONE;
    private long since,last=-2,ready,retry,wingReady,escapeRetry;
    private long lastLava = -1;
    void clear(){ pending=Cause.NONE; retry=escapeRetry=0; lastLava=-1; }
    void landed(long now){ clear(); ready=now+100; wingReady=now+30; }
    /** Called after due(). A failed early search must not delay the ordinary rescue. */
    boolean earlyEscape(long now, long fleeing) {
        if (pending != Cause.ESCAPE || last != now || now - since < 16 || now - since >= 60
                || fleeing < 16 || now < ready || now < escapeRetry) return false;
        escapeRetry = now + 5;
        return true;
    }
    // A wolf can briefly bob out of lava without having found any footing.
    // Keep the original start time, but never transfer on a clear air tick.
    boolean refugeDue(long now, Cause cause, boolean overLava) {
        if (cause == Cause.NONE && overLava && lastLava >= 0 && last + 1 == now && now - lastLava <= 10) {
            last = now;
            return false;
        }
        return due(now, cause, 0L);
    }
    boolean due(long now,Cause cause,long stall){
        if(cause==Cause.NONE){clear();return false;}
        if(cause==Cause.HELP){clear();return true;}
        boolean wings=cause==Cause.WINGS;
        boolean follow=cause==Cause.FOLLOW || wings;
        if(pending==Cause.NONE || last+1<now || follow!=(pending==Cause.FOLLOW || pending==Cause.WINGS) || follow && pending!=cause){
            since=now;
            retry=0;
            lastLava=-1;
        }
        if (cause == Cause.LAVA) lastLava = now;
        pending=cause;
        last=now;
        // Following can account for real pathfinding time. Never credit an old
        // movement or damage counter to a fresh emergency.
        long elapsed=follow?Math.max(now-since,stall):now-since;
        if(cause==Cause.EVADING || elapsed<(wings?14:60) || now<retry)return false;
        boolean urgent=switch(cause){
            case AIR,LAVA,BLAST,FALL,FIRE -> true;
            default -> false;
        };
        if(!urgent && now<(wings?wingReady:ready))return false;
        retry=now+(urgent?1:wings?10:5);
        return true;
    }
}
