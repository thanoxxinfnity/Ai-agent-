#!/usr/bin/env python3
"""Aura exec server. Inside a GitHub Codespace this runs on a private forwarded port (GitHub authenticates every
request there), so no secret of its own is needed. Run on your own machine behind a tunnel (ngrok/cloudflared/...)
instead, and set AURA_USER + AURA_PASS so a guessed tunnel URL cannot run commands on it. VERSION is compared by
the app to decide on updates."""
VERSION = "12"

import base64, hmac, json, os, shutil, signal, subprocess, sys, threading, time, urllib.error, urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs

PORT = int(os.environ.get("AURA_PORT", "8787"))
AURA_USER = os.environ.get("AURA_USER", "")
AURA_PASS = os.environ.get("AURA_PASS", "")
HOME = os.path.expanduser("~")
OUT = os.path.join(HOME, "aura-out")
os.makedirs(OUT, exist_ok=True)
MCP_CMD = os.environ.get("AURA_MCP_CMD", "npx -y @playwright/mcp@latest --headless --no-sandbox")
MAX_OUT = 20000
MAX_JOB_BUF = 5_000_000
JOB_TTL_SEC = 3600

# Background jobs (started by /exec_start): each runs in its own thread, detached from whichever HTTP
# connection started it, so a long command keeps running on this machine even if the phone's own network
# drops or the request is never read back. /exec_poll fetches whatever output has landed since, and
# still works once the phone reconnects, however long that takes - the job does not care if anyone is listening.
JOBS = {}
JOBS_LOCK = threading.Lock()


def _gc_jobs_locked():
    now = time.time()
    for jid in list(JOBS):
        j = JOBS[jid]
        if j["done"] and j["finished_at"] and now - j["finished_at"] > JOB_TTL_SEC:
            del JOBS[jid]


def _run_job(job_id, data):
    job = JOBS[job_id]
    code = 1
    try:
        proc = subprocess.Popen(data["cmd"], shell=True, executable="/bin/bash", cwd=data.get("cwd") or os.getcwd(),
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, env=child_env(data))
        with JOBS_LOCK:
            job["proc"] = proc
        killed = []
        timer = threading.Timer(int(data.get("timeout") or 300), lambda: (killed.append(1), proc.kill()))
        timer.start()
        try:
            while True:
                buf = os.read(proc.stdout.fileno(), 4096)
                if not buf:
                    break
                with JOBS_LOCK:
                    if len(job["buf"]) < MAX_JOB_BUF:
                        job["buf"].extend(buf)
            code = proc.wait()
        finally:
            timer.cancel()
        if killed:
            with JOBS_LOCK:
                job["buf"].extend(b"\n[timed out]\n")
            code = 124
    except Exception as e:
        with JOBS_LOCK:
            job["buf"].extend(("\n[server error: %s]\n" % e).encode())
    with JOBS_LOCK:
        job["exit"] = code
        job["done"] = True
        job["finished_at"] = time.time()


def _start_job(data):
    job_id = "%d-%d" % (int(time.time() * 1000), threading.get_ident())
    with JOBS_LOCK:
        _gc_jobs_locked()
        JOBS[job_id] = {"buf": bytearray(), "done": False, "exit": None, "proc": None, "finished_at": None}
    threading.Thread(target=_run_job, args=(job_id, data), daemon=True).start()
    return job_id


def tail(s):
    return s if len(s) <= MAX_OUT else "...[truncated]...\n" + s[-MAX_OUT:]


class Mcp:
    """Keeps one MCP server (Playwright MCP by default) alive and speaks JSON-RPC over stdio."""

    def __init__(self):
        self.proc = None
        self.lock = threading.Lock()
        self.waiters = {}
        self.next_id = 1
        self.shots = 0

    def _reader(self):
        for line in self.proc.stdout:
            try:
                msg = json.loads(line)
            except Exception:
                continue
            ev = self.waiters.get(msg.get("id"))
            if ev is not None:
                ev["msg"] = msg
                ev["event"].set()

    def _rpc(self, method, params=None, timeout=120, notify=False):
        msg = {"jsonrpc": "2.0", "method": method}
        if params is not None:
            msg["params"] = params
        if notify:
            self.proc.stdin.write(json.dumps(msg) + "\n")
            self.proc.stdin.flush()
            return None
        rid = self.next_id
        self.next_id += 1
        msg["id"] = rid
        w = {"event": threading.Event(), "msg": None}
        self.waiters[rid] = w
        self.proc.stdin.write(json.dumps(msg) + "\n")
        self.proc.stdin.flush()
        if not w["event"].wait(timeout):
            self.waiters.pop(rid, None)
            raise TimeoutError("MCP call timed out: " + method)
        self.waiters.pop(rid, None)
        if "error" in w["msg"]:
            raise RuntimeError(json.dumps(w["msg"]["error"]))
        return w["msg"].get("result")

    def start(self):
        if self.proc and self.proc.poll() is None:
            return
        self.proc = subprocess.Popen(MCP_CMD, shell=True, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                     stderr=open("/tmp/aura-mcp.log", "a"), text=True, bufsize=1)
        threading.Thread(target=self._reader, daemon=True).start()
        self._rpc("initialize", {"protocolVersion": "2024-11-05", "capabilities": {},
                                 "clientInfo": {"name": "aura", "version": VERSION}}, timeout=300)
        self._rpc("notifications/initialized", {}, notify=True)

    def tools(self):
        with self.lock:
            self.start()
            res = self._rpc("tools/list", {})
        return [{"name": t["name"], "description": (t.get("description") or "")[:200],
                 "inputSchema": t.get("inputSchema")} for t in res.get("tools", [])]

    def call(self, name, arguments):
        with self.lock:
            self.start()
            res = self._rpc("tools/call", {"name": name, "arguments": arguments or {}}, timeout=180)
        parts = []
        for c in res.get("content", []):
            if c.get("type") == "text":
                parts.append(c.get("text", ""))
            elif c.get("type") == "image":
                self.shots += 1
                path = os.path.join(OUT, "mcp-shot-%d.png" % self.shots)
                with open(path, "wb") as f:
                    f.write(base64.b64decode(c.get("data", "")))
                parts.append("[image saved at %s - fetch it with cloud_download]" % path)
        if res.get("isError"):
            parts.insert(0, "TOOL ERROR:")
        return tail("\n".join(parts))


MCP = Mcp()


def child_env(data):
    env = dict(os.environ)
    for k, v in (data.get("env") or {}).items():
        if isinstance(k, str) and isinstance(v, str):
            env[k] = v
    return env


# ---------------------------------------------------------------------------------------------------------------
# Window mode: this machine runs the whole agent loop for a task. The phone only sends the task, then asks for
# new events now and then (it is just a window), so the work goes on whatever the phone's signal does. The provider
# key lives only in this task's memory: it is dropped the moment the task ends, and nothing is written to disk.
AGENTS = {}
AGENTS_LOCK = threading.Lock()
AGENT_TTL_SEC = 6 * 3600
AGENT_MAX_STEPS = 60
AGENT_WORK = os.path.join(HOME, "aura-work")
os.makedirs(AGENT_WORK, exist_ok=True)


def _fn(name, desc, props, req):
    return {"type": "function", "function": {"name": name, "description": desc,
                                              "parameters": {"type": "object", "properties": props, "required": req}}}


AGENT_TOOLS = [
    _fn("bash", "Run a shell command on this machine (a fresh bash each time, starting in the work folder). Returns the output and the exit code.",
        {"command": {"type": "string"}, "timeout_seconds": {"type": "integer"}}, ["command"]),
    _fn("read_file", "Read a text file from this machine.", {"path": {"type": "string"}}, ["path"]),
    _fn("write_file", "Write (replace) a text file on this machine; folders are created as needed.",
        {"path": {"type": "string"}, "content": {"type": "string"}}, ["path", "content"]),
    _fn("edit_file", "Change a text file by replacing one exact piece of text with another (old_text must occur exactly once unless replace_all is true).",
        {"path": {"type": "string"}, "old_text": {"type": "string"}, "new_text": {"type": "string"}, "replace_all": {"type": "boolean"}},
        ["path", "old_text", "new_text"]),
    _fn("list_dir", "List the files and folders in a directory (default: the work folder).", {"path": {"type": "string"}}, []),
    _fn("search_files", "Search file contents under a folder with a regular expression; returns file:line: text. Optional glob filters file names (e.g. *.py).",
        {"pattern": {"type": "string"}, "path": {"type": "string"}, "glob": {"type": "string"}}, ["pattern"]),
    _fn("web_search", "Search the web and return result titles, addresses and snippets.", {"query": {"type": "string"}}, ["query"]),
    _fn("research", "Live research for free: searches the web, news, Wikipedia and developer sites, reads the best pages and returns the "
        "relevant parts with their addresses. Use it for current facts, news, prices, versions and anything after your training.",
        {"question": {"type": "string"}}, ["question"]),
    _fn("fetch_url", "Download a web page or file (http/https GET) and return its text.", {"url": {"type": "string"}}, ["url"]),
]


def _agent_event(task, ev):
    with AGENTS_LOCK:
        ev["i"] = len(task["events"])
        task["events"].append(ev)


UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36 Aura"


class ProviderHTTPError(Exception):
    def __init__(self, code, body):
        Exception.__init__(self, "HTTP %d" % code)
        self.code, self.body = code, body


def _curlq(v):
    return '"' + str(v).replace("\\", "\\\\").replace('"', '\\"').replace("\n", " ") + '"'


def _post_json(url, headers, payload, timeout, raw=False):
    """POST JSON and return the parsed answer. curl is used when the machine has it: many providers sit behind Cloudflare,
    which refuses Python's own HTTP signature with 403 "error code: 1010" but lets curl through. The key travels in a
    private temporary config file (never on the command line, where other users could see it) that is deleted at once."""
    import shutil, tempfile
    data = json.dumps(payload).encode()
    if shutil.which("curl"):
        fd1, cfg = tempfile.mkstemp(prefix="aura-cfg-")
        fd2, bodyf = tempfile.mkstemp(prefix="aura-body-")
        try:
            with os.fdopen(fd1, "w") as f:
                f.write("url = %s\n" % _curlq(url))
                for k, v in headers.items():
                    f.write("header = %s\n" % _curlq("%s: %s" % (k, v)))
            with os.fdopen(fd2, "wb") as f:
                f.write(data)
            r = subprocess.run(["curl", "-sS", "--max-time", str(timeout), "-X", "POST", "-K", cfg, "--data-binary", "@" + bodyf,
                                "-w", "\n__AURA_HTTP__%{http_code}"], capture_output=True, timeout=timeout + 30)
        finally:
            for x in (cfg, bodyf):
                try:
                    os.unlink(x)
                except OSError:
                    pass
        out = r.stdout.decode("utf-8", "replace")
        at = out.rfind("__AURA_HTTP__")
        if at < 0:
            raise IOError("curl could not reach the provider: " + (r.stderr.decode("utf-8", "replace") or out)[:300].strip())
        code = int(out[at + 13:].strip() or 0)
        body = out[:at].rstrip("\n")
        if code == 0:
            raise IOError("curl could not reach the provider: " + r.stderr.decode("utf-8", "replace")[:300].strip())
        if code >= 400:
            raise ProviderHTTPError(code, body)
        return body if raw else json.loads(body)
    req = urllib.request.Request(url, data=data, headers=dict({"User-Agent": UA}, **headers), method="POST")
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            body = r.read().decode("utf-8", "replace")
            return body if raw else json.loads(body)
    except urllib.error.HTTPError as e:
        raise ProviderHTTPError(e.code, e.read().decode("utf-8", "replace"))


class Cancelled(Exception):
    """the user pressed Stop"""


def _kill(p):
    """Ends a process and everything it started (npm, a dev server...), so a stop never waits for a child that keeps a pipe open."""
    if p is None:
        return
    try:
        os.killpg(p.pid, signal.SIGKILL)
    except Exception:
        try:
            p.kill()
        except Exception:
            pass


def _stream_post(url, headers, payload, timeout, task=None, on_data=None):
    """POST and read a streamed answer line by line as it arrives. Each "data:" line goes to on_data at once (the live status the
    phone shows), and Stop ends the request at once instead of after the model has finished. Returns the whole body."""
    import tempfile
    data = json.dumps(payload).encode()
    lines = []

    def feed(raw):
        line = raw.decode("utf-8", "replace").rstrip("\r\n")
        lines.append(line)
        if on_data and line.startswith("data:"):
            try:
                on_data(line[5:].strip())
            except Exception:
                pass
        if task is not None and task.get("cancel"):
            raise Cancelled()

    if shutil.which("curl"):
        fd1, cfg = tempfile.mkstemp(prefix="aura-cfg-")
        fd2, bodyf = tempfile.mkstemp(prefix="aura-body-")
        p = None
        try:
            with os.fdopen(fd1, "w") as f:
                f.write("url = %s\n" % _curlq(url))
                for k, v in headers.items():
                    f.write("header = %s\n" % _curlq("%s: %s" % (k, v)))
            with os.fdopen(fd2, "wb") as f:
                f.write(data)
            p = subprocess.Popen(["curl", "-sS", "-N", "--max-time", str(timeout), "-X", "POST", "-K", cfg, "--data-binary", "@" + bodyf,
                                  "-w", "\n__AURA_HTTP__%{http_code}"], stdout=subprocess.PIPE, stderr=subprocess.PIPE, start_new_session=True)
            if task is not None:
                task["proc"] = p
            for raw in iter(p.stdout.readline, b""):
                feed(raw)
            p.wait(timeout=30)
            err = p.stderr.read().decode("utf-8", "replace")
        except Cancelled:
            _kill(p)
            raise
        finally:
            if task is not None:
                task["proc"] = None
            for x in (cfg, bodyf):
                try:
                    os.unlink(x)
                except OSError:
                    pass
        if task is not None and task.get("cancel"):
            raise Cancelled()
        out = "\n".join(lines)
        at = out.rfind("__AURA_HTTP__")
        if at < 0:
            raise IOError("curl could not reach the provider: " + (err or out)[:300].strip())
        code = int(out[at + 13:].strip() or 0)
        body = out[:at].rstrip("\n")
        if code == 0:
            raise IOError("curl could not reach the provider: " + err[:300].strip())
        if code >= 400:
            raise ProviderHTTPError(code, body)
        return body
    req = urllib.request.Request(url, data=data, headers=dict({"User-Agent": UA}, **headers), method="POST")
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            for raw in r:
                feed(raw)
        return "\n".join(lines)
    except urllib.error.HTTPError as e:
        raise ProviderHTTPError(e.code, e.read().decode("utf-8", "replace"))


def _headline(text, max_len=70):
    """What the model is working on right now, in a few words, from what it is writing: its newest bold heading (the way
    reasoning models title each step) or else its newest finished sentence. This is the live status the phone shows."""
    import re
    t = re.sub(r"</?think(?:ing)?>", "\n", text[-5000:])
    bold = re.findall(r"\*\*([^*\n]{3,90}?)\*\*", t)
    if bold:
        h = bold[-1]
    else:
        parts = [x.strip() for x in re.split(r"(?<=[.!?])\s+|\n+", t) if len(x.strip()) > 3]
        if not parts:
            return ""
        done = parts[:-1] if not re.search(r"[.!?:]$", parts[-1]) and len(parts) > 1 else parts
        long_enough = [x for x in done if len(x) >= 12]   # "Good." or "Ok." says nothing about the work
        if not long_enough:
            return ""
        h = long_enough[-1]
    h = re.sub(r"[`*_#>]+", "", h).strip().rstrip(".:,;")
    if len(h) > max_len:
        h = h[:max_len].rsplit(" ", 1)[0] + "..."
    return h[:1].upper() + h[1:]


class _Live:
    """Reads a streamed answer as it arrives and keeps task["live"] up to date with what the model is doing."""

    def __init__(self, task):
        self.task, self.reason, self.content, self.n, self.tool = task, [], [], 0, ""

    def __call__(self, d):
        if not d or d == "[DONE]" or self.task is None or self.task.get("live_fixed"):
            return
        o = json.loads(d)
        for ch in o.get("choices") or []:
            delta = ch.get("delta") or {}
            r = delta.get("reasoning_content") or delta.get("reasoning")
            if isinstance(r, str):
                self.reason.append(r)
            if isinstance(delta.get("content"), str):
                self.content.append(delta["content"])
            for tc in delta.get("tool_calls") or []:
                name = (tc.get("function") or {}).get("name")
                if name:
                    self.tool = name
        self.n += 1
        if self.n > 60 and self.n % 4:   # a long answer: every few pieces is often enough
            return
        text = "".join(self.content)
        low = text.lower()
        opened = max(low.rfind("<think>"), low.rfind("<thinking>"))
        closed = max(low.rfind("</think>"), low.rfind("</thinking>"))
        if self.tool:
            live = "Preparing " + _TOOL_WORDS.get(self.tool, "the next step")
        elif opened > closed or (closed < 0 and opened >= 0):
            live = _headline(text[opened:])
        elif self.reason and not text.strip():
            live = _headline("".join(self.reason))
        elif closed >= 0 and not text[closed:].replace("</think>", "").replace("</thinking>", "").strip():
            live = _headline(text[:closed])
        else:
            live = _headline(text) or "Writing the answer"
        if live:
            self.task["live"] = live


_TOOL_WORDS = {"bash": "a command", "write_file": "a file", "edit_file": "an edit", "read_file": "to read a file", "list_dir": "to look at a folder",
               "search_files": "a search in the files", "web_search": "a web search", "research": "web research", "fetch_url": "to read a page"}


def _activity(name, a):
    """The live status while a tool runs."""
    import urllib.parse
    def short(x, n=60):
        x = " ".join(str(x or "").split())
        return x if len(x) <= n else x[:n - 3] + "..."
    if name == "bash":
        return "Running " + short(a.get("command"))
    if name in ("write_file", "edit_file", "read_file"):
        verb = {"write_file": "Writing", "edit_file": "Editing", "read_file": "Reading"}[name]
        return verb + " " + (os.path.basename(str(a.get("path") or "")) or "a file")
    if name == "list_dir":
        return "Looking in " + short(a.get("path") or "the work folder", 40)
    if name == "search_files":
        return "Searching the files for " + short(a.get("pattern") or a.get("query"), 40)
    if name == "research":
        return "Researching " + short(a.get("question") or a.get("query"), 50)
    if name == "web_search":
        return "Searching the web for " + short(a.get("query"), 45)
    if name == "fetch_url":
        return "Reading " + (urllib.parse.urlparse(str(a.get("url") or "")).netloc or "a web page")
    return "Running " + name


def _topic(msgs):
    """A few words of what the user asked, for the status before the model has said anything."""
    for m in reversed(msgs):
        if m.get("role") == "user" and isinstance(m.get("content"), str) and not m["content"].startswith(("Continue exactly", "The sandbox restarted")):
            words = " ".join(m["content"].split()).split(" ")
            t = " ".join(words[:7])
            return t + ("..." if len(words) > 7 else "")
    return ""


def _explain(code, body):
    b = body.lower()
    if code == 403 and ("1010" in b or "cloudflare" in b or "1020" in b):
        return ("the provider's Cloudflare firewall blocked this sandbox (HTTP %d: %s). Its address or software is not allowed by that "
                "provider; install curl on the sandbox (apt-get install -y curl), or switch window mode off so the phone calls it." % (code, body.strip()[:120]))
    if code == 401:
        return "the provider rejected the API key (HTTP 401). Check the key in the app's provider settings."
    return "the provider answered HTTP %d: %s" % (code, body.strip()[:300])


RETRY_CODES = (408, 429, 500, 502, 503, 504, 520, 521, 522, 523, 524, 529)


def _sse_to_message(text):
    """A streamed answer (server-sent events) put back together as one chat completion; a plain JSON answer as it is."""
    t = text.strip()
    if t.startswith("{"):
        return json.loads(t)
    content, reasoning, finish, slots = [], [], None, {}
    for line in text.splitlines():
        line = line.strip()
        if not line.startswith("data:"):
            continue
        d = line[5:].strip()
        if not d or d == "[DONE]":
            continue
        try:
            o = json.loads(d)
        except ValueError:
            continue
        if o.get("error"):
            err = o["error"]
            raise RuntimeError("the provider stopped with an error: %s" % (err.get("message") if isinstance(err, dict) else err))
        for ch in o.get("choices") or []:
            delta = ch.get("delta") or ch.get("message") or {}
            if delta.get("content"):
                content.append(delta["content"])
            if delta.get("reasoning_content") or delta.get("reasoning"):
                r = delta.get("reasoning_content") or delta.get("reasoning")
                if isinstance(r, str):
                    reasoning.append(r)
            for tc in delta.get("tool_calls") or []:
                i = tc.get("index", len(slots))
                slot = slots.setdefault(i, {"id": "", "type": "function", "function": {"name": "", "arguments": ""}})
                if tc.get("id"):
                    slot["id"] = tc["id"]
                fn = tc.get("function") or {}
                slot["function"]["name"] += fn.get("name") or ""
                slot["function"]["arguments"] += fn.get("arguments") or ""
            if ch.get("finish_reason"):
                finish = ch["finish_reason"]
    calls = [slots[k] for k in sorted(slots) if slots[k]["function"]["name"]]
    for n, c in enumerate(calls):
        c["id"] = c["id"] or "call_%d" % n
        c["function"]["arguments"] = c["function"]["arguments"] or "{}"
    msg = {"role": "assistant", "content": "".join(content)}
    if calls:
        msg["tool_calls"] = calls
    if reasoning:
        msg["reasoning_content"] = "".join(reasoning)
    return {"choices": [{"message": msg, "finish_reason": finish}]}


def _llm_call(spec, system, messages, task=None, tools=True):
    """One model turn, streamed: the provider sends the answer in pieces as it writes, so a slow free model never hits a
    proxy's 100-second limit (Cloudflare 524). Busy or failing models fall back to the backup models the app sent."""
    models = [spec["model"]] + [m for m in (spec.get("fallbacks") or []) if m and m != spec["model"]][:3]
    openrouter = "openrouter.ai" in spec["url"]
    body = {"model": models[0], "stream": True,
            "messages": ([{"role": "system", "content": system}] if system else []) + messages}
    if tools:
        body["tools"] = AGENT_TOOLS
    if openrouter and len(models) > 1:
        body["models"] = models   # OpenRouter switches to the next one by itself when the first is down or busy
    headers = {"Content-Type": "application/json", "Accept": "text/event-stream, application/json", "User-Agent": UA}
    headers.update(spec.get("headers") or {})
    last = None
    dropped = set()
    which = 0
    for attempt in range(6):
        try:
            payload = {k: v for k, v in body.items() if k not in dropped}
            payload["model"] = models[which]
            out = _sse_to_message(_stream_post(spec["url"], headers, payload, 600, task, _Live(task)))
            if which:   # the backup that answered stays first for the rest of this task
                spec["model"], spec["fallbacks"] = models[which], [m for m in models if m != models[which]]
            return out
        except ProviderHTTPError as e:
            last = _explain(e.code, e.body)
            b = e.body.lower()
            refused = e.code in (400, 422) and ("unknown" in b or "unsupported" in b or "unrecognized" in b or "not support" in b or "not allowed" in b)
            # a server that refuses one optional field by name gets the same request without it
            if refused and "tools" not in dropped and "tools" in b:
                dropped.add("tools")
                continue
            if refused and "stream" not in dropped and "stream" in b:
                dropped.add("stream")
                continue
            if refused and "models" not in dropped and "models" in b:
                dropped.add("models")
                continue
            gone = e.code in (404, 410) and "model" in b and ("not exist" in b or "not found" in b or "no longer" in b or "deprecated" in b)
            if gone and which + 1 < len(models):   # a retired or misspelled model: straight to the next backup
                which += 1
                body.pop("models", None)
                continue
            if e.code not in RETRY_CODES:
                break
            # this model is busy or timing out: the next backup model gets the next try
            if not openrouter and which + 1 < len(models):
                which += 1
                continue
        except Cancelled:
            raise
        except Exception as e:
            last = "could not reach the provider from this machine: %s" % e
        for _ in range(int(min(2 * (2 ** attempt), 20) * 4)):
            if task is not None and task.get("cancel"):
                raise Cancelled()
            time.sleep(0.25)
    raise RuntimeError(last or "the provider did not answer")


def _agent_tool(name, args_json, task):
    try:
        a = json.loads(args_json or "{}")
        if name == "bash":
            t = max(5, min(int(a.get("timeout_seconds") or 120), 900))
            p = subprocess.Popen(a["command"], shell=True, executable="/bin/bash", cwd=AGENT_WORK, stdout=subprocess.PIPE,
                                 stderr=subprocess.STDOUT, env=dict(os.environ), text=True, errors="replace", start_new_session=True)
            task["proc"] = p
            try:
                out, _ = p.communicate(timeout=t)
            except subprocess.TimeoutExpired:
                _kill(p)
                try:
                    out, _ = p.communicate(timeout=10)
                except Exception:
                    out = ""
                return tail(out or "") + "\n[timed out after %ds]" % t, True
            finally:
                task["proc"] = None
            return tail(out or "") + "\n[exit %d]" % p.returncode, p.returncode != 0
        if name == "read_file":
            with open(os.path.abspath(os.path.expanduser(a["path"])), "r", errors="replace") as f:
                return tail(f.read()), False
        if name == "write_file":
            path = os.path.abspath(os.path.expanduser(a["path"]))
            os.makedirs(os.path.dirname(path), exist_ok=True)
            with open(path, "w") as f:
                f.write(a.get("content") or "")
            return "Wrote %s (%d bytes)" % (path, len(a.get("content") or "")), False
        if name == "edit_file":
            path = os.path.abspath(os.path.expanduser(a["path"]))
            with open(path, "r", errors="replace") as f:
                text = f.read()
            old, new = a.get("old_text") or "", a.get("new_text") or ""
            n = text.count(old) if old else 0
            if n == 0:
                return "ERROR: old_text was not found in %s" % path, True
            if n > 1 and not a.get("replace_all"):
                return "ERROR: old_text occurs %d times; add more surrounding text or set replace_all" % n, True
            with open(path, "w") as f:
                f.write(text.replace(old, new))
            return "Edited %s (%d replacement%s)" % (path, n if a.get("replace_all") else 1, "" if n == 1 else "s"), False
        if name == "list_dir":
            path = os.path.abspath(os.path.expanduser(a.get("path") or AGENT_WORK))
            rows = []
            for e in sorted(os.listdir(path))[:500]:
                full = os.path.join(path, e)
                rows.append(e + ("/" if os.path.isdir(full) else "  (%d bytes)" % os.path.getsize(full)))
            return "\n".join(rows) or "(empty)", False
        if name == "search_files":
            import fnmatch, re
            rx = re.compile(a["pattern"])
            root = os.path.abspath(os.path.expanduser(a.get("path") or AGENT_WORK))
            pat, hits = a.get("glob") or "*", []
            for d, dirs, files in os.walk(root):
                dirs[:] = [x for x in dirs if x not in (".git", "node_modules", "__pycache__")]
                for fn in files:
                    if not fnmatch.fnmatch(fn, pat):
                        continue
                    fp = os.path.join(d, fn)
                    try:
                        with open(fp, "r", errors="ignore") as f:
                            for ln, line in enumerate(f, 1):
                                if rx.search(line):
                                    hits.append("%s:%d: %s" % (fp, ln, line.rstrip()[:200]))
                                    if len(hits) >= 200:
                                        return "\n".join(hits) + "\n[first 200 matches]", False
                    except Exception:
                        pass
            return "\n".join(hits) or "(no matches)", False
        if name in ("web_search", "research"):
            # the Cloud Gateway on this machine searches many free sources at once (no key, no sign-up) and reads the best
            # pages; the plain DuckDuckGo search below is only used when the gateway cannot run here
            import urllib.parse
            q = a.get("question") if name == "research" else a.get("query")
            q = str(q or a.get("query") or a.get("question") or "").strip()
            if not q:
                return "ERROR: say what to search for", True
            try:
                with GATEWAY_LOCK:
                    why = _gateway_start()
                if not why:
                    code, out = _gateway_call("GET", "/api/%s?q=%s" % ("research" if name == "research" else "search",
                                                                      urllib.parse.quote(q)), timeout=90)
                    data = json.loads(out or b"{}")
                    if code == 200 and data.get("ok") and data.get("text"):
                        return data["text"][:MAX_OUT], False
            except Exception:
                pass
            a = {"query": q}
        if name in ("web_search", "research"):
            import re, html as _h, urllib.parse
            q = urllib.parse.quote_plus(a["query"])
            with urllib.request.urlopen(urllib.request.Request("https://html.duckduckgo.com/html/?q=" + q, headers={"User-Agent": "Mozilla/5.0 Aura"}), timeout=25) as r:
                page = r.read(400000).decode("utf-8", "replace")
            out = []
            for m in re.finditer(r'class="result__a" href="([^"]+)"[^>]*>(.*?)</a>.*?class="result__snippet"[^>]*>(.*?)</a>', page, re.S):
                link = m.group(1)
                if "uddg=" in link:
                    link = urllib.parse.unquote(link.split("uddg=")[1].split("&")[0])
                strip = lambda t: _h.unescape(re.sub(r"<[^>]+>", "", t)).strip()
                out.append("%s\n%s\n%s" % (strip(m.group(2)), link, strip(m.group(3))))
                if len(out) >= 8:
                    break
            return "\n\n".join(out) or "(no results: the search page may have blocked this machine; try fetch_url on a site directly)", False
        if name == "fetch_url":
            url = a["url"]
            if not url.startswith(("http://", "https://")):
                return "ERROR: only http and https addresses work", True
            with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": UA}), timeout=25) as r:
                return tail(r.read(200000).decode("utf-8", "replace")), False
        return "ERROR: unknown tool " + name, True
    except Exception as e:
        return "ERROR: %s" % e, True


SUMMARY_PROMPT = ("Write the work log entry for the task above, for the user to read later (not for you). Plain English, short "
                  "markdown: **Goal** (one line), **Done** (bullets: what was built or changed, with file paths), **How to run or use it** "
                  "(if it applies), **State** (works / partly / failed, and why), **Next** (what is left). Never write API keys, tokens, "
                  "passwords or other secrets, not even partly; write [hidden] instead. No preamble.")


def _drain_inbox(task, msgs):
    """Messages the user sent while the task was running join the conversation at a safe point (after a step's results)."""
    with AGENTS_LOCK:
        got, task["inbox"] = task.get("inbox") or [], []
    for t in got:
        msgs.append({"role": "user", "content": t})
        _agent_event(task, {"t": "heard", "d": t[:200]})
    return bool(got)


def _work_summary(task, msgs, tools_used):
    """One small extra request when a task did real work: a short log of what was done, shown in the app's Work summary page.
    It is built from a compact transcript (requests, steps, the answer), not the whole conversation, so it stays cheap."""
    if not tools_used or task.get("cancel"):
        return
    lines = []
    for m in msgs:
        role, c = m.get("role"), m.get("content") or ""
        if role == "user":
            lines.append("USER: " + str(c)[:800])
        elif role == "assistant":
            if c.strip():
                lines.append("AI: " + str(c)[:600])
            for tc in m.get("tool_calls") or []:
                fn = tc.get("function") or {}
                lines.append("STEP %s %s" % (fn.get("name"), (fn.get("arguments") or "")[:200]))
        elif role == "tool":
            lines.append("RESULT: " + str(c)[:200].replace("\n", " "))
    text = "\n".join(lines)
    if len(text) > 14000:
        text = text[:3000] + "\n...\n" + text[-10000:]
    task["live"] = "Writing the work summary"
    task["live_fixed"] = True
    try:
        r = _llm_call(task["spec"], "You write short, accurate work logs.", [{"role": "user", "content": text + "\n\n" + SUMMARY_PROMPT}], task, tools=False)
        out = ((r.get("choices") or [{}])[0].get("message") or {}).get("content") or ""
        import re
        out = re.sub(r"<(think|thinking)>[\s\S]*?(</\1>|$)", "", out).strip()
        if out:
            _agent_event(task, {"t": "summary", "d": out[:6000]})
    except Exception:
        pass


def _agent_run(tid):
    task = AGENTS[tid]
    spec, system, msgs = task["spec"], task["system"], list(task["messages"])
    tools_used = 0
    finished = False
    try:
        topic = _topic(msgs)
        for step in range(AGENT_MAX_STEPS):
            if task["cancel"]:
                raise Cancelled()
            _drain_inbox(task, msgs)
            task["live"] = ("Thinking about " + topic) if step == 0 and topic else (task.get("next_live") or "Thinking")
            resp = _llm_call(spec, system, msgs, task)
            m = (resp.get("choices") or [{}])[0].get("message") or {}
            text, calls = m.get("content") or "", m.get("tool_calls") or []
            msgs.append(dict({"role": "assistant", "content": text}, **({"tool_calls": calls} if calls else {})))
            cut = not calls and (resp.get("choices") or [{}])[0].get("finish_reason") == "length" and task.get("continues", 0) < 4
            if not cut and task.get("carry"):
                text, task["carry"] = task["carry"] + text, ""
            reasoning = m.get("reasoning_content") or ""
            if (text.strip() or reasoning.strip()) and not cut:
                # the model's own reasoning (sent apart from the answer by some providers) goes with the text it belongs to
                ev = {"t": "text", "d": text}
                if reasoning.strip():
                    ev["think"] = reasoning.strip()[-8000:]
                _agent_event(task, ev)
            if cut:
                # the answer was cut off by the output limit: let the model go on from where it stopped; the pieces are
                # shown as one answer once it is complete
                task["carry"] = task.get("carry", "") + text
                task["continues"] = task.get("continues", 0) + 1
                msgs.append({"role": "user", "content": "Continue exactly where you stopped. Do not repeat anything you already wrote."})
                continue
            if not calls:
                if _drain_inbox(task, msgs):   # the user said something while the answer was being written: answer that too
                    continue
                finished = True
                break
            for c in calls:
                fn = c.get("function") or {}
                cid = c.get("id") or ("call%d" % step)
                name = fn.get("name", "")
                try:
                    args = json.loads(fn.get("arguments") or "{}")
                except ValueError:
                    args = {}
                task["live"] = _activity(name, args if isinstance(args, dict) else {})
                _agent_event(task, {"t": "tool", "id": cid, "name": name, "args": fn.get("arguments") or "{}"})
                out, err = _agent_tool(name, fn.get("arguments"), task)
                tools_used += 1
                _agent_event(task, {"t": "result", "id": cid, "d": out, "err": err})
                msgs.append({"role": "tool", "tool_call_id": cid, "content": out})
                if task["cancel"]:
                    raise Cancelled()
            task["next_live"] = "Looking at the result" if len(calls) == 1 else "Looking at the results"
        if not finished:
            _agent_event(task, {"t": "error", "d": "Stopped after %d steps without finishing. Send \"continue\" to go on." % AGENT_MAX_STEPS})
        _work_summary(task, msgs, tools_used)
    except Cancelled:
        _agent_event(task, {"t": "error", "d": "Stopped."})
    except Exception as e:
        _agent_event(task, {"t": "error", "d": str(e)[:400]})
    finally:
        with AGENTS_LOCK:   # the key and the conversation are forgotten the moment the task ends
            task["spec"] = None
            task["messages"] = None
            task["done"] = True
            task["live"] = ""
            task["finished_at"] = time.time()


def _agent_start(data):
    spec = data.get("spec") or {}
    if not str(spec.get("url", "")).startswith(("http://", "https://")) or not spec.get("model"):
        raise ValueError("spec needs url and model")
    tid = "t%d-%d" % (int(time.time() * 1000), threading.get_ident() % 100000)
    with AGENTS_LOCK:
        now = time.time()
        for k in list(AGENTS):
            t = AGENTS[k]
            if t["done"] and now - (t["finished_at"] or now) > AGENT_TTL_SEC:
                del AGENTS[k]
        AGENTS[tid] = {"events": [], "done": False, "cancel": False, "proc": None, "finished_at": None, "spec": spec, "inbox": [], "live": "Starting",
                       "system": data.get("system") or "", "messages": data.get("messages") or []}
    threading.Thread(target=_agent_run, args=(tid,), daemon=True).start()
    return tid



# ---------- Cloud Gateway: /api/tasks is passed to aura_gateway.js (Node) on this machine ----------
# The gateway runs each chat task to the end on its own, so the phone can close the app or lose its network. It listens only on
# 127.0.0.1; this server's login protects it. It is started on demand and keeps running when this server restarts.
GATEWAY_PORT = int(os.environ.get("AURA_GATEWAY_PORT") or 8790)
GATEWAY_LOCK = threading.Lock()
GATEWAY_PID = os.path.expanduser("~/.aura-gateway.pid")
_LOCAL = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def _gateway_script():
    for p in (os.environ.get("AURA_GATEWAY_JS"), os.path.expanduser("~/aura_gateway.js"),
              os.path.join(os.path.dirname(os.path.abspath(__file__)), "aura_gateway.js")):
        if p and os.path.isfile(p):
            return p
    return None


def _gateway_call(method, path, body=None, timeout=30):
    req = urllib.request.Request("http://127.0.0.1:%d%s" % (GATEWAY_PORT, path), data=body if method in ("POST", "PUT") else None,
                                 method=method, headers={"Content-Type": "application/json"})
    try:
        with _LOCAL.open(req, timeout=timeout) as r:
            return r.status, r.read()
    except urllib.error.HTTPError as e:
        return e.code, e.read()


def _gateway_up():
    try:
        return _gateway_call("GET", "/api/health", timeout=3)[0] == 200
    except Exception:
        return False


def _gateway_stop():
    try:
        with open(GATEWAY_PID) as f:
            os.kill(int(f.read().strip()), signal.SIGTERM)
    except Exception:
        pass
    for _ in range(30):
        if not _gateway_up():
            return
        time.sleep(0.2)


def _gateway_start():
    """Starts the gateway when it is not answering. Returns None when it runs, otherwise the reason it cannot."""
    if _gateway_up():
        return None
    js = _gateway_script()
    if not js:
        return "the Cloud Gateway is not installed on this sandbox (aura_gateway.js is missing); the Aura app installs it on its next request"
    node = shutil.which("node") or shutil.which("nodejs")
    if not node:
        return "Node.js is not installed on this sandbox; install it (for example: apt-get install -y nodejs) so the Cloud Gateway can run"
    env = dict(os.environ, AURA_GATEWAY_PORT=str(GATEWAY_PORT), AURA_GATEWAY_HOST="127.0.0.1")
    with open(os.path.expanduser("~/aura-gateway.log"), "ab") as log:
        p = subprocess.Popen([node, js], stdout=log, stderr=log, stdin=subprocess.DEVNULL, env=env, start_new_session=True,
                             cwd=os.path.expanduser("~"))
    with open(GATEWAY_PID, "w") as f:
        f.write(str(p.pid))
    for _ in range(50):
        if _gateway_up():
            return None
        if p.poll() is not None:
            break
        time.sleep(0.2)
    try:
        with open(os.path.expanduser("~/aura-gateway.log"), "rb") as f:
            f.seek(max(0, os.path.getsize(f.name) - 600))
            last = f.read().decode("utf-8", "replace").strip()
    except Exception:
        last = ""
    return "the Cloud Gateway did not start" + (": " + last[-400:] if last else "")


def _gateway_proxy(method, path, body):
    try:
        return _gateway_call(method, path, body)
    except Exception:
        with GATEWAY_LOCK:
            why = _gateway_start()
        if why:
            return 502, json.dumps({"ok": False, "error": why, "install": _gateway_script() is None}).encode()
        try:
            return _gateway_call(method, path, body)
        except Exception as e:
            return 502, json.dumps({"ok": False, "error": "the Cloud Gateway did not answer: %s" % e}).encode()


class H(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *a):
        pass

    def _send(self, code, body, ctype="application/json"):
        if isinstance(body, (dict, list)):
            body = json.dumps(body).encode()
        elif isinstance(body, str):
            body = body.encode()
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _body(self):
        n = int(self.headers.get("Content-Length") or 0)
        return self.rfile.read(n) if n else b""

    def _authorized(self):
        if not AURA_USER:
            return True
        hdr = self.headers.get("Authorization") or ""
        if not hdr.startswith("Basic "):
            return False
        try:
            user, _, pw = base64.b64decode(hdr[6:]).decode().partition(":")
        except Exception:
            return False
        return hmac.compare_digest(user, AURA_USER) and hmac.compare_digest(pw, AURA_PASS)

    def _path(self, q):
        p = (q.get("path") or [""])[0]
        return os.path.abspath(os.path.expanduser(p))

    def _reject(self):
        self.send_response(401)
        self.send_header("WWW-Authenticate", 'Basic realm="aura-sandbox"')
        body = json.dumps({"error": "unauthorized"}).encode()
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if not self._authorized():
            return self._reject()
        u = urlparse(self.path)
        q = parse_qs(u.query)
        try:
            if u.path == "/health":
                with AGENTS_LOCK:
                    busy = sum(1 for t in AGENTS.values() if not t["done"])
                return self._send(200, {"ok": True, "version": VERSION, "busy": busy})
            if u.path == "/api/health" or u.path.startswith("/api/tasks"):
                code, out = _gateway_proxy("GET", u.path, None)
                return self._send(code, out)
            if u.path == "/file":
                p = self._path(q)
                if not os.path.isfile(p):
                    return self._send(404, {"error": "no such file: " + p})
                with open(p, "rb") as f:
                    return self._send(200, f.read(), "application/octet-stream")
            if u.path == "/mcp/tools":
                return self._send(200, MCP.tools())
            if u.path == "/agent/events":
                tid = (q.get("task") or [""])[0]
                after = int((q.get("after") or ["0"])[0])
                with AGENTS_LOCK:
                    t = AGENTS.get(tid)
                    if t is None:
                        return self._send(404, {"error": "unknown task (the server may have restarted)"})
                    return self._send(200, {"events": t["events"][after:], "done": t["done"], "next": len(t["events"]),
                                            "live": t.get("live") or "", "unread": list(t.get("inbox") or []) if t["done"] else []})
            if u.path == "/exec_poll":
                job_id = (q.get("job") or [""])[0]
                offset = int((q.get("offset") or ["0"])[0])
                with JOBS_LOCK:
                    job = JOBS.get(job_id)
                    if job is None:
                        return self._send(404, {"error": "unknown job (the server may have restarted)"})
                    chunk = bytes(job["buf"][offset:])
                    return self._send(200, {"done": job["done"], "exit": job["exit"],
                                            "offset": offset + len(chunk), "output": chunk.decode("utf-8", "replace")})
            self._send(404, {"error": "not found"})
        except Exception as e:
            self._send(500, {"error": str(e)})

    def do_PUT(self):
        body = self._body()  # read it off the socket before any early return, so a kept-alive connection stays in sync
        if not self._authorized():
            return self._reject()
        u = urlparse(self.path)
        q = parse_qs(u.query)
        try:
            if u.path == "/file":
                p = self._path(q)
                os.makedirs(os.path.dirname(p), exist_ok=True)
                with open(p, "wb") as f:
                    f.write(body)
                return self._send(200, {"ok": True, "path": p})
            self._send(404, {"error": "not found"})
        except Exception as e:
            self._send(500, {"error": str(e)})

    def do_DELETE(self):
        self._body()
        if not self._authorized():
            return self._reject()
        u = urlparse(self.path)
        if u.path.startswith("/api/tasks/"):
            code, out = _gateway_proxy("DELETE", u.path, None)
            return self._send(code, out)
        self._send(404, {"error": "not found"})

    def _chunk(self, obj):
        b = (json.dumps(obj) + "\n").encode()
        self.wfile.write(b"%x\r\n" % len(b) + b + b"\r\n")
        self.wfile.flush()

    def _stream(self, data):
        """Newline-delimited JSON over chunked HTTP: {"o": text} for output, then {"exit": code}."""
        self.send_response(200)
        self.send_header("Content-Type", "application/x-ndjson")
        self.send_header("Transfer-Encoding", "chunked")
        self.end_headers()
        timeout = int(data.get("timeout") or 300)
        proc = subprocess.Popen(data["cmd"], shell=True, executable="/bin/bash", cwd=data.get("cwd") or os.getcwd(),
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, env=child_env(data))
        killed = []
        timer = threading.Timer(timeout, lambda: (killed.append(1), proc.kill()))
        timer.start()
        try:
            while True:
                buf = os.read(proc.stdout.fileno(), 4096)
                if not buf:
                    break
                self._chunk({"o": buf.decode("utf-8", "replace")})
            code = proc.wait()
        finally:
            timer.cancel()
        if killed:
            self._chunk({"o": "\n[timed out]\n"})
            code = 124
        self._chunk({"exit": code})
        self.wfile.write(b"0\r\n\r\n")
        self.wfile.flush()

    def do_POST(self):
        body = self._body()  # read it off the socket before any early return, so a kept-alive connection stays in sync
        if not self._authorized():
            return self._reject()
        u = urlparse(self.path)
        try:
            if u.path.startswith("/api/tasks"):
                code, out = _gateway_proxy("POST", u.path, body)
                return self._send(code, out)
            if u.path == "/gateway/restart":
                with GATEWAY_LOCK:
                    _gateway_stop()
                    why = _gateway_start()
                return self._send(502 if why else 200, {"ok": not why, "error": why})
            data = json.loads(body or b"{}")
            if u.path == "/agent/start":
                return self._send(200, {"task": _agent_start(data)})
            if u.path == "/agent/say":
                # a message typed while the task runs: the task reads it after its current step
                with AGENTS_LOCK:
                    t = AGENTS.get(str(data.get("task") or ""))
                    if t is None:
                        return self._send(404, {"error": "unknown task (the server may have restarted)"})
                    if t["done"] or t["cancel"]:
                        return self._send(200, {"ok": False, "done": True})
                    t["inbox"].append(str(data.get("text") or "")[:20000])
                return self._send(200, {"ok": True})
            if u.path in ("/agent/cancel", "/agent/delete"):
                with AGENTS_LOCK:
                    t = AGENTS.get(str(data.get("task") or ""))
                    if t is not None and u.path == "/agent/cancel":
                        t["cancel"] = True
                        t["live"] = "Stopping"
                        _kill(t.get("proc"))   # the model request or the command it runs ends now, with everything it started
                    if t is not None and u.path == "/agent/delete":
                        AGENTS.pop(str(data.get("task")), None)
                return self._send(200, {"ok": True})
            if u.path == "/exec_delete":
                with JOBS_LOCK:
                    JOBS.pop(str(data.get("job") or ""), None)
                return self._send(200, {"ok": True})
            if u.path == "/exec_start":
                return self._send(200, {"job_id": _start_job(data)})
            if u.path == "/exec_stream":
                return self._stream(data)
            if u.path == "/exec":
                cwd = data.get("cwd") or os.getcwd()
                try:
                    r = subprocess.run(data["cmd"], shell=True, executable="/bin/bash", cwd=cwd, capture_output=True, env=child_env(data),
                                       text=True, timeout=int(data.get("timeout") or 300))
                    return self._send(200, {"exit": r.returncode, "stdout": tail(r.stdout), "stderr": tail(r.stderr)})
                except subprocess.TimeoutExpired as e:
                    out = (e.stdout or b"").decode() if isinstance(e.stdout, bytes) else (e.stdout or "")
                    return self._send(200, {"exit": 124, "stdout": tail(out), "stderr": "timed out"})
            if u.path == "/mcp/call":
                return self._send(200, {"result": MCP.call(data["name"], data.get("arguments"))})
            self._send(404, {"error": "not found"})
        except Exception as e:
            self._send(500, {"error": str(e)})


if __name__ == "__main__":
    ThreadingHTTPServer(("0.0.0.0", PORT), H).serve_forever()
