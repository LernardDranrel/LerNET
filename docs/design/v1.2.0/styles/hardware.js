// The canvas is the face of an actual button or switch. State and input live in the enclosing control.
function paintHardware(canvas,theme,frame) {
  const {width:w,height:h}=canvas.getBoundingClientRect();
  if(!w || !h)return;
  const dpr=Math.min(devicePixelRatio||1,2),width=Math.round(w*dpr),height=Math.round(h*dpr);
  if(canvas.width!==width || canvas.height!==height){canvas.width=width;canvas.height=height;}
  const g=canvas.getContext("2d"),isLever=frame.kind==="lever";
  const W=isLever?158:224,H=isLever?170:204,s=Math.min(w/W,h/H);
  g.setTransform(dpr,0,0,dpr,0,0);g.clearRect(0,0,w,h);g.translate((w-W*s)/2,(h-H*s)/2);g.scale(s,s);
  const [base,mid,edge]=theme.metal;
  const state=frame.color,accent=theme.colors[1],finish=theme.finish;
  const depth=frame.depth||0,lit=frame.lit,phase=frame.phase;
  const pi=Math.PI,tau=2*pi;
  const alpha=(hex,n)=>hex+Math.round(255*Math.max(0,Math.min(n,1))).toString(16).padStart(2,"0");
  function stops(gradient,palette){palette.forEach(([at,color])=>gradient.addColorStop(at,color));return gradient;}
  const vertical=(y,h,palette)=>stops(g.createLinearGradient(0,y,0,y+h),palette);
  const horizontal=(x,w,palette)=>stops(g.createLinearGradient(x,0,x+w,0),palette);
  function glow(x,y,r,color,strength){
    const fill=stops(g.createRadialGradient(x,y,0,x,y,r),[[0,alpha(color,strength)],[.55,alpha(color,strength*.46)],[1,alpha(color,0)]]);
    disc(x,y,r,fill);
  }
  function disc(x,y,r,fill){g.beginPath();g.arc(x,y,r,0,tau);g.fillStyle=fill;g.fill();}
  function arc(x,y,r,a,b,color,width=1){g.beginPath();g.arc(x,y,r,a,b);g.lineWidth=width;g.lineCap="round";g.strokeStyle=color;g.stroke();}
  const ring=(x,y,r,color,width=1)=>arc(x,y,r,0,tau,color,width);
  function rect(x,y,w,h,r,fill,border){
    g.beginPath();g.roundRect(x,y,w,h,r);g.fillStyle=fill;g.fill();if(border){g.strokeStyle=border;g.lineWidth=.85;g.stroke();}
  }
  function line(x,y,xx,yy,color,width=1){g.beginPath();g.moveTo(x,y);g.lineTo(xx,yy);g.lineCap="round";g.lineWidth=width;g.strokeStyle=color;g.stroke();}
  function shade(x,y,r,tint,top=.75){
    return stops(g.createRadialGradient(x-r*.28,y-r*.56,r*.02,x,y+r*.18,r*1.14),
      [[0,alpha(tint,top)],[.36,mid],[.76,base],[1,"#070b13"]]);
  }
  function screw(x,y,k){
    disc(x,y+1,4.4,"#080c11");disc(x,y,3.8,vertical(y-4,8,[[0,edge],[.5,mid],[1,base]]));
    ring(x,y,3.4,alpha(edge,.35),.55);
    g.save();g.translate(x,y);g.rotate(k*.82-.45);line(-1.9,0,1.9,0,"#151c25",1.3);line(-1.6,.65,1.5,.65,alpha(edge,.55),.55);g.restore();
  }
  function grooves(x,y,r,a,b,count,width=.75){
    for(let i=0;i<count;i++){
      const theta=(i/count)*tau+(a||0);
      line(x+Math.cos(theta)*(r-b),y+Math.sin(theta)*(r-b),x+Math.cos(theta)*r,y+Math.sin(theta)*r,alpha(i%3===0?edge:"#050810",i%3===0?.73:.62),width);
    }
  }
  function brushed(x,y,r){
    g.save();g.beginPath();g.arc(x,y,r,0,tau);g.clip();
    for(let k=0;k<110;k++){
      const y0=y-r+k*(r*2/110),brightness=.036+(Math.sin(k*57.941)+1)*.025;
      line(x-r,y0,x+r,y0+1.6,alpha(k%2===0?"#f1f8ff":"#10121b",brightness),.56);
    }
    g.restore();
  }
  function lamp(cx,cy){
    disc(cx,cy+1,9.3,"#090d14");ring(cx,cy,8.5,alpha(edge,.75),.9);
    if(lit)glow(cx,cy,20,state,finish==="light"?.64:.42);
    const glass=stops(g.createRadialGradient(cx-2,cy-3,.6,cx,cy,7.8),[[0,alpha(lit?"#f1fff8":edge,lit?.98:.45)],[.3,lit?state:mid],[1,alpha(state,lit?.48:.29)]]);
    if(finish==="light"){
      rect(cx-14,cy-3.5,28,7,3.5,lit?state:"#596479",alpha(edge,.8));
      line(cx-9,cy-1.6,cx+9,cy-1.6,alpha("#f2ffff",lit?.75:.18),.7);
    }else{
      disc(cx,cy,5.9,glass);disc(cx-1.9,cy-2.25,1.3,alpha("#f6ffff",lit?.85:.19));
    }
  }
  function power(){
    const cx=112,cy=96,metal=finish==="copper"?"#c59167":edge;
    const r=finish==="collar"?79:74;
    if(lit)glow(cx,cy+2,100,state,finish==="light"?.17:finish==="flush"?.07:.15);
    g.save();g.shadowColor="#000b";g.shadowBlur=finish==="flush"?3:17;g.shadowOffsetY=finish==="flush"?1:8;
    if(finish==="graphite")rect(cx-82,cy-80,164,162,28,"#111217",alpha(edge,.34));else disc(cx,cy+4,r+4,"#070a12");
    g.restore();
    if(finish==="graphite")[[cx-62,cy-61],[cx+62,cy-61],[cx-62,cy+62],[cx+62,cy+62]].forEach(([x,y],i)=>screw(x,y,i));
    disc(cx,cy,r+2,vertical(cy-r,r*2,[[0,alpha(metal,.8)],[.15,mid],[.56,"#080c14"],[.88,mid],[1,alpha(metal,.36)]]));
    disc(cx,cy,r-1,vertical(cy-r,r*2,[[0,base],[.32,mid],[.59,base],[1,"#070b12"]]));
    ring(cx,cy,r-3,alpha(metal,finish==="brushed"?.8:.46),.9);
    arc(cx,cy,r-4,pi*1.15,pi*1.83,alpha(metal,.62),.8);
    if(theme.machined)grooves(cx,cy,r-2,.01,3.8,120);
    else if(finish==="knurl" || finish==="copper")grooves(cx,cy,r-2,.01,8,finish==="knurl"?106:48);
    if(finish==="brushed"){
      for(let j=0;j<7;j++)ring(cx,cy,r-3-j*.9,alpha(j%2?edge:"#091120",.32),.58);
    }
    if(finish==="collar"){
      ring(cx,cy,r-5,alpha(edge,.7),1.2);ring(cx,cy,r-8,alpha(base,.9),2.1);ring(cx,cy,r-11,alpha(edge,.4),1.3);
    }
    const signalR=r-(finish==="flush"?4:finish==="collar"?13:9);
    const ambient=alpha(state,lit?.76:.36);
    if(finish==="segments"){
      for(let i=0;i<4;i++){const a=i*pi/2+.11;arc(cx,cy,signalR,a,a+pi/2-.22,alpha(state,lit?.95:.42),3);arc(cx,cy,signalR-3,a,a+pi/2-.22,alpha(state,.18));}
    } else if(finish==="light"){
      ring(cx,cy,signalR,"#080c18",8);
      ring(cx,cy,signalR,alpha(state,lit?.28:.10),7);
      ring(cx,cy,signalR,alpha(state,lit?.92:.44),3.2);
      arc(cx,cy,signalR+.55,pi*1.194,pi*1.828,alpha("#cfdafa",lit?.73:.32),1);
    } else if(finish==="graphite"){
      ring(cx,cy,signalR,alpha(edge,.24));arc(cx,cy,signalR,pi*1.40,pi*1.60,ambient,3.5);
    } else if(finish==="flush"){
      ring(cx,cy,signalR,alpha(edge,.3));arc(cx,cy,signalR,pi*1.15,pi*1.85,ambient,1.7);
    } else if(finish==="copper"){
      ring(cx,cy,signalR,alpha(metal,.65),1.6);ring(cx,cy,signalR-3,ambient,1.1);
    }else{
      ring(cx,cy,signalR,ambient,finish==="stock"?2.3:1.75);
      if(finish==="stock" || finish==="enamel")ring(cx,cy,signalR+4,alpha(state,lit?.17:.09),.8);
    }
    if(finish==="light" && frame.lightSweep!==null){
      const progress=frame.lightSweep, easing=progress*progress*(3-2*progress);
      const a=(-127+328*easing)*pi/180;
      arc(cx,cy,r+4,a,a+pi/4,alpha(state,.91),1.8);
    }else if(finish!=="light" && (phase==="starting" || phase==="stopping")){
      const a=frame.progress-.55*pi;
      arc(cx,cy,r+4,a,a+pi*.43,alpha(state,.88),2);
    }
    const faceR=r-(finish==="collar"?19:finish==="flush"?8:finish==="knurl"?15:13);
    const fY=cy+depth*4.0,face=faceR-depth*1.65;
    if(depth<.99){g.save();g.shadowColor="#000c";g.shadowBlur=5-depth*3;g.shadowOffsetY=4-depth*3;disc(cx,fY,face,"#0d1016");g.restore();}
    const top=finish==="stock"?state:finish==="copper"?"#8b6156":edge;
    const faceFinish=theme.machined?vertical(fY-face,face*2,[[0,"#657472"],[.25,"#515f60"],[.8,"#303d41"],[1,"#273438"]]):
      shade(cx,fY,face,top,finish==="brushed"?.94:finish==="flush"?.44:finish==="stock"?.30:.68);
    disc(cx,fY,face,faceFinish);
    if(theme.machined){
      for(let radius=face-2;radius>2;radius-=2.2)ring(cx,fY,radius,alpha(edge,.075),.6);
    }
    if(finish==="brushed" || finish==="copper" || finish==="collar")brushed(cx,fY,face-.3);
    if(finish==="enamel" || finish==="light" && !theme.machined){
      const sheen=stops(g.createRadialGradient(cx-17,fY-face*.52,0,cx-17,fY-face*.5,face*.83),
        [[0,alpha("#edf9ff",finish==="enamel"?.32:.19)],[1,alpha("#edf9ff",0)]]);
      g.save();g.beginPath();g.arc(cx,fY,face,0,tau);g.clip();disc(cx,fY-face*.7,face,sheen);g.restore();
    }
    ring(cx,fY,face,alpha(metal,.6-depth*.25),.8);
    arc(cx,fY,face-2,pi*1.16,pi*1.84,alpha("#d9e8ff",.17-depth*.1),.7);
    if(finish==="flush")ring(cx,fY,face-3,alpha("#070e12",.52),1.35);
    const ink=finish==="graphite" && !lit?accent:state;
    if(lit)glow(cx,fY,36,ink,finish==="light"?.38:.23);
    arc(cx,fY+5,20,pi*1.79,pi*3.21,alpha("#030710",.85),5.2);
    line(cx,fY-23,cx,fY+4,alpha("#030710",.85),5.3);
    arc(cx,fY+4,20,pi*1.79,pi*3.21,ink,3.7);
    line(cx,fY-24,cx,fY+3,ink,3.9);
    if(frame.focus)ring(cx,cy,r+8,alpha(accent,.91),1.2);
  }
  function lever(){
    const panels=finish==="flush"?[8,6,142,150]:[13,5,132,153], [x,y,w,h]=panels;
    const brass=finish==="brushed"?"#b0c2d3":"#f5c29a";
    const pin=finish==="copper"?"#e5a078":finish==="brushed"?"#a8b7cc":"#cf966c";
    const pinBase=finish==="brushed"?"#576574":"#776050";
    g.save();g.shadowColor="#0009";g.shadowBlur=9;g.shadowOffsetY=4;
    rect(x,y,w,h,finish==="graphite"?8:13,"#0a1119");
    g.restore();
    rect(x,y,w,h,finish==="graphite"?8:13,vertical(y,h,[[0,mid],[.45,base],[.86,base],[1,mid]]),alpha(edge,.7));
    rect(x+4,y+4,w-8,h-8,9,vertical(y,h,[[0,base],[.5,"#0a1018"],[1,base]]),alpha(edge,.2));
    [[x+11,y+12],[x+w-11,y+12],[x+11,y+h-12],[x+w-11,y+h-12]].forEach(([sx,sy],i)=>screw(sx,sy,i));
    lamp(79,24);
    const upper=59,lower=119,ax=79;
    for(const rail of [29,129]){
      rect(rail-2.3,56,4.6,75,1.7,"#080e15",alpha(edge,.3));line(rail-3,54,rail+3,54,alpha(edge,.64),.8);line(rail-3,132,rail+3,132,alpha(edge,.64),.8);
      if(finish==="segments" || finish==="collar"){for(let j=0;j<5;j++)line(rail+(rail<ax?-8:5),60+j*15,rail+(rail<ax?-5:8),60+j*15,alpha(state,.62),.75);}
    }
    const travel=lower-upper,current=lower-travel*frame.position+depth*1.35;
    for(const contact of [51,79,107]){
      const rod=horizontal(contact-4,8,[[0,pinBase],[.23,pin],[.47,brass],[.67,pin],[1,pinBase]]);
      rect(contact-7,48,14,24,2.4,"#080e15");
      rect(contact-4,50,8,18,1.7,rod,alpha(brass,.44));
      rect(contact-7,133,14,7,1.8,pinBase);
      rect(contact-4,Math.min(current,136),8,136-Math.min(current,136),2,rod);
      line(contact-1.7,current+2,contact-1.7,133,alpha(brass,.77),.8);
      disc(contact,136,3.2,brass);disc(contact,136,1.4,pinBase);
    }
    const broad=finish==="collar"||finish==="graphite"||finish==="brushed"?87:79;
    const hx=ax-broad/2,hy=current-15,handleH=finish==="collar"?32:finish==="flush"?25:29;
    g.save();g.shadowColor="#02050ccb";g.shadowBlur=5-depth*3;g.shadowOffsetY=4-depth*2;
    rect(hx,hy+1,broad,handleH+3,7,"#0a1019");g.restore();
    const grip=vertical(hy,handleH,[[0,alpha(edge,.94)],[.15,mid],[.60,base],[.82,base],[1,mid]]);
    rect(hx,hy,broad,handleH,finish==="flush"?4:7,grip,alpha(edge,.91));
    line(hx+5,hy+2,hx+broad-5,hy+2,alpha("#e2ecfe",finish==="enamel"?.62:.35),.8);
    const ribs=finish==="knurl"?13:finish==="graphite"?9:finish==="brushed"?11:5;
    for(let i=0;i<ribs;i++){
      const dx=ax+(i-(ribs-1)/2)*(finish==="knurl"?4:5);
      line(dx,hy+8,dx,hy+handleH-7,alpha("#040711",.56),finish==="knurl"?1.5:1);
      line(dx+1,hy+8,dx+1,hy+handleH-7,alpha(edge,finish==="knurl"?.65:.33),.65);
    }
    if(finish==="enamel" || finish==="light")line(hx+8,hy+handleH-4,hx+broad-8,hy+handleH-4,alpha(state,lit?.53:.25),1.2);
    if(frame.focus)rect(x-2,y-2,w+4,h+4,13,"#00000000",accent);
  }
  if(isLever)lever();else power();
}
