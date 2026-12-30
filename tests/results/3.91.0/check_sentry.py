"""Check the paired wilderness replay with local Chromium."""
from argparse import ArgumentParser
from pathlib import Path
from playwright.sync_api import sync_playwright

TEST=r"""async all=>{
 const need=(b,m)=>{if(!b)throw Error(m+' '+state.game?.id)};
 const width=()=>need(document.documentElement.scrollWidth<=innerWidth+1,'page overflows '+innerWidth);
 async function finish(){
   for(let n=0;n<200&&!state.rounds&&$('error').hidden;n++)await new Promise(r=>setTimeout(r,10));
   need($('error').hidden&&state.rounds?.length===2,'open '+$('error').textContent);
   need(state.game.id===+$('game').value,'selected');
 }
 width();
 $('focus').click();need(!$('focus').checked,'full map');$('focus').click();
 $('lines').click();$('numbers').click();$('target').click();
 const map=$('map0'),point=state.rounds[0].points[0],rect=map.getBoundingClientRect();
 map.dispatchEvent(new MouseEvent('click',{clientX:rect.left+point[0]*rect.width/W,clientY:rect.top+point[1]*rect.height/H}));
 need(state.actor!==null&&$('note0').textContent.includes('체력'),'select');
 map.dispatchEvent(new KeyboardEvent('keydown',{key:'ArrowLeft'}));
 $('lines').click();$('numbers').click();$('target').click();
 for(const tab of document.querySelectorAll('summary'))tab.click();
 width();
 const opened=new Set();
 for(const suite of $('suite').options){
   $('suite').value=suite.value;loadGear();await finish();
   for(const gear of $('gear').options){
     $('gear').value=gear.value;update();await finish();
     for(const condition of $('result').options){
        if(condition.disabled)continue;
        $('result').value=condition.value;populate();await finish();
        need(state.games.every(x=>gate[condition.value](...x.stats)),'wrong filter');
        width();
     }
     $('result').value='all';populate();await finish();
     if(state.games.length>1){
       $('game').selectedIndex=0;await choose();
       const id=state.game.id;
       $('next').click();await finish();need(state.game.id!==id,'next');
       $('prev').click();await finish();need(state.game.id===id,'prev');
     }
     for(const n of [6,12])for(const m of [6,12]){
       $('size').value=n;$('escort').value=m;update();await finish();
       need(state.games.every(g=>g.n===n&&g.m===m&&g.suite===suite.value&&g.gear===gear.value),'sizes');
       for(const g of all?state.games:state.games.slice(-1)){
         $('game').value=g.id;await choose();await finish();
         need(g.id===state.game.id,'game');
         seek(1);need(state.rounds.every(r=>r.points.length===1+g.n+g.m),'opening');
         seek(260);seek(370);seek(9999);
         need(state.time===Math.max(...g.stats.map(x=>x.tick)),'end');
         need($('stats0').innerText.length>5&&$('stats1').innerText.length>5,'result missing');
         opened.add(g.id);
       }
       width();
     }
     $('size').value='0';$('escort').value='0';update();await finish();
   }
 }
 if(all)need(opened.size===D.games.length,'coverage');
 return [opened.size,D.games.length,Object.keys(D.sites).length]
}"""


def check(path,shots):
    with sync_playwright() as p:
        try: browser=p.chromium.launch()
        except Exception: browser=p.chromium.launch(channel='msedge',args=['--disable-gpu'])
        for width in (1366,850,390,320):
            page=browser.new_page(viewport={'width':width,'height':1000})
            errors=[]
            page.set_default_timeout(120000)
            page.on('pageerror',lambda e:errors.append(str(e)))
            page.on('request',lambda req:errors.append(req.url[:75]) if req.url.startswith(('http:','https:'))else None)
            page.goto(path.resolve().as_uri())
            page.wait_for_function("!!state.rounds||!$('error').hidden")
            assert page.locator('#error').is_hidden(),page.locator('#error').inner_text()
            if shots:
                shots.mkdir(parents=True,exist_ok=True)
                page.screenshot(path=shots/f'guard{width}.png',full_page=True)
            page.locator('#play').click()
            page.wait_for_function('state.play&&state.time>265')
            page.locator('#play').click()
            result=page.evaluate(TEST,width>1100)
            assert not errors,errors[:4]
            print(width,'checked',result,flush=True)
            page.close()
        browser.close()


if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    p=ArgumentParser(description=__doc__)
    p.add_argument('html',type=Path)
    p.add_argument('--shots',type=Path)
    a=p.parse_args()
    check(a.html,a.shots)
