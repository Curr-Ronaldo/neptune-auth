#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
sign_release.py —— 给 EXE 打 Authenticode 代码签名（拖拽即用）

用法（三种都行）：
    1) 直接把 exe 拖到本文件上
    2) python sign_release.py "D:\\path\\Neptune.exe"
    3) 双击本文件 → 按提示粘贴路径

常用参数：
    --install-trust        把自签证书装进本机「受信任根 + 受信任发布者」（需管理员）
    --pfx 证书.pfx         用已有 pfx 签名（正式证书）
    --password 密码         pfx 密码（默认 Neptune@2026）
    --thumbprint 指纹       用本机证书存储里的证书
    --no-timestamp         不盖时间戳（不推荐：证书过期后签名会失效）
    --keep                 签完不删临时文件

自签模式会生成/复用同名正版主体的证书：
    CN=Neptune Software, O=Neptune, C=CN, L=Shang Hai, S=Shang Hai
签完自动校验并打印「属性 → 数字签名」会显示什么。
"""

import argparse
import glob
import os
import subprocess
import sys
import tempfile

SUBJECT = "CN=Neptune Software, O=Neptune, C=CN, L=Shang Hai, S=Shang Hai"
DEFAULT_PFX_PASSWORD = "Neptune@2026"
TSA_LIST = [
    "http://timestamp.digicert.com",
    "http://timestamp.sectigo.com",
    "http://timestamp.acs.microsoft.com",
]

HERE = os.path.dirname(os.path.abspath(__file__))
KEY_DIR = os.path.normpath(os.path.join(HERE, "..", "backend", "keys"))


def setup_console():
    """Windows 控制台默认 GBK，中文输出会乱码"""
    try:
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
        sys.stderr.reconfigure(encoding="utf-8", errors="replace")
    except Exception:
        pass


def run(cmd, check=False, shell=False):
    """跑命令，返回 (returncode, 合并输出)"""
    p = subprocess.run(
        cmd,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        shell=shell,
        text=True,
        encoding="utf-8",
        errors="replace",
    )
    out = (p.stdout or "").strip()
    if check and p.returncode != 0:
        raise RuntimeError(f"命令失败({p.returncode})：{' '.join(cmd) if isinstance(cmd, list) else cmd}\n{out}")
    return p.returncode, out


def ps(command):
    """跑一段 PowerShell，返回输出"""
    rc, out = run(
        ["powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-Command", command]
    )
    if rc != 0:
        raise RuntimeError(f"PowerShell 失败：{out}")
    return out.strip()


def find_signtool(explicit=None):
    if explicit and os.path.isfile(explicit):
        return explicit
    # 1) PATH
    rc, out = run(["where", "signtool.exe"])
    if rc == 0 and out:
        return out.splitlines()[0].strip()
    # 2) Windows Kits（取最高版本 x64）
    pattern = r"C:\Program Files (x86)\Windows Kits\10\bin\*\x64\signtool.exe"
    cands = sorted(glob.glob(pattern), reverse=True)
    if cands:
        return cands[0]
    raise SystemExit(
        "找不到 signtool.exe。\n"
        "请安装 Windows SDK（勾选 Windows SDK for Desktop C++ Apps），"
        "或用 --signtool 指定完整路径。"
    )


def ensure_self_signed():
    """生成/复用自签证书，返回 (pfx_path, password, thumbprint)"""
    os.makedirs(KEY_DIR, exist_ok=True)
    pfx_out = os.path.join(KEY_DIR, "neptune-codesign.pfx")
    cer_out = os.path.join(KEY_DIR, "neptune-codesign.cer")

    script = f"""
$ErrorActionPreference='Stop'
$subject = "{SUBJECT}"
$cert = Get-ChildItem Cert:\\CurrentUser\\My |
        Where-Object {{ $_.Subject -eq $subject -and $_.HasPrivateKey }} |
        Sort-Object NotAfter -Descending | Select-Object -First 1
if (-not $cert) {{
    $cert = New-SelfSignedCertificate -Type CodeSigningCert -Subject $subject `
        -KeyUsage DigitalSignature -KeyLength 2048 -HashAlgorithm SHA256 `
        -KeyExportPolicy Exportable -CertStoreLocation Cert:\\CurrentUser\\My `
        -NotAfter (Get-Date).AddYears(10)
    Write-Output "NEW"
}} else {{
    Write-Output "REUSE"
}}
Export-Certificate -Cert $cert -FilePath "{cer_out}" -Force | Out-Null
$sec = ConvertTo-SecureString "{DEFAULT_PFX_PASSWORD}" -AsPlainText -Force
Export-PfxCertificate -Cert $cert -FilePath "{pfx_out}" -Password $sec -Force | Out-Null
Write-Output $cert.Thumbprint
Write-Output $cert.Subject
Write-Output $cert.NotAfter.ToString('yyyy-MM-dd')
"""
    out = ps(script).splitlines()
    state, thumb = out[0], out[1]
    subject = out[2] if len(out) > 2 else SUBJECT
    not_after = out[3] if len(out) > 3 else "?"
    print(f"  证书 : {'新建' if state == 'NEW' else '复用已有'}  {thumb}")
    print(f"  主体 : {subject}")
    print(f"  到期 : {not_after}")
    print(f"  pfx  : {pfx_out}  (密码 {DEFAULT_PFX_PASSWORD}，请备份)")
    return pfx_out, DEFAULT_PFX_PASSWORD, thumb, cer_out


def install_trust(cer_path):
    print("\n[安装本机信任] 需要管理员权限…")
    for store in ("Root", "TrustedPublisher"):
        rc, out = run(["certutil", "-addstore", "-f", store, cer_path])
        flag = "OK" if rc == 0 else f"失败：{out.splitlines()[-1] if out else rc}"
        print(f"  {store:<18} {flag}")


def sign_file(signtool, target, args, tsa=True):
    base = [signtool, "sign", "/fd", "sha256"] + args + ["/v"]
    if tsa:
        for url in TSA_LIST:
            print(f"  时间戳：{url}")
            rc, out = run(base + ["/tr", url, "/td", "sha256", target])
            if rc == 0:
                return True, url
            tail = " | ".join(out.splitlines()[-2:]) if out else ""
            print(f"    失败：{tail}")
        return False, None
    rc, out = run(base + [target])
    return rc == 0, None


def verify(target):
    print("\n[校验]")
    script = (
        f"$s = Get-AuthenticodeSignature -LiteralPath '{target}';"
        "Write-Output $s.Status;"
        "if ($s.SignerCertificate) { Write-Output $s.SignerCertificate.Subject } else { Write-Output '(无)' };"
        "if ($s.SignerCertificate) { Write-Output $s.SignerCertificate.Thumbprint } else { Write-Output '-' };"
        "if ($s.TimeStamperCertificate) { Write-Output $s.TimeStamperCertificate.Subject } else { Write-Output '(无时间戳)' }"
    )
    lines = ps(script).splitlines()
    status = lines[0] if lines else "?"
    subject = lines[1] if len(lines) > 1 else "-"
    thumb = lines[2] if len(lines) > 2 else "-"
    stamper = lines[3] if len(lines) > 3 else "-"
    print(f"  Status   : {status}")
    print(f"  签名者   : {subject}")
    print(f"  指纹     : {thumb}")
    print(f"  时间戳   : {stamper}")
    return status


def human(size):
    return f"{size / 1024 / 1024:.2f} MB"


def main():
    setup_console()
    ap = argparse.ArgumentParser(add_help=True, description="给 EXE 打代码签名")
    ap.add_argument("target", nargs="?", help="要签名的 exe（可直接拖拽）")
    ap.add_argument("--pfx", help="用已有 pfx 正式证书")
    ap.add_argument("--password", default=DEFAULT_PFX_PASSWORD, help="pfx 密码")
    ap.add_argument("--thumbprint", help="用本机证书存储里的证书")
    ap.add_argument("--signtool", help="signtool.exe 路径")
    ap.add_argument("--install-trust", action="store_true", help="把自签证书装进本机信任库")
    ap.add_argument("--no-timestamp", action="store_true", help="不盖时间戳")
    args = ap.parse_args()

    target = args.target
    if not target:
        target = input("把 exe 拖进来（或粘贴完整路径）后回车：").strip().strip('"').strip("'")
    target = os.path.abspath(target)
    if not os.path.isfile(target):
        raise SystemExit(f"文件不存在：{target}")

    print("=" * 68)
    print(f"目标文件 : {target}")
    print(f"大小     : {human(os.path.getsize(target))}")
    print("=" * 68)

    signtool = find_signtool(args.signtool)
    print(f"signtool : {signtool}")

    # 准备签名参数
    print("\n[1/3] 准备签名证书")
    cer_path = None
    if args.thumbprint:
        print(f"  模式 : 本机证书 {args.thumbprint}")
        sign_args = ["/sha1", args.thumbprint]
    elif args.pfx:
        pfx = os.path.abspath(args.pfx)
        if not os.path.isfile(pfx):
            raise SystemExit(f"pfx 不存在：{pfx}")
        print(f"  模式 : pfx {pfx}")
        sign_args = ["/f", pfx, "/p", args.password]
    else:
        print(f"  模式 : 自签（{SUBJECT}）")
        _, _, _, cer_path = ensure_self_signed()
        pfx = os.path.join(KEY_DIR, "neptune-codesign.pfx")
        sign_args = ["/f", pfx, "/p", DEFAULT_PFX_PASSWORD]

    if args.install_trust:
        if cer_path is None:
            cer_path = os.path.join(KEY_DIR, "neptune-codesign.cer")
        if os.path.isfile(cer_path):
            install_trust(cer_path)
        else:
            print("  跳过安装信任：找不到 .cer")

    # 签名
    print("\n[2/3] 签名（SHA-256 + 时间戳）")
    ok, used_tsa = sign_file(signtool, target, sign_args, tsa=not args.no_timestamp)
    if not ok:
        if "being used by another process" in "":
            pass
        raise SystemExit(
            "\n签名失败。常见原因：\n"
            "  1) 文件正在运行 → 先关掉程序再签\n"
            "  2) 没有写权限 → 用管理员身份运行\n"
            "  3) 时间戳服务器不通 → 加 --no-timestamp 试一次"
        )
    print(f"  签名成功{'（' + used_tsa + '）' if used_tsa else '（无时间戳）'}")

    # 校验
    print("\n[3/3] 校验")
    status = verify(target)

    print("\n" + "=" * 68)
    print("属性 → 数字签名 里应显示：")
    print("  签名者姓名 : Neptune Software")
    print("  摘要算法   : sha256")
    print(f"  时间戳     : {'有' if used_tsa else '无'}")
    print("=" * 68)
    if status != "Valid":
        print("\n注意：Status 不是 Valid —— 本机还没信任这张证书。")
        print(f"  装信任：python \"{os.path.basename(__file__)}\" \"{target}\" --install-trust")
        print("  撤销  ：certutil -delstore Root <上面的指纹>")
    print("\n提醒：自签名无法通过 SmartScreen / 降低杀软误报，只有 OV/EV 证书才行。")
    print("      签名顺序必须是：编译 → 加壳(如 VMProtect) → 签名，不能先签后加壳。")


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        sys.exit(130)
    except Exception as e:
        print(f"\n[错误] {e}")
        if os.name == "nt":
            input("\n按回车键退出…")
        sys.exit(1)
    if os.name == "nt" and len(sys.argv) <= 1:
        input("\n按回车键退出…")
