"""Disposable comparisons for a guard stuck in water placed by a swordsman."""
from __future__ import annotations

from argparse import ArgumentParser
from hashlib import sha256
from pathlib import Path
from tempfile import TemporaryDirectory
import os
import sys

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
METHOD = r"""    // Experimental builds only. After a visible bucket placement the pack
    // has the same physical limits and path checks as a normal Spill step.
    private long sidestepUntil = -1, retryShift = -1, observedAt = -100;
    private double oldDistance;
    private Location escape, faucet;
    private static final boolean SWAP_FRONT = @front@;

    boolean shift(Companion c, Pack.State s, Pack.Role role, Player p, Location a, Location b, Pathfinder nav,
            long t, double d, double bite) {
        var w = c.wolf;
        if (!c.app.cfg.squads || !c.app.cfg.concert || !c.app.cfg.guardSkirmish || c.sitHome == null
                || role.count < 5 || !w.isInWater() || d <= bite + .22 || d > 5.65
                || t - s.wetSince < 6 || Math.abs(a.getY() - b.getY()) > 1.32
                || w.isLeashed() || w.isUnderWater() || w.getRemainingAir() < 160
                || w.getFireTicks() > 0 || w.isInLava() || c.motion.airborne() || c.app.cfg.swimSpeed <= 0
                || c.restricted || c.returningHome || c.retreating || c.exile != null || c.ownerSneaking()
                || c.diving.active || c.reflex.leads(t) || !Concert.blade(p) || p.getHealth()+p.getAbsorptionAmount() < 7
                || Puddle.deep(w) || Puddle.deep(p) || !Stride.inside(c,p,a)) return false;

        var pour = c.app.hazards.recentWater(p.getUniqueId(), t);
        if (pour == null || a.getWorld() != pour.at().getWorld() || a.distanceSquared(pour.at()) > 100
                || Math.abs(a.getY()-pour.at().getY()) > 2 || !water(pour.at())) return false;
        var h = s.enemy(p.getUniqueId());
        Player owner = c.owner();
        if (owner != null && !owner.isDead() && owner.getWorld() == a.getWorld()) {
            Location home = owner.getLocation();
            double gap = home.distanceSquared(b);
            if (gap < 16 || gap < 37 && (t - h.ownerHit < 28 || Rotation.approaching(role,home,b))) return false;
        }

        if (escape != null && t <= sidestepUntil && pour.at().equals(faucet)
                && a.distanceSquared(escape) > .16 && escape.distanceSquared(b) > d*d+.22
                && step(c,s,p,a,escape,nav,true)) return true;
        escape = null;
        if (d > 3.94 || t < retryShift || SWAP_FRONT && t < role.relieveAfter) return false;
        long delta = t - observedAt;
        if (delta > 6) {
            observedAt = t;
            oldDistance = d;
            return false;
        }
        if (delta < 3) return false;
        double gain = (oldDistance - d)/delta;
        observedAt = t;
        oldDistance = d;
        if (gain > .072 || h.direct < t - 8 && w.getVelocity().setY(0).lengthSquared() > .012) return false;

        // Assign only on a current visible teammate, not just a stale pack count.
        int ahead = 0, backup = 0;
        for (var m : Squad.of(c).members) {
            if (m == c || m.wolf.getTarget() != p || m.wolf.getWorld() != a.getWorld()
                    || m.retreating || m.restricted || m.sitHome == null || m.wolf.isLeashed()
                    || !m.canFight() || Pack.state(m).spill.sidestepUntil >= t) continue;
            Location other = m.wolf.getLocation();
            double r = other.distanceSquared(b);
            if (r > 18 || Math.abs(other.getY()-b.getY()) > 1.32 || !m.wolf.hasLineOfSight(p)) continue;
            if (r < d*d - .03 || Math.abs(r - d*d) <= .03 && m.wolf.getEntityId() < w.getEntityId()) ahead++;
            if (m.nextAttack <= t+8 && m.wolf.getHealth() > .31*m.maxHP()) backup++;
        }
        if (backup < 1 || SWAP_FRONT != (ahead < 2)) return false;

        // Prefer a dry, unoccupied point, or work with the stream towards its edge.
        double dx = a.getX()-b.getX(), dz = a.getZ()-b.getZ();
        double len = Math.hypot(dx,dz);
        if (len < .25) return false;
        double best = -1.0e6;
        Location dst = null;
        int side = s.side < 0 ? -1 : 1;
        for (int j=0; j<7; j++) {
            double angle = Math.PI/6 * ((j+1)/2) * (j%2==0 ? 1 : -1) * side;
            double x = (Math.cos(angle)*dx - Math.sin(angle)*dz) / len;
            double z = (Math.cos(angle)*dz + Math.sin(angle)*dx) / len;
            Location q = a.clone().add(x*1.92,0,z*1.92);
            if (!Traversal.loaded(q) || !Stride.inside(c,p,q)) continue;
            double away = q.distance(b), outer = radius(q,pour.at()) - radius(a,pour.at());
            if (away < d+.28 || away < 3.35) continue;
            boolean dry = !water(q);
            if (dry ? !Landing.safeStep(q) || NarrowLane.unsafe(c,q) : outer < .4) continue;
            double score = (dry ? 5.5 : 0) + outer - Math.abs(away-4.12) + .5*Math.abs(Math.sin(angle));
            for (var m : role.positions) if (!m.id().equals(w.getUniqueId())) {
                score -= Math.max(0,1.8-m.at().distanceSquared(q));
            }
            if (score > best && Bank.flooded(c,p,a,q)) {
                dst = q;
                best = score;
            }
        }
        if (dst == null || !step(c,s,p,a,dst,nav,true)) return false;
        escape = dst;
        faucet = pour.at();
        way = null;
        sidestepUntil = t+12;
        retryShift = t+29;
        if (SWAP_FRONT) role.relieveAfter = t+14;
        return true;
    }
"""
ARMS = ('reserve','relay')


def change(file, src, dst):
    text = file.read_text(encoding='utf-8')
    assert text.count(src) == 1, (file, src)
    file.write_text(text.replace(src, dst), encoding='utf-8', newline='\n')


def build_arm(arm, dest, source):
    assert arm in ARMS and not dest.exists()
    sys.path.insert(0, str(source / 'scripts'))
    import build
    dest.parent.mkdir(parents=True, exist_ok=True)
    if '3.91.0' not in (source/'src/main/resources/paper-plugin.yml').read_text(encoding='utf-8'):
        raise ValueError('Use the 3.91.0 sources')
    with TemporaryDirectory(dir=dest.parent) as raw:
        tmp = Path(raw).resolve()
        build.BUILD_DIR = tmp
        build.CLASSES_DIR = tmp/'classes'
        src = build.SRC_DIR/'dev/trailfang'
        for name in ('Pack.java','Spill.java','Motive.java'):
            (tmp/name).write_bytes((src/name).read_bytes())
        change(tmp/'Motive.java', 'FRONT, GRACE, ANGLE', 'FRONT, GRACE, ANGLE, STREAM_SHIFT')
        change(tmp/'Pack.java', ' static class Role {', ' static class Role {\n  long relieveAfter=-1;')
        move = '  if(!urgent && hazard==null && !bow && visible && d>bite && s.lower.advance'
        change(tmp/'Pack.java', move,
            '  if(!urgent && !atOwner && hazard==null && !bow && visible && d>bite\n'
            '      && s.spill.shift(c,s,role,p,here,center,pf,t,d,bite))return s.motive.set(Motive.Why.STREAM_SHIFT,t);\n'+move)
        method = METHOD.replace('@front@', str(arm=='relay').lower())
        change(tmp/'Spill.java','    void clear() {',method+'\n    void clear() {\n'
               '        sidestepUntil = retryShift = -1; observedAt = -100; escape = faucet = null;')
        paths = [tmp/f.name if (tmp/f.name).is_file() else f for f in sorted(build.SRC_DIR.rglob('*.java'))]
        assert len(paths)==len(set(paths)) and sum(f.parent==tmp for f in paths)==3
        build.run_javac(paths,os.pathsep.join(str(f) for f in sorted(build.DEPS_DIR.glob('*.jar'))))
        build.package_jar(dest)
    digest=sha256(dest.read_bytes()).hexdigest()
    stamp=HERE/'flow.sha256'
    if stamp.exists():
        assert stamp.read_text(encoding='ascii').splitlines().count(f'{digest}  {arm}')==1
    print(digest,'',arm)


if __name__=='__main__':
    if not __debug__: raise RuntimeError('Keep assertions enabled')
    cli=ArgumentParser(description=__doc__)
    cli.add_argument('variant',choices=ARMS)
    cli.add_argument('output',type=Path)
    cli.add_argument('--source',type=Path,default=ROOT)
    args=cli.parse_args()
    build_arm(args.variant,args.output.resolve(),args.source.resolve())
