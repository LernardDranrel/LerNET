(() => {
  "use strict";
  const $=id=>document.getElementById(id);
  const map=renderCatalog.items;
  const platforms={windows:"Windows",android:"Android"};
  const collections={design:"Экраны",gesture:"Действия",compose:"Compose"};
  const kind=item=>item.source==="compose"?"compose":item.type==="Действие"?"gesture":"design";
  const initial={platform:"windows",collection:"design",screen:"profile",variant:"ready",frame:0};
  const state={...initial};
  const available=()=>map.filter(item=>item.platform===state.platform && kind(item)===state.collection);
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
    if(params.get("platform") in platforms)state.platform=params.get("platform");
    if(params.get("collection") in collections)state.collection=params.get("collection");
    if(params.has("screen"))state.screen=params.get("screen");
    if(params.has("variant"))state.variant=params.get("variant");
    state.frame=Math.max(0,parseInt(params.get("frame"),10)||0);
    draw();
  }
  function menu(items){
    const query=$("search").value.trim().toLowerCase();
    const matches=items.filter(item=>query.split(/\s+/).every(term=>
      [item.title,item.parent,item.description,...item.controls].join(" ").toLowerCase().includes(term)));
    $("count").textContent=matches.length+" из "+items.length;
    $("screens").replaceChildren();
    const grouped=new Map();
    for(const entry of matches){
      if(!grouped.has(entry.group))grouped.set(entry.group,[]);
      grouped.get(entry.group).push(entry);
    }
    for(const [group,entries] of grouped){
      $("screens").append(create("h2",group));
      for(const entry of entries){
        const key=button(entry.title,()=>select({screen:entry.id,variant:"ready",frame:0}));
        if(entry.id===state.screen)key.setAttribute("aria-current","page");
        $("screens").append(key);
      }
    }
    if(!matches.length)$("screens").append(create("p","По этому запросу экраны не найдены."));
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
    menu(items);
    const header=create("div","");
    header.append(create("p",[platforms[item.platform],item.parent||item.group].join(" · ")),create("h1",item.title));
    $("heading").replaceChildren(header);
    if(variant.href||item.href){
      const link=create("a","Открыть интерактивно ↗","open");link.href="../"+(variant.href||item.href);
      link.target="_blank";link.rel="noopener";$("heading").append(link);
    }
    $("states").replaceChildren(...item.variants.map(value=>
      button(value.label,()=>select({variant:value.id,frame:0}),value.id===state.variant)));
    $("frame").src=current.image;
    $("frame").alt=item.title+" · "+variant.label+" · "+current.label;
    $("zoom").href=current.image;
    $("zoom").setAttribute("aria-label","Рендер в полном размере");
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
  $("search").oninput=()=>menu(available());
  $("prev").onclick=()=>select({frame:state.frame-1});
  $("next").onclick=()=>select({frame:state.frame+1});
  window.addEventListener("hashchange",fromHash);
  fromHash();
})();
