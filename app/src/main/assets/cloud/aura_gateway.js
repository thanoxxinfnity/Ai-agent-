#!/usr/bin/env node
// Aura Cloud Gateway: runs the whole agent loop for a chat message on this server, so the phone can close the app or lose its
// network and still get the finished answer later.
//
//   POST   /api/tasks        {messages, provider:{baseUrl, apiKey, model, headers}, system?, searchUrl?, mcpUrl?, autoContinue?, maxContinues?}
//                           -> {ok:true, taskId}
//   GET    /api/tasks/:id    -> {ok:true, task:{id, status: running|completed|failed, result, answer, thinking, artifacts, error, steps, ...}}
//   DELETE /api/tasks/:id    -> {ok:true}   (the phone calls this once the result is saved)
//   GET    /api/health       -> {ok:true, version, tasks}
//
// No dependencies (Node 18+). Tasks are kept as small JSON files in AURA_GATEWAY_DIR (default ~/aura-gateway-tasks) without the API
// key, and finished ones are deleted after 24 hours. Set AURA_GATEWAY_TOKEN to require "Authorization: Bearer <token>".
'use strict';
const http = require('http');
const fs = require('fs');
const os = require('os');
const path = require('path');
const crypto = require('crypto');
const { spawn } = require('child_process');

const VERSION = '4';
const PORT = parseInt(process.env.AURA_GATEWAY_PORT || '8790', 10);
const HOST = process.env.AURA_GATEWAY_HOST || '127.0.0.1';
const TOKEN = process.env.AURA_GATEWAY_TOKEN || '';
const DIR = process.env.AURA_GATEWAY_DIR || path.join(os.homedir(), 'aura-gateway-tasks');
const TTL_MS = (parseFloat(process.env.AURA_GATEWAY_TTL_HOURS || '24') || 24) * 3600 * 1000;
const MAX_STEPS = 16;          // model turns per task (tool rounds and continuations together)
const MAX_CONTINUES_CAP = 4;   // automatic "continue" after an answer cut off by the length limit
const MAX_BODY = 8 * 1024 * 1024;
const CALL_TIMEOUT_MS = 10 * 60 * 1000;
const WORK = process.env.AURA_WORK_DIR || path.join(os.homedir(), 'aura-work');
const curlHosts = new Set();   // providers whose Cloudflare refuses Node's own HTTP client (403 error code 1010): asked through curl
const UA = 'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36 Aura';

fs.mkdirSync(DIR, { recursive: true, mode: 0o700 });

const tasks = new Map();   // id -> task (with the provider key only in memory, never on disk)

function save(t) {
  const { provider, messages, system, cancelled, ...rest } = t;
  const file = path.join(DIR, t.id + '.json');
  fs.writeFile(file + '.tmp', JSON.stringify(rest), { mode: 0o600 }, (e) => { if (!e) fs.rename(file + '.tmp', file, () => {}); });
}

function publicView(t) {
  const { provider, messages, system, cancelled, ...rest } = t;
  return rest;
}

function load() {
  for (const f of fs.readdirSync(DIR)) {
    if (!f.endsWith('.json')) continue;
    try {
      const t = JSON.parse(fs.readFileSync(path.join(DIR, f), 'utf8'));
      // a task that was still running when the server stopped cannot go on: its key was never written to disk
      if (t.status === 'running') { t.status = 'failed'; t.error = 'The gateway restarted while this task was running. Send the message again.'; t.finishedAt = Date.now(); save(t); }
      tasks.set(t.id, t);
    } catch (_) { /* a half-written file is ignored */ }
  }
}

function cleanup() {
  const now = Date.now();
  for (const [id, t] of tasks) {
    const age = now - (t.finishedAt || t.createdAt || now);
    if ((t.status !== 'running' && age > TTL_MS) || (t.status === 'running' && now - t.createdAt > TTL_MS)) {
      tasks.delete(id);
      fs.unlink(path.join(DIR, id + '.json'), () => {});
    }
  }
}

// ---------- answer parsing ----------

/** Splits reasoning written inside <think> tags from the answer. */
function splitThink(text) {
  let answer = '', think = '';
  const re = /<(think|thinking)>([\s\S]*?)(<\/\1>|$)/gi;
  let last = 0, m;
  while ((m = re.exec(text)) !== null) { answer += text.slice(last, m.index); think += (think ? '\n\n' : '') + m[2].trim(); last = m.index + m[0].length; }
  answer += text.slice(last);
  return { answer: answer.trim(), think: think.trim() };
}

/** The <artifact title=".." type=".." language=".."> blocks of an answer, and the answer text without them. */
function extractArtifacts(text) {
  const artifacts = [];
  const re = /<artifact\b([^>]*)>([\s\S]*?)<\/artifact>/gi;
  const attr = (s, k) => { const m = new RegExp(k + '\\s*=\\s*("([^"]*)"|\'([^\']*)\')', 'i').exec(s); return m ? (m[2] !== undefined ? m[2] : m[3]) : ''; };
  const rest = text.replace(re, (_, attrs, body) => {
    let content = body.replace(/^\s*\n/, '').replace(/\n\s*$/, '');
    const fence = /^```[\w-]*\n([\s\S]*?)\n?```\s*$/.exec(content.trim());
    if (fence) content = fence[1];
    artifacts.push({ title: attr(attrs, 'title') || 'Untitled', type: attr(attrs, 'type') || 'code', language: attr(attrs, 'language'), content });
    return '';
  });
  return { artifacts, text: rest.replace(/\n{3,}/g, '\n\n').trim() };
}

// ---------- tools that run here ----------

const TOOLS = [
  { type: 'function', function: { name: 'web_search', description: 'Search the web. Returns titles, links and snippets.', parameters: { type: 'object', properties: { query: { type: 'string' } }, required: ['query'] } } },
  { type: 'function', function: { name: 'fetch_url', description: 'Read a web page or file (http/https GET) as text.', parameters: { type: 'object', properties: { url: { type: 'string' } }, required: ['url'] } } },
];

// coding tools on this machine, offered only when the phone asks for them (the gateway is the user's own sandbox)
const SANDBOX_TOOLS = [
  { type: 'function', function: { name: 'bash', description: 'Run a shell command on this machine (bash, starting in the work folder ~/aura-work). Returns output and exit code.', parameters: { type: 'object', properties: { command: { type: 'string' }, timeout_seconds: { type: 'integer' } }, required: ['command'] } } },
  { type: 'function', function: { name: 'read_file', description: 'Read a text file on this machine.', parameters: { type: 'object', properties: { path: { type: 'string' } }, required: ['path'] } } },
  { type: 'function', function: { name: 'write_file', description: 'Write (replace) a text file on this machine; folders are created as needed.', parameters: { type: 'object', properties: { path: { type: 'string' }, content: { type: 'string' } }, required: ['path', 'content'] } } },
  { type: 'function', function: { name: 'edit_file', description: 'Replace one exact piece of text in a file (old_text must occur exactly once unless replace_all is true).', parameters: { type: 'object', properties: { path: { type: 'string' }, old_text: { type: 'string' }, new_text: { type: 'string' }, replace_all: { type: 'boolean' } }, required: ['path', 'old_text', 'new_text'] } } },
  { type: 'function', function: { name: 'list_dir', description: 'List files and folders in a directory (default: the work folder).', parameters: { type: 'object', properties: { path: { type: 'string' } }, required: [] } } },
];

const tail = (t, n = 12000) => (t.length > n ? '[...cut...]\n' + t.slice(-n) : t);
const resolvePath = (p) => { p = String(p || '.'); if (p.startsWith('~')) p = path.join(os.homedir(), p.slice(1)); return path.resolve(WORK, p); };

function bash(command, seconds, task) {
  return new Promise((resolve) => {
    fs.mkdirSync(WORK, { recursive: true });
    const child = spawn('bash', ['-lc', command], { cwd: WORK, env: Object.assign({}, process.env, { AURA_GATEWAY_TOKEN: '' }), stdio: ['ignore', 'pipe', 'pipe'], detached: true });
    let out = '';
    const add = (b) => { out += b.toString('utf8'); if (out.length > 200000) out = out.slice(-100000); };
    child.stdout.on('data', add); child.stderr.on('data', add);
    const kill = () => { try { process.kill(-child.pid, 'SIGKILL'); } catch (_) { /* gone */ } };
    const timer = setTimeout(() => { out += '\n[timed out]'; kill(); }, Math.min(Math.max(seconds || 300, 5), 1800) * 1000);
    const watch = setInterval(() => { if (task.cancelled) kill(); }, 1000);
    for (const x of [child.stdout, child.stderr]) x.on('error', () => {});
    child.on('close', (code) => { clearTimeout(timer); clearInterval(watch); resolve(tail(out) + `\n[exit ${code == null ? 'killed' : code}]`); });
    child.on('error', (e) => { clearTimeout(timer); clearInterval(watch); resolve('ERROR: ' + e.message); });
  });
}

function editFile(a) {
  const p = resolvePath(a.path);
  const text = fs.readFileSync(p, 'utf8');
  const n = text.split(a.old_text).length - 1;
  if (!a.old_text || n === 0) return 'ERROR: old_text was not found in ' + p + '. Read the file and copy the text exactly.';
  if (n > 1 && !a.replace_all) return `ERROR: old_text occurs ${n} times in ${p}; add more surrounding text or set replace_all.`;
  fs.writeFileSync(p, a.replace_all ? text.split(a.old_text).join(a.new_text) : text.replace(a.old_text, () => a.new_text));
  return `Edited ${p} (${a.replace_all ? n : 1} change${n > 1 && a.replace_all ? 's' : ''}).`;
}

function htmlToText(h) {
  return h.replace(/<(script|style|noscript)[\s\S]*?<\/\1>/gi, ' ').replace(/<br\s*\/?>|<\/(p|div|li|h\d|tr)>/gi, '\n').replace(/<[^>]+>/g, ' ')
    .replace(/&nbsp;/g, ' ').replace(/&amp;/g, '&').replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"').replace(/&#39;/g, "'")
    .replace(/[ \t]+/g, ' ').replace(/\n\s*\n+/g, '\n\n').trim();
}

async function getText(url, ms = 25000) {
  const r = await fetch(url, { headers: { 'User-Agent': UA, Accept: 'text/html,application/json,text/plain,*/*' }, signal: AbortSignal.timeout(ms), redirect: 'follow' });
  const body = await r.text();
  return { status: r.status, type: r.headers.get('content-type') || '', body };
}

async function webSearch(query, searchUrl) {
  if (searchUrl) {
    const u = searchUrl.includes('{q}') ? searchUrl.replace('{q}', encodeURIComponent(query)) : searchUrl + (searchUrl.includes('?') ? '&' : '?') + 'q=' + encodeURIComponent(query);
    const r = await getText(u);
    try {
      const j = JSON.parse(r.body);
      const list = Array.isArray(j) ? j : (j.results || j.items || j.data || []);
      return list.slice(0, 8).map((x) => `${x.title || ''}\n${x.url || x.link || ''}\n${x.snippet || x.description || x.content || ''}`).join('\n\n') || '(no results)';
    } catch (_) { return r.body.slice(0, 6000); }
  }
  const r = await getText('https://html.duckduckgo.com/html/?q=' + encodeURIComponent(query));
  const out = [];
  const re = /class="result__a" href="([^"]+)"[^>]*>([\s\S]*?)<\/a>[\s\S]*?class="result__snippet"[^>]*>([\s\S]*?)<\/a>/g;
  let m;
  while ((m = re.exec(r.body)) && out.length < 8) {
    let link = m[1];
    const u = /uddg=([^&]+)/.exec(link); if (u) link = decodeURIComponent(u[1]);
    out.push(`${htmlToText(m[2])}\n${link}\n${htmlToText(m[3])}`);
  }
  return out.join('\n\n') || '(no results: the search page may have blocked this server; try fetch_url on a site directly)';
}

async function fetchUrl(url) {
  if (!/^https?:\/\//i.test(url)) return 'ERROR: only http and https addresses work';
  const r = await getText(url);
  const text = /html/i.test(r.type) ? htmlToText(r.body) : r.body;
  return (r.status >= 400 ? `HTTP ${r.status}\n` : '') + text.slice(0, 12000);
}

function activityOf(name, a) {
  const s = (x) => String(x || '').replace(/\s+/g, ' ').slice(0, 70);
  switch (name) {
    case 'web_search': return 'Searching: ' + s(a.query || a.q);
    case 'fetch_url': case 'browse_page': case 'web_fetch': return 'Reading: ' + s(a.url);
    case 'bash': return 'Running: ' + s(a.command);
    case 'read_file': return 'Reading file: ' + s(a.path);
    case 'write_file': return 'Writing: ' + s(a.path);
    case 'edit_file': return 'Editing: ' + s(a.path);
    case 'list_dir': return 'Looking in: ' + s(a.path || '~/aura-work');
    default: return 'Using ' + name;
  }
}

async function runTool(name, args, task) {
  try {
    let parsed = {};
    try { parsed = typeof args === 'string' ? JSON.parse(args || '{}') : (args || {}); } catch (_) { /* reported below */ }
    task.activity = activityOf(name, parsed); save(task);
    const a = typeof args === 'string' ? JSON.parse(args || '{}') : (args || {});
    if (name === 'web_search') return await webSearch(String(a.query || a.q || ''), task.searchUrl);
    if (name === 'fetch_url' || name === 'browse_page' || name === 'web_fetch') return await fetchUrl(String(a.url || ''));
    if (task.sandboxTools) {
      if (name === 'bash') return await bash(String(a.command || ''), a.timeout_seconds, task);
      if (name === 'read_file') { const p = resolvePath(a.path); return tail(fs.readFileSync(p, 'utf8'), 60000); }
      if (name === 'write_file') { const p = resolvePath(a.path); fs.mkdirSync(path.dirname(p), { recursive: true }); fs.writeFileSync(p, String(a.content ?? '')); return `Wrote ${p} (${Buffer.byteLength(String(a.content ?? ''))} bytes).`; }
      if (name === 'edit_file') return editFile(a);
      if (name === 'list_dir') { const p = resolvePath(a.path || '.'); return fs.readdirSync(p, { withFileTypes: true }).slice(0, 500).map((d) => d.name + (d.isDirectory() ? '/' : '')).join('\n') || '(empty)'; }
    }
    return 'ERROR: unknown tool ' + name;
  } catch (e) { return 'ERROR: ' + (e && e.message || e); }
}

/** A model without tool support may answer with only a JSON line like {"tool":"web_search","query":"..."}: treat it as a call. */
function textToolCall(text) {
  const t = text.trim();
  if (!t.startsWith('{') || !t.endsWith('}') || t.length > 2000) return null;
  try {
    const o = JSON.parse(t);
    const name = String(o.tool || o.name || '');
    if (/search/i.test(name) && (o.query || o.q)) return { name: 'web_search', args: { query: o.query || o.q } };
    if (o.url) return { name: 'fetch_url', args: { url: o.url } };
  } catch (_) { /* not JSON */ }
  return null;
}

// ---------- the model call (OpenAI chat completions, streamed) ----------

async function callModel(task, msgs, withTools) {
  const p = task.provider;
  const url = p.baseUrl.replace(/\/+$/, '') + '/chat/completions';
  // the main model first, then up to 3 backups the app chose: a busy free model (429, 503, Cloudflare 524) hands over to the next
  const models = [p.model].concat((p.fallbackModels || []).filter((m) => m && m !== p.model)).slice(0, 4);
  const openrouter = /openrouter\.ai/i.test(url);
  const body = { model: models[0], messages: msgs, stream: true };
  if (openrouter && models.length > 1) body.models = models;   // OpenRouter switches by itself
  let which = 0;
  if (withTools) body.tools = task.sandboxTools ? TOOLS.concat(SANDBOX_TOOLS) : TOOLS;
  const headers = Object.assign({ 'Content-Type': 'application/json', Accept: 'text/event-stream', 'User-Agent': UA }, p.headers || {});
  if (p.apiKey) headers.Authorization = 'Bearer ' + p.apiKey;
  let lastErr = null;
  for (let attempt = 0; attempt < 4 + models.length; attempt++) {
    if (task.cancelled) throw new Error('Stopped.');
    let r;
    const host = new URL(url).host;
    try { r = curlHosts.has(host) ? await curlPost(url, headers, JSON.stringify(body)) : await fetch(url, { method: 'POST', headers, body: JSON.stringify(body), signal: AbortSignal.timeout(CALL_TIMEOUT_MS) }); }
    catch (e) { lastErr = 'could not reach the provider: ' + (e && e.message || e); await sleep(2000 * (attempt + 1)); continue; }
    if (!r.ok) {
      const t = (await r.text()).slice(0, 400);
      // Cloudflare refused this client's signature: the same request through curl usually passes
      if (r.status === 403 && /1010|1020|cloudflare/i.test(t) && !curlHosts.has(host) && await hasCurl()) { curlHosts.add(host); continue; }
      // a provider without tool support: ask again without tools once
      if ((r.status === 400 || r.status === 422) && withTools && /tool/i.test(t)) { delete body.tools; withTools = false; continue; }
      if ((r.status === 400 || r.status === 422) && body.models && /models/i.test(t)) { delete body.models; continue; }
      lastErr = `the provider answered HTTP ${r.status} (model ${body.model}): ${t}`;
      // a retired or misspelled model goes straight to the next backup
      if ((r.status === 404 || r.status === 410) && /model/i.test(t) && /not exist|not found|no longer|deprecated/i.test(t) && which + 1 < models.length) { delete body.models; body.model = models[++which]; task.model = body.model; continue; }
      if (![408, 429, 500, 502, 503, 504, 520, 521, 522, 523, 524, 529].includes(r.status)) break;
      if (!openrouter && which + 1 < models.length) { body.model = models[++which]; task.model = body.model; continue; }
      const ra = parseInt(r.headers.get('retry-after') || '0', 10);
      await sleep(Math.min(Math.max(ra * 1000, 3000 * (attempt + 1)), 60000));
      continue;
    }
    if (which) { p.model = body.model; p.fallbackModels = models.filter((m) => m !== body.model); }   // the backup that answered leads from now on
    return await readStream(r, task);
  }
  throw new Error(lastErr || 'the provider did not answer');
}

let curlOk = null;
function hasCurl() {
  if (curlOk !== null) return Promise.resolve(curlOk);
  return new Promise((res) => { const c = spawn('curl', ['--version'], { stdio: 'ignore' }); c.on('error', () => res(curlOk = false)); c.on('close', (code) => res(curlOk = code === 0)); });
}

/** POST through curl and return a fetch-like Response with a streaming body. The key goes in a private config file (mode 600,
 * deleted when curl ends), never on the command line where other users of the machine could read it. */
function curlPost(url, headers, body) {
  return new Promise((resolve, reject) => {
    const q = (v) => '"' + String(v).replace(/\\/g, '\\\\').replace(/"/g, '\\"').replace(/[\r\n]/g, ' ') + '"';
    const cfg = ['url = ' + q(url), 'request = "POST"', 'data-binary = ' + q('@-')];
    for (const [k, v] of Object.entries(headers)) cfg.push('header = ' + q(k + ': ' + v));
    const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'aura-gw-'));
    const file = path.join(dir, 'cfg');
    fs.writeFileSync(file, cfg.join('\n') + '\n', { mode: 0o600 });
    const wipe = () => fs.rm(dir, { recursive: true, force: true }, () => {});
    const child = spawn('curl', ['-sS', '-N', '-i', '--max-time', String(CALL_TIMEOUT_MS / 1000), '-K', file], { stdio: ['pipe', 'pipe', 'pipe'] });
    for (const x of child.stdio) if (x) x.on('error', () => {});   // curl closing a pipe early is not a gateway error
    child.stdin.end(body);
    child.on('close', wipe);
    let head = Buffer.alloc(0), done = false, err = '';
    child.stderr.on('data', (b) => { err += b; });
    child.on('error', (e) => { wipe(); if (!done) { done = true; reject(e); } });
    child.on('close', () => { if (!done) { done = true; reject(new Error('curl: ' + (err.trim() || 'no answer'))); } });
    const onData = (chunk) => {
      head = Buffer.concat([head, chunk]);
      // skip "100 Continue" and proxy "Connection established" blocks; stop at the real status
      for (;;) {
        const end = head.indexOf('\r\n\r\n');
        if (end < 0) return;
        const block = head.slice(0, end).toString('latin1');
        const m = /^HTTP\/[\d.]+ (\d{3})/.exec(block);
        if (m && (m[1] === '100' || (m[1] === '200' && /connection established/i.test(block)))) { head = head.slice(end + 4); continue; }
        child.stdout.off('data', onData);
        const status = m ? parseInt(m[1], 10) : 502;
        const hs = new Headers();
        for (const line of block.split('\r\n').slice(1)) { const i = line.indexOf(':'); if (i > 0) { try { hs.append(line.slice(0, i).trim(), line.slice(i + 1).trim()); } catch (_) { /* odd header */ } } }
        const rest = head.slice(end + 4);
        const stream = new ReadableStream({
          start(ctrl) {
            if (rest.length) ctrl.enqueue(new Uint8Array(rest));
            child.stdout.on('data', (b) => ctrl.enqueue(new Uint8Array(b)));
            child.stdout.on('end', () => { try { ctrl.close(); } catch (_) { /* closed */ } });
          },
          cancel() { child.kill(); },
        });
        done = true;
        resolve(new Response(stream, { status, headers: hs }));
        return;
      }
    };
    child.stdout.on('data', onData);
  });
}

/** Reads an SSE (or plain JSON) answer: text, reasoning, tool calls and the finish reason. */
async function readStream(r, task) {
  const ctype = r.headers.get('content-type') || '';
  const out = { content: '', reasoning: '', calls: [], finish: null };
  const slots = new Map();
  const take = (obj) => {
    if (obj.error) throw new Error(obj.error.message || JSON.stringify(obj.error));
    const ch = (obj.choices || [])[0]; if (!ch) return;
    const d = ch.delta || ch.message || {};
    if (d.reasoning_content || d.reasoning) out.reasoning += d.reasoning_content || d.reasoning;
    if (d.content) { out.content += d.content; task.progress = out.content.length; }
    for (const tc of d.tool_calls || []) {
      const i = tc.index != null ? tc.index : slots.size;
      const s = slots.get(i) || { id: '', name: '', args: '' };
      if (tc.id) s.id = tc.id;
      if (tc.function && tc.function.name) s.name += tc.function.name;
      if (tc.function && tc.function.arguments) s.args += tc.function.arguments;
      slots.set(i, s);
    }
    if (ch.finish_reason) out.finish = ch.finish_reason;
  };
  if (!/event-stream/i.test(ctype)) { take(JSON.parse(await r.text())); }
  else {
    const dec = new TextDecoder();
    let buf = '';
    for await (const chunk of r.body) {
      if (task.cancelled) throw new Error('Stopped.');
      buf += dec.decode(chunk, { stream: true });
      let nl;
      while ((nl = buf.indexOf('\n')) >= 0) {
        const line = buf.slice(0, nl).trim(); buf = buf.slice(nl + 1);
        if (!line.startsWith('data:')) continue;
        const data = line.slice(5).trim();
        if (!data || data === '[DONE]') continue;
        try { take(JSON.parse(data)); } catch (e) { if (/^\{/.test(data) && e.message && !/JSON/.test(e.message)) throw e; }
      }
    }
  }
  out.calls = [...slots.values()].filter((s) => s.name).map((s, i) => ({ id: s.id || 'call_' + i, type: 'function', function: { name: s.name, arguments: s.args || '{}' } }));
  return out;
}

const sleep = (ms) => new Promise((res) => setTimeout(res, ms));

// ---------- the agent loop ----------

async function runTask(task) {
  const msgs = (task.system ? [{ role: 'system', content: task.system }] : []).concat(task.messages);
  let text = '', reasoning = '', continues = 0, tools = true;
  try {
    for (let step = 0; step < MAX_STEPS; step++) {
      task.steps = step + 1; task.activity = step === 0 ? 'Thinking' : 'Working (step ' + (step + 1) + ')'; save(task);
      const r = await callModel(task, msgs, tools);
      if (r.reasoning) reasoning += (reasoning ? '\n\n' : '') + r.reasoning;
      const textCall = r.calls.length === 0 ? textToolCall(r.content) : null;
      if (r.calls.length || textCall) {
        if (r.calls.length) {
          msgs.push({ role: 'assistant', content: r.content || null, tool_calls: r.calls });
          for (const c of r.calls) {
            task.log.push({ tool: c.function.name, args: c.function.arguments.slice(0, 300) });
            const res = await runTool(c.function.name, c.function.arguments, task);
            msgs.push({ role: 'tool', tool_call_id: c.id, content: res.slice(0, 16000) });
          }
        } else {
          task.log.push({ tool: textCall.name, args: JSON.stringify(textCall.args).slice(0, 300) });
          const res = await runTool(textCall.name, textCall.args, task);
          msgs.push({ role: 'assistant', content: r.content });
          msgs.push({ role: 'user', content: `Result of ${textCall.name}:\n${res.slice(0, 16000)}\n\nContinue the task; answer in plain text when you have enough.` });
        }
        continue;
      }
      text += r.content;
      // the answer was cut off by the output limit: ask the model to go on from the exact point, a few times at most
      if (r.finish === 'length' && task.autoContinue && continues < task.maxContinues) {
        continues++; task.continues = continues;
        msgs.push({ role: 'assistant', content: r.content });
        msgs.push({ role: 'user', content: 'Continue exactly where you stopped. Do not repeat anything you already wrote and do not start over.' });
        tools = false;
        continue;
      }
      break;
    }
    const split = splitThink(text);
    const arts = extractArtifacts(split.answer);
    task.result = split.answer || '(The model returned an empty answer.)';
    task.answer = arts.text;
    task.artifacts = arts.artifacts;
    task.thinking = [reasoning.trim(), split.think].filter(Boolean).join('\n\n');
    task.status = 'completed'; task.activity = 'Done';
  } catch (e) {
    task.status = 'failed';
    task.error = String(e && e.message || e).slice(0, 600);
  } finally {
    task.finishedAt = Date.now();
    delete task.provider;     // the key is forgotten the moment the task ends
    delete task.messages;
    delete task.system;
    save(task);
  }
}

// ---------- HTTP ----------

function send(res, code, obj) {
  const b = JSON.stringify(obj);
  res.writeHead(code, { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(b), 'Cache-Control': 'no-store' });
  res.end(b);
}

function readJson(req) {
  return new Promise((resolve, reject) => {
    let n = 0; const parts = [];
    req.on('data', (c) => { n += c.length; if (n > MAX_BODY) { reject(new Error('request too large')); req.destroy(); } else parts.push(c); });
    req.on('end', () => { try { resolve(JSON.parse(Buffer.concat(parts).toString('utf8') || '{}')); } catch (e) { reject(new Error('the body is not JSON')); } });
    req.on('error', reject);
  });
}

function authorized(req) {
  if (!TOKEN) return true;
  const h = req.headers.authorization || '';
  const given = Buffer.from(h.startsWith('Bearer ') ? h.slice(7) : '');
  const want = Buffer.from(TOKEN);
  return given.length === want.length && crypto.timingSafeEqual(given, want);
}

const server = http.createServer(async (req, res) => {
  try {
    const u = new URL(req.url, 'http://x');
    if (u.pathname === '/api/health') return send(res, 200, { ok: true, version: VERSION, tasks: tasks.size, running: [...tasks.values()].filter((t) => t.status === 'running').length });
    if (!authorized(req)) return send(res, 401, { ok: false, error: 'unauthorized' });
    const m = /^\/api\/tasks\/([\w-]+)$/.exec(u.pathname);
    if (u.pathname === '/api/tasks' && req.method === 'POST') {
      const b = await readJson(req);
      const p = b.provider || {};
      if (!Array.isArray(b.messages) || !b.messages.length) return send(res, 400, { ok: false, error: 'messages are required' });
      if (!/^https?:\/\//.test(p.baseUrl || '') || !p.model) return send(res, 400, { ok: false, error: 'provider.baseUrl and provider.model are required' });
      // the phone may send its system prompt as the first message or as "system"
      const messages = b.messages.filter((x) => x && typeof x.content === 'string' && ['user', 'assistant', 'system'].includes(x.role));
      let system = typeof b.system === 'string' ? b.system : '';
      if (!system && messages[0] && messages[0].role === 'system') system = messages.shift().content;
      const id = 't' + Date.now().toString(36) + crypto.randomBytes(5).toString('hex');
      const task = {
        id, status: 'running', createdAt: Date.now(), finishedAt: null, steps: 0, continues: 0, progress: 0, log: [],
        result: null, answer: null, thinking: null, artifacts: [], error: null,
        autoContinue: b.autoContinue !== false, maxContinues: Math.min(Math.max(parseInt(b.maxContinues || 4, 10) || 4, 0), MAX_CONTINUES_CAP),
        searchUrl: typeof b.searchUrl === 'string' ? b.searchUrl : '',
        sandboxTools: b.sandboxTools === true, activity: 'Starting',
        provider: { baseUrl: p.baseUrl, apiKey: p.apiKey || '', model: p.model, headers: p.headers || {}, fallbackModels: Array.isArray(p.fallbackModels) ? p.fallbackModels.filter((m) => typeof m === 'string').slice(0, 3) : [] },
        system, messages: messages.filter((x) => x.role !== 'system'),
      };
      tasks.set(id, task); save(task);
      runTask(task);   // runs on its own; the answer is read later with GET
      return send(res, 200, { ok: true, taskId: id });
    }
    if (m && req.method === 'GET') {
      const t = tasks.get(m[1]);
      return t ? send(res, 200, { ok: true, task: publicView(t) }) : send(res, 404, { ok: false, error: 'no such task' });
    }
    if (m && req.method === 'DELETE') {
      const t = tasks.get(m[1]);
      if (t) { t.cancelled = true; tasks.delete(m[1]); fs.unlink(path.join(DIR, m[1] + '.json'), () => {}); }
      return send(res, 200, { ok: true });
    }
    send(res, 404, { ok: false, error: 'not found' });
  } catch (e) {
    send(res, 400, { ok: false, error: String(e && e.message || e) });
  }
});

// one bad request or tool must never take the whole gateway (and every other running task) down
process.on('uncaughtException', (e) => console.error('[aura-gateway] uncaught:', e && e.stack || e));
process.on('unhandledRejection', (e) => console.error('[aura-gateway] unhandled:', e && e.stack || e));

load();
cleanup();
setInterval(cleanup, 10 * 60 * 1000).unref();
server.listen(PORT, HOST, () => console.log(`Aura gateway v${VERSION} on http://${HOST}:${PORT} (tasks in ${DIR})`));
