// All addresses, events, policy revisions and measurements belong to this offline example.
const reviewModel = (() => {
  const targets = { vpn: "Рабочий VPN", direct: "Напрямую", block: "Блокировка", folder: "Папка «Работа»", channel: "Канал «Офис»", external: "Внешний прокси" };
  const initial = {
    properties: {},
    rules: [
      { id: "office", name: "Внутренние сайты", kind: "suffix", host: "office.example", target: "vpn", enabled: true },
      { id: "updates", name: "Обновления", kind: "exact", host: "updates.example", target: "direct", enabled: true },
      { id: "fallback", name: "Остальной трафик", kind: "default", host: "", target: "vpn", enabled: true }
    ],
    dns: [
      { id: "resolver-a", name: "Основной DNS", transport: "tls", host: "192.0.2.53", port: "853", inheritPort: true },
      { id: "resolver-b", name: "Резервный DNS", transport: "udp", host: "192.0.2.54", port: "53", inheritPort: true }
    ]
  };
  const flows = [
    { id: "web", time: "09:42:16", app: "Браузер", host: "wiki.office.example", ip: "192.0.2.24", port: 443, proto: "TCP", rule: "office", target: "vpn", revision: 12,
      observation: "Ядро зарегистрировало выбор выхода и ответ по соединению.", record: { level: "IP-пакет", source: "Учебная запись интерфейса TUN", time: "09:42:16.108", length: "60 Б", header: "IPv4 · TCP · SYN", src: "192.0.2.100:51844", dst: "192.0.2.24:443" } },
    { id: "sync", time: "09:42:14", app: "Синхронизация", host: "files.office.example", ip: "192.0.2.35", port: 443, proto: "TCP", rule: "office", target: "vpn", revision: 12,
      observation: "Источник передал решение правила и объём чтения.", record: { level: "Чтение TCP-потока", source: "Наблюдение приложения", time: "09:42:14.387", length: "384 Б" } },
    { id: "udp", time: "09:42:11", app: "Обновление", host: "updates.example", ip: "198.51.100.11", port: 443, proto: "UDP", rule: "updates", target: "direct", revision: 12,
      observation: "Ядро передало имя назначения и решение для соединения.", record: { level: "UDP-датаграмма", source: "Наблюдение приложения", time: "09:42:11.930", length: "96 Б" } },
    { id: "unknown", time: "09:41:58", app: "Не установлена", ownerKnown:false, host: "", ip: "203.0.113.17", port: 8443, proto: "TCP", rule: null, target: null, revision: null,
      observation: "Источник передал адрес, порт и объём. Сведения о домене и решении правила отсутствуют.", record: { level: "Только счётчики", source: "Системный снимок", length: "1 024 Б" } }
  ];
  const evidence = [
    { id: "dns", section: "DNS", title: "Резервный DNS не ответил", kind: "Наблюдение", summary: "Один запрос через резервный сервер завершился по таймауту. Основной ответил.",
      source: "Журнал DNS", time: "09:41:53", fields: [["Назначение", "192.0.2.54:53"], ["Транспорт", "UDP"], ["Имя", "files.office.example"], ["Исход запроса", "Таймаут через 2 с"]], relatedDns: "resolver-b" },
    { id: "route", section: "Маршруты", title: "Внутренний сайт попал в VPN", kind: "Наблюдение", summary: "Для соединения с wiki.office.example ядро выбрало выход «Рабочий VPN».",
      source: "Журнал решений ядра", time: "09:42:16", fields: [["Соединение", "Браузер · wiki.office.example"], ["Правило", "Внутренние сайты"], ["Активная ревизия", "12"], ["Выход", "Рабочий VPN"]], relatedFlow: "web" },
    { id: "change", section: "Изменения", title: "Резервный DNS изменился", kind: "Сравнение снимков", summary: "В снимках 09:30 и 09:42 различается адрес резервного сервера.",
      source: "Снимки устройства", time: "09:42:18", fields: [["09:30 · DNS №2", "192.0.2.55"], ["09:42 · DNS №2", "192.0.2.54"], ["Интерфейс", "Учебный Ethernet"], ["Причина изменения", "Источник её не передал"]], relatedDns: "resolver-b" },
    { id: "access", section: "Источники", title: "Журнал системного фильтра недоступен", kind: "Недостаточно данных", summary: "Сборщик получил отказ в доступе. По этому источнику нельзя судить о блокировке.",
      source: "Сборщик системных событий", time: "09:42:18", fields: [["Устройство", "Учебная рабочая станция"], ["Результат чтения", "Нет доступа"], ["Записей прочитано", "Неизвестно"]] }
  ];
  const ports = { udp: "53", tcp: "53", tls: "853", https: "443" };
  function hostname(value) {
    return value.length > 0 && value.length <= 253 && value.split(".").every(label =>
      /^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$/i.test(label));
  }
  function address(value) {
    if (/^[0-9.]+$/.test(value)) {
      const octets = value.split(".");
      return octets.length === 4 && octets.every(n => /^(0|[1-9][0-9]{0,2})$/.test(n) && Number(n) <= 255);
    }
    if (value.includes(":")) {
      if (!/^[\da-f:.]+$/i.test(value)) return false;
      try { return new URL("http://[" + value + "]/").hostname.startsWith("["); } catch { return false; }
    }
    return hostname(value);
  }
  function effectivePort(server) { return server.inheritPort ? ports[server.transport] : server.port; }
  function ipNumber(text) {
    if(!address(text))return null;
    if(/^\d+\.\d+\.\d+\.\d+$/.test(text)) return {bits:32,n:text.split(".").reduce((n,v)=>(n<<8n)+BigInt(v),0n)};
    if(!text.includes(":"))return null;
    const form=new URL("http://["+text+"]").hostname.slice(1,-1);
    const [left,right]=form.split("::").map(side=>side?side.split(":"):[]);
    const parts=right?[...left,...Array(8-left.length-right.length).fill("0"),...right]:left;
    return {bits:128,n:parts.reduce((n,v)=>(n<<16n)+BigInt("0x"+v),0n)};
  }
  function inNetwork(ip,base,prefix) {
    const a=ipNumber(ip),b=ipNumber(base);
    if(!a || !b || a.bits!==b.bits || !/^\d+$/.test(String(prefix)) || Number(prefix)>a.bits)return false;
    const shift=BigInt(a.bits-Number(prefix));return (a.n>>shift)===(b.n>>shift);
  }
  function ruleDescription(rule) {
    if(rule.kind==="default")return "Если предыдущие правила не подошли";
    const c=rule.conditions || {};
    let text=rule.host+(rule.kind==="suffix"?" и поддомены":" · точно");
    if(c.kind==="IP-сеть")text=(c.ip??"192.0.2.0")+"/"+(c.prefix??24);
    if(c.kind==="Страна")text=c.country??"Финляндия";
    if(c.kind==="Программа")text=rule.apps?.map(a=>a.split(" · ")[0]).join(", ")||"Программы не выбраны";
    if(c.include==="Исключить")text="Исключая "+text;
    return c.second ? text+(c.join==="Любой (ИЛИ)"?" или ":" и ")+(c.proto??"TCP") : text;
  }
  function issues(policy) {
    const result = [];
    for (const rule of policy.rules) {
      const c=rule.conditions||{};
      if (rule.kind !== "default" && (!c.kind || c.kind==="Домен") && (!hostname(rule.host.trim()) || /^[\d.]+$/.test(rule.host.trim()))) {
        result.push({ id: rule.id, field: "host", message: "Введите имя домена, например office.example." });
      }
      if(c.kind==="IP-сеть"){
        const addr=ipNumber(String(c.ip??"192.0.2.0").trim()),prefix=c.prefix??24;
        if(!addr)result.push({id:rule.id,field:"ip",message:"Введите адрес IPv4 или IPv6."});
        else if(!/^\d+$/.test(String(prefix)) || Number(prefix)>addr.bits)result.push({id:rule.id,field:"prefix",message:"Длина префикса должна быть от 0 до "+addr.bits+"."});
      }
      if(c.kind==="Программа" && !rule.apps?.length)result.push({id:rule.id,field:"apps",message:"Выберите хотя бы одну программу."});
    }
    for (const server of policy.dns) {
      if (!address(server.host.trim())) result.push({ id: server.id, field: "host", message: "Введите IP-адрес или имя сервера без пути." });
      const port = effectivePort(server);
      if (!/^\d+$/.test(port) || Number(port) < 1 || Number(port) > 65535) result.push({ id: server.id, field: "port", message: "Введите целый порт от 1 до 65535." });
    }
    return result;
  }
  function simulate(policy, flow) {
    for (const rule of policy.rules) {
      if (!rule.enabled) continue;
      if (rule.kind === "default") return { rule, label: targets[rule.target] };
      const c=rule.conditions || {}, host=flow.host.toLowerCase(), pattern=rule.host.trim().toLowerCase();
      let ok=null, missing="домена назначения";
      if(c.kind==="IP-сеть"){missing="адреса назначения";if(flow.ip)ok=inNetwork(flow.ip,String(c.ip??"192.0.2.0").trim(),c.prefix??24);}
      else if(c.kind==="Страна"){missing="страны назначения";if(flow.country)ok=flow.country===(c.country??"Финляндия");}
      else if(c.kind==="Программа"){missing="владельца соединения";if(flow.app && flow.ownerKnown!==false)ok=(rule.apps||[]).some(a=>a.split(" · ")[0]===flow.app);}
      else if(host)ok=host===pattern || (rule.kind==="suffix" && host.endsWith("."+pattern));
      if(c.include==="Исключить" && ok!==null)ok=!ok;
      if(c.second){const match=flow.proto===(c.proto??"TCP");if(c.join==="Любой (ИЛИ)"?match:!match)ok=match;}
      if(ok===null)return {rule:null,label:"Не хватает "+missing};
      if(ok)return {rule,label:targets[rule.target]};
    }
    return { rule: null, label: "Совпадений нет" };
  }
  const copy = value => JSON.parse(JSON.stringify(value));
  return { initial, targets, flows, evidence, ports, issues, simulate, effectivePort, hostname, address, ipNumber, ruleDescription, copy };
})();
