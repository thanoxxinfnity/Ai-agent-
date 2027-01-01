# What a new sandbox task is told about earlier work, and what it reports for the context meter. Usage: python3 new_work_check.py <exec_server.py>
import importlib.util, json, os, sys, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
work = os.path.expanduser("~/aura-work")
os.makedirs(work + "/car-racing-game"); os.makedirs(work + "/uploads"); open(work + "/racing_3d.html", "w").close(); open(work + "/notes.txt", "w").close()
sp = importlib.util.spec_from_file_location("server", sys.argv[1]); m = importlib.util.module_from_spec(sp); sp.loader.exec_module(m)
got = {}


class H(BaseHTTPRequestHandler):
    def log_message(self, *a): pass

    def do_POST(self):
        b = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        if "tools" in b:
            got.setdefault(b["model"], b)
        self.send_response(200); self.send_header("Content-Type", "text/event-stream"); self.end_headers()
        o = [{"choices": [{"delta": {"content": "x" * 350 + " done."}, "finish_reason": "stop"}]}]
        if b["model"] == "counts":
            o.append({"choices": [], "usage": {"prompt_tokens": 50000}})
        self.wfile.write(("".join("data: %s\n\n" % json.dumps(x) for x in o) + "data: [DONE]\n\n").encode())


srv = ThreadingHTTPServer(("127.0.0.1", 0), H); threading.Thread(target=srv.serve_forever, daemon=True).start()
out = {}
for name in ("silent", "counts"):
    tid = m._agent_start({"spec": {"url": "http://127.0.0.1:%d/v1/chat/completions" % srv.server_address[1], "key": "k", "model": name}, "system": "You are Zauric.", "messages": [{"role": "user", "content": "make a chess game"}]})
    t = m.AGENTS[tid if isinstance(tid, str) else tid["task"]]
    end = time.time() + 30
    while not t["done"] and time.time() < end:
        time.sleep(0.05)
    out[name] = dict(m._ctx_now(t), done=t["done"], system=got[name]["messages"][0]["content"], sent=len(json.dumps(got[name]["tools"], ensure_ascii=False)), listed=len(got[name]["tools"]))
print(json.dumps(out))
