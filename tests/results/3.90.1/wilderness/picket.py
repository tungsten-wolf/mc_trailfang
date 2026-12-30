"""Movement trials against a crowd chasing the less protected handler.
Build a temporary JAR and preserve the production damage and permission checks.
"""
from argparse import ArgumentParser
from hashlib import sha256
from pathlib import Path
import sys
HERE=Path(__file__).resolve().parent
sys.path.insert(0,str(HERE.parent/'pvp'))
from controls import OPS,COMBOS,build_control,ROOT

LABELS=('lineguard','staymark','closeguard')

def configure():
    def edit(x,a,b):
        if x.count(a)!=1:raise ValueError(a)
        return x.replace(a,b)

    OPS['lessProtected']=('PackRelations',r'    static Wolf threat\(Companion c, Player foe, long now\) \{',r'''    // Estimate how many ordinary wolf bites remain for each player.
    // Use actual health, absorption and effective equipment. No fixed tiers.
    private static boolean exposed(Player owner, Player foe) {
        if (owner==null || owner.isDead() || !owner.isOnline() || foe==null || foe.isDead()
                || owner.getWorld()!=foe.getWorld() || !owner.canSee(foe)) return false;
        double a=owner.getHealth()+owner.getAbsorptionAmount();
        double b=foe.getHealth()+foe.getAbsorptionAmount();
        double our=a/Might.Foe.of(owner,a).bitten(4);
        double their=b/Might.Foe.of(foe,b).bitten(4);
        return our<=their*.82 && b>4.0;
    }

\g<0>''')
    name,pattern,code=OPS['anticipate']
    code=edit(code,'        private long review;',r'''        private long review;
        private final Map<UUID, UUID> last=new java.util.HashMap<>();''')
    code=edit(code,'            jobs.clear();',r'''            last.clear();
            last.putAll(jobs);
            jobs.clear();''')
    code=edit(code,'            Location center = owner.getLocation();',r'''            if (!exposed(owner,foe)) return;
            Location center = owner.getLocation();''')
    code=edit(code,'            if (threats.isEmpty()) return;',r'''            if (threats.size()<2) return;''')
    code=edit(code,'post.size() >= 10 ? 3 : post.size() >= 6 ? 2 : 1','Math.min(5, post.size()/2)')
    code=edit(code,'                        if (cost<best)',r'''                        // Reward guards already across the line of approach.
                        double rim=w.getLocation().distance(center);
                        if (rim+.3<a.distance(center)) cost-=1;
                        if (danger.getUniqueId().equals(last.get(w.getUniqueId()))) cost-=1.35;
                        if (cost<best)''')
    OPS['wallPlan']=(name,pattern,code)
    OPS['lookFirst']=('PackCover',r'        Wolf rival = PackRelations\.threat\(c, foe, now\);',r'''\g<0>
        boolean advanced=rival==null;
        if (advanced) rival=Pack.role(foe,c.ownerId).advance.pick(c,foe,now);''')
    OPS['farStep']=('PackCover',r'        Location to = Cling\.way\(c, s, foe, here, q, now\);',r'''        if (advanced) {
            // Meet the incoming wolf on the outside, before it reaches bite
            // range. Give up when late, and never cut through the handler.
            if (d<1.65) return false;
            double dist=Math.min(2.08,d-.41);
            double comp=side<0?-.13:.13;
            double qx=(-x*dist-z*comp)/d,qz=(-z*dist+x*comp)/d;
            if ((here.getX()-home.getX())*qx+(here.getZ()-home.getZ())*qz<-.2) return false;
            q=home.clone().add(qx,0,qz);
            q.setY(here.getY());
        }
\g<0>''')
    OPS['keepOrder']=('PackRelations',r'            if \(!handler && prior != null && prior\.intercepting\(app\.time\)\) continue;',r'''\g<0>
            // Keep a still-valid cover assignment through an overlapping
            // second hit. Do not renew the timer or rearm a spent response.
            if (assist && prior!=null && prior.intercepting(app.time)
                    && prior.end - RESPONSE_TICKS + 18 > app.time && prior.owner.equals(id)
                    && !prior.pet.equals(attacker.getUniqueId()) && pet.sitHome!=null
                    && exposed(pet.owner(),player)
                    && Bukkit.getEntity(prior.pet) instanceof Wolf old && opponent(pet,old)
                    && old.getTarget()==event.getEntity() && pet.wolf.hasLineOfSight(old)
                    && old.getLocation().distanceSquared(event.getEntity().getLocation())<16
                    && old.getLocation().distanceSquared(pet.wolf.getLocation())<20.25) continue;''')
    OPS['wideCover']=('PackRelations',r'        int n = witnesses\.size\(\) >= 7 \? 2 : 1;',r'''\g<0>
        if (witnesses.size()>=5 && exposed(witnesses.getFirst().owner(),foe))
            n=Math.min(4,(witnesses.size()+1)/3);''')
    OPS['labelStep']=('Motive',r'PACK_SWAP, PET_SCREEN,',r'\g<0> TRIAL_LINE,')
    OPS['markStep']=('PackCover',r'return s\.motive\.set\(Motive\.Why\.PET_SCREEN, now\);',
                     r'return s.motive.set(advanced?Motive.Why.TRIAL_LINE:Motive.Why.PET_SCREEN, now);')
    line=['wallPlan','role','prepare','lookFirst','farStep','labelStep','markStep']
    hold=['keepOrder','wideCover']
    COMBOS['lineguard']=['lessProtected',*line]
    COMBOS['staymark']=['lessProtected',*hold]
    COMBOS['closeguard']=['lessProtected',*line,*hold]

if __name__=='__main__':
    parser=ArgumentParser(description=__doc__)
    parser.add_argument('variant',choices=LABELS)
    parser.add_argument('output',type=Path)
    parser.add_argument('--source',type=Path,default=ROOT)
    parser.add_argument('--builder',type=Path,default=ROOT)
    cfg=parser.parse_args()
    configure()
    build_control(cfg.source.resolve(),cfg.builder.resolve(),cfg.variant,cfg.output)
    stamp=HERE/'picket.sha256'
    if stamp.is_file():
        mapping={k:v for v,k in (line.split()for line in stamp.read_text(encoding='ascii').splitlines())}
        assert sha256(cfg.output.read_bytes()).hexdigest()==mapping[cfg.variant]
