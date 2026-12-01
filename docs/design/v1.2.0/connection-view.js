function createConnectionView({state, html, btn, library, powerControl}) {
  const sourceName=source=>source?.kind==="folder"?library.folderLabel(source.id):library.profile(source?.id)?.name||"Выберите источник";
  function firstRun(){
    return '<div class="first-run"><section class="import-well"><header>'+libraryGlyphs.config+
      '<div><h2>Первый конфиг</h2><p>Вставьте ссылку или JSON. Перед добавлением можно проверить содержимое.</p></div></header>'+
      '<label for="import-text">Ссылка или JSON</label><textarea rows="3" id="import-text" placeholder="vless://…">'+html(state.importText)+'</textarea>'+
      '<div class="control-set"><label class="minor file">Выбрать файл<input type="file" id="import-file" accept=".json,.txt,application/json,text/plain"></label>'+
      '<button class="action" type="button" data-op="parse-import" id="first-review"'+(!state.importText.trim()?" disabled":"")+'>Проверить</button></div></section>'+
      '<div class="first-options">'+btn("folder-new","Создать папку","object-link")+btn("screen","Восстановить из архива","object-link","archive")+'</div></div>';
  }
  function sourceSlot(){
    const source=state.vpnSource, group=source?.kind==="folder", active=library.profile(state.vpnConfig);
    const label=group?"Папка · "+folderStrategies[library.policy(source.id).strategy]:"Конфиг";
    const detail=group?state.connected?(active?"Выход · "+active.name:"Выход не подтверждён"):
      "Выбор при подключении":active?library.folderLabel(active.group)+" · "+active.detail:"Из библиотеки";
    return '<div class="source-dock" data-library-drop="vpn-source"><button class="config-key cartridge" type="button" data-op="choose-shelf" aria-label="Выбрать источник VPN" aria-pressed="'+state.vpnPick+'">'+
      '<span class="cartridge-emblem">'+(group?libraryGlyphs.folder:libraryGlyphs.config)+'</span><span class="cartridge-name"><small>'+html(label)+
      '</small><strong>'+html(sourceName(source))+'</strong><span>'+html(detail)+'</span></span><i class="cartridge-grip" aria-hidden="true"></i></button></div>';
  }
  function pult(phase,status,tone,other){
    const hint={disconnected:"Нажмите, чтобы подключить",starting:"Запуск туннеля",checking:"Ждём ответ через VPN",ready:"Нажмите, чтобы отключить",
      timeout:"Сервер отвечает. Запрос через VPN истёк.",offline:"Исходная сеть недоступна.",stopping:"Ожидаем освобождения туннеля",
      stopFailed:"Нажмите, чтобы повторить остановку",folderBlocked:"Нет подтверждённого выхода по политике папки."}[phase];
    return '<div class="connection-stage" data-tone="'+tone+'">'+powerControl(phase)+
      '<div class="session-readout"><h2>'+html(other?"Работает Эксперт":status)+'</h2><p>'+html(other?"Открыть текущий пульт":hint)+'</p></div>'+sourceSlot()+'</div>';
  }
  function pathPanel(phase,source){
    const measured=["ready","timeout","checking","folderBlocked"].includes(phase), netDown=phase==="offline";
    const traffic={ready:"Ответ через VPN · 09:42:16",timeout:"Нет ответа за 15 с",checking:"Проверка выполняется",folderBlocked:"Все разрешённые резервы недоступны"};
    const latency=library.profile(state.vpnConfig)?.health?.latency||24;
    const rows=[
      ["Исходная сеть",netDown?"Утеряна":measured?"Учебный Ethernet":"Нет измерения",netDown?"failed":measured?"good":"off",netDown||measured?"adapters":null],
      ["Сервер VPN",measured&&phase!=="folderBlocked"?"Ответ получен · "+latency+" мс":"Нет измерения",measured&&phase!=="folderBlocked"?"good":"off",measured&&phase!=="folderBlocked"?"path":null],
      ["Трафик через VPN",traffic[phase]||"Нет измерения",phase==="ready"?"good":["timeout","folderBlocked"].includes(phase)?"failed":phase==="checking"?"pending":"off",phase==="ready"?"flow":null]
    ];
    const steps=rows.map(([stage,value,tone,target])=>{
      const body='<span class="probe-dot" aria-hidden="true"></span><span><b>'+html(stage)+'</b><small>'+html(value)+'</small></span>';
      return '<li data-tone="'+tone+'">'+(target?'<button class="probe-step" data-op="screen" data-id="'+target+'">'+body+'<i aria-hidden="true"></i></button>':
        '<div class="probe-step">'+body+'</div>')+'</li>';
    }).join("");
    const events=state.folderOutcome?'<section class="path-event"><b>'+html(state.folderOutcome.title)+'</b><small>'+html(state.folderOutcome.detail)+'</small></section>':"";
    const history=phase==="timeout"?'<details class="path-history"><summary>Попытки этого сеанса</summary><ol>'+Array.from({length:14},(_,i)=>
      '<li><b>09:'+String(42-Math.floor(i/2)).padStart(2,"0")+':'+(i%2?"16":"51")+'</b><small>Сервер ответил · трафик через VPN без ответа</small></li>').join("")+'</ol></details>':"";
    return '<section class="path-panel"><header class="path-head"><div><small>'+html(source)+'</small><h2>Проверка пути</h2></div>'+
      '<button class="pane-dismiss" data-op="close-pane" aria-label="Закрыть сведения">×</button></header><div class="probe-scroll" tabindex="0" aria-label="Измерения пути">'+
      (phase==="disconnected"?'<p class="muted">Измерения появятся после подключения.</p>':'<ol class="probe-path">'+steps+'</ol>'+events+history)+
      '</div><footer class="path-footer">'+(measured||netDown?btn("screen","Журнал сеанса","object-link","events"):"")+'</footer></section>';
  }
  return {firstRun,pult,pathPanel,sourceName};
}
