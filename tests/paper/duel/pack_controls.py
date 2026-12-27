"""Build temporary controls for the 3.76 and 3.77 experiments. For isolated tests only."""
import argparse
import hashlib
import os
from pathlib import Path
import subprocess
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parents[3]
RELEASE = ROOT / "releases/TrailFang-3.76.0.jar"
DIGEST = "03e5e8b655ef0f2c848198e9b6a1fadf25c57c9015a8ab0c672c81ebea6f003c"
SOURCES = {
    "Ward": "5bdee50ed0b72e46f215dd151075ab4e6a3e88b44473909b43ce1dd0567e9d72",
    "Campaign": "f3e92cb021d4a88a12576264d1f7b677a57103f9ff7d1a48d391f88b9f7831bc",
}


def read_source(previous, name):
    path = "src/main/java/dev/trailfang/" + name + ".java"
    if previous.is_dir():
        source = (previous / path).read_bytes()
    else:
        with zipfile.ZipFile(previous) as z:
            source = z.read("TrailFang-3.76.0/" + path)
    source = source.replace(b"\r\n", b"\n")
    if hashlib.sha256(source).hexdigest() != SOURCES[name]:
        raise ValueError("Use the original 3.76.0 source for " + name)
    return source.decode("utf8")


def change(source, old, new):
    if source.count(old) != 1:
        raise ValueError("Unexpected source near " + old)
    return source.replace(old, new)


# This control records the 3.76 decisions in the live call, including the carry tick.
# Only the future *scheduled* bite time is known, never the outcome of a future bite.
COUNTERS = """
    private static final int[] totals = new int[10];
    static int[] decisions() {
        int[] result = totals.clone();
        java.util.Arrays.fill(totals, 0);
        return result;
    }

    private static void record(Companion c, Pack.Role role, Player p, long now, boolean rear) {
        int k = rear ? 0 : 5;
        totals[k]++;
        Location at = p.getLocation(), home = c.owner().getLocation();
        if (rear && role.bitten < 0 || !rear && push(c.wolf.getLocation(), at, home) >= 0) totals[k+1]++;
        boolean reached = false, square = false, ready = false;
        for (Pack.Role.Member m : role.positions) {
            if (m.id().equals(c.wolf.getUniqueId())) continue;
            Companion mate = c.app.pets.get(m.id());
            if (mate == null || !c.ownerId.equals(mate.ownerId) || mate.sitHome != null
                    || !PursuitPolicy.chasing(mate, p) || !mate.canFight()
                    || !Tactics.touches(mate.wolf, p) || !mate.wolf.hasLineOfSight(p)) continue;
            reached = true;
            if (push(mate.wolf.getLocation(), at, home) < SQUARE) continue;
            square = true;
            if (mate.nextAttack <= now+3) ready = true;
        }
        if (reached) totals[k+2]++;
        if (square) totals[k+3]++;
        if (ready) totals[k+4]++;
    }

"""


def controls(previous):
    ward = read_source(previous, "Ward")
    campaign = read_source(previous, "Campaign")
    # keep: retain the new Campaign while removing only the far-side exception.
    keep = change(ward, "if (c.app.cfg.wardIntent && !thrown", "if (false && !thrown")
    # rear: leave the exception in place with Campaign's 3.75 classification.
    rear = change(campaign, "boolean read = pack.getFirst().app.cfg.wardIntent && gap <= CLOSE;",
                  "boolean read = false;")
    original = "return now < this.waiting + PATIENCE;"
    free = "return Pack.role(p,c.ownerId).positions.size() < 2 && now < this.waiting + PATIENCE;"
    yield "keep", "Ward", keep
    yield "rear", "Campaign", rear
    yield "free", "Ward", change(ward, original, free)
    yield "nofilter", "Ward", change(keep, original, free)
    probe = change(ward, "    private boolean steer(", COUNTERS + "    private boolean steer(")
    probe = change(probe, "&& !owner.hasActiveItem()) return false;", """&& !owner.hasActiveItem()) {
            record(c, role, p, now, true);
            return false;
        }""")
    probe = change(probe, original, """boolean hold = now < this.waiting + PATIENCE;
        if (hold) record(c, Pack.role(p, c.ownerId), p, now, false);
        return hold;""")
    yield "observe", "Ward", probe


def components():
    # Disable a single decision at its original site. Keep all eligibility, timing and safety checks intact.
    ward = (ROOT / "src/main/java/dev/trailfang/Ward.java").read_text(encoding="utf8")
    switch = "if (c.app.cfg.wardCooperation && role.positions.size() >= 2 && angle >= 0"
    disable = "if (false && role.positions.size() >= 2 && angle >= 0"
    step = "return support == Support.NEARBY && remaining <= STEP_IN ? Math.min(distance, FRONT) : distance;"
    # Reconstruct the earlier candidate with a short meeting point even for a distant foe.
    restriction = "&& remaining <= STEP_IN\n                    && OwnerIntent.horizontalSquared(at, home) < PRESSURE * PRESSURE) {"
    yield "wide", "Ward", change(ward, restriction, "&& remaining <= STEP_IN) {")
    yield "anchor", "Ward", change(change(ward, switch, disable), step, "return distance;")
    yield "steps", "Ward", change(ward, switch, disable)
    yield "flank", "Ward", change(ward, step, "return distance;")


def compile_control(target, name, source, base=RELEASE):
    with tempfile.TemporaryDirectory(dir=target.parent) as root:
        tmp = Path(root)
        java = tmp / (name + ".java")
        java.write_text(source, encoding="utf8", newline="\n")
        cp = os.pathsep.join([str(base), str(ROOT / "deps/*")])
        subprocess.run(["javac", "-J-Dfile.encoding=UTF-8", "--release", "25", "-encoding", "UTF-8",
                        "-proc:none", "-cp", cp, "-d", str(tmp), str(java)], check=True)
        patch = {p.relative_to(tmp).as_posix(): p.read_bytes() for p in tmp.rglob("*.class")}
        with zipfile.ZipFile(base) as z, zipfile.ZipFile(target, "x") as out:
            for info in z.infolist():
                content = patch.pop(info.filename, z.read(info))
                out.writestr(info, content, compress_type=zipfile.ZIP_DEFLATED, compresslevel=6)
            if patch:
                raise ValueError("Unexpected additional classes")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("previous", type=Path, help="3.76.0 source ZIP or extracted project directory")
    parser.add_argument("out", type=Path, help="New scratch directory, never a server plugins folder")
    args = parser.parse_args()
    if hashlib.sha256(RELEASE.read_bytes()).hexdigest() != DIGEST:
        raise ValueError("Expected the exact 3.76.0 JAR")
    args.out.mkdir(parents=True, exist_ok=False)
    current = ROOT / "releases/TrailFang-3.77.0.jar"
    if hashlib.sha256(current.read_bytes()).hexdigest() != Path(str(current)+".sha256").read_text().split()[0]:
        raise ValueError("Expected the exact 3.77.0 JAR")
    for label, name, source in (*controls(args.previous), *components()):
        jar = args.out / (label + ".jar")
        compile_control(jar, name, source, current if label in ("anchor", "steps", "flank", "wide") else RELEASE)
        print(label, hashlib.sha256(jar.read_bytes()).hexdigest(), flush=True)


if __name__ == "__main__":
    main()
