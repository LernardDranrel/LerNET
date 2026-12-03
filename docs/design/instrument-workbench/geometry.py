"""Blender 4.5 / Cycles. Build the editable instrument and photograph its working parts.
Run: blender -b -t 4 --python geometry.py -- OUTPUT_DIRECTORY
Coordinates are in centimetres. Z is the face normal, the drum and lever axles run along X.
"""
import bpy
import math
import sys
from pathlib import Path
from mathutils import Vector

out = Path(sys.argv[sys.argv.index("--") + 1]).resolve()
out.mkdir(parents=True, exist_ok=True)
bpy.ops.object.select_all(action="SELECT")
bpy.ops.object.delete(use_global=False)
scene = bpy.context.scene
scene.render.engine = "CYCLES"
scene.cycles.samples = 18
scene.cycles.use_denoising = True
scene.render.threads_mode = "FIXED"
scene.render.threads = 4
scene.render.film_transparent = True
scene.render.image_settings.file_format = "PNG"
scene.render.image_settings.color_mode = "RGBA"
scene.view_settings.view_transform = "AgX"
scene.world.color = (.23,.23,.23)

def material(name, color, metallic=0, rough=.35, texture=False, emission=0):
    m = bpy.data.materials.new(name)
    m.diffuse_color = (*color, 1)
    m.use_nodes = True
    nodes = m.node_tree.nodes
    bs = nodes.get("Principled BSDF")
    for key,v in (("Base Color",(*color,1)),("Metallic",metallic),("Roughness",rough)):
        bs.inputs[key].default_value = v
    if emission:
        bs.inputs["Emission Color"].default_value = (*color,1)
        bs.inputs["Emission Strength"].default_value = emission
    if texture:
        noise=nodes.new("ShaderNodeTexNoise")
        noise.inputs["Scale"].default_value=155
        noise.inputs["Detail"].default_value=2
        bump=nodes.new("ShaderNodeBump")
        bump.inputs["Strength"].default_value=.16
        bump.inputs["Distance"].default_value=.014
        m.node_tree.links.new(noise.outputs["Fac"],bump.inputs["Height"])
        m.node_tree.links.new(bump.outputs["Normal"],bs.inputs["Normal"])
    return m

enamel=material("Эмаль · петроль",(.032,.096,.095),.48,.29,True)
iron=material("Графит · шлифованный",(.075,.087,.088),.75,.28,True)
black=material("Бакелит",(.023,.031,.034),.22,.25,True)
rubber=material("Резина и выемки",(.006,.011,.014),.02,.58)
nickel=material("Никель · сатин",(.64,.69,.66),.92,.23,True)
brass=material("Зажимы · латунь",(.58,.34,.12),.86,.28,True)
paper=material("Этикетка · волокно",(.86,.735,.49),.06,.54,True)
pale=material("Шкала · кость",(.87,.86,.69),.15,.38)
blue=material("Колодка · холодная эмаль",(.075,.22,.28),.48,.25)
amber=material("Рукоять · янтарь",(.78,.28,.038),.33,.19,True)
mint=material("Световод · связь",(.095,.88,.57),.22,.22,False,1.9)
alert=material("Световод · остановка",(.93,.18,.074),.20,.26,False,1.5)
darkglass=material("Погашенный рассеиватель",(.038,.078,.073),.30,.26)
pcb=material("Паяльная маска",(.018,.114,.085),.26,.39,True)
copper=material("Медь · дорожки",(.62,.35,.13),.79,.30)
parents={}
def parent(name):
    e=bpy.data.objects.new(name, None)
    scene.collection.objects.link(e)
    parents[name]=e
    return e
def finish(obj,name,at,mat,owner,bevel=0):
    obj.name=name
    obj.parent=owner
    obj.location=at
    obj.data.materials.append(mat)
    if bevel:
        b=obj.modifiers.new("Кромка","BEVEL")
        b.width=bevel;b.segments=4
        smooth=obj.modifiers.new("Нормали","WEIGHTED_NORMAL")
        smooth.keep_sharp=True
    return obj
def box(name,at,dims,mat,root,bevel=.075):
    bpy.ops.mesh.primitive_cube_add(size=1)
    o=bpy.context.object
    for v in o.data.vertices:
        v.co.x*=dims[0];v.co.y*=dims[1];v.co.z*=dims[2]
    return finish(o,name,at,mat,root,bevel)
def cyl(name,at,r,h,mat,root,axis="Z",verts=64):
    bpy.ops.mesh.primitive_cylinder_add(vertices=verts,radius=r,depth=h)
    o=finish(bpy.context.object,name,at,mat,root,min(h*.14,.028))
    for poly in o.data.polygons:poly.use_smooth=len(poly.vertices)==4
    if axis=="X":o.rotation_euler.y=math.pi/2
    if axis=="Y":o.rotation_euler.x=math.pi/2
    return o
def torus(name,at,r,t,mat,root,axis="Z"):
    bpy.ops.mesh.primitive_torus_add(major_segments=88,minor_segments=12,major_radius=r,minor_radius=t)
    o=finish(bpy.context.object,name,at,mat,root)
    for p in o.data.polygons:p.use_smooth=True
    if axis=="X":o.rotation_euler.y=math.pi/2
    return o
def path(name,points,width,mat,root):
    cv=bpy.data.curves.new(name,"CURVE");cv.dimensions='3D';cv.bevel_depth=width;cv.bevel_resolution=3
    sp=cv.splines.new('POLY');sp.points.add(len(points)-1)
    for p,v in zip(sp.points,points):p.co=(*v,1)
    o=bpy.data.objects.new(name,cv);scene.collection.objects.link(o);o.parent=root;cv.materials.append(mat)
    return o
def printmark(name,text,at,size,mat,root):
    cv=bpy.data.curves.new(name,'FONT');cv.body=text;cv.align_x='CENTER';cv.align_y='CENTER';cv.size=size;cv.extrude=.003;cv.bevel_depth=.001
    o=bpy.data.objects.new(name,cv);scene.collection.objects.link(o);o.parent=root;o.location=at;cv.materials.append(mat);return o
def screw(x,y,z,root,size=.115,a=.55):
    cyl("Винт · шляпка",(x,y,z),size,.075,nickel,root)
    s=box("Шлиц",(x,y,z+.04),(size*1.35,size*.23,.013),rubber,root,.009);s.rotation_euler.z=a
def mounting(root,w,h):
    box("Фланец",(0,0,.03),(w,h,.22),nickel,root,.15)
    box("Порошковая эмаль",(0,0,.15),(w-.10,h-.10,.20),enamel,root,.12)
    for x in (-1,1):
        for y in (-1,1):screw(x*(w/2-.23),y*(h/2-.23),.28,root,.085,x*.4+y*.15)
def hinge(name,at,p):
    o=bpy.data.objects.new(name,None);scene.collection.objects.link(o);o.parent=p;o.location=at;return o

power=parent("Пуск")
cyl("Уплотнение",(0,0,.14),1.49,.32,rubber,power)
cyl("Точёный обод",(0,0,.33),1.44,.32,nickel,power)
for i in range(4):torus("Риски обработки",(0,0,.496),1.24+i*.055,.008,iron,power)
torus("Фаска",(0,0,.50),1.24,.037,nickel,power)
lens=torus("Кольцевой световод",(0,0,.525),1.125,.045,mint,power)
torus("Зазор клавиши",(0,0,.51),1.06,.038,rubber,power)
cap=hinge("Ход кнопки",(0,0,0),power)
cyl("Клавиша",(0,0,.54),1.025,.20,black,cap)
bpy.ops.mesh.primitive_uv_sphere_add(segments=72,ring_count=32)
glass=finish(bpy.context.object,"Выпуклая поверхность",(0,0,.62),black,cap);glass.scale=(1.017,1.017,.17)
for p in glass.data.polygons:p.use_smooth=True
arc=[]
for i in range(63):
    angle=math.radians(120+300*i/62);arc.append((.36*math.cos(angle),.36*math.sin(angle),.784))
ringline=path("Символ I/O · дуга",arc,.028,pale,cap)
post=path("Символ I/O · шток",[(0,.04,.792),(0,.48,.777)],.034,pale,cap)

deck=parent("Кассетный лоток")
mounting(deck,5.25,2.50)
box("Устье направляющих",(0,.02,.28),(4.78,1.98,.14),rubber,deck,.22)
for x in (-2.23,2.23):box("Стальная направляющая",(x,.04,.39),(.072,1.67,.17),nickel,deck,.03)
car=hinge("Выдвижная кассета",(0,0,0),deck)
box("Кассета · нижний стык",(0,0,.38),(4.39,1.81,.32),rubber,car,.16)
box("Кассета · графит",(0,0,.56),(4.32,1.73,.26),iron,car,.145)
box("Утопленная бумажная этикетка",(-.50,.02,.701),(2.93,1.29,.032),paper,car,.065)
box("Полоса этикетки",(-1.83,.03,.723),(.035,1.03,.009),copper,car,.003)
box("Черта этикетки",(-.49,-.13,.725),(2.45,.012,.008),brass,car,.002)
cyl("Окно катушки",(1.41,.03,.682),.54,.08,rubber,car)
torus("Металлический люнет",(1.41,.03,.74),.485,.034,nickel,car)
reel=hinge("Катушка",(1.41,.03,.74),car)
cyl("Маховик",(0,0,0),.39,.047,brass,reel)
cyl("Шпиндель",(0,0,.036),.105,.075,nickel,reel)
for i in range(3):
    a=math.tau*i/3
    cyl("Окно ступицы",(.226*math.cos(a),.226*math.sin(a),.029),.083,.014,rubber,reel,verts=32)
for x in (-2.38,2.38):
    cam=hinge("Замок левый" if x<0 else "Замок правый",(x,0,.4),deck)
    cyl("Кулачок",(0,0,.025),.24,.12,brass,cam)
    box("Язычок",(-math.copysign(.07,x),0,.10),(.45,.095,.075),nickel,cam,.03)

lever=parent("Рубильник")
mounting(lever,2.38,3.46)
box("Впадина рычага",(0,.08,.28),(1.72,2.86,.10),rubber,lever,.14)
for x in (-.68,.68):
    box("Ухо корпуса",(x,-.27,.49),(.22,.85,.67),nickel,lever,.10)
    for y in (-1.10,1.14):screw(x,y,.37,lever,.11)
cyl("Неподвижная ось",(0,-.27,.69),.155,1.86,brass,lever,"X")
arm=hinge("Ось поворота рукояти",(0,-.27,.69),lever)
for x in (-.41,.41):box("Стальная тяга",(x,0,.58),(.17,.18,1.13),nickel,arm,.066)
box("Янтарная рукоять",(0,0,1.25),(1.29,.51,.42),amber,arm,.14)
for i in (-2,-1,0,1,2):box("Насечка рукояти",(i*.19,0,1.46),(.029,.24,.013),brass,arm,.006)
arm.rotation_euler.x=math.radians(-38)

drums=parent("Октеты")
mounting(drums,5.45,1.65)
box("Общий паз",(0,0,.25),(5.09,1.20,.17),rubber,drums,.19)
cyl("Общая ось",(0,0,.34),.091,4.90,nickel,drums,"X")
rollers=[]
for idx,x in enumerate((-1.76,-.59,.59,1.76)):
    rotor=hinge("Барабан "+str(idx+1),(x,0,.35),drums);rollers.append(rotor)
    cyl("Гравированная лента",(0,0,0),.485,.78,iron,rotor,"X",verts=32)
    for dx in (-.45,.45):
        cyl("Насечённый бортик",(dx,0,0),.52,.12,nickel,rotor,"X",verts=64)
        for k in range(32):
            a=math.tau*k/32;rib=box("Зуб насечки",(dx,.521*math.sin(a),.521*math.cos(a)),(.112,.04,.032),nickel,rotor,.009);rib.rotation_euler.x=-a
    for k in range(12):
        a=math.tau*k/12
        number=([192,0,2,53][idx]+((k+6)%12-6))
        if not 0<=number<=255:continue
        txt=printmark("Цифра",str(number),(0,.489*math.sin(a),.489*math.cos(a)),.26,pale,rotor)
        txt.rotation_euler.x=-a
    if idx<3:cyl("Точка",(x+.59,-.57,.34),.044,.045,brass,drums)

folder=parent("Папка")
box("Переплёт",(0,.13,.23),(3.25,2.01,.26),iron,folder,.15)
box("Индексная закладка",(-.83,1.15,.25),(1.31,.45,.24),enamel,folder,.12)
for i in range(3):box("Кромка документов",(.045*i,.08-.046*i,.37+.046*i),(2.99,1.78,.036),paper,folder,.07)
lid=hinge("Сгиб обложки",(0,-.84,.48),folder)
box("Лицевая обложка",(0,.73,0),(3.26,1.64,.15),enamel,lid,.11)
box("Держатель этикетки",(-.14,.79,.091),(2.14,.65,.035),brass,lid,.045)
box("Карточка",(-.14,.79,.116),(1.97,.50,.02),paper,lid,.031)
lid.rotation_euler.x=math.radians(7)

board=parent("Монтажная плата")
mounting(board,5.38,3.35)
box("Плата FR4",(0,0,.34),(4.94,2.87,.14),pcb,board,.10)
for x in (-2.24,2.24):
    for y in (-1.17,1.17):torus("Металлизация",(x,y,.42),.075,.022,brass,board)
def chip(x,y,w,h,coat):
    for side in (-1,1):
        for i in range(4):box("Вывод",(x+side*w*.5,y+(i-1.5)*h*.19,.48),(.27,.066,.075),nickel,board,.015)
    box("Корпус модуля",(x,y,.55),(w,h,.20),coat,board,.08)
    cyl("Ключ первого вывода",(x-w*.36,y+h*.28,.657),.033,.012,paper,board,verts=24)
for y in (-.71,.71):
    chip(-1.43,y,1.15,.68,iron)
    path("Входная дорожка",[(-.88,y,.441),(-.54,y,.441),(-.32,y*.33,.441),(-.17,y*.33,.441)],.025,copper,board)
chip(.25,0,.75,.98,black)
printmark("Оператор","&",(.25,-.04,.662),.44,pale,board)
for y, signal in [(.74,mint),(-.74,alert)]:
    path("Развилка",[(.64,y*.34,.441),(.94,y*.34,.441),(1.20,y,.441),(1.40,y,.441)],.026,copper,board)
    chip(1.71,y,.69,.54,blue)
    cyl("Индикатор",(1.72,y,.68),.114,.067,signal,board)

meter=parent("Стрелочный прибор")
mounting(meter,3.58,2.26)
box("Рамка шкалы",(0,0,.32),(3.10,1.81,.20),iron,meter,.17)
box("Шкала",(0,.02,.445),(2.96,1.65,.045),paper,meter,.12)
pivot=(0,-.58,.51)
for i in range(25):
    a=math.radians(37+106*i/24);r=1.43 if i%4==0 else 1.37
    path("Штрих",[(math.cos(a)*1.48,pivot[1]+math.sin(a)*1.48,.49),(math.cos(a)*r,pivot[1]+math.sin(a)*r,.49)],.013,iron,meter)
needle=hinge("Ось стрелки",pivot,meter)
path("Стрелка",[(0,-.13,.005),(0,1.39,.04)],.025,alert,needle);needle.rotation_euler.z=-.42
cyl("Колпачок оси",(0,-.58,.53),.14,.09,black,meter)

folio=parent("Дело сеанса")
box("Переплёт отчёта",(0,0,.11),(3.52,2.74,.19),enamel,folio,.14)
for i in range(4):box("Лист",(.044*i,.024*i,.23+.055*i),(3.20,2.45,.047),paper,folio,.05)
for i,m in enumerate((brass,blue,enamel)):
    box("Раздел отчёта",(-.98+i*.83,1.26,.43+i*.012),(.74,.37,.09),m,folio,.09)
for i,ln in enumerate((2.12,2.45,1.64,2.37,1.90)):
    box("Печатная линейка",(-1.03+ln/2,.67-i*.276,.438),(ln,.021,.012),iron,folio,.004)
for y in (-.70,.70):torus("Пружина корешка",(-1.53,y,.52),.104,.026,nickel,folio,"X")

jack=parent("Коммутационная панель")
mounting(jack,3.72,2.26)
for i,x in enumerate((-1.18,0,1.18)):
    for y in (-.54,.54):
        cyl("Шестигранная гайка",(x,y,.32),.326,.115,nickel,jack,verts=6)
        torus("Цветное кольцо",(x,y,.405),.243,.046,[brass,mint,blue][i],jack)
        cyl("Гнездо",(x,y,.406),.183,.057,rubber,jack)
wire=path("Коммутационный шнур",[(-1.18,-.54,.48),(-1.18,-.54,.68),(-.95,-.30,.75),(-.41,.25,.78),(0,.54,.67),(0,.54,.46)],.075,amber,jack)
for x,y in ((-1.18,-.54),(0,.54)):cyl("Штекер",(x,y,.53),.14,.21,black,jack)

sections={'power':power,'deck':deck,'lever':lever,'drums':drums,'folder':folder,'board':board,'meter':meter,'folio':folio,'jack':jack}
sizes={'power':3.38,'deck':5.56,'lever':3.89,'drums':5.68,'folder':3.80,'board':5.66,'meter':3.88,'folio':3.94,'jack':4.03}
def area(name,xyz,power,size,color):
    data=bpy.data.lights.new(name,'AREA');data.energy=power;data.shape='DISK';data.size=size;data.color=color
    obj=bpy.data.objects.new(name,data);scene.collection.objects.link(obj);obj.location=xyz;look(obj,(0,0,0))
def look(obj,target):
    obj.rotation_euler=(Vector(target)-obj.location).to_track_quat('-Z','Y').to_euler()
area("Софтбокс тёплый",(-4,3.5,7),700,5.8,(1,.84,.65))
area("Холодный отражатель",(4,-1,6),520,4.5,(.63,.88,1))
area("Контровая полоса",(1,6,3),330,3,(1,.67,.36))
cam_data=bpy.data.cameras.new("Промышленная оптика");cam_data.type='ORTHO'
cam=bpy.data.objects.new("Камера",cam_data);scene.collection.objects.link(cam);scene.camera=cam
def camera(xyz,scale,target=(0,0,.30)):
    cam.location=xyz;look(cam,target);cam.data.ortho_scale=scale
def display(names):
    for name,obj in sections.items():
        for item in [obj,*obj.children_recursive]:
            item.hide_render=name not in names
def shot(name,w,h,scale,xyz=(0,-3.2,12),target=(0,0,.30),samples=14):
    scene.render.resolution_x=w;scene.render.resolution_y=h;scene.render.resolution_percentage=100
    scene.cycles.samples=samples;camera(xyz,scale,target)
    scene.render.filepath=str(out/(name+'.png'))
    bpy.ops.render.render(write_still=True)
    print("SAVED",name,flush=True)

# The complete assembly is laid out in one coordinate system and saved with working hinges.
positions={'power':(-3.3,1.12,0),'deck':(1.59,1.16,0),'lever':(-3.39,-2.16,0),'drums':(1.59,-1.27,0),
           'board':(1.56,-3.76,0),'folder':(-6.7,1.12,0),'meter':(-6.46,-1.38,0),'folio':(-6.47,-4.00,0),'jack':(-3.34,-5.15,0)}
for name,obj in sections.items():obj.location=positions[name]
housing=parent("Несущий корпус")
box("Основание",(-1.55,-1.91,-.36),(13.75,9.21,.83),iron,housing,.36)
box("Панель",(-1.55,-1.91,.001),(13.51,8.99,.18),enamel,housing,.26)
for x in (-7.88,4.80):
    for y in (-5.97,2.18):screw(x,y,.13,housing,.15)
# Keyframes are editable and are also used for the orthographic motion studies.
for frame,z,y in ((1,0,0),(8,0,0),(16,.24,-.56),(22,.24,-.56),(32,0,0),(40,0,0)):
    car.location=(0,y,z);car.keyframe_insert(data_path="location",frame=frame)
for obj in deck.children:
    if obj.name.startswith("Замок"):
        for frame,value in ((1,0),(8,1),(24,1),(34,0)):
            obj.rotation_euler.z=(1 if obj.location.x<0 else -1)*value*math.pi/2;obj.keyframe_insert(data_path="rotation_euler",frame=frame)
for frame,rad in ((1,-38),(18,43),(40,-38)):
    arm.rotation_euler.x=math.radians(rad);arm.keyframe_insert(data_path="rotation_euler",frame=frame)
for frame,z in ((1,0),(8,-.095),(15,0)):
    cap.location.z=z;cap.keyframe_insert(data_path="location",frame=frame)
for frame,rad in ((1,7),(14,24),(35,7)):
    lid.rotation_euler.x=math.radians(rad);lid.keyframe_insert(data_path="rotation_euler",frame=frame)
for frame,rad in ((1,0),(40,360)):
    reel.rotation_euler.z=math.radians(rad);reel.keyframe_insert(data_path="rotation_euler",frame=frame)
for curve in reel.animation_data.action.fcurves:
    for key in curve.keyframe_points:key.interpolation="LINEAR"
for frame,rad in ((1,0),(11,30),(25,30),(40,0)):
    rollers[-1].rotation_euler.x=math.radians(rad)
    rollers[-1].keyframe_insert(data_path="rotation_euler",frame=frame)
scene.frame_start=1;scene.frame_end=40;scene.frame_set(1)
camera((9,-18,18),17.2,(-1.55,-1.85,0))
scene.render.resolution_x=1400;scene.render.resolution_y=900;scene.render.resolution_percentage=100
bpy.context.preferences.filepaths.save_version=0
bpy.ops.wm.save_as_mainfile(filepath=str(out/"LerNET-instrument.blend"),compress=True)
shot("assembly",1300,810,18,(9,-18,18),(-1.55,-1.78,0),22)
for item in [housing,*housing.children_recursive]:item.hide_render=True
for obj in sections.values():obj.location=(0,0,0)
for name in sections:
    display({name});scene.frame_set(1)
    w,h={'power':(500,500),'deck':(800,390),'lever':(345,515),'drums':(800,258),'folder':(380,290),'board':(680,440),'meter':(510,330),'folio':(440,355),'jack':(500,330)}[name]
    # Blender's orthographic scale applies to the longer output dimension.
    angle=(0,-.015,10) if name=='power' else (0,-3.2,12)
    shot(name,w,h,sizes[name],angle)
    if name in ('power','deck','lever','folder','drums'):
        for frame in {'power':(8,), 'deck':(7,12,17,28,34),'lever':(6,12,18),'folder':(14,), 'drums':(6,11)}[name]:
            scene.frame_set(frame);shot(name+'-'+str(frame),w,h,sizes[name],angle)
    if name=='power':
        lens.data.materials[0]=darkglass
        for frame,suffix in ((1,''),(8,'-8')):
            scene.frame_set(frame);shot('power-neutral'+suffix,w,h,sizes[name],angle)
        lens.data.materials[0]=mint
print("COMPLETE",flush=True)
