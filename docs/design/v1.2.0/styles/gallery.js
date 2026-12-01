(() => {
  "use strict";
  const $=id=>document.getElementById(id);
  const byId=Object.assign(Object.create(null),Object.fromEntries(directions.map(d=>[d.id,d])));
  const number=id=>String(directions.findIndex(d=>d.id===id)+1).padStart(2,"0");
  const name=id=>number(id)+" · "+byId[id].name;
  const defaultDevice=matchMedia("(max-width:680px)").matches?"android":"windows";
  const platforms={windows:"Windows",android:"Android"};
  const storageKey="lernet-style-shortlist-1.2.0";
  let saved=[];
  try{const items=JSON.parse(localStorage.getItem(storageKey)||"[]");if(Array.isArray(items))saved=[...new Set(items.filter(id=>byId[id]))];}catch{}
  let view,short=false,timer,observers=[],returnTo=null;
  function fromHash(){
    const p=new URLSearchParams(location.hash.slice(1));
    const a=byId[p.get("v")]?.id||directions[0].id;
    const b=byId[p.get("with")]?.id;
    const screen=Object.hasOwn(styleData.pages,p.get("screen"))?p.get("screen"):"connection";
    const space=styleData.modeFor(screen,p.get("space")==="expert"?"expert":"vpn");
    const state=Object.hasOwn(styleData.states,p.get("state"))?p.get("state"):"online";
    view={mode:b && b!==a?"pair":p.has("v")?"one":"all",left:a,right:b && b!==a?b:directions.find(x=>x.id!==a).id,
      device:Object.hasOwn(platforms,p.get("device"))?p.get("device"):defaultDevice,
      screen,state,space,owner:state==="off"?"":(p.get("owner")==="vpn"||p.get("owner")==="expert"?p.get("owner"):space)};
  }
  function href(v=view){
    const p=new URLSearchParams();
    if(v.mode!=="all"){p.set("v",v.left);if(v.mode==="pair")p.set("with",v.right);}
    p.set("device",v.device);
    p.set("screen",v.screen);p.set("state",v.state);p.set("space",v.space);
    if(v.owner && v.mode!=="all")p.set("owner",v.owner);
    return "#"+p;
  }
  function update(patch,push=false,full=true){
    view={...view,...patch};const target=href();
    if(location.hash!==target)history[push?"pushState":"replaceState"](null,"",target);
    if(full)render();
  }
  function toast(msg){$("notice").textContent=msg;clearTimeout(timer);timer=setTimeout(()=>{$("notice").textContent="";},1600);}
  function select(id){
    if(saved.includes(id))saved=saved.filter(x=>x!==id);else saved.push(id);
    try{localStorage.setItem(storageKey,JSON.stringify(saved));}catch{}
    if(view.mode==="all")cards();else refreshFlags();
    document.querySelector('[data-pick="'+id+'"]')?.focus({preventScroll:true});
    toast(saved.includes(id)?"Вариант отмечен":"Отметка снята");
  }
  function flag(id){
    const b=document.createElement("button");b.className="flag";b.dataset.pick=id;b.type="button";b.onclick=()=>select(id);paintFlag(b);return b;
  }
  function paintFlag(b){const id=b.dataset.pick,on=saved.includes(id);b.textContent=on?"✓ Отмечен":"+ Отметить";b.setAttribute("aria-label",(on?"Снять отметку с варианта ":"Отметить вариант ")+name(id));b.setAttribute("aria-pressed",String(on));}
  function refreshFlags(){document.querySelectorAll("[data-pick]").forEach(paintFlag);}
  function devices(id){
    const host=$(id);host.replaceChildren();
    for(const [key,label] of Object.entries(platforms)){const btn=document.createElement("button");btn.type="button";btn.dataset.device=key;btn.textContent=label;btn.setAttribute("aria-pressed",String(view.device===key));
      btn.onclick=()=>{update({device:key});$(id).querySelector('[data-device="'+key+'"]').focus({preventScroll:true});};host.append(btn);}
  }
  function options(select,map,current){
    select.replaceChildren(...Object.entries(map).map(([v,n])=>new Option(n,v,false,v===current)));
  }
  function openOne(id){returnTo=id;update({mode:"one",left:id},true);scrollTo(0,0);}
  function chooseOpening(page,full=false){
    const space=styleData.modeFor(page,view.space);
    update({screen:page,space,owner:view.state==="off"?"":space},false,full);
  }
  function covers(){
    const bar=$("catalog-screen");
    bar.replaceChildren();
    for(const [id,title] of [["connection","VPN"],["expert","Эксперт"]]){
      const b=document.createElement("button");b.type="button";b.dataset.cover=id;b.textContent=title;b.setAttribute("aria-pressed",String(view.space===(id==="expert"?"expert":"vpn")));
      b.onclick=()=>{chooseOpening(id,true);$("catalog-screen").querySelector('[data-cover="'+id+'"]').focus({preventScroll:true});};bar.append(b);
    }
  }
  function cards(){
    const box=$("cards");box.classList.toggle("phone",view.device==="android");
    $("count").textContent=saved.length;$("all").setAttribute("aria-pressed",String(!short));$("short").setAttribute("aria-pressed",String(short));
    box.replaceChildren();const visible=directions.filter(d=>!short || saved.includes(d.id));
    if(!visible.length){const p=document.createElement("p");p.className="none";p.textContent="Пока нет отмеченных вариантов. В разделе «Все варианты» нажмите «Отметить» под понравившимся макетом.";box.append(p);}
    for(const d of visible){
      const card=document.createElement("article");card.className="card";card.style.setProperty("--tone",d.colors[1]);card.style.setProperty("--wash",d.colors[0]);
      const target=href({...view,mode:"one",left:d.id});
      const openLink=(e)=>{if(e.metaKey||e.ctrlKey||e.shiftKey||e.altKey)return;e.preventDefault();openOne(d.id);};
      const link=document.createElement("a");link.className="card-cover";link.href=target;link.id="card-"+d.id;link.setAttribute("aria-label","Открыть вариант "+name(d.id));link.onclick=openLink;
      const shot=document.createElement("img");shot.src="previews/"+d.id+"-"+view.device+(view.space==="expert"?"-expert":"")+".webp";shot.alt="";shot.loading="lazy";shot.width=view.device==="android"?390:1200;shot.height=view.device==="android"?780:756;
      const glyph=document.createElement("span");glyph.className="launch";glyph.setAttribute("aria-hidden","true");glyph.textContent="↗";link.append(shot,glyph);
      const body=document.createElement("div");body.className="card-body";
      const title=document.createElement("a");title.href=target;title.className="card-title";title.onclick=openLink;
      const num=document.createElement("small");num.textContent=number(d.id);const heading=document.createElement("h2");heading.textContent=d.name;title.append(num,heading);
      const text=document.createElement("p");text.textContent=d.note;body.append(title,flag(d.id),text);card.append(link,body);box.append(card);
    }
    $("share-picks").hidden=!short || !saved.length;$("picks-text").value="LerNET 1.2.0 — "+saved.map(name).join(", ");
  }
  function setControls(){
    devices("review-device");options($("screen"),styleData.pages,view.screen);options($("state"),styleData.states,view.state);
  }
  const previewURL=id=>"preview.html?"+new URLSearchParams({theme:id,screen:view.screen,state:view.state,space:view.space,owner:view.owner});
  function fit(stage,box,frame){
    const small=view.device==="android",w=small?390:1200,h=small?780:756;
    const pad=innerWidth<=600?8:16;
    const scale=Math.max(.15,Math.min((stage.clientWidth-pad)/w,small?Math.min(1,Math.max(.63,(innerHeight-206)/h)):1.15));
    frame.style.width=w+"px";frame.style.height=h+"px";frame.style.transform="scale("+scale+")";
    box.style.width=w*scale+"px";box.style.height=h*scale+"px";
  }
  const controlMessage=()=>({kind:"lernet-style-control",screen:view.screen,state:view.state,space:view.space,owner:view.owner});
  function sendControls(except=null){
    document.querySelectorAll(".frame-box iframe").forEach(f=>{if(f.contentWindow!==except)f.contentWindow.postMessage(controlMessage(),"*");});
    document.querySelectorAll(".direct").forEach(a=>a.href=previewURL(a.dataset.theme));
    $("screen").value=view.screen;$("state").value=view.state;
  }
  function frames(){
    const ids=view.mode==="pair"?[view.left,view.right]:[view.left];$("frames").classList.toggle("dual",ids.length===2);$("frames").replaceChildren();
    ids.forEach((id,idx)=>{
      const frameCard=document.createElement("section");frameCard.className="frame";
      const head=document.createElement("div");head.className="frame-head";
      if(ids.length===2){
        const s=document.createElement("select");s.setAttribute("aria-label",idx===0?"Левый вариант":"Правый вариант");options(s,Object.fromEntries(directions.map(d=>[d.id,name(d.id)])),id);
        s.onchange=()=>{const side=idx===0?"left":"right",other=idx===0?"right":"left";const patch={[side]:s.value};if(s.value===view[other])patch[other]=view[side];update(patch);};head.append(s);
      }else{const title=document.createElement("strong");title.textContent=platforms[view.device];head.append(title);}
      head.append(flag(id));
      const direct=document.createElement("a");direct.className="direct";direct.dataset.theme=id;direct.href=previewURL(id);direct.target="_blank";direct.rel="noopener";direct.textContent="Во всё окно ↗";head.append(direct);
      const stage=document.createElement("div");stage.className="stage"+(view.device==="android"?" phone":"");
      const box=document.createElement("div");box.className="frame-box";const frame=document.createElement("iframe");frame.title=name(id);frame.src=previewURL(id);frame.dataset.theme=id;
      frame.onload=()=>frame.contentWindow?.postMessage(controlMessage(),"*");
      box.append(frame);stage.append(box);frameCard.append(head,stage);$("frames").append(frameCard);
      const resize=()=>fit(stage,box,frame);resize();const ro=new ResizeObserver(resize);ro.observe(stage);observers.push(ro);
    });
  }
  function render(){
    observers.forEach(r=>r.disconnect());observers=[];const listing=view.mode==="all";
    $("gallery").hidden=!listing;$("viewer").hidden=listing;$("compare").hidden=view.mode==="pair";
    if(listing){$("frames").replaceChildren();devices("catalog-device");covers();cards();document.title="Варианты оформления LerNET";return;}
    const solo=view.mode==="one",d=byId[view.left];
    $("compose-preview").hidden=!solo || d.id!=="lightpipe";
    $("dns-preview").hidden=!solo || d.id!=="lightpipe";
    $("review-title").textContent=solo?name(d.id):"Сравнение вариантов";
    $("review-note").textContent=solo?d.note:"Экран и состояние переключаются одновременно в двух макетах.";
    $("arrows").replaceChildren();
    if(solo){for(const [direction,text,label] of [[-1,"←","Предыдущий вариант"],[1,"→","Следующий вариант"]]){const key=document.createElement("button");key.className="viewer-key";key.textContent=text;key.setAttribute("aria-label",label);key.onclick=()=>{const next=(directions.indexOf(d)+direction+directions.length)%directions.length;update({left:directions[next].id});$("arrows").querySelector('[aria-label="'+label+'"]').focus();};$("arrows").append(key);}}
    setControls();frames();document.title=$("review-title").textContent+" · LerNET";
  }
  $("compare").onclick=()=>{
    const left=view.mode==="one"?view.left:(saved[0]||view.left);
    const right=saved.find(id=>id!==left)||directions.find(d=>d.id!==left).id;
    update({mode:"pair",left,right},true);scrollTo(0,0);
  };
  $("back").onclick=()=>{const id=returnTo||view.left;update({mode:"all"},true);const card=$("card-"+id);if(card){card.focus({preventScroll:true});card.scrollIntoView({block:"center"});}};
  $("short").onclick=()=>{short=true;cards();};$("all").onclick=()=>{short=false;cards();};
  $("picks-text").onclick=e=>e.target.select();
  $("screen").onchange=e=>{chooseOpening(e.target.value);sendControls();};
  $("state").onchange=e=>{const state=e.target.value;update({state,owner:state==="off"?"":view.space},false,false);sendControls();};
  window.addEventListener("message",e=>{
    const source=[...document.querySelectorAll(".frame-box iframe")].find(f=>f.contentWindow===e.source);
    if(!source || e.data?.kind!=="lernet-style-view" || source.dataset.theme!==e.data.theme || !Object.hasOwn(styleData.pages,e.data.screen) || !Object.hasOwn(styleData.states,e.data.state))return;
    const {screen,state,space,owner}=e.data;
    update({screen,state,space:space==="expert"?"expert":"vpn",owner:owner||""},false,false);sendControls(e.source);
  });
  window.addEventListener("hashchange",()=>{fromHash();render();});window.addEventListener("popstate",()=>{fromHash();render();});
  fromHash();render();
})();
