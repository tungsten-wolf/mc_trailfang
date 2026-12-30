"""Run a field or adventure probe with an isolated copy of an initialized Paper 26.4 runtime."""
import argparse
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import zipfile

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))
from lanes import PROPERTIES


def run(args):
    home = HERE.parent / "adventure" if args.adventure else HERE
    source = args.jar.resolve()
    out = args.out.resolve()
    out.mkdir(exist_ok=False, parents=True)
    log = out / "server.log"
    with tempfile.TemporaryDirectory(prefix="paper-", dir=out, ignore_cleanup_errors=True) as temp:
        root = Path(temp)
        # The release directory can be rebuilt while tests are running. Use
        # the same snapshot for overrides, discovery restarts and the server.
        jar = root / "under-test.jar"
        shutil.copyfile(source, jar)
        for folder in ("libraries", "versions", "cache"):
            shutil.copytree(args.paper / folder, root / folder)
        server = args.paper / "server.jar"
        shutil.copyfile(server if server.exists() else args.paper / "paper.jar", root / "server.jar")
        shutil.copyfile(args.paper / "eula.txt", root / "eula.txt")
        (root / "plugins").mkdir()
        restart = args.scenes in ("ARCHIVEHOME", "DISCOVERHOME")
        discover = args.scenes == "DISCOVERHOME"
        contact_control = getattr(args, "body_control", None)
        bare = contact_control == "paper"
        if not discover and not bare:
            shutil.copyfile(jar, root / "plugins/TrailFang.jar")
        overrides = []
        wild = [s.endswith(("_WILD", "_NEAR")) and s.startswith("FLOOD_") for s in args.scenes.split(",")]
        if any(wild):
            if not all(wild):
                raise ValueError("Wild guards and ordinary guards require separate servers")
            overrides.append(("  wild:\n    enabled: false", "  wild:\n    enabled: true"))
        if contact_control == "brake":
            overrides.append(("edge-knockback: true", "edge-knockback: false"))
        if getattr(args, "ground_only", False):
            overrides.append(("gap-jump: true", "gap-jump: false"))
        if getattr(args, "avoid_weak", False):
            overrides.append(("weak-ground: true", "weak-ground: false"))
        if getattr(args, "path_limit", None) is not None:
            overrides.append(("paths-per-tick: 14", f"paths-per-tick: {args.path_limit}"))
        if getattr(args, "old_routes", False):
            overrides.append(("route-search: true", "route-search: false"))
        if getattr(args, "attack_ticks", None) is not None:
            overrides.append(("attack-interval-ticks: 18", f"attack-interval-ticks: {args.attack_ticks}"))
        if getattr(args, "old_entry", False):
            overrides.append(("melee-entry: true", "melee-entry: false"))
        if getattr(args, "no_rescue", False):
            overrides.append(("emergency-rescue: true", "emergency-rescue: false"))
        if args.disabled:
            overrides.extend([("adaptive-teleport: true", "adaptive-teleport: false"),
                              ("arrow-dodge-mode: aware", "arrow-dodge-mode: 'off'"),
                              ("gap-jump: true", "gap-jump: false")])
        limit = getattr(args, "local_scans", None)
        if limit is not None:
            overrides.append(("max-local-scans-per-tick: 24", f"max-local-scans-per-tick: {limit}"))
        if overrides:
            with zipfile.ZipFile(jar) as plugin:
                config = plugin.read("config.yml").decode("utf8")
            for before, after in overrides:
                if config.count(before) != 1:
                    raise RuntimeError("Unknown default " + before)
                config = config.replace(before, after)
            (root / "plugins/TrailFang").mkdir()
            (root / "plugins/TrailFang/config.yml").write_text(config, encoding="utf8")
            if limit is not None:
                (out / "scan-limit.txt").write_text(str(limit) + "\n", encoding="ascii")
        (root / "config").mkdir()
        # Keep the bundled sampler out of disposable accelerated and timing
        # runs. A sampler exception must never be mistaken for a valid trial.
        (root / "config/paper-global.yml").write_text(
            "update-checker:\n  enabled: false\nspark:\n  enabled: false\n", encoding="ascii")
        properties = PROPERTIES.replace("max-players=1", "max-players=200")
        if getattr(args, "survey_seed", None) is not None:
            properties = properties.replace("level-seed=78540\n", f"level-seed={args.survey_seed}\n")
        (root / "server.properties").write_text(properties
            + "online-mode=false\nenforce-secure-profile=false\nspawn-monsters=false\n", encoding="ascii")
        libs = [*root.glob("versions/26.4/*.jar"), *root.glob("libraries/**/*.jar")]
        (root / "compile.args").write_text('-cp "' + os.pathsep.join(p.as_posix() for p in libs) + '"', encoding="utf8")
        subprocess.run(["javac", "-J-Dfile.encoding=UTF-8", "-encoding", "UTF-8", "--release", "25",
                        "-proc:none", "@compile.args", "-d", "classes", HERE.parent / "raid/probe/Fake.java",
                        *sorted((home / "probe").glob("*.java"))], cwd=root, check=True)
        with zipfile.ZipFile(root / "plugins/Probe.jar", "w") as z:
            if discover or bare:
                descriptor = (home / "paper-plugin.yml").read_text(encoding="utf-8")
                z.writestr("paper-plugin.yml", descriptor.replace("required: true", "required: false"))
            else:
                z.write(home / "paper-plugin.yml", "paper-plugin.yml")
            if any(k.endswith(("GROVE","GULLY")) for k in args.scenes.split(",")):
                z.write(HERE.parents[2] / "tools/duel/guardlab/nature.dat.gz", "nature.dat.gz")
            if any(k.startswith(("BODY_NATURAL_", "BODY_LEDGE_")) for k in args.scenes.split(",")):
                crops = getattr(args, "body_crops", None) or HERE.parents[1] / "results/3.90.0/bodies/deltas.csv.gz"
                payload = crops.read_bytes()
                z.writestr("deltas.csv.gz", payload)
                (out / "body-crops.sha256").write_text(hashlib.sha256(payload).hexdigest()+"\n", encoding="ascii")
            for f in (root / "classes").rglob("*.class"):
                z.write(f, f.relative_to(root / "classes"))
        options = [f"-Dscenes={args.scenes}", f"-Drepeat={args.repeat}", f"-Drate={args.rate}",
                   f"-Doffset={args.offset}", f"-Dcycles={args.cycles}"]
        if getattr(args, "fixed_crop", False):
            options.append(f"-Dfixed.crop={args.offset}")
        if getattr(args, "fixed_tag", None) is not None:
            options.append(f"-Dfixed.tag={args.fixed_tag}")
        if getattr(args, "range_bands", False):
            options.append("-Drange.bands=true")
        if getattr(args, "bank_fire", False):
            options.append("-Dbank.fire=true")
        if getattr(args, "raised_fire", False):
            options.append("-Draised.fire=true")
        if args.timing:
            options.append("-Dtrailfang.measure=true")
        if getattr(args, "chase_window", False):
            options.extend(["-Dchase.window=true", "-Dmount=paired"])
        if getattr(args, "entry", False):
            options += ["-Dentry=true", f"-Dmount={args.mount}"]
            if args.frames:
                options.append("-Dentry.frames=true")
            if args.decisions:
                options.append("-Dentry.decisions=true")
        if getattr(args, "observe", None):
            options.append(f"-Dobserve={args.observe}")
        for key in ("actor_seed", "wave_ids", "layout", "opening", "split_tick", "lead", "ambient_time",
                    "sensor_seed", "release_gap", "run_ticks", "run_speed", "owner_dodge"):
            value = getattr(args, key, None)
            if value is not None:
                options.append(f"-Dtrial.{key}={value}")
        if getattr(args, "start_wounded", False):
            options.append("-Dtrial.start_wounded=true")
        if getattr(args, "owner_motion", False):
            options.append("-Dtrial.owner_motion=true")
        if getattr(args, "posture", False):
            options.append("-Dentry.posture=true")
        if getattr(args, "spear_armor", False):
            options.append("-Dtrial.spear_armor=true")
        if getattr(args, "spear_wide", False):
            options.append("-Dtrial.spear_wide=true")
        if getattr(args, "spear_slope", None):
            options.append("-Dtrial.spear_slope=" + ("1" if args.spear_slope == "up" else "-1"))
        if getattr(args, "plain_axe", False):
            options.append("-Dtrial.plain_axe=true")
        if getattr(args, "nether", False):
            options.append("-Dtrial.nether=true")
        if getattr(args, "body_site", None) is not None:
            options.extend([f"-Dbody.site={args.body_site}", "-Dbody.vertical=true"])
            (out / "body-site.txt").write_text(str(args.body_site)+"\n", encoding="ascii")
        if getattr(args, "body_cover", False):
            options.append("-Dbody.cover=true")
        if getattr(args, "body_team", None):
            options.extend([f"-Dbody.team={args.body_team}", f"-Dteam.motion={args.team_motion or 'run'}"])
            if args.team_ticks:
                options.append(f"-Dteam.ticks={args.team_ticks}")
            if args.team_armor:
                options.append("-Dteam.armor=true")
            if args.body_crops:
                options.append("-Dbody.depth=full")
        if getattr(args, "body_pack", None):
            options.append(f"-Dbody.pack={args.body_pack}")
            (out / "body-pack.txt").write_text(args.body_pack+"\n", encoding="ascii")
        if contact_control == "resist":
            options.append("-Dbody.resist=true")
        if getattr(args, "body_seed", None) is not None:
            ids = ",".join(str(919 + 647*i) for i in range(len(args.scenes.split(","))*args.cycles))
            options.extend([f"-Dtrial.actor_seed={args.body_seed}", "-Dtrial.ambient_time=0",
                            f"-Dtrial.wave_ids={ids}", "-Dtrial.release_gap=307"])
            (out / "body-seed.txt").write_text(str(args.body_seed)+"\n", encoding="ascii")
            if getattr(args, "body_depth", None):
                options.append(f"-Dbody.depth={args.body_depth}")
                (out / "body-depth.txt").write_text(args.body_depth+"\n", encoding="ascii")
            if getattr(args, "body_endurance", False):
                options.append("-Dbody.endurance=true")
                (out / "body-endurance.txt").write_text("300\n", encoding="ascii")
            if getattr(args, "body_slip", False):
                options.append("-Dbody.slip=true")
                (out / "body-slip.txt").write_text("yes\n", encoding="ascii")
            if getattr(args, "body_rail", None):
                options.append(f"-Dbody.rail={args.body_rail}")
                (out / "body-rail.txt").write_text(args.body_rail+"\n", encoding="ascii")
            if getattr(args, "body_gear", None):
                options.append(f"-Dbody.gear={args.body_gear}")
                (out / "body-gear.txt").write_text(args.body_gear+"\n", encoding="ascii")
            if getattr(args, "body_contacts", None):
                options.append(f"-Dbody.contacts={args.body_contacts}")
                (out / "body-contacts.txt").write_text(args.body_contacts+"\n", encoding="ascii")
            if getattr(args, "body_withdraw", None) is not None:
                options.append(f"-Dbody.withdraw={args.body_withdraw}")
                (out / "body-withdraw.txt").write_text(str(args.body_withdraw)+"\n", encoding="ascii")
                if getattr(args, "body_deck", None):
                    options.append(f"-Dbody.deck={args.body_deck}")
                    (out / "body-deck.txt").write_text(args.body_deck+"\n", encoding="ascii")
            if (args.scenes.startswith(("BODY_NATURAL_", "BODY_LEDGE_")) or getattr(args, "body_withdraw", None) is not None
                    or getattr(args, "body_team", None) or getattr(args, "body_pack", None) or getattr(args, "body_rail", None)):
                options.append(f"-Dtrial.sensor_seed={args.body_seed}")
        if getattr(args, "dry_owner", False):
            options.append("-Dheat.dryOwner=true")
        if getattr(args, "heat_pack", False):
            options.append("-Dheat.pack=true")
            if getattr(args, "pack_trace_all", False):
                options.append("-Dtrace.pack.all=true")
            if getattr(args, "lead_stroll", False):
                options.append("-Dheat.stroll=true")
                if getattr(args, "walking_pace", False):
                    options.append("-Dheat.walk=true")
        if args.extended_door:
            options.append("-Dextended.door=true")
        if args.trace:
            options += ["-Dtrace=true", "-Dverbose=true"]
            options.append(f"-Dtrace.lane={getattr(args, 'trace_lane', 0)}")
        def launch(path, *flags):
            with path.open("wb") as stream:
                subprocess.run(["java", "-Xms384m", "-Xmx2600m", "-XX:ActiveProcessorCount=3",
                                *options, *flags, "-jar", "server.jar", "--nogui"], cwd=root, stdout=stream,
                               creationflags=getattr(subprocess, "BELOW_NORMAL_PRIORITY_CLASS", 0),
                               stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL, timeout=1200, check=True)

        if restart:
            seed = out / "seed.log"
            launch(seed, "-Dprepare.pets=true")
            message = seed.read_text(encoding="utf-8", errors="replace")
            if "PROBE done" not in message or "ERROR]" in message or "PROBE FAIL" in message:
                raise RuntimeError(f"Could not prepare pets, see {seed}")
            if discover:
                if "Enabling TrailFang" in message:
                    raise RuntimeError("Discovery requires a world saved without TrailFang")
                shutil.copyfile(jar, root / "plugins/TrailFang.jar")
            elif not (root / "plugins/TrailFang/wolves.txt").is_file():
                raise RuntimeError("Missing saved wolf roster")
            elif args.trace:
                shutil.copyfile(root / "plugins/TrailFang/wolves.txt", out / "synthetic-roster.txt")
        tested = "absent" if bare else hashlib.sha256((root / "plugins/TrailFang.jar").read_bytes()).hexdigest()
        if contact_control:
            (out / "body-control.txt").write_text(contact_control+"\n", encoding="ascii")
        launch(log)
        for file in root.glob("flood-*.csv.gz"):
            shutil.copyfile(file, out / file.name)
        if getattr(args, "body_team", None):
            for file in root.glob("team-*.csv.gz"):
                shutil.copyfile(file, out / file.name)
            if len(list(out.glob("team-*.csv.gz"))) != args.repeat*args.cycles*len(args.scenes.split(",")):
                raise RuntimeError(f"Missing pack frames, see {log}")
        if args.scenes == "BODY_SURVEY":
            shutil.copyfile(root / "survey.gz", out / "survey.gz")
        if getattr(args, "entry", False):
            files = ["hits.csv.gz", "starts.csv.gz", "ports.csv.gz"]
            if (root / "weapons.csv.gz").exists():
                files.extend(["weapons.csv.gz", "strikes.csv.gz", "contacts.csv.gz"])
            if (root / "aspects.csv.gz").exists():
                files.append("aspects.csv.gz")
            if getattr(args, "owner_dodge", None):
                files.append("footwork.csv.gz")
            if getattr(args, "actor_seed", None) is not None:
                files.append("actors.csv.gz")
            if args.frames:
                files.append("frames.csv.gz")
            if args.decisions:
                files.append("decisions.csv.gz")
            for name in files:
                shutil.copyfile(root / name, out / name)
        if args.timing:
            shutil.copyfile(root / "timing.csv", out / "timing.csv")
    lines = log.read_text(encoding="utf8", errors="replace").splitlines()
    if bare and any("Enabling TrailFang" in line for line in lines):
        raise RuntimeError("Paper-only control loaded TrailFang")
    rows = [line.split("PROBE ", 1)[1] for line in lines if "PROBE " in line]
    if (not rows or rows[-1] != "done" or any("ERROR]" in line or "PROBE FAIL" in line for line in lines)):
        raise RuntimeError(f"Failed measurements, see {log}")
    if args.adventure:
        if set(row.split()[0] for row in rows[:-1]) != set(args.scenes.split(",")):
            raise RuntimeError(f"Missing scene, see {log}")
    else:
        if len(rows) != 2 + args.repeat * args.cycles * len(args.scenes.split(",")):
            raise RuntimeError(f"Missing field checks, see {log}")
        if any(len(r.split(",")) != len(rows[0].split(",")) for r in rows[1:-1]):
            raise RuntimeError(f"Malformed result, see {log}")
    data = out / ("adventure.txt" if args.adventure else "trials.csv")
    data.write_text("\n".join(rows[:-1]) + "\n", encoding="utf8", newline="\n")
    (out / "jar.sha256").write_text(tested + "\n", encoding="ascii")
    print(data, *rows[:-1], sep="\n")


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("paper", type=Path)
    p.add_argument("jar", type=Path)
    p.add_argument("out", type=Path)
    p.add_argument("scenes", type=str.upper)
    p.add_argument("--adventure", action="store_true")
    p.add_argument("--repeat", type=int, default=4)
    p.add_argument("--offset", type=int, default=0)
    p.add_argument("--cycles", type=int, default=1, help="Repeat the whole field list with new actors and run numbers")
    p.add_argument("--rate", type=int, default=80)
    p.add_argument("--trace", action="store_true")
    p.add_argument("--trace-lane", type=int, default=0,
                   help="Zero-based field lane for TRACE positions and terrain diagnostics")
    p.add_argument("--entry", action="store_true", help="Record damage events with positions in field combat")
    p.add_argument("--mount", choices=["original", "foot", "jockey", "paired"], default="original",
                   help="Keep original spawn, dismount, supply a chicken, or pair positions and knockback resistance")
    p.add_argument("--frames", action="store_true", help="Also save pre-entity-tick positions, targets and clocks")
    p.add_argument("--decisions", action="store_true", help="Add optional GuardLab combat readings to --frames")
    p.add_argument("--actor-seed", type=int, help="Isolate the disposable actors' random streams in paired entry tests")
    p.add_argument("--ambient-time", type=int, help="Set the initial ambient sound age at release in a seeded trial")
    p.add_argument("--sensor-seed", type=int, help="Match only the initial phases of Piglin sensors")
    p.add_argument("--release-gap", type=int, help="Reserve IDs between first player and first Nether piglin")
    p.add_argument("--plain-axe", action="store_true", help="Use the original zero knockback resistance in an AXECHASE layout")
    p.add_argument("--owner-motion", action="store_true", help="Sample mock player movement every tick in weapon tests")
    p.add_argument("--posture", action="store_true", help="Add body, head, movement and armor to --frames")
    p.add_argument("--spear-armor", action="store_true", help="Gold armor on piglins, iron armor on zombies")
    p.add_argument("--spear-wide", action="store_true", help="77 by 77 platform for prolonged spear pursuit")
    p.add_argument("--spear-slope", choices=("up", "down"), help="Half a block every four cells towards the mob")
    p.add_argument("--owner-dodge", choices=("hold", "normal", "late", "walk"),
                   help="Delayed sidestep, a walking start, or matched control against a visible charge")
    p.add_argument("--run-ticks", type=int, help="Stop scripted owner input at this tick or the first hit")
    p.add_argument("--run-speed", type=float, help="Blocks per tick towards the mob, negative to run away")
    p.add_argument("--start-wounded", action="store_true", help="Start HUSKLOW at 15 HP before observation instead of reducing 40 to 15 at release")
    p.add_argument("--nether", action="store_true", help="Run piglin entry or spreading lava trials on a platform in the Nether")
    p.add_argument("--dry-owner", action="store_true", help="Place the waiting owner four blocks farther beyond the falling lava")
    p.add_argument("--heat-pack", action="store_true", help="Run three wolves behind a moving owner on level fire or lava courses")
    p.add_argument("--pack-trace-all", action="store_true", help="Log all three wolves and the moving owner in every heat-pack lane")
    p.add_argument("--lead-stroll", action="store_true", help="Request one path at 1.55 before the lava appears")
    p.add_argument("--walking-pace", action="store_true", help="Set the pre-pour path speed to 1.0")
    p.add_argument("--wave-ids", help="Comma-separated first owner numbers, one per wave, for --actor-seed")
    p.add_argument("--lead", type=int, help="Let the test world run empty before a paired trial, in ticks")
    p.add_argument("--no-rescue", action="store_true", help="Set movement.emergency-rescue to false")
    p.add_argument("--layout", type=int, help="Reuse one AXECHASE, PIGHUNT or PIGRUN start, retaining distinct trial numbers")
    p.add_argument("--opening", type=int, help="Initial stream number shared by fixed-layout AXECHASE starts")
    p.add_argument("--split-tick", type=int, help="Resume separate Vindicator random streams at this tick")
    p.add_argument("--observe", type=int, help="Close the field lane at this tick instead of the usual endpoint")
    p.add_argument("--extended-door", action="store_true", help="Observe BENDPASS for 220 ticks")
    p.add_argument("--local-scans", type=int, help="Override only the local scan limit in the disposable server")
    p.add_argument("--fixed-crop", action="store_true", help="Reuse the crop at --offset across all lanes and cycles")
    p.add_argument("--fixed-tag", type=int, help="Repeat one TAGCHASE, TAGFRONT or TAGPOWER layout with independent actors")
    p.add_argument("--range-bands", action="store_true", help="Cycle through short, original and long shooting distances")
    p.add_argument("--bank-fire", action="store_true", help="Ignite the inner bank on the second airborne tick in CROSSGULLY")
    p.add_argument("--raised-fire", action="store_true", help="Reproduce high fires on bank 234 or 257")
    p.add_argument("--ground-only", action="store_true", help="Disable only gap jumps")
    p.add_argument("--avoid-weak", action="store_true", help="Disable deliberate contact with weak ground")
    p.add_argument("--path-limit", type=int, help="Override the path budget in the disposable server")
    p.add_argument("--body-team", choices=("solo", "pack", "six", "twelve"),
                   help="Fight with one or three wolves while the owner actively dodges")
    p.add_argument("--team-motion", choices=("run", "walk", "late"), help="Owner input profile for --body-team")
    p.add_argument("--team-ticks", type=int, choices=(300, 480), help="Fight for 15 or 24 seconds with --body-team")
    p.add_argument("--team-armor", action="store_true", help="Equip the whole pack with fresh wolf armor")
    p.add_argument("--body-pack", choices=("solo", "pack"),
                   help="Compare one follower with three with normal contact between all entities")
    p.add_argument("--body-rail", choices="OPEN DECK SLAB CURB BARS FENCE WALL DOUBLE TRIPLE".split(),
                   help="Side blocks and connected railings on the paired three-block bridge")
    p.add_argument("--body-control", choices=["paper","brake","resist"],
                   help="Body trials only. Omit TrailFang, disable combat.edge-knockback or give test wolves maximum knockback resistance")
    p.add_argument("--survey-seed", type=int, help="Choose the disposable Nether seed for BODY_SURVEY")
    p.add_argument("--body-crops", type=Path, help="Replay a different set of 24 surveyed basalt delta sites")
    p.add_argument("--body-deck", choices=("long", "wide", "both"),
                   help="Extend only the owner's end of the T bridge in a paired withdrawal trial")
    p.add_argument("--body-contacts", choices=("both",),
                   help="Measure both the wolf and monster pushing the stationary owner without collision exceptions")
    p.add_argument("--body-gear", choices=("bare", "armor"),
                   help="Record health and durability on a bare or fully armored wolf in paired terrain battles")
    p.add_argument("--body-withdraw", type=int, choices=(0, 1, 111),
                   help="Wide lava basin only. Owner stays still (0) or starts walking away on this tick")
    p.add_argument("--body-site", type=int, choices=range(24), help="Repeat one crop and approach in all lanes")
    p.add_argument("--body-depth", choices=("eight", "full"),
                   help="Rebase paired trials to Y=192, with eight layers below the feet or all surveyed layers")
    p.add_argument("--body-endurance", action="store_true",
                   help="Watch 300 ticks on the complete survey and audit wolf/mob collision at every living tick")
    p.add_argument("--body-slip", action="store_true",
                   help="Start the seeded ravager pair at the first unsupported frame on ledge 14")
    p.add_argument("--body-cover", action="store_true", help="Log the owner's damage, targets and movement orders")
    p.add_argument("--body-seed", type=int, help="Match actor ID windows and individual random streams in cube or natural terrain comparisons")
    p.add_argument("--attack-ticks", type=int, help="Set the configured bite interval in the disposable server")
    p.add_argument("--old-entry", action="store_true", help="Disable only combat.melee-entry")
    p.add_argument("--old-routes", action="store_true", help="Disable only the new ground and jump search")
    p.add_argument("--disabled", action="store_true",
                   help="Use existing options to disable fast recall, projectile dodging and gap jumps")
    p.add_argument("--timing", action="store_true", help="Save the completed ticks from TrailFang diagnostics")
    p.add_argument("--chase-window", action="store_true",
                   help="Unridden husks at matching positions. Track the first injury and hits through bite + 60/90 ticks")
    opts = p.parse_args()
    if opts.path_limit is not None and not 1 <= opts.path_limit <= 80:
        p.error("path-limit 1..80")
    if opts.fixed_crop and not set(opts.scenes.split(",")) <= {
            "GROVE", "GULLY", "FIREGROVE", "LAVAGROVE", "FIREGULLY", "LAVAGULLY", "RUSHGULLY", "CROSSGULLY"}:
        p.error("--fixed-crop is only available for forest and gully lanes")
    if "CROSSGULLY" in opts.scenes.split(",") and (opts.scenes!="CROSSGULLY" or not opts.fixed_crop or opts.offset!=2438):
        p.error("Use CROSSGULLY on its own with --fixed-crop --offset 2438")
    if opts.bank_fire and opts.scenes!="CROSSGULLY":
        p.error("--bank-fire requires CROSSGULLY")
    if opts.raised_fire and (not opts.fixed_crop or
            (opts.scenes,opts.offset) not in (("FIREGULLY",234),("LAVAGULLY",257))):
        p.error("--raised-fire requires fixed FIREGULLY 234 or LAVAGULLY 257")
    if "RUSHGULLY" in opts.scenes.split(",") and (opts.scenes!="RUSHGULLY" or not opts.fixed_crop or opts.offset!=253):
        p.error("Use RUSHGULLY on its own with --fixed-crop --offset 253")
    if opts.ground_only and opts.disabled:
        p.error("--disabled already disables gap jumps")
    if opts.local_scans is not None and not 0 <= opts.local_scans <= 512:
        p.error("local-scans 0..512")
    if opts.attack_ticks is not None and not 10 <= opts.attack_ticks <= 60:
        p.error("--attack-ticks 10..60")
    if opts.decisions or opts.posture:
        opts.frames = True
    if opts.frames or opts.mount != "original":
        opts.entry = True
    if opts.actor_seed is not None or opts.wave_ids is not None:
        ids = (opts.wave_ids or "").split(",")
        if opts.actor_seed is None or opts.mount != "paired" or not opts.frames or opts.adventure:
            p.error("--actor-seed and --wave-ids require --mount paired --frames")
        if (len(ids) != opts.cycles * len(opts.scenes.split(",")) or
                not all(s.isascii() and s.isdigit() and 0 < int(s) < 2**31 for s in ids) or
                not all(int(a) < int(b) <= int(a) + 4096 for a,b in zip(ids,ids[1:])) or int(ids[0]) > 4096):
            p.error("Use an increasing list of first actor IDs, one per wave (maximum step 4096)")
    if opts.lead is not None and (opts.actor_seed is None or not 0 <= opts.lead <= 15000):
        p.error("--lead requires --actor-seed and 0..15000 ticks")
    if opts.ambient_time is not None and (opts.actor_seed is None or not -100 <= opts.ambient_time <= 56):
        p.error("--ambient-time requires --actor-seed and -100..56 ticks")
    if opts.sensor_seed is not None and (opts.actor_seed is None or not 0 <= opts.sensor_seed < 2**31
                                         or not any(s.startswith("PIG") for s in opts.scenes.split(","))):
        p.error("--sensor-seed requires --actor-seed, 0..2147483647 and a piglin scene")
    if opts.start_wounded and ("HUSKLOW" not in opts.scenes.split(",") or not opts.entry):
        p.error("--start-wounded requires the HUSKLOW entry scene")
    if opts.plain_axe and (opts.scenes != "AXECHASE" or opts.layout is None):
        p.error("--plain-axe requires --layout and AXECHASE")
    if opts.owner_motion and (not opts.entry or not all(s.startswith(("RIDER", "PIG", "FOOT"))
                                                       for s in opts.scenes.split(","))):
        p.error("--owner-motion requires weapon entry tests")
    if opts.spear_armor or opts.spear_slope or opts.spear_wide:
        if not opts.entry or not all(s.startswith(("PIG","RIDER","FOOTSPEAR")) for s in opts.scenes.split(",")):
            p.error("Spear terrain and armor require spear encounters with --entry")
    if opts.owner_dodge:
        supported = {start + end for start in ("PIG", "RIDER")
                     for end in ("SPEAR", "RUN", "PACK", "SCREEN", "MATE", "BUSY", "HUNT")}
        if (not opts.owner_motion or not set(opts.scenes.split(",")) <= supported
                or opts.run_ticks is not None or opts.run_speed is not None):
            p.error("--owner-dodge needs --owner-motion, standard piglin or rider encounters and no scripted run")
    if opts.run_ticks is not None or opts.run_speed is not None:
        if (not opts.owner_motion or not any(s.endswith("RUN") for s in opts.scenes.split(","))
                or not 1 <= (opts.run_ticks or 0) <= 40
                or opts.run_speed is None or not -.28 <= opts.run_speed <= .28):
            p.error("Supply --owner-motion, --run-ticks 1..40 and --run-speed -0.28..0.28 in a RUN scene")
    if opts.release_gap is not None and (not opts.nether or opts.actor_seed is None
            or not 1 <= opts.release_gap <= 4095
            or any(int(b)-int(a) <= opts.release_gap + opts.repeat for a, b in zip(ids, ids[1:]))):
        p.error("--release-gap needs a seeded Nether trial and spare IDs between waves")
    lava_trials = not opts.entry and set(opts.scenes.split(",")) <= {
        "LAVAFAN","LAVAFALL","LAVARUN","LAVAPASS","LAVARISE","LAVASEAM","LAVAHEAD","LAVASTEP","LAVACHUTE",
        "LAVAPLAIN","LAVAVALLEY","LAVASURGE","LAVASKEW","LAVARAIN","LAVACREST","LAVADROP"}
    body_trials = not opts.entry and all(k.startswith("BODY_") for k in opts.scenes.split(","))
    if any(k.startswith("BODY_") and k.endswith("OFF") for k in opts.scenes.split(",")):
        p.error("Body trials require physical collision between wolves, monsters and their owner")
    if opts.survey_seed is not None and (opts.scenes != "BODY_SURVEY" or not opts.nether or not body_trials
            or opts.adventure or not 0 < opts.survey_seed < 2**63):
        p.error("--survey-seed needs a positive signed long and BODY_SURVEY in the isolated Nether")
    if opts.body_crops and (not opts.nether or not body_trials or opts.adventure or not opts.body_crops.is_file()
            or not all(k.startswith(("BODY_NATURAL_", "BODY_LEDGE_")) for k in opts.scenes.split(","))):
        p.error("--body-crops needs a readable sample and only natural terrain or ledge trials")
    if opts.body_team:
        allowed = {f"BODY_{floor}_{mob}_{mode}" for floor in ("BASINTEE", "BASINRIM", "STEM", "WIDE", "FLAT", "NATURAL")
                   for mob in ("RAVAGER", "HOGLIN", "IRON", "SLIME", "MAGMA") for mode in ("FIGHT", "HUNT")}
        scenes = opts.scenes.split(",")
        if (not opts.nether or opts.adventure or opts.body_seed is None or opts.body_pack or opts.body_gear
                or opts.body_withdraw is not None or opts.body_site is not None or opts.body_depth or opts.body_rail
                or opts.body_control or opts.body_slip or opts.disabled or opts.observe or len(set(scenes)) != len(scenes)
                or not all(k in allowed and k.startswith("BODY_NATURAL_") == bool(opts.body_crops) for k in scenes)):
            p.error("--body-team needs seeded Nether combat, normal collision and full-depth crops for natural sites")
    elif opts.team_ticks or opts.team_motion or opts.team_armor:
        p.error("--team-ticks, --team-motion and --team-armor require --body-team")
    if opts.body_control and (not body_trials or not opts.nether or opts.adventure):
        p.error("--body-control requires BODY_ lanes in the isolated Nether")
    if opts.body_site is not None and (not body_trials or not opts.nether or opts.adventure or not opts.trace):
        p.error("--body-site requires BODY_ lanes with --nether --trace")
    if opts.body_cover and (not body_trials or not opts.nether or not opts.trace or opts.body_control == "paper"):
        p.error("--body-cover requires a TrailFang BODY_ trial with --nether --trace")
    natural = all(k.startswith("BODY_NATURAL_") and k.endswith(("_FIGHT", "_FIGHTOFF"))
                  for k in opts.scenes.split(","))
    if opts.body_depth and (not natural or not opts.body_crops or opts.body_seed is None or opts.body_control
                            or opts.body_site is not None or not opts.body_cover
                            or bool(opts.body_gear) != opts.body_endurance
                            or not all(k.endswith("_FIGHT") for k in opts.scenes.split(","))):
        p.error("--body-depth requires natural combat with full collision and the corresponding --body-crops file")
    if opts.body_endurance and opts.body_depth != "full":
        p.error("--body-endurance needs --body-depth full and --body-gear")
    if opts.body_deck and (opts.body_withdraw is None or opts.body_gear):
        p.error("--body-deck requires --body-withdraw and the original equipment")
    if opts.body_contacts and (not opts.body_gear or opts.body_withdraw != 0):
        p.error("--body-contacts requires --body-gear and --body-withdraw 0")
    if opts.body_gear and (opts.body_seed is None or opts.body_control
            or opts.body_withdraw not in (None, 0) or not (natural or opts.body_withdraw == 0)
            or not all(k.endswith(("_FIGHT", "_FIGHTOFF", "_HUNT")) for k in opts.scenes.split(","))):
        p.error("--body-gear requires paired natural or stationary basin battles")
    if opts.body_withdraw is not None and (opts.body_seed is None or opts.body_control
            or not all(k.startswith(("BODY_BASINTEE_", "BODY_BASINRIM_")) and k.endswith(("_FIGHT", "_HUNT"))
                       for k in opts.scenes.split(","))):
        p.error("--body-withdraw requires seeded basin fights with wolf vs mob collisions on")
    if opts.body_pack and (not opts.nether or not body_trials or opts.adventure or not opts.trace
            or opts.body_seed is None or opts.body_control or opts.body_site is not None
            or not all(k.startswith(("BODY_CROSS_", "BODY_CROSSWIDE_", "BODY_CROSSLAVA_"))
                       and k.endswith(("_PASS", "_EMPTY_CLEAR")) for k in opts.scenes.split(","))):
        p.error("--body-pack needs --nether --trace --body-seed and passive crossing lanes")
    if opts.body_rail and (opts.body_seed is None or not opts.body_cover or opts.body_pack
            or opts.body_control or opts.body_site is not None
            or not all(k.startswith("BODY_CROSSWIDE_") and k.endswith("_PASS")
                       or k.startswith("BODY_WIDE_") and k.endswith(("_FIGHT", "_HUNT"))
                       for k in opts.scenes.split(","))):
        p.error("--body-rail needs a seeded WIDE battle or CROSSWIDE pass with --body-cover")
    ledge = (opts.body_site == 14 and not opts.body_control
             and opts.scenes == "BODY_LEDGE_RAVAGER_PASS")
    if opts.body_slip and (not ledge or opts.body_seed is None):
        p.error("--body-slip needs a seeded, non-combat ravager pair on ledge 14")
    if opts.body_seed is not None and (not (opts.body_team or opts.body_cover or opts.body_pack) or not 0 <= opts.body_seed < 2**31
            or opts.actor_seed is not None or opts.body_control not in (None, "resist") or opts.repeat > 24
            or (not opts.body_team and not opts.body_pack and not opts.body_rail and not natural and not ledge and opts.body_withdraw is None and not all(
                not k.startswith("BODY_NATURAL_") and ("_MAGMA_" in k or "_SLIME_" in k)
                for k in opts.scenes.split(",")))):
        p.error("--body-seed needs --body-cover or --body-pack and up to 24 compatible lanes")
    if opts.body_control == "resist" and (opts.body_seed is None or not natural):
        p.error("The knockback resistance control requires paired natural terrain combat")
    if opts.nether and not lava_trials and not body_trials and (not opts.entry or not set(opts.scenes.split(",")) <= {
            "PIGSPEAR", "PIGPACK", "PIGHUNT", "PIGRUN", "PIGBLADE", "PIGLINE", "PIGTIP"}):
        p.error("--nether requires piglin entry, body collision or spreading lava trials")
    if any(x is not None for x in (opts.layout, opts.opening, opts.split_tick)):
        if opts.scenes not in ("AXECHASE", "PIGHUNT", "PIGRUN") or opts.layout is None or opts.layout < 0 or opts.actor_seed is None:
            p.error("Fixed layouts require AXECHASE, PIGHUNT or PIGRUN, --layout and --actor-seed")
        if opts.scenes != "AXECHASE" and (opts.opening is not None or opts.split_tick is not None):
            p.error("Changing the random stream during the trial is restricted to AXECHASE")
        if (opts.opening is None) != (opts.split_tick is None) or (opts.split_tick is not None
                and not 2 <= opts.split_tick < (opts.observe or 201)):
            p.error("--opening and --split-tick go together, within the observed interval")
    if (opts.entry and opts.adventure) or (opts.observe is not None and (not opts.entry or not 2 <= opts.observe <= 600)):
        p.error("--observe 2..600 and --frames are for field --entry only")
    if opts.timing and opts.adventure:
        p.error("--timing is only available for field lanes")
    if opts.trace_lane and (not opts.trace or opts.adventure or not 0 <= opts.trace_lane < opts.repeat):
        p.error("--trace-lane requires --trace and a field lane below --repeat")
    if opts.chase_window and (opts.adventure or opts.entry or
                              not set(opts.scenes.split(",")) <= {"HOTCHASE", "SLOPECHASE"}):
        p.error("--chase-window is for the HOTCHASE and SLOPECHASE field lanes only")
    if opts.pack_trace_all and not (opts.heat_pack and opts.trace):
        p.error("--pack-trace-all requires --heat-pack --trace")
    if opts.lead_stroll and not (opts.heat_pack and opts.scenes=="LAVAHEAD" and not opts.nether):
        p.error("--lead-stroll requires --heat-pack and LAVAHEAD in the Overworld")
    if opts.walking_pace and not opts.lead_stroll:
        p.error("--walking-pace requires --lead-stroll")
    if opts.dry_owner and (not opts.nether or opts.heat_pack or opts.scenes not in ("LAVASTEP","LAVACREST")):
        p.error("--dry-owner requires a single Nether LAVASTEP or LAVACREST course")
    if opts.heat_pack:
        flat = {"LAVAPLAIN","LAVASURGE","LAVARAIN","LAVADROP"}
        if not opts.nether:
            flat.update(("BRUSHFIRE","FIRENEAR","FIRESQUEEZE","FIREWIND","LAVAFAN","LAVARUN","LAVAHEAD"))
        if opts.adventure or opts.entry or not set(opts.scenes.split(",")) <= flat:
            p.error("--heat-pack needs level spread courses with enough room for the owner")
    if opts.range_bands and (not set(opts.scenes.split(",")) <= {"ARCHER", "CROSSFIRE", "RAIDER"}
                             or opts.adventure):
        p.error("--range-bands is for ARCHER, CROSSFIRE and RAIDER")
    if opts.fixed_tag is not None and (not 0 <= opts.fixed_tag <= 2147483647 or
            opts.scenes not in ("TAGCHASE", "TAGFRONT", "TAGPOWER") or opts.adventure or opts.entry):
        p.error("--fixed-tag requires one TAG scene and a nonnegative Java int")
    if not 20 <= opts.rate <= 120 or not 1 <= opts.repeat <= 40 or opts.offset < 0:
        p.error("rate 20..120, repeat 1..40, offset >= 0")
    if not 1 <= opts.cycles <= 10 or opts.adventure and opts.cycles != 1:
        p.error("cycles 1..10 for field tests, 1 for adventure")
    run(opts)
