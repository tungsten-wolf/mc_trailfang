"""Pick 12 lava edges and 12 drops in a fresh Paper basalt-deltas snapshot.

Only the geometry and the biome are inspected. The selector never reads wolf trials.
"""
import argparse
from array import array
from collections import Counter
import gzip
from pathlib import Path
from struct import unpack
import sys

HERE = Path(__file__).resolve().parent
DIRECTIONS = [(1, 0), (0, 1), (-1, 0), (0, -1)]


class Area:
    def __init__(self, path):
        with gzip.open(path, "rb") as stream:
            self.seed, cx, cz, w, low, high = unpack(">q5i", stream.read(28))
            self.origin = (cx*16, low, cz*16)
            self.n, self.height = 16*w, high-low+1
            self.tiles = array("H", stream.read(2*self.n**2*self.height))
            if sys.byteorder == "little":
                self.tiles.byteswap()
            self.palette = stream.read(unpack(">H", stream.read(2))[0]).decode("ascii").splitlines()
            if stream.read(1):
                raise ValueError("Unexpected data at end of sample")
        self.floor = {i for i, block in enumerate(self.palette) if block.split("[")[0].split(":")[1] in
                      {"blackstone", "basalt", "netherrack", "nether_gold_ore", "nether_quartz_ore",
                       "ancient_debris", "glowstone", "soul_soil", "crimson_nylium"}}
        self.air = self.palette.index("minecraft:air")
        self.lava = self.palette.index("minecraft:lava[level=0]")

    def tile(self, x, y, z):
        chunk = (z//16)*(self.n//16) + x//16
        return self.tiles[(chunk*self.height+y)*256 + z%16*16 + x%16]

    def choices(self):
        for y in range(10, self.height-9):
            for z in range(19, self.n-19):
                for x in range(19, self.n-19):
                    base = self.tile(x,y,z)
                    if base < 32768 or base-32768 not in self.floor or self.tile(x,y+1,z) & 32767 != self.air:
                        continue
                    for u,v in DIRECTIONS:
                        def cell(i,j,h=0):
                            return self.tile(x+u*i-v*j,y+h,z+v*i+u*j) & 32767

                        def clear(i,j):
                            return all(cell(i,j,h)==self.air for h in (1,2,3))

                        def stand(i,j):
                            return cell(i,j) in self.floor and clear(i,j)

                        if not stand(0,0) or not stand(4,0):
                            continue
                        if not all(clear(i,j) for i in (3,4,5) for j in (-1,0,1)):
                            continue
                        if not all(clear(i,0) for i in (1,2)):
                            continue
                        def risk(i,j):
                            if cell(i,j,1) != self.air:
                                return 0
                            if cell(i,j) == self.lava:
                                return 5
                            if cell(i,j) == self.air and cell(i,j,-1) == self.lava:
                                return 4
                            if all(cell(i,j,h)==self.air for h in (0,-1,-2,-3)):
                                return 3
                            return 0
                        risk_level, hx, hz = max((risk(i,j),i,j) for i,j in [(0,1),(0,-1),(-1,0)])
                        if not risk_level:
                            continue
                        pads = [(i,j) for i in range(-5,2) for j in range(-5,6) if 11<=i*i+j*j<=29 and stand(i,j)]
                        if not pads:
                            continue
                        ox, oz = min(pads, key=lambda s:(s[0]+4)**2+s[1]**2)
                        space = sum(clear(i,j) for i in (0,1,2) for j in (-1,1))
                        yield (x,y,z,u,v,ox,oz,risk_level,hx,hz,space)

    def pick(self):
        sites = list(self.choices())
        print(len(sites), "approaches", Counter(s[7] for s in sites))
        selected = []
        for hot in (True,False):
            for _ in range(12):
                def score(s):
                    separation = min((sum((a-b)**2 for a,b in zip(s[:3],other)) for other in selected),default=999)
                    return s[10], int(s[9]!=0), separation, s[7]
                candidates = [s for s in sites if (s[7]>=4)==hot and all(s[:3]!=p[:3] for p in selected)]
                selected.append(max(candidates,key=score))
        return selected

    def write(self, out):
        # DeltaCut indexes each ASCII byte relative to 'A'. Additional
        # Nether seeds can contain more than 26 distinct block states.
        if len(self.palette)>ord("~")-ord("A")+1:
            raise ValueError("Too many block states to encode")
        with out.open("wb") as raw, gzip.GzipFile(filename="",mode="wb",fileobj=raw,mtime=0) as dest:
            dest.write((";".join(self.palette)+"\n").encode("ascii"))
            for i,(x,y,z,u,v,ox,oz,level,hx,hz,_) in enumerate(self.pick()):
                actual = [a+b for a,b in zip((x,y,z),self.origin)]
                header = [i,self.seed,*actual,u,v,ox,oz,level,hx,hz]
                blocks = bytes(65+(self.tile(x+u*r-v*j,y+h,z+v*r+u*j)&32767)
                               for h in range(-7,9) for j in range(-12,13) for r in range(-12,13))
                dest.write((",".join(map(str,header))+",").encode("ascii")+blocks+b"\n")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("survey", type=Path)
    parser.add_argument("--out", type=Path, default=HERE / "deltas.csv.gz")
    args = parser.parse_args()
    Area(args.survey).write(args.out)
