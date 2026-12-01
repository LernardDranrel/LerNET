function createPatchBay(root,{html,options}){
  let drag=null, frame=0, suppressClick=false;
  const shelves=new Map();
  function markup(rule){
    const records=Object.entries(options()), memory=shelves.get(rule.id)||{query:"",top:0};
    shelves.set(rule.id,memory);
    const search=records.length>8?'<div class="rack-search"><input type="search" data-rack-search aria-label="Поиск выхода" placeholder="Найти выход" value="'+html(memory.query)+'"><output aria-live="polite"></output></div>':"";
    return search+'<div class="patch-bay" data-tall="'+(records.length>5)+'" data-rule-id="'+html(rule.id)+'"><canvas aria-hidden="true"></canvas><div class="patch-source"><small>Правило</small><b>'+html(rule.name)+
      '</b><button type="button" class="patch-plug" data-op="patch-plug" aria-label="Показать подключённый выход" title="Перетащите штекер к другому выходу"><i aria-hidden="true"></i></button></div>'+
      '<div class="jack-rack"><div class="patch-jacks" role="group" aria-label="Гнёзда выходов">'+records.map(([id,name])=>
        '<button type="button" class="patch-jack" data-op="set-target" data-id="'+html(id)+'" aria-pressed="'+(rule.target===id)+'">'+
        '<i aria-hidden="true"></i><span>'+html(name)+'</span></button>').join("")+'<p class="rack-empty" hidden>Выходов не найдено</p></div>'+
      '<input class="rack-scroll" type="range" min="0" max="1" value="0" data-rack-scroll aria-label="Прокрутить гнёзда" hidden>'+
      '<button class="rack-index" type="button" data-op="rack-reveal" hidden></button></div></div>';
  }
  function filter(bay,query){
    const text=query.trim().toLocaleLowerCase("ru"), jacks=[...bay.querySelectorAll(".patch-jack")];
    let count=0;
    for(const jack of jacks){
      jack.hidden=!jack.textContent.toLocaleLowerCase("ru").includes(text);
      if(!jack.hidden)count++;
      jack.tabIndex=-1;
    }
    const first=bay.querySelector('.patch-jack[aria-pressed="true"]:not([hidden])')||bay.querySelector('.patch-jack:not([hidden])');
    if(first)first.tabIndex=0;
    bay.querySelector(".rack-empty").hidden=Boolean(count);
    const out=root.querySelector(".rack-search output");
    if(out)out.textContent=count+" / "+jacks.length;
  }
  function draw(){
    const bay=root.querySelector(".patch-bay");
    if(drag && drag.bay!==bay)clear();
    if(!bay)return;
    const scroller=bay.querySelector(".patch-jacks"), memory=shelves.get(bay.dataset.ruleId);
    if(!bay.dataset.initialized){
      bay.dataset.initialized="true";filter(bay,memory.query);scroller.scrollTop=memory.top;
      scroller.addEventListener("scroll",()=>{memory.top=scroller.scrollTop;draw();},{passive:true});
    }
    const scrollKey=bay.querySelector("[data-rack-scroll]"), limit=scroller.scrollHeight-scroller.clientHeight;
    scrollKey.hidden=limit<=1;
    if(limit>1){scrollKey.max=limit;scrollKey.value=Math.round(scroller.scrollTop);}
    const box=bay.getBoundingClientRect(), canvas=bay.firstElementChild, scale=Math.min(devicePixelRatio||1,2);
    canvas.width=Math.round(box.width*scale);canvas.height=Math.round(box.height*scale);
    const selected=bay.querySelector('.patch-jack[aria-pressed="true"]'), marker=bay.querySelector(".rack-index");
    if(!selected){marker.hidden=true;return;}
    const jack=selected.querySelector("i").getBoundingClientRect(), hole=jack.y+jack.height/2, window=scroller.getBoundingClientRect();
    const edge=selected.hidden?"filter":hole<window.top+6?"above":hole>window.bottom-6?"below":"";
    marker.hidden=!edge;
    if(edge){
      marker.dataset.edge=edge;
      marker.textContent=(edge==="above"?"↑ ":edge==="below"?"↓ ":"↩ ")+selected.textContent;
      marker.title="Показать подключённое гнездо · "+selected.textContent;
    }
    const plug=bay.querySelector(".patch-plug i").getBoundingClientRect(), tab=marker.getBoundingClientRect();
    const from={x:plug.x+plug.width/2-box.x,y:plug.y+plug.height/2-box.y};
    const to=drag?.point||(edge?{x:tab.left-box.x+5,y:tab.y+tab.height/2-box.y}:{x:jack.x+jack.width/2-box.x,y:hole-box.y});
    const bend=Math.max(14,(to.x-from.x)*.59), g=canvas.getContext("2d");
    g.scale(scale,scale);g.lineCap="round";g.beginPath();g.moveTo(from.x,from.y);
    g.bezierCurveTo(from.x+bend,from.y,to.x-bend,to.y,to.x,to.y);
    for(const [w,color] of [[6,"#0a1112"],[4.2,"#718f9c"],[1.2,"#cee3de"]]){
      g.lineWidth=w;g.strokeStyle=color;g.stroke();
    }
  }
  function reveal(bay){
    const search=root.querySelector("[data-rack-search]"),selected=bay.querySelector('.patch-jack[aria-pressed="true"]');
    if(!selected)return;
    if(selected.hidden&&search){search.value="";search.dispatchEvent(new Event("input",{bubbles:true}));}
    const rack=bay.querySelector(".patch-jacks"),bounds=rack.getBoundingClientRect(),box=selected.getBoundingClientRect();
    rack.scrollTop+=box.top-bounds.top-(bounds.height-box.height)/2;
    selected.focus({preventScroll:true});draw();
  }
  root.addEventListener("input",event=>{
    if(event.target.matches("[data-rack-scroll]")){
      event.target.closest(".jack-rack").querySelector(".patch-jacks").scrollTop=Number(event.target.value);draw();return;
    }
    if(!event.target.matches("[data-rack-search]"))return;
    const bay=root.querySelector(".patch-bay"),memory=shelves.get(bay.dataset.ruleId);
    memory.query=event.target.value;filter(bay,memory.query);bay.querySelector(".patch-jacks").scrollTop=0;draw();
  });
  root.addEventListener("click",event=>{
    const button=event.target.closest('.rack-index,.patch-plug');if(!button)return;
    if(!suppressClick)reveal(button.closest(".patch-bay"));
  });
  root.addEventListener("keydown",event=>{
    if(drag&&event.key==="Escape"){event.preventDefault();event.stopPropagation();clear();draw();return;}
    const jack=event.target.closest(".patch-jack");
    if(!jack||!["ArrowDown","ArrowUp","Home","End"].includes(event.key))return;
    event.preventDefault();
    const list=[...jack.parentElement.querySelectorAll(".patch-jack:not([hidden])")],i=list.indexOf(jack);
    const n=event.key==="Home"?0:event.key==="End"?list.length-1:i+(event.key==="ArrowUp"?-1:1);
    const next=list[Math.max(0,Math.min(list.length-1,n))];
    jack.tabIndex=-1;next.tabIndex=0;next.focus({preventScroll:true});next.scrollIntoView({block:"nearest"});
  });
  function clear(){
    cancelAnimationFrame(frame);frame=0;
    drag?.bay.querySelector(".jack-hover")?.classList.remove("jack-hover");
    if(drag)delete drag.bay.dataset.plug;
    drag=null;
  }
  function under(x,y){
    const jack=document.elementFromPoint(x,y)?.closest(".patch-jack");
    return jack && drag?.bay.contains(jack)?jack:null;
  }
  function track(){
    if(!drag?.point)return;
    drag.bay.querySelector(".jack-hover")?.classList.remove("jack-hover");
    under(drag.x,drag.y)?.classList.add("jack-hover");draw();
  }
  function edgeScroll(){
    frame=0;if(!drag?.point)return;
    const rack=drag.bay.querySelector(".patch-jacks"), b=rack.getBoundingClientRect();
    if(drag.x<b.left-8||drag.x>b.right+8||drag.y<b.top-16||drag.y>b.bottom+16)return;
    const speed=drag.y<b.top+32?-6:drag.y>b.bottom-32?6:0, top=rack.scrollTop;
    if(speed){rack.scrollTop+=speed;if(top!==rack.scrollTop){track();frame=requestAnimationFrame(edgeScroll);}}
  }
  root.addEventListener("pointerdown",event=>{
    const plug=event.target.closest(".patch-plug");
    if(!plug||event.button!==0||drag)return;
    drag={id:event.pointerId,bay:plug.closest(".patch-bay"),x:event.clientX,y:event.clientY,point:null};
    plug.setPointerCapture(event.pointerId);
  });
  root.addEventListener("pointermove",event=>{
    if(!drag||event.pointerId!==drag.id)return;
    if(!drag.point&&Math.hypot(event.clientX-drag.x,event.clientY-drag.y)<5)return;
    const bounds=drag.bay.getBoundingClientRect();
    drag.x=event.clientX;drag.y=event.clientY;drag.point={x:drag.x-bounds.x,y:drag.y-bounds.y};
    drag.bay.dataset.plug="moving";track();
    if(!frame)frame=requestAnimationFrame(edgeScroll);
  });
  root.addEventListener("pointerup",event=>{
    if(!drag||event.pointerId!==drag.id)return;
    const jack=drag.point?under(event.clientX,event.clientY):null;
    if(drag.point){suppressClick=true;setTimeout(()=>{suppressClick=false;},0);}
    clear();
    if(jack && jack.getAttribute("aria-pressed")!=="true")jack.click();else draw();
  });
  for(const name of ["pointercancel","lostpointercapture"])root.addEventListener(name,event=>{if(drag?.id===event.pointerId){clear();draw();}});
  window.addEventListener("resize",draw);
  return {markup,draw};
}
