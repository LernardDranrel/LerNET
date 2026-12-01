const libraryGlyphs = {
  folder: '<span class="library-glyph folder-glyph" aria-hidden="true"><i></i></span>',
  subscription: '<span class="library-glyph globe-glyph" aria-hidden="true"><i></i></span>',
  config: '<span class="library-glyph config-glyph" aria-hidden="true"><i></i></span>',
  unfiled: '<span class="library-glyph tray-glyph" aria-hidden="true"><i></i></span>',
};

function createLibraryView({state, html, btn, block, show, render, notice, choose, useFor}) {
  const screens = new Set(["library","folder","profile-actions","profile-name","profile-delete","folder-form","folder-move","folder-delete"]);
  const initial = {
    folders:[
      {id:"work",name:"Работа",open:true,autoswap:true},
      {id:"personal",name:"Личное",open:true},
      {id:"team",name:"Подписка команды",open:false,readonly:true}
    ],
    profiles:[
      {id:"main",name:"Рабочий VPN",group:"work",detail:"VLESS · TLS · 24 мс"},
      {id:"reserve",name:"Рабочий резерв",group:"work",detail:"VLESS · TLS · 46 мс"},
      {id:"home",name:"Домашний VPN",group:"personal",detail:"WireGuard · 35 мс"},
      {id:"team-a",name:"Команда · основной",group:"team",detail:"VLESS · TLS"},
      {id:"team-b",name:"Команда · резерв",group:"team",detail:"VLESS · TLS"},
      {id:"travel",name:"Дорожный VPN",group:null,detail:"VLESS · XHTTP"}
    ]
  };
  let list = reviewModel.copy(initial);
  let folderId="work", profileId="reserve", query="", undo=null, moveTo="personal", onlyUsed=false;
  const folder = id => list.folders.find(row=>row.id===id);
  const profile = id => list.profiles.find(row=>row.id===id);
  const count = id => list.profiles.filter(item=>item.group===id).length;
  const matches = text => text.toLowerCase().includes(query.trim().toLowerCase());
  const folderLabel = id => folder(id)?.name || "Без папки";
  const numberGrammar = new Intl.PluralRules("ru");
  const configCount = number => number+" "+({one:"конфиг",few:"конфига",many:"конфигов",other:"конфига"})[numberGrammar.select(number)];
  const grip = (key, name) => '<button type="button" class="grip" data-library-grip="'+key+'" aria-label="Перетащить '+html(name)+'" title="Перетащить">⠿</button>';
  function profileRow(item, inRail) {
    const key="profile/"+item.id;
    const expert=inRail && state.mode==="expert";
    const usage=expert?useFor(item):null;
    const status=usage ? usage.label : inRail && item.id===state.vpnConfig ?
      (state.owner==="vpn" && state.phase!=="empty" && state.phase!=="disconnected"?"Выбран для VPN":"Следующее подключение") : "";
    const highlight=inRail && (expert?state.contextConfig===item.id : state.vpnConfig===item.id);
    const active=inRail && (usage ? usage.active : item.id===state.vpnConfig && state.owner==="vpn" && state.phase==="ready");
    const action=inRail?"shelf-profile":"open-profile";
    return '<div class="profile-row" data-library-drop="'+key+'" data-label="'+html(item.name)+'" data-highlight="'+highlight+'" data-current-exit="'+active+'">'+
      (folder(item.group)?.readonly?'<span></span>':grip(key,item.name))+
      '<button type="button" class="name" data-op="'+action+'" data-id="'+item.id+'" title="'+html(item.name)+'">'+
      libraryGlyphs.config+'<span class="row-copy"><b>'+html(item.name)+'</b><small>'+html(item.detail)+'</small>'+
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
      return ['<div class="folder-row" data-library-drop="'+key+'" data-label="'+html(item.name)+'">'+
        grip(key,item.name)+'<button type="button" class="name" data-op="folder-toggle" data-id="'+item.id+
        '" title="'+html(item.name)+'" aria-expanded="'+Boolean(expanded)+'">'+libraryGlyphs[item.readonly?"subscription":"folder"]+
        '<span class="row-copy"><b>'+html(item.name)+'</b><small>'+(item.readonly?"Подписка · ":"")+configCount(count(item.id))+
        '</small></span><i class="folder-chevron" aria-hidden="true"></i></button>'+
        '<button class="row-menu" data-op="folder-open" data-id="'+item.id+'" aria-label="Настройки папки '+html(item.name)+'">⋯</button></div>'+
        (expanded?profiles.map(item=>profileRow(item,inRail)).join(""):"")];
    });
    if(!only) {
      const unfiled=visible.filter(p=>p.group==null&&matches(p.name));
      if(unfiled.length || (!query && !filtered && !inRail)){
        groups.push('<div class="folder-row" data-library-drop="folder/root"><span></span><span class="name">'+
          libraryGlyphs.unfiled+'<b>Без папки</b></span><span></span></div>');
        groups.push(...unfiled.map(item=>profileRow(item,inRail)));
      }
      if(!filtered)groups.push(...state.importedNames.filter(matches).map(name=>'<div class="profile-row"><span></span>'+
        '<button type="button" class="name" data-op="screen" data-id="profile-details">'+libraryGlyphs.config+
        '<span class="row-copy"><b>'+html(name)+'</b><small>Импорт</small></span></button><span></span></div>'));
    }
    return groups.join("");
  }
  function shelfRows(){
    const body=document.getElementById("shelf-body");
    const top=body.scrollTop;
    const empty=state.phase==="empty";
    const result=empty?"":rows(null,true);
    body.innerHTML=result?'<div class="folder-list">'+result+'</div>':
      '<p class="meta pad">'+(empty?"Добавь первый конфиг.":"Совпадений нет.")+'</p>';
    body.scrollTop=top;
    const visible=empty?0:visibleProfiles(true).filter(item=>matches(item.name)||matches(folderLabel(item.group))).length;
    const total=empty?0:list.profiles.length;
    document.getElementById("shelf-count").textContent=visible===total?configCount(total):visible+" из "+total;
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
      (isLibrary?btn("screen","Добавить конфиг","action","import")+btn("folder-new","Новая папка"):
        (editable?btn("folder-edit","Переименовать")+btn("folder-remove","Удалить папку"):"")+btn("screen","Выбор резерва","minor","folder-policy"))+
      (undo?btn("undo-library","Отменить перемещение"):"")+'</div>';
  }
  function view(id) {
    if(id==="library" && state.variant==="empty")return block("Конфигов пока нет",toolbar(true));
    if(id==="library" || id==="folder") {
      const isLibrary = id==="library";
      const search = isLibrary?'<div class="tools"><input type="search" id="library-search" aria-label="Поиск конфигов и папок" placeholder="Поиск конфигов и папок" value="'+html(query)+'"></div>':"";
      const only=isLibrary?null:folderId;
      const auto=!isLibrary?'<label class="toggle"><input id="folder-auto" type="checkbox"'+(folder(only)?.autoswap?' checked':'')+
        '><span>Автосмена конфигов в папке</span></label>':"";
      return toolbar(isLibrary)+search+'<div class="folder-list" id="library-rows">'+rows(only)+'</div>'+auto;
    }
    const current=profile(profileId)||list.profiles[0]||initial.profiles[0], group=folder(folderId)||initial.folders[0];
    if(id==="profile-actions"){
      const edit=folder(current.group)?.readonly?"":
        btn("screen","Переименовать","minor","profile-name")+btn("profile-transfer","Переместить в папку")+
        btn("screen","Удалить","minor","profile-delete");
      return block(current.name,'<div class="control-set">'+btn("screen","Изменить конфиг","minor","profile-edit")+
        btn("profile-check","Проверить связь")+btn("profile-copy","Создать копию")+edit+
        btn("screen","Правила","minor","routes")+btn("screen","Свойства","minor","profile-details")+'</div>');
    }
    if(id==="profile-name"){
      const name=state.variant==="error"?"":current.name;
      return '<div class="field"><label for="profile-name">Название</label><input id="profile-name" value="'+html(name)+
        '" maxlength="64" autocomplete="off" aria-describedby="profile-name-error"><small id="profile-name-error" class="error-text"></small></div>'+
        '<div class="control-set">'+btn("back","Отмена")+btn("profile-save-name","Сохранить","action")+'</div>';
    }
    if(id==="profile-delete")return block(current.name,
      '<p class="sub">Конфиг будет удалён из библиотеки. В схеме проверьте правила, которые на него ссылаются.</p>'+
      '<div class="control-set">'+btn("back","Отмена")+btn("profile-confirm-delete","Удалить конфиг","action")+'</div>');
    if(id==="folder-form") {
      const name = state.variant==="new"?"":state.variant==="error"?"Личное":group.name;
      return '<div class="field"><label for="folder-name">Название</label><input id="folder-name" value="'+html(name)+
        '" maxlength="64" autocomplete="off" aria-describedby="folder-name-error"><small id="folder-name-error" class="error-text"></small></div>'+
        '<div class="control-set">'+btn("back","Отмена")+btn("folder-save",state.variant==="new"?"Создать папку":"Сохранить","action")+'</div>';
    }
    if(id==="folder-delete")return block(group.name,'<p class="sub">'+count(group.id)+
      ' конфига будут перенесены в «Без папки».</p><div class="control-set">'+btn("back","Отмена")+btn("folder-confirm-delete","Удалить папку","action")+'</div>');
    const shown=state.variant==="readonly"?"team":moveTo;
    const targets=[{id:"root",name:"Без папки"},...list.folders];
    return block(current.name,'<p class="meta">Из папки «'+html(folderLabel(current.group))+'»</p>'+
      '<div class="field"><label for="folder-destination">Место назначения</label><select id="folder-destination">'+targets.map(item=>
        '<option value="'+item.id+'"'+(item.id===shown?" selected":"")+'>'+html(item.name+(item.readonly?" · подписка":""))+'</option>').join("")+'</select>'+
      '<small id="folder-move-status" class="error-text"></small></div><div class="control-set">'+btn("back","Отмена")+
      btn("folder-confirm-move","Переместить","action")+'</div>');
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
    return Boolean(item && !folder(item.group)?.readonly && !destination?.readonly);
  }
  function move(source, target, returning=false) {
    if(!canDrop(source,target))return;
    const [kind,id]=source.split("/"), [targetKind,targetId]=target.split("/");
    undo=reviewModel.copy(list);
    if(kind==="folder"){
      const to=list.folders.findIndex(item=>item.id===targetId);
      const [moved]=list.folders.splice(list.folders.findIndex(item=>item.id===id),1);
      list.folders.splice(to,0,moved);
    }else{
      const targetItem=targetKind==="profile"?profile(targetId):null;
      const toGroup=targetItem?.group??(targetKind==="folder"&&targetId!=="root"?targetId:null);
      const [moved]=list.profiles.splice(list.profiles.findIndex(item=>item.id===id),1);
      moved.group=toGroup;
      const to=targetItem?list.profiles.indexOf(targetItem):list.profiles.length;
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
    if(el.id==="folder-auto"){
      if(folder(folderId))folder(folderId).autoswap=el.checked;
      return true;
    }
    if(["profile-name","folder-name","folder-destination"].includes(el.id)){refresh();return true;}
    return false;
  }
  function action(op,id) {
    switch(op){
      case "folder-toggle": folder(id).open=!folder(id).open;render();return true;
      case "folder-open": folderId=id;query="";show("folder");return true;
      case "folder-new": show("folder-form","new");return true;
      case "folder-edit": show("folder-form");return true;
      case "folder-remove": show("folder-delete");return true;
      case "folder-save": {
        const name=document.getElementById("folder-name").value.trim();
        if(state.variant==="new"){
          const id="local-"+Date.now();list.folders.push({id,name,open:true});
        }else folder(folderId).name=name;
        show("library");notice("Название сохранено");return true;
      }
      case "folder-confirm-delete":
        list.profiles.filter(item=>item.group===folderId).forEach(item=>{item.group=null;});
        list.folders=list.folders.filter(item=>item.id!==folderId);folderId=list.folders[0]?.id;show("library");return true;
      case "open-profile": profileId=id;show("profile-details");return true;
      case "shelf-profile": choose(id);return true;
      case "shelf-filter": onlyUsed=id==="used";renderShelf();return true;
      case "profile-menu": profileId=id;show("profile-actions");return true;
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
  return {screens, view, input, action, refresh, canDrop, move, renderShelf, populate, profile, folderLabel};
}
