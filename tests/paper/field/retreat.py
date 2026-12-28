"""Paired combat and holdout trials for TrailFang 3.84.3, with unseeded controls."""
import argparse
from hashlib import sha256
from pathlib import Path
import subprocess
import sys

from entry import BATCHES, DUELS

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
HUSKS = BATCHES["paired"].scenes
GROUP = BATCHES["cross"].scenes
MIXED = BATCHES["squad"].scenes


def trial(scenes, lanes, cycles, offset, rate, ticks, seed=None, first=41, stride=311,
          layout=None, opening=None, split=None, flags="", mount="paired"):
    options = [scenes, "--repeat", str(lanes), "--cycles", str(cycles), "--offset", str(offset),
               "--rate", str(rate), "--decisions", "--mount", mount, "--observe", str(ticks)]
    if seed is not None:
        waves = len(scenes.split(","))*cycles
        options.extend(["--actor-seed", str(seed), "--wave-ids", ",".join(str(first + i*stride) for i in range(waves))])
    if layout is not None:
        options.extend(["--layout", str(layout)])
    if opening is not None:
        options.extend(["--opening", str(opening), "--split-tick", str(split)])
    return options + flags.split()


def release(version):
    return {"83":"3.83.0", "84":"3.84.3"}[str(version)]


def original(rate=80, ticks=241):
    return trial("AXECHASE", 32, 10, 3000, rate, ticks, 20261233, 976, 192, 3014, 3020, 111)


CASES = {
    "replay": original(),
    "replay20": original(20),
    "long": original(ticks=581),
    "pin": trial("AXENOOK,AXECLOSE,AXENOPAD", 12, 4, 86000, 80, 161, 8471),
    "box": trial("AXEBOX,AXENEAR,AXESEALED", 12, 4, 88000, 80, 161, 8473),
    "pass": trial("AXEPASS,AXEGATE", 16, 6, 87300, 80, 241, 8472),
    "other": trial("AXECHASE", 32, 10, 3000, 80, 241, 20261228, 465, 192, 3014),
    "paired": trial(HUSKS, 24, 6, 2000, 90, 201, 8401),
    # Start the sprint wave on the same world tick as "paired", with no earlier fights.
    "sprint": trial("HUSKSPRINT", 24, 6, 2000, 90, 201, 8401, 2218, flags="--lead 1806"),
    "noentry": trial("AXEBOX,AXEPASS,HUSKCHASE,HUSKPAIR", 12, 3, 89600, 85, 201, 8474, flags="--old-entry"),
    "norescue": trial("AXEBOX", 12, 2, 88000, 80, 161, 8473, flags="--no-rescue"),
    "fast": trial("HUSKSPRINT,HUSKCHASE,HUSKPAIR", 12, 3, 17400, 80, 201, 8423, flags="--attack-ticks 10"),
    "slow": trial("HUSKSPRINT,HUSKCHASE,HUSKPAIR", 12, 3, 81400, 80, 301, 8424, flags="--attack-ticks 30"),
    "mixed": trial(MIXED, 16, 5, 3000, 80, 241, 8402),
    "cross": trial(GROUP, 16, 8, 51234, 90, 321, 8403),
    "patrol": trial(BATCHES["patrol"].scenes, 16, 4, 4000, 80, 201, 8404),
    "low": trial("HUSKMOAT,HUSKBAR,HUSKBRIDGE,HUSKSTEP,HUSKWALL,HUSKLOW",
                 12, 4, 12063, 80, 241, 8405, flags="--path-limit 1 --local-scans 1"),
    "real": trial(HUSKS, 12, 3, 85340, 20, 201, 8451),
    "realmix": trial("AXECHASE,HUSKPAIR,HUSKGROUP,HUSKFLANK,ZOMBIECHASE", 16, 3, 75040, 20, 301, 8452),
    "open": trial(HUSKS, 24, 6, 2000, 90, 201),
    "natural": trial(MIXED, 16, 5, 3000, 80, 241),
    "uncross": trial(GROUP, 16, 8, 51234, 90, 321),
    "free20": trial(HUSKS, 12, 3, 71234, 20, 201),
    "spawn": trial(HUSKS, 12, 4, 90200, 80, 201, mount="original"),
    "spawnmix": trial(MIXED, 12, 4, 90500, 80, 241, mount="original"),
    "axefield": trial("AXECHASE", 32, 10, 40000, 85, 321, 8453),
    "angles": trial("AXECHASE", 32, 10, 51000, 85, 321, 8454, 90, 253),
    "late": trial("AXECHASE", 32, 10, 67000, 85, 321, 8455, 310, 259),
    "mix2": trial(MIXED, 16, 5, 76000, 90, 241, 8456, 84, 231),
    "cross2": trial(GROUP, 16, 8, 91000, 90, 321, 8457, 292, 255),
    "paired2": trial(HUSKS, 24, 6, 120000, 90, 201, 8458, 211, 233),
}

SYNC = ("paired", "paired2", "mixed", "mix2", "cross", "cross2", "real", "realmix", "low", "noentry", "sprint", "patrol")
CASES.update({"sync_" + case: CASES[case] + ["--ambient-time", "0"] for case in SYNC})
CASES["voice"] = CASES["sprint"] + ["--ambient-time", "30"]
CASES["warm"] = CASES["sprint"] + ["--ambient-time", "53"]
CASES["injured"] = trial("HUSKLOW", 16, 6, 3000, 80, 241, 8402, flags="--ambient-time 0")
CASES["initial"] = CASES["injured"] + ["--start-wounded"]
WEAPONS = "RIDERSPEAR,RIDERPACK,RIDERHUNT,RIDERRUN,PIGSPEAR,PIGPACK,PIGHUNT,PIGRUN"
SPEARS = {
    "spears": trial(WEAPONS, 12, 6, 15320, 80, 361, 8521, 49, 311, flags="--ambient-time 0"),
    "spears2": trial(WEAPONS, 12, 5, 25560, 80, 361, 8522, 177, 216, flags="--ambient-time 0"),
    "spear20": trial(WEAPONS, 10, 2, 37800, 20, 301, 8523, 72, 247, flags="--ambient-time 0"),
    "spearfree": trial(WEAPONS, 12, 3, 48000, 80, 321),
    "line": trial("RIDERLINE,PIGLINE", 16, 4, 18000, 80, 361, 8524, 49, 273, flags="--ambient-time 0"),
    "nether": trial("PIGSPEAR,PIGPACK,PIGHUNT,PIGRUN,PIGLINE", 8, 4, 44770, 80, 361, 2222,
                    flags="--ambient-time 0 --nether --release-gap 128"),
    "blade": trial("RIDERBLADE,PIGBLADE,FOOTSPEAR", 12, 4, 15320, 80, 361, 8521, 49, 311,
                   flags="--ambient-time 0"),
    "tip": trial("RIDERTIP,PIGTIP", 12, 4, 59700, 80, 301, 8530, 101, 301, flags="--ambient-time 0"),
    "spearoff": trial("RIDERHUNT,PIGHUNT,RIDERPACK,PIGPACK", 12, 2, 61200, 80, 301, 8531,
                      flags="--ambient-time 0 --old-entry"),
    "charge": trial("RIDERRUN,PIGRUN", 16, 6, 68800, 80, 321, 8532, 195, 291, flags="--ambient-time 0"),
    "flanks": trial("PIGLURE,PIGWING,PIGREAR", 16, 8, 92000, 80, 361, 8533, 204, 297,
                    flags="--ambient-time 0"),
    "drops": trial("PIGDROP,PIGDIVE", 12, 7, 92400, 80, 241, 8534, 222, 261,
                   flags="--ambient-time 0"),
    "plunge": trial("PIGPLUNGE,PIGWOUND", 12, 7, 92652, 80, 241, 8535, 127, 282,
                    flags="--ambient-time 0"),
    "edge": trial("PIGEDGE,PIGEDGELOW", 12, 7, 92904, 80, 241, 8536, 210, 262,
                  flags="--ambient-time 0 --sensor-seed 8227"),
    "passing": trial("PIGSCREEN,PIGMATE,PIGBUSY,RIDERSCREEN,RIDERMATE,RIDERBUSY", 12, 5,
                     93660, 85, 321, 8541, 231, 330, flags="--ambient-time 0 --sensor-seed 961"),
}
SPEARS["closing"] = SPEARS["charge"] + ["--run-ticks", "36", "--run-speed", "0.27"]
SPEARS["away"] = SPEARS["charge"] + ["--run-ticks", "24", "--run-speed", "-0.20"]
for options in SPEARS.values():
    options.append("--owner-motion")
CASES.update(SPEARS)
# A wolf died in this unseeded layout. Hold geometry and the original unarmoured
# knockback resistance constant while sampling two independent sets of actors.
CASES["plain905"] = trial("AXECHASE", 32, 10, 90500, 90, 311, 47851, 144, 222, 90539,
                          flags="--ambient-time 0 --plain-axe")
CASES["repeat905"] = trial("AXECHASE", 32, 10, 99300, 85, 361, 48712, 312, 197, 90539,
                           flags="--ambient-time 0 --plain-axe")

CONTROL = ("paired", "paired2", "mixed", "mix2", "cross", "cross2", "real", "realmix",
           "replay", "other", "axefield", "angles", "late", "pass", "pin", "box", "low", "patrol",
           "sprint", "noentry", "slow", "fast", *("sync_" + name for name in SYNC), "voice", "warm", "injured", "initial")
REGRESSION = {"guard": BATCHES["guard"].args("82")}
REGRESSION["calibration"] = ["IRONCHECK,GOLDCHECK", "--repeat", "13", "--cycles", "5", "--rate", "80"]
REGRESSION["pace"] = ["IRONPACE,GOLDPACE", "--repeat", "24", "--cycles", "3", "--rate", "80"]
REGRESSION["gravity"] = ["GOLDFALL", "--repeat", "12", "--cycles", "5", "--rate", "80"]
REGRESSION.update({name: DUELS[name].split() for name in ("body", "defense", "group6", "group18")})
MOBS = {}
for hour in ("6", "18"):
    base = REGRESSION["group" + hour] + ["--mob-moves"]
    MOBS["free" + hour + "h"] = base
    for i in range(3):
        MOBS[f"day{hour}_{i}"] = base + ["--mob-seed", str(8612 + 97*i)]
REGRESSION.update(MOBS)
CONTROL += tuple(MOBS) + tuple(SPEARS) + ("plain905", "repeat905")


def script(name):
    return HERE.parent / "duel/run.py" if name in REGRESSION and name not in ("guard", "calibration", "pace", "gravity") else HERE / "run.py"


def jobs(names=None, mode="both"):
    for name in names or [*CASES, *REGRESSION]:
        versions = ["83", "84"] if mode in ("both", "all") else [mode]
        if mode == "all" and name in CONTROL:
            versions.append("aa")
        for v in versions:
            version = "84" if v == "84" else "83"
            yield name, v, version, CASES[name] if name in CASES else REGRESSION[name]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("paper", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("cases", nargs="*")
    parser.add_argument("--version", choices=["83", "84", "aa", "both", "all"], default="both",
                        help="aa repeats 3.83.0, all adds a 3.83.0 repeat on CONTROL jobs")
    parser.add_argument("--list", action="store_true")
    opts = parser.parse_args()
    if unknown := set(opts.cases) - set(CASES) - set(REGRESSION):
        parser.error("Unknown cases " + ", ".join(sorted(unknown)))
    for name, v, version, flags in jobs(opts.cases, opts.version):
        path = ROOT / f"releases/TrailFang-{release(version)}.jar"
        target = opts.output / f"{name}-{v}"
        print(target.name, path.name, *flags, flush=True)
        if not opts.list:
            if target.exists():
                parser.error(f"Use an empty destination for {target.name}")
            subprocess.run([sys.executable, "-B", script(name), opts.paper, path, target, *flags],
                           check=True, stdout=subprocess.DEVNULL)
            if name in REGRESSION and name not in ("guard", "calibration", "pace", "gravity"):
                (target / "jar.sha256").write_text(sha256(path.read_bytes()).hexdigest()+"\n", encoding="ascii")


if __name__ == "__main__":
    main()
