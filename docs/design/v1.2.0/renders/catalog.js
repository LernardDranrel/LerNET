(() => {
  "use strict";
  const $=id=>document.getElementById(id);
  const embedded=$("catalog-data");
  const map=(embedded ? JSON.parse(embedded.textContent) : renderCatalog).items;
  embedded?.remove();
  const platforms={windows:"Windows",android:"Android"};
  const collections={design:"Экраны",gesture:"Действия",compose:"Compose"};
  const kind=item=>item.source==="compose"?"compose":item.type==="Действие"?"gesture":"design";
  const initial={platform:"windows",collection:"design",screen:"profile",variant:"ready",frame:0};
  const state={...initial};
  let showIndex=false;
  const platformItems=()=>map.filter(item=>item.platform===state.platform);
  const available=()=>platformItems().filter(item=>kind(item)===state.collection);
  const normalize=text=>text.toLowerCase().replace(/ё/g,"е");
  function matches(text,terms){
    const normalized=normalize(text);
    return terms.every(term=>normalized.includes(term));
  }
  const create=(tag,text,className)=>{const node=document.createElement(tag);node.textContent=text;if(className)node.className=className;return node;};
  function button(label,fn,selected,mode="pressed"){
    const node=create("button",label);node.type="button";node.onclick=fn;
    if(selected!==undefined)node.setAttribute("aria-"+mode,String(selected));
    return node;
  }
  function select(patch){
    Object.assign(state,patch);draw();
    const hash=new URLSearchParams(state);
    history.replaceState(null,"","#"+hash);
  }
  function fromHash(){
    const params=new URLSearchParams(location.hash.slice(1));
    Object.assign(state,initial);
    if(Object.hasOwn(platforms,params.get("platform")))state.platform=params.get("platform");
    if(Object.hasOwn(collections,params.get("collection")))state.collection=params.get("collection");
    if(params.has("screen"))state.screen=params.get("screen");
    if(params.has("variant"))state.variant=params.get("variant");
    state.frame=Math.max(0,parseInt(params.get("frame"),10)||0);
    draw();
  }
  function openItem(item,terms){
    const target={collection:kind(item),screen:item.id,variant:"ready",frame:0};
    if(terms.length && !matches(item.title,terms)){
      for(const variant of item.variants){
        const frame=variant.frames.findIndex(frame=>matches([item.title,variant.label,frame.label].join(" "),terms));
        if(frame<0)continue;
        target.variant=variant.id;
        target.frame=frame;
        break;
      }
    }
    select(target);
    $("screens").querySelector('[aria-current="page"]')?.focus({preventScroll:true});
    const main=document.querySelector("main");
    main.scrollTop=0;
    if(window.matchMedia("(max-width:620px)").matches)main.scrollIntoView({block:"start"});
  }
  function menu(keepPosition=false){
    const terms=normalize($("search").value).trim().split(/\s+/).filter(Boolean);
    const list=$("screens");
    const scrollTop=keepPosition?list.scrollTop:0;
    list.replaceChildren();
    $("control-index").setAttribute("aria-pressed",String(showIndex));
    list.setAttribute("aria-label",showIndex?"Указатель полей и команд":"Экраны");
    if(showIndex){
      const labels=[...new Set(platformItems().flatMap(item=>item.controls))].sort((a,b)=>a.localeCompare(b,"ru"));
      const visible=labels.filter(label=>matches(label,terms));
      $("count").textContent=visible.length+" из "+labels.length;
      for(const label of visible){
        list.append(button(label,()=>{
          $("search").value=label;
          showIndex=false;
          menu();
          list.querySelector("button")?.focus();
        }));
      }
      if(!visible.length)list.append(create("p","По этому запросу поля и команды не найдены."));
      list.scrollTop=scrollTop;
      return;
    }
    const items=terms.length?platformItems():available();
    const visible=items.filter(item=>matches([item.title,item.parent,item.type,item.group,item.description,
      ...item.controls,...item.variants.flatMap(variant=>[variant.label,...variant.frames.map(frame=>frame.label)])].join(" "),terms));
    $("count").textContent=visible.length+" из "+items.length;
    const grouped=new Map();
    for(const entry of visible){
      const group=terms.length?[collections[kind(entry)],entry.group].join(" · "):entry.group;
      if(!grouped.has(group))grouped.set(group,[]);
      grouped.get(group).push(entry);
    }
    for(const [group,entries] of grouped){
      list.append(create("h2",group));
      for(const entry of entries){
        const key=button(entry.title,()=>openItem(entry,terms));
        if(entry.id===state.screen)key.setAttribute("aria-current","page");
        list.append(key);
      }
    }
    if(!visible.length)list.append(create("p","По этому запросу экраны не найдены."));
    list.scrollTop=scrollTop;
  }
  function draw(){
    const items=available(), item=items.find(item=>item.id===state.screen)||items[0];
    if(!item)return;
    state.screen=item.id;
    const variant=item.variants.find(v=>v.id===state.variant)||item.variants[0];
    state.variant=variant.id;
    state.frame=Math.min(state.frame,variant.frames.length-1);
    const current=variant.frames[state.frame];
    $("platform").replaceChildren(...Object.entries(platforms).map(([id,name])=>
      button(name,()=>select({platform:id}),id===state.platform)));
    $("collection").replaceChildren(...Object.entries(collections).map(([id,name])=>
      button(name,()=>select({collection:id,frame:0}),id===state.collection)));
    menu(true);
    const header=create("div","");
    const parent=item.parent||item.group;
    const heading=[platforms[item.platform],parent===item.title?null:parent,item.type].filter(Boolean).join(" · ");
    header.append(create("p",heading),create("h1",item.title));
    $("heading").replaceChildren(header);
    if(variant.href||item.href){
      const link=create("a","Открыть интерактивно ↗","open");link.href="../"+(variant.href||item.href);
      link.target="_blank";link.rel="noopener";$("heading").append(link);
    }
    $("states").replaceChildren(...item.variants.map(value=>
      button(value.label,()=>select({variant:value.id,frame:0}),value.id===state.variant)));
    $("frame").src=current.image;
    $("frame").alt=item.title+" · "+variant.label+" · "+current.label;
    const play=$("play-motion");
    $("motion-control").hidden=!current.animation;
    play.textContent="Показать движение";
    play.setAttribute("aria-pressed","false");
    play.onclick=current.animation?()=>{
      const playing=play.getAttribute("aria-pressed")==="true";
      $("frame").src=playing?current.image:current.animation.image;
      play.textContent=playing?"Показать движение":"Остановить движение";
      play.setAttribute("aria-pressed",String(!playing));
    }:null;
    $("position").textContent=(state.frame+1)+" / "+variant.frames.length+" · "+current.label;
    $("prev").disabled=state.frame===0;
    $("next").disabled=state.frame===variant.frames.length-1;
    $("frames").replaceChildren(...variant.frames.map((frame,index)=>{
      const li=create("li","");
      li.append(button(frame.label,()=>select({frame:index}),index===state.frame,"current"));return li;
    }));
    $("frames").hidden=variant.frames.length===1;
    $("fields").hidden=!item.controls.length;
    $("labels").replaceChildren(...item.controls.map(label=>create("li",label)));
    document.body.dataset.platform=state.platform;
  }
  $("search").oninput=()=>menu();
  $("control-index").onclick=()=>{showIndex=!showIndex;menu();};
  $("prev").onclick=()=>select({frame:state.frame-1});
  $("next").onclick=()=>select({frame:state.frame+1});
  const large=$("large-view");
  const image=$("large-image");
  function actualSize(value){
    large.dataset.actual=String(value);
    $("actual-size").setAttribute("aria-pressed",String(value));
  }
  function openLarge(actual){
    const frame=$("frame");
    actualSize(actual);
    image.src=frame.src;
    image.alt=frame.alt;
    $("large-caption").textContent=frame.alt;
    large.showModal();
    image.parentElement.scrollTo(0,0);
  }
  $("zoom").onclick=()=>openLarge(false);
  $("zoom-pixels").onclick=()=>openLarge(true);
  $("actual-size").onclick=()=>actualSize(large.dataset.actual!=="true");
  $("close-large").onclick=()=>large.close();
  large.addEventListener("close",()=>image.removeAttribute("src"));
  window.addEventListener("hashchange",fromHash);
  fromHash();
})();
