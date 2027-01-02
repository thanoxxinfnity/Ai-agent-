# Video animation

Animated videos made with code: titles, logos, explainers, product clips, charts that move, maths and science lessons. The result is always a real .mp4 made on the sandbox, never only a plan or a script.

No sandbox: say that a video needs one (Settings > Sandbox) and offer the same animation as a web page (skill `web-animation`).

**More styles.** The skill library holds over a hundred motion graphics skills, one per look (logo sting, liquid glass, paper collage, whiteboard, pixel art, product launch, captions). When the user wants a certain look, call find_skills with words like "motion logo glass" and load the one that fits with this one; use this one for rendering. A "what happens if" question belongs to the `what-if-shorts` skill.

## 1. Choose the tool

| The user wants | Tool | Why |
|---|---|---|
| Titles, logo, text, icons, a product clip, a Reel | **A web page filmed frame by frame** (section 3) | fastest start, nothing to learn, every browser effect works, all parts MIT |
| Maths, physics, graphs, algorithms, geometry | **Manim Community** (section 4) | made for it: axes, formulas, transforms, camera |
| Many videos from data, long videos with clips, captions and sound, a React project | **Remotion** (section 5) | sequences, media and captions are built in; read its licence note |
| A drawn explainer told step by step, vector scenes with exact timing | **Motion Canvas** (section 6) | the scene reads like a script, one step after the other |
| Pixel-art story with little characters | skill `create-pixel-art-video` | |
| "What happens if...", a 3D Short that explains something | skill `what-if-shorts` | |
| A 3D object or scene | skill `blender-models`, or three.js in section 3 | |

If they name a tool, use that one. If not, choose yourself and say which in half a sentence. `3b1b/manim` (ManimGL, package `manimgl`) is the original author's own version: it needs a graphics window and its code differs from the Community one. Use it only when the user has ManimGL code; never mix the two, `from manimlib import *` is ManimGL and `from manim import *` is Community.

## 2. Before any code

1. One line each: what it must say, length, size, sound. When nothing is said: 1080x1920 for Reels and Shorts, 1920x1080 for YouTube, 1080x1080 for a post; 30 fps; 6 to 15 s.
2. A shot list with times: `0.0-1.2 logo grows in / 1.2-4.0 three points, one after another / 4.0-6.0 name and link, held still`.
3. Rules that make it look made by a designer:
   - One idea on screen at a time. The first second already shows something worth watching.
   - Things arrive fast and settle softly (ease out, 400 to 800 ms); they leave quicker than they came. Nothing moves at constant speed except a slow camera push.
   - Stagger parts of a group by 40 to 120 ms.
   - Text stays readable for at least 1 second per 3 words after it has stopped moving, and the last frame holds for a second.
   - Phone video: text at least 60 px high at 1080 wide; keep the top 250 px and the bottom 350 px free of text, the apps draw over them.
   - Two or three colours, one typeface in two weights. Hindi text needs a font that has it: `apt-get install -y fonts-noto-core` or a web font such as Noto Sans Devanagari.
4. Real words, names and numbers from the user. Do not copy a film, a brand's animation or a famous character.

## 3. A web page filmed frame by frame

The page does not play by itself. It offers `DURATION` (ms), `seek(ms)` and `READY`, and the script asks for each frame, so nothing is ever dropped, however slow the sandbox is.

```bash
mkdir -p ~/clip && cd ~/clip && npm init -y >/dev/null && npm i playwright && npx playwright install --with-deps chromium && (command -v ffmpeg || apt-get install -y ffmpeg)
```
Skip the browser install when the sandbox already has one that starts.

`video.html`:
```html
<!doctype html><meta charset="utf-8">
<style>
  html, body { margin: 0; width: 1080px; height: 1920px; overflow: hidden; background: #0f172a; color: #fff; font-family: system-ui, sans-serif }
  main { position: absolute; inset: 0; display: grid; place-content: center; justify-items: center; gap: 60px }
  .mark { width: 260px; height: 260px; border-radius: 70px; background: linear-gradient(135deg, #7aa2ff, #ff7ac6) }
  h1 { font-size: 130px; line-height: 1.1; margin: 0; text-align: center }
</style>
<main><div class="mark"></div><h1 id="t">Hello Reels</h1></main>
<script type="module">
import { createTimeline, splitText, stagger } from 'https://cdn.jsdelivr.net/npm/animejs@5.1.0/+esm';
await document.fonts.ready;
const { chars } = splitText('#t', { chars: true });
const tl = createTimeline({ autoplay: false, defaults: { ease: 'outExpo' } })
  .add('.mark', { scale: [0, 1], rotate: [-120, 0], duration: 900 })
  .add(chars, { y: ['1em', 0], opacity: [0, 1], duration: 700, delay: stagger(40) }, '-=400')
  .add('main', { scale: [1, 1.06], duration: 1400, ease: 'linear' }, '<');
window.DURATION = 3000;
window.seek = ms => tl.seek(ms);
window.READY = true;
</script>
```

`render.mjs`, run as `node render.mjs video.html out.mp4 1080 1920 30 [music.mp3]`:
```js
import { chromium } from 'playwright';
import { spawn } from 'child_process';
import { once } from 'events';
import { pathToFileURL } from 'url';
const [file, out = 'out.mp4', W = 1080, H = 1920, FPS = 30, sound = ''] = process.argv.slice(2);
const b = await chromium.launch(), p = await b.newPage({ viewport: { width: +W, height: +H } });
p.on('pageerror', e => { console.error('PAGE ERROR', e.message); process.exit(1) });
await p.goto(pathToFileURL(file).href);
await p.waitForFunction('window.READY', null, { timeout: 30000 });
const n = Math.round(await p.evaluate('DURATION') / 1000 * FPS);
const ff = spawn('ffmpeg', ['-y', '-loglevel', 'error', '-f', 'image2pipe', '-c:v', 'mjpeg', '-framerate', FPS, '-i', '-',
  ...(sound ? ['-i', sound, '-c:a', 'aac', '-b:a', '192k', '-shortest'] : []),
  '-c:v', 'libx264', '-crf', '18', '-pix_fmt', 'yuv420p', '-movflags', '+faststart', out], { stdio: ['pipe', 'inherit', 'inherit'] });
for (let i = 0; i < n; i++) {
  await p.evaluate(ms => { seek(ms); return new Promise(r => requestAnimationFrame(r)) }, i * 1000 / FPS);
  if (!ff.stdin.write(await p.screenshot({ type: 'jpeg', quality: 95 }))) await once(ff.stdin, 'drain');
}
ff.stdin.end();
const [code] = await once(ff, 'close');
await b.close(); console.log(code ? 'FAILED' : `OK ${out} ${n} frames`); process.exit(code);
```
- About 10 frames a second at 1080x1920: a 15 s clip takes under a minute.
- Other libraries film the same way when they can jump to a time: Lottie `anim.goToAndStop(ms / 1000 * fps, true)`; tween.js `group.update(ms)`; a three.js or canvas scene that draws everything from the time it is given. CSS animations: `document.getAnimations().forEach(a => { a.pause(); a.currentTime = ms })`.
- Never use `Date.now()`, `setTimeout`, a free running `requestAnimationFrame` loop or plain `Math.random()` in such a page: they do not follow `seek`. For chance use a seeded generator.
- A `<video>` inside the page does not follow either: cut clips in with ffmpeg afterwards or use Remotion.

## 4. Manim Community

```bash
apt-get install -y libcairo2-dev libpango1.0-dev pkg-config ffmpeg build-essential python3-dev
python3 -m venv ~/manim && ~/manim/bin/pip install manim
```
Without the two `-dev` packages the install stops at `manimpango`. `MathTex` and `Tex` need LaTeX (`apt-get install -y texlive-latex-extra dvisvgm`, about 1 GB): ask before that, or write simple formulas with `Text("A = π r²")`, which needs none.

```python
from manim import *

class CircleArea(Scene):
    def construct(self):
        title = Text("Area of a circle", font_size=44).to_edge(UP)
        c = Circle(radius=1.6, color=BLUE, fill_opacity=.35)
        r = Line(c.get_center(), c.get_right(), color=YELLOW)
        f = Text("A = π r²", font_size=52, t2c={"r": YELLOW}).next_to(c, DOWN, buff=.5)
        self.play(Write(title))
        self.play(Create(c), run_time=1.2)
        self.play(Create(r))
        self.play(FadeIn(f, shift=UP * .3))
        self.wait(1)
```
- Draft: `~/manim/bin/manim render -ql scene.py CircleArea`. Final: `-qh` (1080p60). Upright: `-r 1080,1920 --fps 30` and `config.frame_width = 4.5; config.frame_height = 8` right after the import, with smaller text, since the picture is only 4.5 units wide. Result under `media/videos/`.
- `Transform(a, b)` leaves `a` on screen; `ReplacementTransform(a, b)` leaves `b`. For a formula that changes: `TransformMatchingTex`.
- Values that move together: `ValueTracker` plus `always_redraw(lambda: ...)`. A moving camera: `MovingCameraScene`.
- Keep things inside the picture: `VGroup(...).arrange(DOWN).scale_to_fit_width(config.frame_width - 1)`.
- Deeper: library skills `manim` and `manim-video`.

## 5. Remotion

**Licence, say it once to the user:** free for individuals and companies of up to 3 people; larger companies need a paid licence (remotion.dev/license). If that does not suit them, use section 3 or 6.

```bash
mkdir -p ~/rvideo/src && cd ~/rvideo && npm init -y >/dev/null && npm i remotion@4 @remotion/cli@4 react@19 react-dom@19
```
`src/index.jsx`:
```jsx
import React from 'react';
import { registerRoot, Composition, AbsoluteFill, Sequence, spring, interpolate, useCurrentFrame, useVideoConfig } from 'remotion';

const Title = ({ text }) => {
  const f = useCurrentFrame(), { fps } = useVideoConfig();
  const scale = spring({ frame: f, fps, config: { damping: 12 } });
  const opacity = interpolate(f, [0, 10], [0, 1], { extrapolateRight: 'clamp' });
  return <AbsoluteFill style={{ justifyContent: 'center', alignItems: 'center', background: '#0f172a', color: '#fff', font: '700 110px system-ui' }}>
    <div style={{ transform: `scale(${scale})`, opacity }}>{text}</div>
  </AbsoluteFill>;
};
const Video = () => <>
  <Sequence durationInFrames={45}><Title text="First" /></Sequence>
  <Sequence from={45}><Title text="Second" /></Sequence>
</>;
registerRoot(() => <Composition id="Main" component={Video} durationInFrames={90} fps={30} width={1080} height={1920} />);
```
Render: `npx remotion render src/index.jsx Main out/main.mp4 --concurrency=2`. It downloads its own browser once; if that is blocked add `--browser-executable=/path/to/chrome-headless-shell`.
- Everything must come from `useCurrentFrame()`. CSS transitions, CSS animations and timers flicker or stand still in the result.
- Files go into `public/` and are read with `staticFile('name.mp3')`. Keep all `remotion` and `@remotion/*` packages on one version.
- The makers' own guides are in the library; load what you need: `remotion-create`, `remotion-markup` (timing, transitions, sound, fonts, 3D, charts), `remotion-captions`, `remotion-render`, `remotion-maps`, `remotion-saas`, `remotion-docs`.

## 6. Motion Canvas

```bash
mkdir -p ~/mc/src/scenes && cd ~/mc && npm init -y >/dev/null && npm pkg set type=module && npm i @motion-canvas/core@3.17.2 @motion-canvas/2d@3.17.2 @motion-canvas/ffmpeg@3.17.2 @motion-canvas/ui@3.17.2 @motion-canvas/vite-plugin@3.17.2 vite@4 playwright
```
`vite.config.js`:
```js
import { defineConfig } from 'vite';
import mc from '@motion-canvas/vite-plugin';
import ff from '@motion-canvas/ffmpeg';
const d = m => m.default ?? m;
export default defineConfig({ plugins: [d(mc)({ project: './src/project.js' }), d(ff)()] });
```
`src/project.js`:
```js
import { makeProject } from '@motion-canvas/core';
import example from './scenes/example?scene';
export default makeProject({ scenes: [example] });
```
`src/scenes/example.jsx`:
```jsx
import { makeScene2D, Circle, Txt } from '@motion-canvas/2d';
import { all, createRef, waitFor, easeOutBack } from '@motion-canvas/core';
export default makeScene2D(function* (view) {
  view.fill('#0f172a');
  const c = createRef(), t = createRef();
  view.add(<><Circle ref={c} size={320} fill={'#7aa2ff'} scale={0} /><Txt ref={t} text={'Hello'} y={300} fill={'#fff'} fontSize={90} opacity={0} /></>);
  yield* all(c().scale(1, .8, easeOutBack), t().opacity(1, .8));
  yield* c().position.x(400, .6).to(0, .6);
  yield* waitFor(.5);
});
```
It has no render command, only a button in its editor. This presses it without a screen (`node render.mjs`, result `output/project.mp4`):
```js
import { createServer } from 'vite';
import { chromium } from 'playwright';
const s = await (await createServer({ server: { host: '127.0.0.1', port: 9123 } })).listen();
const b = await chromium.launch(), p = await b.newPage({ viewport: { width: 1400, height: 900 } });
await p.goto('http://127.0.0.1:9123'); await p.waitForSelector('#render'); await p.waitForTimeout(1500);
for (const x of await p.$$('select')) {
  const names = await x.$$eval('option', o => o.map(i => i.text)), ff = names.find(n => n.includes('FFmpeg'));
  if (ff) await x.selectOption({ label: ff });
}
await p.click('#render');
await p.waitForSelector('#render[data-rendering="true"]', { timeout: 10000 }).catch(() => {});
await p.waitForSelector('#render:not([data-rendering="true"])', { timeout: 600000 });
await b.close(); await s.close(); process.exit(0);
```
- `yield*` waits for a move, `all(...)` runs moves together, `chain` one after another, `sequence(.1, ...)` staggered. A forgotten `yield*` means nothing moves.
- The origin is the middle of the picture. Size (`shared.size`) and frame rate (`rendering.fps`) are in `src/project.meta`, which the first render writes; change them there and render again.
- Deeper: library skill `motion-canvas`.

## 7. Sound, GIF, check, hand over

- Sound made in code: skill `game-sound`. Add it: `ffmpeg -i out.mp4 -i music.mp3 -c:v copy -c:a aac -shortest -movflags +faststart final.mp4`. Music from others only when the user has the right to it.
- GIF only when asked: `ffmpeg -i out.mp4 -vf "fps=15,scale=480:-1:flags=lanczos,split[a][b];[a]palettegen[p];[b][p]paletteuse" out.gif`.
- **Look before you hand over.** `ffprobe -v error -show_entries stream=codec_name,width,height,duration -of csv out.mp4` must show h264, the right size and length. Then make a sheet and look at it: `ffmpeg -y -i out.mp4 -vf "fps=2,scale=200:-1,tile=6x3" -frames:v 1 sheet.png`. Nothing cut off, no empty frames, no text over text, the end holds. Repair and render again when something is wrong.
- Give the .mp4 with send_file, and say in one line how long it is and what you could not check, such as how the sound feels.
