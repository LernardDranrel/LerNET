// Export the stationary well and the two thumb finishes from the approved atlas, in register.
// node switch-skin.cjs /path/to/setting-switch.png
const fs = require("node:fs");
const os = require("node:os");
const path = require("node:path");
const assert = require("node:assert/strict");
let playwright;
try { playwright = require("playwright"); } catch {
  playwright = require(path.join(os.homedir(), ".cache/codex-runtimes/codex-primary-runtime/dependencies/node/node_modules/playwright"));
}

async function main(output) {
  const atlas = path.resolve(__dirname, "../v1.2.0");
  const source = fs.readFileSync(path.join(atlas, "index.html"), "utf8");
  const sheets = [...source.matchAll(/<link rel="stylesheet" href="([^"]+)"/g)]
    .map(match => fs.readFileSync(path.join(atlas, match[1]), "utf8"));
  sheets.push(fs.readFileSync(path.join(__dirname, "panel.css"), "utf8"));
  const chrome = playwright.chromium;
  const executablePath = [process.env.LERNET_BROWSER, chrome.executablePath(),
    "C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe","C:/Program Files/Google/Chrome/Application/chrome.exe"]
    .find(file => file && fs.existsSync(file));
  const browser = await chrome.launch({executablePath, headless: true, args: ["--disable-background-networking", "--disable-sync"]});
  try {
    const page = await browser.newPage({offline: true, deviceScaleFactor: 4, viewport: {width: 860, height: 300},
      colorScheme: "dark", reducedMotion: "reduce"});
    const row = (layer, checked) => '<label class="toggle '+layer+'"><input type="checkbox" '+(checked?'checked':'')+
      '><span class="switch-well"><i></i></span></label>';
    await page.setContent('<style>'+sheets.join("\n")+`
      html, body { background:transparent!important; margin:0; }
      #strip { position:absolute; left:12px; top:12px; display:grid; width:max-content; }
      #strip .toggle { min-height:0; display:block; overflow:hidden; }
      #strip input { display:none; }
      .bed .switch-well>i { visibility:hidden; }
      .face .switch-well { border-color:transparent; background:transparent; box-shadow:none; }
      .face .switch-well::before, .face .switch-well::after { visibility:hidden; }
    </style><div id="strip">`+row("bed",false)+row("face",false)+row("face",true)+'</div>');
    const metrics = await page.locator(".face .switch-well").evaluateAll(wells => wells.map(well => {
      const {width,height} = well.getBoundingClientRect();
      const {a,b,c,d,e,f} = new DOMMatrixReadOnly(getComputedStyle(well.firstElementChild).transform);
      return [width,height,a,b,c,d,e,f];
    }));
    assert.deepEqual(metrics, [[62,29,1,0,0,1,0,0],[62,29,1,0,0,1,26,0]]);
    // Both finishes start on the left. The native control translates the selected finish along the guide.
    await page.addStyleTag({content: "#strip .face .switch-well>i { transform:none; }"});
    await page.locator("#strip").screenshot({path: output, omitBackground: true});
  } finally { await browser.close(); }
}
main(process.argv[2]).catch(error => { console.error(error); process.exitCode = 1; });
