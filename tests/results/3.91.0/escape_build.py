"""Disposable comparisons for surviving a swordsman who runs down a retreating guard."""
from __future__ import annotations

from argparse import ArgumentParser
from hashlib import sha256
from pathlib import Path
from tempfile import TemporaryDirectory
import os
import sys

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
SAMPLE = r"""    private int watched = -1;
    private double lastX, lastZ;
    private long sampleAt = -100, closeUntil = -100;

    // Estimate only the pursuer's component of approach. A running guard
    // should not make a stationary player appear to be charging it.
    boolean closing(org.bukkit.entity.Player p, Location here, long now) {
        Location at = p.getLocation();
        long age = now - sampleAt;
        if (p.getEntityId() != watched || age > 8 || age < 0) {
            watched = p.getEntityId();
            closeUntil = -100;
        } else if (age == 0) return now <= closeUntil;
        else {
            double dx = here.getX() - at.getX(), dz = here.getZ() - at.getZ();
            double sx = at.getX() - lastX, sz = at.getZ() - lastZ;
            if (Math.hypot(sx, sz) < .8 * age && sx * dx + sz * dz > .08 * age * Math.hypot(dx, dz))
                closeUntil = now + 10;
        }
        sampleAt = now;
        lastX = at.getX();
        lastZ = at.getZ();
        return now <= closeUntil;
    }
"""

BRACE = r"""    private long nextStep;
    // Never cancel the knockback or aim for a platform across open air.
    // In the hurt window try a short continuation over a walkable floor
    // before accepting the general route back towards a distant refuge.
    private boolean onward(Companion c, Player p, Location at, Pathfinder nav, long now) {
        var w = c.wolf;
        if (now < nextStep || w.getNoDamageTicks() <= 0 || w.getFallDistance() > 1.25
                || Math.abs(at.getY() - p.getY()) > 2.5 || at.distanceSquared(p.getLocation()) > 36) return false;
        nextStep = now + 1;
        Location floor = w.isOnGround() ? at : Traversal.surface(c, at, .03, 1.4);
        if (floor == null || !Landing.safeStep(floor)) return false;
        double x = at.getX() - p.getX(), z = at.getZ() - p.getZ(), d = Math.hypot(x, z);
        if (d < .1) return false;
        x /= d;
        z /= d;
        boolean cramped = NarrowLane.unsafe(c, floor);
        double flip = x * dz - z * dx < 0 ? -1 : 1;
        for (int turn : new int[]{0, 1, -1, 2, -2}) {
            double theta = flip * Math.PI * turn / 6;
            double ux = x * Math.cos(theta) - z * Math.sin(theta);
            double uz = x * Math.sin(theta) + z * Math.cos(theta);
            Location away = floor.clone().add(ux * 1.8, 0, uz * 1.8);
            if (!safe(c, floor, away) || !Landing.safeStep(away) || !cramped && NarrowLane.unsafe(c, away)
                    || !w.isOnGround() && (Traversal.clips(at, away, w.getWidth() * .5, w.getHeight())
                    || !c.motion.safeCombatPath(at, away)) || !Precision.steer(w, away, Pace.WALK)) continue;
            if (nav.hasPath()) nav.stopPathfinding();
            dx = ux;
            dz = uz;
            goal = away;
            next = now + 3;
            sent = now;
            return true;
        }
        return false;
    }
"""
ARMS = ('signal','brace','both')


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
        for name in ('Errand.java','Exile.java','FlightPath.java'):
            (tmp/name).write_bytes((src/name).read_bytes())
        if arm in ('signal','both'):
            change(tmp/'Errand.java', '    private FlightPath escape;', SAMPLE+'\n    private FlightPath escape;')
            change(tmp/'Exile.java','        return watchRange(w.getHealth()',
                    '        if (c.errand != null && c.errand.closing(p, w.getLocation(), c.app.time)) return 9.5;\n'
                    '        return watchRange(w.getHealth()')
        if arm in ('brace','both'):
            path = tmp/'FlightPath.java'
            change(path, '    private Location goal;', BRACE+'\n    private Location goal;')
            change(path, '|| w.isInLava() || !w.isOnGround()', '|| w.isInLava()')
            change(path, '        if (now < next && goal',
                   '        if (!w.isOnGround()) return onward(c, p, at, nav, now);\n'
                   '        if (now < next && goal')
            change(path, 'if (goal == null || !steer(c, at, goal, nav)) return false;',
                   'if (goal == null || !steer(c, at, goal, nav)) return onward(c, p, at, nav, now);')
        paths = [tmp/f.name if (tmp/f.name).is_file() else f for f in sorted(build.SRC_DIR.rglob('*.java'))]
        assert len(paths)==len(set(paths)) and sum(f.parent==tmp for f in paths)==3
        build.run_javac(paths,os.pathsep.join(str(f) for f in sorted(build.DEPS_DIR.glob('*.jar'))))
        build.package_jar(dest)
    digest=sha256(dest.read_bytes()).hexdigest()
    stamp=HERE/'escape.sha256'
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
