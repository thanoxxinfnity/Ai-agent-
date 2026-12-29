---
name: game-maker-web
description: Two complete games in one HTML file each, 2D canvas and 3D with three.js, with touch, keyboard, sound, saving and a test robot. For AIs that can only write a file or show a page, and for games that should open from a link. Part of the game-maker skill.
---

# Games in one HTML file

Part of the skill `game-maker`. Use this when you cannot run Godot, or when the user wants a link. Both files were run in a Chromium engine here, and their robots played them; no real phone was used.

## How to work with it

1. Copy the file that fits: `game2d.html` for everything flat, `game3d.html` for everything with depth.
2. **Keep the frame** (screen, input, sound, loop). Change only the part marked "the game".
3. Write the whole file again each time. Never give the user pieces to put together.
4. Test with `game2d.html?robot`: the robot plays through the same input as a person. Without a browser read your code twice for missing brackets and names that do not exist, and say that it was not run.

The method of the skill `game-maker` (sheet, verb, push back, versions) is the same. For ideas of rules look into the Godot games of this skill: their `step()` functions are short and easy to carry over to JavaScript, for example `match3.gd`, `board.gd`, `tower.gd`, `cards.gd`.

## Rules for the web

- Sound starts only after the first touch. The frame does that.
- Always the same step of 1/60 second, whatever the screen shows. Phones have 60, 90 or 120 pictures a second; without this the game runs twice as fast on some of them.
- `touch-action:none` and `user-select:none`, or the page scrolls and selects text while playing.
- Saving with `localStorage` can be forbidden inside a preview. The frame catches that; the game must go on without it.
- Limit the sharpness (`Math.min(devicePixelRatio, 1.5)` in 3D). Full sharpness makes weak phones four times slower.
- 3D: few draws. Up to 300 separate boxes are fine; more than that needs `THREE.InstancedMesh`.
- `game3d.html` loads three.js (release 128) from a public address; it was tested here with a local copy of the same release. If the preview has no internet, paste the library into the file.
- Everything in one file: draw with shapes, make sounds with `beep()`. If pictures are needed, put them in as `data:` addresses.
- An app from it: a small Android project with a WebView, or the "Add to home screen" function of the browser.

#### file: web/game2d.html
```html
<!DOCTYPE html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no"><title>Star Keeper</title>
<style>html,body{margin:0;height:100%;background:#0b1020;overflow:hidden;touch-action:none;user-select:none;-webkit-user-select:none}canvas{display:block;width:100vw;height:100vh}</style></head><body><canvas id="c"></canvas>
<script>
// ---------- 1. the frame of every small game: screen, input, sound, loop. Keep it as it is ----------
const cv=document.getElementById('c'),c=cv.getContext('2d');let W=0,H=0;
function fit(){const d=Math.min(devicePixelRatio||1,2);H=720;W=Math.round(720*innerWidth/innerHeight);cv.width=innerWidth*d;cv.height=innerHeight*d;c.setTransform(cv.height/720,0,0,cv.height/720,0,0)}addEventListener('resize',fit);fit();
const pad={x:0,y:0,taps:[],hit:{},held:{}},fingers={},keys={};              // a thumb, the mouse, the keys and the robot all write here
const at=e=>({x:e.clientX*H/innerHeight,y:e.clientY*H/innerHeight});
const BUTTONS=[{k:'act',t:'Dash',x:()=>W-110,y:()=>H-110,r:62}];
addEventListener('pointerdown',e=>{sound();const p=at(e),b=BUTTONS.find(b=>Math.hypot(p.x-b.x(),p.y-b.y())<b.r*1.2);if(b){fingers[e.pointerId]={b};pad.held[b.k]=pad.hit[b.k]=true}else{fingers[e.pointerId]={s:p,p,t:Date.now(),stick:p.x<W*.5}}});
addEventListener('pointermove',e=>{const f=fingers[e.pointerId];if(!f||f.b)return;f.p=at(e);if(f.stick){const dx=(f.p.x-f.s.x)/80,dy=(f.p.y-f.s.y)/80,l=Math.max(1,Math.hypot(dx,dy));pad.x=dx/l;pad.y=dy/l}});
const lift=e=>{const f=fingers[e.pointerId];if(!f)return;delete fingers[e.pointerId];if(f.b)pad.held[f.b.k]=false;else{if(f.stick)pad.x=pad.y=0;if(Math.hypot(f.p.x-f.s.x,f.p.y-f.s.y)<24&&Date.now()-f.t<450)pad.taps.push(f.p)}};addEventListener('pointerup',lift);addEventListener('pointercancel',lift);
const key=(e,on)=>{keys[e.code]=on;pad.x=(keys.KeyD||keys.ArrowRight?1:0)-(keys.KeyA||keys.ArrowLeft?1:0);pad.y=(keys.KeyS||keys.ArrowDown?1:0)-(keys.KeyW||keys.ArrowUp?1:0);if(e.code=='Space'){if(on&&!e.repeat)pad.hit.act=true;pad.held.act=on}};addEventListener('keydown',e=>key(e,true));addEventListener('keyup',e=>key(e,false));
let ac=null;const sound=()=>{try{ac=ac||new AudioContext();ac.resume()}catch(e){}};                                                   // browsers allow sound only after the first touch
function beep(f0,f1,t=.15,type='square',v=.12){if(!ac)return;const o=ac.createOscillator(),g=ac.createGain(),n=ac.currentTime;o.type=type;o.frequency.setValueAtTime(f0,n);o.frequency.exponentialRampToValueAtTime(Math.max(20,f1),n+t);g.gain.setValueAtTime(v,n);g.gain.exponentialRampToValueAtTime(.001,n+t);o.connect(g).connect(ac.destination);o.start();o.stop(n+t)}
const store=(k,v)=>{try{if(v===undefined)return JSON.parse(localStorage.getItem(k));localStorage.setItem(k,JSON.stringify(v))}catch(e){return null}};       // a page inside another page may not be allowed to save
let bits=[],shake=0;const burst=(x,y,k,n=12)=>{for(let i=0;i<n;i++){const a=Math.random()*6.28,s=60+Math.random()*200;bits.push({x,y,vx:Math.cos(a)*s,vy:Math.sin(a)*s,t:.5,k})}};
const text=(s,x,y,z=26,k='#fff',al='center')=>{c.font='600 '+z+'px system-ui,sans-serif';c.textAlign=al;c.lineWidth=z/5;c.strokeStyle='rgba(0,0,0,.55)';c.strokeText(s,x,y);c.fillStyle=k;c.fillText(s,x,y)};const ball=(x,y,r,k)=>{c.fillStyle=k;c.beginPath();c.arc(x,y,r,0,7);c.fill()};
// ---------- 2. the game: only this part changes ----------
const NAME='Star Keeper',HELP='Collect 20 stars. Dash through the shadows to survive.';
let me,stars,foes,score,time,state='menu',best=store(NAME)||0,dash,cool;
function begin(){me={x:W/2,y:H/2};stars=[];foes=[];score=0;time=0;dash=0;cool=0;state='play'}
function step(dt){time+=dt;dash-=dt;cool-=dt;if(pad.hit.act&&cool<=0&&(pad.x||pad.y)){dash=.22;cool=1;beep(300,900)}
  const v=dash>0?900:270;me.x=Math.min(W-20,Math.max(20,me.x+pad.x*v*dt));me.y=Math.min(H-20,Math.max(20,me.y+pad.y*v*dt));
  if(stars.length<3)stars.push({x:60+Math.random()*(W-120),y:60+Math.random()*(H-120)});
  if(foes.length<2+score/4){const a=Math.random()*6.28;foes.push({x:me.x+Math.cos(a)*W*.7,y:me.y+Math.sin(a)*W*.7,v:80+Math.random()*50+score*3})}
  for(const f of foes){const a=Math.atan2(me.y-f.y,me.x-f.x);f.x+=Math.cos(a)*f.v*dt;f.y+=Math.sin(a)*f.v*dt;for(const o of foes)if(o!==f){const d=Math.hypot(f.x-o.x,f.y-o.y);if(d<44&&d>0){f.x+=(f.x-o.x)/d;f.y+=(f.y-o.y)/d}}if(dash<=0&&Math.hypot(f.x-me.x,f.y-me.y)<34){shake=16;burst(me.x,me.y,'#ff6a5a',30);beep(200,40,.6,'sawtooth',.2);over(false);return}}
  stars=stars.filter(s=>{if(Math.hypot(s.x-me.x,s.y-me.y)>34)return true;score++;burst(s.x,s.y,'#ffd86b');beep(700,1400);return false});if(score>=20)over(true)}
function over(win){state=win?'won':'lost';if(score>best){best=score;store(NAME,best)}}
function robot(){const s=stars.reduce((a,b)=>!a||Math.hypot(b.x-me.x,b.y-me.y)<Math.hypot(a.x-me.x,a.y-me.y)?b:a,null);let x=s?Math.sign(s.x-me.x)*Math.min(1,Math.abs(s.x-me.x)/60):0,y=s?Math.sign(s.y-me.y)*Math.min(1,Math.abs(s.y-me.y)/60):0;for(const f of foes){const d=Math.hypot(me.x-f.x,me.y-f.y);if(d<190){x+=(me.x-f.x)/d*(230-d)/70;y+=(me.y-f.y)/d*(230-d)/70;if(d<75)pad.hit.act=true}}const l=Math.max(1,Math.hypot(x,y));pad.x=x/l;pad.y=y/l}      // the test: it plays with the pad like a person
function draw(){c.fillStyle='#0b1020';c.fillRect(0,0,W,H);for(let i=0;i<70;i++)ball((i*197)%W,(i*113)%H,1.5,'rgba(255,255,255,.35)');if(!me)return;
  for(const s of stars){c.save();c.translate(s.x,s.y);c.rotate(time);c.fillStyle='#ffd86b';c.beginPath();for(let i=0;i<10;i++){const r=i%2?8:18,a=i*Math.PI/5;c.lineTo(Math.cos(a)*r,Math.sin(a)*r)}c.fill();c.restore()}
  for(const f of foes){ball(f.x,f.y,20+Math.sin(time*8+f.v)*2,'#3a2f55');ball(f.x-6,f.y-3,4,'#ff5a7a');ball(f.x+6,f.y-3,4,'#ff5a7a')}
  if(state!='lost'){ball(me.x,me.y,dash>0?14:18,dash>0?'#bff':'#7fd4ff');ball(me.x+pad.x*6,me.y+pad.y*6-2,7,'#fff')}text('Stars '+score+' / 20',24,44,26,'#fff','left')}
// ---------- 3. loop and pages ----------
let last=0,rest=0;const robotOn=location.search.includes('robot');
function tick(dt){if(state=='play'){if(robotOn)robot();step(dt)}else if(pad.taps.length||pad.hit.act||robotOn&&state=='menu')begin();pad.taps=[];pad.hit={};for(const b of bits){b.x+=b.vx*dt;b.y+=b.vy*dt;b.t-=dt}bits=bits.filter(b=>b.t>0);shake=Math.max(0,shake-40*dt)}
function frame(t){rest+=Math.min(.1,(t-last)/1000||0);last=t;while(rest>=1/60){tick(1/60);rest-=1/60}                       // always the same step, also on a 120 Hz screen
  c.save();c.translate((Math.random()-.5)*shake,(Math.random()-.5)*shake);draw();for(const b of bits){c.globalAlpha=b.t*2;c.fillStyle=b.k;c.fillRect(b.x-3,b.y-3,6,6)}c.globalAlpha=1;c.restore();
  if(state=='play'){for(const b of BUTTONS){c.globalAlpha=.5;ball(b.x(),b.y(),b.r,pad.held[b.k]?'#667':'#334');c.globalAlpha=1;text(b.t,b.x(),b.y()+8,22)}const f=Object.values(fingers).find(f=>f.stick);if(f){c.globalAlpha=.25;ball(f.s.x,f.s.y,80,'#fff');ball(f.s.x+pad.x*80,f.s.y+pad.y*80,34,'#fff');c.globalAlpha=1}}
  else{c.fillStyle='rgba(5,8,20,.72)';c.fillRect(0,0,W,H);text(state=='menu'?NAME:state=='won'?'Victory':'Game Over',W/2,H/2-60,60,'#ffd86b');text(state=='menu'?HELP:'Stars '+score+'     Best '+best,W/2,H/2+4,26);text('Tap to Play',W/2,H/2+80,30)}requestAnimationFrame(frame)}
document.addEventListener('visibilitychange',()=>{last=performance.now()});requestAnimationFrame(frame);
</script></body></html>
```

#### file: web/game3d.html
```html
<!DOCTYPE html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no"><title>Drone Alley</title>
<style>html,body{margin:0;height:100%;background:#9fc4dd;overflow:hidden;touch-action:none;user-select:none;-webkit-user-select:none;font-family:system-ui,sans-serif;color:#fff}canvas{display:block}#h{position:fixed;left:16px;top:12px;font-weight:600;text-shadow:0 1px 4px #000}#x{position:fixed;left:50%;top:50%;width:8px;height:8px;margin:-4px;border:2px solid #fff;border-radius:50%}.b{position:fixed;width:104px;height:104px;border-radius:50%;right:28px;bottom:32px;background:#0006;border:2px solid #fffa;display:flex;align-items:center;justify-content:center;font-weight:600}#j{position:fixed;width:140px;height:140px;margin:-70px;border-radius:50%;background:#fff2;display:none}#p{position:fixed;inset:0;background:#0009;display:flex;flex-direction:column;align-items:center;justify-content:center;text-align:center;padding:20px}#p h1{margin:0;font-size:42px}</style>
<script src="https://cdnjs.cloudflare.com/ajax/libs/three.js/r128/three.min.js"></script></head><body><div id="h"></div><div id="x"></div><div id="j"></div><div class="b" id="f">Fire</div><div id="p"><h1>Drone Alley</h1><p>Destroy 15 drones. Move with your left thumb, aim with your right.</p><b>Tap to Play</b></div>
<script>
// a first person shooter in one file. Keep parts 1 and 2, change part 3
const $=i=>document.getElementById(i);
// ---------- 1. picture ----------
const R=new THREE.WebGLRenderer({antialias:false,powerPreference:'high-performance'});R.setPixelRatio(Math.min(devicePixelRatio||1,1.5));R.shadowMap.enabled=true;document.body.prepend(R.domElement);
const S=new THREE.Scene(),cam=new THREE.PerspectiveCamera(72,1,.05,200);S.background=new THREE.Color(0x9fc4dd);S.fog=new THREE.Fog(0x9fc4dd,25,90);cam.rotation.order='YXZ';S.add(cam);S.add(new THREE.HemisphereLight(0xcfe4ff,0x6b6048,.75));
const sun=new THREE.DirectionalLight(0xfff0d8,.9);sun.position.set(18,30,10);sun.castShadow=true;sun.shadow.mapSize.set(1024,1024);sun.shadow.bias=-.002;sun.shadow.normalBias=.04;Object.assign(sun.shadow.camera,{left:-32,right:32,top:32,bottom:-32,far:80});S.add(sun);
function fit(){R.setSize(innerWidth,innerHeight);cam.aspect=innerWidth/innerHeight;cam.updateProjectionMatrix()}addEventListener('resize',fit);fit();
const box=(w,h,d,k,x=0,y=0,z=0,on=S)=>{const m=new THREE.Mesh(new THREE.BoxGeometry(w,h,d),new THREE.MeshLambertMaterial({color:k}));m.position.set(x,y,z);m.castShadow=m.receiveShadow=true;on.add(m);return m};
// ---------- 2. input and sound ----------
const pad={x:0,y:0,lx:0,ly:0,fire:false},F={},K={};let start=false;
addEventListener('pointerdown',e=>{try{ac=ac||new AudioContext();ac.resume()}catch(_){}start=true;const b=$('f').getBoundingClientRect(),d=Math.hypot(e.clientX-b.x-52,e.clientY-b.y-52);F[e.pointerId]={x:e.clientX,y:e.clientY,sx:e.clientX,sy:e.clientY,k:d<70?'fire':e.clientX<innerWidth*.45?'walk':'look'};if(d<70)pad.fire=true;else if(e.clientX<innerWidth*.45){$('j').style.cssText='display:block;left:'+e.clientX+'px;top:'+e.clientY+'px'}});
addEventListener('pointermove',e=>{const f=F[e.pointerId];if(!f)return;if(f.k=='walk'){const x=(e.clientX-f.sx)/60,y=(e.clientY-f.sy)/60,l=Math.max(1,Math.hypot(x,y));pad.x=x/l;pad.y=y/l}else{pad.lx+=e.clientX-f.x;pad.ly+=e.clientY-f.y}f.x=e.clientX;f.y=e.clientY});
const lift=e=>{const f=F[e.pointerId];delete F[e.pointerId];if(!f)return;if(f.k=='walk'){pad.x=pad.y=0;$('j').style.display='none'}if(f.k=='fire')pad.fire=false};addEventListener('pointerup',lift);addEventListener('pointercancel',lift);
const key=(e,on)=>{K[e.code]=on;pad.x=(K.KeyD?1:0)-(K.KeyA?1:0);pad.y=(K.KeyS?1:0)-(K.KeyW?1:0);if(e.code=='Space'){pad.fire=on;start=on||start}};addEventListener('keydown',e=>key(e,true));addEventListener('keyup',e=>key(e,false));
let ac=null;function beep(a,b,t=.12,type='square',v=.1){if(!ac)return;const o=ac.createOscillator(),g=ac.createGain(),n=ac.currentTime;o.type=type;o.frequency.setValueAtTime(a,n);o.frequency.exponentialRampToValueAtTime(Math.max(20,b),n+t);g.gain.setValueAtTime(v,n);g.gain.exponentialRampToValueAtTime(.001,n+t);o.connect(g).connect(ac.destination);o.start();o.stop(n+t)}
// ---------- 3. the game ----------
const A=26,walls=[];box(A*2,1,A*2,0x7d8f5a,0,-.5,0);const solid=(w,h,d,k,x,z)=>{box(w,h,d,k,x,h/2,z);walls.push({x0:x-w/2,x1:x+w/2,z0:z-d/2,z1:z+d/2,h})};
for(const [x,z,w,d] of [[0,-A,A*2,1],[0,A,A*2,1],[-A,0,1,A*2],[A,0,1,A*2]])solid(w,4,d,0x8a7a66,x,z);for(const [x,z,w,h,d] of [[-10,-8,5,3,3],[9,-10,3,2,6],[-14,10,4,2.5,4],[12,9,6,3,3],[0,14,3,1.2,3],[2,-18,6,2,2]])solid(w,h,d,0xb09070,x,z);
const gun=new THREE.Group();cam.add(gun);gun.position.set(.22,-.2,-.45);box(.05,.09,.42,0x222428,0,0,0,gun);box(.05,.14,.06,0x3a2a1c,0,-.1,.14,gun);const flash=new THREE.PointLight(0xffd890,0,9);gun.add(flash);
const me={x:0,z:4,yaw:0,pit:0},foes=[],bits=[];let hp,score,cool,next,state='menu',time=0;
const drone=()=>{const g=new THREE.Group();box(.7,.3,.7,0x44505c,0,0,0,g);box(.25,.16,.1,0xff4433,0,0,.36,g);for(const x of[-.5,.5])for(const z of[-.5,.5])box(.35,.04,.35,0x1c2024,x,.16,z,g);S.add(g);return g};
const push=(x,z,r)=>{for(const w of walls){const cx=Math.max(w.x0,Math.min(x,w.x1)),cz=Math.max(w.z0,Math.min(z,w.z1)),dx=x-cx,dz=z-cz,d=Math.hypot(dx,dz);if(d<r&&d>0){x=cx+dx/d*r;z=cz+dz/d*r}}return[x,z]};
const free=(ax,az,bx,bz)=>{const n=Math.ceil(Math.hypot(bx-ax,bz-az)*2);for(let i=1;i<n;i++){const x=ax+(bx-ax)*i/n,z=az+(bz-az)*i/n;if(walls.some(w=>w.h>1.5&&x>w.x0&&x<w.x1&&z>w.z0&&z<w.z1))return false}return true};
function begin(){for(const f of foes)S.remove(f.g);foes.length=0;hp=100;score=0;cool=0;next=1;me.x=0;me.z=4;me.yaw=me.pit=0;state='play';$('p').style.display='none'}
function over(win){state=win?'won':'lost';$('p').style.display='flex';$('p').innerHTML='<h1>'+(win?'Victory':'Game Over')+'</h1><p>Drones '+score+' / 15</p><b>Tap to Play Again</b>';start=false;wait=.8}let wait=0;
const burst=(p,k,n=14)=>{for(let i=0;i<n;i++){const m=box(.1,.1,.1,k,p.x,p.y,p.z);m.castShadow=false;bits.push({m,v:new THREE.Vector3(Math.random()-.5,Math.random(),Math.random()-.5).multiplyScalar(7),t:.6})}};
function step(dt){time+=dt;me.yaw-=pad.lx*.005;me.pit=Math.max(-1.3,Math.min(1.3,me.pit-pad.ly*.005));pad.lx=pad.ly=0;const s=Math.sin(me.yaw),q=Math.cos(me.yaw);[me.x,me.z]=push(me.x+(pad.x*q+pad.y*s)*5*dt,me.z+(pad.y*q-pad.x*s)*5*dt,.4);
  const mv=Math.hypot(pad.x,pad.y);cam.position.set(me.x,1.65+Math.abs(Math.sin(time*8))*.04*mv,me.z);cam.rotation.set(me.pit,me.yaw,0);cam.updateMatrixWorld();cool-=dt;gun.position.z=-.45+Math.max(0,cool)*.4;flash.intensity=cool>.14?2:0;
  if(pad.fire&&cool<=0){cool=.2;beep(500,70,.13,'sawtooth',.16);const d=cam.getWorldDirection(new THREE.Vector3());let hit=null,bd=60;for(const f of foes){const v=f.g.position.clone().sub(cam.position),t=v.dot(d);if(t>0&&t<bd&&v.lengthSq()-t*t<.45&&free(me.x,me.z,f.g.position.x,f.g.position.z)){bd=t;hit=f}}if(hit){hit.hp--;hit.stun=.25;burst(hit.g.position,0xffc860,5);if(hit.hp<=0){S.remove(hit.g);foes.splice(foes.indexOf(hit),1);score++;burst(hit.g.position,0xff5533,24);beep(160,30,.4,'sawtooth',.2)}}}
  next-=dt;if(next<=0&&foes.length<5){next=1.6;let x,z;do{x=(Math.random()-.5)*46;z=(Math.random()-.5)*46}while(Math.hypot(x-me.x,z-me.z)<14);const g=drone();g.position.set(x,6,z);foes.push({g,hp:3,stun:0,t:2+Math.random()*2,p:Math.random()*9})}
  for(const f of foes){f.stun-=dt;f.t-=dt;const p=f.g.position,dx=me.x-p.x,dz=me.z-p.z,d=Math.hypot(dx,dz),v=f.stun>0?-2:d>7?3.2:0;const o=Math.sin(time+f.p)*1.5;[p.x,p.z]=push(p.x+(dx/d*v-dz/d*o)*dt,p.z+(dz/d*v+dx/d*o)*dt,.6);p.y+=(1.9+Math.sin(time*2+f.p)*.35-p.y)*dt*2;f.g.rotation.y=Math.atan2(dx,dz);if(f.t<=0){f.t=1.8+Math.random();if(d<22&&free(p.x,p.z,me.x,me.z)){beep(900,300,.18,'square',.06);if(Math.random()<.55-mv*.25){hp-=9;beep(180,60,.2)}burst(p,0xff3322,4)}}}
  if(hp<=0)over(false);else if(score>=15)over(true);$('h').textContent='Health '+Math.max(0,hp)+'    Drones '+score+' / 15'}
function robot(){const f=foes.filter(f=>free(me.x,me.z,f.g.position.x,f.g.position.z)).sort((a,b)=>a.g.position.distanceTo(cam.position)-b.g.position.distanceTo(cam.position))[0];pad.x=Math.sin(time*1.5);pad.y=0;pad.fire=false;if(!f){pad.lx=6;pad.y=-.5;return}const v=f.g.position.clone().sub(cam.position);let a=Math.atan2(-v.x,-v.z)-me.yaw;a=Math.atan2(Math.sin(a),Math.cos(a));const b=Math.atan2(v.y,Math.hypot(v.x,v.z))-me.pit;pad.lx=-Math.max(-.12,Math.min(.12,a))/.005;pad.ly=-Math.max(-.1,Math.min(.1,b))/.005;pad.fire=Math.abs(a)<.05&&Math.abs(b)<.06}
// ---------- 4. loop ----------
let last=0,rest=0;const robotOn=location.search.includes('robot');
function frame(t){rest+=Math.min(.1,(t-last)/1000||0);last=t;while(rest>=1/60){rest-=1/60;wait-=1/60;if(state=='play'){if(robotOn)robot();step(1/60)}else if(wait<=0&&(start||robotOn&&state=='menu')){start=false;begin()}for(const b of bits){b.v.y-=.25;b.m.position.addScaledVector(b.v,1/60);b.t-=1/60;if(b.t<=0){S.remove(b.m);b.m.geometry.dispose();b.m.material.dispose()}}for(let i=bits.length-1;i>=0;i--)if(bits[i].t<=0)bits.splice(i,1)}R.render(S,cam);requestAnimationFrame(frame)}requestAnimationFrame(frame);
</script></body></html>
```
