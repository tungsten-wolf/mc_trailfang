package dev.trailfang;

/** Decide once per visitor and household. No per-wolf multiplication. */
final class HouseRules {
    enum Act {
        LINGER(4), SHOVE(6), OPEN(4), TAKE(8), SLEEP(4), EQUIP(8), FRAME(8), BREAK(12), UNDERMINE(12),
        FLOOD(12), TNT(18), LURE(12), PRIME(30), FIRE(24), LAVA(24), CAGE(24), TORMENT(30), CUBE(30), CREEPER(30), WITHER(36), LAUNCH(30), BLAST(30), CRYSTAL(30);
        final int cost;
        Act(int cost){this.cost=cost;}
        boolean grave(){return cost>=24;}
        boolean routine(){return !grave() && this!=TNT && this!=LURE && this!=UNDERMINE;}
        boolean destructive(){return cost>=12;}
        boolean explosion(){return this==PRIME || this==LAUNCH || this==BLAST || this==CRYSTAL;}
    }
    enum Response { PASS, NOTICE, WARN, NUDGE, DEFEND }
    record Decision(Response response,int cost,int count){}
    static Decision decide(Act act,int score,boolean repeated){
        return Temperament.now.judge(act,Standing.band(score),repeated,usual(act,score,repeated));
    }
    private static Decision usual(Act act,int score,boolean repeated){
        Standing.Band b=Standing.band(score);
        boolean friend=b==Standing.TRUSTED, familiar=b==Standing.FAMILIAR;
        if(friend && act.routine())return new Decision(Response.PASS,0,0);
        // Standing in a room damages nothing. A guest is only growled at, however
        // often they return. A known troublemaker still gets the single nip.
        if(act==Act.LINGER && b!=Standing.DANGER)
            return new Decision(b==Standing.WARY?Response.NUDGE:Response.WARN,0,1);
        int cost=act.cost;
        // Pushing a guard about is rude, not dangerous. It is growled at first and nipped later, and only
        // someone who has made trouble for long is driven off for it.
        if(act==Act.SHOVE)return b==Standing.DANGER?new Decision(Response.DEFEND,cost,1):
            new Decision(b==Standing.WARY?Response.NUDGE:Response.NOTICE,familiar?cost/2:cost,1);
        if(act.grave())return new Decision(Response.DEFEND,cost,4);
        if(b==Standing.DANGER || b==Standing.WARY ||
                repeated && (!friend && !familiar || !act.routine()))
            return new Decision(Response.DEFEND,cost,Math.max(1,b.guards()));
        if(familiar && !repeated && !act.destructive())
            return new Decision(Response.NOTICE,Math.max(2,cost/2),1);
        return new Decision(Response.NUDGE,cost,1);
    }

    // The pursuer must cross a threshold *after* its moving target. Nearby,
    // stationary, switched-target and outside-only encounters are inconclusive.
    static boolean led(int samples,long elapsed,double runner,double creeper,
                       boolean enteredFirst,boolean crossed,double gap){
        return samples>=4 && elapsed>=12 && elapsed<=160 && runner>=4 && creeper>=3 &&
                enteredFirst && crossed && gap<=7;
    }
    static boolean skull(int dx,int dy,int dz,long ticks){
        return ticks>=0 && ticks<=2 && Math.abs(dx)+Math.abs(dz)<=1 && dy==2;
    }
}
