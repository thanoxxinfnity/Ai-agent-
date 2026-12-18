# CoreCode on the sandbox against a fake model, end to end through the real exec_server.py. Prints one JSON line.
# Usage: python3 corecode_check.py <dir with exec_server.py>
#  long:     past the usual 60 steps (no step limit); after changing a file it may not stop before a real check passed, then one review
#  rollback: a check passes, an edit breaks it, the next check fails: the file is put back to the version that passed
#  limit:    the same error 3 times: STOP; more tool calls are refused and the task ends with the honest report from the facts
#  lessons:  a failing check gets the matching line of LESSONS.md (not the whole file); the fix is not saved twice; lesson_save dedupes
#  timeout:  a check that runs too long is cut at its hard timeout and counts as failed
#  old:      a phone from before sends "forge": it still runs CoreCode
import json, os, socket, subprocess, sys, threading, time, urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer


def free_port():
    s = socket.socket(); s.bind(("127.0.0.1", 0)); p = s.getsockname()[1]; s.close(); return p


PORT = free_port()
d = sys.argv[1]
P = {k: os.path.join(d, "aura-work", k) for k in ("rollback", "limit", "lessons", "timeout")}
seen = {"prompts": {}, "notes": {}}
lock = threading.Lock()


def call_(name, args, i):
    return {"tool_calls": [{"index": 0, "id": "c%d" % i, "function": {"name": name, "arguments": json.dumps(args)}}]}


def check(k, f):
    return {"command": "cd %s && python3 -m py_compile %s" % (P[k], f)}


def script(model, msgs):
    tools = [m for m in msgs if m["role"] == "tool"]
    n = len(tools)
    last = msgs[-1]
    text = str(last.get("content") or "")
    if last["role"] == "user" and text.startswith("[CoreCode review]"):
        return {"content": "Reviewed every change: all good."}
    if model == "long":
        if last["role"] == "user" and text.startswith("[CoreCode]"):
            return call_("bash", {"command": "cd %s && python3 -m py_compile long.py" % d}, n)
        if n < 64:
            return call_("list_dir", {"path": d}, n)
        if n == 64:
            return call_("write_file", {"path": os.path.join(d, "long.py"), "content": "x = 1\n"}, n)
        return {"content": "Done: wrote long.py"}
    if model == "rollback":
        f = os.path.join(P["rollback"], "app.py")
        if last["role"] == "user" and text.startswith("[CoreCode]"):
            return call_("bash", check("rollback", "app.py"), n)
        steps = [("write_file", {"path": f, "content": "x = 1\n"}), ("bash", check("rollback", "app.py")),
                 ("edit_file", {"path": f, "old_text": "x = 1", "new_text": "x = ("}), ("bash", check("rollback", "app.py"))]
        if n < len(steps):
            return call_(steps[n][0], steps[n][1], n)
        return {"content": "Kept the working version."}
    if model == "limit":
        f = os.path.join(P["limit"], "bad.py")
        steps = [("write_file", {"path": f, "content": "def f(:\n    pass\n"}), ("bash", check("limit", "bad.py")),
                 ("edit_file", {"path": f, "old_text": "def f(:", "new_text": "def g(:"}), ("bash", check("limit", "bad.py")),
                 ("edit_file", {"path": f, "old_text": "def g(:", "new_text": "def h(:"}), ("bash", check("limit", "bad.py"))]
        if n < len(steps):
            return call_(steps[n][0], steps[n][1], n)
        return call_("bash", {"command": "echo still trying"}, n)   # it ignores the stop: refused, then ended
    if model == "lessons":
        f = os.path.join(P["lessons"], "bad.py")
        steps = [("read_file", {"path": os.path.join(P["lessons"], "LESSONS.md")}),
                 ("write_file", {"path": f, "content": "def f(:\n    pass\n"}), ("bash", check("lessons", "bad.py")),
                 ("edit_file", {"path": f, "old_text": "def f(:", "new_text": "def f():"}), ("bash", check("lessons", "bad.py")),
                 ("lesson_save", {"error": "ImportError: cannot import name 'thing' from 'lib'", "fix": "import it from lib.core", "file": "main.py"}),
                 ("lesson_save", {"error": "ImportError: cannot import name 'thing' from 'lib'", "fix": "something else", "file": "main.py"})]
        if n < len(steps):
            return call_(steps[n][0], steps[n][1], n)
        return {"content": "Fixed the def line."}
    if model == "timeout":
        steps = [("write_file", {"path": os.path.join(P["timeout"], "t.py"), "content": "y = 2\n"}),
                 ("bash", {"command": "sleep 30", "check": True, "timeout_seconds": 5})]
        if n < len(steps):
            return call_(steps[n][0], steps[n][1], n)
        if last["role"] == "user" and text.startswith("[CoreCode]"):
            return {"content": "The build hangs; not verified."}
        return {"content": "Done."}
    if model == "old":
        return {"content": "hello"}
    return {"content": "?"}


class H(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def do_POST(self):
        b = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        msgs = b["messages"]
        self.send_response(200); self.send_header("Content-Type", "text/event-stream"); self.end_headers()

        def send(delta, fin=None):
            self.wfile.write(("data: " + json.dumps({"choices": [{"delta": delta, "finish_reason": fin}]}) + "\n\n").encode()); self.wfile.flush()
        if "tools" not in b:
            send({"content": "**Goal** test"}, "stop"); self.wfile.write(b"data: [DONE]\n\n"); return
        model = b["model"]
        with lock:
            seen["prompts"][model] = [t["function"]["name"] for t in b["tools"]]
            seen["notes"].setdefault(model, [])
            if msgs[-1]["role"] in ("user", "tool") and "[CoreCode" in str(msgs[-1].get("content") or ""):
                seen["notes"][model].append(str(msgs[-1]["content"])[-2500:])
        r = script(model, msgs)
        send(r, "tool_calls" if "tool_calls" in r else "stop")
        self.wfile.write(b"data: [DONE]\n\n")


srv_mock = ThreadingHTTPServer(("127.0.0.1", PORT), H)
threading.Thread(target=srv_mock.serve_forever, daemon=True).start()
EP = free_port()
for k in P.values():
    os.makedirs(k, exist_ok=True)
with open(os.path.join(P["lessons"], "LESSONS.md"), "w") as f:
    f.write("# Lessons\n\n- err: SyntaxError: invalid syntax in a def line | file: bad.py | fix: close the bracket of the def line: def f(): | seen: 1\n"
            + "".join("- err: KeyError number%d missing from the settings map | file: s%d.py | fix: read it with get and a default %d | seen: 1\n" % (i, i, i) for i in range(30)))
env = dict(os.environ, HOME=d, AURA_PORT=str(EP))
srv = subprocess.Popen([sys.executable, os.path.join(d, "exec_server.py")], env=env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, cwd=d)


def http(method, path, body=None):
    r = urllib.request.Request("http://127.0.0.1:%d%s" % (EP, path), data=None if body is None else json.dumps(body).encode(), method=method,
                               headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(r, timeout=30) as x:
        return json.loads(x.read())


def run(model, key="corecode"):
    body = {"spec": {"url": "http://127.0.0.1:%d/v1/chat/completions" % PORT, "model": model, "headers": {}},
            "system": "s", "messages": [{"role": "user", "content": "go"}], "chat": model, key: True}
    tid = http("POST", "/agent/start", body)["task"]
    cur, evs, t0 = 0, [], time.time()
    while time.time() - t0 < 120:
        p = http("GET", "/agent/events?task=%s&after=%d" % (tid, cur))
        evs += p["events"]; cur = p["next"]
        if p["done"]:
            break
        time.sleep(0.05)
    return {"done": p["done"], "texts": [e["d"] for e in evs if e["t"] == "text"], "errors": [e["d"] for e in evs if e["t"] == "error"],
            "tools": len([e for e in evs if e["t"] == "tool"]), "results": [e["d"][-1800:] for e in evs if e["t"] == "result"]}


def read(p):
    return open(p).read() if os.path.exists(p) else None


out = {}
try:
    for _ in range(50):
        try:
            http("GET", "/health"); break
        except Exception:
            time.sleep(0.2)
    out["long"] = run("long")
    out["rollback"] = run("rollback")
    out["rollback_file"] = read(os.path.join(P["rollback"], "app.py"))
    out["limit"] = run("limit")
    out["lessons"] = run("lessons")
    out["lessons_md"] = read(os.path.join(P["lessons"], "LESSONS.md"))
    out["timeout"] = run("timeout")
    out["old"] = run("old", key="forge")
    out["seen"] = seen
    # the pure parts, imported from the same server file
    os.environ["HOME"] = os.path.join(d, "unit")
    os.makedirs(os.environ["HOME"], exist_ok=True)
    sys.path.insert(0, d)
    import exec_server as es
    lp = os.path.join(d, "unit", "LESSONS.md")
    word = lambda i: "".join(chr(97 + (i * 7 + k * 3) % 26) for k in range(6))
    for i in range(70):   # the same error in a few files (one line each), then 70 different ones that come in 10 similar groups
        es.lessons_add(lp, "e: file:///w/app/src/Main%d.kt:%d:5 Unresolved reference: binding" % (i % 4, i), "enable viewBinding in app/build.gradle", "Main%d.kt" % (i % 4))
    for i in range(70):
        a = ["alpha", "bravo", "charlie", "delta", "echo", "foxtrot", "golf", "hotel", "india", "juliet"][i % 10]
        es.lessons_add(lp, "NameError: name '%s' is not defined in loader module %s" % (a, word(i)), "define %s before the loader runs" % a, "f%s.py" % word(i))
    lines = [l for l in open(lp).read().splitlines() if l.startswith("- err:")]
    out["units"] = {
        "lesson_lines": len(lines),
        "lesson_find": es.lessons_find(lp, "e: file:///other/Main1.kt:99:1 Unresolved reference: binding"),
        "lesson_find_name": es.lessons_find(lp, "NameError: name 'golf' is not defined in loader module zzzz"),
        "lesson_find_file": es.lessons_find(lp, files=["Main2.kt"]),
        "lesson_merged": [l for l in open(lp).read().splitlines() if "'golf'" in l],
        "lesson_none": es.lessons_find(lp, "segmentation fault in the audio mixer"),
        "dup": es.lessons_add(lp, "e: file:///zzz/Main1.kt:3:3 Unresolved reference: binding", "another fix", "Main1.kt"),
        "fp_same": es._core_norm("e: file:///a/b/Main.kt:12:5 Unresolved reference: foo") == es._core_norm("e: file:///c/Main.kt:14:9 Unresolved reference: foo"),
        "checks": [bool(es._CORE_CHECK.search(c)) for c in ("./gradlew assembleDebug", "cd app && npm test", "python3 -m pytest -q", "cargo check", "ls -la", "cat build.gradle", "echo build")],
        "mutates": [es._core_mutates(c) for c in ("sed -i s/a/b/ x.kt", "cat > x.kt <<E", "./gradlew build 2>&1 | tail", "ls > /dev/null", "git checkout x")],
        "errors": es._core_lines("BUILD FAILED\n0 errors\nwarning: x\ne: Main.kt:1:1 Unresolved reference: y\n[exit 1]"),
    }
    # Core Killer's 2-strike rule: the same error twice puts every changed file back to the start of the task (no check passed yet)
    kd = os.path.join(d, "killer"); os.makedirs(kd, exist_ok=True)
    kf, knew = os.path.join(kd, "k.py"), os.path.join(kd, "new.py")
    open(kf, "w").write("x = 1\n")
    kg = es.CoreGuard("killer-unit", strike=2, name="Core Killer")
    klog = "Traceback:\n  File \"k.py\", line %d\nNameError: name 'y' is not defined\n[exit 1]"
    def kw(path, content):   # a write_file through the guard, as a task makes it
        def raw(n, aj, t):
            open(json.loads(aj)["path"], "w").write(json.loads(aj)["content"]); return "ok", False
        return kg.run("write_file", json.dumps({"path": path, "content": content}), None, raw)
    kw(kf, "x = y\n")
    k1 = kg.on_check("python3 -m pytest", klog % 1, True)
    kw(kf, "x = y + 1\n"); kw(knew, "z = 2\n")
    k2 = kg.on_check("python3 -m pytest", klog % 2, True)
    out["killer"] = {"first": k1, "second": k2, "file": read(kf), "new_exists": os.path.exists(knew), "stopped": kg.stopped,
                     "rollbacks": kg.rollbacks, "plain_strike": es.CoreGuard("plain-unit").strike}
    out["backups_left"] = os.path.isdir(os.path.join(d, ".aura", "corecode")) and any(os.listdir(os.path.join(d, ".aura", "corecode")))
finally:
    srv.kill(); srv_mock.shutdown()
print(json.dumps(out))
