"""Playwright replay link, filter and download checks, desktop and phone widths."""
import sys
sys.stdout.reconfigure(encoding='utf8')
from playwright.sync_api import sync_playwright
from pathlib import Path
import csv
from argparse import ArgumentParser
if not __debug__:raise RuntimeError('Keep assertions enabled')
p=ArgumentParser(description=__doc__)
p.add_argument('atlas',type=Path)
p.add_argument('--available',action='store_true',help='only during a partial build')
a=p.parse_args()
path=a.atlas.resolve()
with sync_playwright()as pw:
 try:br=pw.chromium.launch()
 except:br=pw.chromium.launch(channel="msedge",args=['--disable-gpu'])
 errors=[]
 pg=br.new_page(accept_downloads=True)
 pg.set_default_timeout(135000)
 pg.on('pageerror',lambda e:(print('error',str(e)),errors.append(str(e))))
 pg.goto(path.as_uri())
 pg.wait_for_function('document.body.dataset.ready')
 print(pg.evaluate('[data.length,$("inventory").textContent,$("ci").textContent,visible.length]'))
 assert pg.evaluate("selected.length===248 && sum(selected,'a','ownerDead')===102 && sum(selected,'b','ownerDead')===51 &&visible.length===20")
 assert a.available or pg.evaluate('data.length===7536&&new Set(Object.values(D.files)).size===12')
 for w in (1310,390):
  pg.set_viewport_size({'width':w,'height':1020})
  pg.locator('#reset').click()
  pg.evaluate('scrollTo(0,0)')

  print('checked',pg.evaluate("""()=>{
    let checked=0,names=new Set(),links=new Set();
    for(let r of data){
     let l=link(r);
     let url=new URL(l,location.href);
     let p=new URLSearchParams(url.hash.slice(1));
     if(!l.includes('.html#')||p.get('mode')!==r.mode||p.get('site')!==D.sites[r.site][0]||p.get('n')!=r.n||p.get('enemyN')!=r.pet)throw Error('link');
     const duty=['team','posts','opener','dual','reply','duel','engage'].indexOf(r.role);
     const equal=['visitor','host','walk-visitor','walk-host'].indexOf(r.role.replace(/^spar-/,''));
     if(duty>0&&(+p.get('campA')!==duty*2||+p.get('campB')!==duty*2+1||!l.includes('-camps.html')))throw Error('duty');
     if(equal>=0&&(+p.get('campA')!==equal*2||+p.get('campB')!==equal*2+1||!l.includes(r.role.startsWith('spar-')?'-spar.html':'-parity.html')))throw Error('parity');
     links.add(l)
     for(let n of ['all',r.n])for(let pet of (r.pet?['all',r.pet]:[0]))for(let m of ['all',r.mode])names.add([r.role,r.phase,n,pet,m].join('|'))
    }
    for(let key of names){
     let [role,phase,ours,pets,mode]=key.split('|');
     filter(new URLSearchParams({role,phase,ours,pets,mode}));
     if(!selected.length||selected.some(r=>r.role!==role||r.phase!==phase||(ours!='all'&&r.n!=ours)||(pets=='all'?r.pet===0:r.pet!=pets)||(mode!='all'&&r.mode!=mode)))throw Error('population '+key)
     if(groups.length!== (phase==='first'?31:32))throw Error('missing sites');
     if(/NaN|undefined|null|Infinity/.test(document.body.innerText))throw Error('render '+key);
     if(document.documentElement.scrollWidth>innerWidth+1)throw Error('viewport '+innerWidth+' '+key);
     checked++;
    }
    if(links.size!==data.length)throw Error('links repeated');
    return [checked,links.size]
  }"""))
  pg.locator('#reset').click()
  pg.locator('#effect>summary').click()
  pg.wait_for_function('sizeCases.length===124')
  assert '−35.5 ~ −14.5%p'in pg.locator('#scalePairs').inner_text(),pg.locator('#scalePairs').inner_text()
  assert '−26.2%p ~ −14.9%p'in pg.locator('#ci').inner_text(),pg.locator('#ci').inner_text()
  assert pg.evaluate("sizeCases.every(p=>p[6].n===6 && p[12].n===12 && p[6].pet===p[12].pet)")
  assert '24 → 8판'in pg.locator('#scalePairs').inner_text()
  assert '감소 17'in pg.locator('#scalePairs').inner_text()
  assert pg.evaluate("document.documentElement.scrollWidth<=innerWidth+1")

  pg.locator('#ours').select_option("6")
  pg.locator('#pets').select_option("12")
  assert pg.evaluate("sizeCases.length===62&&sizeCases.every(p=>p[6].pet===12)")
  with pg.expect_download()as dl:
   pg.locator('#twoSizes').click()
  pairs=list(csv.DictReader(dl.value.path().open(encoding='utf8')))
  assert len(pairs)==62 and all(a['larger_side']=='team'and a['fixed']=='12'and 'enemyN=12'in a['replay12']and 'n=6&'in a['replay6']for a in pairs)
  assert sum(int(z['v3901_large'])for z in pairs)==8 and sum(int(z['v3901_small'])for z in pairs)==24
  pg.locator('#sideToGrow').select_option("pet")
  assert pg.evaluate("sizeCases.length===62 && sizeCases.every(p=>p[6].n===6 && p[12].pet===12 && p[6].pet===6)")
  assert '17 → 24판'in pg.locator('#scalePairs').inner_text()
  pg.locator('#share').click()
  pg.wait_for_function("location.hash.includes('compare=pet')")
  pg.reload()
  pg.wait_for_function('document.body.dataset.ready')
  assert pg.evaluate("$('effect').open && val('sideToGrow')==='pet' && sizeCases.length===62")
  pg.locator('button[data-f="lostBy"]').click()
  assert pg.locator('#twoSizes').is_disabled()
  pg.locator('#reset').click()
  assert pg.evaluate("!$('effect').open")
  pg.locator('#role').select_option("wild")
  pg.locator('#pets').select_option("0")
  pg.locator('#mode').select_option("switch")
  pg.locator('button[data-f="cleanWin"]').click()
  assert pg.evaluate("selected.length===62&&sum(selected,'b','cleanWin')===31")
  pg.locator('button[data-place="A03"]').click()
  assert pg.evaluate("visible.length===2&&visible[0].site==='A03'")
  pg.locator('#share').click()
  pg.wait_for_function("location.hash.includes('metric=cleanWin')")
  url=pg.url
  pg.goto('about:blank');pg.goto(url)
  pg.wait_for_function('document.body.dataset.ready')
  assert pg.evaluate("metric==='cleanWin'&&selected.length===62&&visible.length===2&&visible[0].site==='A03'")
  pg.locator('#clear').click()
  with pg.expect_download()as dl:
   pg.locator('#pass').click()
  lines=list(csv.DictReader(dl.value.path().open(encoding='utf8')))
  assert len(lines)==62 and all(x['role']=='wild' and x['pattern']=='switch'and x['escort']=='0'for x in lines)
  pg.locator('#reset').click()
  pg.locator('#slice').select_option('exchange')
  assert pg.evaluate("visible.length===229&&visible.every(x=>x.b.both===1)")
  assert pg.locator('#records tr a').first.get_attribute('href').endswith('jump=cross')
  if w==1310:
   with pg.expect_popup()as pop:
    pg.locator('#records tr a').first.click()
   tab=pop.value
   tab.wait_for_function('document.body.dataset.loaded')
   print('trade',tab.evaluate("[document.body.dataset.loaded,now,selected[1],displaying.length]"))
   assert tab.evaluate("""()=>{const h=tracks[1].h.filter(e=>e[1]>=2&&e[2]>=2);const event=h.find(e=>rival(e[2])!==rival(h[0][2]));return event&&selected[1]===event[2]&&now===event[0]&&$('filterhit').value==='cross'&&$('book').open&&!!$('ledger').querySelector('.marked')}""")
   tab.close()
  pg.locator('#slice').select_option('engaged')
  assert pg.evaluate("visible.length>0&&visible.every(x=>x.b.both&&!x.a.both)")
  pg.locator('#slice').select_option('oneway')
  assert pg.evaluate("visible.every(x=>!x.b.both&&(x.b.guardWolfHits||x.b.escortWolfHits))")
  pg.locator('#pets').select_option('0')
  assert pg.evaluate("val('slice')==='all'&&visible.every(x=>!x.pet)")
  pg.locator('#reset').click()
  pg.locator('#after').click()
  assert pg.locator('#records tr').count()==8
  pg.locator('#before').click()
  assert pg.locator('#records tr').count()==12
  if w==390:
   pg.locator('#role').select_option("sword")
   with pg.expect_popup()as pop:
    pg.locator('#records tr a').first.click()
   tab=pop.value
   tab.wait_for_function('document.body.dataset.loaded')
   assert tab.evaluate("$('scope').value==='sword'&&$('filterhit').value==='owner'&&$('book').open")
   print('deep',tab.evaluate("[document.body.dataset.loaded,$('scrub').value,$('result1').textContent]"))
   tab.close()
 for w in (1310,390):
  pg.set_viewport_size({'width':w,'height':990})
  pg.goto(path.as_uri()+'#loss=0&dangerPhase='+('limited'if w==390 else 'fresh')+'&dangerBuild='+('1'if w==390 else '0'))
  pg.wait_for_function("$('fatalReview').open && fatalSubset.length")

  print('cases',w,pg.evaluate("""()=>{
    let seen=0, combos=0;
    for(let [p,b,t,v]of D.ends){
     for(let a of v){
      let q=new URLSearchParams(new URL(dangerLink(a,b),location.href).hash.slice(1));
      if(q.get('n')!='12'||q.get('enemyN')!='12'||+q.get('pick'+b)!==a[1]+2||+q.get('t')!==Math.max(1,a[2]-24)||q.get('site')!==D.sites[data[a[0]].site][0])throw Error('link');
      seen++;
     }
     $('dangerPhase').value=p;$('dangerBuild').value=b;
     for(let c of $('dangerCause').options)for(let d of $('dangerPlace').options){
       $('dangerCause').value=c.value;$('dangerPlace').value=d.value;fatalPage=0;danger();
       if(!fatalSubset.length!==$('fatalDown').disabled||document.documentElement.scrollWidth>innerWidth+1||/NaN|undefined|Infinity/.test($('fatalReview').innerText))throw Error('display');
       if(fatalSubset.some(e=>c.value!='any'&&c.value!==e[3]))throw Error(c.value);
       combos++
     }
    }
    if(seen!==327)throw Error(seen);
    restore();return [combos,seen,fatalSubset.length];
  }"""))
  pg.locator('#dangerPlace').select_option('help')
  pg.locator('#fatalNext').click()
  assert pg.evaluate('fatalPage===1')
  pg.locator('#share').click()
  pg.reload()
  pg.wait_for_function("$('fatalReview').open && fatalPage===1 && val('dangerPlace')==='help'")
  with pg.expect_download() as dl:pg.locator('#fatalDown').click()
  with open(dl.value.path(),encoding='utf-8-sig')as f:lines=list(csv.reader(f))
  assert len(lines)==1+pg.evaluate('fatalSubset.length') and all(len(x)==len(lines[0])for x in lines)
  with pg.expect_popup()as pop:pg.locator('#fatalRows a').first.click()
  tab=pop.value;tab.set_default_timeout(120000)
  tab.wait_for_function("document.body.dataset.loaded")
  expected=pg.evaluate("[+val('dangerBuild'),...fatalSubset[6].slice(1,3)]")
  print('target',expected,tab.evaluate("[document.body.dataset.loaded,now,selected]"))
  assert tab.evaluate("""([b,i,t])=>selected[b]===i+2 && now===t-24 && $('filterhit').value==='dog' && $('book').open && tracks[b].h.some(h=>h[0]===t&&h[1]===i+2)""",expected)
  tab.close()
 br.close()
 assert not errors
