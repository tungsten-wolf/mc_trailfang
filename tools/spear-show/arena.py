"""Assemble an isolated loopback spectator arena from the current field probe."""
from pathlib import Path
from tempfile import TemporaryDirectory
import argparse
import hashlib
import io
import os
import subprocess
import sys
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
PAPER = ROOT / "tests/paper"
FIELD = PAPER / "field"
sys.path.insert(0, str(PAPER))
from lanes import PROPERTIES

VERSION = "3.84.4"
RELEASE = ROOT / f"releases/TrailFang-{VERSION}.jar"
LAUNCH = ("java -XX:ActiveProcessorCount=4 -Xms384M -Xmx2304M -Dfile.encoding=UTF-8 "
          "-Dtrial.owner_dodge=normal -Dtrial.spear_wide=true -Dmount=paired -jar server.jar --nogui")


def configure():
    lines = dict(line.split("=", 1) for line in PROPERTIES.splitlines() if line)
    lines.update({
        "max-players":"5", "server-port":"25566", "white-list":"false", "enforce-whitelist":"false",
        "pause-when-empty-seconds":"60", "view-distance":"6", "simulation-distance":"6",
        "online-mode":"false", "enforce-secure-profile":"false",
        "motd":f"TrailFang {VERSION} | Spear practice | Java 26.4",
        "gamemode":"spectator", "difficulty":"normal", "allow-flight":"true",
        "spawn-monsters":"false", "enable-status":"true", "hide-online-players":"true",
        "broadcast-console-to-ops":"false",
    })
    if (lines["server-ip"], lines["level-name"], lines["enable-rcon"], lines["enable-query"]) != (
            "127.0.0.1", "practice", "false", "false"):
        raise ValueError("Only an isolated practice world bound to 127.0.0.1 is supported")
    return "".join(f"{k}={v}\n" for k, v in lines.items()).encode("ascii")


def edit(text, before, after):
    if text.count(before) != 1:
        raise ValueError(f"Review changes to the shared field probe at {before}")
    return text.replace(before, after)


def prepare(path):
    text = path.read_text("utf8")
    if path.name == "FieldProbe.java":
        start = text.index("    private final List<String> kinds")
        stop = text.index("    abstract static class Lane")
        text = text[:start] + (HERE/"Stage.java.in").read_text("utf8") + "\n" + text[stop:]
        text = edit(text, "app.offset + app.phase / app.kinds.size() * app.repeat + index", "app.layout")
        text = edit(text, "return new UUID(379, 1000L * app.phase + 100 * role + index + 1);", "return UUID.randomUUID();")
        text = edit(text, "UUID id = ownerId(role);", "if(app.pilot!=null) return new Fake(app.pilot);\n            UUID id = ownerId(role);")
        text = edit(text, '"Field" + id.getLeastSignificantBits()', '"TrailGuide"')
        # Never run the benchmark's entity sweep in a session with a human spectator.
        a = text.index("            for (Entity e : world.getNearbyEntities(at(12")
        b = text.index("        }", text.index("            clean();", a))
        text = text[:a] + text[b:]
        text = edit(text, "if (entry != null && e.getEntity() instanceof Wolf w && e.getTo() != null) entry.port(l, time, w, e.getTo());", "")
        text = edit(text, "if (entry != null) entry.hit(l,time,e);", "")
    elif path.name == "Fake.java":
        text = edit(text, "    Fake(UUID id,", '''    Fake(Player p) throws Exception {
        this.bukkit=p;
        this.channel=null;
        this.nms=(ServerPlayer)p.getClass().getMethod("getHandle").invoke(p);
    }
    Fake(UUID id,''')
        for method in ("tick", "leave"):
            signature = "void "+method+"() {"
            text = edit(text, signature, signature+"\n        if(this.channel==null)return;")
    elif path.name == "EntryLane.java":
        text = edit(text, 'int grade = Integer.getInteger("trial.spear_slope", 0);', 'int grade = app.grade;')
        text = edit(text, 'footwork = spear != null && OwnerDodge.enabled()', 'footwork = app.pilot == null && spear != null && OwnerDodge.enabled()')
        text = edit(text, 'if (footwork == null && (sprint', 'if (app.pilot == null && footwork == null && (sprint')
        text = edit(text, 'if (spear != null) spear.ownerStep(this);', '')
    elif path.name == "SpearTrial.java":
        text = edit(text, 'if (ARMORED && !stimulus())', 'if ((l.app.armored || ARMORED) && !stimulus())')
    return text.encode("utf8")


def archive(files):
    stream = io.BytesIO()
    with zipfile.ZipFile(stream, "w") as out:
        for name, body in sorted(files.items()):
            info = zipfile.ZipInfo(name)
            info.compress_type = zipfile.ZIP_DEFLATED
            info.create_system = 0
            out.writestr(info, body)
    return stream.getvalue()


def assemble(paper, output):
    if output.exists():
        raise FileExistsError(f"Choose a fresh ZIP path. {output}")
    versions = sorted(paper.glob("versions/26.4/*.jar"))
    deps = sorted(paper.glob("libraries/**/*.jar"))
    if not versions or not deps:
        raise ValueError("Expected Paper 26.4 libraries in the prepared server folder")
    with zipfile.ZipFile(RELEASE) as z:
        if f"version: '{VERSION}'" not in z.read("paper-plugin.yml").decode("utf8"):
            raise ValueError("The release JAR must match the observation adapter")
    libs = os.pathsep.join(p.as_posix() for p in versions+deps)
    with TemporaryDirectory(prefix="trailshow-") as stage:
        work = Path(stage)
        (work/"classes").mkdir()
        files = {}
        for path in [*sorted((FIELD/"probe").glob("*.java")), PAPER/"raid/probe/Fake.java"]:
            source = prepare(path)
            (work/path.name).write_bytes(source)
            files["src/probe/"+path.name] = source
        (work/"compile.args").write_text('-cp "' + libs + '"', "utf8")
        subprocess.run(["javac", "-J-Dfile.encoding=UTF-8", "-encoding", "UTF-8", "--release", "25",
                        "-proc:none", "@compile.args", "-d", "classes", *sorted(p.name for p in work.glob("*.java"))],
                       cwd=work, check=True)
        manifest = edit((FIELD/"paper-plugin.yml").read_text("utf8"),"name: FieldProbe","name: TrailShow")
        files["src/paper-plugin.yml"] = manifest.encode("utf8")
        plugin = {"paper-plugin.yml":files["src/paper-plugin.yml"]}
        for f in (work/"classes").rglob("*.class"):
            plugin[f.relative_to(work/"classes").as_posix()] = f.read_bytes()
        files["plugins/TrailShow.jar"] = archive(plugin)
    files["plugins/"+RELEASE.name] = RELEASE.read_bytes()
    files["server.properties"] = configure()
    files["README.md"] = (HERE/"README.md").read_text("utf8").encode("utf8")
    files["launch.cmd"] = ("\r\n".join([
        "@echo off", "setlocal", 'pushd "%~dp0" || exit /b 1',
        "if not exist server.jar (echo Supply your Paper 26.4 server.jar first. & pause & exit /b 1)",
        'findstr /x /l "server-ip=127.0.0.1" server.properties >nul || exit /b 1',
        'findstr /x /l "level-name=practice" server.properties >nul || exit /b 1',
        LAUNCH, 'set "code=%errorlevel%"', "popd", "pause", "exit /b %code%", ""
    ])).encode("ascii")
    files["SHA256SUMS"] = "".join(hashlib.sha256(body).hexdigest()+"  "+name+"\n"
                                    for name,body in sorted(files.items())).encode("ascii")
    output.parent.mkdir(parents=True,exist_ok=True)
    with output.open("xb") as f:
        f.write(archive(files))
    print("TrailFang", VERSION, "practice ZIP", output, hashlib.sha256(output.read_bytes()).hexdigest())


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("paper", type=Path, help="Existing Paper 26.4 server with libraries and versions")
    parser.add_argument("output", type=Path, help="New ZIP file")
    opt = parser.parse_args()
    assemble(opt.paper.resolve(), opt.output.resolve())
