// Executed in the browser so that wrapped Cyrillic text is measured in the actual font.
module.exports = function letteringIssues() {
  const issues = [];
  const visible = el => el.getClientRects().length && getComputedStyle(el).visibility === "visible" && !el.closest("[inert]");
  const root = document.querySelector("dialog[open]") || document.body;
  const keys = root.querySelectorAll(".action,.minor,.seg button,.work-tabs button,.app-mode button,.number-key,.library-filter button,.dns-source-band button,.panel-command,.spring-end,.address-mode");
  function checkText(el, box, gutterX, gutterTop, gutterBottom, checkWords=false) {
    const walker = document.createTreeWalker(el, NodeFilter.SHOW_TEXT);
    const range = document.createRange();
    for (let node = walker.nextNode(); node; node = walker.nextNode()) {
      if (!node.textContent.trim() || node.parentElement.closest('[aria-hidden="true"]')) continue;
      range.selectNodeContents(node);
      for (const rect of range.getClientRects()) {
        if (!rect.width || !rect.height) continue;
        if (rect.left < box.left + gutterX - 1 || rect.right > box.right - gutterX + 1 ||
            rect.top < box.top + gutterTop - 1 || rect.bottom > box.bottom - gutterBottom + 1) {
          issues.push(el.className + " «" + node.textContent.trim() + "»");
          break;
        }
      }
      if (checkWords) for (const word of node.textContent.matchAll(/[А-Яа-яЁёA-Za-z]{4,}/g)) {
        range.setStart(node,word.index);range.setEnd(node,word.index + word[0].length);
        const lines=[...range.getClientRects()].filter(rect=>rect.width > 0);
        if (lines.length > 1 && lines.some(line=>line.width < parseFloat(getComputedStyle(el).fontSize)*1.12)) {
          issues.push("разрыв слова «" + word[0] + "» в команде «" + el.textContent.trim() + "»");
        }
      }
    }
  }
  for (const key of keys) {
    if (!visible(key)) continue;
    const face = getComputedStyle(key, "::after");
    const inset = prop => face.content === "none" ? 0 : parseFloat(face[prop]) || 0;
    const box = key.getBoundingClientRect();
    checkText(key, {left:box.left + inset("left"), right:box.right - inset("right"),
      top:box.top + inset("top"), bottom:box.bottom - inset("bottom")}, 4, 2, 2, true);
  }
  for (const el of root.querySelectorAll(".session, .session-readout, .lever-copy, .panel-jack, .grid-row, .canvas-node, .patch-jack, .source-ticket, .selector-value, .cartridge-name, .module-port, .dialog-heading, .row-copy, .bench-label, .cassette-meter, .logic-chip, .board-key, .file-tab, .register-record")) {
    if (!visible(el)) continue;
    const box=el.getBoundingClientRect().toJSON();
    if(el.matches(".cassette-bay .paper-label") && el.scrollHeight>el.clientHeight){
      box.top-=el.scrollTop;
      box.bottom=box.top+el.scrollHeight;
    }
    checkText(el, box, el.matches(".row-copy,.dialog-heading") ? 0 : 2, 1, 1);
  }
  for(const field of root.querySelectorAll(".display-field")){
    if(!visible(field))continue;
    const box=field.getBoundingClientRect(), digits=field.querySelector("b"), bounds=digits.getBoundingClientRect();
    checkText(field.querySelector("small"),box,0,0,0);
    if(bounds.left<box.left-1 || bounds.right>box.right+1)issues.push("показания за пределами поля ЖК");
    const left=bounds.left-digits.scrollLeft;
    checkText(digits,{left,right:left+digits.scrollWidth,top:bounds.top,bottom:bounds.bottom},0,0,0);
  }
  for (const select of root.querySelectorAll(".selector-field select")) {
    if (visible(select) && select.previousElementSibling.textContent !== (select.selectedOptions[0]?.label || "")) {
      issues.push("selector label " + select.id);
    }
  }
  for(const key of root.querySelectorAll(".panel-command")){
    if(!visible(key))continue;
    const box=key.getBoundingClientRect();
    for(const [sibling,before] of [[key.previousElementSibling,true],[key.nextElementSibling,false]]){
      if(!sibling || !visible(sibling))continue;
      const bounds=sibling.getBoundingClientRect();
      if((before?box.top-bounds.bottom:bounds.top-box.bottom)<11)issues.push("отступ у «"+key.textContent+"»");
    }
  }
  for(const wheel of root.querySelectorAll(".octet-dial")){
    if(!visible(wheel))continue;
    const field=wheel.querySelector("input"), upper=wheel.querySelector(".prev"), lower=wheel.querySelector(".next");
    const box=field.getBoundingClientRect();
    if(upper.getBoundingClientRect().bottom>box.top || lower.getBoundingClientRect().top<box.bottom)issues.push("перекрытие граней "+field.id);
    if(field.value.length<=3 && field.scrollWidth>field.clientWidth+1)issues.push("цифры не помещаются "+field.id);
  }
  for (const el of root.querySelectorAll(".topbar,.dialog-heading,.work-tabs,.spring-unit,.address-tools")) {
    if (!visible(el)) continue;
    const children = [...el.children].filter(visible).map(child => ({child, box:child.getBoundingClientRect()}));
    for (let i=0; i<children.length; i++) for (const other of children.slice(i+1)) {
      const {child, box} = children[i];
      if (Math.min(box.right,other.box.right) - Math.max(box.left,other.box.left) > 1 &&
          Math.min(box.bottom,other.box.bottom) - Math.max(box.top,other.box.top) > 1) {
        issues.push("overlap " + child.className + " / " + other.child.className);
      }
    }
  }
  return [...new Set(issues)];
};
