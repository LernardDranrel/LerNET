// The ordinary address input owns the value, validation and draft in both views.
function createIpv4Dials({html}){
  const preferences=new Map(), detent=Math.PI/24;
  const fitsWheels=value=>/^[\d.]*$/.test(value) && value.split(".").length<=4;
  const partsOf=value=>{
    const parts=fitsWheels(value)?value.split("."):[];
    return Array.from({length:4},(_,i)=>parts[i]??"");
  };
  const fieldFor=module=>module.querySelector(".address-line input");
  const octets=module=>[...module.querySelectorAll(".octet-dial input")];
  let turn=null;

  function editor(id,label,value,input,{scope=id,error=id+"-error",unicast=false}={}){
    const key=html(scope), entry=preferences.get(scope)??(fitsWheels(value)?"dials":"text");
    const wheels=partsOf(value).map((part,i)=>
      (i?'<span class="octet-point" aria-hidden="true">.</span>':"")+
      '<div class="octet-dial" data-octet="'+i+'"><i class="octet-rim" aria-hidden="true"></i>'+
      '<span class="octet-drum" aria-hidden="true"></span><span class="octet-neighbor prev" aria-hidden="true"></span>'+
      '<input id="'+id+'-part-'+i+'" role="spinbutton" aria-label="'+html(label)+' · октет '+(i+1)+' из 4" aria-valuemin="0" aria-valuemax="255" '+
      'aria-describedby="'+error+'" inputmode="numeric" autocomplete="off" spellcheck="false" value="'+html(part)+'">'+
      '<span class="octet-neighbor next" aria-hidden="true"></span></div>').join("");
    return '<div class="address-module" data-entry="'+entry+'" data-scope="'+key+'"'+(unicast?' data-unicast':'')+'>'+
      '<div class="ipv4-cells" role="group" aria-label="'+html(label)+' · четыре октета">'+wheels+'</div>'+
      '<div class="address-line">'+input+'</div><div class="address-tools"><span class="address-format" aria-hidden="true"></span>'+
      '<button type="button" class="address-mode"></button></div><small class="address-original" hidden></small></div>';
  }
  function sync(module){
    const field=fieldFor(module), value=field.value, raw=module.dataset.entry==="text", parts=partsOf(value);
    const inputs=octets(module);
    module.querySelector(".ipv4-cells").hidden=raw;
    module.querySelector(".address-line").hidden=!raw;
    const label=module.closest(".field")?.querySelector("label");
    if(label)label.htmlFor=raw?field.id:inputs[0].id;
    module.querySelector(".address-format").textContent=raw?"Строка":"IPv4";
    const toggle=module.querySelector(".address-mode");
    toggle.textContent=raw?"Колёсики IPv4":"Ввести строкой";
    const original=module.querySelector(".address-original");
    original.hidden=raw||fitsWheels(value);
    original.textContent=original.hidden?"":"Текущий адрес "+value+". Введите IPv4 для замены.";
    inputs.forEach((input,i)=>{
      const dial=input.parentElement, part=parts[i], n=Number(part);
      if(input.value!==part)input.value=part;
      const valid=/^(0|[1-9]\d{0,2})$/.test(part) && n<=255;
      if(valid)input.setAttribute("aria-valuenow",part);else input.removeAttribute("aria-valuenow");
      const reserved=i===0 && module.hasAttribute("data-unicast") && (n<1||n>223);
      input.setAttribute("aria-invalid",String(fitsWheels(value) && (!valid||reserved)));
      dial.querySelector(".prev").textContent=valid&&n>0?String(n-1):"";
      dial.querySelector(".next").textContent=valid&&n<255?String(n+1):"";
      if(valid)dial.style.setProperty("--octet-angle",n*7.5+"deg");
    });
  }
  const refresh=()=>document.querySelectorAll(".address-module").forEach(sync);
  function setMode(module,entry){
    module.dataset.entry=entry;
    preferences.set(module.dataset.scope,entry);
    sync(module);
  }
  function write(module,value){
    const field=fieldFor(module);
    field.value=value;
    field.dispatchEvent(new Event("input",{bubbles:true}));
    if(module.isConnected)sync(module);
  }
  function whole(module,text){
    const value=text.trim(), [ip,prefix]=value.split("/");
    // Network conditions consume the full CIDR in the ordinary field's input handler.
    const cidr=fieldFor(module).id==="x-ip" && prefix!==undefined && /^\d+$/.test(prefix) && value.split("/").length===2 && reviewModel.ipNumber(ip);
    if(!fitsWheels(value) && !(cidr&&fitsWheels(ip)))setMode(module,"text");
    write(module,value);
    if(module.isConnected && module.dataset.entry==="text")fieldFor(module).focus({preventScroll:true});
  }
  function adjust(dial,step,edge){
    const module=dial.closest(".address-module"), parts=partsOf(fieldFor(module).value);
    const i=Number(dial.dataset.octet), n=parseInt(parts[i],10);
    const start=Number.isNaN(n)?(step>0?-1:256):n;
    const value=edge??Math.max(0,Math.min(255,start+step));
    if(String(value)===parts[i])return;
    dial.classList.toggle("detent",Math.abs(value-n)<=2);
    parts[i]=String(value);
    write(module,parts.join("."));
  }
  document.addEventListener("click",event=>{
    const button=event.target.closest(".address-mode");
    if(!button)return;
    const module=button.closest(".address-module");
    const entry=module.dataset.entry==="text"?"dials":"text";
    setMode(module,entry);
    (entry==="text"?fieldFor(module):octets(module)[0]).focus({preventScroll:true});
  });
  document.addEventListener("input",event=>{
    const dial=event.target.closest(".octet-dial");
    if(!dial)return;
    const module=dial.closest(".address-module"), value=event.target.value;
    dial.classList.remove("detent");
    if(!/^\d*$/.test(value)){whole(module,value);return;}
    const parts=partsOf(fieldFor(module).value);
    parts[Number(dial.dataset.octet)]=value;
    write(module,parts.join("."));
  });
  document.addEventListener("paste",event=>{
    const dial=event.target.closest(".octet-dial"), text=event.clipboardData?.getData("text");
    if(!dial || !text || /^\d+$/.test(text))return;
    event.preventDefault();
    whole(dial.closest(".address-module"),text);
  });
  document.addEventListener("keydown",event=>{
    const dial=event.target.closest(".octet-dial");
    if(!dial || !["ArrowUp","ArrowDown","Home","End"].includes(event.key))return;
    event.preventDefault();
    adjust(dial,(event.key==="ArrowUp"?1:-1)*(event.shiftKey?10:1),event.key==="Home"?0:event.key==="End"?255:undefined);
  });
  document.addEventListener("wheel",event=>{
    const dial=event.target.closest(".octet-dial");
    if(!dial || !dial.contains(document.activeElement) || event.ctrlKey || !event.deltaY)return;
    event.preventDefault();
    adjust(dial,event.deltaY<0?1:-1);
  },{passive:false});
  const angle=(event,grip)=>Math.atan2(event.clientY-grip.y,event.clientX-grip.x);
  document.addEventListener("pointerdown",event=>{
    const dial=event.target.closest(".octet-dial");
    if(!dial || event.button!==0 || turn)return;
    const face=dial.querySelector("input").getBoundingClientRect();
    if(event.clientX>=face.left && event.clientX<=face.right && event.clientY>=face.top && event.clientY<=face.bottom)return;
    const box=dial.getBoundingClientRect();
    turn={id:event.pointerId,dial,x:box.x+box.width/2,y:box.y+box.height/2,travel:0,moved:false};
    turn.angle=angle(event,turn);
    dial.setPointerCapture(event.pointerId);
    event.preventDefault();
  });
  document.addEventListener("pointermove",event=>{
    if(!turn || event.pointerId!==turn.id)return;
    const next=angle(event,turn);
    let delta=next-turn.angle;
    if(delta>Math.PI)delta-=2*Math.PI;
    if(delta<-Math.PI)delta+=2*Math.PI;
    turn.angle=next;turn.travel+=delta;
    const steps=Math.trunc(turn.travel/detent);
    if(steps){turn.moved=true;turn.travel-=steps*detent;adjust(turn.dial,steps);}
  });
  document.addEventListener("pointerup",event=>{
    if(!turn || event.pointerId!==turn.id)return;
    if(!turn.moved)adjust(turn.dial,event.clientY<turn.y?-1:1);
    turn=null;
  });
  for(const name of ["pointercancel","lostpointercapture"])document.addEventListener(name,event=>{
    if(turn?.id===event.pointerId)turn=null;
  });
  return {editor,refresh};
}
