"""Check the metrics and the failure cases without starting a server. Python 3.10+."""
import json
from pathlib import Path
import unittest

import analyze
import report


class EvidenceTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.root = Path(__file__).resolve().parent
        cls.trials = analyze.rows(cls.root, "trials.csv.gz")
        cls.duels = analyze.rows(cls.root, "duels.csv.gz")
        cls.index = {(r["version"], r["scene"]): r for r in cls.trials if r["batch"] not in ("Normal", "Off")}

    def changed(self, name, /, **updates):
        row = dict(self.index[analyze.NEW, name], **updates)
        with self.assertRaises(ValueError):
            analyze.verify_behavior([row])

    def test_counts_and_pairs(self):
        self.assertEqual(len(self.trials), 13398)
        self.assertEqual(len(self.duels), 4188)
        for version in analyze.VERSIONS:
            self.assertEqual(sum(r["version"] == version and r["batch"] != "Off" for r in self.trials),6672)
        for name in ("Skirmish","Holdout"):
            a, b = [{(r["scene"], r["run"]) for r in self.trials if r["version"] == v and r["batch"] == name}
                    for v in analyze.VERSIONS]
            self.assertEqual(a, b)
            self.assertEqual(len(a), 96*(6 if name == "Skirmish" else 3))
        for version in analyze.VERSIONS:
            trials = [r for r in self.trials if r["version"] == version and r["batch"] == "Relief"]
            self.assertEqual(len(trials), 480)
            self.assertEqual({(r["scene"],int(r["run"])) for r in trials},
                             {(s, i) for s in ("INJURED","MIXAID") for i in range(96,336)})
        hold = [r for r in self.trials if r["batch"] == "Holdout"]
        self.assertEqual(set(int(r["run"]) for r in hold), set(range(600,696)))

    def test_bucket_contact_and_recovery(self):
        # One wolf can take several hits in one round. A zero-tick return
        # counts as an immediate bite. A missing return is not a zero.
        for version in analyze.VERSIONS:
            for batch, n in (("bucket", 168), ("bucket-follow", 72)):
                trials = [r for r in self.duels if r["version"] == version and r["batch"] == batch]
                self.assertEqual(len(trials), n)
                records = analyze.regression(trials)
                self.assertEqual(sum(r["roundsInLava"] for r in records), sum(int(r["lava"]) > 0 for r in trials))
                self.assertEqual(sum(r["returned"] for r in records), sum(int(r["firstAfterTurn"]) >= 0 for r in trials))
                for r in records:
                    if r["scene"] in ("bluff", "drybridge"):
                        self.assertEqual(r["roundsBurning"], 0)
        case = [dict(trials[0], lava=lava, firstAfterTurn=wait)
                for lava, wait in [("3","0"), ("0","-1"), ("1","7")]]
        result, = analyze.regression(case)
        self.assertEqual((result["roundsInLava"],result["returned"],result["meanReturn"]), (2,2,"3.5"))

    def test_missing_and_repeated(self):
        for rows in [self.trials[:-1], [self.trials[1], *self.trials[1:]]]:
            with self.assertRaises(ValueError):
                analyze.verify_files(self.root, rows, self.duels)

    def test_time_excludes_missing_but_counts_damage(self):
        rows = [dict(self.index[analyze.NEW, "SOLO"], arrived=a, wolfHits=h, burnTicks=b)
                for a,h,b in (("-1", "2", "5"), ("30", "0", "0"), ("50", "1", "0"))]
        result = analyze.aggregate(analyze.NEW, "Skirmish", "SOLO", rows)
        self.assertEqual((result["arrivals"], result["meanArrival"]), (2, "40"))
        self.assertEqual((result["burnt"], result["hit"], result["wolfHits"]), (1, 2, "3"))

    def test_damage_and_assistance_are_separate(self):
        row = self.index[analyze.NEW, "INJURED"]
        values = [dict(row, ownerHp="0", self="1", hazard="70", wolfDamage="8", helped="1"),
                  dict(row, ownerHp="18", self="0", hazard="0", wolfDamage="3", helped="0")]
        result = analyze.skirmishes({(analyze.NEW,"Skirmish","INJURED"):values})[0]
        self.assertEqual((result["ownerDead"],result["assisted"]), (1,1))
        self.assertEqual((result["meanOwnerHp"],result["meanWolfDamage"]), ("9","5.5"))

    def test_unsafe_data_rejected(self):
        self.changed("BREACH", shots="0")
        self.changed("SPLASH", lavaTicks="1", hazard="0", struck="0")
        self.changed("DRIFTING", burnTicks="90")
        self.changed("DRIFTING", guard="0")
        self.changed("UNDERFOOT", hazard="0")
        self.changed("UNDERFOOT", lavaTicks="13")
        self.changed("RUNFLOW", struck="0", burnTicks="2")
        self.changed("RUNFIRE", guard="0")
        self.changed("ZIG", arrived="-1")
        self.changed("GLIDE", unsafe="1")
        self.changed("PLEA", leaks="1")
        self.changed("COAT", breakSounds="2")
        self.changed("TFIT", helped="0")
        self.changed("TSWAP", guard="0")
        self.changed("EXPOSED", ownerHp="0", self="0")
        self.changed("MIXIRON", mateHp="0", leaks="0")

    def test_control_arms(self):
        for row in self.trials:
            if row["batch"] != "Off":
                continue
            self.assertEqual(row["version"], analyze.NEW)
            if row["scene"] in {"ARROW","SPEAR","BOLT","BLAZE"}:
                self.assertEqual(row["self"], "0")
            elif row["scene"] in {"UP", "TWO"}:
                self.assertEqual(row["jumps"], "0")
            elif row["scene"] == "WALL":
                self.assertEqual(row["ports"], "0")

    def test_separate_assistance_samples(self):
        raw = [r for r in self.trials if r["scene"] in ("INJURED","MIXAID")]
        groups = analyze.grouped(raw, "version", "batch", "scene")
        reports = analyze.differences(groups)
        for key, field in [("ownerHits","ownerHits"), ("ownerDead","self"), ("allyHits","allyHits"),
                           ("packBites","shots"), ("helped","helped"), ("mateDead","leaks")]:
            values = [r for r in reports if r["metric"] == key]
            self.assertEqual(sorted(r["n"] for r in values), [96,240,240])
            for r in values:
                for col, version in zip(("before","after"), analyze.VERSIONS):
                    source = groups[version,r["group"],r["scene"]]
                    self.assertEqual(int(r[col]), sum(int(t[field]) for t in source))
                self.assertEqual(r["n"],r["fewer"] + r["same"] + r["more"])

    def test_recheck_matches_source_rows(self):
        for r in analyze.owner_checks(self.duels):
            if r["scene"] != "ALL":
                continue
            prefix = "again-mobs" if r["suite"] == "zombies" else "again-"+r["suite"]
            for name, version in zip(("before", "after"), analyze.VERSIONS):
                raw = [int(t["ownerHits"]) for t in self.duels
                       if t["version"] == version and t["batch"].startswith(prefix)]
                self.assertEqual((sum(raw), len(raw)), (r[name], r["n"]))

    def test_ignition_counts_include_placement_tick(self):
        for version in analyze.VERSIONS:
            for scene in ("DRIFTING", "FOOTSTEP", "UNDERFOOT", "RUNFLOW", "RUNFIRE"):
                runs = [r for r in self.trials if r["version"] == version and r["scene"] == scene]
                summary, *split = analyze.heat_checks({(version, runs[0]["batch"], scene): runs})
                self.assertEqual(summary["instant"] + summary["withoutInstant"], len(runs))
                self.assertEqual(summary["burntWithInstant"] + summary["burntWithoutInstant"],
                                 sum(int(r["burnTicks"]) > 0 for r in runs))
                if scene.startswith("RUN"):
                    self.assertEqual([part["n"] for part in split], [28] * 7)
                    for key in ("burnt", "instant", "burntWithoutInstant"):
                        self.assertEqual(sum(part[key] for part in split), summary[key])
        example = self.index[analyze.NEW, "RUNFIRE"]
        values = [dict(example, run=str(i), struck="1" if i == 1 else "0", burnTicks="8" if i < 3 else "0")
                  for i in range(7)]
        case = analyze.heat_checks({(analyze.NEW, "Sudden", "RUNFIRE"): values})[0]
        self.assertEqual((case["burnt"], case["burntWithoutInstant"], case["instant"]), (3, 2, 1))

    def test_armor_choices_match_raw_trials(self):
        page = report.render()
        cases, _ = json.JSONDecoder().raw_decode(page.split("const tests=",1)[1])
        self.assertEqual(len({x["scene"] for x in cases}), 10)
        groups = analyze.grouped(self.trials,"version","batch","scene")
        for case in cases:
            for i, version in enumerate(analyze.VERSIONS):
                sample = groups[version,"Pack",case["scene"]]
                self.assertEqual(len(sample),16)
                tallies = [sum(int(r[k]) for r in sample) for k in ("guard","helped","self")]
                self.assertEqual([col[i] for col in case["counts"]], tallies + [16-sum(tallies)])
        cases = {c["scene"]:c for c in cases}
        for a,b in (("TBARE","TPLATE"), ("TPLATE","TFRAY"), ("TCOAT","TFRAY"), ("TSELF","TARMED")):
            self.assertEqual(cases[a]["hp"],cases[b]["hp"])
            self.assertEqual(sum(x != y for x,y in zip(cases[a]["gear"],cases[b]["gear"])),1)

    def test_projectile_controls_match_raw_trials(self):
        page = report.render()
        cases, _ = json.JSONDecoder().raw_decode(page.split("const data=",1)[1])
        self.assertEqual(len(cases),7)
        for case in cases:
            for i, version in enumerate(analyze.VERSIONS):
                trials = [r for r in self.trials if r["version"] == version and r["scene"] == case["labelKey"]
                          and (r["batch"].startswith("Live") if case["group"] == "Live" else r["batch"] == "Followup")]
                self.assertEqual(len(trials),case["n"])
                for key in ("shots","struck","wolfHits","ownerHits","bites"):
                    self.assertEqual(case[key][i],sum(int(r[key]) for r in trials))
                self.assertEqual(case["arrivals"][i],sum(int(r["arrived"]) >= 0 for r in trials))

    def test_report_is_offline_and_current(self):
        page = report.render()
        self.assertNotIn("@@", page)
        self.assertNotIn("https://", page)
        self.assertNotIn("http://", page)
        self.assertEqual(page, (self.root / "report.html").read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
