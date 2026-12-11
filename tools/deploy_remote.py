#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
deploy_remote.py —— 一键发布 Neptune 验证系统（本地构建 → 上传 → 原子切换 → 健康检查 → 失败自动回滚）

用法：
    python tools\\deploy_remote.py                 # 全量：构建后端 + 前端，一起发
    python tools\\deploy_remote.py app             # 只发后端
    python tools\\deploy_remote.py panel           # 只发前端
    python tools\\deploy_remote.py --skip-build    # 用现有 target/*.jar 和 dist/
    python tools\\deploy_remote.py rollback        # 回滚到上一个版本
    python tools\\deploy_remote.py status          # 看当前版本/服务/健康检查

前置：
    · 本机有 mvn（C:\\Tools\\apache-maven-3.9.16 或 PATH 里）、node/npx
    · SSH 私钥：~/.ssh/neptune_deploy_ed25519
"""
import argparse
import os
import shutil
import subprocess
import sys
import tarfile
import time
from pathlib import Path

HOST = "103.45.137.162"
USER = "deploy"
KEY = Path.home() / ".ssh" / "neptune_deploy_ed25519"
import io

# Windows 控制台默认 GBK，服务器返回的 UTF-8（含 ✅/❌）会直接抛 UnicodeEncodeError
for _stream in (sys.stdout, sys.stderr):
    try:
        # 跟随控制台编码（GBK 控制台下 ✅ 会被替换成 ?，但不报错）
        _stream.reconfigure(errors="replace")
    except Exception:
        pass
REPO = Path(__file__).resolve().parent.parent
BACKEND = REPO / "backend"
FRONTEND = REPO / "frontend"
M2_SETTINGS = Path.home() / ".m2" / "settings.xml"
MVN_CANDIDATES = [
    r"C:\Tools\apache-maven-3.9.16\bin\mvn.cmd",
    r"C:\Program Files\apache-maven\bin\mvn.cmd",
    "mvn",
]
NPX_CANDIDATES = [
    r"F:\nodejs\npx.cmd",
    r"C:\Program Files\nodejs\npx.cmd",
    "npx",
]


def run(cmd, cwd=None, check=True, label=None):
    cmd = [str(c) for c in cmd]
    # Windows 下 .cmd/.bat 不能被 CreateProcess 直接执行，必须过 cmd /c
    if os.name == "nt" and cmd[0].lower().endswith((".cmd", ".bat")):
        cmd = ["cmd", "/c"] + cmd
    if label:
        print(f"\n=== {label} ===")
    print("$ " + " ".join(cmd))
    p = subprocess.run(cmd, cwd=cwd, text=True, encoding="utf-8", errors="replace",
                       stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    out = p.stdout or ""
    tail = "\n".join(out.strip().splitlines()[-12:])
    if tail:
        print(tail)
    if check and p.returncode != 0:
        raise SystemExit(f"[失败] 退出码 {p.returncode}")
    return p.returncode, out


def ssh(cmd, check=True, label=None):
    return run(["ssh", "-i", str(KEY), "-o", "StrictHostKeyChecking=accept-new",
                f"{USER}@{HOST}", cmd], check=check, label=label)


def scp(local, remote):
    """上传并显示进度条（scp 在非 TTY 下不打印进度，这里自己算）"""
    local = Path(local)
    size = local.stat().st_size
    total_mb = size / 1024 / 1024
    print(f"→ 上传 {local.name}（{total_mb:.1f} MB）")
    proc = subprocess.Popen(
        ["ssh", "-i", str(KEY), "-o", "StrictHostKeyChecking=accept-new",
         f"{USER}@{HOST}", f"cat > '{remote}'"],
        stdin=subprocess.PIPE,
    )
    sent = 0
    t0 = time.time()
    chunk = 512 * 1024
    try:
        with local.open("rb") as fh:
            while True:
                buf = fh.read(chunk)
                if not buf:
                    break
                proc.stdin.write(buf)
                proc.stdin.flush()
                sent += len(buf)
                elapsed = max(time.time() - t0, 0.001)
                speed = sent / 1024 / 1024 / elapsed
                pct = int(sent * 100 / size) if size else 100
                left = (size - sent) / 1024 / 1024 / speed if speed > 0.01 else 0
                bar_len = 24
                filled = int(bar_len * pct / 100)
                bar = "#" * filled + "." * (bar_len - filled)
                print(f"\r  [{bar}] {pct:3d}%  {sent/1048576:6.1f}/{total_mb:.1f} MB  "
                      f"{speed:5.2f} MB/s  剩余 {left:3.0f}s", end="", flush=True)
    finally:
        try:
            proc.stdin.close()
        except Exception:
            pass
    rc = proc.wait()
    print()
    if rc != 0:
        raise SystemExit(f"[失败] 上传退出码 {rc}")
    print(f"  上传完成，用时 {time.time() - t0:.1f}s")


def _first_existing(cands, what):
    for c in cands:
        if not os.path.isabs(c):
            if shutil.which(c):
                return c
            continue
        if Path(c).is_file():
            return c
    raise SystemExit(f"找不到 {what}，请用 --skip-build 或把它加进 PATH")


def find_mvn():
    return _first_existing(MVN_CANDIDATES, "mvn")


def find_npx():
    return _first_existing(NPX_CANDIDATES, "npx")


def build_backend():
    mvn = find_mvn()
    cmd = [mvn, "-B", "-q", "-DskipTests", "package"]
    if M2_SETTINGS.is_file():
        cmd[1:1] = ["-s", str(M2_SETTINGS)]
    run(cmd, cwd=BACKEND, label="构建后端")
    jars = list((BACKEND / "target").glob("neptune-auth-*.jar"))
    jars = [j for j in jars if not j.name.endswith(".original")]
    if not jars:
        raise SystemExit("构建后没找到 jar")
    return max(jars, key=lambda p: p.stat().st_mtime)


def build_frontend():
    run([find_npx(), "vite", "build"], cwd=FRONTEND, label="构建前端")
    if not (FRONTEND / "dist" / "index.html").is_file():
        raise SystemExit("dist/index.html 不存在")
    return FRONTEND / "dist"


def make_panel_tar(dist: Path) -> Path:
    out = Path(os.environ.get("TEMP", "/tmp")) / "np_panel.tar.gz"
    if out.exists():
        out.unlink()
    with tarfile.open(out, "w:gz") as tf:
        for item in dist.iterdir():
            tf.add(item, arcname=item.name)
    return out


def deploy(mode="all", skip_build=False):
    rid = time.strftime("%Y%m%d-%H%M%S")
    inc = f"/opt/neptune/incoming/{rid}"
    ssh(f"mkdir -p {inc}", label="准备服务器目录")

    if mode in ("all", "app"):
        jar = None if skip_build else build_backend()
        if jar is None:
            jars = [j for j in (BACKEND / "target").glob("neptune-auth-*.jar")
                    if not j.name.endswith(".original")]
            if not jars:
                raise SystemExit("没有可用的 jar")
            jar = max(jars, key=lambda p: p.stat().st_mtime)
        print(f"后端产物: {jar.name} ({jar.stat().st_size/1024/1024:.1f} MB)")
        scp(jar, f"{inc}/app.jar")

    if mode in ("all", "panel"):
        dist = FRONTEND / "dist" if skip_build else build_frontend()
        tar = make_panel_tar(dist)
        print(f"前端产物: {tar.name} ({tar.stat().st_size/1024/1024:.1f} MB)")
        scp(tar, f"{inc}/panel.tar.gz")

    rc, out = ssh(f"sudo /usr/local/bin/neptune-deploy {rid}", check=False, label="服务器发布")
    if rc != 0:
        raise SystemExit("[失败] 发布未通过健康检查，服务器已尝试自动回滚")


def main():
    ap = argparse.ArgumentParser(description="Neptune 一键发布")
    ap.add_argument("action", nargs="?", default="all",
                    choices=["all", "app", "panel", "rollback", "status"])
    ap.add_argument("--skip-build", action="store_true", help="复用现有构建产物")
    args = ap.parse_args()

    if not KEY.is_file():
        raise SystemExit(f"缺少 SSH 私钥：{KEY}")

    if args.action == "status":
        ssh("sudo /usr/local/bin/neptune-deploy --status", label="服务器状态")
    elif args.action == "rollback":
        rc, out = ssh("sudo /usr/local/bin/neptune-deploy --rollback", check=False, label="回滚")
        print(out.strip())
        raise SystemExit(rc)
    else:
        deploy(args.action, args.skip_build)


if __name__ == "__main__":
    main()
