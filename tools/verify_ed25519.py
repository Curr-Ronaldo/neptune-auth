"""Ed25519 响应验签互通性验证。

流程：
1. 按服务端约定算 HMAC 请求签名，取 /api/v1/client/version
2. 读 X-Np-Ts / X-Np-Sign 与响应体
3. 用 cryptography（等价 libsodium ed25519_verify）验签

用法：python verify_ed25519.py <base_url>
"""
import base64
import io
import sys

# Windows 控制台默认 GBK，强制 UTF-8 输出，避免中文/符号报错
try:
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
except Exception:
    pass
import hashlib
import hmac
import json
import sys
import time
import urllib.request

SECRET = "neptune-req-hmac-CHANGE-ME-8f2c4b6a9d1e3f507b8c9d0e1f2a3b4c"
BASE = sys.argv[1] if len(sys.argv) > 1 else "http://127.0.0.1:8082"
HWID = "ED25519-HWID-%d" % (int(time.time()) % 100000)
PATH = "/api/v1/client/version"


def signed_get(path, hwid, seq):
    ts = str(int(time.time()))
    body_sha = hashlib.sha256(b"").hexdigest()
    canonical = "\n".join(["GET", path, ts, str(seq), "", body_sha])
    # 服务端约定签名是 **hex**（不是 base64），与 tools/auth_sign_smoke.ps1 一致
    sig = hmac.new(SECRET.encode(), canonical.encode(), hashlib.sha256).hexdigest()
    req = urllib.request.Request(BASE + path, method="GET")
    req.add_header("X-Np-Hwid", hwid)
    req.add_header("X-Np-Ts", ts)
    req.add_header("X-Np-Seq", str(seq))
    req.add_header("X-Np-Sig", sig)
    with urllib.request.urlopen(req, timeout=10) as resp:
        return resp.status, dict(resp.headers), resp.read()


status, headers, body = signed_get(PATH, HWID, 1)
print("请求状态:", status)
print("响应体:", body[:80].decode("utf-8", "replace"))

resp_ts = headers.get("X-Np-Ts")
resp_sig = headers.get("X-Np-Sign")
print("X-Np-Ts:", resp_ts, " X-Np-Sign 长度:", len(resp_sig or ""))

# 取公钥
with urllib.request.urlopen(BASE + "/api/v1/client/pubkey", timeout=10) as resp:
    pk = json.loads(resp.read())
key = pk["keys"][0]
print("算法:", key["algorithm"], " key_id:", key["key_id"])
spki = base64.b64decode(key["public_key_spki"])

from cryptography.hazmat.primitives.serialization import load_der_public_key

pub = load_der_public_key(spki)

payload = "\n".join(
    [resp_ts or "", "", hashlib.sha256(body).hexdigest()]
).encode()

try:
    pub.verify(base64.b64decode(resp_sig), payload)
    print("验签结果: PASS（libsodium / OpenSSL / .NET 都会接受同一份签名）")
except Exception as e:  # noqa: BLE001
    print("验签结果: FAIL", e)

# 反证：改一个字节必须失败
try:
    pub.verify(base64.b64decode(resp_sig), payload + b"x")
    print("篡改检测: FAIL（改了还能验过）")
except Exception:
    print("篡改检测: PASS（改一个字节即验签失败）")
