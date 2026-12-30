"""Compare decisions on the same natural waterline at the same target TPS.

Draw only targets that were actively followed. Do not use inferred waypoints
after a native path or a body collision has displaced a swimmer.
"""
from argparse import ArgumentParser
from collections import defaultdict
import math
from pathlib import Path

import bank_view
import elevation
import exits

NAMES={'retire':'3.91.1','repeat':'같은 버전 반복','old':'3.91.0','look':'착지 직후 탐색',
       'split':'높은 턱 둘째','pair':'높은 턱 셋째','wide':'넓은 길 선호','both':'높은 턱과 탐색',
       'low':'두 번째부터','queue':'세 번째부터','turn':'분산과 탐색'}
NOTES={'repeat':'코드를 바꾸지 않고 다시 측정했습니다.',
       'old':'이 탭에서만 오른쪽이 3.91.0입니다.',
       'look':'좁은 턱에 올라서자마자 마른 길을 찾습니다.',
       'split':'주인이 한 칸 넘게 위에 있으면 두 번째부터 긴 물길을 검토합니다.',
       'pair':'주인이 한 칸 넘게 위에 있으면 세 번째부터 긴 물길을 검토합니다.',
       'wide':'주인이 한 칸 넘게 위에 있으면 첫 늑대도 먼 출구를 살핍니다.',
       'both':'한 칸 넘는 높이 조건과 착지 직후 탐색을 조합했습니다.',
       'low':'주인과의 단차가 0.6칸을 넘으면 두 번째부터 긴 물길을 검토합니다.',
       'queue':'주인과의 단차가 0.6칸을 넘으면 세 번째부터 긴 물길을 검토합니다.',
       'turn':'두 번째부터 분산하고 좁은 턱에서 바로 마른 길을 찾습니다.'}


def convert(record):
    seen={t:pos for t,act,pos in record['decisions'] if act}
    first=next((t for t in seen if not record['exit'] or t<=record['exit']),0)
    r=dict(record,**elevation.station(record))
    r['motion']=[None]*len(record['line'])
    r['two']=bool(r['safe'] and r['near2'])
    line,pilot=bank_view.natural_record(r)
    for t,(x,y,z) in seen.items():
        line['line'][t-1].append([1000*x+500,1000*y,1000*z+500])
    line.update(pick=first,wide=bool(first and seen[first]!=exits.NARROW))
    return line,pilot


def load(data,rate,key):
    table,starts,ground=exits.read(data,key,rate=rate)
    groups=defaultdict(dict)
    for (site,n,i),r in table.items():groups[site,n][i]=convert(r)
    return groups,starts,ground


def compare(data,rate,arms):
    a,starts,surface=load(data,rate,'retire')
    by_site=defaultdict(list)
    for (site,x,z),(y,kind) in surface.items():by_site[site].append([x,z,y,kind])
    for key in arms:
        b,second,terrain=load(data,rate,key)
        assert a.keys()==b.keys() and starts.keys()==second.keys() and surface==terrain
        assert max(math.dist(starts[k],second[k]) for k in starts)<100
        for (site,n) in sorted(a):
            label='반복 '+str(int(site[1:3]))
            row=bank_view.pack(key,label,'9840117 · s06_bank',rate,by_site[site],(a[site,n],b[site,n]))
            row.update(names=[NAMES['retire'],NAMES[key]],note=NOTES[key])
            yield row


def main():
    if not __debug__:raise RuntimeError('Keep assertions')
    p=ArgumentParser(description=__doc__)
    p.add_argument('output',type=Path)
    p.add_argument('--arms',nargs='+',choices=list(NOTES),default=['repeat','look','low','queue','turn'])
    p.add_argument('--data',type=Path,default=exits.HERE/'exits'/'corner')
    p.add_argument('--rate',type=int,default=88,choices=(20,88))
    o=p.parse_args()
    assert len(set(o.arms))==len(o.arms)
    rows=list(compare(o.data,o.rate,o.arms))
    bank_view.write(o.output,rows[0]['names'],rows)


if __name__=='__main__':main()
