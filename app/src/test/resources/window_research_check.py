# Window mode: research and web_search are answered by the Cloud Gateway on the same machine (a fake one here).
import json, os, sys, threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

seen, grex, mode = [], [], ["ok"]

class G(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def do_GET(self):
        if self.path.startswith("/grex"):
            grex.append([self.path, self.headers.get("Authorization")])
            code = {"ok": 200, "limit": 429, "down": 503}[mode[0]]
            body = json.dumps({"success": True, "items": [{"title": "T", "url": "https://www.a.example/x", "snippet": "s"}, {"title": "bad", "url": "file:///x"}]}).encode()
            self.send_response(code)
            self.send_header("Retry-After", "600")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            return self.wfile.write(body)
        seen.append(self.path)
        body = json.dumps({"ok": True, "version": "9", "running": 0} if self.path == "/api/health" else
                          {"ok": True, "text": "FROM GATEWAY " + self.path}).encode()
        self.send_response(200)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

srv = ThreadingHTTPServer(("127.0.0.1", 0), G)
threading.Thread(target=srv.serve_forever, daemon=True).start()
os.environ["AURA_GATEWAY_PORT"] = str(srv.server_address[1])
os.environ.update(AURA_GREX_URL="", AURA_RETRY_SCALE="0.001")
sys.path.insert(0, sys.argv[1])
import exec_server as es
r1 = es._agent_tool("research", json.dumps({"question": "kotlin 2.3 news"}), {})
r2 = es._agent_tool("web_search", json.dumps({"query": "node lts"}), {})
# live search: first for web_search, kept for a while, one more try when it is down, left alone while its limit holds
es.GREX_URL = "http://127.0.0.1:%d/grex" % srv.server_address[1]
web = lambda q, t={}: es._agent_tool("web_search", json.dumps({"query": q}), t)[0]
live = [web("a  b"), web("A b")]; n = [len(grex)]
mode[0] = "down"; live.append(web("c")); n.append(len(grex))
mode[0] = "limit"; live += [web("d"), es.grex_search("e")[1]]; n.append(len(grex))
mode[0] = "ok"; live.append(web("f", {"keys": {"GREXLABS_API_KEY": "sk-gl-fake"}}))
print(json.dumps({"research": r1, "search": r2, "seen": seen, "live": live, "asked": n, "auth": [x[1] for x in grex], "tools": [t["function"]["name"] for t in es.AGENT_TOOLS]}))
