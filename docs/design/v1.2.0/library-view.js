function createLibraryView({state, html, btn, block, show, render, notice}) {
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
  let folderId="work", profileId="reserve", query="", undo=null, moveTo="personal";
  const folder = id => list.folders.find(row=>row.id===id);
  const profile = id => list.profiles.find(row=>row.id===id);
  const count = id => list.profiles.filter(item=>item.group===id).length;
  const matches = text => text.toLowerCase().includes(query.trim().toLowerCase());
  const shelf = id => folder(id)?.name || "Без папки";
  const grip = (key, name) => '<button type="button" class="grip" data-library-grip="'+key+'" aria-label="Перетащить '+html(name)+'" title="Перетащить">⠿</button>';
  function profileRow(item) {
    const key="profile/"+item.id;
    return '<div class="profile-row" data-library-drop="'+key+'" data-label="'+html(item.name)+'">'+
      (folder(item.group)?.readonly?'<span></span>':grip(key,item.name))+
      '<button class="name" data-op="open-profile" data-id="'+item.id+'"><b>'+html(item.name)+'</b><small>'+html(item.detail)+'</small></button>'+
      '<button class="row-menu" data-op="profile-menu" data-id="'+item.id+'" aria-label="Действия с конфигом '+html(item.name)+'">⋯</button></div>';
  }
  function rows(only) {
    const current = only ? list.folders.filter(item=>item.id===only) : list.folders;
    const groups = current.flatMap(item=>{
      const profiles = list.profiles.filter(p=>p.group===item.id && (matches(p.name)||matches(item.name)));
      if(query && !profiles.length && !matches(item.name))return [];
      const expanded=only || item.open || query;
      const key="folder/"+item.id;
      return ['<div class="folder-row" data-library-drop="'+key+'" data-label="'+html(item.name)+'">'+
        grip(key,item.name)+'<button class="name" data-op="folder-toggle" data-id="'+item.id+'" aria-expanded="'+Boolean(expanded)+'"><b>'+
        (expanded?"▾ ":"▸ ")+html(item.name)+'</b><small>'+count(item.id)+' · '+(item.readonly?"Подписка":"Профили")+'</small></button>'+
        '<button class="row-menu" data-op="folder-open" data-id="'+item.id+'" aria-label="Настройки папки '+html(item.name)+'">⋯</button></div>'+
        (expanded?profiles.map(profileRow).join(""):"")];
    });
    if(!only) {
      groups.push('<div class="folder-row" data-library-drop="folder/root"><span></span><b>Без папки</b><span></span></div>');
      groups.push(...list.profiles.filter(p=>p.group==null&&matches(p.name)).map(profileRow));
      groups.push(...state.importedNames.filter(matches).map((name)=>'<div class="profile-row"><span></span>'+btn("screen",name,"name","profile-details")+'<span>Импорт</span></div>'));
    }
    return groups.join("");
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
    return block(current.name,'<p class="meta">Из папки «'+html(shelf(current.group))+'»</p>'+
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
    if(el.id==="library-search"){
      query=el.value;
      document.getElementById("library-rows").innerHTML=rows(null);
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
  return {screens, view, input, action, refresh, canDrop, move};
}
