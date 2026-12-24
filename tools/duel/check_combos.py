"""Deterministic combat-reader checks."""
import csv
from pathlib import Path
from tempfile import TemporaryDirectory
from combos import episodes


def synthetic(root):
    file = root/"round-1000000000000.csv"
    fields = "tick event actor x y z yaw pitch hand water ground mode los bodyWidth bodyHeight biteWait rest damage cause".split()
    with file.open("w", encoding="utf8", newline="") as out:
        write = csv.DictWriter(out, fieldnames=fields)
        write.writeheader()

        def blow(t, actor, source, power=2, kind="ENTITY_ATTACK"):
            write.writerow(dict(tick=t, event="damage", actor=actor, cause=kind+"-"+source, damage=power))

        for t in range(80):
            if t in (2, 14, 28, 57, 74):
                blow(t, "RED", "P")
            if t == 3:
                blow(t, "RED", "P", 0)
                blow(t, "RED", "P", 2, "ENTITY_SWEEP_ATTACK")
                blow(t, "P", "BLUE")
            if t == 9:
                blow(t, "P", "RED", 1, "THORNS")
            if t == 26:
                blow(t, "P", "RED")
            if t == 64:
                continue
            common = dict(tick=t, event="sample", bodyWidth=.6, y=64, water="false", yaw=0)
            write.writerow(dict(common, actor="P", mode="DUEL", x=0, z=0, bodyHeight=1.8, hand="IRON_SWORD"))
            write.writerow(dict(common, actor="RED", x=.84 if 14<=t<26 else 0, z=2 if t<2 else 2.6,
                                 bodyHeight=.85, ground="false" if 2<=t<=10 or 14<=t<=22 else "true",
                                 los="true", rest=0, biteWait=0))
    with file.open("ab") as stream:
        stream.write(b'80,sample,P,\xec')
    rows = list(episodes(file))
    assert [r["count"] for r in rows] == [1,2,1,1,2]
    assert [r["result"] for r in rows] == ["direct","bite","closed","direct","pending"]
    assert rows[0]["room"] == 3 and rows[0]["land"] == 9 and rows[0]["out"] == .6
    assert rows[0]["aim"] and not rows[1]["aim"] and rows[0]["state"] == 1
    assert "aim" not in rows[3] and "aim" not in rows[4]
    assert len(list(episodes(file, 28))) == 3
    print("Combo reader PASS, victim pairing, 28-tick window, reply, sweep, thorns, landing, missing and live samples")


if __name__ == "__main__":
    with TemporaryDirectory() as temp:
        synthetic(Path(temp))
