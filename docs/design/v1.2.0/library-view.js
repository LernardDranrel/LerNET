const libraryGlyphs = {
  folder: '<span class="library-glyph folder-glyph" aria-hidden="true"><i></i></span>',
  subscription: '<span class="library-glyph globe-glyph" aria-hidden="true"><i></i></span>',
  config: '<span class="library-glyph config-glyph" aria-hidden="true"><i></i></span>',
  unfiled: '<span class="library-glyph tray-glyph" aria-hidden="true"><i></i></span>',
};

const folderStrategies = {stable:"Стабильность",latency:"Задержка при выборе",order:"Порядок в папке"};
const defaultFolderPolicy = {strategy:"stable",recover:"switch",region:"prefer",unavailable:"block"};

function cassetteMeter(html, caption, value, tone="idle") {
  return '<span class="cassette-meter" data-tone="'+tone+'"><small>'+html(caption)+'</small><b>'+html(value)+'</b></span>';
}

function selectFolderMember(members, policy, {country=null, excluded=[]}={}) {
  let candidates=members.filter(item=>item.health?.latency>0 && !excluded.includes(item.id));
  if(excluded.length && policy.recover==="retry")return null;
  if(excluded.length && policy.region==="only" && !country)return null;
  if(country && policy.region!=="any"){
    const sameCountry=candidates.filter(item=>item.health.country===country);
    if(sameCountry.length || policy.region==="only")candidates=sameCountry;
  }
  if(policy.strategy==="stable")candidates.sort((a,b)=>b.health.success-a.health.success);
  if(policy.strategy==="latency")candidates.sort((a,b)=>a.health.latency-b.health.latency);
  return candidates[0]||null;
}

function createLibraryView({state, html, btn, block, pick, hardware, springPair, show, render, notice, choose, useFor}) {
  const screens = new Set(["library","folder","profile-actions","profile-name","profile-delete","folder-form","folder-move","folder-delete","folder-policy"]);
  const initial = {
    folders:[
      {id:"work",name:"Работа",open:true,policy:{...defaultFolderPolicy}},
      {id:"personal",name:"Личное",open:true},
      {id:"team",name:"Подписка команды",open:false,readonly:true}
    ],
    profiles:[
      {id:"main",name:"Рабочий VPN",group:"work",detail:"VLESS · TLS",health:{country:"Германия",latency:24,success:20}},
      {id:"reserve",name:"Рабочий резерв",group:"work",detail:"VLESS · TLS",health:{country:"Германия",latency:46,success:19}},
      {id:"home",name:"Домашний VPN",group:"personal",detail:"WireGuard",health:{country:"Финляндия",latency:35,success:18}},
      {id:"team-a",name:"Команда · основной",group:"team",detail:"VLESS · TLS"},
      {id:"team-b",name:"Команда · резерв",group:"team",detail:"VLESS · TLS"},
      {id:"travel",name:"Дорожный VPN",group:null,detail:"VLESS · XHTTP"}
    ]
  };
  let list = reviewModel.copy(initial);
  let folderId="work", profileId="reserve", query="", undo=null, moveTo="personal", onlyUsed=false, policyDraft=null;
  const folder = id => list.folders.find(row=>row.id===id);
  const profile = id => list.profiles.find(row=>row.id===id);
  const count = id => list.profiles.filter(item=>item.group===id).length;
  const members=id=>list.profiles.filter(item=>item.group===id);
  const policy=id=>folder(id)?.policy||defaultFolderPolicy;
  const chooseMember=(id,context)=>selectFolderMember(members(id),policy(id),context);
  const clear=()=>{list={profiles:[],folders:[]};folderId=null;profileId=null;};
  function addImported(detail){
    const group=folder(state.importGroup);
    const item={id:"import-"+Date.now(),name:"Импортированный конфиг",group:group?.readonly?null:group?.id??null,detail};
    list.profiles.push(item);
    profileId=item.id;
    if(group)group.open=true;
    return item;
  }
  function fillFolderExample(){
    if(profile("regional"))return;
    list.profiles.push({id:"regional",name:"Рабочий · Нидерланды",group:"work",detail:"VLESS · TLS",
      health:{country:"Нидерланды",latency:18,success:17}});
  }
  function strictCountryExample(){
    folder("work").policy={...policy("work"),region:"only"};
  }
  const matches = text => text.toLowerCase().includes(query.trim().toLowerCase());
  const folderLabel = id => folder(id)?.name || "Без папки";
  const numberGrammar = new Intl.PluralRules("ru");
  const configCount = number => number+" "+({one:"конфиг",few:"конфига",many:"конфигов",other:"конфига"})[numberGrammar.select(number)];
  const libraryIcon = (kind,key) => '<span class="library-handle"'+(key?' data-library-grip="'+html(key)+'" title="Перетащите за значок"':'')+'>'+libraryGlyphs[kind]+'</span>';
  function profileRow(item, inRail) {
    const key="profile/"+item.id;
    const expert=inRail && state.mode==="expert";
    const usage=expert?useFor(item):null;
    const status=usage ? usage.label : inRail && item.id===state.vpnConfig ?
      (state.vpnSource?.kind==="folder"&&state.owner==="vpn"?"Выход папки":state.owner==="vpn"?"Выбран для VPN":"Следующее подключение") : "";
    const highlight=inRail && (expert?state.contextConfig===item.id : state.vpnConfig===item.id);
    const active=inRail && (usage ? usage.active : item.id===state.vpnConfig && state.owner==="vpn" && state.phase==="ready");
    const action=inRail?"shelf-profile":"open-profile";
    return '<div class="profile-row" data-library-drop="'+key+'" data-label="'+html(item.name)+'" data-highlight="'+highlight+'" data-current-exit="'+active+'">'+
      '<button type="button" class="name" data-op="'+action+'" data-id="'+item.id+'" title="'+html(item.name)+'">'+
      libraryIcon("config",folder(item.group)?.readonly?null:key)+'<span class="row-copy"><b>'+html(item.name)+'</b><small>'+html(item.detail)+(item.health?.latency?' <span class="shelf-reading" title="Последний замер до сервера">'+html(item.health.latency)+' мс</span>':'')+'</small>'+
      (status?'<small class="profile-status">'+html(status)+'</small>':"")+'</span></button>'+
      '<button class="row-menu" data-op="profile-menu" data-id="'+item.id+'" aria-label="Действия с конфигом '+html(item.name)+'">⋯</button></div>';
  }
  function visibleProfiles(inRail){
    const scope=inRail && state.mode==="expert" && onlyUsed;
    return list.profiles.filter(item=>!scope || useFor(item).rules.length);
  }
  function rows(only, inRail=false) {
    const visible=visibleProfiles(inRail);
    const filtered=inRail && state.mode==="expert" && onlyUsed;
    const current = only ? list.folders.filter(item=>item.id===only) : list.folders;
    const groups = current.flatMap(item=>{
      const profiles = visible.filter(p=>p.group===item.id && (matches(p.name)||matches(item.name)));
      if((filtered && !profiles.length) || (query && !profiles.length && !matches(item.name)))return [];
      const expanded=only || item.open || query || filtered;
      const key="folder/"+item.id;
      const selected=state.mode==="vpn"&&state.vpnSource?.kind==="folder"&&state.vpnSource.id===item.id;
      const selecting=inRail&&state.mode==="vpn"&&state.vpnPick&&count(item.id)>0;
      const label=selecting?"Выбрать папку "+item.name:"Настройки папки "+item.name;
      return ['<div class="folder-row" data-library-drop="'+key+'" data-label="'+html(item.name)+'" data-highlight="'+selected+'">'+
        '<button type="button" class="name" data-op="folder-toggle" data-id="'+item.id+
        '" title="'+html(item.name)+'" aria-expanded="'+Boolean(expanded)+'">'+libraryIcon(item.readonly?"subscription":"folder",key)+
        '<span class="row-copy"><b>'+html(item.name)+'</b><small>'+(selected?"Источник VPN · ":item.readonly?"Подписка · ":"")+configCount(count(item.id))+
        '</small></span><i class="folder-chevron" aria-hidden="true"></i></button>'+
        '<button class="row-menu'+(selecting?' choose-folder':'')+'" data-op="'+(selecting?"shelf-folder":"folder-open")+'" data-id="'+item.id+'" aria-label="'+html(label)+'" title="'+html(label)+'">'+(selecting?"→":"⋯")+'</button></div>'+
        (expanded?profiles.map(item=>profileRow(item,inRail)).join(""):"")];
    });
    if(!only) {
      const unfiled=visible.filter(p=>p.group==null&&matches(p.name));
      if(unfiled.length || (!query && !filtered && (!inRail || list.folders.length))){
        groups.push('<div class="folder-row" data-library-drop="folder/root"><span class="name">'+
          libraryIcon("unfiled")+'<b>Без папки</b></span></div>');
        groups.push(...unfiled.map(item=>profileRow(item,inRail)));
      }
    }
    return groups.join("");
  }
  function shelfRows(){
    const body=document.getElementById("shelf-body");
    const top=body.scrollTop;
    const empty=!list.profiles.length&&!list.folders.length;
    const result=empty?"":rows(null,true);
    body.innerHTML=result?'<div class="folder-list">'+result+'</div>':
      '<p class="meta pad">'+(empty?"Здесь появятся папки и конфиги.":"Совпадений нет.")+'</p>';
    body.scrollTop=top;
    const visible=empty?0:visibleProfiles(true).filter(item=>matches(item.name)||matches(folderLabel(item.group))).length;
    const total=empty?0:list.profiles.length;
    document.getElementById("shelf-count").textContent=state.vpnPick&&state.mode==="vpn"?"Выберите конфиг или папку":visible===total?configCount(total):visible+" из "+total;
  }
  function renderShelf(){
    const tools=document.getElementById("library-tools");
    if(tools.dataset.mode!==state.mode){
      tools.dataset.mode=state.mode;
      tools.innerHTML='<div class="library-heading"><h2>Конфиги</h2>'+
        '<button class="mini" type="button" aria-label="Добавить конфиг" title="Добавить конфиг" data-op="screen" data-id="import">+</button>'+
        '<button class="mini" type="button" aria-label="Управление библиотекой" title="Управление библиотекой" data-op="screen" data-id="library">⋯</button>'+
        '<button class="mini close-library" type="button" aria-label="Закрыть библиотеку" data-op="close-pane">×</button></div>'+
        '<input type="search" id="shelf-search" aria-label="Поиск конфигов и папок" placeholder="Поиск по библиотеке">'+
        '<div class="library-meta">'+(state.mode==="expert"?'<div class="library-filter" role="group" aria-label="Участие в схеме">'+
        '<button type="button" data-op="shelf-filter" data-id="all">Все</button>'+
        '<button type="button" data-op="shelf-filter" data-id="used">В схеме</button></div>':"")+
        '<small id="shelf-count" aria-live="polite"></small></div>';
    }
    const search=document.getElementById("shelf-search");
    search.hidden=!list.profiles.length&&!list.folders.length;
    tools.querySelectorAll('.mini:not(.close-library)').forEach(key=>key.hidden=search.hidden);
    if(search.value!==query)search.value=query;
    tools.querySelectorAll("[data-op='shelf-filter']").forEach(key=>
      key.setAttribute("aria-pressed",String((key.dataset.id==="used")===onlyUsed)));
    shelfRows();
  }
  function populate(){
    if(list.profiles.length>=300)return;
    for(let i=1;i<=12;i++){
      const group="lab-"+i;
      list.folders.push({id:group,name:"Стенд "+String(i).padStart(2,"0"),open:false});
      for(let j=1;j<=30;j++){
        const key=String((i-1)*30+j).padStart(3,"0");
        list.profiles.push({id:"lab-profile-"+key,name:"Лаборатория "+key,group,detail:"VLESS · TLS"});
      }
    }
  }
  function toolbar(isLibrary) {
    const editable=!folder(folderId)?.readonly;
    return '<div class="control-set">'+
      (isLibrary?btn("library-import","Добавить конфиг","action")+btn("folder-new","Новая папка"):
        (editable?btn("library-import","Добавить в папку","action","folder"):"")+
        (state.mode==="vpn"&&count(folderId)?btn("shelf-folder","Выбрать для VPN","minor",folderId):""))+
      (undo?btn("undo-library","Отменить перемещение"):"")+'</div>';
  }
  function policyView(group){
    const saved=policy(group.id), draft=policyDraft||saved;
    const result=selectFolderMember(members(group.id),draft);
    const retry=draft.recover==="retry";
    const reserve=result&&!retry?selectFolderMember(members(group.id),draft,{country:result.health.country,excluded:[result.id]}):null;
    const outcome=retry?"Повтор текущего выхода":reserve?.name||"Нет подтверждённого резерва";
    const facts=item=>item.health.country+" · "+item.health.latency+" мс · "+item.health.success+" из 20 проверок";
    return '<div class="folder-policy-heading">'+libraryGlyphs.folder+'<div><h2>'+html(group.name)+'</h2><small>'+configCount(count(group.id))+'</small></div></div>'+
      '<div class="policy-fields">'+pick("folder-strategy","Первый выбор",folderStrategies,draft.strategy)+
      pick("folder-recover","После подтверждённого сбоя",{switch:"Проверить резерв",retry:"Повторять текущий"},draft.recover)+
      pick("folder-region","Страна при переходе",{any:"Любая",prefer:"Сначала та же страна",only:"Только та же страна"},draft.region,retry)+
      (state.mode==="expert"?pick("folder-unavailable","Запрос без доступного выхода",{block:"Завершить отказом",wait:"Ожидать в пределах лимита"},draft.unavailable):"")+'</div>'+
      '<div class="policy-preview"><section><small>Первое подключение</small><b>'+html(result?.name||"Нужна проверка кандидатов")+'</b><small>'+html(result?facts(result):"По доступным измерениям выбора нет")+'</small></section>'+
      '<section><small>Если первый выход перестанет отвечать</small><b>'+html(outcome)+'</b><small>'+html(reserve?facts(reserve):retry?"Политика оставляет выбранный выход":"По текущей политике и измерениям")+'</small></section></div>'+
      '<div class="control-set">'+btn("back","Назад")+'<button type="button" class="action" data-op="folder-policy-save"'+(!policyDraft?" disabled":"")+'>Сохранить политику</button></div>';
  }
  function view(id) {
    if(id==="library" && state.variant==="empty")return block("Конфигов пока нет",toolbar(true));
    if(id==="library" || id==="folder") {
      const isLibrary = id==="library";
      const search = isLibrary?'<div class="tools"><input type="search" id="library-search" aria-label="Поиск конфигов и папок" placeholder="Поиск конфигов и папок" value="'+html(query)+'"></div>':"";
      const only=isLibrary?null:folderId;
      const group=folder(only);
      const settings=group?'<button class="object-link" data-op="folder-policy" data-id="'+group.id+'"><span><b>Политика папки</b><small>'+
        html(folderStrategies[policy(group.id).strategy])+'</small></span></button>'+(!group.readonly?
        '<details class="context-actions"><summary>Действия с папкой</summary><div class="related">'+btn("folder-edit","Переименовать","object-link")+
        btn("folder-remove","Удалить папку","object-link")+'</div></details>':""):"";
      return toolbar(isLibrary)+search+'<div class="folder-list" id="library-rows">'+rows(only)+'</div>'+settings;
    }
    const current=profile(profileId)||list.profiles[0]||initial.profiles[0], group=folder(folderId)||initial.folders[0];
    if(id==="folder-policy")return policyView(group);
    if(id==="profile-actions"){
      const readonly=Boolean(folder(current.group)?.readonly);
      const tag='<small>КОНФИГ</small><strong>'+html(current.name)+'</strong><span>'+html(current.detail)+'</span>';
      const label=readonly?'<div class="paper-label bench-label">'+tag+'</div>':
        '<button class="paper-label bench-label" data-op="screen" data-id="profile-name" aria-label="Переименовать конфиг">'+tag+'<i aria-hidden="true">✎</i></button>';
      const location=libraryGlyphs.folder+'<span>'+html(folderLabel(current.group))+'</span>';
      return '<section class="service-bench"><div class="bench-well"><div class="bench-cartridge">'+label+
        '<span class="reel-window" data-running="'+(state.owner==="vpn" && state.phase==="ready" && state.vpnConfig===current.id)+'"><i class="cassette-reel" aria-hidden="true"></i></span>'+
        (readonly?'<span class="bench-location">'+location+'</span>':'<button data-op="profile-transfer" class="bench-location" aria-label="Переместить в папку">'+location+'<i aria-hidden="true">›</i></button>')+
        '</div></div><div class="bench-tools"><button class="probe-key" data-op="profile-check">'+cassetteMeter(html,"Последний замер",current.health?.latency?current.health.latency+" мс":"Нет замера")+
        '<span><i aria-hidden="true"></i>Проверить связь</span></button>'+
        '<div class="bench-ports">'+(readonly?'':btn("screen","Изменить конфиг","bench-port","profile-edit"))+btn("screen","Правила","bench-port","routes")+
        btn("screen","Свойства","bench-port","profile-details")+'</div></div>'+
        '<footer class="bench-service">'+btn("profile-copy","Создать копию","service-key")+
        (readonly?'<small>Кассета подписки</small>':btn("screen","Удалить","service-key eject-key","profile-delete"))+'</footer></section>';
    }
    if(id==="profile-name"){
      const name=state.variant==="error"?"":current.name;
      return '<div class="field"><label for="profile-name">Название</label><input id="profile-name" value="'+html(name)+
        '" maxlength="64" autocomplete="off" aria-describedby="profile-name-error"><small id="profile-name-error" class="error-text"></small></div>'+
        springPair("profile-save-name","Сохранить");
    }
    if(id==="profile-delete")return block(current.name,
      '<p class="sub">Конфиг будет удалён из библиотеки. В схеме проверьте правила, которые на него ссылаются.</p>'+
      '<div class="control-set">'+btn("back","Отмена")+btn("profile-confirm-delete","Удалить конфиг","action")+'</div>');
    if(id==="folder-form") {
      const name = state.variant==="new"?"":state.variant==="error"?"Личное":group.name;
      return '<div class="field"><label for="folder-name">Название</label><input id="folder-name" value="'+html(name)+
        '" maxlength="64" autocomplete="off" aria-describedby="folder-name-error"><small id="folder-name-error" class="error-text"></small></div>'+
        springPair("folder-save",state.variant==="new"?"Создать папку":"Сохранить");
    }
    if(id==="folder-delete")return block(group.name,'<p class="sub">'+count(group.id)+
      ' конфига будут перенесены в «Без папки».</p><div class="control-set">'+btn("back","Отмена")+btn("folder-confirm-delete","Удалить папку","action")+'</div>');
    const shown=state.variant==="readonly"?"team":moveTo;
    const targets=[{id:"root",name:"Без папки"},...list.folders];
    return block(current.name,'<p class="meta">Из папки «'+html(folderLabel(current.group))+'»</p>'+
      '<div class="field"><label for="folder-destination">Место назначения</label>'+hardware.selector("folder-destination","Место назначения",'<select id="folder-destination">'+targets.map(item=>
        '<option value="'+item.id+'"'+(item.id===shown?" selected":"")+'>'+html(item.name+(item.readonly?" · подписка":""))+'</option>').join("")+'</select>')+
      '<small id="folder-move-status" class="error-text"></small></div>'+springPair("folder-confirm-move","Переместить"));
  }
  function refresh() {
    const name=document.getElementById("folder-name");
    if(name) {
      const value=name.value.trim(), own=state.variant==="new"?null:folderId;
      const taken=list.folders.some(item=>item.id!==own&&item.name.toLowerCase()===value.toLowerCase());
      name.setAttribute("aria-invalid",String(taken));
      document.getElementById("folder-name-error").textContent=taken?"Папка с таким названием уже есть.":"";
      document.querySelector('[data-op="folder-save"]').disabled=!value||taken;
    }
    const configName=document.getElementById("profile-name");
    if(configName){
      const empty=!configName.value.trim();
      configName.setAttribute("aria-invalid",String(empty));
      document.getElementById("profile-name-error").textContent=empty?"Введите название конфига.":"";
      document.querySelector('[data-op="profile-save-name"]').disabled=empty;
    }
    const destination=document.getElementById("folder-destination");
    if(destination){
      moveTo=destination.value;
      const readonly=Boolean(folder(moveTo)?.readonly);
      document.getElementById("folder-move-status").textContent=readonly?"Папка управляется подпиской. Выбери другое место.":"Конфиг будет добавлен в конец списка.";
      document.querySelector('[data-op="folder-confirm-move"]').disabled=readonly;
    }
  }
  function canDrop(source, target) {
    if(!source || !target || source===target)return false;
    const [kind, id]=source.split("/"), [targetKind, targetId]=target.split("/");
    if(kind==="folder")return targetKind==="folder" && Boolean(folder(targetId));
    const item=profile(id), destination=targetKind==="folder" ? folder(targetId) : folder(profile(targetId)?.group);
    const exists=targetKind==="profile"?Boolean(profile(targetId)):targetKind==="folder"&&(targetId==="root"||Boolean(destination));
    return Boolean(exists && item && !folder(item.group)?.readonly && !destination?.readonly);
  }
  function move(source, target, returning=false, after=false) {
    if(!canDrop(source,target))return;
    const [kind,id]=source.split("/"), [targetKind,targetId]=target.split("/");
    undo=reviewModel.copy(list);
    if(kind==="folder"){
      const [moved]=list.folders.splice(list.folders.findIndex(item=>item.id===id),1);
      const to=list.folders.findIndex(item=>item.id===targetId)+(after?1:0);
      list.folders.splice(to,0,moved);
    }else{
      const targetItem=targetKind==="profile"?profile(targetId):null;
      const toGroup=targetItem?.group??(targetKind==="folder"&&targetId!=="root"?targetId:null);
      const [moved]=list.profiles.splice(list.profiles.findIndex(item=>item.id===id),1);
      moved.group=toGroup;
      const to=targetItem?list.profiles.indexOf(targetItem)+(after?1:0):list.profiles.length;
      list.profiles.splice(to,0,moved);
      if(folder(toGroup))folder(toGroup).open=true;
    }
    if(returning)show("library");else render();
    notice("Перемещение сохранено");
  }
  function input(el) {
    if(["library-search","shelf-search"].includes(el.id)){
      if(query===el.value)return true;
      query=el.value;
      const expanded=document.getElementById("library-rows");
      if(expanded && state.screenId==="library")expanded.innerHTML=rows(null);
      const other=document.getElementById(el.id==="shelf-search"?"library-search":"shelf-search");
      if(other && other.value!==query)other.value=query;
      shelfRows();
      return true;
    }
    const policyField={"folder-strategy":"strategy","folder-recover":"recover","folder-region":"region","folder-unavailable":"unavailable"}[el.id];
    if(policyField){
      policyDraft={...policy(folderId),...policyDraft,[policyField]:el.value};
      render();document.getElementById(el.id)?.focus({preventScroll:true});return true;
    }
    if(["profile-name","folder-name","folder-destination"].includes(el.id)){refresh();return true;}
    return false;
  }
  function action(op,id) {
    switch(op){
      case "folder-toggle": folder(id).open=!folder(id).open;render();return true;
      case "folder-open": folderId=id;query="";show("folder");return true;
      case "folder-policy": folderId=id;policyDraft=null;show("folder-policy");return true;
      case "folder-policy-save":
        if(folder(folderId)&&policyDraft){folder(folderId).policy=policyDraft;policyDraft=null;render();notice("Политика папки сохранена");}
        return true;
      case "library-import": state.importGroup=id==="folder"?folderId:null;show("import");return true;
      case "shelf-folder": choose(id,"folder");return true;
      case "folder-new": show("folder-form","new");return true;
      case "folder-edit": show("folder-form");return true;
      case "folder-remove": show("folder-delete");return true;
      case "folder-save": {
        const name=document.getElementById("folder-name").value.trim();
        if(state.variant==="new"){
          folderId="local-"+Date.now();list.folders.push({id:folderId,name,open:true});
          show("folder");notice("Папка создана");return true;
        }else folder(folderId).name=name;
        show("library");notice("Название сохранено");return true;
      }
      case "folder-confirm-delete":
        list.profiles.filter(item=>item.group===folderId).forEach(item=>{item.group=null;});
        list.folders=list.folders.filter(item=>item.id!==folderId);folderId=list.folders[0]?.id;show("library");return true;
      case "open-profile": profileId=id;state.profileContext=id;show("profile-details");return true;
      case "shelf-profile": choose(id);return true;
      case "shelf-filter": onlyUsed=id==="used";renderShelf();return true;
      case "profile-menu": profileId=id;state.profileContext=id;show("profile-actions");return true;
      case "profile-check": show("path");return true;
      case "profile-transfer": show("folder-move");return true;
      case "profile-copy": {
        const source=profile(profileId);
        if(source){
          const group=folder(source.group)?.readonly?null:source.group;
          list.profiles.push({...source,id:"copy-"+Date.now(),name:source.name+" · копия",group});
          show("library");notice("Копия добавлена");
        }
        return true;
      }
      case "profile-save-name": {
        const source=profile(profileId);
        if(source)source.name=document.getElementById("profile-name").value.trim();
        show("library");return true;
      }
      case "profile-confirm-delete":
        list.profiles=list.profiles.filter(item=>item.id!==profileId);
        profileId=list.profiles[0]?.id;show("library");return true;
      case "folder-confirm-move": move("profile/"+profileId,"folder/"+moveTo,true);return true;
      case "undo-library": list=undo;undo=null;render();notice("Расположение восстановлено");return true;
      default: return false;
    }
  }
  function routeTargets(){
    return [...list.folders.filter(f=>f.id!=="work").map(f=>["folder/"+f.id,"Папка «"+f.name+"»"]),
      ...list.profiles.filter(p=>p.id!=="main").map(p=>["profile/"+p.id,p.name])];
  }
  return {screens, view, input, action, refresh, canDrop, move, renderShelf, populate, profile, selectedProfile:()=>profile(profileId), folderLabel, folder, count, policy, chooseMember,routeTargets,
    clear, addImported, fillFolderExample, strictCountryExample};
}
