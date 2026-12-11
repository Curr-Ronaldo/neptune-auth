"""验证：注册后没有时长 -> 登录被拒；充值后 -> 登录成功。"""
import hashlib
import hmac
import json
import time
import urllib.error
import urllib.request
from urllib.parse import urlparse

SECRET = "neptune-req-hmac-CHANGE-ME-8f2c4b6a9d1e3f507b8c9d0e1f2a3b4c"
BASE = "http://127.0.0.1:8081/api/v1/client"
HWID = "TIMEGATE-HWID-0001"
U, P = "timegate01", "pass123456"
seq = int(time.time() * 1000)


def call(method, path, body="", nonce=""):
    global seq
    seq += 1
    ts = str(int(time.time()))
    cp = urlparse(BASE).path + path.split("?")[0]
    bh = hashlib.sha256(body.encode()).hexdigest()
    can = "\n".join([method, cp, ts, str(seq), nonce, bh])
    sig = hmac.new(SECRET.encode(), can.encode(), hashlib.sha256).hexdigest()
    req = urllib.request.Request(BASE + path, method=method,
                                 data=body.encode() if method != "GET" else None)
    req.add_header("X-Np-Hwid", HWID)
    req.add_header("X-Np-Ts", ts)
    req.add_header("X-Np-Seq", str(seq))
    req.add_header("X-Np-Sig", sig)
    if nonce:
        req.add_header("X-Np-Nonce", nonce)
    if method != "GET":
        req.add_header("Content-Type", "application/json; charset=utf-8")
    try:
        with urllib.request.urlopen(req, timeout=10) as r:
            return r.status, json.loads(r.read() or b"{}")
    except urllib.error.HTTPError as e:
        try:
            return e.code, json.loads(e.read() or b"{}")
        except Exception:
            return e.code, {}


def nonce():
    _, o = call("GET", "/challenge?hwid=" + HWID)
    return o.get("nonce_id", "")


print("[register]", call("POST", "/register",
                         json.dumps({"username": U, "password": P, "hwid": HWID})))
code, body = call("POST", "/login",
                  json.dumps({"username": U, "password": P, "hwid": HWID}), nonce())
print("[login 未充值]", code, body)
