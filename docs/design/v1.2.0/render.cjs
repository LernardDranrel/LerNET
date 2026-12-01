// Export the local prototype in its normal viewport, including the continuations of scrollable screens.
const fs = require("node:fs");
const path = require("node:path");
const os = require("node:os");
const vm = require("node:vm");
const assert = require("node:assert/strict");
const { pathToFileURL } = require("node:url");
let playwright;
try {
  playwright = require("playwright");
} catch {
  playwright = require(path.join(os.homedir(),".cache/codex-runtimes/codex-primary-runtime/dependencies/node/node_modules/playwright"));
}
const map = vm.runInNewContext(fs.readFileSync(path.join(__dirname,"map.js"),"utf8")+";designMap");
const content = vm.runInNewContext(fs.readFileSync(path.join(__dirname,"screen-content.js"),"utf8")+";screenContent");
const entryPoint = pathToFileURL(path.join(__dirname,"index.html")).href;
const output = path.resolve(process.argv[2] || path.join(__dirname,"renders","raw"));
const actionsOnly=process.argv.includes("--actions-only");
const dimensions = {windows:{width:1280,height:840},android:{width:390,height:844}};
const platforms = Object.keys(dimensions);
const failures = [], http = [];
const shortcut = (platform,id,state="ready") => "index.html?platform="+platform+"#"+id+(state==="ready"?"":"?state="+state);
const shot = (file) => path.join(output,file+".png");
const filenames = new Set();

async function open(page,platform,id,state="ready") {
  const destination=entryPoint+shortcut(platform,id,state).slice("index.html".length);
  if(page.url()===destination)await page.reload();
  else await page.goto(destination);
  await page.waitForFunction(([id,state])=>document.body.dataset.screen===id && document.body.dataset.variant===state,[id,state]);
}
async function still(page,name,options={}) {
  assert.ok(!filenames.has(name),name);
  filenames.add(name);
  const file=shot(name);
  fs.mkdirSync(path.dirname(file),{recursive:true});
  await page.screenshot({path:file,animations:"disabled",caret:"hide",...options});
  return "images/"+name+".webp";
}
async function settled(page) {
  await page.evaluate(()=>new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve))));
}
async function controls(page) {
  return page.evaluate(()=>{
    const dialog=document.querySelector("dialog[open]");
    const roots=dialog?[dialog]:[...document.querySelectorAll(".workspace,#inspector,#library-pane,#work-tabs")].filter(el=>!el.inert);
    const nodes=roots.flatMap(root=>Array.from(root.querySelectorAll("button,input,select,textarea,summary")))
      .filter(el=>el.getClientRects().length && getComputedStyle(el).visibility==="visible");
    const read=el=>el.matches('.patch-jack[data-id^="profile/lab-"],.patch-jack[data-id^="folder/lab-"]')?"Гнездо выхода из библиотеки":el.labels?.[0]?.innerText || el.getAttribute("aria-label") || el.getAttribute("title") ||
      el.getAttribute("placeholder") || el.innerText;
    return [...new Set(nodes.map(read).map(x=>x?.trim().replace(/\s+/g," ")).filter(Boolean))].sort();
  });
}
async function scrollPage(page,index) {
  return page.evaluate((index)=>{
    const dialog=document.querySelector("dialog[open]");
    const pane=document.body.dataset.pane;
    const targets=pane==="right"?"#inspector":pane==="left"?"#shelf-body":".primary,#inspector";
    const scrollers=dialog?[dialog]:[...document.querySelectorAll(targets)]
      .filter(el=>el.clientHeight && getComputedStyle(el).visibility==="visible");
    let remaining=false, changed=false;
    for(const node of scrollers){
      const max=node.scrollHeight-node.clientHeight;
      const step=Math.max(100,Math.floor(node.clientHeight*.78));
      const before=node.scrollTop;
      node.scrollTop=Math.min(index*step,max);
      changed||=Math.abs(node.scrollTop-before)>8;
      remaining||=max-node.scrollTop>8;
    }
    return {changed,remaining};
  },index);
}
async function captureScroll(page,key,title="Экран") {
  await scrollPage(page,0);await settled(page);
  const list=[{image:await still(page,key),label:title}];
  for(let i=1;i<15;i++){
    const motion=await scrollPage(page,i);
    if(motion.changed){
      await settled(page);
      list.push({image:await still(page,key+"-scroll-"+i),label:"Продолжение "+i});
    }
    if(!motion.remaining){
      const tables=await page.locator(".table-scroll:visible").all();
      for(const [index,table] of tables.entries()){
        const range=await table.evaluate(el=>({width:el.clientWidth,max:el.scrollWidth-el.clientWidth}));
        if(range.max<=8)continue;
        await table.scrollIntoViewIfNeeded();
        const pages=Math.ceil(range.max/(range.width*.8));
        for(let segment=1;segment<=pages;segment++){
          await table.evaluate((el,left)=>{el.scrollLeft=left;},Math.min(range.max,segment*range.width*.8));
          await settled(page);
          list.push({image:await still(page,key+"-table-"+index+"-"+segment),label:"Таблица · продолжение "+segment});
        }
      }
      return list;
    }
  }
  throw Error("Scroll capture did not reach the bottom of "+key);
}
async function focus(page,selector) {
  const target=page.locator(selector).first();
  await target.scrollIntoViewIfNeeded();
  await page.keyboard.press("Tab");
  await target.focus();
}
function catalogItem(platform,screen,{id,title,type,frames,controls,href,state}={}) {
  return {id:id||screen.id,title:title||screen.title,group:map.groups[map.root(screen.id)],type:type||screen.type,
    parent:map.byId[screen.parent]?.title||"", description:screen.purpose,platform,variants:frames,
    controls:[...new Set(controls||[])].sort(),href:href||shortcut(platform,screen.id,state),source:"design"};
}
async function conditionalFields(page,platform,screen,frames,names) {
  const fields=content[screen.id]?.fields||[];
  const conditions=new Map();
  for(const field of fields){
    if(!field.when || field.platform && field.platform!==platform)continue;
    const [driver,expected]=field.when;
    const reference=fields.find(field=>field.id===driver);
    for(const value of (Array.isArray(expected)?expected:[expected])){
      if(reference && reference.value!==value)
        conditions.set(driver+"="+value,{reference,value});
    }
  }
  let alternate=0;
  for(const {reference,value} of conditions.values()){
    await open(page,platform,screen.id);
    const source=page.locator("#x-"+reference.id);
    if(!await source.isVisible())continue;
    if(reference.type==="checkbox")await source.setChecked(value);
    else {
      if(!await source.locator("option").filter({hasText:value}).count())continue;
      await source.selectOption({label:value});
    }
    const id="fields-"+(++alternate), key=platform+"/"+screen.id+"/"+id;
    const label=reference.label+" · "+(typeof value==="boolean"?(value?"вкл.":"выкл."):value);
    names.push(...await controls(page));
    frames.push({id,label,frames:await captureScroll(page,key),href:shortcut(platform,screen.id)});
  }
}
async function visualCases(page,platform) {
  const items=[];
  for(const screen of map.screens){
    const frames=[], names=[];
    for(const state of screen.variants){
      await open(page,platform,screen.id,state);
      names.push(...await controls(page));
      const key=[platform,screen.id,state].join("/");
      const captured=await captureScroll(page,key);
      if(state==="ready"){
        const context=page.locator('#primary-content .context-actions > summary, #dialog-body .context-actions > summary').first();
        if(await context.isVisible() && await context.evaluate(el=>!el.closest('[inert]'))){
          await context.click();
          names.push(...await controls(page));
          captured.push(...await captureScroll(page,key+"-context","Действия по контексту"));
          await context.click();
        }
      }
      if(platform==="android" && state==="ready"){
        const detail=page.locator('.compact-context [data-op="view-context"]');
        if(await detail.isVisible()){
          await detail.click();
          names.push(...await controls(page));
          captured.push(...await captureScroll(page,key+"-inspector","Панель сведений"));
        }
      }
      frames.push({id:state,label:map.states[state],frames:captured,href:shortcut(platform,screen.id,state)});
    }
    await conditionalFields(page,platform,screen,frames,names);
    items.push(catalogItem(platform,screen,{frames,controls:names}));
  }
  return items;
}
async function gesture(page,platform,source,destination,onHold,onStep) {
  const sweep=async move=>{
    for(let i=1;i<=8;i++){
      const progress=i/8;
      await move({x:source.x+(destination.x-source.x)*progress,y:source.y+(destination.y-source.y)*progress});
      if(onStep)await onStep();
    }
  };
  if(platform==="windows"){
    await page.mouse.move(source.x,source.y);
    await page.mouse.down();
    if(onStep)await sweep(({x,y})=>page.mouse.move(x,y));else await page.mouse.move(destination.x,destination.y,{steps:10});
    await onHold();
    await page.mouse.up();
    return;
  }
  const touch=await page.context().newCDPSession(page);
  const emit=(type,point)=>touch.send("Input.dispatchTouchEvent",{type,touchPoints:point?[{...point,id:1}]:[]});
  try{
    await emit("touchStart",source);
    await page.waitForTimeout(360);
    await sweep(point=>emit("touchMove",point));
    await onHold();
    await emit("touchEnd");
  }finally{await touch.detach();}
}
async function point(page,selector) {
  const node=page.locator(selector);
  await node.scrollIntoViewIfNeeded();
  const box=await node.boundingBox();
  assert.ok(box,selector);
  return {x:box.x+box.width/2,y:box.y+box.height/2};
}
function paddedClip(page,box,{inline,top,bottom}){
  const viewport=page.viewportSize();
  const x=Math.max(0,Math.floor(box.x-inline)), y=Math.max(0,Math.floor(box.y-top));
  return {x,y,width:Math.min(viewport.width,Math.ceil(box.x+box.width+inline))-x,
    height:Math.min(viewport.height,Math.ceil(box.y+box.height+bottom))-y};
}
async function motionFrames(page,key,clip,duration,seek,poster,holdMs=1050){
  await seek(duration*poster);
  const image=await still(page,key,{clip,animations:"allow"});
  const animationKey=key+"-motion", folder=path.join(output,animationKey), intervalMs=32;
  fs.mkdirSync(folder,{recursive:true});
  const count=Math.ceil(duration/intervalMs)+1;
  for(let i=0;i<count;i++){
    await seek(Math.min(i*intervalMs,duration-.1));
    await page.screenshot({path:path.join(folder,String(i).padStart(3,"0")+".png"),clip,animations:"allow",caret:"hide"});
  }
  return {image,animation:{image:"images/"+animationKey+".webp",intervalMs,holdMs}};
}
async function recordCassette(page,key,mode){
  const dock=page.locator('.source-dock[data-exchange="'+mode+'"]');
  const duration=await dock.evaluate(el=>{
    const animations=el.getAnimations({subtree:true}).filter(animation=>animation.id.startsWith("cassette-"));
    for(const animation of animations)animation.pause();
    return animations[0]?.effect.getTiming().duration;
  });
  assert.ok(duration>=600);
  assert.equal(await dock.locator(".departing").count(),mode==="replace"?1:0);
  const readout=page.locator(".session-readout");
  await readout.evaluate(el=>{el.style.visibility="hidden";});
  const clip=paddedClip(page,await dock.boundingBox(),{inline:46,top:43,bottom:13});
  const seek=time=>dock.evaluate((el,time)=>{
    for(const animation of el.getAnimations({subtree:true}))if(animation.id.startsWith("cassette-"))animation.currentTime=time;
  },time);
  const glass=dock.locator(":scope > .source-display");
  assert.equal(await dock.locator(".source-display").count(),1);
  const fixedBox=await glass.boundingBox();
  for(const fraction of [0,.51,.98]){
    await seek(duration*fraction);
    assert.deepEqual(await glass.boundingBox(),fixedBox);
    assert.equal(await glass.evaluate(el=>getComputedStyle(el).opacity),"1");
    const digits=await glass.locator(".display-field").evaluateAll(fields=>fields.map(field=>Number(getComputedStyle(field).opacity)));
    assert.ok(digits.every(opacity=>fraction<.9?opacity===0:opacity>0));
  }
  await seek(duration*.24);
  const angles=await dock.locator(".slot-lock>i").evaluateAll(locks=>locks.map(lock=>getComputedStyle(lock).transform));
  assert.ok(angles.length===2 && angles.every(angle=>angle!=="none" && angle!=="matrix(1, 0, 0, 1, 0, 0)"));
  if(mode==="replace"){
    await seek(duration*.51);
    for(const cassette of await dock.locator(".cartridge").all())assert.equal(await cassette.evaluate(el=>getComputedStyle(el).opacity),"0");
  }
  const result=await motionFrames(page,key,clip,duration,seek,.98);
  await dock.evaluate(el=>el.getAnimations({subtree:true}).filter(animation=>animation.id.startsWith("cassette-")).forEach(animation=>animation.finish()));
  await page.locator('.source-dock:not([data-exchange])').waitFor();
  await readout.evaluate(el=>{el.style.removeProperty("visibility");});
  return result;
}
async function recordReel(page,key){
  const reel=page.locator('.cartridge[data-running="true"] .cassette-reel');
  const duration=await reel.evaluate(node=>{
    const motion=node.getAnimations().find(animation=>animation.animationName==="spool");
    motion.pause();
    return motion.effect.getTiming().duration;
  });
  const seek=time=>reel.evaluate((node,time)=>{node.getAnimations().find(animation=>animation.animationName==="spool").currentTime=time;},time);
  await seek(0);
  const atRest=await reel.evaluate(node=>getComputedStyle(node).transform);
  await seek(duration*.3);
  assert.notEqual(await reel.evaluate(node=>getComputedStyle(node).transform),atRest);
  const clip=paddedClip(page,await page.locator(".source-dock").boundingBox(),{inline:10,top:7,bottom:12});
  return motionFrames(page,key,clip,duration,seek,.3,32);
}
async function recordSpring(page,key,platform){
  const thumb=page.locator(".spring-thumb"), start=await point(page,".spring-thumb");
  const travel=await thumb.evaluate(el=>(el.parentElement.clientWidth-el.offsetWidth)/2);
  const clip=paddedClip(page,await page.locator("dialog[open]").boundingBox(),{inline:7,top:7,bottom:9});
  const folder=path.join(output,key+"-motion"), intervalMs=32;
  fs.mkdirSync(folder,{recursive:true});
  let index=0, image;
  const frame=()=>page.screenshot({path:path.join(folder,String(index++).padStart(3,"0")+".png"),clip,animations:"allow",caret:"hide"});
  await frame();
  await gesture(page,platform,start,{x:start.x+travel*.65,y:start.y},async()=>{
    image=await still(page,key,{clip,animations:"allow"});
    await page.evaluate(()=>document.addEventListener("pointerup",()=>{
      const spring=document.querySelector(".spring-thumb").getAnimations().find(animation=>animation.id==="spring-return");
      spring.pause();spring.currentTime=0;
    },{once:true}));
  },frame);
  const duration=await thumb.evaluate(el=>el.getAnimations()[0].effect.getTiming().duration);
  for(let t=0;t<duration;t+=intervalMs){
    await thumb.evaluate((el,t)=>{el.getAnimations()[0].currentTime=t;},t);
    await frame();
  }
  await thumb.evaluate(el=>el.getAnimations()[0].finish());
  await frame();
  return {image,animation:{image:"images/"+key+"-motion.webp",intervalMs,holdMs:700}};
}
async function track(page,platform,screen,id,title,steps,options={}) {
  await open(page,platform,screen,options.state);
  const frames=[], names=[];
  const capture=async (label,motion)=>{
    names.push(...await controls(page));
    const key=platform+"/gestures/"+id+"-"+(frames.length+1);
    const crop=options.focus?paddedClip(page,await page.locator(options.focus).boundingBox(),{inline:14,top:8,bottom:9}):undefined;
    const visual=motion==="spring"?await recordSpring(page,key,platform):motion==="reel"?await recordReel(page,key):
      motion?await recordCassette(page,key,motion):{image:await still(page,key,{clip:crop})};
    const frame={label,...visual};
    if(id==="folder-symbols"){
      frame.libraryBounds=await page.locator("#library-pane").evaluate(rail=>{
        const panel=rail.getBoundingClientRect(), rows=rail.querySelector(".folder-list").getBoundingClientRect();
        const bottom=Math.min(rail.querySelector(".rail-body").getBoundingClientRect().bottom,rows.bottom+8);
        return [panel.left,panel.top,panel.right,bottom].map(value=>Math.round(value*devicePixelRatio));
      });
    }
    frames.push(frame);
  };
  await steps(capture);
  return catalogItem(platform,map.byId[screen],{
    id,title,type:"Действие",frames:[{id:"steps",label:"По шагам",frames}],controls:names,state:options.state
  });
}
async function interactions(page,platform) {
  const frames=[];
  const central=selector=>"#primary-content "+selector;
  const shelf=selector=>"#library-pane "+selector;
  async function add(screen,id,title,steps,options){frames.push(await track(page,platform,screen,id,title,steps,options));}
  await add("profile-actions","workbench","Кассета на сервисной панели",async capture=>{
    await capture("На этикетке имя, в окне прибора последний замер");
    await page.locator(".bench-label").click();
    await page.locator("#profile-name").waitFor();
    await capture("Нажатие на этикетку открывает переименование");
  });
  await add("conditions","logic-blocks","Сборка составного условия",async capture=>{
    await capture("Два домена в первом блоке, сеть во втором");
    await page.locator('[data-op="condition-block"][data-id="1"]').click();
    await capture("Второй блок раскрывает адрес и маску");
    await page.locator("#x-join").selectOption("Любой (ИЛИ)");
    await capture("ИЛИ между блоками меняет всё выражение");
  },{state:"compound"});
  await add("targets","socket-rack","Провод и длинная стойка выходов",async capture=>{
    const rack=page.locator(".patch-jacks");
    await capture("Источник закреплён рядом со стойкой");
    await rack.evaluate(el=>{el.scrollTop=el.scrollHeight;});
    await page.locator('.rack-index[data-edge="above"]').waitFor({state:"visible"});
    await capture("Указатель ведёт к подключённому гнезду выше окна");
    await page.locator("[data-rack-search]").fill("360");
    await page.locator('.patch-jack:visible').click();
    await capture("Найден последний выход и выбран в черновике");
    await page.locator("[data-rack-search]").fill("");
    await page.locator(".rack-index").click();
    await capture("Подключённое гнездо снова в окне");
  },{state:"targetScale"});
  await add("network","report-folder","Закладки отчёта и запись источника",async capture=>{
    await capture("Выводы по снимку");
    await page.locator("#tab-path").click();
    await capture("Сетевой путь с записями интерфейсов");
    await page.locator('[data-op="snapshot-row"][data-id="adapters@1"]').click();
    await capture("Источник выбранной записи");
  });
  await add("library","move-profile","Перетащить конфиг в другую папку",async capture=>{
    const source=await point(page,central('[data-library-grip="profile/reserve"]'));
    const target=await point(page,central('[data-library-drop="folder/personal"]'));
    await capture("Конфиг в папке «Работа»");
    await gesture(page,platform,source,target,async ()=>{
      await page.locator(central('[data-library-drop="folder/personal"].drop-target')).waitFor();
      await capture("Указана папка назначения");
    });
    const row=page.locator(central('[data-library-drop="profile/reserve"]'));
    assert.ok(await row.evaluate(el=>{
      let prev=el.previousElementSibling;
      while(prev && !prev.classList.contains("folder-row"))prev=prev.previousElementSibling;
      return prev?.dataset.libraryDrop==="folder/personal";
    }));
    await capture("Конфиг в папке «Личное»");
    await page.locator('[data-op="undo-library"]').click();
    await capture("Отмена перемещения");
  });
  await add("library","move-folder","Изменить порядок папок",async capture=>{
    const source=await point(page,central('[data-library-grip="folder/personal"]'));
    const target=await point(page,central('[data-library-drop="folder/work"]'));
    await capture("Порядок папок");
    await gesture(page,platform,source,target,async ()=>{
      await page.locator(central('[data-library-drop="folder/work"].drop-target')).waitFor();
      await capture("Выбрано место в списке");
    });
    assert.equal(await page.locator(central(".folder-row")).first().getAttribute("data-library-drop"),"folder/personal");
    await capture("Папка перемещена");
  });
  await add("folder","reserve-order","Изменить порядок конфигов в папке",async capture=>{
    const source=await point(page,central('[data-library-grip="profile/reserve"]'));
    const target=await point(page,central('[data-library-drop="profile/main"]'));
    await capture("Рабочий VPN первый");
    await gesture(page,platform,source,target,async ()=>{
      await page.locator(central('[data-library-drop="profile/main"].drop-target')).waitFor();
      await capture("Позиция перед рабочим VPN");
    });
    assert.equal(await page.locator(central(".profile-row")).first().getAttribute("data-library-drop"),"profile/reserve");
    await capture("Резерв перенесён на первое место");
  });
  await add("folder-form","folder-create","Ввести название папки",async capture=>{
    await focus(page,"#folder-name");await capture("Пустое поле в фокусе");
    await page.locator("#folder-name").fill("Личное");await capture("Имя уже занято");
    await page.locator("#folder-name").fill("Поездки");await capture("Новое имя готово");
    await page.locator('[data-op="folder-save"]').click();
    await page.locator("#primary-content").getByText("Поездки",{exact:false}).first().waitFor();
    await capture("Папка появилась в списке");
  },{state:"new"});
  await add("graph","rule-priority","Переставить правило в порядке проверки",async capture=>{
    const source=await point(page,'[data-grip="updates"]');
    const target=await point(page,'[data-rule="office"] .node');
    await capture("Порядок схемы");
    await gesture(page,platform,source,target,async ()=>{
      await page.locator('[data-rule="office"].drop-target').waitFor();
      await capture("Позиция подсвечена");
    });
    assert.equal(await page.locator("[data-rule]").first().getAttribute("data-rule"),"updates");
    await capture("Новый порядок в черновике");
    await page.locator('[data-op="discard"]').click();await capture("Возврат сохранённого порядка");
  });
  await add("graph-layout","layout-move","Перетащить узел схемы",async capture=>{
    const node=page.locator('[data-canvas-node="updates"]');
    const source=await point(page,'[data-canvas-node="updates"]');
    const prior=await node.getAttribute("style");
    await capture("Положение узла");
    await gesture(page,platform,source,{x:source.x-18,y:source.y-93},async ()=>{
      await page.locator(".canvas-node.moving").waitFor();
      await capture("Узел следует за указателем");
    });
    assert.notEqual(await node.getAttribute("style"),prior);await capture("Узел в новой позиции");
  });
  await add("expert","lever-travel","Рубильник Эксперта",async capture=>{
    const source=await point(page,'[data-mechanism="lever"]');
    await capture("Туннель выключен");
    await gesture(page,platform,source,{x:source.x,y:source.y-27},()=>capture("Промежуточный ход рукояти"));
    assert.equal(await page.locator('[data-mechanism="lever"]').getAttribute("aria-checked"),"false");
    await capture("Возврат при неполном ходе");
    await gesture(page,platform,source,{x:source.x,y:source.y-52},()=>capture("Рукоять доведена до упора"));
    await page.locator('body[data-variant="starting"]').waitFor();await capture("Команда запуска принята");
    await page.locator('body[data-variant="ready"]').waitFor();await capture("Туннель подтверждён");
  },{state:"disconnected"});
  await add("profile","power-press","Нажатие круглой кнопки",async capture=>{
    const source=await point(page,'[data-mechanism="power"]');
    await capture("Кнопка в покое");
    if(platform==="windows"){
      await page.mouse.move(source.x,source.y);await page.mouse.down();
      await capture("Кнопка нажата");await page.mouse.up();
    }else{
      await gesture(page,platform,source,source,()=>capture("Кнопка нажата"));
    }
    await page.locator('body[data-variant="starting"]').waitFor();await capture("Команда запуска принята");
  },{state:"disconnected"});
  await add("expert-dns","dns-edit","Переключить DNS и вставить IPv4",async capture=>{
    await capture("Сервер выбирается исходной сетью");
    await page.locator('[data-op="expert-dns-source"][data-id="custom"]').click();
    await focus(page,"#expert-part-0");
    await capture("Адрес по частям");
    await page.locator("#expert-part-0").fill("224.21.30.54");
    assert.match(await page.locator("#expert-ipv4-error").innerText(),/от 1 до 223/);
    await capture("Ошибка в первой части");
    await page.locator("#expert-part-0").fill("172");
    await capture("Предпросмотр действительного адреса");
  });
  await add("profile-edit","transport-tls","Управление транспортом, TLS и портом",async capture=>{
    await focus(page,"#x-port");await capture("Порт в фокусе");
    await page.locator("#x-port").fill("65536");await capture("Граница числа");
    await page.locator("#x-port").fill("443");
    await page.locator("#x-transport").selectOption("XHTTP");
    await focus(page,"#x-xhttpMode");await capture("Поля XHTTP");
    await page.locator("#x-tls").uncheck();await capture("Поля после выключения TLS");
  });
  await add("conditions","network-mask","Ввод сети и длины префикса",async capture=>{
    await page.locator("#x-kind").selectOption("IP-сеть");
    await focus(page,"#x-ip-part-0");await capture("Четыре октета и отдельная длина префикса");
    await page.locator('.address-mode').click();
    await page.locator("#x-ip").fill("2001:db8::/129");
    await focus(page,"#x-prefix");await capture("Предел IPv6-префикса");
    await page.locator("#x-ip").fill("192.0.2.0/24");
    await page.locator('.address-mode').click();await capture("Адрес и длина IPv4-префикса");
  });
  await add("expert","workspace-panes","Рабочая область Эксперта и боковые панели",async capture=>{
    const source=page.locator(shelf('[data-op="shelf-profile"][data-id="main"]'));
    const geometry=await page.evaluate(()=>{
      const bounds=selector=>document.querySelector(selector).getBoundingClientRect().toJSON();
      return {viewport:innerHeight,width:innerWidth,left:bounds("#library-pane"),right:bounds("#inspector"),
        top:bounds(".topbar"),main:bounds(".workspace"),bottom:bounds("#work-tabs")};
    });
    if(platform==="windows"){
      assert.equal(geometry.left.top,0);
      assert.equal(geometry.right.top,0);
      assert.equal(geometry.left.bottom,geometry.viewport);
      assert.equal(geometry.right.bottom,geometry.viewport);
      for(const strip of [geometry.top,geometry.bottom]){
        assert.ok(Math.abs(strip.left-geometry.left.right)<1);
        assert.ok(Math.abs(strip.right-geometry.right.left)<1);
      }
    }else{
      assert.equal(geometry.main.width,geometry.width);
      assert.equal(await page.locator("#toggle-library").getAttribute("aria-expanded"),"false");
      assert.equal(await page.locator("#toggle-inspector").getAttribute("aria-expanded"),"false");
    }
    await capture(platform==="windows"?"Пульт, библиотека и сведения":"Пульт и нижние разделы");
    if(platform==="android"){
      await gesture(page,platform,{x:20,y:112},{x:193,y:113},async()=>{});
      await page.locator('body[data-pane="left"]').waitFor();
      await capture("Библиотека открылась свайпом");
    }
    await page.locator(shelf('[data-op="shelf-filter"][data-id="used"]')).click();
    assert.equal(await page.locator(shelf(".profile-row")).count(),1);
    assert.match(await source.innerText(),/Активный выход/);
    await source.click();
    await page.locator("#inspector").getByText("Внутренние сайты",{exact:true}).waitFor();
    assert.equal(await page.locator("body").getAttribute("data-screen"),"expert");
    assert.equal(await page.locator("body").getAttribute("data-owner"),"expert");
    await capture("Правила выбранного конфига");
    if(platform==="windows"){
      await page.setViewportSize({width:1024,height:dimensions.windows.height});
      await page.locator('body[data-pane="right"]').waitFor();
      const before=await page.locator(".workspace").boundingBox();
      await capture("Узкое окно с выдвижными сведениями");
      await page.locator("#toggle-inspector").click();
      assert.equal((await page.locator(".workspace").boundingBox()).width,before.width);
      assert.equal((await page.locator("#library-pane").boundingBox()).y,0);
      await capture("Библиотека в узком окне");
      await page.setViewportSize(dimensions.windows);
    }else{
      await page.locator("#toggle-inspector").click();
      const width=dimensions.android.width;
      await gesture(page,platform,{x:width-20,y:112},{x:width-193,y:113},async()=>{});
      await page.locator('body[data-pane="right"]').waitFor();
      await capture("Сведения открылись свайпом справа");
    }
  });
  await add("profile","switch-from-library","Найти и переключить конфиг из библиотеки",async capture=>{
    if(platform==="android")await page.locator("#toggle-library").click();
    assert.match(await page.locator("#shelf-count").innerText(),/366/);
    await capture("Библиотека с сотнями конфигов");
    await page.locator("#shelf-search").fill("Лаборатория 017");
    const filtered=page.locator(shelf('[data-op="shelf-profile"]'));
    assert.equal(await filtered.count(),1);
    await capture("Поиск по названию");
    await filtered.click();
    await page.locator('dialog[open]').getByText("Лаборатория 017",{exact:true}).waitFor();
    await capture("Подтверждение переключения VPN");
    await page.locator('[data-op="confirm-profile"]').click();
    await page.locator('body[data-screen="profile"][data-variant="ready"]').waitFor();
    await page.locator(".config-key").getByText("Лаборатория 017",{exact:true}).waitFor();
    await capture("Настройка переключилась");
    await page.locator('[data-mode="expert"]').click();
    assert.equal(await page.locator("body").getAttribute("data-owner"),"vpn");
    if(platform==="android")await page.locator("#toggle-library").click();
    assert.equal(await page.locator("#shelf-search").inputValue(),"Лаборатория 017");
    await capture("Библиотека и поиск сохранились в Эксперте");
  },{state:"libraryScale"});
  await add("profile","shelf-drag","Перенос конфига в боковой библиотеке",async capture=>{
    if(platform==="android")await page.locator("#toggle-library").click();
    const source=await point(page,shelf('[data-library-grip="profile/reserve"]'));
    const target=await point(page,shelf('[data-library-drop="folder/personal"]'));
    await capture("Конфиг в рабочей папке");
    await gesture(page,platform,source,target,async ()=>{
      await page.locator(shelf('[data-library-drop="folder/personal"].drop-target')).waitFor();
      await capture("Папка подсвечена в левой панели");
    });
    assert.ok(await page.locator(shelf('[data-library-drop="profile/reserve"]')).evaluate(el=>{
      let prev=el.previousElementSibling;
      while(prev && !prev.classList.contains("folder-row"))prev=prev.previousElementSibling;
      return prev?.dataset.libraryDrop==="folder/personal";
    }));
    assert.equal(await page.locator("body").getAttribute("data-screen"),"profile");
    await capture("Конфиг на новом месте");
  });
  await add("profile","folder-symbols","Папки и конфиги в левой панели",async capture=>{
    if(platform==="android")await page.locator("#toggle-library").click();
    const work=page.locator(shelf('[data-op="folder-toggle"][data-id="work"]'));
    const personal=page.locator(shelf('[data-op="folder-toggle"][data-id="personal"]'));
    const mark=work.locator(".folder-glyph");
    const main=page.locator(shelf('[data-library-drop="profile/main"]'));
    assert.equal(await work.getAttribute("aria-expanded"),"true");
    assert.equal(await mark.getAttribute("aria-hidden"),"true");
    await personal.locator(".folder-glyph").click();
    assert.equal(await personal.getAttribute("aria-expanded"),"false");
    assert.ok(await main.locator(".config-glyph").isVisible());
    assert.ok(await page.locator(shelf('[data-library-drop="folder/team"] .globe-glyph')).isVisible());
    const openShape=await mark.evaluate(el=>getComputedStyle(el,"::after").transform);
    await capture("Открытая папка, закрытая папка и конфиги");
    await mark.click();
    assert.equal(await work.getAttribute("aria-expanded"),"false");
    assert.equal(await main.count(),0);
    assert.notEqual(await mark.evaluate(el=>getComputedStyle(el,"::after").transform),openShape);
    await capture("Рабочая папка закрыта");
    await mark.click();
    assert.equal(await work.getAttribute("aria-expanded"),"true");
    assert.ok(await main.isVisible());
  });
  await add("profile","first-folder","Первый запуск и добавление в папку",async capture=>{
    await capture("Пустая библиотека · ввод первого конфига");
    await page.locator(central('[data-op="folder-new"]')).click();
    await page.locator("#folder-name").fill("Моя первая папка");
    await capture("Название папки");
    await page.locator('[data-op="folder-save"]').click();
    await page.locator(central('[data-op="library-import"]')).click();
    await page.locator('[data-op="sample-import"]').click();
    await page.locator('[data-op="parse-import"]').click();
    await capture("Проверка конфига перед добавлением");
    await page.locator('[data-op="add-import"]').click();
    assert.equal(await page.locator("#session-state").innerText(),"Отключено");
    assert.match(await page.locator(".cartridge").innerText(),/Моя первая папка/);
    await capture("Конфиг выбран. VPN выключен");
    await page.locator('[data-op="power"]').click();
    await page.locator('dialog[open] [data-op="grant"]').waitFor();
    await capture("Разрешение запрашивается при подключении");
  },{state:"empty"});
  await add("profile","path-anchor","Проверка пути с закреплённым журналом",async capture=>{
    if(platform==="android")await page.locator("#toggle-inspector").click();
    const journal=page.locator(".path-footer button");
    const anchor=await journal.boundingBox();
    await capture("Три этапа проверки");
    await page.locator(".path-history summary").click();
    assert.deepEqual(await journal.boundingBox(),anchor);
    await capture("История раскрылась внутри панели");
    await page.locator(".probe-scroll").evaluate(el=>{el.scrollTop=el.scrollHeight;});
    assert.deepEqual(await journal.boundingBox(),anchor);
    await capture("История прокручивается. Журнал остаётся на месте");
  },{state:"timeout"});
  await add("profile","folder-session","Папка как источник VPN",async capture=>{
    if(platform==="windows"){
      const source=await point(page,shelf('[data-library-grip="folder/work"]'));
      const socket=await point(page,central('.source-dock'));
      await gesture(page,platform,source,socket,async()=>{
        await page.locator('.source-dock.drop-target').waitFor();
        await capture("Перетащите папку в разъём источника");
      });
    }else{
      await page.locator('.cartridge').tap();
      await capture("Выбор источника в библиотеке");
      await page.locator(shelf('[data-op="shelf-folder"][data-id="work"]')).tap();
    }
    assert.match(await page.locator(".cartridge").innerText(),/Папка[\s\S]*Работа/);
    await capture("Папка выбрана. Подключение ещё не началось");
    await page.locator('[data-op="power"]').click();
    await page.waitForFunction(()=>document.querySelector("#session-state").textContent==="Трафик проходит");
    assert.equal(await page.locator('.source-dock [data-field="exit"] b').innerText(),"Рабочий VPN");
    await capture("Папка остаётся источником. Видно выбранный выход");
    if(platform==="android")await page.locator("#toggle-library").click();
    await page.locator(shelf('[data-op="folder-open"][data-id="work"]')).click();
    await page.locator(central('[data-op="folder-policy"][data-id="work"]')).click();
    await page.locator("#folder-region").selectOption("only");
    await capture("Политика папки · только та же страна");
  },{state:"disconnected"});
  await add("profile","source-display","Дисплей гнезда",async capture=>{
    await capture("Конфиг «Рабочий VPN» · 24 мс");
    await open(page,platform,"profile","folderSource");
    await capture("Папка «Работа» · тот же выход");
    await open(page,platform,"profile","folderRecovery");
    await capture("Папка переключилась на «Рабочий резерв» · 46 мс");
    await open(page,platform,"profile","folderBlocked");
    await capture("Нет доступного выхода");
  },{focus:".source-dock"});
  await add("profile","cassette-insert","Первая кассета в гнезде",async capture=>{
    await capture("Пустое гнездо принимает файл конфига");
    await page.locator("#import-text").fill("vless://00000000-0000-4000-8000-000000000001@gateway.example:443");
    await page.locator("#first-review").click();
    await page.emulateMedia({reducedMotion:"no-preference"});
    await page.locator('[data-op="add-import"]').click();
    await capture("Кассета входит в гнездо. Фиксаторы поворачиваются","insert");
    assert.equal(await page.locator("#session-state").innerText(),"Отключено");
    await capture("Конфиг установлен и готов к подключению");
    await page.emulateMedia({reducedMotion:"reduce"});
  },{state:"empty"});
  await add("profile","cassette-swap","Замена кассеты",async capture=>{
    await page.emulateMedia({reducedMotion:"no-preference"});
    if(platform==="windows"){
      const source=await point(page,shelf('[data-library-grip="folder/work"]'));
      const socket=await point(page,central('.source-dock'));
      await gesture(page,platform,source,socket,async()=>{
        await page.locator('.cassette-preview').waitFor();
        await capture("Кассета папки подведена к гнезду");
      });
    }else{
      await page.locator('button.cartridge').tap();
      await capture("Выбор кассеты в левой панели");
      await page.locator(shelf('[data-op="shelf-folder"][data-id="work"]')).tap();
    }
    await capture("Фиксаторы открываются. Старая кассета выходит, новая встаёт на её место","replace");
    assert.match(await page.locator('button.cartridge').innerText(),/Папка[\s\S]*Работа/);
    await capture("Кассета папки закреплена в гнезде");
    await page.emulateMedia({reducedMotion:"reduce"});
  },{state:"disconnected"});
  await add("export","physical-switch","Тумблер настройки",async capture=>{
    const field=page.locator('#x-flows');
    await field.focus();
    assert.equal(await field.isChecked(),false);
    await capture("Сведения о соединениях выключены");
    await page.keyboard.press("Space");
    assert.equal(await field.isChecked(),true);
    await capture("Тумблер удерживает включённое положение");
  });
  await add("expert-dns","ipv4-dials","Поворот колец IPv4",async capture=>{
    const field=page.locator('#expert-part-3');
    await field.fill("253");
    await capture("На кольце видны соседние значения");
    const dial=page.locator('.octet-dial[data-octet="3"]');
    await dial.scrollIntoViewIfNeeded();
    const box=await dial.boundingBox(), x=box.x+box.width/2, y=box.y+box.height/2, r=box.width*.44;
    await gesture(page,platform,{x:x+r,y},{x:x+r*.86,y:y+r*.50},async()=>{
      assert.equal(await field.inputValue(),"255");
      assert.equal(await dial.locator(".prev").textContent(),"254");
      assert.equal(await dial.locator(".next").textContent(),"");
      await capture("Кольцо упёрлось в 255. Сверху видна грань 254");
    });
    await page.locator("#expert-part-0").fill("192.0.2.254");
    assert.equal(await field.inputValue(),"254");
    await capture("Адрес можно ввести целиком");
  },{state:"draft"});
  await add("folder-form","spring-command","Пружинный ползунок папки",async capture=>{
    await page.locator("#folder-name").fill("Студия");
    await capture("Рукоятка в центре. Слева отмена, справа сохранение");
    await page.emulateMedia({reducedMotion:"no-preference"});
    await capture("Короткий ход. Пружина возвращает рукоятку в центр","spring");
    const start=await point(page,".spring-thumb"), track=await page.locator(".spring-track").boundingBox();
    await gesture(page,platform,start,{x:track.x+track.width-22,y:start.y},async()=>{
      assert.equal(await page.locator(".spring-unit").getAttribute("data-armed"),"right");
      await capture("Правый контакт выбран. Отпустите, чтобы сохранить");
    });
    await page.locator('body[data-screen="library"]').waitFor();await capture("Имя папки сохранено в библиотеке");
    await page.emulateMedia({reducedMotion:"reduce"});
  });
  await add("defaults","vpn-address","Маска адреса прямого DNS",async capture=>{
    await focus(page,"#x-direct-part-3");await capture("Четыре колеса прямого DNS");
    await page.keyboard.press("End");await capture("Последний октет в положении 255");
    await page.locator(".address-mode").click();await capture("Та же запись целиком для копирования и вставки");
  });
  await add("routes","rule-plunger","Клавиша редактора правила",async capture=>{
    await page.locator('#primary-content [data-op="select"][data-id="office"]').click();
    const cap=await point(page,'[data-op="edit-rule"]');
    await capture("Клавиша на отдельной планке под сведениями о правиле");
    await gesture(page,platform,cap,cap,()=>capture("Нажатие на планку утапливает круглую клавишу"));
    await page.locator("#rule-kind").waitFor();
    await capture("Открыты свойства выбранного правила");
  });
  await add("graph","patch-cable","Переподключение кабеля правила",async capture=>{
    await capture("У каждого модуля есть выход");
    await page.locator('[data-op="patch-rule"][data-id="office"]').click();
    const plug=await point(page,".patch-plug");
    const direct=await point(page,'.patch-jack[data-id="direct"] i');
    await capture("Кабель ведёт от правила к рабочему VPN");
    await gesture(page,platform,plug,direct,async()=>{
      await page.locator('.patch-jack[data-id="direct"].jack-hover').waitFor();
      assert.equal(await page.locator('.patch-jack[data-id="vpn"]').getAttribute("aria-pressed"),"true");
      await capture("Штекер подведён к прямому выходу");
    });
    assert.equal(await page.locator('.patch-jack[data-id="direct"]').getAttribute("aria-pressed"),"true");
    assert.equal(await page.locator('#changes [data-op="save"]').count(),1);
    await capture("Новая связь видна на схеме и сохранится в черновике");
  });
  await add("profile-details","front-panel","Органы управления профиля",async capture=>{
    await capture("Разъёмы свойств профиля и показания рядом с ними");
    await page.locator(central('.panel-jack[data-id="profile-edit"]')).click();
    const plus=page.locator('.number-key[data-id="x-port"][data-step="1"]');
    if(platform==="windows"){
      const measure=()=>plus.evaluate(button=>{
        const range=document.createRange();range.selectNodeContents(button);
        const {x,y,width,height}=button.getBoundingClientRect();
        return {target:[x,y,width,height],legend:range.getBoundingClientRect().top};
      });
      const atRest=await measure();
      const {x,y}=await point(page,'.number-key[data-id="x-port"][data-step="1"]');
      await page.mouse.move(x,y);await page.mouse.down();
      assert.notEqual(await plus.evaluate(el=>getComputedStyle(el,"::after").transform),"none");
      const pressed=await measure();
      assert.deepEqual(pressed.target,atRest.target);
      assert.ok(Math.abs((pressed.legend-atRest.legend)-2)<.5,"the printed + follows its key");
      await capture("Клавиша утоплена в гнездо, пока её держат");
      await page.mouse.up();
    }else await plus.tap();
    assert.equal(await page.locator("#x-port").inputValue(),"444");
    await page.locator('.selector-key[data-id="x-transport"]').click();
    assert.equal(await page.locator("#x-transport").inputValue(),"WebSocket");
    await capture("Клавиша изменила число, селектор выбрал транспорт");
    await open(page,platform,"folder-delete");
    await capture("Защищённая цветом клавиша подтверждения");
  });
  await add("profile","cassette-reel","Катушка при прохождении трафика",async capture=>{
    await page.emulateMedia({reducedMotion:"no-preference"});
    await capture("Катушка вращается в подтверждённом сеансе","reel");
    await open(page,platform,"profile","timeout");
    const reel=page.locator(".cassette-reel");
    assert.equal(await reel.evaluate(el=>el.getAnimations().some(animation=>animation.animationName==="spool")),false);
    await capture("Если трафик перестал отвечать, катушка остановлена");
    await page.emulateMedia({reducedMotion:"reduce"});
  });
  return frames;
}
async function platformFrames(browser,platform) {
  const context=await browser.newContext({
    viewport:dimensions[platform],deviceScaleFactor:platform==="android"?2:1,offline:true,
    hasTouch:platform==="android",reducedMotion:"reduce"
  });
  try{
    const page=await context.newPage();
    page.setDefaultTimeout(8500);
    page.on("pageerror",error=>failures.push(platform+": "+error));
    page.on("request",request=>{if(/^https?:/.test(request.url()))http.push(request.url());});
    const items=actionsOnly?[]:await visualCases(page,platform);
    return [...items,...await interactions(page,platform)];
  }finally{await context.close();}
}
(async()=>{
  const executablePath=[process.env.LERNET_BROWSER,playwright.chromium.executablePath(),
    "C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe","C:/Program Files/Google/Chrome/Application/chrome.exe"
  ].find(exe=>exe&&fs.existsSync(exe));
  const browser=await playwright.chromium.launch({executablePath,headless:true,
    args:["--disable-background-networking","--disable-sync","--disable-component-update","--disable-lcd-text"]});
  try{
    const items=(await Promise.all(platforms.map(platform=>platformFrames(browser,platform)))).flat();
    assert.deepEqual(failures,[]);assert.deepEqual(http,[]);
    const report={items,screens:map.screens.length,variants:map.screens.reduce((total,row)=>total+row.variants.length,0),
      frameCount:filenames.size,viewport:dimensions,http:0};
    fs.writeFileSync(path.join(output,"manifest.json"),JSON.stringify(report,null,2));
    console.log(JSON.stringify({screens:report.screens,variants:report.variants,items:items.length,frames:report.frameCount,http:0}));
  }finally{await browser.close();}
})().catch(error=>{console.error(error);if(failures.length)console.error(failures.slice(0,8));process.exitCode=1;});
