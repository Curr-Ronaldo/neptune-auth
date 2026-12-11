#!/usr/bin/env python3
# -*- coding: utf-8 -*-
r"""
拖拽发客户端版本.py —— 把 Neptune.vmp.exe 拖到这里就行（唯一发版入口）

它只是 tools/发布版本.py 的薄封装：真正的逻辑（读编译时间算 MMDD、查当天字母、
改名 Neptune1212A.exe、上传 Gitee、登记面板并设为当前）全在 tools/发布版本.py。

用法：
    把 Neptune.vmp.exe 拖到本文件上
    python 拖拽发客户端版本.py 路径\Neptune.vmp.exe [--version 1.0.12] [--dry-run] [--sign]
"""
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent
TARGET = ROOT / "tools" / "发布版本.py"

if not TARGET.is_file():
    sys.exit(f"找不到 {TARGET}（tools 目录被删了？）")

if len(sys.argv) == 1:
    print("请把 VMP 打包后的 exe（Neptune.vmp.exe）拖到本文件上；")
    print(r"或直接跑： python tools\发布版本.py 路径\Neptune.vmp.exe")
    print(r"常用参数： --dry-run（只算名字不上传） / --version 1.0.12 / --sign / --no-publish")
    sys.exit(0)

sys.exit(subprocess.call([sys.executable, str(TARGET), *sys.argv[1:]]))
