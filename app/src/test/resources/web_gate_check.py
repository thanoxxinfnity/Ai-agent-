# The test before a hand-over, end to end: the real exec_server.py, a scripted fake model and, when this machine has one, a real browser.
# GAME: a game with bugs is refused with the whole list, the repaired one is given. STUCK: a game that stays broken is given after two
# refusals, with a note. ART: a page written into the answer is tried before it is shown. CODE: changed code is not called done before
# something ran. RAN: code that was run is not asked about. TALK: small talk and text files are left alone.
# Prints one JSON line. Usage: python3 web_gate_check.py <dir with exec_server.py>
import base64, json, os, socket, subprocess, sys, time, threading, urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

HEAD = '<!doctype html><html><head><meta name="viewport" content="width=device-width"></head><body><h1>Hi</h1><button id="a">Play</button>'
BAD = HEAD + '<button>Settings</button><script>a.onclick = () => shop.open()</script></body></html>'
GOOD = HEAD + '<script>let n = 0; a.onclick = () => { n++; a.title = n }</script></body></html>'
calls, asked = {}, {}


def free_port():
    s = socket.socket(); s.bind(("127.0.0.1", 0)); p = s.getsockname()[1]; s.close(); return p


def play(task, n, last):
    w = os.path.join(sys.argv[1], "aura-work")
    f = os.path.join(w, task.lower() + ".html")
    write = lambda p, t: ("write_file", {"path": p, "content": t})
    if task == "GAME":
        return [write(f, BAD), ("send_file", {"path": f}), write(f, GOOD), ("send_file", {"path": f}), "Your game is ready."][n]
    if task == "STUCK":
        return ([write(f, BAD)] + [("send_file", {"path": f})] * 3 + ["It still has bugs."])[n]
    if task == "ART":
        return ['Done. <artifact title="Game" type="html">%s</artifact>' % BAD, 'Here. <artifact title="Game" type="html">%s</artifact>' % GOOD][n]
    if task == "CODE":
        p = os.path.join(w, "sum.py")
        return [write(p, "print(1 + 1)\n"), "It is all done.", ("bash", {"command": "python3 %s" % p}), "Done, I ran it: it prints 2."][n]
    if task == "RAN":
        p = os.path.join(w, "ran.py")
        return [write(p, "print(3)\n"), ("bash", {"command": "cd %s && python3 ran.py" % w}), "It prints 3."][n]
    return [write(os.path.join(w, "notes.md"), "# Notes\n"), "I wrote your notes."][n]


class H(BaseHTTPRequestHandler):
    def log_message(self, *a): pass

    def do_POST(self):
        b = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        msgs = b["messages"]
        self.send_response(200); self.send_header("Content-Type", "text/event-stream"); self.end_headers()
        if "tools" not in b:
            step = "**Goal** test"
        else:
            task = next(m["content"] for m in msgs if m["role"] == "user").split("TASK-")[1].split()[0]
            n = sum(1 for m in msgs if m["role"] == "assistant")
            calls[task] = calls.get(task, 0) + 1
            asked[task] = [m["content"] for m in msgs if m["role"] == "user" and "[Zauric test]" in str(m["content"])]
            step = play(task, n, msgs[-1])
        d = {"content": step} if isinstance(step, str) else {"tool_calls": [{"index": 0, "id": "c%d" % len(msgs), "function": {"name": step[0], "arguments": json.dumps(step[1])}}]}
        self.wfile.write(("data: " + json.dumps({"choices": [{"delta": d, "finish_reason": "stop" if isinstance(step, str) else "tool_calls"}]}) + "\n\ndata: [DONE]\n\n").encode())


model = ThreadingHTTPServer(("127.0.0.1", 0), H); threading.Thread(target=model.serve_forever, daemon=True).start()
PORT = free_port()
env = dict(os.environ, HOME=sys.argv[1], AURA_PORT=str(PORT), AURA_HOST="127.0.0.1", AURA_WEB_SECONDS="3", AURA_USER="u", AURA_PASS="p-gate-123")
srv = subprocess.Popen([sys.executable, os.path.join(sys.argv[1], "exec_server.py")], env=env, cwd=sys.argv[1], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


def req(path, body=None):
    r = urllib.request.Request("http://127.0.0.1:%d%s" % (PORT, path), data=None if body is None else json.dumps(body).encode(), headers=AUTH)
    with urllib.request.urlopen(r, timeout=30) as x:
        return json.loads(x.read())


def run(t):
    spec = {"url": "http://127.0.0.1:%d/v1/chat/completions" % model.server_address[1], "model": "m"}
    tid = req("/agent/start", {"spec": spec, "system": "s", "messages": [{"role": "user", "content": "TASK-%s go" % t}], "chat": t})["task"]
    cur, evs, end = 0, [], time.time() + 120
    while time.time() < end:
        p = req("/agent/events?task=%s&after=%d" % (tid, cur))
        evs += p["events"]; cur = p["next"]
        if p["done"]:
            break
        time.sleep(0.2)
    out[t] = {"calls": calls.get(t, 0), "asked": asked.get(t, []), "texts": [e["d"] for e in evs if e["t"] == "text"], "errors": [e["d"] for e in evs if e["t"] == "error"],
              "sent": [e["d"] for e in evs if e["t"] == "result" and e.get("file")], "refused": [e["d"] for e in evs if e["t"] == "result" and e["d"].startswith("NOT handed over")]}


out, AUTH = {}, {"Content-Type": "application/json", "Authorization": "Basic " + base64.b64encode(b"u:p-gate-123").decode()}
try:
    for _ in range(100):
        try:
            req("/health"); break
        except Exception:
            time.sleep(0.1)
    ts = [threading.Thread(target=run, args=(t,)) for t in ("GAME", "STUCK", "ART", "CODE", "RAN", "TALK")]
    [t.start() for t in ts]; [t.join() for t in ts]
finally:
    srv.kill()
import importlib.util
spec = importlib.util.spec_from_file_location("server", os.path.join(sys.argv[1], "exec_server.py")); mod = importlib.util.module_from_spec(spec); spec.loader.exec_module(mod)
out["browser"] = bool(mod._browser_exe())
print(json.dumps(out))
