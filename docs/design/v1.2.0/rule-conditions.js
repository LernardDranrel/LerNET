// The editor and offline simulator share one expression. Values in each block are alternatives.
const ruleConditions = (() => {
  const all="Все (И)", any="Любой (ИЛИ)";
  const kindDefaults={
    "Домен":{domain:"office.example",match:"Домен и поддомены"},
    "IP-сеть":{ip:"192.0.2.0",prefix:"24"}, "Страна":{country:"Финляндия"},
    "Частная сеть":{}, "Программа":{app:""}, "Транспорт":{proto:"TCP"}
  };
  const value=kind=>({...kindDefaults[kind],include:"Включить"});
  const block=(kind="Домен")=>({kind,values:[value(kind)]});
  function read(rule){
    if(rule.conditions?.blocks)return rule.conditions;
    return {join:any,blocks:[{kind:"Домен",values:[{...value("Домен"),domain:rule.host,match:rule.kind==="exact"?"Точно":"Домен и поддомены"}]}]};
  }
  function edit(rule){
    if(!rule.conditions?.blocks)rule.conditions=read(rule);
    return rule.conditions;
  }
  function summary(kind,v){
    const text=kind==="Домен"?v.domain+(v.match==="Точно"?" · точно":" и поддомены"):
      kind==="IP-сеть"?v.ip+"/"+v.prefix:kind==="Страна"?v.country:kind==="Транспорт"?v.proto:
      kind==="Частная сеть"?"Частный адрес":v.app||"Выберите программу";
    return (v.include==="Исключить"?"кроме ":"")+text;
  }
  function describe(rule){
    if(rule.kind==="default")return "Если предыдущие правила не подошли";
    const expr=read(rule);
    return expr.blocks.map(b=>{
      const entries=b.values.map(v=>summary(b.kind,v)).join(" или ");
      return b.values.length>1&&expr.blocks.length>1?"("+entries+")":entries;
    }).join(expr.join===all?" и ":" или ");
  }
  function problems(rule,api){
    if(rule.kind==="default")return [];
    return read(rule).blocks.flatMap((b,i)=>b.values.flatMap((v,j)=>{
      let field, message;
      if(b.kind==="Домен" && (!api.hostname(v.domain.trim()) || /^[\d.]+$/.test(v.domain.trim()))){
        field="host";message="Введите имя домена, например office.example.";
      }else if(b.kind==="IP-сеть"){
        const addr=api.ipNumber(v.ip.trim());
        if(!addr){field="ip";message="Введите адрес IPv4 или IPv6.";}
        else if(!/^\d+$/.test(String(v.prefix))||Number(v.prefix)>addr.bits){field="prefix";message="Длина префикса должна быть от 0 до "+addr.bits+".";}
      }else if(b.kind==="Программа"&&!v.app){field="app";message="Выберите программу.";}
      return message?[{id:rule.id,field,message,block:i,value:j}]:[];
    }));
  }
  function combine(parts,isAnd){
    const decisive=parts.find(p=>p.ok===!isAnd);
    return decisive||parts.find(p=>p.ok===null)||{ok:isAnd};
  }
  function evaluate(rule,flow,api){
    if(rule.kind==="default")return {ok:true};
    const expr=read(rule);
    return combine(expr.blocks.map(b=>combine(b.values.map(v=>{
      let observed, match, missing;
      switch(b.kind){
        case "IP-сеть": observed=flow.ip;missing="адреса назначения";match=()=>api.inNetwork(observed,v.ip,v.prefix);break;
        case "Частная сеть": observed=flow.ip;missing="адреса назначения";match=()=>
          [["10.0.0.0",8],["172.16.0.0",12],["192.168.0.0",16],["fc00::",7]].some(([ip,bits])=>api.inNetwork(observed,ip,bits));break;
        case "Страна": observed=flow.country;missing="страны назначения";match=()=>observed===v.country;break;
        case "Программа": observed=flow.ownerKnown===false?null:flow.app;missing="владельца соединения";match=()=>v.app.split(" · ")[0]===observed;break;
        case "Транспорт": observed=flow.proto;missing="транспорта";match=()=>observed===v.proto;break;
        default: observed=flow.host?.toLowerCase();missing="домена назначения";
          match=()=>{const name=v.domain.trim().toLowerCase();return observed===name||v.match!=="Точно"&&observed.endsWith("."+name);};
      }
      return observed?{ok:match()!==(v.include==="Исключить")}:{ok:null,missing};
    }),false)),expr.join===all);
  }
  function branches(rules,depth=0,parent=null){
    return rules.flatMap(rule=>[{rule,depth,parent,siblings:rules},...branches(rule.children||[],depth+1,rule)]);
  }
  return {all,any,read,edit,value,block,describe,summary,problems,evaluate,combine,branches};
})();
