# 2.5D pixel-art browser games with ply2d

ply2d (npm `ply2d`, MIT licence) draws small voxel models as shaded, outlined pixel art on a plain 2D canvas: no WebGL, no image files. Use it for top-down 2.5D games that run in any browser, phones included. Everything here was checked by building a full game: a hero, 56 swaying monsters at 60 fps on a 360 px phone and on desktop, touch controls, sound, and no console errors.

## 1. Ground rules

- One game = one `index.html` with `<script type="module">`. Pin the version: `ply2d@0.1.1`. Never load a moving tag like `@latest`.
- Load it with an import map, so the same code works from a CDN or from a local copy:
  ```html
  <script type="importmap">{ "imports": { "ply2d/": "https://cdn.jsdelivr.net/npm/ply2d@0.1.1/dist/" } }</script>
  <script type="module">
    import { createVolume, packRgba, MAT_SATIN, MAT_GLASS, makeLight } from "ply2d/index.js";
    import { createScene, createLoop, resolveOverlaps2D } from "ply2d/scene.js";
    import { createFxBuffer, splatFxDiscZ, compositeFxZ } from "ply2d/fx.js";
  </script>
  ```
  If the CDN is blocked where the game runs or is tested: `npm pack ply2d@0.1.1`, unpack it next to index.html, and point the import map at `./package/dist/`.
- Everything is made in code: models with `createVolume`, sound with Web Audio, the ground painted pixel by pixel. No copyrighted characters, names, designs or music: invent your own.
- Put every number a designer would tune in one `CONFIG` object at the top.
- Before you say it works, run the browser test in section 8.

## 1b. Where to make it: sandbox or phone

- **A sandbox is set:** write the game there, serve it and run the browser test (section 8), fix what fails, then hand it over.
- **No sandbox (only the phone):** make the game on the phone. Write the whole `index.html` in one go and give it with `send_file` (name `index.html`, the HTML as `content`): the user taps Preview and plays it inside the app. You cannot run the browser test here, so read your code once more for typos, missing imports and wrong names before you send it, and ask the user what they see.
- **As an app (APK), with or without a sandbox:** call `make_game_apk` with the game's name and the HTML (`content`, a phone folder file, or `cloud_path` on the sandbox). It runs on the phone, takes a few seconds and needs no build tools. The APK opens the game full screen and works offline: `ply2d@0.1.1` from the CDN is swapped for a copy inside the app. The user taps Download, then opens the file to install it. Keep the `package_id` it reports and pass it again for the next version, so it installs over the old one.
- The app holds only the one HTML file: make every picture and sound in code, as this skill does anyway.

## 2. Models (voxels)

Axes: x = right, y = back (y = 0 is the FRONT, where the face goes), z = up. Coordinates in `fillBox` are inclusive.
```js
const hero = createVolume(11, 8, 20)
  .fillBox(2, 2, 0, 4, 5, 1, [40, 32, 30])        // shoe
  .fillBox(3, 3, 2, 4, 5, 6, [54, 62, 88])        // leg
  .fillBox(2, 2, 7, 5, 6, 12, [138, 136, 146])    // body
  .fillBox(3, 2, 13, 5, 6, 17, [236, 188, 150])   // head
  .set(4, 2, 15, [30, 22, 28])                    // eye
  .mirrorX()                                      // left half -> right half
  .set(7, 4, 19, [96, 60, 34])                    // add the uneven bits after mirroring
  .build({ normals: true, name: "hero" });
```
- Also: `fillSphere(cx, cy, cz, r, rgb)`, `fillCylinder(cx, cy, z0, z1, r, rgb)`, `clear(x, y, z)`, `bevel(1)` (rounds hard edges; skip it on tiny models).
- Glow: pass a material and `true` as the last two arguments, e.g. `fillBox(..., [214, 96, 255], MAT_SATIN, true)`. Use it for eyes, lamps, fire, lit windows. `MAT_GLASS` gives a glassy shine.
- Pivot is the bottom centre by default, so `x, y` of an entity is where its feet are.
- Build every model once at start-up, never per frame. Several entities can share one volume.

## 3. Scene, camera, loop

```js
const scene = createScene(AW + 4, AH + 4, {           // art pixels + 2 px pad on each side
  background: packRgba(30, 20, 38),
  shadows: false,                                     // see trap 1 in section 9
  light: makeLight([-0.62, -0.28, 0.6], 0.68, { ambient: 0.92, emissiveBoost: 1.3 }),
  outlineOpts: { outlineCol: packRgba(14, 8, 20) },
});
const SQ = scene.camera.squash;                        // 0.68: world y is squashed by this on screen
const player = scene.add({ id: "player", volume: hero, x: 0, y: 0, radius: 5 });
const rock = scene.add({ id: "rock", volume: rockVol, x: 60, y: 20, radius: 8 }); rock.fixed = true;

createLoop((dt) => {
  // move things, then keep them apart (fixed bodies never move)
  resolveOverlaps2D(bodies, { squash: SQ, iterations: 2 });
  scene.camera.follow(player.x, player.y, dt);
}, () => render()).start();
```
- Entity fields you change every tick: `x, y, z` (z = height: hop, hover), `yaw` (0 faces up the screen; to face a move (mx, my) use `Math.atan2(mx, -my)`), `swayX, swayY` (the top leans, feet stay: wobbling monsters), `visible`, `data` (your own state).
- Hide pooled entities with `visible = false` instead of adding and removing them. A scene holds at most 511 entities.
- Screen position of a world point: `x_screen = originX + x`, `y_screen = originY + y * SQ - z`. Depth for effects: `scene.camera.depthOf(y, z)`.
- Distances that should look round on screen: `dx = b.x - a.x; dy = (b.y - a.y) * SQ`.

## 4. Drawing to the screen (pixel-perfect, any screen, high-DPI)

```js
function resize() {
  const dpr = Math.min(devicePixelRatio || 1, 3);
  const W = Math.floor(innerWidth * dpr), H = Math.floor(innerHeight * dpr);
  canvas.width = W; canvas.height = H;                         // CSS: width 100vw, height 100dvh
  SCALE = Math.max(1, Math.round(Math.min(W, H) / 190));       // ~190 art pixels on the short side
  while ((W / SCALE) * (H / SCALE) > 300 * 220) SCALE++;       // cap the work on big screens
  AW = Math.ceil(W / SCALE); AH = Math.ceil(H / SCALE);
  scene.resize(AW + 4, AH + 4);                                // makes a NEW stage
  fx = createFxBuffer(AW + 4, AH + 4);
  off.width = AW + 4; off.height = AH + 4; img = octx.createImageData(AW + 4, AH + 4);
}
function render() {
  fx.clear();
  const q = scene.render({ scale: SCALE, onBeforeEntities: paintGround, onAfterOutlines: drawFx });
  img.data.set(new Uint8ClampedArray(scene.stage.buf32.buffer));   // read scene.stage each frame
  octx.putImageData(img, 0, 0);
  ctx.imageSmoothingEnabled = false;
  ctx.drawImage(off, Math.round(-2 * SCALE + q.offsetX + shakeX), Math.round(-2 * SCALE + q.offsetY + shakeY), off.width * SCALE, off.height * SCALE);
}
```
`q.offsetX/Y` give smooth sub-pixel camera movement; the 2 px pad hides the edge.

## 5. The ground and soft shadows (onBeforeEntities)

`onBeforeEntities(stage, ox, oy)` runs after the background is cleared. Write the floor straight into `stage.buf32` (one packed colour per pixel, from `packRgba(r, g, b)`):
```js
function paintGround(stage, ox, oy) {
  const { aw, ah, buf32 } = stage;
  for (let py = 0; py < ah; py++) {
    const wy = (py - oy) / SQ;                     // world y of this row
    for (let px = 0; px < aw; px++) {
      const wx = px - ox;                          // world x of this pixel
      // pick a colour from (wx, wy): road, lane dashes, tiles, noise from a small hash...
      buf32[py * aw + px] = packRgba(r, g, b);
    }
  }
  // soft shadows: darken an ellipse (radius r, height r * SQ) under every moving thing
}
```
Warm light pools: for each lamp or glowing item near the screen, add orange to the ground colour with `(1 - d2 / r2) ** 2`. Keep the art size capped (section 4) so this per-pixel pass stays cheap.

## 6. Effects (onAfterOutlines)

```js
const RAMPS = {                                     // kind -> colours, darkest to brightest
  1: [packRgba(70, 58, 66), packRgba(104, 90, 96), packRgba(140, 126, 128)],                     // dust
  2: [packRgba(170, 60, 20), packRgba(255, 130, 40), packRgba(255, 210, 120), packRgba(255, 246, 200)], // glow
};
function drawFx(stage, ox, oy) {
  for (const p of puffs) {
    const u = p.age / p.life, r = p.size * (1 + u * 1.2);
    splatFxDiscZ(fx, stage, ox + p.x, oy + p.y * SQ - p.z, r, (1 - u) * 220, p.kind, scene.camera.depthOf(p.y, p.z));
  }
  compositeFxZ(fx, stage, RAMPS);                   // once, after all splats
}
```
- Intensity is 0..255. Puffs hide correctly behind nearer models because of the depth value.
- A ring (shockwave, magic circle): splat small discs along an ellipse, about one every 3 px: `n = Math.ceil(2 * Math.PI * radius / 3.2)`. Fewer looks like separate dots.
- Glow around an item: one bigger, weaker splat of the glow kind at its position.
- Keep at most a few hundred puffs; drop the oldest.

## 7. Controls, sound, saving

- Keyboard: keep a `Set` of `e.code` from keydown/keyup; `preventDefault()` on arrows and Space; clear it on `blur`.
- Phone: `touch-action: none` on html/body. Left part of the screen = virtual joystick (pointerdown sets the centre, pointermove gives a vector capped at about 42 px, `setPointerCapture`). A round attack button on the right with its own `pointerdown`. Show touch controls when `matchMedia("(pointer: coarse)")` matches or on the first touch.
- Respect safe areas: `max(20px, env(safe-area-inset-bottom))`.
- Sound: create the AudioContext on the first tap or key (browsers block it before). Beeps: an OscillatorNode with a gain envelope. Whoosh: a noise buffer through a band-pass filter sweeping 300 -> 2600 Hz.
- High score: wrap `localStorage` in try/catch; private mode can throw.
- Stop the loop on `visibilitychange` when hidden; `createLoop` already clamps long frames.

## 8. Test it (do all of this)

1. Serve the folder (`python3 -m http.server 8000`) and open it with the browser tool, or run Playwright from Node.
2. Collect console errors and page errors; there must be none.
3. Phone size: viewport 360x740 with touch; desktop: 1280x720. Take a screenshot of each and look at them.
4. Stress: put 50+ monsters on screen and measure frame times with requestAnimationFrame for 2 s. The median should stay near 16.7 ms.
5. Play the loop end to end: start, move, attack, collect, game over, restart. A small test hook such as `window.__game = { state, collect(), end() }` makes this easy; keep it read-mostly.
6. If the CDN cannot be reached in the test browser, route those URLs to the local `npm pack` copy.

## 9. Traps found while building

1. Built-in ground shadows use fixed light grey colours. On a dark or dusk floor they look like light patches, so use `shadows: false` and darken your own ellipses (section 5).
2. `scene.resize` makes a new stage: always read `scene.stage` when copying pixels, and make a new FX buffer of the same size.
3. Entities with a turntable `cache` skip sway, pitch, roll and shadows. Use plain volumes for anything that wobbles.
4. Hero and monsters that touch: compare `(dx*dx + dy*dy) < (ra + rb)^2` with `dy` already multiplied by SQ, and give the hero about a second of safety after a hit so one touch does not end the game.
5. Spawn new monsters outside the visible area and away from solid props (check distance to every fixed body).
6. The y axis looks slower on screen because of the squash; multiply vertical movement a little (about 1 / SQ * 0.85) so steering feels even.
