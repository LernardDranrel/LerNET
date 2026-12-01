// All ten treatments use the same two mechanisms and the same workspace.
const directions = [
  {id:"stock",name:"Штатный",note:"Тёмно-синяя кнопка с двойным кольцом. Рубильник сохраняет синюю рукоять и открытые медные контакты.",finish:"stock",
    colors:["#0d131e","#a7c3ff","#d89c72"],panel:"#151f2f",line:"#2b3950",metal:["#0e1929","#233954","#7791b6"]},
  {id:"steel",name:"Сталь",note:"Шлифованная лицевая накладка, скошенный обод и широкая металлическая рукоять.",finish:"brushed",
    colors:["#14191f","#a8c9e6","#c0c5d1"],panel:"#1e2732",line:"#364555",metal:["#1a2636","#536b81","#b0c2d3"]},
  {id:"lightpipe",name:"Световод",note:"Кнопка уходит в неподвижный обод. По краю проходит свет при проверке. Узкая лампа рубильника показывает состояние туннеля.",finish:"light",
    colors:["#111728","#a9b5ff","#aedee1"],panel:"#1b223a",line:"#343e5c",metal:["#151c36","#3a4675","#a1b5ef"]},
  {id:"copper",name:"Медь",note:"Тонкий медный обод и открытые токоведущие шины. Статус остаётся отдельной лампой.",finish:"copper",
    colors:["#191719","#e6b495","#e8bb98"],panel:"#272227",line:"#483a40",metal:["#261f27","#594037","#ae795b"]},
  {id:"flush",name:"Утопленный",note:"Кнопка заподлицо с панелью. Рукоять держится в узком фрезерованном пазу.",finish:"flush",
    colors:["#10161b","#92c5c6","#a8c0b9"],panel:"#19242b",line:"#2f4149",metal:["#182229","#2e474e","#729a9e"]},
  {id:"grip",name:"Насечка",note:"Мелкая насечка на кольце и поперечные рёбра рукояти. В нажатии и перетаскивании виден ход.",finish:"knurl",
    colors:["#161a1e","#b1c1d5","#a0b6d2"],panel:"#232a33",line:"#3e4957",metal:["#1a222e","#38475d","#899cb8"]},
  {id:"segments",name:"Сегменты",note:"Прерывистое кольцо и отчётливые упоры рубильника. Никакой вращающейся индикации в покое.",finish:"segments",
    colors:["#141923","#aac0ff","#b1d0e7"],panel:"#20293c",line:"#374762",metal:["#192238","#35426c","#aab8e7"]},
  {id:"enamel",name:"Эмаль",note:"Глубокая сине-зелёная эмаль, гладкий купол и узкие блики на краях.",finish:"enamel",
    colors:["#0e1a20","#93dad9","#b8d5cf"],panel:"#172a33",line:"#304953",metal:["#10242e","#284e5d","#79b3bb"]},
  {id:"graphite",name:"Графит",note:"Чёрный матовый корпус. Широкая клавиша и ясная световая отметка без ярких панелей.",finish:"graphite",
    colors:["#141519","#c2c8d5","#b1a39a"],panel:"#21232b",line:"#383b46",metal:["#161820","#323743","#888f9c"]},
  {id:"collar",name:"Обод",note:"Низкая кнопка внутри массивной оправы. На рубильнике видна ступень нижнего упора.",finish:"collar",
    colors:["#181722","#c5b9e8","#cdaaae"],panel:"#242239",line:"#423b53",metal:["#1c1929","#403b58","#9e93b3"]}
];

const styleData=(()=>{
  const pages={connection:"Главная VPN",expert:"Эксперт · Пульт",routes:"Правила и схема",traffic:"Журнал запросов",network:"Анализ сети",settings:"Настройки",exits:"Выходы",protection:"Защита и DNS",simulate:"Проверка пути"};
  const states={off:"Отключено",starting:"Запуск",checking:"Проверка",online:"Подключено",timeout:"Таймаут через VPN",holding:"Нет исходной сети",stopping:"Остановка",stopFailed:"Остановка не подтверждена"};
  const profiles=[
    {id:"nl",name:"Нидерланды",group:"Работа",type:"VLESS · TLS",host:"198.51.100.15",serverMs:24},
    {id:"de",name:"Германия",group:"Работа",type:"VLESS · TLS",host:"198.51.100.16",serverMs:39},
    {id:"fi",name:"Финляндия",group:"Дом",type:"VLESS · TLS",host:"203.0.113.12",serverMs:null},
    {id:"solo",name:"Личный",group:null,type:"VLESS · TLS",host:"192.0.2.18",serverMs:56}
  ];
  const routes=[
    {id:"office",name:"Внутренние сайты",host:"office.example",kind:"suffix",target:"vpn",enabled:true},
    {id:"updates",name:"Обновления",host:"updates.example",kind:"exact",target:"direct",enabled:true},
    {id:"fallback",name:"Остальной трафик",host:"",kind:"fallback",target:"vpn",enabled:true}
  ];
  const targets={vpn:"Рабочий VPN",direct:"Напрямую",block:"Блокировать"};
  const flows=[
    {host:"wiki.office.example",app:"Браузер",time:"09:42:16",proto:"TCP",ip:"192.0.2.24:443",target:"vpn",rule:0,record:"Импортированный IP-пакет · IPv4, TCP SYN · 60 Б"},
    {host:"files.office.example",app:"Синхронизация",time:"09:42:14",proto:"TCP",ip:"192.0.2.35:443",target:"vpn",rule:0,record:"Операция чтения TCP · 384 Б. Границы IP-пакетов неизвестны."},
    {host:"updates.example",app:"Обновление",time:"09:42:11",proto:"UDP",ip:"198.51.100.11:443",target:"direct",rule:1,record:"UDP-датаграмма из журнала приложения · 96 Б"},
    {host:"203.0.113.17",app:"Владелец неизвестен",time:"09:41:58",proto:"TCP",ip:"203.0.113.17:8443",target:null,rule:null,record:"Только счётчик потока · 1 024 Б"}
  ];
  const dns=[
    {id:"primary",title:"Основной DNS",host:"192.0.2.53",transport:"TLS",port:"853"},
    {id:"backup",title:"Резервный DNS",host:"192.0.2.54",transport:"UDP",port:"53"}
  ];
  const evidence=[
    {title:"Резервный DNS не ответил",source:"Журнал DNS",time:"09:41:53",tone:"warn",detail:"Один запрос к 192.0.2.54:53 по UDP превысил 2 с. Основной сервер 192.0.2.53 ответил.",kind:"dns"},
    {title:"Офисный сайт направлен в VPN",source:"Решение ядра",time:"09:42:16",tone:"ok",detail:"Для wiki.office.example выбрано правило «Внутренние сайты». Действовала ревизия 12.",kind:"flow"},
    {title:"Источник системного фильтра недоступен",source:"Сборщик системных событий",time:"09:42:18",tone:"neutral",detail:"Источник вернул отказ в доступе. Число событий неизвестно.",kind:"source"}
  ];
  const studyLabels={
    off:["muted",0,"Отключено","Выключено","ВЫКЛ","Туннель освобождён."],
    starting:["progress",1,"Подключаем…","Включаем…","ВКЛЮЧАЕМ","Исполнитель получает команду запуска."],
    checking:["warn",1,"Проверяем соединение…","Включено · проверяем связь","ПРОВЕРКА","Туннель создан. Ждём прикладной ответ."],
    online:["ok",1,"Подключено","Работает","ВКЛ","Получен ответ через туннель."],
    timeout:["bad",1,"Нет ответа через VPN","Туннель держим","ДЕРЖИМ","Сервер доступен, но прикладной запрос истёк за 15 с."],
    holding:["warn",1,"Нет сети · VPN держим","Туннель держим","ДЕРЖИМ","Исходная сеть потеряна. Туннель остаётся включённым."],
    stopping:["progress",0,"Отключаем…","Выключаем…","ВЫКЛЮЧАЕМ","Ожидается подтверждение освобождения туннеля."],
    stopFailed:["bad",0,"Остановка не подтверждена","Остановка не подтверждена","СБОЙ","Право на запуск нового сеанса появится после подтверждённой остановки."]
  };
  const status=Object.fromEntries(Object.entries(studyLabels).map(([k,[tone,position,vpn,expert,plate,hint]])=>[k,{tone,position,vpn,expert,plate,hint}]));
  const expertOnly=new Set(["expert","exits","simulate","protection"]);
  const modeFor=(page,current)=>expertOnly.has(page)?"expert":page==="connection"?"vpn":current;
  const copy=value=>JSON.parse(JSON.stringify(value));
  function match(rule,flow) {
    if(!rule.enabled)return false;
    if(rule.kind==="fallback")return true;
    const host=rule.host.trim().toLowerCase();
    if(flow.host===host)return true;
    return rule.kind==="suffix" && flow.host.endsWith("."+host);
  }
  return {pages,states,profiles,routes,targets,flows,dns,evidence,status,modeFor,copy,match};
})();
