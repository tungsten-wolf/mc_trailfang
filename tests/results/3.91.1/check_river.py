"""Verify the standalone paired player offline, including nested pack filters."""
from __future__ import annotations
import argparse
from pathlib import Path
from playwright.sync_api import sync_playwright

READY='state.frames!==null && !state.running && $("playback").getAttribute("aria-busy")==="false"'
CHECK=r"""async full=>{
 const ok=(q,n)=>{if(!q)throw Error(n+" / "+state.kind+" / "+innerWidth)};
 const change=(name,t)=>{let e=$(name);e.value=t;e.dispatchEvent(new Event("change"))};
 async function settle(){
  for(let i=0;!state.frames&&i<250&&$("status").hidden;i++)await new Promise(r=>setTimeout(r,12));
  ok(state.frames&&$("status").hidden,"Cannot load "+$("status").textContent);
  const {p,id,i}=state.row;
  ok(id===state.loaded&&+$("group").value===id&&+$("slot").value===i,"stale pack");
  ok(state.frames.length===3&&state.frames.every(l=>l.length===p.ticks),"ticks");
  ok(document.documentElement.scrollWidth<=innerWidth+1,"width");
  for(let id of ["oldRead","newRead","title","status","kpis","milestones","counter"]){
   let el=$(id);ok(el.scrollWidth<=el.clientWidth+1,id+" overflows");
   ok(!/undefined|NaN|NONE|Infinity/.test(el.textContent),el.textContent);
  }
  for(let id of ['height','left','right']){
    let el=$(id);
    ok(el.width>=110&&el.height>=90,"canvas "+id);
    ok(el.getContext('2d').getImageData(Math.round(el.width/2)-10,Math.round(el.height/2)-10,20,20).data.some(x=>x>0)||id==='height','empty canvas');
  }
 }
 const stats={};
 const groups=[...document.querySelectorAll('nav button')];
 for(const b of groups){
  b.click();await settle();
  const k=b.dataset.key;ok(k===state.kind,"tab");stats[k]={};
  for(const {value:rate}of [...$("speed").options]){
   change("speed",rate);await settle();
   let count=flat.filter(r=>r.p.kind===k&&r.p.rate===Number(rate)).length;
   stats[k][rate]=count;
   for(const {value:v}of [...$("filter").options]){
    change("filter",v);await settle();
    const fn=FILTERS.find(f=>f[0]===v)[2];
    ok(fn(state.row.a,state.row.b)&&state.items.every(q=>fn(q.a,q.b)),v);
    const x=state.items.indexOf(state.row);
    $("next").click();await settle();
    ok(state.items.indexOf(state.row)===(x+1)%state.items.length,'advance');
    $("prev").click();await settle();ok(state.items.indexOf(state.row)===x,'back');
    if(!full&&v!=='all')break;
   }
   change("filter","all");await settle();
   ok(state.items.length===count,"wrong filter");
   const sizes=[...$("size").options];
   for(let size of sizes.slice(1)){
    change("size",size.value);await settle();
    ok(state.items.every(x=>x.p.n===+size.value),"count");
    let el=$('slot');change('slot',el.options[el.length-1].value);await settle();
    ok(state.row.i+1===+size.value,"last wolf");
    $("time").value=1;$("time").dispatchEvent(new Event("input"));ok(state.t===1,"seek");
    $("forward").click();ok(state.t===2,"forward");$("back").click();ok(state.t===1,"back");
    for(const item of document.querySelectorAll('#milestones button')){
      item.click();ok(state.t===Number(item.dataset.tick),"milestone");
    }
    seek(100000);ok(state.t===state.row.p.ticks,"end");
    if(!full)break;
   }
   change("size","0");await settle();
  }
 }
 if(full){
  // Open all compressed recordings. The slider and maps depend on
  // per-slot order and on a single shared owner track.
  const tally=Object.values(stats).reduce((s,r)=>s+Object.values(r).reduce((a,b)=>a+b,0),0);
  ok(tally===flat.length,'population mismatch');
  for(const p of packs){
   const r=await unpack(p.blob);
   ok(r.map.length>0&&r.pilot.length===p.ticks&&r.lines.length===2,"pack");
   for(let j=0;j<2;j++){
    ok(r.lines[j].length===p.n&&p.stats[j].length===p.n,"wolves");
    for(let i=0;i<p.n;i++){
      let m=p.stats[j][i], q=r.lines[j][i];ok(q.length===p.ticks,"incomplete track");
      ok(q.filter(v=>v[3]&1).length===m.wet,"water duration");
      ok(q.findIndex(v=>v[4])+1===m.port,"first port");
      ok(q.findIndex(v=>v[5])+1===m.fall,"first injury");
      if(m.ok){
       ok(m.safe&&m.target>=1&&m.target<=p.ticks&&!m.port&&!m.fall,"unsafe success");
       const point=q[m.target-1];ok((point[3]&3)===2,"not grounded");
       if(isWild(p.kind))ok(Math.abs(r.pilot[m.target-1][1]-point[1])<=2000,"elevation");
       if(cape(p.kind))ok(point[1]>=73000,"low shelf");
       if(ford(p.kind))ok(q.slice(-8).every(x=>(x[3]&3)===2),"last ticks");
      }
    }
   }
  }
 }
 groups[0].click();groups[groups.length-1].click();await settle();
 return stats;
}"""


def test(html,shots=None):
    with sync_playwright() as pw:
        try:browser=pw.chromium.launch()
        except Exception:browser=pw.chromium.launch(channel='msedge',args=['--disable-gpu'])
        expected=None
        for width in (1366,768,390,320):
            page=browser.new_page(viewport=dict(width=width,height=910),offline=True)
            errors=[]
            page.on('pageerror', lambda err:errors.append(str(err)))
            page.on('request',lambda r:errors.append(r.url) if not r.url.startswith('file:') else None)
            page.goto(html.resolve().as_uri())
            page.wait_for_function(READY)
            if shots:
                shots.mkdir(parents=True,exist_ok=True)
                for tab in page.locator('nav button').all():
                    tab.click()
                    page.wait_for_function(READY)
                    page.screenshot(full_page=True,path=shots/(tab.get_attribute('data-key')+str(width)+'.png'))
            page.locator('#restart').click()
            page.wait_for_function('state.running&&state.t>4')
            page.locator('#play').click()
            page.wait_for_function(READY)
            p=page.evaluate(CHECK,width>1000)
            if expected is None:expected=p
            assert p==expected
            print(width,p,flush=True)
            assert not errors, errors[:4]
            page.close()
        browser.close()
    return expected


if __name__=='__main__':
    if not __debug__:raise RuntimeError('Enable checks')
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('html',type=Path)
    p.add_argument('--shots',type=Path)
    args=p.parse_args()
    test(args.html,args.shots)
