"""Blender 4.5 / Cycles. Photograph the seven positions of an interlocked receiver key.

blender -b -t 4 -P radio.py -- OUTPUT_DIRECTORY
The fixed socket and the hinged key share a camera throughout the stroke.
"""
import math
import sys
from pathlib import Path

import bpy
from mathutils import Vector

out = Path(sys.argv[sys.argv.index("--") + 1]).resolve()
out.mkdir(parents=True, exist_ok=True)
bpy.ops.wm.read_factory_settings(use_empty=True)
scene = bpy.context.scene
scene.render.engine = "CYCLES"
scene.cycles.samples = 32
scene.cycles.use_denoising = True
scene.render.film_transparent = True
scene.render.resolution_x, scene.render.resolution_y = 256, 128
scene.render.resolution_percentage = 100
scene.world = bpy.data.worlds.new("Рассеянный свет")
scene.world.color = (.19, .21, .22)

def material(name, rgb, metal, rough, grain=False):
    mat = bpy.data.materials.new(name)
    mat.diffuse_color = (*rgb, 1)
    mat.use_nodes = True
    shader = mat.node_tree.nodes.get("Principled BSDF")
    shader.inputs["Base Color"].default_value = (*rgb, 1)
    shader.inputs["Metallic"].default_value = metal
    shader.inputs["Roughness"].default_value = rough
    if grain:
        noise = mat.node_tree.nodes.new("ShaderNodeTexNoise")
        noise.inputs["Scale"].default_value = 205
        bump = mat.node_tree.nodes.new("ShaderNodeBump")
        bump.inputs["Strength"].default_value = .10
        bump.inputs["Distance"].default_value = .009
        mat.node_tree.links.new(noise.outputs["Fac"], bump.inputs["Height"])
        mat.node_tree.links.new(bump.outputs["Normal"], shader.inputs["Normal"])
    return mat

ebonite = material("Тёмная обойма", (.025,.045,.049), .32, .36)
well = material("Внутренняя полость", (.007,.013,.014), .08, .51)
ivory = material("Клавиша · литой полимер", (.54,.48,.35), .03, .31, True)
edge = material("Сатинированный кант", (.23,.26,.23), .73, .36)

def solid(name, xy, dimensions, bevel, mat, parent=None):
    bpy.ops.mesh.primitive_cube_add(size=1)
    obj = bpy.context.object
    obj.name = name
    obj.dimensions = dimensions
    bpy.ops.object.transform_apply(location=False, rotation=False, scale=True)
    obj.location = xy
    obj.parent = parent
    obj.data.materials.append(mat)
    chamfer = obj.modifiers.new("Литая кромка", "BEVEL")
    chamfer.width, chamfer.segments = bevel, 6
    for face in obj.data.polygons: face.use_smooth = True
    obj.modifiers.new("Нормали", "WEIGHTED_NORMAL")
    return obj

solid("Обойма", (0,0,-.076), (3.08,1.43,.17), .08, edge)
solid("Тёмный корпус", (0,0,-.018), (3.055,1.405,.14), .073, ebonite)
solid("Колодец", (0,-.025,.046), (2.96,1.30,.025), .060, well)
bpy.ops.object.empty_add(type="PLAIN_AXES", location=(0,.48,.125))
hinge = bpy.context.object
hinge.name = "Задняя ось клавиши"
solid("Клавиша", (0,-.46,.135), (2.85,1.08,.32), .09, ivory, hinge)
# Moulded, unpainted ribs catch light along the lower edge; the centre remains clear for the legend.
for y in (-.90, -.85):
    solid("Передняя насечка", (0,y,.291), (2.43,.018,.019), .008, ivory, hinge)
for frame, angle in ((1,-15), (7,11)):
    hinge.rotation_euler.x = math.radians(angle)
    hinge.keyframe_insert(data_path="rotation_euler",frame=frame)
for point in hinge.animation_data.action.fcurves[0].keyframe_points:
    point.interpolation = "LINEAR"
scene.frame_start, scene.frame_end = 1, 7

def look(obj, point):
    obj.rotation_euler = (Vector(point)-obj.location).to_track_quat("-Z","Y").to_euler()
def light(name, pos, watts, size, colour):
    data = bpy.data.lights.new(name,"AREA")
    data.energy, data.shape, data.size, data.color = watts, "DISK", size, colour
    obj = bpy.data.objects.new(name, data)
    scene.collection.objects.link(obj)
    obj.location = pos
    look(obj,(0,0,0))
light("Верхний софтбокс",(-3,4,5),290,4,(1,.93,.80))
light("Свет сбоку",(4,-2,3),112,3,(.76,.86,1))
light("Фронтальное заполнение",(-1,-4,4),58,4,(.85,.89,.92))
data = bpy.data.cameras.new("Ортографическая камера")
data.type, data.ortho_scale = "ORTHO", 3.13
camera = bpy.data.objects.new("Камера",data)
scene.collection.objects.link(camera)
camera.location = (0,-3.3,9)
look(camera,(0,-.04,.126))
scene.camera = camera
scene.frame_set(1)
bpy.context.preferences.filepaths.save_version = 0
bpy.ops.wm.save_as_mainfile(filepath=str(out/"LerNET-radio.blend"),compress=True)
for frame in range(1,8):
    scene.frame_set(frame)
    scene.render.filepath = str(out/f"radio-{frame-1}.png")
    bpy.ops.render.render(write_still=True)
