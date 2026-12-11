#!/usr/bin/env python3
# -*- coding: utf-8 -*-
r"""
拖拽发客户端版本.py —— 把 Neptune.vmp.exe 拖到这里就行（唯一发版入口）

它只是 tools/发布版本.py 的薄封装：真正的逻辑（读编译时间算 MMDD、查当天字母、
改名 Neptune1212A.exe、上传 Gitee、登记面板并设为当前）全在 tools/发布版本.py。

用法：
    把 Neptune.vmp.exe 拖到本文件上（或拖到 拖拽发布.bat 上，那个不会闪退）
    python 拖拽发客户端版本.py 路径\Neptune.vmp.exe [--version 1.0.12] [--dry-run] [--sign] [--no-pause]

注意：拖拽运行时黑框在结束后会停住等你回车（加 --no-pause 可关掉），
      否则窗口一闪就没了，看不到任何输出。
"""
import subprocess
import sys
from pathlib import Path

for _s in (sys.stdout, sys.stderr):
    try:
        _s.reconfigure(errors="replace", line_buffering=True)
    except Exception:
        pass

ROOT = Path(__file__).resolve().parent
TARGET = ROOT / "tools" / "发布版本.py"


def pause(reason=""):
    if "--no-pause" in sys.argv:
        return
    try:
        input(reason or "\n按回车键关闭…")
    except Exception:
        pass


if not TARGET.is_file():
    print(f"找不到 {TARGET}（tools 目录被删了？）")
    pause()
    sys.exit(1)

if len(sys.argv) == 1:
    print("请把 VMP 打包后的 exe（Neptune.vmp.exe）拖到本文件上；")
    print(r"或直接跑： python tools\发布版本.py 路径\Neptune.vmp.exe")
    print(r"常用参数： --dry-run（只算名字不上传） / --version 1.0.12 / --sign / --no-publish")
    pause()
    sys.exit(0)

try:
    # --no-pause 只是给本封装用的开关，不能传给下游 argparse（否则报 unrecognized arguments）
    forwarded = [a for a in sys.argv[1:] if a not in ("--no-pause", "--pause")]
    code = subprocess.call([sys.executable, str(TARGET), *forwarded])
except KeyboardInterrupt:
    print("\n已中断")
    code = 130
except Exception as e:
    print(f"\n[错误] 调用发布脚本失败：{type(e).__name__}: {e}")
    code = 1

# 拖拽/双击场景下必须停住，否则窗口一闪而过看不到任何结果
pause(f"\n（退出码 {code}）按回车键关闭…")
sys.exit(code)
