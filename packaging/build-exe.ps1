# ============================================================
#  Windows 单文件打包
#
#  产物：target/dist/SimpleMCLauncher.exe
#
#  最终形态（用户解压后看到的）：
#    SimpleMCLauncher.exe     双击运行，唯一需要的文件
#    pyLauncher/              首次运行自动生成
#
#  exe 内部携带 payload.zip（jar + jlink 精简 JRE），
#  首次运行解压到 %LOCALAPPDATA%\SimpleMCLauncher\runtime-<hash>。
# ============================================================
param(
    [string]$Version = "",
    [switch]$KeepWork
)

$ErrorActionPreference = "Stop"
$proj = Split-Path -Parent $PSScriptRoot
Set-Location $proj

if (-not $Version) {
    # 必须显式按 UTF-8 读；默认按 ANSI 读会让中文注释变成乱码，XML 解析失败
    $xmlText = [System.IO.File]::ReadAllText((Join-Path $proj "pom.xml"),
        [System.Text.Encoding]::UTF8)
    $xml = [xml]$xmlText
    $Version = $xml.project.version
}
Write-Host "==> Version: $Version"

$work       = Join-Path $proj "target\singleexe"
$outDir     = Join-Path $proj "target\dist"
$payloadDir = Join-Path $work "payload"
$jreDir     = Join-Path $payloadDir "jre"
$icon       = Join-Path $proj "src\main\resources\icon.ico"

# 任务管理器「应用」列表里显示的名字，以及版本信息
$appName     = "SimpleMCLauncher"
$productName = "Simple MC Launcher"
$verNum      = $Version
$appDir     = Join-Path $payloadDir "app"

Remove-Item -Recurse -Force $work -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path $payloadDir, $appDir, $outDir | Out-Null
# jreDir 不能预建，jlink 要求输出目录不存在

# ---------- 1. 构建 jar ----------
# 先把 minecraft-launcher-lib 等 Python 依赖打包进 resources，
# 用户就不用联网 pip install（那是首次下载慢的主要原因）。
Write-Host "==> 准备内置 Python 依赖"
$pyExe = $null
foreach ($cand in @("python", "python3", "py")) {
    $cmd = Get-Command $cand -ErrorAction SilentlyContinue
    if (-not $cmd) { continue }
    # 必须自带 pip，否则没法下载 wheel（msys64 里的 python 就没有）
    $prev = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    & $cmd.Source -c "import pip" *> $null
    $hasPip = ($LASTEXITCODE -eq 0)
    $ErrorActionPreference = $prev
    if ($hasPip) { $pyExe = $cmd.Source; break }
}
if ($pyExe) {
    $prev = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    $prevEnc = $env:PYTHONIOENCODING
    $env:PYTHONIOENCODING = "utf-8"
    & $pyExe (Join-Path $proj "packaging\vendor-py.py")
    $env:PYTHONIOENCODING = $prevEnc
    $ErrorActionPreference = $prev
    Write-Host "    内置依赖处理结束"
    $vz = Join-Path $proj "src\main\resources\py\vendor.zip"
    if (Test-Path $vz) {
        Write-Host ("    内置 Python 依赖: OK ({0:N0} KB)" -f ((Get-Item $vz).Length / 1KB))
    } else {
        Write-Host "    WARN: 未生成 vendor.zip，用户端仍需联网安装依赖"
    }
} else {
    Write-Host "    未找到带 pip 的 python，跳过内置依赖（运行时仍会自动安装）"
}

Write-Host "==> Maven package"
& cmd /c "mvnw.cmd -q -B -DskipTests package 2>&1" | Out-Null
if ($LASTEXITCODE -ne 0) { throw "Maven 构建失败" }

$mainJar = Join-Path $proj "target\SimpleMCLauncher.jar"
if (-not (Test-Path $mainJar)) { throw "找不到 $mainJar" }
Copy-Item $mainJar $appDir

Get-ChildItem (Join-Path $proj "target\dependency") -Filter "*.jar" |
    Where-Object { $_.Name -match '^javafx-.*-win\.jar$' } |
    ForEach-Object { Copy-Item $_.FullName $appDir }

Write-Host "    app jar: $((Get-ChildItem $appDir -Filter '*.jar').Count) 个"

# ---------- 2. jlink 精简 JRE ----------
Write-Host "==> jlink 生成精简 JRE"
$jlink = Join-Path $env:JAVA_HOME "bin\jlink.exe"
if (-not (Test-Path $jlink)) { throw "找不到 jlink: $jlink" }

# 这个 JRE 有两个用途，模块必须同时满足：
#   1. 跑启动器本身：java.net.http（网络）、jdk.crypto.ec（TLS）
#   2. 跑 Minecraft：java.compiler、java.sql 等
#      （用 jdeps 分析 1.21.1 游戏 jar 得出的依赖）
# 少任何一个，用户没装 Java 时游戏就起不来。
# 需要的模块。JDK 17 和 21 的模块集合略有差异（例如 jdk.crypto.ec
# 在较新版本里已经并入 java.base），所以下面会按当前 JDK 实际支持的
# 模块过滤一遍 —— 否则 jlink 会因为「找不到模块」直接失败。
$wantedModules = @(
    # 启动器
    "java.base", "java.desktop", "java.net.http", "java.logging",
    "java.management", "java.naming", "java.prefs", "java.xml",
    "jdk.crypto.ec", "jdk.crypto.cryptoki", "jdk.charsets",
    "jdk.jfr", "jdk.unsupported",
    # Minecraft 需要但上面没有的
    "java.compiler", "java.sql", "java.instrument", "jdk.zipfs",
    "jdk.management", "java.security.jgss"
)

# 按当前 JDK 实际支持的模块过滤（JDK 17 与 21 的模块集合不同）
$javaExe = Join-Path $env:JAVA_HOME "bin\java.exe"
$available = (& $javaExe --list-modules 2>$null) |
    ForEach-Object { ($_ -split '@')[0].Trim() }
$modules = @()
foreach ($m in $wantedModules) {
    if ($available -contains $m) { $modules += $m }
    else { Write-Host "    跳过不存在的模块: $m" }
}
$modules = ($modules -join ",")

# --compress=zip-9 是 JDK 21 才支持的写法，JDK 17 只认 --compress=2。
# 先按新写法试，失败再退回旧写法（CI 用 JDK 17，本地可能用 21）。
$jlinkArgs = @(
    "--add-modules", $modules,
    "--output", $jreDir,
    "--strip-debug", "--no-header-files", "--no-man-pages",
    "--compress=zip-9"
)
& $jlink @jlinkArgs
if ($LASTEXITCODE -ne 0) {
    Write-Host "    zip-9 压缩不支持，改用 --compress=2（JDK 17）"
    if (Test-Path $jreDir) { Remove-Item -Recurse -Force $jreDir }
    & $jlink --add-modules $modules --output $jreDir `
        --strip-debug --no-header-files --no-man-pages --compress=2
    if ($LASTEXITCODE -ne 0) { throw "jlink 失败" }
}

$jreSize = (Get-ChildItem $jreDir -Recurse -File | Measure-Object Length -Sum).Sum
Write-Host ("    JRE: {0:N1} MB" -f ($jreSize / 1MB))

# ---------- 2.5 给 javaw.exe 换图标 ----------
#
# 启动器实际跑在 jlink 出来的 javaw.exe 里，任务管理器（详细信息视图）
# 显示的是这个 exe 的映像图标，也就是 Java 咖啡杯。JavaFX 只能改窗口图标，
# 改不了它。所以这里直接把 javaw.exe 自己的图标资源替换掉。
#
# 用 kernel32 的 BeginUpdateResource / UpdateResource / EndUpdateResource，
# 就是 rcedit 干的事，不需要额外工具。
Write-Host "==> 给 javaw.exe 换图标"
$javawExe = Join-Path $jreDir "bin\javaw.exe"
if ((Test-Path $javawExe) -and (Test-Path $icon)) {
    try {
        Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;
public class SclIconRes {
    [DllImport("kernel32.dll", SetLastError=true, CharSet=CharSet.Unicode)]
    public static extern IntPtr BeginUpdateResource(string file, bool deleteExisting);
    [DllImport("kernel32.dll", SetLastError=true)]
    public static extern bool UpdateResource(IntPtr h, IntPtr type, IntPtr name, ushort lang, byte[] data, int size);
    [DllImport("kernel32.dll", SetLastError=true)]
    public static extern bool EndUpdateResource(IntPtr h, bool discard);
}
'@ -ErrorAction Stop

        $icoBytes = [System.IO.File]::ReadAllBytes($icon)
        $imgCount = [BitConverter]::ToUInt16($icoBytes, 4)
        $entries = @()
        for ($i = 0; $i -lt $imgCount; $i++) {
            $off = 6 + $i * 16
            $entries += [pscustomobject]@{
                W = $icoBytes[$off]
                H = $icoBytes[$off + 1]
                CC = $icoBytes[$off + 2]
                Planes = [BitConverter]::ToUInt16($icoBytes, $off + 4)
                Bpp = [BitConverter]::ToUInt16($icoBytes, $off + 6)
                Size = [BitConverter]::ToUInt32($icoBytes, $off + 8)
                Off = [BitConverter]::ToUInt32($icoBytes, $off + 12)
            }
        }

        $hUp = [SclIconRes]::BeginUpdateResource($javawExe, $false)
        if ($hUp -eq [IntPtr]::Zero) { throw "BeginUpdateResource 失败" }
        try {
            for ($i = 0; $i -lt $entries.Count; $i++) {
                $e = $entries[$i]
                $d = New-Object byte[] $e.Size
                [Array]::Copy($icoBytes, $e.Off, $d, 0, $e.Size)
                if (-not [SclIconRes]::UpdateResource($hUp, [IntPtr]3, [IntPtr]($i + 1), 0, $d, $e.Size)) {
                    throw "写入 RT_ICON $($i + 1) 失败"
                }
            }
            $ms = New-Object System.IO.MemoryStream
            $bw = New-Object System.IO.BinaryWriter($ms)
            $bw.Write([uint16]0); $bw.Write([uint16]1); $bw.Write([uint16]$entries.Count)
            for ($i = 0; $i -lt $entries.Count; $i++) {
                $e = $entries[$i]
                $bw.Write([byte]$e.W); $bw.Write([byte]$e.H); $bw.Write([byte]$e.CC); $bw.Write([byte]0)
                $bw.Write([uint16]$e.Planes); $bw.Write([uint16]$e.Bpp)
                $bw.Write([uint32]$e.Size); $bw.Write([uint16]($i + 1))
            }
            $bw.Flush()
            $grp = $ms.ToArray()
            $bw.Close()
            if (-not [SclIconRes]::UpdateResource($hUp, [IntPtr]14, [IntPtr]1, 0, $grp, $grp.Length)) {
                throw "写入 RT_GROUP_ICON 失败"
            }
            if (-not [SclIconRes]::EndUpdateResource($hUp, $false)) { throw "EndUpdateResource 失败" }
        } catch {
            [void][SclIconRes]::EndUpdateResource($hUp, $true)
            throw
        }
        Write-Host ("    javaw.exe 图标已替换（{0} 个尺寸）" -f $entries.Count)
    } catch {
        # 换图标失败不该让整个构建失败，只是任务管理器里显示 Java 图标
        Write-Host ("    [警告] 换图标失败，继续构建: " + $_.Exception.Message)
    }
} else {
    Write-Host "    [警告] 找不到 javaw.exe 或 icon.ico，跳过"
}

# ---------- 2.6 改 javaw.exe 的版本信息 ----------
#
# 任务管理器「应用」列表显示的名字来自 exe 版本信息里的 FileDescription
# （javaw.exe 是「OpenJDK Platform binary」）。改成 SimpleMCLauncher。
#
# 同样用 UpdateResource 写 RT_VERSION。手写 VS_VERSIONINFO 时要注意：
# szKey 后面的对齐必须相对「节点起点」算（含 6 字节头），
# 否则 Windows 解析不出来，读回来所有字段都是空。
Write-Host "==> 改 javaw.exe 版本信息"
if (Test-Path $javawExe) {
    try {
        Add-Type -TypeDefinition @'
using System;
using System.Collections.Generic;
using System.Text;
using System.Runtime.InteropServices;

public class SclVerRes {
    [DllImport("kernel32.dll", SetLastError=true, CharSet=CharSet.Unicode)]
    public static extern IntPtr BeginUpdateResource(string file, bool deleteExisting);
    [DllImport("kernel32.dll", SetLastError=true)]
    public static extern bool UpdateResource(IntPtr h, IntPtr type, IntPtr name, ushort lang, byte[] data, int size);
    [DllImport("kernel32.dll", SetLastError=true)]
    public static extern bool EndUpdateResource(IntPtr h, bool discard);

    const int RT_VERSION = 16;

    static void Pad(List<byte> b) { while (b.Count % 4 != 0) b.Add(0); }

    static void U16(List<byte> b, int v) {
        b.Add((byte)(v & 0xFF));
        b.Add((byte)((v >> 8) & 0xFF));
    }

    static byte[] Node(string key, int wValueLength, int wType,
                       byte[] value, List<byte[]> children) {
        List<byte> b = new List<byte>();
        U16(b, 0);
        U16(b, wValueLength);
        U16(b, wType);
        b.AddRange(Encoding.Unicode.GetBytes(key));
        b.Add(0); b.Add(0);
        Pad(b);
        if (value != null && value.Length > 0) { b.AddRange(value); Pad(b); }
        if (children != null) {
            foreach (byte[] c in children) b.AddRange(c);
            Pad(b);
        }
        byte[] arr = b.ToArray();
        int len = arr.Length;
        arr[0] = (byte)(len & 0xFF);
        arr[1] = (byte)((len >> 8) & 0xFF);
        return arr;
    }

    static byte[] Text(string key, string value) {
        byte[] v = Encoding.Unicode.GetBytes(value + "\0");
        return Node(key, value.Length + 1, 1, v, null);
    }

    static byte[] Fixed(int v1, int v2, int v3, int v4) {
        List<byte> b = new List<byte>();
        b.AddRange(BitConverter.GetBytes(0xFEEF04BDu));
        b.AddRange(BitConverter.GetBytes(0x00010000u));
        b.AddRange(BitConverter.GetBytes(((uint)v1 << 16) | (uint)v2));
        b.AddRange(BitConverter.GetBytes(((uint)v3 << 16) | (uint)v4));
        b.AddRange(BitConverter.GetBytes(((uint)v1 << 16) | (uint)v2));
        b.AddRange(BitConverter.GetBytes(((uint)v3 << 16) | (uint)v4));
        b.AddRange(BitConverter.GetBytes(0x3Fu));
        b.AddRange(BitConverter.GetBytes(0u));
        b.AddRange(BitConverter.GetBytes(0x40004u));
        b.AddRange(BitConverter.GetBytes(1u));
        b.AddRange(BitConverter.GetBytes(0u));
        b.AddRange(BitConverter.GetBytes(0u));
        b.AddRange(BitConverter.GetBytes(0u));
        return b.ToArray();
    }

    public static byte[] Build(string appName, string productName, string version,
                               string company, string exeName) {
        string[] p = version.Split('.');
        int v1 = p.Length > 0 ? int.Parse(p[0]) : 1;
        int v2 = p.Length > 1 ? int.Parse(p[1]) : 0;
        int v3 = p.Length > 2 ? int.Parse(p[2]) : 0;
        int v4 = p.Length > 3 ? int.Parse(p[3]) : 0;

        List<byte[]> ss = new List<byte[]>();
        ss.Add(Text("CompanyName", company));
        ss.Add(Text("FileDescription", appName));
        ss.Add(Text("FileVersion", version));
        ss.Add(Text("InternalName", appName));
        ss.Add(Text("LegalCopyright", ""));
        ss.Add(Text("OriginalFilename", exeName));
        ss.Add(Text("ProductName", productName));
        ss.Add(Text("ProductVersion", version));

        byte[] table = Node("040904b0", 0, 1, null, ss);
        byte[] strInfo = Node("StringFileInfo", 0, 1, null, new List<byte[]> { table });
        byte[] trans = Node("Translation", 4, 0, new byte[] { 0x09, 0x04, 0xB0, 0x04 }, null);
        byte[] varInfo = Node("VarFileInfo", 0, 1, null, new List<byte[]> { trans });

        return Node("VS_VERSION_INFO", 52, 0, Fixed(v1, v2, v3, v4),
                    new List<byte[]> { strInfo, varInfo });
    }

    public static void Apply(string exePath, byte[] blob, int lang) {
        IntPtr h = BeginUpdateResource(exePath, false);
        if (h == IntPtr.Zero) throw new Exception("BeginUpdateResource 失败");
        bool ok = false;
        try {
            if (!UpdateResource(h, (IntPtr)RT_VERSION, (IntPtr)1, (ushort)lang, blob, blob.Length))
                throw new Exception("UpdateResource 失败");
            if (!EndUpdateResource(h, false)) throw new Exception("EndUpdateResource 失败");
            ok = true;
        } finally {
            if (!ok) { try { EndUpdateResource(h, true); } catch {} }
        }
    }
}
'@ -ErrorAction Stop

        $blob = [SclVerRes]::Build($appName, $productName, $verNum,
                                   "BoscoWu", "SimpleMCLauncher.exe")
        # 写中性语言和英文两种，不同区域设置下都能读到
        [SclVerRes]::Apply($javawExe, $blob, 0)
        try { [SclVerRes]::Apply($javawExe, $blob, 1033) } catch { }
        Write-Host "    javaw.exe 版本信息已改为 $appName"
    } catch {
        Write-Host ("    [警告] 改版本信息失败，继续构建: " + $_.Exception.Message)
    }
} else {
    Write-Host "    [警告] 找不到 javaw.exe，跳过"
}

# ---------- 3. 打 payload.zip ----------
Write-Host "==> 打包 payload"
$payloadZip = Join-Path $work "payload.zip"
Add-Type -AssemblyName System.IO.Compression.FileSystem
[System.IO.Compression.ZipFile]::CreateFromDirectory(
    $payloadDir, $payloadZip,
    [System.IO.Compression.CompressionLevel]::Optimal, $false)

Write-Host ("    payload.zip: {0:N1} MB" -f ((Get-Item $payloadZip).Length / 1MB))

# ---------- 4. 编译 stub ----------
Write-Host "==> 编译启动器"
$csc = Get-ChildItem "C:\Windows\Microsoft.NET\Framework64" -Filter "csc.exe" -Recurse |
    Where-Object { $_.FullName -like "*v4.0.30319*" } | Select-Object -First 1
if (-not $csc) { throw "找不到 csc.exe（需要 .NET Framework 4）" }

$stubSrc = Join-Path $proj "packaging\LauncherStub.cs"
$exe     = Join-Path $outDir "SimpleMCLauncher.exe"

# 参数必须逐个用数组元素传，不能写成 "/resource:$x,name"
# （PowerShell 不会展开那种 token 里的变量）
$cscArgs = @(
    "/nologo"
    "/target:winexe"
    "/platform:anycpu"
    "/out:$exe"
    "/r:System.Windows.Forms.dll"
    "/r:System.IO.Compression.dll"
    "/r:System.IO.Compression.FileSystem.dll"
    ("/resource:" + $payloadZip + ",payload.zip")
)
if (Test-Path $icon) { $cscArgs += ("/win32icon:" + $icon) }
$cscArgs += $stubSrc

& $csc.FullName @cscArgs 2>&1 | Select-Object -Last 5
if ($LASTEXITCODE -ne 0) { throw "csc 编译失败" }
if (-not (Test-Path $exe)) { throw "未生成 $exe" }

Write-Host ""
Write-Host "==> 产物：$exe"
Write-Host ("    大小: {0:N1} MB" -f ((Get-Item $exe).Length / 1MB))

if (-not $KeepWork) {
    Remove-Item -Recurse -Force $work -ErrorAction SilentlyContinue
}
