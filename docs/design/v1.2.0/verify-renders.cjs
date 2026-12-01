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
const folder=path.resolve(process.argv[2]||__dirname);
const catalog=path.join(folder,"renders");
assert.ok(fs.statSync(path.join(catalog,"library.webp")).size>500);
const data=vm.runInNewContext(fs.readFileSync(path.join(catalog,"frames.js"),"utf8")+";renderCatalog");
const design=data.items.filter(entry=>entry.source==="design" && entry.type!=="Действие");
const ids=platform=>design.filter(entry=>entry.platform===platform).map(entry=>entry.id).sort();
assert.equal(ids("windows").length,data.screens);
assert.deepEqual(ids("windows"),ids("android"));
const files=new Set();
for(const item of data.items)for(const state of item.variants)for(const frame of state.frames){
  assert.match(frame.image,/^images\/(windows|android)\/(?:[A-Za-z0-9-]+\/)*[A-Za-z0-9-]+\.webp$/);
  assert.ok(!files.has(frame.image));
  assert.ok(fs.statSync(path.join(catalog,frame.image)).size>500);
  files.add(frame.image);
}
const entry=pathToFileURL(path.join(catalog,"index.html")).href;
async function image(page) {
  assert.ok(await page.locator("#frame").evaluate(async element=>{await element.decode();return element.naturalWidth>0;}));
  assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth+1));
}
(async()=>{
  const executablePath=[process.env.LERNET_BROWSER,playwright.chromium.executablePath(),
    "C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe","C:/Program Files/Google/Chrome/Application/chrome.exe"
  ].find(exe=>exe&&fs.existsSync(exe));
  const browser=await playwright.chromium.launch({executablePath,headless:true,
    args:["--disable-background-networking","--disable-sync","--disable-component-update"]});
  try{
    const ctx=await browser.newContext({offline:true,viewport:{width:1370,height:910},reducedMotion:"reduce"});
    const errors=[], http=[];
    ctx.on("request",request=>{if(/^https?:/.test(request.url()))http.push(request.url());});
    ctx.on("page",page=>page.on("pageerror",error=>errors.push(String(error))));
    const page=await ctx.newPage();
    await page.goto(entry);
    await image(page);
    await page.locator("#search").fill("Длина префикса");
    await page.locator("#screens").getByRole("button",{name:"Условия совпадения",exact:true}).click();
    await image(page);
    await page.locator("#search").fill("");
    await page.getByRole("button",{name:"Android",exact:true}).click();
    await image(page);
    await page.getByRole("button",{name:"Действия",exact:true}).click();
    await page.getByRole("button",{name:"Перетащить конфиг в другую папку",exact:true}).click();
    await page.getByRole("button",{name:"Следующий кадр"}).click();
    assert.match(await page.locator("#position").innerText(),/2 \/ 4.*назначения/);
    await image(page);
    const newTab=page.waitForEvent("popup");
    await page.getByRole("link",{name:/Открыть интерактивно/}).click();
    const prototype=await newTab;
    await prototype.locator('body[data-screen="library"] #primary-content [data-library-grip="profile/reserve"]').waitFor();
    await prototype.close();
    await page.getByRole("button",{name:"Рабочая область Эксперта и боковые панели",exact:true}).click();
    await page.getByRole("button",{name:"Следующий кадр"}).click();
    assert.match(await page.locator("#position").innerText(),/Библиотека открылась свайпом/);
    await image(page);
    await page.getByRole("button",{name:"Папки и конфиги в левой панели",exact:true}).click();
    await page.getByRole("button",{name:"Следующий кадр"}).click();
    assert.match(await page.locator("#position").innerText(),/Рабочая папка закрыта/);
    await image(page);
    await page.setViewportSize({width:390,height:844});
    await page.getByRole("button",{name:"Compose",exact:true}).click();
    await page.getByRole("button",{name:"DNS Эксперта",exact:true}).click();
    await page.getByRole("button",{name:"Ошибка IPv4",exact:true}).click();
    await image(page);
    assert.deepEqual(errors,[]);
    assert.deepEqual(http,[]);
    console.log(JSON.stringify({screensPerPlatform:data.screens,images:files.size,http:0}));
    await ctx.close();
  }finally{await browser.close();}
})().catch(error=>{console.error(error);process.exitCode=1;});
