#!/usr/bin/env python3
"""Aura exec server. Inside a GitHub Codespace this runs on a private forwarded port (GitHub authenticates every
request there), so no secret of its own is needed. Run on your own machine behind a tunnel (ngrok/cloudflared/...)
instead, and set AURA_USER + AURA_PASS so a guessed tunnel URL cannot run commands on it. VERSION is compared by
the app to decide on updates."""
VERSION = "5"

import base64, hmac, json, os, subprocess, sys, threading, time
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
                return self._send(200, {"ok": True, "version": VERSION})
            if u.path == "/file":
                p = self._path(q)
                if not os.path.isfile(p):
                    return self._send(404, {"error": "no such file: " + p})
                with open(p, "rb") as f:
                    return self._send(200, f.read(), "application/octet-stream")
            if u.path == "/mcp/tools":
                return self._send(200, MCP.tools())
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
            data = json.loads(body or b"{}")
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
