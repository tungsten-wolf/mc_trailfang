"""Isolate order, a bounded delay and cover assignment on existing
counter permissions. Only disposable builds export the decision stream.
"""
from argparse import ArgumentParser
from hashlib import sha256
from pathlib import Path
from picket import configure as setup,OPS,COMBOS,build_control,ROOT,HERE
LABELS=('observe','order','angle4','face')

def configure():
    setup()
    OPS['lastWolfBite']=('PackRelations',r'        List<Companion> witnesses = assist .+?;',r'''        if (assist) recent.put((Wolf)attacker,new Injury(victimOwner,app.time));
\g<0>''')
    OPS['bearingChoice']=('PackRelations',r'    void counter\(\) \{',r'''    private record Injury(UUID owner,long tick) {}
    private record Incident(Squad team,Wolf intruder) {}
    private record Option(int pos, double bearing) {}
    private static final Map<Wolf,Injury> recent=new WeakHashMap<>();
    private static java.util.function.Consumer<Object[]> angleObserver=x->{};
    private static final boolean REORDER=false;
    private static final boolean WAIT=false;

    // Horizontal axis only. Coincident positions are not a direction.
    private static double bearing(Player owner,Wolf ours,Wolf rival) {
        Location a=owner.getLocation(), b=ours.getLocation(), e=rival.getLocation();
        double x=e.getX()-a.getX(),z=e.getZ()-a.getZ();
        double dx=e.getX()-b.getX(),dz=e.getZ()-b.getZ();
        double s=Math.hypot(x,z),t=Math.hypot(dx,dz);
        return Math.min(s,t)<.2 ? Double.NaN : (dx*x+dz*z)/(s*t);
    }

    private static double preference(Companion pet, Wolf rival, Player foe) {
        Player owner=pet.owner();
        if (!exposed(owner,foe) || rival.getTarget()!=owner) return 0;
        double axis=bearing(owner,pet.wolf,rival);
        return Double.isFinite(axis) ? axis*1.8 : 0;
    }

    private static boolean permittedNow(Companion pet,Wolf wolf,Tameable rival,Hit hit,long now) {
        return pet.nextAttack <= now && wolf.isTicking() && rival.isTicking() && !rival.isInsideVehicle()
                && PvpManeuvers.state(pet).restUntil <= now && !(pet.fireResponse != null && pet.fireResponse.seeking)
                && Tactics.touches(wolf, rival) && wolf.hasLineOfSight(rival) && !CombatRules.waitHit(pet, rival)
                && (hit.intercepting(now) || !openBite(pet, rival, hit.owner));
    }

    // A snapshot only. All target and cooldown checks are repeated at the
    // actual turn, including when an earlier bite created immunity.
    private List<Companion> sequence(long now) {
        List<Companion> line=new ArrayList<>(List.copyOf(fights.keySet()));
        Map<Incident,List<Option>> claims=new java.util.LinkedHashMap<>();
        for (int i=0;i<line.size();i++) {
            Companion c=line.get(i);
            Hit h=fights.get(c);
            if (c.sitHome==null || h==null || h.end<=now || app.pet(c.wolf)!=c
                    || !(Bukkit.getEntity(h.pet) instanceof Wolf rival)) continue;
            Injury wound=recent.get(rival);
            if (wound==null || !wound.owner.equals(c.ownerId) || now-wound.tick>=COVER_TICKS) continue;
            Player owner=c.owner();
            if (owner==null || rival.getTarget()!=owner || !opponent(c,rival)
                    || !permittedNow(c,c.wolf,rival,h,now)) continue;
            Incident key=new Incident(Squad.of(c),rival);
            claims.computeIfAbsent(key,k->new ArrayList<>()).add(new Option(i,bearing(owner,c.wolf,rival)));
        }
        for (var entry:claims.entrySet()) {
            List<Option> choices=entry.getValue();
            Wolf rival=entry.getKey().intruder;
            Option first=choices.getFirst(),best=first;
            for (Option opt:choices)
                if (Double.isFinite(opt.bearing) && (!Double.isFinite(best.bearing)
                        || opt.bearing>best.bearing)) best=opt;
            Companion a=line.get(first.pos),b=line.get(best.pos);
            boolean weak=exposed(a.owner(),Bukkit.getPlayer(fights.get(a).owner));
            boolean better=weak && first.bearing<.2 && best.bearing>=.4 && best.bearing-first.bearing>.55;
            if (better && REORDER) java.util.Collections.swap(line,first.pos,best.pos);
            angleObserver.accept(new Object[]{better?(REORDER?"SWAP":"WOULD"):"KEEP",
                    rival,a.wolf,b.wolf,first.bearing,best.bearing,choices.size(),weak,now-recent.get(rival).tick});
        }
        return line;
    }

    // A freshly attacking rival must recover before its next bite. If a bad
    // angle persists, give up waiting on tick four, even without a substitute.
    private static boolean hold(Companion c,Tameable animal,Hit hit,long now) {
        if (!WAIT || c.sitHome==null || !(animal instanceof Wolf rival)) return false;
        Injury wound=recent.get(rival);
        if (wound==null || !wound.owner.equals(c.ownerId) || now-wound.tick>=4) return false;
        Player owner=c.owner();
        if (rival.getTarget()!=owner || !exposed(owner,Bukkit.getPlayer(hit.owner))) return false;
        double axis=bearing(owner,c.wolf,rival);
        if (!(axis<=-.4)) return false;
        angleObserver.accept(new Object[]{"HOLD",rival,c.wolf,c.wolf,axis,axis,1,true,now-wound.tick});
        return true;
    }

\g<0>''')
    OPS['readLine']=('PackRelations',r'(    void counter\(\) \{\s*if \(fights.isEmpty\(\)\) return;\s*long now = this.app.time;\s*for \(Companion pet : )List.copyOf\(fights.keySet\(\)\)',r'\g<1>sequence(now)')
    OPS['readAgain']=('PackRelations',r'            if \(pet.nextAttack > now \|\| !wolf.isTicking\(\)[\s\S]*?openBite\(pet, rival, hit.owner\)\)',r'            if (!permittedNow(pet,wolf,rival,hit,now) || hold(pet,rival,hit,now))')
    OPS['swapLine']=('PackRelations',r'boolean REORDER=false;',r'boolean REORDER=true;')
    OPS['waitFour']=('PackRelations',r'boolean WAIT=false;',r'boolean WAIT=true;')
    OPS['preferBearing']=('PackRelations',r'return d \+ \.25 \* wait \+ front \+',r'return d + .25 * wait + front - preference(c,attacker,foe) +')
    common=['lessProtected','lastWolfBite','bearingChoice','readLine','readAgain']
    COMBOS['observe']=common
    COMBOS['order']=[*common,'swapLine']
    COMBOS['angle4']=[*common,'swapLine','waitFour']
    COMBOS['face']=[*common,'swapLine','preferBearing']

if __name__=='__main__':
    parser=ArgumentParser(description=__doc__)
    parser.add_argument('variant',choices=LABELS)
    parser.add_argument('output',type=Path)
    parser.add_argument('--source',type=Path,default=ROOT)
    parser.add_argument('--builder',type=Path,default=ROOT)
    cfg=parser.parse_args()
    configure()
    build_control(cfg.source.resolve(),cfg.builder.resolve(),cfg.variant,cfg.output)
    stamp=HERE/'turns.sha256'
    if stamp.is_file():
        mapping={k:v for v,k in (line.split()for line in stamp.read_text(encoding='ascii').splitlines())}
        assert sha256(cfg.output.read_bytes()).hexdigest()==mapping[cfg.variant]
