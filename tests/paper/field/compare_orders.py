"""Compare both decision traces with the frozen 3.81.0 reference and verify old modes."""
import argparse
import csv
import hashlib
import io
import itertools
import os
from pathlib import Path
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[3]
sys.path.insert(0, str(ROOT / "scripts"))
from build import JAR_NAME

CLASS = "dev.trailfang.CombatScenarioTest"
EXPECTED = ROOT / "src/test/resources"
REPORT = ROOT / "tests/results/3.82.0/orders.csv"


def replay(*args):
    files = [ROOT / "build/test-classes", ROOT / "releases" / JAR_NAME]
    files += sorted((ROOT / "deps").glob("*.jar")) + sorted((ROOT / "tests/lib").glob("*.jar"))
    command = ["java","-Xverify:all","--add-opens","java.base/java.lang=ALL-UNNAMED",
               "-cp",os.pathsep.join(map(str,files)),CLASS,*args]
    subprocess.run(command,cwd=ROOT,check=True)


def read(folder, reference):
    baseline = (EXPECTED/reference).read_text(encoding="utf8").splitlines()
    if len(baseline)!=120:
        raise ValueError(reference)
    for i, wanted in enumerate(baseline):
        data = (folder/f"{i}.txt").read_bytes()
        if f"{i} "+hashlib.sha256(data).hexdigest()[:16]!=wanted:
            raise ValueError((reference,i))
        yield data.decode("utf8").splitlines()


def changes(old, new):
    out = io.StringIO()
    table = csv.writer(out,lineterminator="\n")
    table.writerow(["fight","line","tick81","wolf81","action81","recentTarget81","tick82","wolf82","action82","recentTarget82"])
    left = read(old,"combat-golden-3.81.0.txt")
    right = read(new,"combat-golden.txt")
    for i,(a,b) in enumerate(zip(left,right,strict=True)):
        # Associate each alternative with its own most recent target in the common prefix.
        # The next log line can belong to a different wolf. Keep both sides for review.
        target = {}
        for line,(prev,curr) in enumerate(itertools.zip_longest(a,b),1):
            if prev!=curr:
                x,y=prev.split(),curr.split()
                table.writerow([i,line,*x[:3],target.get(x[1],""),*y[:3],target.get(y[1],"")])
                break
            parts=prev.split()
            if parts[2]=="setTarget" or parts[2]=="lookAt" and "#" in parts[3]:
                target[parts[1]]=parts[3]
    return out.getvalue()


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--write",action="store_true",help="Write the review table without modifying reference hashes")
    args=p.parse_args()
    if not (ROOT/"build/test-classes").is_dir():
        p.error("Run python scripts/test.py first")
    with tempfile.TemporaryDirectory() as tmp:
        old,new=Path(tmp)/"baseline",Path(tmp)/"candidate"
        replay("--legacy-ward")
        replay("--old-entry","--dump",old)
        replay("--dump",new)
        text=changes(old,new)
    if args.write:
        REPORT.write_text(text,encoding="utf8",newline="\n")
    elif REPORT.read_text(encoding="utf8")!=text:
        raise ValueError("Review the changed orders")
    print(len(text.splitlines())-1,"different fights. Both 120-fight references verified.")


if __name__ == "__main__":
    main()
