#!/usr/bin/env python3
"""解析 Mach-O 的 minos（最低系统版本），判断 dylib 能不能在旧 macOS 上跑。

支持 LC_VERSION_MIN_MACOSX(0x24) 和 LC_BUILD_VERSION(0x32)。
"""
import struct
import sys


def read_macho_minos(data: bytes):
    """返回 (arch, minos 字符串) 列表"""
    results = []
    magic = struct.unpack_from(">I", data, 0)[0]

    slices = []
    if magic in (0xCAFEBABE, 0xCAFEBABF):          # fat binary
        n = struct.unpack_from(">I", data, 4)[0]
        for i in range(n):
            off = 8 + i * 20
            _cputype, _cpusub, offset, size, _align = struct.unpack_from(">IIIII", data, off)
            slices.append((offset, size))
    else:
        slices.append((0, len(data)))

    for offset, size in slices:
        try:
            results.append(_parse_slice(data[offset:offset + size]))
        except Exception as e:
            results.append((f"解析失败: {e}", None))
    return results


def _parse_slice(b: bytes):
    magic = struct.unpack_from("<I", b, 0)[0]
    if magic in (0xFEEDFACF, 0xFEEDFACE):
        endian = "<"
    elif magic in (0xCFFAEDFE, 0xCEFAEDFE):
        endian = ">"
    else:
        return (f"未知 magic 0x{magic:08X}", None)

    is64 = magic in (0xFEEDFACF, 0xCFFAEDFE)
    hdr = 32 if is64 else 28
    cputype, _sub, _ftype, ncmds, _sizecmds, _flags = struct.unpack_from(endian + "IIIIII", b, 4)
    arch = {0x01000007: "x86_64", 0x00000007: "i386",
            0x0100000C: "arm64", 0x0000000C: "arm"}.get(cputype, hex(cputype))

    off = hdr
    minos = None
    for _ in range(ncmds):
        cmd, cmdsize = struct.unpack_from(endian + "II", b, off)
        if cmd == 0x24:                                  # LC_VERSION_MIN_MACOSX
            version = struct.unpack_from(endian + "I", b, off + 8)[0]
            minos = _fmt(version)
        elif cmd == 0x32:                                # LC_BUILD_VERSION
            minos_raw = struct.unpack_from(endian + "I", b, off + 12)[0]
            minos = _fmt(minos_raw)
        off += cmdsize
    return (arch, minos)


def _fmt(v: int) -> str:
    return f"{v >> 16}.{(v >> 8) & 0xFF}.{v & 0xFF}"


def compare_needed(minos: str) -> bool:
    """10.15.7 上能否运行"""
    if not minos:
        return True
    try:
        major, minor = (int(x) for x in minos.split(".")[:2])
    except Exception:
        return True
    return (major, minor) <= (10, 15)


if __name__ == "__main__":
    for path in sys.argv[1:]:
        with open(path, "rb") as f:
            data = f.read()
        print(f"  {path}")
        for arch, minos in read_macho_minos(data):
            flag = "OK" if compare_needed(minos) else "!! 10.15 跑不了"
            print(f"    {arch:10} minos={minos or '?'}   {flag}")
