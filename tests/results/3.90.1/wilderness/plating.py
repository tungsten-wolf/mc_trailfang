"""Test-only controls for estimating wolf-armor reserves at an unattended post.
The watchstrike variant changes the timing of a confirmed attack.
No alteration to damage, collision, speed or equipment.
"""
from argparse import ArgumentParser
from hashlib import sha256
from pathlib import Path
import sys
HERE=Path(__file__).resolve().parent
sys.path.insert(0,str(HERE.parent/'pvp'))
from controls import OPS,COMBOS,build_control,ROOT

LABELS=('reserve','shelter','combined','watchstrike','dutystrike')
def configure():
    # Might.body already adjusts durability for Unbreaking. Shell equipment
    # absorbs part of the blow and stays on the ordinary decision path.
    OPS['armorReserve']=('Might',r'    static Body body\(Companion c\) \{',r'''    static double reserve(Companion c, Blow hit) {
        if (c.wolf.getEquipment().getItem(EquipmentSlot.BODY).getType() != org.bukkit.Material.WOLF_ARMOR) return 0;
        Body wolf = body(c);
        double damage = wolf.taken(hit);
        return wolf.coat() * damage / Math.ceil(damage);
    }

\g<0>''')
    OPS['reserveExchange']=('Siege',r'        for \(Companion c : group\) health \+= c.wolf.getHealth\(\) \+ c.wolf.getAbsorptionAmount\(\);',r'''\g<0>
        if (guards) {
            Might.Blow hit = Might.held(p);
            for (Companion c : group) health += Might.reserve(c, hit);
        }''')
    OPS['reserveHide']=('Exile',r'            boolean losing = chased && odds > \.33',r'''            double reserve = 0;
            if (chased && odds > .33)
                for (Companion m : grown) reserve += Might.reserve(m, held);
\g<0>''')
    OPS['accountHide']=('Exile',r'\.siege.toll.beingPickedOff\(health,',r'.siege.toll.beingPickedOff(health + reserve,')
    # Vanilla wolf armor can reduce an eight-point sword incident to
    # 5.76 in the event before the coat takes the remaining blow. A
    # guard must actually be the crosshair target, not merely struck by
    # a sweep. Trust, helping, first-blow and temperament still apply.
    OPS['strikeNotice']=('PvpIntent',r'        if \(blow\.armed\(\) && \(!Temperament',r'''        if(owner==null && victim instanceof Wolf sentry && sentry.isSitting()
                && PlatformBridge.orderedToSit(sentry) && sentry.hasAI() && sentry.isAware()
                && !sentry.isLeashed() && !sentry.isInsideVehicle()
                && blow.kind()==Kind.DIRECT && !helper && damage>0 && !blow.armed()
                && e instanceof EntityDamageByEntityEvent direct && direct.getDamager()==other
                && direct.getCause()==DamageCause.ENTITY_ATTACK && direct.getDamage()>=8
                && sentry.getEquipment().getItem(EquipmentSlot.BODY).getType()==org.bukkit.Material.WOLF_ARMOR
                && CombatRules.isMeleeWeapon(other.getInventory().getItemInMainHand().getType())
                && other.hasLineOfSight(sentry) && other.getTargetEntity(5,false)==sentry)
            blow=new Blow(blow.at(),blow.release(),blow.origin(),blow.kind(),blow.damage(),blow.emergency(),true);
\g<0>''')
    COMBOS['watchstrike']=['strikeNotice']
    # On some event orders hurtOnDuty already stood the wolf up.
    # Use the post at exactly that instant, with a tight displacement
    # limit. Keep all weapon, damage, reticle and trust checks identical.
    OPS['firstRise']=('Companion',r'    void hurtOnDuty\(long now\) \{',r'''    boolean justAlertedAtPost(long now) {
        return sitHome!=null && unsteadyUntil==now+20 && !returningHome && !transferring
            && sitHome.getWorld()==wolf.getWorld() && sitHome.distanceSquared(wolf.getLocation())<=.25;
    }

\g<0>''')
    file,pattern,rule=OPS['strikeNotice']
    old='sentry.isSitting()\n                && PlatformBridge.orderedToSit(sentry)'
    assert rule.count(old)==1
    guarded='((sentry.isSitting() && PlatformBridge.orderedToSit(sentry))\n                || app.pet(sentry)!=null && app.pet(sentry).justAlertedAtPost(now))'
    OPS['strikeOnDuty']=(file,pattern,rule.replace(old,guarded))
    COMBOS['dutystrike']=['firstRise','strikeOnDuty']
    COMBOS['reserve']=['armorReserve','reserveExchange']
    COMBOS['shelter']=['armorReserve','reserveHide','accountHide']
    COMBOS['combined']=['armorReserve','reserveExchange','reserveHide','accountHide']

if __name__=='__main__':
    parser=ArgumentParser(description=__doc__)
    parser.add_argument('variant',choices=LABELS)
    parser.add_argument('output',type=Path)
    parser.add_argument('--source',type=Path,default=ROOT)
    parser.add_argument('--builder',type=Path,default=ROOT)
    cfg=parser.parse_args()
    configure()
    build_control(cfg.source.resolve(),cfg.builder.resolve(),cfg.variant,cfg.output)
    stamp=HERE/'plating.sha256'
    if stamp.is_file():
        mapping={k:v for v,k in (line.split()for line in stamp.read_text(encoding='ascii').splitlines())}
        assert sha256(cfg.output.read_bytes()).hexdigest()==mapping[cfg.variant]
