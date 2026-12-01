const fs = require("node:fs");
const path = require("node:path");
const os = require("node:os");
const vm = require("node:vm");
const { pathToFileURL } = require("node:url");
const assert = require("node:assert/strict");
let playwright;
try { playwright = require("playwright"); } catch {
  playwright = require(path.join(os.homedir(),".cache/codex-runtimes/codex-primary-runtime/dependencies/node/node_modules/playwright"));
}
const data = vm.runInNewContext(fs.readFileSync(path.join(__dirname,"catalog.js"),"utf8")+
  ";({ids:directions.map(d=>d.id),pages:Object.keys(styleData.pages),states:Object.keys(styleData.states),status:styleData.status})");
const model = vm.runInNewContext(fs.readFileSync(path.join(__dirname,"session.js"),"utf8")+";sessionDemo");
const preview = pathToFileURL(path.join(__dirname,"preview.html")).href;
const gallery = pathToFileURL(path.join(__dirname,"index.html")).href;
const screenshots = process.env.LERNET_STYLE_SHOTS;
const errors = [], http = [], problems = [], boxes = {};
const mainPages = ["connection","expert"];
const phaseText = data.status;

function reducerCheck() {
  const off = model.initial("off","vpn","nl");
  assert.equal(model.reduce(off,{type:"stop"}),null);
  const start = model.reduce(off,{type:"start",mode:"vpn",profile:"nl"});
  const check = model.reduce(start.state,start.effect);
  assert.equal(check.state.phase,"checking");
  const stop = model.reduce(check.state,{type:"stop",next:{mode:"expert",profile:"de"}});
  assert.equal(model.reduce(stop.state,check.effect),null);
  assert.equal(model.reduce(stop.state,{type:"start",mode:"expert"}),null);
  const next = model.reduce(stop.state,stop.effect);
  assert.equal(next.state.owner,"expert");
  assert.equal(next.state.profile,"de");
  const retry = model.reduce(model.initial("timeout","vpn","nl"),{type:"check"});
  assert.equal(model.reduce(retry.state,retry.effect).state.phase,"timeout");
}
function watch(page) {
  page.setDefaultTimeout(5200);
  page.on("pageerror",error=>errors.push(String(error)));
  page.on("request",request=>{if(/^https?:/.test(request.url()))http.push(request.url());});
}
const url = (theme,screen,state="online") => preview+"?"+new URLSearchParams({theme,screen,state});
async function load(page,theme,screen,state="online") {
  await page.goto(url(theme,screen,state),{waitUntil:"load"});
  await page.waitForFunction(([s,t])=>document.body.dataset.page===s && document.body.dataset.phase===t,[screen,state]);
}
async function selectFixture(page,screen,state) {
  await page.evaluate(([screen,state])=>window.postMessage({kind:"lernet-style-control",screen,state},"*"),[screen,state]);
  await page.waitForFunction(([s,t])=>document.body.dataset.page===s && document.body.dataset.phase===t,[screen,state]);
}
async function layout(page,label) {
  const found=await page.evaluate(()=>{
    const result=[];
    for (const n of [document.documentElement,...document.querySelectorAll(".titlebar,.commandbar,.work,.surface,.sidebar,.control-frame,dialog[open]")]) {
      if(n.clientWidth && n.scrollWidth > n.clientWidth + 2)result.push(n.tagName+"."+n.className);
    }
    if([...document.images].some(img=>img.complete&&!img.naturalWidth))result.push("broken image");
    const control=document.querySelector("#mechanism");
    if(control){
      const canvas=control.querySelector("canvas");
      if(!canvas.width || !canvas.height)result.push("missing canvas");
      if(!control.getAttribute("aria-label")||!document.querySelector("#connection-state"))result.push("missing control name");
    }
    return result;
  });
  if(found.length)problems.push(label+" — "+found.join(", "));
}
async function paintReady(page){
  await page.evaluate(()=>new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve))));
  assert.ok(await page.locator("#mechanism canvas").evaluate(canvas=>{
    const {width:w,height:h}=canvas;
    return w>0 && h>0 && canvas.getContext("2d").getImageData(w/2,h/2,1,1).data[3]>0;
  }));
}
async function saveShot(page,name) {
  await paintReady(page);
  const box=await page.locator("#mechanism canvas").boundingBox();
  boxes[name]=box;
  if(screenshots)await page.screenshot({path:path.join(screenshots,name+".png"),animations:"disabled"});
}
async function visualCases(page,device) {
  const mobile=device==="android";
  await page.setViewportSize(mobile?{width:390,height:780}:{width:1200,height:756});
  let count=0;
  for(const theme of data.ids){
    for(const screen of mainPages){
      await load(page,theme,screen);
      await saveShot(page,theme+"-"+device+(screen==="expert"?"-expert":""));
      const before=await page.locator("#mechanism").boundingBox();
      for(const state of data.states){
        await selectFixture(page,screen,state);
        assert.equal(await page.locator("#connection-state").innerText(),phaseText[state][screen==="expert"?"expert":"vpn"]);
        assert.equal(await page.locator("body").getAttribute("data-tone"),phaseText[state].tone);
        const after=await page.locator("#mechanism").boundingBox();
        if(Math.abs(before.x-after.x)>1 || Math.abs(before.y-after.y)>1)problems.push(theme+"/"+device+"/"+screen+"/"+state+" — mechanism moved");
        await layout(page,theme+"/"+device+"/"+screen+"/"+state);
        count++;
      }
    }
    for(const screen of data.pages.filter(page=>!mainPages.includes(page))){
      await selectFixture(page,screen,"online");await layout(page,theme+"/"+device+"/"+screen);count++;
    }
  }
  return count;
}
async function drag(page,dy) {
  const {x,y,width,height}=await page.locator("#mechanism canvas").boundingBox();
  await page.mouse.move(x+width/2,y+height*.66);
  await page.mouse.down();
  await page.mouse.move(x+width/2,y+height*.66+dy,{steps:10});
  return page.mouse.up();
}
async function hardwareCases(page,device){
  const control=page.locator("#mechanism");
  if(device==="windows"){
    await load(page,"stock","expert","off");
    await drag(page,-29);assert.equal(await control.getAttribute("aria-checked"),"false");
    await drag(page,-55);await page.waitForFunction(()=>document.body.dataset.phase==="starting");
    assert.equal(await control.isDisabled(),true);
    await page.waitForFunction(()=>document.body.dataset.phase==="online");
    assert.equal(await control.getAttribute("aria-checked"),"true");
    await drag(page,58);
    assert.equal(await page.locator('dialog').isVisible(),true);await page.keyboard.press("Escape");
    assert.equal(await control.getAttribute("aria-checked"),"true");
    await control.focus();await page.keyboard.press("ArrowDown");
    await page.locator('dialog [data-op="stop"]').click();await page.waitForFunction(()=>document.body.dataset.phase==="stopping");
    assert.equal(await control.isDisabled(),true);await page.waitForFunction(()=>document.body.dataset.phase==="off");
  }else{
    await load(page,"stock","connection","off");await control.tap();
    await page.waitForFunction(()=>document.body.dataset.phase==="checking");await control.tap();
    await page.locator('dialog [data-op="stop"]').tap();await page.waitForFunction(()=>document.body.dataset.phase==="off");
    await load(page,"lightpipe","expert","timeout");assert.equal(await control.getAttribute("aria-checked"),"true");
    assert.equal(await page.locator("body").getAttribute("data-tone"),"bad");
    await control.tap();await page.getByRole("button",{name:"Отмена",exact:true}).tap();assert.equal(await control.getAttribute("aria-checked"),"true");
  }
  await load(page,"copper","connection","online");
  await page.locator('.mode-tabs [data-mode="expert"]').click();
  assert.match(await page.locator("#connection-state").innerText(),/VPN уже включён/);
  await page.locator('#work [data-op="hardware"].key').click();
  assert.match(await page.locator("#detail-title").innerText(),/Сменить владельца/);
  await page.locator('dialog [data-op="handoff"]').click();
  await page.waitForFunction(()=>document.body.dataset.phase==="online");
  assert.match(await page.locator("#connection-state").innerText(),/Работает/);
  await load(page,"grip","expert","stopFailed");
  assert.match(await page.locator("#connection-state").innerText(),/не подтверждена/);
  await page.locator('#work [data-op="hardware"].key').click();
  await page.locator('dialog [data-op="stop"]').click();await page.waitForFunction(()=>document.body.dataset.phase==="off");
}
async function workCases(page,device){
  await load(page,"steel","traffic");
  await page.locator("#flow-filter").fill("wiki.office");
  await page.locator('#flow-list [data-op="flow"]').click();
  await page.getByRole("button",{name:"Передачи",exact:true}).click();
  assert.match(await page.locator(".inspector").innerText(),/IP-пакет.*TCP SYN/);
  await page.getByRole("button",{name:"Решение",exact:true}).click();
  await page.locator('[data-op="recorded-rule"]').click();
  assert.match(await page.locator("dialog").innerText(),/ревизия 12/);
  await page.locator('dialog [data-op="open-rule"]').click();
  await page.locator("#rule-host").fill("bad..example");
  assert.equal(await page.locator('[data-op="save-rule"]').isDisabled(),true);
  await page.locator("#rule-host").fill("office.example");
  await page.locator("#rule-target").selectOption("direct");
  assert.match(await page.locator("#rule-result").innerText(),/Напрямую/);
  await page.locator('[data-op="save-rule"]').click();
  await page.locator('[data-op="save-rules"]').click();
  await page.locator('[data-op="review-apply"]').click();
  await page.locator('[data-op="apply"]').click();
  await page.locator('[data-op="return-linked"]').click();
  assert.equal(await page.locator("#flow-filter").inputValue(),"wiki.office");
  await page.locator('[data-op="recorded-rule"]').click();
  assert.match(await page.locator("dialog").innerText(),/ревизия 12[\s\S]*Рабочий VPN/);
  await page.keyboard.press("Escape");
  await page.locator('.title-tools [data-page="network"]').click();
  await page.locator('[data-op="evidence"][data-i="0"]').click();
  assert.match(await page.locator(".inspector").innerText(),/192\.0\.2\.54:53/);
  await page.locator('[data-op="dns"][data-i="backup"]').click();
  await page.locator("#dns-port").fill("65536");assert.equal(await page.locator('[data-op="save-dns"]').isDisabled(),true);
  await page.locator("#dns-port").fill("5353");await page.locator('[data-op="save-dns"]').click();
  assert.equal(await page.locator("body").getAttribute("data-phase"),"online");
  await page.locator('[data-op="dns"][data-i="backup"]').click();
  assert.equal(await page.locator("#dns-port").inputValue(),"5353");
  await page.keyboard.press("Escape");
  await load(page,"graphite","settings");
  await page.locator("#motion").check();assert.equal(await page.locator("body").getAttribute("data-motion"),"reduce");
  if(device==="android"){
    await page.locator('.titlebar [data-op="profiles"]').tap();
    await page.locator('dialog [data-op="profile-modal"][data-i="de"]').tap();
    assert.match(await page.locator("#notice").innerText(),/следующего подключения/);
  }else{
    await page.locator('#side-query').fill("Германия");assert.equal(await page.locator(".sidebar .profile-option").count(),1);
  }
}
async function narrow(page) {
  let count=0;
  for(const width of [320,680,768,1024]){
    await page.setViewportSize({width,height:760});
    for(const screen of ["connection","expert","routes","traffic","network"]){
      await load(page,"segments",screen,"stopFailed");await layout(page,width+"/"+screen);count++;
    }
  }
  return count;
}
async function galleryCases(page) {
  await page.setViewportSize({width:1360,height:900});await page.goto(gallery);assert.equal(await page.locator(".card").count(),10);
  for(const device of ["windows","android"]){
    await page.locator('#catalog-device [data-device="'+device+'"]').click();
    for(const cover of ["expert","connection"]){
      await page.locator('#catalog-screen [data-cover="'+cover+'"]').click();
      for(const img of await page.locator(".card-cover img").all()){
        await img.scrollIntoViewIfNeeded();
        assert.ok(await img.evaluate(async el=>{try{await el.decode();return el.naturalWidth>0;}catch{return false;}}));
      }
    }
  }
  await page.locator('[data-pick="stock"]').click();await page.locator('[data-pick="enamel"]').click();await page.locator("#short").click();
  assert.equal(await page.locator(".card").count(),2);assert.match(await page.locator("#picks-text").inputValue(),/01 · Штатный, 08 · Эмаль/);
  await page.reload();await page.locator("#short").click();assert.equal(await page.locator(".card").count(),2);
  await page.locator("#compare").click();assert.equal(await page.locator("iframe").count(),2);
  await page.locator("#screen").selectOption("expert");await page.locator("#state").selectOption("timeout");
  for(const f of page.frames().filter(f=>f!==page.mainFrame()))await f.waitForFunction(()=>document.body.dataset.page==="expert" && document.body.dataset.phase==="timeout");
  await page.frameLocator("iframe").first().locator('#commandbar [data-page="routes"]').click();
  await page.waitForFunction(()=>document.getElementById("screen").value==="routes");
  await page.frameLocator("iframe").last().locator('#commandbar [data-page="routes"][aria-current="page"]').waitFor();
  await page.getByLabel("Правый вариант").selectOption("steel");
  await page.locator('#review-device [data-device="windows"]').click();
  const link=page.url();await page.goto("about:blank");await page.goto(link);assert.equal(await page.getByLabel("Правый вариант").inputValue(),"steel");
  await page.locator("#back").click();await page.locator("#all").click();await page.locator("#card-collar").click();
  await page.getByRole("button",{name:"Следующий вариант"}).click();assert.match(await page.locator("#review-title").innerText(),/01 · Штатный/);
  await page.setViewportSize({width:360,height:740});await page.locator('#review-device [data-device="android"]').click();
  assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1));
  const compose=page.locator("#compose-preview");
  assert.equal(await compose.isVisible(),false);
  await page.goto(gallery+"#v=lightpipe&device=android");
  await compose.waitFor({state:"visible"});
  const dnsPreview=page.locator("#dns-preview");
  await dnsPreview.waitFor({state:"visible"});
  assert.match(await dnsPreview.getAttribute("href"),/theme=lightpipe.*editor=dns/);
  const imagePath=path.join(__dirname,await compose.getAttribute("href"));
  assert.ok(fs.statSync(imagePath).size>0,"the Compose board is packaged with the gallery");
  assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1));
  await page.locator("#back").click();
  assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1));
}
async function lightGuideForms(page) {
  await page.emulateMedia({reducedMotion:"reduce"});
  for(const width of [320,390,1200]){
    await page.setViewportSize({width,height:760});
    await page.goto(url("lightpipe","expert")+"&editor=dns");
    const form=page.locator('dialog[data-editor="expert-dns"]');
    const save=form.locator('[data-op="save-expert-dns"]');
    const source=form.getByRole("button",{name:"Свой сервер"});
    const before=await source.boundingBox();
    await source.click();
    assert.ok(Math.abs((await source.boundingBox()).y-before.y)<2,`selecting a DNS source keeps the controls in place at ${width}px`);
    assert.equal(await form.locator("#expert-dns-target").innerText(),"10.20.30.53");
    if(screenshots)await page.screenshot({path:path.join(screenshots,"dns-form-"+width+".png")});
    const first=form.locator('[data-octet="0"]');
    const middle=form.locator('[data-octet="1"]');
    await first.focus();await page.keyboard.press(".");
    assert.equal(await middle.evaluate(el=>document.activeElement===el),true);
    await middle.evaluate(el=>{
      const payload=new DataTransfer();
      payload.setData("text/plain","224.21.30.54");
      el.dispatchEvent(new ClipboardEvent("paste",{bubbles:true,cancelable:true,clipboardData:payload}));
    });
    assert.equal(await first.inputValue(),"224");
    assert.equal(await middle.inputValue(),"21");
    assert.match(await form.locator("#expert-dns-hint").innerText(),/от 1 до 223/);
    assert.equal(await save.isDisabled(),true);
    await layout(page,"Light Guide DNS error / "+width);
    if(screenshots)await page.screenshot({path:path.join(screenshots,"dns-error-"+width+".png")});
    await first.fill("172");
    assert.equal(await form.locator("#expert-dns-target").innerText(),"172.21.30.54");
    await save.click();
    assert.match(await page.locator('#work [data-op="expert-dns"]').innerText(),/172.21.30.54/);
    await page.locator('#work [data-op="expert-dns"]').click();
    await middle.fill("300");
    assert.equal(await save.isDisabled(),true);
    await page.keyboard.press("Escape");
    await page.locator('#work [data-op="expert-dns"]').click();
    assert.equal(await middle.inputValue(),"21");
    await page.keyboard.press("Escape");
  }
  await load(page,"lightpipe","protection");
  await page.locator('[data-op="dns"][data-i="backup"]').click();
  await page.locator("#dns-port").fill("65534");
  const up=page.getByRole("button",{name:"Увеличить порт"});
  await up.click();
  assert.equal(await page.locator("#dns-port").inputValue(),"65535");
  assert.equal(await up.isDisabled(),true);
  await page.getByRole("button",{name:"Уменьшить порт"}).click();
  assert.equal(await page.locator("#dns-port").inputValue(),"65534");
}
async function motionCases(page) {
  await page.emulateMedia({reducedMotion:"no-preference"});
  await page.setViewportSize({width:1200,height:756});
  const image=()=>page.locator("#mechanism canvas").evaluate(canvas=>canvas.toDataURL());
  await load(page,"stock","connection","off");await paintReady(page);
  const power=await page.locator("#mechanism").boundingBox(),x=power.x+power.width/2,y=power.y+power.height/2;
  await page.mouse.move(x,y);await page.waitForTimeout(260);
  const before=await image();await page.mouse.down();await page.waitForTimeout(260);
  assert.notEqual(await image(),before,"press changes the depth of the power face");
  await page.mouse.move(x+power.width,y);await page.mouse.up();
  assert.equal(await page.locator("body").getAttribute("data-phase"),"off");
  await load(page,"stock","expert","off");await paintReady(page);
  const handle=await page.locator("#mechanism canvas").boundingBox(),cx=handle.x+handle.width/2,cy=handle.y+handle.height*.68;
  await page.mouse.move(cx,cy);await page.waitForTimeout(250);const down=await image();
  await page.mouse.down();await page.mouse.move(cx,cy-29,{steps:9});await page.waitForTimeout(90);
  assert.notEqual(await image(),down,"the grip previews pointer travel");
  assert.equal(await page.locator("#mechanism").getAttribute("aria-checked"),"false");
  await page.mouse.up();await page.waitForTimeout(255);
  assert.equal(await page.locator("body").getAttribute("data-phase"),"off");
  assert.equal(await image(),down,"release inside the dead band returns the grip to its stop");
  await load(page,"lightpipe","connection","checking");await paintReady(page);
  const sweepStart=await image();await page.waitForTimeout(260);
  assert.notEqual(await image(),sweepStart,"the light sweep runs while the tunnel is being checked");
  await page.waitForTimeout(530);
  const sweepEnd=await image();await page.waitForTimeout(140);
  assert.equal(await image(),sweepEnd,"the sweep settles while the status remains visible");
  await page.emulateMedia({reducedMotion:"reduce"});
  await load(page,"lightpipe","connection","checking");await paintReady(page);
  const staticSweep=await image();await page.waitForTimeout(180);
  assert.equal(await image(),staticSweep,"reduced motion keeps the guide still");
  await page.emulateMedia({reducedMotion:"no-preference"});
  await selectFixture(page,"expert","timeout");await page.waitForTimeout(255);
  const lampIsRed=await page.locator("#mechanism canvas").evaluate(canvas=>{
    const {width:w,height:h}=canvas,s=Math.min(w/158,h/170);
    const x=Math.floor((w-158*s)/2+79*s),y=Math.floor((h-170*s)/2+24*s);
    const pixels=canvas.getContext("2d").getImageData(x-4,y-4,9,9).data;
    for(let i=0;i<pixels.length;i+=4)if(pixels[i]>175 && pixels[i]-pixels[i+1]>30 && pixels[i]-pixels[i+2]>30)return true;
    return false;
  });
  assert.ok(lampIsRed,"a raised lever can have a red lamp");
  assert.equal(await page.locator("#mechanism").getAttribute("aria-checked"),"true");
}
(async()=>{
  reducerCheck();
  if(screenshots)fs.mkdirSync(screenshots,{recursive:true});
  const executable=[process.env.LERNET_BROWSER,playwright.chromium.executablePath(),
    "C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe","C:/Program Files/Google/Chrome/Application/chrome.exe"].find(x=>x&&fs.existsSync(x));
  const browser=await playwright.chromium.launch({headless:true,executablePath:executable,args:["--disable-background-networking","--disable-sync","--disable-component-update"]});
  try{
    const counts=await Promise.all(["windows","android"].map(async device=>{
      const ctx=await browser.newContext({hasTouch:device==="android",reducedMotion:"reduce",offline:true});
      const page=await ctx.newPage();watch(page);
      const count=await visualCases(page,device);await hardwareCases(page,device);await workCases(page,device);
      await ctx.close();return count;
    }));
    let responsive=0;
    if(!process.argv.includes("--covers")){
      const ctx=await browser.newContext({offline:true,reducedMotion:"reduce"}),page=await ctx.newPage();watch(page);
      await galleryCases(page);responsive=await narrow(page);await motionCases(page);await lightGuideForms(page);await ctx.close();
    }
    assert.deepEqual(errors,[]);assert.deepEqual(http,[]);assert.deepEqual(problems,[]);
    if(screenshots)fs.writeFileSync(path.join(screenshots,"boxes.json"),JSON.stringify(boxes,null,2));
    console.log(JSON.stringify({designs:data.ids.length,windows:counts[0],android:counts[1],responsive,http:http.length,gallery:!process.argv.includes("--covers")}));
  } finally { await browser.close(); }
})().catch(err=>{console.error(err);if(errors.length)console.error(errors.slice(0,8));if(problems.length)console.error(problems.slice(0,12));process.exitCode=1;});
