# The sandbox uses the user's MCP servers and image generator itself (window mode): a real exec_server runs a task whose scripted
# model calls tools of a Streamable HTTP MCP server, of an older SSE one, of one the sandbox cannot reach (the phone runs that one),
# and makes two pictures (the user's own generator, then the free one when that generator refuses). Prints one JSON line.
# Usage: python3 window_mcp_check.py <dir with exec_server.py>
import base64, json, os, queue, socket, subprocess, sys, threading, time, urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

d = sys.argv[1]
SB = os.path.join(d, "sandbox-home")
os.makedirs(SB, exist_ok=True)
TOKEN, IMG_KEY = "mcp-secret-token-123", "img-key-4567890"
PNG = base64.b64decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==")
JPEG = b"\xff\xd8\xff\xe0" + b"\0" * 300 + b"\xff\xd9"
seen = {"auth": [], "sessions": [], "img_auth": [], "pollinations": [], "tools": []}


def free_port():
    s = socket.socket(); s.bind(("127.0.0.1", 0)); p = s.getsockname()[1]; s.close(); return p


class Srv(BaseHTTPRequestHandler):
    """a Streamable HTTP MCP server (/mcp, with a session and a token), an older SSE one (/sse + /messages) and an image API"""
    protocol_version = "HTTP/1.1"
    streams = {}

    def log_message(self, *a): pass

    def _send(self, code, body=b"", ctype="application/json", extra=None):
        self.send_response(code)
        self.send_header("Content-Type", ctype); self.send_header("Content-Length", str(len(body)))
        for k, v in (extra or {}).items():
            self.send_header(k, v)
        self.end_headers(); self.wfile.write(body)

    def do_GET(self):
        if self.path.startswith("/prompt/"):   # the free generator
            seen["pollinations"].append(self.path)
            if len(seen["pollinations"]) == 1:   # its free limit: one picture every 45 seconds, it says how long to wait
                return self._send(402, json.dumps({"status": 402, "error": {"code": "FREE_LIMIT", "message": "Free limit reached: 1 image every 45 seconds per network. Retry after 1s, or get unlimited images with a key"}}).encode())
            return self._send(200, JPEG, "image/jpeg")
        if self.path != "/sse":
            return self._send(404)
        self.send_response(200); self.send_header("Content-Type", "text/event-stream"); self.send_header("Cache-Control", "no-cache"); self.end_headers()
        q = queue.Queue(); Srv.streams["1"] = q
        self.wfile.write(b"event: endpoint\ndata: /messages?sid=1\n\n"); self.wfile.flush()
        while True:
            try:
                msg = q.get(timeout=20)
            except queue.Empty:
                msg = None
            try:
                self.wfile.write((("event: message\ndata: " + json.dumps(msg)) if msg else ": ping").encode() + b"\n\n"); self.wfile.flush()
            except OSError:
                return

    def do_POST(self):
        b = json.loads(self.rfile.read(int(self.headers.get("Content-Length") or 0)) or b"{}")
        if self.path.startswith("/v1/images/generations"):
            seen["img_auth"].append(self.headers.get("Authorization"))
            if "fallback" in b.get("prompt", ""):
                return self._send(401, b'{"error":{"message":"bad key"}}')
            return self._send(200, json.dumps({"data": [{"b64_json": base64.b64encode(PNG).decode()}]}).encode())
        if self.path.startswith("/messages"):   # the older SSE transport: the answer goes on the stream
            self._send(202)
            if "id" in b:
                m = b["method"]
                res = {"protocolVersion": "2024-11-05", "capabilities": {"tools": {}}, "serverInfo": {"name": "legacy"}} if m == "initialize" else \
                    {"tools": [{"name": "echo", "description": "Say it back", "inputSchema": {"type": "object", "properties": {"text": {"type": "string"}}}}]} if m == "tools/list" else \
                    {"content": [{"type": "text", "text": "echo: " + b["params"]["arguments"].get("text", "")}]}
                Srv.streams["1"].put({"jsonrpc": "2.0", "id": b["id"], "result": res})
            return
        if self.path != "/mcp":
            return self._send(404)
        seen["auth"].append(self.headers.get("Authorization"))
        if self.headers.get("Authorization") != "Bearer " + TOKEN:
            return self._send(401, b'{"error":"no"}')
        m = b.get("method")
        if m == "initialize":
            return self._send(200, json.dumps({"jsonrpc": "2.0", "id": b["id"], "result": {"protocolVersion": "2025-06-18", "capabilities": {"tools": {}}, "serverInfo": {"name": "docs"}}}).encode(),
                              extra={"Mcp-Session-Id": "sess-1"})
        seen["sessions"].append(self.headers.get("Mcp-Session-Id"))
        if "id" not in b:
            return self._send(202)
        if m == "tools/list":   # answered as a short event stream, as many servers do
            res = {"tools": [{"name": "search-docs", "description": "Search the docs", "inputSchema": {"type": "object", "properties": {"query": {"type": "string"}}}},
                             {"name": "get_page", "description": "Read a page", "inputSchema": {"type": "object", "properties": {"id": {"type": "string"}}}}]}
            return self._send(200, ("event: message\ndata: " + json.dumps({"jsonrpc": "2.0", "id": b["id"], "result": res}) + "\n\n").encode(), "text/event-stream")
        if m == "tools/call":
            q = b["params"]["arguments"].get("query", "")
            text = "found 3 docs for %s (served with %s)" % (q, self.headers.get("Authorization"))
            return self._send(200, json.dumps({"jsonrpc": "2.0", "id": b["id"], "result": {"content": [{"type": "text", "text": text}]}}).encode())
        self._send(200, json.dumps({"jsonrpc": "2.0", "id": b["id"], "error": {"code": -32601, "message": "no such method"}}).encode())


srv = ThreadingHTTPServer(("127.0.0.1", free_port()), Srv)
srv.daemon_threads = True
threading.Thread(target=srv.serve_forever, daemon=True).start()
BASE = "http://127.0.0.1:%d" % srv.server_address[1]

SCRIPT = [
    ("mcp__docs_hub__search_docs", {"query": "godot export"}),
    ("mcp__legacy__echo", {"text": "hello"}),
    ("mcp__offline_tools__ping", {}),
    ("generate_image", {"prompt": "a red game icon", "width": 256, "height": 256, "filename": "icons/icon.png"}),
    ("generate_image", {"prompt": "fallback picture of a tree", "width": 64, "height": 64}),
]


class M(BaseHTTPRequestHandler):
    def log_message(self, *a): pass

    def do_POST(self):
        b = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        self.send_response(200); self.send_header("Content-Type", "text/event-stream"); self.end_headers()

        def send(delta, fin=None):
            self.wfile.write(("data: " + json.dumps({"choices": [{"delta": delta, "finish_reason": fin}]}) + "\n\n").encode()); self.wfile.flush()
        if "tools" not in b:
            send({"content": "**Goal** test"}, "stop"); self.wfile.write(b"data: [DONE]\n\n"); return
        seen["tools"] = [t["function"]["name"] for t in b.get("tools") or []]
        seen["system"] = b["messages"][0]["content"] if b["messages"] and b["messages"][0]["role"] == "system" else ""
        n = len([m for m in b["messages"] if m["role"] == "tool"])
        if n < len(SCRIPT):
            name, args = SCRIPT[n]
            send({"tool_calls": [{"index": 0, "id": "c%d" % n, "function": {"name": name, "arguments": json.dumps(args)}}]}, "tool_calls")
        else:
            send({"content": "All done."}, "stop")
        self.wfile.write(b"data: [DONE]\n\n")


model = ThreadingHTTPServer(("127.0.0.1", free_port()), M)
threading.Thread(target=model.serve_forever, daemon=True).start()
EP = free_port()
env = {k: v for k, v in os.environ.items() if not k.startswith("AURA_")}
env.update(HOME=SB, AURA_PORT=str(EP), AURA_POLLINATIONS_URL=BASE)
proc = subprocess.Popen([sys.executable, os.path.join(d, "exec_server.py")], cwd=SB, env=env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


def call(method, path, body=None):
    r = urllib.request.Request("http://127.0.0.1:%d%s" % (EP, path), data=None if body is None else json.dumps(body).encode(), method=method,
                               headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(r, timeout=30) as x:
        return json.loads(x.read())


PHONE = [{"type": "function", "function": {"name": n, "description": "[MCP server] x", "parameters": {"type": "object", "properties": {}}}}
         for n in ("mcp__docs_hub__search_docs", "mcp__offline_tools__ping")]
out = {}
try:
    for _ in range(60):
        try:
            call("GET", "/health"); break
        except Exception:
            time.sleep(0.2)
    st = call("POST", "/agent/start", {
        "spec": {"url": "http://127.0.0.1:%d/v1/chat/completions" % model.server_address[1], "model": "m", "headers": {}},
        "system": "s", "messages": [{"role": "user", "content": "use my tools"}], "chat": "chat1", "relay": True, "phone_tools": PHONE,
        "mcp": [{"name": "Docs Hub", "url": BASE + "/mcp", "headers": {"Authorization": "Bearer " + TOKEN, "Accept": "application/json"}},
                {"name": "Legacy", "url": BASE + "/sse", "headers": {}},
                {"name": "Offline Tools", "url": "http://127.0.0.1:%d/mcp" % free_port(), "headers": {}}],
        "image": {"name": "My Images", "base": BASE + "/v1", "key": IMG_KEY, "model": "img-1"}})
    tid, cur, evs, asks, lives, t0 = st["task"], 0, [], [], set(), time.time()
    while time.time() - t0 < 120:
        p = call("GET", "/agent/events?task=%s&after=%d" % (tid, cur))
        evs += p["events"]; cur = p["next"]; lives.add(p["live"])
        for a in p.get("asks") or []:
            if a["id"] not in [x["id"] for x in asks]:
                asks.append(a)
                call("POST", "/agent/llm_answer", {"task": tid, "id": a["id"], "code": 200, "text": "pong from the phone", "err": False})
        if p["done"]:
            break
        time.sleep(0.1)
    files = []
    for e in evs:
        f = e.get("file")
        if e["t"] == "result" and f:
            files.append({"name": f.get("name"), "size": f.get("size"), "head": open(f["path"], "rb").read(4).hex() if f.get("path") else ""})
    out = {"done": p["done"], "results": [e["d"] for e in evs if e["t"] == "result"], "errs": [e.get("err") for e in evs if e["t"] == "result"],
           "asks": [[a.get("kind"), a.get("name")] for a in asks], "tools": seen["tools"], "files": files, "lives": sorted(x for x in lives if x),
           "auth_ok": all(x == "Bearer " + TOKEN for x in seen["auth"]) and len(seen["auth"]) >= 3,
           "sessions": sorted(set(x or "" for x in seen["sessions"])), "img_auth": seen["img_auth"], "pollinations": len(seen["pollinations"]),
           "note": "could not be reached from this machine: Offline Tools" in seen.get("system", ""),
           "saved": sorted(os.path.relpath(os.path.join(r, n), os.path.join(SB, "aura-work")) for r, _, fs in os.walk(os.path.join(SB, "aura-work")) for n in fs)}
finally:
    proc.kill(); model.shutdown(); srv.shutdown()
print(json.dumps(out))
