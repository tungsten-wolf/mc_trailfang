"""Check all loaded fight summaries plus mobile, keyboard and timeline controls."""
from argparse import ArgumentParser
import csv,gzip
from pathlib import Path
from playwright.sync_api import sync_playwright

def inspect(file,screens=None):
    link=file.resolve().as_uri()
    with sync_playwright() as pw:
        try:br=pw.chromium.launch()
        except Exception:br=pw.chromium.launch(channel='msedge',args=['--disable-gpu'])
        errors=[]
        pg=br.new_page()
        pg.set_default_timeout(90000)
        pg.on('pageerror',lambda e:(errors.append(str(e)),print(e)))
        pg.goto(link)
        pg.wait_for_function('document.body.dataset.ready')
        assert pg.eval_on_selector('#area','e=>e.value')=='A04'
        assert pg.locator('#ticker').inner_text().startswith('118 / 201')
        assert pg.locator('#times button').all_inner_texts()==['10','10','10','10','1','1','2','3','8']
        assert '10' in pg.locator('#detail').inner_text()
        probe=pg.evaluate("""()=>{
            let q={};
            for(let g of D.games)for(let i=0;i<2;i++){
                side=i;
                let k=[g.mode,g.v,side].join('-'),tot=q[k]??(q[k]=[0,0,0,0,0,0]);
                const c=chain(g); c.forEach((v,j)=>tot[j]+=v);
            }
            side=+val('player');
            return {pilot:D.pilot,n:D.games.length,q};
        }""")
        if not probe['pilot']:
            assert probe['n']==1984
            with gzip.open(Path(__file__).resolve().parent/'exchanges/totals.csv.gz','rt',encoding='ascii')as f:
                used=0
                for row in csv.DictReader(f):
                    if row['n']!='0':continue
                    fields='hits changes windows answer26 repliedThenOther ownerDead'.split()
                    group='-'.join(row[k]for k in ('mode','build','side'))
                    assert probe['q'][group]==[int(row[k])for k in fields],group
                    used+=1
            assert used==len(probe['q'])==24
        else:assert probe['n']==15 and probe['q']['duel-candidate-0']==[115,76,84,62,37,12]
        for width in (1340,390):
            pg.set_viewport_size({'width':width,'height':972})
            pg.goto(link)
            pg.reload()
            pg.wait_for_function("document.body.dataset.ready")
            assert pg.evaluate("document.documentElement.scrollWidth<=innerWidth")
            if screens:pg.screenshot(path=str(screens)+str(width)+'.png',full_page=True)
            pg.locator('#times button').nth(4).click()
            assert pg.locator('#ticker').inner_text().startswith('103 /')
            assert pg.locator('#hits tr.pin').count()==1
            pg.locator('#prev').click()
            assert pg.locator('#ticker').inner_text().startswith('102 /')
            pg.locator('#next').click()
            assert pg.locator('#ticker').inner_text().startswith('103 /')
            pg.locator('#drop').click()
            assert '사망' in pg.locator('#detail').inner_text()
            pg.locator('#seek').press('ArrowRight')
            assert pg.locator('#ticker').inner_text().startswith('119 /')
            pg.locator('#plot g[data-event="3"]').click()
            assert pg.locator('#ticker').inner_text().startswith('20 /')
            pg.select_option('#filter','player')
            assert pg.locator('#hits tr').count()==10
            pg.select_option('#player','1')
            assert pg.locator('#times button').count()==3
            pg.locator('#last').click()
            assert pg.locator('#ticker').inner_text().startswith('201 /')
            pg.select_option('#area','A12')
            assert 'A12' in pg.locator('#target').inner_text()
            if not probe['pilot']:
                for mode in ('visitor','host','reply','duel','walk-host','walk-visitor'):
                    pg.select_option('#mode',mode)
                    pg.select_option('#version','base')
                    pg.select_option('#numbers','6v12')
                    for key in ('dry','pour') if mode in ('reply','duel') else ('dry',):
                        if mode in ('reply','duel'):
                            pg.select_option('#kind',key)
                        else:
                            assert pg.locator('#kind').is_disabled()
                            assert pg.locator('#kind').input_value()==key
                        assert pg.locator('#area option').count()==31
                        assert pg.locator('#open').get_attribute('href').startswith('TrailFang-3.90.1-')
            print(width,probe['n'],'indexed fights')
        assert not errors,errors
        br.close()

if __name__=='__main__':
    p=ArgumentParser(description=__doc__)
    p.add_argument('file',type=Path)
    p.add_argument('--screens')
    args=p.parse_args()
    inspect(args.file,args.screens)
