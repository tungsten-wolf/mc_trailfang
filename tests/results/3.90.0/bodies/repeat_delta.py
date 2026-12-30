"""Check the paired natural-terrain sample independently from the first 24 starts."""

ORDER = ("HOGLIN", "RAVAGER", "IRON", "SLIME", "MAGMA")
SEEDS = (78540, 92137)
VERSIONS = ("3.89.0", "beforeCoast", "3.90.0", "resist")
GROUPS = ("revisit", "resist")
MODES = ("FIGHT", "FIGHTOFF")


def check(condition, message):
    if not condition:
        raise ValueError(message)


def collect(folder, job, size=600):
    opened, phases, resistance = {}, {}, {}
    with (folder / "server.log").open(encoding="utf8", errors="replace") as stream:
        for line in stream:
            if "BODY_RESIST " in line:
                scene, run, value = line.split("BODY_RESIST ", 1)[1].split()
                key = f"{job}/{scene}/{run}"
                check(key not in resistance and float(value) == 1, key)
                resistance[key] = 1
            if "BODY_START " in line:
                scene, run, owner, wolf, foe, seed = line.split("BODY_START ", 1)[1].split()
                key = f"{job}/{scene}/{run}"
                check(key not in opened, key)
                opened[key] = dict(key=key, owner=owner, wolf=wolf, foe=foe, seed=seed)
            if "BODY_PHASE " in line:
                scene, run, value = line.split("BODY_PHASE ", 1)[1].split()
                key = f"{job}/{scene}/{run}"
                check(key not in phases, key)
                phases[key] = value
    check(len(opened) == size and phases.keys() == opened.keys(), job)
    check(resistance.keys() == (opened.keys() if job.startswith("resist-") else set()), job)
    for key, fields in opened.items():
        yield dict(**fields, sensors=phases[key], resistControl=resistance.get(key, 0))


def injuries(row):
    return any(float(row[k]) > 0 for k in ("thermal", "magmablock", "fallDamage"))


def check_start(start, r, key, modes=None):
    """Same actor numbers and the same initial hoglin sensors for a paired comparison."""
    run, who = int(r["run"]), r["mob"]
    wave = (run // 12) * len(ORDER) + ORDER.index(who)
    if modes:
        wave = wave * len(modes) + modes.index(r["mode"])
    lane = run % 12
    first = 919 + 647 * wave
    ids = [int(start[k]) for k in ("owner", "wolf", "foe")]
    check(ids == [first + 2*lane, first + 2*lane + 1, first + 307 + lane], (key, ids))
    phase = start["sensors"]
    check(("HoglinSpecificSensor=" in phase) if who == "HOGLIN" else phase == "-", (key, phase))
    return phase


def compare(rows, starts, name):
    info = {k["key"]: k for k in starts}
    games = {}
    begins = {}
    for r in rows:
        if r["series"] not in GROUPS:
            continue
        key = name(r)
        start = info.pop(key)
        who, run, mode, v = r["mob"], int(r["run"]), r["mode"], r["version"]
        resistant = r["series"] == "resist"
        check(int(start["resistControl"]) == int(resistant), key)
        if resistant:
            check(v == "3.90.0", key)
            v = "resist"
        seed = int(start["seed"])
        check(r["job"] == f"{v}-{mode}-{seed}" and seed in SEEDS, (key, seed))
        check(r["floor"] == "NATURAL" and v in VERSIONS and mode in MODES, key)
        phase = check_start(start, r, key)
        geometry = tuple(r[f] for f in ("startX", "startZ", "mobX", "mobZ", "width", "height", "pace"))
        pairing = (seed, run, who)
        check(begins.setdefault(pairing, (phase, geometry)) == (phase, geometry), (key, "mismatched start"))
        place = (who, seed, run, v, mode)
        check(place not in games, key)
        games[place] = r
    check(not info and len(games) == len(starts) == 9600, "Missing or duplicate paired starts")

    def describe(who, v, mode, site):
        other = "FIGHTOFF" if mode == "FIGHT" else "FIGHT"
        items = []
        for seed in SEEDS:
            for run in range(120):
                if site != -1 and run % 24 != site:
                    continue
                a, b, c = (games[who, seed, run, version, control] for version, control in
                           ((v, mode), (v, other), (VERSIONS[0], mode)))
                items.append((a, injuries(a), injuries(b), injuries(c)))

        def count(field):
            return sum(float(a[field]) > 0 for a, *rest in items)
        damage = [sum(float(a[k]) for k in ("thermal", "magmablock", "fallDamage")) for a, *_ in items]
        return dict(mob=who, version=v, mode=mode, site=site, n=len(items),
                    harm=round(sum(damage), 3), sixPlus=sum(amount >= 6 for amount in damage),
                    high=max(damage),
                    hazard=sum(h for a, h, off, base in items),
                    allDamage=round(sum(float(a["wolfDamage"]) for a, *_ in items), 3),
                    sameLevelFalls=sum(float(a["fallDamage"]) > 0 and float(a["minY"]) >= -.001 for a, *_ in items),
                    light=sum(value == 1 for value in damage),
                    thermal=count("thermal"), hotFloor=count("magmablock"), falls=count("fallDamage"),
                    lost=count("lost"), owners=count("ownerHits"), ports=count("ports"), overlap=count("touch"),
                    noOverlap=sum(h and int(a["touch"]) < 0 for a, h, off, base in items),
                    hitFirst=sum(h and int(a["hitBefore"]) > 0 for a, h, off, base in items),
                    knockFirst=sum(h and int(a["knockBefore"]) > 0 for a, h, off, base in items),
                    thisOnly=sum(h and not off for a, h, off, base in items),
                    otherOnly=sum(off and not h for a, h, off, base in items),
                    both=sum(h and off for a, h, off, base in items),
                    newRisk=sum(h and not base for a, h, off, base in items),
                    saved=sum(base and not h for a, h, off, base in items))

    return [describe(who, v, mode, site) for who in ORDER for site in range(-1, 24)
            for v in VERSIONS for mode in MODES]
