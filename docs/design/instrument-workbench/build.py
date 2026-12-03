"""Pack the offline review workspace from the canonical route map and the Blender photographs."""
import argparse
import base64
import io
import json
from pathlib import Path
import re
import subprocess
from PIL import Image

here = Path(__file__).resolve().parent
repo = here.parents[2]
original = here.parent / "v1.2.0"
parser = argparse.ArgumentParser()
parser.add_argument("renders", type=Path)
parser.add_argument("output", type=Path)
parser.add_argument("--node", default="node")
parser.add_argument("--native",type=Path)
args = parser.parse_args()
args.output.mkdir(parents=True, exist_ok=True)

def read(path):
    return path.read_text(encoding="utf-8-sig")

source = read(original / "index.html")
scripts = re.findall(r'<script defer src="([^"]+)"></script>', source)
styles = re.findall(r'<link rel="stylesheet" href="([^"]+)">', source)
base = (read(original / "map.js") + read(original / "screen-content.js")
    + "const document={addEventListener(){}};" + read(here / "workbench.js")
    + "process.stdout.write(JSON.stringify({screens:designMap.screens,states:designMap.states}))")
maps = json.loads(subprocess.run([args.node,"-"],input=base.encode(),stdout=subprocess.PIPE,check=True).stdout)
groups = [
    ("Подключение", "profile welcome expert expert-entry permission conflict runtime stop switch-profile path"),
    ("Библиотека","library folder folder-tools profile-actions profile-name profile-delete folder-form folder-move folder-delete subscription import import-review archive folder-policy country-priority"),
    ("Редакторы","profile-details profile-edit dns-editor config-preview extensions expert-dns expert-health"),
    ("Маршрутизация","routes graph rule-editor conditions apps targets redirect templates exits exit-detail channel external corporate-exit expert-adapters expert-safety lifecycle health simulate apply"),
    ("Диагностика","traffic flow recorded packets events journal network adapters programs system-routes dns-os filters device system-events changes sources export"),
    ("Настройки","settings defaults vpn-apps recovery logging integration system-control edge-signal protection proxy appearance optics updates update-progress")
]
membership={id:title for title,items in groups for id in items.split()}
assert {s["id"] for s in maps["screens"]}==membership.keys()
for row in maps["screens"]:
    row["group"]=membership[row["id"]]

assets={}
for path in sorted(args.renders.glob("*.png")):
    with Image.open(path) as im:
        data=io.BytesIO()
        im.save(data,format="WEBP",quality=88,method=5,exact=True)
        assets[path.stem]="data:image/webp;base64,"+base64.b64encode(data.getvalue()).decode()
required={f"radio-{i}" for i in range(7)} | set("power-neutral power-neutral-8 deck deck-7 deck-12 deck-17 deck-28 deck-34 lever lever-6 lever-12 lever-18 drums drums-6 drums-11 folder folder-14 board folio jack meter meter-0 meter-24 knob slot carrier reel drum mini-cartridge".split())
missing=required-assets.keys()
if missing:parser.error("Missing Blender photographs: "+", ".join(sorted(missing)))
icon = "data:image/png;base64," + base64.b64encode((original/"lernet.png").read_bytes()).decode()
head = re.sub(r'<meta http-equiv="Content-Security-Policy"[^>]+>', '', source)
head = re.sub(r'\s*<script defer src="[^"]+"></script>|\s*<link rel="stylesheet" href="[^"]+">', '', head)
head = head.replace('"lernet.png"', '"'+icon+'"').replace("LerNET 1.2.0</span>","LerNET · Световод</span>")
css="\n".join(read(original/p) for p in styles)+"\n"+read(here/"panel.css")
dynamic_css="const parts=document.createElement('style');parts.textContent=':root{'+Object.entries(window.workbenchMedia).map(([k,v])=>'--part-'+k+':url('+v+')').join(';')+'}';document.head.append(parts);"
head=head.replace("</head>","<!--WORKBENCH_BOOT--><style>"+css+"</style><script>"+dynamic_css+"</script></head>")
js=[]
for p in scripts:
    if p=="workspace.js": js.append(read(here/"workbench.js"))
    js.append(read(original/p))
document=head.replace("</body>","\n".join("<script>"+s.replace("</script","<\\/script")+"</script>" for s in js)+"</body>")
feel=[
 ("Подключение и смена кассеты","Кнопка сохраняет диаметр во всех состояниях. Состояние видно по кольцу и надписи. На бумаге остаются имя и протокол. Замер и фактический выход занимают постоянные ячейки под слотом.","На сенсорном устройстве сравнить читаемость бумаги и ЖК на ярком свету. При нескольких быстрых заменах важнее сразу увидеть последний выбранный источник."),
 ("Библиотека в двух режимах","При переносе линия обозначает место между строками. Подсвеченная папка принимает конфиг внутрь. Меню у объекта оставляет тот же путь для клавиатуры. Эксперт сохраняет доступ к импорту и собственной папке.","Проверить длинный перенос между двумя далёкими папками со 100–300 конфигами. Поиск назначения в диалоге переноса экономит прокрутку."),
 ("Постоянный туннель","У рычага есть упоры. Его положение читается сбоку от надписи. Лампа получает состояние сеанса отдельно от движения руки. Корпус сохраняет контраст, пока идёт остановка.","Проверить точность движения большого пальца одной рукой. Высоту физической рукояти ограничивает место для правил под пультом."),
 ("Адрес и редакторы","Четыре барабана вращаются вокруг горизонтальных осей. На соседних гранях виден следующий шаг. Строковый ввод, вставка и стрелки клавиатуры сохраняют быстрый ввод целого адреса.","Для ввода длинных диапазонов проверить скорость набора с клавиатуры. На границах 0 и 255 нужен хорошо различимый упор."),
 ("Монтаж и маршруты","У маршрутов две клавиши. В списке меняется приоритет правил. На плате можно передвинуть узел, выбрать правило или сменить выход. В составном условии видны операторы и группы. Световой индикатор, подписи и форма выводов помогают прочитать ветвление.","На схемах с десятками узлов проверить пересечения проводов и возврат к выделенному узлу. В узком окне точнее выбирать выход в списке."),
 ("Трафик и отчёт","Закладки удерживают место внутри снимка. Поиск охватывает все разделы. Из строки можно перейти к источнику или записанному правилу. Исторический замер подписан отдельно.","На настоящих больших снимках измерить время от обнаружения сбоя до основания вывода. Яркие отметки стоит оставлять только у отклонений."),
 ("Система и доступность","В рабочем атласе действия выполняются на учебных данных. Системное уведомление и ограничение доступа различаются по платформе. Краевой индикатор раскрывается касанием. При сокращённом движении доступна та же информация.","На физическом Android проверить доступность с TalkBack, системный размер шрифта, поведение шторки и разрешение на показ поверх окон. Это отдельная проверка от визуального макета.")
]
bundle=dict(**maps,groups=[name for name,_ in groups],document=document,media=assets,feel=feel)
bundle["native"]=[]
if args.native:
    for entry in json.loads((args.native/"manifest.json").read_text(encoding="utf-8")):
        with Image.open(args.native/entry["file"]) as shot:
            shot.thumbnail((1440,1600),Image.Resampling.LANCZOS)
            data=io.BytesIO()
            shot.convert("RGB").save(data,format="WEBP",quality=89,method=4)
        bundle["native"].append({**entry,"image":"data:image/webp;base64,"+base64.b64encode(data.getvalue()).decode()})
packed=json.dumps(bundle,ensure_ascii=False,separators=(",",":")).replace("<","\\u003c")
(args.output/"LerNET-workbench.html").write_text(read(here/"viewer.html").replace("__BUNDLE__",packed),encoding="utf-8")
print(len(maps["screens"]),"screens;",len(assets),"Blender plates; HTML",(args.output/"LerNET-workbench.html").stat().st_size)
