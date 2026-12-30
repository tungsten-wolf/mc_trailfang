"""Choose natural hazards with enough local room for a moving owner and a pack.
No AI outputs are used. Keep a separate region and world seed for validation.
"""
import sys
import gzip
from pathlib import Path
bdir = Path(__file__).resolve().parents[2] / "3.90.0/bodies"
sys.path.insert(0, str(bdir))
from select_delta import Area, DIRECTIONS
def starts(area,minimum=4):
    for site in area.choices():
        x,y,z,u,v,_,_,risk,hx,hz,_ = site
        if not 8<y+1<=60 or hz==0:
            continue
        def floor(i,j):
            def tile(h):
                return area.tile(x+u*i-v*j, y+h, z+v*i+u*j)&32767
            return tile(0) in area.floor and tile(1)==tile(2)==area.air
        pads=[(i,j) for i in range(-5,2) for j in range(-5,6) if (i or j) and floor(i,j)]
        if len(pads)<minimum:continue
        owners=[]
        for i,j in pads:
            if not 11<=i*i+j*j<=29:continue
            reach=sum(floor(i+r,j+s) and floor(i+2*r,j+2*s) for r,s in DIRECTIONS)
            area3=sum(floor(i+r,j+s)for r in range(-1,2)for s in range(-1,2))
            if reach and area3>=4:owners.append((area3,reach,-(i+4)**2-j*j,i,j))
        if not owners:continue
        space,reach,dist,i,j=max(owners)
        yield (space,reach,len(pads),x,y,z,u,v,i,j,risk,hx,hz)

GROUPS = {"explore": (78540, 17711), "repeat": (75025, 28657), "islands": (46368,)}


def sample(label,minimum=4):
    parts = []
    palette = []
    for hot, seed in enumerate(GROUPS[label]):
        area = Area(bdir / ("survey.gz" if seed == 78540 else f"holdout/{seed}-survey.gz"))
        assert area.seed == seed and area.origin[1] == 18
        sites = [p for p in starts(area,minimum) if (p[-3] >= 4) == (hot or label == "islands")]
        for name in area.palette:
            if name not in palette:
                palette.append(name)
        table = [palette.index(n) for n in area.palette]
        assert max(table) <= ord("~") - 65
        selected = []
        for _ in range(24 if label == "islands" else 12):
            def score(site):
                separation = min((sum((a-b)**2 for a,b in zip(site[3:6],p)) for p in selected), default=10000)
                return separation, site[0], site[1], site[2]
            site = max([q for q in sites if q[3:6] not in selected], key=score)
            selected.append(site[3:6])
            _,_,_,x,y,z,u,v,ox,oz,risk,hx,hz=site
            position = [a+b for a,b in zip((x,y,z),area.origin)]
            header = [len(parts),seed,*position,u,v,ox,oz,risk,hx,hz]
            raw = "".join(chr(65+table[area.tile(x+u*i-v*k, h, z+v*i+u*k) & 32767])
                          for h in range(y+9) for k in range(-12,13) for i in range(-12,13))
            parts.append(",".join(map(str,header))+","+raw)
    if len(parts) != 24:
        raise ValueError("Expected 24 sites")
    return (";".join(palette)+"\n"+"\n".join(parts)+"\n").encode("ascii")


def write(name, file, minimum=4):
    with file.open("wb") as raw, gzip.GzipFile(fileobj=raw, mode="wb", filename="", mtime=0) as out:
        out.write(sample(name,minimum))
