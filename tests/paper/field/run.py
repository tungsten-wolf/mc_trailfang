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
    jar = args.jar.resolve()
    out = args.out.resolve()
    out.mkdir(exist_ok=False, parents=True)
    log = out / "server.log"
    with tempfile.TemporaryDirectory(prefix="paper-", dir=out, ignore_cleanup_errors=True) as temp:
        root = Path(temp)
        for folder in ("libraries", "versions", "cache"):
            shutil.copytree(args.paper / folder, root / folder)
        server = args.paper / "server.jar"
        shutil.copyfile(server if server.exists() else args.paper / "paper.jar", root / "server.jar")
        shutil.copyfile(args.paper / "eula.txt", root / "eula.txt")
        (root / "plugins").mkdir()
        restart = args.scenes in ("ARCHIVEHOME", "DISCOVERHOME")
        discover = args.scenes == "DISCOVERHOME"
        if not discover:
            shutil.copyfile(jar, root / "plugins/TrailFang.jar")
        overrides = []
        if getattr(args, "ground_only", False):
            overrides.append(("gap-jump: true", "gap-jump: false"))
        if getattr(args, "path_limit", None) is not None:
            overrides.append(("paths-per-tick: 14", f"paths-per-tick: {args.path_limit}"))
        if getattr(args, "old_routes", False):
            overrides.append(("route-search: true", "route-search: false"))
        if getattr(args, "attack_ticks", None) is not None:
            overrides.append(("attack-interval-ticks: 18", f"attack-interval-ticks: {args.attack_ticks}"))
        if getattr(args, "old_entry", False):
            overrides.append(("melee-entry: true", "melee-entry: false"))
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
        (root / "config/paper-global.yml").write_text("update-checker:\n  enabled: false\n", encoding="ascii")
        (root / "server.properties").write_text(PROPERTIES.replace("max-players=1", "max-players=200")
            + "online-mode=false\nenforce-secure-profile=false\nspawn-monsters=false\n", encoding="ascii")
        libs = [*root.glob("versions/26.4/*.jar"), *root.glob("libraries/**/*.jar")]
        (root / "compile.args").write_text('-cp "' + os.pathsep.join(p.as_posix() for p in libs) + '"', encoding="utf8")
        subprocess.run(["javac", "-J-Dfile.encoding=UTF-8", "-encoding", "UTF-8", "--release", "25",
                        "-proc:none", "@compile.args", "-d", "classes", HERE.parent / "raid/probe/Fake.java",
                        *sorted((home / "probe").glob("*.java"))], cwd=root, check=True)
        with zipfile.ZipFile(root / "plugins/Probe.jar", "w") as z:
            if discover:
                descriptor = (home / "paper-plugin.yml").read_text(encoding="utf-8")
                z.writestr("paper-plugin.yml", descriptor.replace("required: true", "required: false"))
            else:
                z.write(home / "paper-plugin.yml", "paper-plugin.yml")
            if {"GROVE", "GULLY"}.intersection(args.scenes.split(",")):
                z.write(HERE.parents[2] / "tools/duel/guardlab/nature.dat.gz", "nature.dat.gz")
            for f in (root / "classes").rglob("*.class"):
                z.write(f, f.relative_to(root / "classes"))
        options = [f"-Dscenes={args.scenes}", f"-Drepeat={args.repeat}", f"-Drate={args.rate}",
                   f"-Doffset={args.offset}", f"-Dcycles={args.cycles}"]
        if getattr(args, "fixed_crop", False):
            options.append(f"-Dfixed.crop={args.offset}")
        if args.timing:
            options.append("-Dtrailfang.measure=true")
        if getattr(args, "entry", False):
            options += ["-Dentry=true", f"-Dmount={args.mount}"]
            if args.frames:
                options.append("-Dentry.frames=true")
            if args.decisions:
                options.append("-Dentry.decisions=true")
        if getattr(args, "observe", None):
            options.append(f"-Dobserve={args.observe}")
        if args.extended_door:
            options.append("-Dextended.door=true")
        if args.trace:
            options += ["-Dtrace=true", "-Dverbose=true"]
        def launch(path, *flags):
            with path.open("wb") as stream:
                subprocess.run(["java", "-Xms384m", "-Xmx2600m", "-XX:ActiveProcessorCount=3",
                                *options, *flags, "-jar", "server.jar", "--nogui"], cwd=root, stdout=stream,
                               stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL, timeout=600, check=True)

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
        launch(log)
        if getattr(args, "entry", False):
            files = ["hits.csv.gz", "starts.csv.gz"]
            if args.frames:
                files.append("frames.csv.gz")
            if args.decisions:
                files.append("decisions.csv.gz")
            for name in files:
                shutil.copyfile(root / name, out / name)
        if args.timing:
            shutil.copyfile(root / "timing.csv", out / "timing.csv")
    lines = log.read_text(encoding="utf8", errors="replace").splitlines()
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
    (out / "jar.sha256").write_text(hashlib.sha256(jar.read_bytes()).hexdigest() + "\n", encoding="ascii")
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
    p.add_argument("--entry", action="store_true", help="Record damage events with positions in field combat")
    p.add_argument("--mount", choices=["original", "foot", "jockey", "paired"], default="original",
                   help="Keep original spawn, dismount, supply a chicken, or pair positions and knockback resistance")
    p.add_argument("--frames", action="store_true", help="Also save pre-entity-tick positions, targets and clocks")
    p.add_argument("--decisions", action="store_true", help="Add optional GuardLab combat readings to --frames")
    p.add_argument("--observe", type=int, help="Close the field lane at this tick instead of the usual endpoint")
    p.add_argument("--extended-door", action="store_true", help="Observe BENDPASS for 220 ticks")
    p.add_argument("--local-scans", type=int, help="Override only the local scan limit in the disposable server")
    p.add_argument("--fixed-crop", action="store_true", help="Reuse the crop at --offset across all lanes and cycles")
    p.add_argument("--ground-only", action="store_true", help="Disable only gap jumps")
    p.add_argument("--path-limit", type=int, help="Override the path budget in the disposable server")
    p.add_argument("--attack-ticks", type=int, help="Set the configured bite interval in the disposable server")
    p.add_argument("--old-entry", action="store_true", help="Disable only combat.melee-entry")
    p.add_argument("--old-routes", action="store_true", help="Disable only the new ground and jump search")
    p.add_argument("--disabled", action="store_true",
                   help="Use existing options to disable fast recall, projectile dodging and gap jumps")
    p.add_argument("--timing", action="store_true", help="Save the completed ticks from TrailFang diagnostics")
    opts = p.parse_args()
    if opts.path_limit is not None and not 1 <= opts.path_limit <= 80:
        p.error("path-limit 1..80")
    if opts.fixed_crop and not set(opts.scenes.split(",")) <= {"GROVE", "GULLY"}:
        p.error("--fixed-crop is only available for GROVE and GULLY")
    if opts.ground_only and opts.disabled:
        p.error("--disabled already disables gap jumps")
    if opts.local_scans is not None and not 0 <= opts.local_scans <= 512:
        p.error("local-scans 0..512")
    if opts.attack_ticks is not None and not 10 <= opts.attack_ticks <= 60:
        p.error("--attack-ticks 10..60")
    if opts.decisions:
        opts.frames = True
    if opts.frames or opts.mount != "original":
        opts.entry = True
    if (opts.entry and opts.adventure) or (opts.observe is not None and (not opts.entry or not 2 <= opts.observe <= 600)):
        p.error("--observe 2..600 and --frames are for field --entry only")
    if opts.timing and opts.adventure:
        p.error("--timing is only available for field lanes")
    if not 20 <= opts.rate <= 120 or not 1 <= opts.repeat <= 40 or opts.offset < 0:
        p.error("rate 20..120, repeat 1..40, offset >= 0")
    if not 1 <= opts.cycles <= 10 or opts.adventure and opts.cycles != 1:
        p.error("cycles 1..10 for field tests, 1 for adventure")
    run(opts)
