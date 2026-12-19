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

# 强制 stdin/stdout/stderr 用 UTF-8。
# Windows 下 Python 默认按系统代码页（GBK）解码，
# Java 传来的中文路径（如 "【子弹呼啸】xxx.zip"）会被解成乱码，
# 导致 FileNotFoundError。必须在读写之前就重配。
for _stream in (sys.stdin, sys.stdout, sys.stderr):
    try:
        _stream.reconfigure(encoding="utf-8", errors="replace")
    except Exception:
        pass

# 内置依赖目录（minecraft-launcher-lib / requests 等，由启动器释放出来）。
# 启动器用 python -E 调用（-E 会忽略 PYTHONPATH），所以目录是作为
# 第二个参数传进来的，这里手动插到 sys.path 最前面。
# 这样用户机器上不需要 pip install，首次下载也不会卡在装包上。
if len(sys.argv) > 1:
    _vendor = sys.argv[1]
    if os.path.isdir(_vendor):
        sys.path.insert(0, _vendor)
        os.environ.setdefault("SCL_VENDOR_DIR", _vendor)

BMCLAPI = "https://bmclapi2.bangbang93.com"

# MCIM：Modrinth / CurseForge 的文件与 API 镜像
# 域名替换规则见 https://www.mcimirror.top/ ：
#   api.modrinth.com:<path>  -> mod.mcimirror.top/modrinth<path>
#   cdn.modrinth.com:<path>  -> mod.mcimirror.top<path>
#   edge.forgecdn.net:<path> -> mod.mcimirror.top<path>
MCIM_BASE = "https://mod.mcimirror.top"

# 可用的国内镜像，按优选顺序。
# 前两个是 BMCLAPI 官方端点；后面是社区兼容镜像
# （协议相同，直接把 bmclapi2.bangbang93.com 换成这些域名即可）。
MIRROR_BASES = [
    "https://bmclapi2.bangbang93.com",
    "https://bmclapi.bangbang93.com",
    "https://mirror.hkmc.online",
    "https://bsmmirror.hkmc.online",
    "https://mirror.zerodream.net",
    "https://mirror.tcotp.cn:4443",
]

NEOFORGE_MAVEN = "https://neoforged.forgecdn.net/releases"

# 官方前缀 -> 各自的镜像相对路径（空前缀表示直接用镜像根）
_OFFICIAL_PREFIXES = [
    ("https://launchermeta.mojang.com", ""),
    ("https://piston-meta.mojang.com", ""),
    ("https://launcher.mojang.com", "/launcher"),
    ("https://resources.download.minecraft.net", "/assets"),
    ("https://libraries.minecraft.net", "/maven"),
]

# 镜像改写规则：官方前缀 -> BMCLAPI 前缀（第一个镜像，供旧代码使用）
MIRROR_RULES = [
    (official, MIRROR_BASES[0] + suffix)
    for official, suffix in _OFFICIAL_PREFIXES
] + [
    ("https://maven.neoforged.net/releases", NEOFORGE_MAVEN),
]


def mirror_urls(url, base):
    """把官方 URL 换成指定镜像；不可镜像时返回 None"""
    for official, suffix in _OFFICIAL_PREFIXES:
        if url.startswith(official):
            return url.replace(official, base + suffix, 1)
    return None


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
        # 用第一个镜像；下载失败的地址由库的重试逻辑再换（见 apply_patches）
        for base in MIRROR_BASES:
            m = mirror_urls(url, base)
            if m:
                return m
    elif source == "official":
        # 官方源：把已知镜像地址换回官方
        for base in MIRROR_BASES:
            for official, suffix in _OFFICIAL_PREFIXES:
                if url.startswith(base + suffix) and suffix:
                    return url.replace(base + suffix, official, 1)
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

    注意几个坑：
      - runtime 模块用的是 `from ._helper import download_file`，
        拿到的是独立引用，只改 inst.download_file 影响不到它，
        必须同时改 runtime.download_file（否则 Java 运行时下载不走镜像）
      - install_jvm_runtime / install_assets / install_libraries
        都有 max_workers 参数，但上层调用时不传，用的是默认值，
        所以要包一层把默认值顶上去
    """
    import minecraft_launcher_lib.runtime as rt

    _orig_download = inst.download_file
    _orig_download_rt = rt.download_file
    s = source

    def patched_download(url, *a, **kw):
        if s == "bmclapi":
            candidates = []
            for base in MIRROR_BASES:
                m = mirror_urls(url, base)
                if m and m not in candidates:
                    candidates.append(m)
            if url not in candidates:
                candidates.append(url)     # 官方兜底
        else:
            candidates = [to_mirror(url, s)]
        last = None
        for u in candidates:
            try:
                return _orig_download(u, *a, **kw)
            except Exception as e:
                last = e
        raise last

    def patched_download_rt(url, *a, **kw):
        if s == "bmclapi":
            candidates = []
            for base in MIRROR_BASES:
                m = mirror_urls(url, base)
                if m and m not in candidates:
                    candidates.append(m)
            if url not in candidates:
                candidates.append(url)
        else:
            candidates = [to_mirror(url, s)]
        last = None
        for u in candidates:
            try:
                return _orig_download_rt(u, *a, **kw)
            except Exception as e:
                last = e
        raise last

    inst.download_file = patched_download
    rt.download_file = patched_download_rt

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

    # Java 运行时（几百个小文件，并发低就很慢）
    _orig_jvm = None
    _orig_jvm_mod = None
    if hasattr(inst, "install_jvm_runtime"):
        _orig_jvm = inst.install_jvm_runtime
        _orig_jvm_mod = getattr(rt, "install_jvm_runtime", None)

        def patched_jvm(component, path, callback=None, max_workers=None):
            return _orig_jvm(component, path, callback=callback,
                             max_workers=workers if max_workers is None else max_workers)

        inst.install_jvm_runtime = patched_jvm
        if _orig_jvm_mod is not None:
            def patched_jvm_mod(component, path, callback=None, max_workers=None):
                return _orig_jvm_mod(component, path, callback=callback,
                                     max_workers=workers if max_workers is None else max_workers)
            rt.install_jvm_runtime = patched_jvm_mod

    # 跳过「顺手装一套 Java 运行时」。
    #
    # minecraft-launcher-lib 装原版时会连带下载一整套 JRE
    # （约 500 个文件、200+ MB），实测让安装时间多出 150 秒左右。
    # 而启动器本身有 Java 管理（JavaManager 会挑合适的 JDK，
    # 设置页也提供一键下载 Java 25），没必要重复装。
    # 需要时可以用 skip_jvm=False 关掉这个优化。
    if os.environ.get("SCL_INSTALL_JVM", "0") != "1":
        def _skip_jvm(component, path, callback=None, max_workers=None):
            cb = callback or {}
            cb.get("setStatus", lambda s: None)("跳过 Java 运行时（由启动器管理）")
        inst.install_jvm_runtime = _skip_jvm
        if hasattr(rt, "install_jvm_runtime"):
            rt.install_jvm_runtime = _skip_jvm

    return {
        "inst_download": _orig_download,
        "rt_download": _orig_download_rt,
        "assets": _orig_assets,
        "libs": _orig_libs,
        "jvm": _orig_jvm,
        "jvm_mod": _orig_jvm_mod,
    }


def restore_patches(inst, saved):
    """把打过的补丁还原，避免影响同一进程里的后续任务"""
    import minecraft_launcher_lib.runtime as rt
    if not saved:
        return
    if saved.get("inst_download"):
        inst.download_file = saved["inst_download"]
    if saved.get("rt_download"):
        rt.download_file = saved["rt_download"]
    if saved.get("assets"):
        inst.install_assets = saved["assets"]
    if saved.get("libs"):
        inst.install_libraries = saved["libs"]
    if saved.get("jvm") and saved.get("jvm_mod"):
        inst.install_jvm_runtime = saved["jvm"]
        rt.install_jvm_runtime = saved["jvm_mod"]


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
        restore_patches(inst, saved)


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
        restore_patches(inst, saved)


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


def do_install_mrpack(mrpack, mc_dir, target_dir, source, workers):
    """
    安装 Modrinth 整合包的文件到 target_dir。

    为什么不直接用 mll.mrpack.install_mrpack：
      1) 它是<b>串行</b>下载（for 循环），98 个文件要 3 分钟；
         我们用线程池并发，快得多
      2) 它会在 minecraft_directory 下建 mods/ config/，
         而启动器用的是版本隔离结构，文件要落到 versions/<id>/game/
         （它有 modpack_directory 参数能绕开，但串行的问题还在）
      3) 它还会自己装 MC 和加载器，那部分启动器已经单独做了

    所以这里只做两件事：并发下载清单里的文件 + 解压 overrides。
    """
    import zipfile
    import hashlib
    import requests
    from concurrent.futures import ThreadPoolExecutor

    if not target_dir:
        target_dir = mc_dir
    os.makedirs(target_dir, exist_ok=True)

    session = requests.Session()
    session.headers.update({"User-Agent": "SimpleMCLauncher/5.3.1"})

    with zipfile.ZipFile(mrpack) as zf:
        # ---- 1. 读清单 ----
        try:
            index = json.loads(zf.read("modrinth.index.json").decode("utf-8"))
        except KeyError:
            raise RuntimeError("不是有效的整合包（缺少 modrinth.index.json）")

        pack_name = index.get("name", "整合包")
        status(f"整合包: {pack_name}")

        files = []
        skipped = 0
        for f in index.get("files", []):
            env = (f.get("env") or {}).get("client", "required")
            if env == "unsupported":
                skipped += 1
                continue
            path = f.get("path", "")
            downloads = f.get("downloads") or []
            if not path or not downloads:
                skipped += 1
                continue
            files.append({
                "path": path,
                "urls": downloads,
                "sha1": (f.get("hashes") or {}).get("sha1", ""),
            })

        total = len(files)
        status(f"需要下载 {total} 个文件"
               + (f"（跳过 {skipped} 个仅服务端文件）" if skipped else ""))

        # ---- 2. 并发下载 ----
        #
        # 并发数不能给太高：cdn.modrinth.com 会按请求数限流，
        # 32 个并发会直接回 429，大量文件卡在 0 字节。
        # 实测 10 个左右最稳（Java 实现也是 8-10 个工作得很好）。
        mod_workers = max(4, min(12, workers))
        status(f"并发下载（{mod_workers} 线程）")

        done = [0]
        ok = [0]
        failed = []
        lock = threading.Lock()
        t_start = time.time()

        def download_one(item):
            rel = item["path"].replace("\\", "/")
            dest = os.path.normpath(os.path.join(target_dir, rel))
            # 防目录穿越
            if not os.path.abspath(dest).startswith(os.path.abspath(target_dir)):
                with lock:
                    done[0] += 1
                return

            os.makedirs(os.path.dirname(dest), exist_ok=True)
            sha1 = item["sha1"]

            # 已存在且 sha1 匹配就跳过
            if sha1 and os.path.isfile(dest) and sha1_of(dest) == sha1:
                with lock:
                    ok[0] += 1
                    done[0] += 1
                return

            last_err = None
            success = False
            urls = order_urls(item["urls"])
            if not urls:
                with lock:
                    failed.append(f"{rel}: 没有下载地址")
                    done[0] += 1
                return

            # 引擎：轮流换源 + Range 续传 + 429 退避。
            #
            # 实测 cdn.modrinth.com 在大文件上会卡住，并发一高还会回 429；
            # 而每个文件都带 mediafilez / edge.forgecdn.net 备用地址。
            # 所以不能「把一个源试满次数再换」——那要白等好几分钟，
            # 应该每轮换一个源，坏源很快就被跳过。
            tmp = dest + ".part"
            for attempt in range(10):
                url = urls[attempt % len(urls)]
                have = os.path.getsize(tmp) if os.path.isfile(tmp) else 0
                headers = {}
                if have > 0:
                    headers["Range"] = f"bytes={have}-"

                try:
                    # (连接超时, 读超时)：读超时设短，卡住就尽快换源
                    with session.get(url, stream=True, timeout=(8, 20),
                                     headers=headers) as r:
                        if r.status_code == 429:
                            # 被限流：稍等再换源，别硬顶
                            last_err = "HTTP 429（限流）"
                            time.sleep(1.5 + attempt)
                            continue

                        if r.status_code == 416:
                            if sha1 and os.path.isfile(tmp) and sha1_of(tmp) == sha1:
                                os.replace(tmp, dest)
                                success = True
                                break
                            try:
                                os.remove(tmp)
                            except Exception:
                                pass
                            continue

                        if r.status_code not in (200, 206):
                            last_err = f"HTTP {r.status_code}  ({url.split('/')[2]})"
                            continue

                        # 206 = 断点续传；200 = 重新开始
                        mode = "ab" if (r.status_code == 206 and have > 0) else "wb"
                        with open(tmp, mode) as fh:
                            for chunk in r.iter_content(262144):
                                if chunk:
                                    fh.write(chunk)

                    if sha1:
                        if sha1_of(tmp) != sha1:
                            try:
                                os.remove(tmp)
                            except Exception:
                                pass
                            last_err = "SHA1 不匹配"
                            continue
                    safe_replace(tmp, dest)
                    success = True
                    break
                except PermissionError:
                    # Windows 上写文件/改名会撞上 Defender 的实时扫描：
                    # 刚写完的文件被杀软锁住，open / os.replace 直接
                    # PermissionError。等它扫完再来就行，不算致命错误。
                    last_err = "文件被占用（杀软扫描中）"
                    time.sleep(0.6 + attempt * 0.4)
                    continue
                except Exception as e:
                    last_err = f"{type(e).__name__} ({url.split('/')[2]})"
                    # 保留 .part，下一轮换源后接着下

            with lock:
                if success:
                    ok[0] += 1
                else:
                    failed.append((item, f"{rel}: {last_err}"))
                done[0] += 1
                n = done[0]
                if n % 5 == 0 or n == total:
                    elapsed = time.time() - t_start
                    status(f"下载整合包 {n}/{total}  {elapsed:.0f}s", n, total)

        with ThreadPoolExecutor(max_workers=mod_workers) as pool:
            list(pool.map(download_one, files))

        elapsed = time.time() - t_start
        status(f"首轮下载：{ok[0]}/{total} 成功，耗时 {elapsed:.0f} 秒")

        # ---- 补充重试 ----
        #
        # 首轮总会有几个漏网：forgecdn 偶发 404、被限流、
        # 或者大文件刚写完被杀软锁住（PermissionError）。
        # 这些基本都是瞬时的，等一会儿、并发降低，重试就能过。
        # 配合 .part 断点续传，重试不会从零开始下。
        for round_no in range(1, 3):
            if not failed:
                break
            pending = list(failed)
            failed.clear()
            status(f"重试第 {round_no} 轮：{len(pending)} 个文件")
            time.sleep(2.0 * round_no)

            retry_items = [it for it, _ in pending]
            old_workers = mod_workers
            with ThreadPoolExecutor(max_workers=max(2, min(4, old_workers))) as pool:
                list(pool.map(download_one, retry_items))

            ok_before = ok[0]
            status(f"第 {round_no} 轮补下成功 {ok[0] - ok_before} 个"
                   f"，仍有 {len(failed)} 个失败")

        elapsed = time.time() - t_start
        status(f"文件下载完毕：{ok[0]}/{total} 成功，耗时 {elapsed:.0f} 秒")
        if failed:
            status(f"有 {len(failed)} 个文件最终失败")
            for _it, msg in failed[:10]:
                status("  失败: " + msg[:150])
            # 有失败就报错，让上层知道结果不完整
            raise RuntimeError(
                f"{len(failed)}/{total} 个文件下载失败，"
                f"例如：{failed[0][1][:200]}")

        # overrides 由 Java 侧解压。
        # 实测 Python 从 zip 里逐个解压 6000+ 个小文件要 40 多分钟
        # （Windows 上每个新建文件都会被 Defender 扫一遍），
        # 而 Java 用 Files.copy 从已解压的临时目录复制只要几秒。
        # 所以这里只负责下载，解压交给 Java 做。
        status(f"整合包文件下载完成（{ok[0]}/{total}）")


def sha1_of(path):
    """算文件 SHA1"""
    import hashlib
    h = hashlib.sha1()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def safe_replace(src, dst):
    """
    把临时文件改名成目标文件，容忍 Windows 上的杀软锁。

    <p>Windows Defender 会在文件刚写完时立刻扫描，此时
    {@code os.replace} 会抛 PermissionError。重试几次就好，
    实在不行就退化成先删再改名。</p>
    """
    last = None
    for i in range(6):
        try:
            os.replace(src, dst)
            return
        except PermissionError as e:
            last = e
            time.sleep(0.4 + i * 0.3)
        except Exception as e:
            last = e
            time.sleep(0.3)
    # 最后兜底：删掉目标再改名
    try:
        if os.path.exists(dst):
            os.remove(dst)
        import shutil as _sh
        _sh.move(src, dst)
        return
    except Exception:
        pass
    raise last if last else RuntimeError("改名失败: " + dst)


def to_mcim(url):
    """把 Modrinth / ForgeCDN 的地址换成 MCIM 镜像地址；不可用时返回 None。"""
    if not url:
        return None
    if url.startswith("https://cdn.modrinth.com/"):
        return MCIM_BASE + "/" + url[len("https://cdn.modrinth.com/"):]
    if url.startswith("https://api.modrinth.com/"):
        return MCIM_BASE + "/modrinth/" + url[len("https://api.modrinth.com/"):]
    if url.startswith("https://edge.forgecdn.net/"):
        return MCIM_BASE + "/" + url[len("https://edge.forgecdn.net/"):]
    return None


def order_urls(urls):
    """
    给下载地址排序：其它镜像 → MCIM → cdn.modrinth.com 最后。

    实测同一个文件：
      cdn.modrinth.com        1.3 MB 花了 50.9 秒（26 KB/s，被限速）
      mediafilez.forgecdn.net 1.3 MB 花了  3.1 秒
      edge.forgecdn.net       1.3 MB 花了  4.7 秒
    modrinth 的 CDN 在国内被限到爬，但它在清单里排第一，
    照着顺序下就会卡死，所以必须主动把镜像提到前面。
    MCIM 是第三方 Modrinth/CurseForge 文件镜像，放在 forgecdn 之后、
    官方 CDN 之前 —— 它不可用时请求会失败，自动轮到后面的官方地址。
    """
    expanded = []
    for u in urls:
        m = to_mcim(u)
        if m and m not in expanded:
            expanded.append(m)
        if u not in expanded:
            expanded.append(u)

    def rank(u):
        host = u.split("/")[2].lower() if "//" in u else ""
        if "mcimirror" in host:
            return 2
        if "forgecdn" in host:
            return 0          # 镜像优先
        if "modrinth" in host:
            return 9          # 被限速，放最后
        return 5
    return sorted(expanded, key=rank)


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
            do_install_mrpack(req["mrpack"], mc_dir,
                              req.get("target_dir", ""), source, workers)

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
