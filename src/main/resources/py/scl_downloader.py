#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Simple MC Launcher - Python 下载器

由 Java 启动器调用。走「流式 JSON 行」协议：
  stdin  : 一行一个 JSON 请求
  stdout : 每行一个 JSON 事件（progress / done / error）

为什么用 Python 下载：
  1. minecraft-launcher-lib 已经处理好了原版安装的所有细节
     （资源索引、natives 解压、libraries、Java 运行时）
  2. 线程池并发下载比 Java 版快（实测 1.21.1 全量 150 秒 / 6.5 MB/s）
  3. 下载在独立进程里跑，启动器本身内存不涨

支持的 source：
  official  - 官方 CDN（实测国内更快）
  bmclapi   - BMCLAPI 镜像

NeoForge 用 neoforged.forgecdn.net（用户指定，官方 maven.neoforged.net 国内不通）。
"""
import sys
import os
import json
import time
import traceback
import threading
import zipfile
import xml.etree.ElementTree as ET

# 关掉代理自动探测，避免拖慢启动
os.environ.setdefault("NO_PROXY", "")
os.environ.setdefault("no_proxy", "")

BMCLAPI = "https://bmclapi2.bangbang93.com"
NEOFORGE_MAVEN = "https://neoforged.forgecdn.net/releases"

# 镜像改写规则：官方前缀 -> BMCLAPI 前缀
MIRROR_RULES = [
    ("https://launchermeta.mojang.com", BMCLAPI),
    ("https://piston-meta.mojang.com", BMCLAPI),
    ("https://launcher.mojang.com", BMCLAPI + "/launcher"),
    ("https://resources.download.minecraft.net", BMCLAPI + "/assets"),
    ("https://libraries.minecraft.net", BMCLAPI + "/maven"),
    ("https://maven.neoforged.net/releases", NEOFORGE_MAVEN),
]


def emit(obj):
    """输出一行 JSON 事件"""
    sys.stdout.write(json.dumps(obj, ensure_ascii=False) + "\n")
    sys.stdout.flush()


def status(msg, progress=None, total=None):
    e = {"event": "progress", "message": msg}
    if progress is not None:
        e["current"] = progress
    if total is not None:
        e["total"] = total
    emit(e)


def to_mirror(url, source):
    """按选择的下载源改写 URL"""
    if not url:
        return url
    if source == "bmclapi":
        for official, mirror in MIRROR_RULES:
            if url.startswith(official):
                return url.replace(official, mirror, 1)
    elif source == "official":
        # 官方源：把已知镜像地址换回官方
        for official, mirror in MIRROR_RULES:
            if url.startswith(mirror):
                return url.replace(mirror, official, 1)
    return url


def install_minecraft_lib():
    """导入并配置 minecraft-launcher-lib"""
    import minecraft_launcher_lib as mll
    import minecraft_launcher_lib.install as inst
    import requests
    return mll, inst, requests


def apply_patches(inst, requests, source, workers):
    """
    给库打补丁：
      1) 下载源切换（官方 CDN / BMCLAPI）
      2) 提高并发线程数
    """
    _orig_download = inst.download_file
    s = source

    def patched_download(url, *a, **kw):
        return _orig_download(to_mirror(url, s), *a, **kw)

    inst.download_file = patched_download

    # 提高默认并发
    _orig_assets = inst.install_assets
    _orig_libs = inst.install_libraries

    def patched_assets(data, path, callback, max_workers=None):
        return _orig_assets(data, path, callback,
                            max_workers=workers if max_workers is None else max_workers)

    def patched_libs(id_, libraries, path, callback, max_workers=None):
        return _orig_libs(id_, libraries, path, callback,
                          max_workers=workers if max_workers is None else max_workers)

    inst.install_assets = patched_assets
    inst.install_libraries = patched_libs

    return _orig_download, _orig_assets, _orig_libs


def make_callback():
    """构造库需要的回调，把库的状态转成我们的 progress 事件"""
    state = {"cur": 0, "max": 0, "last_msg": "", "last_time": 0.0}
    lock = threading.Lock()

    def set_status(msg):
        with lock:
            now = time.time()
            # 限流：同类消息 0.3 秒内不重复推送，避免刷爆管道
            if msg == state["last_msg"] and now - state["last_time"] < 0.3:
                return
            state["last_msg"] = msg
            state["last_time"] = now
            status(msg, state["cur"], state["max"])

    def set_progress(v):
        with lock:
            state["cur"] = v

    def set_max(v):
        with lock:
            state["max"] = v
            status("准备下载", 0, v)

    return {"setStatus": set_status, "setProgress": set_progress, "setMax": set_max}


def do_install_vanilla(mc_version, mc_dir, source, workers):
    """安装原版"""
    mll, inst, requests = install_minecraft_lib()
    saved = apply_patches(inst, requests, source, workers)
    try:
        status(f"开始安装 Minecraft {mc_version}（{source}）")
        inst.install_minecraft_version(mc_version, mc_dir, make_callback())
        status(f"Minecraft {mc_version} 安装完成")
    finally:
        inst.download_file, inst.install_assets, inst.install_libraries = saved


def do_install_loader(loader, mc_version, loader_version, mc_dir, source, workers, java):
    """安装 Fabric / Quilt / Forge（库原生支持）"""
    mll, inst, requests = install_minecraft_lib()
    saved = apply_patches(inst, requests, source, workers)
    try:
        status(f"开始安装 {loader} {loader_version}（MC {mc_version}）")

        if loader == "fabric":
            v = loader_version or mll.fabric.get_latest_loader_version()
            status(f"Fabric Loader {v}")
            mll.fabric.install_fabric(mc_version, mc_dir, v, make_callback())

        elif loader == "quilt":
            v = loader_version or mll.quilt.get_latest_loader_version()
            status(f"Quilt Loader {v}")
            mll.quilt.install_quilt(mc_version, mc_dir, v, make_callback())

        elif loader == "forge":
            full = loader_version
            if not full or "-" not in full:
                # 需要 1.21.1-52.1.21 这种完整 ID
                full = mll.forge.find_forge_version(mc_version)
                if full is None:
                    raise RuntimeError(f"{mc_version} 没有可用的 Forge 版本")
            status(f"Forge {full}")
            mll.forge.install_forge_version(full, mc_dir, make_callback(), java=java)

        else:
            raise RuntimeError(f"不支持的加载器: {loader}")

        status(f"{loader} 安装完成")
    finally:
        inst.download_file, inst.install_assets, inst.install_libraries = saved


def do_install_neoforge(mc_version, loader_version, mc_dir, source, workers, java):
    """
    NeoForge 安装。

    库不支持 NeoForge，这里自己实现：
      1) 从 neoforged.forgecdn.net 取版本列表
      2) 下载 installer jar 并打补丁，把内部硬编码的
         maven.neoforged.net 换成 forgecdn（该域名国内不通）
      3) 运行 installer
    """
    import subprocess
    import requests

    # 1. 确定版本
    if not loader_version or loader_version in ("最新", "latest"):
        status("获取 NeoForge 版本列表...")
        r = requests.get(NEOFORGE_MAVEN + "/net/neoforged/neoforge/maven-metadata.xml",
                         timeout=30)
        r.raise_for_status()
        root = ET.fromstring(r.text)
        all_v = [v.text for v in root.iter("version")]
        # NeoForge 21.1.x 对应 MC 1.21.1
        parts = mc_version.split(".")
        prefix = (parts[1] + "." + parts[2]) if len(parts) >= 3 else mc_version
        cand = [v for v in all_v if v.startswith(prefix + ".")]
        if not cand:
            raise RuntimeError(f"没有找到适用于 MC {mc_version} 的 NeoForge")
        # 取最新的稳定版
        def verkey(v):
            try:
                return tuple(int(x) for x in v.split("."))
            except Exception:
                return (0,)
        loader_version = sorted(cand, key=verkey)[-1]
    status(f"NeoForge {loader_version}（MC {mc_version}）")

    # 2. 下载安装器
    jar_name = f"neoforge-{loader_version}-installer.jar"
    installer_url = f"{NEOFORGE_MAVEN}/net/neoforged/neoforge/{loader_version}/{jar_name}"
    cache = os.path.join(mc_dir, ".scl-cache")
    os.makedirs(cache, exist_ok=True)
    installer = os.path.join(cache, jar_name)

    if not os.path.isfile(installer):
        status(f"下载 NeoForge 安装器 {jar_name}")
        with requests.get(installer_url, stream=True, timeout=120) as r:
            r.raise_for_status()
            total = int(r.headers.get("Content-Length", 0))
            done = 0
            with open(installer, "wb") as f:
                for chunk in r.iter_content(65536):
                    f.write(chunk)
                    done += len(chunk)
                    if total:
                        status(f"下载安装器 {done*100//total}%", done, total)

    # 3. 打补丁：内部硬编码 maven.neoforged.net -> forgecdn
    patched = patch_neoforge_installer(installer)

    # 4. 确保 launcher_profiles.json 存在（安装器会检查）
    lp = os.path.join(mc_dir, "launcher_profiles.json")
    if not os.path.isfile(lp):
        with open(lp, "w", encoding="utf-8") as f:
            json.dump({"profiles": {}, "settings": {}, "version": 3}, f)

    # 5. 运行安装器
    status("运行 NeoForge 安装器（可能需要几分钟）")
    javaexe = java or "java"
    cmd = [javaexe, "-jar", installer, "--installClient", mc_dir]
    proc = subprocess.Popen(cmd, cwd=mc_dir, stdout=subprocess.PIPE,
                            stderr=subprocess.STDOUT, text=True,
                            encoding="utf-8", errors="replace")
    tail = []
    for line in proc.stdout:
        line = line.rstrip()
        if line:
            tail.append(line)
            if len(tail) > 40:
                tail.pop(0)
            # 安装器的输出当成进度信息转发
            if "Downloading" in line or "Extracting" in line or "Considering" in line:
                status(line[:150])
    proc.wait()
    if proc.returncode != 0:
        raise RuntimeError("NeoForge 安装器失败:\n" + "\n".join(tail[-15:]))
    status(f"NeoForge {loader_version} 安装完成")


def patch_neoforge_installer(jar_path):
    """
    把 installer jar 里的 maven.neoforged.net 换成 forgecdn。

    class 文件里的字符串在常量池里，格式是 tag(0x01)+长度(2字节)+内容，
    只换内容不改长度会抛 ClassFormatError，所以必须连长度一起改。
    """
    OLD = b"maven.neoforged.net"
    NEW = b"neoforged.forgecdn.net"

    with zipfile.ZipFile(jar_path) as zf:
        names = zf.namelist()
        hit = False
        for n in names:
            if n.endswith("/"):
                continue
            data = zf.read(n)
            if OLD in data:
                hit = True
                break
    if not hit:
        return jar_path   # 已经打过或不需要

    tmp = jar_path + ".patched"
    with zipfile.ZipFile(jar_path) as zin, \
            zipfile.ZipFile(tmp, "w", zipfile.ZIP_DEFLATED) as zout:
        for item in zin.infolist():
            data = zin.read(item.filename)
            if OLD in data:
                if item.filename.endswith(".class"):
                    data = patch_class_bytes(data, OLD, NEW)
                else:
                    data = data.replace(OLD, NEW)
            zout.writestr(item, data)
    os.replace(tmp, jar_path)
    status("安装器已切换到 forgecdn 源")
    return jar_path


def patch_class_bytes(data, old, new):
    """替换 class 常量池里的字符串，同时修正长度标记"""
    out = bytearray()
    pos = 0
    while True:
        idx = data.find(old, pos)
        if idx < 0:
            out += data[pos:]
            break
        # 前面 3 字节是 tag(0x01) + 2 字节长度
        is_cp = (idx >= 3 and data[idx - 3] == 0x01
                 and int.from_bytes(data[idx - 2:idx], "big") == len(old))
        if is_cp:
            out += data[pos:idx - 3]
            out.append(0x01)
            out += len(new).to_bytes(2, "big")
            out += new
        else:
            out += data[pos:idx]
            out += new
        pos = idx + len(old)
    return bytes(out)


def do_install_mrpack(mrpack, mc_dir, source, workers):
    """安装 Modrinth 整合包"""
    mll, inst, requests = install_minecraft_lib()
    saved = apply_patches(inst, requests, source, workers)
    try:
        status(f"安装整合包 {os.path.basename(mrpack)}")
        mll.mrpack.install_mrpack(mrpack, mc_dir, callback=make_callback())
        status("整合包安装完成")
    finally:
        inst.download_file, inst.install_assets, inst.install_libraries = saved


def main():
    raw = sys.stdin.read()
    if not raw.strip():
        emit({"event": "error", "error": "没有收到请求"})
        return 1

    try:
        req = json.loads(raw)
    except Exception as e:
        emit({"event": "error", "error": f"请求不是合法 JSON: {e}"})
        return 1

    action = req.get("action", "")
    mc_dir = req.get("mc_dir", "")
    source = req.get("source", "official")
    workers = int(req.get("workers", 32))

    emit({"event": "start", "action": action, "source": source, "workers": workers})
    t0 = time.time()

    try:
        if action == "install_vanilla":
            do_install_vanilla(req["mc_version"], mc_dir, source, workers)

        elif action == "install_loader":
            do_install_loader(req["loader"], req["mc_version"],
                              req.get("loader_version", ""), mc_dir,
                              source, workers, req.get("java", ""))

        elif action == "install_neoforge":
            do_install_neoforge(req["mc_version"], req.get("loader_version", ""),
                                mc_dir, source, workers, req.get("java", ""))

        elif action == "install_mrpack":
            do_install_mrpack(req["mrpack"], mc_dir, source, workers)

        elif action == "ping":
            pass

        else:
            raise RuntimeError(f"未知操作: {action}")

        emit({"event": "done", "elapsed": round(time.time() - t0, 1)})
        return 0

    except Exception as e:
        emit({"event": "error",
              "error": f"{type(e).__name__}: {e}",
              "trace": traceback.format_exc()[-3000:]})
        return 1


if __name__ == "__main__":
    sys.exit(main())
