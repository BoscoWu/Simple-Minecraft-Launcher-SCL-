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

/**
 * 启动器自更新：检查版本、下载新包、替换并重启。
 */
public final class UpdateManager {

    /** 检查结果 */
    public record CheckResult(boolean hasUpdate, String latestVersion,
                              String downloadUrl, String assetName,
                              long size, String message) {}

    private UpdateManager() {}

    /** 需要排除的镜像（会跳广告站的） */
    private static boolean isBad(String url) {
        for (String b : Constants.MIRROR_BLACKLIST) {
            if (url.contains(b)) return true;
        }
        return false;
    }

    /**
     * 检查更新。
     *
     * <p>按可靠性依次尝试，<b>任何一个拿到 tag_name 就返回</b>：</p>
     * <ol>
     *   <li>镜像 + api.github.com —— 数据最准（ungh.cc 有缓存，
     *       实测会落后好几个版本，不能当主渠道）</li>
     *   <li>直连 api.github.com</li>
     *   <li>ungh.cc —— 兜底，但要对缓存做校验</li>
     * </ol>
     */
    public static CheckResult check() {
        String apiPath = "https://api.github.com/repos/"
                + Constants.REPO_OWNER + "/" + Constants.REPO_NAME + "/releases/latest";

        // ---- 路径 1：镜像 + GitHub API（首选，数据实时）----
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

        // ---- 路径 2：直连 ----
        try {
            JsonNode release = Http.fetchJson(apiPath, Duration.ofSeconds(12), null);
            if (release != null && release.has("tag_name")) {
                Log.info("更新检查来源: 直连 api.github.com");
                return fromGithubRelease(release);
            }
        } catch (Exception e) {
            Log.warn("直连 API 失败: " + shortMsg(e));
        }

        // ---- 路径 3：ungh.cc（有缓存延迟，仅兜底）----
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

    /** 把异常压成一行，避免 403 的长 URL 刷屏 */
    private static String shortMsg(Exception e) {
        String m = e.getMessage();
        if (m == null) return e.getClass().getSimpleName();
        return m.length() > 80 ? m.substring(0, 80) + "..." : m;
    }

    /**
     * 通过 ungh.cc 检查更新。
     *
     * <p>返回 null 表示该渠道不可用，调用方继续试下一个。</p>
     */
    private static CheckResult checkViaUngh() throws Exception {
        String url = Constants.UNGH_API + "/" + Constants.REPO_OWNER
                + "/" + Constants.REPO_NAME + "/releases";

        // 用 Downloader 的共享 HttpClient（带超时、跟随重定向）
        String body = Http.getText(url, Duration.ofSeconds(12));
        if (body == null || body.isBlank()) return null;

        JsonNode root = Http.MAPPER.readTree(body);
        JsonNode releases = root.path("releases");
        if (!releases.isArray() || releases.size() == 0) return null;

        // 取第一个非 draft、非 prerelease 的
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

        // 从 assets 里挑当前平台的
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

    /** 把 GitHub 的 release JSON 转成检查结果 */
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

    /**
     * 下载更新包。
     *
     * <p>实测各镜像对 releases/download 的支持不一致（gh-proxy 可能返回 403，
     * ghfast 正常），因此把全部候选地址交给 Downloader 依次尝试。</p>
     */
    public static Path download(CheckResult result, Consumer<String> stage,
                                Downloader.Progress progress) throws Exception {
        if (result.downloadUrl() == null) {
            throw new IllegalStateException("没有可用的下载地址");
        }

        // Windows：放到当前 exe 的同一目录（不是 Constants.APP_DIR 猜的目录），
        // 因为后面的 .bat 要在那里替换 exe。
        // macOS / Linux：下载到用户目录下 —— /opt/<app> 和 .app 包内通常
        // 没有写权限；而 DATA_DIR 在 macOS 上可能落在 .app 包内，
        // 更新时整个包会被替换，所以更新包和脚本必须放在包外。
        Path dir = updateDir();
        Path dest = dir.resolve(result.assetName());

        stage.accept("下载更新 " + result.latestVersion() + "（"
                + Downloader.humanSize(result.size()) + "）...");

        String raw = result.downloadUrl();
        List<String> urls = new ArrayList<>();

        // 镜像优先（国内直连 GitHub 文件常失败）
        for (String m : Constants.GH_MIRRORS) {
            String full = m + raw;
            if (!isBad(full) && Http.isSafeUrl(full)) urls.add(full);
        }
        // 官方直连兜底
        if (Http.isSafeUrl(raw) && !urls.contains(raw)) urls.add(raw);

        if (urls.isEmpty()) {
            throw new IllegalStateException("没有安全的下载源可用");
        }
        Log.info("更新包候选源: " + urls.size() + " 个");

        Downloader.download(urls, dest, progress, null);
        Log.info("更新包已下载: " + dest);
        return dest;
    }

    /**
     * 更新包 / 更新脚本的存放目录（必须是用户可写、且在应用包外面）。
     *
     * <p>Windows：exe 同目录；macOS：~/Library/Application Support/SimpleMCLauncher/updates；
     * Linux：$XDG_DATA_HOME 或 ~/.local/share/SimpleMCLauncher/updates。</p>
     */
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

    /**
     * 应用更新并重启（Windows）。
     *
     * <p>做法：写一个纯 ASCII 的 .bat，等当前进程退出后
     * 用新 exe 覆盖旧的，再启动新的。</p>
     *
     * <p><b>批处理脚本必须是纯 ASCII</b>：cmd.exe 按 ANSI 代码页解析
     * .bat 文件，写入 UTF-8 中文会让解析错位（之前出现过
     * {@code 'xxx' is not recognized as an internal or external command}），
     * 导致更新完不重启。所以这里所有输出都用英文。</p>
     *
     * <p>也不用 {@code timeout} 命令：在没有控制台窗口时它会报
     * 「Input redirection is not supported」直接退出。改用
     * {@code ping -n 2 127.0.0.1} 做延时。</p>
     *
     * @param newFile 下载好的新版本 exe
     */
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

        // 纯 ASCII：注释和 echo 都不能有中文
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

    /** shell 单引号转义：'foo'\''bar' */
    private static String shQuote(String s) {
        return "'" + String.valueOf(s).replace("'", "'\\''") + "'";
    }

    /**
     * macOS：用 bash 脚本等旧进程退出后，挂载新 dmg、把里面的 .app
     * 覆盖到当前 .app 位置，再重新打开。
     *
     * <p>不能用 Windows 的 exe 覆盖思路 —— macOS 的更新包是 .dmg 镜像。</p>
     */
    private static void applyMac(Path newFile) throws Exception {
        Path current = currentExe();
        if (current == null) {
            throw new IllegalStateException("无法定位当前程序位置");
        }
        // 从 /Applications/SimpleMCLauncher.app/Contents/MacOS/SimpleMCLauncher
        // 往上找 .app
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

        // 纯 ASCII 脚本：路径用单引号包起来，避免空格/特殊字符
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

    /** 生成 macOS 更新脚本（抽出来便于测试） */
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

    /**
     * Linux：用 bash 脚本等旧进程退出后，用 pkexec/sudo 安装新 .deb，
     * 再重新启动。
     */
    private static void applyLinux(Path newFile) throws Exception {
        Path current = currentExe();
        long pid = ProcessHandle.current().pid();
        String debPath = newFile.toAbsolutePath().toString();
        String exePath = current == null ? "" : current.toAbsolutePath().toString();

        // 独立的重新启动脚本：兼容 jpackage.app-path 为空、集合无 setsid 等情况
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
        // 必须重定向标准流：之前用 Java 默认管道，Java 退出后脚本/pkexec 写 stdout
        // 会收到 SIGPIPE/断管，可能在 dpkg 安装完之前就被杀掉，导致不自动重启。
        new ProcessBuilder("/bin/bash", scriptFile.toAbsolutePath().toString())
                .redirectInput(java.lang.ProcessBuilder.Redirect.from(new java.io.File("/dev/null")))
                .redirectErrorStream(true)
                .redirectOutput(java.lang.ProcessBuilder.Redirect.appendTo(log.toFile()))
                .start();
    }

    /** 生成 Linux 重新启动脚本：等待安装完成后把新启动器脱离当前会话启动 */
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

    /** 生成 Linux 更新脚本（抽出来便于测试） */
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

    /**
     * 定位当前可执行文件。
     *
     * <p>不能写死文件名：从 GitHub 下载的发行版叫
     * {@code SimpleMCLauncher-5.2.8-windows.exe}（带版本号），
     * 用户也可能自己重命名。所以优先用 stub 传进来的真实路径，
     * 再退到目录扫描。</p>
     */
    private static Path currentExe() {
        try {
            // 1. 单文件 exe：stub 通过 -Dscl.exe.path 传入自己的完整路径
            String selfPath = System.getProperty("scl.exe.path");
            if (selfPath != null && !selfPath.isBlank()) {
                Path p = Path.of(selfPath);
                if (Files.isRegularFile(p)) return p;
            }

            // 2. jpackage：jpackage.app-path 就是 exe
            String jp = System.getProperty("jpackage.app-path");
            if (jp != null && !jp.isBlank()) {
                Path p = Path.of(jp);
                if (Files.isRegularFile(p)) return p;
            }

            // 2.5 Linux（jpackage deb）：从 java.home 推断 app 根目录 /opt/simplemclauncher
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

            // 3. 在程序目录里找（兼容各种改名）
            String appDir = System.getProperty("scl.app.dir");
            Path dir = (appDir != null && !appDir.isBlank())
                    ? Path.of(appDir) : Constants.APP_DIR;

            Path found = findLauncherExe(dir);
            if (found != null) return found;

            // 4. 最后才试固定名字
            Path exe = dir.resolve(isWindows() ? "SimpleMCLauncher.exe" : "SimpleMCLauncher");
            if (Files.isRegularFile(exe)) return exe;

            Log.warn("无法定位当前 exe，程序目录: " + dir);
        } catch (Exception e) {
            Log.warn("定位 exe 失败: " + e.getMessage());
        }
        return null;
    }

    /**
     * 在目录里找启动器 exe：名字以 SimpleMCLauncher 开头、以 .exe 结尾，
     * 且不是更新临时文件。
     */
    private static Path findLauncherExe(Path dir) {
        if (!Files.isDirectory(dir)) return null;
        try (var s = Files.list(dir)) {
            return s.filter(Files::isRegularFile)
                    .filter(p -> {
                        String n = p.getFileName().toString().toLowerCase();
                        return n.startsWith("simplemclauncher")
                                && n.endsWith(".exe")
                                && !n.startsWith("_update")     // 更新临时文件
                                && !n.contains("_new");
                    })
                    // 多个候选时取修改时间最新的（通常就是当前用的）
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

    /** 版本比较：返回 >0 表示 a 比 b 新 */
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
