// realkit.js: realistic looks for three.js (WebGLRenderer), made in code, for phones too.
import * as THREE from 'three';
import { Water } from 'three/addons/objects/Water.js';
import { EffectComposer } from 'three/addons/postprocessing/EffectComposer.js';
import { RenderPass } from 'three/addons/postprocessing/RenderPass.js';
import { UnrealBloomPass } from 'three/addons/postprocessing/UnrealBloomPass.js';
import { OutputPass } from 'three/addons/postprocessing/OutputPass.js';

const coarse = matchMedia('(pointer:coarse)').matches;
export const Q = coarse ? { dpr: 1.5, tex: 256, shadow: 1024, mirror: 256, bloom: 0.5 } : { dpr: 2, tex: 512, shadow: 2048, mirror: 512, bloom: 1 };
export const time = { value: 0 };

// 1 noise: tileable, so no seams
function noise(seed) {
  const r = (x, y) => { const s = Math.sin(x * 127.1 + y * 311.7 + seed * 74.7) * 43758.5453; return s - Math.floor(s); };
  const s = t => t * t * (3 - 2 * t);
  const n = (x, y, p) => { const X = Math.floor(x), Y = Math.floor(y), u = s(x - X), v = s(y - Y), m = a => ((a % p) + p) % p;
    return (r(m(X), m(Y)) * (1 - u) + r(m(X + 1), m(Y)) * u) * (1 - v) + (r(m(X), m(Y + 1)) * (1 - u) + r(m(X + 1), m(Y + 1)) * u) * v; };
  return (x, y, p, oct) => { let a = 0.5, v = 0, t = 0; for (let i = 0; i < oct; i++) { v += a * n(x * p, y * p, p); t += a; a *= 0.5; p *= 2; } return v / t; };
}
const tex = (data, size, repeat, srgb) => { const t = new THREE.DataTexture(data, size, size); t.wrapS = t.wrapT = THREE.RepeatWrapping; t.repeat.set(repeat, repeat);
  t.magFilter = THREE.LinearFilter; t.minFilter = THREE.LinearMipmapLinearFilter; t.generateMipmaps = true; t.anisotropy = 4; if (srgb) t.colorSpace = THREE.SRGBColorSpace; t.needsUpdate = true; return t; };

// 1 noise colour, 2 normal map, 3 roughness map, 4 ambient occlusion: all from one height field
export function surface({ dark, light, scale = 6, octaves = 5, bump = 3, rough = [0.75, 1], ao = 0.7, stretch = [1, 1], ridged = false, seed = 1, repeat = 1, metalness = 0 }) {
  const n = Q.tex, f = noise(seed), h = new Float32Array(n * n), a = new THREE.Color(dark).convertLinearToSRGB(), b = new THREE.Color(light).convertLinearToSRGB();
  for (let y = 0; y < n; y++) for (let x = 0; x < n; x++) { const v = f(x / n * stretch[0], y / n * stretch[1], scale, octaves); h[y * n + x] = ridged ? 1 - Math.abs(2 * v - 1) : v; }
  const at = (x, y) => h[((y + n) % n) * n + (x + n) % n], C = new Uint8Array(n * n * 4), N = new Uint8Array(n * n * 4), R = new Uint8Array(n * n * 4), k = bump * n / 256;
  for (let y = 0; y < n; y++) for (let x = 0; x < n; x++) {
    const i = (y * n + x) * 4, v = at(x, y), g = (f(x / n, y / n, n / 4, 1) - 0.5) * 0.1, t = Math.min(1, Math.max(0, (v - 0.2) / 0.6 + g));
    C[i] = 255 * (a.r + (b.r - a.r) * t); C[i + 1] = 255 * (a.g + (b.g - a.g) * t); C[i + 2] = 255 * (a.b + (b.b - a.b) * t); C[i + 3] = 255;
    let dx = (at(x - 1, y) - at(x + 1, y)) * k * 4, dy = (at(x, y - 1) - at(x, y + 1)) * k * 4; const l = Math.hypot(dx, dy, 1);
    N[i] = 127.5 * (dx / l + 1); N[i + 1] = 127.5 * (dy / l + 1); N[i + 2] = 127.5 * (1 / l + 1); N[i + 3] = 255;
    const around = (at(x - 5, y) + at(x + 5, y) + at(x, y - 5) + at(x, y + 5)) / 4;                    // lower than its surroundings: a crevice
    R[i] = 255 * Math.max(0, 1 - ao * Math.max(0, (around - v) * 7)); R[i + 1] = 255 * (rough[1] + (rough[0] - rough[1]) * v); R[i + 2] = 255; R[i + 3] = 255;
  }
  const orm = tex(R, n, repeat);   // red: occlusion, green: roughness, blue: metalness
  return new THREE.MeshStandardMaterial({ map: tex(C, n, repeat, true), normalMap: tex(N, n, repeat), roughnessMap: orm, aoMap: orm, metalnessMap: orm, roughness: 1, metalness });
}

const patch = (m, name, fn) => { const old = m.onBeforeCompile, key = m.customProgramCacheKey?.bind(m); m.onBeforeCompile = (s, r) => { old?.call(m, s, r); fn(s); }; m.customProgramCacheKey = () => (key ? key() : '') + name; return m; };
const addWorld = s => { if (s.vertexShader.includes('vReal')) return; s.vertexShader = 'varying vec3 vReal;\n' + s.vertexShader.replace('#include <project_vertex>', '#include <project_vertex>\nvReal = (modelMatrix * vec4(transformed, 1.)).xyz;'); s.fragmentShader = 'varying vec3 vReal;\n' + s.fragmentShader; };

// 5 soft sun shadows that follow the player
export function sun(scene, { color = 0xffe2b8, power = 4, dir = [6, 8, 4], area = 24 } = {}) {
  const l = new THREE.DirectionalLight(color, power); l.castShadow = true; l.shadow.mapSize.set(Q.shadow, Q.shadow); l.shadow.radius = 4; l.shadow.bias = -0.0003; l.shadow.normalBias = 0.04;
  Object.assign(l.shadow.camera, { left: -area, right: area, top: area, bottom: -area, near: 1, far: area * 6 });
  l.userData.dir = new THREE.Vector3(...dir).normalize(); l.follow = p => { l.target.position.copy(p); l.position.copy(p).addScaledVector(l.userData.dir, area * 3); }; l.follow(new THREE.Vector3());
  scene.add(l, l.target); return l;
}
// 6 thin cloth and leaves glow when the sun is behind them
export const thin = (m, sunLight, { color = 0xff7a3c, power = 1.6 } = {}) => { m.side = THREE.DoubleSide; return patch(m, 'thin', s => { addWorld(s);
  Object.assign(s.uniforms, { uThin: { value: new THREE.Color(color).multiplyScalar(power) }, uSun: { value: sunLight.userData.dir } });
  s.fragmentShader = 'uniform vec3 uThin, uSun;\n' + s.fragmentShader.replace('#include <emissivemap_fragment>', `#include <emissivemap_fragment>
    { vec3 n = normalize(cross(dFdx(vReal), dFdy(vReal))), v = normalize(cameraPosition - vReal); float other = step(dot(n, uSun) * dot(n, v), 0.);
      totalEmissiveRadiance += uThin * diffuseColor.rgb * other * abs(dot(n, uSun)) * (.45 + .55 * pow(max(dot(-v, uSun), 0.), 3.)); }`); }); };
// 9 Fresnel light along the edges
export const rim = (m, { color = 0xffd9a8, power = 0.3, width = 4 } = {}) => patch(m, 'rim', s => { Object.assign(s.uniforms, { uRim: { value: new THREE.Color(color).multiplyScalar(power) }, uRimW: { value: width } });
  s.fragmentShader = 'uniform vec3 uRim; uniform float uRimW;\n' + s.fragmentShader.replace('#include <opaque_fragment>', `outgoingLight += uRim * pow(1. - saturate(dot(normalize(vViewPosition), normal)), uRimW);\n#include <opaque_fragment>`); });
// 8 moving caustics on everything below the water level
export const caustics = (m, { level = 0, color = 0xbfeee0, power = 2.2, scale = 1.3 } = {}) => patch(m, 'caustic', s => { addWorld(s);
  Object.assign(s.uniforms, { uTime: time, uLevel: { value: level }, uCau: { value: new THREE.Color(color).multiplyScalar(power) }, uCauS: { value: scale } });
  s.fragmentShader = `uniform float uTime, uLevel, uCauS; uniform vec3 uCau;
    float cau(vec2 p) { vec2 i = p; float c = 1.; for (int n = 0; n < 5; n++) { float t = uTime * .5 * (1. - 3.5 / float(n + 1)); i = p + vec2(cos(t - i.x) + sin(t + i.y), sin(t - i.y) + cos(t + i.x)); c += 1. / length(vec2(p.x / (sin(i.x + t) * 200.), p.y / (cos(i.y + t) * 200.))); } c = 1.17 - pow(c / 5., 1.4); return pow(abs(c), 8.); }
    ` + s.fragmentShader.replace('#include <opaque_fragment>', `{ float d = uLevel - vReal.y; if (d > 0.) outgoingLight += diffuseColor.rgb * uCau * min(cau(mod(vReal.xz * uCauS, 6.28318) - 250.), 1.5) * smoothstep(0., .25, d) * exp(-d * .5); }\n#include <opaque_fragment>`); });

// 7 water that mirrors the scene, clear when you look down, a mirror when you look along it
export function water(geo, sunLight, { color = 0x0f4a52, ripple = 1, clear = 0.4 } = {}) {
  const n = 256, f = noise(9), d = new Uint8Array(n * n * 4), h = (x, y) => f(((x + n) % n) / n, ((y + n) % n) / n, 8, 4);
  for (let y = 0; y < n; y++) for (let x = 0; x < n; x++) { const i = (y * n + x) * 4, dx = (h(x - 1, y) - h(x + 1, y)) * 14, dy = (h(x, y - 1) - h(x, y + 1)) * 14, l = Math.hypot(dx, dy, 1); d[i] = 127.5 * (dx / l + 1); d[i + 1] = 127.5 * (dy / l + 1); d[i + 2] = 127.5 * (1 / l + 1); d[i + 3] = 255; }
  const w = new Water(geo, { textureWidth: Q.mirror, textureHeight: Q.mirror, waterNormals: tex(d, n, 1), sunDirection: sunLight.userData.dir, sunColor: sunLight.color, waterColor: color, distortionScale: ripple, fog: true });
  w.rotation.x = -Math.PI / 2; w.material.transparent = true; w.material.uniforms.size.value = 3; w.material.uniforms.time = time;
  w.material.fragmentShader = w.material.fragmentShader.replace('gl_FragColor = vec4( outgoingLight, alpha );', `gl_FragColor = vec4( mix(waterColor * 2.2, outgoingLight, clamp(reflectance * 1.5 + .12, 0., 1.)), mix(${(1 - clear).toFixed(2)}, 1., clamp(reflectance * 1.6, 0., 1.)) );`); return w;
}
// 10 fog with a height: thick in the canyon, thin above, warm towards the sun (the ray through it is summed in closed form). Call before any material is made.
export function heightFog(scene, sunLight, { color = 0xd9b48f, density = 0.012, falloff = 0.15, base = 0, glow = 0xffc890 } = {}) {
  scene.fog = new THREE.FogExp2(color, density); const g = new THREE.Color(glow), s = sunLight.userData.dir, f = x => Number(x).toFixed(5);
  THREE.ShaderChunk.fog_pars_vertex = '#ifdef USE_FOG\n varying float vFogDepth; varying vec3 vFogW;\n#endif';
  THREE.ShaderChunk.fog_vertex = '#ifdef USE_FOG\n vFogDepth = -mvPosition.z; vFogW = (inverse(viewMatrix) * mvPosition).xyz;\n#endif';
  THREE.ShaderChunk.fog_pars_fragment = '#ifdef USE_FOG\n uniform vec3 fogColor; varying float vFogDepth; varying vec3 vFogW; uniform float fogDensity;\n#endif';
  THREE.ShaderChunk.fog_fragment = `#ifdef USE_FOG
    { vec3 r = vFogW - cameraPosition; float len = length(r), k = ${f(falloff)}, a = exp(-k * max(cameraPosition.y - ${f(base)}, -4.)), dy = k * r.y;
      float sum = fogDensity * len * a * (abs(dy) > .001 ? (1. - exp(-dy)) / dy : 1.); float toSun = pow(max(dot(r / len, vec3(${f(s.x)}, ${f(s.y)}, ${f(s.z)})), 0.), 6.);
      gl_FragColor.rgb = mix(gl_FragColor.rgb, mix(fogColor, vec3(${f(g.r)}, ${f(g.g)}, ${f(g.b)}) * 1.2, toSun * .6), 1. - exp(-max(sum, 0.))); }
  #endif`;
}
// 11 bloom for what is brighter than white (emissiveIntensity 3 and more), 12 ACES film colours at the very end
export function stage(renderer, scene, camera, { exposure = 1, bloom = 0.35 } = {}) {
  renderer.setPixelRatio(Math.min(devicePixelRatio, Q.dpr)); renderer.shadowMap.enabled = true; renderer.shadowMap.type = THREE.PCFShadowMap;
  renderer.toneMapping = THREE.ACESFilmicToneMapping; renderer.toneMappingExposure = exposure;
  const c = new EffectComposer(renderer), glow = new UnrealBloomPass(new THREE.Vector2(innerWidth, innerHeight), bloom, 0.6, 1); c.addPass(new RenderPass(scene, camera)); c.addPass(glow); c.addPass(new OutputPass());
  const size = () => { camera.aspect = innerWidth / innerHeight; camera.updateProjectionMatrix(); renderer.setSize(innerWidth, innerHeight); c.setPixelRatio(renderer.getPixelRatio()); c.setSize(innerWidth, innerHeight); glow.setSize(innerWidth * Q.bloom, innerHeight * Q.bloom); };
  size(); addEventListener('resize', size); let slow = 0, plain = false;
  // too slow for two seconds: first fewer pixels, then no bloom
  return { render(dt) { time.value += dt; slow = dt > 1 / 28 ? slow + dt : 0; if (slow > 2) { slow = 0; if (renderer.getPixelRatio() > 1) { renderer.setPixelRatio(1); size(); } else plain = true; } plain ? renderer.render(scene, camera) : c.render(); }, composer: c };
}
