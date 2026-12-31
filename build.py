#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""AppSandbox 全离线构建脚本：aapt2 -> javac -> d8 -> zip -> zipalign -> apksigner。

工具链（tools/dl 下的 zip 自动解压到 tools/ext）：
  - Temurin JDK 17      （javac / java / keytool）
  - build-tools r34     （aapt2 / d8 / zipalign / apksigner）
  - platform-35         （android.jar 编译基线）
"""
import subprocess
import sys
import zipfile
from pathlib import Path

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8")
    sys.stderr.reconfigure(encoding="utf-8")

ROOT = Path(__file__).resolve().parent
APP = ROOT / "app"
OUT = APP / "out"
TOOLS = ROOT / "tools"
DL = TOOLS / "dl"
EXT = TOOLS / "ext"

MANIFEST = APP / "AndroidManifest.xml"
RES_DIR = APP / "res"
SRC_DIR = APP / "src"
KEYSTORE = TOOLS / "sandbox.keystore"
KS_PASS = "appsandbox"
KS_ALIAS = "appsandbox"
FINAL_APK = OUT / "AppSandbox.apk"


def decode_bilingual(b):
    """Windows 工具链输出可能是 UTF-8 或 GBK，先试 UTF-8 再回退 GBK。"""
    try:
        return b.decode("utf-8")
    except UnicodeDecodeError:
        return b.decode("gbk", "replace")


def run(cmd, desc):
    print(f"==> {desc}")
    print("    " + " ".join(str(c) for c in cmd))
    p = subprocess.run([str(c) for c in cmd], capture_output=True)
    out = decode_bilingual(p.stdout or b"")
    err = decode_bilingual(p.stderr or b"")
    if out.strip():
        print(out.strip()[:2000])
    if p.returncode != 0:
        print(err[-4000:])
        sys.exit(f"[FAILED] {desc} (exit {p.returncode})")
    return out


def first_dir(zf):
    """取 zip 内第一个顶层目录名。"""
    for n in zf.namelist():
        parts = n.replace("\\", "/").split("/")
        if len(parts) > 1 and parts[0]:
            return parts[0]
    return None


def extract(zip_path: Path, dest: Path):
    if dest.exists() and any(dest.iterdir()):
        return
    with zipfile.ZipFile(zip_path) as zf:
        inner = first_dir(zf)
        zf.extractall(dest)
    if not any(dest.iterdir()):
        sys.exit(f"[FAILED] 解压 {zip_path} 为空")
    print(f"extracted {zip_path.name} -> {dest} (root: {inner})")


def setup_tools():
    EXT.mkdir(parents=True, exist_ok=True)
    extract(DL / "jdk17.zip", EXT / "jdk")
    extract(DL / "build-tools-34.zip", EXT / "bt")
    extract(DL / "platform-35.zip", EXT / "plat")

    jdk = EXT / "jdk" / first_dir(zipfile.ZipFile(DL / "jdk17.zip"))
    bt = EXT / "bt" / first_dir(zipfile.ZipFile(DL / "build-tools-34.zip"))
    plat = EXT / "plat" / first_dir(zipfile.ZipFile(DL / "platform-35.zip"))

    java = jdk / "bin" / "java.exe"
    javac = jdk / "bin" / "javac.exe"
    keytool = jdk / "bin" / "keytool.exe"
    aapt2 = bt / "aapt2.exe"
    zipalign = bt / "zipalign.exe"
    d8jar = bt / "lib" / "d8.jar"
    apksignerjar = bt / "lib" / "apksigner.jar"
    android_jar = plat / "android.jar"

    for f in [java, javac, keytool, aapt2, zipalign, d8jar, apksignerjar, android_jar]:
        if not Path(f).exists():
            sys.exit(f"[FAILED] 工具缺失: {f}")
    return java, javac, keytool, aapt2, zipalign, d8jar, apksignerjar, android_jar


def collect_sources():
    srcs = sorted(SRC_DIR.rglob("*.java"))
    gen = OUT / "gen"
    srcs += sorted(gen.rglob("*.java"))
    classes = sorted((OUT / "classes").rglob("*.class"))
    return srcs, classes


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    java, javac, keytool, aapt2, zipalign, d8jar, apksignerjar, android_jar = setup_tools()

    # 1) aapt2 compile + link
    res_zip = OUT / "res.zip"
    run([aapt2, "compile", "--dir", RES_DIR, "-o", res_zip], "aapt2 compile")
    gen = OUT / "gen"
    if gen.exists():
        for f in gen.rglob("*.java"):
            f.unlink()
    unsigned = OUT / "unsigned.apk"
    run([aapt2, "link",
         "-o", unsigned,
         "-I", android_jar,
         "--manifest", MANIFEST,
         "--min-sdk-version", "29",
         "--target-sdk-version", "35",
         "--version-code", "6",
         "--version-name", "0.5.0",
         "--java", gen,
         res_zip], "aapt2 link")

    # 2) javac（编译基线 android.jar，语法级别 Java 8 保证 d8 兼容）
    classes_dir = OUT / "classes"
    if classes_dir.exists():
        for f in classes_dir.rglob("*"):
            if f.is_file():
                f.unlink()
    classes_dir.mkdir(exist_ok=True)
    srcs, _ = collect_sources()
    run([javac, "-encoding", "UTF-8", "-source", "8", "-target", "8",
         "-bootclasspath", android_jar, "-d", classes_dir] + srcs, "javac")

    # 3) d8 -> classes.dex
    _, class_files = collect_sources()
    dex_out = OUT / "dex"
    if dex_out.exists():
        for f in dex_out.iterdir():
            f.unlink()
    dex_out.mkdir(exist_ok=True)
    run([java, "-cp", d8jar, "com.android.tools.r8.D8",
         "--release", "--lib", android_jar, "--min-api", "29",
         "--output", dex_out] + class_files, "d8 dex")
    dex_file = dex_out / "classes.dex"

    # 4) dex 塞进 APK
    with zipfile.ZipFile(unsigned, "a") as zf:
        zf.write(dex_file, "classes.dex", compress_type=zipfile.ZIP_DEFLATED)
    withdex = OUT / "withdex.apk"
    if withdex.exists():
        withdex.unlink()
    unsigned.rename(withdex)

    # 5) zipalign（uncompressed 资源 4 字节对齐，targetSdk 30+ 必须）
    aligned = OUT / "aligned.apk"
    if aligned.exists():
        aligned.unlink()
    run([zipalign, "-f", "-p", "4", withdex, aligned], "zipalign")

    # 6) 签名 key（首次生成）
    if not KEYSTORE.exists():
        run([keytool, "-genkeypair",
             "-keystore", KEYSTORE, "-alias", KS_ALIAS,
             "-keyalg", "RSA", "-keysize", "2048", "-validity", "10950",
             "-storepass", KS_PASS, "-keypass", KS_PASS,
             "-dname", "CN=AppSandbox,O=ZCode,C=CN"], "keytool 生成签名密钥")

    # 7) apksigner 签名（v1+v2）
    if FINAL_APK.exists():
        FINAL_APK.unlink()
    run([java, "-jar", apksignerjar, "sign",
         "--ks", KEYSTORE, "--ks-pass", f"pass:{KS_PASS}", "--ks-key-alias", KS_ALIAS,
         "--out", FINAL_APK, aligned], "apksigner sign")
    run([java, "-jar", apksignerjar, "verify", "--print-certs", FINAL_APK], "apksigner verify")

    print(f"\n[DONE] {FINAL_APK}  ({FINAL_APK.stat().st_size} bytes)")


if __name__ == "__main__":
    main()
