"""Test-only variants. Never build into or copy a test jar to the plugin release directory."""
from pathlib import Path
import importlib.util
import shutil

ROOT = Path(__file__).resolve().parents[3]

# Hold the contact/route safety fixes, new passive diagnostics and settings constant.
# No branch can bypass legal/visibility/reach/cooldown checks.
NO_APPROACH = ("TrackGoal", "MeleeEntry.approach(this.pet, target, from, end, now)", "MeleeEntry.Step.NORMAL")
NO_PROOF = ("ThreatCheck", "boolean entry = app.cfg.meleeEntry &&", "boolean entry = false &&")
NO_START = ("TrackGoal", "boolean fresh = this.orderAt == now;", "boolean fresh = false;")
NO_PENDING = ("TrackGoal", "if (fighting && !blocked && !nav.hasPath() && to instanceof Mob mob)",
              "if (false && fighting && !blocked && !nav.hasPath() && to instanceof Mob mob)")
NO_RECHECK = ("TrackGoal", "if ((!fresh && this.closingAt != now - 1) ||", "if (!fresh ||")
# The prepack control re-creates the last tested binary before the two-wolf tie breaker.
# Removing the method as well as the call preserves the original bytecode and line numbers.
BEFORE = """                } else if (self && !commanded && !critical && !alert && t.entity instanceof Mob hunter
                        && Triage.protectSelf(pet, hunter, now)) {"""
AFTER = """                } else if (self && !commanded && !critical && !alert && t.entity instanceof Mob hunter
                        && (Triage.protectSelf(pet, hunter, now) || !flight && !nearbyBomb && ownerHunters == 0
                        && relief == null && hunts.size() > 1 && MeleeEntry.counter(pet, hunts.get(pet), hunter, distance, now))) {"""


def without_counter(copy):
    source = copy / "dev/trailfang/MeleeEntry.java"
    text = source.read_text(encoding="utf8")
    start = text.index("    /** Two wolves can circle")
    end = text.index("    static boolean pressing(", start)
    source.write_text(text[:start]+text[end:],encoding="utf8",newline="\n")


def before_timestamps(copy):
    # The field controls were built before chat acquired "(1 tick ago)" labels.
    # Reproduce those binaries exactly. No game loop calls the formatting code.
    source = copy / "dev/trailfang/CombatObservation.java"
    text = source.read_text(encoding="utf8")
    for field in ("moveAt", "biteAt"):
        call = ".append(age(now - " + field + "))"
        if text.count(call) != 1:
            raise RuntimeError("Update chat control")
        text = text.replace(call, "")
    end = text.index("\n    private static String age(")
    source.write_text(text[:end] + "}\n", encoding="utf8", newline="\n")


VARIANTS = {
    "repeatAI": [],
    "prepack": [("TargetAssignment", AFTER, BEFORE)],
    "early": [NO_APPROACH],                     # includes new assignment check and initial/pending steps
    "space": [NO_START, NO_PENDING, NO_PROOF],  # includes next-tick recheck of the close approach
    "skip": [NO_RECHECK],                       # check fresh orders only
    "native": [NO_PROOF],                       # original monster path query
    "queue": [NO_PENDING],                      # wait for path budget without a short step
}


def build(work, name):
    folder = Path(work).resolve()
    spec = importlib.util.spec_from_file_location("component_build", ROOT / "scripts/build.py")
    script = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(script)
    copy = folder / "src"
    shutil.copytree(script.SRC_DIR, copy)
    before_timestamps(copy)
    if name == "prepack":
        without_counter(copy)
    for source, old, new in VARIANTS[name]:
        file = copy / "dev/trailfang" / (source + ".java")
        text = file.read_text(encoding="utf8")
        if text.count(old) != 1:
            raise RuntimeError("Test variant needs updating: " + source)
        file.write_text(text.replace(old, new), encoding="utf8", newline="\n")
    script.SRC_DIR = copy
    script.BUILD_DIR = folder / "build"
    script.CLASSES_DIR = script.BUILD_DIR / "classes"
    script.RELEASES_DIR = folder / "temporary"
    script.main()
    return script.BUILD_DIR / script.JAR_NAME
