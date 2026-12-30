package probe;

import java.util.Set;
import org.bukkit.Material;
import static probe.FieldProbe.Y;

/** An optional walk, a queued vanilla jump and a normal follow on the same step. */
final class IdleLane extends FieldProbe.Lane {
    static final Set<String> SCENES=Set.of("IDLEWALK","IDLERISE","IDLEPIT","IDLEQUEUE","FOLLOWRISE");
    final int request;
    int accepted, attempts, cancelled, queued, interval, inAir;
    private final double offset;

    IdleLane(FieldProbe app, String kind, int number) {
        super(app,kind,number);
        request=6+run%7;
        offset=(run%2==0 ? 1 : -1)*(.19+.07*(run/2%3));
    }
    @Override int length() { return 80; }
    @Override void build() {
        deck(-7,23,6);
        if (kind.endsWith("RISE")) fill(6,22,0,-6,6,Material.STONE);
        if (kind.equals("IDLEPIT")) fill(6,7,-1,-6,6,Material.AIR);
    }
    @Override void spawn() throws Exception {
        owner=fake(0,4.5,-offset);
        wolf=pet(5.15,offset);
        wolf.setAware(false);
    }
    @Override void play(int tick) {
        if (tick==1) wolf.setAware(true);
        if (tick!=request) return;
        switch(kind) {
            case "FOLLOWRISE" -> owner.place(15.5,Y+1,z+.5,true);
            case "IDLEQUEUE" -> {
                // One queued vanilla jumping flag, never a velocity change.
                wolf.setJumping(true);
                queued++;
            }
            default -> {
                double x=kind.equals("IDLEPIT") ? 8.5 : 7.5;
                if (wolf.getPathfinder().moveTo(at(x,kind.equals("IDLERISE")?1:0,offset),1.0)) accepted++;
            }
        }
    }
    @Override void sample(int tick) {
        int old=jumps;
        super.sample(tick);
        if (tick<request || !wolf.isValid() || ports!=0) return;
        if (!kind.equals("FOLLOWRISE") && wolf.getLocation().distanceSquared(owner.bukkit.getLocation())<=9) {
            interval++;
            inAir+=jumps-old;
        }
        if (reached<0 && wolf.getX()>=(kind.equals("IDLEPIT")?8.15:kind.equals("FOLLOWRISE")?12:6.95)
                && wolf.isOnGround() && falls==0) reached=tick-request+1;
    }
    @Override String header() {
        return HEADER+",requested,accepted,queueFlag,vanillaJumps,blockedJump,nearRest,nearJumps";
    }
    @Override String row() {
        return super.row()+","+request+","+accepted+","+queued+","+attempts+","+cancelled+","+interval+","+inAir;
    }
}
