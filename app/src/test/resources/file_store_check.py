# Where the user keeps files, end to end against the real exec_server.py and fake GitHub, Google, S3 and file hosts:
# - GitHub: the repository is made (private) on first use, a release for the month, the file uploaded as its download
# - Google Drive: a fresh token from the refresh token, a resumable upload into the Zauric folder (or the top when it is gone)
# - S3-style storage: a signed PUT (checked against the same signature the storage would compute)
# - free hosts: catbox refuses this machine, temp.sh takes it; when every host refuses, the phone is told to do it
# - a small picture also comes to the phone; secrets never show; nothing is kept on the phone when the upload worked
# Prints one JSON line. Usage: python3 file_store_check.py <dir with exec_server.py>
import json, os, socket, sys, tempfile, threading, time, urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer


def free_port():
    s = socket.socket(); s.bind(("127.0.0.1", 0)); p = s.getsockname()[1]; s.close(); return p


PORT = free_port()
BASE = "http://127.0.0.1:%d" % PORT
seen = {"gh": [], "google": [], "drive": [], "s3": [], "host": []}
state = {"repo": False, "folder_gone": False, "hosts_down": False}
REFRESH = "1//REFRESH-TOKEN-abcdef123"
CSECRET = "GOCSPX-client-secret-xyz"
S3SECRET = "s3-SECRET-key-0987654321"


class H(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *a):
        pass

    def body(self):
        n = int(self.headers.get("Content-Length") or 0)
        return self.rfile.read(n) if n else b""

    def send(self, code, obj=None, text=None, headers=None):
        b = (json.dumps(obj) if obj is not None else (text or "")).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json" if obj is not None else "text/plain")
        for k, v in (headers or {}).items():
            self.send_header(k, v)
        self.send_header("Content-Length", str(len(b)))
        self.end_headers()
        self.wfile.write(b)

    def do_GET(self):
        p = self.path
        if p == "/gh/user":
            return self.send(200, {"login": "u"})
        if p == "/gh/repos/u/aura-files":
            return self.send(200, {"full_name": "u/aura-files"}) if state["repo"] else self.send(404, {"message": "Not Found"})
        if p.startswith("/gh/repos/u/aura-files/releases/tags/"):
            return self.send(404, {"message": "Not Found"})
        self.send(404, {"message": "nope " + p})

    def do_POST(self):
        p = self.path
        b = self.body()
        if p == "/gh/user/repos":
            seen["gh"].append({"made": json.loads(b), "auth": self.headers.get("Authorization")})
            state["repo"] = True
            return self.send(201, {"full_name": "u/aura-files"})
        if p == "/gh/repos/u/aura-files/releases":
            seen["gh"].append({"release": json.loads(b)})
            return self.send(201, {"upload_url": BASE + "/up/repos/u/aura-files/releases/7/assets{?name,label}"})
        if p.startswith("/up/repos/u/aura-files/releases/7/assets?name="):
            name = urllib.parse.unquote(p.split("name=", 1)[1])
            seen["gh"].append({"asset": name, "bytes": len(b), "type": self.headers.get("Content-Type"), "auth": self.headers.get("Authorization")})
            return self.send(201, {"browser_download_url": "https://github.com/u/aura-files/releases/download/files-x/" + name,
                                   "url": "https://api.github.com/repos/u/aura-files/releases/assets/9"})
        if p == "/token":
            f = dict(urllib.parse.parse_qsl(b.decode()))
            seen["google"].append(f)
            ok = f.get("refresh_token") == REFRESH and f.get("client_secret") == CSECRET and f.get("grant_type") == "refresh_token"
            return self.send(200, {"access_token": "ya29.ACCESS"}) if ok else self.send(400, {"error": "invalid_grant"})
        if p.startswith("/drive?uploadType=resumable"):
            meta = json.loads(b)
            seen["drive"].append({"meta": meta, "auth": self.headers.get("Authorization"), "type": self.headers.get("X-Upload-Content-Type"),
                                  "length": self.headers.get("X-Upload-Content-Length")})
            if meta.get("parents") and state["folder_gone"]:
                return self.send(404, {"error": {"message": "File not found: FOLDER"}})
            return self.send(200, {}, headers={"Location": BASE + "/drive-session/1"})
        if p in ("/catbox", "/tempsh", "/gofile"):
            seen["host"].append({"host": p, "bytes": len(b), "has_file": b'filename="' in b})
            if state["hosts_down"] or p == "/catbox":
                return self.send(412, text="Invalid uploader")
            if p == "/tempsh":
                return self.send(200, text="https://temp.sh/abc/app.apk")
        self.send(404, {"message": "nope " + p})

    def do_PUT(self):
        p = self.path
        b = self.body()
        if p == "/drive-session/1":
            seen["drive"].append({"put": len(b)})
            return self.send(200, {"id": "F1", "webViewLink": "https://drive.google.com/file/d/F1/view"})
        if p.startswith("/bucket/"):
            seen["s3"].append({"path": p, "bytes": len(b), "auth": self.headers.get("Authorization"), "date": self.headers.get("x-amz-date"),
                               "sha": self.headers.get("x-amz-content-sha256"), "type": self.headers.get("Content-Type"), "host": self.headers.get("Host")})
            return self.send(200, text="")
        self.send(404, {"message": "nope " + p})


def main():
    home = tempfile.mkdtemp()
    os.environ.update({"HOME": home, "NO_PROXY": "127.0.0.1,localhost", "no_proxy": "127.0.0.1,localhost",
                       "AURA_GITHUB_API": BASE + "/gh", "AURA_GOOGLE_TOKEN_URL": BASE + "/token", "AURA_DRIVE_UPLOAD_URL": BASE + "/drive",
                       "AURA_CATBOX_URL": BASE + "/catbox", "AURA_TEMPSH_URL": BASE + "/tempsh", "AURA_GOFILE_URL": BASE + "/gofile"})
    for k in ("GH_TOKEN", "GITHUB_TOKEN", "HTTP_PROXY", "HTTPS_PROXY", "http_proxy", "https_proxy"):
        os.environ.pop(k, None)
    sys.path.insert(0, sys.argv[1])
    import exec_server as e
    srv = ThreadingHTTPServer(("127.0.0.1", PORT), H)
    threading.Thread(target=srv.serve_forever, daemon=True).start()

    work = os.path.join(home, "work")
    os.makedirs(work)
    apk = os.path.join(work, "app.apk")
    with open(apk, "wb") as f:
        f.write(os.urandom(300000))
    png = os.path.join(work, "shot.png")
    with open(png, "wb") as f:
        f.write(b"\x89PNG\r\n\x1a\n" + os.urandom(5000))

    def run(store, path, gh="ghs_TOKEN_123456"):
        task = {"gh": {"token": gh, "user": ""}, "store": e._store_clean(store), "keys": {}, "spec": {}}
        out, err = e._send_file(task, {"path": path})
        return out, err, task.get("sent_file"), task

    res = {}
    # GitHub: private repository made, a monthly release, the file uploaded
    out, err, sent, _ = run({"kind": "github", "repo": "aura-files", "public": False}, apk)
    made = [x for x in seen["gh"] if "made" in x][0]["made"]
    asset = [x for x in seen["gh"] if "asset" in x][0]
    assert not err, out
    assert made["private"] is True and made["auto_init"] is True and made["name"] == "aura-files", made
    assert asset["bytes"] == 300000 and asset["type"] == "application/vnd.android.package-archive" and asset["auth"] == "Bearer ghs_TOKEN_123456", asset
    assert asset["asset"].endswith("-app.apk"), asset
    assert sent["where"] == "github" and sent["url"].startswith("https://github.com/u/aura-files/releases/download/") and "path" not in sent, sent
    assert sent["ref"] == "https://api.github.com/repos/u/aura-files/releases/assets/9" and "Link: https://github.com/" in out, (sent, out)
    res["github"] = sent

    # Google Drive: token from the refresh token, upload into the folder
    drive = {"kind": "drive", "client_id": "cid.apps.googleusercontent.com", "client_secret": CSECRET, "refresh_token": REFRESH, "folder": "FOLDER"}
    out, err, sent, task = run(drive, apk)
    assert not err, out
    start, put = seen["drive"][0], seen["drive"][1]
    assert start["meta"] == {"name": "app.apk", "parents": ["FOLDER"]} and start["auth"] == "Bearer ya29.ACCESS" and start["length"] == "300000", start
    assert put == {"put": 300000}, put
    assert sent["where"] == "drive" and sent["ref"] == "F1" and sent["url"] == "https://drive.google.com/file/d/F1/view", sent
    secrets = e._task_secrets(task)
    assert REFRESH in secrets and CSECRET in secrets, "the Drive keys are hidden from every output"
    # the folder was deleted: the file goes to the top of the Drive
    state["folder_gone"] = True
    out, err, sent, _ = run(drive, apk)
    assert not err and sent["ref"] == "F1" and seen["drive"][-2]["meta"] == {"name": "app.apk"}, (out, seen["drive"][-3:])
    # a refused sign-in: the file goes to the phone, and the user is told why
    out, err, sent, _ = run(dict(drive, refresh_token="1//WRONG"), apk)
    assert not err and "path" in sent and sent.get("store_failed") == "drive" and "Sign in to Drive again" in out, (out, sent)
    assert "1//WRONG" not in out, "a key never shows"
    res["drive"] = True

    # S3-style storage: a signed PUT the storage accepts
    s3 = {"kind": "s3", "endpoint": BASE, "bucket": "bucket", "region": "auto", "access_key": "AKIDEXAMPLE", "secret_key": S3SECRET}
    out, err, sent, task = run(s3, apk)
    assert not err, out
    got = seen["s3"][0]
    assert got["bytes"] == 300000 and got["path"].startswith("/bucket/aura/") and got["path"].endswith("-app.apk"), got
    names, sig = e._sigv4("PUT", got["host"], got["path"], "", {"content-type": got["type"], "x-amz-content-sha256": got["sha"], "x-amz-date": got["date"]},
                          got["sha"], "AKIDEXAMPLE", S3SECRET, "auto", got["date"])
    assert got["auth"] == "AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/%s/auto/s3/aws4_request, SignedHeaders=%s, Signature=%s" % (got["date"][:8], names, sig), got
    assert sent["where"] == "s3" and sent["ref"] == got["path"][len("/bucket/"):], sent
    assert S3SECRET in e._task_secrets(task)
    res["s3"] = sent["ref"]

    # free hosts: catbox refuses this machine, temp.sh takes it
    out, err, sent, _ = run({"kind": "host"}, apk)
    assert not err and sent["where"] == "host" and sent["url"] == "https://temp.sh/abc/app.apk" and sent["ref"] == "post", (out, sent)
    assert [h["host"] for h in seen["host"]] == ["/catbox", "/tempsh"] and all(h["has_file"] and h["bytes"] > 300000 for h in seen["host"]), seen["host"]
    # every host refuses this machine: it goes to the phone, which uploads it itself
    state["hosts_down"] = True
    out, err, sent, _ = run({"kind": "host"}, apk)
    assert not err and "path" in sent and sent["store_failed"] == "host" and "uploads it from the phone" in out, (out, sent)
    res["host"] = True

    # a small picture is kept in GitHub and also comes to the phone, to show in the chat
    out, err, sent, _ = run({"kind": "github", "repo": "aura-files"}, png)
    assert not err and sent["where"] == "github" and os.path.isfile(sent["path"]), sent
    # the default: the phone fetches it, as before
    out, err, sent, _ = run(None, apk)
    assert not err and "where" not in sent and os.path.isfile(sent["path"]), sent
    res["image"] = True
    print(json.dumps({"ok": True, "res": res}))


main()
