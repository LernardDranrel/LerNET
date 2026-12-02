from pathlib import Path
import sys
import hashlib
from pypdf import PdfReader, PdfWriter
from reportlab.pdfgen.canvas import Canvas
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
from reportlab.lib.colors import HexColor
from PIL import Image

root=Path.cwd()
assets=root/'packages'
main=assets/'LerNET-1.2.1-comparison.pdf'
pages=root/'device-pages.pdf'
pdfmetrics.registerFont(TTFont('Sans','/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf'))
pdfmetrics.registerFont(TTFont('Bold','/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf'))
c=Canvas(str(pages),pagesize=(560,800)); captions=[]
def draw(title,body,items):
    c.setFillColor(HexColor('#131c20'));c.rect(0,0,560,800,stroke=0,fill=1)
    c.setFillColor(HexColor('#9cdbbc'));c.setFont('Bold',10);c.drawString(32,761,'LerNET   /   УСТАНОВЛЕННЫЕ СБОРКИ')
    c.setFillColor(HexColor('#edf1e8'));c.setFont('Bold',22);c.drawString(32,714,title)
    c.setFont('Sans',11)
    for i,line in enumerate(body):c.drawString(32,685-i*16,line)
    wide=len(items)==2 and 'Windows' in title
    for i,(label,path) in enumerate(items):
        if wide:x,y,w,h=32,626-i*292,496,270
        elif len(items)==1:x,y,w,h=32,623,496,552
        else:x,y,w,h=32+i*253,623,243,552
        c.setFillColor(HexColor('#9cdbbc'));c.setFont('Bold',10);c.drawString(x,y,label)
        with Image.open(path) as im: iw,ih=im.size
        s=min(w/iw,h/ih)
        c.drawImage(str(path),x+(w-iw*s)/2,y-14-ih*s,iw*s,ih*s)
    c.setFillColor(HexColor('#b9cac5'));c.setFont('Sans',9);c.drawString(32,24,'Снимки с изолированной машины при проверке установщиков')
    c.showPage();captions.append(title)
android=root/'signed-android-screens'
if sys.argv[1]=='true':
    draw('Обновление на Android', ['Установлен подписанный APK 1.2.0. В нём создан тестовый профиль.',
         'Поверх установлен APK 1.2.1. Профиль, UID и дата первой установки сохранены.'],
         [('1.2.0',android/'android-before-upgrade.png'),('1.2.1',android/'android-after-upgrade.png')])
    draw('Быстрые действия Android', ['Системная шторка и боковой индикатор при проверке подписанной 1.2.1.'],
        [('Уведомление',android/'android-system-notification.png'),('Боковая панель',android/'android-system-edge-status.png')])
windows=root/'installed-windows'
win=[windows/'windows-1.2.0.png',windows/'windows-1.2.1.png']
if all(p.exists() for p in win):
    draw('Обновление на Windows',['Окно приложения было снято с установленных версий на одном стенде.',
        'При обновлении сохранились выбранный профиль и автоматическая папка.'],list(zip(['1.2.0','1.2.1'],win)))
if captions:
    c.save()
    old=PdfReader(main);writer=PdfWriter(clone_from=str(main));start=len(old.pages)
    writer.append(str(pages),import_outline=False)
    for i,title in enumerate(captions):writer.add_outline_item(title,start+i)
    updated=assets/'comparison.tmp'
    with updated.open('wb') as f:writer.write(f)
    assert len(PdfReader(updated).pages)==start+len(captions)
    updated.replace(main)
    print('Installed screens appended:',len(captions))
else:
    print('Native screenshots were unavailable; the reviewed comparison PDF is preserved.')
manifest=assets/'SHA256SUMS-1.2.1.txt'
rows=manifest.read_text().splitlines(); expected=hashlib.sha256(main.read_bytes()).hexdigest()
manifest.write_text('\n'.join(expected+'  '+main.name if row.split()[-1]==main.name else row for row in rows)+'\n')

