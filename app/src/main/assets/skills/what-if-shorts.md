# What-if Shorts in 3D

A "what happens if" question becomes a vertical 3D film (1080x1920, 30 fps, 8 to 30 s) with real light, a moving camera, captions and sound. It is drawn with three.js in a browser without a window, on the processor: no graphics card, no Blender, about 100 MB. Everything below was run that way. The end result is always an .mp4.

No sandbox: say that a video needs one (Settings > Sandbox) and offer the same scene as a web page.

## 1. The answer first

1. Look the facts up (web_search, read_url). One number the viewer remembers is enough, with its source in your reply. Two sources disagree: leave the number out. What you only assume is not shown as a fact.
2. Work the number out again yourself. Example: tides follow 1 / distance³, so half the distance is 2³ = 8 times.
3. Whatever is not true to scale, sped up or exaggerated says so in the small note on top of the picture.

## 2. Plan the shots, then build

Write a table: seconds, what the viewer learns, what is seen, where the camera goes, sound. Three to five shots.

- **Second 0 already shows the event** or its result, never a title card or an empty planet.
- Each shot proves one new thing. A shot in which nothing new appears for 2 seconds is cut or gets a new view.
- The change itself is on screen from start to end, not a before and an after.
- Give it a size: a lighthouse, a person, a house, a coin beside the big thing.
- The picture is tall and narrow: the subject sits in the middle third and fits the width. Two things side by side need the camera far back or above, or one of them closer. Do not guess camera distances: `fit(camera, objectOrList, [direction], fill)` from kit.js measures the objects and computes them, after they were placed for this moment (`[x, y, z, radius]` instead of an object keeps the view steady while things move); change the direction and `fill` slowly over k for movement (0.6 to 0.85 for a whole thing, up to 1.6 only for a deliberate close-up of a surface). Everything that flies apart counts in the radius. Bumps: `h` between 0.005 and 0.03 of the object's size; more looks like dirt.
- Caption: at most 7 words, two lines, on screen for at least 1.4 s. Say what the picture cannot say.
- Change scene kinds: close to the ground, then far away, then inside.
- The last shot is the payoff and stays still enough to be understood.

Every film has its own question, objects, colours and camera. The example in section 4 is there to read, not to hand over again with new words.

## 3. Set up once

Take `render.mjs` from skill `video-animation`, section 3, with its install line, then:
```bash
cd ~/clip && npm i three esbuild
```

`video.html`:
```html
<!doctype html><meta charset="utf-8">
<style>
  html, body { margin: 0; width: 1080px; height: 1920px; overflow: hidden; background: #000 }
  canvas { position: absolute; inset: 0 }
  .t { position: absolute; left: 70px; right: 70px; text-align: center; font: 800 76px/1.15 system-ui, sans-serif; color: #fff; text-shadow: 0 4px 24px #000c, 0 0 4px #000 }
  #cap { bottom: 420px } #note { top: 270px; font-size: 36px; font-weight: 600; opacity: .85 }
</style>
<body><div id="note" class="t"></div><div id="cap" class="t"></div><script src="scene.bundle.js"></script>
```

`kit.js` (film player, noise materials, stars; use it as it is):
```js
import * as THREE from 'three';
export { THREE };
export const clamp = (x, a = 0, b = 1) => Math.min(b, Math.max(a, x));
export const ease = (t, a, b) => { const x = clamp((t - a) / (b - a)); return x * x * (3 - 2 * x) };      // 0 before a, 1 after b
export const mix = (a, b, k) => a + (b - a) * k;
export const rng = s => () => { s |= 0; s = s + 0x6D2B79F5 | 0; let t = Math.imul(s ^ s >>> 15, 1 | s); t = t + Math.imul(t ^ t >>> 7, 61 | t) ^ t; return ((t ^ t >>> 14) >>> 0) / 4294967296 };
export const NOISE = `float h3(vec3 p){p=fract(p*.3183099+.1);p*=17.;return fract(p.x*p.y*p.z*(p.x+p.y+p.z));}
float n3(vec3 x){vec3 i=floor(x),f=fract(x);f=f*f*(3.-2.*f);return mix(mix(mix(h3(i),h3(i+vec3(1,0,0)),f.x),mix(h3(i+vec3(0,1,0)),h3(i+vec3(1,1,0)),f.x),f.y),mix(mix(h3(i+vec3(0,0,1)),h3(i+vec3(1,0,1)),f.x),mix(h3(i+vec3(0,1,1)),h3(i+vec3(1,1,1)),f.x),f.y),f.z);}
float fbm(vec3 p){float a=.5,s=0.;for(int i=0;i<6;i++){s+=a*n3(p);p=p*2.03+1.7;a*=.5;}return s;}`;
/** a real material (light, shadow, roughness) whose colour, roughness and bumps come from noise. code sets c, r and h from p (object space) */
export function skin(code, opts = {}) {
  const m = new THREE.MeshStandardMaterial({ roughness: 1, ...opts });
  m.userData.u = { uT: { value: 0 } };
  m.onBeforeCompile = s => {
    Object.assign(s.uniforms, m.userData.u);
    s.vertexShader = s.vertexShader.replace('#include <common>', '#include <common>\nvarying vec3 vP;').replace('#include <begin_vertex>', '#include <begin_vertex>\nvP = position;');
    s.fragmentShader = s.fragmentShader.replace('#include <common>', `#include <common>\nvarying vec3 vP; uniform float uT;\n${NOISE}\nvoid surf(vec3 p, out vec3 c, out float r, out float h){ c = vec3(.5); r = .8; h = 0.; ${code} }`)
      .replace('#include <color_fragment>', 'vec3 sc; float sr, sh; surf(vP, sc, sr, sh); diffuseColor.rgb *= sc;')
      .replace('#include <roughnessmap_fragment>', 'float roughnessFactor = sr;')
      .replace('#include <normal_fragment_maps>', 'vec3 dx = dFdx(vViewPosition), dy = dFdy(vViewPosition); vec3 r1 = cross(dy, normal), r2 = cross(normal, dx); float de = dot(dx, r1); normal = normalize(abs(de) * normal - sign(de) * (dFdx(sh) * r1 + dFdy(sh) * r2) * -1.);');
  };
  m.customProgramCacheKey = () => code;
  return m;
}
/** Puts the camera so far back that `what` fits the narrow picture: an object or a list of objects (measured here), or [x, y, z, radius]. from: direction to look from. fill: 1 touches the edges, 0.8 leaves air */
export function fit(camera, what, from = [0.3, 0.25, 1], fill = 0.8) {
  const box = new THREE.Box3(), ball = new THREE.Sphere(), list = [what].flat();
  if (typeof list[0] === 'number') ball.set(new THREE.Vector3(...list), list[3]); else { list.forEach(o => box.expandByObject(o)); box.getBoundingSphere(ball) }
  const a = ball.center, radius = ball.radius, half = Math.atan(Math.tan(camera.fov * Math.PI / 360) * innerWidth / innerHeight);
  camera.position.copy(a).addScaledVector(new THREE.Vector3(...from).normalize(), radius / Math.sin(half) / fill); camera.lookAt(a);
}
export function stars(n = 2500, seed = 4) {
  const r = rng(seed), g = new THREE.BufferGeometry(), p = [], c = [];
  for (let i = 0; i < n; i++) { const v = new THREE.Vector3(r() - .5, r() - .5, r() - .5).normalize().multiplyScalar(900), b = .25 + r() ** 4; p.push(v.x, v.y, v.z); c.push(b, b, b * 1.1) }
  g.setAttribute('position', new THREE.Float32BufferAttribute(p, 3)); g.setAttribute('color', new THREE.Float32BufferAttribute(c, 3));
  return new THREE.Points(g, new THREE.PointsMaterial({ size: 2.2, sizeAttenuation: false, vertexColors: true }));
}
/** shots: [{ from, to, scene, camera, draw(k, t) }], captions: [[from, to, text]] in seconds. draw sets everything from the time alone. */
export function film({ seconds, shots, captions, notes = [] }) {
  const gl = new THREE.WebGLRenderer({ antialias: true, preserveDrawingBuffer: true });
  gl.setPixelRatio(1); gl.setSize(innerWidth, innerHeight); gl.toneMapping = THREE.ACESFilmicToneMapping; gl.shadowMap.enabled = true;
  document.body.prepend(gl.domElement);
  const scale = innerWidth / 1080; document.querySelectorAll('.t').forEach(e => e.style.zoom = scale);
  const say = (id, list, t) => { const c = list.find(c => t >= c[0] && t < c[1]), e = document.getElementById(id); e.textContent = c ? c[2] : ''; if (c) e.style.transform = `scale(${mix(.86, 1, ease(t, c[0], c[0] + .18))})` };
  window.DURATION = seconds * 1000;
  window.seek = ms => {
    const t = ms / 1000, s = shots.find(s => t < s.to) || shots.at(-1);
    s.camera.aspect = innerWidth / innerHeight; s.draw(clamp((t - s.from) / (s.to - s.from)), t); s.camera.updateProjectionMatrix();
    gl.render(s.scene, s.camera); say('cap', captions, t); say('note', notes, t);
  };
  seek(0); window.READY = true;
}
```

`still.mjs` (a few seconds side by side, under a second each):
```js
// node still.mjs out.png 0 1.5 4 ...   : pictures of those seconds side by side, small and fast
import { createRequire } from 'module'; import { pathToFileURL } from 'url';
const { chromium } = createRequire(import.meta.url)('playwright');
const [out, ...at] = process.argv.slice(2), b = await chromium.launch(), p = await b.newPage({ viewport: { width: 540, height: 960 } });
p.on('pageerror', e => { console.error('PAGE ERROR', e.message); process.exit(1) }); p.on('console', m => m.type() == 'error' && console.error(m.text().slice(0, 1500)));
await p.goto(pathToFileURL('video.html').href); await p.waitForFunction('window.READY', null, { timeout: 60000 });
const pics = []; for (const t of at) { const s = Date.now(); await p.evaluate(ms => seek(ms), t * 1000); pics.push((await p.screenshot({ type: 'jpeg', quality: 90 })).toString('base64')); console.log(t, Date.now() - s, 'ms') }
await p.setViewportSize({ width: 360 * pics.length, height: 640 }); await p.setContent('<body style="margin:0;display:flex">' + pics.map(x => `<img width=360 src="data:image/jpeg;base64,${x}">`).join('')); await p.screenshot({ path: out }); await b.close();
```

## 4. The scene

`scene.js`, a complete tested example, "What if the Moon came closer?":
```js
import { THREE, skin, stars, film, ease, mix, rng } from './kit.js';
const sunny = (s, x, y, z, power = 3.2) => { const l = new THREE.DirectionalLight(0xfff1dd, power); l.position.set(x, y, z); s.add(l); return l };
const MOON = `float f=fbm(p*2.2+4.); float m=smoothstep(.42,.62,fbm(p*1.3)); h=f*.05+fbm(p*11.)*.018;
  for(int i=0;i<14;i++){ vec3 q=normalize(vec3(h3(vec3(i,1,2))-.5,h3(vec3(i,3,4))-.5,h3(vec3(i,5,6))-.5)); float R=.1+.16*h3(vec3(i,7,8)); float d=length(normalize(p)-q)/R; h+=R*.16*(smoothstep(1.,.25,d)*-.6+smoothstep(.25,0.,abs(d-1.))*.5); }
  c=mix(vec3(.62,.6,.57),vec3(.3,.3,.31),m)*(.7+.6*f); r=.95;`;
const EARTH = `vec3 q=normalize(p); float l=fbm(q*1.9+2.3)+.25*fbm(q*6.); float land=smoothstep(.62,.64,l); float ice=smoothstep(.8,.86,abs(q.y)+.1*fbm(q*5.));
  vec3 g=mix(vec3(.05,.16,.04),vec3(.42,.32,.17),smoothstep(.35,.6,fbm(q*4.+9.))); c=mix(vec3(.01,.05,.16),g,land); c=mix(c,vec3(.85),ice);
  float w=smoothstep(.5,.75,fbm(q*3.4+vec3(uT*.02,0,0)+fbm(q*7.)*.7)); c=mix(c,vec3(.95),w); r=mix(mix(.28,.9,land),.9,w); h=land*.01*fbm(q*20.)+w*.012;`;
const planet = (r, code) => { const m = new THREE.Mesh(new THREE.SphereGeometry(r, 160, 120), skin(code)); return m };
const halo = r => new THREE.Mesh(new THREE.SphereGeometry(r, 96, 64), new THREE.ShaderMaterial({ transparent: true, side: THREE.BackSide, blending: THREE.AdditiveBlending, depthWrite: false,
  vertexShader: 'varying vec3 n,v; void main(){ vec4 p=modelViewMatrix*vec4(position,1.); n=normalize(normalMatrix*normal); v=normalize(-p.xyz); gl_Position=projectionMatrix*p; }',
  fragmentShader: 'varying vec3 n,v; void main(){ float a=pow(clamp(-dot(n,v)*1.9,0.,1.),3.); gl_FragColor=vec4(.25,.5,1.,1.)*a*.55; }' }));

// shot 1 and 3: the sea under a huge Moon
function seaScene() {
  const s = new THREE.Scene(); s.background = new THREE.Color(0x0a1322); s.fog = new THREE.Fog(0x0a1322, 60, 420);
  const moon = planet(60, 'p/=60.;' + MOON + 'h*=60.;'); moon.position.set(0, 62, -230); s.add(moon);
  sunny(s, 120, 90, 160, 3); s.add(new THREE.HemisphereLight(0x8fb4ff, 0x081018, .5)); const back = sunny(s, 0, 60, -200, 2.2); back.color.set(0xcfe0ff); s.add(stars());
  const g = new THREE.PlaneGeometry(420, 420, 260, 260); g.rotateX(-Math.PI / 2);
  const sea = new THREE.Mesh(g, skin('c=vec3(.02,.09,.13)+.5*smoothstep(1.5,4.,p.y)*fbm(vec3(p.xz*1.3,1.)); r=.22; h=.25*fbm(vec3(p.xz*.5,uT*.6));')); s.add(sea);
  const base = g.attributes.position.array.slice(), wave = (x, z, t, a) => a * (Math.sin(x * .05 + t * .9 + z * .03) + .55 * Math.sin(x * .11 - z * .09 + t * 1.4) + .3 * Math.sin(z * .21 + t * 2 + x * .17));
  // a lighthouse on a rock gives the sea a size
  const rock = new THREE.Mesh(new THREE.IcosahedronGeometry(9, 5), skin('float f=fbm(p*.35); c=vec3(.16,.14,.12)*(.5+f); r=.95; h=f*1.6;')); rock.scale.set(1.3, .62, 1); rock.position.set(11, 0, -50);
  const lamp = new THREE.Group(), white = new THREE.MeshStandardMaterial({ color: 0xe8e4da, roughness: .7 }), red = new THREE.MeshStandardMaterial({ color: 0xb02a22, roughness: .6 });
  const part = (a, b, h, y, m) => { const c = new THREE.Mesh(new THREE.CylinderGeometry(a, b, h, 40), m); c.position.y = y; lamp.add(c); return c };
  for (let i = 0; i < 5; i++) part(1.9 - i * .18, 2.08 - i * .18, 3, 1.5 + i * 3, i % 2 ? red : white); part(1.9, 1.9, .3, 15.1, red);
  part(.95, .95, 1.8, 16.1, new THREE.MeshStandardMaterial({ color: 0xfff2c0, emissive: 0xffdd88, emissiveIntensity: 3 })); part(.1, 1.3, 1.1, 17.5, red);
  lamp.position.set(11, 4.6, -50); s.add(rock, lamp); const glow = new THREE.PointLight(0xffdd99, 400, 60); glow.position.set(11, 21, -49); s.add(glow);
  const camera = new THREE.PerspectiveCamera(50, 1, .1, 2000);
  return { s, camera, moon, draw(t, level, amp) {
    const a = g.attributes.position; for (let i = 0; i < a.count; i++) a.array[i * 3 + 1] = wave(base[i * 3], base[i * 3 + 2], t, amp) + level; a.needsUpdate = true; g.computeVertexNormals(); sea.material.userData.u.uT.value = t;
  }, wave };
}
const sea = seaScene();
// shot 2 and 4: Earth and Moon from space (sizes and distances are not to scale; the notes say so)
const sp = new THREE.Scene(), cam2 = new THREE.PerspectiveCamera(42, 1, .1, 3000); sp.add(stars()); sunny(sp, 30, 12, 24, 3.4); sp.add(new THREE.AmbientLight(0x27354d, .35));
const earth = planet(3, EARTH), air = halo(3.32), moon2 = planet(1, MOON); sp.add(earth, air, moon2);
const water = new THREE.Mesh(new THREE.SphereGeometry(3.03, 96, 64), new THREE.MeshPhysicalMaterial({ color: 0x3d9be0, transparent: true, opacity: .34, roughness: .15 })); sp.add(water);
const r = rng(7), N = 2600, bits = new THREE.InstancedMesh(new THREE.IcosahedronGeometry(1, 1), skin('float f=fbm(p*2.); c=vec3(.5,.47,.43)*(.5+f); h=f*.3; r=.95;'), N), o = new THREE.Object3D();
bits.frustumCulled = false; sp.add(bits);
const B = Array.from({ length: N }, () => { const v = new THREE.Vector3(r() - .5, r() - .5, r() - .5).normalize().multiplyScalar(Math.cbrt(r())); return { v, ring: 5 + r() * 2.1, a: r() * 6.28, y: (r() - .5) * .07, s: .018 + .09 * r() ** 6, w: r() * 6.28 } });
film({
  seconds: 14,
  shots: [
    { from: 0, to: 2.6, scene: sea.s, camera: sea.camera, draw(k, t) { sea.draw(t, 0, .7); sea.moon.rotation.y = .3 + t * .02; sea.camera.position.set(mix(-7, -3, k), mix(5, 7, k), mix(12, 2, k)); sea.camera.lookAt(2, mix(34, 26, k), -120) } },
    { from: 2.6, to: 6.4, scene: sp, camera: cam2, draw(k, t) {
      const d = mix(13, 6.5, ease(k, .15, .8)), stretch = .035 * (13 / d) ** 3;       // the pull on the sea grows with 1 / distance³
      earth.rotation.y = t * .12; earth.material.userData.u.uT.value = t; bits.visible = false; moon2.visible = true; moon2.position.set(d, 0, 0); moon2.scale.setScalar(1); water.visible = true; water.scale.set(1 + stretch, 1, 1);
      const c = (d - 2) / 2, far = mix(41, 30, ease(k, .15, .8)); cam2.position.set(c - far * .55, far * .2, far * .8); cam2.lookAt(c, 0, 0) } },
    { from: 6.4, to: 9.4, scene: sea.s, camera: sea.camera, draw(k, t) { sea.draw(t, mix(0, 9.5, ease(k, .05, .95)), mix(.8, 1.7, k)); sea.camera.position.set(mix(2, 6, k), mix(10, 17, k), mix(-12, -20, k)); sea.camera.lookAt(11, mix(12, 15, k), -50) } },
    { from: 9.4, to: 14, scene: sp, camera: cam2, draw(k, t) {
      const brk = ease(k, .08, .5), spread = ease(k, .12, .85); earth.rotation.y = t * .12; earth.material.userData.u.uT.value = t; water.visible = false; moon2.visible = brk < .12; moon2.position.set(6, 0, 0); moon2.scale.set(1 + brk, 1 - brk, 1 - brk); bits.visible = true;
      B.forEach((b, i) => { const ang = mix(Math.atan2(b.v.z, 6 + b.v.x), b.a + k * 5 / b.ring, spread), R = mix(Math.hypot(6 + b.v.x, b.v.z), b.ring, spread); o.position.set(Math.cos(ang) * R, mix(b.v.y, b.y, spread), Math.sin(ang) * R); o.rotation.set(b.w + t, b.w * 2 + t * .7, 0); o.scale.setScalar(mix(.1, b.s, ease(k, .1, .3))); o.updateMatrix(); bits.setMatrixAt(i, o.matrix) }); bits.instanceMatrix.needsUpdate = true;
      const a = mix(.15, .9, k); const far = mix(24, 38, ease(k, 0, .7)); cam2.position.set(Math.sin(a) * far, far * mix(.16, .34, k), Math.cos(a) * far); cam2.lookAt(mix(3, 0, ease(k, 0, .5)), 0, 0) } },
  ],
  captions: [[0, 2.6, 'What if the Moon came closer?'], [2.8, 4.4, 'Halve the distance…'], [4.4, 6.4, '…and its tides get 8 times stronger'], [6.6, 9.4, 'High tides would swamp low coasts'], [9.6, 11.6, 'Too close, and Earth tears it apart'], [11.6, 14, 'We would have rings, like Saturn']],
  notes: [[2.6, 6.4, 'Not to scale. Tide drawn much bigger than real'], [9.4, 14, 'Inside about 18,000 km. Not to scale']],
});
```

Rules that keep it working:
- `draw(k, t)` sets **everything** from the time: k runs from 0 to 1 within the shot, t is the second of the film. Nothing adds up from frame to frame, no `Date.now()`, no `Math.random()` (use `rng(seed)`).
- `skin(code)`: `p` is the point on the object in its own units; set `c` (colour), `r` (roughness, 0.1 wet, 0.95 stone) and `h` (height of bumps, in the same units as the object: a ball of radius 60 needs bumps 60 times as high as one of radius 1). Use `fbm(p * size)` for anything natural. Different code makes a different material; `uT` is the time, set it in `draw`.
- One strong warm light from the side plus a weak cool fill. Never only ambient light. In space almost no fill.
- Many pieces (rubble, rain, grass, cells): one `InstancedMesh`, up to about 5000.
- Real models: load a .glb with `GLTFLoader` before `film(...)` and only with a licence that allows it. People are hard to make from shapes: show the effect on things instead.
- Cutaways (inside a planet, an engine, a body): `new THREE.Plane(...)` in `material.clippingPlanes` with `renderer.localClippingEnabled = true`, and inner layers as own balls.

## 5. Sound

`sound.py`, change the times to your cuts (needs numpy):
```python
# python3 sound.py out.wav seconds  : a soft bed plus hits at the cuts, made from noise and sines
import sys, wave, numpy as np
out, sec = sys.argv[1], float(sys.argv[2]); SR = 48000; n = int(SR * sec); t = np.arange(n) / SR; rnd = np.random.default_rng(3); mix = np.zeros((n, 2))
def low(x, hz):                      # smooth low-pass through the spectrum, so long noises stay cheap
    f = np.fft.rfft(x); q = np.fft.rfftfreq(len(x), 1 / SR); return np.fft.irfft(f / (1 + (q / hz) ** 4), len(x))
def add(at, x, amp, pan=0):
    i = int(at * SR); x = x[:max(0, n - i)] * amp; mix[i:i + len(x), 0] += x * (1 - max(0, pan)); mix[i:i + len(x), 1] += x * (1 + min(0, pan))
def boom(d=1.6): u = np.arange(int(d * SR)) / SR; return np.sin(2 * np.pi * (38 * u + 30 * (1 - np.exp(-u * 9)) / 9)) * np.exp(-u * 3.2) + .25 * low(rnd.normal(size=len(u)), 900) * np.exp(-u * 14)
def whoosh(d): u = np.arange(int(d * SR)) / (d * SR); x = rnd.normal(size=len(u)); return (low(x, 500) * (1 - u) + low(x, 2600) * u) * np.sin(np.pi * u ** 1.7) ** 2
def crack(d=.5): u = np.arange(int(d * SR)) / SR; return low(rnd.normal(size=len(u)), 5000) * np.exp(-u * 26)
pad = sum(np.sin(2 * np.pi * f * t + p) * (.6 + .4 * np.sin(2 * np.pi * .07 * t + p)) for f, p in ((55, 0), (82.4, 1), (110.3, 2), (164.8, 3))) / 4
add(0, pad, .16); sea = low(rnd.normal(size=n), 700) * (.5 + .5 * np.sin(2 * np.pi * .23 * t) ** 2); on = np.interp(t, [0, 2.4, 2.8, 6.2, 6.6, 9.2, 9.6], [1, 1, 0, 0, 1.4, 2.2, 0]); add(0, sea * on, .5)
add(0, boom(), .5); add(2.2, whoosh(.9), .7); add(6.0, whoosh(.9), .7); add(6.4, boom(), .5); add(9.0, whoosh(.8), .7)
for i in range(22): add(9.75 + 1.7 * rnd.random(), crack(), .35 * rnd.random(), rnd.uniform(-.7, .7))
add(9.75, boom(2.4), .75); mix *= np.interp(t, [0, .02, sec - .6, sec], [0, 1, 1, 0])[:, None]; mix = np.tanh(mix * 1.1); mix *= .8 / np.abs(mix).max()
with wave.open(out, 'wb') as w: w.setnchannels(2); w.setsampwidth(2); w.setframerate(SR); w.writeframes((mix * 32767).astype('<i2').tobytes())
```
`boom` for hits, `whoosh` ends on a cut, `crack` for breaking. Better single sounds: skill `game-sound`. A recorded voice of the user: put it on top with ffmpeg and set the caption times to it; do not use the voice of someone else.

## 6. Look, draft, final

```bash
npx esbuild scene.js --bundle --minify --outfile=scene.bundle.js --log-level=error
node still.mjs look.png 0 1.5 3 4.5 6 7.5 9          # after every change; open the picture and look
python3 sound.py s.wav 14
node render.mjs video.html draft.mp4 540 960 15 s.wav   # a small draft of the whole film
node render.mjs video.html final.mp4 1080 1920 30 s.wav
```
- Run the final drawing in the background and check on it; 14 seconds take about two and a half minutes on four processor cores.
- The first scene is never right at once. Whatever the caption names must be seen at that moment (a caption about foam needs the foam, big and lit); a repair must not lose something that was already there. Look, name what is wrong, repair, look again, at least twice; most often the camera is too close.
- Look at the first frame, the frames right after each cut, and the busiest moment. Check: subject whole and in the middle, caption readable over it, nothing sticks through something else, the change is clear with the captions covered. Repair, look again.
- A black picture: a shader error is printed by `still.mjs`; otherwise the camera is inside something. A white picture: too much light.
- Loudness: `ffmpeg -i s.wav -af loudnorm=print_format=summary -f null -` should be near -18 to -14 LUFS with a true peak under -1.
- Check the file as in `video-animation`, section 7, then give the .mp4 with send_file, with the facts' sources and what you could not check.
