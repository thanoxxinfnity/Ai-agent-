# Realistic graphics for 3D games

**The rule: a 3D game never ships with flat colours.** Whatever the engine, every 3D game you build or upgrade gets the twelve effects below without being asked. Leave one out only when the scene has nothing for it (no water: no mirror and no caustics), when the phone cannot carry it, or when the user wants another look (cartoon, low-poly, pixel art). Then say which you left out and why. 2D games: not this page.

## 1. The twelve effects
| # | Effect | What it is for | What goes wrong |
|---|---|---|---|
| 1 | Procedural noise | grain in sand, soil, walls | visible tiles: use seamless noise and vary the size |
| 2 | Normal mapping | fine cracks and ripples in rock and ground without more triangles | too strong looks like plastic foil |
| 3 | Roughness maps | only chrome, glass, wet things and polish mirror; sand, cloth and rubber stay dull | one roughness for all: everything looks like clay |
| 4 | Ambient occlusion | dark corners and crevices | black smears: keep it light |
| 5 | Soft directional shadows | cars, trees and people stand on the ground | shadow area too large: blurry blocks. Let it follow the player |
| 6 | Subsurface scattering | flags, sails, leaves, ears glow with the sun behind them | on thick things it looks like wax |
| 7 | Planar reflection | a lake shows the scene upside down | draws the scene twice: one mirror per scene, half size or less |
| 8 | Water caustics | dancing light on the lake bed | only under water, fading with depth |
| 9 | Fresnel rim light | edges stand out from the background | keep it faint, never a glowing outline |
| 10 | Volumetric fog | depth in a canyon, thick below, thin above, warm towards the sun | too thick: everything turns grey |
| 11 | Emissive bloom | fire, sparks, lamps, neon | only what is brighter than white may glow, not the sky |
| 12 | ACES filmic tone mapping | one film-like colour for the whole picture | applied once, at the very end |

The order that pays most when time is short: 12, 5, 3, 2 with 1, 10, 4, 11, then water, then 9 and 6.

## 2. Ready-made kits
Do not write these from memory. Fetch the file into the game's folder, check it, and use it (MIT licence, no pictures inside, everything is computed at the start):

```
B=https://raw.githubusercontent.com/thanoxxinfnity/Ai-agent-/6c00e6fd273065ef9018e331dae715efce664b36/kits
curl -fsSL $B/realkit.js -o realkit.js      # three.js
curl -fsSL $B/real_look.gd -o real_look.gd  # Godot 4
echo "cda64a912ef9eb89bd5ccd404f8345f95e9be5cbaccf9559ff7c155fea1daae3  realkit.js" | sha256sum -c      # or: 4b2b60eb433b463556160525403d8e1d4dfc6d1ebe64e0358fdd0b3cc4427318  real_look.gd
```
Without a shell, import the first one straight from `https://cdn.jsdelivr.net/gh/thanoxxinfnity/Ai-agent-@6c00e6fd273065ef9018e331dae715efce664b36/kits/realkit.js`.

### three.js (WebGLRenderer, checked with three 0.187.0)
Import map: `"three": "https://cdn.jsdelivr.net/npm/three@0.187.0/build/three.module.js"`, `"three/addons/": "https://cdn.jsdelivr.net/npm/three@0.187.0/examples/jsm/"`. For a game that must run offline, put both into the folder.

```js
import * as K from './realkit.js';
const sun = K.sun(scene, { dir: [-6, 6, -3.5] });                       // 5; each frame: sun.follow(player.position)
K.heightFog(scene, sun, { density: 0.012, falloff: 0.15, base: 0 });    // 10; call it BEFORE any material is made
scene.add(new THREE.HemisphereLight(0xbcd4ff, 0x9a6a45, 1.1));          // light from the sky, else shadows are black
const sand = K.caustics(K.surface({ dark: 0xb07a48, light: 0xe6bd85, scale: 8, bump: 1.6, repeat: 10 }), { level: -0.35 });  // 1 2 3 4 and 8
const rock = K.surface({ dark: 0x6e3520, light: 0xd08a5a, scale: 4, octaves: 6, bump: 5, stretch: [1, 3], repeat: 2, seed: 3 });
const chrome = K.rim(new THREE.MeshStandardMaterial({ color: 0xffffff, metalness: 1, roughness: 0.08 }));                    // 3 and 9
const flag = K.thin(new THREE.MeshStandardMaterial({ color: 0xe0462a }), sun);                                               // 6
const fire = new THREE.MeshStandardMaterial({ color: 0, emissive: 0xff6a1a, emissiveIntensity: 5 });                         // 11
const lake = K.water(new THREE.CircleGeometry(7, 48), sun); lake.position.set(-3, -0.35, 1); scene.add(lake);                // 7
const stage = K.stage(renderer, scene, camera);                          // 11 and 12; instead of renderer.render: stage.render(dt), dt in seconds
```
- Every mesh: `castShadow` and `receiveShadow` true. Geometry needs uv and normals (`computeVertexNormals()` after you move vertices).
- Metal needs something to mirror, or it is black: `scene.environment = new THREE.PMREMGenerator(renderer).fromScene(skyScene, 0.02).texture`, where `skyScene` holds a sky colour, a ground colour and one very bright ball as the sun.
- The lake bed must really be lower than the water: dig a hollow into the ground, or caustics have nowhere to fall.
- `stage` measures the time per frame; after two slow seconds it lowers the resolution, then switches the glow off.

### Godot 4 (checked with 4.4.1 and 4.8 in the Compatibility renderer)
```gdscript
RealLook.world(self)                                   # 10 11 12, and 4 once more in Forward+
RealLook.sun(self, Vector3(-55, -60, 0))               # 5
var sand := RealLook.surface(Color(0.55, 0.36, 0.2), Color(0.92, 0.76, 0.52), 0.02, 5.0)            # 1 2 3 4
RealLook.caustics(sand, -0.3)                          # 8
ground.layers = 1 << 19                                # the mirror must not see the lake bed
RealLook.water(self, plane_mesh, -0.3, camera)         # 7, needs a flat mesh and the player's camera
flag.material_override = RealLook.thin(cloth)          # 6
car.material_override = RealLook.rim(RealLook.surface(Color(0.1, 0.3, 0.5), Color(0.2, 0.5, 0.7), 0.01, 0.5, Vector2(0.3, 0.5)))  # 9
fire.material_override = RealLook.glowing(Color(1, 0.4, 0.1))   # 11
```
- Phone games use the Mobile renderer (`renderer/rendering_method="mobile"`). Screen-space occlusion and true volumetric fog exist only in Forward+; the kit then uses height fog and the occlusion texture instead. Set nothing that the renderer does not have.
- Noise textures are computed in the background: they can be missing in the first frames. Show the loading screen a moment longer.

### Other engines
Unity (URP): Lit material with normal, mask and occlusion maps, soft shadows, a Volume with Tonemapping ACES, Bloom (threshold 1) and fog, a planar reflection camera, Shader Graph for Fresnel, caustics and light through cloth. Unreal: these are built in (Lumen or a planar reflection, Subsurface shading, Exponential Height Fog with volumetric fog, Fresnel node, filmic tone mapper); set them, do not rebuild them. Load `unity-csharp-scripting` or `unreal-blueprints` for how to work there.

## 3. Phone budget
- 60 pictures a second on an ordinary phone, 30 at the very least. Up to about 150 draw calls and 200,000 triangles in view; repeat rocks and grass with InstancedMesh or MultiMesh.
- Textures 256 px on a phone, 512 on a computer; 1 shadow light, map 1024; mirror 256; pixel ratio at most 1.5.
- Too slow? Take away in this order: glow, mirror size, pixel ratio, shadow map size. Colours, normal maps, roughness and tone mapping stay: they cost almost nothing.

## 4. Check with your eyes
Take a picture from the player's camera and look at it: ground (grain, no tiles), an edge in the light, a corner, the shadow under the car or person, chrome beside rubber, the flag with the sun behind it, the lake from flat above and along the surface, far rocks in the fog, fire, bright areas that are not burnt out. Repair what looks flat, grey or burnt and look again. Then measure the time per frame. A test in a browser without a graphics card says nothing about a phone's speed: tell the user that.
