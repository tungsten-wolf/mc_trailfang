"""Build individual changes to the small guard screen for controlled Paper trials."""
import argparse
from hashlib import sha256
from pathlib import Path
from controls import OPS,COMBOS,build_control,ROOT

HERE=Path(__file__).resolve().parent

# Keep the decision separate from attack selection and from hazard avoidance.
# "local" is the no-handoff/no-bank reference, not proposed production logic.
OPS['smallPost']=('Pack',r'  final Rotation rotation=new Rotation\(\);',r'''\g<0>
  private UUID point;
  private long reviewed = -1;
  /** Only for an exposed handler near this particular opponent. Choose one
   * companion from this tick's census before any swap can vacate the lane. */
  boolean screen(Companion c, Player p, Location foe, long now) {
   if (checked != now || count < 1 || count > 4 || c.sitHome == null
       || !c.app.cfg.ward || !c.app.cfg.squads || !c.app.cfg.concert) return false;
   if (reviewed == now) return c.wolf.getUniqueId().equals(point);
   reviewed = now;
   UUID old = point;
   point = null;
   Player owner = c.owner();
   if (owner == null || !owner.isOnline() || owner.isDead() || owner.getWorld() != foe.getWorld()
       || !owner.canSee(p) || owner.isAlliedTo(p)) return false;
   Location home = owner.getLocation();
   double gap = home.distanceSquared(foe);
   if (gap > 81 || Math.abs(foe.getY() - home.getY()) > 2.6) return false;
   boolean hurt = owner.getHealth() + owner.getAbsorptionAmount() <= 8.0;
   if (gap > (hurt ? 49 : 25) && !Rotation.approaching(this, home, foe)
       && now - state(c).enemy(p.getUniqueId()).ownerHit > 24) return false;
   double best = Double.MAX_VALUE;
   for (var m : positions) {
    Companion mate = c.app.pets.get(m.id());
    Location a = m.at();
    if (mate == null || mate.sitHome == null || mate.wolf.getTarget() != p
        || mate.restricted || mate.retreating || mate.returningHome || mate.exile != null
        || mate.wolf.isLeashed() || mate.escape != null || !mate.canFight() || !mate.free()
        || a.getWorld() != foe.getWorld() || Math.abs(a.getY() - foe.getY()) > 1.25
        || a.distanceSquared(foe) > 81 || !mate.wolf.hasLineOfSight(p)) continue;
    double d = a.distance(foe), hp = mate.wolf.getHealth() / mate.maxHP();
    double delay = Math.max(0, mate.nextAttack - now);
    double cost = Math.max(Math.max(0, d - 1.75) * (mate.wolf.isInWater() ? 1.48 : 1), .245 * delay)
       + 4 * Math.max(0, .62 - hp) - 1.3 * Ward.push(a, foe, home)
       - (m.id().equals(old) ? 1 : 0);
    if (cost < best) {
     point = m.id();
     best = cost;
    }
   }
   return c.wolf.getUniqueId().equals(point);
  }''')
OPS['leader']=('Pack',r'  if\(!urgent && hazard==null && !bow && visible && s\.handoff\.leave\(',r'''  boolean stay=hazard==null && !urgent && !bow && visible && role.screen(c,p,center,t);
  if(!urgent && !stay && hazard==null && !bow && visible && s.handoff.leave(''')
OPS['local']=('Pack',r'  if\(!urgent && hazard==null && !bow && visible && s\.handoff\.leave\(',r'''  boolean stay=role.count<=4 && c.sitHome!=null && owner!=null && !owner.isDead()
      && owner.getWorld()==center.getWorld() && owner.getLocation().distanceSquared(center)<100;
  if(!urgent && !stay && hazard==null && !bow && visible && s.handoff.leave(''')
OPS['lowerPass']=('Pack',r'&& s\.lower\.advance\(',r'&& !stay \g<0>')
OPS['pass']=('Pack',r'&& s\.spill\.move\(',r'&& !stay \g<0>')
OPS['crossNow']=('Spill',r'        if \(commit\(c, role, p, a, b, t, d\)\) \{',r'''        boolean ready = t + 9 >= c.nextAttack && p.getNoDamageTicks() <= 16
                && (w.getHealth() >= .36 * c.maxHP() || p.getAttackCooldown() < .45)
                && role.screen(c, p, b, t);
        if (ready || commit(c, role, p, a, b, t, d)) {''')

COMBOS['pin']=['smallPost','leader']
COMBOS['pine']=[*COMBOS['pin'],'lowerPass','pass']
COMBOS['ford']=[*COMBOS['pin'],'crossNow']
COMBOS['local']=['local','lowerPass','pass']
# A single guard stepping in from far away may get to the raider after the
# second swing. Compare two ready guards to all healthy ones, restricted to a
# short window near a vulnerable handler. Do not change vanilla hit detection.
OPS['rushWindow']=('Pack',r'  final Rotation rotation=new Rotation\(\);',r'''\g<0>
  private long dangerThrough=-1, windowCheck=-1;
  private UUID firstGuard, secondGuard;
  boolean crossing(Companion c, Player p, Location foe, long now, boolean all) {
   if(checked!=now || count<1 || count>4 || c.sitHome==null || !c.app.cfg.squads
      || !c.app.cfg.ward || !c.app.cfg.concert || !c.app.cfg.guardSkirmish
      || c.ownerSneaking() || !Concert.blade(p)) return false;
   if(windowCheck!=now) {
    windowCheck=now;
    UUID oldFirst=firstGuard, oldSecond=secondGuard;
    firstGuard=secondGuard=null;
    Player owner=c.owner();
    if(owner==null || !owner.isOnline() || owner.isDead() || owner.getWorld()!=foe.getWorld()
        || !owner.canSee(p) || owner.isAlliedTo(p)) return false;
    Location h=owner.getLocation();
    double gap=h.distanceSquared(foe);
    if(gap>90 || Math.abs(h.getY()-foe.getY())>2.4) return false;
    double hp=owner.getHealth()+owner.getAbsorptionAmount();
    double cost=Might.Foe.of(owner,hp).bitten(Might.held(p).raw());
    boolean two=hp<=2.15*cost;
    boolean moving=Rotation.approaching(this,h,foe);
    if(gap<16 || gap<37 && moving || two && (gap<36 || gap<74 && moving
         || gap<57 && now-state(c).enemy(p.getUniqueId()).ownerHit<=75)) dangerThrough=now+14;
    if(dangerThrough<now) return false;
    double first=Double.POSITIVE_INFINITY, second=first;
    for(var m:positions){
     Companion a=c.app.pets.get(m.id());
     if(a==null || a.sitHome==null || a.wolf.getTarget()!=p || a.restricted
        || a.retreating || a.returningHome || a.exile!=null || a.escape!=null || a.wolf.isLeashed()
        || !a.canFight() || !a.free() || m.at().getWorld()!=foe.getWorld()
        || Math.abs(m.at().getY()-foe.getY())>1.42 || !a.wolf.hasLineOfSight(p))continue;
     double health=a.wolf.getHealth()/a.maxHP(), d=m.at().distance(foe);
     if(d>9 || health<.3 && (gap>18 || d>2.6 || a.nextAttack>now+3))continue;
     double approach=Math.max(0,d-1.8)*(a.wolf.isInWater()?5.6:3.8);
     double delay=Math.max(approach,a.nextAttack-now);
     double score=delay+9*Math.max(0,.66-health)-4*Ward.push(m.at(),foe,h)
          -(m.id().equals(oldFirst)||m.id().equals(oldSecond)?2.4:0);
     if(score<first){
      second=first;secondGuard=firstGuard;
      first=score;firstGuard=m.id();
     }else if(score<second){second=score;secondGuard=m.id();}
    }
   }
   if(firstGuard==null)return false;
   UUID id=c.wolf.getUniqueId();
   return id.equals(firstGuard)||id.equals(secondGuard)||all && c.wolf.getHealth()>.45*c.maxHP();
  }''')
def intercept(whole,leave):
    return ('Pack',r'  if\(!urgent && hazard==null && !bow && visible && s\.handoff\.leave\(',
        '  boolean stay=!urgent && hazard==null && !bow && visible && role.crossing(c,p,center,t,'
        +('true'if whole else 'false')+');\n'
        +'  if(!urgent && '+(''if leave else '!stay && ')+'hazard==null && !bow && visible && s.handoff.leave(')
OPS['twoWater']=intercept(False,True)
OPS['twoCross']=intercept(False,False)
OPS['allCross']=intercept(True,False)
COMBOS['bend']=['rushWindow','twoWater','pass']
COMBOS['brace']=['rushWindow','twoCross','lowerPass','pass']
COMBOS['drive']=['rushWindow','allCross','lowerPass','pass']
KINDS=('pin','pine','ford','local','bend','brace','drive')

def recorded():
    return {v:h for h,v in (line.split() for line in (HERE/'shielding.sha256').read_text().splitlines())}

if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('mode',choices=KINDS)
    p.add_argument('output',type=Path)
    p.add_argument('--source',type=Path,default=ROOT)
    p.add_argument('--builder',type=Path,default=ROOT)
    a=p.parse_args()
    build_control(a.source.resolve(),a.builder.resolve(),a.mode,a.output)
    assert sha256(a.output.read_bytes()).hexdigest()==recorded()[a.mode]
