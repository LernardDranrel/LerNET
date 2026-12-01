(() => {
  "use strict";
  const $ = id => document.getElementById(id);
  const {pages, states, status, targets, evidence, flows, copy, match, modeFor} = styleData;
  const params = new URLSearchParams(location.search);
  const theme = directions.find(item => item.id === params.get("theme")) || directions[0];
  const homePage = mode => mode === "expert" ? "expert" : "connection";
  const escape = value => String(value ?? "").replace(/[&<>"']/g, char => ({
    "&":"&amp;", "<":"&lt;", ">":"&gt;", '"':"&quot;", "'":"&#39;"
  }[char]));
  const e = escape;
  const icon = id => '<span aria-hidden="true" class="ico ico-' + id + '"></span>';
  const validHost = value => value.length > 0 && value.length <= 253 && value.split(".")
    .every(label=>/^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$/i.test(label));
  function dnsHost(value){
    if(/^[0-9.]+$/.test(value)){
      const octets=value.split(".");
      return octets.length===4 && octets.every(s=>/^\d{1,3}$/.test(s) && Number(s)<=255);
    }
    if(value.includes(":")){
      if(!/^[a-f0-9:.]+$/i.test(value))return false;
      try{return new URL("http://["+value+"]/").hostname.startsWith("[");}catch{return false;}
    }
    return validHost(value);
  }
  const button = (op, label, cls = "key", value = "", disabled = false) =>
    '<button type="button" class="' + cls + '" data-op="' + op + '" data-i="' + e(value) + '"' +
    (disabled ? " disabled" : "") + ">" + e(label) + "</button>";
  const choose = (id, label, vals, current) =>
    '<div class="field"><label for="' + id + '">' + e(label) + '</label><select id="' + id + '">' +
    Object.entries(vals).map(([v,n]) => '<option value="' + e(v) + '"' + (v === current ? " selected" : "") + ">" + e(n) + "</option>").join("") + '</select></div>';
  const input = (id, label, val, attrs = "") =>
    '<div class="field"><label for="' + id + '">' + e(label) + '</label><input id="' + id + '" value="' + e(val) + '" ' + attrs + '></div>';
  const details = pairs => "<dl>" + pairs.map(([key,val]) => "<dt>"+e(key)+"</dt><dd>"+e(val)+"</dd>").join("") + "</dl>";
  const mono = value => '<span class="mono">' + e(value) + "</span>";
  const dot = '<i class="dot" aria-hidden="true"></i>';
  const chevron = '<span class="arrow" aria-hidden="true">›</span>';
  const original = copy(styleData.routes);
  const readPage = p => Object.hasOwn(pages,p) ? p : "connection";
  const readPhase = p => Object.hasOwn(states,p) ? p : "online";
  const initialPage = readPage(params.get("screen"));
  const vm = {
    page:initialPage, mode:modeFor(initialPage,params.get("space")==="expert"?"expert":"vpn"),
    library:copy(styleData.profiles), profile:"nl", query:"", collapsed:new Set(),
    filter:"", transport:"all", selectedFlow:0, flowTab:"path", selectedEvidence:0,
    rule:0, rules:copy(original), saved:copy(original), active:copy(original), rev:12, savedRev:12, ruleEdit:null, ruleView:"list",
    dnsByProfile:new Map(), dnsDraft:null, expertDns:{source:"network", address:"10.20.30.53"}, expertDnsDraft:null, linkedFrom:null,
    detail:false, returnTo:null, motion:false, scrolled:0
  };
  const sysReduced = matchMedia("(prefers-reduced-motion: reduce)");
  const reduced = () => vm.motion || sysReduced.matches;
  const work = $("work");
  const modal = $("detail");
  let noticeTimer, frameId;
  let shown = {position:status[readPhase(params.get("state"))].position, depth:0};
  let lightSweep = {phase:null, since:0};
  let press = null, hovered = false, skipClick = false, keyPressed = false;
  const motionDuration = 225;
  const lightGuide = theme.finish === "light";
  const colors = {muted:"#a0adc0", progress:"#abc5ff", warn:"#f0c780", ok:"#87ddbd", bad:"#ff9b9b"};
  const session = sessionDemo.controller(sessionDemo.initial(readPhase(params.get("state")),
    params.get("owner")==="expert"?"expert":params.get("owner")==="vpn"?"vpn":vm.mode,vm.profile), () => {
    render(); communicate();
  });
  const current = () => session.state;
  const facts = () => status[current().phase];
  const busy = () => ["starting", "stopping"].includes(current().phase);
  const otherOwner = () => current().owner && current().owner !== vm.mode;
  const profile = () => vm.library.find(item => item.id === vm.profile) || vm.library[0];
  const runtimeProfile = () => vm.library.find(item => item.id === current().profile) || profile();
  const isMobile = () => matchMedia("(max-width:680px)").matches;
  const dirty = () => JSON.stringify(vm.rules) !== JSON.stringify(vm.saved);
  const dnsRows = () => vm.dnsByProfile.get(vm.profile) || styleData.dns;
  const buttonStatus = () => vm.mode === "expert" ? facts().expert : facts().vpn;
  function communicate() {
    if(parent===window)return;
    parent.postMessage({kind:"lernet-style-view",theme:theme.id,screen:vm.page,state:current().phase,space:vm.mode,owner:current().owner},"*");
  }
  function setup() {
    const root = document.documentElement.style;
    const [bg, accent] = theme.colors;
    for (const [k,v] of Object.entries({bg,accent,panel:theme.panel,line:theme.line})) root.setProperty("--"+k,v);
    root.setProperty("--shell","color-mix(in srgb,"+theme.panel+" 56%,"+bg+")");
    root.setProperty("--rise","color-mix(in srgb,"+accent+" 12%,"+theme.panel+")");
    document.body.dataset.theme = theme.id;
    document.title = "LerNET · " + theme.name;
  }
  function tell(message){
    $("notice").textContent=message;
    clearTimeout(noticeTimer);
    noticeTimer=setTimeout(()=>{$("notice").textContent="";},2700);
  }
  function menuItem(id,label,glyph) {
    return '<button class="nav-key" data-page="'+id+'"'+(id===vm.page?' aria-current="page"':'')+'>'+icon(glyph)+'<span>'+label+'</span></button>';
  }
  const basicNav = [["connection","Главная","home"],["routes","Правила","tree"],["traffic","Журнал запросов","log"],["settings","Настройки","settings"]];
  const expertNav = [["expert","Пульт","tunnel"],["routes","Схема","tree"],["exits","Выходы","folder"],["simulate","Проверка пути","bolt"],["traffic","События","log"],["protection","Защита и DNS","shield"],["settings","Настройки","settings"]];
  function navigation() {
    $("modes").innerHTML=Object.entries({vpn:"VPN",expert:"Эксперт"}).map(([mode,name]) =>
      '<button class="seg-key" data-mode="'+mode+'" aria-pressed="'+(mode===vm.mode)+'">'+name+'</button>').join("");
    const bottom='<div class="side-bottom">'+menuItem("network","Анализ сети","network")+'</div>';
    if(vm.mode==="vpn"){
      $("sidebar").innerHTML='<div class="side-title"><span>Конфиги · '+vm.library.length+'</span>'+button("new-profile","+","tool")+
        '</div><input class="side-search" id="side-query" type="search" aria-label="Поиск конфигов" placeholder="Найти конфиг" value="'+e(vm.query)+'"><div id="side-list">'+library()+'</div>'+bottom;
      $("sidebar").querySelector('[data-op="new-profile"]').setAttribute("aria-label","Добавить конфиг");
    }else{
      $("sidebar").innerHTML='<div class="side-title">Рабочая схема</div>'+expertNav.map(([id,n,i])=>menuItem(id,n,i)).join("")+
        '<div class="side-bottom">'+button("profiles","Конфиги и папки","nav-key")+menuItem("network","Анализ сети","network")+'</div>';
    }
    if(vm.mode==="expert"){
      $("commandbar").innerHTML=isMobile()
        ? [expertNav[0],expertNav[1],expertNav[4]].map(([id,n,i])=>menuItem(id,n,i)).join("") +
          '<button data-op="more" class="nav-key">'+icon("menu")+'<span>Ещё</span></button>'
        : '<span class="minor-caption">Схема устройства · ревизия '+vm.rev+'</span>'+button("templates","Шаблоны ▾");
    }else{
      $("commandbar").innerHTML=basicNav.map(([id,n,i])=>menuItem(id,isMobile()&&id==="traffic"?"Журнал":n,i)).join("");
    }
    document.querySelectorAll(".title-tools [data-page]").forEach(b=>{
      if(b.dataset.page===vm.page)b.setAttribute("aria-current","page");else b.removeAttribute("aria-current");
    });
  }
  function profileRow(p,kind = "profile") {
    return '<button class="profile-option" data-op="'+kind+'" data-i="'+e(p.id)+'" aria-pressed="'+(p.id===vm.profile)+'"><span><b>'+
      e(p.name)+'</b><small>'+e(p.type)+'</small></span><span class="ms '+(p.serverMs?"ok":"")+'">'+(p.serverMs?p.serverMs+" мс":"—")+'</span></button>';
  }
  function library({dialog=false}={}) {
    const groupNames=[...new Set(vm.library.map(p=>p.group))];
    let markup="";
    for(const group of groupNames){
      const members=vm.library.filter(p=>p.group===group && [p.name,p.type,p.group].join(" ").toLowerCase().includes(vm.query.trim().toLowerCase()));
      if(!members.length)continue;
      const fold=group && vm.collapsed.has(group);
      markup+='<div class="side-group">'+(group?'<button class="folder" data-op="folder" data-i="'+e(group)+'" aria-expanded="'+!fold+'">'+icon("folder")+e(group)+'<span>'+members.length+' '+(fold?"›":"⌄")+'</span></button>':"")+
        (fold?"":members.map(p=>profileRow(p,dialog?"profile-modal":"profile")).join(""))+'</div>';
    }
    return markup||'<p class="meta inside">Совпадений нет.</p>';
  }
  function panel(title,body,action="") {
    return '<section class="surface"><div class="surface-head"><h2>'+e(title)+'</h2>'+action+'</div>'+body+'</section>';
  }
  function listRow(op,i,name,sub,val="",opts={}) {
    return '<button class="list-row'+(opts.selected?" selected":"")+'" data-op="'+op+'" data-i="'+e(i)+'"'+
      (opts.pressed!==undefined?' aria-pressed="'+opts.pressed+'"':"")+'><span><b>'+e(name)+'</b>'+
      (sub?'<small>'+e(sub)+'</small>':"")+'</span><span class="value '+(opts.tone||"")+'">'+e(val)+'</span>'+chevron+'</button>';
  }
  function heading(title,sub="",action="") {
    return '<div class="heading"><div><h1>'+e(title)+'</h1>'+(sub?'<p>'+e(sub)+'</p>':"")+'</div>'+action+'</div>';
  }
  function powerLabel() {
    if(otherOwner())return current().owner==="expert"?"Передать управление VPN":"Передать управление экспертной схеме";
    return ({
      off:vm.mode==="expert"?"Включить постоянный туннель":"Подключить VPN",starting:"Отменить запуск",
      checking:"Остановить VPN",stopping:"Остановка выполняется",stopFailed:"Повторить остановку"
    })[current().phase] || (vm.mode==="expert"?"Выключить постоянный туннель":"Отключить VPN");
  }
  function mechanism(kind) {
    const lever = kind==="lever", f=facts(), locked=current().phase==="stopping" || (lever && current().phase==="starting");
    return '<button id="mechanism" class="mechanism '+kind+'" data-op="hardware" aria-label="'+e(powerLabel())+'" aria-describedby="connection-state"'+
      (lever?' role="switch" aria-checked="'+Boolean(f.position && !otherOwner())+'"':"")+(locked?' disabled':"")+'>'+
      '<canvas aria-hidden="true"></canvas>'+(lever?'<span class="plate-word" aria-hidden="true">'+(otherOwner()?"ВЫКЛ":f.plate)+'</span>':"")+'</button>';
  }
  function connectionRows(){
    const f=current(), p=runtimeProfile(), attached=f.phase!=="off", measuring=f.phase==="checking";
    const rtt = f.phase==="holding"?"Последний ответ · "+(p.serverMs??"—")+" мс":
      f.phase==="off"?"Нет свежего замера":(p.serverMs?p.serverMs+" мс":"Нет ответа");
    const tunnel = ({online:"32 мс",checking:"Проверяем…",timeout:"Таймаут · 15 с",holding:"Нет исходной сети",off:"Отключено",starting:"Ожидаем запуска",stopping:"Остановка",stopFailed:"Состояние не подтверждено"})[f.phase];
    return [
      {label:"Интернет через VPN",value:tunnel,tone:status[f.phase].tone,detail:facts().hint},
      {label:"Сервер",value:rtt,tone:attached && !["holding","starting","stopping"].includes(f.phase) && p.serverMs?"ok":"",detail:p.host+" · доступность самого узла"},
      {label:"Путь до сервера",value:attached && !measuring?"Открыть":"Последний снимок",tone:"",detail:"Три шага из учебного снимка"}
    ];
  }
  function vpnHome() {
    const selected=profile(), active=runtimeProfile(), pending=active.id!==selected.id && current().phase!=="off";
    const f=facts();
    const how=otherOwner()?"Нажмите для перехода к подтверждению":(current().phase==="stopping"?"Ожидаем подтверждение":powerLabel());
    const profileLine='<div class="surface profile-line"><button class="profile-option" data-op="profiles">'+icon(lightGuide?"tree":"folder")+
      '<span><b>'+e(selected.name)+'</b><small>'+e(pending?"Следующее подключение · сейчас "+active.name:selected.group?selected.group+" · "+selected.type:selected.type)+'</small></span>'+chevron+
      '</button>'+button("page","Правила","key","routes")+button("dns-list","DNS","key text")+'</div>';
    const checkRows=connectionRows().map((r,i)=>listRow("reading",i,r.label,"",r.value,{tone:r.tone})).join("");
    const check=button("check","Проверить","key","",!["online","timeout","holding"].includes(current().phase));
    return '<div class="home"><section class="power-stage"><div>'+mechanism("power")+
      '<h1 id="connection-state">'+e(otherOwner()?"Работает экспертная схема":f.vpn)+'</h1><p>'+e(otherOwner()?"Сеанс доступен в режиме «Эксперт».":f.hint)+'</p>'+
      '<span class="command-hint">'+e(how)+'</span></div></section>'+profileLine+
      panel("Связь",'<div class="link-readings">'+checkRows+'</div>',check)+button("page","Журнал запросов ›","key journal-link","traffic")+'</div>';
  }
  function expertHome() {
    const currentPhase=current().phase, engaged=facts().position && !otherOwner();
    const canHandoff=otherOwner() && !busy();
    const label=otherOwner()?"VPN уже включён":buttonStatus();
    return '<div class="pult">'+heading("Пульт")+
      '<div class="surface control-frame"><div class="lever-well">'+mechanism("lever")+'</div>'+
      '<section class="lever-data"><div class="lamp-key">'+dot+'Постоянный туннель</div><h2 id="connection-state">'+e(label)+
      '</h2><p>'+e(otherOwner()?"Обычный VPN владеет туннелем. Смену исполнителя можно подтвердить отдельно.":facts().hint)+'</p>'+
      details([["Положение",engaged?"Включён":"Выключен"],["Схема",currentPhase==="off"?"Сохранена · "+vm.savedRev:currentPhase==="stopping"||currentPhase==="stopFailed"?"Ожидает подтверждения":"Ревизия "+vm.rev]])+
      (canHandoff?button("hardware","Передать управление…","key"):
        currentPhase==="starting"?button("cancel-start","Отменить запуск","key"):
        currentPhase==="stopFailed"?button("hardware","Повторить остановку","key"):button("check","Проверить связь","key","",!["online","timeout","holding"].includes(currentPhase)))+
      '</section></div><div class="stats-strip">'+[
        ["Выходы",currentPhase==="off"?"Сохранены":currentPhase==="online"?"2 готовы из 2":"Открыть состояние","exits"],
        ["Соединения","4 в снимке","traffic"],["Защита и DNS",currentPhase==="off"?"Настройки":"Проверить состояние","protection"]
      ].map(([label,value,id])=>'<button class="stat" data-page="'+id+'"><span>'+label+'</span><b>'+value+' ›</b></button>').join("")+'</div>'+
      (lightGuide?panel("Параметры схемы",expertDnsRow()):"")+
      panel("Правила устройства",'<div class="rule-preview">'+vm.rules.map((r,i)=>listRow("open-rule",i,r.name,ruleScope(r),targets[r.target])).join("")+'</div>',button("page","Вся схема","key text","routes"))+'</div>';
  }
  function ruleScope(r) {
    if(r.kind==="fallback")return "Если предыдущие правила не подошли";
    return r.host + (r.kind==="suffix"?" и поддомены":" · точно");
  }
  function split(master,inspector) {
    return '<div class="split"><section class="surface master">'+master+'</section><aside class="surface inspector" aria-label="Сведения о выбранном объекте">'+
      '<div class="inside">'+button("close-detail","← К списку","key detail-back")+inspector+'</div></aside></div>';
  }
  function rulesPage() {
    const editing=vm.ruleEdit, rule=vm.rules[vm.rule];
    const switcher='<div class="segment selection-tabs" role="group" aria-label="Представление правил">'+
      [["list","Список"],["graph","Схема"]].map(([k,n])=>'<button class="seg-key" data-op="rule-view" data-i="'+k+'" aria-pressed="'+(vm.ruleView===k)+'">'+n+'</button>').join("")+'</div>';
    const rows=vm.ruleView==="list"
      ? '<div class="data-list">'+vm.rules.map((r,i)=>listRow("rule-select",i,r.name,ruleScope(r),r.enabled?targets[r.target]:"Выключено",{pressed:i===vm.rule,selected:i===vm.rule})).join("")+'</div>'
      : '<div class="schema"><div class="schema-root">Весь трафик</div><div class="branch-list">'+vm.rules.map((r,i)=>
        '<button class="branch" data-op="rule-select" data-i="'+i+'" aria-pressed="'+(i===vm.rule)+'"><b>'+e(r.name)+'</b>'+mono(r.enabled?targets[r.target]:"Выключено")+'</button>').join("")+'</div></div>';
    const inspector='<p class="meta">'+(editing?"Черновик правила":"Правило · ревизия "+vm.rev)+'</p><h2>'+e(rule.name)+'</h2>'+
      (editing?ruleEditor(editing):details([["Условие",ruleScope(rule)],["Выход",targets[rule.target]],["Состояние",rule.enabled?"Включено":"Выключено"]])+
        '<div class="inspector-actions">'+button("edit-rule","Изменить правило","key primary")+button("page","Проверка пути","key","simulate")+'</div>');
    const pending=vm.savedRev!==vm.rev;
    return '<div class="pult">'+heading(vm.mode==="expert"?"Схема правил":"Правила профиля",vm.mode==="expert"?"Правила устройства в порядке проверки":profile().name,
      vm.linkedFrom?button("return-linked","← "+pages[vm.linkedFrom.page],"key"):"")+
      split('<div class="toolbar">'+switcher+'</div>'+rows,inspector)+
      (dirty()||pending?'<div class="apply-row"><span>'+e(dirty()?"Изменения правил · ревизия "+vm.rev+" действует":"Сохранена ревизия "+vm.savedRev+" · применяется отдельно")+
      '</span><div>'+(dirty()?button("discard-rules","Отменить")+ ' '+button("save-rules","Сохранить схему","key primary"):
      button("review-apply","Применить…","key primary"))+'</div></div>':"")+'</div>';
  }
  function ruleEditor(r) {
    return (r.kind==="fallback"?"":choose("rule-kind","Совпадение",{suffix:"Домен и поддомены",exact:"Точный домен"},r.kind)+
      input("rule-host","Домен",r.host,'spellcheck="false" aria-describedby="rule-error"'))+
      choose("rule-target","Выход",targets,r.target)+'<label class="tog"><input type="checkbox" id="rule-enabled" '+(r.enabled?"checked":"")+'>Правило включено</label>'+
      '<p id="rule-result" class="meta"></p><p id="rule-error" class="errors" aria-live="polite"></p>'+
      '<div class="inspector-actions">'+button("cancel-rule","Отмена")+button("save-rule","Готово","key primary")+'</div>';
  }
  function flowRows() {
    const query=vm.filter.trim().toLowerCase();
    return flows.flatMap((f,i)=>{
      if(vm.transport!=="all" && f.proto!==vm.transport || ![f.host,f.app,f.ip].join(" ").toLowerCase().includes(query))return [];
      return listRow("flow",i,f.host,f.app+" · "+f.time,f.proto,{selected:vm.selectedFlow===i,pressed:vm.selectedFlow===i});
    }).join("")||'<p class="meta inside">В снимке совпадений нет.</p>';
  }
  function trafficPage(){
    const f=flows[vm.selectedFlow], r=original[f.rule];
    const tabs='<div class="segment selection-tabs" role="group" aria-label="Сведения о соединении">'+[["path","Решение"],["records","Передачи"]].map(([k,n])=>
      '<button class="seg-key" data-op="flow-tab" data-i="'+k+'" aria-pressed="'+(vm.flowTab===k)+'">'+n+'</button>').join("")+'</div>';
    const record = vm.flowTab==="path"?details([["Выход",targets[f.target]||"Не передан"],["Правило",r?.name||"Неизвестно"],["Ревизия",r?"12 · историческая":"Не передана"]])+
      (r?button("recorded-rule","Открыть записанное правило","key primary",vm.selectedFlow):""):'<p>'+e(f.record)+'</p>';
    const toolbar='<div class="toolbar"><input id="flow-filter" type="search" aria-label="Поиск соединений" placeholder="Найти домен, IP или программу" value="'+e(vm.filter)+'"><select id="flow-transport" aria-label="Транспорт">'+
      [["all","Все"],["TCP","TCP"],["UDP","UDP"]].map(([k,n])=>'<option value="'+k+'"'+(k===vm.transport?" selected":"")+'>'+n+'</option>').join("")+'</select></div>';
    return '<div class="pult">'+heading(vm.mode==="expert"?"События и соединения":"Журнал запросов","Снимок 09:42:18 · 4 соединения")+
      split(toolbar+'<div class="data-list" id="flow-list">'+flowRows()+'</div>',
        '<p class="meta">'+e(f.app+" · "+f.time)+'</p><h2>'+e(f.host)+'</h2>'+tabs+details([["Назначение",f.ip],["Транспорт",f.proto]])+record)+'</div>';
  }
  function networkPage(){
    const item=evidence[vm.selectedEvidence];
    const follow=item.kind==="dns"?button("dns","Открыть резервный DNS","key primary","backup"):
      item.kind==="flow"?button("jump-flow","Открыть соединение","key primary"):"";
    return '<div class="pult">'+heading("Анализ сети","Снимок · 09:42:18",button("export","Сохранить отчёт"))+
      split('<div class="surface-head"><h2>Выводы</h2><span class="meta">Записи источников</span></div>'+evidence.map((r,i)=>
        listRow("evidence",i,r.title,r.source,r.time,{tone:r.tone,selected:i===vm.selectedEvidence,pressed:i===vm.selectedEvidence})).join(""),
      '<p class="meta">'+e(item.source)+'</p><h2>'+e(item.title)+'</h2><p>'+e(item.detail)+'</p>'+
        details([["Время записи",item.time],["Источник",item.source]])+follow)+'</div>';
  }
  function exitsPage(){
    return '<div class="pult">'+heading("Выходы","Рабочая схема")+
      panel("Профили и прямой выход",listRow("profile-info",profile().id,"Рабочий VPN",profile().name,current().phase==="online"?"Готов":"Сохранён")+
        listRow("direct-info",0,"Напрямую","Исходная сеть",current().phase==="holding"?"Нет сети":"Доступен в снимке"))+'</div>';
  }
  function settingsPage(){
    return '<div class="pult">'+heading("Настройки")+
      panel("Профиль",listRow("profiles",0,"Конфиги и папки","Выбор следующего профиля",profile().name)+listRow("dns-list",0,"DNS профиля","Адрес, транспорт и порт","2 сервера"))+
      panel("Доступность",'<div class="inside"><label class="tog"><input id="motion" type="checkbox" '+(vm.motion?"checked":"")+'>Сократить анимацию элементов</label><p class="meta">Также учитывается системная настройка сокращения движения.</p></div>')+'</div>';
  }
  function protectionPage(){
    return '<div class="pult">'+heading("Защита и DNS","Данные одного учебного сеанса")+
      (lightGuide?panel("Прямые ветки",expertDnsRow()):"")+
      panel("DNS профиля",'<div class="link-readings">'+dnsRows().map(d=>listRow("dns",d.id,d.title,d.host,d.transport+" · "+d.port)).join("")+'</div>')+
      panel("Сведения о защите",'<div class="inside">'+details([["Проверено","DNS относится к выбранному профилю"],["Системный фильтр","Источник недоступен в снимке"]])+button("page","Открыть анализ сети","key","network")+'</div>')+'</div>';
  }
  function simulatePage(){
    const f=flows[0], chosen=vm.rules.find(r=>match(r,f));
    return '<div class="pult">'+heading("Проверка пути","Расчёт на полях записанного соединения")+
      panel(f.host,'<div class="inside">'+details([["Записанное решение · 12","Рабочий VPN"],["Действующая схема · "+vm.rev,targets[vm.active.find(r=>match(r,f))?.target]||"Не определён"],["Расчёт текущих правок",targets[chosen?.target]||"Не определён"],["Правило",chosen?.name||"Не определено"]])+
      button("open-rule","Открыть правило","key primary",Math.max(0,vm.rules.indexOf(chosen)))+'</div>')+'</div>';
  }
  const views={connection:vpnHome,expert:expertHome,routes:rulesPage,traffic:trafficPage,network:networkPage,
    exits:exitsPage,settings:settingsPage,protection:protectionPage,simulate:simulatePage};
  function focusKey(el) {
    if(!el || el===document.body)return "";
    if(el.id)return "#"+CSS.escape(el.id);
    for(const key of ["page","mode","op"]){
      if(el.dataset[key])return '[data-'+key+'="'+CSS.escape(el.dataset[key])+'"]'+
        (el.dataset.i!==undefined?'[data-i="'+CSS.escape(el.dataset.i)+'"]':"");
    }
    return "";
  }
  function restoreFocus(selector){
    if(!selector || modal.open)return;
    const el=[...document.querySelectorAll(selector)].find(node=>node.getClientRects().length && !node.disabled);
    if(el)el.focus({preventScroll:true});
  }
  function render({reset=false, focus=true}={}) {
    const top=work.scrollTop, focusSelector=focus?focusKey(document.activeElement):"";
    document.body.dataset.mode=vm.mode;document.body.dataset.page=vm.page;document.body.dataset.phase=current().phase;
    document.body.dataset.tone=facts().tone;document.body.dataset.motion=reduced()?"reduce":"full";
    navigation();work.innerHTML=views[vm.page]();work.classList.toggle("detail",vm.detail);
    $("statusbar").innerHTML='<span class="current">'+dot+'<b id="session-word">'+e(current().owner==="expert"?facts().expert:facts().vpn)+
      '</b></span><span class="footer-detail">Учебный сеанс <span class="snapshot-caption">· 09:42:18</span></span>';
    work.scrollTop=reset?0:top;
    if(vm.page==="routes" && vm.ruleEdit)ruleFeedback();
    const control=$("mechanism");
    if(control)paint(true);
    else{cancelAnimationFrame(frameId);shown.position=facts().position;shown.depth=0;}
    restoreFocus(focusSelector);
  }
  function paint(animated) {
    cancelAnimationFrame(frameId);
    const control=$("mechanism");
    if(!control)return;
    const canvas=control.querySelector("canvas"), kind=control.classList.contains("lever")?"lever":"power";
    const isOther=Boolean(otherOwner()), start=performance.now();
    const phase=current().phase, light=theme.finish==="light";
    const pending=light && kind==="power" && !isOther && ["starting","checking","stopping"].includes(phase) ? phase : null;
    if(lightSweep.phase!==pending)lightSweep={phase:pending,since:start};
    const position=press?.preview ?? (isOther?0:facts().position);
    const depth=press||keyPressed?1:(hovered?.34:0);
    const before={...shown}, animate=animated&&!reduced();
    function tick(now){
      const elapsed=Math.max(0,now-start);
      const t=animate?1-Math.pow(1-Math.min(elapsed/motionDuration,1),3):1;
      shown={position:before.position+(position-before.position)*t,depth:before.depth+(depth-before.depth)*t};
      const progress=!pending ? null : reduced() ? 0 : Math.min(Math.max(0,now-lightSweep.since)/700,1);
      const spin=!light && animate && kind==="power" && busy() && !isOther && elapsed<1350;
      paintHardware(canvas,theme,{kind,position:shown.position,depth:shown.depth,phase,
        color:colors[isOther?"muted":facts().tone],lit:!isOther&&phase!=="off",focus:control.matches(":focus-visible"),
        progress:reduced()?0:now/420, lightSweep:progress});
      if(t<1||spin||(progress!==null && progress<1 && !reduced()))frameId=requestAnimationFrame(tick);
    }
    frameId=requestAnimationFrame(tick);
  }
  function navigate(page,{notify=true,detail=false,linked=false}={}) {
    if(!Object.hasOwn(views,page))return;
    closeDialog(false);press=null;hovered=false;keyPressed=false;
    if(!linked && page!=="routes")vm.linkedFrom=null;
    vm.page=page;vm.mode=modeFor(page,vm.mode);vm.detail=detail;
    render({reset:true,focus:false});work.focus({preventScroll:true});if(notify)communicate();
  }
  function showDetail() {
    vm.scrolled=work.scrollTop;vm.detail=true;render();
    if(isMobile()){work.scrollTop=0;work.querySelector(".detail-back")?.focus({preventScroll:true});}
  }
  function closeDetail() {
    vm.detail=false;render({focus:false});work.scrollTop=vm.scrolled;
    const focused=work.querySelector('[aria-pressed="true"].list-row,.selected.list-row');
    focused?.focus({preventScroll:true});
  }
  function dialog(kind,title,body) {
    if(!modal.open)vm.returnTo=focusKey(document.activeElement);
    delete modal.dataset.editor;
    $("detail-kind").textContent=kind;$("detail-title").textContent=title;$("detail-body").innerHTML=body;
    if(!modal.open)modal.showModal();
  }
  function closeDialog(focus=true) {
    if(!modal.open)return;
    const trigger=vm.returnTo;modal.close();vm.returnTo=null;vm.expertDnsDraft=null;
    if(focus)restoreFocus(trigger);
  }
  function confirmation(kind,title,description,ok,op) {
    dialog(kind,title,"<p>"+e(description)+'</p><div class="dialog-actions">'+button("close","Отмена")+button(op,ok,"key primary")+'</div>');
  }
  function toggleHardware(force) {
    const phase=current().phase;
    if(phase==="stopping")return;
    if(otherOwner()){
      if(busy())return;
      confirmation("Способ работы","Сменить владельца туннеля?",
        "Текущий сеанс завершится. Потоки через него могут прерваться. Новый исполнитель запустится после подтверждённой остановки.",
        "Передать управление","handoff");
      return;
    }
    if(force===true && facts().position || force===false && !facts().position && phase!=="stopFailed")return;
    if(phase==="off"){session.dispatch({type:"start",mode:vm.mode,profile:vm.profile});return;}
    if(phase==="starting"){session.dispatch({type:"stop"});return;}
    confirmation("Учебный сеанс",phase==="stopFailed"?"Повторить остановку?":"Отключить туннель?",
      "Пример завершит сеанс. При таком действии в LerNET потоки через текущий выход могут прерваться.",
      phase==="stopFailed"?"Повторить":"Отключить","stop");
  }
  function ruleFeedback() {
    if(!vm.ruleEdit)return;
    const r=vm.ruleEdit, invalid=r.kind!=="fallback" && (!validHost(r.host.trim()) || !r.host.includes(".") || /^[0-9.]+$/.test(r.host));
    $("rule-error").textContent=invalid?"Введите домен, например office.example.":"";
    $("rule-host")?.setAttribute("aria-invalid",String(invalid));
    work.querySelector('[data-op="save-rule"]').disabled=invalid;
    const calculated=vm.rules.map((rule,i)=>i===vm.rule?r:rule).find(rule=>match(rule,flows[0]));
    $("rule-result").textContent=invalid?"Расчёт появится после исправления поля.":"wiki.office.example · "+(targets[calculated?.target]||"Не определён");
    return !invalid;
  }
  function openProfiles(){
    dialog("LerNET","Конфиги и папки",'<input class="side-search" id="modal-query" type="search" aria-label="Найти конфиг" placeholder="Найти конфиг" value="'+e(vm.query)+'"><div id="modal-list">'+library({dialog:true})+
      '</div><div class="dialog-actions">'+button("new-profile","Добавить конфиг","key primary")+'</div>');
  }
  function dnsDialog(id) {
    const d=dnsRows().find(item=>item.id===id);if(!d)return;
    vm.dnsDraft={...d};
    dialog("Профиль · "+profile().name,d.title,input("dns-host","IP или имя сервера",d.host,'spellcheck="false"')+
      choose("dns-transport","Транспорт",{UDP:"UDP",TCP:"TCP",TLS:"DNS over TLS",HTTPS:"DNS over HTTPS"},d.transport)+
      (lightGuide?portControl(d.port):input("dns-port","Порт",d.port,'type="number" min="1" max="65535" step="1" aria-describedby="dns-error"'))+
      '<p id="dns-error" class="errors" aria-live="polite"></p><p>Параметры вступят в силу при следующем подключении этого профиля.</p><div class="dialog-actions">'+
      button("close","Отмена")+button("save-dns","При следующем подключении","key primary")+'</div>');
    dnsFeedback();
  }
  function portControl(port) {
    return '<div class="field"><label for="dns-port">Порт</label><div class="port-control">'+
      '<button class="key" type="button" data-op="step-port" data-i="-1" aria-label="Уменьшить порт">−</button>'+
      '<input id="dns-port" type="number" min="1" max="65535" step="1" value="'+e(port)+'" aria-describedby="dns-error">'+
      '<button class="key" type="button" data-op="step-port" data-i="1" aria-label="Увеличить порт">+</button></div></div>';
  }
  function dnsFeedback() {
    const d=vm.dnsDraft, port=Number(d.port);
    const hostOk=dnsHost(d.host.trim()),portOk=/^\d+$/.test(d.port) && port>=1 && port<=65535;
    const valid=hostOk && portOk;
    $("dns-host")?.setAttribute("aria-invalid",String(!hostOk));$("dns-port")?.setAttribute("aria-invalid",String(!portOk));
    if($("dns-error"))$("dns-error").textContent=valid?"":"Нужны адрес и целый порт от 1 до 65535.";
    modal.querySelectorAll('[data-op="step-port"]').forEach(key=>{
      key.disabled=key.dataset.i==="-1"?port===1:port===65535;
    });
    const key=modal.querySelector('[data-op="save-dns"]');if(key)key.disabled=!valid;
    return valid;
  }
  const expertDnsRow=()=>listRow("expert-dns",0,"DNS Эксперта","Разрешение имён в прямых ветках",
    vm.expertDns.source==="custom"?vm.expertDns.address:"Исходная сеть");
  function openExpertDns(){
    vm.expertDnsDraft={...vm.expertDns};
    showExpertDns();
  }
  function showExpertDns(){
    const d=vm.expertDnsDraft, custom=d.source==="custom";
    const parts=d.address.split(".");
    const sources=[["network","Исходная сеть"],["custom","Свой сервер"]].map(([value,label])=>
      '<button type="button" class="dns-source" data-op="dns-source" data-i="'+value+'" aria-pressed="'+(d.source===value)+'">'+e(label)+'</button>').join("");
    const fields='<div class="dns-address"><div class="dns-field-title"><b>Адрес DNS-сервера</b><span>IPv4</span></div>'+
      '<div class="dns-cells">'+Array.from({length:4},(_,i)=>(i?'<span aria-hidden="true">·</span>':"")+
        '<input type="text" inputmode="numeric" spellcheck="false" aria-label="Часть IPv4 '+(i+1)+' из 4" aria-describedby="expert-dns-hint" data-octet="'+i+
        '" value="'+e(i===3?parts.slice(3).join("."):parts[i])+'" placeholder="–">').join("")+'</div>'+
      '<p id="expert-dns-hint" aria-live="polite"></p></div>';
    dialog("Разрешение имён в прямых ветках","DNS Эксперта",
      '<div class="dns-sources" role="group" aria-label="Источник DNS">'+sources+'</div>'+
      '<div class="dns-path"><div><small>Предпросмотр</small><b>Прямой DNS</b></div><i aria-hidden="true"></i>'+
      '<div><small>Сервер</small><b id="expert-dns-target"></b></div></div>'+
      (custom?fields:'<div class="dns-system"><div class="dns-field-title"><b>Источник адреса</b></div>'+
        '<b>Настройки текущей сети</b><p>Источник обновится при смене подключения.</p></div>')+
      '<details class="dns-scope"><summary>Какие запросы изменятся</summary><p>Защищённые ветки используют DNS своего выхода. Адрес VPN-сервера разрешается через исходную сеть.</p></details>'+
      '<div class="dns-footer"><p>Правки попадут в черновик и вступят в силу после применения схемы.</p><div class="dialog-actions">'+
      button("close","Отмена")+button("save-expert-dns","Сохранить","key primary")+'</div></div>');
    modal.dataset.editor="expert-dns";
    expertDnsFeedback();
  }
  function expertDnsFeedback(){
    const d=vm.expertDnsDraft, fields=[...modal.querySelectorAll("[data-octet]")];
    if(fields.length)d.address=fields.map(field=>field.value).join(".");
    const problems=fields.map((field,i)=>{
      const value=field.value;
      const message=!value?"":!/^\d+$/.test(value)?"В части "+(i+1)+" нужны только цифры.":
        /^0\d/.test(value)?"Убери ведущий ноль в части "+(i+1)+".":
        Number(value)<(i?0:1)||Number(value)>(i?255:223)?(i?"Часть "+(i+1)+" должна быть от 0 до 255.":"Первая часть должна быть от 1 до 223."):"";
      field.setAttribute("aria-invalid",String(Boolean(message)));
      return message;
    });
    const problem=problems.find(Boolean);
    const ready=d.source==="network" || (!problem && fields.every(field=>field.value));
    const target=$("expert-dns-target");
    target.textContent=d.source==="network"?"DNS сети":ready?d.address:"Проверь адрес";
    target.closest(".dns-path").dataset.ready=String(Boolean(ready));
    if($("expert-dns-hint")){
      $("expert-dns-hint").textContent=problem||"Четыре числа. Можно вставить адрес целиком.";
      $("expert-dns-hint").classList.toggle("errors",Boolean(problem));
    }
    modal.querySelector('[data-op="save-expert-dns"]').disabled=!ready;
    return ready;
  }
  function setExpertDnsParts(text){
    const parts=text.trim().split(".");
    modal.querySelectorAll("[data-octet]").forEach((field,i)=>{field.value=i===3?parts.slice(3).join("."):parts[i]||"";});
    expertDnsFeedback();
  }
  function openRecorded(i) {
    const f=flows[i], r=original[f.rule];if(!r)return;
    dialog("Записанная ревизия 12",r.name,details([["Соединение",f.host],["Условие",ruleScope(r)],["Записанный выход",targets[f.target]]])+
      '<div class="dialog-actions">'+button("open-rule", "Перейти к действующему правилу","key primary",f.rule)+'</div>');
  }
  function handleAction(op,i){
    switch(op){
      case "page":navigate(i);return;
      case "close":closeDialog();return;
      case "close-detail":closeDetail();return;
      case "hardware":if(skipClick){skipClick=false;return;}toggleHardware();return;
      case "cancel-start":session.dispatch({type:"stop"});return;
      case "handoff":closeDialog(false);session.dispatch({type:"stop",next:{mode:vm.mode,profile:vm.profile}});return;
      case "stop":closeDialog(false);session.dispatch({type:"stop"});return;
      case "check":
        if(otherOwner()){tell("Проверка доступна у текущего исполнителя");return;}
        session.dispatch({type:"check"});return;
      case "profiles":openProfiles();return;
      case "folder":
        if(vm.collapsed.has(i))vm.collapsed.delete(i);else vm.collapsed.add(i);
        if(modal.open)openProfiles();else{navigation();restoreFocus('[data-op="folder"][data-i="'+CSS.escape(i)+'"]');}
        return;
      case "profile":case "profile-modal":
        vm.profile=i;closeDialog(false);render();
        if(current().phase!=="off" && current().profile!==i)tell("Профиль выбран для следующего подключения");
        return;
      case "new-profile":
        dialog("Библиотека","Добавить учебный конфиг",input("profile-name","Название","")+input("profile-host","Адрес","edge.example")+
          '<p id="profile-error" class="errors"></p><div class="dialog-actions">'+button("close","Отмена")+button("add-profile","Добавить","key primary")+'</div>');
        return;
      case "add-profile": {
        const name=$("profile-name").value.trim(), host=$("profile-host").value.trim();
        if(!name||!host){$("profile-error").textContent="Заполните название и адрес.";return;}
        vm.library.push({id:"profile-"+vm.library.length,name,host,group:null,type:"VLESS · TLS",serverMs:null});openProfiles();return;
      }
      case "reading": {
        const r=connectionRows()[i];
        dialog("Связь",r.label,details([["Результат",r.value],["Основание",r.detail]])+
          (i==="0"||i==="2"?button("page","Открыть анализ сети","key primary","network"):""));return;
      }
      case "more":dialog("Эксперт","Разделы",expertNav.slice(2).filter(([id])=>id!=="traffic").map(([id,n,g])=>menuItem(id,n,g)).join("")+
        '<div class="dialog-actions">'+button("profiles","Конфиги и папки")+button("templates","Шаблоны")+'</div>');return;
      case "templates":
        dialog("Эксперт","Шаблоны схем",listRow("template",0,"Рабочая схема","Внутренние сайты через VPN, обновления напрямую")+
          listRow("template",1,"Прямой доступ","Весь трафик использует исходную сеть"));return;
      case "template":
        dialog("Эксперт","Открыть шаблон в черновике?","<p>Черновик правил будет заменён. Действующий сеанс сохранит текущую ревизию до применения.</p>"+
          '<div class="dialog-actions">'+button("close","Отмена")+button("load-template","Загрузить в черновик","key primary",i)+'</div>');return;
      case "load-template":
        vm.rules=i==="0"?copy(original):copy(original).map(r=>({...r,target:"direct"}));vm.ruleEdit=null;navigate("routes");return;
      case "rule-view":vm.ruleView=i;render();return;
      case "rule-select":vm.rule=Number(i);vm.ruleEdit=null;showDetail();return;
      case "open-rule":
        if(vm.page!=="routes")vm.linkedFrom={page:vm.page,mode:vm.mode,detail:vm.detail,top:work.scrollTop};
        vm.rule=Number(i);vm.ruleEdit=copy(vm.rules[vm.rule]);navigate("routes",{detail:true,linked:true});return;
      case "return-linked": {
        const origin=vm.linkedFrom;vm.linkedFrom=null;
        if(origin){vm.mode=origin.mode;vm.ruleEdit=null;navigate(origin.page,{detail:origin.detail});work.scrollTop=origin.top;}
        return;
      }
      case "edit-rule":vm.ruleEdit=copy(vm.rules[vm.rule]);showDetail();$("rule-kind")?.focus({preventScroll:true});return;
      case "cancel-rule":vm.ruleEdit=null;render();return;
      case "save-rule":if(ruleFeedback()){vm.rules[vm.rule]={...vm.ruleEdit,host:vm.ruleEdit.host.trim().toLowerCase()};vm.ruleEdit=null;render();tell("Правило обновлено в черновике");}return;
      case "discard-rules":vm.rules=copy(vm.saved);vm.ruleEdit=null;render();return;
      case "save-rules":vm.saved=copy(vm.rules);vm.savedRev++;render();tell("Схема сохранена");return;
      case "review-apply":
        confirmation("Ревизия "+vm.savedRev,"Применить сохранённую схему?",
          "Новые соединения будут использовать изменённое правило. Записанные решения прежних соединений сохраняются.","Применить к примеру","apply");
        return;
      case "apply":vm.rev=vm.savedRev;vm.active=copy(vm.saved);closeDialog(false);render();tell("Схема подтверждена в учебном сеансе");return;
      case "flow":vm.selectedFlow=Number(i);vm.flowTab="path";showDetail();return;
      case "flow-tab":vm.flowTab=i;render();return;
      case "recorded-rule":openRecorded(Number(i));return;
      case "evidence":vm.selectedEvidence=Number(i);showDetail();return;
      case "jump-flow":vm.selectedFlow=0;vm.flowTab="path";navigate("traffic",{detail:true});return;
      case "dns":dnsDialog(i);return;
      case "step-port":
        if(i==="1")$("dns-port").stepUp();else $("dns-port").stepDown();
        vm.dnsDraft.port=$("dns-port").value;dnsFeedback();return;
      case "expert-dns":openExpertDns();return;
      case "dns-source":
        if(vm.expertDnsDraft.source===i)return;
        vm.expertDnsDraft.source=i;showExpertDns();
        modal.querySelector('[data-op="dns-source"][data-i="'+i+'"]').focus();return;
      case "save-expert-dns":
        if(!expertDnsFeedback())return;
        vm.expertDns={...vm.expertDnsDraft};closeDialog();render();
        tell("DNS записан в черновик схемы");return;
      case "dns-list":
        dialog("Профиль · "+profile().name,"DNS профиля",dnsRows().map(d=>listRow("dns",d.id,d.title,d.host,d.transport+" · "+d.port)).join(""));return;
      case "save-dns":
        if(!dnsFeedback())return;
        vm.dnsByProfile.set(vm.profile,dnsRows().map(d=>d.id===vm.dnsDraft.id?{...vm.dnsDraft,host:vm.dnsDraft.host.trim()}:d));closeDialog(false);
        tell("DNS сохранён для следующего подключения");return;
      case "profile-info":dialog("Сетевой выход",profile().name,details([["Адрес",profile().host],["Протокол",profile().type]]));return;
      case "direct-info":dialog("Сетевой выход","Напрямую",details([["Путь","Исходная сеть устройства"],["Снимок","09:42:18"]]));return;
      case "export": {
        const url=URL.createObjectURL(new Blob([JSON.stringify({snapshot:"09:42:18",sample:true,evidence},null,2)],{type:"application/json"}));
        const a=document.createElement("a");a.href=url;a.download="LerNET-учебный-отчёт.json";a.click();
        setTimeout(()=>URL.revokeObjectURL(url),2000);tell("Учебный отчёт подготовлен");return;
      }
    }
  }
  document.addEventListener("click",event=>{
    const b=event.target.closest("button");if(!b || b.disabled)return;
    if(b.dataset.mode){const top=vm.mode!==b.dataset.mode;if(top){vm.mode=b.dataset.mode;navigate(homePage(vm.mode));restoreFocus('[data-mode="'+vm.mode+'"]');}return;}
    if(b.dataset.page){const key=focusKey(b);navigate(b.dataset.page);restoreFocus(key);return;}
    if(b.dataset.op)handleAction(b.dataset.op,b.dataset.i);
  });
  function handleInput(el){
    if(el.matches("[data-octet]")){
      if(el.value.includes("."))setExpertDnsParts(el.value);else expertDnsFeedback();
      return;
    }
    if(el.id==="side-query" || el.id==="modal-query"){vm.query=el.value;$(el.id==="side-query"?"side-list":"modal-list").innerHTML=library({dialog:el.id==="modal-query"});return;}
    if(el.id==="flow-filter" || el.id==="flow-transport"){
      if(el.id==="flow-filter")vm.filter=el.value;else vm.transport=el.value;
      $("flow-list").innerHTML=flowRows();return;
    }
    if(el.id==="motion"){vm.motion=el.checked;document.body.dataset.motion=reduced()?"reduce":"full";return;}
    if(vm.ruleEdit && el.id.startsWith("rule-")){
      const key=el.id.slice(5);vm.ruleEdit[key]=key==="enabled"?el.checked:el.value;ruleFeedback();return;
    }
    if(vm.dnsDraft && ["dns-host","dns-port","dns-transport"].includes(el.id)){vm.dnsDraft[el.id.slice(4)]=el.value;dnsFeedback();}
  }
  const discrete=element=>element.tagName==="SELECT" || element.type==="checkbox";
  document.addEventListener("input",event=>{if(!discrete(event.target))handleInput(event.target);});
  document.addEventListener("change",event=>{if(discrete(event.target))handleInput(event.target);});
  modal.addEventListener("paste",event=>{
    if(!event.target.matches("[data-octet]"))return;
    const value=event.clipboardData?.getData("text/plain");
    if(value?.includes(".")){event.preventDefault();setExpertDnsParts(value);}
  });
  modal.addEventListener("cancel",event=>{event.preventDefault();closeDialog();});
  document.addEventListener("keydown",event=>{
    if(event.target.matches("[data-octet]")){
      const index=Number(event.target.dataset.octet);
      const direction=event.key==="." && index<3?1:event.key==="Backspace" && index>0 && !event.target.value?-1:0;
      if(direction){
        event.preventDefault();modal.querySelector('[data-octet="'+(index+direction)+'"]').focus();
      }
    }
    if(event.key==="Escape" && !modal.open && vm.detail){event.preventDefault();closeDetail();return;}
    if(event.target.id==="mechanism" && event.target.classList.contains("lever") && ["ArrowUp","ArrowDown"].includes(event.key)){
      event.preventDefault();toggleHardware(event.key==="ArrowUp");
    }
    if(event.target.id==="mechanism" && [" ","Enter"].includes(event.key)){if(event.repeat){event.preventDefault();return;}keyPressed=true;paint(true);}
  });
  document.addEventListener("keyup",()=>{if(keyPressed){keyPressed=false;paint(true);}});
  document.addEventListener("focusin",event=>{if(event.target.id==="mechanism")paint(true);});
  document.addEventListener("focusout",event=>{if(event.target.id==="mechanism")paint(true);});
  document.addEventListener("pointerover",event=>{
    if(event.target.closest("#mechanism") && event.pointerType==="mouse"){hovered=true;paint(true);}
  });
  document.addEventListener("pointerout",event=>{
    if(event.target.closest("#mechanism") && !event.relatedTarget?.closest?.("#mechanism")){hovered=false;paint(true);}
  });
  document.addEventListener("pointerdown",event=>{
    const control=event.target.closest("#mechanism");
    if(!control||control.disabled||event.button!==0)return;
    skipClick=false;
    const lever=control.classList.contains("lever");
    press={pointer:event.pointerId,lever,y:event.clientY,moved:false,preview:null,position:facts().position,
      travel:control.querySelector("canvas").getBoundingClientRect().height*(60/170)};
    control.classList.add("is-pressed");
    if(lever)control.setPointerCapture(event.pointerId);
    paint(true);
  });
  document.addEventListener("pointermove",event=>{
    if(!press?.lever || event.pointerId!==press.pointer || otherOwner())return;
    const delta=press.y-event.clientY;
    if(Math.abs(delta)>4)press.moved=true;
    if(press.moved){press.preview=Math.max(0,Math.min(1,press.position+delta/press.travel));paint(false);}
  });
  function release(event, commit){
    if(!press || press.pointer!==event.pointerId)return;
    const input=press;press=null;
    $("mechanism")?.classList.remove("is-pressed");
    paint(true);
    if(!commit || !input.moved || input.preview===null)return;
    skipClick=true;
    const target=input.preview>=.60?true:input.preview<=.40?false:Boolean(input.position);
    if(target!==Boolean(input.position))toggleHardware(target);
    setTimeout(()=>{skipClick=false;},0);
  }
  document.addEventListener("pointerup",event=>release(event,true));
  document.addEventListener("pointercancel",event=>release(event,false));
  document.addEventListener("lostpointercapture",event=>release(event,false));
  window.addEventListener("blur",()=>{if(press){press=null;paint(true);}});
  window.addEventListener("message",event=>{
    if(event.source!==parent || event.data?.kind!=="lernet-style-control")return;
    const message=event.data, next=readPage(message.screen);
    vm.mode=modeFor(next,message.space==="expert"?"expert":"vpn");
    session.reset(readPhase(message.state),message.owner || vm.mode,vm.profile);
    navigate(next,{notify:false});
  });
  matchMedia("(max-width:680px)").addEventListener("change",()=>render());
  sysReduced.addEventListener("change",()=>render());
  setup();
  render();
  if(lightGuide && vm.mode==="expert" && params.get("editor")==="dns")openExpertDns();
  new ResizeObserver(()=>paint(false)).observe(work);
})();
