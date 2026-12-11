"""用户名长度策略验证：3 位应被拒，6 位应通过。

用法：python check_username_policy.py [base_url]
"""
import base64
import hashlib
import hmac
import json
import sys
import time
import urllib.error
import urllib.request
from urllib.parse import urlparse

SECRET = "neptune-req-hmac-CHANGE-ME-8f2c4b6a9d1e3f507b8c9d0e1f2a3b4c"
BASE = sys.argv[1] if len(sys.argv) > 1 else "http://127.0.0.1:8081/api/v1/client"
BASE = BASE.rstrip("/")
HWID = "POLICY-HWID-0001"

seq = int(time.time() * 1000)


def call(method, path, body="", nonce=""):
    global seq
    seq += 1
    ts = str(int(time.time()))
    # canonical 的 PATH 用完整 URI（服务端取 requestURI），不是相对路径
    canon_path = urlparse(BASE).path + path.split("?")[0]
    body_sha = hashlib.sha256(body.encode()).hexdigest()
    canonical = "\n".join([method, canon_path, ts, str(seq), nonce, body_sha])
    sig = hmac.new(SECRET.encode(), canonical.encode(), hashlib.sha256).hexdigest()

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
        with urllib.request.urlopen(req, timeout=10) as resp:
            return resp.status, resp.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode("utf-8", "replace")


def register(user, pwd):
    body = json.dumps({"username": user, "password": pwd, "hwid": HWID})
    return call("POST", "/register", body)


for name in ("abc", "abcdef"):
    code, text = register(name, "pass123456")
    print(f"[register {name!r}] status={code}  {text[:120]}")
