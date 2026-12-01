function createDesignViews(ctx) {
  const { state, html, btn, details, block, hardware, dials, toggle, switchPosition, restoreControl, patchBay, notice, show, render, changes, platform } = ctx;
  const { flows, targets, simulate, effectivePort } = reviewModel;
  const values = () => state.drafts.properties;
  const transient = {};
  const localScreens = new Set(["import","archive","export","appearance","integration","logging"]);
  const selectedRule = () => ruleConditions.branches(state.drafts.rules).find(({rule})=>rule.id===state.selected.routes)?.rule;
  const cursors=new Map();
  function selection(edit=false){
    const rule=selectedRule(), expr=edit?ruleConditions.edit(rule):ruleConditions.read(rule);
    const cursor=cursors.get(rule.id)||{i:0,j:0};
    cursor.i=Math.min(cursor.i,expr.blocks.length-1);
    const block=expr.blocks[cursor.i];
    cursor.j=Math.min(cursor.j,block.values.length-1);
    cursors.set(rule.id,cursor);
    return {expr,cursor,block,value:block.values[cursor.j]};
  }
  const appOptions=()=>platform()==="android"?["Браузер · org.example.browser","Синхронизация · org.example.sync","Обновление · org.example.update"]:
    ["Браузер · browser.exe","Синхронизация · sync.exe","Обновление · updater.exe"];
  const fieldKey=id=>id==="profile-edit"&&state.profileContext&&state.profileContext!=="main"?id+"/"+state.profileContext:id;
  function read(id, field, key=fieldKey(id)) {
    if(id==="conditions"){
      const {expr,block,value}=selection();
      if(field.id==="join")return expr.join;
      if(field.id==="kind")return block.kind;
      return value[field.id]??field.value;
    }
    return (localScreens.has(id) ? transient : values())[key]?.[field.id] ?? field.value;
  }
  const write = (id, field, value) => {
    if(id==="conditions"){
      const selected=selection(true);
      if(field.id==="join")selected.expr.join=value;
      else if(field.id==="kind" && selected.block.kind!==value){
        selected.expr.blocks[selected.cursor.i]=ruleConditions.block(value);
        selected.cursor.j=0;
      }else selected.value[field.id]=value;
      return;
    }
    const target = localScreens.has(id) ? transient : values();
    const key=fieldKey(id);
    target[key] ??= {};
    if (String(value) === String(field.value)) delete target[key][field.id]; else target[key][field.id] = value;
    if (!Object.keys(target[key]).length) delete target[key];
  };
  function visible(id, field, scope=fieldKey(id)) {
    if(field.platform && field.platform!==platform())return false;
    if (!field.when) return true;
    const [key, expected] = field.when;
    const other = screenContent[id].fields.find(f => f.id === key);
    if (!other) return true;
    return (Array.isArray(expected) ? expected : [expected]).includes(read(id, other,scope));
  }
  function bounds(id,field){
    const [min,max]=field.bounds?.[platform()]??[field.min,field.max];
    if(id==="conditions" && field.id==="prefix" && !String(read(id,screenContent[id].fields.find(f=>f.id==="ip"))).includes(":"))return [min,32];
    return [min,max];
  }
  function problem(id, field, scope=fieldKey(id)) {
    const value = read(id, field,scope);
    if (field.type === "number") {
      const [min,max]=bounds(id,field);
      const format=field.precision?/^\d+(?:\.\d{1,3})?$/:/^\d+$/;
      if (!format.test(String(value)) || Number(value) < min || Number(value) > max)
        return "Введите "+(field.precision?"число":"целое число")+" от " + min + " до " + max + ".";
      if(id==="expert-health" && field.id==="maximum" && Number(value)<Number(read(id,screenContent[id].fields[0])))
        return "Максимальный интервал должен быть не меньше минимального.";
    }
    if (field.type === "address" && !reviewModel.address(String(value).trim())) return "Введите IP-адрес или имя узла.";
    if (field.type === "ip" && !(reviewModel.address(String(value).trim()) && (/^[0-9.]+$/.test(value) || String(value).includes(":")))) return "Введите адрес IPv4 или IPv6.";
    if (field.type==="ipv4" && reviewModel.ipNumber(String(value).trim())?.bits!==32)return "Нужен IPv4-адрес прямого DNS-сервера.";
    if(field.type==="json"){try{const data=JSON.parse(value);if(!data || Array.isArray(data) || typeof data!=="object")throw Error();}catch{return "Введите объект JSON в фигурных скобках.";}}
    if(id==="proxy" && ["user","password"].includes(field.id) && (!/^[!-~]{1,64}$/.test(value) || value.includes(":")))return "От 1 до 64 печатных знаков ASCII без пробела и двоеточия.";
    if (field.type === "domain" && (value || id==="conditions") && !reviewModel.hostname(String(value).trim())) return "Введите доменное имя без пути.";
    if(field.type==="https"){try{if(new URL(value).protocol!=="https:")throw Error();}catch{return "Нужен URL с https://.";}}
    if (field.type === "url") {
      try { if (!["https:","http:"].includes(new URL(value).protocol)) throw Error(); }
      catch { return "Введите адрес с http:// или https://."; }
    }
    return "";
  }
  function invalid() {
    return Object.keys(state.drafts.properties).some(key=>{
      const id=key.split("/")[0];return (screenContent[id]?.fields||[]).some(field=>visible(id,field,key)&&problem(id,field,key));
    });
  }
  function controls(id, fields) {
    return fields.filter(f => visible(id,f)).map(f => {
      const key = "x-" + f.id, value = read(id,f);
      const attrs = 'id="' + key + '" data-property="' + f.id + '"';
      if (f.type === "checkbox") return toggle(attrs,value,f.label);
      let ctl;
      if (f.type === "select") {
        const options = id==="conditions" && f.id==="app"?["",...appOptions()]:
          id === "external" && f.id === "type" && platform() === "android" ? f.options.filter(v => v !== "Системный интерфейс") : f.options;
        ctl = hardware.selector(key,f.label,'<select '+attrs+'>'+options.map(o=>'<option value="'+html(o)+'"'+(o===value?' selected':'')+'>'+html(o||"Выберите программу")+'</option>').join("")+'</select>');
      } else if(f.type==="json"){
        ctl='<textarea '+attrs+' rows="4" spellcheck="false" aria-describedby="'+key+'-error">'+html(value)+'</textarea>';
      } else {
        const type = ["number","password","url"].includes(f.type) ? f.type : "text";
        const [min,max]=type==="number"?bounds(id,f):[];
        ctl = '<input ' + attrs + ' type="' + type + '" value="' + html(value) + '" autocomplete="off" spellcheck="false"' +
          (type === "number" ? ' min="'+min+'" max="'+max+'" step="'+(f.precision?"0.001":"1")+'"' : '') + ' aria-describedby="' + key + '-error">';
        if(type==="number")ctl=hardware.number(key,f.label,ctl);
        if(["ipv4","ip","address"].includes(f.type))ctl=dials.editor(key,f.label,String(value),ctl,{scope:id+"/"+f.id});
        if(f.type==="password")ctl+=btn("reveal-password","Показать пароль","minor",key);
      }
      return '<div class="field"><label for="' + key + '">' + html(f.label) + (f.unit ? ' · ' + html(f.unit) : '') +
        '</label>' + ctl + '<small class="error-text" id="' + key + '-error"></small></div>';
    }).join("");
  }
  const links = ids => {
    const unique=[...new Set(ids||[])];
    if(!unique.length)return "";
    const list='<div class="related">'+unique.map(id=>btn("screen",designMap.byId[id].title,"object-link",id)).join("")+'</div>';
    return unique.length>2?'<details class="context-actions"><summary>Связанные экраны</summary>'+list+'</details>':list;
  };
  const facts = spec => spec.platform?.[platform()] || spec.facts;
  const listItem = item => '<button type="button" class="grid-row panel-jack" data-op="screen" data-id="'+html(item.link)+'">'+
    '<i class="jack-ring" aria-hidden="true"></i><span><b>'+html(item.name)+'</b>'+(item.note?'<small>'+html(item.note)+'</small>':"")+
    '</span><span class="jack-value">'+(item.value?'<span class="value-window">'+html(item.value)+'</span>':"")+'<i aria-hidden="true"></i></span></button>';
  function table(id, rows, q = "") {
    const body = rows.slice(1).map((cells, i) => ({ cells,i })).filter(r => r.cells.join(" ").toLowerCase().includes(q.trim().toLowerCase()));
    return '<div class="table-scroll"><table><thead><tr>' + rows[0].map(h => '<th scope="col">' + html(h) + '</th>').join("") +
      '</tr></thead><tbody>' + body.map(({cells,i}) => '<tr class="' + (state.extraRow === i ? 'picked' : '') + '">' + cells.map((v,j) =>
        '<td>' + (j ? html(v) : btn("table-row",v,"link",String(i))) + '</td>').join("") + '</tr>').join("") +
      '</tbody></table>' + (body.length ? '' : '<p class="empty">Строки по запросу не найдены.</p>') + '</div>';
  }
  const importExample = JSON.stringify({ outbounds:[{type:"vless", tag:"work", server:"gateway.example", server_port:443, uuid:"00000000-0000-4000-8000-000000000001"},{type:"direct",tag:"direct"}], dns:{servers:[{type:"tls",tag:"resolver",server:"192.0.2.53"}]}, route:{rules:[{domain_suffix:["office.example"],outbound:"direct"}]} },null,2);
  function configRows() {
    const schema=screenContent["profile-edit"].fields;
    const fields=schema.filter(f=>visible("profile-edit",f)).map(f=>{
      const value=read("profile-edit",f),format=v=>typeof v==="boolean"?(v?"Включено":"Выключено"):String(v);
      return [f.label,format(f.value),format(value),String(f.value)===String(value)?"Профиль":"Правка профиля"];
    });
    const dns=state.drafts.dns.map(d=>[d.name,reviewModel.initial.dns.find(s=>s.id===d.id)?.host||"Новая запись",d.host+" · "+effectivePort(d),
      d.inheritPort?"Порт задан транспортом "+d.transport.toUpperCase():"Свой порт профиля"]);
    const mtu=screenContent.defaults.fields.find(f=>f.id==="mtu"), extension=state.drafts.properties.extensions?.value;
    return [["Свойство","В исходнике","Эффективно","Откуда значение"],...fields,...dns,["MTU","Наследовать",String(read("defaults",mtu)),"Общие настройки"],
      ["vendor_note",extension??'{ "team": "example" }',"Поддержка не подтверждена","Исходник профиля"]];
  }
  function imported() {
    const raw = (state.importText || "").trim();
    if (!raw) return { error:"Вставьте ссылку, выберите файл или откройте учебный пример." };
    if (/^vless:\/\//i.test(raw)) return { rows:[["Ключ подключения","Ссылка VLESS","Будет создан профиль"]] };
    if (/^https?:\/\//i.test(raw)) return { error:"Для URL нужен ответ поставщика. Локальный макет работает с текстом файла. Можно выбрать учебный JSON." };
    try {
      const cfg = JSON.parse(raw);
      const out = Array.isArray(cfg) ? cfg : cfg.outbounds || (cfg.type ? [cfg] : []);
      if (!Array.isArray(out) || !out.length) return { error:"В примере требуется выход или массив outbounds." };
      const rows = out.map(o => [o.tag || o.type || "Выход",o.type || "Тип неизвестен",
        ["direct","block","selector","urltest","dns"].includes(o.type) ? "Обрабатывается средствами LerNET" : "Профиль выхода"]);
      if (cfg.dns) rows.push(["DNS",String(cfg.dns.servers?.length ?? 0) + " серверов","Сохранится в профиле"]);
      if (cfg.route) rows.push(["Маршрутизация",String(cfg.route.rules?.length ?? 0) + " правил","Требуется перенос в схему LerNET"]);
      if (cfg.inbounds) rows.push(["Входы",String(cfg.inbounds.length),"LerNET создаёт собственные"]);
      return {rows};
    } catch { return {error:"Не удалось разобрать JSON. Проверьте структуру документа."}; }
  }
  function computed(id, name) {
    if (name === "import") return '<div class="field"><label for="import-text">Ссылка или JSON</label><textarea id="import-text" rows="7" spellcheck="false">' +
      html(state.importText || "") + '</textarea></div><div class="actions">' + btn("sample-import","Вставить учебный JSON") +
      '<label class="minor file">Открыть файл<input type="file" id="import-file" accept=".json,.txt,application/json,text/plain"></label>' +
      btn("parse-import","Разобрать","action") + '</div><p class="meta sub">В приложении также доступен QR-код. Макет принимает файл и текст локально.</p>';
    if (name === "review") {
      const info = imported();
      return info.error ? '<p class="result">' + html(info.error) + '</p>' + btn("sample-review","Разобрать учебный JSON","minor") :
        table(id,[["Объект","Состав","Результат"],...info.rows]) + '<div class="actions">' + btn("add-import","Добавить в учебную библиотеку","action") + '</div>';
    }
    if (name === "config") {
      return table(id,configRows())+'<details class="config-json"><summary>Фрагмент DNS в формате JSON</summary><pre>'+html(JSON.stringify({dns:{servers:state.drafts.dns.map(d=>({type:d.transport,server:d.host,server_port:Number(effectivePort(d))||null}))}},null,2))+'</pre></details>';
    }
    if (name === "targets") return patchBay.markup(selectedRule());
    if(name==="integration")return details([["Поверхность",platform()==="windows"?"Трей LerNET":"Уведомление LerNET"],["Состояние сеанса",document.getElementById("session-state").textContent]]);
    if(name==="proxy")return details([["Адрес слушателя","127.0.0.1:2080"],["Источник","Задаёт реализация локального прокси 1.1.12"]]);
    if (name === "apps" || name==="vpn-apps") {
      const opts = appOptions();
      const global=name==="vpn-apps", excluded=state.drafts.properties["vpn-apps"]?.excluded||[];
      const chosen = global?opts.filter(a=>!excluded.includes(a)):appBlock(false)?.values.map(v=>v.app)||[];
      return (global?'<p class="sub">Отмеченные программы входят в VPN. Снятие отметки создаёт исключение для устройства.</p>':'')+'<div class="field"><label for="apps-query">Имя программы</label><input id="apps-query" type="search"></div><div id="app-items">' +
        opts.map(s=>'<label class="toggle app-option"><input type="checkbox" data-app="' + html(s) + '"' +
          (chosen.includes(s) ? " checked" : "") + '><span>' + html(s) + '</span></label>').join("") + '</div>';
    }
    if (name === "simulate") {
      const f = flows.find(x=>x.id===state.example);
      return '<div class="field"><label for="x-flow">Данные соединения</label>'+hardware.selector("x-flow","Данные соединения",'<select id="x-flow">'+
        flows.map(x=>'<option value="'+x.id+'"'+(f.id===x.id?' selected':'')+'>'+html(x.host||x.ip)+'</option>').join("")+'</select>')+'</div>'+
        details([["Записанное решение · 09:42",targets[f.target] || "Не передано"],["Активная схема · ревизия "+state.activeRev,simulate(state.active,f).label],
          ["Расчёт черновика",issuesForRules() ? "Исправьте условие" : simulate(state.drafts,f).label]]) +
        '<p class="meta">Расчёт использует поля соединения. Предыдущий выбор ядра остаётся исторической записью.</p>';
    }
    if (name === "apply") return details([["Активна",String(state.activeRev)],["Сохранена",String(state.savedRev)],
      ["Черновик",JSON.stringify(state.drafts)===JSON.stringify(state.saved) ? "Совпадает с сохранённой" : "Есть изменения"],["Область применения",ctx.impactLabel()]]) +
        '<p class="result">' + (state.variant==="error" ? "Применение не подтверждено исполнителем. Активная ревизия осталась прежней в этом примере." :
        ctx.impactLabel().includes("новый сеанс") ? "При переподключении потоки через текущий выход могут оборваться. Можно оставить ревизию до следующего подключения." :
        "Горячее применение завершается, когда ядро подтверждает новую ревизию.") + '</p>';
    return "";
  }
  const issuesForRules = () => reviewModel.issues(state.drafts).some(i=>ruleConditions.branches(state.drafts.rules).some(({rule})=>rule.id===i.id));
  function appBlock(edit){
    const {expr,cursor,block}=selection(edit);
    let b=block.kind==="Программа"?block:expr.blocks.find(b=>b.kind==="Программа");
    if(!b && edit){b=ruleConditions.block("Программа");expr.blocks.push(b);cursor.i=expr.blocks.length-1;cursor.j=0;}
    return b;
  }
  function blockStrip(){
    const {expr,cursor}=selection();
    return expr.blocks.map((b,i)=>(i?'<span class="logic-joint">'+(expr.join===ruleConditions.all?'И':'ИЛИ')+'</span>':'')+
      '<button class="logic-chip" data-op="condition-block" data-id="'+i+'" aria-pressed="'+(i===cursor.i)+'"><small>'+html(b.kind)+'</small><b>'+
      html(b.values.map(v=>ruleConditions.summary(b.kind,v)).join(" или "))+'</b></button>').join("");
  }
  function composer(spec){
    if(selectedRule().kind==="default")return block("Остальной трафик","<p>Срабатывает после проверки остальных ветвей.</p>")+links(["targets","simulate"]);
    const {expr,cursor,block:b}=selection(), options=b.values.map((v,j)=>'<button data-op="condition-value" data-id="'+j+'" aria-pressed="'+(j===cursor.j)+'">'+
      html(b.values.length===1?"Значение":String(j+1))+'</button>').join('<span>или</span>');
    const join=spec.fields.find(f=>f.id==="join");
    return '<section class="logic-board"><header><b>Условия правила</b>'+btn("add-block","＋ Блок","board-key")+'</header>'+
      (expr.blocks.length>1?controls("conditions",[join]):'')+'<div class="logic-strip" aria-label="Блоки правила">'+blockStrip()+'</div></section>'+
      '<section class="block condition-module"><h3>Блок '+(cursor.i+1)+' · '+html(b.kind)+'</h3>'+
      '<div class="logic-values">'+options+btn("add-value","＋ Значение","board-key")+'</div>'+
      controls("conditions",spec.fields.filter(f=>f.id!=="join"))+
      '<footer class="condition-actions">'+(b.values.length>1?btn("remove-value","Снять значение","service-key"):"")+
      (expr.blocks.length>1?btn("remove-block","Снять блок","service-key"):"")+'</footer></section>'+links(spec.links);
  }
  function rowsOf(id, spec) {
    if(id==="path"&&state.profileContext && state.profileContext!=="main"){
      const p=ctx.profile();
      return [spec.table[0],...(p?.health?.latency?[["Сервер",p.name,p.health.latency+" мс"]]:[])];
    }
    if (id === "import-review" && imported().rows) return [["Объект","Состав","Результат"],...imported().rows];
    if (id === "config-preview") return configRows();
    return spec.table;
  }
  function primary(id) {
    const s = screenContent[id], meta = designMap.byId[id];
    if(id==="exit-detail" && state.variant!=="ready") {
      const sample={sleeping:["Свободен","Таймер бездействия истёк","Новый запрос запустит выход"],waking:["Запуск","Первый запрос поставлен в очередь","Ожидается готовность выхода"],blocked:["Недоступен","Исполнитель сообщил отказ","При блокировке запрос завершается здесь"],failover:["Идёт проверка резерва","Основной выход не ответил","Ожидается результат резерва"],error:["Ошибка запуска","Процесс завершился до готовности","Событие попытки сохранено"]}[state.variant];
      if(sample)return block(s.title,details([["Состояние",sample[0]],["Причина",sample[1]],["Для запроса",sample[2]]])+links(["events","health","folder-policy"]));
    }
    if(id==="conditions" && state.variant==="incompatible") return block("Импортированная ветвь",details([["Идентификатор",platform()==="android"?"C:\\Apps\\Office.exe":"org.example.office"],["Действует на",platform()==="android"?"Windows":"Android"],["При сохранении","Ветвь сохраняется в исходной схеме"]])+links(["rule-editor","config-preview"]));
    if(id==="conditions")return composer(s);
    if(id==="library" && state.variant==="empty") return block("Библиотека пуста",'<p class="sub">Первый профиль можно добавить из ссылки, файла или архива.</p>'+links(["import","archive"]));
    if(id==="system-events" && state.variant==="denied") return block("Журнал событий недоступен",'<p class="sub">Сборщик получил отказ в доступе. Число событий неизвестно.</p>'+links(["sources","changes"]));
    if(id==="stop" && state.variant==="stopping") return block("Останавливаем сеанс",'<p class="sub">Ожидаем подтверждения освобождения туннеля.</p>');
    if(id==="stop" && state.variant==="stopFailed") return block("Исполнитель не подтвердил остановку",'<p class="sub">Владение туннелем проверяется повторно. Новый сеанс пока не запускается.</p>'+btn("stop-demo","Повторить остановку","action"));
    const items = (s.items || []).filter(item=>id!=="profile-details"||!ctx.readonlyProfile()||item.link!=="profile-edit").map(item=>({...item}));
    if(id==="events" && state.folderOutcome)items.unshift({name:state.folderOutcome.title,value:"Источник VPN",note:state.folderOutcome.detail,link:"folder-policy"});
    if(id==="exits" && ["sleeping","error"].includes(state.variant)){
      items[0].value=state.variant==="sleeping"?"Спит":"Ошибка";items[0].note=state.variant==="sleeping"?"Ждёт первого запроса":"Последний запуск не подтверждён";
    }
    if (id === "templates") for (const n of state.templateNames) items.push({name:n,value:"Черновик",note:"Учебная копия",link:"graph"});
    let body = s.computed ? computed(id,s.computed) : "";
    if (s.fields) body += controls(id,s.fields);
    if(items.length)body+='<div class="jack-panel">'+items.map(listItem).join("")+'</div>';
    if (s.table) body += '<div class="tools"><input type="search" id="x-table-query" aria-label="Найти в таблице" placeholder="Найти в таблице" value="' +
      html(state.tableQueries[id] || "") + '"></div><div id="advance-table">' + table(id,rowsOf(id,s),state.tableQueries[id]) + '</div>';
    if (!s.fields && !s.items && !s.table && !s.computed && facts(s)) body += details(facts(s));
    if (s.action) body += '<div class="actions action-row">' + (id==="permission" && state.permission ? '<span role="status">Разрешение получено в учебном примере</span>' : btn(s.action[0],s.action[1],"action")) + '</div>';
    if (id==="update-progress" && state.updateStep) body += '<p class="result">Учебный этап ' + state.updateStep + ' из 3</p>';
    if (id==="archive" && state.archiveReview) body += '<p class="result">Предпросмотр архива · 2 профиля, одна папка, 3 правила. Сеанс использует прежнюю ревизию.</p>';
    const descendants = designMap.screens.filter(x=>x.parent===id).map(x=>x.id);
    let availableLinks = [...(s.links || []),...descendants].filter(x=>!items.some(i=>i.link===x));
    if(id==="runtime"){
      const owner=read(id,s.fields[0]);
      const context={"Обычный VPN":["Трафик устройства проходит через выбранный источник. Подключение запускается с пульта VPN.","protection"],
        "Локальный прокси":["Прокси используют только программы, настроенные на его адрес.","proxy"],
        "Экспертная схема":["Решение для каждого соединения определяют ветви схемы.","expert"]}[owner];
      body+='<p class="runtime-hint">'+html(context[0])+'</p>';
      availableLinks=[context[1]];
    }
    const title=["profile-details","profile-edit"].includes(id)?ctx.profile()?.name||s.title:s.title;
    const panel=id==="profile-details"?'<section class="block profile-faceplate"><header class="profile-nameplate">'+libraryGlyphs.config+
      '<h3>'+html(title)+'</h3></header>'+body+'</section>':block(title,body);
    if(id==="profile-details"&&ctx.readonlyProfile())availableLinks=availableLinks.filter(x=>x!=="profile-edit");
    return panel+links(availableLinks)+(meta.parent?'<div class="compact-context">'+btn("view-context","Сведения об экране","minor")+'</div>':"");
  }
  function side(id) {
    const s = screenContent[id], meta = designMap.byId[id], rows = rowsOf(id,s);
    let part = "";
    if(id==="profile-details"){
      const id="profile-edit", fields=screenContent[id].fields;
      part=block("Сервер профиля",details(["server","port","transport"].map(key=>{
        const field=fields.find(item=>item.id===key);
        return [field.label,read(id,field)];
      })));
    } else if (rows && state.extraRow != null && rows[state.extraRow+1]) {
      part = block("Выбранная строка",details(rows[0].map((h,i)=>[h,rows[state.extraRow+1][i]])));
    } else if(id==="library" && state.variant==="empty") part=links(["import","archive"]);
    else if(id==="system-events" && state.variant==="denied") part=links(["sources"]);
    else if (facts(s)) part = block(s.fields || s.computed || s.items ? "Основание и действие" : "Источник", s.fields || s.computed || s.items ?
      details(facts(s)) : '<p class="sub">Данные учебного примера на ' + html(platform()==="windows"?"Windows":"Android") + '.</p>');
    else if (s.table) part = block("Записи снимка",details([["Время","09:42:18"],["Строк",String(s.table.length-1)],["Источник",s.title]]));
    else if (s.fields) part = block("Значения черновика",'<div id="x-preview"></div>');
    else if (s.items) part = block("В этом списке",'<p>Выберите строку, чтобы открыть свойства объекта.</p>');
    else part = block("Сведения",'<p>' + html(meta.purpose) + '</p>');
    return ctx.inspectorHeading(meta.title,meta.type) + part;
  }
  function refreshFields() {
    const id = state.extra, spec = screenContent[id]; if (!spec?.fields) return;
    const visibleFields = spec.fields.filter(f=>visible(id,f));
    for (const f of visibleFields) {
      const input = document.getElementById("x-"+f.id), error = document.getElementById("x-"+f.id+"-error");
      if(input && error){
        if(f.type==="number"){
          const [min,max]=bounds(id,f);
          input.min=min;input.max=max;hardware.sync(input);
        }
        const message=problem(id,f);
        error.textContent=message;
        input.setAttribute("aria-invalid",String(!!message));
      }
    }
    const preview = document.getElementById("x-preview");
    if(id==="conditions"){
      const strip=document.querySelector(".logic-strip");
      if(strip){
        const {expr,cursor}=selection();
        const chip=strip.querySelector('[aria-pressed="true"] b'), b=expr.blocks[cursor.i];
        chip.textContent=b.values.map(v=>ruleConditions.summary(b.kind,v)).join(" или ");
        const bounds=strip.getBoundingClientRect(),card=chip.parentElement.getBoundingClientRect();
        if(card.left<bounds.left||card.right>bounds.right)strip.scrollLeft+=card.left-bounds.left-3;
        if(card.top<bounds.top||card.bottom>bounds.bottom)strip.scrollTop+=card.top-bounds.top-3;
      }
      if(preview)preview.innerHTML=details([["Выражение",reviewModel.ruleDescription(selectedRule())],["Расчёт на примере",issuesForRules()?"Исправьте условие":simulate(state.drafts,flows.find(f=>f.id===state.example)).label]]);
      return;
    }
    if (preview) preview.innerHTML = details(visibleFields.map(f=>[f.label,f.type==="password" ? "Скрыто" : f.type==="checkbox" ? (read(id,f)?"Вкл.":"Выкл.") : String(read(id,f))]));
  }
  function handleInput(el, kind) {
    if (el.id==="import-text") {
      state.importText=el.value;
      const review=document.getElementById("first-review");
      if(review)review.disabled=!el.value.trim();
      return true;
    }
    if (kind==="change" && el.id==="import-file") {
      const file=el.files?.[0]; if (!file) return true;
      if(file.size>1024*1024){notice("Макет открывает текстовые файлы до 1 МБ");return true;}
      file.text().then(value=>{state.importText=value;show("import-review");}).catch(()=>notice("Файл не удалось прочитать"));return true;
    }
    if (!state.extra) return false;
    if (el.id==="apps-query") { document.querySelectorAll(".app-option").forEach(l=>{l.hidden=!l.textContent.toLowerCase().includes(el.value.toLowerCase());});return true; }
    if (el.id==="x-table-query") { state.tableQueries[state.extra]=el.value; document.getElementById("advance-table").innerHTML=table(state.extra,rowsOf(state.extra,screenContent[state.extra]),el.value);return true; }
    if (kind==="change" && el.id==="x-flow") {state.example=el.value;render();return true;}
    if (kind==="change" && el.dataset.app) {
      if(state.extra==="vpn-apps"){
        const key="vpn-apps",excluded=new Set(values()[key]?.excluded||[]);
        if(el.checked)excluded.delete(el.dataset.app);else excluded.add(el.dataset.app);
        if(excluded.size)values()[key]={excluded:[...excluded]};else delete values()[key];
        changes();return true;
      }
      const b=appBlock(true);
      b.values=b.values.filter(v=>v.app && v.app!==el.dataset.app);
      if(el.checked)b.values.push({...ruleConditions.value("Программа"),app:el.dataset.app});
      if(!b.values.length)b.values.push(ruleConditions.value("Программа"));
      changes();return true;
    }
    const field=screenContent[state.extra]?.fields?.find(f=>f.id===el.dataset.property);
    if(!field) return false;
    if(el.id==="x-ip" && kind==="input" && el.value.includes("/")) {
      const parts=el.value.trim().split("/");
      if(parts.length===2 && reviewModel.ipNumber(parts[0]) && /^\d+$/.test(parts[1])){
        write("conditions",field,parts[0]);
        write("conditions",screenContent.conditions.fields.find(f=>f.id==="prefix"),parts[1]);
        render();document.getElementById("x-prefix")?.focus({preventScroll:true});return true;
      }
    }
    const discrete=field.type==="select" || field.type==="checkbox";
    if(kind!==(discrete?"change":"input"))return true;
    const recompose=field.type==="select" || field.type==="checkbox" && screenContent[state.extra].fields.some(item=>item.when?.[0]===field.id);
    const position=recompose?switchPosition(el):null;
    write(state.extra,field,field.type==="checkbox" ? el.checked : el.value);
    if(state.extra==="appearance") {
      const p=screenContent.appearance.fields;
      document.documentElement.dataset.motion=read("appearance",p[0])==="Сократить"?"reduce":"system";
      document.documentElement.dataset.size=read("appearance",p[1])==="Увеличенный"?"large":"regular";
    }
    if(recompose){render();restoreControl(el.id,position);}
    else {refreshFields();changes();}
    return true;
  }
  function action(op,id) {
    switch(op) {
      case "condition-block": case "condition-value": case "add-block": case "add-value": case "remove-block": case "remove-value": {
        const viewing=op==="condition-block"||op==="condition-value";
        const {expr,cursor,block:b}=selection(!viewing);
        if(op==="condition-block"){cursor.i=Number(id);cursor.j=0;}
        if(op==="condition-value")cursor.j=Number(id);
        if(op==="add-block"){expr.blocks.push(ruleConditions.block("IP-сеть"));cursor.i=expr.blocks.length-1;cursor.j=0;}
        if(op==="remove-block"&&expr.blocks.length>1){expr.blocks.splice(cursor.i,1);cursor.j=0;}
        if(op==="add-value"){b.values.push(ruleConditions.value(b.kind));cursor.j=b.values.length-1;}
        if(op==="remove-value"&&b.values.length>1)b.values.splice(cursor.j,1);
        render();
        const selected=document.querySelector(op.includes("value")?'.logic-values [aria-pressed="true"]':'.logic-strip [aria-pressed="true"]');
        selected?.focus({preventScroll:true});selected?.scrollIntoView({block:"nearest",inline:"nearest"});
        return true;
      }
      case "reveal-password": {const input=document.getElementById(id);if(input){input.type=input.type==="password"?"text":"password";const b=document.querySelector('[data-op="reveal-password"][data-id="'+id+'"]');b.textContent=input.type==="text"?"Скрыть пароль":"Показать пароль";}return true;}
      case "table-row": ctx.openDetail(Number(id));return true;
      case "view-context": ctx.openDetail(state.extraRow);return true;
      case "sample-import": state.importText=importExample;render();return true;
      case "sample-review": state.importText=importExample;render();return true;
      case "parse-import": show("import-review");return true;
      case "add-import": {const info=imported();if(info.error){notice(info.error);return true;}ctx.addImport(info.rows[0][1]);return true;}
      case "set-target": {
        const rule=selectedRule();
        if(rule && Object.hasOwn(targets,id) && rule.target!==id){
          rule.target=id;render();
          document.querySelector('.patch-jack[aria-pressed="true"]')?.focus({preventScroll:true});
        }
        return true;
      }
      case "copy-template": {const n=read("templates",screenContent.templates.fields[0]);if(!n.trim()){notice("Введите название");return true;}state.templateNames.push(n);render();notice("Копия создана в примере");return true;}
      case "archive-demo": state.archiveReview=true;render();return true;
      case "grant": ctx.grant();return true;
      case "stop-demo": ctx.stop();return true;
      case "update-demo": state.updateStep=state.updateStep%3+1;render();return true;
      case "export-demo": {
        const fields=screenContent.export.fields, data={source:"Учебный снимок LerNET",time:"09:42:18"};
        if(read("export",fields[0]))data.findings=reviewModel.evidence.map(e=>({finding:e.title,source:e.source,time:e.time}));
        if(read("export",fields[1]))data.routes=screenContent["system-routes"].table.slice(1);
        if(read("export",fields[2]))data.flows=flows.map(f=>({time:f.time,destination:f.host||f.ip,revision:f.revision,rule:f.rule}));
        const url=URL.createObjectURL(new Blob([JSON.stringify(data,null,2)],{type:"application/json"}));
        const a=document.createElement("a");a.href=url;a.download="LerNET-учебный-отчёт.json";a.click();setTimeout(()=>URL.revokeObjectURL(url),2000);notice("Учебный отчёт подготовлен");return true;
      }
      default:return false;
    }
  }
  return {primary,side,links,refreshFields,handleInput,action,invalid,importExample};
}
