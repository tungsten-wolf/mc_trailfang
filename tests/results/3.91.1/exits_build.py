"""Build exit-choice experiments using the exact 3.91.1 source tree."""
from argparse import ArgumentParser
from hashlib import sha256
import os
from pathlib import Path
import sys
from tempfile import TemporaryDirectory

HERE=Path(__file__).resolve().parent
ROOT=HERE.parents[2]
ARMS=('split','pair','wide','look','both','low','queue','turn')
BEFORE_LOOK="""            this.failures = 0;
            this.retry = Math.min(this.retry, now);
        }
        if (this.failures > 1"""
AFTER_LOOK="""            this.failures = 0;
            this.retry = Math.min(this.retry, now);
            // A native route can technically reach the player by diving
            // back into the pool. First look for a turn on this dry lip.
            if (this.job == null && gap <= RANGE && from.getY() == from.getBlockY()
                    && AtlasSearch.bankTurn(c.app.atlas.live(from.getWorld()), from.getBlockX(),
                        from.getBlockY(), from.getBlockZ())) return true;
        }
        if (this.failures > 1"""
BEFORE="""        return c.sitHome == null && c.app.cfg.trek && c.app.cfg.jump && c.app.atlas != null
            && landing.getY() == landing.getBlockY() && !Landing.touchesSculk(landing)
            && AtlasSearch.bankTurn(c.app.atlas.live(landing.getWorld()), landing.getBlockX(),
                landing.getBlockY(), landing.getBlockZ());
    }"""
AFTER="""    private static boolean corner(Companion c, Location landing) {
        return c.sitHome == null && c.app.cfg.trek && c.app.cfg.jump && c.app.atlas != null
            && landing.getY() == landing.getBlockY() && !Landing.touchesSculk(landing)
            && AtlasSearch.bankTurn(c.app.atlas.live(landing.getWorld()), landing.getBlockX(),
                landing.getBlockY(), landing.getBlockZ());
    }

    // A shelf that needs a turn around a wall is still a valid exit.
    // Let a second swimmer take a longer open bank if one is available.
    private static double cost(Companion c, Location landing, Location home, double score, long now) {
        if (room(c, landing, home)) return score;
        if (!corner(c, landing)) return exitCost(score, landing.distanceSquared(home), false);
        if (home.getY() <= landing.getY() + 1 || c.wolf.getRemainingAir() < 180) return score;
        int claims = 0;
        for (var entity : landing.getWorld().getNearbyLivingEntities(landing, RANGE + 1, 2.5,
                e -> e instanceof org.bukkit.entity.Wolf && e != c.wolf)) {
            Companion mate = c.app.pets.get(entity.getUniqueId());
            if (mate == null || !c.ownerId.equals(mate.ownerId)) continue;
            WaterExit other = mate.rest.exit;
            if ((other.pad != null && !other.guard && now - other.last <= 1
                    && other.pad.getWorld() == landing.getWorld() && other.pad.distanceSquared(landing) < .25)
                    || (entity.isOnGround() && entity.getLocation().distanceSquared(landing) < .95)) {
                if (++claims >= 1) return score + 10;
            }
        }
        return score;
    }"""
FROM='if (score < cost) score = exitCost(score, landing.distanceSquared(owner), room(c, landing, owner));'
TO='if (score < cost) score = cost(c, landing, owner, score, now);'


def apply(content,variant):
    body=AFTER
    if variant in ('low','queue','turn'):
        body=body.replace('home.getY() <= landing.getY() + 1','home.getY() <= landing.getY() + .6')
    if variant in ('pair','queue'):
        body=body.replace('++claims >= 1','++claims >= 2')
    if variant=='wide':
        body=body[:body.index('        int claims')]+"""        return score + 10;
    }"""
    if content.count(BEFORE)!=1 or content.count(FROM)!=1:raise ValueError('Expected original source')
    code=content.replace(BEFORE,"        return false;\n    }\n\n"+body).replace(FROM,TO)
    return code


def restore(variant,target,source):
    if target.exists():raise FileExistsError(target)
    target.parent.mkdir(parents=True,exist_ok=True)
    if '3.91.1' not in (source/'src/main/resources/paper-plugin.yml').read_text(encoding='utf8'):
        raise ValueError('Use the 3.91.1 source tree')
    sys.path.insert(0,str(source/'scripts'))
    import build
    with TemporaryDirectory(dir=target.parent) as tmp:
        work=Path(tmp)
        build.BUILD_DIR=work
        build.CLASSES_DIR=work/'classes'
        files=sorted(build.SRC_DIR.rglob('*.java'))
        def stage(name,fn):
            original=build.SRC_DIR/'dev/trailfang'/name
            copy=work/original.name
            copy.write_text(fn(original.read_text(encoding='utf8')),encoding='utf8',newline='\n')
            files[files.index(original)]=copy
        def early(code):
            if code.count(BEFORE_LOOK)!=1:raise ValueError('Expected original Trek source')
            return code.replace(BEFORE_LOOK,AFTER_LOOK)
        if variant!='look':stage('WaterExit.java',lambda s:apply(s,variant))
        if variant in ('look','both','turn'):stage('Trek.java',early)
        build.run_javac(files,os.pathsep.join(str(p) for p in sorted(build.DEPS_DIR.glob('*.jar'))))
        test=work/'choice.jar'
        build.package_jar(test)
        digest=sha256(test.read_bytes()).hexdigest()
        stamps=HERE/'exits.sha256'
        allowed={k:v for v,k in (s.split()for s in stamps.read_text().splitlines())}
        if allowed[variant]!=digest:raise ValueError('Expected original JAR for '+variant)
        print(digest,variant)
        test.rename(target)


if __name__=='__main__':
    p=ArgumentParser(description=__doc__)
    p.add_argument('variant',choices=ARMS)
    p.add_argument('jar',type=Path)
    p.add_argument('--source',type=Path,default=ROOT)
    args=p.parse_args()
    restore(args.variant,args.jar.resolve(),args.source.resolve())
