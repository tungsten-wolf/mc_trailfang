"""Offline regressions for fitted tables, terminal rewards and paired checks."""
import csv
import json
import tempfile
import unittest
from pathlib import Path

import fit
import gain
import paired
import release
import support
import verify350
import speed


class Learning(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.path = Path(temp.name) / "steps.csv"

    def data(self, rows, role="wolf"):
        self.path.write_text("seed,tick,state,action,reward100k,elapsed,nextState\n" + rows,
                             encoding="ascii")
        return fit.aggregate([self.path], role)

    def test_delayed_credit(self):
        example = ("21,2,0,0,210000,1,-1\n"
                   "22,2,0,3,0,4,1\n"
                   "22,6,1,1,570000,1,-1\n")
        matrix = self.data(example)
        for data in (matrix, json.loads(json.dumps(matrix))):
            self.assertEqual(fit.fit(data, 1, 0)[:3], "310")
        # No well-sampled option must preserve the ordinary movement.
        self.assertEqual(set(fit.fit(matrix)), {"0"})
        later = example.replace("0,4,1", "0,44,1").replace("22,6,", "22,46,")
        self.assertEqual(fit.fit(self.data(later), 1, 0)[:2], "01")

    def test_first_contact(self):
        self.data("10,2,32,4,0,3,42\n10,5,42,3,0,3,-1\n")
        results = self.path.with_name("results.csv")
        results.write_text("seed,firstBite\n10,4\n", encoding="ascii")
        x = fit.aggregate([self.path],"wolf",opening=True)
        self.assertEqual(sum(row[0] for row in x["rows"]),1)
        row = x["rows"][324]
        self.assertGreater(row[1], 900000)
        self.assertEqual(sum(row[2:]),0)
        with self.assertRaises(ValueError):
            fit.aggregate([self.path],"squad",opening=True)

    def test_clear_gain_only(self):
        rows = [(3, 0, x, 1, -1) for x in (0, 1) * 30] + [(3, 4, 1 + x, 1, -1) for x in (0, 1) * 30]
        rows += [(5, 0, x, 1, -1) for x in (0, 1) * 30] + [(5, 2, x + .05, 1, -1) for x in (0, 1) * 30]
        rows += [(6, 0, 0, 1, -1)] * 60 + [(6, 7, 9, 1, -1)] * 10
        # A real gain is taken. One within the noise or with too few samples keeps the current step.
        self.assertEqual(gain.improve(rows, "0" * 64, 1, 40), "0004" + "0" * 60)
        # The value of what follows is that of the current table.
        rows = [(1, 0, 0, 1, 2)] * 50 + [(1, 6, 0, 1, 3)] * 50 + [(2, 0, 0, 1, -1), (3, 0, 2, 1, -1)] * 50
        self.assertEqual(gain.improve(rows, "0" * 64, 1, 40)[:4], "0600")

    def test_rival_actions(self):
        choice = fit.fit(self.data("1,2,0,13,90000,1,-1\n", "rival"), 1, 0)
        self.assertEqual(choice, "d" + "0" * 31)
        with self.assertRaises(ValueError):
            self.data("1,2,0,14,30000,1,-1\n", "rival")

    def test_reject_broken_streams(self):
        a = "1,2,0,0,0,2,1\n"
        for tail in ("", "1,3,1,0,0,1,-1\n", "1,4,0,0,0,1,-1\n",
                     "2,4,1,0,0,1,-1\n", "1,4,1,0,0,0,-1\n"):
            with self.assertRaises(ValueError):
                self.data(a + tail)
        with self.assertRaises(ValueError):
            self.data("1,2,0,0,0,1,-1\n" * 2)

    def test_training_isolation(self):
        run = dict(begin=10, size=3)
        trains = dict(wolf=[run], entry=[run.copy()], hunter=[dict(begin=13, size=4)])
        study = dict(models=dict.fromkeys(trains), training=trains)
        self.assertEqual(release.training_seeds(study), set(range(10, 17)))
        trains["hunter"][0]["begin"] = 12
        with self.assertRaises(ValueError):
            release.training_seeds(study)
        trains["hunter"][0]["begin"] = 13
        trains["entry"][0]["size"] = 2
        with self.assertRaises(ValueError):
            release.training_seeds(study)

    def test_pack_shapes(self):
        for role, top, letter, size in [("squad",7,"7",120), ("counter",7,"7",24), ("hunter",27,"r",32), ("rally",5,"5",48)]:
            choice = fit.fit(self.data(f"1,2,{size-1},{top},90000,1,-1\n", role), 1, 0)
            self.assertEqual(choice, "0" * (size-1) + letter)
            for s, a in ((size,0), (0,top+1)):
                with self.assertRaises(ValueError):
                    self.data(f"1,2,{s},{a},90000,1,-1\n", role)

    def test_holdouts(self):
        seen = set()
        ids = verify350.check_seeds(seen, dict(begin=8,size=4))
        self.assertEqual(list(ids),[8,9,10,11])
        for entry in (dict(begin=11,size=2),dict(begin=7,size=2),dict(begin=-1,size=8),
                      dict(begin=1,size=0),dict(begin=15,size=2,stride=3)):
            with self.assertRaises(ValueError):
                verify350.check_seeds(seen,entry)
        self.assertEqual(seen,{8,9,10,11})
        config = {"models":{"hunter":"h"}, "TrailFang-3.50.0.jar":"jar"}
        run = dict(wolves=3,train=False,base="jar",rival="h")
        verify350.check_eval(run,config,True,3)
        for change in (dict(wolves=2),dict(train=True),dict(raw=True),
                       dict(cover=True),dict(stride=24),dict(rival=None),dict(solo=True)):
            with self.assertRaises(ValueError):
                verify350.check_eval(run|change,config,True,3)

    def test_recovery_denominators(self):
        single = dict(wolves=1,join=-1,turn=-1,field="rim",release=106)
        pack = dict(wolves=3,join=-1,turn=0,field="flow",release=98)
        pairs = [(single,dict(single,turn=20)),(pack,dict(pack,join=120)),
                 (pack,dict(pack,turn=-1))]
        s = verify350.summarize(pairs,"turn join wait")
        self.assertEqual(s["turn"]["totals"],[2,2])
        self.assertEqual(s["join"]["n"],2)
        self.assertEqual(s["join"]["totals"],[0,1])
        self.assertEqual(s["wait"]["totals"],[180,384])

    def test_measurement_data(self):
        for name,header in (("swim",speed.SWIM),("pace",speed.PACE)):
            scene = (speed.run.SWIM if name=="swim" else speed.run.PACE).split(",")[0]
            row = {key:("false" if key in ("water","ground","path","target") else "0")
                   for key in header}
            row["scene"] = scene
            for change in (dict(scene="unknown"),dict(tick="1"),dict(x="nan"),
                           dict(z="infinity"),dict(ground="maybe"),{}):
                values = row | change
                data = ",".join(header)+"\n"+",".join(values[k] for k in header)+"\n"
                with self.assertRaises(ValueError):
                    speed.parse(data,name)

    def test_single_and_pack_gates(self):
        # Current probes also write the team columns for a lone wolf.
        common = dict(direct=1, bites=1, chain=1, close=6, rear=4, locked=0, aim=3,
                      swings=1, exposed=2, falls=0, ports=0, firstBite=12, span100=160,
                      wolves=1, sweeps=0, crowd=0, opposite=0)
        pairs = [(dict(common,seed=i),dict(common,seed=i,bites=2)) for i in range(400)]
        self.assertTrue(paired.passed("script", pairs))
        for a,b in pairs:
            a.update(wolves=2, crowd=50)
            b.update(wolves=2, crowd=50)
        self.assertFalse(paired.passed("script", pairs))
        for _,b in pairs:
            b.update(crowd=40)
        self.assertTrue(paired.passed("script", pairs))

    def test_pack_exposure(self):
        folder = self.path.parent
        header = ("scene seed pattern lag delay cooldown direct bites chain firstBite close "
                  "rear locked aim swings exposed span100 falls ports wolves sweeps crowd opposite").split()
        with (folder/"results.csv").open("w", encoding="ascii", newline="") as out:
            w = csv.DictWriter(out,fieldnames=header)
            w.writeheader()
            for scene in ("old7", "new7"):
                row = dict.fromkeys(header, 0)
                row.update(scene=scene,seed=7,firstBite=-1,wolves=3,close=1,exposed=5)
                w.writerow(row)
        logs = ["new7,2,3,1,1,1", "old7,1,4,1,4,3"]
        log = folder/"server.log"
        log.write_text("".join(support.PREFIX + v + chr(10) for v in logs), encoding="ascii")
        support.extract(folder,self.path)
        mode, ps = support.validate(self.path)
        self.assertEqual(mode,"rival")
        self.assertEqual((ps[0][0]["uncovered"], ps[0][1]["covered"]), (4, 2))
        content = self.path.read_text(encoding="ascii")
        for invalid in ("2,4,1,1,1", "2,3,1,1,2", "2,3,0,1,1"):
            self.path.write_text(content.replace("2,3,1,1,1" + chr(10),invalid + chr(10)),encoding="ascii")
            with self.assertRaises(ValueError):
                support.validate(self.path)

    def test_pairs(self):
        header = ("scene seed pattern lag delay cooldown direct bites chain firstBite close "
                  "rear locked aim swings exposed span100 falls ports").split()
        def sample(name):
            r = dict.fromkeys(header, 0)
            r.update(scene=name + "7", seed=7, firstBite=-1)
            return r
        def compare(*rows):
            with self.path.open("w", encoding="ascii", newline="") as out:
                w = csv.DictWriter(out,fieldnames=header)
                w.writeheader()
                w.writerows(rows)
            return paired.read_pairs([self.path])
        a, b = sample("raw"), sample("qai")
        b.update(bites=1,firstBite=167)
        mode, pairs = compare(b, a)
        x, y, delta, _ = paired.compare(mode,pairs)
        self.assertEqual((x["first"],y["first"],delta), (190,167,1))
        self.assertFalse(paired.passed(mode,pairs))
        self.assertEqual(paired.compare("control",pairs)[2],-1)
        for rows in ((a,), (a,a,b), (a,dict(b,lag=4)), (a,sample("new")),
                     (a,dict(b,firstBite=-1))):
            with self.assertRaises(ValueError):
                compare(*rows)


if __name__ == "__main__":
    unittest.main()
