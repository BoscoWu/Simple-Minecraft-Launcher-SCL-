package com.simplemc.launcher.util;

import java.nio.file.Path;
import java.nio.file.Paths;


public final class Constants {

    private Constants() {}

    public static final String APP_NAME = "极简 MC 启动器";
    public static final String APP_TITLE = "极简 MC 启动器";
    public static final String VERSION = "v5.6.14";

    public static final String REPO_OWNER = "BoscoWu";
    public static final String REPO_NAME = "Simple-Minecraft-Launcher-SCL-";

    


    public static final String[] GH_MIRRORS = {
        "https://ghfast.top/",
        "https://ghproxy.net/",
        "https://gh-proxy.com/",
    };

    


    public static final String[] GH_MIRRORS_API = {
        "https://gh-proxy.com/",
        "https://ghfast.top/",
        "https://ghproxy.net/",
    };

    
    public static final String[] MIRROR_BLACKLIST = { "ghps.cc" };

    


    public static final String UNGH_API = "https://ungh.cc/repos";

    public static final String USER_AGENT = "SimpleMCLauncher/" + VERSION;

    
    public static final String MS_CLIENT_ID = "8d7c60d0-fddf-464c-a9f4-d190f1daa576";
    public static final String MS_SCOPE = "XboxLive.signin offline_access";

    


    public static final Path APP_DIR = resolveAppDir();
    public static final Path DATA_DIR = resolveDataDir();
    public static final Path MC_DIR = DATA_DIR.resolve(".minecraft");
    public static final Path SERVER_DIR = DATA_DIR.resolve("servers");
    public static final Path JAVA_DIR = DATA_DIR.resolve("java");
    public static final Path CONFIG_FILE = DATA_DIR.resolve("launcher_config.json");
    public static final Path LOG_FILE = DATA_DIR.resolve("launcher.log");

    


    private static Path resolveDataDir() {
        String override = System.getProperty("scl.data.dir");
        if (override != null && !override.isBlank()) {
            return Paths.get(override).toAbsolutePath();
        }

        Path portable = APP_DIR.resolve("pyLauncher");
        if (isWritableDir(APP_DIR)) {
            return portable;
        }

        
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

    


    private static Path resolveAppDir() {
        
        String override = System.getProperty("scl.app.dir");
        if (override != null && !override.isBlank()) {
            return Paths.get(override).toAbsolutePath();
        }

        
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

        
        try {
            Path jar = Paths.get(Constants.class.getProtectionDomain()
                    .getCodeSource().getLocation().toURI());
            if (jar.toString().endsWith(".jar")) {
                Path dir = jar.getParent();
                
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

    


    public static boolean isWindows11OrLater() {
        if (!isWindows()) return false;
        try {
            String build = System.getProperty("os.build");
            if (build == null) build = System.getenv("OS_BUILD");
            
            Process p = new ProcessBuilder("cmd", "/c", "ver")
                    .redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes(),
                    java.nio.charset.Charset.defaultCharset()).trim();
            p.waitFor();
            
            var m = java.util.regex.Pattern
                    .compile("10\\.0\\.(\\d+)").matcher(out);
            if (m.find()) {
                int buildNo = Integer.parseInt(m.group(1));
                return buildNo >= 22000;
            }
        } catch (Exception ignored) {
        }
        
        return false;
    }

    


    public static boolean useNativeTitleBar() {
        return isMac();
    }

    


    public static boolean useRoundedCorners() {
        if (isWindows()) return isWindows11OrLater();
        return true;
    }
}
