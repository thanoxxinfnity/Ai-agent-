# Window mode tools, end to end against a fake model and a fake GitHub: a background job (with the GitHub token hidden in its
# output), waiting for a line, git using the token without setup, waiting for an Actions run and reading its failed log (the
# signed log address gets no token), the release link, a skill, a scheduled check woken early by the user, and the nudge when
# the model writes a tool result itself. Prints one JSON line. Usage: python3 window_jobs_check.py <dir with exec_server.py>
import json, os, socket, subprocess, sys, threading, time, urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

def free_port():
    s = socket.socket(); s.bind(("127.0.0.1", 0)); p = s.getsockname()[1]; s.close(); return p

PORT = free_port()
state = {"run_polls": 0}
def step_calls(msgs):
    return [m for m in msgs if m["role"] == "tool"]
SCRIPT = [
    ("bash", {"command": "for i in 1 2 3; do echo tick $i; sleep 1; done; echo READY-$GH_TOKEN; sleep 60", "background": True}),
    ("job_output", {"id": "bg1", "wait_seconds": 20, "until": "READY"}),
    ("bash", {"command": "git config --get-all credential.https://github.com.helper | tail -1 | cut -c1-12; echo user=$GIT_AUTHOR_NAME"}),
    ("github_wait_run", {"repo": "o/r", "sha": "abc"}),
    ("github_latest_release", {"repo": "r"}),
    ("use_skill", {"name": "android-apk-ci"}),
    ("schedule_check", {"minutes": 1, "note": "check the site again"}),
]
class H(BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def j(self, code, obj, extra=None):
        b = json.dumps(obj).encode()
        self.send_response(code); self.send_header("Content-Type", "application/json"); self.send_header("Content-Length", str(len(b)))
        for k, v in (extra or {}).items(): self.send_header(k, v)
        self.end_headers(); self.wfile.write(b)
    def do_GET(self):
        p = self.path
        assert self.headers.get("Authorization") in ("Bearer ghs_TESTTOKEN123456", None), self.headers.get("Authorization")
        if p.startswith("/gh/user"): return self.j(200, {"login": "o"})
        if p.startswith("/gh/repos/o/r/actions/runs?"): return self.j(200, {"workflow_runs": [{"id": 6, "head_sha": "zzz", "status": "completed"}, {"id": 7, "name": "Android APK", "head_sha": "abc123", "status": "queued", "head_branch": "main"}]})
        if p == "/gh/repos/o/r/actions/runs/7":
            state["run_polls"] += 1
            done = state["run_polls"] >= 2
            return self.j(200, {"id": 7, "name": "Android APK", "status": "completed" if done else "in_progress", "conclusion": "failure" if done else None, "html_url": "https://github.com/o/r/actions/runs/7"})
        if p.startswith("/gh/repos/o/r/actions/runs/7/jobs"): return self.j(200, {"jobs": [{"id": 99, "name": "build", "conclusion": "failure", "steps": [{"name": "Build APK", "conclusion": "failure"}]}]})
        if p == "/gh/repos/o/r/actions/jobs/99/logs":
            return self.j(302, {}, {"Location": "http://127.0.0.1:%d/blob/log" % PORT})
        if p == "/blob/log":
            assert self.headers.get("Authorization") is None, "token leaked to the blob store"
            body = "\n".join(["2024-01-01T00:00:00.0000000Z line %d" % i for i in range(200)] + ["2024-01-01T00:00:01.0000000Z * What went wrong:", "2024-01-01T00:00:01.0000000Z Namespace not specified"]).encode()
            self.send_response(200); self.send_header("Content-Length", str(len(body))); self.end_headers(); self.wfile.write(body); return
        if p.startswith("/gh/repos/o/r/releases"): return self.j(200, [{"tag_name": "build-3", "name": "Build 3", "html_url": "https://github.com/o/r/releases/tag/build-3", "assets": [{"name": "app-debug.apk", "size": 5000000, "browser_download_url": "https://github.com/o/r/releases/download/build-3/app-debug.apk"}]}])
        self.j(404, {"message": "nope " + p})
    def do_POST(self):
        b = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        msgs = b["messages"]
        self.send_response(200); self.send_header("Content-Type", "text/event-stream"); self.end_headers()
        def send(delta, fin=None):
            self.wfile.write(("data: " + json.dumps({"choices": [{"delta": delta, "finish_reason": fin}]}) + "\n\n").encode()); self.wfile.flush()
        def done(): self.wfile.write(b"data: [DONE]\n\n")
        if "tools" not in b:
            send({"content": "**Goal** test"}, "stop"); return done()
        names = [t["function"]["name"] for t in b["tools"]]
        n = len(step_calls(msgs))
        last = msgs[-1]
        if n < len(SCRIPT):
            name, args = SCRIPT[n]
            assert name in names, (name, names)
            send({"tool_calls": [{"index": 0, "id": "c%d" % n, "function": {"name": name, "arguments": json.dumps(args)}}]}, "tool_calls"); return done()
        if last["role"] == "tool":
            send({"content": "Scheduled the check."}, "stop"); return done()
        woke = any(m["role"] == "user" and "[scheduled check]" in str(m["content"]) for m in msgs)
        looked = any(m["role"] == "assistant" and "Let me look" in str(m.get("content")) for m in msgs)
        if any(m["role"] == "user" and "You wrote a tool result yourself" in str(m["content"]) for m in msgs):
            send({"content": "All good, the site is up."}, "stop"); return done()
        if woke and not looked:
            send({"content": "Let me look.</think><function_results><result>site is up</result></function_results>"}, "stop"); return done()
        if last["role"] == "user" and "You wrote a tool result yourself" in str(last["content"]):
            send({"content": "All good, the site is up."}, "stop"); return done()
        send({"content": "fallback " + str(last)[:200]}, "stop"); done()

srv_mock = ThreadingHTTPServer(("127.0.0.1", PORT), H)
threading.Thread(target=srv_mock.serve_forever, daemon=True).start()
EP = free_port()
d = sys.argv[1]
env = dict(os.environ, HOME=d, AURA_PORT=str(EP), AURA_GITHUB_API="http://127.0.0.1:%d/gh" % PORT, AURA_GH_POLL="1")
srv = subprocess.Popen([sys.executable, os.path.join(d, "exec_server.py")], env=env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
def call(method, path, body=None):
    r = urllib.request.Request("http://127.0.0.1:%d%s" % (EP, path), data=None if body is None else json.dumps(body).encode(), method=method, headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(r, timeout=30) as x: return json.loads(x.read())
out = {}
try:
    for _ in range(50):
        try: call("GET", "/health"); break
        except Exception: time.sleep(0.2)
    tid = call("POST", "/agent/start", {"spec": {"url": "http://127.0.0.1:%d/v1/chat/completions" % PORT, "model": "m", "headers": {"Authorization": "Bearer sk-PROVIDERKEY123456"}},
        "system": "s", "messages": [{"role": "user", "content": "build my apk"}], "chat": "chat1",
        "github": {"token": "ghs_TESTTOKEN123456", "user": "o"}, "skills": [{"name": "android-apk-ci", "description": "d", "content": "SKILL BODY"}]})["task"]
    cur, lives, evs, said, t0 = 0, set(), [], False, time.time()
    while time.time() - t0 < 90:
        p = call("GET", "/agent/events?task=%s&after=%d" % (tid, cur))
        evs += p["events"]; cur = p["next"]; lives.add(p["live"])
        if any(e["t"] == "wait" for e in evs) and not said:
            time.sleep(1.5); lives.add(call("GET", "/agent/events?task=%s&after=%d" % (tid, cur))["live"])
            call("POST", "/agent/say", {"task": tid, "text": "is it up?"}); said = True
        if p["done"]: break
        time.sleep(0.3)
    res = {e["id"]: e["d"] for e in evs if e["t"] == "result"}
    out = {"done": p["done"], "results": [res.get("c%d" % i, "") for i in range(7)], "texts": [e["d"] for e in evs if e["t"] == "text"],
           "lives": sorted(x for x in lives if x), "leak": "ghs_TESTTOKEN123456" in json.dumps(evs) or "PROVIDERKEY" in json.dumps(evs),
           "bg": call("GET", "/bg/list?chat=chat1")["jobs"], "other_chat": call("GET", "/bg/list?chat=other")["jobs"]}
    out["stopped"] = call("POST", "/bg/stop", {"id": "bg1"})["job"]["running"]
finally:
    srv.kill(); srv_mock.shutdown()
print(json.dumps(out))
