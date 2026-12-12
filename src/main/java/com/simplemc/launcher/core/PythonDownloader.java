package com.simplemc.launcher.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.simplemc.launcher.util.Constants;
import com.simplemc.launcher.util.Log;
import com.simplemc.launcher.util.PyBridge;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * 下载器：委托给 Python（minecraft-launcher-lib）执行。
 *
 * <p><b>为什么改成 Python</b>：</p>
 * <ul>
 *   <li>minecraft-launcher-lib 已经处理好原版安装的全部细节
 *       （资源索引、natives 解压、libraries、Java 运行时）</li>
 *   <li>线程池并发下载比原来快：实测 1.20.1 全量 135 秒 / 5.9 MB/s</li>
 *   <li>下载跑在独立进程，启动器本身的内存不涨</li>
 * </ul>
 *
 * <p>通信协议是「流式 JSON 行」：Python 每完成一步就往 stdout 写一行
 * JSON，这里实时读出来转成进度回调。</p>
 */
public final class PythonDownloader {

    private PythonDownloader() {}

    /** 进度回调：消息 + 当前/总数（总数为 0 表示不确定） */
    public interface Progress {
        void onProgress(String message, long current, long total);
    }

    private static volatile Path scriptPath;

    // ---------------- 进度日志（节流） ----------------

    /** 上次写日志的阶段名 */
    private static String lastLogStage = "";
    /** 上次写日志时的进度百分比 */
    private static int lastLogPercent = -100;
    /** 上次写日志的时间戳 */
    private static long lastLogAt = 0;
    /** 累计写过的进度条数（用于结束统计） */
    private static int progressLogged = 0;
    /** 本次下载开始时间 */
    private static long downloadStart = 0;

    /**
     * 把下载进度写进日志。
     *
     * <p>一次安装会产生几千条进度事件（每个文件一条），全写会撑爆日志。
     * 所以节流：</p>
     * <ul>
     *   <li>阶段变了（比如从「下载库」变成「下载资源」）→ 一定写</li>
     *   <li>进度增长 ≥ 5% → 写</li>
     *   <li>距上次写 ≥ 15 秒 → 写</li>
     * </ul>
     *
     * <p>这样日志里能看到完整脉络，又不会变成几万行。</p>
     */
    private static synchronized void logProgress(String msg, long cur, long total) {
        if (msg == null || msg.isBlank()) return;

        // 把消息里的文件哈希/长名字精简一下，日志更好读
        String stage = normalizeStage(msg);
        long now = System.currentTimeMillis();
        int percent = total > 0 ? (int) (cur * 100 / total) : -1;

        boolean stageChanged = !stage.equals(lastLogStage);
        boolean advanced = percent >= 0 && percent - lastLogPercent >= 5;
        boolean timedOut = now - lastLogAt >= 15_000;

        if (!stageChanged && !advanced && !timedOut) return;

        lastLogStage = stage;
        if (percent >= 0) lastLogPercent = percent;
        lastLogAt = now;
        progressLogged++;

        StringBuilder sb = new StringBuilder("[下载] ");
        if (percent >= 0) {
            sb.append("[").append(percent).append("%] ");
        }
        sb.append(stage);
        if (total > 0) {
            sb.append("  (").append(cur).append("/").append(total).append(")");
        }
        if (downloadStart > 0) {
            sb.append("   已用 ").append((now - downloadStart) / 1000).append("s");
        }
        Log.info(sb.toString());
    }

    /**
     * 把进度消息归成「阶段名」。
     *
     * <p>库给的原始消息形如 {@code Download 30f55a89...}（每个文件都不同），
     * 直接当日志阶段会让节流失效，所以去掉后面的具体名字。</p>
     */
    private static String normalizeStage(String msg) {
        String s = msg.trim();
        // "Download xxx" / "Download Assets" 等都归为「下载文件」类
        if (s.startsWith("Download ")) {
            String rest = s.substring("Download ".length()).trim();
            // 纯哈希（40 位十六进制）→ 资源文件
            if (rest.matches("^[0-9a-fA-F]{32,}$")) return "下载资源文件";
            // 带 .jar / .json 等 → 具体文件名，保留扩展名归类
            if (rest.contains("Assets")) return "下载资源索引";
            if (rest.contains("Libraries")) return "下载依赖库";
            return "下载 " + abbreviate(rest, 40);
        }
        if (s.startsWith("Install java") || s.startsWith("Install Java")) {
            return "安装 Java 运行时";
        }
        if (s.startsWith("Extract")) return "解压文件";
        return abbreviate(s, 60);
    }

    private static String abbreviate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }

    /** 每次下载开始时重置节流状态 */
    private static synchronized void resetLogState() {
        lastLogStage = "";
        lastLogPercent = -100;
        lastLogAt = 0;
        progressLogged = 0;
        downloadStart = System.currentTimeMillis();
    }

    /**
     * 确保脚本已释放到磁盘。
     */
    private static Path ensureScript() throws Exception {
        Path p = scriptPath;
        if (p != null && Files.isRegularFile(p)) return p;

        synchronized (PythonDownloader.class) {
            if (scriptPath != null && Files.isRegularFile(scriptPath)) return scriptPath;
            Path dir = Constants.DATA_DIR.resolve("py");
            Files.createDirectories(dir);
            Path target = dir.resolve("scl_downloader.py");
            try (InputStream in = PythonDownloader.class
                    .getResourceAsStream("/py/scl_downloader.py")) {
                if (in == null) {
                    throw new IllegalStateException("jar 里找不到 scl_downloader.py");
                }
                Files.write(target, in.readAllBytes());
            }
            scriptPath = target;
            return target;
        }
    }

    /** Python 是否可用于下载（需要 minecraft-launcher-lib） */
    public static boolean isAvailable() {
        if (!PyBridge.isAvailable()) return false;
        return PyBridge.call("{\"action\":\"check_mll\"}") != null
                || hasLauncherLib();
    }

    private static volatile Boolean mllOk;

    /** 检测 minecraft-launcher-lib 是否已安装 */
    public static boolean hasLauncherLib() {
        if (mllOk != null) return mllOk;
        synchronized (PythonDownloader.class) {
            if (mllOk != null) return mllOk;
            try {
                String exe = PyBridge.pythonExecutable();
                if (exe == null) {
                    mllOk = false;
                    return false;
                }
                // 优先用内置依赖：把 vendor 目录塞进 sys.path 再 import
                String vendor = com.simplemc.launcher.util.PyBridge.vendorDir();
                String probe = (vendor == null ? "" : "import sys; sys.path.insert(0, "
                        + "r'" + vendor.replace("'", "''") + "'); ")
                        + "import minecraft_launcher_lib; print('OK')";
                Process p = new ProcessBuilder(exe, "-E", "-c", probe)
                        .redirectErrorStream(true).start();
                String out = new String(p.getInputStream().readAllBytes(),
                        StandardCharsets.UTF_8);
                boolean done = p.waitFor(15, TimeUnit.SECONDS);
                mllOk = done && p.exitValue() == 0 && out.contains("OK");
                Log.info("minecraft-launcher-lib: " + (mllOk ? "可用" : "不可用"));
            } catch (Exception e) {
                Log.warn("检测 minecraft-launcher-lib 失败: " + e.getMessage());
                mllOk = false;
            }
            return mllOk;
        }
    }

    /**
     * 执行一次下载任务。
     *
     * @param request  请求（action / mc_version / ...）
     * @param progress 进度回调
     * @throws Exception 失败时抛出，异常信息里带 Python 的报错
     */
    public static void run(com.fasterxml.jackson.databind.node.ObjectNode request,
                           Progress progress) throws Exception {
        Path script = ensureScript();
        String exe = PyBridge.pythonExecutable();
        if (exe == null) throw new IllegalStateException("没有可用的 Python");

        request.put("mc_dir", Constants.MC_DIR.toAbsolutePath().toString());
        String json = request.toString();

        // 重置进度日志状态，并记录本次任务
        resetLogState();
        Log.info("[下载] ===== 开始 =====");
        Log.info("[下载] 操作: " + request.path("action").asText("?"));
        Log.info("[下载] 下载源: " + downloadSource()
                + "，并发: " + downloadWorkers());
        Log.info("[下载] 游戏目录: " + Constants.MC_DIR);
        if (request.has("mc_version")) {
            Log.info("[下载] MC 版本: " + request.path("mc_version").asText());
        }
        if (request.has("loader_version")
                && !request.path("loader_version").asText("").isBlank()) {
            Log.info("[下载] 加载器版本: " + request.path("loader_version").asText());
        }

        ProcessBuilder pb = new ProcessBuilder(com.simplemc.launcher.util.PyBridge.withVendor(exe, script.toString()));
        pb.redirectErrorStream(false);
        pb.environment().put("PYTHONIOENCODING", "utf-8");
        pb.environment().put("PYTHONUTF8", "1");

        Process p = pb.start();

        // 异步读 stdout（流式），同时写 stdin 防止管道阻塞
        final StringBuilder errBuf = new StringBuilder();
        final String[] error = {null};
        final long[] lastEmit = {0};

        Thread errReader = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(p.getErrorStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    errBuf.append(line).append('\n');
                }
            } catch (Exception ignored) {}
        }, "py-dl-stderr");
        errReader.setDaemon(true);
        errReader.start();

        Thread writer = new Thread(() -> {
            try (OutputStream os = p.getOutputStream()) {
                os.write(json.getBytes(StandardCharsets.UTF_8));
                os.flush();
            } catch (Exception ignored) {}
        }, "py-dl-stdin");
        writer.setDaemon(true);
        writer.start();

        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isBlank()) continue;
                JsonNode ev;
                try {
                    ev = com.simplemc.launcher.util.Http.MAPPER.readTree(line);
                } catch (Exception e) {
                    continue;
                }
                String kind = ev.path("event").asText("");
                switch (kind) {
                    case "progress" -> {
                        String msg = ev.path("message").asText("");
                        long cur = ev.path("current").asLong(0);
                        long total = ev.path("total").asLong(0);

                        // 进度写进日志（节流：同阶段每 5% 或每 15 秒一条）
                        logProgress(msg, cur, total);

                        if (progress != null) progress.onProgress(msg, cur, total);
                    }
                    case "done" -> {
                        long elapsed = ev.path("elapsed").asLong(0);
                        Log.info("[下载] ===== 完成，耗时 " + elapsed + " 秒 =====");
                        Log.info("[下载] 统计: 共处理 " + progressLogged + " 条进度事件");
                    }
                    case "error" -> {
                        error[0] = ev.path("error").asText("未知错误");
                        String trace = ev.path("trace").asText("");
                        Log.error("[下载] Python 报错: " + error[0]);
                        if (!trace.isBlank()) Log.error("[下载] 堆栈", 
                                new RuntimeException(trace));
                    }
                    default -> {}
                }
            }
        }

        // 等进程结束，最长 30 分钟
        if (!p.waitFor(30, TimeUnit.MINUTES)) {
            p.destroyForcibly();
            throw new IllegalStateException("下载超时（超过 30 分钟）");
        }
        errReader.join(2000);

        if (error[0] != null) {
            throw new IllegalStateException(error[0]);
        }
        if (p.exitValue() != 0) {
            String err = errBuf.toString().trim();
            if (err.length() > 1500) err = err.substring(err.length() - 1500);
            throw new IllegalStateException("下载失败 (exit " + p.exitValue() + ")"
                    + (err.isEmpty() ? "" : ":\n" + err));
        }
    }

    // ---------------- 便捷方法 ----------------

    /** 安装原版 */
    public static void installVanilla(String mcVersion, Progress progress)
            throws Exception {
        var req = com.simplemc.launcher.util.Http.MAPPER.createObjectNode();
        req.put("action", "install_vanilla");
        req.put("mc_version", mcVersion);
        fillSource(req);
        run(req, progress);
    }

    /** 安装加载器（fabric / quilt / forge） */
    public static void installLoader(String loader, String mcVersion,
                                     String loaderVersion, String javaPath,
                                     Progress progress) throws Exception {
        var req = com.simplemc.launcher.util.Http.MAPPER.createObjectNode();
        req.put("action", "install_loader");
        req.put("loader", loader);
        req.put("mc_version", mcVersion);
        req.put("loader_version", loaderVersion == null ? "" : loaderVersion);
        req.put("java", javaPath == null ? "" : javaPath);
        fillSource(req);
        run(req, progress);
    }

    /** 安装 NeoForge */
    public static void installNeoForge(String mcVersion, String loaderVersion,
                                       String javaPath, Progress progress) throws Exception {
        var req = com.simplemc.launcher.util.Http.MAPPER.createObjectNode();
        req.put("action", "install_neoforge");
        req.put("mc_version", mcVersion);
        req.put("loader_version", loaderVersion == null ? "" : loaderVersion);
        req.put("java", javaPath == null ? "" : javaPath);
        fillSource(req);
        run(req, progress);
    }

    /**
     * 安装 Modrinth 整合包的文件。
     *
     * @param mrpack    整合包文件
     * @param targetDir 文件落到哪里（版本隔离下是 versions/&lt;id&gt;/game）
     */
    public static void installMrpack(Path mrpack, Path targetDir, Progress progress)
            throws Exception {
        var req = com.simplemc.launcher.util.Http.MAPPER.createObjectNode();
        req.put("action", "install_mrpack");
        req.put("mrpack", mrpack.toAbsolutePath().toString());
        if (targetDir != null) {
            req.put("target_dir", targetDir.toAbsolutePath().toString());
        }
        fillSource(req);
        run(req, progress);
    }

    private static void fillSource(com.fasterxml.jackson.databind.node.ObjectNode req) {
        req.put("source", downloadSource());
        req.put("workers", downloadWorkers());
    }

    /** 当前的下载源：official / bmclapi */
    public static String downloadSource() {
        try {
            String v = new com.simplemc.launcher.util.Config()
                    .getString("download_source");
            // 兼容旧值：中文或 "自动" 都按官方处理
            if (v == null || v.isBlank() || v.contains("自动")
                    || v.contains("官方")) {
                return "official";
            }
            if (v.toLowerCase().contains("bmcl")) return "bmclapi";
            return "official";
        } catch (Exception e) {
            return "official";
        }
    }

    /** 并发线程数 */
    public static int downloadWorkers() {
        try {
            String v = new com.simplemc.launcher.util.Config()
                    .getString("download_threads");
            int n = Integer.parseInt(v.replaceAll("\\D", ""));
            return Math.max(4, Math.min(64, n == 0 ? 32 : n));
        } catch (Exception e) {
            return 32;
        }
    }

    private static String shorten(String s, int n) {
        return s.length() <= n ? s : s.substring(0, n) + "...";
    }
}
