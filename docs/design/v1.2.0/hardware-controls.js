function createHardwareControls({html,allowMotion}){
  function selector(id,label,select){
    return '<div class="selector-module"><button type="button" class="selector-key" data-op="advance-selector" data-id="'+html(id)+
      '" aria-label="Следующее положение · '+html(label)+'"><i aria-hidden="true"></i></button>'+
      '<div class="selector-field"><span class="selector-value" aria-hidden="true"></span>'+select+'</div></div>';
  }
  function number(id,label,input){
    const key=(value,symbol,verb)=>'<button type="button" class="number-key" data-op="step-number" data-id="'+html(id)+'" data-step="'+value+
      '" aria-label="'+verb+' · '+html(label)+'">'+symbol+'</button>';
    return '<div class="number-module">'+input+'<span class="number-rocker">'+key(-1,"−","Уменьшить")+key(1,"+","Увеличить")+'</span></div>';
  }
  const detent=select=>-125+250*Math.max(0,select.selectedIndex)/Math.max(1,select.options.length-1);
  function sync(field){
    const module=field.closest?.(".selector-module,.number-module");
    if(!module)return;
    if(field.matches("select")){
      module.style.setProperty("--detent",detent(field)+"deg");
      module.querySelector(".selector-value").textContent=field.selectedOptions[0]?.label||"";
      module.querySelector(".selector-key").disabled=field.disabled||Array.from(field.options).filter(option=>!option.disabled).length<2;
    }else if(field.matches('input[type="number"]')){
      const value=field.valueAsNumber;
      for(const button of module.querySelectorAll(".number-key")){
        const increasing=button.dataset.step==="1", bound=increasing?field.max:field.min;
        const atLimit=bound!=="" && Number.isFinite(value) && (increasing?value>=Number(bound):value<=Number(bound));
        button.disabled=field.disabled||atLimit;
      }
    }
  }
  function refresh(){
    document.querySelectorAll(".selector-module select,.number-module input").forEach(sync);
  }
  function advance(button){
    const field=document.getElementById(button.dataset.id);
    if(!field || field.disabled || field.options.length<2)return;
    const options=Array.from(field.options), next=options.slice(field.selectedIndex+1).concat(options.slice(0,field.selectedIndex)).find(x=>!x.disabled);
    if(!next)return;
    let from=detent(field);
    field.selectedIndex=options.indexOf(next);
    const id=field.id;
    field.dispatchEvent(new Event("change",{bubbles:true}));
    const updated=document.getElementById(id);
    if(!updated)return;
    const key=updated.closest(".selector-module").querySelector(".selector-key"), end=detent(updated);
    sync(updated);
    key.focus({preventScroll:true});
    if(allowMotion()){
      if(from-end>180)from-=360;
      key.firstElementChild.animate([{transform:"rotate("+from+"deg)"},{transform:"rotate("+end+"deg)"}],
        {duration:180,easing:"cubic-bezier(.15,.83,.3,1)"});
    }
  }
  function step(button){
    const field=document.getElementById(button.dataset.id);
    if(!field || field.disabled || field.type!=="number")return;
    field.stepUp(Number(button.dataset.step));
    field.dispatchEvent(new Event("input",{bubbles:true}));
  }
  for(const name of ["input","change"])document.addEventListener(name,event=>sync(event.target));
  return {selector,number,refresh,sync,advance,step};
}
