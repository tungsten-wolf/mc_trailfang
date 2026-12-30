"""Cross-section of the recorded rescue boundary. Unit is one block, height zero is the lip."""
from pathlib import Path
import argparse
import gzip
import json

HERE = Path(__file__).resolve().parent


def section():
    # The x=7 strip is one cell beyond the original abutment (x=6). Vertical
    # indices use the same *top* of the block convention as show.fragments.
    with gzip.open(HERE / "deltas.csv.gz", "rt", encoding="ascii") as f:
        palette = [s.split(":")[1].split("[")[0] for s in f.readline().strip().split(";")]
        crop = f.readlines()[14].strip().split(",")
    if list(map(int, crop[:5])) != [14, 78540, 532, 51, 456]:
        raise ValueError("unexpected ledge")
    blocks = []
    for z in range(-2, 3):
        for h in range(-4, 3):
            key = ord(crop[-1][(7 + h) * 625 + (12 + z) * 25 + 13]) - 65
            block = palette[key]
            if block == "air":
                continue
            if block not in ("basalt", "lava"):
                raise ValueError((h, z, block))
            blocks.append((z, h, block))
    return blocks


def chart(views, table):
    columns = [r for r in table if r["start"].startswith("frame")]
    data = []
    for group in columns:
        original = int(group["start"][5:])
        choices = [v for v in views if v["left"]["info"].get("pairedLip") and
                   v["left"]["info"]["series"] == "ledge" and
                   int(v["left"]["info"]["run"]) % 2 == (original == 49)]
        if len(choices) != 1:
            raise ValueError(group)
        panes = []
        for k, mode in (("left", "PASS"), ("right", "OFF")):
            obj = choices[0][k]
            info = obj["info"]
            if info["mode"] != mode or int(info["direct"]) or info["mob"] != "RAVAGER":
                raise ValueError(info)
            path = [[p[i] for i in (0, 2, 3, 8, 10, 11)] for p in obj["p"][:12]]
            if [p[0] for p in path] != list(range(1, 13)):
                raise ValueError((k, path))
            panes.append(dict(path=path, events=obj["h"], width=float(info["width"]), height=float(info["height"])))
        data.append(dict(number=original, panes=panes))
    if len(data) != 2:
        raise ValueError("expected two reconstructions")

    def total(k):
        return sum(r[k] for r in columns)

    payload = dict(blocks=section(), pairs=data, n=total("n"), deeper=total("oneDeeper"),
                   hits=total("hurt"), off=total("otherHurt"))
    template = (HERE / "ledge.template.html").read_text(encoding="utf8")
    return template.replace("__PROFILE__", json.dumps(payload, separators=(",", ":"), allow_nan=False))


def render(folder, out):
    import lip
    clips = []
    table = lip.verify(folder, clips)
    head = """<!doctype html><html lang="ko"><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>현무암 삼각주 14번 · TrailFang 3.90.0</title>
<style>body{margin:0;background:#0c1519;color:#e9f5f2;font:16px/1.58 system-ui,'Malgun Gothic',sans-serif}
main{max-width:930px;margin:auto;padding:clamp(12px,3vw,34px)}h1{letter-spacing:-.04em;font-size:clamp(23px,4vw,36px);line-height:1.22;margin:10px 0}
header p{margin:7px 0 20px;color:#b9cdcb}header small{color:#7bdac6;letter-spacing:.14em;font-weight:750}
footer{font-size:14px;color:#a8bfbe;line-height:1.7;padding:0 4px}</style>
<main><header><small>TRAILFANG 3.90.0　 /　 14</small>
<h1>파괴수에 밀리면 어디에 착지할까?</h1>
<p>네더에서 복제한 같은 절벽 위, 늑대는 이미 마지막 발판을 벗어났습니다. 공격을 막고 두 몸이 서로 밀 수 있는지만 바꿨습니다.</p></header>"""
    foot = """<footer>Paper 26.4 · 현무암 삼각주 14번 · 지형 시드 78540 · 원래 바닥 (532, 51, 456)<br>
끝선 통과 시험에서 다친 두 늑대의 위치와 속도를 사용했습니다. 두 위치에서 각각 60쌍씩, AI는 새로 시작했습니다.
실제 플레이에서 이 위치까지 밀리는 빈도는 알 수 없습니다.</footer></main></html>"""
    out.parent.mkdir(exist_ok=True, parents=True)
    out.write_text(head + chart(clips, table) + foot, encoding="utf8", newline="\n")


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--from-dir", type=Path, default=HERE / "lip")
    p.add_argument("--html", type=Path, required=True)
    args = p.parse_args()
    render(args.from_dir, args.html)
