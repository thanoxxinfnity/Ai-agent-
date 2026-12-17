# Window mode, end to end against the real exec_server.py and a scripted fake model:
# - WATCH: the agent starts a watch and ends its turn; the moment the command prints, it is woken with the line and answers
# - FILE: send_file gives a file the phone can fetch (a kept copy), named in the result event
# - SAY: a message (with a photo) typed while a command runs reaches the model with the "answer and keep going" note; when the
#   model only answers, it is told to go on, and the work continues to the end
# - STOP: the user says stop mid-task; the model's "(nothing left)" after the go-on note never shows
# Prints one JSON line. Usage: python3 window_live_check.py <dir with exec_server.py>
import base64, json, os, socket, subprocess, sys, threading, time, urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer


def free_port():
    s = socket.socket(); s.bind(("127.0.0.1", 0)); p = s.getsockname()[1]; s.close(); return p


PORT = free_port()
seen = {"say_content": None, "watch_msg": None, "go_on": {}}


def text_of(c):
    if isinstance(c, list):
        return " ".join(p.get("text", "") for p in c if isinstance(p, dict))
    return c or ""


class H(BaseHTTPRequestHandler):
    def log_message(self, *a): pass

    def do_POST(self):
        b = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        msgs = b["messages"]
        self.send_response(200); self.send_header("Content-Type", "text/event-stream"); self.end_headers()

        def send(delta, fin=None):
            self.wfile.write(("data: " + json.dumps({"choices": [{"delta": delta, "finish_reason": fin}]}) + "\n\n").encode()); self.wfile.flush()

        def say(t):
            send({"content": t}, "stop"); self.wfile.write(b"data: [DONE]\n\n")

        def call(name, args):
            send({"tool_calls": [{"index": 0, "id": "c%d" % len(msgs), "function": {"name": name, "arguments": json.dumps(args)}}]}, "tool_calls")
            self.wfile.write(b"data: [DONE]\n\n")

        if "tools" not in b:
            return say("**Goal** test")
        first = text_of(next(m["content"] for m in msgs if m["role"] == "user"))
        task = first.split("TASK-")[1].split()[0]
        last = msgs[-1]
        lt = text_of(last.get("content"))
        if task == "WATCH":
            if last["role"] == "user" and lt.startswith("[watch"):
                seen["watch_msg"] = lt
                return say("The build is done.")
            if last["role"] == "tool":
                return say("I will tell you when the build is done.")
            return call("watch", {"command": "sleep 3; echo BUILD DONE", "description": "the build", "timeout_minutes": 2})
        if task == "FILE":
            n = sum(1 for m in msgs if m["role"] == "tool")
            if n == 0:
                return call("bash", {"command": "mkdir -p out && printf 'hello apk' > out/app.apk && echo made"})
            if n == 1:
                return call("send_file", {"path": "out/app.apk", "name": "MyApp.apk"})
            return say("Here it is.")
        if task in ("SAY", "STOP"):
            if last["role"] == "user" and "while you were working" in lt:
                if task == "SAY":
                    seen["say_content"] = last["content"]
                return say("It is noon." if task == "SAY" else "OK, stopping.")
            if last["role"] == "user" and "Now go on with the task" in lt:
                seen["go_on"][task] = True
                return call("bash", {"command": "echo step2"}) if task == "SAY" else say("(nothing left)")
            if last["role"] == "tool" and "step2" in lt:
                return say("All done")
            if last["role"] == "user":
                return call("bash", {"command": "sleep 3; echo step1"})
            return say("unexpected")
        say("?")


srv_mock = ThreadingHTTPServer(("127.0.0.1", PORT), H)
threading.Thread(target=srv_mock.serve_forever, daemon=True).start()
EP = free_port()
d = sys.argv[1]
home = os.path.join(d, "home"); os.makedirs(home, exist_ok=True)
env = dict(os.environ, HOME=home, AURA_PORT=str(EP), AURA_USER="u", AURA_PASS="p-live-123")
srv = subprocess.Popen([sys.executable, os.path.join(d, "exec_server.py")], env=env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
AUTH = "Basic " + base64.b64encode(b"u:p-live-123").decode()


def req(method, path, body=None, raw=False):
    r = urllib.request.Request("http://127.0.0.1:%d%s" % (EP, path), data=None if body is None else json.dumps(body).encode(), method=method,
                               headers={"Content-Type": "application/json", "Authorization": AUTH})
    with urllib.request.urlopen(r, timeout=30) as x:
        data = x.read()
        return data if raw else json.loads(data)


def start(name):
    spec = {"url": "http://127.0.0.1:%d/v1/chat/completions" % PORT, "model": "m"}
    return req("POST", "/agent/start", {"spec": spec, "system": "s", "messages": [{"role": "user", "content": "TASK-" + name + " go"}], "chat": name})["task"]


def collect(tid, limit=40):
    cur, evs, t0 = 0, [], time.time()
    while time.time() - t0 < limit:
        p = req("GET", "/agent/events?task=%s&after=%d" % (tid, cur))
        evs += p["events"]; cur = p["next"]
        if p["done"]:
            return evs, True
        time.sleep(0.2)
    return evs, False


out = {}
try:
    for _ in range(50):
        try:
            req("GET", "/health"); break
        except Exception:
            time.sleep(0.2)
    # WATCH
    evs, done = collect(start("WATCH"))
    out["watch"] = {"done": done, "texts": [e["d"] for e in evs if e["t"] == "text"], "watch_events": [e["d"] for e in evs if e["t"] == "watch"],
                    "msg": seen["watch_msg"]}
    # FILE
    evs, done = collect(start("FILE"))
    f = next((e.get("file") for e in evs if e["t"] == "result" and e.get("file")), None)
    got = req("GET", "/file?path=" + urllib.parse.quote(f["path"]), raw=True).decode() if f else None
    out["file"] = {"done": done, "file": f, "content": got, "texts": [e["d"] for e in evs if e["t"] == "text"]}
    # SAY, with a photo
    tid = start("SAY")
    time.sleep(1.2)
    photo = [{"type": "text", "text": "what time is it? and what is in this photo?"},
             {"type": "image_url", "image_url": {"url": "data:image/png;base64,iVBORw0KGgo="}}]
    said = req("POST", "/agent/say", {"task": tid, "text": "what time is it?", "content": photo})
    evs, done = collect(tid)
    out["say"] = {"ok": said.get("ok"), "done": done, "texts": [e["d"] for e in evs if e["t"] == "text"], "heard": [e["d"] for e in evs if e["t"] == "heard"],
                  "results": [e["d"] for e in evs if e["t"] == "result"], "content": seen["say_content"], "go_on": seen["go_on"].get("SAY", False)}
    # STOP
    tid = start("STOP")
    time.sleep(1.0)
    req("POST", "/agent/say", {"task": tid, "text": "stop please"})
    evs, done = collect(tid)
    out["stop"] = {"done": done, "texts": [e["d"] for e in evs if e["t"] == "text"], "go_on": seen["go_on"].get("STOP", False)}
finally:
    srv.kill(); srv_mock.shutdown()
print(json.dumps(out))
