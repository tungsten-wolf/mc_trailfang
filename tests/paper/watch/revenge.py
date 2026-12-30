"""Run the real guard patrol with or without the wild switch."""
import argparse
from pathlib import Path
import checks

CASES='RAID3,RAID6,RAID12,MEMORY,ANCHOR,DISGUISE,PEACE,HIDDEN,STRONG,RECENT,RAIDEDGE,BLOOD,BLEED,REPEAT,REPEAT12,LONG12'


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('paper',type=Path)
    p.add_argument('jar',type=Path)
    p.add_argument('out',type=Path)
    p.add_argument('--normal',action='store_true')
    p.add_argument('--cases',default=CASES)
    p.add_argument('--ticks',type=int,default=3900)
    a=p.parse_args()
    probe='PatrolProbe' if a.normal else 'PatrolProbe-wild'
    checks.run(a.paper.resolve(),a.jar.resolve(),a.out.resolve(),cases={probe:len(a.cases.split(','))},
               jvm=['-Dkinds='+a.cases, '-Dduration='+str(a.ticks), '-Drate=100'])


if __name__ == '__main__':
    main()
