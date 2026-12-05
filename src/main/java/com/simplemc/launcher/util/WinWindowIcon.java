package com.simplemc.launcher.util;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Windows 进程图标（任务管理器里显示的那个）。
 *
 * <p><b>为什么 JavaFX 设了图标还是显示咖啡杯</b>：
 * 启动器跑在 {@code javaw.exe} 里，进程的映像图标就是 Java 的。
 * JavaFX 的 {@code stage.getIcons()} 只发 {@code WM_SETICON} 改窗口图标，
 * 窗口的 <i>类图标</i>（{@code GetClassLongPtr(GCLP_HICON)}）还是 Java 默认的。
 * 任务管理器在某些视图下会回退到类图标，于是显示成咖啡杯。</p>
 *
 * <p>所以这里把两处都改掉：</p>
 * <ul>
 *   <li>{@code WM_SETICON} + {@code ICON_BIG/ICON_SMALL} → 标题栏、任务栏</li>
 *   <li>{@code SetClassLongPtr} + {@code GCLP_HICON/GCLP_HICONSM} → 类图标，
 *       任务管理器就认这个</li>
 * </ul>
 *
 * <p>实现方式和 {@link Win11Corners} 一样：不引依赖、不用 JNI，
 * 起一个 PowerShell 跑 P/Invoke，按进程 ID 找主窗口句柄再操作。</p>
 */
public final class WinWindowIcon {

    private WinWindowIcon() {}

    /**
     * 给当前进程的主窗口换图标。
     *
     * @param icoPath .ico 文件路径
     * @return 成功返回窗口句柄，失败返回 0
     */
    public static long apply(Path icoPath) {
        if (!Constants.isWindows()) return 0;
        if (icoPath == null || !Files.isRegularFile(icoPath)) {
            Log.warn("图标文件不存在，跳过任务管理器图标设置: " + icoPath);
            return 0;
        }

        long pid = ProcessHandle.current().pid();
        String script = buildScript(pid, icoPath.toAbsolutePath().toString());

        try {
            Path scriptFile = Constants.DATA_DIR.resolve("set_icon.ps1");
            Files.createDirectories(Constants.DATA_DIR);
            // 带 BOM 写入：Windows PowerShell 5.1 靠 BOM 判断 UTF-8，
            // 没 BOM 会按系统代码页解码
            byte[] body = script.getBytes(StandardCharsets.UTF_8);
            byte[] bom = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
            byte[] all = new byte[bom.length + body.length];
            System.arraycopy(bom, 0, all, 0, bom.length);
            System.arraycopy(body, 0, all, bom.length, body.length);
            Files.write(scriptFile, all);

            ProcessBuilder pb = new ProcessBuilder(
                    "powershell", "-NoProfile", "-NonInteractive",
                    "-ExecutionPolicy", "Bypass", "-File", scriptFile.toString());
            pb.redirectErrorStream(true);
            Process p = pb.start();
            String out = new String(p.getInputStream().readAllBytes(),
                    StandardCharsets.UTF_8).trim();
            p.waitFor(20, java.util.concurrent.TimeUnit.SECONDS);

            long hwnd = 0;
            boolean ok = false;
            for (String part : out.split("[\\s|]+")) {
                if (part.startsWith("hwnd=")) {
                    try {
                        hwnd = Long.parseLong(part.substring(5));
                    } catch (NumberFormatException ignored) {
                    }
                } else if (part.startsWith("ok=")) {
                    ok = "1".equals(part.substring(3));
                }
            }
            if (ok) {
                Log.info("已设置任务管理器窗口图标（hwnd=" + hwnd + "）");
            } else {
                Log.warn("设置窗口图标未完全生效: " + out.replace('\n', ' '));
            }
            return ok ? hwnd : 0;
        } catch (Exception e) {
            Log.warn("设置窗口图标失败: " + e.getMessage());
            return 0;
        }
    }

    /**
     * 把 jar 里的 icon.ico 释放到数据目录，返回路径。
     *
     * <p>PowerShell 那边要用 LoadImage 从磁盘加载，所以必须有实体文件。</p>
     */
    public static Path extractIcon() {
        try {
            Path target = Constants.DATA_DIR.resolve("icon.ico");
            try (InputStream in = WinWindowIcon.class.getResourceAsStream("/icon.ico")) {
                if (in == null) return Files.isRegularFile(target) ? target : null;
                Files.createDirectories(Constants.DATA_DIR);
                Files.write(target, in.readAllBytes());
            }
            return target;
        } catch (Exception e) {
            Log.warn("释放图标文件失败: " + e.getMessage());
            return null;
        }
    }

    private static String buildScript(long pid, String icoPath) {
        // 路径里可能有单引号，PowerShell 单引号字符串用两个单引号转义
        String safePath = icoPath.replace("'", "''");
        // 注意：这段生成的脚本必须是纯 ASCII。
        // Windows PowerShell 5.1 读无 BOM 的 .ps1 会按系统代码页（GBK）解码，
        // 脚本里只要有中文，乱码就会破坏后面的 C# 源码，
        // Add-Type 会报「类成员声明中的标记 if 无效」这种莫名其妙的错。
        return ""
            + "$ErrorActionPreference = 'Stop'\n"
            + "$src = @'\n"
            + "using System;\n"
            + "using System.Runtime.InteropServices;\n"
            + "public class SclIcon {\n"
            + "    [StructLayout(LayoutKind.Sequential)]\n"
            + "    public struct R { public int l, t, r, b; }\n"
            + "    public delegate bool EnumProc(IntPtr h, IntPtr p);\n"
            + "    [DllImport(\"user32.dll\")] public static extern bool EnumWindows(EnumProc cb, IntPtr p);\n"
            + "    [DllImport(\"user32.dll\")] public static extern uint GetWindowThreadProcessId(IntPtr h, out uint pid);\n"
            + "    [DllImport(\"user32.dll\")] public static extern bool IsWindowVisible(IntPtr h);\n"
            + "    [DllImport(\"user32.dll\")] public static extern bool GetWindowRect(IntPtr h, out R r);\n"
            + "    [DllImport(\"user32.dll\")] public static extern IntPtr SendMessage(IntPtr h, int msg, IntPtr wp, IntPtr lp);\n"
            + "    [DllImport(\"user32.dll\", EntryPoint=\"LoadImageW\", CharSet=CharSet.Unicode)]\n"
            + "    public static extern IntPtr LoadImage(IntPtr inst, string name, uint type, int cx, int cy, uint flags);\n"
            + "    [DllImport(\"user32.dll\", EntryPoint=\"SetClassLongPtrW\")]\n"
            + "    public static extern IntPtr SetClassLongPtr(IntPtr h, int idx, IntPtr val);\n"
            + "    public static IntPtr FindMain(uint target) {\n"
            + "        IntPtr best = IntPtr.Zero; int area = 0;\n"
            + "        EnumWindows((h, p) => {\n"
            + "            uint q; GetWindowThreadProcessId(h, out q);\n"
            + "            if (q != target || !IsWindowVisible(h)) return true;\n"
            + "            R r; GetWindowRect(h, out r);\n"
            + "            int a = (r.r - r.l) * (r.b - r.t);\n"
            + "            if (a > area) { area = a; best = h; }\n"
            + "            return true;\n"
            + "        }, IntPtr.Zero);\n"
            + "        return best;\n"
            + "    }\n"
            + "    public static int Apply(IntPtr h, string path) {\n"
            + "        const uint IMAGE_ICON = 1;\n"
            + "        const uint LR_LOADFROMFILE = 0x10;\n"
            + "        int done = 0;\n"
            + "        IntPtr big = LoadImage(IntPtr.Zero, path, IMAGE_ICON, 32, 32, LR_LOADFROMFILE);\n"
            + "        IntPtr small = LoadImage(IntPtr.Zero, path, IMAGE_ICON, 16, 16, LR_LOADFROMFILE);\n"
            + "        if (big == IntPtr.Zero) return 0;\n"
            + "        if (small == IntPtr.Zero) small = big;\n"
            + "        SendMessage(h, 0x0080, (IntPtr)1, big);\n"
            + "        SendMessage(h, 0x0080, (IntPtr)0, small);\n"
            + "        done++;\n"
            + "        try { SetClassLongPtr(h, -14, big); done++; } catch { }\n"
            + "        try { SetClassLongPtr(h, -34, small); done++; } catch { }\n"
            + "        return done;\n"
            + "    }\n"
            + "}\n"
            + "'@\n"
            + "if (-not ('SclIcon' -as [type])) { Add-Type -TypeDefinition $src }\n"
            + "$h = [SclIcon]::FindMain(" + pid + ")\n"
            + "if ($h -eq [IntPtr]::Zero) {\n"
            + "    Write-Output 'hwnd=0 ok=0'\n"
            + "    exit 0\n"
            + "}\n"
            + "$n = [SclIcon]::Apply($h, '" + safePath + "')\n"
            + "$okflag = 0\n"
            + "if ($n -ge 2) { $okflag = 1 }\n"
            + "Write-Output ('hwnd=' + $h.ToInt64() + ' ok=' + $okflag)\n";
    }
}
