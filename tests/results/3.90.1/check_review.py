"""Optional Playwright smoke test of the local index and filtered replay links."""
from argparse import ArgumentParser
from pathlib import Path
from urllib.parse import urlparse,parse_qs
from playwright.sync_api import sync_playwright

def verify(f,shots,partial):
    root=f.resolve().parent
    with sync_playwright() as pw:
        try:br=pw.chromium.launch()
        except Exception:br=pw.chromium.launch(channel='msedge',args=['--disable-gpu'])
        page=br.new_page()
        errors=[]
        page.on('pageerror',lambda e:errors.append(str(e)))
        page.goto(f.resolve().as_uri())
        page.wait_for_function("document.body.dataset.loaded")
        for width,height in ((1280,920),(390,846)):
            page.set_viewport_size(dict(width=width,height=height))
            result=page.evaluate("""() => {
                let n=0,c=0;
                for(let r of $('role').children)for(let v of $('size').children){
                    r.click();v.click();let t=D.stats[role][size];
                    if(document.documentElement.scrollWidth>innerWidth+1)throw Error('width '+innerWidth);
                    if(document.querySelectorAll('[aria-pressed=true]').length!==2)throw Error('buttons');
                    if(!$('sample').textContent.includes(N(t.n)+'쌍'))throw Error('totals');
                    if($('charts').querySelectorAll('article').length!==3)throw Error('panels');
                    let list=$('clips').querySelectorAll('a');
                    if($('jump').hidden===!!D.links.atlas||$('records').hidden===!!$('links').childElementCount)throw Error('section visibility');
                    if(list.length!==(D.links.atlas?({active:4,logout:6,guard:3,feral:3})[role]:0))throw Error('links');
                    for(let a of list){
                        const q=new URLSearchParams(new URL(a.href).hash.slice(1));
                        if(size!=='all'&&q.get('ours')+'v'+q.get('pets')!==size)throw Error(a.href);
                        c++;
                    }
                    n++;
                }
                return [n,c,Object.keys(D.links).length];
            }""")
            assert result[:2]==[20,80 if page.evaluate('!!D.links.atlas')else 0] and (partial or result[2]==24)
            print('panels and filter targets',width,result)
            page.reload()
            assert page.evaluate("role==='feral'&&size==='12v12'")
            page.locator('[data-id=active]').click()
            page.locator('[data-id=all]').click()
            page.evaluate('scrollTo(0,0)')
            if shots:page.screenshot(path=str(shots/f'review-{width}.png'))
        names=page.evaluate('Object.values(D.links)')
        assert all((root/name).is_file()for name in names)
        if not partial:
            assert len(names)==len(set(names))==24
            assert page.locator('#links a').count()==15
        for role,ratio,count in [('active','6v12',62),('guard','12v12',93),('feral','6v6',93)]:
            if not page.evaluate('!!D.links.atlas'):break
            page.locator('[data-id='+role+']').click()
            page.locator('[data-id="'+ratio+'"]').click()
            link=page.locator('#clips a').first.get_attribute('href')
            page.locator('#clips a').first.click()
            page.wait_for_function('document.body.dataset.ready')
            q=parse_qs(urlparse(link).fragment)
            values=page.evaluate("[val('role'),val('ours'),val('pets'),val('phase'),selected.length]")
            assert values==[q[k][0]for k in ('role','ours','pets','phase')]+[count],values
            print('atlas',values)
            page.go_back()
            page.wait_for_function('document.body.dataset.loaded')
        assert not errors,errors
        br.close()

if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    p=ArgumentParser(description=__doc__)
    p.add_argument('index',type=Path)
    p.add_argument('--shots',type=Path)
    p.add_argument('--available',action='store_true')
    a=p.parse_args()
    verify(a.index,a.shots,a.available)
