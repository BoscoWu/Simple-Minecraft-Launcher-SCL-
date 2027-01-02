package com.simplemc.launcher.util;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;


public final class WinWindowIcon {

    private WinWindowIcon() {}

    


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
        
        String safePath = icoPath.replace("'", "''");
        
        
        
        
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
