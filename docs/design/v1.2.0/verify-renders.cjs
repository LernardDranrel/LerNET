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
const target=path.resolve(process.argv[2]||__dirname);
const standalone=path.extname(target)===".html";
const folder=standalone?__dirname:target;
const catalog=path.join(folder,"renders");
assert.ok(fs.statSync(path.join(catalog,"library.webp")).size>500);
assert.ok(fs.statSync(path.join(catalog,"source-display.webp")).size>500);
const data=vm.runInNewContext(fs.readFileSync(path.join(catalog,"frames.js"),"utf8")+";renderCatalog");
const design=data.items.filter(entry=>entry.source==="design" && entry.type!=="Действие");
const ids=platform=>design.filter(entry=>entry.platform===platform).map(entry=>entry.id).sort();
assert.equal(ids("windows").length,data.screens);
assert.deepEqual(ids("windows"),ids("android"));
const framesOf=catalogData=>catalogData.items.flatMap(item=>item.variants.flatMap(variant=>variant.frames));
const assetsOf=frames=>frames.flatMap(frame=>[frame.image,frame.animation?.image].filter(Boolean));
const frames=framesOf(data), files=new Set();
for(const name of assetsOf(frames)){
  assert.match(name,/^images\/(windows|android)\/(?:[A-Za-z0-9-]+\/)*[A-Za-z0-9-]+\.webp$/);
  assert.ok(!files.has(name));
  assert.ok(fs.statSync(path.join(catalog,name)).size>500);
  files.add(name);
}
if(standalone){
  const html=fs.readFileSync(target,"utf8");
  const block=html.match(/<script id="catalog-data" type="application\/json">([^]*?)<\/script>/);
  assert.ok(block,"В HTML нет встроенного каталога");
  const embedded=JSON.parse(block[1]);
  const embeddedAssets=assetsOf(framesOf(embedded));
  assert.equal(embeddedAssets.length,files.size);
  const prefix="data:image/webp;base64,";
  for(const [index,name] of [...files].entries()){
    const source=embeddedAssets[index];
    assert.ok(source.startsWith(prefix),name);
    assert.ok(Buffer.from(source.slice(prefix.length),"base64").equals(fs.readFileSync(path.join(catalog,name))),name);
  }
}
const entry=pathToFileURL(standalone?target:path.join(catalog,"index.html")).href;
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
    const errors=[], unexpected=[];
    ctx.on("request",request=>{
      const url=request.url();
      if(/^https?:/.test(url) || standalone && url!==entry && !url.startsWith("data:"))unexpected.push(url);
    });
    ctx.on("page",page=>page.on("pageerror",error=>errors.push(String(error))));
    const page=await ctx.newPage();
    await page.goto(entry);
    await image(page);
    await page.getByRole("button",{name:"Поля и команды",exact:true}).click();
    assert.ok(await page.locator("#screens button").count()>300);
    await page.locator("#search").fill("Длина префикса");
    await page.locator("#screens").getByRole("button",{name:"Длина префикса · бит",exact:true}).click();
    assert.equal(await page.locator("#control-index").getAttribute("aria-pressed"),"false");
    assert.equal(await page.locator("#search").inputValue(),"Длина префикса · бит");
    await page.locator("#screens").getByRole("button",{name:"Условия совпадения",exact:true}).click();
    await image(page);
    await page.locator("#zoom").click();
    const large=page.locator("#large-view[open]");
    await large.waitFor();
    await large.getByRole("button",{name:"100%",exact:true}).click();
    assert.ok(await large.locator("img").evaluate(async element=>{
      await element.decode();
      return element.naturalWidth>0 && element.getBoundingClientRect().width===element.naturalWidth;
    }));
    await page.keyboard.press("Escape");
    await large.waitFor({state:"hidden"});
    await page.locator("#zoom-pixels").click();
    assert.equal(await large.getAttribute("data-actual"),"true");
    await page.keyboard.press("Escape");
    await page.locator("#search").fill("Рабочая папка закрыта");
    await page.locator("#screens").getByRole("button",{name:"Папки и конфиги в левой панели",exact:true}).click();
    assert.match(await page.locator("#position").innerText(),/2 \/ 2.*Рабочая папка закрыта/);
    await image(page);
    await page.locator("#search").fill("");
    await page.getByRole("button",{name:"Android",exact:true}).click();
    await image(page);
    await page.getByRole("button",{name:"Действия",exact:true}).click();
    await page.getByRole("button",{name:"Дисплей гнезда",exact:true}).click();
    const captions=["Конфиг «Рабочий VPN»","Папка «Работа»","Папка переключилась","Нет доступного выхода"];
    for(const [index,caption] of captions.entries()){
      if(index)await page.getByRole("button",{name:"Следующий кадр"}).click();
      assert.ok((await page.locator("#position").innerText()).includes(caption));
      await image(page);
    }
    await page.getByRole("button",{name:"Провод и длинная стойка выходов",exact:true}).click();
    await page.getByRole("button",{name:"Следующий кадр"}).click();
    assert.match(await page.locator("#position").innerText(),/2 \/ 4.*гнезду выше окна/);
    await image(page);
    await page.getByRole("button",{name:"Закладки отчёта и запись источника",exact:true}).click();
    await page.getByRole("button",{name:"Следующий кадр"}).click();
    assert.match(await page.locator("#position").innerText(),/2 \/ 3.*записями интерфейсов/);
    await image(page);
    await page.getByRole("button",{name:"Перетащить конфиг в другую папку",exact:true}).click();
    await page.getByRole("button",{name:"Следующий кадр"}).click();
    assert.match(await page.locator("#position").innerText(),/2 \/ 4.*назначения/);
    await image(page);
    const liveLink=page.getByRole("link",{name:/Открыть интерактивно/});
    if(standalone)assert.equal(await liveLink.count(),0);
    else {
      const newTab=page.waitForEvent("popup");
      await liveLink.click();
      const prototype=await newTab;
      await prototype.locator('body[data-screen="library"] #primary-content [data-library-grip="profile/reserve"]').waitFor();
      await prototype.close();
    }
    await page.getByRole("button",{name:"Рабочая область Эксперта и боковые панели",exact:true}).click();
    await page.getByRole("button",{name:"Следующий кадр"}).click();
    assert.match(await page.locator("#position").innerText(),/Библиотека открылась свайпом/);
    await image(page);
    await page.getByRole("button",{name:"Папки и конфиги в левой панели",exact:true}).click();
    await page.getByRole("button",{name:"Следующий кадр"}).click();
    assert.match(await page.locator("#position").innerText(),/Рабочая папка закрыта/);
    await image(page);
    await page.getByRole("button",{name:"Папка как источник VPN",exact:true}).click();
    await page.getByRole("button",{name:"Следующий кадр"}).click();
    assert.match(await page.locator("#position").innerText(),/Папка выбрана/);
    await image(page);
    await page.getByRole("button",{name:"Проверка пути с закреплённым журналом",exact:true}).click();
    await page.getByRole("button",{name:"Следующий кадр"}).click();
    await page.getByRole("button",{name:"Следующий кадр"}).click();
    assert.match(await page.locator("#position").innerText(),/Журнал остаётся на месте/);
    await image(page);
    await page.getByRole("button",{name:"Замена кассеты",exact:true}).click();
    await page.getByRole("button",{name:"Следующий кадр"}).click();
    await image(page);
    const picture=page.locator("#frame"), poster=await picture.getAttribute("src");
    const play=page.getByRole("button",{name:"Показать движение"});
    await play.click();
    assert.ok(await picture.getAttribute("src")!==poster);
    await image(page);
    await page.getByRole("button",{name:"Остановить движение"}).click();
    assert.ok(await picture.getAttribute("src")===poster);
    await page.getByRole("button",{name:"Поворот колец IPv4",exact:true}).click();
    await page.getByRole("button",{name:"Следующий кадр"}).click();
    assert.match(await page.locator("#position").innerText(),/255.*254/);
    await image(page);
    await page.getByRole("button",{name:"Пружинный ползунок папки",exact:true}).click();
    await page.getByRole("button",{name:"Следующий кадр"}).click();
    assert.match(await page.locator("#position").innerText(),/Пружина возвращает/);
    await play.click();await image(page);
    await page.getByRole("button",{name:"Следующий кадр"}).click();
    assert.match(await page.locator("#position").innerText(),/Правый контакт выбран/);
    if(!standalone){
      const popup=page.waitForEvent("popup");await liveLink.click();
      const form=await popup;
      const thumb=form.locator("dialog[open] .spring-thumb");
      await thumb.waitFor();
      assert.equal(await thumb.evaluate(el=>getComputedStyle(el).touchAction),"none");
      await form.locator("#folder-name").fill("Калибровка");
      await form.locator('.spring-end[data-side="right"]').press("Enter");
      await form.locator('body[data-screen="library"]').waitFor();
      assert.match(await form.locator("#library-pane").textContent(),/Калибровка/);
      await form.close();
    }
    await page.getByRole("button",{name:"Маска адреса прямого DNS",exact:true}).click();
    await page.getByRole("button",{name:"Следующий кадр"}).click();
    assert.match(await page.locator("#position").innerText(),/октет в положении 255/);
    await image(page);
    if(!standalone){
      const popup=page.waitForEvent("popup");await liveLink.click();
      const dns=await popup;
      await dns.locator("#x-direct-part-3").press("End");
      assert.equal(await dns.locator("#x-direct").inputValue(),"192.0.2.255");
      await dns.close();
    }
    await page.getByRole("button",{name:"Клавиша редактора правила",exact:true}).click();
    await page.getByRole("button",{name:"Следующий кадр"}).click();
    assert.match(await page.locator("#position").innerText(),/утапливает круглую клавишу/);
    await image(page);
    await page.getByRole("button",{name:"Переподключение кабеля правила",exact:true}).click();
    await page.getByRole("button",{name:"Следующий кадр"}).click();
    assert.match(await page.locator("#position").innerText(),/Кабель ведёт от правила/);
    await image(page);
    await page.getByRole("button",{name:"Органы управления профиля",exact:true}).click();
    await page.getByRole("button",{name:"Следующий кадр"}).click();
    assert.match(await page.locator("#position").innerText(),/селектор выбрал транспорт/);
    await image(page);
    await page.getByRole("button",{name:"Катушка при прохождении трафика",exact:true}).click();
    await page.getByRole("button",{name:"Показать движение"}).click();
    await image(page);
    await page.getByRole("button",{name:"Следующий кадр"}).click();
    assert.match(await page.locator("#position").innerText(),/катушка остановлена/);
    assert.equal(await page.locator("#motion-control").isVisible(),false);
    await page.setViewportSize({width:390,height:844});
    await page.getByRole("button",{name:"Compose",exact:true}).click();
    await page.getByRole("button",{name:"DNS Эксперта",exact:true}).click();
    await page.getByRole("button",{name:"Ошибка IPv4",exact:true}).click();
    await image(page);
    assert.deepEqual(errors,[]);
    assert.deepEqual(unexpected,[]);
    console.log(JSON.stringify({standalone,screensPerPlatform:data.screens,images:frames.length,animations:files.size-frames.length,http:0}));
    await ctx.close();
  }finally{await browser.close();}
})().catch(error=>{console.error(error);process.exitCode=1;});
