"""Build movement-only retreat controls in a fresh output directory."""
from pathlib import Path
import argparse,hashlib,sys
HERE=Path(__file__).resolve().parent
sys.path.insert(0,str(HERE.parent/'pvp'))
from controls import OPS,COMBOS,build_control,ROOT

# Assess a counterattack on the visible fighters alone. Only when that group
# is strong enough may healthy companions join it on the trip home. They
# still have to reacquire their attacker. No target/damage permission changes.
OPS['gather']=('Exile',r'            var able = grown.stream\(\)',r'            var present = grown.stream()')
OPS['sight']=('Exile',r'\s+&& m\.wolf\.hasLineOfSight\(p\)\)\s*\.toList\(\);',r''')
                               .toList();
            var able = present.stream().filter(m -> m.wolf.hasLineOfSight(p)).toList();''')
OPS['rendezvous']=('Exile',r'            this.home\(band, able\);\s*int left = \(int\) able.stream\(\)',r'''            // One hop to a visible scout of the same band. The scout
            // has already seen a verified attacker and passed the cost test.
            var group = new ArrayList<>(able);
            if (able.contains(scout) && !PursuitPolicy.ranged(p, scout)) {
                Location signal = scout.wolf.getLocation();
                for (Companion m : present) {
                    if (group.contains(m) || !m.ownerId.equals(scout.ownerId)
                            || m.wolf.getHealth() < .65 * m.maxHP()
                            || m.wolf.isInWater() || !m.wolf.isOnGround() || m.motion.airborne()
                            || m.wolf.getLocation().distanceSquared(signal) > 12 * 12
                            || !m.wolf.hasLineOfSight(scout.wolf) || this.near(m, 32) != p) continue;
                    group.add(m);
                }
            }
            this.home(band, group);
            int left = (int) group.stream()''')
OPS['spacing']=('Exile',r'    Player pursuer\(Companion c\) \{',r'''    private static double margin(Companion c, Player p) {
        if (c.wolf.getHealth() < .75 * c.maxHP() || c.wolf.isInWater()
                || c.wolf.getFireTicks() > 0 || c.wolf.isInLava() || !c.wolf.isOnGround()) return 9.5;
        var weapon = p.getInventory().getItemInMainHand().getType();
        if (weapon.name().endsWith("_SPEAR") || weapon == org.bukkit.Material.MACE) return 9.5;
        return 6.75;
    }

\g<0>''')
OPS['stop']=('Exile',r'> 9\.5 \* 9\.5\)',r'> Math.pow(margin(c, p), 2))')
OPS['watch']=('Exile',r'e\.listening\(now\) && c\.wolf\.getLocation\(\)\.distanceSquared\(foe.getLocation\(\)\) >= 81',r'e.listening(now) && c.wolf.getLocation().distanceSquared(foe.getLocation()) >= Math.pow(margin(c, foe)-.5, 2)')

COMBOS['signal']=['gather','sight','rendezvous']
COMBOS['spacing']=['spacing','stop','watch']
COMBOS['rally']=COMBOS['signal']+COMBOS['spacing']
EXPERIMENTS=('signal','spacing','rally')

if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('mode',choices=EXPERIMENTS)
    p.add_argument('output',type=Path)
    p.add_argument('--source',type=Path,default=ROOT)
    p.add_argument('--builder',type=Path,default=ROOT)
    a=p.parse_args()
    build_control(a.source.resolve(),a.builder.resolve(),a.mode,a.output)
    hashes={m:h for h,m in (line.split()for line in (HERE/'rally.sha256').read_text().splitlines())}
    assert hashlib.sha256(a.output.read_bytes()).hexdigest()==hashes[a.mode]
