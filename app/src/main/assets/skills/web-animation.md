# Web animation

Movement for websites and web apps: entrances, scroll effects, animated logos and icons, canvas drawings, 3D elements, GIFs made in the browser. Works for a single HTML file and for React projects. For a finished video file use the skill `video-animation`; for the look of the whole site `pro-website`.

## 1. Choose one tool

First use what the project already has. For a hover, a fade or a menu, plain CSS is enough: no library.

| Need | Tool | Page or package (all MIT) |
|---|---|---|
| Timelines, text that builds up, lines that draw themselves, scroll scenes in plain HTML | **anime.js** | `animejs@5.1.0` |
| React: enter and leave, layout changes, drag, gestures, springs | **Motion** | `motion@15.0.3`, import from `motion/react`; without React from `motion` |
| Playing an animation a designer exported (After Effects, a .json file) | **Lottie** | `lottie-web@5.13.0` |
| Ready animated sections in React + Tailwind: marquee, beams, bento, number ticker, globe | **Magic UI** | section 4 |
| HTML tags that are 3D objects in a real 3D space | **Lume** | section 5, still an early version |
| 2D vector shapes and motion graphics, drawn as SVG, canvas or WebGL with the same code | **two.js** | `two.js@0.8.26` |
| Things to drag, turn and select on a canvas: editors, whiteboards, card games | **Konva** | `konva@10.14.0`, React: `react-konva` |
| Only numbers that move, inside three.js or an own canvas loop | **tween.js** | `@tweenjs/tween.js@25.0.0` (the package `tween.js` is the old one) |
| One small tween with `await` | **Shifty** | `shifty@3.0.9` |
| A value that follows a changing target smoothly: pointer, slider, live data | **Ola** | `ola@1.2.2` |
| Save a canvas as an animated GIF on the user's device | **gifenc** | `gifenc@1.0.3` |

One animation library per page. Two only when they do different jobs, such as Konva for the canvas and gifenc for the download.

## 2. Rules for good movement

- Each movement has a job: show where something came from, what changed, what to look at. Otherwise leave it out.
- Interface 150 to 300 ms, entrances 400 to 800 ms, ease out. Leaving is faster than arriving. Stagger 30 to 80 ms, and never let people wait for text.
- Animate only `transform` and `opacity`; width, height, top, left and large blurs stutter on phones.
- The page must be complete without the script. Hide things only from JavaScript, right before they move, never in the CSS: otherwise a blocked script leaves an empty page.
- `prefers-reduced-motion`: show the end state at once. Loops stop when they are off screen or the tab is hidden.
- Clean up in React: stop or revert in the return of `useEffect`.
- Fixed versions in every link, as below. `+esm` links need `<script type="module">` and internet; for a page that must work offline or inside an APK, install with npm, bundle with esbuild and put the file next to the page.

## 3. Working starts

Each is a whole page that runs as it is. The short ones leave out the reduced motion check from section 2: add it.

**anime.js**: text, stagger, a line that draws itself, and a block that moves when scrolled to.
```html
<!doctype html><meta name="viewport" content="width=device-width">
<style>body{margin:0;padding:24px;background:#101828;color:#fff;font:600 18px system-ui}.b{width:60px;height:60px;border-radius:14px;background:#7aa2ff;margin:14px 0}#far{margin-top:110vh}</style>
<h1 id="t">Things that move</h1><div class="b"></div><div class="b"></div><div class="b"></div>
<svg viewBox="0 0 200 60" width="300"><path id="p" d="M5 50 C60 -20 120 90 195 10" fill="none" stroke="#ffd166" stroke-width="4"/></svg>
<div class="b" id="far"></div>
<script type="module">
import { animate, createTimeline, onScroll, stagger, splitText, svg, spring } from 'https://cdn.jsdelivr.net/npm/animejs@5.1.0/+esm';
if (!matchMedia('(prefers-reduced-motion: reduce)').matches) {
  const { chars } = splitText('#t', { chars: true });
  createTimeline({ defaults: { ease: 'outExpo' } })
    .add(chars, { y: ['1em', 0], opacity: [0, 1], duration: 700, delay: stagger(30) })
    .add('.b:not(#far)', { x: 160, rotate: 180, duration: 900, ease: spring({ bounce: .5 }), delay: stagger(120) }, '-=300')
    .add(svg.createDrawable('#p'), { draw: ['0 0', '0 1'], duration: 1200 }, '<');
  animate('#far', { x: [0, 200], rotate: 180, ease: 'linear', autoplay: onScroll({ sync: true }) });
}
</script>
```

**Motion** without React:
```html
<!doctype html><meta name="viewport" content="width=device-width">
<style>body{margin:0;padding:24px;background:#101828;color:#fff;font:600 18px system-ui}.b{width:60px;height:60px;border-radius:14px;background:#7aa2ff;margin:14px 0}#far{margin-top:110vh}#bar{position:fixed;top:0;left:0;right:0;height:4px;background:#ffd166;transform-origin:0 50%}</style>
<div id="bar"></div><h1>Springs and scroll</h1><div class="b"></div><div class="b"></div><div class="b" id="far"></div>
<script type="module">
import { animate, stagger, inView, scroll } from 'https://cdn.jsdelivr.net/npm/motion@15.0.3/+esm';
if (!matchMedia('(prefers-reduced-motion: reduce)').matches) {
  animate('.b:not(#far)', { x: [0, 140], opacity: [0, 1] }, { delay: stagger(.12), type: 'spring', bounce: .4, duration: .8 });
  inView('#far', el => { animate(el, { rotate: [0, 90], scale: [.6, 1] }, { type: 'spring' }) });
  scroll(animate('#bar', { scaleX: [0, 1] }, { ease: 'linear' }));
}
</script>
```
In React (`npm i motion`): `import { motion, AnimatePresence } from 'motion/react'`, then `<motion.li layout initial={{ opacity: 0, y: 12 }} animate={{ opacity: 1, y: 0 }} exit={{ opacity: 0 }} />`; things that leave must be inside `<AnimatePresence>` and have a stable `key`. In Next.js the file starts with `'use client'`. Whole app: `<MotionConfig reducedMotion="user">`.

**Lottie**, with a small animation written by hand. For a file use `path: 'name.json'` instead of `animationData`.
```html
<!doctype html><meta name="viewport" content="width=device-width"><body style="background:#101828"><div id="l" style="width:240px;height:240px"></div>
<script src="https://cdn.jsdelivr.net/npm/lottie-web@5.13.0/build/player/lottie_light.min.js"></script>
<script>
const still = k => ({ a: 0, k });
const data = { v: '5.7.0', fr: 60, ip: 0, op: 120, w: 200, h: 200, layers: [{ ty: 4, ind: 1, ip: 0, op: 120, st: 0,
  ks: { o: still(100), p: still([100, 100, 0]), a: still([0, 0, 0]), s: still([100, 100, 100]),
    r: { a: 1, k: [{ t: 0, s: [0], i: { x: [.4], y: [1] }, o: { x: [.6], y: [0] } }, { t: 119, s: [360] }] } },
  shapes: [{ ty: 'gr', it: [{ ty: 'rc', p: still([0, 0]), s: still([90, 90]), r: still(18) }, { ty: 'fl', c: still([.48, .64, 1, 1]), o: still(100) },
    { ty: 'tr', p: still([0, 0]), a: still([0, 0]), s: still([100, 100]), r: still(0), o: still(100) }] }] }] };
const anim = lottie.loadAnimation({ container: document.getElementById('l'), renderer: 'svg', loop: true, autoplay: true, animationData: data });
if (matchMedia('(prefers-reduced-motion: reduce)').matches) anim.goToAndStop(0, true);
</script>
```
The light player has no expressions; `lottie.min.js` has them. Larger Lottie work: library skill `text-to-lottie`. Take Lottie files only from the user or where the licence allows it.

**two.js**: a planet and its moon. More: library skill `two-js`.
```html
<!doctype html><meta name="viewport" content="width=device-width"><body style="margin:0;background:#101828"><div id="w"></div>
<script type="module">
import Two from 'https://cdn.jsdelivr.net/npm/two.js@0.8.26/+esm';
const two = new Two({ width: 340, height: 300, autostart: true }).appendTo(document.getElementById('w'));
const planet = two.makeCircle(0, 0, 40), moon = two.makeCircle(90, 0, 10);
planet.fill = '#7aa2ff'; moon.fill = '#ffd166'; planet.noStroke(); moon.noStroke();
const system = two.makeGroup(planet, moon); system.translation.set(170, 150);
if (!matchMedia('(prefers-reduced-motion: reduce)').matches) two.bind('update', (n, dt) => { system.rotation += (dt || 16) * .002 });
</script>
```

**Konva**: a card that can be dragged by finger or mouse.
```html
<!doctype html><meta name="viewport" content="width=device-width"><body style="margin:0;background:#101828"><div id="k"></div>
<script src="https://cdn.jsdelivr.net/npm/konva@10.14.0/konva.min.js"></script>
<script>
const stage = new Konva.Stage({ container: 'k', width: innerWidth, height: 400 }), layer = new Konva.Layer(); stage.add(layer);
const card = new Konva.Rect({ x: 80, y: 80, width: 80, height: 80, fill: '#7aa2ff', cornerRadius: 16, draggable: true }); layer.add(card);
const calm = matchMedia('(prefers-reduced-motion: reduce)').matches;
new Konva.Tween({ node: card, x: 220, rotation: 90, duration: calm ? .001 : 1, easing: Konva.Easings.BackEaseOut }).play();
card.on('dragend', () => card.to({ scaleX: 1, scaleY: 1, duration: .2 })); card.on('dragstart', () => card.to({ scaleX: 1.15, scaleY: 1.15, duration: .15 }));
</script>
```

**tween.js, Shifty and Ola**: numbers only, you put them on the screen.
```html
<!doctype html><meta name="viewport" content="width=device-width">
<style>body{margin:0;padding:24px;background:#101828}.b{width:60px;height:60px;border-radius:14px;background:#7aa2ff;margin:14px 0}</style>
<div class="b" id="a"></div><div class="b" id="b"></div><div class="b" id="c"></div>
<script src="https://cdn.jsdelivr.net/npm/ola@1.2.2/ola.min.js"></script>
<script type="module">
import { Tween, Easing, Group } from 'https://cdn.jsdelivr.net/npm/@tweenjs/tween.js@25.0.0/+esm';
import shifty from 'https://cdn.jsdelivr.net/npm/shifty@3.0.9/+esm'; // with npm: import { tween } from 'shifty'
const [a, b, c] = ['a', 'b', 'c'].map(i => document.getElementById(i)), move = (el, x) => { el.style.transform = `translateX(${x}px)` };
// tween.js: every tween goes into a Group, and the group is updated in the loop
const group = new Group(), s = { x: 0 };
group.add(new Tween(s).to({ x: 200 }, 900).easing(Easing.Back.Out).onUpdate(() => move(a, s.x)).start());
// Ola: set the target at any time, read the smooth value in the loop
const pos = Ola({ x: 0 }, 400); pos.x = 180; addEventListener('pointermove', e => { pos.x = e.clientX });
requestAnimationFrame(function loop(t) { group.update(t); move(c, pos.x); requestAnimationFrame(loop) });
// Shifty: one after another with await
await shifty.tween({ from: { x: 0 }, to: { x: 200 }, duration: 600, easing: 'easeOutQuad', render: ({ x }) => move(b, x) });
</script>
```

**gifenc**: a canvas animation saved as a GIF.
```html
<!doctype html><meta name="viewport" content="width=device-width"><body style="background:#101828"><canvas id="c" width="200" height="200"></canvas><p><a id="save" download="loop.gif" style="color:#fff">Making the GIF</a></p>
<script type="module">
import { GIFEncoder, quantize, applyPalette } from 'https://cdn.jsdelivr.net/npm/gifenc@1.0.3/+esm';
const cv = document.getElementById('c'), x = cv.getContext('2d', { willReadFrequently: true }), gif = GIFEncoder(), N = 30;
for (let i = 0; i < N; i++) {
  const a = i / N * Math.PI * 2; // the last frame meets the first, so the loop has no jump
  x.fillStyle = '#101828'; x.fillRect(0, 0, 200, 200);
  x.fillStyle = '#7aa2ff'; x.beginPath(); x.arc(100 + 60 * Math.cos(a), 100 + 60 * Math.sin(a), 20, 0, 7); x.fill();
  const { data } = x.getImageData(0, 0, 200, 200), palette = quantize(data, 256);
  gif.writeFrame(applyPalette(data, palette), 200, 200, { palette, delay: 40 });
  if (i % 5 === 4) await new Promise(r => setTimeout(r)); // keeps the page alive
}
gif.finish();
const save = document.getElementById('save'); save.href = URL.createObjectURL(new Blob([gif.bytes()], { type: 'image/gif' })); save.textContent = 'Save the GIF';
</script>
```

## 4. Magic UI

Copies component source into a React + Tailwind project through the shadcn tool; the code then belongs to the project. In the project folder: `npx shadcn@latest init`, then for example `npx shadcn@latest add "https://magicui.design/r/marquee.json"`, and `import { Marquee } from "@/components/ui/marquee"`. Look at the new files, they may add packages and CSS.

Good picks: `marquee` (logos, reviews), `bento-grid` (features), `number-ticker` (real numbers only), `blur-fade` and `text-animate` (entrances), `border-beam` and `shine-border` (one highlighted card), `animated-beam` (how parts connect), `globe`, `terminal`, `iphone` and `safari` (product frames), `dot-pattern` (quiet background). At most two loud effects on one screen. More: library skill `magic-ui`. Without React, take `react-bits` ideas or section 3 instead.

## 5. Lume

3D objects as HTML tags. An early version, so pin it exactly as here: with a newer `classy-solid` it does not start, and through a CDN link it fails. Build one file with npm:
```bash
mkdir -p ~/lume && cd ~/lume && echo '{"type":"module","dependencies":{"lume":"0.3.0-alpha.46","classy-solid":"0.4.3","three":"0.170.0","esbuild":"0.25.0"},"overrides":{"classy-solid":"0.4.3","three":"0.170.0"}}' > package.json && npm i
cat > main.js <<'JS'
import 'lume';
const box = document.querySelector('#box');
if (!matchMedia('(prefers-reduced-motion: reduce)').matches) box.rotation = (x, y, z) => [x + .4, y + .6, z];
JS
npx esbuild main.js --bundle --minify --format=esm --outfile=lume.js
cat > index.html <<'HTML'
<!doctype html><meta name="viewport" content="width=device-width">
<style>html,body{margin:0;height:100%;background:#101828}</style>
<lume-scene webgl perspective="800">
  <lume-ambient-light intensity="1"></lume-ambient-light>
  <lume-point-light align-point="0.5 0.5" position="200 -200 300" intensity="1500"></lume-point-light>
  <lume-box id="box" size="120 120 120" align-point="0.5 0.5" mount-point="0.5 0.5 0.5" color="#7aa2ff"></lume-box>
</lume-scene>
<script type="module" src="lume.js"></script>
HTML
```
An empty picture has nearly always one of two causes: the parent has no height, or there is no light. `align-point` is the place in the parent, `mount-point` the point of the object that sits there. The page needs a web server, not a double click. For a big or important 3D page use three.js (skills `realistic-graphics`, `3d-world-building`).

## 6. Check before handing over

1. Open the page in the browser on the sandbox at 390 and 1280 px wide. Read the console: a wrong link shows as 404 there.
2. Take a picture at the start, after one second and at the end of the page. All text is there, nothing stays invisible, nothing covers a button.
3. Once more with reduced motion switched on: all content visible, nothing moves.
4. Scroll fast up and down; press every button twice while it is still moving.
