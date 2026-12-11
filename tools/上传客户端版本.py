#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
publish_exe.py —— 输入版本号，自动把客户端 exe 传到 Gitee Releases，输出直链

用法：
    python tools\\publish_exe.py                 # 交互输入版本号
    python tools\\publish_exe.py 1.1.0           # 指定版本号
    python tools\\publish_exe.py 1.1.0 --file 路径\\Neptune.exe
    python tools\\publish_exe.py 1.1.0 --dry-run  # 只检查，不上传

做完输出：
    版本号 : 1.1.0
    直链   : https://gitee.com/<owner>/<repo>/releases/download/v1.1.0/Neptune.exe
    大小   : 16.3 MB
    sha256 : xxxxxxxx...
把「版本号 + 直链」填到 面板 → 资料与设置 → 版本发布 → 登记即可。

前提：tools/gitee.json 里配好 owner / repo / token（token 需 projects 权限）。
"""
import argparse
import json
import os
import re
import subprocess
import sys
import time
from pathlib import Path

for _s in (sys.stdout, sys.stderr):
    try:
        _s.reconfigure(errors="replace")
    except Exception:
        pass

REPO = Path(__file__).resolve().parent.parent
CONF = REPO / "tools" / "gitee.json"
KEYS = (REPO.parent / "外挂源码" / "Neptune_src" / "recovered" / "license" / "license_keys.hpp")
DEFAULT_EXE = REPO.parent / "外挂源码" / "Neptune_src" / "bin" / "x64" / "Debug" / "Neptune.exe"
ASSET_NAME = "Neptune.exe"


def load_conf():
    if not CONF.is_file():
        raise SystemExit(
            f"缺少 {CONF}\n"
            '内容示例：{"owner":"你的gitee用户名","repo":"neptune_-runtime","token":"私人令牌"}'
        )
    cfg = json.loads(CONF.read_text(encoding="utf-8"))
    for k in ("owner", "repo"):
        if not cfg.get(k):
            raise SystemExit(f"gitee.json 缺少 {k}")
    if not cfg.get("token"):
        raise SystemExit("gitee.json 缺少 token（上传必须带令牌）")
    return cfg


def source_version():
    """读源码里编译进去的版本号，用来校验"填的版本"和"实际打进去的版本"是否一致"""
    if not KEYS.is_file():
        return None
    m = re.search(r'kClientVersion\s*=\s*"([0-9.]+)"', KEYS.read_text(encoding="utf-8", errors="replace"))
    return m.group(1) if m else None


def curl_json(url, token=None, method="GET", data=None, files=None, timeout=600):
    cmd = ["curl", "-sS", "-m", str(timeout), "-X", method, url]
    if token:
        cmd += ["-H", f"Authorization: token {token}"]
    if data is not None:
        cmd += ["-H", "Content-Type: application/json", "-d", json.dumps(data, ensure_ascii=False)]
    if files:
        for k, v in files.items():
            cmd += ["-F", f"{k}=@{v}"]
    out = subprocess.run(cmd, text=True, encoding="utf-8", errors="replace",
                         stdout=subprocess.PIPE, stderr=subprocess.STDOUT).stdout
    try:
        data = json.loads(out)
        # Gitee 在资源不存在时会返回字符串 "null"，json.loads 得到 None
        return data if data is not None else {}
    except Exception:
        return {"_raw": out}


def human(n):
    return f"{n / 1024 / 1024:.2f} MB"


def main():
    ap = argparse.ArgumentParser(description="上传客户端 exe 到 Gitee Releases")
    ap.add_argument("version", nargs="?", help="版本号，如 1.1.0")
    ap.add_argument("--file", default=str(DEFAULT_EXE), help="要上传的 exe 路径")
    ap.add_argument("--asset", default=ASSET_NAME, help="Gitee 附件名（默认 Neptune.exe）")
    ap.add_argument("--dry-run", action="store_true", help="只检查，不上传")
    ap.add_argument("--tag", help="覆盖 release tag（仅调试用，默认 v<版本号>）")
    ap.add_argument("--force", action="store_true", help="版本号与源码不一致时也继续")
    args = ap.parse_args()

    cfg = load_conf()
    api = "https://gitee.com/api/v5"
    owner, repo, token = cfg["owner"], cfg["repo"], cfg["token"]

    ver = (args.version or "").strip()
    if not ver:
        ver = input("版本号（如 1.1.0）：").strip()
    if not re.fullmatch(r"\d+(\.\d+){1,3}", ver):
        raise SystemExit("版本号格式应为 1.1.0 这样（1~4 段数字）")

    exe = Path(args.file)
    if not exe.is_file():
        raise SystemExit(f"找不到 exe：{exe}\n先编译（Debug x64），或用 --file 指定路径")

    src_ver = source_version()
    print(f"\n仓库      : {owner}/{repo}")
    print(f"exe       : {exe}  ({human(exe.stat().st_size)})")
    print(f"源码版本  : {src_ver or '读取失败'}")
    print(f"发布版本  : {ver}")
    if src_ver and src_ver != ver:
        print(f"\n⚠ 警告：源码里 kClientVersion = {src_ver}，和你填的 {ver} 不一致。")
        print("         客户端更新后会按编译进去的版本号上报，可能造成「一直提示要更新」的死循环。")
        print("         正确做法：先改 kClientVersion 重新编译，再发。")
        if args.force:
            print("         （--force，继续）")
        else:
            try:
                answer = input("仍然继续？(y/N)：")
            except EOFError:
                answer = ""
            if answer.strip().lower() != "y":
                raise SystemExit("已取消（非交互环境；确认无误可加 --force）")


    tag = args.tag or f"v{ver}"
    # 先确认这个 tag 还没发过（Gitee 同一 tag 不能建第二个 release）
    exist = curl_json(f"{api}/repos/{owner}/{repo}/releases/tags/{tag}", token)
    if exist.get("id"):
        raise SystemExit(f"release {tag} 已存在（版本发过了？）。要重新发就先在 Gitee 删掉它。")

    if args.dry_run:
        print(f"\n[dry-run] 检查通过，将创建 release {tag}，上传附件 {args.asset}，直链：")
        print(f"  https://gitee.com/{owner}/{repo}/releases/download/{tag}/{args.asset}")
        return

    # 1) 建 release
    print(f"\n[1/3] 创建 release {tag} …")
    body = {"tag_name": tag, "name": f"Neptune {tag}", "body": "客户端自动更新",
            "target_commitish": "master", "prerelease": False}
    rel = curl_json(f"{api}/repos/{owner}/{repo}/releases", token, "POST", body)
    rid = rel.get("id")
    if not rid:
        msg = rel.get("message") or rel.get("_raw", "")
        raise SystemExit(f"创建 release 失败：{msg}\n（如果提示标签已存在，说明这个版本发过了）")
    print(f"      release id = {rid}")

    # 2) 上传附件
    print(f"[2/3] 上传 {args.asset} …")
    t0 = time.time()
    up = curl_json(f"{api}/repos/{owner}/{repo}/releases/{rid}/attach_files", token, "POST",
                   files={"file": str(exe)}, timeout=1800)
    url = up.get("browser_download_url")
    if not url:
        raise SystemExit(f"上传失败：{up.get('message') or up.get('_raw', '')}")
    size = up.get("size") or exe.stat().st_size
    print(f"      完成，用时 {time.time() - t0:.1f}s")

    # 3) 校验直链
    print("[3/3] 校验直链 …")
    code = subprocess.run(["curl", "-s", "-o", os.devnull, "-L", "-w", "%{http_code}", url],
                          text=True, stdout=subprocess.PIPE).stdout.strip()
    print(f"      HTTP {code}")

    print("\n================== 复制下面两行去面板登记 ==================")
    print(f"版本号 : {ver}")
    print(f"直链   : {url}")
    print("==========================================================")
    print(f"大小   : {human(size)}")
    print("面板   : https://panel.n7yeut.com/admin_panel/releases")


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        sys.exit(130)
