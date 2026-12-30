package probe;

import java.util.HashSet;
import java.util.Set;
import org.bukkit.entity.Wolf;
import org.bukkit.event.entity.EntityDamageEvent;
import static probe.FieldProbe.Y;

/** The owner runs along the dry edge, then stops across the fire. Score all three wolves. */
final class PackSpreadLane extends SpreadLane {
    final Set<Wolf> mates = new java.util.LinkedHashSet<>(), ported = new HashSet<>(), crossed = new HashSet<>(), home = new HashSet<>();
    private final int approach, finish;
    private final double side;
    private int allyFalls, allyBurns, lastHome = -1;
    private double allyDamage, allyHeat;
    private final boolean stroll = Boolean.getBoolean("heat.stroll");
    private int startWalk, accepted;

    PackSpreadLane(FieldProbe app, String kind, int index) {
        super(app,kind,index);
        boolean nether=world.getEnvironment()==org.bukkit.World.Environment.NETHER;
        approach=nether ? 36 : 24;
        finish=approach+45+(nether ? 38 : 28);
        side=(nether ? 9 : 6)*-sign;
        if (Math.abs(side)>width) throw new IllegalArgumentException("Narrow course for a running owner");
    }

    @Override void spawn() throws Exception {
        super.spawn();
        for (int dz : new int[]{-1,1}) {
            var mate=pet(.38,dz*1.35);
            mate.setAware(false);
            mates.add(mate);
        }
    }

    @Override void lead(int elapsed) {
        if (elapsed==0) for (var mate:mates) mate.setAware(true);
        // Replay an ordinary path selected before a source exists, without forcing movement after the pour.
        if (stroll && elapsed==run%10) {
            startWalk=release+elapsed;
            double aim=(run/10%5-2)*.80;
            // Log the actual stride in PACK_PATH. Paper may use another goal
            // before the pour. Never set the wolf's velocity or position.
            double speed=Boolean.getBoolean("heat.walk") ? 1.0 : 1.55;
            if (wolf.getPathfinder().moveTo(at(10.5,0,aim),speed)) accepted=1;
        }
        double a=Math.min(1,elapsed/(double)approach);
        double b=Math.clamp((elapsed-approach)/45.,0.,1.);
        double c=Math.clamp((elapsed-approach-45.)/(finish-approach-45),0.,1.);
        owner.place(1.5+1.5*a+11.5*b+4*c,Y,z+.5+side*(a-c),true);
    }

    @Override boolean atEnd(int t) { return t>=release+finish; }

    @Override void hurt(EntityDamageEvent e, int t) {
        super.hurt(e,t);
        if (!mates.contains(e.getEntity())) return;
        allyDamage+=e.getFinalDamage();
        switch (e.getCause()) {
            case LAVA, FIRE, FIRE_TICK -> {
                allyHeat+=e.getFinalDamage();
                var m=e.getEntity();
                if (e.getCause()!=EntityDamageEvent.DamageCause.FIRE_TICK)
                    app.getLogger().info("ALLY_HEAT "+kind+" "+run+" "+t+" "+e.getCause()
                        +" "+f(m.getX())+" "+f(m.getY()-Y)+" "+f(m.getZ()-z-.5));
            }
            default -> { }
        }
    }

    @Override void sample(int t) {
        super.sample(t);
        int slot=0;
        boolean track = traced() || Boolean.getBoolean("trace.pack.all");
        if (track) position(wolf,t,slot);
        for (var m:mates) if (m.isValid()) {
            if (track) position(m,t,++slot);
            if (m.getY()<Y-3) allyFalls++;
            if (m.isInLava() || m.getFireTicks()>0) allyBurns++;
            if (t<release || !m.isOnGround() || m.getY()<Y-.01 || ported.contains(m)) continue;
            if (m.getX()>=12) crossed.add(m);
            if (atEnd(t) && m.getLocation().distanceSquared(owner.bukkit.getLocation())<=4.5*4.5
                    && home.add(m)) lastHome=t-release+1;
        }
    }

    private void position(Wolf w,int t,int slot) {
        String order;
        try {
            order=RouteLane.status(w,z);
        } catch (ReflectiveOperationException ignored) {
            order="unknown";
        }
        app.getLogger().info("PACK_PATH "+kind+" "+run+" "+t+" "+slot+" "+f(w.getX())+" "+f(w.getZ()-z-.5)
            +" "+f(owner.bukkit.getX())+" "+f(owner.bukkit.getZ()-z-.5)+" "+(w.getPathfinder().hasPath()?1:0)+" "+order);
    }

    @Override String header() {
        return super.header()+",mates,packPassed,packPorts,allyFalls,allyBurns,allyDamage,allyHeat,packHome,lastHome"
            +(stroll ? ",startWalk,accepted" : "");
    }
    @Override String row() {
        return super.row()+","+mates.size()+","+crossed.size()+","+ported.size()+","+allyFalls+","+allyBurns
            +","+f(allyDamage)+","+f(allyHeat)+","+home.size()+","+lastHome
            +(stroll ? ","+startWalk+","+accepted : "");
    }
}
