function createIpv4Dials(root,{html,read,range,commit}){
  const detent=Math.PI/24;
  let turn=null;

  function markup(){
    return read().map((part,i)=>{
      const {min,max}=range(i);
      return (i?'<span class="octet-point" aria-hidden="true">·</span>':"")+
        '<div class="octet-dial" data-octet="'+i+'"><span class="octet-rim" aria-hidden="true"></span>'+
        '<span class="octet-neighbor prev" aria-hidden="true"></span><input id="expert-part-'+i+'" role="spinbutton"'+
        ' aria-label="Часть IPv4 '+(i+1)+' из 4" aria-valuemin="'+min+'" aria-valuemax="'+max+'" aria-describedby="expert-ipv4-error"'+
        ' inputmode="numeric" autocomplete="off" data-expert-octet="'+i+'" value="'+html(part)+'">'+
        '<span class="octet-neighbor next" aria-hidden="true"></span></div>';
    }).join("");
  }
  function refresh(){
    const parts=read();
    for(const dial of root.querySelectorAll(".octet-dial")){
      const i=Number(dial.dataset.octet), part=parts[i], {min,max}=range(i), value=Number(part);
      const valid=/^(0|[1-9]\d*)$/.test(part) && value>=min && value<=max;
      const input=dial.querySelector("input");
      if(valid)input.setAttribute("aria-valuenow",String(value));else input.removeAttribute("aria-valuenow");
      dial.querySelector(".prev").textContent=valid&&value>min?String(value-1):"";
      dial.querySelector(".next").textContent=valid&&value<max?String(value+1):"";
      if(valid)dial.style.setProperty("--octet-angle",value*7.5+"deg");
    }
  }
  function adjust(i,step,edge){
    const parts=read(), {min,max}=range(i), n=parseInt(parts[i],10);
    const seed=Number.isNaN(n)?(step>0?min-1:max+1):n;
    const value=edge ?? Math.min(max,Math.max(min,seed+step));
    if(String(value)===parts[i])return;
    const dial=root.querySelector('[data-octet="'+i+'"]');
    if(Math.abs(value-n)<=2)dial.classList.add("detent");
    else dial.classList.remove("detent");
    parts[i]=String(value);
    commit(parts);
  }
  root.addEventListener("input",event=>{
    event.target.closest(".octet-dial")?.classList.remove("detent");
  });
  root.addEventListener("keydown",event=>{
    const dial=event.target.closest(".octet-dial");
    if(!dial || !["ArrowUp","ArrowDown","Home","End"].includes(event.key))return;
    event.preventDefault();
    const i=Number(dial.dataset.octet), {min,max}=range(i);
    adjust(i,(event.key==="ArrowUp"?1:-1)*(event.shiftKey?10:1),event.key==="Home"?min:event.key==="End"?max:undefined);
  });
  root.addEventListener("wheel",event=>{
    const dial=event.target.closest(".octet-dial");
    if(!dial || !dial.contains(document.activeElement) || event.ctrlKey || !event.deltaY)return;
    event.preventDefault();
    adjust(Number(dial.dataset.octet),event.deltaY<0?1:-1);
  },{passive:false});
  const angle=(event,grip)=>Math.atan2(event.clientY-grip.y,event.clientX-grip.x);
  root.addEventListener("pointerdown",event=>{
    const dial=event.target.closest(".octet-dial");
    if(!dial || event.button!==0 || turn)return;
    const input=dial.querySelector("input").getBoundingClientRect();
    if(event.clientX>=input.left && event.clientX<=input.right && event.clientY>=input.top && event.clientY<=input.bottom)return;
    const box=dial.getBoundingClientRect();
    turn={id:event.pointerId,i:Number(dial.dataset.octet),x:box.x+box.width/2,y:box.y+box.height/2,travel:0,moved:false};
    turn.angle=angle(event,turn);
    dial.setPointerCapture(event.pointerId);
    event.preventDefault();
  });
  root.addEventListener("pointermove",event=>{
    if(!turn || event.pointerId!==turn.id)return;
    const next=angle(event,turn);
    let delta=next-turn.angle;
    if(delta>Math.PI)delta-=2*Math.PI;
    if(delta<-Math.PI)delta+=2*Math.PI;
    turn.angle=next;turn.travel+=delta;
    const steps=Math.trunc(turn.travel/detent);
    if(steps){turn.moved=true;turn.travel-=steps*detent;adjust(turn.i,steps);}
  });
  root.addEventListener("pointerup",event=>{
    if(!turn || event.pointerId!==turn.id)return;
    if(!turn.moved)adjust(turn.i,event.clientY<turn.y?-1:1);
    turn=null;
  });
  root.addEventListener("lostpointercapture",event=>{
    if(turn?.id===event.pointerId && event.target.matches(".octet-dial"))turn=null;
  });
  return {markup,refresh};
}
