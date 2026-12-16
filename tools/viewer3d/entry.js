// Aura's 3D model viewer: shows one model file (the page's ?model= address) with touch controls. Bundled by build.sh into
// app/src/main/assets/viewer3d/viewer.js; the app serves it, and the model, from inside the app (nothing is fetched from the internet).
import * as THREE from 'three';
import { OrbitControls } from 'three/examples/jsm/controls/OrbitControls.js';
import { RoomEnvironment } from 'three/examples/jsm/environments/RoomEnvironment.js';
import { GLTFLoader } from 'three/examples/jsm/loaders/GLTFLoader.js';
import { DRACOLoader } from 'three/examples/jsm/loaders/DRACOLoader.js';
import { MeshoptDecoder } from 'three/examples/jsm/libs/meshopt_decoder.module.js';
import { OBJLoader } from 'three/examples/jsm/loaders/OBJLoader.js';
import { MTLLoader } from 'three/examples/jsm/loaders/MTLLoader.js';
import { STLLoader } from 'three/examples/jsm/loaders/STLLoader.js';
import { FBXLoader } from 'three/examples/jsm/loaders/FBXLoader.js';
import { PLYLoader } from 'three/examples/jsm/loaders/PLYLoader.js';
import { ColladaLoader } from 'three/examples/jsm/loaders/ColladaLoader.js';
import { KMZLoader } from 'three/examples/jsm/loaders/KMZLoader.js';
import { ThreeMFLoader } from 'three/examples/jsm/loaders/3MFLoader.js';
import { AMFLoader } from 'three/examples/jsm/loaders/AMFLoader.js';
import { TDSLoader } from 'three/examples/jsm/loaders/TDSLoader.js';
import { USDZLoader } from 'three/examples/jsm/loaders/USDZLoader.js';
import { VRMLLoader } from 'three/examples/jsm/loaders/VRMLLoader.js';
import { VOXLoader, VOXMesh } from 'three/examples/jsm/loaders/VOXLoader.js';
import { PCDLoader } from 'three/examples/jsm/loaders/PCDLoader.js';
import { XYZLoader } from 'three/examples/jsm/loaders/XYZLoader.js';
import { VTKLoader } from 'three/examples/jsm/loaders/VTKLoader.js';
import { GCodeLoader } from 'three/examples/jsm/loaders/GCodeLoader.js';

const state = { status: 'loading', error: '', info: null };
window.__aura = state;

const q = new URLSearchParams(location.search);
const modelUrl = q.get('model') || '';
const ext = (q.get('ext') || modelUrl.split('?')[0].split('.').pop() || '').toLowerCase();
const bg = '#' + (q.get('bg') || '1a1a1a').replace(/[^0-9a-fA-F]/g, '').slice(0, 6);
const fg = '#' + (q.get('fg') || 'e8e6e3').replace(/[^0-9a-fA-F]/g, '').slice(0, 6);
const base = modelUrl.slice(0, modelUrl.lastIndexOf('/') + 1);

const $ = (id) => document.getElementById(id);
document.documentElement.style.setProperty('--bg', bg);
document.documentElement.style.setProperty('--fg', fg);

function fail(msg) {
  state.status = 'error'; state.error = msg;
  $('msg').textContent = msg; $('msg').className = 'msg error';
  $('bar').style.display = 'none';
}

let renderer = null;
try { renderer = new THREE.WebGLRenderer({ antialias: true, preserveDrawingBuffer: true }); } catch (e) { renderer = null; }
if (!renderer) {
  fail('This phone cannot show 3D here (WebGL is not available). Download the file to open it in a 3D app.');
  throw new Error('no WebGL');
}
renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));
renderer.setSize(window.innerWidth, window.innerHeight);
renderer.outputColorSpace = THREE.SRGBColorSpace;
renderer.toneMapping = THREE.ACESFilmicToneMapping;
renderer.toneMappingExposure = 0.9;
document.body.prepend(renderer.domElement);

const scene = new THREE.Scene();
scene.background = new THREE.Color(bg);
const pmrem = new THREE.PMREMGenerator(renderer);
scene.environment = pmrem.fromScene(new RoomEnvironment(), 0.04).texture;
scene.environmentIntensity = 0.6;
scene.add(new THREE.HemisphereLight(0xffffff, 0x404040, 0.35));
const sun = new THREE.DirectionalLight(0xffffff, 1.0);
sun.position.set(3, 6, 4);
scene.add(sun);

const camera = new THREE.PerspectiveCamera(45, window.innerWidth / window.innerHeight, 0.01, 1000);
const controls = new OrbitControls(camera, renderer.domElement);
controls.enableDamping = true;
controls.dampingFactor = 0.08;
controls.screenSpacePanning = true;

const clock = new THREE.Clock();
let mixer = null, clips = [], clip = -1, action = null, grid = null, home = null, model = null, wire = false;

function points(geometry) {
  return new THREE.Points(geometry, new THREE.PointsMaterial({ size: 2, sizeAttenuation: false, vertexColors: !!geometry.getAttribute('color'), color: geometry.getAttribute('color') ? 0xffffff : 0xb8c0cc }));
}

function plain(geometry) {
  geometry.computeVertexNormals?.();
  const color = !!geometry.getAttribute('color');
  return new THREE.MeshStandardMaterial({ color: color ? 0xffffff : 0xb8c0cc, vertexColors: color, metalness: 0.05, roughness: 0.55, side: THREE.DoubleSide });
}

function fromGeometry(geometry) {
  // a file of points only (a scan) is shown as points
  if (ext === 'ply' && !geometry.index) return points(geometry);
  return new THREE.Mesh(geometry, plain(geometry));
}

function loaderFor(manager) {
  switch (ext) {
    case 'glb': case 'gltf': case 'vrm': {
      const l = new GLTFLoader(manager);
      const draco = new DRACOLoader(manager);
      draco.setDecoderPath('draco/');
      draco.setDecoderConfig({ type: 'wasm' });
      l.setDRACOLoader(draco);
      l.setMeshoptDecoder(MeshoptDecoder);
      return [l, (g) => { clips = g.animations || []; return g.scene || g.scenes?.[0]; }];
    }
    case 'obj': return [new OBJLoader(manager), (o) => o];
    case 'stl': return [new STLLoader(manager), fromGeometry];
    case 'ply': return [new PLYLoader(manager), fromGeometry];
    case 'fbx': return [new FBXLoader(manager), (o) => { clips = o.animations || []; return o; }];
    case 'dae': return [new ColladaLoader(manager), (c) => { clips = c.scene?.animations || []; return c.scene; }];
    case 'kmz': return [new KMZLoader(manager), (c) => c.scene];
    case '3mf': return [new ThreeMFLoader(manager), (o) => o];
    case 'amf': return [new AMFLoader(manager), (o) => o];
    case '3ds': return [new TDSLoader(manager), (o) => o];
    case 'usdz': return [new USDZLoader(manager), (o) => o];
    case 'wrl': case 'vrml': return [new VRMLLoader(manager), (o) => o];
    case 'vox': return [new VOXLoader(manager), (chunks) => { const g = new THREE.Group(); chunks.forEach((c) => g.add(new VOXMesh(c))); return g; }];
    case 'pcd': return [new PCDLoader(manager), (o) => o];
    case 'xyz': return [new XYZLoader(manager), points];
    case 'vtk': case 'vtp': return [new VTKLoader(manager), fromGeometry];
    case 'gcode': return [new GCodeLoader(manager), (o) => o];
    default: return [null, null];
  }
}

function count(root) {
  let meshes = 0, tris = 0, points = 0, materials = new Set();
  root.traverse((o) => {
    if (o.isMesh) {
      meshes++;
      const g = o.geometry;
      tris += g.index ? g.index.count / 3 : (g.getAttribute('position')?.count || 0) / 3;
      (Array.isArray(o.material) ? o.material : [o.material]).forEach((m) => m && materials.add(m.uuid));
    } else if (o.isPoints) points += o.geometry.getAttribute('position')?.count || 0;
  });
  return { meshes, triangles: Math.round(tris), points, materials: materials.size };
}

function frame(root) {
  const box = new THREE.Box3().setFromObject(root);
  if (box.isEmpty()) return false;
  const size = box.getSize(new THREE.Vector3());
  const center = box.getCenter(new THREE.Vector3());
  root.position.sub(center);
  const radius = Math.max(size.length() / 2, 1e-6);
  const vfov = camera.fov * Math.PI / 180;
  const hfov = 2 * Math.atan(Math.tan(vfov / 2) * camera.aspect);
  const dist = radius / Math.sin(Math.min(vfov, hfov) / 2) * 1.15;
  camera.near = dist / 1000; camera.far = dist * 100; camera.updateProjectionMatrix();
  camera.position.set(dist * 0.6, dist * 0.45, dist * 0.65);
  controls.target.set(0, 0, 0);
  controls.minDistance = radius * 0.05; controls.maxDistance = dist * 20;
  controls.update();
  home = { pos: camera.position.clone() };
  grid = new THREE.GridHelper(radius * 4, 20, 0x888888, 0x555555);
  grid.material.transparent = true; grid.material.opacity = 0.35;
  grid.position.y = -size.y / 2;
  scene.add(grid);
  return true;
}

function playClip(i) {
  if (!mixer || !clips.length) return;
  if (action) action.stop();
  clip = (i + clips.length) % clips.length;
  action = mixer.clipAction(clips[clip]);
  action.reset().play();
  $('anim').textContent = (clips[clip].name || 'Animation') + (clips.length > 1 ? ` (${clip + 1}/${clips.length})` : '');
}

function setupUi() {
  $('reset').onclick = () => { if (home) { camera.position.copy(home.pos); controls.target.set(0, 0, 0); controls.update(); } };
  $('spin').onclick = () => { controls.autoRotate = !controls.autoRotate; $('spin').classList.toggle('on', controls.autoRotate); };
  $('wire').onclick = () => {
    wire = !wire; $('wire').classList.toggle('on', wire);
    model?.traverse((o) => { if (o.isMesh) (Array.isArray(o.material) ? o.material : [o.material]).forEach((m) => { if (m) m.wireframe = wire; }); });
  };
  $('grid').onclick = () => { if (grid) { grid.visible = !grid.visible; $('grid').classList.toggle('on', grid.visible); } };
  if (clips.length) {
    $('anim').style.display = '';
    $('anim').onclick = () => playClip(clip + 1);
  }
}

function start() {
  if (!modelUrl) return fail('No model to show.');
  const manager = new THREE.LoadingManager();
  const [loader, toObject] = loaderFor(manager);
  if (!loader) return fail('This kind of 3D file (.' + ext + ') cannot be previewed here.');
  loader.load(modelUrl, (data) => {
    try {
      model = toObject(data);
      if (!model) return fail('This file has no model in it.');
      scene.add(model);
      if (!frame(model)) return fail('This model is empty: it has nothing to show.');
      if (clips.length) { mixer = new THREE.AnimationMixer(model); playClip(0); }
      const c = count(model);
      state.info = { ...c, animations: clips.length, format: ext };
      const parts = [];
      if (c.triangles) parts.push(c.triangles.toLocaleString() + ' triangles');
      if (c.points) parts.push(c.points.toLocaleString() + ' points');
      if (c.meshes > 1) parts.push(c.meshes + ' meshes');
      if (clips.length) parts.push(clips.length + (clips.length === 1 ? ' animation' : ' animations'));
      $('info').textContent = parts.join('  ·  ');
      $('msg').textContent = ''; $('msg').className = 'msg';
      $('bar').style.display = '';
      setupUi();
      state.status = 'ready';
    } catch (e) {
      fail('This model could not be shown: ' + (e && e.message || e));
    }
  }, (p) => {
    if (p && p.lengthComputable && p.total) $('msg').textContent = 'Loading the model… ' + Math.round(p.loaded / p.total * 100) + '%';
  }, (e) => {
    const m = String(e && (e.message || e.target?.statusText) || e || '');
    if (/KTX2|basisu/i.test(m)) return fail('This model uses compressed textures (KTX2) that cannot be previewed here. Download it to open it in a 3D app.');
    if (ext === 'usdz' && /usdc|crate|binary/i.test(m)) return fail('This USDZ file uses the binary USD format, which cannot be previewed here.');
    if (/JSON|Unexpected token|Invalid typed array|Offset is outside|magic|header|parse/i.test(m)) {
      return fail('This model could not be opened. The file may be damaged, or it is not really a .' + ext + ' file.');
    }
    fail('This model could not be opened' + (m ? ': ' + m.slice(0, 160) : '.'));
  });
}

window.addEventListener('resize', () => {
  camera.aspect = window.innerWidth / window.innerHeight; camera.updateProjectionMatrix();
  renderer.setSize(window.innerWidth, window.innerHeight);
});
let lastTap = 0;
renderer.domElement.addEventListener('pointerdown', () => { const h = $('hint'); if (h) h.style.opacity = '0'; }, { once: true });
renderer.domElement.addEventListener('pointerup', () => { const t = Date.now(); if (t - lastTap < 300) $('reset').click(); lastTap = t; });

renderer.setAnimationLoop(() => {
  const dt = clock.getDelta();
  if (mixer) mixer.update(dt);
  controls.update();
  renderer.render(scene, camera);
});

start();
