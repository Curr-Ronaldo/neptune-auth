#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
把二进制拖到本文件上 → 黑框里输入版本号 → 自动上传到 Gitee Releases

用法：
    1) 直接把 Neptune.exe 拖到本 py 文件上
    2) 双击本文件（会让你粘贴路径）
    3) 命令行：python 上传到Gitee.py 路径\\Neptune.exe 1.1.0

发布规范（脚本统一执行，保证 Gitee 页面整齐）：
    tag       : v<版本号>           例如 v1.1.0
    标题      : Neptune v1.1.0
    附件名    : Neptune-<版本号>.exe
    说明      : 自动生成（版本 / 大小 / sha256 / 上传时间）
    完成后打印「版本号 + 直链」，去面板「版本发布」登记即可

配置：tools/gitee.json（owner / repo / token），token 需要 projects 权限。
"""
import hashlib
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

# 说明：本脚本不 import 其它脚本，拖到任何地方都能独立跑。
HERE = Path(__file__).resolve().parent


def load_conf():
    conf = HERE / "tools" / "gitee.json"
    if not conf.is_file():
        conf = HERE / "gitee.json"
    if not conf.is_file():
        raise SystemExit(f"缺少 Gitee 配置：{HERE / 'tools' / 'gitee.json'}")
    cfg = json.loads(conf.read_text(encoding="utf-8"))
    for k in ("owner", "repo"):
        if not cfg.get(k):
            raise SystemExit(f"gitee.json 缺少 {k}")
    if not cfg.get("token"):
        raise SystemExit("gitee.json 缺少 token（上传必须带令牌）")
    return cfg


def source_version():
    keys = HERE.parent / "外挂源码" / "Neptune_src" / "recovered" / "license" / "license_keys.hpp"
    if not keys.is_file():
        return None
    m = re.search(r'kClientVersion\s*=\s*"([0-9.]+)"', keys.read_text(encoding="utf-8", errors="replace"))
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
        got = json.loads(out)
        return got if got is not None else {}
    except Exception:
        return {"_raw": out}

def human(n: int) -> str:
    return f"{n / 1024 / 1024:.2f} MB"


def sha256_of(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as fp:
        for chunk in iter(lambda: fp.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def ask_version(default: str) -> str:
    hint = f"（直接回车用 {default}）" if default else ""
    while True:
        raw = input(f"版本号{hint}：")
        # 去掉 BOM、引号、首尾空白（复制粘贴常见）
        raw = raw.replace("\ufeff", "").strip().strip('"').strip("'")
        ver = raw or default
        if re.fullmatch(r"\d+(\.\d+){1,3}", ver or ""):
            return ver
        print("  格式不对，应形如 1.1.0（1~4 段数字）")


def main():
    print("=" * 62)
    print("   Neptune 客户端发布 —— 上传到 Gitee Releases")
    print("=" * 62)

    target = sys.argv[1].strip().strip('"').strip("'") if len(sys.argv) > 1 else ""
    if not target:
        target = input("把 exe 拖进来（或粘贴完整路径）后回车：").strip().strip('"').strip("'")
    exe = Path(target)
    if not exe.is_file():
        raise SystemExit(f"文件不存在：{exe}")

    cfg = load_conf()
    owner, repo, token = cfg["owner"], cfg["repo"], cfg["token"]
    api = "https://gitee.com/api/v5"

    src_ver = source_version()
    # 默认版本号：优先用源码里的 kClientVersion；否则从文件名里捞 1.2.3
    m = re.search(r"(\d+(?:\.\d+){1,3})", exe.stem)
    default_ver = src_ver or (m.group(1) if m else "")

    size = exe.stat().st_size
    print(f"\n文件      : {exe}")
    print(f"大小      : {human(size)}")
    print(f"仓库      : {owner}/{repo}")
    print(f"源码版本  : {src_ver or '未知'}")

    # 第二个参数可直接给版本号（方便命令行/自动化），否则交互输入
    if len(sys.argv) > 2 and re.fullmatch(r"\d+(\.\d+){1,3}", sys.argv[2].strip()):
        ver = sys.argv[2].strip()
        print(f"版本号  : {ver}（来自命令行参数）")
    else:
        ver = ask_version(default_ver)
    if src_ver and ver != src_ver:
        print(f"\n⚠ 源码里 kClientVersion = {src_ver}，和你填的 {ver} 不一致。")
        print("  客户端更新后会按编译进去的版本上报，可能一直提示要更新。")
        auto_yes = "--yes" in sys.argv or os.environ.get("NP_PUBLISH_YES") == "1"
        if auto_yes:
            print("  （--yes，继续）")
        else:
            answer = ""
            try:
                answer = input("  仍然继续？(y/N)：")
            except EOFError:
                answer = ""
            if answer.strip().lower() != "y":
                raise SystemExit("已取消")

    tag = f"v{ver}"
    asset_name = f"Neptune-{ver}.exe"
    digest = sha256_of(exe)

    exist = curl_json(f"{api}/repos/{owner}/{repo}/releases/tags/{tag}", token)
    if exist.get("id"):
        raise SystemExit(f"\n{tag} 这个版本已经发过了。要重发请先去 Gitee 删掉它，再上传。")

    print(f"\n[1/4] 创建 release {tag} …")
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
        raise SystemExit(f"创建 release 失败：{rel.get('message') or rel.get('_raw', '')}")
    print(f"      release id = {rid}")

    # Gitee 的附件名 = 上传时的文件名，所以先复制成规范名字再传
    import shutil
    import tempfile
    tmpdir = Path(tempfile.mkdtemp(prefix="np_pub_"))
    staged = tmpdir / asset_name
    shutil.copy2(exe, staged)

    print(f"[2/4] 上传 {asset_name}（{human(size)}）…")
    t0 = time.time()
    try:
        up = curl_json(f"{api}/repos/{owner}/{repo}/releases/{rid}/attach_files", token, "POST",
                       files={"file": str(staged)}, timeout=1800)
    finally:
        shutil.rmtree(tmpdir, ignore_errors=True)
    print(f"      完成，用时 {time.time() - t0:.1f}s")

    url = up.get("browser_download_url")
    if not url:
        raise SystemExit(f"上传失败：{up.get('message') or up.get('_raw', '')}")

    print("[3/4] 校验直链 …")
    code = subprocess.run(["curl", "-s", "-o", os.devnull, "-L", "-w", "%{http_code}", url],
                          text=True, stdout=subprocess.PIPE).stdout.strip()
    print(f"      HTTP {code}")

    print("[4/4] 完成\n")
    print("=" * 62)
    print("把下面两行填到 面板 → 资料与设置 → 版本发布")
    print("-" * 62)
    print(f"版本号 : {ver}")
    print(f"直链   : {url}")
    print("-" * 62)
    print(f"大小   : {human(size)}")
    print(f"sha256 : {digest}")
    print(f"面板   : https://panel.n7yeut.com/admin_panel/releases")
    print("=" * 62)


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        sys.exit(130)
    except SystemExit:
        raise
    except Exception as e:
        print(f"\n[错误] {e}")
    finally:
        # 双击运行时停留，方便看结果；管道/脚本调用时直接退出
        try:
            if os.name == "nt" and sys.stdin and sys.stdin.isatty():
                input("\n按回车键关闭…")
        except Exception:
            pass
