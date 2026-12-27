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
        shutil.copyfile(jar, root / "plugins/TrailFang.jar")
        if args.disabled:
            with zipfile.ZipFile(jar) as plugin:
                config = plugin.read("config.yml").decode("utf8")
            for before, after in (("adaptive-teleport: true", "adaptive-teleport: false"),
                                  ("arrow-dodge-mode: aware", "arrow-dodge-mode: 'off'"),
                                  ("gap-jump: true", "gap-jump: false")):
                if config.count(before) != 1:
                    raise RuntimeError("Unknown default " + before)
                config = config.replace(before, after)
            (root / "plugins/TrailFang").mkdir()
            (root / "plugins/TrailFang/config.yml").write_text(config, encoding="utf8")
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
            z.write(home / "paper-plugin.yml", "paper-plugin.yml")
            for f in (root / "classes").rglob("*.class"):
                z.write(f, f.relative_to(root / "classes"))
        options = [f"-Dscenes={args.scenes}", f"-Drepeat={args.repeat}", f"-Drate={args.rate}",
                   f"-Doffset={args.offset}", f"-Dcycles={args.cycles}"]
        if args.timing:
            options.append("-Dtrailfang.measure=true")
        if args.trace:
            options += ["-Dtrace=true", "-Dverbose=true"]
        with log.open("wb") as stream:
            subprocess.run(["java", "-Xms384m", "-Xmx2600m", "-XX:ActiveProcessorCount=3",
                            *options, "-jar", "server.jar", "--nogui"], cwd=root, stdout=stream,
                           stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL, timeout=600, check=True)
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
    p.add_argument("--disabled", action="store_true",
                   help="Use existing options to disable fast recall, projectile dodging and gap jumps")
    p.add_argument("--timing", action="store_true", help="Save the completed ticks from TrailFang diagnostics")
    opts = p.parse_args()
    if opts.timing and opts.adventure:
        p.error("--timing is only available for field lanes")
    if not 20 <= opts.rate <= 120 or not 1 <= opts.repeat <= 40 or opts.offset < 0:
        p.error("rate 20..120, repeat 1..40, offset >= 0")
    if not 1 <= opts.cycles <= 10 or opts.adventure and opts.cycles != 1:
        p.error("cycles 1..10 for field tests, 1 for adventure")
    run(opts)
