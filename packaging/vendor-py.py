#!/usr/bin/env python3
"""
把 minecraft-launcher-lib 及其依赖打进启动器包里。

用户机器上只要有 Python 3.10+ 就能直接用，不需要联网 pip install，
也不用等 pip 装包 —— 这是「下载慢」的主要来源之一。

产物：
  src/main/resources/py/vendor.zip   会被 Maven 打进 jar
  （解压到 DATA_DIR/py/vendor 后作为 PYTHONPATH 传给子进程）

脚本本身是纯标准库，不依赖第三方包。
"""
import pathlib
import shutil
import subprocess
import sys
import zipfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
VENDOR_ZIP = ROOT / "src" / "main" / "resources" / "py" / "vendor.zip"
# 解压到 target 下，不要写进 src/main/resources —— 否则 Maven 会把
# 解压出来的整个目录也打进 jar，白白多一份体积
VENDOR_DIR = ROOT / "target" / "py-vendor"
WHEELS = ROOT / "target" / "py-wheels"

# 只要纯 Python 的包（--only-binary 会保证拿到 wheel）
PACKAGES = [
    "minecraft-launcher-lib",
    "requests",
]


def _fix_stdout():
    """Windows 控制台默认 cp1252，打印中文会 UnicodeEncodeError 直接崩掉。"""
    for stream in (sys.stdout, sys.stderr):
        try:
            stream.reconfigure(encoding="utf-8", errors="replace")
        except Exception:
            pass


def main() -> int:
    _fix_stdout()
    print("==> 准备 Python 依赖")
    if sys.version_info < (3, 10):
        print(f"    Python 版本过低（{sys.version.split()[0]}），跳过打包依赖")
        return 0

    shutil.rmtree(WHEELS, ignore_errors=True)
    shutil.rmtree(VENDOR_DIR, ignore_errors=True)
    VENDOR_DIR.mkdir(parents=True, exist_ok=True)

    cmd = [sys.executable, "-m", "pip", "download",
           "--only-binary=:all:", "--no-input",
           # 只要纯 Python 轮子：这个 vendor.zip 三个平台共用，
           # 混进 cpXXX-win_amd64 之类的二进制包会在别的平台上 import 失败
           "--implementation", "py", "--abi", "none",
           "--platform", "any", "--python-version", "3.10",
           "-d", str(WHEELS)] + PACKAGES
    print("    " + " ".join(cmd))
    if subprocess.call(cmd) != 0:
        print("    pip download 失败，跳过（运行时仍可自动安装）")
        return 0

    wheels = sorted(WHEELS.glob("*.whl"))
    if not wheels:
        print("    没有下载到 wheel，跳过")
        return 0

    for whl in wheels:
        with zipfile.ZipFile(whl) as z:
            z.extractall(VENDOR_DIR)
        print(f"    + {whl.name}")

    # 去掉 __pycache__ / .dist-info 里的多余文件，减小体积
    for p in list(VENDOR_DIR.rglob("__pycache__")):
        shutil.rmtree(p, ignore_errors=True)

    files = 0
    raw = 0
    with zipfile.ZipFile(VENDOR_ZIP, "w", zipfile.ZIP_DEFLATED) as z:
        for p in sorted(VENDOR_DIR.rglob("*")):
            if p.is_file():
                z.write(p, p.relative_to(VENDOR_DIR))
                files += 1
                raw += p.stat().st_size

    print(f"    vendor.zip: {files} 个文件，{VENDOR_ZIP.stat().st_size / 1024:.0f} KB"
          f"（原始 {raw / 1024:.0f} KB）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
