#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""下载构建工具链到 tools/dl/（tools/ext 会在 build.py 首次运行时自动解压）。

新克隆的仓库不包含 tools/dl 与 tools/ext（约 860MB，已被 .gitignore 忽略），
第一次构建前运行本脚本即可恢复离线构建能力：
    python fetch_tools.py
"""
import sys
import urllib.request
from pathlib import Path

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8")

ROOT = Path(__file__).resolve().parent
DL = ROOT / "tools" / "dl"

# 与 build.py 约定的文件名和来源（国内网络下均可直连）
FILES = [
    (
        "jdk17.zip",
        "https://mirrors.tuna.tsinghua.edu.cn/Adoptium/17/jdk/x64/windows/OpenJDK17U-jdk_x64_windows_hotspot_17.0.21.1_2.zip",
    ),
    (
        "build-tools-34.zip",
        "https://dl.google.com/android/repository/build-tools_r34-windows.zip",
    ),
    (
        "platform-35.zip",
        "https://dl.google.com/android/repository/platform-35_r02.zip",
    ),
]


def download(name, url):
    dest = DL / name
    if dest.exists() and dest.stat().st_size > 0:
        print(f"[skip] {name} 已存在 ({dest.stat().st_size} bytes)")
        return
    print(f"[get ] {name} <- {url}")
    tmp = dest.with_suffix(dest.suffix + ".part")
    try:
        urllib.request.urlretrieve(url, tmp)
        tmp.replace(dest)
        print(f"[ok  ] {name} ({dest.stat().st_size} bytes)")
    except Exception as e:
        if tmp.exists():
            tmp.unlink()
        print(f"[FAIL] {name}: {e}")
        raise


def main():
    DL.mkdir(parents=True, exist_ok=True)
    for name, url in FILES:
        download(name, url)
    print("\n工具链下载完成，运行 `python build.py` 即可构建 APK。")


if __name__ == "__main__":
    try:
        main()
    except Exception:
        sys.exit(1)
