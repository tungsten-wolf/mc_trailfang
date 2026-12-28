"""Named slices used in the report. Groups overlap. Never add the rows together."""
from collections import Counter, defaultdict
from spear_checks import COLUMNS

CHAINS = ("ownerChain ownerChain10 ownerChainDeath ownerStrayDeath ownerAfterWolfDeath "
          "wolfChain wolfChain10 wolfChainDeath wolfChainDeath20 wolfLowSpeedDeath "
          "wolfLowSpeedChainDeath wolfApproaching wolfStationary wolfSeparating "
          "ownerRelativeSum landedOnBoth").split()


def chain_stats(strikes, hits, contacts):
    # Contact cooldown applies per victim. A change of target during a single
    # use must not make the second contact look like a newly raised weapon.
    deaths = {(h["serverTick"], h["to"]) for h in hits if float(h["damage"]) >= float(h["hp"]) > 0}
    lost = min((int(t) for t, actor in deaths if actor.startswith("W")), default=10**6)
    previous, victims = {}, defaultdict(set)
    out = Counter()
    for s in sorted(strikes, key=lambda r: int(r["serverTick"])):
        if s["damageType"] != "spear":
            continue
        tick, victim = s["serverTick"], s["victim"]
        t = int(tick)
        c = contacts[tick, s["attacker"], victim]
        source = s["attacker"], t-int(c["elapsed"])
        actor = "owner" if victim == "P" else "wolf"
        delta = t-previous.get((source,victim), -10**6)
        chain = (source,victim) in previous
        fatal = (tick,victim) in deaths
        if chain:
            assert delta > 0
            out[actor+"Chain"] += 1
            out[actor+"Chain10"] += delta == 10
            out[actor+"ChainDeath"] += fatal
        if actor == "owner":
            out["ownerStrayDeath"] += fatal and s["target"].startswith("W")
            out["ownerAfterWolfDeath"] += fatal and lost < t
            out["ownerRelativeSum"] += float(c["relative"])
        else:
            low = float(c["relative"]) < 3
            out["wolfChainDeath20"] += fatal and chain and delta <= 20
            out["wolfLowSpeedDeath"] += fatal and low
            out["wolfLowSpeedChainDeath"] += fatal and low and chain
            speed = float(c["receiving"])
            out["wolfApproaching" if speed < -.1 else "wolfSeparating" if speed > .1 else "wolfStationary"] += 1
        previous[source,victim] = t
        victims[t].add(actor)
    out["landedOnBoth"] = sum(len(actors)==2 for actors in victims.values())
    return out


def group_rows(tables, folder, read):
    husk = "sync_paired sync_paired2 sync_real".split()
    mixed = ["sync_mixed", "sync_mix2", "sync_realmix"]
    pack = ["sync_cross", "sync_cross2"]
    primary = husk + mixed + pack
    open_field = "open natural uncross free20 spawn spawnmix".split()
    main_spears = "spears spears2 spear20 line nether tip charge".split()
    groups = {
        "matched": primary,
        "matched-husk": husk,
        "matched-mixed": mixed,
        "matched-cross": pack,
        "matched-20": ["sync_real", "sync_realmix"],
        "matched-healthy": primary,
        "matched-pair": mixed,
        "fixed-angles": ["axefield", "angles", "late"],
        "old-layout": ["replay", "replay20", "long"],
        "new-layout": ["plain905", "repeat905"],
        "variable": open_field,
        "variable-healthy": open_field,
        "weapon": main_spears,
        "rider": main_spears,
        "piglin": main_spears,
        "rider-run": main_spears,
        "piglin-run": main_spears,
        "rider-trio": main_spears,
        "piglin-trio": main_spears,
        "rider-hunt": main_spears,
        "piglin-hunt": main_spears,
        "rider-tip": main_spears,
        "piglin-tip": main_spears,
        "spear-20": ["spear20"],
        "spear-variable": ["spearfree"],
        "owner-stop": ["charge"],
        "owner-closing": ["closing"],
        "owner-away": ["away"],
        "spear-nether": ["nether"],
        "spear-blade": ["blade"],
        "spear-foot": ["blade"],
        "spear-off": ["spearoff"],
        "spear-pack": ["flanks"],
        "spear-fall": ["drops", "plunge"],
        "spear-edge": ["edge"],
        "spear-passing": ["passing"],
        "late-entry-off": ["sync_noentry"],
        "corridor": ["pass"],
        "corner": ["pin", "box"],
    }
    scenes = defaultdict(list)
    for row in tables["scenes"]:
        scenes[row["job"]].append(row)
    weapons = {(r["job"],r["scene"]):r for r in tables["spears"]}
    totals = "n startsEqual hitsEqual ownerHits ownerMore ownerLess newOwnerHits ownerDamage moreDamage ownerDeaths newOwnerDeaths savedOwner wolfHits wolfMore wolfLess wolfDamage wolfDeaths newWolfDeaths savedWolves multi repeat before returnHits bites kills cleared ports burns lava falls".split()
    extra = ("raised uses confirmed originInBody ownerWhileWolfTarget ownerMoving ownerStationary "
             "ownerApproaching ownerSeparating ownerRaw relativeSum highSpeed wolfRaw horseBites "
               "intoSpear sameDirection otherWolfHits otherWolfDamage otherWolfDeaths otherOwnerHits").split() + CHAINS + COLUMNS

    def include(name, scene):
        if name.endswith("-healthy"):
            return scene != "HUSKLOW"
        if name == "matched-pair":
            return scene == "HUSKPAIR"
        if name.startswith(("rider", "piglin")):
            prefix = "RIDER" if name.startswith("rider") else "PIG"
            if "-" not in name:
                return scene.startswith(prefix)
            suffix = name.split("-")[1]
            return scene == prefix + ("PACK" if suffix=="trio" else suffix.upper())
        if name == "spear-blade":
            return scene.endswith("BLADE")
        if name == "spear-foot":
            return scene == "FOOTSPEAR"
        return True

    combined = []
    for label, names in groups.items():
        for tag in ("83", "84", "aa"):
            selected = [name+"-"+tag for name in names]
            if not all(job in scenes for job in selected):
                continue
            rows = [r for job in selected for r in scenes[job] if include(label, r["scene"])]
            weapon_rows = [weapons[r["job"], r["scene"]] for r in rows if (r["job"], r["scene"]) in weapons]
            assert all(r["job"] in selected for r in rows) and rows
            combined.append(dict(group=label, tag=tag, **{k:round(sum(r[k] for r in rows), 3) for k in totals},
                                 **{k:round(sum(r[k] for r in weapon_rows), 3) if weapon_rows else "" for k in extra}))
    # Use only true spear hits from matched, fully enabled rider and piglin tests.
    bins = defaultdict(Counter)
    if (folder/"contacts.csv.gz").is_file():
        for c in read(folder/"contacts.csv.gz"):
            job, tag = c["job"].rsplit("-", 1)
            if job not in main_spears:
                continue
            victim = "owner" if c["victim"] == "P" else "wolf"
            kind = "rider" if c["scene"].startswith("RIDER") else "piglin"
            speed = float(c["relative"])
            for bracket in ("all", "0-3" if speed < 3 else "3-6" if speed < 6 else "6-9" if speed < 9 else "9+"):
                bins[tag,kind,victim,bracket].update(n=1, speed=speed, raw=float(c["raw"]),
                                                     damage=float(c["finalDamage"]), inside=int(c["inside"]))
    velocity = []
    for (tag, kind, victim, band), b in sorted(bins.items()):
        velocity.append(dict(tag=tag, fighter=kind, victim=victim, band=band, hits=b["n"],
                             relative=round(b["speed"]/b["n"], 3), meanRaw=round(b["raw"]/b["n"], 3),
                             meanDamage=round(b["damage"]/b["n"], 3), damage=round(b["damage"], 3),
                             originInBody=b["inside"]))
    for row in combined:
        if row["group"] not in ("rider", "piglin"):
            continue
        source = [r for r in velocity if r["tag"] == row["tag"] and r["fighter"] == row["group"] and r["band"] == "all"]
        assert sum(r["hits"] for r in source) == row["confirmed"]
        assert row["confirmed"] + row["otherWolfHits"] + row["otherOwnerHits"] == row["ownerHits"] + row["wolfHits"]
        assert sum(r["originInBody"] for r in source) == row["originInBody"]
    return {"cohorts": combined, "velocity": velocity}
