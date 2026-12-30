"""TrailFang 3.90.0 terrain comparison. Each suite uses a separate disposable Paper world."""
import argparse
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import subprocess
import sys

HERE = Path(__file__).resolve().parent

# Same lane order, directions, release times and crop selection on both releases.
# Paper's ignition and mob decisions are not replayed between the two servers.
SUITES = {
    "choices": (8, 4, "--trace", """
        NATURALGAP ASKAROUND FARAROUND NEEDGAP STOPGAP RESTGAP"""),
    "lunge": (8, 5, "--trace", """
        LUNGEROOM LUNGEOPEN LUNGEWOUND LUNGEARMED LUNGESELF LUNGECROWD LUNGEEDGE LUNGESTEP"""),
    "sweep": (8, 4, "--trace", """
        BOMBCALM BOMBFRONT BOMBSELF BOMBMATE BOMBTURN BOMBNAME BOMBWALL BOMBSIT"""),
    "fuses": (8, 4, "", """
        FRONTFUSE REARFUSE CHASEFUSE TEAMFUSE CHARGEFRONT NEARFUSE POWERFUSE
        QUICKFUSE TINYFUSE LATEFUSE HOLDFUSE DROPFUSE SHIELDFUSE WALLFUSE
        NAMEFUSE SITFUSE WEAKFUSE CANCELFUSE TWOFUSES"""),
    "stalk": (16, 8, "--trace", "FRONTFUSE REARFUSE CHASEFUSE TEAMFUSE CHARGEFRONT"),
    "rough": (8, 4, "--trace", """
        LEVEL TREADS STEEPS ROLLING LAYERED SHALLOWSLAB HATCHES PANELS
        GATEHOUSE SALOON LOCKEDLEAF RODROW RODBAR SPIRES CAVEROAD DINNER
        CRAGS SLOPECHASE DROPSILL"""),
    "winter": (8, 4, "--trace", "SNOWPAD SNOWPAIR SNOWDEEP SNOWLEVEL ICICLE LOWICICLE"),
    "ground": (8, 4, "--trace", """
        COALS HOTPAIR EMBER CAMP BRAMBLE HOTROOF WEAKPAWS LOWCOAL
        LOWEMBER SLOWCOAL FIRELINE LAVASLOT HOTWIDE BURNWALL HOTTURN HOTCHASE
        COALCHANGE COALSHUT SHORTPAD MIXTRAIL"""),
    "mixed": (8, 4, "--trace", """
        ANGLEDPAIR ANGLEDHATCH ANGLEDPEAK SKIRT MOVETRAIL PACKCOAL PACKCRAGS PACKHATCH
        LOWSOUL SOULFLAME FROSTED SHORTPOST TIGHTROD RODGATE SOULPIT DOORSLAM
        DANGLING SPILLPAD COLLAPSEPAD COLDPAWS"""),
    "spread": (8, 6, "--trace", """
        BRUSHFIRE FIREBANK FIREPASS GRASSFIRE LAVAFAN LAVAFALL LAVARUN LAVAPASS
        LAVARISE LAVASEAM FLASHOVER LAVAHEAD LAVASTEP LAVACHUTE FIRERIDGE"""),
    "nether": (8, 4, "--trace --nether", """
        LAVAFAN LAVARUN LAVAFALL LAVAPASS LAVAHEAD LAVASTEP LAVAPLAIN LAVAVALLEY
        LAVASURGE"""),
    "heat": (8, 2, "--trace", """
        FIRE SOURCE FLOW BANK PIT CURTAIN FLAME DIKE
        SPILL TRICKLE FALLING SPLASH DRIFTING RUNFIRE RUNFLOW FOOTSTEP
        UNDERFOOT"""),
    "steps": (8, 2, "--trace", """
        STEP LOW DOUBLE STAIR SLABLIP SLABRISE TOPSLAB SNOWSTEP
        THINSTONE STAIRWAY BEND NARROWSTEP LOWCEILING HIGH JUMP TWO
        TOOWIDE CHIN CLOSED UP DOWN HALF TWICE OFFSET
        ZIG"""),
    "changes": (8, 2, "--trace", """
        IGNITE POUR GUSH SCORCH FLASH FAULT TSUNAMI SPARK
        BROKEN BREACH LATEHOLE SHUT WALLSPARK RIMSPARK HEATSPARK"""),
    "route": (8, 1, "--offset 200", """
        FLATROAD BACKTRACK FORKPAD SIDELIP ROOFLIP DOGLEG RISER TURNPIER
        SIDEWALK TRENCH SWITCHBANK STONEPASS WINDING BARRICADE UNDERPASS BLINDEND
        BURNPIT RETURNING NOBRIDGE RIVERBED RIDGES FORKCHASE HUNTPIER WALKFORK
        FORKRETURN AIRRETURN MOVEBRIDGE PACKPIERS PACKTREK CURVEDBANK LOWGATE TIPTOE
        ALPINE QUARRY LAVAARCH FOUNDRY SPIRALHILL BURIED LOSTLIP CRUMBLE
        CLIFFTRAIL LANDSLIDE CANOPY LOWARCH OVERGAP LIPSTAIR BRANCHCUT SHIFTROOF
        SPLITRAMP NARROWLAVA TRAPPIER WALKAROUND NEWBRIDGE DOWSE UNSEAL LATEPIER
        HOTSWAP CARPET TWINLEVEL LIPWALL HIGHBANK LOWBANK BANKTURN SHORTBANK
        FIERYBANK CLOSEDBANK EAVES DEEPROOF RAISEDCOVER"""),
    "nature": (12, 10, "--offset 200", """
        GROVE GULLY"""),
    "reserve": (8, 3, "--trace", """
        BERRYROOF LOWCANYON COALROSE WOUNDED RESERVE NARROWPAIR COALPOOL LOWBERRY
        CROOKED HALFDOOR LOWPANEL"""),
    "surprises": (8, 4, "--offset 80 --trace", """
        FIRENEAR FIRESQUEEZE FIREWIND FIRECROSS LAVASKEW LAVARAIN LAVACREST LAVADROP"""),
    "falls": (8, 4, "--offset 80 --trace --nether", """
        LAVASKEW LAVARAIN LAVACREST LAVADROP"""),
    "wild": (12, 10, "--offset 700", """
        GROVE GULLY"""),
}

# Additional checks, not included in the default comparison.
CONTROLS = {
    "idle": (8, 4, "--trace", "IDLEWALK IDLERISE IDLEPIT IDLEQUEUE FOLLOWRISE"),
    "defense": (8, 6, "--trace", "ARCHER RAIDER CROSSFIRE BOWGUARD TRIO"),
    "sticky": (16, 6, "--trace", "TAGCHASE TAGFRONT TAGPOWER"),
    "shields": (8, 4, "", """
        CALMFREE CALMHELD CALMSTART CALMBLOCK LITFREE LITHELD LITSTART LITBLOCK LITLOWER LITTURN"""),
    "raised234": (12, 8, "--offset 234 --fixed-crop --trace --raised-fire", "FIREGULLY"),
    "raised257": (12, 8, "--offset 257 --fixed-crop --trace --raised-fire", "LAVAGULLY"),
    "stroll": (8, 4, "--trace", "RESTDRY RESTFIRE RESTLAVA RESTIGNITE RESTEDGE"),
    # Repeat the ten ignition layouts and two hot crossings with a disjoint set of starts.
    "repeatfire": (8, 10, "--offset 1000 --trace", """
        BRUSHFIRE FIREBANK FIREPASS GRASSFIRE FLASHOVER FIRERIDGE FIRENEAR
        FIRESQUEEZE FIREWIND FIRECROSS LAVAPASS LAVADROP"""),
    "chase": (8, 10, "--offset 1300 --chase-window", "SLOPECHASE HOTCHASE"),
    "road": (8, 3, "--trace", "ROADPLAIN ROADRIDGE ROADHATCH ROADDOORS ROADCOAL ROADROCK ROADMIX ROADTURN"),
    "hills": (8, 3, "--trace", "ROADBUMPS ROADHILL ROADWAVE ROADCLIFF"),
    "road20": (8, 1, "--rate 20 --offset 6000 --trace", """
        ROADPLAIN ROADRIDGE ROADHATCH ROADDOORS ROADCOAL ROADROCK ROADMIX ROADTURN
        ROADBUMPS ROADHILL ROADWAVE ROADCLIFF"""),
    "wave": (12, 10, "--offset 5000 --trace --trace-lane 5", "ROADWAVE"),
    "seam": (8, 10, "--offset 80 --trace --trace-lane 6", "LAVASEAM LAVAFAN LAVARUN LAVAHEAD"),
    "sparks": (8, 10, "--offset 3100 --trace", "LAVABRUSH LAVACUT LAVAWOODS"),
    "ditch": (12, 10, "--offset 3300 --trace", "LAVAWOOL LAVAPLANKS LAVASTONE"),
    "windbank": (12, 10, "--offset 2438 --fixed-crop --trace", "FIREGULLY"),
    "woodbank": (12, 10, "--offset 723 --fixed-crop --trace", "FIREGULLY"),
    "gully228": (12, 10, "--offset 228 --fixed-crop --trace", "FIREGULLY"),
    "crosswind": (12, 10, "--offset 2438 --fixed-crop --trace --trace-lane 1", "CROSSGULLY"),
    "twice": (12, 10, "--offset 2438 --fixed-crop --trace --trace-lane 4 --bank-fire", "CROSSGULLY"),
    "approach": (8, 8, "--trace --trace-lane 7", "FLOORCUT FLOORFIRE FLOORLAVA"),
    "lastbank": (8, 8, "--offset 2447 --fixed-crop --trace", "FIREGROVE FIREGULLY"),
    "packfire": (8, 4, "--offset 1600 --heat-pack --trace",
                 "BRUSHFIRE FIRENEAR FIRESQUEEZE FIREWIND LAVAFAN LAVARUN LAVAHEAD LAVADROP"),
    "packnether": (8, 4, "--offset 1600 --heat-pack --trace --nether", "LAVAPLAIN LAVASURGE LAVARAIN LAVADROP"),
    # An unforced walk, then a path picked once before the source appears.
    # No position or velocity is forced in either group.
    **{"packhead"+str(i):(8, 10, f"--offset {i} --heat-pack --trace --trace-lane 3 --pack-trace-all", "LAVAHEAD")
       for i in (1616,1696,1776,1856)},
    **{"walkflow"+("" if i==8200 else str(i)):
       (10, 10, f"--offset {i} --heat-pack --trace --trace-lane 3 --pack-trace-all --lead-stroll", "LAVAHEAD")
       for i in (8200,9200,10200,11200)},
    **{"walkpace"+str(i):
       (10, 10, f"--offset {i} --heat-pack --trace --trace-lane 3 --pack-trace-all --lead-stroll --walking-pace", "LAVAHEAD")
       for i in (8200,9200,10200,11200)},
    "walknormal": (10, 10, "--offset 13200 --rate 20 --heat-pack --trace --trace-lane 3 --pack-trace-all "
                   "--lead-stroll --walking-pace", "LAVAHEAD"),
    "drystep": (8, 4, "--nether --dry-owner --trace", "LAVASTEP"),
    "drycrest": (8, 4, "--offset 80 --nether --dry-owner --trace", "LAVACREST"),
    "throat": (8, 10, "--offset 200 --trace --trace-lane 6", "NARROWLAVA DOWSE"),
    "chicane": (8, 5, "--offset 300 --trace", "BARRICADE FOUNDRY LAVAARCH FIERYBANK"),
    "wildheat": (12, 10, "--offset 700 --trace", "FIREGROVE LAVAGROVE FIREGULLY LAVAGULLY"),
    "natureheat": (12, 10, "--offset 200 --trace", "FIREGROVE LAVAGROVE FIREGULLY LAVAGULLY"),
    # Use a separate range for the last check, after the four fixed replays.
    "verifyland": (12, 10, "--offset 2400", "GROVE GULLY"),
    "verifyheat": (12, 10, "--offset 2400 --trace", "FIREGROVE LAVAGROVE FIREGULLY LAVAGULLY"),
    "litter": (8, 8, "--offset 253 --fixed-crop --trace", "FIREGULLY"),
    "sideflow": (8, 8, "--offset 236 --fixed-crop --trace", "LAVAGULLY"),
    "wateredge": (8, 8, "--offset 795 --fixed-crop --trace", "FIREGULLY"),
    "dryedge": (8, 8, "--offset 766 --fixed-crop --trace", "FIREGULLY"),
    "airbank": (8, 8, "--offset 760 --fixed-crop --trace", "FIREGULLY"),
    "lipfire": (12, 8, "--offset 253 --fixed-crop --trace --trace-lane 11", "RUSHGULLY"),
    "pawtest": (8, 8, "--trace", "PAWOPEN PAWLEDGE PAWNOTCH"),
    "air": (8, 3, "--trace", "WIDEFIRE WIDELAVA WIDEBREAK WIDECLOSE"),
    "lateair": (8, 8, "--trace", "WIDEFLARE WIDEPOUR"),
    "corner": (8, 4, "--trace", "WIDESPARK WIDEDRIP"),
    "midcorner": (8, 8, "--trace", "WIDECINDER WIDESTREAM"),
    "takeoff": (8, 4, "--trace", "WIDEIGNITE WIDEBUCKET"),
    "descent": (8, 4, "--trace", "EDGESHORT EDGEDEEP EDGESIDE EDGELOW"),
    "rims": (8, 4, "--trace", "RIMUP RIMSHIFT RIMFIRE RIMLAVA RIMROOF RIMWIDE RIMBREAK RIMIGNITE RIMPOUR"),
    "air20": (8, 1, "--rate 20 --offset 2000 --trace --trace-lane 5",
              "WIDEFIRE WIDELAVA WIDEFLARE WIDEPOUR"),
    "atlas1": (8, 1, "", "LADDER LADDERDOWN VINES TOWER HOUSE MAZE BIGMAZE GAP3 PIERS3 DROPGAP DIVE PLAINFAR"),
    "atlas2": (8, 1, "", "LIFT BUBBLE SWITCHBACKS RAVINE CAVE TRAPDOOR SHALLOWDIVE LADDERCUT LADDERHUNT CAVEPACK MINE SEALED"),
    "nojump": (8, 2, "--ground-only", "COALS HOTPAIR HOTROOF BRAMBLE PANELS LOWEMBER CRAGS"),
    "nowalk": (8, 2, "--avoid-weak", "COALS HOTPAIR HOTROOF LOWCOAL WEAKPAWS CAMP BRAMBLE"),
    "legacy": (8, 2, "--old-routes", "LEVEL COALS HOTROOF TREADS PANELS MIXTRAIL"),
    "budget": (8, 2, "--local-scans 1 --path-limit 1",
               "LEVEL TREADS CRAGS PACKHATCH PACKCRAGS HOTPAIR HOTROOF COALCHANGE SPILLPAD"),
    "normal": (8, 1, "--rate 20 --trace", "LEVEL TREADS HATCHES PANELS SPIRES CRAGS MIXTRAIL HOTPAIR HOTROOF"),
    "slowfire": (8, 1, "--rate 20 --trace", "FIREPASS LAVAFAN LAVAPASS LAVACHUTE FIREWIND LAVARAIN"),
    "slownether": (8, 1, "--rate 20 --trace --nether", "LAVARUN LAVASURGE LAVAVALLEY LAVAPASS"),
    "timing": (8, 4, "--timing", "LEVEL TREADS ROLLING HATCHES COALS HOTROOF MIXTRAIL CRAGS LOCKEDLEAF PACKCRAGS"),
}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("paper", type=Path)
    parser.add_argument("jar", type=Path)
    parser.add_argument("out", type=Path)
    parser.add_argument("--jobs", type=int, choices=(1, 2, 3), default=1)
    parser.add_argument("--suites", help="Comma-separated group names. Default: " + ",".join(SUITES)
                        + ". Optional: " + ",".join(CONTROLS))
    args = parser.parse_args()
    available = SUITES | CONTROLS
    names = args.suites.split(",") if args.suites else list(SUITES)
    if len(set(names)) != len(names) or not set(names) <= available.keys():
        parser.error("Unknown or duplicate group")
    if "timing" in names and args.jobs != 1:
        parser.error("Use a single server for the timing measurement")
    if not args.jar.is_file() or not (args.paper / "eula.txt").is_file():
        parser.error("Expected a plugin jar and an initialized Paper runtime")
    for name in names:
        if (args.out / name).exists():
            parser.error(f"Choose a clean output directory. {name} already exists")
    args.out.mkdir(parents=True, exist_ok=True)

    def run(name):
        repeat, cycles, flags, scenes = available[name]
        opts = flags.split()
        if "--rate" not in opts:
            opts += ["--rate", "80"]
        command = [sys.executable, "-B", HERE / "run.py", args.paper, args.jar, args.out / name,
                   ",".join(scenes.split()), "--repeat", str(repeat), "--cycles", str(cycles), *opts]
        print(f"Starting {name} ({repeat * cycles * len(scenes.split())} trials)", flush=True)
        with (args.out / (name + ".log")).open("xb") as log:
            subprocess.run(command, stdout=log, stderr=subprocess.STDOUT, check=True)
        print(f"Complete {name}", flush=True)

    with ThreadPoolExecutor(max_workers=args.jobs) as workers:
        # Keep independent measurements running even if another arena fails.
        pending = [workers.submit(run, name) for name in names]
    for task in pending:
        task.result()


if __name__ == "__main__":
    main()
