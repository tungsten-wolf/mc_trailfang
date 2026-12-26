"""Compile TrailSpar, reusing the project's standalone Paper player body and raider controller."""
import hashlib
from pathlib import Path
import re
import subprocess
import tempfile
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]


def main():
    meta = (HERE / "plugin.yml").read_bytes()
    version = re.search(rb"^version: '([^']+)'", meta, re.M)[1].decode()
    out = ROOT / "build" / f"TrailSpar-{version}.jar"
    out.parent.mkdir(exist_ok=True)
    lab = ROOT / "tools/duel/guardlab"
    src = [HERE / "TrailSpar.java", *(lab / ("GuardLab" + name + ".java") for name in ("Puppet", "Raider", "Route"))]
    with tempfile.TemporaryDirectory(dir=out.parent) as tmp:
        classes = Path(tmp)
        subprocess.run(["javac", "--release", "25", "-encoding", "UTF-8", "-proc:none",
                        "-cp", str(ROOT / "deps/*"), "-d", tmp, *src], check=True)
        jar = classes / out.name
        entries = {"plugin.yml": meta}
        for f in sorted(classes.rglob("*.class")):
            entries[f.relative_to(classes).as_posix()] = f.read_bytes()
        assert "lab/TrailSpar.class" in entries
        with zipfile.ZipFile(jar, "w") as z:
            for name, content in entries.items():
                info = zipfile.ZipInfo(name)
                info.create_system = 3
                info.external_attr = 0o100644 << 16
                z.writestr(info, content, compress_type=zipfile.ZIP_DEFLATED, compresslevel=6)
        with zipfile.ZipFile(jar) as z:
            assert z.testzip() is None
        jar.replace(out)
    digest = hashlib.sha256(out.read_bytes()).hexdigest()
    Path(str(out) + ".sha256").write_text(f"{digest}  {out.name}\n", encoding="ascii", newline="\n")
    print(out.name, digest)


if __name__ == "__main__":
    main()
