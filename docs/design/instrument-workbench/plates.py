"""Photograph independently moving components in register with the assembled frontal plates.
Run after geometry.py: blender -b OUTPUT/LerNET-instrument.blend -P plates.py -- OUTPUT
"""
from pathlib import Path
import math
import sys
import bpy
from mathutils import Vector

output = Path(sys.argv[sys.argv.index("--") + 1]).resolve()
scene = bpy.context.scene
scene.frame_set(1)
scene.cycles.samples = 18
camera = scene.camera

def shoot(stem, objects, size, scale, target=(0, 0, .30), direction=(0,-3.2,12)):
    visible = set(objects)
    for obj in scene.objects:
        obj.hide_render = obj.type not in {"CAMERA", "LIGHT"} and obj not in visible
    camera.location = Vector(target) + Vector(direction)
    camera.rotation_euler = (-Vector(direction)).to_track_quat("-Z","Y").to_euler()
    camera.data.ortho_scale = scale
    scene.render.resolution_x, scene.render.resolution_y = size
    scene.render.filepath = str(output / (stem + ".png"))
    bpy.ops.render.render(write_still=True)

def family(obj):
    return {obj, *obj.children_recursive}

deck = bpy.data.objects["Кассетный лоток"]
deck.location = (0,0,0)
carrier = bpy.data.objects["Выдвижная кассета"]
reel = bpy.data.objects["Катушка"]
shoot("slot", family(deck) - family(carrier), (800,390), 5.56)
left_cam = bpy.data.objects["Замок левый"]
right_cam = bpy.data.objects["Замок правый"]
shoot("slot-base", family(deck) - family(carrier) - family(left_cam) - family(right_cam), (800,390), 5.56)
shoot("carrier", family(carrier) - family(reel), (800,390), 5.56)
shoot("mini-cartridge",family(carrier),(192,96),4.6)
shoot("reel", family(reel), (128,128), .85, (1.41,.03,.77), (0,-.01,12))
shoot("latch",family(left_cam),(100,100),.57,tuple(left_cam.location),(0,-.01,12))
drums = bpy.data.objects["Октеты"]
drums.location=(0,0,0)
rotor = bpy.data.objects["Барабан 3"]
blank = {o for o in family(rotor) if o.type != "FONT"}
shoot("drum", blank, (220,220), 1.15, tuple(rotor.location),(0,-.08,12))
meter = bpy.data.objects["Стрелочный прибор"]
meter.location = (0,0,0)
needle = bpy.data.objects["Ось стрелки"]
needle.rotation_euler.z = 0
shoot("meter-face",family(meter)-family(needle),(460,290),3.88,direction=(0,-.01,12))
shoot("meter-pointer",family(needle),(460,290),3.88,direction=(0,-.01,12))
for ms in (0,18,24,35,46):
    needle.rotation_euler.z = math.radians(53 - 1.06 * ms)
    shoot("meter-"+str(ms),family(meter),(460,290),3.88)

# The selectors share a fluted phenolic knob and a single luminous index.
knob = set()
def disk(name, radius, depth, z, material):
    bpy.ops.mesh.primitive_cylinder_add(vertices=72,radius=radius,depth=depth,location=(0,0,z))
    obj = bpy.context.object
    obj.name = name
    obj.data.materials.append(bpy.data.materials[material])
    bevel=obj.modifiers.new("Фаска","BEVEL")
    bevel.width=min(.045,depth*.23)
    bevel.segments=4
    for face in obj.data.polygons:face.use_smooth=len(face.vertices)==4
    knob.add(obj)
    return obj
disk("Обойма",.55,.09,.10,"Никель · сатин")
disk("Кольцо",.50,.12,.17,"Резина и выемки")
disk("Селектор",.46,.22,.29,"Бакелит")
for step in range(18):
    angle = math.tau * step / 18
    flute=disk("Насечка",.047,.18,.28,"Графит · шлифованный")
    flute.location.x=.445*math.sin(angle)
    flute.location.y=.445*math.cos(angle)
bpy.ops.mesh.primitive_cube_add(size=1,location=(0,.315,.408))
mark=bpy.context.object
mark.scale=(.044,.18,.014)
mark.data.materials.append(bpy.data.materials["Шкала · кость"])
knob.add(mark)
shoot("knob",knob,(150,150),1.20,(0,0,.26),(0,-.01,12))
print("COMPLETE", flush=True)
