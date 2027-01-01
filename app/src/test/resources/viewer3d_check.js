// Opens Zauric's 3D viewer (app/src/main/assets/viewer3d) in a real browser, served the way the app serves it (/assets/viewer3d/ and
// /model/), loads every test model, and prints one JSON line: per model its status, error, counts and how much of the screen it covers.
// Usage: node viewer3d_check.js <assets/viewer3d dir> <models dir> [screenshot dir]
const http = require('http'), fs = require('fs'), path = require('path');
const { chromium } = require('playwright');
const [assets, models, shots] = process.argv.slice(2);
const types = { '.html': 'text/html', '.js': 'text/javascript', '.wasm': 'application/wasm', '.json': 'application/json' };

const server = http.createServer((req, res) => {
  const u = decodeURIComponent(req.url.split('?')[0]);
  let file = null;
  if (u.startsWith('/assets/viewer3d/')) file = path.join(assets, u.slice('/assets/viewer3d/'.length));
  else if (u.startsWith('/model/')) file = path.join(models, u.slice('/model/'.length));
  if (!file || !fs.existsSync(file)) { res.writeHead(404); return res.end('not found'); }
  res.writeHead(200, { 'Content-Type': types[path.extname(file)] || 'application/octet-stream' });
  fs.createReadStream(file).pipe(res);
});

const cases = [
  ['cube.glb', 'glb'], ['cube_draco.glb', 'glb'], ['cube.gltf', 'gltf'], ['cube.obj', 'obj'], ['cube.stl', 'stl'], ['cube_ascii.stl', 'stl'],
  ['cube.ply', 'ply'], ['cloud.ply', 'ply'], ['cloud.xyz', 'xyz'], ['cube.dae', 'dae'], ['cube.3mf', '3mf'], ['broken.glb', 'glb'],
];

(async () => {
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  const port = server.address().port;
  const browser = await chromium.launch({ args: ['--use-gl=angle', '--use-angle=swiftshader', '--enable-unsafe-swiftshader', '--ignore-gpu-blocklist'] });
  const page = await browser.newPage({ viewport: { width: 400, height: 600 } });
  const out = {};
  for (const [file, ext] of cases) {
    const url = `http://127.0.0.1:${port}/assets/viewer3d/index.html?model=${encodeURIComponent('/model/' + file)}&ext=${ext}&bg=1a1a1a&fg=e8e6e3`;
    const logs = [];
    page.removeAllListeners('pageerror'); page.on('pageerror', (e) => logs.push(String(e)));
    await page.goto(url);
    try { await page.waitForFunction(() => window.__aura && window.__aura.status !== 'loading', null, { timeout: 30000 }); } catch (e) { logs.push('timeout'); }
    await page.waitForTimeout(400);
    const r = await page.evaluate(() => {
      const s = window.__aura || {};
      const c = document.querySelector('canvas');
      let lit = 0;
      if (c) {   // how much of the middle of the screen is not the background
        const t = document.createElement('canvas'); t.width = c.width; t.height = c.height;
        const g = t.getContext('2d'); g.drawImage(c, 0, 0);
        const d = g.getImageData(Math.floor(c.width / 4), Math.floor(c.height / 4), Math.floor(c.width / 2), Math.floor(c.height / 2)).data;
        let n = 0, k = 0;
        for (let i = 0; i < d.length; i += 4) { n++; if (Math.abs(d[i] - 0x1a) + Math.abs(d[i + 1] - 0x1a) + Math.abs(d[i + 2] - 0x1a) > 30) k++; }
        lit = k / n;
      }
      return { status: s.status, error: s.error, info: s.info, lit: Math.round(lit * 1000) / 1000, text: document.getElementById('info').textContent,
               anim: getComputedStyle(document.getElementById('anim')).display !== 'none' ? document.getElementById('anim').textContent : '' };
    });
    if (shots && (file === 'cube.glb' || file === 'broken.glb')) await page.screenshot({ path: path.join(shots, file + '.png') });
    out[file] = { ...r, logs };
  }
  // the wireframe button changes what is drawn
  await page.goto(`http://127.0.0.1:${port}/assets/viewer3d/index.html?model=${encodeURIComponent('/model/cube.stl')}&ext=stl`);
  await page.waitForFunction(() => window.__aura && window.__aura.status === 'ready', null, { timeout: 30000 });
  await page.click('#wire');
  out.wireframe = await page.evaluate(() => document.getElementById('wire').classList.contains('on'));
  await browser.close(); server.close();
  console.log(JSON.stringify(out));
})().catch((e) => { console.error(e); process.exit(1); });
