"""Paper runs with matched, delayed owner responses to visible spear approaches."""
import argparse
from pathlib import Path
import subprocess
import sys

import collect
import stride
from retreat import trial

HERE = Path(__file__).resolve().parent
SCENES = ",".join(s + k for k in ("SPEAR", "RUN", "PACK", "SCREEN", "MATE", "BUSY")
                  for s in ("PIG", "RIDER"))
EXPERIMENTS = {
    "normal": ("normal", ("prior", "full", "again", "repeat", "selfonly", "norun", "immediate", "noarc", "previous", "draft")),
    "hold": ("hold", ("prior", "full")),
    "walk": ("walk", ("prior", "full", "again", "repeat", "norun", "selfonly", "noarc", "previous", "draft")),
    "late": ("late", ("prior", "full")),
    "realtime": ("normal", ("prior", "full")),
    "validation": ("normal", ("prior", "full", "previous", "draft")),
    "validationWalk": ("walk", ("prior", "full", "previous", "draft")),
    "live": ("normal", ("prior", "full")),
    "liveWalk": ("walk", ("prior", "full")),
    "reserve": ("normal", ("prior", "full", "again", "repeat")),
    "reserveWalk": ("walk", ("prior", "full", "again", "repeat")),
}
PREVIEW = {"previous": "3.84.1", "draft": "3.84.2"}


def flags(label):
    profile, _ = EXPERIMENTS[label]
    if label in ("reserve", "reserveWalk"):
        return trial(SCENES, 24, 1, 182900, 20, 321, 13117, 245, 437,
                     flags="--ambient-time 0 --sensor-seed 6841 --owner-motion --owner-dodge " + profile)
    if label in ("validation", "validationWalk", "live", "liveWalk"):
        # Repeat the exact same layouts and reaction sequences at normal tick rate.
        rate = 20 if label.startswith("live") else 80
        return trial(SCENES, 12, 2, 134900, rate, 321, 9413, 174, 367,
                     flags="--ambient-time 0 --sensor-seed 2471 --owner-motion --owner-dodge " + profile)
    if label == "realtime":
        return trial(SCENES, 12, 1, 131400, 20, 281, 8711, 212, 273,
                     flags="--ambient-time 0 --sensor-seed 5321 --owner-motion --owner-dodge normal")
    return trial(SCENES, 12, 4, 128500, 85, 321, 8739, 188, 311,
                 flags="--ambient-time 0 --sensor-seed 5597 --owner-motion --owner-dodge " + profile)


def jobs():
    for label, (_, modes) in EXPERIMENTS.items():
        for mode in modes:
            yield label+"-"+mode, label, mode, flags(label)


def run(paper, scratch, requested):
    for job, label, mode, args in jobs():
        if requested and job not in requested:
            continue
        jar = (collect.ROOT / f"releases/TrailFang-{PREVIEW[mode]}.jar" if mode in PREVIEW
               else stride.build(scratch, mode))
        print(job, stride.v.digest(jar), flush=True)
        subprocess.run([sys.executable, "-B", collect.ROOT / "tests/paper/field/run.py",
                        paper, jar, scratch/job, *args], check=True, stdout=subprocess.DEVNULL)


if __name__ == "__main__":
    if not __debug__:
        raise RuntimeError("Run without -O")
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("paper", type=Path)
    parser.add_argument("scratch", type=Path)
    parser.add_argument("--only", choices=[k[0] for k in jobs()], nargs="+")
    options = parser.parse_args()
    run(options.paper, options.scratch, options.only)
