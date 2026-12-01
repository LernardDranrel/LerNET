const fs = require("node:fs");
const path = require("node:path");
const {createHash} = require("node:crypto");

const catalog = path.join(__dirname,"renders");
const destination = path.resolve(process.argv[2] || path.join(__dirname,"../LerNET-v1.2.0-light-guide-atlas.html"));
const read = name => fs.readFileSync(path.join(catalog,name),"utf8").replace(/\r\n?/g,"\n");
const dataUrl = (name,mime) => "data:"+mime+";base64,"+fs.readFileSync(path.join(catalog,name)).toString("base64");
const hash = source => "'sha256-"+createHash("sha256").update(source).digest("base64")+"'";

const manifest = JSON.parse(read("frames.js").trim().replace(/^const renderCatalog = /,"").replace(/;$/, ""));
let frames = 0;
for (const item of manifest.items) {
  delete item.href;
  for (const variant of item.variants) {
    delete variant.href;
    for (const frame of variant.frames) {
      frame.image = dataUrl(frame.image,"image/webp");
      if(frame.animation)frame.animation.image=dataUrl(frame.animation.image,"image/webp");
      frames++;
    }
  }
}

const data = JSON.stringify(manifest).replaceAll("<","\\u003c");
const style = read("catalog.css");
const script = read("catalog.js");
const logo = dataUrl("../lernet.png","image/png");
const csp = ["default-src 'none'", "script-src "+hash(script), "style-src "+hash(style), "img-src data:",
  "connect-src 'none'", "base-uri 'none'", "form-action 'none'"].join("; ");

const html = read("index.html")
  .replace(/<meta http-equiv="Content-Security-Policy"[^>]*>/,`<meta http-equiv="Content-Security-Policy" content="${csp}">`)
  .replaceAll("../lernet.png",logo)
  .replace('<link rel="stylesheet" href="catalog.css">',()=>`<style>${style}</style>`)
  .replace(/^  <script defer src="(?:frames|catalog)\.js"><\/script>\n/gm,"")
  .replace("</body>",()=>`  <script id="catalog-data" type="application/json">${data}</script>\n  <script>${script}</script>\n</body>`);

const temporary=destination+".tmp";
try {
  fs.writeFileSync(temporary,html,"utf8");
  fs.renameSync(temporary,destination);
} finally {
  fs.rmSync(temporary,{force:true});
}
console.log(JSON.stringify({file:destination,frames,bytes:Buffer.byteLength(html)}));
