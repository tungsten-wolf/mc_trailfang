// The 12 columns are measured from each side's first observed release.
// Selecting a column still moves both replays to the same world-relative tick.
let shownTiming="";
function paintTiming(){
  const panel=$("timing");
  const token=JSON.stringify([group,ref,cur.key]);
  if(shownTiming!==token){
    shownTiming=token;
    const a=windows(left,cur.key)[0],b=windows(right,cur.key)[0];
    panel.hidden=!a&&!b;
    panel.replaceChildren();
    if(panel.hidden)return;
    const head=document.createElement("div");
    head.className="timingHead";
    const title=document.createElement("strong");
    title.textContent="첫 번째로 창을 내린 뒤 12틱";
    head.append(title);
    const badge=document.createElement("span");
    const same=cur.same.includes(ref);
    badge.className=same?"timingSame":"";
    badge.textContent=a&&b?(same?"내리기 직전 관측값 일치":"내린 시점이나 직전 상태가 다름"):"한쪽에서만 관측";
    if(same)badge.textContent+=a[7]&&b[7]?" · 양쪽 관측 완료":" · 일부 구간 미관측";
    head.append(badge);
    panel.append(head);
    for(const [mode,w] of [[ref,a],["full",b]]){
      const row=document.createElement("div");
      row.className="timingRow";
      const label=document.createElement("b");
      label.textContent=version[mode];
      row.append(label);
      const line=document.createElement("div");
      line.className="timingLine";
      if(!w){
        line.textContent="장시간 조준 후 창을 내린 기록 없음";
        row.append(line);
        panel.append(row);
        continue;
      }
      const [start,again,,move,before,bite,hit,completed]=w;
      const last=cur.observed[mode];
      for(let i=0;i<12;i++){
        const el=document.createElement("button");
        el.type="button";
        el.dataset.at=start+i;
        const raised=again!==null&&i>=again;
        const seen=i<=last||i===bite||i===hit;
        const signs=[];
        if(i===0) signs.push("창 내림");
        if(i===move) signs.push("진입");
        if(i===again) signs.push("재조준");
        if(i===bite) signs.push("물기");
        if(i===hit) signs.push("피격");
        el.className="moment"+(!seen?" absent":raised?" raised":"")+
          (i===move?" entered":"")+(i===bite?" bitten":"")+(i===hit?" struck":"");
        el.textContent=i===bite?"물기":i===hit?"피격":i===again?"다시":i===move?"진입":i===0?"내림":"+"+i;
        const text=signs.join(" · ")||(!seen?"기록 종료":raised?"재조준 이후":"창 내림 유지");
        el.title=version[mode]+" · "+(start+i)+"틱 · "+text;
        el.setAttribute("aria-label",el.title);
        el.disabled=!seen||start+i>cur.length;
        line.append(el);
      }
      row.append(line);
      const note=document.createElement("span");
      note.className="timingText";
      const when=i=>start+i+"틱";
      const events=[[0,"내림"],[move,"진입"],[again,"재조준"],[bite,before!==null?"재조준 전 물기":"재조준 이후 물기"],[hit,"늑대 피격"]];
      const texts=events.filter(x=>x[0]!==null&&x[0]<12).sort((x,y)=>x[0]-y[0]).map(([i,x])=>when(i)+" "+x);
      if(!completed)texts.push("일부 구간 미관측");
      else if(bite===null)texts.push("12틱 내 물기 없음");
      note.textContent=texts.join(" · ");
      row.append(note);
      panel.append(row);
    }
    const legend=document.createElement("p");
    legend.className="footnote";
    legend.textContent="초록은 창을 내린 동안, 모래색은 다시 겨눈 뒤입니다. 흐린 칸은 관측이 끝난 구간입니다. 칸을 누르면 두 장면을 같은 전투 틱으로 옮깁니다.";
    panel.append(legend);
    if(ref==="off"&&cur.counters.length){
      const strip=document.createElement("div");
      strip.className="counterStrip";
      const title=document.createElement("b");
      title.textContent="창을 내린 뒤 30틱 동안 받은 반격";
      strip.append(title);
      for(const [mode,t,who,damage,gap,used,delay] of cur.counters){
        const btn=document.createElement("button");
        btn.type="button";
        btn.dataset.at=t;
        btn.textContent=version[mode]+" · "+t+"틱　"+(who==="P"?"주인":"늑대")+
          " 피해 "+damage+" · 수평 "+gap.toFixed(2)+"칸"+
          (used!==""?" · 창 사용 "+Number(used)+"틱 / 준비 "+Number(delay)+"틱":"");
        strip.append(btn);
      }
      panel.append(strip);
    }
  }
  for(const el of panel.querySelectorAll("button[data-at]")){
    const current=Number(el.dataset.at)===tick&&!el.disabled;
    if(el.classList.contains("current")!==current){
      el.classList.toggle("current",current);
      el.setAttribute("aria-current",current?"step":"false");
    }
  }
}
$("timing").addEventListener("click",e=>{
  const btn=e.target.closest("button[data-at]");
  if(layers&&btn&&!btn.disabled) seek(Number(btn.dataset.at));
});
