#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
gitee_release.py —— 把构建产物发布到 Gitee Releases，并让服务器自动拉取最新版部署

用法：
    python tools\\gitee_release.py latest           # 只看 Gitee 上最新版本（不发布）
    python tools\\gitee_release.py upload           # 构建 + 上传附件到新 release
    python tools\\gitee_release.py deploy-latest    # 服务器拉取「Gitee 最新版」并发布
    python tools\\gitee_release.py upload --skip-build
    python tools\\gitee_release.py upload --tag v2026.12.11-2100

配置文件：tools\\gitee.json（不要提交 token，已加 .gitignore）
{
  "owner": "yourname",
  "repo": "neptune-builds",
  "token": "Gitee 私人令牌（仓库私有/要上传时必须）",
  "private": true
}

前置：Gitee 上先建一个**空仓库**（建议专门放制品，不要和代码混在一起）。
"""
import argparse
import json
import os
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
BACKEND = REPO / "backend"
FRONTEND = REPO / "frontend"
CONF = REPO / "tools" / "gitee.json"
KEY = Path.home() / ".ssh" / "neptune_deploy_ed25519"
HOST, USER = "103.45.137.162", "deploy"
API = "https://gitee.com/api/v5"


def load_conf():
    if not CONF.is_file():
        raise SystemExit(
            f"缺少配置文件 {CONF}\n"
            '内容示例：{"owner":"你的gitee用户名","repo":"neptune-builds","token":"私人令牌","private":true}'
        )
    cfg = json.loads(CONF.read_text(encoding="utf-8"))
    for k in ("owner", "repo"):
        if not cfg.get(k):
            raise SystemExit(f"gitee.json 缺少字段：{k}")
    return cfg


def run(cmd, cwd=None, label=None):
    cmd = [str(c) for c in cmd]
    if os.name == "nt" and cmd[0].lower().endswith((".cmd", ".bat")):
        cmd = ["cmd", "/c"] + cmd
    if label:
        print(f"\n=== {label} ===")
    p = subprocess.run(cmd, cwd=cwd, text=True, encoding="utf-8", errors="replace",
                       stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    tail = "\n".join((p.stdout or "").strip().splitlines()[-8:])
    if tail:
        print(tail)
    if p.returncode != 0:
        raise SystemExit(f"[失败] {label or cmd[0]} 退出码 {p.returncode}")
    return p.stdout or ""


def curl_json(url, token=None, method="GET", data=None, files=None):
    """用系统 curl 走 API（避免额外依赖 requests）"""
    cmd = ["curl", "-sS", "-m", "60", "-X", method, url]
    if token:
        cmd += ["-H", f"Authorization: token {token}"]
    if data is not None and files is None:
        cmd += ["-H", "Content-Type: application/json", "-d", json.dumps(data, ensure_ascii=False)]
    if files:
        for k, v in files.items():
            cmd += ["-F", f"{k}=@{v}"]
    out = subprocess.run(cmd, text=True, encoding="utf-8", errors="replace",
                         stdout=subprocess.PIPE, stderr=subprocess.STDOUT).stdout
    try:
        return json.loads(out)
    except Exception:
        return {"_raw": out}


# ── 构建 ────────────────────────────────────────────────────────
def build():
    mvn = r"C:\Tools\apache-maven-3.9.16\bin\mvn.cmd"
    mvn_cmd = [mvn] if Path(mvn).is_file() else ["mvn"]
    settings = Path.home() / ".m2" / "settings.xml"
    if settings.is_file():
        mvn_cmd += ["-s", str(settings)]
    run(mvn_cmd + ["-B", "-q", "-DskipTests", "package"], cwd=BACKEND, label="构建后端")
    jars = [j for j in (BACKEND / "target").glob("neptune-auth-*.jar") if not j.name.endswith(".original")]
    jar = max(jars, key=lambda p: p.stat().st_mtime)

    npx = r"F:\nodejs\npx.cmd" if Path(r"F:\nodejs\npx.cmd").is_file() else "npx"
    run([npx, "vite", "build"], cwd=FRONTEND, label="构建前端")

    import tarfile
    panel = Path(os.environ.get("TEMP", "/tmp")) / "panel.tar.gz"
    if panel.exists():
        panel.unlink()
    with tarfile.open(panel, "w:gz") as tf:
        for item in (FRONTEND / "dist").iterdir():
            tf.add(item, arcname=item.name)
    return jar, panel


# ── Gitee API ───────────────────────────────────────────────────
def latest_release(cfg):
    url = f"{API}/repos/{cfg['owner']}/{cfg['repo']}/releases/latest"
    if cfg.get("token"):
        url += f"?access_token={cfg['token']}"
    r = curl_json(url, cfg.get("token"))
    if "tag_name" not in r:
        # 有些仓库 latest 需要权限，退化为列表第一条
        lst = curl_json(f"{API}/repos/{cfg['owner']}/{cfg['repo']}/releases?per_page=1&access_token={cfg.get('token','')}",
                        cfg.get("token"))
        if isinstance(lst, list) and lst:
            r = lst[0]
        else:
            raise SystemExit(f"取最新 release 失败：{r}")
    return r


def create_release(cfg, tag, name, body=""):
    data = {"access_token": cfg.get("token"), "tag_name": tag, "name": name,
            "body": body, "target_commitish": "master", "prerelease": False}
    r = curl_json(f"{API}/repos/{cfg['owner']}/{cfg['repo']}/releases", cfg.get("token"), "POST", data)
    if "id" not in r:
        raise SystemExit(f"创建 release 失败：{r}")
    return r


def upload_asset(cfg, release_id, path):
    url = f"{API}/repos/{cfg['owner']}/{cfg['repo']}/releases/{release_id}/attach_files"
    r = curl_json(url, cfg.get("token"), "POST",
                  files={"file": path, "access_token": cfg.get("token")})
    if "browser_download_url" not in r:
        raise SystemExit(f"上传附件失败（{Path(path).name}）：{r}")
    return r["browser_download_url"]


# ── 部署 ────────────────────────────────────────────────────────
def ssh(cmd, check=True):
    p = subprocess.run(["ssh", "-i", str(KEY), "-o", "StrictHostKeyChecking=accept-new",
                        f"{USER}@{HOST}", cmd], text=True, encoding="utf-8", errors="replace",
                       stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    print((p.stdout or "").strip())
    if check and p.returncode != 0:
        raise SystemExit(f"[失败] 远端退出码 {p.returncode}")
    return p.returncode


def pick_assets(release):
    urls = [a["browser_download_url"] for a in release.get("assets", [])]
    jar = next((u for u in urls if u.lower().endswith(".jar")), None)
    panel = next((u for u in urls if u.lower().endswith((".tar.gz", ".tgz"))), None)
    return jar, panel


def do_deploy_latest(cfg):
    rel = latest_release(cfg)
    tag = rel.get("tag_name", "?")
    jar, panel = pick_assets(rel)
    if not jar and not panel:
        raise SystemExit(f"最新版 {tag} 里没有 .jar / .tar.gz 附件")
    print(f"最新版本：{tag}（{rel.get('name','')}，{rel.get('created_at','')}）")
    print(f"  jar   : {jar or '(无)'}")
    print(f"  panel : {panel or '(无)'}")
    args = " ".join(f"'{u}'" for u in (jar, panel) if u)
    print(f"\n→ 让服务器拉取并发布 …")
    ssh(f"sudo /usr/local/bin/neptune-deploy --from-url {args}")


def main():
    ap = argparse.ArgumentParser(description="Gitee Releases 发布 / 部署")
    ap.add_argument("action", choices=["latest", "upload", "deploy-latest"])
    ap.add_argument("--skip-build", action="store_true")
    ap.add_argument("--tag", help="自定义 tag（默认按时间生成）")
    args = ap.parse_args()
    cfg = load_conf()

    if args.action == "latest":
        rel = latest_release(cfg)
        jar, panel = pick_assets(rel)
        print(f"tag   : {rel.get('tag_name')}")
        print(f"name  : {rel.get('name')}")
        print(f"time  : {rel.get('created_at')}")
        print(f"jar   : {jar or '(无)'}")
        print(f"panel : {panel or '(无)'}")
        return

    if args.action == "deploy-latest":
        do_deploy_latest(cfg)
        return

    # upload
    if args.skip_build:
        jars = [j for j in (BACKEND / "target").glob("neptune-auth-*.jar") if not j.name.endswith(".original")]
        jar = max(jars, key=lambda p: p.stat().st_mtime)
        import tarfile
        panel = Path(os.environ.get("TEMP", "/tmp")) / "panel.tar.gz"
        if not panel.exists():
            raise SystemExit("找不到 panel.tar.gz，请去掉 --skip-build 或先跑一次发布")
    else:
        jar, panel = build()

    tag = args.tag or time.strftime("v%Y.%m.%d-%H%M")
    print(f"\n=== 创建 release: {tag} ===")
    rel = create_release(cfg, tag, f"Neptune 验证 {tag}", "自动发布")
    print(f"  release id = {rel['id']}")
    for f, label in ((jar, "后端 jar"), (panel, "前端 dist")):
        print(f"→ 上传{label} {Path(f).name}（{Path(f).stat().st_size/1024/1024:.1f} MB）")
        url = upload_asset(cfg, rel["id"], f)
        print(f"  {url}")

    print("\n=== 让服务器拉取并发布 ===")
    do_deploy_latest(cfg)


if __name__ == "__main__":
    main()
