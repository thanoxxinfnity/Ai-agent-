---
name: game-maker-models-people
description: Making 3D models for games by script in Blender - props with rounded edges, wear and baked shade, a person with skin, bones, weights and walk, run, bite, hit and fall clips made from foot contact, and crowds of posed bodies for Godot. Part of the game-maker skill.
---

# Models and people

Part of the skill `game-maker`. Everything here is made by scripts, so it can be repeated and changed, and it belongs to you. For cars with separate doors and wheels there is a skill file of its own (`car-maker-skill`), if the user has it.

Setup: `python3 -m pip install bpy numpy` (Blender as a Python module; it wants the Python version named on its page, 3.13 for 5.x), or an installed Blender: `blender -b -P script.py`.

## The rules

1. **Real sizes in metres**, feet at 0, front to -y in Blender. In Godot that is +z.
2. **Silhouette first.** At 10 m nobody sees detail, everybody sees a wrong outline.
3. **Round the edges a little.** Real edges catch light. One bevel step is enough.
4. **Paint at the corners instead of pictures** as long as you can: no textures, no memory, one material. Give each part a slightly different tone, darken corners with rays (`finish()`), add dirt near the ground.
5. **Count triangles:** small prop 200 to 1,000, large prop 2,000, near person 5,000, person in a crowd 1,400, house 1,000 to 3,000. A crate with every board as its own part has 1,900, which is already the upper limit for something that stands around a lot.
6. **Look at it in the game**, at eye height, by day, beside something of known size. Not in Blender.
7. **Names decide.** An object called `crate` in `assets/models.glb` replaces `Kit.meshes["crate"]` in the open world starter.
8. **Pictures as a guide:** if the user has a picture of what they want, ask for front, side and back. Measure widths in the picture against a known height and put these numbers into the script. Do not guess from memory.

## Props: `props.py`

`box`, `lathe` and `finish` are enough for most things. `lathe` turns an outline round its axis: barrels, bottles, pots, lamps, wheels, columns.

```bash
python3 tools/blender/props.py && $GODOT --headless --path . --import && tools/run.sh props 60      # picture /tmp/props.png
```

#### file: openworld/tools/blender/props.py
```python
"""python3 tools/blender/props.py -> assets/models.glb. Objects named like a mesh of the game take its place. Metres, z up, front to -y (becomes +z in the engine)"""
import bpy, bmesh, math, os, random, sys
from mathutils import Matrix, Vector as V, noise
from mathutils.bvhtree import BVHTree
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..', 'assets', 'models.glb')
bpy.ops.wm.read_factory_settings(use_empty=True); random.seed(1); made = []
class Prop:
    """parts are added one by one, then finish() joins them, rounds the edges, paints wear and shade into the corners and gives the object its name"""
    def __init__(s, name): s.name = name; s.bm = bmesh.new(); s.col = s.bm.verts.layers.float_color.new('Color'); s.parts = 0
    def _paint(s, vs, c, wear): s.parts += 1; [v.__setitem__(s.col, (*[x * (1 + random.uniform(-wear, wear)) for x in c], 1)) for v in vs]
    def _add(s, bm2, c, wear, bevel):
        if bevel: bmesh.ops.bevel(bm2, geom=[e for e in bm2.edges if e.calc_face_angle(0) > .6], offset=bevel, segments=1, affect='EDGES')
        m = bpy.data.meshes.new('t'); bm2.to_mesh(m); bm2.free(); n = len(s.bm.verts); s.bm.from_mesh(m); s.bm.verts.ensure_lookup_table(); s._paint(s.bm.verts[n:], c, wear); bpy.data.meshes.remove(m)
    def box(s, mid, size, c, bevel=.012, turn=(0, 0, 0), wear=.05):
        b = bmesh.new(); bmesh.ops.create_cube(b, size=1); [setattr(v, 'co', V([v.co[i] * size[i] for i in range(3)])) for v in b.verts]
        b.transform(Matrix.Translation(mid) @ Matrix.Rotation(math.radians(turn[2]), 4, 'Z') @ Matrix.Rotation(math.radians(turn[1]), 4, 'Y') @ Matrix.Rotation(math.radians(turn[0]), 4, 'X')); s._add(b, c, wear, bevel)
    def lathe(s, profile, c, seg=20, at=(0, 0, 0), wear=.04):                                               # profile [(radius, height)] from the bottom up: barrels, bottles, pots, wheels, lamps
        b = bmesh.new(); rings = [[b.verts.new(V(at) + V((r * math.cos(a), r * math.sin(a), z))) for a in [i * math.tau / seg for i in range(seg)]] for r, z in profile]
        for a, d in zip(rings, rings[1:]): [b.faces.new((a[i], a[(i + 1) % seg], d[(i + 1) % seg], d[i])) for i in range(seg)]
        b.faces.new(rings[0][::-1]); b.faces.new(rings[-1]); s._add(b, c, wear, 0)
    def finish(s, dirt=.5, reach=.4):
        me = bpy.data.meshes.new(s.name); bmesh.ops.triangulate(s.bm, faces=s.bm.faces); s.bm.normal_update(); s.bm.to_mesh(me); o = bpy.data.objects.new(s.name, me); bpy.context.collection.objects.link(o)
        bv = BVHTree.FromBMesh(s.bm); s.bm.free(); rays = [V((random.gauss(0, 1), random.gauss(0, 1), random.gauss(0, 1))).normalized() for _ in range(64)]; low = min(v.co.z for v in me.vertices)
        for v in me.vertices:                                                                           # shade by rays: dark corners without any texture and without any cost later
            up = [d for d in rays if d.dot(v.normal) > .1]; seen = sum(1 for d in up if bv.ray_cast(v.co + v.normal * .004, d, reach)[0] is None and (v.co + d * reach).z > low - .02) / max(1, len(up))
            k = (.40 + .60 * seen) * (1 - dirt * .35 * max(0, noise.noise(v.co * 7) + .15)) * (1 - dirt * .3 * max(0, 1 - (v.co.z - low) / .15)); c = me.color_attributes['Color'].data[v.index]; c.color = (*[x * k for x in c.color[:3]], 1)
        me.shade_smooth(); me.set_sharp_from_angle(angle=math.radians(38)); mt = bpy.data.materials.get('paint') or bpy.data.materials.new('paint'); mt.use_nodes = True; nt = mt.node_tree
        if not nt.nodes.get('vc'): a = nt.nodes.new('ShaderNodeVertexColor'); a.name = 'vc'; a.layer_name = 'Color'; nt.links.new(a.outputs[0], next(n for n in nt.nodes if n.type == 'BSDF_PRINCIPLED').inputs[0])
        me.materials.append(mt); me.calc_loop_triangles(); made.append(o); print(f'{s.name:10} {len(me.loop_triangles):6} triangles   size {o.dimensions.x:.2f} x {o.dimensions.y:.2f} x {o.dimensions.z:.2f} m')
W, W2, IR = (.50, .37, .22), (.42, .30, .18), (.30, .31, .32)
p = Prop('crate')                                     # boards with gaps, a frame, corner irons. Same outer size as the block it replaces: 0.9 x 0.9 x 0.85
p.box((0, 0, .42), (.82, .82, .78), (.10, .07, .05), 0)
for i in range(6):
    h = .075 + i * .14
    for sg in (-1, 1): p.box((0, sg * .415, h), (.84, .028, .128), W if (i + sg) % 3 else W2, .005, (0, 0, random.uniform(-.4, .4))); p.box((sg * .415, 0, h), (.028, .84, .128), W2 if i % 3 else W, .005)
for i in range(6): p.box((-.355 + i * .142, 0, .815), (.130, .84, .026), W if i % 2 else W2, .005)
for x in (-1, 1):
    for y in (-1, 1): p.box((x * .415, y * .415, .42), (.075, .075, .84), W2, .008); [p.box((x * .43, y * .43, z), (.055, .055, .09), IR, .004) for z in (.05, .79)]
for sg in (-1, 1): p.box((0, sg * .440, .42), (.08, .022, 1.02), W2, .006, (0, 45, 0))
p.finish()
p = Prop('barrel'); R = .30                            # one profile turned round: ribs, a rim, a lid with a cap
p.lathe([(R - .02, 0), (R, .01), (R, .03), (R - .012, .045), (R - .012, .28), (R + .008, .30), (R + .008, .33), (R - .012, .35), (R - .012, .60), (R + .008, .62), (R + .008, .65), (R - .012, .67), (R - .012, .90), (R, .915), (R, .945), (R - .02, .95), (R - .03, .93), (.02, .93)], (.20, .36, .44), 24)
p.lathe([(.035, .93), (.035, .955), (.028, .96), (.001, .96)], IR, 10, (.17, .05, 0)); p.finish(dirt=.9)
bpy.ops.object.select_all(action='DESELECT'); [o.select_set(True) for o in made]
bpy.ops.export_scene.gltf(filepath=OUT, export_format='GLB', use_selection=True); print('models.glb', os.path.getsize(OUT) // 1024, 'KB')
```

#### file: openworld/tools/t/props.gd
```gdscript
extends "_h.gd"
## each new model close up, beside the player's eye, by day
func run() -> void:
	await go(1); G.god = true; m.zombies.most = 0; m.zombies.clear(); G.hour = 10.0; m.light(); m.hud.visible = false
	for k in ["crate", "barrel"]:
		var n := MeshInstance3D.new(); n.mesh = Kit.meshes[k]; n.material_override = Kit.mat; add_child(n); var p: Vector3 = m.player.global_position + Vector3(0.0 if k == "crate" else 1.1, 0, -2.4); p.y = Terrain.h(p.x, p.z); n.global_position = p; n.rotation.y = 0.5
	m.player.yaw = 0.0; m.player.yaw = -0.2; m.player.pit = -0.35; await w(10); await shot("props")
```

## A person: `person.py`

How it works, in the order of the script:

1. **A table of joints.** Change it for a child, a giant, a thin or a heavy person.
2. **Rows of balls along the limbs**, melted into one closed skin (voxel remesh, then pulled onto a smooth field), then reduced to 5,300 triangles. Arms are lifted by 50 degrees at rest: hanging down, the skin of arm and body would melt together, and sleeves would tear when the arm rises. That happened in the first try.
3. **Clothes, hair, face and blood are colours at the points**, with shade by rays.
4. **Weights** from the distance to each bone, at most four, never from left to right.
5. **Clips.** `gait()` builds a walk **from the ground up**: a foot on the ground goes back exactly as fast as the body goes forward, so it cannot slide; hips sink when a leg would be too long; then the leg angles are calculated. The keys are the pitch of the foot: heel first, flat, up on the toes, swing. `poses()` makes the rest from a few poses.
6. The same body with a quarter of the triangles for the crowd.

For a living person change `SKIN`, `SHIRT`, `PANTS`, `HAIR`, leave out `hurt`, use `lean` 3 instead of 12, arms `(4, 22, 18)` in `gait('walk', 1.4, 1.05, ...)`, and give the head no tilt. For faces that people know and look at closely, start from the free base people of MakeHuman (CC0) and project a painted face on them; a face from balls is good enough for enemies and for people farther than 3 m.

```bash
python3 tools/blender/person.py                                     # assets/zombie.glb, 9 seconds
$GODOT --headless --path . --import
$GODOT --headless --path . -s tools/bake_crowd.gd                   # assets/crowd.res
tools/run.sh anim 60                                                # foot test and /tmp/anim_walk.png, _run, _bite, _die
```

`anim` measures the speed of the foot on the ground (here 1.21 m/s for a body speed of 1.15, and 3.41 for 3.60) and makes pictures of eight moments of each clip from the side. **Look at them.** Knees must bend forward, elbows forward, heels touch first, no foot under the ground.

#### file: openworld/tools/blender/person.py
```python
"""python3 tools/blender/person.py   (pip install bpy numpy)   or   blender -b -P tools/blender/person.py
a zombie (or any person) with skin, bones and clips -> assets/zombie.glb. Blender: z is up, the face looks to -y, which becomes +z in the engine"""
import bpy, math, os, random, sys
from mathutils import Matrix, Vector, noise
from mathutils.bvhtree import BVHTree
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..', 'assets', 'zombie.glb'); V = Vector; rad = math.radians
bpy.ops.wm.read_factory_settings(use_empty=True); random.seed(4)
# ---------- 1. joints. Everything else follows from this table. Left is +x
J = dict(hips=(0, .01, .96), spine=(0, .015, 1.10), chest=(0, .02, 1.28), neck=(0, .015, 1.475), head=(0, -.005, 1.56), top=(0, -.01, 1.76))
L = dict(shoulder=(.045, .02, 1.43), arm=(.185, .02, 1.415), fore=(.245, .03, 1.13), hand=(.275, -.005, .885), tip=(.285, -.03, .72), thigh=(.095, .005, .925), shin=(.105, -.005, .50), foot=(.11, .03, .085), toe=(.115, -.115, .025), end=(.115, -.185, .025))
P = {k: V(v) for k, v in J.items()}
for k, v in L.items(): P[k + '.L'] = V(v); P[k + '.R'] = V((-v[0], v[1], v[2]))
BONES = [('hips', 'hips', 'spine', None), ('spine', 'spine', 'chest', 'hips'), ('chest', 'chest', 'neck', 'spine'), ('neck', 'neck', 'head', 'chest'), ('head', 'head', 'top', 'neck')]
for s in ('.L', '.R'): BONES += [('shoulder' + s, 'shoulder' + s, 'arm' + s, 'chest'), ('arm' + s, 'arm' + s, 'fore' + s, 'shoulder' + s), ('fore' + s, 'fore' + s, 'hand' + s, 'arm' + s), ('hand' + s, 'hand' + s, 'tip' + s, 'fore' + s), ('thigh' + s, 'thigh' + s, 'shin' + s, 'hips'), ('shin' + s, 'shin' + s, 'foot' + s, 'thigh' + s), ('foot' + s, 'foot' + s, 'toe' + s, 'shin' + s), ('toe' + s, 'toe' + s, 'end' + s, 'foot' + s)]
TURN = {s: Matrix.Rotation(math.radians(-50 * g), 3, 'Y') for s, g in (('.L', 1), ('.R', -1))}      # arms are written hanging down, then lifted by 50 degrees: with the hands beside the hips the skin of arm and body would melt together
def lift(p, s): o = P['arm' + s]; return o + TURN[s] @ (V(p) - o)
def drop_(p): s = '.L' if p.x > 0 else '.R'; o = P['arm' + s]; return o + TURN[s].inverted() @ (p - o)
# ---------- 2. the body: rows of balls along the limbs, melted into one closed skin
balls = []
def limb(pts):                                     # [(point, radius)] thick and thin like a real limb
    for (a, r0), (b, r1) in zip(pts, pts[1:]):
        a, b = V(a), V(b); n = max(2, int((b - a).length / .012))
        for i in range(n + 1): t = i / n; balls.append((a.lerp(b, t), r0 + (r1 - r0) * t))
def mid(a, b, t, off=(0, 0, 0)): return P[a].lerp(P[b], t) + V(off)
for x in (-.062, .062): limb([((x * 1.1, .02, .90), .098), ((x, .015, 1.02), .092), ((x, .01, 1.12), .088), ((x * 1.15, .005, 1.24), .098), ((x * 1.25, .015, 1.34), .092), ((x * .8, .02, 1.43), .06)])
limb([(P['neck'] - V((0, 0, .05)), .058), (P['head'], .052)]); limb([((0, .012, 1.655), .092), ((0, -.028, 1.655), .084)]); limb([((0, -.035, 1.60), .062), ((0, -.052, 1.575), .046)])
limb([((0, -.108, 1.645), .012), ((0, -.120, 1.618), .015)])                                              # nose
for s in ('.L', '.R'):
    sx = 1 if s == '.L' else -1; mark = len(balls); limb([(P['shoulder' + s], .062), (P['arm' + s], .062), (mid('arm' + s, 'fore' + s, .4), .050), (mid('arm' + s, 'fore' + s, .9), .039), (P['fore' + s], .039), (mid('fore' + s, 'hand' + s, .25), .041), (mid('fore' + s, 'hand' + s, .95), .025)])
    h = P['hand' + s]; limb([(h, .026), (h + V((.004 * sx, -.012, -.055)), .032), (h + V((.004 * sx, -.016, -.085)), .028)])
    for i in range(4): k = -.030 + i * .019; limb([(h + V((.006 * sx, k - .012, -.085)), .0115), (h + V((.004 * sx, k - .022, -.125)), .0105), (h + V((-.004 * sx, k - .036, -.160 + abs(i - 1) * .006)), .009)])
    limb([(h + V((0, -.030, -.03)), .014), (h + V((-.012 * sx, -.058, -.065)), .012), (h + V((-.018 * sx, -.066, -.095)), .010)]); balls[mark + 0:] = [(lift(p, s) if abs(p.x) > abs(P['arm' + s].x) else p, r) for p, r in balls[mark:]]
    limb([(P['thigh' + s] + V((-.012 * sx, .01, .02)), .092), (mid('thigh' + s, 'shin' + s, .35), .080), (mid('thigh' + s, 'shin' + s, .9), .056), (P['shin' + s], .054), (mid('shin' + s, 'foot' + s, .28, (0, .014, 0)), .056), (mid('shin' + s, 'foot' + s, .85), .037), (P['foot' + s], .040)])
    f = P['foot' + s]; limb([(f + V((0, .035, -.045)), .038), (f + V((0, -.05, -.045)), .040), (f + V((.004 * sx, -.13, -.050)), .038), (f + V((0, -.195, -.056)), .027)])      # shoe
for s in TURN:
    for k in ('fore', 'hand', 'tip'): P[k + s] = lift(P[k + s], s)
import numpy as np
C = np.array([list(b[0]) for b in balls]); R = np.array([b[1] for b in balls])
def field(q):                                      # distance to the melted shape, for many points at once
    out = np.full(len(q), 9.0, np.float32)
    for a in range(0, len(q), 20000):
        d = np.linalg.norm(q[a:a + 20000, None, :] - C[None], axis=2) - R[None]; m = d.min(1); out[a:a + 20000] = m - .010 * np.log(np.exp(-(d - m[:, None]) / .010).clip(1e-9).sum(1) / 6.0).clip(0)
    return out
me = bpy.data.meshes.new('raw'); vs, fs = [], []
for p, r in balls[::2]:                            # small balls first, one closed skin by voxel remesh, then pulled onto the smooth field
    o = len(vs); vs += [p + V((math.sin(a) * math.cos(b), math.sin(a) * math.sin(b), math.cos(a))) * r for a in (0.01, .8, 1.57, 2.34, 3.13) for b in [i * math.tau / 8 for i in range(8)]]
    fs += [(o + i * 8 + j, o + (i + 1) * 8 + j, o + (i + 1) * 8 + (j + 1) % 8, o + i * 8 + (j + 1) % 8) for i in range(4) for j in range(8)]
me.from_pydata(vs, [], fs); body = bpy.data.objects.new('zombie', me); bpy.context.collection.objects.link(body); bpy.context.view_layer.objects.active = body; body.select_set(True)
me.remesh_voxel_size = .011; bpy.ops.object.voxel_remesh(); me = body.data
def pull(times):
    for _ in range(times):
        q = np.empty(len(me.vertices) * 3, np.float32); me.vertices.foreach_get('co', q); q = q.reshape(-1, 3); f = field(q); e = .004
        g = np.stack([field(q + np.eye(3, dtype=np.float32)[i] * e) - f for i in range(3)], 1) / e; g /= np.linalg.norm(g, axis=1, keepdims=True) + 1e-6; q -= g * f[:, None] * .9; me.vertices.foreach_set('co', q.ravel()); me.update()
pull(2)
m = body.modifiers.new('d', 'DECIMATE'); m.ratio = 5200 / max(1, len(me.polygons) * 2); bpy.ops.object.modifier_apply(modifier='d'); me = body.data          # about 5,000 triangles for the near one
# ---------- 3. clothes and colours at the corners, shade by rays (cheap light map: free at run time)
bv = BVHTree.FromPolygons([v.co for v in me.vertices], [p.vertices for p in me.polygons]); rays = []
while len(rays) < 48:
    d = V((random.uniform(-1, 1), random.uniform(-1, 1), random.uniform(-1, 1)))
    if .1 < d.length < 1: rays.append(d.normalized())
SKIN, SHIRT, PANTS, SHOE, HAIR = V((.78, .80, .66)), V((.55, .33, .27)), V((.26, .30, .42)), V((.10, .085, .07)), V((.10, .08, .07)); col = me.color_attributes.new('Color', 'FLOAT_COLOR', 'POINT')
for v in me.vertices:
    p, n = v.co, v.normal; onarm = abs(p.x) > .20 and p.z > .85; q = drop_(p) if onarm else p; w = noise.noise(p * 9) * .5 + noise.noise(p * 31) * .25; hurt = noise.noise(p * 6 + V((3, 1, 7)))
    if p.z < .115: c = SHOE
    elif p.z < .955 + w * .02 and not onarm: c = PANTS
    elif p.z > 1.70 - (p.y > .02) * .11 - (p.y > -.045) * .035 + w * .02 and abs(p.x) < .13: c = HAIR
    elif p.z > 1.465 + w * .015: c = SKIN
    elif onarm and q.z < 1.20 + w * .05: c = SKIN                                                                                                   # short, torn sleeves
    else: c = SHIRT; v.co = p + n * .006                                                                                                                       # cloth stands off the skin a little
    if c is SKIN and (V((abs(p.x), p.y, p.z)) - V((.033, -.098, 1.665))).length < .021: c = V((.12, .06, .05))                                                      # eye sockets
    if c is SKIN and abs(p.x) < .030 and p.y < -.07 and abs(p.z - 1.578) < .010: c = V((.16, .03, .025))                                                               # mouth
    c = c * (1 + w * .5); c = c.lerp(V((.17, .015, .012)), max(0, min(1, (hurt - .22) * 6)) * .85) if c.z > .02 else c
    ao = sum(1 for d in rays if d.dot(n) > .05 and bv.ray_cast(p + n * .006, d, .35)[0] is None) / max(1, sum(1 for d in rays if d.dot(n) > .05)); c = c * (.35 + .65 * ao); col.data[v.index].color = (*[max(0, x) for x in c], 1)
for s in (1, -1):                                  # eyes: two small balls that catch the light
    bpy.ops.mesh.primitive_uv_sphere_add(segments=8, ring_count=5, radius=.0125, location=(.033 * s, -.094, 1.664)); e = bpy.context.object; k = e.data.color_attributes.new('Color', 'FLOAT_COLOR', 'POINT')
    for v in e.data.vertices: k.data[v.index].color = (.03, .03, .03, 1) if v.co.y < -.011 else (.85, .80, .55, 1)
    e.data.uv_layers.remove(e.data.uv_layers[0]); body.select_set(True); bpy.context.view_layer.objects.active = body; bpy.ops.object.join()
me = body.data; me.polygons.foreach_set('use_smooth', [True] * len(me.polygons)); mt = bpy.data.materials.new('skin'); mt.use_nodes = True; nt = mt.node_tree; at = nt.nodes.new('ShaderNodeVertexColor'); at.layer_name = 'Color'
nt.links.new(at.outputs[0], next(n for n in nt.nodes if n.type == 'BSDF_PRINCIPLED').inputs[0]); me.materials.clear(); me.materials.append(mt)          # without this link the exporter drops the colours
# ---------- 4. bones, and weights from the distance to each bone (at most 4 bones a point, soft over a few cm at the joints)
arm = bpy.data.armatures.new('rig'); rig = bpy.data.objects.new('rig', arm); bpy.context.collection.objects.link(rig); bpy.ops.object.select_all(action='DESELECT'); bpy.context.view_layer.objects.active = rig; rig.select_set(True); bpy.ops.object.mode_set(mode='EDIT')
for n, a, b, p in BONES:
    e = arm.edit_bones.new(n); e.head = P[a]; e.tail = P[b]; e.roll = 0
    if p: e.parent = arm.edit_bones[p]
bpy.ops.object.mode_set(mode='OBJECT')
def seg(p, a, b): t = max(0, min(1, (p - a).dot(b - a) / (b - a).length_squared)); return (p - a.lerp(b, t)).length
fat = dict(hips=.10, spine=.10, chest=.11, neck=.05, head=.09, shoulder=.06, arm=.05, fore=.035, hand=.03, thigh=.08, shin=.05, foot=.035, toe=.03)
for n, *_ in BONES: body.vertex_groups.new(name=n)
for v in me.vertices:
    ws = []
    for n, a, b, p in BONES:
        k = n.split('.')[0]
        if (n.endswith('.L') and v.co.x < -.004) or (n.endswith('.R') and v.co.x > .004): continue                                                          # the left never moves the right
        ws.append((max(0.0, seg(v.co, P[a], P[b]) - fat[k] * .5), n))
    ws.sort(); d0 = ws[0][0]; ws = [(math.exp(-(d - d0) / .016), n) for d, n in ws[:4]]; t = sum(w for w, _ in ws)
    for w, n in ws:
        if w / t > .02: body.vertex_groups[n].add([v.index], w / t, 'REPLACE')
far = body.copy(); far.data = me.copy(); far.name = 'far'; bpy.context.collection.objects.link(far); bpy.ops.object.select_all(action='DESELECT'); far.select_set(True); bpy.context.view_layer.objects.active = far; m = far.modifiers.new('d', 'DECIMATE'); m.ratio = .26; bpy.ops.object.modifier_apply(modifier='d')     # the same body with a quarter of the triangles, for the crowd
for o in (body, far): o.parent = rig; o.modifiers.new('rig', 'ARMATURE').object = rig
# ---------- 5. clips. A pose is a turn of every bone in world directions; helpers turn it into what the bone wants
ORDER = [b[0] for b in BONES]; PAR = {b[0]: b[3] for b in BONES}; REST = {n: arm.bones[n].matrix_local.to_3x3() for n in ORDER}
def X(a): return Matrix.Rotation(rad(a), 3, 'X')       # + leans forward / swings the leg BACK (the face looks to -y)
def Y(a): return Matrix.Rotation(rad(a), 3, 'Y')
def Z(a): return Matrix.Rotation(rad(a), 3, 'Z')
for pb in rig.pose.bones: pb.rotation_mode = 'QUATERNION'
rig.animation_data_create(); last = {}
def key(f, G, hip):                                  # G: bone -> world turn. Bones left out follow their parent
    W = {}
    for n in ORDER: W[n] = G.get(n) or W[PAR[n]]; q = (REST[n].inverted() @ ((W[PAR[n]].inverted() if PAR[n] else Matrix.Identity(3)) @ W[n]) @ REST[n]).to_quaternion(); pb = rig.pose.bones[n]; q = -q if n in last and last[n].dot(q) < 0 else q; last[n] = q; pb.rotation_quaternion = q; pb.keyframe_insert('rotation_quaternion', frame=f)
    pb = rig.pose.bones['hips']; pb.location = REST['hips'].inverted() @ V(hip); pb.keyframe_insert('location', frame=f)
def clip(name): a = bpy.data.actions.new(name); a.use_fake_user = True; rig.animation_data.action = a; last.clear()
L1 = (P['thigh.L'] - P['shin.L']).length; L2 = (P['shin.L'] - P['foot.L']).length; ANK = P['foot.L'].z
def cubic(ks, t):                                    # smooth loop through keys [(phase, value)]
    n = len(ks); t %= 1.0; i = max([j for j in range(n) if ks[j][0] <= t] or [n - 1]); g = lambda j: (ks[j % n][0] + j // n, ks[j % n][1]); (x0, y0), (x1, y1) = g(i), g(i + 1); sl = lambda j: (g(j + 1)[1] - g(j - 1)[1]) / (g(j + 1)[0] - g(j - 1)[0]); h = x1 - x0; u = (t - x0) / h
    return (2*u**3 - 3*u*u + 1) * y0 + (u**3 - 2*u*u + u) * h * sl(i) + (3*u*u - 2*u**3) * y1 + (u**3 - u*u) * h * sl(i + 1)
def gait(name, speed, T, stance, pitch, lift, drop, bob, lean, yaw, arms, limp=0.0, wide=.095):
    """a walk made from the ground up: a foot on the ground moves back exactly as fast as the body goes forward, so it can never slide. phase 0 = heel touches"""
    clip(name); N = round(T * 30); toe, heel = .145, -.045
    def ankle(ph):                                    # forward, up, pitch (+ toe up)
        ph %= 1.0; a = rad(cubic(pitch, ph))
        def ground(p): q = rad(cubic(pitch, p)); piv = heel if q > 0 else toe; return speed * T * (stance * .5 - p) + piv * (1 - math.cos(q)) - ANK * math.sin(q), ANK * math.cos(q) + abs(piv * math.sin(q))
        if ph <= stance: f, u = ground(ph)
        else: s = (ph - stance) / (1 - stance); (f0, u0), (f1, u1) = ground(stance), ground(0); e = s * s * (3 - 2 * s); f = f0 + (f1 - f0) * e; u = u0 + (u1 - u0) * s + lift * math.sin(math.pi * s)
        return f, u, a
    for i in range(N + 1):
        t = i / N; c, s_ = math.cos(math.tau * t), math.sin(math.tau * t); G = {}; hz = -drop + bob * math.cos(2 * math.tau * (t - .04)); hx = .018 * s_
        feet = {'.L': ankle(t), '.R': ankle(t + .5 + limp)}; top = P['thigh.L'].z
        for f, u, a in feet.values(): d = math.hypot(f, top + hz - u); hz -= max(0, d - (L1 + L2) * .995)                                                     # never overstretch a leg: lower the hips instead
        for sd, (f, u, a) in feet.items():
            up = top + hz - u; d = min(math.hypot(f, up), (L1 + L2) * .995); base = math.degrees(math.atan2(f, up)); A = math.degrees(math.acos(max(-1, min(1, (L1*L1 + d*d - L2*L2) / (2*L1*d))))); B = math.degrees(math.acos(max(-1, min(1, (L2*L2 + d*d - L1*L1) / (2*L2*d)))))
            sg = 1 if sd == '.L' else -1; out = Y(sg * 2); G['thigh' + sd] = X(-(base + A)) @ out; G['shin' + sd] = X(-(base - B)) @ out; G['foot' + sd] = Z(sg * 6) @ X(-math.degrees(a)); G['toe' + sd] = Z(sg * 6) @ X(-math.degrees(a) - (min(40, -math.degrees(a)) if a < 0 and u < ANK + .13 else 0))
        G['hips'] = Z(-yaw * c) @ X(lean * .3) @ Y(3 * s_); G['spine'] = Z(yaw * .1 * c) @ X(lean * .7); G['chest'] = Z(yaw * c) @ X(lean); G['neck'] = Z(yaw * .3 * c) @ X(lean * 1.1); G['head'] = X(lean * .3) @ Y(9 + 4 * s_)
        for sd, sg in (('.L', 1), ('.R', -1)): w = -sg * c; r, amp, el = arms[0] + (6 if sg > 0 else -9), arms[1], arms[2]; G['arm' + sd] = G['chest'] @ X(-(r + amp * w)) @ Y(sg * 43); G['fore' + sd] = G['chest'] @ X(-(r + amp * w + el)) @ Y(sg * 54); G['hand' + sd] = G['fore' + sd] @ X(28)
        key(i + 1, G, (hx, 0, hz))
W = [(0, 12), (.10, 0), (.32, 0), (.48, -14), (.62, -46), (.74, -26), (.90, 8)]; F = [(0, 6), (.07, 0), (.15, -8), (.32, -50), (.46, -78), (.74, -26), (.93, 6)]
gait('walk', 1.15, 1.30, .64, W, .035, .025, .014, 12, 9, (38, 9, 26), limp=.05); gait('run', 3.6, .72, .36, F, .20, .06, .035, 20, 12, (72, 16, 24))
def poses(name, ks):                                 # a clip from a few poses: (frame, lean, head, arm, elbow, twist, hips down)
    clip(name)
    for f, lean, head, ar, el, tw, down in ks:
        G = {'hips': X(lean * .3), 'spine': X(lean * .7) @ Z(tw * .5), 'chest': X(lean) @ Z(tw), 'head': X(head) @ Y(8)}; k = math.degrees(math.acos(max(-1, min(1, 1 - down / (L1 + L2)))))
        for sd, sg in (('.L', 1), ('.R', -1)): G['arm' + sd] = G['chest'] @ X(-ar - sg * 7) @ Y(sg * 42); G['fore' + sd] = G['chest'] @ X(-ar - el) @ Y(sg * 55); G['hand' + sd] = G['fore' + sd] @ X(25); G['thigh' + sd] = X(-k) @ Y(sg * 3); G['shin' + sd] = X(k * L1 / L2) @ Y(sg * 3); G['foot' + sd] = Z(sg * 8)
        key(f, G, (0, 0, -down))
poses('idle', [(1, 10, 14, 14, 18, 0, .012), (30, 13, 20, 18, 20, 5, .018), (60, 9, 8, 12, 16, -4, .012), (90, 10, 14, 14, 18, 0, .012)]); poses('bite', [(1, 12, 4, 40, 26, 0, .01), (8, -4, -14, 105, 40, -6, .01), (13, 34, 24, 82, 6, 8, .05), (24, 12, 4, 40, 26, 0, .01)]); poses('hit', [(1, 10, 8, 20, 20, 0, .01), (4, -16, -26, 6, 40, 22, .03), (12, 10, 8, 20, 20, 0, .01)])
clip('die'); I = Matrix.Identity(3)
for f, a, y, k in ((1, 0, 0, 0), (7, -14, -.05, 26), (16, -62, -.34, 38), (21, -90, -.86, 10), (24, -86, -.84, 14), (28, -90, -.86, 8)):      # falls on its back
    G = {'hips': X(a), 'chest': X(a * 1.04), 'head': X(a * 1.0 + k * .5)}
    for sd, sg in (('.L', 1), ('.R', -1)): G['thigh' + sd] = X(a - k * (1 + .3 * sg)); G['shin' + sd] = X(a + k * .8); G['arm' + sd] = X(a - k) @ Y(sg * (50 - abs(a) * .7)); G['fore' + sd] = X(a - k * 1.6) @ Y(sg * (50 - abs(a) * .55))
    key(f, G, (0, -y * .25, y))
bpy.context.scene.render.fps = 30; os.makedirs(os.path.dirname(OUT), exist_ok=True); bpy.ops.object.select_all(action='SELECT')
bpy.ops.export_scene.gltf(filepath=OUT, export_format='GLB', use_selection=True, export_animation_mode='ACTIONS')          # every action becomes a clip
me.calc_loop_triangles(); print('zombie.glb', len(me.vertices), 'points', len(me.loop_triangles), 'triangles', [a.name for a in bpy.data.actions], os.path.getsize(OUT) // 1024, 'KB')
```

#### file: openworld/tools/bake_crowd.gd
```gdscript
extends SceneTree
## godot --headless --path . -s tools/bake_crowd.gd     poses the "far" body of assets/zombie.glb on the CPU -> assets/crowd.res: 21 plain meshes, no bones to move later
func _init() -> void: _go.call_deferred()
func _go() -> void:
	await process_frame; var root: Node3D = load("res://assets/zombie.glb").instantiate(); get_root().add_child(root); var ap: AnimationPlayer = root.find_children("*", "AnimationPlayer", true, false)[0]; var sk: Skeleton3D = root.find_children("*", "Skeleton3D", true, false)[0]; var mi: MeshInstance3D; ap.callback_mode_process = AnimationMixer.ANIMATION_CALLBACK_MODE_PROCESS_MANUAL
	for m in root.find_children("*", "MeshInstance3D", true, false): if str(m.name).begins_with("far"): mi = m
	var out := {}; var a := mi.mesh.surface_get_arrays(0); var V: PackedVector3Array = a[Mesh.ARRAY_VERTEX]; var N: PackedVector3Array = a[Mesh.ARRAY_NORMAL]; var bo: PackedInt32Array = a[Mesh.ARRAY_BONES]; var we: PackedFloat32Array = a[Mesh.ARRAY_WEIGHTS]; var w := bo.size() / V.size()
	var jobs := []; for i in 8: jobs.append(["walk", i / 8.0, "walk%d" % i]); jobs.append(["run", i / 8.0, "run%d" % i])
	jobs += [["idle", 0.0, "idle0"], ["bite", 0.3, "bite0"], ["bite", 0.55, "bite1"], ["die", 0.35, "die0"], ["die", 0.99, "die1"], ["hit", 0.3, "hit0"]]
	for j in jobs:
		ap.play(j[0]); ap.seek(j[1] * ap.current_animation_length, true); ap.advance(0.0); sk.force_update_all_bone_transforms(); var T := []
		for b in mi.skin.get_bind_count():
			var id := mi.skin.get_bind_bone(b); if id < 0: id = sk.find_bone(mi.skin.get_bind_name(b))
			T.append(sk.get_bone_global_pose(id) * mi.skin.get_bind_pose(b))
		var v2 := V.duplicate(); var n2 := N.duplicate()
		for i in V.size():
			var p := Vector3.ZERO; var n := Vector3.ZERO
			for k in w: var q := we[i * w + k]; if q > 0.0: var t: Transform3D = T[bo[i * w + k]]; p += (t * V[i]) * q; n += (t.basis * N[i]) * q
			v2[i] = p; n2[i] = n.normalized()
		var c := []; c.resize(Mesh.ARRAY_MAX); c[Mesh.ARRAY_VERTEX] = v2; c[Mesh.ARRAY_NORMAL] = n2; c[Mesh.ARRAY_COLOR] = a[Mesh.ARRAY_COLOR]; c[Mesh.ARRAY_INDEX] = a[Mesh.ARRAY_INDEX]
		var m := ArrayMesh.new(); m.add_surface_from_arrays(Mesh.PRIMITIVE_TRIANGLES, c); out[j[2]] = m
	var r := Resource.new(); r.set_meta("poses", out); ResourceSaver.save(r, "res://assets/crowd.res", ResourceSaver.FLAG_COMPRESS); print("crowd.res ", out.size(), " poses of ", V.size(), " points"); quit()
```

#### file: openworld/tools/t/anim.gd
```gdscript
extends "_h.gd"
## pictures of every clip from the side, near body above, far body below, and the foot test: a foot on the ground must not slide
func run() -> void:
	await go(1); m.hud.visible = false; m.player.hands.visible = false; G.hour = 10.0; m.light(); m.zombies.clear(); m.zombies.most = 0; var o: Vector3 = m.player.global_position + Vector3(0, 60, 0); var cam := Camera3D.new(); add_child(cam); cam.fov = 38; cam.position = o + Vector3(9.4, 1.6, 0.0); cam.look_at(o + Vector3(0, -0.2, 0)); cam.make_current()
	var sk: Node = m.zombies.skins; var ps: PackedScene = load("res://assets/zombie.glb"); var far: Dictionary = load("res://assets/crowd.res").get_meta("poses"); var all := []
	for k in ["walk", "run", "bite", "die"]:
		for i in 8:
			var r: Node3D = ps.instantiate(); add_child(r); all.append(r); r.position = o + Vector3(0, 0.25, 4.2 - i * 1.2); if k == "die": r.position.x += 0.0
			var ap: AnimationPlayer = r.find_children("*", "AnimationPlayer", true, false)[0]; ap.callback_mode_process = AnimationMixer.ANIMATION_CALLBACK_MODE_PROCESS_MANUAL; ap.play(k); ap.seek(i / 8.0 * ap.current_animation_length, true); ap.advance(0.0)
			for x in r.find_children("*", "MeshInstance3D", true, false): x.visible = not str(x.name).begins_with("far"); x.material_override = sk._mat("walker")
			if far.has(k + str(i)): var f := MeshInstance3D.new(); f.mesh = far[k + str(i)]; f.material_override = sk._mat("runner"); add_child(f); all.append(f); f.position = o + Vector3(0, -2.0, 4.2 - i * 1.2)
		await shot("anim_" + k); for x in all: x.queue_free()
		all.clear(); await w(1)
	var r: Node3D = ps.instantiate(); add_child(r); var ap: AnimationPlayer = r.find_children("*", "AnimationPlayer", true, false)[0]; var s: Skeleton3D = r.find_children("*", "Skeleton3D", true, false)[0]; ap.callback_mode_process = AnimationMixer.ANIMATION_CALLBACK_MODE_PROCESS_MANUAL
	for q in [["walk", 1.15, 0.12, 0.30], ["run", 3.6, 0.08, 0.15]]:          # the flat part of the step: the ankle must go back as fast as the body goes forward
		ap.play(q[0]); var L := ap.current_animation_length; var z := []; for t in [q[2], q[3]]: ap.seek(t * L, true); ap.advance(0.0); z.append((r.global_transform * s.global_transform * s.get_bone_global_pose(s.find_bone("foot_L" if s.find_bone("foot_L") >= 0 else "foot.L"))).origin.z)
		var v: float = (z[0] - z[1]) / ((q[3] - q[2]) * L); print("TEST ", "ok    " if absf(v - q[1]) < q[1] * 0.12 else "FAIL  ", q[0], ": the foot goes back with %.2f m/s, the body goes %.2f" % [v, q[1]])
```

## In the game: `skins.gd`

The nearest seven get a real body with bones. Within 10 m it moves every frame, to 18 m every second, farther away every fourth: nobody sees it, and it saves most of the work. All others are ready posed meshes, one MultiMesh for each pose. `zombies.gd` finds this file and `assets/zombie.glb` by itself; without them it draws the simple ones.

#### file: openworld/scripts/skins.gd
```gdscript
class_name Skins extends Node3D
## near zombies: real skeletons, moved by hand and not every frame. Far ones: ready posed meshes, one MultiMesh for each pose
class S:
	var root: Node3D
	var ap: AnimationPlayer
	var mi: MeshInstance3D
	var z = null
	var clip := ""
	var ph := 0.0
	var wait := 0
var z: Zombies
var pool: Array[S] = []
var most := 7                    # how many real skeletons, from the quality level
var crowd := {}                  # pose -> MultiMesh
var mats := {}
var tick := 0

func _mat(kind: String) -> ShaderMaterial:
	if not mats.has(kind): var m := ShaderMaterial.new(); m.shader = load("res://shaders/person.gdshader"); m.set_shader_parameter("tint", D.ZOMBIES[kind][5]); mats[kind] = m
	return mats[kind]
func _ready() -> void:
	z.stride = Vector2(1.15 * 1.30, 3.6 * 0.72)                                  # speed x length of the clips, so the feet stay where they are put
	var ps: PackedScene = load("res://assets/zombie.glb")
	for i in 12:
		var s := S.new(); s.root = ps.instantiate(); add_child(s.root); s.ap = s.root.find_children("*", "AnimationPlayer", true, false)[0]; s.ap.callback_mode_process = AnimationMixer.ANIMATION_CALLBACK_MODE_PROCESS_MANUAL
		for m in s.root.find_children("*", "MeshInstance3D", true, false):
			if str(m.name).begins_with("far"): m.queue_free()
			else: s.mi = m
		for k in ["walk", "run", "idle"]: s.ap.get_animation(k).loop_mode = Animation.LOOP_LINEAR
		s.root.visible = false; pool.append(s)
	var far: Resource = load("res://assets/crowd.res"); var white := _mat("walker").duplicate(); white.set_shader_parameter("tint", Color.WHITE)
	for k in far.get_meta("poses"):
		var mm := MultiMesh.new(); mm.transform_format = MultiMesh.TRANSFORM_3D; mm.use_colors = true; mm.mesh = far.get_meta("poses")[k]; mm.instance_count = 24; mm.visible_instance_count = 0
		var i := MultiMeshInstance3D.new(); i.multimesh = mm; i.material_override = white; i.custom_aabb = AABB(Vector3(-3000, -100, -3000), Vector3(6000, 600, 6000)); add_child(i); crowd[k] = mm

func _clip(o) -> String:
	match o.st:
		"dead": return "die"
		"bite": return "bite"
		"stagger": return "hit"
	return "idle" if o.ph == o.ph0 else ("run" if o.run > 0.5 else "walk")
func draw(l: Array) -> void:
	tick += 1; var near := l.filter(func(o): return o.d < 34.0); near.sort_custom(func(a, b): return a.d < b.d); near.resize(mini(near.size(), most))
	for s in pool: if s.z != null and not near.has(s.z): s.z = null; s.root.visible = false
	for k in crowd: crowd[k].visible_instance_count = 0
	var at: Vector3 = z.m.player.global_position
	for o in l:
		var b := Basis(Vector3.UP, o.yaw).scaled(Vector3.ONE * o.size); var t := Transform3D(b, o.body.global_position); var c := _clip(o)
		if near.has(o): _near(o, t, c); o.ph0 = o.ph; continue
		var k: String = c + str(int(o.ph * 8.0) % 8) if c in ["walk", "run"] else ("bite1" if c == "bite" and o.t < 0.5 else ("die1" if c == "die" and o.t < 5.4 else c + "0"))
		if not crowd.has(k): k = "idle0"
		var mm: MultiMesh = crowd[k]; if mm.visible_instance_count < mm.instance_count: mm.set_instance_transform(mm.visible_instance_count, t); mm.set_instance_color(mm.visible_instance_count, D.ZOMBIES[o.kind][5]); mm.visible_instance_count += 1
		if (tick + o.get_instance_id()) % 4 == 0: o.ph0 = o.ph
func _near(o, t: Transform3D, c: String) -> void:
	var s: S = null
	for q in pool: if q.z == o: s = q; break
	if s == null:
		for q in pool: if q.z == null: s = q; break
		if s == null: return
		s.z = o; s.clip = ""; s.root.visible = true; s.mi.material_override = _mat(o.kind)
	s.root.global_transform = t; s.wait -= 1
	var fresh := s.clip == ""
	if c != s.clip: s.ap.play(c, 0.0 if fresh else 0.18); s.clip = c; s.wait = 0; if c in ["walk", "run"]: s.ph = o.ph; s.ap.seek(o.ph * s.ap.current_animation_length, true)
	if s.wait > 0: return
	s.wait = 1 if o.d < 10.0 else (2 if o.d < 18.0 else 4); var L := s.ap.current_animation_length; var now := s.ap.current_animation_position                     # far ones move every second or fourth frame. Nobody sees it, and it saves most of the work
	match c:
		"walk", "run": s.ap.advance(fposmod(o.ph - s.ph, 1.0) * L); s.ph = o.ph
		"idle": s.ap.advance(get_process_delta_time() * s.wait)
		"bite": s.ap.advance(maxf(0.0, minf(0.8 - o.t, L) - now))
		"hit": s.ap.advance(maxf(0.0, minf(0.28 - o.t, L) - now))
		"die": s.ap.advance(maxf(0.0, minf(6.0 - o.t, L - 0.01) - now))
```

#### file: openworld/shaders/person.gdshader
```glsl
shader_type spatial;
render_mode specular_disabled;
// skin and cloth. The light wraps round the body a little and glows through thin, red parts: a cheap stand-in for light inside the skin
uniform vec3 tint : source_color = vec3(1.0);
varying vec3 c;
void vertex() { c = COLOR.rgb * tint; }
void fragment() { ALBEDO = c; ROUGHNESS = 0.9; EMISSION = c * vec3(1.0, 0.75, 0.6) * pow(1.0 - clamp(dot(NORMAL, VIEW), 0.0, 1.0), 3.0) * 0.06; }
void light() { float w = clamp((dot(NORMAL, LIGHT) + 0.35) / 1.35, 0.0, 1.0); vec3 s = mix(vec3(1.0, 0.45, 0.30), vec3(1.0), smoothstep(0.0, 0.45, w)); DIFFUSE_LIGHT += LIGHT_COLOR * ATTENUATION * w * s / PI; }
```

## Sounds and voices

- Start with sounds from numbers (`sfx.gd`, `make_sounds.gd`). They are yours and small.
- Recorded ones: only with a licence that allows it. Mono for things in the world, `.ogg` for long, `.wav` for short.
- Several versions of each sound, a slightly different pitch each time, never the same twice in a row.
- Computer voices sound flat. They are fine for short radio lines, not for feelings. Say that to the user before they expect more.

## Pictures and icons

- Draw icons as white shapes on see-through ground, one size, one line width. Colour them in the game.
- An Android icon has two layers. The outer third is cut off by the phone: keep the subject in the middle.
