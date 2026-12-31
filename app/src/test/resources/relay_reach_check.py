# The sandbox asks the phone to make its model calls only when it truly cannot reach the provider, goes back to making them itself as
# soon as it can, and says when it needs the phone (the app keeps itself awake, with a notification, only then). Prints one JSON line.
import json, os, socket, sys, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

work = sys.argv[1]
os.environ["HOME"] = work
for k in ("http_proxy", "https_proxy", "HTTP_PROXY", "HTTPS_PROXY", "all_proxy", "ALL_PROXY"):
    os.environ.pop(k, None)
os.environ["no_proxy"] = os.environ["NO_PROXY"] = "127.0.0.1,localhost"
sys.path.insert(0, work)
import exec_server as X

hits = {"slow": 0, "good": 0}
ANSWER = ('data: {"choices":[{"delta":{"content":"made here"},"finish_reason":"stop"}]}\n\n' 'data: [DONE]\n\n').encode()


class Provider(BaseHTTPRequestHandler):
    """"slow": its address answers, but every model request drops (a busy provider); "good": answers"""
    def log_message(self, *a):
        pass

    def do_GET(self):
        if self.server.kind == "firewall":
            b = b"<html><body>Access denied by policy</body></html>"
            self.send_response(403); self.send_header("Content-Type", "text/html")
        else:
            b = b'{"error":"not found"}'
            self.send_response(404); self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(b))); self.end_headers(); self.wfile.write(b)

    def do_POST(self):
        self.rfile.read(int(self.headers.get("Content-Length") or 0))
        hits[self.server.kind] = hits.get(self.server.kind, 0) + 1
        if self.server.kind == "slow":
            self.connection.shutdown(socket.SHUT_RDWR)   # the connection drops before any answer
            return
        self.send_response(200); self.send_header("Content-Type", "text/event-stream"); self.send_header("Content-Length", str(len(ANSWER)))
        self.end_headers(); self.wfile.write(ANSWER)


def serve(kind):
    s = ThreadingHTTPServer(("127.0.0.1", 0), Provider)
    s.kind = kind
    threading.Thread(target=s.serve_forever, daemon=True).start()
    return "http://127.0.0.1:%d" % s.server_address[1]


slow, good, wall = serve("slow"), serve("good"), serve("firewall")
dead = "http://127.0.0.1:%d" % (lambda s: (s.bind(("127.0.0.1", 0)), s.getsockname()[1], s.close())[1])(socket.socket())
out = {"reach": {"provider": X._can_reach(slow + "/v1/chat/completions"), "firewall": X._can_reach(wall + "/v1/chat/completions"),
                 "dead": X._can_reach(dead + "/v1/chat/completions")}}

X.RELAY_WAIT = 3   # a call given to the phone is not waited for long here
body = {"model": "m", "stream": True, "messages": [{"role": "user", "content": "hi"}]}

# 1) a provider that drops connections but whose address answers: its errors come back, the phone is not asked
task = {"relay": True, "asks": {}, "live": "", "done": False}
errs = []
for i in range(3):
    try:
        X._model_post(slow + "/v1/chat/completions", {}, body, task)
        errs.append("no error")
    except X.RelayError as e:
        errs.append("relay: %s" % e)
    except Exception as e:
        errs.append(type(e).__name__)
out["slow"] = {"errors": errs, "relayed": X._host(slow) in X.RELAY_HOSTS, "hits": hits["slow"], "phone": X._needs_phone(task)}

# 2) a provider this machine was cut off from: while it looks again only every couple of minutes, the phone makes the call...
h = X._host(good)
task2 = {"relay": True, "asks": {}, "live": "", "done": False}
X.RELAY_HOSTS[h] = X.RELAY_CHECKED[h] = time.time()


def phone():   # the app answers the model call it was asked for
    end = time.time() + 5
    while time.time() < end:
        for a in list(task2["asks"].values()):
            X._llm_answer({"task": "t2", "id": a["id"], "code": 200, "text": "made by the phone"})
            return
        time.sleep(0.05)


with X.AGENTS_LOCK:
    X.AGENTS["t2"] = task2
threading.Thread(target=phone, daemon=True).start()
via_phone = X._model_post(good + "/v1/chat/completions", {}, body, task2)
need_while_cut = X._needs_phone(task2)
# ...and once it looks again and reaches the provider, it makes the calls itself and no longer needs the phone
X.RELAY_CHECKED[h] = time.time() - 10_000
direct = X._model_post(good + "/v1/chat/completions", {}, body, task2)
out["recover"] = {"via_phone": via_phone, "need_while_cut": need_while_cut, "direct": "made here" in direct, "relayed_after": h in X.RELAY_HOSTS,
                  "good_hits": hits["good"], "phone_after": X._needs_phone(task2)}

# the app's built-in model (an address that never resolves): the phone makes the call at once, every time
task2["asks"] = {}
threading.Thread(target=phone, daemon=True).start()
X.RELAY_CHECKED["aura-one.invalid"] = 0
out["built_in"] = X._model_post("https://aura-one.invalid/v1/chat/completions", {}, body, task2)

# 3) a tool the phone ran keeps it ready a while; a finished task never needs it
out["tool"] = {"recent": X._needs_phone({"asks": {}, "phone_tool_at": time.time()}),
               "old": X._needs_phone({"asks": {}, "phone_tool_at": time.time() - 3600}),
               "done": X._needs_phone({"asks": {}, "done": True, "phone_tool_at": time.time()})}
print(json.dumps(out))
