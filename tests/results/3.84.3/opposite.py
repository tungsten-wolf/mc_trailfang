"""Build temporary shoulder/rear and normal/slower walking controls for the pack test."""
def replace(text, old, new):
    assert text.count(old) == 1,old
    return text.replace(old,new)


def variant(src,mode):
    assert mode in {"slow", "rear", "slowrear", "waitrear", "waitside"}
    slow = mode.startswith("slow")
    wait = mode.startswith("wait")
    rear = mode.endswith("rear")
    src = replace(src,"    private int choose(",'''    private static boolean helping(Companion c, Mob mob) {
        return !c.solo && mob.getTarget() instanceof Wolf mate && mate != c.wolf
            && c.ownerId.equals(mate.getOwnerUniqueId());
    }

    private int choose(''')
    if slow:
        src = replace(src, "if (!MeleeEntry.step(c,owner,at,x,z,pace)) return false;", '''boolean support = (action == Defense.FLANK || action == Defense.PRESS) && helping(c, mob);
        if (!MeleeEntry.step(c,owner,at,x,z,support ? .78 : pace)) return false;''')
    if wait:
        src = replace(src, "    private int choose(",'''    private int holdingFor, onEnemy;
    private long firstLook = -100, lastLook = -100;

    private boolean waitForTurn(Mob mob, long now) {
        var mate = mob.getTarget();
        if (mate == null) return false;
        if (mate.getEntityId() != holdingFor || mob.getEntityId() != onEnemy || now - lastLook > 5) {
            firstLook = now;
            onEnemy = mob.getEntityId();
            holdingFor = mate.getEntityId();
        }
        lastLook = now;
        return now - firstLook < 5;
    }

    private int choose(''')
        src = replace(src, '        boolean self = mob.getTarget() == c.wolf;', '''        if (!contact && helping(c, mob) && waitForTurn(mob, now)
                && dev.trailfang.Step.horizontal(owner.getLocation(), mob.getLocation()) >= 8
                && (w == null || !w.dangerous())) return Step.COAST;
        boolean self = mob.getTarget() == c.wolf;''')
    if rear:
        src = replace(src, "    private int choose(",'''    // Approach from the opposite half-plane of the actual look vector.
    // Start the turn before closing, never cut straight down the shaft.
    private static Line gaze(Line target, Mob mob) {
        Vector v = mob.getEyeLocation().getDirection();
        return Math.hypot(v.getX(), v.getZ()) < .05 ? target
            : Line.of(target.dx, target.dz, v.getX(), v.getZ());
    }

    private boolean behind(Companion c, Player owner, Mob mob, Location at, Line l, Defense action) {
        int sign = choose(c, mob, l, c.app.time);
        double across = -l.side, along = -1.28 - l.front;
        if (l.front > .1 * l.gap) {
            across = sign * 1.92 - l.side;
            if (Math.abs(l.side) < 1.35) {
                across = sign * Math.max(.8, Math.abs(across));
                along = Math.max(along, -Math.abs(across)*.85);
            }
        } else if (l.front > -.71 * l.gap) {
            along = Math.min(-.95, along);
            across = sign * 1.10 - l.side;
        } else {
            along = -.53 - l.front;
        }
        return walk(c, owner, mob, at, l.x*along - l.z*across, l.z*along + l.x*across, action);
    }

    private int choose(''')
        src = replace(src,'''        if (l.front >= -.69*l.gap || l.gap < .28) return false;''','''        l = gaze(l, mob);
        if (l.front <= -.71*l.gap || l.gap < .28) return false;''')
        start=src.index("        int sign = choose(c, mob, l, now);",src.index('boolean turn('))
        end=src.index("        c.goal.spearStep",start)
        src=src[:start]+'''        if (!behind(c, p, mob, at, l, Defense.FLANK)) return false;
'''+src[end:]
        src=replace(src,'        Defense action = press ? Defense.PRESS : Defense.FLANK;', '''        Defense action = press ? Defense.PRESS : Defense.FLANK;
        if (helping(c, mob) && dev.trailfang.Step.horizontal(owner.getLocation(), mob.getLocation()) >= 8
                && behind(c, owner, mob, at, gaze(l, mob), action)) return true;''')
    return src


def timing(mode, scene, keys, data, stats):
    """Count successful support bites separately from hits on the current target."""
    from statistics import median
    first, flank, kill = [], [], []
    lead_hits = collateral = 0
    for k in keys:
        enemy = data["weapons"][k][0]["enemy"]
        strikes = data["strikes"][k]
        for r in strikes:
            if r["victim"].startswith("W"):
                if r["target"] == r["victim"]:
                    lead_hits += 1
                else:
                    collateral += 1
        by_pack = [int(r["serverTick"]) for r in data["hits"][k]
                   if r["from"].startswith("W") and r["to"] == enemy]
        if by_pack:
            first.append(min(by_pack))
        helpers = [int(r["serverTick"]) for r in data["aspects"][k]
                   if r["from"].startswith("W") and r["target"].startswith("W") and r["from"] != r["target"]]
        if helpers:
            flank.append(min(helpers))
        if stats[k]["cleared"]:
            kill.append(int(data["weapons"][k][0]["alive"]))

    def mid(values):
        return median(values) if values else ""

    return dict(job=mode, scene=scene, n=len(keys), anyBite=len(first), firstTick=mid(first),
                helped=len(flank), firstHelpTick=mid(flank), cleared=len(kill), killTick=mid(kill),
                aimedHits=lead_hits, otherWolfHits=collateral)
