function createSpringControl({html,allowMotion}){
  let grip=null, returning=null;
  const end=(unit,side)=>unit.querySelector('button[data-side="'+side+'"]');
  function pair(op,label){
    return '<div class="spring-unit" role="group" aria-label="Отмена или '+html(label)+'">'+
      '<div class="spring-track" aria-hidden="true"><i class="spring-stops"></i><i class="spring-thumb" title="Потяните к нужной команде и отпустите"></i></div>'+
      '<button class="spring-end" type="button" data-side="left" data-op="back">Отмена</button>'+
      '<button class="spring-end" type="button" data-side="right" data-op="'+html(op)+'">'+html(label)+'</button></div>';
  }
  function position(event){
    const {unit,travel,origin}=grip;
    const delta=Math.max(-travel,Math.min(travel,event.clientX-origin));
    grip.offset=delta;
    const side=delta<0?"left":"right", enabled=!end(unit,side).disabled && Math.abs(event.clientY-grip.y)<=44;
    const threshold=unit.dataset.armed===side ? .68 : .82;
    unit.dataset.armed=enabled && Math.abs(delta)>=travel*threshold?side:"";
    unit.style.setProperty("--spring-offset",delta+"px");
  }
  function release(accept){
    if(!grip)return;
    const {unit,thumb,offset,id}=grip, side=unit.dataset.armed;
    const action=accept && side?end(unit,side):null;
    grip=null;
    if(thumb.hasPointerCapture(id))thumb.releasePointerCapture(id);
    delete unit.dataset.held;
    delete unit.dataset.armed;
    unit.style.removeProperty("--spring-offset");
    const perform=()=>{
      if(action?.isConnected && !action.disabled && !action.closest("dialog:not([open]),[inert]"))action.click();
    };
    if(!allowMotion() || Math.abs(offset)<1){perform();return;}
    const translate=x=>"translateX("+x+"px)";
    const motion=thumb.animate([
      {transform:translate(offset)}, {transform:translate(-offset*.08),offset:.66}, {transform:translate(0)}
    ],{duration:205,easing:"cubic-bezier(.26,.64,.34,1)"});
    motion.id="spring-return";
    returning={unit,motion};
    motion.finished.then(()=>{
      if(returning?.motion!==motion)return;
      returning=null;perform();
    },()=>{if(returning?.motion===motion)returning=null;});
  }
  document.addEventListener("pointerdown",event=>{
    const thumb=event.target.closest(".spring-thumb");
    if(!thumb || event.button!==0 || !event.isPrimary || grip)return;
    const unit=thumb.closest(".spring-unit");
    if(returning?.unit===unit)return;
    const travel=(thumb.parentElement.clientWidth-thumb.offsetWidth)/2;
    if(travel<=0)return;
    grip={unit,thumb,travel,origin:event.clientX,y:event.clientY,offset:0,id:event.pointerId};
    unit.dataset.held="";
    thumb.setPointerCapture(event.pointerId);
    event.preventDefault();
  });
  document.addEventListener("pointermove",event=>{if(grip?.id===event.pointerId)position(event);});
  document.addEventListener("pointerup",event=>{
    if(grip?.id!==event.pointerId)return;
    position(event);release(true);
  });
  for(const name of ["pointercancel","lostpointercapture"])document.addEventListener(name,event=>{
    if(grip?.id===event.pointerId)release(false);
  });
  document.addEventListener("click",event=>{
    const button=event.target.closest(".spring-end");
    if(button && (grip?.unit===button.parentElement || returning?.unit===button.parentElement))event.stopImmediatePropagation();
  },true);
  document.addEventListener("keydown",event=>{
    if(event.key==="Escape" && (grip||returning)){
      event.preventDefault();
      if(grip)release(false);else returning.motion.cancel();
    }
    if(event.key==="Enter" && !event.isComposing && event.target.matches("#folder-name,#profile-name")){
      event.preventDefault();
      event.target.closest("dialog")?.querySelector('.spring-end[data-side="right"]:enabled')?.click();
    }
  });
  return pair;
}
