const colors={P:"#81c9ff",W:"#f9e1a4",M:"#ff8e72",H:"#c99abf"};
const labels={SIDE:"옆으로 피함",PASS_OWNER:"주인 곁으로 빠짐",AXIS:"공격선 이탈",RESTART:"재접근 경계",RETURNING:"이전 표적 경계",
  HOLD:"거리 유지",EXIT:"막다른 길 탈출",RESCUE:"긴급 구조",SPEAR:"창 옆으로 회피",INSIDE:"창끝 안쪽 유지",PULL:"돌진 유도",
  FLANK:"측면 접근",PRESS:"후퇴 중 붙기",RUN_WITH:"나란히 달리기",DROP:"낙하 회피",OPENING:"창을 내린 틈에 옆으로 붙기",
  FOLLOW:"주인 따라가기",COUNTER:"교전",ESCAPE:"이탈",IDLE:"대기",WALK:"걷기",CHASE:"추격",INTERCEPT:"가로막기"};
const mobLabel={PIGLIN:"피글린",ZOMBIE:"기마병",ZOMBIE_HORSE:"좀비 말",HUSK:"허스크",WOLF:"늑대",PLAYER:"주인"};
function rgb(id,type){
  return type==="HUSK"?colors.H:type==="ZOMBIE_HORSE"?"#ab8976":colors[id[0]]||"#ddd";
}
function fighter(layer){
  return Object.entries(layer.actors).find(([id,[type]])=>type==="PIGLIN"||type==="ZOMBIE");
}
function point(layer,key,t){
  return layer.actors[key]?.[1][t-1];
}
function desc(layer,id){
  return id.startsWith("W")?id:id==="P"?"주인":mobLabel[layer.actors[id]?.[0]]||id;
}
function events(layer,job){
  const tracks=[];
  const add=(t,msg,flag)=>tracks.push([t,msg,flag]);
  for(const [t,d,m,s,b] of windows(job,cur.key)){
    add(t,"창 내림","g");
    if(s!==null) add(t+s,"틈에 진입","g");
    if(b!==null) add(t+b,"틈에 물기","g");
    if(d!==null) add(t+d,"다시 겨눔","r");
  }
  for(const [t,a,b,h] of layer.hits){
    add(t,desc(layer,a)+" → "+desc(layer,b)+" −"+int(h),/^[PW]/.test(b)?"r":"");
  }
  let last=-9;
  for(const t of layer.shake){
    if(t-last>3) add(t,"발 떨림","");
    last=t;
  }
  return tracks.sort((a,b)=>a[0]-b[0]);
}
function listEvents(side,layer,job){
  const list=events(layer,job);
  $(side+"Events").innerHTML="<b>"+version[side==="left"?ref:"full"]+" 기록</b><div class='items'>"+
    (list.map(([t,text,flag])=>'<button class="'+flag+'" data-t="'+t+'">'+t+'틱　'+text+'</button>').join("")||"기록한 사건 없음")+"</div>";
  $(side+"Events").onclick=e=>{
    if(e.target.dataset.t)seek(Number(e.target.dataset.t));
  };
  const seen=new Set();
  for(const [t,_,flag] of list){
    if(seen.has(t))continue;
    seen.add(t);
    const mark=document.createElement("b");
    mark.style.background=flag==="r"?"#c05137":flag==="g"?"#138362":"#adb8ae";
    mark.style.left=(100*(t-1)/(cur.length-1))+"%";
    mark.style.top=side==="left"?"-1px":"25px";
    $("marks").append(mark);
  }
}
function layerPair(){return [layers[ref],layers.full]}
function calcFocus(layer){
  const points=[];
  let last={x:13.5,z:0,s:18};
  for(let t=1;t<=cur.length;t++){
    const pos=Object.values(layer.actors).map(a=>a[1][t-1]).filter(Boolean);
    if(pos.length){
      const dim=i=>{
        const values=pos.map(p=>p[i]/100);
        const lo=Math.min(...values),hi=Math.max(...values);
        return [(lo+hi)/2,hi-lo];
      };
      const [x,w]=dim(0),[z,h]=dim(2);
      last={x,z,s:Math.max(13,w+5,(h+4.3)*920/540)};
    }
    points.push(last);
  }
  layer.focus=points.map((p,t)=>{
    const near=points.slice(Math.max(0,t-7),t+8);
    const mid=k=>near.reduce((n,q)=>n+q[k],0)/near.length;
    const x=mid("x"),z=mid("z");
    return {x,z,s:Math.max(...near.map(q=>q.s),p.s+2*Math.max(Math.abs(p.x-x),Math.abs(p.z-z)*920/540))};
  });
}
function circle(c,x,y,r,fill,edge,width=2){
  c.beginPath(); c.arc(x,y,r,0,2*Math.PI);
  if(fill){c.fillStyle=fill;c.fill()}
  if(edge){c.strokeStyle=edge;c.lineWidth=width;c.stroke()}
}
function line(c,x,y,u,v,col,w=2){
  c.beginPath();c.moveTo(x,y);c.lineTo(u,v);c.strokeStyle=col;c.lineWidth=w;c.stroke();
}
function text(c,s,x,y,col,sz=18,align="left"){
  c.font="600 "+sz+"px 'Malgun Gothic', sans-serif";c.fillStyle=col;c.textAlign=align;
  c.lineJoin="round";c.strokeStyle="#112825";c.lineWidth=4;c.strokeText(s,x,y);c.fillText(s,x,y);
}
function isGap(window,t){
  return window.find(([a,d])=>t>=a&&t<a+Math.min(12,d??12));
}
function draw(side,layer,job,scale){
  const c=$(side+"Canvas").getContext("2d"),w=920,h=540;
  const focus=layer.focus[tick-1],pivot=fighter(layer)[1][1];
  let cx=focus.x,cz=focus.z;
  if($("zoom").checked){
    const pos=pivot.slice(Math.max(0,tick-4),tick+3);
    if(pos.length){
      cx=pos.reduce((n,p)=>n+p[0],0)/(pos.length*100);
      cz=pos.reduce((n,p)=>n+p[2],0)/(pos.length*100);
    }
  }
  const x=v=>w/2+scale*(v-cx),y=v=>h/2+scale*(v-cz);
  c.clearRect(0,0,w,h);
  c.fillStyle="#10211f";c.fillRect(0,0,w,h);
  c.lineCap="round";
  const wide=mode[5],bound=wide?38:23;
  const lo=Math.max(wide?-25:-12,Math.floor(cx-w/(2*scale))),hi=Math.min(wide?51:43,Math.ceil(cx+w/(2*scale)));
  const firstZ=Math.max(-bound,Math.floor(cz-h/(2*scale))),lastZ=Math.min(bound,Math.ceil(cz+h/(2*scale)));
  const grade=(u,v)=>cur.grade*clamp(Math.floor((cur.direction*(cur.axis==="x"?u-13:v)+2)/4),-4,4);
  for(let u=lo;u<=hi;u++){
    for(let v=firstZ;v<=lastZ;v++){
      const g=grade(u,v);
      c.fillStyle="hsl(164 22% "+(18+g*1.8)+"%)";
      c.fillRect(x(u),y(v-.5),scale+.6,scale+.6);
      c.lineWidth=1;c.strokeStyle="#c2dfd916";c.strokeRect(x(u),y(v-.5),scale,scale);
      if(grade(u-1,v)!==g)line(c,x(u),y(v-.5),x(u),y(v+.5),"#b4d3c06b",2);
      if(grade(u,v-1)!==g)line(c,x(u),y(v-.5),x(u+1),y(v-.5),"#b4d3c06b",2);
    }
  }
  const pos=Object.entries(layer.actors).flatMap(([a,[type,track]])=>track[tick-1]?[[a,type,track[tick-1],track]]:[]);
  if($("trail").checked){
    for(const [id,type,p,track] of pos){
      if(type==="ZOMBIE_HORSE")continue;
      for(let n=Math.max(1,tick-24);n<tick;n++){
        const a=track[n-1],b=track[n];
        if(Math.hypot(b[0]-a[0],b[2]-a[2])>220)continue;
        c.globalAlpha=.08+.64*(1-(tick-n)/25);
        line(c,x(a[0]/100),y(a[2]/100),x(b[0]/100),y(b[2]/100),rgb(id,type),4);
      }
      c.globalAlpha=1;
    }
  }
  const [weapon,[weaponType]]=fighter(layer);
  const wt=point(layer,weapon,tick),open=isGap(windows(job,cur.key),tick);
  const x1=p=>x(p[0]/100),y1=p=>y(p[2]/100);
  const rad=n=>n*Math.PI/180;
  if(wt&&wt[7]>=0){
    const rx=-Math.sin(rad(wt[4])),rz=Math.cos(rad(wt[4]));
    const ax=x1(wt),az=y1(wt);
    c.save();c.setLineDash([12,9]);
    line(c,ax,az,ax+rx*4*scale,az+rz*4*scale,"#ff987999",3);
    c.restore();
  }
  const crowded=[];
  for(const [id,type,p,track] of pos.sort((a,b)=>(a[1]!=="ZOMBIE_HORSE")-(b[1]!=="ZOMBIE_HORSE"))){
    const col=rgb(id,type),u=x1(p),v=y1(p),dog=type==="WOLF",horse=type==="ZOMBIE_HORSE";
    const r=clamp(scale*(horse?.63:dog?.325:.36),horse?22:12,horse?46:23);
    const got=layer.hits.some(([t,a,b])=>b===id&&t<=tick&&t>tick-4);
    if(got)circle(c,u,v,r+6,null,"#ff805a",4);
    if((p[11]&8)!==0)circle(c,u,v,r+10,null,"#ffd153",3);
    if(id===weapon&&open)circle(c,u,v,r+8,null,"#7febc2",4);
    if(id==="P"&&layer.dodge.includes(tick))circle(c,u,v,r+5,null,colors.P,3);
    c.save();c.translate(u,v);c.rotate(rad(p[3]));
    c.beginPath();
    c.ellipse(0,0,r*(dog||horse?.72:.95),r*(dog||horse?1.22:1),0,0,2*Math.PI);
    c.fillStyle=col;c.fill();c.strokeStyle="#102724";c.lineWidth=3;c.stroke();
    if(dog||horse)line(c,0,-r*.9,0,-r*1.5,col,5);
    if(id===weapon&&cur.armor)circle(c,0,0,r*.68,"#463632",weaponType==="ZOMBIE"?"#e1ebeb":"#ffdb6c",4);
    c.rotate(rad(p[4]-p[3]));
    c.beginPath();c.moveTo(-r*.42,r*.55);c.lineTo(0,r*1.42);c.lineTo(r*.42,r*.55);c.closePath();
    c.fillStyle="#132c27";c.fill();c.strokeStyle=col;c.lineWidth=1.75;c.stroke();
    if(id===weapon&&p[7]>=0){
      const l=scale*1.95;
      line(c,5,r*.72,5,l,"#ffb894",5);
      c.beginPath();c.moveTo(-3,l-6);c.lineTo(5,l+11);c.lineTo(13,l-6);c.closePath();c.fillStyle="#ffd3b2";c.fill();
    }
    c.restore();
    if(horse&&wt&&Math.hypot(p[0]-wt[0],p[2]-wt[2])<90)continue;
    if(u<0||v<0||u>w||v>h)continue;
    const label=(dog||id==="P"?id:desc(layer,id))+" "+int(p[5]/100);
    const below=id===weapon&&p[7]>=0&&Math.cos(rad(p[4]))<-.18;
    const ly0=below&&v+r+40<h?v+r+32:v-r-13;
    let ly=ly0<31?v+r+32:ly0,lx=clamp(u,60,w-60);
    for(let i=0;i<4&&crowded.some(q=>Math.abs(q[0]-lx)<100&&Math.abs(q[1]-ly)<29);i++){
      ly=i===0?v+r+32:ly-34;
    }
    ly=clamp(ly,24,h-12);
    crowded.push([lx,ly]);
    text(c,label,lx,ly,col,20,"center");
    const hp=clamp(p[5]/track[0][5],0,1);
    line(c,lx-22,ly+6,lx+22,ly+6,"#0d1f1c",5);
    if(hp)line(c,lx-22,ly+6,lx-22+44*hp,ly+6,col,4);
  }
  text(c,cur.grade?terrain[mode[4]]+" · 0.5블록 단차":"평지",17,h-18,"#d4e1d8",18);
  if(!pos.length)text(c,"기록 종료",w/2,h/2,"#f5e7c1",24,"center");
  const state=wt?(wt[7]>=0?(wt[7]<=wt[8]?"준비 중":"조준 중")+"　"+wt[7]+" / "+wt[9]+"틱":
    open?"창 내림　+"+(tick-open[0])+"틱":"조준하지 않음"):"창을 든 적 이탈";
  $(side+"Status").textContent=state;
  const wolves=pos.filter(([a])=>a[0]==="W");
  const decisions=wolves.map(([a,type,p])=>{
    const last=layer.moves[a]?.findLast(d=>d[0]<=tick);
    const flag=last?last[1]||last[3]||last[2]:"";
    return a+" "+(labels[flag]||flag||"대기")+(p[11]&8?" · 발 떨림":"");
  });
  const current=layer.hits.filter(([t])=>tick>=t&&tick-t<6).map(([t,a,b,h])=>t+"틱 "+desc(layer,a)+" → "+desc(layer,b)+" −"+int(h));
  const details=wt?"표적 "+desc(layer,wt[6])+"　·　"+mobLabel[weaponType]+" 높이 "+int(wt[1]/100)+"칸":"창을 든 적의 기록 종료";
  const owner=layer.dodge.includes(tick)?"주인 옆걸음":point(layer,"P",tick)?"주인 관측 중":"주인 기록 종료";
  $(side+"Hud").innerHTML="<div>"+details+"　·　"+owner+"</div><div><b>"+(decisions.join("　")||"남은 늑대 없음")+"</b></div><div>"+(current.join("　")||"최근 6틱 피해 없음")+"</div>";
  $(side+"Events").querySelectorAll("button").forEach(b=>b.classList.toggle("hot",+b.dataset.t===tick));
}
function paint(){
  if(!cur||!layers)return;
  tick=clamp(tick,1,cur.length);
  $("tick").value=tick;
  $("mark").textContent=tick+" / "+cur.length+"틱";
  const width=Math.max(...layerPair().map(l=>l.focus[tick-1].s));
  const scale=920/($("zoom").checked?Math.min(width,11):width);
  draw("left",layers[ref],left,scale);
  draw("right",layers.full,right,scale);
}
function stop(){
  playing=false;
  cancelAnimationFrame(request);
  $("play").textContent="▶ 재생";
}
function seek(t){
  stop();tick=t;paint();
}
function run(now){
  if(!playing||!layers)return;
  carry+=Math.min(150,now-previous)*Number($("speed").value)/50;
  previous=now;
  if(carry>=1){
    tick+=Math.floor(carry);
    carry%=1;
    paint();
  }
  if(tick>=cur.length)stop();
  else request=requestAnimationFrame(run);
}
function jumpToRelease(){
  const of=w=>w.find(a=>a[2]>0)||w[0];
  return of(windows(right,cur.key))?.[0]??of(windows(left,cur.key))?.[0];
}
function jumpToHit(){
  const possible=layers.full.hits.filter(([t,a,b])=>/^[PW]/.test(b));
  return possible[0]?.[0]??layers.full.hits[0]?.[0];
}
async function openClip(t){
  stop();
  const load=++stamp;
  cur=choices.find(c=>c.id===Number($("clip").value));
  layers=null;
  $("err").textContent="";
  if(!cur){
    $("err").textContent="이 조건에 저장된 장면이 없습니다.";
    return;
  }
  $("note").textContent="동선을 불러오는 중…";
  $("tick").max=cur.length;
  try{
    const payload=Uint8Array.from(atob(cur.tracks),x=>x.charCodeAt(0));
    const stream=new Blob([payload]).stream().pipeThrough(new DecompressionStream("gzip"));
    const next=await new Response(stream).json();
    if(load!==stamp)return;
    layers=next;
    $("marks").replaceChildren();
    for(const [side,job,layer] of [["left",left,layers[ref]],["right",right,layers.full]]){
      calcFocus(layer);
      listEvents(side,layer,job);
    }
    const gap=jumpToRelease(),hit=jumpToHit();
    $("lower").disabled=!gap;
    $("newHit").disabled=!hit;
    tick=Number(t)||Math.max(1,(gap??hit??1)-8);
    const describe=job=>{
      const a=windows(job,cur.key);
      return a.length?a.map(([v,d,m,s,b])=>v+"틱에 내림"+(d!==null?" · "+(v+d)+"틱 재조준":"")+
        (s!==null?" · "+(v+s)+"틱 진입":"")+(b!==null?" · "+(v+b)+"틱 물기":"")).join(" / "):"장시간 조준 후 내림 없음";
    };
    $("note").textContent=version[ref]+"　"+describe(left)+"　｜　3.84.4　"+describe(right)+
      "　·　장면 이름에 따로 적지 않은 증감은 3.84.3과 비교했습니다. ‘틈에 첫 물기’와 ‘틈을 놓침’은 진입만 끈 조건과 비교했습니다.";
    paint();
  }catch(e){
    if(load!==stamp)return;
    $("note").textContent="";
    $("err").textContent="동선을 여는 중 문제가 생겼습니다. 최신 Edge 또는 Chrome으로 열어 주세요. "+e.message;
    console.error(e);
  }
}
$("lower").onclick=()=>{if(layers)seek((jumpToRelease()??9)-8)};
$("newHit").onclick=()=>{if(layers)seek((jumpToHit()??9)-8)};
$("tick").oninput=e=>seek(Number(e.target.value));
$("prev").onclick=()=>seek(tick-1);
$("next").onclick=()=>seek(tick+1);
$("trail").onchange=$("zoom").onchange=paint;
$("play").onclick=()=>{
  if(!layers)return;
  if(playing)return stop();
  if(tick>=cur.length)seek(1);
  playing=true; carry=0;previous=performance.now();
  $("play").textContent="Ⅱ 일시 정지";
  request=requestAnimationFrame(run);
};
document.addEventListener("visibilitychange",()=>{if(document.hidden) stop()});
document.addEventListener("keydown",e=>{
  if(e.target.matches("input,select,button")||e.ctrlKey||e.altKey||e.metaKey)return;
  if(e.key==="ArrowLeft")seek(tick-1);
  else if(e.key==="ArrowRight")seek(tick+1);
  else if(e.code==="Space")$("play").click();
  else return;
  e.preventDefault();
});
const params=new URLSearchParams(location.search);
const requested=data.clips.findIndex(c=>c.scene+"-"+c.run===params.get("scene")&&c.group===params.get("group"));
const initial=data.groups[params.get("group")]?params.get("group"):"flat-long";
fill($("group"),Object.keys(data.groups).sort((a,b)=>Number(b.endsWith("long"))-Number(a.endsWith("long"))).map(k=>[k,name(k)]),initial);
$("volume").textContent=int(games)+"판 · "+data.clips.length+"개 배치의 동선";
changeGroup(params.get("ref"),requested,Number.parseInt(params.get("tick"),10));
