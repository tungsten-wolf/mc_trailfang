"""Browser checks for the additional interactive field reports."""
from argparse import ArgumentParser
from pathlib import Path
from playwright.sync_api import sync_playwright

SCRIPTS={
'd09':r"""()=>{
    let rows=Array.from($('matrix').rows);
    for(const row of rows){
        row.querySelector('button').click();
        if(right.id!==row.dataset.id)throw Error('comparison');
        for(let i=0;i<12;i++){
            $('bdogs').children[i].click();
            if(+$('focus').value!==i)throw Error('slot');
        }
        for(let b of $('moments').children){b.click();$('prev').click();$('next').click()}
        seek(length);if(+$('time').value!==length)throw Error('seek');
        if(document.documentElement.scrollWidth>innerWidth+1)throw Error('width');
    }
    if(rows.length<10)throw Error('incomplete');
    return rows.length;
}""",
'retaliation':r"""()=>{
    let n=0;
    for(let item of D.clips){
        change(item,1);
        if(c.label!==item.label)throw Error('case');
        $('span').click();
        for(let button of $('events').querySelectorAll('button')){
            button.click();
            if(!c.attacks.some(e=>e.t===t))throw Error('event');
            n++;
        }
        $('prev').click();$('next').click();
        if(document.documentElement.scrollWidth>innerWidth+1)throw Error('width');
        seek(c.end);
    }
    if(!n||!D.clips.length)throw Error('missing cases');
    return [D.clips.length,n];
}""",
'bastion':r"""()=>{
    let n=0;
    const sites=Array.from(el('site').options,z=>z.value);
    if(sites.length!==8||data.trials.length!==1056)throw Error('bastion');
    for(const g of data.conditions){
        pick(g);
        for(const s of sites){
            el('site').value=s;el('site').onchange();
            if(!trial||!frames.length||trial.group!=g||trial.site!=s||clock!==1)throw Error('scene');
            if(!el('first').disabled){
                el('first').click();
                if(clock!==trial.firstSwitch)throw Error('switch');
            }
            el('finish').click();if(clock!==trial.ticks)throw Error('seek');
            if(document.documentElement.scrollWidth>innerWidth+1)throw Error('width');
            n++;
        }
    }
    return n;
}""",
'pvp':r"""async()=>{
  let n=0,overflow=[],empty=[];
  async function select(e,val){
   delete document.body.dataset.loaded;
   if(e.tagName==='BUTTON')e.click();
   else{e.value=val;e.dispatchEvent(new Event('change'))}
   for(let i=0;i<500&&!document.body.dataset.loaded;i++)await new Promise(r=>setTimeout(r,5));
   if(!document.body.dataset.loaded)throw new Error('load '+$('loading').textContent);
   if(document.documentElement.scrollWidth>window.innerWidth)overflow.push(document.body.dataset.loaded);
   if($('current0').innerText.includes('undefined'))empty.push(document.body.dataset.loaded);
  }
  for(let tab of $('tabs').children){
    await select(tab);
    let modes=Array.from($('mode').options,x=>x.value).filter(k=>k!=='any'||tab.dataset.tab==='mag');
    for(let key of modes){
      await select($('mode'),key);
      let all=Array.from($('n').options,x=>x.value);
      if(innerWidth<500)all=all.slice(0,1);
      for(let count of all){
       await select($('n'),count);
       let test=Array.from($('site').options,x=>x.value);
       if(innerWidth<500)test=test.slice(0,4);
       for(let s of test){
        await select($('site'),s);
        $('start').click();$('keys1').lastElementChild.click();$('end').click();
        if(+$('scrub').value===+$('scrub').max)n++;
       }
      }
    }
    if(tab.dataset.tab==='wild'){await select($('scope'),'wild');await select($('scope'),'vers')}
  }
  if(!n||overflow.length||empty.length)throw Error('display '+JSON.stringify([n,overflow.slice(0,3),empty.slice(0,3)]));
  return n
  }""",
'diagnosis':r"""async()=>{
    let trial=0,allSites=0;
    for(let n of ['6','12'])for(let c of ['iron','netherite'])for(let m of ['pour','dry'])for(let l of ['0','1']){
      $('n').value=n;$('coat').value=c;$('mode').value=m;$('slow').value=l;
      repaint();
      for(let id of ids){
        $('site').value=id;await choose();
        $('before').click();$('next').click();$('tick').value=630;draw();allSites++;
        if(!detail.every(([frames,h],idx)=>frames.length===sets[idx][id].row.observed))throw Error('Tick mismatch');
      }
      for(let b of ['old','fresh']){
        $(b).click();
        if(/NaN|undefined|Infinity/.test(document.body.innerText))throw Error('missing');
        if(document.body.scrollWidth>window.innerWidth)throw Error('width '+document.body.scrollWidth);
      }
      trial++;
    }
    if(trial!==16||!allSites)throw Error('groups');return [trial,allSites];
  }""",
'contact':r"""async()=>{
   let c=0,by={},seen=new Set();
   for(let item of D.records){
    let w=await decode(item.clip);
    if(w.frames.length!==item.n+2||!w.frames.every(x=>x.length===item.end-item.start+1))throw Error('size');
    const a=w.frames[item.slot+2];
    if(!(a[item.t-item.start][6]&4)||a[item.t-item.start][6]%2!==1||a.slice(0,item.t-item.start).some(q=>q[6]&4))throw Error('heat');
    let id=item.version+'-'+idFor(item);if(seen.has(id))throw Error('keys');seen.add(id);
    c++;
   }
   for(let v of [...$('ver').options]){
    $('ver').value=v.value;
    for(let actor of ['dog','owner'])for(let f of ['all','air','none','direct','distant']){
     $('actor').value=actor;$('cause').value=f;choose();
     by[[v.value,actor,f].join('_')]=options.length;
     if(!options.length)continue;
     await showCase(0);
     for(let c of [r.start,r.t,r.end])seek(c);
     if(/NaN|undefined|null/.test(document.body.innerText))throw Error('invalid text');
    }
   }
   if(!c||by.base_dog_none!==4||by.base_dog_air!==18)throw Error('events');
   return [c,Object.keys(by).length]
 }""",
}

def check(browser,path,key):
    assert path.is_file(),path
    p=browser.new_page()
    errors=[]
    p.on('pageerror',lambda e:errors.append(str(e)))
    p.set_default_timeout(120000)
    p.goto(path.resolve().as_uri())
    wait={'diagnosis':'document.querySelector("#stat0").textContent.length>0',
          'pvp':'document.body.dataset.loaded','bastion':'document.getElementById("replayTitle").textContent.length>0'}
    p.wait_for_function(wait.get(key,'document.body.dataset.ready'))
    for w in (1280,390):
        p.set_viewport_size(dict(width=w,height=980))
        print(key,w,p.evaluate(SCRIPTS[key]),flush=True)
        assert not errors,(key,w,errors)
        assert p.evaluate("document.documentElement.scrollWidth<=innerWidth+1 && !/undefined|NaN/.test(document.body.innerText)"),key
    p.close()

if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    p=ArgumentParser(description=__doc__)
    p.add_argument('folder',type=Path)
    p.add_argument('--pages',nargs='+',choices=SCRIPTS,default=list(SCRIPTS))
    args=p.parse_args()
    with sync_playwright()as a:
        try:browser=a.chromium.launch()
        except Exception:browser=a.chromium.launch(channel='msedge',args=['--disable-gpu'])
        for key in args.pages:
            check(browser,args.folder/('TrailFang-3.90.1-'+key+'.html'),key)
        browser.close()
