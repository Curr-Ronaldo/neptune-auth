#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
把二进制拖到本文件上 → 黑框里输入版本号 → 自动上传到 Gitee Releases

用法：
    1) 直接把 Neptune.exe 拖到本 py 文件上
    2) 双击本文件（会让你粘贴路径）
    3) 命令行：python 拖拽上传客户端版本.py 路径\\Neptune.exe 1.1.0 [--yes]

发布规范（脚本统一执行）：
    tag    : v<版本号>              例如 v1.1.0
    标题   : Neptune v1.1.0
    附件名 : Neptune-<版本号>.exe
    说明   : 自动生成（文件名 / 大小 / sha256 / 构建时间）
完成后打印「版本号 + 直链」，去面板「版本发布」登记即可。

配置：tools/gitee.json（owner / repo / token），token 需要 projects 权限。
"""
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import time
from pathlib import Path

for _s in (sys.stdout, sys.stderr):
    try:
        _s.reconfigure(errors="replace", line_buffering=True)
    except Exception:
        pass

HERE = Path(__file__).resolve().parent


# ── 输出小工具 ────────────────────────────────────────────────────────────────
def say(msg=""):
    print(msg, flush=True)


def step(n, total, msg):
    say(f"[{n}/{total}] {msg} …")


def fail(msg, hint=None):
    say("")
    say(f"  ✗ {msg}")
    if hint:
        for line in hint.splitlines():
            say(f"    {line}")
    say("")


# ── 配置与工具 ────────────────────────────────────────────────────────────────
def load_conf():
    for cand in (HERE / "tools" / "gitee.json", HERE / "gitee.json"):
        if cand.is_file():
            cfg = json.loads(cand.read_text(encoding="utf-8"))
            for k in ("owner", "repo"):
                if not cfg.get(k):
                    raise RuntimeError(f"{cand.name} 缺少 {k}")
            if not cfg.get("token"):
                raise RuntimeError(f"{cand.name} 缺少 token（上传必须带令牌）")
            return cfg
    raise RuntimeError(f"缺少 Gitee 配置：{HERE / 'tools' / 'gitee.json'}")


def source_version():
    keys = HERE.parent / "外挂源码" / "Neptune_src" / "recovered" / "license" / "license_keys.hpp"
    if not keys.is_file():
        return None
    m = re.search(r'kClientVersion\s*=\s*"([0-9.]+)"', keys.read_text(encoding="utf-8", errors="replace"))
    return m.group(1) if m else None


def curl_json(url, token=None, method="GET", data=None, timeout=300):
    """调 Gitee JSON 接口（不上传文件，输出很短，直接捕获）"""
    cmd = ["curl", "-sS", "-m", str(timeout), "-X", method, url]
    if token:
        cmd += ["-H", f"Authorization: token {token}"]
    if data is not None:
        cmd += ["-H", "Content-Type: application/json", "-d", json.dumps(data, ensure_ascii=False)]
    out = subprocess.run(cmd, text=True, encoding="utf-8", errors="replace",
                         stdout=subprocess.PIPE, stderr=subprocess.STDOUT).stdout
    try:
        got = json.loads(out)
        return got if got is not None else {}
    except Exception:
        return {"_raw": out}


def load_panel_conf():
    """面板管理员凭据（用于上传后自动登记版本）"""
    for cand in (HERE / "tools" / "panel.json", HERE / "panel.json"):
        if cand.is_file():
            cfg = json.loads(cand.read_text(encoding="utf-8"))
            if cfg.get("base_url") and cfg.get("username") and cfg.get("password"):
                return cfg
            raise RuntimeError(f"{cand.name} 需要 base_url / username / password")
    return None


def panel_login(cfg):
    out = subprocess.run(
        ["curl", "-sS", "-m", "30", "-X", "POST",
         "-H", "Content-Type: application/json",
         "-d", json.dumps({"username": cfg["username"], "password": cfg["password"]}),
         cfg["base_url"].rstrip("/") + "/api/v1/admin/auth/login"],
        text=True, encoding="utf-8", errors="replace",
        stdout=subprocess.PIPE, stderr=subprocess.STDOUT).stdout
    try:
        got = json.loads(out)
    except Exception:
        raise RuntimeError(f"面板登录返回异常：{out[:200]}")
    tok = got.get("token")
    if not tok:
        raise RuntimeError(f"面板登录失败：{got.get('error') or got.get('message') or out[:200]}")
    return tok


def panel_register(cfg, token, ver, channel, url, digest, size, note=""):
    body = {"version": ver, "channel": channel, "download_url": url,
            "sha256": digest, "file_size": size}
    if note:
        body["changelog"] = note
    out = subprocess.run(
        ["curl", "-sS", "-m", "120", "-X", "POST",
         "-H", "Content-Type: application/json",
         "-H", f"Authorization: Bearer {token}",
         "-d", json.dumps(body, ensure_ascii=False),
         cfg["base_url"].rstrip("/") + "/api/v1/admin/releases/register"],
        text=True, encoding="utf-8", errors="replace",
        stdout=subprocess.PIPE, stderr=subprocess.STDOUT).stdout
    try:
        got = json.loads(out)
    except Exception:
        raise RuntimeError(f"登记返回异常：{out[:200]}")
    if not got.get("ok"):
        raise RuntimeError(got.get("error") or got.get("message") or out[:200])
    return got.get("item", {})

def human(n):
    return f"{n / 1024 / 1024:.2f} MB"


def sha256_of(path):
    h = hashlib.sha256()
    done = 0
    total = path.stat().st_size
    with path.open("rb") as fp:
        for chunk in iter(lambda: fp.read(4 * 1024 * 1024), b""):
            h.update(chunk)
            done += len(chunk)
            pct = int(done * 100 / total) if total else 100
            print(f"\r  计算 sha256 … {pct:3d}%", end="", flush=True)
    print("", flush=True)
    return h.hexdigest()


def normalize_path(raw):
    """拖拽/粘贴都可能带引号（含中文引号）和多余空白"""
    s = (raw or "").replace("\ufeff", "").strip()
    for q in ('"', "'", "“", "”", "‘", "’"):
        s = s.strip(q)
    return s.strip().strip('"').strip("'")


def ask_version(default):
    hint = f"（直接回车用 {default}）" if default else ""
    while True:
        raw = input(f"版本号{hint}：")
        ver = (raw or "").replace("\ufeff", "").strip().strip('"').strip("'") or default
        if re.fullmatch(r"\d+(\.\d+){1,3}", ver or ""):
            return ver
        say("  格式不对，应形如 1.1.0（1~4 段数字）")


# ── 主流程 ────────────────────────────────────────────────────────────────────
def main():
    say("=" * 62)
    say("   Neptune 客户端发布 —— 上传到 Gitee Releases")
    say("=" * 62)

    raw = sys.argv[1] if len(sys.argv) > 1 else ""
    if not raw:
        say("")
        raw = input("把 exe 拖进来（或粘贴完整路径）后回车：")
    target = normalize_path(raw)
    if not target:
        fail("没拿到文件路径", "拖拽失败时，可以双击本脚本再粘贴路径。")
        return 2

    exe = Path(target)
    say("")
    say(f"文件      : {exe}")
    if not exe.is_file():
        fail(f"找不到这个文件：{exe}",
             "常见原因：\n"
             "  · 路径里有多余空格或中文引号\n"
             "  · 这个配置还没编译（比如 ReleasePacked 没生成）\n"
             "  · 路径被换行截断\n"
             f"现有可用产物：\n"
             f"  {HERE.parent / '外挂源码' / 'Neptune_src' / 'bin' / 'x64' / 'Debug' / 'Neptune.exe'}\n"
             f"  {HERE.parent / '外挂源码' / 'Neptune_src' / 'bin' / 'x64' / 'Release' / 'Neptune.exe'}")
        return 2

    size = exe.stat().st_size
    if size == 0:
        fail("文件是 0 字节（编译没成功？）")
        return 2

    try:
        cfg = load_conf()
    except RuntimeError as e:
        fail(str(e), "配置示例：{\"owner\":\"用户名\",\"repo\":\"仓库\",\"token\":\"私人令牌\"}")
        return 2

    owner, repo, token = cfg["owner"], cfg["repo"], cfg["token"]
    api = "https://gitee.com/api/v5"
    src_ver = source_version()
    m = re.search(r"(\d+(?:\.\d+){1,3})", exe.stem)
    default_ver = src_ver or (m.group(1) if m else "")

    say(f"大小      : {human(size)}")
    say(f"仓库      : {owner}/{repo}")
    say(f"源码版本  : {src_ver or '未读到'}")
    say("")
    say(f"sha256  : 先算一下（{human(size)}，几秒）")
    digest = sha256_of(exe)

    if len(sys.argv) > 2 and re.fullmatch(r"\d+(\.\d+){1,3}", sys.argv[2].strip()):
        ver = sys.argv[2].strip()
        say(f"版本号  : {ver}（来自命令行参数）")
    else:
        ver = ask_version(default_ver)

    if src_ver and ver != src_ver:
        say("")
        say(f"⚠ 源码里 kClientVersion = {src_ver}，和你填的 {ver} 不一致。")
        say("  客户端更新后按编译进去的版本上报，可能一直提示要更新。")
        if "--yes" in sys.argv or os.environ.get("NP_PUBLISH_YES") == "1":
            say("  （--yes，继续）")
        else:
            try:
                if input("  仍然继续？(y/N)：").strip().lower() != "y":
                    say("已取消")
                    return 1
            except EOFError:
                say("已取消（非交互环境，确认无误可加 --yes）")
                return 1

    tag = f"v{ver}"
    asset_name = f"Neptune-{ver}.exe"

    # 1) 检查是否重复
    step(1, 5, f"检查 {tag} 是否已发布")
    exist = curl_json(f"{api}/repos/{owner}/{repo}/releases/tags/{tag}", token)
    if exist.get("id"):
        fail(f"{tag} 这个版本已经发过了",
             f"要去重发，先到 Gitee 删除该 release：\n"
             f"  https://gitee.com/{owner}/{repo}/releases")
        return 3
    say("      没有被占用")

    # 2) 创建 release
    step(2, 5, f"创建 release {tag}")
    stamp = time.strftime("%Y-%m-%d %H:%M")
    note = (f"Neptune {ver}\n\n"
            f"- 文件：{asset_name}\n"
            f"- 大小：{human(size)}\n"
            f"- sha256：{digest}\n"
            f"- 构建：{stamp}\n")
    rel = curl_json(f"{api}/repos/{owner}/{repo}/releases", token, "POST", {
        "tag_name": tag,
        "name": f"Neptune {tag}",
        "body": note,
        "target_commitish": "master",
        "prerelease": False,
    })
    rid = rel.get("id")
    if not rid:
        fail(f"创建 release 失败：{rel.get('message') or rel.get('_raw', '')}")
        return 4
    say(f"      release id = {rid}")

    # 3) 上传（用规范文件名，带进度条）
    step(3, 5, f"上传 {asset_name}（{human(size)}，网速约 300~600 KB/s，请等进度条跑到 100%）")
    tmpdir = Path(tempfile.mkdtemp(prefix="np_pub_"))
    staged = tmpdir / asset_name
    try:
        shutil.copy2(exe, staged)
        # 继承 stdio，让 curl 的进度条直接画在控制台上（之前的版本把输出吞了，看着像卡死）
        proc = subprocess.run(
            ["curl", "--progress-bar", "-m", "1800",
             "-H", f"Authorization: token {token}",
             "-F", f"file=@{staged}",
             f"{api}/repos/{owner}/{repo}/releases/{rid}/attach_files"],
            text=True, encoding="utf-8", errors="replace",
            stdout=subprocess.PIPE)
        payload = proc.stdout
    finally:
        shutil.rmtree(tmpdir, ignore_errors=True)
    try:
        up = json.loads(payload)
    except Exception:
        up = {"_raw": payload}
    url = up.get("browser_download_url")
    if not url:
        fail(f"上传失败：{up.get('message') or up.get('_raw', '')[:200]}")
        say(f"  该 release 已创建但没附件，可以去删掉：https://gitee.com/{owner}/{repo}/releases")
        return 5
    say(f"      上传完成")

    # 4) 校验直链
    step(4, 5, "校验直链能不能下")
    code = subprocess.run(["curl", "-s", "-o", os.devnull, "-L", "-m", "300", "-w", "%{http_code}", url],
                          text=True, stdout=subprocess.PIPE).stdout.strip()
    say(f"      HTTP {code}")

    # 5) 自动登记到面板（有 tools/panel.json 就做，否则只打印）
    registered = False
    panel_note = ""
    if "--no-register" not in sys.argv:
        try:
            panel = load_panel_conf()
        except RuntimeError as e:
            panel = None
            panel_note = str(e)
        if panel:
            step(5, 5, "登记到面板（服务端只 HEAD 校验大小，不下载整包）")
            try:
                tok = panel_login(panel)
                panel_register(panel, tok, ver, "gitee", url, digest, size)
                registered = True
                say(f"      登记成功：{ver} 已设为当前版本")
            except RuntimeError as e:
                panel_note = str(e)
                say(f"      ✗ 自动登记失败：{panel_note}")
        else:
            panel_note = panel_note or "没有 tools/panel.json"
    else:
        panel_note = "用了 --no-register"

    say("")
    say("=" * 62)
    if registered:
        say("   ✅ 已上传并登记，用户下次启动自动更新到该版本")
    else:
        say("   上传成功，但没自动登记 —— 去面板填下面两行")
    say("-" * 62)
    say(f"版本号 : {ver}")
    say(f"直链   : {url}")
    say("-" * 62)
    say(f"大小   : {human(size)}")
    say(f"sha256 : {digest}")
    if not registered and panel_note:
        say(f"原因   : {panel_note}")
    say(f"面板   : https://panel.n7yeut.com/admin_panel/releases")
    say("=" * 62)
    return 0


if __name__ == "__main__":
    code = 1
    try:
        code = main()
    except KeyboardInterrupt:
        say("\n已中断")
        code = 130
    except Exception as e:
        fail(f"脚本异常：{type(e).__name__}: {e}")
        code = 1
    finally:
        # 双击运行时停住，方便看结果；管道/脚本调用时直接退出
        try:
            if os.name == "nt" and sys.stdin and sys.stdin.isatty():
                input("\n按回车键关闭…")
        except Exception:
            pass
    sys.exit(code if isinstance(code, int) else 0)
