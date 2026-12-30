"""Produce a controlled Paper test JAR in a new file. Never alter a release or working source."""
from hashlib import sha256
from pathlib import Path
import argparse, re, shutil, sys, tempfile

ROOT=Path(__file__).resolve().parents[4]

# Single entry points. Turning off the assignment removes both the dry
# rotation and its role hints at the water. Turning off the water movement
# retains those dry assignments. No switches change reach or collision.
OPS={
    'anticipate':('PackRelations',r'    static Wolf threat\(Companion c, Player foe, long now\) \{',r'''    /**
     * Movement only. React to a visible, committed threat before the next
     * bite. This cache never writes fights, orders an attack or grants any
     * damage permissions. Use only the role's existing roster.
     */
    static final class Advance {
        private long review;
        private final Map<UUID, UUID> jobs = new java.util.HashMap<>();

        private static boolean assault(Player owner, Player foe, Wolf w) {
            return w.isValid() && !w.isDead() && w.isTamed() && w.getTarget() == owner
                    && foe.getUniqueId().equals(w.getOwnerUniqueId()) && owner.canSee(w)
                    && w.getWorld() == owner.getWorld() && w.getLocation().distanceSquared(owner.getLocation()) < 23.04;
        }

        void plan(List<Companion> group, Player foe, long now) {
            if (now < review) return;
            review = now + 4;
            jobs.clear();
            if (group.size() < 5) return;
            Companion leader = group.getFirst();
            var cfg = leader.app.cfg;
            if (!cfg.squads || !cfg.concert || !cfg.ward || !cfg.wardCooperation) return;
            Player owner = leader.owner();
            if (owner == null || !owner.isOnline() || owner.isDead() || owner.getWorld() != foe.getWorld()
                    || owner.getLocation().distanceSquared(foe.getLocation()) > 196) return;
            Location center = owner.getLocation();
            List<Wolf> threats = new ArrayList<>();
            for (Entity entity : owner.getNearbyEntities(5, 2, 5))
                if (entity instanceof Wolf dog && assault(owner, foe, dog)) threats.add(dog);
            if (threats.isEmpty()) return;
            threats.sort(java.util.Comparator.comparingDouble(w -> w.getLocation().distanceSquared(center)));
            Map<Squad,List<Companion>> groups = new java.util.HashMap<>();
            for (Companion c : group) {
                Wolf w = c.wolf;
                if (c.sitHome == null || w.getTarget() != foe || !ready(c) || !enemy(c, foe)
                        || w.getLocation().distanceSquared(center)>72.25) continue;
                groups.computeIfAbsent(Squad.of(c), k -> new ArrayList<>()).add(c);
            }
            for (List<Companion> post : groups.values()) {
                if (post.size()<4) continue;
                int n = Math.min(threats.size(),post.size() >= 10 ? 3 : post.size() >= 6 ? 2 : 1);
                for (Wolf danger : threats) {
                    if (n==0) break;
                    Location a=danger.getLocation();
                    double best=Double.POSITIVE_INFINITY;
                    Companion picked=null;
                    for (Companion c : post) {
                        Wolf w=c.wolf;
                        if (jobs.containsKey(w.getUniqueId()) || !separate(c, danger, foe.getUniqueId())
                                || !w.hasLineOfSight(danger) || !w.isOnGround() && !w.isInWater() || w.isUnderWater()
                                || w.isInLava() || w.getFireTicks()>0 || w.getHealth()<.28*c.maxHP()
                                || w.getLocation().distanceSquared(a)>38.44) continue;
                        boolean holds = Tactics.touches(w, foe) && !CombatRules.waitHit(c, foe);
                        var hit=fights.get(c);
                        if (hit!=null && hit.intercepting(now) && !hit.pet.equals(danger.getUniqueId())) continue;
                        double cost=w.getLocation().distance(a) + (holds ? 2.8 : 0)
                                + Math.max(0, c.nextAttack-now)*.1 + (w.isInWater()?.8:0);
                        if (cost<best) { best=cost; picked=c; }
                    }
                    if (picked!=null) {
                        jobs.put(picked.wolf.getUniqueId(),danger.getUniqueId());
                        n--;
                    }
                }
            }
        }

        Wolf pick(Companion c, Player foe, long now) {
            UUID id=jobs.get(c.wolf.getUniqueId());
            if (id==null || now>=review || !ready(c) || !enemy(c,foe)) return null;
            Player owner=c.owner();
            return owner!=null && Bukkit.getEntity(id) instanceof Wolf dog && assault(owner,foe,dog)
                    && separate(c,dog,foe.getUniqueId()) && c.wolf.hasLineOfSight(dog) ? dog : null;
        }
    }

\g<0>'''),
    'role':('Pack',r'final Rotation rotation=new Rotation\(\);',r'''\g<0>
  final PackRelations.Advance advance=new PackRelations.Advance();'''),
    'prepare':('Pack',r'rotation\.plan\(group,this,p,center,front,t\);',r'''\g<0>
   advance.plan(group,p,t);'''),
    'stand':('PackCover',r'Wolf rival = PackRelations\.threat\(c, foe, now\);',r'''\g<0>
        if (rival == null) rival = Pack.role(foe,c.ownerId).advance.pick(c,foe,now);'''),
    # Alternative orders under test only. Never remove a protection for a
    # nearby nonparticipant. Retain only a still-valid, unspent response.
    'focus':('PackRelations',r'(?m)^            fights\.put\(pet, new Hit\(attacker\.getUniqueId\(\), id, this\.app\.time \+ RESPONSE_TICKS\)\);',r'''            boolean keepWounded = pet.sitHome != null && prior != null && prior.owner.equals(id)
                && attacker instanceof Wolf next && !prior.pet.equals(next.getUniqueId())
                && Bukkit.getEntity(prior.pet) instanceof Wolf old && opponent(pet, old)
                && old.getHealth() + old.getAbsorptionAmount() + 1 < next.getHealth() + next.getAbsorptionAmount()
                && old.getLocation().distanceSquared(pet.wolf.getLocation()) < 16.0
                && pet.wolf.hasLineOfSight(old);
            if (!keepWounded)
    \g<0>'''),
    # Use the existing screen move against an injured escort that has
    # bitten a dog too, under exactly the same retreat and movement checks.
    'press':('PackRelations',r'boolean assist = handler &&',r'''boolean injured = direct && attacker instanceof Wolf named && event.getEntity() instanceof Wolf
                && named.getHealth() + named.getAbsorptionAmount() <= 32;
        boolean assist = (handler || injured) &&'''),
    'assign':('Pack',r'\brotation\.plan\(group,\s*this,\s*p,\s*center,\s*front,\s*t\);',''),
    'water':('Pack',r's\.spill\.move\(',r'false && \g<0>'),
    'magma':('Pack',r'role\.line\.waitForReturn\(',r'false && \g<0>'),
    'angle':('Ward',r'return frontTurn\(',r'return false && frontTurn('),
    'span':('Rotation',r'Causeway\.find\(target\)','null'),
    'scout':('Exile',r'&& this\.rematch\(wolves,\s*now\)',r'&& false \g<0>'),
    'relay':('Pack',r's\.handoff\.leave\(',r'false && \g<0>'),
    'bank':('Pack',r's\.lower\.advance\(',r'false && \g<0>'),
    'answer':('PackRelations',r'postAttack\(pet,\s*attacker\)',r'false'),
    'cover':('PackRelations',r'if\s*\(assist\)\s*protect\(',r'if (false && assist) protect('),
    'consume':('PackRelations',r'fights\.remove\(pet,\s*hit\);',''),
    'account':('PackRelations',r'if\s*\(direct\s*&&\s*player\s*!=\s*null\s*&&\s*this\.app\.cfg\.guardSkirmish',r'\g<0> && false'),
    'keep':('PackRelations',r'openBite\(pet,\s*rival,\s*hit\.owner\)','false'),
    'early':('Exile',r'boolean chased = ','boolean chased = false && '),
}
COMBOS={'full':(),'single':['assign'],'shore':['water'],'neither':['assign','water'],
        'cross':['magma'],'rear':['angle'],'edge':['span'],'hide':['scout'],'late':['early'],
        'relay':['relay'],'bank':['bank'],'answer':['answer'],'account':['account'],'keep':['keep'],
        'cover':['cover'],'consume':['consume'],
        'focus':['focus'],'press':['press'],'combine':['focus','press'],
        'ahead':['anticipate','role','prepare','stand']}


def build_control(source,builder,mode,output):
    sys.path.insert(0,str(builder/'scripts'))
    import build
    with tempfile.TemporaryDirectory(prefix='guard-control-')as name:
        work=Path(name)
        shutil.copytree(source/'src/main',work/'src/main')
        build.SRC_DIR=work/'src/main/java'
        build.RES_DIR=work/'src/main/resources'
        build.BUILD_DIR=work/'build'
        build.CLASSES_DIR=work/'build/classes'
        build.RELEASES_DIR=work/'jars'
        info=build.RES_DIR/'paper-plugin.yml'
        if "version: '3.90.1'" not in info.read_text(encoding='utf8'):
            raise ValueError("Use the 3.90.1 source tree")
        build.VERSION='3.90.1'
        build.JAR_NAME=f'TrailFang-{build.VERSION}.jar'
        for name in COMBOS[mode]:
            target,pattern,sub=OPS[name]
            path=build.SRC_DIR/f'dev/trailfang/{target}.java'
            data,n=re.subn(pattern,sub,path.read_text(encoding='utf8'))
            if n!=1:raise ValueError(f'{mode} {target} expected 1 change, got {n}')
            path.write_text(data,encoding='utf8',newline='\n')
        if build.main()!=0:raise RuntimeError(mode)
        jar=(build.RELEASES_DIR/build.JAR_NAME).read_bytes()
        fingerprint=sha256(jar).hexdigest()
        recorded=Path(__file__).with_name('controls.sha256')
        if recorded.exists():
            for line in recorded.read_text().splitlines():
                ref,tag=line.split()
                if tag==mode and fingerprint!=ref:raise ValueError((mode,fingerprint,ref))
        output.parent.mkdir(exist_ok=True,parents=True)
        with output.open('xb')as f:f.write(jar)
        print(fingerprint,mode)


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('mode',choices=COMBOS)
    p.add_argument('output',type=Path)
    p.add_argument('--source',type=Path,default=ROOT)
    p.add_argument('--builder',type=Path,default=ROOT)
    a=p.parse_args()
    build_control(a.source.resolve(),a.builder.resolve(),a.mode,a.output)
