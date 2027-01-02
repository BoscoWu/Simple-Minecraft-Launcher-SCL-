package com.simplemc.launcher.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.simplemc.launcher.util.Constants;
import com.simplemc.launcher.util.Downloader;
import com.simplemc.launcher.util.Http;
import com.simplemc.launcher.util.Log;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;


public final class UpdateManager {

    
    public record CheckResult(boolean hasUpdate, String latestVersion,
                              String downloadUrl, String assetName,
                              long size, String message) {}

    private UpdateManager() {}

    
    private static boolean isBad(String url) {
        for (String b : Constants.MIRROR_BLACKLIST) {
            if (url.contains(b)) return true;
        }
        return false;
    }

    


    public static CheckResult check() {
        String apiPath = "https://api.github.com/repos/"
                + Constants.REPO_OWNER + "/" + Constants.REPO_NAME + "/releases/latest";

        
        for (String mirror : Constants.GH_MIRRORS_API) {
            try {
                JsonNode release = Http.fetchJson(mirror + apiPath,
                        Duration.ofSeconds(12), null);
                if (release != null && release.has("tag_name")) {
                    Log.info("更新检查来源: " + mirror);
                    return fromGithubRelease(release);
                }
            } catch (Exception e) {
                Log.warn("镜像 API 失败 " + mirror + ": " + shortMsg(e));
            }
        }

        
        try {
            JsonNode release = Http.fetchJson(apiPath, Duration.ofSeconds(12), null);
            if (release != null && release.has("tag_name")) {
                Log.info("更新检查来源: 直连 api.github.com");
                return fromGithubRelease(release);
            }
        } catch (Exception e) {
            Log.warn("直连 API 失败: " + shortMsg(e));
        }

        
        try {
            CheckResult r = checkViaUngh();
            if (r != null) {
                Log.info("更新检查来源: ungh.cc（可能滞后）");
                return r;
            }
        } catch (Exception e) {
            Log.warn("ungh.cc 检查失败: " + shortMsg(e));
        }

        Log.warn("检查更新失败: 所有渠道均不可用");
        return new CheckResult(false, Constants.VERSION, null, null, 0,
                "检查更新失败（网络受限，可手动到 GitHub Releases 查看）");
    }

    
    private static String shortMsg(Exception e) {
        String m = e.getMessage();
        if (m == null) return e.getClass().getSimpleName();
        return m.length() > 80 ? m.substring(0, 80) + "..." : m;
    }

    


    private static CheckResult checkViaUngh() throws Exception {
        String url = Constants.UNGH_API + "/" + Constants.REPO_OWNER
                + "/" + Constants.REPO_NAME + "/releases";

        
        String body = Http.getText(url, Duration.ofSeconds(12));
        if (body == null || body.isBlank()) return null;

        JsonNode root = Http.MAPPER.readTree(body);
        JsonNode releases = root.path("releases");
        if (!releases.isArray() || releases.size() == 0) return null;

        
        JsonNode latest = null;
        for (JsonNode rel : releases) {
            if (rel.path("draft").asBoolean(false)) continue;
            if (rel.path("prerelease").asBoolean(false)) continue;
            latest = rel;
            break;
        }
        if (latest == null) latest = releases.path(0);

        String tag = latest.path("tag").asText("");
        if (tag.isBlank()) return null;

        if (compareVersions(tag, Constants.VERSION) <= 0) {
            return new CheckResult(false, tag, null, null, 0,
                    "当前已是最新版本 " + Constants.VERSION);
        }

        
        String wantExt = isWindows() ? ".exe" : (isMac() ? ".dmg" : ".deb");
        JsonNode assets = latest.path("assets");
        String dl = null, name = null;
        long size = 0;
        if (assets.isArray()) {
            for (JsonNode a : assets) {
                String u = a.path("downloadUrl").asText("");
                if (u.toLowerCase().endsWith(wantExt)) {
                    dl = u;
                    name = u.substring(u.lastIndexOf('/') + 1);
                    size = a.path("size").asLong(0);
                    break;
                }
            }
        }
        if (dl == null) {
            return new CheckResult(false, tag, null, null, 0,
                    "发现新版本 " + tag + "，但没有适用于当前系统的安装包");
        }
        Log.info("发现新版本 " + tag + "（来源 ungh.cc）");
        return new CheckResult(true, tag, dl, name, size,
                "发现新版本 " + tag + "（当前 " + Constants.VERSION + "）");
    }

    
    private static CheckResult fromGithubRelease(JsonNode release) {
        String tag = release.path("tag_name").asText("");
        if (tag.isBlank()) {
            return new CheckResult(false, Constants.VERSION, null, null, 0, "未获取到版本号");
        }
        if (compareVersions(tag, Constants.VERSION) <= 0) {
            return new CheckResult(false, tag, null, null, 0,
                    "当前已是最新版本 " + Constants.VERSION);
        }
        String wantExt = isWindows() ? ".exe" : (isMac() ? ".dmg" : ".deb");
        JsonNode assets = release.path("assets");
        String url = null, name = null;
        long size = 0;
        if (assets.isArray()) {
            for (JsonNode a : assets) {
                String n = a.path("name").asText("").toLowerCase();
                if (n.endsWith(wantExt)) {
                    url = a.path("browser_download_url").asText("");
                    name = a.path("name").asText("");
                    size = a.path("size").asLong(0);
                    break;
                }
            }
        }
        if (url == null || url.isBlank()) {
            return new CheckResult(false, tag, null, null, 0,
                    "发现新版本 " + tag + "，但没有适用于当前系统的安装包");
        }
        return new CheckResult(true, tag, url, name, size,
                "发现新版本 " + tag + "（当前 " + Constants.VERSION + "）");
    }

    


    public static Path download(CheckResult result, Consumer<String> stage,
                                Downloader.Progress progress) throws Exception {
        if (result.downloadUrl() == null) {
            throw new IllegalStateException("没有可用的下载地址");
        }

        
        
        
        
        
        Path dir = updateDir();
        Path dest = dir.resolve(result.assetName());

        stage.accept("下载更新 " + result.latestVersion() + "（"
                + Downloader.humanSize(result.size()) + "）...");

        String raw = result.downloadUrl();
        List<String> urls = new ArrayList<>();

        
        for (String m : Constants.GH_MIRRORS) {
            String full = m + raw;
            if (!isBad(full) && Http.isSafeUrl(full)) urls.add(full);
        }
        
        if (Http.isSafeUrl(raw) && !urls.contains(raw)) urls.add(raw);

        if (urls.isEmpty()) {
            throw new IllegalStateException("没有安全的下载源可用");
        }
        Log.info("更新包候选源: " + urls.size() + " 个");

        Downloader.download(urls, dest, progress, null);
        Log.info("更新包已下载: " + dest);
        return dest;
    }

    


    private static Path updateDir() {
        try {
            if (isWindows()) {
                Path exe = currentExe();
                return (exe != null && exe.getParent() != null)
                        ? exe.getParent() : Constants.APP_DIR;
            }
            Path home = Path.of(System.getProperty("user.home", "."));
            Path base;
            if (isMac()) {
                base = home.resolve("Library").resolve("Application Support")
                        .resolve("SimpleMCLauncher");
            } else {
                String xdg = System.getenv("XDG_DATA_HOME");
                Path dataRoot = (xdg != null && !xdg.isBlank())
                        ? Path.of(xdg) : home.resolve(".local").resolve("share");
                base = dataRoot.resolve("SimpleMCLauncher");
            }
            Path dir = base.resolve("updates");
            Files.createDirectories(dir);
            return dir;
        } catch (Exception e) {
            throw new IllegalStateException("无法创建更新目录: " + e.getMessage(), e);
        }
    }

    


    public static void applyAndRestart(Path newFile) throws Exception {
        if (isMac()) {
            applyMac(newFile);
            return;
        }
        if (!isWindows()) {
            applyLinux(newFile);
            return;
        }
        Path current = currentExe();
        if (current == null) {
            throw new IllegalStateException("无法定位当前程序位置");
        }
        Path staged = current.resolveSibling("_update_new.exe");
        Files.deleteIfExists(staged);
        Files.move(newFile, staged, StandardCopyOption.REPLACE_EXISTING);

        long pid = ProcessHandle.current().pid();
        Path bat = current.resolveSibling("_apply_update.bat");

        
        String script = "@echo off\r\n"
                + "rem Simple MC Launcher update script\r\n"
                + "setlocal\r\n"
                + "set CUR=\"" + current.toAbsolutePath() + "\"\r\n"
                + "set NEW=\"" + staged.toAbsolutePath() + "\"\r\n"
                + "set PID=" + pid + "\r\n"
                + "\r\n"
                + "rem wait until the old process exits (max ~60s)\r\n"
                + "set /a N=0\r\n"
                + ":wait\r\n"
                + "set /a N+=1\r\n"
                + "if %N% GTR 60 goto replace\r\n"
                + "tasklist /FI \"PID eq %PID%\" 2>nul | find \"%PID%\" >nul\r\n"
                + "if not errorlevel 1 (\r\n"
                + "  ping -n 2 127.0.0.1 >nul\r\n"
                + "  goto wait\r\n"
                + ")\r\n"
                + "\r\n"
                + ":replace\r\n"
                + "rem give the OS a moment to release the file handle\r\n"
                + "ping -n 2 127.0.0.1 >nul\r\n"
                + "move /Y %NEW% %CUR% >nul 2>&1\r\n"
                + "if errorlevel 1 (\r\n"
                + "  ping -n 3 127.0.0.1 >nul\r\n"
                + "  move /Y %NEW% %CUR% >nul 2>&1\r\n"
                + ")\r\n"
                + "\r\n"
                + "rem start the new launcher from its own folder\r\n"
                + "cd /d \"%~dp0\"\r\n"
                + "start \"\" %CUR%\r\n"
                + "\r\n"
                + "rem clean up\r\n"
                + "ping -n 2 127.0.0.1 >nul\r\n"
                + "del %NEW% >nul 2>&1\r\n"
                + "(goto) 2>nul & del \"%~f0\"\r\n";

        Files.writeString(bat, script, java.nio.charset.StandardCharsets.US_ASCII);
        Log.info("已生成更新脚本，即将重启: " + bat);

        new ProcessBuilder("cmd", "/c", bat.toAbsolutePath().toString())
                .directory(Constants.APP_DIR.toFile())
                .redirectInput(java.lang.ProcessBuilder.Redirect.from(
                        new java.io.File("NUL")))
                .redirectErrorStream(true)
                .redirectOutput(java.lang.ProcessBuilder.Redirect.DISCARD)
                .start();
    }

    
    private static String shQuote(String s) {
        return "'" + String.valueOf(s).replace("'", "'\\''") + "'";
    }

    


    private static void applyMac(Path newFile) throws Exception {
        Path current = currentExe();
        if (current == null) {
            throw new IllegalStateException("无法定位当前程序位置");
        }
        
        
        Path app = current;
        while (app != null && !app.getFileName().toString().endsWith(".app")) {
            app = app.getParent();
        }
        if (app == null) {
            throw new IllegalStateException("找不到应用程序包(.app)。\n"
                    + "请手动打开下载好的 dmg，把应用拖进「应用程序」文件夹。");
        }
        if (app.toString().startsWith("/Volumes/")
                || app.toString().contains("/AppTranslocation/")) {
            throw new IllegalStateException("你正在从 dmg / 临时位置直接运行，无法自动更新。\n"
                    + "请先把 " + app.getFileName()
                    + " 拖进「应用程序」文件夹，再从那里启动后重试。");
        }

        long pid = ProcessHandle.current().pid();
        String appPath = app.toAbsolutePath().toString();
        String dmgPath = newFile.toAbsolutePath().toString();

        
        String script = macUpdateScript(pid, dmgPath, appPath);

        Path scriptFile = updateDir().resolve("update-macos.sh");
        Files.writeString(scriptFile, script, java.nio.charset.StandardCharsets.UTF_8);
        scriptFile.toFile().setExecutable(true, false);
        Log.info("已生成 macOS 更新脚本: " + scriptFile);
        Path log = updateDir().resolve("update-macos.log");
        new ProcessBuilder("/bin/bash", scriptFile.toAbsolutePath().toString())
                .redirectInput(java.lang.ProcessBuilder.Redirect.from(new java.io.File("/dev/null")))
                .redirectErrorStream(true)
                .redirectOutput(java.lang.ProcessBuilder.Redirect.appendTo(log.toFile()))
                .start();
    }

    
    static String macUpdateScript(long pid, String dmgPath, String appPath) {
        String script = "#!/bin/bash\n"
                + "PID=" + pid + "\n"
                + "DMG=" + shQuote(dmgPath) + "\n"
                + "APP=" + shQuote(appPath) + "\n"
                + "USER_NAME=$(id -un)\n"
                + "while kill -0 \"$PID\" 2>/dev/null; do sleep 0.5; done\n"
                + "MNT=$(mktemp -d)\n"
                + "hdiutil attach -nobrowse -readonly -quiet -mountpoint \"$MNT\" \"$DMG\" || exit 1\n"
                + "SRC=$(ls -d \"$MNT\"/*.app 2>/dev/null | head -1)\n"
                + "if [ -z \"$SRC\" ]; then hdiutil detach \"$MNT\" -quiet; exit 1; fi\n"
                + "TMP=$(mktemp -d)\n"
                + "ditto \"$SRC\" \"$TMP/New.app\"\n"
                + "hdiutil detach \"$MNT\" -quiet\n"
                + "rm -rf \"$APP\" 2>/dev/null\n"
                + "if [ -d \"$APP\" ]; then\n"
                + "  osascript -e \"do shell script \\\"rm -rf '$APP'\\\" with administrator privileges\" || exit 1\n"
                + "fi\n"
                + "mkdir -p \"$(dirname \"$APP\")\" 2>/dev/null\n"
                + "mv \"$TMP/New.app\" \"$APP\" 2>/dev/null || cp -R \"$TMP/New.app\" \"$APP\" 2>/dev/null\n"
                + "if [ ! -d \"$APP\" ]; then\n"
                + "  osascript -e \"do shell script \\\"cp -R '$TMP/New.app' '$APP' && chown -R '$USER_NAME' '$APP'\\\" with administrator privileges\" || exit 1\n"
                + "fi\n"
                + "xattr -dr com.apple.quarantine \"$APP\" 2>/dev/null\n"
                + "rm -rf \"$TMP\"\n"
                + "rm -f \"$DMG\" 2>/dev/null\n"
                + "open \"$APP\"\n";
        return script;
    }

    


    private static void applyLinux(Path newFile) throws Exception {
        Path current = currentExe();
        long pid = ProcessHandle.current().pid();
        String debPath = newFile.toAbsolutePath().toString();
        String exePath = current == null ? "" : current.toAbsolutePath().toString();

        
        Path relaunchFile = updateDir().resolve("relaunch-launcher.sh");
        Files.writeString(relaunchFile, linuxRelaunchScript(exePath),
                java.nio.charset.StandardCharsets.UTF_8);
        relaunchFile.toFile().setExecutable(true, false);

        String script = linuxUpdateScript(pid, debPath, relaunchFile.toAbsolutePath().toString());

        Path scriptFile = updateDir().resolve("update-linux.sh");
        Files.writeString(scriptFile, script, java.nio.charset.StandardCharsets.UTF_8);
        scriptFile.toFile().setExecutable(true, false);
        Path log = updateDir().resolve("update-linux.log");
        Log.info("已生成 Linux 更新脚本: " + scriptFile + "，日志: " + log);
        
        
        new ProcessBuilder("/bin/bash", scriptFile.toAbsolutePath().toString())
                .redirectInput(java.lang.ProcessBuilder.Redirect.from(new java.io.File("/dev/null")))
                .redirectErrorStream(true)
                .redirectOutput(java.lang.ProcessBuilder.Redirect.appendTo(log.toFile()))
                .start();
    }

    
    static String linuxRelaunchScript(String exePath) {
        String q = shQuote(exePath == null ? "" : exePath);
        return "#!/bin/bash\n"
                + "EXE=" + q + "\n"
                + "if [ -z \"$EXE\" ] || [ ! -x \"$EXE\" ]; then\n"
                + "  for c in /opt/simplemclauncher/bin/SimpleMCLauncher /usr/bin/SimpleMCLauncher /usr/local/bin/SimpleMCLauncher /usr/bin/simplemclauncher; do\n"
                + "    if [ -x \"$c\" ]; then EXE=\"$c\"; break; fi\n"
                + "  done\n"
                + "fi\n"
                + "if [ -n \"$EXE\" ] && [ -x \"$EXE\" ]; then\n"
                + "  echo \"[update] relaunching: $EXE\"\n"
                + "  if command -v setsid >/dev/null 2>&1; then\n"
                + "    setsid \"$EXE\" >/dev/null 2>&1 </dev/null &\n"
                + "  else\n"
                + "    nohup \"$EXE\" >/dev/null 2>&1 </dev/null &\n"
                + "  fi\n"
                + "  sleep 1\n"
                + "  exit 0\n"
                + "fi\n"
                + "echo \"[update] launcher executable not found: $EXE\"\n"
                + "exit 1\n";
    }

    
    static String linuxUpdateScript(long pid, String debPath, String relaunchPath) {
        return "#!/bin/bash\n"
                + "PID=" + pid + "\n"
                + "DEB=" + shQuote(debPath) + "\n"
                + "RELAUNCH=" + shQuote(relaunchPath) + "\n"
                + "relaunch() {\n"
                + "  bash \"$RELAUNCH\" >/dev/null 2>&1\n"
                + "}\n"
                + "echo \"[update] waiting for launcher PID $PID\"\n"
                + "while kill -0 \"$PID\" 2>/dev/null; do sleep 0.5; done\n"
                + "echo \"[update] installing $DEB\"\n"
                + "INSTALL_SH='dpkg -i \"$1\"; rc=$?; if [ $rc -ne 0 ]; then apt-get install -f -y >/dev/null 2>&1 || true; dpkg -i \"$1\"; rc=$?; fi; exit $rc'\n"
                + "if command -v pkexec >/dev/null 2>&1; then\n"
                + "  if pkexec /bin/sh -c \"$INSTALL_SH\" sh \"$DEB\"; then\n"
                + "    echo \"[update] installed via pkexec\"\n"
                + "    relaunch\n"
                + "    exit 0\n"
                + "  fi\n"
                + "  echo \"[update] pkexec install failed or cancelled\"\n"
                + "fi\n"
                + "if command -v sudo >/dev/null 2>&1 && sudo -n true 2>/dev/null; then\n"
                + "  if sudo -n /bin/sh -c \"$INSTALL_SH\" sh \"$DEB\"; then\n"
                + "    echo \"[update] installed via sudo -n\"\n"
                + "    relaunch\n"
                + "    exit 0\n"
                + "  fi\n"
                + "  echo \"[update] sudo -n install failed\"\n"
                + "fi\n"
                + "for term in x-terminal-emulator gnome-terminal konsole xfce4-terminal; do\n"
                + "  if command -v \"$term\" >/dev/null 2>&1; then\n"
                + "    echo \"[update] asking for password in $term\"\n"
                + "    if [ \"$(basename \"$term\")\" = \"gnome-terminal\" ]; then\n"
                + "      \"$term\" -- bash -c 'sudo dpkg -i \"$1\"; sudo apt-get install -f -y; bash \"$2\"' bash \"$DEB\" \"$RELAUNCH\"\n"
                + "    else\n"
                + "      \"$term\" -e bash -c 'sudo dpkg -i \"$1\"; sudo apt-get install -f -y; bash \"$2\"' bash \"$DEB\" \"$RELAUNCH\"\n"
                + "    fi\n"
                + "    exit 0\n"
                + "  fi\n"
                + "done\n"
                + "echo \"[update] no pkexec/sudo/terminal; trying direct dpkg\"\n"
                + "dpkg -i \"$DEB\" || true\n"
                + "relaunch\n";
    }

    


    private static Path currentExe() {
        try {
            
            String selfPath = System.getProperty("scl.exe.path");
            if (selfPath != null && !selfPath.isBlank()) {
                Path p = Path.of(selfPath);
                if (Files.isRegularFile(p)) return p;
            }

            
            String jp = System.getProperty("jpackage.app-path");
            if (jp != null && !jp.isBlank()) {
                Path p = Path.of(jp);
                if (Files.isRegularFile(p)) return p;
            }

            
            if (Constants.isLinux()) {
                try {
                    Path jh = Path.of(System.getProperty("java.home", ""));
                    Path lib = jh.getParent();
                    Path appRoot = lib == null ? null : lib.getParent();
                    if (appRoot != null) {
                        for (String n : new String[]{"SimpleMCLauncher", "simplemclauncher"}) {
                            Path cand = appRoot.resolve("bin").resolve(n);
                            if (Files.isRegularFile(cand) && Files.isExecutable(cand)) return cand;
                        }
                    }
                } catch (Exception ignored) {
                }
                for (String s : new String[]{"/opt/simplemclauncher/bin/SimpleMCLauncher",
                        "/usr/bin/SimpleMCLauncher", "/usr/local/bin/SimpleMCLauncher",
                        "/usr/bin/simplemclauncher"}) {
                    try {
                        Path cand = Path.of(s);
                        if (Files.isRegularFile(cand) && Files.isExecutable(cand)) return cand;
                    } catch (Exception ignored) {
                    }
                }
            }

            
            String appDir = System.getProperty("scl.app.dir");
            Path dir = (appDir != null && !appDir.isBlank())
                    ? Path.of(appDir) : Constants.APP_DIR;

            Path found = findLauncherExe(dir);
            if (found != null) return found;

            
            Path exe = dir.resolve(isWindows() ? "SimpleMCLauncher.exe" : "SimpleMCLauncher");
            if (Files.isRegularFile(exe)) return exe;

            Log.warn("无法定位当前 exe，程序目录: " + dir);
        } catch (Exception e) {
            Log.warn("定位 exe 失败: " + e.getMessage());
        }
        return null;
    }

    


    private static Path findLauncherExe(Path dir) {
        if (!Files.isDirectory(dir)) return null;
        try (var s = Files.list(dir)) {
            return s.filter(Files::isRegularFile)
                    .filter(p -> {
                        String n = p.getFileName().toString().toLowerCase();
                        return n.startsWith("simplemclauncher")
                                && n.endsWith(".exe")
                                && !n.startsWith("_update")     
                                && !n.contains("_new");
                    })
                    
                    .max((a, b) -> {
                        try {
                            return Files.getLastModifiedTime(a)
                                    .compareTo(Files.getLastModifiedTime(b));
                        } catch (Exception e) {
                            return 0;
                        }
                    })
                    .orElse(null);
        } catch (Exception e) {
            Log.warn("扫描目录失败: " + e.getMessage());
            return null;
        }
    }

    
    public static int compareVersions(String a, String b) {
        String va = a.replaceAll("^[vV]", "").trim();
        String vb = b.replaceAll("^[vV]", "").trim();
        String[] pa = va.split("[.\\-+]");
        String[] pb = vb.split("[.\\-+]");
        for (int i = 0; i < Math.max(pa.length, pb.length); i++) {
            String sa = i < pa.length ? pa[i].replaceAll("\\D.*", "") : "0";
            String sb = i < pb.length ? pb[i].replaceAll("\\D.*", "") : "0";
            int x = sa.isEmpty() ? 0 : Integer.parseInt(sa);
            int y = sb.isEmpty() ? 0 : Integer.parseInt(sb);
            if (x != y) return Integer.compare(x, y);
        }
        return 0;
    }

    static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }

    static boolean isMac() {
        return System.getProperty("os.name", "").toLowerCase().contains("mac");
    }
}
