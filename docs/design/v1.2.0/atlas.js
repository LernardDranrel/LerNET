(() => {
  const $ = id => document.getElementById(id);
  const params = new URLSearchParams(location.hash.slice(1));
  let selected = designMap.byId[params.get("screen")]?.id || "profile";
  let platform = params.get("platform") === "android" ? "android" : "windows";
  let variant = designMap.byId[selected].variants.includes(params.get("state")) ? params.get("state") : "ready";
  const narrow = matchMedia("(max-width:850px)");
  function setOutline(open) {
    document.querySelector(".layout").classList.toggle("hide-outline",!open);
    $("toggle-map").setAttribute("aria-expanded",String(open));
  }
  function list() {
    const query = $("find").value.toLowerCase().trim();
    $("outline-list").replaceChildren();
    for (const [group, label] of Object.entries(designMap.groups)) {
      const branch=id=>[designMap.byId[id],...designMap.screens.filter(s=>s.parent===id).flatMap(s=>branch(s.id))];
      const entries = branch(group).filter(s=>[s.title,s.purpose,s.type].join(" ").toLowerCase().includes(query));
      if(!entries.length)continue;
      const box=document.createElement("section");box.className="group";
      const title=document.createElement("h2");title.textContent=label;box.append(title);
      for(const screen of entries){
        const b=document.createElement("button");b.className="entry";b.type="button";b.dataset.screen=screen.id;b.textContent=screen.title;
        b.dataset.depth=String(designMap.path(screen.id).length);b.title=designMap.path(screen.id).map(s=>s.title).join(" › ");
        if(screen.id===selected)b.setAttribute("aria-current","page");
        b.onclick=()=>{selected=screen.id;variant="ready";refresh(true);if(narrow.matches)setOutline(false);};
        box.append(b);
      }
      $("outline-list").append(box);
    }
    if(!$("outline-list").children.length)$("outline-list").textContent="Экраны по запросу не найдены.";
  }
  function url(){return "index.html?platform="+platform+"#"+selected+(variant==="ready"?"":"?state="+variant);}
  function refresh(load) {
    const screen=designMap.byId[selected];
    list();
    $("variant").replaceChildren(...screen.variants.map(s=>new Option(designMap.states[s],s,false,s===variant)));
    $("variant").disabled=screen.variants.length===1;
    document.querySelectorAll("[data-platform]").forEach(b=>b.setAttribute("aria-pressed",String(b.dataset.platform===platform)));
    document.querySelector(".stage").classList.toggle("android",platform==="android");
    $("ancestry").textContent=designMap.path(selected).map(s=>s.title).join(" › ");
    $("panel-type").textContent=screen.type;
    $("open-full").href=url();
    history.replaceState(null,"","#"+new URLSearchParams({screen:selected,platform,state:variant}));
    if(load)$("preview").src=url();
  }
  document.querySelector(".platform").onclick=e=>{if(e.target.dataset.platform){platform=e.target.dataset.platform;refresh(true);}};
  $("variant").onchange=e=>{variant=e.target.value;refresh(true);};
  $("find").oninput=list;
  $("toggle-map").onclick=()=>setOutline($("toggle-map").getAttribute("aria-expanded")!=="true");
  window.addEventListener("message",e=>{
    if(e.source!==$("preview").contentWindow || e.data?.kind!=="lernet-design" || !designMap.byId[e.data.screen])return;
    selected=e.data.screen;variant=designMap.byId[selected].variants.includes(e.data.variant)?e.data.variant:"ready";refresh(false);
  });
  setOutline(!narrow.matches);refresh(true);
})();
