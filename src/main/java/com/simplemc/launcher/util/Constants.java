package com.simplemc.launcher.util;

import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 全局常量与路径。
 */
public final class Constants {

    private Constants() {}

    public static final String APP_NAME = "极简 MC 启动器";
    public static final String APP_TITLE = "极简 MC 启动器";
    public static final String VERSION = "v5.3.16";

    public static final String REPO_OWNER = "BoscoWu";
    public static final String REPO_NAME = "Simple-Minecraft-Launcher-SCL-";

    /**
     * GitHub 加速镜像（已剔除会跳广告站的 ghps.cc）。
     *
     * <p>这些镜像对<b>不同路径的支持不一致</b>，所以要分两个列表用：</p>
     * <ul>
     *   <li>{@link #GH_MIRRORS_API} 查 releases 元数据（走 api.github.com）</li>
     *   <li>{@link #GH_MIRRORS} 下载文件（走 releases/download）</li>
     * </ul>
     *
     * <p>本列表用于<b>文件下载</b>，顺序按 2026-11 实测的
     * releases/download 可用性排列。</p>
     */
    public static final String[] GH_MIRRORS = {
        "https://ghfast.top/",
        "https://ghproxy.net/",
        "https://gh-proxy.com/",
    };

    /**
     * 能代理 {@code api.github.com} 的镜像，用于检查更新。
     *
     * <p>实测（2026-11）：gh-proxy.com 可用且返回实时数据；
     * ghfast.top / ghproxy.net 对 API 返回 403。
     * 排第一的是最可靠的。</p>
     */
    public static final String[] GH_MIRRORS_API = {
        "https://gh-proxy.com/",
        "https://ghfast.top/",
        "https://ghproxy.net/",
    };

    /** 黑名单镜像：无论如何都不使用 */
    public static final String[] MIRROR_BLACKLIST = { "ghps.cc" };

    /**
     * 第三方 GitHub 数据代理。
     *
     * <p><b>仅作兜底</b>：实测它有数小时的缓存延迟，
     * 会漏报新版本，不能当主渠道。</p>
     */
    public static final String UNGH_API = "https://ungh.cc/repos";

    public static final String USER_AGENT = "SimpleMCLauncher/" + VERSION;

    /** Microsoft OAuth（Minecraft 正版登录） */
    public static final String MS_CLIENT_ID = "8d7c60d0-fddf-464c-a9f4-d190f1daa576";
    public static final String MS_SCOPE = "XboxLive.signin offline_access";

    /**
     * 数据目录：优先用程序目录下的 pyLauncher（便携），
     * 程序目录不可写时（如装到 /opt、/Applications）退回用户目录。
     */
    public static final Path APP_DIR = resolveAppDir();
    public static final Path DATA_DIR = resolveDataDir();
    public static final Path MC_DIR = DATA_DIR.resolve(".minecraft");
    public static final Path SERVER_DIR = DATA_DIR.resolve("servers");
    public static final Path JAVA_DIR = DATA_DIR.resolve("java");
    public static final Path CONFIG_FILE = DATA_DIR.resolve("launcher_config.json");
    public static final Path LOG_FILE = DATA_DIR.resolve("launcher.log");

    /**
     * 决定数据目录位置。
     *
     * <ul>
     *   <li>程序目录可写 → {@code <程序目录>/pyLauncher}（便携，可放U盘）</li>
     *   <li>程序目录不可写 → 用户数据目录（deb / dmg 安装的情形）</li>
     * </ul>
     */
    private static Path resolveDataDir() {
        String override = System.getProperty("scl.data.dir");
        if (override != null && !override.isBlank()) {
            return Paths.get(override).toAbsolutePath();
        }

        Path portable = APP_DIR.resolve("pyLauncher");
        if (isWritableDir(APP_DIR)) {
            return portable;
        }

        // 程序装在系统目录，退到用户数据目录
        Path home = Paths.get(System.getProperty("user.home", "."));
        String os = System.getProperty("os.name", "").toLowerCase();
        Path base;
        if (os.contains("mac")) {
            base = home.resolve("Library/Application Support");
        } else if (os.contains("win")) {
            String appData = System.getenv("APPDATA");
            base = (appData != null && !appData.isBlank())
                    ? Paths.get(appData)
                    : home.resolve("AppData/Roaming");
        } else {
            String xdg = System.getenv("XDG_DATA_HOME");
            base = (xdg != null && !xdg.isBlank())
                    ? Paths.get(xdg)
                    : home.resolve(".local/share");
        }
        return base.resolve("SimpleMCLauncher").resolve("pyLauncher");
    }

    /** 目录是否可写（不存在则看父目录） */
    private static boolean isWritableDir(Path dir) {
        try {
            if (!java.nio.file.Files.exists(dir)) {
                java.nio.file.Files.createDirectories(dir);
            }
            Path probe = dir.resolve(".writetest-" + System.nanoTime());
            java.nio.file.Files.writeString(probe, "x");
            java.nio.file.Files.deleteIfExists(probe);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 解析应用根目录（便携版的顶层目录，pyLauncher 就放这里）。
     *
     * <p>jpackage 便携版的布局是：</p>
     * <pre>
     * SimpleMCLauncher/
     * ├── SimpleMCLauncher.exe     <- jpackage.app-path 指向它
     * ├── app/                     <- jar 在这里
     * ├── runtime/                 <- 内置 Java
     * └── pyLauncher/              <- 数据目录（我们要找的位置）
     * </pre>
     *
     * <p>{@code jpackage.app-path} 是 {@code <root>/app/SimpleMCLauncher.exe}，
     * 所以数据目录应该取它的<b>上两级</b>，而不是同级。</p>
     */
    private static Path resolveAppDir() {
        // 1. 允许外部覆盖（调试时方便）
        String override = System.getProperty("scl.app.dir");
        if (override != null && !override.isBlank()) {
            return Paths.get(override).toAbsolutePath();
        }

        // 2. jpackage 便携版：<root>/app/SimpleMCLauncher.exe -> 取上两级
        String appPath = System.getProperty("jpackage.app-path");
        if (appPath != null && !appPath.isBlank()) {
            try {
                Path exeDir = Paths.get(appPath).toAbsolutePath().getParent();
                if (exeDir != null) {
                    if ("app".equalsIgnoreCase(exeDir.getFileName().toString())
                            && exeDir.getParent() != null) {
                        return exeDir.getParent();
                    }
                    return exeDir;
                }
            } catch (Exception ignored) {
            }
        }

        // 3. 从 jar 位置推断（从源码/普通 jar 运行时）
        try {
            Path jar = Paths.get(Constants.class.getProtectionDomain()
                    .getCodeSource().getLocation().toURI());
            if (jar.toString().endsWith(".jar")) {
                Path dir = jar.getParent();
                // target/SimpleMCLauncher.jar -> 回到项目根
                if (dir != null && "target".equals(dir.getFileName().toString())
                        && dir.getParent() != null) {
                    return dir.getParent();
                }
                return dir;
            }
        } catch (Exception ignored) {
        }

        return Paths.get(System.getProperty("user.dir")).toAbsolutePath();
    }

    /** 确保数据目录存在 */
    public static void ensureDirectories() {
        try {
            java.nio.file.Files.createDirectories(DATA_DIR);
            java.nio.file.Files.createDirectories(MC_DIR);
            java.nio.file.Files.createDirectories(SERVER_DIR);
            java.nio.file.Files.createDirectories(JAVA_DIR);
        } catch (Exception e) {
            System.err.println("创建目录失败: " + e.getMessage());
        }
    }

    // ---------------- 平台与外观 ----------------

    public static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }

    public static boolean isMac() {
        return System.getProperty("os.name", "").toLowerCase().contains("mac");
    }

    public static boolean isLinux() {
        String os = System.getProperty("os.name", "").toLowerCase();
        return os.contains("linux") || os.contains("unix");
    }

    /**
     * 是否为 Windows 11 及以上。
     *
     * <p>Windows NT 版本号：Win10 为 10.0.x 且内部版本号 &lt; 22000，
     * Win11 从内部版本号 22000 开始。</p>
     */
    public static boolean isWindows11OrLater() {
        if (!isWindows()) return false;
        try {
            String build = System.getProperty("os.build");
            if (build == null) build = System.getenv("OS_BUILD");
            // Java 没有直接的 build number，用命令行查询一次
            Process p = new ProcessBuilder("cmd", "/c", "ver")
                    .redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes(),
                    java.nio.charset.Charset.defaultCharset()).trim();
            p.waitFor();
            // 形如 "Microsoft Windows [Version 10.0.26100.2314]"
            var m = java.util.regex.Pattern
                    .compile("10\\.0\\.(\\d+)").matcher(out);
            if (m.find()) {
                int buildNo = Integer.parseInt(m.group(1));
                return buildNo >= 22000;
            }
        } catch (Exception ignored) {
        }
        // 拿不到版本号时保守按 Win10 处理（直角）
        return false;
    }

    /**
     * 是否使用系统原生标题栏。
     *
     * <p>macOS 上返回 true：直接用系统的标题栏，红黄绿三个点由系统绘制，
     * 行为和外观跟其它 Mac 应用完全一致（拖动、双击缩放、全屏都原生），
     * 圆角和阴影也不用自己处理。</p>
     *
     * <p>代价是窗口顶部会多一条系统标题栏，和启动器自己的蓝色导航条
     * 不完全统一 —— 这是有意的取舍。</p>
     *
     * <p>Windows / Linux 仍用自绘标题栏（无边框窗口 + 右侧按钮）。</p>
     */
    public static boolean useNativeTitleBar() {
        return isMac();
    }

    /**
     * 是否使用圆角界面。
     * Windows 10 → 直角；Windows 11 / macOS / Linux → 圆角。
     */
    public static boolean useRoundedCorners() {
        if (isWindows()) return isWindows11OrLater();
        return true;
    }
}
