"""Variants of the advance screen. Only changes the movement recommendation.
Compile against 3.90.1 in a temporary tree, with a fresh output path.
"""
from argparse import ArgumentParser
from hashlib import sha256
from pathlib import Path
import sys

HERE=Path(__file__).resolve().parent
sys.path.insert(0,str(HERE.parent/'pvp'))
from controls import OPS,COMBOS,build_control,ROOT

def once(source,old,new):
    if source.count(old)!=1:raise ValueError(old)
    return source.replace(old,new)

def source(horizon):
    name,pattern,code=OPS['anticipate']
    code=once(code,'        private long review;',r'''        private long review;
        private record View(long time, double gap) {}
        private final Map<UUID, View> latest = new java.util.HashMap<>();
        private final Map<UUID, Long> bitten = new java.util.HashMap<>();

        void notice(Wolf attacker, long now) {
            if (bitten.size() >= 64) bitten.clear();
            bitten.put(attacker.getUniqueId(), now);
        }

        /** Estimate how soon a dog can bite. Only move a reserve if a dog
         * either is close already or is closing on the handler. */
        private boolean closing(Wolf dog, Player player, Location center, long now) {
            final long window = WINDOW;
            double d = dog.getLocation().distance(center);
            UUID id = dog.getUniqueId();
            View prev = latest.put(id, new View(now, d));
            long age = prev == null ? 0 : now - prev.time;
            double gain = age < 1 || age > 8 ? 0
                    : Math.clamp((prev.gap - d) * 4 / age, -1.25, 1.25);
            long rest = Math.max(bitten.getOrDefault(id, -1000L)+18-now,
                    player.getNoDamageTicks()-player.getMaximumNoDamageTicks()/2);
            return rest <= window && (d <= 2.30 || d <= 4.00 && d - .85*gain <= 2.70);
        }'''.replace('WINDOW',str(horizon)))
    code=once(code,'            jobs.clear();', '''            jobs.clear();
            latest.values().removeIf(x -> now-x.time > 8);
            bitten.values().removeIf(t -> now-t > 18);''')
    code=once(code,' && assault(owner, foe, dog)) threats.add(dog);',r'''
                        && assault(owner, foe, dog) && closing(dog, owner, center, now)) threats.add(dog);''')
    return name,pattern,code

def configure():
    OPS['notice']=('PackRelations',r'        boolean handler = direct && event\.getEntity\(\) instanceof Player && attacker instanceof Wolf;',r'''        if (direct && player != null && attacker instanceof Wolf dog && app.cfg.ward
                && app.cfg.wardCooperation && app.cfg.squads && app.cfg.concert)
            Pack.role(player, victimOwner).advance.notice(dog, app.time);
\g<0>''')
    for variant,horizon in [('cue4',4),('cue12',12)]:
        OPS[variant]=source(horizon)
        COMBOS[variant]=[variant,'notice','role','prepare','stand']

if __name__=='__main__':
    p=ArgumentParser(description=__doc__)
    p.add_argument('variant',choices=['cue4','cue12'])
    p.add_argument('output',type=Path)
    p.add_argument('--source',type=Path,default=ROOT)
    p.add_argument('--builder',type=Path,default=ROOT)
    a=p.parse_args()
    configure()
    build_control(a.source.resolve(),a.builder.resolve(),a.variant,a.output)
    ref=HERE/'movement.sha256'
    if ref.exists():
        hashes={k:d for d,k in (row.split()for row in ref.read_text().splitlines())}
        assert sha256(a.output.read_bytes()).hexdigest()==hashes[a.variant]
