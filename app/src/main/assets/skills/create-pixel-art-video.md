# Create pixel-art videos

Makes short videos that look like a living pixel-art world: little voxel characters seen from above, shaded and outlined, with glow, dust, light pools, camera moves, screen shake, a title card and a soundtrack, all made in code. It uses the ply2d library (MIT) in Node, so it needs no browser, no GPU and no image or sound files. Tested end to end: a 10 second 1280x720 video with sound rendered in about 12 seconds on a sandbox.

**Always give the user an .mp4 file** (H.264 video + AAC sound, `-pix_fmt yuv420p`, `-movflags +faststart`): it plays on every phone, in WhatsApp, Instagram and YouTube. Never hand over only frames, a GIF or a WebM unless they ask for that too.

## 1. Where it runs

- It needs a sandbox (Node 18+). Work in a new folder: `mkdir -p ~/pixel-video && cd ~/pixel-video && npm init -y && npm i ply2d@0.1.1 ffmpeg-static@5.2.0`. `ffmpeg-static` brings its own ffmpeg; if `ffmpeg` is already installed you can use that instead.
- No sandbox: say that videos need one (Settings > Sandbox), and offer a playable animation as one HTML page instead (skill pixel-games-web).
- Do not copy real films, anime, games or their characters, names, signature looks, powers or music. If the user asks for a known character, say in one line that you will make an original one instead, then design your own: its own name, hair, clothes, colours and power. Never re-create a famous outfit, symbol or move with the name changed.

## 2. Plan the video first

Write a short shot list before any code, and say it to the user in a few lines:
- length (5 to 30 s), size (1280x720 landscape, 720x1280 for Reels/Shorts: set `aw: 144, ah: 256, scale: 5`), mood and colours;
- the characters and props (what each looks like, in voxels);
- the timeline: what happens at which second (enter, action, effect, title);
- the sound: ambience, hits, chimes.

## 3. How the script works

- `CONFIG` at the top: art size (`aw x ah`), `scale` (each art pixel becomes scale x scale real pixels; 256x144 x5 = 1280x720), `fps`, `seconds`, output name.
- Models: `createVolume(w, l, h)` then `fillBox / fillSphere / fillCylinder / set / clear / mirrorX`, glowing parts with `MAT_SATIN, true`, finished with `.build({ normals: true })`. Axes: x right, y back (y = 0 is the face), z up.
- `scene.add({ id, volume, x, y, z, yaw, radius })` for every character and prop. Change `x, y, z, yaw, swayX, visible` over time.
- The story is one `update(t, dt)` function: compare `t` with the shot list (`if (t > 3)`, `if (t >= 5 && !done)`). Push sound cues (`cues.push({ t, kind })`) when something happens, so the soundtrack lines up.
- `scene.camera.follow(x, y, dt)` gives smooth camera moves; `snap` jumps.
- `ground()` paints the floor into `stage.buf32` (one packed colour per pixel) and soft shadows; `effects()` splats dust, glow and rings with `splatFxDiscZ` and then calls `compositeFxZ` once.
- `grade()` colours the finished frame (purple top, orange bottom, vignette, flash, fade in and out) and draws the title with a tiny 3x5 pixel font.
- Frames are the bytes of `scene.stage.buf32` (RGBA), written to ffmpeg's stdin as raw video and upscaled with `flags=neighbor` so pixels stay sharp.
- The soundtrack is a WAV written in code (sine drones, noise whooshes, square-wave chimes at the cue times) and muxed in by ffmpeg.

## 3b. Motion that feels alive (use these in every video)

Stiff motion = things moving at constant speed on straight lines and stopping dead. Fix it with these, all in the toolkit below (tested in a 9 s fight scene: dash, charge, cast, impacts, halo, title):
- **Easing**: nothing starts or stops instantly. `tween(t, t0, t1, a, b, ease.x)` for every move: `outCubic` for arriving, `inQuad` for falling or a projectile speeding into its target, `inOutSine` for turns and camera moves, `outBack` for a dash or a pop-in that overshoots and settles.
- **Anticipation**: before a big action, a short opposite move: crouch (a pose model), pull back, a tremble (`swayX = sin(t*60)*0.25`), energy gathering inward on spirals. 0.3 to 0.6 s.
- **Squash and stretch**: ply2d cannot scale a model at run time. Squash = a second model in a crouched pose (`hero.volume = POSE.crouch`); stretch = `sliceSpread` above 1 (1.3 to 1.5 on release), sprung back to 1.
- **Hit-stop**: freeze the action 2 to 5 frames on a big hit while the video keeps going (flash and shake still play). Keep a separate sim time that pauses: that is what makes hits feel heavy.
- **Arcs**: projectiles, jumps and flying things follow curves (`arc(p0, control, p1, u)`), never straight lines. Leave a trail of sparks.
- **Springs, overlap, follow-through**: `spring()` for anything that reacts: lean into a run (`pitch`), recoil, wobble after a hit (`roll`, low damping), landing bounce (`z`). Parts arrive one after another, not all at once (each orb follows with a different lag; the arm drops a beat after the body).
- **Weight**: big things move slower, each footstep gives a bump, a dust puff and a low thud; small things are quick and light.
- **Timing**: hold still moments between actions (0.3 to 1 s) so the eye can read them. Fast action, slow settle.
- **Camera**: frame each beat with an eased target: wide for the setup, closer during the charge, follow the action, centred on the hero at the end. Shake only on impacts, short and decaying.
- **Sound on the frame**: push a cue at the exact moment of each step, whoosh, charge, hit and chime.
- **Size**: characters must read on a phone. For close action use `aw: 160, ah: 90, scale: 8` (1280x720) instead of 256x144.

```js
// motion toolkit: paste above update()
const clamp01 = (x) => Math.max(0, Math.min(1, x));
const lerp = (a, b, u) => a + (b - a) * u;
const ease = {
  inOutSine: (u) => 0.5 - 0.5 * Math.cos(Math.PI * u),
  outCubic: (u) => 1 - Math.pow(1 - u, 3),
  inQuad: (u) => u * u,
  inBack: (u) => 2.7 * u * u * u - 1.7 * u * u,
  outBack: (u) => 1 + 2.7 * Math.pow(u - 1, 3) + 1.7 * Math.pow(u - 1, 2),
};
const tween = (t, t0, t1, a, b, fn = ease.inOutSine) => lerp(a, b, fn(clamp01((t - t0) / (t1 - t0))));
function spring(s, target, dt, stiff = 220, damp = 12) { s.vel += ((target - s.v) * stiff - s.vel * damp) * dt; s.v += s.vel * dt; return s.v; }
const arc = (p0, c, p1, u) => [0, 1, 2].map((k) => (1 - u) * (1 - u) * p0[k] + 2 * (1 - u) * u * c[k] + u * u * p1[k]);

// pose models: build the same character several times with a pose argument
const POSE = { idle: makeHero("idle"), crouch: makeHero("crouch"), cast: makeHero("cast") };
const lean = { v: 0, vel: 0 }, stretch = { v: 1, vel: 0 }, lift = { v: 0, vel: 0 };
let hitStop = 0;

// inside update(t, dt):
hero.x = tween(t, 1.2, 1.85, -60, -26, ease.outBack);               // dash that overshoots and settles
hero.pitch = spring(lean, t > 1.2 && t < 1.85 ? 0.35 : 0, dt, 200, 14); // lean into it
if (t > 1.9 && t < 2.5) hero.volume = POSE.crouch;                   // anticipation
if (t >= 2.5 && !update.cast) { update.cast = true; hero.volume = POSE.cast; stretch.v = 1.45; lift.vel = 90; hitStop = 5; }
hero.sliceSpread = Math.max(1, spring(stretch, 1, dt, 260, 16));
hero.z = Math.max(0, spring(lift, 0, dt, 180, 11));
const p = arc(start, [midX, midY - 40, 70], [target.x, target.y, 10], ease.inQuad(u)); // projectile on an arc
target.roll = spring(target.data.wob, 0, dt, 160, 5);                // wobble after the hit (kick it with wob.vel = 9)

// render loop: video time always moves, sim time pauses in hit-stop
let simT = 0;
for (let f = 0; f < FRAMES; f++) {
  const vt = f / CONFIG.fps;
  if (hitStop > 0) hitStop--; else { simT += dt; update(simT, dt); }
  // shake and flash decay here, then render, grade(stage, vt), push the frame
}
```

## 4. The tested script (render.mjs)

Copy it, then change the models, the timeline, the colours and the title for the user's idea. Run: `node render.mjs my-video.mp4`. It prints `VIDEO OK ...` when the file is written.
```js
// Pixel-art video with ply2d in Node: no browser, no canvas. Frames go straight to ffmpeg as raw RGBA, upscaled with sharp pixels.
// Run: node render.mjs out.mp4
import { createVolume, packRgba, MAT_SATIN, MAT_GLASS, makeLight } from "ply2d";
import { createScene, resolveOverlaps2D } from "ply2d/scene";
import { createFxBuffer, splatFxDiscZ, compositeFxZ } from "ply2d/fx";
import { spawn } from "node:child_process";
import { writeFileSync } from "node:fs";
import ffmpegPath from "ffmpeg-static";

// ───────── CONFIG ─────────
const CONFIG = { aw: 256, ah: 144, scale: 5, fps: 30, seconds: 10, out: process.argv[2] || "pixel-video.mp4", sampleRate: 44100 };
const FRAMES = CONFIG.fps * CONFIG.seconds;

// ───────── models (same style as the game) ─────────
const C = { skin: [236, 188, 150], hair: [96, 60, 34], band: [222, 42, 46], hoodie: [138, 136, 146], hoodieDark: [102, 100, 112],
  jeans: [54, 62, 88], shoe: [40, 32, 30], body: [26, 18, 36], rim: [52, 34, 70], eye: [214, 96, 255], ember: [255, 140, 36], core: [255, 232, 140] };
const hero = createVolume(11, 8, 20)
  .fillBox(2, 2, 0, 4, 5, 1, C.shoe).fillBox(3, 3, 2, 4, 5, 6, C.jeans).fillBox(2, 2, 7, 5, 6, 12, C.hoodie)
  .fillBox(1, 3, 8, 1, 5, 12, C.hoodie).fillBox(1, 3, 7, 1, 4, 7, C.skin).fillBox(2, 6, 11, 5, 7, 13, C.hoodieDark)
  .fillBox(3, 2, 13, 5, 6, 17, C.skin).set(4, 2, 15, [30, 22, 28]).fillBox(2, 2, 17, 5, 7, 17, C.band).fillBox(2, 2, 18, 5, 7, 18, C.hair)
  .mirrorX().set(3, 3, 19, C.hair).set(7, 4, 19, C.hair).set(5, 6, 19, C.hair).set(7, 7, 15, C.band).set(7, 7, 14, C.band)
  .build({ normals: true });
function shade(size) {
  const w = [9, 11, 15][size], h = [11, 14, 19][size], c = (w - 1) / 2;
  const v = createVolume(w, w, h).fillCylinder(c, c, 1, Math.round(h * 0.55), c * 0.82, C.body).fillSphere(c, c, Math.round(h * 0.62), c * 0.9, C.body);
  const ez = Math.round(h * 0.64), ex = Math.max(1, Math.round(c - c * 0.42));
  v.fillBox(ex, Math.round(c - c * 0.86), ez, ex, Math.round(c - c * 0.86), ez, C.eye, MAT_SATIN, true).fillBox(Math.round(c), Math.round(c), h - 2, Math.round(c), Math.round(c), h - 1, C.rim);
  return v.mirrorX().build({ normals: true });
}
const shades = [shade(0), shade(1), shade(2)];
const ember = createVolume(5, 5, 5).fillSphere(2, 2, 2, 2.3, C.ember, MAT_SATIN, true).fillSphere(2, 2, 2.4, 1.1, C.core, MAT_SATIN, true).build({ normals: true });
const lamp = createVolume(7, 3, 28).fillBox(1, 1, 0, 1, 1, 26, [60, 58, 70]).fillBox(1, 1, 26, 5, 1, 26, [60, 58, 70])
  .fillBox(4, 0, 24, 6, 2, 25, [255, 196, 110], MAT_GLASS, true).build({ normals: true });
function ruin(seed) {
  const W = 34, L = 22, H = 32; const v = createVolume(W, L, H).fillBox(0, 0, 0, W - 1, L - 1, H - 1, seed % 2 ? [124, 70, 66] : [112, 104, 116]);
  for (let z = 8; z < H - 6; z += 8) for (let x = 3; x < W - 4; x += 7) v.fillBox(x, 0, z, x + 3, 1, z + 4, (x + z + seed) % 3 ? [26, 18, 30] : [255, 170, 70], 0, (x + z + seed) % 3 === 0);
  for (let x = 0; x < W; x++) for (let y = 0; y < L; y++) { const cut = Math.floor((Math.sin(x * 0.45 + seed) + Math.cos(y * 0.6 + seed)) * 3 + 6); for (let z = H - 1; z >= H - cut; z--) v.clear(x, y, z); }
  return v.build({ normals: true });
}

// ───────── scene ─────────
const scene = createScene(CONFIG.aw, CONFIG.ah, { background: packRgba(30, 20, 38), shadows: false,
  light: makeLight([-0.62, -0.28, 0.6], 0.68, { ambient: 0.92, emissiveBoost: 1.3 }), outlineOpts: { outlineCol: packRgba(14, 8, 20) } });
const SQ = scene.camera.squash;
const fx = createFxBuffer(CONFIG.aw, CONFIG.ah);
const RAMPS = {
  1: [packRgba(70, 58, 66), packRgba(104, 90, 96), packRgba(140, 126, 128)],
  2: [packRgba(170, 60, 20), packRgba(255, 130, 40), packRgba(255, 210, 120), packRgba(255, 246, 200)],
  3: [packRgba(160, 100, 20), packRgba(255, 190, 50), packRgba(255, 232, 130), packRgba(255, 255, 220)],
  5: [packRgba(40, 20, 60), packRgba(88, 44, 128), packRgba(150, 80, 210)],
};
for (let i = 0; i < 6; i++) { const e = scene.add({ id: "ruin" + i, volume: ruin(i), x: -120 + i * 90, y: -95, radius: 20 }); e.fixed = true; }
for (let i = 0; i < 4; i++) scene.add({ id: "lamp" + i, volume: lamp, x: -80 + i * 120, y: -62, radius: 3 });
const ren = scene.add({ id: "ren", volume: hero, x: -150, y: 0, radius: 5, yaw: Math.PI / 2 });
const embers = [10, 110, 175].map((x, i) => scene.add({ id: "ember" + i, volume: ember, x, y: [3, -4, 2][i], z: 6, radius: 3 }));
const monsters = [];
for (let i = 0; i < 9; i++) {
  const size = i % 4 === 0 ? 2 : i % 2;
  const m = scene.add({ id: "m" + i, volume: shades[size], x: 60 + (i % 3) * 40 + (i * 13) % 17, y: -40 + Math.floor(i / 3) * 40, radius: [4.5, 5.5, 7.5][size], visible: false });
  Object.assign(m.data, { size, vx: 0, vy: 0, stun: 0, phase: i });
  monsters.push(m);
}
const puffs = [], waves = [], cues = [];   // cues = sound events for the soundtrack
let shake = 0, flash = 0, collected = 0;

// ───────── the story, as a timeline ─────────
function update(t, dt) {
  // 0-4.5 s: Ren walks right along the street
  const walking = t < 4.5 || (t > 6.6 && t < 9.2);
  if (walking) { ren.x += 46 * dt; ren.z = Math.abs(Math.sin(t * 13)) * 2; if (Math.random() < dt * 8) puffs.push({ x: ren.x - 4, y: ren.y, z: 1, k: 1, age: 0, life: 0.45, size: 2 }); }
  else ren.z *= 0.8;
  // 3 s: the shadows appear, one after another
  monsters.forEach((m, i) => {
    if (t > 3 + i * 0.12 && !m.visible) { m.visible = true; for (let k = 0; k < 5; k++) puffs.push({ x: m.x, y: m.y, z: 2, k: 5, age: 0, life: 0.7, size: 3 + m.data.size, vz: 14 }); if (i === 0) cues.push({ t, kind: "rise" }); }
    if (!m.visible) return;
    m.data.phase += dt * 4;
    m.swayX = Math.sin(m.data.phase) * (1.4 + m.data.size * 0.5);
    if (m.data.stun > 0) { m.data.stun -= dt; m.yaw += dt * 9; }
    else { const dx = ren.x - m.x, dy = ren.y - m.y, d = Math.hypot(dx, dy) || 1; m.x += (dx / d) * 22 * dt; m.y += (dy / d) * 20 * dt; m.yaw = Math.atan2(dx, -dy); }
    m.x += m.data.vx * dt; m.y += m.data.vy * dt; m.data.vx *= Math.exp(-5 * dt); m.data.vy *= Math.exp(-5 * dt);
  });
  // 5 s: golden shockwave
  if (t >= 5 && !update.blasted) {
    update.blasted = true; waves.push({ x: ren.x, y: ren.y, age: 0 }); shake = 0.4; flash = 0.5; cues.push({ t, kind: "blast" });
    for (const m of monsters) { const dx = m.x - ren.x, dy = (m.y - ren.y) * SQ, d = Math.hypot(dx, dy) || 1; m.data.vx = (dx / d) * 260; m.data.vy = (dy / d) * 260 / SQ; m.data.stun = 1.6; }
  }
  // embers: bob, and get collected
  for (const e of embers) {
    if (!e.visible) continue;
    e.z = 6 + Math.sin(t * 3 + e.x) * 2; e.yaw += dt * 2;
    if (Math.hypot(e.x - ren.x, (e.y - ren.y) * SQ) < 12) { e.visible = false; collected++; flash = 0.35; cues.push({ t, kind: "ember" });
      for (let k = 0; k < 8; k++) puffs.push({ x: e.x, y: e.y, z: 6, k: 2, age: 0, life: 0.4, size: 2.5, vz: 26, vx: (Math.random() - 0.5) * 60, vy: (Math.random() - 0.5) * 60 }); }
  }
  ren.y += (Math.sin(t * 0.8) * 6 - ren.y) * dt; // gentle path so Ren crosses the embers
  resolveOverlaps2D([ren, ...monsters.filter((m) => m.visible)], { squash: SQ });
  for (let i = puffs.length - 1; i >= 0; i--) { const p = puffs[i]; p.age += dt; p.z += (p.vz ?? 8) * dt; p.x += (p.vx ?? 0) * dt; p.y += (p.vy ?? 0) * dt; if (p.age > p.life) puffs.splice(i, 1); }
  for (let i = waves.length - 1; i >= 0; i--) { waves[i].age += dt; if (waves[i].age > 0.5) waves.splice(i, 1); }
  shake = Math.max(0, shake - dt); flash = Math.max(0, flash - dt * 2.5);
  // camera: slow cinematic follow, a little ahead of Ren
  scene.camera.follow(ren.x + 30, ren.y, dt);
}

const hash2 = (x, y) => { let h = (x * 374761393 + y * 668265263) | 0; h = (h ^ (h >>> 13)) * 1274126177; return ((h ^ (h >>> 16)) >>> 0) / 4294967296; };
const P = (r, g, b) => packRgba(Math.max(0, Math.min(255, r | 0)), Math.max(0, Math.min(255, g | 0)), Math.max(0, Math.min(255, b | 0)));
function ground(stage, ox, oy) {
  const { aw, ah, buf32 } = stage;
  const lights = [...embers.filter((e) => e.visible).map((e) => [e.x, e.y, 26, 0.6]), ...[0, 1, 2, 3].map((i) => [-76 + i * 120, -60, 44, 0.5]), ...waves.map((w) => [w.x, w.y, 30 + w.age * 140, 0.9 * (1 - w.age / 0.5)])];
  for (let py = 0; py < ah; py++) {
    const wy = (py - oy) / SQ, ay = Math.abs(wy), iy = Math.floor(wy);
    for (let px = 0; px < aw; px++) {
      const wx = px - ox, ix = Math.floor(wx), n = hash2(ix >> 1, iy >> 1) * 10 - 5;
      let r, g, b;
      if (ay < 40) { r = 70 + n; g = 60 + n; b = 78 + n; if (ay < 1.4 && ((ix >> 3) & 1) === 0) { r = 150; g = 124; b = 72; } }
      else if (wy < -40 && wy > -70) { const gr = ix % 10 === 0 || iy % 8 === 0; r = gr ? 78 : 104 + n; g = gr ? 66 : 90 + n; b = gr ? 82 : 102 + n; }
      else { r = 78 + n; g = 60 + n; b = 64 + n; }
      let lit = 0;
      for (const [lx, ly, lr, k] of lights) { const dx = px - (ox + lx), dy = (py - (oy + ly * SQ)) / SQ, d2 = dx * dx + dy * dy; if (d2 < lr * lr) { const f = 1 - d2 / (lr * lr); lit += f * f * k; } }
      if (lit > 0) { lit = Math.min(lit, 1.2); r += 120 * lit; g += 62 * lit; b += 14 * lit; }
      buf32[py * aw + px] = P(r, g, b);
    }
  }
  // soft shadows
  for (const e of [ren, ...monsters.filter((m) => m.visible)]) {
    const cx = ox + e.x + 2, cy = oy + (e.y + 2) * SQ, rx = e.radius + 2.5, ry = rx * SQ;
    for (let y = Math.max(0, Math.floor(cy - ry)); y <= Math.min(ah - 1, Math.ceil(cy + ry)); y++)
      for (let x = Math.max(0, Math.floor(cx - rx)); x <= Math.min(aw - 1, Math.ceil(cx + rx)); x++) {
        const u = (x - cx) / rx, v = (y - cy) / ry, d = u * u + v * v; if (d >= 1) continue;
        const f = 1 - 0.55 * (1 - d), i = y * aw + x, c = buf32[i];
        buf32[i] = (c & 0xff000000) | ((((c >>> 16) & 255) * f) << 16) | ((((c >>> 8) & 255) * f) << 8) | ((c & 255) * f);
      }
  }
}
function effects(stage, ox, oy) {
  for (const e of embers) if (e.visible) splatFxDiscZ(fx, stage, ox + e.x, oy + e.y * SQ - e.z - 2, 4.2, 120, 2, scene.camera.depthOf(e.y, e.z) - 2);
  for (const p of puffs) { const u = p.age / p.life; splatFxDiscZ(fx, stage, ox + p.x, oy + p.y * SQ - p.z, p.size * (1 + u), (1 - u) * 220, p.k, scene.camera.depthOf(p.y, p.z)); }
  for (const w of waves) {
    const u = w.age / 0.5, rad = 80 * (1 - Math.pow(1 - u, 3)), n = Math.max(16, Math.ceil((2 * Math.PI * rad) / 3.2));
    for (let i = 0; i < n; i++) { const a = (i / n) * Math.PI * 2, x = w.x + Math.cos(a) * rad, y = w.y + Math.sin(a) * rad; splatFxDiscZ(fx, stage, ox + x, oy + y * SQ - 3, 3.4 * (1 - u * 0.5), (1 - u) * 255, 3, scene.camera.depthOf(y, 3) + 30); }
  }
  compositeFxZ(fx, stage, RAMPS);
}

// ───────── tiny pixel font for the title card (3x5) ─────────
const FONT = { E: "111100110100111", M: "101111111101101", B: "110101110101110", R: "110101110110101", U: "101101101101111", N: "111101101101101", " ": "000000000000000" };
function text(stage, str, x0, y0, s, col, alpha) {
  const { aw, ah, buf32 } = stage;
  [...str].forEach((ch, k) => { const g = FONT[ch] || FONT[" "];
    for (let i = 0; i < 15; i++) if (g[i] === "1") for (let dy = 0; dy < s; dy++) for (let dx = 0; dx < s; dx++) {
      const x = x0 + (k * 4 + (i % 3)) * s + dx, y = y0 + Math.floor(i / 3) * s + dy; if (x < 0 || y < 0 || x >= aw || y >= ah) continue;
      const c = buf32[y * aw + x], r = c & 255, g2 = (c >> 8) & 255, b = (c >> 16) & 255;
      buf32[y * aw + x] = P(r + (col[0] - r) * alpha, g2 + (col[1] - g2) * alpha, b + (col[2] - b) * alpha);
    } });
}
function grade(stage, t) {
  const { aw, ah, buf32 } = stage;
  for (let y = 0; y < ah; y++) {
    const v = y / ah, tr = (1 - v) * 0.25, to = v * 0.18;           // purple on top, orange below
    for (let x = 0; x < aw; x++) {
      const i = y * aw + x, c = buf32[i]; let r = c & 255, g = (c >> 8) & 255, b = (c >> 16) & 255;
      r += (110 - r) * tr + (255 - r) * to * 0.4; g += (40 - g) * tr + (120 - g) * to * 0.3; b += (140 - b) * tr + (40 - b) * to * 0.3;
      const dx = x / aw - 0.5, dy = y / ah - 0.5, vig = 1 - Math.min(0.55, (dx * dx + dy * dy) * 1.4);
      const fl = flash * 120;
      buf32[i] = P(r * vig + fl, g * vig + fl * 0.8, b * vig + fl * 0.4);
    }
  }
  const fadeIn = Math.min(1, t / 0.8), fadeOut = Math.min(1, (CONFIG.seconds - t) / 0.8), f = Math.min(fadeIn, fadeOut);
  if (f < 1) for (let i = 0; i < buf32.length; i++) { const c = buf32[i]; buf32[i] = P((c & 255) * f, ((c >> 8) & 255) * f, ((c >> 16) & 255) * f); }
  if (t > 8.2) text(stage, "EMBER RUN", Math.floor(aw / 2 - 18 * 3), 14, 3, [255, 170, 60], Math.min(1, (t - 8.2) / 0.6));
}

// ───────── soundtrack (made in code) ─────────
function soundtrack() {
  const sr = CONFIG.sampleRate, n = sr * CONFIG.seconds, pcm = new Float32Array(n);
  for (let i = 0; i < n; i++) { const t = i / sr; pcm[i] = 0.05 * Math.sin(2 * Math.PI * 55 * t) * (0.6 + 0.4 * Math.sin(t * 0.7)) + 0.03 * Math.sin(2 * Math.PI * 82.4 * t); }
  const add = (start, dur, fn) => { for (let i = Math.floor(start * sr); i < Math.min(n, (start + dur) * sr); i++) pcm[i] += fn((i / sr) - start); };
  for (const c of cues) {
    if (c.kind === "ember") add(c.t, 0.25, (t) => 0.18 * Math.sign(Math.sin(2 * Math.PI * (t < 0.08 ? 660 : 990) * t)) * Math.exp(-t * 12));
    if (c.kind === "blast") add(c.t, 0.7, (t) => (Math.random() * 2 - 1) * 0.35 * Math.exp(-t * 5) + 0.25 * Math.sin(2 * Math.PI * (180 - t * 160) * t) * Math.exp(-t * 4));
    if (c.kind === "rise") add(c.t, 1.2, (t) => 0.15 * Math.sin(2 * Math.PI * (70 + t * 40) * t) * Math.sin(Math.PI * t / 1.2));
  }
  const buf = Buffer.alloc(44 + n * 2);
  buf.write("RIFF", 0); buf.writeUInt32LE(36 + n * 2, 4); buf.write("WAVEfmt ", 8); buf.writeUInt32LE(16, 16); buf.writeUInt16LE(1, 20); buf.writeUInt16LE(1, 22);
  buf.writeUInt32LE(sr, 24); buf.writeUInt32LE(sr * 2, 28); buf.writeUInt16LE(2, 32); buf.writeUInt16LE(16, 34); buf.write("data", 36); buf.writeUInt32LE(n * 2, 40);
  for (let i = 0; i < n; i++) buf.writeInt16LE(Math.max(-32767, Math.min(32767, Math.round(pcm[i] * 32767))), 44 + i * 2);
  return buf;
}

// ───────── render: frames -> ffmpeg ─────────
const frames = [];
scene.camera.snap(ren.x + 30, ren.y);
for (let f = 0; f < FRAMES; f++) {
  const t = f / CONFIG.fps;
  update(t, 1 / CONFIG.fps);
  fx.clear();
  scene.render({ onBeforeEntities: ground, onAfterOutlines: effects });
  grade(scene.stage, t);
  let frame = Buffer.from(scene.stage.buf32.buffer.slice(0)); // RGBA bytes
  if (shake > 0) { const s = Math.round((Math.random() - 0.5) * shake * 8) * 4; frame = Buffer.concat([frame.subarray(Math.max(0, s)), Buffer.alloc(Math.max(0, s))]); }
  frames.push(frame);
}
writeFileSync("soundtrack.wav", soundtrack());
const W = CONFIG.aw * CONFIG.scale, H = CONFIG.ah * CONFIG.scale;
const ff = spawn(ffmpegPath, ["-y", "-loglevel", "error",
  "-f", "rawvideo", "-pix_fmt", "rgba", "-s", `${CONFIG.aw}x${CONFIG.ah}`, "-r", String(CONFIG.fps), "-i", "-",
  "-i", "soundtrack.wav",
  "-vf", `scale=${W}:${H}:flags=neighbor`, "-c:v", "libx264", "-preset", "medium", "-crf", "16", "-pix_fmt", "yuv420p",
  "-c:a", "aac", "-b:a", "128k", "-shortest", "-movflags", "+faststart", CONFIG.out], { stdio: ["pipe", "inherit", "inherit"] });
for (const fr of frames) if (!ff.stdin.write(fr)) await new Promise((r) => ff.stdin.once("drain", r));
ff.stdin.end();
ff.on("close", (code) => { console.log(code === 0 ? `VIDEO OK ${CONFIG.out} ${W}x${H} ${FRAMES} frames, embers ${collected}` : `ffmpeg failed: ${code}`); process.exit(code); });
```

## 5. Check before you hand it over (do all)

1. The script printed `VIDEO OK` and no errors.
2. `ffprobe -v error -show_entries stream=codec_name,width,height,r_frame_rate,duration -of compact my-video.mp4` shows h264 + aac, the right size and length (ffmpeg-static has no ffprobe; use `npx ffprobe-static` or check with `ffmpeg -i`).
3. Take 3 or 4 stills at key moments and look at them: `ffmpeg -v error -y -ss 5 -i my-video.mp4 -frames:v 1 -vf scale=640:-1 still5.png`. Check that the characters are visible, the action reads, nothing is cut off and the title is spelled right.
4. Give the user the .mp4 with send_file: when you work on the sandbox itself pass `path`; when you drive the sandbox from the phone pass `cloud_path` (its absolute path there). Say in one or two lines what happens in it.

## 6. Making it look better

- Bigger characters: a smaller art size (for example 213x120 with scale 6) makes everything chunkier.
- More life: idle bob (`z = sin(t*3)`), monsters sway (`swayX`), dust puffs when walking, flags and hair voxels that do not mirror.
- Camera language: a slow push with `follow` toward a point ahead of the hero, a short shake on impacts, a fade in and fade out.
- Light: warm pools around lamps and glowing items (in `ground`), and a flash on big moments (in `grade`).
- Keep each shot at least 1.5 s so people can see what happens.

## 7. Traps

- Built-in ground shadows are light grey and look wrong on a dark floor: keep `shadows: false` and draw your own (as `ground` does).
- Use the frame's own bytes: `Buffer.from(scene.stage.buf32.buffer.slice(0))`. Reusing the live buffer without copying gives every frame the last picture.
- Wait for `drain` when writing to ffmpeg, or a long video fills memory.
- Width and height must be even numbers for yuv420p.
- Pixel colours are packed RGBA in little-endian order: red is `c & 255`, green `(c >> 8) & 255`, blue `(c >> 16) & 255`.
