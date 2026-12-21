import { blitCachedSprite } from "./cache.js";
import { clamp, dampedSpring, packRgba, rotZXY } from "./math.js";
import { applyOutlines, drawProjectedShadow, drawVolumeInverse, makeLight } from "./raster.js";
import { createStage } from "./stage.js";
export function createCamera({ x = 0, y = 0, squash = 0.68, lift = 1.0, followFreq = 3.2, followZeta = 0.92, bounds = null, } = {}) {
    const elev = Math.asin(clamp(squash, 0.2, 1.0));
    const sinE = Math.sin(elev);
    const cosE = Math.cos(elev);
    const cam = {
        x, y, vx: 0, vy: 0, squash, lift, sinE, cosE, bounds,
        quantizedOrigin(aw, ah, scale) {
            const sy = cam.y * cam.squash;
            const ix = Math.floor(cam.x);
            const iy = Math.floor(sy);
            return {
                originX: Math.floor(aw * 0.5) - ix,
                originY: Math.floor(ah * 0.5) - iy,
                offsetX: -(cam.x - ix) * scale,
                offsetY: -(sy - iy) * scale,
            };
        },
        project(wx, wy, wz, aw, ah) {
            return {
                x: aw * 0.5 + (wx - cam.x),
                y: ah * 0.5 + (wy - cam.y) * cam.squash - wz * cam.lift,
                depth: wy * cam.cosE + wz * cam.sinE,
            };
        },
        unproject(sx, sy, wz, aw, ah) {
            const wx = sx - aw * 0.5 + cam.x;
            const wy = (sy - ah * 0.5 + wz * cam.lift) / cam.squash + cam.y;
            return [wx, wy];
        },
        depthOf(wy, wz) {
            return wy * cam.cosE + wz * cam.sinE;
        },
        follow(targetX, targetY, dt) {
            [cam.x, cam.vx] = dampedSpring(cam.x, cam.vx, targetX, dt, followFreq, followZeta);
            [cam.y, cam.vy] = dampedSpring(cam.y, cam.vy, targetY, dt, followFreq, followZeta);
            if (cam.bounds) {
                cam.x = clamp(cam.x, cam.bounds.minX, cam.bounds.maxX);
                cam.y = clamp(cam.y, cam.bounds.minY, cam.bounds.maxY);
            }
        },
        snap(targetX, targetY) {
            cam.x = cam.bounds ? clamp(targetX, cam.bounds.minX, cam.bounds.maxX) : targetX;
            cam.y = cam.bounds ? clamp(targetY, cam.bounds.minY, cam.bounds.maxY) : targetY;
            cam.vx = 0;
            cam.vy = 0;
        },
    };
    return cam;
}
export function createScene(aw, ah, opts = {}) {
    const squash = opts.squash ?? 0.68;
    const lift = opts.lift ?? 1.0;
    let stage = createStage(aw, ah);
    const camera = createCamera({ squash, lift });
    const light = opts.light ?? makeLight([-0.52, -0.40, 0.75], squash);
    const entities = new Map();
    const byPickId = new Map();
    let nextPickId = 1;
    const allocPickId = () => {
        for (let tries = 0; tries < 511; tries++) {
            const candidate = nextPickId;
            nextPickId = nextPickId >= 511 ? 1 : nextPickId + 1;
            if (!byPickId.has(candidate))
                return candidate;
        }
        return 1;
    };
    const scene = {
        get stage() { return stage; },
        set stage(s) { stage = s; },
        camera,
        light,
        background: opts.background ?? packRgba(244, 242, 236),
        outline: opts.outline ?? true,
        outlineOpts: opts.outlineOpts,
        shadows: opts.shadows ?? true,
        planeHysteresis: opts.planeHysteresis ?? 0,
        add(input) {
            if (entities.has(input.id)) {
                scene.remove(input.id);
            }
            const pickId = allocPickId();
            const defaultR = input.volume ? Math.max(input.volume.w, input.volume.l) * 0.5 : 8;
            const entity = {
                id: input.id,
                pickId,
                volume: input.volume,
                cache: input.cache,
                x: input.x ?? 0,
                y: input.y ?? 0,
                z: input.z ?? 0,
                yaw: input.yaw ?? 0,
                pitch: input.pitch ?? 0,
                roll: input.roll ?? 0,
                radius: input.radius ?? defaultR,
                shadow: input.shadow ?? true,
                visible: input.visible ?? true,
                swayX: input.swayX ?? 0,
                swayY: input.swayY ?? 0,
                sliceSpread: input.sliceSpread ?? 1,
                data: input.data ? { ...input.data } : {},
            };
            entities.set(entity.id, entity);
            byPickId.set(pickId, entity);
            return entity;
        },
        remove(id) {
            const e = entities.get(id);
            if (!e)
                return false;
            entities.delete(id);
            byPickId.delete(e.pickId);
            return true;
        },
        get(id) { return entities.get(id); },
        list() { return Array.from(entities.values()); },
        clear() {
            entities.clear();
            byPickId.clear();
            nextPickId = 1;
        },
        pick(artX, artY) {
            const hit = stage.pick(artX, artY);
            if (!hit)
                return null;
            return byPickId.get(hit.partId) ?? null;
        },
        render({ scale = 1, onBeforeEntities, onAfterOutlines } = {}) {
            const q = camera.quantizedOrigin(stage.aw, stage.ah, scale);
            stage.clear(scene.background);
            if (onBeforeEntities)
                onBeforeEntities(stage, q.originX, q.originY);
            const shadowList = [];
            const liveList = [];
            const cachedList = [];
            for (const e of entities.values()) {
                if (!e.visible)
                    continue;
                if (e.cache && Math.abs(e.pitch) < 1e-4 && Math.abs(e.roll) < 1e-4 && e.sliceSpread <= 1.01 && Math.abs(e.swayX) < 0.02 && Math.abs(e.swayY) < 0.02) {
                    cachedList.push(e);
                    continue;
                }
                if (!e.volume)
                    continue;
                const M = rotZXY(e.yaw, e.pitch, e.roll);
                const [px, py, pz] = e.volume.pivot;
                const bx = e.x - (M[0] * px + M[1] * py + M[2] * pz);
                const by = e.y - (M[3] * px + M[4] * py + M[5] * pz);
                const bz = e.z - (M[6] * px + M[7] * py + M[8] * pz);
                liveList.push({ entity: e, vol: e.volume, M, bx, by, bz });
                if (scene.shadows && e.shadow) {
                    shadowList.push({ vol: e.volume, M, bx, by, bz, swayX: e.swayX, swayY: e.swayY, sliceSpread: e.sliceSpread });
                }
            }
            if (shadowList.length > 0) {
                drawProjectedShadow(stage, shadowList, { originX: q.originX, originY: q.originY, squash: camera.squash });
            }
            const drawCtx = {
                originX: q.originX,
                originY: q.originY,
                squash: camera.squash,
                lift: camera.lift,
                light: scene.light,
                planeHysteresis: scene.planeHysteresis,
            };
            for (const item of liveList) {
                drawVolumeInverse(stage, item.vol, {
                    M: item.M, bx: item.bx, by: item.by, bz: item.bz,
                    partId: item.entity.pickId,
                    swayX: item.entity.swayX,
                    swayY: item.entity.swayY,
                    sliceSpread: item.entity.sliceSpread,
                }, drawCtx);
            }
            if (scene.outline)
                applyOutlines(stage, scene.outlineOpts);
            if (cachedList.length > 0) {
                cachedList.sort((a, b) => camera.depthOf(a.y, a.z) - camera.depthOf(b.y, b.z));
                const hasLive = liveList.length > 0;
                for (const e of cachedList) {
                    if (!e.cache)
                        continue;
                    const sp = e.cache.get(e.yaw);
                    const sx = q.originX + e.x;
                    const sy = q.originY + e.y * camera.squash - e.z * camera.lift;
                    blitCachedSprite(stage, sp, sx, sy, camera.depthOf(e.y, e.z), { ignoreZ: !hasLive });
                }
            }
            if (onAfterOutlines)
                onAfterOutlines(stage, q.originX, q.originY);
            return q;
        },
        resize(newAw, newAh) {
            if (newAw === stage.aw && newAh === stage.ah)
                return;
            stage = createStage(newAw, newAh);
        },
    };
    return scene;
}
/**
 * Push overlapping orthographic bodies apart in 2D screen space (prevents actors at different
 * heights from appearing to pass through each other).
 */
export function resolveOverlaps2D(bodies, { squash = 0.68, iterations = 2, padding = 0 } = {}) {
    let contacts = 0;
    for (let it = 0; it < iterations; it++) {
        for (let i = 0; i < bodies.length; i++) {
            const a = bodies[i];
            for (let j = i + 1; j < bodies.length; j++) {
                const b = bodies[j];
                if (a.fixed && b.fixed)
                    continue;
                const dx = b.x - a.x;
                const dy = (b.y - a.y) * squash;
                const minD = a.radius + b.radius + padding;
                const d2 = dx * dx + dy * dy;
                if (d2 >= minD * minD)
                    continue;
                contacts++;
                const d = Math.sqrt(d2) || 1e-4;
                const push = (minD - d) / d;
                const px = dx * push;
                const py = (dy * push) / squash;
                if (a.fixed) {
                    b.x += px;
                    b.y += py;
                }
                else if (b.fixed) {
                    a.x -= px;
                    a.y -= py;
                }
                else {
                    a.x -= px * 0.5;
                    a.y -= py * 0.5;
                    b.x += px * 0.5;
                    b.y += py * 0.5;
                }
            }
        }
    }
    return contacts;
}
/**
 * Fixed-timestep game loop (`requestAnimationFrame`) with accumulator clamping so tab switches
 * never produce giant physics jumps.
 */
export function createLoop(onTick, onRender, { fixedDt = 1 / 60, maxFrameDt = 0.1 } = {}) {
    let rafId = 0;
    let running = false;
    let lastMs = 0;
    let accum = 0;
    let elapsed = 0;
    const advance = (frameDt) => {
        accum += clamp(frameDt, 0, maxFrameDt);
        while (accum >= fixedDt - 1e-9) {
            elapsed += fixedDt;
            onTick(fixedDt, elapsed);
            accum -= fixedDt;
        }
        onRender(clamp(accum / fixedDt, 0, 1), elapsed);
    };
    const frame = (nowMs) => {
        if (!running)
            return;
        const dt = lastMs === 0 ? fixedDt : (nowMs - lastMs) / 1000;
        lastMs = nowMs;
        advance(dt);
        rafId = globalThis.requestAnimationFrame(frame);
    };
    return {
        get running() { return running; },
        start() {
            if (running || typeof globalThis.requestAnimationFrame !== "function")
                return;
            running = true;
            lastMs = 0;
            rafId = globalThis.requestAnimationFrame(frame);
        },
        stop() {
            if (!running)
                return;
            running = false;
            if (typeof globalThis.cancelAnimationFrame === "function") {
                globalThis.cancelAnimationFrame(rafId);
            }
            rafId = 0;
        },
        step(dt) {
            advance(dt);
        },
    };
}
