#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
发布版本.py —— 把打包好的 Neptune.vmp.exe 拖到这个脚本上，全自动发布

自动完成：
  1. 读 PE 头里的编译时间 → MMDD（例：1212）
  2. 查面板当天已经发到第几个字母（A..Z，一天最多 26 个）
  3. 复制成 Neptune<MMDD><字母>.exe（例：Neptune1212A.exe）
  4. 上传到 Gitee Releases（tag = v<版本号>，附件名 = 新文件名）
  5. 登记到面板「资料与设置 → 版本发布」，默认设为当前版本

用法（拖拽即可）：
    Neptune.vmp.exe  →  拖到本脚本上

命令行：
    python tools\\发布版本.py                          # 用默认 ReleasePacked 产物
    python tools\\发布版本.py 路径\\Neptune.vmp.exe
    python tools\\发布版本.py 路径\\Neptune.vmp.exe --version 1.0.12
    python tools\\发布版本.py 路径\\Neptune.vmp.exe --dry-run     # 只算名字/版本，不上传
    python tools\\发布版本.py 路径\\Neptune.vmp.exe --server http://127.0.0.1:8081
    python tools\\发布版本.py 路径\\Neptune.vmp.exe --no-publish   # 登记但不设为当前
    python tools\\发布版本.py 路径\\Neptune.vmp.exe --sign         # 上传前先调 给EXE签名.py

命名规则：Neptune + MMDD + 字母，例 Neptune1209A / Neptune1209B … Neptune1209Z。
          字母按「当天已发布的版本」自动往后排，第二天从 A 重新开始。
"""

import argparse
import datetime as _dt
import hashlib
import json
import os
import re
import shutil
import struct
import subprocess
import sys
import tempfile
import time
import urllib.request
import urllib.error
from pathlib import Path

for _s in (sys.stdout, sys.stderr):
    try:
        _s.reconfigure(errors="replace")
    except Exception:
        pass

TOOLS = Path(__file__).resolve().parent
REPO = TOOLS.parent
SRC = REPO.parent / "外挂源码" / "Neptune_src"
CONF_GITEE = TOOLS / "gitee.json"
CONF_PANEL = TOOLS / "panel.json"
DEFAULT_EXE = SRC / "bin" / "x64" / "ReleasePacked" / "Neptune.vmp.exe"
FALLBACK_EXE = SRC / "bin" / "x64" / "ReleasePacked" / "Neptune.exe"
SIGN_SCRIPT = TOOLS / "给EXE签名.py"

LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"


# ── 基础工具 ─────────────────────────────────────────────────────────────
def human(n: int) -> str:
    return f"{n / 1024 / 1024:.2f} MB"


def sha256_of(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def pe_compile_time(path: Path) -> _dt.datetime:
    """读 PE 头 TimeDateStamp（UTC 秒）→ 本地时间。编译器写入的就是编译时刻。"""
    with path.open("rb") as f:
        head = f.read(0x400)
    if head[:2] != b"MZ":
        raise SystemExit(f"不是有效的 PE 文件：{path}")
    e_lfanew = struct.unpack_from("<I", head, 0x3C)[0]
    with path.open("rb") as f:
        f.seek(e_lfanew)
        sig = f.read(4)
        if sig != b"PE\0\0":
            raise SystemExit(f"PE 签名不对：{path}")
        # COFF 头：Machine(2) + NumberOfSections(2) 之后才是 TimeDateStamp
        f.read(4)
        stamp = struct.unpack("<I", f.read(4))[0]
    # /Brepro（确定性构建）会把 TimeDateStamp 写成哈希 → 解析出来是 1970 年，
    # 这种情况退回文件修改时间（VMP 产物的 mtime ≈ 打包/编译时刻）。
    now = int(_dt.datetime.now().timestamp())
    if stamp == 0 or not (1577836800 <= stamp <= now + 86400):
        return _dt.datetime.fromtimestamp(path.stat().st_mtime)
    return _dt.datetime.fromtimestamp(stamp).astimezone()


def http_json(url: str, token: str | None = None, method: str = "GET",
              body: dict | None = None, timeout: int = 60) -> dict:
    data = None
    headers = {
        # Cloudflare 会拦 python-urllib 的默认 UA（error code: 1010），伪装成浏览器
        "User-Agent": ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                       "(KHTML, like Gecko) Chrome/126.0 Safari/537.36"),
        "Accept": "application/json",
    }
    if body is not None:
        data = json.dumps(body, ensure_ascii=False).encode("utf-8")
        headers["Content-Type"] = "application/json; charset=utf-8"
    if token:
        # Gitee 要 "token xxx"，本地面板要 "Bearer xxx" —— 混用会 401
        headers["Authorization"] = (f"token {token}" if "gitee.com" in url else f"Bearer {token}")
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            raw = resp.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", "replace")
        raise SystemExit(f"接口失败 {method} {url}\n  HTTP {e.code}: {raw[:400]}")
    except Exception as e:
        raise SystemExit(f"接口失败 {method} {url}\n  {e}")
    try:
        return json.loads(raw) if raw.strip() else {}
    except Exception:
        return {"_raw": raw}


def curl_multipart(url: str, token: str, field: str, path: Path, timeout: int = 1800) -> dict:
    cmd = ["curl", "-sS", "-m", str(timeout), "-X", "POST", url,
           "-H", f"Authorization: token {token}",
           "-F", f"{field}=@{path}"]
    out = subprocess.run(cmd, text=True, encoding="utf-8", errors="replace",
                         stdout=subprocess.PIPE, stderr=subprocess.STDOUT).stdout
    try:
        data = json.loads(out)
        return data if isinstance(data, dict) else {}
    except Exception:
        return {"_raw": out}


# ── 配置 ─────────────────────────────────────────────────────────────────
def load_gitee() -> dict:
    if not CONF_GITEE.is_file():
        raise SystemExit(f"缺少 {CONF_GITEE}（owner / repo / token）")
    cfg = json.loads(CONF_GITEE.read_text(encoding="utf-8"))
    for k in ("owner", "repo", "token"):
        if not cfg.get(k):
            raise SystemExit(f"gitee.json 缺少 {k}")
    return cfg


def load_panel(server_override: str | None) -> dict:
    if not CONF_PANEL.is_file():
        raise SystemExit(f"缺少 {CONF_PANEL}（base_url / username / password）")
    cfg = json.loads(CONF_PANEL.read_text(encoding="utf-8-sig"))
    if server_override:
        cfg["base_url"] = server_override
    cfg["base_url"] = cfg.get("base_url", "").rstrip("/")
    return cfg


def admin_token(panel: dict) -> str:
    res = http_json(f"{panel['base_url']}/api/v1/admin/auth/login", method="POST",
                    body={"username": panel["username"], "password": panel["password"]})
    token = res.get("token")
    if not token:
        raise SystemExit(f"登录面板失败：{res}")
    return token


# ── 版本与命名 ────────────────────────────────────────────────────────────
def releases(panel: dict, token: str) -> list[dict]:
    res = http_json(f"{panel['base_url']}/api/v1/admin/releases?page=1&page_size=200",
                    token=token)
    return res.get("items") or []


def next_letter(items: list[dict], mmdd: str) -> str:
    """当天已用到第几个字母：Neptune<MMDD><字母>.exe 里取最大字母 +1。"""
    used = set()
    pattern = re.compile(rf"Neptune{mmdd}([A-Z])\.exe$", re.IGNORECASE)
    for it in items:
        name = str(it.get("file_name") or "")
        m = pattern.search(name)
        if m:
            used.add(m.group(1).upper())
    for letter in LETTERS:
        if letter not in used:
            return letter
    raise SystemExit(f"{mmdd} 当天 A~Z 已用完（26 个版本），请等明天或换日期命名")


def next_version(items: list[dict]) -> str:
    best = (0, 0, 0)
    for it in items:
        v = str(it.get("version") or "")
        m = re.fullmatch(r"(\d+)(?:\.(\d+))?(?:\.(\d+))?", v)
        if not m:
            continue
        nums = tuple(int(x) if x else 0 for x in m.groups())
        if nums > best:
            best = nums
    major, minor, patch = best
    if best == (0, 0, 0):
        return "1.0.1"
    return f"{major}.{minor}.{patch + 1}"


# ── 主流程 ────────────────────────────────────────────────────────────────
def main() -> None:
    ap = argparse.ArgumentParser(description="拖入 Neptune.vmp.exe 自动发布")
    ap.add_argument("file", nargs="?", help="打包后的 exe（拖拽时自动传入）")
    ap.add_argument("--version", help="手动指定版本号（默认在当前最大版本上 +1）")
    ap.add_argument("--channel", default="gitee", help="渠道标识（默认 gitee）")
    ap.add_argument("--server", help="面板地址（默认取 tools/panel.json 的 base_url）")
    ap.add_argument("--panel-user", help="覆盖面板账号（默认取 panel.json）")
    ap.add_argument("--panel-pass", help="覆盖面板密码（默认取 panel.json）")
    ap.add_argument("--no-publish", action="store_true", help="登记但不设为当前版本")
    ap.add_argument("--sign", action="store_true", help="上传前先调用 给EXE签名.py")
    ap.add_argument("--dry-run", action="store_true", help="只计算，不上传不登记")
    args = ap.parse_args()

    exe = Path(args.file) if args.file else (DEFAULT_EXE if DEFAULT_EXE.is_file() else FALLBACK_EXE)
    exe = exe.expanduser()
    if not exe.is_file():
        raise SystemExit(f"找不到 exe：{exe}\n先编译 ReleasePacked，或把 exe 拖到本脚本上")

    gitee = load_gitee()
    panel = load_panel(args.server)
    if args.panel_user:
        panel["username"] = args.panel_user
    if args.panel_pass:
        panel["password"] = args.panel_pass
    token = admin_token(panel)
    items = releases(panel, token)

    compiled = pe_compile_time(exe)
    mmdd = compiled.strftime("%m%d")
    letter = next_letter(items, mmdd)
    new_name = f"Neptune{mmdd}{letter}.exe"
    version = (args.version or "").strip() or next_version(items)
    if not re.fullmatch(r"\d+(\.\d+){1,3}", version):
        raise SystemExit(f"版本号格式应为 1.0.12 这样：{version}")

    print("=" * 60)
    print(f"源文件    : {exe}")
    print(f"编译时间  : {compiled:%Y-%m-%d %H:%M:%S}  → MMDD={mmdd}")
    print(f"命名      : {new_name}")
    print(f"版本号    : {version}   渠道: {args.channel}")
    print(f"面板      : {panel['base_url']}")
    print("=" * 60)

    workdir = Path(tempfile.mkdtemp(prefix="neptune_release_"))
    staged = workdir / new_name
    shutil.copy2(exe, staged)
    print(f"[1/5] 已复制到 {staged}")

    if args.sign:
        if not SIGN_SCRIPT.is_file():
            print("      ! 找不到 给EXE签名.py，跳过签名")
        else:
            print(f"[2/5] 调签名脚本：{SIGN_SCRIPT.name}")
            r = subprocess.run([sys.executable, str(SIGN_SCRIPT), str(staged)],
                               text=True, encoding="utf-8", errors="replace")
            if r.returncode != 0:
                raise SystemExit("签名失败，终止发布")
    else:
        print("[2/5] 跳过签名（需要就加 --sign）")

    size = staged.stat().st_size
    digest = sha256_of(staged)
    print(f"[3/5] 大小 {human(size)}   sha256 {digest[:16]}…")

    if args.dry_run:
        print("[dry-run] 到此为止：未上传、未登记")
        print(f"  预计直链：https://gitee.com/{gitee['owner']}/{gitee['repo']}"
              f"/releases/download/v{version}/{new_name}")
        return

    api = "https://gitee.com/api/v5"
    owner, repo, gtoken = gitee["owner"], gitee["repo"], gitee["token"]
    tag = f"v{version}"

    exist = http_json(f"{api}/repos/{owner}/{repo}/releases/tags/{tag}", token=gtoken)
    if isinstance(exist, dict) and exist.get("id"):
        raise SystemExit(f"Gitee 上 release {tag} 已存在（版本发过了）。"
                         f"先去 Gitee 删掉它，或用 --version 换一个版本号")

    print(f"[4/5] 创建 release {tag} 并上传 {new_name} …")
    rel = http_json(f"{api}/repos/{owner}/{repo}/releases", token=gtoken, method="POST",
                    body={"tag_name": tag, "name": f"Neptune {tag}",
                          "body": f"{new_name}", "target_commitish": "master",
                          "prerelease": False})
    rid = rel.get("id")
    if not rid:
        raise SystemExit(f"创建 release 失败：{rel.get('message') or rel.get('_raw', '')[:300]}")
    t0 = time.time()
    up = curl_multipart(f"{api}/repos/{owner}/{repo}/releases/{rid}/attach_files",
                        gtoken, "file", staged)
    url = up.get("browser_download_url")
    if not url:
        raise SystemExit(f"上传失败：{up.get('message') or str(up)[:300]}")
    print(f"      上传完成，用时 {time.time() - t0:.1f}s")
    print(f"      直链 {url}")

    print("[5/5] 登记到面板 …")
    reg = http_json(f"{panel['base_url']}/api/v1/admin/releases/register", token=token,
                    method="POST",
                    body={"version": version, "channel": args.channel,
                          "download_url": url, "changelog": f"自动发布 {new_name}",
                          "force_update": 0, "sha256": digest, "file_size": size})
    item = reg.get("item") or {}
    rid_panel = item.get("id")
    print(f"      登记成功 id={rid_panel} file_name={item.get('file_name')}")

    if not args.no_publish and rid_panel:
        http_json(f"{panel['base_url']}/api/v1/admin/releases/{rid_panel}/publish",
                  token=token, method="POST", body={})
        print("      已设为当前版本")

    print()
    print("=" * 60)
    print(f"发布完成：{new_name}")
    print(f"版本号  : {version}")
    print(f"直链    : {url}")
    print(f"大小    : {human(size)}")
    print(f"sha256  : {digest}")
    print("=" * 60)


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        sys.exit(130)
