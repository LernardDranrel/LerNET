/* Application surfaces that appeared in the native client after the original atlas. */
const workbenchExtensions = (() => {
  const selector=(id,label,value,options)=>({id,label,value,options,type:"select"});
  const check=(id,label,value)=>({id,label,value,type:"checkbox"});
  const item=(name,value,note,link)=>({name,value,note,link});
  const additions=[
    ["country-priority","Порядок стран","folder-policy","Список","Порядок поиска резерва в папке.",
      {title:"Страны резерва",facts:[["Владелец","Папка «Работа»"],["Порядок","От первой доступной страны к последней"]],links:["folder-policy"]}],
    ["folder-tools","Действия с папкой","folder","Меню","От имени и состава папки до её политики переключения.",
      {title:"Работа",items:[item("Имя папки","Работа","Надпись на обложке","folder-form"),item("Политика","Стабильность","Выбор следующей кассеты","folder-policy"),item("Добавить конфиг","В эту папку","Ссылка или файл","import"),item("Удаление папки","Состав","Посмотреть последствия","folder-delete")]}],
    ["corporate-exit","Корпоративный выход","exits","Редактор","Путь к корпоративным ресурсам через выбранный выход.",
      {title:"Привязка выхода",fields:[selector("adapter","Интерфейс","Учебный Ethernet",["Учебный Ethernet","Учебный Wi-Fi"]),selector("path","Путь","Через интерфейс",["Через интерфейс","Через внешний прокси"])],facts:[["Область","Корпоративный выход"],["Интерфейсы","Учебный снимок"]],links:["expert-adapters","simulate"]}],
    ["expert-adapters","Привязка интерфейса","expert","Список","Выбор сетевого интерфейса для правила Эксперта.",
      {title:"Интерфейсы источника",table:[["Интерфейс","Состояние"],["Учебный Ethernet","Доступен"],["Учебный Wi-Fi","Сохранён"]],links:["corporate-exit","adapters"]}],
    ["expert-safety","Защита и DNS","expert","Свойства","Политика при отказе и источник резолвера.",
      {title:"Контур защиты",fields:[selector("failure","При недоступности выхода","Блокировать",["Блокировать","Применить резерв схемы"]),selector("dns","Источник DNS","Схема",["Схема","Профиль","Исходная сеть"])],links:["expert-dns","protection","path"]}],
    ["expert-entry","Переход в Эксперт","expert","Процесс","Переход к сохранённой схеме и её текущему состоянию.",
      {title:"Схема «Общая»",facts:[["Сохранено","Ревизия 12"],["Выход","Рабочий VPN"]],links:["expert","graph"]}],
    ["edge-signal","Краевой индикатор","integration","Панель","Состояние сеанса и смена источника с края экрана.",
      {title:"Поверх экрана · beta",fields:[check("overlay","Разрешить краевой индикатор в примере",true)],links:["system-control","switch-profile"]}],
    ["optics","Механика органов управления","appearance","Просмотр","Проверка хода, геометрии и читаемости приборов.",
      {title:"Предметная съёмка",items:[item("Кассета","Замена","Выбор источника с фиксацией","switch-profile"),item("Рубильник","Две позиции","Состояние длительного сеанса","expert"),item("Барабаны","Четыре октета","Адрес на горизонтальной оси","expert-dns")]}]
  ];
  for(const [id,title,parent,type,purpose,spec] of additions){
    const row={id,title,parent,type,purpose,variants:["ready"]};
    designMap.byId[id]=row;designMap.screens.push(row);screenContent[id]=spec;
  }
  for(const [id,children] of [["folder-policy",["country-priority"]],["integration",["edge-signal"]],["appearance",["optics"]]]){
    const s=screenContent[id];if(s)s.links=[...new Set([...(s.links||[]),...children])];
  }
  const countries=["Германия","Нидерланды","Финляндия","Швеция"];
  let edgeOpen=false;
  const shade=(word)=>word.replace(/[&<>"]/g,c=>({"&":"&amp;","<":"&lt;",">":"&gt;",'"':"&quot;"}[c]));
  function priority(){
    return '<ol class="country-stack">'+countries.map((name,i)=>'<li><span class="rank">'+(i+1)+'</span><b>'+shade(name)+'</b><button type="button" aria-label="Выше · '+name+'" data-country-step="-1" data-rank="'+i+'" '+(i===0?"disabled":"")+'>↑</button><button type="button" aria-label="Ниже · '+name+'" data-country-step="1" data-rank="'+i+'" '+(i===countries.length-1?"disabled":"")+'>↓</button></li>').join("")+'</ol>';
  }
  function edge(){
    const enabled=document.getElementById("x-overlay")?.checked!==false;
    if(!enabled){edgeOpen=false;return '<div class="edge-sample" aria-label="Краевой индикатор выключен"></div>';}
    return '<div class="edge-sample"><button class="edge-glass" type="button" data-edge-toggle aria-label="Открыть краевой индикатор" aria-expanded="'+edgeOpen+'">!</button>'+
      (edgeOpen?'<section class="edge-tray"><b>Таймаут через VPN</b><small>Сервер ответил · 24 мс</small><button type="button" data-op="screen" data-id="switch-profile">Сменить источник</button></section>':'')+'</div>';
  }
  const depths=new Map(), transitions=new WeakMap();
  function radioKeys(){
    const reduced=matchMedia("(prefers-reduced-motion: reduce)").matches;
    for(const [selector,group] of [[".app-mode","mode"],["#work-tabs","sections"],[".route-views","view"]]){
      const bank=document.querySelector(selector);
      if(!bank)continue;
      bank.classList.add("radio-bank");
      if(group==="sections"){
        const ctx=document.createElement("canvas").getContext("2d");
        const buttons=[...bank.querySelectorAll("button")];
        if(buttons.length){
          const font=getComputedStyle(buttons[0]);
          ctx.font=font.fontWeight+" "+font.fontSize+" "+font.fontFamily;
          const widths=buttons.map(b=>ctx.measureText(b.textContent).width);
          const minCell=Math.max(44,Math.ceil(Math.max(...widths)*.80)+8);
          const available=Math.max(minCell,(bank.clientWidth-8-(buttons.length-1))/buttons.length);
          bank.style.setProperty("--cell-min",minCell+"px");
          buttons.forEach((b,i)=>b.style.setProperty("--legend-stretch",Math.min(1,(available-8)/widths[i])));
        }
      }
      for(const button of bank.querySelectorAll("button")){
        const id=group+"/"+(button.dataset.mode||button.dataset.nav||button.dataset.id);
        const target=button.matches('[aria-current="page"],[aria-pressed="true"]')?6:0;
        if(!button.firstElementChild){
          const label=document.createElement("span");
          label.textContent=button.textContent;
          button.replaceChildren(label);
        }
        const pending=transitions.get(button);
        if(pending?.target===target)continue;
        if(target&&bank.scrollWidth>bank.clientWidth){
          const socket=button.getBoundingClientRect(),rail=bank.getBoundingClientRect();
          if(socket.left<rail.left)bank.scrollLeft+=socket.left-rail.left-4;
          else if(socket.right>rail.right)bank.scrollLeft+=socket.right-rail.right+4;
        }
        if(pending)cancelAnimationFrame(pending.request);
        const start=depths.get(id)??target, since=performance.now();
        const action={target,request:0};
        transitions.set(button,action);
        function paint(now){
          if(!button.isConnected)return;
          const t=reduced||start===target?1:Math.min(1,(now-since)/(target?100:145));
          const depth=start+(target-start)*(1-Math.pow(1-t,2));
          depths.set(id,depth);
          button.style.setProperty("--cap-photo","var(--part-radio-"+Math.round(depth)+")");
          button.style.setProperty("--legend-y",(-15.5+11.5*depth/6)+"%");
          if(t<1)action.request=requestAnimationFrame(paint);
        }
        paint(since);
      }
    }
  }
  document.addEventListener("keydown",event=>{
    const key=event.target.closest(".radio-bank button");
    if(!key||!["ArrowLeft","ArrowRight","Home","End"].includes(event.key))return;
    const keys=[...key.parentElement.querySelectorAll("button:enabled")], i=keys.indexOf(key);
    const next=event.key==="Home"?0:event.key==="End"?keys.length-1:
      (i+keys.length+(event.key==="ArrowLeft"?-1:1))%keys.length;
    if(i===next)return;
    event.preventDefault();
    const group=key.parentElement.getAttribute("aria-label"),label=keys[next].textContent;
    keys[next].click();
    requestAnimationFrame(()=>[...document.querySelectorAll(".radio-bank")].find(b=>b.getAttribute("aria-label")===group)
      ?.querySelectorAll("button").forEach(b=>{if(b.textContent===label)b.focus()}));
  });
  function fill(){
    radioKeys();
    const root=document.querySelector("#primary-content");
    const id=document.body.dataset.screen;
    const path=document.querySelector("#inspector .path-panel .probe-scroll");
    if(path && !path.querySelector(".delay-instrument")){
      const step=path.querySelectorAll(".probe-step")[1];
      const value=step?.textContent.match(/(\d+)\s*мс/)?.[1];
      const dial=document.createElement("button");
      dial.type="button";dial.className="delay-instrument";dial.dataset.op="screen";dial.dataset.id="path";
      dial.setAttribute("aria-label","Путь до сервера · "+(value?value+" мс":"нет измерения"));
      const plate=window.workbenchMedia["meter-"+(value||"0")]||window.workbenchMedia["meter-0"];
      dial.innerHTML='<img alt=""><span class="meter-ends" aria-hidden="true"><i>0</i><i>100</i></span><span class="meter-scale">мс</span>'+
        '<span class="meter-caption">До сервера <b>'+(value?value+" мс":"Нет измерения")+'</b></span>';
      dial.querySelector("img").src=plate;path.prepend(dial);
    }
    const block=root?.querySelector(".block");
    if(block && (id==="country-priority"||id==="edge-signal") && !block.querySelector(".bench-control")){
      const control=document.createElement("div");control.className="bench-control";control.innerHTML=id==="country-priority"?priority():edge();block.prepend(control);
    }
    const head=document.querySelector(".page-head");
    if(!head)return;
    const group=family(id);
    head.dataset.family=group;
    const tag=head.querySelector(".plate-heading");
    const h=head.querySelector("h1");
    if(!tag && h){const wrap=document.createElement("div");wrap.className="plate-heading";h.before(wrap);wrap.append(h);}
    const slot=head.querySelector(".plate-heading");if(!slot)return;
    const symbols={library:"folder",editor:"drums",route:"board",path:"meter",report:"folio",settings:"jack"};
    const key=symbols[group];let ornament=slot.querySelector("img");
    if(!key){ornament?.remove();return;}
    if(!ornament){ornament=document.createElement("img");ornament.alt="";ornament.draggable=false;slot.append(ornament);}
    if(ornament.dataset.key!==key){ornament.dataset.key=key;ornament.src=window.workbenchMedia[key];}
  }
  function family(id){
    if(["profile","expert","stop","welcome","expert-entry","system-control","edge-signal"].includes(id))return "drive";
    if(["path","conflict","traffic","flow","recorded","packets","events","journal","expert-health","health","recovery"].includes(id))return "path";
    if(["dns-editor","expert-dns","profile-edit","profile-details","config-preview","extensions","imports","import","import-review","defaults","proxy","external","redirect"].includes(id))return "editor";
    if(designMap.path(id).some(x=>x.id==="library")||["folder-policy","country-priority","switch-profile","archive","subscription"].includes(id))return "library";
    if(designMap.path(id).some(x=>x.id==="network"))return "report";
    if(designMap.path(id).some(x=>["expert","routes"].includes(x.id)))return "route";
    return "settings";
  }
  document.addEventListener("click",event=>{
    const button=event.target.closest("[data-country-step],[data-edge-toggle]");
    if(!button)return;
    const control=button.closest(".bench-control");
    if(button.hasAttribute("data-country-step")){
      const start=Number(button.dataset.rank),end=start+Number(button.dataset.countryStep);
      if(end<0||end>=countries.length)return;
      [countries[start],countries[end]]=[countries[end],countries[start]];control.innerHTML=priority();
      control.querySelector('[data-rank="'+end+'"]:enabled')?.focus();
    }else{edgeOpen=!edgeOpen;control.innerHTML=edge();control.querySelector("[data-edge-toggle]").focus();}
  });
  document.addEventListener("change",event=>{
    if(event.target.id!=="x-overlay")return;
    queueMicrotask(()=>{const control=document.querySelector(".bench-control");if(control)control.innerHTML=edge();});
  });
  return {fill};
})();
