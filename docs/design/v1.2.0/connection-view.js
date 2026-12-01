function createConnectionView({state, html, btn, library, powerControl, allowMotion, springPair}) {
  const sourceName=source=>source?.kind==="folder"?library.folderLabel(source.id):library.profile(source?.id)?.name||"Выберите источник";
  let exchange=null;

  const isPlaying=()=>state.owner==="vpn" && state.phase==="ready" && state.connected && Boolean(state.vpnConfig);
  function cassetteInfo(source=state.vpnSource){
    if(!source)return null;
    const folder=source.kind==="folder";
    const profile=folder?null:library.profile(source.id);
    return {kind:source.kind,name:sourceName(source),label:folder?"Папка":"Конфиг",
      detail:folder?folderStrategies[library.policy(source.id).strategy]:profile?library.folderLabel(profile.group)+" · "+profile.detail:"Из библиотеки"};
  }
  function sourceReadings(source,installed){
    const session=Boolean(source && installed && state.owner==="vpn" && state.connected);
    const measured=session && ["ready","timeout"].includes(state.phase);
    const active=session?library.profile(state.vpnConfig):null;
    const server=source?.kind==="profile"?library.profile(source.id):active;
    const latency=server?.health?.latency;
    const hasLatency=Number.isFinite(latency) && latency>=0;
    let exit="—";
    if(source?.kind==="folder" && installed && state.phase==="folderBlocked")exit="Нет выхода";
    else if(session && !["starting","checking"].includes(state.phase) && active)exit=active.name;
    return {caption:hasLatency && !measured?"Посл. замер":"До сервера",latency:hasLatency?latency+" мс":"—",exit,
      measured:hasLatency && measured,running:session && isPlaying()};
  }
  function displayFields(source,installed){
    const reading=sourceReadings(source,installed);
    return '<span class="display-field" data-field="latency" data-lit="'+reading.measured+'"><small>'+reading.caption+'</small><b>'+html(reading.latency)+'</b></span>'+
      '<span class="display-field" data-field="exit" data-lit="'+reading.running+'"><small>Выход</small><b title="'+html(reading.exit)+'">'+html(reading.exit)+'</b></span>';
  }
  function sourceDisplay(source){
    return '<div class="source-display" role="group" '+(source?'aria-label="Показания источника"':'aria-label="Пустое гнездо" data-unpowered="true"')+'>'+
      displayFields(source,true)+'</div>';
  }
  const emblem=kind=>kind==="folder"?libraryGlyphs.folder:libraryGlyphs.config;
  const face=info=>'<span class="cartridge-emblem">'+emblem(info.kind)+'</span><span class="cartridge-name paper-label"><small>'+html(info.label)+
    '</small><strong>'+html(info.name)+'</strong><span>'+html(info.detail)+'</span></span><span class="reel-window" aria-hidden="true"><i class="cassette-reel"></i></span>';
  const cam=side=>'<span class="slot-lock" data-side="'+side+'" aria-hidden="true"><i></i></span>';

  function sourceSlot(empty=false){
    const current=empty?null:cassetteInfo();
    if(exchange && performance.now()-exchange.at>=exchange.duration)exchange=null;
    const change=!empty&&current?exchange:null;
    const old=change?.outgoing;
    return '<div class="source-dock"'+(current?' data-library-drop="vpn-source"':' data-empty="true"')+
      (change?' data-exchange="'+(old?'replace':'insert')+'"':'')+'><div class="cassette-bay"><span class="slot-mouth" aria-hidden="true"><i></i></span>'+
      (old?'<span class="cartridge departing" aria-hidden="true" data-kind="'+old.kind+'">'+face(old)+'</span>':"")+
      (current?'<button class="config-key cartridge" type="button" data-op="choose-shelf" data-running="'+isPlaying()+'" data-kind="'+current.kind+
        '" aria-label="Выбрать источник VPN" aria-description="'+html(current.name+" · "+current.detail)+'" aria-pressed="'+state.vpnPick+'" title="'+html(current.name)+'">'+face(current)+'</button>':
        '<label class="slot-file"><b>Выбрать файл</b><small>JSON или текстовый файл</small><input type="file" id="import-file" aria-label="Выбрать файл конфига" accept=".json,.txt,application/json,text/plain"></label>')+
      cam("left")+cam("right")+'</div>'+sourceDisplay(empty?null:state.vpnSource)+'</div>';
  }
  function beginExchange(){
    if(!allowMotion()){exchange=null;return;}
    const outgoing=cassetteInfo();
    exchange={outgoing,at:performance.now(),duration:outgoing?920:660};
  }
  function syncExchange(root){
    const deck=root.querySelector(".source-dock[data-exchange]");
    if(!deck || !exchange)return;
    const change=exchange, elapsed=performance.now()-change.at;
    const seated="translate(0, 0) scale(1)", lifted="translate(0, -18px) scale(1.025)";
    const flyOut="translate(-13%, -30px) scale(1.04) rotate(-2deg)";
    const flyIn="translate(10%, -30px) scale(1.04) rotate(2deg)";
    const soft="cubic-bezier(.22,.74,.28,1)";
    const animations=[];
    function animate(element,id,keyframes){
      const animation=element.animate(keyframes,{duration:change.duration,fill:"both"});
      animation.id=id;
      animation.currentTime=elapsed;
      animations.push(animation);
    }
    const outgoing=deck.querySelector(".departing");
    if(outgoing)animate(outgoing,"cassette-out",[
      {transform:seated,opacity:1,offset:0},{transform:seated,opacity:1,offset:.21,easing:soft},
      {transform:lifted,opacity:1,offset:.36},{transform:flyOut,opacity:0,offset:.50},{transform:flyOut,opacity:0,offset:1}
    ]);
    const arrival=outgoing ? .52 : .04;
    animate(deck.querySelector("button.cartridge"),"cassette-in",[
      {transform:flyIn,opacity:0,offset:0},{transform:flyIn,opacity:0,offset:arrival},
      {transform:lifted,opacity:1,offset:outgoing ? .68 : .34,easing:soft},
      {transform:"translate(0, 2px) scale(.997)",opacity:1,offset:.83},
      {transform:seated,opacity:1,offset:.9},{transform:seated,opacity:1,offset:1}
    ]);
    for(const rotor of deck.querySelectorAll(".slot-lock i"))animate(rotor,"cassette-lock",[
      {transform:outgoing?"rotate(0deg)":"rotate(-95deg)",offset:0,easing:soft},
      {transform:"rotate(-95deg)",offset:.22},{transform:"rotate(-95deg)",offset:.84,easing:soft},
      {transform:"rotate(3deg)",offset:.97},{transform:"rotate(0deg)",offset:1}
    ]);
    for(const field of deck.querySelectorAll(".source-display .display-field"))animate(field,"cassette-reading",[
      {opacity:0,offset:0},{opacity:0,offset:.9},{opacity:1,offset:1}
    ]);
    Promise.allSettled(animations.map(animation=>animation.finished)).then(()=>{
      if(exchange!==change || !deck.isConnected)return;
      delete deck.dataset.exchange;
      outgoing?.remove();
      for(const animation of animations)animation.cancel();
      exchange=null;
    });
  }
  function dragFace(kind,name){
    return emblem(kind)+'<b class="paper-label">'+html(name)+'</b><i class="cartridge-ribs" aria-hidden="true"></i>';
  }
  function switchPreview(){
    function ticket(source,caption,installed){
      const info=cassetteInfo(source);
      return '<div class="exchange-item"><dt>'+caption+'</dt><dd class="source-ticket" data-kind="'+info.kind+
        '" data-running="'+(installed&&isPlaying())+'">'+face(info)+'</dd></div>';
    }
    const current=state.vpnSource, next=state.pendingSource;
    if(!current || !next)return '<p class="sub">Сначала выберите источник в библиотеке.</p>';
    return '<dl class="exchange-tray">'+ticket(current,"Текущий источник",true)+ticket(next,"Новый источник",false)+'</dl>'+
      '<div class="source-display comparison-display" role="group" aria-label="Сравнение источников">'+
      '<span class="reading-origin">Текущий</span>'+displayFields(current,true)+
      '<span class="reading-origin">Новый</span>'+displayFields(next,false)+'</div>'+
      '<p class="exchange-note">Соединения через текущий VPN могут прерваться.'+
      (next.kind==="folder"?' Папка выберет доступный конфиг по своей политике.':'')+'</p>'+
      springPair("confirm-profile","Переключить");
  }
  function firstRun(){
    return '<div class="first-run"><section class="import-well"><header>'+libraryGlyphs.config+
      '<div><h2>Первый конфиг</h2><p>Вставьте ссылку или JSON. Перед добавлением можно проверить содержимое.</p></div></header>'+
      sourceSlot(true)+
      '<label for="import-text">Ссылка или JSON</label><textarea rows="3" id="import-text" placeholder="vless://…">'+html(state.importText)+'</textarea>'+
      '<button class="action" type="button" data-op="parse-import" id="first-review"'+(!state.importText.trim()?" disabled":"")+'>Проверить</button></section>'+
      '<div class="first-options">'+btn("folder-new","Создать папку","object-link")+btn("screen","Восстановить из архива","object-link","archive")+'</div></div>';
  }
  function pult(phase,status,tone,other){
    const hint={disconnected:"Нажмите, чтобы подключить",starting:"Запуск туннеля",checking:"Ждём ответ через VPN",ready:"Нажмите, чтобы отключить",
      timeout:"Сервер отвечает. Запрос через VPN истёк.",offline:"Исходная сеть недоступна.",stopping:"Ожидаем освобождения туннеля",
      stopFailed:"Нажмите, чтобы повторить остановку",folderBlocked:"Нет подтверждённого выхода по политике папки."}[phase];
    return '<div class="connection-stage" data-tone="'+tone+'"><div class="power-well">'+powerControl(phase)+'</div>'+
      '<div class="session-readout"><h2>'+html(other?"Работает Эксперт":status)+'</h2><p>'+html(other?"Открыть текущий пульт":hint)+'</p></div>'+sourceSlot()+'</div>';
  }
  function pathPanel(phase,source){
    const measured=["ready","timeout","checking","folderBlocked"].includes(phase), netDown=phase==="offline";
    const traffic={ready:"Ответ через VPN · 09:42:16",timeout:"Нет ответа за 15 с",checking:"Проверка выполняется",folderBlocked:"Все разрешённые резервы недоступны"};
    const latency=library.profile(state.vpnConfig)?.health?.latency;
    const rows=[
      ["Исходная сеть",netDown?"Утеряна":measured?"Учебный Ethernet":"Нет измерения",netDown?"failed":measured?"good":"off",netDown||measured?"adapters":null],
      ["Сервер VPN",measured&&latency&&phase!=="folderBlocked"?"Ответ получен · "+latency+" мс":"Нет измерения",measured&&latency&&phase!=="folderBlocked"?"good":"off",measured&&latency&&phase!=="folderBlocked"?"path":null],
      ["Трафик через VPN",traffic[phase]||"Нет измерения",phase==="ready"?"good":["timeout","folderBlocked"].includes(phase)?"failed":phase==="checking"?"pending":"off",phase==="ready"?"flow":null]
    ];
    const steps=rows.map(([stage,value,tone,target])=>{
      const body='<span class="probe-dot status-lamp" aria-hidden="true"></span><span><b>'+html(stage)+'</b><small>'+html(value)+'</small></span>';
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
  return {firstRun,pult,pathPanel,sourceName,switchPreview,beginExchange,syncExchange,dragFace};
}
