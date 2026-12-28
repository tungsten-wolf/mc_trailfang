const $=id=>document.getElementById(id);
const version={base:"3.84.3",old:"3.83.0",off:"진입만 끔",full:"3.84.4"};
const terrain={flat:"평지",up:"오르막",down:"내리막"};
const choice={SPEAR:"일대일",RUN:"정면 이동",PACK:"세 마리",SCREEN:"주인 앞",MATE:"동료 표적",BUSY:"허스크 혼합"};
const kind=s=>(s.startsWith("PIG")?"피글린":"기마병")+" · "+choice[s.replace(/^(RIDER|PIG)/,"").split("-")[0]];
const name=g=>({normal:"기존 경기장 · 반응 후 회피",walk:"기존 경기장 · 걷다가 회피"})[g]||
  terrain[g.split("-")[0]]+(g.endsWith("-long")?" · 갑옷 · 긴 전투":g.endsWith("-live")?" · 갑옷 · 긴 전투 20 TPS":g.endsWith("-armor")?" · 갑옷":" · 기본 장비");
const int=n=>n.toLocaleString("ko-KR",{maximumFractionDigits:2});
const idx=Object.fromEntries(data.fields.map((k,i)=>[k,i]));
const games=Object.values(data.rows).reduce((n,d)=>n+Object.keys(d).length,0);
const clamp=(x,a,b)=>Math.min(b,Math.max(a,x));
const windows=(job,key)=>data.windows[job]?.[key]||[];
const losses=(job,key)=>(data.losses[job]?.[key]||"").split("|").filter(Boolean).map(s=>s.split("@")[0]);
const pairText=(a,b)=>int(a)+" → "+int(b);
const delta=(a,b,sign=-1)=>b===a||!sign?"same":(b-a)*sign>0?"good":"bad";
const cell=(a,b,sign=-1)=>'<span class="'+delta(a,b,sign)+'">'+pairText(a,b)+'</span>';
const table=(hdr,rows)=>'<table><thead><tr>'+hdr.map(h=>'<th>'+h+'</th>').join("")+
  '</tr></thead><tbody>'+rows.map(row=>'<tr>'+row.map(s=>'<td>'+s+'</td>').join("")+'</tr>').join("")+'</tbody></table>';
const fill=(node,list,key)=>{
  node.replaceChildren(...list.map(([v,s])=>new Option(s,v)));
  if(list.some(e=>e[0]===key)) node.value=key;
};
const brief=k=>kind(k)+"　"+k.split("-")[1];
let group,ref,left,right,keys,cases,choices,mode,layers,stamp=0,cur=null,tick=1,playing=false,request,previous,carry=0;
function metrics(){
  const tot=job=>{
    const t=Object.fromEntries(data.fields.map(f=>[f,0]));
    for(const k of keys) for(const col of data.fields) t[col]+=data.rows[job][k][idx[col]]||0;
    for(const field of ["shake","body","head","reverse"]) t[field+"Rate"]=10000*t[field]/t[field==="shake"?"windows":"wolfTicks"];
    return t;
  };
  const a=tot(left),b=tot(right);
  const rose=field=>cases.filter(c=>c.b[idx[field]]>c.a[idx[field]]).length;
  const fell=field=>cases.filter(c=>c.b[idx[field]]<c.a[idx[field]]).length;
  const diff=field=>"증가 "+rose(field)+"판 · 감소 "+fell(field)+"판";
  const killed=cases.reduce((n,c)=>n+c.fresh.length,0);
  const saved=cases.reduce((n,c)=>n+c.saved.length,0);
  const card=(label,f,text)=>'<div class="card"><small>'+label+'</small><div class="value '+delta(a[f],b[f])+'">'+
    int(a[f])+' <i>→</i> '+int(b[f])+'</div><small>'+text+'</small></div>';
  $("metrics").innerHTML=card("주인 피격 · 회","ownerHits",diff("ownerHits"))+card("늑대 피격 · 회","wolfHits",diff("wolfHits"))+
    card("주인 사망 · 판","ownerDeaths","새 사망 "+rose("ownerDeaths")+"판 · 생존 전환 "+fell("ownerDeaths")+"판")+
    card("늑대 사망 · 마리","wolfDeaths","새 사망 "+killed+"마리 · 생존 전환 "+saved+"마리");
  const details=(where,rows)=>{
    $(where).innerHTML=table(["지표",version[ref],"3.84.4"],rows.map(([label,f,s=-1])=>[
      label,int(a[f]),'<b class="'+delta(a[f],b[f],s)+'">'+int(b[f])+'</b>']));
  };
  details("safety",[["주인 피해량","ownerDamage"],["늑대 피해량","wolfDamage"],["주인 창 피격","ownerSpear"],
    ["늑대 창 피격","wolfSpear"],["창을 든 적 물기","bites",0],["창을 든 적 처치","carrierKilled",1],["모든 적 정리","cleared",1],
    ["사라졌으나 처치 미확인","unconfirmed",0]]);
  details("motion",[["발 떨림 / 1만","shakeRate"],["머리 급반전 / 1만","headRate"],["몸통 급반전 / 1만","bodyRate"],
    ["급히 되돌기 / 1만","reverseRate"],["주인 사망 이후 늑대 사망","afterOwner"],["추락 감지 틱","fallTicks"],["늑대 순간이동","ports",0]]);
  const [,len,tps,armor,grade,wide]=mode;
  $("context").textContent=[name(group),keys.length+"쌍",len+"틱",tps+" TPS 설정",
    "실측 평균 "+pairText(data.clocks[left],data.clocks[right])+" TPS",wide?"77 × 77칸":"기존 배치"].join("　·　");
  $("cohort").textContent=version[ref]+" → 3.84.4　·　"+(ref==="off"?
    "둘 다 창 사용 시간을 관측합니다. 왼쪽은 창을 내린 직후 옆으로 붙는 동작만 껐습니다.":
    "두 빌드의 전체 전투를 비교합니다. 창을 내린 직후의 진입 효과만 보려면 긴 전투에서 ‘진입만 끔’을 선택하세요.");
  $("meta").textContent=keys.length+"개 배치 · 누적 전투 "+int(2*keys.length)+"판";
}
function gaps(){
  const block=(job,title)=>{
    const list=keys.flatMap(k=>windows(job,k)),taken=list.filter(w=>w[2]>0);
    const line=(a,n)=>[n,a.length,...[4,5,6].map(i=>a.filter(w=>w[i]!==null).length)];
    const early=list.filter(w=>w[1]!==null&&w[1]<12).length;
    return '<div class="card"><h3>'+title+'</h3><div class="over">'+table(["구분","빈틈","재조준 전 물기","12틱 내 물기","12틱 내 피격"],
      [line(list,"전체"),line(taken,"진입함")])+'</div><p class="footnote">12틱이 지나기 전에 다시 겨눈 경우 '+early+
      '회 · 진입 동작 '+int(list.reduce((n,w)=>n+w[2],0))+'회 · 12틱 관측 미완료 '+list.filter(w=>!w[7]).length+'회</p></div>';
  };
  $("opportunities").innerHTML=block(left,version[ref])+block(right,"3.84.4");
  $("gapNote").textContent="한 전투에서 여러 번 내리면 각각 집계";
  const filtered=data.paired.filter(x=>x.group===group&&x.mob===($("species").value||"ALL"));
  $("pairedPanel").hidden=!filtered.length;
  $("paired").innerHTML=table(["진입만 끔 → 3.84.4","배치","진입","재조준 전 물기","12틱 내 물기","12틱 내 피격","30틱 주인 피격","30틱 늑대 피격"],
    filtered.map(r=>[({same:"직전 상태도 동일",paired:"양쪽 모두 관측",complete:"동일 상태 · 관측 완료"})[r.rule],r.n,r.steps,
      ...["Before","Bites","Hit","Owner30","Wolves30"].map((suffix,i)=>cell(+r["off"+suffix],+r["full"+suffix],i<2?1:-1))]));
}
function across(){
  const species=$("species").value;
  $("acrossName").textContent=$("species").selectedOptions[0].text;
  const button=(g,m)=>'<button type="button" data-group="'+g+'" data-src="'+m+'">'+name(g)+'</button>';
  const pairs=data.paired.filter(r=>r.rule==="complete"&&r.mob===(species||"ALL")&&data.groups[r.group]);
  const byRate={};
  const tableRows=[];
  for(const r of pairs){
    const rate=data.groups[r.group][2];
    if(!byRate[rate])byRate[rate]=[];
    byRate[rate].push(r);
  }
  for(const [rate,items] of Object.entries(byRate)){
    const line=(title,list)=>{
      const sum=k=>list.reduce((n,r)=>n+Number(r[k]),0);
      return [title,sum("n"),sum("steps"),cell(sum("offBefore"),sum("fullBefore"),1),sum("better"),sum("worse"),
        cell(sum("offBites"),sum("fullBites"),1),cell(sum("offWolves30"),sum("fullWolves30"))];
    };
    for(const r of items)tableRows.push(line(button(r.group,"off"),[r]));
    if(items.length>1)tableRows.push(line("<b>"+rate+" TPS 설정 합계</b>",items));
  }
  $("crossGaps").innerHTML=table(["지형과 장비","배치","진입","재조준 전 물기","추가","놓침","12틱 내 물기","30틱 늑대 피격"],tableRows);
  const acrossGames=[];
  for(const [g,[modes]] of Object.entries(data.groups)){
    if(!modes.includes("base")||g==="normal"||g==="walk")continue;
    const base=data.rows[g+"-base"],full=data.rows[g+"-full"];
    const ids=Object.keys(full).filter(k=>k.startsWith(species));
    const total=(d,f)=>ids.reduce((n,k)=>n+d[k][idx[f]],0);
    const per=d=>10000*total(d,"shake")/total(d,"windows");
    acrossGames.push([button(g,"base"),ids.length,
      ...["ownerHits","wolfHits","ownerDeaths","wolfDeaths"].map(f=>cell(total(base,f),total(full,f))),
      cell(total(base,"cleared"),total(full,"cleared"),1),cell(per(base),per(full))]);
  }
  $("crossGames").innerHTML=table(["지형과 장비","배치","주인 피격","늑대 피격","주인 사망","늑대 사망","정리","발 떨림"],acrossGames);
}
$("across").addEventListener("click",e=>{
  if(!e.target.dataset.group)return;
  $("group").value=e.target.dataset.group;
  changeGroup(e.target.dataset.src);
  document.querySelector(".filters").scrollIntoView();
});
function board(){
  const q=$("search").value.trim(),filter=$("which").value;
  const results=cases.filter(c=>{
    const inc=f=>c.a[idx[f]]<c.b[idx[f]];
    const test={all:true,gap:c.active,won:c.won>0,miss:c.won<0,p:inc("ownerHits"),w:inc("wolfHits"),
      pd:inc("ownerDeaths"),wd:c.fresh.length>0,s:inc("shake"),samples:c.sample!==undefined};
    return test[filter]&&c.key.split("-")[1].includes(q);
  });
  $("count").textContent=results.length+" / "+keys.length+"개 배치　·　"+version[ref]+" → 3.84.4　·　떨림은 구간 수, 물기는 재조준 전 물기가 있던 빈틈 수";
  $("board").innerHTML=table(["전투 · 배치","주인 피격","늑대 피격","주인 사망","늑대 사망","떨림","빈틈","물기","진입","장면"],results.map(c=>{
    const cols=["ownerHits","wolfHits","ownerDeaths","wolfDeaths","shake"].map(f=>cell(c.a[idx[f]],c.b[idx[f]]));
    return [brief(c.key),...cols,cell(c.x.length,c.y.length,0),cell(c.cx,c.cy,1),c.active?"있음":"–",
      c.sample===undefined?"–":'<button type="button" data-sample="'+c.sample+'">보기 ↗</button>'];
  }));
  $("board").scrollTop=0;
}
function cohort(keep,t){
  stop();
  ref=$("source").value;
  left=group+"-"+ref;
  right=group+"-full";
  const prefix=$("species").value;
  keys=Object.keys(data.rows[right]).filter(k=>k.startsWith(prefix)).sort();
  choices=data.clips.map((clip,id)=>({...clip,id,key:clip.scene+"-"+clip.run})).filter(c=>c.group===group&&c.scene.startsWith(prefix));
  const index=Object.fromEntries(choices.map(c=>[c.key,c.id]));
  cases=keys.map(key=>{
    const a=data.rows[left][key],b=data.rows[right][key],old=losses(left,key),now=losses(right,key);
    const by=((w)=>w.filter(e=>e[4]!==null).length);
    const x=windows(left,key),y=windows(right,key),cx=by(x),cy=by(y);
    return {key,a,b,x,y,cx,cy,won:cy-cx,active:y.some(w=>w[2]>0),sample:index[key],fresh:now.filter(n=>!old.includes(n)),saved:old.filter(n=>!now.includes(n))};
  });
  const priority=c=>{
    const now=windows(right,c.key);
    if(c.notes.includes("틈에 첫 물기")) return 0;
    if(now.some(w=>w[2]>0&&w[4]!==null)) return 1;
    if(now.some(w=>w[2]>0)) return 2;
    if(c.notes.some(n=>n.includes("새 늑대"))) return 3;
    if(c.notes.includes("주인 피격 감소")) return 4;
    return 5;
  };
  choices.sort((a,b)=>priority(a)-priority(b)||a.run-b.run);
  fill($("clip"),choices.map(c=>{
    const notes=c.notes.filter(n=>!kind(c.key).includes(n));
    return [String(c.id),brief(c.key)+(notes.length?"　·　"+notes.join(" / "):"")];
  }),String(keep));
  $("leftName").textContent=version[ref];
  metrics(); gaps(); across(); board(); openClip(t);
}
function changeGroup(source,keep,t){
  group=$("group").value;
  mode=data.groups[group];
  const list=mode[0].filter(m=>m!=="full").reverse();
  fill($("source"),list.map(m=>[m,version[m]]),source);
  cohort(keep,t);
}
$("board").addEventListener("click",ev=>{
  if(!ev.target.matches("button[data-sample]")) return;
  $("clip").value=ev.target.dataset.sample;
  openClip();
  $("movie").scrollIntoView({block:"start"});
});
$("which").onchange=board;
$("search").oninput=board;
$("group").onchange=()=>changeGroup();
$("source").onchange=()=>cohort($("clip").value,tick);
$("species").onchange=()=>cohort();
$("clip").onchange=()=>openClip();
