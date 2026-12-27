"""Boundary cases for the per-tick scorer. No server or archived data required."""
import unittest
from pathlib import Path
import sys

sys.path.insert(0, str(Path(__file__).resolve().parent))
import analyze as review


def trial(scene, t0=0, events=(), states="", ticks=181, run=17):
    hurt = "".join("1" if j in events else "0" for j in range(ticks))
    block = "N" * ticks if not t0 else "U"*5 + "B"*(t0-5) + "N"*(ticks-t0)
    return dict(suite="unit", batch="example", run=str(run), scene=scene, ticks=str(ticks),
                state=states or "S"*ticks, guard=block, intent="N"*ticks, proximity="M"*ticks,
                cover="0"*ticks, steering="0"*ticks, waiting="0"*ticks, ownerHurt=hurt,
                packHurt="0"*ticks, bitesDone="0"*ticks, ownerHits=str(len(events)),
                wolfHits="0", bites="0", closeTicks="0", after=str(hurt[t0:].count("1")))


class WindowTest(unittest.TestCase):
    def test_edges(self):
        sample = trial("release3", 13, (12, 13, 17, 18, 22, 23, 32, 33, 72, 73, 180))
        r = review.metrics(sample)
        self.assertEqual([1, 2, 4, 6, 8, 2, 2, 10],
                         [r[k] for k in ("beforeDrop", "drop5", "drop10", "drop20", "drop60", "mid", "late", "post")])
        self.assertEqual(r["ownerHits"], r["beforeDrop"]+r["post"])

    def test_bite_in_same_tick_is_not_prior(self):
        sample = trial("release3", 13, events=(13, 16, 17, 18, 24))
        for first, expected in ((12, (0, 0)), (16, (2, 2)), (18, (3, 4)), (35, (3, 5))):
            sample.update(bitesDone="0"*first+"1"+"0"*(180-first), bites="1")
            r = review.metrics(sample)
            self.assertEqual(expected, (r["drop5NoPriorBite"], r["drop20NoPriorBite"]))

    def test_stale_or_repeated_ground_record(self):
        r = dict(arm="old", kind="rim", seed="0", scene="newrim0", wolves="3", ports="0",
                 hits1="1", hits2="1", sweeps1="0", sweeps2="0", bites1="2", bites2="2", burns="0", falls="0")
        for records in ([r], [r, r]):
            with self.assertRaises(ValueError):
                review.ground_checks(records)

    def test_ended_early(self):
        sample = trial("block3", 23, (22, 23, 42, 43), ticks=221)
        r = review.metrics(sample)
        self.assertTrue(r["earlier"])
        self.assertEqual((2, 3), (r["drop20"], r["post"]))

    def test_unraised_and_split_shield(self):
        for guard in ("U"*13, "B"*6+"N"+"B"*6):
            sample = trial("release3", 13)
            sample["guard"] = guard+"N"*168
            with self.assertRaises(ValueError):
                review.metrics(sample)

    def test_health_and_duration_must_match(self):
        for k, value in (("bites", "1"), ("wolfHits", "1"), ("ownerHits", "1"), ("steering", "0"*180)):
            sample = trial("release3", 13)
            sample[k] = value
            with self.assertRaises(ValueError):
                review.metrics(sample)

    def test_retreat_on_the_hit_and_overlapping_windows(self):
        # Return ticks 13 and 19. A hit in both windows must count exactly once.
        state = "O"*10+"BRT"+"O"*3+"BBB"+"W"*202
        sample = trial("orbit3", events=(10, 11, 13, 19, 32, 38, 39), states=state, ticks=221)
        sample["style"] = "3"
        r = review.metrics(sample)
        self.assertEqual((1, 6, 5, 2, 26, 4), tuple(r[k] for k in
                         ("opening", "afterBreak", "afterReturn", "entries", "returnTicks", "return20")))

    def test_no_retreat_and_no_return(self):
        for state, expected in (("O"*221, (2, 0)), ("O"*10+"B"*211, (1, 1))):
            sample = trial("orbit3", events=(10, 13), states=state, ticks=221)
            sample["style"] = "3"
            r = review.metrics(sample)
            self.assertEqual(expected, (r["opening"], r["afterBreak"]))
            self.assertFalse(r["returned"])
            self.assertEqual(0, r["return20"]+r["afterReturn"])

    def test_return_decision_separate_from_physical_approach(self):
        row = trial("orbit3", events=(13, 33, 45, 64, 65, 219), states="O"*10+"BBB"+"O"*208, ticks=221)
        row["style"] = "3"
        for hit, expected in [(None, (0, 0, 0, 0)), (45, (1, 1, 2, 20)), (219, (1, 1, 1, 2))]:
            # The close approach on tick 12 precedes the return and must be excluded.
            row["proximity"] = "".join("C" if i in (12, hit) else "M" for i in range(221))
            row["closeTicks"] = str(row["proximity"].count("C"))
            r = review.metrics(row)
            self.assertEqual(expected, (r["returnedNear"], r["nearAfterReturn"], r["nearReturn20"], r["nearObserved20"]))
            self.assertEqual((1, 6), (r["return20"], r["afterReturn"]))

    def test_timed_two_entries(self):
        # Start 17 has scheduled breaks [32,52) and [94,108).
        state = "O"*32+"B"*20+"O"*42+"B"*14+"O"*73
        sample = trial("feint3", events=(51, 52, 71, 72, 108, 128), states=state)
        r = review.metrics(sample)
        self.assertEqual((2, 1, 3, 40), tuple(r[k] for k in ("returnOne", "returnTwo", "return20", "returnTicks")))
        sample["state"] = "O"*181
        with self.assertRaises(ValueError):
            review.metrics(sample)

    def test_same_number_different_resistance(self):
        sample = trial("shield3", 76, run=15001)
        sample["suite"] = "shield"
        self.assertIn("resist40", review.slices(sample))
        sample["suite"] = "mirror"
        self.assertIn("resist0", review.slices(sample))

    def test_waiting_for_the_opening(self):
        sample = trial("bait3", 13, events=(17,), states="P"*17+"O"*164)
        self.assertEqual(1, review.metrics(sample)["drop20"])
        sample["state"] = "P"*16+"O"*165
        with self.assertRaises(ValueError):
            review.metrics(sample)

    def test_unhit_duration_capped_at_sixty(self):
        for delay in (0, 1, 19, 20, 59, 60, 100):
            r = review.metrics(trial("release3", 13, events=(12, 13+delay)))
            self.assertEqual((min(delay, 60), delay >= 60), (r["safeTicks60"], r["safeAll60"]))
        r = review.metrics(trial("release3", 13))
        self.assertEqual((60, True), (r["safeTicks60"], r["safeAll60"]))

    def test_no_guard_when_advancing(self):
        row = trial("release3", 13)
        row.update(intent="N"*12+"A"*22+"S"*147, steering="0"*15+"1"*16+"0"*150)
        r = review.metrics(row)
        self.assertEqual((20, 4), (r["earlyAdvance"], r["advanceGap20"]))

    def test_readiness_at_owner_hit(self):
        r = trial("release3", 13, events=(13, 14, 15, 16, 17, 18, 33))
        r.update(suite="counts", proximity="M"*13+"C"*5+"M"*163, closeTicks="5",
                 cover="0"*13+"02367"+"0"*163)
        row = review.metrics(r)
        self.assertEqual((1, 2, 2, 1, 6), tuple(row[k] for k in
                         ("hitOutside", "hitCooling", "hitReady", "hitFarOwner", "drop20")))

    def test_guard_span(self):
        sample = trial("release3", 13)
        for begin, length, expected in [(13, 20, (1, 1, 20)), (14, 20, (0, 0, 19)), (12, 20, (1, 0, 19))]:
            sample["steering"] = "0"*begin + "1"*length + "0"*(181-begin-length)
            r = review.metrics(sample)
            self.assertEqual(expected, (r["wardAtDrop"], r["wardAll20"], r["wardAny20"]))

    def test_no_phantom_guard(self):
        sample = trial("release3", 13)
        sample["steering"] = "4"+"0"*180
        with self.assertRaises(ValueError):
            review.metrics(sample)

    def test_steps_exclude_between_trial_resets(self):
        def row(t, x):
            pos = {f"wolf{i}{k}": str(x if k == "X" else 0) for i in range(1,4) for k in "XZ"}
            return dict(batch="new-watch", tick=str(t), **pos)
        result, = review.strides([row(0, 0), row(1, 700), row(0, 40000), row(1, 41200)])
        self.assertEqual((6, .95, 1.2, 3),
                         tuple(result[k] for k in ("steps", "mean", "maximum", "overOne")))

    def test_every_planned_start(self):
        logs = [dict(batch="new-case", args="--escort --pack-sizes 3 --course gate --offset 5 --repeat 2")]
        rows = [dict(batch="new-case", scene="gate3", run=str(i), ownerHurt="0") for i in (6, 7)]
        review.check_starts(logs, rows)
        for error in ([rows[0]], [*rows, rows[0]], [*rows[:1], dict(rows[1], scene="orbit3")]):
            with self.assertRaises(ValueError):
                review.check_starts(logs, error)

    def test_completed_server_ticks(self):
        row = dict(batch="old-clock", arm="old", scene="shield3", run="42", suite="clock")
        times = [dict(row, tick=str(t), micros="500") for t in range(180)]
        review.check_timings([row], times)
        for malformed in (times[:-1], [*times, times[-1]], [*times[:179], times[-2]],
                          [*times[:179], dict(times[-1], run="43")]):
            with self.assertRaises(ValueError):
                review.check_timings([row], malformed)

    def test_clustered_difference(self):
        starts, delta, low, high = review.paired([(7, -1), (7, -1), (8, 1), (8, 1)])
        self.assertEqual((2, "0.000", "-196.000", "196.000"), (starts, delta, low, high))


if __name__ == "__main__":
    unittest.main()
