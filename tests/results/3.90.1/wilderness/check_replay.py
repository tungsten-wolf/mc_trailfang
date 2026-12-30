"""Optional local Chromium check for generated wilderness replays.

Use Python with Playwright and an installed Chromium or Edge. No web server
or external scripts required. Test each archive and both viewport widths.
"""
import argparse
import sys
sys.stdout.reconfigure(encoding='utf8')
from playwright.sync_api import sync_playwright
from pathlib import Path
def verify(link,decode=True):
 with sync_playwright() as pw:
  try:br=pw.chromium.launch()
  except Exception:br=pw.chromium.launch(channel='msedge',args=['--disable-gpu'])
  errors=[]
  pg=br.new_page()
  pg.on('pageerror',lambda e:(print(str(e)[:160]),errors.append(str(e))))
  pg.set_default_timeout(160000)
  pg.goto(Path(link).resolve().as_uri())
  pg.wait_for_function('document.body.dataset.loaded')
  print('opened',link,pg.title(),pg.locator('#count').inner_text())
  if decode:
   print(pg.evaluate("""async()=>{
    let seen=0,max=0;
    for(const set of D.sets){
     let indexed=set.scores.filter(s=>s.i>=0);
     if(indexed.length!==set.data.length||new Set(indexed.map(v=>v.i)).size!==indexed.length)throw Error('duplicate');
     for(let i=0;i<indexed.length;i+=8){
      await Promise.all(indexed.slice(i,i+8).map(async(v)=>{
       let q=await unpack(set.data[v.i]), count=v.n+2+(v.escort||0);
       if(q.p.length!==count||!q.p[1].length||!q.h.length||q.h.some(e=>e[0]<1||e[0]>v.tick||e[1]>=count||e[2]>=count))throw Error('events '+v.site);
       if(q.p.some((p,i)=>!(D.offline&&i===0)&&(!p.length||p.some(f=>!set.why[f[6]]))))throw Error('track '+v.site);
       max=Math.max(max,q.h.length);seen++;
      }))
     }
    }
    return [seen,max,D.sets.length]
   }"""))
  for width in [1300,390]:
   pg.set_viewport_size({'width':width,'height':970})
   checked=pg.evaluate("""async()=>{
     let count=0, site=0, visible=false;
     const list=id=>[...$(id).options].filter(o=>!o.hidden).map(x=>x.value);
     if(D.defend&&list('scope').length!=6)throw Error('missing comparison');
     for(const scope of (D.active||D.offline?list('scope'):[$('scope').value])){
      for(const t of list('mode')){
       for(const n of list('n')){
        for(const e of D.rivals?list('enemyN'):['6']){
         if(e==='0'&&(scope!=='both'||D.extra||D.meetings))continue;
         $('scope').value=scope;$('mode').value=t;$('n').value=n;$('enemyN').value=e;
         $('site').selectedIndex=(site++ % $('site').options.length);
         delete document.body.dataset.loaded;
         $('mode').dispatchEvent(new Event('change'));
         for(let j=0;j<550&&!document.body.dataset.loaded;j++)await new Promise(r=>setTimeout(r,8));
         if(!document.body.dataset.loaded||$('loading').textContent)throw Error('load '+t+':'+$('loading').textContent);
         if(matches.length!==$('site').options.length||matches.some(x=>x.length!==2||x.some(r=>!r)))throw Error('match');
         if(D.rivals&&active[1].escort!==Number(e))throw Error('escort size');
         if(active.some(r=>r.n!==Number(n))||tracks.length!==2)throw Error('actors');
         $('start').click();$('keys1').lastChild.click();$('end').click();
         if(+$('scrub').value!==Math.max(...active.map(x=>x.tick)))throw Error('seek');
         if(/NaN|undefined|null/.test(document.body.innerText))throw Error('display values');
         if(document.documentElement.scrollWidth>innerWidth+2)throw Error('width '+innerWidth+' '+document.documentElement.scrollWidth+' '+scope);
         count++;
        }
       }
      }
     }
     $('prev').click();
     return [count,$('score1').textContent]
    }""")
   print('cases',width,checked)
   pg.wait_for_function("document.body.dataset.loaded")
   pg.locator('#start').click()
   pg.locator('#play').click()
   pg.wait_for_function("document.querySelector('#scrub').value>1")
   pg.locator('#play').click()
   pg.evaluate('window.scrollTo(0,0)')

  if pg.evaluate("!!D.meetings"):
   picked=pg.evaluate("""async()=>{
     let pairs=0,total=D.parity?(D.walk?8:4):D.engage?14:12;
     if($('camps').hidden||D.sets.length!==total||$('campA').options.length!==total||$('campB').options.length!==total)throw Error('campaign options');
     for(let i=0;i<total;i++)for(let j=0;j<total;j++){
       delete document.body.dataset.loaded;
       $('campA').value=i;$('campB').value=j;
       $(i%2?'campA':'campB').dispatchEvent(new Event('change'));
       for(let k=0;k<650&&!document.body.dataset.loaded;k++)await new Promise(r=>setTimeout(r,5));
       const isSide=(b,k)=>groups[b].set===D.sets[k]&&D.sets[k].scores.includes(active[b])&&groups[b].rows.length===31&&active[b].site===idSite();
       if(!document.body.dataset.loaded||!isSide(0,i)||!isSide(1,j)||$('loading').textContent)throw Error('Pair '+i+', '+j);
       if((i===j)!==$('reading').textContent.includes('같은 기록'))throw Error('same record');
       if(document.documentElement.scrollWidth>innerWidth+2)throw Error('width '+i+','+j);
       pairs++;
     }
     const a=D.parity?1:7,b=D.parity?3:11;
     $('campA').value=b;$('campB').value=a;
     $('n').value='12';$('enemyN').value='12';$('mode').value='dry';
     delete document.body.dataset.loaded;
     $('swapCamps').click();
     for(let k=0;k<650&&!document.body.dataset.loaded;k++)await new Promise(r=>setTimeout(r,5));
     if($('campA').value!=a||$('campB').value!=b||groups[1].set!==D.sets[b]||groups[0].set!==D.sets[a])throw Error('exchange');
     $('book').open=true;$('filterhit').value='all';listHits();
     const row=$('ledger').lastChild;
     if(!row||row.tagName!=='BUTTON')throw Error('no ledger rows');
     row.click();$('bookmark').click();
     return [pairs,$('copybox').value,$('scrub').value,idSite(),selected.slice()]
   }""")
   print('pairs',picked[0],picked[1].split('#')[1])
   pg.goto('about:blank')
   pg.goto(picked[1])
   pg.wait_for_function("document.body.dataset.loaded&&document.getElementById('book').open")
   assert pg.evaluate("[+$('campA').value,+$('campB').value,+$('n').value,+$('enemyN').value, $('mode').value,$('scrub').value,idSite(),selected.slice()]")==[*([1,3]if picked[0] in (16,64) else [7,11]),12,12,'dry',*picked[2:]]
   assert pg.evaluate("!!document.querySelector('#ledger .marked')")
  br.close()
  assert not errors

if __name__=='__main__':
 p=argparse.ArgumentParser(description=__doc__)
 p.add_argument('html',nargs='+',type=Path)
 p.add_argument('--quick',action='store_true',help='skip decoding every fight')
 args=p.parse_args()
 if not __debug__:p.error('Run without python -O')
 for path in args.html:verify(path,not args.quick)
