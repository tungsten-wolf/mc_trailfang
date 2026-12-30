"""Check all equipment filters, expense totals, time selection and restored links."""
from argparse import ArgumentParser
from pathlib import Path
from playwright.sync_api import sync_playwright

def check(path,preview=False,shots=None):
    with sync_playwright()as pw:
        try:br=pw.chromium.launch()
        except Exception:br=pw.chromium.launch(channel='msedge',args=['--disable-gpu'])
        page=br.new_page()
        page.set_default_timeout(120000)
        errors=[]
        page.on('pageerror',lambda e:errors.append(str(e)))
        page.goto(path.resolve().as_uri())
        page.wait_for_function('document.body.dataset.ready')
        batches,keys=page.evaluate('[data.trials.length,data.modes]')
        assert (batches==248 and keys==['candidate','guard','escort','both'])or (
            preview and batches in (62,248)and keys==['candidate','both'])
        for w in (1280,390):
            page.set_viewport_size(dict(width=w,height=930))
            if shots:page.screenshot(path=str(shots/f'coats-{w}.png'),full_page=True)
            print(w,page.evaluate("""()=>{
              persist=false;
              const vals=id=>Array.from($(id).options,o=>o.value);
              let seen=0;
              for(let n of vals('n'))for(let m of vals('m'))for(let style of vals('style'))for(let b of vals('baseline'))for(let a of vals('armor')){
                if(a===b)continue;
                $('baseline').value=b;$('n').value=n;$('m').value=m;$('style').value=style;$('armor').value=a;
                rebuild(null);
                const count=31*(+n?1:2)*(+m?1:2)*(style?1:2);
                if(sample.length!==count||$('which').options.length!==count)throw Error('keys');
                if($('rows').rows.length!==data.modes.length||views.length!==2)throw Error('conditions');
                for(let v of views){
                  if(v.box.querySelectorAll('.dog').length!==fight.n+fight.m)throw Error('actors');
                  const total=sample.map(z=>z.variants[v.i].deaths).reduce((s,k)=>s+k,0);
                  if(+$('rows').rows[v.i].cells[3].innerText.replaceAll(',','')!==total)throw Error('deaths');
                }
                if(document.documentElement.scrollWidth>innerWidth+1)throw Error('width');
                if(/undefined|NaN/.test(document.body.innerText))throw Error('text');
                $('open').click();
                if(+$('time').value!==1||!views.every(v=>v.box.querySelector('.loss').innerText==='15.52 HP'))throw Error('opener');
                if([...document.querySelectorAll('.dog')].some(x=>x.dataset.hp!=='40000'))throw Error('opening health');
                $('end').click();
                if(+$('time').value!==maxT)throw Error('end');
                if(mode(baseline)!==b||mode(arms)!==a||mode(views[0].i)!==b||mode(views[1].i)!==a)throw Error('roles');
                const different=sample.filter(z=>z.variants[baseline].ownerDead!==z.variants[arms].ownerDead);
                const lost=different.filter(z=>z.variants[arms].ownerDead);
                if($('lost').disabled===!!lost.length||$('saved').disabled===!!(different.length-lost.length))throw Error('choices');
                if(lost.length){
                  $('lost').click();
                  if(!lost.includes(fight)||+$('time').value!==lastHit(fight,arms)[0])throw Error('last owner hit');
                }
                seen++;
              }
              restore();persist=true;
              return [seen,data.trials.length,data.modes.length];
            }"""))
        ticket=page.evaluate("""()=>{
            choose('baseline','candidate');choose('armor','both');
            if(data.trials.length===248){
              $('n').value='0';$('m').value='0';$('style').value='';rebuild(null);
              for(let [id,count] of [['saved',43],['lost',11],['blade',5],['fang',6]]){
                if(!$(id).textContent.endsWith(' '+count+'판'))throw Error(id+' count');
                const keys=new Set();
                for(let j=0;j<count;j++){
                  $(id).click();keys.add(code(fight));
                  const e=lastHit(fight,id==='saved'?baseline:arms);
                  if(e[0]!==+$('time').value||id==='blade'&&e[2]!==-1||id==='fang'&&e[2]<fight.n)throw Error('source');
                }
                if(keys.size!==count)throw Error('cycle '+id);
              }
            }
            const x=data.trials.find(r=>r.variants[data.modes.indexOf('both')].guardBreaks>0);
            $('n').value=x.n;$('m').value=x.m;$('style').value=x.style;
            rebuild(code(x));
            const test=data.trials.find(r=>code(r)==='A01-6-6-pour');
            const record=test.variants[data.modes.indexOf('both')];
            if(!record.events.some(e=>e[0]===27&&e[1]===2&&e[3]===5760))throw Error('coat fixture');
            const track=record.hp[4][1].filter(e=>e[0]<=28);
            if(track.at(-1)[1]!==40000)throw Error('absorbed hit counted as health loss');
            $('filter').value='wear';logs();paint();
            $('break').click();
            const event=views[1].record.events.find(e=>e[4]===-1);
            if(!event||event[0]!==+$('time').value||!document.querySelector('.actors .broken'))throw Error('broken');
            const last=views[1].rows.at(-1);
            last[1].click();
            if(+$('time').value!==last[0])throw Error('seek');
            return [code(fight),mode(arms),$('filter').value,+$('time').value]
        }""")
        page.reload()
        page.wait_for_function('document.body.dataset.ready')
        assert ticket==page.evaluate("[code(fight),mode(arms),$('filter').value,+$('time').value]")
        page.locator('#next').click()
        page.locator('#prev').click()
        assert ticket[0]==page.evaluate('code(fight)')
        br.close()
        assert not errors,errors
        print('checked',ticket)

if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    p=ArgumentParser(description=__doc__)
    p.add_argument('html',type=Path)
    p.add_argument('--preview',action='store_true')
    p.add_argument('--shots',type=Path)
    a=p.parse_args()
    check(a.html,a.preview,a.shots)
