# Making 3D models with Blender on the 3D studio

The studio runs Blender headless: `studio_blender` runs one Python script with `bpy` and no window. You cannot drag brushes or click, so everything is built from code: primitives, `bmesh`, modifiers, materials, keyframes. Everything here was run on the studio's Blender (4.3).

## 1. Ground rules

- One script per run, and it must do everything: start empty, build, export, print. Nothing is kept between runs except the files you save.
- Always start with `bpy.ops.wm.read_factory_settings(use_empty=True)`. Without it there is a default cube, camera and light in the export.
- Write outputs to `os.path.expanduser("~/aura-studio/out/<name>.glb")`. Pass the same path as `output`, so the user gets the file in the chat.
- Pass `timeout_seconds`: 300 for models, up to 900 for heavy renders.
- Read the output. A Python error ends the run with a traceback and the `Error:` lines, and nothing is exported. Fix the line it names and run again.
- Harmless lines you can ignore:
  - `EGL Error (0x3009)` (no screen on the studio);
  - `ERROR Draco mesh compression is not available` (do not turn Draco on).
- Print what you made: object names, the triangle count and the file size. The user and you can then check it.
- Before you claim a model is good, render a preview picture (section 7) and look at it, or send it to the user.

### Deeper skills for one craft

This page comes first. For more depth load one of these library skills with use_skill, two at most, and turn its advice into one headless `bpy` script; steps with a brush, a mouse or an MCP server do not work here.

| Work | Skill |
|---|---|
| Car, plane, ship, mech | `blender-vehicle-artist`, `blender-hardsurface-modeling` |
| Person, animal, monster | `blender-character-artist`, `blender-creature-artist`; bones: `blender-character-rigging` |
| Street, landscape, building, plants | `blender-environment-artist`, `blender-environment-kits`, `blender-archviz`, `blender-vegetation-artist` |
| Prop, furniture | `blender-prop-artist` |
| Copy a reference picture, logo or mascot | `reference-to-3d`, `mascot-logo-reconstruction` |
| Realistic, low-poly or cartoon look | `blender-realistic-style`, `blender-lowpoly-style`, `blender-stylized-style`, `blender-stylized-npr` |
| Materials, UVs, baking | `blender-pbr-materials`, `blender-retopology-uv`, `blender-texture-baking` |
| Light, camera, render | `blender-lighting-lookdev`, `blender-camera-framing`, `blender-rendering` |
| Movement, cloth, smoke, weather | `blender-animation`, `blender-simulation`, `blender-weather-fx` |
| Many of one thing, by rule | `blender-geometry-nodes`, `blender-procedural-modeling` |
| Ready for a game | `blender-game-optimization`, `blender-lod-pipeline`, `blender-collision-proxy`, `blender-export-pipelines` |
| Something looks broken | `blender-asset-qa` |
| The real face of the user, from phone videos | `face-3d`, see below |

### A real person's face from videos

`face-3d` is more than advice: it brings its own programs, and they run on the sandbox with the shell, not in the 3D studio. Before the first step:

1. Only the user's own face, or an adult who agreed. Ask when it is not clear. Never a famous person or someone's photo from the web.
2. Get the programs at the commit the skill was listed with: `git clone https://github.com/f/face-3d-skill ~/face-3d-skill && git -C ~/face-3d-skill checkout -q f2d8aeb45880bd6db8da3d07c8a6f8607aa48f6a`. That folder is `$SKILL`.
3. It needs 8 GB of free disk, about 4 GB of it for one person, plus ffmpeg, a C compiler, Chrome or Chromium and Python 3.10 to 3.12 (or `uv`). `df` shows the host's disk on many rented servers, so count with the server's own limit when it has one. Too little room, or a single processor core: say so before the user films anything.
4. `setup` without `--yes` only lists what it would download (about 280 MB). Show the list and wait for a yes.
5. Two clips are the minimum: once around the calm face, then the expressions. Photos alone are not enough. A file in the chat reaches the sandbox up to 50 MB; for bigger ones ask for a private link the sandbox can open.
6. The videos stay on the sandbox. The still pictures you look at go to the provider of the AI model, like everything else in the chat: tell the user. Publish nothing, and offer to delete the videos when the head is done.

## 2. A complete tested script

This script makes a low-poly tree with a glowing lantern. It covers the common steps: materials, a shaped mesh, a "sculpted" look, a custom mesh, applying modifiers, joining, the origin, two animations, the triangle count, the .glb export and a preview picture. Start from it and change what the model needs.
```python
import bpy, bmesh, math, os
from mathutils import Vector

OUT = os.path.expanduser("~/aura-studio/out")
os.makedirs(OUT, exist_ok=True)

# 1. start from nothing (no default cube, camera or light)
bpy.ops.wm.read_factory_settings(use_empty=True)
scene = bpy.context.scene


def material(name, color, metallic=0.0, roughness=0.6, emission=None, strength=0.0):
    """A Principled BSDF material; these values survive the .glb export."""
    m = bpy.data.materials.new(name)
    m.use_nodes = True
    b = m.node_tree.nodes["Principled BSDF"]
    b.inputs["Base Color"].default_value = (*color, 1.0)
    b.inputs["Metallic"].default_value = metallic
    b.inputs["Roughness"].default_value = roughness
    m.diffuse_color = (*color, 1.0)          # the colour quick previews (Workbench) show
    if emission:
        b.inputs["Emission Color"].default_value = (*emission, 1.0)
        b.inputs["Emission Strength"].default_value = strength
    return m


def only(obj):
    """Make obj the one selected, active object (what bpy.ops.object.* works on)."""
    bpy.ops.object.select_all(action='DESELECT')
    obj.select_set(True)
    bpy.context.view_layer.objects.active = obj


bark = material("Bark", (0.35, 0.2, 0.1))
leaves = material("Leaves", (0.15, 0.55, 0.2), roughness=0.8)
glow = material("Glow", (1.0, 0.8, 0.2), emission=(1.0, 0.7, 0.1), strength=3.0)

# 2. a trunk from a cylinder, tapered with bmesh
bpy.ops.mesh.primitive_cylinder_add(vertices=8, radius=0.25, depth=2.0, location=(0, 0, 1.0))
trunk = bpy.context.active_object
trunk.name = "Trunk"
trunk.data.materials.append(bark)
bm = bmesh.new()
bm.from_mesh(trunk.data)
for v in bm.verts:
    if v.co.z > 0:            # the top ring gets thinner
        v.co.x *= 0.6
        v.co.y *= 0.6
bm.to_mesh(trunk.data)
bm.free()

# 3. a crown: an icosphere roughened like a sculpt with a Displace modifier and a noise texture
bpy.ops.mesh.primitive_ico_sphere_add(subdivisions=3, radius=1.0, location=(0, 0, 2.6))
crown = bpy.context.active_object
crown.name = "Crown"
crown.data.materials.append(leaves)
tex = bpy.data.textures.new("Bumps", type='CLOUDS')
tex.noise_scale = 0.6
disp = crown.modifiers.new("Bumps", 'DISPLACE')
disp.texture = tex
disp.strength = 0.35
dec = crown.modifiers.new("LowPoly", 'DECIMATE')
dec.ratio = 0.5
bpy.ops.object.shade_flat()

# 4. a custom shape from vertices and faces: a small lantern
verts = [(-0.1, -0.1, 0), (0.1, -0.1, 0), (0.1, 0.1, 0), (-0.1, 0.1, 0), (0, 0, 0.3)]
faces = [(0, 1, 2, 3), (0, 1, 4), (1, 2, 4), (2, 3, 4), (3, 0, 4)]
mesh = bpy.data.meshes.new("Lantern")
mesh.from_pydata(verts, [], faces)
mesh.update()
lantern = bpy.data.objects.new("Lantern", mesh)
bpy.context.collection.objects.link(lantern)   # a data-made object must be linked or it is not in the scene
lantern.location = (0.6, 0, 1.6)
lantern.data.materials.append(glow)

# 5. apply the modifiers and join trunk and crown into one mesh "Tree" (the lantern stays its own node)
for obj in (trunk, crown):
    only(obj)
    for mod in list(obj.modifiers):
        bpy.ops.object.modifier_apply(modifier=mod.name)
bpy.ops.object.select_all(action='DESELECT')
trunk.select_set(True)
crown.select_set(True)
bpy.context.view_layer.objects.active = trunk
bpy.ops.object.join()
tree = bpy.context.active_object
tree.name = "Tree"

# 6. origin at the bottom centre, so it stands on the ground in a game; apply rotation and scale
bpy.context.scene.cursor.location = (0, 0, 0)
only(tree)
bpy.ops.object.origin_set(type='ORIGIN_CURSOR')
bpy.ops.object.transform_apply(location=False, rotation=True, scale=True)
lantern.parent = tree

# 7. two animations: "Sway" for the tree and "Swing" for the lantern, each its own action
def action(obj, name, keys):
    obj.animation_data_create()
    obj.animation_data.action = bpy.data.actions.new(name)
    for frame, rot in keys:
        obj.rotation_euler = rot
        obj.keyframe_insert("rotation_euler", frame=frame)

action(tree, "Sway", [(1, (0, 0, 0)), (20, (math.radians(4), 0, 0)), (40, (0, 0, 0))])
action(lantern, "Swing", [(1, (0, 0, 0)), (10, (0, math.radians(25), 0)), (20, (0, 0, 0))])
scene.frame_start, scene.frame_end = 1, 40

# 8. how heavy it is: triangles after modifiers
deps = bpy.context.evaluated_depsgraph_get()
tris = 0
for obj in scene.objects:
    if obj.type == 'MESH':
        m = obj.evaluated_get(deps).to_mesh()
        m.calc_loop_triangles()
        tris += len(m.loop_triangles)
        obj.evaluated_get(deps).to_mesh_clear()
print("TRIANGLES", tris)

# 9. export one .glb (Y-up, modifiers applied, materials and animations included)
glb = os.path.join(OUT, "tree.glb")
bpy.ops.export_scene.gltf(filepath=glb, export_format='GLB', export_apply=True, export_yup=True, export_animations=True)
print("EXPORTED", glb, os.path.getsize(glb), "bytes")

# 10. a preview picture for the chat: the camera frames every mesh, a fast Workbench render on a dark background
def frame_all(margin=1.6):
    pts = [o.matrix_world @ Vector(c) for o in scene.objects if o.type == 'MESH' for c in o.bound_box]
    lo = Vector((min(p.x for p in pts), min(p.y for p in pts), min(p.z for p in pts)))
    hi = Vector((max(p.x for p in pts), max(p.y for p in pts), max(p.z for p in pts)))
    center, size = (lo + hi) / 2, (hi - lo).length
    aim_at = bpy.data.objects.new("Aim", None)
    bpy.context.collection.objects.link(aim_at)
    aim_at.location = center
    bpy.ops.object.camera_add(location=center + Vector((1.0, -1.0, 0.6)).normalized() * size * margin)
    cam = bpy.context.active_object
    track = cam.constraints.new('TRACK_TO')
    track.target = aim_at
    track.track_axis = 'TRACK_NEGATIVE_Z'
    track.up_axis = 'UP_Y'
    scene.camera = cam

frame_all()
scene.world = bpy.data.worlds.new("Backdrop")
scene.world.color = (0.08, 0.09, 0.11)
scene.render.engine = 'BLENDER_WORKBENCH'
scene.display.shading.light = 'STUDIO'
scene.display.shading.color_type = 'MATERIAL'
scene.render.resolution_x = scene.render.resolution_y = 768
scene.render.filepath = os.path.join(OUT, "tree.png")
bpy.ops.render.render(write_still=True)
print("PREVIEW", scene.render.filepath, os.path.getsize(scene.render.filepath), "bytes")
```
What it printed: `TRIANGLES 194`, the .glb (24 KB) and the preview .png. Imported back, the .glb has the objects Tree and Lantern and the animations "Sway" and "Swing". Godot shows the same two animations.

## 3. Shapes

- Primitives: `bpy.ops.mesh.primitive_cube_add(size=, location=)`, `primitive_uv_sphere_add(radius=, segments=, ring_count=)`, `primitive_ico_sphere_add(subdivisions=, radius=)`, `primitive_cylinder_add(vertices=, radius=, depth=)`, `primitive_cone_add`, `primitive_torus_add`, `primitive_plane_add`, `primitive_monkey_add`. The new object is `bpy.context.active_object`. Give it a clear name right away; names become node names in Godot.
- Your own shape: `mesh.from_pydata(verts, [], faces)`, then `bpy.data.objects.new(name, mesh)`. **Link it with `bpy.context.collection.objects.link(obj)`**, or it is not in the scene and not exported.
- Editing points: `bmesh` (`bm.from_mesh(me)`, change `v.co`, `bm.to_mesh(me)`, `bm.free()`). Also extrude, inset and bevel with `bmesh.ops.*`.
- "Sculpting" without brushes: a `DISPLACE` modifier with a texture (`CLOUDS`, `VORONOI`, `MUSGRAVE`) for bumps; `SUBSURF` for smooth shapes; `SMOOTH`; `BEVEL` for soft edges; `SOLIDIFY` for thickness; `MIRROR` for symmetric shapes; `ARRAY` for repeats; `BOOLEAN` for cutting holes (slow; check the result in a preview).
- Operators work on the selected, active object. Use the `only(obj)` helper from the script before `modifier_apply`, `shade_smooth` / `shade_flat`, `origin_set`, `transform_apply`, or `join`. A "context is incorrect" error means the wrong object was active or nothing was selected.

## 4. Materials (what survives into the .glb and Godot)

- Use one Principled BSDF per material, as in `material()`.
- These Blender 4 input names are exact; the old Blender 2.x/3.x names raise KeyError:
  - `Base Color`, `Metallic`, `Roughness`, `IOR`, `Alpha`, `Normal`;
  - `Emission Color` and `Emission Strength` (not "Emission");
  - `Specular IOR Level` (not "Specular");
  - `Subsurface Weight`, `Transmission Weight`, `Coat Weight`, `Sheen Weight`.
- Also set `m.diffuse_color`. It is the colour of quick previews.
- The .glb keeps base colour, metallic, roughness, emission, alpha and image textures. It loses procedural node patterns (Noise, Voronoi, Wave in the material). For a multi-colour low-poly model, use several materials (one per colour) on different objects or faces: `obj.data.materials.append(m)`, then set `polygon.material_index`.
- See-through: lower `Alpha`, and set `m.blend_method = 'BLEND'`.

## 5. Ready for a game

- Size: 1 Blender unit = 1 metre. A person is about 1.8, a door about 2.
- Origin: put it at the bottom centre (the script's step 6) so the model stands on the floor in Godot. Then `transform_apply(location=False, rotation=True, scale=True)`, so the scale is 1 in the game.
- Triangles (print them, as in step 8). Rough limits for phones:
  - a prop: 200 to 3,000;
  - a character: 3,000 to 15,000;
  - a whole scene on screen: under 100,000.
  Lower with a `DECIMATE` modifier (`ratio` 0.1 to 0.9) or fewer segments.
- Separate parts that move (a door, wheels, a lantern) stay separate objects, with `parent` set. Parts that never move can be joined into one object, which is faster in the game.
- Export: `bpy.ops.export_scene.gltf(filepath=..., export_format='GLB', export_apply=True, export_yup=True, export_animations=True)`. `export_apply=True` applies modifiers that were not applied yet.
- Godot side: copy the .glb into the project (`res://models/`), run `--import`, then `load("res://models/tree.glb").instantiate()` (skill godot-games, section 10).

## 6. Animation

- Keyframes: set a property, then `obj.keyframe_insert("location" | "rotation_euler" | "scale", frame=N)`. Set `scene.frame_start` and `scene.frame_end`.
- **One action per clip.** `obj.animation_data_create()`, then `obj.animation_data.action = bpy.data.actions.new("Walk")`, then insert keys. Each action becomes its own animation in the .glb and in Godot's AnimationPlayer, named after the action ("Sway", "Swing" in the example).
- Looping clips: make the last key equal to the first.
- Characters with bones (an armature) work too. Add an `ARMATURE` object, parent the mesh to it with automatic weights (`bpy.ops.object.parent_set(type='ARMATURE_AUTO')`), and keyframe the pose bones. This is harder to get right headless: check it with a preview render of a few frames before sending.

## 7. Pictures: previews and renders

- **Preview** (about 1 s): the Workbench engine with `color_type = 'MATERIAL'` and a camera that frames everything (`frame_all()` in the script). Use it to check every model, and send it to the user with the model.
- **Nice render**: Cycles on the CPU.
  ```python
  scene.render.engine = 'CYCLES'
  scene.cycles.device = 'CPU'
  scene.cycles.samples = 64
  scene.cycles.use_denoising = False   # the studio's Blender has no denoiser: True makes the render FAIL
  ```
  512x512 at 32 samples took about 1 s on the test studio. Raise samples (128 to 256) for less noise.
- EEVEE (`'BLENDER_EEVEE_NEXT'`) also works but is slower without a graphics card (about 30 s).
- A turntable or animation as pictures: set `scene.render.filepath = ".../frame_"`, then call `bpy.ops.render.render(animation=True)` for a few frames. Send one or two frames, not hundreds.

## 8. Files in and out

- Import:
  - `bpy.ops.import_scene.gltf(filepath=)`;
  - `bpy.ops.import_scene.fbx(filepath=)`;
  - `bpy.ops.wm.obj_import(filepath=)`;
  - `bpy.ops.wm.stl_import(filepath=)`;
  - `bpy.ops.wm.ply_import(filepath=)`.
- Export other formats when asked: `bpy.ops.wm.obj_export`, `bpy.ops.wm.stl_export` (3D printing), `bpy.ops.export_scene.fbx`. For games and the web, .glb is best.
- Save the Blender file too, if the user wants to edit it later: `bpy.ops.wm.save_as_mainfile(filepath=os.path.expanduser("~/aura-studio/out/tree.blend"))`.

## 9. The editor's tools in a script (tested)

The editor's modes and panels, done from Python. bl_tools.py does each one and exports one .glb:
1. UV unwrap (Edit mode, Smart UV Project);
2. sculpt-like shaping (Displace modifier with a noise texture);
3. baking a procedural material into a PNG;
4. geometry nodes (stones scattered on a ground);
5. 3D text;
6. a curve (a pipe);
7. shape keys (a squash, animated);
8. rigid body physics (a falling crate, turned into keyframes);
9. export and a preview.

```python
# The editor's tools in a script: UV unwrap, baking to an image, geometry nodes, 3D text, curves, shape keys, physics, sculpt-like shaping.
import bpy, bmesh, math, os

OUT = os.path.expanduser("~/aura-studio/out")
bpy.ops.wm.read_factory_settings(use_empty=True)
scene = bpy.context.scene


def material(name, color, rough=0.6):
    m = bpy.data.materials.new(name)
    m.use_nodes = True
    p = m.node_tree.nodes["Principled BSDF"]
    p.inputs["Base Color"].default_value = (*color, 1.0)
    p.inputs["Roughness"].default_value = rough
    m.diffuse_color = (*color, 1.0)
    return m


def only(obj):
    """make obj the one selected, active object: many bpy.ops need this"""
    for o in bpy.context.view_layer.objects:
        o.select_set(False)
    obj.select_set(True)
    bpy.context.view_layer.objects.active = obj


# 1. UV unwrap (the edit mode tool), needed before any image texture or bake
bpy.ops.mesh.primitive_uv_sphere_add(segments=24, ring_count=12, radius=1.0, location=(0, 0, 1))
rock = bpy.context.active_object
rock.name = "Rock"
only(rock)
bpy.ops.object.mode_set(mode='EDIT')
bpy.ops.mesh.select_all(action='SELECT')
bpy.ops.uv.smart_project(angle_limit=math.radians(66), island_margin=0.02)
bpy.ops.object.mode_set(mode='OBJECT')
print("UV layers", len(rock.data.uv_layers))

# 2. sculpt-like shaping without sculpt mode: a Displace modifier driven by a noise texture
tex = bpy.data.textures.new("Bumps", type='CLOUDS')
tex.noise_scale = 0.6
disp = rock.modifiers.new("Displace", 'DISPLACE')
disp.texture = tex
disp.strength = 0.35
bpy.ops.object.modifier_apply(modifier=disp.name)

# 3. a procedural material baked into an image the game can use (glTF keeps images, not node patterns)
m = material("RockMat", (0.45, 0.42, 0.40), 0.9)
nt = m.node_tree
noise = nt.nodes.new("ShaderNodeTexNoise")
noise.inputs["Scale"].default_value = 8.0
ramp = nt.nodes.new("ShaderNodeValToRGB")
ramp.color_ramp.elements[0].color = (0.25, 0.23, 0.22, 1)
ramp.color_ramp.elements[1].color = (0.6, 0.57, 0.52, 1)
nt.links.new(noise.outputs["Fac"], ramp.inputs["Fac"])
nt.links.new(ramp.outputs["Color"], nt.nodes["Principled BSDF"].inputs["Base Color"])
rock.data.materials.append(m)
img = bpy.data.images.new("RockColor", 512, 512)
target = nt.nodes.new("ShaderNodeTexImage")
target.image = img
nt.nodes.active = target                     # the bake writes into the active image node
scene.render.engine = 'CYCLES'
scene.cycles.samples = 4
scene.cycles.device = 'CPU'
only(rock)
bpy.ops.object.bake(type='DIFFUSE', pass_filter={'COLOR'}, use_clear=True, margin=4)
img.filepath_raw = os.path.join(OUT, "rock_color.png")
img.file_format = 'PNG'
img.save()
# now use the baked image instead of the noise, so the .glb carries it
nt.links.new(target.outputs["Color"], nt.nodes["Principled BSDF"].inputs["Base Color"])
nt.nodes.remove(ramp)
nt.nodes.remove(noise)
print("BAKED", os.path.getsize(img.filepath_raw))

# 4. geometry nodes: scatter small stones over a ground plane
bpy.ops.mesh.primitive_plane_add(size=8, location=(0, 0, 0))
ground = bpy.context.active_object
ground.name = "Ground"
ground.data.materials.append(material("Grass", (0.24, 0.5, 0.25)))
ng = bpy.data.node_groups.new("Scatter", 'GeometryNodeTree')
ng.interface.new_socket(name="Geometry", in_out='INPUT', socket_type='NodeSocketGeometry')
ng.interface.new_socket(name="Geometry", in_out='OUTPUT', socket_type='NodeSocketGeometry')
gin = ng.nodes.new("NodeGroupInput")
gout = ng.nodes.new("NodeGroupOutput")
dist = ng.nodes.new("GeometryNodeDistributePointsOnFaces")
dist.inputs["Density"].default_value = 3.0
dist.inputs["Seed"].default_value = 7
stone = ng.nodes.new("GeometryNodeMeshIcoSphere")
stone.inputs["Radius"].default_value = 0.08
stone.inputs["Subdivisions"].default_value = 1
inst = ng.nodes.new("GeometryNodeInstanceOnPoints")
real = ng.nodes.new("GeometryNodeRealizeInstances")
join = ng.nodes.new("GeometryNodeJoinGeometry")
L = ng.links.new
L(gin.outputs["Geometry"], dist.inputs["Mesh"])
L(dist.outputs["Points"], inst.inputs["Points"])
L(stone.outputs["Mesh"], inst.inputs["Instance"])
L(inst.outputs["Instances"], real.inputs["Geometry"])
L(gin.outputs["Geometry"], join.inputs["Geometry"])
L(real.outputs["Geometry"], join.inputs["Geometry"])
L(join.outputs["Geometry"], gout.inputs["Geometry"])
gn = ground.modifiers.new("Scatter", 'NODES')
gn.node_group = ng
only(ground)
bpy.ops.object.modifier_apply(modifier=gn.name)
print("GROUND verts", len(ground.data.vertices))

# 5. 3D text, turned into a mesh so it exports
bpy.ops.object.text_add(location=(-1.6, -3, 0.01))
title = bpy.context.active_object
title.data.body = "AURA"
title.data.extrude = 0.08
title.data.size = 1.0
title.data.align_x = 'LEFT'
only(title)
bpy.ops.object.convert(target='MESH')
title.name = "Title"
title.data.materials.append(material("Gold", (1.0, 0.75, 0.2), 0.3))

# 6. a curve (a pipe along a bezier path), turned into a mesh
curve = bpy.data.curves.new("PipePath", 'CURVE')
curve.dimensions = '3D'
curve.bevel_depth = 0.06
curve.bevel_resolution = 3
sp = curve.splines.new('BEZIER')
sp.bezier_points.add(2)
for bp, co in zip(sp.bezier_points, [(-3, 2, 0.1), (0, 3, 1.2), (3, 2, 0.1)]):
    bp.co = co
    bp.handle_left_type = bp.handle_right_type = 'AUTO'
pipe = bpy.data.objects.new("Pipe", curve)
scene.collection.objects.link(pipe)
only(pipe)
bpy.ops.object.convert(target='MESH')
pipe.data.materials.append(material("Metal", (0.7, 0.7, 0.75), 0.25))

# 7. shape keys (morph targets): a squash the game can play, keyed into an action
bpy.ops.mesh.primitive_cube_add(size=0.6, location=(2.5, 0, 0.3))
blob = bpy.context.active_object
blob.name = "Blob"
blob.shape_key_add(name="Basis")
squash = blob.shape_key_add(name="Squash")
for v in squash.data:
    v.co.z *= 0.5
    v.co.x *= 1.3
    v.co.y *= 1.3
for f, val in [(1, 0.0), (12, 1.0), (24, 0.0)]:
    squash.value = val
    squash.keyframe_insert("value", frame=f)
blob.data.materials.append(material("Slime", (0.3, 0.85, 0.5), 0.3))

# 8. physics: a crate falls on the ground; the simulation is baked to keyframes so it plays in the game
bpy.ops.mesh.primitive_cube_add(size=0.5, location=(-2.5, 0, 3))
crate = bpy.context.active_object
crate.name = "Crate"
crate.rotation_euler = (0.4, 0.3, 0)
crate.data.materials.append(material("Wood", (0.55, 0.35, 0.18)))
only(crate)
bpy.ops.rigidbody.object_add(type='ACTIVE')
only(ground)
bpy.ops.rigidbody.object_add(type='PASSIVE')
ground.rigid_body.collision_shape = 'MESH'
scene.frame_start, scene.frame_end = 1, 60
scene.rigidbody_world.point_cache.frame_end = 60
# play the simulation frame by frame from the start and write down where the crate is
# (bpy.ops.rigidbody.bake_to_keyframes needs the editor's 3D view, so it fails headless)
poses = []
for f in range(1, 61):
    scene.frame_set(f)
    poses.append((f, crate.matrix_world.copy()))
only(crate)
bpy.ops.rigidbody.object_remove()
only(ground)
bpy.ops.rigidbody.object_remove()
bpy.ops.rigidbody.world_remove()
for f, mw in poses[::2]:
    crate.matrix_world = mw
    crate.keyframe_insert("location", frame=f)
    crate.keyframe_insert("rotation_euler", frame=f)
scene.frame_set(60)
print("CRATE z at frame 60: %.2f" % crate.matrix_world.translation.z)

# 9. export everything, and a quick preview
path = os.path.join(OUT, "tools_demo.glb")
bpy.ops.export_scene.gltf(filepath=path, export_format='GLB', export_apply=True, export_yup=True, export_animations=True, export_morph=True)
print("GLB", os.path.getsize(path))
print("ACTIONS", sorted(a.name for a in bpy.data.actions))
cam = bpy.data.objects.new("Cam", bpy.data.cameras.new("Cam"))
scene.collection.objects.link(cam)
cam.location = (0, -9, 6)
cam.rotation_euler = (math.radians(58), 0, 0)
scene.camera = cam
sun = bpy.data.objects.new("Sun", bpy.data.lights.new("Sun", 'SUN'))
sun.rotation_euler = (0.6, 0.2, 0.4)
scene.collection.objects.link(sun)
scene.frame_set(60)
scene.render.engine = 'BLENDER_WORKBENCH'
scene.display.shading.color_type = 'TEXTURE'
scene.render.resolution_x, scene.render.resolution_y = 640, 480
scene.render.filepath = os.path.join(OUT, "tools_demo.png")
bpy.ops.render.render(write_still=True)
print("PNG", os.path.getsize(scene.render.filepath))
```
Tested output: `UV layers 1`, `BAKED 136410`, `GROUND verts 2308`, `CRATE z at frame 60: 0.29` (it landed). Imported back into Blender: objects Blob, Crate, Ground, Pipe, Rock, Title; shape keys Basis and Squash; the image rock_color. In Godot: animations "CrateAction" and "KeyAction", and the Blob mesh has 1 blend shape. Whole script: about 2 s.

What to remember:
- Many `bpy.ops` act on the selected, active object. Call `only(obj)` before them.
- Edit mode tools (`bpy.ops.mesh.*`, `bpy.ops.uv.*`) work only between `mode_set(mode='EDIT')` and `mode_set(mode='OBJECT')`. Go back to OBJECT mode before modifiers and export.
- Sculpt brushes need the editor. Shape meshes with Displace and a texture, other modifiers, `bmesh`, or by moving vertices (`obj.data.vertices[i].co`).
- Baking (tested: `DIFFUSE` with `pass_filter={'COLOR'}`):
  - Cycles only;
  - the object needs UVs;
  - the bake goes into the material's active image node;
  - save the image with `filepath_raw`, `file_format = 'PNG'` and `img.save()`.
  Then link the image node to Base Color, so the .glb carries the picture.
- Geometry nodes in Blender 4: make the group's sockets with `ng.interface.new_socket(...)`. Apply the modifier, or export with `export_apply=True`.
- Text and curves export only after `bpy.ops.object.convert(target='MESH')`.
- Shape keys export as blend shapes (morph targets) with `export_morph=True`. Key `key_block.value` to animate them.
- `bpy.ops.rigidbody.bake_to_keyframes` fails headless ("context is incorrect"). Instead, step the frames from the start with `scene.frame_set(f)`, save `matrix_world`, remove the rigid bodies, then key the saved poses (step 8).
- Any `poll() failed, context is incorrect` means the operator needs the editor's window. Do the same thing through the data (`bpy.data`, object properties, modifiers) instead of retrying the operator.
- To preview baked or image textures, use Workbench with `scene.display.shading.color_type = 'TEXTURE'`.

## 10. When you finish

Send the .glb (through the run's `output` or `studio_send_file`) and the preview .png. Then tell the user what it is, its size in triangles, its animations, and how to use it (for example in their Godot game).
