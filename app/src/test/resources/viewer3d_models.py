# Writes small test models in every format the 3D viewer reads into the folder given: a cube in each, a glTF with its buffer in a
# separate file, a GLB with an animation, point clouds, and a broken file.
import json, os, struct, sys, zipfile

out = sys.argv[1]
os.makedirs(out, exist_ok=True)
P = lambda n: os.path.join(out, n)

V = [(-1, -1, -1), (1, -1, -1), (1, 1, -1), (-1, 1, -1), (-1, -1, 1), (1, -1, 1), (1, 1, 1), (-1, 1, 1)]
F = [(0, 2, 1), (0, 3, 2), (4, 5, 6), (4, 6, 7), (0, 1, 5), (0, 5, 4), (2, 3, 7), (2, 7, 6), (1, 2, 6), (1, 6, 5), (0, 4, 7), (0, 7, 3)]


def normal(a, b, c):
    u = [b[i] - a[i] for i in range(3)]; v = [c[i] - a[i] for i in range(3)]
    n = (u[1] * v[2] - u[2] * v[1], u[2] * v[0] - u[0] * v[2], u[0] * v[1] - u[1] * v[0])
    l = sum(x * x for x in n) ** 0.5 or 1
    return tuple(x / l for x in n)


def gltf(animated):
    pos = b"".join(struct.pack("<3f", *v) for v in V)
    idx = b"".join(struct.pack("<3H", *f) for f in F)
    buf = pos + idx
    j = {"asset": {"version": "2.0", "generator": "aura-test"}, "scene": 0, "scenes": [{"nodes": [0]}],
         "nodes": [{"mesh": 0, "name": "Cube"}],
         "meshes": [{"primitives": [{"attributes": {"POSITION": 0}, "indices": 1, "material": 0}]}],
         "materials": [{"pbrMetallicRoughness": {"baseColorFactor": [0.9, 0.3, 0.2, 1], "metallicFactor": 0.1, "roughnessFactor": 0.6}}],
         "accessors": [{"bufferView": 0, "componentType": 5126, "count": 8, "type": "VEC3", "min": [-1, -1, -1], "max": [1, 1, 1]},
                       {"bufferView": 1, "componentType": 5123, "count": 36, "type": "SCALAR"}],
         "bufferViews": [{"buffer": 0, "byteOffset": 0, "byteLength": len(pos)}, {"buffer": 0, "byteOffset": len(pos), "byteLength": len(idx)}]}
    if animated:   # a turn around Y over one second
        t = struct.pack("<2f", 0, 1)
        r = struct.pack("<4f", 0, 0, 0, 1) + struct.pack("<4f", 0, 0.7071068, 0, 0.7071068)
        o = len(buf)
        buf += t + r
        j["bufferViews"] += [{"buffer": 0, "byteOffset": o, "byteLength": len(t)}, {"buffer": 0, "byteOffset": o + len(t), "byteLength": len(r)}]
        j["accessors"] += [{"bufferView": 2, "componentType": 5126, "count": 2, "type": "SCALAR", "min": [0], "max": [1]},
                           {"bufferView": 3, "componentType": 5126, "count": 2, "type": "VEC4"}]
        j["animations"] = [{"name": "Turn", "samplers": [{"input": 2, "output": 3}], "channels": [{"sampler": 0, "target": {"node": 0, "path": "rotation"}}]}]
    while len(buf) % 4:
        buf += b"\0"
    j["buffers"] = [{"byteLength": len(buf)}]
    return j, buf


j, buf = gltf(True)
js = json.dumps(j).encode()
js += b" " * (-len(js) % 4)
with open(P("cube.glb"), "wb") as f:
    f.write(struct.pack("<4sII", b"glTF", 2, 12 + 8 + len(js) + 8 + len(buf)))
    f.write(struct.pack("<I4s", len(js), b"JSON") + js + struct.pack("<I4s", len(buf), b"BIN\0") + buf)

j, buf = gltf(False)
j["buffers"][0]["uri"] = "cube.bin"   # beside the .gltf: the viewer must be able to read it
open(P("cube.gltf"), "w").write(json.dumps(j))
open(P("cube.bin"), "wb").write(buf)

open(P("cube.mtl"), "w").write("newmtl red\nKd 0.9 0.2 0.2\n")
open(P("cube.obj"), "w").write("mtllib cube.mtl\no Cube\n" + "".join("v %d %d %d\n" % v for v in V) + "usemtl red\n" +
                                "".join("f %d %d %d\n" % (a + 1, b + 1, c + 1) for a, b, c in F))

with open(P("cube.stl"), "wb") as f:
    f.write(b"aura test".ljust(80, b"\0") + struct.pack("<I", len(F)))
    for a, b, c in F:
        f.write(struct.pack("<3f", *normal(V[a], V[b], V[c])) + b"".join(struct.pack("<3f", *V[i]) for i in (a, b, c)) + b"\0\0")
open(P("cube_ascii.stl"), "w").write("solid cube\n" + "".join(
    "facet normal %f %f %f\nouter loop\n%sendloop\nendfacet\n" % (normal(V[a], V[b], V[c]) + ("".join("vertex %d %d %d\n" % V[i] for i in (a, b, c)),))
    for a, b, c in F) + "endsolid cube\n")

open(P("cube.ply"), "w").write("ply\nformat ascii 1.0\nelement vertex 8\nproperty float x\nproperty float y\nproperty float z\n"
                               "element face 12\nproperty list uchar int vertex_indices\nend_header\n" +
                               "".join("%d %d %d\n" % v for v in V) + "".join("3 %d %d %d\n" % f for f in F))
pts = [(x / 10.0, y / 10.0, ((x * y) % 7) / 10.0) for x in range(10) for y in range(10)]
open(P("cloud.ply"), "w").write("ply\nformat ascii 1.0\nelement vertex %d\nproperty float x\nproperty float y\nproperty float z\nend_header\n" % len(pts) +
                                "".join("%f %f %f\n" % p for p in pts))
open(P("cloud.xyz"), "w").write("".join("%f %f %f\n" % p for p in pts))

floats = " ".join("%d %d %d" % v for v in V)
tri = " ".join("%d %d %d" % f for f in F)
open(P("cube.dae"), "w").write("""<?xml version="1.0" encoding="utf-8"?>
<COLLADA xmlns="http://www.collada.org/2005/11/COLLADASchema" version="1.4.1">
 <asset><unit name="meter" meter="1"/><up_axis>Y_UP</up_axis></asset>
 <library_geometries><geometry id="cube" name="cube"><mesh>
  <source id="cube-pos"><float_array id="cube-pos-array" count="24">%s</float_array>
   <technique_common><accessor source="#cube-pos-array" count="8" stride="3"><param name="X" type="float"/><param name="Y" type="float"/><param name="Z" type="float"/></accessor></technique_common></source>
  <vertices id="cube-verts"><input semantic="POSITION" source="#cube-pos"/></vertices>
  <triangles count="12"><input semantic="VERTEX" source="#cube-verts" offset="0"/><p>%s</p></triangles>
 </mesh></geometry></library_geometries>
 <library_visual_scenes><visual_scene id="scene"><node id="node"><instance_geometry url="#cube"/></node></visual_scene></library_visual_scenes>
 <scene><instance_visual_scene url="#scene"/></scene>
</COLLADA>
""" % (floats, tri))

model = ('<?xml version="1.0" encoding="UTF-8"?>\n<model unit="millimeter" xmlns="http://schemas.microsoft.com/3dmanufacturing/core/2015/02">'
         '<resources><object id="1" type="model"><mesh><vertices>' + "".join('<vertex x="%d" y="%d" z="%d"/>' % v for v in V) +
         '</vertices><triangles>' + "".join('<triangle v1="%d" v2="%d" v3="%d"/>' % f for f in F) +
         '</triangles></mesh></object></resources><build><item objectid="1"/></build></model>')
with zipfile.ZipFile(P("cube.3mf"), "w") as z:
    z.writestr("[Content_Types].xml", '<?xml version="1.0" encoding="UTF-8"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">'
               '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>'
               '<Default Extension="model" ContentType="application/vnd.ms-package.3dmanufacturing-3dmodel+xml"/></Types>')
    z.writestr("_rels/.rels", '<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
               '<Relationship Target="/3D/3dmodel.model" Id="rel0" Type="http://schemas.microsoft.com/3dmanufacturing/2013/01/3dmodel"/></Relationships>')
    z.writestr("3D/3dmodel.model", model)

open(P("broken.glb"), "wb").write(b"this is not a model at all" * 10)
print("\n".join(sorted(os.listdir(out))))
