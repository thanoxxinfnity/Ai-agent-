# The Company on the sandbox against fake models, end to end through the real exec_server.py. Prints one JSON line.
# Usage: python3 company_check.py <dir with exec_server.py>
#  plan:     with "plans first" on, the CEO's tickets are checked and saved as a dry run; no seat model is called
#  bad:      a plan with problems (unknown department, a circle, a file outside the project, files without a check) is refused
#  run:      T1 a worker builds a file (its own model is busy: the head's model takes over); it may not touch another ticket's file
#            T2 waits for T1; the worker fails twice, the head takes over and fixes it
#            T3 only reads; its "rm -rf" is blocked
#            T4 and T5 change the same file: they never run at the same time
#            T6 never passes: rolled back, its failed version kept; T7 waits for T6 and is blocked
#  budget:   a run that hits the model-call limit stops, and resume goes on
#  pause:    the Pause button stops the run; its ticket waits on the board; resume finishes it
import json, os, re, socket, subprocess, sys, threading, time, urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer


def free_port():
    s = socket.socket(); s.bind(("127.0.0.1", 0)); p = s.getsockname()[1]; s.close(); return p


PORT = free_port()
d = sys.argv[1]
W = os.path.join(d, "aura-work")
P = {k: os.path.join(W, k) for k in ("shop", "budget", "pause")}
lock = threading.Lock()
seen = {"seat_calls": 0, "busy_calls": 0, "spans": {}, "models": {}, "pause_steps": 0}


def call_(name, args, i):
    return {"tool_calls": [{"index": 0, "id": "c%d-%d" % (i, int(time.time() * 1e6) % 10 ** 9), "function": {"name": name, "arguments": json.dumps(args)}}]}


def done(result):
    return {"content": json.dumps({"status": "done", "result": result, "error": ""})}


TICKETS = [
    {"id": "T1", "title": "Calculator", "dept": "app", "task": "Write app/calc.py with add(a, b).", "files": ["app/calc.py"],
     "check": "python3 -c \"import sys; sys.path.insert(0, 'app'); import calc; assert calc.add(2, 3) == 5\""},
    {"id": "T2", "title": "Server", "dept": "ai", "task": "Write api/server.py.", "files": ["api/server.py"], "check": "python3 -m py_compile api/server.py",
     "depends_on": ["T1"]},
    {"id": "T3", "title": "Review", "dept": "qa", "task": "Review app/calc.py.", "depends_on": ["T1"]},
    {"id": "T4", "title": "Game A", "dept": "game", "task": "Write game/main.py.", "files": ["game/"], "check": "python3 -m py_compile game/main.py"},
    {"id": "T5", "title": "Game B", "dept": "game", "task": "Write game/main.py.", "files": ["game/main.py"], "check": "python3 -m py_compile game/main.py"},
    {"id": "T6", "title": "Broken", "dept": "app", "task": "Write app/bad.py.", "files": ["app/bad.py"], "check": "python3 -m py_compile app/bad.py"},
    {"id": "T7", "title": "After broken", "dept": "qa", "task": "Test app/bad.py.", "depends_on": ["T6"]},
]


def seat_script(model, system, msgs):
    tid = re.search(r"you do ticket (\w+)", system).group(1)
    who = re.search(r"You are (.+?), ", system).group(1)
    head = "the head of" in system
    n = len([m for m in msgs if m["role"] == "tool"])
    brief = msgs[0]["content"]
    attempt = int(re.search(r"Attempt (\d+)", brief).group(1)) if "Attempt " in brief else 1
    proj = re.search(r"The project folder is (\S+);", system).group(1)
    if n == 0:
        with lock:
            seen["spans"].setdefault(tid, []).append([time.time(), None])
    if tid == "T1":
        steps = [("write_file", {"path": os.path.join(proj, "api/server.py"), "content": "x = 1\n"}),
                 ("write_file", {"path": os.path.join(proj, "app/calc.py"), "content": "def add(a, b):\n    return a + b\n"})]
        if n < len(steps):
            return call_(steps[n][0], steps[n][1], n)
        with lock:
            seen["t1_refused"] = msgs[2]["content"][:300]
        return done("wrote add()")
    if tid == "T2":
        if n == 0:
            body = "def ok():\n    return 1\n" if head else "def broken(:\n"
            return call_("write_file", {"path": os.path.join(proj, "api/server.py"), "content": body}, n)
        with lock:
            seen.setdefault("t2", []).append([who, attempt, "Attempt %d" % attempt in brief, "real error log" in brief and "SyntaxError" in brief])
        return done("server written") if head else {"content": json.dumps({"status": "failed", "result": "", "error": "it does not compile"})}
    if tid == "T3":
        if n == 0:
            return call_("bash", {"command": "rm -rf %s/app" % proj}, n)
        if n == 1:
            with lock:
                seen["t3_blocked"] = msgs[-1]["content"][:200]
            return call_("read_file", {"path": os.path.join(proj, "app/calc.py")}, n)
        return done("add() looks right")
    if tid in ("T4", "T5"):
        if n == 0:
            time.sleep(0.4)
            return call_("write_file", {"path": os.path.join(proj, "game/main.py"), "content": "WHO = %r\n" % tid}, n)
        with lock:
            seen["spans"][tid][-1][1] = time.time()
        return done("game written")
    if tid == "T6":
        if n == 0:
            return call_("write_file", {"path": os.path.join(proj, "app/bad.py"), "content": "def (:\n"}, n)
        return {"content": json.dumps({"status": "failed", "result": "", "error": "still broken"})}
    if tid == "B1":   # never ends: only the model-call limit stops it
        return call_("list_dir", {"path": proj}, n)
    if tid == "P1":
        with lock:
            seen["pause_steps"] += 1
        time.sleep(0.3)
        if "resumed" in open(os.path.join(proj, "flag")).read() and n >= 1:
            return done("finished after the pause")
        return call_("list_dir", {"path": proj}, n)
    return done("?")


def ceo_script(model, msgs):
    tools = [m for m in msgs if m["role"] == "tool"]
    user = msgs[0]["content"]
    if tools:
        return {"content": "CEO: " + tools[-1]["content"][:80]}
    if user == "plan":
        return call_("company_run", {"project": "shop", "goal": "a small shop", "tickets": TICKETS}, 0)
    if user == "bad":
        return call_("company_run", {"project": "shop2", "tickets": [
            {"id": "A", "title": "a", "dept": "marketing", "task": "x"},
            {"id": "B", "title": "b", "dept": "app", "task": "x", "files": ["../../etc/passwd"], "check": "true", "depends_on": ["C"]},
            {"id": "C", "title": "c", "dept": "app", "task": "x", "files": ["c.py"], "depends_on": ["B"]}]}, 0)
    if user == "go":
        return call_("company_run", {"project": "shop", "start": True}, 0)
    if user == "budget":
        return call_("company_run", {"project": "budget", "start": True, "tickets": [{"id": "B1", "title": "Loop", "dept": "ai", "task": "x"}]}, 0)
    if user == "budget-resume":
        return call_("company_run", {"project": "budget", "resume": True}, 0)
    if user == "pause":
        return call_("company_run", {"project": "pause", "start": True, "tickets": [{"id": "P1", "title": "Slow", "dept": "ai", "task": "x"}]}, 0)
    if user == "pause-resume":
        return call_("company_run", {"project": "pause", "resume": True}, 0)
    return {"content": "?"}


class H(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def do_POST(self):
        b = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        msgs = b["messages"]
        model = b["model"]
        if model == "busy":
            with lock:
                seen["busy_calls"] += 1
            self.send_response(429); self.send_header("Content-Type", "application/json"); self.end_headers()
            self.wfile.write(b'{"error": {"message": "rate limited, too many requests"}}'); return
        self.send_response(200); self.send_header("Content-Type", "text/event-stream"); self.end_headers()

        def send(delta, fin=None):
            self.wfile.write(("data: " + json.dumps({"choices": [{"delta": delta, "finish_reason": fin}]}) + "\n\n").encode()); self.wfile.flush()
        if "tools" not in b:
            send({"content": "**Goal** test"}, "stop"); self.wfile.write(b"data: [DONE]\n\n"); return
        system = msgs[0]["content"] if msgs and msgs[0]["role"] == "system" else ""
        rest = [m for m in msgs if m["role"] != "system"]
        if system.startswith("You are "):
            with lock:
                seen["seat_calls"] += 1
                seen["models"].setdefault(re.search(r"you do ticket (\w+)", system).group(1), set()).add(model)
            r = seat_script(model, system, rest)
        else:
            r = ceo_script(model, rest)
        send(r, "tool_calls" if "tool_calls" in r else "stop")
        self.wfile.write(b"data: [DONE]\n\n")


srv_mock = ThreadingHTTPServer(("127.0.0.1", PORT), H)
threading.Thread(target=srv_mock.serve_forever, daemon=True).start()
EP = free_port()
URL = "http://127.0.0.1:%d/v1/chat/completions" % PORT
os.makedirs(W, exist_ok=True)
env = dict(os.environ, HOME=d, AURA_PORT=str(EP), AURA_RETRY_SCALE="0.01")
srv = subprocess.Popen([sys.executable, os.path.join(d, "exec_server.py")], env=env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, cwd=d)


def http(method, path, body=None):
    r = urllib.request.Request("http://127.0.0.1:%d%s" % (EP, path), data=None if body is None else json.dumps(body).encode(), method=method,
                               headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(r, timeout=30) as x:
        return json.loads(x.read())


def spec(m):
    return {"url": URL, "model": m, "headers": {}}


def company(budget=300, plan_first=True):
    seats = []
    for dept, name in (("app", "App & Web"), ("game", "Game & 3D"), ("ai", "AI & Backend"), ("qa", "QA & Testing")):
        seats.append({"id": dept + "-head", "dept": dept, "head": True, "name": name + " Head", "spec": spec("head-strong"), "model": "head-strong"})
        for i in range(1, 4):
            m = "busy" if (dept == "app" and i == 1) else "worker-fast"
            seats.append({"id": "%s-w%d" % (dept, i), "dept": dept, "head": False, "name": "%s Worker %d" % (name, i), "spec": spec(m), "model": m})
    return {"seats": seats, "attempts": 4, "budget": budget, "parallel": 3, "plan_first": plan_first,
            "models": [{"name": "head-strong", "id": "head-strong", "spec": spec("head-strong")}]}


def run(text, co, during=None):
    body = {"spec": spec("ceo"), "system": "s", "messages": [{"role": "user", "content": text}], "chat": text, "company": co}
    tid = http("POST", "/agent/start", body)["task"]
    cur, evs, t0, fired = 0, [], time.time(), False
    while time.time() - t0 < 150:
        p = http("GET", "/agent/events?task=%s&after=%d" % (tid, cur))
        evs += p["events"]; cur = p["next"]
        if during and not fired and during(evs):
            fired = True
            http("POST", "/agent/company", {"task": tid, "action": "pause"})
        if p["done"]:
            break
        time.sleep(0.05)
    comp = [e["d"] for e in evs if e["t"] == "company"]
    return {"done": p["done"], "texts": [e["d"] for e in evs if e["t"] == "text"], "errors": [e["d"] for e in evs if e["t"] == "error"],
            "results": [e["d"] for e in evs if e["t"] == "result"], "company_events": len(comp), "last": comp[-1] if comp else None,
            "max_active": max([len(c["active"]) for c in comp] or [0])}


def board(k):
    try:
        return json.load(open(os.path.join(P[k], ".aura-company", "board.json")))
    except (OSError, ValueError):
        return None


out = {}
try:
    for _ in range(50):
        try:
            http("GET", "/health"); break
        except Exception:
            time.sleep(0.2)
    out["plan"] = run("plan", company())
    out["plan_board"] = board("shop")
    out["plan_seat_calls"] = seen["seat_calls"]
    out["bad"] = run("bad", company())
    out["bad_saved"] = os.path.exists(os.path.join(W, "shop2", ".aura-company", "board.json"))
    out["go"] = run("go", company())
    b = board("shop")
    out["go_board"] = {t["id"]: {k: t[k] for k in ("status", "attempts", "by", "error")} for t in b["tickets"]}
    out["go_state"] = b["state"]
    out["files"] = {f: (open(os.path.join(P["shop"], f)).read() if os.path.exists(os.path.join(P["shop"], f)) else None)
                    for f in ("app/calc.py", "api/server.py", "app/bad.py", "game/main.py")}
    out["failed_copy"] = os.path.exists(os.path.join(P["shop"], ".aura-company", "failed", "T6", "app", "bad.py"))
    out["audit"] = [json.loads(l) for l in open(os.path.join(P["shop"], ".aura-company", "audit.jsonl"))]
    sp = seen["spans"]
    out["t4_t5_apart"] = all(a[1] is not None and b2[1] is not None and (a[1] <= b2[0] or b2[1] <= a[0]) for a in sp.get("T4", []) for b2 in sp.get("T5", []))
    out["t1_refused"] = seen.get("t1_refused")
    out["t3_blocked"] = seen.get("t3_blocked")
    out["t2"] = seen.get("t2")
    out["busy_calls"] = seen["busy_calls"]
    out["models"] = {k: sorted(v) for k, v in seen["models"].items()}
    out["budget"] = run("budget", company(budget=10, plan_first=False))
    out["budget_board"] = board("budget")
    out["budget_resume"] = run("budget-resume", company(budget=12, plan_first=False))
    os.makedirs(P["pause"], exist_ok=True)
    open(os.path.join(P["pause"], "flag"), "w").write("first")
    out["pause"] = run("pause", company(plan_first=False), during=lambda evs: seen["pause_steps"] >= 2)
    out["pause_board"] = board("pause")
    open(os.path.join(P["pause"], "flag"), "w").write("resumed")
    out["pause_resume"] = run("pause-resume", company(plan_first=False))
    out["pause_resume_board"] = board("pause")
finally:
    srv.kill(); srv_mock.shutdown()
print(json.dumps(out, default=list))
