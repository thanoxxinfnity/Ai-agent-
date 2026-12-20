# The sandbox server for PhoneTunnelTest: every site counts as one this machine cannot reach, so the browser's proxy sends it
# through the phone. Prints the server's and the proxy's ports, then serves.
import json, os, sys
d = sys.argv[1]
sys.path.insert(0, d)
os.chdir(d)
import exec_server as es
from http.server import ThreadingHTTPServer
es._reaches = lambda h, p: False
es._tun_allowed = lambda: True
es._local_host = lambda h: False
es.TUN_PORTS = tuple(range(1, 65536))
es.TUN_OPEN_WAIT = 20
es.TUN_HOLD = 2
proxy = es._proxy_start()
srv = ThreadingHTTPServer(("127.0.0.1", 0), es.H)
print(json.dumps({"api": srv.server_address[1], "proxy": proxy}), flush=True)
srv.serve_forever()
