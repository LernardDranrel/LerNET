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
  const section = $(".primary");
  const historyKey = String(performance.timeOrigin);
  const historyViews = new Map();
  let historyIndex = 0;
  const state = {
    page: "profile", screenId: "profile", extra: null, variant: "ready", detail: false, selected: { profile: "resolver-a", routes: "office", traffic: "web", network: "dns" },
    drafts: copy(initial), saved: copy(initial), active: copy(initial), savedRev: 12, activeRev: 12,
    queries: { traffic: "", network: "" }, transport: "Все", example: "web",
    flowTab: "decision", reportSource: false, back: [], scroll: {}, editor: false, recordedId: null,
    extraRow: null, tableQueries: {}, importedNames: [], templateNames: [], importText: "", updateStep: 0,
    connected: true, phase: "ready", queuedRev: null, restarting: false, permission: false, archiveReview: false
  };
  const html = value => String(value ?? "").replace(/[&<>"']/g, char => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[char]));
  const same = (a, b) => JSON.stringify(a) === JSON.stringify(b);
  const field = (label, control) => '<div class="field">' + label + control + '</div>';
  const pick = (id, label, options, value) => field('<label for="' + id + '">' + html(label) + '</label>',
    '<select id="' + id + '">' + Object.entries(options).map(([v, title]) =>
      '<option value="' + html(v) + '"' + (v === value ? ' selected' : '') + '>' + html(title) + '</option>').join("") + '</select>');
  const input = (id, label, value, attrs = "") => field('<label for="' + id + '">' + html(label) + '</label>',
    '<input id="' + id + '" value="' + html(value) + '" ' + attrs + '>');
  const btn = (op, label, css = "minor", value = "") => '<button type="button" class="' + css + '" data-op="' + op + '" data-id="' + html(value) + '">' + html(label) + '</button>';
  const details = pairs => '<dl>' + pairs.map(([key, val]) => '<dt>' + html(key) + '</dt><dd>' + html(val) + '</dd>').join("") + '</dl>';
  const block = (title, body) => '<section class="block"><h3>' + html(title) + '</h3>' + body + '</section>';
  const selectedId = () => state.selected[state.page];
  const example = () => flows.find(f => f.id === state.example);
  const activeRule = id => state.drafts.rules.find(r => r.id === id);
  const activeDns = id => state.drafts.dns.find(r => r.id === id);
  const currentPlatform = () => {
    const forced = new URLSearchParams(location.search).get("platform");
    return ["windows","android"].includes(forced) ? forced : (matchMedia("(max-width:760px)").matches ? "android" : "windows");
  };
  const lifecycleViews = ["disconnected","empty","starting","checking","timeout","offline","stopping","stopFailed"];
  const sessionLabels = {
    empty:["Нет профиля","off"], disconnected:["Отключено","off"], starting:["Запуск","pending"],
    checking:["Проверяем путь","pending"], ready:["Трафик проходит","good"], timeout:["Таймаут через VPN","failed"],
    offline:["Нет исходной сети","pending"], stopping:["Остановка","pending"], stopFailed:["Остановка не подтверждена","failed"]
  };
  const sessionPhase = () => state.phase === "ready" && !state.connected ? "disconnected" : state.phase;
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
  const views = createDesignViews({state, html, btn, details, block, notice, show:showScreen, render, changes:renderChanges,
    platform:currentPlatform, inspectorHeading, impactLabel, openDetail, stop:() => startTransition(false)});
  function phaseChanged(phase) {
    state.phase=phase;
    if(state.screenId==="profile") {
      state.variant=lifecycleViews.includes(phase)?phase:"ready";
      syncAddress();
    }
    render();
  }
  function acknowledgeSaved() {
    state.active=copy(state.saved);state.activeRev=state.savedRev;state.queuedRev=null;
  }
  function startTransition(wanted) {
    clearTimeout(connectionTimer);
    state.back=[]; openScreen("profile"); phaseChanged(wanted?"starting":"stopping");
    connectionTimer=setTimeout(()=>{
      if(!wanted) {
        state.connected=false;
        if(state.restarting){state.restarting=false;startTransition(true);} else phaseChanged("disconnected");
        return;
      }
      state.connected=true; acknowledgeSaved(); phaseChanged("checking");
      connectionTimer=setTimeout(()=>phaseChanged("ready"),900);
    },650);
  }
  function openScreen(id, variant = "ready") {
    if (!designMap.byId[id]) id = "profile";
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
    openScreen(id,variant); syncAddress(true);render();section.scrollTop=0;inspector.scrollTop=0;
    (state.detail ? inspector : section).focus({preventScroll:true});
  }
  function rememberView() {
    const view=snapshot();
    historyViews.set(historyIndex,{view,back:state.back.slice()});
    state.back.push(view);
  }
  function openDetail(row=null) {
    rememberView();state.extraRow=row;state.detail=true;syncAddress(true);render();inspector.focus({preventScroll:true});
  }
  function syncAddress(push=false) {
    const hash=locationFor(state.screenId,state.variant);
    if(push)history.pushState({key:historyKey,index:++historyIndex},"",hash);
    else history.replaceState({key:historyKey,index:historyIndex},"",hash);
    if(window.parent!==window) window.parent.postMessage({kind:"lernet-design",screen:state.screenId,variant:state.variant},"*");
  }
  function readAddress() {
    const [id,query] = location.hash.slice(1).split("?");
    const variant = new URLSearchParams(query||"").get("state")||"ready";
    if(id==="profile" || id==="stop") {
      state.phase=lifecycleViews.includes(variant)?variant:"ready";
      state.connected=!["empty","disconnected"].includes(state.phase);
    }
    openScreen(id||"profile",designMap.byId[id]?.variants.includes(variant) ? variant : "ready");
    if(id==="library" && variant==="empty" || id==="welcome"){state.phase="empty";state.connected=false;}
    if(id==="apply" && ["error","draft"].includes(variant) && state.savedRev===state.activeRev) {
      state.drafts.rules[0].target="direct";
      if(variant==="error"){state.saved=copy(state.drafts);state.savedRev++;}
    }
    if(variant==="error" && id==="profile-edit") state.drafts.properties["profile-edit"]={port:"65536"};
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
    return { page: state.page, selected: { ...state.selected }, detail: state.detail, flowTab: state.flowTab,
      reportSource: state.reportSource, example: state.example, editor: state.editor, screenId:state.screenId, extra:state.extra, variant:state.variant,
      extraRow:state.extraRow, recordedId:state.recordedId, focusLocator,top: section.scrollTop, inspectorTop: inspector.scrollTop };
  }
  function jump(page, id, options = {}) {
    rememberView();
    state.scroll[state.page] = section.scrollTop;
    state.page = page; state.selected[page] = id; state.detail = true; state.editor = !!options.editor;
    state.extra=null;state.variant="ready";state.screenId=options.recorded ? "recorded" : (page==="traffic"?"flow":page==="profile"?"dns-editor":page);
    state.recordedId=options.recorded ? options.example : null;
    state.reportSource = !!options.source; state.flowTab = "decision";
    if (options.example) state.example = options.example;
    syncAddress(true);render(); inspector.scrollTop = 0; inspector.focus({ preventScroll: true });
  }
  function focusSelection(locator) {
    const trigger=locator && document.querySelector(locator);
    if(trigger?.getClientRects().length){trigger.focus({preventScroll:true});return;}
    const selected = primary.querySelector('.grid-row.selected');
    (state.detail ? inspector : selected || section).focus({ preventScroll: true });
  }
  function goBack() {
    if(historyIndex>0 && historyViews.has(historyIndex-1)){history.back();return;}
    const owner=designMap.byId[state.screenId]?.parent;
    if(state.detail && state.extra) state.detail=false;
    else if(owner) openScreen(owner);
    else {state.detail=false;state.editor=false;state.reportSource=false;}
    syncAddress();render();focusSelection();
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
  function reportSections() {
    const groups=[["Сетевой путь",["adapters","system-routes","dns-os","filters"]],["Устройство и программы",["programs","device","system-events"]],["История и данные",["changes","sources","export"]]];
    return '<div class="report-groups">'+groups.map(([title,ids])=>'<section><h3>'+html(title)+'</h3>'+ids.map(id=>btn("screen",designMap.byId[id].title+" ›","report-link",id)).join("")+'</section>').join("")+'</div>';
  }
  function ruleDescription(rule) {
    return reviewModel.ruleDescription(rule);
  }
  function powerControl(phase) {
    const text={starting:"Отменить запуск",checking:"Отменить проверку и отключить",disconnected:"Подключить",ready:"Отключить",timeout:"Отключить",offline:"Отключить",stopping:"Останавливаем…",stopFailed:"Повторить остановку"}[phase];
    return '<button type="button" class="power" data-op="power" data-tone="'+sessionLabels[phase][1]+'"'+(phase==="stopping"?' disabled':'')+'>'+html(text)+'</button>';
  }
  function probeRows(phase) {
    const netDown = phase === "offline";
    const checking = ["ready","timeout","checking"].includes(phase);
    const rows = [
      ["Исходная сеть",netDown?"Утеряна":checking?"Учебный Ethernet":"Нет свежего измерения",netDown?"failed":checking?"good":"off"],
      ["Сервер VPN",checking?"Ответ получен · 24 мс":"Нет свежего измерения",checking?"good":"off"],
      ["Трафик через VPN",{ready:"Ответ через VPN · 09:42:16",timeout:"Нет ответа за 15 с",checking:"Проверка выполняется"}[phase]||"Нет свежего измерения",phase==="ready"?"good":phase==="timeout"?"failed":phase==="checking"?"pending":"off"]
    ];
    return '<ol class="probe-path">'+rows.map(([stage,value,tone])=>'<li data-tone="'+tone+'"><span class="probe-dot" aria-hidden="true"></span><div><b>'+html(stage)+'</b><small>'+html(value)+'</small></div></li>').join("")+'</ol>';
  }
  function renderPrimary() {
    const meta=designMap.byId[state.screenId];
    $("#page-title").textContent = state.extra || state.screenId==="graph" ? meta.title : titles[state.page];
    $("#page-description").textContent = state.extra || state.screenId==="graph" ? meta.purpose : descriptions[state.page];
    if(state.extra){primary.innerHTML=views.primary(state.extra);return;}
    if (state.page === "traffic") {
      primary.innerHTML = '<div class="tools">' + toolSearch("flow-query", "Найти программу, домен или IP", state.queries.traffic) +
        '<select id="flow-transport" aria-label="Транспорт">' + ["Все", "TCP", "UDP"].map(t =>
          '<option' + (state.transport === t ? ' selected' : '') + '>' + t + '</option>').join("") + '</select></div><div id="rows">' + flowRows() + '</div>';
    } else if (state.page === "network") {
      primary.innerHTML = '<div class="tools">' + toolSearch("report-query", "Поиск по всему снимку", state.queries.network) +
        '</div><div id="rows">' + evidenceRows() + '</div>';
    } else if (state.page === "routes") {
      primary.innerHTML = renderRouteWorkspace();
    } else {
      const phase=sessionPhase(), [status,tone]=sessionLabels[phase];
      primary.innerHTML = block("Рабочий профиль", '<div class="card pad"><div class="hero-session"><span class="signal ' + tone + '" aria-hidden="true">⏻</span><div><h2>Рабочий VPN</h2><p>'+html(status)+'</p></div></div>' +
        details([["Исполнитель", state.active.properties.runtime?.owner || "Экспертная схема"], ["Применённая ревизия", String(state.activeRev)]]) +
        (phase==="empty"?"":powerControl(phase)) + '</div>') +
        block("DNS-серверы профиля", list(state.drafts.dns.map(d => row(d.id, [pair(d.name, d.host), d.transport.toUpperCase() + ' · ' + html(effectivePort(d))]))));
      if(state.screenId==="profile")primary.insertAdjacentHTML("beforeend",'<div class="mobile-health">'+block("Проверка пути",probeRows(phase))+'</div>');
      if(phase==="empty") primary.innerHTML=block("Профилей пока нет",'<p class="sub">Добавьте ссылку, файл или архив LerNET.</p><div class="actions action-row">'+btn("screen","Добавить профиль","action","import")+'</div>');
    }
    const children={profile:["library","runtime","permission","conflict","path"],routes:["templates","exits","simulate","apply"],traffic:["events","journal"]};
    primary.insertAdjacentHTML("beforeend",state.page==="network"?reportSections():views.links(children[state.page]));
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
      const current = state.active.rules.find(r => r.id === rule.id);
      panel += block("Действует в сеансе · ревизия " + state.activeRev, details([["Условие", ruleDescription(current)], ["Выход", targets[current.target]], ["Правило", current.enabled ? "Включено" : "Выключено"]]));
      return panel + btn("edit-rule", "Изменить правило", "action") + views.links(["conditions","targets","redirect"]);
    }
    if (rule.kind !== "default") {
      if(!rule.conditions?.kind || rule.conditions.kind==="Домен")panel += pick("rule-kind", "Условие домена", { exact: "Точный домен", suffix: "Домен и поддомены" }, rule.kind) +
        input("rule-host", "Имя домена", rule.host, 'autocomplete="off" spellcheck="false" aria-describedby="field-error"');
      else panel+=block("Условие",details([["Совпадение",ruleDescription(rule)]]));
      panel+='<label class="toggle"><input type="checkbox" class="check" id="rule-enabled"' + (rule.enabled ? ' checked' : '') + '>Правило включено</label>';
    }
    panel += pick("rule-target", "Куда направить", targets, rule.target) +
      '<p id="field-error" class="error-text" aria-live="polite"></p>' +
      pick("example-flow", "Рассчитать на примере", Object.fromEntries(flows.map(f => [f.id, f.host || f.ip])), reference.id) +
      '<div class="result" id="prediction" aria-live="polite"></div>';
    return panel + views.links(["conditions","targets","redirect","simulate"]);
  }
  function renderDns(dns) {
    let panel = inspectorHeading(dns.name, "Рабочий профиль · DNS");
    panel += pick("dns-transport", "Транспорт", { udp: "UDP", tcp: "TCP", tls: "DNS over TLS", https: "DNS over HTTPS" }, dns.transport) +
      input("dns-host", "Имя или IP-адрес", dns.host, 'spellcheck="false" autocomplete="off" aria-describedby="field-error"') +
      pick("dns-inherit", "Откуда взять порт", { yes: "Стандартный для транспорта", no: "Задать в профиле" }, dns.inheritPort ? "yes" : "no") +
      input("dns-port", "Порт", effectivePort(dns), 'type="number" inputmode="numeric" min="1" max="65535" step="1" aria-describedby="field-error"' + (dns.inheritPort ? ' disabled' : '')) +
      '<p id="field-error" class="error-text" aria-live="polite"></p><div class="result" id="prediction" aria-live="polite"></div>';
    return panel;
  }
  function renderReport(item) {
    const head = inspectorHeading(item.title, item.section + " · " + item.kind);
    if (!state.reportSource) return head + '<p>' + html(item.summary) + '</p>' +
      '<div class="result"><p>Источник · ' + html(item.source) + '</p><p class="meta">' + html(item.time) + '</p></div>' +
      btn("source", "Показать запись источника", "action", item.id);
    return head + block(item.source, details([["Время", item.time], ...item.fields])) +
      (item.relatedFlow ? btn("related-flow", "Открыть это соединение", "minor", item.relatedFlow) : "") +
      (item.relatedDns ? btn("related-dns", "Открыть этот DNS-сервер", "minor", item.relatedDns) : "");
  }
  function renderInspector() {
    inspector.hidden = false;
    if(state.extra){inspector.innerHTML=views.side(state.extra);views.refreshFields();return;}
    if(state.page==="traffic" && state.variant==="empty"){inspector.innerHTML=block("Сведения о соединении","<p>Здесь появятся сведения, когда источник передаст первое соединение.</p>");return;}
    if(state.screenId==="profile" && sessionPhase()==="empty"){inspector.innerHTML=block("Доступные источники",views.links(["import","archive"]));return;}
    if(state.screenId==="profile" && !state.detail){
      inspector.innerHTML=inspectorHeading("Проверка пути","Рабочий VPN · текущий сеанс")+probeRows(sessionPhase())+views.links(["events","path"]);return;
    }
    const id = selectedId();
    if (state.page === "traffic") inspector.innerHTML = renderFlow(flows.find(f => f.id === id));
    if (state.page === "routes") inspector.innerHTML = renderRule(activeRule(id));
    if (state.page === "profile") inspector.innerHTML = renderDns(activeDns(id));
    if (state.page === "network") inspector.innerHTML = renderReport(evidence.find(e => e.id === id));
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
        btn("discard", "Отменить правки") + '<button class="action" data-op="save"' + (invalid.length || views.invalid() ? ' disabled' : '') + '>Сохранить</button></div>';
    } else {
      const mode=applyMode(), queued=state.queuedRev===state.savedRev;
      const actions=mode==="hot"?btn("apply","Применить к примеру","action"):
        (queued?"":btn("defer","При следующем подключении","action"))+(state.connected?btn("review-restart","Переподключить…","minor"):"");
      bar.innerHTML='<span>Сохранена ревизия '+state.savedRev+'<small>'+html(queued?"Ожидает следующего подключения":impactLabel())+'</small></span><div class="actions">'+actions+'</div>';
    }
  }
  function render() {
    document.title = designMap.byId[state.screenId].title + " · LerNET 1.2.0";
    document.documentElement.dataset.platform=currentPlatform();
    document.body.dataset.screen=state.screenId;
    document.body.dataset.variant=state.variant;
    const parts=designMap.path(state.screenId);
    $("#breadcrumbs").innerHTML=parts.length>1 ? parts.slice(0,-1).map(s=>btn("screen",s.title,"trail",s.id)).join('<span aria-hidden="true"> / </span>') : "";
    $("#variant").innerHTML=variantNotice();
    $("#session-rev").textContent = "Схема · ревизия " + state.activeRev;
    for (const nav of document.querySelectorAll("[data-nav]")) {
      if (nav.dataset.nav === state.page) nav.setAttribute("aria-current", "page"); else nav.removeAttribute("aria-current");
    }
    $(".workspace").classList.toggle("show-detail", state.detail);
    if(state.extra || state.screenId==="graph") section.dataset.kind="nested"; else delete section.dataset.kind;
    const sideKey=state.screenId+"|"+selectedId()+"|"+state.reportSource;
    if(inspector.dataset.selection!==sideKey) {
      inspector.classList.remove("reveal"); void inspector.offsetWidth;inspector.classList.add("reveal");inspector.dataset.selection=sideKey;
    }
    const [label,tone]=sessionLabels[sessionPhase()];
    $(".session").dataset.tone=tone;$("#session-state").textContent=label;
    renderPrimary(); renderInspector(); renderChanges();modal();if(state.extra)views.refreshFields();
  }
  function refreshedEditor(id) {
    renderPrimary(); renderInspector(); renderChanges();
    document.getElementById(id)?.focus({ preventScroll: true });
  }
  document.addEventListener("input", event => {
    const el = event.target;
    if(views.handleInput(el,"input"))return;
    if (el.id === "flow-query" || el.id === "report-query") {
      state.queries[state.page] = el.value;
      $("#rows").innerHTML = state.page === "traffic" ? flowRows() : evidenceRows();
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
    refreshedEditor(el.id);
  });
  document.addEventListener("click", event => {
    const button = event.target.closest("button"); if (!button || button.disabled) return;
    if (button.dataset.nav) {
      rememberView();
      state.scroll[state.page] = section.scrollTop;
      openScreen(button.dataset.nav);
      syncAddress(true);render(); section.scrollTop = state.scroll[state.page] || 0; return;
    }
    const id = button.dataset.id;
    if(views.action(button.dataset.op,id))return;
    switch (button.dataset.op) {
      case "screen": showScreen(id);return;
      case "power":
        if(sessionPhase()==="stopFailed"){startTransition(false);return;}
        if(["starting","checking"].includes(sessionPhase())){state.restarting=false;startTransition(false);return;}
        if(state.connected)showScreen("stop");else startTransition(true);return;
      case "move-up": moveRule(id,-1);return;
      case "move-down": moveRule(id,1);return;
      case "back": goBack(); return;
      case "select":
        rememberView();
        state.selected[state.page] = id; state.detail = true; state.editor = false; state.reportSource = false; state.flowTab = "decision";state.recordedId=null;
        if(state.page==="traffic"){state.example=id;state.screenId="flow";} else if(state.page==="profile"){state.screenId="dns-editor";}
        syncAddress(true);
        render(); inspector.scrollTop = 0; inspector.focus({ preventScroll: true }); return;
      case "flow-tab": if(id===state.flowTab)return;rememberView();state.flowTab = id;state.screenId=id==="records"?"packets":"flow";syncAddress(true);renderInspector(); inspector.querySelector('[data-id="' + id + '"]')?.focus(); return;
      case "recorded-rule": { const f = flows.find(x => x.id === id); jump("routes", f.rule, { example: f.id,recorded:true }); return; }
      case "edit-rule": rememberView();state.screenId="rule-editor";state.editor = true; state.detail = true;syncAddress(true); render(); $("#rule-kind")?.focus({ preventScroll: true }); return;
      case "source": jump("network", id, { source: true }); return;
      case "related-flow": jump("traffic", id); return;
      case "related-dns": jump("profile", id); return;
      case "snapshot-row": {
        const [screen,index]=id.split("@");showScreen(screen);
        if(index!==""){state.extraRow=Number(index);state.detail=true;render();inspector.focus({preventScroll:true});}
        return;
      }
      case "discard": state.drafts = copy(state.saved); render(); notice("Восстановлена сохранённая версия"); return;
      case "save":
        if (issues(state.drafts).length || views.invalid()) return;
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
    if (event.key === "Escape" && !$("#decision-dialog").open && (state.detail || state.back.length)) { event.preventDefault(); goBack(); }
  });
  function variantNotice() {
    if(state.variant==="ready")return "";
    if(state.screenId==="profile" && ["disconnected","starting","checking","empty","stopping"].includes(state.variant))return "";
    const extraNotes={
      disconnected:"Подключение можно запустить вручную.",waking:"Получен первый запрос. Ожидается подтверждение запуска выхода.",
      blocked:"Исполнитель подтвердил отказ выхода.",failover:"Основной профиль не ответил. Проверяется резервный.",
      stale:"Последний доступный снимок сделан в 09:42:18. Он описывает состояние на это время.",
      incompatible:"У импортированной ветви другая платформа. Редактор сохраняет её вместе с профилем."
    };
    const notes={empty:"Объекты появятся после добавления или получения данных.",starting:"Исполнитель готовит соединение.",checking:"Туннель запущен. Приложение ждёт ответа через выбранный выход.",timeout:"Прикладной запрос не получил ответа. Факт доступности сервера показан отдельно.",offline:"На устройстве пропала исходная сеть.",stopping:"Команда принята. Идёт освобождение туннеля.",stopFailed:"Остановка не подтверждена. Доступно повторное отключение.",denied:"Источник отказал в доступе. Доступные наблюдения сохранены.",error:"Операция завершилась ошибкой. Предыдущий подтверждённый результат доступен.",draft:"Изменения можно проверить перед сохранением.",partial:"Часть данных отсутствует. Вывод ограничен доступными источниками.",historic:"Показано решение исходной ревизии.",sleeping:"Выход ожидает запроса."};
    return '<div class="variant-note"><b>'+html(designMap.states[state.variant])+'</b><span>'+html(notes[state.variant] || extraNotes[state.variant])+'</span></div>';
  }
  function modal() {
    const dialog=$("#decision-dialog"), meta=designMap.byId[state.screenId];
    if(meta.type!=="Диалог") {if(dialog.open)dialog.close();$("#dialog-body").replaceChildren();return;}
    $("#dialog-title").textContent=meta.title;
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
    primary.innerHTML=block(designMap.byId[meta.parent].title,"<p class='meta'>"+html(designMap.byId[meta.parent].purpose)+"</p>");
    if(!dialog.open)dialog.showModal();
  }
  $("#decision-dialog").addEventListener("cancel",e=>{e.preventDefault();goBack();});
  function renderRouteWorkspace() {
    const graph=state.screenId==="graph";
    const move=(r,i)=>r.kind==="default"?"":'<span class="move-actions"><button title="Переместить выше" aria-label="Переместить выше: '+html(r.name)+'" data-op="move-up" data-id="'+r.id+'"'+(i===0?" disabled":"")+'>↑</button><button title="Переместить ниже" aria-label="Переместить ниже: '+html(r.name)+'" data-op="move-down" data-id="'+r.id+'"'+(i>=state.drafts.rules.length-2?" disabled":"")+'>↓</button></span>';
    const rules=state.drafts.rules.map((r,i)=>'<div class="rule-line" data-rule="'+r.id+'">'+(r.kind==="default"?'<span class="grip fixed">└</span>':'<button class="grip" data-grip="'+r.id+'" aria-label="Перенести '+html(r.name)+'" title="Перетащите правило. Alt + стрелка меняет приоритет">⠿</button>')+
      '<button class="node" data-op="select" data-id="'+r.id+'"><b>'+html(r.name)+'</b><small>'+html(ruleDescription(r))+'</small></button><span class="node-target">'+html(r.enabled?targets[r.target]:"Выключено")+'</span>'+move(r,i)+'</div>').join("");
    return '<div class="seg">'+btn("screen","Список",graph?"minor":"minor marked","routes")+btn("screen","Схема",graph?"minor marked":"minor","graph")+'</div>'+
      '<div class="route-tree '+(graph?"as-graph":"")+'">'+(graph?'<div class="tree-root">Трафик устройства</div>':'')+rules+'</div>'+
      '<p class="meta sub">Приоритет сверху вниз. В сеансе действует ревизия '+state.activeRev+'.</p>';
  }
  function moveRule(id,delta){
    const rules=state.drafts.rules,old=rules.findIndex(r=>r.id===id),next=old+delta;
    if(old<0 || next<0 || next>=rules.length-1 || rules[old].kind==="default")return;
    rules.splice(next,0,rules.splice(old,1)[0]);render();
    primary.querySelector('[data-grip="'+id+'"]')?.focus({preventScroll:true});notice("Порядок изменён в черновике");
  }
  let dragging=null;
  primary.addEventListener("pointerdown",e=>{const el=e.target.closest("[data-grip]");if(!el)return;dragging={id:el.dataset.grip};el.setPointerCapture(e.pointerId);});
  primary.addEventListener("pointermove",e=>{if(!dragging)return;primary.querySelector(".drop-target")?.classList.remove("drop-target");const row=document.elementFromPoint(e.clientX,e.clientY)?.closest("[data-rule]");if(row && row.dataset.rule!=="fallback")row.classList.add("drop-target");});
  primary.addEventListener("pointerup",e=>{if(!dragging)return;const id=dragging.id;dragging=null;primary.querySelector(".drop-target")?.classList.remove("drop-target");const other=document.elementFromPoint(e.clientX,e.clientY)?.closest("[data-rule]")?.dataset.rule;const idx=s=>state.drafts.rules.findIndex(r=>r.id===s);if(other && other!==id && other!=="fallback")moveRule(id,idx(other)-idx(id));});
  primary.addEventListener("pointercancel",()=>{dragging=null;primary.querySelector(".drop-target")?.classList.remove("drop-target");});
  primary.addEventListener("keydown",e=>{if(e.altKey && ["ArrowUp","ArrowDown"].includes(e.key) && e.target.dataset.grip){e.preventDefault();moveRule(e.target.dataset.grip,e.key==="ArrowUp"?-1:1);}});
  window.addEventListener("popstate",e=>{
    if(e.state?.key!==historyKey || !historyViews.has(e.state.index))return;
    historyViews.set(historyIndex,{view:snapshot(),back:state.back.slice()});
    historyIndex=e.state.index;
    const {view,back}=historyViews.get(historyIndex), {top,inspectorTop,focusLocator,...fields}=view;
    Object.assign(state,fields,{selected:{...fields.selected},back:back.slice()});
    if(state.screenId==="profile")state.variant=lifecycleViews.includes(state.phase)?state.phase:"ready";
    syncAddress();render();section.scrollTop=top;inspector.scrollTop=inspectorTop;focusSelection(focusLocator);
  });
  // An externally selected atlas example gets a fresh in-memory session.
  window.addEventListener("hashchange",()=>{if(history.state?.key!==historyKey)location.reload();});
  readAddress();render();syncAddress();
})();
