"""Print the reviewed native-size screen captures. Each screen keeps its platform aspect ratio."""
from pathlib import Path
import argparse, json, math
from PIL import Image
from reportlab.pdfgen import canvas
from reportlab.lib.colors import HexColor
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont

parser=argparse.ArgumentParser()
parser.add_argument("frames",type=Path)
parser.add_argument("renders",type=Path)
parser.add_argument("target",type=Path)
parser.add_argument("--fonts",type=Path,default=Path("C:/Windows/Fonts"))
parser.add_argument("--native",type=Path)
args=parser.parse_args()
catalog=json.loads((args.frames/"spec.json").read_text(encoding="utf-8"))
coverage=json.loads((args.frames/"coverage.json").read_text(encoding="utf-8"))
assert not coverage["errors"] and not coverage["network"]
for name,file in (("UI","segoeui.ttf"),("Strong","segoeuib.ttf"),("Mono","consola.ttf")):
    pdfmetrics.registerFont(TTFont(name,str(args.fonts/file)))
c=canvas.Canvas(str(args.target),pagesize=(536,688),pageCompression=1)
c.setTitle("LerNET · Световод · Рабочий атлас")
c.setAuthor("LerNET")
bg="#142021";ink="#f0ebdc";muted="#b7c8be";accent="#b1dbc1";paper="#dcca9c";rule="#4a6154"
w=h=0
def page(size,bookmark=None,outline=None,level=0):
    global w,h
    w,h=size;c.setPageSize((w,h));c.setFillColor(HexColor(bg));c.rect(0,0,w,h,fill=1,stroke=0)
    if bookmark:c.bookmarkPage(bookmark)
    if outline:c.addOutlineEntry(outline,bookmark,level=level,closed=True)
def write(x,y,s,size=12,font="UI",color=ink):
    t=c.beginText(x,y);t.setFont(font,size);t.setFillColor(HexColor(color));t.textOut(str(s));c.drawText(t)
def fit(x,y,s,width,size=18,color=ink):
    while size>9 and pdfmetrics.stringWidth(s,"Strong",size)>width:size-=.4
    write(x,y,s,size,"Strong",color)
def para(x,y,s,width,size=12,leading=17,color=ink):
    line=""
    for word in s.split():
        trial=(line+" "+word).strip()
        if line and pdfmetrics.stringWidth(trial,"UI",size)>width:
            write(x,y,line,size,"UI",color);line=word;y-=leading
        else:line=trial
    if line:write(x,y,line,size,"UI",color)
    return y-leading
def horizontal(y):
    c.setLineWidth(.6);c.setStrokeColor(HexColor(rule));c.line(20,y,w-20,y)
def link(label,anchor,x,y,width):
    write(x,y,label,11,"Strong",accent);c.linkRect("",anchor,(x,y-5,x+width,y+13),relative=0,thickness=0)
def pic(path,x,y,width,height):
    with Image.open(path) as im: iw,ih=im.size
    ratio=min(width/iw,height/ih);sw,sh=iw*ratio,ih*ratio
    c.drawImage(str(path),x+(width-sw)/2,y+(height-sh)/2,width=sw,height=sh,mask="auto")
def footer(anchor="index0",label="К указателю"):
    horizontal(30);link(label,anchor,20,13,105)
    write(w-46,13,str(c.getPageNumber()),10,"Mono",muted)
def end():c.showPage()

size=(536,688)
page(size,"cover","Световод")
write(24,h-42,"LerNET",21,"Strong",accent)
write(22,h-110,"Световод",55,"Strong")
write(24,h-145,"Рабочий атлас · Windows и Android",20)
pic(args.renders/"assembly.png",2,194,w-4,318)
total=len(catalog["screens"]);states=len(coverage["all"]);frames=[s for s in coverage["all"] if s["file"]]
summary=f"{total} экранов на каждой платформе. {len(frames)} кадров показывают работу с папкой, таймаут, остановку и сложные условия."
if args.native: summary+=" Раздел «В сборке» содержит снимки рабочего интерфейса."
para(24,166,summary,w-48,13,20)
link("Указатель", "index0",24,60,90);link("Механика", "mechanics",150,60,90);link("Разбор", "feel0",271,60,80)
if args.native:link("В сборке","native0",386,60,90)
end()
groups=list(dict.fromkeys(s["group"] for s in catalog["screens"]))
ordered=[s for g in groups for s in catalog["screens"] if s["group"]==g]
for i in range(math.ceil(len(ordered)/22)):
    page(size,"index"+str(i),"Указатель "+str(i+1))
    write(23,h-42,"Указатель экранов",23,"Strong")
    write(23,h-64,"Выберите платформу в строке экрана.",12,"UI",muted)
    y=h-100
    for s in ordered[i*22:(i+1)*22]:
        fit(24,y,s["title"],293,14)
        for j,(p,txt) in enumerate((("windows","Windows"),("android","Android"))):
            link(txt,p+"_"+s["id"],342+j*86,y,70)
        c.setStrokeColor(HexColor(rule));c.line(24,y-6,w-25,y-6);y-=23.7
    if i+1<math.ceil(len(ordered)/22):link("Дальше →","index"+str(i+1),24,42,100)
    footer("cover","К обложке");end()

page(size,"mechanics","Предметная съёмка")
write(22,h-42,"Предметная съёмка",25,"Strong")
write(22,h-65,"Blender · ортографическая камера",12,"UI",muted)
plates=[("deck","Кассета"),("lever","Рубильник"),("drums","Барабаны IPv4"),("folder","Папка"),("board","Логическая плата"),("meter-24","Измеритель задержки"),("jack","Коммутация"),("folio","Отчёт"),("knob","Селектор")]
for n,(stem,title) in enumerate(plates):
    x=20+n%3*167;y=h-230-n//3*172
    pic(args.renders/(stem+".png"),x,y,155,128);write(x+4,y-15,title,11,"Strong",paper)
link("Клавиши приёмника →","keyboard",24,65,160)
footer();end()
page(size,"keyboard","Клавиши приёмника")
write(22,h-45,"Клавиши приёмника",25,"Strong")
para(24,h-70,"Выбранная клавиша остаётся в нижнем упоре. При смене раздела прежняя поднимается. Корпус и границы нажатия остаются на месте.",w-48,12,17,muted)
for row,(label,left,right) in enumerate([("Список",6,0),("Смена представления",3,3),("Схема",0,6)]):
    y=h-158-row*151
    write(24,y+22,label,15,"Strong",ink)
    for column,(name,depth) in enumerate([("Список",left),("Схема",right)]):
        x=45+column*230
        pic(args.renders/f"radio-{depth}.png",x,y-80,212,106)
        c.setFont("Strong",15);c.setFillColor(HexColor("#252923"))
        c.drawCentredString(x+106,y-15-depth*1.6,name)
footer();end()
page(size,"motion","Фазы механизмов")
write(22,h-45,"Ход и фиксация",25,"Strong")
for n,(label,stems,explain) in enumerate([
 ("Замена кассеты",["deck","deck-7","deck-17","deck-34"],"Кулачки освобождают носитель. После посадки замки возвращаются в рабочее положение."),
 ("Рубильник",["lever","lever-6","lever-12","lever-18"],"Рукоять вращается на закреплённой оси. Текущее состояние подтверждает отдельная лампа."),
 ("Октет IPv4",["drums","drums-6","drums-11"],"На последнем барабане грань 53 уходит от зрителя, затем в рабочем окне фиксируется 54.")]):
    y=h-99-n*177;write(24,y,label,17,"Strong",accent)
    cell=(w-44)/len(stems)
    for k,name in enumerate(stems):pic(args.renders/(name+".png"),22+k*cell,y-100,cell-4,91)
    para(24,y-119,explain,w-50,11,15,muted)
footer();end()
for i in range(2):
    page(size,"feel"+str(i),"Разбор управления "+str(i+1))
    write(22,h-43,"Как ощущается управление",22,"Strong");y=h-82
    for title,gesture,cost in catalog["feel"][i*4:(i+1)*4]:
        write(23,y,title,15,"Strong",paper);y-=23;y=para(23,y,gesture,w-50,11.2,15)
        y=para(23,y-3,cost,w-50,10.6,14,muted)-20
    footer();end()
statesBy={(r["p"],r["id"],r["v"]):r for r in frames}
for p,pl in (("android","Android"),("windows","Windows")):
    for s in ordered:
        for v in s["variants"]:
            cap=statesBy.get((p,s["id"],v))
            if cap is None:continue
            base=p+"_"+s["id"];dest=base if v=="ready" else base+"_"+v
            png=args.frames/cap["file"]
            with Image.open(png) as im:iw,ih=im.size
            pw=408 if p=="android" else 860
            ph=pw*(ih/iw)+88
            first=p== "android" and s==ordered[0] and v=="ready"
            page((pw,ph),dest)
            if s==ordered[0] and v=="ready":c.addOutlineEntry(pl,dest,0,closed=True)
            if v=="ready":c.addOutlineEntry(s["title"],dest,1,closed=True)
            write(15,ph-17,pl+"  /  "+s["group"],10,"Strong",accent)
            fit(15,ph-40,s["title"],pw-30,18 if p=="android" else 23)
            if v!="ready":write(15,ph-54,catalog["states"][v],9.5,"UI",paper)
            pic(png,3,33,pw-6,ph-93)
            footer()
            if v=="ready":
                other="windows" if p=="android" else "android"
                link("Windows" if p=="android" else "Android",other+"_"+s["id"],pw/2-20,13,70)
            end()
if args.native:
    for n,item in enumerate(json.loads((args.native/"manifest.json").read_text(encoding="utf-8"))):
        source=args.native/item["file"]
        with Image.open(source) as im:iw,ih=im.size
        pw=408 if iw<ih else 860;ph=pw*ih/iw+79
        dest="native"+str(n)
        page((pw,ph),dest)
        if n==0:c.addOutlineEntry("Кадры локальной сборки",dest,0,closed=True)
        c.addOutlineEntry(item["title"],dest,1,closed=True)
        write(14,ph-18,"Локальная сборка · тестовая библиотека",10,"Strong",accent)
        fit(14,ph-42,item["title"],pw-30,20)
        pic(source,3,33,pw-6,ph-85)
        footer();end()
c.save()
print(len(frames),"screen photographs;",c.getPageNumber()-1,"pages")
