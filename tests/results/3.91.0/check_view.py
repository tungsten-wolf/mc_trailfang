"""Exercise the saved offline report in Chromium at desktop and phone widths."""
from __future__ import annotations
from argparse import ArgumentParser
from pathlib import Path
from playwright.sync_api import sync_playwright

BOOT = 'state.tr && !!state.map && document.querySelector("#problem").hidden'
WALK = r"""async(all)=>{
  function need(ok,err){if(!ok)throw Error(err)}
  const settle=async()=>{
    for(let i=0;i<500&&!state.tr;i++)await new Promise(ok=>setTimeout(ok,8));
    need(state.tr&&$('problem').hidden,'page error '+$('problem').textContent)
  };
  function width(){need(document.documentElement.scrollWidth<=innerWidth+1,'page overflow '+whichTab+' '+innerWidth)}
  const nav=document.querySelector('nav');
  need(nav.scrollWidth<=nav.clientWidth+1,'tab cut off');
  if (innerWidth<=700){
    const choices=$('examples').querySelectorAll('button'),s=$('quick');
    need(s.offsetWidth&&s.options.length===choices.length+1,'quick actions');
    for(const [i,c] of choices.entries())need(s.options[i+1].text===c.textContent,'choice order');
    s.selectedIndex=1;s.dispatchEvent(new Event('change'));await settle();
    need(!s.selectedIndex,'clear shortcut');
    $('labOnly').click();await settle();
  }
  for (const card of document.querySelectorAll('.card strong')){
    const val=card.querySelector('.v');
    need(val&&getComputedStyle(val).fontSize===getComputedStyle(card).fontSize,'unequal card values');
    need(card.scrollWidth<=card.clientWidth+1,'headline overflow');
  }
  if(D.modes.skid){
    const count=Object.entries(D.modes).filter(([m,r])=>!r.span&&!swimming.includes(m)).map(([m,r])=>r);
    const card=$('headlines').children[2];
    for(const [j,node] of [card.querySelector('strong'),card.querySelector('.v')].entries()){
      need(+(node.textContent.replaceAll(',','').split(' ')[0])===count.reduce((t,r)=>t+r.goals[j].fall,0),'injuries separate');
    }
    need($('matrix').textContent.includes('Y 65 미만'),'fall and height');
  }
  if (D.modes.bank){
    $('fieldOnly').click();await settle();need(state.item.seed&&$('fieldOnly').getAttribute('aria-pressed')==='true','field button');width();
    $('labOnly').click();await settle();need(!state.item.seed&&$('labOnly').getAttribute('aria-pressed')==='true','lab button');width();
  }
  if(D.modes.swamp){
    const river=[...$('examples').querySelectorAll('button')].find(b=>b.textContent==='강변 아래에서 멈춤');
    if(river){
      river.click();await settle();
      need(state.item.stats[state.w][1].bestY>=3000&&$('outcomes').textContent.includes('최소 높이 차이'),'river wall');
      need($('summary').textContent.includes('같은 높이 근처'),'near bank counts');
    }
    $('repeatOnly').click();await settle();
    need(state.item.m==='swamp'&&$('repeatOnly').getAttribute('aria-pressed')==='true','retest scope');
    need($('matrix').querySelectorAll('tbody tr').length===4&&$('headlines').textContent.includes('재입수'),'no pooled retests');
    need(state.end===320&&$('events').textContent.includes('재입수'),'wet episode');
    $('mode').value='stroll';$('mode').onchange();await settle();
    need(state.end===960&&$('scope').textContent.includes('960틱'),'long run');width();
    seek(911);$('bookmark').click();seek(0);
    need(restore(),'long link');await settle();need(state.at===911,'long bookmark');width();
    const loop=[...$('examples').querySelectorAll('button')].find(b=>b.textContent==='도착 뒤 왕복');
    if(loop){
      loop.click();await settle();
      const seg=state.item.stats[state.w][1].segment;
      need(seg&&seg[0]===state.at+1&&seg[1]>=36,'follow streak');
      need($('route1').textContent.includes('Paper 경로 없음 · Trek 없음')&&$('events').textContent.includes('직선'),'motion state');
      seek(0);need($('route1').textContent.includes('미기록'),'missing first record');
    }
    $('fieldOnly').click();await settle();
    need($('matrix').querySelectorAll('tbody tr').length===2&&!$('headlines').textContent.includes('재입수'),'independent field counts');
    $('labOnly').click();await settle();width();
  }
  if(D.modes.perch){
    const toe=[...$('examples').querySelectorAll('button')].find(b=>b.textContent==='발끝만 걸친 늑대');
    need(toe,'toe example');toe.click();await settle();
    need(state.item.s==='waittoe'&&state.w===0&&state.at===0,'lip at start');
    need($('brief0').textContent.includes('밖 0.295칸')&&$('outcomes').textContent.includes('첫 중심 안착 틱'),'edge metrics');
    const landed=[...$('events').querySelectorAll('button')].find(b=>b.textContent.includes('중심 안착'));
    need(landed,'landed without injury');landed.click();
    need(state.at+1===state.item.stats[0][1].firstCentre,'jump to grounded tick');width();
  }
  if(D.modes.cove){
    const step=[...$('examples').querySelectorAll('button')].find(b=>b.textContent==='벽 모퉁이 돌아 오르기');
    need(step,'corner step');step.click();await settle();
    need(state.item.m==='cove'&&$('outcomes').textContent.includes('대각선 발판'),'corner metrics');
    const turn=[...$('events').querySelectorAll('button')].find(b=>b.dataset.v==='1'&&b.textContent.includes('대각선 발판'));
    need(turn,'reached the second block');turn.click();
    need(state.at+1===state.item.stats[state.w][1].dryDiagonal&&state.tr[1][state.w+1][state.at][1]===71000,'stand on the turn');width();
  }
  if(D.modes.skid){
    const entry=label=>[...$('examples').querySelectorAll('button')].find(b=>b.textContent===label);
    const turn=entry('고갯마루 12마리');
    need(turn,'crest example');turn.click();await settle();
    need(state.item.m==='crest'&&state.item.n===12&&state.slots.length===12,'pack at the crest');
    const slide=entry('착지 직후 추락');
    need(slide,'sliding example');slide.click();await settle();
    const [prev,next]=state.item.stats[0];
    need(state.item.m==='skid'&&state.at===0&&prev.fall>0&&next.fall===0,'landing comparison');width();
  }
  if (D.modes.post){
    $('postOnly').click();await settle();
    need(state.item.m==='post'&&!$('postKey').hidden&&$('postOnly').getAttribute('aria-pressed')==='true','post button');
    need($('brief0').textContent.includes('자리 거리')&&$('outcomes').textContent.includes('착석'),'guard metrics');
    $('labOnly').click();await settle();need($('postKey').hidden,'reset marker');width();
  }
  const seen=new Set();
  const leftD=document.querySelector('[data-tab="trip"]');
  for(const m of Object.keys(D.modes)){
    $('mode').value=m;$('mode').onchange();await settle();
    for(const opt of [...$('filter').options]){
      $('filter').value=opt.value;$('filter').onchange();await settle();
      need(state.can.length&&state.slots.length,'empty filter '+m+' '+opt.value);
      const r=state.item;
      need(r.m===m&&filters[opt.value][1](r.stats[state.w]),'filter '+m+' '+opt.value);
      $('next').click();await settle();$('prev').click();await settle();need(r===state.item,'round trip');
      width();
    }
    $('filter').value='all';$('filter').onchange();await settle();
    for(const scene of [...$('scene').options]){
      $('scene').value=scene.value;$('scene').onchange();await settle();
      const runs=[...$('run').options];
      for(const round of all?runs:runs.slice(-1)){
        $('run').value=round.value;$('run').onchange();await settle();
        const r=state.item;need(r.s===scene.value&&r.r===+round.value,'case id');
        seen.add([m,scene.value,round.value].join('/'));
        need($('slot').options.length===r.n,'missing dog');
        need(state.map.length>0&&layers.length===2&&layers[0].w>100,'map missing');
        for(const s of state.tr){
          need(s.length===r.n+1&&s.every(a=>a.length===state.end),'track length');
        }
        $('slot').value=String(r.n-1);$('slot').onchange();need(state.w===r.n-1,'dog');
        seek(9999);need(+$('scrub').value===state.end,'last frame');
        seek(-1);$('forward').click();need(+$('scrub').value===2,'first frame');
        if(all&&r.r===0){
          for(const event of $('events').children){
            event.click();need(state.at+1===Number(event.textContent.match(/(\d+)틱$/)[1]),'event time');
          }
        }
      }
    }
  }
  need(seen.size===(all?D.cases.length:Object.values(D.modes).reduce((n,m)=>n+Object.keys(m.detail).length,0)),'scenes missing');
  for(const b of $('examples').querySelectorAll('button')){b.click();await settle();width()}
  $('pack').click();$('pack').click();seek(40);$('bookmark').click();
  need(location.hash.endsWith('/41'),'saved link');
  for(const tab of ['armor','trial','seat']){
    document.querySelector('[data-tab="'+tab+'"]').click();
    need(!$(tab).hidden&&$('trip').hidden,'tab');width();
    if(tab==='armor'){
      if(D.actual)need($('impactTable').querySelectorAll('tbody tr').length===12,'actual impact');
      need($('damage').options.length===51&&$('extra').querySelectorAll('button').length===8,'types');
      for(const o of [...$('damage').options]){
        $('damage').value=o.value;$('damage').onchange();
        const rows=$('damageTable').querySelectorAll('tbody tr');
        need(rows.length===12,'kits');
        for(const [j,id] of D.kitOrder.entries()){
          const values=D.kits[o.value].table[id];
          need(+rows[j].cells[2].textContent===values[1][0]/1000,'hp');
        }
        if(o.value==='fall')need(rows[7].cells[2].textContent==='6','iron');
      }
    }else {
      need($(tab).querySelectorAll('tbody tr').length===(tab==='seat'?12:D.actual?23:20),'count');
      if(tab==='trial'&&D.actual)need($('originTable').querySelectorAll('tbody tr').length===3,'restarted');
      if(tab==='seat')need(D.archive.n===72&&document.querySelectorAll('.timings b').length===6,'cold start');
    }
    for(const q of $(tab).querySelectorAll('.overflow')){
      need(q.tabIndex===0,'keyboard scroll access');
      q.scrollLeft=q.scrollWidth;
      need(q.scrollWidth<=q.clientWidth||q.scrollLeft>0,'clipped table');
      q.scrollLeft=0;
    }
  }
  leftD.click();width();need($('problem').hidden,'error');
  return [seen.size,state.item.m,state.item.s,state.item.r,state.w];
}"""


def verify(path, shots=None):
    with sync_playwright() as pw:
        try: browser = pw.chromium.launch()
        except Exception: browser = pw.chromium.launch(channel='msedge',args=['--disable-gpu'])
        for width in (1366,940,390,320):
            page = browser.new_page(viewport={'width':width, 'height':960})
            page.set_default_timeout(90000)
            errors = []
            page.on('pageerror',lambda e:errors.append(str(e)))
            page.on('request',lambda r:errors.append(r.url[:60]) if r.url.startswith(('http:','https:')) else None)
            page.goto(path.resolve().as_uri())
            page.wait_for_function(BOOT)
            if shots:
                shots.mkdir(parents=True,exist_ok=True)
                page.screenshot(path=shots/f'trip{width}.png')
                for tab in ('armor','trial','seat'):
                    page.locator(f'[data-tab="{tab}"]').click()
                    page.screenshot(path=shots/f'{tab}{width}.png')
                page.locator('[data-tab="trip"]').click()
            page.locator('#play').click()
            page.wait_for_function('state.at>43')
            page.locator('#play').click()
            result = page.evaluate(WALK,width>1000)
            print(width, 'rounds', result, flush=True)
            page.reload()
            page.wait_for_function(BOOT)
            assert page.evaluate('[state.item.m,state.item.s,state.item.r,state.w,state.at]') == [*result[1:],40]
            assert not errors, errors[:3]
            page.close()
        browser.close()


if __name__=='__main__':
    if not __debug__:raise RuntimeError('Keep assertions enabled')
    p=ArgumentParser(description=__doc__)
    p.add_argument('html',type=Path)
    p.add_argument('--shots',type=Path)
    o=p.parse_args()
    verify(o.html,o.shots)
