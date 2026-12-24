"""Compare raw Paper collidesAt observations to the offline walkable plane.
The report reads a ShapeMotion capture. No server or player required.
"""
import argparse
import base64
from pathlib import Path
from mesh_probe import layer, route, locate, direct_clear


def read(file, tag):
    records = {}
    for line in file.read_text(encoding='utf-8-sig').splitlines():
        kind, present, text = line.partition(tag+' ')
        if not present:
            continue
        row = dict(pair.split('=',1) for pair in text.split())
        key = (row['mode'],row['name']) if tag=='RUN' else row['name']
        if key in records:
            raise ValueError(f'duplicate {key}')
        records[key] = row
    return records


def compare(name, geom, data):
    half, h = float(data['width'])/2, float(data['height'])
    boxes=[('SHAPE',*map(float,box.split(','))) for box in geom['boxes'].split('~') if box]
    flat=(-2,-2,3,4)
    floor=[('GRASS_BLOCK',-2,-2,-1,3,4,0.)]
    view=layer(flat,floor+boxes,0.,h)
    cells=view.mesh(half)
    bits=int.from_bytes(base64.b64decode(data['data'],validate=True),'little')
    assert int(data['blocked']) == bits.bit_count() and bits.bit_length()<=48*48
    for i in range(48):
        for j in range(48):
            p=(-1+.0137+i/16,-1+.0137+j/16)
            paper=not bool((bits>>(i*48+j))&1)
            predicted=bool(locate(cells,p))
            assert predicted==paper, (name,i,j,p,predicted,paper)
    a,b=(.5,-.5),(.5,2.5)
    path=route(cells,a,b)
    assert path and all(direct_clear(view,half,p,q) for p,q in zip(path,path[1:])),name
    narrow=layer(flat,[('GLASS',0,-2,-1,1,4,0.)]+boxes,0,h).mesh(half)
    center=direct_clear(view,half,a,b)
    strip=bool(route(narrow,a,b))
    print(name,'points',48*48,'blocked',bits.bit_count(),'straight',center,'open',bool(path),'strip',strip)
    return center,strip


def check(file):
    shapes,planes,runs=[read(file,label) for label in ('SHAPE','PLANE','RUN')]
    assert len(shapes)==16 and len(planes)==16 and len(runs)==224
    for n,geom in shapes.items():
        center,strip=compare(n,geom,planes[n])
        assert center==strip==(n in ('flat','overhead'))
    assert all(row['roof']==row['hole']=='false' and row['hits']==row['ports']=='0'
               and float(row['end'].split(',')[1])>=-.01 for row in runs.values())
    modes=('LINK','LINK2','LINKSTRIP','LINKSTRIP2')
    for mode in modes:
        for n in shapes:
            result=runs[mode,n]
            blocked=mode.startswith('LINKSTRIP') and n in ('spire','hanging')
            assert (int(result['goal'])>0) != blocked,(mode,n,result)
            if n.startswith(('tip','desk')):
                assert result['link']==result['jumps']=='1' and int(result['steer'])>0,(mode,n,result)
    for n in shapes:
        for mode in ('LEFT','RIGHT','WIDELEFT','WIDERIGHT'):
            assert int(runs[mode,n]['goal'])>0
    for mode in dict.fromkeys(k[0] for k in runs):
        values=[row for (m,n),row in runs.items() if m==mode and n not in ('flat','cube')]
        print(mode,'reached',sum(int(row['goal'])>0 for row in values),'of',len(values),
              'jumped',sum(int(row['jumps'])>0 for row in values),'repeated',sum(int(row['jumps'])>1 for row in values))
    print('PASS 36864 comparisons, 224 movement samples including 28 controls, no damage or teleports')


if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('capture',type=Path)
    check(parser.parse_args().capture)
