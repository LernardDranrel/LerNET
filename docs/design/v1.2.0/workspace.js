(() => {
  "use strict";
  const { initial, targets, flows, evidence, issues, simulate, effectivePort, copy } = reviewModel;
  const titles = designMap.groups;
  const descriptions = {
    profile: "Рабочий профиль и его параметры.",
    routes: "Правила проверяются сверху вниз до первого совпадения.",
    traffic: "Соединения и решения ядра за время учебного сеанса.",
    network: "Рабочая станция · снимок 09:42:18"
  };
  const $ = selector => document.querySelector(selector);
  const primary = $("#primary-content"), inspector = $("#inspector");
  const section = $(".primary"), rail = $("#library-pane");
  const compactLibrary=matchMedia("(max-width:760px)"), compactInspector=matchMedia("(max-width:1139px)");
  const reducedMotion=matchMedia("(prefers-reduced-motion: reduce)");
  const allowMotion=()=>!reducedMotion.matches && document.documentElement.dataset.motion!=="reduce";
  let pane=null, pinnedInspector=true;
  const historyKey = String(performance.timeOrigin);
  const historyViews = new Map();
  let historyIndex = 0;
  const state = {
    page: "profile", screenId: "profile", extra: null, variant: "ready", detail: false, selected: { profile: "resolver-a", routes: "office", traffic: "web", network: "dns" },
    drafts: copy(initial), saved: copy(initial), active: copy(initial), savedRev: 12, activeRev: 12,
    queries: { traffic: "", network: "" }, transport: "Все", example: "web",
    flowTab: "decision", reportSource: false, reportTab:"findings", back: [], scroll: {}, editor: false, recordedId: null,
    extraRow: null, tableQueries: {}, templateNames: [], importText: "", importGroup:null, updateStep: 0,
    connected: true, phase: "ready", queuedRev: null, restarting: false, permission: false, permissionRequired:false, archiveReview: false,
    mode:"vpn", owner:"vpn", vpnConfig:"main", vpnSource:{kind:"profile",id:"main"}, pendingSource:null, vpnPick:false,
    folderOutcome:null, contextConfig:null,profileContext:null
  };
  const html = value => String(value ?? "").replace(/[&<>"']/g, char => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[char]));
  const same = (a, b) => JSON.stringify(a) === JSON.stringify(b);
  const hardware=createHardwareControls({html,allowMotion});
  const dials=createIpv4Dials({html});
  const springPair=createSpringControl({html,allowMotion});
  const field = (label, control) => '<div class="field">' + label + control + '</div>';
  const pick = (id, label, options, value, disabled=false) => field('<label for="' + id + '">' + html(label) + '</label>',
    hardware.selector(id,label,'<select id="' + id + '"'+(disabled?' disabled':'')+'>' + Object.entries(options).map(([v, title]) =>
      '<option value="' + html(v) + '"' + (v === value ? ' selected' : '') + '>' + html(title) + '</option>').join("") + '</select>'));
  function input(id,label,value,attrs="",addressOptions){
    const element='<input id="'+id+'" value="'+html(value)+'" '+attrs+'>';
    const control=addressOptions?dials.editor(id,label,value,element,addressOptions):
      attrs.includes('type="number"')?hardware.number(id,label,element):element;
    return field('<label for="'+id+'">'+html(label)+'</label>',control);
  }
  const btn = (op, label, css = "minor", value = "") => '<button type="button" class="' + css + '" data-op="' + op + '" data-id="' + html(value) + '">' + html(label) + '</button>';
  const panelCommand=(op,label,id="")=>btn(op,label,"panel-command",id);
  const toggle = (attributes, on, label) => '<label class="toggle"><input '+attributes+' type="checkbox" role="switch"'+(on?' checked':'')+
    '><span class="switch-well" aria-hidden="true"><i></i></span><span>'+html(label)+'</span></label>';
  const switchPosition = el => el.type==="checkbox" && el.nextElementSibling?.classList.contains("switch-well") && allowMotion() ?
    getComputedStyle(el.nextElementSibling.firstChild).transform : null;
  function restoreControl(id,position){
    const el=document.getElementById(id);
    el?.focus({preventScroll:true});
    if(position && el && allowMotion()){
      const actuator=el.nextElementSibling.firstChild, end=getComputedStyle(actuator).transform;
      if(position!==end)actuator.animate([{transform:position},{transform:end}],{duration:185,easing:"cubic-bezier(.21,.76,.26,1)"});
    }
  }
  const details = pairs => '<dl>' + pairs.map(([key, val]) => '<dt>' + html(key) + '</dt><dd>' + html(val) + '</dd>').join("") + '</dl>';
  const block = (title, body) => '<section class="block"><h3>' + html(title) + '</h3>' + body + '</section>';
  const selectedId = () => state.selected[state.page];
  const example = () => flows.find(f => f.id === state.example);
  const branch=(id,policy=state.drafts)=>ruleConditions.branches(policy.rules).find(({rule})=>rule.id===id);
  const activeRule = id => branch(id)?.rule;
  const activeDns = id => state.drafts.dns.find(r => r.id === id);
  const currentPlatform = () => {
    const forced = window.lerWorkbench?.platform || new URLSearchParams(location.search).get("platform");
    return ["windows","android"].includes(forced) ? forced : (matchMedia("(max-width:760px)").matches ? "android" : "windows");
  };
  const lifecycleViews = ["disconnected","empty","starting","checking","timeout","offline","stopping","stopFailed","folderBlocked"];
  const sessionLabels = {
    empty:["Нет профиля","off"], disconnected:["Отключено","off"], starting:["Запуск","pending"],
    checking:["Проверяем путь","pending"], ready:["Трафик проходит","good"], timeout:["Таймаут через VPN","failed"],
    offline:["Нет исходной сети","pending"], stopping:["Остановка","pending"], stopFailed:["Остановка не подтверждена","failed"],
    folderBlocked:["Нет доступного выхода","failed"]
  };
  const sessionPhase = () => state.phase === "ready" && !state.connected ? "disconnected" : state.phase;
  const otherOwner=()=>Boolean(state.owner && state.owner!==state.mode && !["empty","disconnected"].includes(sessionPhase()));
  const ownerName=()=>state.owner==="expert"?"Эксперт":"VPN";
  const ownerRoom=()=>state.owner==="expert"?"expert":"profile";
  function applyMode() {
    if (!state.connected || sessionPhase() === "disconnected") return "next";
    if (!same(state.active.dns,state.saved.dns)) return "restart";
    const hotFields = new Set(["conditions","apps","redirect","channel","folder-policy","lifecycle","health"]);
    const keys = new Set([...Object.keys(state.active.properties),...Object.keys(state.saved.properties)]);
    for (const key of keys) {
      if (!hotFields.has(key) && !same(state.active.properties[key],state.saved.properties[key])) return "restart";
    }
    return sessionPhase() === "ready" ? "hot" : "restart";
  }
  const impactLabel=()=>({hot:"Новые соединения после подтверждения ядра",restart:"Для этой правки нужен новый сеанс",next:"При следующем подключении"})[applyMode()];
  let connectionTimer;
  const library=createLibraryView({state,html,btn,block,pick,hardware,springPair,show:showScreen,render,notice,choose:chooseConfig,useFor:schemeUsage});
  const connection=createConnectionView({state,html,btn,library,powerControl,allowMotion,springPair});
  const centralTargets=Object.entries(targets);
  function targetOptions(){
    return Object.fromEntries([...centralTargets,...library.routeTargets()]);
  }
  const patchBay=createPatchBay(primary,{html,options:targetOptions});
  const views = createDesignViews({state, html, btn, details, block, hardware, dials, toggle, switchPosition, restoreControl, patchBay, notice, show:showScreen, render, changes:renderChanges,
    platform:currentPlatform, profile:()=>library.profile(state.profileContext||"main"),readonlyProfile:()=>Boolean(library.folder(library.profile(state.profileContext)?.group)?.readonly),
    inspectorHeading, impactLabel, openDetail, addImport, grant, stop:() => startTransition(false)});
  function addImport(detail){
    const config=library.addImported(detail);
    if(sessionPhase()==="empty"){
      setSource({kind:"profile",id:config.id});state.phase="disconnected";state.permissionRequired=true;
      showScreen("profile");
    }else showScreen("library");
    state.importText="";
    state.importGroup=null;
    notice("Конфиг добавлен");
  }
  function grant(){
    state.permission=true;
    if(state.permissionRequired){state.permissionRequired=false;startTransition(true);}
    else {state.variant="ready";render();notice("Учебное разрешение получено");}
  }
  function phaseChanged(phase) {
    const powerFocused=document.activeElement.matches("[data-mechanism]");
    state.phase=phase;
    if(["profile","expert"].includes(state.screenId)) {
      state.variant=lifecycleViews.includes(phase)?phase:"ready";
      syncAddress();
    }
    render();
    if(powerFocused)primary.querySelector("[data-mechanism]")?.focus({preventScroll:true});
  }
  function acknowledgeSaved() {
    state.active=copy(state.saved);state.activeRev=state.savedRev;state.queuedRev=null;
  }
  function startTransition(wanted) {
    clearTimeout(connectionTimer);
    const owner=wanted?state.mode:(state.owner||state.mode);
    if(wanted && owner==="vpn" && state.vpnSource?.kind==="folder"){
      const member=library.chooseMember(state.vpnSource.id);
      if(!member){
        state.vpnConfig=null;state.owner=state.connected?owner:null;
        state.folderOutcome={title:"Выход не подтверждён",detail:"Для выбранной папки пока нет свежей успешной проверки."};
        openScreen("profile");syncAddress();phaseChanged("folderBlocked");return;
      }
      state.vpnConfig=member.id;
      state.folderOutcome={title:"Выбран выход папки",detail:member.name+" · "+folderStrategies[library.policy(state.vpnSource.id).strategy]};
    }
    state.owner=owner;
    state.back=[];openScreen(ownerRoom());pane=null;phaseChanged(wanted?"starting":"stopping");
    connectionTimer=setTimeout(()=>{
      if(!wanted) {
        state.connected=false;state.owner=null;
        if(state.restarting){state.restarting=false;startTransition(true);} else phaseChanged("disconnected");
        return;
      }
      state.connected=true; acknowledgeSaved(); phaseChanged("checking");
      connectionTimer=setTimeout(()=>phaseChanged("ready"),900);
    },650);
  }
  function openScreen(id, variant = "ready") {
    if (!designMap.byId[id]) id = "profile";
    if(id==="profile-actions")state.profileContext=library.selectedProfile()?.id;
    if(["profile","expert","library"].includes(id))state.profileContext=null;
    if(id==="profile" || id==="expert")state.mode=id==="expert"?"expert":"vpn";
    state.contextConfig=null;
    state.screenId=id; state.variant=id==="profile" && variant==="ready" && lifecycleViews.includes(state.phase) ? state.phase : variant; state.extra=screenContent[id] ? id : null;
    state.page=designMap.root(id); state.detail=false; state.editor=false; state.reportSource=false; state.extraRow=null; state.recordedId=null;
    if (id==="rule-editor" || id==="recorded") {
      state.page="routes"; state.detail=true; state.editor=id==="rule-editor";
      if(id==="recorded"){const f=flows.find(f=>f.id===state.example && f.rule)||flows[0];state.selected.routes=f.rule;state.recordedId=f.id;}
    } else if(id==="flow" || id==="packets") {
      state.page="traffic";state.detail=true;state.flowTab=id==="packets"?"records":"decision";
      if(variant==="partial") state.selected.traffic="unknown";
    } else if(id==="dns-editor") {state.page="profile";state.detail=true;}
    if (id==="graph") state.page="routes";
    if (id==="simulate" && variant==="partial") state.example="unknown";
  }
  function locationFor(id, variant) { return "#" + id + (variant && variant!=="ready" ? "?state="+encodeURIComponent(variant) : ""); }
  function showScreen(id, variant="ready") {
    if(!designMap.byId[id]) return;
    rememberView();state.scroll[state.page]=section.scrollTop;
    state.vpnPick=false;
    openScreen(id,variant); arrangePaneForScreen();syncAddress(true);render();section.scrollTop=0;inspector.scrollTop=0;
    (state.detail ? inspector : section).focus({preventScroll:true});
  }
  function rememberView() {
    const view=snapshot();
    historyViews.set(historyIndex,{view,back:state.back.slice()});
    state.back.push(view);
  }
  function openDetail(row=null) {
    rememberView();state.contextConfig=null;state.extraRow=row;state.detail=true;arrangePaneForScreen();syncAddress(true);render();inspector.focus({preventScroll:true});
  }
  function syncAddress(push=false) {
    if(window.lerWorkbench){
      if(push)historyIndex++;
      window.parent.postMessage({kind:"lernet-design",screen:state.screenId,variant:state.variant},"*");
      return;
    }
    const hash=locationFor(state.screenId,state.variant);
    if(push)history.pushState({key:historyKey,index:++historyIndex},"",hash);
    else history.replaceState({key:historyKey,index:historyIndex},"",hash);
    if(window.parent!==window) window.parent.postMessage({kind:"lernet-design",screen:state.screenId,variant:state.variant},"*");
  }
  function readAddress() {
    const [hashId,query] = (window.lerWorkbench?.route || location.hash).slice(1).split("?");
    const id = ({"graph-layout":"graph","expert-schema":"routes"})[hashId] || hashId;
    const variant = new URLSearchParams(query||"").get("state")||"ready";
    state.mode=designMap.path(id).some(screen=>screen.id==="expert" || screen.id==="routes")?"expert":"vpn";
    if(variant==="libraryScale"||variant==="targetScale")library.populate();
    if(id==="conditions"&&variant==="compound"){
      for(const revision of [state.drafts,state.saved,state.active]){
        const expr=ruleConditions.edit(revision.rules[0]);expr.join=ruleConditions.all;
        expr.blocks[0].values.push({...ruleConditions.value("Домен"),domain:"studio.example"});
        expr.blocks.push(ruleConditions.block("IP-сеть"));
      }
    }
    if(id==="network")state.reportTab={reportPath:"path",reportDevice:"device",reportHistory:"history"}[variant]||"findings";
    if(["profile","expert","stop","system-control"].includes(id)) {
      state.phase=lifecycleViews.includes(variant)?variant:"ready";
      state.connected=!["empty","disconnected"].includes(state.phase);
    }
    openScreen(id||"profile",designMap.byId[id]?.variants.includes(variant) ? variant : "ready");
    if(state.phase==="empty" || id==="library" && variant==="empty" || id==="welcome"){
      library.clear();state.phase="empty";state.connected=false;state.vpnSource=null;state.vpnConfig=null;
    }
    state.owner=state.connected?state.mode:null;
    if(id==="switch-profile")state.pendingSource=variant==="folderSource"?{kind:"folder",id:"work"}:{kind:"profile",id:"reserve"};
    if(id==="runtime" && ["runtimeProxy","runtimeExpert"].includes(variant)){
      const owner=variant==="runtimeProxy"?"Локальный прокси":"Экспертная схема";
      for(const revision of [state.drafts,state.saved,state.active])revision.properties.runtime={owner};
    }
    if(id==="folder-policy" || id==="profile" && ["folderSource","folderRecovery","folderBlocked"].includes(variant))library.fillFolderExample();
    if(id==="profile" && ["folderSource","folderRecovery","folderBlocked"].includes(variant)){
      state.vpnSource={kind:"folder",id:"work"};
      const blocked=variant==="folderBlocked", recovering=variant==="folderRecovery" || blocked;
      if(blocked)library.strictCountryExample();
      const member=library.chooseMember("work",recovering?{country:"Германия",excluded:blocked?["main","reserve"]:["main"]}:{});
      state.vpnConfig=member?.id||null;
      if(recovering)state.folderOutcome=blocked?{title:"Правило страны · Германия",detail:"В Германии оба выхода недоступны. Выход в Нидерландах доступен, но политика папки его исключает."}:
        {title:"Смена выхода · 09:42:16",detail:"Основной выход не ответил. Выбран «"+member.name+"». Страна осталась прежней · Германия."};
    }
    arrangePaneForScreen();
    if(id==="apply" && ["error","draft"].includes(variant) && state.savedRev===state.activeRev) {
      state.drafts.rules[0].target="direct";
      if(variant==="error"){state.saved=copy(state.drafts);state.savedRev++;}
    }
    if(variant==="error" && id==="profile-edit") state.drafts.properties["profile-edit"]={port:"65536"};
    if(variant==="error" && id==="expert-health") state.drafts.properties[id]={minimum:"40",maximum:"20"};
    if(id==="expert-dns" && ["error","draft"].includes(variant))
      state.drafts.properties[id]={source:"custom",address:variant==="error"?"224.20.30.53":"10.20.30.53"};
    if(variant==="error" && id==="dns-editor"){const d=activeDns(state.selected.profile);d.inheritPort=false;d.port="65536";}
    if(variant==="error" && id==="rule-editor") activeRule(state.selected.routes).host="office..example";
    if(variant==="error" && id==="import") state.importText='{"outbounds": [}';
    if(variant==="draft" && id==="dns-editor") activeDns(state.selected.profile).host="192.0.2.55";
    if(variant==="draft" && ["routes","graph","rule-editor"].includes(id)) activeRule(state.selected.routes).target="direct";
    if(variant==="draft" && id==="profile-edit") state.drafts.properties["profile-edit"]={transport:"WebSocket"};
    if(variant==="draft" && id==="extensions")state.drafts.properties.extensions={value:'{ "team": "example", "revision": 2 }'};
    if(id==="import-review" && !state.importText && variant!=="error") {
      state.importText=views.importExample;
    }
    if(id==="flow" || id==="packets") state.example=state.selected.traffic;
    if(id==="targets" && !activeRule(state.selected.routes)) state.selected.routes="office";
  }
  function row(id, columns) {
    const chosen = id === selectedId() && (state.screenId!=="profile" || state.detail);
    return '<button type="button" data-op="select" data-id="' + html(id) + '" aria-pressed="' + chosen + '" class="grid-row' +
      (chosen ? ' selected' : '') + '">' + columns.map(c => '<span>' + c + '</span>').join("") + '</button>';
  }
  const pair = (title, sub) => '<b>' + html(title) + '</b><small>' + html(sub) + '</small>';
  const list = (rows, layout = "two", headers = []) => '<div class="table-frame ' + layout + '">' +
    (headers.length ? '<div class="grid-row head">' + headers.map(h => '<span>' + html(h) + '</span>').join("") + '</div>' : '') +
    (rows.join("") || '<p class="empty">Совпадений нет.</p>') + '</div>';
  function snapshot() {
    const active=document.activeElement, esc=CSS.escape;
    const focusLocator=active.id?"#"+esc(active.id):active.dataset.nav?'[data-nav="'+esc(active.dataset.nav)+'"]':
      active.dataset.op?'[data-op="'+esc(active.dataset.op)+'"][data-id="'+esc(active.dataset.id||"")+'"]':null;
    return { page: state.page, selected: { ...state.selected }, detail: state.detail, flowTab: state.flowTab, mode:state.mode, contextConfig:state.contextConfig,
      reportSource: state.reportSource, reportTab:state.reportTab, profileContext:state.profileContext,example: state.example, editor: state.editor, screenId:state.screenId, extra:state.extra, variant:state.variant,
      extraRow:state.extraRow, recordedId:state.recordedId, focusLocator,top: section.scrollTop, inspectorTop: inspector.scrollTop };
  }
  function jump(page, id, options = {}) {
    rememberView();
    state.scroll[state.page] = section.scrollTop;
    state.page = page; state.selected[page] = id; state.contextConfig=null;state.detail = true; state.editor = !!options.editor;
    state.extra=null;state.variant="ready";state.screenId=options.recorded ? "recorded" : (page==="traffic"?"flow":page==="profile"?"dns-editor":page);
    state.recordedId=options.recorded ? options.example : null;
    state.reportSource = !!options.source; state.flowTab = "decision";
    if (options.example) state.example = options.example;
    arrangePaneForScreen();syncAddress(true);render(); inspector.scrollTop = 0; inspector.focus({ preventScroll: true });
  }
  function focusSelection(locator) {
    const trigger=locator && document.querySelector(locator);
    if(trigger?.getClientRects().length){trigger.focus({preventScroll:true});return;}
    const selected = primary.querySelector('.grid-row.selected');
    (state.detail ? inspector : selected || section).focus({ preventScroll: true });
  }
  function goBack() {
    if(historyIndex>0 && historyViews.has(historyIndex-1)){
      if(window.lerWorkbench)restoreHistory(historyIndex-1);else history.back();
      return;
    }
    const owner=designMap.byId[state.screenId]?.parent;
    if(state.detail && state.extra) state.detail=false;
    else if(owner) openScreen(owner);
    else {state.detail=false;state.editor=false;state.reportSource=false;}
    arrangePaneForScreen();syncAddress();render();focusSelection();
  }
  function arrangePaneForScreen(){
    pane=compactInspector.matches && (state.detail || state.contextConfig)?"right":null;
    if(state.detail || state.contextConfig)pinnedInspector=true;
  }
  function syncPanes(){
    if((pane==="right"&&!compactInspector.matches) || (pane==="left"&&!compactLibrary.matches))pane=null;
    const left=compactLibrary.matches?pane==="left":true;
    const right=compactInspector.matches?pane==="right":pinnedInspector;
    document.body.dataset.pane=pane||"none";
    $(".shell").classList.toggle("no-inspector",!compactInspector.matches&&!right);
    $("#toggle-library").setAttribute("aria-expanded",String(left));
    $("#toggle-inspector").setAttribute("aria-expanded",String(right));
    $("#pane-shade").hidden=!pane;
    rail.inert=!left;inspector.inert=!right;section.inert=Boolean(pane);
    $("#work-tabs").inert=Boolean(pane);$("#changes").inert=pane==="left";
  }
  function togglePane(side){
    if(side==="right"&&!compactInspector.matches){
      pinnedInspector=!pinnedInspector;syncPanes();return;
    }
    if(side==="left"&&!compactLibrary.matches)return;
    if(pane===side){closePane();return;}
    pane=side;syncPanes();
    (side==="left"?rail:inspector).focus({preventScroll:true});
  }
  function closePane(){
    if(!pane)return;
    const key=pane==="left"?"#toggle-library":"#toggle-inspector";
    pane=null;
    if(state.vpnPick){state.vpnPick=false;render();}else syncPanes();
    $(key).focus({preventScroll:true});
  }
  compactLibrary.addEventListener("change",syncPanes);
  compactInspector.addEventListener("change",()=>{
    arrangePaneForScreen();syncPanes();
  });
  function schemeUsage(item){
    const confirmed=state.connected && state.owner==="expert";
    const policy=confirmed?state.active:state.saved;
    const rules=ruleConditions.branches(policy.rules).map(b=>b.rule).filter(rule=>rule.enabled &&
      ((item.id==="main" && ["vpn","channel"].includes(rule.target)) || (item.group==="work" && rule.target==="folder") ||
       rule.target==="profile/"+item.id || item.group && rule.target==="folder/"+item.group));
    const active=confirmed && rules.length>0 && item.id==="main";
    return {rules,active,label:active?"Активный выход":rules.length?"В схеме":""};
  }
  function setSource(source){
    connection.beginExchange();
    state.vpnSource=source;state.vpnConfig=source.kind==="profile"?source.id:null;state.folderOutcome=null;
  }
  function chooseConfig(id,kind="profile"){
    if(kind==="folder"?!library.folder(id)||!library.count(id):!library.profile(id))return;
    if(state.mode==="expert"){
      if(kind!=="profile")return;
      state.contextConfig=id;arrangePaneForScreen();render();
      inspector.scrollTop=0;inspector.focus({preventScroll:true});return;
    }
    const source={kind,id};
    if(!same(source,state.vpnSource)){
      if(state.owner==="vpn" && !["empty","disconnected"].includes(sessionPhase())){
        state.pendingSource=source;showScreen("switch-profile");return;
      }
      setSource(source);
    }
    showScreen("profile");
  }
  let noticeTimer;
  function notice(message) {
    $("#notice").textContent = message;
    clearTimeout(noticeTimer); noticeTimer = setTimeout(() => { $("#notice").textContent = ""; }, 3000);
  }
  function toolSearch(id, label, value) {
    return '<input id="' + id + '" type="search" aria-label="' + html(label) + '" placeholder="' + html(label) + '" value="' + html(value) + '">';
  }
  function flowRows() {
    const q = state.queries.traffic.trim().toLowerCase();
    return list((state.variant==="empty"?[]:flows).filter(f => (state.transport === "Все" || f.proto === state.transport) &&
      [f.app, f.host, f.ip, f.time, f.proto, targets[f.target]].join(" ").toLowerCase().includes(q)).map(f =>
      row(f.id, [pair(f.host || f.ip, f.app + " · " + f.time), html(f.proto), html(targets[f.target] || "Неизвестен")])
    ), "flows", ["Назначение", "Транспорт", "Выход"]);
  }
  function evidenceRows() {
    const q = state.queries.network.trim().toLowerCase();
    const findings=evidence.filter(e=>[e.title,e.section,e.source,e.summary,e.time,...e.fields.flat()].join(" ").toLowerCase().includes(q))
      .map(e=>row(e.id,[pair(e.title,e.section+" · "+e.kind),html(e.time)]));
    if(!q)return list(findings,"two",["Вывод и основание","Время"]);
    const matches=[];
    for (const screen of designMap.screens.filter(s=>s.parent==="network" && s.id!=="export")) {
      const spec=screenContent[screen.id],rows=spec.table?.slice(1)??spec.platform?.[currentPlatform()]??spec.facts??[];
      rows.forEach((cells,i)=>{
        if(![screen.title,...cells].join(" ").toLowerCase().includes(q))return;
        const key=screen.id+"@"+(spec.table?i:"");
        matches.push('<button class="grid-row" data-op="snapshot-row" data-id="'+html(key)+'"><span>'+pair(cells[0],cells.slice(1).join(" · "))+'</span><span>'+html(screen.title)+' ›</span></button>');
      });
    }
    return (findings.length?list(findings,"two",["Вывод и основание","Время"]):"")+
      (matches.length?'<div class="matched-sources">'+list(matches,"two",["Запись источника","Раздел"])+'</div>':"")+
      (!findings.length && !matches.length?'<p class="empty">В снимке совпадений нет.</p>':"");
  }
  const reportTabs={
    findings:{title:"Выводы",tab:"Выводы"},path:{title:"Сетевой путь",tab:"Путь",ids:["adapters","system-routes","dns-os","filters"]},
    device:{title:"Устройство и программы",tab:"Устройство",ids:["programs","device","system-events"]},
    history:{title:"История и данные",tab:"История",ids:["changes","sources","export"]}
  };
  function reportSheet(){
    const search=Boolean(state.queries.network.trim()), group=reportTabs[state.reportTab];
    const tabs=Object.entries(reportTabs).map(([id,t])=>'<button role="tab" id="tab-'+id+'" aria-controls="report-sheet" aria-selected="'+(id===state.reportTab)+
      '" tabindex="'+(id===state.reportTab?"0":"-1")+'" class="file-tab" data-op="report-tab" data-id="'+id+'" aria-label="'+t.title+'">'+t.tab+'</button>').join("");
    const page=search||!group.ids?evidenceRows():group.ids.map(id=>{
      const s=screenContent[id], title=designMap.byId[id].title;
      if(id==="export")return '<footer class="report-export">'+btn("screen","Выбрать данные для экспорта","service-key","export")+'</footer>';
      const rows=s.table?.slice(1)??s.platform?.[currentPlatform()]??s.facts??[];
      const headings=s.table?.[0];
      return '<section class="report-register" data-columns="'+(headings?.length||2)+'"><h3>'+btn("screen",title,"register-title",id)+'</h3>'+
        (headings?'<div class="register-head" aria-hidden="true">'+headings.map(h=>'<span>'+html(h)+'</span>').join("")+'</div>':"")+
        rows.map((r,i)=>'<button class="register-record" data-op="snapshot-row" data-id="'+id+'@'+(s.table?i:"")+'" aria-label="'+
          html(r.map((v,j)=>headings?headings[j]+" · "+v:v).join(", "))+'"><b>'+html(r[0])+'</b>'+
          r.slice(1).map(v=>'<span>'+html(v)+'</span>').join("")+'</button>').join("")+'</section>';
    }).join("");
    return '<div class="report-folder">'+(search?'':'<div class="file-tabs" role="tablist" aria-label="Разделы снимка">'+tabs+'</div>')+
      '<section class="report-sheet" id="report-sheet" '+(search?'aria-label="Результаты по всему снимку"':'role="tabpanel" aria-labelledby="tab-'+state.reportTab+'"')+
      '><header><span>Снимок сети</span><time>09:42:18</time></header><h2>'+html(search?"Результаты поиска":group.title)+'</h2>'+page+'</section></div>';
  }
  function ruleDescription(rule) {
    return reviewModel.ruleDescription(rule);
  }
  function powerControl(phase, kind="power") {
    const text=otherOwner()?"Открыть "+ownerName():
      {starting:"Отменить запуск",checking:"Отменить проверку и отключить",disconnected:"Подключить",ready:"Отключить",timeout:"Отключить",offline:"Отключить",stopping:"Останавливаем…",stopFailed:"Повторить остановку",folderBlocked:state.connected?"Отключить":"Повторить выбор"}[phase];
    return '<button type="button" class="mechanism'+(kind==="lever"?" lever":"")+'" data-op="power" data-tone="'+sessionLabels[phase][1]+'" data-mechanism="'+kind+
      '" aria-label="'+html(text)+'" title="'+html(text)+'"'+(kind==="lever"?' role="switch" aria-checked="'+(phase!=="disconnected")+'"':'')+
      (phase==="stopping"?' disabled':'')+'><canvas aria-hidden="true"></canvas></button>';
  }
  const hardwareTheme={...directions.find(theme=>theme.id==="lightpipe"),metal:["#1c292f","#48595e","#bfc9bf"],machined:true};
  const hardwareObserver=new ResizeObserver(()=>paintMechanism());
  let hardwareDepth=0, leverPreview=null, leverDrag=null, suppressPower=false;
  const leverPosition=()=>otherOwner() || ["empty","disconnected"].includes(sessionPhase())?0:1;
  function paintMechanism() {
    const control=primary.querySelector("[data-mechanism]");
    if(!control)return;
    const phase=otherOwner()?"disconnected":sessionPhase(), tone=control.dataset.tone;
    if(window.lerWorkbench){
      const lever=leverPreview??leverPosition();
      control.dataset.detent=String(Math.round(lever*3));
      control.dataset.pressed=String(Boolean(hardwareDepth));
      return;
    }
    const color={good:"#87ddbd",failed:"#ffaba6",pending:"#f5c67b",off:"#a0adc0"}[tone];
    paintHardware(control.firstChild,hardwareTheme,{kind:control.dataset.mechanism,phase,color,
      lit:tone!=="off",focus:control.matches(":focus-visible"),depth:hardwareDepth,position:leverPreview??leverPosition(),
      lightSweep:["starting","checking","stopping"].includes(phase)?.58:null});
  }
  function observeMechanism(){
    hardwareObserver.disconnect();
    const control=primary.querySelector("[data-mechanism]");
    if(!control)return;
    paintMechanism();hardwareObserver.observe(control);
  }
  function powerAction(){
    if(otherOwner()){showScreen(ownerRoom());return;}
    if(sessionPhase()==="stopFailed"){startTransition(false);return;}
    if(["starting","checking"].includes(sessionPhase())){state.restarting=false;startTransition(false);return;}
    if(state.connected){showScreen("stop");return;}
    if(state.permissionRequired&&!state.permission){showScreen("permission");return;}
    startTransition(true);
  }
  function expertPult(){
    const phase=otherOwner()?"disconnected":sessionPhase(), [label,tone]=sessionLabels[phase];
    const heading=otherOwner()?"Туннель у VPN":phase==="ready"?"Работает":phase==="timeout"?"Туннель держим":label;
    const description=otherOwner()?"Экспертная схема доступна для просмотра.":phase==="timeout"?"Сервер доступен, проверка через выход истекла.":"Схема «Общая» · ревизия "+state.activeRev;
    return '<div class="lever-panel">'+powerControl(phase==="empty"?"disconnected":phase,"lever")+
      '<div class="lever-copy" data-tone="'+tone+'"><span class="meta">Постоянный туннель</span><h2>'+html(heading)+'</h2><p>'+html(description)+'</p></div></div>'+
      views.links(["expert-dns","expert-health","protection","traffic"])+
      block("Правила устройства",renderRouteWorkspace());
  }
  const dnsDraft=()=>state.drafts.properties["expert-dns"]||{source:"network",address:"10.20.30.53"};
  function expertDnsIssue(){
    const address=dnsDraft().address, parts=address.split(".");
    if(parts.length!==4 || parts.includes(""))return "Введите четыре части IPv4-адреса.";
    if(reviewModel.ipNumber(address)?.bits!==32)return "В каждой части нужно число от 0 до 255 без ведущих нулей.";
    if(+parts[0]<1 || +parts[0]>223)return "Для этого DNS-сервера первая часть должна быть от 1 до 223.";
    return "";
  }
  const invalidDns=()=>dnsDraft().source==="custom" && Boolean(expertDnsIssue());
  function expertDns(){
    const d=dnsDraft(), custom=d.source==="custom";
    const sources=[["network","Исходная сеть"],["custom","Свой сервер"]].map(([value,label])=>
      '<button data-op="expert-dns-source" data-id="'+value+'" aria-pressed="'+(value===d.source)+'">'+label+'</button>').join("");
    return '<div class="dns-source-band" role="group" aria-label="Источник DNS">'+sources+'</div>'+
      '<div class="dns-route" id="dns-route"><div><small>Предпросмотр</small><b>Прямой DNS</b></div><i aria-hidden="true"></i>'+
      '<div><small>Сервер</small><b class="mono" id="expert-dns-target"></b></div></div>'+
      (custom?input("expert","Адрес DNS-сервера",d.address,'autocomplete="off" spellcheck="false" aria-describedby="expert-ipv4-error"',
        {error:"expert-ipv4-error",unicast:true})+'<small id="expert-ipv4-error" aria-live="polite"></small>':
      '<div class="card pad">Настройки текущей сети<br><small>Источник обновится при смене подключения.</small></div>')+
      '<details class="config-json"><summary>Какие запросы изменятся</summary><p class="sub">Защищённые ветки используют DNS своего выхода. Адрес VPN-сервера разрешается через исходную сеть.</p></details>'+
      '<p class="sub">Правки попадут в черновик и вступят в силу после применения схемы.</p>';
  }
  function refreshExpertDns(){
    if(!$("#dns-route"))return;
    const custom=dnsDraft().source==="custom", invalid=invalidDns();
    $("#dns-route").dataset.valid=String(!invalid);
    $("#expert-dns-target").textContent=custom?(invalid?"Проверь адрес":dnsDraft().address):"DNS сети";
    if($("#expert-ipv4-error")){
      $("#expert").setAttribute("aria-invalid",String(invalid));
      $("#expert-ipv4-error").textContent=expertDnsIssue()||"Потяните барабан вверх или вниз. Нажмите на число для ввода или вставьте адрес целиком.";
    }
  }
  function renderPrimary() {
    const meta=designMap.byId[state.screenId];
    $("#page-title").textContent = state.extra || state.screenId==="graph" ? meta.title : titles[state.page];
    $("#page-description").textContent = state.extra || state.screenId==="graph" ? meta.purpose : descriptions[state.page];
    if(state.screenId==="expert"){
      $("#page-title").textContent="Пульт";
      primary.innerHTML=expertPult();return;
    }
    if(state.screenId==="expert-dns"){primary.innerHTML=expertDns();refreshExpertDns();return;}
    if(state.screenId==="welcome" || state.screenId==="profile" && sessionPhase()==="empty"){
      $("#page-title").textContent="Начало работы";
      primary.innerHTML=connection.firstRun();return;
    }
    if(state.screenId==="switch-profile"){primary.innerHTML=connection.switchPreview();return;}
    if(state.screenId==="graph"){primary.innerHTML=layoutView();return;}
    if(library.screens.has(state.screenId)){primary.innerHTML=library.view(state.screenId);return;}
    if(state.screenId==="system-control"){
      const windows=currentPlatform()==="windows";
      primary.innerHTML=block(windows?"Область уведомлений Windows":"Уведомление Android",
        '<div class="card pad"><div class="hero-session"><span class="signal" aria-hidden="true">⏻</span><div><h2>LerNET</h2><p>'+html(sessionLabels[sessionPhase()][0])+
        '</p></div></div><div class="control-set">'+btn("screen",windows?"Показать окно":"Открыть LerNET","action","profile")+
        btn("power",state.connected?"Отключить":"Подключить")+'</div></div>');return;
    }
    if(state.extra){primary.innerHTML=views.primary(state.extra);return;}
    if (state.page === "traffic") {
      primary.innerHTML = '<div class="tools">' + toolSearch("flow-query", "Найти программу, домен или IP", state.queries.traffic) +
        hardware.selector("flow-transport","Транспорт",'<select id="flow-transport" aria-label="Транспорт">'+["Все","TCP","UDP"].map(t=>
          '<option'+(state.transport===t?' selected':'')+'>'+t+'</option>').join("")+'</select>')+'</div><div id="rows">'+flowRows()+'</div>';
    } else if (state.page === "network") {
      primary.innerHTML = '<div class="tools">' + toolSearch("report-query", "Поиск по всему снимку", state.queries.network) +
        '</div><div id="rows">' + reportSheet() + '</div>';
    } else if (state.page === "routes") {
      primary.innerHTML = renderRouteWorkspace();
    } else {
      primary.innerHTML=vpnPanel();
      return;
    }
    const children={routes:["templates","exits","simulate","apply"],traffic:["events","journal"]};
    if(state.page!=="network")primary.insertAdjacentHTML("beforeend",views.links(children[state.page]));
  }
  function vpnPanel() {
    const other=otherOwner(), phase=other?"disconnected":sessionPhase(), [status,tone]=sessionLabels[phase];
    return connection.pult(phase,status,tone,other)+
      (state.vpnSource?.kind==="profile"&&state.vpnConfig?block("DNS-серверы профиля",list(state.drafts.dns.map(d=>
        row(d.id,[pair(d.name,d.host),d.transport.toUpperCase()+' · '+html(effectivePort(d))])))):"");
  }
  function inspectorHeading(name, context) {
    const back = state.back.length ? "← " + titles[state.back[state.back.length - 1].page] : "← К списку";
    return btn("back", back, state.back.length ? "crumb" : "crumb list-back") +
      '<div class="inspector-head"><p class="meta">' + html(context) + '</p><h2>' + html(name) + '</h2></div>';
  }
  function renderFlow(flow) {
    const tabs = '<div class="seg" aria-label="Сведения о соединении">' + ["decision", "records"].map(tab =>
      '<button data-op="flow-tab" data-id="' + tab + '" aria-pressed="' + (state.flowTab === tab) + '">' +
      (tab === "decision" ? "Решение" : "Пакеты и передачи") + '</button>').join("") + '</div>';
    const head = inspectorHeading(flow.host || flow.ip, "Соединение · " + flow.time) + tabs;
    if (state.flowTab === "records") {
      const rec = flow.record;
      const info = rec.level === "IP-пакет" ? "В примере импортирован один пакет. Источник связал его с этим соединением." :
        rec.level === "Чтение TCP-потока" ? "Известен размер одного чтения. Границы IP-пакетов источник не передал." :
        rec.level === "UDP-датаграмма" ? "Наблюдалась одна UDP-датаграмма на уровне приложения." : "Доступен объём потока. Пакеты и отдельные передачи не записаны.";
      const fields = [["Источник", rec.source], ["Объём", rec.length]];
      if (rec.time) fields.push(["Время", rec.time]);
      if (rec.header) fields.push(["Заголовок", rec.header], ["Из", rec.src], ["В", rec.dst]);
      return head + block(rec.level, '<p class="sub">' + html(info) + '</p>' + details(fields)) +
        (flow.rule ? btn("recorded-rule", "Открыть правило соединения", "minor", flow.id) : "");
    }
    const rule = initial.rules.find(r => r.id === flow.rule);
    return head + details([["Программа", flow.app], ["Назначение", flow.ip + ":" + flow.port], ["Транспорт", flow.proto]]) +
      block("Что зарегистрировано", '<div class="result"><p><b>' + html(targets[flow.target] || "Выход неизвестен") +
        '</b></p><p>' + html(flow.observation) + '</p></div>' + (rule ?
          btn("recorded-rule", rule.name + " · ревизия " + flow.revision + " →", "link", flow.id) :
          '<p class="meta">Источник не передал идентификатор правила.</p>'));
  }
  function renderRule(rule) {
    const reference = example();
    const origin = state.back.at(-1);
    const recorded = flows.find(flow=>flow.id===state.recordedId && flow.rule===rule.id) || (origin?.page === "traffic" && flows.find(flow => flow.id === origin.selected.traffic && flow.rule === rule.id));
    let panel = inspectorHeading(rule.name, state.editor ? "Правило · черновик" : "Правило маршрутизации");
    if (recorded) {
      const historical = initial.rules.find(r => r.id === recorded.rule);
      panel += block("Решение в " + recorded.time + " · ревизия " + recorded.revision, details([["Соединение", recorded.host], ["Условие", ruleDescription(historical)], ["Выход", targets[recorded.target]]]));
    }
    if (!state.editor) {
      const current = branch(rule.id,state.active).rule;
      panel += block("Действует в сеансе · ревизия " + state.activeRev, details([["Условие", ruleDescription(current)], current.children?["При совпадении","Проверить дочерние ветви"]:["Выход", targets[current.target]], ["Правило", current.enabled ? "Включено" : "Выключено"]]));
      return panel + panelCommand("edit-rule","Изменить правило") + views.links(rule.children?["conditions","graph"]:rule.kind==="default"?["targets","redirect"]:["conditions","targets","redirect"]);
    }
    if (rule.kind !== "default") {
      if(!rule.conditions)panel += pick("rule-kind", "Условие домена", { exact: "Точный домен", suffix: "Домен и поддомены" }, rule.kind) +
        input("rule-host", "Имя домена", rule.host, 'autocomplete="off" spellcheck="false" aria-describedby="field-error"');
      else panel+=block("Условие",details([["Совпадение",ruleDescription(rule)]]));
      panel+=toggle('id="rule-enabled"',rule.enabled,"Правило включено");
    }
    panel += (rule.children?"":pick("rule-target", "Куда направить", targetOptions(), rule.target)) +
      '<p id="field-error" class="error-text" aria-live="polite"></p>' +
      pick("example-flow", "Рассчитать на примере", Object.fromEntries(flows.map(f => [f.id, f.host || f.ip])), reference.id) +
      '<div class="result" id="prediction" aria-live="polite"></div>';
    return panel + views.links(rule.children?["conditions","graph","simulate"]:rule.kind==="default"?["targets","redirect","simulate"]:["conditions","targets","redirect","simulate"]);
  }
  function renderDns(dns) {
    let panel = inspectorHeading(dns.name, "Рабочий профиль · DNS");
    panel += pick("dns-transport", "Транспорт", { udp: "UDP", tcp: "TCP", tls: "DNS over TLS", https: "DNS over HTTPS" }, dns.transport) +
      input("dns-host", "Имя или IP-адрес", dns.host, 'spellcheck="false" autocomplete="off" aria-describedby="field-error"',
        {scope:"dns-host/"+dns.id,error:"field-error"}) +
      pick("dns-inherit", "Откуда взять порт", { yes: "Стандартный для транспорта", no: "Задать в профиле" }, dns.inheritPort ? "yes" : "no") +
      input("dns-port", "Порт", effectivePort(dns), 'type="number" inputmode="numeric" min="1" max="65535" step="1" aria-describedby="field-error"' + (dns.inheritPort ? ' disabled' : '')) +
      '<p id="field-error" class="error-text" aria-live="polite"></p><div class="result" id="prediction" aria-live="polite"></div>';
    return panel;
  }
  function renderReport(item) {
    const head = inspectorHeading(item.title, item.section + " · " + item.kind);
    if (!state.reportSource) return head + '<p>' + html(item.summary) + '</p>' +
      '<div class="result"><p>Источник · ' + html(item.source) + '</p><p class="meta">' + html(item.time) + '</p></div>' +
      panelCommand("source","Показать запись источника",item.id);
    return head + block(item.source, details([["Время", item.time], ...item.fields])) +
      (item.relatedFlow ? panelCommand("related-flow","Открыть это соединение",item.relatedFlow) : "") +
      (item.relatedDns ? panelCommand("related-dns","Открыть этот DNS-сервер",item.relatedDns) : "");
  }
  function renderInspector() {
    inspector.hidden = false;
    const config=library.profile(state.contextConfig);
    if(config){
      const use=schemeUsage(config);
      inspector.innerHTML=inspectorHeading(config.name,"Конфиг · "+library.folderLabel(config.group))+
        details([["Параметры",config.detail],["Схема",use.label||"Нет ссылок в схеме"]])+
        block("Ветви схемы",use.rules.length?use.rules.map(rule=>'<p class="sub">'+html(rule.name)+'</p>').join(""):
        '<p class="sub">В схеме «Общая» пока нет ветвей с этим конфигом.</p>')+
        (use.rules.length?'<div class="actions action-row">'+btn("screen","Открыть схему","minor","graph")+'</div>':"");
      return;
    }
    if(state.screenId==="expert"){
      inspector.innerHTML=connection.pathPanel(sessionPhase(),otherOwner()?"VPN · текущий сеанс":"Постоянный туннель");return;
    }
    if(state.screenId==="welcome" || state.screenId==="profile"&&sessionPhase()==="empty"){inspector.replaceChildren();return;}
    if(state.screenId==="profile-actions"){
      const item=library.selectedProfile();
      inspector.innerHTML=item?inspectorHeading(item.name,"Кассета из библиотеки")+details([["Папка",library.folderLabel(item.group)],["Конфигурация",item.detail],
        ["Доступ",library.folder(item.group)?.readonly?"Из подписки · доступно копирование":"Локальный конфиг"]]):"";
      return;
    }
    if(state.extra){inspector.innerHTML=views.side(state.extra);views.refreshFields();return;}
    if(state.page==="traffic" && state.variant==="empty"){inspector.innerHTML=block("Сведения о соединении","<p>Здесь появятся сведения, когда источник передаст первое соединение.</p>");return;}
    if(state.screenId==="profile" && !state.detail){
      const source=otherOwner()?ownerName():connection.sourceName(state.vpnSource);
      inspector.innerHTML=connection.pathPanel(sessionPhase(),source);return;
    }
    const id = selectedId();
    if (state.page === "traffic") inspector.innerHTML = renderFlow(flows.find(f => f.id === id));
    if (state.page === "routes") inspector.innerHTML = renderRule(activeRule(id));
    if (state.page === "profile") inspector.innerHTML = renderDns(activeDns(id));
    if (state.page === "network") inspector.innerHTML = state.reportTab==="findings"||state.detail?renderReport(evidence.find(e => e.id === id)):
      inspectorHeading(reportTabs[state.reportTab].title,"Раздел снимка")+details([["Время снимка","09:42:18"],["Источники",reportTabs[state.reportTab].ids.filter(s=>s!=="export").map(s=>designMap.byId[s].title).join(", ")]]);
    feedback();
  }
  function feedback() {
    const feedbackArea = $("#prediction");
    if (!feedbackArea) return;
    const currentIssues = issues(state.drafts);
    const local = currentIssues.filter(i => i.id === selectedId());
    $("#field-error").textContent = local.map(i => i.message).join(" ");
    for (const [fieldId, key] of [["rule-host", "host"], ["dns-host", "host"], ["dns-port", "port"]]) {
      const element = document.getElementById(fieldId);
      if (element) element.setAttribute("aria-invalid", String(local.some(i => i.field === key)));
    }
    if (state.page === "profile") {
      const dns = activeDns(selectedId());
      feedbackArea.textContent = local.length ? "Для предпросмотра исправьте поле." :
        "Значение в черновике · " + dns.host + " · " + dns.transport.toUpperCase() + " · порт " + effectivePort(dns);
    } else {
      const f = example(), predicted = simulate(state.drafts, f);
      feedbackArea.innerHTML = '<p>Записанный выход · <b>' + html(targets[f.target] || "неизвестен") + '</b></p>' +
        '<p>Расчёт черновика · <b>' + html(currentIssues.some(i => activeRule(i.id)) ? "исправьте условие" : predicted.label) + '</b></p>';
    }
  }
  function renderChanges() {
    const bar = $("#changes"), dirty = !same(state.drafts, state.saved), pending = state.savedRev !== state.activeRev;
    bar.hidden = !dirty && !pending;
    if (bar.hidden) { bar.innerHTML = ""; return; }
    const invalid = issues(state.drafts);
    if (dirty) {
      bar.innerHTML = '<span>Есть изменения в черновике<small>Активна ревизия ' + state.activeRev + '</small></span><div class="actions">' +
        btn("discard", "Отменить правки") + '<button class="action" data-op="save"' + (invalid.length || views.invalid() || invalidDns() ? ' disabled' : '') + '>Сохранить</button></div>';
    } else {
      const mode=applyMode(), queued=state.queuedRev===state.savedRev;
      const actions=mode==="hot"?btn("apply","Применить к примеру","action"):
        (queued?"":btn("defer","При следующем подключении","action"))+(state.connected?btn("review-restart","Переподключить…","minor"):"");
      bar.innerHTML='<span>Сохранена ревизия '+state.savedRev+'<small>'+html(queued?"Ожидает следующего подключения":impactLabel())+'</small></span><div class="actions">'+actions+'</div>';
    }
  }
  function render() {
    Object.assign(targets,targetOptions());
    document.title = designMap.byId[state.screenId].title + " · LerNET 1.2.0";
    document.documentElement.dataset.platform=currentPlatform();
    document.body.dataset.screen=state.screenId;
    document.body.dataset.variant=state.variant;
    document.body.dataset.mode=state.mode;
    document.body.dataset.owner=state.owner||"none";
    for(const mode of document.querySelectorAll("[data-mode]"))
      if(mode.tagName==="BUTTON")mode.setAttribute("aria-pressed",String(mode.dataset.mode===document.body.dataset.mode));
    const parts=designMap.path(state.screenId);
    $("#breadcrumbs").innerHTML=parts.length>1 ? parts.slice(0,-1).map(s=>btn("screen",s.title,"trail",s.id)).join('<span aria-hidden="true"> / </span>') : "";
    const message=variantNotice();
    $("#variant").innerHTML=message?'<details class="state-details"><summary>'+html(designMap.states[state.variant])+'</summary>'+message+'</details>':"";
    $("#variant").hidden=!message;
    $("#session-rev").textContent = "Схема · ревизия " + state.activeRev;
    renderTabs(parts);
    $("#toggle-inspector").disabled=state.screenId==="welcome" || state.screenId==="profile"&&sessionPhase()==="empty";
    if(state.page==="settings")$("#toggle-inspector").title="Сведения о настройках";
    else $("#toggle-inspector").title="Сведения";
    $(".workspace").classList.toggle("show-detail", state.detail);
    if(state.extra || state.screenId==="graph") section.dataset.kind="nested"; else delete section.dataset.kind;
    const sideKey=state.screenId+"|"+selectedId()+"|"+state.reportSource;
    if(inspector.dataset.selection!==sideKey) {
      inspector.classList.remove("reveal"); void inspector.offsetWidth;inspector.classList.add("reveal");inspector.dataset.selection=sideKey;
    }
    const [label,tone]=sessionLabels[sessionPhase()];
    $(".session").dataset.tone=tone;$("#session-state").textContent=(otherOwner()?ownerName()+" · ":"")+label;
    renderPrimary(); renderInspector(); renderChanges();modal();library.refresh();library.renderShelf();syncPanes();
    connection.syncExchange(primary);observeMechanism();paintLayout();patchBay.draw();if(state.extra)views.refreshFields();
    hardware.refresh();dials.refresh();
  }
  function renderTabs(parts){
    const expert=state.mode==="expert";
    const tabs=expert?[["expert","Пульт"],["routes","Маршруты"],["exits","Выходы"],["simulate","Проверка"],["events","События"]]:
      [["profile","Подключение"],["routes","Правила"],["traffic","Журнал"],["network","Сеть"]];
    const all=new Set(parts.map(screen=>screen.id));
    const direct=tabs.find(([id])=>id===state.screenId);
    const branch=tabs.slice().reverse().find(([id])=>all.has(id));
    const active=(direct||branch)?.[0]||(state.page==="routes"&&expert?"routes":"");
    const row=$("#work-tabs");
    if(row.dataset.modeKeys!==state.mode){
      row.dataset.modeKeys=state.mode;
      row.innerHTML=tabs.map(([id,label])=>'<button type="button" data-nav="'+id+'">'+label+'</button>').join("");
    }
    for(const button of row.children){
      if(button.dataset.nav===active)button.setAttribute("aria-current","page");
      else button.removeAttribute("aria-current");
    }
  }
  function refreshedEditor(id,position) {
    renderPrimary(); renderInspector(); renderChanges();
    hardware.refresh();dials.refresh();
    restoreControl(id,position);
  }
  document.addEventListener("input", event => {
    const el = event.target;
    if(library.input(el))return;
    if(el.id==="expert"){
      state.drafts.properties["expert-dns"]={...dnsDraft(),address:el.value};
      refreshExpertDns();renderChanges();return;
    }
    if(views.handleInput(el,"input"))return;
    if (el.id === "flow-query" || el.id === "report-query") {
      state.queries[state.page] = el.value;
      $("#rows").innerHTML = state.page === "traffic" ? flowRows() : reportSheet();
      return;
    }
    if (el.id === "rule-host") activeRule(selectedId()).host = el.value;
    else if (el.id === "dns-host") activeDns(selectedId()).host = el.value;
    else if (el.id === "dns-port") activeDns(selectedId()).port = el.value;
    else return;
    renderPrimary(); feedback(); renderChanges();
  });
  document.addEventListener("change", event => {
    const el = event.target, id = selectedId();
    if(library.input(el))return;
    if(views.handleInput(el,"change"))return;
    switch (el.id) {
      case "flow-transport": state.transport = el.value; $("#rows").innerHTML = flowRows(); return;
      case "rule-kind": activeRule(id).kind = el.value; break;
      case "rule-target": activeRule(id).target = el.value; break;
      case "rule-enabled": activeRule(id).enabled = el.checked; break;
      case "example-flow": state.example = el.value; break;
      case "dns-transport": activeDns(id).transport = el.value; break;
      case "dns-inherit": activeDns(id).inheritPort = el.value === "yes"; break;
      default: return;
    }
    refreshedEditor(el.id,switchPosition(el));
  });
  document.addEventListener("click", event => {
    const button = event.target.closest("button"); if (!button || button.disabled) return;
    if(suppressSwipeClick || event.detail>0 && event.pointerId===draggedPointer)return;
    if(button.dataset.mode===state.mode || button.matches('.route-views [aria-pressed=true]') ||
        button.matches('#work-tabs [aria-current="page"]'))return;
    if (button.dataset.nav) {
      rememberView();
      state.scroll[state.page] = section.scrollTop;
      openScreen(button.dataset.nav);arrangePaneForScreen();
      syncAddress(true);render(); section.scrollTop = state.scroll[state.page] || 0; return;
    }
    const id = button.dataset.id;
    if(library.action(button.dataset.op,id))return;
    if(views.action(button.dataset.op,id))return;
    switch (button.dataset.op) {
      case "screen": showScreen(id);return;
      case "pane": togglePane(id);return;
      case "advance-selector": hardware.advance(button);return;
      case "step-number": hardware.step(button);return;
      case "close-pane": closePane();return;
      case "patch-plug": return;
      case "patch-rule": state.selected.routes=id;showScreen("targets");return;
      case "choose-shelf":
        state.vpnPick=!state.vpnPick;
        if(compactLibrary.matches && state.vpnPick)togglePane("left");
        render();
        if(state.vpnPick&&!compactLibrary.matches)$("#shelf-search").focus({preventScroll:true});
        return;
      case "confirm-profile":
        if(state.pendingSource){
          if(state.pendingSource.kind==="folder" && !library.chooseMember(state.pendingSource.id)){
            notice("В этой папке пока нет проверенного выхода");return;
          }
          setSource(state.pendingSource);state.pendingSource=null;startTransition(true);
        }
        return;
      case "power": if(!suppressPower)powerAction();return;
      case "expert-dns-source":
        state.drafts.properties["expert-dns"]={...dnsDraft(),source:id};render();
        primary.querySelector('[data-op="expert-dns-source"][data-id="'+id+'"]')?.focus();return;
      case "move-up": moveRule(id,-1);return;
      case "move-down": moveRule(id,1);return;
      case "report-tab":
        state.reportTab=id;state.detail=false;state.reportSource=false;
        render();primary.querySelector("#tab-"+id)?.focus({preventScroll:true});return;
      case "layout-reset": manualPositions.clear();render();return;
      case "back":
        if(button.closest("#inspector") && state.contextConfig){
          state.contextConfig=null;arrangePaneForScreen();render();if(!compactInspector.matches)inspector.focus();return;
        }
        if(button.closest("#inspector") && pane==="right" && !state.detail){closePane();return;}
        goBack();return;
      case "select":
        rememberView();
        state.selected[state.page] = id; state.contextConfig=null;state.detail = true; state.editor = false; state.reportSource = false; state.flowTab = "decision";state.recordedId=null;
        if(state.page==="traffic"){state.example=id;state.screenId="flow";} else if(state.page==="profile"){state.screenId="dns-editor";}
        arrangePaneForScreen();syncAddress(true);
        render(); inspector.scrollTop = 0; inspector.focus({ preventScroll: true }); return;
      case "flow-tab": if(id===state.flowTab)return;rememberView();state.flowTab = id;state.screenId=id==="records"?"packets":"flow";syncAddress(true);renderInspector(); inspector.querySelector('[data-id="' + id + '"]')?.focus(); return;
      case "recorded-rule": { const f = flows.find(x => x.id === id); jump("routes", f.rule, { example: f.id,recorded:true }); return; }
      case "edit-rule": rememberView();state.screenId="rule-editor";state.contextConfig=null;state.editor = true; state.detail = true;arrangePaneForScreen();syncAddress(true); render(); $("#rule-kind")?.focus({ preventScroll: true }); return;
      case "source": jump("network", id, { source: true }); return;
      case "related-flow": jump("traffic", id); return;
      case "related-dns": jump("profile", id); return;
      case "snapshot-row": {
        const [screen,index]=id.split("@");showScreen(screen);
        if(index!==""){state.extraRow=Number(index);state.detail=true;arrangePaneForScreen();render();inspector.focus({preventScroll:true});}
        return;
      }
      case "discard": state.drafts = copy(state.saved); render(); notice("Восстановлена сохранённая версия"); return;
      case "save":
        if (issues(state.drafts).length || views.invalid() || invalidDns()) return;
        state.saved = copy(state.drafts); state.savedRev++;state.queuedRev=null; render(); notice("Черновик сохранён"); return;
      case "apply":
        if(applyMode()!=="hot" || state.variant==="error")return;
        acknowledgeSaved();render();notice("Учебный сеанс принял ревизию " + state.activeRev);return;
      case "defer": state.queuedRev=state.savedRev;render();notice("Сеанс продолжает работать с ревизией "+state.activeRev);return;
      case "review-restart": showScreen("apply");return;
      case "restart": state.restarting=true;startTransition(false);return;
    }
  });
  document.addEventListener("keydown", event => {
    if(event.target.matches(".file-tab") && ["ArrowRight","ArrowLeft","Home","End"].includes(event.key)){
      const tabs=Array.from(primary.querySelectorAll(".file-tab")),i=tabs.indexOf(event.target);
      const next=event.key==="Home"?0:event.key==="End"?tabs.length-1:(i+(event.key==="ArrowRight"?1:-1)+tabs.length)%tabs.length;
      event.preventDefault();tabs[next].click();primary.querySelector(".file-tab:focus")?.scrollIntoView({block:"nearest",inline:"nearest"});return;
    }
    if(event.key==="Enter" && event.target.id==="shelf-search"){
      const first=rail.querySelector('[data-op="shelf-profile"]');
      if(event.target.value.trim() && first){event.preventDefault();first.click();}
    }
    if(event.key!=="Escape" || $("#decision-dialog").open)return;
    if(pane){event.preventDefault();closePane();return;}
    if(state.detail || state.back.length){event.preventDefault();goBack();}
  });
  let edgeSwipe=null, suppressSwipeClick=false;
  document.addEventListener("pointerdown",event=>{
    if(event.pointerType!=="touch" || !compactLibrary.matches || $("#decision-dialog").open ||
      event.target.closest("input,textarea,select,[data-mechanism],[data-grip],[data-library-grip],[data-canvas-node],.octet-dial,.patch-plug"))return;
    const x=event.clientX, distanceRight=innerWidth-x;
    const from=pane==="left" && rail.contains(event.target)?"close-left":
      pane==="right" && inspector.contains(event.target)?"close-right":
      !pane && x>=13 && x<=34?"left":!pane && distanceRight>=13 && distanceRight<=34?"right":null;
    if(from)edgeSwipe={from,x,y:event.clientY,id:event.pointerId};
  });
  document.addEventListener("pointerup",event=>{
    const swipe=edgeSwipe;
    if(!swipe || swipe.id!==event.pointerId)return;
    edgeSwipe=null;
    const dx=event.clientX-swipe.x, dy=event.clientY-swipe.y;
    const direction=["left","close-right"].includes(swipe.from)?1:-1;
    if(dx*direction<66 || Math.abs(dx)<1.7*Math.abs(dy))return;
    suppressSwipeClick=true;setTimeout(()=>{suppressSwipeClick=false;},0);
    if(swipe.from.startsWith("close-"))closePane();else togglePane(swipe.from);
  });
  document.addEventListener("pointercancel",()=>{edgeSwipe=null;});
  function variantNotice() {
    if(state.variant==="ready")return "";
    if(["profile","expert","welcome"].includes(state.screenId))return "";
    const extraNotes={
      disconnected:"Подключение можно запустить вручную.",waking:"Получен первый запрос. Ожидается подтверждение запуска выхода.",
      blocked:"Исполнитель подтвердил отказ выхода.",failover:"Основной профиль не ответил. Проверяется резервный.",
      stale:"Последний доступный снимок сделан в 09:42:18. Он описывает состояние на это время.",
      incompatible:"У импортированной ветви другая платформа. Редактор сохраняет её вместе с профилем."
    };
    const notes={empty:"Объекты появятся после добавления или получения данных.",starting:"Исполнитель готовит соединение.",checking:"Туннель запущен. Приложение ждёт ответа через выбранный выход.",timeout:"Прикладной запрос не получил ответа. Факт доступности сервера показан отдельно.",offline:"На устройстве пропала исходная сеть.",stopping:"Команда принята. Идёт освобождение туннеля.",stopFailed:"Остановка не подтверждена. Доступно повторное отключение.",denied:"Источник отказал в доступе. Доступные наблюдения сохранены.",error:"Операция завершилась ошибкой. Предыдущий подтверждённый результат доступен.",draft:"Изменения можно проверить перед сохранением.",partial:"Часть данных отсутствует. Вывод ограничен доступными источниками.",historic:"Показано решение исходной ревизии.",sleeping:"Выход ожидает запроса."};
    const explanation=notes[state.variant] || extraNotes[state.variant];
    return explanation?'<div class="variant-note"><b>'+html(designMap.states[state.variant])+'</b><span>'+html(explanation)+'</span></div>':"";
  }
  function modal() {
    const dialog=$("#decision-dialog"), meta=designMap.byId[state.screenId];
    if(meta.type!=="Диалог") {if(dialog.open)dialog.close();$("#dialog-body").replaceChildren();return;}
    $("#dialog-title").textContent=state.screenId==="switch-profile"?"Сменить источник VPN?":meta.title;
    $("#dialog-owner").textContent=designMap.byId[meta.parent].title;
    $("#dialog-message").innerHTML=variantNotice();
    $("#dialog-body").replaceChildren(...primary.childNodes);
    $("#dialog-body").querySelector(".compact-context")?.remove();
    $("#dialog-actions").innerHTML="";
    if(state.screenId==="apply" && state.savedRev!==state.activeRev && state.variant!=="error") {
      const mode=applyMode();
      $("#dialog-actions").innerHTML=mode==="hot"?btn("apply","Применить к примеру","action"):
        btn("defer","При следующем подключении")+(state.connected?btn("restart","Переподключить учебный сеанс","action"):"");
    }
    const parent=designMap.byId[meta.parent];
    $("#page-title").textContent=parent.title;
    if(state.screenId==="switch-profile"){
      primary.innerHTML=vpnPanel();
      inspector.innerHTML=connection.pathPanel(sessionPhase(),connection.sourceName(state.vpnSource));
    }else{
      primary.innerHTML=block(parent.title,"<p class='meta'>"+html(parent.purpose)+"</p>");
    }
    if(!dialog.open)dialog.showModal();
  }
  $("#decision-dialog").addEventListener("cancel",e=>{e.preventDefault();goBack();});
  const chipRoles={input:["⇥","Вход"],gate:["◇","Условие"],tail:["↳","По умолчанию"],output:["◎","Выход"],block:["⊘","Запрет"]};
  function silk(role){
    const [sign,label]=chipRoles[role];
    return '<span class="chip-silk" data-role="'+role+'"><i aria-hidden="true">'+sign+'</i>'+label+'</span>';
  }
  function viewKeys(active){
    return '<div class="seg route-views" role="group" aria-label="Представление маршрутов">'+[["routes","Список"],["graph","Схема"]].map(([id,title])=>
      '<button type="button" class="minor" aria-pressed="'+(active===id)+'" data-op="screen" data-id="'+id+'">'+title+'</button>').join("")+'</div>';
  }
  function arrows(rule,siblings){
    if(rule.kind==="default")return "";
    const i=siblings.indexOf(rule);
    return '<span class="move-actions lcd-arrows" role="group" aria-label="Приоритет правила">'+[[-1,"up","выше"],[1,"down","ниже"]].map(([delta,id,label])=>{
      const neighbor=siblings[i+delta], enabled=Boolean(neighbor&&neighbor.kind!=="default");
      return '<button type="button" data-op="move-'+id+'" data-id="'+rule.id+'" aria-label="Переместить '+label+' · '+html(rule.name)+'"'+
        (enabled?'':' disabled')+'><i aria-hidden="true"></i></button>';
    }).join("")+'</span>';
  }
  function renderRouteWorkspace() {
    function lines(siblings,depth=0){return siblings.map(r=>{
      const label=r.children?"К дочерним ветвям":r.enabled?targets[r.target]:"Выключено";
      const outlet='<span class="node-target">'+html(label)+'</span>';
      const grip=r.kind==="default"||siblings.length===1?'<span class="grip fixed" aria-hidden="true"></span>':
        '<button class="grip" data-grip="'+r.id+'" aria-label="Перенести '+html(r.name)+'" title="Перетащите правило. Alt + стрелка меняет приоритет">⠿</button>';
      return '<div class="rule-line" data-depth="'+depth+'" data-rule="'+r.id+'">'+grip+
        '<button class="node" data-op="select" data-id="'+r.id+'">'+'<b>'+html(r.name)+'</b><small>'+html(ruleDescription(r))+
        '</small></button>'+outlet+(siblings.length>1?arrows(r,siblings):"")+'</div>'+
        (r.children?'<div class="rule-children">'+lines(r.children,depth+1)+'</div>':"");
    }).join("");}
    return viewKeys("routes")+'<div class="route-tree">'+lines(state.drafts.rules)+'</div>'+
      '<p class="meta sub">Приоритет сверху вниз. В сеансе действует ревизия '+state.activeRev+'.</p>';
  }
  function moveRule(id,delta){
    const b=branch(id);if(!b)return;
    const rules=b.siblings, old=rules.indexOf(b.rule), next=old+delta;
    if(!rules[next] || rules[next].kind==="default" || b.rule.kind==="default")return;
    rules.splice(next,0,rules.splice(old,1)[0]);render();
    primary.querySelector('[data-grip="'+id+'"]')?.focus({preventScroll:true});notice("Порядок изменён в черновике");
  }
  const layoutPoints={}, manualPositions=new Map();
  let nodeDrag=null;
  function layoutView(){
    const branches=ruleConditions.branches(state.drafts.rules);
    const cards=[];
    function chip(id,parent,name,role,x,y,action,rule){
      layoutPoints[id]=manualPositions.get(id)||[x,y];
      const command=action?' data-op="'+action+'" data-id="'+html(rule)+'"':'';
      const current=rule&&state.selected.routes===rule&&action==="select"?' aria-pressed="true"':'';
      cards.push('<button type="button" class="canvas-node"'+command+current+' data-canvas-node="'+id+'" data-parent="'+(parent||"")+'" data-role="'+role+'" aria-label="'+
        html(chipRoles[role][1]+" · "+name)+'">'+silk(role)+'<b>'+html(name)+'</b></button>');
    }
    chip("root",null,"Трафик устройства","input",.27,.5/(branches.length+1));
    branches.forEach(({rule:r,depth,parent},i)=>{
      const y=(i+1.5)/(branches.length+1), x=.27+depth*.10;
      chip(r.id,parent?.id||"root",r.name,r.kind==="default"?"tail":"gate",x,y,"select",r.id);
      if(!r.children)chip("out-"+r.id,r.id,targets[r.target],r.target==="block"?"block":"output",.78,y,"patch-rule",r.id);
    });
    const reset='<button type="button" class="minor board-reset" data-op="layout-reset" aria-label="Сбросить позиции" title="Сбросить позиции"'+
      (manualPositions.size?'':' hidden')+'><span aria-hidden="true">↶</span></button>';
    return '<div class="board-tools">'+viewKeys("graph")+reset+'</div>'+
      '<div class="board-viewport" tabindex="0" aria-label="Монтажная плата"><div class="layout-plane" data-rows="'+branches.length+'"><canvas aria-hidden="true"></canvas>'+
      cards.join("")+'</div></div>';
  }
  function paintLayout(){
    const plane=primary.querySelector(".layout-plane");
    if(!plane)return;
    const nodesOnBoard=[...plane.querySelectorAll("[data-canvas-node]")];
    const rowHeight=Math.max(68,...nodesOnBoard.map(n=>n.offsetHeight+16));
    plane.style.height=(rowHeight*(Number(plane.dataset.rows)+1))+"px";
    const canvas=plane.firstChild, width=plane.clientWidth,height=plane.clientHeight,scale=Math.min(devicePixelRatio||1,2);
    if(!width||!height)return;
    canvas.width=width*scale;canvas.height=height*scale;
    const g=canvas.getContext("2d");g.scale(scale,scale);g.lineJoin="round";g.lineCap="round";
    const nodes=new Map();
    for(const node of plane.querySelectorAll("[data-canvas-node]")){
      const id=node.dataset.canvasNode,[x,y]=layoutPoints[id];
      node.style.left=x*100+"%";node.style.top=y*100+"%";
      nodes.set(id,{node,x:x*width,y:y*height,w:node.offsetWidth/2+2});
    }
    for(const {node,x,y,w} of nodes.values()){
      const p=nodes.get(node.dataset.parent);if(!p)continue;
      const terminal=["output","block"].includes(node.dataset.role), sign=terminal?(x>=p.x?1:-1):-1;
      const start=p.x+sign*p.w,end=x+(terminal?-sign:-1)*w;
      const bend=terminal?(start+end)/2:Math.max(7,Math.min(start,end)-(node.dataset.parent==="root"?16:8));
      g.beginPath();g.moveTo(start,p.y);g.lineTo(bend,p.y);g.lineTo(bend,y);g.lineTo(end,y);
      g.lineWidth=4;g.strokeStyle="#11201d";g.stroke();g.lineWidth=1.6;g.strokeStyle=terminal?"#c3ab7c":"#87a799";g.stroke();
      for(const [a,b] of [[start,p.y],[end,y]]){
        g.beginPath();g.arc(a,b,2.4,0,Math.PI*2);g.fillStyle="#23342e";g.fill();g.stroke();
      }
    }
  }
  function moveCanvasNode(node,x,y){
    const frame=node.parentElement.getBoundingClientRect(),width=node.offsetWidth/frame.width;
    const half=width/2+.02;
    const edge=(node.offsetHeight/2+6)/frame.height;
    const point=[Math.max(half,Math.min(1-half,x)),Math.max(edge,Math.min(1-edge,y))];
    layoutPoints[node.dataset.canvasNode]=point;
    manualPositions.set(node.dataset.canvasNode,point);
    primary.querySelector(".board-reset").hidden=false;
    paintLayout();
  }
  window.addEventListener("resize",paintLayout);
  let dragging=null, draggedPointer=null;
  document.addEventListener("pointerdown",()=>{draggedPointer=null;},true);
  const dropRow=(e,drag)=>{
    const row=document.elementFromPoint(e.clientX,e.clientY)?.closest(drag.inLibrary?"[data-library-drop]":"[data-rule]");
    if(drag.inLibrary && row){
      const target=row.dataset.libraryDrop, bounds=row.getBoundingClientRect();
      const height=(e.clientY-bounds.top)/bounds.height;
      drag.after=height>=.5;
      if(drag.id.startsWith("profile/") && target?.startsWith("folder/") && target!=="folder/root" && (height<.17 || height>.83))return null;
    }
    return row && (drag.surface.contains(row) || drag.inLibrary&&row.dataset.libraryDrop==="vpn-source")?row:null;
  };
  function targetKey(row,drag){return drag.inLibrary?row?.dataset.libraryDrop:row?.dataset.rule;}
  function canUse(key,drag){
    if(!drag.inLibrary)return Boolean(key && key!==drag.id && activeRule(key)?.kind!=="default" && branch(key)?.siblings===branch(drag.id)?.siblings);
    if(key==="vpn-source")return !drag.id.startsWith("folder/")||library.count(drag.id.split("/")[1])>0;
    return library.canDrop(drag.id,key);
  }
  function endDrag(){
    dragging?.source.classList.remove("drag-source");
    dragging?.label.remove();
    dragging?.target?.classList.remove("drop-target");
    if(dragging?.target)delete dragging.target.dataset.insertion;
    dragging=null;
  }
  for(const surface of [primary,rail]){
  surface.addEventListener("pointerdown",e=>{
    const node=e.target.closest("[data-canvas-node]");
    if(node && e.button===0){nodeDrag={node,pointer:e.pointerId,x:e.clientX,y:e.clientY,moved:false,original:manualPositions.get(node.dataset.canvasNode),offsetX:e.clientX-node.getBoundingClientRect().left-node.offsetWidth/2,
      offsetY:e.clientY-node.getBoundingClientRect().top-node.offsetHeight/2};node.setPointerCapture(e.pointerId);return;}
    const mech=e.target.closest("[data-mechanism]");
    if(mech && !mech.disabled){
      hardwareDepth=1;paintMechanism();
      if(mech.dataset.mechanism==="lever" && !otherOwner()){
        leverDrag={y:e.clientY,position:leverPosition(),moved:false};mech.setPointerCapture(e.pointerId);
      }
      return;
    }
    const grip=e.target.closest("[data-grip],[data-library-grip]") ||
      (e.pointerType==="mouse" && e.target.closest("button.name")?.querySelector("[data-library-grip]"));
    if(!grip || dragging || e.button!==0)return;
    const inLibrary=grip.hasAttribute("data-library-grip"), id=inLibrary?grip.dataset.libraryGrip:grip.dataset.grip;
    const source=grip.closest(inLibrary?"[data-library-drop]":"[data-rule]");
    const label=document.createElement("div");
    label.className="drag-label";label.textContent=source.dataset.label||source.querySelector(".node b").textContent;
    dragging={id,source,label,inLibrary,surface,pointer:e.pointerId,x:e.clientX,y:e.clientY,time:e.timeStamp,moved:false};
    (e.target.closest("button")||grip).setPointerCapture(e.pointerId);
  });
  surface.addEventListener("pointermove",e=>{
    if(nodeDrag){
      if(e.pointerId!==nodeDrag.pointer)return;
      nodeDrag.moved ||= Math.hypot(e.clientX-nodeDrag.x,e.clientY-nodeDrag.y)>=7;
      if(!nodeDrag.moved)return;
      const {node,offsetX,offsetY}=nodeDrag,frame=node.parentElement.getBoundingClientRect();
      node.classList.add("moving");
      moveCanvasNode(node,(e.clientX-frame.left-offsetX)/frame.width,(e.clientY-frame.top-offsetY)/frame.height);return;
    }
    if(leverDrag){
      const dy=e.clientY-leverDrag.y;
      leverDrag.moved||=Math.abs(dy)>4;
      leverPreview=Math.max(0,Math.min(1,leverDrag.position+dy/60));paintMechanism();
    }
    const drag=dragging;
    if(!drag || drag.pointer!==e.pointerId)return;
    if(!drag.moved && Math.hypot(e.clientX-drag.x,e.clientY-drag.y)<(drag.inLibrary?8:5))return;
    if(!drag.moved && drag.inLibrary && e.pointerType==="touch" && e.timeStamp-drag.time<450){endDrag();return;}
    if(!drag.moved){drag.moved=true;drag.source.classList.add("drag-source");document.body.append(drag.label);}
    drag.target?.classList.remove("drop-target");
    if(drag.target)delete drag.target.dataset.insertion;
    const target=dropRow(e,drag);
    drag.target=canUse(targetKey(target,drag),drag)?target:null;
    drag.target?.classList.add("drop-target");
    if(drag.inLibrary && drag.target && (drag.target.dataset.libraryDrop.startsWith("profile/") || drag.id.startsWith("folder/") && drag.target.dataset.libraryDrop.startsWith("folder/")))
      drag.target.dataset.insertion=drag.after?"after":"before";
    const cartridge=drag.target?.dataset.libraryDrop==="vpn-source";
    if(cartridge!==drag.label.classList.contains("cassette-preview")){
      drag.label.classList.toggle("cassette-preview",cartridge);
      if(cartridge)drag.label.innerHTML=connection.dragFace(drag.id.split("/")[0],drag.source.dataset.label);
      else drag.label.textContent=drag.source.dataset.label||drag.source.querySelector(".node b").textContent;
    }
    if(drag.inLibrary && !cartridge){
      const name=drag.target?.dataset.label;
      drag.label.textContent=!drag.target?"Отпустите для отмены":drag.target.dataset.insertion
        ?(drag.after?"После «":"Перед «")+name+"»":name?"В папку «"+name+"»":"Без папки";
    }
    drag.label.style.left=Math.max(6,Math.min(e.clientX+10,innerWidth-drag.label.offsetWidth-7))+"px";
    drag.label.style.top=Math.max(6,Math.min(e.clientY+12,innerHeight-drag.label.offsetHeight-7))+"px";
  });
  surface.addEventListener("pointerup",e=>{
    if(nodeDrag){if(e.pointerId!==nodeDrag.pointer)return;if(nodeDrag.moved)draggedPointer=e.pointerId;nodeDrag.node.classList.remove("moving");nodeDrag=null;return;}
    hardwareDepth=0;
    if(leverDrag?.moved){
      const requested=leverPreview>.60?1:leverPreview<.40?0:leverDrag.position;
      suppressPower=true;setTimeout(()=>{suppressPower=false;},0);
      const changed=requested!==leverDrag.position;
      leverDrag=null;leverPreview=null;paintMechanism();if(changed)powerAction();return;
    }
    leverDrag=null;leverPreview=null;paintMechanism();
    const drag=dragging;
    if(!drag || drag.pointer!==e.pointerId)return;
    // Touch browsers may suppress the next synthetic click after a drag. Dispatch the
    // icon's normal button action on a stationary touch and consume its compatibility click.
    const tappedIcon=drag.inLibrary && !drag.moved && e.pointerType==="touch";
    if(drag.moved || tappedIcon)draggedPointer=e.pointerId;
    const key=targetKey(dropRow(e,drag),drag);endDrag();
    if(tappedIcon){
      if(key===drag.source.dataset.libraryDrop)drag.source.querySelector("button.name")?.click();
      return;
    }
    if(!drag.moved || !canUse(key,drag))return;
    if(key==="vpn-source"){
      const [kind,id]=drag.id.split("/");chooseConfig(id,kind);
    }else if(drag.inLibrary)library.move(drag.id,key,false,drag.after);
    else {
      const index=id=>branch(id).siblings.indexOf(activeRule(id));
      moveRule(drag.id,index(key)-index(drag.id));
    }
  });
  surface.addEventListener("pointercancel",()=>{if(nodeDrag?.moved){const id=nodeDrag.node.dataset.canvasNode;
      if(nodeDrag.original)manualPositions.set(id,nodeDrag.original);else manualPositions.delete(id);
      render();
    }nodeDrag?.node.classList.remove("moving");nodeDrag=null;hardwareDepth=0;leverDrag=null;leverPreview=null;paintMechanism();endDrag();});
  }
  primary.addEventListener("pointerleave",()=>{if(!leverDrag && hardwareDepth){hardwareDepth=0;paintMechanism();}});
  primary.addEventListener("keydown",e=>{
    if(e.target.matches("button.cartridge") && !e.altKey && !e.ctrlKey && !e.metaKey && ["ArrowUp","ArrowDown"].includes(e.key)){
      const label=e.target.querySelector(".paper-label");
      if(label.scrollHeight>label.clientHeight){
        label.scrollTop+=(e.key==="ArrowUp"?-1:1)*label.clientHeight;
        e.preventDefault();return;
      }
    }
    if(e.altKey && ["ArrowUp","ArrowDown"].includes(e.key) && e.target.dataset.grip){e.preventDefault();moveRule(e.target.dataset.grip,e.key==="ArrowUp"?-1:1);return;}
    const node=e.target.closest("[data-canvas-node]");
    const direction={ArrowUp:[0,-.045],ArrowDown:[0,.045],ArrowLeft:[-.045,0],ArrowRight:[.045,0]}[e.key];
    if(node && direction){e.preventDefault();const p=layoutPoints[node.dataset.canvasNode];moveCanvasNode(node,p[0]+direction[0],p[1]+direction[1]);}
  });
  function restoreHistory(index){
    historyViews.set(historyIndex,{view:snapshot(),back:state.back.slice()});
    historyIndex=index;
    const {view,back}=historyViews.get(historyIndex), {top,inspectorTop,focusLocator,...fields}=view;
    Object.assign(state,fields,{selected:{...fields.selected},back:back.slice()});
    if(state.screenId==="profile")state.variant=lifecycleViews.includes(state.phase)?state.phase:"ready";
    arrangePaneForScreen();syncAddress();render();section.scrollTop=top;inspector.scrollTop=inspectorTop;focusSelection(focusLocator);
  }
  window.addEventListener("popstate",e=>{
    if(e.state?.key===historyKey && historyViews.has(e.state.index))restoreHistory(e.state.index);
  });
  // An externally selected atlas example gets a fresh in-memory session.
  window.addEventListener("hashchange",()=>{if(history.state?.key!==historyKey)location.reload();});
  if(window.lerWorkbench){
    const stage=document.querySelector("#primary-content");
    const watcher=new MutationObserver(()=>workbenchExtensions.fill());
    watcher.observe(stage,{childList:true});
    window.addEventListener("resize",()=>workbenchExtensions.fill());
  }
  readAddress();render();syncAddress();
  if(window.lerWorkbench)workbenchExtensions.fill();
})();
