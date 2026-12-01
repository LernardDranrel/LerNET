// Run with Node and Playwright installed. A system Chromium can be supplied in LERNET_BROWSER.
const fs = require("node:fs");
const path = require("node:path");
const os = require("node:os");
const vm = require("node:vm");
const assert = require("node:assert/strict");
const { pathToFileURL } = require("node:url");
const letteringIssues = require("./verify-lettering.cjs");
let playwright;
try { playwright = require("playwright"); } catch {
  playwright = require(path.join(os.homedir(),".cache/codex-runtimes/codex-primary-runtime/dependencies/node/node_modules/playwright"));
}
const pages = vm.runInNewContext(fs.readFileSync(path.join(__dirname,"map.js"),"utf8")+";designMap.screens.map(s=>({id:s.id,variants:s.variants,type:s.type}))");
const previousFile=path.resolve(__dirname,"../v1.1.0/assets/screens.js");
const destinations={vpn:"profile",profiles:"library",profile:"profile-details",expert:"runtime",schema:"graph","routes-list":"routes",rule:"rule-editor","application-picker":"apps","target-picker":"targets","external-exit":"external","test-route":"simulate",connection:"flow",logs:"journal",dns:"dns-os",report:"export"};
if(fs.existsSync(previousFile)){
  const historic=vm.runInNewContext(fs.readFileSync(previousFile,"utf8")+";window.LERNET_SCREENS.map(s=>s.id)",{window:{}});
  assert.equal(historic.length,42);
  for(const id of historic)assert.ok(pages.some(s=>s.id===(destinations[id]||id)),"Missing destination for "+id);
}
const url = (platform, id, variant = "ready") => pathToFileURL(path.join(__dirname,"index.html")).href +
  "?platform=" + platform + "#" + id + (variant === "ready" ? "" : "?state=" + variant);
const shotDir = process.env.LERNET_DESIGN_PREVIEWS;
const failures = [], consoleErrors = [], attemptedHttp = [];
const shot = async (p,name) => {if(shotDir){fs.mkdirSync(shotDir,{recursive:true});await p.screenshot({path:path.join(shotDir,name+".png"),animations:"disabled"});}};
async function load(p,platform,id,variant) {
  await p.goto(url(platform,id,variant),{waitUntil:"load"});
  await p.waitForFunction(([s,v])=>document.body.dataset.screen===s && document.body.dataset.variant===v,[id,variant||"ready"],{timeout:4500});
}
async function invariant(p,label) {
  const issues=await p.evaluate(()=>{
    const problems=[];
    if(document.documentElement.scrollWidth>innerWidth+1)problems.push("horizontal document overflow");
    for(const node of document.querySelectorAll(".primary,.inspector,dialog[open]")){
      if(node.clientWidth && node.scrollWidth>node.clientWidth+2)problems.push("horizontal overflow "+node.className+" "+node.scrollWidth+"/"+node.clientWidth);
    }
    if([...document.images].some(i=>i.complete && !i.naturalWidth))problems.push("missing local image");
    if(!document.getElementById("page-title").textContent?.trim())problems.push("empty title");
    const board=document.querySelector(".layout-plane");
    if(board && board.clientHeight<200)problems.push("collapsed route board");
    if(!document.querySelector("dialog[open]") && !document.getElementById("primary-content").textContent.trim())problems.push("empty content");
    const ids=[...document.querySelectorAll("[id]")].map(e=>e.id);
    if(new Set(ids).size!==ids.length)problems.push("duplicate control id");
    if(document.body.innerText.includes("[object Object]"))problems.push("unrendered model");
    return problems;
  });
  issues.push(...await p.evaluate(letteringIssues));
  if(issues.length)failures.push(label+" — "+issues.join(", "));
}
async function routeJourney(p,platform) {
  await load(p,platform,"traffic");
  await p.locator("#flow-query").fill("wiki.office");
  await p.locator('[data-op="select"][data-id="web"]').click();
  await p.locator('[data-op="recorded-rule"]').click();
  assert.match(await p.locator("#inspector").innerText(),/Решение в 09:42:16 · ревизия 12/);
  await p.locator('[data-op="edit-rule"]').click();
  await p.locator("#rule-target").selectOption("direct");
  assert.match(await p.locator("#prediction").innerText(),/Записанный выход · Рабочий VPN[\s\S]*Расчёт черновика · Напрямую/);
  await shot(p,platform+"-rule");
  await p.locator('[data-op="save"]').click();
  assert.match(await p.locator("#session-rev").innerText(),/12/);
  await p.locator('[data-op="apply"]').click();
  assert.match(await p.locator("#session-rev").innerText(),/13/);
  await p.locator("#inspector [data-op='back']").click();
  assert.match(await p.locator("#inspector").innerText(),/Решение в 09:42:16 · ревизия 12/);
  await p.locator("#inspector [data-op='back']").click();
  assert.match(await p.locator("#inspector").innerText(),/Внутренние сайты · ревизия 12/);
  assert.equal(await p.locator("#flow-query").inputValue(),"wiki.office");
  await p.locator('[data-op="flow-tab"][data-id="records"]').click();
  assert.match(await p.locator("#inspector").innerText(),/IP-пакет[\s\S]*TCP · SYN/);
  await shot(p,platform+"-packet");
}
async function applicationJourney(p,platform) {
  await load(p,platform,"profile-edit");
  await p.locator("#x-port").fill("8443");await p.locator('[data-op="save"]').click();
  await p.locator('#changes [data-op="defer"]').click();
  assert.match(await p.locator("#changes").innerText(),/Ожидает следующего подключения/);
  assert.match(await p.locator("#session-rev").innerText(),/12/);
  await p.locator('[data-op="review-restart"]').click();
  assert.match(await p.locator("dialog").innerText(),/потоки через текущий выход могут оборваться/);
  await p.keyboard.press("Escape");await p.locator("dialog").waitFor({state:"hidden"});
  assert.match(await p.locator("#session-state").innerText(),/Трафик проходит/);
  await p.locator('[data-op="review-restart"]').click();await p.locator('[data-op="restart"]').click();
  await p.waitForFunction(()=>document.querySelector("#session-state").textContent==="Трафик проходит" && document.querySelector("#session-rev").textContent.endsWith("13"));
  await load(p,platform,"apply","error");
  assert.match(await p.locator("dialog").innerText(),/Активна\s+12\s+Сохранена\s+13/);
  assert.equal(await p.locator('dialog [data-op="apply"]').count(),0);
  await load(p,platform,"profile","timeout");
  assert.equal(await p.locator('[data-op="power"]').getAttribute("data-tone"),"failed");
  if(platform==="android")await p.locator("#toggle-inspector").click();
  const path=p.locator("#inspector");
  assert.match(await path.innerText(),/Ответ получен · 24 мс[\s\S]*Нет ответа за 15 с/);
  await load(p,platform,"profile","stopping");assert.equal(await p.locator('[data-op="power"]').isDisabled(),true);
  await load(p,platform,"profile","disconnected");assert.equal(await p.locator('[data-op="power"]').getAttribute("aria-label"),"Подключить");
}
async function connectionWorkspace(p,platform){
  const dock=p.locator(".source-dock");
  const glass=dock.locator(":scope > .source-display");
  const stable=()=>p.locator(".mechanism,.source-dock,.slot-mouth,.slot-lock,button.cartridge,.reel-window,.source-display,.display-field,#work-tabs")
    .evaluateAll(parts=>parts.map(part=>part.getBoundingClientRect().toJSON()));
  const original=p.viewportSize();
  for(const viewport of [original,{...original,width:platform==="android"?320:820}]){
    await p.setViewportSize(viewport);
    await load(p,platform,"profile");
    const positions=await stable();
    for(const phase of ["ready","folderSource","folderRecovery","folderBlocked","disconnected","starting","checking","timeout","offline","stopping","stopFailed"]){
      await load(p,platform,"profile",phase);
      assert.deepEqual(await stable(),positions,platform+" "+viewport.width+" "+phase);
      assert.equal(await dock.locator(".source-display").count(),1);
      assert.equal(await glass.locator(".display-field").count(),2);
      const expected={
        ready:["24 мс","Рабочий VPN"],folderSource:["24 мс","Рабочий VPN"],folderRecovery:["46 мс","Рабочий резерв"],
        folderBlocked:["—","Нет выхода"],disconnected:["24 мс","—"],checking:["24 мс","—"],timeout:["24 мс","Рабочий VPN"]
      }[phase];
      if(expected)assert.deepEqual(await glass.locator("b").allTextContents(),expected,phase);
      if(phase==="disconnected")assert.equal(await glass.locator('[data-field="latency"] small').textContent(),"Посл. замер");
    }
  }
  await p.setViewportSize(original);
  const tabs=await p.locator("#work-tabs button").evaluateAll(buttons=>buttons.map(button=>button.offsetWidth));
  assert.ok(Math.max(...tabs)-Math.min(...tabs)<=1);
  await load(p,platform,"profile","timeout");
  if(platform==="android")await p.locator("#toggle-inspector").click();
  const journal=p.locator(".path-footer button");
  const anchor=await journal.boundingBox();
  await p.locator(".path-history summary").click();
  assert.ok(await p.locator(".probe-scroll").evaluate(el=>el.scrollHeight>el.clientHeight));
  await p.locator(".probe-scroll").evaluate(el=>{el.scrollTop=el.scrollHeight;});
  assert.deepEqual(await journal.boundingBox(),anchor);
  await journal.click();
  assert.equal(await p.locator("body").getAttribute("data-screen"),"events");

  await load(p,platform,"profile","empty");
  assert.equal(await glass.count(),1);
  assert.equal(await glass.getAttribute("data-unpowered"),"true");
  assert.equal(await glass.locator(".display-field:visible").count(),0);
  assert.equal(await p.locator('#primary-content [data-id="runtime"], #primary-content [data-id="permission"], #primary-content [data-id="conflict"], #primary-content [data-id="path"], .mechanism').count(),0);
  assert.equal(await p.locator("#first-review").isDisabled(),true);
  await p.locator("#import-text").fill('vless://00000000-0000-4000-8000-000000000001@gateway.example:443');
  await p.locator("#first-review").click();
  await p.locator('[data-op="add-import"]').click();
  assert.equal(await p.locator("#session-state").innerText(),"Отключено");
  await p.locator('[data-op="power"]').click();
  assert.equal(await p.locator("body").getAttribute("data-screen"),"permission");
  await p.locator('[data-op="grant"]').click();
  await p.waitForFunction(()=>document.querySelector("#session-state").textContent==="Трафик проходит");

  await load(p,platform,"profile","folderRecovery");
  assert.equal(await p.locator(".cartridge-name strong").innerText(),"Работа");
  assert.equal(await glass.locator('[data-field="exit"] b').innerText(),"Рабочий резерв");
  if(platform==="android")await p.locator("#toggle-inspector").click();
  assert.match(await p.locator(".path-event").innerText(),/Германия/);
  await load(p,platform,"profile","folderBlocked");
  if(platform==="android")await p.locator("#toggle-inspector").click();
  assert.match(await p.locator(".path-event").innerText(),/Нидерландах.*исключает/);
  assert.equal(await p.locator(".mechanism").getAttribute("data-tone"),"failed");

  await load(p,platform,"profile","folderSource");
  if(platform==="android")await p.locator("#toggle-library").click();
  await p.locator('#library-pane [data-op="folder-open"][data-id="work"]').click();
  await p.locator('#primary-content [data-op="folder-policy"]').click();
  await p.locator("#folder-strategy").selectOption("latency");
  assert.match(await p.locator(".policy-preview").innerText(),/Рабочий · Нидерланды/);
  await p.locator('[data-op="folder-policy-save"]').click();
  await p.locator('#work-tabs [data-nav="profile"]').click();
  assert.match(await p.locator(".cartridge-name").innerText(),/Задержка при выборе/);
  assert.equal(await glass.locator('[data-field="exit"] b').innerText(),"Рабочий VPN");
}
async function tactileControls(p,platform){
  await load(p,platform,"profile-edit");
  const port=p.locator("#x-port"), portKey=step=>p.locator(`.number-key[data-id="x-port"][data-step="${step}"]`);
  await port.fill("65535");
  assert.equal(await portKey(1).isDisabled(),true);
  await portKey(-1).click();
  assert.equal(await port.inputValue(),"65534");
  assert.equal(await portKey(1).isDisabled(),false);
  await p.locator('.selector-key[data-id="x-transport"]').click();
  assert.equal(await p.locator("#x-transport").inputValue(),"WebSocket");
  assert.equal(await p.locator("#x-path").isVisible(),true);
  await load(p,platform,"expert-dns","draft");
  const first=p.locator("#expert-part-0"), last=p.locator("#expert-part-3");
  await last.press("End");
  assert.equal(await last.inputValue(),"255");
  assert.equal(await p.locator('[data-octet="3"] .prev').textContent(),"254");
  await last.press("ArrowUp");
  assert.equal(await last.inputValue(),"255");
  await last.press("ArrowDown");
  assert.equal(await last.inputValue(),"254");
  await first.fill("192.0.2.53");
  assert.equal(await first.inputValue(),"192");
  assert.equal(await last.inputValue(),"53");
  await first.press("End");
  assert.equal(await first.inputValue(),"255");
  assert.equal(await first.getAttribute("aria-valuemax"),"255");
  assert.equal(await first.getAttribute("aria-invalid"),"true");
  assert.match(await p.locator("#expert-ipv4-error").innerText(),/от 1 до 223/);
  assert.equal(await p.locator('#changes [data-op="save"]').isDisabled(),true);
  await first.fill("223");
  assert.equal(await first.getAttribute("aria-invalid"),"false");
  const lamp=p.locator(".session .status-lamp");
  const colors=new Set();
  for(const phase of ["disconnected","starting","ready","timeout"]){
    await load(p,platform,"profile",phase);
    colors.add(await lamp.evaluate(node=>getComputedStyle(node).getPropertyValue("--lamp-color")));
  }
  assert.equal(colors.size,4);
  await load(p,platform,"export");
  await p.emulateMedia({reducedMotion:"no-preference"});
  const moved=await p.locator("#x-flows").evaluate(el=>{
    const actuator=el.nextElementSibling.firstChild;
    const initial=getComputedStyle(actuator).transform;
    el.click();
    const motion=actuator.getAnimations().find(animation=>animation.transitionProperty==="transform");
    if(!motion)return false;
    motion.finish();
    return el.checked&&getComputedStyle(actuator).transform!==initial;
  });
  assert.equal(moved,true);
  await p.emulateMedia({reducedMotion:"reduce"});
  await load(p,platform,"targets");
  const direct=p.locator('.patch-jack[data-id="direct"]');
  await direct.focus();await p.keyboard.press("Space");
  assert.equal(await direct.getAttribute("aria-pressed"),"true");
  assert.equal(await p.locator("body").getAttribute("data-screen"),"targets");
  assert.match(await p.locator("#session-rev").textContent(),/12$/);
  await p.locator('#changes [data-op="discard"]').click();
  assert.equal(await p.locator('.patch-jack[data-id="vpn"]').getAttribute("aria-pressed"),"true");
}
async function editingJourney(p,platform) {
  await load(p,platform,"conditions");
  await p.locator("#x-kind").selectOption("IP-сеть");
  await p.locator(".address-mode").click();
  await p.locator("#x-ip").fill("2001:db8::/129");
  assert.equal(await p.locator("#x-ip").inputValue(),"2001:db8::");
  assert.equal(await p.locator("#x-prefix").getAttribute("aria-invalid"),"true");
  await p.locator("#x-ip").fill("192.0.2.0/24");
  assert.equal(await p.locator("#x-prefix").inputValue(),"24");
  await p.locator('#primary-content .context-actions summary').click();
  await p.locator('#primary-content [data-id="simulate"]').click();
  assert.match(await p.locator("#primary-content").innerText(),/Расчёт черновика\s+Рабочий VPN/);
  await p.goBack();await p.locator("#x-ip").waitFor({state:"visible"});
  assert.equal(await p.locator("#x-ip").inputValue(),"192.0.2.0");
  await p.locator("#x-kind").selectOption("Страна");
  await p.locator('#primary-content .context-actions summary').click();
  await p.locator('#primary-content [data-id="simulate"]').click();
  assert.match(await p.locator("#primary-content").innerText(),/Не хватает страны назначения/);
  await load(p,platform,"graph");
  await p.locator('[data-grip="updates"]').focus();await p.keyboard.press("Alt+ArrowUp");
  assert.equal(await p.locator("[data-rule]").first().getAttribute("data-rule"),"updates");
  await p.locator('[data-op="discard"]').click();
  const grip=await p.locator('[data-grip="updates"]').boundingBox(), first=await p.locator('[data-rule="office"] .node').boundingBox();
  await p.mouse.move(grip.x+grip.width/2,grip.y+grip.height/2);await p.mouse.down();
  await p.mouse.move(first.x+first.width/2,first.y+first.height/2,{steps:10});await p.mouse.up();
  assert.equal(await p.locator("[data-rule]").first().getAttribute("data-rule"),"updates");
  await load(p,platform,"export");
  await p.locator("#x-routes").uncheck();await p.locator("#x-flows").check();
  const downloading=p.waitForEvent("download");await p.locator('[data-op="export-demo"]').click();
  const stream=await (await downloading).createReadStream(),parts=[];for await(const chunk of stream)parts.push(chunk);
  const data=JSON.parse(Buffer.concat(parts));assert.ok(data.flows.length && data.findings.length);assert.equal(data.routes,undefined);
  assert.equal(await p.evaluate(()=>getComputedStyle(document.querySelector("button")).transitionDuration),"0s");
}
async function addressMechanics(p,platform){
  await load(p,platform,"defaults");
  const field=p.locator("#x-direct"), faces=p.locator('.address-module input[role="spinbutton"]');
  assert.equal(await faces.count(),4);
  for(const key of ["Home","End"]){
    for(const face of await faces.all())await face.press(key);
    const byte=key==="Home"?"0":"255";
    assert.equal(await field.inputValue(),Array(4).fill(byte).join("."));
  }
  const paste=(input,value)=>input.evaluate((el,text)=>{
    const data=new DataTransfer();
    data.setData("text/plain",text);
    el.dispatchEvent(new ClipboardEvent("paste",{bubbles:true,cancelable:true,clipboardData:data}));
  },value);
  await paste(faces.nth(1),"192.0.2.254");
  assert.equal(await field.inputValue(),"192.0.2.254");
  await faces.last().press("Shift+ArrowUp");
  assert.equal(await faces.last().inputValue(),"255");
  await p.locator(".address-mode").click();
  assert.equal(await field.isVisible(),true);assert.equal(await field.inputValue(),"192.0.2.255");
  await load(p,platform,"profile-edit");
  const server=p.locator("#x-server"), mode=p.locator(".address-mode");
  const original=await server.inputValue();
  await mode.click();
  assert.match(await p.locator(".address-original").innerText(),/gateway\.example/);
  await mode.click();
  assert.equal(await server.inputValue(),original);
  await mode.click();await paste(p.locator("#x-server-part-0"),"2001:db8::8");
  assert.equal(await server.isVisible(),true);
  assert.equal(await server.getAttribute("aria-invalid"),"false");
  assert.equal(await server.inputValue(),"2001:db8::8");
  await mode.click();await paste(p.locator("#x-server-part-2"),"localhost");
  assert.equal(await server.inputValue(),"localhost");
  assert.equal(await server.getAttribute("aria-invalid"),"false");
  await load(p,platform,"conditions");
  await p.locator("#x-kind").selectOption("IP-сеть");
  if(!await p.locator("#x-ip-part-3").isVisible())await mode.click();
  await paste(p.locator("#x-ip-part-3"),"198.51.100.0/25");
  assert.equal(await p.locator("#x-ip").inputValue(),"198.51.100.0");
  assert.equal(await p.locator("#x-prefix").inputValue(),"25");
  await load(p,platform,"expert-dns","draft");
  await paste(p.locator("#expert-part-2"),"1.2.3.4.5");
  assert.equal(await p.locator("#expert").inputValue(),"1.2.3.4.5");
  assert.equal(await p.locator("#expert").getAttribute("aria-invalid"),"true");
}
async function springActions(p,platform){
  await load(p,platform,"folder-form","error");
  const unit=p.locator(".spring-unit"), thumb=unit.locator(".spring-thumb"), name=p.locator("#folder-name");
  const touch=platform==="android"?await p.context().newCDPSession(p):null;
  const touchEvent=(type,point)=>touch.send("Input.dispatchTouchEvent",{type,touchPoints:point?[{...point,id:1}]:[]});
  async function pull(fraction,cancel=false,armed="",dy=0){
    await thumb.scrollIntoViewIfNeeded();
    const box=await thumb.boundingBox(), track=await unit.locator(".spring-track").boundingBox();
    const from={x:box.x+box.width/2,y:box.y+box.height/2};
    const to={x:from.x+fraction*(track.width-box.width)/2,y:from.y+dy};
    if(touch){await touchEvent("touchStart",from);await touchEvent("touchMove",to);}
    else {await p.mouse.move(from.x,from.y);await p.mouse.down();await p.mouse.move(to.x,to.y,{steps:5});}
    assert.equal(await unit.getAttribute("data-armed"),armed);
    if(touch)await touchEvent(cancel?"touchCancel":"touchEnd");
    else {if(cancel)await p.keyboard.press("Escape");await p.mouse.up();}
  }
  try{
    await p.emulateMedia({reducedMotion:"no-preference"});
    const neutral=await thumb.boundingBox();
    const atRest=async()=>{
      await p.waitForFunction(()=>!document.querySelector(".spring-thumb")?.getAnimations().length);
      assert.equal(await p.locator("dialog").isVisible(),true);
      assert.deepEqual(await thumb.boundingBox(),neutral);
    };
    assert.equal(await unit.locator('[data-side="right"]').isDisabled(),true);
    await pull(.99);await atRest();
    await name.fill("Студия");
    assert.deepEqual(await thumb.boundingBox(),neutral);
    await pull(.52);await atRest();
    await pull(.99,false,"",52);await atRest();
    await pull(-.97,true,"left");await atRest();
    await p.evaluate(()=>document.addEventListener("click",event=>{
      if(event.target.closest('[data-op="folder-save"]'))document.documentElement.dataset.savedGestures=String(1+Number(document.documentElement.dataset.savedGestures||0));
    },true));
    await pull(.96,false,"right");
    await p.locator('body[data-screen="library"]').waitFor();
    assert.equal(await p.locator("html").getAttribute("data-saved-gestures"),"1");
    assert.match(await p.locator("#library-pane").textContent(),/Студия/);
    await p.emulateMedia({reducedMotion:"reduce"});
    await load(p,platform,"profile-name");
    await p.locator("#profile-name").fill("Только черновик");
    await pull(-.99,false,"left");
    await p.locator("dialog").waitFor({state:"hidden"});
    assert.doesNotMatch(await p.locator("#library-pane").textContent(),/Только черновик/);
    await load(p,platform,"folder-form","new");
    await name.fill("Архив");await name.press("Enter");
    await p.locator('body[data-screen="folder"]').waitFor();
    assert.match(await p.locator("#library-pane").textContent(),/Архив/);
    await load(p,platform,"folder-move");
    await p.locator("#folder-destination").selectOption("root");
    await pull(.97,false,"right");
    await p.locator('body[data-screen="library"]').waitFor();
    assert.match(await p.locator("#notice").textContent(),/Перемещение сохранено/);
  }finally{if(touch)await touch.detach();}
}
async function consolePages(p,platform){
  await load(p,platform,"expert","stopping");
  const lever=p.locator("[data-mechanism=lever]");
  assert.ok(await lever.isDisabled());
  assert.deepEqual(await lever.evaluate(el=>[getComputedStyle(el).opacity,getComputedStyle(el.firstChild).opacity]),["1","1"]);
  await load(p,platform,"profile","timeout");
  assert.doesNotMatch(await p.locator(".cartridge-name").innerText(),/мс|таймаут/i);
  assert.equal(await p.locator('.source-dock .source-display [data-field="latency"] b').innerText(),"24 мс");
  await load(p,platform,"profile-actions");
  await p.locator(".bench-label").click();
  assert.equal(await p.locator("#profile-name").inputValue(),"Рабочий резерв");
  await load(p,platform,"routes");
  const left=id=>p.locator('[data-rule="'+id+'"] .node').evaluate(e=>e.getBoundingClientRect().left);
  assert.ok(await left("guest-admin")-await left("guest")>=16);
  assert.equal(await left("office"),await left("fallback"));
  assert.ok(await p.locator('[data-id="office"][data-op="move-up"]').isDisabled());
  await load(p,platform,"graph-layout");
  const outlet=p.locator('.canvas-node[data-role="block"]');
  assert.equal(await outlet.getAttribute("data-parent"),"guest-admin");
  const home=await outlet.getAttribute("style");await outlet.press("ArrowLeft");
  assert.notEqual(await outlet.getAttribute("style"),home);
  await p.locator('[data-op="layout-reset"]').click();assert.equal(await outlet.getAttribute("style"),home);
  await load(p,platform,"conditions","compound");
  const strip=p.locator(".logic-chip");
  assert.equal(await strip.count(),2);
  assert.match(await strip.first().innerText(),/office\.example.*или.*studio\.example/s);
  await strip.nth(1).click();await p.locator('[data-op="add-value"]').click();
  await p.locator("#x-prefix").fill("512");
  assert.ok(await p.locator('#changes [data-op="save"]').isDisabled());
  await strip.first().click();
  assert.ok(await p.locator('#changes [data-op="save"]').isDisabled());
  await strip.nth(1).click();await p.locator('[data-op="condition-value"][data-id="1"]').click();
  await p.locator('[data-op="remove-value"]').click();
  await p.locator("#x-join").selectOption("Любой (ИЛИ)");
  await p.locator('[data-op="add-block"]').click();assert.equal(await strip.count(),3);
  await p.locator("#x-kind").selectOption("Страна");
  await p.locator('[data-op="remove-block"]').click();assert.equal(await strip.count(),2);
  await p.locator('#changes [data-op="discard"]').click();
  assert.equal(await p.locator("#x-join").inputValue(),"Все (И)");
  const routing=await p.evaluate(()=>{
    const policy=reviewModel.copy(reviewModel.initial);
    const guest=(host,ip)=>reviewModel.simulate(policy,{host,ip}).rule?.id;
    const paths=[guest("admin.guest.example","10.77.0.4"),guest("admin.guest.example","192.0.2.1")];
    const r=policy.rules[0],expr=ruleConditions.edit(r);
    expr.blocks.push(ruleConditions.block("Страна"));
    expr.join=ruleConditions.any;
    const yes=reviewModel.simulate(policy,reviewModel.flows[0]).rule?.id;
    expr.join=ruleConditions.all;
    const unknown=reviewModel.simulate(policy,reviewModel.flows[0]).label;
    return [...paths,yes,unknown];
  });
  assert.deepEqual(routing,["guest-admin","fallback","office","Не хватает страны назначения"]);
  await load(p,platform,"targets","targetScale");
  const rack=p.locator(".patch-jacks"),source=p.locator(".patch-source"),query=p.locator("[data-rack-search]");
  assert.ok(await rack.locator("button").count()>360);
  const railKey=await p.locator(".rack-scroll").boundingBox(), firstJack=await rack.locator("button").first().boundingBox();
  assert.ok(railKey.x>=firstJack.x+firstJack.width,"Scrollbar must clear the sockets");
  await rack.scrollIntoViewIfNeeded();
  const plugBox=await p.locator(".patch-plug").boundingBox(),rackBox=await rack.boundingBox();
  const from={x:plugBox.x+plugBox.width/2,y:plugBox.y+plugBox.height/2};
  const edge={x:rackBox.x+rackBox.width*.5,y:rackBox.y+rackBox.height-10};
  const touch=platform==="android"?await p.context().newCDPSession(p):null;
  try{
    if(touch){
      await touch.send("Input.dispatchTouchEvent",{type:"touchStart",touchPoints:[{...from,id:1}]});
      await touch.send("Input.dispatchTouchEvent",{type:"touchMove",touchPoints:[{...edge,id:1}]});
    }else{
      await p.mouse.move(from.x,from.y);await p.mouse.down();await p.mouse.move(edge.x,edge.y,{steps:10});
    }
    await p.waitForFunction(()=>document.querySelector(".patch-jacks").scrollTop>65);
    if(touch)await touch.send("Input.dispatchTouchEvent",{type:"touchCancel",touchPoints:[]});
    else {await p.keyboard.press("Escape");await p.mouse.up();}
    assert.equal(await p.locator(".patch-bay[data-plug]").count(),0);
    assert.equal(await p.locator("#changes").isVisible(),false);
  }finally{if(touch)await touch.detach();}
  const before=await source.boundingBox();
  await rack.evaluate(el=>{el.scrollTop=el.scrollHeight;});
  await p.locator('.rack-index[data-edge="above"]').waitFor({state:"visible"});
  assert.deepEqual(await source.boundingBox(),before);
  await p.locator(".rack-index").click();
  assert.equal(await p.locator('.patch-jack:focus').getAttribute("data-id"),"vpn");
  await query.fill("ничего подобного");assert.ok(await p.locator(".rack-empty").isVisible());
  assert.equal(await p.locator("#changes").isVisible(),false);
  await query.fill("360");await p.locator(".patch-jack:visible").press("Enter");
  assert.match(await p.locator('.patch-jack[aria-pressed=true]').innerText(),/360/);
  await query.fill("");await p.locator('.rack-index[data-edge="below"]').click();
  await p.locator('#changes [data-op="discard"]').click();
  assert.equal(await p.locator('.patch-jack[aria-pressed=true]').getAttribute("data-id"),"vpn");
  await load(p,platform,"network");
  await p.locator("#tab-findings").press("ArrowRight");
  assert.equal(await p.locator("#tab-path").getAttribute("aria-selected"),"true");
  await p.locator('#report-sheet [data-id="adapters@1"]').click();await p.goBack();
  await p.locator("#tab-path").waitFor();
  assert.equal(await p.locator("#tab-path").getAttribute("aria-selected"),"true");
  await p.locator("#report-query").fill("резервный DNS");
  assert.ok(await p.locator('#rows [data-id="dns"]').isVisible());
  await p.locator("#report-query").fill("");
  assert.equal(await p.locator("#tab-path").getAttribute("aria-selected"),"true");
}
async function sizes(p,platform) {
  let count=0;
  const surfaces=["profile","expert","switch-profile","profile-edit","profile-actions","conditions","targets","network","folder-policy","rule-editor","routes","config-preview","graph","graph-layout","packets","stop","export","expert-dns","defaults","dns-editor","folder-form","folder-move","library"];
  for(const width of (platform==="android"?[320,360,600,760]:[761,768,1024,1139,1140,1471,1600])) {
    await p.setViewportSize({width,height:800});
    const screens=width===320 || width===1140?pages.map(page=>page.id):surfaces;
    for(const id of screens){
      await load(p,platform,id,id==="expert-dns"?"draft":undefined);await invariant(p,platform+"/"+width+"/"+id);
      count++;
    }
  }
  return count;
}
async function longSourceLabel(p,platform) {
  const narrow=platform==="android";
  await load(p,platform,"profile-name");
  const longName="Диспетчерская Северо-Западного региона · Резерв".padEnd(64,"Ж");
  await p.locator("#profile-name").fill(longName);
  await p.locator('[data-op="profile-save-name"]').click();
  await p.locator('#work-tabs [data-nav="profile"]').click();
  if(narrow)await p.setViewportSize({width:320,height:780});
  const dock=p.locator(".source-dock"), paper=dock.locator(".paper-label");
  const size=await dock.boundingBox();
  await p.locator('.cartridge').click();
  await p.locator('#library-pane [data-op="shelf-profile"][data-id="reserve"]').click();
  const dialog=p.locator("dialog[open]");
  assert.equal(await dialog.locator(".source-ticket strong").last().innerText(),longName);
  assert.equal(await dialog.locator('.source-ticket[data-running="false"]').count(),1);
  assert.equal(await dialog.locator(".source-display").count(),1);
  assert.deepEqual(await dialog.locator('.source-display [data-field="exit"] b').allTextContents(),["Рабочий VPN","—"]);
  await invariant(p,platform+"/64-character source");
  await dialog.locator('[data-op="confirm-profile"]').click();
  await p.waitForFunction(()=>document.querySelector(".config-key .cartridge-name strong")?.textContent?.endsWith("Ж"));
  const installed=await dock.boundingBox();
  assert.equal(installed.width,size.width);
  assert.equal(installed.height,size.height);
  assert.equal(await paper.locator("strong").textContent(),longName);
  if(await paper.evaluate(el=>el.scrollHeight>el.clientHeight)){
    const cassette=dock.locator("button.cartridge");
    await cassette.press("ArrowDown");
    assert.ok(await paper.evaluate(el=>el.scrollTop>0));
    await cassette.press("ArrowUp");
    assert.equal(await paper.evaluate(el=>el.scrollTop),0);
  }
  await invariant(p,platform+"/installed long source");
  if(narrow)await p.setViewportSize({width:390,height:844});
}
async function libraryIconGestures(p,platform) {
  await load(p,platform,"profile");
  const mobile=platform==="android", library=p.locator("#library-pane");
  if(mobile)await p.locator("#toggle-library").tap();
  const folder=library.locator('[data-op="folder-toggle"][data-id="work"]');
  const tap=target=>mobile?target.tap():target.click();
  await tap(folder.locator(".folder-glyph"));
  assert.equal(await folder.getAttribute("aria-expanded"),"false");
  await tap(folder.locator(".folder-glyph"));
  const source=library.locator('[data-library-grip="profile/reserve"]');
  const center=async el=>{
    const box=await el.boundingBox();
    return {x:box.x+box.width/2,y:box.y+box.height/2};
  };
  const from=await center(source), outside=await center(library.locator("h2"));
  if(mobile) {
    const touch=await p.context().newCDPSession(p);
    try {
      for (const [type,point] of [["touchStart",from],["touchMove",outside],["touchEnd",null]]) {
        await touch.send("Input.dispatchTouchEvent",{type,touchPoints:point?[point]:[]});
      }
    } finally { await touch.detach(); }
  } else {
    await p.mouse.move(from.x,from.y);await p.mouse.down();
    await p.mouse.move(outside.x,outside.y,{steps:5});await p.mouse.up();
  }
  assert.equal(await p.locator("dialog").isVisible(),false);
  assert.equal(await p.locator(".config-key strong").innerText(),"Рабочий VPN");
  await tap(source);
  assert.equal(await p.locator("dialog .source-ticket strong").last().innerText(),"Рабочий резерв");
  await p.keyboard.press("Escape");
}
async function platformSettings(p,platform) {
  await load(p,platform,"vpn-apps");
  await p.locator("[data-app]").first().uncheck();
  await p.locator('#primary-content [data-id="apps"]').click();
  assert.equal(await p.locator("[data-app]:checked").count(),0);
  await p.goBack();await p.locator("#apps-query").waitFor();
  assert.equal(await p.locator("[data-app]:checked").count(),2);
  await load(p,platform,"logging");
  await p.locator("#x-limit").fill("101");
  assert.equal(await p.locator("#x-limit").getAttribute("aria-invalid"),String(platform==="android"));
  await load(p,platform,"recovery");
  assert.equal(await p.locator("#x-attempts").count(),platform==="android"?1:0);
  await load(p,platform,"extensions");
  await p.locator("#x-value").fill("{");assert.equal(await p.locator('[data-op="save"]').isDisabled(),true);
  await p.locator("#x-value").fill('{"vendor":{"unknown":[1,2]}}');await p.locator('[data-op="save"]').click();
  await p.locator('#primary-content [data-id="config-preview"]').click();
  assert.match(await p.locator("#primary-content").innerText(),/vendor_note[\s\S]*unknown[\s\S]*Поддержка не подтверждена/);
  await load(p,platform,"proxy");
  await p.locator("#x-credentials").selectOption("Задать свои");
  await p.locator("#x-password").fill("bad:pair");assert.equal(await p.locator("#x-password").getAttribute("aria-invalid"),"true");
  assert.equal(await p.locator("#x-password").getAttribute("type"),"password");
  await p.locator('[data-op="reveal-password"]').click();assert.equal(await p.locator("#x-password").getAttribute("type"),"text");
}
async function run(platform,browser){
  const mobile=platform==="android";
  const ctx=await browser.newContext({ viewport:mobile?{width:390,height:844}:{width:1280,height:800},hasTouch:mobile,reducedMotion:"reduce",offline:true });
  await ctx.route(/^https?:\/\//,route=>{attemptedHttp.push(route.request().url());return route.abort();});
  const p=await ctx.newPage();p.setDefaultTimeout(4500);p.on("pageerror",e=>consoleErrors.push(platform+": "+e.message));
  let count=0;
  for(const s of pages)for(const variant of s.variants){
    try {await load(p,platform,s.id,variant);await invariant(p,platform+"/"+s.id+"/"+variant);count++;}
    catch(e){failures.push(platform+"/"+s.id+"/"+variant+" — "+e.message);if(failures.length>15)throw e;}
  }
  await load(p,platform,"profile");await shot(p,platform+"-home");
  await routeJourney(p,platform);
  await load(p,platform,"profile");
  await p.locator('[data-op="select"][data-id="resolver-b"]').click();
  await p.locator("#dns-inherit").selectOption("no");
  await p.locator("#dns-port").fill("65536");
  assert.equal(await p.locator('[data-op="save"]').isDisabled(),true);
  await p.locator("#dns-port").fill("5353");assert.match(await p.locator("#prediction").innerText(),/5353/);
  await p.locator('[data-op="discard"]').click();assert.equal(await p.locator("#dns-port").inputValue(),"53");
  await load(p,platform,"graph");
  await p.locator('[data-op="move-up"][data-id="updates"]').click();
  assert.equal(await p.locator("[data-rule]").first().getAttribute("data-rule"),"updates");
  await p.locator('[data-op="discard"]').click();assert.equal(await p.locator("[data-rule]").first().getAttribute("data-rule"),"office");
  await shot(p,platform+"-routes");
  await load(p,platform,"network");
  await p.locator("#report-query").fill("192.0.2.54");
  await p.locator('[data-op="select"][data-id="dns"]').click();
  await p.locator('[data-op="source"]').click();
  assert.match(await p.locator("#inspector").innerText(),/Таймаут через 2 с/);
  await shot(p,platform+"-report");
  await p.locator('[data-op="related-dns"]').click();assert.equal(await p.locator("#dns-host").inputValue(),"192.0.2.54");
  await load(p,platform,"network");await p.locator("#report-query").fill("1400");
  await p.locator('[data-op="snapshot-row"][data-id="adapters@1"]').click();
  assert.match(await p.locator("#inspector").innerText(),/Выбранная строка[\s\S]*LerNET TUN[\s\S]*1400/);
  await load(p,platform,"import");
  await p.locator('[data-op="sample-import"]').click();await p.locator('[data-op="parse-import"]').click();
  assert.match(await p.locator("#primary-content").innerText(),/Требуется перенос в схему/);
  await load(p,platform,"stop");
  assert.equal(await p.locator("dialog").isVisible(),true);await p.keyboard.press("Escape");assert.equal(await p.locator("dialog").isVisible(),false);
  await load(p,platform,"simulate","partial");assert.match(await p.locator("#primary-content").innerText(),/Не хватает домена/);
  await applicationJourney(p,platform);await editingJourney(p,platform);await consolePages(p,platform);
  if(mobile){
    await load(p,platform,"traffic");await p.locator('[data-op="select"][data-id="web"]').tap();await p.locator('[data-op="recorded-rule"]').tap();
    assert.match(await p.locator("#inspector").innerText(),/Решение в 09:42:16/);
    await p.goBack();await p.locator('[data-op="recorded-rule"]').waitFor({state:"visible"});
  }
  await platformSettings(p,platform);await connectionWorkspace(p,platform);await tactileControls(p,platform);
  await libraryIconGestures(p,platform);await longSourceLabel(p,platform);
  await addressMechanics(p,platform);await springActions(p,platform);
  const layouts=await sizes(p,platform);
  await ctx.close();return {count,layouts};
}
(async()=>{
  const exe=[process.env.LERNET_BROWSER,playwright.chromium.executablePath(),"C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe","C:/Program Files/Google/Chrome/Application/chrome.exe"].find(p=>p && fs.existsSync(p));
  const browser=await playwright.chromium.launch({executablePath:exe,headless:true,args:["--disable-background-networking","--disable-sync","--disable-component-update"]});
  try{
    const counts=await Promise.all([run("windows",browser),run("android",browser)]);
    const p=await browser.newPage({viewport:{width:1380,height:900},offline:true});
    await p.goto(pathToFileURL(path.join(__dirname,"atlas.html")).href);
    assert.equal(await p.locator(".entry").count(),pages.length);
    await p.locator('[data-platform="android"]').click();
    await p.locator('.entry[data-screen="packets"]').click();
    await p.frameLocator("iframe").locator('#inspector').getByText("IP-пакет",{exact:true}).waitFor();
    await p.locator("#variant").selectOption("partial");
    await p.frameLocator("iframe").locator("#inspector").getByRole("heading",{name:"Только счётчики"}).waitFor();
    await p.close();
    assert.deepEqual(consoleErrors,[]);assert.deepEqual(attemptedHttp,[]);assert.deepEqual(failures,[]);
    console.log(JSON.stringify({screens:pages.length,windows:counts[0].count,android:counts[1].count,additionalLayoutChecks:counts[0].layouts+counts[1].layouts,httpRequests:attemptedHttp.length,errors:failures.length}));
  }finally{await browser.close();}
})().catch(error=>{console.error(error);if(failures.length)console.error(failures.slice(0,20));if(consoleErrors.length)console.error(consoleErrors.slice(0,4));process.exitCode=1;});
