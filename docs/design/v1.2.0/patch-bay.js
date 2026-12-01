function createPatchBay(root,{html,targets}){
  let drag=null;

  function markup(rule){
    return '<div class="patch-bay"><canvas aria-hidden="true"></canvas><div class="patch-source"><small>Правило</small><b>'+html(rule.name)+
      '</b><button type="button" class="patch-plug" data-op="patch-plug" aria-label="Переключить выход правила" title="Перетащите штекер к другому выходу"><i aria-hidden="true"></i></button></div>'+
      '<div class="patch-jacks" role="group" aria-label="Выходы правила">'+Object.entries(targets).map(([id,name])=>
        '<button type="button" class="patch-jack" data-op="set-target" data-id="'+id+'" aria-pressed="'+(rule.target===id)+'">'+
        '<i aria-hidden="true"></i><span>'+html(name)+'</span></button>').join("")+'</div></div>';
  }
  function draw(){
    const bay=root.querySelector(".patch-bay");
    if(drag && drag.bay!==bay)clear();
    if(!bay)return;
    const canvas=bay.firstElementChild, box=bay.getBoundingClientRect();
    const plug=bay.querySelector(".patch-plug i").getBoundingClientRect();
    const selected=bay.querySelector('.patch-jack[aria-pressed="true"] i');
    if(!selected)return;
    const jack=selected.getBoundingClientRect(), scale=Math.min(devicePixelRatio||1,2);
    canvas.width=Math.round(box.width*scale);canvas.height=Math.round(box.height*scale);
    const start={x:plug.x+plug.width/2-box.x,y:plug.y+plug.height/2-box.y};
    const end=drag?.point||{x:jack.x+jack.width/2-box.x,y:jack.y+jack.height/2-box.y};
    const bend=Math.max(14,(end.x-start.x)*.59);
    const context=canvas.getContext("2d");
    context.scale(scale,scale);context.lineCap="round";
    context.beginPath();context.moveTo(start.x,start.y);
    context.bezierCurveTo(start.x+bend,start.y,end.x-bend,end.y,end.x,end.y);
    for(const [width,color] of [[7,"#080e1a"],[4.5,"#809ac9"],[1.3,"#ccdeff"]]){
      context.lineWidth=width;context.strokeStyle=color;context.stroke();
    }
    if(drag?.point){
      context.lineWidth=7;context.strokeStyle="#a2b8dc";
      context.beginPath();context.moveTo(end.x-6,end.y);context.lineTo(end.x,end.y);context.stroke();
    }
  }

  function clear(){
    drag?.bay.querySelector(".jack-hover")?.classList.remove("jack-hover");
    if(drag)delete drag.bay.dataset.plug;
    drag=null;
  }
  root.addEventListener("pointerdown",event=>{
    const plug=event.target.closest(".patch-plug");
    if(!plug || event.button!==0 || drag)return;
    drag={id:event.pointerId,bay:plug.closest(".patch-bay"),x:event.clientX,y:event.clientY,point:null};
    plug.setPointerCapture(event.pointerId);
  });
  root.addEventListener("pointermove",event=>{
    if(!drag || event.pointerId!==drag.id)return;
    if(!drag.point && Math.hypot(event.clientX-drag.x,event.clientY-drag.y)<5)return;
    const bounds=drag.bay.getBoundingClientRect();
    drag.point={x:event.clientX-bounds.x,y:event.clientY-bounds.y};
    drag.bay.dataset.plug="moving";
    drag.bay.querySelector(".jack-hover")?.classList.remove("jack-hover");
    document.elementFromPoint(event.clientX,event.clientY)?.closest(".patch-jack")?.classList.add("jack-hover");
    draw();
  });
  root.addEventListener("pointerup",event=>{
    if(!drag || event.pointerId!==drag.id)return;
    const jack=drag.point?document.elementFromPoint(event.clientX,event.clientY)?.closest(".patch-jack"):null;
    clear();
    if(jack && jack.getAttribute("aria-pressed")!=="true")jack.click();
    else draw();
  });
  root.addEventListener("lostpointercapture",event=>{if(drag?.id===event.pointerId){clear();draw();}});
  window.addEventListener("resize",draw);
  return {markup,draw};
}
