# Zauric relay: runs inside a web terminal (ttyd and the like) that the user gave as their sandbox address.
# The phone types this in once; from then on the terminal is a plain pipe: each request comes in as one line
# ("<id> <base64 JSON>"), is passed to the Zauric exec server on this machine (127.0.0.1 only), and the answer
# goes back as lines that start with \x1e (head, data chunks, end), so terminal noise is never mistaken for them.
import sys, os, json, base64, threading, subprocess, time, urllib.request, urllib.error
try:
    import tty
    tty.setraw(0)  # no echo, no line limit, no newline changes
except Exception:
    pass
O = sys.stdout.buffer
L = threading.Lock()
P = [int(sys.argv[1]) if len(sys.argv) > 1 else 8787]


def w(*a):
    s = (" ".join(str(x) for x in a) + "\n").encode()
    with L:
        O.write(b"\x1e" + s)
        O.flush()


def b(x):
    return base64.b64encode(x).decode()


def health(p):
    try:
        return json.loads(urllib.request.urlopen("http://127.0.0.1:%d/health" % p, timeout=5).read())
    except Exception as e:
        return {"error": str(e)}


def start(o, p):
    # the server the phone sent, started apart from this terminal and listening on this machine only
    d = os.path.expanduser("~/.aura")
    os.makedirs(d, exist_ok=True)
    f = os.path.join(d, "exec_server.py")
    with open(f, "wb") as fh:
        fh.write(base64.b64decode(o["s"]))
    env = dict(os.environ, AURA_PORT=str(p), AURA_HOST="127.0.0.1")
    for k in ("AURA_USER", "AURA_PASS"):
        env.pop(k, None)
    subprocess.Popen([sys.executable, f], env=env, cwd=os.path.expanduser("~"), stdin=subprocess.DEVNULL,
                     stdout=open(os.path.join(d, "server.log"), "ab"), stderr=subprocess.STDOUT, start_new_session=True)
    h = {}
    for _ in range(80):
        h = health(p)
        if h.get("ok"):
            break
        time.sleep(0.25)
    return h


def run(i, o):
    try:
        op = o.get("op")
        if op in ("health", "start"):
            p = int(o.get("port", P[0]))
            h = health(p) if op == "health" else start(o, p)
            if h.get("ok"):
                P[0] = p
            w("H", i, 200, b(b'{"Content-Type":"application/json"}'))
            w("D", i, b(json.dumps(h).encode()))
            w("E", i)
            return
        r = urllib.request.Request("http://127.0.0.1:%d%s" % (P[0], o["p"]),
                                   data=base64.b64decode(o["b"]) if o.get("b") is not None else None, method=o["m"])
        for k, v in o.get("h", {}).items():
            r.add_header(k, v)
        try:
            x = urllib.request.urlopen(r, timeout=o.get("t", 900))
            code = x.status
        except urllib.error.HTTPError as e:
            x = e
            code = e.code
        w("H", i, code, b(json.dumps(dict(x.headers.items())).encode()))
        rd = getattr(x, "read1", None) or x.read
        while True:
            c = rd(32768)
            if not c:
                break
            w("D", i, b(c))
        w("E", i)
    except Exception as e:
        w("X", i, b(repr(e).encode()))


w("READY", 1)
I = sys.stdin.buffer
while True:
    line = I.readline()
    if not line:
        break
    line = line.strip()
    if line == b"QUIT":
        break
    if not line:
        continue
    i, _, d = line.partition(b" ")
    try:
        o = json.loads(base64.b64decode(d))
    except Exception:
        continue
    threading.Thread(target=run, args=(i.decode(), o), daemon=True).start()
